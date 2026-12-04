package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.Constants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * The Emerald Club card in three dimensions, for {@link ClubCardScreen}, and the bank card, the same shape in the exchange's green, for
 * {@link BankCardScreen} (its {@link Kind}): a thin gold card turned by the reader, seen in perspective and
 * lit as it turns ({@link HeldUp}), with a sheen that slides across it as the light catches it. The front has the club's name, the raised number, the
 * member's name and their face in its window; the back their signature and the small print. Every word is the reader's language.
 *
 * <p>It draws into a picture of its own that the screen places (vanilla's picture-in-picture, as the inventory's player is drawn). Each
 * loader registers it: Fabric with {@code PictureInPictureRendererRegistry}, NeoForge with {@code RegisterPictureInPictureRenderersEvent}.
 * The faces are {@code textures/card/}; keep the layout constants below in sync with those textures.
 */
public final class ClubCardRenderer extends PictureInPictureRenderer<ClubCardRenderer.State> {
    private static final Identifier SHEEN = Constants.id("textures/card/sheen.png");

    /** The card in its own pixels, 64 by 40 like a bank card. In the model it's two units wide, centred on the origin. */
    private static final float WIDTH = 64.0F;
    private static final float HEIGHT = 40.0F;
    private static final float PIXEL = 2.0F / WIDTH;
    private static final float HALF_HEIGHT = HEIGHT / WIDTH;
    private static final float HALF_THICKNESS = 0.4F * PIXEL;
    /** Lifts of what's drawn on a face, so it never fights the face for depth. */
    private static final float LIFT = 0.002F;
    /** How far a letter's face stands over its shadow or lit edge, in the card's pixels. */
    private static final float OVER = 0.06F;

    /** The member's face in the portrait window (club_card()'s CARD_FACE), and a skin's head front and hat layer in its 64 by 64 pixels. */
    private static final float FACE_LEFT = 49.0F;
    private static final float FACE_TOP = 6.0F;
    private static final float FACE_SIZE = 8.0F;
    private static final float SKIN = 64.0F;
    /** The back's signature panel (CARD_PANEL) and where the small print starts under it. */
    private static final float PANEL_LEFT = 4.0F;
    private static final float PANEL_TOP = 14.0F;
    private static final float PANEL_WIDTH = 38.0F;
    private static final float PANEL_HEIGHT = 8.0F;
    private static final float SMALL_PRINT_TOP = 26.0F;
    /** A pixel on the card's outline, for its edges. */
    private static final float EDGE_U = 0.5F / WIDTH;
    private static final float EDGE_V = 20.5F / HEIGHT;

    private static final int SIGNATURE_INK = 0xFF243A6B;
    /** The sheen: a broad band and a narrow glint beside it. */
    private static final int SHEEN_COLUMNS = 32;
    private static final int SHEEN_ROWS = 20;

    /**
     * Which card: its faces, and its letters' colours. Engraved letters are cut, dark with a lit line under them; raised ones are pressed
     * up, lit with a shadow; the small print is printed on the back; the sheen is the light the card catches.
     */
    public enum Kind {
        /** The Emerald Club's gold card: the gold's dark and light, from the brass of club_card(), and a warm sheen all over. */
        CLUB("emerald_club", false, 0xFF7C561B, 0xFFFBEEB0, 0xFF8A6220, 0xFF4E3510, 0xFFF6DC),
        /**
         * The exchange's bank card, in each look it can be ordered in ({@code CardDesign}), from bank_card(): a matte body, so that only
         * what its foil masks mark catches the light, the brass chip on the front and the hologram on the back. It carries no face.
         */
        BANK("bank", true, 0xFF10301F, 0xFFE9F2EA, 0xFF174530, 0xFFCFE3D6, 0xFFF6DC),
        BANK_SLATE("bank_slate", true, 0xFF9DB3A6, 0xFFE6ECEA, 0xFF16181B, 0xFFC9D2CE, 0xFFF6DC),
        BANK_BANKNOTE("bank_banknote", true, 0xFF2F5A3A, 0xFF1E3B27, 0xFFB9B394, 0xFF3D4A3F, 0xFFF6DC),
        BANK_ORE("bank_ore", true, 0xFF2E2E2E, 0xFFF0F0F0, 0xFF3A3A3A, 0xFF1F1F1F, 0xFFF6DC),
        BANK_NIGHT("bank_night", true, 0xFFC4CDEB, 0xFFF2E6B8, 0xFF0A0F20, 0xFFD6DCEF, 0xFFF6DC);

