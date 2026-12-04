package com.github.poitchin.emeraldstreet.market;

/**
 * What an order costs. Shared by the server, which fills orders, and the client, which shows the estimate.
 *
 * <p>Each share moves the log price by a fixed amount, {@code 1 / depthShares}, and an order pays the exact integral of
 * the price along that move. That makes the cost depend only on where the price starts and ends, so no sequence of
 * orders that returns to the same holdings can earn anything before fees. The spread and fee then make it a loss.
 * Do not make the impact depend on the current price: that lets a player sell high and buy back the same shares cheaply.
 */
public final class Pricing {
    /** Gap between the buy and sell price, as a fraction of the price. */
    public static final double SPREAD = 0.01;
    /** Broker's commission on the order's value. */
    public static final double FEE = 0.01;
    /** The largest move in log price one order may cause. Bigger orders are refused. */
    public static final double MAX_IMPACT = 1.0;

    private Pricing() {
    }

    /** @param total cents paid for a buy, or received for a sell, including the fee */
    public record Fill(long total, long fee, double impact) {
    }

    public static double impact(Company company, long shares) {
        return shares / company.depthShares();
    }

    public static boolean tooLarge(Company company, long shares) {
        return impact(company, shares) > MAX_IMPACT;
    }

    public static Fill buy(Company company, double priceCents, long shares) {
        double impact = impact(company, shares);
        double value = company.depthShares() * priceCents * Math.expm1(impact) * (1 + SPREAD / 2);
        long gross = (long) Math.ceil(value);
        long fee = Math.max(1, (long) Math.ceil(gross * FEE));
        return new Fill(gross + fee, fee, impact);
    }

    /**
     * New shares of a player company, at book value plus the owner's premium. Nothing moves the price, because the money goes into the
     * vault the shares are a claim on. Primary issuance charges 0% spread and only the 1% brokerage fee.
     */
    public static Fill issue(double issueCents, long shares) {
        long gross = (long) Math.ceil(shares * issueCents);
        long fee = bookFee(gross);
        return new Fill(gross + fee, fee, 0);
    }

    /** Brokerage fee (1%, at least 1 cent) on a primary offering or P2P order book trade of {@code gross} cents. */
    public static long bookFee(long gross) {
        return Math.max(1, (long) Math.ceil(gross * FEE));
    }

    /** A player company buying its shares back from its vault, at book value. */
    public static Fill redeem(double bookCents, long shares) {
        long gross = (long) Math.floor(shares * bookCents * (1 - SPREAD / 2));
        long fee = Math.max(1, (long) Math.ceil(gross * FEE));
        return new Fill(Math.max(0, gross - fee), fee, 0);
    }

    public static Fill sell(Company company, double priceCents, long shares) {
        double impact = impact(company, shares);
        double value = company.depthShares() * priceCents * -Math.expm1(-impact) * (1 - SPREAD / 2);
        long gross = (long) Math.floor(value);
        long fee = Math.max(1, (long) Math.ceil(gross * FEE));
        return new Fill(Math.max(0, gross - fee), fee, impact);
    }
}
