package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;

/**
 * Someone on a company's books, or applying to be: a {@link Person} from the exchange's generated {@link Pool} (or a legacy
 * {@link Trader} already on a company's books from an older save). A pool person has no trading account, and their wages go to
 * savings kept beside them in the pool.
 *
 * <p>Skill, greed, loyalty and temperament are hidden and never leave the server. The owner sees the CV (with a deterministic,
 * ~70%-honest habit clue), an optional paid pre-hire reference check, and converging 3-part reviews on payday that sharpen
 * twice as fast with an Accountant. Any person can take any role: temperament decides how they go wrong in it.
 */
public final class Staff {
    public enum Role {
        WORKER("worker", 1.0), MANAGER("manager", 1.8), ACCOUNTANT("accountant", 1.0),
        /**
         * A crew lead, for a company that has grown: each full step of size above the type's opens one place, and that step's hired
         * hands copy its lead instead of the staff. See {@link PlayerCompany#leadPlaces()}.
         */
        LEAD("lead", 1.0);

        final String id;
        /** Their asking pay compared with a worker's. */
        final double payScale;

        Role(String id, double payScale) {
            this.id = id;
            this.payScale = payScale;
        }

        public String id() {
            return id;
        }

        static final Codec<Role> CODEC = SavedCodecs.keyed(values(), Role::id, WORKER);
    }

    /** How many claims a CV can make, from modest to absurd. */
    public static final int CLAIM_TIERS = 4;
    /** Alternate phrasings per CV claim tier so a hiring pool reads with variety while keeping tier tone distinct. */
    public static final int CLAIM_VARIANTS = 4;
    /** How many verdicts a review can give, from dreadful to outstanding. */
    public static final int REVIEW_TIERS = 5;
    /** How many satirical work histories the lang file has (kept for legacy save compatibility). */
    public static final int CV_LINES = 8;
    /** Satirical temperament-hinting habit lines per temperament. */
    public static final int HABIT_LINES_PER_TEMPERAMENT = 4;
    /** Total habit lines across all four temperaments. */
    public static final int HABIT_LINES = Temperament.values().length * HABIT_LINES_PER_TEMPERAMENT;
    /** Before the first review. */
    public static final int NO_REVIEW = -1;
    /** Confidence tiers for converging reviews: Early (0), Forming (1), Settled (2). */
    public static final int CONFIDENCE_TIERS = 3;
    public static final int NO_CONFIDENCE = -1;
    /** Value-for-money tiers: A bargain (0), Earns their keep (1), Pricey (2), Overpaid (3). */
    public static final int VALUE_TIERS = 4;
    public static final int NO_VALUE = -1;
    /** Before role fit unlocks (~2 weeks, or 1 week with an Accountant). */
    public static final String NO_FIT = "";
    /** How many recent weekly review notes are kept per employee so owners can spot patterns. */
    public static final int MAX_WEEKLY_NOTES = 3;
    /** Subtle overview pulse tiers: New (0), Dragging (1), Steady (2), Standout (3). */
    public static final int PULSE_NEW = 0;
    public static final int PULSE_DRAGGING = 1;
    public static final int PULSE_STEADY = 2;
    public static final int PULSE_STANDOUT = 3;
    /** Qualitative crew-share tiers in the Company Report: Light (0), Fair (1), Heavy (2), Carrying (3). */
    public static final int SHARE_TIERS = 4;
    public static final int SHARE_NONE = -1;
    /** Alternate phrasings per weekly note category so consecutive weeks read naturally. */
    public static final int NOTE_VARIANTS = 2;
    private static final Set<String> STEADY_TRADES = Set.of("farmers_coop", "quarry", "trading_post");
    private static final Set<String> LUMPY_TRADES = Set.of("end_expedition", "disruptive_startup");
    /** Reference check tells per temperament (~95% honest). */
    public static final int REFERENCE_TELLS_PER_TEMPERAMENT = 2;
    public static final int REFERENCE_TELLS = Temperament.values().length * REFERENCE_TELLS_PER_TEMPERAMENT;
    /** Unbiased value-for-money tiers from a paid reference check: Worth it (0), About expected (1), Pricey (2). */
    public static final int REFERENCE_VALUE_TIERS = 3;
    /** Expectations / loyalty notes from a paid reference check (0..3). */
    public static final int REFERENCE_LOYALTY_NOTES = 4;
    /** Days between internal role transfers for the same employee. */
    public static final int TRANSFER_COOLDOWN_DAYS = 14;
    /** Days of daily pay a one-off retention bonus costs from the vault. */
    public static final int BONUS_DAYS = 7;
    /** Company-clock days before the same employee can be paid another bonus. */
    public static final int BONUS_COOLDOWN_DAYS = 28;

    /** Mood-cause bitmask flags reported alongside any non-content mood. */
    public static final int CAUSE_UNDERPAID = 1 << 0;
    public static final int CAUSE_BAD_WEEK = 1 << 1;
    public static final int CAUSE_GLOOMY_BOSS = 1 << 2;
    public static final int CAUSE_LOW_SAVINGS = 1 << 3;
    public static final int CAUSE_REFUSED_RAISE = 1 << 4;
    public static final int CAUSE_MISSED_PAYDAY = 1 << 5;
    public static final int CAUSE_DEMOTED = 1 << 6;
    public static final int MOOD_CAUSE_COUNT = 7;

    private static final long HABIT_STREAM = 0x4AB1_7517_C0FFEEL;
    private static final double HABIT_HONEST_SHARE = 0.70;
    private static final long REFERENCE_STREAM = 0x7EF3_73C7_C0FFEEL;
    private static final double REFERENCE_HONEST_SHARE = 0.95;
    private static final double REFERENCE_NOISE = 0.08;

    /** Words-only report from a paid pre-hire reference check. Never leaks raw hidden stats. */
    public record Reference(int temperamentTell, int valueTier, int loyaltyNote) {
    }

