package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.toTaxDay;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unpaid tax, the first rule the Ministry punishes. Tax a player spent on shares is arrears on tax day. Arrears a whole week leaves
 * unpaid are fined a tenth into the Treasury, named in a headline, and freeze buying and shorting until they're paid. Keeping the tax
 * invested must lose money on average, or the fine is just a fee.
 */
class ArrearsTest {
    private static final UUID PLAYER = new UUID(5, 1);
    private static final long EQUITY = 300;

    private static Exchange taxed(long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTaxEnabled(true);
        return exchange;
    }

    private static Market.Stock stock(Exchange exchange) {
        return exchange.market().stocks().iterator().next();
    }

    /** Realizes a profit, keeps {@link #EQUITY} besides the tax, and spends all but a tenth of the tax on shares too. */
    private static long spendTheTax(Exchange exchange, String ticker) {
        Account account = exchange.account(PLAYER);
        realizeProfit(exchange);
        long owed = exchange.taxOwed(account);
        assertTrue(owed > 0);
        keepEquity(exchange);
        long price = exchange.market().stock(ticker).midCents();
        assertEquals(Exchange.Result.OK, exchange.buy(PLAYER, ticker, afterCosts(account.balance() - owed / 10) / price));
        return owed;
    }

    /** Buys about 500 emeralds of the first stock, lifts its price by half and sells, for a profit worth taxing. */
    private static void realizeProfit(Exchange exchange) {
        Market.Stock stock = stock(exchange);
        String ticker = stock.company().ticker();
        long shares = 500 * Money.CENTS_PER_EMERALD / stock.midCents();
        assertEquals(Exchange.Result.OK, exchange.buy(PLAYER, ticker, shares));
        stock.move(Math.log(1.5));
        assertEquals(Exchange.Result.OK, exchange.sell(PLAYER, ticker, shares));
    }

    /**
     * Takes out everything but the tax and puts {@link #EQUITY} back, so that the account holds enough to borrow the tax without a
     * margin call selling the shares for it.
     */
    private static void keepEquity(Exchange exchange) {
        exchange.withdraw(PLAYER, 1_000_000);
        exchange.deposit(PLAYER, EQUITY);
    }

    /** What's left of some money for shares at the mid price, after the fee and slippage. */
    private static long afterCosts(long cents) {
        return cents * 95 / 100;
    }

    private static String other(Exchange exchange) {
        var stocks = exchange.market().stocks().iterator();
        stocks.next();
        return stocks.next().company().ticker();
    }

    @Test
    void taxSpentOnSharesIsArrearsAndAWeekLaterAFineAndAFreeze() {
        Exchange exchange = taxed(41);
        exchange.deposit(PLAYER, 1000);
        Account account = exchange.account(PLAYER);
        account.setName("Dodger");
        String ticker = other(exchange);
        spendTheTax(exchange, ticker);
        toTaxDay(exchange);
        assertTrue(account.arrears() > 0, "the tax should have left arrears");
        assertFalse(account.taxFrozen(), "the first week is a warning");
        assertEquals(0, account.finesPaid());
        assertTrue(account.takeNotices().stream().anyMatch(notice -> notice.key().equals("tax_debt")));

        long treasury = exchange.treasury().balance();
        long tax = exchange.ledger().total(Ledger.Line.TAX);
        long since = exchange.market().currentStep();
        toTaxDay(exchange);
        long fine = account.finesPaid();
        assertTrue(fine > 0, "a week's unpaid arrears should be fined");
        assertEquals(fine, exchange.ledger().total(Ledger.Line.FINES));
        long taxed = exchange.ledger().total(Ledger.Line.TAX) - tax;
        assertEquals(treasury + fine + taxed, exchange.treasury().balance(), "the fine goes to the Treasury");
        assertTrue(account.taxFrozen());
        assertTrue(account.takeNotices().stream().anyMatch(notice -> notice.key().equals("tax_fined")));
        assertTrue(exchange.market().news().stream().anyMatch(news -> news.step() > since && news.id().startsWith("tax_scandal_")
                && news.args().contains("Dodger")), "the scandal should name the account");
        assertEquals(0, exchange.ledgerMismatch());

        String first = stock(exchange).company().ticker();
        assertEquals(Exchange.Result.TAX_FROZEN, exchange.marginBuy(PLAYER, first, 1));
        assertEquals(Exchange.Result.TAX_FROZEN, exchange.sellShort(PLAYER, first, 1));
        assertEquals(Exchange.Result.OK, exchange.sell(PLAYER, ticker, account.shares(ticker)));
        assertEquals(0, account.arrears(), "selling should have paid them");
        assertFalse(account.taxFrozen());
        assertEquals(Exchange.Result.OK, exchange.buy(PLAYER, first, 1));
        assertEquals(0, exchange.ledgerMismatch());
    }

