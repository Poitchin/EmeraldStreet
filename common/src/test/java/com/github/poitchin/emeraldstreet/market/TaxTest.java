package com.github.poitchin.emeraldstreet.market;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.toTaxDay;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.io.InputStreamReader;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** The basic tax on realized profit and the Treasury it's paid into. */
class TaxTest {
    private static final int DAY = EconomySimulation.DAY;
    private static final UUID PLAYER = new UUID(5, 1);

    private static Exchange taxed() {
        Exchange exchange = TestCompanies.exchange(41);
        exchange.setTaxEnabled(true);
        return exchange;
    }

    private static Market.Stock stock(Exchange exchange) {
        return exchange.market().stocks().iterator().next();
    }

    /** Buys and sells straight away with the price moved by this factor in between, and returns what that realized. */
    private static long roundTrip(Exchange exchange, double factor) {
        Market.Stock stock = stock(exchange);
        String ticker = stock.company().ticker();
        long before = exchange.account(PLAYER).realized();
        assertEquals(Exchange.Result.OK, exchange.buy(PLAYER, ticker, 20));
        stock.move(Math.log(factor));
        assertEquals(Exchange.Result.OK, exchange.sell(PLAYER, ticker, 20));
        return exchange.account(PLAYER).realized() - before;
    }

    @Test
    void aWeeksRealizedProfitIsTaxedIntoTheTreasuryAndCantBeWithdrawnFirst() {
        Exchange exchange = taxed();
        exchange.deposit(PLAYER, 1000);
        long profit = roundTrip(exchange, 1.5);
        assertTrue(profit > 0, "the trade should have made money");
        Account account = exchange.account(PLAYER);
        long owed = exchange.taxOwed(account);
        assertEquals((long) Math.floor(profit * Treasury.TAX_RATE), owed);

        exchange.withdraw(PLAYER, 1_000_000);
        assertTrue(account.balance() >= owed, "withdrew the tax owed: " + Money.format(account.balance()));
        toTaxDay(exchange);
        assertEquals(owed, account.taxPaid());
        assertTrue(account.balance() >= 0, "the set-aside should have covered it");
        assertEquals(0, account.taxable());
        assertEquals(Treasury.STARTING_FUND_CENTS + owed, exchange.treasury().balance());
        assertEquals(owed, exchange.ledger().total(Ledger.Line.TAX));
        assertEquals(0, exchange.ledgerMismatch());
        assertTrue(account.takeNotices().stream().anyMatch(notice -> notice.key().equals("tax_paid")));
        assertTrue(account.takeAchievements().contains(Achievements.DEATH_AND_TAXES));

        // Nothing new realized, so nothing more to pay.
        toTaxDay(exchange);
        assertEquals(owed, account.taxPaid());
    }

    @Test
    void lossesCarryForwardUntilProfitMakesThemUp() {
        Exchange exchange = taxed();
        exchange.deposit(PLAYER, 1000);
        long loss = -roundTrip(exchange, 0.6);
        assertTrue(loss > 0);
        toTaxDay(exchange);
        Account account = exchange.account(PLAYER);
        assertEquals(0, account.taxPaid());
        assertEquals(loss, account.lossCarried());

        // A smaller gain only eats into the loss.
        long gain = roundTrip(exchange, 1.2);
        assertTrue(gain > 0 && gain < loss, "the gain should be smaller than the loss: " + gain + " against " + loss);
        assertEquals(0, exchange.taxOwed(account));
        toTaxDay(exchange);
        assertEquals(0, account.taxPaid());
        assertEquals(loss - gain, account.lossCarried());

        // A large one is taxed only on what's left after the loss.
        long big = roundTrip(exchange, 2.0);
        long expected = Treasury.taxOn(big - (loss - gain));
        assertTrue(expected > 0);
        toTaxDay(exchange);
        assertEquals(expected, account.taxPaid());
        assertEquals(0, account.lossCarried());
        assertEquals(0, exchange.ledgerMismatch());
    }

