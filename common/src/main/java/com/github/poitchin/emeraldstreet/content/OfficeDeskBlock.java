package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * A piece of the corner office's executive desk. Pieces side by side join into one desk, like fences, by which way each faces. A
 * piece faces the player who placed it, which is the owner's side, with the drawers; the others are the visitors' panel. Beside a
 * piece facing the same way, the side is joined: the model leaves out the edge, legs and panel there, so a row of pieces is one desk
 * with one long drawer and kneehole. Beside a piece turned a quarter from this one, only the top joins: the model leaves out the top's
 * edge on that side, so the two tops are one desktop round the corner of an L or a U, and under it each piece keeps its legs, panel and
 * drawers, the two standing back to back. Beside one facing the opposite way, or anything else, the side is free, finished as if
 * nothing stood there.
 */
public class OfficeDeskBlock extends FacingBlock {
    public static final EnumProperty<Join> NORTH = EnumProperty.create("north", Join.class);
    public static final EnumProperty<Join> EAST = EnumProperty.create("east", Join.class);
    public static final EnumProperty<Join> SOUTH = EnumProperty.create("south", Join.class);
    public static final EnumProperty<Join> WEST = EnumProperty.create("west", Join.class);
    private static final Map<Direction, EnumProperty<Join>> SIDES = Map.of(Direction.NORTH, NORTH, Direction.EAST, EAST,
            Direction.SOUTH, SOUTH, Direction.WEST, WEST);

    /** A piece starts free all round. One saved when its sides were only joined or not loads free all round, as a lone piece, until a
     * neighbour changes. */
    public OfficeDeskBlock(BlockBehaviour.Properties properties) {
        super(properties);
        BlockState state = defaultBlockState();
        for (EnumProperty<Join> side : SIDES.values()) {
            state = state.setValue(side, Join.NONE);
        }
        registerDefaultState(state);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(NORTH, EAST, SOUTH, WEST);
    }

    private BlockState joined(BlockState state, BlockGetter level, BlockPos pos) {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            state = beside(state, side, level.getBlockState(pos.relative(side)));
        }
        return state;
    }

    /** This piece's side toward `side` with `neighbour` there: joined to a piece facing the same way, joined by the top alone to one
     * turned a quarter from it, and free beside anything else. */
    private BlockState beside(BlockState state, Direction side, BlockState neighbour) {
        Join join = Join.NONE;
        if (neighbour.is(this)) {
            Direction facing = state.getValue(FACING);
            Direction other = neighbour.getValue(FACING);
            join = other == facing ? Join.JOINED : other.getAxis() != facing.getAxis() ? Join.TOP : Join.NONE;
        }
        return state.setValue(SIDES.get(side), join);
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        return state == null ? null : joined(state, context.getLevel(), context.getClickedPos());
    }

    /** A neighbour placed, broken or turned to face another way joins, unjoins or changes the side toward it. */
    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos, Direction direction,
                                     BlockPos neighbourPos, BlockState neighbour, RandomSource random) {
        return SIDES.containsKey(direction) ? beside(state, direction, neighbour) : state;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return rotateSides(super.rotate(state, rotation), rotation);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return mirrorSides(super.mirror(state, mirror), mirror);
    }

    /** The sides moved round with the piece. How a side joins depends only on how the two pieces face each other, and they turn and
     * mirror together, so each side keeps its join. */
    static BlockState rotateSides(BlockState state, Rotation rotation) {
        return moveSides(state, rotation::rotate);
    }

    static BlockState mirrorSides(BlockState state, Mirror mirror) {
        return moveSides(state, mirror::mirror);
    }

    private static BlockState moveSides(BlockState state, UnaryOperator<Direction> move) {
        BlockState moved = state;
        for (Map.Entry<Direction, EnumProperty<Join>> side : SIDES.entrySet()) {
            moved = moved.setValue(SIDES.get(move.apply(side.getKey())), state.getValue(side.getValue()));
        }
        return moved;
    }

    /** How a side meets what is beside it: not at all, as one desk with a piece facing the same way, or by the top alone with a
     * piece turned a quarter from it. */
    public enum Join implements StringRepresentable {
        NONE("none"), JOINED("joined"), TOP("top");

        private final String name;

        Join(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }
}
