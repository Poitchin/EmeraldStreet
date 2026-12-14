package com.github.poitchin.emeraldstreet.market;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import com.github.poitchin.emeraldstreet.market.EconomySimulation.Habit;
import com.github.poitchin.emeraldstreet.market.EconomySimulation.Player;

/**
 * Review simulations: long runs, many players, and the exploits the monthly BalanceTest can't see. Slow, so only run with
 * {@code EMERALDSTREET_LONGRUN=1 ./gradlew :common:test --tests '*LongRunReview*' -i}.
 */
class LongRunReview {
    private static final int DAY = Market.STEPS_PER_DAY;

    @BeforeEach
    void onlyWhenAsked() {
        Assumptions.assumeTrue(System.getenv("EMERALDSTREET_LONGRUN") != null);
    }

    private static boolean open(long step) {
        return EconomySimulation.open(step);
    }

    private static long wealth(Exchange exchange, Player player) {
        return EconomySimulation.wealth(exchange, player);
    }

    private static void act(Exchange exchange, Player p, List<News> fresh, Random random, long now) {
        EconomySimulation.act(exchange, p, fresh, random, now);
    }

    private static double pct(double[] sorted, double p) {
        return sorted[Math.min(sorted.length - 1, (int) (sorted.length * p))];
    }

    private static String dist(double[] values) {
        double[] s = values.clone();
        Arrays.sort(s);
        return "mean %.3f  p10 %.3f  median %.3f  p90 %.3f".formatted(Arrays.stream(s).average().orElse(0), pct(s, 0.1), pct(s, 0.5), pct(s, 0.9));
    }

    // ---------------------------------------------------------------------------------------------------------------------------
    // 1. World activity: does holding a stock while players (or an AFK farm) feed its activity print emeralds?

    /** @param share activity per hour as a multiple of the company's target, @param hours how many hours a day it runs */
    private record Profile(String name, double share, int hours) {
    }

