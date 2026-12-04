package com.github.poitchin.emeraldstreet.mixin;

import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.WalletItem;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The bundle's "select item" packet, sent for a wallet by {@code client/WalletMouseActions}, picks the wallet's card on the server. The
 * slot is checked as vanilla checks it; {@link WalletItem#select} picks none for an index that isn't a card.
 */
@Mixin(AbstractContainerMenu.class)
abstract class AbstractContainerMenuMixin {
    @Inject(method = "setSelectedBundleItemIndex", at = @At("HEAD"), cancellable = true)
    private void emeraldstreet$selectWalletCard(int slotIndex, int selectedItemIndex, CallbackInfo info) {
        AbstractContainerMenu menu = (AbstractContainerMenu) (Object) this;
        if (slotIndex >= 0 && slotIndex < menu.slots.size()) {
            ItemStack stack = menu.slots.get(slotIndex).getItem();
            if (stack.is(ModContent.wallet())) {
                WalletItem.select(stack, selectedItemIndex);
                info.cancel();
            }
        }
    }
}
