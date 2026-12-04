package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.content.CertificateItem;
import com.github.poitchin.emeraldstreet.market.Keepsake;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * A share certificate or a founder's certificate in three dimensions, for {@link CertificateScreen}: a sheet of engraved paper held up
 * and turned ({@link HeldUp}), its bottom corner curling off the flat, with the light catching only its metal, the share certificate's
 * foil seal or the founder's brass border. The front certifies the holding as it was printed; the back is the assignment form
 * certificates carry, which here transfers nothing. Every word is the reader's language, and every figure is the keepsake's.
 *
 * <p>Registered by each loader as {@link ClubCardRenderer} is. The faces are {@code textures/certificate/}; keep the layout constants
 * below in sync with the sheet textures.
 */
public final class CertificateRenderer extends PictureInPictureRenderer<CertificateRenderer.State> {
    /** The sheet in its own pixels, 96 by 64, laid landscape. In the model it's two units wide, centred on the origin. */
    private static final float WIDTH = 96.0F;
    private static final float HEIGHT = 64.0F;
    private static final float PIXEL = 2.0F / WIDTH;
    private static final float HALF_HEIGHT = HEIGHT / WIDTH;
    private static final float HALF_THICKNESS = 0.1F * PIXEL;
    private static final float LIFT = 0.002F;
    /** The mesh each face is drawn on, fine enough for the curl, and the sheen on the same, so the two lie together. */
    private static final int COLUMNS = 24;
    private static final int ROWS = 16;
    /** How far the front's bottom right corner curls toward the front, in model units, and how far in from the corner it starts. */
    private static final float CURL = 0.09F;
    private static final float CURL_REACH = 0.38F;
    private static final HeldUp.Bend BEND = HeldUp.cornerCurl(1.0F, -HALF_HEIGHT, CURL, CURL_REACH);

    /** The front's places (SHEET_BOXES, SHEET_BOX, SHEET_SIGNATURE): the ticker's and the shares' boxes, and the signature line. */
    private static final float TICKER_BOX = 12.0F;
    private static final float SHARES_BOX = 66.0F;
    private static final float BOX_TOP = 18.0F;
    private static final float BOX_WIDTH = 18.0F;
    private static final float SIGNATURE_MIDDLE = 72.0F;
    private static final float SIGNATURE_ROW = 52.0F;
    /** The back's ruled lines (SHEET_BACK_LINES): where each starts, and their row. */
    private static final float DATED_LEFT = 12.0F;
    private static final float SIGNED_LEFT = 56.0F;
    private static final float BACK_LINE_ROW = 46.0F;
    /** Where the edge is cut: a pixel of the sheet's darker cut edge. */
    private static final float EDGE_U = 0.5F / WIDTH;
    private static final float EDGE_V = 0.5F / HEIGHT;
    private static final HeldUp.Sheet SHEET = new HeldUp.Sheet(HALF_HEIGHT, HALF_THICKNESS, BEND, COLUMNS, ROWS, EDGE_U, EDGE_V);

    private static final int INK = 0xFF1F1C17;
    private static final int GREY = 0xFF5A5449;
    private static final int SIGNATURE_INK = 0xFF243A6B;

    /** The two kinds of sheet: their faces, where they're metal, the colour that metal shines and the colour they're engraved in. */
    public enum Kind {
        SHARES("share", 0xE6FFEE, 0xFF17683A, "emeraldstreet.certificate.sheet.shares"),
        FOUNDER("founder", 0xFFF6DC, 0xFF7C561B, "emeraldstreet.certificate.sheet.founder");

        final Identifier front;
        final Identifier back;
        final Identifier foil;
        final Identifier backFoil;
        final int shine;
        final int engraving;
        final String heading;

        Kind(String name, int shine, int engraving, String heading) {
            this.front = Constants.id("textures/certificate/" + name + "_front.png");
            this.back = Constants.id("textures/certificate/" + name + "_back.png");
            this.foil = Constants.id("textures/certificate/" + name + "_foil.png");
            this.backFoil = Constants.id("textures/certificate/" + name + "_back_foil.png");
            this.shine = shine;
            this.engraving = engraving;
            this.heading = heading;
        }
    }

