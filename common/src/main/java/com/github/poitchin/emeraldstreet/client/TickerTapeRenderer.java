package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.TickerTapeBlock;
import com.github.poitchin.emeraldstreet.content.TickerTapeBlockEntity;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.network.NewsText;
import com.github.poitchin.emeraldstreet.network.TerminalGlance;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Draws the ticker tape from the client's copy of the market at a glance. Boards side by side on one wall, facing the same way, are one
 * strip: each draws the letters whose left edge falls on it, so the text runs across the whole strip with no block drawing outside
 * itself, and a letter steps onto the strip whole at the right and off it at the left, like a real board's lamps. A board on its own is
 * a small sign that shows one company at a time. Up and down always have an arrow as well as a colour. Nothing before the first glance.
 */
public class TickerTapeRenderer implements BlockEntityRenderer<TickerTapeBlockEntity, TickerTapeRenderer.State> {
    /** A board is this many font units wide: about four letters. */
    private static final float UNITS_PER_BLOCK = 24.0F;
    private static final float SCALE = 1.0F / UNITS_PER_BLOCK;
    /** Font units a second the strip scrolls by. */
    private static final float UNITS_PER_SECOND = 16.0F;
    /** How far the text keeps from the board's ends, in font units, the frame's width. */
    private static final float END_MARGIN = 1.5F;
    /** A strip longer than this is drawn as several, so a long wall costs nothing extra to find. */
    static final int MAX_STRIP = 64;
    /** A single board shows each company this long, in ticks. */
    private static final int TICKS_PER_COMPANY = 60;
    /** The board's face: half a block high, from a quarter of the way up, two pixels off the wall. */
    private static final float FACE_TOP = 0.25F;
    private static final float FACE_HEIGHT = 0.5F;
    private static final float FACE_DEPTH = 2.0F / 16.0F;
    private static final float LIFT = 0.004F;
    private static final String GAP = "    ";

    private static final Set<TickerTapeRenderer> RENDERERS = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private final Font font;
    private @Nullable TerminalGlance laidOut;
    private String laidOutLanguage = "";
    private Line line = Line.EMPTY;
    /** Strip placements cached for the current level tick so a wall of N boards scans once in O(N) instead of O(N^2) per frame. */
    private @Nullable WeakReference<Level> cachedLevel;
    private long cachedTick = Long.MIN_VALUE;
    private final Map<BlockPos, Place> placeCache = new HashMap<>();

    public TickerTapeRenderer(BlockEntityRendererProvider.Context context) {
        this.font = context.font();
        RENDERERS.add(this);
    }

    static void clearCaches() {
        synchronized (RENDERERS) {
            RENDERERS.forEach(TickerTapeRenderer::clearCache);
        }
    }

    void clearCache() {
        cachedLevel = null;
        cachedTick = Long.MIN_VALUE;
        placeCache.clear();
        laidOut = null;
        laidOutLanguage = "";
        line = Line.EMPTY;
    }

    public static class State extends BlockEntityRenderState {
        Direction facing = Direction.NORTH;
        int index;
        int length = 1;
        float ticks;
        /** Where a board on its own starts in the list of companies, from its position, so boards side by side show different ones. */
        int firstCompany;
        @Nullable TerminalGlance glance;
    }

    /** One letter of the strip's text, at its place along the whole text. */
    record Letter(String text, float x, float width, int color) {
    }

    record Line(List<Letter> letters, float width) {
        static final Line EMPTY = new Line(List.of(), 0);
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(TickerTapeBlockEntity tape, State state, float partialTicks, Vec3 cameraPosition,
                                   ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderState.extractBase(tape, state, breakProgress);
        BlockState block = tape.getBlockState();
        state.facing = block.hasProperty(TickerTapeBlock.FACING) ? block.getValue(TickerTapeBlock.FACING) : Direction.NORTH;
        state.glance = Glance.current();
        Level level = tape.getLevel();
        state.ticks = level == null ? 0 : (level.getGameTime() % 24_000_000L) + partialTicks;
        BlockPos pos = tape.getBlockPos();
        state.firstCompany = Math.floorMod(pos.getX() * 7 + pos.getY() * 13 + pos.getZ() * 3, 1 << 16);
        Place place = placeFor(level, pos, state.facing);
        state.index = place.index();
        state.length = place.length();
    }

