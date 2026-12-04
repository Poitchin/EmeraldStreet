package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The Trader of the Week's trophy: a small brass cup on a dark oak plinth, engraved with the winner's name and the week, which the
 * client draws on the plinth's front. It's decoration: the week's only prize is still being told so, and nothing reads the trophy back.
 * Used by hand, it reads its engraving out.
 */
public class TrophyBlock extends FacingBlock implements EntityBlock {
    /** The plinth and the cup on it, the same from every side. */
    private static final VoxelShape SHAPE = Shapes.or(Block.box(3.0, 0.0, 3.0, 13.0, 4.0, 13.0), Block.box(5.0, 4.0, 5.0, 11.0, 12.0, 11.0));

    public TrophyBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof TrophyBlockEntity trophy) {
            java.util.List<Component> lines = CertificateItem.lines(trophy.engraving(), true);
            serverPlayer.sendOverlayMessage(lines.size() == 1 ? lines.getFirst()
                    : Component.translatable("emeraldstreet.trophy.reads", lines.get(0), lines.get(1)));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TrophyBlockEntity(pos, state);
    }
}
