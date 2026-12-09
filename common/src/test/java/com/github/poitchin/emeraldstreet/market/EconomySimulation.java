package com.github.poitchin.emeraldstreet.market;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * A whole server over years: players with different habits, NPC traders on and companies founded, all through
 * {@link Exchange#step}. Used by {@code EconomyTest} for its limits and by {@code LongRunReview} for longer runs.
 */
final class EconomySimulation {
    static final int DAY = Market.STEPS_PER_DAY;
    /** The company the farmer feeds, with the farm a player can run without much effort. */
    static final String FARMED = "WOOL";

    enum Habit {
        /** Buys a bit of everything every week and never sells. */
        HOLDER,
        /** Buys on good company news, sells on bad news or after three days. */
        NEWS,
        RANDOM,
        /**
         * Borrows to its limit, one company at a time, and keeps a share of each listed player's company, which a margin call can't
         * sell, bought when it has the cash.
         */
        MARGIN,
        /** Shorts on bad company news and covers after three days. */
        SHORTER,
        /** Runs a quarry with as many staff as it can hire, borrowing from the Treasury when it can, grows it a little from profit, and invests like a holder. */
        FOUNDER,
        /** Holds {@link #FARMED} and runs an AFK farm for it at four times its activity target, all day. */
        FARMER,
        /**
         * Invests like a holder, and spends a tenth of each new high in its wealth in the Shop, weekly charges included, cancelling them when
         * that budget runs out. It carries a bank card, and what the Shop leaves of the budget pays villagers with it.
         */
        SPENDER,
        /**
         * Runs a trading post like a founder, without a loan so that it can list it as soon as it may, then keeps it listed with the
         * offering open. It tries to poach a rival's worker before hiring whoever is free, and covers up every scandal. Invests like a
         * holder.
         */
        LISTER,
        /**
         * Trades listed players' companies through the order book at prices around book, from under the Pension Fund's bid to over its
         * ask, and cancels what hasn't filled at the next week. Leaves limit and stop orders on the exchange's own stocks.
         */
        BOOK,
        /**
         * Runs a startup with as many staff as it can hire, without a loan, pivots when the reports fall to the two worst words after at
         * least two of them, and founds another after each sale or bust while the money is there: enough for about nine, since most
         * go bust. Keeps its cash for that, and invests nothing.
         */
        STARTUP
    }

    static final class Player {
        final UUID id;
        final Habit habit;
        final Map<String, Long> openedAt = new HashMap<>();
        long startValue;
        /** A spender's highest wealth so far, a tenth of each rise above which goes to the Shop, and what's left of that to spend. */
        long spendMark;
        long spendBudget;
        long spentSeen;
        /** How often each system the habit is there to run was used, so a test can tell that it ran at all. */
        final Map<String, Long> did = new TreeMap<>();

        Player(UUID id, Habit habit) {
            this.id = id;
            this.habit = habit;
        }

        void did(String what) {
            did.merge(what, 1L, Long::sum);
        }
    }

    /**
     * @param multiples      each habit's average wealth at the end as a multiple of its start
     * @param worstBalance   the lowest balance any player had at a week's end
     * @param worstDebtShare the largest debt any player had at a week's end, as a multiple of its own borrowing limit then
     * @param worstUncoveredShare the largest part of a debt that closing everything wouldn't repay at a week's end, as a multiple of
     *                            the account's borrowing limit then: what the exchange could never collect
     * @param worstDebtToShares the largest debt any player had at a week's end as a share of what their shares would sell for then,
     *                          which margin calls keep under 1 however far a lucky holding lets the debt grow
     * @param ledgerErrors   weeks that ended with the ledger off from the balances, the vaults or the traders' wages
     * @param nearLimit      year ends at which some stock was within a factor of 5 of a price limit
     * @param staffEmployed  traders employed by companies at the end
     * @param luxuries       what players spent in the Shop over the run, by the ledger
     * @param spenderDebt    the lowest balance a spender had at a week's end, which the Shop must never take below 0
     * @param crossedHours   hours that ended with a listed company's bid at or above an ask it would trade with, which matching must
     *                       never leave
     * @param exercised      how often each system the habits are there to run was used over the run, by the players and the ledger
     */
    record Result(Map<Habit, Double> multiples, int years, long worstBalance, double worstDebtShare, double worstUncoveredShare,
                  double worstDebtToShares, int ledgerErrors, int nearLimit, int founded, long staffEmployed,
                  int traders, double seconds, long luxuries, long spenderDebt, int crossedHours, Map<String, Long> exercised) {
        double monthly(Habit habit) {
            return Math.pow(Math.max(multiples.get(habit), 1e-9), 1.0 / (years * 12));
        }
    }

    private EconomySimulation() {
    }

    static boolean open(long step) {
        return step % DAY < DAY / 2;
    }

    static long wealth(Exchange exchange, Player player) {
        return exchange.margin(player.id).value() + exchange.company(player.id).map(PlayerCompany::vaultCents).orElse(0L);
    }

    static Result run(int count, long seed, int years) {
        return run(count, seed, years, List.of());
    }

    /** The same with government policies in force from the start. */
    static Result run(int count, long seed, int years, List<Policy> policies) {
        return run(count, seed, years, policies, (exchange, players) -> {
        });
    }

    /** The same, showing {@code weekly} the exchange and the players at the end of every week, for a probe that measures something. */
    static Result run(int count, long seed, int years, List<Policy> policies, BiConsumer<Exchange, List<Player>> weekly) {
        return run(count, seed, years, policies, weekly, false);
    }

    /** The same with players' realized profit taxed into the Treasury, as on a real server. */
    static Result runTaxed(int count, long seed, int years, List<Policy> policies) {
        return run(count, seed, years, policies, (exchange, players) -> {
        }, true);
    }

    static Result run(int count, long seed, int years, List<Policy> policies, BiConsumer<Exchange, List<Player>> weekly, boolean taxed) {
        return run(count, seed, years, policies, weekly, taxed, false);
    }

    /** A server as it ships: taxed, with the Ministry setting policies, and showing {@code weekly} each week's end. */
    static Result runGoverned(int count, long seed, int years, BiConsumer<Exchange, List<Player>> weekly) {
        return run(count, seed, years, List.of(), weekly, true, true);
    }

    static Result run(int count, long seed, int years, List<Policy> policies, BiConsumer<Exchange, List<Player>> weekly, boolean taxed,
                      boolean governed) {
        return run(count, seed, years, policies, weekly, taxed, governed, true);
    }

    /** The same, with the farmer's farm switched off when {@code farm} is false, so the farmer only holds {@link #FARMED}. */
    static Result run(int count, long seed, int years, List<Policy> policies, BiConsumer<Exchange, List<Player>> weekly, boolean taxed,
                      boolean governed, boolean farm) {
        long started = System.nanoTime();
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.setPolicies(policies);
        exchange.setTaxEnabled(taxed);
        exchange.setMinistryEnabled(governed);
        // Every player here is online whenever the server runs, so their companies run every day.
        exchange.setDormancyEnabled(governed);
        exchange.setPensionFundEnabled(governed);
        Random random = new Random(seed);
        List<Player> players = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Habit habit = Habit.values()[i % Habit.values().length];
            Player player = new Player(new UUID(1, i + 1), habit);
            exchange.deposit(player.id, habit == Habit.FOUNDER || habit == Habit.LISTER ? 4000 : habit == Habit.STARTUP ? 20_000 : 1500);
            exchange.account(player.id).setName("P" + i);
            players.add(player);
        }
        exchange.step(true);
        int founded = 0;
        for (Player p : players) {
            if (owns(p)) {
                founded += runCompany(exchange, p, 0);
            }
        }
        players.forEach(p -> p.startValue = wealth(exchange, p));
        players.forEach(p -> p.spendMark = p.startValue);
        long worstBalance = 0;
        long spenderDebt = 0;
        double worstDebtShare = 0;
        double worstUncoveredShare = 0;
        double worstDebtToShares = 0;
        int ledgerErrors = 0;
        int nearLimit = 0;
        long readTo = -1;
        int crossedHours = 0;
        boolean farming = farm && players.stream().anyMatch(p -> p.habit == Habit.FARMER);
        double farmed = exchange.market().stock(FARMED).company().activityTarget() * 4;
        for (int day = 0; day < years * 360; day++) {
            for (int hour = 0; hour < DAY; hour++) {
                long now = exchange.market().currentStep();
                boolean open = open(now);
                if (farming) {
                    exchange.market().addActivity(FARMED, farmed);
                }
                players.forEach(p -> exchange.markSeen(p.id));
                exchange.step(open);
                if (crossed(exchange)) {
                    crossedHours++;
                }
                if (!open) {
                    continue;
                }
                List<News> fresh = new ArrayList<>();
                for (News news : exchange.market().news()) {
                    if (news.step() > readTo) {
                        fresh.add(news);
                    }
                }
                readTo = now;
                for (Player p : players) {
                    act(exchange, p, fresh, random, now);
                }
                if (crossed(exchange)) {
                    crossedHours++;
                }
            }
            if (day % 30 == 29) {
                for (Player p : players) {
                    if (owns(p)) {
                        growCompany(exchange, p.id);
                        exchange.takeCompanyProfit(p.id);
                        TestCompanies.grantRaises(exchange, p.id);
                    }
                }
            }
            if (day % 7 == 0) {
                for (Player p : players) {
                    if (owns(p)) {
                        founded += runCompany(exchange, p, day);
                    }
                    worstBalance = Math.min(worstBalance, exchange.account(p.id).balance());
                    if (p.habit == Habit.SPENDER) {
                        spenderDebt = Math.min(spenderDebt, exchange.account(p.id).balance());
                    }
                    worstUncoveredShare = Math.max(worstUncoveredShare,
                            -exchange.margin(p.id).value() / (double) Exchange.borrowLimit(exchange.account(p.id)));
                    worstDebtShare = Math.max(worstDebtShare,
                            -exchange.account(p.id).balance() / (double) Exchange.borrowLimit(exchange.account(p.id)));
                    worstDebtToShares = Math.max(worstDebtToShares, debtToShares(exchange, p.id));
                }
                weekly.accept(exchange, players);
                if (exchange.ledgerMismatch() != 0 || companiesMismatch(exchange)) {
                    ledgerErrors++;
                }
            }
            if (day % 360 == 359) {
                for (Market.Stock stock : exchange.market().stocks()) {
                    if (stock.midCents() <= Market.MIN_CENTS * 5 || stock.midCents() >= Market.MAX_CENTS / 5) {
                        nearLimit++;
                        break;
                    }
                }
            }
        }
        Map<Habit, List<Double>> byHabit = new EnumMap<>(Habit.class);
        for (Player p : players) {
            byHabit.computeIfAbsent(p.habit, h -> new ArrayList<>()).add(wealth(exchange, p) / (double) p.startValue);
        }
        Map<Habit, Double> multiples = new EnumMap<>(Habit.class);
        byHabit.forEach((habit, list) -> multiples.put(habit, list.stream().mapToDouble(Double::doubleValue).average().orElseThrow()));
        long staffed = exchange.companies().values().stream().mapToLong(c -> c.staff().size()).sum();
        Map<String, Long> exercised = new TreeMap<>();
        players.forEach(p -> p.did.forEach((what, times) -> exercised.merge(what, times, Long::sum)));
        exercised.put("fund_invested", exchange.ledger().total(Ledger.Line.PENSION_INVESTED));
        exercised.put("acquired", exchange.ledger().total(Ledger.Line.ACQUISITIONS));
        exercised.put("fund_returned", exchange.ledger().total(Ledger.Line.PENSION_RETURNED));
        exercised.put("cover_ups", exchange.ledger().total(Ledger.Line.COVER_UPS));
        exercised.put("headhunter_fees", exchange.ledger().total(Ledger.Line.HEADHUNTER_FEES));
        return new Result(multiples, years, worstBalance, worstDebtShare, worstUncoveredShare, worstDebtToShares, ledgerErrors, nearLimit, founded, staffed, exchange.traders().size(),
                (System.nanoTime() - started) / 1e9, exchange.ledger().total(Ledger.Line.LUXURIES), spenderDebt, crossedHours, exercised);
    }

    /**
     * A player's debt as a share of what their shares would sell for, or 0 with no debt. A debt with nothing behind it counts as 0
     * here: what nothing covers is {@code worstUncoveredShare}'s to catch.
     */
    static double debtToShares(Exchange exchange, UUID player) {
        long balance = exchange.account(player).balance();
        long shares = exchange.margin(player).value() - balance;
        return balance >= 0 || shares <= 0 ? 0 : -balance / (double) shares;
    }

    /**
     * Whether some listed company has a bid at or above an ask it would trade with, which a match should have taken. A founder's ask
     * under the Pension Fund's bid doesn't count: the Fund never buys from founders.
     */
    static boolean crossed(Exchange exchange) {
        for (Market.Stock stock : exchange.market().stocks()) {
            if (!stock.company().player()) {
                continue;
            }
            String ticker = stock.company().ticker();
            long bestBid = exchange.orderBook().bestBid(ticker);
            long humanBid = exchange.orderBook().bids(ticker).stream().filter(bid -> !PensionFund.isFund(bid.player()))
                    .mapToLong(OrderBook.Entry::priceCents).max().orElse(0);
            for (OrderBook.Entry ask : exchange.orderBook().asks(ticker)) {
                if ((ask.founder() ? humanBid : bestBid) >= ask.priceCents()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean owns(Player p) {
        return p.habit == Habit.FOUNDER || p.habit == Habit.LISTER || p.habit == Habit.STARTUP;
    }

    /** The lister's ticker, from its place in the world, so that each lister has its own. */
    private static String ticker(Player p) {
        long i = p.id.getLeastSignificantBits();
        return "LS" + (char) ('A' + (i / 26) % 26) + (char) ('A' + i % 26);
    }

    /**
     * Whether the money in companies is off from what the ledger says: the vaults must add up to {@code IN_COMPANIES}, and the wages
     * they paid to what the traders earned.
     */
    static boolean companiesMismatch(Exchange exchange) {
        long vaults = exchange.companies().values().stream().mapToLong(PlayerCompany::vaultCents).sum();
        return vaults != exchange.ledger().total(Ledger.Line.IN_COMPANIES)
                || exchange.wagesMismatch() != 0;
    }

    /** Locks half of a month's spare profit into capital while the fee on the next emerald is under a tenth, so that growth runs for years too. */
    private static void growCompany(Exchange exchange, UUID owner) {
        exchange.company(owner).ifPresent(company -> company.type().ifPresent(type -> {
            if (Growth.feeRate(type, company.capitalCents()) < 0.1) {
                long half = Exchange.growthRoomCents(company) / 2;
                if (half > 0) {
                    exchange.expandCompany(owner, half);
                }
            }
        }));
    }

    /** A quarry, borrowing from the Treasury when it can, so that loans run for years too. */
    private static boolean foundCompany(Exchange exchange, UUID owner, int day) {
        String name = "Q" + owner.getLeastSignificantBits() + "x" + day;
        return exchange.foundCompany(owner, "quarry", name, true) == Exchange.Result.OK
                || exchange.foundCompany(owner, "quarry", name, false) == Exchange.Result.OK;
    }

    /**
     * Founds a company if the player has none, a quarry for a founder and a trading post for a lister, and fills it with whoever is
     * free, a lister trying a rival's worker first. A lister also lists it once it may and covers up any scandal. Returns 1 if it
     * founded one.
     */
    private static int runCompany(Exchange exchange, Player p, int day) {
        int founded = 0;
        if (exchange.company(p.id).isEmpty() && (p.habit == Habit.LISTER
                ? exchange.foundCompany(p.id, "trading_post", "L" + p.id.getLeastSignificantBits() + "x" + day, false) == Exchange.Result.OK
                : p.habit == Habit.STARTUP
                ? exchange.foundCompany(p.id, "disruptive_startup", "S" + p.id.getLeastSignificantBits() + "x" + day, false) == Exchange.Result.OK
                : foundCompany(exchange, p.id, day))) {
            founded = 1;
        }
        exchange.company(p.id).ifPresent(company -> {
            BusinessType type = company.type().orElseThrow();
            if (p.habit == Habit.LISTER) {
                poach(exchange, p, company, type);
                if (company.scandal().isPresent() && exchange.answerScandal(p.id, Scandal.COVER_UP) == Exchange.Result.OK) {
                    p.did("scandal_covered");
                }
                if (company.listing().isEmpty() && company.daysRun() >= Listing.MIN_DAYS
                        && exchange.goPublic(p.id, ticker(p), 0, 10, 50) == Exchange.Result.OK) {
                    p.did("listed");
                }
            } else if (p.habit == Habit.STARTUP) {
                company.decision(Venture.class).ifPresent(venture -> {
                    if (venture.rebuildingDays() == 0 && venture.weeks() >= 2 && venture.tractionTier() <= 1
                            && exchange.decide(p.id, new Venture.Pivot(true)) == Exchange.Result.OK) {
                        p.did("pivoted");
                    }
                });
            } else {
                // A founder matches what a rival offers its staff when the vault can carry it, and lets the rest go.
                for (Staff staff : company.staff()) {
                    exchange.offerFor(staff.person()).ifPresent(offer -> {
                        if (company.vaultCents() > 4 * offer.payCents() * PlayerCompany.PAYDAY_INTERVAL
                                && exchange.answerOffer(p.id, staff.person(), true, offer.payCents()) == Exchange.Result.OK) {
                            p.did("offer_matched");
                        }
                    });
                }
            }
            // A lister keeps its last worker's place for a rival's.
            long workerPlaces = type.teamSize() - (p.habit == Habit.LISTER ? 1 : 0);
            for (Person trader : TestCompanies.applicants(exchange)) {
                long workers = company.staff().stream().filter(staff -> staff.role() == Staff.Role.WORKER).count();
                Staff.Role role = workers < workerPlaces ? Staff.Role.WORKER
                        : company.hasRoomFor(Staff.Role.MANAGER, type) ? Staff.Role.MANAGER
                        : company.hasRoomFor(Staff.Role.ACCOUNTANT, type) ? Staff.Role.ACCOUNTANT : null;
                if (role == null) {
                    break;
                }
                exchange.hire(p.id, trader.id(), role);
            }
            TestCompanies.grantRaises(exchange, p.id);
        });
        return founded;
    }

    /** Offers a rival's worker a fifth more than they'd ask, while the company has room for one and no offer out. */
    private static void poach(Exchange exchange, Player p, PlayerCompany company, BusinessType type) {
        if (company.offer().isPresent() || !company.hasRoomFor(Staff.Role.WORKER, type)) {
            return;
        }
        for (Exchange.Employed rival : exchange.rivalStaff(p.id)) {
            if (rival.staff().role() != Staff.Role.WORKER) {
                continue;
            }
            long asking = Staff.applicant(rival.person(), type, Staff.Role.WORKER).payCents();
            if (exchange.makeOffer(p.id, rival.person().id(), Staff.Role.WORKER, asking * 6 / 5) == Exchange.Result.OK) {
                p.did("offer_made");
                return;
            }
        }
    }

    static void act(Exchange exchange, Player p, List<News> fresh, Random random, long now) {
        Market market = exchange.market();
        Account account = exchange.account(p.id);
        if (p.habit == Habit.SPENDER && now % (7 * DAY) == 1) {
            shop(exchange, p);
        }
        switch (p.habit) {
            case HOLDER, FOUNDER, SPENDER, LISTER -> {
                // Puts spare cash into everything once a week, keeping a little back.
                if (now % (7 * DAY) == 1 && account.balance() > 50 * Money.CENTS_PER_EMERALD) {
                    long listed = 0;
                    for (Market.Stock ignored : market.stocks()) {
                        listed++;
                    }
                    long each = account.balance() * 8 / 10 / Math.max(1, listed);
                    for (Market.Stock stock : market.stocks()) {
                        long shares = (long) (each / stock.priceCents());
                        if (shares > 0) {
                            exchange.buy(p.id, stock.company().ticker(), Math.min(shares, Exchange.MAX_ORDER_SHARES));
                        }
                    }
                }
            }
            case FARMER -> {
                // Whatever it can afford: with a floor, a merge that turned its last shares into cash left it under the floor, with no
                // dividends to climb back, for the rest of the run.
                if (now % (7 * DAY) == 1) {
                    Market.Stock farmed = market.stock(FARMED);
                    if (farmed == null) {
                        break;
                    }
                    long shares = (long) (account.balance() * 8 / 10 / farmed.priceCents());
                    if (shares > 0) {
                        exchange.buy(p.id, FARMED, Math.min(shares, Exchange.MAX_ORDER_SHARES));
                    }
                }
            }
            case NEWS -> {
                for (News news : fresh) {
                    MarketEvent event = TestCompanies.headline(news.id());
                    if (event == null || event.ticker() == null || market.stock(event.ticker()) == null) {
                        continue;
                    }
                    String ticker = event.ticker();
                    if (news.direction() > 0 && account.shares(ticker) == 0) {
                        long shares = (long) (account.balance() / 3 * 0.9 / market.stock(ticker).priceCents());
                        if (shares > 0 && exchange.buy(p.id, ticker, Math.min(shares, Exchange.MAX_ORDER_SHARES)) == Exchange.Result.OK) {
                            p.openedAt.put(ticker, now);
                        }
                    } else if (news.direction() < 0 && account.shares(ticker) > 0) {
                        exchange.sell(p.id, ticker, Math.min(account.shares(ticker), Exchange.MAX_ORDER_SHARES));
                    }
                }
                p.openedAt.entrySet().removeIf(e -> {
                    if (now - e.getValue() > 3 * DAY && account.shares(e.getKey()) > 0) {
                        exchange.sell(p.id, e.getKey(), Math.min(account.shares(e.getKey()), Exchange.MAX_ORDER_SHARES));
                        return true;
                    }
                    return account.shares(e.getKey()) == 0;
                });
            }
            case RANDOM -> {
                if (random.nextInt(6) == 0) {
                    Market.Stock stock = pick(market, random);
                    String ticker = stock.company().ticker();
                    if (random.nextBoolean()) {
                        long shares = (long) (account.balance() / 4 * 0.9 / stock.priceCents());
                        if (shares > 0) {
                            exchange.buy(p.id, ticker, Math.min(shares, Exchange.MAX_ORDER_SHARES));
                        }
                    } else if (account.shares(ticker) > 0) {
                        exchange.sell(p.id, ticker, Math.min(account.shares(ticker), Exchange.MAX_ORDER_SHARES));
                    }
                }
            }
            case MARGIN -> {
                if (now % (7 * DAY) == 2) {
                    for (Market.Stock stock : market.stocks()) {
                        String ticker = stock.company().ticker();
                        if (stock.company().player() && account.shares(ticker) == 0
                                && exchange.freeToWithdraw(p.id) > 2 * stock.priceCents() && exchange.buy(p.id, ticker, 1) == Exchange.Result.OK) {
                            p.did("margin_listed");
                        }
                    }
                }
                if (now % DAY == 2) {
                    Market.Stock stock = pick(market, random);
                    long shares = (long) (100 * Money.CENTS_PER_EMERALD / stock.priceCents());
                    if (shares > 0) {
                        exchange.marginBuy(p.id, stock.company().ticker(), shares);
                    }
                }
            }
            case BOOK -> trade(exchange, p, random, now);
            case SHORTER -> {
                for (News news : fresh) {
                    MarketEvent event = TestCompanies.headline(news.id());
                    if (event == null || event.ticker() == null || market.stock(event.ticker()) == null || news.direction() >= 0) {
                        continue;
                    }
                    String ticker = event.ticker();
                    if (account.shares(ticker) == 0) {
                        long shares = (long) (150 * Money.CENTS_PER_EMERALD / market.stock(ticker).priceCents());
                        if (shares > 0 && exchange.sellShort(p.id, ticker, shares) == Exchange.Result.OK) {
                            p.openedAt.put(ticker, now);
                        }
                    }
                }
                p.openedAt.entrySet().removeIf(e -> {
                    long held = account.shares(e.getKey());
                    if (held < 0 && now - e.getValue() > 3 * DAY) {
                        exchange.buy(p.id, e.getKey(), -held);
                        return true;
                    }
                    return held == 0;
                });
            }
        }
    }

    /**
     * The book trader's day. Once a day it bids for listed shares at 88% to 103% of book with a tenth of what it may spend, and asks
     * 92% to 107% of book for half of what it holds; once a week it cancels what's left of both first. Once a week it also replaces
     * its standing orders on one of the exchange's own stocks, a limit buy 5% under the price and a stop under what it holds of it.
     */
    private static void trade(Exchange exchange, Player p, Random random, long now) {
        Account account = exchange.account(p.id);
        boolean weekly = now % (7 * DAY) == 3;
        if (now % DAY == 3) {
            for (Market.Stock stock : exchange.market().stocks()) {
                if (!stock.company().player()) {
                    continue;
                }
                String ticker = stock.company().ticker();
                PlayerCompany company = exchange.listedCompany(ticker).orElse(null);
                if (company == null || company.bookPerShare() < Market.MIN_CENTS * 2) {
                    continue;
                }
                if (weekly) {
                    for (OrderBook.Entry entry : exchange.orderBook().playerOrders(p.id, ticker)) {
                        if (exchange.cancelBookOrder(p.id, entry.id()) == Exchange.Result.OK) {
                            p.did("book_cancelled");
                        }
                    }
                }
                long bid = Math.max(Market.MIN_CENTS, (long) Math.floor(company.bookPerShare() * (0.88 + 0.15 * random.nextDouble())));
                long shares = exchange.freeToWithdraw(p.id) / 10 / (bid + bid / 50 + 1);
                if (shares > 0 && exchange.placeBookOrder(p.id, ticker, true, Math.min(shares, Exchange.MAX_ORDER_SHARES), bid) == Exchange.Result.OK) {
                    p.did("book_bid");
                }
                long free = account.shares(ticker) - exchange.orderBook().lockedAskShares(p.id, ticker);
                long ask = (long) Math.ceil(company.bookPerShare() * (0.92 + 0.15 * random.nextDouble()));
                if (free / 2 > 0 && exchange.placeBookOrder(p.id, ticker, false, Math.min(free / 2, Exchange.MAX_ORDER_SHARES), ask) == Exchange.Result.OK) {
                    p.did("book_ask");
                }
            }
        }
        if (!weekly) {
            return;
        }
        for (PendingOrder order : account.orders()) {
            exchange.cancelOrder(p.id, order.id());
        }
        Market.Stock stock = pick(exchange.market(), random);
        if (!stock.company().player()) {
            String ticker = stock.company().ticker();
            long shares = (long) (exchange.freeToWithdraw(p.id) / 20 / stock.priceCents());
            long under = Math.max(Market.MIN_CENTS, Math.round(stock.priceCents() * 0.95));
            if (shares > 0 && exchange.placeOrder(p.id, PendingOrder.Type.LIMIT_BUY, ticker, shares, under) == Exchange.Result.OK) {
                p.did("pending_order");
            }
            long held = account.shares(ticker);
            long stop = Math.max(Market.MIN_CENTS, Math.round(stock.priceCents() * 0.9));
            if (held > 0 && exchange.placeOrder(p.id, PendingOrder.Type.STOP_SELL, ticker, held, stop) == Exchange.Result.OK) {
                p.did("pending_order");
            }
        }
    }

    /**
     * A week's shopping: a tenth of any new high in wealth joins the budget, the week's charges come out of it, and what's left buys the
     * cheapest luxuries it covers, one of each in turn, at the price the Shop shows with any luxury tax on top. Weekly charges are
     * cancelled once the budget can't cover them. What's bought is collected at once, as a player at a Terminal would. Whatever the Shop
     * leaves, up to a stack of emeralds, goes to villagers by bank card, ordered from the same budget once it covers the fee.
     */
    private static void shop(Exchange exchange, Player p) {
        Account account = exchange.account(p.id);
        long wealth = wealth(exchange, p);
        if (wealth > p.spendMark) {
            p.spendBudget += (wealth - p.spendMark) / 10;
            p.spendMark = wealth;
        }
        p.spendBudget -= account.luxuriesSpent() - p.spentSeen;
        if (p.spendBudget < 0) {
            account.subscriptions().forEach(subscription -> exchange.setLuxuryRenewing(p.id, subscription.luxury(), false));
        }
        boolean bought = true;
        while (bought) {
            bought = false;
            for (Luxury luxury : exchange.luxuries().stream().sorted(java.util.Comparator.comparingLong(exchange::luxuryPrice)).toList()) {
                long total = exchange.luxuryTotal(luxury);
                if (total <= p.spendBudget && exchange.buyLuxury(p.id, luxury.id(), total) == Exchange.Result.OK) {
                    p.spendBudget -= total;
                    bought = true;
                }
            }
        }
        account.takeLuxuries();
        p.spentSeen = account.luxuriesSpent();
        if (!account.card().active() && exchange.cardFee() <= p.spendBudget && exchange.orderCard(p.id) == Exchange.Result.OK) {
            p.spendBudget -= exchange.cardFee();
            account.takeCard();
        }
        long villagers = Math.min(64, p.spendBudget / Money.CENTS_PER_EMERALD);
        if (account.card().active() && villagers > 0
                && exchange.payByCard(p.id, account.card().number(), p.id, "spender", villagers) == Exchange.Result.OK) {
            p.spendBudget -= villagers * Money.CENTS_PER_EMERALD;
        }
    }

    static Market.Stock pick(Market market, Random random) {
        List<Market.Stock> list = new ArrayList<>();
        market.stocks().forEach(list::add);
        return list.get(random.nextInt(list.size()));
    }
}
