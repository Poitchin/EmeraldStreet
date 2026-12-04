package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.TrophyBlock;
import com.github.poitchin.emeraldstreet.content.TrophyBlockEntity;
import com.github.poitchin.emeraldstreet.market.Keepsake;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Engraves the trophy's plinth with the winner's name over the week, in brass on the dark oak, each line shrunk to fit its front. A trophy
 * with no engraving, as the creative tab gives it, has a plain plinth. It draws only what the block entity was given by its item.
 */
public class TrophyRenderer implements BlockEntityRenderer<TrophyBlockEntity, TrophyRenderer.State> {
    /** Font units to a model pixel. */
    private static final float UNITS_PER_PIXEL = 4.0F;
    private static final float SCALE = 1.0F / (16.0F * UNITS_PER_PIXEL);
    /** The plinth's front: from pixel 3 to 13 across and 0 to 4 up, three pixels in from the block's side. */
    private static final float PLINTH_INSET = 3.0F / 16.0F;
    private static final float PLINTH_WIDTH = 10.0F * UNITS_PER_PIXEL;
    private static final float PLINTH_HEIGHT = 4.0F * UNITS_PER_PIXEL;
    private static final float MARGIN = 2.0F;
    private static final float LIFT = 0.002F;
    /** The model's brass, a step lighter so it reads as polished letters on the dark oak. */
    private static final int BRASS = 0xFFFBEEB0;

    private final Font font;

    public TrophyRenderer(BlockEntityRendererProvider.Context context) {
        this.font = context.font();
    }

    public static class State extends BlockEntityRenderState {
        Direction facing = Direction.NORTH;
        @Nullable Keepsake engraving;
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(TrophyBlockEntity trophy, State state, float partialTicks, Vec3 cameraPosition,
                                   ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderState.extractBase(trophy, state, breakProgress);
        BlockState block = trophy.getBlockState();
        state.facing = block.hasProperty(TrophyBlock.FACING) ? block.getValue(TrophyBlock.FACING) : Direction.NORTH;
        state.engraving = trophy.engraving();
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        Keepsake engraving = state.engraving;
        if (engraving == null) {
            return;
        }
        String name = engraving.holder().isEmpty() ? Component.translatable("emeraldstreet.rankings.anonymous").getString() : engraving.holder();
        String week = Component.translatable("emeraldstreet.trophy.week", engraving.date()).getString();
        poseStack.pushPose();
        // Into the plinth front's own frame: its top left at the origin, in font units going right and down, facing whoever placed it.
        poseStack.translate(0.5F, 0.5F, 0.5F);
        poseStack.rotate(Axis.YP.rotationDegrees(-state.facing.toYRot()));
        poseStack.translate(-0.5F + PLINTH_INSET, PLINTH_HEIGHT / (16.0F * UNITS_PER_PIXEL) - 0.5F, 0.5F - PLINTH_INSET + LIFT);
        poseStack.scale(SCALE, -SCALE, SCALE);
        drawFitted(collector, poseStack, name, PLINTH_HEIGHT * 0.3F, state.lightCoords);
        drawFitted(collector, poseStack, week, PLINTH_HEIGHT * 0.72F, state.lightCoords);
        poseStack.popPose();
    }

    private void drawFitted(SubmitNodeCollector collector, PoseStack poseStack, String text, float middle, int light) {
        float room = PLINTH_WIDTH - 2 * MARGIN;
        float size = Math.min(0.6F, room / Math.max(1, font.width(text)));
        poseStack.pushPose();
        poseStack.translate(PLINTH_WIDTH / 2.0F, middle, 0);
        poseStack.scale(size, size, size);
        collector.submitText(poseStack, -font.width(text) / 2.0F, -font.lineHeight / 2.0F + 1.0F,
                FormattedCharSequence.forward(text, net.minecraft.network.chat.Style.EMPTY), false, Font.DisplayMode.POLYGON_OFFSET, light,
                BRASS, 0, 0);
        poseStack.popPose();
    }

    @Override
    public int getViewDistance() {
        return 16;
    }
}
