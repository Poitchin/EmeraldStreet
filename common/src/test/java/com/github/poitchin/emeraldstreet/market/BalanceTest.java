package com.github.poitchin.emeraldstreet.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Simulates thousands of in-game months with simple strategies. Investing should reward patience and skill slightly,
 * never turn into an emerald printer. The printed numbers are the thing to look at when tuning {@link Market}.
 */
@Tag("balance")
class BalanceTest {
    private static final int RUNS = 2000;
    private static final int STEPS_PER_DAY = 24;
    private static final int DAYS = 30;
    private static final long START_EMERALDS = 256;
    private static final UUID TRADER = new UUID(0, 1);

    private record SimResult(double[] multiples, long[] ledgerTotals) {
    }

    /** Runs the strategy once per step and returns each run's final worth divided by its starting worth, with summed ledger totals. */
    private static SimResult simulate(BiConsumer<Exchange, Integer> strategy) {
        return simulate(START_EMERALDS, strategy);
    }

    private static SimResult simulate(long startEmeralds, BiConsumer<Exchange, Integer> strategy) {
        double[] multiples = new double[RUNS];
        long[] ledgerTotals = new long[Ledger.Line.values().length];
        for (int run = 0; run < RUNS; run++) {
            Exchange exchange = TestCompanies.exchange(run * 7919L + 13);
            exchange.deposit(TRADER, startEmeralds);
            long start = exchange.netWorth(TRADER);
            for (int step = 0; step < STEPS_PER_DAY * DAYS; step++) {
                exchange.step(step % STEPS_PER_DAY < STEPS_PER_DAY / 2);
                strategy.accept(exchange, step);
            }
            multiples[run] = exchange.netWorth(TRADER) / (double) start;
            assertEquals(0, exchange.ledgerMismatch(), "every strategy's money must be in the ledger");
            for (Ledger.Line line : Ledger.Line.values()) {
                ledgerTotals[line.ordinal()] += exchange.ledger().total(line);
            }
        }
        return new SimResult(multiples, ledgerTotals);
    }

    private static double mean(double[] values) {
        return Arrays.stream(values).average().orElseThrow();
    }

    private static double mean(SimResult result) {
        return mean(result.multiples());
    }

    private static void print(String name, double[] multiples) {
        double[] sorted = multiples.clone();
        Arrays.sort(sorted);
        System.out.printf("%-14s mean x%.3f  p10 x%.3f  median x%.3f  p90 x%.3f%n", name, mean(sorted),
                sorted[RUNS / 10], sorted[RUNS / 2], sorted[RUNS * 9 / 10]);
    }

    private static void print(String name, SimResult result) {
        print(name, result.multiples());
        long[] totals = result.ledgerTotals();
        System.out.printf("  emeralds a month: won %.0f  lost %.0f  (fees %.0f)  dividends %.0f  owed %.0f  interest %.0f  net created %.0f%n",
                perRun(totals, Ledger.Line.TRADES_WON), perRun(totals, Ledger.Line.TRADES_LOST), perRun(totals, Ledger.Line.FEES),
                perRun(totals, Ledger.Line.DIVIDENDS_PAID), perRun(totals, Ledger.Line.DIVIDENDS_OWED), perRun(totals, Ledger.Line.INTEREST),
                perRun(totals, Ledger.Line.TRADES_WON) - perRun(totals, Ledger.Line.TRADES_LOST)
                        + perRun(totals, Ledger.Line.DIVIDENDS_PAID) - perRun(totals, Ledger.Line.DIVIDENDS_OWED)
                        - perRun(totals, Ledger.Line.INTEREST));
    }

    private static double perRun(long[] totals, Ledger.Line line) {
        return totals[line.ordinal()] / (double) RUNS / Money.CENTS_PER_EMERALD;
    }

    private static long affordable(Exchange exchange, String ticker) {
        Market.Stock stock = exchange.market().stock(ticker);
        if (stock == null) {
            return 0;
        }
        long shares = exchange.account(TRADER).balance() / stock.midCents();
        // Leave room for the spread, fee and slippage.
        return shares * 9 / 10;
    }

    @Test
    void buyAndHoldGrowsSlowly() {
        boolean[] bought = new boolean[1];
        SimResult result = simulate((exchange, step) -> {
            if (step == 0) {
                bought[0] = false;
            }
            if (!bought[0]) {
                long each = exchange.account(TRADER).balance() / TestCompanies.ALL.size();
                for (Company company : TestCompanies.ALL) {
                    long shares = each * 9 / 10 / exchange.market().stock(company.ticker()).midCents();
                    // One ENDR share can cost more than this slice of a small account.
                    if (shares > 0) {
                        assertEquals(Exchange.Result.OK, exchange.buy(TRADER, company.ticker(), shares));
                    }
                }
                bought[0] = true;
            }
        });
        print("buy and hold", result);
        assertTrue(mean(result) > 1.0, "patience should pay on average");
        assertTrue(mean(result) < 1.35, "holding must not outearn playing the game");
    }

    @Test
    void randomTradingLosesToFees() {
        Random random = new Random(42);
        SimResult result = simulate((exchange, step) -> {
            String ticker = TestCompanies.ALL.get(random.nextInt(TestCompanies.ALL.size())).ticker();
            if (random.nextBoolean()) {
                long shares = affordable(exchange, ticker) / 4;
                if (shares > 0) {
                    exchange.buy(TRADER, ticker, shares);
                }
            } else {
                long shares = exchange.account(TRADER).shares(ticker);
                if (shares > 0) {
                    exchange.sell(TRADER, ticker, shares);
                }
            }
        });
        print("random", result);
        assertTrue(mean(result) < 0.8, "gambling should cost money");
    }

    /** Knows the recent average, the best a player can do by reading the chart: buys dips and sells recoveries. */
    @Test
    void chartReadingPaysButDoesNotPrintEmeralds() {
        SimResult result = simulate((exchange, step) -> {
            for (Market.Stock stock : exchange.market().stocks()) {
                String ticker = stock.company().ticker();
                double average = stock.history().stream().mapToLong(Long::longValue).average().orElseThrow();
                double gap = stock.midCents() / average - 1;
                long held = exchange.account(TRADER).shares(ticker);
                if (gap < -0.07 && held == 0) {
                    long shares = affordable(exchange, ticker);
                    if (shares > 0) {
                        exchange.buy(TRADER, ticker, shares);
                    }
                } else if (gap > 0.0 && held > 0) {
                    exchange.sell(TRADER, ticker, held);
                }
            }
        });
        print("dip buyer", result);
        assertTrue(mean(result) < 3.0, "a chart reader must not triple their money every month");
    }

    /**
     * Reads every headline when the market is open: buys good news and sells three days later, or on bad news.
     * {@code slices} is how many parts of its cash it splits between positions. With {@code knockOns} it also trades each company a
     * headline touches through {@link MarketEvent#also}, the way it moves: the second-order reader.
     */
    private static SimResult tradeTheNews(int slices) {
        return tradeTheNews(slices, true, false);
    }

