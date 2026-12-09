package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.network.TerminalNotice;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The order notices take turns in at the foot of the Terminal's screen, and for how long. */
class NoticeStripTest {
    private static TerminalNotice notice(String key, boolean urgent) {
        return new TerminalNotice(key, List.of(), urgent);
    }

    /** Every notice shown from now on, in order. */
    private static List<String> rest(NoticeStrip strip) {
        List<String> shown = new ArrayList<>();
        for (int i = 0; i < NoticeStrip.URGENT_TICKS * (NoticeStrip.MAX_WAITING + 2); i++) {
            if (strip.tick(false)) {
                shown.add(strip.shown().key());
            }
        }
        assertNull(strip.shown());
        return shown;
    }

    @Test
    void urgentNoticesGoFirstAndTheRestInTheOrderTheyCame() {
        NoticeStrip strip = new NoticeStrip();
        strip.add(notice("a", false));
        strip.add(notice("b", false));
        strip.add(notice("U", true));
        strip.add(notice("V", true));
        assertEquals(List.of("U", "V", "a", "b"), rest(strip));
    }

    @Test
    void anUrgentNoticeTakesTheScreenOnlyFromOneThatIsnt() {
        NoticeStrip strip = new NoticeStrip();
        strip.add(notice("a", false));
        assertTrue(strip.tick(false));
        strip.add(notice("U", true));
        assertTrue(strip.tick(false));
        assertEquals("U", strip.shown().key());
        strip.add(notice("V", true));
        assertFalse(strip.tick(false));
        assertEquals("U", strip.shown().key());
    }

    @Test
    void aNoticeWaitsWhileAnAnswerIsShownOrTheMouseIsOnIt() {
        NoticeStrip strip = new NoticeStrip();
        strip.add(notice("a", false));
        assertFalse(strip.tick(true));
        assertNull(strip.shown());
        strip.tick(false);
        for (int i = 0; i < NoticeStrip.TICKS * 2; i++) {
            strip.tick(true);
        }
        assertEquals("a", strip.shown().key());
        for (int i = 0; i < NoticeStrip.TICKS; i++) {
            strip.tick(false);
        }
        assertNull(strip.shown());
    }

    @Test
    void aFloodIsLeftToTheInboxButNeverAtAnUrgentNoticesCost() {
        NoticeStrip strip = new NoticeStrip();
        for (int i = 0; i < 20; i++) {
            strip.add(notice("n" + i, false));
        }
        strip.add(notice("U", true));
        assertEquals(List.of("U", "n16", "n17", "n18", "n19"), rest(strip), "the latest, in the order they came");
    }

    @Test
    void ofTooManyUrgentNoticesTheLatestAreKept() {
        NoticeStrip strip = new NoticeStrip();
        for (int i = 0; i < NoticeStrip.MAX_WAITING + 1; i++) {
            strip.add(notice("U" + i, true));
        }
        strip.add(notice("a", false));
        assertEquals(List.of("U1", "U2", "U3", "U4", "U5"), rest(strip));
    }

    /** They're kept while the Terminal is closed, and opening the Inbox puts them away. */
    @Test
    void clearingLeavesNothingToShow() {
        NoticeStrip strip = new NoticeStrip();
        strip.add(notice("a", false));
        strip.add(notice("b", false));
        strip.tick(false);
        strip.clear();
        assertNull(strip.shown());
        assertEquals(List.of(), rest(strip));
    }

    @Test
    void tighteningTheNoticesSettingDropsWhatItNowLeavesOut() {
        NoticeStrip strip = new NoticeStrip();
        strip.add(notice("a", false));
        strip.tick(false);
        strip.add(notice("b", false));
        strip.add(notice("U", true));
        strip.keep("urgent");
        assertNull(strip.shown());
        assertEquals(List.of("U"), rest(strip));

        strip.add(notice("V", true));
        strip.tick(false);
        strip.add(notice("W", true));
        strip.keep("off");
        assertNull(strip.shown());
        assertEquals(List.of(), rest(strip));
    }

    @Test
    void holdingDuringFadeKeepsOpacitySteadyAcrossPartialTicks() {
        NoticeStrip strip = new NoticeStrip();
        strip.add(notice("a", false));
        strip.tick(false);
        for (int i = 0; i < NoticeStrip.TICKS - 10; i++) {
            strip.tick(false);
        }
        strip.tick(true);
        assertEquals(strip.opacity(0.0F), strip.opacity(0.9F));
    }
}
