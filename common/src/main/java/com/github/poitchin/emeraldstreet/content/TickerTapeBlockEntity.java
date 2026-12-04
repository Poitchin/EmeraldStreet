package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Only there so that the client can draw the tape. It saves nothing: what it shows is the client's copy of the market at a glance. */
public class TickerTapeBlockEntity extends BlockEntity {
    public TickerTapeBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.tapeEntity(), pos, state);
    }
}
