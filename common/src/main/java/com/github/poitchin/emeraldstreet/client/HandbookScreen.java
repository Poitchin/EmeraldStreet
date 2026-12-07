package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.content.ModSounds;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.PageButton;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.text.Collator;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.LINE;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.PADDING;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.fitPanel;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.forNarrator;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.panelHeight;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.panelWidth;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.speak;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.startSpeaking;
import static com.github.poitchin.emeraldstreet.client.TerminalStyle.stopSpeaking;

/**
 * The Trader's Handbook, lying open: two pages a spread, in ink on cream whatever the Terminal's theme. The front page has the title and
 * the contents, then a chapter for each part of the game with every term the Terminal explains, the index A to Z and the small print.
 * As in a dictionary with thumb tabs, typing a letter turns to it in the index. Pages turn with the keys at the foot or the arrow keys, never by scrolling; an entry is
 * kept whole on one page unless it's longer than a page, when it carries on under its name again. Every word is a lang line read now, so
 * the book says what the tooltips say, in whoever's language holds it, and the client keeps nothing once it's closed.
 *
 * <p>It takes only the panel's size from {@link TerminalStyle}. Its sprites are under {@code textures/gui/sprites/handbook/}, and its
 * inks are the constants below, which {@code TerminalThemeTest} measures against them.
 */
public final class HandbookScreen extends Screen {
    /** The book's ink, for every word but what's said in passing. */
    static final int INK = 0xFF2B2116;
    /** Grey ink: the subtitle, page numbers, help lines and a heading carried on from the page before. */
    static final int GREY_INK = 0xFF5D5240;
    /** Links, which are underlined as well, so their colour is never all that says so. */
    static final int LINK_INK = 0xFF1B5530;
    /** The page's own colour, as its sprite's. */
    static final int PAGE = 0xFFFDF8EC;
    /** Behind a link under the mouse. */
    static final int FIELD = 0xFFE8DCBC;

    private static final Identifier COVER = sprite("cover");
    private static final Identifier PAGE_SHEET = sprite("page");
    private static final Identifier SPINE = sprite("spine");
    private static final Identifier RULE = sprite("rule");

    /** The cloth showing round the pages, outside the panel like the Terminal's frame. */
    private static final int COVER_OUTSIDE = 4;
    /** The fold between the pages, and the room the text keeps from it. */
    private static final int SPINE_WIDTH = 8;
    /** The fold as drawn, over the room between the two pages' text and the cover above and below it. */
    private static final int FOLD_WIDTH = 24;
    /** A vanilla book's arrows, which turn the pages. */
    private static final int ARROW_WIDTH = 23;
    private static final int ARROW_HEIGHT = 13;
    /** Vanilla's Done button, under the book, and the room between it and the book and round them both. */
    private static final int DONE_WIDTH = 200;
    private static final int DONE_HEIGHT = 20;
    private static final int DONE_GAP = 3;
    /** The foot of each page: its page number and its arrow. */
    private static final int FOOT_HEIGHT = ARROW_HEIGHT + 5;
    /** Room before an entry, none at a page's top. */
    private static final int ENTRY_GAP = 5;
    /** Room under a chapter's heading, where its rule is. */
    private static final int HEADING_UNDER = 5;
    /** Room before an explainer or a chapter's first entry, and between an explainer's paragraphs and the lines of an entry. */
    private static final int PIECE_GAP = 8;
    private static final int PARAGRAPH_GAP = 4;
    /** The fewest lines of a paragraph on either side of a page turn. */
    private static final int TURN_LINES = 2;
    /** How far an explainer sits in from its chapter in the contents, and a linked term under "See also". */
    private static final int INDENT = 8;
    /** Room before a letter of the index, none at a page's top. */
    private static final int LETTER_GAP = 4;
    private static final String FRONT = "front";
    private static final String FOREWORD = "foreword";
    private static final String STREET_TALK = "street_talk";
    private static final String INDEX = "index";
    private static final String SMALL_PRINT = "small_print";
    /** The index's letters, as {@code letter.M}. */
    private static final String LETTER = "letter.";

