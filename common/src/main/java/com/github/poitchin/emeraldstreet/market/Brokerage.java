package com.github.poitchin.emeraldstreet.market;

import com.github.poitchin.emeraldstreet.market.Exchange.Margin;
import com.github.poitchin.emeraldstreet.market.Exchange.Result;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The exchange's brokerage: deposits and withdrawals, buying, selling and shorting, standing orders, margin and its calls, interest
 * and dividends. It shares the {@link Exchange}'s accounts and ledger, and sends a listed player company's shares to {@link Listings}.
 */
final class Brokerage {
    private final Exchange exchange;

    Brokerage(Exchange exchange) {
        this.exchange = exchange;
    }

    /** Most of a company's depth a margin call sells at once, so one account can't flatten a price in a single hour. */
    private static final double MARGIN_CALL_CHUNK = 0.25;

    private static final int MAX_MARGIN_CALL_ORDERS = 64;

    /** What a bank card costs, and a replacement too: losing one should sting a little, cancelling never. */
    static final long CARD_FEE_CENTS = 25 * Money.CENTS_PER_EMERALD;

    /** What could leave the account now, as {@link #withdraw} sees it: the withdrawable less any gap between a vault and its loan. */
    private long free(UUID player, Account account) {
        return Math.max(0, withdrawable(player, account) - exchange.firms.loanGap(player));
    }

    /** A new card in this look, which is only a look: the server has checked it's one there is. */
    Result orderCard(UUID player, String design) {
        Account account = exchange.account(player);
        if (account.isTrader()) {
            return Result.NO_CARD;
        }
        Account.Card card = account.card();
        if (card.owed()) {
            return Result.CARD_WAITING;
        }
        long room = free(player, account);
        if (CARD_FEE_CENTS > room || exchange.taxOffice.spendLevy(Policy.Flow.CARD_FEE, CARD_FEE_CENTS) > room - CARD_FEE_CENTS) {
            return Result.INSUFFICIENT_FUNDS;
        }
        long before = account.balance();
        account.addBalance(-CARD_FEE_CENTS);
        exchange.ledger.add(Ledger.Line.CARD_FEES, CARD_FEE_CENTS);
        exchange.taxOffice.applySpendPolicies(Policy.Flow.CARD_FEE, account, CARD_FEE_CENTS, room - CARD_FEE_CENTS);
        account.recordActivity(exchange.today(), "card_fee", account.balance() - before);
        account.setCard(new Account.Card(Math.addExact(card.number(), 1), true, true, design));
        return Result.OK;
    }

    Result cancelCard(UUID player) {
        Account account = exchange.account(player);
        Account.Card card = account.card();
        if (!card.active()) {
            return Result.NO_CARD;
        }
        // A card still waiting to be handed over is cancelled with it: the fee bought the one that's now refused.
        account.setCard(new Account.Card(card.number(), false, false, card.design()));
        return Result.OK;
    }

    /** The daily limits an owner can set on their cards, in whole emeralds; 0 is none. */
    static final java.util.List<Long> CARD_LIMITS = java.util.List.of(0L, 16L, 64L, 256L);

    long cardRoom(UUID owner, int number) {
        if (!exchange.hasAccount(owner) || !exchange.account(owner).card().honours(number)) {
            return -1;
        }
        Account account = exchange.account(owner);
        return Math.min(free(owner, account) / Money.CENTS_PER_EMERALD, account.cardUse().leftOn(exchange.today()));
    }

    Result setCardLimit(UUID player, long emeraldsPerDay) {
        if (!CARD_LIMITS.contains(emeraldsPerDay)) {
            return Result.BAD_QUANTITY;
        }
        Account account = exchange.account(player);
        account.setCardUse(account.cardUse().withLimit(emeraldsPerDay));
        return Result.OK;
    }

