package com.github.poitchin.emeraldstreet.market;

import com.github.poitchin.emeraldstreet.market.Exchange.Result;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Player companies' shares on the exchange: going public, primary offerings, player-to-player {@link OrderBook} trading, voluntary
 * vault buybacks, automatic dividend policy, take-private buyouts, and keeping each listed stock's displayed price in sync.
 */
final class Listings {
    private final Exchange exchange;

    Listings(Exchange exchange) {
        this.exchange = exchange;
    }

    /**
     * Pays the public shareholders their part of what a listed company pays out, which has already left its vault, as income. Returns what
     * they got, and the owner gets the rest, rounding included. A private company has no shareholders, so it pays nobody.
     */
    long payShareholders(PlayerCompany company, long cents, String notice) {
        Listing listing = company.listing().orElse(null);
        if (listing == null || cents <= 0) {
            return 0;
        }
        long paid = 0;
        for (Account account : holders(listing.ticker())) {
            long part = Money.share(cents, account.shares(listing.ticker()), listing.totalShares());
            if (part > 0) {
                account.addIncome(part);
                account.recordActivity(exchange.today(), "dividend", part);
                exchange.ledger.add(Ledger.Line.IN_COMPANIES, -part);
                account.addNotice(notice, company.name(), Money.format(part));
                paid += part;
            }
        }
        long fundShares = exchange.pensionFund.shares(listing.ticker());
        if (fundShares > 0) {
            long fundPart = Money.share(cents, fundShares, listing.totalShares());
            if (fundPart > 0) {
                exchange.treasury.collect(fundPart);
                exchange.ledger.add(Ledger.Line.IN_COMPANIES, -fundPart);
                exchange.ledger.add(Ledger.Line.PENSION_RETURNED, fundPart);
                paid += fundPart;
            }
        }
        if (paid > 0) {
            company.setListing(listing.withDividendsPaid(listing.dividendsPaid() + paid));
        }
        return paid;
    }

    private int stockCount() {
        int count = 0;
        for (Market.Stock ignored : exchange.market.stocks()) {
            count++;
        }
        return count;
    }

    private boolean canReceive(Account account, long net) {
        return net <= Exchange.MAX_BALANCE_CENTS - account.balance();
    }

    private boolean acceptAskProceeds(Map<UUID, Long> sellerProceeds, OrderBook.Entry ask, long gross) {
        if (PensionFund.isFund(ask.player())) {
            return true;
        }
        long netToSeller = Math.max(0, gross - Pricing.bookFee(gross));
        long already = sellerProceeds.getOrDefault(ask.player(), 0L);
        if (netToSeller > Exchange.MAX_BALANCE_CENTS - exchange.account(ask.player()).balance() - already) {
            return false;
        }
        sellerProceeds.put(ask.player(), already + netToSeller);
        return true;
    }

