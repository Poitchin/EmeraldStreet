package com.github.poitchin.emeraldstreet.market;

import java.util.List;
import java.util.Optional;

/**
 * Tax, corporate tax and arrears, the policies applied to every cost and payout, and the Ministry's thermostat. It shares the
 * {@link Exchange}'s accounts, ledger and Treasury.
 */
final class TaxOffice {
    private final Exchange exchange;

    TaxOffice(Exchange exchange) {
        this.exchange = exchange;
    }

    /**
     * The tax due on what this account has realized since tax was last settled, after losses carried forward. Traders aren't taxed,
     * because their money is made up and the Treasury's isn't.
     */
    public long taxOwed(Account account) {
        return exchange.taxEnabled && !account.isTrader() ? Treasury.taxOn(account.taxable()) : 0;
    }

    /** The corporate tax due on profit this account took out of companies since the last tax day, beyond what it had put in. */
    public long corporateTaxOwed(Account account) {
        return exchange.taxEnabled && !account.isTrader() ? Treasury.taxOn(account.companyGains()) : 0;
    }

    /**
     * Settles a player's tax and corporate tax for the week, after dividends, into the Treasury. Tax with too little cash to pay it leaves a debt, like a
     * margin loan, and nothing a player holds is seized. While an operator has tax off, the week's profit and losses are forgotten.
     */
    void collectTax(Account account, List<News> news) {
        if (account.isTrader()) {
            return;
        }
        long tax = taxOwed(account);
        long corporate = corporateTaxOwed(account);
        if (!exchange.taxEnabled || account.taxUnset()) {
            account.forgiveTax();
            return;
        }
        fineArrears(account, news);
        account.payTax(tax);
        account.payCorporateTax(corporate);
        if (tax == 0 && corporate == 0) {
            account.noteArrears(0);
            return;
        }
        long change = 0;
        if (tax > 0) {
            exchange.ledger.add(Ledger.Line.TAX, tax);
            exchange.treasury.collect(tax);
            change = playerPolicyChange(Policy.Flow.TAX, null, tax);
            if (change != 0) {
                account.adjustTax(change);
                recordPolicy(exchange.ledger, change);
            }
        }
        long corporateChange = 0;
        if (corporate > 0) {
            exchange.ledger.add(Ledger.Line.CORPORATE_TAX, corporate);
            exchange.treasury.collect(corporate);
            corporateChange = playerPolicyChange(Policy.Flow.CORPORATE_TAX, null, corporate);
            if (corporateChange != 0) {
                account.adjustCorporateTax(corporateChange);
                recordPolicy(exchange.ledger, corporateChange);
            }
        }
        long paid = tax - change + corporate - corporateChange;
        account.recordActivity(exchange.today(), "tax", -paid);
        account.noteArrears(paid);
        account.addNotice(account.arrears() > 0 ? "tax_debt" : "tax_paid", Money.format(paid));
        account.addAchievement(Achievements.DEATH_AND_TAXES);
    }

    /**
     * Fines arrears that a whole week didn't pay, into the Treasury (a cover-up's wait one more tax day, since they can come at any hour), freezes new buying and shorting until they're paid, and names
     * the account in a headline. Each emerald of arrears is fined once, so arrears left unpaid for months don't compound. A fine is a
     * punishment, not a cost of business, so it isn't offered to policies.
     */
    private void fineArrears(Account account, List<News> news) {
        account.settleArrears();
        long unfined = account.arrearsDue();
        if (unfined <= 0) {
            account.arrearsWaited();
            return;
        }
        long fine = Treasury.fineOn(unfined);
        account.fine(fine);
        account.recordActivity(exchange.today(), "fine", -fine);
        account.arrearsWaited();
        exchange.ledger.add(Ledger.Line.FINES, fine);
        exchange.treasury.collect(fine);
        account.addNotice("tax_fined", Money.format(fine), Money.format(account.arrears()));
        account.addAchievement(Achievements.FROZEN_ASSETS);
        String name = account.name().isEmpty() ? "?" : account.name();
        news.add(exchange.market.report("tax_scandal_" + Math.floorMod(exchange.ledger.weeks(), Exchange.TAX_SCANDAL_LINES), -1, name));
    }

    /** What the policies add to or take from an amount of one flow. */
    private long policyChange(Policy.Flow flow, String businessType, long cents) {
        long change = 0;
        if (cents > 0) {
            for (Policy policy : exchange.policies) {
                change = Math.addExact(change, policy.adjust(flow, businessType, cents));
            }
            if (exchange.ministryEnabled) {
                for (Policy policy : exchange.ministry.inForce()) {
                    change = Math.addExact(change, policy.adjust(flow, businessType, cents));
                }
            }
        }
        return change;
    }

