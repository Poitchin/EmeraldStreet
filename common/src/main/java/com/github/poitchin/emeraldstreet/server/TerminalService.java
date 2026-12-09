package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.content.BankCard;
import com.github.poitchin.emeraldstreet.content.CardDesign;
import com.github.poitchin.emeraldstreet.content.ChatLine;
import com.github.poitchin.emeraldstreet.content.ClubMark;
import com.github.poitchin.emeraldstreet.content.MarketBell;
import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.PlayerItems;
import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Account;
import com.github.poitchin.emeraldstreet.market.Achievements;
import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Company;
import com.github.poitchin.emeraldstreet.market.Dig;
import com.github.poitchin.emeraldstreet.market.Harvest;
import com.github.poitchin.emeraldstreet.market.Keepsake;
import com.github.poitchin.emeraldstreet.market.Shelves;
import com.github.poitchin.emeraldstreet.market.Venture;
import com.github.poitchin.emeraldstreet.market.Voyage;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Ledger;
import com.github.poitchin.emeraldstreet.market.Listing;
import com.github.poitchin.emeraldstreet.market.Luxury;
import com.github.poitchin.emeraldstreet.market.Market;
import com.github.poitchin.emeraldstreet.market.Ministry;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.Offer;
import com.github.poitchin.emeraldstreet.market.Person;
import com.github.poitchin.emeraldstreet.market.PlayerCompany;
import com.github.poitchin.emeraldstreet.market.Scandal;
import com.github.poitchin.emeraldstreet.market.Staff;
import com.github.poitchin.emeraldstreet.market.Treasury;
import com.github.poitchin.emeraldstreet.market.News;
import com.github.poitchin.emeraldstreet.market.Notice;
import com.github.poitchin.emeraldstreet.market.Rankings;
import com.github.poitchin.emeraldstreet.network.NewsText;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalActivity;
import com.github.poitchin.emeraldstreet.network.TerminalClosed;
import com.github.poitchin.emeraldstreet.network.TerminalRankings;
import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import com.github.poitchin.emeraldstreet.network.TerminalGlance;
import com.github.poitchin.emeraldstreet.network.TerminalNotice;
import com.github.poitchin.emeraldstreet.network.TerminalStatement;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The server side of the terminal. All of this runs on the server's main thread, so orders from different players are
 * handled one at a time. Each player who has a terminal open has a session, and only sessions receive market updates
 * or may place orders.
 */
public final class TerminalService {
    /** One price update per in-game hour, or 50 seconds at normal speed. */
    public static final long TICKS_PER_STEP = 1000;
    static final long TICKS_PER_DAY = 24000;
    /** Dawn until dusk: time 0 is sunrise and 12000 is sunset. */
    static final long CLOSING_TIME = 12000;
    /** Most price updates caught up in one tick, in case the clock is pushed far ahead by a command. */
    private static final long MAX_CATCH_UP = 240;
    /** No person has this ID. */
    private static final UUID NOBODY = new UUID(0, 0);
    private static final double MAX_DISTANCE_SQUARED = 8 * 8;
    private static final int SESSION_CHECK_INTERVAL = 10;
    private static final long MAX_TRANSFER_EMERALDS = 64 * 36;
    /**
     * The answers that mean money moved, which the Inbox keeps as well as the status line showing them for a moment, so that a missed one
     * can be found. They go straight into the Inbox, without being sent as a notice, since the player is looking at the answer already.
     */
    private static final Set<String> MONEY_ANSWERS = Set.of("deposited", "withdrew", "bought", "sold", "shorted", "covered", "company_founded",
            "company_funded", "profit_taken", "profit_taken_taxed", "profit_taken_shared", "profit_taken_shared_taxed", "company_closed",
            "company_listed", "company_taken_private", "company_expanded", "buyback_done", "offer_made",
            "reference_checked", "luxury_renewed");

    private record Session(ResourceKey<Level> dimension, BlockPos pos) {
    }

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static final ActionLimit LIMIT = new ActionLimit();
    /**
     * Requests for an app's own packet, which change nothing. The client sends one whenever an update says to, and updates come as fast
     * as the hours or as others trade, so these aren't held to {@link #LIMIT}: an owner whose company is busy would be refused without
     * having clicked anything, and see a stale page. They're answered once a tick instead, at most once a kind for each player.
     */
    private static final Set<Class<?>> ASKS = Set.of(TerminalAction.AskCompany.class, TerminalAction.AskRankings.class,
            TerminalAction.AskStatement.class, TerminalAction.AskActivity.class, TerminalAction.ReadInbox.class);
    private static final Map<UUID, Map<Class<?>, TerminalAction>> ASKED = new HashMap<>();
    /** Who was online at the last tick, so that someone arriving is welcomed before anything else is delivered to them. */
    private static final Set<UUID> ONLINE = new HashSet<>();
    /** The criterion in every advancement that the exchange awards. */
    private static final String ACHIEVED = "achieved";
    /** How many rows of each board a player sees. */
    private static final int RANKING_ROWS = 5;
    /** Valuing every account is the slowest thing here, so everyone shares a recent result. */
    private static final int RANKINGS_MAX_AGE_TICKS = 20;
    private static Rankings cachedRankings;
    private static int rankingsTick;

    private TerminalService() {
    }

    /**
     * The server stopped. Everything kept here between ticks belongs to that server: in singleplayer, the next world opened in the same
     * game must welcome its player and send the first glance as if nobody had been online.
     */
    public static void stopped() {
        SESSIONS.clear();
        ONLINE.clear();
        LIMIT.clear();
        ASKED.clear();
        cachedRankings = null;
        WorldActivity.forget();
        MarketBell.forget();
        CompanyCatalog.forget();
        TraderCatalog.forget();
        LuxuryCatalog.forget();
        ClubMark.forget();
        CardPayments.forget();
        com.github.poitchin.emeraldstreet.content.NetherFizzItem.forget();
    }

    public static boolean isMarketOpen(long clock) {
        return Math.floorMod(clock, TICKS_PER_DAY) < CLOSING_TIME;
    }

    /**
     * Whether step {@code index} of {@code steps} caught up at {@code clock} falls in market hours. The steps are the most recent
     * hours up to now, each at its own time, so the hours skipped by sleeping through the night run as closed.
     */
    static boolean isCaughtUpStepOpen(long clock, long steps, long index) {
        return isMarketOpen((clock / TICKS_PER_STEP - (steps - 1) + index) * TICKS_PER_STEP);
    }

    public static void open(ServerPlayer player, BlockPos pos) {
        ExchangeData data = ExchangeData.get(player.level().getServer());
        if (data.exchange().market().isEmpty()) {
            player.sendSystemMessage(Component.translatable("emeraldstreet.terminal.no_companies"));
            return;
        }
        SESSIONS.put(player.getUUID(), new Session(player.level().dimension(), pos.immutable()));
        // Someone new is shown the account agreement, and has no account until they agree to it: looking opens nothing.
        if (data.exchange().hasAccount(player.getUUID())) {
            visit(data.exchange(), player.getUUID(), player.getName().getString());
            data.setDirty();
            // Into the Inbox first, so that the update shows them.
            deliverNotices(player);
        }
        TerminalUpdate.Opens opens = player.level().getBlockState(pos).is(ModContent.gildedTerminal())
                ? TerminalUpdate.Opens.GILDED_TERMINAL : TerminalUpdate.Opens.TERMINAL;
        send(player, update(player, opens, TerminalUpdate.Answer.REFRESH));
    }

    public static void handle(ServerPlayer player, TerminalAction action) {
        if (action instanceof TerminalAction.Close) {
            SESSIONS.remove(player.getUUID());
            return;
        }
        if (!hasValidSession(player)) {
            close(player);
            return;
        }
        if (!(action instanceof TerminalAction.Sign) && !ExchangeData.get(player.level().getServer()).exchange().hasAccount(player.getUUID())) {
            // Nothing but the agreement until it's agreed to: that opens the account every other request works on. A page asking for its
            // own packet goes unanswered; anything else is told why, as often as the broker allows.
            if (!ASKS.contains(action.getClass())
                    && LIMIT.take(player.getUUID(), player.level().getServer().getTickCount()) == ActionLimit.Answer.ALLOWED) {
                send(player, update(player, TerminalUpdate.Opens.NOTHING, new TerminalUpdate.Answer("agreement_first", List.of(), false)));
            }
            return;
        }
        Handler<?> handler = HANDLERS.get(action.getClass());
        if (handler == null) {
            return;
        }
        if (ASKS.contains(action.getClass())) {
            // Answered at the end of the tick, once however often it was asked, with the state as it then stands.
            ASKED.computeIfAbsent(player.getUUID(), id -> new java.util.LinkedHashMap<>()).put(action.getClass(), action);
            return;
        }
        MinecraftServer server = player.level().getServer();
        ActionLimit.Answer allowed = LIMIT.take(player.getUUID(), server.getTickCount());
        if (allowed != ActionLimit.Answer.ALLOWED) {
            if (allowed == ActionLimit.Answer.REFUSED_FIRST) {
                send(player, update(player, TerminalUpdate.Opens.NOTHING, new TerminalUpdate.Answer("too_many_actions", List.of(), false)));
            }
            return;
        }
        ExchangeData data = ExchangeData.get(server);
        Exchange exchange = data.exchange();
        List<News> newsBefore = List.copyOf(exchange.market().news());
        // Whose listed company this touches, found before an order that's cancelled is gone.
        UUID touched = touchedOwner(exchange, player.getUUID(), action);
        Outcome outcome = run(handler, player, exchange, action);
        if (outcome == null) {
            // A request for a page, which its handler has already answered.
            return;
        }
        if (outcome.changed()) {
            data.setDirty();
        }
        deliverNotices(player);
        if (MONEY_ANSWERS.contains(outcome.status())) {
            exchange.account(player.getUUID()).file(NewsText.ANSWER_PREFIX + outcome.status(), outcome.args(),
                    exchange.market().currentStep());
            data.setDirty();
        }
        // The company was just sent if it changed, so the app on screen asks again only if it wasn't.
        send(player, update(player, TerminalUpdate.Opens.NOTHING, new TerminalUpdate.Answer(outcome.status(), outcome.args(),
                !outcome.companyChanged())));
        if (outcome.companyChanged()) {
            sendCompany(player);
        }
        List<News> added = addedNews(newsBefore, exchange.market().news());
        if (outcome.pricesMoved() || !added.isEmpty()) {
            if (outcome.pricesMoved()) {
                for (ServerPlayer other : server.getPlayerList().getPlayers()) {
                    if (!other.getUUID().equals(player.getUUID())) {
                        deliverNotices(other);
                    }
                }
            }
            // The owner of a company someone else traded has a Firm app that shows its book.
            broadcast(server, player.getUUID(), touched == null || touched.equals(player.getUUID()) ? Set.of() : Set.of(touched));
        }
        if (!added.isEmpty()) {
            sendGlance(server);
        }
    }

