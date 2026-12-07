package com.github.poitchin.emeraldstreet.mixin;

import com.github.poitchin.emeraldstreet.market.Achievements;
import com.github.poitchin.emeraldstreet.server.CardPayments;
import com.github.poitchin.emeraldstreet.server.TerminalService;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MerchantResultSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Charges a bank card, gift card or wallet as the goods are taken, and binds the merchant's shop so profession coupons in the second slot
 * discount the price ({@link CardPayments}), both for the check before the take and for the take. If the payment can no longer cover the
 * price, the take fails as a short payment does.
 */
@Mixin(MerchantResultSlot.class)
abstract class MerchantResultSlotMixin {
    @Shadow
    @Final
    private Player player;

    @Shadow
    @Final
    private Merchant merchant;

    /**
     * Every click that takes the goods (a pick-up, a shift-click, a number key, a drop) first asks {@code mayPickup} whether the payment
     * still meets the offer. That check needs the shop bound too, or on the server no profession coupon matches and the take is refused.
     */
    @WrapOperation(method = "mayPickup", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/trading/MerchantOffer;satisfiedBy(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean emeraldstreet$checkAtThisShop(MerchantOffer offer, ItemStack buyA, ItemStack buyB, Operation<Boolean> satisfiedBy) {
        return CardPayments.withShop(CardPayments.shopOf(merchant, player), () -> satisfiedBy.call(offer, buyA, buyB));
    }

    @WrapOperation(method = "onTake", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/trading/MerchantOffer;take(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean emeraldstreet$payByCardOrCoupon(MerchantOffer offer, ItemStack buyA, ItemStack buyB, Operation<Boolean> take) {
        String shop = CardPayments.shopOf(merchant, player);
        return CardPayments.withShop(shop, () -> {
            if (!CardPayments.isCard(buyA) || !CardPayments.paysFor(offer.getItemCostA())) {
                return take.call(offer, buyA, buyB);
            }
            int cost = CardPayments.effectiveCost(offer, buyB, shop);
            if (!offer.satisfiedBy(buyA, buyB) || !CardPayments.pay(player, buyA, cost)) {
                return false;
            }
            return CardPayments.afterPaying(buyA, () -> take.call(offer, buyA, buyB));
        });
    }

    @Inject(method = "onTake", at = @At("RETURN"))
    private void emeraldstreet$clearRedeemedCoupon(Player player, ItemStack stack, CallbackInfo ci) {
        if (CardPayments.justRedeemedCoupon() && player instanceof ServerPlayer serverPlayer) {
            TerminalService.award(serverPlayer, Achievements.CLIPPED);
        }
        CardPayments.clearJustRedeemed();
    }
}
