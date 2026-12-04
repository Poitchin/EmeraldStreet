package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The Ministry's purse. Everything the government takes goes in and everything it hands out comes out, and it can never pay out more
 * than it holds, so the government can't print emeralds. The one exception is its starting fund, created once when the exchange
 * first has a Treasury, so that it has something to lend before anyone has paid much tax. It lends to new companies (see
 * {@link #LOAN_DEPOSIT}), and a loan that defaults is lost to it, so a default creates no emeralds either.
 *
 * <p>Only players' money passes through it. A trader's money is made up, and if its tax or levies went in, they could come out again
 * as a player's grant or loan. Like the ledger, nothing reads the balance to set a price, a rate or a policy, so seeing it, which
 * every player can, gives no edge. {@link Exchange#ledgerMismatch()} checks it against the players' ledger.
 */
public final class Treasury {
    /** The share of each week's realized profit that is taxed. */
    public static final double TAX_RATE = 0.15;
    /** Enough for a few small business loans, once they exist. */
    public static final long STARTING_FUND_CENTS = 5_000 * Money.CENTS_PER_EMERALD;

    /**
     * The share of a company's capital its founder must put in to borrow the rest. Failing costs at least this and the founding fee,
     * which is what makes borrowing and failing until a risky company pays off a losing plan. See {@code LoanTest}.
     */
    public static final double LOAN_DEPOSIT = 1.0 / 3;
    /** Interest on a small business loan, a game month, charged daily on what's owed. */
    public static final double LOAN_MONTHLY_RATE = 0.01;
    /** The share of arrears a whole week left unpaid that's fined each tax day. */
    public static final double ARREARS_FINE = 0.1;
    /** Days after a default before the Ministry lends to the same owner again. */
    public static final int LOAN_BAN_DAYS = 90;

    public static final Codec<Treasury> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("balance").forGetter(Treasury::balance),
            Codec.LONG.fieldOf("fund").forGetter(Treasury::fund),
            Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("defaults", Map.of()).forGetter(t -> t.defaults)
    ).apply(i, Treasury::new));

    private long balance;
    private final long fund;
    /** The day each owner last defaulted on a loan, by owner ID, until the ban is over. */
    private final Map<String, Long> defaults = new HashMap<>();

    private Treasury(long balance, long fund) {
        this.balance = balance;
        this.fund = fund;
    }

    private Treasury(long balance, long fund, Map<String, Long> defaults) {
        this(balance, fund);
        this.defaults.putAll(defaults);
    }

    /** A new Treasury holding its starting fund. */
    static Treasury founded() {
        return new Treasury(STARTING_FUND_CENTS, STARTING_FUND_CENTS);
    }

    public long balance() {
        return balance;
    }

    /** The starting fund, which is the only money it ever had that wasn't taken from a player first. */
    public long fund() {
        return fund;
    }

    void collect(long cents) {
        balance = Math.addExact(balance, cents);
    }

    /** Pays out up to {@code cents}, never more than it holds, and returns what it paid. */
    long pay(long cents) {
        long paid = Math.clamp(cents, 0, balance);
        balance -= paid;
        return paid;
    }

    /** What the Ministry lends towards a company of this type: the capital less the deposit, in whole emeralds. */
    public static long loanFor(BusinessType type) {
        long loan = Math.round(type.capitalCents() * (1 - LOAN_DEPOSIT));
        return loan - loan % Money.CENTS_PER_EMERALD;
    }

    /** A day's interest on what's owed, rounded up so that a loan can't shrink to a size that never accrues. */
    static long dailyInterest(long owedCents) {
        return owedCents <= 0 ? 0 : (long) Math.ceil(owedCents * LOAN_MONTHLY_RATE / PlayerCompany.DAYS_PER_MONTH);
    }

    /** Days before this owner can borrow again, or 0 if they can now. */
    public long banDaysLeft(UUID owner, long today) {
        Long day = defaults.get(owner.toString());
        return day == null ? 0 : Math.max(0, day + LOAN_BAN_DAYS - today);
    }

    void recordDefault(UUID owner, long today) {
        defaults.put(owner.toString(), today);
        defaults.values().removeIf(day -> today - day >= LOAN_BAN_DAYS);
    }

    /** The fine on this much arrears, rounded up so that a small debt can't dodge it. */
    static long fineOn(long arrearsCents) {
        return arrearsCents <= 0 ? 0 : (long) Math.ceil(arrearsCents * ARREARS_FINE);
    }

    /** The tax due on this much realized profit. Rounded down, so the Ministry never takes a cent it isn't owed. */
    static long taxOn(long profitCents) {
        return profitCents <= 0 ? 0 : (long) Math.floor(profitCents * TAX_RATE);
    }

    /**
     * What the Treasury should hold according to the players' ledger: the fund, plus tax, corporate tax, fines, growth fees, levies and loan repayments, less grants and
     * loans. Anything else means money reached or left it without a ledger line.
     */
    long expected(Ledger ledger) {
        return fund + ledger.total(Ledger.Line.TAX) + ledger.total(Ledger.Line.CORPORATE_TAX) + ledger.total(Ledger.Line.FINES)
                + ledger.total(Ledger.Line.GROWTH_FEES)
                + ledger.total(Ledger.Line.POLICY_LEVIES)
                - ledger.total(Ledger.Line.POLICY_GRANTS)
                - ledger.total(Ledger.Line.LOANS_LENT) + ledger.total(Ledger.Line.LOANS_REPAID)
                - ledger.total(Ledger.Line.PENSION_INVESTED) + ledger.total(Ledger.Line.PENSION_RETURNED);
    }
}