    /**
     * What to draw this frame. {@code scale} is half the sheet's width on screen in GUI pixels; the picture is square, wide enough for
     * the sheet turned any way and the perspective's swell.
     *
     * @param keepsake what the certificate certifies, or null for a blank one
     * @param yaw      degrees turned about the upright, 0 showing the front and 180 the back
     * @param pitch    degrees tipped about the level, the top coming toward the reader when positive
     */
    public record State(Kind kind, @Nullable Keepsake keepsake, float yaw, float pitch, int x0, int y0, int x1, int y1, float scale,
                        @Nullable ScreenRectangle scissorArea, @Nullable ScreenRectangle bounds) implements PictureInPictureRenderState {
        public State(Kind kind, @Nullable Keepsake keepsake, float yaw, float pitch, int x0, int y0, int x1, int y1, float scale) {
            this(kind, keepsake, yaw, pitch, x0, y0, x1, y1, scale, null, PictureInPictureRenderState.getBounds(x0, y0, x1, y1, null));
        }
    }

    /**
     * How far from the sheet's middle a corner can reach on screen, in the sheet's widths, at the worst turn: its corners are 0.60 of
     * a width out, and the perspective makes a near one larger, as for the club card ({@link ClubCardRenderer#REACH}).
     */
    static final float REACH = 0.64F;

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
        return "certificate";
    }

    @Override
    protected void renderToTexture(State state, PoseStack pose, SubmitNodeCollector collector) {
        HeldUp.look(state, pose, state.scale(), state.yaw(), state.pitch());
        Kind kind = state.kind();
        collector.submitCustomGeometry(pose, RenderTypes.entityCutout(kind.front), (last, vertices) -> {
            SHEET.face(last, vertices, 1);
            SHEET.edges(last, vertices, true);
        });
        collector.submitCustomGeometry(pose, RenderTypes.entityCutout(kind.back), (last, vertices) -> SHEET.face(last, vertices, -1));

        Font font = Minecraft.getInstance().font;
        pose.pushPose();
        // The front in the sheet's pixels: its top left at the origin, going right and down.
        pose.translate(-1.0F, HALF_HEIGHT, HALF_THICKNESS + 2 * LIFT);
        pose.scale(PIXEL, -PIXEL, PIXEL);
        front(collector, pose, font, kind, state.keepsake());
        pose.popPose();

        pose.pushPose();
        // The back in its own pixels, turned to face the other way.
        pose.translate(0.0F, 0.0F, -HALF_THICKNESS - 2 * LIFT);
        pose.rotate(Axis.YP.rotationDegrees(180.0F));
        pose.translate(-1.0F, HALF_HEIGHT, 0.0F);
        pose.scale(PIXEL, -PIXEL, PIXEL);
        back(collector, pose, font, kind);
        pose.popPose();

        // Last, the light on the metal: the mask in each foil texture says where.
        collector.submitCustomGeometry(pose, RenderTypes.entityTranslucentEmissive(kind.foil), (last, vertices) ->
                HeldUp.sheen(last, vertices, state.yaw(), state.pitch(), HALF_HEIGHT, HALF_THICKNESS + 3 * LIFT, 1, kind.shine, 1.3F,
                        BEND, COLUMNS, ROWS));
        collector.submitCustomGeometry(pose, RenderTypes.entityTranslucentEmissive(kind.backFoil), (last, vertices) ->
                HeldUp.sheen(last, vertices, state.yaw() - 180.0F, state.pitch(), HALF_HEIGHT, -HALF_THICKNESS - 3 * LIFT, -1, kind.shine,
                        1.3F, BEND, COLUMNS, ROWS));
    }

    /** What the front says: what it certifies, who holds it, the company, the day, and the registrar's hand. A blank one says so. */
    private static void front(SubmitNodeCollector collector, PoseStack pose, Font font, Kind kind, @Nullable Keepsake keepsake) {
        float middle = WIDTH / 2.0F;
        HeldUp.centred(collector, pose, font, line(Component.translatable(kind.heading)), middle, 10.5F, 70.0F, 0.5F, kind.engraving);
        label(collector, pose, font, "emeraldstreet.certificate.sheet.ticker", TICKER_BOX);
        label(collector, pose, font, "emeraldstreet.certificate.sheet.count", SHARES_BOX);
        if (keepsake == null) {
            HeldUp.centred(collector, pose, font, line(Component.translatable("emeraldstreet.certificate.blank")), middle, 33.0F, 70.0F,
                    0.3F, GREY);
            return;
        }
        boxed(collector, pose, font, keepsake.ticker(), TICKER_BOX, kind.engraving);
        boxed(collector, pose, font, Long.toString(keepsake.shares()), SHARES_BOX, kind.engraving);
        Component holder = keepsake.holder().isEmpty() ? Component.translatable("emeraldstreet.rankings.anonymous")
                : Component.literal(keepsake.holder());
        HeldUp.centred(collector, pose, font, line(Component.translatable("emeraldstreet.certificate.sheet.certifies")), middle, 21.5F,
                32.0F, 0.3F, GREY);
        HeldUp.centred(collector, pose, font, holder.copy().withStyle(Style.EMPTY.withItalic(true)).getVisualOrderText(), middle, 27.0F,
                70.0F, 0.65F, INK);
        Component holds = keepsake.kind() == Keepsake.Kind.FOUNDER
                ? Component.translatable("emeraldstreet.certificate.sheet.founded", keepsake.shares())
                : Component.translatable("emeraldstreet.certificate.sheet.holds", keepsake.shares());
        HeldUp.centred(collector, pose, font, line(holds), middle, 34.5F, 72.0F, 0.3F, GREY);
        HeldUp.centred(collector, pose, font, HeldUp.plain(CertificateItem.company(keepsake).getString().toUpperCase(Locale.ROOT)), middle, 38.5F, 52.0F, 0.55F,
                kind.engraving);
        HeldUp.centred(collector, pose, font, line(Component.translatable("emeraldstreet.certificate.sheet.dated", keepsake.date())),
                middle, 46.0F, 24.0F, 0.3F, GREY);
        FormattedCharSequence signature = Component.translatable("emeraldstreet.certificate.sheet.signature")
                .withStyle(Style.EMPTY.withItalic(true)).getVisualOrderText();
        float size = HeldUp.fit(font, signature, 24.0F, 0.42F);
        HeldUp.centred(collector, pose, font, signature, SIGNATURE_MIDDLE, SIGNATURE_ROW - font.lineHeight * size - 0.4F, 24.0F, 0.42F,
                SIGNATURE_INK);
        HeldUp.centred(collector, pose, font, line(Component.translatable("emeraldstreet.certificate.sheet.registrar")), SIGNATURE_MIDDLE,
                SIGNATURE_ROW + 1.4F, 24.0F, 0.22F, GREY);
    }

    /** What the back says: the assignment form, its two ruled lines, and that none of it does anything. */
    private static void back(SubmitNodeCollector collector, PoseStack pose, Font font, Kind kind) {
        HeldUp.centred(collector, pose, font, line(Component.translatable("emeraldstreet.certificate.back.heading")), WIDTH / 2.0F, 9.5F,
                60.0F, 0.45F, kind.engraving);
        paragraph(collector, pose, font, Component.translatable("emeraldstreet.certificate.back.form"), 17.0F, 40.0F, 0.3F, INK, false);
        HeldUp.text(collector, pose, font, line(Component.translatable("emeraldstreet.certificate.back.dated")), DATED_LEFT,
                BACK_LINE_ROW + 1.4F, 0.0F, 0.22F, GREY);
        HeldUp.text(collector, pose, font, line(Component.translatable("emeraldstreet.certificate.back.signed")), SIGNED_LEFT,
                BACK_LINE_ROW + 1.4F, 0.0F, 0.22F, GREY);
        paragraph(collector, pose, font, Component.translatable("emeraldstreet.certificate.back.notice"), 51.0F, 58.5F, 0.22F, GREY, true);
    }

    /** A box's label, small along its top. */
    private static void label(SubmitNodeCollector collector, PoseStack pose, Font font, String key, float left) {
        HeldUp.centred(collector, pose, font, line(Component.translatable(key)), left + BOX_WIDTH / 2.0F, BOX_TOP + 1.5F, BOX_WIDTH - 3.0F,
                0.2F, GREY);
    }

    /** What a box holds, under its label. */
    private static void boxed(SubmitNodeCollector collector, PoseStack pose, Font font, String text, float left, int colour) {
        HeldUp.centred(collector, pose, font, HeldUp.plain(text), left + BOX_WIDTH / 2.0F, BOX_TOP + 4.0F, BOX_WIDTH - 3.0F, 0.42F, colour);
    }

    /** Text wrapped across the sheet inside its border, from {@code top} until it reaches {@code bottom}, where the rest is left off. */
    private static void paragraph(SubmitNodeCollector collector, PoseStack pose, Font font, Component text, float top, float bottom,
                                  float size, int colour, boolean italic) {
        Component styled = italic ? text.copy().withStyle(Style.EMPTY.withItalic(true)) : text;
        List<FormattedCharSequence> lines = font.split(styled, (int) ((WIDTH - 24.0F) / size));
        float y = top;
        for (FormattedCharSequence wrapped : lines) {
            if (y + font.lineHeight * size > bottom) {
                break;
            }
            HeldUp.text(collector, pose, font, wrapped, 12.0F, y, 0.0F, size, colour);
            y += font.lineHeight * size;
        }
    }

    private static FormattedCharSequence line(Component text) {
        return text.getVisualOrderText();
    }
}
