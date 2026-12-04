package com.github.poitchin.emeraldstreet.client;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/**
 * One look for the Terminal: its colours, whether text has a shadow, and the folder its sprites are in
 * ({@code textures/gui/sprites/terminal/<id>/}). Every app draws through {@link TerminalStyle}, which reads the theme in use, so a new look
 * is a palette here and a matching folder of sprites.
 *
 * <p>It's plain Java, so a test can measure the contrast of every pair of colours text is drawn in.
 *
 * <p>The theme is chosen with the {@code emeraldstreet.theme} system property, or {@code terminal_theme} in
 * {@code config/emeraldstreet-client.properties}, and {@link SettingsApp} switches it with {@link #use}.
 *
 * @param screen     the panel behind the page, inside the case's bezel, which is the block's and not the theme's ({@link TerminalCase})
 * @param chart      the well a chart, a portrait or the About page sits in
 * @param keyText    a button's label
 * @param keyTextOff a button's label while it can't be pressed, which often means it's the choice already made
 * @param scanline   the colour of the faint lines over the screen, or 0 for none
 * @param badgeText  the count on a desktop icon's badge, which says how many things there wait for an answer
 */
public record TerminalTheme(String id, int screen, int chart, int grid, int crosshair, int text, int muted, int up, int down, int cost,
                            int keyText, int keyTextOff, boolean shadow, int scanline, int badgeText) {
    public static final String PROPERTY = "emeraldstreet.theme";

    /** A phosphor screen, with keys for buttons. It keeps the palette the Terminal had before themes. */
    public static final TerminalTheme MACHINE = new TerminalTheme("machine",
            0xFF14201A, 0xFF0C1410, 0xFF1F2E27, 0xFF6F8579,
            0xFFE4EFE8, 0xFF8FA69A, 0xFF55E08A, 0xFFE86A5C, 0xFFE0C050,
            0xFFE4EFE8, 0xFF8FA69A, false, 0x14000000, 0xFF070B08);

    /** Parchment and ink, like a banker's book: red ink for losses and a stamp on a filled order. */
    public static final TerminalTheme LEDGER = new TerminalTheme("ledger",
            0xFFE6D8B0, 0xFFF1E6C6, 0xFFC9B68A, 0xFF8C7650,
            0xFF2A1F14, 0xFF5C4A33, 0xFF1D5E27, 0xFF9E1C14, 0xFF6E4600,
            0xFF2A1F14, 0xFF4E3E2A, false, 0, 0xFFF1E6C6);

    public static final List<TerminalTheme> ALL = List.of(MACHINE, LEDGER);

    private static TerminalTheme current = chosen();

    public static TerminalTheme current() {
        return current;
    }

    /** Switches to the theme with this ID. False, and nothing changes, if there's none. */
    public static boolean use(String id) {
        TerminalTheme theme = byId(id);
        if (theme == null) {
            return false;
        }
        current = theme;
        return true;
    }

    public static List<String> ids() {
        return ALL.stream().map(TerminalTheme::id).toList();
    }

    static TerminalTheme byId(String id) {
        return id == null ? null : ALL.stream().filter(theme -> theme.id.equals(id.trim())).findFirst().orElse(null);
    }

    private static TerminalTheme chosen() {
        TerminalTheme theme = byId(System.getProperty(PROPERTY));
        if (theme != null) {
            return theme;
        }
        Path config = ClientPrefs.configFile();
        if (Files.isRegularFile(config)) {
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(config)) {
                properties.load(reader);
                theme = byId(properties.getProperty("terminal_theme"));
            } catch (IOException | IllegalArgumentException e) {
                theme = null;
            }
        }
        return theme != null ? theme : MACHINE;
    }
}
