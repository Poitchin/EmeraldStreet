package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * A farmers' co-op's fields, where the owner picks the crop. A season is a week: the workers' usual earnings grow in the field
 * every day, and the harvest comes in on payday and sells at that day's price for the crop. The fields lie bare until the next
 * day, which gives the owner a day to read the new prices, and then the crop the owner chose goes in, insured or not. An owner
 * who never chooses grows wheat, which barely varies, and a choice stands until it's changed.
 *
 * <p>Each crop's price wanders and tends to stay where it was, and the owner sees it in words only, so the edge comes from
 * reading the market: planting what has been selling well. Picked blind, each crop earns about the same, and wheat a little
 * less, because safety costs something. Any crop can be ruined by blight, and nether wart most often. Insurance pays most of a
 * blighted harvest for a fee a little above what it pays on average. Measured by {@code HarvestTest} on 8 worlds of a year, with
 * every raise granted, a full co-op earns 6.6% of capital a month growing wheat, 5.2% to 7.3% on another crop planted blind,
 * and 12.9% by planting whichever crop's price word looks best. An earlier rebalance first raised every choice alike, which
 * let an owner who never chose do as well as a holder, so the prices now wander further and every crop sells for less at a usual
 * price: the reading carries the earnings.
 */
public final class Harvest implements Decision {
    public static final Kind<Harvest> KIND = new Kind<>("harvest", Harvest.class, Codec.lazyInitialized(() -> Harvest.CODEC), Harvest::new,
            streams -> new Harvest(), false);
    /** The company's stream each season's prices and blight are drawn from. */
    private static final long CROP_STREAM = 6;

    public enum Crop {
        WHEAT(0.80, 0.04, 0.01),
        PUMPKINS(0.88, 0.8, 0.03),
        MELONS(0.88, 0.8, 0.03),
        NETHER_WART(1.02, 0.6, 0.15);

        final double mean;
        final double spread;
        final double blight;

        /**
         * @param mean   what a harvest sells for at a usual price, as a share of the workers' usual earnings
         * @param spread how far the price wanders, as the standard deviation of its log
         * @param blight chance a season's harvest is ruined
         */
        Crop(double mean, double spread, double blight) {
            this.mean = mean;
            this.spread = spread;
            this.blight = blight;
        }

        static final Codec<Crop> CODEC = SavedCodecs.keyed(values(), Crop::id, WHEAT);

        public String id() {
            return SavedCodecs.lowerCase(this);
        }

        /** The crop with this ID, or null. */
        public static Crop byId(String id) {
            return SavedCodecs.find(values(), Crop::id, id).orElse(null);
        }
    }

    public static final int SEASON_DAYS = PlayerCompany.PAYDAY_INTERVAL;
    /** How much of a price's distance from usual is still there next season. */
    static final double PERSISTENCE = 0.6;
    /** How many words there are for a price, from a glut to scarce. */
    public static final int PRICE_TIERS = 5;
    /** Where each word for a price starts, in standard deviations from usual. */
    private static final double[] TIER_EDGES = {-0.9, -0.3, 0.3, 0.9};
    /** Share of a blighted harvest that insurance pays, at the crop's usual price. */
    static final double INSURED_SHARE = 0.8;
    /** What insurance costs against what it pays on average. */
    static final double INSURANCE_LOADING = 1.15;

    static final Codec<Harvest> CODEC = RecordCodecBuilder.create(i -> i.group(
            Crop.CODEC.fieldOf("planted").forGetter(h -> h.planted),
            Codec.BOOL.optionalFieldOf("insured", false).forGetter(h -> h.insured),
            Crop.CODEC.fieldOf("next").forGetter(h -> h.next),
            Codec.BOOL.optionalFieldOf("insure_next", false).forGetter(h -> h.insureNext),
            Codec.LONG.optionalFieldOf("field", 0L).forGetter(h -> h.field),
            Codec.BOOL.optionalFieldOf("fallow", false).forGetter(h -> h.fallow),
            Codec.DOUBLE.listOf().optionalFieldOf("prices", List.of()).forGetter(h -> {
                List<Double> prices = new ArrayList<>();
                for (double price : h.prices) {
                    prices.add(price);
                }
                return prices;
            })
    ).apply(i, (planted, insured, next, insureNext, field, fallow, prices) -> {
        Harvest harvest = new Harvest();
        harvest.planted = planted;
        harvest.insured = insured;
        harvest.next = next;
        harvest.insureNext = insureNext;
        harvest.field = field;
        harvest.fallow = fallow;
        for (int crop = 0; crop < Math.min(prices.size(), harvest.prices.length); crop++) {
            harvest.prices[crop] = prices.get(crop);
        }
        return harvest;
    }));