    private Button backButton;
    private Button nextButton;
    /** Each page's rows, poured by {@link #pour}, and the page each link's target starts on. */
    private List<List<Row>> pages = List.of();
    private final Map<String, Integer> anchors = new HashMap<>();
    /** The chapters with something in them, in the book's order, for the number keys. */
    private final List<Glossary.Chapter> chapters = Arrays.stream(Glossary.Chapter.values())
            .filter(chapter -> chapter != Glossary.Chapter.NONE).toList();
    /** Where the links on screen were last drawn, for the mouse. */
    private final List<Link> links = new ArrayList<>();
    /** The spreads left by following links, for Backspace. */
    private final Deque<Integer> history = new ArrayDeque<>();
    private int spread;
    private int numberRoom;
    private boolean listening = true;
    private Component pageSaid = Component.empty();

    private HandbookScreen() {
        super(Component.translatable("item.emeraldstreet.traders_handbook"));
    }

    /** Opens the handbook at its front page. The client's entrypoint gives this to the handbook item. */
    public static void open() {
        Minecraft.getInstance().gui.setScreen(new HandbookScreen());
    }

    private static Identifier sprite(String name) {
        return Constants.id("handbook/" + name);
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
        return (height - bookHeight() - DONE_GAP - DONE_HEIGHT - 2 * COVER_OUTSIDE) / 2 + COVER_OUTSIDE;
    }

    /** As tall as the Terminal's panel, or shorter on a screen that would leave no room for Done under it. */
    private int bookHeight() {
        return Math.min(panelHeight(), height - DONE_HEIGHT - 2 * COVER_OUTSIDE - DONE_GAP - 4);
    }

    private int pageX(int side) {
        return left() + side * (panelWidth() / 2);
    }

    /** Where a page's text starts: the outer margin on the left page, past the spine on the right. */
    private int textX(int side) {
        return pageX(side) + PADDING + side * SPINE_WIDTH / 2;
    }

    private int textWidth() {
        return panelWidth() / 2 - 2 * PADDING - SPINE_WIDTH / 2;
    }

    private int bodyTop() {
        return top() + PADDING;
    }

    private int bodyBottom() {
        return top() + bookHeight() - PADDING - FOOT_HEIGHT;
    }

    private int footY() {
        return top() + bookHeight() - PADDING - ARROW_HEIGHT;
    }