    /** The owner of the listed company an action trades, if it trades one. */
    private static UUID touchedOwner(Exchange exchange, UUID player, TerminalAction action) {
        String ticker = switch (action) {
            case TerminalAction.Buy buy -> buy.ticker();
            case TerminalAction.Sell sell -> sell.ticker();
            case TerminalAction.SellShort sell -> sell.ticker();
            case TerminalAction.MarginBuy buy -> buy.ticker();
            case TerminalAction.PlaceBookOrder order -> order.ticker();
            case TerminalAction.CancelBookOrder cancel -> exchange.companies().values().stream()
                    .flatMap(company -> company.listing().map(Listing::ticker).stream())
                    .filter(t -> exchange.orderBook().playerOrders(player, t).stream().anyMatch(e -> e.id() == cancel.order()))
                    .findFirst().orElse("");
            default -> "";
        };
        return ticker.isEmpty() ? null : exchange.listedOwner(ticker).orElse(null);
    }

    /** Headlines added to {@code after} since {@code before}, even when the list dropped old entries from the front. */
    static List<News> addedNews(List<News> before, List<News> after) {
        if (after.isEmpty()) {
            return List.of();
        }
        int overlap = Math.min(before.size(), after.size());
        for (int len = overlap; len >= 0; len--) {
            if (before.subList(before.size() - len, before.size()).equals(after.subList(0, len))) {
                return List.copyOf(after.subList(len, after.size()));
            }
        }
        return List.copyOf(after);
    }

    /** The actions handled here, for tests. {@link TerminalAction.Close} is handled before the session check, so it isn't one. */
    static Set<Class<?>> handledActions() {
        return HANDLERS.keySet();
    }

    /** What an action did: the status line and its arguments, and who needs to hear of it. */
    record Outcome(String status, List<String> args, boolean pricesMoved, boolean companyChanged, boolean changed) {
        static Outcome of(String status, List<String> args) {
            return new Outcome(status, args, false, false, true);
        }

        static Outcome of(String status) {
            return of(status, List.of());
        }

        static Outcome unchanged(String status, List<String> args) {
            return new Outcome(status, args, false, false, false);
        }

        static Outcome unchanged(String status) {
            return unchanged(status, List.of());
        }
    }

    /** Re-checks everything in the action, which came from the client, and acts on it. Null for a request that's only answered. */
    @FunctionalInterface
    private interface Handler<A extends TerminalAction> {
        Outcome handle(ServerPlayer player, Exchange exchange, A action);
    }

    /** An action on the player's own company. */
    @FunctionalInterface
    private interface CompanyHandler<A extends TerminalAction> {
        CompanyOutcome handle(Exchange exchange, UUID owner, A action);
    }

    private record CompanyOutcome(String status, List<String> args, boolean ok) {
        static CompanyOutcome ok(String status, List<String> args) {
            return new CompanyOutcome(status, args, true);
        }

        static CompanyOutcome failed(Exchange.Result result) {
            return new CompanyOutcome(statusOf(result), List.of(), false);
        }

        static CompanyOutcome failed(String status) {
            return new CompanyOutcome(status, List.of(), false);
        }

        /** This status with these arguments if the result is OK, or the result's own status if not. */
        static CompanyOutcome ifOk(Exchange.Result result, String status, String... args) {
            return result == Exchange.Result.OK ? ok(status, List.of(args)) : failed(result);
        }
    }

    /** The actions that need only the player's ID, so that tests can run them. */
    private static final Map<Class<?>, CompanyHandler<?>> COMPANY_HANDLERS = new HashMap<>();
    private static final Map<Class<?>, AccountHandler<?>> ACCOUNT_HANDLERS = new HashMap<>();

    private static final Map<Class<?>, Handler<?>> HANDLERS = handlers();

    private static Map<Class<?>, Handler<?>> handlers() {
        Map<Class<?>, Handler<?>> map = new HashMap<>();
        on(map, TerminalAction.AskRankings.class, (player, exchange, action) -> {
            sendRankings(player);
            return null;
        });
        on(map, TerminalAction.AskStatement.class, (player, exchange, action) -> {
            player.connection.send(new ClientboundCustomPayloadPacket(exchange.ledger().latest()
                    .map(TerminalStatement::of).orElse(TerminalStatement.NONE)));
            return null;
        });
        on(map, TerminalAction.AskActivity.class, (player, exchange, action) -> {
            List<TerminalActivity.Entry> entries = exchange.account(player.getUUID()).activity().reversed().stream()
                    .map(TerminalActivity.Entry::of).toList();
            player.connection.send(new ClientboundCustomPayloadPacket(new TerminalActivity(entries)));
            return null;
        });
        on(map, TerminalAction.ReadInbox.class, (player, exchange, action) -> {
            if (exchange.account(player.getUUID()).readInbox()) {
                ExchangeData.get(player.level().getServer()).setDirty();
                send(player, update(player, TerminalUpdate.Opens.NOTHING, TerminalUpdate.Answer.QUIET));
            }
            return null;
        });
        on(map, TerminalAction.ReadNotice.class, (player, exchange, action) -> {
            if (exchange.account(player.getUUID()).readNotice(action.key(), action.args())) {
                ExchangeData.get(player.level().getServer()).setDirty();
                send(player, update(player, TerminalUpdate.Opens.NOTHING, TerminalUpdate.Answer.QUIET));
            }
            return null;
        });
        on(map, TerminalAction.AskCompany.class, (player, exchange, action) -> {
            sendCompany(player);
            return null;
        });
        on(map, TerminalAction.PrintCertificate.class, TerminalService::printCertificate);
        on(map, TerminalAction.ClaimTrophy.class, TerminalService::claimTrophy);
        on(map, TerminalAction.ShopBuy.class, TerminalService::shopBuy);
        account(map, TerminalAction.ShopRenew.class, TerminalService::shopRenew);
        on(map, TerminalAction.Deposit.class, TerminalService::deposit);
        on(map, TerminalAction.Withdraw.class, TerminalService::withdraw);
        on(map, TerminalAction.OrderCard.class, TerminalService::orderCard);
        account(map, TerminalAction.CancelCard.class, TerminalService::cancelCard);
        account(map, TerminalAction.SetCardLimit.class, TerminalService::setCardLimit);
        account(map, TerminalAction.PlaceOrder.class, TerminalService::placeOrder);
        account(map, TerminalAction.CancelOrder.class, TerminalService::cancelOrder);
        account(map, TerminalAction.SetAlert.class, TerminalService::setAlert);
        account(map, TerminalAction.ClearAlert.class, TerminalService::clearAlert);
        account(map, TerminalAction.SetFavourite.class, TerminalService::setFavourite);
        account(map, TerminalAction.PlaceBookOrder.class, TerminalService::placeBookOrder);
        account(map, TerminalAction.CancelBookOrder.class, TerminalService::cancelBookOrder);
        on(map, TerminalAction.Buy.class, (player, exchange, action) -> trade(player, exchange, Trade.BUY, action.ticker(), action.shares()));
        on(map, TerminalAction.Sell.class, (player, exchange, action) -> trade(player, exchange, Trade.SELL, action.ticker(), action.shares()));
        on(map, TerminalAction.SellShort.class, (player, exchange, action) -> trade(player, exchange, Trade.SHORT, action.ticker(), action.shares()));
        on(map, TerminalAction.MarginBuy.class,
                (player, exchange, action) -> trade(player, exchange, Trade.MARGIN_BUY, action.ticker(), action.shares()));

        company(map, TerminalAction.FoundCompany.class, TerminalService::foundCompany);
        company(map, TerminalAction.Hire.class, TerminalService::hire);
        company(map, TerminalAction.Fire.class, TerminalService::fire);
        company(map, TerminalAction.CheckReference.class, TerminalService::checkReference);
        company(map, TerminalAction.TransferRole.class, TerminalService::transferRole);
        company(map, TerminalAction.PayBonus.class, TerminalService::payBonus);
        company(map, TerminalAction.AnswerRaise.class, TerminalService::answerRaise);
        company(map, TerminalAction.Poach.class, TerminalService::poach);
        company(map, TerminalAction.AnswerPoach.class, TerminalService::answerPoach);
        company(map, TerminalAction.AnswerScandal.class, TerminalService::answerScandal);
        company(map, TerminalAction.AnswerStrike.class, TerminalService::answerStrike);
        company(map, TerminalAction.FundCompany.class, TerminalService::fundCompany);
        company(map, TerminalAction.TakeProfit.class, TerminalService::takeProfit);
        company(map, TerminalAction.SetDestination.class, TerminalService::setDestination);
        company(map, TerminalAction.VoyageOrders.class, TerminalService::voyageOrders);
        company(map, TerminalAction.PlanDig.class, TerminalService::planDig);
        company(map, TerminalAction.StockShelves.class, TerminalService::stockShelves);
        company(map, TerminalAction.Pivot.class, TerminalService::pivot);
        company(map, TerminalAction.PlanCrop.class, TerminalService::planCrop);
        company(map, TerminalAction.GoPublic.class, TerminalService::goPublic);
        company(map, TerminalAction.SetPremium.class, TerminalService::setPremium);
        company(map, TerminalAction.SetCarry.class, TerminalService::setCarry);
        company(map, TerminalAction.SetOffering.class, TerminalService::setOffering);
        company(map, TerminalAction.SetDividendPolicy.class, TerminalService::setDividendPolicy);
        company(map, TerminalAction.Buyback.class, TerminalService::buyback);
        company(map, TerminalAction.TakePrivate.class, TerminalService::takePrivate);
        company(map, TerminalAction.Expand.class, TerminalService::expand);
        company(map, TerminalAction.CloseCompany.class, TerminalService::closeCompany);
        on(map, TerminalAction.Sign.class, (player, exchange, action) -> sign(exchange, player.getUUID(), player.getName().getString()));
        return Map.copyOf(map);
    }

