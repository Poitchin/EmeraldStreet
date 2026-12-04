package com.github.poitchin.emeraldstreet.content;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.block.Block;

import java.util.function.Consumer;

/**
 * One of the Shop's luxuries: an item nobody needs, no better than its vanilla twin. Its tooltip names the buyer and
 * says, in small print, exactly what it does, so that it mocks rather than cheats.
 */
public class LuxuryItem extends Item {
    public LuxuryItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        lines(stack, tooltip);
    }

    /**
     * Its number if it's one of an edition, who bought it, if the Shop sold it, then the small print. Placed luxuries with a block
     * entity (portrait, name plaque and gilded Terminal) keep and give back the purchase, so the buyer and number survive being placed
     * and broken.
     */
    static void lines(ItemStack stack, Consumer<Component> tooltip) {
        Purchase purchase = stack.get(ModContent.purchase());
        if (purchase != null && purchase.number() > 0) {
            tooltip.accept(purchase.numbered());
        }
        if (purchase != null) {
            tooltip.accept(Component.translatable("emeraldstreet.luxury.bought_by", purchase.name()).withStyle(ChatFormatting.GRAY));
        }
        tooltip.accept(Component.translatable(stack.getItem().getDescriptionId() + ".small_print")
                .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
    }

    /**
     * A luxury that's a block, such as the portrait, the name plaque, the gilded Terminal or office furniture. Blocks with a block
     * entity (portrait, name plaque and gilded Terminal) keep the purchase while they stand; plain furniture blocks do not.
     */
    public static class Placed extends BlockItem {
        public Placed(Block block, Properties properties) {
            super(block, properties);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
            lines(stack, tooltip);
        }
    }
}
