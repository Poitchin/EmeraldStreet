package com.github.poitchin.emeraldstreet.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The whole economy over years, which the monthly tests of each part can't see. Every rule here was broken by a problem that
 * only showed after years of play. Run with {@code -i} to see the numbers.
 */
class EconomyTest {
    private static final int DAY = EconomySimulation.DAY;
    /** Days a company takes to get used to a new level of activity, a few times {@link Market#ACTIVITY_MEMORY}. */
    private static final int SETTLING_DAYS = 30;
    private static final int PASSIVE_WORLDS = 24;
    private static final int PASSIVE_YEARS = 5;
    /**
     * The fastest a median world's passive holder may grow a month. It was x1.065 when this was first set, with dividends about 2.4%
     * a month, and x1.051 after they were halved in a rebalance. This leaves room for the worlds to vary but not for a new
     * system adding a few points a month. It's a 5-year pace: a first year alone runs faster, about x1.07 to x1.10, because the gain
     * from swings fades as one stock comes to dominate the holding.
     */
    private static final double PASSIVE_MONTHLY_LIMIT = 1.08;

    /** The systems the habits are there to run, each of which must have run in every world, or the rules below say nothing about it. */
    private static final List<String> EXERCISED = List.of("listed", "book_bid", "book_ask", "book_cancelled", "pending_order",
            "offer_made", "fund_invested", "fund_returned", "acquired", "pivoted");

    /**
     * A player of each habit, with traders and companies, for five game years (about 600 real hours) in two worlds, as a server
     * ships: taxed, with the Ministry, dormancy and the Pension Fund on.
     */
    @Test
    @Tag("balance")
    void aServerKeepsItsRulesForYears() {
        for (long seed : new long[] {17, 104_746}) {
            EconomySimulation.Result result = EconomySimulation.runGoverned(EconomySimulation.Habit.values().length, seed, 5, (e, p) -> {
            });
            System.out.printf("economy seed %d: %.0fs, worst balance %s (x%.2f its limit, x%.2f uncovered, %.3f of its shares), %d founded, %d of %d traders employed%n", seed, result.seconds(),
                    Money.format(result.worstBalance()), result.worstDebtShare(), result.worstUncoveredShare(), result.worstDebtToShares(), result.founded(), result.staffEmployed(), result.traders());
            for (EconomySimulation.Habit habit : result.multiples().keySet()) {
                System.out.printf("  %-8s x%.2f over 5 years, x%.4f a month%n", habit, result.multiples().get(habit), result.monthly(habit));
            }
            System.out.printf("  %s spent in the Shop%n", Money.format(result.luxuries()));
            System.out.printf("  exercised %s%n", result.exercised());
            assertEquals(0, result.ledgerErrors(), "weeks that ended with the ledger off from the balances");
            for (String system : EXERCISED) {
                assertTrue(result.exercised().getOrDefault(system, 0L) > 0, "nothing in this world ran " + system + ": " + result.exercised());
            }
            assertEquals(0, result.crossedHours(), "hours that ended with a listed company's book crossed");
            // The Shop is a sink that never lends: the spender's money goes, but never its balance below 0.
            assertTrue(result.luxuries() > 0, "the spender should have bought something in five years");
            assertEquals(0, result.spenderDebt(), "the Shop took a balance below 0");
            assertEquals(0, result.nearLimit(), "year ends with a stock near a price limit");
            // A loan its shares cover keeps compounding until a margin call, and a margin buyer whose stock soars borrows against it: in
            // one world in five a debt passed 8 times the borrowing limit (27.65 at worst), fully covered. So a debt is measured against
            // what its shares would sell for, which margin calls at MAINTENANCE_MARGIN keep under 0.75: 0.741 at worst over 48 worlds on
            // each seed set, as shipped. 0.8 leaves an hour's move between margin calls. What nothing covers is measured on its own.
            assertTrue(result.worstUncoveredShare() < 1, "a debt ran past what its shares cover by more than the borrowing limit: at worst "
                    + result.worstUncoveredShare() + " times the account's limit");
            assertTrue(result.worstDebtToShares() < 0.8, "a debt ran past what margin calls allow against its shares: at worst "
                    + result.worstDebtToShares() + " of what they'd sell for");
            // The farmer holds one stock and the holder all of them, so comparing the two measured one stock's luck against the average:
            // it beat the holder by a point a month in 4 to 7 of 48 worlds with or without the farm. The farm's own part is the same world
            // without it, at most 0.29 points a month over 144 worlds on the three seed sets (LongRunReview.farmerAgainstHolder).
            EconomySimulation.Result quiet = EconomySimulation.run(EconomySimulation.Habit.values().length, seed, 5, List.of(), (e, p) -> {
            }, true, true, false);
            System.out.printf("  farmer x%.4f a month with the farm, x%.4f without%n", result.monthly(EconomySimulation.Habit.FARMER),
                    quiet.monthly(EconomySimulation.Habit.FARMER));
            // A farmer ruined in either world (under a tenth of its start after 5 years) is left out: near 0, the monthly rate turns a
            // difference of a few emeralds into points.
            if (Math.min(result.multiples().get(EconomySimulation.Habit.FARMER), quiet.multiples().get(EconomySimulation.Habit.FARMER)) >= 0.1) {
                assertTrue(result.monthly(EconomySimulation.Habit.FARMER) < quiet.monthly(EconomySimulation.Habit.FARMER) + 0.005,
                        "an AFK farm added half a point a month to holding its company");
            }
        }
    }

