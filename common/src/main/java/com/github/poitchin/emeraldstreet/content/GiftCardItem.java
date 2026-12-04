package com.github.poitchin.emeraldstreet.content;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

/**
 * A prepaid gift card found in chests or dropped by mobs, never crafted or depositable at a Terminal. Placed in a villager's payment slot
 * (or kept inside a {@link WalletItem}), it pays for emerald trades until its {@link GiftCard} balance reaches zero, when it disappears.
 */
public class GiftCardItem extends Item {
    public GiftCardItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        GiftCard card = stack.get(ModContent.giftCard());
        if (card != null) {
            String key = card.balance() == 1 ? "item.emeraldstreet.gift_card.balance_one" : "item.emeraldstreet.gift_card.balance";
            tooltip.accept(Component.translatable(key, card.balance())
                    .withStyle(ChatFormatting.GREEN));
            tooltip.accept(Component.translatable("item.emeraldstreet.gift_card.hint")
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
