package com.github.poitchin.emeraldstreet.market;

import java.util.List;
import java.util.SplittableRandom;

/**
 * How one personality trades. Each reads only what a player can see, and turns it into {@link Trader.Plan}s: what the trader wants
 * to hold. {@link TraderDesk} then moves its holdings toward them under the same caps for everyone.
 *
 * <p>Every strategy is in {@link #ALL}, and {@code BalanceTest.noPersonalityCanBeDrainedForProfit} attacks each one, so a new one
 * needs an attack there before it ships.
 */
interface Strategy {
    /** Every strategy, one for each personality. */
    List<Strategy> ALL = List.of(new TrendChaser(), new RumorBeliever(), new ValueInvestor(), new Permabear());

    Trader.Personality personality();

    /**
     * Updates the trader's plans for this hour.
     *
     * @param tradable the stocks it may trade, never empty
     * @param capital  what it may trade with, in cents
     */
    void decide(Trader trader, Market market, List<Market.Stock> tradable, double capital, long now, SplittableRandom random);

    static Strategy of(Trader.Personality personality) {
        for (Strategy strategy : ALL) {
            if (strategy.personality() == personality) {
                return strategy;
            }
        }
        throw new IllegalStateException("No strategy for " + personality);
    }

    /** Buys what just went up. */
    final class TrendChaser implements Strategy {
        @Override
        public Trader.Personality personality() {
            return Trader.Personality.TREND_CHASER;
        }

        @Override
        public void decide(Trader trader, Market market, List<Market.Stock> tradable, double capital, long now, SplittableRandom random) {
            for (Market.Stock stock : tradable) {
                List<Long> history = stock.history();
                if (history.size() <= trader.lookback) {
                    continue;
                }
                String ticker = stock.company().ticker();
                double move = Math.log((double) history.getLast() / history.get(history.size() - 1 - trader.lookback));
                Trader.Plan plan = trader.plans.get(ticker);
                if (plan == null && move > trader.threshold) {
                    trader.plans.put(ticker, new Trader.Plan(capital * trader.positionShare, now, stock.logPrice));
                } else if (plan != null && (now - plan.opened() > trader.hold || move < -trader.threshold / 2)) {
                    trader.plans.remove(ticker);
                }
            }
        }
    }

    /**
     * Trades on every headline a few hours late, including the fake ones, which look the same to everybody. A story's opening and its
     * ending are headlines like any other, read by their direction; one that points nowhere, such as an opening that only says something
     * is going on, gives it nothing to do.
     */
    final class RumorBeliever implements Strategy {
        /** Hours a headline can sit unread before someone who noticed it acts. */
        private static final int MAX_READING_DELAY = 5;

        @Override
        public Trader.Personality personality() {
            return Trader.Personality.RUMOR_BELIEVER;
        }

        @Override
        public void decide(Trader trader, Market market, List<Market.Stock> tradable, double capital, long now, SplittableRandom random) {
            for (News news : market.news()) {
                MarketEvent event = market.event(news.id());
                if (event == null || news.direction() == 0) {
                    continue;
                }
                SplittableRandom reading = new SplittableRandom(trader.id().getLeastSignificantBits() + news.step() * 1_000_003L + news.id().hashCode());
                boolean noticed = reading.nextDouble() < trader.attention;
                long readAt = news.step() + reading.nextInt(MAX_READING_DELAY);
                if (!noticed || readAt <= trader.readTo || readAt > now) {
                    continue;
                }
                double target = news.direction() > 0 ? capital * trader.positionShare : -capital * trader.positionShare / 2;
                String ticker = market.tickerOf(news);
                if (!ticker.isEmpty()) {
                    for (Market.Stock stock : tradable) {
                        if (stock.company().ticker().equals(ticker)) {
                            trader.plans.put(ticker, new Trader.Plan(target, now, stock.logPrice));
                        }
                    }
                } else {
                    for (int pick = 0; pick < 2; pick++) {
                        Market.Stock stock = tradable.get(reading.nextInt(tradable.size()));
                        trader.plans.put(stock.company().ticker(), new Trader.Plan(target, now, stock.logPrice));
                    }
                }
            }
            trader.readTo = now;
            trader.plans.values().removeIf(plan -> now - plan.opened() > trader.hold);
        }
    }

    /** Slowly buys what's cheap against its own recent closing prices, and shorts what's dear. It only ever reads the chart. */
    final class ValueInvestor implements Strategy {
        private static final double INTEREST = 0.25;

        @Override
        public Trader.Personality personality() {
            return Trader.Personality.VALUE_INVESTOR;
        }

        @Override
        public void decide(Trader trader, Market market, List<Market.Stock> tradable, double capital, long now, SplittableRandom random) {
            if (random.nextDouble() >= INTEREST) {
                return;
            }
            int days = Math.max(2, trader.lookback * 10 / Market.STEPS_PER_DAY);
            for (Market.Stock stock : tradable) {
                List<Long> daily = stock.daily();
                if (daily.size() < days) {
                    continue;
                }
                double average = daily.subList(daily.size() - days, daily.size()).stream().mapToDouble(Math::log).average().orElseThrow();
                double gap = average - stock.logPrice;
                String ticker = stock.company().ticker();
                if (Math.abs(gap) > trader.valueMargin) {
                    trader.plans.put(ticker, new Trader.Plan(Math.signum(gap) * capital * Math.min(trader.positionShare, Math.abs(gap) * 1.5), now, stock.logPrice));
                } else if (Math.abs(gap) < trader.valueMargin / 3) {
                    trader.plans.remove(ticker);
                }
            }
        }
    }

    /** Always expects the worst of something, until it's right or can't afford to be wrong any longer. */
    final class Permabear implements Strategy {
        private static final double INTEREST = 0.05;
        private static final double TAKE_PROFIT = -0.12;
        private static final double STOP_LOSS = 0.18;

        @Override
        public Trader.Personality personality() {
            return Trader.Personality.PERMABEAR;
        }

        @Override
        public void decide(Trader trader, Market market, List<Market.Stock> tradable, double capital, long now, SplittableRandom random) {
            boolean closed = trader.plans.entrySet().removeIf(entry -> {
                Market.Stock stock = tradable.stream().filter(candidate -> candidate.company().ticker().equals(entry.getKey())).findFirst().orElse(null);
                if (stock == null) {
                    return true;
                }
                double move = stock.logPrice - entry.getValue().entryLog();
                return move < TAKE_PROFIT || move > STOP_LOSS;
            });
            if (closed) {
                trader.cooldownUntil = now + random.nextInt(Market.STEPS_PER_DAY, 4 * Market.STEPS_PER_DAY);
            }
            if (trader.plans.isEmpty() && now >= trader.cooldownUntil && random.nextDouble() < INTEREST) {
                Market.Stock stock = tradable.get(random.nextInt(tradable.size()));
                trader.plans.put(stock.company().ticker(), new Trader.Plan(-capital * trader.positionShare, now, stock.logPrice));
            }
        }
    }
}
