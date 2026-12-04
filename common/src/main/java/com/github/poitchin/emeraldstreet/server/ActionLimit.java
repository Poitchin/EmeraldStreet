package com.github.poitchin.emeraldstreet.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * How many Terminal actions a player may send. Each action can move prices and send every viewer a new update, so a client that sends them
 * as fast as it can would cost the server a tick's time over and over. A player has a burst of {@link #BURST} actions, which refills by one
 * every {@link #TICKS_PER_ACTION} ticks: far more than anyone clicks, and far less than a client in a loop sends.
 */
final class ActionLimit {
    static final int BURST = 40;
    static final int TICKS_PER_ACTION = 2;

    private record Allowance(int left, long tick, boolean warned) {
    }

    private final Map<UUID, Allowance> allowances = new HashMap<>();

    /** What a refused action is answered with. */
    enum Answer {
        ALLOWED,
        /** Refused, and the player should hear so: the first refusal since their last allowed action. */
        REFUSED_FIRST,
        /** Refused again: they have been told, and telling them again would cost what the limit saves. */
        REFUSED
    }

    Answer take(UUID player, long now) {
        Allowance allowance = allowances.get(player);
        int left = BURST;
        long since = now;
        boolean warned = false;
        if (allowance != null) {
            long refills = Math.max(0, now - allowance.tick()) / TICKS_PER_ACTION;
            left = (int) Math.min(BURST, allowance.left() + refills);
            // Ticks short of a whole refill count towards the next, so a steady stream gets its full rate.
            since = left == BURST ? now : allowance.tick() + refills * TICKS_PER_ACTION;
            warned = allowance.warned();
        }
        if (left > 0) {
            allowances.put(player, new Allowance(left - 1, since, false));
            return Answer.ALLOWED;
        }
        allowances.put(player, new Allowance(0, since, true));
        return warned ? Answer.REFUSED : Answer.REFUSED_FIRST;
    }

    void forget(UUID player) {
        allowances.remove(player);
    }

    void clear() {
        allowances.clear();
    }
}
