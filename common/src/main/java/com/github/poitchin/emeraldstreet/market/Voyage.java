package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.SplittableRandom;

/**
 * An End expedition's voyages, where the owner makes the calls. The owner picks where the next voyage goes, and after each leg
 * the crew make camp and ask whether to push on or turn back. Each leg ashore adds to the hold, but only what reaches home is
 * banked, and every leg further out is more likely to lose the ship, its hold and part of the capital. An owner who doesn't
 * answer by the next day gets the cautious default: the crew turn back, and a company that never chose goes to the ruins.
 *
 * <p>Destinations differ in spread, and the further out, the more there is to gain by pushing on at the right time. Figures are
 * from a separate model of the best stopping points, which watch the hold, in days of the crew's usual earnings: an owner who
 * always takes the default makes about 0.75 a day, and the best play at each destination about 1.16 (ruins), 1.44 (city) and 1.78
 * (islands), against wages of about 0.55. Since the earnings rebalance, a first leg hauls about 20% more than it did
 * and every later leg about 95% more, so that most of what an expedition earns comes from the camp decisions, and the last legs are
 * more dangerous and a lost ship costs more, so that pushing on every time loses. An owner who never gives an order must earn less
 * than a holder of everything ({@code OwnerAgainstHolder}), a careful one more than twice as much as an absent one, and one who never
 * turns back clearly less than one who turns back in time ({@code VoyageTest}). Only words for the danger reach a client, never the
 * odds.
 */
public final class Voyage implements Decision {
    public static final Kind<Voyage> KIND = new Kind<>("voyage", Voyage.class, Codec.lazyInitialized(() -> Voyage.CODEC), Voyage::new,
            streams -> new Voyage(), false);
    /** The company's streams the voyage and the manager's advice are drawn from. */
    private static final long VOYAGE_STREAM = 4;
    private static final long ADVICE_STREAM = 5;

    /** Where a voyage can go. Each differs in spread and in how much pushing on is worth. */
    public enum Destination {
        RUINS(3, 1, new double[]{3.9, 6.6, 6.9, 7.4}, new double[]{0.02, 0.08, 0.20, 0.34}, 0.04),
        CITY(4, 2, new double[]{5.7, 14.0, 19.0, 23.8}, new double[]{0.05, 0.13, 0.28, 0.44}, 0.10),
        ISLANDS(5, 3, new double[]{7.9, 24.0, 36.2, 50.7}, new double[]{0.08, 0.18, 0.34, 0.50}, 0.12);

        final int legDays;
        final int returnDays;
        private final double[] gains;
        private final double[] perils;
        final double lossShare;

        /**
         * @param legDays    days a leg takes, including the day camped waiting for orders
         * @param returnDays days the sail home takes from wherever the crew turn back
         * @param gains      each leg's mean haul, in days of the crew's usual earnings
         * @param perils     each leg's chance of losing the ship and its hold
         * @param lossShare  share of the company's capital a lost ship costs
         */
        Destination(int legDays, int returnDays, double[] gains, double[] perils, double lossShare) {
            this.legDays = legDays;
            this.returnDays = returnDays;
            this.gains = gains;
            this.perils = perils;
            this.lossShare = lossShare;
        }

        static final Codec<Destination> CODEC = SavedCodecs.keyed(values(), Destination::id, RUINS);

        public String id() {
            return SavedCodecs.lowerCase(this);
        }

        public int legs() {
            return gains.length;
        }

        double peril(int leg) {
            return perils[leg];
        }

        double gain(int leg) {
            return gains[leg];
        }

        /** The destination with this ID, or null. */
        public static Destination byId(String id) {
            return SavedCodecs.find(values(), Destination::id, id).orElse(null);
        }
    }

    public enum Stage {
        /** Taking on supplies, and waiting for a crew if there are no workers. */
        PORT,
        SAILING,
        /** Camped after a leg, waiting a day for the owner's orders. */
        CAMPED,
        RETURNING;

        static final Codec<Stage> CODEC = SavedCodecs.keyed(values(), Stage::id, PORT);

        public String id() {
            return SavedCodecs.lowerCase(this);
        }

        public static Stage parse(String id) {
            return SavedCodecs.find(values(), Stage::id, id).orElse(PORT);
        }
    }

