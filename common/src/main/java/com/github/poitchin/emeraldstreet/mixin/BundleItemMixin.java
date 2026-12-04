package com.github.poitchin.emeraldstreet.mixin;

import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.WalletItem;
import net.minecraft.world.item.BundleItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A wallet's picked card, for vanilla's {@code bundle/has_selected_item} and {@code bundle/selected_item} item model parts, which
 * {@code items/wallet.json} uses to show that card in the wallet's icon. Only those read it for anything but a bundle.
 */
@Mixin(BundleItem.class)
abstract class BundleItemMixin {
    @Inject(method = "getSelectedItem", at = @At("HEAD"), cancellable = true)
    private static void emeraldstreet$walletCard(ItemStack stack, CallbackInfoReturnable<ItemStackTemplate> selected) {
        if (stack.is(ModContent.wallet())) {
            ItemStack card = WalletItem.contents(stack).selectedCard();
            selected.setReturnValue(card == null ? null : ItemStackTemplate.fromNonEmptyStack(card));
        }
    }
}
