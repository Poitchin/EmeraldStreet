package com.github.poitchin.emeraldstreet.content;

import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

/**
 * Makes one of the market stalls in vanilla's {@code plains_meeting_point_2} the news stall: a paper stack
 * on its counter between the torches, papers pinned to the counter's front, and its awning lime and white. {@link VillageExchange} gives
 * the meeting point this processor as the server starts, so nothing of vanilla's is replaced on disk.
 *
 * <p>The positions are the template's own, so the stall turns with the piece. The stall chosen is the one nearest the bell, whose counter
 * runs along x at z 13. It checks the counter and its torches are where vanilla put them, and adds nothing if a data pack changed the
 * piece. The counter's top is air, which a legacy piece never places, so the new blocks are added after the rest of the piece is
 * processed, and the processor reads the whole piece each time, since a village is placed a chunk at a time and the counter may lie in
 * another chunk than the spot above it.
 */
public final class NewsStallProcessor implements StructureProcessor {
    public static final NewsStallProcessor INSTANCE = new NewsStallProcessor();
    public static final MapCodec<NewsStallProcessor> CODEC = MapCodec.unit(INSTANCE);

    /** The counter's two middle planks and its torches, as vanilla's file has them. */
    private static final Map<BlockPos, Block> EXPECTED = Map.of(
            new BlockPos(1, 1, 13), Blocks.OAK_PLANKS, new BlockPos(2, 1, 13), Blocks.OAK_PLANKS,
            new BlockPos(0, 2, 13), Blocks.TORCH, new BlockPos(3, 2, 13), Blocks.TORCH);
    /** The stack, on the counter between the torches, facing the bell's side of the stall. */
    private static final BlockPos STACK = new BlockPos(1, 2, 13);
    /** Pinned papers on the counter's front, below the stack, and how many on each. */
    private static final Map<BlockPos, Integer> PINNED = Map.of(new BlockPos(1, 1, 12), 2, new BlockPos(2, 1, 12), 3);
    /** The stall's side of the meeting point, where its awning's yellow wool turns lime. */
    private static final int STALL_FROM_Z = 12;

    private NewsStallProcessor() {
    }

    @Override
    public List<StructureTemplate.StructureBlockInfo> finalizeProcessing(ServerLevelAccessor level, BlockPos position, BlockPos referencePos,
                                                                        List<StructureTemplate.StructureBlockInfo> originalBlockInfoList,
                                                                        List<StructureTemplate.StructureBlockInfo> processedBlockInfoList,
                                                                        StructurePlaceSettings settings) {
        int found = 0;
        Set<BlockPos> awning = new HashSet<>();
        for (StructureTemplate.StructureBlockInfo original : originalBlockInfoList) {
            Block expected = EXPECTED.get(original.pos());
            if (expected != null && original.state().is(expected)) {
                found++;
            }
            if (original.pos().getZ() >= STALL_FROM_Z && original.state().is(Blocks.WOOL.yellow())) {
                awning.add(StructureTemplate.calculateRelativePosition(settings, original.pos()).offset(position));
            }
        }
        if (found != EXPECTED.size()) {
            return processedBlockInfoList;
        }
        List<StructureTemplate.StructureBlockInfo> blocks = new ArrayList<>(processedBlockInfoList.size() + 1 + PINNED.size());
        for (StructureTemplate.StructureBlockInfo info : processedBlockInfoList) {
            if (info.state().is(Blocks.WOOL.yellow()) && awning.contains(info.pos())) {
                blocks.add(new StructureTemplate.StructureBlockInfo(info.pos(), Blocks.WOOL.lime().defaultBlockState(), info.nbt()));
            } else {
                blocks.add(info);
            }
        }
        // States are in the template's frame: placing the piece mirrors and turns them with it.
        blocks.add(at(STACK, ModContent.paperStack().defaultBlockState().setValue(PaperStackBlock.FACING, Direction.NORTH), position, settings));
        PINNED.forEach((pos, papers) -> blocks.add(at(pos, ModContent.pinnedPapers().defaultBlockState()
                .setValue(PinnedPapersBlock.FACING, Direction.NORTH).setValue(PinnedPapersBlock.PAPERS, papers), position, settings)));
        return blocks;
    }

    private static StructureTemplate.StructureBlockInfo at(BlockPos local, BlockState state, BlockPos position, StructurePlaceSettings settings) {
        return new StructureTemplate.StructureBlockInfo(StructureTemplate.calculateRelativePosition(settings, local).offset(position), state, null);
    }

    @Override
    public boolean evaluatesEntirePieceState() {
        return true;
    }

    @Override
    public MapCodec<NewsStallProcessor> codec() {
        return CODEC;
    }
}
