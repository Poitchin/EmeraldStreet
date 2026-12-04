package com.github.poitchin.emeraldstreet.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.UUID;

/**
 * Who bought a luxury from the Terminal's Shop, saved on every item it hands over. The tooltip names the buyer, the
 * portrait is of them and the name plaque reads their name. The exchange never reads it back: it's no receipt and buys nothing back.
 *
 * @param buyer   the player who paid
 * @param name    their name when they paid, so it reads the same after they've gone
 * @param luxury  the luxury's ID, such as {@code emeraldstreet:portrait}
 * @param number  which of a limited edition this is, from 1, or 0 for a luxury with no edition. Its tooltip says so in words
 * @param of      how many the edition was when it was bought, or 0
 */
public record Purchase(UUID buyer, String name, String luxury, int number, int of) {
    public static final Codec<Purchase> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("buyer").forGetter(Purchase::buyer),
            Codec.STRING.fieldOf("name").forGetter(Purchase::name),
            Codec.STRING.fieldOf("luxury").forGetter(Purchase::luxury),
            Codec.INT.optionalFieldOf("number", 0).forGetter(Purchase::number),
            Codec.INT.optionalFieldOf("of", 0).forGetter(Purchase::of)
    ).apply(i, Purchase::new));

    /** "No. 3 of 10 on this server", in the reader's language, for one of an edition. */
    public Component numbered() {
        return Component.translatable("emeraldstreet.luxury.numbered", number, of)
                .withStyle(style -> style.withColor(ChatFormatting.GOLD).withItalic(false));
    }

    /** Whether its tooltip says its number itself, as every item of ours does. Anything else is given a line of lore that says it. */
    public static boolean saysItsNumber(ItemStack stack) {
        return stack.getItem() instanceof LuxuryItem || stack.getItem() instanceof LuxuryItem.Placed;
    }

    /** One with no edition. */
    public Purchase(UUID buyer, String name, String luxury) {
        this(buyer, name, luxury, 0, 0);
    }
}
