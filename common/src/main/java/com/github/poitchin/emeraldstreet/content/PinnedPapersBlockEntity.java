package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.ArrayList;
import java.util.List;

/**
 * The papers pinned to one block, kept exactly as they were pinned, so each comes down with its own edition. Papers the block's state
 * counts but this doesn't hold, as a village stall's are, come down blank and print today's edition when next in an inventory.
 */
public class PinnedPapersBlockEntity extends BlockEntity {
    private final List<ItemStack> papers = new ArrayList<>();
    private boolean skipDrops;

    public PinnedPapersBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.pinnedPapersEntity(), pos, state);
    }

    void pin(ItemStack paper) {
        papers.add(paper.copyWithCount(1));
        setChanged();
    }

    void skipDrops() {
        skipDrops = true;
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        ValueOutput.TypedOutputList<ItemStack> list = output.list("papers", ItemStack.CODEC);
        papers.forEach(list::add);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        papers.clear();
        input.listOrEmpty("papers", ItemStack.CODEC).forEach(papers::add);
    }

    /** Taken down: every paper it holds drops as pinned, and any more the state counts drop blank. */
    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!(level instanceof ServerLevel server) || skipDrops || !server.getGameRules().get(GameRules.BLOCK_DROPS)) {
            papers.clear();
            return;
        }
        List<ItemStack> drops = new ArrayList<>(papers);
        int counted = state.hasProperty(PinnedPapersBlock.PAPERS) ? state.getValue(PinnedPapersBlock.PAPERS) : drops.size();
        for (int i = drops.size(); i < counted; i++) {
            drops.add(new ItemStack(ModContent.newspaper()));
        }
        for (ItemStack paper : drops) {
            Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, paper);
        }
        papers.clear();
    }
}