    private static SimResult tradeTheNews(int slices, boolean named, boolean knockOns) {
        Map<String, Integer> boughtAt = new HashMap<>();
        return simulate((exchange, step) -> {
            if (step == 0) {
                boughtAt.clear();
            }
            if (step % STEPS_PER_DAY >= STEPS_PER_DAY / 2) {
                return;
            }
            Market market = exchange.market();
            for (String ticker : List.copyOf(boughtAt.keySet())) {
                if (step - boughtAt.get(ticker) >= 3 * STEPS_PER_DAY) {
                    long shares = exchange.account(TRADER).shares(ticker);
                    if (shares > 0) {
                        exchange.sell(TRADER, ticker, shares);
                    }
                    boughtAt.remove(ticker);
                }
            }
            // Headlines from overnight are still waiting in the morning.
            long newsAge = step % STEPS_PER_DAY == 0 ? STEPS_PER_DAY / 2 : 1;
            for (News news : market.news()) {
                MarketEvent event = TestCompanies.headline(news.id());
                if (event == null || event.ticker() == null || market.currentStep() - news.step() >= newsAge) {
                    continue;
                }
                Map<String, Integer> moves = new java.util.LinkedHashMap<>();
                if (named) {
                    moves.put(event.ticker(), news.direction());
                }
                if (knockOns) {
                    for (MarketEvent.Link link : event.also()) {
                        moves.put(link.ticker(), news.direction() * (int) Math.signum(link.share()));
                    }
                }
                moves.forEach((ticker, direction) -> {
                    long shares = exchange.account(TRADER).shares(ticker);
                    if (direction > 0 && !boughtAt.containsKey(ticker)) {
                        long buy = affordable(exchange, ticker) / slices;
                        if (buy > 0 && exchange.buy(TRADER, ticker, buy) == Exchange.Result.OK) {
                            boughtAt.put(ticker, step);
                        }
                    } else if (direction < 0 && shares > 0) {
                        exchange.sell(TRADER, ticker, shares);
                        boughtAt.remove(ticker);
                    }
                });
            }
        });
    }

    /**
     * A reader who trades only the knock-ons, the companies a headline touches but doesn't name, earns something, which is the point
     * of them, and one who trades both still doesn't double its money in a month. When a knock-on moved its price at once like a
     * named company's, the knock-ons alone broke even after fees (x0.999), so the knock-on moves only fair value.
     */
    @Test
    void tradingTheKnockOnsPaysALittleButDoesNotPrintEmeralds() {
        print("news, named", tradeTheNews(3));
        print("news, knock-ons", tradeTheNews(3, true, true));
        SimResult only = tradeTheNews(3, false, true);
        print("knock-ons only", only);
        SimResult allIn = tradeTheNews(1, true, true);
        print("knock-ons all in", allIn);
        assertTrue(mean(only) > 1.0, "thinking one step further should pay");
        assertTrue(mean(allIn) < 2.0, "the news and its knock-ons must not double a trader's money every month");
    }

    /**
     * Trades only stories, as their words invite: on an opening it sells what it holds of the company and, if the
     * opening leans bad, shorts it, or buys if it leans good; on the ending it closes whatever it had and trades the verdict's way. It
     * closes any position three days on, like the other readers. {@code slices} as {@link #tradeTheNews}. Without {@code openings} it
     * ignores openings; without {@code endings} it only closes on an ending, so it measures the bet an opening invites on its own.
     */
    private static SimResult tradeTheStories(int slices, boolean openings, boolean endings) {
        Map<String, Integer> openedAt = new HashMap<>();
        return simulate((exchange, step) -> {
            if (step == 0) {
                openedAt.clear();
            }
            if (step % STEPS_PER_DAY >= STEPS_PER_DAY / 2) {
                return;
            }
            Market market = exchange.market();
            for (String ticker : List.copyOf(openedAt.keySet())) {
                if (step - openedAt.get(ticker) >= 3 * STEPS_PER_DAY) {
                    close(exchange, ticker);
                    openedAt.remove(ticker);
                }
            }
            long newsAge = step % STEPS_PER_DAY == 0 ? STEPS_PER_DAY / 2 : 1;
            for (News news : market.news()) {
                String story = market.storyOf(news);
                MarketEvent event = TestCompanies.headline(news.id());
                boolean opening = story.equals(news.id());
                if (story.isEmpty() || event == null || event.ticker() == null || market.currentStep() - news.step() >= newsAge
                        || !openings && opening) {
                    continue;
                }
                String ticker = event.ticker();
                close(exchange, ticker);
                openedAt.remove(ticker);
                if (!opening && !endings) {
                    continue;
                }
                long size = affordable(exchange, ticker) / slices;
                if (size <= 0) {
                    continue;
                }
                Exchange.Result result = news.direction() > 0 ? exchange.buy(TRADER, ticker, size)
                        : news.direction() < 0 ? exchange.sellShort(TRADER, ticker, size) : Exchange.Result.OK;
                if (result == Exchange.Result.OK && news.direction() != 0) {
                    openedAt.put(ticker, step);
                }
            }
        });
    }

    private static void close(Exchange exchange, String ticker) {
        long held = exchange.account(TRADER).shares(ticker);
        if (held > 0) {
            exchange.sell(TRADER, ticker, held);
        } else if (held < 0) {
            exchange.buy(TRADER, ticker, -held);
        }
    }

    /**
     * A reader who trades the stories, short or long on the opening as it leans and then the verdict's way, earns something for paying
     * attention but doesn't double its money in a month; nor does one trading every headline, stories included, all in. The passive holder
     * is in {@link #buyAndHoldGrowsSlowly}, the same with stories as without.
     */
    @Test
    void tradingTheStoriesPaysALittleButDoesNotPrintEmeralds() {
        SimResult careful = tradeTheStories(3, true, true);
        print("stories, 1/3", careful);
        SimResult endings = tradeTheStories(3, false, true);
        print("story endings, 1/3", endings);
        print("story openings, 1/3", tradeTheStories(3, true, false));
        SimResult allIn = tradeTheStories(1, true, true);
        print("stories, all in", allIn);
        assertTrue(mean(endings) > 1.0, "reading a story's verdict should beat leaving the money alone");
        assertTrue(mean(allIn) < 2.0, "the stories must not double a trader's money every month");
    }

    @Test
    void tradingTheNewsPaysButDoesNotPrintEmeralds() {
        SimResult careful = tradeTheNews(3);
        print("news, 1/3 size", careful);
        SimResult allIn = tradeTheNews(1);
        print("news, all in", allIn);
        assertTrue(mean(careful) > 1.0, "reading the news should beat leaving the money alone");
        assertTrue(mean(allIn) > mean(careful), "more money on the same news should earn more");
        assertTrue(mean(allIn) < 2.0, "the news must not double a trader's money every month");
    }

