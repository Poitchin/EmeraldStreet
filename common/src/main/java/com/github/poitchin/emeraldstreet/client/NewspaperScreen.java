package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.content.ModSounds;
import com.github.poitchin.emeraldstreet.market.Edition;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.News;
import com.github.poitchin.emeraldstreet.network.NewsText;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.LINE;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.PADDING;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.arrow;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.fitPanel;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.forNarrator;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.pageWidth;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.panelHeight;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.panelWidth;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.speak;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.startSpeaking;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.stopSpeaking;

/**
 * A paper, printed as a broadsheet of its own whatever the Terminal's theme: black ink on newsprint, with emerald only in the seal. The
 * front page has the masthead with the day and the lead story across the page; the stories under it are set in two columns, poured down
 * the left and then the right as a paper sets them, onto further pages behind a slimmer running head when they don't fit. The last page's
 * columns are balanced, so neither stands empty. The pages turn with the keys at the foot or the arrow keys, never by scrolling. Every word
 * comes from the edition's IDs, translated now, so it reads in whoever's language holds it.
 *
 * <p>It takes only the panel's size from {@link TerminalStyle}. Its sprites are under {@code textures/gui/sprites/newspaper/}, and its
 * inks are the constants below, which {@code TerminalThemeTest} measures against them.
 */
public final class NewspaperScreen extends Screen {
    /** The paper's ink, for every word but the dateline and what's said in passing. */
    static final int INK = 0xFF1F1C17;
    /** Grey ink: the dateline, the lead story's label, the page number and what's said in passing. */
    static final int GREY_INK = 0xFF5A5449;
    /** The arrows on good and bad news. The words stay in ink, as a paper prints them, and the arrow says which way. */
    static final int UP_INK = 0xFF1B6634;
    static final int DOWN_INK = 0xFFA1211A;
    /** The sheet's own colour, for a key's label while the key is inked under the mouse. */
    static final int NEWSPRINT = 0xFFEAE4D1;

    /** The sheet, nine-sliced, which reaches this far outside the panel like the Terminal's frame. */
    private static final Identifier SHEET = sprite("sheet");
    private static final Identifier FOLD = sprite("fold");
    private static final Identifier RULE = sprite("rule");
    private static final Identifier HEAVY_RULE = sprite("rule_heavy");
    private static final Identifier HAIRLINE = sprite("hairline");
    private static final Identifier COLUMN_RULE = sprite("column_rule");
    private static final Identifier ADVERT = sprite("advert");
    private static final Identifier KEY = sprite("key");
    private static final Identifier KEY_INKED = sprite("key_hover");
    private static final Identifier SEAL = sprite("seal");

    private static final int SHEET_OUTSIDE = 3;
    private static final int GUTTER = 10;
    private static final int MASTHEAD_SCALE = 2;
    /** The seal in the masthead's left ear and the Fold key in its right, level with the name, with this much room before it. */
    private static final int SEAL_SIZE = 14;
    private static final int KEY_HEIGHT = 14;
    private static final int EAR_GAP = 6;
    /** Below the panel's top: the name, the heavy rule under it, the dateline, the two light rules under that, and the stories. */
    private static final int NAME_TOP = 8;
    private static final int HEAVY_RULE_TOP = 26;
    private static final int DATELINE_TOP = 31;
    private static final int RULES_TOP = 41;
    private static final int BODY_TOP = 46;
    /** The running head of every page after the first: the seal, the name and the day on one line, over a heavy rule. */
    private static final int RUNNING_RULE_TOP = 24;
    private static final int RUNNING_BODY_TOP = 30;
    /** The foot of a paper of more than one page: a hairline, then the page keys and the page number. */
    private static final int FOOT_HEIGHT = KEY_HEIGHT + 5;
    /** Room before a story in a column, before a new heading, and before the advertisement, none at a column's top. */
    private static final int STORY_GAP = 3;
    private static final int SECTION_GAP = 6;
    private static final int ADVERT_GAP = 8;
    /** An advertisement's box: its double rule and the room inside it. */
    private static final int ADVERT_INSET = 6;

