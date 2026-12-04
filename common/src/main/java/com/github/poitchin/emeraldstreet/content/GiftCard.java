package com.github.poitchin.emeraldstreet.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * A prepaid emerald balance saved on a gift card. Unlike a bank card, it is never tied to an Exchange account and cannot be deposited at a
 * Terminal: whoever holds it spends its remaining emeralds at villagers until it runs dry, when the card is used up.
 *
 * @param balance emeralds still left on the card
 */
public record GiftCard(int balance) {
    public static final Codec<GiftCard> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("balance").forGetter(GiftCard::balance)
    ).apply(i, GiftCard::new));

    public GiftCard {
        balance = Math.max(0, balance);
    }

    /** A fresh gift card loaded with this many emeralds. */
    public static GiftCard full(int emeralds) {
        return new GiftCard(emeralds);
    }

    /** Whether this card can cover a trade of {@code emeralds}. */
    public boolean covers(int emeralds) {
        return emeralds > 0 && balance >= emeralds;
    }

    /** This card after paying {@code emeralds}. */
    public GiftCard spend(int emeralds) {
        return new GiftCard(Math.max(0, balance - Math.max(0, emeralds)));
    }

    /** Whether nothing is left on the card. */
    public boolean isEmpty() {
        return balance <= 0;
    }
}
