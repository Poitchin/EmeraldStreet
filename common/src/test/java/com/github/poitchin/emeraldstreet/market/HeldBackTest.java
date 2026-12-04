package com.github.poitchin.emeraldstreet.market;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.calendarDays;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.goPublic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Money held back from withdrawals can't leave through a friend's listed shares either. Buying them pays book value and the owner's
 * premium into the friend's vault, so it moves money to another player as surely as withdrawing it would. Held back are the tax owed so
 * far, what a cover-up would cost if it came out, the gap between a vault and its Treasury loan, and a short sale's proceeds.
 */
class HeldBackTest {
    private static final UUID PLAYER = new UUID(31, 1);
    private static final UUID FRIEND = new UUID(31, 2);
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");
    private static final String TICKER = "PALS";
    private static final Policy DRAIN = (flow, type, cents) -> flow == Policy.Flow.LOAN_INTEREST ? -Long.MAX_VALUE / 4 : 0;

    /** An exchange where the friend's quarry has listed at the highest premium, so each share bought moves the most to the friend. */
    private static Exchange besideAListing(boolean taxed) {
        Exchange exchange = TestCompanies.exchange(17);
        exchange.setTaxEnabled(taxed);
        exchange.deposit(FRIEND, 5_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, FRIEND, QUARRY.id(), "Friendly Rock"));
        calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, goPublic(exchange, FRIEND, TICKER, Listing.MAX_PREMIUM_PERCENT));
        return exchange;
    }

    /** Shares in the friend's company costing more than the player may take out, but no more than the player's balance. */
    private static long sharesBeyondWithdrawable(Exchange exchange) {
        Account account = exchange.account(PLAYER);
        double price = exchange.company(FRIEND).orElseThrow().bookPerShare() * (1 + Listing.MAX_PREMIUM_PERCENT / 100.0);
        long shares = Math.max(1, (long) (account.balance() * 0.9 / price));
        assertTrue(Pricing.issue(price, shares).total() <= account.balance(), "the balance alone would pay for them");
        assertTrue(Pricing.issue(price, shares).total() > withdrawable(exchange) - exchange.loanGap(PLAYER), "but not what may leave");
        return shares;
    }

    private static long withdrawable(Exchange exchange) {
        return exchange.brokerage.withdrawable(PLAYER, exchange.account(PLAYER));
    }

    private static void assertRefused(Exchange exchange, String held) {
        long shares = sharesBeyondWithdrawable(exchange);
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buy(PLAYER, TICKER, shares), held + " can't buy a friend's shares");
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.placeBookOrder(PLAYER, TICKER, true, shares,
                (long) Math.ceil(exchange.company(FRIEND).orElseThrow().bookPerShare() * (1 + Listing.MAX_PREMIUM_PERCENT / 100.0))),
                held + " can't escrow a bid on a friend's shares");
        assertEquals(Exchange.Result.NO_STANDING_ORDERS, exchange.placeOrder(PLAYER, PendingOrder.Type.LIMIT_BUY, TICKER, shares, Market.MAX_CENTS),
                "standing orders aren't accepted on a player company");
        calendarDays(exchange, 1);
        assertEquals(0, exchange.account(PLAYER).shares(TICKER), held + " can't buy them through an order either");
        assertEquals(0, exchange.company(FRIEND).orElseThrow().listing().orElseThrow().publicShares(), "nothing went to the friend's vault");
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void whatACoverUpCouldCostCantBuyAFriendsShares() {
        Exchange exchange = besideAListing(false);
        exchange.deposit(PLAYER, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, PLAYER, QUARRY.id(), "Cooked Books"));
        calendarDays(exchange, 1);
        assertEquals(Exchange.Result.OK, exchange.forceScandal(PLAYER));
        assertEquals(Exchange.Result.OK, exchange.answerScandal(PLAYER, Scandal.COVER_UP));
        for (int d = 0; d <= PlayerCompany.PAYDAY_INTERVAL && exchange.coverUps(PLAYER).isEmpty(); d++) {
            calendarDays(exchange, 1);
        }
        assertEquals(1, exchange.coverUps(PLAYER).size());
        exchange.closeCompany(PLAYER);
        exchange.withdraw(PLAYER, 1_000_000);
        assertTrue(exchange.firms.coverUpRisk(PLAYER) > 0 && withdrawable(exchange) < Money.CENTS_PER_EMERALD);
        assertRefused(exchange, "what a cover-up could cost");
    }

    @Test
    void taxOwedCantBuyAFriendsShares() {
        Exchange exchange = besideAListing(true);
        exchange.deposit(PLAYER, 2_000);
        Market.Stock stock = exchange.market().stock("CROP");
        assertEquals(Exchange.Result.OK, exchange.buy(PLAYER, "CROP", 100));
        stock.move(Math.log(3));
        assertEquals(Exchange.Result.OK, exchange.sell(PLAYER, "CROP", 100));
        exchange.withdraw(PLAYER, 1_000_000);
        assertTrue(exchange.taxOwed(exchange.account(PLAYER)) > 0 && withdrawable(exchange) < Money.CENTS_PER_EMERALD);
        assertRefused(exchange, "tax owed");
    }

    @Test
    void theGapBetweenAVaultAndItsLoanCantBuyAFriendsShares() {
        Exchange exchange = besideAListing(false);
        exchange.deposit(PLAYER, 5_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(PLAYER, COOP.id(), "Turnip Trust", true));
        exchange.setPolicies(List.of(DRAIN));
        calendarDays(exchange, 1);
        exchange.setPolicies(List.of());
        assertTrue(exchange.loanGap(PLAYER) > 0);
        exchange.withdraw(PLAYER, 1_000_000);
        assertRefused(exchange, "the loan's gap");
    }

    @Test
    void aShortSalesProceedsCantBuyAFriendsShares() {
        Exchange exchange = besideAListing(false);
        exchange.deposit(PLAYER, 200);
        // About the deposit's worth, whatever the news has made of CROP's price by now.
        long shares = Math.max(1, (long) (200 * Money.CENTS_PER_EMERALD / exchange.market().stock("CROP").priceCents()));
        assertEquals(Exchange.Result.OK, exchange.sellShort(PLAYER, "CROP", shares));
        exchange.withdraw(PLAYER, 1_000_000);
        assertRefused(exchange, "a short sale's proceeds");
    }
}