    Result payByCard(UUID owner, int number, UUID holder, String holderName, long emeralds) {
        if (emeralds <= 0) {
            return Result.BAD_QUANTITY;
        }
        if (!exchange.hasAccount(owner) || !exchange.account(owner).card().honours(number)) {
            return Result.CARD_REFUSED;
        }
        if (emeralds > cardRoom(owner, number)) {
            return Result.INSUFFICIENT_FUNDS;
        }
        Account account = exchange.account(owner);
        long cents = emeralds * Money.CENTS_PER_EMERALD;
        account.addBalance(-cents);
        exchange.ledger.add(Ledger.Line.WITHDRAWN, cents);
        exchange.ledger.add(Ledger.Line.CARD_PAYMENTS, cents);
        account.setCardUse(account.cardUse().spend(exchange.today(), exchange.market.currentStep(), emeralds, !owner.equals(holder)));
        if (owner.equals(holder)) {
            account.recordActivity(exchange.today(), "card", -cents);
        } else {
            account.recordActivity(exchange.today(), "card_other", -cents, holderName);
            account.noteCardUsed(holderName, emeralds);
        }
        return Result.OK;
    }

    /** How many whole emeralds this deposit can accept before the balance hits its cap. */
    public long depositRoom(UUID player) {
        return (Exchange.MAX_BALANCE_CENTS - exchange.account(player).balance()) / Money.CENTS_PER_EMERALD;
    }

    public Margin margin(UUID player) {
        return margin(exchange.account(player));
    }

    Margin margin(Account account) {
        long value = account.balance();
        long exposure = 0;
        long borrowed = Math.max(0, -account.balance());
        for (Market.Stock stock : exchange.market.stocks()) {
            long held = account.shares(stock.company().ticker());
            if (held > 0 && stock.company().player()) {
                double book = exchange.listings.bookPerShare(stock.company().ticker());
                value += Pricing.redeem(book, held).total();
                exposure += Math.abs(held) * Math.round(book);
                continue;
            } else if (held > 0) {
                value += Pricing.sell(stock.company(), stock.priceCents(), held).total();
            } else if (held < 0) {
                value -= closingCost(stock, -held);
                borrowed += -held * stock.midCents();
            }
            exposure += Math.abs(held) * stock.midCents();
        }
        return new Margin(value, exposure, borrowed);
    }

    private static long closingCost(Market.Stock stock, long shares) {
        // Past this the sum would overflow, and no account could pay it anyway.
        return Pricing.impact(stock.company(), shares) > 10 ? Exchange.MAX_BALANCE_CENTS : Pricing.buy(stock.company(), stock.priceCents(), shares).total();
    }

    public void deposit(UUID player, long emeralds) {
        long cents = emeralds * Money.CENTS_PER_EMERALD;
        Account account = exchange.account(player);
        account.addBalance(cents);
        account.recordActivity(exchange.today(), "deposit", cents);
        exchange.ledger.add(Ledger.Line.DEPOSITED, cents);
    }

    /** Takes up to {@code emeralds} whole emeralds from the balance and returns how many it took. */
    public long withdraw(UUID player, long emeralds) {
        Account account = exchange.account(player);
        long taken = Math.clamp(emeralds, 0, free(player, account) / Money.CENTS_PER_EMERALD);
        long cents = taken * Money.CENTS_PER_EMERALD;
        account.addBalance(-cents);
        account.recordActivity(exchange.today(), "withdraw", -cents);
        exchange.ledger.add(Ledger.Line.WITHDRAWN, cents);
        return taken;
    }

    /**
     * Cash that may leave the account, for a withdrawal or a company's vault. Borrowed money never may, and nor may the tax owed so
     * far, or a player could empty the account the day before tax day. Nor may what a cover-up would cost if it came out, or an
     * owner could empty the account before it did.
     */
    long withdrawable(UUID player, Account account) {
        long available = Math.max(0, account.balance() - exchange.taxOffice.taxOwed(account) - exchange.taxOffice.corporateTaxOwed(account) - exchange.firms.coverUpRisk(player));
        if (account.hasShorts() && exchange.market.hasUnresolved()) {
            return 0;
        }
        if (account.hasShorts()) {
            // Money from a short sale isn't yours to take, only whatever is more than the position needs behind it.
            Margin margin = margin(account);
            available = Math.min(available, Math.max(0, margin.value() - (long) Math.ceil(Exchange.INITIAL_MARGIN * margin.exposure())));
        }
        return available;
    }

    /** Buys with cash already in the account, or buys back a short, which is always allowed because it reduces risk. */
    public Result buy(UUID player, String ticker, long shares) {
        return buy(player, ticker, shares, false);
    }

