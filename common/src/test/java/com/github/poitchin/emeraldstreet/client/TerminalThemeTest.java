package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.CardDesign;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Measures every colour the Terminal draws text in against what it's drawn on, by WCAG's contrast ratio, in each theme. The backgrounds
 * are read from the sprites themselves (the mean of each one's middle), so what's measured is what's drawn. Run with {@code -i} to see
 * the table.
 */
class TerminalThemeTest {
    /** WCAG's AA level for ordinary text. Minecraft's font is small, so nothing gets the large text allowance. */
    private static final double MINIMUM = 4.5;

    private static final String[] SPRITES = {"screen", "inset", "key", "key_hover", "key_on", "key_off", "tab", "tab_hover", "tab_on", "row", "row_hover",
            "row_on", "toggle", "toggle_on", "toggle_hover", "scroll", "scroll_hover", "scroll_off", "arrow_up", "arrow_down", "field", "field_on", "tile", "tile_hover",
            "stamp", "icon/market", "icon/bank", "icon/news", "icon/rankings", "icon/firm", "icon/hiring", "icon/boardroom",
            "icon/ministry", "icon/inbox", "icon/shop", "icon/home_small", "icon/settings_small", "icon/player_small", "icon/star_on", "icon/star_off", "badge", "card", "toast", "tab_rule"};

    record Pair(String text, int color, String background, int under) {
        double ratio() {
            return contrast(color, under);
        }
    }

    @Test
    void everyThemeHasEverySprite() throws IOException {
        for (TerminalTheme theme : TerminalTheme.ALL) {
            for (String sprite : SPRITES) {
                assertNotNull(image(theme, sprite), theme.id() + " has no " + sprite);
            }
        }
    }

    /** Every theme's tooltip, which vanilla reads from {@code tooltip/terminal_<theme>_background} and {@code _frame}. */
    @Test
    void everyThemeHasItsTooltip() throws IOException {
        for (TerminalTheme theme : TerminalTheme.ALL) {
            for (String part : new String[]{"background", "frame"}) {
                assertNotNull(tooltipImage(theme, part), theme.id() + " has no tooltip " + part);
            }
        }
    }

    @Test
    void theScreenAndWellAreTheColoursTheThemeSays() throws IOException {
        for (TerminalTheme theme : TerminalTheme.ALL) {
            assertClose(theme.screen(), middle(theme, "screen"), theme.id() + "'s screen");
            assertClose(theme.chart(), middle(theme, "inset"), theme.id() + "'s chart well");
        }
    }

    /** The case round the screen is the block's, the same in every theme: each Terminal, plain or gilded, has its own. */
    private static final String[] CASE_SPRITES = {"frame", "footer", "plate"};

    @Test
    void everyTerminalHasItsCase() throws IOException {
        for (TerminalCase terminalCase : TerminalCase.ALL) {
            for (String sprite : CASE_SPRITES) {
                assertNotNull(caseImage(terminalCase, sprite), terminalCase.id() + "'s case has no " + sprite);
            }
            // The bezel's middle is clear, so that the theme's screen shows through it.
            assertEquals(0, caseImage(terminalCase, "frame").getRGB(32, 32) >>> 24, terminalCase.id() + "'s bezel covers the screen");
        }
    }

    @Test
    void theMakersNameIsReadableOnEveryCasesPlate() throws IOException {
        for (TerminalCase terminalCase : TerminalCase.ALL) {
            int plate = middleOf(caseImage(terminalCase, "plate"), terminalCase.id() + "'s plate");
            double ratio = contrast(terminalCase.maker(), plate);
            System.out.printf(Locale.ROOT, "%s: maker's name on its plate, #%06X on #%06X  %5.2f%n", terminalCase.id(),
                    terminalCase.maker() & 0xFFFFFF, plate & 0xFFFFFF, ratio);
            assertTrue(ratio >= MINIMUM, terminalCase.id() + "'s maker's name on its plate is " + String.format(Locale.ROOT, "%.2f", ratio));
        }
    }

    @Test
    void everyTextIsReadableOnWhatItsDrawnOn() throws IOException {
        List<String> failures = new ArrayList<>();
        for (TerminalTheme theme : TerminalTheme.ALL) {
            System.out.println("\n" + theme.id() + ": text on background, contrast ratio (WCAG, " + MINIMUM + " needed)");
            for (Pair pair : pairs(theme)) {
                double ratio = pair.ratio();
                System.out.printf(Locale.ROOT, "  %-26s on %-24s #%06X on #%06X  %5.2f%s%n", pair.text, pair.background, pair.color & 0xFFFFFF,
                        pair.under & 0xFFFFFF, ratio, ratio < MINIMUM ? "  TOO LOW" : "");
                if (ratio < MINIMUM) {
                    failures.add(theme.id() + ": " + pair.text + " on " + pair.background + " is " + String.format(Locale.ROOT, "%.2f", ratio));
                }
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    /** Every place text is drawn, with the colour it's drawn in. */
    private static List<Pair> pairs(TerminalTheme theme) throws IOException {
        List<Pair> pairs = new ArrayList<>();
        int screen = middle(theme, "screen");
        int well = middle(theme, "inset");
        String[][] page = {{"text", "screen"}, {"muted", "screen"}, {"up", "screen"}, {"down", "screen"}, {"cost (your rank)", "screen"}};
        for (String[] text : page) {
            pairs.add(new Pair(text[0], color(theme, text[0]), "screen", screen));
        }
        if (theme.scanline() != 0) {
            // The scan lines darken every third row a little, and the sweeping band lightens the screen towards the text colour.
            int lined = blend(screen, theme.scanline());
            int swept = blend(screen, 12 << 24 | theme.text() & 0xFFFFFF);
            for (String[] text : page) {
                pairs.add(new Pair(text[0], color(theme, text[0]), "screen under a scan line", lined));
                pairs.add(new Pair(text[0], color(theme, text[0]), "screen under the sweep", swept));
            }
        }
        for (String text : new String[]{"text", "muted", "up", "down", "cost (your rank)"}) {
            pairs.add(new Pair(text, color(theme, text), "chart well", well));
        }
        pairs.add(new Pair("key label", theme.keyText(), "key", middle(theme, "key")));
        pairs.add(new Pair("key label", theme.keyText(), "key_hover", middle(theme, "key_hover")));
        pairs.add(new Pair("key label, off", theme.keyTextOff(), "key_off", middle(theme, "key_off")));
        pairs.add(new Pair("key label, the choice made", theme.text(), "key_on", middle(theme, "key_on")));
        pairs.add(new Pair("tab label", theme.keyTextOff(), "tab", middle(theme, "tab")));
        pairs.add(new Pair("tab label", theme.keyTextOff(), "tab_hover", middle(theme, "tab_hover")));
        pairs.add(new Pair("tab label, showing", theme.text(), "tab_on", middle(theme, "tab_on")));
        pairs.add(new Pair("row label", theme.keyText(), "row", middle(theme, "row")));
        pairs.add(new Pair("row label", theme.keyText(), "row_hover", middle(theme, "row_hover")));
        pairs.add(new Pair("row label, chosen", theme.text(), "row_on", middle(theme, "row_on")));
        pairs.add(new Pair("toggle label, off", theme.muted(), "toggle", middle(theme, "toggle")));
        pairs.add(new Pair("toggle label, under the mouse", theme.text(), "toggle_hover", middle(theme, "toggle_hover")));
        pairs.add(new Pair("toggle label, on", theme.text(), "toggle_on", middle(theme, "toggle_on")));
        // The Market's table draws each day's change in up and down on its rows. A lit row (chosen, under the mouse, the player's own
        // rank, a headline or letter under the mouse) draws everything in the label's colour instead, which "row label" above covers.
        // The Hiring list draws a star trader's star in the colour for attention on its row.
        for (String text : new String[]{"muted", "up", "down", "cost (your rank)"}) {
            pairs.add(new Pair(text + " on a list row", color(theme, text), "row", middle(theme, "row")));
        }
        pairs.add(new Pair("text on a lit row", theme.text(), "row_hover", middle(theme, "row_hover")));
        pairs.add(new Pair("typed text", theme.text(), "field", middle(theme, "field")));
        pairs.add(new Pair("hint", theme.muted(), "field", middle(theme, "field")));
        pairs.add(new Pair("icon name", theme.keyText(), "tile", middle(theme, "tile")));
        pairs.add(new Pair("icon name", theme.keyText(), "tile_hover", middle(theme, "tile_hover")));
        pairs.add(new Pair("badge count", theme.badgeText(), "badge", middle(theme, "badge")));
        int toast = middle(theme, "toast");
        pairs.add(new Pair("toast title", theme.text(), "toast", toast));
        pairs.add(new Pair("toast title, urgent", theme.cost(), "toast", toast));
        pairs.add(new Pair("toast line", theme.muted(), "toast", toast));
        // A decision card's text, and the five pips of a signal on it: filled in the text colour, hollow in the muted one. The pips differ
        // in shape too, so their colours only need to stand off the card, which the text pairs already ask more of.
        int card = middle(theme, "card");
        for (String text : new String[]{"text", "muted", "up", "down", "cost (your rank)"}) {
            pairs.add(new Pair(text + " on a card", color(theme, text), "card", card));
        }
        pairs.add(new Pair("filled pip", theme.text(), "card", card));
        pairs.add(new Pair("hollow pip", theme.muted(), "card", card));
        pairs.add(new Pair("jargon's dotted line", theme.muted(), "screen", screen));
        // A tooltip, which explains jargon, is drawn in the text colour on the theme's own tooltip.
        pairs.add(new Pair("tooltip text", theme.text(), "tooltip", middleOf(tooltipImage(theme, "background"), theme.id() + "'s tooltip")));
        // The number key that opens each desktop icon, in its corner.
        pairs.add(new Pair("icon's number", theme.keyText(), "tile", middle(theme, "tile")));
        pairs.add(new Pair("icon's number", theme.keyText(), "tile_hover", middle(theme, "tile_hover")));
        return pairs;
    }

    private static int color(TerminalTheme theme, String name) {
        return switch (name) {
            case "text" -> theme.text();
            case "muted" -> theme.muted();
            case "up" -> theme.up();
            case "down" -> theme.down();
            default -> theme.cost();
        };
    }

    /** WCAG 2's contrast ratio of two opaque colours. */
    static double contrast(int a, int b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(int argb) {
        return 0.2126 * channel(argb >> 16) + 0.7152 * channel(argb >> 8) + 0.0722 * channel(argb);
    }

    private static double channel(int value) {
        double c = (value & 0xFF) / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /** An ARGB colour drawn over an opaque one. */
    private static int blend(int under, int over) {
        double alpha = (over >>> 24) / 255.0;
        int result = 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int mixed = (int) Math.round(((under >> shift) & 0xFF) * (1 - alpha) + ((over >> shift) & 0xFF) * alpha);
            result |= mixed << shift;
        }
        return result;
    }

    /** The mean colour of the middle of a sprite, which is what a nine-slice sprite fills its inside with. */
    private static int middle(TerminalTheme theme, String sprite) throws IOException {
        return middleOf(image(theme, sprite), theme.id() + "'s " + sprite);
    }

    private static int middleOf(BufferedImage image, String what) {
        assertNotNull(image, "no " + what);
        int x0 = image.getWidth() / 2 - 2;
        int y0 = image.getHeight() / 2 - 2;
        long r = 0;
        long g = 0;
        long b = 0;
        for (int y = y0; y < y0 + 4; y++) {
            for (int x = x0; x < x0 + 4; x++) {
                int pixel = image.getRGB(x, y);
                r += (pixel >> 16) & 0xFF;
                g += (pixel >> 8) & 0xFF;
                b += pixel & 0xFF;
            }
        }
        return 0xFF000000 | (int) (r / 16) << 16 | (int) (g / 16) << 8 | (int) (b / 16);
    }

    private static BufferedImage tooltipImage(TerminalTheme theme, String part) throws IOException {
        String path = "/assets/emeraldstreet/textures/gui/sprites/tooltip/terminal_" + theme.id() + "_" + part + ".png";
        try (InputStream in = TerminalThemeTest.class.getResourceAsStream(path)) {
            return in == null ? null : ImageIO.read(in);
        }
    }

    private static BufferedImage caseImage(TerminalCase terminalCase, String sprite) throws IOException {
        String path = "/assets/emeraldstreet/textures/gui/sprites/terminal/case/" + terminalCase.id() + "/" + sprite + ".png";
        try (InputStream in = TerminalThemeTest.class.getResourceAsStream(path)) {
            return in == null ? null : ImageIO.read(in);
        }
    }

    private static BufferedImage image(TerminalTheme theme, String sprite) throws IOException {
        String path = "/assets/emeraldstreet/textures/gui/sprites/terminal/" + theme.id() + "/" + sprite + ".png";
        try (InputStream in = TerminalThemeTest.class.getResourceAsStream(path)) {
            return in == null ? null : ImageIO.read(in);
        }
    }

    /** The paper's sprites, under {@code textures/gui/sprites/newspaper/}. */
    private static final String[] PAPER_SPRITES = {"sheet", "fold", "rule", "rule_heavy", "hairline", "column_rule", "advert", "key",
            "key_hover", "seal"};

    @Test
    void thePaperHasEverySprite() throws IOException {
        for (String sprite : PAPER_SPRITES) {
            assertNotNull(paperImage(sprite), "the paper has no " + sprite);
        }
    }

    /**
     * The paper's page is newsprint and ink whatever the theme, so its inks are measured once: on the sheet, on each row of the fold
     * that crosses the page under the words, in the advertisement's box, and on the Fold key, plain and inked under the mouse.
     */
    @Test
    void thePaperIsReadableWhateverTheTheme() throws IOException {
        BufferedImage fold = paperImage("fold");
        assertNotNull(fold, "the paper has no fold");
        int sheet = middleOf(paperImage("sheet"), "the paper's sheet");
        String[] names = {"ink", "grey ink", "up arrow", "down arrow"};
        int[] inks = {NewspaperScreen.INK, NewspaperScreen.GREY_INK, NewspaperScreen.UP_INK, NewspaperScreen.DOWN_INK};
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < inks.length; i++) {
            pairs.add(new Pair(names[i], inks[i], "sheet", sheet));
            for (int row = 0; row < fold.getHeight(); row++) {
                pairs.add(new Pair(names[i], inks[i], "fold, row " + row, 0xFF000000 | fold.getRGB(fold.getWidth() / 2, row)));
            }
        }
        pairs.add(new Pair("advertisement", NewspaperScreen.INK, "advert", middleOf(paperImage("advert"), "the paper's advert")));
        pairs.add(new Pair("Fold key", NewspaperScreen.INK, "key", middleOf(paperImage("key"), "the paper's key")));
        pairs.add(new Pair("Fold key, inked", NewspaperScreen.NEWSPRINT, "key_hover", middleOf(paperImage("key_hover"), "the paper's key_hover")));
        List<String> failures = new ArrayList<>();
        System.out.println("\npaper: ink on newsprint, contrast ratio (WCAG, " + MINIMUM + " needed)");
        for (Pair pair : pairs) {
            double ratio = pair.ratio();
            System.out.printf(Locale.ROOT, "  %-26s on %-24s #%06X on #%06X  %5.2f%s%n", pair.text(), pair.background(), pair.color() & 0xFFFFFF,
                    pair.under() & 0xFFFFFF, ratio, ratio < MINIMUM ? "  TOO LOW" : "");
            if (ratio < MINIMUM) {
                failures.add("paper: " + pair.text() + " on " + pair.background() + " is " + String.format(Locale.ROOT, "%.2f", ratio));
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    private static BufferedImage paperImage(String sprite) throws IOException {
        String path = "/assets/emeraldstreet/textures/gui/sprites/newspaper/" + sprite + ".png";
        try (InputStream in = TerminalThemeTest.class.getResourceAsStream(path)) {
            return in == null ? null : ImageIO.read(in);
        }
    }

    /** The handbook's sprites, under {@code textures/gui/sprites/handbook/}. */
    private static final String[] HANDBOOK_SPRITES = {"cover", "page", "spine", "rule"};

    @Test
    void theHandbookHasEverySprite() throws IOException {
        for (String sprite : HANDBOOK_SPRITES) {
            assertNotNull(handbookImage(sprite), "the handbook has no " + sprite);
        }
    }

    /**
     * The handbook is ink on cream whatever the theme, so its inks are measured once: on the page, and on a link inked behind under the mouse
     * (the screen's {@code FIELD}).
     */
    @Test
    void theHandbookIsReadableWhateverTheTheme() throws IOException {
        int page = middleOf(handbookImage("page"), "the handbook's page");
        assertClose(HandbookScreen.PAGE, page, "the handbook's PAGE and its page sprite");
        String[] names = {"ink", "grey ink", "link ink"};
        int[] inks = {HandbookScreen.INK, HandbookScreen.GREY_INK, HandbookScreen.LINK_INK};
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < inks.length; i++) {
            pairs.add(new Pair(names[i], inks[i], "page", page));
            pairs.add(new Pair(names[i], inks[i], "a link under the mouse", HandbookScreen.FIELD));
        }
        List<String> failures = new ArrayList<>();
        System.out.println("\nhandbook: ink on the page, contrast ratio (WCAG, " + MINIMUM + " needed)");
        for (Pair pair : pairs) {
            double ratio = pair.ratio();
            System.out.printf(Locale.ROOT, "  %-26s on %-24s #%06X on #%06X  %5.2f%s%n", pair.text(), pair.background(), pair.color() & 0xFFFFFF,
                    pair.under() & 0xFFFFFF, ratio, ratio < MINIMUM ? "  TOO LOW" : "");
            if (ratio < MINIMUM) {
                failures.add("handbook: " + pair.text() + " on " + pair.background() + " is " + String.format(Locale.ROOT, "%.2f", ratio));
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    private static BufferedImage handbookImage(String sprite) throws IOException {
        String path = "/assets/emeraldstreet/textures/gui/sprites/handbook/" + sprite + ".png";
        try (InputStream in = TerminalThemeTest.class.getResourceAsStream(path)) {
            return in == null ? null : ImageIO.read(in);
        }
    }

    @Test
    void everyCardDesignHasAPreviewSprite() throws IOException {
        for (String design : CardDesign.ALL) {
            String path = "/assets/emeraldstreet/textures/gui/sprites/card/bank_" + design + ".png";
            try (InputStream in = TerminalThemeTest.class.getResourceAsStream(path)) {
                BufferedImage sprite = in == null ? null : ImageIO.read(in);
                assertNotNull(sprite, "missing card preview sprite for " + design);
                assertTrue(sprite.getWidth() > 0 && sprite.getHeight() > 0, design + " preview sprite is empty");
            }
        }
    }

    private static void assertClose(int expected, int actual, String what) {
        for (int shift = 0; shift <= 16; shift += 8) {
            assertEquals((expected >> shift) & 0xFF, (actual >> shift) & 0xFF, 4,
                    () -> String.format(Locale.ROOT, "%s is #%06X in the sprite and #%06X in the theme", what, actual & 0xFFFFFF, expected & 0xFFFFFF));
        }
    }
}
