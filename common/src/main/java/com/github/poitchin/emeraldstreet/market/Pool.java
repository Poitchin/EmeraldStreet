package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;

/**
 * The hiring pool: villagers drawn from the world's seed and an index, sized to the number of open companies so every founder
 * has candidates to choose from independently of NPC stock {@link Trader}s. They are built by {@link Person#drawn} and carry
 * factual career histories ({@link Career}) alongside their savings.
 *
 * <p>Their wages go to savings kept here, on the traders' book's {@link Ledger.Line#HIRED_WAGES}, and leave the economy. Savings
 * only feed their {@link Staff.Outlook}: they spend {@link #SPEND_CENTS} a day, so someone out of work long enough gets needy.
 *
 * <p>The pool is topped up weekly to {@link #target}. It shrinks only by dropping people nobody employs, newest first, so a
 * person on a company's books is never removed.
 */
public final class Pool {
    /** How many there are before anyone founds a company. */
    static final int BASE = 14;
    /** And how many more for each open company. The most a company employs is 7, so a solo founder always has a choice. */
    static final int PER_COMPANY = 4;
    /** Savings that feel comfortable, which is what {@link Staff.Outlook#savings} is a share of. */
    static final long COMFORTABLE_CENTS = 100 * Money.CENTS_PER_EMERALD;
    /** What they live on each day, in work or out of it. A co-op worker's usual pay, so only better jobs build savings. */
    static final long SPEND_CENTS = Money.CENTS_PER_EMERALD;
    private static final long POOL_STREAM = 5000;
    /** Names have their own stream, so redrawing one, or changing the lists, leaves everyone's temperament and savings as they were. */
    private static final long NAME_STREAM = 5001;
    /** Draws tried for a name whose first name and surname are both new to the pool, before any name nobody has will do. */
    private static final int FRESH_NAME_TRIES = 24;
    /** Draws tried for a name nobody has, before a shared one has to do. */
    private static final int NAME_TRIES = 64;
    /** Shares of each temperament: 2 momentum, 2 maverick, 3 methodical, 1 stoic. */
    private static final int[] MIX = {2, 2, 3, 1};

    /** Factual server-side employment history for someone in the pool. */
    public record Career(int jobsHeld, long daysWorked, int jobsQuit, String lastEmployer) {
        public static final Career NONE = new Career(0, 0, 0, "");

