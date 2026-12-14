package com.github.poitchin.emeraldstreet.market;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Whether running a company is worth it against leaving the same emeralds in shares, on a server as it ships: taxed, with the
 * Ministry and traders on. Each play starts with the same emeralds in the same world, and anything not in the company is held like
 * a holder's. It's long, so it only runs when asked, like {@code LongRunReview}:
 * {@code EMERALDSTREET_LONGRUN=1 ./gradlew :common:test --tests '*OwnerAgainstHolder*' -i}. It mostly measures. What it asserts is in
 * {@code check}: an absent owner stays below a holder, a type's decision pays in the same world, and an expedition owner who never
 * gives an order earns less than a holder, which {@code VoyageTest} can't measure on its own.
 *
 * <p>Every type has a full team of workers hired in name order and no office staff, as in each type's own decision test, so it
 * measures the owner's decisions and not their eye for a CV. The engaged owner plays each type as that test's careful owner does.
 */
class OwnerAgainstHolder {
    private static final UUID PLAYER = new UUID(7, 1);
    private static final UUID BUYER = new UUID(7, 2);
    private static final int DAY = Market.STEPS_PER_DAY;

    enum Play {
        /** Holds a bit of everything and never founds anything. */
        HOLDER,
        /** Founds and staffs a company on the first day and is online every day after, but never opens the Terminal's company apps again. */
        ABSENT,
        /** Founds and staffs a company on the first day and is never online again, so the company only runs that day. */
        NEVER_ONLINE,
        /** Grants every raise, fills vacancies and moves profit into shares every week, but never makes the type's decision, so it keeps the default. */
        KEEPER,
        /** Makes the type's decisions well, grants every raise, fills vacancies, and moves profit into shares every week. */
        ENGAGED,
        /**
         * The same, but locks each week's profit into capital while the growth fee on the next emerald is under {@link #GROW_UNTIL}, and
         * fills the crew lead places growth opens. It stays private.
         */
        GROWING,
        /** The same, and sells shares to pay for all of that growth at once. */
        FUNDED,
        /**
         * The same as {@link #GROWING}, but goes public after {@link Listing#MIN_DAYS} with a 20% carry and 50% dividend policy, sells
         * primary shares to a real outside buyer at book value, and grows using the public scale and fee curve.
         */
        LISTED
    }

    /**
     * The growth fee rate at which the growing plays stop: about where an emerald locked stops beating one in shares over a few years.
     * {@code EMERALDSTREET_GROW_UNTIL} changes it.
     */
    /**
     * The most an engaged startup owner's startups may make a month they're open, as a share of what founding one costs: twice a
     * holder's pace and then some. Each attempt loses all or pays several times over, but the owner sells shares to found again after
     * a bust, so startups run all five years in every world and on 48 worlds this moves by about a point between seed sets; it catches
     * a printer, not a point of tuning, which {@code StartupMeasure} does on hundreds.
     */
    static final double VENTURE_MOST_A_MONTH = 0.2;

    static final double GROW_UNTIL = Double.parseDouble(System.getenv().getOrDefault("EMERALDSTREET_GROW_UNTIL", "0.5"));

    /** What a run found. */
    /** @param exits how many of the owner's startups a buyer bought */
    /** @param made what the owner's startups made, sales and buyers less wages, losses and founding fees; {@code companyDays} how long one was open */
    private record Outcome(double afterAYear, double atTheEnd, boolean listed, double scale, double growthFees, int exits, double made, int companyDays) {
    }

    @BeforeEach
    void onlyWhenAsked() {
        Assumptions.assumeTrue(System.getenv("EMERALDSTREET_LONGRUN") != null);
    }