    /** Buys with whatever cash there is, borrowing the rest if the account has enough margin for it. */
    public Result marginBuy(UUID player, String ticker, long shares) {
        return buy(player, ticker, shares, true);
    }

    Result buy(UUID player, String ticker, long shares, boolean borrow) {
        if (exchange.listedOwners.containsKey(ticker)) {
            // Never borrowed: a loan from the exchange would end up in a vault or another player's pocket.
            return exchange.listings.marketBuy(player, ticker, shares);
        }
        return recorded(player, () -> fillBuy(player, ticker, shares, borrow));
    }

    /** The ledger measures around the whole order, so one that was refused and undone records nothing. */
    private Result recorded(UUID player, Supplier<Result> order) {
        Account account = exchange.account(player);
        Ledger.Before before = Ledger.Before.of(account);
        Result result = order.get();
        exchange.ledgerOf(account).recordTrade(before, account);
        return result;
    }

    /** What every order checks first: that the stock is listed and the number of shares is one an order may have. */
    private Result openingCheck(String ticker, long shares) {
        if (exchange.market.stock(ticker) == null) {
            return Result.UNKNOWN_COMPANY;
        }
        return Exchange.validShares(shares) ? Result.OK : Result.BAD_QUANTITY;
    }

    private Result fillBuy(UUID player, String ticker, long shares, boolean borrow) {
        Result opening = openingCheck(ticker, shares);
        if (opening != Result.OK) {
            return opening;
        }
        Market.Stock stock = exchange.market.stock(ticker);
        Company company = stock.company();
        if (Pricing.tooLarge(company, shares) || !stock.canMove(Pricing.impact(company, shares))) {
            return Result.TOO_LARGE;
        }
        Account account = exchange.account(player);
        long held = account.shares(ticker);
        if (held < 0 && shares > -held) {
            return Result.COVER_FIRST;
        }
        account.settleArrears();
        if (held >= 0 && account.taxFrozen()) {
            return Result.TAX_FROZEN;
        }
        if (held + shares > Exchange.MAX_HOLDING) {
            return Result.LIMIT_REACHED;
        }
        boolean penny = stock.priceCents() < Achievements.PENNY_STOCK_CENTS && shares >= Achievements.PENNY_STOCK_SHARES;
        Pricing.Fill fill = Pricing.buy(company, stock.priceCents(), shares);
        if (held >= 0 && !borrow && fill.total() > account.balance()) {
            return Result.INSUFFICIENT_FUNDS;
        }
        if (held >= 0 && borrow) {
            Result result = attemptBorrowing(account, stock, fill.impact(), () -> {
                account.recordBuy(ticker, shares, fill.total());
                account.addFees(fill.fee());
                account.recordActivity(exchange.today(), "buy", -fill.total(), Long.toString(shares), ticker);
            });
            if (result == Result.OK) {
                noteOrder(account, fill);
                noteBuy(account, penny);
            }
            return result;
        }
        account.recordBuy(ticker, shares, fill.total());
        account.addFees(fill.fee());
        account.recordActivity(exchange.today(), held < 0 ? "cover" : "buy", -fill.total(), Long.toString(shares), ticker);
        stock.move(fill.impact());
        noteOrder(account, fill);
        if (held >= 0) {
            noteBuy(account, penny);
        }
        return Result.OK;
    }

    static void noteBuy(Account account) {
        noteBuy(account, false);
    }

    static void noteBuy(Account account, boolean penny) {
        account.addAchievement(Achievements.VISIONARY);
        if (account.companiesHeld() >= Achievements.DIVERSIFIED_COMPANIES) {
            account.addAchievement(Achievements.DIVERSIFIED);
        }
        if (penny) {
            account.addAchievement(Achievements.PENNY_STOCK);
        }
    }

    private static void noteOrder(Account account, Pricing.Fill fill) {
        if (fill.impact() >= Achievements.WHALE_IMPACT) {
            account.addAchievement(Achievements.WHALE);
        }
    }

