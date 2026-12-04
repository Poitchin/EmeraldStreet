package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.LongFunction;

/**
 * A startup's idea, whose name everyone can read and whose quality nobody can see. A startup burns its capital: its sales pay only
 * part of its wages, so the vault runs down until it's bought or goes bust. Each day a buyer may come along and acquire it for
 * several times its capital ({@link #ACQUISITION_MULTIPLE}), which closes it. A good idea makes a buyer much likelier and a poor one
 * rarer, while the price stays the same size; so does a strong team. Every payday brings a traction report, which is noisy alone and
 * firmer as the weeks add up, and the owner sees it only in words. When an idea looks poor the owner can pivot: the team spends
 * {@link #PIVOT_DAYS} rebuilding, with no sales, no buyer and full wages, and comes back with a fresh idea, which may be no better. An
 * owner who never chooses never pivots, so keeps the idea they started with, which is average on average.
 *
 * <p>The edge comes from pivoting away from ideas the reports keep calling poor, and keeping the ones they like. {@code VentureTest}
 * checks the expected value of the ideas, {@code StartupMeasure} the exits and busts, and {@code OwnerAgainstHolder} the money over
 * five years.
 *
 * <p>An idea's name is drawn from a stream of its own, never the one its quality comes from, so the name says nothing of it.
 *
 * <p>A manager forms an opinion of the idea at the first report they see, clearer than the reports for a skilled one, and keeps
 * it, advising at each report whether to pivot.
 */
public final class Venture implements Decision {
    /** The owner's next startup takes over the last one's idea, so that closing and founding again isn't a pivot without the rebuilding. */
    public static final Kind<Venture> KIND = new Kind<>("venture", Venture.class, Codec.lazyInitialized(() -> Venture.CODEC), Venture::new,
            Venture::pitch, true);
    /** The company's streams for ideas and traction reports. */
    private static final long PITCH_STREAM = 10;
    private static final long TRACTION_STREAM = 11;
    /** The company's streams for buyers and for ideas' names, numbered after {@link PlayerCompany}'s own. */
    private static final long ACQUISITION_STREAM = 15;
    private static final long NAME_STREAM = 16;

    /** The chance a day that a buyer comes along, for an average idea and a usual full team. */
    static final double ACQUISITION_CHANCE = 1.0 / 220;
    /** What a buyer pays, on average, in multiples of the startup's capital. */
    public static final double ACQUISITION_MULTIPLE = 4.5;
    /** How far prices vary, in log terms, so that the odd buyer pays far more. */
    static final double ACQUISITION_SPREAD = 0.5;
    /**
     * How strongly the idea moves a buyer's chance, as a power of what it does to the chance of a sale. Above 1, so pivoting away from
     * a poor idea matters more for a buyer than for sales.
     */
    static final double IDEA_WEIGHT = 2.5;
    /** The most a strong team multiplies a buyer's chance by, against a usual full one. */
    static final double MOST_TEAM = 1.5;
    /** How many wordings an idea's name can take, {@code emeraldstreet.venture.idea.<n>}, each naming one or two things. */
    public static final int IDEA_TEMPLATES = 16;
    /** How many things an idea can be about, {@code emeraldstreet.venture.thing.<n>}. */
    public static final int IDEA_THINGS = 32;
    /** How an idea's name travels in a notice's or a headline's arguments, read back by {@code NewsText}. */
    public static final String IDEA_ARG = "idea:";

    /** How far ideas vary, as the standard deviation of the log of how much they multiply the chance of a win. */
    static final double IDEA_SPREAD = 0.6;
    /** How noisy one week's traction is, in the same units. */
    static final double SIGNAL_NOISE = 1.2;
    /**
     * How long a pivot rebuilds. A startup lasts about three months on its capital, so a pivot spends a noticeable part of it without
     * wiping out the gain from dropping a poor idea early.
     */
    public static final int PIVOT_DAYS = 10;
    public static final int TRACTION_TIERS = 5;
    /** Where each word for traction starts, as what the reports say of the idea, in units of {@link #IDEA_SPREAD}. */
    private static final double[] TIER_EDGES = {-0.75, -0.25, 0.25, 0.75};
    /** How far a manager of usual skill misjudges an idea, in the same units as {@link #IDEA_SPREAD}. */
    static final double ADVICE_NOISE = 0.4;
    /** How poor an idea must look, in the same units, for a manager to advise pivoting. */
    static final double PIVOT_BELOW = -0.25;
    public static final int ADVISE_STAY = 0;
    public static final int ADVISE_PIVOT = 1;

