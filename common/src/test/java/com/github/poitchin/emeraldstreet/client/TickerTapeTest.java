package com.github.poitchin.emeraldstreet.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Every board of a strip agrees on the strip's length and knows its own place in it, so the text runs on across them. */
class TickerTapeTest {
    @Test
    void everyBoardOfAStripAgreesOnItsLength() {
        for (int boards : new int[] {1, 2, 4, TickerTapeRenderer.MAX_STRIP, TickerTapeRenderer.MAX_STRIP + 3, TickerTapeRenderer.MAX_STRIP * 2 + 1}) {
            for (int left = 0; left < boards; left++) {
                TickerTapeRenderer.Place place = TickerTapeRenderer.place(left, boards - 1 - left);
                int strip = left / TickerTapeRenderer.MAX_STRIP;
                int expected = Math.min(TickerTapeRenderer.MAX_STRIP, boards - strip * TickerTapeRenderer.MAX_STRIP);
                assertEquals(left % TickerTapeRenderer.MAX_STRIP, place.index(), boards + " boards, board " + left);
                assertEquals(expected, place.length(), boards + " boards, board " + left);
            }
        }
    }

    @Test
    void theRightEndOfAStripOfFourIsPartOfIt() {
        assertEquals(new TickerTapeRenderer.Place(3, 4), TickerTapeRenderer.place(3, 0));
        assertEquals(new TickerTapeRenderer.Place(0, 1), TickerTapeRenderer.place(0, 0));
    }
}