    /** The Ministry's day, with a headline for each measure announced, taking effect or lapsing. */
    void runMinistry(List<News> news) {
        Ministry.Day day = exchange.ministry.run(exchange.today(), exchange.ledger.thermostatNet(), () -> {
            Ledger.Audit audit = exchange.audit();
            return audit.valued() ? Optional.of(audit.promises()) : Optional.empty();
        }, exchange.market.seed());
        for (Ministry.Enacted e : day.announced()) {
            news.add(exchange.market.report("policy_announced_" + e.measure().id(), e.measure().stance(), Long.toString(Ministry.NOTICE_DAYS)));
        }
        for (Ministry.Enacted e : day.started()) {
            news.add(exchange.market.report("policy_starts_" + e.measure().id(), e.measure().stance()));
        }
        for (Ministry.Enacted e : day.ended()) {
            news.add(exchange.market.report("policy_ends_" + e.measure().id(), -e.measure().stance()));
        }
    }

    /**
     * Announces a measure now, to take effect in {@link Ministry#NOTICE_DAYS} days, whatever the thermostat says. For operators.
     *
     * @return the headline, or null while the Ministry is off
     */
    public News enact(Ministry.Measure measure) {
        if (!exchange.ministryEnabled) {
            return null;
        }
        exchange.ministry.enact(measure, exchange.today());
        return exchange.market.report("policy_announced_" + measure.id(), measure.stance(), Long.toString(Ministry.NOTICE_DAYS));
    }

    /**
     * What the policies change about a player's flow, as the Treasury can afford it: a grant is paid from it, and is cut to what it
     * holds. What a levy takes is added to it by whoever records the levy.
     */
    private long playerPolicyChange(Policy.Flow flow, String businessType, long cents) {
        exchange.ministry.tally(flow, businessType, cents);
        long change = policyChange(flow, businessType, cents);
        return change > 0 ? exchange.treasury.pay(change) : change;
    }

    /**
     * Gives or takes the policies' share of a flow that an account paid or received, as income. A trader's share is made up and
     * goes nowhere, since the Treasury only holds real emeralds.
     */
    void applyPolicies(Account account, Policy.Flow flow, String businessType, long cents) {
        long change = account.isTrader() ? policyChange(flow, businessType, cents) : playerPolicyChange(flow, businessType, cents);
        if (change != 0) {
            account.addIncome(change);
            recordPolicy(exchange.ledgerOf(account), change);
        }
    }

    /**
     * Gives or takes the policies' share of a luxury's price. Unlike other flows it's never income: buying a luxury isn't a loss for
     * tax, so nor is a levy on it, and a grant is a discount, not profit. A levy never takes more than {@code room}, what the player could
     * still withdraw, since the Shop never lends.
     */
    void applyLuxuryPolicies(Account account, long cents, long room) {
        applySpendPolicies(Policy.Flow.LUXURY, account, cents, room);
    }

    /** As {@link #applyLuxuryPolicies}, for any spending paid only from what could be withdrawn: a luxury or a bank card's fee. */
    void applySpendPolicies(Policy.Flow flow, Account account, long cents, long room) {
        long change = Math.max(playerPolicyChange(flow, null, cents), -room);
        if (change != 0) {
            account.addBalance(change);
            recordPolicy(exchange.ledger, change);
        }
    }

    /**
     * What the policies in force would add on top of a luxury costing this much, or 0 if they'd add nothing or give a discount. It
     * tallies nothing, so the Shop can show it and check it can be paid before anything is charged.
     */
    long luxuryLevy(long cents) {
        return spendLevy(Policy.Flow.LUXURY, cents);
    }

    /** As {@link #luxuryLevy}, for any spending paid only from what could be withdrawn. */
    long spendLevy(Policy.Flow flow, long cents) {
        return Math.max(0, -policyChange(flow, null, cents));
    }

    /** Puts the policies' share of a company's flow into its vault, or takes it out, never more than the vault holds. */
    void applyPolicies(PlayerCompany company, Policy.Flow flow, long cents) {
        long change = Math.max(playerPolicyChange(flow, company.typeId(), cents), -company.vaultCents());
        if (change != 0) {
            company.addToVault(change);
            exchange.ledger.add(Ledger.Line.IN_COMPANIES, change);
            recordPolicy(exchange.ledger, change);
        }
    }

    /** Records a policy's share, and puts a player's levy into the Treasury. A grant was already paid from it. */
    private void recordPolicy(Ledger book, long change) {
        book.add(change > 0 ? Ledger.Line.POLICY_GRANTS : Ledger.Line.POLICY_LEVIES, Math.abs(change));
        if (change < 0 && book == exchange.ledger) {
            exchange.treasury.collect(-change);
        }
    }
}