    /** An action on the player's own account, which needs only their ID. */
    @FunctionalInterface
    private interface AccountHandler<A extends TerminalAction> {
        Outcome handle(Exchange exchange, UUID player, A action);
    }

    private static <A extends TerminalAction> void account(Map<Class<?>, Handler<?>> map, Class<A> type, AccountHandler<A> handler) {
        on(map, type, (player, exchange, action) -> handler.handle(exchange, player.getUUID(), action));
        ACCOUNT_HANDLERS.put(type, handler);
    }

    /** Runs an action on {@code player}'s account, as their click at a Terminal does, for tests. */
    @SuppressWarnings("unchecked")
    static Answer accountAction(Exchange exchange, UUID player, TerminalAction action) {
        AccountHandler<TerminalAction> handler = (AccountHandler<TerminalAction>) ACCOUNT_HANDLERS.get(action.getClass());
        if (handler == null) {
            throw new IllegalArgumentException("Not an account action: " + action);
        }
        Outcome outcome = handler.handle(exchange, player, action);
        return new Answer(outcome.status(), outcome.args(), outcome.pricesMoved());
    }

    private static <A extends TerminalAction> void on(Map<Class<?>, Handler<?>> map, Class<A> type, Handler<A> handler) {
        if (map.put(type, handler) != null) {
            throw new IllegalStateException("Two handlers for " + type.getSimpleName());
        }
    }

    /**
     * Anything done to a company changes the Firm app. A listed company is also on everyone's Market, but most decisions (a crop, a shelf, a
     * raise) change nothing shown there, so everyone else is sent new prices only if the listing as they see it changed.
     */
    private static <A extends TerminalAction> void company(Map<Class<?>, Handler<?>> map, Class<A> type, CompanyHandler<A> handler) {
        on(map, type, (player, exchange, action) -> runCompany(handler, exchange, player.getUUID(), action));
        COMPANY_HANDLERS.put(type, handler);
    }

    private static <A extends TerminalAction> Outcome runCompany(CompanyHandler<A> handler, Exchange exchange, UUID owner, A action) {
        TerminalUpdate.Listed before = listedView(exchange, owner);
        CompanyOutcome outcome = handler.handle(exchange, owner, action);
        boolean moved = outcome.ok() && !listedView(exchange, owner).equals(before);
        return new Outcome(outcome.status(), outcome.args(), moved, outcome.ok(), outcome.ok());
    }

    /** The owner's listed company as everyone sees it, or {@link TerminalUpdate.Listed#NONE} if it isn't listed. */
    private static TerminalUpdate.Listed listedView(Exchange exchange, UUID owner) {
        return exchange.company(owner).flatMap(PlayerCompany::listing).map(listing -> TerminalUpdates.listed(exchange, listing.ticker()))
                .orElse(TerminalUpdate.Listed.NONE);
    }

    /** Runs a company action for {@code owner}, as a click in their Firm app does, for tests. */
    @SuppressWarnings("unchecked")
    static Answer companyAction(Exchange exchange, UUID owner, TerminalAction action) {
        CompanyHandler<TerminalAction> handler = (CompanyHandler<TerminalAction>) COMPANY_HANDLERS.get(action.getClass());
        if (handler == null) {
            throw new IllegalArgumentException("Not a company action: " + action);
        }
        Outcome outcome = runCompany(handler, exchange, owner, action);
        return new Answer(outcome.status(), outcome.args(), outcome.pricesMoved());
    }

    /** What an action answered, and whether everyone else at a Terminal is sent new prices, for tests. */
    record Answer(String status, List<String> args, boolean broadcast) {
    }

    @SuppressWarnings("unchecked")
    private static <A extends TerminalAction> Outcome run(Handler<A> handler, ServerPlayer player, Exchange exchange, TerminalAction action) {
        return handler.handle(player, exchange, (A) action);
    }

    private static boolean isListed(Exchange exchange, UUID owner) {
        return exchange.company(owner).flatMap(company -> company.listing()).isPresent();
    }

