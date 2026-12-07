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
    public static final String PENNY_STOCK = "penny_stock";
    public static final String CHURN = "churn";
    public static final String WHALE = "whale";
    public static final String TO_THE_MOON = "to_the_moon";
    public static final String BAGHOLDER = "bagholder";
    public static final String EMERALD_MILLIONAIRE = "emerald_millionaire";
    public static final String EMPLOYEE_OF_THE_WEEK = "employee_of_the_week";
    public static final String DIAMOND_HANDS = "diamond_hands";
    public static final String STRONGLY_WORDED_LETTER = "strongly_worded_letter";
    public static final String MARGIN_CALL = "margin_call";
    public static final String TOO_BIG_TO_FAIL = "too_big_to_fail";
    public static final String BUY_HIGH_SELL_LOW = "buy_high_sell_low";
    public static final String DEATH_AND_TAXES = "death_and_taxes";
    public static final String FROZEN_ASSETS = "frozen_assets";
    public static final String A_MILLION_EMERALDS = "a_million_emeralds";
    /** Founding a player company. */
    public static final String UNDER_NEW_MANAGEMENT = "under_new_management";
    /** Paying for a reference check on a candidate or rival employee. */
    public static final String DUE_DILIGENCE = "due_diligence";
    /** Poaching an employee from a rival player's company. */
    public static final String TALENT_ACQUISITION = "talent_acquisition";
    /** Firing a manager or accountant with severance. */
    public static final String GOLDEN_PARACHUTE = "golden_parachute";
    /** Facing a strike at a player company. */
    public static final String INDUSTRIAL_RELATIONS = "industrial_relations";
    /** Covering up a company scandal instead of disclosing it. */
    public static final String WINDOW_DRESSING = "window_dressing";
    /** Having a covered-up scandal come to light. */
    public static final String NO_COMMENT = "no_comment";
    /** Repaying a Treasury small business loan in full. */
    public static final String GOOD_CREDIT = "good_credit";
    /** Defaulting on a Treasury small business loan. */
    public static final String HAIRCUT = "haircut";
    /** Expanding a company beyond its starting size. */
    public static final String SCALING_UP = "scaling_up";
    /** Selling a Disruptive Startup to a buyer. */
    public static final String EXIT_STRATEGY = "exit_strategy";
    /** Taking a player company public on the Exchange. */
    public static final String GOING_PUBLIC = "going_public";
    /** Selling listed shares on the order book above book value. */
    public static final String GREATER_FOOL = "greater_fool";
    /** Paying a villager with a bank card. */
    public static final String CONTACTLESS = "contactless";
    /** Having a bank card refused by a villager. */
    public static final String DECLINED = "declined";
    /** Paying a villager with somebody else's bank card. */
    public static final String COMPANY_CARD = "company_card";
    /** Redeeming a profession coupon at a villager. */
    public static final String CLIPPED = "clipped";
    /** Pinning a copy of The Daily Hrmm to a wall. */
    public static final String EXTRA_EXTRA = "extra_extra";
    /** Anything bought in the Shop. */
    public static final String NEW_MONEY = "new_money";
    /** The suit bought in the Shop. */
    public static final String DRESSED_FOR_SUCCESS = "dressed_for_success";
    /** Joining the Emerald Club in the Shop. */
    public static final String MEMBERS_ONLY = "members_only";
    /** More spent in the Shop than this account has made, once it has made something. */
    public static final String A_FOOL_AND_HIS_MONEY = "a_fool_and_his_money";
    /** The deed to a Nether estate bought in the Shop. */
    public static final String LANDED_GENTRY = "landed_gentry";
    /** Drinking enough Nether Fizz to put the lights out. */
    public static final String LIQUIDATED = "liquidated";
    /** Having a Comprehensive Cover claim declined under Section 2. */
    public static final String READ_THE_FINE_PRINT = "read_the_fine_print";
    /** Collecting a settlement from Comprehensive Cover. */
    public static final String LIKE_FOR_LIKE = "like_for_like";

    public static final List<String> ALL = List.of(
            PAST_PERFORMANCE, VISIONARY, PASSIVE_INCOME, SET_IT_AND_FORGET_IT, BEAR_MARKET_ENTHUSIAST,
            DIVERSIFIED, PENNY_STOCK, CHURN, WHALE, TO_THE_MOON, BAGHOLDER,
            EMERALD_MILLIONAIRE, EMPLOYEE_OF_THE_WEEK, DIAMOND_HANDS, STRONGLY_WORDED_LETTER, MARGIN_CALL, TOO_BIG_TO_FAIL,
            BUY_HIGH_SELL_LOW, DEATH_AND_TAXES, FROZEN_ASSETS, A_MILLION_EMERALDS,
            UNDER_NEW_MANAGEMENT, DUE_DILIGENCE, TALENT_ACQUISITION, GOLDEN_PARACHUTE, INDUSTRIAL_RELATIONS,
            WINDOW_DRESSING, NO_COMMENT, GOOD_CREDIT, HAIRCUT, SCALING_UP, EXIT_STRATEGY, GOING_PUBLIC, GREATER_FOOL,
            CONTACTLESS, DECLINED, COMPANY_CARD, CLIPPED, EXTRA_EXTRA,
            NEW_MONEY, DRESSED_FOR_SUCCESS, MEMBERS_ONLY, A_FOOL_AND_HIS_MONEY, LANDED_GENTRY,
            LIQUIDATED, READ_THE_FINE_PRINT, LIKE_FOR_LIKE);

    /** How many different companies count as diversified. */
    static final int DIVERSIFIED_COMPANIES = 6;
    /** Maximum share price (strictly below) and minimum lot size for {@link #PENNY_STOCK}. */
    static final long PENNY_STOCK_CENTS = Money.CENTS_PER_EMERALD;
    static final long PENNY_STOCK_SHARES = 500;
    /** Total trading fees paid to earn {@link #CHURN}. */
    static final long CHURN_FEES_CENTS = 500 * Money.CENTS_PER_EMERALD;
    /** The largest log move of one order that isn't a whale's: 10%. */
    static final double WHALE_IMPACT = Math.log(1.1);
    /** Multiple of cost basis a closed long position must return to earn {@link #TO_THE_MOON}. */
    static final double TO_THE_MOON_MULTIPLE = 2.0;
    /** Counts a player's part of their company, so founding one never sets it back. */
    static final long MILLIONAIRE_CENTS = 10_000 * Money.CENTS_PER_EMERALD;
    static final long MILLION_CENTS = 1_000_000 * Money.CENTS_PER_EMERALD;
    /** How far below its cost a position must fall, as a share of that cost, to count as having been held through a drop. */
    static final double DIAMOND_HANDS_LEVEL = 0.7;
    /** A closed position that returned this share of its cost or less, or for a short cost this much more than it raised. */
    static final double HEAVY_LOSS = 0.5;
    /** The luxury that earns {@link #DRESSED_FOR_SUCCESS}. */
    static final String SUIT = "emeraldstreet:suit";
    /** The luxury that earns {@link #MEMBERS_ONLY}. */
    static final String EMERALD_CLUB = "emeraldstreet:emerald_club";
    /** The luxury that earns {@link #LANDED_GENTRY}. */
    static final String NETHER_ESTATE = "emeraldstreet:nether_estate";

    private Achievements() {
    }
}
