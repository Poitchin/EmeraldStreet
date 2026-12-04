package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.content.Purchase;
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

/**
 * The deed to a Nether estate in three dimensions, for {@link DeedScreen}: a tall sheet of parchment held up and turned
 * ({@link HeldUp}), its top cut in waves as an indenture's was and its top corner curling off the flat, with the light catching only the
 * wax of its seal. The front conveys the estate to its buyer, with a surveyor's plan and the coordinates blacked out; the back is the
 * docket a folded deed is labelled by. Every word is the reader's language, and only the buyer and the edition are the item's.
 *
 * <p>Registered by each loader as {@link ClubCardRenderer} is. The faces are {@code textures/deed/}; keep the layout constants below in
 * sync with those textures.
 */
public final class DeedRenderer extends PictureInPictureRenderer<DeedRenderer.State> {
    private static final Identifier FRONT = Constants.id("textures/deed/estate_front.png");
    private static final Identifier BACK = Constants.id("textures/deed/estate_back.png");
    private static final Identifier FOIL = Constants.id("textures/deed/estate_foil.png");

    /** The sheet in its own pixels, 64 by 88, upright. In the model it's two units wide, centred on the origin. */
    private static final float WIDTH = 64.0F;
    private static final float HEIGHT = 88.0F;
    private static final float PIXEL = 2.0F / WIDTH;
    private static final float HALF_HEIGHT = HEIGHT / WIDTH;
    private static final float LIFT = 0.002F;
    /** How far the top right corner curls toward the front, in model units, and how far in from the corner it starts. */
    private static final float CURL = 0.1F;
    private static final float CURL_REACH = 0.4F;
    private static final int COLUMNS = 16;
    private static final int ROWS = 22;
    private static final HeldUp.Sheet SHEET = new HeldUp.Sheet(HALF_HEIGHT, 0.1F * PIXEL,
            HeldUp.cornerCurl(1.0F, HALF_HEIGHT, CURL, CURL_REACH), COLUMNS, ROWS, 0.5F / WIDTH, (HEIGHT - 0.5F) / HEIGHT);

    /** The front's places: inside the border, the plan's foot, the blacked-out coordinates (DEED_BARS) and the signature (DEED_SIGNATURE). */
    private static final float LEFT = 9.0F;
    private static final float ROOM = 46.0F;
    private static final float MIDDLE = WIDTH / 2.0F;
    private static final float PLAN_FOOT = 59.0F;
    private static final float BARS_ROW = 66.0F;
    private static final float[] BARS = {23.0F, 36.0F, 49.0F};
    private static final float SIGNATURE_MIDDLE = 23.0F;
    private static final float SIGNATURE_ROW = 80.0F;
    /** The back's docket rules (DEED_DOCKET): the purchaser's and the edition's. */
    private static final float PURCHASER_ROW = 41.0F;
    private static final float EDITION_ROW = 50.0F;

    private static final int INK = 0xFF2A1D12;
    private static final int BROWN = 0xFF4A3322;
    private static final int FADED = 0xFF7A6446;
    private static final int GILT = 0xFF8A6220;
    private static final int SIGNATURE_INK = 0xFF243A6B;
    private static final int WAX_SHINE = 0xFFD8C8;

    /**
     * What to draw this frame. {@code scale} is half the sheet's width on screen in GUI pixels; the picture is square, wide enough for
     * the sheet turned any way and the perspective's swell.
     *
     * @param owner who bought it, and which of the edition it is, or null for one nobody bought
     * @param yaw   degrees turned about the upright, 0 showing the front and 180 the back
     * @param pitch degrees tipped about the level, the top coming toward the reader when positive
     */
    public record State(@Nullable Purchase owner, float yaw, float pitch, int x0, int y0, int x1, int y1, float scale,
                        @Nullable ScreenRectangle scissorArea, @Nullable ScreenRectangle bounds) implements PictureInPictureRenderState {
        public State(@Nullable Purchase owner, float yaw, float pitch, int x0, int y0, int x1, int y1, float scale) {
            this(owner, yaw, pitch, x0, y0, x1, y1, scale, null, PictureInPictureRenderState.getBounds(x0, y0, x1, y1, null));
        }
    }

