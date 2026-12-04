package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.WalletContents;
import com.github.poitchin.emeraldstreet.content.WalletItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ScrollWheelHandler;
import net.minecraft.client.gui.ItemSlotMouseAction;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ServerboundSelectBundleItemPacket;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector2i;

/**
 * Scrolling over a wallet in an inventory picks a card, as scrolling over a bundle picks an item, and the same packet tells the server
 * ({@code mixin/AbstractContainerMenuMixin} hands it to the wallet). Added to every container screen by {@code mixin/AbstractContainerScreenMixin}.
 * Moving off the wallet, shift-clicking it or swapping it away picks none again, as with a bundle.
 */
public class WalletMouseActions implements ItemSlotMouseAction {
    private final Minecraft minecraft;
    private final ScrollWheelHandler wheel = new ScrollWheelHandler();

    public WalletMouseActions(Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    @Override
    public boolean matches(Slot slot) {
        return slot.getItem().is(ModContent.wallet());
    }

    @Override
    public boolean onMouseScrolled(double scrollX, double scrollY, int slotIndex, ItemStack wallet) {
        WalletContents contents = WalletItem.contents(wallet);
        if (contents.isEmpty()) {
            return false;
        }
        Vector2i turned = wheel.onMouseScroll(scrollX, scrollY);
        int by = turned.y == 0 ? -turned.x : turned.y;
        if (by != 0) {
            int picked = ScrollWheelHandler.getNextScrollWheelSelection(by, contents.selected(), contents.size());
            if (picked != contents.selected()) {
                select(wallet, slotIndex, picked);
            }
        }
        return true;
    }

    @Override
    public void onStopHovering(Slot slot) {
        select(slot.getItem(), slot.index, WalletContents.NONE);
    }

    @Override
    public void onSlotClicked(Slot slot, ContainerInput input) {
        if (input == ContainerInput.QUICK_MOVE || input == ContainerInput.SWAP) {
            select(slot.getItem(), slot.index, WalletContents.NONE);
        }
    }

    private void select(ItemStack wallet, int slotIndex, int fromNewest) {
        ClientPacketListener connection = minecraft.getConnection();
        if (connection != null && fromNewest < WalletItem.contents(wallet).size()) {
            WalletItem.select(wallet, fromNewest);
            connection.send(new ServerboundSelectBundleItemPacket(slotIndex, fromNewest));
        }
    }
}
