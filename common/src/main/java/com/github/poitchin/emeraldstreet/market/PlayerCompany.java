package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.function.LongFunction;

/**
 * A private company founded by a player. It has its own vault of real emeralds: the founder's capital, which stays locked
 * there until the company closes, plus whatever it earns. Everything it pays comes out of that vault, so it can never owe
 * more than it has. Earnings are simulated and capped per month, which is what stops a company printing emeralds. Only {@link Exchange} changes it, so that every emerald is recorded in the {@link Ledger}.
 *
 * <p>Its staff come from the exchange's generated hiring {@link Pool} (and any legacy {@link Trader} already on a company's
 * books from an older save), with pool wages kept as savings beside them. Who can apply is decided by the {@link Exchange},
 * since a person can only work for one company at a time.
 */
public final class PlayerCompany {
    public static final int DAYS_PER_MONTH = 30;
    public static final int PAYDAY_INTERVAL = 7;
    /** Paydays in a row that can be missed before the company is wound up. */
    public static final int MAX_MISSED_PAYDAYS = 3;
    /** Days of pay it costs to fire someone. The simulation suggests 30 would stop hire-and-fire paying; 14 is the decided start. */
    public static final int SEVERANCE_DAYS = 14;
    /** Days of base worker pay a pre-hire reference check costs, paid from the company vault. */
    public static final int REFERENCE_DAYS = 3;
    /** Days before someone who left, either way, will work for the same company again. Otherwise rehiring resets their morale. */
    public static final int RETURN_DAYS = 28;
    /** How many wordings the lang file has for someone walking out. */
    public static final int QUIT_LINES = 3;
    public static final int MIN_NAME_LENGTH = 3;
    public static final int MAX_NAME_LENGTH = 16;

    static final double MANAGER_BOOST = 0.28;
    /** A manager's boost is only complete with this many workers to manage. */
    public static final int MANAGER_FULL_TEAM = 4;
    static final double ACCOUNTANT_SAVING = 0.15;
    /** Chance a day that an accountant's creative accounting comes to light, as a {@link Scandal} for the owner to answer. */
    static final double FRAUD_CHANCE = 1.0 / 900;
    /** How far a bull or bear market moves a market-following company's earnings, per unit of beta. */
    static final double TREND_SCALE = 10 * Market.STEPS_PER_DAY;

    private static final long EARNINGS_STREAM = 1;
    private static final long REVIEW_STREAM = 3;
    // Streams 4 to 12, 15 and 16 are the decisions' own, numbered in each decision's class.
    private static final long MORALE_STREAM = 13;
    private static final long SCANDAL_STREAM = 14;

