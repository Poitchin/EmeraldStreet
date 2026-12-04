package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Price alerts and starred stocks: a player's own watch on the market, which moves no money. */
class AlertTest {
    private static final UUID ALICE = new UUID(0, 1);

    private static Exchange exchange() {
        Exchange exchange = TestCompanies.exchange(1);
        exchange.deposit(ALICE, 100);
        return exchange;
    }

    /** Puts a stock's price here, as an hour of the market would, and steps an hour with the price held there. */
    private static void priceAt(Exchange exchange, String ticker, long cents) {
        Market.Stock stock = exchange.market().stock(ticker);
        stock.logPrice = Math.log(cents);
        stock.logFair = stock.logPrice;
        exchange.account(ALICE).checkAlerts(exchange.market());
    }

    private static List<Notice> notices(Exchange exchange) {
        return exchange.account(ALICE).takeNotices();
    }

    @Test
    void anAlertGoesOffOnceWhenThePriceReachesItEitherWay() {
        Exchange exchange = exchange();
        long now = exchange.market().stock("IRON").midCents();
        assertEquals(Exchange.Result.OK, exchange.setAlert(ALICE, "IRON", now + 100));
        assertEquals(Exchange.Result.OK, exchange.setAlert(ALICE, "IRON", now - 100));
        assertTrue(exchange.account(ALICE).alerts().getFirst().rising());
        assertFalse(exchange.account(ALICE).alerts().getLast().rising());
        notices(exchange);

        priceAt(exchange, "IRON", now + 50);
        assertEquals(List.of(), notices(exchange), "nothing until it's reached");
        priceAt(exchange, "IRON", now + 150);
        List<Notice> rose = notices(exchange);
        assertEquals(1, rose.size());
        assertEquals("price_alert_rose", rose.getFirst().key());
        assertEquals("IRON", rose.getFirst().args().getFirst());
        assertEquals(1, exchange.account(ALICE).alerts().size(), "the one that went off is gone");

        priceAt(exchange, "IRON", now + 150);
        assertEquals(List.of(), notices(exchange), "never twice");
        priceAt(exchange, "IRON", now - 100);
        assertEquals("price_alert_fell", notices(exchange).getFirst().key());
        assertEquals(List.of(), exchange.account(ALICE).alerts());
    }

    @Test
    void theHourItselfChecksAlertsAndMovesNoMoney() {
        Exchange exchange = exchange();
        long now = exchange.market().stock("CROP").midCents();
        assertEquals(Exchange.Result.OK, exchange.setAlert(ALICE, "CROP", Math.max(Market.MIN_CENTS, now / 100)));
        long balance = exchange.account(ALICE).balance();
        Market.Stock crop = exchange.market().stock("CROP");
        crop.logPrice = Math.log(Math.max(Market.MIN_CENTS, now / 200));
        crop.logFair = crop.logPrice;
        exchange.step(false);
        assertTrue(exchange.account(ALICE).takeNotices().stream().anyMatch(notice -> notice.key().equals("price_alert_fell")));
        assertEquals(balance, exchange.account(ALICE).balance());
    }

    @Test
    void refusesWhatCantBeAnAlert() {
        Exchange exchange = exchange();
        long now = exchange.market().stock("IRON").midCents();
        assertEquals(Exchange.Result.UNKNOWN_COMPANY, exchange.setAlert(ALICE, "NOPE", 100));
        assertEquals(Exchange.Result.BAD_PRICE, exchange.setAlert(ALICE, "IRON", 0));
        assertEquals(Exchange.Result.BAD_PRICE, exchange.setAlert(ALICE, "IRON", Market.MAX_CENTS + 1));
        assertEquals(Exchange.Result.ALERT_AT_PRICE, exchange.setAlert(ALICE, "IRON", now));
        for (int i = 1; i <= Account.MAX_ALERTS; i++) {
            assertEquals(Exchange.Result.OK, exchange.setAlert(ALICE, "IRON", now + i));
        }
        assertEquals(Exchange.Result.TOO_MANY_ALERTS, exchange.setAlert(ALICE, "IRON", now + 100));
        assertEquals(Exchange.Result.NO_SUCH_ALERT, exchange.clearAlert(ALICE, "IRON", now + 100));
        assertEquals(Exchange.Result.OK, exchange.clearAlert(ALICE, "IRON", now + 1));
        assertEquals(Account.MAX_ALERTS - 1, exchange.account(ALICE).alerts().size());
    }