    public static final int PORT_DAYS = 1;
    /** How much a leg's haul varies, in log terms. */
    static final double HAUL_NOISE = 0.5;
    /** How many words there are for the crew's mood, from high spirits to writing their wills. */
    public static final int MOOD_TIERS = 5;
    /** Before or after any leg, when there's no danger to speak of. */
    public static final int NO_MOOD = -1;
    /** No manager, or not camped. */
    public static final int NO_ADVICE = -1;
    public static final int ADVISE_TURN_BACK = 0;
    public static final int ADVISE_PUSH = 1;
    /** How many ways a manager has of saying each piece of advice. None of them hint at their personality. */
    public static final int ADVICE_LINES = 3;
    /**
     * What a leg's days must earn to be worth taking, in days of the crew's usual earnings. It's below what a good expedition
     * earns, because the sum only looks one leg ahead and a leg also buys the chance of the next. Tuned in {@code VoyageTest} so
     * that a perfect advisor stops about where the best owner does.
     */
    static final double GOOD_RATE = 0.75;
    /** How far a manager of usual skill misjudges a leg, as a share of the leg's mean haul. Skill divides it. */
    static final double ADVICE_NOISE = 0.35;

    static final Codec<Voyage> CODEC = RecordCodecBuilder.create(i -> i.group(
            Stage.CODEC.fieldOf("stage").forGetter(v -> v.stage),
            Destination.CODEC.fieldOf("destination").forGetter(v -> v.destination),
            Destination.CODEC.fieldOf("next").forGetter(v -> v.next),
            Codec.INT.fieldOf("leg").forGetter(v -> v.leg),
            Codec.INT.fieldOf("days_left").forGetter(v -> v.daysLeft),
            Codec.LONG.fieldOf("hold").forGetter(v -> v.hold),
            Codec.BOOL.optionalFieldOf("push", false).forGetter(v -> v.push),
            Codec.INT.optionalFieldOf("advice", NO_ADVICE).forGetter(v -> v.advice),
            Codec.STRING.optionalFieldOf("advisor", "").forGetter(v -> v.advisor),
            Codec.INT.optionalFieldOf("advice_line", 0).forGetter(v -> v.adviceLine),
            Codec.BOOL.optionalFieldOf("last_lost", false).forGetter(v -> v.lastLost),
            Codec.BOOL.optionalFieldOf("ordered", false).forGetter(v -> v.ordered)
    ).apply(i, (stage, destination, next, leg, daysLeft, hold, push, advice, advisor, adviceLine, lastLost, ordered) -> {
        Voyage voyage = new Voyage();
        voyage.stage = stage;
        voyage.destination = destination;
        voyage.next = next;
        voyage.leg = Math.clamp(leg, 0, voyage.destination.legs());
        voyage.daysLeft = daysLeft;
        voyage.hold = hold;
        voyage.push = push;
        voyage.advice = advice == ADVISE_PUSH || advice == ADVISE_TURN_BACK ? advice : NO_ADVICE;
        voyage.advisor = advisor;
        voyage.adviceLine = Math.floorMod(adviceLine, ADVICE_LINES);
        voyage.lastLost = lastLost;
        voyage.ordered = ordered && voyage.stage == Stage.CAMPED;
        return voyage;
    }));

    private Stage stage = Stage.PORT;
    /** Where the voyage under way is going, or the last one went. */
    private Destination destination = Destination.RUINS;
    /** Where the next voyage will go. */
    private Destination next = Destination.RUINS;
    /** Legs finished on this voyage. */
    private int leg;
    private int daysLeft = PORT_DAYS;
    /** What the crew carry, which is only banked if they get home. */
    private long hold;
    /** The owner's orders at camp. Turning back is the default. */
    private boolean push;
    /**
     * Whether the owner has answered at this camp, even with the default. It only clears the Boardroom's badge: silence still turns
     * back exactly as answering so does.
     */
    private boolean ordered;
    /** What the manager advised at this camp, decided when the crew made it. */
    private int advice = NO_ADVICE;
    /** The manager's name when they gave it. */
    private String advisor = "";
    private int adviceLine;
    /** Whether the last voyage was lost, which a trend chaser remembers. */
    private boolean lastLost;

    /** What today did, for {@link #notices}. Not saved. */
    private Outcome today = Outcome.NOTHING;

    public Stage stage() {
        return stage;
    }

    public Destination destination() {
        return destination;
    }

    public Destination next() {
        return next;
    }

    public int leg() {
        return leg;
    }

    public int daysLeft() {
        return daysLeft;
    }

    public long holdCents() {
        return hold;
    }

    /** Whether the crew are camped and waiting to hear whether to push on. */
    public boolean awaitingOrders() {
        return stage == Stage.CAMPED;
    }

