package com.github.poitchin.emeraldstreet.mixin;

import com.github.poitchin.emeraldstreet.content.Coupon;
import com.github.poitchin.emeraldstreet.server.CardPayments;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * Bank cards, gift cards, wallets and profession coupons at a villager's ({@link CardPayments}).
 *
 * <p>A card or wallet satisfies an emerald trade while it can cover the (possibly coupon-discounted) price; taking never consumes a bank
 * card or wallet, consumes a bare gift card only once its balance reaches zero, and is refused unless {@link MerchantResultSlotMixin}
 * paid first. A matching profession coupon in {@code buyB} discounts single-cost emerald trades (whether paid with emeralds or a card)
 * and is consumed on take.
 */
@Mixin(MerchantOffer.class)
abstract class MerchantOfferMixin {
    @Shadow
    @Final
    private ItemCost baseCostA;

    @Shadow
    @Final
    private Optional<ItemCost> costB;

    @Inject(method = "satisfiedBy", at = @At("HEAD"), cancellable = true)
    private void emeraldstreet$cardOrCouponSatisfies(ItemStack buyA, ItemStack buyB, CallbackInfoReturnable<Boolean> satisfied) {
        MerchantOffer offer = (MerchantOffer) (Object) this;
        Coupon coupon = CardPayments.couponFor(buyB, offer, CardPayments.activeShop());
        if (CardPayments.isCard(buyA) && CardPayments.paysFor(baseCostA)) {
            if (coupon != null) {
                satisfied.setReturnValue(CardPayments.covers(buyA, coupon.discount(offer.getCostA().getCount())));
            } else if (CardPayments.isCoupon(buyB)) {
                satisfied.setReturnValue(false);
            } else {
                satisfied.setReturnValue(emeraldstreet$secondCostMet(buyB) && CardPayments.covers(buyA, offer.getCostA().getCount()));
            }
            return;
        }
        if (coupon != null) {
            int discounted = coupon.discount(offer.getCostA().getCount());
            satisfied.setReturnValue(baseCostA.test(buyA) && buyA.getCount() >= discounted);
        } else if (CardPayments.isCoupon(buyB) && costB.isEmpty()) {
            satisfied.setReturnValue(false);
        }
    }

    @Inject(method = "take", at = @At("HEAD"), cancellable = true)
    private void emeraldstreet$cardOrCouponTakes(ItemStack buyA, ItemStack buyB, CallbackInfoReturnable<Boolean> taken) {
        MerchantOffer offer = (MerchantOffer) (Object) this;
        Coupon coupon = CardPayments.couponFor(buyB, offer, CardPayments.activeShop());
        if (CardPayments.paidFor(buyA)) {
            if (coupon != null) {
                CardPayments.redeemCoupon(buyB);
                CardPayments.consumeIfDepleted(buyA);
                taken.setReturnValue(true);
                return;
            }
            if (!emeraldstreet$secondCostMet(buyB)) {
                taken.setReturnValue(false);
                return;
            }
            costB.ifPresent(cost -> buyB.shrink(cost.count()));
            CardPayments.consumeIfDepleted(buyA);
            taken.setReturnValue(true);
            return;
        }
        if (CardPayments.isCard(buyA) && CardPayments.paysFor(baseCostA)) {
            taken.setReturnValue(false);
            return;
        }
        if (coupon != null) {
            int discounted = coupon.discount(offer.getCostA().getCount());
            if (!baseCostA.test(buyA) || buyA.getCount() < discounted) {
                taken.setReturnValue(false);
                return;
            }
            buyA.shrink(discounted);
            CardPayments.redeemCoupon(buyB);
            taken.setReturnValue(true);
        }
    }

    /** The second cost, as vanilla checks it: met by what's beside the payment, or nothing there if there's none. */
    private boolean emeraldstreet$secondCostMet(ItemStack buyB) {
        return costB.map(cost -> cost.test(buyB) && buyB.getCount() >= cost.count()).orElse(buyB.isEmpty());
    }
}
