package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * What an owner decides as head of a company: the part of a business type's day that the owner's choices steer, such as a co-op's
 * {@link Harvest} or a quarry's {@link Dig}. A {@link PlayerCompany} holds one,
 * of its {@link BusinessType}'s {@link Kind}, runs it in {@link PlayerCompany#runDay} at fixed points, and saves it under the kind's
 * field. A new type of decision is its own class and a line in {@link BusinessType#ALL}: nothing else in {@code market/} names it.
 *
 * <p>Every hook draws only from the company's streams it's handed, in the same order whatever the owner chose, so that a choice
 * can't change any luck. A hook that draws from the company's shared earnings stream changes every later draw that day, which
 * is why {@link #takings}'s default draws exactly what a type without a decision drew.
 *
 * <p>What a day did is kept on the decision until {@link #notices} reads it, right after the day: it isn't saved.
 */
public interface Decision {
    /** Which kind of decision this is, which says how it's saved and started. */
    Kind<?> kind();

    /**
     * The start of a day, before the staff's moods. A startup's ordered pivot begins here.
     *
     * @param streams the company's random stream for today with each ID, as {@link PlayerCompany} numbers them
     */
    default void startDay(LongFunction<SplittableRandom> streams) {
    }

    /**
     * What the day's work takes in, and what this decision costs today. The default is a type without a decision: earnings
     * arrive with the type's {@code lumpChance}, scaled by {@link #winFactor}, and follow the market by {@link #trend}.
     *
     * @param earnings the company's shared stream for the day, which the disasters and fraud are drawn from after this
     */
    default Takings takings(Workday day, SplittableRandom earnings) {
        BusinessType type = day.type();
        double chance = Math.min(1, type.lumpChance() * winFactor());
        double luck = earnings.nextDouble() < chance ? Staff.logNormal(earnings, type.noise()) / type.lumpChance() : 0;
        return new Takings(Math.round(day.usual() * luck * trend(type, day.marketTrend())), 0, false);
    }

    /** How much this decision multiplies the chance that earnings arrive today, for {@link #takings}'s default. */
    default double winFactor() {
        return 1;
    }

    /** How far the market's drift moves today's earnings, for {@link #takings}'s default. */
    default double trend(BusinessType type, double marketTrend) {
        return type.beta() == 0 ? 1 : Math.max(0, 1 + type.beta() * marketTrend * PlayerCompany.TREND_SCALE);
    }

    /**
     * Whether this decision's own losses take the place of the type's disasters, so that none are drawn. A disaster it has
     * itself is in {@link Takings#disaster}.
     */
    default boolean replacesDisasters() {
        return false;
    }

    /** The end of a day, after payday: surveys, reports and a manager's advice, each from a stream of its own. */
    default void endDay(Workday day) {
    }

    /**
     * How today's disaster is told, if this decision tells it differently from the type's usual words, with a headline for
     * everyone. Only asked on a day with a disaster.
     */
    default Optional<Told> toldDisaster(String company) {
        return Optional.empty();
    }

    /**
     * What the owner is told of today, in words. Asked right after the day.
     *
     * @param earned what the company earned today, after the monthly cap
     * @param losses what it lost today, after limited liability
     */
    default List<Notice> notices(String company, long earned, long losses, long capitalCents) {
        return List.of();
    }

    /** How a manager's newly issued advice leaned today, for {@link PlayerCompany.AdviceRecord}. */
    enum AdviceLean {
        NONE, BOLD, CAUTIOUS, NEUTRAL
    }

    /**
     * Whether the manager issued a new piece of advice today and how it leaned. Transient (not saved), read by
     * {@link PlayerCompany#runDay} right after {@link #endDay}.
     */
    default AdviceLean adviceToday() {
        return AdviceLean.NONE;
    }

    /**
     * Applies the manager's saved advice from yesterday's {@link #endDay} or camp arrival, used when a Manager acts as Interim CEO
     * while a listed company's owner is offline. Must draw zero random numbers.
     */
    default void applyAdvice() {
    }

    /** Answers an owner's choice, or says it isn't one this decision takes. */
    default Exchange.Result answer(Choice choice) {
        return choice.unanswered();
    }

    /** One of an owner's choices, as {@link Exchange#decide} takes them. */
    interface Choice {
        /** What's said when the owner's company doesn't make this choice. */
        Exchange.Result unanswered();
    }

    /**
     * What a decision is told of the day.
     *
     * @param usual   what the workers usually earn in a day, with the manager's boost and the crews
     * @param manager the company's manager, or null
     * @param workers how many workers it has, not counting hired hands
     * @param streams the company's random stream for today with each ID
     */
    record Workday(BusinessType type, boolean payday, double usual, long capitalCents, double marketTrend, boolean doingWell,
                   Staff manager, int workers, LongFunction<SplittableRandom> streams) {
        SplittableRandom stream(long id) {
            return streams.apply(id);
        }
    }

    /**
     * @param revenue  what the day's work took in
     * @param costs    what this decision cost today, which vanishes
     * @param disaster whether it had a disaster of its own today, whose cost is in {@code costs}
     * @param acquired what a buyer paid for the whole company today, which closes it, or 0. It's a buyer, not customers, so the
     *                 monthly demand doesn't hold it back
     */
    record Takings(long revenue, long costs, boolean disaster, long acquired) {
        Takings(long revenue, long costs, boolean disaster) {
            this(revenue, costs, disaster, 0);
        }

        /** The same day, on which a buyer also paid {@code price} for the company. */
        Takings acquired(long price) {
            return new Takings(revenue, costs, disaster, price);
        }
    }

    /** A disaster told in other words, and the headline everyone reads, which names the company. */
    record Told(Notice notice, String headline) {
    }

    /**
     * A kind of decision.
     *
     * @param field        what a company's decision of this kind is saved under. Never change it, or old worlds lose theirs
     * @param blank        a decision for a company saved before this kind existed
     * @param fresh        a new company's decision, from the company's streams on its founding day
     * @param followsOwner whether the owner's next company of this kind takes it over, so that closing and founding again
     *                     resets nothing. The owner's other companies in between keep it too
     */
    record Kind<D extends Decision>(String field, Class<D> type, Codec<D> codec, Supplier<D> blank,
                                    Function<LongFunction<SplittableRandom>, D> fresh, boolean followsOwner) {
        /** A new company's decision, which is the one the owner's last company left, for a kind that follows them. */
        D start(Map<String, Decision> kept, LongFunction<SplittableRandom> streams) {
            Decision last = followsOwner ? kept.get(field) : null;
            return type.isInstance(last) ? type.cast(last) : fresh.apply(streams);
        }

        private <T> DataResult<T> encode(DynamicOps<T> ops, Decision decision) {
            return codec.encodeStart(ops, type.cast(decision));
        }
    }

    /** Every kind of decision a business type has. */
    static List<Kind<?>> kinds() {
        return BusinessType.ALL.stream().<Kind<?>>map(BusinessType::decision).distinct().toList();
    }

    /**
     * Decisions saved each under their kind's field, which reads any kind's field that's there. The kinds are found when it's used,
     * not when it's built, so that loading this class loads no business type.
     */
    MapCodec<Map<String, Decision>> SAVED = new MapCodec<>() {
        @Override
        public <T> Stream<T> keys(DynamicOps<T> ops) {
            return kinds().stream().map(kind -> ops.createString(kind.field()));
        }

        @Override
        public <T> DataResult<Map<String, Decision>> decode(DynamicOps<T> ops, MapLike<T> input) {
            // Combined as optional fields are, so that a bad one is an error that keeps the rest as a partial result.
            DataResult<Map<String, Decision>> found = DataResult.success(new LinkedHashMap<>());
            for (Kind<?> kind : kinds()) {
                T value = input.get(kind.field());
                if (value != null) {
                    found = found.apply2((map, decision) -> {
                        map.put(kind.field(), decision);
                        return map;
                    }, kind.codec().parse(ops, value));
                }
            }
            return found;
        }

        @Override
        public <T> RecordBuilder<T> encode(Map<String, Decision> input, DynamicOps<T> ops, RecordBuilder<T> prefix) {
            input.values().forEach(decision -> prefix.add(decision.kind().field(), decision.kind().encode(ops, decision)));
            return prefix;
        }
    };
}