    static String statusOf(Exchange.Result result) {
        return result.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Prints a certificate of the player's holding as it stands. The holding is checked before any paper is taken, and the paper is taken
     * before the certificate is given, so a refusal costs nothing and nothing prints twice. No account changes.
     */
    private static Outcome printCertificate(ServerPlayer player, Exchange exchange, TerminalAction.PrintCertificate action) {
        Keepsake.Printed printed = Keepsake.print(exchange, player.getUUID(), action.ticker(), () -> takePaper(player));
        if (!printed.printed()) {
            return Outcome.unchanged(printed.status(), List.of(action.ticker()));
        }
        PlayerItems.give(player, ModContent.keepsakeStack(printed.certificate()));
        return Outcome.unchanged(printed.status(), List.of(Long.toString(printed.certificate().shares()), printed.certificate().ticker()));
    }

    /** Hands over this player's latest unclaimed Trader of the Week trophy, if any, and refreshes Rankings so the button clears. */
    private static Outcome claimTrophy(ServerPlayer player, Exchange exchange, TerminalAction.ClaimTrophy action) {
        Optional<Keepsake> trophy = exchange.claimTrophy(player.getUUID());
        if (trophy.isEmpty()) {
            return Outcome.unchanged("no_trophy");
        }
        PlayerItems.give(player, ModContent.keepsakeStack(trophy.get()));
        sendRankings(player);
        return Outcome.of("trophy_claimed", List.of(Long.toString(trophy.get().date())));
    }

    /** Takes a sheet of plain paper, or failing that one of the exchange's papers, so that an old edition is kept if it can be. */
    private static boolean takePaper(ServerPlayer player) {
        Inventory inventory = player.getInventory();
        for (net.minecraft.world.item.Item wanted : List.of(Items.PAPER, ModContent.newspaper())) {
            ItemStack stack = PlayerItems.find(player, found -> found.is(wanted));
            if (!stack.isEmpty()) {
                stack.shrink(1);
                inventory.setChanged();
                return true;
            }
        }
        return false;
    }

    /**
     * Buys a luxury at the price the player saw. The exchange takes the money and owes the luxury, and it's handed over at once if there's
     * room for it, or at the next visit if there isn't.
     */
    private static Outcome shopBuy(ServerPlayer player, Exchange exchange, TerminalAction.ShopBuy action) {
        Exchange.Result result = exchange.buyLuxury(player.getUUID(), action.luxury(), action.priceCents());
        if (result != Exchange.Result.OK) {
            return Outcome.unchanged(statusOf(result), List.of(action.luxury()));
        }
        handOverLuxuries(player, exchange);
        Account account = exchange.account(player.getUUID());
        boolean waiting = account.luxuriesOwed().contains(action.luxury());
        // The receipt, in the Inbox and never chat, in place of the status line's answer: it's kept whether or not the luxury had to wait.
        account.file("luxury_receipt", List.of(action.luxury(), Money.format(action.priceCents())), exchange.market().currentStep());
        return Outcome.of(waiting ? "luxury_bought_waiting" : "luxury_bought", List.of(action.luxury(), Money.format(action.priceCents())));
    }

    private static Outcome shopRenew(Exchange exchange, UUID player, TerminalAction.ShopRenew action) {
        Exchange.Result result = exchange.setLuxuryRenewing(player, action.luxury(), action.renew());
        if (result != Exchange.Result.OK) {
            return Outcome.unchanged(statusOf(result), List.of(action.luxury()));
        }
        return Outcome.of(action.renew() ? "luxury_renewed" : "luxury_cancelled", List.of(action.luxury()));
    }

    /**
     * Agrees to the account agreement, which opens the player's account: until then they have none, and a Terminal shows them only the
     * agreement. Agreed to again, it's answered the same and nothing changes.
     */
    static Outcome sign(Exchange exchange, UUID player, String name) {
        if (exchange.hasAccount(player)) {
            return Outcome.unchanged("signed");
        }
        visit(exchange, player, name);
        return Outcome.of("signed");
    }

    /** A player with an account at a Terminal: the name the rankings show, a day seen for their company, and an advancement. */
    private static void visit(Exchange exchange, UUID player, String name) {
        Account account = exchange.account(player);
        account.setName(name);
        exchange.markSeen(player);
        // Crafting a Terminal earns this too, but not everyone who trades has made their own.
        account.addAchievement(Achievements.PAST_PERFORMANCE);
    }

    /**
     * Gives the player the luxuries they've paid for, oldest first, while each fits in the inventory whole: the suit's two pieces come
     * together or not at all. Whatever doesn't fit, or whose file this server no longer reads, waits in the account: it's paid for, so
     * it's never dropped or lost.
     */
    private static void handOverLuxuries(ServerPlayer player, Exchange exchange) {
        Account account = exchange.account(player.getUUID());
        List<Luxury.Owed> kept = new ArrayList<>();
        boolean full = false;
        for (Luxury.Owed owed : account.takeLuxuries()) {
            List<ItemStack> stacks = full ? List.of() : LuxuryCatalog.stacks(owed, player);
            if (!stacks.isEmpty()) {
                if (stacks.size() <= emptySlots(player)) {
                    stacks.forEach(stack -> {
                        if (!player.getInventory().add(stack)) {
                            PlayerItems.give(player, stack);
                        }
                    });
                    continue;
                }
                // Nothing after this is handed over either, so they arrive in the order they were bought.
                full = true;
            }
            kept.add(owed);
        }
        account.stillOwe(kept);
        ExchangeData.get(player.level().getServer()).setDirty();
    }

    /** Empty slots in the main inventory, each of which takes any stack whole. */
    private static int emptySlots(ServerPlayer player) {
        return (int) player.getInventory().getNonEquipmentItems().stream().filter(ItemStack::isEmpty).count();
    }


    private static Outcome deposit(ServerPlayer player, Exchange exchange, TerminalAction.Deposit action) {
        UUID id = player.getUUID();
        long moved = takeEmeralds(player, Math.min(action.emeralds(), exchange.depositRoom(id)));
        exchange.deposit(id, moved);
        return depositResult(moved);
    }

    static Outcome depositResult(long moved) {
        return moved > 0 ? Outcome.of("deposited", List.of(Long.toString(moved)))
                : Outcome.unchanged("nothing_to_deposit");
    }

    private static Outcome withdraw(ServerPlayer player, Exchange exchange, TerminalAction.Withdraw action) {
        // Debit first, so nothing can pay out twice.
        long moved = exchange.withdraw(player.getUUID(), Math.min(action.emeralds(), MAX_TRANSFER_EMERALDS));
        giveEmeralds(player, moved);
        return withdrawResult(moved);
    }

    static Outcome withdrawResult(long moved) {
        return moved > 0 ? Outcome.of("withdrew", List.of(Long.toString(moved)))
                : Outcome.unchanged("nothing_to_withdraw");
    }

    private static Outcome orderCard(ServerPlayer player, Exchange exchange, TerminalAction.OrderCard action) {
        boolean replacing = exchange.account(player.getUUID()).card().active();
        Exchange.Result result = exchange.orderCard(player.getUUID(), CardDesign.known(action.design()));
        if (result != Exchange.Result.OK) {
            return Outcome.unchanged(result == Exchange.Result.INSUFFICIENT_FUNDS ? "card_short" : statusOf(result));
        }
        handOverCard(player, exchange);
        String digits = BankCard.lastDigits(player.getUUID(), exchange.account(player.getUUID()).card().number());
        boolean waiting = exchange.account(player.getUUID()).card().owed();
        return Outcome.of(waiting ? "card_waiting_room" : replacing ? "card_replaced" : "card_issued", List.of(digits));
    }

    private static Outcome cancelCard(Exchange exchange, UUID player, TerminalAction.CancelCard action) {
        Exchange.Result result = exchange.cancelCard(player);
        return result == Exchange.Result.OK ? Outcome.of("card_cancelled") : Outcome.unchanged(statusOf(result));
    }

    private static Outcome setCardLimit(Exchange exchange, UUID player, TerminalAction.SetCardLimit action) {
        Exchange.Result result = exchange.setCardLimit(player, action.emeraldsPerDay());
        if (result != Exchange.Result.OK) {
            return Outcome.unchanged(statusOf(result));
        }
        return action.emeraldsPerDay() == 0 ? Outcome.of("card_limit_off")
                : Outcome.of("card_limit_set", List.of(Long.toString(action.emeraldsPerDay())));
    }

    /** Gives the player the card they've paid for, if there's a free slot for it; otherwise it waits in the account, never dropped. */
    private static void handOverCard(ServerPlayer player, Exchange exchange) {
        Account account = exchange.account(player.getUUID());
        if (!account.card().owed() || emptySlots(player) == 0) {
            return;
        }
        account.takeCard();
        ItemStack card = ModContent.bankCardStack(player.getUUID(), player.getName().getString(), account.card().number(),
                account.card().design());
        if (!player.getInventory().add(card)) {
            account.stillOweCard();
        }
        ExchangeData.get(player.level().getServer()).setDirty();
    }

    private static Outcome placeOrder(Exchange exchange, UUID player, TerminalAction.PlaceOrder action) {
        Exchange.Result result = exchange.placeOrder(player, action.orderType(), action.ticker(), action.shares(), action.triggerCents());
        return result == Exchange.Result.OK ? Outcome.of("order_placed") : Outcome.unchanged(statusOf(result));
    }

    private static Outcome cancelOrder(Exchange exchange, UUID player, TerminalAction.CancelOrder action) {
        Exchange.Result result = exchange.cancelOrder(player, action.order());
        return result == Exchange.Result.OK ? Outcome.of("order_cancelled") : Outcome.unchanged(statusOf(result));
    }

    private static Outcome setAlert(Exchange exchange, UUID player, TerminalAction.SetAlert action) {
        Exchange.Result result = exchange.setAlert(player, action.ticker(), action.cents());
        return result == Exchange.Result.OK ? Outcome.of("alert_set", List.of(action.ticker(), Money.format(action.cents())))
                : Outcome.unchanged(statusOf(result));
    }

    private static Outcome clearAlert(Exchange exchange, UUID player, TerminalAction.ClearAlert action) {
        Exchange.Result result = exchange.clearAlert(player, action.ticker(), action.cents());
        return result == Exchange.Result.OK ? Outcome.of("alert_cleared") : Outcome.unchanged(statusOf(result));
    }

    private static Outcome setFavourite(Exchange exchange, UUID player, TerminalAction.SetFavourite action) {
        Exchange.Result result = exchange.setFavourite(player, action.ticker(), action.starred());
        return result == Exchange.Result.OK
                ? Outcome.of(action.starred() ? "favourite_added" : "favourite_removed", List.of(action.ticker()))
                : Outcome.unchanged(statusOf(result));
    }

    private static Outcome placeBookOrder(Exchange exchange, UUID player, TerminalAction.PlaceBookOrder action) {
        UUID id = player;
        boolean founder = exchange.listedOwner(action.ticker()).filter(id::equals).isPresent();
        long beforeShares = bookPosition(exchange, id, action.ticker(), founder);
        Exchange.Result result = exchange.placeBookOrder(id, action.ticker(), action.buy(), action.shares(), action.priceCents());
        if (result != Exchange.Result.OK) {
            return Outcome.unchanged(statusOf(result));
        }
        long afterShares = bookPosition(exchange, id, action.ticker(), founder);
        long filled = Math.abs(afterShares - beforeShares);
        String price = Money.format(action.priceCents());
        if (filled == 0) {
            return new Outcome(action.buy() ? "book_bid_placed" : "book_ask_placed",
                    List.of(Long.toString(action.shares()), action.ticker(), price), true, founder, true);
        }
        long resting = Math.max(0L, action.shares() - filled);
        if (resting == 0) {
            return new Outcome(action.buy() ? "book_bid_filled" : "book_ask_filled",
                    List.of(Long.toString(filled), action.ticker(), price), true, founder, true);
        }
        return new Outcome(action.buy() ? "book_bid_partial" : "book_ask_partial",
                List.of(Long.toString(filled), Long.toString(action.shares()), action.ticker(), price), true, founder, true);
    }

    private static long bookPosition(Exchange exchange, UUID player, String ticker, boolean founder) {
        if (founder) {
            return exchange.company(player).flatMap(PlayerCompany::listing).map(Listing::founderShares).orElse(0L);
        }
        return exchange.account(player).shares(ticker);
    }

    private static Outcome cancelBookOrder(Exchange exchange, UUID player, TerminalAction.CancelBookOrder action) {
        UUID id = player;
        Exchange.Result result = exchange.cancelBookOrder(id, action.order());
        if (result != Exchange.Result.OK) {
            return Outcome.unchanged(statusOf(result));
        }
        return new Outcome("order_cancelled", List.of(), true, isListed(exchange, id), true);
    }

    enum Trade {
        BUY, SELL, SHORT, MARGIN_BUY
    }

    /** Runs a trade for {@code id}, as a click in MarketApp does, for tests. */
    static Answer tradeAction(Exchange exchange, UUID id, boolean marketOpen, Trade trade, String ticker, long shares) {
        Outcome outcome = tradeOutcome(exchange, id, marketOpen, trade, ticker, shares);
        return new Answer(outcome.status(), outcome.args(), outcome.pricesMoved());
    }

    private static Outcome trade(ServerPlayer player, Exchange exchange, Trade trade, String ticker, long shares) {
        return tradeOutcome(exchange, player.getUUID(),
                isMarketOpen(player.level().getServer().overworld().getOverworldClockTime()), trade, ticker, shares);
    }

    private static Outcome tradeOutcome(Exchange exchange, UUID id, boolean marketOpen, Trade trade, String ticker, long shares) {
        boolean receivershipRedeem = trade == Trade.SELL
                && exchange.listedCompany(ticker).flatMap(PlayerCompany::listing).map(Listing::receivership).orElse(false);
        if (!receivershipRedeem && !marketOpen) {
            return Outcome.unchanged("market_closed");
        }
        boolean covering = trade == Trade.BUY && exchange.account(id).shares(ticker) < 0;
        long before = exchange.account(id).balance();
        Exchange.Result result = switch (trade) {
            case BUY -> exchange.buy(id, ticker, shares);
            case MARGIN_BUY -> exchange.marginBuy(id, ticker, shares);
            case SHORT -> exchange.sellShort(id, ticker, shares);
            case SELL -> exchange.sell(id, ticker, shares);
        };
        if (result == Exchange.Result.BORROW_LIMIT) {
            // Says how far the brokers trust them, so they can size the next order.
            long trusted = Exchange.borrowLimit(exchange.account(id)) / Money.CENTS_PER_EMERALD;
            long base = Exchange.BORROW_BASE_CENTS / Money.CENTS_PER_EMERALD;
            return Outcome.unchanged(statusOf(result), List.of(Long.toString(trusted), Long.toString(base)));
        }
        if (result == Exchange.Result.INSUFFICIENT_FUNDS && trade == Trade.BUY && exchange.listedCompany(ticker).isEmpty()) {
            return Outcome.unchanged("insufficient_funds_margin");
        }
        if (result != Exchange.Result.OK) {
            return Outcome.unchanged(statusOf(result));
        }
        String status = switch (trade) {
            case BUY -> covering ? "covered" : "bought";
            case MARGIN_BUY -> "bought";
            case SHORT -> "shorted";
            case SELL -> receivershipRedeem ? "redeemed" : "sold";
        };
        return new Outcome(status, List.of(Long.toString(shares), ticker, Money.format(Math.abs(exchange.account(id).balance() - before))),
                true, false, true);
    }

    private static CompanyOutcome foundCompany(Exchange exchange, UUID id, TerminalAction.FoundCompany action) {
        Exchange.Result result = exchange.foundCompany(id, action.business(), action.name(), action.borrow());
        return CompanyOutcome.ifOk(result, "company_founded", action.name());
    }

    private static CompanyOutcome hire(Exchange exchange, UUID id, TerminalAction.Hire action) {
        UUID who = ownId(exchange, action.person());
        Exchange.Result result = exchange.hire(id, who, action.role());
        if (result != Exchange.Result.OK) {
            return CompanyOutcome.failed(result);
        }
        Staff hired = employee(exchange, id, who);
        return CompanyOutcome.ok("hired", List.of(hired == null ? "" : hired.name()));
    }

    /**
     * The own ID of the person a client named by the one it knows them by, or an ID that's nobody's. A person's own ID is refused
     * like any other stranger's: no client should have it.
     */
    private static UUID ownId(Exchange exchange, UUID shown) {
        return exchange.personShownAs(shown).orElse(NOBODY);
    }

    /** The player's employee, or null if they have no company or nobody by that ID works there. */
    private static Staff employee(Exchange exchange, UUID owner, UUID person) {
        return exchange.company(owner).map(company -> company.employee(person)).orElse(null);
    }

    private static Exchange.Result missingEmployee(Exchange exchange, UUID owner) {
        return exchange.company(owner).isEmpty() ? Exchange.Result.NO_COMPANY : Exchange.Result.NO_SUCH_PERSON;
    }

    private static CompanyOutcome fire(Exchange exchange, UUID id, TerminalAction.Fire action) {
        UUID who = ownId(exchange, action.person());
        Staff person = employee(exchange, id, who);
        if (person == null) {
            return CompanyOutcome.failed(missingEmployee(exchange, id));
        }
        long vault = exchange.company(id).map(company -> company.vaultCents()).orElse(0L);
        Exchange.Result result = exchange.fire(id, who);
        if (result != Exchange.Result.OK) {
            return CompanyOutcome.failed(result);
        }
        long paid = vault - exchange.company(id).map(company -> company.vaultCents()).orElse(0L);
        return CompanyOutcome.ok("fired", List.of(person.name(), Money.format(paid)));
    }

    private static CompanyOutcome checkReference(Exchange exchange, UUID id, TerminalAction.CheckReference action) {
        UUID who = ownId(exchange, action.person());
        long fee = exchange.company(id).map(PlayerCompany::referenceFeeCents).orElse(0L);
        Exchange.Result result = exchange.checkReference(id, who);
        if (result != Exchange.Result.OK) {
            return CompanyOutcome.failed(result);
        }
        Person checked = exchange.person(who);
        return CompanyOutcome.ok("reference_checked", List.of(checked == null ? "" : checked.name(), Money.format(fee)));
    }

    private static CompanyOutcome transferRole(Exchange exchange, UUID id, TerminalAction.TransferRole action) {
        UUID who = ownId(exchange, action.person());
        Staff person = employee(exchange, id, who);
        if (person == null) {
            return CompanyOutcome.failed(missingEmployee(exchange, id));
        }
        Exchange.Result result = exchange.transferRole(id, who, action.role());
        return CompanyOutcome.ifOk(result, "role_transferred." + action.role().id(), person.name());
    }

    private static CompanyOutcome payBonus(Exchange exchange, UUID id, TerminalAction.PayBonus action) {
        UUID who = ownId(exchange, action.person());
        Staff person = employee(exchange, id, who);
        if (person == null) {
            return CompanyOutcome.failed(missingEmployee(exchange, id));
        }
        long bonus = person.bonusCents();
        Exchange.Result result = exchange.payBonus(id, who);
        return CompanyOutcome.ifOk(result, "bonus_paid", person.name(), Money.format(bonus));
    }

    private static CompanyOutcome answerRaise(Exchange exchange, UUID id, TerminalAction.AnswerRaise action) {
        UUID who = ownId(exchange, action.person());
        Staff person = employee(exchange, id, who);
        if (person == null) {
            return CompanyOutcome.failed(missingEmployee(exchange, id));
        }
        Exchange.Result result = exchange.answerRaise(id, who, action.grant(), action.requestCents());
        return CompanyOutcome.ifOk(result, action.grant() ? "raise_granted" : "raise_refused", person.name(), Money.format(action.requestCents()));
    }

    private static CompanyOutcome poach(Exchange exchange, UUID id, TerminalAction.Poach action) {
        UUID who = ownId(exchange, action.person());
        Exchange.Result result = exchange.makeOffer(id, who, action.role(), action.payCents());
        if (result != Exchange.Result.OK) {
            return CompanyOutcome.failed(result);
        }
        Offer offer = exchange.company(id).flatMap(company -> company.offer()).orElseThrow();
        Person person = exchange.person(who);
        String name = person == null ? "" : person.name();
        return CompanyOutcome.ok("offer_made", List.of(name, Money.format(offer.payCents()), Money.format(offer.payCents() * Offer.RETAINER_DAYS)));
    }

    private static CompanyOutcome answerPoach(Exchange exchange, UUID id, TerminalAction.AnswerPoach action) {
        UUID who = ownId(exchange, action.person());
        Staff person = employee(exchange, id, who);
        if (person == null) {
            return CompanyOutcome.failed(missingEmployee(exchange, id));
        }
        Exchange.Result result = exchange.answerOffer(id, who, action.match(), action.offerCents());
        return CompanyOutcome.ifOk(result, action.match() ? "offer_matched" : "offer_let_go", person.name(), Money.format(action.offerCents()));
    }

    private static CompanyOutcome answerScandal(Exchange exchange, UUID id, TerminalAction.AnswerScandal action) {
        Exchange.Result result = exchange.answerScandal(id, action.coverUp() ? Scandal.COVER_UP : Scandal.DISCLOSE);
        return CompanyOutcome.ifOk(result, action.coverUp() ? "scandal_covered_up" : "scandal_disclosed");
    }

    private static CompanyOutcome answerStrike(Exchange exchange, UUID id, TerminalAction.AnswerStrike action) {
        Exchange.Result result = exchange.answerStrike(id, action.grant());
        return CompanyOutcome.ifOk(result, action.grant() ? "strike_granting" : "strike_refusing");
    }

    private static CompanyOutcome fundCompany(Exchange exchange, UUID id, TerminalAction.FundCompany action) {
        if (exchange.company(id).isEmpty()) {
            return CompanyOutcome.failed(Exchange.Result.NO_COMPANY);
        }
        long moved = exchange.fundCompany(id, Math.min(action.emeralds(), MAX_TRANSFER_EMERALDS));
        return moved > 0 ? CompanyOutcome.ok("company_funded", List.of(Long.toString(moved)))
                : CompanyOutcome.failed("insufficient_funds");
    }

    private static CompanyOutcome takeProfit(Exchange exchange, UUID id, TerminalAction.TakeProfit action) {
        return takeProfitCents(exchange, id, 0);
    }

    private static CompanyOutcome takeProfitCents(Exchange exchange, UUID id, long wantedCents) {
        PlayerCompany company = exchange.company(id).orElse(null);
        if (company == null) {
            return CompanyOutcome.failed(Exchange.Result.NO_COMPANY);
        }
        if (company.listing().map(Listing::receivership).orElse(false)) {
            return CompanyOutcome.failed(Exchange.Result.IN_RECEIVERSHIP);
        }
        Account owner = exchange.account(id);
        long owedBefore = exchange.corporateTaxOwed(owner);
        long taken = exchange.takeCompanyProfit(id, wantedCents);
        long tax = exchange.corporateTaxOwed(owner) - owedBefore;
        if (taken > 0 && isListed(exchange, id)) {
            return tax > 0 ? CompanyOutcome.ok("profit_taken_shared_taxed", List.of(Money.format(taken), Money.format(tax)))
                    : CompanyOutcome.ok("profit_taken_shared", List.of(Money.format(taken)));
        }
        return taken == 0 ? CompanyOutcome.failed("no_profit")
                : tax > 0 ? CompanyOutcome.ok("profit_taken_taxed", List.of(Money.format(taken), Money.format(tax)))
                : CompanyOutcome.ok("profit_taken", List.of(Money.format(taken)));
    }

    private static CompanyOutcome setDestination(Exchange exchange, UUID id, TerminalAction.SetDestination action) {
        Exchange.Result result = exchange.decide(id, new Voyage.Head(action.destination()));
        return CompanyOutcome.ifOk(result, "destination_set." + action.destination());
    }

    private static CompanyOutcome voyageOrders(Exchange exchange, UUID id, TerminalAction.VoyageOrders action) {
        Exchange.Result result = exchange.decide(id, new Voyage.Orders(action.push()));
        return CompanyOutcome.ifOk(result, action.push() ? "orders_push" : "orders_turn_back");
    }

    private static CompanyOutcome planDig(Exchange exchange, UUID id, TerminalAction.PlanDig action) {
        Exchange.Result result = exchange.decide(id, new Dig.Plan(action.depth(), action.inspect()));
        return CompanyOutcome.ifOk(result, (action.inspect() ? "dig_planned." : "dig_planned_uninspected.") + action.depth());
    }

    private static CompanyOutcome stockShelves(Exchange exchange, UUID id, TerminalAction.StockShelves action) {
        Exchange.Result result = exchange.decide(id, new Shelves.Stock(action.goods()));
        return CompanyOutcome.ifOk(result, "shelves_stocked." + action.goods());
    }

    private static CompanyOutcome pivot(Exchange exchange, UUID id, TerminalAction.Pivot action) {
        Exchange.Result result = exchange.decide(id, new Venture.Pivot(action.pivot()));
        return CompanyOutcome.ifOk(result, action.pivot() ? "pivot_ordered" : "pivot_cancelled");
    }

    private static CompanyOutcome planCrop(Exchange exchange, UUID id, TerminalAction.PlanCrop action) {
        Exchange.Result result = exchange.decide(id, new Harvest.Plan(action.crop(), action.insure()));
        return CompanyOutcome.ifOk(result, (action.insure() ? "crop_planned_insured." : "crop_planned.") + action.crop());
    }

    private static String companyName(Exchange exchange, UUID owner) {
        return exchange.company(owner).map(company -> company.name()).orElse("");
    }

    private static CompanyOutcome goPublic(Exchange exchange, UUID id, TerminalAction.GoPublic action) {
        String name = companyName(exchange, id);
        int premium = action.premiumPercent();
        int carry = action.carryPercent();
        int payout = action.payoutPercent();
        Exchange.Result result = !Listing.validPremium(premium) ? Exchange.Result.BAD_PREMIUM
                : !Listing.validCarry(carry) ? Exchange.Result.BAD_CARRY
                : !Listing.validPayout(payout) ? Exchange.Result.BAD_PAYOUT
                : exchange.goPublic(id, action.ticker(), premium, carry, payout);
        return CompanyOutcome.ifOk(result, "company_listed", name, action.ticker());
    }

    private static CompanyOutcome setPremium(Exchange exchange, UUID id, TerminalAction.SetPremium action) {
        int premium = action.percent();
        Exchange.Result result = !Listing.validPremium(premium) ? Exchange.Result.BAD_PREMIUM : exchange.setIssuePremium(id, premium);
        return CompanyOutcome.ifOk(result, "premium_set", premium + "%");
    }

    private static CompanyOutcome setCarry(Exchange exchange, UUID id, TerminalAction.SetCarry action) {
        int carry = action.percent();
        Exchange.Result result = !Listing.validCarry(carry) ? Exchange.Result.BAD_CARRY : exchange.setCarry(id, carry);
        return CompanyOutcome.ifOk(result, "carry_set", carry + "%");
    }

    private static CompanyOutcome setOffering(Exchange exchange, UUID id, TerminalAction.SetOffering action) {
        Exchange.Result result = exchange.setOffering(id, action.shares());
        if (result != Exchange.Result.OK) {
            return CompanyOutcome.failed(result);
        }
        return action.shares() == 0 ? CompanyOutcome.ok("offering_closed", List.of())
                : CompanyOutcome.ok("offering_opened", List.of());
    }

    private static CompanyOutcome setDividendPolicy(Exchange exchange, UUID id, TerminalAction.SetDividendPolicy action) {
        int payout = action.payoutPercent();
        PlayerCompany before = exchange.company(id).orElse(null);
        int current = before == null ? 0 : before.listing().map(Listing::payoutPercent).orElse(0);
        Exchange.Result result = exchange.setDividendPolicy(id, payout);
        if (result != Exchange.Result.OK) {
            return CompanyOutcome.failed(result);
        }
        return payout < current
                ? CompanyOutcome.ok("payout_scheduled", List.of(payout + "%", Long.toString(Listing.DIVIDEND_NOTICE_DAYS)))
                : CompanyOutcome.ok("payout_set", List.of(payout + "%"));
    }

    private static CompanyOutcome buyback(Exchange exchange, UUID id, TerminalAction.Buyback action) {
        if (action.emeralds() < 0 || action.emeralds() > MAX_TRANSFER_EMERALDS) {
            return CompanyOutcome.failed(Exchange.Result.BAD_QUANTITY);
        }
        PlayerCompany before = exchange.company(id).orElse(null);
        long publicBefore = before == null ? 0 : before.listing().map(Listing::publicShares).orElse(0L);
        long vaultBefore = before == null ? 0 : before.vaultCents();
        Exchange.Result result = exchange.buyback(id, action.emeralds() * Money.CENTS_PER_EMERALD);
        if (result != Exchange.Result.OK) {
            return CompanyOutcome.failed(result);
        }
        PlayerCompany after = exchange.company(id).orElseThrow();
        long retired = publicBefore - after.listing().map(Listing::publicShares).orElse(0L);
        long spent = vaultBefore - after.vaultCents();
        return CompanyOutcome.ok("buyback_done", List.of(Long.toString(retired), Money.format(spent)));
    }

    private static CompanyOutcome takePrivate(Exchange exchange, UUID id, TerminalAction.TakePrivate action) {
        String name = companyName(exchange, id);
        String ticker = exchange.company(id).flatMap(PlayerCompany::listing).map(Listing::ticker).orElse("");
        Exchange.Result result = exchange.takePrivate(id);
        return CompanyOutcome.ifOk(result, "company_taken_private", name, ticker);
    }

    private static CompanyOutcome expand(Exchange exchange, UUID id, TerminalAction.Expand action) {
        String name = companyName(exchange, id);
        if (action.emeralds() < 0 || action.emeralds() > MAX_TRANSFER_EMERALDS) {
            return CompanyOutcome.failed(Exchange.Result.BAD_QUANTITY);
        }
        PlayerCompany company = exchange.company(id).orElse(null);
        long feesBefore = exchange.ledger().total(Ledger.Line.GROWTH_FEES);
        long capitalBefore = company == null ? 0 : company.capitalCents();
        Exchange.Result result = exchange.expandCompany(id, action.emeralds() * Money.CENTS_PER_EMERALD);
        if (result != Exchange.Result.OK) {
            return CompanyOutcome.failed(result);
        }
        PlayerCompany grown = exchange.company(id).orElseThrow();
        return CompanyOutcome.ok("company_expanded", List.of(name, Money.format(grown.capitalCents() - capitalBefore),
                Money.format(exchange.ledger().total(Ledger.Line.GROWTH_FEES) - feesBefore), String.format(Locale.ROOT, "%.2f", grown.scale())));
    }

    private static CompanyOutcome closeCompany(Exchange exchange, UUID id, TerminalAction.CloseCompany action) {
        String name = companyName(exchange, id);
        Exchange.Result result = exchange.closeCompany(id);
        return CompanyOutcome.ifOk(result, "company_closed", name);
    }

    private static void sendCompany(ServerPlayer player) {
        Exchange exchange = ExchangeData.get(player.level().getServer()).exchange();
        TerminalCompany company = exchange.company(player.getUUID())
                .map(owned -> TerminalCompany.of(exchange, owned, player.getUUID()))
                .orElse(exchange.companiesEnabled() ? TerminalCompany.NONE : TerminalCompany.NONE_DISABLED);
        player.connection.send(new ClientboundCustomPayloadPacket(company));
    }

    public static void tick(MinecraftServer server) {
        ExchangeData data = ExchangeData.get(server);
        long clock = server.overworld().getOverworldClockTime();
        welcomeArrivals(server);
        CoverClaims.forgetUnclaimed();
        CardPayments.serving(server);
        ClubMark.tick(server, data.exchange());
        long last = data.lastClock();
        long steps = last < 0 || clock < last ? 0 : clock / TICKS_PER_STEP - last / TICKS_PER_STEP;
        if (last < 0 || clock < last || steps > 0) {
            data.setLastClock(clock);
            data.setDirty();
        }
        advance(server, Math.min(steps, MAX_CATCH_UP));
        // The bell rings by the clock now, as the Terminal's open and closed do, so a night skipped by sleeping rings once, for the open.
        if (MarketBell.observe(server, isMarketOpen(clock))) {
            sendGlance(server);
        }

        if (server.getTickCount() % SESSION_CHECK_INTERVAL == 0) {
            pruneSessions(server);
        }
        answerAsks(server);
    }

    /** Answers this tick's requests for apps' own packets. */
    private static void answerAsks(MinecraftServer server) {
        if (ASKED.isEmpty()) {
            return;
        }
        Exchange exchange = ExchangeData.get(server).exchange();
        List<Map.Entry<UUID, Map<Class<?>, TerminalAction>>> asked = List.copyOf(ASKED.entrySet());
        ASKED.clear();
        for (Map.Entry<UUID, Map<Class<?>, TerminalAction>> entry : asked) {
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null || !hasValidSession(player)) {
                continue;
            }
            for (TerminalAction action : entry.getValue().values()) {
                run(HANDLERS.get(action.getClass()), player, exchange, action);
            }
        }
    }

