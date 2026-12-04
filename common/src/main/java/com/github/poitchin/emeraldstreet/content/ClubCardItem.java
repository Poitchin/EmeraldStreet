package com.github.poitchin.emeraldstreet.content;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.function.Consumer;

/**
 * The Emerald Club's gold card. Used, it's held up to look at, turned in the hand and over to its back (client/ClubCardScreen). That is
 * all it does: the server is never asked, and the card is no key to anything.
 */
public class ClubCardItem extends LuxuryItem {
    /** Holds the card up to look at. Set by the client, so that this class never names a client class. */
    public static Consumer<ItemStack> viewer = stack -> {
    };

    public ClubCardItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide()) {
            viewer.accept(player.getItemInHand(hand).copy());
        }
        return InteractionResult.SUCCESS;
    }
}