    @Test
    void activityHolding() {
        List<Profile> profiles = List.of(new Profile("none", 0, 0), new Profile("casual: target/2, 6h a day", 0.5, 6),
                new Profile("normal: target, 12h a day", 1, 12), new Profile("AFK farm: 4x target, 24h", 4, 24),
                new Profile("grind: 100x target, 24h", 100, 24));
        int runs = 300;
        int days = 90;
        UUID player = new UUID(7, 7);
        // EMERALDSTREET_FRESH_SEEDS runs worlds from a second formula, as in OwnerAgainstHolder.
        boolean fresh = System.getenv("EMERALDSTREET_FRESH_SEEDS") != null;
        for (String ticker : List.of("CROP", "WOOL", "IRON", "PAGE", "ENDR")) {
            for (Profile profile : profiles) {
                double[] monthly = new double[runs];
                java.util.stream.IntStream.range(0, runs).parallel().forEach(run -> {
                    Exchange exchange = TestCompanies.exchange(fresh ? run * 6151L + 50_021 : run * 7919L + 101);
                    exchange.deposit(player, 3000);
                    long start = exchange.margin(player).value();
                    Market market = exchange.market();
                    double target = market.stock(ticker).company().activityTarget();
                    long shares = (long) (1000.0 * Money.CENTS_PER_EMERALD / market.stock(ticker).priceCents());
                    if (exchange.buy(player, ticker, shares) != Exchange.Result.OK) {
                        throw new AssertionError("couldn't buy " + ticker);
                    }
                    for (int step = 0; step < days * DAY; step++) {
                        if (step % DAY < profile.hours()) {
                            market.addActivity(ticker, target * profile.share());
                        }
                        exchange.step(open(step));
                    }
                    // Sell in slices, as a player would, while the market is open.
                    for (int i = 0; i < 40 && exchange.account(player).shares(ticker) > 0; i++) {
                        exchange.sell(player, ticker, Math.min(exchange.account(player).shares(ticker), Math.max(1, shares / 4)));
                        for (int h = 0; h < 6; h++) {
                            exchange.step(open(exchange.market().currentStep()));
                        }
                    }
                    monthly[run] = Math.pow(exchange.margin(player).value() / (double) start, 30.0 / days);
                });
                System.out.printf("activity %-5s %-28s a month on 3000 (1000 in the stock): %s%n", ticker, profile.name(), dist(monthly));
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------------
    // 2. A server running for years: players with different habits, NPC traders on, companies founded. Looks for drift, broken
    //    invariants, prices pinned at limits, runaway wealth and anything that throws.

    @Test
    void serverForYears() {
        for (int players : new int[] {1, 7, 30}) {
            for (int world = 0; world < 3; world++) {
                EconomySimulation.Result result = EconomySimulation.run(players, world * 104729L + 17, 20);
                System.out.printf("server %d players, world %d, 20 years (%.0fs): worst balance %s, %d founded, %d of %d traders employed, %d ledger errors, %d years near a price limit%n",
                        players, world, result.seconds(), Money.format(result.worstBalance()), result.founded(), result.staffEmployed(), result.traders(),
                        result.ledgerErrors(), result.nearLimit());
                assertEquals(0, result.ledgerErrors(), "serverForYears ledger errors for " + players + " players, world " + world);
                result.multiples().forEach((habit, multiple) -> System.out.printf("  %-8s x%.2f, x%.4f a month%n", habit, multiple, result.monthly(habit)));
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------------
    // 3. A group pumping one stock together into the NPC traders, the attack a single player can't afford.

    @Test
    void groupPumpIntoTraders() {
        int runs = 400;
        for (int members : new int[] {1, 5, 20}) {
            for (int holdHours : new int[] {3, 8, 24}) {
                double[] result = new double[runs];
                for (int run = 0; run < runs; run++) {
                    Exchange exchange = TestCompanies.exchange(run * 31L + 5);
                    exchange.setTraders(true, true);
                    List<UUID> group = new ArrayList<>();
                    for (int m = 0; m < members; m++) {
                        UUID id = new UUID(9, m);
                        exchange.deposit(id, 1000);
                        group.add(id);
                    }
                    long start = group.stream().mapToLong(id -> exchange.margin(id).value()).sum();
                    String ticker = "IRON";
                    // Warm up so the chasers have history.
                    for (int s = 0; s < 3 * DAY; s++) {
                        exchange.step(open(s));
                    }
                    for (int cycle = 0; cycle < 10; cycle++) {
                        while (!open(exchange.market().currentStep()) || exchange.market().currentStep() % DAY > 2) {
                            exchange.step(open(exchange.market().currentStep()));
                        }
                        Market.Stock targetStock = exchange.market().stock(ticker);
                        if (targetStock != null) {
                            for (UUID id : group) {
                                long shares = (long) (exchange.account(id).balance() * 0.9 / targetStock.priceCents());
                                while (shares > 0 && exchange.buy(id, ticker, Math.min(shares, Exchange.MAX_ORDER_SHARES)) != Exchange.Result.OK) {
                                    shares /= 2;
                                }
                            }
                        }
                        for (int h = 0; h < holdHours; h++) {
                            exchange.step(open(exchange.market().currentStep()));
                        }
                        while (!open(exchange.market().currentStep())) {
                            exchange.step(false);
                        }
                        for (UUID id : group) {
                            long held = exchange.account(id).shares(ticker);
                            while (held > 0) {
                                long chunk = Math.min(held, Exchange.MAX_ORDER_SHARES);
                                if (exchange.sell(id, ticker, chunk) != Exchange.Result.OK) {
                                    break;
                                }
                                held -= chunk;
                            }
                        }
                    }
                    long end = group.stream().mapToLong(id -> exchange.margin(id).value()).sum();
                    result[run] = end / (double) start;
                }
                System.out.printf("pump IRON into traders, %2d players x 1000, hold %2dh, 10 cycles: %s%n", members, holdHours, dist(result));
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------------
    // 4. Taking the long-run results apart: dividends, the random walk, NPC traders and other players.

    private static List<Company> withoutDividends() {
        return TestCompanies.ALL.stream().map(c -> new Company(c.ticker(), c.name(), c.startCents(), c.volatility(), c.beta(), c.activityTarget(), 0,
                c.activity(), c.enabled())).toList();
    }

    @Test
    void longRunDecomposition() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "20"));
        int years = 10;
        List<String> setups = System.getenv("EMERALDSTREET_SETUPS") != null ? List.of(System.getenv("EMERALDSTREET_SETUPS").split(";"))
                : List.of("holder", "holder, no dividends", "holder, traders on", "holder, never reinvests", "news alone", "news, traders on", "news x5 players");
        for (String setup : setups) {
            double[] monthly = new double[worlds];
            double[] firstMonth = new double[worlds];
            double[] firstYear = new double[worlds];
            for (int w = 0; w < worlds; w++) {
                long seed = w * 6151L + 3;
                Exchange exchange = new Exchange(seed);
                exchange.syncEvents(TestCompanies.EVENTS);
                exchange.syncStories(TestCompanies.STORIES, true);
                exchange.syncCompanies(setup.contains("no dividends") ? withoutDividends() : TestCompanies.ALL, true);
                exchange.syncTraders(TestCompanies.TRADERS, true);
                if (setup.contains("traders on")) {
                    exchange.setTraders(true, true);
                }
                Habit habit = setup.startsWith("news") ? Habit.NEWS : Habit.HOLDER;
                int count = setup.contains("x5") ? 5 : 1;
                List<Player> players = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    Player p = new Player(new UUID(3, i), habit);
                    exchange.deposit(p.id, 1500);
                    players.add(p);
                }
                players.forEach(p -> p.startValue = wealth(exchange, p));
                Random random = new Random(seed);
                long readTo = -1;
                boolean once = setup.contains("never reinvests");
                for (int day = 0; day < years * 360; day++) {
                    for (int hour = 0; hour < DAY; hour++) {
                        long now = exchange.market().currentStep();
                        boolean open = open(now);
                        exchange.step(open);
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
                            if (once && now > 7 * DAY) {
                                continue;
                            }
                            act(exchange, p, fresh, random, now);
                        }
                    }
                    if (day == 29) {
                        firstMonth[w] = wealth(exchange, players.getFirst()) / (double) players.getFirst().startValue;
                    }
                    if (day == 359) {
                        firstYear[w] = Math.pow(wealth(exchange, players.getFirst()) / (double) players.getFirst().startValue, 1 / 12.0);
                    }
                }
                double multiple = players.stream().mapToDouble(p -> wealth(exchange, p) / (double) p.startValue).average().orElseThrow();
                monthly[w] = Math.pow(Math.max(multiple, 1e-12), 1.0 / (years * 12));
            }
            System.out.printf("decompose %-24s first month: %s%n", setup, dist(firstMonth));
            System.out.printf("decompose %-24s first year, a month: %s%n", setup, dist(firstYear));
            System.out.printf("decompose %-24s over %d years, a month: %s%n", setup, years, dist(monthly));
        }
    }

    /** A debt with nothing left to sell, after a margin call, and what interest does to it. */
    @Test
    void aDebtWithNoPositions() {
        Exchange exchange = TestCompanies.exchange(11);
        UUID player = new UUID(4, 4);
        exchange.deposit(player, 300);
        String ticker = "ENDR";
        long shares = 1;
        // Short ENDR as far as allowed, then push the price up with a second account until the margin call leaves a debt.
        while (exchange.sellShort(player, ticker, shares) == Exchange.Result.OK) {
            shares++;
        }
        UUID pusher = new UUID(4, 5);
        exchange.deposit(pusher, 100000);
        for (int i = 0; i < 40; i++) {
            exchange.buy(pusher, ticker, 30);
        }
        for (int i = 0; i < 12; i++) {
            exchange.step(true);
        }
        System.out.printf("debt: after the margin call balance %s, shares %d%n", Money.format(exchange.account(player).balance()), exchange.account(player).shares(ticker));
        for (int year = 1; year <= 5; year++) {
            for (int s = 0; s < 360 * DAY; s++) {
                exchange.step(open(exchange.market().currentStep()));
            }
            System.out.printf("debt: after %d years balance %s%n", year, Money.format(exchange.account(player).balance()));
        }
    }

    /** The same debt, left alone long enough for compound interest to reach the limits of a long. */
    @Test
    void aDebtLeftForDecades() {
        Exchange exchange = TestCompanies.exchange(11);
        UUID player = new UUID(4, 4);
        exchange.account(player).addBalance(-5808_18);
        long previous = exchange.account(player).balance();
        for (int year = 1; year <= 40; year++) {
            for (int s = 0; s < 360 * DAY; s++) {
                exchange.step(open(exchange.market().currentStep()));
            }
            long balance = exchange.account(player).balance();
            if (year % 5 == 0 || Long.signum(balance) != Long.signum(previous)) {
                System.out.printf("decades: year %d balance %s, withdrawable now %d emeralds%n", year, Money.format(balance),
                        exchange.withdraw(player, 0) + Math.max(0, balance) / 100);
            }
            previous = balance;
        }
    }

    private static void hireEveryone(Exchange exchange, UUID owner) {
        PlayerCompany company = exchange.company(owner).orElseThrow();
        BusinessType type = company.type().orElseThrow();
        for (Person trader : TestCompanies.applicants(exchange)) {
            Staff.Role role = company.hasRoomFor(Staff.Role.MANAGER, type) ? Staff.Role.MANAGER
                    : company.hasRoomFor(Staff.Role.ACCOUNTANT, type) ? Staff.Role.ACCOUNTANT
                    : company.hasRoomFor(Staff.Role.WORKER, type) ? Staff.Role.WORKER
                    : company.hasRoomFor(Staff.Role.LEAD, type) ? Staff.Role.LEAD : null;
            if (role != null) {
                exchange.hire(owner, trader.id(), role);
            }
        }
    }

    /** A startup owner who dislikes the reports can pivot, or close the company and found another, which keeps the idea and loses the staff for a while. */
    @Test
    void startupRefoundVersusPivot() {
        int worlds = 60;
        int days = 720;
        for (String strategy : List.of("never", "pivot", "refound")) {
            double factorDays = 0;
            long fees = 0;
            long wages = 0;
            long earned = 0;
            long refounds = 0;
            long broke = 0;
            long daysRun = 0;
            double wealth = 0;
            for (int w = 0; w < worlds; w++) {
                Exchange exchange = TestCompanies.exchange(w * 7L + 1);
                exchange.setTraders(true, true);
                exchange.step(true);
                UUID owner = new UUID(5, 5);
                exchange.deposit(owner, 100_000);
                foundCompany(exchange, owner, "disruptive_startup", "Start0");
                hireEveryone(exchange, owner);
                for (int day = 0; day < days; day++) {
                    for (int h = 0; h < DAY; h++) {
                        exchange.step(open(exchange.market().currentStep()));
                    }
                    PlayerCompany company = exchange.company(owner).orElse(null);
                    if (company == null) {
                        foundCompany(exchange, owner, "disruptive_startup", "Bust" + day);
                        hireEveryone(exchange, owner);
                        continue;
                    }
                    Venture venture = company.decision(Venture.class).orElseThrow();
                    factorDays += venture.buyerFactor();
                    daysRun++;
                    if (venture.weeks() >= 2 && venture.tractionTier() <= 1 && venture.rebuildingDays() == 0 && !venture.pivotOrdered()) {
                        if (strategy.equals("pivot")) {
                            exchange.decide(owner, new Venture.Pivot(true));
                        } else if (strategy.equals("refound")) {
                            exchange.closeCompany(owner);
                            if (foundCompany(exchange, owner, "disruptive_startup", "Start" + (day + 1)) != Exchange.Result.OK) {
                                broke++;
                                break;
                            }
                            hireEveryone(exchange, owner);
                            refounds++;
                        }
                    }
                    TestCompanies.grantRaises(exchange, owner);
                }
                wealth += (exchange.account(owner).balance() + exchange.company(owner).map(PlayerCompany::vaultCents).orElse(0L)) / 100.0 / worlds;
                fees += exchange.ledger().total(Ledger.Line.FOUNDING_FEES);
                wages += exchange.ledger().total(Ledger.Line.COMPANY_WAGES);
                earned += exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS) + exchange.ledger().total(Ledger.Line.ACQUISITIONS);
            }
            double perDay = factorDays / daysRun;
            System.out.printf("startup %-8s idea value a day %.3f, earned %.0f, wages %.0f, fees %.0f a world-year, %.1f refounds a year, "
                            + "%d of %d worlds too poor to refound, ends with %.0f of 100000%n", strategy, perDay,
                    earned / 100.0 / worlds / 2, wages / 100.0 / worlds / 2, fees / 100.0 / worlds / 2, refounds / (double) worlds / 2, broke, worlds, wealth);
        }
    }

    /**
     * What each tax design would take from each habit, measured without charging it, so every design sees the same worlds. Realized
     * profit is the tax as built. Gains taxes the week's change in what closing everything would leave, sold or not.
     * Both carry losses forward. Holdings takes a share of what long positions are worth each week.
     */
    @Test
    void taxDesigns() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "12"));
        int years = 3;
        double rate = 0.15;
        double holdingsMonthly = 0.01;
        // Each habit's monthly pace in each world: untaxed, then after each design.
        Map<Habit, double[][]> paces = new java.util.EnumMap<>(Habit.class);
        for (Habit habit : Habit.values()) {
            paces.put(habit, new double[4][worlds]);
        }
        for (int w = 0; w < worlds; w++) {
            Map<UUID, long[]> state = new HashMap<>();
            Map<UUID, double[]> owed = new HashMap<>();
            EconomySimulation.Result result = EconomySimulation.run(Habit.values().length, w * 7919L + 11, years, List.of(), (exchange, players) -> {
                for (Player p : players) {
                    Account account = exchange.account(p.id);
                    long value = exchange.margin(p.id).value();
                    long positions = value - account.balance();
                    long profit = positions - account.totalCost() + account.realized();
                    long[] s = state.computeIfAbsent(p.id, id -> new long[] {account.realized(), profit, 0, 0, wealth(exchange, p)});
                    double[] o = owed.computeIfAbsent(p.id, id -> new double[3]);
                    // Realized: this week's closed trades, dividends and interest, against losses carried forward.
                    long realizedBase = s[2] + account.realized() - s[0];
                    o[0] += Math.max(0, realizedBase) * rate;
                    s[2] = Math.min(0, realizedBase);
                    long gainBase = s[3] + profit - s[1];
                    o[1] += Math.max(0, gainBase) * rate;
                    s[3] = Math.min(0, gainBase);
                    s[0] = account.realized();
                    s[1] = profit;
                    long longs = 0;
                    for (Market.Stock stock : exchange.market().stocks()) {
                        long held = account.shares(stock.company().ticker());
                        if (held > 0) {
                            longs += (long) (held * stock.priceCents());
                        }
                    }
                    o[2] += longs * holdingsMonthly * 7 / 30;
                }
            });
            for (Habit habit : Habit.values()) {
                UUID id = new UUID(1, habit.ordinal() + 1);
                double startValue = state.get(id)[4];
                double end = result.multiples().get(habit) * startValue;
                double months = years * 12.0;
                paces.get(habit)[0][w] = Math.pow(Math.max(1e-9, end / startValue), 1 / months);
                for (int d = 0; d < 3; d++) {
                    paces.get(habit)[d + 1][w] = Math.pow(Math.max(1e-9, (end - owed.get(id)[d]) / startValue), 1 / months);
                }
            }
        }
        System.out.printf("tax designs, median of %d worlds of %d years, x a month: %.0f%% of profit, holdings %.1f%% a month%n", worlds, years, rate * 100,
                holdingsMonthly * 100);
        System.out.printf("  %-8s %9s %9s %9s %9s%n", "habit", "untaxed", "realized", "gains", "holdings");
        for (Habit habit : Habit.values()) {
            StringBuilder line = new StringBuilder(String.format("  %-8s", habit));
            for (double[] pace : paces.get(habit)) {
                double[] sorted = pace.clone();
                Arrays.sort(sorted);
                line.append(String.format(" %9.4f", (sorted[worlds / 2 - 1] + sorted[worlds / 2]) / 2));
            }
            System.out.println(line);
        }
    }

