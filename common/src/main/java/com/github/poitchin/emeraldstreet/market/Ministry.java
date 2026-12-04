package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;

/**
 * The Ministry's policies and the thermostat that chooses them. Every {@link #REVIEW_DAYS} days it measures how fast emeralds were
 * created for players, as the players' ledger's net created against what the exchange owes them, and leans against it: when money
 * piles up it announces a levy, and when it's scarce a grant or a cheaper loan. Each one is announced {@link #NOTICE_DAYS} days before
 * it takes effect and lasts {@link #TERM_DAYS}, and no more than {@link #MAX_MEASURES} are announced or in force at once.
 *
 * <p>It reads only the ledger and the audit, which players can see, and never the Treasury's balance, prices or fair value. Net created
 * is the ledger's figure, which costs fees and real risk to move. What's owed moves for free with deposits and withdrawals, so a review
 * uses the larger of what's owed now and at the last review: a player can make the Ministry see a calmer economy, never a wilder one. Every
 * measure is a {@link Policy}, so it changes costs and payouts by kind and business type, never a share's value, and never names a player.
 * A grant is paid from the Treasury, cut to what it holds, as with any policy.
 */
public final class Ministry {
    /** How often the thermostat looks at the ledger. */
    public static final int REVIEW_DAYS = 14;
    /** How long a measure is announced before it takes effect. */
    public static final int NOTICE_DAYS = 7;
    /** How long a measure stays in force. */
    public static final int TERM_DAYS = 28;
    /** Most measures announced or in force at once. */
    public static final int MAX_MEASURES = 2;
    /** Net created over a review, as a share of what the exchange owes players, above which the Ministry tightens. */
    static final double TIGHTEN_ABOVE = 0.012;
    /** The same, below which it eases. */
    static final double EASE_BELOW = -0.004;
    /** Below this much owed to players, a review says nothing: a few emeralds swing too much to read. */
    static final long QUIET_BELOW_CENTS = 1_000 * Money.CENTS_PER_EMERALD;
    /** The least a measure must have moved over about the last term for the thermostat to pick it. */
    static final long MIN_TALLY_CENTS = Money.CENTS_PER_EMERALD;

    /** What the Ministry can do. Each figure is a share of the flow, so a grant never pays more than the flow it rides on. */
    public enum Measure implements Policy {
        /** A fifth of co-ops' wages. */
        FARM_SUBSIDY("farm_subsidy", 1) {
            @Override
            public long adjust(Flow flow, String businessType, long cents) {
                return flow == Flow.COMPANY_WAGES && "farmers_coop".equals(businessType) ? cents / 5 : 0;
            }
        },
        /** A third off interest on margin and on small business loans. */
        CHEAP_CREDIT("cheap_credit", 1) {
            @Override
            public long adjust(Flow flow, String businessType, long cents) {
                return flow == Flow.INTEREST || flow == Flow.LOAN_INTEREST ? cents / 3 : 0;
            }
        },
        /** Half the founding fee back. */
        ENTERPRISE_RELIEF("enterprise_relief", 1) {
            @Override
            public long adjust(Flow flow, String businessType, long cents) {
                return flow == Flow.FOUNDING_FEE ? cents / 2 : 0;
            }
        },
        /** A quarter of quarries' and expeditions' losses. */
        FRONTIER_FUND("frontier_fund", 1) {
            @Override
            public long adjust(Flow flow, String businessType, long cents) {
                boolean frontier = "quarry".equals(businessType) || "end_expedition".equals(businessType);
                return flow == Flow.COMPANY_LOSSES && frontier ? cents / 4 : 0;
            }
        },
        /** A third off corporate tax. */
        CORPORATE_TAX_CUT("corporate_tax_cut", 1) {
            @Override
            public long adjust(Flow flow, String businessType, long cents) {
                return flow == Flow.CORPORATE_TAX ? cents / 3 : 0;
            }
        },
        /** A third on top of interest on margin and on small business loans. */
        DEAR_CREDIT("dear_credit", -1) {
            @Override
            public long adjust(Flow flow, String businessType, long cents) {
                return flow == Flow.INTEREST || flow == Flow.LOAN_INTEREST ? -(cents / 3) : 0;
            }
        },
        /**
         * A third of dividends received, the one measure big enough for a holder to notice. Shorts still owe
         * theirs in full.
         */
        DIVIDEND_LEVY("dividend_levy", -1) {
            @Override
            public long adjust(Flow flow, String businessType, long cents) {
                return flow == Flow.DIVIDENDS_PAID ? -(cents / 3) : 0;
            }
        },
        /** A tenth of every player company's earnings, and of what a buyer pays for a startup. */
        WINDFALL_LEVY("windfall_levy", -1) {
            @Override
            public long adjust(Flow flow, String businessType, long cents) {
                return flow == Flow.COMPANY_EARNINGS || flow == Flow.ACQUISITION ? -(cents / 10) : 0;
            }
        },
        /**
         * A fifth on top of every luxury bought in the Shop, and every week of one. It only reaches players who choose to
         * spend, so it restrains money no one was going to keep, and the Shop shows it before anyone pays.
         */
        LUXURY_TAX("luxury_tax", -1) {
            @Override
            public long adjust(Flow flow, String businessType, long cents) {
                return flow == Flow.LUXURY ? -(cents / 5) : 0;
            }
        };

