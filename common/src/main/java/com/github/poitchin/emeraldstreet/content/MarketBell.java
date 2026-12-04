package com.github.poitchin.emeraldstreet.content;

import net.minecraft.server.MinecraftServer;

/**
 * When the market last opened or closed, decided by the server from the market's own clock ({@code TerminalService.tick}), for the
 * trading bells to ring. It counts transitions and remembers only the latest, so a night skipped by sleeping rings once, for the open it
 * ends at, never a night of bells. Only the server thread touches it.
 */
public final class MarketBell {
    private static boolean known;
    private static boolean open;
    private static long rings;
    private static int rungAt;
    /** A bell that missed a ring by more than this, in a chunk that wasn't ticking, stays quiet instead of ringing late. */
    static final int LATE_TICKS = 40;

    private MarketBell() {
    }

    /**
     * Whether the market is open now. The first call on a server only learns the state, so starting a server never rings.
     *
     * @return whether this was a transition, which rings every loaded bell
     */
    public static boolean observe(MinecraftServer current, boolean openNow) {
        if (!known) {
            known = true;
            open = openNow;
            return false;
        }
        if (open == openNow) {
            return false;
        }
        open = openNow;
        rings++;
        rungAt = current.getTickCount();
        return true;
    }

    /** How many times the bell has been rung since the game started. A bell compares it with the last count it heard. */
    static long rings() {
        return rings;
    }

    /** Whether the latest ring is recent enough to ring now, on this server. */
    static boolean fresh(MinecraftServer current) {
        return known && current.getTickCount() - rungAt <= LATE_TICKS;
    }

    /** The server stopped, so the next one starts by learning the state. The count of rings carries on, so no bell hears an old one. */
    public static void forget() {
        known = false;
        rungAt = -LATE_TICKS - 1;
    }

    /** Whether the latest ring was the open (true) or the close. */
    static boolean open() {
        return open;
    }
}
