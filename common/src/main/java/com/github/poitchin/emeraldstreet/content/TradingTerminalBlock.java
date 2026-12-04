package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.server.TerminalService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * The Terminal. Its face shows the market at a glance, drawn by the client from its own copy ({@code TerminalFaceRenderer}), so the face
 * changing writes nothing to the world: its block entity saves nothing and its state never changes.
 */
public class TradingTerminalBlock extends FacingBlock implements EntityBlock {
    /** How far from an old Terminal a player is told it has a face now. Anyone further gets it with the chunk. */
    private static final double FACE_TELL_DISTANCE = 128;
    /** The model's shape: the desk, the cabinet with its bezel set back behind the keys, and the tube's housing behind it. */
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.rotateHorizontal(Shapes.or(Block.box(0.0, 0.0, 0.0, 16.0, 4.0, 16.0),
            Block.box(1.0, 4.0, 4.0, 15.0, 16.0, 13.0), Block.box(3.0, 4.0, 13.0, 13.0, 14.0, 16.0)));

    public TradingTerminalBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer serverPlayer && level instanceof ServerLevel serverLevel) {
            giveFace(serverLevel, pos);
            TerminalService.open(serverPlayer, pos);
        }
        return InteractionResult.SUCCESS;
    }

    /**
     * A Terminal placed before it had a face has no block entity in an old world. Using it makes one, which saves nothing but the block's
     * ID, and tells the players nearby, so that their clients make theirs and draw the face.
     */
    private static void giveFace(ServerLevel level, BlockPos pos) {
        if (level.getChunkAt(pos).getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) != null) {
            return;
        }
        BlockEntity face = level.getBlockEntity(pos);
        if (face == null) {
            return;
        }
        for (ServerPlayer nearby : level.players()) {
            if (pos.distToCenterSqr(nearby.position()) <= FACE_TELL_DISTANCE * FACE_TELL_DISTANCE) {
                nearby.connection.send(ClientboundBlockEntityDataPacket.create(face));
            }
        }
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TerminalBlockEntity(pos, state);
    }

    /** Only the client ticks a Terminal, for its start-up and shut-down; the server has nothing to do each tick. */
    @Override
    @SuppressWarnings("unchecked")
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (!level.isClientSide() || type != ModContent.terminalEntity()) {
            return null;
        }
        return (BlockEntityTicker<T>) (BlockEntityTicker<TerminalBlockEntity>) TerminalBlockEntity::clientTick;
    }
}
