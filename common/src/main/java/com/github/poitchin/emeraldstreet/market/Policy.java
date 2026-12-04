package com.github.poitchin.emeraldstreet.market;

/**
 * Something a government does to money, such as a subsidy, a tax cut or cheaper loans. The Ministry's own are {@link Ministry.Measure}s,
 * and tests can set their own through {@link Exchange#setPolicies}.
 *
 * <p>{@link Exchange} offers every cost and payout to its active policies as it happens, as a {@link Flow} and its amount, and each
 * policy may add to it or take from it. What they add or take moves on its own, as {@link Ledger.Line#POLICY_GRANTS} or
 * {@link Ledger.Line#POLICY_LEVIES}, and the flow itself is left alone. So the flow keeps its own ledger line, wages paid still equal
 * the traders' {@link Ledger.Line#WAGES_EARNED}, and a company's monthly cap still counts only its own earnings. A policy is told the
 * kind of flow and the type of business, never who pays, so it can't single out a player.
 *
 * <p>A company's share goes into or out of its vault, and a levy never takes more than the vault holds. An account's share is income,
 * and a levy can leave a debt, like interest. Grants to companies aren't held to the monthly cap, so a policy should never grant
 * more than the flow it's given.
 *
 * <p>A player's levy goes into the {@link Treasury} and a player's grant is paid from it, cut to what it holds, so a policy can't
 * create emeralds. A trader's share is made up, like the rest of its money, and never touches the Treasury.
 */
@FunctionalInterface
public interface Policy {
    /** A cost or payout a policy can adjust. {@code company} says whether its share moves through a company's vault. */
    enum Flow {
        /** A day's interest on borrowed money. */
        INTEREST(false),
        /** Dividends paid to a holder. */
        DIVIDENDS_PAID(false),
        /** Dividends a short owes. */
        DIVIDENDS_OWED(false),
        /** The fee for founding a company, paid by its owner. */
        FOUNDING_FEE(false),
        /** A week's tax on a player's realized profit. What a policy changes here is neither profit nor loss, so it's never taxed. */
        TAX(false),
        /**
         * A week's tax on profit an owner took out of companies. Its business type is null, since the profit may have come from
         * companies of several types.
         */
        CORPORATE_TAX(false),
        /** A day's simulated earnings. */
        COMPANY_EARNINGS(true),
        /** A day's disasters, fees and other losses. */
        COMPANY_LOSSES(true),
        /** Wages and severance paid to staff. */
        COMPANY_WAGES(true),
        /** A day's interest on a company's small business loan, added to what it owes. A policy's share moves through the vault. */
        LOAN_INTEREST(true),
        /** The fee for growing a company, paid from its vault to the Treasury. A policy's share moves through the vault. */
        GROWTH_FEE(true),
        /** What a buyer paid into a startup's vault for the whole company, which then closed. */
        ACQUISITION(true),
        /**
         * A luxury bought in the Shop, or a week of one. A levy is on top of the price and never takes more than the player could still
         * withdraw, and neither a levy nor a grant is profit or loss, so a luxury stays no deduction from tax.
         */
        LUXURY(false),
        /** The fee for a bank card, or for replacing one. A levy is on top and, like a luxury's, never takes more than could be withdrawn. */
        CARD_FEE(false);

        private final boolean company;

        Flow(boolean company) {
            this.company = company;
        }

        public boolean company() {
            return company;
        }
    }

    /**
     * What this policy adds to or takes from one flow.
     *
     * @param flow         what the money is
     * @param businessType the type of the company it belongs to, or null if it has nothing to do with one
     * @param cents        how much the flow moves, always more than 0
     * @return cents in the account's or company's favour, or below 0 for what it takes, and 0 to leave the flow alone
     */
    long adjust(Flow flow, String businessType, long cents);
}