    @Override
    protected void init() {
        fitPanel(width, height);
        numberRoom = font.width("000") + 4;
        // A vanilla book's own arrows and Done. The arrows are silent, as turning plays its own sound however it's done.
        backButton = addRenderableWidget(new PageButton(textX(0), footY(), false, b -> turn(-1), false));
        nextButton = addRenderableWidget(new PageButton(textX(1) + textWidth() - ARROW_WIDTH, footY(), true, b -> turn(1), false));
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds((width - DONE_WIDTH) / 2, top() + bookHeight() + COVER_OUTSIDE + DONE_GAP, DONE_WIDTH, DONE_HEIGHT).build());
        pour(blocks());
        spread = Math.clamp(spread, 0, spreads() - 1);
        showKeys();
        listening = true;
    }

    /** What the book holds, in order: the front page, the foreword, each chapter, Street Talk, the index and the small print. */
    private List<Block> blocks() {
        List<Block> blocks = new ArrayList<>();
        List<Row> front = new ArrayList<>();
        front.addAll(wrap(title.copy().withStyle(ChatFormatting.BOLD), INK, Kind.CENTRED, null, 2));
        front.addAll(wrap(Component.translatable("emeraldstreet.handbook.subtitle"), GREY_INK, Kind.CENTRED, null, 6));
        front.addAll(wrap(Component.translatable("emeraldstreet.handbook.issued").withStyle(ChatFormatting.ITALIC), GREY_INK, Kind.CENTRED,
                null, 10));
        front.addAll(heading(Component.translatable("emeraldstreet.handbook.contents")));
        front.addAll(wrap(Component.translatable("emeraldstreet.handbook.foreword"), LINK_INK, Kind.TEXT, FOREWORD, 1));
        blocks.add(new Block(List.of(FRONT), true, 0, front, List.of(), false));
        // Each line of the contents is its own block, so one too long for its line is never broken over two pages.
        for (Glossary.Chapter chapter : chapters) {
            contents(blocks, chapterTitle(chapter), "chapter." + chapterId(chapter), 0);
            for (Handbook.Piece piece : pieces(chapter)) {
                contents(blocks, piece.title(), pieceId(piece), INDENT);
            }
        }
        contents(blocks, Component.translatable("emeraldstreet.handbook.street_talk"), STREET_TALK, 0);
        contents(blocks, Component.translatable("emeraldstreet.handbook.index"), INDEX, 0);
        contents(blocks, Component.translatable("emeraldstreet.handbook.small_print"), SMALL_PRINT, 0);
        foreword(blocks);
        for (Glossary.Chapter chapter : chapters) {
            chapter(blocks, chapter);
        }
        streetTalk(blocks);
        List<Listed> all = new ArrayList<>();
        Arrays.stream(Glossary.values()).filter(term -> term.chapter() != Glossary.Chapter.NONE)
                .forEach(term -> all.add(new Listed(term.term(), entryId(term))));
        Arrays.stream(Handbook.Piece.values()).forEach(piece -> all.add(new Listed(piece.title(), pieceId(piece))));
        Arrays.stream(Handbook.Slang.values()).forEach(slang -> all.add(new Listed(slang.term(), slangId(slang))));
        all.sort(alphabetically());
        // The index, a letter at a time: each letter's heading goes with its first name, so it's never alone at a page's foot.
        boolean first = true;
        String letter = "";
        for (Listed listed : all) {
            List<Row> rows = new ArrayList<>();
            List<String> named = new ArrayList<>();
            if (first) {
                rows.addAll(heading(Component.translatable("emeraldstreet.handbook.index")));
                rows.addAll(wrap(Component.translatable("emeraldstreet.handbook.index_help"), GREY_INK, Kind.TEXT, null, 4));
                named.add(INDEX);
            }
            String initial = initial(listed.name().getString());
            int gap = 0;
            if (!initial.equals(letter)) {
                letter = initial;
                rows.addAll(wrap(Component.literal(letter).withStyle(ChatFormatting.BOLD), INK, Kind.LETTER, null, 1));
                named.add(LETTER + letter);
                gap = first ? 0 : LETTER_GAP;
            }
            rows.addAll(wrap(listed.name(), LINK_INK, Kind.TEXT, listed.target(), 1));
            blocks.add(new Block(named, first, gap, rows, List.of(), false));
            first = false;
        }
        List<Row> small = new ArrayList<>(heading(Component.translatable("emeraldstreet.handbook.small_print")));
        small.addAll(wrap(Component.translatable("emeraldstreet.prospectus.advice.text"), INK, Kind.TEXT, null, 0));
        blocks.add(new Block(List.of(SMALL_PRINT), true, 0, small, List.of(), false));
        return blocks;
    }

    private void contents(List<Block> blocks, Component name, String target, int indent) {
        blocks.add(new Block(List.of(), false, 0, wrap(name, LINK_INK, Kind.TEXT, target, 1, indent), List.of(), false));
    }

    private void foreword(List<Block> blocks) {
        List<Row> rows = new ArrayList<>(heading(Component.translatable("emeraldstreet.handbook.foreword")));
        for (int p = 1; p <= Handbook.FOREWORD_PARAGRAPHS; p++) {
            rows.addAll(wrap(Component.translatable("emeraldstreet.handbook.foreword." + p), INK, Kind.TEXT, null, 0));
            blocks.add(new Block(p == 1 ? List.of(FOREWORD) : List.of(), p == 1, p == 1 ? 0 : PARAGRAPH_GAP, rows, List.of(), true));
            rows = new ArrayList<>();
        }
    }

    /** The slang at the back, A to Z in the reader's language. */
    private void streetTalk(List<Block> blocks) {
        List<Row> intro = new ArrayList<>(heading(Component.translatable("emeraldstreet.handbook.street_talk")));
        intro.addAll(wrap(Component.translatable("emeraldstreet.handbook.street_talk.intro").withStyle(ChatFormatting.ITALIC), GREY_INK,
                Kind.TEXT, null, 0));
        blocks.add(new Block(List.of(STREET_TALK), true, 0, intro, List.of(), false));
        boolean first = true;
        for (Handbook.Slang slang : Arrays.stream(Handbook.Slang.values())
                .sorted(Comparator.comparing(slang -> slang.term().getString(), collator())).toList()) {
            List<Row> rows = new ArrayList<>(wrap(slang.term().copy().withStyle(ChatFormatting.BOLD), INK, Kind.TERM, null, 1));
            rows.addAll(wrap(slang.text(), INK, Kind.TEXT, null, 0));
            blocks.add(new Block(List.of(slangId(slang)), false, first ? PIECE_GAP : ENTRY_GAP, rows, List.of(), false));
            first = false;
        }
    }

    private static String slangId(Handbook.Slang slang) {
        return "slang." + slang.id();
    }

    /**
     * A chapter: its heading and introduction, then its explainers, whose paragraphs run on from page to page as in any book,
     * with the terms it leans on linked under it, then its entries, each kept whole. A heading goes with what follows it, so it's never
     * alone at a page's foot.
     */
    private void chapter(List<Block> blocks, Glossary.Chapter chapter) {
        List<Row> intro = new ArrayList<>(heading(chapterTitle(chapter)));
        intro.addAll(wrap(Component.translatable("emeraldstreet.handbook.chapter." + chapterId(chapter) + ".intro")
                .withStyle(ChatFormatting.ITALIC), GREY_INK, Kind.TEXT, null, 0));
        blocks.add(new Block(List.of("chapter." + chapterId(chapter)), true, 0, intro, List.of(), false));
        for (Handbook.Piece piece : pieces(chapter)) {
            for (int p = 1; p <= piece.paragraphs(); p++) {
                List<Row> rows = new ArrayList<>();
                List<String> named = List.of();
                if (p == 1) {
                    named = List.of(pieceId(piece));
                    rows.addAll(wrap(piece.title().copy().withStyle(ChatFormatting.BOLD), INK, Kind.TERM, null, 2));
                }
                rows.addAll(wrap(piece.paragraph(p), INK, Kind.TEXT, null, 0));
                blocks.add(new Block(named, false, p == 1 ? PIECE_GAP : PARAGRAPH_GAP, rows, List.of(), true));
            }
            List<Row> see = new ArrayList<>(wrap(Component.translatable("emeraldstreet.handbook.see_also"), GREY_INK, Kind.TEXT, null, 1));
            for (Glossary term : piece.see()) {
                see.addAll(wrap(term.term(), LINK_INK, Kind.TEXT, entryId(term), 1, INDENT));
            }
            blocks.add(new Block(List.of(), false, PARAGRAPH_GAP, see, List.of(), false));
        }
        boolean firstEntry = true;
        for (Glossary term : terms(chapter)) {
            List<Row> carried = wrap(Component.translatable("emeraldstreet.handbook.continued", term.term())
                    .withStyle(ChatFormatting.BOLD), GREY_INK, Kind.TERM, null, 0);
            blocks.add(new Block(List.of(entryId(term)), false, firstEntry ? PIECE_GAP : ENTRY_GAP, entry(term), carried, false));
            firstEntry = false;
        }
    }

    private static List<Handbook.Piece> pieces(Glossary.Chapter chapter) {
        return Arrays.stream(Handbook.Piece.values()).filter(piece -> piece.chapter() == chapter).toList();
    }

    private static String pieceId(Handbook.Piece piece) {
        return "piece." + piece.id();
    }

    private static List<Glossary> terms(Glossary.Chapter chapter) {
        return Arrays.stream(Glossary.values()).filter(term -> term.chapter() == chapter).toList();
    }

    private static String chapterId(Glossary.Chapter chapter) {
        return chapter.name().toLowerCase(Locale.ROOT);
    }

    private static Component chapterTitle(Glossary.Chapter chapter) {
        return Component.translatable("emeraldstreet.handbook.chapter." + chapterId(chapter));
    }

    private static String entryId(Glossary term) {
        return "entry." + term.name().toLowerCase(Locale.ROOT);
    }

    /** The letter a name is filed under: its first letter, without accents, in capitals. Empty when it has none. */
    private static String initial(String name) {
        String plain = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return plain.codePoints().filter(Character::isLetter).limit(1)
                .mapToObj(c -> new String(Character.toChars(c)).toUpperCase(Locale.ROOT)).findFirst().orElse("");
    }

    /** A–Z in the reader's language, as its own dictionaries sort. */
    private static Collator collator() {
        String code = Minecraft.getInstance().getLanguageManager().getSelected();
        Collator collator = Collator.getInstance(Locale.forLanguageTag(code.replace('_', '-')));
        collator.setStrength(Collator.PRIMARY);
        return collator;
    }

    private static Comparator<Listed> alphabetically() {
        return Comparator.comparing(listed -> listed.name().getString(), collator());
    }

    /**
     * An entry: the term in bold, then the line its tooltip says, then the entry's own body and the book's remark in the margin, where
     * the book has them.
     */
    private List<Row> entry(Glossary term) {
        List<Row> rows = new ArrayList<>(wrap(term.term().copy().withStyle(ChatFormatting.BOLD), INK, Kind.TERM, null, 1));
        Component opening = term.handbookText();
        boolean body = Language.getInstance().has(term.entryKey());
        if (opening != null) {
            rows.addAll(wrap(opening, INK, Kind.TEXT, null, body ? PARAGRAPH_GAP : 0));
        }
        if (body) {
            rows.addAll(wrap(term.entry(), INK, Kind.TEXT, null, 0));
        }
        if (Language.getInstance().has(term.asideKey())) {
            rows.set(rows.size() - 1, rows.getLast().under(PARAGRAPH_GAP));
            rows.addAll(wrap(Component.translatable(term.asideKey()).withStyle(ChatFormatting.ITALIC), GREY_INK, Kind.TEXT, null, 0));
        }
        return rows;
    }

    /** A chapter's heading, over a rule. */
    private List<Row> heading(Component text) {
        return wrap(text.copy().withStyle(ChatFormatting.BOLD), INK, Kind.HEADING, null, HEADING_UNDER);
    }

    /**
     * Text wrapped to the page, a link narrower by the room its page number takes on the right. The whole text is read out with its first
     * line, and the room asked for goes under its last.
     */
    private List<Row> wrap(Component text, int ink, Kind kind, String link, int under) {
        return wrap(text, ink, kind, link, under, 0);
    }

    /** The same, set in from the left by {@code indent}. */
    private List<Row> wrap(Component text, int ink, Kind kind, String link, int under, int indent) {
        Component shown = link == null ? text : text.copy().withStyle(ChatFormatting.UNDERLINE);
        List<FormattedCharSequence> lines = font.split(shown, textWidth() - indent - (link == null ? 0 : numberRoom));
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            boolean last = i == lines.size() - 1;
            rows.add(new Row(lines.get(i), ink, i == 0 ? text : null, 0, last ? under : 0, link, i == 0 && link != null, kind, indent));
        }
        return rows;
    }

    /**
     * Pours the blocks onto pages: each starts a new page if it asks to, and goes whole onto the next page when it doesn't fit on this
     * one. A block longer than a whole page is broken between lines instead, carrying on under its name on the next, but only once at
     * least two of its lines are on this page, so a heading is never left alone at the foot. A block that flows is broken wherever the
     * page ends, see {@link #fitting}.
     */
    private void pour(List<Block> blocks) {
        anchors.clear();
        List<List<Row>> poured = new ArrayList<>();
        List<Row> page = new ArrayList<>();
        int room = bodyBottom() - bodyTop();
        int y = 0;
        Deque<Block> waiting = new ArrayDeque<>(blocks);
        while (!waiting.isEmpty()) {
            Block block = waiting.removeFirst();
            if (block.flows()) {
                boolean fresh = page.isEmpty() || block.newPage();
                int fit = fitting(block.rows(), room - (fresh ? 0 : y + block.gap()));
                if (fit == 0 && !fresh) {
                    poured.add(page);
                    page = new ArrayList<>();
                    y = 0;
                    fit = fitting(block.rows(), room);
                }
                if (fit < block.rows().size() && fit > 0) {
                    waiting.addFirst(block.from(fit));
                    block = block.upTo(fit);
                }
            }
            int gap = page.isEmpty() ? 0 : block.gap();
            int whole = height(block.rows());
            boolean moveOn = !page.isEmpty() && (block.newPage()
                    || y + gap + whole > room && (whole <= room || y + gap + height(block.rows().subList(0, Math.min(3, block.rows().size()))) > room));
            if (moveOn) {
                poured.add(page);
                page = new ArrayList<>();
                y = 0;
                gap = 0;
            }
            for (String anchor : block.anchors()) {
                anchors.put(anchor, poured.size());
            }
            for (int i = 0; i < block.rows().size(); i++) {
                Row row = block.rows().get(i).above(i == 0 ? gap : 0);
                int needed = row.height();
                if (isHeading(row)) {
                    int j = i + 1;
                    while (j < block.rows().size() && isHeading(block.rows().get(j))) {
                        needed += block.rows().get(j).height();
                        j++;
                    }
                    if (j < block.rows().size()) {
                        needed += block.rows().get(j).height();
                    }
                }
                if (y + needed > room && !page.isEmpty()) {
                    poured.add(page);
                    page = new ArrayList<>();
                    y = 0;
                    row = row.above(0);
                    if (!isHeading(row)) {
                        page.addAll(block.carried());
                        y += height(block.carried());
                    }
                }
                page.add(row);
                y += row.height();
            }
        }
        if (!page.isEmpty()) {
            poured.add(page);
        }
        pages = poured;
    }

    /**
     * How many of a flowing block's rows go on a page with this much room: all that fit, but with at least {@link #TURN_LINES} lines of
     * its text on each side of the page turn. 0 when that can't be done, and the block moves to the next page.
     */
    private static int fitting(List<Row> rows, int room) {
        int fit = 0;
        for (int y = 0; fit < rows.size() && y + rows.get(fit).height() <= room; fit++) {
            y += rows.get(fit).height();
        }
        if (fit == rows.size()) {
            return fit;
        }
        int headings = (int) rows.stream().filter(HandbookScreen::isHeading).count();
        fit = Math.min(fit, rows.size() - TURN_LINES);
        return fit >= headings + TURN_LINES ? fit : 0;
    }

    private static boolean isHeading(Row row) {
        return row.kind() == Kind.HEADING || row.kind() == Kind.LETTER || row.kind() == Kind.TERM;
    }

    private static int height(List<Row> rows) {
        return rows.stream().mapToInt(Row::height).sum();
    }

    private int spreads() {
        return Math.max(1, (pages.size() + 1) / 2);
    }

    /** Turns to a spread, with the page-turn sound, remembering where the reader was when they followed a link there. */
    private void turnTo(int to, boolean remember) {
        int turned = Math.clamp(to, 0, spreads() - 1);
        if (turned != spread) {
            if (remember) {
                history.push(spread);
            }
            spread = turned;
            TerminalSounds.play(ModSounds.PAPER_TURNED);
            showKeys();
            listening = true;
        }
    }

    private void turn(int spreads) {
        turnTo(spread + spreads, false);
    }

    private void follow(String target) {
        Integer page = anchors.get(target);
        if (page != null) {
            turnTo(page / 2, true);
        }
    }

    private void showKeys() {
        backButton.visible = spread > 0;
        nextButton.visible = spread < spreads() - 1;
    }

    /**
     * The arrow keys and Page Up and Down turn the pages, Home goes to the front page and End to the index, the number keys to the
     * chapters and then Street Talk, and Backspace back along the links followed and the letters typed.
     */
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
        if (key == InputConstants.KEY_HOME) {
            follow(FRONT);
            return true;
        }
        if (key == InputConstants.KEY_END) {
            follow(INDEX);
            return true;
        }
        if (key == InputConstants.KEY_BACKSPACE) {
            if (!history.isEmpty()) {
                turnTo(history.pop(), false);
            }
            return true;
        }
        if (key >= InputConstants.KEY_1 && key < InputConstants.KEY_1 + chapters.size()) {
            follow("chapter." + chapterId(chapters.get(key - InputConstants.KEY_1)));
            return true;
        }
        if (key == InputConstants.KEY_1 + chapters.size() && chapters.size() < 9) {
            follow(STREET_TALK);
            return true;
        }
        return super.keyPressed(event);
    }

    /**
     * A letter typed turns to it in the index, as a dictionary's thumb tabs do, or to the next letter that has anything filed under it.
     * Backspace comes back.
     */
    @Override
    public boolean charTyped(CharacterEvent event) {
        String typed = initial(new String(Character.toChars(event.codepoint())));
        if (typed.isEmpty()) {
            return super.charTyped(event);
        }
        Collator collator = collator();
        String nearest = null;
        String last = null;
        for (String anchor : anchors.keySet()) {
            if (anchor.startsWith(LETTER)) {
                String letter = anchor.substring(LETTER.length());
                if (collator.compare(letter, typed) >= 0 && (nearest == null || collator.compare(letter, nearest) < 0)) {
                    nearest = letter;
                }
                if (last == null || collator.compare(letter, last) > 0) {
                    last = letter;
                }
            }
        }
        String to = nearest != null ? nearest : last;
        if (to != null) {
            follow(LETTER + to);
        }
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            for (Link link : List.copyOf(links)) {
                if (link.contains(event.x(), event.y())) {
                    follow(link.target());
                    return true;
                }
            }
        }
        return false;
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
        int half = panelWidth() / 2;
        draw(graphics, COVER, left - COVER_OUTSIDE, top - COVER_OUTSIDE, panelWidth() + 2 * COVER_OUTSIDE, bookHeight() + 2 * COVER_OUTSIDE);
        draw(graphics, PAGE_SHEET, left, top, half, bookHeight());
        draw(graphics, PAGE_SHEET, left + half, top, panelWidth() - half, bookHeight());
        draw(graphics, SPINE, left + half - FOLD_WIDTH / 2, top - COVER_OUTSIDE, FOLD_WIDTH, bookHeight() + 2 * COVER_OUTSIDE);
        boolean listen = listening;
        if (listen) {
            startSpeaking();
        }
        links.clear();
        for (int side = 0; side < 2; side++) {
            int index = 2 * spread + side;
            if (index >= pages.size()) {
                continue;
            }
            List<Row> rows = pages.get(index);
            int y = bodyTop();
            int linkX = 0;
            int linkY = 0;
            int linkWidth = 0;
            int linkEndY = 0;
            String linkTarget = null;
            for (Row row : rows) {
                y += row.above();
                if (row.link() != null) {
                    int rowX = textX(side) + row.indent();
                    int rowWidth = textWidth() - row.indent();
                    if (linkTarget != null && !row.linkStart() && row.link().equals(linkTarget)) {
                        linkEndY = y + LINE;
                    } else {
                        if (linkTarget != null) {
                            addLink(graphics, linkX, linkY, linkWidth, linkEndY - linkY, linkTarget, mouseX, mouseY);
                        }
                        linkX = rowX;
                        linkY = y;
                        linkWidth = rowWidth;
                        linkEndY = y + LINE;
                        linkTarget = row.link();
                    }
                } else if (linkTarget != null) {
                    addLink(graphics, linkX, linkY, linkWidth, linkEndY - linkY, linkTarget, mouseX, mouseY);
                    linkTarget = null;
                }
                y += LINE + row.under();
            }
            if (linkTarget != null) {
                addLink(graphics, linkX, linkY, linkWidth, linkEndY - linkY, linkTarget, mouseX, mouseY);
            }
            y = bodyTop();
            for (Row row : rows) {
                y += row.above();
                row(graphics, row, textX(side), y);
                y += LINE + row.under();
            }
            Component number = Component.literal(String.valueOf(index + 1));
            int numberX = side == 0 ? textX(0) + textWidth() - font.width(number) : textX(1);
            graphics.text(font, number, numberX, footY() + (ARROW_HEIGHT - 7) / 2, GREY_INK, false);
        }
        if (listen) {
            listening = false;
            pageSaid = Component.literal(String.join(". ", stopSpeaking().stream().map(piece -> forNarrator(piece).getString()).toList()));
            scheduleNarration();
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void addLink(GuiGraphicsExtractor graphics, int x, int y, int width, int height, String target, int mouseX, int mouseY) {
        Link link = new Link(x, y, width, height, target);
        links.add(link);
        if (link.contains(mouseX, mouseY)) {
            graphics.fill(x - 1, y - 1, x + width + 1, y + height - 1, FIELD);
        }
    }

    /** One line of a page: centred, or a link with the page it goes to on the right of its first line, or plain. */
    private void row(GuiGraphicsExtractor graphics, Row row, int x, int y) {
        x += row.indent();
        int width = textWidth() - row.indent();
        if (row.linkStart()) {
            Integer page = anchors.get(row.link());
            if (page != null) {
                Component number = Component.literal(String.valueOf(page + 1));
                graphics.text(font, number, x + width - font.width(number), y, GREY_INK, false);
            }
        }
        int lineX = row.kind() == Kind.CENTRED ? x + (width - font.width(row.line())) / 2 : x;
        graphics.text(font, row.line(), lineX, y, row.ink(), false);
        if (row.kind() == Kind.HEADING) {
            draw(graphics, RULE, x, y + LINE, width, 1);
        }
        if (row.said() != null) {
            speak(row.said());
        }
    }

    /** A name in the index, and where it links. */
    private record Listed(Component name, String target) {
    }

    private enum Kind {
        TEXT, CENTRED, TERM, HEADING, LETTER
    }

    /** One line of a page as wrapped, with the whole text to read out on its first line, the room above and under it, and any link. */
    private record Row(FormattedCharSequence line, int ink, Component said, int above, int under, String link, boolean linkStart, Kind kind,
                       int indent) {
        Row above(int pixels) {
            return new Row(line, ink, said, pixels, under, link, linkStart, kind, indent);
        }

        Row under(int pixels) {
            return new Row(line, ink, said, above, pixels, link, linkStart, kind, indent);
        }

        int height() {
            return above + LINE + under;
        }
    }

    /**
     * What's poured together: the targets that start where it does, whether it starts a page, the room before it, its rows, the line
     * it carries on under if it's too long for a page and is broken over two (none for a block that names itself), and whether it flows,
     * broken wherever the page ends, as an explainer's paragraphs are.
     */
    private record Block(List<String> anchors, boolean newPage, int gap, List<Row> rows, List<Row> carried, boolean flows) {
        Block upTo(int row) {
            return new Block(anchors, newPage, gap, rows.subList(0, row), carried, false);
        }

        /** The rest, at the top of the next page. */
        Block from(int row) {
            return new Block(List.of(), true, 0, rows.subList(row, rows.size()), carried, true);
        }
    }

    private record Link(int x, int y, int width, int height, String target) {
        boolean contains(double mouseX, double mouseY) {
            return mouseX >= x - 1 && mouseX < x + width + 1 && mouseY >= y - 1 && mouseY < y + height - 1;
        }
    }
}
