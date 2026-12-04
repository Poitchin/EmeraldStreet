package com.github.poitchin.emeraldstreet.content;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.function.Consumer;

/**
 * A one-use profession discount coupon found in chests or dropped by zombies/zombie villagers. Stored in a {@link WalletItem} and placed
 * in a villager's second payment slot to discount a single-item emerald trade; once redeemed it turns into an expired coupon.
 */
public class CouponItem extends Item {
    public CouponItem(Properties properties) {
        super(properties);
    }

    @Override
    public Component getName(ItemStack stack) {
        Coupon coupon = stack.get(ModContent.coupon());
        if (coupon != null && coupon.expired()) {
            return Component.translatable("item.emeraldstreet.coupon.expired_name");
        }
        return super.getName(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        Coupon coupon = stack.get(ModContent.coupon());
        if (coupon != null) {
            Component offer = coupon.isAny()
                    ? Component.translatable("item.emeraldstreet.coupon.offer_any", coupon.percent())
                    : Component.translatable("item.emeraldstreet.coupon.offer", coupon.percent(), coupon.shopName());
            if (coupon.expired()) {
                tooltip.accept(offer.copy().withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.STRIKETHROUGH));
                tooltip.accept(Component.translatable("item.emeraldstreet.coupon.expired_hint")
                        .withStyle(ChatFormatting.RED));
            } else {
                tooltip.accept(offer.copy().withStyle(ChatFormatting.GOLD));
                tooltip.accept(Component.translatable("item.emeraldstreet.coupon.hint")
                        .withStyle(ChatFormatting.GRAY));
            }
        }
    }
}
