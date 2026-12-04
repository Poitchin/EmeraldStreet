package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;

/**
 * A quarry's depth and safety, which the owner sets. Deeper rock is richer, and a cave-in there is likelier and costs more of
 * the capital. How sound the rock is changes every week, and the owner learns it in words from a survey on payday, so the edge
 * comes from going deep while the rock holds and coming back up when it groans. An owner who never chooses digs shallow and
 * pays for inspections.
 *
 * <p>Inspections halve the chance of a cave-in, and each day's costs half of what a cave-in at that depth costs on average,
 * so over the weeks they save about what they cost: they pay when the rock is bad and waste money when it's sound. A cave-in
 * nobody inspected for also makes the news. Blind, every depth earns about the same, because the extra ore deeper down is
 * what its cave-ins cost on average. A cave-in's cost is a share of the capital, so it must rise with the type's earnings, or
 * going deep would always pay. Measured by {@code DigTest} on 8 worlds of a year, with every raise granted, a full quarry earns
 * 8.7% to 9.4% of capital a month for any depth and inspection kept fixed, and 16.3% for an owner who follows the surveys.
 * An earlier rebalance first raised every plan alike, which let an owner who never chose do as well as a holder, so the
 * rock's soundness now wanders further and the type earns less per skill, with cave-ins costing less to match: the surveys carry
 * the earnings. A wider spread than 1.5 made cave-ins too rare and too costly for the surveys to help.
 */
public final class Dig implements Decision {
    public static final Kind<Dig> KIND = new Kind<>("dig", Dig.class, Codec.lazyInitialized(() -> Dig.CODEC), Dig::new, streams -> new Dig(), false);
    /** The company's streams for cave-ins, surveys and the manager's advice. */
    private static final long DIG_STREAM = 7;
    private static final long SURVEY_STREAM = 8;
    private static final long DIG_ADVICE_STREAM = 12;

    public enum Depth {
        SHALLOW(0.9, 1.0 / 300, 0.0384),
        DEEP(1.1, 1.0 / 31, 0.064),
        DEEPEST(1.3, 1.0 / 25, 0.1024);

        final double ore;
        final double danger;
        final double caveInCost;

        /**
         * @param ore        what a day's work earns, as a share of the workers' usual earnings
         * @param danger     chance a day of a cave-in, on rock of average soundness and without inspections
         * @param caveInCost share of the capital a cave-in costs
         */
        Depth(double ore, double danger, double caveInCost) {
            this.ore = ore;
            this.danger = danger;
            this.caveInCost = caveInCost;
        }

        static final Codec<Depth> CODEC = SavedCodecs.keyed(values(), Depth::id, SHALLOW);

        public String id() {
            return SavedCodecs.lowerCase(this);
        }

        /** The depth with this ID, or null. */
        public static Depth byId(String id) {
            return SavedCodecs.find(values(), Depth::id, id).orElse(null);
        }
    }

    /** How far the rock's soundness wanders, as the standard deviation of the log of how much it multiplies the danger. */
    static final double SPREAD = 1.5;
    /** How much of the rock's distance from average is still there at the next survey. */
    static final double PERSISTENCE = 0.6;
    /** How many words a survey has, from sound to groaning. */
    public static final int ROCK_TIERS = 5;
    /** Where each word starts, in standard deviations of danger from average. */
    private static final double[] TIER_EDGES = {-0.9, -0.3, 0.3, 0.9};
    /** What inspections leave of the chance of a cave-in. */
    static final double INSPECTED_SHARE = 0.5;
    /** How far a manager of usual skill misjudges the rock, in the same units as {@link #SPREAD}. */
    static final double ADVICE_NOISE = 0.5;