    /** Sells shares the account doesn't have, which needs margin behind it. */
    public Result sellShort(UUID player, String ticker, long shares) {
        if (exchange.listedOwners.containsKey(ticker)) {
            // The money from a short sale would come out of the vault, so a rival could empty it.
            return Result.NO_SHORTS;
        }
        return recorded(player, () -> fillShort(player, ticker, shares));
    }

    private Result fillShort(UUID player, String ticker, long shares) {
        Result opening = openingCheck(ticker, shares);
        if (opening != Result.OK) {
            return opening;
        }
        Market.Stock stock = exchange.market.stock(ticker);
        Account account = exchange.account(player);
        if (account.shares(ticker) > 0) {
            return Result.LONG_FIRST;
        }
        account.settleArrears();
        if (account.taxFrozen()) {
            return Result.TAX_FROZEN;
        }
        Company company = stock.company();
        if (Pricing.tooLarge(company, shares) || !stock.canMove(-Pricing.impact(company, shares))) {
            return Result.TOO_LARGE;
        }
        if (shares - account.shares(ticker) > Exchange.MAX_HOLDING) {
            return Result.LIMIT_REACHED;
        }
        Pricing.Fill fill = Pricing.sell(company, stock.priceCents(), shares);
        if (fill.total() <= 0) {
            return Result.WORTHLESS;
        }
        Result result = attemptBorrowing(account, stock, -fill.impact(), () -> {
            account.recordShort(ticker, shares, fill.total());
            account.addFees(fill.fee());
            account.recordActivity(exchange.today(), "short", fill.total(), Long.toString(shares), ticker);
        });
        if (result == Result.OK) {
            noteOrder(account, fill);
        }
        return result;
    }

    /** Makes the trade, and takes it back if the account would end up with too little margin or too much debt. */
    private Result attemptBorrowing(Account account, Market.Stock stock, double priceMove, Runnable trade) {
        Account before = account.copy();
        double priceBefore = stock.logPrice;
        trade.run();
        stock.move(priceMove);
        Margin after = margin(account);
        Result result = after.below(Exchange.INITIAL_MARGIN) ? Result.MARGIN_REQUIRED
                : after.borrowed() > borrowLimit(account) ? Result.BORROW_LIMIT : Result.OK;
        if (result != Result.OK) {
            account.restore(before);
            stock.logPrice = priceBefore;
        }
        return result;
    }

    /**
     * Most an account may borrow, as a loan plus the value of its shorts: {@link Exchange#BORROW_BASE_CENTS} plus every trade fee, tax and fine
     * it has ever paid. A small limit keeps a borrower's orders small against the market's depth, so that nobody can push a price far
     * enough to lose more than they put up while a friend's account collects the difference. Each emerald of credit above the base
     * costs one already spent and gone for good, so raising it by churning trades with a friend costs more than the debt it could leave
     * ({@code ExchangeTest.aFriendCantCollectWhatABorrowerNeverRepays}), and the limit grows with what a player has done.
     */
    public static long borrowLimit(Account account) {
        long paid = Math.max(0, account.feesPaid()) + Math.max(0, account.taxPaid()) + Math.max(0, account.corporateTaxPaid())
                + Math.max(0, account.finesPaid());
        return Exchange.BORROW_BASE_CENTS + Math.max(0, paid);
    }

    public Result placeOrder(UUID player, PendingOrder.Type type, String ticker, long shares, long triggerCents) {
        Result opening = openingCheck(ticker, shares);
        if (opening != Result.OK) {
            return opening;
        }
        if (exchange.listedOwners.containsKey(ticker)) {
            return Result.NO_STANDING_ORDERS;
        }
        if (triggerCents < Market.MIN_CENTS || triggerCents > Market.MAX_CENTS) {
            return Result.BAD_PRICE;
        }
        Account account = exchange.account(player);
        if (account.orders().size() >= Exchange.MAX_ORDERS) {
            return Result.TOO_MANY_ORDERS;
        }
        long held = account.shares(ticker);
        if (type.fillable(shares, held) <= 0) {
            return Result.INSUFFICIENT_SHARES;
        }
        account.addOrder(type, ticker, shares, triggerCents);
        return Result.OK;
    }

    public Result cancelOrder(UUID player, long id) {
        return exchange.account(player).removeOrder(id) ? Result.OK : Result.NO_SUCH_ORDER;
    }

