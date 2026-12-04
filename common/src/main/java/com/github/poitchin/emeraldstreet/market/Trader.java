package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;

/**
 * An NPC with no body. It owns a trading account rather than being one, so that the same NPC can later be hired by a player's
 * company without changing how it's stored. Its {@code id} is the key to an ordinary {@link Account}, which holds its balance and
 * shares. Its habits come from its ID, so they stay the same for life without being saved, unless its data file sets them.
 *
 * <p>{@code key} is the ID of its data file. Traders hired before there were files have none until one adopts them.
 */
public final class Trader {
    public enum Personality {
        TREND_CHASER, RUMOR_BELIEVER, VALUE_INVESTOR, PERMABEAR;

        /** Saved by its name in upper case, unlike other enums, as it always has been. */
        static final Codec<Personality> CODEC = SavedCodecs.keyed(values(), Personality::name, VALUE_INVESTOR);
    }

    /**
     * What it wants to hold in one company. No plan means it wants to hold nothing there.
     *
     * @param target   the size of the position in cents, negative for a short
     * @param opened   the step it decided this
     * @param entryLog the log price when it decided this
     */
    record Plan(double target, long opened, double entryLog) {
        static final Codec<Plan> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.DOUBLE.fieldOf("target").forGetter(Plan::target),
                Codec.LONG.fieldOf("opened").forGetter(Plan::opened),
                Codec.DOUBLE.fieldOf("entry_log").forGetter(Plan::entryLog)
        ).apply(i, Plan::new));
    }

    /** What really happened. Summary figures only, so that it stays small however long a world runs, and can't be rebuilt later. */
    public static final class Record {
        static final Codec<Record> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.LONG.optionalFieldOf("weeks_traded", 0L).forGetter(Record::weeksTraded),
                Codec.LONG.optionalFieldOf("best_week_profit", 0L).forGetter(Record::bestWeekProfit),
                Codec.LONG.optionalFieldOf("worst_week_profit", 0L).forGetter(Record::worstWeekProfit),
                Codec.LONG.optionalFieldOf("bankruptcies", 0L).forGetter(Record::bankruptcies),
                Codec.LONG.optionalFieldOf("employee_of_the_week", 0L).forGetter(Record::employeeOfTheWeek),
                Codec.LONG.listOf().optionalFieldOf("recent_weeks", List.of()).forGetter(Record::recentWeeks),
                Codec.LONG.optionalFieldOf("jobs_quit", 0L).forGetter(Record::jobsQuit)
        ).apply(i, Record::new));

        /** How many of the latest weeks are kept, for the chart on a trader's page. */
        public static final int RECENT_WEEKS = 8;

        private long weeksTraded;
        private long bestWeekProfit;
        private long worstWeekProfit;
        private long bankruptcies;
        private long employeeOfTheWeek;
        private final List<Long> recentWeeks;
        private long jobsQuit;

        Record(long weeksTraded, long bestWeekProfit, long worstWeekProfit, long bankruptcies, long employeeOfTheWeek) {
            this(weeksTraded, bestWeekProfit, worstWeekProfit, bankruptcies, employeeOfTheWeek, List.of(), 0);
        }

        Record(long weeksTraded, long bestWeekProfit, long worstWeekProfit, long bankruptcies, long employeeOfTheWeek, List<Long> recentWeeks,
               long jobsQuit) {
            this.jobsQuit = jobsQuit;
            this.weeksTraded = weeksTraded;
            this.bestWeekProfit = bestWeekProfit;
            this.worstWeekProfit = worstWeekProfit;
            this.bankruptcies = bankruptcies;
            this.employeeOfTheWeek = employeeOfTheWeek;
            this.recentWeeks = new ArrayList<>(recentWeeks.subList(Math.max(0, recentWeeks.size() - RECENT_WEEKS), recentWeeks.size()));
        }

        /** Each of the latest weeks' profit, oldest first. */
        public List<Long> recentWeeks() {
            return List.copyOf(recentWeeks);
        }

        public long weeksTraded() {
            return weeksTraded;
        }

        public long bestWeekProfit() {
            return bestWeekProfit;
        }

        public long worstWeekProfit() {
            return worstWeekProfit;
        }

        public long bankruptcies() {
            return bankruptcies;
        }

        public long employeeOfTheWeek() {
            return employeeOfTheWeek;
        }

        void noteWeek(long profit, boolean won) {
            weeksTraded++;
            recentWeeks.add(profit);
            if (recentWeeks.size() > RECENT_WEEKS) {
                recentWeeks.removeFirst();
            }
            bestWeekProfit = Math.max(bestWeekProfit, profit);
            worstWeekProfit = Math.min(worstWeekProfit, profit);
            if (won) {
                employeeOfTheWeek++;
            }
        }

        void noteBankruptcy() {
            bankruptcies++;
        }

        /** Jobs they walked out of, which is how a flaky NPC gets found out. Being fired doesn't count. */
        public long jobsQuit() {
            return jobsQuit;
        }

        void noteQuit() {
            jobsQuit++;
        }
    }

    static final Codec<Trader> CODEC = RecordCodecBuilder.create(i -> i.group(
            SavedCodecs.UUID.fieldOf("id").forGetter(Trader::id),
            Codec.STRING.fieldOf("name").forGetter(Trader::name),
            Personality.CODEC.fieldOf("personality").forGetter(Trader::personality),
            Codec.unboundedMap(Codec.STRING, Plan.CODEC).optionalFieldOf("plans", Map.of()).forGetter(trader -> trader.plans),
            Codec.LONG.optionalFieldOf("read_to", 0L).forGetter(trader -> trader.readTo),
            Codec.LONG.optionalFieldOf("cooldown_until", 0L).forGetter(trader -> trader.cooldownUntil),
            Codec.BOOL.optionalFieldOf("winding_up", false).forGetter(trader -> trader.windingUp),
            Record.CODEC.optionalFieldOf("record", new Record(0, 0, 0, 0, 0)).forGetter(Trader::record),
            Codec.STRING.optionalFieldOf("key", "").forGetter(Trader::key)
    ).apply(i, Trader::new));

    private final UUID id;
    private String key;
    private String name;
    private Personality personality;
    final Map<String, Plan> plans;
    /** Headlines it would have read by this step have been dealt with. */
    long readTo;
    long cooldownUntil;
    /** It has gone bust and is closing its positions before its creditors give it another chance. */
    boolean windingUp;
    private final Record record;

    /**
     * Who it would be on a company's books: its hidden skill, greed, loyalty and CV, drawn from its ID like its habits but from a
     * separate stream, and the villager it looks like. Built by the same code as a pool person's.
     */
    private Person person;

    /** What it was handed to start with, and is handed again after going bust. */
    long stakeCents;
    /** The most it wants in one company, as a share of its capital. */
    double positionShare;
    int lookback;
    double threshold;
    int hold;
    /** The chance that it notices a given headline. */
    double attention;
    double valueMargin;

    Trader(UUID id, String key, TraderProfile profile, long readTo) {
        this(id, profile.name(), profile.personality(), Map.of(), readTo, 0, false, new Record(0, 0, 0, 0, 0), key);
        adopt(key, profile);
    }

    private Trader(UUID id, String name, Personality personality, Map<String, Plan> plans, long readTo, long cooldownUntil, boolean windingUp, Record record,
                   String key) {
        this.id = id;
        this.key = key;
        this.name = name;
        this.personality = personality;
        this.plans = new HashMap<>(plans);
        this.readTo = readTo;
        this.cooldownUntil = cooldownUntil;
        this.windingUp = windingUp;
        this.record = record;
        drawHabits();
        person = Person.drawn(id, name, Temperament.from(personality), null);
    }

    /** The vanilla villager types, by their IDs. A trader file can choose one, and otherwise it comes from the trader's ID. */
    public static final List<String> LOOKS = List.of("plains", "desert", "jungle", "savanna", "snow", "swamp", "taiga");

    private void drawHabits() {
        SplittableRandom habits = new SplittableRandom(id.getMostSignificantBits() ^ id.getLeastSignificantBits());
        stakeCents = habits.nextLong(TraderProfile.MIN_STAKE, TraderProfile.MAX_STAKE + 1) * Money.CENTS_PER_EMERALD;
        positionShare = TraderProfile.MIN_POSITION_SHARE + (TraderProfile.MAX_POSITION_SHARE - TraderProfile.MIN_POSITION_SHARE) * habits.nextDouble();
        lookback = habits.nextInt(TraderProfile.MIN_LOOKBACK, TraderProfile.MAX_LOOKBACK + 1);
        threshold = TraderProfile.MIN_THRESHOLD + (TraderProfile.MAX_THRESHOLD - TraderProfile.MIN_THRESHOLD) * habits.nextDouble();
        hold = habits.nextInt(TraderProfile.MIN_HOLD, TraderProfile.MAX_HOLD + 1);
        attention = TraderProfile.MIN_ATTENTION + (TraderProfile.MAX_ATTENTION - TraderProfile.MIN_ATTENTION) * habits.nextDouble();
        valueMargin = TraderProfile.MIN_VALUE_MARGIN + (TraderProfile.MAX_VALUE_MARGIN - TraderProfile.MIN_VALUE_MARGIN) * habits.nextDouble();
    }

    /**
     * Takes its name, personality and any habits from a data file. A habit the file leaves out goes back to the one drawn from
     * its ID. A change of personality drops its plans, since they were made for the old one, and it trades its way out of them.
     */
    void adopt(String key, TraderProfile profile) {
        this.key = key;
        name = profile.name();
        if (personality != profile.personality()) {
            personality = profile.personality();
            plans.clear();
        }
        drawHabits();
        profile.stake().ifPresent(stake -> stakeCents = stake * Money.CENTS_PER_EMERALD);
        profile.positionShare().ifPresent(value -> positionShare = value);
        profile.lookback().ifPresent(value -> lookback = value);
        profile.threshold().ifPresent(value -> threshold = value);
        profile.hold().ifPresent(value -> hold = value);
        profile.attention().ifPresent(value -> attention = value);
        profile.valueMargin().ifPresent(value -> valueMargin = value);
        person = Person.drawn(id, name, Temperament.from(personality), profile.look().orElse(null));
    }

    /** Who it would be as a member of staff. */
    public Person person() {
        return person;
    }

    /** Which villager type it looks like, from {@link #LOOKS}. */
    public String look() {
        return person.look();
    }

    /** The ID of its data file, or empty if it was hired before there were files and none has adopted it. */
    public String key() {
        return key;
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public Personality personality() {
        return personality;
    }

    public Record record() {
        return record;
    }
}