    /**
     * The news reader of {@link #tradeTheNews}, acting {@code delayHours} market hours after each headline, as a player away from a
     * Terminal with headlines off in chat would. It notes every headline as it comes out, and acts on
     * it at the first open hour at least {@code delayHours} later. Exits are the same as the prompt reader's.
     */
    private static SimResult tradeTheNewsLate(int slices, int delayHours) {
        Map<String, Integer> boughtAt = new HashMap<>();
        List<News> heard = new ArrayList<>();
        long[] heardTo = {-1};
        return simulate((exchange, step) -> {
            if (step == 0) {
                boughtAt.clear();
                heard.clear();
                heardTo[0] = -1;
            }
            Market market = exchange.market();
            for (News news : market.news()) {
                if (news.step() > heardTo[0]) {
                    heard.add(news);
                }
            }
            heardTo[0] = market.currentStep();
            if (step % STEPS_PER_DAY >= STEPS_PER_DAY / 2) {
                return;
            }
            for (String ticker : List.copyOf(boughtAt.keySet())) {
                if (step - boughtAt.get(ticker) >= 3 * STEPS_PER_DAY) {
                    long shares = exchange.account(TRADER).shares(ticker);
                    if (shares > 0) {
                        exchange.sell(TRADER, ticker, shares);
                    }
                    boughtAt.remove(ticker);
                }
            }
            for (News news : List.copyOf(heard)) {
                if (market.currentStep() - news.step() < delayHours) {
                    continue;
                }
                heard.remove(news);
                MarketEvent event = TestCompanies.headline(news.id());
                if (event == null || event.ticker() == null) {
                    continue;
                }
                long shares = exchange.account(TRADER).shares(event.ticker());
                if (news.direction() > 0 && !boughtAt.containsKey(event.ticker())) {
                    long buy = affordable(exchange, event.ticker()) / slices;
                    if (buy > 0 && exchange.buy(TRADER, event.ticker(), buy) == Exchange.Result.OK) {
                        boughtAt.put(event.ticker(), step);
                    }
                } else if (news.direction() < 0 && shares > 0) {
                    exchange.sell(TRADER, event.ticker(), shares);
                    boughtAt.remove(event.ticker());
                }
            }
        });
    }

    /**
     * How much of the news edge a late reader keeps, now that headlines are off in chat by default, so a
     * player away from a Terminal hears late. A real event moves the price only by {@link Market#IMMEDIATE_SHARE} at once and the
     * rest at the next report, so most of the edge should survive an hour or six. This only prints: the default is decided.
     */
    @Test
    void readingTheNewsLateKeepsMostOfTheEdge() {
        SimResult prompt = tradeTheNewsLate(3, 0);
        print("news at once", prompt);
        for (int delay : new int[] {1, 6, 24}) {
            SimResult late = tradeTheNewsLate(3, delay);
            print("news " + delay + "h late", late);
            System.out.printf("  keeps %.0f%% of the prompt reader's mean gain%n", 100 * (mean(late) - 1) / (mean(prompt) - 1));
        }
        assertTrue(mean(prompt) > 1.0, "reading the news at once should beat leaving the money alone");
    }

    /**
     * Selling everything on bear market news and buying back when it ends must not reliably beat holding, or the best plan over years
     * is to watch the headlines. Checks both a small account and a mid-game account across all stocks and across the high-beta basket
     * that a 256-emerald account can't evenly buy.
     */
    @Test
    void readingTheRegimesDoesNotBeatHolding() {
        double[][] small = RegimeTiming.run(16, 360, START_EMERALDS);
        double[] smallEdge = RegimeTiming.meanLogEdge(small);
        System.out.printf("regimes over a year (256E, all): moving with them earns x%.3f of holding (x%.3f to x%.3f)%n", Math.exp(smallEdge[0]),
                Math.exp(smallEdge[0] - 2 * smallEdge[1]), Math.exp(smallEdge[0] + 2 * smallEdge[1]));
        assertTrue(Math.exp(smallEdge[0]) < 1.25, "moving with the bull and bear news beats holding by too much a year");

        double[][] mid = RegimeTiming.run(48, 360, 1_500);
        double[] midEdge = RegimeTiming.meanLogEdge(mid);
        System.out.printf("regimes over a year (1500E, all): moving with them earns x%.3f of holding (x%.3f to x%.3f)%n", Math.exp(midEdge[0]),
                Math.exp(midEdge[0] - 2 * midEdge[1]), Math.exp(midEdge[0] + 2 * midEdge[1]));
        assertTrue(Math.exp(midEdge[0]) < 1.25, "moving with regimes on a 1500E portfolio beats holding by too much: x" + Math.exp(midEdge[0]));

        double[][] highBeta = RegimeTiming.run(48, 360, 1_500, List.of("ENDR", "NTHR", "REDS", "DEEP"));
        double[] highBetaEdge = RegimeTiming.meanLogEdge(highBeta);
        System.out.printf("regimes over a year (1500E, high-beta): moving with them earns x%.3f of holding (x%.3f to x%.3f)%n", Math.exp(highBetaEdge[0]),
                Math.exp(highBetaEdge[0] - 2 * highBetaEdge[1]), Math.exp(highBetaEdge[0] + 2 * highBetaEdge[1]));
        assertTrue(Math.exp(highBetaEdge[0]) < 1.45, "timing regimes on high-beta stocks beats holding by too much: x" + Math.exp(highBetaEdge[0]));
    }

    /** Holds shares worth about 1.8 times its money, for the whole month. */
    @Test
    void borrowingToHoldIsRiskyAndNoFreeLunch() {
        boolean[] bought = new boolean[1];
        SimResult result = simulate((exchange, step) -> {
            if (step == 0) {
                bought[0] = false;
            }
            if (!bought[0]) {
                for (String ticker : List.of("CROP", "WOOL", "IRON")) {
                    long shares = (long) (START_EMERALDS * Money.CENTS_PER_EMERALD * 0.6 / exchange.market().stock(ticker).midCents());
                    assertEquals(Exchange.Result.OK, exchange.marginBuy(TRADER, ticker, shares));
                }
                bought[0] = true;
            }
        });
        print("margin hold", result);
        assertTrue(mean(result) < 1.5, "borrowing must not be a free way to get rich");
    }

    /** Shorts on bad news with what it can, and covers three days later. */
    @Test
    void shortingBadNewsDoesNotPrintEmeralds() {
        Map<String, Integer> shortedAt = new HashMap<>();
        SimResult result = simulate((exchange, step) -> {
            if (step == 0) {
                shortedAt.clear();
            }
            if (step % STEPS_PER_DAY >= STEPS_PER_DAY / 2) {
                return;
            }
            Market market = exchange.market();
            for (String ticker : List.copyOf(shortedAt.keySet())) {
                long held = exchange.account(TRADER).shares(ticker);
                if (held >= 0) {
                    shortedAt.remove(ticker);
                } else if (step - shortedAt.get(ticker) >= 3 * STEPS_PER_DAY) {
                    exchange.buy(TRADER, ticker, -held);
                    shortedAt.remove(ticker);
                }
            }
            long newsAge = step % STEPS_PER_DAY == 0 ? STEPS_PER_DAY / 2 : 1;
            for (News news : market.news()) {
                MarketEvent event = TestCompanies.headline(news.id());
                if (event != null && event.ticker() != null && news.direction() < 0 && market.currentStep() - news.step() < newsAge
                        && !shortedAt.containsKey(event.ticker()) && market.stock(event.ticker()) != null) {
                    long shares = exchange.account(TRADER).balance() / 3 / market.stock(event.ticker()).midCents();
                    if (shares > 0 && exchange.sellShort(TRADER, event.ticker(), shares) == Exchange.Result.OK) {
                        shortedAt.put(event.ticker(), step);
                    }
                }
            }
        });
        print("news shorter", result);
        assertTrue(mean(result) < 2.0, "shorting the news must not double a trader's money every month");
    }