    private Place placeFor(@Nullable Level level, BlockPos pos, Direction facing) {
        if (level == null) {
            return new Place(0, 1);
        }
        long tick = level.getGameTime();
        Level prevLevel = cachedLevel == null ? null : cachedLevel.get();
        if (level != prevLevel || tick != cachedTick) {
            cachedLevel = new WeakReference<>(level);
            cachedTick = tick;
            placeCache.clear();
        }
        Place cached = placeCache.get(pos);
        if (cached != null) {
            return cached;
        }
        Direction right = TickerTapeBlock.along(facing);
        int left = run(level, pos, right.getOpposite(), facing);
        int rightOf = run(level, pos, right, facing);
        Place result = place(left, rightOf);
        if (left < MAX_STRIP * 4 && rightOf < MAX_STRIP * 4) {
            int total = left + 1 + rightOf;
            BlockPos start = pos.relative(right.getOpposite(), left);
            for (int i = 0; i < total; i++) {
                placeCache.put(start.relative(right, i), place(i, total - 1 - i));
            }
        } else {
            placeCache.put(pos.immutable(), result);
        }
        return result;
    }

    /** Where a board is in its strip: how far from the strip's left end, and how many boards the strip has. */
    record Place(int index, int length) {
    }

    /**
     * A board with this many like it to its left and right. A wall longer than the longest strip is cut into strips of that length, counted
     * from the left, so every board of a strip agrees on where it starts and how long it is.
     */
    static Place place(int left, int right) {
        int run = left + 1 + right;
        int strip = left / MAX_STRIP;
        return new Place(left % MAX_STRIP, Math.min(MAX_STRIP, run - strip * MAX_STRIP));
    }

    /** How many boards facing the same way follow this one in a direction along the wall. */
    private static int run(Level level, BlockPos from, Direction direction, Direction facing) {
        int count = 0;
        BlockPos.MutableBlockPos pos = from.mutable();
        while (count < MAX_STRIP * 4) {
            pos.move(direction);
            BlockState next = level.getBlockState(pos);
            if (!next.is(ModContent.tape()) || next.getValue(TickerTapeBlock.FACING) != facing) {
                break;
            }
            count++;
        }
        return count;
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        TerminalGlance glance = state.glance;
        if (glance == null || glance.ticks().isEmpty()) {
            return;
        }
        poseStack.pushPose();
        // Into the board's own frame: the reader's left at x = 0, the face's top at y = 0, the text in font units going right and down.
        poseStack.translate(0.5F, 0.5F, 0.5F);
        poseStack.rotate(Axis.YP.rotationDegrees(-state.facing.toYRot()));
        poseStack.translate(-0.5F, FACE_TOP, FACE_DEPTH - 0.5F + LIFT);
        poseStack.scale(SCALE, -SCALE, SCALE);
        if (state.length == 1) {
            submitSign(glance, state, poseStack, collector);
        } else {
            submitStrip(glance, state, poseStack, collector);
        }
        poseStack.popPose();
    }

    private void submitStrip(TerminalGlance glance, State state, PoseStack poseStack, SubmitNodeCollector collector) {
        Line text = layOut(glance);
        if (text.width() <= 0) {
            return;
        }
        float stripWidth = state.length * UNITS_PER_BLOCK;
        float period = text.width();
        float offset = (state.ticks / 20.0F * UNITS_PER_SECOND) % period;
        float from = state.index * UNITS_PER_BLOCK;
        float to = from + UNITS_PER_BLOCK;
        float y = (FACE_HEIGHT * UNITS_PER_BLOCK - font.lineHeight) / 2.0F + 1.0F;
        // The text comes in from the right and repeats, so a strip longer than the text shows it more than once.
        for (float start = stripWidth - offset - period * (float) Math.ceil(stripWidth / period); start < stripWidth; start += period) {
            for (Letter letter : text.letters()) {
                float x = start + letter.x();
                if (x < from || x >= to || x < END_MARGIN || x + letter.width() > stripWidth - END_MARGIN) {
                    continue;
                }
                draw(collector, poseStack, letter.text(), x - from, y, letter.color());
            }
        }
    }