    /** Owed tax spent on shares becomes a debt like a margin loan. The shares are never seized. */
    @Test
    void taxWithoutTheCashToPayItIsADebtAndTakesNoShares() {
        Exchange exchange = taxed();
        exchange.deposit(PLAYER, 1000);
        roundTrip(exchange, 3);
        Account account = exchange.account(PLAYER);
        long owed = exchange.taxOwed(account);
        Market.Stock stock = stock(exchange);
        String ticker = stock.company().ticker();
        // Spends nearly everything on shares, set-aside included.
        while (exchange.buy(PLAYER, ticker, 1) == Exchange.Result.OK) {
            assertTrue(account.shares(ticker) < Exchange.MAX_HOLDING);
        }
        long held = account.shares(ticker);
        assertTrue(account.balance() < owed, "should have spent the set-aside");
        toTaxDay(exchange);
        assertEquals(held, account.shares(ticker), "tax must never take shares");
        assertTrue(account.taxPaid() >= owed);
        assertTrue(account.balance() < 0, "the tax should have left a debt: " + Money.format(account.balance()));
        assertTrue(account.takeNotices().stream().anyMatch(notice -> notice.key().equals("tax_debt")));
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void whileTaxIsOffNothingIsCollectedAndTheWeekIsForgotten() {
        Exchange exchange = TestCompanies.exchange(41);
        exchange.deposit(PLAYER, 1000);
        roundTrip(exchange, 1.5);
        assertEquals(0, exchange.taxOwed(exchange.account(PLAYER)));
        toTaxDay(exchange);
        exchange.setTaxEnabled(true);
        assertEquals(0, exchange.taxOwed(exchange.account(PLAYER)));
        toTaxDay(exchange);
        assertEquals(0, exchange.account(PLAYER).taxPaid());
        assertEquals(Treasury.STARTING_FUND_CENTS, exchange.treasury().balance());
    }

    @Test
    void tradersAreNeverTaxedAndTheirMoneyNeverReachesTheTreasury() {
        Exchange exchange = taxed();
        exchange.setTraders(true, true);
        exchange.setPolicies(List.of((flow, type, cents) -> -(cents / 10)));
        for (int week = 0; week < 6; week++) {
            toTaxDay(exchange);
            assertEquals(0, exchange.ledgerMismatch());
        }
        assertEquals(0, exchange.traderBook().total(Ledger.Line.TAX));
        assertTrue(exchange.traderBook().total(Ledger.Line.POLICY_LEVIES) > 0, "the traders should have paid some levies");
        for (Trader trader : exchange.traders()) {
            assertEquals(0, exchange.account(trader.id()).taxPaid());
        }
        assertEquals(Treasury.STARTING_FUND_CENTS, exchange.treasury().balance(), "a trader's levy reached the Treasury");
    }

    /** A grant is paid from the Treasury and stops when it's empty, so a policy can't print emeralds. */
    @Test
    void grantsComeFromTheTreasuryAndStopWhenItsEmpty() {
        Exchange exchange = taxed();
        exchange.setPolicies(List.of((flow, type, cents) -> flow == Policy.Flow.DIVIDENDS_PAID ? Treasury.STARTING_FUND_CENTS / 3 : 0));
        exchange.deposit(PLAYER, 1000);
        for (Market.Stock stock : exchange.market().stocks()) {
            exchange.buy(PLAYER, stock.company().ticker(), 1);
        }
        for (int week = 0; week < 6; week++) {
            toTaxDay(exchange);
            assertTrue(exchange.treasury().balance() >= 0);
            assertEquals(0, exchange.ledgerMismatch());
        }
        // The grants are income, so the last week's tax on them is all it holds at the end.
        long granted = exchange.ledger().total(Ledger.Line.POLICY_GRANTS);
        assertEquals(Treasury.STARTING_FUND_CENTS + exchange.ledger().total(Ledger.Line.TAX) - exchange.treasury().balance(), granted);
        assertTrue(granted < 6 * (Treasury.STARTING_FUND_CENTS / 3), "the grants should have been cut");
        assertTrue(exchange.treasury().balance() < Treasury.taxOn(Treasury.STARTING_FUND_CENTS / 3) + 1, "it should have been emptied");
    }

    /** A rebate on tax is neither profit nor loss, so next week doesn't tax it. */
    @Test
    void aTaxRebateIsNeverTaxed() {
        Exchange exchange = taxed();
        exchange.setPolicies(List.of((flow, type, cents) -> flow == Policy.Flow.TAX ? cents / 2 : 0));
        exchange.deposit(PLAYER, 1000);
        roundTrip(exchange, 1.5);
        Account account = exchange.account(PLAYER);
        long owed = exchange.taxOwed(account);
        toTaxDay(exchange);
        assertEquals(owed - owed / 2, account.taxPaid());
        assertEquals(0, account.taxable());
        toTaxDay(exchange);
        assertEquals(owed - owed / 2, account.taxPaid());
        assertEquals(0, exchange.ledgerMismatch());
    }

    /** A world from before tax keeps its profit so far untaxed, and gets a Treasury with its starting fund. */
    @Test
    void savesFromBeforeTaxLoadWithoutTaxingThePast() {
        Exchange exchange = TestCompanies.exchange(41);
        exchange.deposit(PLAYER, 1000);
        long profit = roundTrip(exchange, 1.5);
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        json.remove("treasury");
        for (var entry : json.getAsJsonObject("accounts").entrySet()) {
            entry.getValue().getAsJsonObject().remove("taxed_to");
            entry.getValue().getAsJsonObject().remove("tax_paid");
        }
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        loaded.setTaxEnabled(true);
        Account account = loaded.account(PLAYER);
        assertEquals(profit, account.realized());
        assertEquals(0, account.taxable());
        assertEquals(Treasury.STARTING_FUND_CENTS, loaded.treasury().balance());

        // And everything saved now comes back.
        long more = roundTrip(loaded, 1.5);
        Exchange again = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, loaded).getOrThrow()).getOrThrow());
        again.setTaxEnabled(true);
        assertEquals(more, again.account(PLAYER).taxable());
        assertEquals(loaded.treasury().balance(), again.treasury().balance());
        assertEquals(0, again.ledgerMismatch());
    }

    /** A whole server, traders and companies included, keeps its books with tax on. */
    @Test
    void aTaxedServerKeepsItsBooks() {
        EconomySimulation.Result untaxed = EconomySimulation.run(EconomySimulation.Habit.values().length, 17, 1);
        EconomySimulation.Result taxed = EconomySimulation.runTaxed(EconomySimulation.Habit.values().length, 17, 1, List.of());
        for (EconomySimulation.Habit habit : taxed.multiples().keySet()) {
            System.out.printf("  %-8s untaxed x%.4f a month, taxed x%.4f%n", habit, untaxed.monthly(habit), taxed.monthly(habit));
        }
        assertEquals(0, taxed.ledgerErrors(), "weeks that ended with the ledger or the Treasury off");
        assertTrue(taxed.worstDebtShare() < 4, "a debt ran far past the borrowing limit");
        double holder = untaxed.monthly(EconomySimulation.Habit.HOLDER) - taxed.monthly(EconomySimulation.Habit.HOLDER);
        // It pays no tax, so only other players trading differently under tax moves it, which can go either way, but only by a little.
        // Tax that paid a holder would show up as a larger gain.
        assertTrue(holder > -0.001 && holder < 0.005, "a holder who never sells should barely notice the tax: " + holder);
    }

    @Test
    void everyTaxTextExists() {
        JsonObject lang = JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(
                TaxTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))).getAsJsonObject();
        for (String key : List.of("notice.tax_paid", "notice.tax_debt", "statement.government", "terminal.tab_ministry",
                "ministry.row.rate", "ministry.row.suspended", "ministry.row.next", "ministry.row.taxable",
                "ministry.row.carried", "ministry.row.owed", "ministry.row.paid", "ministry.row.treasury",
                "ministry.row.collected", "ministry.row.loans", "ministry.row.loans_off", "ministry.row.loans_banned",
                "ministry.policies", "ministry.motto", "command.tax_on", "command.tax_off")) {
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
    }
}