    /** The orders given at this camp so far. */
    public boolean pushing() {
        return push;
    }

    /** Whether the owner has given orders at this camp, either way. */
    public boolean ordered() {
        return ordered;
    }

    /** The manager's advice at this camp, or {@link #NO_ADVICE}. */
    public int advice() {
        return advice;
    }

    public String advisor() {
        return advisor;
    }

    public int adviceLine() {
        return adviceLine;
    }

    @Override
    public Kind<Voyage> kind() {
        return KIND;
    }

    /** Transient advice lean issued at camp today, for {@link PlayerCompany.AdviceRecord}. */
    private AdviceLean adviceToday = AdviceLean.NONE;

    @Override
    public AdviceLean adviceToday() {
        return adviceToday;
    }

    /** The owner's calls take the place of luck: what comes home is earned, and a lost ship costs part of the capital. */
    @Override
    public Takings takings(Workday day, SplittableRandom earnings) {
        adviceToday = AdviceLean.NONE;
        Staff manager = day.manager();
        Advisor advisor = manager == null ? null
                : new Advisor(manager.name(), manager.skill, manager.temperament, day.capitalCents(), day.stream(ADVICE_STREAM));
        today = sail(day.usual(), day.stream(VOYAGE_STREAM), advisor);
        return new Takings(today.banked(), Math.round(today.lossShare() * day.capitalCents()), false);
    }

    /** A lost ship takes the place of disasters. */
    @Override
    public boolean replacesDisasters() {
        return true;
    }

    @Override
    public List<Notice> notices(String company, long earned, long losses, long capitalCents) {
        if (today.camped() && advice != NO_ADVICE) {
            return List.of(new Notice(advice == ADVISE_PUSH ? "voyage_camped_push" : "voyage_camped_turn_back",
                    List.of(company, Money.format(hold), advisor)));
        } else if (today.camped()) {
            return List.of(new Notice("voyage_camped", List.of(company, Money.format(hold))));
        } else if (today.lost()) {
            return List.of(new Notice("voyage_lost", List.of(company, Money.format(Math.min(losses, Math.round(today.lossShare() * capitalCents))))));
        } else if (today.banked() > 0) {
            return List.of(new Notice("voyage_home", List.of(company, Money.format(today.banked()))));
        }
        return List.of();
    }

    @Override
    public void applyAdvice() {
        if (awaitingOrders() && !ordered() && advice != NO_ADVICE) {
            order(advice == ADVISE_PUSH);
        }
    }

    @Override
    public Exchange.Result answer(Choice choice) {
        if (choice instanceof Head head) {
            Destination destination = Destination.byId(head.destination());
            if (destination == null) {
                return Exchange.Result.UNKNOWN_DESTINATION;
            }
            setNext(destination);
            return Exchange.Result.OK;
        }
        if (choice instanceof Orders orders) {
            if (!awaitingOrders()) {
                return Exchange.Result.NO_ORDERS_NEEDED;
            }
            order(orders.pushOn());
            return Exchange.Result.OK;
        }
        return choice.unanswered();
    }

    /** Sets where the company's next voyage goes. One under way carries on to where it was going. */
    public record Head(String destination) implements Choice {
        @Override
        public Exchange.Result unanswered() {
            return Exchange.Result.NO_VOYAGES;
        }
    }

    /**
     * Tells a camped crew whether to push on or turn back. Orders can be changed until the next day, when the crew act on the
     * latest. Nothing is drawn until then, so changing them can't reveal anything.
     */
    public record Orders(boolean pushOn) implements Choice {
        @Override
        public Exchange.Result unanswered() {
            return Exchange.Result.NO_VOYAGES;
        }
    }

    void setNext(Destination destination) {
        next = destination;
    }

    void order(boolean pushOn) {
        push = pushOn;
        ordered = true;
    }

    /**
     * How the crew feel about the leg ahead, from 0 to {@link #MOOD_TIERS} - 1, or {@link #NO_MOOD} when none is ahead. This is
     * all a client learns of the danger.
     */
    public int mood() {
        double peril = switch (stage) {
            case PORT -> next.peril(0);
            case SAILING, CAMPED -> leg < destination.legs() ? destination.peril(leg) : -1;
            case RETURNING -> -1;
        };
        if (peril < 0) {
            return NO_MOOD;
        }
        return peril < 0.04 ? 0 : peril < 0.10 ? 1 : peril < 0.18 ? 2 : peril < 0.28 ? 3 : 4;
    }