    @Test
    void anOwnerAgainstAHolderInTheSameWorlds() {
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "24"));
        int years = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_YEARS", "5"));
        // EMERALDSTREET_TYPES narrows it to some types by ID, and EMERALDSTREET_TIGHT_ONLY leaves out the 20,000 emerald start.
        List<String> only = System.getenv("EMERALDSTREET_TYPES") == null ? null : List.of(System.getenv("EMERALDSTREET_TYPES").split(","));
        boolean tightOnly = System.getenv("EMERALDSTREET_TIGHT_ONLY") != null;
        // EMERALDSTREET_FRESH_SEEDS runs worlds from a second formula, which no tuning has seen, to check a conclusion holds there too.
        boolean fresh = System.getenv("EMERALDSTREET_FRESH_SEEDS") != null;
        // EMERALDSTREET_REVIEW_SEED takes any number and runs worlds from a third formula starting there. It's for whoever reviews a
        // change, with a number nobody has used: the fresh seeds stop being unseen once a session has tuned until they pass.
        Long review = System.getenv("EMERALDSTREET_REVIEW_SEED") == null ? null : Long.parseLong(System.getenv("EMERALDSTREET_REVIEW_SEED"));
        // EMERALDSTREET_PLAYS narrows it to some plays, always with the holder, keeper and engaged owner to compare with, and checks
        // nothing. EMERALDSTREET_CSV names a file to append each world's figures to.
        List<Play> plays = System.getenv("EMERALDSTREET_PLAYS") == null ? List.of(Play.values()) : Arrays.stream(Play.values())
                .filter(play -> play == Play.HOLDER || play == Play.KEEPER || play == Play.ENGAGED
                        || List.of(System.getenv("EMERALDSTREET_PLAYS").split(",")).contains(play.name())).toList();
        String csv = System.getenv("EMERALDSTREET_CSV");
        for (BusinessType type : BusinessType.ALL) {
            if (only != null && !only.contains(type.id())) {
                continue;
            }
            // Enough for the capital and the fee, with a little over, and then enough that the company is a small part of it.
            long tight = Math.round(type.capitalCents() * 1.1 / Money.CENTS_PER_EMERALD);
            for (long start : tightOnly ? new long[]{tight} : new long[]{tight, 20_000}) {
                Map<Play, Outcome[]> runs = new EnumMap<>(Play.class);
                for (Play play : plays) {
                    Outcome[] outcomes = new Outcome[worlds];
                    // Each run has its own exchange, so the worlds run side by side.
                    IntStream.range(0, worlds).parallel().forEach(w -> outcomes[w] = run(review != null ? w * 104_729L + review : fresh ? w * 7919L + 100_003 : w * 6151L + 3, start, years, play, type));
                    runs.put(play, outcomes);
                }
                System.out.printf(Locale.ROOT, "%s, starting with %d emeralds, %d worlds, monthly growth as p10 / median / p90 / best:%n", type.id(), start, worlds);
                for (Play play : plays) {
                    int beatYear = 0;
                    int beatEngaged = 0;
                    int beatWhole = 0;
                    int listed = 0;
                    int beatKeeper = 0;
                    int behindKeeper = 0;
                    double scale = 0;
                    double fees = 0;
                    for (int w = 0; w < worlds; w++) {
                        Outcome mine = runs.get(play)[w];
                        Outcome holders = runs.get(Play.HOLDER)[w];
                        beatKeeper += mine.atTheEnd > runs.get(Play.KEEPER)[w].atTheEnd + 0.5 ? 1 : 0;
                        behindKeeper += mine.atTheEnd < runs.get(Play.KEEPER)[w].atTheEnd - 0.5 ? 1 : 0;
                        beatYear += mine.afterAYear > holders.afterAYear ? 1 : 0;
                        beatWhole += mine.atTheEnd > holders.atTheEnd ? 1 : 0;
                        beatEngaged += mine.atTheEnd > runs.get(Play.ENGAGED)[w].atTheEnd + 0.5 ? 1 : 0;
                        listed += mine.listed ? 1 : 0;
                        scale += mine.scale / worlds;
                        fees += mine.growthFees / worlds;
                    }
                    double[] year = Arrays.stream(runs.get(play)).mapToDouble(Outcome::afterAYear).toArray();
                    double[] whole = Arrays.stream(runs.get(play)).mapToDouble(Outcome::atTheEnd).toArray();
                    System.out.printf(Locale.ROOT, "  %-8s year 1: %s   %d years: %s   beats the holder in %2d and %2d worlds, ahead of the keeper in %2d and behind in %2d, ahead of the engaged owner in %2d, listed in %2d, scale x%.2f, growth fees %.0f%n",
                            play, rates(year, start, 12), years, rates(whole, start, years * 12), beatYear, beatWhole, beatKeeper, behindKeeper, beatEngaged, listed, scale, fees);
                    if (type.decision() == Venture.KIND) {
                        System.out.printf(Locale.ROOT, "  %-8s a sale in %2d worlds, %d sales; the startups made %.0f in all, %.1f%% a month of what founding one costs%n", play,
                                (int) Arrays.stream(runs.get(play)).filter(o -> o.exits > 0).count(),
                                Arrays.stream(runs.get(play)).mapToInt(Outcome::exits).sum(), made(runs.get(play)), 100 * monthlyReturn(runs.get(play), type));
                    }
                }
                if (csv != null) {
                    StringBuilder lines = new StringBuilder();
                    for (Play play : plays) {
                        for (int w = 0; w < worlds; w++) {
                            Outcome mine = runs.get(play)[w];
                            lines.append(String.format(Locale.ROOT, "%s,%d,%s,%d,%.2f,%.2f,%.3f,%.2f%n", type.id(), start, play, w, mine.afterAYear,
                                    mine.atTheEnd, mine.scale, mine.growthFees));
                        }
                    }
                    try {
                        java.nio.file.Files.writeString(java.nio.file.Path.of(csv), lines, java.nio.file.StandardOpenOption.CREATE,
                                java.nio.file.StandardOpenOption.APPEND);
                    } catch (java.io.IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }
                if (plays.size() == Play.values().length) {
                    if (start == tight) {
                        check(type, runs, worlds);
                    } else if (type.decision() == Venture.KIND) {
                        checkStartupRun(type, runs, worlds);
                    }
                }
            }
        }
    }

    /**
     * What must hold for a type at a tight start. Each limit leaves room for the worlds to change: a count over 24 worlds moves by
     * five or so between one set of seeds and another, so a limit that only just passes on one set fails on the next.
     *
     * <p>A keeper against a holder is printed and not checked for the co-op, quarry and trading post. A steady company beats
     * holding in every world whose market does worse than it, which is close to half of them whatever the company earns: over 96
     * worlds their keepers beat the holder in 43, 46 and 52. What is checked instead is that the decision pays in the same world.
     */
    private static void check(BusinessType type, Map<Play, Outcome[]> runs, int worlds) {
        // An owner who founds a company and does nothing mustn't do as well as a holder, in the middle world or in more than a few.
        // Over 96 worlds it was at most 8 of 48 for any type.
        int absent = wins(runs, Play.ABSENT, Play.HOLDER);
        assertTrue(absent <= worlds / 3, String.format(Locale.ROOT, "%s: the absent owner beat the holder over the run in %d of %d worlds",
                type.id(), absent, worlds));
        assertBelow(type, runs, Play.ABSENT, false);
        if (type.decision() == Venture.KIND) {
            // A startup burns its capital until a buyer comes or it goes bust, so most attempts lose everything and some pay several
            // times over. Wealth at the end is mostly what the market did with a sale's money afterwards (a holder in a few worlds
            // ends a thousand times richer than in others), so neither its median nor its mean says what the startup did. On the tight
            // start most worlds stop after one early bust (~65 startups in 48 worlds), so we check the exit band, engaged > keeper, and
            // that an owner who never pivots stays below a holder at the median; checkStartupRun guards the monthly return band on the
            // 20,000 start, where startups run across all five years.
            double engaged = made(runs.get(Play.ENGAGED));
            double keeper = made(runs.get(Play.KEEPER));
            assertTrue(engaged > keeper, String.format(Locale.ROOT, "%s: the engaged owner's startups made %.0f, the keeper's %.0f",
                    type.id(), engaged, keeper));
            long sold = Arrays.stream(runs.get(Play.ENGAGED)).filter(outcome -> outcome.exits > 0).count();
            assertTrue(sold >= worlds / 5 && sold <= worlds * 9 / 10, String.format(Locale.ROOT,
                    "%s: the engaged owner sold a startup in %d of %d worlds", type.id(), sold, worlds));
            // An owner who never pivots keeps an average idea, and mustn't do as well as a holder in the middle world.
            assertBelow(type, runs, Play.KEEPER, false);
            return;
        }
        // Making the type's decision must pay in the same world, not only on average. Over 96 worlds it did in every one.
        int decided = wins(runs, Play.ENGAGED, Play.KEEPER);
        assertTrue(decided >= worlds - worlds / 10, String.format(Locale.ROOT, "%s: the engaged owner beat the keeper over the run in only %d of %d worlds",
                type.id(), decided, worlds));
        if ((type.decision() == Voyage.KIND)) {
            // Silence turns back, so an owner who never orders the crew on mustn't earn what a holder does. Over 96 worlds the keeper
            // beat the holder in 20.
            int keeper = wins(runs, Play.KEEPER, Play.HOLDER);
            assertTrue(keeper <= worlds / 2, String.format(Locale.ROOT, "%s: the keeper beat the holder over the run in %d of %d worlds",
                    type.id(), keeper, worlds));
            assertBelow(type, runs, Play.ABSENT, true);
            assertBelow(type, runs, Play.KEEPER, true);
            assertBelow(type, runs, Play.KEEPER, false);
        }
    }

    /** Multi-attempt startup guards on the 20,000 start, where startups run across all five years instead of stopping after one early bust. */
    private static void checkStartupRun(BusinessType type, Map<Play, Outcome[]> runs, int worlds) {
        int absent = wins(runs, Play.ABSENT, Play.HOLDER);
        assertTrue(absent <= worlds / 3, String.format(Locale.ROOT, "%s (20k): the absent owner beat the holder over the run in %d of %d worlds",
                type.id(), absent, worlds));
        double engaged = made(runs.get(Play.ENGAGED));
        double keeper = made(runs.get(Play.KEEPER));
        assertTrue(engaged > keeper, String.format(Locale.ROOT, "%s (20k): the engaged owner's startups made %.0f, the keeper's %.0f",
                type.id(), engaged, keeper));
        double monthly = monthlyReturn(runs.get(Play.ENGAGED), type);
        assertTrue(monthly > 0 && monthly < VENTURE_MOST_A_MONTH, String.format(Locale.ROOT, "%s (20k): the engaged owner's startups made %.1f%% a month",
                type.id(), 100 * monthly));
    }

    /** In how many worlds the first play ended the run with more than the second. */
    private static int wins(Map<Play, Outcome[]> runs, Play first, Play second) {
        int wins = 0;
        for (int w = 0; w < runs.get(first).length; w++) {
            // Half an emerald either way is level: a startup that never pivots ends exactly where its keeper does.
            wins += runs.get(first)[w].atTheEnd > runs.get(second)[w].atTheEnd + 0.5 ? 1 : 0;
        }
        return wins;
    }

    private static void assertBelow(BusinessType type, Map<Play, Outcome[]> runs, Play idle, boolean firstYear) {
        double theirs = median(runs.get(idle), firstYear);
        double holders = median(runs.get(Play.HOLDER), firstYear);
        assertTrue(theirs < holders, String.format(Locale.ROOT, "%s: %s ended %s at a median of %.0f against a holder's %.0f",
                type.id(), idle, firstYear ? "the first year" : "the run", theirs, holders));
    }

    private static double median(Outcome[] outcomes, boolean firstYear) {
        double[] wealth = Arrays.stream(outcomes).mapToDouble(firstYear ? Outcome::afterAYear : Outcome::atTheEnd).sorted().toArray();
        return wealth[wealth.length / 2];
    }

    private static String rates(double[] wealth, long start, int months) {
        double[] rates = Arrays.stream(wealth).map(w -> 100 * (Math.pow(Math.max(w, 1e-9) / start, 1.0 / months) - 1)).sorted().toArray();
        return String.format(Locale.ROOT, "%6.1f%% %6.1f%% %6.1f%% %6.1f%%", rates[(int) (0.1 * (rates.length - 1))], rates[rates.length / 2],
                rates[(int) Math.ceil(0.9 * (rates.length - 1))], rates[rates.length - 1]);
    }

    private static Outcome run(long seed, long start, int years, Play play, BusinessType type) {
        Exchange exchange = TestCompanies.exchange(seed);
        TestCompanies.asShipped(exchange);
        exchange.deposit(PLAYER, start);
        exchange.account(PLAYER).setName("P");
        if (play == Play.LISTED) {
            long buyerStart = Math.max(start, type.capitalCents() * 3 / Money.CENTS_PER_EMERALD);
            exchange.deposit(BUYER, buyerStart);
            exchange.account(BUYER).setName("B");
        }
        exchange.step(true);
        EconomySimulation.Player holder = new EconomySimulation.Player(PLAYER, EconomySimulation.Habit.HOLDER);
        Random unused = new Random(seed);
        exchange.markSeen(PLAYER);
        if (play != Play.HOLDER) {
            found(exchange, type);
        }
        boolean engaged = play != Play.HOLDER && play != Play.ABSENT && play != Play.NEVER_ONLINE;
        boolean online = play != Play.NEVER_ONLINE;
        String regime = "regime_neutral";
        double afterAYear = 0;
        int exits = 0;
        long sold = 0;
        int companyDays = 0;
        for (int day = 0; day < years * 360; day++) {
            companyDays += exchange.company(PLAYER).isPresent() ? 1 : 0;
            if (exchange.ledger().total(Ledger.Line.ACQUISITIONS) > sold) {
                exits++;
                sold = exchange.ledger().total(Ledger.Line.ACQUISITIONS);
            }
            if (engaged) {
                if (day % 7 == 0) {
                    found(exchange, type);
                    if (play == Play.LISTED) {
                        listAndSubscribe(exchange);
                    }
                    if (play == Play.GROWING || play == Play.FUNDED || play == Play.LISTED) {
                        grow(exchange, play == Play.FUNDED);
                    }
                    exchange.takeCompanyProfit(PLAYER);
                }
                if (play != Play.KEEPER) {
                    decide(exchange, PLAYER, regime);
                }
                TestCompanies.grantRaises(exchange, PLAYER);
            }
            long dawn = exchange.market().currentStep();
            for (int hour = 0; hour < DAY; hour++) {
                long now = exchange.market().currentStep();
                boolean open = EconomySimulation.open(now);
                if (online) {
                    exchange.markSeen(PLAYER);
                }
                exchange.step(open);
                if (open) {
                    EconomySimulation.act(exchange, holder, List.of(), unused, now);
                }
            }
            // Only what a player reads in the news (news() is oldest first).
            for (News news : exchange.market().news()) {
                if (news.step() >= dawn && news.id().startsWith("regime_")) {
                    regime = news.id();
                }
            }
            if (day == 359) {
                afterAYear = wealth(exchange);
            }
        }
        assertEquals(0, exchange.ledgerMismatch());
        assertFalse(EconomySimulation.companiesMismatch(exchange));
        return new Outcome(afterAYear, wealth(exchange), exchange.company(PLAYER).flatMap(PlayerCompany::listing).isPresent(),
                exchange.company(PLAYER).map(PlayerCompany::scale).orElse(0.0),
                exchange.ledger().total(Ledger.Line.GROWTH_FEES) / (double) Money.CENTS_PER_EMERALD, exits,
                (exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS) + exchange.ledger().total(Ledger.Line.ACQUISITIONS)
                        - exchange.ledger().total(Ledger.Line.COMPANY_WAGES) - exchange.ledger().total(Ledger.Line.COMPANY_LOSSES)
                        - exchange.ledger().total(Ledger.Line.FOUNDING_FEES)) / (double) Money.CENTS_PER_EMERALD, companyDays);
    }

    private static double made(Outcome[] outcomes) {
        return Arrays.stream(outcomes).mapToDouble(Outcome::made).sum();
    }

    /** What startups made a month they were open, as a share of what founding one costs. */
    private static double monthlyReturn(Outcome[] outcomes, BusinessType type) {
        double months = Arrays.stream(outcomes).mapToInt(Outcome::companyDays).sum() / 30.0;
        return months == 0 ? 0 : made(outcomes) / months / (type.capitalCents() * (1 + BusinessType.FOUNDING_FEE) / Money.CENTS_PER_EMERALD);
    }

    /** The account at what closing everything would leave, plus the owner's stake in the company. */
    private static double wealth(Exchange exchange) {
        long cents = exchange.margin(PLAYER).value() + exchange.companyStake(PLAYER);
        return cents / (double) Money.CENTS_PER_EMERALD;
    }

    /** Lists the company once old enough and has the outside buyer subscribe to available primary shares at book value. */
    private static void listAndSubscribe(Exchange exchange) {
        PlayerCompany company = exchange.company(PLAYER).orElse(null);
        if (company == null) {
            return;
        }
        if (company.listing().isEmpty()) {
            exchange.goPublic(PLAYER, "FIRM", 0, 20, 50);
        }
        company.listing().ifPresent(listing -> {
            long avail = listing.primaryAvailable(exchange.orderBook().lockedFounderAskShares(listing.ticker()));
            if (avail > 0 && company.bookPerShare() > 0) {
                long affordable = (long) (exchange.account(BUYER).balance() / (company.bookPerShare() * 1.02));
                long qty = Math.min(avail, Math.min(affordable, Exchange.MAX_ORDER_SHARES));
                if (qty > 0) {
                    exchange.buy(BUYER, listing.ticker(), qty);
                }
            }
        });
    }

    /**
     * Founds a company if there's none and the money is there, and fills any vacancy among the workers. With too little cash it sells
     * the same part of every holding to make up the founding money, if what it holds is enough: the holder's habit puts most cash into
     * shares every week, so an owner whose company closed would otherwise found again only when dividends happen to pile up, and how
     * long companies ran would follow the worlds' price tails instead of the owner.
     */
    private static void found(Exchange exchange, BusinessType type) {
        if (exchange.company(PLAYER).isEmpty()) {
            long needed = type.capitalCents() + type.feeCents();
            // Only when selling would cover it: selling everything and still falling short would churn shares every week.
            if (exchange.freeToWithdraw(PLAYER) < needed && exchange.margin(PLAYER).value() >= needed * 13 / 10) {
                raise(exchange, needed);
            }
            foundCompany(exchange, PLAYER, type.id(), "Firm " + exchange.market().currentStep());
        }
        exchange.company(PLAYER).ifPresent(company -> {
            for (Person trader : TestCompanies.applicants(exchange)) {
                Staff.Role role = company.hasRoomFor(Staff.Role.WORKER, type) ? Staff.Role.WORKER
                        : company.hasRoomFor(Staff.Role.LEAD, type) ? Staff.Role.LEAD : null;
                if (role == null) {
                    break;
                }
                exchange.hire(PLAYER, trader.id(), role);
            }
        });
    }

    /**
     * Locks spare money into capital up to the size at which the fee on the next emerald reaches {@link #GROW_UNTIL}.
     *
     * @param funded whether the owner sells shares and moves the money into the vault for whatever the vault can't pay for
     */
    private static void grow(Exchange exchange, boolean funded) {
        PlayerCompany company = exchange.company(PLAYER).orElse(null);
        BusinessType type = company == null ? null : company.type().orElse(null);
        if (type == null || type.decision() == Venture.KIND || company.loanCents() > 0) {
            return;
        }
        double slope = Growth.feeSlope(company);
        long credit = company.listing().map(Listing::primaryCreditCents).orElse(0L);
        long target = Math.min(Growth.maxCapital(company), Math.round(type.capitalCents() * (1 + GROW_UNTIL / slope)));
        long wanted = target - company.capitalCents();
        if (wanted <= 0) {
            return;
        }
        long cost = wanted + Growth.fee(type, company.capitalCents(), wanted, slope, credit);
        if (funded && company.profitAvailableCents() < cost) {
            long emeralds = (cost - company.profitAvailableCents()) / Money.CENTS_PER_EMERALD + 1;
            raise(exchange, emeralds * Money.CENTS_PER_EMERALD);
            exchange.fundCompany(PLAYER, emeralds);
        }
        long amount = Math.min(wanted, Exchange.growthRoomCents(company));
        if (amount > 0) {
            exchange.expandCompany(PLAYER, amount);
        }
    }

    /** Sells the same part of every holding until the balance covers this, with some over for tax held back and slippage. */
    private static void raise(Exchange exchange, long cents) {
        Account account = exchange.account(PLAYER);
        long needed = cents * 13 / 10 - account.balance();
        if (needed <= 0) {
            return;
        }
        double held = 0;
        for (Market.Stock stock : exchange.market().stocks()) {
            if (!stock.company().player()) {
                held += Math.max(0, account.shares(stock.company().ticker())) * stock.priceCents();
            }
        }
        if (held <= 0) {
            return;
        }
        double part = Math.min(1, needed / held);
        for (Market.Stock stock : exchange.market().stocks()) {
            if (stock.company().player()) {
                continue;
            }
            long heldShares = account.shares(stock.company().ticker());
            long remaining = Math.min((long) Math.ceil(heldShares * part), heldShares);
            while (remaining > 0) {
                long chunk = Math.min(remaining, Exchange.MAX_ORDER_SHARES);
                if (exchange.sell(PLAYER, stock.company().ticker(), chunk) != Exchange.Result.OK) {
                    break;
                }
                remaining -= chunk;
            }
        }
    }

    /** Today's decision for whichever type this is, made as the type's own test has a careful owner make it. */
    static void decide(Exchange exchange, UUID player, String regime) {
        PlayerCompany company = exchange.company(player).orElse(null);
        if (company == null) {
            return;
        }
        company.decision(Dig.class).ifPresent(dig -> {
            Plan plan = bestLooking(dig, company.type().orElseThrow());
            exchange.decide(player, new Dig.Plan(plan.depth.id(), plan.inspect));
        });
        company.decision(Harvest.class).ifPresent(harvest -> exchange.decide(player, new Harvest.Plan(bestLooking(harvest).id(), false)));
        // Luxuries once analysts confirm a bull market, and staples otherwise.
        company.decision(Shelves.class).ifPresent(shelves -> exchange.decide(player, new Shelves.Stock((regime.equals("regime_bull") ? Shelves.Goods.LUXURIES : Shelves.Goods.STAPLES).id())));
        // The outer islands, pushing on from the first camp only.
        company.decision(Voyage.class).ifPresent(voyage -> {
            exchange.decide(player, new Voyage.Head("islands"));
            if (voyage.awaitingOrders()) {
                exchange.decide(player, new Voyage.Orders(voyage.leg() == 1));
            }
        });
        company.decision(Venture.class).ifPresent(venture -> exchange.decide(player, new Venture.Pivot(venture.weeks() >= 2 && venture.tractionTier() <= 1)));
    }

    private record Plan(Dig.Depth depth, boolean inspect) {
    }

    /** The plan that looks best from the survey's word, as in {@code DigTest}. */
    private static Plan bestLooking(Dig dig, BusinessType type) {
        double[] middles = {-1.4, -0.6, 0, 0.6, 1.4};
        double danger = Math.exp(Dig.PERSISTENCE * middles[dig.rockTier()] * Dig.SPREAD - Dig.SPREAD * Dig.SPREAD / 2);
        double usual = type.teamSize() * type.earnPerSkill();
        Plan best = null;
        double bestValue = Double.NEGATIVE_INFINITY;
        for (Dig.Depth depth : Dig.Depth.values()) {
            for (boolean inspect : List.of(true, false)) {
                double chance = depth.danger * danger * (inspect ? Dig.INSPECTED_SHARE : 1);
                double value = usual * depth.ore - (inspect ? Dig.inspectionFeeCents(depth, type.capitalCents()) : 0)
                        - chance * depth.caveInCost * type.capitalCents();
                if (value > bestValue) {
                    bestValue = value;
                    best = new Plan(depth, inspect);
                }
            }
        }
        return best;
    }

    /** The crop whose price word promises most, as in {@code HarvestTest}. */
    private static Harvest.Crop bestLooking(Harvest harvest) {
        double[] middles = {-1.4, -0.6, 0, 0.6, 1.4};
        Harvest.Crop best = Harvest.Crop.WHEAT;
        double bestValue = 0;
        for (Harvest.Crop crop : Harvest.Crop.values()) {
            double value = crop.mean * (1 - crop.blight) * Math.exp(Harvest.PERSISTENCE * middles[harvest.priceTier(crop)] * crop.spread);
            if (value > bestValue) {
                best = crop;
                bestValue = value;
            }
        }
        return best;
    }
}
