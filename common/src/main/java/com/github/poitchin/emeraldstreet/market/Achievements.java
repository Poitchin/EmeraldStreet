package com.github.poitchin.emeraldstreet.market;

import java.util.List;

/**
 * Milestones the exchange notices. Each one is an advancement file with the same name. They carry no reward, so collusion
 * and second accounts have nothing to gain.
 */
public final class Achievements {
    public static final String PAST_PERFORMANCE = "past_performance";
    public static final String VISIONARY = "visionary";
    public static final String PASSIVE_INCOME = "passive_income";
    public static final String SET_IT_AND_FORGET_IT = "set_it_and_forget_it";
    public static final String BEAR_MARKET_ENTHUSIAST = "bear_market_enthusiast";
    public static final String DIVERSIFIED = "diversified";
    public static final String WHALE = "whale";
    public static final String EMERALD_MILLIONAIRE = "emerald_millionaire";
    public static final String EMPLOYEE_OF_THE_WEEK = "employee_of_the_week";
    public static final String DIAMOND_HANDS = "diamond_hands";
    public static final String STRONGLY_WORDED_LETTER = "strongly_worded_letter";
    public static final String MARGIN_CALL = "margin_call";
    public static final String TOO_BIG_TO_FAIL = "too_big_to_fail";
    public static final String BUY_HIGH_SELL_LOW = "buy_high_sell_low";
    public static final String CONVERSATION_PIECE = "conversation_piece";
    public static final String DEATH_AND_TAXES = "death_and_taxes";
    public static final String A_MILLION_EMERALDS = "a_million_emeralds";
    /** Anything bought in the Shop. */
    public static final String NEW_MONEY = "new_money";
    /** The suit bought in the Shop. */
    public static final String DRESSED_FOR_SUCCESS = "dressed_for_success";
    /** More spent in the Shop than this account has made, once it has made something. */
    public static final String A_FOOL_AND_HIS_MONEY = "a_fool_and_his_money";
    /** The deed to a Nether estate bought in the Shop. */
    public static final String LANDED_GENTRY = "landed_gentry";

    public static final List<String> ALL = List.of(PAST_PERFORMANCE, VISIONARY, PASSIVE_INCOME, SET_IT_AND_FORGET_IT, BEAR_MARKET_ENTHUSIAST,
            DIVERSIFIED, WHALE, EMERALD_MILLIONAIRE, EMPLOYEE_OF_THE_WEEK, DIAMOND_HANDS, STRONGLY_WORDED_LETTER, MARGIN_CALL, TOO_BIG_TO_FAIL,
            BUY_HIGH_SELL_LOW, CONVERSATION_PIECE, DEATH_AND_TAXES, A_MILLION_EMERALDS, NEW_MONEY, DRESSED_FOR_SUCCESS, A_FOOL_AND_HIS_MONEY,
            LANDED_GENTRY);

    /** How many different companies count as diversified. */
    static final int DIVERSIFIED_COMPANIES = 6;
    /** The largest log move of one order that isn't a whale's: 10%. */
    static final double WHALE_IMPACT = Math.log(1.1);
    /** Counts a player's part of their company, so founding one never sets it back. */
    static final long MILLIONAIRE_CENTS = 10_000 * Money.CENTS_PER_EMERALD;
    static final long MILLION_CENTS = 1_000_000 * Money.CENTS_PER_EMERALD;
    /** How far below its cost a position must fall, as a share of that cost, to count as having been held through a drop. */
    static final double DIAMOND_HANDS_LEVEL = 0.7;
    /** A closed position that returned this share of its cost or less, or for a short cost this much more than it raised. */
    static final double HEAVY_LOSS = 0.5;
    /** The luxury that earns {@link #DRESSED_FOR_SUCCESS}. */
    static final String SUIT = "emeraldstreet:suit";
    /** The luxury that earns {@link #LANDED_GENTRY}. */
    static final String NETHER_ESTATE = "emeraldstreet:nether_estate";

    private Achievements() {
    }
}