    static final Codec<Dig> CODEC = RecordCodecBuilder.create(i -> i.group(
            Depth.CODEC.fieldOf("depth").forGetter(d -> d.depth),
            Codec.BOOL.optionalFieldOf("inspect", true).forGetter(d -> d.inspect),
            Codec.DOUBLE.optionalFieldOf("rock", 0.0).forGetter(d -> d.rock),
            Advice.CODEC.optionalFieldOf("advice", Advice.NONE).forGetter(d -> d.advice)
    ).apply(i, (depth, inspect, rock, advice) -> {
        Dig dig = new Dig();
        dig.depth = depth;
        dig.inspect = inspect;
        dig.rock = rock;
        dig.advice = advice.choice() < 2 * Depth.values().length ? advice : Advice.NONE;
        return dig;
    }));

    private Depth depth = Depth.SHALLOW;
    private boolean inspect = true;
    /** The log of how much the rock multiplies the danger, from the last survey. Hidden from clients. */
    private double rock;
    private Advice advice = Advice.NONE;
    /** What today underground did, and whether the survey's word changed, for {@link #notices}. Not saved. */
    private Outcome today = Outcome.NOTHING;
    private boolean surveyed;

    public Depth depth() {
        return depth;
    }

    public boolean inspecting() {
        return inspect;
    }

    /** The manager's advice at the last survey, whose choice is read by {@link #advisedDepth} and {@link #advisedInspect}. */
    public Advice advice() {
        return advice;
    }

    public static Depth advisedDepth(int choice) {
        return Depth.values()[Math.clamp(choice / 2, 0, Depth.values().length - 1)];
    }

    public static boolean advisedInspect(int choice) {
        return choice % 2 == 1;
    }

    @Override
    public Kind<Dig> kind() {
        return KIND;
    }

    /** Deeper rock is richer, and its cave-ins take the place of the type's disasters. Without workers nobody goes down. */
    @Override
    public Takings takings(Workday day, SplittableRandom earnings) {
        long revenue = Decision.super.takings(day, earnings).revenue();
        if (day.workers() == 0) {
            today = Outcome.NOTHING;
            return new Takings(revenue, 0, false);
        }
        today = work(day.stream(DIG_STREAM), day.capitalCents());
        return new Takings(Math.round(revenue * today.ore()), today.fee() + today.caveIn(), today.collapsed());
    }

    @Override
    public boolean replacesDisasters() {
        return true;
    }

    /** Transient advice lean issued at payday survey, for {@link PlayerCompany.AdviceRecord}. */
    private AdviceLean adviceToday = AdviceLean.NONE;

    @Override
    public AdviceLean adviceToday() {
        return adviceToday;
    }

    /** Payday's survey, then the manager's view of it, from their own stream so that having one changes nothing else. */
    @Override
    public void endDay(Workday day) {
        adviceToday = AdviceLean.NONE;
        surveyed = day.payday() && survey(day.stream(SURVEY_STREAM));
        if (day.payday()) {
            consult(day.manager(), day.usual(), day.capitalCents(), day.doingWell(), day.stream(DIG_ADVICE_STREAM));
            if (day.manager() != null && advice.given()) {
                adviceToday = advisedDepth(advice.choice()) != Depth.SHALLOW || !advisedInspect(advice.choice())
                        ? AdviceLean.BOLD : AdviceLean.CAUTIOUS;
            }
        }
    }

    /** A cave-in nobody inspected for makes the news. */
    @Override
    public Optional<Told> toldDisaster(String company) {
        return today.collapsed() && !today.inspected()
                ? Optional.of(new Told(new Notice("company_disaster_quarry_uninspected", List.of(company)), "quarry_collapse"))
                : Optional.empty();
    }

    @Override
    public List<Notice> notices(String company, long earned, long losses, long capitalCents) {
        return surveyed ? List.of(new Notice("dig_survey_" + rockTier(), List.of(company))) : List.of();
    }

    @Override
    public void applyAdvice() {
        if (advice.given()) {
            plan(advisedDepth(advice.choice()), advisedInspect(advice.choice()));
        }
    }