    /** What's in the ground this season. */
    private Crop planted = Crop.WHEAT;
    private boolean insured;
    /** What the owner wants planted next season. */
    private Crop next = Crop.WHEAT;
    private boolean insureNext;
    /** What the season's work is worth at the planted crop's usual price, before it's sold. */
    private long field;
    /** Between the harvest and the next day, when the owner's choice is planted. */
    private boolean fallow;
    /** The log of each crop's last price against usual, in the order of {@link Crop}. Hidden from clients. */
    private final double[] prices = new double[Crop.values().length];

    /** What today's harvest did, for {@link #notices}. Not saved. */
    private Outcome today = Outcome.NOTHING;

    public Crop planted() {
        return planted;
    }

    public boolean insured() {
        return insured;
    }

    public Crop next() {
        return next;
    }

    public boolean insureNext() {
        return insureNext;
    }

    /** Whether the harvest is in and nothing is planted yet, which is the owner's last chance to choose. */
    public boolean fallow() {
        return fallow;
    }

    /** The season's work so far, before the price and the weather have their say. */
    public long fieldCents() {
        return field;
    }

    @Override
    public Kind<Harvest> kind() {
        return KIND;
    }

    /** A day's work grows in the field, and the week's harvest sells on payday at whatever the crop fetches. */
    @Override
    public Takings takings(Workday day, SplittableRandom earnings) {
        grow(day.usual() * Staff.logNormal(earnings, day.type().noise()));
        today = day.payday() ? reap(day.stream(CROP_STREAM)) : Outcome.NOTHING;
        return new Takings(today.earned(), today.fee(), false);
    }

    @Override
    public List<Notice> notices(String company, long earned, long losses, long capitalCents) {
        if (today.blighted()) {
            return List.of(today.insured() ? new Notice("crop_blight_insured", List.of(company, Money.format(earned)))
                    : new Notice("crop_blight", List.of(company)));
        } else if (today.harvested()) {
            return List.of(new Notice("crop_harvest", List.of(company, Money.format(earned))));
        }
        return List.of();
    }

    @Override
    public Exchange.Result answer(Choice choice) {
        if (choice instanceof Plan plan) {
            Crop crop = Crop.byId(plan.crop());
            if (crop == null) {
                return Exchange.Result.UNKNOWN_CROP;
            }
            plan(crop, plan.insure());
            return Exchange.Result.OK;
        }
        return choice.unanswered();
    }

    /**
     * Sets what the co-op plants next season and whether it's insured. The crop in the ground stays until the harvest, and nothing
     * about the harvest is drawn before then, so changing plans can't reveal anything.
     */
    public record Plan(String crop, boolean insure) implements Choice {
        @Override
        public Exchange.Result unanswered() {
            return Exchange.Result.NO_CROPS;
        }
    }

    void plan(Crop crop, boolean insure) {
        next = crop;
        insureNext = insure;
    }

    /** How a crop has been selling, from 0 (a glut) to {@link #PRICE_TIERS} - 1 (scarce). This is all a client learns of a price. */
    public int priceTier(Crop crop) {
        return DecisionMath.tier(prices[crop.ordinal()] / crop.spread, TIER_EDGES);
    }

    /** One day's work in the field, worth {@code earnings} at the crop's usual price. The day after a harvest plants first. */
    void grow(double earnings) {
        if (fallow) {
            planted = next;
            insured = insureNext;
            fallow = false;
        }
        field += Math.round(earnings * planted.mean);
    }

    /**
     * What a harvest did.
     *
     * @param earned   what the crop sold for, or what insurance paid
     * @param fee      the insurance premium, which vanishes
     * @param crop     what was harvested
     * @param blighted whether blight ruined it
     */
    record Outcome(long earned, long fee, Crop crop, boolean blighted, boolean insured) {
        static final Outcome NOTHING = new Outcome(0, 0, Crop.WHEAT, false, false);

        boolean harvested() {
            return earned > 0 || blighted;
        }
    }

    /**
     * Brings in the harvest: every crop's price moves, and the planted crop sells at its new price unless blight takes it. The
     * fields lie fallow until the next day's {@link #grow}. Everything is drawn from {@code random} in the same order whatever was planted, so the choice can't
     * change any price.
     */
    Outcome reap(SplittableRandom random) {
        for (Crop crop : Crop.values()) {
            prices[crop.ordinal()] = DecisionMath.persistentStep(prices[crop.ordinal()], PERSISTENCE, crop.spread, random);
        }
        boolean blighted = random.nextDouble() < planted.blight;
        Outcome outcome = Outcome.NOTHING;
        if (field > 0) {
            long earned = blighted
                    ? insured ? Math.round(field * INSURED_SHARE) : 0
                    : Math.round(field * Math.exp(prices[planted.ordinal()] - planted.spread * planted.spread / 2));
            long fee = insured ? Math.round(field * INSURED_SHARE * planted.blight * INSURANCE_LOADING) : 0;
            outcome = new Outcome(earned, fee, planted, blighted, insured);
        }
        field = 0;
        fallow = true;
        return outcome;
    }
}
