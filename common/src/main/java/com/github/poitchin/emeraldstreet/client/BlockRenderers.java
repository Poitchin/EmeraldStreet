package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.LuxuryBlockEntity;
import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.TerminalBlockEntity;
import com.github.poitchin.emeraldstreet.content.TickerTapeBlockEntity;
import com.github.poitchin.emeraldstreet.content.TrophyBlockEntity;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;

/** The mod's block entity renderers, handed to whichever registration each loader has. Only client entrypoints may refer to this. */
public final class BlockRenderers {
    private BlockRenderers() {
    }

    /** A loader's registration, as a method reference: a generic method can't be a lambda. */
    public interface Registrar {
        <T extends BlockEntity, S extends BlockEntityRenderState> void register(BlockEntityType<T> type,
                                                                                 BlockEntityRendererProvider<T, S> provider);
    }

    public static void register(Registrar registrar) {
        registrar.<TickerTapeBlockEntity, TickerTapeRenderer.State>register(ModContent.tapeEntity(), TickerTapeRenderer::new);
        registrar.<TerminalBlockEntity, TerminalFaceRenderer.State>register(ModContent.terminalEntity(), TerminalFaceRenderer::new);
        registrar.<TrophyBlockEntity, TrophyRenderer.State>register(ModContent.trophyEntity(), TrophyRenderer::new);
        registrar.<LuxuryBlockEntity, PortraitRenderer.State>register(ModContent.portraitEntity(), PortraitRenderer::new);
    }
}
