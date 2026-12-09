package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Ledger;
import com.github.poitchin.emeraldstreet.market.Luxury;
import com.github.poitchin.emeraldstreet.market.Market;
import com.github.poitchin.emeraldstreet.market.MarketEvent;
import com.github.poitchin.emeraldstreet.market.Ministry;
import com.github.poitchin.emeraldstreet.market.News;
import com.github.poitchin.emeraldstreet.market.Story;
import com.github.poitchin.emeraldstreet.market.PlayerCompany;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.Trader;
import com.github.poitchin.emeraldstreet.market.Treasury;
import com.github.poitchin.emeraldstreet.network.NewsText;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Operator commands for configuring and administering the market. */
public final class ModCommands {
    private ModCommands() {
    }

    /**
     * A feature an operator switches on and off, by two words under its command. Each saves the exchange, refreshes open Terminals, and says so.
     */
    private record Switch(String on, String off, String onKey, String offKey, boolean refreshesCompanies,
                          BiConsumer<Exchange, Boolean> set) {
        private static final Switch COMPANIES = new Switch("enable", "disable", "emeraldstreet.command.companies_enabled",
                "emeraldstreet.command.companies_disabled", true, Exchange::setCompaniesEnabled);
        private static final Switch TAX = onOff("tax", Exchange::setTaxEnabled);
        private static final Switch LOANS = onOff("loans", Exchange::setLoansEnabled);
        private static final Switch POLICIES = onOff("policies", Exchange::setMinistryEnabled);

        private static Switch onOff(String name, BiConsumer<Exchange, Boolean> set) {
            return new Switch("on", "off", "emeraldstreet.command." + name + "_on", "emeraldstreet.command." + name + "_off", false, set);
        }

        LiteralArgumentBuilder<CommandSourceStack> command(boolean enabled) {
            return Commands.literal(enabled ? on : off).executes(context -> {
                CommandSourceStack source = context.getSource();
                ExchangeData data = ExchangeData.get(source.getServer());
                set.accept(data.exchange(), enabled);
                data.setDirty();
                TerminalService.refreshViewers(source.getServer());
                if (refreshesCompanies) {
                    TerminalService.refreshCompanies(source.getServer());
                }
                source.sendSuccess(() -> Component.translatable(enabled ? onKey : offKey), true);
                return 1;
            });
        }
    }