    void fillOrders(UUID player, Account account) {
        for (PendingOrder order : account.orders()) {
            Market.Stock stock = exchange.market.stock(order.ticker());
            if (stock == null || stock.company().player() || !order.triggered(stock.midCents())) {
                continue;
            }
            account.removeOrder(order.id());
            long held = account.shares(order.ticker());
            long shares = order.type().fillable(order.shares(), held);
            long before = account.balance();
            Result result = shares <= 0 ? Result.INSUFFICIENT_SHARES
                    : order.type().buys ? buy(player, order.ticker(), shares) : sell(player, order.ticker(), shares);
            if (result == Result.OK) {
                account.addAchievement(Achievements.SET_IT_AND_FORGET_IT);
                account.addNotice(order.type().id() + "_filled", Long.toString(shares), order.ticker(), Money.format(Math.abs(account.balance() - before)));
            } else {
                account.addNotice("order_failed", Long.toString(order.shares()), order.ticker());
            }
        }
    }

    void checkMargin(UUID player, Account account, boolean marketOpen) {
        Margin margin = margin(account);
        long worth = margin.value() + exchange.firms.companyStake(player, account) + exchange.orderBook.escrowedCash(player);
        if (worth >= Achievements.MILLIONAIRE_CENTS) {
            account.addAchievement(Achievements.EMERALD_MILLIONAIRE);
        }
        if (worth >= Achievements.MILLION_CENTS) {
            account.addAchievement(Achievements.A_MILLION_EMERALDS);
        }
        if (margin.borrowed() <= 0 || !margin.below(Exchange.WARNING_MARGIN)) {
            account.setMarginWarned(false);
            return;
        }
        if (!account.marginWarned()) {
            account.setMarginWarned(true);
            account.addAchievement(Achievements.STRONGLY_WORDED_LETTER);
            account.addNotice("margin_warning");
        }
        if (marketOpen && margin.below(Exchange.MAINTENANCE_MARGIN)) {
            long realizedBefore = account.realized();
            closePositions(account);
            account.recordMarginCallLoss(realizedBefore - account.realized());
            exchange.ledgerOf(account).add(Ledger.Line.FORCED_LOSSES, Math.max(0, realizedBefore - account.realized()));
            account.addAchievement(Achievements.MARGIN_CALL);
            if (margin(account).value() < 0) {
                account.addAchievement(Achievements.TOO_BIG_TO_FAIL);
            }
            account.addNotice("margin_call", Money.format(account.balance()));
        }
    }

    /** Closes the largest positions first, until the account is back at its initial margin or has nothing left to close. */
    private void closePositions(Account account) {
        for (int order = 0; order < MAX_MARGIN_CALL_ORDERS; order++) {
            Margin margin = margin(account);
            if (margin.borrowed() <= 0 || margin.exposure() == 0 || !margin.below(Exchange.INITIAL_MARGIN)) {
                return;
            }
            Market.Stock largest = null;
            long size = 0;
            for (Market.Stock stock : exchange.market.stocks()) {
                if (stock.company().player()) {
                    // Only its vault can buy these back, and it may have nothing spare.
                    continue;
                }
                long position = Math.abs(account.shares(stock.company().ticker())) * stock.midCents();
                if (position > size) {
                    largest = stock;
                    size = position;
                }
            }
            if (largest == null) {
                return;
            }
            Company company = largest.company();
            String ticker = company.ticker();
            long held = account.shares(ticker);
            long shares = Math.min(Math.abs(held), Math.max(1, (long) (company.depthShares() * MARGIN_CALL_CHUNK)));
            double impact = Pricing.impact(company, shares);
            Ledger.Before before = Ledger.Before.of(account);
            if (held > 0) {
                if (!largest.canMove(-impact)) {
                    return;
                }
                Pricing.Fill fill = Pricing.sell(company, largest.priceCents(), shares);
                account.recordSell(ticker, shares, fill.total());
                account.addFees(fill.fee());
                account.recordActivity(exchange.today(), "margin_call", fill.total(), Long.toString(shares), ticker);
                largest.move(-impact);
            } else {
                if (!largest.canMove(impact)) {
                    return;
                }
                Pricing.Fill fill = Pricing.buy(company, largest.priceCents(), shares);
                account.recordBuy(ticker, shares, fill.total());
                account.addFees(fill.fee());
                account.recordActivity(exchange.today(), "margin_call", -fill.total(), Long.toString(shares), ticker);
                largest.move(impact);
            }
            exchange.ledgerOf(account).recordTrade(before, account);
        }
    }