    /**
     * A player who buys a bit of everything and never sells owns the average stock, and the average gains even though a typical
     * stock doesn't: fair value has no drift in log terms, and big swings pull the mean up (by half the variance). That's how
     * index funds work, so it's meant, but how fast it pays isn't fixed by any one rule. This pins it near today's pace so that a
     * new system can't quietly make doing nothing pay faster. The median world is used, since one world's mean swings with a
     * single lucky stock. The worlds run as a server ships, which moved the median from x1.0546 to x1.0543 when it was first done.
     */
    @Test
    @Tag("balance")
    void passiveHoldingPaysButNoFasterThanToday() {
        int worlds = PASSIVE_WORLDS;
        double[] monthly = new double[worlds];
        for (int w = 0; w < worlds; w++) {
            monthly[w] = EconomySimulation.runGoverned(1, w * 6151L + 3, PASSIVE_YEARS, (e, p) -> {
            }).monthly(EconomySimulation.Habit.HOLDER);
        }
        double[] sorted = monthly.clone();
        Arrays.sort(sorted);
        double median = (sorted[worlds / 2 - 1] + sorted[worlds / 2]) / 2;
        System.out.printf("passive holding over %d years: median x%.4f a month, worlds %s%n", PASSIVE_YEARS, median, Arrays.toString(sorted));
        assertTrue(median > 1.0, "holding everything should pay something, at least its dividends: x" + median);
        assertTrue(median < PASSIVE_MONTHLY_LIMIT, "holding everything earns faster than it used to: x" + median);
    }

    /**
     * Activity that never changes is the same company with more players, so it mustn't keep raising fair value: a farm that
     * did turned a stock into a printer for its owner, about +27% a month at four times the target. A new farm still lifts the
     * company once, and only through its reports: between them the farm's effect is held aside, and fair value moves for it on no
     * other hour. The worlds are run in pairs with the same seed, so the farm is the only difference between them.
     */
    @Test
    void steadyActivityLiftsACompanyOnceAtItsReportsAndThenStops() {
        int runs = 8;
        int days = 120;
        for (String ticker : List.of("WOOL", "ENDR", "CROP")) {
            double lift = 0;
            double later = 0;
            double offReport = 0;
            for (int run = 0; run < runs; run++) {
                Exchange farmed = TestCompanies.exchange(run * 7919L + 101);
                Exchange quiet = TestCompanies.exchange(run * 7919L + 101);
                double target = farmed.market().stock(ticker).company().activityTarget();
                double settled = 0;
                for (int step = 0; step < days * DAY; step++) {
                    double before = fairGap(farmed, quiet, ticker);
                    long due = farmed.market().stock(ticker).nextReport();
                    farmed.market().addActivity(ticker, target * 4);
                    farmed.step(EconomySimulation.open(step));
                    quiet.step(EconomySimulation.open(step));
                    if (farmed.market().stock(ticker).nextReport() == due) {
                        offReport = Math.max(offReport, Math.abs(fairGap(farmed, quiet, ticker) - before));
                    }
                    if (step == SETTLING_DAYS * DAY) {
                        settled = lifted(farmed, quiet, ticker);
                    }
                }
                lift += settled / runs;
                later = Math.max(later, Math.abs(lifted(farmed, quiet, ticker) - settled));
            }
            System.out.printf("activity %s: a new farm lifts log fair value %.4f, afterwards it moves at most %.6f more, and on an hour "
                    + "without a report %.6f%n", ticker, lift, later, offReport);
            assertTrue(lift > 0.02 && lift < Market.ACTIVITY_MEMORY * Market.MAX_ACTIVITY_BOOST, ticker + ": a new farm's lift was " + lift);
            assertTrue(later < 0.001, ticker + ": a steady farm kept moving fair value, by " + later);
            assertTrue(offReport < 1e-9, ticker + ": activity moved fair value between reports, by " + offReport);
        }
    }

    /** The same, with what's held for the next report counted in, which is all a farm has done to the company. */
    private static double lifted(Exchange farmed, Exchange quiet, String ticker) {
        return fairGap(farmed, quiet, ticker) + farmed.market().stock(ticker).heldActivity - quiet.market().stock(ticker).heldActivity;
    }

    /** How much higher the farmed world's log fair value is, counting splits. */
    private static double fairGap(Exchange farmed, Exchange quiet, String ticker) {
        Market.Stock f = farmed.market().stock(ticker);
        Market.Stock q = quiet.market().stock(ticker);
        return f.logFair - q.logFair + (f.company().splits() - q.company().splits()) * Market.SPLIT_LOG;
    }
}
