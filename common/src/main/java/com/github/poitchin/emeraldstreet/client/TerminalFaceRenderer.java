package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.TerminalBlockEntity;
import com.github.poitchin.emeraldstreet.content.TradingTerminalBlock;
import com.github.poitchin.emeraldstreet.network.TerminalGlance;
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
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Lights the Terminal's screen from the client's copy of the market at a glance: the whole market's day as a small line over a faint
 * grid, each hour green where it rose and red where it fell, and an up or down arrow for the day as a whole, over the dark screen the
 * block's texture already has. Closed, or before the first glance, the screen stays dark. The block's state never changes, so nothing
 * here touches the world.
 */
public class TerminalFaceRenderer implements BlockEntityRenderer<TerminalBlockEntity, TerminalFaceRenderer.State> {
    /**
     * The screen in the model, in pixels of the block seen from the front: columns 2 to 13 and rows 2 to 9, inside the brass bezel, on a
     * plane five pixels behind the block's front, where the cabinet stands behind the keys. Move these with the model and its front texture.
     */
    private static final int SCREEN_LEFT = 2;
    private static final int SCREEN_TOP = 2;
    private static final int SCREEN_WIDTH = 12;
    private static final int SCREEN_HEIGHT = 8;
    private static final int SCREEN_DEPTH = 5;
    /** Drawing units to a texture pixel, so the line can be finer than the block's pixels. */
    private static final float UNITS_PER_PIXEL = 4.0F;
    private static final float SCALE = 1.0F / 16.0F / UNITS_PER_PIXEL;
    private static final float LIFT = 0.003F;
    private static final float THICKNESS = 1.5F;
    /** The grid behind the line: rows across the chart's height, and a column every few hours of the day. */
    private static final int GRID_ROWS = 4;
    private static final int GRID_HOURS = 6;
    private static final float GRID_LINE = 0.5F;
    private static final float BASELINE_LINE = 0.75F;
    /**
     * The least the chart's height stands for, in hundredths of a percent, so a quiet day draws a quiet line through the middle of the
     * screen rather than a flat one along its top or a hundredth of a percent filling it.
     */
    private static final int MIN_RANGE = 25;
    /** "Premium" in gold, a third of a texture pixel tall per line of the font's, so it fits in the screen's corner. */
    private static final float PREMIUM_SCALE = 0.3F;
    private static final int PREMIUM_COLOR = 0xFFECCA5C;

    private final Font font;

    public TerminalFaceRenderer(BlockEntityRendererProvider.Context context) {
        this.font = context.font();
    }