        final Identifier front;
        final Identifier back;
        /** Where each face shines, or the plain sheen over the whole of it. */
        final Identifier frontShine;
        final Identifier backShine;
        final int engraved;
        final int raised;
        final int raisedShadow;
        final int smallPrint;
        final int sheen;

        Kind(String name, boolean masked, int engraved, int raised, int raisedShadow, int smallPrint, int sheen) {
            this.front = Constants.id("textures/card/" + name + "_front.png");
            this.back = Constants.id("textures/card/" + name + "_back.png");
            this.frontShine = masked ? Constants.id("textures/card/" + name + "_foil.png") : SHEEN;
            this.backShine = masked ? Constants.id("textures/card/" + name + "_back_foil.png") : SHEEN;
            this.engraved = engraved;
            this.raised = raised;
            this.raisedShadow = raisedShadow;
            this.smallPrint = smallPrint;
            this.sheen = sheen;
        }

        /** The bank card in this design, or the exchange's green for one there isn't. */
        public static Kind bank(String design) {
            return switch (design) {
                case "slate" -> BANK_SLATE;
                case "banknote" -> BANK_BANKNOTE;
                case "ore" -> BANK_ORE;
                case "night" -> BANK_NIGHT;
                default -> BANK;
            };
        }
    }

    /**
     * What to draw this frame. {@code size} is the card's width on screen in GUI pixels; the picture is square, wide enough for the
     * card turned any way and the perspective's swell.
     *
     * @param kind      which card
     * @param face      the member's skin, or null for a card nobody bought, which keeps the window's silhouette
     * @param club      the club's or the exchange's name, as engraved across the top
     * @param number    the card's number, raised
     * @param member    the member's name, raised on the front and signed on the back, or empty
     * @param smallPrint the card's small print, on the back
     * @param yaw       degrees turned about the upright, 0 showing the front and 180 the back
     * @param pitch     degrees tipped about the level, the top coming toward the reader when positive
     */
    public record State(Kind kind, @Nullable RenderType face, String club, String number, String member, Component smallPrint, float yaw,
                        float pitch, int x0, int y0, int x1, int y1, float scale, @Nullable ScreenRectangle scissorArea,
                        @Nullable ScreenRectangle bounds) implements PictureInPictureRenderState {
        public State(Kind kind, @Nullable RenderType face, String club, String number, String member, Component smallPrint, float yaw,
                     float pitch, int x0, int y0, int x1, int y1, float scale) {
            this(kind, face, club, number, member, smallPrint, yaw, pitch, x0, y0, x1, y1, scale, null,
                    PictureInPictureRenderState.getBounds(x0, y0, x1, y1, null));
        }
    }

    /**
     * How far from the card's middle a corner can reach on screen, in the card's widths, at the worst turn: its corners are 0.59 of a
     * width out, and the perspective makes a near one up to 1.42 times that, though never both at once (at most 0.62).
     */
    static final float REACH = 0.62F;

    @Override
    public Class<State> getRenderStateClass() {
        return State.class;
    }

    @Override
    protected float getTranslateY(int height, int guiScale) {
        return height / 2.0F;
    }

    @Override
    protected String getTextureLabel() {
        return "held up card";
    }