        static final Codec<Career> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.optionalFieldOf("jobs_held", 0).forGetter(Career::jobsHeld),
                Codec.LONG.optionalFieldOf("days_worked", 0L).forGetter(Career::daysWorked),
                Codec.INT.optionalFieldOf("jobs_quit", 0).forGetter(Career::jobsQuit),
                Codec.STRING.optionalFieldOf("last_employer", "").forGetter(Career::lastEmployer)
        ).apply(i, (jobsHeld, daysWorked, jobsQuit, lastEmployer) -> new Career(
                Math.max(0, jobsHeld), Math.max(0, daysWorked), Math.max(0, jobsQuit), lastEmployer)));

        public long weeksWorked() {
            return daysWorked / PlayerCompany.PAYDAY_INTERVAL;
        }

        Career hired() {
            return new Career(jobsHeld + 1, daysWorked, jobsQuit, lastEmployer);
        }

        Career workedDay() {
            return new Career(jobsHeld, daysWorked + 1, jobsQuit, lastEmployer);
        }

        Career left(String employer, boolean quit) {
            return new Career(jobsHeld, daysWorked, quit ? jobsQuit + 1 : jobsQuit, employer);
        }
    }

    /** Someone in the pool, with their savings and career history. */
    static final class Member {
        static final Codec<Member> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.fieldOf("index").forGetter(member -> member.index),
                Person.CODEC.fieldOf("person").forGetter(member -> member.person),
                Codec.LONG.optionalFieldOf("savings", 0L).forGetter(member -> member.savingsCents),
                Career.CODEC.optionalFieldOf("career", Career.NONE).forGetter(member -> member.career)
        ).apply(i, Member::new));

        final int index;
        final Person person;
        long savingsCents;
        Career career;

        Member(int index, Person person, long savingsCents) {
            this(index, person, savingsCents, Career.NONE);
        }

        Member(int index, Person person, long savingsCents, Career career) {
            this.index = index;
            this.person = person;
            this.savingsCents = Math.max(0, savingsCents);
            this.career = career;
        }
    }

    static final Codec<Pool> CODEC = RecordCodecBuilder.create(i -> i.group(
            SavedCodecs.droppingBad(Member.CODEC).optionalFieldOf("members", List.of()).forGetter(pool -> pool.members),
            Codec.INT.optionalFieldOf("next_index", 0).forGetter(pool -> pool.nextIndex)
    ).apply(i, Pool::new));

    private final List<Member> members;
    private int nextIndex;

    Pool() {
        this(List.of(), 0);
    }

    private Pool(List<Member> members, int nextIndex) {
        this.members = new ArrayList<>(members);
        this.nextIndex = Math.max(nextIndex, members.stream().mapToInt(member -> member.index + 1).max().orElse(0));
    }

    /** How big the pool should be with this many companies open. */
    static int target(int companies) {
        return target(companies, 0);
    }

    /** How big the pool should be with this many companies open, and this many crew lead places between them, one more for each. */
    static int target(int companies, int leadPlaces) {
        return BASE + PER_COMPANY * companies + leadPlaces;
    }

    /** The {@code index}th person this world's pool draws. The same world always draws the same people in the same order. */
    static Member draw(long seed, int index, Set<String> takenNames) {
        UUID id = UUID.nameUUIDFromBytes((seed + POOL_STREAM + "/pool/" + index).getBytes(StandardCharsets.UTF_8));
        SplittableRandom random = new SplittableRandom(id.getMostSignificantBits() ^ id.getLeastSignificantBits() ^ POOL_STREAM);
        String name = drawName(id, takenNames);
        int share = random.nextInt(MIX[0] + MIX[1] + MIX[2] + MIX[3]);
        Temperament temperament = Temperament.values()[0];
        for (int kind = 0; kind < MIX.length; kind++) {
            if (share < MIX[kind]) {
                temperament = Temperament.values()[kind];
                break;
            }
            share -= MIX[kind];
        }
        long savings = Math.round(COMFORTABLE_CENTS * (0.3 + 1.2 * random.nextDouble()));
        return new Member(index, Person.drawn(id, name, temperament, null), savings);
    }

    /**
     * A name for the person with this ID. Nobody shares a whole name while there's another left, since a name is how a manager's
     * advice knows who judged; and while it can, the pool also avoids a first name or a surname someone already has.
     */
    private static String drawName(UUID id, Set<String> takenNames) {
        Set<String> firsts = new java.util.HashSet<>();
        Set<String> lasts = new java.util.HashSet<>();
        for (String taken : takenNames) {
            int space = taken.indexOf(' ');
            firsts.add(space < 0 ? taken : taken.substring(0, space));
            lasts.add(space < 0 ? taken : taken.substring(space + 1));
        }
        SplittableRandom random = new SplittableRandom(id.getMostSignificantBits() ^ id.getLeastSignificantBits() ^ NAME_STREAM);
        String drawn = "";
        for (int tries = 0; tries < NAME_TRIES; tries++) {
            String first = Person.FIRST_NAMES.get(random.nextInt(Person.FIRST_NAMES.size()));
            String last = Person.SURNAMES.get(random.nextInt(Person.SURNAMES.size()));
            drawn = first + " " + last;
            boolean fresh = !firsts.contains(first) && !lasts.contains(last);
            if (!takenNames.contains(drawn) && (fresh || tries >= FRESH_NAME_TRIES)) {
                return drawn;
            }
        }
        return drawn;
    }

    /**
     * Draws new people up to the target, and drops free ones, newest first, while there are more than it. Nobody employed is dropped.
     *
     * @param takenNames names already in use by traders, so that a pool person doesn't share one
     */
    void topUp(long seed, int target, Set<UUID> employed, Set<String> takenNames) {
        Set<String> names = new java.util.HashSet<>(takenNames);
        members.forEach(member -> names.add(member.person.name()));
        while (members.size() < target) {
            Member drawn = draw(seed, nextIndex++, names);
            names.add(drawn.person.name());
            members.add(drawn);
        }
        for (int at = members.size() - 1; at >= 0 && members.size() > target; at--) {
            if (!employed.contains(members.get(at).person.id())) {
                members.remove(at);
            }
        }
    }

    Member member(UUID id) {
        for (Member member : members) {
            if (member.person.id().equals(id)) {
                return member;
            }
        }
        return null;
    }

    /** Adds someone made by hand, for tests that need people alike in every way. */
    void admit(Person person, long savingsCents) {
        members.add(new Member(nextIndex++, person, savingsCents));
    }

    boolean contains(UUID id) {
        return member(id) != null;
    }

    List<Person> people() {
        return members.stream().map(member -> member.person).toList();
    }

    /** Everyone nobody employs, sorted by name so the list doesn't shuffle. */
    List<Person> free(Set<UUID> employed) {
        return members.stream().map(member -> member.person).filter(person -> !employed.contains(person.id()))
                .sorted(Comparator.comparing(Person::name)).toList();
    }

    int size() {
        return members.size();
    }

    /** A day's living, in work or out of it. */
    void spendDay() {
        members.forEach(member -> member.savingsCents = Math.max(0, member.savingsCents - SPEND_CENTS));
    }

    /** Wages that left a vault for someone in the pool. */
    void pay(UUID id, long cents) {
        Member member = member(id);
        if (member != null) {
            member.savingsCents = Math.addExact(member.savingsCents, cents);
        }
    }

    Career career(UUID id) {
        Member member = member(id);
        return member == null ? Career.NONE : member.career;
    }

    void noteHired(UUID id) {
        Member member = member(id);
        if (member != null) {
            member.career = member.career.hired();
        }
    }

    void noteWorkedDay(UUID id) {
        Member member = member(id);
        if (member != null) {
            member.career = member.career.workedDay();
        }
    }

    void noteLeft(UUID id, String employer, boolean quit) {
        Member member = member(id);
        if (member != null) {
            member.career = member.career.left(employer, quit);
        }
    }
}