    public static class State extends BlockEntityRenderState {
        Direction facing = Direction.NORTH;
        boolean premium;
        @Nullable TerminalGlance glance;
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(TerminalBlockEntity terminal, State state, float partialTicks, Vec3 cameraPosition,
                                   ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderState.extractBase(terminal, state, breakProgress);
        BlockState block = terminal.getBlockState();
        state.facing = block.hasProperty(TradingTerminalBlock.FACING) ? block.getValue(TradingTerminalBlock.FACING) : Direction.NORTH;
        state.premium = block.is(ModContent.gildedTerminal());
        state.glance = Glance.current();
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        TerminalGlance glance = state.glance;
        boolean lit = glance != null && glance.open() && glance.line().size() >= 2;
        if (!lit && !state.premium) {
            return;
        }
        poseStack.pushPose();
        // Onto the screen: the reader's left at x = 0, the screen's top at y = 0, in quarter pixels going right and down.
        poseStack.translate(0.5F, 0.5F, 0.5F);
        poseStack.rotate(Axis.YP.rotationDegrees(-state.facing.toYRot()));
        poseStack.translate(-0.5F + SCREEN_LEFT / 16.0F, 0.5F - SCREEN_TOP / 16.0F, 0.5F - SCREEN_DEPTH / 16.0F + LIFT);
        poseStack.scale(SCALE, -SCALE, SCALE);
        if (!lit) {
            premium(collector, poseStack);
            poseStack.popPose();
            return;
        }

        float width = SCREEN_WIDTH * UNITS_PER_PIXEL;
        float height = SCREEN_HEIGHT * UNITS_PER_PIXEL;
        rect(collector, poseStack, 0, 0, width, height, WorldColors.SCREEN);
        List<Integer> line = glance.line();
        int low = 0;
        int high = 0;
        for (int point : line) {
            low = Math.min(low, point);
            high = Math.max(high, point);
        }
        if (high - low < MIN_RANGE) {
            int more = MIN_RANGE - (high - low);
            high += (more + 1) / 2;
            low -= more / 2;
        }
        float top = 2;
        float chartHeight = height - top - 2;
        float range = high - low;
        float chartWidth = width - 11;
        float step = chartWidth / (line.size() - 1);
        // Lines are drawn down from their y, so the grid sits on the middle of the line's thickness, where the eye reads the line.
        float middle = THICKNESS / 2.0F;
        // Everything on the screen sits a hair in front of what is under it, so no two layers fight over the same depth.
        poseStack.translate(0, 0, 0.25F);
        for (int row = 0; row <= GRID_ROWS; row++) {
            float y = top + chartHeight * row / GRID_ROWS + middle;
            rect(collector, poseStack, 1, y - GRID_LINE / 2, 1 + chartWidth + THICKNESS, y + GRID_LINE / 2, WorldColors.GRID);
        }
        for (int hour = 0; hour < line.size(); hour += GRID_HOURS) {
            float x = 1 + hour * step + middle;
            rect(collector, poseStack, x - GRID_LINE / 2, top, x + GRID_LINE / 2, top + chartHeight + THICKNESS, WorldColors.GRID);
        }
        // Where the day started, brighter than the grid, so the line reads as above or below it.
        poseStack.translate(0, 0, 0.25F);
        float zero = top + chartHeight * (high / range) + middle;
        rect(collector, poseStack, 1, zero - BASELINE_LINE / 2, 1 + chartWidth + THICKNESS, zero + BASELINE_LINE / 2, WorldColors.BASELINE);
        poseStack.translate(0, 0, 0.25F);
        // Each hour in the colour of its own move; an hour that didn't move keeps the colour of the one before, or of the first that did.
        int color = WorldColors.of(firstMove(line, glance.direction()));
        for (int i = 0; i + 1 < line.size(); i++) {
            int move = Integer.signum(line.get(i + 1) - line.get(i));
            if (move != 0) {
                color = WorldColors.of(move);
            }
            float y0 = top + chartHeight * ((high - line.get(i)) / range);
            float y1 = top + chartHeight * ((high - line.get(i + 1)) / range);
            // Each hour ends exactly where the next begins, so two colours never overlap and flicker at the join.
            float x0 = 1 + i * step;
            float x1 = 1 + (i + 1) * step;
            if (i + 2 == line.size()) {
                x1 += THICKNESS / 3.0F;
            }
            rect(collector, poseStack, x0, Math.min(y0, y1), x1, Math.max(y0, y1) + THICKNESS, color);
        }
        int dayColor = WorldColors.of(glance.direction() == 0 ? 1 : glance.direction());
        // The arrow, so the day's direction never rests on colour alone.
        String arrow = glance.direction() < 0 ? "▼" : "▲";
        poseStack.pushPose();
        poseStack.translate(width - 5.5F, height / 2.0F, 0);
        poseStack.scale(0.9F, 0.9F, 0.9F);
        collector.submitText(poseStack, -font.width(arrow) / 2.0F, -font.lineHeight / 2.0F + 1, FormattedCharSequence.forward(arrow, Style.EMPTY),
                false, Font.DisplayMode.POLYGON_OFFSET, WorldColors.FULL_BRIGHT, dayColor, 0, 0);
        poseStack.popPose();
        if (state.premium) {
            premium(collector, poseStack);
        }
        poseStack.popPose();
    }

    /** Which way the line first moves, or the day's direction (up for a flat day) if it never does, for the hours before any move. */
    private static int firstMove(List<Integer> line, int direction) {
        for (int i = 0; i + 1 < line.size(); i++) {
            int move = Integer.signum(line.get(i + 1) - line.get(i));
            if (move != 0) {
                return move;
            }
        }
        return direction == 0 ? 1 : direction;
    }

    /** The gilded Terminal's whole difference: "Premium", small, in the screen's top left corner, lit or not. */
    private void premium(SubmitNodeCollector collector, PoseStack poseStack) {
        Component word = Component.translatable("emeraldstreet.terminal.premium");
        float room = SCREEN_WIDTH * UNITS_PER_PIXEL - 2.0F;
        float scale = Math.min(PREMIUM_SCALE, room / Math.max(1, font.width(word)));
        poseStack.pushPose();
        poseStack.translate(1.0F, 1.0F, 0.5F);
        poseStack.scale(scale, scale, scale);
        collector.submitText(poseStack, 0, 0, word.getVisualOrderText(), false, Font.DisplayMode.POLYGON_OFFSET, WorldColors.FULL_BRIGHT, PREMIUM_COLOR, 0, 0);
        poseStack.popPose();
    }

    private static void rect(SubmitNodeCollector collector, PoseStack poseStack, float x0, float y0, float x1, float y1, int color) {
        collector.submitTextBackground(poseStack, x0, y0, x1, y1, color, Font.DisplayMode.POLYGON_OFFSET, WorldColors.FULL_BRIGHT);
    }
}