    /**
     * Deterministic paid reference check for a candidate at a company. Reveals a ~95%-honest temperament tell, an unbiased
     * value-for-asking-pay tier (zero CV bias, low noise), and a loyalty/expectations note.
     */
    static Reference reference(Person person, BusinessType type, long companySeed) {
        long seed = ((person.id().getMostSignificantBits() * 31 + person.id().getLeastSignificantBits()) ^ REFERENCE_STREAM)
                + companySeed * 31L;
        SplittableRandom random = new SplittableRandom(seed);
        Temperament[] values = Temperament.values();
        Temperament shown = random.nextDouble() < REFERENCE_HONEST_SHARE ? person.temperament()
                : values[(person.temperament().ordinal() + 1 + random.nextInt(values.length - 1)) % values.length];
        int tell = shown.ordinal() * REFERENCE_TELLS_PER_TEMPERAMENT + random.nextInt(REFERENCE_TELLS_PER_TEMPERAMENT);

        long asking = applicant(person, type, Role.WORKER).payCents();
        double payRatio = asking / (double) Math.max(1, type.wageCents());
        double seenSkill = person.skill() * Math.exp(REFERENCE_NOISE * random.nextGaussian());
        double score = seenSkill / Math.max(0.01, payRatio);
        int valueTier = score >= 1.10 ? 0 : score >= 0.85 ? 1 : 2;

        int loyaltyNote = person.greed() >= 0.65 ? 2
                : (person.temperament() == Temperament.STOIC || (person.loyalty() >= 0.65 && person.greed() < 0.55)) ? 0
                : person.loyalty() < 0.35 ? 3 : 1;
        return new Reference(tell, valueTier, loyaltyNote);
    }

    /** All valid role-fit lang key suffixes, for validation and tests. */
    public static List<String> allFitKeys() {
        List<String> keys = new ArrayList<>();
        for (String group : List.of("crew", "manager", "accountant")) {
            for (Temperament temperament : Temperament.values()) {
                keys.add(group + "_" + temperament.id());
            }
        }
        return List.copyOf(keys);
    }

    /** All valid weekly-review note lang key suffixes (under {@code emeraldstreet.staff.note.}), for validation and tests. */
    public static List<String> allNoteKeys() {
        List<String> keys = new ArrayList<>();
        for (String trade : List.of("farmers_coop", "quarry", "trading_post")) {
            for (int tier = 0; tier < REVIEW_TIERS; tier++) {
                for (int v = 0; v < NOTE_VARIANTS; v++) {
                    keys.add("worker_" + trade + "_" + tier + "_" + v);
                }
            }
        }
        for (String trade : List.of("end_expedition", "disruptive_startup")) {
            for (String mode : List.of("dry", "paid")) {
                for (int tier = 0; tier < REVIEW_TIERS; tier++) {
                    for (int v = 0; v < NOTE_VARIANTS; v++) {
                        keys.add("worker_" + trade + "_" + mode + "_" + tier + "_" + v);
                    }
                }
            }
        }
        for (String prefix : List.of("worker_strike", "worker_morale_drag", "worker_maverick_spark",
                "lead_strike", "lead_morale_drag", "lead_trailing", "lead_even", "lead_ahead", "lead_star",
                "manager_strike", "manager_slump", "manager_understaffed", "manager_stoic",
                "manager_0", "manager_1", "manager_2", "manager_3",
                "accountant_strike", "accountant_morale_drag", "accountant_maverick",
                "accountant_0", "accountant_1", "accountant_2", "accountant_3")) {
            for (int v = 0; v < NOTE_VARIANTS; v++) {
                keys.add(prefix + "_" + v);
            }
        }
        keys.add("lead_no_crew");
        keys.add("manager_no_workers");
        return List.copyOf(keys);
    }

