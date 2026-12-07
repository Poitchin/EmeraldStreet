package com.github.poitchin.emeraldstreet.mixin;

import com.github.poitchin.emeraldstreet.market.Achievements;
import com.github.poitchin.emeraldstreet.server.CardPayments;
import com.github.poitchin.emeraldstreet.server.TerminalService;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MerchantContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Binds the merchant's shop while matching offers (so profession coupons apply only to the right merchant), and when a card, gift card or
 * coupon in the payment slots leaves the trade empty, tells the player why over the hotbar in the world's voice.
 */
@Mixin(MerchantContainer.class)
abstract class MerchantContainerMixin {
    @Shadow
    @Final
    private Merchant merchant;

    @Shadow
    private int selectionHint;

    @WrapOperation(method = "updateSellItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/trading/MerchantOffers;getRecipeFor(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;I)Lnet/minecraft/world/item/trading/MerchantOffer;"))
    private MerchantOffer emeraldstreet$bindShop(MerchantOffers offers, ItemStack buyA, ItemStack buyB, int hint,
                                                 Operation<MerchantOffer> original) {
        return CardPayments.withShop(CardPayments.shopOf(merchant, merchant.getTradingPlayer()), () -> original.call(offers, buyA, buyB, hint));
    }

    @Inject(method = "updateSellItem", at = @At("TAIL"))
    private void emeraldstreet$sayWhyNot(CallbackInfo ci) {
        MerchantContainer container = (MerchantContainer) (Object) this;
        if (!container.getItem(2).isEmpty() || CardPayments.justRedeemedCoupon()
                || !(merchant.getTradingPlayer() instanceof ServerPlayer player)) {
            return;
        }
        MerchantOffers offers = merchant.getOffers();
        if (selectionHint < 0 || selectionHint >= offers.size()) {
            return;
        }
        MerchantOffer offer = offers.get(selectionHint);
        if (offer.isOutOfStock()) {
            return;
        }
        ItemStack first = container.getItem(0);
        ItemStack second = container.getItem(1);
        String shop = CardPayments.shopOf(merchant);
        ItemStack coupon = CardPayments.isCoupon(second) ? second : CardPayments.isCoupon(first) ? first : ItemStack.EMPTY;
        if (!coupon.isEmpty()) {
            ItemStack payment = coupon == first ? second : first;
            MerchantOffer explained = offer;
            // If the player dropped emeralds or a card beside the coupon before clicking a trade, explain against an emerald trade
            // rather than the default slot-0 sell-for-emeralds trade.
            if (!payment.isEmpty() && (payment.is(Items.EMERALD) || CardPayments.isCard(payment))
                    && !CardPayments.paysFor(explained.getItemCostA())) {
                explained = emeraldstreet$emeraldOffer(offers, explained);
            }
            Component whyCoupon = CardPayments.couponRefusal(coupon, explained, shop, !payment.isEmpty());
            if (whyCoupon != null) {
                player.sendOverlayMessage(whyCoupon);
                return;
            }
        }
        ItemStack card = CardPayments.isCard(first) ? first : CardPayments.isCard(second) ? second : ItemStack.EMPTY;
        if (CardPayments.isCard(card) && CardPayments.paysFor(offer.getItemCostA())) {
            ItemStack other = card == first ? second : first;
            int cost = CardPayments.effectiveCost(offer, other, shop);
            Component why = CardPayments.refusal(card, cost);
            if (why != null) {
                player.sendOverlayMessage(why);
                if (CardPayments.hasBankCard(card)) {
                    TerminalService.award(player, Achievements.DECLINED);
                }
            }
        }
    }

    private static MerchantOffer emeraldstreet$emeraldOffer(MerchantOffers offers, MerchantOffer fallback) {
        MerchantOffer twoItem = null;
        for (MerchantOffer candidate : offers) {
            if (candidate.isOutOfStock() || !CardPayments.paysFor(candidate.getItemCostA())) {
                continue;
            }
            if (candidate.getItemCostB().isEmpty()) {
                return candidate;
            }
            if (twoItem == null) {
                twoItem = candidate;
            }
        }
        return twoItem != null ? twoItem : fallback;
    }
}
