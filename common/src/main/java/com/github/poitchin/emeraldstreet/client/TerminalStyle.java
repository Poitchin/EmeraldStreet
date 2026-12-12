package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Market;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.network.NewsText;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.List;

/**
 * The Terminal's theme: its panel's size, and every colour, sprite and widget the apps draw with. No app names a colour or makes a vanilla
 * widget of its own. The colours come from the {@link TerminalTheme} in use, and the sprites from its folder, so switching themes changes
 * everything at once.
 */
final class TerminalStyle {
    static final int PADDING = 8;
    static final int LIST_WIDTH = 120;
    static final int CONTENT_TOP = 34;
    /** A line of text, with the gap under it. */
    static final int LINE = 10;
    /**
     * The strip at the bottom of the panel that answers and notices are shown in, which no page draws over: a rule, then two lines of text
     * with two clear pixels above them, and below their longest letters before the bezel.
     */
    static final int STATUS_HEIGHT = 25;
    /** How far below the strip's rule its text starts. */
    static final int STATUS_TEXT = 3;

    /**
     * Vertical position of text in the status strip below {@code rule}: centred when it fits on one line, and starting
     * {@link #STATUS_TEXT} below the rule when it wraps to two, so fine print, notices and answers share one baseline.
     */
    static int statusLineY(int rule, int lines) {
        return rule + STATUS_TEXT + (lines <= 1 ? 4 : 0);
    }
    /** The footer's strip under the panel, which is part of what has to fit on screen. */
    static final int FOOTER_HEIGHT = 14;

    /**
     * The panel's two sizes. The compact one fits, bezel and footer included, on the smallest screen Minecraft allows (320 by 240 at any
     * GUI scale), and the large one is used whenever the window has room for it. The pages lay themselves out from the size in use.
     */
    enum PanelSize {
        COMPACT(314, 222), LARGE(420, 250);

        final int width;
        final int height;

        PanelSize(int width, int height) {
            this.width = width;
            this.height = height;
        }

        /** Whether the panel with its bezel and footer fits a screen of this many GUI pixels. */
        boolean fits(int screenWidth, int screenHeight) {
            return width + 2 * BEZEL_OUTSIDE <= screenWidth && height + BEZEL_OUTSIDE + FOOTER_HEIGHT <= screenHeight;
        }
    }

    private static PanelSize size = PanelSize.COMPACT;

    /**
     * Picks the panel's size for a screen of this many GUI pixels, as the Settings page chose: the largest that fits, or always compact.
     * Large is only ever used where it fits. Called whenever the screen is laid out.
     */
    static void fitPanel(int screenWidth, int screenHeight) {
        size = chooseSize(ClientPrefs.panel(), screenWidth, screenHeight);
    }

    static PanelSize chooseSize(String choice, int screenWidth, int screenHeight) {
        return !choice.equals("compact") && PanelSize.LARGE.fits(screenWidth, screenHeight) ? PanelSize.LARGE : PanelSize.COMPACT;
    }

    static PanelSize panelSize() {
        return size;
    }

    static boolean large() {
        return size == PanelSize.LARGE;
    }

    static int panelWidth() {
        return size.width;
    }

    static int panelHeight() {
        return size.height;
    }

    /** The width a page has to draw in, inside the padding. */
    static int pageWidth() {
        return size.width - 2 * PADDING;
    }

    /** How far below the panel's top a page may draw, which is where the status line starts. */
    static int pageBottom() {
        return size.height - STATUS_HEIGHT;
    }
    /** The height of a scan line band, and how many ticks the bright one takes to cross the screen. */
    private static final int SCANLINE_GAP = 3;
    private static final int SWEEP_TICKS = 160;

    private TerminalStyle() {
    }

    static TerminalTheme theme() {
        return TerminalTheme.current();
    }

    static int textColor() {
        return theme().text();
    }

    static int mutedColor() {
        return theme().muted();
    }

    static int upColor() {
        return theme().up();
    }

    static int downColor() {
        return theme().down();
    }

    static int costColor() {
        return theme().cost();
    }

    static int gridColor() {
        return theme().grid();
    }

    static int crosshairColor() {
        return theme().crosshair();
    }

