package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.content.OfficeChair;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;

/**
 * Draws the executive chair as vanilla's cushion renderer draws a cushion: the model turned to the base's yaw and stood the right way
 * up, its seat turned on the column to where the seat faces now, between ticks.
 */
public class OfficeChairRenderer extends EntityRenderer<OfficeChair, OfficeChairRenderer.State> {
    private static final Identifier TEXTURE = Constants.id("textures/entity/office_chair.png");

    private final OfficeChairModel model;

    public OfficeChairRenderer(EntityRendererProvider.Context context) {
        super(context);
        this.model = new OfficeChairModel(context.bakeLayer(OfficeChairModel.LAYER));
    }

    public static class State extends EntityRenderState {
        float baseYaw;
        float seatYaw;
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(OfficeChair chair, State state, float partialTicks) {
        super.extractRenderState(chair, state, partialTicks);
        state.baseYaw = chair.getYRot();
        state.seatYaw = chair.seatYaw(partialTicks);
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        poseStack.pushPose();
        poseStack.rotateDegrees(Axis.YP, 180.0F - state.baseYaw);
        poseStack.rotateDegrees(Axis.XP, 180.0F);
        collector.submitModel(model, state, poseStack, model.renderType(TEXTURE), state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
        poseStack.popPose();
        super.submit(state, poseStack, collector, camera);
    }
}
