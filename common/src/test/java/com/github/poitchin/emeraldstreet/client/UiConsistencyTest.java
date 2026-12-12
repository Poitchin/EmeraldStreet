package com.github.poitchin.emeraldstreet.client;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the Terminal's UI house patterns across every Terminal app and view: no raw {@code graphics.text}, no vanilla widgets or
 * tooltips, no hardcoded hex colours, no magic numeric widget heights, no hand-rolled tabs, and no silent truncation.
 */
class UiConsistencyTest {
    private static final Pattern HEX_COLOR = Pattern.compile("\\b0x[0-9A-Fa-f]{6,8}\\b");
    private static final Pattern VANILLA_WIDGET = Pattern.compile("\\b(Button\\.builder|new\\s+EditBox|Tooltip\\.create|setTooltip)\\b");
    private static final Pattern RAW_GRAPHICS_TEXT = Pattern.compile("\\bgraphics\\.text\\s*\\(");
    private static final Pattern HARDCODED_SHADOW = Pattern.compile("\\bgraphics\\.text\\s*\\([^;]*,\\s*(true|false)\\s*\\)");
    private static final Pattern HAND_ROLLED_TAB = Pattern.compile("\\bKind\\.TAB\\b");
    private static final Pattern SILENT_TRUNCATION = Pattern.compile("\\bsubstrByWidth\\s*\\(");
    /** Matches {@code .bounds(x, y, w, <integer literal>)} with balanced nested parens in earlier arguments. */
    private static final Pattern BOUNDS_CALL = Pattern.compile("\\.bounds\\s*\\(");
    private static final Pattern TEXT_BOX_CALL = Pattern.compile("\\btextBox\\s*\\(");
    private static final Pattern PURE_INT = Pattern.compile("\\d+");

    private static Path clientDir() {
        Path direct = Path.of("src/main/java/com/github/poitchin/emeraldstreet/client");
        if (Files.isDirectory(direct)) {
            return direct;
        }
        Path fromRoot = Path.of("common/src/main/java/com/github/poitchin/emeraldstreet/client");
        assertTrue(Files.isDirectory(fromRoot), "cannot locate client source directory");
        return fromRoot;
    }

