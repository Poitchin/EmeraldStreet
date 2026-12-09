package com.github.poitchin.emeraldstreet.market;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.stream.IntStream;

/**
 * The startup alone, played as {@code OwnerAgainstHolder} plays it, with several pivot rules side by side in the same worlds. A startup
 * is a gamble, so it needs a few hundred worlds where the other types need 48:
 * {@code EMERALDSTREET_LONGRUN=1 EMERALDSTREET_WORLDS=300 ./gradlew :common:test --tests '*StartupMeasure*' -i --rerun}.
 * {@code EMERALDSTREET_RULES} narrows it to some rules (the holder and never pivoting always run), {@code EMERALDSTREET_FRESH_SEEDS} and
 * {@code EMERALDSTREET_REVIEW_SEED} pick the seeds as {@code OwnerAgainstHolder} does, and {@code EMERALDSTREET_CSV} writes each world to
 * a file. It only measures: what's asserted is in {@code OwnerAgainstHolder.check}.
 *
 * <p>Comparing a rule with never pivoting, ties are counted apart: a rule that only pivots on poor reports keeps the first idea in about
 * half of worlds and ends exactly level there. "Lost in year one" is the company going bankrupt within the first 360 days. A startup
 * that ends is either bought or bust, and the counts say how many of each.
 */
class StartupMeasure {
    private static final UUID PLAYER = new UUID(7, 1);
    private static final int DAY = Market.STEPS_PER_DAY;
    private static final BusinessType STARTUP = BusinessType.byId("disruptive_startup");

    /** Rules for pivoting, by name. The holder's is null, since it founds nothing. {@code w2_t1} is how {@code OwnerAgainstHolder}'s engaged owner pivots. */
    private static final Map<String, BiPredicate<Venture, PlayerCompany>> RULES = new LinkedHashMap<>();

    static {
        RULES.put("holder", null);
        RULES.put("never", (v, c) -> false);
        RULES.put("w2_t1", (v, c) -> v.weeks() >= 2 && v.tractionTier() <= 1);
        RULES.put("w2_t0", (v, c) -> v.weeks() >= 2 && v.tractionTier() == 0);
        RULES.put("w4_t1", (v, c) -> v.weeks() >= 4 && v.tractionTier() <= 1);
        RULES.put("w4_t0", (v, c) -> v.weeks() >= 4 && v.tractionTier() == 0);
        RULES.put("w8_t1", (v, c) -> v.weeks() >= 8 && v.tractionTier() <= 1);
        RULES.put("w8_t0", (v, c) -> v.weeks() >= 8 && v.tractionTier() == 0);
        RULES.put("w26_t1", (v, c) -> v.weeks() >= 26 && v.tractionTier() <= 1);
        RULES.put("w12_t0", (v, c) -> v.weeks() >= 12 && v.tractionTier() == 0);
        // Sees the hidden idea, and pivots only from clearly poor ones.
        RULES.put("oracle", (v, c) -> v.weeks() >= 1 && v.winFactor() < 0.6);
        RULES.put("oracle4", (v, c) -> v.weeks() >= 1 && v.winFactor() < 0.4);
    }

    /** @param failures how many startups ended, bought or bust; {@code exits} how many of them were bought */
    record Outcome(double year, double end, boolean alive, int failures, double worth, int firstFail, int exits, double made, int companyDays) {
    }

