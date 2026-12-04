package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.math.BigInteger;
import java.util.regex.Pattern;

/**
 * A player company that went public. Its shares are claims on its vault: the owner's founder shares (at least 50% of total shares)
 * and the public's shares, which trade on the player-to-player {@link OrderBook} alongside the company's primary offering.
 *
 * <p>Book value is the vault less the wages and loan it owes, over every share. New primary shares cost book value plus the owner's
 * premium, which stays in the vault for every shareholder, so buying one never takes value from anyone else. Whatever the owner takes
 * out (including automatic payday dividends under {@link #payoutPercent}) is shared by all shares, and so is whatever is left when the
 * company closes.
 *
 * @param founderShares        the owner's shares, set at listing so that a share starts at {@link #LISTING_PRICE_CENTS}
 * @param publicShares         shares held by other accounts, which always equals what their accounts hold
 * @param premiumPercent       what new primary shares cost above book value, set by the owner
 * @param carryPercent         the founder's carry: this share of what the public's shares earn goes to the owner, as new founder shares
 * @param unpaidGain           what each share has earned since the carry was last paid, in cents, which is below 0 after a loss until it's
 *                             earned back
 * @param carryShares          how many of the founder shares were paid as carry, which already take their part of every later day's earnings
 * @param dividendsPaid        total cents paid out to public shareholders as dividends
 * @param offeringShares       primary shares still offered by the vault: {@code -1} for all available up to the 50% limit, {@code 0} for closed
 * @param lastTradeCents       last matched secondary/buyback trade price in cents, or {@code 0} if untraded (displayed price tracks book)
 * @param payoutPercent        automatic payday dividend policy ({@code 0}, {@code 25}, {@code 50}, or {@code 75}% of spare profit)
 * @param pendingPayoutPercent scheduled lower {@link #payoutPercent} waiting out its 7-day notice period, or {@code -1} if none
 * @param payoutChangeDay      calendar day on which {@link #pendingPayoutPercent} takes effect, or {@code -1} if none
 * @param primaryCreditCents   unused proceeds from primary public share issuance still eligible for fee-free growth into capital
 * @param primaryRetiredCents  buyback cash spent beyond cancelled {@link #primaryCreditCents} that future primary issuance must offset
 *                             before minting new fee-free credit (prevents buyback + primary re-issue fee laundering)
 * @param offlineDays          consecutive calendar days the owner has been offline while dormancy is enabled
 * @param receivership         whether the listed company is in Receivership (operations paused; public holders may redeem at book)
 * @param lastTradeDay         calendar day of the last matched P2P/buyback trade, or {@code -1} if untraded
 * @param offeringOpenedDay    calendar day when the current primary par offering was opened (for the humans-first window)
 */