    /** Terminal apps and views (every {@code *App.java} and {@code *View.java} except {@code TerminalApp.java} itself). */
    private static List<Path> terminalAppFiles() throws IOException {
        try (Stream<Path> stream = Files.list(clientDir())) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        return !name.equals("TerminalApp.java") && (name.endsWith("App.java") || name.endsWith("View.java"));
                    })
                    .sorted()
                    .toList();
        }
    }

    @Test
    void fieldAndBarHeightsStayConsistent() {
        assertEquals(TerminalApp.KEY_HEIGHT - 2, TerminalApp.FIELD_HEIGHT,
                "FIELD_HEIGHT must sit 2px shorter than KEY_HEIGHT to match the key cap without its shadow");
        assertEquals(TerminalApp.BAR_HEIGHT - 2, TerminalApp.BAR_FIELD_HEIGHT,
                "BAR_FIELD_HEIGHT must sit 2px shorter than BAR_HEIGHT to match an action-bar key cap");
        assertTrue(TerminalApp.BAR_HEIGHT > TerminalApp.KEY_HEIGHT, "action bar keys are taller than inline keys");
        assertTrue(TerminalApp.KEY_HEIGHT > TerminalApp.TAB_HEIGHT, "inline keys are taller than tabs");
        int rule = 200;
        int innerBottom = rule + TerminalStyle.STATUS_HEIGHT - TerminalStyle.BEZEL_OUTSIDE;
        int singleY = TerminalStyle.statusLineY(rule, 1);
        int twoLineY = TerminalStyle.statusLineY(rule, 2);
        assertEquals(rule + TerminalStyle.STATUS_TEXT, twoLineY, "two-line status text starts at STATUS_TEXT below the rule");
        assertTrue(singleY > twoLineY, "single-line status text centres lower than two-line text");
        assertTrue(singleY + 7 < innerBottom && twoLineY + 16 < innerBottom, "status text fits above the bezel");
    }

    @Test
    void terminalAppsNeverUseVanillaWidgetsOrTooltips() throws IOException {
        List<String> failures = new ArrayList<>();
        List<Path> files = new ArrayList<>(terminalAppFiles());
        files.add(clientDir().resolve("TerminalScreen.java"));
        files.add(clientDir().resolve("TerminalApp.java"));
        for (Path file : files) {
            String code = stripCommentsAndStrings(Files.readString(file));
            Matcher m = VANILLA_WIDGET.matcher(code);
            while (m.find()) {
                failures.add(location(file, code, m.start()) + ": vanilla widget/tooltip '" + m.group(1)
                        + "' — use TerminalStyle.button/textBox and Builder.help / Column.help / TerminalStyle.tooltip");
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void terminalAppsNeverHardcodeHexColors() throws IOException {
        List<String> failures = new ArrayList<>();
        for (Path file : terminalAppFiles()) {
            String code = stripCommentsAndStrings(Files.readString(file));
            Matcher m = HEX_COLOR.matcher(code);
            while (m.find()) {
                failures.add(location(file, code, m.start()) + ": hardcoded colour " + m.group()
                        + " — use TerminalStyle palette helpers (textColor, mutedColor, upColor, downColor, costColor, gridColor)");
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void terminalAppsNeverDrawUnboundedGraphicsText() throws IOException {
        List<String> failures = new ArrayList<>();
        for (Path file : terminalAppFiles()) {
            String code = stripCommentsAndStrings(Files.readString(file));
            Matcher m = RAW_GRAPHICS_TEXT.matcher(code);
            while (m.find()) {
                failures.add(location(file, code, m.start())
                        + ": direct graphics.text(...) bypasses theme shadow and border bounds — use Column, Table, Card, figure(), "
                        + "ThemedButton.slide(), or TerminalStyle.text()/textRight()/line()");
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void terminalPrimitivesRespectThemeShadow() throws IOException {
        List<String> failures = new ArrayList<>();
        for (String name : List.of("TerminalApp.java", "ThemedButton.java", "ThemedBox.java")) {
            Path file = clientDir().resolve(name);
            String code = stripCommentsAndStrings(Files.readString(file));
            Matcher m = HARDCODED_SHADOW.matcher(code);
            while (m.find()) {
                failures.add(location(file, code, m.start())
                        + ": hardcoded shadow boolean '" + m.group(1) + "' — pass theme().shadow()");
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void terminalAppsUseTabsHelperAndDrawTabRule() throws IOException {
        List<String> failures = new ArrayList<>();
        for (Path file : terminalAppFiles()) {
            String code = stripCommentsAndStrings(Files.readString(file));
            Matcher handRolled = HAND_ROLLED_TAB.matcher(code);
            while (handRolled.find()) {
                failures.add(location(file, code, handRolled.start())
                        + ": hand-rolled Kind.TAB — use TerminalApp.Tabs so widths, spacing, and the tab rule stay consistent");
            }
            if (code.contains("new Tabs(") && !code.contains("tabs.draw(")) {
                failures.add(file.getFileName() + ": creates Tabs without calling tabs.draw(graphics) in extract()");
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void terminalAppsNeverSilentlyTruncateText() throws IOException {
        List<String> failures = new ArrayList<>();
        for (Path file : terminalAppFiles()) {
            String code = stripCommentsAndStrings(Files.readString(file));
            Matcher m = SILENT_TRUNCATION.matcher(code);
            while (m.find()) {
                failures.add(location(file, code, m.start())
                        + ": substrByWidth silently clips text — use Column.text (wrap), Column.line / Table.cell / TerminalStyle.text (slide)");
            }
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    @Test
    void terminalWidgetsUseNamedHeightConstants() throws IOException {
        List<String> failures = new ArrayList<>();
        List<Path> files = new ArrayList<>(terminalAppFiles());
        files.add(clientDir().resolve("TerminalScreen.java"));
        for (Path file : files) {
            String code = stripCommentsAndStrings(Files.readString(file));
            checkHeightArg(file, code, BOUNDS_CALL, 3, ".bounds(..., height)", failures);
            checkHeightArg(file, code, TEXT_BOX_CALL, 4, "textBox(..., height, ...)", failures);
        }
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    private static void checkHeightArg(Path file, String code, Pattern callPattern, int argIndex, String label, List<String> failures) {
        Matcher m = callPattern.matcher(code);
        while (m.find()) {
            List<String> args = splitCallArguments(code, m.end());
            if (args.size() > argIndex) {
                String heightArg = args.get(argIndex).trim();
                if (PURE_INT.matcher(heightArg).matches()) {
                    failures.add(location(file, code, m.start()) + ": magic numeric height '" + heightArg + "' in " + label
                            + " — use a named constant (KEY_HEIGHT, BAR_HEIGHT, TAB_HEIGHT, FIELD_HEIGHT, BAR_FIELD_HEIGHT, or a local constant)");
                }
            }
        }
    }

    /** Splits top-level comma-separated arguments starting right after the opening {@code (}. */
    private static List<String> splitCallArguments(String code, int start) {
        List<String> args = new ArrayList<>();
        int depth = 1;
        int argStart = start;
        for (int i = start; i < code.length() && depth > 0; i++) {
            char c = code.charAt(i);
            if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                depth--;
                if (depth == 0) {
                    args.add(code.substring(argStart, i));
                }
            } else if (c == ',' && depth == 1) {
                args.add(code.substring(argStart, i));
                argStart = i + 1;
            }
        }
        return args;
    }

    /** Replaces comments and string/char literals with spaces while preserving newlines so line numbers stay exact. */
    private static String stripCommentsAndStrings(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int n = source.length();
        for (int i = 0; i < n; i++) {
            char c = source.charAt(i);
            char next = i + 1 < n ? source.charAt(i + 1) : 0;
            if (c == '/' && next == '/') {
                out.append("  ");
                i += 2;
                while (i < n && source.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
                if (i < n) {
                    out.append('\n');
                }
            } else if (c == '/' && next == '*') {
                out.append("  ");
                i += 2;
                while (i < n) {
                    if (source.charAt(i) == '*' && i + 1 < n && source.charAt(i + 1) == '/') {
                        out.append("  ");
                        i++;
                        break;
                    }
                    out.append(source.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
            } else if (c == '"' || c == '\'') {
                char quote = c;
                out.append(quote);
                i++;
                while (i < n) {
                    char ch = source.charAt(i);
                    if (ch == '\\' && i + 1 < n) {
                        out.append("  ");
                        i += 2;
                        continue;
                    }
                    if (ch == quote) {
                        out.append(quote);
                        break;
                    }
                    out.append(ch == '\n' ? '\n' : ' ');
                    i++;
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static String location(Path file, String code, int offset) {
        int line = 1;
        for (int i = 0; i < offset; i++) {
            if (code.charAt(i) == '\n') {
                line++;
            }
        }
        return file.getFileName() + ":" + line;
    }
}