    /**
     * Charges a day's interest on what an account borrowed. A debt with nothing a margin call could close behind it is not charged:
     * no shares, or only listed players' shares, which {@link #closePositions} leaves alone. Interest on it would compound until the
     * balance overflowed. It stays until deposits or sales repay it.
     */
    void chargeInterest(Account account) {
        if (!holdsClosable(account)) {
            return;
        }
        Margin margin = margin(account);
        if (margin.borrowed() > 0) {
            long before = account.balance();
            long interest = (long) Math.ceil(margin.borrowed() * Exchange.DAILY_INTEREST);
            account.addIncome(-interest);
            exchange.ledgerOf(account).add(Ledger.Line.INTEREST, interest);
            exchange.taxOffice.applyPolicies(account, Policy.Flow.INTEREST, null, interest);
            account.recordActivity(exchange.today(), "interest", account.balance() - before);
        }
    }

    /** Whether the account holds a position in one of the exchange's own stocks, which a margin call can close. */
    private boolean holdsClosable(Account account) {
        if (!account.holdsShares()) {
            return false;
        }
        for (Market.Stock stock : exchange.market.stocks()) {
            if (!stock.company().player() && account.shares(stock.company().ticker()) != 0) {
                return true;
            }
        }
        return false;
    }

    void payDividends(Account account) {
        long total = 0;
        for (Market.Stock stock : exchange.market.stocks()) {
            long perShare = Math.round(stock.midCents() * stock.company().dividend());
            total += account.shares(stock.company().ticker()) * perShare;
        }
        if (total > 0) {
            account.addAchievement(Achievements.PASSIVE_INCOME);
        }
        if (total != 0) {
            long before = account.balance();
            account.addIncome(total);
            exchange.ledgerOf(account).add(total > 0 ? Ledger.Line.DIVIDENDS_PAID : Ledger.Line.DIVIDENDS_OWED, Math.abs(total));
            exchange.taxOffice.applyPolicies(account, total > 0 ? Policy.Flow.DIVIDENDS_PAID : Policy.Flow.DIVIDENDS_OWED, null, Math.abs(total));
            account.recordActivity(exchange.today(), total > 0 ? "dividend" : "dividend_owed", account.balance() - before);
            account.addNotice(total > 0 ? "dividends_received" : "dividends_owed", Money.format(Math.abs(total)));
        }
    }

    public Result sell(UUID player, String ticker, long shares) {
        if (exchange.listedOwners.containsKey(ticker)) {
            return exchange.listings.marketSell(player, ticker, shares);
        }
        return recorded(player, () -> fillSell(player, ticker, shares));
    }

    private Result fillSell(UUID player, String ticker, long shares) {
        Result opening = openingCheck(ticker, shares);
        if (opening != Result.OK) {
            return opening;
        }
        Market.Stock stock = exchange.market.stock(ticker);
        Account account = exchange.account(player);
        if (shares > account.shares(ticker)) {
            return Result.INSUFFICIENT_SHARES;
        }
        Company company = stock.company();
        if (Pricing.tooLarge(company, shares) || !stock.canMove(-Pricing.impact(company, shares))) {
            return Result.TOO_LARGE;
        }
        Pricing.Fill fill = Pricing.sell(company, stock.priceCents(), shares);
        if (fill.total() <= 0) {
            return Result.WORTHLESS;
        }
        if (account.balance() + fill.total() > Exchange.MAX_BALANCE_CENTS) {
            return Result.LIMIT_REACHED;
        }
        account.recordSell(ticker, shares, fill.total());
        account.addFees(fill.fee());
        account.recordActivity(exchange.today(), "sell", fill.total(), Long.toString(shares), ticker);
        stock.move(-fill.impact());
        noteOrder(account, fill);
        return Result.OK;
    }
}
