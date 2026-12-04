package com.github.poitchin.emeraldstreet.market;

/**
 * What growing a company costs and allows. Any company can lock spare money from its vault into its capital, any amount at a time,
 * which multiplies everything it does ({@link PlayerCompany#scale()}). Each emerald locked pays a growth fee to the {@link Treasury},
 * which rises with the company's size, and each full step of size opens a place for a crew lead ({@link Staff.Role#LEAD}).
 */
public final class Growth {
    /** Most times its type's starting capital a private company can grow to. Going public unlocks {@link #MAX_SCALE}. */
    public static final double PRIVATE_MAX_SCALE = 3;
    /** Most times its type's starting capital a listed company can grow to. The fee is what really stops it, long before this. */
    public static final double MAX_SCALE = 10;
    /**
     * The fee on each emerald locked into a private company's capital at scale {@code s} is this times {@code s - 1}, so a little growth
     * is nearly free and each step costs more than the last. The fee is the integral of that rate, which makes it the same however the
     * growth is split up.
     */
    public static final double FEE_SLOPE = 0.25;
    /**
     * The gentler fee slope a fully floated listed company (50% public) pays on growth beyond its primary-issuance credit. Between 0% and
     * 50% public, the slope interpolates linearly from {@link #FEE_SLOPE} down to this, so a 0-share or 1-share fake IPO saves nothing.
     */
    public static final double PUBLIC_FEE_SLOPE = 0.15;

    private Growth() {
    }

    /** Most times its type's starting capital a company can grow to (private vs. fully floated public). */
    public static double maxScale(boolean listed) {
        return listed ? MAX_SCALE : PRIVATE_MAX_SCALE;
    }

    /**
     * Public float as a fraction of the 50% float limit against non-carry founder shares, in {@code [0, 1]}.
     * Carry shares never reduce the float ratio; if all remaining founder shares are carry shares, any public shares count as full float.
     */
    public static double floatShare(boolean listed, long founderShares, long publicShares, long carryShares) {
        if (!listed || publicShares <= 0) {
            return 0.0;
        }
        long baseFounder = founderShares - Math.max(0, carryShares);
        if (baseFounder <= 0) {
            return 1.0;
        }
        return Math.min(1.0, publicShares / (double) baseFounder);
    }

    /**
     * Most times its type's starting capital a company can grow to: {@link #PRIVATE_MAX_SCALE} when private or with no public shares,
     * rising linearly to {@link #MAX_SCALE} as public float reaches 50%.
     */
    public static double maxScale(boolean listed, long founderShares, long publicShares, long carryShares) {
        return PRIVATE_MAX_SCALE + (MAX_SCALE - PRIVATE_MAX_SCALE) * floatShare(listed, founderShares, publicShares, carryShares);
    }

    /** Most times its type's starting capital this company can grow to. */
    public static double maxScale(PlayerCompany company) {
        return company.listing().map(l -> maxScale(true, l.founderShares(), l.publicShares(), l.carryShares())).orElse(PRIVATE_MAX_SCALE);
    }

    /**
     * Fee slope for a company: {@link #FEE_SLOPE} when private or with no public shares, falling linearly to {@link #PUBLIC_FEE_SLOPE}
     * as public shares approach the 50% float limit against non-carry founder shares, so carry shares never change growth fees.
     */
    public static double feeSlope(boolean listed, long founderShares, long publicShares, long carryShares) {
        return FEE_SLOPE - (FEE_SLOPE - PUBLIC_FEE_SLOPE) * floatShare(listed, founderShares, publicShares, carryShares);
    }

    /** Fee slope for this company. */
    public static double feeSlope(PlayerCompany company) {
        return company.listing().map(l -> feeSlope(true, l.founderShares(), l.publicShares(), l.carryShares())).orElse(FEE_SLOPE);
    }

    /**
     * The whole fee for growing a company of this type from its starting capital to {@code capitalCents} at {@code slope}. A growth's fee
     * is the difference between this at its end and at its start, so the fees of growing in many small steps add up to exactly the fee of
     * one.
     */
    public static long feeTo(BusinessType type, long capitalCents, double slope) {
        double above = Math.max(0, capitalCents / (double) type.capitalCents() - 1);
        return Math.round(type.capitalCents() * slope * above * above / 2);
    }