    @Test
    void aWhaleCannotDoubleItsMoneyByTradingALot() {
        SimResult result = simulate(100_000, (exchange, step) -> {
            Market.Stock stock = exchange.market().stock("CROP");
            if (stock == null) {
                return;
            }
            double average = stock.history().stream().mapToLong(Long::longValue).average().orElseThrow();
            long held = exchange.account(TRADER).shares("CROP");
            if (stock.midCents() < average * 0.93 && held == 0) {
                long shares = Math.min(Math.min((long) stock.company().depthShares(), Exchange.MAX_ORDER_SHARES), affordable(exchange, "CROP"));
                if (shares <= 0) {
                    return;
                }
                // After enough losses the slippage on this order can cost more than the account holds. That's a refusal.
                Exchange.Result bought = exchange.buy(TRADER, "CROP", shares);
                assertTrue(bought == Exchange.Result.OK || bought == Exchange.Result.INSUFFICIENT_FUNDS, bought.name());
            } else if (stock.midCents() > average && held > 0) {
                assertEquals(Exchange.Result.OK, exchange.sell(TRADER, "CROP", Math.min(held, Exchange.MAX_ORDER_SHARES)));
            }
        });
        print("whale", result);
        assertTrue(mean(result) < 2.0, "slippage should stop big accounts compounding quickly");
    }

    /**
     * A big jump in a report's hour hints at how far the price still is from fair value, because a report closes a fixed share
     * of the gap. This is the most direct way to exploit that: buy big jumps and wait for the rest.
     */
    @Test
    void chasingJumpsAfterReportsDoesNotPrintEmeralds() {
        Map<String, Long> prices = new HashMap<>();
        long[] state = new long[1];
        String[] holding = new String[1];
        SimResult result = simulate((exchange, step) -> {
            if (step == 0) {
                state[0] = 0;
                holding[0] = null;
                prices.clear();
            }
            Market market = exchange.market();
            if (holding[0] != null && step >= state[0]) {
                long shares = exchange.account(TRADER).shares(holding[0]);
                if (shares > 0) {
                    exchange.sell(TRADER, holding[0], shares);
                }
                holding[0] = null;
            }
            for (CompanyReport report : market.reports()) {
                if (report.step() == market.currentStep() && holding[0] == null && prices.containsKey(report.ticker())) {
                    Market.Stock stock = market.stock(report.ticker());
                    if (stock == null) {
                        continue;
                    }
                    long shares = affordable(exchange, report.ticker());
                    if (Math.log(stock.midCents() / (double) prices.get(report.ticker())) > 0.06 && shares > 0
                            && exchange.buy(TRADER, report.ticker(), shares) == Exchange.Result.OK) {
                        holding[0] = report.ticker();
                        state[0] = step + 5L * STEPS_PER_DAY;
                    }
                }
            }
            for (Market.Stock stock : market.stocks()) {
                prices.put(stock.company().ticker(), stock.midCents());
            }
        });
        print("report chaser", result);
        assertTrue(mean(result) < 1.2, "following a report must not beat 20% a month");
    }

    /**
     * Nobody can see fair value, so this is an upper limit: what a player earns if they somehow worked it out before each report.
     * What each company's reports can pay is set by depth and {@link Market#REPORT_SHARE}, so it's checked for each company alone,
     * where it doesn't depend on which others report on the same days: x1.35 a month was the limit for all six together, and alone
     * ENDR, whose news is the largest, makes about x1.14. One player using every company's reports, one at a time, makes more as
     * companies are added, as the news does: with fifteen it made about x1.67, and it must stay under x1.8.
     *
     * <p>It only buys, on purpose. Shorting the gaps below fair value too gives it twice the reports to trade, and ENDR alone made x1.216
     * a month (p10 x0.904, p90 x1.611, 2000 worlds), REDS x1.203 and NTHR x1.198, or x1.204, x1.211 and x1.208 on fresh seeds. That
     * isn't a flaw in shorting: shorting alone made less than buying alone (ENDR x1.068 against x1.140). It isn't ENDR's or REDS's news
     * being oversized either: a player trading both ways on the public headlines, who can't see fair value, makes x1.144 on ENDR,
     * x1.114 on REDS, x1.112 on NTHR and x1.103 on DEEP, in line with how large each company's news is, and x1.01 to x1.06 on the
     * rest. So the guard bounds buying, and the both-ways oracle, which nobody can be, is accepted at about x1.22. Borrowing to the
     * margin limit multiplies any edge, buying's included, and isn't bounded here.
     */
    @Test
    void evenKnowingFairValueBeforeReportsIsNoMoneyPrinter() {
        knowingFairValueOfEach(false).forEach((ticker, result) -> {
            print("fair value, " + ticker + " alone", result);
            assertTrue(mean(result) < 1.2, "a report's move must not pay this much even with perfect knowledge: " + ticker + " x" + mean(result));
        });
        SimResult all = knowingFairValue(null);
        print("fair value", all);
        assertTrue(mean(all) < 1.8, "perfect knowledge of every company must not pay 80% a month: x" + mean(all));
    }

    /** @param only the tickers it may trade, or null for every one */
    private static SimResult knowingFairValue(List<String> only) {
        String[] holding = new String[1];
        long[] exit = new long[1];
        return simulate((exchange, step) -> {
            if (step == 0) {
                holding[0] = null;
            }
            Market market = exchange.market();
            if (holding[0] != null) {
                if (step < exit[0]) {
                    return;
                }
                long shares = exchange.account(TRADER).shares(holding[0]);
                if (shares > 0) {
                    exchange.sell(TRADER, holding[0], shares);
                }
                holding[0] = null;
            }
            if (step % STEPS_PER_DAY >= STEPS_PER_DAY / 2) {
                return;
            }
            for (Market.Stock stock : market.stocks()) {
                long until = stock.nextReport() - market.currentStep();
                String ticker = stock.company().ticker();
                if (only != null && !only.contains(ticker)) {
                    continue;
                }
                long shares = affordable(exchange, ticker);
                if (until > 0 && until <= REPORT_WINDOW && stock.logFair - stock.logPrice > 0.05 && shares > 0
                        && exchange.buy(TRADER, ticker, shares) == Exchange.Result.OK) {
                    holding[0] = ticker;
                    exit[0] = step + until + STEPS_PER_DAY;
                    return;
                }
            }
        });
    }

    /**
     * The same, for each company alone, with an account of its own, so that what one company's reports can pay doesn't depend on which
     * others report on the same days. Each account trades only its own stock, so they run side by side in the same worlds.
     */
    private static final int REPORT_WINDOW = STEPS_PER_DAY / 2;

    /**
     * Activity reaches fair value only at reports, so a player who runs a farm knows something about the next
     * report that nobody else does. This is that player at their strongest: for every company, a farm at four times its activity target
     * that runs for one report's week and stops for the next, so that each week's report books a lift or a fall, and an owner who also
     * knows fair value, with what's held for the report, and buys before every report that will close a gap of 5% upwards. Each company
     * alone must stay under the same x1.2 a month as knowing fair value without farms. The farm's own lift is about 4.6% of fair value,
     * and a report only moves the price half the gap, so depth and fees keep it there.
     */
    @Test
    void evenAFarmOwnerWhoKnowsFairValueIsNoMoneyPrinter() {
        Map<String, double[]> plain = knowingFairValueOfEach(false);
        knowingFairValueOfEach(true).forEach((ticker, result) -> {
            print("farm and fair value, " + ticker, result);
            System.out.printf("  against x%.3f without the farm%n", mean(plain.get(ticker)));
            assertTrue(mean(result) < 1.2, "a farm's reports must not pay this much even with perfect knowledge: " + ticker + " x" + mean(result));
        });
    }

