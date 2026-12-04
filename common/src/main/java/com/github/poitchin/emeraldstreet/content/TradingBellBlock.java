package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Rings for the players nearby when the market opens and closes, and gives a redstone pulse at that moment, so a builder can light a
 * floor or open the doors. The server decides the moment ({@link MarketBell}); the bell only reads it.
 */
public class TradingBellBlock extends Block implements EntityBlock {
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    /** A wooden button's pulse and a half: long enough for a lamp or a door, short enough to read as a ring. */
    public static final int PULSE_TICKS = 30;
    /** The model's shape: the plinth, the dome over its stud, and the plunger's knob. */
    private static final VoxelShape SHAPE = Shapes.or(Block.box(2.0, 0.0, 2.0, 14.0, 4.0, 14.0), Block.box(3.0, 4.0, 3.0, 13.0, 11.0, 13.0),
            Block.box(6.0, 11.0, 6.0, 10.0, 14.0, 10.0));

    public TradingBellBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(POWERED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(POWERED);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    /** Rings the open or the close, and powers the redstone around it for a moment. */
    void ring(BlockState state, Level level, BlockPos pos, boolean open) {
        level.playSound(null, pos, (open ? ModSounds.MARKET_OPENS : ModSounds.MARKET_CLOSES).event(), SoundSource.BLOCKS, 2.0F, 1.0F);
        level.setBlockAndUpdate(pos, state.setValue(POWERED, true));
        level.gameEvent(null, GameEvent.BLOCK_ACTIVATE, pos);
        level.scheduleTick(pos, this, PULSE_TICKS);
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (state.getValue(POWERED)) {
            level.setBlockAndUpdate(pos, state.setValue(POWERED, false));
            level.gameEvent(null, GameEvent.BLOCK_DEACTIVATE, pos);
        }
    }

    @Override
    protected boolean isSignalSource(BlockState state) {
        return true;
    }

    @Override
    protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        return state.getValue(POWERED) ? 15 : 0;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TradingBellBlockEntity(pos, state);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide() || type != ModContent.bellEntity()) {
            return null;
        }
        return (BlockEntityTicker<T>) (BlockEntityTicker<TradingBellBlockEntity>) TradingBellBlockEntity::serverTick;
    }
}
