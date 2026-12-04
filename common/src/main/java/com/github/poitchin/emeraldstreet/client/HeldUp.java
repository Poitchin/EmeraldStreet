package com.github.poitchin.emeraldstreet.client;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;

/**
 * What everything held up to look at shares ({@link ClubCardRenderer}, {@link CertificateRenderer}): the eye's perspective, faces and
 * letters drawn in a face's own pixels, and the sheen that slides across metal as it turns. A thing held up is two model units wide,
 * centred on the origin, its front toward +z when it's turned to 0.
 */
final class HeldUp {
    static final int FULL_BRIGHT = 0xF000F0;
    /** How far in front of the thing the eye is, in half its width: nearer is a stronger perspective. */
    private static final float EYE = 4.0F;
    /** Which way the reader is along the picture's depth, after the picture's own pose: nearer points are divided by less. */
    private static final float EYE_SIGN = -1.0F;
    /**
     * How deep half the thing may be in the picture's pixels: a corner turned straight at the eye is 1.2 of these, and 1.4 times that
     * once the perspective has divided it, well inside the picture's 1000. Bigger things are squeezed to fit.
     */
    private static final float DEPTH_ROOM = 200.0F;
    /**
     * How much wider the picture is than the farthest a corner can reach from the middle on screen ({@code HeldUpScreen.reach}): room
     * each side for that corner, and some over for the perspective's swell of the near edge.
     */
    static final float PICTURE_PER_REACH = 2.75F;

    /** A thing's surface lifted off the flat, in model units, at (x, y) on its front: a sheet's curled corner. */
    interface Bend {
        Bend FLAT = (x, y) -> 0.0F;

        float at(float x, float y);
    }

    /** A corner that curls toward the front, at (x, y) on the front, by {@code curl} at its tip, starting {@code reach} in along the edges. */
    static Bend cornerCurl(float cornerX, float cornerY, float curl, float reach) {
        return (x, y) -> {
            float in = (Math.abs(cornerX - x) + Math.abs(cornerY - y)) / reach;
            return in >= 1.0F ? 0.0F : curl * (1.0F - in) * (1.0F - in);
        };
    }

    /**
     * A sheet of paper, two units wide and {@code 2 * halfHeight} tall, drawn as a mesh fine enough for its bend: draw the sheen on the
     * same {@code columns} and {@code rows}, so the two lie together. Its cut edges take one pixel of the front's texture, at
     * ({@code edgeU}, {@code edgeV}).
     */
    record Sheet(float halfHeight, float halfThickness, Bend bend, int columns, int rows, float edgeU, float edgeV) {
        /** One face; {@code side} is 1 for the front, -1 for the back, read from behind with its own texture. */
        void face(PoseStack.Pose pose, VertexConsumer vertices, float side) {
            for (int row = 0; row < rows; row++) {
                for (int column = 0; column < columns; column++) {
                    float u0 = column / (float) columns;
                    float u1 = (column + 1) / (float) columns;
                    float v0 = row / (float) rows;
                    float v1 = (row + 1) / (float) rows;
                    vertex(pose, vertices, u0, v1, side);
                    vertex(pose, vertices, u1, v1, side);
                    vertex(pose, vertices, u1, v0, side);
                    vertex(pose, vertices, u0, v0, side);
                }
            }
        }

        /** A corner of a face's mesh at (u, v) across the face as its reader sees it, lit by the slope the bend gives it there. */
        private void vertex(PoseStack.Pose pose, VertexConsumer vertices, float u, float v, float side) {
            float x = side * (u * 2.0F - 1.0F);
            float y = halfHeight - v * 2.0F * halfHeight;
            float z = bend.at(x, y);
            float step = 0.01F;
            float slopeX = (bend.at(x + step, y) - z) / step;
            float slopeY = (bend.at(x, y + step) - z) / step;
            float length = (float) Math.sqrt(slopeX * slopeX + slopeY * slopeY + 1.0F);
            HeldUp.vertex(pose, vertices, x, y, side * halfThickness + z, u, v, 0xFFFFFFFF, -side * slopeX / length, -side * slopeY / length,
                    side / length);
        }

