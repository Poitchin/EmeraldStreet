package com.github.poitchin.emeraldstreet.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;

import java.util.Locale;
import java.util.UUID;

/**
 * Whose account a bank card spends, saved on the card. Unlike {@link Purchase} and keepsakes, the server reads it back: a villager paid
 * with the card is paid from {@code owner}'s account, but only while {@code number} is that account's latest card and it isn't
 * cancelled. Nothing else on the card is trusted, so a card copied or edited can at most present a number the account refuses.
 *
 * @param owner  the account it spends
 * @param name   the owner's name when it was issued, embossed on it
 * @param number which of the account's cards it is, from 1: ordering a new one bumps the account's, and every older card is refused
 * @param design its look, one of {@link CardDesign#ALL}; only drawn, never trusted
 */
public record BankCard(UUID owner, String name, int number, String design) {
    public static final Codec<BankCard> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("owner").forGetter(BankCard::owner),
            Codec.STRING.fieldOf("name").forGetter(BankCard::name),
            Codec.INT.fieldOf("number").forGetter(BankCard::number),
            Codec.STRING.optionalFieldOf("design", CardDesign.EMERALD).forGetter(BankCard::design)
    ).apply(i, BankCard::new));

    /**
     * The long number embossed on the front, in four groups of four: from the owner's ID and which card it is, so a replacement reads
     * differently. The last group is the one the Terminal shows. It stands for nothing beyond that.
     */
    public String embossed() {
        long bits = owner.getMostSignificantBits() ^ owner.getLeastSignificantBits() ^ (number * 0x9E3779B97F4A7C15L);
        String digits = String.format(Locale.ROOT, "%016d", Long.remainderUnsigned(bits, 10_000_000_000_000_000L));
        return digits.substring(0, 4) + " " + digits.substring(4, 8) + " " + digits.substring(8, 12) + " " + digits.substring(12);
    }

    /** The last four digits of {@link #embossed()}, as the Terminal names the card. */
    public String lastDigits() {
        return lastDigits(owner, number);
    }

    public static String lastDigits(UUID owner, int number) {
        String embossed = new BankCard(owner, "", number, CardDesign.EMERALD).embossed();
        return embossed.substring(embossed.length() - 4);
    }
}