    @Test
    void aSplitMovesTheAlertWithThePrice() {
        Account account = new Account();
        account.addAlert(new PriceAlert("PAGE", 5000, true));
        account.addAlert(new PriceAlert("CROP", 300, false));
        account.splitShares("PAGE", 1, Company.SPLIT_RATIO);
        assertEquals(new PriceAlert("PAGE", 1000, true), account.alerts().getFirst());
        assertEquals(new PriceAlert("CROP", 300, false), account.alerts().getLast(), "other stocks' alerts stay");
        account.splitShares("PAGE", -1, Company.SPLIT_RATIO);
        assertEquals(new PriceAlert("PAGE", 5000, true), account.alerts().getFirst());
    }

    @Test
    void starsAreKeptInOrderAndCapped() {
        Exchange exchange = exchange();
        assertEquals(Exchange.Result.OK, exchange.setFavourite(ALICE, "IRON", true));
        assertEquals(Exchange.Result.OK, exchange.setFavourite(ALICE, "CROP", true));
        assertEquals(Exchange.Result.OK, exchange.setFavourite(ALICE, "IRON", true));
        assertEquals(List.of("IRON", "CROP"), List.copyOf(exchange.account(ALICE).favourites()));
        assertEquals(Exchange.Result.UNKNOWN_COMPANY, exchange.setFavourite(ALICE, "NOPE", true));
        assertEquals(Exchange.Result.OK, exchange.setFavourite(ALICE, "IRON", false));
        assertEquals(Set.of("CROP"), exchange.account(ALICE).favourites());

        Account account = new Account();
        for (int i = 0; i < Account.MAX_FAVOURITES; i++) {
            assertTrue(account.setFavourite("T" + i, true));
        }
        assertFalse(account.setFavourite("ONE_MORE", true));
        assertTrue(account.setFavourite("T0", true), "starring one already starred is no more");
    }

    @Test
    void starsAndAlertsAreSavedAndOldSavesHaveNone() {
        Exchange exchange = exchange();
        long now = exchange.market().stock("IRON").midCents();
        exchange.setFavourite(ALICE, "IRON", true);
        exchange.setAlert(ALICE, "IRON", now + 10);
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(Set.of("IRON"), loaded.account(ALICE).favourites());
        assertEquals(List.of(new PriceAlert("IRON", now + 10, true)), loaded.account(ALICE).alerts());

        JsonObject account = json.getAsJsonObject("accounts").getAsJsonObject(ALICE.toString());
        account.remove("favourites");
        account.remove("price_alerts");
        Exchange old = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(Set.of(), old.account(ALICE).favourites());
        assertEquals(List.of(), old.account(ALICE).alerts());
    }

    @Test
    void aDelistedStockTakesItsStarAndAlertsWithIt() {
        Exchange exchange = exchange();
        long now = exchange.market().stock("PAGE").midCents();
        exchange.setFavourite(ALICE, "PAGE", true);
        exchange.setFavourite(ALICE, "IRON", true);
        exchange.setAlert(ALICE, "PAGE", now + 10);
        exchange.syncCompanies(TestCompanies.ALL.stream().filter(company -> !company.ticker().equals("PAGE")).toList(), true);
        assertEquals(Set.of("IRON"), exchange.account(ALICE).favourites());
        assertEquals(List.of(), exchange.account(ALICE).alerts());
    }
}
