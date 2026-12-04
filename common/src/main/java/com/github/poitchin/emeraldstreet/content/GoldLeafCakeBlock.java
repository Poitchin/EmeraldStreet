package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The gold-leaf cake: a cake, which feeds exactly like one and says "artisanal" with every slice. A candle can't go on it,
 * since vanilla's candle cakes are plain cakes and would quietly drop the gold.
 */
public class GoldLeafCakeBlock extends CakeBlock {
    public GoldLeafCakeBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
                                          BlockHitResult hit) {
        return InteractionResult.TRY_WITH_EMPTY_HAND;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        InteractionResult result = super.useWithoutItem(state, level, pos, player, hit);
        if (player instanceof ServerPlayer serverPlayer && level.getBlockState(pos) != state) {
            serverPlayer.sendOverlayMessage(Component.translatable("emeraldstreet.gold_leaf_cake.slice"));
        }
        return result;
    }
}
