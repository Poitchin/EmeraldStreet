package com.github.poitchin.emeraldstreet.mixin;

import com.github.poitchin.emeraldstreet.content.Coupon;
import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.network.MerchantShop;
import com.github.poitchin.emeraldstreet.server.CardPayments;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * When a matching profession coupon is sitting in either payment slot of a villager's trade screen, shows the coupon-discounted emerald
 * price on every eligible offer in the trade list, reusing vanilla's strikethrough discount rendering ({@code extractAndDecorateCostA}).
 */
@Mixin(MerchantScreen.class)
abstract class MerchantScreenMixin {
    @SuppressWarnings("unchecked")
    @WrapOperation(method = "extractContents", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/trading/MerchantOffer;getCostA()Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack emeraldstreet$previewCouponDiscount(MerchantOffer offer, Operation<ItemStack> getCostA) {
        ItemStack original = getCostA.call(offer);
        MerchantMenu menu = ((AbstractContainerScreen<MerchantMenu>) (Object) this).getMenu();
        Coupon coupon = menu.getSlot(1).getItem().get(ModContent.coupon());
        if (coupon == null) {
            coupon = menu.getSlot(0).getItem().get(ModContent.coupon());
        }
        if (coupon != null && CardPayments.couponApplies(coupon, MerchantShop.clientShop(menu.containerId), offer)) {
            int discounted = coupon.discount(original.getCount());
            if (discounted < original.getCount()) {
                return new ItemStack(Items.EMERALD, discounted);
            }
        }
        return original;
    }
}
