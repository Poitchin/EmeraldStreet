package com.github.poitchin.emeraldstreet.market;

import java.util.UUID;

/**
 * A holder of everything that moves to cash when a bear market is announced and back in when it ends, against one that just holds.
 * Both spread their orders over {@link #SPREAD} open hours, so a large account doesn't trade in one go. Shared by
 * {@code BalanceTest}, which guards the edge, and {@code LongRunReview}, which prints it at several sizes.
 */
final class RegimeTiming {
    static final int DAY = Market.STEPS_PER_DAY;
    static final int SPREAD = 12;

    private RegimeTiming() {
    }

    /** Each world's final worth over its starting worth, holding in {@code [0]} and moving with the regimes in {@code [1]}. */
    static double[][] run(int worlds, int days, long startEmeralds) {
        double[][] multiples = new double[2][worlds];
        for (int strategy = 0; strategy < 2; strategy++) {
            for (int w = 0; w < worlds; w++) {
                multiples[strategy][w] = runOne(w * 7919L + 13, days, startEmeralds, strategy == 1);
            }
        }
        return multiples;
    }

    /** The mean of each world's log edge of moving with the regimes over holding, and its standard error. */
    static double[] meanLogEdge(double[][] multiples) {
        int worlds = multiples[0].length;
        double sum = 0;
        double sumSq = 0;
        for (int w = 0; w < worlds; w++) {
            double edge = Math.log(multiples[1][w] / multiples[0][w]);
            sum += edge;
            sumSq += edge * edge;
        }
        double mean = sum / worlds;
        return new double[] {mean, Math.sqrt((sumSq / worlds - mean * mean) / (worlds - 1))};
    }

    private static double runOne(long seed, int days, long startEmeralds, boolean timed) {
        UUID player = new UUID(9, 9);
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.deposit(player, startEmeralds);
        double start = exchange.margin(player).value();
        boolean bear = false;
        int slicesLeft = 0;
        long readTo = -1;
        for (int step = 0; step < DAY * days; step++) {
            boolean open = step % DAY < DAY / 2;
            exchange.step(open);
            if (!open) {
                continue;
            }
            if (timed) {
                long newest = readTo;
                for (News news : exchange.market().news()) {
                    if (news.step() <= readTo) {
                        continue;
                    }
                    newest = Math.max(newest, news.step());
                    if (news.id().startsWith("regime_")) {
                        boolean nowBear = news.id().equals("regime_bear");
                        if (nowBear != bear) {
                            bear = nowBear;
                            slicesLeft = SPREAD;
                        }
                    }
                }
                readTo = newest;
                if (bear) {
                    if (slicesLeft > 0) {
                        Account account = exchange.account(player);
                        for (Company company : TestCompanies.ALL) {
                            long held = account.shares(company.ticker());
                            long sell = slicesLeft == 1 ? held : held / slicesLeft;
                            if (sell > 0) {
                                exchange.sell(player, company.ticker(), Math.min(sell, Exchange.MAX_ORDER_SHARES));
                            }
                        }
                        slicesLeft--;
                    }
                    continue;
                }
                if (slicesLeft > 0) {
                    buyEverything(exchange, player, slicesLeft);
                    slicesLeft--;
                    continue;
                }
            }
            holdEverythingSpread(exchange, player, step);
        }
        return exchange.margin(player).value() / start;
    }

    /** Puts its cash into everything a slice at a time over the first open hours of each week, so dividends are reinvested. */
    static void holdEverythingSpread(Exchange exchange, UUID player, int step) {
        int hourOfWeek = step % (7 * DAY);
        int openHour = hourOfWeek / DAY * (DAY / 2) + hourOfWeek % DAY;
        if (hourOfWeek % DAY >= DAY / 2 || openHour >= SPREAD) {
            return;
        }
        buyEverything(exchange, player, SPREAD - openHour);
    }

    /** Spends a share of its cash, one over the slices left, evenly on every company. */
    private static void buyEverything(Exchange exchange, UUID player, int slicesLeft) {
        long each = exchange.account(player).balance() / slicesLeft * 9 / 10 / TestCompanies.ALL.size();
        for (Company company : TestCompanies.ALL) {
            Market.Stock stock = exchange.market().stock(company.ticker());
            if (stock != null) {
                buyWhatFits(exchange, player, company.ticker(), each / stock.midCents());
            }
        }
    }

    /** Buys up to this many shares, halving the order until the cash covers the price it moves to, as a player reading the quote would. */
    static boolean buyWhatFits(Exchange exchange, UUID player, String ticker, long shares) {
        for (long n = Math.min(shares, Exchange.MAX_ORDER_SHARES); n > 0; n /= 2) {
            Exchange.Result result = exchange.buy(player, ticker, n);
            if (result != Exchange.Result.INSUFFICIENT_FUNDS) {
                return result == Exchange.Result.OK;
            }
        }
        return false;
    }
}
