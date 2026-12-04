package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

/**
 * Papers tacked to a wall, one to three to a block: decoration, made by using a paper on a wall while sneaking ({@link #pin}). It has
 * no item of its own and reads nothing. Its block entity keeps the papers as pinned and drops them when it's taken down, each with its
 * own edition, so it has no loot of its own.
 */
public class PinnedPapersBlock extends WallHungBlock implements EntityBlock {
    public static final IntegerProperty PAPERS = IntegerProperty.create("papers", 1, 3);
    public static final int MAX_PAPERS = 3;
    /** The pages hang in the back two pixels of the block, against the wall; FACING is the way they face, away from it. */
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.rotateHorizontal(Block.box(0.0, 3.0, 14.75, 16.0, 14.0, 16.0));

    public PinnedPapersBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(PAPERS, 1));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(PAPERS);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PinnedPapersBlockEntity(pos, state);
    }

    @Override
    protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
        return new ItemStack(ModContent.newspaper());
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide() && player.preventsBlockDrops() && level.getBlockEntity(pos) instanceof PinnedPapersBlockEntity papers) {
            papers.skipDrops();
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    /**
     * Pins a paper where a sneaking player used one: onto pinned papers that have room, or onto the face of a wall it was used on.
     * Returns whether it did, and changes the world only on the server, where the block entity keeps a copy of the paper.
     */
    static boolean pin(Level level, Player player, BlockPos clicked, Direction face, ItemStack paper) {
        BlockState there = level.getBlockState(clicked);
        BlockPos pos = clicked;
        BlockState pinned;
        if (there.is(ModContent.pinnedPapers())) {
            if (there.getValue(PAPERS) >= MAX_PAPERS) {
                return false;
            }
            pinned = there.setValue(PAPERS, there.getValue(PAPERS) + 1);
        } else {
            if (!face.getAxis().isHorizontal()) {
                return false;
            }
            pos = clicked.relative(face);
            pinned = ModContent.pinnedPapers().defaultBlockState().setValue(FACING, face);
            if (!level.getBlockState(pos).canBeReplaced() || !pinned.canSurvive(level, pos)) {
                return false;
            }
        }
        if (!player.mayUseItemAt(pos, face, paper) || !level.mayInteract(player, pos)) {
            return false;
        }
        if (!level.isClientSide()) {
            level.setBlock(pos, pinned, Block.UPDATE_ALL);
            if (level.getBlockEntity(pos) instanceof PinnedPapersBlockEntity papers) {
                papers.pin(paper);
            }
            level.playSound(null, pos, SoundEvents.BOOK_PAGE_TURN, SoundSource.BLOCKS, 1.0F, 1.0F);
        }
        return true;
    }
}
