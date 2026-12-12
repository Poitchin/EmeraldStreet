package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Notice;
import com.github.poitchin.emeraldstreet.network.NewsText;
import com.github.poitchin.emeraldstreet.network.TerminalNotice;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * Notices, one at a time in the strip at the foot of the Terminal's screen, which every page leaves free for the status line, so a notice
 * never covers anything. Ones that came while the Terminal was closed wait until it's next opened: a company's come once a day, when its
 * owner is seldom looking. The answer to a request goes first: a notice waits under it. Urgent notices go ahead of the others. The Inbox
 * has them all, so opening it puts the rest away.
 */
final class NoticeStrip {
    /** This player's, for as long as they're connected, whether or not the Terminal is open. */
    static final NoticeStrip INSTANCE = new NoticeStrip();
    static final int TICKS = 140;
    static final int URGENT_TICKS = 220;
    /** More than this many waiting would still be turning up long after they were news: older ones are left to the Inbox. */
    static final int MAX_WAITING = 5;
    private static final int FADE_TICKS = 20;
    private static final int SLIDE_TICKS = 5;
    private static final int ICON = 16;

    private final List<TerminalNotice> waiting = new ArrayList<>();
    private @Nullable TerminalNotice shown;
    /** How long the one shown has been on screen. */
    private int ticks;
    /** Whether the last tick held time still for the notice, so rendering stays steady instead of jittering with partial ticks. */
    private boolean held;

    /** A notice arrived: an urgent one waits behind other urgent ones only, and takes the place of one on screen that isn't. */
    void add(TerminalNotice notice) {
        int at = waiting.size();
        if (notice.urgent()) {
            at = 0;
            while (at < waiting.size() && waiting.get(at).urgent()) {
                at++;
            }
            if (shown != null && !shown.urgent()) {
                shown = null;
            }
        }
        waiting.add(at, notice);
        if (waiting.size() > MAX_WAITING) {
            // The oldest that isn't urgent, or the oldest of all if every one is.
            int oldest = 0;
            while (oldest < waiting.size() && waiting.get(oldest).urgent()) {
                oldest++;
            }
            waiting.remove(oldest == waiting.size() ? 0 : oldest);
        }
    }

    /**
     * One tick of the screen.
     *
     * @param held whether time stands still for the notice: an answer is on the line instead, or the mouse is on it
     * @return whether another notice has just come up
     */
    boolean tick(boolean held) {
        this.held = held;
        if (held) {
            return false;
        }
        if (shown != null && ++ticks >= (shown.urgent() ? URGENT_TICKS : TICKS)) {
            shown = null;
        }
        if (shown != null || waiting.isEmpty()) {
            return false;
        }
        shown = waiting.removeFirst();
        ticks = 0;
        return true;
    }

    @Nullable TerminalNotice shown() {
        return shown;
    }

    /** Puts away the one on screen, as clicking it or closing the Terminal does. */
    void dismiss() {
        shown = null;
        held = false;
    }

    /** Puts away the one on screen and those waiting. */
    void clear() {
        shown = null;
        held = false;
        waiting.clear();
    }

    /** Drops any notice on screen or waiting that the Notices setting now leaves out. */
    void keep(String choice) {
        if (shown != null && !ClientPrefs.showsNotice(choice, shown.urgent())) {
            shown = null;
            held = false;
        }
        waiting.removeIf(notice -> !ClientPrefs.showsNotice(choice, notice.urgent()));
    }

    /** How solid the notice is: it fades out over its last second. */
    float opacity(float partialTick) {
        float step = held ? 0 : partialTick;
        return shown == null ? 0 : Math.clamp(((shown.urgent() ? URGENT_TICKS : TICKS) - ticks - step) / FADE_TICKS, 0, 1);
    }

    /** Whether the point is on the strip of a panel here, notice or not. */
    static boolean contains(int left, int top, double x, double y) {
        return x >= left + PADDING && x < left + panelWidth() - PADDING && y >= top + pageBottom() && y < top + panelHeight() - BEZEL_OUTSIDE;
    }

    void extract(GuiGraphicsExtractor graphics, Font font, int left, int top, int mouseX, int mouseY, float partialTick) {
        float opacity = opacity(partialTick);
        // Text this faint would be drawn solid, so it stops a little before nothing.
        if (shown == null || opacity < 0.05F) {
            return;
        }
        int x = left + PADDING;
        int right = left + panelWidth() - PADDING;
        int rule = top + pageBottom();
        graphics.horizontalLine(x, right - 1, rule, faded(gridColor(), opacity));
        // It slides up from behind the case.
        graphics.enableScissor(x, rule + 1, right, top + panelHeight() - BEZEL_OUTSIDE);
        float step = held ? 0 : partialTick;
        int slide = Math.round(STATUS_HEIGHT * Math.max(0, 1 - (ticks + step) / SLIDE_TICKS));
        int y = rule + STATUS_TEXT + slide;
        boolean hot = contains(left, top, mouseX, mouseY);
        if (hot) {
            blit(graphics, "row_hover", x, rule + 1, right - x, STATUS_HEIGHT - BEZEL_OUTSIDE - 1, opacity);
        }
        blit(graphics, "icon/" + icon(shown.key()), x + 1, y, ICON, ICON, opacity);
        int textX = x + ICON + 5;
        if (shown.urgent()) {
            // The lamp or seal that counts what waits on the desktop, with an exclamation mark on it, so it doesn't rest on the colour.
            blit(graphics, "urgent", textX - 2, y + 2, BADGE_SIZE, BADGE_SIZE, opacity);
            textX += BADGE_SIZE + 2;
        }
        int textRight = right - 2;
        if (!waiting.isEmpty()) {
            Component more = Component.literal("+" + waiting.size());
            textRight -= font.width(more) + 4;
            graphics.text(font, more, textRight + 4, statusLineY(rule, 1) + slide, faded(hot ? textColor() : mutedColor(), opacity), theme().shadow());
        }
        Component text = NewsText.notice(shown.key(), shown.args());
        int color = faded(shown.urgent() && !hot ? costColor() : textColor(), opacity);
        List<FormattedCharSequence> lines = lines(font, text, textRight - textX);
        int lineY = statusLineY(rule, lines.size()) + slide;
        for (FormattedCharSequence line : lines) {
            graphics.text(font, line, textX, lineY, color, theme().shadow());
            lineY += font.lineHeight;
        }
        graphics.disableScissor();
        speak(shown.urgent() ? Component.translatable("emeraldstreet.narration.urgent", text) : text);
    }

    /** At most two lines, the second ending in an ellipsis if there's more, which the Inbox has. */
    private static List<FormattedCharSequence> lines(Font font, Component text, int width) {
        List<FormattedCharSequence> lines = font.split(text, width);
        if (lines.size() <= 2) {
            return lines;
        }
        // Narrower by the ellipsis, so that it fits after whatever the second line holds.
        List<FormattedCharSequence> narrow = font.split(text, Math.max(1, width - font.width("…")));
        return List.of(narrow.get(0), FormattedCharSequence.composite(narrow.get(1), Component.literal("…").getVisualOrderText()));
    }

    /** The desktop icon of what a notice is about. */
    private static String icon(String key) {
        return switch (Notice.kind(key)) {
            case "company" -> "firm";
            case "ministry" -> "ministry";
            default -> "market";
        };
    }
}