    @Override
    protected void renderToTexture(State state, PoseStack pose, SubmitNodeCollector collector) {
        HeldUp.look(state, pose, state.scale(), state.yaw(), state.pitch());
        Kind kind = state.kind();

        collector.submitCustomGeometry(pose, RenderTypes.entityCutout(kind.front), (last, vertices) -> {
            HeldUp.quad(last, vertices, -1, HALF_HEIGHT, 1, -HALF_HEIGHT, HALF_THICKNESS, 0, 0, 1, 1, 1);
            // The edges, in the outline's gold: top, bottom, left and right.
            edge(last, vertices, -1, HALF_HEIGHT, 1, HALF_HEIGHT, 0, 1, 0);
            edge(last, vertices, 1, -HALF_HEIGHT, -1, -HALF_HEIGHT, 0, -1, 0);
            edge(last, vertices, -1, -HALF_HEIGHT, -1, HALF_HEIGHT, -1, 0, 0);
            edge(last, vertices, 1, HALF_HEIGHT, 1, -HALF_HEIGHT, 1, 0, 0);
        });
        // The back, read from behind: its left edge is the front's right.
        collector.submitCustomGeometry(pose, RenderTypes.entityCutout(kind.back), (last, vertices) ->
                HeldUp.quad(last, vertices, 1, HALF_HEIGHT, -1, -HALF_HEIGHT, -HALF_THICKNESS, 0, 0, 1, 1, -1));
        RenderType face = state.face();
        if (face != null) {
            collector.submitCustomGeometry(pose, face, (last, vertices) -> {
                faceSquare(last, vertices, 8.0F, HALF_THICKNESS + LIFT);
                faceSquare(last, vertices, 40.0F, HALF_THICKNESS + 2 * LIFT);
            });
        }

        Font font = Minecraft.getInstance().font;
        pose.pushPose();
        // The front in the card's pixels: its top left at the origin, going right and down.
        pose.translate(-1.0F, HALF_HEIGHT, HALF_THICKNESS + 3 * LIFT);
        pose.scale(PIXEL, -PIXEL, PIXEL);
        engraved(collector, pose, font, kind, state.club(), 6.0F, 4.0F, 38.0F, 0.42F);
        // On a bank card the number stops short of the network's safe in the bottom right corner, a little smaller for it.
        raised(collector, pose, font, kind, state.number(), 6.0F, 25.0F, kind == Kind.CLUB ? 52.0F : 40.0F, 0.42F);
        if (!state.member().isEmpty()) {
            raised(collector, pose, font, kind, state.member(), 6.0F, 31.5F, 40.0F, 0.42F);
        }
        pose.popPose();

        pose.pushPose();
        // The back in its own pixels, turned to face the other way.
        pose.translate(0.0F, 0.0F, -HALF_THICKNESS - 3 * LIFT);
        pose.rotate(Axis.YP.rotationDegrees(180.0F));
        pose.translate(-1.0F, HALF_HEIGHT, 0.0F);
        pose.scale(PIXEL, -PIXEL, PIXEL);
        if (!state.member().isEmpty()) {
            float size = Math.min(0.55F, (PANEL_WIDTH - 4.0F) / Math.max(1, font.width(state.member())));
            HeldUp.text(collector, pose, font, FormattedCharSequence.forward(state.member(), Style.EMPTY.withItalic(true)),
                    PANEL_LEFT + 2.0F, PANEL_TOP + (PANEL_HEIGHT - font.lineHeight * size) / 2.0F + 0.4F, 0.0F, size, SIGNATURE_INK);
        }
        float printSize = 0.3F;
        List<FormattedCharSequence> lines = font.split(state.smallPrint(), (int) ((WIDTH - 10.0F) / printSize));
        float y = SMALL_PRINT_TOP;
        for (FormattedCharSequence line : lines) {
            if (y + font.lineHeight * printSize > HEIGHT - 3.0F) {
                break;
            }
            HeldUp.text(collector, pose, font, line, 5.0F, y, 0.0F, printSize, kind.smallPrint);
            y += font.lineHeight * printSize;
        }
        pose.popPose();

        // Last, the sheen over each face, where the light catches the metal: the gold card all over, the bank card only where its masks say.
        collector.submitCustomGeometry(pose, RenderTypes.entityTranslucentEmissive(kind.frontShine), (last, vertices) ->
                HeldUp.sheen(last, vertices, state.yaw(), state.pitch(), HALF_HEIGHT, HALF_THICKNESS + 4 * LIFT, 1, kind.sheen, 1.0F,
                        HeldUp.Bend.FLAT, SHEEN_COLUMNS, SHEEN_ROWS));
        collector.submitCustomGeometry(pose, RenderTypes.entityTranslucentEmissive(kind.backShine), (last, vertices) ->
                HeldUp.sheen(last, vertices, state.yaw() - 180.0F, state.pitch(), HALF_HEIGHT, -HALF_THICKNESS - 4 * LIFT, -1, kind.sheen, 1.0F,
                        HeldUp.Bend.FLAT, SHEEN_COLUMNS, SHEEN_ROWS));
    }