    /**
     * What a day did.
     *
     * @param banked    the hold brought home, which the company earns
     * @param lossShare share of capital lost with the ship, or 0
     * @param camped    whether the crew have just made camp and want orders
     */
    record Outcome(long banked, double lossShare, boolean camped) {
        static final Outcome NOTHING = new Outcome(0, 0, false);

        boolean lost() {
            return lossShare > 0;
        }
    }

    /**
     * Runs one day. Each stage counts down, and its end decides what comes next.
     *
     * @param crewDaily what the crew usually earn in a day, in hundredths of an emerald. Without a crew the ship stays in port
     * @param advisor   the manager, who advises at each camp, or null
     */
    Outcome sail(double crewDaily, SplittableRandom random, Advisor advisor) {
        if (stage == Stage.PORT && crewDaily <= 0) {
            daysLeft = 0;
            return Outcome.NOTHING;
        }
        if (--daysLeft > 0) {
            return Outcome.NOTHING;
        }
        switch (stage) {
            case PORT -> {
                destination = next;
                leg = 0;
                hold = 0;
                stage = Stage.SAILING;
                daysLeft = destination.legDays - 1;
            }
            case SAILING -> {
                if (random.nextDouble() < destination.peril(leg)) {
                    dock();
                    lastLost = true;
                    return new Outcome(0, destination.lossShare, false);
                }
                hold += Math.round(destination.gain(leg) * crewDaily * Staff.logNormal(random, HAUL_NOISE));
                leg++;
                if (leg >= destination.legs()) {
                    stage = Stage.RETURNING;
                    daysLeft = destination.returnDays;
                    return Outcome.NOTHING;
                }
                stage = Stage.CAMPED;
                daysLeft = 1;
                push = false;
                ordered = false;
                if (advisor != null) {
                    advice = advisor.advise(margin(crewDaily, advisor.capitalCents()), destination.gain(leg), lastLost) ? ADVISE_PUSH : ADVISE_TURN_BACK;
                    adviceLine = advisor.random().nextInt(ADVICE_LINES);
                    this.advisor = advisor.name();
                    adviceToday = advice == ADVISE_PUSH ? AdviceLean.BOLD : AdviceLean.CAUTIOUS;
                }
                return new Outcome(0, 0, true);
            }
            case CAMPED -> {
                if (push) {
                    stage = Stage.SAILING;
                    daysLeft = destination.legDays - 1;
                } else {
                    stage = Stage.RETURNING;
                    daysLeft = destination.returnDays;
                }
                push = false;
                ordered = false;
                advice = NO_ADVICE;
            }
            case RETURNING -> {
                long banked = hold;
                dock();
                lastLost = false;
                return new Outcome(banked, 0, false);
            }
        }
        return Outcome.NOTHING;
    }

    private void dock() {
        stage = Stage.PORT;
        daysLeft = PORT_DAYS;
        leg = 0;
        hold = 0;
        push = false;
        ordered = false;
        advice = NO_ADVICE;
        advisor = "";
    }

    /**
     * What one more leg is worth against turning back now, in days of the crew's usual earnings: its expected haul, less what
     * the hold and the ship stand to lose, less the days it takes at what a good expedition earns. This is the sum a perfect
     * advisor would do, and it's close to the best stopping points of the balance model.
     */
    double margin(double crewDaily, long capitalCents) {
        if (crewDaily <= 0 || leg >= destination.legs()) {
            return -1;
        }
        double peril = destination.peril(leg);
        double atStake = (hold + destination.lossShare * capitalCents) / crewDaily;
        return (1 - peril) * destination.gain(leg) - peril * atStake - GOOD_RATE * destination.legDays;
    }

    /**
     * A manager advising at camp. They weigh the same sum as a perfect advisor, misjudge it by less the more skilled they are,
     * and lean the way their personality does. Both are in proportion to the leg's haul, so that small stakes get small mistakes.
     * Advice uses its own random stream, so having a manager doesn't change the voyage.
     */
    record Advisor(String name, double skill, Temperament temperament, long capitalCents, SplittableRandom random) {
        /**
         * @param margin what the next leg is worth against turning back, from {@link #margin}
         * @param scale  the next leg's mean haul, in the same units
         */
        boolean advise(double margin, double scale, boolean lastLost) {
            return margin + scale * (lean(lastLost) + ADVICE_NOISE / Math.max(0.25, skill) * random.nextGaussian()) > 0;
        }

        /** How far temperament tilts their judgment, as a share of the leg's haul. */
        double lean(boolean lastLost) {
            return Traits.of(temperament).voyage().on(!lastLost);
        }
    }
}
