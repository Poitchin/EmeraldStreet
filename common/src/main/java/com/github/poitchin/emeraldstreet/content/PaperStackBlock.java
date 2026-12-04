package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.market.Edition;
import com.github.poitchin.emeraldstreet.server.ExchangeData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

/**
 * A stack of papers that hands today's to a player who isn't carrying it. It's free: a paper is worth nothing and its news is a day old, and a price would
 * have to go through a Banker's trade to stay off the ledger. It reads the exchange and never writes it.
 */
public class PaperStackBlock extends FacingBlock {
    /** The model's shape: a bundle tied with twine and a lower stack of loose papers beside it. */
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.rotateHorizontal(Shapes.or(Block.box(1.0, 0.0, 4.0, 8.0, 6.0, 13.0),
            Block.box(8.0, 0.0, 2.0, 15.0, 3.0, 13.0)));

    public PaperStackBlock(BlockBehaviour.Properties properties) {
        super(properties);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer serverPlayer && level instanceof ServerLevel serverLevel) {
            hand(serverPlayer, serverLevel, pos);
        }
        return InteractionResult.SUCCESS;
    }

    private static void hand(ServerPlayer player, ServerLevel level, BlockPos pos) {
        if (ExchangeData.get(level.getServer()).exchange().market().isEmpty()) {
            player.sendOverlayMessage(Component.translatable("emeraldstreet.paper_stack.empty"));
            return;
        }
        long today = Edition.today(ExchangeData.get(level.getServer()).exchange());
        if (carrying(player, today)) {
            player.sendOverlayMessage(Component.translatable("emeraldstreet.paper_stack.carrying"));
            return;
        }
        ItemStack paper = NewspaperItem.today(level);
        PlayerItems.give(player, paper);
        level.playSound(null, pos, ModSounds.PAPER_TAKEN.event(), SoundSource.BLOCKS, 1.0F, 1.0F);
    }

    /** Whether the player has today's edition anywhere in their inventory. */
    static boolean carrying(Player player, long today) {
        return !PlayerItems.find(player, stack -> {
            Edition edition = stack.is(ModContent.newspaper()) ? NewspaperItem.edition(stack) : null;
            return edition != null && edition.day() == today;
        }).isEmpty();
    }
}