    /** One payday's workplace observation for an employee: a lang key suffix, a subtle pulse tier, and whether an Accountant audited it. */
    public record WeeklyNote(String key, int pulse, boolean audited) {
        static final Codec<WeeklyNote> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("key").forGetter(WeeklyNote::key),
                Codec.INT.optionalFieldOf("pulse", PULSE_STEADY).forGetter(WeeklyNote::pulse),
                Codec.BOOL.optionalFieldOf("audited", false).forGetter(WeeklyNote::audited)
        ).apply(i, (key, pulse, audited) -> new WeeklyNote(key == null ? "" : key,
                Math.clamp(pulse, PULSE_DRAGGING, PULSE_STANDOUT), audited)));
    }

    /** Deterministic ~70%-correlated CV habit line index ({@code 0..HABIT_LINES - 1}) for a person. */
    static int habitLine(UUID id, Temperament temperament) {
        SplittableRandom random = new SplittableRandom((id.getMostSignificantBits() * 31 + id.getLeastSignificantBits()) ^ HABIT_STREAM);
        Temperament[] values = Temperament.values();
        Temperament shown = random.nextDouble() < HABIT_HONEST_SHARE ? temperament
                : values[(temperament.ordinal() + 1 + random.nextInt(values.length - 1)) % values.length];
        return shown.ordinal() * HABIT_LINES_PER_TEMPERAMENT + random.nextInt(HABIT_LINES_PER_TEMPERAMENT);
    }

    static String roleFitKey(Role role, Temperament temperament) {
        String group = switch (role) {
            case MANAGER -> "manager";
            case ACCOUNTANT -> "accountant";
            case WORKER, LEAD -> "crew";
        };
        return group + "_" + temperament.id();
    }

    /** Converging review state, recent weekly notes, crew share tier, and payday mood causes. Saved optionally on {@link Staff}. */
    static final class ReviewState {
        static final Codec<ReviewState> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.DOUBLE.optionalFieldOf("obs_error", 0.0).forGetter(r -> r.obsError),
                Codec.INT.optionalFieldOf("weight", 0).forGetter(r -> r.weight),
                Codec.BOOL.optionalFieldOf("audited", false).forGetter(r -> r.audited),
                Codec.INT.optionalFieldOf("output", NO_REVIEW).forGetter(r -> r.output),
                Codec.STRING.optionalFieldOf("fit", NO_FIT).forGetter(r -> r.fit),
                Codec.INT.optionalFieldOf("value", NO_VALUE).forGetter(r -> r.value),
                Codec.INT.optionalFieldOf("mood_causes", 0).forGetter(r -> r.moodCauses),
                WeeklyNote.CODEC.listOf().optionalFieldOf("notes", List.of()).forGetter(r -> r.notes),
                Codec.INT.optionalFieldOf("share_tier", SHARE_NONE).forGetter(r -> r.shareTier)
        ).apply(i, (obsError, weight, audited, output, fit, value, moodCauses, notes, shareTier) -> {
            ReviewState state = new ReviewState();
            state.obsError = Double.isFinite(obsError) ? obsError : 0.0;
            state.weight = Math.max(0, weight);
            state.audited = audited;
            state.output = output >= 0 && output < REVIEW_TIERS ? output : NO_REVIEW;
            state.fit = fit == null ? NO_FIT : fit;
            state.value = value >= 0 && value < VALUE_TIERS ? value : NO_VALUE;
            state.moodCauses = Math.max(0, moodCauses);
            state.notes = new ArrayList<>(notes.stream().filter(n -> !n.key().isEmpty()).limit(MAX_WEEKLY_NOTES).toList());
            state.shareTier = shareTier >= 0 && shareTier < SHARE_TIERS ? shareTier : SHARE_NONE;
            return state;
        }));

        /** Fixed initial N(0,1) observation error drawn on the first review so verdicts converge smoothly rather than flickering. */
        double obsError;
        /** Accumulated review weight (+1 per payday without Accountant, +2 with Accountant). */
        int weight;
        boolean audited;
        int output = NO_REVIEW;
        String fit = NO_FIT;
        int value = NO_VALUE;
        int moodCauses;
        /** Most recent {@link #MAX_WEEKLY_NOTES} payday performance notes, newest first. */
        List<WeeklyNote> notes = new ArrayList<>();
        /** Qualitative share of the crew's weekly output (workers only), or {@link #SHARE_NONE}. */
        int shareTier = SHARE_NONE;
    }

    /** Saved as {@code person}. Staff from before the pool were all traders, and saved as {@code trader}. */
    private static final com.mojang.serialization.MapCodec<UUID> PERSON = Codec.mapEither(SavedCodecs.UUID.fieldOf("person"), SavedCodecs.UUID.fieldOf("trader"))
            .xmap(either -> either.map(id -> id, id -> id), com.mojang.datafixers.util.Either::left);

    static final Codec<Staff> CODEC = RecordCodecBuilder.create(i -> i.group(
            PERSON.forGetter(Staff::person),
            Codec.STRING.fieldOf("name").forGetter(Staff::name),
            Temperament.CODEC.fieldOf("personality").forGetter(s -> s.temperament),
            Role.CODEC.fieldOf("role").forGetter(s -> s.role),
            Codec.DOUBLE.fieldOf("skill").forGetter(s -> s.skill),
            Codec.DOUBLE.fieldOf("claim").forGetter(s -> s.claim),
            Codec.LONG.fieldOf("pay").forGetter(Staff::payCents),
            Codec.LONG.optionalFieldOf("hired_day", -1L).forGetter(Staff::hiredDay),
            Codec.INT.optionalFieldOf("review", NO_REVIEW).forGetter(Staff::review),
            Codec.INT.optionalFieldOf("cv_line", 0).forGetter(Staff::cvLine),
            Codec.LONG.optionalFieldOf("owed", 0L).forGetter(Staff::owedCents),
            Spirits.CODEC.optionalFieldOf("spirits").forGetter(s -> java.util.Optional.of(s.spirits)),
            Codec.LONG.optionalFieldOf("approached_day", (long) -Offer.MEMORY_DAYS).forGetter(s -> s.approachedDay),
            ReviewState.CODEC.optionalFieldOf("review_state").forGetter(s -> java.util.Optional.of(s.reviewState)),
            Codec.LONG.optionalFieldOf("transferred_day", (long) -TRANSFER_COOLDOWN_DAYS).forGetter(Staff::transferredDay),
            Codec.LONG.optionalFieldOf("severance_floor", 0L).forGetter(Staff::severanceFloor)
    ).apply(i, (person, name, temperament, role, skill, claim, pay, hired, review, cvLine, owed, spirits, approached, reviewState, transferred, severanceFloor) -> {
        Staff staff = new Staff(person, name, temperament, role, skill, claim, pay, hired, review, cvLine, owed);
        spirits.ifPresent(saved -> staff.spirits = saved);
        staff.approachedDay = approached;
        reviewState.ifPresentOrElse(saved -> staff.reviewState = saved, () -> staff.reviewState.output = review);
        staff.transferredDay = transferred;
        staff.severanceFloor = Math.max(0L, severanceFloor);
        return staff;
    }));

    private final UUID person;
    private final String name;
    /** Hidden, and only shows in how they do the job. */
    final Temperament temperament;
    private Role role;
    /** How productive they really are, around 1. Hidden. */
    final double skill;
    /** What their CV says their skill is. Hidden too, since only the words drawn from it are shown. */
    final double claim;
    private long payCents;
    private long hiredDay;
    private int review;
    private final int cvLine;
    /** Pay earned since the last payday. */
    private long owed;
    /** How they feel about the job. Staff from before morale start with none, and take their target on their first day. */
    Spirits spirits = new Spirits();
    /** The last day a rival's offer to them was declined, matched or taken up. They're left alone for {@link Offer#MEMORY_DAYS} after. */
    private long approachedDay = -Offer.MEMORY_DAYS;
    /** Converging 3-part review state and payday mood causes. */
    ReviewState reviewState = new ReviewState();
    /** The last company-clock day they transferred roles. Must wait {@link #TRANSFER_COOLDOWN_DAYS} before transferring again. */
    private long transferredDay = -TRANSFER_COOLDOWN_DAYS;
    /** Pre-demotion pay preserved during the transfer cooldown so demote-then-fire cannot dodge severance. */
    private long severanceFloor;

    private Staff(UUID person, String name, Temperament temperament, Role role, double skill, double claim, long payCents, long hiredDay,
                  int review, int cvLine, long owed) {
        this.person = person;
        this.name = name;
        this.temperament = temperament;
        this.role = role;
        this.skill = skill;
        this.claim = claim;
        this.payCents = payCents;
        this.hiredDay = hiredDay;
        this.review = review;
        this.cvLine = cvLine;
        this.owed = owed;
    }

    /**
     * Someone applying for a role. Their CV is the type's usual exaggeration of their real skill, and the same every time
     * they apply to that type of business, so that asking again doesn't get a better story.
     */
    static Staff applicant(Person person, BusinessType type, Role role) {
        UUID id = person.id();
        SplittableRandom cv = new SplittableRandom((id.getMostSignificantBits() ^ id.getLeastSignificantBits()) * 31 + type.id().hashCode());
        double claim = person.skill() * Math.exp(type.cvBias() + type.cvNoise() * cv.nextGaussian());
        long pay = Math.max(1, Math.round(type.wageCents() * role.payScale * Math.pow(claim, 0.7) * (0.85 + 0.3 * person.greed())));
        return new Staff(id, person.name(), person.temperament(), role, person.skill(), claim, pay, -1, NO_REVIEW, person.cvLine(), 0);
    }

    /**
     * Someone poached from another company, on the pay they were offered. They start afresh, as any new hire does, and rivals leave
     * them alone for {@link Offer#MEMORY_DAYS}, as they would have if they'd stayed.
     */
    static Staff poached(Person person, BusinessType type, Role role, long payCents, long day) {
        Staff staff = applicant(person, type, role);
        staff.payCents = payCents;
        staff.approachedDay = day;
        return staff;
    }

    /** A log-normal with a mean of 1. */
    static double logNormal(SplittableRandom random, double sigma) {
        return Math.exp(sigma * random.nextGaussian() - sigma * sigma / 2);
    }

    /** The {@link Person}'s ID, which for a trader is also their account's. */
    public UUID person() {
        return person;
    }

    public String name() {
        return name;
    }

    public Role role() {
        return role;
    }

    /** A day's pay. */
    public long payCents() {
        return payCents;
    }

    /** What a one-off bonus costs from the vault: {@link #BONUS_DAYS} days of their current pay. */
    public long bonusCents() {
        return Math.multiplyExact(payCents, BONUS_DAYS);
    }

    /** The last company-clock day they received a bonus, or {@code -BONUS_COOLDOWN_DAYS} if never. */
    public long bonusDay() {
        return spirits.bonusDay;
    }

    /** Days remaining on the bonus cooldown, or 0 if eligible now. */
    public int bonusCooldownDays(long day) {
        return hiredDay < 0 ? BONUS_COOLDOWN_DAYS : (int) Math.max(0, BONUS_COOLDOWN_DAYS - (day - spirits.bonusDay));
    }

    /** Whether they can be paid a one-off bonus on this company-clock day. */
    public boolean canBonus(long day) {
        return hiredDay >= 0 && day - spirits.bonusDay >= BONUS_COOLDOWN_DAYS;
    }

    /** The day they started, or -1 for an applicant. */
    public long hiredDay() {
        return hiredDay;
    }

    /** The last company-clock day they transferred roles, or {@code -TRANSFER_COOLDOWN_DAYS} if never transferred. */
    public long transferredDay() {
        return transferredDay;
    }

    long severanceFloor() {
        return severanceFloor;
    }

    /** Daily pay rate used for severance, keeping a demoted employee's higher prior rate during the cooldown. */
    long severancePayCents(long day) {
        return day - transferredDay < TRANSFER_COOLDOWN_DAYS ? Math.max(payCents, severanceFloor) : payCents;
    }

    /** Days remaining on the role-transfer cooldown, or 0 if eligible now. */
    public int transferCooldownDays(long day) {
        return hiredDay < 0 ? TRANSFER_COOLDOWN_DAYS : (int) Math.max(0, TRANSFER_COOLDOWN_DAYS - (day - transferredDay));
    }

    /** Whether their role-transfer cooldown has elapsed on this company-clock day. */
    public boolean canTransfer(long day) {
        return hiredDay >= 0 && day - transferredDay >= TRANSFER_COOLDOWN_DAYS;
    }

    /**
     * Reassigns this employee to {@code newRole}, scaling pay and expectations by the role pay-scale ratio, lifting morale
     * on promotion or hurting it on demotion, preserving pre-demotion severance during cooldown, and resetting role-fit
     * while keeping known output.
     */
    void transfer(Role newRole, long day) {
        if (newRole.payScale < role.payScale) {
            severanceFloor = Math.max(severancePayCents(day), payCents);
        } else if (day - transferredDay >= TRANSFER_COOLDOWN_DAYS) {
            severanceFloor = 0;
        }
        double ratio = newRole.payScale / role.payScale;
        long newPay = Math.max(1, Math.round(payCents * ratio));
        if (spirits.baseline > 0) {
            spirits.baseline = Math.max(1, Math.round(spirits.baseline * ratio));
        }
        if (spirits.expected > 0) {
            spirits.expected = Math.max(1.0, spirits.expected * ratio);
        }
        if (newRole.payScale > role.payScale) {
            spirits.morale = Math.min(1, morale() + PROMOTION_LIFT);
        } else if (newRole.payScale < role.payScale) {
            spirits.morale = Math.max(0, morale() - DEMOTION_HIT);
        }
        payCents = newPay;
        role = newRole;
        transferredDay = day;
        reviewState.fit = NO_FIT;
        reviewState.shareTier = SHARE_NONE;
    }

    public int review() {
        return review;
    }

    public int cvLine() {
        return cvLine;
    }

    /** Which temperament-hinting CV habit line (~70% correlated with true temperament) they show. */
    public int habitLine() {
        return habitLine(person, temperament);
    }

    public int reviewWeight() {
        return reviewState.weight;
    }

    /** Confidence tier for the converging review: 0 (Early), 1 (Forming), 2 (Settled), or {@link #NO_CONFIDENCE}. */
    public int confidenceTier() {
        if (reviewState.weight <= 0) {
            return NO_CONFIDENCE;
        }
        return reviewState.weight < 2 ? 0 : reviewState.weight < 5 ? 1 : 2;
    }

    public boolean audited() {
        return reviewState.audited;
    }

    /** Role-fit lang key suffix once unlocked ({@code weight >= 2}), or {@link #NO_FIT}. */
    public String fitKey() {
        return reviewState.fit;
    }

    /** Value-for-money tier (0 = bargain .. 3 = overpaid), or {@link #NO_VALUE} before the first review. */
    public int valueTier() {
        return reviewState.value;
    }

    /** Bitmask of {@code CAUSE_*} flags explaining any non-content mood at the latest payday. */
    public int moodCauses() {
        return reviewState.moodCauses;
    }

    /** Most recent weekly performance notes, newest first (at most {@link #MAX_WEEKLY_NOTES}). */
    public List<WeeklyNote> weeklyNotes() {
        return List.copyOf(reviewState.notes);
    }

    /** Qualitative share of the crew's weekly output ({@code 0..SHARE_TIERS - 1}), or {@link #SHARE_NONE}. */
    public int shareTier() {
        return reviewState.shareTier;
    }

    /** Pulse of the latest weekly review, or {@link #PULSE_NEW} before the first review. */
    public int latestPulse() {
        return reviewState.notes.isEmpty() ? PULSE_NEW : reviewState.notes.getFirst().pulse();
    }

    public long owedCents() {
        return owed;
    }

    /** What the CV boasts, in words. Even an honest CV claims a little more than the truth. */
    public int claimTier() {
        return claim < 0.85 ? 0 : claim < 1.1 ? 1 : claim < 1.4 ? 2 : 3;
    }

    /** Lang key for a CV claim, picking a deterministic wording variant within the tier from the person's ID. */
    public static String claimKey(int tier, String personId) {
        int t = Math.clamp(tier, 0, CLAIM_TIERS - 1);
        int h = personId == null ? 0 : personId.hashCode();
        h ^= (h >>> 16);
        int v = Math.floorMod(h, CLAIM_VARIANTS);
        return v == 0 ? "emeraldstreet.staff.claim." + t : "emeraldstreet.staff.claim." + t + "_" + v;
    }

    void hire(long day) {
        hiredDay = day;
        transferredDay = -TRANSFER_COOLDOWN_DAYS;
        severanceFloor = 0;
        spirits = new Spirits();
        spirits.morale = START_MORALE;
        reviewState = new ReviewState();
        review = NO_REVIEW;
    }

    void accrue() {
        owed += payCents;
    }

    /** Clears what they're owed and returns it, for paying them or for a payday the vault couldn't cover. */
    long takeOwed() {
        long taken = owed;
        owed = 0;
        return taken;
    }

    /** How their temperament does each job. Hidden. */
    Traits traits() {
        return Traits.of(temperament);
    }

    /** How much of a usual manager's boost they give. */
    double managerFactor(boolean doingWell) {
        return traits().manager(doingWell);
    }

    /** How much of a usual accountant's saving they find. */
    double savingFactor() {
        return traits().saving();
    }

    /** How likely their books are to turn out creative, against the usual. */
    double fraudFactor() {
        return traits().fraud();
    }

    /**
     * Convenience wrapper for single-employee review tests: observes skill and writes a standalone weekly note assuming normal
     * team conditions.
     */
    void writeReview(BusinessType type, boolean accountant, SplittableRandom random) {
        double seen = observeSkill(accountant, random);
        double work = workFactor();
        recordWeeklyNote(type, accountant, seen, work, false, true, true, 4, seen * work, random);
    }

    /**
     * First pass on payday: advances review confidence (+1 without Accountant, +2 with Accountant), shrinks the initial
     * observation error, and returns this week's noisy observed skill (with light week-to-week fluctuation). Never leaks raw skill.
     */
    double observeSkill(boolean accountant, SplittableRandom random) {
        if (reviewState.weight == 0) {
            reviewState.obsError = random.nextGaussian();
        }
        reviewState.weight += accountant ? 2 : 1;
        reviewState.audited = accountant;
        double noise = 0.30 * Math.exp(-reviewState.weight / 4.0);
        double seenSkill = skill * Math.exp(reviewState.obsError * noise);
        int output = seenSkill < 0.7 ? 0 : seenSkill < 0.9 ? 1 : seenSkill < 1.1 ? 2 : seenSkill < 1.35 ? 3 : 4;
        review = output;
        reviewState.output = output;
        if (reviewState.weight >= 2) {
            reviewState.fit = roleFitKey(role, temperament);
        }
        double weeklyNoise = reviewState.weight < 2 ? 0.08 : reviewState.weight < 5 ? 0.05 : 0.03;
        return seenSkill * Math.exp(weeklyNoise * random.nextGaussian());
    }

    /**
     * Second pass on payday: records a live, business-flavored weekly performance note and (for workers) a qualitative crew share
     * tier using only noisy observed output and live working conditions (morale, strikes, slumps, staffing, and whether revenue
     * landed this week).
     */
    void recordWeeklyNote(BusinessType type, boolean accountant, double seen, double workMultiplier, boolean striking,
                          boolean doingWell, boolean hadRevenue, int workerCount, double avgWorkerEff, SplittableRandom random) {
        double expectedPay = Math.max(1.0, type.wageCents() * role.payScale);
        double payRatio = payCents / expectedPay;
        double valueScore = seen / Math.max(0.01, payRatio);
        reviewState.value = valueScore >= 1.15 ? 0 : valueScore >= 0.85 ? 1 : valueScore >= 0.65 ? 2 : 3;

        double eff = seen * workMultiplier;
        boolean moraleDragged = !striking && morale() < 0.45 && seen >= 0.95 && workMultiplier < 0.95;
        String key;
        int pulse;

        switch (role) {
            case WORKER -> {
                double rel = avgWorkerEff > 0 ? eff / avgWorkerEff : eff;
                double shareScore = workerCount <= 1 ? eff : 0.5 * rel + 0.5 * eff;
                reviewState.shareTier = shareScore < 0.78 ? 0 : shareScore < 1.10 ? 1 : shareScore < 1.32 ? 2 : 3;
                if (striking) {
                    key = pickKey("worker_strike", random);
                    pulse = PULSE_DRAGGING;
                } else if (moraleDragged) {
                    key = pickKey("worker_morale_drag", random);
                    pulse = PULSE_DRAGGING;
                } else if (reviewState.weight >= 2 && temperament == Temperament.MAVERICK && morale() >= USUAL_MORALE
                        && eff >= 1.15 && random.nextDouble() < 0.45) {
                    key = pickKey("worker_maverick_spark", random);
                    pulse = PULSE_STANDOUT;
                } else {
                    int tier = eff < 0.72 ? 0 : eff < 0.92 ? 1 : eff < 1.12 ? 2 : eff < 1.35 ? 3 : 4;
                    pulse = tier <= 1 ? PULSE_DRAGGING : tier >= 3 ? PULSE_STANDOUT : PULSE_STEADY;
                    String prefix;
                    if (LUMPY_TRADES.contains(type.id())) {
                        prefix = "worker_" + type.id() + "_" + (hadRevenue ? "paid" : "dry") + "_" + tier;
                    } else {
                        String trade = STEADY_TRADES.contains(type.id()) ? type.id() : "quarry";
                        prefix = "worker_" + trade + "_" + tier;
                    }
                    key = pickKey(prefix, random);
                }
            }
            case LEAD -> {
                reviewState.shareTier = SHARE_NONE;
                if (workerCount == 0) {
                    key = "lead_no_crew";
                    pulse = PULSE_DRAGGING;
                } else if (striking) {
                    key = pickKey("lead_strike", random);
                    pulse = PULSE_DRAGGING;
                } else if (moraleDragged) {
                    key = pickKey("lead_morale_drag", random);
                    pulse = PULSE_DRAGGING;
                } else {
                    double ratio = avgWorkerEff > 0 ? eff / avgWorkerEff : eff;
                    if (ratio < 0.85) {
                        key = pickKey("lead_trailing", random);
                        pulse = PULSE_DRAGGING;
                    } else if (ratio < 1.15) {
                        key = pickKey("lead_even", random);
                        pulse = PULSE_STEADY;
                    } else if (ratio < 1.38) {
                        key = pickKey("lead_ahead", random);
                        pulse = PULSE_STANDOUT;
                    } else {
                        key = pickKey("lead_star", random);
                        pulse = PULSE_STANDOUT;
                    }
                }
            }
            case MANAGER -> {
                reviewState.shareTier = SHARE_NONE;
                double factor = managerFactor(doingWell);
                double effBoost = seen * workMultiplier * factor;
                if (workerCount == 0) {
                    key = "manager_no_workers";
                    pulse = PULSE_DRAGGING;
                } else if (striking) {
                    key = pickKey("manager_strike", random);
                    pulse = PULSE_DRAGGING;
                } else if (factor < 0) {
                    key = pickKey("manager_slump", random);
                    pulse = PULSE_DRAGGING;
                } else if (workerCount < PlayerCompany.MANAGER_FULL_TEAM && random.nextDouble() < 0.55) {
                    key = pickKey("manager_understaffed", random);
                    pulse = effBoost < 0.55 ? PULSE_DRAGGING : PULSE_STEADY;
                } else if (reviewState.weight >= 2 && traits().gloomsOthers() && random.nextDouble() < 0.45) {
                    key = pickKey("manager_stoic", random);
                    pulse = PULSE_STEADY;
                } else {
                    int tier = effBoost < 0.55 ? 0 : effBoost < 0.90 ? 1 : effBoost < 1.25 ? 2 : 3;
                    pulse = tier == 0 ? PULSE_DRAGGING : tier >= 3 ? PULSE_STANDOUT : PULSE_STEADY;
                    key = pickKey("manager_" + tier, random);
                }
            }
            case ACCOUNTANT -> {
                reviewState.shareTier = SHARE_NONE;
                if (striking) {
                    key = pickKey("accountant_strike", random);
                    pulse = PULSE_DRAGGING;
                } else if (moraleDragged) {
                    key = pickKey("accountant_morale_drag", random);
                    pulse = PULSE_DRAGGING;
                } else if (reviewState.weight >= 2 && temperament == Temperament.MAVERICK && random.nextDouble() < 0.45) {
                    key = pickKey("accountant_maverick", random);
                    pulse = PULSE_STEADY;
                } else {
                    double effSaving = Math.min(1.5, seen) * savingFactor() * workMultiplier;
                    int tier = effSaving < 0.70 ? 0 : effSaving < 1.00 ? 1 : effSaving < 1.35 ? 2 : 3;
                    pulse = tier == 0 ? PULSE_DRAGGING : tier >= 3 ? PULSE_STANDOUT : PULSE_STEADY;
                    key = pickKey("accountant_" + tier, random);
                }
            }
            default -> {
                key = pickKey("worker_quarry_2", random);
                pulse = PULSE_STEADY;
            }
        }

        List<WeeklyNote> updated = new ArrayList<>(MAX_WEEKLY_NOTES);
        updated.add(new WeeklyNote(key, pulse, accountant));
        for (int i = 0; i < reviewState.notes.size() && updated.size() < MAX_WEEKLY_NOTES; i++) {
            updated.add(reviewState.notes.get(i));
        }
        reviewState.notes = updated;
    }

    /** Picks a variant suffix ({@code _0} or {@code _1}), alternating away from last week's exact phrasing when possible. */
    private String pickKey(String prefix, SplittableRandom random) {
        int variant = random.nextInt(NOTE_VARIANTS);
        String candidate = prefix + "_" + variant;
        if (!reviewState.notes.isEmpty() && reviewState.notes.getFirst().key().equals(candidate)) {
            variant = (variant + 1) % NOTE_VARIANTS;
            candidate = prefix + "_" + variant;
        }
        return candidate;
    }

    /** Records the deterministic drivers behind a non-content mood at payday, or clears them when content. */
    void recordMoodCauses(long day, boolean doingWell, boolean bearManager, Outlook outlook, int missedPaydays) {
        if (spirits.mood < 1) {
            reviewState.moodCauses = 0;
            return;
        }
        int mask = 0;
        if (payCents < wanted(outlook)) {
            mask |= CAUSE_UNDERPAID;
        }
        if (!doingWell) {
            mask |= CAUSE_BAD_WEEK;
        }
        if (bearManager) {
            mask |= CAUSE_GLOOMY_BOSS;
        }
        if (outlook.savings() < NEEDY_SAVINGS) {
            mask |= CAUSE_LOW_SAVINGS;
        }
        if (day - spirits.refusedDay < REFUSAL_MEMORY) {
            mask |= CAUSE_REFUSED_RAISE;
        }
        if (missedPaydays > 0) {
            mask |= CAUSE_MISSED_PAYDAY;
        }
        if (day - transferredDay < TRANSFER_COOLDOWN_DAYS && severanceFloor > payCents) {
            mask |= CAUSE_DEMOTED;
        }
        reviewState.moodCauses = mask;
    }

    // Morale. Nothing here is random, so nobody quits by bad luck.

    /** How many moods a review can report, from content to looking for the door. */
    public static final int MOOD_TIERS = 4;
    /** The worst mood, which is the warning before someone quits. */
    public static final int LEAVING = MOOD_TIERS - 1;
    public static final int NO_MOOD = -1;
    public static final int NO_ANSWER = 0;
    public static final int GRANTED = 1;
    public static final int REFUSED = 2;
    /** What a request left unanswered until payday comes to. It's treated exactly as a refusal. */
    static final int IGNORED = 3;
    /** Days after a refusal before they ask again, and before a walkout stops counting as being driven out. */
    public static final int REFUSAL_MEMORY = 28;

    static final double START_MORALE = 0.7;
    /** What morale settles at, paid what they expect at a company that's neither thriving nor struggling. */
    private static final double SETTLED = 0.65;
    private static final double PAY_WEIGHT = 3.0;
    /** Morale closes this share of the gap to its target each day, so a bad week shows and doesn't vanish overnight. */
    private static final double DAILY_SHARE = 1.0 / 14;
    private static final double COMPANY_MOOD = 0.05;
    private static final double BEAR_MANAGER_GLOOM = 0.05;
    /** What they expect grows by this share of their starting pay each month, plus greed times the next. */
    private static final double GROWTH = 0.01;
    private static final double GREEDY_GROWTH = 0.02;
    /** And stops growing at this many times their starting pay, plus greed times the next. */
    private static final double CEILING = 1.03;
    private static final double GREEDY_CEILING = 0.1;
    /** Below this share of their stake, their savings are gone and they need more money. */
    static final double NEEDY_SAVINGS = 0.5;
    /** A trend chaser's week of trading that made this share of their stake makes the job feel beneath them. */
    static final double WINDFALL = 0.5;
    private static final double WINDFALL_HIT = 0.2;
    private static final double MISSED_HIT = 0.3;
    private static final double REFUSED_HIT = 0.1;
    private static final double BONUS_LIFT = 0.15;
    private static final double PROMOTION_LIFT = 0.08;
    private static final double DEMOTION_HIT = 0.15;
    /** They ask for a raise only when paid less than this share of what they want. */
    private static final double ASK_SHARE = 0.95;
    private static final double GREEDY_ASK = 0.05;
    /** How much better or worse than usual someone works, per unit of morale away from the usual. */
    private static final double WORK_EFFECT = 0.5;
    private static final double USUAL_MORALE = 0.6;

    /**
     * What a member of staff brings from their own life: their hidden greed and loyalty, and how their trading is going.
     *
     * @param savings     what their account is worth, as a share of the stake they started with, or a pool person's savings as a
     *                    share of {@link Pool#COMFORTABLE_CENTS}
     * @param weeksTraded how many weeks are on their record, or -1 if it's unknown or they don't trade
     * @param latestWeek  their latest week's trading profit, as a share of their stake
     */
    public record Outlook(double greed, double loyalty, double savings, long weeksTraded, double latestWeek) {
        public static final Outlook USUAL = new Outlook(0.5, 0.5, 1, -1, 0);

        static Outlook of(Trader trader, long worth) {
            List<Long> weeks = trader.record().recentWeeks();
            double stake = Math.max(1, trader.stakeCents);
            return new Outlook(trader.person().greed(), trader.person().loyalty(), worth / stake, trader.record().weeksTraded(),
                    weeks.isEmpty() ? 0 : weeks.getLast() / stake);
        }

        /** Someone from the pool, who has savings and no trading. */
        static Outlook of(Person person, long savingsCents) {
            return new Outlook(person.greed(), person.loyalty(), savingsCents / (double) Pool.COMFORTABLE_CENTS, -1, 0);
        }
    }

    /** What they feel, expect and have asked for. All hidden apart from the mood in words and the request. */
    static final class Spirits {
        static final Codec<Spirits> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.DOUBLE.optionalFieldOf("morale", -1.0).forGetter(s -> s.morale),
                Codec.LONG.optionalFieldOf("baseline", 0L).forGetter(s -> s.baseline),
                Codec.DOUBLE.optionalFieldOf("expected", 0.0).forGetter(s -> s.expected),
                Codec.LONG.optionalFieldOf("request", 0L).forGetter(s -> s.request),
                Codec.INT.optionalFieldOf("answer", NO_ANSWER).forGetter(s -> s.answer),
                Codec.LONG.optionalFieldOf("refused_day", (long) -REFUSAL_MEMORY).forGetter(s -> s.refusedDay),
                Codec.INT.optionalFieldOf("leaving_paydays", 0).forGetter(s -> s.leavingPaydays),
                Codec.INT.optionalFieldOf("mood", NO_MOOD).forGetter(s -> s.mood),
                Codec.LONG.optionalFieldOf("weeks_seen", -1L).forGetter(s -> s.weeksSeen),
                Codec.LONG.optionalFieldOf("bonus_day", (long) -BONUS_COOLDOWN_DAYS).forGetter(s -> s.bonusDay)
        ).apply(i, (morale, baseline, expected, request, answer, refused, leaving, mood, seen, bonusDay) -> {
            Spirits spirits = new Spirits();
            spirits.morale = morale < 0 ? -1 : Math.min(1, morale);
            spirits.baseline = baseline;
            spirits.expected = expected;
            spirits.request = Math.max(0, request);
            spirits.answer = answer == GRANTED || answer == REFUSED ? answer : NO_ANSWER;
            spirits.refusedDay = refused;
            spirits.leavingPaydays = Math.max(0, leaving);
            spirits.mood = mood >= 0 && mood < MOOD_TIERS ? mood : NO_MOOD;
            spirits.weeksSeen = seen;
            spirits.bonusDay = bonusDay;
            return spirits;
        }));

        /** From 0 to 1, or -1 before their first day under morale. */
        double morale = -1;
        /** Their pay when they started feeling anything, which is what their expectations grow from. */
        long baseline;
        /** A day's pay they think they're worth, in cents. */
        double expected;
        /** The pay they've asked for, or 0. */
        long request;
        int answer = NO_ANSWER;
        long refusedDay = -REFUSAL_MEMORY;
        /** Paydays in a row their mood has been {@link #LEAVING}. */
        int leavingPaydays;
        int mood = NO_MOOD;
        /** How many weeks of their trading record they've already reacted to. */
        long weeksSeen = -1;
        /** The last company-clock day they received a one-off bonus. */
        long bonusDay = -BONUS_COOLDOWN_DAYS;
    }

    /** Their mood in the latest review, from 0 (content) to {@link #LEAVING}, or {@link #NO_MOOD} before the first. */
    public int mood() {
        return spirits.mood;
    }

    /** A day's pay they've asked for, or 0 if they haven't. */
    public long requestCents() {
        return spirits.request;
    }

    /** What the owner has said to the request so far. Nothing happens until payday, and nothing said counts as no. */
    public int answer() {
        return spirits.answer;
    }

    /** Hidden. Only for the server and tests. */
    double morale() {
        return spirits.morale < 0 ? USUAL_MORALE : spirits.morale;
    }

    /** How much more or less than usual they get done, for every role. Mavericks bring extra energy as content crew/leads. */
    double workFactor() {
        double morale = morale();
        double base = 1 + WORK_EFFECT * (morale - USUAL_MORALE);
        if ((role == Role.WORKER || role == Role.LEAD) && morale >= USUAL_MORALE) {
            base *= traits().contentBoost();
        }
        return base;
    }

    /** A miserable accountant is more tempted to make the numbers look better. */
    double unhappyFraudFactor() {
        return Math.max(0, 1 + USUAL_MORALE - morale());
    }

    /** The pay they want now, which is more while they've lost their savings. */
    double wanted(Outlook outlook) {
        double needs = outlook.savings() >= NEEDY_SAVINGS ? 1 : traits().needy();
        return spirits.expected * needs;
    }

    /** Where their morale is heading, given their pay, the company and their own life. */
    double target(boolean doingWell, boolean bearManager, Outlook outlook) {
        double target = SETTLED + PAY_WEIGHT * Math.log(payCents / Math.max(1, wanted(outlook)));
        target += (doingWell ? COMPANY_MOOD : -COMPANY_MOOD) * traits().companyMood();
        target -= traits().gloom();
        if (bearManager) {
            target -= BEAR_MANAGER_GLOOM;
        }
        return Math.clamp(target, 0, 1);
    }

    /**
     * A day at work: what they expect grows a little, and their morale moves part of the way to where it's heading.
     *
     * @param bearManager whether a permabear other than them is managing
     */
    void feel(boolean doingWell, boolean bearManager, Outlook outlook) {
        if (spirits.baseline <= 0) {
            spirits.baseline = payCents;
        }
        if (spirits.expected <= 0) {
            spirits.expected = payCents;
        }
        double growth = (GROWTH + GREEDY_GROWTH * outlook.greed()) * traits().expectations();
        double ceiling = spirits.baseline * (CEILING + GREEDY_CEILING * outlook.greed());
        spirits.expected = Math.max(spirits.expected, Math.min(ceiling, spirits.expected + spirits.baseline * growth / PlayerCompany.DAYS_PER_MONTH));

        double target = target(doingWell, bearManager, outlook);
        spirits.morale = spirits.morale < 0 ? target : spirits.morale + (target - spirits.morale) * DAILY_SHARE;
        if (outlook.weeksTraded() >= 0) {
            boolean windfall = spirits.weeksSeen >= 0 && outlook.weeksTraded() > spirits.weeksSeen && outlook.latestWeek() >= WINDFALL;
            if (windfall && traits().envious()) {
                // Why work for someone else, when the market is this easy?
                spirits.morale -= WINDFALL_HIT;
            }
            spirits.weeksSeen = outlook.weeksTraded();
        }
        spirits.morale = Math.clamp(spirits.morale, 0, 1);
    }

    void missedPayday() {
        spirits.morale = Math.max(0, morale() - MISSED_HIT);
    }

    /** The owner's answer, which they hear on payday. It can be changed until then. */
    boolean answerRequest(boolean grant) {
        if (spirits.request == 0) {
            return false;
        }
        spirits.answer = grant ? GRANTED : REFUSED;
        return true;
    }

    /**
     * Payday brings the answer to any request. A granted raise is paid from tomorrow, and silence is taken as no, exactly as a
     * refusal is, so an owner who never reads the Terminal is never better off for it.
     *
     * @return {@link #GRANTED}, {@link #REFUSED} or {@link #IGNORED}, or {@link #NO_ANSWER} if they hadn't asked
     */
    int settleRequest(long day) {
        if (spirits.request == 0) {
            return NO_ANSWER;
        }
        int answer = spirits.answer == GRANTED ? GRANTED : REFUSED;
        if (answer == GRANTED) {
            grant(spirits.request);
        } else {
            refuse(day);
        }
        boolean silent = spirits.answer == NO_ANSWER;
        spirits.request = 0;
        spirits.answer = NO_ANSWER;
        return silent ? IGNORED : answer;
    }

    /** A raise granted, to their request or their demand on strike. */
    void grant(long cents) {
        payCents = cents;
        spirits.morale = Math.min(1, morale() + traits().raiseLift());
    }

    /** A raise refused, or met with silence, which is the same. */
    void refuse(long day) {
        spirits.morale = Math.max(0, morale() - REFUSED_HIT);
        spirits.refusedDay = day;
    }

    /** Whether they'd come out on strike: disgruntled or worse, and not a permabear, who expected nothing better. */
    boolean wouldStrike() {
        return !traits().stoic() && spirits.mood >= Strike.STRIKING_MOOD;
    }

    /** What they'd ask in a raise request, which is what they demand on strike. */
    long demand(Outlook outlook) {
        return Math.max(payCents + 1, Math.round(wanted(outlook) * (1 + GREEDY_ASK * outlook.greed())));
    }

    /** A one-off bonus lifts morale temporarily without raising daily pay, and improves a reviewed mood right away if it crosses a tier. */
    void giveBonus(long day) {
        spirits.morale = Math.min(1, morale() + BONUS_LIFT);
        spirits.bonusDay = day;
        if (spirits.mood != NO_MOOD) {
            int mood = moodFor(spirits.morale);
            if (mood < spirits.mood) {
                spirits.mood = mood;
                if (mood < LEAVING) {
                    spirits.leavingPaydays = 0;
                }
                if (mood == 0) {
                    reviewState.moodCauses = 0;
                }
            }
        }
    }

    private static int moodFor(double morale) {
        return morale >= 0.6 ? 0 : morale >= 0.45 ? 1 : morale >= 0.3 ? 2 : LEAVING;
    }

    /** Puts their mood into words for the review, and returns whether they've just started looking for the door. */
    boolean writeMood() {
        int mood = moodFor(morale());
        boolean started = mood == LEAVING && spirits.mood != LEAVING;
        spirits.mood = mood;
        spirits.leavingPaydays = mood == LEAVING ? spirits.leavingPaydays + 1 : 0;
        return started;
    }

    /**
     * Whether they walk out today. Only after their mood has said so at an earlier payday, and the more loyal they are the longer
     * they stay. Permabears expected nothing better, so they never leave over it.
     */
    boolean quits(Outlook outlook) {
        int patience = 1 + Math.min(2, (int) (outlook.loyalty() * 3));
        return !traits().stoic() && spirits.mood == LEAVING && spirits.leavingPaydays > patience;
    }

    /** Whether they were refused, or ignored, recently enough that a walkout now is the owner's doing. */
    boolean drivenOut(long day) {
        return day - spirits.refusedDay < REFUSAL_MEMORY;
    }

    // Poaching. Like morale, nothing here is random.

    /** How far an offer must beat their pay to tempt them, before loyalty and mood. */
    private static final double TEMPTED_BY = 1.15;
    /** How much more a loyal one needs, times their loyalty. */
    private static final double LOYAL_TEMPT = 0.35;
    /** How much less or more each mood needs, from content to updating their CV. */
    private static final double[] MOOD_TEMPT = {0.1, 0, -0.1, -0.15};

    /** Whether a rival may approach them: settled in, and not approached lately. */
    public boolean approachable(long day) {
        return hiredDay >= 0 && day - hiredDay >= Offer.SETTLING_DAYS && day - approachedDay >= Offer.MEMORY_DAYS;
    }

    /**
     * Whether an offer is worth taking to their boss. It never depends on their skill, so a rival learns nothing about it. A content
     * and loyal member of staff wants about 1.6 times their pay, and a disloyal one updating their CV about as much as they get.
     */
    boolean tempted(long offerCents, double loyalty) {
        double mood = spirits.mood >= 0 && spirits.mood < MOOD_TEMPT.length ? MOOD_TEMPT[spirits.mood] : 0;
        return offerCents >= payCents * (TEMPTED_BY + LOYAL_TEMPT * loyalty + mood);
    }

    /** An offer is with their boss now, which replaces any raise they had asked for. */
    void withdrawRequest() {
        spirits.request = 0;
        spirits.answer = NO_ANSWER;
    }

    /** They turned an offer down, or it fell through: rivals leave them alone for a while. */
    void noteApproach(long day) {
        approachedDay = day;
    }

    /** Their boss matched an offer, which feels like a raise granted. */
    void match(long offerCents, long day) {
        payCents = Math.max(payCents, offerCents);
        spirits.morale = Math.min(1, morale() + traits().raiseLift());
        approachedDay = day;
    }

    /**
     * Asks for a raise if they're unhappy, underpaid by their own reckoning, and haven't been turned down lately.
     *
     * @return what they asked for, or 0
     */
    long askForRaise(long day, Outlook outlook) {
        double wanted = wanted(outlook);
        if (spirits.request != 0 || spirits.mood < 1 || day - spirits.refusedDay < REFUSAL_MEMORY || payCents >= ASK_SHARE * wanted) {
            return 0;
        }
        spirits.request = demand(outlook);
        spirits.answer = NO_ANSWER;
        return spirits.request;
    }
}
