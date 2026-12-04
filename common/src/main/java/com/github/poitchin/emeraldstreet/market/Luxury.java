package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * Something the Terminal's Shop sells: an item nobody needs at a price nobody should pay. Buying one removes the money
 * on {@link Ledger.Line#LUXURIES}: it gives no advantage, is never bought back, doesn't raise the borrowing limit and isn't a loss for
 * tax. The exchange only keeps the money side; what the items are and how they're handed over is the server's
 * ({@code server/LuxuryCatalog}, from the same file's {@code items}).
 *
 * @param id          the file's ID with its namespace, such as {@code emeraldstreet:suit}, which is also what a {@link Subscription}
 *                    and the luxuries owed are kept under
 * @param maker       the ticker printed on the label. Only a name: no money goes to it
 * @param priceCents  what buying one costs, more than 0
 * @param weeklyCents what it costs each week after that, or 0 for something bought once. The first week is in the price
 * @param edition     how many the Shop will ever sell on this server, each numbered ("No. 3 of 10"), or 0 for as many as anyone buys
 * @param riseCents   how much more each one of an edition costs than the one before: the first is {@code priceCents}. 0 for no edition
 */
public record Luxury(String id, String maker, long priceCents, long weeklyCents, int edition, long riseCents) {
    /** The most a price can be, to keep a typo in a file from emptying an account. */
    public static final long MAX_PRICE_CENTS = 1_000_000 * Money.CENTS_PER_EMERALD;
    /** The membership whose paid weeks put a small emerald by the member's name in the rankings. Only a mark: it does nothing else. */
    public static final String EMERALD_CLUB = "emeraldstreet:emerald_club";

    /** The largest edition a file may ask for. A number on the item is only exclusive if there are few of them. */
    public static final int MAX_EDITION = 1000;
    /** Most characters a luxury's namespaced ID may have, matching the packet limit. */
    public static final int MAX_ID_LENGTH = 128;

    public Luxury {
        String problem = problem(id, priceCents, weeklyCents, edition, riseCents);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
    }

    private static String problem(String id, long priceCents, long weeklyCents, int edition, long riseCents) {
        if (id == null || id.isEmpty() || id.length() > MAX_ID_LENGTH) {
            return "A luxury's ID must be 1 to " + MAX_ID_LENGTH + " characters: " + id;
        }
        if (priceCents <= 0 || priceCents > MAX_PRICE_CENTS || weeklyCents < 0 || weeklyCents > MAX_PRICE_CENTS) {
            return "A luxury's price must be above 0 and its weekly charge at least 0, and neither huge: " + id;
        }
        if (edition < 0 || edition > MAX_EDITION || riseCents < 0 || riseCents > MAX_PRICE_CENTS || edition == 0 && riseCents > 0
                || priceCents + Math.max(0, edition - 1) * riseCents > MAX_PRICE_CENTS) {
            return "A luxury's edition must be 0 to " + MAX_EDITION + ", its rise at least 0 and only with an"
                    + " edition, and its last copy not huge: " + id;
        }
        return null;
    }

    /** One for as many as anyone buys, at one price. */
    public Luxury(String id, String maker, long priceCents, long weeklyCents) {
        this(id, maker, priceCents, weeklyCents, 0, 0);
    }

    /**
     * Reads the money side of {@code data/<namespace>/emeraldstreet/luxury/<id>.json}: {@code price}, {@code weekly} and
     * {@code rise} in emeralds, to the cent, the {@code edition}'s size and the {@code maker}'s ticker. Every other field, such as {@code items}, is the server's.
     */
    public static MapCodec<Luxury> codec(String id) {
        record Raw(String maker, long price, long weekly, int edition, long rise) {
        }
        return RecordCodecBuilder.<Raw>mapCodec(i -> i.group(
                Codec.STRING.optionalFieldOf("maker", "").forGetter(Raw::maker),
                EMERALDS.fieldOf("price").forGetter(Raw::price),
                EMERALDS.optionalFieldOf("weekly", 0L).forGetter(Raw::weekly),
                Codec.intRange(0, MAX_EDITION).optionalFieldOf("edition", 0).forGetter(Raw::edition),
                EMERALDS.optionalFieldOf("rise", 0L).forGetter(Raw::rise)
        ).apply(i, Raw::new)).flatXmap(raw -> {
            String problem = problem(id, raw.price(), raw.weekly(), raw.edition(), raw.rise());
            return problem != null ? DataResult.error(() -> problem)
                    : DataResult.success(new Luxury(id, raw.maker(), raw.price(), raw.weekly(), raw.edition(), raw.rise()));
        }, luxury -> DataResult.success(new Raw(luxury.maker(), luxury.priceCents(), luxury.weeklyCents(), luxury.edition(), luxury.riseCents())));
    }

    /** An amount in emeralds, such as {@code 250} or {@code 2.5}, kept in cents. More decimals than a cent is an error, not a rounding. */
    private static final Codec<Long> EMERALDS = Codec.DOUBLE.comapFlatMap(emeralds -> {
        double cents = emeralds * Money.CENTS_PER_EMERALD;
        if (!Double.isFinite(cents) || Math.abs(cents) > MAX_PRICE_CENTS || Math.abs(cents - Math.rint(cents)) > 1e-6) {
            return DataResult.error(() -> "Not an amount of emeralds to the cent: " + emeralds);
        }
        return DataResult.success((long) Math.rint(cents));
    }, cents -> (double) cents / Money.CENTS_PER_EMERALD);

    public boolean weekly() {
        return weeklyCents > 0;
    }

    public boolean limited() {
        return edition > 0;
    }

    /** What the next one costs once this many of the edition have sold. Only the Shop's words say it changed, never this sum. */
    public long priceAfter(int sold) {
        return priceCents + (long) Math.min(sold, Math.max(0, edition - 1)) * riseCents;
    }

    /**
     * A luxury paid for and not yet handed over, with its number if it's one of an edition.
     *
     * @param luxury the luxury's ID
     * @param number which of the edition it is, from 1, or 0 for no edition
     * @param of     how many the edition was when it was bought, or 0
     */
    public record Owed(String luxury, int number, int of) {
        private static final Codec<Owed> NUMBERED = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("luxury").forGetter(Owed::luxury),
                Codec.INT.optionalFieldOf("number", 0).forGetter(Owed::number),
                Codec.INT.optionalFieldOf("of", 0).forGetter(Owed::of)
        ).apply(i, Owed::new));
        /** An unnumbered one saves as its ID alone, as every one did before editions, so older saves still load. */
        static final Codec<Owed> CODEC = Codec.either(Codec.STRING, NUMBERED).xmap(
                either -> either.map(Owed::of, owed -> owed),
                owed -> owed.number() == 0 ? com.mojang.datafixers.util.Either.left(owed.luxury()) : com.mojang.datafixers.util.Either.right(owed));

        public static Owed of(String luxury) {
            return new Owed(luxury, 0, 0);
        }
    }

    /**
     * A weekly charge the player signed up for, at the weekly price they agreed to. It's paid for each week the player is seen, as long
     * as it's {@code renewing}. A week that can't be paid lapses it, and cancelling stops it renewing: either way the week already paid
     * runs out, and nothing more is owed. There are never arrears or a fine.
     *
     * @param luxury      the luxury's ID
     * @param weeklyCents what each week costs
     * @param paidWeek    the last week paid for, by {@link Exchange#week()}. It's in force while that's this week
     * @param renewing    whether the next week the player is seen will be charged
     * @param claimedWeek for a policy, the last week a claim on it was settled, or -1 for never: one a week
     */
    public record Subscription(String luxury, long weeklyCents, long paidWeek, boolean renewing, long claimedWeek) {
        static final Codec<Subscription> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("luxury").forGetter(Subscription::luxury),
                Codec.LONG.fieldOf("weekly").forGetter(Subscription::weeklyCents),
                Codec.LONG.fieldOf("paid_week").forGetter(Subscription::paidWeek),
                Codec.BOOL.fieldOf("renewing").forGetter(Subscription::renewing),
                Codec.LONG.optionalFieldOf("claimed_week", -1L).forGetter(Subscription::claimedWeek)
        ).apply(i, Subscription::new));

        /** One never claimed on. */
        public Subscription(String luxury, long weeklyCents, long paidWeek, boolean renewing) {
            this(luxury, weeklyCents, paidWeek, renewing, -1);
        }

        /** Whether this week is paid for: the membership shows. */
        public boolean active(long week) {
            return paidWeek >= week;
        }

        Subscription paidFor(long week) {
            return new Subscription(luxury, weeklyCents, week, true, claimedWeek);
        }

        Subscription claimed(long week) {
            return new Subscription(luxury, weeklyCents, paidWeek, renewing, week);
        }

        Subscription stopped() {
            return new Subscription(luxury, weeklyCents, paidWeek, false, claimedWeek);
        }
    }
}
