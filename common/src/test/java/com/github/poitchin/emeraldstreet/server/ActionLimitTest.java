package com.github.poitchin.emeraldstreet.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class ActionLimitTest {
    private static final UUID ALICE = new UUID(41, 1);
    private static final UUID BOB = new UUID(41, 2);

    /** A client sending actions in a loop: a burst gets through, then one refusal the player hears of, then silence. */
    @Test
    void aFloodIsCutOffAfterABurstAndToldOnce() {
        ActionLimit limit = new ActionLimit();
        for (int i = 0; i < ActionLimit.BURST; i++) {
            assertEquals(ActionLimit.Answer.ALLOWED, limit.take(ALICE, 100), "action " + i);
        }
        assertEquals(ActionLimit.Answer.REFUSED_FIRST, limit.take(ALICE, 100));
        for (int i = 0; i < 1000; i++) {
            assertEquals(ActionLimit.Answer.REFUSED, limit.take(ALICE, 100));
        }
        assertEquals(ActionLimit.Answer.ALLOWED, limit.take(BOB, 100), "everyone has their own allowance");
    }

    /** The allowance refills at its rate, so a flood gets that many actions a second and no more, and a pause gives the burst back. */
    @Test
    void theAllowanceRefillsAtItsRate() {
        ActionLimit limit = new ActionLimit();
        long tick = 0;
        while (limit.take(ALICE, tick) == ActionLimit.Answer.ALLOWED) {
            // Spend the burst.
        }
        int allowed = 0;
        for (tick = 1; tick <= 200; tick++) {
            for (int i = 0; i < 50; i++) {
                if (limit.take(ALICE, tick) == ActionLimit.Answer.ALLOWED) {
                    allowed++;
                }
            }
        }
        assertEquals(200 / ActionLimit.TICKS_PER_ACTION, allowed, "one action every " + ActionLimit.TICKS_PER_ACTION + " ticks");
        assertEquals(ActionLimit.Answer.ALLOWED, limit.take(ALICE, tick + ActionLimit.TICKS_PER_ACTION), "allowed again, and not told again");

        tick += (long) ActionLimit.BURST * ActionLimit.TICKS_PER_ACTION * 10;
        for (int i = 0; i < ActionLimit.BURST; i++) {
            assertEquals(ActionLimit.Answer.ALLOWED, limit.take(ALICE, tick), "the whole burst, after a pause");
        }
        assertEquals(ActionLimit.Answer.REFUSED_FIRST, limit.take(ALICE, tick), "and no more than the burst, however long the pause");
    }

    /** Far more than anyone clicks: ten actions a second for a minute, the rate an eager player might keep up for a few seconds. */
    @Test
    void aPlayerClickingFastIsNeverRefused() {
        ActionLimit limit = new ActionLimit();
        for (long tick = 0; tick < 20 * 60; tick += 2) {
            assertEquals(ActionLimit.Answer.ALLOWED, limit.take(ALICE, tick), "tick " + tick);
        }
    }
}