    public static final Codec<PlayerCompany> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("name").forGetter(PlayerCompany::name),
            Codec.STRING.fieldOf("type").forGetter(c -> c.typeId),
            Codec.LONG.fieldOf("seed").forGetter(c -> c.seed),
            Codec.LONG.fieldOf("founded_day").forGetter(c -> c.foundedDay),
            Codec.LONG.fieldOf("vault").forGetter(PlayerCompany::vaultCents),
            Codec.LONG.fieldOf("capital").forGetter(PlayerCompany::capitalCents),
            Codec.LONG.optionalFieldOf("allowance", 0L).forGetter(c -> c.allowance),
            Codec.INT.optionalFieldOf("missed_paydays", 0).forGetter(PlayerCompany::missedPaydays),
            SavedCodecs.droppingBad(Staff.CODEC).optionalFieldOf("staff", List.of()).forGetter(c -> c.staff),
            Codec.LONG.listOf().optionalFieldOf("week", List.of()).forGetter(c -> List.of(c.weekEarned, c.weekPaid, c.lastWeekEarned, c.lastWeekPaid)),
            Decision.SAVED.forGetter(c -> c.decision().map(decision -> Map.of(decision.kind().field(), decision)).orElse(Map.of())),
            Later.CODEC.forGetter(c -> new Later(c.formerStaff, c.loan, c.borrowed, Optional.ofNullable(c.listing), Optional.ofNullable(c.offer),
                    Optional.ofNullable(c.scandal), Optional.ofNullable(c.strike), c.lastStrikeDay, c.daysRun, c.lastWeekSummary, c.adviceRecord,
                    List.copyOf(c.checkedReferences), c.currentWeekSummary()))
    ).apply(i, PlayerCompany::load));

    /**
     * Last week's coarse earnings breakdown by role, so the owner can see whether a Manager helped or hurt, whether an Accountant
     * covered their wage, how Crew Leads compared to the base team, and whether the monthly cap clipped output.
     */
    public record WeeklySummary(long baseEarnedCents, long managerDeltaCents, long accountantSavedCents, long leadsDeltaCents,
                                long cappedCents, boolean managerUnderstaffed, boolean hasSummary, long managerWageCents,
                                long accountantWageCents, long otherCostsCents, long crewPayCents, long leadsWageCents) {
        public static final WeeklySummary NONE = new WeeklySummary(0, 0, 0, 0, 0, false, false, 0, 0, 0, 0, 0);

        public WeeklySummary(long baseEarnedCents, long managerDeltaCents, long accountantSavedCents, long leadsDeltaCents,
                             long cappedCents, boolean managerUnderstaffed, boolean hasSummary) {
            this(baseEarnedCents, managerDeltaCents, accountantSavedCents, leadsDeltaCents, cappedCents, managerUnderstaffed, hasSummary, 0, 0, 0, 0, 0);
        }

        public WeeklySummary(long baseEarnedCents, long managerDeltaCents, long accountantSavedCents, long leadsDeltaCents,
                             long cappedCents, boolean managerUnderstaffed, boolean hasSummary, long managerWageCents,
                             long accountantWageCents) {
            this(baseEarnedCents, managerDeltaCents, accountantSavedCents, leadsDeltaCents, cappedCents, managerUnderstaffed, hasSummary,
                    managerWageCents, accountantWageCents, 0, 0, 0);
        }

        static final Codec<WeeklySummary> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.LONG.optionalFieldOf("base_earned", 0L).forGetter(WeeklySummary::baseEarnedCents),
                Codec.LONG.optionalFieldOf("manager_delta", 0L).forGetter(WeeklySummary::managerDeltaCents),
                Codec.LONG.optionalFieldOf("accountant_saved", 0L).forGetter(WeeklySummary::accountantSavedCents),
                Codec.LONG.optionalFieldOf("leads_delta", 0L).forGetter(WeeklySummary::leadsDeltaCents),
                Codec.LONG.optionalFieldOf("capped", 0L).forGetter(WeeklySummary::cappedCents),
                Codec.BOOL.optionalFieldOf("manager_understaffed", false).forGetter(WeeklySummary::managerUnderstaffed),
                Codec.BOOL.optionalFieldOf("has_summary", false).forGetter(WeeklySummary::hasSummary),
                Codec.LONG.optionalFieldOf("manager_wage", 0L).forGetter(WeeklySummary::managerWageCents),
                Codec.LONG.optionalFieldOf("accountant_wage", 0L).forGetter(WeeklySummary::accountantWageCents),
                Codec.LONG.optionalFieldOf("other_costs", 0L).forGetter(WeeklySummary::otherCostsCents),
                Codec.LONG.optionalFieldOf("crew_pay", 0L).forGetter(WeeklySummary::crewPayCents),
                Codec.LONG.optionalFieldOf("leads_wage", 0L).forGetter(WeeklySummary::leadsWageCents)
        ).apply(i, WeeklySummary::new));
    }

    /** Track record of the current Manager's advice calls, reset whenever the Manager changes. */
    public record AdviceRecord(Optional<UUID> advisorId, int totalCalls, int boldCalls, int cautiousCalls) {
        public static final AdviceRecord NONE = new AdviceRecord(Optional.empty(), 0, 0, 0);
        /** Minimum calls before the UI summarizes the Manager's tendency. */
        public static final int MIN_CALLS = 3;
        static final Codec<AdviceRecord> CODEC = RecordCodecBuilder.create(i -> i.group(
                SavedCodecs.UUID.optionalFieldOf("advisor").forGetter(AdviceRecord::advisorId),
                Codec.INT.optionalFieldOf("total", 0).forGetter(AdviceRecord::totalCalls),
                Codec.INT.optionalFieldOf("bold", 0).forGetter(AdviceRecord::boldCalls),
                Codec.INT.optionalFieldOf("cautious", 0).forGetter(AdviceRecord::cautiousCalls)
        ).apply(i, (advisor, total, bold, cautious) -> new AdviceRecord(advisor, Math.max(0, total), Math.max(0, bold), Math.max(0, cautious))));

        AdviceRecord record(Decision.AdviceLean lean) {
            return switch (lean) {
                case BOLD -> new AdviceRecord(advisorId, totalCalls + 1, boldCalls + 1, cautiousCalls);
                case CAUTIOUS -> new AdviceRecord(advisorId, totalCalls + 1, boldCalls, cautiousCalls + 1);
                case NEUTRAL -> new AdviceRecord(advisorId, totalCalls + 1, boldCalls, cautiousCalls);
                case NONE -> this;
            };
        }
    }

    /** Fields saved alongside the others, kept apart only because a codec can't have more than 16. */
    private record Later(Map<String, Long> formerStaff, long loan, long borrowed, Optional<Listing> listing, Optional<Offer> offer,
                         Optional<Scandal> scandal, Optional<Strike> strike, long lastStrikeDay, long daysRun,
                         WeeklySummary weeklySummary, AdviceRecord adviceRecord, List<UUID> checkedReferences,
                         WeeklySummary currentWeekSummary) {
        static final MapCodec<Later> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("former_staff", Map.of()).forGetter(Later::formerStaff),
                Codec.LONG.optionalFieldOf("loan", 0L).forGetter(Later::loan),
                Codec.LONG.optionalFieldOf("borrowed", 0L).forGetter(Later::borrowed),
                Listing.CODEC.optionalFieldOf("listing").forGetter(Later::listing),
                Offer.CODEC.lenientOptionalFieldOf("offer").forGetter(Later::offer),
                Scandal.CODEC.optionalFieldOf("scandal").forGetter(Later::scandal),
                Strike.CODEC.optionalFieldOf("strike").forGetter(Later::strike),
                Codec.LONG.optionalFieldOf("last_strike_day", (long) -Strike.COOLDOWN_DAYS).forGetter(Later::lastStrikeDay),
                Codec.LONG.optionalFieldOf("days_run", UNKNOWN_DAYS_RUN).forGetter(Later::daysRun),
                WeeklySummary.CODEC.optionalFieldOf("weekly_summary", WeeklySummary.NONE).forGetter(Later::weeklySummary),
                AdviceRecord.CODEC.optionalFieldOf("advice_record", AdviceRecord.NONE).forGetter(Later::adviceRecord),
                SavedCodecs.UUID.listOf().optionalFieldOf("checked_references", List.of()).forGetter(Later::checkedReferences),
                WeeklySummary.CODEC.optionalFieldOf("current_week_summary", WeeklySummary.NONE).forGetter(Later::currentWeekSummary)
        ).apply(i, Later::new));
    }

    /**
     * What an owner's next company takes over from their last, so that closing and founding again resets nothing a pivot or
     * {@link #RETURN_DAYS} is meant to cost: who left and when, and a startup's idea. Refounding a startup with a weak idea used
     * to draw a fresh one with no rebuilding, beating a pivot, and the staff who left could be hired back at once.
     *
     * @param formerStaff who left and on which day, by trader ID, as in a company
     * @param decisions   the decisions of kinds that follow their owner, by the field they're saved under, such as the owner's last
     *                    startup idea and its reports, kept through any other companies in between
     * @param coverUps    cover-ups that might still come out, from the company open now or any before it. They follow the owner
     *                    from the moment they're made, so closing the company escapes nothing
     */
    public record Legacy(Map<String, Long> formerStaff, Map<String, Decision> decisions, List<Scandal.CoverUp> coverUps) {
        public static final Legacy NONE = new Legacy(Map.of(), Map.of(), List.of());
        public static final Codec<Legacy> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("former_staff", Map.of()).forGetter(Legacy::formerStaff),
                Decision.SAVED.forGetter(Legacy::decisions),
                Scandal.CoverUp.CODEC.listOf().optionalFieldOf("cover_ups", List.of()).forGetter(Legacy::coverUps)
        ).apply(i, Legacy::new));

        public Legacy {
            formerStaff = Map.copyOf(formerStaff);
            decisions = Map.copyOf(decisions);
            coverUps = List.copyOf(coverUps);
        }

        boolean isEmpty() {
            return formerStaff.isEmpty() && decisions.isEmpty() && coverUps.isEmpty();
        }

        Legacy withCoverUps(List<Scandal.CoverUp> coverUps) {
            return new Legacy(formerStaff, decisions, coverUps);
        }

        /** What's left once a new company of this type has taken over its kind of decision. Who left stays with that company. */
        Legacy takenOverBy(BusinessType type) {
            Map<String, Decision> left = new LinkedHashMap<>(decisions);
            left.remove(type.decision().field());
            return new Legacy(Map.of(), left, coverUps);
        }
    }

    private final String name;
    private final String typeId;
    private final long seed;
    private final long foundedDay;
    private long vault;
    /** The founder's capital plus any expansion, all locked until the company closes. */
    private long capital;
    /** Profit still allowed under the monthly limit, which builds up while unused. */
    private long allowance;
    private int missedPaydays;
    private final List<Staff> staff;
    private long weekEarned;
    private long weekPaid;
    private long lastWeekEarned;
    private long lastWeekPaid;
    /**
     * What its owner decides, of its type's kind, or null if this version no longer has the type. A world from before the kind
     * existed gets the kind's blank one: a voyage in port, wheat, shallow and inspected digging on rock of average soundness,
     * staples, or an average idea with no reports yet.
     */
    private Decision decision;
    /** Who left and on which day, by trader ID, until they'd come back. */
    private final Map<String, Long> formerStaff = new LinkedHashMap<>();
    /** What it still owes the {@link Treasury}, interest included. While it owes anything, the owner can't take profit. */
    private long loan;
    /** What the Treasury lent it at the start, for the owner's information. */
    private long borrowed;
    /** Its shares on the exchange, or null while it's private. */
    private Listing listing;
    /** Its open job offer to a rival's member of staff, or null. One at a time. */
    private Offer offer;
    /** Creative accounting that came to light and waits for the owner's answer on payday, or null. One at a time. */
    private Scandal scandal;
    /** Staff working to rule until their demands are answered, or null. */
    private Strike strike;
    /** The day the last strike started, which the next must wait {@link Strike#COOLDOWN_DAYS} after. */
    private long lastStrikeDay = -Strike.COOLDOWN_DAYS;
    /**
     * Days of business it has done, which is its own clock: see {@link #clock()}. A company from a world before dormancy doesn't know,
     * and {@link #settleClock} takes it to have run every day.
     */
    private long daysRun;
    private static final long UNKNOWN_DAYS_RUN = -1;
    private long weekBaseEarned;
    private long weekManagerDelta;
    private long weekAccountantSaved;
    private long weekLeadsDelta;
    private long weekCapped;
    private boolean weekManagerUnderstaffed;
    private long weekManagerWage;
    private long weekAccountantWage;
    private long weekOtherCosts;
    private long weekCrewPay;
    private long weekLeadsWage;
    private WeeklySummary lastWeekSummary = WeeklySummary.NONE;
    private AdviceRecord adviceRecord = AdviceRecord.NONE;
    /** Candidates whose references this company has already paid to check. */
    private final Set<UUID> checkedReferences = new LinkedHashSet<>();

    private PlayerCompany(String name, String typeId, long seed, long foundedDay, long vault, long capital, long allowance,
                          int missedPaydays, List<Staff> staff) {
        this.name = name;
        this.typeId = typeId;
        this.seed = seed;
        this.foundedDay = foundedDay;
        this.vault = vault;
        this.capital = capital;
        this.allowance = allowance;
        this.missedPaydays = missedPaydays;
        this.staff = new ArrayList<>(staff);
    }

    private static PlayerCompany load(String name, String type, long seed, long foundedDay, long vault, long capital, long allowance,
                                      int missed, List<Staff> staff, List<Long> week, Map<String, Decision> decisions, Later later) {
        PlayerCompany company = new PlayerCompany(name, type, seed, foundedDay, vault, capital, allowance, missed, staff);
        company.formerStaff.putAll(later.formerStaff());
        company.loan = later.loan();
        company.borrowed = later.borrowed();
        company.listing = later.listing().orElse(null);
        company.offer = later.offer().orElse(null);
        company.scandal = later.scandal().orElse(null);
        company.strike = later.strike().orElse(null);
        company.lastStrikeDay = later.lastStrikeDay();
        company.daysRun = later.daysRun();
        company.lastWeekSummary = later.weeklySummary();
        WeeklySummary current = later.currentWeekSummary();
        company.weekBaseEarned = current.baseEarnedCents();
        company.weekManagerDelta = current.managerDeltaCents();
        company.weekAccountantSaved = current.accountantSavedCents();
        company.weekLeadsDelta = current.leadsDeltaCents();
        company.weekCapped = current.cappedCents();
        company.weekManagerUnderstaffed = current.managerUnderstaffed();
        company.weekManagerWage = current.managerWageCents();
        company.weekAccountantWage = current.accountantWageCents();
        company.weekOtherCosts = current.otherCostsCents();
        company.weekCrewPay = current.crewPayCents();
        company.weekLeadsWage = current.leadsWageCents();
        company.adviceRecord = later.adviceRecord();
        company.checkedReferences.addAll(later.checkedReferences());
        company.decision = company.type().map(known -> {
            Decision saved = decisions.get(known.decision().field());
            return known.decision().type().isInstance(saved) ? saved : known.decision().blank().get();
        }).orElse(null);
        if (week.size() == 4) {
            company.weekEarned = week.get(0);
            company.weekPaid = week.get(1);
            company.lastWeekEarned = week.get(2);
            company.lastWeekPaid = week.get(3);
        }
        return company;
    }

    /**
     * A new company, which starts with one month of its limit and builds up the rest while unused. Starting with the whole bank
     * let an owner refill it by closing and founding again. It takes over who left the owner's last company and, for a startup,
     * the owner's last idea.
     *
     * @param loan what the Treasury lent towards the capital, which is already in it
     */
    static PlayerCompany found(String name, BusinessType type, long seed, long day, Legacy legacy, long loan) {
        PlayerCompany company = new PlayerCompany(name, type.id(), seed, day, type.capitalCents(), type.capitalCents(),
                type.monthlyCapCents(), 0, List.of());
        company.loan = loan;
        company.borrowed = loan;
        company.formerStaff.putAll(legacy.formerStaff());
        company.formerStaff.values().removeIf(left -> day - left >= RETURN_DAYS);
        company.decision = type.decision().start(legacy.decisions(), stream -> company.random(day, stream));
        return company;
    }

    /**
     * What closing today leaves the owner's next company. Everyone still on the staff counts as leaving today, as if fired, since
     * they're paid their severance. The last legacy's idea is kept unless this company has an idea of its own, and its cover-ups
     * always are.
     */
    Legacy legacy(long day, Legacy last) {
        // Who left is kept on the company's clock, and the next company's starts at the calendar, so each keeps how long ago it was.
        Map<String, Long> former = new LinkedHashMap<>();
        formerStaff.forEach((trader, left) -> former.put(trader, day - (clock() - left)));
        staff.forEach(person -> former.put(person.person().toString(), day));
        former.values().removeIf(left -> day - left >= RETURN_DAYS);
        Map<String, Decision> decisions = new LinkedHashMap<>(last.decisions());
        decision().filter(mine -> mine.kind().followsOwner()).ifPresent(mine -> decisions.put(mine.kind().field(), mine));
        return new Legacy(former, decisions, last.coverUps());
    }

    long seed() {
        return seed;
    }

    /** Staff working to rule, if any. */
    public Optional<Strike> strike() {
        return Optional.ofNullable(strike);
    }

    void answerStrike(int answer) {
        strike = strike.answered(answer);
    }

    /** How much more or less than usual someone gets done, which is half on strike. */
    double work(Staff person) {
        return person.workFactor() * (strike != null && strike.striking(person.person()) ? Strike.WORK_SHARE : 1);
    }

    /** Creative accounting waiting for the owner's answer, if any. */
    public Optional<Scandal> scandal() {
        return Optional.ofNullable(scandal);
    }

    /** Brings creative accounting to light today, unless a scandal is already waiting. Nothing is charged until payday. */
    boolean discover() {
        if (scandal != null) {
            return false;
        }
        Optional<UUID> accountant = staff.stream().filter(person -> person.role() == Staff.Role.ACCOUNTANT).findFirst().map(Staff::person);
        scandal = new Scandal(clock(), capital, Scandal.NO_ANSWER, accountant);
        return true;
    }

    /**
     * Days until the waiting scandal is settled. One waiting on a payday came to light after that day's business, so it waits for the
     * next one.
     */
    public long daysToAnswer() {
        long days = daysToPayday();
        return days == 0 ? PAYDAY_INTERVAL : days;
    }

    void answerScandal(int answer) {
        scandal = scandal.answered(answer);
    }

    /**
     * Settles the scandal as the owner has answered so far, taking what that costs from the vault, up to what it holds. For a
     * company that closes before its payday.
     *
     * @return what the vault paid
     */
    long settleScandal() {
        long paid = Math.min(scandal.costCents(), Math.max(0, vault));
        vault -= paid;
        scandal = null;
        return paid;
    }

    /** The cover-up that answering {@code settled} with one leaves, drawn from the company's own stream so that worlds differ. */
    Scandal.CoverUp coverUp(Scandal settled, long day) {
        return new Scandal.CoverUp(seed, name, day, settled.baseCents(), random(clock(), SCANDAL_STREAM).nextLong(), settled.accountant());
    }

    /**
     * Pays a cover-up that came out from the vault, up to what it holds. Limited liability ends there: the rest is the owner's.
     *
     * @return what the vault paid
     */
    long payExposure(long cents) {
        long paid = Math.min(cents, Math.max(0, vault));
        vault -= paid;
        return paid;
    }

    public String name() {
        return name;
    }

    /** The type it was founded as, or null if this version no longer has it. */
    public Optional<BusinessType> type() {
        return Optional.ofNullable(BusinessType.byId(typeId));
    }

    public String typeId() {
        return typeId;
    }

    /** What its owner decides, of its type's kind. Empty if this version no longer has the type. */
    public Optional<Decision> decision() {
        return Optional.ofNullable(decision);
    }

    /** Its decision, if it's of this kind: {@code decision(Voyage.class)} is the voyage under way or being planned. */
    public <D extends Decision> Optional<D> decision(Class<D> kind) {
        return decision().filter(kind::isInstance).map(kind::cast);
    }

    /**
     * What the company may still earn before the monthly cap holds it back. The owner sees it as demand: what its customers are
     * still waiting to buy.
     */
    public long allowanceCents() {
        return allowance;
    }

    /** The most profit a month its customers will pay for at this size: the monthly cap, which grows with the capital. */
    public long monthlyDemandCents() {
        BusinessType type = BusinessType.byId(typeId);
        return type == null ? 0 : Math.round(capital * type.monthlyCap());
    }

    /** The most demand that can build up while unused, {@link BusinessType#bankMonths()} months of it. */
    public long mostDemandCents() {
        BusinessType type = BusinessType.byId(typeId);
        return type == null ? 0 : Math.round(monthlyDemandCents() * type.bankMonths());
    }

    public long vaultCents() {
        return vault;
    }

    /**
     * How many more days the vault would pay today's wages, hired hands' included, after wages already owed and with no sales at all,
     * or -1 with nobody to pay. What a startup's owner reads as its runway: it says nothing of the idea, whose sales it leaves out.
     */
    public int runwayDays() {
        long daily = Math.round(staff.stream().mapToLong(Staff::payCents).sum() * Math.max(1, scale()));
        return daily <= 0 ? -1 : (int) Math.min(9999, Math.max(0, vault - wagesDueCents()) / daily);
    }

    public long capitalCents() {
        return capital;
    }

    /**
     * How many times its type's starting capital it has, which multiplies everything it does. The extra is run by crews of hired hands,
     * paid out of takings, so a company at scale 2 is two of its type with one owner. Each full step's hands copy its crew lead, once
     * one is hired, and the staff until then.
     */
    public double scale() {
        BusinessType type = BusinessType.byId(typeId);
        return type == null ? 1 : (double) capital / type.capitalCents();
    }

    /** How many crew leads it has room for: one for each full step of size above its type's. See {@link Growth#leadPlaces}. */
    public int leadPlaces() {
        BusinessType type = BusinessType.byId(typeId);
        return type == null ? 0 : Growth.leadPlaces(type, capital);
    }

    /** Locks spare money already in the vault into its capital. The caller has checked that it's there. */
    void expand(long cents) {
        capital += cents;
    }

    /** Scales capital down during Receivership redemptions so {@link #bookPerShare()} stays intact for remaining holders. */
    void scaleCapitalDown(long nextCapital) {
        capital = Math.max(0, Math.min(capital, nextCapital));
    }

    /** Restores capital back up towards the business type's starting capital when the owner returns from Receivership. */
    void restoreCapital(long nextCapital) {
        capital = Math.max(capital, nextCapital);
    }

    /** Whether a Manager is currently employed (eligible to act as Interim CEO while the owner is offline). */
    public boolean hasManager() {
        return count(Staff.Role.MANAGER) > 0;
    }

    /**
     * Interim CEO action while a listed company's owner is offline during the grace window:
     * a Manager applies their saved advice to the company's decision, and routine unanswered raise requests are auto-granted
     * while the vault can cover at least a full week's payroll at the new rate. Draws zero random numbers; scandals are untouched.
     */
    void applyInterimCeo(boolean useManagerAdvice) {
        if (useManagerAdvice && decision != null) {
            decision.applyAdvice();
        }
        long dailyWages = staff.stream().mapToLong(Staff::payCents).sum();
        for (Staff person : staff) {
            if (person.requestCents() > 0 && person.answer() == Staff.NO_ANSWER) {
                long delta = Math.max(0, person.requestCents() - person.payCents());
                if (vault >= (dailyWages + delta) * PAYDAY_INTERVAL) {
                    person.answerRequest(true);
                    dailyWages += delta;
                }
            }
        }
    }

    /** Pay earned since the last payday, which the vault owes. */
    public long wagesDueCents() {
        return staff.stream().mapToLong(Staff::owedCents).sum();
    }

    public int missedPaydays() {
        return missedPaydays;
    }

    public List<Staff> staff() {
        return List.copyOf(staff);
    }

    public long weekEarnedCents() {
        return weekEarned;
    }

    public long weekPaidCents() {
        return weekPaid;
    }

    public long lastWeekEarnedCents() {
        return lastWeekEarned;
    }

    public long lastWeekPaidCents() {
        return lastWeekPaid;
    }

    public WeeklySummary lastWeekSummary() {
        return lastWeekSummary;
    }

    public AdviceRecord adviceRecord() {
        return adviceRecord;
    }

    /** Days it must still run until payday, which waits while it doesn't. */
    public long daysToPayday() {
        return PAYDAY_INTERVAL - 1 - Math.floorMod(daysRun, PAYDAY_INTERVAL);
    }

    /** What the owner may take out: anything above the locked capital and the wages already owed, and nothing while a loan is owed. */
    public long profitAvailableCents() {
        return loan > 0 ? 0 : spareCents();
    }

    private long spareCents() {
        return Math.max(0, vault - capital - wagesDueCents());
    }

    public Optional<Listing> listing() {
        return Optional.ofNullable(listing);
    }

    void setListing(Listing listing) {
        this.listing = listing;
    }

    /** Its open job offer to someone at a rival company. */
    public Optional<Offer> offer() {
        return Optional.ofNullable(offer);
    }

    void setOffer(Offer offer) {
        this.offer = offer;
    }

    /** Whether its last day of business was a payday: every seventh it ran, counting from founding. */
    public boolean isPayday() {
        return isPayday(clock());
    }

    private boolean isPayday(long day) {
        return day > foundedDay && Math.floorMod(day - foundedDay, PAYDAY_INTERVAL) == PAYDAY_INTERVAL - 1;
    }

    /** The day it was founded. */
    public long foundedDay() {
        return foundedDay;
    }

    /** Days of business it has done since it was founded. A private company doesn't run on days its owner wasn't online. */
    public long daysRun() {
        return daysRun;
    }

    /**
     * The company's own day, which moves only when it runs: the day it was founded plus the days it has run. It's the calendar day
     * for a company that ran every day. Every day it keeps (when staff were hired, refused, approached or left, strikes and scandals)
     * is on this clock, so every deadline waits while the company does. Cover-ups are on the calendar, kept in {@link Legacy}.
     */
    public long clock() {
        return foundedDay + daysRun;
    }

    /** For a company from a world before dormancy: it ran every day up to {@code today}. */
    void settleClock(long today) {
        if (daysRun == UNKNOWN_DAYS_RUN) {
            daysRun = Math.max(0, today - foundedDay);
        }
    }

    /** What the shares are worth together: the vault less the wages and loan it owes. */
    public long bookCents() {
        return Math.max(0, vault - wagesDueCents() - loan);
    }

    /** What one share is worth, in cents, or 0 while it's private. */
    public double bookPerShare() {
        return listing == null ? 0 : (double) bookCents() / listing.totalShares();
    }

    /** What its vault can spend buying shares back: only what's above the locked capital and wages owed, like the owner's profit. */
    public long buybackRoomCents() {
        return profitAvailableCents();
    }

    /** Takes out what a buyback pays. The caller has checked {@link #buybackRoomCents()}. */
    void payFromVault(long cents) {
        vault -= cents;
    }

    /** What it still owes the Treasury, interest included. */
    public long loanCents() {
        return loan;
    }

    /** What the Treasury lent it at the start. */
    public long borrowedCents() {
        return borrowed;
    }

    /** Adds a day's interest to what it owes, and returns it. */
    long chargeInterest() {
        long interest = Treasury.dailyInterest(loan);
        loan = Math.addExact(loan, interest);
        return interest;
    }

    /**
     * Pays what it can of the loan from anything above the capital and the wages owed, so the capital stays as runway, and returns what
     * it paid, which the caller must put in the Treasury. An owner who wants it gone sooner funds the vault.
     */
    long repayLoan() {
        long paid = Math.min(loan, spareCents());
        loan -= paid;
        vault -= paid;
        return paid;
    }

    /**
     * Pays as much of the loan as the whole vault allows, for a company that's closing, after its staff are paid. Returns what it paid;
     * what's still owed is {@link #writeOffLoan() written off}.
     */
    long settleLoan() {
        long paid = Math.min(loan, vault);
        loan -= paid;
        vault -= paid;
        return paid;
    }

    /** Takes off what the owner paid towards the loan from their own account. */
    void coverLoan(long cents) {
        loan -= cents;
    }

    /** Forgets what's still owed and returns it. For a company closing or bankrupt without the vault to repay it. */
    long writeOffLoan() {
        long lost = loan;
        loan = 0;
        return lost;
    }

    long count(Staff.Role role) {
        return staff.stream().filter(person -> person.role() == role).count();
    }

    /** The member of staff who is this person, or null. */
    public Staff employee(UUID trader) {
        return staff.stream().filter(person -> person.person().equals(trader)).findFirst().orElse(null);
    }

    /** Whether a candidate with this role could join, given the type and who is already there. */
    boolean hasRoomFor(Staff.Role role, BusinessType type) {
        return switch (role) {
            case WORKER -> count(Staff.Role.WORKER) < type.teamSize();
            case MANAGER, ACCOUNTANT -> type.officeStaff() && count(role) == 0;
            case LEAD -> count(Staff.Role.LEAD) < Growth.leadPlaces(type, capital);
        };
    }

    /** Whether this trader would work here today. Someone who quit or was fired stays away for {@link #RETURN_DAYS} of business. */
    public boolean welcomes(UUID trader) {
        Long left = formerStaff.get(trader.toString());
        return left == null || clock() - left >= RETURN_DAYS;
    }

    void hire(Staff applicant) {
        applicant.hire(clock());
        staff.add(applicant);
    }

    private WeeklySummary currentWeekSummary() {
        return new WeeklySummary(weekBaseEarned, weekManagerDelta, weekAccountantSaved, weekLeadsDelta, weekCapped,
                weekManagerUnderstaffed, false, weekManagerWage, weekAccountantWage, weekOtherCosts, weekCrewPay, weekLeadsWage);
    }

    /**
     * Removes them and returns what they're owed plus their severance, which the caller must already have checked the vault can
     * pay, and must pay to them.
     */
    long fire(Staff person) {
        long paid = person.takeOwed() + severanceFor(person);
        staff.remove(person);
        formerStaff.put(person.person().toString(), clock());
        vault -= paid;
        weekPaid += paid;
        return paid;
    }

    /** They walked out. Returns what they're owed, as far as the vault allows, which the caller must pay to them. */
    long leave(Staff person) {
        long paid = Math.min(person.takeOwed(), vault);
        staff.remove(person);
        vault -= paid;
        weekPaid += paid;
        return paid;
    }

    /**
     * They left for a rival. Returns what they're owed, as far as the vault allows, which the caller must pay to them. There's no
     * severance, since they chose to go, and they won't come back for {@link #RETURN_DAYS}, as if they'd quit.
     */
    long release(Staff person) {
        formerStaff.put(person.person().toString(), clock());
        return leave(person);
    }

    static long severanceCents(Staff person) {
        return SEVERANCE_DAYS * person.payCents();
    }

    long severanceFor(Staff person) {
        return SEVERANCE_DAYS * person.severancePayCents(clock());
    }

    /** What checking one candidate's references costs for this business type. */
    public static long referenceFeeCents(BusinessType type) {
        return REFERENCE_DAYS * type.wageCents();
    }

    /** What checking one candidate's references costs for this company, or 0 if its type is unknown. */
    public long referenceFeeCents() {
        return type().map(PlayerCompany::referenceFeeCents).orElse(0L);
    }

    public boolean referenceChecked(UUID personId) {
        return checkedReferences.contains(personId);
    }

    void markReferenceChecked(UUID personId) {
        checkedReferences.add(personId);
    }

    void pruneCheckedReferences(Set<UUID> activeIds) {
        checkedReferences.retainAll(activeIds);
    }

    void transfer(Staff person, Staff.Role newRole) {
        boolean wasManager = person.role() == Staff.Role.MANAGER;
        person.transfer(newRole, clock());
        if (wasManager || newRole == Staff.Role.MANAGER) {
            adviceRecord = AdviceRecord.NONE;
        }
    }

    void addToVault(long cents) {
        vault += cents;
    }

    /** Takes out profit and returns how much. */
    long takeProfit(long wanted) {
        long taken = Math.clamp(wanted, 0, profitAvailableCents());
        vault -= taken;
        return taken;
    }

    /**
     * Pays everyone what they're owed and their severance, as far as the vault allows, in the order they were hired, and lets
     * them go. Returns what each was paid, which the caller must pay to them; what's left in the vault goes to the owner.
     */
    Map<UUID, Long> windUp() {
        Map<UUID, Long> paid = new LinkedHashMap<>();
        for (Staff person : staff) {
            long due = Math.min(person.takeOwed() + severanceFor(person), vault);
            vault -= due;
            paid.merge(person.person(), due, Long::sum);
        }
        staff.clear();
        return paid;
    }

    /** Empties the vault into the void, and the staff leave unpaid. For a bankruptcy. */
    long seize() {
        long lost = vault;
        vault = 0;
        staff.clear();
        return lost;
    }

    private SplittableRandom random(long day, long stream) {
        return new SplittableRandom(seed * 31 + day * 1_000_003L + stream);
    }

    /**
     * What one day did to the vault.
     *
     * @param earned  created and added to the vault
     * @param losses  disasters and creative accounting, which vanish
     * @param paid    what each trader was paid on payday, which the caller must pay into their accounts
     * @param missed  whether this was a payday the vault couldn't cover
     * @param staffNews  what the staff did on payday that the owner should hear about
     * @param fraud      whether creative accounting came to light today, as a {@link Scandal} waiting for an answer
     * @param settled    the scandal settled today as the owner answered it, which its cost is in the losses for, or null
     */
    /** @param acquired what a buyer paid into the vault today for the whole company, which the caller then closes, or 0 */
    record Day(long earned, long losses, Map<UUID, Long> paid, boolean disaster, boolean fraud, boolean missed, boolean bankrupt,
               List<StaffNews> staffNews, Scandal settled, long acquired) {
        static final Day NOTHING = new Day(0, 0, Map.of(), false, false, false, false, List.of(), null, 0);
    }

    /**
     * Something a member of staff did on payday.
     *
     * @param cents what they asked for, for a request, or what they were paid on the way out, for a walkout
     * @param line  which wording to use, for a walkout
     */
    record StaffNews(Kind kind, UUID person, String name, long cents, int line) {
        enum Kind {
            /** Their mood has just reached {@link Staff#LEAVING}: the warning. */
            LEAVING,
            ASKED,
            /** A request was left unanswered, and taken as no. */
            IGNORED,
            QUIT,
            /** Staff came out on strike: {@code cents} is what granting would add to a day's wages, and {@code line} how many. */
            STRIKE_STARTED,
            /** The strike's demands were granted, which ends it. */
            STRIKE_GRANTED,
            /** The strike was refused, or met with silence, and goes on: {@code line} is the refusals so far. */
            STRIKE_REFUSED,
            /** A striker walked out with the others, paid {@code cents}. */
            WALKED_OUT
        }
    }

    /**
     * Runs one day of business. Earnings come from the workers' hidden skill, a manager's boost and luck, less wages, and are
     * clipped so that profit stays under the monthly limit. Wages are paid every seventh day from founding.
     *
     * <p>It's a day on the company's own {@link #clock()}, which this moves on by one: a day it doesn't run never happened to it.
     *
     * @param marketTrend the drift of the current bull or bear market, for a type that follows it
     * @param outlooks    each employee's greed, loyalty and trading, by trader ID. Anyone missing is treated as usual
     */
    Day runDay(double marketTrend, Map<UUID, Staff.Outlook> outlooks) {
        BusinessType type = BusinessType.byId(typeId);
        if (type == null) {
            return Day.NOTHING;
        }
        daysRun++;
        long day = clock();
        SplittableRandom random = random(day, EARNINGS_STREAM);
        LongFunction<SplittableRandom> streams = stream -> random(day, stream);
        decision.startDay(streams);
        List<Staff> workers = staff.stream().filter(person -> person.role() == Staff.Role.WORKER).toList();
        Staff manager = staff.stream().filter(person -> person.role() == Staff.Role.MANAGER).findFirst().orElse(null);
        Staff accountant = staff.stream().filter(person -> person.role() == Staff.Role.ACCOUNTANT).findFirst().orElse(null);

        boolean doingWell = lastWeekEarned >= lastWeekPaid;
        // Morale moves before the day's work, which it affects. Nothing about it is random.
        boolean bearManager = manager != null && manager.traits().gloomsOthers();
        for (Staff person : staff) {
            if (day > person.hiredDay()) {
                person.feel(doingWell, bearManager && person != manager, outlook(outlooks, person));
            }
        }
        double boost = manager == null ? 0
                : MANAGER_BOOST * manager.skill * work(manager) * manager.managerFactor(doingWell)
                * Math.min(1, workers.size() / (double) MANAGER_FULL_TEAM);
        double skill = workers.stream().mapToDouble(person -> person.skill * work(person)).sum();
        // An expanded company's hired hands copy what its staff do, so every figure below grows with it. A full step with a crew lead
        // is a copy of the team in which every worker is the lead, and the hands of the rest copy the staff themselves.
        double scale = scale();
        List<Staff> leads = staff.stream().filter(person -> person.role() == Staff.Role.LEAD).limit(Growth.leadPlaces(type, capital)).toList();
        Crews crews = crews(scale, workers, leads);
        double usual = type.earnPerSkill() * (1 + boost) * crews.skill();
        boolean payday = isPayday(day);
        Decision.Workday workday = new Decision.Workday(type, payday, usual, capital, marketTrend, doingWell, manager, workers.size(), streams);
        // What the owner decided replaces luck, disasters or the market's pull, as its kind does.
        Decision.Takings takings = decision.takings(workday, random);
        long revenue = takings.revenue();
        long takingsRevenue = revenue;

        // Nobody's pay is cut: an accountant finds the savings elsewhere, which shows up as earnings.
        long wages = staff.stream().mapToLong(Staff::payCents).sum();
        // Hired hands are paid what the staff they copy are, out of the takings, and never become traders.
        long crewPay = crews.pay();
        long accountantSaved = 0;
        if (accountant != null) {
            accountantSaved = Math.round((wages + crewPay) * ACCOUNTANT_SAVING * Math.min(1.5, accountant.skill) * accountant.savingFactor() * work(accountant));
            revenue += accountantSaved;
        }

        long costs = takings.costs() + crewPay;
        boolean disaster = takings.disaster()
                || !decision.replacesDisasters() && !workers.isEmpty() && random.nextDouble() < type.disasterChance();
        if (disaster && !takings.disaster()) {
            costs += Math.round(type.disasterCost() * capital);
        }
        // The draw is made every day, so a scandal waiting for its answer changes nothing else the stream decides.
        boolean fraudDrawn = accountant != null && random.nextDouble() < FRAUD_CHANCE * accountant.fraudFactor() * accountant.unhappyFraudFactor()
                && scandal == null;
        Scandal settled = null;
        if (payday && scandal != null && scandal.foundDay() < day) {
            settled = scandal;
            costs += settled.costCents();
            scandal = null;
        }

        long monthly = monthlyDemandCents();
        long most = mostDemandCents();
        allowance = Math.min(most, allowance + monthly / DAYS_PER_MONTH);
        long capped = 0;
        long net = revenue - wages - costs;
        if (net > allowance) {
            capped = net - allowance;
            revenue -= capped;
            net = allowance;
        }
        allowance = Math.min(most, allowance - net);

        // Decompose today's takings for the owner's weekly breakdown without altering any revenue/cap arithmetic.
        long withoutManager = (1 + boost) > 0 ? Math.round(takingsRevenue / (1 + boost)) : takingsRevenue;
        long managerDelta = manager == null ? 0 : takingsRevenue - withoutManager;
        long leadsDelta = 0;
        long baseEarned = withoutManager;
        if (!leads.isEmpty() && crews.skill() > 0) {
            double baseCrewSkill = skill * Math.max(1.0, scale);
            long baseOnly = Math.round(withoutManager * (baseCrewSkill / crews.skill()));
            leadsDelta = withoutManager - baseOnly;
            baseEarned = baseOnly;
        }
        weekBaseEarned += baseEarned;
        weekManagerDelta += managerDelta;
        weekAccountantSaved += accountantSaved;
        weekLeadsDelta += leadsDelta;
        weekCapped += capped;
        weekManagerWage += manager == null ? 0 : manager.payCents();
        weekAccountantWage += accountant == null ? 0 : accountant.payCents();
        if (manager != null && workers.size() < MANAGER_FULL_TEAM) {
            weekManagerUnderstaffed = true;
        }

        // Limited liability: a disaster can take the vault, never more.
        costs = Math.min(costs, vault + revenue);
        long actualCrewPay = Math.min(crewPay, costs);
        weekCrewPay += actualCrewPay;
        weekOtherCosts += Math.max(0L, costs - actualCrewPay);
        weekLeadsWage += leads.stream().mapToLong(Staff::payCents).sum();
        vault += revenue - costs;
        staff.forEach(Staff::accrue);
        weekEarned += revenue;
        weekPaid += crewPay;

        // A buyer pays after the day's own business, which the monthly demand already held back: it buys the company, not its goods.
        // If this payday was already the bankruptcy payday, the vault is gone before any buyer closes the deal; otherwise the sale closes
        // the company today, so staff get their accrued wages and severance in windUp instead of missing payday or raising new disputes.
        long dueToday = payday ? wagesDueCents() : 0;
        boolean wouldBankrupt = payday && dueToday > 0 && vault < dueToday && missedPaydays + 1 >= MAX_MISSED_PAYDAYS;
        long acquired = wouldBankrupt ? 0 : takings.acquired();
        boolean fraud = fraudDrawn && acquired == 0;
        if (fraud) {
            discover();
        }

        Map<UUID, Long> paid = new LinkedHashMap<>();
        List<StaffNews> news = new ArrayList<>();
        boolean missed = false;
        boolean bankrupt = false;
        if (acquired > 0) {
            vault = Math.addExact(vault, acquired);
            return new Day(revenue, costs, paid, disaster, false, false, false, List.of(), settled, acquired);
        }
        if (payday) {
            long due = dueToday;
            if (vault >= due) {
                for (Staff person : staff) {
                    long owed = person.takeOwed();
                    if (owed > 0) {
                        paid.merge(person.person(), owed, Long::sum);
                    }
                }
                vault -= due;
                weekPaid += due;
                missedPaydays = 0;
            } else if (due > 0) {
                // A missed payday's wages are lost to the staff, which is what makes three in a row the end.
                staff.forEach(Staff::takeOwed);
                staff.forEach(Staff::missedPayday);
                missed = true;
                missedPaydays++;
                bankrupt = missedPaydays >= MAX_MISSED_PAYDAYS;
            }
            lastWeekEarned = weekEarned;
            lastWeekPaid = weekPaid;
            lastWeekSummary = new WeeklySummary(weekBaseEarned, weekManagerDelta, weekAccountantSaved, weekLeadsDelta, weekCapped,
                    weekManagerUnderstaffed, true, weekManagerWage, weekAccountantWage, weekOtherCosts, weekCrewPay, weekLeadsWage);
            weekEarned = 0;
            weekPaid = 0;
            weekBaseEarned = 0;
            weekManagerDelta = 0;
            weekAccountantSaved = 0;
            weekLeadsDelta = 0;
            weekCapped = 0;
            weekManagerUnderstaffed = false;
            weekManagerWage = 0;
            weekAccountantWage = 0;
            weekOtherCosts = 0;
            weekCrewPay = 0;
            weekLeadsWage = 0;
            SplittableRandom reviews = random(day, REVIEW_STREAM);
            boolean hadRevenue = lastWeekSummary.baseEarnedCents() > 0;
            boolean hasAccountant = accountant != null;
            List<Staff> reviewed = new ArrayList<>();
            List<Double> seenSkills = new ArrayList<>();
            double workerEffSum = 0;
            int reviewedWorkers = 0;
            for (Staff person : staff) {
                if (day - person.hiredDay() >= PAYDAY_INTERVAL) {
                    double seen = person.observeSkill(hasAccountant, reviews);
                    reviewed.add(person);
                    seenSkills.add(seen);
                    if (person.role() == Staff.Role.WORKER) {
                        workerEffSum += seen * work(person);
                        reviewedWorkers++;
                    }
                }
            }
            double avgWorkerEff = reviewedWorkers > 0 ? workerEffSum / reviewedWorkers : 0;
            for (int i = 0; i < reviewed.size(); i++) {
                Staff person = reviewed.get(i);
                boolean striking = strike != null && strike.striking(person.person());
                person.recordWeeklyNote(type, hasAccountant, seenSkills.get(i), work(person), striking, doingWell, hadRevenue,
                        workers.size(), avgWorkerEff, reviews);
            }
            if (!bankrupt) {
                payday(day, doingWell, bearManager, manager, outlooks, paid, news);
            }
        }
        // Surveys, reports and managers' advice, each from a stream of its own, so having a manager changes nothing else.
        decision.endDay(workday);
        if (manager == null) {
            adviceRecord = AdviceRecord.NONE;
        } else {
            if (!adviceRecord.advisorId().equals(Optional.of(manager.person()))) {
                adviceRecord = new AdviceRecord(Optional.of(manager.person()), 0, 0, 0);
            }
            Decision.AdviceLean lean = decision.adviceToday();
            if (lean != Decision.AdviceLean.NONE) {
                adviceRecord = adviceRecord.record(lean);
            }
        }
        return new Day(revenue, costs, paid, disaster, fraud, missed, bankrupt, List.copyOf(news), settled, 0);
    }

    /**
     * The work of a company's workers and the hired hands of its growth, and a day's pay for the hands.
     *
     * @param skill each worker's skill times their work, summed over the workers and the hands
     * @param pay   a day's pay for the hands, which the leads' own pay isn't part of
     */
    record Crews(double skill, long pay) {
    }

    /**
     * The hired hands of a company at this scale. A step with a lead is a copy of the team in which every worker is the lead, paid as
     * that team would be, less the lead's own pay, which they get as staff. Every other step, and the part of one at the top, copies the
     * staff themselves, as before leads existed. A lead equal to the average worker in skill, work and pay changes nothing.
     *
     * @param leads the leads in the order their places were filled, no more than there are places
     */
    Crews crews(double scale, List<Staff> workers, List<Staff> leads) {
        double skill = workers.stream().mapToDouble(person -> person.skill * work(person)).sum();
        long teamWages = staff.stream().filter(person -> person.role() != Staff.Role.LEAD).mapToLong(Staff::payCents).sum();
        long workerWages = workers.stream().mapToLong(Staff::payCents).sum();
        double effectiveScale = Math.max(1.0, scale);
        double copies = effectiveScale - 1 - leads.size();
        // Written as before leads, so that a company without one earns to the cent what it did.
        double crewSkill = skill * (effectiveScale - leads.size());
        double crewPay = teamWages * copies;
        // With no workers there's no crew for a lead to lead, so their step does nothing, as an empty team's would.
        int hands = workers.size();
        for (Staff lead : leads) {
            crewSkill += hands * lead.skill * work(lead);
            crewPay += teamWages - workerWages + (double) Math.max(0, hands - 1) * lead.payCents();
        }
        return new Crews(crewSkill, Math.round(crewPay));
    }

    private static Staff.Outlook outlook(Map<UUID, Staff.Outlook> outlooks, Staff person) {
        return outlooks.getOrDefault(person.person(), Staff.Outlook.USUAL);
    }

    /**
     * Answers to raise requests, moods, walkouts and new requests, in that order, so that a raise granted today can still keep
     * someone. Only staff who have had a review have a mood, so nobody quits or asks in their first week.
     */
    private void payday(long day, boolean doingWell, boolean bearManager, Staff manager, Map<UUID, Staff.Outlook> outlooks,
                        Map<UUID, Long> paid, List<StaffNews> news) {
        formerStaff.values().removeIf(left -> day - left >= RETURN_DAYS);
        settleStrike(day, paid, news);
        SplittableRandom lines = random(day, MORALE_STREAM);
        for (Staff person : List.copyOf(staff)) {
            if (person.settleRequest(day) == Staff.IGNORED) {
                news.add(new StaffNews(StaffNews.Kind.IGNORED, person.person(), person.name(), 0, 0));
            }
            if (day - person.hiredDay() < PAYDAY_INTERVAL) {
                continue;
            }
            if (person.writeMood()) {
                news.add(new StaffNews(StaffNews.Kind.LEAVING, person.person(), person.name(), 0, 0));
            }
            Staff.Outlook outlook = outlook(outlooks, person);
            person.recordMoodCauses(day, doingWell, bearManager && person != manager, outlook, missedPaydays);
            if (person.quits(outlook)) {
                // A walkout soon after being turned down is constructive dismissal, and costs half the severance.
                long owed = person.takeOwed() + (person.drivenOut(day) ? severanceFor(person) / 2 : 0);
                long out = Math.min(owed, vault);
                vault -= out;
                weekPaid += out;
                staff.remove(person);
                formerStaff.put(person.person().toString(), day);
                if (out > 0) {
                    paid.merge(person.person(), out, Long::sum);
                }
                news.add(new StaffNews(StaffNews.Kind.QUIT, person.person(), person.name(), out, lines.nextInt(QUIT_LINES)));
                continue;
            }
            // A striker's demand is their request.
            long asked = strike != null && strike.striking(person.person()) ? 0 : person.askForRaise(day, outlook);
            if (asked > 0) {
                news.add(new StaffNews(StaffNews.Kind.ASKED, person.person(), person.name(), asked, 0));
            }
        }
        callStrike(day, outlooks, news, false);
    }

    /**
     * Payday's answer to a strike that started before today. Anyone no longer on the staff, or now paid what they asked, has left it
     * first. Silence is a refusal, exactly.
     */
    private void settleStrike(long day, Map<UUID, Long> paid, List<StaffNews> news) {
        if (strike == null || strike.startDay() >= day) {
            return;
        }
        Map<String, Long> still = new LinkedHashMap<>();
        for (Staff person : staff) {
            if (strike.striking(person.person()) && person.payCents() < strike.demand(person.person())) {
                still.put(person.person().toString(), strike.demand(person.person()));
            }
        }
        strike = strike.with(still);
        List<Staff> strikers = staff.stream().filter(person -> strike.striking(person.person())).toList();
        if (strikers.isEmpty()) {
            strike = null;
            return;
        }
        if (strike.answer() == Staff.GRANTED) {
            for (Staff person : strikers) {
                person.grant(strike.demand(person.person()));
            }
            news.add(new StaffNews(StaffNews.Kind.STRIKE_GRANTED, strikers.getFirst().person(), strikers.getFirst().name(), 0, strikers.size()));
            strike = null;
            return;
        }
        strikers.forEach(person -> person.refuse(day));
        strike = strike.refused();
        if (strike.refusals() < Strike.WALKOUT_REFUSALS) {
            news.add(new StaffNews(StaffNews.Kind.STRIKE_REFUSED, strikers.getFirst().person(), strikers.getFirst().name(), 0, strike.refusals()));
            return;
        }
        // They walk out together, and a walkout after a refusal costs half the severance, as one person's does.
        for (Staff person : strikers) {
            long owed = person.takeOwed() + severanceFor(person) / 2;
            long out = Math.min(owed, vault);
            vault -= out;
            weekPaid += out;
            staff.remove(person);
            formerStaff.put(person.person().toString(), day);
            if (out > 0) {
                paid.merge(person.person(), out, Long::sum);
            }
            news.add(new StaffNews(StaffNews.Kind.WALKED_OUT, person.person(), person.name(), out, 0));
        }
        strike = null;
    }

    /** Brings everyone who has been here a week out on strike, whatever their mood. Only for an operator's test command and tests. */
    Optional<StaffNews> forceStrike(Map<UUID, Staff.Outlook> outlooks) {
        List<StaffNews> news = new ArrayList<>();
        callStrike(clock(), outlooks, news, true);
        return news.stream().findFirst();
    }

    /** Brings the staff out on strike if enough of them are disgruntled, and the last strike was long enough ago. */
    private void callStrike(long day, Map<UUID, Staff.Outlook> outlooks, List<StaffNews> news, boolean forced) {
        if (strike != null || !forced && day - lastStrikeDay < Strike.COOLDOWN_DAYS) {
            return;
        }
        List<Staff> strikers = staff.stream()
                .filter(person -> day - person.hiredDay() >= PAYDAY_INTERVAL && (forced || person.wouldStrike()))
                .toList();
        if (strikers.size() < Strike.MIN_STRIKERS || !forced && 2 * strikers.size() < staff.size()) {
            return;
        }
        Map<String, Long> demands = new LinkedHashMap<>();
        long extra = 0;
        for (Staff person : strikers) {
            long demand = person.demand(outlook(outlooks, person));
            demands.put(person.person().toString(), demand);
            extra += demand - person.payCents();
            // One request for them all, which replaces any they had open.
            person.withdrawRequest();
        }
        strike = new Strike(day, demands, Staff.NO_ANSWER, 0);
        lastStrikeDay = day;
        news.add(new StaffNews(StaffNews.Kind.STRIKE_STARTED, strikers.getFirst().person(), strikers.getFirst().name(), extra, strikers.size()));
    }
}