    @Test
    void measure() {
        Assumptions.assumeTrue(System.getenv("EMERALDSTREET_LONGRUN") != null);
        int worlds = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_WORLDS", "24"));
        int years = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_YEARS", "5"));
        boolean fresh = System.getenv("EMERALDSTREET_FRESH_SEEDS") != null;
        Long review = System.getenv("EMERALDSTREET_REVIEW_SEED") == null ? null : Long.parseLong(System.getenv("EMERALDSTREET_REVIEW_SEED"));
        List<String> only = System.getenv("EMERALDSTREET_RULES") == null ? null : List.of(System.getenv("EMERALDSTREET_RULES").split(","));
        long start = Math.round(STARTUP.capitalCents() * 1.1 / Money.CENTS_PER_EMERALD);
        Map<String, Outcome[]> runs = new LinkedHashMap<>();
        for (var rule : RULES.entrySet()) {
            if (only != null && !only.contains(rule.getKey()) && !rule.getKey().equals("holder") && !rule.getKey().equals("never")) {
                continue;
            }
            Outcome[] outcomes = new Outcome[worlds];
            IntStream.range(0, worlds).parallel().forEach(w -> outcomes[w] = run(review != null ? w * 104_729L + review : fresh ? w * 7919L + 100_003 : w * 6151L + 3, start, years, rule.getValue()));
            runs.put(rule.getKey(), outcomes);
        }
        if (System.getenv("EMERALDSTREET_CSV") != null) {
            StringBuilder csv = new StringBuilder("rule,world,year,end,alive,failures,worth,first_fail\n");
            runs.forEach((name, outcomes) -> {
                for (int w = 0; w < worlds; w++) {
                    Outcome o = outcomes[w];
                    csv.append(String.format(Locale.ROOT, "%s,%d,%.1f,%.1f,%b,%d,%.3f,%d%n", name, w, o.year, o.end, o.alive, o.failures, o.worth, o.firstFail));
                }
            });
            try {
                Files.writeString(Path.of(System.getenv("EMERALDSTREET_CSV")), csv);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        System.out.printf(Locale.ROOT, "Startup, %d worlds, %d years, start %d, monthly growth p10 / median / p90:%n", worlds, years, start);
        for (var entry : runs.entrySet()) {
            Outcome[] mine = entry.getValue();
            int beatHolder = 0;
            int beatNever = 0;
            int lostNever = 0;
            double logMean = 0;
            int alive = 0;
            int failures = 0;
            int failedAtAll = 0;
            double worth = 0;
            int yearOne = 0;
            double[] ratio = new double[worlds];
            int exits = 0;
            int exited = 0;
            double made = 0;
            double companyDays = 0;
            int founded = 0;
            double meanRatio = 0;
            for (int w = 0; w < worlds; w++) {
                exits += mine[w].exits;
                made += mine[w].made;
                companyDays += mine[w].companyDays;
                founded += mine[w].failures + (mine[w].alive ? 1 : 0);
                exited += mine[w].exits > 0 ? 1 : 0;
                meanRatio += mine[w].end / runs.get("holder")[w].end / worlds;
                yearOne += mine[w].firstFail >= 0 && mine[w].firstFail < 360 ? 1 : 0;
                ratio[w] = mine[w].end / runs.get("holder")[w].end;
                beatHolder += mine[w].end > runs.get("holder")[w].end ? 1 : 0;
                beatNever += mine[w].end > runs.get("never")[w].end + 0.5 ? 1 : 0;
                lostNever += mine[w].end < runs.get("never")[w].end - 0.5 ? 1 : 0;
                logMean += Math.log(Math.max(mine[w].end, 1) / start) / worlds;
                alive += mine[w].alive ? 1 : 0;
                failures += mine[w].failures;
                failedAtAll += mine[w].failures > 0 ? 1 : 0;
                worth += mine[w].worth / worlds;
            }
            System.out.printf(Locale.ROOT, "  %-7s year 1: %s   %dy: %s   >holder %3d  >never %3d <never %3d  mean %5.2f%%  alive at end %3d  ever failed %3d (failures %3d)  idea worth %.2f%n",
                    entry.getKey(), rates(Arrays.stream(mine).mapToDouble(Outcome::year).toArray(), start, 12), years,
                    rates(Arrays.stream(mine).mapToDouble(Outcome::end).toArray(), start, years * 12),
                    beatHolder, beatNever, lostNever, 100 * (Math.exp(logMean / (years * 12)) - 1), alive, failedAtAll, failures, worth);
            Arrays.sort(ratio);
            System.out.printf(Locale.ROOT, "  %-7s against the holder in the same world p10 %.2f median %.2f p90 %.2f mean %.2f, lost in year one %d%n", entry.getKey(),
                    ratio[(int) (0.1 * (worlds - 1))], ratio[worlds / 2], ratio[(int) Math.ceil(0.9 * (worlds - 1))], meanRatio, yearOne);
            System.out.printf(Locale.ROOT, "  %-7s startups ended %d, of which bought %d (%.0f%%), in %d worlds with a sale%n", entry.getKey(),
                    failures, exits, failures == 0 ? 0 : 100.0 * exits / failures, exited);
            // What the startups themselves made for their owner: sales and buyers less wages, losses and founding fees, before tax and
            // the Ministry's measures, and apart from what the market did with the money afterwards.
            System.out.printf(Locale.ROOT, "  %-7s startups made %.0f each on average, %.1f%% a month of what founding one costs, over %.1f months each%n",
                    entry.getKey(), founded == 0 ? 0 : made / founded,
                    companyDays == 0 ? 0 : 100 * made / (companyDays / 30.0) / (STARTUP.capitalCents() * (1 + BusinessType.FOUNDING_FEE) / Money.CENTS_PER_EMERALD),
                    founded == 0 ? 0 : companyDays / 30.0 / founded);
        }
    }

    private static String rates(double[] wealth, long start, int months) {
        double[] rates = Arrays.stream(wealth).map(w -> 100 * (Math.pow(Math.max(w, 1e-9) / start, 1.0 / months) - 1)).sorted().toArray();
        return String.format(Locale.ROOT, "%6.1f%% %6.1f%% %6.1f%%", rates[(int) (0.1 * (rates.length - 1))], rates[rates.length / 2],
                rates[(int) Math.ceil(0.9 * (rates.length - 1))]);
    }

    private static Outcome run(long seed, long start, int years, BiPredicate<Venture, PlayerCompany> rule) {
        Exchange exchange = TestCompanies.exchange(seed);
        TestCompanies.asShipped(exchange);
        exchange.deposit(PLAYER, start);
        exchange.account(PLAYER).setName("P");
        exchange.step(true);
        EconomySimulation.Player holder = new EconomySimulation.Player(PLAYER, EconomySimulation.Habit.HOLDER);
        Random unused = new Random(seed);
        exchange.markSeen(PLAYER);
        boolean owner = rule != null;
        if (owner) {
            found(exchange);
        }
        int failures = 0;
        int companyDays = 0;
        int exits = 0;
        long sold = 0;
        int firstFail = -1;
        boolean had = owner;
        double worth = 0;
        int counted = 0;
        double year = 0;
        for (int day = 0; day < years * 360; day++) {
            if (owner) {
                boolean has = exchange.company(PLAYER).isPresent();
                if (had && !has) {
                    failures++;
                    long total = exchange.ledger().total(Ledger.Line.ACQUISITIONS);
                    if (total > sold) {
                        exits++;
                        sold = total;
                    } else {
                        firstFail = firstFail < 0 ? day : firstFail;
                    }
                }
                if (day % 7 == 0) {
                    found(exchange);
                    exchange.takeCompanyProfit(PLAYER);
                }
                had = exchange.company(PLAYER).isPresent();
                companyDays += had ? 1 : 0;
                exchange.company(PLAYER).ifPresent(company -> company.decision(Venture.class).ifPresent(venture -> {
                    if (venture.rebuildingDays() == 0) {
                        exchange.decide(PLAYER, new Venture.Pivot(rule.test(venture, company)));
                    }
                }));
                PlayerCompany company = exchange.company(PLAYER).orElse(null);
                if (company != null) {
                    worth += company.decision(Venture.class).orElseThrow().buyerFactor();
                    counted++;
                }
                TestCompanies.grantRaises(exchange, PLAYER);
            }
            for (int hour = 0; hour < DAY; hour++) {
                long now = exchange.market().currentStep();
                boolean open = EconomySimulation.open(now);
                exchange.markSeen(PLAYER);
                exchange.step(open);
                if (open) {
                    EconomySimulation.act(exchange, holder, List.of(), unused, now);
                }
            }
            if (day == 359) {
                year = wealth(exchange);
            }
        }
        return new Outcome(year, wealth(exchange), exchange.company(PLAYER).isPresent(), failures, counted == 0 ? 0 : worth / counted, firstFail, exits,
                (exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS) + exchange.ledger().total(Ledger.Line.ACQUISITIONS)
                        - exchange.ledger().total(Ledger.Line.COMPANY_WAGES) - exchange.ledger().total(Ledger.Line.COMPANY_LOSSES)
                        - exchange.ledger().total(Ledger.Line.FOUNDING_FEES))
                        / (double) Money.CENTS_PER_EMERALD, companyDays);
    }

    private static double wealth(Exchange exchange) {
        long cents = exchange.margin(PLAYER).value() + exchange.company(PLAYER).map(PlayerCompany::bookCents).orElse(0L);
        return cents / (double) Money.CENTS_PER_EMERALD;
    }

    private static void found(Exchange exchange) {
        if (exchange.company(PLAYER).isEmpty()) {
            foundCompany(exchange, PLAYER, STARTUP.id(), "Firm " + exchange.market().currentStep());
        }
        exchange.company(PLAYER).ifPresent(company -> {
            for (Person trader : TestCompanies.applicants(exchange)) {
                if (!company.hasRoomFor(Staff.Role.WORKER, STARTUP)) {
                    break;
                }
                exchange.hire(PLAYER, trader.id(), Staff.Role.WORKER);
            }
        });
    }
}
