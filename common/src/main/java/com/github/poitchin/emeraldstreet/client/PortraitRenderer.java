package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.LuxuryBlockEntity;
import com.github.poitchin.emeraldstreet.content.PortraitBlock;
import com.github.poitchin.emeraldstreet.content.Purchase;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.PlayerSkinRenderCache;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.SkullBlockRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Paints the buyer's own face over the sitter's on the portrait's canvas: the front of their skin's head, with its hat layer, where the
 * painted head is, above the painted suit and tie. The skin is the one their player has now, as a player head's is, so a buyer who
 * changes skin is repainted. A portrait with no buyer, as the creative tab gives it, keeps the painted sitter. It draws only what the
 * block entity was given by its item.
 */
public class PortraitRenderer implements BlockEntityRenderer<LuxuryBlockEntity, PortraitRenderer.State> {
    /** The painted head on the canvas, in the texture's pixels from its top left: six across and six down. */
    private static final float FACE_LEFT = 5.0F;
    private static final float FACE_TOP = 3.0F;
    private static final float FACE_SIZE = 6.0F;
    /** The canvas is one pixel deep against the wall: its front is seven pixels behind the block's middle, facing out. */
    private static final float CANVAS = 7.0F / 16.0F;
    private static final float LIFT = 0.001F;
    /** A skin's head front and its hat layer, in a 64 by 64 skin's pixels. */
    private static final float SKIN = 64.0F;
    private static final float FACE_U = 8.0F;
    private static final float HAT_U = 40.0F;
    private static final float HEAD_V = 8.0F;
    private static final float HEAD_SIZE = 8.0F;

    private final PlayerSkinRenderCache skins;

    public PortraitRenderer(BlockEntityRendererProvider.Context context) {
        this.skins = context.playerSkinRenderCache();
    }

    public static class State extends BlockEntityRenderState {
        Direction facing = Direction.NORTH;
        @Nullable RenderType skin;
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(LuxuryBlockEntity portrait, State state, float partialTicks, Vec3 cameraPosition,
                                   ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderState.extractBase(portrait, state, breakProgress);
        BlockState block = portrait.getBlockState();
        state.facing = block.hasProperty(PortraitBlock.FACING) ? block.getValue(PortraitBlock.FACING) : Direction.NORTH;
        Purchase sitter = portrait.purchase();
        state.skin = sitter == null ? null : skin(sitter, skins);
    }

    /**
     * The sitter's skin: from the player list while they're online, which is right on any server, or else looked up by their ID the way a
     * player head is, which shows the default skin until the lookup answers. The club card's face is painted with it too.
     */
    static RenderType skin(Purchase sitter, PlayerSkinRenderCache skins) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        PlayerInfo online = connection == null ? null : connection.getPlayerInfo(sitter.buyer());
        if (online != null) {
            return SkullBlockRenderer.getPlayerSkinRenderType(online.getSkin().body().texturePath());
        }
        return skins.getOrDefault(ResolvableProfile.createUnresolved(sitter.buyer())).renderType();
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.skin == null) {
            return;
        }
        poseStack.pushPose();
        // Into the canvas's own frame: its middle at the origin, facing +z, a block wide, as the model's front face is.
        poseStack.translate(0.5F, 0.5F, 0.5F);
        poseStack.rotate(Axis.YP.rotationDegrees(-state.facing.toYRot()));
        int light = state.lightCoords;
        collector.submitCustomGeometry(poseStack, state.skin, (pose, vertices) -> {
            head(pose, vertices, FACE_U, -CANVAS + LIFT, light);
            head(pose, vertices, HAT_U, -CANVAS + 2 * LIFT, light);
        });
        poseStack.popPose();
    }

    /** One square of the skin's head, over the painted head, facing out of the canvas. */
    private static void head(PoseStack.Pose pose, VertexConsumer vertices, float u, float z, int light) {
        float left = -0.5F + FACE_LEFT / 16.0F;
        float right = left + FACE_SIZE / 16.0F;
        float top = 0.5F - FACE_TOP / 16.0F;
        float bottom = top - FACE_SIZE / 16.0F;
        float u0 = u / SKIN;
        float u1 = (u + HEAD_SIZE) / SKIN;
        float v0 = HEAD_V / SKIN;
        float v1 = (HEAD_V + HEAD_SIZE) / SKIN;
        vertex(pose, vertices, left, bottom, z, u0, v1, light);
        vertex(pose, vertices, right, bottom, z, u1, v1, light);
        vertex(pose, vertices, right, top, z, u1, v0, light);
        vertex(pose, vertices, left, top, z, u0, v0, light);
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer vertices, float x, float y, float z, float u, float v, int light) {
        vertices.addVertex(pose, x, y, z).setColor(0xFFFFFFFF).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                .setNormal(pose, 0.0F, 0.0F, 1.0F);
    }

    @Override
    public int getViewDistance() {
        return 32;
    }
}
