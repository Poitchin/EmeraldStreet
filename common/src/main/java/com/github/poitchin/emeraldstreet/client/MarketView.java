package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.network.TerminalUpdate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Which stocks the Market's list shows, and in what order: a sort, a filter and a search. All three are this computer's own and change
 * nothing on the server; the list only rearranges what every update already carries.
 */
final class MarketView {
    /** The orders the list can be in, as the sort key cycles through them. Each runs the way a reader most wants it: biggest first. */
    enum Sort {
        /** As the exchange lists them, which is where every other sort breaks its ties. */
        LISTED("listed", null),
        TICKER("ticker", Comparator.<TerminalUpdate.Quote, String>comparing(TerminalUpdate.Quote::ticker)),
        PRICE("price", Comparator.<TerminalUpdate.Quote>comparingLong(TerminalUpdate.Quote::mid).reversed()),
        RISING("rising", Comparator.<TerminalUpdate.Quote>comparingDouble(TerminalApp::dayChange).reversed()),
        FALLING("falling", Comparator.<TerminalUpdate.Quote>comparingDouble(TerminalApp::dayChange)),
        YIELD("yield", Comparator.comparingDouble((TerminalUpdate.Quote q) -> q.profile().dividend()).reversed()),
        /** What the player's holding is worth, the largest first and shorts last. */
        HELD("held", Comparator.comparingLong((TerminalUpdate.Quote q) -> q.owned() * q.mid()).reversed());

        final String id;
        private final Comparator<TerminalUpdate.Quote> order;

        Sort(String id, Comparator<TerminalUpdate.Quote> order) {
            this.id = id;
            this.order = order;
        }

        Sort next() {
            return values()[(ordinal() + 1) % values().length];
        }

        /** The sort with this ID, or {@link #LISTED} for one this version doesn't know. */
        static Sort of(String id) {
            for (Sort sort : values()) {
                if (sort.id.equals(id)) {
                    return sort;
                }
            }
            return LISTED;
        }

        static List<String> ids() {
            return java.util.Arrays.stream(values()).map(sort -> sort.id).toList();
        }
    }

    /** Which stocks are in the list at all. */
    enum Filter {
        ALL("all"),
        /** Stocks the player holds, long or short. */
        OWNED("owned"),
        /** Stocks the player starred. */
        FAVOURITES("favourites");

        final String id;

        Filter(String id) {
            this.id = id;
        }

        Filter next() {
            return values()[(ordinal() + 1) % values().length];
        }

        static Filter of(String id) {
            for (Filter filter : values()) {
                if (filter.id.equals(id)) {
                    return filter;
                }
            }
            return ALL;
        }

        static List<String> ids() {
            return java.util.Arrays.stream(values()).map(filter -> filter.id).toList();
        }

        boolean keeps(TerminalUpdate.Quote quote, java.util.Collection<String> starred) {
            return switch (this) {
                case ALL -> true;
                case OWNED -> quote.owned() != 0;
                case FAVOURITES -> starred.contains(quote.ticker());
            };
        }
    }

    private MarketView() {
    }

    /**
     * The positions in {@code quotes} that the list shows, in order: those the filter keeps, given the tickers {@code starred}, whose
     * ticker or name, as {@code name} gives it in the player's language, contains {@code search} in any case, sorted, ties in listed
     * order.
     */
    static List<Integer> rows(List<TerminalUpdate.Quote> quotes, Sort sort, Filter filter, java.util.Collection<String> starred, String search,
                              Function<TerminalUpdate.Quote, String> name) {
        String wanted = search.strip().toLowerCase(Locale.ROOT);
        List<Integer> rows = new ArrayList<>();
        for (int i = 0; i < quotes.size(); i++) {
            TerminalUpdate.Quote quote = quotes.get(i);
            if (filter.keeps(quote, starred) && (wanted.isEmpty() || quote.ticker().toLowerCase(Locale.ROOT).contains(wanted)
                    || name.apply(quote).toLowerCase(Locale.ROOT).contains(wanted))) {
                rows.add(i);
            }
        }
        if (sort.order != null) {
            // A stable sort over listed order, so that rows with the same figure keep their places from one update to the next.
            rows.sort(Comparator.comparing(quotes::get, sort.order));
        }
        return rows;
    }
}
