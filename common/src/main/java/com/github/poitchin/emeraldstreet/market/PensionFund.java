package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Ministry Pension Fund: a Treasury-backed public institutional investor that provides secondary liquidity on small SMPs
 * and modest par co-investment for proven listed player companies without creating new money.
 *
 * <p>All purchases are paid from {@link Treasury} on {@link Ledger.Line#PENSION_INVESTED} and all dividends, resales, buybacks,
 * take-private payouts, and redemptions return to {@link Treasury} on {@link Ledger.Line#PENSION_RETURNED}. Total deployed value
 * across all companies is capped at {@link #TREASURY_CAP_SHARE} of the Treasury's total net worth (cash plus deployed Fund book
 * value), so equity investments never crowd out small business loans or Ministry grants.
 *
 * <p>Anti-extraction invariants:
 * <ul>
 *   <li>Never buys primary above {@code 1.00×} book value, and primary subscriptions never add to {@link Listing#primaryCreditCents()}.</li>
 *   <li>Never pays founder carry on Fund shares ({@link Listing#earnWithFund} uses human-held public shares and mints anti-dilution shares).</li>
 *   <li>Secondary backstop bids sit at {@link #BACKSTOP_BID_RATIO} ({@code 0.90×}) book value and fill non-founder human sellers only.</li>
 *   <li>Resells to human buyers only at {@code >= 1.00×} book value.</li>
 * </ul>
 */
public final class PensionFund {
    /** Fixed sentinel ID used for the Fund's resting orders on {@link OrderBook}. Never corresponds to a player {@link Account}. */
    public static final UUID FUND_ID = UUID.nameUUIDFromBytes("emeraldstreet:ministry_pension_fund".getBytes(StandardCharsets.UTF_8));
    /** Most of the Treasury's net worth (cash + deployed Fund book value) that may be invested in player companies at once. */
    public static final double TREASURY_CAP_SHARE = 0.25;
    /** Most of a listed company's total shares the Fund may hold (and primary co-investment shrinks as human float grows). */
    public static final double MAX_FLOAT_SHARE = 0.20;
    /** Calendar days after listing during which humans have exclusive first dibs before the Fund co-invests in primary shares. */
    public static final long HUMANS_FIRST_DAYS = 7;
    /** Standing secondary exit bid price as a multiple of book value per share (for non-founder human sellers only). */
    public static final double BACKSTOP_BID_RATIO = 0.90;
    /** Minimum resell / trouble-exit ask price as a multiple of book value per share. */
    public static final double RESELL_ASK_RATIO = 1.00;
    /** Calendar days after an exposed cover-up during which a company is ineligible for Fund backing. */
    public static final long EXPOSED_COOLDOWN_DAYS = 30;

    public static final Codec<PensionFund> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("holdings", Map.of()).forGetter(fund -> Map.copyOf(fund.holdings)),
            Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("exposed_days", Map.of()).forGetter(fund -> Map.copyOf(fund.exposedDays))
    ).apply(i, PensionFund::new));

    private final Map<String, Long> holdings = new HashMap<>();
    private final Map<String, Long> exposedDays = new HashMap<>();

    public PensionFund() {
    }

    private PensionFund(Map<String, Long> holdings, Map<String, Long> exposedDays) {
        holdings.forEach((ticker, qty) -> {
            if (qty > 0) {
                this.holdings.put(ticker, qty);
            }
        });
        this.exposedDays.putAll(exposedDays);
    }

    /** Whether {@code id} is the Ministry Pension Fund's sentinel order-book ID. */
    public static boolean isFund(UUID id) {
        return FUND_ID.equals(id);
    }

    /** Shares of {@code ticker} currently held by the Fund. */
    public long shares(String ticker) {
        return holdings.getOrDefault(ticker, 0L);
    }

    /** All non-zero Fund holdings by ticker. */
    public Map<String, Long> holdings() {
        return Collections.unmodifiableMap(holdings);
    }

    void addShares(String ticker, long qty) {
        if (qty <= 0) {
            return;
        }
        holdings.merge(ticker, qty, Long::sum);
    }

    void removeShares(String ticker, long qty) {
        if (qty <= 0) {
            return;
        }
        long left = shares(ticker) - qty;
        if (left <= 0) {
            holdings.remove(ticker);
        } else {
            holdings.put(ticker, left);
        }
    }

    /** Removes and returns all Fund shares in {@code ticker}. */
    long removeAll(String ticker) {
        Long removed = holdings.remove(ticker);
        return removed == null ? 0L : removed;
    }

    /** Records an exposed cover-up on a listed company so the Fund avoids backing it and seeks an exit. */
    void noteExposed(String ticker, long day) {
        exposedDays.put(ticker, day);
    }

    boolean recentlyExposed(String ticker, long today) {
        Long day = exposedDays.get(ticker);
        return day != null && today - day < EXPOSED_COOLDOWN_DAYS;
    }

    /** Total book value of all shares currently held by the Fund across listed companies. */
    public long deployedCents(Exchange exchange) {
        long total = 0;
        for (Map.Entry<String, Long> entry : holdings.entrySet()) {
            long held = entry.getValue();
            if (held <= 0) {
                continue;
            }
            PlayerCompany company = exchange.listings.listedCompany(entry.getKey()).orElse(null);
            if (company == null) {
                continue;
            }
            Listing listing = company.listing().orElse(null);
            if (listing == null || listing.totalShares() <= 0) {
                continue;
            }
            total = Math.addExact(total, Money.share(Math.max(0, company.bookCents()), held, listing.totalShares()));
        }
        return total;
    }

    /**
     * How much more the Fund may deploy right now without exceeding {@link #TREASURY_CAP_SHARE} of the Treasury's total net worth
     * (cash plus deployed Fund book value) or the Treasury's liquid balance.
     */
    public long remainingBudgetCents(Exchange exchange) {
        long deployed = deployedCents(exchange);
        long cash = exchange.treasury.balance();
        long pool = Math.addExact(cash, deployed);
        long cap = (long) Math.floor(pool * TREASURY_CAP_SHARE);
        return Math.max(0, Math.min(cash, cap - deployed));
    }

    /**
     * Most shares the Fund may buy at {@code bidPriceCents} without exceeding {@link #TREASURY_CAP_SHARE} in deployed book value
     * or the Treasury's liquid balance.
     */
    long maxBackstopBuyShares(Exchange exchange, PlayerCompany company, long bidPriceCents) {
        long budget = remainingBudgetCents(exchange);
        double book = company.bookPerShare();
        if (budget <= 0 || bidPriceCents <= 0 || book < Market.MIN_CENTS) {
            return 0;
        }
        long perShareCap = Math.max(bidPriceCents, (long) Math.ceil(book));
        return Math.min(budget / perShareCap, exchange.treasury.balance() / bidPriceCents);
    }

    /** Remaining shares the Fund may hold in {@code listing} under {@link #MAX_FLOAT_SHARE}. */
    long maxFundRoom(Listing listing) {
        return Math.max(0, (long) Math.floor(MAX_FLOAT_SHARE * listing.totalShares()) - shares(listing.ticker()));
    }

    /** Whether a listed company meets public-data-only eligibility for Fund backing today. */
    boolean healthy(PlayerCompany company, Listing listing, long today) {
        return company.daysRun() >= Listing.MIN_DAYS
                && !listing.receivership()
                && listing.offlineDays() == 0
                && company.strike().isEmpty()
                && company.scandal().isEmpty()
                && company.missedPaydays() == 0
                && company.loanCents() == 0
                && !recentlyExposed(listing.ticker(), today)
                && company.lastWeekEarnedCents() > company.lastWeekPaidCents()
                && company.bookPerShare() >= Market.MIN_CENTS
                && listing.carryPercent() <= Listing.MAX_CARRY_PERCENT;
    }

    /**
     * Refreshes resting Fund orders for {@code company} intraday whenever book value, share count, offering state, or health
     * changes, so Fund bids and asks never go stale between midnights. Like the midnight pass, a new bid first buys the human asks it
     * reaches and a new ask first sells to the human bids it reaches, so it never rests crossed with an order it would trade with. A
     * founder's ask under its bid stays, since the Fund never buys from founders.
     */
    void refreshOrders(Exchange exchange, PlayerCompany company) {
        Listing listing = company.listing().orElse(null);
        if (listing == null) {
            return;
        }
        exchange.orderBook.removeFundOrders(listing.ticker());
        if (listing.receivership() || !exchange.companiesEnabled) {
            return;
        }
        boolean isHealthy = healthy(company, listing, exchange.today());
        if (exchange.pensionFundEnabled && isHealthy) {
            postBackstopBid(exchange, company, listing);
        }
        postResellAsk(exchange, company, company.listing().orElseThrow(), isHealthy);
    }

    /**
     * Daily midnight pass: clears stale Fund orders, redeems any Fund holdings in Receivership companies, evaluates par primary
     * co-investment (after the humans-first window, shrinking as human float grows), posts {@code 0.90×} secondary exit bids
     * for healthy companies, and posts {@code >= 1.00×} resell or trouble-exit asks.
     */
    void runDay(Exchange exchange) {
        long today = exchange.today();
        exposedDays.values().removeIf(day -> today - day >= EXPOSED_COOLDOWN_DAYS);
        exchange.orderBook.removeFundOrders();

        List<String> tickers = exchange.listedOwners.keySet().stream().sorted().toList();
        for (String ticker : tickers) {
            UUID owner = exchange.listedOwners.get(ticker);
            PlayerCompany company = owner == null ? null : exchange.companies.get(owner);
            Listing listing = company == null ? null : company.listing().orElse(null);
            if (company == null || listing == null) {
                continue;
            }
            if (listing.receivership()) {
                if (shares(ticker) > 0) {
                    redeemReceivership(exchange, owner, company, listing);
                }
                continue;
            }
            if (!exchange.companiesEnabled) {
                continue;
            }
            boolean isHealthy = healthy(company, listing, today);
            if (exchange.pensionFundEnabled && isHealthy) {
                listing = coInvestPrimary(exchange, company, listing, today);
                postBackstopBid(exchange, company, listing);
            }
            postResellAsk(exchange, company, listing, isHealthy);
        }
    }

    private Listing coInvestPrimary(Exchange exchange, PlayerCompany company, Listing listing, long today) {
        long opened = Math.max(listing.listedDay(), listing.offeringOpenedDay());
        if (listing.premiumPercent() != 0 || today - opened < HUMANS_FIRST_DAYS) {
            return listing;
        }
        String ticker = listing.ticker();
        long avail = listing.primaryAvailable(exchange.orderBook.lockedFounderAskShares(ticker));
        long fundHeld = shares(ticker);
        long humanHeld = Math.max(0, listing.publicShares() - fundHeld);
        long target = (long) Math.floor(MAX_FLOAT_SHARE * listing.totalShares()) - humanHeld;
        long want = Math.min(avail, Math.max(0, target - fundHeld));
        long budget = remainingBudgetCents(exchange);
        double book = company.bookPerShare();
        if (want <= 0 || budget <= 0 || book < Market.MIN_CENTS) {
            return listing;
        }
        long maxAffordable = (long) Math.floor(budget / book);
        long qty = Math.min(want, Math.min(maxAffordable, Exchange.MAX_ORDER_SHARES));
        while (qty > 0) {
            long cost = Money.share(company.bookCents(), qty, listing.totalShares());
            if (cost > 0 && cost <= budget && cost <= exchange.treasury.balance()) {
                exchange.treasury.pay(cost);
                company.addToVault(cost);
                addShares(ticker, qty);
                Listing updated = listing.withFundPrimaryIssued(qty);
                company.setListing(updated);
                exchange.ledger.add(Ledger.Line.IN_COMPANIES, cost);
                exchange.ledger.add(Ledger.Line.PENSION_INVESTED, cost);
                exchange.listings.refreshBook(company);
                return updated;
            }
            qty--;
        }
        return listing;
    }

    private void postBackstopBid(Exchange exchange, PlayerCompany company, Listing listing) {
        String ticker = listing.ticker();
        exchange.orderBook.removeFundOrders(ticker);
        long bidPrice = (long) Math.floor(company.bookPerShare() * BACKSTOP_BID_RATIO);
        if (bidPrice < Market.MIN_CENTS) {
            return;
        }
        long room = maxFundRoom(listing);
        long budgetShares = maxBackstopBuyShares(exchange, company, bidPrice);
        if (room <= 0 || budgetShares <= 0) {
            return;
        }
        long remaining = Math.min(room, Math.min(budgetShares, Exchange.MAX_ORDER_SHARES));
        // Fill any resting non-founder human asks at or below 0.90x book first so the book never stays crossed.
        for (OrderBook.Entry ask : exchange.orderBook.asks(ticker)) {
            if (remaining <= 0 || ask.priceCents() > bidPrice) {
                break;
            }
            if (ask.founder() || isFund(ask.player())) {
                continue;
            }
            long cap = Math.min(maxFundRoom(listing), maxBackstopBuyShares(exchange, company, ask.priceCents()));
            long qty = Math.min(remaining, Math.min(ask.shares(), cap));
            if (qty <= 0) {
                continue;
            }
            long gross = Math.multiplyExact(qty, ask.priceCents());
            long sellerFee = Pricing.bookFee(gross);
            long netToSeller = Math.max(0, gross - sellerFee);
            Account seller = exchange.account(ask.player());
            if (seller.balance() + netToSeller > Exchange.MAX_BALANCE_CENTS) {
                continue;
            }
            exchange.listings.settleFundBuy(company, ticker, seller, qty, ask.priceCents(), true);
            if (qty == ask.shares()) {
                exchange.orderBook.remove(ask);
            } else {
                exchange.orderBook.replace(ask, ask.withRemaining(ask.shares() - qty, 0));
            }
            remaining -= qty;
        }
        long restQty = Math.min(maxFundRoom(listing), Math.min(maxBackstopBuyShares(exchange, company, bidPrice), Exchange.MAX_ORDER_SHARES));
        if (restQty > 0) {
            exchange.orderBook.add(new OrderBook.Entry(exchange.orderBook.nextId(), ticker, FUND_ID, true, restQty, bidPrice, 0, false));
        }
    }

    private void postResellAsk(Exchange exchange, PlayerCompany company, Listing listing, boolean isHealthy) {
        String ticker = listing.ticker();
        long held = shares(ticker);
        if (held <= 0 || company.bookPerShare() < Market.MIN_CENTS) {
            return;
        }
        long primaryAvail = listing.primaryAvailable(exchange.orderBook.lockedFounderAskShares(ticker));
        boolean shouldSell = !isHealthy || !exchange.pensionFundEnabled || primaryAvail == 0;
        if (!shouldSell) {
            return;
        }
        long askPrice = Math.max(Market.MIN_CENTS, (long) Math.ceil(company.bookPerShare() * RESELL_ASK_RATIO));
        // Fill any resting human bids at or above 1.00x book first so the book never stays crossed.
        long remaining = held;
        for (OrderBook.Entry bid : exchange.orderBook.bids(ticker)) {
            if (remaining <= 0 || bid.priceCents() < askPrice) {
                break;
            }
            if (isFund(bid.player())) {
                continue;
            }
            long qty = Math.min(remaining, bid.shares());
            long bidRemaining = bid.shares() - qty;
            long keepEscrow = bidRemaining == 0 ? 0 : OrderBook.bidEscrow(bidRemaining, bid.priceCents());
            long releasedEscrow = bid.escrowedCents() - keepEscrow;
            exchange.listings.settleFundSell(company, ticker, exchange.account(bid.player()), qty, bid.priceCents(), releasedEscrow, true);
            if (bidRemaining == 0) {
                exchange.orderBook.remove(bid);
            } else {
                exchange.orderBook.replace(bid, bid.withRemaining(bidRemaining, keepEscrow));
            }
            remaining -= qty;
        }
        if (remaining > 0) {
            exchange.orderBook.add(new OrderBook.Entry(exchange.orderBook.nextId(), ticker, FUND_ID, false, remaining, askPrice, 0, false));
        }
    }

    private void redeemReceivership(Exchange exchange, UUID owner, PlayerCompany company, Listing listing) {
        String ticker = listing.ticker();
        long held = removeAll(ticker);
        if (held <= 0) {
            return;
        }
        long payout = Money.share(Math.max(0, company.bookCents()), held, listing.totalShares());
        if (payout > 0) {
            company.payFromVault(payout);
            long freeVault = Math.max(0, company.vaultCents() - company.wagesDueCents());
            if (freeVault < company.capitalCents()) {
                company.scaleCapitalDown(freeVault);
            }
            exchange.treasury.collect(payout);
            exchange.ledger.add(Ledger.Line.IN_COMPANIES, -payout);
            exchange.ledger.add(Ledger.Line.PENSION_RETURNED, payout);
        }
        long nextPublic = listing.publicShares() - held;
        if (nextPublic <= 0) {
            exchange.listings.autoDelist(owner, company, null);
        } else {
            long nextCredit = Math.min(listing.primaryCreditCents(), company.profitAvailableCents());
            company.setListing(listing.withPublicShares(nextPublic).withPrimaryCredit(nextCredit));
            exchange.listings.refreshBook(company);
        }
    }
}
