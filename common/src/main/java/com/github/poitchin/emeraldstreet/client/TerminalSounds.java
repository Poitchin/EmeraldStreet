package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.ModSounds;
import com.github.poitchin.emeraldstreet.market.Keepsake;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import org.jspecify.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/**
 * The mod's sounds, played where the Terminal or a toast already reacts, so none needs a packet. They're kept quiet: each plays at most
 * once in {@link #QUIET_MILLIS}, so a batch of fills arriving in one hour chimes once, never once per row.
 */
final class TerminalSounds {
    private static final long QUIET_MILLIS = 1000;
    /** The answers that mean an order was filled (or receivership shares redeemed). */
    static final Set<String> FILLED = Set.of("bought", "sold", "shorted", "covered", "redeemed",
            "book_bid_filled", "book_ask_filled", "book_bid_partial", "book_ask_partial");
    /** Orders the server took to fill later, which aren't refusals. */
    private static final Set<String> PLACED = Set.of("order_placed", "book_bid_placed", "book_ask_placed");
    private static final Map<ModSounds, Long> LAST_PLAYED = new EnumMap<>(ModSounds.class);

    private TerminalSounds() {
    }

    static void play(ModSounds sound) {
        play(sound, 1.0F);
    }

    static void play(ModSounds sound, float pitch) {
        // The Settings page can silence the Terminal. The bell and the tape in the world are blocks' sounds, under vanilla's own sliders.
        if (!ClientPrefs.sounds()) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = LAST_PLAYED.get(sound);
        if (last != null && now - last < QUIET_MILLIS) {
            return;
        }
        LAST_PLAYED.put(sound, now);
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(sound.event(), pitch));
    }

    /** Whether a request is an order, whose answer chimes when it fills and says "hrmm" when it's refused. */
    static boolean isOrder(TerminalAction action) {
        return action instanceof TerminalAction.Buy || action instanceof TerminalAction.Sell || action instanceof TerminalAction.SellShort
                || action instanceof TerminalAction.MarginBuy || action instanceof TerminalAction.PlaceOrder
                || action instanceof TerminalAction.PlaceBookOrder;
    }

    static @Nullable ModSounds soundForAnswer(@Nullable TerminalAction request, String status) {
        if (FILLED.contains(status)) {
            return ModSounds.ORDER_FILLED;
        }
        if (status.equals(Keepsake.Printed.PRINTED)) {
            return ModSounds.PAPER_TAKEN;
        }
        if (request != null && isOrder(request) && !PLACED.contains(status)) {
            return ModSounds.ORDER_REFUSED;
        }
        return null;
    }

    static @Nullable ModSounds soundForNotice(String key, boolean urgent) {
        if (key.startsWith("margin_")) {
            return ModSounds.MARGIN_CALL;
        }
        if (urgent || key.startsWith("price_alert_")) {
            return ModSounds.URGENT_NOTICE;
        }
        if (key.endsWith("_filled")) {
            return ModSounds.ORDER_FILLED;
        }
        return null;
    }

    /** The sound for the server's answer to a request, if it has one. */
    static void answered(TerminalAction request, String status) {
        ModSounds sound = soundForAnswer(request, status);
        if (sound != null) {
            play(sound);
        }
    }

    /** A notice's sound: a fill's chime, a margin warning's bass, or the bell for alerts or urgent notices. */
    static void notice(String key, boolean urgent) {
        ModSounds sound = soundForNotice(key, urgent);
        if (sound != null) {
            float pitch = sound == ModSounds.URGENT_NOTICE ? (key.startsWith("price_alert_") && !urgent ? 1.1F : 1.2F) : 1.0F;
            play(sound, pitch);
        }
    }
}