    /** @param farmed whether each company has a farm that runs every other report's week, with the knower counting what it holds */
    private static Map<String, double[]> knowingFairValueOfEach(boolean farmed) {
        List<String> tickers = TestCompanies.ALL.stream().map(Company::ticker).toList();
        Map<String, double[]> multiples = new java.util.LinkedHashMap<>();
        tickers.forEach(ticker -> multiples.put(ticker, new double[RUNS]));
        for (int run = 0; run < RUNS; run++) {
            Exchange exchange = TestCompanies.exchange(run * 7919L + 13);
            UUID[] ids = new UUID[tickers.size()];
            long[] exit = new long[tickers.size()];
            boolean[] holding = new boolean[tickers.size()];
            long[] start = new long[tickers.size()];
            long[] lastDue = new long[tickers.size()];
            int[] reported = new int[tickers.size()];
            for (int i = 0; i < ids.length; i++) {
                ids[i] = new UUID(77, i);
                exchange.deposit(ids[i], START_EMERALDS);
                start[i] = exchange.netWorth(ids[i]);
            }
            for (int step = 0; step < STEPS_PER_DAY * DAYS; step++) {
                if (farmed) {
                    for (int i = 0; i < ids.length; i++) {
                        Market.Stock stock = exchange.market().stock(tickers.get(i));
                        if (stock == null) {
                            continue;
                        }
                        if (stock.nextReport() != lastDue[i]) {
                            reported[i]++;
                            lastDue[i] = stock.nextReport();
                        }
                        if (reported[i] % 2 == 0) {
                            exchange.market().addActivity(tickers.get(i), stock.company().activityTarget() * 4);
                        }
                    }
                }
                exchange.step(step % STEPS_PER_DAY < STEPS_PER_DAY / 2);
                Market market = exchange.market();
                for (int i = 0; i < ids.length; i++) {
                    String ticker = tickers.get(i);
                    if (holding[i]) {
                        if (step < exit[i]) {
                            continue;
                        }
                        long shares = exchange.account(ids[i]).shares(ticker);
                        if (shares > 0) {
                            exchange.sell(ids[i], ticker, shares);
                        }
                        holding[i] = false;
                    }
                    if (step % STEPS_PER_DAY >= STEPS_PER_DAY / 2) {
                        continue;
                    }
                    Market.Stock stock = market.stock(ticker);
                    if (stock == null) {
                        continue;
                    }
                    long until = stock.nextReport() - market.currentStep();
                    long shares = exchange.account(ids[i]).balance() / stock.midCents() * 9 / 10;
                    // Within the last open stretch before the report: two hours missed every report due at the first hour of a day.
                    double fair = stock.logFair + (farmed ? stock.heldActivity : 0);
                    if (until > 0 && until <= REPORT_WINDOW && fair - stock.logPrice > 0.05 && shares > 0
                            && exchange.buy(ids[i], ticker, shares) == Exchange.Result.OK) {
                        holding[i] = true;
                        exit[i] = step + until + STEPS_PER_DAY;
                    }
                }
            }
            for (int i = 0; i < ids.length; i++) {
                multiples.get(tickers.get(i))[run] = exchange.netWorth(ids[i]) / (double) start[i];
            }
            assertEquals(0, exchange.ledgerMismatch());
        }
        return multiples;
    }

    private static final int TRADER_RUNS = 600;

    /** A month of one player's plan, in a world with or without traders, on the same seeds. Returns final worth over starting worth. */
    private static double[] againstTraders(boolean traders, BiConsumer<Exchange, Integer> strategy) {
        double[] multiples = new double[TRADER_RUNS];
        for (int run = 0; run < TRADER_RUNS; run++) {
            Exchange exchange = TestCompanies.exchange(run * 7919L + 13);
            exchange.setTraders(traders, traders);
            exchange.deposit(TRADER, START_EMERALDS);
            long start = exchange.netWorth(TRADER);
            for (int step = 0; step < 15 * STEPS_PER_DAY; step++) {
                exchange.step(step % STEPS_PER_DAY < STEPS_PER_DAY / 2);
            }
            for (int step = 0; step < STEPS_PER_DAY * DAYS; step++) {
                boolean open = step % STEPS_PER_DAY < STEPS_PER_DAY / 2;
                exchange.step(open);
                if (open) {
                    strategy.accept(exchange, step);
                }
            }
            exchange.market().stocks().forEach(stock -> {
                long held = exchange.account(TRADER).shares(stock.company().ticker());
                if (held > 0) {
                    exchange.sell(TRADER, stock.company().ticker(), held);
                }
            });
            multiples[run] = exchange.netWorth(TRADER) / (double) start;
            assertEquals(0, exchange.ledgerMismatch());
        }
        return multiples;
    }

    /** Traders mustn't turn this plan into a printer, or hand it much more than it already earned without them. */
    private static void attack(String name, BiConsumer<Exchange, Integer> strategy) {
        double without = mean(againstTraders(false, strategy));
        double[] with = againstTraders(true, strategy);
        double[] sorted = with.clone();
        Arrays.sort(sorted);
        System.out.printf("attack on %-28s without x%.3f  with x%.3f  p10 x%.3f  median x%.3f  p90 x%.3f%n", name, without, mean(with),
                sorted[TRADER_RUNS / 10], sorted[TRADER_RUNS / 2], sorted[TRADER_RUNS * 9 / 10]);
        assertTrue(mean(with) < 1.2, name + " is a money printer at x" + mean(with));
        assertTrue(mean(with) < without + 0.05, name + " earns too much more because of traders: x" + mean(with) + " against x" + without);
    }

    /** Buys what's just begun to rise, so that the chasers buy after it, then sells to them. */
    private static BiConsumer<Exchange, Integer> rideTheChasers(int lookback, double rise, int holdHours) {
        Map<String, Integer> boughtAt = new HashMap<>();
        return (exchange, step) -> {
            if (step == 0) {
                boughtAt.clear();
            }
            for (Market.Stock stock : exchange.market().stocks()) {
                String ticker = stock.company().ticker();
                long held = exchange.account(TRADER).shares(ticker);
                List<Long> history = stock.history();
                if (held > 0 && step - boughtAt.getOrDefault(ticker, step) >= holdHours) {
                    exchange.sell(TRADER, ticker, held);
                } else if (held == 0 && history.size() > lookback
                        && Math.log((double) history.getLast() / history.get(history.size() - 1 - lookback)) > rise) {
                    long shares = affordable(exchange, ticker) / 3;
                    if (shares > 0 && exchange.buy(TRADER, ticker, shares) == Exchange.Result.OK) {
                        boughtAt.put(ticker, step);
                    }
                }
            }
        };
    }

    /** Buys the moment good news is out, before the believers have read it, and sells once they have. */
    private static BiConsumer<Exchange, Integer> beatTheBelievers(int holdHours) {
        Map<String, Integer> boughtAt = new HashMap<>();
        long[] readTo = {-1};
        return (exchange, step) -> {
            if (step == 0) {
                boughtAt.clear();
                readTo[0] = exchange.market().currentStep();
            }
            long newest = readTo[0];
            for (News news : exchange.market().news()) {
                if (news.step() <= readTo[0]) {
                    continue;
                }
                newest = Math.max(newest, news.step());
                MarketEvent event = TestCompanies.headline(news.id());
                if (event != null && event.ticker() != null && event.magnitude() > 0 && exchange.market().stock(event.ticker()) != null) {
                    long shares = affordable(exchange, event.ticker());
                    if (shares > 0 && exchange.buy(TRADER, event.ticker(), shares) == Exchange.Result.OK) {
                        boughtAt.put(event.ticker(), step);
                    }
                }
            }
            readTo[0] = newest;
            boughtAt.entrySet().removeIf(entry -> {
                if (step - entry.getValue() < holdHours) {
                    return false;
                }
                long held = exchange.account(TRADER).shares(entry.getKey());
                if (held > 0) {
                    exchange.sell(TRADER, entry.getKey(), held);
                }
                return true;
            });
        };
    }

