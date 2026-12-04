package com.github.poitchin.emeraldstreet.market;

import java.util.List;
import java.util.UUID;

/**
 * Who is ahead, and who should stop. Empty while a saved company has no file, because its holders can't be valued.
 *
 * @param boards everyone on each board, best first
 */
public record Rankings(List<Board> boards) {
    public static final String RICHEST = "richest";
    public static final String WEEK = "week";
    /** What every company a player has owned earned, less losses and wages. */
    public static final String COMPANIES = "companies";
    public static final String MARGIN_CALLS = "margin_calls";
    public static final String FEES = "fees";
    public static final String WORST_TRADE = "worst_trade";
    /** Everything spent in the Shop: the only board whose winner is poorer for winning. */
    public static final String CONSPICUOUS = "conspicuous";

    public record Entry(UUID player, String name, long amount) {
    }

    public record Board(String id, List<Entry> entries) {
    }

    public Board board(String id) {
        return boards.stream().filter(board -> board.id().equals(id)).findFirst().orElseThrow();
    }
}
