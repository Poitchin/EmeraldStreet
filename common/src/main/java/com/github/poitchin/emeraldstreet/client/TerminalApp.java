package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalActivity;
import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import com.github.poitchin.emeraldstreet.network.TerminalRankings;
import com.github.poitchin.emeraldstreet.network.TerminalStatement;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;

import java.util.List;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * One of the Terminal's apps, opened from its desktop. It adds its own widgets, shows and labels them, and draws its page. Like the
 * screen, it holds no authority: every button sends a {@link TerminalAction}, and what it shows comes from the server's latest packets,
 * which the {@link TerminalScreen} keeps.
 */
abstract class TerminalApp {
    final TerminalScreen screen;

    TerminalApp(TerminalScreen screen) {
        this.screen = screen;
    }

    /** Adds the app's widgets, which are focused and drawn in the order added. {@code x} and {@code y} are the page's top left. */
    abstract void init(int x, int y);

    /** Shows, hides and labels the app's widgets, after anything changes. {@code shown} is whether the app is open. */
    abstract void refresh(boolean shown);

    /** Draws the app's page under its widgets. */
    abstract void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY);

    /** Asks the server for a packet of the app's own, when it's opened and with every update while it's open. */
    void ask() {
    }

    /** Some app, or the desktop, was just opened, which leaves nothing half done in this one. */
    void viewChanged() {
    }

    /** Escape pressed in this app: true if the app used it, so that it doesn't also go back to the desktop. */
    boolean escape() {
        return false;
    }

    /** The mouse wheel turned while the app is open, by this many rows down. */
    void scroll(int rows) {
    }

    /** A click on the page itself, where no widget is. True if the app did something with it. */
    boolean click(double mouseX, double mouseY) {
        return false;
    }

    /** Draws over the app's widgets, after them, such as a count on a tab. */
    void extractOver(GuiGraphicsExtractor graphics) {
    }

    /** Whether this app shows another as one of its tabs, and that tab is the one showing. Only the Firm has pages of its own. */
    boolean showing(TerminalApp page) {
        return false;
    }

    /**
     * Whether the open page has an action bar along its foot. A page without one, such as the Firm's decision cards, scrolls its
     * content, keys and all, down to the foot of the page, where a bar's keys would otherwise be.
     */
    boolean hasBar() {
        return true;
    }

    boolean shown() {
        return screen.isOpen(this);
    }

    Font font() {
        return screen.font();
    }

    TerminalUpdate state() {
        return screen.state();
    }

    TerminalCompany company() {
        return screen.company();
    }

    TerminalRankings rankings() {
        return screen.rankings();
    }

    TerminalStatement statement() {
        return screen.statement();
    }

    TerminalActivity activity() {
        return screen.activity();
    }

    int left() {
        return screen.left();
    }

    int top() {
        return screen.top();
    }

    <T extends GuiEventListener & Renderable & NarratableEntry> T add(T widget) {
        return screen.add(widget);
    }

    void refreshWidgets() {
        screen.refreshWidgets();
    }

    void narratePage() {
        screen.narratePage();
    }

    /** What the player's shares are worth at the mid price. */
    long holdings() {
        return state().quotes().stream().mapToLong(q -> q.owned() * q.mid()).sum();
    }

    void extractBalance(GuiGraphicsExtractor graphics, int left, int top) {
        extractHeading(graphics, left, top, Component.translatable("emeraldstreet.terminal.balance", Money.format(state().balance())),
                state().balance() < 0 ? downColor() : mutedColor());
    }

    /** The line under the panel's title, where most apps show the balance and the Shop what could be spent. */
    void extractHeading(GuiGraphicsExtractor graphics, int left, int top, Component text, int color) {
        ThemedButton.slide(graphics, font(), text, left + PADDING, top + 20, pageWidth(), color);
        speak(text);
    }

    /** One line of an aligned figure table: its label (optionally indented), its jargon help if any, and its value lined up on the right. */
    int figure(GuiGraphicsExtractor graphics, int x, int width, int indent, int y, Component name, Component value,
               int labelColor, int valueColor, @org.jspecify.annotations.Nullable Component help) {
        int rowWidth = width - indent;
        int valueWidth = Math.min(rowWidth / 2, Math.max(70, font().width(value) + 4));
        Table table = new Table(x + indent, rowWidth, Cell.left(0), Cell.right(valueWidth));
        table.cell(graphics, font(), 0, y, name, labelColor);
        table.cell(graphics, font(), 1, y, value, valueColor);
        if (help != null) {
            jargon(graphics, font(), table.left(0), y, Math.min(font().width(name), table.left(1) - table.left(0)), LINE, help);
        }
        return y + LINE;
    }

    int figure(GuiGraphicsExtractor graphics, int x, int width, int indent, int y, Component name, String value,
               int labelColor, int valueColor, @org.jspecify.annotations.Nullable Component help) {
        return figure(graphics, x, width, indent, y, name, Component.literal(value), labelColor, valueColor, help);
    }

    int figure(GuiGraphicsExtractor graphics, int x, int width, int y, Component name, Component value,
               int labelColor, int valueColor, @org.jspecify.annotations.Nullable Component help) {
        return figure(graphics, x, width, 0, y, name, value, labelColor, valueColor, help);
    }

    /** A rule between groups of rows in an aligned figure table. */
    static int figureRule(GuiGraphicsExtractor graphics, int x, int width, int y) {
        graphics.horizontalLine(x, x + width - 1, y + 1, gridColor());
        return y + 5;
    }

    /** Where the page right of a list starts, for the apps laid out as a list and a page. */
    int chartX() {
        return left() + PADDING + LIST_WIDTH + PADDING;
    }

    int chartWidth() {
        return panelWidth() - LIST_WIDTH - 3 * PADDING;
    }

    /**
     * How long ago something was, by the calendar: hours on the same market day, "yesterday" on the day before, and days before that, so
     * that it agrees with the day headings.
     */
    Component when(long hoursAgo) {
        long today = dayOf(hour());
        long day = dayOf(hour() - hoursAgo);
        if (day >= today) {
            return ago(hoursAgo);
        }
        return day == today - 1 ? Component.translatable("emeraldstreet.time.yesterday")
                : Component.translatable("emeraldstreet.time.ago", Component.translatable("emeraldstreet.time.days", today - day));
    }

    /** The market's hour now, which dates headlines and reports. */
    long hour() {
        return state().desk().hour();
    }

    /** A company's name from its ticker. One that has since left the exchange is only known by its ticker. */
    Component companyName(String ticker) {
        for (TerminalUpdate.Quote quote : state().quotes()) {
            if (quote.ticker().equals(ticker)) {
                return Component.translatableWithFallback(quote.name(), quote.name());
            }
        }
        return Component.literal(ticker);
    }

    /** The price this many hours ago, from the hourly history, or the oldest it has. */
    static long priceHoursAgo(TerminalUpdate.Quote quote, int hours) {
        List<Long> history = quote.history();
        if (history.isEmpty()) {
            return quote.mid();
        }
        return history.get(Math.max(0, history.size() - 1 - hours));
    }

    /** The change in a quote's price over the last day, in percent. */
    static double dayChange(TerminalUpdate.Quote quote) {
        long before = priceHoursAgo(quote, com.github.poitchin.emeraldstreet.market.Market.STEPS_PER_DAY);
        return before <= 0 ? 0 : (quote.mid() - before) * 100.0 / before;
    }

    /** What the player's shares gained or lost over the last day, at the mid price. */
    long dayGain() {
        return state().quotes().stream()
                .mapToLong(q -> q.owned() * (q.mid() - priceHoursAgo(q, com.github.poitchin.emeraldstreet.market.Market.STEPS_PER_DAY))).sum();
    }

    /** The width of a key that fits the widest of these labels, and at least {@code min}. A translation makes its keys wider, not clipped. */
    int fit(int min, Component... labels) {
        int widest = 0;
        for (Component label : labels) {
            widest = Math.max(widest, font().width(label));
        }
        return Math.max(min, widest + 10);
    }

    /**
     * Widths for a row of keys that want these widths, with {@code gap} between them: as wanted if they fit in {@code width}, or each cut
     * by the same share if not, whose labels then slide inside them.
     */
    static int[] spread(int width, int gap, int... wanted) {
        int total = gap * (wanted.length - 1);
        for (int want : wanted) {
            total += want;
        }
        int[] widths = wanted.clone();
        if (total > width) {
            double share = (width - gap * (wanted.length - 1)) / (double) (total - gap * (wanted.length - 1));
            for (int i = 0; i < widths.length; i++) {
                widths[i] = (int) Math.floor(wanted[i] * share);
            }
        }
        return widths;
    }

    /** Adds a list's scroll bar, its two halves labelled {@code ^} and {@code v}, filling {@code height} at the right of a list. */
    Button[] scrollBar(int x, int y, int height, Button.OnPress up, Button.OnPress down) {
        int half = height / 2;
        Button upButton = add(button(Component.literal("^"), up).bounds(x, y, SCROLL_BAR, half - 1).kind(ThemedButton.Kind.SCROLL_UP)
                .narrate(() -> Component.translatable("emeraldstreet.narration.scroll_up")).build());
        Button downButton = add(button(Component.literal("v"), down).bounds(x, y + half, SCROLL_BAR, height - half).kind(ThemedButton.Kind.SCROLL_DOWN)
                .narrate(() -> Component.translatable("emeraldstreet.narration.scroll_down")).build());
        return new Button[]{upButton, downButton};
    }

    /** A scroll bar's width. */
    static final int SCROLL_BAR = 8;

    /** A tab's height, and the room between a tab strip and the page under it. */
    static final int TAB_HEIGHT = 14;
    static final int UNDER_TABS = TAB_HEIGHT + 4;
    /** A key on a page, and a key on the action bar at its foot, which is a little taller. */
    static final int KEY_HEIGHT = 16;
    /** An input box beside a {@link #KEY_HEIGHT} key: two pixels shorter so it matches the key's cap without its bottom shadow. */
    static final int FIELD_HEIGHT = KEY_HEIGHT - 2;
    static final int BAR_HEIGHT = 18;
    /** An input box on the action bar, beside a {@link #BAR_HEIGHT} key: two pixels shorter so it matches the key's cap. */
    static final int BAR_FIELD_HEIGHT = BAR_HEIGHT - 2;
    /** The room between keys in a row. */
    static final int KEY_GAP = 3;

    /** Where a page's content starts under a tab strip at {@code y}. */
    static int underTabs(int y) {
        return y + UNDER_TABS;
    }

    /** The top of the action bar along the foot of every page, just above the status line. */
    int barY() {
        return top() + pageBottom() - BAR_HEIGHT;
    }

    /** How far down a page's content may reach when it has an action bar: a little above it. */
    int aboveBar() {
        return barY() - 4;
    }

    /**
     * Lays a row of keys out from {@code x} rightwards at {@code y}, each at its own width, skipping hidden ones, and makes each as tall as
     * {@code height}. Returns where the next key would start. The action bar's keys for the left side, such as amounts, go through here.
     */
    static int rowFromLeft(int x, int y, int height, AbstractWidget... keys) {
        for (AbstractWidget key : keys) {
            if (key == null || !key.visible) {
                continue;
            }
            key.setX(x);
            key.setY(y);
            key.setHeight(key instanceof ThemedBox ? height - 2 : height);
            x += key.getWidth() + KEY_GAP;
        }
        return x;
    }

    /**
     * Lays a row of keys out leftwards from {@code right}, so that the last is at the right edge: the action bar's buttons, the main one
     * last. Hidden keys take no room. Returns where the leftmost key starts.
     */
    static int rowFromRight(int right, int y, int height, AbstractWidget... keys) {
        int x = right;
        for (int i = keys.length - 1; i >= 0; i--) {
            AbstractWidget key = keys[i];
            if (key == null || !key.visible) {
                continue;
            }
            x -= key.getWidth();
            key.setX(x);
            key.setY(y);
            key.setHeight(key instanceof ThemedBox ? height - 2 : height);
            x -= KEY_GAP;
        }
        return x + KEY_GAP;
    }

    /**
     * A row of tabs: always just under the panel's heading, lined up on the left of what they switch, on one rule. Whatever only changes
     * how the page shows, such as a chart's range, goes at the right end of the same row, from {@link #right()}. The tab showing is
     * pressed in and can't be clicked again, so a click on a tab always turns the page.
     */
    final class Tabs {
        private final List<Button> keys = new java.util.ArrayList<>();
        private final int x;
        private final int y;
        private final int width;
        private final java.util.function.IntConsumer turned;
        private int reservedRight;
        private int selected;
        /** Pages whose tab isn't shown, as Borrowing until the first loan: the tabs after close up so no gap is left. */
        private final java.util.Set<Integer> hidden = new java.util.HashSet<>();

        /** Tabs from {@code x}, {@code y}, along a rule {@code width} long, each as wide as its label. {@code turned} hears the new page. */
        Tabs(int x, int y, int width, java.util.function.IntConsumer turned, Component... labels) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.turned = turned;
            for (int i = 0; i < labels.length; i++) {
                int page = i;
                keys.add(add(button(labels[i], b -> {
                    selected = page;
                    turned.accept(page);
                    narratePage();
                }).bounds(x, y, 30, TAB_HEIGHT).kind(ThemedButton.Kind.TAB).build()));
            }
            layout();
        }

        /** Each tab as wide as its label, shared out along the rule if they don't all fit. */
        private void layout() {
            List<Integer> showing = new java.util.ArrayList<>();
            for (int i = 0; i < keys.size(); i++) {
                if (!hidden.contains(i)) {
                    showing.add(i);
                }
            }
            int[] wanted = new int[showing.size()];
            for (int i = 0; i < wanted.length; i++) {
                wanted[i] = Math.max(30, font().width(keys.get(showing.get(i)).getMessage()) + 10);
            }
            int[] widths = spread(Math.max(0, width - reservedRight), 2, wanted);
            int tabX = x;
            for (int i = 0; i < showing.size(); i++) {
                Button key = keys.get(showing.get(i));
                key.setX(tabX);
                key.setWidth(widths[i]);
                tabX += widths[i] + 2;
            }
        }

        /** Keeps this much room free at the right end of the rule for a whole-page view option, re-laying out the tabs if it changed. */
        void reserveRight(int pixels) {
            int clamped = Math.max(0, pixels);
            if (clamped != reservedRight) {
                reservedRight = clamped;
                layout();
            }
        }

        int selected() {
            return selected;
        }

        /** Turns to a page without telling anyone, for a page opened from elsewhere. */
        void select(int page) {
            selected = page;
        }

        /** A tab's label, which can change, as the count of open orders does. The tabs are laid out again around it. */
        void label(int page, Component label) {
            if (!keys.get(page).getMessage().equals(label)) {
                keys.get(page).setMessage(label);
                layout();
            }
        }

        /** Shows or hides one page's tab, laying the others out again so they stay side by side. */
        void hide(int page, boolean hide) {
            if (hide ? hidden.add(page) : hidden.remove(page)) {
                layout();
            }
        }

        void refresh(boolean shown) {
            for (int i = 0; i < keys.size(); i++) {
                keys.get(i).visible = shown && !hidden.contains(i);
                keys.get(i).active = i != selected;
            }
        }

        /** The rule the tabs stand on, drawn before them, and each tab's count of things waiting for an answer. */
        void draw(GuiGraphicsExtractor graphics) {
            tabRule(graphics, keys.getFirst(), x, x + width);
        }

        /** Draws a count of things waiting on a tab, over it, as the desktop's icons have. Called after the widgets are drawn. */
        void badge(GuiGraphicsExtractor graphics, int page, int count) {
            Button key = keys.get(page);
            if (key.visible) {
                TerminalStyle.badge(graphics, font(), key.getX() + key.getWidth(), key.getY(), count);
            }
        }

        /** Where the last tab ends, after which the row is free for what changes how the page shows. */
        int right() {
            Button last = keys.getLast();
            return last.getX() + last.getWidth();
        }

        /** The rule's right end, which the row's options line up against. */
        int end() {
            return x + width;
        }

        int bottom() {
            return underTabs(y);
        }

        Button key(int page) {
            return keys.get(page);
        }
    }

    /**
     * Lines of text down a page: each wraps to the column's width, and the column keeps track of where the next one starts. Every page
     * that writes paragraphs goes through one, so a long translation pushes what follows down instead of running into it.
     */
    static final class Column {
        private final GuiGraphicsExtractor graphics;
        private final Font font;
        private final int x;
        private final int width;
        private int y;

        Column(GuiGraphicsExtractor graphics, Font font, int x, int y, int width) {
            this.graphics = graphics;
            this.font = font;
            this.x = x;
            this.y = y;
            this.width = width;
        }

        /** Where the last text written started, and how wide its first line was, for {@link #help}. */
        private int lastTop;
        private int lastWidth;

        /** Writes text wrapped to the column's width. */
        Column text(Component text, int color) {
            lastTop = y;
            lastWidth = 0;
            for (net.minecraft.util.FormattedCharSequence line : font.split(text, width)) {
                TerminalStyle.line(graphics, font, line, x, y, width, color);
                lastWidth = lastWidth == 0 ? font.width(line) : lastWidth;
                y += LINE;
            }
            speak(text);
            return this;
        }

        /**
         * Writes text on one line, for a line that mustn't push the rest down. Too wide for the column, it slides back and forth inside it
         * like a key's label, so it's read whole rather than cut.
         */
        Column line(Component text, int color) {
            lastTop = y;
            lastWidth = Math.min(width, font.width(text));
            ThemedButton.slide(graphics, font, text, x, y, width, color);
            y += LINE;
            speak(text);
            return this;
        }

        /**
         * Explains the jargon in what was just written: a dotted line under its first line, and the explanation as a tooltip while the
         * mouse is over it. The narrator reads it after the line.
         */
        Column help(Component help) {
            jargon(graphics, font, x, lastTop, lastWidth, y - lastTop, help);
            return this;
        }

        Column gap(int pixels) {
            y += pixels;
            return this;
        }

        /** A rule across the column, with a little room on each side. */
        Column rule() {
            graphics.horizontalLine(x, x + width - 1, y + 1, gridColor());
            y += 4;
            return this;
        }

        /** Where the next line starts. */
        int y() {
            return y;
        }

        int x() {
            return x;
        }

        static int height(Font font, Component text, int width) {
            return font.split(text, width).size() * LINE;
        }
    }

    /** A table's column: its width, or 0 to share what's left, and which side its cells line up on. */
    record Cell(int width, boolean right) {
        static Cell left(int width) {
            return new Cell(width, false);
        }

        static Cell right(int width) {
            return new Cell(width, true);
        }
    }

    /**
     * A table: columns of fixed or shared width, each lined up on its left or right, so that figures line up on their last digit
     * whatever the width the panel gives it.
     */
    static final class Table {
        private final int[] lefts;
        private final int[] rights;
        private final boolean[] alignRight;
        private static final int GAP = 6;

        Table(int x, int width, Cell... cells) {
            lefts = new int[cells.length];
            rights = new int[cells.length];
            alignRight = new boolean[cells.length];
            int fixed = 0;
            int shared = 0;
            for (Cell cell : cells) {
                fixed += cell.width();
                shared += cell.width() == 0 ? 1 : 0;
            }
            int spare = Math.max(0, width - fixed - GAP * (cells.length - 1));
            int cellX = x;
            for (int i = 0; i < cells.length; i++) {
                int cellWidth = cells[i].width() == 0 ? spare / Math.max(1, shared) : cells[i].width();
                lefts[i] = cellX;
                rights[i] = cellX + cellWidth;
                alignRight[i] = cells[i].right();
                cellX += cellWidth + GAP;
            }
        }

        /**
         * Draws one cell. Too wide for its column, as a long name or a long translation can be, it slides back and forth inside it like a
         * key's label, so it's read whole rather than cut.
         */
        void cell(GuiGraphicsExtractor graphics, Font font, int column, int y, Component text, int color) {
            int room = Math.max(1, rights[column] - lefts[column]);
            if (alignRight[column]) {
                TerminalStyle.textRight(graphics, font, text, rights[column], y, room, color);
            } else {
                TerminalStyle.text(graphics, font, text, lefts[column], y, room, color);
            }
            speak(text);
        }

        void cell(GuiGraphicsExtractor graphics, Font font, int column, int y, String text, int color) {
            cell(graphics, font, column, y, Component.literal(text), color);
        }

        int left(int column) {
            return lefts[column];
        }

        int right(int column) {
            return rights[column];
        }
    }

    /**
     * A list taller than its room, scrolled by the pixel with a scroll bar at its right. A page draws its items between {@link #begin}
     * and {@link #end}, from {@link #top}, and the list clips them and remembers how tall they were.
     */
    final class Scroller {
        private static final int STEP = 12;
        private final int x;
        private final int y;
        private final int width;
        private int height;
        private final Button up;
        private final Button down;
        private final Runnable onScroll;
        private int offset;
        private int content;

        Scroller(int x, int y, int width, int height) {
            this(x, y, width, height, null);
        }

        Scroller(int x, int y, int width, int height, Runnable onScroll) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.onScroll = onScroll;
            Button[] bar = scrollBar(x + width - SCROLL_BAR, y, height, b -> scroll(-1), b -> scroll(1));
            up = bar[0];
            down = bar[1];
            refresh(false);
        }

        /** The width items have, left of the scroll bar. */
        int inner() {
            return width - SCROLL_BAR - 4;
        }

        int x() {
            return x;
        }

        int y() {
            return y;
        }

        /** Adjusts the viewport's height when a page's action bar appears or hides, keeping the scroll bar aligned. */
        void setHeight(int height) {
            int clamped = Math.max(LINE, height);
            if (clamped == this.height) {
                return;
            }
            this.height = clamped;
            int half = clamped / 2;
            up.setY(y);
            up.setHeight(half - 1);
            down.setY(y + half);
            down.setHeight(clamped - half);
            offset = Math.clamp(offset, 0, Math.max(0, content - clamped));
        }

        /** Where the first item starts, which is above the list once it's scrolled. */
        int top() {
            return y - offset;
        }

        int bottom() {
            return y + height;
        }

        void begin(GuiGraphicsExtractor graphics) {
            clipLeft = x - 2;
            clipRight = x + inner() + 2;
            clipTop = y;
            clipBottom = y + height;
            graphics.enableScissor(clipLeft, y, clipRight, y + height);
        }

        /** {@code next} is where the item after the last would have started. */
        void end(GuiGraphicsExtractor graphics, int next) {
            graphics.disableScissor();
            clipLeft = Integer.MIN_VALUE;
            clipRight = Integer.MAX_VALUE;
            clipTop = Integer.MIN_VALUE;
            clipBottom = Integer.MAX_VALUE;
            int measured = next - top();
            if (measured != content) {
                content = measured;
                int clamped = Math.clamp(offset, 0, Math.max(0, content - height));
                boolean moved = clamped != offset;
                offset = clamped;
                refresh(shown());
                if (moved && onScroll != null) {
                    onScroll.run();
                }
            }
        }

        /** Whether a point is on the list, left of its scroll bar. */
        boolean contains(double mouseX, double mouseY) {
            return mouseX >= x && mouseX < x + inner() && mouseY >= y && mouseY < y + height;
        }

        /** Whether a point is anywhere inside this scroller's viewport, including its scroll bar. */
        boolean containsAny(double mouseX, double mouseY) {
            return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
        }

        /** Shows a scrolled widget only while its whole height sits inside this viewport. */
        void showInside(AbstractWidget widget, boolean shown) {
            widget.visible = shown && widget.getY() >= y && widget.getY() + widget.getHeight() <= y + height;
        }

        void scroll(int rows) {
            offset = Math.clamp(offset + rows * STEP, 0, Math.max(0, content - height));
            refresh(shown());
            if (onScroll != null) {
                onScroll.run();
            }
        }

        void reset() {
            offset = 0;
        }

        void refresh(boolean shown) {
            up.visible = shown && content > height;
            down.visible = up.visible;
            up.active = offset > 0;
            down.active = offset < content - height;
        }
    }

    /** Where the mouse is this frame, set by the screen before a page is drawn, so that jargon on a page can show its tooltip. */
    private static int mouseX = -1;
    private static int mouseY = -1;
    /** Scissor bounds while a {@link Scroller} is active, so scrolled-off jargon never triggers tooltips outside it. */
    private static int clipLeft = Integer.MIN_VALUE;
    private static int clipRight = Integer.MAX_VALUE;
    private static int clipTop = Integer.MIN_VALUE;
    private static int clipBottom = Integer.MAX_VALUE;

    static boolean isScissored() {
        return clipTop != Integer.MIN_VALUE;
    }

    static int clipLeft() {
        return clipLeft;
    }

    static int clipRight() {
        return clipRight;
    }

    static void mouse(int x, int y) {
        mouseX = x;
        mouseY = y;
    }

    static int mouseX() {
        return mouseX;
    }

    static int mouseY() {
        return mouseY;
    }

    /**
     * Marks a piece of jargon drawn at {@code x}, {@code y}, {@code width} wide and {@code height} tall: a dotted line under it, and what
     * it means as the theme's tooltip while the mouse is over it. The narrator reads the explanation too.
     */
    static void jargon(GuiGraphicsExtractor graphics, Font font, int x, int y, int width, int height, Component help) {
        if (width <= 0) {
            return;
        }
        speak(help);
        if (!ClientPrefs.help()) {
            return;
        }
        jargonUnderline(graphics, x, x + width, y + 8);
        if (mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + Math.max(height, LINE)
                && mouseY >= clipTop && mouseY < clipBottom) {
            tooltip(graphics, font, help, mouseX, mouseY);
        }
    }

    /**
     * A tooltip that says how far the brokers trust this player, in whole emeralds: their own figure, then the part everyone gets on
     * trust ({@code Exchange.BORROW_BASE_CENTS}), so the text never writes a figure by hand.
     */
    Component trustHelp(Glossary term) {
        long trusted = state().tax().owing().trusted() / Money.CENTS_PER_EMERALD;
        long base = Exchange.BORROW_BASE_CENTS / Money.CENTS_PER_EMERALD;
        return term.help(trusted, base);
    }

    /**
     * A decision as a card, in the same order for every kind: what's happening, the signal, the manager's advice, the choice, and the
     * deadline. A page builds its cards from the state, {@link #place}s them, which moves their keys, whenever its widgets are refreshed and
     * again as it's drawn, and then {@link #draw}s them. Nothing on a card is worked out here: every word comes from the packet as it was.
     */
    static final class Card {
        /** Room inside the card's edge: more at the sides, where the ledger's card has its margin rule. */
        static final int PAD = 5;
        static final int PAD_X = 7;
        static final int GAP = 3;
        private final Font font;
        private final List<Part> parts = new java.util.ArrayList<>();
        private final List<Button> keys = new java.util.ArrayList<>();
        private int x;
        private int y;
        private int width;
        private int bottom;

        private sealed interface Part permits Title, Text, Signal, Keys, Figures, Sign {
        }

        private record Title(Component text, Component corner) implements Part {
        }

        private record Text(Component text, int color, Component help) implements Part {
        }

        /** {@code oneLine}: a word in a list of them, kept to one line that slides if it's too long, so the list's height never changes. */
        private record Signal(Component label, int tier, Component word, boolean oneLine) implements Part {
        }

        private record Keys(List<Button> keys) implements Part {
        }

        private record Figures(List<Component> names, List<Component> figures) implements Part {
        }

        /**
         * What a company is doing as a thing from its own world: a startup's slide, a co-op's seed packet, a quarry's site sign, a
         * trading post's awning, an expedition's chart. {@code said}: what the narrator reads, since the name may be drawn scrambled and
         * the picture says nothing aloud. The picture shows only what the card already says in words.
         */
        private record Sign(SignKind kind, Component name, Component tagline, int taglineColor, Component said, Picture picture)
                implements Part {
        }

        /** How a sign is framed. */
        enum SignKind {
            SLIDE, PACKET, HAZARD, AWNING, CHART
        }

        /** A little drawing on a sign, under its name. */
        sealed interface Picture permits Sprouts, Route {
        }

        /**
         * A row of plants at one stage of growth, from 0 (seed) to {@link #RIPE}, or bare soil for {@code -1}.
         */
        record Sprouts(int stage) implements Picture {
            static final int RIPE = 4;
        }

        /**
         * An expedition's route from home to its destination, {@code legs} legs with a camp between each, and the ship on it:
         * {@code at} is the camp it's at or just left (0 is home), {@code underway} whether it's between camps, {@code homeward} whether
         * it's sailing back.
         */
        record Route(int legs, int at, boolean underway, boolean homeward) implements Picture {
        }

        /**
         * Room inside a sign: above its name, below its tagline, at its sides, and its picture's height: an 11-pixel drawing and room
         * under it, so the tagline never touches the ground.
         */
        static final int SIGN_TOP = 4;
        static final int SIGN_BOTTOM = 3;
        static final int SIGN_SIDE = 4;
        static final int PICTURE_HEIGHT = 13;
        /** The quarry's hazard stripes, along the top and foot of its sign. */
        static final int STRIPES = 4;
        /** The trading post's awning, over its sign. */
        static final int AWNING = 7;

        Card(Font font) {
            this.font = font;
        }

        /** What's happening, in the theme's colour for what needs attention, with a word at its right such as the page it's one of. */
        Card title(Component text) {
            return title(text, Component.empty());
        }

        Card title(Component text, Component corner) {
            parts.add(new Title(text, corner));
            return this;
        }

        Card text(Component text, int color) {
            parts.add(new Text(text, color, null));
            return this;
        }

        /** Text whose jargon is explained on hover. */
        Card text(Component text, int color, Component help) {
            parts.add(new Text(text, color, help));
            return this;
        }

        /** A five-step signal: its name, its pips, and the word it already was. A tier outside 0 to 4 draws the word alone. */
        Card signal(Component label, int tier, Component word) {
            parts.add(new Signal(label, tier, word, false));
            return this;
        }

        /**
         * A signal in a list of them, such as a co-op's crop prices: its word kept to one line, sliding if a translation makes it longer than
         * its room, so that a long language never pushes the card's keys off the page.
         */
        Card signalLine(Component label, int tier, Component word) {
            parts.add(new Signal(label, tier, word, true));
            return this;
        }

        /**
         * A sign: its name as a bold wordmark, centred in a frame of its kind, an optional picture under it, then its tagline, muted.
         * {@code said} is what the narrator reads.
         */
        Card sign(SignKind kind, Component name, Component tagline, Component said, Picture picture) {
            return sign(kind, name, tagline, mutedColor(), said, picture);
        }

        Card sign(SignKind kind, Component name, Component tagline, int taglineColor, Component said, Picture picture) {
            parts.add(new Sign(kind, name.copy().withStyle(net.minecraft.ChatFormatting.BOLD), tagline, taglineColor, said, picture));
            return this;
        }

        /** The manager's advice, said as they said it. */
        Card advice(Component text) {
            return text(text, textColor());
        }

        /** A row of keys for the choice, each as wide as its label, shared out across the card if they don't fit. */
        Card keys(Button... row) {
            List<Button> list = List.of(row);
            parts.add(new Keys(list));
            keys.addAll(list);
            return this;
        }

        /** Names and figures in two columns, a name at the left of each and its figure at the right. */
        Card figures(List<Component> names, List<Component> figures) {
            parts.add(new Figures(names, figures));
            return this;
        }

        /** When the answer is heard, and what silence means. Always last. */
        Card deadline(Component text) {
            return text(text, mutedColor());
        }

        /** The card's keys, which the page shows while the card is on it. */
        List<Button> keys() {
            return keys;
        }

        /** Lays the card out at {@code x}, {@code y}, {@code width} wide, moving its keys. Returns where the next thing starts. */
        int place(int x, int y, int width) {
            this.x = x;
            this.y = y;
            this.width = width;
            int inner = width - 2 * PAD_X;
            int partY = y + PAD;
            int gap = 0;
            for (int i = 0; i < parts.size(); i++) {
                Part part = parts.get(i);
                partY += height(part, inner);
                if (part instanceof Keys row) {
                    placeKeys(row.keys(), x + PAD_X, partY - KEY_HEIGHT - 1, inner);
                }
                gap = gapAfter(i);
                partY += gap;
            }
            bottom = partY - gap + PAD;
            return bottom;
        }

        private int height(Part part, int inner) {
            return switch (part) {
                case Title title -> LINE;
                case Text text -> Column.height(font, text.text(), inner);
                case Signal signal -> signal.oneLine() ? LINE : Math.max(1, font.split(signal.word(), signalWordWidth(signal, inner)).size()) * LINE;
                case Keys row -> KEY_HEIGHT + 2;
                case Figures figures -> (figures.names().size() + 1) / 2 * LINE;
                case Sign sign -> signTop(sign.kind()) + (signLines(sign.name(), inner).size() + signLines(sign.tagline(), inner).size()) * LINE
                        + (sign.picture() != null ? PICTURE_HEIGHT : 0) + signBottom(sign.kind());
            };
        }

        /** A sign's name or tagline, wrapped to the room inside its frame. */
        private List<net.minecraft.util.FormattedCharSequence> signLines(Component text, int inner) {
            return font.split(text, Math.max(40, inner - 2 * SIGN_SIDE));
        }

        private static int signTop(SignKind kind) {
            return SIGN_TOP + switch (kind) {
                case HAZARD -> STRIPES + 1;
                case AWNING -> AWNING;
                default -> 0;
            };
        }

        private static int signBottom(SignKind kind) {
            return SIGN_BOTTOM + (kind == SignKind.HAZARD ? STRIPES + 1 : 0);
        }

        /** Every signal on a card shares the width of the widest label, so their pips line up. */
        private int signalLabelWidth(Signal signal) {
            if (signal.label().getString().isEmpty()) {
                return 0;
            }
            int widest = 0;
            for (Part part : parts) {
                if (part instanceof Signal other) {
                    widest = Math.max(widest, font.width(other.label()));
                }
            }
            return widest + 6;
        }

        /** The room after a part: a little between signals stacked one under another, so they read as a table. */
        private int gapAfter(int index) {
            return parts.get(index) instanceof Signal && index + 1 < parts.size() && parts.get(index + 1) instanceof Signal ? 1 : GAP;
        }

        private int signalWordWidth(Signal signal, int inner) {
            return Math.max(40, inner - signalLabelWidth(signal) - (signal.tier() >= 0 ? PIPS_WIDTH + 6 : 0));
        }

        private void placeKeys(List<Button> row, int keyX, int keyY, int inner) {
            int[] wanted = new int[row.size()];
            for (int i = 0; i < row.size(); i++) {
                wanted[i] = Math.max(36, font.width(row.get(i).getMessage()) + 10);
            }
            int[] widths = spread(inner, 3, wanted);
            for (int i = 0; i < row.size(); i++) {
                Button key = row.get(i);
                key.setX(keyX);
                key.setY(keyY);
                key.setWidth(widths[i]);
                key.setHeight(KEY_HEIGHT);
                keyX += widths[i] + 3;
            }
        }

        /** Draws a card's title row, with a sliding title on the left and an optional corner tag on the right. */
        static void drawTitle(GuiGraphicsExtractor graphics, Font font, int left, int y, int inner, Component text, Component corner) {
            int cornerWidth = font.width(corner);
            int room = Math.max(1, inner - (cornerWidth > 0 ? cornerWidth + 4 : 0));
            ThemedButton.slide(graphics, font, text, left, y, room, costColor());
            if (cornerWidth > 0) {
                TerminalStyle.textRight(graphics, font, corner, left + inner, y, cornerWidth, mutedColor());
            }
            speak(text);
        }

        /** Draws the card where it was last placed. Its keys are widgets, drawn by the screen over it. */
        void draw(GuiGraphicsExtractor graphics) {
            card(graphics, x, y, x + width, bottom);
            int inner = width - 2 * PAD_X;
            int left = x + PAD_X;
            int partY = y + PAD;
            for (int index = 0; index < parts.size(); index++) {
                Part part = parts.get(index);
                int height = height(part, inner);
                switch (part) {
                    case Title title -> drawTitle(graphics, font, left, partY, inner, title.text(), title.corner());
                    case Text text -> {
                        Column column = new Column(graphics, font, left, partY, inner).text(text.text(), text.color());
                        if (text.help() != null) {
                            column.help(text.help());
                        }
                    }
                    case Signal signal -> {
                        int labelWidth = signalLabelWidth(signal);
                        if (labelWidth > 0) {
                            TerminalStyle.text(graphics, font, signal.label(), left, partY, labelWidth, mutedColor());
                        }
                        int wordX = left + labelWidth;
                        if (signal.tier() >= 0 && signal.tier() < PIPS) {
                            pips(graphics, wordX, partY + 1, signal.tier());
                            wordX += PIPS_WIDTH + 6;
                        }
                        int wordWidth = signalWordWidth(signal, inner);
                        if (signal.oneLine()) {
                            ThemedButton.slide(graphics, font, signal.word(), wordX, partY, wordWidth, textColor());
                        } else {
                            int lineY = partY;
                            for (net.minecraft.util.FormattedCharSequence line : font.split(signal.word(), wordWidth)) {
                                TerminalStyle.line(graphics, font, line, wordX, lineY, wordWidth, textColor());
                                lineY += LINE;
                            }
                        }
                        Component said = signal.tier() >= 0 && signal.tier() < PIPS ? pipsNarration(signal.word(), signal.tier()) : signal.word();
                        speak(signal.label().getString().isEmpty() ? said : Component.translatable("emeraldstreet.narration.value", signal.label(), said));
                    }
                    case Keys row -> {
                    }
                    case Sign sign -> {
                        int right = left + inner;
                        switch (sign.kind()) {
                            case SLIDE -> slideFrame(graphics, left, partY, right, partY + height);
                            case PACKET -> packetFrame(graphics, left, partY, right, partY + height);
                            case HAZARD -> hazardFrame(graphics, left, partY, right, partY + height, STRIPES);
                            case AWNING -> awningFrame(graphics, left, partY, right, partY + height, AWNING);
                            case CHART -> chartFrame(graphics, left, partY, right, partY + height);
                        }
                        int middle = left + inner / 2;
                        int lineY = partY + signTop(sign.kind());
                        int nameColor = sign.kind() == SignKind.HAZARD ? costColor() : upColor();
                        for (net.minecraft.util.FormattedCharSequence line : signLines(sign.name(), inner)) {
                            int lineWidth = font.width(line);
                            TerminalStyle.line(graphics, font, line, middle - lineWidth / 2, lineY, lineWidth, nameColor);
                            lineY += LINE;
                        }
                        switch (sign.picture()) {
                            case Sprouts sprouts -> sprouts(graphics, left + SIGN_SIDE, lineY, right - SIGN_SIDE, sprouts.stage(), Sprouts.RIPE);
                            case Route route -> route(graphics, left + SIGN_SIDE, lineY, right - SIGN_SIDE, route.legs(), route.at(),
                                    route.underway(), route.homeward());
                            case null -> {
                            }
                        }
                        if (sign.picture() != null) {
                            lineY += PICTURE_HEIGHT;
                        }
                        for (net.minecraft.util.FormattedCharSequence line : signLines(sign.tagline(), inner)) {
                            int lineWidth = font.width(line);
                            TerminalStyle.line(graphics, font, line, middle - lineWidth / 2, lineY, lineWidth, sign.taglineColor());
                            lineY += LINE;
                        }
                        speak(sign.said());
                    }
                    case Figures figures -> {
                        int half = inner / 2;
                        for (int i = 0; i < figures.names().size(); i++) {
                            int columnX = left + (i % 2) * half;
                            int rowY = partY + (i / 2) * LINE;
                            Table table = new Table(columnX, half - 8, Cell.left(0), Cell.right(font.width(figures.figures().get(i))));
                            table.cell(graphics, font, 0, rowY, figures.names().get(i), mutedColor());
                            table.cell(graphics, font, 1, rowY, figures.figures().get(i), textColor());
                        }
                    }
                }
                partY += height + gapAfter(index);
            }
        }

        int bottom() {
            return bottom;
        }
    }

    List<TerminalUpdate.Quote> positions() {
        return state().quotes().stream().filter(quote -> quote.owned() != 0).toList();
    }

    /** The last request sent that the server answers, so that its answer can sound like what it answers. */
    static TerminalAction lastSent;

    /** Every request goes through here. The server re-checks all of it. */
    static void send(TerminalAction action) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection != null) {
            if (!(action instanceof TerminalAction.AskRankings || action instanceof TerminalAction.AskStatement
                    || action instanceof TerminalAction.AskActivity || action instanceof TerminalAction.AskCompany
                    || action instanceof TerminalAction.ReadInbox || action instanceof TerminalAction.Close)) {
                // A page asks for its packet with every update, which has no answer of its own.
                lastSent = action;
            }
            connection.send(new ServerboundCustomPayloadPacket(action));
        }
    }
}
