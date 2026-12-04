package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * An order waiting for a price. It is checked once per market hour while the market is open, and then filled at the
 * market price, which can be worse than the trigger if the price jumped past it. Its money is not set aside in advance.
 */
public record PendingOrder(long id, Type type, String ticker, long shares, long triggerCents) {
    public enum Type {
        LIMIT_BUY(true, false), LIMIT_SELL(false, true), STOP_SELL(false, false), STOP_COVER(true, true);

        final boolean buys;
        /** Whether it triggers when the price rises to the trigger, rather than falls to it. */
        final boolean onRise;

        Type(boolean buys, boolean onRise) {
            this.buys = buys;
            this.onRise = onRise;
        }

        public String id() {
            return SavedCodecs.lowerCase(this);
        }

        /**
         * How many of an order's shares could fill with this many held: a buy fills them all, a sell only what is held long, and a
         * cover only what is held short. None means the order has no position to act on.
         */
        long fillable(long shares, long held) {
            return switch (this) {
                case LIMIT_BUY -> shares;
                case LIMIT_SELL, STOP_SELL -> Math.min(shares, Math.max(0, held));
                case STOP_COVER -> Math.min(shares, Math.max(0, -held));
            };
        }

        /** An order of a type a later version removed is an error, and {@link Account} drops it. */
        static final Codec<Type> CODEC = SavedCodecs.strict(values(), Type::id, "order type");
    }

    public static final Codec<PendingOrder> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("id").forGetter(PendingOrder::id),
            Type.CODEC.fieldOf("type").forGetter(PendingOrder::type),
            Codec.STRING.fieldOf("ticker").forGetter(PendingOrder::ticker),
            Codec.LONG.fieldOf("shares").forGetter(PendingOrder::shares),
            Codec.LONG.fieldOf("trigger").forGetter(PendingOrder::triggerCents)
    ).apply(i, PendingOrder::new));

    boolean triggered(long midCents) {
        return type.onRise ? midCents >= triggerCents : midCents <= triggerCents;
    }
}
