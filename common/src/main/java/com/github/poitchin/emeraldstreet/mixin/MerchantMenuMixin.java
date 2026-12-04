package com.github.poitchin.emeraldstreet.mixin;

import com.github.poitchin.emeraldstreet.network.MerchantShop;
import com.github.poitchin.emeraldstreet.server.CardPayments;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MerchantContainer;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Syncs the merchant's shop ID to the client when the menu opens (for live coupon previews in {@code MerchantScreen}), preserves a
 * matching coupon already sitting in the payment slots when clicking a trade in the list (even with the inventory full), auto-fills a card or wallet when no emeralds are
 * carried, and leaves up to two inventory slots free on shift-click so a card, wallet, or coupon isn't dropped when closing the window.
 */
@Mixin(MerchantMenu.class)
abstract class MerchantMenuMixin {
    /** The player's inventory in the menu's slots: after the two payment slots and the result. */
    private static final int FIRST_INVENTORY_SLOT = 3;
    private static final int END_OF_INVENTORY = 39;
    private static final int RESULT_SLOT = 2;

    @Shadow
    @Final
    private Merchant trader;

    @Shadow
    @Final
    private MerchantContainer tradeContainer;

    @Shadow
    public abstract MerchantOffers getOffers();

    @Unique
    private ItemStack emeraldstreet$keptCoupon = ItemStack.EMPTY;

    /** The payment slot the kept coupon came out of. */
    @Unique
    private int emeraldstreet$keptFrom = -1;

    @Inject(method = "<init>(ILnet/minecraft/world/entity/player/Inventory;Lnet/minecraft/world/item/trading/Merchant;)V", at = @At("TAIL"))
    private void emeraldstreet$syncShop(int containerId, Inventory inventory, Merchant merchant, CallbackInfo ci) {
        if (inventory.player instanceof ServerPlayer player) {
            // Sent for every merchant, a shop or none, before the window opens: what the client knew from the last one, perhaps on
            // another server, never stands in for this one's.
            player.connection.send(new ClientboundCustomPayloadPacket(new MerchantShop(containerId, CardPayments.shopOf(merchant))));
        }
    }

    @Inject(method = "tryMoveItems", at = @At("HEAD"))
    private void emeraldstreet$keepCoupon(int newTradeIndex, CallbackInfo ci) {
        emeraldstreet$keptCoupon = ItemStack.EMPTY;
        MerchantOffers offers = getOffers();
        if (newTradeIndex < 0 || newTradeIndex >= offers.size()) {
            return;
        }
        MerchantOffer offer = offers.get(newTradeIndex);
        AbstractContainerMenu menu = (AbstractContainerMenu) (Object) this;
        String shop = trader.isClientSide() ? MerchantShop.clientShop(menu.containerId) : CardPayments.shopOf(trader);
        for (int slot = 1; slot >= 0; slot--) {
            ItemStack stack = tradeContainer.getItem(slot);
            if (CardPayments.couponFor(stack, offer, shop) != null) {
                emeraldstreet$keptCoupon = stack.copy();
                emeraldstreet$keptFrom = slot;
                tradeContainer.setItem(slot, ItemStack.EMPTY);
                return;
            }
        }
    }

    /**
     * At every return, not only the last: vanilla returns early when the inventory is too full to take back what's in the payment slots,
     * and a coupon kept out of them then must still go back.
     */
    @Inject(method = "tryMoveItems", at = @At("RETURN"))
    private void emeraldstreet$restoreCoupon(int newTradeIndex, CallbackInfo ci) {
        if (!emeraldstreet$keptCoupon.isEmpty()) {
            emeraldstreet$putBack((AbstractContainerMenu) (Object) this, emeraldstreet$keptCoupon, emeraldstreet$keptFrom);
            emeraldstreet$keptCoupon = ItemStack.EMPTY;
            emeraldstreet$keptFrom = -1;
        }
    }

    /** Once the payment slots were emptied and refilled for the trade, a card or wallet stands in for emeralds the player doesn't carry. */
    @Inject(method = "tryMoveItems", at = @At("TAIL"))
    private void emeraldstreet$fillCard(int newTradeIndex, CallbackInfo ci) {
        AbstractContainerMenu menu = (AbstractContainerMenu) (Object) this;
        MerchantOffers offers = getOffers();
        if (newTradeIndex < 0 || newTradeIndex >= offers.size() || !tradeContainer.getItem(0).isEmpty()
                || !CardPayments.paysFor(offers.get(newTradeIndex).getItemCostA())) {
            return;
        }
        for (int i = FIRST_INVENTORY_SLOT; i < END_OF_INVENTORY; i++) {
            ItemStack stack = menu.slots.get(i).getItem();
            if (CardPayments.isCard(stack)) {
                tradeContainer.setItem(0, stack.split(1));
                return;
            }
        }
    }

    /**
     * Puts the kept coupon back beside the payment, else where it was, else in the inventory. When vanilla gave up on the move, the
     * coupon's own slot is still empty; if somehow none of those is, it goes to the player as anything handed back does, dropped at their
     * feet if it must be, never lost.
     */
    @Unique
    private void emeraldstreet$putBack(AbstractContainerMenu menu, ItemStack coupon, int from) {
        if (tradeContainer.getItem(1).isEmpty()) {
            tradeContainer.setItem(1, coupon);
            return;
        }
        if (from >= 0 && tradeContainer.getItem(from).isEmpty()) {
            tradeContainer.setItem(from, coupon);
            return;
        }
        for (int i = FIRST_INVENTORY_SLOT; i < END_OF_INVENTORY; i++) {
            if (menu.slots.get(i).getItem().isEmpty()) {
                menu.slots.get(i).set(coupon);
                return;
            }
        }
        // Only the server's answer counts: the client's copy of the coupon is replaced when the server syncs the slots.
        if (trader.getTradingPlayer() instanceof ServerPlayer player) {
            player.getInventory().placeItemBackInInventory(coupon, Prediction.SERVER_ONLY);
        }
    }

    @Inject(method = "quickMoveStack", at = @At("HEAD"), cancellable = true)
    private void emeraldstreet$leaveRoomForCard(Player player, int index, CallbackInfoReturnable<ItemStack> cir) {
        int keep = CardPayments.paymentItemsToKeep(tradeContainer.getItem(0), tradeContainer.getItem(1));
        if (index != RESULT_SLOT || keep == 0) {
            return;
        }
        AbstractContainerMenu menu = (AbstractContainerMenu) (Object) this;
        ItemStack result = menu.slots.get(RESULT_SLOT).getItem();
        if (result.isEmpty()) {
            return;
        }
        int fitsInPartials = 0;
        int empty = 0;
        for (int i = FIRST_INVENTORY_SLOT; i < END_OF_INVENTORY; i++) {
            ItemStack stack = menu.slots.get(i).getItem();
            if (stack.isEmpty()) {
                empty++;
            } else if (ItemStack.isSameItemSameComponents(stack, result)) {
                fitsInPartials += Math.max(0, stack.getMaxStackSize() - stack.getCount());
            }
        }
        int leftOver = Math.max(0, result.getCount() - fitsInPartials);
        int max = Math.max(1, result.getMaxStackSize());
        int emptyNeeded = (leftOver + max - 1) / max;
        if (empty - emptyNeeded < keep) {
            cir.setReturnValue(ItemStack.EMPTY);
        }
    }
}