    /** The whole fee for growing a private company of this type from its starting capital to {@code capitalCents}. */
    public static long feeTo(BusinessType type, long capitalCents) {
        return feeTo(type, capitalCents, FEE_SLOPE);
    }

    /**
     * The fee for locking {@code cents} more into a company of this type with this capital, using {@code slope} and waiving the fee on up
     * to {@code primaryCreditCents} funded by primary public share issuance.
     */
    public static long fee(BusinessType type, long capitalCents, long cents, double slope, long primaryCreditCents) {
        if (cents <= 0) {
            return 0;
        }
        long waived = Math.max(0, Math.min(cents, primaryCreditCents));
        long paid = cents - waived;
        if (paid <= 0) {
            return 0;
        }
        long start = capitalCents + waived;
        return feeTo(type, start + paid, slope) - feeTo(type, start, slope);
    }

    /** The fee for locking {@code cents} more into a private company of this type with this capital. */
    public static long fee(BusinessType type, long capitalCents, long cents) {
        return fee(type, capitalCents, cents, FEE_SLOPE, 0);
    }

    /** The fee for locking {@code cents} more into this company. */
    public static long fee(PlayerCompany company, long cents) {
        BusinessType type = company.type().orElse(null);
        if (type == null) {
            return 0;
        }
        return fee(type, company.capitalCents(), cents, feeSlope(company),
                company.listing().map(Listing::primaryCreditCents).orElse(0L));
    }

    /** The fee on the next emerald locked at {@code slope}, as a share of it. */
    public static double feeRate(BusinessType type, long capitalCents, double slope) {
        return slope * Math.max(0, capitalCents / (double) type.capitalCents() - 1);
    }

    /** The fee on the next emerald locked into a private company, as a share of it. */
    public static double feeRate(BusinessType type, long capitalCents) {
        return feeRate(type, capitalCents, FEE_SLOPE);
    }

    /** The most capital a company of this type can have, depending on whether it is private or fully floated public. */
    public static long maxCapital(BusinessType type, boolean listed) {
        return Math.round(type.capitalCents() * maxScale(listed));
    }

    /** The most capital a listed company of this type can have at this float. */
    public static long maxCapital(BusinessType type, boolean listed, long founderShares, long publicShares, long carryShares) {
        return Math.round(type.capitalCents() * maxScale(listed, founderShares, publicShares, carryShares));
    }

    /** The most capital this company can currently have, accounting for its public float. */
    public static long maxCapital(PlayerCompany company) {
        return company.type().map(type -> Math.round(type.capitalCents() * maxScale(company))).orElse(0L);
    }

    /** The most capital a fully floated listed company of this type can have. */
    public static long maxCapital(BusinessType type) {
        return maxCapital(type, true);
    }

    /** The most that {@code spareCents} can lock into a company of this type with this capital, after the fee and within {@code maxCapitalCents}. */
    public static long most(BusinessType type, long capitalCents, long spareCents, long maxCapitalCents, double slope, long primaryCreditCents) {
        long low = 0;
        long high = Math.max(0, Math.min(spareCents, maxCapitalCents - capitalCents));
        while (low < high) {
            long mid = low + (high - low + 1) / 2;
            if (mid + fee(type, capitalCents, mid, slope, primaryCreditCents) <= spareCents) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return low;
    }

    /** The most that {@code spareCents} can lock into a company of this type with this capital, after the fee and within its scale cap. */
    public static long most(BusinessType type, long capitalCents, long spareCents, boolean listed, double slope, long primaryCreditCents) {
        return most(type, capitalCents, spareCents, maxCapital(type, listed), slope, primaryCreditCents);
    }

    /** The most that {@code spareCents} can lock into a private company of this type with this capital, after the fee and within {@link #PRIVATE_MAX_SCALE}. */
    public static long most(BusinessType type, long capitalCents, long spareCents) {
        return most(type, capitalCents, spareCents, false, FEE_SLOPE, 0);
    }

    /** How many crew lead places a company with this capital has: one for each full step of size above its type's. */
    public static int leadPlaces(BusinessType type, long capitalCents) {
        // A hair under a whole step still counts as one, so rounding in the capital never hides a place.
        return (int) Math.max(0, Math.floor(capitalCents / (double) type.capitalCents() + 1e-9) - 1);
    }
}
