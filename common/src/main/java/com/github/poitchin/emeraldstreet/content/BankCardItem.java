package com.github.poitchin.emeraldstreet.content;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import java.util.function.Consumer;

/**
 * The exchange's bank card, issued at the Terminal's Bank for a fee and never crafted. Put where a villager wants emeralds, it pays from
 * its owner's account when the goods are taken, whoever holds it (the {@code mixin/Merchant*} mixins and {@code server/CardPayments}).
 * Used, it's held up to look at and turned over, like the Emerald Club's card (client/BankCardScreen).
 */
public class BankCardItem extends Item {
    /** Holds the card up to look at. Set by the client, so that this class never names a client class. */
    public static Consumer<ItemStack> viewer = stack -> {
    };

    public BankCardItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide()) {
            viewer.accept(player.getItemInHand(hand).copy());
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        BankCard card = stack.get(ModContent.bankCard());
        if (card != null) {
            tooltip.accept(Component.translatable("item.emeraldstreet.bank_card.owner", card.name(), card.lastDigits())
                    .withStyle(ChatFormatting.GRAY));
            tooltip.accept(Component.translatable("item.emeraldstreet.bank_card.hint")
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