    /** Accounts holding shares in this ticker, in a fixed order. */
    List<Account> holders(String ticker) {
        return exchange.accounts.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue)
                .filter(account -> account.shares(ticker) > 0).toList();
    }

    // Going public. A listed company's shares are claims on its vault: see Listing.

    public Result goPublic(UUID owner, String ticker, int premiumPercent, int carryPercent) {
        return goPublic(owner, ticker, premiumPercent, carryPercent, 0);
    }

    /**
     * Lists the owner's company under {@code ticker}, with founder shares that start at about {@link Listing#LISTING_PRICE_CENTS} each,
     * for a fee that's gone for good. It needs a month's record and no loan, since a loan comes before any shareholder.
     *
     * <p>The founder's carry is a share of what the public's shares earn, which can be lowered later but never raised.
     * {@code payoutPercent} sets the automatic payday dividend policy ({@code 0}, {@code 25}, {@code 50}, or {@code 75}%).
     */
    public Result goPublic(UUID owner, String ticker, int premiumPercent, int carryPercent, int payoutPercent) {
        return goPublic(owner, ticker, premiumPercent, carryPercent, payoutPercent, false);
    }

    /**
     * As {@link #goPublic}, and with {@code startups} a startup too, as worlds from before startups burned their capital could. Only for
     * tests of such a world's listed startups.
     */
    Result goPublic(UUID owner, String ticker, int premiumPercent, int carryPercent, int payoutPercent, boolean startups) {
        if (!exchange.companiesEnabled) {
            return Result.COMPANIES_DISABLED;
        }
        return exchange.withCompany(owner, company -> {
            if (company.listing().isPresent()) {
                return Result.ALREADY_LISTED;
            }
            if (!startups && company.decision(Venture.class).isPresent()) {
                return Result.STARTUP_CANT_LIST;
            }
            if (company.daysRun() < Listing.MIN_DAYS) {
                return Result.TOO_YOUNG;
            }
            if (company.loanCents() > 0) {
                return Result.LOAN_UNPAID;
            }
            if (!Listing.validTicker(ticker)) {
                return Result.BAD_TICKER;
            }
            if (exchange.market.tickerTaken(ticker) || exchange.listedOwners.containsKey(ticker)) {
                return Result.TICKER_TAKEN;
            }
            if (stockCount() >= Listing.MAX_QUOTES) {
                return Result.EXCHANGE_FULL;
            }
            if (!Listing.validPremium(premiumPercent)) {
                return Result.BAD_PREMIUM;
            }
            if (!Listing.validCarry(carryPercent)) {
                return Result.BAD_CARRY;
            }
            if (!Listing.validPayout(payoutPercent)) {
                return Result.BAD_PAYOUT;
            }
            long minCapital = company.type().map(BusinessType::capitalCents).orElse(company.capitalCents());
            long book = company.bookCents();
            if (book <= 0 || company.capitalCents() < minCapital) {
                return Result.VAULT_TOO_LOW;
            }
            long fee = listingFee(company);
            Account account = exchange.firms.owner(owner);
            if (exchange.brokerage.withdrawable(owner, account) < fee) {
                return Result.INSUFFICIENT_FUNDS;
            }
            // A cost of doing business, like the founding fee.
            account.putIntoCompany(fee);
            account.addIncome(-fee);
            exchange.ledger.add(Ledger.Line.LISTING_FEES, fee);
            Listing listing = new Listing(ticker, Listing.founderSharesFor(book), 0, premiumPercent, exchange.today(), carryPercent, 0)
                    .withPayout(payoutPercent);
            company.setListing(listing);
            exchange.listedOwners.put(ticker, owner);
            exchange.market.list(listing.company(company.name(), book));
            exchange.market.report("company_listed", 1, company.name(), ticker, Money.format(Math.round(company.bookPerShare())));
            // Decoration only: it names what the Terminal already shows its founder.
            account.owe(Keepsake.founder(account.name(), company.name(), ticker, listing.founderShares(), Edition.today(exchange)));
            account.addAchievement(Achievements.GOING_PUBLIC);
            return Result.OK;
        });
    }

    /** What listing this company costs: 5% of its business type's starting capital. */
    public static long listingFee(PlayerCompany company) {
        long base = company.type().map(BusinessType::capitalCents).orElse(company.capitalCents());
        return Math.round(base * Listing.LISTING_FEE);
    }

    /** What each public share receives in a take-private buyout: book value plus {@link Listing#BUYOUT_PREMIUM}, rounded up. */
    public static long buyoutPricePerShare(PlayerCompany company) {
        return company.listing().isEmpty() ? 0 : Math.max(0, (long) Math.ceil(company.bookPerShare() * (1 + Listing.BUYOUT_PREMIUM)));
    }

    /** Total cost to take this company private now, or 0 if private or no public shares are out. */
    public static long takePrivateCost(PlayerCompany company) {
        Listing listing = company.listing().orElse(null);
        if (listing == null || listing.publicShares() <= 0) {
            return 0;
        }
        return Math.multiplyExact(listing.publicShares(), buyoutPricePerShare(company));
    }

    /**
     * Takes a listed company private again without closing it, keeping its staff and locked growth, freeing its ticker and restoring
     * dormancy. Cancels and refunds all resting order-book orders first. If public shares are out, every public shareholder is bought out
     * at {@link #buyoutPricePerShare} from spare vault cash first and then the owner's withdrawable cash.
     */
    public Result takePrivate(UUID owner) {
        return exchange.withCompany(owner, company -> {
            Listing listing = company.listing().orElse(null);
            if (listing == null) {
                return Result.NOT_LISTED;
            }
            String ticker = listing.ticker();
            long perShare = buyoutPricePerShare(company);
            Map<UUID, Long> incoming = new HashMap<>(exchange.orderBook.escrowedCashForTicker(ticker));
            long totalCost = 0;
            for (Map.Entry<UUID, Account> entry : exchange.accounts.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                long held = entry.getValue().shares(ticker);
                if (held > 0) {
                    long payout = Math.multiplyExact(held, perShare);
                    incoming.merge(entry.getKey(), payout, Math::addExact);
                    totalCost = Math.addExact(totalCost, payout);
                }
            }
            for (Map.Entry<UUID, Long> entry : incoming.entrySet()) {
                if (entry.getValue() > Exchange.MAX_BALANCE_CENTS - exchange.account(entry.getKey()).balance()) {
                    return Result.LIMIT_REACHED;
                }
            }
            long fundShares = exchange.pensionFund.shares(ticker);
            long fundPayout = fundShares > 0 ? Math.multiplyExact(fundShares, perShare) : 0;
            totalCost = Math.addExact(totalCost, fundPayout);
            long fromVault = Math.min(company.buybackRoomCents(), totalCost);
            long fromOwner = totalCost - fromVault;
            Account ownerAccount = exchange.firms.owner(owner);
            if (fromOwner > 0) {
                long available = Math.max(0, exchange.brokerage.withdrawable(owner, ownerAccount) - exchange.firms.loanGap(owner));
                if (fromOwner > available) {
                    return Result.INSUFFICIENT_FUNDS;
                }
            }
            // Cancel resting book orders and refund 100% of escrowed bid cash before paying out holders.
            exchange.orderBook.cancelAll(ticker, exchange);
            if (fromVault > 0) {
                company.payFromVault(fromVault);
                exchange.ledger.add(Ledger.Line.IN_COMPANIES, -fromVault);
            }
            if (fromOwner > 0) {
                ownerAccount.putIntoCompany(fromOwner);
                ownerAccount.addBalance(-fromOwner);
                ownerAccount.recordActivity(exchange.today(), "firm_in", -fromOwner);
            }
            if (fundShares > 0) {
                exchange.pensionFund.removeAll(ticker);
                if (fundPayout > 0) {
                    exchange.treasury.collect(fundPayout);
                    exchange.ledger.add(Ledger.Line.PENSION_RETURNED, fundPayout);
                }
            }
            for (Account account : exchange.accounts.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList()) {
                for (PendingOrder order : account.orders()) {
                    if (order.ticker().equals(ticker)) {
                        account.removeOrder(order.id());
                        account.addNotice("order_delisted", Long.toString(order.shares()), ticker);
                    }
                }
                long held = account.shares(ticker);
                if (held > 0) {
                    long payout = Math.multiplyExact(held, perShare);
                    account.recordSell(ticker, held, payout);
                    account.recordActivity(exchange.today(), "delist", payout, ticker);
                    account.addNotice("taken_private_paid", Long.toString(held), ticker, Money.format(payout));
                }
            }
            company.setListing(null);
            exchange.listedOwners.remove(ticker);
            exchange.market.delist(ticker);
            exchange.market.report("company_taken_private", 0, company.name(), ticker);
            return Result.OK;
        });
    }

    /** Sets what new primary shares in the owner's listed company cost above book value. Shares already sold are unaffected. */
    public Result setIssuePremium(UUID owner, int premiumPercent) {
        return exchange.withCompany(owner, company -> {
            Listing listing = company.listing().orElse(null);
            if (listing == null) {
                return Result.NOT_LISTED;
            }
            if (!Listing.validPremium(premiumPercent)) {
                return Result.BAD_PREMIUM;
            }
            company.setListing(listing.withPremium(premiumPercent, exchange.today()));
            exchange.pensionFund.refreshOrders(exchange, company);
            return Result.OK;
        });
    }

    /** Lowers the founder's carry on the owner's listed company. It can never be raised, since buyers paid for it as it was. */
    public Result setCarry(UUID owner, int carryPercent) {
        return exchange.withCompany(owner, company -> {
            Listing listing = company.listing().orElse(null);
            if (listing == null) {
                return Result.NOT_LISTED;
            }
            if (!Listing.validCarry(carryPercent) || carryPercent > listing.carryPercent()) {
                return Result.BAD_CARRY;
            }
            company.setListing(listing.withCarry(carryPercent));
            return Result.OK;
        });
    }

    /**
     * Sets how many primary shares the company is offering from its vault: {@code -1} for all available under the 50% floor,
     * {@code 0} to close the primary offering, or a positive cap up to {@link Exchange#MAX_HOLDING}.
     */
    public Result setOffering(UUID owner, long shares) {
        return exchange.withCompany(owner, company -> {
            Listing listing = company.listing().orElse(null);
            if (listing == null) {
                return Result.NOT_LISTED;
            }
            if (shares < Listing.OFFERING_OPEN || shares > Exchange.MAX_HOLDING) {
                return Result.BAD_QUANTITY;
            }
            company.setListing(listing.withOffering(shares, exchange.today()));
            exchange.pensionFund.refreshOrders(exchange, company);
            return Result.OK;
        });
    }

    /**
     * Changes the automatic payday dividend policy ({@code 0}, {@code 25}, {@code 50}, or {@code 75}%). Raising it takes effect
     * immediately (applying on the next payday); lowering it schedules a 7-day notice period with a public headline and a notice
     * to every public shareholder.
     */
    public Result setDividendPolicy(UUID owner, int payoutPercent) {
        return exchange.withCompany(owner, company -> {
            Listing listing = company.listing().orElse(null);
            if (listing == null) {
                return Result.NOT_LISTED;
            }
            if (!Listing.validPayout(payoutPercent)) {
                return Result.BAD_PAYOUT;
            }
            if (payoutPercent >= listing.payoutPercent()) {
                company.setListing(listing.withPayout(payoutPercent));
                return Result.OK;
            }
            long changeDay = exchange.today() + Listing.DIVIDEND_NOTICE_DAYS;
            company.setListing(listing.withPendingPayout(payoutPercent, changeDay));
            String pct = payoutPercent + "%";
            String days = Long.toString(Listing.DIVIDEND_NOTICE_DAYS);
            exchange.market.report("company_dividend_cut", -1, company.name(), listing.ticker(), pct, days);
            for (Account holder : holders(listing.ticker())) {
                holder.addNotice("dividend_cut_notice", company.name(), listing.ticker(), pct, days);
            }
            return Result.OK;
        });
    }

    /** The listed player company with this ticker, if there is one. */
    public Optional<PlayerCompany> listedCompany(String ticker) {
        UUID owner = exchange.listedOwners.get(ticker);
        return owner == null ? Optional.empty() : Optional.ofNullable(exchange.companies.get(owner));
    }

    /** Who owns the listed company with this ticker, if there is one. */
    public Optional<UUID> listedOwner(String ticker) {
        return Optional.ofNullable(exchange.listedOwners.get(ticker));
    }

    double bookPerShare(String ticker) {
        return listedCompany(ticker).map(PlayerCompany::bookPerShare).orElse(0.0);
    }

    // --- P2P Order Book & Market Execution ---

    /**
     * Places a limit bid or limit ask on the player-to-player {@link OrderBook}. Matches immediately against resting orders on the
     * opposite side by price-time priority at the resting order's price, and rests any remainder on the book.
     *
     * <p>Bids escrow cash from {@code withdrawable - loanGap} into {@link Ledger.Line#IN_ORDER_BOOK}. Asks lock shares in the
     * seller's account (or excess founder shares above the 50% floor if placed by the company's owner).
     */
    public Result placeBookOrder(UUID player, String ticker, boolean buy, long shares, long priceCents) {
        PlayerCompany company = listedCompany(ticker).orElse(null);
        if (company == null) {
            return Result.UNKNOWN_COMPANY;
        }
        if (company.listing().map(Listing::receivership).orElse(false)) {
            return Result.IN_RECEIVERSHIP;
        }
        if (!Exchange.validShares(shares)) {
            return Result.BAD_QUANTITY;
        }
        if (priceCents < Market.MIN_CENTS || priceCents > Market.MAX_CENTS) {
            return Result.BAD_PRICE;
        }
        if (exchange.orderBook.wouldCrossOwn(player, ticker, buy, priceCents)) {
            return Result.SELF_TRADE;
        }
        return buy ? placeBid(player, company, ticker, shares, priceCents)
                : placeAsk(player, company, ticker, shares, priceCents);
    }

    private Result placeBid(UUID player, PlayerCompany company, String ticker, long shares, long priceCents) {
        if (player.equals(exchange.listedOwners.get(ticker))) {
            return Result.OWN_SHARES;
        }
        Account account = exchange.account(player);
        account.settleArrears();
        if (account.taxFrozen()) {
            return Result.TAX_FROZEN;
        }
        if (account.shares(ticker) + exchange.orderBook.bidShares(player, ticker) + shares > Exchange.MAX_HOLDING) {
            return Result.LIMIT_REACHED;
        }
        long escrow = OrderBook.bidEscrow(shares, priceCents);
        long spendable = exchange.brokerage.withdrawable(player, account) - exchange.firms.loanGap(player);
        if (escrow > spendable) {
            return Result.INSUFFICIENT_FUNDS;
        }
        // Check resting-order limit up front only if the order won't completely fill immediately.
        long minFundAsk = Math.max(Market.MIN_CENTS, (long) Math.ceil(company.bookPerShare() * PensionFund.RESELL_ASK_RATIO));
        long immediatelyFillable = 0;
        for (OrderBook.Entry ask : exchange.orderBook.asks(ticker)) {
            if (ask.priceCents() > priceCents) {
                break;
            }
            if (ask.player().equals(player)) {
                continue;
            }
            if (PensionFund.isFund(ask.player()) && ask.priceCents() < minFundAsk) {
                continue;
            }
            immediatelyFillable += ask.shares();
        }
        if (immediatelyFillable < shares && exchange.orderBook.orderCount(player) >= OrderBook.MAX_ORDERS_PER_PLAYER) {
            return Result.TOO_MANY_ORDERS;
        }

        // Lock full escrow up front; each match releases its portion and refunds price improvement.
        account.addBalance(-escrow);
        exchange.ledger.add(Ledger.Line.IN_ORDER_BOOK, escrow);

        long remaining = shares;
        long currentEscrow = escrow;
        for (OrderBook.Entry ask : exchange.orderBook.asks(ticker)) {
            if (remaining <= 0 || ask.priceCents() > priceCents) {
                break;
            }
            if (ask.player().equals(player)) {
                continue;
            }
            boolean fromFund = PensionFund.isFund(ask.player());
            if (fromFund && ask.priceCents() < minFundAsk) {
                continue;
            }
            long qty = Math.min(remaining, ask.shares());
            long gross = Math.multiplyExact(qty, ask.priceCents());
            Account sellerAccount = fromFund ? null : exchange.account(ask.player());
            if (!fromFund) {
                long sellerFee = Pricing.bookFee(gross);
                long netToSeller = Math.max(0, gross - sellerFee);
                if (!canReceive(sellerAccount, netToSeller)) {
                    continue;
                }
            }
            long nextRemaining = remaining - qty;
            long keepEscrow = nextRemaining == 0 ? 0 : OrderBook.bidEscrow(nextRemaining, priceCents);
            long releasedEscrow = currentEscrow - keepEscrow;

            if (fromFund) {
                settleFundSell(company, ticker, account, qty, ask.priceCents(), releasedEscrow, false);
            } else {
                settleMatch(company, ticker, account, sellerAccount, ask.founder(), qty, ask.priceCents(), releasedEscrow, false, true);
            }
            if (qty == ask.shares()) {
                exchange.orderBook.remove(ask);
            } else {
                exchange.orderBook.replace(ask, ask.withRemaining(ask.shares() - qty, 0));
            }
            remaining = nextRemaining;
            currentEscrow = keepEscrow;
        }

        if (remaining > 0) {
            exchange.orderBook.add(new OrderBook.Entry(exchange.orderBook.nextId(), ticker, player, true, remaining, priceCents, currentEscrow, false));
        } else if (currentEscrow > 0) {
            account.addBalance(currentEscrow);
            exchange.ledger.add(Ledger.Line.IN_ORDER_BOOK, -currentEscrow);
        }
        return Result.OK;
    }

    private Result placeAsk(UUID player, PlayerCompany company, String ticker, long shares, long priceCents) {
        boolean founder = player.equals(exchange.listedOwners.get(ticker));
        Account account = exchange.account(player);
        Listing listing = company.listing().orElseThrow();
        if (founder) {
            if (shares > listing.maxFounderSell(exchange.orderBook.lockedFounderAskShares(ticker))) {
                return Result.CONTROL_FLOOR;
            }
        } else {
            if (shares > account.shares(ticker) - exchange.orderBook.lockedAskShares(player, ticker)) {
                return Result.INSUFFICIENT_SHARES;
            }
        }
        long maxFundBid = (long) Math.floor(company.bookPerShare() * PensionFund.BACKSTOP_BID_RATIO);
        boolean fundHealthy = exchange.pensionFund.healthy(company, listing, exchange.today());
        long immediatelyFillable = 0;
        for (OrderBook.Entry bid : exchange.orderBook.bids(ticker)) {
            if (bid.priceCents() < priceCents) {
                break;
            }
            if (bid.player().equals(player)) {
                continue;
            }
            boolean toFund = PensionFund.isFund(bid.player());
            if (toFund && (founder || !fundHealthy || bid.priceCents() > maxFundBid)) {
                continue;
            }
            long avail = toFund ? Math.min(bid.shares(), Math.min(exchange.pensionFund.maxFundRoom(listing),
                    exchange.pensionFund.maxBackstopBuyShares(exchange, company, bid.priceCents()))) : bid.shares();
            immediatelyFillable += avail;
        }
        if (immediatelyFillable < shares && exchange.orderBook.orderCount(player) >= OrderBook.MAX_ORDERS_PER_PLAYER) {
            return Result.TOO_MANY_ORDERS;
        }

        long remaining = shares;
        for (OrderBook.Entry bid : exchange.orderBook.bids(ticker)) {
            if (remaining <= 0 || bid.priceCents() < priceCents) {
                break;
            }
            if (bid.player().equals(player)) {
                continue;
            }
            boolean toFund = PensionFund.isFund(bid.player());
            Listing currentListing = company.listing().orElseThrow();
            if (toFund && (founder || !exchange.pensionFund.healthy(company, currentListing, exchange.today())
                    || bid.priceCents() > (long) Math.floor(company.bookPerShare() * PensionFund.BACKSTOP_BID_RATIO))) {
                continue;
            }
            long cap = toFund ? Math.min(bid.shares(), Math.min(exchange.pensionFund.maxFundRoom(currentListing),
                    exchange.pensionFund.maxBackstopBuyShares(exchange, company, bid.priceCents()))) : bid.shares();
            long qty = Math.min(remaining, cap);
            if (qty <= 0) {
                continue;
            }
            long gross = Math.multiplyExact(qty, bid.priceCents());
            long sellerFee = Pricing.bookFee(gross);
            long netToSeller = Math.max(0, gross - sellerFee);
            if (!canReceive(account, netToSeller)) {
                break;
            }
            long bidRemaining = bid.shares() - qty;
            if (toFund) {
                settleFundBuy(company, ticker, account, qty, bid.priceCents(), false);
                if (bidRemaining == 0) {
                    exchange.orderBook.remove(bid);
                } else {
                    exchange.orderBook.replace(bid, bid.withRemaining(bidRemaining, 0));
                }
            } else {
                long keepBidEscrow = bidRemaining == 0 ? 0 : OrderBook.bidEscrow(bidRemaining, bid.priceCents());
                long releasedBidEscrow = bid.escrowedCents() - keepBidEscrow;

                Account buyerAccount = exchange.account(bid.player());
                settleMatch(company, ticker, buyerAccount, account, founder, qty, bid.priceCents(), releasedBidEscrow, true, false);
                if (bidRemaining == 0) {
                    exchange.orderBook.remove(bid);
                } else {
                    exchange.orderBook.replace(bid, bid.withRemaining(bidRemaining, keepBidEscrow));
                }
            }
            remaining -= qty;
        }

        if (remaining > 0) {
            exchange.orderBook.add(new OrderBook.Entry(exchange.orderBook.nextId(), ticker, player, false, remaining, priceCents, 0, founder));
        }
        return Result.OK;
    }

    /** Cancels one of {@code player}'s resting order-book orders and refunds 100% of any remaining escrowed bid cash. */
    public Result cancelBookOrder(UUID player, long orderId) {
        OrderBook.Entry entry = exchange.orderBook.find(player, orderId);
        if (entry == null) {
            return Result.NO_SUCH_ORDER;
        }
        exchange.orderBook.remove(entry);
        if (entry.buy() && entry.escrowedCents() > 0) {
            exchange.account(player).addBalance(entry.escrowedCents());
            exchange.ledger.add(Ledger.Line.IN_ORDER_BOOK, -entry.escrowedCents());
        }
        return Result.OK;
    }

    /**
     * Executes a market buy for a listed player stock: sweeps the cheapest resting asks up to the primary offering price, then
     * primary shares from the vault (if the primary offering is open), then any remaining asks. Atomic: if fewer than {@code shares}
     * are available or cash is short, nothing executes.
     */
    Result marketBuy(UUID player, String ticker, long shares) {
        PlayerCompany company = listedCompany(ticker).orElse(null);
        if (company == null) {
            return Result.UNKNOWN_COMPANY;
        }
        if (company.listing().map(Listing::receivership).orElse(false)) {
            return Result.IN_RECEIVERSHIP;
        }
        if (!Exchange.validShares(shares)) {
            return Result.BAD_QUANTITY;
        }
        if (player.equals(exchange.listedOwners.get(ticker))) {
            return Result.OWN_SHARES;
        }
        Account account = exchange.account(player);
        account.settleArrears();
        if (account.taxFrozen()) {
            return Result.TAX_FROZEN;
        }
        if (account.shares(ticker) + exchange.orderBook.bidShares(player, ticker) + shares > Exchange.MAX_HOLDING) {
            return Result.LIMIT_REACHED;
        }

        Listing listing = company.listing().orElseThrow();
        double book = company.bookPerShare();
        long primaryAvail = book > 0 ? listing.primaryAvailable(exchange.orderBook.lockedFounderAskShares(ticker)) : 0;
        double primaryPrice = book * (1 + listing.premium());
        long primaryPriceCeil = book > 0 ? (long) Math.ceil(primaryPrice) : Long.MAX_VALUE;

        // Plan fills in price order: cheap asks -> primary offering -> higher asks.
        record AskSlice(OrderBook.Entry ask, long qty, long cost) {
        }
        List<AskSlice> cheapAsks = new ArrayList<>();
        List<AskSlice> dearAsks = new ArrayList<>();
        Map<UUID, Long> sellerProceeds = new HashMap<>();
        long remaining = shares;
        long totalCost = 0;

        long minFundAsk = Math.max(Market.MIN_CENTS, (long) Math.ceil(book * PensionFund.RESELL_ASK_RATIO));
        List<OrderBook.Entry> asks = exchange.orderBook.asks(ticker);
        for (OrderBook.Entry ask : asks) {
            if (remaining <= 0 || ask.priceCents() > primaryPriceCeil) {
                break;
            }
            if (ask.player().equals(player)) {
                continue;
            }
            if (PensionFund.isFund(ask.player()) && ask.priceCents() < minFundAsk) {
                continue;
            }
            long qty = Math.min(remaining, ask.shares());
            long gross = Math.multiplyExact(qty, ask.priceCents());
            if (!acceptAskProceeds(sellerProceeds, ask, gross)) {
                continue;
            }
            long cost = Math.addExact(gross, Pricing.bookFee(gross));
            cheapAsks.add(new AskSlice(ask, qty, cost));
            totalCost = Math.addExact(totalCost, cost);
            remaining -= qty;
        }

        long primaryQty = 0;
        if (remaining > 0 && primaryAvail > 0) {
            primaryQty = Math.min(remaining, primaryAvail);
            Pricing.Fill fill = Pricing.issue(primaryPrice, primaryQty);
            totalCost = Math.addExact(totalCost, fill.total());
            remaining -= primaryQty;
        }

        for (OrderBook.Entry ask : asks) {
            if (remaining <= 0) {
                break;
            }
            if (ask.priceCents() <= primaryPriceCeil || ask.player().equals(player)) {
                continue;
            }
            if (PensionFund.isFund(ask.player()) && ask.priceCents() < minFundAsk) {
                continue;
            }
            long qty = Math.min(remaining, ask.shares());
            long gross = Math.multiplyExact(qty, ask.priceCents());
            if (!acceptAskProceeds(sellerProceeds, ask, gross)) {
                continue;
            }
            long cost = Math.addExact(gross, Pricing.bookFee(gross));
            dearAsks.add(new AskSlice(ask, qty, cost));
            totalCost = Math.addExact(totalCost, cost);
            remaining -= qty;
        }

        if (remaining > 0) {
            return book <= 0 && cheapAsks.isEmpty() && dearAsks.isEmpty() ? Result.WORTHLESS : Result.NO_SHARES_LEFT;
        }
        long spendable = exchange.brokerage.withdrawable(player, account) - exchange.firms.loanGap(player);
        if (totalCost > spendable) {
            return Result.INSUFFICIENT_FUNDS;
        }

        // Execute planned fills.
        for (AskSlice slice : cheapAsks) {
            executeMarketBuyAsk(company, ticker, account, slice.ask(), slice.qty(), slice.cost());
        }
        if (primaryQty > 0) {
            executePrimaryIssue(company, ticker, account, primaryPrice, primaryQty);
        }
        for (AskSlice slice : dearAsks) {
            executeMarketBuyAsk(company, ticker, account, slice.ask(), slice.qty(), slice.cost());
        }
        if (primaryQty > 0) {
            refreshBook(company);
        }
        return Result.OK;
    }

    private void executeMarketBuyAsk(PlayerCompany company, String ticker, Account buyer, OrderBook.Entry ask, long qty, long buyerCost) {
        buyer.addBalance(-buyerCost);
        exchange.ledger.add(Ledger.Line.IN_ORDER_BOOK, buyerCost);
        if (PensionFund.isFund(ask.player())) {
            settleFundSell(company, ticker, buyer, qty, ask.priceCents(), buyerCost, false);
        } else {
            settleMatch(company, ticker, buyer, exchange.account(ask.player()), ask.founder(), qty, ask.priceCents(), buyerCost, false, true);
        }
        if (qty == ask.shares()) {
            exchange.orderBook.remove(ask);
        } else {
            exchange.orderBook.replace(ask, ask.withRemaining(ask.shares() - qty, 0));
        }
    }

    private void executePrimaryIssue(PlayerCompany company, String ticker, Account account, double primaryPrice, long shares) {
        Listing listing = company.listing().orElseThrow();
        Pricing.Fill fill = Pricing.issue(primaryPrice, shares);
        long intoVault = (long) Math.ceil(shares * primaryPrice);
        account.recordBuy(ticker, shares, fill.total());
        account.addFees(fill.fee());
        account.recordActivity(exchange.today(), "buy", -fill.total(), Long.toString(shares), ticker);
        company.addToVault(intoVault);
        company.setListing(listing.withPrimaryIssued(shares, intoVault));
        exchange.ledger.add(Ledger.Line.IN_COMPANIES, intoVault);
        exchange.ledger.add(Ledger.Line.TRADES_LOST, fill.total() - intoVault);
        exchange.ledger.add(Ledger.Line.FEES, fill.fee());
        Brokerage.noteBuy(account);
        refreshMarketPrice(company);
    }

    /**
     * Executes a market sell for a listed player stock by sweeping the highest resting bids on the {@link OrderBook}. Founders may
     * sell excess founder shares above the 50% control floor. Atomic: if bids are short, nothing executes.
     */
    Result marketSell(UUID player, String ticker, long shares) {
        PlayerCompany company = listedCompany(ticker).orElse(null);
        if (company == null) {
            return Result.UNKNOWN_COMPANY;
        }
        if (company.listing().map(Listing::receivership).orElse(false)) {
            return redeemReceivership(player, ticker, shares);
        }
        if (!Exchange.validShares(shares)) {
            return Result.BAD_QUANTITY;
        }
        boolean founder = player.equals(exchange.listedOwners.get(ticker));
        Account seller = exchange.account(player);
        Listing listing = company.listing().orElseThrow();
        if (founder) {
            if (shares > listing.maxFounderSell(exchange.orderBook.lockedFounderAskShares(ticker))) {
                return Result.CONTROL_FLOOR;
            }
        } else {
            if (shares > seller.shares(ticker) - exchange.orderBook.lockedAskShares(player, ticker)) {
                return Result.INSUFFICIENT_SHARES;
            }
        }

        record BidSlice(OrderBook.Entry bid, long qty, long netToSeller) {
        }
        List<BidSlice> slices = new ArrayList<>();
        long remaining = shares;
        long totalNet = 0;
        long maxFundBid = (long) Math.floor(company.bookPerShare() * PensionFund.BACKSTOP_BID_RATIO);
        boolean fundHealthy = exchange.pensionFund.healthy(company, listing, exchange.today());
        long fundRoomLeft = exchange.pensionFund.maxFundRoom(listing);
        long fundBudgetLeft = exchange.pensionFund.remainingBudgetCents(exchange);
        long fundCashLeft = exchange.treasury.balance();
        long bookCeil = Math.max(Market.MIN_CENTS, (long) Math.ceil(company.bookPerShare()));
        for (OrderBook.Entry bid : exchange.orderBook.bids(ticker)) {
            if (remaining <= 0) {
                break;
            }
            if (bid.player().equals(player)) {
                continue;
            }
            boolean toFund = PensionFund.isFund(bid.player());
            if (toFund && (founder || !fundHealthy || bid.priceCents() > maxFundBid)) {
                continue;
            }
            long cap = bid.shares();
            if (toFund) {
                long perShareCap = Math.max(bid.priceCents(), bookCeil);
                long byBudget = Math.min(fundBudgetLeft / perShareCap, fundCashLeft / bid.priceCents());
                cap = Math.min(cap, Math.min(fundRoomLeft, byBudget));
            }
            long qty = Math.min(remaining, cap);
            if (qty <= 0) {
                continue;
            }
            long gross = Math.multiplyExact(qty, bid.priceCents());
            if (toFund) {
                fundRoomLeft -= qty;
                fundBudgetLeft -= Math.multiplyExact(qty, Math.max(bid.priceCents(), bookCeil));
                fundCashLeft -= gross;
            }
            long sellerFee = Pricing.bookFee(gross);
            long net = Math.max(0, gross - sellerFee);
            totalNet = Math.addExact(totalNet, net);
            slices.add(new BidSlice(bid, qty, net));
            remaining -= qty;
        }
        if (remaining > 0) {
            return Result.NO_BIDS;
        }
        if (!canReceive(seller, totalNet)) {
            return Result.LIMIT_REACHED;
        }

        for (BidSlice slice : slices) {
            OrderBook.Entry bid = slice.bid();
            long qty = slice.qty();
            long bidRemaining = bid.shares() - qty;
            if (PensionFund.isFund(bid.player())) {
                settleFundBuy(company, ticker, seller, qty, bid.priceCents(), false);
                if (bidRemaining == 0) {
                    exchange.orderBook.remove(bid);
                } else {
                    exchange.orderBook.replace(bid, bid.withRemaining(bidRemaining, 0));
                }
            } else {
                long keepEscrow = bidRemaining == 0 ? 0 : OrderBook.bidEscrow(bidRemaining, bid.priceCents());
                long releasedEscrow = bid.escrowedCents() - keepEscrow;
                settleMatch(company, ticker, exchange.account(bid.player()), seller, founder, qty, bid.priceCents(), releasedEscrow, true, false);
                if (bidRemaining == 0) {
                    exchange.orderBook.remove(bid);
                } else {
                    exchange.orderBook.replace(bid, bid.withRemaining(bidRemaining, keepEscrow));
                }
            }
        }
        return Result.OK;
    }

    /**
     * Voluntary vault buyback triggered by the owner: spends up to {@code maxCents} (or all {@link PlayerCompany#buybackRoomCents()}
     * when {@code maxCents <= 0}) sweeping resting public asks at or below {@code floor(bookPerShare)} and retiring those shares.
     */
    public Result buyback(UUID owner, long maxCents) {
        return exchange.withCompany(owner, company -> {
            Listing listing = company.listing().orElse(null);
            if (listing == null) {
                return Result.NOT_LISTED;
            }
            if (listing.receivership()) {
                return Result.IN_RECEIVERSHIP;
            }
            long room = company.buybackRoomCents();
            long budget = maxCents > 0 ? Math.min(maxCents, room) : room;
            if (budget <= 0) {
                return Result.BUYBACK_SHORT;
            }
            String ticker = listing.ticker();
            long maxHumanPrice = (long) Math.floor(company.bookPerShare());
            long maxFundPrice = (long) Math.ceil(company.bookPerShare());
            if (maxFundPrice <= 0) {
                return Result.WORTHLESS;
            }
            long bought = 0;
            for (OrderBook.Entry ask : exchange.orderBook.asks(ticker)) {
                if (ask.priceCents() > maxFundPrice) {
                    break;
                }
                if (ask.founder()) {
                    continue;
                }
                boolean fromFund = PensionFund.isFund(ask.player());
                if (!fromFund && ask.priceCents() > maxHumanPrice) {
                    continue;
                }
                long qty = Math.min(ask.shares(), budget / ask.priceCents());
                if (qty <= 0) {
                    break;
                }
                long gross = Math.multiplyExact(qty, ask.priceCents());
                if (fromFund) {
                    exchange.pensionFund.removeShares(ticker, qty);
                    company.payFromVault(gross);
                    Listing current = company.listing().orElseThrow();
                    long nextCredit = Math.min(current.primaryCreditCents(), company.profitAvailableCents());
                    long lostCredit = current.primaryCreditCents() - nextCredit;
                    long extraRetired = Math.max(0, gross - lostCredit);
                    company.setListing(current.withPublicShares(current.publicShares() - qty).withLastTrade(ask.priceCents(), exchange.today())
                            .withPrimaryBuyback(nextCredit, current.primaryRetiredCents() + extraRetired));
                    exchange.treasury.collect(gross);
                    exchange.ledger.add(Ledger.Line.IN_COMPANIES, -gross);
                    exchange.ledger.add(Ledger.Line.PENSION_RETURNED, gross);
                    exchange.market.setPlayerPrice(ticker, ask.priceCents(), company.bookPerShare());
                } else {
                    long sellerFee = Pricing.bookFee(gross);
                    long netToSeller = Math.max(0, gross - sellerFee);
                    Account seller = exchange.account(ask.player());
                    if (!canReceive(seller, netToSeller)) {
                        continue;
                    }
                    seller.recordSell(ticker, qty, netToSeller);
                    seller.addFees(sellerFee);
                    if (ask.priceCents() > company.bookPerShare()) {
                        seller.addAchievement(Achievements.GREATER_FOOL);
                    }
                    seller.recordActivity(exchange.today(), "sell", netToSeller, Long.toString(qty), ticker);
                    seller.addNotice("book_ask_filled", Long.toString(qty), ticker, Money.format(netToSeller));
                    company.payFromVault(gross);
                    Listing current = company.listing().orElseThrow();
                    long nextCredit = Math.min(current.primaryCreditCents(), company.profitAvailableCents());
                    long lostCredit = current.primaryCreditCents() - nextCredit;
                    long extraRetired = Math.max(0, gross - lostCredit);
                    company.setListing(current.withPublicShares(current.publicShares() - qty).withLastTrade(ask.priceCents(), exchange.today())
                            .withPrimaryBuyback(nextCredit, current.primaryRetiredCents() + extraRetired));
                    exchange.ledger.add(Ledger.Line.IN_COMPANIES, -gross);
                    exchange.ledger.add(Ledger.Line.TRADES_LOST, gross - netToSeller);
                    exchange.ledger.add(Ledger.Line.FEES, sellerFee);
                    exchange.market.setPlayerPrice(ticker, ask.priceCents(), company.bookPerShare());
                }
                if (qty == ask.shares()) {
                    exchange.orderBook.remove(ask);
                } else {
                    exchange.orderBook.replace(ask, ask.withRemaining(ask.shares() - qty, 0));
                }
                budget -= gross;
                bought += qty;
            }
            if (bought > 0) {
                refreshBook(company);
            }
            return bought > 0 ? Result.OK : Result.NO_ASKS;
        });
    }

    /**
     * Settles one matched P2P trade of {@code qty} shares at {@code tradePrice}, releasing {@code releasedEscrow} from
     * {@link Ledger.Line#IN_ORDER_BOOK}. Zero emeralds are created: net player balance change is {@code -(buyerFee + sellerFee)},
     * recorded on {@link Ledger.Line#TRADES_LOST} and {@link Ledger.Line#FEES}.
     */
    private void settleMatch(PlayerCompany company, String ticker, Account buyer, Account seller, boolean founderSale,
                             long qty, long tradePrice, long releasedEscrow, boolean notifyBuyer, boolean notifySeller) {
        long gross = Math.multiplyExact(qty, tradePrice);
        long buyerFee = Math.min(Pricing.bookFee(gross), Math.max(0, releasedEscrow - gross));
        long buyerPaid = gross + buyerFee;
        long refund = releasedEscrow - buyerPaid;
        long sellerFee = Pricing.bookFee(gross);
        long netToSeller = Math.max(0, gross - sellerFee);

        exchange.ledger.add(Ledger.Line.IN_ORDER_BOOK, -releasedEscrow);
        buyer.recordEscrowedBuy(ticker, qty, buyerPaid, refund);
        buyer.addFees(buyerFee);
        buyer.recordActivity(exchange.today(), "buy", -buyerPaid, Long.toString(qty), ticker);
        Brokerage.noteBuy(buyer);

        if (founderSale) {
            Listing current = company.listing().orElseThrow();
            company.setListing(current.withFounderSale(qty).withLastTrade(tradePrice, exchange.today()));
            long ownerCapital = Math.max(0, company.type().map(BusinessType::capitalCents).orElse(company.capitalCents()) - company.borrowedCents());
            long locked = Math.min(ownerCapital, Companies.ownersPart(company, company.bookCents()));
            UUID ownerId = exchange.listedOwners.get(ticker);
            exchange.firms.owner(ownerId).takeFromCompany(netToSeller, locked);
            seller.addBalance(netToSeller);
            seller.addFees(sellerFee);
        } else {
            seller.recordSell(ticker, qty, netToSeller);
            seller.addFees(sellerFee);
            Listing current = company.listing().orElseThrow();
            company.setListing(current.withLastTrade(tradePrice, exchange.today()));
        }
        if (tradePrice > company.bookPerShare()) {
            seller.addAchievement(Achievements.GREATER_FOOL);
        }
        seller.recordActivity(exchange.today(), "sell", netToSeller, Long.toString(qty), ticker);

        long totalFees = buyerFee + (gross - netToSeller);
        exchange.ledger.add(Ledger.Line.TRADES_LOST, totalFees);
        exchange.ledger.add(Ledger.Line.FEES, totalFees);
        exchange.market.setPlayerPrice(ticker, tradePrice, company.bookPerShare());

        if (notifyBuyer) {
            buyer.addNotice("book_bid_filled", Long.toString(qty), ticker, Money.format(buyerPaid));
        }
        if (notifySeller) {
            seller.addNotice("book_ask_filled", Long.toString(qty), ticker, Money.format(netToSeller));
        }
    }

    /** Settles a secondary purchase by the {@link PensionFund} from a non-founder human seller, paid from the {@link Treasury}. */
    void settleFundBuy(PlayerCompany company, String ticker, Account seller, long qty, long tradePrice, boolean notifySeller) {
        long gross = Math.multiplyExact(qty, tradePrice);
        long paid = exchange.treasury.pay(gross);
        if (paid != gross) {
            throw new IllegalStateException("Treasury short for PensionFund buy: wanted " + gross + ", paid " + paid);
        }
        long sellerFee = Pricing.bookFee(gross);
        long netToSeller = Math.max(0, gross - sellerFee);
        seller.recordSell(ticker, qty, netToSeller);
        seller.addFees(sellerFee);
        if (tradePrice > company.bookPerShare()) {
            seller.addAchievement(Achievements.GREATER_FOOL);
        }
        seller.recordActivity(exchange.today(), "sell", netToSeller, Long.toString(qty), ticker);
        exchange.pensionFund.addShares(ticker, qty);
        Listing current = company.listing().orElseThrow();
        company.setListing(current.withLastTrade(tradePrice, exchange.today()));
        exchange.ledger.add(Ledger.Line.PENSION_INVESTED, gross);
        exchange.ledger.add(Ledger.Line.TRADES_LOST, gross - netToSeller);
        exchange.ledger.add(Ledger.Line.FEES, sellerFee);
        exchange.market.setPlayerPrice(ticker, tradePrice, company.bookPerShare());
        if (notifySeller) {
            seller.addNotice("book_ask_filled", Long.toString(qty), ticker, Money.format(netToSeller));
        }
    }

    /** Settles a secondary sale by the {@link PensionFund} to a human buyer, returning proceeds to the {@link Treasury}. */
    void settleFundSell(PlayerCompany company, String ticker, Account buyer, long qty, long tradePrice, long releasedEscrow, boolean notifyBuyer) {
        long gross = Math.multiplyExact(qty, tradePrice);
        long buyerFee = Math.min(Pricing.bookFee(gross), Math.max(0, releasedEscrow - gross));
        long buyerPaid = gross + buyerFee;
        long refund = releasedEscrow - buyerPaid;
        exchange.ledger.add(Ledger.Line.IN_ORDER_BOOK, -releasedEscrow);
        buyer.recordEscrowedBuy(ticker, qty, buyerPaid, refund);
        buyer.addFees(buyerFee);
        buyer.recordActivity(exchange.today(), "buy", -buyerPaid, Long.toString(qty), ticker);
        Brokerage.noteBuy(buyer);
        exchange.pensionFund.removeShares(ticker, qty);
        Listing current = company.listing().orElseThrow();
        company.setListing(current.withLastTrade(tradePrice, exchange.today()));
        exchange.treasury.collect(gross);
        exchange.ledger.add(Ledger.Line.PENSION_RETURNED, gross);
        exchange.ledger.add(Ledger.Line.TRADES_LOST, buyerFee);
        exchange.ledger.add(Ledger.Line.FEES, buyerFee);
        exchange.market.setPlayerPrice(ticker, tradePrice, company.bookPerShare());
        if (notifyBuyer) {
            buyer.addNotice("book_bid_filled", Long.toString(qty), ticker, Money.format(buyerPaid));
        }
    }

    /**
     * Takes a listed company off the exchange as it closes, cancelling and refunding all order-book orders first and then paying each
     * public shareholder their part of {@code cents}, which a bankruptcy leaves at 0. Returns what they were paid, which the caller
     * takes from the vault.
     */
    long settleListing(PlayerCompany company, long cents) {
        Listing listing = company.listing().orElse(null);
        if (listing == null) {
            return 0;
        }
        String ticker = listing.ticker();
        exchange.orderBook.cancelAll(ticker, exchange);
        long paid = 0;
        for (Account account : exchange.accounts.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList()) {
            for (PendingOrder order : account.orders()) {
                if (order.ticker().equals(ticker)) {
                    account.removeOrder(order.id());
                    account.addNotice("order_delisted", Long.toString(order.shares()), ticker);
                }
            }
            long held = account.shares(ticker);
            if (held > 0) {
                long part = Money.share(Math.max(0, cents), held, listing.totalShares());
                account.recordSell(ticker, held, part);
                account.recordActivity(exchange.today(), "delist", part, ticker);
                account.addNotice("delisted_paid", Long.toString(held), ticker, Money.format(part));
                paid += part;
            }
        }
        long fundShares = exchange.pensionFund.removeAll(ticker);
        if (fundShares > 0) {
            long part = Money.share(Math.max(0, cents), fundShares, listing.totalShares());
            if (part > 0) {
                exchange.treasury.collect(part);
                exchange.ledger.add(Ledger.Line.PENSION_RETURNED, part);
                paid += part;
            }
        }
        company.setListing(null);
        exchange.listedOwners.remove(ticker);
        exchange.market.delist(ticker);
        exchange.market.report("company_delisted", -1, company.name(), ticker);
        return paid;
    }

    /**
     * Redeems public shares of a listed company in Receivership directly from its vault at exact {@link PlayerCompany#bookPerShare()},
     * scaling locked {@code capital} down if needed so {@code bookPerShare} remains unchanged for remaining holders. When all public
     * shares have redeemed, the company reverts to private dormancy and frees its ticker.
     */
    public Result redeemReceivership(UUID player, String ticker, long shares) {
        PlayerCompany company = listedCompany(ticker).orElse(null);
        if (company == null) {
            return Result.UNKNOWN_COMPANY;
        }
        Listing listing = company.listing().orElse(null);
        if (listing == null) {
            return Result.NOT_LISTED;
        }
        if (!listing.receivership()) {
            return Result.NO_BIDS;
        }
        if (!Exchange.validShares(shares)) {
            return Result.BAD_QUANTITY;
        }
        UUID owner = exchange.listedOwners.get(ticker);
        if (player.equals(owner)) {
            return Result.OWN_SHARES;
        }
        Account holder = exchange.account(player);
        if (shares > holder.shares(ticker)) {
            return Result.INSUFFICIENT_SHARES;
        }
        long payout = Money.share(company.bookCents(), shares, listing.totalShares());
        if (!canReceive(holder, payout)) {
            return Result.LIMIT_REACHED;
        }
        holder.recordSell(ticker, shares, payout);
        holder.recordActivity(exchange.today(), "sell", payout, Long.toString(shares), ticker);
        company.payFromVault(payout);
        long freeVault = Math.max(0, company.vaultCents() - company.wagesDueCents());
        if (freeVault < company.capitalCents()) {
            company.scaleCapitalDown(freeVault);
        }
        exchange.ledger.add(Ledger.Line.IN_COMPANIES, -payout);
        long nextPublic = listing.publicShares() - shares;
        if (nextPublic <= 0) {
            autoDelist(owner, company, null);
        } else {
            long nextCredit = Math.min(listing.primaryCreditCents(), company.profitAvailableCents());
            company.setListing(listing.withPublicShares(nextPublic).withPrimaryCredit(nextCredit));
            refreshBook(company);
        }
        return Result.OK;
    }

    /** Puts an abandoned listed company into Receivership: cancels open order-book orders and notifies owner and shareholders. */
    void enterReceivership(UUID owner, PlayerCompany company, int offlineDays, List<News> news) {
        Listing listing = company.listing().orElse(null);
        if (listing == null) {
            return;
        }
        String ticker = listing.ticker();
        company.setListing(listing.withOffline(offlineDays, true));
        exchange.orderBook.cancelAll(ticker, exchange);
        cancelLegacyOrders(ticker);
        News headline = exchange.market.report("company_receivership", -1, company.name(), ticker);
        if (news != null) {
            news.add(headline);
        }
        exchange.account(owner).addNotice("company_receivership", company.name(), ticker);
        for (Account holder : holders(ticker)) {
            holder.addNotice("company_receivership", company.name(), ticker);
            holder.addAchievement(Achievements.BAGHOLDER);
        }
    }

    /** Automatically delists a listed company with no remaining public shares back to private dormancy and frees its ticker. */
    void autoDelist(UUID owner, PlayerCompany company, List<News> news) {
        Listing listing = company.listing().orElse(null);
        if (listing == null) {
            return;
        }
        String ticker = listing.ticker();
        exchange.orderBook.cancelAll(ticker, exchange);
        cancelLegacyOrders(ticker);
        company.setListing(null);
        exchange.listedOwners.remove(ticker);
        exchange.market.delist(ticker);
        News headline = exchange.market.report("company_auto_delisted", 0, company.name(), ticker);
        if (news != null) {
            news.add(headline);
        }
        if (owner != null) {
            exchange.account(owner).addNotice("company_auto_delisted", company.name(), ticker);
        }
    }

    private void cancelLegacyOrders(String ticker) {
        for (Account account : exchange.accounts.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList()) {
            for (PendingOrder order : account.orders()) {
                if (order.ticker().equals(ticker)) {
                    account.removeOrder(order.id());
                    account.addNotice("order_delisted", Long.toString(order.shares()), ticker);
                }
            }
        }
    }

    /** Keeps a listed stock's displayed price in sync and refreshes any resting {@link PensionFund} orders intraday. */
    void refreshBook(PlayerCompany company) {
        refreshMarketPrice(company);
        exchange.pensionFund.refreshOrders(exchange, company);
    }

    private void refreshMarketPrice(PlayerCompany company) {
        company.listing().ifPresent(listing -> {
            if (listing.lastTradeCents() > 0) {
                exchange.market.setPlayerPrice(listing.ticker(), listing.lastTradeCents(), company.bookPerShare());
            } else {
                exchange.market.setBook(listing.ticker(), company.bookPerShare());
            }
        });
    }

    void refreshListings() {
        exchange.companies.values().forEach(this::refreshMarketPrice);
    }
}