    /** Buys what has fallen far below its recent closes, like the value investors but earlier, and sells it to them on the way back. */
    private static void frontRunValue(Exchange exchange, int step) {
        for (Market.Stock stock : exchange.market().stocks()) {
            String ticker = stock.company().ticker();
            List<Long> daily = stock.daily();
            if (daily.size() < 10) {
                continue;
            }
            double average = daily.subList(daily.size() - 10, daily.size()).stream().mapToDouble(Math::log).average().orElseThrow();
            double gap = average - Math.log(stock.midCents());
            long held = exchange.account(TRADER).shares(ticker);
            if (held == 0 && gap > 0.06) {
                long shares = affordable(exchange, ticker) / 3;
                if (shares > 0) {
                    exchange.buy(TRADER, ticker, shares);
                }
            } else if (held > 0 && gap < 0.01) {
                exchange.sell(TRADER, ticker, held);
            }
        }
    }

    /**
     * Sees exactly what the permabear has shorted, which no player can, and pushes that price up to force it out at its stop
     * loss, then sells into the rise. An upper limit on squeezing it.
     */
    private static void squeezeTheBear(Exchange exchange, int step) {
        Trader bear = exchange.traders().stream().filter(trader -> trader.personality() == Trader.Personality.PERMABEAR).findFirst().orElse(null);
        if (bear == null) {
            return;
        }
        for (Market.Stock stock : exchange.market().stocks()) {
            String ticker = stock.company().ticker();
            long held = exchange.account(TRADER).shares(ticker);
            if (exchange.account(bear.id()).shares(ticker) < 0) {
                long shares = affordable(exchange, ticker);
                if (shares > 0) {
                    exchange.buy(TRADER, ticker, shares);
                }
            } else if (held > 0) {
                exchange.sell(TRADER, ticker, held);
            }
        }
    }

    /** Pushes one stock up as hard as it can, waits for the chasers to pile in, and sells to them. */
    private static BiConsumer<Exchange, Integer> pumpIntoTheChasers(int waitHours) {
        int[] boughtAt = {-1};
        return (exchange, step) -> {
            if (step == 0) {
                boughtAt[0] = -1;
            }
            long held = exchange.account(TRADER).shares("IRON");
            if (held > 0 && step - boughtAt[0] >= waitHours) {
                exchange.sell(TRADER, "IRON", held);
                boughtAt[0] = -1;
            } else if (held == 0 && step % 48 == 0) {
                long shares = affordable(exchange, "IRON");
                if (shares > 0 && exchange.buy(TRADER, "IRON", shares) == Exchange.Result.OK) {
                    boughtAt[0] = step;
                }
            }
        };
    }

    @Test
    void noPersonalityCanBeDrainedForProfit() {
        for (Strategy strategy : Strategy.ALL) {
            Map<String, BiConsumer<Exchange, Integer>> attacks = attacksOn(strategy.personality());
            assertFalse(attacks.isEmpty(), "nothing tries to drain " + strategy.personality());
            attacks.forEach(BalanceTest::attack);
        }
    }

    /** Every attack on a personality. A new strategy fails above until it has one here. */
    private static Map<String, BiConsumer<Exchange, Integer>> attacksOn(Trader.Personality personality) {
        Map<String, BiConsumer<Exchange, Integer>> attacks = new java.util.LinkedHashMap<>();
        switch (personality) {
            case TREND_CHASER -> {
                attacks.put("trend chasers, short ride", rideTheChasers(6, 0.03, 6));
                attacks.put("trend chasers, long ride", rideTheChasers(12, 0.04, 24));
                attacks.put("pump into chasers, 6 hours", pumpIntoTheChasers(6));
                attacks.put("pump into chasers, a day", pumpIntoTheChasers(24));
            }
            case RUMOR_BELIEVER -> {
                attacks.put("rumor believers, a few hours", beatTheBelievers(5));
                attacks.put("rumor believers, a day", beatTheBelievers(24));
            }
            case VALUE_INVESTOR -> attacks.put("value investors", BalanceTest::frontRunValue);
            case PERMABEAR -> attacks.put("permabear, seeing its short", BalanceTest::squeezeTheBear);
        }
        return attacks;
    }

    /** "Light" means this: the market a player sees is about the one they saw before. */
    @Test
    void tradersBarelyChangeTheMarket() {
        int years = 40;
        double[] swing = new double[2];
        double[] crashDays = new double[2];
        long[] headlines = new long[1];
        long busts = 0;
        Map<Trader.Personality, Double> finish = new HashMap<>();
        Map<Trader.Personality, Long> wins = new HashMap<>();
        long weeks = 0;
        int steps = 360 * STEPS_PER_DAY;
        for (int world = 0; world < 2; world++) {
            double squared = 0;
            long count = 0;
            long crashes = 0;
            for (int year = 0; year < years; year++) {
                Exchange exchange = TestCompanies.exchange(year * 104_729L + 3);
                exchange.setTraders(world == 1, world == 1);
                Map<String, Double> dayStart = new HashMap<>();
                long seenHeadline = -1;
                for (int step = 0; step < steps; step++) {
                    exchange.step(step % STEPS_PER_DAY < STEPS_PER_DAY / 2);
                    if (step % STEPS_PER_DAY == 0) {
                        for (Market.Stock stock : exchange.market().stocks()) {
                            String ticker = stock.company().ticker();
                            if (dayStart.containsKey(ticker)) {
                                // In starting shares, so that a split isn't a crash.
                                double adjusted = stock.logPrice + stock.company().splits() * Market.SPLIT_LOG;
                                double move = adjusted - dayStart.get(ticker);
                                squared += move * move;
                                count++;
                                crashes += move < -0.1 ? 1 : 0;
                            }
                            dayStart.put(ticker, stock.logPrice + stock.company().splits() * Market.SPLIT_LOG);
                        }
                    }
                    long newestHeadline = seenHeadline;
                    for (News news : exchange.market().news()) {
                        if (news.step() <= seenHeadline) {
                            continue;
                        }
                        newestHeadline = Math.max(newestHeadline, news.step());
                        if (news.id().startsWith("trader_")) {
                            headlines[0]++;
                        }
                    }
                    seenHeadline = newestHeadline;
                }
                for (Trader trader : exchange.traders()) {
                    busts += trader.record().bankruptcies();
                    wins.merge(trader.personality(), trader.record().employeeOfTheWeek(), Long::sum);
                    finish.merge(trader.personality(), exchange.margin(trader.id()).value() / (double) trader.stakeCents, Double::sum);
                    weeks = Math.max(weeks, trader.record().weeksTraded());
                }
                assertEquals(0, exchange.ledgerMismatch());
            }
            swing[world] = Math.sqrt(squared / count);
            crashDays[world] = crashes / (double) years / TestCompanies.ALL.size();
        }
        System.out.printf("daily swing without %.4f  with %.4f%n", swing[0], swing[1]);
        System.out.printf("crash days per company per year without %.1f  with %.1f%n", crashDays[0], crashDays[1]);
        System.out.printf("trader headlines per week %.2f  bankruptcies per trader per year %.2f%n", headlines[0] / (years * 360.0 / 7), busts / (years * 8.0));
        System.out.printf("trader of the week wins by personality %s  (of %d weeks a year)%n", wins, weeks);
        System.out.printf("years' total multiple by personality %s%n", finish);
        assertTrue(swing[1] < swing[0] * 1.1, "traders shouldn't make the market much wilder: " + swing[1] + " against " + swing[0]);
    }

