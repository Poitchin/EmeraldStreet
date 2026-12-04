package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.network.TerminalGlance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.jspecify.annotations.Nullable;

/**
 * The client's copy of the market at a glance, the only thing the tape and the Terminal's face read. It belongs to the connection it
 * came on, so a client that joins another server shows nothing until that server's first glance arrives.
 */
public final class Glance {
    private static @Nullable TerminalGlance latest;
    private static @Nullable ClientPacketListener from;

    private Glance() {
    }

    static void receive(TerminalGlance glance) {
        TerminalGlance before = current();
        if (before != null && before.open() != glance.open()) {
            TerminalAmbience.marketTurned(glance.open());
        }
        latest = glance;
        from = Minecraft.getInstance().getConnection();
    }

    static void clear() {
        latest = null;
        from = null;
    }

    /** The latest glance from this server, or null before the first one, when the blocks stay dark. */
    public static @Nullable TerminalGlance current() {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        return connection != null && connection == from ? latest : null;
    }

}
