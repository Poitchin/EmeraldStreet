package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A record of every emerald that enters, leaves or is created by the exchange. It only records: nothing in the game reads it to
 * decide a price, a fee or a payout. Any new path that moves money needs its own {@link Line}, and
 * {@link Exchange#ledgerMismatch()} shows when one is missing, because the lines must add up to every balance to the cent.
 */
public final class Ledger {
    /** How many weekly statements are kept. */
    static final int STATEMENT_HISTORY = 8;
    /** A week's change in emeralds conjured counts as big from this share of what the exchange owes. */
    private static final double SHARP_CHANGE = 0.1;
    /** So that pennies on a quiet server aren't called a policy. */
    private static final long SMALL_CHANGE_CENTS = 10 * Money.CENTS_PER_EMERALD;
    /** Lines the Minister has for each state. */
    static final int MINISTER_LINES = 3;
    /** Every state the Minister can comment on, as part of a headline's ID. */
    static final List<String> MINISTER_STATES = List.of("idle", "auditors", "easing", "surplus", "negative", "sufficient", "stewardship");

    /** Each has its name in saves, and what it does to the sum of all balances, or 0 if it only adds detail to other lines. */
    public enum Line {
        DEPOSITED("deposited", 1),
        WITHDRAWN("withdrawn", -1),
        /** Deposits less withdrawals in a world from before the ledger existed. */
        EARLIER_DEPOSITS("earlier_deposits", 1),
        /** What open positions cost, less what shorts were sold for. It comes back when they close. */
        TIED_UP("tied_up", -1),
        TRADES_WON("trades_won", 1),
        TRADES_LOST("trades_lost", -1),
        DIVIDENDS_PAID("dividends_paid", 1),
        DIVIDENDS_OWED("dividends_owed", -1),
        INTEREST("interest", -1),
        DELISTING_GAINS("delisting_gains", 1),
        DELISTING_LOSSES("delisting_losses", -1),
        /** What settling positions in a company that went bankrupt made or lost, against what they cost. */
        BANKRUPTCY_GAINS("bankruptcy_gains", 1),
        BANKRUPTCY_LOSSES("bankruptcy_losses", -1),
        /** What settling the shares a reverse split couldn't keep whole made or lost, against what they cost. */
        SPLIT_GAINS("split_gains", 1),
        SPLIT_LOSSES("split_losses", -1),
        /** Profit from before the ledger existed, which can't be split up, and can be negative. */
        EARLIER_PROFIT("earlier_profit", 1),
        /** Included in trades won and lost. */
        FEES("fees", 0),
        /** Included in trades lost. */
        FORCED_LOSSES("forced_losses", 0),
        /** Paid to found a player company, and gone for good. */
        FOUNDING_FEES("founding_fees", -1),
        /** Simulated earnings paid into player companies' vaults. */
        COMPANY_EARNINGS("company_earnings", 1),
        /** Salaries and severance paid from player companies' vaults to the NPC traders they employ. It leaves the players' money. */
        COMPANY_WAGES("company_wages", -1),
        /** Disasters, scandals, and what was left in a vault when its company went bankrupt. */
        COMPANY_LOSSES("company_losses", -1),
        /** What is in player companies' vaults. Like tied up, it's neither created nor removed, and comes back when they close. */
        IN_COMPANIES("in_companies", -1),
        /** Only in the traders' book: the wages they were paid, which arrive from the players' {@link #COMPANY_WAGES}. */
        WAGES_EARNED("wages_earned", 1),
        /**
         * Only in the traders' book: wages paid to people from the hiring {@link Pool}, who have no account. With
         * {@link #WAGES_EARNED} it equals the players' {@link #COMPANY_WAGES}. Their savings aren't balances, so it changes none.
         */
        HIRED_WAGES("hired_wages", 0),
        /** What government {@link Policy}s added to accounts and company vaults, on top of the flows they adjusted. */
        POLICY_GRANTS("policy_grants", 1),
        /** What government {@link Policy}s took from accounts and company vaults, on top of the flows they adjusted. */
        POLICY_LEVIES("policy_levies", -1),
        /** Tax on players' realized profit, paid into the {@link Treasury}. */
        TAX("tax", -1),
        /** Small business loans paid from the {@link Treasury} into player companies' vaults. */
        LOANS_LENT("loans_lent", 1),
        /** What vaults paid back to the {@link Treasury}, interest included. */
        LOANS_REPAID("loans_repaid", -1),
        /** Interest added to what companies owe. It's paid, if ever, as part of {@link #LOANS_REPAID}. */
        LOAN_INTEREST("loan_interest", 0),
        /** What was still owed when a company with a loan closed or went bankrupt without the vault to repay it. */
        LOANS_WRITTEN_OFF("loans_written_off", 0),
        /** Fines for arrears and, later, for breaking the rules, paid into the Treasury. */
        FINES("fines", -1),
        /** Tax on profit owners took out of their companies beyond what they put in, paid into the {@link Treasury}. */
        CORPORATE_TAX("corporate_tax", -1),
        /** Paid to list a player company on the exchange, and gone for good. */
        LISTING_FEES("listing_fees", -1),
        /** Headhunters' retainers and fees, paid from vaults to poach a rival's staff, and gone for good. */
        HEADHUNTER_FEES("headhunter_fees", -1),
        /** Paid from vaults to check a candidate's references before hiring or poaching, and gone for good. */
        REFERENCE_FEES("reference_fees", -1),
        /** What owners paid from their own accounts when a cover-up came out and its company's vault couldn't, or had closed. */
        COVER_UPS("cover_ups", -1),
        /** Paid from vaults to the {@link Treasury} for growing a company, rising with its size. See {@link Growth}. */
        GROWTH_FEES("growth_fees", -1),
        /** What players spent in the Shop, weekly charges included. Gone for good: nothing is ever bought back. */
        LUXURIES("luxuries", -1),
        /**
         * Cash escrowed in resting bids on the player-company {@link OrderBook}. Like {@link #IN_COMPANIES},
         * it's neither created nor removed, and equals {@link OrderBook#totalEscrowedCash()}.
         */
        IN_ORDER_BOOK("in_order_book", -1),
        /** What the {@link PensionFund} paid from the {@link Treasury} to buy shares in listed player companies. */
        PENSION_INVESTED("pension_invested", 1),
        /** What the {@link PensionFund} returned to the {@link Treasury} from dividends, resales, buybacks, and redemptions. */
        PENSION_RETURNED("pension_returned", -1),
        /** Paid for bank cards, replacements included, and gone for good. */
        CARD_FEES("card_fees", -1),
        /** Included in withdrawn: what bank cards paid villagers, which leaves the economy as a withdrawal's emeralds do. */
        CARD_PAYMENTS("card_payments", 0),
        /** What buyers paid into startups' vaults for the whole company, which then closed. Created, like earnings. */
        ACQUISITIONS("acquisitions", 1);

        final String id;
        final int sign;

        Line(String id, int sign) {
            this.id = id;
            this.sign = sign;
        }

        public String id() {
            return id;
        }
    }

    /**
     * One week's accounts. All the amounts are totals for the exchange's whole life, not for the week.
     *
     * @param cash           the sum of all balances
     * @param valued         whether every position could be valued. If not, positions, debts, promises and the change are 0
     * @param positions      what all positions would bring in if closed today, after slippage and fees
     * @param debts          what accounts would still owe after closing everything, which nobody expects back
     * @param promises       what the accounts with money would receive if they closed everything today
     * @param conjuredChange how far emeralds conjured moved since the last statement that could be valued
     * @param minister       the ID of the Minister's headline
     */
    public record Statement(long week, List<Long> lines, boolean valued, long cash, long positions, long debts, long promises,
                            long conjuredChange, String minister) {
        /** Here and not in Ledger, because clients load this class first and it mustn't need Ledger while it loads. */
        private static final Codec<Map<String, Long>> TOTALS = Codec.unboundedMap(Codec.STRING, Codec.LONG);
        static final Codec<Statement> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.LONG.fieldOf("week").forGetter(Statement::week),
                TOTALS.fieldOf("lines").forGetter(statement -> toMap(statement.lines)),
                Codec.BOOL.optionalFieldOf("valued", false).forGetter(Statement::valued),
                Codec.LONG.optionalFieldOf("cash", 0L).forGetter(Statement::cash),
                Codec.LONG.optionalFieldOf("positions", 0L).forGetter(Statement::positions),
                Codec.LONG.optionalFieldOf("debts", 0L).forGetter(Statement::debts),
                Codec.LONG.optionalFieldOf("promises", 0L).forGetter(Statement::promises),
                Codec.LONG.optionalFieldOf("conjured_change", 0L).forGetter(Statement::conjuredChange),
                Codec.STRING.optionalFieldOf("minister", "").forGetter(Statement::minister)
        ).apply(i, (week, lines, valued, cash, positions, debts, promises, change, minister) ->
                new Statement(week, fromMap(lines), valued, cash, positions, debts, promises, change, minister)));

        public long line(Line line) {
            return lines.get(line.ordinal());
        }

        public long vault() {
            return vaultOf(lines);
        }

        public long netCreated() {
            return netCreatedOf(lines);
        }

        /** A statement from before player companies has fewer lines, so this is 0 for it. */
        public long companyNet() {
            return lines.size() < Line.values().length ? 0 : companyNetOf(lines);
        }

        /** What policies granted and the Treasury lent/invested, less tax, corporate tax, growth fees, levies, fines, repayments and pension returns: below 0 when the government takes more than it gives. */
        public long governmentNet() {
            return line(Line.POLICY_GRANTS) + line(Line.LOANS_LENT) + line(Line.PENSION_INVESTED) - line(Line.POLICY_LEVIES) - line(Line.TAX)
                    - line(Line.LOANS_REPAID) - line(Line.PENSION_RETURNED) - line(Line.FINES) - line(Line.CORPORATE_TAX)
                    - line(Line.GROWTH_FEES);
        }

        /** Everything the exchange has made up over its whole life, whether already withdrawn or still in accounts. */
        public long conjured() {
            return valued ? promises - vault() : 0;
        }
    }

    /** What the exchange would owe if everyone closed everything now. See {@link Statement}. */
    public record Audit(boolean valued, long cash, long positions, long debts, long promises) {
    }

    public static final Codec<Ledger> CODEC = RecordCodecBuilder.create(i -> i.group(
            Statement.TOTALS.optionalFieldOf("lines", Map.of()).forGetter(ledger -> toMap(ledger.totals())),
            Codec.LONG.optionalFieldOf("weeks", 0L).forGetter(ledger -> ledger.weeks),
            Statement.CODEC.listOf().optionalFieldOf("statements", List.of()).forGetter(ledger -> ledger.statements)
    ).apply(i, (lines, weeks, statements) -> new Ledger(fromMap(lines), weeks, statements)));

    private final long[] totals = new long[Line.values().length];
    private long weeks;
    private final List<Statement> statements;

    Ledger() {
        this(List.of(), 0, List.of());
    }

    private Ledger(List<Long> lines, long weeks, List<Statement> statements) {
        for (int i = 0; i < lines.size(); i++) {
            totals[i] = lines.get(i);
        }
        this.weeks = weeks;
        this.statements = new ArrayList<>(statements);
    }

    /** For a world from before the ledger: everything so far can be worked out from the accounts, and balances exactly. */
    static Ledger opening(Collection<Account> accounts) {
        Ledger ledger = new Ledger();
        for (Account account : accounts) {
            ledger.add(Line.EARLIER_DEPOSITS, account.balance() + account.totalCost() - account.realized());
            ledger.add(Line.EARLIER_PROFIT, account.realized());
            ledger.add(Line.TIED_UP, account.totalCost());
            ledger.add(Line.FEES, account.feesPaid());
        }
        return ledger;
    }

    private static Map<String, Long> toMap(List<Long> lines) {
        return Stream.of(Line.values()).filter(line -> lines.get(line.ordinal()) != 0)
                .collect(Collectors.toMap(line -> line.id, line -> lines.get(line.ordinal())));
    }

    /** A line missing from a save is 0, and a name this version doesn't know is ignored. */
    private static List<Long> fromMap(Map<String, Long> saved) {
        return Stream.of(Line.values()).map(line -> saved.getOrDefault(line.id, 0L)).toList();
    }

    private static long vaultOf(List<Long> lines) {
        return lines.get(Line.DEPOSITED.ordinal()) - lines.get(Line.WITHDRAWN.ordinal()) + lines.get(Line.EARLIER_DEPOSITS.ordinal());
    }

    /** What every source has created less what every drain has removed. Deposits and open positions are neither. */
    private static long netCreatedOf(List<Long> lines) {
        long net = 0;
        for (Line line : Line.values()) {
            if (line != Line.DEPOSITED && line != Line.WITHDRAWN && line != Line.EARLIER_DEPOSITS && line != Line.TIED_UP
                    && line != Line.IN_COMPANIES && line != Line.IN_ORDER_BOOK) {
                net += line.sign * lines.get(line.ordinal());
            }
        }
        return net;
    }

    void add(Line line, long cents) {
        totals[line.ordinal()] += cents;
    }

    /** The account's figures before something happens to it, so that the ledger records what really changed. */
    record Before(long balance, long realized, long fees) {
        static Before of(Account account) {
            return new Before(account.balance(), account.realized(), account.feesPaid());
        }
    }

    /** Measured around the whole attempt, so an order that was refused and undone records nothing. */
    void recordTrade(Before before, Account account) {
        record(before, account, Line.TRADES_WON, Line.TRADES_LOST);
    }

    void recordDelisting(Before before, Account account) {
        record(before, account, Line.DELISTING_GAINS, Line.DELISTING_LOSSES);
    }

    void recordBankruptcy(Before before, Account account) {
        record(before, account, Line.BANKRUPTCY_GAINS, Line.BANKRUPTCY_LOSSES);
    }

    void recordSplit(Before before, Account account) {
        record(before, account, Line.SPLIT_GAINS, Line.SPLIT_LOSSES);
    }

    private void record(Before before, Account account, Line gains, Line losses) {
        long balance = account.balance() - before.balance();
        long realized = account.realized() - before.realized();
        add(realized > 0 ? gains : losses, Math.abs(realized));
        // Money that left the balance without becoming a loss is in a position, and money that came back was in one.
        add(Line.TIED_UP, realized - balance);
        add(Line.FEES, account.feesPaid() - before.fees());
    }

    /** Player companies' founding, listing, headhunters' and reference fees, earnings, acquisitions, wages, losses and cover-ups together, as created less removed. Growth fees go to the Treasury and belong to {@link Statement#governmentNet()}. */
    static long companyNetOf(List<Long> lines) {
        return lines.get(Line.COMPANY_EARNINGS.ordinal()) + lines.get(Line.ACQUISITIONS.ordinal()) - lines.get(Line.COMPANY_WAGES.ordinal())
                - lines.get(Line.COMPANY_LOSSES.ordinal()) - lines.get(Line.FOUNDING_FEES.ordinal()) - lines.get(Line.LISTING_FEES.ordinal())
                - lines.get(Line.HEADHUNTER_FEES.ordinal()) - lines.get(Line.REFERENCE_FEES.ordinal())
                - lines.get(Line.COVER_UPS.ordinal());
    }

    /** What companies should still owe the Treasury: lent and interest, less repaid and written off. */
    long expectedLoans() {
        return total(Line.LOANS_LENT) + total(Line.LOAN_INTEREST) - total(Line.LOANS_REPAID) - total(Line.LOANS_WRITTEN_OFF);
    }

    /** What the sum of all balances should be. */
    long expectedBalances() {
        long sum = 0;
        for (Line line : Line.values()) {
            sum += line.sign * totals[line.ordinal()];
        }
        return sum;
    }

    /** Weekly statements published so far. */
    long weeks() {
        return weeks;
    }

    public long total(Line line) {
        return totals[line.ordinal()];
    }

    public long vault() {
        return vaultOf(totals());
    }

    public long netCreated() {
        return netCreatedOf(totals());
    }

    /**
     * Net created as the Ministry's thermostat reads it: without {@link Line#LUXURIES} and without {@link PensionFund} capital transfers.
     * What players spend in the Shop is their own choice to show off, and Pension Fund equity investments are Treasury balance-sheet
     * transfers that mustn't sway Ministry policy choices.
     */
    public long thermostatNet() {
        return netCreated() + total(Line.LUXURIES) - total(Line.PENSION_INVESTED) + total(Line.PENSION_RETURNED);
    }

    private List<Long> totals() {
        return Arrays.stream(totals).boxed().toList();
    }

    /** The latest weekly statement, if one has been published. */
    public Optional<Statement> latest() {
        return statements.isEmpty() ? Optional.empty() : Optional.of(statements.getLast());
    }

    List<Statement> statements() {
        return List.copyOf(statements);
    }

    Statement publish(Audit audit) {
        weeks++;
        long change = 0;
        if (audit.valued()) {
            long conjured = audit.promises() - vault();
            for (Statement earlier : statements.reversed()) {
                if (earlier.valued()) {
                    change = conjured - earlier.conjured();
                    break;
                }
            }
        }
        Statement statement = new Statement(weeks, totals(), audit.valued(), audit.cash(), audit.positions(), audit.debts(),
                audit.promises(), change, ministerLine(audit, change));
        statements.add(statement);
        while (statements.size() > STATEMENT_HISTORY) {
            statements.removeFirst();
        }
        return statement;
    }

    private String ministerLine(Audit audit, long change) {
        return "minister_" + ministerState(audit, change) + "_" + Math.floorMod(weeks, MINISTER_LINES);
    }

    private String ministerState(Audit audit, long change) {
        if (!audit.valued()) {
            return "auditors";
        }
        long vault = vault();
        if (vault == 0 && audit.promises() == 0 && total(Line.DEPOSITED) == 0) {
            return "idle";
        }
        long sharp = Math.max(SMALL_CHANGE_CENTS, (long) (audit.promises() * SHARP_CHANGE));
        if (change >= sharp) {
            return "easing";
        }
        if (change <= -SMALL_CHANGE_CENTS) {
            return "surplus";
        }
        if (vault < 0) {
            return "negative";
        }
        return vault >= audit.promises() ? "stewardship" : "sufficient";
    }

    /** Good news is what the Minister wants to be seen with. */
    static int ministerDirection(String id) {
        if (id.contains("_stewardship_") || id.contains("_surplus_")) {
            return 1;
        }
        return id.contains("_negative_") || id.contains("_easing_") ? -1 : 0;
    }
}
