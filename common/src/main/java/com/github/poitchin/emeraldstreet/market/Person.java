package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;

/**
 * Someone a company can hire from the exchange's generated {@link Pool}, or a named {@link Trader} from a legacy save. Both are
 * built here by the same code, so a trader and a pool person with the same ID would be the same person.
 *
 * <p>Skill, greed, loyalty and temperament are hidden, so their accessors are package-private: only the name and look leave
 * {@code market/}, and a client only gets words and tiers drawn from the rest.
 */
public final class Person {
    /** Skill, greed, CV and loyalty, in that order, so that traders kept theirs when this was split out of {@link Trader}. */
    private static final long TRAITS_STREAM = 0x5EED_5717_C0FFEEL;
    private static final long LOOK_STREAM = 0x100C_FACEL;

    static final Codec<Person> CODEC = RecordCodecBuilder.create(i -> i.group(
            SavedCodecs.UUID.fieldOf("id").forGetter(Person::id),
            Codec.STRING.fieldOf("name").forGetter(Person::name),
            Temperament.CODEC.fieldOf("personality").forGetter(Person::temperament),
            Codec.DOUBLE.fieldOf("skill").forGetter(Person::skill),
            Codec.DOUBLE.fieldOf("greed").forGetter(Person::greed),
            Codec.DOUBLE.fieldOf("loyalty").forGetter(Person::loyalty),
            Codec.INT.fieldOf("cv_line").forGetter(Person::cvLine),
            Codec.STRING.optionalFieldOf("look", Trader.LOOKS.getFirst()).forGetter(Person::look)
    ).apply(i, (id, name, temperament, skill, greed, loyalty, cvLine, look) -> new Person(id, name, temperament, skill, greed, loyalty,
            Math.floorMod(cvLine, Staff.CV_LINES), Trader.LOOKS.contains(look) ? look : Trader.LOOKS.getFirst())));

    private final UUID id;
    private final String name;
    private final Temperament temperament;
    private final double skill;
    private final double greed;
    private final double loyalty;
    private final int cvLine;
    private final String look;

    private Person(UUID id, String name, Temperament temperament, double skill, double greed, double loyalty, int cvLine, String look) {
        this.id = id;
        this.name = name;
        this.temperament = temperament;
        this.skill = skill;
        this.greed = greed;
        this.loyalty = loyalty;
        this.cvLine = cvLine;
        this.look = look;
    }

    /**
     * Someone whose name and temperament are known, with everything hidden drawn from their ID.
     *
     * @param look which villager they look like, or null to draw it from their ID too
     */
    static Person drawn(UUID id, String name, Temperament temperament, String look) {
        SplittableRandom traits = new SplittableRandom(mix(id) ^ TRAITS_STREAM);
        double skill = Staff.logNormal(traits, 0.3);
        double greed = traits.nextDouble();
        int cvLine = traits.nextInt(Staff.CV_LINES);
        // Drawn last, so that adding it changed nobody's skill, greed or CV.
        double loyalty = traits.nextDouble();
        return new Person(id, name, temperament, skill, greed, loyalty, cvLine, look == null ? drawnLook(id) : look);
    }

    static String drawnLook(UUID id) {
        return Trader.LOOKS.get(new SplittableRandom(mix(id) ^ LOOK_STREAM).nextInt(Trader.LOOKS.size()));
    }

    private static long mix(UUID id) {
        return id.getMostSignificantBits() * 31 + id.getLeastSignificantBits();
    }

    /** Their ID, which for a trader is also their account's. A pool person has no account. */
    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    /** Which villager type they look like, from {@link Trader#LOOKS}. Only for show. */
    public String look() {
        return look;
    }

    /** Hidden, and only shows in how they do the job. */
    Temperament temperament() {
        return temperament;
    }

    Traits traits() {
        return Traits.of(temperament);
    }

    /** How good they'd be at a job, around 1. Hidden: players only see a CV and, for a trader, the trading record. */
    double skill() {
        return skill;
    }

    /** How much they'd ask for, from 0 to 1. Hidden. */
    double greed() {
        return greed;
    }

    /** How long they put up with a job they've started looking to leave, from 0 to 1. Hidden. */
    double loyalty() {
        return loyalty;
    }

    /** Which of the lang file's work histories their CV tells. */
    int cvLine() {
        return cvLine;
    }

    /** Which temperament-hinting CV habit line (~70% correlated with true temperament) they show. */
    public int habitLine() {
        return Staff.habitLine(id, temperament);
    }

    /** The same person, whatever was drawn when. A person is who their ID says. */
    @Override
    public boolean equals(Object other) {
        return other instanceof Person person && person.id.equals(id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    /** First names and surnames for the pool. Satirical, and never a real trader's. */
    static final List<String> FIRST_NAMES = List.of("Ada", "Agnes", "Alfie", "Ambrose", "Archie", "Barnaby", "Bartholomew",
            "Beatrix", "Bertie", "Blossom", "Cecily", "Clem", "Constance", "Cuthbert", "Dot", "Dulcie", "Edwin", "Effie", "Elspeth",
            "Enid", "Ezra", "Fern", "Fitz", "Florrie", "Gertie", "Gideon", "Gus", "Hattie", "Hector", "Hettie", "Horace", "Ida",
            "Ignatius", "Ivo", "Ivy", "Jasper", "Jemima", "Juno", "Kit", "Lavinia", "Lettice", "Lionel", "Mabel", "Margery",
            "Marmaduke", "Maud", "Mungo", "Myrtle", "Nell", "Nigel", "Norris", "Obadiah", "Olive", "Ozzy", "Percy", "Peregrine",
            "Pip", "Prue", "Quentin", "Quill", "Rosalind", "Rufus", "Rupert", "Sid", "Silas", "Sybil", "Tabitha", "Thaddeus",
            "Tilly", "Ulric", "Ursula", "Vi", "Violet", "Wilf", "Winnie", "Xanthe", "Yorick", "Zachary", "Zelda");
    static final List<String> SURNAMES = List.of("Applewhite", "Ashdown", "Badgerton", "Barleycorn", "Biscuit", "Bramble",
            "Bumblestead", "Butterworth", "Cobblestone", "Crabtree", "Crumpet", "Dimwick", "Dollop", "Dribblesworth", "Eggleston",
            "Elderflower", "Fenwick", "Fiddlesby", "Furrow", "Gherkin", "Gooseberry", "Gravelly", "Grumbleton", "Haddock",
            "Haystack", "Hopwood", "Inglenook", "Inkpen", "Jollibrook", "Juniper", "Kettleby", "Kipperton", "Larkspur", "Lumpkin",
            "Marrowfat", "Mossbank", "Muddleton", "Nettleford", "Noggin", "Nutmeg", "Oddfellow", "Oxley", "Parsnip", "Pickering",
            "Puddleby", "Quarrington", "Quibble", "Ramsbottom", "Rhubarb", "Rookwood", "Scuttlebutt", "Snodgrass", "Sprocket",
            "Thistlewood", "Tidwell", "Trundle", "Turnip", "Underhill", "Upjohn", "Vexley", "Wafflestone", "Whitlock",
            "Wobblestone", "Woolsey", "Yarrow", "Yelland", "Zigglesworth");
}