public record Listing(String ticker, long founderShares, long publicShares, int premiumPercent, long listedDay, int carryPercent,
                      double unpaidGain, long carryShares, long dividendsPaid, long offeringShares, long lastTradeCents,
                      int payoutPercent, int pendingPayoutPercent, long payoutChangeDay, long primaryCreditCents,
                      long primaryRetiredCents, int offlineDays, boolean receivership, long lastTradeDay, long offeringOpenedDay) {
    /** What a share is worth on the day a company lists, roughly, so that it trades among the exchange's prices. */
    public static final long LISTING_PRICE_CENTS = 10 * Money.CENTS_PER_EMERALD;
    public static final long MIN_FOUNDER_SHARES = 10;
    /** Days a company must have run before it lists, so that buyers have something to judge it by. */
    public static final long MIN_DAYS = 28;
    /** The highest premium an owner can ask. */
    public static final int MAX_PREMIUM_PERCENT = 200;
    /** The public can hold at most this share of what the owner holds, so the owner always keeps at least 50%. */
    public static final double MAX_PUBLIC_SHARE = 1.0;
    /** Paid to the underwriters on listing, as a share of the type's capital, and gone for good. */
    public static final double LISTING_FEE = 0.05;
    /** Premium above book value paid to public shareholders on a take-private buyout. */
    public static final double BUYOUT_PREMIUM = 0.10;
    /** The highest carry an owner can take. Two and twenty, without the two. */
    public static final int MAX_CARRY_PERCENT = 20;
    /** Allowed automatic payday dividend payout percentages. */
    public static final int[] PAYOUT_PERCENTS = {0, 25, 50, 75};
    /** Calendar days of advance notice required before a dividend policy cut takes effect. */
    public static final long DIVIDEND_NOTICE_DAYS = 7;
    /** Consecutive offline days during which a Manager (or co-op grace window) acts as Interim CEO. */
    public static final int INTERIM_MAX_DAYS = 14;
    /** Consecutive offline days after which a listed company auto-delists (if no public shares) or enters Receivership. */
    public static final int RECEIVERSHIP_DAYS = 180;
    /** Sentinel for {@link #offeringShares}: offer all shares allowed under the 50% control floor. */
    public static final long OFFERING_OPEN = -1;
    /** Most stocks (NPC and player combined) the exchange can quote on its wire update. */
    public static final int MAX_QUOTES = 256;
    private static final Pattern TICKER = Pattern.compile("[A-Z]{3,5}");

    /** Extra fields saved flat alongside the others so {@link #CODEC} stays under Mojang's 16-field limit. */
    private record Later(long primaryCreditCents, long primaryRetiredCents, int offlineDays, boolean receivership, long lastTradeDay,
                         long offeringOpenedDay) {
        static final MapCodec<Later> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Codec.LONG.optionalFieldOf("primary_credit", 0L).forGetter(Later::primaryCreditCents),
                Codec.LONG.optionalFieldOf("primary_retired", 0L).forGetter(Later::primaryRetiredCents),
                Codec.INT.optionalFieldOf("offline_days", 0).forGetter(Later::offlineDays),
                Codec.BOOL.optionalFieldOf("receivership", false).forGetter(Later::receivership),
                Codec.LONG.optionalFieldOf("last_trade_day", -1L).forGetter(Later::lastTradeDay),
                Codec.LONG.optionalFieldOf("offering_opened_day", -1L).forGetter(Later::offeringOpenedDay)
        ).apply(i, Later::new));
    }

    public static final Codec<Listing> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("ticker").forGetter(Listing::ticker),
            Codec.LONG.fieldOf("founder_shares").forGetter(Listing::founderShares),
            Codec.LONG.optionalFieldOf("public_shares", 0L).forGetter(Listing::publicShares),
            Codec.INT.optionalFieldOf("premium_percent", 0).forGetter(Listing::premiumPercent),
            Codec.LONG.optionalFieldOf("listed_day", 0L).forGetter(Listing::listedDay),
            Codec.INT.optionalFieldOf("carry_percent", 0).forGetter(Listing::carryPercent),
            Codec.DOUBLE.optionalFieldOf("unpaid_gain", 0.0).forGetter(Listing::unpaidGain),
            Codec.LONG.optionalFieldOf("carry_shares", 0L).forGetter(Listing::carryShares),
            Codec.LONG.optionalFieldOf("dividends_paid", 0L).forGetter(Listing::dividendsPaid),
            Codec.LONG.optionalFieldOf("offering_shares", OFFERING_OPEN).forGetter(Listing::offeringShares),
            Codec.LONG.optionalFieldOf("last_trade_cents", 0L).forGetter(Listing::lastTradeCents),
            Codec.INT.optionalFieldOf("payout_percent", 0).forGetter(Listing::payoutPercent),
            Codec.INT.optionalFieldOf("pending_payout_percent", -1).forGetter(Listing::pendingPayoutPercent),
            Codec.LONG.optionalFieldOf("payout_change_day", -1L).forGetter(Listing::payoutChangeDay),
            Later.CODEC.forGetter(l -> new Later(l.primaryCreditCents, l.primaryRetiredCents, l.offlineDays, l.receivership, l.lastTradeDay,
                    l.offeringOpenedDay))
    ).apply(i, (ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay, later) ->
            new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                    dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                    later.primaryCreditCents(), later.primaryRetiredCents(), Math.max(0, later.offlineDays()), later.receivership(),
                    later.lastTradeDay(), later.offeringOpenedDay() < 0 ? listedDay : later.offeringOpenedDay())));

    public Listing(String ticker, long founderShares, long publicShares, int premiumPercent, long listedDay, int carryPercent,
                   double unpaidGain, long carryShares, long dividendsPaid, long offeringShares, long lastTradeCents,
                   int payoutPercent, int pendingPayoutPercent, long payoutChangeDay, long primaryCreditCents,
                   long primaryRetiredCents, int offlineDays, boolean receivership, long lastTradeDay) {
        this(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares, dividendsPaid,
                offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay, primaryCreditCents, primaryRetiredCents,
                offlineDays, receivership, lastTradeDay, listedDay);
    }

    public Listing(String ticker, long founderShares, long publicShares, int premiumPercent, long listedDay, int carryPercent,
                   double unpaidGain, long carryShares, long dividendsPaid, long offeringShares, long lastTradeCents,
                   int payoutPercent, int pendingPayoutPercent, long payoutChangeDay, long primaryCreditCents,
                   long primaryRetiredCents, int offlineDays, boolean receivership) {
        this(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares, dividendsPaid,
                offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay, primaryCreditCents, primaryRetiredCents,
                offlineDays, receivership, -1L);
    }

    public Listing(String ticker, long founderShares, long publicShares, int premiumPercent, long listedDay, int carryPercent,
                   double unpaidGain, long carryShares, long dividendsPaid, long offeringShares, long lastTradeCents,
                   int payoutPercent, int pendingPayoutPercent, long payoutChangeDay, long primaryCreditCents,
                   long primaryRetiredCents) {
        this(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares, dividendsPaid,
                offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay, primaryCreditCents, primaryRetiredCents,
                0, false, -1L);
    }

    public Listing(String ticker, long founderShares, long publicShares, int premiumPercent, long listedDay, int carryPercent, double unpaidGain) {
        this(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, 0, 0, OFFERING_OPEN, 0, 0, -1, -1, 0, 0, 0, false, -1L);
    }

    public Listing(String ticker, long founderShares, long publicShares, int premiumPercent, long listedDay, int carryPercent, double unpaidGain,
                   long carryShares) {
        this(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares, 0, OFFERING_OPEN, 0, 0, -1, -1, 0, 0, 0, false, -1L);
    }

    public Listing(String ticker, long founderShares, long publicShares, int premiumPercent, long listedDay, int carryPercent, double unpaidGain,
                   long carryShares, long dividendsPaid) {
        this(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares, dividendsPaid, OFFERING_OPEN, 0, 0, -1, -1, 0, 0, 0, false, -1L);
    }

    public static boolean validTicker(String ticker) {
        return TICKER.matcher(ticker).matches();
    }

    public static boolean validPremium(int percent) {
        return percent >= 0 && percent <= MAX_PREMIUM_PERCENT;
    }

    public static boolean validCarry(int percent) {
        return percent >= 0 && percent <= MAX_CARRY_PERCENT;
    }

    public static boolean validPayout(int percent) {
        for (int allowed : PAYOUT_PERCENTS) {
            if (allowed == percent) {
                return true;
            }
        }
        return false;
    }

    /** Founder shares for a company whose book value is this, so that one starts at about {@link #LISTING_PRICE_CENTS}. */
    static long founderSharesFor(long bookCents) {
        return Math.max(MIN_FOUNDER_SHARES, Math.round((double) bookCents / LISTING_PRICE_CENTS));
    }

    public long totalShares() {
        return founderShares + publicShares;
    }

    /** How many more primary shares the public could hold under the 50% control floor (ignoring offering cap and resting founder asks). */
    public long sharesLeft() {
        return Math.max(0, (long) Math.floor(founderShares * MAX_PUBLIC_SHARE) - publicShares);
    }

    /**
     * How many primary shares are currently available to issue from the vault, respecting the owner's offering cap and keeping enough
     * headroom for any resting founder asks so {@code founderShares >= publicShares} always holds.
     */
    public long primaryAvailable(long lockedFounderAsks) {
        long headroom = Math.max(0, sharesLeft() - 2 * Math.max(0, lockedFounderAsks));
        return offeringShares < 0 ? headroom : Math.min(offeringShares, headroom);
    }

    /**
     * How many excess founder shares the owner may still sell or list on the order book while staying at or above the 50% control floor
     * ({@code founderShares - q >= publicShares + q}).
     */
    public long maxFounderSell(long lockedFounderAsks) {
        return Math.max(0, Math.max(0, founderShares - publicShares) / 2 - Math.max(0, lockedFounderAsks));
    }

    public double premium() {
        return premiumPercent / 100.0;
    }

    public double carry() {
        return carryPercent / 100.0;
    }

    /** Whether an Interim CEO grace window is currently active (owner offline 1..{@link #INTERIM_MAX_DAYS} days). */
    public boolean interimActive() {
        return !receivership && offlineDays > 0 && offlineDays <= INTERIM_MAX_DAYS;
    }

    /** Whether operations are paused while waiting for an absent owner (after Interim CEO expires, before Receivership). */
    public boolean offlinePaused() {
        return !receivership && offlineDays > INTERIM_MAX_DAYS;
    }

    Listing withOffline(int nextOfflineDays, boolean nextReceivership) {
        return new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents, primaryRetiredCents, Math.max(0, nextOfflineDays), nextReceivership, lastTradeDay, offeringOpenedDay);
    }

    Listing withFounderShares(long shares) {
        return new Listing(ticker, shares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, Math.min(carryShares, shares),
                dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    Listing withPublicShares(long shares) {
        return new Listing(ticker, founderShares, shares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    /**
     * Records primary shares issued from the vault, decrementing {@link #offeringShares} if capped. Proceeds first offset any
     * {@link #primaryRetiredCents} from prior buybacks before adding to {@link #primaryCreditCents}.
     */
    Listing withPrimaryIssued(long qty, long intoVaultCents) {
        long nextOffering = offeringShares > 0 ? Math.max(0, offeringShares - qty) : offeringShares;
        long inflow = Math.max(0, intoVaultCents);
        long offset = Math.min(inflow, primaryRetiredCents);
        return new Listing(ticker, founderShares, publicShares + qty, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, nextOffering, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents + (inflow - offset), primaryRetiredCents - offset, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    /**
     * Records primary shares subscribed by the {@link PensionFund}. Decrements {@link #offeringShares} if capped, but never adds
     * to {@link #primaryCreditCents} so Fund capital always pays normal growth fees.
     */
    Listing withFundPrimaryIssued(long qty) {
        long nextOffering = offeringShares > 0 ? Math.max(0, offeringShares - qty) : offeringShares;
        return new Listing(ticker, founderShares, publicShares + qty, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, nextOffering, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    Listing withPrimaryCredit(long cents) {
        return new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                Math.max(0, cents), primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    /** Records buyback clamping of {@link #primaryCreditCents} and any extra retired buyback cash that future primary issuance must offset. */
    Listing withPrimaryBuyback(long nextCreditCents, long nextRetiredCents) {
        return new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                Math.max(0, nextCreditCents), Math.max(0, nextRetiredCents), offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    /** Records excess founder shares sold on the order book into public hands. */
    Listing withFounderSale(long qty) {
        long nextFounder = founderShares - qty;
        return new Listing(ticker, nextFounder, publicShares + qty, premiumPercent, listedDay, carryPercent, unpaidGain,
                Math.min(carryShares, nextFounder), dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent,
                payoutChangeDay, primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    Listing withPremium(int percent) {
        return withPremium(percent, offeringOpenedDay);
    }

    Listing withPremium(int percent, long today) {
        long opened = premiumPercent > 0 && percent == 0 ? Math.max(offeringOpenedDay, today) : offeringOpenedDay;
        return new Listing(ticker, founderShares, publicShares, percent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, opened);
    }

    Listing withCarry(int percent) {
        return new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, percent, unpaidGain, carryShares,
                dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    Listing withDividendsPaid(long cents) {
        return new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                cents, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    Listing withOffering(long shares) {
        return withOffering(shares, offeringOpenedDay);
    }

    Listing withOffering(long shares, long today) {
        long next = shares < 0 ? OFFERING_OPEN : shares;
        long opened = offeringShares == 0 && next != 0 ? Math.max(offeringOpenedDay, today) : offeringOpenedDay;
        return new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, next, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, opened);
    }

    Listing withLastTrade(long cents, long day) {
        return new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, offeringShares, Math.max(0, cents), payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, Math.max(0, day), offeringOpenedDay);
    }

    Listing withPayout(int percent) {
        return new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, offeringShares, lastTradeCents, percent, -1, -1,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    Listing withPendingPayout(int percent, long changeDay) {
        return new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain, carryShares,
                dividendsPaid, offeringShares, lastTradeCents, payoutPercent, percent, changeDay,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    /** Applies a scheduled dividend cut if its notice period has elapsed. */
    Listing applyPendingPayout(long today) {
        if (pendingPayoutPercent >= 0 && payoutChangeDay >= 0 && today >= payoutChangeDay) {
            return withPayout(pendingPayoutPercent);
        }
        return this;
    }

    /**
     * Adds a day's earnings per share, and pays the carry on them as new founder shares, worth exactly the carry to the public's shares
     * at today's book value. Founder shares are whole, so what's too small for one waits in {@link #unpaidGain}. A loss has to be earned
     * back before any more carry is paid, and nothing is owed while the public holds nothing, since nobody else earned it.
     *
     * <p>Carry shares already paid take their part of today's earnings, which the public would have had without them. That dilution is
     * already part of the carry, so only the rest is paid in new shares: of what the public's shares would have earned without any carry,
     * {@code N / (N - K)} times today's earnings per share for {@code N} shares of which {@code K} are carry, the public keeps exactly
     * {@code 1 - carry}. Without this, a growing company's carry came to more than its share, by the growth of the shares it was paid in.
     *
     * @param earned    what a share's book value rose today through the business, never through money paid in or out
     * @param bookCents the company's book value now
     */
    /** Result of {@link #earnWithFund}: the updated listing and any anti-dilution shares minted for the {@link PensionFund}. */
    record CarryMint(Listing listing, long fundSharesAdded) {
    }

    Listing earn(double earned, long bookCents) {
        return earnWithFund(earned, bookCents, 0).listing();
    }

    /**
     * Same as {@link #earn(double, long)}, calculating carry strictly on human-held public shares ({@code publicShares - fundShares})
     * and minting proportional anti-dilution shares to the {@link PensionFund} whenever carry shares are issued so the Fund's ownership
     * fraction never shrinks and {@link PensionFund} shares never pay carry to the founder.
     */
    CarryMint earnWithFund(double earned, long bookCents, long fundShares) {
        long fund = Math.max(0, Math.min(fundShares, publicShares));
        long humanPublic = Math.max(0, publicShares - fund);
        if (humanPublic == 0 || carryPercent == 0) {
            return new CarryMint(new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, 0, carryShares,
                    dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                    primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay), 0);
        }
        double gain = unpaidGain + earned;
        long total = totalShares();
        long nonFund = Math.max(1, total - fund);
        long held = Math.min(carryShares, nonFund - 1);
        double rate = (carry() * nonFund - held) / (nonFund - held);
        double owed = rate * gain * humanPublic;
        if (gain <= 0 || rate <= 0 || owed * total >= (double) humanPublic * bookCents) {
            return new CarryMint(new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, gain, carryShares,
                    dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                    primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay), 0);
        }
        // Total new shares m = k (founder) + kf (Fund anti-dilution) so humans lose H * B * m / (T * (T + m)) <= owed.
        long maxM = Math.min(Exchange.MAX_HOLDING, (long) Math.floor(owed * total * total / ((double) humanPublic * bookCents - owed * total)));
        if (maxM <= 0) {
            return new CarryMint(new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, gain, carryShares,
                    dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                    primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay), 0);
        }
        long k = 0;
        long kf = 0;
        if (fund == 0) {
            k = maxM;
        } else {
            // Pick largest m <= maxM where kf = ceil(m * fund / total) preserves Fund's fraction (ΔFund >= 0) AND ΔFounder > 0.
            BigInteger biFund = BigInteger.valueOf(fund);
            BigInteger biTotal = BigInteger.valueOf(total);
            BigInteger biTotalMinusOne = BigInteger.valueOf(total - 1);
            BigInteger biPublic = BigInteger.valueOf(publicShares);
            BigInteger biFounder = BigInteger.valueOf(founderShares);
            long floorM = Math.max(1, maxM - Math.min(total, 10_000));
            for (long m = maxM; m >= floorM; m--) {
                long candKf = BigInteger.valueOf(m).multiply(biFund).add(biTotalMinusOne).divide(biTotal).longValueExact();
                long candK = m - candKf;
                if (candK > 0 && candK >= candKf
                        && BigInteger.valueOf(candK).multiply(biPublic).compareTo(BigInteger.valueOf(candKf).multiply(biFounder)) > 0) {
                    k = candK;
                    kf = candKf;
                    break;
                }
            }
        }
        long m = k + kf;
        if (m <= 0) {
            return new CarryMint(new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, gain, carryShares,
                    dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                    primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay), 0);
        }
        double charged = (double) humanPublic * bookCents * m / ((double) total * (total + m));
        double left = gain - charged / (rate * humanPublic);
        return new CarryMint(new Listing(ticker, founderShares + k, publicShares + kf, premiumPercent, listedDay, carryPercent,
                Math.max(0, left), carryShares + k, dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent,
                payoutChangeDay, primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay), kf);
    }

    /**
     * A cost of the business paid outside a day's run, such as a growth fee, of this much per share. It counts as a loss, which has to be
     * earned back before any more carry is paid, or the carry would be charged again on the earnings that only make up for it.
     */
    Listing cost(double perShare) {
        return cost(perShare, 0);
    }

    Listing cost(double perShare, long fundShares) {
        long humanPublic = Math.max(0, publicShares - Math.max(0, fundShares));
        if (perShare <= 0 || humanPublic == 0 || carryPercent == 0) {
            return this;
        }
        return new Listing(ticker, founderShares, publicShares, premiumPercent, listedDay, carryPercent, unpaidGain - perShare, carryShares,
                dividendsPaid, offeringShares, lastTradeCents, payoutPercent, pendingPayoutPercent, payoutChangeDay,
                primaryCreditCents, primaryRetiredCents, offlineDays, receivership, lastTradeDay, offeringOpenedDay);
    }

    /** The company as the market lists it. */
    Company company(String name, long bookCents) {
        long start = lastTradeCents > 0 ? lastTradeCents : Math.round((double) bookCents / Math.max(1, totalShares()));
        return Company.listed(ticker, name, Math.max(Market.MIN_CENTS, start));
    }
}
