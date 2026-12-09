package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.calendarDays;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.earn;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.goPublic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Player-to-player order book, primary offering controls, founder excess share sales, voluntary buybacks, wash-trade immunity,
 * and automatic dividend policy for listed player companies.
 */
class OrderBookTest {
    private static final UUID OWNER = new UUID(42, 1);
    private static final UUID ALICE = new UUID(42, 2);
    private static final UUID BOB = new UUID(42, 3);
    private static final UUID CAROL = new UUID(42, 4);
    private static final long E = Money.CENTS_PER_EMERALD;
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    private static final String TICKER = "BOOK";

    private static Exchange listed(int payoutPercent) {
        Exchange exchange = TestCompanies.exchange(13);
        exchange.deposit(OWNER, 5_000);
        exchange.deposit(ALICE, 10_000);
        exchange.deposit(BOB, 10_000);
        exchange.deposit(CAROL, 10_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Book Quarry"));
        calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, exchange.goPublic(OWNER, TICKER, 0, 0, payoutPercent));
        return exchange;
    }

    private static PlayerCompany company(Exchange exchange) {
        return exchange.company(OWNER).orElseThrow();
    }

    private static Listing listing(Exchange exchange) {
        return company(exchange).listing().orElseThrow();
    }

    @Test
    void limitBidAndAskMatchByPriceTimePriorityWithPartialFillsAndEscrowRefund() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 30));
        assertEquals(Exchange.Result.OK, exchange.buy(CAROL, TICKER, 20));

        // Alice asks 10 @ 12E and 10 @ 11E; Carol asks 10 @ 11E (later time priority).
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 10, 12 * E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 10, 11 * E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(CAROL, TICKER, false, 10, 11 * E));

        // Alice can't double-sell locked ask shares.
        assertEquals(Exchange.Result.INSUFFICIENT_SHARES, exchange.placeBookOrder(ALICE, TICKER, false, 11, 13 * E));

        // Bob bids 15 @ 12E: fills Alice's 10 @ 11E first, then 5 of Carol's 10 @ 11E (price improvement refunded!).
        long bobBefore = exchange.account(BOB).balance();
        long aliceBefore = exchange.account(ALICE).balance();
        long carolBefore = exchange.account(CAROL).balance();
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 15, 12 * E));

        assertEquals(15, exchange.account(BOB).shares(TICKER));
        assertEquals(20, exchange.account(ALICE).shares(TICKER));
        assertEquals(15, exchange.account(CAROL).shares(TICKER));
        assertEquals(0, exchange.orderBook().totalEscrowedCash(), "fully filled bid leaves zero escrow");
        assertEquals(0, exchange.ledger().total(Ledger.Line.IN_ORDER_BOOK));

        long gross10 = 10 * 11 * E;
        long gross5 = 5 * 11 * E;
        assertEquals(gross10 - Pricing.bookFee(gross10), exchange.account(ALICE).balance() - aliceBefore);
        assertEquals(gross5 - Pricing.bookFee(gross5), exchange.account(CAROL).balance() - carolBefore);
        long bobExpectedPaid = gross10 + Pricing.bookFee(gross10) + gross5 + Pricing.bookFee(gross5);
        assertEquals(bobExpectedPaid, bobBefore - exchange.account(BOB).balance(), "Bob got full price improvement refund");
        assertEquals(11 * E, exchange.market().stock(TICKER).midCents(), "displayed price tracks last matched trade");
        assertEquals(2, exchange.orderBook().asks(TICKER).size(), "Carol's 5 @ 11E and Alice's 10 @ 12E still rest");
        assertEquals(5, exchange.orderBook().asks(TICKER).getFirst().shares());
        TestCompanies.assertBooksBalance(exchange, "after partial P2P matches");
    }

    @Test
    void bidEscrowKeepsProfitAuditAndWorthInvariantAndRefundsOnCancel() {
        Exchange exchange = listed(0);
        long profitBefore = exchange.profit(exchange.account(ALICE));
        long worthBefore = richestAmount(exchange, ALICE);
        Ledger.Audit auditBefore = exchange.audit();
        long balanceBefore = exchange.account(ALICE).balance();

        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, true, 10, 9 * E));
        long escrowed = OrderBook.bidEscrow(10, 9 * E);
        assertEquals(balanceBefore - escrowed, exchange.account(ALICE).balance());
        assertEquals(escrowed, exchange.orderBook().escrowedCash(ALICE));
        assertEquals(escrowed, exchange.ledger().total(Ledger.Line.IN_ORDER_BOOK));
        assertEquals(profitBefore, exchange.profit(exchange.account(ALICE)), "placing a bid must not change profit");
        assertEquals(worthBefore, richestAmount(exchange, ALICE), "worth includes escrowed cash");
        assertEquals(auditBefore.promises(), exchange.audit().promises(), "audit promises stay flat on bid escrow");
        assertEquals(0, exchange.ledgerMismatch());

        long orderId = exchange.orderBook().playerOrders(ALICE, TICKER).getFirst().id();
        assertEquals(Exchange.Result.OK, exchange.cancelBookOrder(ALICE, orderId));
        assertEquals(balanceBefore, exchange.account(ALICE).balance());
        assertEquals(0, exchange.orderBook().totalEscrowedCash());
        assertEquals(0, exchange.ledger().total(Ledger.Line.IN_ORDER_BOOK));
        assertEquals(profitBefore, exchange.profit(exchange.account(ALICE)));
        assertEquals(auditBefore.promises(), exchange.audit().promises());
        TestCompanies.assertBooksBalance(exchange, "after bid cancel");
    }

    private static long richestAmount(Exchange exchange, UUID player) {
        return exchange.rankings().board(Rankings.RICHEST).entries().stream()
                .filter(entry -> entry.player().equals(player)).findFirst().orElseThrow().amount();
    }

    @Test
    void primaryOfferingControlAndMarketBuyRouting() {
        Exchange exchange = listed(0);
        // Close primary offering: market buy fails when no asks exist.
        assertEquals(Exchange.Result.OK, exchange.setOffering(OWNER, 0));
        assertEquals(Exchange.Result.NO_SHARES_LEFT, exchange.buy(ALICE, TICKER, 1));

        // Open capped offering of 15 shares at 0% spread, 1% fee.
        assertEquals(Exchange.Result.OK, exchange.setOffering(OWNER, 15));
        long aliceBefore = exchange.account(ALICE).balance();
        long vaultBefore = company(exchange).vaultCents();
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 10));
        long gross = 10 * Listing.LISTING_PRICE_CENTS;
        assertEquals(gross, company(exchange).vaultCents() - vaultBefore, "100% of offer price enters vault");
        assertEquals(gross + Pricing.bookFee(gross), aliceBefore - exchange.account(ALICE).balance(), "0% spread, 1% fee");
        assertEquals(5, listing(exchange).offeringShares());

        // Alice posts a cheaper ask at 9E for 4 shares; Bob market-buys 9 shares -> sweeps 4 @ 9E then 5 from primary @ 10E.
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 4, 9 * E));
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, TICKER, 9));
        assertEquals(9, exchange.account(BOB).shares(TICKER));
        assertEquals(6, exchange.account(ALICE).shares(TICKER));
        assertEquals(0, listing(exchange).offeringShares());
        assertEquals(Exchange.Result.NO_SHARES_LEFT, exchange.buy(BOB, TICKER, 1));
        TestCompanies.assertBooksBalance(exchange, "after primary + book market buy");
    }

    @Test
    void founderCanSellExcessEquityAboveFiftyPercentFloorWithCorporateTax() {
        Exchange exchange = listed(0);
        exchange.setTaxEnabled(true);
        long founderStart = listing(exchange).founderShares();
        long maxSell = founderStart / 2;
        assertEquals(maxSell, listing(exchange).maxFounderSell(0));

        // Founder cannot breach the 50% control floor.
        assertEquals(Exchange.Result.CONTROL_FLOOR, exchange.placeBookOrder(OWNER, TICKER, false, maxSell + 1, 10 * E));

        // Bob posts a bid at 12E for 20 shares; Owner sells 20 excess founder shares into it.
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 20, 12 * E));
        long ownerBefore = exchange.account(OWNER).balance();
        long basisBefore = exchange.account(OWNER).companyBasis();
        assertEquals(Exchange.Result.OK, exchange.sell(OWNER, TICKER, 20));

        long gross = 20 * 12 * E;
        long net = gross - Pricing.bookFee(gross);
        assertEquals(net, exchange.account(OWNER).balance() - ownerBefore);
        assertEquals(founderStart - 20, listing(exchange).founderShares());
        assertEquals(20, listing(exchange).publicShares());
        assertEquals(20, exchange.account(BOB).shares(TICKER));
        assertTrue(exchange.account(OWNER).companyBasis() < basisBefore || exchange.account(OWNER).companyGains() > 0,
                "founder share sale proceeds route through corporate-tax accounting");
        TestCompanies.assertBooksBalance(exchange, "after founder excess share sale");
    }

    @Test
    void voluntaryBuybackSweepsPublicAsksAtOrBelowBookValue() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 30));
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, TICKER, 20));
        earn(exchange, OWNER, 500 * E);
        long book = (long) Math.floor(company(exchange).bookPerShare());

        // Alice asks 10 @ book - 1E, Bob asks 10 @ book + 2E, Owner asks 5 @ book - 1E (founder ask ignored by buyback).
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 10, book - E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, false, 10, book + 2 * E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(OWNER, TICKER, false, 5, book - E));

        long aliceBefore = exchange.account(ALICE).balance();
        assertEquals(Exchange.Result.OK, exchange.buyback(OWNER, 0));

        assertEquals(20, exchange.account(ALICE).shares(TICKER), "Alice's 10 asks <= book were bought back");
        assertEquals(20, exchange.account(BOB).shares(TICKER), "Bob's asks above book were untouched");
        assertEquals(40, listing(exchange).publicShares(), "10 shares retired");
        long gross = 10 * (book - E);
        assertEquals(gross - Pricing.bookFee(gross), exchange.account(ALICE).balance() - aliceBefore);
        assertEquals(Exchange.Result.NO_ASKS, exchange.buyback(OWNER, 0), "no more public asks <= book");
        TestCompanies.assertBooksBalance(exchange, "after voluntary vault buyback");
    }

    @Test
    void delistingAndTakePrivateCancelAndRefundAllRestingOrders() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 10));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 5, 9 * E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 5, 12 * E));
        long bobBalanceWithEscrow = exchange.account(BOB).balance();
        long escrowed = exchange.orderBook().escrowedCash(BOB);
        assertTrue(escrowed > 0);

        assertEquals(Exchange.Result.OK, exchange.takePrivate(OWNER));
        assertEquals(bobBalanceWithEscrow + escrowed, exchange.account(BOB).balance(), "take-private refunds 100% of bid escrow");
        assertEquals(0, exchange.orderBook().totalEscrowedCash());
        assertEquals(0, exchange.ledger().total(Ledger.Line.IN_ORDER_BOOK));
        assertTrue(exchange.orderBook().bids(TICKER).isEmpty());
        assertTrue(exchange.orderBook().asks(TICKER).isEmpty());
        TestCompanies.assertBooksBalance(exchange, "after take-private with open book orders");

        // Re-list and verify closeCompany also cancels & refunds.
        assertEquals(Exchange.Result.OK, goPublic(exchange, OWNER, TICKER, 0));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 5, 9 * E));
        long bobEscrow2 = exchange.orderBook().escrowedCash(BOB);
        long bobBeforeClose = exchange.account(BOB).balance();
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        assertEquals(bobBeforeClose + bobEscrow2, exchange.account(BOB).balance());
        assertEquals(0, exchange.orderBook().totalEscrowedCash());
        assertEquals(0, exchange.ledger().total(Ledger.Line.IN_ORDER_BOOK));
        TestCompanies.assertBooksBalance(exchange, "after close with open book orders");
    }

    @Test
    void washTradingIsBlockedForSelfAndCannotInflateMarginRankingsOrAudit() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 20));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 5, 100 * E));
        assertEquals(Exchange.Result.SELF_TRADE, exchange.placeBookOrder(ALICE, TICKER, true, 5, 100 * E), "cannot cross own resting ask");

        // Bob buys 1 share from Alice at an inflated 100E (10x book value).
        long aliceMarginBefore = exchange.margin(ALICE).value();
        long bobMarginBefore = exchange.margin(BOB).value();
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 1, 100 * E));
        assertEquals(100 * E, exchange.market().stock(TICKER).midCents(), "displayed chart price moves to last trade");

        // Bob's 1 share is still valued strictly at bookPerShare (~10E), NOT 100E, so his margin dropped by ~90E + fees!
        assertTrue(exchange.margin(BOB).value() < bobMarginBefore - 80 * E, "wash trade cannot inflate buyer's margin");
        long combinedBefore = aliceMarginBefore + bobMarginBefore;
        long combinedAfter = exchange.margin(ALICE).value() + exchange.margin(BOB).value();
        assertTrue(combinedAfter < combinedBefore, "combined margin only loses fees, never gains from inflated price");
        TestCompanies.assertBooksBalance(exchange, "after inflated P2P trade");
    }

    @Test
    void automaticDividendPolicyPaysOnPaydayAndRequiresSevenDayNoticeForCuts() {
        Exchange exchange = listed(50);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 50));
        earn(exchange, OWNER, 400 * E);

        // Advance to next payday: 50% of spare profit should be distributed automatically.
        long aliceBefore = exchange.account(ALICE).balance();
        long daysToPayday = company(exchange).daysToPayday() + 1;
        calendarDays(exchange, daysToPayday);
        assertTrue(exchange.account(ALICE).balance() > aliceBefore, "automatic 50% payday dividend paid");
        assertTrue(company(exchange).profitAvailableCents() > 0, "other 50% stayed in vault");
        assertTrue(listing(exchange).dividendsPaid() > 0);

        // Raising to 75% takes effect immediately.
        assertEquals(Exchange.Result.OK, exchange.setDividendPolicy(OWNER, 75));
        assertEquals(75, listing(exchange).payoutPercent());
        assertEquals(-1, listing(exchange).pendingPayoutPercent());

        // Lowering to 25% schedules a 7-day notice period with headline and shareholder notice.
        exchange.account(ALICE).takeNotices();
        assertEquals(Exchange.Result.OK, exchange.setDividendPolicy(OWNER, 25));
        assertEquals(75, listing(exchange).payoutPercent(), "old rate stays during notice period");
        assertEquals(25, listing(exchange).pendingPayoutPercent());
        assertTrue(exchange.market().news().stream().anyMatch(n -> n.id().equals("company_dividend_cut")));
        assertTrue(exchange.account(ALICE).takeNotices().stream().anyMatch(n -> n.key().equals("dividend_cut_notice")));

        // After 6 days still 75%; on day 7 it switches to 25%.
        calendarDays(exchange, 6);
        assertEquals(75, listing(exchange).payoutPercent());
        calendarDays(exchange, 1);
        assertEquals(25, listing(exchange).payoutPercent());
        assertEquals(-1, listing(exchange).pendingPayoutPercent());
        TestCompanies.assertBooksBalance(exchange, "after dividend policy changes");
    }

    @Test
    void orderBookAndNewListingFieldsRoundTripThroughCodec() {
        Exchange exchange = listed(50);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 10));
        assertEquals(Exchange.Result.OK, exchange.setOffering(OWNER, 25));
        assertEquals(Exchange.Result.OK, exchange.setDividendPolicy(OWNER, 25));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 4, 9 * E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 3, 12 * E));

        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        Listing loadedListing = loaded.company(OWNER).orElseThrow().listing().orElseThrow();
        assertEquals(25, loadedListing.offeringShares());
        assertEquals(50, loadedListing.payoutPercent());
        assertEquals(25, loadedListing.pendingPayoutPercent());
        assertEquals(1, loaded.orderBook().bids(TICKER).size());
        assertEquals(1, loaded.orderBook().asks(TICKER).size());
        assertEquals(OrderBook.bidEscrow(4, 9 * E), loaded.orderBook().totalEscrowedCash());
        assertEquals(-1L, loadedListing.lastTradeDay(), "untraded listing keeps lastTradeDay == -1");
        assertEquals(0, loaded.ledgerMismatch());

        // Execute a P2P trade and verify lastTradeDay is recorded, persisted, and optional for old saves.
        long tradeDay = exchange.today();
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 1, 12 * E));
        assertEquals(tradeDay, listing(exchange).lastTradeDay());
        var encoded = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange reloaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
        assertEquals(tradeDay, reloaded.company(OWNER).orElseThrow().listing().orElseThrow().lastTradeDay());

        JsonObject oldJson = Listing.CODEC.encodeStart(JsonOps.INSTANCE, listing(exchange)).getOrThrow().getAsJsonObject();
        assertNotNull(oldJson.remove("last_trade_day"));
        Listing oldLoaded = Listing.CODEC.parse(JsonOps.INSTANCE, oldJson).getOrThrow();
        assertEquals(-1L, oldLoaded.lastTradeDay(), "old saves without last_trade_day default to -1");
    }

    /**
     * Cash waiting in bids is still the owner's, as the rankings and tax count it: a closing company's shortfall cancels the owner's bids
     * and is paid from them, so parking spare cash in a bid while the vault still covers the loan spares the owner nothing, and no friend
     * can take the cash out by filling the bid.
     */
    @Test
    void aClosingCompanysShortfallIsPaidFromCashWaitingInBids() {
        Exchange exchange = listed(0);
        UUID borrower = new UUID(42, 5);
        BusinessType coop = BusinessType.byId("farmers_coop");
        long loan = Treasury.loanFor(coop);
        exchange.deposit(borrower, (coop.capitalCents() - loan + coop.feeCents() + loan) / E + 100);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(borrower, coop.id(), "Parked Field", true));
        assertEquals(0, exchange.loanGap(borrower), "the vault still covers the loan");

        // Everything spare goes into a bid well under book, which rests.
        long spare = exchange.freeToWithdraw(borrower);
        long price = Math.max(Market.MIN_CENTS, (long) Math.floor(company(exchange).bookPerShare() / 2));
        long shares = spare / (price + price / 100 + 2);
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(borrower, TICKER, true, shares, price));
        long escrowed = exchange.orderBook().escrowedCash(borrower);
        assertTrue(escrowed > loan, "the bid holds more than the loan");

        // The vault is emptied, and the company closes owing its whole loan.
        exchange.setPolicies(java.util.List.of((flow, type, cents) -> flow == Policy.Flow.LOAN_INTEREST ? -Long.MAX_VALUE / 4 : 0));
        TestCompanies.days(exchange, 1);
        exchange.setPolicies(java.util.List.of());
        long owed = exchange.company(borrower).orElseThrow().loanCents();
        assertEquals(0, exchange.company(borrower).orElseThrow().vaultCents());
        long before = exchange.account(borrower).balance();
        assertEquals(Exchange.Result.OK, exchange.closeCompany(borrower));
        assertTrue(exchange.orderBook().playerOrders(borrower, TICKER).isEmpty(), "the bid was cancelled to pay");
        assertEquals(before + escrowed - owed, exchange.account(borrower).balance(), "the whole shortfall came out of the refund");
        assertTrue(exchange.account(borrower).balance() >= 0, "and left no debt behind");
        assertTrue(TestCompanies.noticed(exchange, borrower, "loan_bid_cancelled"));
        assertEquals(0, exchange.ledger().total(Ledger.Line.LOANS_WRITTEN_OFF), "nothing was written off");
        assertEquals(0, exchange.loanBanDays(borrower), "no default");

        // With no bid left resting, a friend's ask has nothing to fill: the cash stays to pay what was owed.
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 10));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 10, price));
        assertEquals(10, exchange.account(ALICE).shares(TICKER), "nobody bid for the friend's shares");
        TestCompanies.assertBooksBalance(exchange, "after a shortfall paid from a bid");
    }

    /**
     * A debt with only listed shares behind it isn't charged interest: a margin call can't sell them, so the interest would compound
     * until the balance overflowed, as it would on a debt with nothing behind it.
     */
    @Test
    void aDebtWithOnlyListedSharesBehindItIsNotChargedInterest() {
        Exchange exchange = listed(0);
        Market.Stock own = java.util.stream.StreamSupport.stream(exchange.market().stocks().spliterator(), false)
                .filter(stock -> !stock.company().player()).findFirst().orElseThrow();
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 10));
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, TICKER, 10));
        // Bob also holds the exchange's own shares, which a margin call could sell, worth far more than his debt will be.
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, own.company().ticker(), (long) (3_000 * E / own.priceCents())));
        // Everything spare withdrawn and a 500-emerald fine on top, a debt as a margin call that didn't cover a loan leaves.
        for (UUID player : new UUID[] {ALICE, BOB}) {
            exchange.withdraw(player, exchange.account(player).balance() / E);
            exchange.account(player).fine(500 * E);
            exchange.ledger().add(Ledger.Line.FINES, 500 * E);
            exchange.treasury().collect(500 * E);
        }
        long alice = exchange.account(ALICE).balance();
        TestCompanies.days(exchange, 30);
        assertEquals(alice, exchange.account(ALICE).balance(), "a debt no margin call can reach isn't charged interest");
        assertEquals(10, exchange.account(ALICE).shares(TICKER));
        // Only Bob still borrows, and his dividends outrun his interest, so it's read off the ledger.
        assertTrue(exchange.ledger().total(Ledger.Line.INTEREST) > 0, "a debt with something to sell behind it is charged");
        TestCompanies.assertBooksBalance(exchange, "after a month of debts");
    }

    /**
     * Frozen for unpaid tax, an account can't bid for listed shares or buy them, but it can sell them through the book, which is how it
     * pays: once the sale settles its arrears, it may bid again.
     */
    @Test
    void aFrozenAccountSellsListedSharesThroughTheBookButBuysNone() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 10));
        Account alice = exchange.account(ALICE);
        // Everything spare withdrawn, then fined for arrears, which leaves a debt and freezes buying.
        exchange.withdraw(ALICE, alice.balance() / E);
        alice.fine(50 * E);
        exchange.ledger().add(Ledger.Line.FINES, 50 * E);
        exchange.treasury().collect(50 * E);
        assertTrue(alice.taxFrozen());

        long price = Math.max(10 * E, (long) Math.ceil(company(exchange).bookPerShare()));
        assertEquals(Exchange.Result.TAX_FROZEN, exchange.placeBookOrder(ALICE, TICKER, true, 1, Market.MIN_CENTS));
        assertEquals(Exchange.Result.TAX_FROZEN, exchange.buy(ALICE, TICKER, 1));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 10, price), "selling is how the arrears are paid");
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 10, price));
        assertEquals(0, alice.shares(TICKER));
        assertTrue(alice.balance() > 0, "the sale covered the debt");
        exchange.step(true);
        assertFalse(alice.taxFrozen(), "paid off, the freeze lifts");
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, true, 1, Market.MIN_CENTS));
        TestCompanies.assertBooksBalance(exchange, "after a frozen account sold through the book");
    }

    /**
     * A market sell takes the best bids first, level by level, each at its bidder's own price, and leaves the last one partly filled
     * with just the escrow its rest needs.
     */
    @Test
    void aMarketSellSweepsTheBidsLevelByLevelAtEachBiddersPrice() {
        Exchange exchange = listed(0);
        UUID dave = new UUID(42, 6);
        exchange.deposit(dave, 10_000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 30));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 5, 12 * E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(CAROL, TICKER, true, 10, 11 * E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(dave, TICKER, true, 10, 10 * E));
        long carol = exchange.account(CAROL).balance();
        long aliceBefore = exchange.account(ALICE).balance();

        assertEquals(Exchange.Result.OK, exchange.sell(ALICE, TICKER, 18));
        assertEquals(12, exchange.account(ALICE).shares(TICKER));
        assertEquals(5, exchange.account(BOB).shares(TICKER));
        assertEquals(10, exchange.account(CAROL).shares(TICKER));
        assertEquals(3, exchange.account(dave).shares(TICKER));
        long net = 0;
        for (long[] slice : new long[][] {{5, 12 * E}, {10, 11 * E}, {3, 10 * E}}) {
            long gross = slice[0] * slice[1];
            net += gross - Pricing.bookFee(gross);
        }
        assertEquals(net, exchange.account(ALICE).balance() - aliceBefore, "each level paid at its own price, less the fee");
        long gross = 10 * 11 * E;
        assertEquals(OrderBook.bidEscrow(10, 11 * E) - gross - Pricing.bookFee(gross), exchange.account(CAROL).balance() - carol,
                "what Carol's escrow held beyond the price and fee came back");
        OrderBook.Entry rest = exchange.orderBook().bids(TICKER).getFirst();
        assertEquals(dave, rest.player());
        assertEquals(7, rest.shares());
        assertEquals(OrderBook.bidEscrow(7, 10 * E), rest.escrowedCents(), "the partly filled bid keeps just what its rest needs");
        assertEquals(rest.escrowedCents(), exchange.ledger().total(Ledger.Line.IN_ORDER_BOOK));
        assertEquals(10 * E, listing(exchange).lastTradeCents());
        TestCompanies.assertBooksBalance(exchange, "after a sweep across three bids");
    }

    /** A margin call sells the exchange's own stocks and leaves listed shares, which only their company's vault could buy back. */
    @Test
    void aMarginCallSellsOnlyTheExchangesOwnStocks() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 10));
        // A little cash of her own, so that what she borrows is most of the position.
        exchange.withdraw(ALICE, exchange.account(ALICE).balance() / E - 200);
        Market.Stock own = java.util.stream.StreamSupport.stream(exchange.market().stocks().spliterator(), false)
                .filter(stock -> !stock.company().player()).findFirst().orElseThrow();
        String ticker = own.company().ticker();
        for (long shares = 20_000; shares > 0; shares /= 2) {
            exchange.marginBuy(ALICE, ticker, shares);
        }
        Account alice = exchange.account(ALICE);
        assertTrue(alice.balance() < 0, "Alice borrowed");
        long held = alice.shares(ticker);
        own.move(-1.5);
        exchange.step(true);
        assertTrue(alice.shares(ticker) < held, "the margin call sold the exchange's stock");
        assertEquals(10, alice.shares(TICKER), "and left the listed shares alone");
        TestCompanies.assertBooksBalance(exchange, "after a margin call beside listed shares");
    }

    @Test
    void allEscrowPlayerAppearsInRichestRankings() {
        Exchange exchange = listed(0);
        UUID dave = new UUID(42, 6);
        long escrow = OrderBook.bidEscrow(10, 10 * E); // 10,100 cents = 101 emeralds
        exchange.deposit(dave, escrow / E);
        exchange.account(dave).setName("Dave");
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(dave, TICKER, true, 10, 10 * E));
        assertEquals(0, exchange.account(dave).balance());
        assertEquals(escrow, exchange.orderBook().escrowedCash(dave));

        Rankings.Entry entry = exchange.rankings().board(Rankings.RICHEST).entries().stream()
                .filter(row -> row.player().equals(dave))
                .findFirst()
                .orElse(null);
        assertNotNull(entry, "player with 100% of funds escrowed in OrderBook must appear in Richest rankings");
        assertEquals(escrow, entry.amount());
    }

    @Test
    void marketBuyRespectsMaxBalanceAcrossMultipleAsksFromSameSeller() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 20));
        assertEquals(Exchange.Result.OK, exchange.buy(CAROL, TICKER, 10));

        // Put Alice within 120E of MAX_BALANCE_CENTS so one 10@10E fill (+99E net) fits, but two (+198E) would overflow.
        long shortfall = (Exchange.MAX_BALANCE_CENTS - 120 * E - exchange.account(ALICE).balance()) / E;
        exchange.deposit(ALICE, shortfall);
        long aliceBefore = exchange.account(ALICE).balance();
        assertTrue(Exchange.MAX_BALANCE_CENTS - aliceBefore >= 120 * E);

        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 10, 10 * E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 10, 10 * E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(CAROL, TICKER, false, 10, 10 * E));

        assertEquals(Exchange.Result.OK, exchange.buy(BOB, TICKER, 20));
        assertTrue(exchange.account(ALICE).balance() <= Exchange.MAX_BALANCE_CENTS,
                "combined fills to same seller must not exceed MAX_BALANCE_CENTS");
        assertEquals(10, exchange.orderBook().lockedAskShares(ALICE, TICKER), "second ask from Alice must be skipped");
        assertEquals(0, exchange.orderBook().lockedAskShares(CAROL, TICKER), "Carol's ask should fill instead");
        TestCompanies.assertBooksBalance(exchange, "after multi-slice marketBuy near MAX_BALANCE_CENTS");
    }

    @Test
    void takePrivateRejectsCombinedBidRefundAndBuyoutExceedingMaxBalance() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, TICKER, 10));
        long perShare = Listings.buyoutPricePerShare(company(exchange));
        long buyout = 10 * perShare;
        long escrow = OrderBook.bidEscrow(10, 10 * E);
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 10, 10 * E));

        // Give Bob room for buyout OR escrow separately, but not buyout + escrow combined.
        long targetRoom = Math.max(buyout, escrow) + 10 * E;
        assertTrue(targetRoom < buyout + escrow);
        long topUpEmeralds = (Exchange.MAX_BALANCE_CENTS - targetRoom - exchange.account(BOB).balance()) / E;
        exchange.deposit(BOB, topUpEmeralds);
        long room = Exchange.MAX_BALANCE_CENTS - exchange.account(BOB).balance();
        assertTrue(room >= buyout && room >= escrow && room < buyout + escrow);

        assertEquals(Exchange.Result.LIMIT_REACHED, exchange.takePrivate(OWNER));
        assertTrue(company(exchange).listing().isPresent(), "company must stay listed when buyout + refund overflows holder");
        assertEquals(10, exchange.account(BOB).shares(TICKER));
        assertEquals(escrow, exchange.orderBook().escrowedCash(BOB));
        assertTrue(exchange.account(BOB).balance() <= Exchange.MAX_BALANCE_CENTS);
        TestCompanies.assertBooksBalance(exchange, "after rejected takePrivate near MAX_BALANCE_CENTS");
    }

    @Test
    void listedBookBuybackFundTakePrivateReceivershipAndDelistRecordActivity() {
        // 1. P2P book match + PensionFund buy/sell + voluntary buyback + takePrivate
        Exchange exchange = listed(0);
        exchange.setPensionFundEnabled(true);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, TICKER, 20));
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, TICKER, 10));
        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS + 2);

        // P2P book match: Alice sells 5 to Bob.
        exchange.deposit(ALICE, 1); // clear index baseline
        int aliceCount = exchange.account(ALICE).activity().size();
        int bobCount = exchange.account(BOB).activity().size();
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 5, 10 * E));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, TICKER, true, 5, 10 * E));
        assertEquals("sell", exchange.account(ALICE).activity().getLast().kind());
        assertEquals(List.of("5", TICKER), exchange.account(ALICE).activity().getLast().args());
        assertTrue(exchange.account(ALICE).activity().size() > aliceCount);
        assertEquals("buy", exchange.account(BOB).activity().getLast().kind());
        assertEquals(List.of("5", TICKER), exchange.account(BOB).activity().getLast().args());
        assertTrue(exchange.account(BOB).activity().size() > bobCount);

        // Voluntary buyback from Alice
        earn(exchange, OWNER, 2_000 * E);
        long book = (long) Math.floor(company(exchange).bookPerShare());
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, TICKER, false, 3, book));
        aliceCount = exchange.account(ALICE).activity().size();
        assertEquals(Exchange.Result.OK, exchange.buyback(OWNER, 0));
        assertTrue(exchange.account(ALICE).activity().size() > aliceCount);
        assertEquals("sell", exchange.account(ALICE).activity().getLast().kind());

        // takePrivate: withdraw spare vault so fromOwner > 0, then buy out remaining holders
        exchange.takeCompanyProfit(OWNER);
        int ownerCount = exchange.account(OWNER).activity().size();
        bobCount = exchange.account(BOB).activity().size();
        assertEquals(Exchange.Result.OK, exchange.takePrivate(OWNER));
        assertTrue(exchange.account(OWNER).activity().size() > ownerCount);
        assertEquals("firm_in", exchange.account(OWNER).activity().getLast().kind());
        assertTrue(exchange.account(BOB).activity().size() > bobCount);
        assertEquals("delist", exchange.account(BOB).activity().getLast().kind());

        // 2. PensionFund buy (settleFundBuy) + PensionFund sell (settleFundSell) on a staffed co-op
        Exchange fundEx = TestCompanies.exchange(11);
        fundEx.setPensionFundEnabled(true);
        fundEx.deposit(OWNER, 10_000);
        fundEx.deposit(ALICE, 10_000);
        fundEx.deposit(BOB, 10_000);
        BusinessType coop = BusinessType.byId("farmers_coop");
        assertEquals(Exchange.Result.OK, foundCompany(fundEx, OWNER, coop.id(), "Green Acres"));
        for (Person applicant : TestCompanies.applicants(fundEx)) {
            if (fundEx.hire(OWNER, applicant.id(), Staff.Role.WORKER) != Exchange.Result.OK) {
                break;
            }
        }
        calendarDays(fundEx, Listing.MIN_DAYS + 7);
        TestCompanies.grantRaises(fundEx, OWNER);
        assertEquals(Exchange.Result.OK, fundEx.goPublic(OWNER, "COOP", 0, 0, 25));
        assertEquals(Exchange.Result.OK, fundEx.buy(ALICE, "COOP", 20));
        assertEquals(Exchange.Result.OK, fundEx.buy(BOB, "COOP", 10));
        calendarDays(fundEx, 1);

        PlayerCompany fundCo = fundEx.company(OWNER).orElseThrow();
        long fundBidPrice = (long) Math.floor(fundCo.bookPerShare() * PensionFund.BACKSTOP_BID_RATIO);
        aliceCount = fundEx.account(ALICE).activity().size();
        assertEquals(Exchange.Result.OK, fundEx.placeBookOrder(ALICE, "COOP", false, 2, fundBidPrice));
        assertTrue(fundEx.pensionFund().shares("COOP") > 0, "Fund backstop bid must fill Alice's ask");
        assertTrue(fundEx.account(ALICE).activity().size() > aliceCount);
        assertEquals("sell", fundEx.account(ALICE).activity().getLast().kind());
        assertEquals(List.of("2", "COOP"), fundEx.account(ALICE).activity().getLast().args());

        assertEquals(Exchange.Result.OK, fundEx.setOffering(OWNER, 0));
        long fundAskPrice = Math.max(Market.MIN_CENTS, (long) Math.ceil(fundCo.bookPerShare() * PensionFund.RESELL_ASK_RATIO));
        bobCount = fundEx.account(BOB).activity().size();
        assertEquals(Exchange.Result.OK, fundEx.placeBookOrder(BOB, "COOP", true, 1, fundAskPrice));
        assertTrue(fundEx.account(BOB).activity().size() > bobCount);
        assertEquals("buy", fundEx.account(BOB).activity().getLast().kind());
        assertEquals(List.of("1", "COOP"), fundEx.account(BOB).activity().getLast().args());
        TestCompanies.assertBooksBalance(fundEx, "after PensionFund buy/sell activity");

        // 2. settleListing (closeCompany while listed)
        Exchange closeEx = listed(0);
        assertEquals(Exchange.Result.OK, closeEx.buy(ALICE, TICKER, 10));
        aliceCount = closeEx.account(ALICE).activity().size();
        assertEquals(Exchange.Result.OK, closeEx.closeCompany(OWNER));
        assertTrue(closeEx.account(ALICE).activity().size() > aliceCount);
        assertEquals("delist", closeEx.account(ALICE).activity().getLast().kind());

        // 3. redeemReceivership (with dormancy enabled)
        Exchange recvEx = TestCompanies.exchange(13);
        recvEx.setDormancyEnabled(true);
        recvEx.deposit(OWNER, 5_000);
        recvEx.deposit(ALICE, 5_000);
        recvEx.markSeen(OWNER);
        recvEx.markSeen(ALICE);
        assertEquals(Exchange.Result.OK, foundCompany(recvEx, OWNER, QUARRY.id(), "Sleepy Quarry"));
        for (int d = 0; d < Listing.MIN_DAYS; d++) {
            recvEx.markSeen(OWNER);
            calendarDays(recvEx, 1);
        }
        assertEquals(Exchange.Result.OK, recvEx.goPublic(OWNER, TICKER, 0, 0));
        assertEquals(Exchange.Result.OK, recvEx.buy(ALICE, TICKER, 10));
        // Advance offline past RECEIVERSHIP_DAYS keeping Alice seen so Alice stays active and owner goes dormant.
        for (int d = 0; d < Listing.RECEIVERSHIP_DAYS + 5 && !recvEx.company(OWNER).orElseThrow().listing().orElseThrow().receivership(); d++) {
            recvEx.markSeen(ALICE);
            calendarDays(recvEx, 1);
        }
        assertTrue(recvEx.company(OWNER).orElseThrow().listing().orElseThrow().receivership());
        aliceCount = recvEx.account(ALICE).activity().size();
        assertEquals(Exchange.Result.OK, recvEx.sell(ALICE, TICKER, 4));
        assertTrue(recvEx.account(ALICE).activity().size() > aliceCount);
        assertEquals("sell", recvEx.account(ALICE).activity().getLast().kind());
        TestCompanies.assertBooksBalance(recvEx, "after receivership redemption activity");
    }
}