    /** One of the theme's sprites, by its name in the theme's folder. */
    /** A bank card's front in this design, small, as the Bank's Card tab shows it: the same in every theme, as the card is. */
    static void cardPreview(GuiGraphicsExtractor graphics, String design, int x, int y, int width, int height) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, Constants.id("card/bank_" + design), x, y, width, height);
    }

    static Identifier sprite(String name) {
        return Constants.id("terminal/" + theme().id() + "/" + name);
    }

    /**
     * The rule a row of tabs stands on, from {@code x0} to {@code x1} along the bottom of {@code tab}, drawn before the tabs so that the
     * page showing opens into the page through it. Nothing while the tabs are hidden.
     */
    static void tabRule(GuiGraphicsExtractor graphics, net.minecraft.client.gui.components.AbstractWidget tab, int x0, int x1) {
        if (tab != null && tab.visible) {
            blit(graphics, "tab_rule", x0, tab.getY() + tab.getHeight() - 1, x1 - x0, 1);
        }
    }

    static void blit(GuiGraphicsExtractor graphics, String name, int x, int y, int width, int height) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite(name), x, y, width, height);
    }

    /** A sprite drawn faded to this opacity, from 0 to 1. */
    static void blit(GuiGraphicsExtractor graphics, String name, int x, int y, int width, int height, float opacity) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite(name), x, y, width, height, faded(0xFFFFFFFF, opacity));
    }

    /** A colour at this opacity, from 0 to 1. */
    static int faded(int color, float opacity) {
        int alpha = Math.round((color >>> 24) * Math.clamp(opacity, 0, 1));
        return alpha << 24 | color & 0xFFFFFF;
    }

    /** How far the frame's bezel reaches outside the panel, so that the bezel never covers what the apps draw at its edges. */
    static final int BEZEL_OUTSIDE = 3;
    /** The frame's bezel is this thick, of which {@link #BEZEL_OUTSIDE} is outside the panel. */
    private static final int BEZEL = 6;

    /** One of a Terminal case's sprites, which are the same in every theme. */
    static Identifier caseSprite(TerminalCase terminalCase, String name) {
        return Constants.id("terminal/case/" + terminalCase.id() + "/" + name);
    }

    static void blit(GuiGraphicsExtractor graphics, TerminalCase terminalCase, String name, int x, int y, int width, int height) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, caseSprite(terminalCase, name), x, y, width, height);
    }

    /** The panel: the theme's screen, in the bezel of the Terminal's case. */
    static void panel(GuiGraphicsExtractor graphics, TerminalCase terminalCase, int left, int top) {
        blit(graphics, "screen", left, top, panelWidth(), panelHeight());
        blit(graphics, terminalCase, "frame", left - BEZEL_OUTSIDE, top - BEZEL_OUTSIDE, panelWidth() + 2 * BEZEL_OUTSIDE,
                panelHeight() + 2 * BEZEL_OUTSIDE);
    }

    /** The faint lines over the screen, drawn over the page, and a brighter band that sweeps down it. Nothing for a theme without. */
    static void scanlines(GuiGraphicsExtractor graphics, int left, int top, float ticks) {
        int color = theme().scanline();
        if (color == 0) {
            return;
        }
        int inside = BEZEL - BEZEL_OUTSIDE;
        int x0 = left + inside;
        int x1 = left + panelWidth() - inside;
        int y0 = top + inside;
        int y1 = top + panelHeight() - inside;
        for (int y = y0; y < y1; y += SCANLINE_GAP) {
            graphics.horizontalLine(x0, x1 - 1, y, color);
        }
        int sweep = y0 + (int) (ticks % SWEEP_TICKS / SWEEP_TICKS * (y1 - y0 + 12)) - 12;
        for (int i = 0; i < 12; i++) {
            int y = sweep + i;
            if (y >= y0 && y < y1) {
                graphics.horizontalLine(x0, x1 - 1, y, (Math.min(i, 11 - i) * 2 + 2) << 24 | theme().text() & 0xFFFFFF);
            }
        }
    }

    /** The well a chart, a portrait or a page of figures sits in. */
    /** The room between a toggle's groove and the sides inside it, so that the side that's on sits in the groove like a slider. */
    static final int TOGGLE_MARGIN = 2;

    /**
     * The groove a toggle's sides sit in, drawn before them: round them from the first side's left to the last side's right, with
     * {@link #TOGGLE_MARGIN} to spare all round.
     */
    static void groove(GuiGraphicsExtractor graphics, net.minecraft.client.gui.components.AbstractWidget first,
                       net.minecraft.client.gui.components.AbstractWidget last) {
        if (first.visible) {
            blit(graphics, "toggle", first.getX() - TOGGLE_MARGIN, first.getY() - TOGGLE_MARGIN,
                    last.getX() + last.getWidth() - first.getX() + 2 * TOGGLE_MARGIN, first.getHeight() + 2 * TOGGLE_MARGIN);
        }
    }

    static void inset(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1) {
        blit(graphics, "inset", x0, y0, x1 - x0, y1 - y0);
    }

    /** Text in the theme's own way: with a shadow or without. */
    static void centered(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int color) {
        int width = font.width(text);
        int drawX = x - width / 2;
        graphics.text(font, text, drawX, y, color, theme().shadow());
    }

    /**
     * Text drawn left-aligned inside {@code maxWidth} pixels, sliding if it doesn't fit, in the theme's shadow. Every app draws single-line
     * text through this, {@link #textRight}, {@link TerminalApp.Column} or {@link TerminalApp.Table} so text never spills past its border.
     */
    static void text(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int maxWidth, int color) {
        ThemedButton.slide(graphics, font, text, x, y, Math.max(1, maxWidth), color);
    }

    static void text(GuiGraphicsExtractor graphics, Font font, String text, int x, int y, int maxWidth, int color) {
        text(graphics, font, Component.literal(text), x, y, maxWidth, color);
    }

    /** Text drawn right-aligned against {@code right}, kept within {@code maxWidth} pixels (sliding if wider), in the theme's shadow. */
    static void textRight(GuiGraphicsExtractor graphics, Font font, Component text, int right, int y, int maxWidth, int color) {
        int room = Math.max(1, maxWidth);
        int width = font.width(text);
        if (width > room) {
            ThemedButton.slide(graphics, font, text, right - room, y, room, color);
        } else {
            int x = right - width;
            graphics.text(font, text, x, y, color, theme().shadow());
        }
    }

    static void textRight(GuiGraphicsExtractor graphics, Font font, String text, int right, int y, int maxWidth, int color) {
        textRight(graphics, font, Component.literal(text), right, y, maxWidth, color);
    }

    /** One wrapped line (from {@link Font#split}) drawn inside {@code maxWidth} pixels in the theme's shadow. */
    static void line(GuiGraphicsExtractor graphics, Font font, net.minecraft.util.FormattedCharSequence line, int x, int y, int maxWidth, int color) {
        graphics.text(font, line, x, y, color, theme().shadow());
    }

    /** A key, the Terminal's kind of button. */
    static ThemedButton.Builder button(Component label, Button.OnPress onPress) {
        return new ThemedButton.Builder(label, onPress);
    }

    static EditBox textBox(Font font, int x, int y, int width, int height, Component narration) {
        return new ThemedBox(font, x, y, width, height, narration);
    }

    /** The smallest a badge is, and its height. It grows to fit a count of two digits. */
    static final int BADGE_SIZE = 11;

    /**
     * A count of things waiting for an answer, or new in the Inbox, on the top right corner of a desktop icon at {@code right}, {@code y}. Nothing for 0. It's a
     * lamp on the machine and a wax seal on the ledger, with the count on it, so it doesn't rest on colour.
     */
    static void badge(GuiGraphicsExtractor graphics, Font font, int right, int y, int count) {
        if (count <= 0) {
            return;
        }
        String text = count > 99 ? "99" : Integer.toString(count);
        int width = Math.max(BADGE_SIZE, font.width(text) + 5);
        int x = right - width + 3;
        blit(graphics, "badge", x, y - 3, width, BADGE_SIZE);
        graphics.text(font, text, x + (width - font.width(text) + 1) / 2, y - 1, theme().badgeText(), false);
    }

    /** The room an urgent mark takes before the text it marks. */
    static final int URGENT_WIDTH = BADGE_SIZE + 3;

    /**
     * The mark before something that wants an answer soon: the same lamp or seal with an exclamation mark on it, beside a line of text at
     * {@code textY}, which starts {@link #URGENT_WIDTH} further on.
     */
    static void urgent(GuiGraphicsExtractor graphics, int x, int textY) {
        blit(graphics, "urgent", x, textY - 2, BADGE_SIZE, BADGE_SIZE);
    }

    static Component headline(TerminalUpdate.Headline item) {
        return NewsText.of(item.id(), item.args(), item.wording());
    }

    /**
     * A headline with an arrow for good or bad news, so its direction doesn't rest on colour, and the opening of a story that hasn't
     * ended yet marked as developing.
     */
    static Component markedHeadline(TerminalUpdate.Headline item) {
        Component text = item.developing() ? Component.translatable("emeraldstreet.news.developing", headline(item)) : headline(item);
        return Component.literal(arrow(item.direction())).append(text);
    }

    static int newsColor(TerminalUpdate.Headline item) {
        return item.direction() > 0 ? upColor() : item.direction() < 0 ? downColor() : textColor();
    }

    /** An up or down arrow and a space that never breaks a line, so the arrow stays with what it points at. Nothing for no direction. */
    static String arrow(double direction) {
        return direction > 0 ? "▲\u00A0" : direction < 0 ? "▼\u00A0" : "";
    }

    /** When something due in this many hours happens, in words: "at the open", "in an hour", "in 4 days". */
    static Component reportTime(long hours) {
        if (hours <= 0) {
            return Component.translatable("emeraldstreet.terminal.report_soon");
        }
        return Component.translatable("emeraldstreet.time.in", duration(hours));
    }

    /** A number of hours in words, to the hour under a day and to the day after: "an hour", "5 hours", "a day", "4 days". */
    static Component duration(long hours) {
        if (hours < Market.STEPS_PER_DAY) {
            return hours <= 1 ? Component.translatable("emeraldstreet.time.an_hour") : Component.translatable("emeraldstreet.time.hours", hours);
        }
        long days = Math.round(hours / (double) Market.STEPS_PER_DAY);
        return days <= 1 ? Component.translatable("emeraldstreet.time.a_day") : Component.translatable("emeraldstreet.time.days", days);
    }

    /** How long ago something this many hours old happened, in words: "just now", "an hour ago", "yesterday", "4 days ago". */
    static Component ago(long hours) {
        if (hours <= 0) {
            return Component.translatable("emeraldstreet.time.just_now");
        }
        if (hours < Market.STEPS_PER_DAY) {
            return Component.translatable("emeraldstreet.time.ago", duration(hours));
        }
        long days = hours / Market.STEPS_PER_DAY;
        return days == 1 ? Component.translatable("emeraldstreet.time.yesterday")
                : Component.translatable("emeraldstreet.time.ago", Component.translatable("emeraldstreet.time.days", days));
    }

    /** The market day an hour falls on, counted from 0 like the Inbox's. */
    static long dayOf(long hour) {
        return Math.floorDiv(hour, Market.STEPS_PER_DAY);
    }

    /** A day's heading, from today's: "Today", "Yesterday" or "Day 41". */
    static Component dayHeading(long day, long today) {
        if (day == today) {
            return Component.translatable("emeraldstreet.time.today");
        }
        return day == today - 1 ? Component.translatable("emeraldstreet.time.yesterday_heading") : Component.translatable("emeraldstreet.inbox.day", day);
    }

    /** A change as a percentage with its arrow and sign, so its direction never rests on colour: "▲ +1.2%". Whole above 10%. */
    static String percent(double change) {
        String figure = Math.abs(change) >= 10 ? "%+.0f%%".formatted(change) : "%+.1f%%".formatted(change);
        return arrow(change) + figure;
    }

    /** The colour of a change: up, down or plain. */
    static int changeColor(double change) {
        return change > 0 ? upColor() : change < 0 ? downColor() : textColor();
    }

    /** An amount with a direction: its arrow and sign, "▲ +12.30". */
    static String signedArrow(long cents) {
        return arrow(cents) + signed(cents);
    }

    /** How wide a tooltip's lines are before they wrap. */
    private static final int TOOLTIP_WIDTH = 200;

    /**
     * A tooltip over the page, the next time the screen is drawn, on the theme's own tooltip sprites and in its text colour. Vanilla
     * draws a tooltip's frame from {@code tooltip/<style>_background} and {@code _frame}, so each theme has a pair named for it. Its
     * lines are drawn with no shadow, whatever the theme: vanilla shadows a tooltip's text, which smears small text on a light tooltip.
     */
    static void tooltip(GuiGraphicsExtractor graphics, Font font, Component text, int mouseX, int mouseY) {
        Component colored = text.copy().withStyle(style -> style.withColor(theme().text() & 0xFFFFFF).withoutShadow());
        graphics.setTooltipForNextFrame(font, font.split(colored, TOOLTIP_WIDTH), mouseX, mouseY, tooltipStyle());
    }

    /** The theme's tooltip style, whose sprites are {@code textures/gui/sprites/tooltip/terminal_<theme>_background} and {@code _frame}. */
    static Identifier tooltipStyle() {
        return Constants.id("terminal_" + theme().id());
    }

    /** How many steps a signal in words has: the rock, a crop's price, traction and a crew's mood each have five, from 0 to 4. */
    static final int PIPS = 5;
    private static final int PIP = 5;
    private static final int PIP_GAP = 2;
    /** How wide a row of pips is. */
    static final int PIPS_WIDTH = PIPS * PIP + (PIPS - 1) * PIP_GAP;

    /**
     * A five-step signal as pips: {@code tier + 1} filled and the rest hollow, for a tier from 0 to 4, so that each word of the signal has
     * exactly one picture and the pips show nothing the word doesn't. Filled and hollow differ in shape, not only colour. Nothing for a
     * tier outside 0 to 4, such as a crew with no mood yet.
     */
    static void pips(GuiGraphicsExtractor graphics, int x, int y, int tier) {
        if (tier < 0 || tier >= PIPS) {
            return;
        }
        for (int i = 0; i < PIPS; i++) {
            int pipX = x + i * (PIP + PIP_GAP);
            if (i <= tier) {
                graphics.fill(pipX, y, pipX + PIP, y + PIP, textColor());
            } else {
                graphics.outline(pipX, y, PIP, PIP, mutedColor());
            }
        }
    }

    /** What a row of pips says out loud: its word and the step, "the rock is cracked, 4 of 5". */
    static Component pipsNarration(Component word, int tier) {
        return Component.translatable("emeraldstreet.narration.pips", word, tier + 1, PIPS);
    }

    /** A decision card's ground: a panel of its own on the page, which the theme draws as a lit frame or a pasted-in slip. */
    static void card(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1) {
        blit(graphics, "card", x0, y0, x1 - x0, y1 - y0);
    }

    /**
     * The slide a startup pitches its idea on: a frame in the grid's colour with its corners cut, so it reads as a screen on the card.
     */
    static void slideFrame(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1) {
        int color = gridColor();
        graphics.fill(x0 + 1, y0, x1 - 1, y0 + 1, color);
        graphics.fill(x0 + 1, y1 - 1, x1 - 1, y1, color);
        graphics.fill(x0, y0 + 1, x0 + 1, y1 - 1, color);
        graphics.fill(x1 - 1, y0 + 1, x1, y1 - 1, color);
    }

    /** A square frame in the grid's colour. */
    private static void frame(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int color) {
        graphics.fill(x0, y0, x1, y0 + 1, color);
        graphics.fill(x0, y1 - 1, x1, y1, color);
        graphics.fill(x0, y0 + 1, x0 + 1, y1 - 1, color);
        graphics.fill(x1 - 1, y0 + 1, x1, y1 - 1, color);
    }

    /** A co-op's seed packet: a frame with its top crimped shut, a dashed line under its edge. */
    static void packetFrame(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1) {
        frame(graphics, x0, y0, x1, y1, gridColor());
        for (int x = x0 + 2; x < x1 - 2; x += 3) {
            graphics.fill(x, y0 + 2, Math.min(x + 2, x1 - 2), y0 + 3, gridColor());
        }
    }

    /** A quarry's site sign: a frame with bands of diagonal hazard stripes, {@code band} pixels deep, along its top and its foot. */
    static void hazardFrame(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int band) {
        frame(graphics, x0, y0, x1, y1, gridColor());
        stripes(graphics, x0 + 1, y0 + 1, x1 - 1, band);
        stripes(graphics, x0 + 1, y1 - 1 - band, x1 - 1, band);
    }

    private static void stripes(GuiGraphicsExtractor graphics, int x0, int y, int x1, int band) {
        for (int row = 0; row < band; row++) {
            for (int x = x0 - 6 + row; x < x1; x += 6) {
                int from = Math.max(x, x0);
                int to = Math.min(x + 3, x1);
                if (to > from) {
                    graphics.fill(from, y + row, to, y + row + 1, costColor());
                }
            }
        }
    }

    /**
     * A trading post's shop front: a striped awning {@code awning} pixels deep on a rail, its foot scalloped, over the frame of a shop
     * window.
     */
    static void awningFrame(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1, int awning) {
        graphics.fill(x0, y0, x1, y0 + 1, gridColor());
        int stripe = 6;
        int index = 0;
        for (int x = x0; x < x1; x += stripe, index++) {
            int to = Math.min(x + stripe, x1);
            int color = index % 2 == 0 ? upColor() : textColor();
            graphics.fill(x, y0 + 1, to, y0 + awning - 2, color);
            // Each stripe hangs a little lower in its middle, so the awning's foot is scalloped.
            graphics.fill(Math.min(x + 1, to), y0 + awning - 2, Math.max(Math.min(x + 1, to), to - 1), y0 + awning - 1, color);
        }
        graphics.fill(x0, y0 + awning, x0 + 1, y1, gridColor());
        graphics.fill(x1 - 1, y0 + awning, x1, y1, gridColor());
        graphics.fill(x0, y1 - 1, x1, y1, gridColor());
    }

    /** An expedition's chart: a frame with a dotted border inside it, like the edge of an old map. */
    static void chartFrame(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1) {
        frame(graphics, x0, y0, x1, y1, gridColor());
        for (int x = x0 + 2; x < x1 - 2; x += 2) {
            graphics.fill(x, y0 + 2, x + 1, y0 + 3, gridColor());
            graphics.fill(x, y1 - 3, x + 1, y1 - 2, gridColor());
        }
        for (int y = y0 + 4; y < y1 - 3; y += 2) {
            graphics.fill(x0 + 2, y, x0 + 3, y + 1, gridColor());
            graphics.fill(x1 - 3, y, x1 - 2, y + 1, gridColor());
        }
    }

    /**
     * A row of plants between {@code x0} and {@code x1}, on soil along the foot of an 11-pixel picture from {@code y}, all at one stage of
     * growth from 0 (a seed) to {@code ripe}, which bears a head of crop; for a stage of -1, the soil alone. Each stage has its own shape.
     */
    static void sprouts(GuiGraphicsExtractor graphics, int x0, int y, int x1, int stage, int ripe) {
        int soil = y + 10;
        graphics.fill(x0, soil, x1, soil + 1, mutedColor());
        if (stage < 0) {
            return;
        }
        int plants = Math.max(1, Math.min(9, (x1 - x0) / 20));
        int spacing = (x1 - x0) / plants;
        int foot = soil - 1;
        for (int i = 0; i < plants; i++) {
            int x = x0 + spacing * i + spacing / 2;
            if (stage == 0) {
                graphics.fill(x - 1, foot, x + 2, foot + 1, mutedColor());
                continue;
            }
            int stem = Math.min(7, 2 * stage);
            graphics.fill(x, foot - stem + 1, x + 1, foot + 1, upColor());
            if (stage >= 2) {
                graphics.fill(x - 2, foot - 2, x, foot - 1, upColor());
                graphics.fill(x + 1, foot - 3, x + 3, foot - 2, upColor());
            }
            if (stage >= 3) {
                graphics.fill(x - 2, foot - 4, x, foot - 3, upColor());
                graphics.fill(x + 1, foot - 5, x + 3, foot - 4, upColor());
            }
            if (stage >= ripe) {
                graphics.fill(x - 1, foot - 8, x + 2, foot - 5, costColor());
            }
        }
    }

    /**
     * An expedition's route across an 11-pixel picture from {@code y}: home at the left, a camp after each leg, the destination at the
     * right, and the ship. The path behind the ship is solid and the camps it reached filled; the path ahead is dotted and the camps
     * hollow. The ship is at camp {@code at}, or between it and the next one when {@code underway}, or between it and home, its sail
     * the other way, when {@code homeward}.
     */
    static void route(GuiGraphicsExtractor graphics, int x0, int y, int x1, int legs, int at, boolean underway, boolean homeward) {
        int lineY = y + 7;
        int count = Math.max(1, legs);
        int[] node = new int[count + 1];
        for (int i = 0; i <= count; i++) {
            node[i] = x0 + 4 + (x1 - x0 - 10) * i / count;
        }
        for (int i = 0; i < count; i++) {
            if (i < at) {
                graphics.fill(node[i], lineY, node[i + 1], lineY + 1, textColor());
            } else {
                for (int x = node[i]; x < node[i + 1]; x += 2) {
                    graphics.fill(x, lineY, x + 1, lineY + 1, mutedColor());
                }
            }
        }
        // Home: a little house.
        int home = node[0];
        graphics.fill(home, lineY - 3, home + 1, lineY - 2, textColor());
        graphics.fill(home - 1, lineY - 2, home + 2, lineY - 1, textColor());
        graphics.fill(home - 2, lineY - 1, home + 3, lineY, textColor());
        graphics.fill(home - 1, lineY, home + 2, lineY + 3, textColor());
        for (int i = 1; i < count; i++) {
            if (i <= at) {
                graphics.fill(node[i] - 1, lineY - 1, node[i] + 2, lineY + 2, textColor());
            } else {
                graphics.outline(node[i] - 1, lineY - 1, 3, 3, mutedColor());
            }
        }
        // The destination: a diamond, filled once the ship has reached it.
        int end = node[count];
        int endColor = at >= count ? costColor() : mutedColor();
        graphics.fill(end, lineY - 2, end + 1, lineY - 1, endColor);
        graphics.fill(end - 1, lineY - 1, end + 2, lineY, endColor);
        graphics.fill(end - 2, lineY, end + 3, lineY + 1, endColor);
        graphics.fill(end - 1, lineY + 1, end + 2, lineY + 2, endColor);
        graphics.fill(end, lineY + 2, end + 1, lineY + 3, endColor);
        int place = Math.clamp(at, 0, count);
        int ship = homeward ? (node[0] + node[place]) / 2
                : underway ? (node[place] + node[Math.min(place + 1, count)]) / 2
                : place == 0 ? home + 7 : node[place];
        ship(graphics, ship, lineY, homeward);
    }

    /** A little ship standing on {@code lineY}, its sail ahead of its mast: to the right, or to the left when {@code homeward}. */
    private static void ship(GuiGraphicsExtractor graphics, int x, int lineY, boolean homeward) {
        int color = upColor();
        graphics.fill(x - 3, lineY - 3, x + 4, lineY - 2, color);
        graphics.fill(x - 2, lineY - 2, x + 3, lineY - 1, color);
        graphics.fill(x, lineY - 7, x + 1, lineY - 3, color);
        for (int row = 0; row < 3; row++) {
            int width = row + 1;
            int from = homeward ? x - width : x + 1;
            graphics.fill(from, lineY - 7 + row, from + width, lineY - 6 + row, color);
        }
    }

    /** A dotted line under a piece of jargon, which has a tooltip saying what it means. */
    static void jargonUnderline(GuiGraphicsExtractor graphics, int x0, int x1, int y) {
        for (int x = x0; x < x1; x += 2) {
            graphics.fill(x, y, x + 1, y + 1, mutedColor());
        }
    }

    /**
     * What the open page says, collected as it's drawn, for the narrator. A page's {@link TerminalApp.Column}, table cells, cards and pips
     * add to it, so whatever is drawn is what's read. Null while nothing is collecting.
     */
    private static List<Component> spoken;

    static void startSpeaking() {
        spoken = new java.util.ArrayList<>();
    }

    static List<Component> stopSpeaking() {
        List<Component> said = spoken == null ? List.of() : spoken;
        spoken = null;
        return said;
    }

    /** Text as the narrator should read it: the direction arrows as words, since a screen reader reads a triangle as a shape. */
    static Component forNarrator(Component text) {
        String up = Component.translatable("emeraldstreet.narration.up").getString();
        String down = Component.translatable("emeraldstreet.narration.down").getString();
        String said = text.getString();
        if (said.indexOf('\u25B2') < 0 && said.indexOf('\u25BC') < 0) {
            return text;
        }
        return Component.literal(said.replace("\u25B2\u00A0", up + " ").replace("\u25BC\u00A0", down + " ")
                .replace("\u25B2", up).replace("\u25BC", down));
    }

    /** Adds something drawn to what the narrator reads, while a page is being collected. */
    static void speak(Component text) {
        if (spoken != null && !text.getString().isBlank()) {
            spoken.add(text);
        }
    }

    static String signed(long cents) {
        return (cents >= 0 ? "+" : "") + Money.format(cents);
    }

    /** A size like 1.25, from percent, without trailing zeros. */
    static String scaleText(long percent) {
        return java.math.BigDecimal.valueOf(percent, 2).stripTrailingZeros().toPlainString();
    }
}
