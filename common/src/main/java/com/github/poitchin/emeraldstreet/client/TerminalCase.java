package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.network.TerminalUpdate;

/**
 * The Terminal's case round the screen: the bezel, the chin under it and the maker's nameplate. It's the block's, not the theme's, so it's
 * the same in every theme, and the gilded Terminal has its own. Its sprites are in {@code textures/gui/sprites/terminal/case/<id>/}.
 *
 * <p>It's plain Java, so {@code TerminalThemeTest} can measure the maker's name against its plate.
 *
 * @param maker the colour the maker's name is stamped in on the plate
 */
public record TerminalCase(String id, int maker) {
    /** Dark oak with brass trim. */
    public static final TerminalCase PLAIN = new TerminalCase("plain", 0xFF301E0E);
    /** The plain case gilded as the block is: the oak turned to brass and the brass to emerald. */
    public static final TerminalCase GILDED = new TerminalCase("gilded", 0xFF0A2E12);

    public static final java.util.List<TerminalCase> ALL = java.util.List.of(PLAIN, GILDED);

    /** The case of the Terminal an update opened. */
    static TerminalCase of(TerminalUpdate.Opens opens) {
        return opens == TerminalUpdate.Opens.GILDED_TERMINAL ? GILDED : PLAIN;
    }
}
