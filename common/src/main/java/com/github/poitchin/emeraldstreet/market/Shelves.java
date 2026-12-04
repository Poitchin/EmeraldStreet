package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.SplittableRandom;

/**
 * What a trading post stocks, which the owner picks. Staples sell the same in any market, and luxuries sell far better in a bull
 * market and far worse in a bear one. Nobody knows a market has turned until analysts confirm it two days later, in the news
 * everyone reads, so the edge comes from restocking on that news, or sooner for an owner who reads the stock prices. An owner who
 * never chooses sells staples, and a choice stands until it's changed.
 *
 * <p>Picked blind, each kind of goods earns about the same over the years, and staples a little less, because safety costs
 * something. Measured by {@code ShelvesTest} on 8 worlds of a year, with every raise granted, a full trading post earns 9.3% to
 * 10.1% of capital a month on any goods kept blind, and 14.3% for an owner who stocks luxuries once a bull market is confirmed and
 * staples otherwise. An earlier rebalance first raised every choice alike, which let an owner who never chose do as well as
 * a holder, so luxuries and general goods now follow the market much harder and the type earns less per skill: the news carries
 * the earnings.
 *
 * <p>A manager reads the shoppers, not the news, so their advice can come before the analysts. They misjudge by less the more
 * skilled they are, and their misjudgement lasts a while, so the advice doesn't flicker from day to day.
 */
public final class Shelves implements Decision {
    public static final Kind<Shelves> KIND = new Kind<>("shelves", Shelves.class, Codec.lazyInitialized(() -> Shelves.CODEC), Shelves::new,
            streams -> new Shelves(), false);
    /** The company's stream the manager's misreading is drawn from. */
    private static final long SHELVES_ADVICE_STREAM = 9;

    public enum Goods {
        STAPLES(1.0, 0.25),
        GENERAL(0.97, 2.5),
        LUXURIES(0.80, 8);

        final double mean;
        final double beta;

        /**
         * @param mean what they sell for in a calm market, as a share of the workers' usual earnings
         * @param beta how far a bull or bear market moves sales, against the trend a plain trading post used to follow
         */
        Goods(double mean, double beta) {
            this.mean = mean;
            this.beta = beta;
        }

        static final Codec<Goods> CODEC = SavedCodecs.keyed(values(), Goods::id, STAPLES);

        public String id() {
            return SavedCodecs.lowerCase(this);
        }

        /** The goods with this ID, or null. */
        public static Goods byId(String id) {
            return SavedCodecs.find(values(), Goods::id, id).orElse(null);
        }

        /** What they sell for given the market's trend, as a share of the workers' usual earnings. */
        double sales(double scaledTrend) {
            return mean * Math.max(0, 1 + beta * scaledTrend);
        }
    }

    /** How far a manager of usual skill misreads the market, in the same units as {@link PlayerCompany#TREND_SCALE} makes of it. */
    static final double ADVICE_NOISE = 0.08;
    /** How much of a manager's misjudgement is still there the next day. */
    static final double MISREAD_PERSISTENCE = 0.8;

    static final Codec<Shelves> CODEC = RecordCodecBuilder.create(i -> i.group(
            Goods.CODEC.fieldOf("goods").forGetter(s -> s.goods),
            Codec.DOUBLE.optionalFieldOf("misread", 0.0).forGetter(s -> s.misread),
            Advice.CODEC.optionalFieldOf("advice", Advice.NONE).forGetter(s -> s.advice)
    ).apply(i, (goods, misread, advice) -> {
        Shelves shelves = new Shelves();
        shelves.goods = goods;
        shelves.misread = misread;
        shelves.advice = advice.choice() < Goods.values().length ? advice : Advice.NONE;
        return shelves;
    }));

    private Goods goods = Goods.STAPLES;
    /** The manager's current misjudgement of the market, before skill. Hidden from clients. */
    private double misread;
    private Advice advice = Advice.NONE;

    public Goods goods() {
        return goods;
    }

    /** The manager's advice, whose choice is a {@link Goods}'s ordinal. */
    public Advice advice() {
        return advice;
    }

    @Override
    public Kind<Shelves> kind() {
        return KIND;
    }

    /** The goods on the shelves take the place of the type's single way of following the market. */
    @Override
    public double trend(BusinessType type, double marketTrend) {
        return sales(marketTrend);
    }

    /** Transient weekly advice lean sampled on payday, for {@link PlayerCompany.AdviceRecord}. */
    private AdviceLean adviceToday = AdviceLean.NONE;

    @Override
    public AdviceLean adviceToday() {
        return adviceToday;
    }

    /** The manager's view, every day, from their own stream so that having one changes nothing else. */
    @Override
    public void endDay(Workday day) {
        adviceToday = AdviceLean.NONE;
        consult(day.manager(), day.marketTrend(), day.doingWell(), day.stream(SHELVES_ADVICE_STREAM));
        if (day.payday() && day.manager() != null && advice.given()) {
            Goods advised = Goods.values()[Math.clamp(advice.choice(), 0, Goods.values().length - 1)];
            adviceToday = advised == Goods.LUXURIES ? AdviceLean.BOLD
                    : advised == Goods.STAPLES ? AdviceLean.CAUTIOUS : AdviceLean.NEUTRAL;
        }
    }

    @Override
    public void applyAdvice() {
        if (advice.given() && advice.choice() >= 0 && advice.choice() < Goods.values().length) {
            stock(Goods.values()[advice.choice()]);
        }
    }

    @Override
    public Exchange.Result answer(Choice choice) {
        if (choice instanceof Stock stock) {
            Goods goods = Goods.byId(stock.goods());
            if (goods == null) {
                return Exchange.Result.UNKNOWN_GOODS;
            }
            stock(goods);
            return Exchange.Result.OK;
        }
        return choice.unanswered();
    }

    /** Sets what the trading post stocks, from tomorrow's trading. Sales depend only on the market, which no plan can change. */
    public record Stock(String goods) implements Choice {
        @Override
        public Exchange.Result unanswered() {
            return Exchange.Result.NO_SHELVES;
        }
    }

    void stock(Goods goods) {
        this.goods = goods;
    }

    /** A day's sales as a share of the workers' usual earnings, given the drift of the market. */
    double sales(double marketTrend) {
        return goods.sales(marketTrend * PlayerCompany.TREND_SCALE);
    }

    /** The manager's view of what to stock, after the day's trading. Nothing is drawn from a stream that sets earnings. */
    void consult(Staff manager, double marketTrend, boolean doingWell, SplittableRandom random) {
        if (manager == null) {
            advice = Advice.NONE;
            return;
        }
        misread = DecisionMath.persistentStep(misread, MISREAD_PERSISTENCE, 1, random);
        double seen = marketTrend * PlayerCompany.TREND_SCALE + manager.traits().shelves().on(doingWell)
                + ADVICE_NOISE * Advice.noise(manager) * misread;
        Goods best = Goods.STAPLES;
        for (Goods candidate : Goods.values()) {
            if (candidate.sales(seen) > best.sales(seen)) {
                best = candidate;
            }
        }
        advice = advice.update(manager, best.ordinal(), random);
    }
}
