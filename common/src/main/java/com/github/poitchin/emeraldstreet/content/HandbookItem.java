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
 * The Trader's Handbook: the Terminal's words explained at length, in a book a player can carry. It holds no text and saves nothing.
 * Its pages are the reader's own lang lines, read each time it opens, so every copy says what the game says now, in the reader's
 * language, and the server never knows what's in it.
 */
public class HandbookItem extends Item {
    /** Opens the book. Set by the client, so that this class never names a client class. */
    public static Runnable reader = () -> {
    };

    public HandbookItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide()) {
            reader.run();
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        tooltip.accept(Component.translatable("item.emeraldstreet.traders_handbook.tooltip").withStyle(ChatFormatting.GRAY));
    }
}
