package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * A thin board on a wall that shows the market at a glance. Neighbours on the same wall facing the same way join into one strip, which
 * the client scrolls along its whole length, and a board on its own cycles through the companies. It's the client's drawing alone: the
 * block reads nothing and writes nothing.
 */
public class TickerTapeBlock extends WallHungBlock implements EntityBlock {
    /** The lamp panel, half a block high and two pixels deep, with a rail a pixel proud above and below it, against the wall behind. */
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.rotateHorizontal(Block.boxZ(16.0, 3.0, 13.0, 13.0, 16.0));

    public TickerTapeBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    /** Onto the wall that was clicked, or the nearest wall the player looks at, like a wall sign. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        for (Direction direction : context.getNearestLookingDirections()) {
            if (direction.getAxis().isHorizontal()) {
                BlockState state = defaultBlockState().setValue(FACING, direction.getOpposite());
                if (state.canSurvive(context.getLevel(), context.getClickedPos())) {
                    return state;
                }
            }
        }
        return null;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TickerTapeBlockEntity(pos, state);
    }

    /** Along the wall, to the right of someone reading the board. */
    public static Direction along(Direction facing) {
        return facing.getCounterClockWise();
    }
}