    static final Codec<Venture> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.DOUBLE.fieldOf("idea").forGetter(v -> v.idea),
            Codec.INT.optionalFieldOf("weeks", 0).forGetter(v -> v.weeks),
            Codec.DOUBLE.optionalFieldOf("traction", 0.0).forGetter(v -> v.traction),
            Codec.INT.optionalFieldOf("rebuilding", 0).forGetter(v -> v.rebuilding),
            Codec.BOOL.optionalFieldOf("pivot", false).forGetter(v -> v.pivot),
            Advice.CODEC.optionalFieldOf("advice", Advice.NONE).forGetter(v -> v.advice),
            Codec.DOUBLE.optionalFieldOf("misjudged", 0.0).forGetter(v -> v.misjudged),
            Codec.STRING.optionalFieldOf("judged_by", "").forGetter(v -> v.judgedBy),
            Codec.INT.listOf().optionalFieldOf("name", List.of()).forGetter(v -> List.of(v.template, v.first, v.second)),
            Codec.DOUBLE.optionalFieldOf("traction_weight", -1.0).forGetter(v -> v.tractionWeight),
            Codec.DOUBLE.optionalFieldOf("week_work", 0.0).forGetter(v -> v.weekWork),
            Codec.DOUBLE.optionalFieldOf("rebuild_progress", 0.0).forGetter(v -> v.rebuildProgress)
    ).apply(i, (idea, weeks, traction, rebuilding, pivot, advice, misjudged, judgedBy, name, tractionWeight, weekWork, rebuildProgress) -> {
        Venture venture = new Venture();
        venture.idea = idea;
        venture.weeks = Math.max(0, weeks);
        venture.traction = traction;
        venture.tractionWeight = tractionWeight < 0 ? venture.weeks : Math.max(0.0, tractionWeight);
        venture.weekWork = Math.max(0.0, weekWork);
        venture.rebuilding = Math.clamp(rebuilding, 0, PIVOT_DAYS);
        venture.rebuildProgress = venture.rebuilding > 0 ? Math.clamp(rebuildProgress, 0.0, 1.0) : 0.0;
        venture.pivot = pivot;
        venture.advice = advice.choice() == ADVISE_PIVOT || advice.choice() == ADVISE_STAY ? advice : Advice.NONE;
        venture.misjudged = misjudged;
        venture.judgedBy = judgedBy;
        if (name.size() == 3) {
            // An idea from before names is called by the first one, which says no more of it than any other.
            venture.template = Math.floorMod(name.get(0), IDEA_TEMPLATES);
            venture.first = Math.floorMod(name.get(1), IDEA_THINGS);
            venture.second = Math.floorMod(name.get(2), IDEA_THINGS);
        }
        return venture;
    }));

    /** The log of how much the idea multiplies the chance of a win. Hidden from clients. */
    private double idea;
    /** Traction reports since the idea was launched. */
    private int weeks;
    /** The sum of those reports, weighted by each week's crew share, in the same units as the idea. Hidden from clients. */
    private double traction;
    /** Total full-team-equivalent weeks of traction reports behind {@link #traction}. Hidden from clients. */
    private double tractionWeight;
    /** Crew-share days worked since the last payday, so reports scale with the team that actually worked that week. */
    private double weekWork;
    /** Days of rebuilding left after a pivot. */
    private int rebuilding;
    /** Fractional day of rebuilding done so far, scaled by crew share so a skeleton crew can't rebuild cheaper. */
    private double rebuildProgress;
    /** Whether the owner has ordered a pivot, which starts the next day. */
    private boolean pivot;
    private Advice advice = Advice.NONE;
    /**
     * How far the manager misjudges this idea, which they settle on once: an opinion that changed every week would sooner or
     * later talk the owner out of a good idea. Hidden from clients.
     */
    private double misjudged;
    /** The name of the manager who formed that opinion, or empty if nobody has yet. */
    private String judgedBy = "";
    /** The idea's name: which wording, and the things it names. Says nothing of the idea. */
    private int template;
    private int first;
    private int second = 1;

    /** What happened today, for {@link #notices}. Not saved. */
    private boolean pivoted;
    /** The idea the team pivoted away from today, for its notice. */
    private String droppedIdea = "";
    private boolean reported;
    private boolean relaunched;
    /** Transient advice lean issued on payday traction report, for {@link PlayerCompany.AdviceRecord}. */
    private AdviceLean adviceToday = AdviceLean.NONE;

    @Override
    public AdviceLean adviceToday() {
        return adviceToday;
    }

    @Override
    public Kind<Venture> kind() {
        return KIND;
    }

    @Override
    public void startDay(LongFunction<SplittableRandom> streams) {
        droppedIdea = ideaArg();
        pivoted = begin(streams.apply(PITCH_STREAM));
        if (pivoted) {
            name(streams.apply(NAME_STREAM));
        }
    }

    /**
     * A day's sales, as a type without a decision has them, then whether a buyer comes along, from a stream of its own so nothing
     * else moves.
     */
    @Override
    public Takings takings(Workday day, SplittableRandom earnings) {
        Takings sales = Decision.super.takings(day, earnings);
        SplittableRandom buyers = day.stream(ACQUISITION_STREAM);
        double chance = Math.min(1, ACQUISITION_CHANCE * buyerFactor() * team(day));
        // Both draws are made every day, so whether a buyer came changes nothing else.
        boolean bought = buyers.nextDouble() < chance;
        double price = ACQUISITION_MULTIPLE * Staff.logNormal(buyers, ACQUISITION_SPREAD);
        return bought ? sales.acquired(Math.round(day.capitalCents() * price)) : sales;
    }

    /** How much the idea multiplies a buyer's chance: nothing while rebuilding, and 1 on average over ideas. */
    double buyerFactor() {
        return rebuilding > 0 ? 0 : Math.exp(IDEA_WEIGHT * idea - IDEA_WEIGHT * IDEA_WEIGHT * IDEA_SPREAD * IDEA_SPREAD / 2);
    }

    /**
     * How the team moves a buyer's chance: what it usually sells against what a usual full team does at the company's size, so
     * that a skeleton crew can't burn less and keep the chance, and a bigger company's crews don't make a buyer likelier.
     */
    static double team(Workday day) {
        double size = Math.max(1, (double) day.capitalCents() / day.type().capitalCents());
        double full = day.type().earnPerSkill() * day.type().teamSize() * size;
        return day.workers() == 0 || full <= 0 ? 0 : Math.min(MOST_TEAM, day.usual() / full);
    }

    /** How much of a full worker team worked today, from 0 to 1: rebuilding and traction scale with it so an empty or skeleton crew can't scout or pivot cheaply. */
    static double crewShare(Workday day) {
        return day.type().teamSize() <= 0 ? 0 : Math.min(1.0, (double) day.workers() / day.type().teamSize());
    }

    /** How much the idea multiplies the chance of a win today, which is nothing while rebuilding. 1 on average over ideas. */
    @Override
    public double winFactor() {
        return rebuilding > 0 ? 0 : Math.exp(idea - IDEA_SPREAD * IDEA_SPREAD / 2);
    }

    @Override
    public void endDay(Workday day) {
        adviceToday = AdviceLean.NONE;
        reported = false;
        relaunched = false;
        double share = crewShare(day);
        if (rebuilding > 0) {
            weekWork = 0;
            relaunched = end(share);
            return;
        }
        weekWork += share;
        if (day.payday()) {
            double weekShare = Math.min(1.0, weekWork / PlayerCompany.PAYDAY_INTERVAL);
            weekWork = 0;
            reported = weekShare > 0 && report(day.stream(TRACTION_STREAM), day.manager(), day.doingWell(), weekShare);
            if (reported && day.manager() != null && advice.given()) {
                adviceToday = advice.choice() == ADVISE_STAY ? AdviceLean.BOLD : AdviceLean.CAUTIOUS;
            }
        }
    }

    @Override
    public List<Notice> notices(String company, long earned, long losses, long capitalCents) {
        List<Notice> notices = new ArrayList<>();
        if (pivoted) {
            notices.add(new Notice("venture_pivoting", List.of(company, Integer.toString(PIVOT_DAYS), droppedIdea)));
        }
        if (relaunched) {
            notices.add(new Notice("venture_relaunched", List.of(company, ideaArg())));
        }
        if (reported) {
            notices.add(new Notice("venture_traction_" + tractionTier(), List.of(company)));
        }
        return notices;
    }

    @Override
    public void applyAdvice() {
        if (advice.given() && rebuilding == 0 && !pivot) {
            orderPivot(advice.choice() == ADVISE_PIVOT);
        }
    }

    @Override
    public Exchange.Result answer(Choice choice) {
        if (choice instanceof Pivot order) {
            if (order.pivot() && rebuilding > 0) {
                return Exchange.Result.REBUILDING;
            }
            orderPivot(order.pivot());
            return Exchange.Result.OK;
        }
        return choice.unanswered();
    }

    /**
     * Orders a startup to pivot tomorrow, or calls it off. The new idea isn't drawn until the pivot begins, and from a stream of its
     * own, so ordering and cancelling can't reveal anything.
     */
    public record Pivot(boolean pivot) implements Choice {
        @Override
        public Exchange.Result unanswered() {
            return Exchange.Result.NO_VENTURE;
        }
    }

    /** A startup's first idea. */
    static Venture pitch(SplittableRandom random) {
        Venture venture = new Venture();
        venture.idea = IDEA_SPREAD * random.nextGaussian();
        return venture;
    }

    /** A startup's first idea, with its name. */
    static Venture pitch(LongFunction<SplittableRandom> streams) {
        Venture venture = pitch(streams.apply(PITCH_STREAM));
        venture.name(streams.apply(NAME_STREAM));
        return venture;
    }

    /** Draws the idea's name, which says nothing of it. */
    void name(SplittableRandom random) {
        template = random.nextInt(IDEA_TEMPLATES);
        first = random.nextInt(IDEA_THINGS);
        second = (first + 1 + random.nextInt(IDEA_THINGS - 1)) % IDEA_THINGS;
    }

    /** The idea's name as a notice's or a headline's argument, which {@code NewsText} reads back in the reader's language. */
    public String ideaArg() {
        return IDEA_ARG + template + "." + first + "." + second;
    }

    public int ideaTemplate() {
        return template;
    }

    public int ideaFirst() {
        return first;
    }

    public int ideaSecond() {
        return second;
    }

    public int weeks() {
        return weeks;
    }

    public int rebuildingDays() {
        return rebuilding;
    }

    public boolean pivotOrdered() {
        return pivot;
    }

    /** The manager's advice at the last report, whose choice is {@link #ADVISE_STAY} or {@link #ADVISE_PIVOT}. */
    public Advice advice() {
        return advice;
    }

    void orderPivot(boolean pivot) {
        this.pivot = pivot;
    }

    /** What the reports so far say of the idea, from 0 (nobody wants it) to {@link #TRACTION_TIERS} - 1 (a hit). All a client learns of it. */
    public int tractionTier() {
        // What the reports say, weighed against how much ideas vary, which is all that can honestly be said of them.
        double believed = tractionWeight <= 0 ? 0
                : traction * IDEA_SPREAD * IDEA_SPREAD / (tractionWeight * IDEA_SPREAD * IDEA_SPREAD + SIGNAL_NOISE * SIGNAL_NOISE);
        return DecisionMath.tier(believed / IDEA_SPREAD, TIER_EDGES);
    }

    /** The start of a day: a pivot the owner ordered begins, with its new idea drawn from {@code random}. Returns whether it did. */
    boolean begin(SplittableRandom random) {
        if (!pivot) {
            return false;
        }
        pivot = false;
        idea = IDEA_SPREAD * random.nextGaussian();
        weeks = 0;
        traction = 0;
        tractionWeight = 0;
        weekWork = 0;
        rebuilding = PIVOT_DAYS;
        rebuildProgress = 0;
        advice = Advice.NONE;
        judgedBy = "";
        return true;
    }

    /** The end of a day for a full team. Returns whether the rebuilding just finished, and the new idea is on the market. */
    boolean end() {
        return end(1.0);
    }

    /** The end of a day with {@code crewShare} of a full worker team. Rebuilding pauses with no workers and slows proportionally with fewer. */
    boolean end(double crewShare) {
        if (rebuilding > 0 && crewShare > 0) {
            rebuildProgress += crewShare;
            while (rebuildProgress >= 1.0 - 1e-9 && rebuilding > 0) {
                rebuildProgress = Math.max(0.0, rebuildProgress - 1.0);
                rebuilding--;
            }
            if (rebuilding == 0) {
                rebuildProgress = 0;
                return true;
            }
        }
        return false;
    }

    /** Payday's traction report for a full team-week, then the manager's view. Nothing is reported while rebuilding. */
    boolean report(SplittableRandom random, Staff manager, boolean doingWell) {
        return report(random, manager, doingWell, 1.0);
    }

    /**
     * Payday's traction report, weighted by {@code weekShare} (0 to 1) of a full worker team-week, then the manager's view once at
     * least three-quarters of a full team-week of work has been done. Nothing is reported while rebuilding or with no workers.
     */
    boolean report(SplittableRandom random, Staff manager, boolean doingWell, double weekShare) {
        if (rebuilding > 0 || weekShare <= 0) {
            return false;
        }
        double share = Math.min(1.0, weekShare);
        weeks++;
        tractionWeight += share;
        traction += share * idea + Math.sqrt(share) * SIGNAL_NOISE * random.nextGaussian();
        if (manager == null || tractionWeight < 0.75) {
            advice = Advice.NONE;
        } else {
            double noise = random.nextGaussian();
            if (!manager.name().equals(judgedBy)) {
                misjudged = ADVICE_NOISE * Advice.noise(manager) * noise;
                judgedBy = manager.name();
            }
            double seen = idea + manager.traits().venture().on(doingWell) + misjudged;
            advice = advice.update(manager, seen < PIVOT_BELOW ? ADVISE_PIVOT : ADVISE_STAY, random);
        }
        return true;
    }
}