    /** One of the card's thin edges, from (x0, y0) to (x1, y1) across its thickness, facing (nx, ny, nz). */
    private static void edge(PoseStack.Pose pose, VertexConsumer vertices, float x0, float y0, float x1, float y1, float nx, float ny, float nz) {
        HeldUp.vertex(pose, vertices, x0, y0, HALF_THICKNESS, EDGE_U, EDGE_V, 0xFFFFFFFF, nx, ny, nz);
        HeldUp.vertex(pose, vertices, x1, y1, HALF_THICKNESS, EDGE_U, EDGE_V, 0xFFFFFFFF, nx, ny, nz);
        HeldUp.vertex(pose, vertices, x1, y1, -HALF_THICKNESS, EDGE_U, EDGE_V, 0xFFFFFFFF, nx, ny, nz);
        HeldUp.vertex(pose, vertices, x0, y0, -HALF_THICKNESS, EDGE_U, EDGE_V, 0xFFFFFFFF, nx, ny, nz);
    }

    /** One square of the member's skin, the head's front or its hat layer, in the portrait window. */
    private static void faceSquare(PoseStack.Pose pose, VertexConsumer vertices, float u, float z) {
        float left = -1.0F + FACE_LEFT * PIXEL;
        float top = HALF_HEIGHT - FACE_TOP * PIXEL;
        float size = FACE_SIZE * PIXEL;
        HeldUp.quad(pose, vertices, left, top, left + size, top - size, z, u / SKIN, 8.0F / SKIN, (u + 8.0F) / SKIN, 16.0F / SKIN, 1);
    }

    /** Letters cut into the gold: a lit line under each stroke, where the cut's lower wall catches the light, and the dark cut over it. */
    private static void engraved(SubmitNodeCollector collector, PoseStack pose, Font font, Kind kind, String text, float x, float y, float room,
                                 float most) {
        float size = Math.min(most, room / Math.max(1, font.width(text)));
        FormattedCharSequence line = FormattedCharSequence.forward(text, Style.EMPTY);
        HeldUp.text(collector, pose, font, line, x, y + 0.25F, 0.0F, size, kind.raised);
        HeldUp.text(collector, pose, font, line, x, y, OVER, size, kind.engraved);
    }

    /** Letters pressed up out of the gold, as a card's number is: a shadow down and right, and the lit letter over it. */
    private static void raised(SubmitNodeCollector collector, PoseStack pose, Font font, Kind kind, String text, float x, float y, float room,
                               float most) {
        float size = Math.min(most, room / Math.max(1, font.width(text)));
        FormattedCharSequence line = FormattedCharSequence.forward(text, Style.EMPTY);
        HeldUp.text(collector, pose, font, line, x + 0.3F, y + 0.3F, 0.0F, size, kind.raisedShadow);
        HeldUp.text(collector, pose, font, line, x, y, OVER, size, kind.raised);
    }
}