    /**
     * How far from the sheet's middle a corner can reach on screen, in the sheet's widths, at the worst turn: its corners are 0.85 of
     * a width out, and the perspective makes a near one larger, as for the club card ({@link ClubCardRenderer#REACH}).
     */
    static final float REACH = 0.9F;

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
        return "estate deed";
    }

    @Override
    protected void renderToTexture(State state, PoseStack pose, SubmitNodeCollector collector) {
        HeldUp.look(state, pose, state.scale(), state.yaw(), state.pitch());
        collector.submitCustomGeometry(pose, RenderTypes.entityCutout(FRONT), (last, vertices) -> {
            SHEET.face(last, vertices, 1);
            SHEET.edges(last, vertices, false);
        });
        collector.submitCustomGeometry(pose, RenderTypes.entityCutout(BACK), (last, vertices) -> SHEET.face(last, vertices, -1));

        Font font = Minecraft.getInstance().font;
        pose.pushPose();
        // The front in the sheet's pixels: its top left at the origin, going right and down.
        pose.translate(-1.0F, HALF_HEIGHT, SHEET.halfThickness() + 2 * LIFT);
        pose.scale(PIXEL, -PIXEL, PIXEL);
        front(collector, pose, font, state.owner());
        pose.popPose();

        pose.pushPose();
        // The back in its own pixels, turned to face the other way.
        pose.translate(0.0F, 0.0F, -SHEET.halfThickness() - 2 * LIFT);
        pose.rotate(Axis.YP.rotationDegrees(180.0F));
        pose.translate(-1.0F, HALF_HEIGHT, 0.0F);
        pose.scale(PIXEL, -PIXEL, PIXEL);
        back(collector, pose, font, state.owner());
        pose.popPose();

        // Last, the light on the seal's wax, the only thing on it that shines.
        collector.submitCustomGeometry(pose, RenderTypes.entityTranslucentEmissive(FOIL), (last, vertices) ->
                HeldUp.sheen(last, vertices, state.yaw(), state.pitch(), HALF_HEIGHT, SHEET.halfThickness() + 3 * LIFT, 1, WAX_SHINE, 0.4F,
                        SHEET.bend(), COLUMNS, ROWS));
    }

    /** What the front says: the conveyance to its owner, the plan's caption, where the estate isn't, its number and the registrar's hand. */
    private static void front(SubmitNodeCollector collector, PoseStack pose, Font font, @Nullable Purchase owner) {
        HeldUp.centred(collector, pose, font, line("emeraldstreet.deed.heading"), MIDDLE, 9.5F, ROOM, 0.55F, BROWN);
        HeldUp.centred(collector, pose, font, line("emeraldstreet.deed.estate"), MIDDLE, 15.0F, ROOM, 0.28F, FADED);
        HeldUp.centred(collector, pose, font, line("emeraldstreet.deed.know"), MIDDLE, 19.5F, ROOM, 0.26F, FADED);
        FormattedCharSequence name = owner == null ? HeldUp.plain("____________")
                : Component.literal(owner.name()).withStyle(Style.EMPTY.withItalic(true)).getVisualOrderText();
        HeldUp.centred(collector, pose, font, name, MIDDLE, 22.5F, ROOM, 0.55F, INK);
        paragraph(collector, pose, font, Component.translatable("emeraldstreet.deed.terms"), 30.0F, 36.6F, 0.24F, INK, false);
        HeldUp.centred(collector, pose, font, Component.translatable("emeraldstreet.deed.plan").withStyle(Style.EMPTY.withItalic(true))
                .getVisualOrderText(), MIDDLE, PLAN_FOOT + 1.0F, ROOM, 0.2F, FADED);
        HeldUp.text(collector, pose, font, line("emeraldstreet.deed.situated"), LEFT, 62.5F, 0.0F, 0.24F, INK);
        String[] axes = {"X", "Y", "Z"};
        for (int i = 0; i < BARS.length; i++) {
            HeldUp.text(collector, pose, font, HeldUp.plain(axes[i]), BARS[i] - 3.5F, BARS_ROW - 0.6F, 0.0F, 0.3F, INK);
        }
        if (owner != null && owner.number() > 0) {
            HeldUp.centred(collector, pose, font, Component.translatable("emeraldstreet.luxury.numbered", owner.number(), owner.of())
                    .getVisualOrderText(), 25.0F, 71.0F, 32.0F, 0.26F, GILT);
        }
        FormattedCharSequence signature = Component.translatable("emeraldstreet.certificate.sheet.signature")
                .withStyle(Style.EMPTY.withItalic(true)).getVisualOrderText();
        float size = HeldUp.fit(font, signature, 24.0F, 0.4F);
        HeldUp.centred(collector, pose, font, signature, SIGNATURE_MIDDLE, SIGNATURE_ROW - font.lineHeight * size - 0.4F, 24.0F, 0.4F,
                SIGNATURE_INK);
        HeldUp.centred(collector, pose, font, line("emeraldstreet.deed.registrar"), SIGNATURE_MIDDLE,
                SIGNATURE_ROW + 1.4F, 28.0F, 0.2F, FADED);
    }

    /** What the back says: the docket, naming the deed, its purchaser and its number, and the small print under it. */
    private static void back(SubmitNodeCollector collector, PoseStack pose, Font font, @Nullable Purchase owner) {
        HeldUp.centred(collector, pose, font, line("emeraldstreet.deed.heading"), MIDDLE, 31.0F, 40.0F, 0.4F, BROWN);
        HeldUp.centred(collector, pose, font, line("emeraldstreet.deed.docket"), MIDDLE, 35.5F, 40.0F, 0.24F, FADED);
        if (owner != null) {
            FormattedCharSequence name = Component.literal(owner.name()).withStyle(Style.EMPTY.withItalic(true)).getVisualOrderText();
            float size = HeldUp.fit(font, name, 24.0F, 0.34F);
            HeldUp.centred(collector, pose, font, name, MIDDLE, PURCHASER_ROW - font.lineHeight * size + 0.4F, 24.0F, 0.34F, INK);
            if (owner.number() > 0) {
                HeldUp.centred(collector, pose, font, Component.translatable("emeraldstreet.luxury.numbered", owner.number(), owner.of())
                        .getVisualOrderText(), MIDDLE, EDITION_ROW - 2.6F, 26.0F, 0.24F, INK);
            }
        }
        HeldUp.centred(collector, pose, font, line("emeraldstreet.deed.purchaser"), MIDDLE, PURCHASER_ROW + 1.4F,
                24.0F, 0.2F, FADED);
        HeldUp.centred(collector, pose, font, line("emeraldstreet.deed.edition"), MIDDLE, EDITION_ROW + 1.4F,
                24.0F, 0.2F, FADED);
        paragraph(collector, pose, font, Component.translatable("item.emeraldstreet.estate_deed.fine_print"), 64.0F, 84.0F, 0.22F, FADED,
                true);
    }

    /** Text wrapped across the sheet inside its border, from {@code top} until it reaches {@code bottom}, where the rest is left off. */
    private static void paragraph(SubmitNodeCollector collector, PoseStack pose, Font font, Component text, float top, float bottom,
                                  float size, int colour, boolean italic) {
        Component styled = italic ? text.copy().withStyle(Style.EMPTY.withItalic(true)) : text;
        List<FormattedCharSequence> lines = font.split(styled, (int) (ROOM / size));
        float y = top;
        for (FormattedCharSequence wrapped : lines) {
            if (y + font.lineHeight * size > bottom) {
                break;
            }
            HeldUp.text(collector, pose, font, wrapped, LEFT, y, 0.0F, size, colour);
            y += font.lineHeight * size;
        }
    }

    private static FormattedCharSequence line(String key) {
        return Component.translatable(key).getVisualOrderText();
    }
}