    /** {@code policies enact}: a measure by its ID, refused with {@code refusedKey} when the exchange says no. */
    private static LiteralArgumentBuilder<CommandSourceStack> measureCommand(String name, BiFunction<Exchange, Ministry.Measure, News> act,
                                                                             String refusedKey) {
        return Commands.literal(name)
                .then(Commands.argument("measure", StringArgumentType.word())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                Arrays.stream(Ministry.Measure.values()).map(Ministry.Measure::id), builder))
                        .executes(context -> {
                            CommandSourceStack source = context.getSource();
                            String id = StringArgumentType.getString(context, "measure");
                            Optional<Ministry.Measure> measure = Ministry.Measure.byId(id);
                            if (measure.isEmpty()) {
                                source.sendFailure(Component.translatable("emeraldstreet.command.unknown_policy", id));
                                return 0;
                            }
                            ExchangeData data = ExchangeData.get(source.getServer());
                            News headline = act.apply(data.exchange(), measure.get());
                            if (headline == null) {
                                source.sendFailure(Component.translatable(refusedKey));
                                return 0;
                            }
                            data.setDirty();
                            told(source, headline);
                            TerminalService.refreshViewers(source.getServer());
                            return 1;
                        }));
    }

    /** {@code scandal} and {@code strike}: triggers one on the running player's company, then says so with {@code emeraldstreet.command.<name>}. */
    private static LiteralArgumentBuilder<CommandSourceStack> companyEventCommand(String name, Function<ServerPlayer, Exchange.Result> trigger) {
        return Commands.literal(name).executes(context -> {
            Exchange.Result result = trigger.apply(context.getSource().getPlayerOrException());
            if (result != Exchange.Result.OK) {
                context.getSource().sendFailure(status(result));
                return 0;
            }
            context.getSource().sendSuccess(() -> Component.translatable("emeraldstreet.command." + name), true);
            return 1;
        });
    }

    private static Component status(Exchange.Result result) {
        return Component.translatable("emeraldstreet.status." + TerminalService.statusOf(result));
    }

    /** Each of these leaves the other setting as it is. */
    private static LiteralArgumentBuilder<CommandSourceStack> traderSetting(String name, Boolean enabled, Boolean shown) {
        return Commands.literal(name).executes(context -> {
            CommandSourceStack source = context.getSource();
            ExchangeData data = ExchangeData.get(source.getServer());
            Exchange exchange = data.exchange();
            exchange.setTraders(enabled != null ? enabled : exchange.tradersEnabled(), shown != null ? shown : exchange.tradersShown());
            data.setDirty();
            source.sendSuccess(() -> Component.translatable("emeraldstreet.command.traders_" + name), true);
            return 1;
        });
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("emeraldstreet")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("prices").executes(context -> {
                    CommandSourceStack source = context.getSource();
                    Market market = ExchangeData.get(source.getServer()).exchange().market();
                    for (Market.Stock stock : market.stocks()) {
                        source.sendSuccess(() -> Component.literal(
                                stock.company().ticker() + ": " + Money.format(stock.midCents())), false);
                    }
                    return 1;
                }))
                .then(Commands.literal("ledger").executes(context -> {
                    CommandSourceStack source = context.getSource();
                    Exchange exchange = ExchangeData.get(source.getServer()).exchange();
                    Ledger ledger = exchange.ledger();
                    for (Ledger.Line line : Ledger.Line.values()) {
                        source.sendSuccess(() -> Component.literal(line.id() + ": " + Money.format(ledger.total(line))), false);
                    }
                    Ledger.Audit audit = exchange.audit();
                    source.sendSuccess(() -> Component.literal("vault: " + Money.format(ledger.vault())), false);
                    source.sendSuccess(() -> Component.literal("net_created: " + Money.format(ledger.netCreated())), false);
                    source.sendSuccess(() -> Component.literal("cash: " + Money.format(audit.cash())), false);
                    if (audit.valued()) {
                        source.sendSuccess(() -> Component.literal("positions: " + Money.format(audit.positions())), false);
                        source.sendSuccess(() -> Component.literal("debts: " + Money.format(audit.debts())), false);
                        source.sendSuccess(() -> Component.literal("promises: " + Money.format(audit.promises())), false);
                        source.sendSuccess(() -> Component.literal("conjured: " + Money.format(audit.promises() - ledger.vault())), false);
                    }
                    source.sendSuccess(() -> Component.literal("mismatch: " + Money.format(exchange.ledgerMismatch())), false);
                    return 1;
                }))
                .then(Commands.literal("traders")
                        .executes(context -> {
                            CommandSourceStack source = context.getSource();
                            Exchange exchange = ExchangeData.get(source.getServer()).exchange();
                            source.sendSuccess(() -> Component.literal("enabled: " + exchange.tradersEnabled() + ", shown: " + exchange.tradersShown()), false);
                            for (Trader trader : exchange.traders()) {
                                Trader.Record record = trader.record();
                                source.sendSuccess(() -> Component.literal(trader.name() + " (" + trader.personality()
                                        + (exchange.retired(trader) ? ", retired" : "") + "): "
                                        + Money.format(exchange.margin(trader.id()).value()) + ", " + record.weeksTraded() + " weeks, best " + Money.format(record.bestWeekProfit())
                                        + ", worst " + Money.format(record.worstWeekProfit()) + ", " + record.bankruptcies() + " bankruptcies, "
                                        + record.employeeOfTheWeek() + " wins"), false);
                            }
                            Ledger book = exchange.traderBook();
                            source.sendSuccess(() -> Component.literal("staked: " + Money.format(book.total(Ledger.Line.DEPOSITED))
                                    + ", wages_earned: " + Money.format(book.total(Ledger.Line.WAGES_EARNED))
                                    + ", hired_wages: " + Money.format(book.total(Ledger.Line.HIRED_WAGES))
                                    + ", net_created: " + Money.format(book.netCreated())), false);
                            return exchange.traders().size();
                        })
                        .then(traderSetting("on", true, null))
                        .then(traderSetting("off", false, null))
                        .then(traderSetting("show", null, true))
                        .then(traderSetting("hide", null, false)))
                .then(Commands.literal("luxuries").executes(context -> {
                    CommandSourceStack source = context.getSource();
                    Exchange exchange = ExchangeData.get(source.getServer()).exchange();
                    source.sendSuccess(() -> Component.literal("count: " + exchange.luxuries().size()), false);
                    for (Luxury luxury : exchange.luxuries()) {
                        String stacks = LuxuryCatalog.describe(luxury.id());
                        source.sendSuccess(() -> Component.literal(luxury.id() + ": " + Money.format(exchange.luxuryPrice(luxury))
                                + (luxury.limited() ? " (" + exchange.luxuriesSold(luxury) + " of " + luxury.edition() + " sold)" : "")
                                + (luxury.weekly() ? ", then " + Money.format(luxury.weeklyCents()) + " a week" : "")
                                + (luxury.maker().isEmpty() ? "" : ", by " + luxury.maker()) + ", hands over " + stacks), false);
                    }
                    return exchange.luxuries().size();
                }))
                .then(Commands.literal("activity").executes(context -> {
                    CommandSourceStack source = context.getSource();
                    Market market = ExchangeData.get(source.getServer()).exchange().market();
                    WorldActivity.collect(source.getServer(), market);
                    for (Market.Stock stock : market.stocks()) {
                        String ticker = stock.company().ticker();
                        source.sendSuccess(() -> Component.literal(ticker + ": " + market.pendingActivity(ticker)), false);
                    }
                    return 1;
                }))
                .then(Commands.literal("event")
                        .then(Commands.argument("id", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(ExchangeData.get(context.getSource().getServer())
                                        .exchange().market().events().stream().map(MarketEvent::id), builder))
                                .executes(context -> triggerEvent(context.getSource(), StringArgumentType.getString(context, "id"), null))
                                .then(Commands.argument("ticker", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                java.util.stream.StreamSupport.stream(ExchangeData.get(context.getSource().getServer())
                                                        .exchange().market().stocks().spliterator(), false)
                                                        .filter(stock -> !stock.company().player())
                                                        .map(stock -> stock.company().ticker()), builder))
                                        .executes(context -> triggerEvent(context.getSource(), StringArgumentType.getString(context, "id"),
                                                StringArgumentType.getString(context, "ticker"))))))
                .then(Commands.literal("story")
                        .then(Commands.literal("start")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(ExchangeData.get(context.getSource().getServer())
                                                .exchange().market().stories().stream().map(Story::id), builder))
                                        .executes(context -> announceStory(context.getSource(),
                                                exchange -> exchange.startStory(StringArgumentType.getString(context, "id"))))))
                        .then(Commands.literal("end")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(ExchangeData.get(context.getSource().getServer())
                                                .exchange().market().openStories().stream().map(Market.OpenStory::story), builder))
                                        .executes(context -> announceStory(context.getSource(),
                                                exchange -> exchange.endStory(StringArgumentType.getString(context, "id"), null)))
                                        .then(Commands.argument("ending", StringArgumentType.word())
                                                .suggests((context, builder) -> {
                                                    Story story = ExchangeData.get(context.getSource().getServer()).exchange().market()
                                                            .story(StringArgumentType.getString(context, "id"));
                                                    return SharedSuggestionProvider.suggest(story == null ? java.util.stream.Stream.<String>empty()
                                                            : story.endings().stream().map(Story.Ending::id), builder);
                                                })
                                                .executes(context -> announceStory(context.getSource(),
                                                        exchange -> exchange.endStory(StringArgumentType.getString(context, "id"),
                                                                StringArgumentType.getString(context, "ending"))))))))
                .then(Commands.literal("report")
                        .then(Commands.argument("ticker", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    List<String> tickers = new ArrayList<>();
                                    ExchangeData.get(context.getSource().getServer()).exchange().market().stocks()
                                            .forEach(stock -> {
                                                if (!stock.company().player()) {
                                                    tickers.add(stock.company().ticker());
                                                }
                                            });
                                    return SharedSuggestionProvider.suggest(tickers, builder);
                                })
                                .executes(context -> {
                                    CommandSourceStack source = context.getSource();
                                    ExchangeData data = ExchangeData.get(source.getServer());
                                    if (!data.exchange().reportNow(StringArgumentType.getString(context, "ticker"))) {
                                        source.sendFailure(Component.translatable("emeraldstreet.command.no_company"));
                                        return 0;
                                    }
                                    data.setDirty();
                                    TerminalService.refreshViewers(source.getServer());
                                    return 1;
                                })))
                .then(Commands.literal("companies")
                        .executes(context -> {
                            CommandSourceStack source = context.getSource();
                            Exchange exchange = ExchangeData.get(source.getServer()).exchange();
                            source.sendSuccess(() -> Component.literal("enabled: " + exchange.companiesEnabled() + ", count: " + exchange.companies().size()), false);
                            for (PlayerCompany company : exchange.companies().values()) {
                                String staff = company.staff().stream().map(s -> s.name() + " (" + s.role().id() + ")").collect(Collectors.joining(", "));
                                source.sendSuccess(() -> Component.literal(company.name() + " (" + company.typeId() + "): vault " + Money.format(company.vaultCents())
                                        + ", wages due " + Money.format(company.wagesDueCents()) + ", missed " + company.missedPaydays()
                                        + ", staff: " + (staff.isEmpty() ? "none" : staff)), false);
                            }
                            return exchange.companies().size();
                        })
                        .then(Switch.COMPANIES.command(true))
                        .then(Switch.COMPANIES.command(false)))
                .then(Commands.literal("tax")
                        .executes(context -> {
                            CommandSourceStack source = context.getSource();
                            Exchange exchange = ExchangeData.get(source.getServer()).exchange();
                            Treasury treasury = exchange.treasury();
                            source.sendSuccess(() -> Component.literal("enabled: " + exchange.taxEnabled() + ", rate: " + Math.round(Treasury.TAX_RATE * 100) + "%"), false);
                            source.sendSuccess(() -> Component.literal("treasury: " + Money.format(treasury.balance()) + ", fund " + Money.format(treasury.fund())
                                    + ", collected " + Money.format(exchange.ledger().total(Ledger.Line.TAX)) + ", corporate "
                                    + Money.format(exchange.ledger().total(Ledger.Line.CORPORATE_TAX))), false);
                            return 1;
                        })
                        .then(Switch.TAX.command(true))
                        .then(Switch.TAX.command(false)))
                .then(Commands.literal("loans")
                        .executes(context -> {
                            CommandSourceStack source = context.getSource();
                            Exchange exchange = ExchangeData.get(source.getServer()).exchange();
                            Ledger ledger = exchange.ledger();
                            source.sendSuccess(() -> Component.literal("enabled: " + exchange.loansEnabled() + ", outstanding: "
                                    + Money.format(exchange.loansOutstanding())), false);
                            source.sendSuccess(() -> Component.literal("lent " + Money.format(ledger.total(Ledger.Line.LOANS_LENT)) + ", repaid "
                                    + Money.format(ledger.total(Ledger.Line.LOANS_REPAID)) + ", written off "
                                    + Money.format(ledger.total(Ledger.Line.LOANS_WRITTEN_OFF))), false);
                            return 1;
                        })
                        .then(Switch.LOANS.command(true))
                        .then(Switch.LOANS.command(false)))
                .then(Commands.literal("policies")
                        .executes(context -> {
                            CommandSourceStack source = context.getSource();
                            Exchange exchange = ExchangeData.get(source.getServer()).exchange();
                            Ministry ministry = exchange.ministry();
                            long today = exchange.today();
                            source.sendSuccess(() -> Component.literal("enabled: " + exchange.ministryEnabled() + ", reading: " + ministry.reading().id()
                                    + ", next review on day " + ministry.nextReview(today) + " (today is " + today + ")"), false);
                            for (Ministry.Enacted e : ministry.enacted()) {
                                source.sendSuccess(() -> Component.literal(e.measure().id() + ": days " + e.starts() + " to " + e.ends()
                                        + (e.inForce(today) ? ", in force" : ", announced")), false);
                            }
                            Ledger ledger = exchange.ledger();
                            source.sendSuccess(() -> Component.literal("granted " + Money.format(ledger.total(Ledger.Line.POLICY_GRANTS)) + ", levied "
                                    + Money.format(ledger.total(Ledger.Line.POLICY_LEVIES))), false);
                            return 1;
                        })
                        .then(Switch.POLICIES.command(true))
                        .then(Switch.POLICIES.command(false))
                        .then(measureCommand("enact", Exchange::enact, "emeraldstreet.command.policies_off")))
                .then(Commands.literal("deposit")
                        .then(Commands.argument("emeralds", IntegerArgumentType.integer(1))
                                .executes(context -> deposit(context.getSource(), List.of(context.getSource().getPlayerOrException()),
                                        IntegerArgumentType.getInteger(context, "emeralds")))
                                .then(Commands.argument("players", EntityArgument.players())
                                        .executes(context -> deposit(context.getSource(), EntityArgument.getPlayers(context, "players"),
                                                IntegerArgumentType.getInteger(context, "emeralds"))))))
                .then(Commands.literal("company")
                        .then(Commands.argument("type", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(BusinessType.ALL.stream().map(BusinessType::id), builder))
                                .executes(context -> starterCompany(context.getSource(), StringArgumentType.getString(context, "type")))))
                .then(companyEventCommand("scandal", TerminalService::triggerScandal))
                .then(companyEventCommand("strike", TerminalService::triggerStrike))
                .then(Commands.literal("advance")
                        .then(Commands.argument("hours", IntegerArgumentType.integer(1, 2400)).executes(context -> {
                            int hours = IntegerArgumentType.getInteger(context, "hours");
                            TerminalService.advance(context.getSource().getServer(), hours);
                            context.getSource().sendSuccess(() -> Component.translatable(
                                    "emeraldstreet.command.advanced", hours), true);
                            return hours;
                        }))));
    }

    /** Swaps the player's company for a fully staffed one of this type. */
    private static int starterCompany(CommandSourceStack source, String typeId) throws CommandSyntaxException {
        TerminalService.StarterCompany made = TerminalService.foundStarterCompany(source.getPlayerOrException(), typeId);
        if (made.result() != Exchange.Result.OK) {
            source.sendFailure(status(made.result()));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("emeraldstreet.command.test_company", made.name(),
                Component.translatable("emeraldstreet.business." + typeId), made.workers(), made.managers(), made.deposited()), true);
        return 1;
    }

    /** Puts emeralds straight into accounts, recorded in the ledger as deposits. */
    private static int deposit(CommandSourceStack source, Collection<ServerPlayer> players, int emeralds) {
        long total = 0;
        for (ServerPlayer player : players) {
            long moved = TerminalService.operatorDeposit(player, emeralds);
            if (moved > 0) {
                total = total > Long.MAX_VALUE - moved ? Long.MAX_VALUE : total + moved;
            }
            source.sendSuccess(() -> Component.translatable("emeraldstreet.command.deposited", moved, player.getDisplayName()), true);
        }
        return clampTotal(total);
    }

    static int clampTotal(long total) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, total));
    }

    /** Runs an event command (with optional ticker for templates) and announces its headline, or says why there's none. */
    private static int triggerEvent(CommandSourceStack source, String id, String ticker) {
        ExchangeData data = ExchangeData.get(source.getServer());
        News headline = data.exchange().triggerEvent(id, ticker);
        if (headline == null) {
            source.sendFailure(Component.translatable("emeraldstreet.command.no_event"));
            return 0;
        }
        data.setDirty();
        TerminalService.refreshViewers(source.getServer());
        told(source, headline);
        return 1;
    }

    /** Runs a story command and announces its headline as the event command does, or says why there's none. */
    private static int announceStory(CommandSourceStack source, java.util.function.Function<Exchange, News> command) {
        ExchangeData data = ExchangeData.get(source.getServer());
        News headline = command.apply(data.exchange());
        if (headline == null) {
            source.sendFailure(Component.translatable("emeraldstreet.command.no_story"));
            return 0;
        }
        data.setDirty();
        TerminalService.refreshViewers(source.getServer());
        told(source, headline);
        return 1;
    }

    /** Tells the operator the headline their command made; players read it on the News app and in the paper. */
    private static void told(CommandSourceStack source, News headline) {
        source.sendSuccess(() -> Component.translatable("emeraldstreet.news.chat", NewsText.of(headline.id(), headline.args(), headline.wording())), false);
    }
}
