package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.regex.Pattern;

/**
 * A listed company, read from {@code data/<namespace>/emeraldstreet/company/*.json}.
 *
 * @param name           a translation key, or simply the name to show if no translation has that key
 * @param volatility     hourly swing in log price, split by {@link Market#bounce} and {@link Market#lasting}
 * @param beta           how strongly it follows bull and bear markets and market-wide news
 * @param activityTarget how much player activity per hour gives half of the largest possible boost
 * @param dividend       the share of its price paid out per share each week
 * @param activity       what players do that helps this company
 * @param enabled        false takes a company off the exchange, for a datapack replacing one of these files
 * @param splits         how many times its shares have split, less how many reverse splits. Not in the file: the exchange
 *                       sets it on its copy of the company
 * @param player         a player company that went public ({@link Listing}), never from a file. It trades at book value, paid into and
 *                       out of its vault, and nothing in the market moves its price
 */
public record Company(String ticker, String name, long startCents, double volatility, double beta, double activityTarget, double dividend,
                      List<Activity> activity, boolean enabled, int splits, boolean player) {
    /**
     * A player statistic that counts as helping a company.
     *
     * @param stat   mined, crafted, picked_up, used or killed
     * @param target a block, item or entity id, or a tag starting with {@code #}
     */
    public record Activity(String stat, String target, double weight) {
        static final Codec<Activity> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("stat").forGetter(Activity::stat),
                Codec.STRING.fieldOf("target").forGetter(Activity::target),
                Codec.DOUBLE.optionalFieldOf("weight", 1.0).forGetter(Activity::weight)
        ).apply(i, Activity::new));
    }

    /** Each split turns one share into this many, and each reverse split turns this many into one. */
    public static final int SPLIT_RATIO = 5;

    /**
     * Starting value of the shares that move the log price by 1. A 64-emerald order moves a price by about 0.4%. Trading on news earns
     * at most a fixed amount a month whatever a player's wealth, and that amount grows with this: at 5,000 it was 30 to 50 emeralds,
     * and at 15,000 it's 100 to 150. Deeper still lets a player who could see fair value earn too much from reports
     * ({@code BalanceTest.evenKnowingFairValueBeforeReportsIsNoMoneyPrinter}). Changing it changes what open positions are worth.
     */
    private static final double DEPTH_CENTS = 15000 * Money.CENTS_PER_EMERALD;
    static final Pattern TICKER = Pattern.compile("[A-Z0-9]{1,6}");
    /** Matches {@code TerminalUpdate.Quote}'s wire limit for company names. */
    static final int MAX_NAME_LENGTH = 128;
    /** Matches {@code TerminalUpdate.Profile}'s wire limit for listed activity entries. */
    static final int MAX_ACTIVITIES = 16;
    /** Matches {@code TextLimits.ID}'s wire limit for activity target IDs and tags. */
    static final int MAX_TARGET_LENGTH = 128;
    /** Lowest starting price a company file may set (0.25 emeralds), keeping pre-split prices well above {@link Market#MIN_CENTS}. */
    static final long MIN_START_CENTS = 25;
    /** Highest starting price a company file may set (500 emeralds), keeping {@link #depthShares()} above 1 even at bankruptcy. */
    static final long MAX_START_CENTS = 50_000;
    static final double MAX_VOLATILITY = 0.2;
    private static final double MAX_BETA = 5;
    /** Above about 3%, buying the day before a dividend and selling the day after would pay for its own fees. */
    static final double MAX_DIVIDEND = 0.02;

    public static final Codec<Company> CODEC = RecordCodecBuilder.<Company>create(i -> i.group(
            Codec.STRING.fieldOf("ticker").forGetter(Company::ticker),
            Codec.STRING.fieldOf("name").forGetter(Company::name),
            Codec.DOUBLE.xmap(emeralds -> Math.round(emeralds * Money.CENTS_PER_EMERALD), cents -> (double) cents / Money.CENTS_PER_EMERALD)
                    .fieldOf("start_price").forGetter(Company::startCents),
            Codec.DOUBLE.fieldOf("volatility").forGetter(Company::volatility),
            Codec.DOUBLE.fieldOf("beta").forGetter(Company::beta),
            Codec.DOUBLE.fieldOf("activity_target").forGetter(Company::activityTarget),
            Codec.DOUBLE.optionalFieldOf("dividend", 0.0).forGetter(Company::dividend),
            Activity.CODEC.listOf().optionalFieldOf("activity", List.of()).forGetter(Company::activity),
            Codec.BOOL.optionalFieldOf("enabled", true).forGetter(Company::enabled)
    ).apply(i, Company::new)).validate(Company::validate);

    public Company(String ticker, String name, long startCents, double volatility, double beta, double activityTarget, double dividend,
                   List<Activity> activity, boolean enabled) {
        this(ticker, name, startCents, volatility, beta, activityTarget, dividend, activity, enabled, 0, false);
    }

    public Company(String ticker, String name, long startCents, double volatility, double beta, double activityTarget, double dividend,
                   List<Activity> activity, boolean enabled, int splits) {
        this(ticker, name, startCents, volatility, beta, activityTarget, dividend, activity, enabled, splits, false);
    }

    /** A player company's shares on the exchange, under the name its owner gave it. */
    static Company listed(String ticker, String name, long startCents) {
        return new Company(ticker, name, Math.clamp(startCents, Market.MIN_CENTS, Market.MAX_CENTS), 0, 0, 1, 0, List.of(), true, 0, true);
    }

    /** This company after its shares have split this many times in all. */
    public Company withSplits(int splits) {
        return splits == this.splits ? this : new Company(ticker, name, startCents, volatility, beta, activityTarget, dividend, activity, enabled, splits, player);
    }

    /** What one share is now, in shares as they were at the start. */
    public double shareScale() {
        return Math.pow(SPLIT_RATIO, -splits);
    }

    /**
     * A word for how far its price swings in an ordinary day, as {@code emeraldstreet.company.swing.<word>}. Past a calm stock's
     * volatility the rest of the swing lasts ({@link Market#lasting}), which a day adds up more of, so each word still holds a
     * swing visibly apart from the next.
     */
    public String swingWord() {
        return volatility < 0.007 ? "sleepy" : volatility < 0.0095 ? "steady" : volatility < 0.03 ? "lively" : "reckless";
    }

    /** A word for how it follows bull and bear markets and market-wide news, as {@code emeraldstreet.company.beta.<word>}. */
    public String betaWord() {
        return beta < 0 ? "contrary" : beta < 0.75 ? "aloof" : beta < 1.25 ? "follows" : beta < 1.75 ? "eager" : "hysterical";
    }

    private DataResult<Company> validate() {
        String problem = !TICKER.matcher(ticker).matches() ? "ticker must be 1 to 6 capital letters or digits: " + ticker
                : name.isBlank() ? "name is empty"
                : name.length() > MAX_NAME_LENGTH ? "name must be at most " + MAX_NAME_LENGTH + " characters"
                : startCents < MIN_START_CENTS || startCents > MAX_START_CENTS ? "start_price is out of range"
                : !(volatility >= 0 && volatility <= MAX_VOLATILITY) ? "volatility must be between 0 and " + MAX_VOLATILITY
                : !(Math.abs(beta) <= MAX_BETA) ? "beta must be between -" + MAX_BETA + " and " + MAX_BETA
                : !(activityTarget > 0) ? "activity_target must be above 0"
                : !(dividend >= 0 && dividend <= MAX_DIVIDEND) ? "dividend must be between 0 and " + MAX_DIVIDEND
                : activity.size() > MAX_ACTIVITIES ? "activity can have at most " + MAX_ACTIVITIES + " entries"
                : activityProblem();
        return problem == null ? DataResult.success(this) : DataResult.error(() -> problem);
    }

    private String activityProblem() {
        for (Activity entry : activity) {
            if (entry.stat().isBlank()) {
                return "activity stat is empty";
            }
            if (entry.target().isBlank() || entry.target().length() > MAX_TARGET_LENGTH) {
                return "activity target must be 1 to " + MAX_TARGET_LENGTH + " characters";
            }
            if (!(entry.weight() > 0 && Double.isFinite(entry.weight()))) {
                return "activity weight must be above 0: " + entry.target();
            }
        }
        return null;
    }

    /** Just enough of a company to estimate an order, which is all a client knows. */
    public static Company forPricing(String ticker, long startCents, int splits, boolean player) {
        return new Company(ticker, ticker, startCents, 0, 0, 1, 0, List.of(), true, splits, player);
    }

    /**
     * How many shares it takes to move the log price by 1. A split multiplies it, so a split changes nothing about what an
     * emerald's worth of shares does to the price. It must never change otherwise: see {@link Pricing}.
     */
    public double depthShares() {
        return DEPTH_CENTS / startCents / shareScale();
    }
}