    /**
     * A board on its own: one company at a time, starting from one of its own, its ticker above and its price with an arrow below, each
     * line shrunk to fit.
     */
    private void submitSign(TerminalGlance glance, State state, PoseStack poseStack, SubmitNodeCollector collector) {
        List<TerminalGlance.Tick> ticks = glance.ticks();
        TerminalGlance.Tick tick = ticks.get((int) ((state.ticks / TICKS_PER_COMPANY + state.firstCompany) % ticks.size()));
        float height = FACE_HEIGHT * UNITS_PER_BLOCK;
        drawFitted(collector, poseStack, tick.ticker(), height * 0.27F, WorldColors.TEXT);
        drawFitted(collector, poseStack, TerminalStyle.arrow(tick.direction()) + Money.format(tick.cents()), height * 0.73F,
                WorldColors.of(tick.direction()));
    }

    private void drawFitted(SubmitNodeCollector collector, PoseStack poseStack, String text, float middle, int color) {
        float room = UNITS_PER_BLOCK - 2 * END_MARGIN;
        float size = Math.min(0.7F, room / Math.max(1, font.width(text)));
        poseStack.pushPose();
        poseStack.translate(UNITS_PER_BLOCK / 2.0F, middle, 0);
        poseStack.scale(size, size, size);
        draw(collector, poseStack, text, -font.width(text) / 2.0F, -font.lineHeight / 2.0F + 1.0F, color);
        poseStack.popPose();
    }

    private static void draw(SubmitNodeCollector collector, PoseStack poseStack, String text, float x, float y, int color) {
        collector.submitText(poseStack, x, y, FormattedCharSequence.forward(text, net.minecraft.network.chat.Style.EMPTY), false,
                Font.DisplayMode.POLYGON_OFFSET, WorldColors.FULL_BRIGHT, color, 0, 0);
    }

    /** The strip's whole text for this glance, letter by letter: each ticker, its price with an arrow, then the latest headline. */
    private Line layOut(TerminalGlance glance) {
        String language = Minecraft.getInstance().getLanguageManager().getSelected();
        if (glance == laidOut && language.equals(laidOutLanguage)) {
            return line;
        }
        List<Letter> letters = new ArrayList<>();
        float[] x = {0};
        for (TerminalGlance.Tick tick : glance.ticks()) {
            add(letters, x, tick.ticker() + " ", WorldColors.TEXT);
            add(letters, x, TerminalStyle.arrow(tick.direction()) + Money.format(tick.cents()) + GAP, WorldColors.of(tick.direction()));
        }
        TerminalGlance.Latest latest = glance.latest();
        if (!latest.isNone()) {
            Component headline = NewsText.of(latest.id(), latest.args(), latest.wording());
            add(letters, x, TerminalStyle.arrow(latest.direction()) + headline.getString() + GAP, WorldColors.NEWS);
        }
        laidOut = glance;
        laidOutLanguage = language;
        line = new Line(List.copyOf(letters), x[0]);
        return line;
    }

    private void add(List<Letter> letters, float[] x, String text, int color) {
        text.codePoints().forEach(codePoint -> {
            String letter = Character.toString(codePoint);
            float width = font.width(letter);
            if (codePoint != ' ' && codePoint != ' ') {
                letters.add(new Letter(letter, x[0], width, color));
            }
            x[0] += width;
        });
    }

    @Override
    public int getViewDistance() {
        return 48;
    }
}