    /**
     * Over two weeks of an always-on server, a company should end up anywhere but no direction should be built in, and splits
     * should keep the price a player sees within reach of where it started.
     */
    @Test
    void longRunsHaveNoBuiltInDirectionAndPricesStayTradable() {
        int worlds = 60;
        int days = 1000;
        int[] checkDays = {30, 100, 300, 1000};
        Map<String, Map<Integer, List<Double>>> growth = new java.util.TreeMap<>();
        Map<String, Integer> mostSplits = new java.util.TreeMap<>();
        double lowest = Double.MAX_VALUE;
        double highest = 0;
        for (int world = 0; world < worlds; world++) {
            Exchange exchange = TestCompanies.exchange(world * 7919L + 11);
            exchange.setTraders(true, true);
            // Track cumulative value across bankruptcy/relisting cycles so a 0.04x wipeout isn't erased when the stock relists at 1.0x.
            Map<String, Double> cycleFactor = new java.util.HashMap<>();
            Map<String, Double> lastMultiple = new java.util.HashMap<>();
            java.util.Set<String> wasListed = new java.util.HashSet<>();
            for (Market.Stock stock : exchange.market().stocks()) {
                String ticker = stock.company().ticker();
                cycleFactor.put(ticker, 1.0);
                lastMultiple.put(ticker, 1.0);
                wasListed.add(ticker);
            }
            for (int step = 0; step < days * STEPS_PER_DAY; step++) {
                exchange.step(step % STEPS_PER_DAY < STEPS_PER_DAY / 2);
                for (String ticker : cycleFactor.keySet()) {
                    Market.Stock stock = exchange.market().stock(ticker);
                    if (stock != null) {
                        double shown = stock.priceCents() / stock.company().startCents();
                        lowest = Math.min(lowest, shown);
                        highest = Math.max(highest, shown);
                        lastMultiple.put(ticker, stock.priceCents() / stock.company().shareScale() / stock.company().startCents());
                        wasListed.add(ticker);
                    } else if (wasListed.remove(ticker) && exchange.market().isRestructuring(ticker)) {
                        cycleFactor.put(ticker, cycleFactor.get(ticker) * lastMultiple.get(ticker));
                        lastMultiple.put(ticker, 1.0);
                    }
                }
                int day = (step + 1) / STEPS_PER_DAY;
                if ((step + 1) % STEPS_PER_DAY == 0 && java.util.Arrays.stream(checkDays).anyMatch(d -> d == day)) {
                    for (String ticker : cycleFactor.keySet()) {
                        Market.Stock stock = exchange.market().stock(ticker);
                        // What one share bought at the start is worth now, carrying bankruptcy settlements forward on relist.
                        double current = stock == null ? 1.0 : stock.priceCents() / stock.company().shareScale() / stock.company().startCents();
                        double value = cycleFactor.get(ticker) * current;
                        growth.computeIfAbsent(ticker, k -> new java.util.TreeMap<>()).computeIfAbsent(day, k -> new ArrayList<>()).add(value);
                        if (stock != null) {
                            mostSplits.merge(ticker, Math.abs(stock.company().splits()), Math::max);
                        }
                    }
                }
            }
            assertEquals(0, exchange.ledgerMismatch());
        }
        System.out.println("value of one starting share, percentiles 5 / 25 / 50 / 75 / 95");
        for (var company : growth.entrySet()) {
            for (var day : company.getValue().entrySet()) {
                List<Double> values = day.getValue();
                values.sort(null);
                int n = values.size();
                System.out.printf("%s day %4d: %8.3f %8.3f %8.3f %8.3f %9.2f%n", company.getKey(), day.getKey(),
                        values.get(n * 5 / 100), values.get(n / 4), values.get(n / 2), values.get(n * 3 / 4), values.get(n * 95 / 100));
            }
            List<Double> last = company.getValue().get(days);
            double median = last.get(last.size() / 2);
            assertTrue(median > 0.2 && median < 5, company.getKey() + " drifts on its own: median " + median);
        }
        System.out.printf("shown price from %.3f to %.3f of the starting price, most splits either way %s%n", lowest, highest, mostSplits);
        // Splits wait for midnight, and ENDR's news can double its price within a day.
        double edge = Company.SPLIT_RATIO * 3;
        assertTrue(lowest > 1 / edge && highest < edge, "splits keep prices near the start: " + lowest + " to " + highest);
    }

    /**
     * Blindly rebalancing an equal-weight basket can print two ways, even without reading news or running a company.
     * <ul>
     * <li>The bounce: a price that snaps back toward fair value pays whoever buys yesterday's losers every day. Rebalancing
     * monthly can't catch it, since a snap-back is long over by then, and both pay the same for what lasting swings give any
     * rebalancer, so daily against monthly on the same worlds measures only the bounce. Calm stocks have one too, which is
     * why a lively stock's snap-back is no bigger than a calm one's ({@link Market#bounce}).</li>
     * <li>Convexity: a lasting swing raises a stock's average price while its median stays put, so a basket of the liveliest
     * stocks, held or rebalanced monthly, mustn't outpace simply holding everything.</li>
     * </ul>
     * Over a game year with real fees, spread, slippage and traders, and all-market monthly rebalancing too.
     */
    @Test
    void rebalancingLivelyStocksDoesNotPrintEmeralds() {
        int worlds = 48;
        int days = 360;
        long startEmeralds = 1_500;
        int held = days + 1;
        List<String> allTickers = TestCompanies.ALL.stream().map(Company::ticker).toList();
        List<String> lively = TestCompanies.ALL.stream().filter(c -> c.swingWord().equals("lively") || c.swingWord().equals("reckless"))
                .map(Company::ticker).toList();

        double[] allMonthly = simulateRebalanced(worlds, days, startEmeralds, allTickers, 30);
        double[] allHeld = simulateRebalanced(worlds, days, startEmeralds, allTickers, held);
        double[] livelyDaily = simulateRebalanced(worlds, days, startEmeralds, lively, 1);
        double[] livelyMonthly = simulateRebalanced(worlds, days, startEmeralds, lively, 30);
        double[] livelyHeld = simulateRebalanced(worlds, days, startEmeralds, lively, held);

        System.out.printf("lively and reckless: %s%n", lively);
        for (var row : List.of(Map.entry("all, held", allHeld), Map.entry("all, monthly", allMonthly), Map.entry("lively, held", livelyHeld),
                Map.entry("lively, monthly", livelyMonthly), Map.entry("lively, daily", livelyDaily))) {
            System.out.printf(Locale.ROOT, "%-16s over %dd: x%.4f / x%.4f / x%.4f a month (p10 / median / p90)%n", row.getKey(), days,
                    percentileMonthly(row.getValue(), days, 0.1), medianMonthly(row.getValue(), days), percentileMonthly(row.getValue(), days, 0.9));
        }
        double bounce = pairedMonthly(livelyDaily, livelyMonthly, days, 0.5);
        double bounceAhead = aheadShare(livelyDaily, livelyMonthly);
        double heldEdge = pairedMonthly(livelyHeld, allHeld, days, 0.5);
        double monthlyEdge = pairedMonthly(livelyMonthly, allHeld, days, 0.5);
        System.out.printf(Locale.ROOT, "lively daily against lively monthly: x%.4f / x%.4f / x%.4f a month, ahead in %.0f%% of worlds%n",
                pairedMonthly(livelyDaily, livelyMonthly, days, 0.1), bounce, pairedMonthly(livelyDaily, livelyMonthly, days, 0.9), 100 * bounceAhead);
        System.out.printf(Locale.ROOT, "lively held against all held: x%.4f / x%.4f / x%.4f a month, ahead in %.0f%% of worlds%n",
                pairedMonthly(livelyHeld, allHeld, days, 0.1), heldEdge, pairedMonthly(livelyHeld, allHeld, days, 0.9), 100 * aheadShare(livelyHeld, allHeld));
        System.out.printf(Locale.ROOT, "lively monthly against all held: x%.4f / x%.4f / x%.4f a month, ahead in %.0f%% of worlds%n",
                pairedMonthly(livelyMonthly, allHeld, days, 0.1), monthlyEdge, pairedMonthly(livelyMonthly, allHeld, days, 0.9), 100 * aheadShare(livelyMonthly, allHeld));
        assertTrue(medianMonthly(allMonthly, days) < 1.09, "monthly equal-weight rebalancing earns too fast: x" + medianMonthly(allMonthly, days) + "/mo");
        assertTrue(bounce < BOUNCE_EDGE_MOST && bounceAhead < BOUNCE_AHEAD_MOST,
                String.format(Locale.ROOT, "daily rebalancing harvests the lively stocks' bounce: x%.4f a month, ahead in %.0f%% of worlds", bounce, 100 * bounceAhead));
        assertTrue(heldEdge < CONVEXITY_EDGE_MOST, "holding only the lively stocks outpaces holding everything: x" + heldEdge + "/mo");
        assertTrue(monthlyEdge < CONVEXITY_EDGE_MOST, "rebalancing the lively stocks monthly outpaces holding everything: x" + monthlyEdge + "/mo");
    }