    /**
     * Whether skill still beats holding sometimes once a tax on realized profit is charged: a holder of everything against the
     * news trader from {@code BalanceTest}, on the same worlds, with the tax taken from the balance every week.
     */
    @Test
    void skillAgainstHoldingAfterTax() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "48"));
        int[] checkpoints = {30, 90, 180, 360};
        String[] names = {"hold", "news 1/3", "news all"};
        for (long startEmeralds : new long[] {256, 4096}) {
            for (double rate : new double[] {0, 0.15}) {
                double[][][] multiples = new double[names.length][checkpoints.length][worlds];
                for (int strategy = 0; strategy < names.length; strategy++) {
                    for (int w = 0; w < worlds; w++) {
                        UUID player = new UUID(9, 9);
                        Exchange exchange = TestCompanies.exchange(w * 7919L + 13);
                        exchange.deposit(player, startEmeralds);
                        double start = exchange.margin(player).value();
                        Map<String, Integer> boughtAt = new HashMap<>();
                        long taxedTo = 0;
                        long carried = 0;
                        int checkpoint = 0;
                        for (int step = 0; step < DAY * checkpoints[checkpoints.length - 1]; step++) {
                            exchange.step(step % DAY < DAY / 2);
                            if (strategy == 0) {
                                holdEverything(exchange, player, step);
                            } else {
                                tradeTheNews(exchange, player, step, boughtAt, strategy == 1 ? 3 : 1);
                            }
                            Account account = exchange.account(player);
                            if (step % (7 * DAY) == 7 * DAY - 1) {
                                long base = carried + account.realized() - taxedTo;
                                taxedTo = account.realized();
                                carried = Math.min(0, base);
                                account.addBalance(-Math.round(Math.max(0, base) * rate));
                            }
                            if (step == DAY * checkpoints[checkpoint] - 1) {
                                multiples[strategy][checkpoint++][w] = exchange.margin(player).value() / start;
                            }
                        }
                    }
                }
                System.out.printf("skill against holding, %d emeralds, %.0f%% realized tax, over %d worlds:%n", startEmeralds, rate * 100, worlds);
                for (int c = 0; c < checkpoints.length; c++) {
                    StringBuilder line = new StringBuilder(String.format("  %3d days:", checkpoints[c]));
                    for (int strategy = 0; strategy < names.length; strategy++) {
                        double[] sorted = multiples[strategy][c].clone();
                        Arrays.sort(sorted);
                        line.append(String.format("  %s median x%.3f", names[strategy], sorted[worlds / 2]));
                    }
                    for (int strategy = 1; strategy < names.length; strategy++) {
                        int wins = 0;
                        for (int w = 0; w < worlds; w++) {
                            wins += multiples[strategy][c][w] > multiples[0][c][w] ? 1 : 0;
                        }
                        line.append(String.format(", %s beats holding in %d%%", names[strategy], 100 * wins / worlds));
                    }
                    System.out.println(line);
                }
            }
        }
    }

    /**
     * How many emeralds a month a careful news trader can make however rich it is: it puts a fixed amount on each piece of good
     * company news, builds and unwinds the position over a few hours so that prices can pull back between orders, and keeps the rest
     * in cash, so the profit is the news alone. Run with traders off and on, since the traders chase news too.
     */
    @Test
    void newsCapacity() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "24"));
        int days = 180;
        long[] sizes = {64, 128, 256, 512, 1024, 2048};
        int[] spreads = {1, 6};
        for (boolean traders : new boolean[] {false, true}) {
            System.out.printf("news capacity over %d worlds of %d days, traders %s: emeralds a month, median (mean)%n", worlds, days, traders ? "on" : "off");
            for (int spread : spreads) {
                StringBuilder line = new StringBuilder(String.format("  orders over %d hour%s:", spread, spread == 1 ? " " : "s"));
                for (long size : sizes) {
                    double[] monthly = new double[worlds];
                    for (int w = 0; w < worlds; w++) {
                        UUID player = new UUID(9, 9);
                        Exchange exchange = TestCompanies.exchange(w * 7919L + 13);
                        if (traders) {
                            exchange.setTraders(true, true);
                        }
                        exchange.deposit(player, 1_000_000);
                        double start = exchange.margin(player).value();
                        Map<String, long[]> plans = new HashMap<>();
                        long[] readTo = {-1};
                        for (int step = 0; step < DAY * days; step++) {
                            boolean open = step % DAY < DAY / 2;
                            exchange.step(open);
                            if (open) {
                                slicedNews(exchange, player, step, plans, readTo, size, spread);
                            }
                        }
                        monthly[w] = (exchange.margin(player).value() - start) / 100.0 / (days / 30.0);
                    }
                    double[] sorted = monthly.clone();
                    Arrays.sort(sorted);
                    line.append(String.format("  %d: %.0f (%.0f)", size, sorted[worlds / 2], Arrays.stream(monthly).average().orElseThrow()));
                }
                System.out.println(line);
            }
        }
        for (BusinessType type : BusinessType.ALL) {
            System.out.printf("  company %s: earnings capped at %.0f emeralds a month, before wages%n", type.id(), type.monthlyCapCents() / 100.0);
        }
    }

    /**
     * The careful news trader: on fresh good news it plans {@code size} emeralds of the stock and buys a share of it each open hour
     * for {@code spread} hours, then sells the same way after three days or on bad news. A plan is {start step, shares a slice,
     * slices left, selling (0 or 1)}.
     */
    private static void slicedNews(Exchange exchange, UUID player, int step, Map<String, long[]> plans, long[] readTo, long size, int spread) {
        Market market = exchange.market();
        Account account = exchange.account(player);
        for (News news : market.news()) {
            if (news.step() <= readTo[0]) {
                continue;
            }
            readTo[0] = Math.max(readTo[0], news.step());
            MarketEvent event = TestCompanies.headline(news.id());
            if (event == null || event.ticker() == null || market.stock(event.ticker()) == null) {
                continue;
            }
            String ticker = event.ticker();
            long[] plan = plans.get(ticker);
            if (news.direction() > 0 && plan == null) {
                long shares = size * Money.CENTS_PER_EMERALD / market.stock(ticker).midCents();
                plans.put(ticker, new long[] {step, Math.max(1, shares / spread), spread, 0});
            } else if (news.direction() < 0 && plan != null && plan[3] == 0) {
                plan[3] = 1;
                plan[1] = Math.max(1, account.shares(ticker) / spread);
                plan[2] = spread;
            }
        }
        for (String ticker : List.copyOf(plans.keySet())) {
            long[] plan = plans.get(ticker);
            if (plan[3] == 0 && step - plan[0] >= 3 * DAY) {
                plan[3] = 1;
                plan[1] = Math.max(1, account.shares(ticker) / spread);
                plan[2] = spread;
            }
            if (plan[3] == 0 && plan[2] > 0) {
                RegimeTiming.buyWhatFits(exchange, player, ticker, plan[1]);
                plan[2]--;
            } else if (plan[3] == 1) {
                long held = account.shares(ticker);
                long sell = plan[2] <= 1 ? held : Math.min(held, plan[1]);
                if (sell > 0) {
                    exchange.sell(player, ticker, Math.min(sell, Exchange.MAX_ORDER_SHARES));
                }
                plan[2]--;
                if (account.shares(ticker) == 0) {
                    plans.remove(ticker);
                }
            }
        }
    }

    /**
     * Whether reading the bull and bear news pays at any size: a holder of everything that moves to cash when a bear market is
     * announced and back in when it ends, spreading each move over 12 open hours, against one that just holds.
     */
    @Test
    void movingWithTheRegimes() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "24"));
        int days = 360;
        long[] starts = Arrays.stream(System.getenv().getOrDefault("EMERALDSTREET_SIZES", "256,4096,65536").split(",")).mapToLong(Long::parseLong).toArray();
        for (long startEmeralds : starts) {
            double[][] multiples = RegimeTiming.run(worlds, days, startEmeralds);
            double[] hold = multiples[0].clone();
            double[] timed = multiples[1].clone();
            Arrays.sort(hold);
            Arrays.sort(timed);
            int wins = 0;
            for (int w = 0; w < worlds; w++) {
                wins += multiples[1][w] > multiples[0][w] ? 1 : 0;
            }
            double[] edge = RegimeTiming.meanLogEdge(multiples);
            System.out.printf("regimes, %d emeralds over %d days and %d worlds: holding median x%.3f, moving with the regimes x%.3f, which wins in %d%% of worlds,"
                            + " a year's edge x%.3f (x%.3f to x%.3f)%n", startEmeralds, days, worlds, hold[worlds / 2], timed[worlds / 2], 100 * wins / worlds,
                    Math.exp(edge[0]), Math.exp(edge[0] - 2 * edge[1]), Math.exp(edge[0] + 2 * edge[1]));
        }
    }

    /**
     * How long each type of company lasts with an owner who staffs it fully, grants every raise and never decides anything else, and
     * what the locked capital is worth after a year. A smaller vault is a shorter runway through a dry spell.
     */
    @Test
    void companyRunway() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "24"));
        int days = 360;
        UUID owner = new UUID(9, 9);
        System.out.printf("company runway, %d worlds of %d days, owner absent but staffed:%n",
                worlds, days);
        for (BusinessType type : BusinessType.ALL) {
            int bankrupt = 0;
            int firstBankruptcy = Integer.MAX_VALUE;
            double[] multiples = new double[worlds];
            for (int w = 0; w < worlds; w++) {
                Exchange exchange = TestCompanies.exchange(w * 7919L + 13);
                exchange.setTraders(true, true);
                exchange.deposit(owner, 20_000);
                exchange.step(true);
                if (foundCompany(exchange, owner, type.id(), "Runway Co") != Exchange.Result.OK) {
                    throw new IllegalStateException("couldn't found " + type.id());
                }
                for (Person trader : TestCompanies.applicants(exchange)) {
                    exchange.hire(owner, trader.id(), Staff.Role.WORKER);
                }
                long capital = exchange.company(owner).orElseThrow().capitalCents();
                int step = 0;
                for (int day = 0; day < days && exchange.company(owner).isPresent(); day++) {
                    for (int hour = 0; hour < DAY; hour++, step++) {
                        exchange.step(EconomySimulation.open(step));
                    }
                    TestCompanies.grantRaises(exchange, owner);
                    if (exchange.company(owner).isEmpty()) {
                        bankrupt++;
                        firstBankruptcy = Math.min(firstBankruptcy, day);
                    }
                }
                multiples[w] = exchange.company(owner).map(PlayerCompany::vaultCents).orElse(0L) / (double) capital;
            }
            Arrays.sort(multiples);
            System.out.printf("  %-18s capital %5d: bankrupt in %2d of %d worlds%s, vault after a year median x%.2f (p10 x%.2f, p90 x%.2f) of the capital%n",
                    type.id(), type.capitalCents() / Money.CENTS_PER_EMERALD, bankrupt, worlds,
                    bankrupt > 0 ? " (first on day " + firstBankruptcy + ")" : "", multiples[worlds / 2], multiples[worlds / 10], multiples[worlds * 9 / 10]);
        }
    }

    /**
     * What an absent owner who staffs each company fully and founds it again whenever it fails ends up with after a year, paying the
     * capital themselves or borrowing all but the deposit from the Treasury each time they're allowed to. Borrowing and failing until a
     * risky company pays off has to lose money, so a borrower should do no better than an owner who pays, and the Treasury shouldn't
     * have to fund the difference. The year ends with the company closed, so a loan still owed is settled. A poor borrower starts with
     * just the deposit and the fee, and has nothing else to answer for a failure with.
     */
    @Test
    void loanBorrowers() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "24"));
        int days = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_DAYS", "360"));
        UUID owner = new UUID(9, 9);
        long rich = 20_000;
        System.out.printf("loans, %d worlds of %d days, absent owner refounding after each failure, starting with %d emeralds unless poor:%n", worlds, days, rich);
        for (BusinessType type : BusinessType.ALL) {
            if (type.decision() == Venture.KIND) {
                continue;
            }
            for (String strategy : List.of("own", "borrow", "poor")) {
                boolean borrow = !strategy.equals("own");
                long start = strategy.equals("poor")
                        ? (type.capitalCents() - Treasury.loanFor(type) + type.feeCents()) / Money.CENTS_PER_EMERALD + 1 : rich;
                double[] profits = new double[worlds];
                int failures = 0;
                int defaults = 0;
                long treasuryNet = 0;
                for (int w = 0; w < worlds; w++) {
                    Exchange exchange = TestCompanies.exchange(w * 7919L + 13);
                    exchange.setTraders(true, true);
                    exchange.deposit(owner, start);
                    exchange.step(true);
                    int step = 0;
                    int foundings = 0;
                    for (int day = 0; day < days; day++) {
                        if (exchange.company(owner).isEmpty()) {
                            boolean borrowing = borrow && exchange.loanBanDays(owner) == 0;
                            if (exchange.foundCompany(owner, type.id(), "Again " + foundings, borrowing) == Exchange.Result.OK) {
                                foundings++;
                                hireEveryone(exchange, owner);
                            }
                        }
                        for (int hour = 0; hour < DAY; hour++, step++) {
                            exchange.step(EconomySimulation.open(step));
                        }
                        TestCompanies.grantRaises(exchange, owner);
                    }
                    exchange.closeCompany(owner);
                    if (exchange.ledgerMismatch() != 0) {
                        throw new IllegalStateException("ledger mismatch " + exchange.ledgerMismatch());
                    }
                    profits[w] = (exchange.account(owner).balance() - start * Money.CENTS_PER_EMERALD) / (double) Money.CENTS_PER_EMERALD;
                    failures += foundings - 1;
                    Ledger ledger = exchange.ledger();
                    defaults += ledger.total(Ledger.Line.LOANS_WRITTEN_OFF) > 0 ? 1 : 0;
                    treasuryNet += ledger.total(Ledger.Line.LOANS_REPAID) - ledger.total(Ledger.Line.LOANS_LENT);
                }
                double mean = Arrays.stream(profits).average().orElse(0);
                Arrays.sort(profits);
                long ahead = Arrays.stream(profits).filter(profit -> profit > 0).count();
                System.out.printf("  %-18s %-6s profit mean %7.0f, median %7.0f (p10 %7.0f, p90 %7.0f), ahead in %2d of %d, %3d failures,"
                                + " %2d worlds with a default, Treasury net %7.0f a world%n", type.id(), strategy, mean, profits[worlds / 2],
                        profits[worlds / 10], profits[worlds * 9 / 10], ahead, worlds, failures, defaults, treasuryNet / 100.0 / worlds);
            }
        }
    }

    /**
     * Corporate tax against holding: an owner who pays the capital themself, staffs the company fully, takes profit out every month and
     * closes it after a year, taxed, next to a holder of everything given the same capital and fee in the same world. Reports what each
     * made and how much of the owner's profit before tax went in corporate tax.
     */
    @Test
    void corporateTax() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "24"));
        int days = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_DAYS", "360"));
        UUID owner = new UUID(9, 9);
        UUID holder = new UUID(9, 10);
        System.out.printf("corporate tax, %d worlds of %d days, owner taking profit monthly against a holder of the same money:%n", worlds, days);
        for (BusinessType type : BusinessType.ALL) {
            long stake = (type.capitalCents() + type.feeCents()) / Money.CENTS_PER_EMERALD;
            double[] after = new double[worlds];
            double before = 0;
            double[] held = new double[worlds];
            double tax = 0;
            int taxedWorlds = 0;
            for (int w = 0; w < worlds; w++) {
                Exchange exchange = TestCompanies.exchange(w * 7919L + 13);
                exchange.setTraders(true, true);
                exchange.setTaxEnabled(true);
                exchange.deposit(owner, stake);
                exchange.deposit(holder, stake);
                exchange.step(true);
                if (foundCompany(exchange, owner, type.id(), "Owned") != Exchange.Result.OK) {
                    throw new IllegalStateException("couldn't found " + type.id());
                }
                hireEveryone(exchange, owner);
                int step = 0;
                for (int day = 0; day < days; day++) {
                    for (int hour = 0; hour < DAY; hour++, step++) {
                        holdEverything(exchange, holder, step);
                        exchange.step(EconomySimulation.open(step));
                    }
                    TestCompanies.grantRaises(exchange, owner);
                    if (day % 30 == 29) {
                        exchange.takeCompanyProfit(owner);
                    }
                    if (exchange.company(owner).isEmpty()) {
                        break;
                    }
                }
                exchange.closeCompany(owner);
                // Past the next tax day, so that what closing took out is taxed too.
                do {
                    exchange.step(EconomySimulation.open(step++));
                } while (exchange.market().currentStep() % Exchange.DIVIDEND_INTERVAL != 0);
                if (exchange.ledgerMismatch() != 0) {
                    throw new IllegalStateException("ledger mismatch " + exchange.ledgerMismatch());
                }
                Account account = exchange.account(owner);
                long start = stake * Money.CENTS_PER_EMERALD;
                after[w] = (account.balance() - start) / (double) Money.CENTS_PER_EMERALD;
                before += (account.balance() + account.corporateTaxPaid() - start) / (double) Money.CENTS_PER_EMERALD;
                tax += account.corporateTaxPaid() / (double) Money.CENTS_PER_EMERALD;
                taxedWorlds += account.corporateTaxPaid() > 0 ? 1 : 0;
                held[w] = (exchange.margin(holder).value() - start) / (double) Money.CENTS_PER_EMERALD;
            }
            double mean = Arrays.stream(after).average().orElse(0);
            double heldMean = Arrays.stream(held).average().orElse(0);
            Arrays.sort(after);
            Arrays.sort(held);
            System.out.printf("  %-18s stake %5d: owner %6.0f after tax (median %6.0f), %6.0f before; corporate tax %4.0f a world, paid in %2d of %d;"
                            + " holder %6.0f (median %6.0f)%n", type.id(), stake, mean, after[worlds / 2], before / worlds, tax / worlds,
                    taxedWorlds, worlds, heldMean, held[worlds / 2]);
        }
    }

    /** Puts most of its cash into everything at the start and again each week, so dividends are reinvested. */
    private static void holdEverything(Exchange exchange, UUID player, int step) {
        if (step % (7 * DAY) != 0) {
            return;
        }
        long each = exchange.account(player).balance() * 9 / 10 / TestCompanies.ALL.size();
        for (Company company : TestCompanies.ALL) {
            Market.Stock stock = exchange.market().stock(company.ticker());
            if (stock != null) {
                long shares = each / stock.midCents();
                RegimeTiming.buyWhatFits(exchange, player, company.ticker(), shares);
            }
        }
    }

    /** {@code BalanceTest}'s news trader: buys good news, sells on bad news or after three days. */
    private static void tradeTheNews(Exchange exchange, UUID player, int step, Map<String, Integer> boughtAt, int slices) {
        if (step % DAY >= DAY / 2) {
            return;
        }
        Market market = exchange.market();
        for (String ticker : List.copyOf(boughtAt.keySet())) {
            if (step - boughtAt.get(ticker) >= 3 * DAY) {
                long shares = exchange.account(player).shares(ticker);
                if (shares > 0) {
                    exchange.sell(player, ticker, Math.min(shares, Exchange.MAX_ORDER_SHARES));
                }
                boughtAt.remove(ticker);
            }
        }
        long newsAge = step % DAY == 0 ? DAY / 2 : 1;
        for (News news : market.news()) {
            MarketEvent event = TestCompanies.headline(news.id());
            if (event == null || event.ticker() == null || market.stock(event.ticker()) == null || market.currentStep() - news.step() >= newsAge) {
                continue;
            }
            long shares = exchange.account(player).shares(event.ticker());
            if (news.direction() > 0 && !boughtAt.containsKey(event.ticker())) {
                long buy = exchange.account(player).balance() / market.stock(event.ticker()).midCents() * 9 / 10 / slices;
                if (RegimeTiming.buyWhatFits(exchange, player, event.ticker(), buy)) {
                    boughtAt.put(event.ticker(), step);
                }
            } else if (news.direction() < 0 && shares > 0) {
                exchange.sell(player, event.ticker(), Math.min(shares, Exchange.MAX_ORDER_SHARES));
                boughtAt.remove(event.ticker());
            }
        }
    }

    /** How far each company's log fair value spreads in a year, against what its news alone would give. */
    @Test
    void varianceSources() {
        int seeds = 300;
        for (Company company : TestCompanies.ALL) {
            String ticker = company.ticker();
            double sum = 0;
            double sumSq = 0;
            int bankruptcies = 0;
            double[] multiples = new double[seeds];
            for (int seed = 0; seed < seeds; seed++) {
                Exchange exchange = TestCompanies.exchange(seed * 9973L + 5);
                Market market = exchange.market();
                double start = Math.log(company.startCents());
                double cycleLog = 0;
                double lastFair = 0;
                boolean listed = true;
                for (int h = 0; h < 360 * DAY; h++) {
                    exchange.step(open(h));
                    Market.Stock stock = market.stock(ticker);
                    if (stock != null) {
                        lastFair = stock.logFair - start + stock.company().splits() * Market.SPLIT_LOG;
                        listed = true;
                    } else if (listed && market.isRestructuring(ticker)) {
                        cycleLog += lastFair;
                        lastFair = 0;
                        listed = false;
                        bankruptcies++;
                    }
                }
                double change = cycleLog + lastFair;
                sum += change;
                sumSq += change * change;
                multiples[seed] = Math.exp(change);
            }
            System.out.printf("variance %s: a year's fair value multiple: %s (%.2f bankruptcies/yr)%n", ticker, dist(multiples), bankruptcies / (double) seeds);
            double mean = sum / seeds;
            double variance = sumSq / seeds - mean * mean;
            double events = 0;
            for (MarketEvent event : TestCompanies.EVENTS) {
                double size = event.magnitude() * event.effectOn(company);
                events += size * size * (1 + 0.36 / 12) * 0.8 / Market.HOURS_PER_EVENT * 360 * DAY;
            }
            double lasting = Market.lasting(company);
            double noise = lasting * lasting * 360 * DAY;
            System.out.printf("variance %s: a year's log fair change has mean %+.3f, variance %.3f (sd %.2f): events %.3f, noise %.3f, regimes and stories %.3f%n",
                    ticker, mean, variance, Math.sqrt(variance), events, noise, variance - events - noise);
        }
    }

    /**
     * What the Ministry's thermostat reads on servers as they ship, and what it does about it: each fortnight's net created as a
     * share of what the exchange owes players, the measures it announces, and every habit's pace with it on and off.
     */
    @Test
    void ministryThermostat() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "8"));
        int years = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_YEARS", "2"));
        int count = Habit.values().length * 2;
        // EMERALDSTREET_FRESH_SEEDS runs worlds from a second formula, as in OwnerAgainstHolder.
        boolean fresh = System.getenv("EMERALDSTREET_FRESH_SEEDS") != null;
        List<Double> rates = new ArrayList<>();
        Map<String, Integer> measures = new HashMap<>();
        Map<Habit, Double> governed = new java.util.EnumMap<>(Habit.class);
        Map<Habit, Double> taxed = new java.util.EnumMap<>(Habit.class);
        int ledgerErrors = 0;
        long[] money = new long[4];
        for (int w = 0; w < worlds; w++) {
            long seed = fresh ? 6151L * w + 50_021 : 31_337L * w + 11;
            long[] mark = {Long.MIN_VALUE};
            int[] week = {0};
            long[] readTo = {-1};
            EconomySimulation.Result on = EconomySimulation.runGoverned(count, seed, years, (exchange, players) -> {
                for (News news : exchange.market().news()) {
                    if (news.step() > readTo[0] && news.id().startsWith("policy_announced_")) {
                        measures.merge(news.id().substring("policy_announced_".length()), 1, Integer::sum);
                    }
                }
                readTo[0] = exchange.market().currentStep();
                if (exchange.market().currentStep() >= (long) years * 360 * DAY - 7 * DAY) {
                    money[0] = exchange.treasury().balance();
                    money[1] = exchange.ledger().total(Ledger.Line.POLICY_GRANTS);
                    money[2] = exchange.ledger().total(Ledger.Line.POLICY_LEVIES);
                    money[3] = exchange.ledger().total(Ledger.Line.TAX);
                }
                if (week[0]++ % 2 == 0) {
                    long net = exchange.ledger().netCreated();
                    Ledger.Audit audit = exchange.audit();
                    if (mark[0] != Long.MIN_VALUE && audit.valued() && audit.promises() > 0) {
                        rates.add((net - mark[0]) / (double) audit.promises());
                    }
                    mark[0] = net;
                }
            });
            EconomySimulation.Result off = EconomySimulation.runTaxed(count, seed, years, List.of());
            ledgerErrors += on.ledgerErrors();
            System.out.printf("thermostat: world %d ends with the Treasury at %s: grants %s, levies %s, tax %s%n", w, Money.format(money[0]),
                    Money.format(money[1]), Money.format(money[2]), Money.format(money[3]));
            for (Habit habit : Habit.values()) {
                governed.merge(habit, on.monthly(habit) / worlds, Double::sum);
                taxed.merge(habit, off.monthly(habit) / worlds, Double::sum);
            }
        }
        double[] sorted = rates.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        System.out.printf("thermostat: %d fortnights, net created as a share of what's owed: %s%n", sorted.length, dist(sorted));
        long plentiful = rates.stream().filter(r -> r > Ministry.TIGHTEN_ABOVE).count();
        long scarce = rates.stream().filter(r -> r < Ministry.EASE_BELOW).count();
        System.out.printf("thermostat: plentiful %.0f%%, scarce %.0f%% of fortnights%n", 100.0 * plentiful / sorted.length,
                100.0 * scarce / sorted.length);
        System.out.printf("thermostat: measures announced over %d world-years: %s%n", worlds * years, new java.util.TreeMap<>(measures));
        for (Habit habit : Habit.values()) {
            System.out.printf("thermostat: %-10s monthly x%.4f governed, x%.4f taxed only%n", habit, governed.get(habit), taxed.get(habit));
        }
        System.out.printf("thermostat: weeks with ledger errors %d%n", ledgerErrors);
        assertEquals(0, ledgerErrors, "ministryThermostat ledger errors");
    }

    /**
     * Growth and the carry: an absent owner who staffs each company fully and fills its crew lead places, kept private and small, kept
     * private and grown with every spare emerald until the growth fee on the next one reaches half, and listed after a month with a 20%
     * carry, selling a buyer every share the public may hold at book value, and grown the same way. All close after a year. The buyer is
     * compared with a holder of everything given the same money in the same world. The listed owner should come out ahead by about the
     * carry, and a buyer of a risky type should do about as well as holding everything on average, with a wider spread.
     */
    @Test
    void growthAndCarry() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "24"));
        int days = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_DAYS", "360"));
        boolean fresh = System.getenv("EMERALDSTREET_FRESH_SEEDS") != null;
        Long review = System.getenv("EMERALDSTREET_REVIEW_SEED") == null ? null : Long.parseLong(System.getenv("EMERALDSTREET_REVIEW_SEED"));
        double growUntil = OwnerAgainstHolder.GROW_UNTIL;
        UUID owner = new UUID(9, 9);
        UUID buyer = new UUID(9, 11);
        UUID holder = new UUID(9, 12);
        String[] modes = {"private", "grown", "listed"};
        System.out.printf(Locale.ROOT, "growth, %d worlds of %d days, absent owner, private, private and grown, and listed with a 20%% carry and grown,"
                + " growing until the fee on the next emerald is %.0f%%:%n", worlds, days, growUntil * 100);
        for (BusinessType type : BusinessType.ALL) {
            long stake = (type.capitalCents() + type.feeCents() + Math.round(type.capitalCents() * Listing.LISTING_FEE)) / Money.CENTS_PER_EMERALD + 1;
            long buyerStake = type.capitalCents() * 12 / 10 / Money.CENTS_PER_EMERALD;
            double[][] owners = new double[modes.length][worlds];
            double[][] scales = new double[modes.length][worlds];
            double[][] fees = new double[modes.length][worlds];
            double[] buyers = new double[worlds];
            double[] holders = new double[worlds];
            int[] failed = new int[modes.length];
            for (int w = 0; w < worlds; w++) {
                long seed = review != null ? w * 104_729L + review : fresh ? w * 7919L + 100_003 : w * 7919L + 13;
                for (int mode = 0; mode < modes.length; mode++) {
                    boolean listing = mode == 2;
                    boolean growing = mode > 0;
                    Exchange exchange = TestCompanies.exchange(seed);
                    exchange.setTraders(true, true);
                    exchange.deposit(owner, stake);
                    if (listing) {
                        exchange.deposit(buyer, buyerStake);
                        exchange.deposit(holder, buyerStake);
                    }
                    exchange.step(true);
                    if (foundCompany(exchange, owner, type.id(), "Growing") != Exchange.Result.OK) {
                        throw new IllegalStateException("couldn't found " + type.id());
                    }
                    hireEveryone(exchange, owner);
                    int step = 1;
                    for (int day = 0; day < days; day++) {
                        for (int hour = 0; hour < DAY; hour++, step++) {
                            if (listing) {
                                holdEverything(exchange, holder, step);
                            }
                            exchange.step(EconomySimulation.open(step));
                        }
                        TestCompanies.grantRaises(exchange, owner);
                        if (exchange.company(owner).isEmpty()) {
                            failed[mode]++;
                            break;
                        }
                        PlayerCompany company = exchange.company(owner).orElseThrow();
                        if (listing && company.listing().isEmpty() && exchange.goPublic(owner, "GROW", 0, 20) == Exchange.Result.OK) {
                            double price = company.bookPerShare() * 1.02;
                            long shares = Math.min(company.listing().orElseThrow().sharesLeft(), (long) (exchange.account(buyer).balance() / price));
                            if (exchange.buy(buyer, "GROW", shares) != Exchange.Result.OK) {
                                throw new IllegalStateException("couldn't buy " + shares + " of " + type.id());
                            }
                        }
                        long target = Math.min(Growth.maxCapital(company),
                                Math.round(type.capitalCents() * (1 + growUntil / Growth.feeSlope(company))));
                        if (growing && (!listing || company.listing().isPresent()) && company.capitalCents() < target) {
                            long amount = Math.min(target - company.capitalCents(), Exchange.growthRoomCents(company));
                            if (amount > 0 && exchange.expandCompany(owner, amount) == Exchange.Result.OK) {
                                scales[mode][w] = company.scale();
                                hireEveryone(exchange, owner);
                            }
                        }
                    }
                    if (exchange.company(owner).isPresent()) {
                        scales[mode][w] = Math.max(scales[mode][w], exchange.company(owner).orElseThrow().scale());
                        exchange.closeCompany(owner);
                    }
                    if (exchange.ledgerMismatch() != 0) {
                        throw new IllegalStateException("ledger mismatch " + exchange.ledgerMismatch());
                    }
                    owners[mode][w] = (exchange.account(owner).balance() - stake * Money.CENTS_PER_EMERALD) / (double) Money.CENTS_PER_EMERALD;
                    fees[mode][w] = exchange.ledger().total(Ledger.Line.GROWTH_FEES) / (double) Money.CENTS_PER_EMERALD;
                    if (listing) {
                        long start = buyerStake * Money.CENTS_PER_EMERALD;
                        buyers[w] = (exchange.account(buyer).balance() - start) / (double) start;
                        holders[w] = (exchange.margin(holder).value() - start) / (double) start;
                    }
                }
            }
            for (int mode = 0; mode < modes.length; mode++) {
                System.out.printf(Locale.ROOT, "  %-18s %-8s owner %7.0f (median %7.0f), failed %2d of %d, grown to x%.2f on average, growth fees %6.0f%n",
                        mode == 0 ? type.id() : "", modes[mode], mean(owners[mode]), median(owners[mode]), failed[mode], worlds,
                        Arrays.stream(scales[mode]).average().orElse(0), mean(fees[mode]));
            }
            System.out.printf("  %-18s buyer %s, holder of everything %s (returns over the year)%n", "", dist(buyers), dist(holders));
        }
    }

    /**
     * Economic verification on a server as it ships (tax, loans, the Ministry, traders, dormancy and the Pension Fund on):
     * <ol>
     *   <li>Engaged private grown owner vs. engaged listed founder (with a real outside buyer, 20% carry, 50% dividend payout).</li>
     *   <li>Human investor in an engaged listed company vs. passive market holder with the same starting emeralds.</li>
     *   <li>Two-account fake-IPO exploit test: founder + alt colluding via a fake IPO (online daily and online half the time, losing
     *       dormancy) compared with two separate private companies and a single private grown player with the same combined capital.</li>
     * </ol>
     */
    @Test
    void engagedPublicCompaniesAndFakeIpo() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "24"));
        int days = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_DAYS", "720"));
        boolean fresh = System.getenv("EMERALDSTREET_FRESH_SEEDS") != null;
        Long review = System.getenv("EMERALDSTREET_REVIEW_SEED") == null ? null : Long.parseLong(System.getenv("EMERALDSTREET_REVIEW_SEED"));
        double growUntil = OwnerAgainstHolder.GROW_UNTIL;
        UUID founder = new UUID(9, 21);
        UUID buyer = new UUID(9, 22);
        UUID holder = new UUID(9, 23);
        System.out.printf(Locale.ROOT, "engaged public companies & fake-IPO check, %d worlds of %d days (as shipped):%n", worlds, days);
        for (BusinessType type : BusinessType.ALL) {
            long founderStart = Math.round(type.capitalCents() * 1.2 / Money.CENTS_PER_EMERALD) + 100;
            long buyerStart = Math.round(type.capitalCents() * 2.0 / Money.CENTS_PER_EMERALD);
            long combinedStart = founderStart + buyerStart;
            double[] privOwner = new double[worlds];
            double[] listOwner = new double[worlds];
            double[] buyerRet = new double[worlds];
            double[] holderRet = new double[worlds];
            double[] fakeIpoOnline = new double[worlds];
            double[] twoPrivateOnline = new double[worlds];
            double[] soloCombined = new double[worlds];
            double[] fakeIpoPartTime = new double[worlds];
            double[] privScale = new double[worlds];
            double[] listScale = new double[worlds];
            int[] listedBeatsPrivate = {0};
            int[] buyerBeatsHolder = {0};

            java.util.stream.IntStream.range(0, worlds).parallel().forEach(w -> {
                long seed = review != null ? w * 104_729L + review : fresh ? w * 7919L + 100_003 : w * 6151L + 3;

                // 1. Engaged private grown owner (founderStart).
                double[] pRes = runEngaged(seed, days, type, founderStart, 0, false, false, true, growUntil, founder, buyer, holder);
                privOwner[w] = pRes[0];
                privScale[w] = pRes[3];

                // 2. Engaged listed founder (founderStart) + real outside buyer (buyerStart) + passive holder (buyerStart).
                double[] lRes = runEngaged(seed, days, type, founderStart, buyerStart, true, false, true, growUntil, founder, buyer, holder);
                listOwner[w] = lRes[0];
                buyerRet[w] = lRes[1];
                holderRet[w] = lRes[2];
                listScale[w] = lRes[3];
                fakeIpoOnline[w] = (lRes[4] + lRes[5]) / combinedStart;

                // 3a. Two separate private companies (same combinedStart, online daily).
                double[] tpRes = runTwoPrivate(seed, days, type, founderStart, buyerStart, true, growUntil, founder, buyer);
                twoPrivateOnline[w] = tpRes[0] / combinedStart;

                // 3b. Single private grown player with the same combinedStart (online daily).
                double[] scRes = runEngaged(seed, days, type, combinedStart, 0, false, false, true, growUntil, founder, buyer, holder);
                soloCombined[w] = scRes[4] / combinedStart;

                // 3c. Fake IPO with owner offline half the days (listed company never sleeps!).
                double[] fpRes = runEngaged(seed, days, type, founderStart, buyerStart, true, false, false, growUntil, founder, buyer, holder);
                fakeIpoPartTime[w] = (fpRes[4] + fpRes[5]) / combinedStart;
            });

            for (int w = 0; w < worlds; w++) {
                if (listOwner[w] > privOwner[w]) {
                    listedBeatsPrivate[0]++;
                }
                if (buyerRet[w] > holderRet[w]) {
                    buyerBeatsHolder[0]++;
                }
            }
            System.out.printf(Locale.ROOT, "  %-18s founder private %s (x%.2f)  vs  listed %s (x%.2f)  [listed beats private in %d/%d]%n",
                    type.id(), dist(privOwner), mean(privScale), dist(listOwner), mean(listScale), listedBeatsPrivate[0], worlds);
            System.out.printf(Locale.ROOT, "  %-18s buyer   %s  vs  holder %s  [buyer beats holder in %d/%d]%n",
                    "", dist(buyerRet), dist(holderRet), buyerBeatsHolder[0], worlds);
            System.out.printf(Locale.ROOT, "  %-18s fakeIPO %s  twoPrivate %s  soloCombined %s  fakeIPO(50%%on) %s%n",
                    "", dist(fakeIpoOnline), dist(twoPrivateOnline), dist(soloCombined), dist(fakeIpoPartTime));
        }
    }

    /** Returns {founderMultiple, buyerMultiple, holderMultiple, finalScale, founderWealthE, buyerWealthE}. */
    private static double[] runEngaged(long seed, int days, BusinessType type, long founderStart, long buyerStart,
                                       boolean list, boolean closeAtEnd, boolean alwaysOnline, double growUntil,
                                       UUID founder, UUID buyer, UUID holder) {
        Exchange exchange = TestCompanies.exchange(seed);
        TestCompanies.asShipped(exchange);
        exchange.deposit(founder, founderStart);
        exchange.account(founder).setName("F");
        if (buyerStart > 0) {
            exchange.deposit(buyer, buyerStart);
            exchange.account(buyer).setName("B");
            exchange.deposit(holder, buyerStart);
            exchange.account(holder).setName("H");
        }
        exchange.step(true);
        EconomySimulation.Player founderHolder = new EconomySimulation.Player(founder, Habit.HOLDER);
        EconomySimulation.Player buyerHolder = new EconomySimulation.Player(buyer, Habit.HOLDER);
        EconomySimulation.Player pureHolder = new EconomySimulation.Player(holder, Habit.HOLDER);
        Random random = new Random(seed);
        exchange.markSeen(founder);
        if (buyerStart > 0) {
            exchange.markSeen(buyer);
            exchange.markSeen(holder);
        }
        foundCompany(exchange, founder, type.id(), "Firm");
        hireEveryone(exchange, founder);
        String regime = "regime_neutral";
        for (int day = 0; day < days; day++) {
            boolean online = alwaysOnline || (day / 7) % 2 == 0;
            if (online) {
                if (day % 7 == 0) {
                    if (exchange.company(founder).isEmpty()) {
                        foundCompany(exchange, founder, type.id(), "Firm" + day);
                    }
                    if (exchange.company(founder).isPresent()) {
                        hireEveryone(exchange, founder);
                    }
                    PlayerCompany company = exchange.company(founder).orElse(null);
                    if (list && company != null) {
                        if (company.listing().isEmpty()) {
                            exchange.goPublic(founder, "FIRM", 0, 20, 50);
                        }
                        company.listing().ifPresent(l -> {
                            long avail = l.primaryAvailable(exchange.orderBook().lockedFounderAskShares(l.ticker()));
                            if (avail > 0 && company.bookPerShare() > 0) {
                                long afford = (long) (exchange.account(buyer).balance() / (company.bookPerShare() * 1.02));
                                long qty = Math.min(avail, Math.min(afford, Exchange.MAX_ORDER_SHARES));
                                if (qty > 0) {
                                    exchange.buy(buyer, l.ticker(), qty);
                                }
                            }
                        });
                    }
                    if (company != null && company.loanCents() == 0) {
                        long target = Math.min(Growth.maxCapital(company),
                                Math.round(type.capitalCents() * (1 + growUntil / Growth.feeSlope(company))));
                        long wanted = target - company.capitalCents();
                        if (wanted > 0) {
                            long amount = Math.min(wanted, Exchange.growthRoomCents(company));
                            if (amount > 0) {
                                exchange.expandCompany(founder, amount);
                                hireEveryone(exchange, founder);
                            }
                        }
                    }
                    exchange.takeCompanyProfit(founder);
                }
                OwnerAgainstHolder.decide(exchange, founder, regime);
                TestCompanies.grantRaises(exchange, founder);
            }
            long dawn = exchange.market().currentStep();
            for (int hour = 0; hour < DAY; hour++) {
                long now = exchange.market().currentStep();
                boolean open = open(now);
                if (online) {
                    exchange.markSeen(founder);
                }
                if (buyerStart > 0) {
                    exchange.markSeen(buyer);
                    exchange.markSeen(holder);
                }
                exchange.step(open);
                if (open) {
                    if (online) {
                        act(exchange, founderHolder, List.of(), random, now);
                    }
                    if (buyerStart > 0) {
                        // Buyer only puts leftover cash into regular shares after the IPO subscription has happened.
                        if (exchange.company(founder).flatMap(PlayerCompany::listing).map(Listing::publicShares).orElse(0L) > 0) {
                            act(exchange, buyerHolder, List.of(), random, now);
                        }
                        act(exchange, pureHolder, List.of(), random, now);
                    }
                }
            }
            for (News news : exchange.market().news()) {
                if (news.step() >= dawn && news.id().startsWith("regime_")) {
                    regime = news.id();
                }
            }
        }
        double scale = exchange.company(founder).map(PlayerCompany::scale).orElse(0.0);
        if (closeAtEnd && exchange.company(founder).isPresent()) {
            exchange.closeCompany(founder);
        }
        if (exchange.ledgerMismatch() != 0 || exchange.wagesMismatch() != 0) {
            throw new IllegalStateException("mismatch ledger=" + exchange.ledgerMismatch() + " wages=" + exchange.wagesMismatch());
        }
        double fWealth = (exchange.margin(founder).value() + exchange.companyStake(founder)) / (double) Money.CENTS_PER_EMERALD;
        double bWealth = buyerStart > 0 ? exchange.margin(buyer).value() / (double) Money.CENTS_PER_EMERALD : 0;
        double hWealth = buyerStart > 0 ? exchange.margin(holder).value() / (double) Money.CENTS_PER_EMERALD : 0;
        return new double[] {
                fWealth / founderStart,
                buyerStart > 0 ? bWealth / buyerStart : 0,
                buyerStart > 0 ? hWealth / buyerStart : 0,
                scale, fWealth, bWealth
        };
    }

    /** Two accounts each running their own private company on the same schedule, returning {combinedWealthE}. */
    private static double[] runTwoPrivate(long seed, int days, BusinessType type, long startA, long startB,
                                          boolean alwaysOnline, double growUntil, UUID a, UUID b) {
        Exchange exchange = TestCompanies.exchange(seed);
        TestCompanies.asShipped(exchange);
        exchange.deposit(a, startA);
        exchange.deposit(b, startB);
        exchange.account(a).setName("A");
        exchange.account(b).setName("B");
        exchange.step(true);
        EconomySimulation.Player holderA = new EconomySimulation.Player(a, Habit.HOLDER);
        EconomySimulation.Player holderB = new EconomySimulation.Player(b, Habit.HOLDER);
        Random random = new Random(seed);
        exchange.markSeen(a);
        exchange.markSeen(b);
        foundCompany(exchange, a, type.id(), "FirmA");
        foundCompany(exchange, b, type.id(), "FirmB");
        hireEveryone(exchange, a);
        hireEveryone(exchange, b);
        String regime = "regime_neutral";
        for (int day = 0; day < days; day++) {
            boolean online = alwaysOnline || (day / 7) % 2 == 0;
            if (online) {
                for (UUID owner : List.of(a, b)) {
                    if (day % 7 == 0) {
                        if (exchange.company(owner).isEmpty()) {
                            foundCompany(exchange, owner, type.id(), "Firm" + owner.getLeastSignificantBits() + "d" + day);
                        }
                        if (exchange.company(owner).isPresent()) {
                            hireEveryone(exchange, owner);
                        }
                        PlayerCompany company = exchange.company(owner).orElse(null);
                        if (company != null && company.loanCents() == 0) {
                            long target = Math.min(Growth.maxCapital(type, false),
                                    Math.round(type.capitalCents() * (1 + growUntil / Growth.FEE_SLOPE)));
                            long wanted = target - company.capitalCents();
                            if (wanted > 0) {
                                long amount = Math.min(wanted, Exchange.growthRoomCents(company));
                                if (amount > 0) {
                                    exchange.expandCompany(owner, amount);
                                    hireEveryone(exchange, owner);
                                }
                            }
                        }
                        exchange.takeCompanyProfit(owner);
                    }
                    OwnerAgainstHolder.decide(exchange, owner, regime);
                    TestCompanies.grantRaises(exchange, owner);
                }
            }
            long dawn = exchange.market().currentStep();
            for (int hour = 0; hour < DAY; hour++) {
                long now = exchange.market().currentStep();
                boolean open = open(now);
                if (online) {
                    exchange.markSeen(a);
                    exchange.markSeen(b);
                }
                exchange.step(open);
                if (open && online) {
                    act(exchange, holderA, List.of(), random, now);
                    act(exchange, holderB, List.of(), random, now);
                }
            }
            for (News news : exchange.market().news()) {
                if (news.step() >= dawn && news.id().startsWith("regime_")) {
                    regime = news.id();
                }
            }
        }
        if (exchange.ledgerMismatch() != 0 || exchange.wagesMismatch() != 0) {
            throw new IllegalStateException("mismatch ledger=" + exchange.ledgerMismatch() + " wages=" + exchange.wagesMismatch());
        }
        double total = (exchange.margin(a).value() + exchange.companyStake(a) + exchange.margin(b).value() + exchange.companyStake(b))
                / (double) Money.CENTS_PER_EMERALD;
        return new double[] {total};
    }

    private static double mean(double[] values) {
        return Arrays.stream(values).average().orElse(0);
    }

    private static double median(double[] values) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    // ---------------------------------------------------------------------------------------------------------------------------
    // Cover-ups by the accountant's mood.

    private enum Answer { DISCLOSE, CONTENT_ONLY, ALWAYS }

    /** What a run of {@link #coverUpsByMood} found. */
    private record CoverUpRun(double wealth, int[] moods, int coveredUp, int exposed, int[] hiddenDays) {
    }

    /**
     * {@code EconomyTest}'s server, with and without the farmer's farm in the same world. The farmer holds one stock and the holder all of
     * them, so the farmer against the holder is mostly one stock against the average; the farm's own part is the farmer with the farm
     * against the farmer without it. Prints both as monthly growth points, p10 / median / p90, over {@code EMERALDSTREET_WORLDS} worlds,
     * with {@code EMERALDSTREET_FRESH_SEEDS} and {@code EMERALDSTREET_REVIEW_SEED} as in {@code OwnerAgainstHolder}.
     */
    @Test
    void farmerAgainstHolder() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "48"));
        boolean fresh = System.getenv("EMERALDSTREET_FRESH_SEEDS") != null;
        Long review = System.getenv("EMERALDSTREET_REVIEW_SEED") == null ? null : Long.parseLong(System.getenv("EMERALDSTREET_REVIEW_SEED"));
        int count = EconomySimulation.Habit.values().length;
        double[] overHolder = new double[worlds];
        double[] farmPart = new double[worlds];
        double[] unfarmedOverHolder = new double[worlds];
        java.util.stream.IntStream.range(0, worlds).parallel().forEach(w -> {
            long seed = review != null ? w * 104_729L + review : fresh ? w * 7919L + 100_003 : w * 6151L + 3;
            EconomySimulation.Result farmed = EconomySimulation.run(count, seed, 5, List.of(), (e, p) -> {
            }, false, false, true);
            EconomySimulation.Result quiet = EconomySimulation.run(count, seed, 5, List.of(), (e, p) -> {
            }, false, false, false);
            overHolder[w] = 100 * (farmed.monthly(EconomySimulation.Habit.FARMER) - farmed.monthly(EconomySimulation.Habit.HOLDER));
            unfarmedOverHolder[w] = 100 * (quiet.monthly(EconomySimulation.Habit.FARMER) - quiet.monthly(EconomySimulation.Habit.HOLDER));
            farmPart[w] = 100 * (farmed.monthly(EconomySimulation.Habit.FARMER) - quiet.monthly(EconomySimulation.Habit.FARMER));
            if (Math.abs(farmPart[w]) > 0.5) {
                System.out.printf(Locale.ROOT, "  world %d (seed %d): farmer x%.4f with the farm, x%.4f without, holder x%.4f / x%.4f, over 5 years x%.2f / x%.2f%n",
                        w, seed, farmed.monthly(EconomySimulation.Habit.FARMER), quiet.monthly(EconomySimulation.Habit.FARMER),
                        farmed.monthly(EconomySimulation.Habit.HOLDER), quiet.monthly(EconomySimulation.Habit.HOLDER),
                        farmed.multiples().get(EconomySimulation.Habit.FARMER), quiet.multiples().get(EconomySimulation.Habit.FARMER));
            }
        });
        long over = Arrays.stream(overHolder).filter(d -> d >= 1).count();
        long unfarmedOver = Arrays.stream(unfarmedOverHolder).filter(d -> d >= 1).count();
        System.out.printf(Locale.ROOT, "farmer against holder, %d worlds, monthly points:%n", worlds);
        System.out.printf(Locale.ROOT, "  farmer over holder              %s, a point or more in %d worlds%n", dist(overHolder), over);
        System.out.printf(Locale.ROOT, "  without the farm, over holder   %s, a point or more in %d worlds%n", dist(unfarmedOverHolder), unfarmedOver);
        System.out.printf(Locale.ROOT, "  the farm's own part             %s, largest %.3f%n", dist(farmPart), Arrays.stream(farmPart).max().orElse(0));
    }

    /**
     * A staffed quarry and trading post with an accountant, run three ways in the same world: always disclosing (which is silence),
     * covering up only when the accountant's mood reads content, and always covering up. A caring owner grants every raise and a stingy
     * one never answers, so the moods scandals arrive with differ. Prints the moods scandals came with and what each answer gained on
     * disclosing in the same world, in emeralds and as a share of capital. {@code EMERALDSTREET_WORLDS}, {@code EMERALDSTREET_FRESH_SEEDS}
     * and {@code EMERALDSTREET_REVIEW_SEED} work as in {@code OwnerAgainstHolder}.
     */
    @Test
    void coverUpsByMood() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "48"));
        int years = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_YEARS", "5"));
        boolean fresh = System.getenv("EMERALDSTREET_FRESH_SEEDS") != null;
        Long review = System.getenv("EMERALDSTREET_REVIEW_SEED") == null ? null : Long.parseLong(System.getenv("EMERALDSTREET_REVIEW_SEED"));
        for (String typeId : List.of("quarry", "trading_post")) {
            BusinessType type = BusinessType.byId(typeId);
            for (boolean caring : new boolean[]{true, false}) {
                Map<Answer, CoverUpRun[]> runs = new java.util.EnumMap<>(Answer.class);
                for (Answer answer : Answer.values()) {
                    CoverUpRun[] found = new CoverUpRun[worlds];
                    java.util.stream.IntStream.range(0, worlds).parallel().forEach(w -> found[w] = coverUpRun(
                            review != null ? w * 104_729L + review : fresh ? w * 7919L + 100_003 : w * 6151L + 3, type, caring, answer, years));
                    runs.put(answer, found);
                }
                int[] moods = new int[Staff.MOOD_TIERS + 1];
                for (CoverUpRun run : runs.get(Answer.DISCLOSE)) {
                    for (int m = 0; m < moods.length; m++) {
                        moods[m] += run.moods[m];
                    }
                }
                System.out.printf(Locale.ROOT, "%s, %s owner, %d worlds, %d years. Scandals by the accountant's mood (content, restless, "
                        + "disgruntled, CV, no review): %s%n", typeId, caring ? "caring" : "stingy", worlds, years, Arrays.toString(moods));
                for (Answer answer : List.of(Answer.CONTENT_ONLY, Answer.ALWAYS)) {
                    double[] gain = new double[worlds];
                    int won = 0;
                    int lost = 0;
                    int covered = 0;
                    int exposed = 0;
                    int[] days = new int[Staff.MOOD_TIERS + 1];
                    for (int w = 0; w < worlds; w++) {
                        CoverUpRun mine = runs.get(answer)[w];
                        gain[w] = mine.wealth - runs.get(Answer.DISCLOSE)[w].wealth;
                        won += gain[w] > 0.5 ? 1 : 0;
                        lost += gain[w] < -0.5 ? 1 : 0;
                        covered += mine.coveredUp;
                        for (int m = 0; m < days.length; m++) {
                            days[m] += mine.hiddenDays[m];
                        }
                        exposed += mine.exposed;
                    }
                    double capital = type.capitalCents() / (double) Money.CENTS_PER_EMERALD;
                    double[] share = Arrays.stream(gain).map(g -> 100 * g / capital).toArray();
                    double perCoverUp = covered == 0 ? 0 : Arrays.stream(share).sum() / covered;
                    System.out.printf(Locale.ROOT, "  %-12s covered up %3d, came out %3d, gain on disclosing per cover-up %+.2f%% of capital. "
                            + "Each world's gain, emeralds: %s, as %% of capital: %s. Ahead in %d worlds, behind in %d. "
                            + "Days hidden by the knower's mood (content to CV, gone): %s%n",
                            answer, covered, exposed, perCoverUp, dist(gain), dist(share), won, lost, Arrays.toString(days));
                }
            }
        }
    }

    private static CoverUpRun coverUpRun(long seed, BusinessType type, boolean caring, Answer answer, int years) {
        UUID owner = new UUID(8, 1);
        Exchange exchange = TestCompanies.exchange(seed);
        TestCompanies.asShipped(exchange);
        exchange.deposit(owner, Math.round(type.capitalCents() * 1.5 / Money.CENTS_PER_EMERALD));
        exchange.account(owner).setName("C");
        exchange.step(true);
        int[] moods = new int[Staff.MOOD_TIERS + 1];
        int[] hiddenDays = new int[Staff.MOOD_TIERS + 1];
        int coveredUp = 0;
        int exposed = 0;
        long lastScandal = -1;
        for (int day = 0; day < years * 360; day++) {
            if (day % 7 == 0) {
                if (exchange.company(owner).isEmpty()) {
                    foundCompany(exchange, owner, type.id(), "Books " + day);
                }
                exchange.company(owner).ifPresent(company -> {
                    for (Person person : TestCompanies.applicants(exchange)) {
                        Staff.Role role = company.hasRoomFor(Staff.Role.ACCOUNTANT, type) ? Staff.Role.ACCOUNTANT
                                : company.hasRoomFor(Staff.Role.WORKER, type) ? Staff.Role.WORKER : null;
                        if (role == null) {
                            break;
                        }
                        exchange.hire(owner, person.id(), role);
                    }
                });
                exchange.takeCompanyProfit(owner);
            }
            if (caring) {
                TestCompanies.grantRaises(exchange, owner);
            }
            PlayerCompany company = exchange.company(owner).orElse(null);
            Scandal scandal = company == null ? null : company.scandal().orElse(null);
            if (scandal != null && scandal.answer() == Scandal.NO_ANSWER) {
                Staff knower = scandal.accountant().map(company::employee).orElse(null);
                int mood = knower == null || knower.mood() == Staff.NO_MOOD ? Staff.MOOD_TIERS : knower.mood();
                if (scandal.foundDay() != lastScandal) {
                    moods[mood]++;
                    lastScandal = scandal.foundDay();
                }
                if (answer == Answer.ALWAYS || answer == Answer.CONTENT_ONLY && mood == 0) {
                    exchange.answerScandal(owner, Scandal.COVER_UP);
                    coveredUp++;
                }
            }
            for (Scandal.CoverUp hidden : exchange.coverUps(owner)) {
                boolean gone = exchange.company(owner).map(c -> c.seed() != hidden.companySeed()
                        || hidden.accountant().map(c::employee).isEmpty()).orElse(true);
                hiddenDays[gone ? Staff.MOOD_TIERS : Math.max(0, exchange.knowerMood(owner, hidden))]++;
            }
            for (int hour = 0; hour < DAY; hour++) {
                exchange.markSeen(owner);
                exchange.step(open(exchange.market().currentStep()));
            }
            // Read every day, since notices are capped. A headline can't be counted: one made at midnight is the next day's too.
            exposed += (int) exchange.account(owner).takeNotices().stream().filter(n -> n.key().equals("scandal_exposed")).count();
        }
        long cents = exchange.margin(owner).value() + exchange.company(owner).map(PlayerCompany::bookCents).orElse(0L);
        return new CoverUpRun(cents / (double) Money.CENTS_PER_EMERALD, moods, coveredUp, exposed, hiddenDays);
    }

    private static double[] sorted(double[] values) {
        double[] s = values.clone();
        Arrays.sort(s);
        return s;
    }

    // ---------------------------------------------------------------------------------------------------------------------------
    // 13. Ministry Pension Fund: solo Fund-backed founder vs. solo private owner, plus small-SMP co-investment & Treasury return.

    @Test
    void pensionFundSoloAndSmp() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "48"));
        int days = 3 * 360;
        boolean fresh = System.getenv("EMERALDSTREET_FRESH_SEEDS") != null;
        Long review = System.getenv("EMERALDSTREET_REVIEW_SEED") == null ? null : Long.parseLong(System.getenv("EMERALDSTREET_REVIEW_SEED"));
        String[] typeIds = {"farmers_coop", "quarry"};
        String[] modes = {"solo_private", "solo_fund_compound", "solo_fund_payout50", "smp_human_plus_fund"};
        for (String typeId : typeIds) {
            BusinessType type = BusinessType.byId(typeId);
            for (String mode : modes) {
                double[] founderMonthly = new double[worlds];
                double[] buyerMonthly = new double[worlds];
                double[] finalScale = new double[worlds];
                double[] fundReturn = new double[worlds];
                java.util.stream.IntStream.range(0, worlds).parallel().forEach(w -> {
                    long seed = review != null ? w * 104_729L + review : fresh ? w * 7919L + 100_003 : w * 6151L + 3;
                    UUID owner = new UUID(13, 1);
                    UUID buyer = new UUID(13, 2);
                    Exchange exchange = TestCompanies.exchange(seed);
                    TestCompanies.asShipped(exchange);
                    long startEmeralds = typeId.equals("quarry") ? 5_000 : 3_000;
                    exchange.deposit(owner, startEmeralds);
                    exchange.account(owner).setName("Founder");
                    boolean isSmp = mode.equals("smp_human_plus_fund");
                    if (isSmp) {
                        exchange.deposit(buyer, startEmeralds);
                        exchange.account(buyer).setName("Friend");
                    }
                    exchange.step(true);
                    long ownerStart = exchange.margin(owner).value();
                    long buyerStart = isSmp ? exchange.margin(buyer).value() : 1;
                    foundCompany(exchange, owner, type.id(), "Meadow");
                    boolean listed = false;
                    boolean friendBought = false;
                    for (int day = 0; day < days; day++) {
                        exchange.markSeen(owner);
                        if (isSmp) {
                            exchange.markSeen(buyer);
                        }
                        if (day % 7 == 0) {
                            exchange.company(owner).ifPresent(company -> {
                                for (Person person : TestCompanies.applicants(exchange)) {
                                    Staff.Role role = company.hasRoomFor(Staff.Role.WORKER, type) ? Staff.Role.WORKER
                                            : company.hasRoomFor(Staff.Role.LEAD, type) ? Staff.Role.LEAD : null;
                                    if (role == null) {
                                        break;
                                    }
                                    exchange.hire(owner, person.id(), role);
                                }
                                long room = Exchange.growthRoomCents(company);
                                if (room > 0 && Growth.feeRate(type, company.capitalCents(), Growth.feeSlope(company)) < 0.5) {
                                    exchange.expandCompany(owner, room);
                                }
                            });
                        }
                        if (!listed && !mode.equals("solo_private") && day >= Listing.MIN_DAYS + 7) {
                            int payout = mode.equals("solo_fund_compound") ? 0 : 50;
                            if (exchange.goPublic(owner, "MDOW", 0, 10, payout) == Exchange.Result.OK) {
                                listed = true;
                            }
                        }
                        if (listed && isSmp) {
                            PlayerCompany co = exchange.company(owner).orElse(null);
                            if (co != null && co.listing().isPresent()) {
                                if (!friendBought) {
                                    long qty = Math.max(1, co.listing().get().founderShares() / 9);
                                    if (exchange.buy(buyer, "MDOW", qty) == Exchange.Result.OK) {
                                        friendBought = true;
                                    }
                                } else if (day == 360 && exchange.account(buyer).shares("MDOW") > 2) {
                                    // Exercise 0.90x backstop exit once mid-run, then re-enter 30 days later.
                                    exchange.sell(buyer, "MDOW", exchange.account(buyer).shares("MDOW") / 2);
                                } else if (day == 390 && exchange.orderBook().bestAsk("MDOW") > 0) {
                                    exchange.buy(buyer, "MDOW", 1);
                                }
                            }
                        }
                        TestCompanies.grantRaises(exchange, owner);
                        for (int hour = 0; hour < DAY; hour++) {
                            exchange.step(open(exchange.market().currentStep()));
                        }
                        if (exchange.ledgerMismatch() != 0 || exchange.wagesMismatch() != 0) {
                            throw new AssertionError("ledger mismatch in " + typeId + "/" + mode + " world " + w + " day " + day);
                        }
                    }
                    long ownerEnd = exchange.margin(owner).value() + exchange.companyStake(owner);
                    founderMonthly[w] = Math.pow(Math.max(ownerEnd / (double) ownerStart, 1e-9), 30.0 / days);
                    if (isSmp) {
                        long buyerEnd = exchange.margin(buyer).value();
                        buyerMonthly[w] = Math.pow(Math.max(buyerEnd / (double) buyerStart, 1e-9), 30.0 / days);
                    }
                    finalScale[w] = exchange.company(owner).map(PlayerCompany::scale).orElse(0.0);
                    long invested = exchange.ledger().total(Ledger.Line.PENSION_INVESTED);
                    long returned = exchange.ledger().total(Ledger.Line.PENSION_RETURNED) + exchange.pensionFund().deployedCents(exchange);
                    fundReturn[w] = invested > 0 ? (returned - invested) / (double) invested : 0.0;
                });
                double[] fm = sorted(founderMonthly);
                double[] sc = sorted(finalScale);
                double[] fr = sorted(fundReturn);
                System.out.printf(Locale.ROOT, "pension %-12s %-20s (%d worlds, 3y): founder p10/med/p90 %.4f/%.4f/%.4f, med scale %.2fx, med Fund ROI %+.1f%%%n",
                        typeId, mode, worlds, pct(fm, 0.1), fm[worlds / 2], pct(fm, 0.9), sc[worlds / 2], 100 * fr[worlds / 2]);
            }
        }
    }
}
