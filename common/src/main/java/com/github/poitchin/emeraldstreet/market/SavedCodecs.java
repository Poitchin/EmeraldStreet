package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Decoder;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * The codecs every saved enum and UUID goes through, so that a value a later version removed, or a hand-edited save, is handled on
 * purpose and never throws while a world loads. An enum is saved by its ID, which is its lower-case name unless the enum says
 * otherwise; what is written never changes.
 */
public final class SavedCodecs {
    /** A UUID saved as text. Text that isn't one is an error, never an exception. */
    public static final Codec<UUID> UUID = Codec.STRING.comapFlatMap(
            text -> uuid(text).map(DataResult::success).orElseGet(() -> DataResult.error(() -> "Not a UUID: " + text)),
            java.util.UUID::toString);

    private SavedCodecs() {
    }

    /** The usual ID of an enum value: its name in lower case. */
    public static String lowerCase(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    /** The value whose ID is {@code key}, if there is one. */
    public static <E> Optional<E> find(E[] values, Function<E, String> id, String key) {
        for (E value : values) {
            if (id.apply(value).equals(key)) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }

    /** Saves a value by its ID. An unknown ID reads as {@code fallback}. */
    public static <E> Codec<E> keyed(E[] values, Function<E, String> id, E fallback) {
        return Codec.STRING.xmap(key -> find(values, id, key).orElse(fallback), id);
    }

    /** Saves a value by its ID. An unknown ID is an error naming {@code what} it should have been. */
    public static <E> Codec<E> strict(E[] values, Function<E, String> id, String what) {
        return Codec.STRING.comapFlatMap(key -> find(values, id, key).map(DataResult::success)
                .orElseGet(() -> DataResult.error(() -> "Unknown " + what + " " + key)), id);
    }

    /** The UUID this text spells, if it spells one. */
    public static Optional<UUID> uuid(String text) {
        try {
            return Optional.of(java.util.UUID.fromString(text));
        } catch (IllegalArgumentException notOne) {
            return Optional.empty();
        }
    }

    /**
     * A list written as {@code element.listOf()} writes it, which reads every entry it can and drops the ones it can't, rather than lose
     * the rest of the world with them.
     */
    public static <T> Codec<List<T>> droppingBad(Codec<T> element) {
        Decoder<List<T>> lenient = Codec.PASSTHROUGH.listOf()
                .map(entries -> entries.stream().flatMap(entry -> element.parse(entry).result().stream()).toList());
        return Codec.of(element.listOf(), lenient);
    }
}
