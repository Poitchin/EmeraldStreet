package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.PendingOrder;
import com.github.poitchin.emeraldstreet.market.Staff;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A client's request: one record for each thing a player can ask of the terminal, sent as one custom payload whose first field is the
 * action's ID. Everything in it is untrusted: the server re-checks it all before acting.
 *
 * <p>The records hold no static fields, and every codec lives in {@link #KINDS}, so loading a record never needs this interface's
 * fields to be set up first.
 */
public sealed interface TerminalAction extends CustomPacketPayload {
    /** The terminal was closed. The only action that needs no session. */
    record Close() implements TerminalAction {
    }

    record AskRankings() implements TerminalAction {
    }

    record AskStatement() implements TerminalAction {
    }

    /** Asks for the player's company. */
    record AskCompany() implements TerminalAction {
    }

    record Deposit(long emeralds) implements TerminalAction {
    }

    record Withdraw(long emeralds) implements TerminalAction {
    }

    /** Orders a bank card, or a replacement for the one the account has, which is refused from then on. */
    record OrderCard(String design) implements TerminalAction {
    }

    /** Cancels the account's bank card: no card of theirs pays for anything until they order another. */
    record CancelCard() implements TerminalAction {
    }

    /** Sets how many whole emeralds a day the account's cards may spend, 0 for no limit. */
    record SetCardLimit(long emeraldsPerDay) implements TerminalAction {
    }

    /** Asks for this account's recent cash movements, for the Bank's Activity view. */
    record AskActivity() implements TerminalAction {
    }

    /** The player is looking at their Inbox, which clears its badge. */
    record ReadInbox() implements TerminalAction {
    }

    /** The player clicked a notice at the foot of the screen, so has read that one, which takes it off the Inbox's badge. */
    record ReadNotice(String key, List<String> args) implements TerminalAction {
    }

    /** Buys, or covers a short in the same ticker. Never borrows. */
    record Buy(String ticker, long shares) implements TerminalAction {
    }

    record Sell(String ticker, long shares) implements TerminalAction {
    }

    record SellShort(String ticker, long shares) implements TerminalAction {
    }

    record MarginBuy(String ticker, long shares) implements TerminalAction {
    }

    /** A limit or stop order, triggered at {@code triggerCents}. */
    record PlaceOrder(PendingOrder.Type orderType, String ticker, long shares, long triggerCents) implements TerminalAction {
    }

    record CancelOrder(long order) implements TerminalAction {
    }

    /** A price alert on this stock at this price; the server works out whether the price has to rise or fall to it. */
    record SetAlert(String ticker, long cents) implements TerminalAction {
    }

    record ClearAlert(String ticker, long cents) implements TerminalAction {
    }

    /** Stars a stock in the player's Market list, or takes its star away. */
    record SetFavourite(String ticker, boolean starred) implements TerminalAction {
    }

    /** {@code business} is the {@code BusinessType}'s ID, and {@code borrow} asks for a small business loan. */
    record FoundCompany(String name, String business, boolean borrow) implements TerminalAction {
    }

    /** {@code person} is the stand-in ID clients know them by ({@code Exchange.shownId}), never their own ID. */
    record Hire(UUID person, Staff.Role role) implements TerminalAction {
    }

    /** {@code person} is the stand-in ID clients know them by ({@code Exchange.shownId}), never their own ID. */
    record Fire(UUID person) implements TerminalAction {
    }

    /** Pays from the company vault to check a candidate's or rival employee's references. {@code person} is their stand-in ID ({@code Exchange.shownId}). */
    record CheckReference(UUID person) implements TerminalAction {
    }

    /** Reassigns an existing employee to an open slot in another role. {@code person} is their stand-in ID ({@code Exchange.shownId}). */
    record TransferRole(UUID person, Staff.Role role) implements TerminalAction {
    }

    /** Pays a one-off retention bonus from the company vault to lift an employee's morale. {@code person} is their stand-in ID ({@code Exchange.shownId}). */
    record PayBonus(UUID person) implements TerminalAction {
    }

    record FundCompany(long emeralds) implements TerminalAction {
    }

    record TakeProfit() implements TerminalAction {
    }

    record CloseCompany() implements TerminalAction {
    }

    /** {@code destination} is the {@code Voyage.Destination}'s ID. */
    record SetDestination(String destination) implements TerminalAction {
    }

    record VoyageOrders(boolean push) implements TerminalAction {
    }

    /** {@code crop} is the {@code Harvest.Crop}'s ID for next season. */
    record PlanCrop(String crop, boolean insure) implements TerminalAction {
    }

    /** {@code depth} is the {@code Dig.Depth}'s ID. */
    record PlanDig(String depth, boolean inspect) implements TerminalAction {
    }

    /** {@code goods} is the {@code Shelves.Goods}'s ID. */
    record StockShelves(String goods) implements TerminalAction {
    }

    /** Orders a pivot, or calls one off. */
    record Pivot(boolean pivot) implements TerminalAction {
    }

    /** {@code person} is their stand-in ID ({@code Exchange.shownId}), and {@code requestCents} is the pay they asked for, as the client saw it. */
    record AnswerRaise(UUID person, boolean grant, long requestCents) implements TerminalAction {
    }

    /** Premium, carry and automatic payday dividend payout policy, all in percent. */
    record GoPublic(String ticker, int premiumPercent, int carryPercent, int payoutPercent) implements TerminalAction {
    }

    record SetPremium(int percent) implements TerminalAction {
    }

    /** Lowers the founder's carry on the player's listed company. */
    record SetCarry(int percent) implements TerminalAction {
    }

    /** Sets primary offering share cap (-1 = open/all available, 0 = closed, >0 = capped). */
    record SetOffering(long shares) implements TerminalAction {
    }

    /** Sets automatic payday dividend payout percent (0, 25, 50, or 75). Lowering schedules a 7-day notice period. */
    record SetDividendPolicy(int payoutPercent) implements TerminalAction {
    }

    /** Voluntary vault buyback up to {@code emeralds} (0 = all spare buyback room), sweeping resting asks at or below book value. */
    record Buyback(long emeralds) implements TerminalAction {
    }

    /** Places a limit bid or limit ask on a listed player company's P2P order book. */
    record PlaceBookOrder(String ticker, boolean buy, long shares, long priceCents) implements TerminalAction {
    }

    /** Cancels a resting order on the P2P order book and refunds any remaining escrowed bid cash. */
    record CancelBookOrder(long order) implements TerminalAction {
    }

    /** Takes the player's listed company private again, buying out any public shareholders at 110% of book value. */
    record TakePrivate() implements TerminalAction {
    }

    /**
     * Grows the player's company by locking this many emeralds of spare money in its vault into its capital, paying the growth fee
     * from the vault too, or by as much as the spare money allows if it's 0.
     */
    record Expand(long emeralds) implements TerminalAction {
    }

    /** Offers a job to someone at a rival's company, for a day's pay in cents. {@code person} is their stand-in ID ({@code Exchange.shownId}). */
    record Poach(UUID person, Staff.Role role, long payCents) implements TerminalAction {
    }

    /** Matches a rival's offer or lets them go. {@code person} is their stand-in ID ({@code Exchange.shownId}), and {@code offerCents} is the offer as the client saw it. */
    record AnswerPoach(UUID person, boolean match, long offerCents) implements TerminalAction {
    }

    /** Covers up the accountant's fraud, or discloses it. */
    record AnswerScandal(boolean coverUp) implements TerminalAction {
    }

    /** Grants the striking staff's demands, or refuses them. */
    record AnswerStrike(boolean grant) implements TerminalAction {
    }

    /**
     * Prints a certificate of the player's shares in a company, on a sheet of paper or a paper from their inventory. It's decoration and
     * changes no account.
     */
    record PrintCertificate(String ticker) implements TerminalAction {
    }

    /** Claims the player's latest unclaimed Trader of the Week trophy from the Rankings board. Decoration only. */
    record ClaimTrophy() implements TerminalAction {
    }

    /**
     * Buys one of the Shop's luxuries. {@code priceCents} is the price as the client saw it, luxury tax included, so that a price or a tax
     * changed meanwhile is refused rather than charged. Never borrows.
     */
    record ShopBuy(String luxury, long priceCents) implements TerminalAction {
    }

    /** Stops a luxury's weekly charge after the week already paid, or starts it again. */
    record ShopRenew(String luxury, boolean renew) implements TerminalAction {
    }

    /**
     * Agrees to the account agreement a new player's Terminal shows, which opens their account. Until then every other request but closing
     * is refused.
     */
    record Sign() implements TerminalAction {
    }

    /** An action's stable ID on the wire, its record and its codec. */
    record Kind<A extends TerminalAction>(String id, Class<A> type, StreamCodec<ByteBuf, A> codec) {
    }

    /** Free text from the client: tickers, names and IDs. */
    int MAX_TEXT = 48;
    /** A luxury's namespaced ID, matching {@code Luxury.MAX_ID_LENGTH} and {@code TerminalUpdate.Shelf}. */
    int MAX_LUXURY_ID = 128;
    int MAX_ID = 32;

    List<Kind<?>> KINDS = Codecs.kinds();
    Map<String, Kind<?>> BY_ID = Codecs.byId(KINDS);
    Map<Class<?>, Kind<?>> BY_TYPE = Codecs.byType(KINDS);

    Type<TerminalAction> TYPE = new Type<>(Constants.id("terminal_action"));
    StreamCodec<ByteBuf, TerminalAction> STREAM_CODEC = ByteBufCodecs.stringUtf8(MAX_ID).dispatch(TerminalAction::id, Codecs::codec);

    /** This action's ID on the wire. */
    default String id() {
        return BY_TYPE.get(getClass()).id();
    }

    @Override
    default Type<TerminalAction> type() {
        return TYPE;
    }

    /** Builds the table. Reads nothing from {@link TerminalAction}'s fields, which aren't set up yet while it runs. */
    final class Codecs {
        private Codecs() {
        }

        private static final StreamCodec<ByteBuf, String> TEXT = ByteBufCodecs.stringUtf8(MAX_TEXT);
        private static final StreamCodec<ByteBuf, String> LUXURY = ByteBufCodecs.stringUtf8(MAX_LUXURY_ID);

        private static List<Kind<?>> kinds() {
            return List.of(
                    unit("close", Close.class, new Close()),
                    unit("rankings", AskRankings.class, new AskRankings()),
                    unit("statement", AskStatement.class, new AskStatement()),
                    unit("company", AskCompany.class, new AskCompany()),
                    new Kind<>("deposit", Deposit.class, StreamCodec.composite(ByteBufCodecs.VAR_LONG, Deposit::emeralds, Deposit::new)),
                    new Kind<>("withdraw", Withdraw.class, StreamCodec.composite(ByteBufCodecs.VAR_LONG, Withdraw::emeralds, Withdraw::new)),
                    new Kind<>("order_card", OrderCard.class, StreamCodec.composite(TEXT, OrderCard::design, OrderCard::new)),
                    unit("cancel_card", CancelCard.class, new CancelCard()),
                    new Kind<>("card_limit", SetCardLimit.class, StreamCodec.composite(ByteBufCodecs.VAR_LONG, SetCardLimit::emeraldsPerDay, SetCardLimit::new)),
                    unit("ask_activity", AskActivity.class, new AskActivity()),
                    unit("read_inbox", ReadInbox.class, new ReadInbox()),
                    new Kind<>("read_notice", ReadNotice.class, StreamCodec.composite(
                            ByteBufCodecs.stringUtf8(TextLimits.LINE), ReadNotice::key,
                            ByteBufCodecs.stringUtf8(TextLimits.MESSAGE).apply(ByteBufCodecs.list(8)), ReadNotice::args, ReadNotice::new)),
                    new Kind<>("buy", Buy.class, StreamCodec.composite(TEXT, Buy::ticker, ByteBufCodecs.VAR_LONG, Buy::shares, Buy::new)),
                    new Kind<>("sell", Sell.class, StreamCodec.composite(TEXT, Sell::ticker, ByteBufCodecs.VAR_LONG, Sell::shares, Sell::new)),
                    new Kind<>("short", SellShort.class, StreamCodec.composite(TEXT, SellShort::ticker, ByteBufCodecs.VAR_LONG, SellShort::shares, SellShort::new)),
                    new Kind<>("margin_buy", MarginBuy.class,
                            StreamCodec.composite(TEXT, MarginBuy::ticker, ByteBufCodecs.VAR_LONG, MarginBuy::shares, MarginBuy::new)),
                    new Kind<>("place_order", PlaceOrder.class, StreamCodec.composite(
                            enumOf(PendingOrder.Type.class), PlaceOrder::orderType,
                            TEXT, PlaceOrder::ticker,
                            ByteBufCodecs.VAR_LONG, PlaceOrder::shares,
                            ByteBufCodecs.VAR_LONG, PlaceOrder::triggerCents,
                            PlaceOrder::new)),
                    new Kind<>("cancel_order", CancelOrder.class, StreamCodec.composite(ByteBufCodecs.VAR_LONG, CancelOrder::order, CancelOrder::new)),
                    new Kind<>("set_alert", SetAlert.class,
                            StreamCodec.composite(TEXT, SetAlert::ticker, ByteBufCodecs.VAR_LONG, SetAlert::cents, SetAlert::new)),
                    new Kind<>("clear_alert", ClearAlert.class,
                            StreamCodec.composite(TEXT, ClearAlert::ticker, ByteBufCodecs.VAR_LONG, ClearAlert::cents, ClearAlert::new)),
                    new Kind<>("set_favourite", SetFavourite.class,
                            StreamCodec.composite(TEXT, SetFavourite::ticker, ByteBufCodecs.BOOL, SetFavourite::starred, SetFavourite::new)),
                    new Kind<>("found_company", FoundCompany.class, StreamCodec.composite(
                            TEXT, FoundCompany::name,
                            TEXT, FoundCompany::business,
                            ByteBufCodecs.BOOL, FoundCompany::borrow,
                            FoundCompany::new)),
                    new Kind<>("hire", Hire.class, StreamCodec.composite(UUIDUtil.STREAM_CODEC, Hire::person, enumOf(Staff.Role.class), Hire::role, Hire::new)),
                    new Kind<>("fire", Fire.class, StreamCodec.composite(UUIDUtil.STREAM_CODEC, Fire::person, Fire::new)),
                    new Kind<>("check_reference", CheckReference.class,
                            StreamCodec.composite(UUIDUtil.STREAM_CODEC, CheckReference::person, CheckReference::new)),
                    new Kind<>("transfer_role", TransferRole.class,
                            StreamCodec.composite(UUIDUtil.STREAM_CODEC, TransferRole::person, enumOf(Staff.Role.class), TransferRole::role, TransferRole::new)),
                    new Kind<>("pay_bonus", PayBonus.class,
                            StreamCodec.composite(UUIDUtil.STREAM_CODEC, PayBonus::person, PayBonus::new)),
                    new Kind<>("fund_company", FundCompany.class, StreamCodec.composite(ByteBufCodecs.VAR_LONG, FundCompany::emeralds, FundCompany::new)),
                    unit("take_profit", TakeProfit.class, new TakeProfit()),
                    unit("close_company", CloseCompany.class, new CloseCompany()),
                    new Kind<>("set_destination", SetDestination.class,
                            StreamCodec.composite(TEXT, SetDestination::destination, SetDestination::new)),
                    new Kind<>("voyage_orders", VoyageOrders.class, StreamCodec.composite(ByteBufCodecs.BOOL, VoyageOrders::push, VoyageOrders::new)),
                    new Kind<>("plan_crop", PlanCrop.class,
                            StreamCodec.composite(TEXT, PlanCrop::crop, ByteBufCodecs.BOOL, PlanCrop::insure, PlanCrop::new)),
                    new Kind<>("plan_dig", PlanDig.class,
                            StreamCodec.composite(TEXT, PlanDig::depth, ByteBufCodecs.BOOL, PlanDig::inspect, PlanDig::new)),
                    new Kind<>("stock_shelves", StockShelves.class, StreamCodec.composite(TEXT, StockShelves::goods, StockShelves::new)),
                    new Kind<>("pivot", Pivot.class, StreamCodec.composite(ByteBufCodecs.BOOL, Pivot::pivot, Pivot::new)),
                    new Kind<>("answer_raise", AnswerRaise.class, StreamCodec.composite(
                            UUIDUtil.STREAM_CODEC, AnswerRaise::person,
                            ByteBufCodecs.BOOL, AnswerRaise::grant,
                            ByteBufCodecs.VAR_LONG, AnswerRaise::requestCents,
                            AnswerRaise::new)),
                    new Kind<>("go_public", GoPublic.class, StreamCodec.composite(
                            TEXT, GoPublic::ticker,
                            ByteBufCodecs.VAR_INT, GoPublic::premiumPercent,
                            ByteBufCodecs.VAR_INT, GoPublic::carryPercent,
                            ByteBufCodecs.VAR_INT, GoPublic::payoutPercent,
                            GoPublic::new)),
                    new Kind<>("set_premium", SetPremium.class, StreamCodec.composite(ByteBufCodecs.VAR_INT, SetPremium::percent, SetPremium::new)),
                    new Kind<>("set_carry", SetCarry.class, StreamCodec.composite(ByteBufCodecs.VAR_INT, SetCarry::percent, SetCarry::new)),
                    new Kind<>("set_offering", SetOffering.class, StreamCodec.composite(ByteBufCodecs.VAR_LONG, SetOffering::shares, SetOffering::new)),
                    new Kind<>("set_dividend_policy", SetDividendPolicy.class,
                            StreamCodec.composite(ByteBufCodecs.VAR_INT, SetDividendPolicy::payoutPercent, SetDividendPolicy::new)),
                    new Kind<>("buyback", Buyback.class, StreamCodec.composite(ByteBufCodecs.VAR_LONG, Buyback::emeralds, Buyback::new)),
                    new Kind<>("place_book_order", PlaceBookOrder.class, StreamCodec.composite(
                            TEXT, PlaceBookOrder::ticker,
                            ByteBufCodecs.BOOL, PlaceBookOrder::buy,
                            ByteBufCodecs.VAR_LONG, PlaceBookOrder::shares,
                            ByteBufCodecs.VAR_LONG, PlaceBookOrder::priceCents,
                            PlaceBookOrder::new)),
                    new Kind<>("cancel_book_order", CancelBookOrder.class,
                            StreamCodec.composite(ByteBufCodecs.VAR_LONG, CancelBookOrder::order, CancelBookOrder::new)),
                    unit("take_private", TakePrivate.class, new TakePrivate()),
                    new Kind<>("expand", Expand.class, StreamCodec.composite(ByteBufCodecs.VAR_LONG, Expand::emeralds, Expand::new)),
                    new Kind<>("poach", Poach.class, StreamCodec.composite(
                            UUIDUtil.STREAM_CODEC, Poach::person,
                            enumOf(Staff.Role.class), Poach::role,
                            ByteBufCodecs.VAR_LONG, Poach::payCents,
                            Poach::new)),
                    new Kind<>("answer_poach", AnswerPoach.class, StreamCodec.composite(
                            UUIDUtil.STREAM_CODEC, AnswerPoach::person,
                            ByteBufCodecs.BOOL, AnswerPoach::match,
                            ByteBufCodecs.VAR_LONG, AnswerPoach::offerCents,
                            AnswerPoach::new)),
                    new Kind<>("answer_scandal", AnswerScandal.class,
                            StreamCodec.composite(ByteBufCodecs.BOOL, AnswerScandal::coverUp, AnswerScandal::new)),
                    new Kind<>("answer_strike", AnswerStrike.class,
                            StreamCodec.composite(ByteBufCodecs.BOOL, AnswerStrike::grant, AnswerStrike::new)),
                    new Kind<>("print_certificate", PrintCertificate.class,
                            StreamCodec.composite(TEXT, PrintCertificate::ticker, PrintCertificate::new)),
                    unit("claim_trophy", ClaimTrophy.class, new ClaimTrophy()),
                    new Kind<>("shop_buy", ShopBuy.class,
                            StreamCodec.composite(LUXURY, ShopBuy::luxury, ByteBufCodecs.VAR_LONG, ShopBuy::priceCents, ShopBuy::new)),
                    new Kind<>("shop_renew", ShopRenew.class,
                            StreamCodec.composite(LUXURY, ShopRenew::luxury, ByteBufCodecs.BOOL, ShopRenew::renew, ShopRenew::new)),
                    unit("sign", Sign.class, new Sign()));
        }

        private static <A extends TerminalAction> Kind<A> unit(String id, Class<A> type, A instance) {
            return new Kind<>(id, type, StreamCodec.unit(instance));
        }

        /** By ordinal. Both ends run the same mod, and anything out of range is refused before it reaches the server's handlers. */
        private static <E extends Enum<E>> StreamCodec<ByteBuf, E> enumOf(Class<E> type) {
            E[] values = type.getEnumConstants();
            return ByteBufCodecs.VAR_INT.map(index -> {
                if (index < 0 || index >= values.length) {
                    throw new DecoderException("No " + type.getSimpleName() + " number " + index);
                }
                return values[index];
            }, Enum::ordinal);
        }

        private static Map<String, Kind<?>> byId(List<Kind<?>> kinds) {
            Map<String, Kind<?>> map = new HashMap<>();
            for (Kind<?> kind : kinds) {
                if (map.put(kind.id(), kind) != null) {
                    throw new IllegalStateException("Two terminal actions are called " + kind.id());
                }
            }
            return Map.copyOf(map);
        }

        private static Map<Class<?>, Kind<?>> byType(List<Kind<?>> kinds) {
            Map<Class<?>, Kind<?>> map = new HashMap<>();
            for (Kind<?> kind : kinds) {
                map.put(kind.type(), kind);
            }
            return Map.copyOf(map);
        }

        private static StreamCodec<ByteBuf, ? extends TerminalAction> codec(String id) {
            Kind<?> kind = BY_ID.get(id);
            if (kind == null) {
                throw new DecoderException("No terminal action called " + id);
            }
            return kind.codec();
        }
    }
}