    @Override
    public Exchange.Result answer(Choice choice) {
        if (choice instanceof Plan plan) {
            Depth depth = Depth.byId(plan.depth());
            if (depth == null) {
                return Exchange.Result.UNKNOWN_DEPTH;
            }
            plan(depth, plan.inspect());
            return Exchange.Result.OK;
        }
        return choice.unanswered();
    }

    /**
     * Sets how deep the quarry digs and whether it pays for inspections, from tomorrow. Nothing about a cave-in is drawn before
     * the day's work, and it's drawn the same way at any depth, so changing plans can't reveal anything.
     */
    public record Plan(String depth, boolean inspect) implements Choice {
        @Override
        public Exchange.Result unanswered() {
            return Exchange.Result.NO_DIG;
        }
    }

    void plan(Depth depth, boolean inspect) {
        this.depth = depth;
        this.inspect = inspect;
    }

    /** What the last survey said, from 0 (sound) to {@link #ROCK_TIERS} - 1 (groaning). This is all a client learns of the danger. */
    public int rockTier() {
        return DecisionMath.tier(rock / SPREAD, TIER_EDGES);
    }

    /** A day's inspection fee at this depth, which breaks even on average rock. */
    static long inspectionFeeCents(Depth depth, long capitalCents) {
        return Math.round((1 - INSPECTED_SHARE) * depth.danger * depth.caveInCost * capitalCents);
    }

    /**
     * What a day underground did.
     *
     * @param ore     what the day's work earns, as a share of the workers' usual earnings
     * @param fee     the inspection fee, which vanishes
     * @param caveIn  what a cave-in cost, or 0
     */
    record Outcome(double ore, long fee, long caveIn, boolean inspected) {
        static final Outcome NOTHING = new Outcome(1, 0, 0, true);

        boolean collapsed() {
            return caveIn > 0;
        }
    }

    /** A day of work at the planned depth. The chance of a cave-in is drawn the same way whatever the plan, so a plan can't change the luck. */
    Outcome work(SplittableRandom random, long capitalCents) {
        double chance = depth.danger * Math.exp(rock - SPREAD * SPREAD / 2) * (inspect ? INSPECTED_SHARE : 1);
        boolean caveIn = random.nextDouble() < chance;
        long fee = inspect ? inspectionFeeCents(depth, capitalCents) : 0;
        return new Outcome(depth.ore, fee, caveIn ? Math.round(depth.caveInCost * capitalCents) : 0, inspect);
    }

    /**
     * The manager's view of what to dig after a survey: whichever plan they think earns most, from their own reading of the rock.
     *
     * @param usual what the workers usually earn in a day
     */
    void consult(Staff manager, double usual, long capitalCents, boolean doingWell, SplittableRandom random) {
        if (manager == null) {
            advice = Advice.NONE;
            return;
        }
        double seen = rock + manager.traits().dig().on(doingWell) + ADVICE_NOISE * Advice.noise(manager) * random.nextGaussian();
        int best = 0;
        double bestValue = Double.NEGATIVE_INFINITY;
        for (Depth candidate : Depth.values()) {
            for (boolean inspected : new boolean[]{false, true}) {
                double caveIns = candidate.danger * Math.exp(seen - SPREAD * SPREAD / 2) * (inspected ? INSPECTED_SHARE : 1);
                double value = usual * candidate.ore - (inspected ? inspectionFeeCents(candidate, capitalCents) : 0)
                        - caveIns * candidate.caveInCost * capitalCents;
                if (value > bestValue) {
                    bestValue = value;
                    best = candidate.ordinal() * 2 + (inspected ? 1 : 0);
                }
            }
        }
        advice = advice.update(manager, best, random);
    }

    /** The weekly survey: the rock changes, and keeps some of how it was. Returns whether its word changed. */
    boolean survey(SplittableRandom random) {
        int before = rockTier();
        rock = DecisionMath.persistentStep(rock, PERSISTENCE, SPREAD, random);
        return rockTier() != before;
    }
}
