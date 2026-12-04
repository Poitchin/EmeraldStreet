package com.github.poitchin.emeraldstreet.client;

/**
 * The colours of the market's lit displays in the world, the tape and the Terminal's face: the machine theme's phosphor, whatever theme
 * the Terminal's screen uses, since everyone nearby sees the same block. Direction always has an arrow too, never colour alone.
 */
final class WorldColors {
    static final int TEXT = 0xFFE4EFE8;
    static final int UP = 0xFF55E08A;
    static final int DOWN = 0xFFE86A5C;
    static final int NEWS = 0xFFE0C050;
    static final int SCREEN = 0xFF14201A;
    /** The Terminal's chart: a faint grid, and a brighter line where the day started. */
    static final int GRID = 0xFF1F2E27;
    static final int BASELINE = 0xFF365444;
    /** Lit displays glow in the dark. */
    static final int FULL_BRIGHT = 0xF000F0;

    private WorldColors() {
    }

    static int of(int direction) {
        return direction > 0 ? UP : direction < 0 ? DOWN : TEXT;
    }
}
