package com.github.poitchin.emeraldstreet.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * Something held up to look at, as a card game shows a rare card: drawn in three dimensions by a picture-in-picture renderer, leaning a
 * little toward the pointer so the light runs over it, turned by dragging it and over to its back by a click or the space bar. Let go,
 * it settles back to whichever face is toward the reader. The club card ({@link ClubCardScreen}) and the certificates
 * ({@link CertificateScreen}) are held up this way; each shows only what the item itself carries and asks the server nothing.
 */
public abstract class HeldUpScreen extends Screen {
    /** How far it leans toward the pointer at the screen's edge, in degrees. */
    private static final float LEAN_YAW = 16.0F;
    private static final float LEAN_PITCH = 11.0F;
    /** Degrees turned per GUI pixel dragged, as a share of its width: dragging across the whole width turns it half over. */
    private static final float TURN_PER_WIDTH = 180.0F;
    private static final float MOST_PITCH = 70.0F;
    /** How quickly it settles, per second: higher is snappier. */
    private static final float SETTLE = 9.0F;
    /** A press that moves less than this many GUI pixels before it's let go is a click, which turns it over. */
    private static final double CLICK_SLOP = 3.0;
    private static final int HINT_COLOUR = 0xFFD8D2BE;
    private static final int HINT_ROOM = 16;

    private float yaw;
    private float pitch;
    /** The face toward the reader when it's let go: a multiple of 180, odd for the back. */
    private float restYaw;
    private boolean dragging;
    private double dragged;
    private long lastFrame;

    protected HeldUpScreen(Component title) {
        super(title);
        // Brought up from the hand at a slant, so it swings round to the reader as it opens.
        this.yaw = -35.0F;
        this.pitch = 20.0F;
    }

    /**
     * How far from its middle a corner can reach on screen, in its widths, at the worst turn: its half diagonal, made larger by the
     * perspective when that corner is brought nearer. The screen keeps that much room so no corner leaves it.
     */
    protected abstract float reach();

    /**
     * Adds this frame's picture: the square from (x0, y0) to (x1, y1) on screen, {@code width} GUI pixels to the thing's whole width,
     * turned {@code yaw} and tipped {@code pitch} degrees.
     */
    protected abstract void picture(int x0, int y0, int x1, int y1, float width, float yaw, float pitch);

    /** Whether the back is the face toward the reader, once it settles. */
    public boolean showingBack() {
        return Math.floorMod(Math.round(restYaw / 180.0F), 2) == 1;
    }

    /** Turns it over, the way it was turning, or to the right. */
    public void turnOver() {
        restYaw = Math.round(yaw / 180.0F) * 180.0F + 180.0F;
        scheduleNarration();
    }

    /** Half the screen's width, or less on a short screen, so the corners stay on screen and off the hint however it's turned. */
    private float thingWidth() {
        return Math.min(width * 0.5F, (height - 2 * HINT_ROOM) / (2 * reach()));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            dragging = true;
            dragged = 0;
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!dragging) {
            return super.mouseDragged(event, dx, dy);
        }
        dragged += Math.abs(dx) + Math.abs(dy);
        float perPixel = TURN_PER_WIDTH / Math.max(1.0F, thingWidth());
        yaw += (float) dx * perPixel;
        pitch = Mth.clamp(pitch + (float) dy * perPixel, -MOST_PITCH, MOST_PITCH);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (!dragging || event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return super.mouseReleased(event);
        }
        dragging = false;
        if (dragged < CLICK_SLOP) {
            turnOver();
        } else {
            restYaw = Math.round(yaw / 180.0F) * 180.0F;
        }
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_SPACE) {
            turnOver();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        float size = thingWidth();
        int middleX = width / 2;
        int middleY = (height - HINT_ROOM) / 2;
        settle(mouseX - middleX, mouseY - middleY);
        int side = Math.round(size * HeldUp.PICTURE_PER_REACH * reach());
        int x0 = middleX - side / 2;
        int y0 = middleY - side / 2;
        picture(x0, y0, x0 + side, y0 + side, size, yaw, pitch);
        graphics.centeredText(font, Component.translatable("emeraldstreet.held_up.hint"), middleX, height - HINT_ROOM + 4, HINT_COLOUR);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    /**
     * Moves it toward where it rests, leaning toward the pointer: as far as it would go in this frame's time, so it settles at the same
     * speed at any frame rate. While it's dragged, it stays where the drag put it.
     */
    private void settle(int fromMiddleX, int fromMiddleY) {
        long now = System.nanoTime();
        float seconds = lastFrame == 0 ? 0.0F : Math.min(0.1F, (now - lastFrame) / 1.0E9F);
        lastFrame = now;
        if (dragging) {
            return;
        }
        float leanYaw = LEAN_YAW * Mth.clamp(fromMiddleX / (width / 2.0F), -1.0F, 1.0F);
        float leanPitch = LEAN_PITCH * Mth.clamp(fromMiddleY / (height / 2.0F), -1.0F, 1.0F);
        float step = 1.0F - (float) Math.exp(-SETTLE * seconds);
        yaw += (restYaw + leanYaw - yaw) * step;
        pitch += (leanPitch - pitch) * step;
    }
}