    /**
     * Daily rebalancing the lively and reckless stocks against rebalancing them monthly, a month at the median and the share of
     * worlds it's ahead in. With a lively stock's snap-back a calm one's, daily trails monthly on its fees (about 1% a month,
     * ahead in a quarter of worlds); with the whole swing snapping back, it led by 5% a month in every world.
     */
    static final double BOUNCE_EDGE_MOST = 1.01;
    static final double BOUNCE_AHEAD_MOST = 0.6;
    /**
     * Holding or monthly rebalancing only the lively and reckless stocks against holding all of them, a month at the median: about
     * level (up to 1% a month on two seed sets), as before their swing lasted. Lasting swings raise a stock's average but not its
     * median, and this catches that growing into a reason to own only the wildest stocks.
     */
    static final double CONVEXITY_EDGE_MOST = 1.02;

    /** A percentile of how much faster {@code a} grew than {@code b} in the same world, a month. */
    private static double pairedMonthly(double[] a, double[] b, int days, double p) {
        double[] ratios = new double[a.length];
        for (int i = 0; i < a.length; i++) {
            ratios[i] = a[i] / b[i];
        }
        return percentileMonthly(ratios, days, p);
    }

    /** The share of worlds where {@code a} ended ahead of {@code b}. */
    private static double aheadShare(double[] a, double[] b) {
        int ahead = 0;
        for (int i = 0; i < a.length; i++) {
            ahead += a[i] > b[i] ? 1 : 0;
        }
        return ahead / (double) a.length;
    }

    private static double[] simulateRebalanced(int worlds, int days, long startEmeralds, List<String> tickers, int periodDays) {
        double[] multiples = new double[worlds];
        for (int world = 0; world < worlds; world++) {
            Exchange exchange = TestCompanies.exchange(rebalanceSeed(world));
            exchange.setTraders(true, true);
            exchange.deposit(TRADER, startEmeralds);
            double start = exchange.margin(TRADER).value();
            for (int step = 0; step < days * STEPS_PER_DAY; step++) {
                boolean open = step % STEPS_PER_DAY < STEPS_PER_DAY / 2;
                exchange.step(open);
                if (open && step % (periodDays * STEPS_PER_DAY) == 0) {
                    rebalanceEqualWeight(exchange, TRADER, tickers);
                }
            }
            multiples[world] = exchange.margin(TRADER).value() / start;
            assertEquals(0, exchange.ledgerMismatch());
        }
        return multiples;
    }

    /**
     * The world a rebalancing run uses. EMERALDSTREET_FRESH_SEEDS and EMERALDSTREET_REVIEW_SEED switch to the second and third
     * formulas, as in {@code OwnerAgainstHolder}, for checking a conclusion on worlds no tuning has seen.
     */
    private static long rebalanceSeed(int world) {
        String review = System.getenv("EMERALDSTREET_REVIEW_SEED");
        return review != null ? world * 104_729L + Long.parseLong(review)
                : System.getenv("EMERALDSTREET_FRESH_SEEDS") != null ? world * 6151L + 200_003 : world * 7919L + 17;
    }

    private static void rebalanceEqualWeight(Exchange exchange, UUID player, List<String> tickers) {
        List<Market.Stock> active = new ArrayList<>();
        for (String ticker : tickers) {
            Market.Stock stock = exchange.market().stock(ticker);
            if (stock != null) {
                active.add(stock);
            }
        }
        if (active.isEmpty()) {
            return;
        }
        Account account = exchange.account(player);
        long total = account.balance();
        for (Market.Stock stock : active) {
            total += account.shares(stock.company().ticker()) * stock.midCents();
        }
        if (total <= 0) {
            return;
        }
        long target = total / active.size();
        // Sell overweight positions first to free cash, then top up underweight ones.
        for (Market.Stock stock : active) {
            String ticker = stock.company().ticker();
            long held = account.shares(ticker);
            long value = held * stock.midCents();
            if (value > target + stock.midCents()) {
                long sell = Math.min(held, (value - target) / stock.midCents());
                if (sell > 0) {
                    exchange.sell(player, ticker, Math.min(sell, Exchange.MAX_ORDER_SHARES));
                }
            }
        }
        for (Market.Stock stock : active) {
            String ticker = stock.company().ticker();
            long held = account.shares(ticker);
            long value = held * stock.midCents();
            if (value + stock.midCents() < target) {
                long need = (target - value) / stock.midCents();
                long affordable = account.balance() * 9 / 10 / stock.midCents();
                long buy = Math.min(need, affordable);
                if (buy > 0) {
                    RegimeTiming.buyWhatFits(exchange, player, ticker, buy);
                }
            }
        }
    }

    private static double medianMonthly(double[] multiples, int days) {
        return percentileMonthly(multiples, days, 0.5);
    }

    private static double percentileMonthly(double[] multiples, int days, double p) {
        double[] sorted = multiples.clone();
        Arrays.sort(sorted);
        double mult = sorted[Math.min(sorted.length - 1, (int) (sorted.length * p))];
        return Math.pow(Math.max(mult, 1e-9), 30.0 / days);
    }
}
