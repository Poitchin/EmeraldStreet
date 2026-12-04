package com.github.poitchin.emeraldstreet.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.emeraldstreet.network.TerminalAction;
import org.junit.jupiter.api.Test;

class TerminalServiceTest {
    /** Sleeping jumps the clock to morning, and the night's hours used to all run as open because they were judged by the clock now. */
    @Test
    void hoursCaughtUpAfterSleepingRunAsTheyWouldHave() {
        long evening = 13_500;
        long morning = 24_000;
        long steps = morning / TerminalService.TICKS_PER_STEP - evening / TerminalService.TICKS_PER_STEP;
        int open = 0;
        for (long i = 0; i < steps; i++) {
            if (TerminalService.isCaughtUpStepOpen(morning, steps, i)) {
                open++;
            }
        }
        assertEquals(11, steps);
        assertEquals(1, open, "only the hour that starts the morning is open");
        assertTrue(TerminalService.isCaughtUpStepOpen(morning, steps, steps - 1));
    }

    @Test
    void aSingleStepIsJudgedByTheHourItStarts() {
        assertTrue(TerminalService.isCaughtUpStepOpen(1_000, 1, 0));
        assertTrue(TerminalService.isCaughtUpStepOpen(11_999, 1, 0));
        assertFalse(TerminalService.isCaughtUpStepOpen(12_000, 1, 0));
        assertFalse(TerminalService.isCaughtUpStepOpen(23_999, 1, 0));
    }

    @Test
    void aWeekCaughtUpIsHalfOpen() {
        long open = 0;
        for (long i = 0; i < 168; i++) {
            if (TerminalService.isCaughtUpStepOpen(1_000, 168, i)) {
                open++;
            }
        }
        assertEquals(84, open);
    }

    /** Every action but closing, which needs no session and is handled before the check, reaches a handler. */
    @Test
    void everyActionHasAHandler() {
        java.util.Set<Class<?>> expected = new java.util.HashSet<>(java.util.Set.of(TerminalAction.class.getPermittedSubclasses()));
        expected.remove(TerminalAction.Close.class);
        assertEquals(expected, TerminalService.handledActions());
    }

    @Test
    void addedNewsFindsNewHeadlinesEvenWhenOldOnesDropOffTheFront() {
        var n1 = new com.github.poitchin.emeraldstreet.market.News(1, "a", 0, java.util.List.of());
        var n2 = new com.github.poitchin.emeraldstreet.market.News(2, "b", 1, java.util.List.of("X"));
        var n3 = new com.github.poitchin.emeraldstreet.market.News(3, "company_listed", 1, java.util.List.of("Firm", "FIRM", "10.00E"));
        assertEquals(java.util.List.of(n3), TerminalService.addedNews(java.util.List.of(n1, n2), java.util.List.of(n1, n2, n3)));
        assertEquals(java.util.List.of(n3), TerminalService.addedNews(java.util.List.of(n1, n2), java.util.List.of(n2, n3)));
        assertEquals(java.util.List.of(), TerminalService.addedNews(java.util.List.of(n1, n2), java.util.List.of(n1, n2)));
    }

    /**
     * Someone who joins and never uses a Terminal passes through the welcome and the deliveries after every trade. Neither may open an
     * account: it would be kept for good, saved and visited every market hour.
     */
    @Test
    void aVisitorWhoNeverTradedGetsNoAccount() {
        com.github.poitchin.emeraldstreet.market.Exchange exchange = com.github.poitchin.emeraldstreet.market.TestCompanies.exchange(1);
        java.util.UUID visitor = new java.util.UUID(61, 1);
        assertEquals(null, TerminalService.opened(exchange, visitor));
        assertFalse(exchange.hasAccount(visitor));

        exchange.deposit(visitor, 10);
        assertEquals(exchange.account(visitor), TerminalService.opened(exchange, visitor));
    }
}