        /** The cut edges, each following the bend: the top too unless it's cut into a shape of its own. */
        void edges(PoseStack.Pose pose, VertexConsumer vertices, boolean top) {
            if (top) {
                edge(pose, vertices, -1, halfHeight, 1, halfHeight, 0, 1, columns);
            }
            edge(pose, vertices, 1, -halfHeight, -1, -halfHeight, 0, -1, columns);
            edge(pose, vertices, -1, -halfHeight, -1, halfHeight, -1, 0, rows);
            edge(pose, vertices, 1, halfHeight, 1, -halfHeight, 1, 0, rows);
        }

        private void edge(PoseStack.Pose pose, VertexConsumer vertices, float x0, float y0, float x1, float y1, float nx, float ny, int steps) {
            for (int step = 0; step < steps; step++) {
                float a = step / (float) steps;
                float b = (step + 1) / (float) steps;
                float ax = x0 + (x1 - x0) * a;
                float ay = y0 + (y1 - y0) * a;
                float bx = x0 + (x1 - x0) * b;
                float by = y0 + (y1 - y0) * b;
                float az = bend.at(ax, ay);
                float bz = bend.at(bx, by);
                HeldUp.vertex(pose, vertices, ax, ay, halfThickness + az, edgeU, edgeV, 0xFFFFFFFF, nx, ny, 0);
                HeldUp.vertex(pose, vertices, bx, by, halfThickness + bz, edgeU, edgeV, 0xFFFFFFFF, nx, ny, 0);
                HeldUp.vertex(pose, vertices, bx, by, -halfThickness + bz, edgeU, edgeV, 0xFFFFFFFF, nx, ny, 0);
                HeldUp.vertex(pose, vertices, ax, ay, -halfThickness + az, edgeU, edgeV, 0xFFFFFFFF, nx, ny, 0);
            }
        }
    }

    private HeldUp() {
    }

    /**
     * Sets up the picture to draw a thing held up: lit as an entity in a screen, seen in perspective, turned by {@code yaw} about the
     * upright and tipped by {@code pitch} about the level, with {@code scale} GUI pixels to its half width.
     */
    static void look(PictureInPictureRenderState state, PoseStack pose, float scale, float yaw, float pitch) {
        Minecraft.getInstance().gameRenderer.lighting().setupFor(Lighting.Entry.ENTITY_IN_UI);
        // The eye's perspective, which the picture's own projection doesn't have: each point is divided by how near it is, about the
        // picture's middle, so the near edge of a turned thing is the larger. It goes on the model-view matrix, which the GPU applies
        // whole: the pose is applied on the CPU to positions alone, which drops the division. The renderer restores the matrix after.
        int guiScale = Minecraft.getInstance().gameRenderer.gameRenderState().windowRenderState.guiScale;
        float middleX = (state.x1() - state.x0()) * guiScale / 2.0F;
        float middleY = (state.y1() - state.y0()) * guiScale / 2.0F;
        float unit = guiScale * scale;
        // The depth is squeezed too, after it's divided by: the picture keeps only 1000 pixels each way, and a big thing's near corner,
        // turned toward the eye, would reach past that and be cut off. The depth only orders what's in front, so squeezing it changes
        // nothing seen.
        float squeeze = Math.min(1.0F, DEPTH_ROOM / unit);
        RenderSystem.getModelViewStack().mul(new Matrix4f().translate(middleX, middleY, 0.0F)
                .mul(new Matrix4f().m22(squeeze).m23(EYE_SIGN / (EYE * unit))).translate(-middleX, -middleY, 0.0F));
        // Into a model's frame, as an item's: up is up and the reader is toward +z.
        pose.scale(1.0F, -1.0F, -1.0F);
        pose.rotate(Axis.XP.rotationDegrees(pitch));
        pose.rotate(Axis.YP.rotationDegrees(yaw));
    }

    /** A flat face, from (x0, y0) at its top left to (x1, y1), at depth z facing nz, its texture from (u0, v0) to (u1, v1). */
    static void quad(PoseStack.Pose pose, VertexConsumer vertices, float x0, float y0, float x1, float y1, float z,
                     float u0, float v0, float u1, float v1, float nz) {
        vertex(pose, vertices, x0, y1, z, u0, v1, 0xFFFFFFFF, 0, 0, nz);
        vertex(pose, vertices, x1, y1, z, u1, v1, 0xFFFFFFFF, 0, 0, nz);
        vertex(pose, vertices, x1, y0, z, u1, v0, 0xFFFFFFFF, 0, 0, nz);
        vertex(pose, vertices, x0, y0, z, u0, v0, 0xFFFFFFFF, 0, 0, nz);
    }

