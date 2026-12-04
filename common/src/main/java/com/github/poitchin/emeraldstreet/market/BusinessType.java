package com.github.poitchin.emeraldstreet.market;

import java.util.List;

/**
 * A kind of business a player can found, in hundredths of an emerald. The earnings rates, monthly caps, and decision signals are tuned so
 * an engaged owner out-earns a passive stock holder ({@code OwnerAgainstHolder}), while an owner who ignores decisions falls behind.
 * {@link Harvest}, {@link Dig}, {@link Shelves}, {@link Voyage}, and {@link Venture} define each type's CEO decisions. Its name is
 * {@code emeraldstreet.business.<id>}.
 *
 * @param capitalCents  what the founder must put in the vault, which stays locked there until the company closes
 * @param teamSize      most workers it can employ
 * @param wageCents     what an ordinary worker asks for a day
 * @param earnPerSkill  mean daily earnings per point of worker skill, so a lumpy type earns the same on average as a steady one
 * @param lumpChance    chance a day that earnings arrive at all, with 1 meaning every day
 * @param noise         spread of a day's earnings, in log terms
 * @param beta          how strongly earnings follow a bull or bear market
 * @param disasterChance chance a day of losing {@code disasterCost} of the capital
 * @param monthlyCap    most profit a month as a share of capital. This is what stops a company printing emeralds
 * @param bankMonths    how many months of unused limit can be saved for a big find
 * @param cvBias        how much a CV exaggerates on average, in log terms
 * @param cvNoise       how far a CV strays from that
 * @param officeStaff   whether it can hire managers and accountants, which a small company can't pay for
 * @param decision      what its owner decides as CEO, which replaces some of the figures above: a {@link Voyage} takes the place of
 *                      luck and disasters, so {@code lumpChance}, {@code noise} and the disaster figures don't apply; a
 *                      {@link Harvest} of daily luck, though {@code noise} still applies to each day's work and disasters still
 *                      happen; a {@link Dig} of the disaster figures; {@link Shelves} of {@code beta}'s single way of following
 *                      the market; and a {@link Venture}'s idea scales {@code lumpChance}. See {@link Decision}
 */
public record BusinessType(String id, long capitalCents, int teamSize, long wageCents, double earnPerSkill, double lumpChance,
                           double noise, double beta, double disasterChance, double disasterCost, double monthlyCap, double bankMonths,
                           double cvBias, double cvNoise, boolean officeStaff,
                           Decision.Kind<?> decision) {
    private static final long E = Money.CENTS_PER_EMERALD;

    public static final List<BusinessType> ALL = List.of(
            new BusinessType("farmers_coop", 1000 * E, 4, 100, 196, 1, 0.15, 0, 1.0 / 240, 0.02, 0.18, 2, 0.05, 0.12, false, Harvest.KIND),
            new BusinessType("quarry", 2000 * E, 5, 200, 390, 1, 0.25, 0, 1.0 / 60, 0.05, 0.21, 3, 0.2, 0.25, true, Dig.KIND),
            new BusinessType("trading_post", 2000 * E, 5, 125, 275, 1, 0.20, 1, 1.0 / 240, 0.03, 0.21, 3, 0.2, 0.25, true, Shelves.KIND),
            new BusinessType("end_expedition", 5000 * E, 5, 450, 830, 1, 0, 0, 0, 0, 0.20, 18, 0.2, 0.25, true, Voyage.KIND),
            new BusinessType("disruptive_startup", 2000 * E, 4, 1100, 440, 1.0 / 30, 0.5, 0, 0, 0, 0.25, 24, 0.2, 0.25, true, Venture.KIND));

    /** Paid on top of the capital, and gone for good. */
    public static final double FOUNDING_FEE = 0.05;

    public static BusinessType byId(String id) {
        for (BusinessType type : ALL) {
            if (type.id.equals(id)) {
                return type;
            }
        }
        return null;
    }

    public long feeCents() {
        return Math.round(capitalCents * FOUNDING_FEE);
    }

    public long monthlyCapCents() {
        return Math.round(capitalCents * monthlyCap);
    }
}
