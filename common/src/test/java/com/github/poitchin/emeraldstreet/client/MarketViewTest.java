package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Market;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MarketViewTest {
    /** A quote at {@code mid} that stood at {@code dayAgo} a day ago, holding {@code owned}, paying {@code dividend}. */
    private static TerminalUpdate.Quote quote(String ticker, String name, long mid, long dayAgo, long owned, float dividend) {
        List<Long> history = new ArrayList<>();
        history.add(dayAgo);
        for (int i = 0; i < Market.STEPS_PER_DAY; i++) {
            history.add(mid);
        }
        TerminalUpdate.Profile profile = new TerminalUpdate.Profile("", "", dividend, List.of(), -1, 0, -1, 0, 0, 0, false);
        return new TerminalUpdate.Quote(ticker, name, 500, mid, owned, 0, history, List.of(), 0, 0, profile, TerminalUpdate.Listed.NONE);
    }

    private static final List<TerminalUpdate.Quote> QUOTES = List.of(
            quote("IRON", "Ironworks", 1200, 1000, 0, 0.001f),
            quote("BAKE", "Bakery", 500, 550, 4, 0.002f),
            quote("CROP", "Crop Circle Farms", 800, 800, -3, 0),
            quote("DEEP", "Deep Dark Mining", 800, 400, 2, 0.002f));

    private static List<Integer> rows(MarketView.Sort sort, MarketView.Filter filter, String search) {
        return MarketView.rows(QUOTES, sort, filter, List.of("DEEP", "IRON", "GONE"), search, TerminalUpdate.Quote::name);
    }

    @Test
    void listedOrderIsTheExchangesOrder() {
        assertEquals(List.of(0, 1, 2, 3), rows(MarketView.Sort.LISTED, MarketView.Filter.ALL, ""));
    }

    @Test
    void eachSortRunsBiggestFirstAndBreaksTiesInListedOrder() {
        assertEquals(List.of(1, 2, 3, 0), rows(MarketView.Sort.TICKER, MarketView.Filter.ALL, ""));
        // CROP and DEEP are both at 8.00: CROP is listed first.
        assertEquals(List.of(0, 2, 3, 1), rows(MarketView.Sort.PRICE, MarketView.Filter.ALL, ""));
        assertEquals(List.of(3, 0, 2, 1), rows(MarketView.Sort.RISING, MarketView.Filter.ALL, ""));
        assertEquals(List.of(1, 2, 0, 3), rows(MarketView.Sort.FALLING, MarketView.Filter.ALL, ""));
        assertEquals(List.of(1, 3, 0, 2), rows(MarketView.Sort.YIELD, MarketView.Filter.ALL, ""));
        // Worth held: DEEP 16.00, BAKE 20.00, IRON nothing, CROP short.
        assertEquals(List.of(1, 3, 0, 2), rows(MarketView.Sort.HELD, MarketView.Filter.ALL, ""));
    }

    @Test
    void ownedKeepsLongsAndShortsAlike() {
        assertEquals(List.of(1, 2, 3), rows(MarketView.Sort.LISTED, MarketView.Filter.OWNED, ""));
    }

    @Test
    void starredKeepsOnlyStarredStocksInListedOrder() {
        assertEquals(List.of(0, 3), rows(MarketView.Sort.LISTED, MarketView.Filter.FAVOURITES, ""));
        assertEquals(List.of(3), rows(MarketView.Sort.LISTED, MarketView.Filter.FAVOURITES, "deep"));
    }

    @Test
    void searchMatchesTickerOrNameInAnyCase() {
        assertEquals(List.of(2), rows(MarketView.Sort.LISTED, MarketView.Filter.ALL, "crop"));
        assertEquals(List.of(3), rows(MarketView.Sort.LISTED, MarketView.Filter.ALL, " dark "));
        assertEquals(List.of(), rows(MarketView.Sort.LISTED, MarketView.Filter.ALL, "zzz"));
        // Search and filter both apply: IRON matches but isn't held.
        assertEquals(List.of(), rows(MarketView.Sort.LISTED, MarketView.Filter.OWNED, "iron"));
    }

    @Test
    void anUnknownSavedChoiceFallsBackToTheFirst() {
        assertEquals(MarketView.Sort.LISTED, MarketView.Sort.of("volume"));
        assertEquals(MarketView.Filter.ALL, MarketView.Filter.of(""));
        assertEquals(MarketView.Sort.LISTED, MarketView.Sort.HELD.next());
        assertEquals(MarketView.Filter.ALL, MarketView.Filter.FAVOURITES.next());
    }
}