    /** Money coming in pays arrears before anything else, so a deposit before tax day avoids the fine. */
    @Test
    void aDepositPaysArrearsAndAvoidsTheFine() {
        Exchange exchange = taxed(41);
        exchange.deposit(PLAYER, 1000);
        Account account = exchange.account(PLAYER);
        spendTheTax(exchange, other(exchange));
        toTaxDay(exchange);
        assertTrue(account.arrears() > 0);
        exchange.deposit(PLAYER, 100);
        assertEquals(0, account.arrears());
        toTaxDay(exchange);
        assertEquals(0, account.finesPaid());
        assertFalse(account.taxFrozen());
    }

    /**
     * A margin borrower's balance is below 0 for good, so arrears that lasted until the debt was repaid would freeze and fine it forever.
     * Selling about the arrears pays them, the loan stays, and each emerald is fined once: a year of every tax day fined the same
     * arrears again, compounding, before this.
     */
    @Test
    void aBorrowerPaysArrearsBySellingTheTaxNotTheLoan() {
        Exchange exchange = taxed(41);
        exchange.deposit(PLAYER, 1000);
        Account account = exchange.account(PLAYER);
        String ticker = other(exchange);
        spendTheTax(exchange, ticker);
        Market.Stock stock = exchange.market().stock(ticker);
        assertEquals(Exchange.Result.OK, exchange.marginBuy(PLAYER, ticker, 100 * Money.CENTS_PER_EMERALD / stock.midCents()));
        toTaxDay(exchange);
        toTaxDay(exchange);
        long fines = account.finesPaid();
        assertTrue(fines > 0 && account.taxFrozen());
        toTaxDay(exchange);
        toTaxDay(exchange);
        assertEquals(fines, account.finesPaid(), "the same arrears were fined twice");
        long debt = -account.balance();
        long arrears = account.arrears();
        assertTrue(debt > 3 * arrears, "the test needs a loan much larger than the arrears");
        long shares = (long) Math.ceil(arrears * 1.2 / stock.midCents()) + 1;
        assertEquals(Exchange.Result.OK, exchange.sell(PLAYER, ticker, shares));
        assertEquals(0, account.arrears(), "selling the arrears should pay them");
        assertFalse(account.taxFrozen());
        assertTrue(account.balance() < 0, "the loan is still there");
        assertEquals(Exchange.Result.OK, exchange.marginBuy(PLAYER, ticker, shares));
        assertEquals(0, account.arrears(), "borrowing again brought paid arrears back");
        assertEquals(0, exchange.ledgerMismatch());
    }

    /**
     * Spending the tax on shares and leaving it unpaid for three weeks, against setting it aside, in many worlds: the dodger pays
     * interest on the debt and the fine, which must cost more than the shares earn on average.
     */
    @Test
    void dodgingTaxLosesOnAverage() {
        int worlds = 40;
        long dodgerTotal = 0;
        long payerTotal = 0;
        for (int world = 0; world < worlds; world++) {
            long seed = 7_001L * world + 3;
            for (boolean dodge : new boolean[] {true, false}) {
                Exchange exchange = taxed(seed);
                exchange.deposit(PLAYER, 1000);
                String ticker = other(exchange);
                realizeProfit(exchange);
                Account account = exchange.account(PLAYER);
                keepEquity(exchange);
                long owed = exchange.taxOwed(account);
                // Both spend everything they could withdraw on shares. The dodger spends all but a tenth of the tax too.
                long price = exchange.market().stock(ticker).midCents();
                long spend = account.balance() - owed / 10 - (dodge ? 0 : owed);
                assertEquals(Exchange.Result.OK, exchange.buy(PLAYER, ticker, afterCosts(spend) / price));
                for (int week = 0; week < 3; week++) {
                    toTaxDay(exchange);
                }
                exchange.sell(PLAYER, ticker, account.shares(ticker));
                long wealth = exchange.margin(PLAYER).value();
                if (dodge) {
                    dodgerTotal += wealth;
                    assertTrue(account.finesPaid() > 0, "the dodger should have been fined");
                } else {
                    payerTotal += wealth;
                }
                assertEquals(0, exchange.ledgerMismatch());
            }
        }
        System.out.printf("arrears: dodging tax for three weeks ends with %s on average, setting it aside %s%n",
                Money.format(dodgerTotal / worlds), Money.format(payerTotal / worlds));
        assertTrue(dodgerTotal < payerTotal, "dodging tax paid: " + Money.format(dodgerTotal / worlds) + " against "
                + Money.format(payerTotal / worlds));
    }

    @Test
    void savesKeepArrearsAndOldOnesLoadWithout() {
        Exchange exchange = taxed(41);
        exchange.deposit(PLAYER, 1000);
        Account account = exchange.account(PLAYER);
        spendTheTax(exchange, other(exchange));
        toTaxDay(exchange);
        toTaxDay(exchange);
        JsonObject json = Account.CODEC.encodeStart(JsonOps.INSTANCE, account).getOrThrow().getAsJsonObject();
        Account loaded = Account.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertEquals(account.arrears(), loaded.arrears());
        assertEquals(account.finesPaid(), loaded.finesPaid());
        assertEquals(account.taxFrozen(), loaded.taxFrozen());
        json.remove("arrears");
        json.remove("fines_paid");
        json.remove("frozen");
        Account old = Account.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertEquals(0, old.arrears());
        assertFalse(old.taxFrozen());
    }
}