    static void vertex(PoseStack.Pose pose, VertexConsumer vertices, float x, float y, float z, float u, float v, int colour,
                       float nx, float ny, float nz) {
        vertices.addVertex(pose, x, y, z).setColor(colour).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(FULL_BRIGHT)
                .setNormal(pose, nx, ny, nz);
    }

    /**
     * The light caught on one face, as a grid whose corners are more or less lit: a broad band and a narrow glint across the face on
     * the slant, which slide the other way as it turns or tips, as a reflection does. The texture says where it can shine, read as
     * the face's reader sees it from its top left. {@code side} is 1 for the front, -1 the back; {@code yaw} is the face's own turn.
     */
    static void sheen(PoseStack.Pose pose, VertexConsumer vertices, float yaw, float pitch, float halfHeight, float z, float side,
                      int rgb, float strength, Bend bend, int columns, int rows) {
        float centre = 0.55F - 1.1F * (float) Math.sin(Math.toRadians(yaw)) + 0.8F * (float) Math.sin(Math.toRadians(pitch));
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                float u0 = column / (float) columns;
                float u1 = (column + 1) / (float) columns;
                float v0 = row / (float) rows;
                float v1 = (row + 1) / (float) rows;
                sheenVertex(pose, vertices, u0, v1, halfHeight, z, side, centre, rgb, strength, bend);
                sheenVertex(pose, vertices, u1, v1, halfHeight, z, side, centre, rgb, strength, bend);
                sheenVertex(pose, vertices, u1, v0, halfHeight, z, side, centre, rgb, strength, bend);
                sheenVertex(pose, vertices, u0, v0, halfHeight, z, side, centre, rgb, strength, bend);
            }
        }
    }

    private static void sheenVertex(PoseStack.Pose pose, VertexConsumer vertices, float u, float v, float halfHeight, float z, float side,
                                    float centre, int rgb, float strength, Bend bend) {
        float along = 0.7F * u + 0.45F * v;
        float band = (along - centre) / 0.11F;
        float glint = (along - centre - 0.2F) / 0.035F;
        float lit = strength * (0.42F * (float) Math.exp(-band * band) + 0.3F * (float) Math.exp(-glint * glint));
        int alpha = Math.round(255 * Math.min(1.0F, lit));
        float x = side * (u * 2.0F - 1.0F);
        float y = halfHeight - v * 2.0F * halfHeight;
        vertex(pose, vertices, x, y, z + bend.at(x, y), u, v, alpha << 24 | rgb, 0, 0, side);
    }

    /**
     * A line of text whose top left is at (x, y) in a face's pixels, {@code z} of them off the face, each of the font's pixels
     * {@code size} of the face's.
     */
    static void text(SubmitNodeCollector collector, PoseStack pose, Font font, FormattedCharSequence line, float x, float y,
                     float z, float size, int colour) {
        pose.pushPose();
        pose.translate(x, y, z);
        pose.scale(size, size, size);
        collector.submitText(pose, 0.0F, 0.0F, line, false, Font.DisplayMode.POLYGON_OFFSET, FULL_BRIGHT, colour, 0, 0);
        pose.popPose();
    }

    /** The size a line is drawn at to fit in {@code room} of a face's pixels, never larger than {@code most}. */
    static float fit(Font font, FormattedCharSequence line, float room, float most) {
        return Math.min(most, room / Math.max(1, font.width(line)));
    }

    /** A line centred on {@code middle}, fitted to {@code room}: its size. */
    static float centred(SubmitNodeCollector collector, PoseStack pose, Font font, FormattedCharSequence line, float middle, float y,
                         float room, float most, int colour) {
        float size = fit(font, line, room, most);
        text(collector, pose, font, line, middle - font.width(line) * size / 2.0F, y, 0.0F, size, colour);
        return size;
    }

    static FormattedCharSequence plain(String text) {
        return FormattedCharSequence.forward(text, Style.EMPTY);
    }
}
