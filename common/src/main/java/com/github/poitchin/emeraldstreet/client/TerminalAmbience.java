package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.ModSounds;
import com.github.poitchin.emeraldstreet.content.TerminalBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/**
 * A Terminal standing in the world starts up when the market opens and shuts down when it closes. {@link Glance} says when the market
 * turns; the first Terminal near the player to tick after that plays it, once, so a trading floor switches as one machine rather than a
 * crowd. Played by this client alone, from the block's client tick, so the server sends nothing and every player hears the Terminal near
 * them. A block sound, under vanilla's Blocks slider; the Settings page's Silent turns it off with the Terminal's other sounds.
 */
final class TerminalAmbience {
    /** How near a Terminal must be to play it, in blocks: about where its sound, reaching 12 blocks, fades out. */
    private static final double RANGE = 12;
    /** How long a turn waits for a Terminal near the player to tick, so walking up to one later doesn't play a stale one. */
    private static final long WAIT_MILLIS = 2000;
    private static final float VOLUME = 0.25F;
    private static @Nullable ModSounds pending;
    private static long turnedAt;

    private TerminalAmbience() {
    }

    /** Forgets a turn not yet played (on disconnect or dimension change). */
    static void clear() {
        pending = null;
        turnedAt = 0;
    }

    /** The market opened or closed: a Terminal near the player starts up or shuts down on its next tick. */
    static void marketTurned(boolean open) {
        pending = open ? ModSounds.TERMINAL_STARTS_UP : ModSounds.TERMINAL_SHUTS_DOWN;
        turnedAt = System.currentTimeMillis();
    }

    /** A Terminal's client tick: plays a turn of the market waiting for a Terminal near the player. */
    static void tick(TerminalBlockEntity terminal) {
        ModSounds sound = pending;
        if (sound == null) {
            return;
        }
        if (System.currentTimeMillis() - turnedAt > WAIT_MILLIS) {
            clear();
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        Level level = terminal.getLevel();
        if (player == null || level == null || player.level() != level || !ClientPrefs.sounds()) {
            return;
        }
        BlockPos pos = terminal.getBlockPos();
        if (pos.distToCenterSqr(player.position()) > RANGE * RANGE) {
            return;
        }
        clear();
        level.playLocalSound(pos, sound.event(), SoundSource.BLOCKS, VOLUME, 1.0F, false);
    }
}
