package com.github.poitchin.emeraldstreet.content;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.block.Block;

import java.util.function.Consumer;

/** The Trader of the Week's trophy as an item: its engraving in the tooltip, kept by the block while it stands. */
public class TrophyItem extends BlockItem {
    public TrophyItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        CertificateItem.lines(CertificateItem.keepsake(stack), true).forEach(line -> tooltip.accept(line.copy().withStyle(ChatFormatting.GRAY)));
        if (CertificateItem.keepsake(stack) != null) {
            tooltip.accept(Component.translatable("emeraldstreet.trophy.prize").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        }
    }
}