    /**
     * Moves the market forward, and shows the new prices to everyone at a terminal. The steps stand for the hours up to now, so a
     * long advance runs nights as closed, as the clock would have.
     */
    public static void advance(MinecraftServer server, long steps) {
        if (steps <= 0) {
            return;
        }
        ExchangeData data = ExchangeData.get(server);
        Exchange exchange = data.exchange();
        Market market = exchange.market();
        WorldActivity.collect(server, market);
        long clock = server.overworld().getOverworldClockTime();
        for (long i = 0; i < steps; i++) {
            // Everyone online now was here for the hours being caught up too, and a private company only runs on its owner's days.
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                exchange.markSeen(player.getUUID());
            }
            exchange.step(isCaughtUpStepOpen(clock, steps, i));
        }
        // And on the day the last step ended in: a step that ends at midnight left an online owner looking dormant, their
        // staff out of a rival's reach, until the next hour.
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            exchange.markSeen(player.getUUID());
        }
        data.setDirty();
        if (exchange.takeNewStatement()) {
            if (exchange.ledgerMismatch() != 0) {
                Constants.LOG.error("The emerald ledger is off by {} cents, so some money moved without being recorded", exchange.ledgerMismatch());
            }
            if (exchange.wagesMismatch() != 0) {
                Constants.LOG.error("Company wages are off by {} cents from what staff were paid", exchange.wagesMismatch());
            }
        }
        listingChanged(server);
        Exchange.Winner winner = exchange.takeNewWinner();
        if (winner != null) {
            server.getPlayerList().broadcastSystemMessage(ChatLine.winner(winnerName(winner.name()), Money.format(winner.profit())), false);
        }
    }

    /**
     * Someone who just logged in hears in one line of chat how much happened while they were away and how much of it waits for an answer,
     * and finds it all in their Inbox.
     */
    private static void welcomeArrivals(MinecraftServer server) {
        Set<UUID> now = new HashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            now.add(player.getUUID());
            if (!ONLINE.contains(player.getUUID())) {
                player.connection.send(new ClientboundCustomPayloadPacket(glance(server)));
                ClubMark.welcome(player);
                welcome(player);
            }
        }
        ONLINE.retainAll(now);
        ONLINE.addAll(now);
    }

    private static void welcome(ServerPlayer player) {
        ExchangeData data = ExchangeData.get(player.level().getServer());
        Exchange exchange = data.exchange();
        Account account = opened(exchange, player.getUUID());
        if (account == null) {
            return;
        }
        int waiting = account.noticesWaiting();
        if (waiting == 0) {
            return;
        }
        handOverNotices(player, account, exchange);
        data.setDirty();
        int answers = exchange.waiting(player.getUUID()).total();
        player.sendSystemMessage(ChatLine.welcome(waiting, answers));
    }

    /** Puts what's waiting for a player in their Inbox, and sends it to show at the foot of the Terminal's screen, now or when it's opened. */
    private static void handOverNotices(ServerPlayer player, Account account, Exchange exchange) {
        for (Notice notice : account.takeNotices(exchange.market().currentStep())) {
            player.connection.send(new ClientboundCustomPayloadPacket(new TerminalNotice(notice.key(), notice.args(), notice.urgent())));
        }
    }

    /**
     * Orders filled, margin calls and so on, shown on the Terminal, and into the Inbox. Anything that happened while a player was away waits until
     * they are back, and is then summed up by {@link #welcome}.
     */
    private static void deliverNotices(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        Exchange exchange = ExchangeData.get(server).exchange();
        Account account = opened(exchange, player.getUUID());
        if (account == null) {
            return;
        }
        handOverNotices(player, account, exchange);
        // Goods wait for a player still dead: what they're given would go with the body. They come with the respawn.
        if (player.isAlive()) {
            handOverGoods(player, exchange, account);
        }
        for (String id : account.takeAchievements()) {
            award(player, id);
        }
    }

    /** Grants one of {@link Achievements}' advancements directly, for world-side actions that don't go through an account. */
    public static void award(ServerPlayer player, String id) {
        AdvancementHolder advancement = player.level().getServer().getAdvancements().get(Constants.id(id));
        if (advancement == null) {
            // A datapack may have removed it, which is its right.
            Constants.LOG.debug("No advancement named {}", id);
        } else if (!player.getAdvancements().getOrStartProgress(advancement).isDone()) {
            // One with a second way to earn it (Past Performance's Terminal in the inventory) may be done already, and the
            // client toasts every update to a done advancement, so awarding it again would show it twice.
            player.getAdvancements().award(advancement, ACHIEVED);
        }
    }

    /**
     * The player's account if they have one, or null. Everyone online passes through here every time anyone trades, and everything handed
     * over waits in an account, so someone who never used a Terminal has nothing here; opening one for them would keep it for good, saved
     * and visited every market hour.
     */
    static Account opened(Exchange exchange, UUID player) {
        return exchange.hasAccount(player) ? exchange.account(player) : null;
    }

    /** What a player is owed in goods, which waits in the account while they're dead. */
    private static boolean owesGoods(Account account) {
        return !account.keepsakesOwed().isEmpty() || !account.luxuriesOwed().isEmpty() || account.card().owed()
                || !account.settlementsOwed().isEmpty();
    }

    /** Hands a living player the goods they're owed. */
    private static void handOverGoods(ServerPlayer player, Exchange exchange, Account account) {
        MinecraftServer server = player.level().getServer();
        // A founder's certificate or a trophy, kept while the player was away. Its notice came with it.
        List<Keepsake> keepsakes = account.takeKeepsakes();
        keepsakes.forEach(keepsake -> PlayerItems.give(player, ModContent.keepsakeStack(keepsake)));
        if (!keepsakes.isEmpty()) {
            ExchangeData.get(server).setDirty();
        }
        // Luxuries paid for that didn't fit, or were bought while away.
        if (!account.luxuriesOwed().isEmpty()) {
            handOverLuxuries(player, exchange);
        }
        // A bank card ordered while the inventory was full.
        if (account.card().owed()) {
            handOverCard(player, exchange);
        }
        // A policy's settlements.
        if (!account.settlementsOwed().isEmpty()) {
            account.takeSettlements().stream().map(CoverClaims::stack).filter(stack -> !stack.isEmpty()).forEach(stack -> {
                if (!player.getInventory().add(stack)) {
                    PlayerItems.give(player, stack);
                }
            });
            ExchangeData.get(server).setDirty();
        }
    }

    /** The player is back from the dead: a policy's letters and settlements, and any goods owed while they were dead, are waiting. */
    public static void respawned(ServerPlayer player) {
        Exchange exchange = ExchangeData.get(player.level().getServer()).exchange();
        // Opens no account: most deaths are of players with nothing waiting.
        if (!exchange.hasAccount(player.getUUID())) {
            return;
        }
        Account account = exchange.account(player.getUUID());
        if (account.noticesWaiting() > 0 || owesGoods(account)) {
            deliverNotices(player);
        }
    }

    /** The list of companies changed, so everyone needs the new one along with any settlements it caused. */
    static void listingChanged(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            deliverNotices(player);
        }
        broadcast(server);
        sendGlance(server);
    }

    /** The market at a glance, for the tape and the Terminal's face, from what every player can already see. */
    private static TerminalGlance glance(MinecraftServer server) {
        return TerminalGlance.of(ExchangeData.get(server).exchange(), isMarketOpen(server.overworld().getOverworldClockTime()));
    }

    /** Sends everyone the market at a glance: each market hour, at the open and the close, and when the list of companies changes. */
    static void sendGlance(MinecraftServer server) {
        if (server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }
        ClientboundCustomPayloadPacket packet = new ClientboundCustomPayloadPacket(glance(server));
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.connection.send(packet);
        }
    }

    /**
     * Deposits emeralds directly into a player's account via operator command. Recorded in the ledger as a normal deposit and capped at the
     * account's deposit room.
     *
     * @return how many emeralds went in
     */
    public static long operatorDeposit(ServerPlayer player, long emeralds) {
        ExchangeData data = ExchangeData.get(player.level().getServer());
        Exchange exchange = data.exchange();
        long moved = Math.clamp(emeralds, 0, Math.max(0, exchange.depositRoom(player.getUUID())));
        exchange.deposit(player.getUUID(), moved);
        data.setDirty();
        refreshViewers(player.level().getServer());
        return moved;
    }

    /** Triggers a staff strike at the player's company for operator use. */
    public static Exchange.Result triggerStrike(ServerPlayer player) {
        ExchangeData data = ExchangeData.get(player.level().getServer());
        Exchange.Result result = data.exchange().forceStrike(player.getUUID());
        data.setDirty();
        refreshViewers(player.level().getServer());
        return result;
    }

    /** Brings creative accounting to light at the player's company for operator use. */
    public static Exchange.Result triggerScandal(ServerPlayer player) {
        ExchangeData data = ExchangeData.get(player.level().getServer());
        Exchange.Result result = data.exchange().forceScandal(player.getUUID());
        data.setDirty();
        refreshViewers(player.level().getServer());
        return result;
    }

    /** Result of {@link #foundStarterCompany}. */
    public record StarterCompany(Exchange.Result result, String name, long deposited, int workers, int managers) {
    }

    /**
     * Closes the player's company, if any, and founds a fully staffed company of this type (with a manager where office staff are allowed).
     * Missing capital is deposited first through the exchange's normal calls so the ledger stays balanced.
     */
    public static StarterCompany foundStarterCompany(ServerPlayer player, String typeId) {
        MinecraftServer server = player.level().getServer();
        ExchangeData data = ExchangeData.get(server);
        Exchange exchange = data.exchange();
        UUID owner = player.getUUID();
        BusinessType type = BusinessType.byId(typeId);
        if (type == null) {
            return new StarterCompany(Exchange.Result.UNKNOWN_BUSINESS, "", 0, 0, 0);
        }
        exchange.closeCompany(owner);
        // Start fresh so the same traders can be hired again immediately.
        exchange.forgetCompanyHistory(owner);
        String name = "Starter Firm";
        for (int n = 2; n < 100 && nameTaken(exchange, name); n++) {
            name = "Starter Firm " + n;
        }
        long deposited = 0;
        Exchange.Result result = exchange.foundCompany(owner, type.id(), name, false);
        if (result == Exchange.Result.INSUFFICIENT_FUNDS) {
            long cost = type.capitalCents() + type.feeCents();
            deposited = Math.clamp(Math.ceilDiv(cost, Money.CENTS_PER_EMERALD), 0, Math.max(0, exchange.depositRoom(owner)));
            exchange.deposit(owner, deposited);
            result = exchange.foundCompany(owner, type.id(), name, false);
        }
        int workers = 0;
        int managers = 0;
        if (result == Exchange.Result.OK) {
            for (Person person : exchange.applicants()) {
                if (workers < type.teamSize() && exchange.hire(owner, person.id(), Staff.Role.WORKER) == Exchange.Result.OK) {
                    workers++;
                } else if (type.officeStaff() && managers == 0 && exchange.hire(owner, person.id(), Staff.Role.MANAGER) == Exchange.Result.OK) {
                    managers++;
                }
            }
        }
        data.setDirty();
        refreshViewers(server);
        return new StarterCompany(result, name, deposited, workers, managers);
    }

    private static boolean nameTaken(Exchange exchange, String name) {
        return exchange.companies().values().stream().anyMatch(company -> company.name().equalsIgnoreCase(name));
    }

    /** Sends the current company state to every player at a terminal, after an operator switches companies on or off. */
    public static void refreshCompanies(MinecraftServer server) {
        for (UUID id : SESSIONS.keySet()) {
            ServerPlayer viewer = server.getPlayerList().getPlayer(id);
            if (viewer != null) {
                sendCompany(viewer);
            }
        }
    }

    /** Hands out notices and shows the current prices and news to everyone at a terminal, after something outside an order changed them. */
    public static void refreshViewers(MinecraftServer server) {
        // An operator's command can write notices, as a scandal brought to light does.
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            deliverNotices(player);
        }
        broadcast(server);
        sendGlance(server);
    }

    /** After the hour or an operator's change: everyone at a Terminal, and the app each has open asks again for its own packet. */
    private static void broadcast(MinecraftServer server) {
        broadcast(server, null, null);
    }

    /**
     * Everyone at a Terminal but {@code except} is sent the new prices. The parts every viewer sees alike are built once, not once a
     * viewer: they count every account's holding in every stock, so building them for each viewer cost as much as a server tick.
     *
     * @param refresh who should also have the app on screen ask again for its own packet, or null for everyone
     */
    private static void broadcast(MinecraftServer server, UUID except, Set<UUID> refresh) {
        Exchange exchange = ExchangeData.get(server).exchange();
        long clock = server.overworld().getOverworldClockTime();
        TerminalUpdates.Shared shared = null;
        for (UUID id : SESSIONS.keySet()) {
            ServerPlayer viewer = server.getPlayerList().getPlayer(id);
            if (viewer != null && !id.equals(except)) {
                if (shared == null) {
                    shared = TerminalUpdates.shared(exchange);
                }
                TerminalUpdate.Answer answer = refresh == null || refresh.contains(id) ? TerminalUpdate.Answer.REFRESH : TerminalUpdate.Answer.QUIET;
                send(viewer, TerminalUpdates.update(exchange, id, shared, TerminalUpdate.Opens.NOTHING, clock, answer));
            }
        }
    }

    private static void pruneSessions(MinecraftServer server) {
        // Players who log out are removed here too, so no loader-specific disconnect event is needed.
        for (UUID id : List.copyOf(SESSIONS.keySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                SESSIONS.remove(id);
                LIMIT.forget(id);
            } else if (!hasValidSession(player)) {
                close(player);
            }
        }
    }

    private static void close(ServerPlayer player) {
        SESSIONS.remove(player.getUUID());
        player.connection.send(new ClientboundCustomPayloadPacket(new TerminalClosed()));
    }

    private static boolean hasValidSession(ServerPlayer player) {
        Session session = SESSIONS.get(player.getUUID());
        // The block last: reading it would load the chunk of a Terminal the player has left far behind.
        return session != null
                && player.isAlive()
                && session.dimension() == player.level().dimension()
                && session.pos().distToCenterSqr(player.position()) <= MAX_DISTANCE_SQUARED
                && player.level().isLoaded(session.pos())
                && ModContent.isTerminal(player.level().getBlockState(session.pos()));
    }

    private static TerminalUpdate update(ServerPlayer player, TerminalUpdate.Opens opens, TerminalUpdate.Answer answer) {
        MinecraftServer server = player.level().getServer();
        return TerminalUpdates.update(ExchangeData.get(server).exchange(), player.getUUID(), opens, server.overworld().getOverworldClockTime(), answer);
    }

    private static Component winnerName(String name) {
        return name.isEmpty() ? Component.translatable("emeraldstreet.rankings.anonymous") : Component.literal(name);
    }

    private static void sendRankings(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        Exchange exchange = ExchangeData.get(server).exchange();
        int now = server.getTickCount();
        if (cachedRankings == null || now < rankingsTick || now - rankingsTick >= RANKINGS_MAX_AGE_TICKS) {
            cachedRankings = exchange.rankings();
            rankingsTick = now;
        }
        List<TerminalRankings.Board> boards = new ArrayList<>();
        for (Rankings.Board board : cachedRankings.boards()) {
            List<TerminalRankings.Row> rows = board.entries().stream().limit(RANKING_ROWS)
                    .map(entry -> new TerminalRankings.Row(entry.name(), entry.amount(), exchange.luxuryPaidUp(entry.player(), Luxury.EMERALD_CLUB))).toList();
            int rank = 0;
            long amount = 0;
            for (int i = 0; i < board.entries().size(); i++) {
                if (board.entries().get(i).player().equals(player.getUUID())) {
                    rank = i + 1;
                    amount = board.entries().get(i).amount();
                }
            }
            boards.add(new TerminalRankings.Board(board.id(), rows, rank, amount));
        }
        Exchange.Winner winner = exchange.weekWinner();
        long trophyWeek = exchange.hasAccount(player.getUUID())
                ? exchange.account(player.getUUID()).unclaimedTrophy().map(Keepsake::date).orElse(0L)
                : 0L;
        player.connection.send(new ClientboundCustomPayloadPacket(
                new TerminalRankings(boards, winner == null ? "" : winner.name(), winner == null ? 0 : winner.profit(), trophyWeek)));
    }

    private static void send(ServerPlayer player, TerminalUpdate update) {
        player.connection.send(new ClientboundCustomPayloadPacket(update));
    }

    private static long takeEmeralds(ServerPlayer player, long wanted) {
        Inventory inventory = player.getInventory();
        long remaining = Math.max(0, wanted);
        for (int slot = 0; slot < inventory.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.is(Items.EMERALD)) {
                int taken = (int) Math.min(remaining, stack.getCount());
                stack.shrink(taken);
                remaining -= taken;
            }
        }
        inventory.setChanged();
        return Math.max(0, wanted) - remaining;
    }

    private static void giveEmeralds(ServerPlayer player, long count) {
        long remaining = count;
        while (remaining > 0) {
            int size = (int) Math.min(remaining, Items.EMERALD.getDefaultMaxStackSize());
            ItemStack stack = new ItemStack(Items.EMERALD, size);
            remaining -= size;
            // A full inventory must not eat the money.
            PlayerItems.give(player, stack);
        }
    }
}
