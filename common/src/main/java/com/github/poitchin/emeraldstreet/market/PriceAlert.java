package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * A price a player asked to hear about: once the stock's price is at or past {@code cents} in its direction, a notice says so and the
 * alert is gone. The direction is the way the price had to go from where it stood when the alert was set. Nothing here moves money.
 *
 * @param rising whether the price has to rise to {@code cents}, or else fall to it
 */
public record PriceAlert(String ticker, long cents, boolean rising) {
    public static final Codec<PriceAlert> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("ticker").forGetter(PriceAlert::ticker),
            Codec.LONG.fieldOf("cents").forGetter(PriceAlert::cents),
            Codec.BOOL.fieldOf("rising").forGetter(PriceAlert::rising)
    ).apply(i, PriceAlert::new));

    /** Whether a price of {@code midCents} has reached it. */
    boolean reached(long midCents) {
        return rising ? midCents >= cents : midCents <= cents;
    }

    /**
     * The same alert after the stock splits ({@code direction} above 0) or merges its shares, by {@code ratio}: the price it waits for
     * moves with the price, so a split neither sets it off nor strands it.
     */
    PriceAlert split(int direction, int ratio) {
        long moved = direction > 0 ? Math.round((double) cents / ratio) : Math.multiplyExact(cents, ratio);
        return new PriceAlert(ticker, Math.clamp(moved, Market.MIN_CENTS, Market.MAX_CENTS), rising);
    }
}
