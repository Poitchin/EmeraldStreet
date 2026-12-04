package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Optional;
import java.util.SplittableRandom;
import java.util.UUID;

/**
 * An accountant's creative accounting that has come to light, waiting for the owner to disclose it or cover it up by the next
 * payday. Nothing is charged until then, and silence discloses, so an absent owner pays what disclosing costs.
 *
 * <p>Covering up costs less now and leaves a {@link CoverUp}, which may come out later for much more. Whether it does depends on
 * the accountant who cooked the books, by the mood the owner reads in their review each day it could: a content one keeps quiet, and
 * one updating their CV, or gone, talks ({@link #EXPOSED_CHANCES}). A cover-up costs {@link #COVER_UP_SHARE} + chance x
 * ({@link #EXPOSED_SHARE} + {@link #FINE_SHARE}) of the capital, against {@link #DISCLOSE_SHARE} for disclosing, so it pays with a
 * content accountant and loses with any other, and over the moods alike it costs about 14.9%. {@code ScandalTest} checks it.
 *
 * @param foundDay the day it came to light
 * @param baseCents the company's capital that day, which every cost is a share of, so that growing later changes nothing
 * @param answer {@link #NO_ANSWER}, {@link #DISCLOSE} or {@link #COVER_UP}, which can be changed until payday
 * @param accountant who was the accountant when it came to light, and so knows. Empty for one forced on a company without one
 */
public record Scandal(long foundDay, long baseCents, int answer, Optional<UUID> accountant) {
    public static final int NO_ANSWER = 0;
    public static final int DISCLOSE = 1;
    public static final int COVER_UP = 2;

    public static final double DISCLOSE_SHARE = 0.10;
    public static final double COVER_UP_SHARE = 0.03;
    /** What the company pays if a cover-up comes out. */
    public static final double EXPOSED_SHARE = 0.20;
    /** What the owner is fined if a cover-up comes out, into the Treasury. */
    public static final double FINE_SHARE = 0.05;
    /**
     * How long a cover-up can still come out: four paydays, about nine real hours. It was 90 days, which on a casual server held a
     * cover-up, and what it might cost, over the owner for weeks of real time, since cover-ups are on the calendar.
     */
    public static final int HIDDEN_DAYS = 28;
    /**
     * The chance a cover-up comes out at some point in its {@link #HIDDEN_DAYS}, if the accountant who knows stays in each mood
     * (content to updating their CV) all that time. Covering up breaks even with disclosing at 28%.
     */
    public static final double[] EXPOSED_CHANCES = {0.15, 0.30, 0.60, 0.85};
    /** The mood that counts for an accountant who knows and has left, or whose company has closed: they talk. */
    public static final int GONE = EXPOSED_CHANCES.length - 1;
    /** The mood that counts for an accountant who hasn't had a review yet. */
    public static final int UNREVIEWED = 1;
    /** For a cover-up from a world saved before moods counted, or forced with no accountant: the old chance. */
    public static final int UNKNOWN = -1;
    /** The chance for {@link #UNKNOWN}. */
    public static final double EXPOSED_CHANCE = 0.5;
    /** The chance each day for each mood, which adds up to {@link #EXPOSED_CHANCES} over the whole time. */
    private static final double[] DAILY_CHANCES = java.util.Arrays.stream(EXPOSED_CHANCES).map(Scandal::daily).toArray();
    private static final double DAILY_CHANCE = daily(EXPOSED_CHANCE);
    /** How many wordings the lang file has for a cover-up coming out. */
    public static final int EXPOSED_LINES = 3;

    public static final Codec<Scandal> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("found_day").forGetter(Scandal::foundDay),
            Codec.LONG.fieldOf("base").forGetter(Scandal::baseCents),
            Codec.INT.optionalFieldOf("answer", NO_ANSWER).forGetter(Scandal::answer),
            SavedCodecs.UUID.lenientOptionalFieldOf("accountant").forGetter(Scandal::accountant)
    ).apply(i, Scandal::new));

    private static double daily(double chance) {
        return 1 - Math.pow(1 - chance, 1.0 / HIDDEN_DAYS);
    }

    /** The chance each day that a cover-up comes out while the accountant who knows is in {@code mood}, or {@link #UNKNOWN}. */
    static double dailyChance(int mood) {
        return mood == UNKNOWN ? DAILY_CHANCE : DAILY_CHANCES[Math.clamp(mood, 0, GONE)];
    }

    public boolean coveredUp() {
        return answer == COVER_UP;
    }

    Scandal answered(int answer) {
        return new Scandal(foundDay, baseCents, answer, accountant);
    }

    /** What disclosing costs the company. */
    public long discloseCents() {
        return share(baseCents, DISCLOSE_SHARE);
    }

    /** What covering up costs the company now. */
    public long coverUpCents() {
        return share(baseCents, COVER_UP_SHARE);
    }

    /** What the company and owner pay between them if a cover-up comes out. */
    public long exposedCents() {
        return share(baseCents, EXPOSED_SHARE) + share(baseCents, FINE_SHARE);
    }

    /** What the answer given costs the company now. */
    long costCents() {
        return coveredUp() ? coverUpCents() : discloseCents();
    }

    private static long share(long base, double share) {
        return Math.round(base * share);
    }

    /**
     * A cover-up that may still come out. It's kept with the owner, not the company, so closing the company doesn't escape it:
     * see {@link PlayerCompany.Legacy}. Whether it comes out each day is drawn from its own seed, which never leaves the server.
     *
     * @param companySeed the seed of the company that covered it up, to tell whether that company is still open
     * @param company     its name, for the headline
     * @param day         the day it was covered up
     * @param accountant  the accountant who knows, whose mood decides the chance each day. Empty in worlds saved before that
     */
    public record CoverUp(long companySeed, String company, long day, long baseCents, long seed, Optional<UUID> accountant) {
        public static final Codec<CoverUp> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.LONG.fieldOf("company_seed").forGetter(CoverUp::companySeed),
                Codec.STRING.fieldOf("company").forGetter(CoverUp::company),
                Codec.LONG.fieldOf("day").forGetter(CoverUp::day),
                Codec.LONG.fieldOf("base").forGetter(CoverUp::baseCents),
                Codec.LONG.fieldOf("seed").forGetter(CoverUp::seed),
                SavedCodecs.UUID.lenientOptionalFieldOf("accountant").forGetter(CoverUp::accountant)
        ).apply(i, CoverUp::new));

        /**
         * Whether it comes out today, while the accountant who knows is in {@code mood}. Only the days after it was covered up, up to
         * {@link #HIDDEN_DAYS}, can. Each day's draw is the same whatever the mood, so a happier accountant only ever makes it less
         * likely.
         */
        boolean exposedOn(long today, int mood) {
            long age = today - day;
            return age >= 1 && age <= HIDDEN_DAYS && new SplittableRandom(seed * 31 + today * 1_000_003L).nextDouble() < dailyChance(mood);
        }

        /** Whether it can no longer come out after today. */
        boolean buriedAfter(long today) {
            return today - day >= HIDDEN_DAYS;
        }

        /** The last day it could come out. */
        public long lastDay() {
            return day + HIDDEN_DAYS;
        }

        /** What the company pays if it comes out. */
        long costCents() {
            return share(baseCents, EXPOSED_SHARE);
        }

        /** What the owner is fined if it comes out. */
        long fineCents() {
            return share(baseCents, FINE_SHARE);
        }

        /** Both, which is what's held back from the owner's withdrawals while it might still come out. */
        long exposedCents() {
            return costCents() + fineCents();
        }
    }
}
