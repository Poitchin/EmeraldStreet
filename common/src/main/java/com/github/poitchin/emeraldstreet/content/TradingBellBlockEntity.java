package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Listens for the market's open and close on the server. Each tick it compares one number with {@link MarketBell}'s, so a loaded bell
 * costs next to nothing, and nothing scans the world. It saves nothing: a bell loaded after a ring only starts listening, so a chunk
 * coming back, or one that wasn't ticking, never rings an old bell.
 */
public class TradingBellBlockEntity extends BlockEntity {
    private long heard = -1;

    public TradingBellBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.bellEntity(), pos, state);
    }

    static void serverTick(Level level, BlockPos pos, BlockState state, TradingBellBlockEntity bell) {
        long rings = MarketBell.rings();
        if (bell.heard == rings) {
            return;
        }
        boolean first = bell.heard < 0;
        bell.heard = rings;
        if (!first && level.getServer() != null && MarketBell.fresh(level.getServer()) && state.getBlock() instanceof TradingBellBlock block) {
            block.ring(state, level, pos, MarketBell.open());
        }
    }
}
