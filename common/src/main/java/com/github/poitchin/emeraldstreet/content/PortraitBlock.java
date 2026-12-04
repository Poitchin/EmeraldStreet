package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * The portrait of yourself: a gilt frame that hangs on a wall like a painting, of whoever bought it. Used by hand, it says
 * whose it is. {@code client/PortraitRenderer} paints the buyer's own face over the sitter's; one with no buyer keeps the painted
 * sitter. Decoration only.
 */
public class PortraitBlock extends WallHungBlock implements EntityBlock {
    /** One pixel deep, against the wall behind it, by the way it faces. */
    private static final Map<Direction, VoxelShape> SHAPES = Map.of(
            Direction.NORTH, Block.box(0.0, 0.0, 15.0, 16.0, 16.0, 16.0),
            Direction.SOUTH, Block.box(0.0, 0.0, 0.0, 16.0, 16.0, 1.0),
            Direction.EAST, Block.box(0.0, 0.0, 0.0, 1.0, 16.0, 16.0),
            Direction.WEST, Block.box(15.0, 0.0, 0.0, 16.0, 16.0, 16.0));

    public PortraitBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    /** Only on the side of a wall that can hold it, facing away from it. */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction face = context.getClickedFace();
        if (!face.getAxis().isHorizontal()) {
            return null;
        }
        BlockState state = defaultBlockState().setValue(FACING, face);
        return state.canSurvive(context.getLevel(), context.getClickedPos()) ? state : null;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return LuxuryBlockEntity.tellWhose(level, pos, player, "portrait");
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new LuxuryBlockEntity(ModContent.portraitEntity(), pos, state);
    }
}