        private final String id;
        private final int stance;

        Measure(String id, int stance) {
            this.id = id;
            this.stance = stance;
        }

        public String id() {
            return id;
        }

        /** 1 for a measure that eases, -1 for one that tightens. */
        public int stance() {
            return stance;
        }

        public static Optional<Measure> byId(String id) {
            return SavedCodecs.find(values(), Measure::id, id);
        }
    }

    /** A measure announced on one day, in force from {@code starts} until the day before {@code ends}. */
    public record Enacted(Measure measure, long starts, long ends) {
        static final Codec<Enacted> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("measure").forGetter(enacted -> enacted.measure.id()),
                Codec.LONG.fieldOf("starts").forGetter(Enacted::starts),
                Codec.LONG.fieldOf("ends").forGetter(Enacted::ends)
        ).apply(i, (id, starts, ends) -> new Enacted(Measure.byId(id).orElse(null), starts, ends)));

        public boolean inForce(long day) {
            return starts <= day && day < ends;
        }
    }

    /** What the thermostat made of its latest review. */
    public enum Reading {
        UNREAD("unread"), SCARCE("scarce"), STEADY("steady"), PLENTIFUL("plentiful");

        private final String id;

        Reading(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        static final Codec<Reading> CODEC = SavedCodecs.keyed(values(), Reading::id, UNREAD);
    }

    public static final Codec<Ministry> CODEC = RecordCodecBuilder.create(i -> i.group(
            Enacted.CODEC.listOf().optionalFieldOf("enacted", List.of()).forGetter(ministry -> ministry.enacted),
            Codec.LONG.optionalFieldOf("mark_day", -1L).forGetter(ministry -> ministry.markDay),
            Codec.LONG.optionalFieldOf("mark_net", 0L).forGetter(ministry -> ministry.markNet),
            Reading.CODEC.optionalFieldOf("reading", Reading.UNREAD).forGetter(ministry -> ministry.reading),
            Codec.LONG.optionalFieldOf("mark_owed", 0L).forGetter(ministry -> ministry.markOwed),
            Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("tally", Map.of()).forGetter(Ministry::savedTally)
    ).apply(i, Ministry::new));

    private final List<Enacted> enacted = new ArrayList<>();
    /** The day of the last review, or -1 before the first. */
    private long markDay;
    /** The players' ledger's net created at the last review. */
    private long markNet;
    /** What the exchange owed players at the last review, or 0 if it couldn't say. */
    private long markOwed;
    private Reading reading;
    /** The measures in force today, kept so that each flow doesn't have to look them up. */
    private List<Policy> inForce = List.of();
    /**
     * What each measure would have moved for players lately, in force or not, as a running sum that loses a {@link #TERM_DAYS}th each
     * day, so about what it moved over the last term. Only a measure that {@link #moves} is chosen.
     */
    private final long[] tally = new long[Measure.values().length];

    public Ministry() {
        this(List.of(), -1, 0, Reading.UNREAD, 0, Map.of());
    }

    private Ministry(List<Enacted> enacted, long markDay, long markNet, Reading reading, long markOwed, Map<String, Long> tally) {
        // A measure a later version removed is dropped.
        enacted.stream().filter(e -> e.measure() != null).forEach(this.enacted::add);
        this.markDay = markDay;
        this.markNet = markNet;
        this.reading = reading;
        this.markOwed = markOwed;
        tally.forEach((id, cents) -> Measure.byId(id).ifPresent(measure -> this.tally[measure.ordinal()] = cents));
    }

    private Map<String, Long> savedTally() {
        Map<String, Long> out = new HashMap<>();
        for (Measure measure : Measure.values()) {
            if (tally[measure.ordinal()] != 0) {
                out.put(measure.id(), tally[measure.ordinal()]);
            }
        }
        return out;
    }

    /** What happened on a day: measures announced, taking effect and lapsing. */
    record Day(List<Enacted> announced, List<Enacted> started, List<Enacted> ended) {
        boolean isEmpty() {
            return announced.isEmpty() && started.isEmpty() && ended.isEmpty();
        }
    }

    /**
     * Runs the Ministry's day: measures lapse and take effect, and on a review day the thermostat reads the ledger and may announce a
     * new one.
     *
     * @param netCreated what the players' ledger says has been created so far
     * @param owed       a reader of what the exchange owes players, or empty if it can't be valued now. Only read on a review day
     * @param seed       the world's seed, so that worlds choose differently
     */
    Day run(long day, long netCreated, java.util.function.Supplier<Optional<Long>> owed, long seed) {
        for (int m = 0; m < tally.length; m++) {
            tally[m] -= tally[m] / TERM_DAYS;
        }
        List<Enacted> ended = enacted.stream().filter(e -> e.ends() <= day).toList();
        enacted.removeAll(ended);
        List<Enacted> started = enacted.stream().filter(e -> e.starts() == day).toList();
        List<Enacted> announced = new ArrayList<>();
        if (markDay < 0) {
            markDay = day;
            markNet = netCreated;
            markOwed = 0;
        } else if (day - markDay >= REVIEW_DAYS) {
            Optional<Long> value = owed.get();
            if (value.isPresent()) {
                // The larger of now and the last review, so that withdrawing everything just before a review can't make a small
                // change look large. Depositing can still make it look smaller, which only holds the Ministry back.
                reading = read(netCreated - markNet, Math.max(value.get(), markOwed));
                markDay = day;
                markNet = netCreated;
                markOwed = value.get();
                choose(day, seed).ifPresent(announced::add);
            }
        }
        refresh(day);
        return new Day(announced, started, ended);
    }

    /** -1 when the thermostat wants to tighten, 1 to ease, 0 for neither. */
    private int lean() {
        return reading == Reading.PLENTIFUL ? -1 : reading == Reading.SCARCE ? 1 : 0;
    }

    /** Counts what each measure would add or take from a player's flow, whether or not it's in force. */
    void tally(Policy.Flow flow, String businessType, long cents) {
        if (cents <= 0) {
            return;
        }
        for (Measure measure : Measure.values()) {
            long change = Math.abs(measure.adjust(flow, businessType, cents));
            if (change != 0) {
                tally[measure.ordinal()] = Math.addExact(tally[measure.ordinal()], change);
            }
        }
    }

    /**
     * Whether a measure would have moved at least {@link #MIN_TALLY_CENTS} for players over about the last term. One that wouldn't,
     * such as a corporate tax cut on a server where no owner takes profit out, is not chosen by the review.
     */
    boolean moves(Measure measure) {
        return tally[measure.ordinal()] >= MIN_TALLY_CENTS;
    }

    /** What a measure would have moved for players over about the last term. */
    public long tallied(Measure measure) {
        return tally[measure.ordinal()];
    }

    /** Works out which measures are in force on this day, as after loading a world. */
    void refresh(long day) {
        inForce = enacted.stream().filter(e -> e.inForce(day)).map(e -> (Policy) e.measure()).toList();
    }

    static Reading read(long created, long owed) {
        if (owed < QUIET_BELOW_CENTS) {
            return Reading.STEADY;
        }
        double rate = created / (double) owed;
        return rate > TIGHTEN_ABOVE ? Reading.PLENTIFUL : rate < EASE_BELOW ? Reading.SCARCE : Reading.STEADY;
    }

    /**
     * A measure leaning against the reading, if there's room for one and none of the other stance is announced or in force. Only a
     * measure that {@link #moves} anything is chosen, or a scarce fortnight could be answered with a grant nobody receives.
     */
    private Optional<Enacted> choose(long day, long seed) {
        int stance = lean();
        if (stance == 0 || enacted.size() >= MAX_MEASURES || enacted.stream().anyMatch(e -> e.measure().stance() != stance)) {
            return Optional.empty();
        }
        List<Measure> options = new ArrayList<>();
        for (Measure measure : Measure.values()) {
            if (measure.stance() == stance && moves(measure) && enacted.stream().noneMatch(e -> e.measure() == measure)) {
                options.add(measure);
            }
        }
        if (options.isEmpty()) {
            return Optional.empty();
        }
        Measure measure = options.get(new SplittableRandom(seed * 0x9E3779B97F4A7C15L + day).nextInt(options.size()));
        Enacted fresh = new Enacted(measure, day + NOTICE_DAYS, day + NOTICE_DAYS + TERM_DAYS);
        enacted.add(fresh);
        return Optional.of(fresh);
    }

    /** Announces a measure now, for operators and tests, even if the thermostat wouldn't. Replaces the same measure if announced. */
    Enacted enact(Measure measure, long day) {
        enacted.removeIf(e -> e.measure() == measure);
        Enacted fresh = new Enacted(measure, day + NOTICE_DAYS, day + NOTICE_DAYS + TERM_DAYS);
        enacted.add(fresh);
        return fresh;
    }

    /** Repeals everything announced or in force, as when an operator turns policies off. The thermostat starts over. */
    void repealAll() {
        enacted.clear();
        inForce = List.of();
        markDay = -1;
        markOwed = 0;
        reading = Reading.UNREAD;
    }

    /** The measures in force since the last {@link #run}. */
    List<Policy> inForce() {
        return inForce;
    }

    /** Everything announced or in force, soonest first. */
    public List<Enacted> enacted() {
        return enacted.stream().sorted(java.util.Comparator.comparingLong(Enacted::starts)).toList();
    }

    public Reading reading() {
        return reading;
    }

    /** The day of the next review. */
    public long nextReview(long today) {
        return markDay < 0 ? today + REVIEW_DAYS : Math.max(today, markDay + REVIEW_DAYS);
    }
}
