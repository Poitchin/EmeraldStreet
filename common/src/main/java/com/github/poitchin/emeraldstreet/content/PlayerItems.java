package com.github.poitchin.emeraldstreet.content;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.function.Predicate;

/** Handing items to a player and finding them in a player's inventory. */
public final class PlayerItems {
    private PlayerItems() {
    }

    /** Into the inventory, or at the player's feet if it's full, so that nothing given is lost. */
    public static void give(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack) || !stack.isEmpty()) {
            player.drop(stack, false, Prediction.SERVER_ONLY);
        }
    }

    /** The first stack in the player's inventory, in slot order, that matches; an empty stack if none does. */
    public static ItemStack find(Player player, Predicate<ItemStack> wanted) {
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (wanted.test(stack)) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }
}