    private final Edition edition;
    private Button foldButton;
    private Button backButton;
    private Button nextButton;
    /** Each page's two columns of stories, poured by {@link #pour}. */
    private List<List<List<Story>>> pages = List.of();
    /** Each story's height in a column, and the room before it unless it starts one. */
    private int[] heights = {};
    private int[] gaps = {};
    private int leadHeight;
    private int bodyBottom;
    private int page;
    private boolean listening = true;
    private Component pageSaid = Component.empty();

    private NewspaperScreen(Edition edition) {
        super(Component.translatable("item.emeraldstreet.newspaper"));
        this.edition = edition;
    }

    /** Opens a paper. The client's entrypoint gives this to the paper item. */
    public static void open(Edition edition) {
        Minecraft.getInstance().gui.setScreen(new NewspaperScreen(edition));
    }

    private static Identifier sprite(String name) {
        return Constants.id("newspaper/" + name);
    }

    private static void draw(GuiGraphicsExtractor graphics, Identifier sprite, int x, int y, int width, int height) {
        if (graphics != null && width > 0 && height > 0) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, width, height);
        }
    }

    private int left() {
        return (width - panelWidth()) / 2;
    }

    private int top() {
        return (height - panelHeight()) / 2;
    }

    private int columnWidth() {
        return (pageWidth() - GUTTER) / 2;
    }

    @Override
    protected void init() {
        fitPanel(width, height);
        int right = left() + panelWidth() - PADDING;
        Component fold = Component.translatable("emeraldstreet.paper.fold");
        int foldWidth = Math.max(40, font.width(fold) + 12);
        foldButton = addRenderableWidget(new Key(right - foldWidth, top() + NAME_TOP, foldWidth, KEY_HEIGHT, fold, b -> onClose()));
        layOut();
        int keyY = top() + panelHeight() - PADDING - KEY_HEIGHT;
        Component back = Component.translatable("emeraldstreet.paper.back");
        Component next = Component.translatable("emeraldstreet.paper.next");
        int keyWidth = Math.max(40, Math.max(font.width(back), font.width(next)) + 12);
        backButton = addRenderableWidget(new Key(left() + PADDING, keyY, keyWidth, KEY_HEIGHT, back, b -> turn(-1)));
        nextButton = addRenderableWidget(new Key(right - keyWidth, keyY, keyWidth, KEY_HEIGHT, next, b -> turn(1)));
        page = Math.clamp(page, 0, pages.size() - 1);
        showKeys();
        listening = true;
    }

    /**
     * Measures every story and pours them into the pages' columns. The advertisement is filler, as a paper's are: it goes in where the
     * last page has room for it, and never takes a page of its own.
     */
    private void layOut() {
        leadHeight = measure(this::lead, pageWidth());
        List<Story> stories = stories();
        List<Story> news = stories.subList(0, stories.size() - 1);
        int withoutAdvert = pourAll(news).size();
        if (pourAll(stories).size() > withoutAdvert) {
            pages = pourAll(news);
        }
    }

    /** Pours the stories, first with the whole panel to fill, and again above the foot if they need more than one page. */
    private List<List<List<Story>>> pourAll(List<Story> stories) {
        heights = stories.stream().mapToInt(story -> measure(story.set(), columnWidth())).toArray();
        gaps = stories.stream().mapToInt(Story::gap).toArray();
        bodyBottom = top() + panelHeight() - PADDING;
        pages = pour(stories);
        if (pages.size() > 1) {
            bodyBottom -= FOOT_HEIGHT;
            pages = pour(stories);
        }
        return pages;
    }

    /** How tall what a column sets would be, set without ink. */
    private int measure(Consumer<Column> set, int width) {
        Column column = new Column(null, 0, 0, width);
        set.accept(column);
        return column.y();
    }

    /** The room each page leaves for its columns: under the lead story on the front page, under the running head after it. */
    private int columnsTop(int page) {
        return page == 0 ? top() + BODY_TOP + leadHeight : top() + RUNNING_BODY_TOP;
    }

    /**
     * Pours the stories down the left column and then the right, page after page, each story whole, and then balances the last page's
     * two columns at the shortest height they both fit under, so that the left is never the only one with anything in it.
     */
    private List<List<List<Story>>> pour(List<Story> stories) {
        List<int[]> breaks = new ArrayList<>();
        int from = 0;
        do {
            int room = bodyBottom - columnsTop(breaks.size());
            int middle = fill(from, room);
            int end = fill(middle, room);
            breaks.add(new int[] {from, middle, end});
            from = end;
        } while (from < stories.size());
        int[] last = breaks.getLast();
        int low = 0;
        int high = bodyBottom - columnsTop(breaks.size() - 1);
        while (low < high) {
            int height = (low + high) / 2;
            if (fill(fill(last[0], height), height) >= stories.size()) {
                high = height;
            } else {
                low = height + 1;
            }
        }
        last[1] = fill(last[0], high);
        List<List<List<Story>>> poured = new ArrayList<>();
        for (int p = 0; p < breaks.size(); p++) {
            int[] cut = breaks.get(p);
            poured.add(List.of(stories.subList(cut[0], cut[1]), stories.subList(cut[1], cut[2])));
        }
        return poured;
    }

    /** Where a column that starts at story {@code from} ends, given this much room: always at least one story, so a long one moves on. */
    private int fill(int from, int room) {
        int end = from;
        while (end < heights.length && (end == from || height(from, end + 1) <= room)) {
            end++;
        }
        return end;
    }

    /** How tall the stories from {@code from} up to {@code end} stand in one column, with the room between them. */
    private int height(int from, int end) {
        int total = 0;
        for (int i = from; i < end; i++) {
            total += heights[i] + (i == from ? 0 : gaps[i]);
        }
        return total;
    }

    private void turn(int pages) {
        int turned = Math.clamp(page + pages, 0, this.pages.size() - 1);
        if (turned != page) {
            page = turned;
            TerminalSounds.play(ModSounds.PAPER_TURNED);
            showKeys();
            listening = true;
        }
    }

    private void showKeys() {
        backButton.visible = page > 0;
        nextButton.visible = page < pages.size() - 1;
    }

    /** The arrow keys and Page Up and Down turn the pages, as the keys at the foot do. */
    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (key == InputConstants.KEY_LEFT || key == InputConstants.KEY_PAGEUP) {
            turn(-1);
            return true;
        }
        if (key == InputConstants.KEY_RIGHT || key == InputConstants.KEY_PAGEDOWN) {
            turn(1);
            return true;
        }
        return super.keyPressed(event);
    }

    /** Folding the paper, by its key or Escape, rustles it. */
    @Override
    public void onClose() {
        TerminalSounds.play(ModSounds.PAPER_FOLDED);
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public Component getNarrationMessage() {
        return pageSaid.getString().isEmpty() ? title : Component.translatable("emeraldstreet.narration.page", title, pageSaid);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int left = left();
        int top = top();
        int x = left + PADDING;
        int width = pageWidth();
        draw(graphics, SHEET, left - SHEET_OUTSIDE, top - SHEET_OUTSIDE, panelWidth() + 2 * SHEET_OUTSIDE, panelHeight() + 2 * SHEET_OUTSIDE);
        // The crease where the sheet was folded for the stand, across the front page's middle and under the words. The front page is
        // the sheet less its edge, and less the next page showing past it on the right.
        draw(graphics, FOLD, left - SHEET_OUTSIDE + 1, top + panelHeight() / 2 - 1, panelWidth() + 2, 2);
        boolean listen = listening;
        if (listen) {
            startSpeaking();
        }
        int columnsTop = columnsTop(page);
        if (page == 0) {
            masthead(graphics, x, top, width);
        } else {
            runningHead(graphics, x, top, width);
        }
        graphics.enableScissor(x, top + (page == 0 ? BODY_TOP : RUNNING_BODY_TOP), x + width, bodyBottom);
        if (page == 0) {
            lead(new Column(graphics, x, top + BODY_TOP, width));
        }
        int columnWidth = columnWidth();
        int bottom = columnsTop;
        List<List<Story>> columns = pages.get(page);
        for (int c = 0; c < columns.size(); c++) {
            Column column = new Column(graphics, x + c * (columnWidth + GUTTER), columnsTop, columnWidth);
            for (Story story : columns.get(c)) {
                if (column.y() > columnsTop) {
                    column.gap(story.gap());
                }
                story.set().accept(column);
            }
            bottom = Math.max(bottom, column.y());
        }
        if (!columns.get(1).isEmpty()) {
            draw(graphics, COLUMN_RULE, x + columnWidth + GUTTER / 2, columnsTop, 1, bottom + 1 - columnsTop);
        }
        graphics.disableScissor();
        if (pages.size() > 1) {
            foot(graphics, x, width);
        }
        if (listen) {
            listening = false;
            pageSaid = Component.literal(String.join(". ", stopSpeaking().stream().map(piece -> forNarrator(piece).getString()).toList()));
            scheduleNarration();
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    /**
     * The paper's name across the top in heavy type, twice the size where it fits between the seal and the Fold key, over a heavy rule,
     * and the day under it between that and two light rules.
     */
    private void masthead(GuiGraphicsExtractor graphics, int x, int top, int width) {
        int centre = x + width / 2;
        draw(graphics, SEAL, x, top + NAME_TOP, SEAL_SIZE, SEAL_SIZE);
        Component name = title.copy().withStyle(ChatFormatting.BOLD);
        int ears = 2 * (Math.max(SEAL_SIZE, foldButton.getWidth()) + EAR_GAP);
        if (font.width(name) * MASTHEAD_SCALE <= width - ears) {
            graphics.pose().pushMatrix();
            graphics.pose().translate(centre, top + NAME_TOP);
            graphics.pose().scale(MASTHEAD_SCALE, MASTHEAD_SCALE);
            graphics.text(font, name, -font.width(name) / 2, 0, INK, false);
            graphics.pose().popMatrix();
        } else {
            graphics.text(font, name, centre - font.width(name) / 2, top + NAME_TOP + 4, INK, false);
        }
        speak(title);
        draw(graphics, HEAVY_RULE, x, top + HEAVY_RULE_TOP, width, 2);
        Component dateline = Component.translatable("emeraldstreet.paper.dateline", edition.day());
        graphics.text(font, dateline, centre - font.width(dateline) / 2, top + DATELINE_TOP, GREY_INK, false);
        speak(dateline);
        draw(graphics, RULE, x, top + RULES_TOP, width, 1);
        draw(graphics, RULE, x, top + RULES_TOP + 2, width, 1);
    }

    /** Every page after the first: the seal, the paper's name and the day on one line beside the Fold key, over a heavy rule. */
    private void runningHead(GuiGraphicsExtractor graphics, int x, int top, int width) {
        draw(graphics, SEAL, x, top + NAME_TOP, SEAL_SIZE, SEAL_SIZE);
        int textY = top + NAME_TOP + (KEY_HEIGHT - 1 - 7) / 2;
        Component name = title.copy().withStyle(ChatFormatting.BOLD);
        int nameX = x + SEAL_SIZE + EAR_GAP;
        graphics.text(font, name, nameX, textY, INK, false);
        speak(title);
        Component day = Component.translatable("emeraldstreet.paper.running_day", edition.day());
        int dayRoom = foldButton.getX() - EAR_GAP - (nameX + font.width(name) + EAR_GAP);
        if (font.width(day) <= dayRoom) {
            graphics.text(font, day, nameX + font.width(name) + EAR_GAP, textY, GREY_INK, false);
            speak(day);
        }
        draw(graphics, HEAVY_RULE, x, top + RUNNING_RULE_TOP, width, 2);
    }

    /** The foot of a paper of more than one page: a hairline, the page number in the middle, and the keys to turn back and on. */
    private void foot(GuiGraphicsExtractor graphics, int x, int width) {
        draw(graphics, HAIRLINE, x, bodyBottom + 2, width, 1);
        Component number = Component.translatable("emeraldstreet.paper.page", page + 1, pages.size());
        int keyY = top() + panelHeight() - PADDING - KEY_HEIGHT;
        graphics.text(font, number, x + (width - font.width(number)) / 2, keyY + (KEY_HEIGHT - 1 - 7) / 2, GREY_INK, false);
        speak(number);
    }

    /** The lead story across the front page, or a quiet day's line, over a light rule. */
    private void lead(Column lead) {
        if (edition.headlines().isEmpty()) {
            lead.text(Component.translatable("emeraldstreet.paper.quiet"), INK);
        } else {
            News story = edition.headlines().getFirst();
            lead.text(Component.translatable("emeraldstreet.paper.lead"), GREY_INK);
            edition.openingOf(story).ifPresent(opening -> lead.text(headline(opening), GREY_INK));
            lead.text(printed(story).withStyle(ChatFormatting.BOLD), INK);
        }
        lead.gap(2).rule();
    }

    /**
     * Everything under the lead story, in the order it's read: the rest of the headlines and the Ministry's, the reports and who reports
     * today, the market's mood, the week's winner, and an advertisement. Each story is cut into the pieces a column may break between:
     * a heading stays with its first line, a story of three lines or fewer stays whole, and a longer one never leaves a line on its own.
     */
    private List<Story> stories() {
        List<Story> stories = new ArrayList<>();
        List<News> more = edition.headlines().size() > 1 ? edition.headlines().subList(1, edition.headlines().size()) : List.of();
        for (int i = 0; i < more.size(); i++) {
            News story = more.get(i);
            // A story's ending is set under its opening, in grey, as one story the column keeps together.
            List<Row> rows = new ArrayList<>();
            edition.openingOf(story).ifPresent(opening -> rows.addAll(rows(headline(opening), GREY_INK)));
            int opening = rows.size();
            rows.addAll(rows(printed(story), INK));
            cut(stories, i == 0 ? SECTION_GAP : STORY_GAP, i == 0 ? heading("emeraldstreet.paper.headlines") : null, rows, opening);
        }
        section(stories, "emeraldstreet.paper.ministry", edition.ministry().stream().map(story -> (Component) headline(story)).toList());
        if (more.isEmpty() && edition.ministry().isEmpty()) {
            story(stories, SECTION_GAP, null, List.of(Component.translatable("emeraldstreet.paper.nothing_else")), GREY_INK);
        }
        if (edition.reports().isEmpty()) {
            story(stories, SECTION_GAP, heading("emeraldstreet.paper.reports"),
                    List.of(Component.translatable("emeraldstreet.paper.no_reports")), GREY_INK);
        } else {
            section(stories, "emeraldstreet.paper.reports", edition.reports().stream()
                    .map(report -> (Component) marked(report.result(), NewsText.report(report.result(), report.line(), company(report)))).toList());
        }
        if (!edition.due().isEmpty()) {
            MutableComponent names = Component.empty();
            for (int i = 0; i < edition.due().size(); i++) {
                names.append(i == 0 ? Component.empty() : Component.literal(", ")).append(company(edition.due().get(i)));
            }
            story(stories, SECTION_GAP, heading("emeraldstreet.paper.due"), List.of(names), INK);
        }
        edition.mood().ifPresent(mood -> {
            List<Row> rows = new ArrayList<>(rows(marked(mood.direction(), Component.translatable("emeraldstreet.paper.mood." + mood.id())), INK));
            rows.addAll(rows(Component.translatable("emeraldstreet.paper.mood.since", Edition.dayOf(mood.step())), GREY_INK));
            cut(stories, SECTION_GAP, heading("emeraldstreet.paper.mood"), rows);
        });
        edition.winner().ifPresent(winner -> story(stories, SECTION_GAP, heading("emeraldstreet.paper.winner"),
                List.of(Component.translatable("emeraldstreet.paper.winner.text", winner.name(), Money.format(winner.profit()))), INK));
        Component advert = heading("emeraldstreet.paper.ad." + edition.advert());
        Component advertText = Component.translatable("emeraldstreet.paper.ad." + edition.advert() + ".text");
        stories.add(new Story(ADVERT_GAP, column -> column.advert(advert, advertText)));
        return stories;
    }

    /** A heading over its stories, the heading set with the first. */
    private void section(List<Story> stories, String heading, List<Component> lines) {
        for (int i = 0; i < lines.size(); i++) {
            story(stories, i == 0 ? SECTION_GAP : STORY_GAP, i == 0 ? heading(heading) : null, List.of(lines.get(i)), INK);
        }
    }

    private void story(List<Story> stories, int gap, Component heading, List<Component> texts, int ink) {
        List<Row> rows = new ArrayList<>();
        for (Component text : texts) {
            rows.addAll(rows(text, ink));
        }
        cut(stories, gap, heading, rows);
    }

    /** A text wrapped to a column's width, one row a line, the first carrying the whole text to be read out. */
    private List<Row> rows(Component text, int ink) {
        List<FormattedCharSequence> lines = font.split(text, columnWidth());
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            rows.add(new Row(lines.get(i), ink, i == 0 ? text : null, 0));
        }
        return rows;
    }

    /**
     * Cuts a story's rows into the pieces a column may break between: the heading with the first two lines' worth, the last two lines
     * together, and a story of three lines or fewer whole. The first piece has the story's gap before it, the rest none.
     */
    private void cut(List<Story> stories, int gap, Component heading, List<Row> lines) {
        cut(stories, gap, heading, lines, 0);
    }

    /** The same, with the first {@code together} lines (an ending's opening) kept with the two after them, as a heading is. */
    private void cut(List<Story> stories, int gap, Component heading, List<Row> lines, int together) {
        List<Row> rows = new ArrayList<>();
        if (heading != null) {
            List<FormattedCharSequence> cut = font.split(heading, columnWidth());
            rows.add(new Row(cut.isEmpty() ? FormattedCharSequence.EMPTY : cut.getFirst(), INK, heading, 1));
        }
        rows.addAll(lines);
        int first = heading == null ? 0 : 1;
        int n = lines.size();
        List<Integer> breaks = new ArrayList<>();
        if (n > 3) {
            for (int i = first + together + 2; i <= first + n - 2; i++) {
                breaks.add(i);
            }
        }
        int from = 0;
        for (int end : breaks) {
            List<Row> piece = List.copyOf(rows.subList(from, end));
            stories.add(new Story(from == 0 ? gap : 0, column -> piece.forEach(column::row)));
            from = end;
        }
        List<Row> piece = List.copyOf(rows.subList(from, rows.size()));
        stories.add(new Story(from == 0 ? gap : 0, column -> piece.forEach(column::row)));
    }

    private int height(Component text, int width) {
        return font.split(text, width).size() * LINE;
    }

    private static MutableComponent heading(String key) {
        return Component.translatable(key).withStyle(ChatFormatting.BOLD);
    }

    /**
     * A headline as this paper prints it: a story's opening that hadn't ended when it went to print marked as developing, and an ending
     * as the reply to its opening.
     */
    private MutableComponent printed(News story) {
        if (edition.developing(story)) {
            return marked(story.direction(), Component.translatable("emeraldstreet.paper.developing", NewsText.of(story.id(), story.args(), story.wording())));
        }
        return edition.openingOf(story).isPresent()
                ? marked(story.direction(), Component.translatable("emeraldstreet.paper.reply", NewsText.of(story.id(), story.args(), story.wording())))
                : headline(story);
    }

    private static MutableComponent headline(News story) {
        return marked(story.direction(), NewsText.of(story.id(), story.args(), story.wording()));
    }

    /** Text after the arrow for its direction, the arrow in the ink for good or bad news and the words left in ink. */
    private static MutableComponent marked(double direction, Component text) {
        return Component.empty().append(Component.literal(arrow(direction)).withColor(arrowInk(direction) & 0xFFFFFF)).append(text);
    }

    private static Component company(Edition.Filing filing) {
        return Component.translatableWithFallback(filing.name(), filing.name().isEmpty() ? filing.ticker() : filing.name());
    }

    private static int arrowInk(double direction) {
        return direction > 0 ? UP_INK : direction < 0 ? DOWN_INK : INK;
    }

    /** One piece of a column, set whole: the room before it unless it starts the column, and how it's set. */
    private record Story(int gap, Consumer<Column> set) {
    }

    /** One line of a story as wrapped, with the whole text to read out on its first line, and any room under it. */
    private record Row(FormattedCharSequence line, int ink, Component said, int under) {
    }

    /**
     * Type set in a column of the page: wrapped to its width, in the paper's inks and never with a shadow, and read out as printed.
     * Without graphics it sets nothing and says nothing, and only measures.
     */
    private final class Column {
        private final GuiGraphicsExtractor graphics;
        private final int x;
        private final int width;
        private int y;

        Column(GuiGraphicsExtractor graphics, int x, int y, int width) {
            this.graphics = graphics;
            this.x = x;
            this.y = y;
            this.width = width;
        }

        /** Text wrapped to the column's width. */
        Column text(Component text, int ink) {
            for (FormattedCharSequence line : font.split(text, width)) {
                if (graphics != null) {
                    graphics.text(font, line, x, y, ink, false);
                }
                y += LINE;
            }
            say(text);
            return this;
        }

        /** One line of a story, already wrapped. */
        Column row(Row row) {
            if (graphics != null) {
                graphics.text(font, row.line(), x, y, row.ink(), false);
            }
            y += LINE + row.under();
            if (row.said() != null) {
                say(row.said());
            }
            return this;
        }

        /** Text wrapped to the column's width, each line set in the middle of it. */
        Column centred(Component text, int ink) {
            for (FormattedCharSequence line : font.split(text, width)) {
                if (graphics != null) {
                    graphics.text(font, line, x + (width - font.width(line)) / 2, y, ink, false);
                }
                y += LINE;
            }
            say(text);
            return this;
        }

        /** An advertisement, boxed in a double rule across the column and set in the middle, as advertisements are. */
        Column advert(Component heading, Component text) {
            int inner = width - 2 * ADVERT_INSET;
            int boxHeight = height(heading, inner) + height(text, inner) + 2 * ADVERT_INSET - 2;
            draw(graphics, ADVERT, x, y, width, boxHeight);
            new Column(graphics, x + ADVERT_INSET, y + ADVERT_INSET, inner).centred(heading, INK).centred(text, INK);
            y += boxHeight;
            return this;
        }

        Column gap(int pixels) {
            y += pixels;
            return this;
        }

        /** A light rule across the column, with a little room on each side. */
        Column rule() {
            draw(graphics, HAIRLINE, x, y + 1, width, 1);
            y += 4;
            return this;
        }

        int y() {
            return y;
        }

        private void say(Component text) {
            if (graphics != null) {
                speak(text);
            }
        }
    }

    /**
     * A key printed on the paper: a box ruled in ink with a grey shadow, inked solid with its label printed out of it under the mouse or
     * the keyboard. It makes no click of its own, as what it does rustles the paper, and stays a {@link Button} for focus, keyboard
     * navigation and narration.
     */
    private static final class Key extends Button {
        Key(int x, int y, int width, int height, Component label, OnPress onPress) {
            super(x, y, width, height, label, onPress, DEFAULT_NARRATION);
        }

        @Override
        public void playDownSound(SoundManager manager) {
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
            boolean inked = isHoveredOrFocused();
            draw(graphics, inked ? KEY_INKED : KEY, getX(), getY(), getWidth(), getHeight());
            // The box is a pixel short of the key on the right and at the bottom, where its shadow is.
            Font font = Minecraft.getInstance().font;
            Component label = getMessage();
            graphics.text(font, label, getX() + (getWidth() - 1 - font.width(label)) / 2, getY() + (getHeight() - 1 - 7) / 2,
                    inked ? NEWSPRINT : INK, false);
        }
    }
}
