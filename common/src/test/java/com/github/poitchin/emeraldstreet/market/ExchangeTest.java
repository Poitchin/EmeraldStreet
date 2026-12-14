package com.github.poitchin.emeraldstreet.market;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.endWeek;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.Random;
import java.util.UUID;

class ExchangeTest {
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);

    private static Exchange funded(long emeralds) {
        Exchange exchange = TestCompanies.exchange(1);
        exchange.deposit(ALICE, emeralds);
        exchange.deposit(BOB, emeralds);
        return exchange;
    }

    @Test
    void depositAndWithdrawMoveWholeEmeralds() {
        Exchange exchange = funded(10);
        assertEquals(1000, exchange.account(ALICE).balance());
        assertEquals(4, exchange.withdraw(ALICE, 4));
        assertEquals(6, exchange.withdraw(ALICE, 999), "cannot withdraw more than the balance");
        assertEquals(0, exchange.account(ALICE).balance());
        assertEquals(0, exchange.withdraw(ALICE, -5), "negative amounts must not credit the account");
    }

    @Test
    void fractionsOfAnEmeraldStayInTheAccount() {
        Exchange exchange = funded(10);
        exchange.account(ALICE).addBalance(-50);
        assertEquals(9, exchange.withdraw(ALICE, 10));
        assertEquals(50, exchange.account(ALICE).balance());
    }

    @Test
    void invalidOrdersChangeNothing() {
        Exchange exchange = funded(1);
        long mid = exchange.market().stock("PAGE").midCents();
        assertEquals(Exchange.Result.UNKNOWN_COMPANY, exchange.buy(ALICE, "NOPE", 1));
        assertEquals(Exchange.Result.BAD_QUANTITY, exchange.buy(ALICE, "PAGE", 0));
        assertEquals(Exchange.Result.BAD_QUANTITY, exchange.buy(ALICE, "PAGE", -1));
        assertEquals(Exchange.Result.BAD_QUANTITY, exchange.sell(ALICE, "PAGE", -1));
        assertEquals(Exchange.Result.BAD_QUANTITY, exchange.buy(ALICE, "PAGE", Long.MAX_VALUE));
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buy(ALICE, "PAGE", 1));
        assertEquals(Exchange.Result.INSUFFICIENT_SHARES, exchange.sell(ALICE, "PAGE", 1));
        assertEquals(100, exchange.account(ALICE).balance());
        assertEquals(mid, exchange.market().stock("PAGE").midCents());
    }

    @Test
    void immediateRoundTripAlwaysLoses() {
        for (long seed = 0; seed < 50; seed++) {
            Exchange exchange = TestCompanies.exchange(seed);
            exchange.deposit(ALICE, 1_000_000);
            for (int i = 0; i < (int) (seed * 7); i++) {
                exchange.market().step();
            }
            for (Company company : TestCompanies.ALL) {
                for (long shares : new long[] {1, 2, 3, 8, 64, 150}) {
                    if (Pricing.tooLarge(company, shares)) {
                        continue;
                    }
                    long before = exchange.account(ALICE).balance();
                    assertEquals(Exchange.Result.OK, exchange.buy(ALICE, company.ticker(), shares));
                    assertEquals(Exchange.Result.OK, exchange.sell(ALICE, company.ticker(), shares));
                    assertTrue(exchange.account(ALICE).balance() < before,
                            company.ticker() + " x" + shares + " round trip made money");
                }
            }
        }
    }

    /** Any orders that end with the same holdings must cost money, in whatever order and sizes they are placed. */
    @Test
    void noOrderSequenceThatReturnsToTheSameHoldingsMakesMoney() {
        Random random = new Random(7);
        for (int run = 0; run < 3000; run++) {
            Exchange exchange = TestCompanies.exchange(run);
            exchange.deposit(ALICE, 30_000_000);
            for (int i = random.nextInt(200); i > 0; i--) {
                exchange.market().step();
            }
            Company company = TestCompanies.ALL.get(random.nextInt(TestCompanies.ALL.size()));
            String ticker = company.ticker();
            long maxOrder = (long) company.depthShares();
            assertEquals(Exchange.Result.OK, exchange.buy(ALICE, ticker, 1 + random.nextLong(maxOrder)));
            long held = exchange.account(ALICE).shares(ticker);
            long before = exchange.account(ALICE).balance();

            for (int order = random.nextInt(1, 12); order > 0; order--) {
                long owned = exchange.account(ALICE).shares(ticker);
                if (random.nextBoolean() && owned > 0) {
                    assertEquals(Exchange.Result.OK, exchange.sell(ALICE, ticker, Math.min(owned, 1 + random.nextLong(maxOrder))));
                } else {
                    assertEquals(Exchange.Result.OK, exchange.buy(ALICE, ticker, 1 + random.nextLong(maxOrder)));
                }
            }
            long owned = exchange.account(ALICE).shares(ticker);
            while (owned != held) {
                long size = Math.min(Math.abs(owned - held), maxOrder);
                assertEquals(Exchange.Result.OK, owned > held ? exchange.sell(ALICE, ticker, size) : exchange.buy(ALICE, ticker, size));
                owned = exchange.account(ALICE).shares(ticker);
            }
            assertTrue(exchange.account(ALICE).balance() < before, "run " + run + " made money with no change in holdings");
        }
    }

    @Test
    void sellingThenBuyingBackLoses() {
        Exchange exchange = funded(1_000_000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 400));
        for (int cycle = 0; cycle < 20; cycle++) {
            long before = exchange.account(ALICE).balance();
            assertEquals(Exchange.Result.OK, exchange.sell(ALICE, "IRON", 400));
            assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 400));
            assertTrue(exchange.account(ALICE).balance() < before, "cycle " + cycle + " made money");
        }
    }

    @Test
    void anOrderThatWouldLeaveThePriceBoundsIsRefused() {
        Exchange exchange = TestCompanies.exchange(1);
        exchange.deposit(ALICE, 1_000_000);
        Market.Stock stock = exchange.market().stock("IRON");
        stock.move(Math.log(Market.MIN_CENTS) - stock.logPrice + 0.01);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 300));
        stock.move(Math.log(Market.MIN_CENTS) - stock.logPrice + 0.01);
        assertEquals(Exchange.Result.TOO_LARGE, exchange.sell(ALICE, "IRON", 300));
    }

    @Test
    void splittingAnOrderDoesNotBeatTheSlippage() {
        Exchange whole = funded(100_000);
        Exchange split = funded(100_000);
        assertEquals(Exchange.Result.OK, whole.buy(ALICE, "IRON", 200));
        for (int i = 0; i < 200; i++) {
            assertEquals(Exchange.Result.OK, split.buy(ALICE, "IRON", 1));
        }
        assertTrue(split.account(ALICE).balance() <= whole.account(ALICE).balance() * 1.01,
                "many small orders should not be meaningfully cheaper than one large one");
    }

    @Test
    void playersShareOnePriceAndMoveItForEachOther() {
        Exchange exchange = funded(100_000);
        long start = exchange.market().stock("IRON").midCents();
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 200));
        long afterAlice = exchange.market().stock("IRON").midCents();
        assertTrue(afterAlice > start, "buying should raise the price");

        long bobBefore = exchange.account(BOB).balance();
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, "IRON", 1));
        long bobPaid = bobBefore - exchange.account(BOB).balance();
        assertTrue(bobPaid >= afterAlice, "Bob must pay the price Alice moved, not the old one");

        assertEquals(0, exchange.account(BOB).shares("CROP"));
        assertEquals(200, exchange.account(ALICE).shares("IRON"));
        assertEquals(1, exchange.account(BOB).shares("IRON"), "accounts are separate");
    }

    @Test
    void pumpingForAFriendIsZeroSumAfterFees() {
        Exchange exchange = funded(100_000);
        long total = exchange.account(ALICE).balance() + exchange.account(BOB).balance();
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 100));
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, "IRON", 200));
        assertEquals(Exchange.Result.OK, exchange.sell(ALICE, "IRON", 100));
        assertEquals(Exchange.Result.OK, exchange.sell(BOB, "IRON", 200));
        long after = exchange.account(ALICE).balance() + exchange.account(BOB).balance();
        assertTrue(after < total, "colluding accounts must lose emeralds overall");
    }

    @Test
    void costBasisAndRealizedProfitAddUp() {
        Exchange exchange = funded(1000);
        long start = exchange.account(ALICE).balance();
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 10));
        long paid = start - exchange.account(ALICE).balance();
        assertEquals(paid, exchange.account(ALICE).cost("IRON"));

        assertEquals(Exchange.Result.OK, exchange.sell(ALICE, "IRON", 4));
        long costLeft = exchange.account(ALICE).cost("IRON");
        assertEquals(paid * 6 / 10, costLeft, 1, "selling 4 of 10 keeps 6/10 of the cost");
        assertTrue(exchange.account(ALICE).realized() < 0, "an immediate sale loses the fees");

        assertEquals(Exchange.Result.OK, exchange.sell(ALICE, "IRON", 6));
        assertEquals(0, exchange.account(ALICE).cost("IRON"));
        assertEquals(exchange.account(ALICE).balance() - start, exchange.account(ALICE).realized(),
                "when flat, realized profit is exactly how much the balance changed");
    }

    @Test
    void dailyPricesAreRecordedOncePerDay() {
        Exchange exchange = TestCompanies.exchange(3);
        for (int i = 0; i < Market.STEPS_PER_DAY * 3; i++) {
            exchange.market().step();
        }
        assertEquals(4, exchange.market().stock("CROP").daily().size(), "the starting price plus three closes");
        for (int i = 0; i < Market.STEPS_PER_DAY * 100; i++) {
            exchange.market().step();
        }
        assertEquals(Market.DAILY_LENGTH, exchange.market().stock("CROP").daily().size());
        assertEquals(Market.HISTORY_LENGTH, exchange.market().stock("CROP").history().size());
    }

    @Test
    void olderSavesWithMissingFieldsStillLoad() {
        Exchange exchange = funded(1000);
        exchange.buy(ALICE, "CROP", 10);
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        JsonObject account = json.getAsJsonObject("accounts").getAsJsonObject(ALICE.toString());
        account.remove("cost");
        account.remove("realized");
        json.getAsJsonObject("market").getAsJsonArray("stocks").forEach(stock -> stock.getAsJsonObject().remove("daily"));

        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        long mid = loaded.market().stock("CROP").midCents();
        assertEquals(10, loaded.account(ALICE).shares("CROP"));
        assertEquals(10 * mid, loaded.account(ALICE).cost("CROP"), "old holdings are assumed bought at today's price");
        assertEquals(0, loaded.account(ALICE).realized());
        assertEquals(0, loaded.account(BOB).cost("CROP"));
    }

    @Test
    void realEventsMovePricePartWayAndTheRestArrivesLater() {
        Market market = TestCompanies.market(11);
        Market.Stock deep = market.stock("DEEP");
        double price = deep.logPrice;
        double fair = deep.logFair;
        assertEquals("deep_cavein", market.trigger("deep_cavein").id());
        assertEquals(fair - 0.21, deep.logFair, 1e-9);
        assertEquals(price - 0.21 * Market.IMMEDIATE_SHARE, deep.logPrice, 1e-9);
        assertEquals(market.stock("IRON").company().startCents(), market.stock("IRON").midCents(), "other companies are unaffected");
        assertEquals(null, market.trigger("no_such_event"));
    }

    @Test
    void marketWideEventsAreScaledByBeta() {
        Market market = TestCompanies.market(11);
        double crop = market.stock("CROP").logPrice;
        double endr = market.stock("ENDR").logPrice;
        market.trigger("market_raid");
        assertEquals(Market.IMMEDIATE_SHARE * -0.06 * 0.5, market.stock("CROP").logPrice - crop, 1e-9);
        assertEquals(Market.IMMEDIATE_SHARE * -0.06 * 2.0, market.stock("ENDR").logPrice - endr, 1e-9);
    }

    @Test
    void newsArrivesRegularlyAndKeepsToItsLimit() {
        Market market = TestCompanies.market(5);
        int headlines = 0;
        for (int i = 0; i < Market.STEPS_PER_DAY * 30; i++) {
            headlines += market.step().size();
        }
        assertTrue(headlines >= 30 && headlines <= 110, "about two headlines a day, got " + headlines);
        assertEquals(Market.NEWS_LENGTH, market.news().size());
    }

    @Test
    void bullAndBearMarketsGetAnnounced() {
        Market market = TestCompanies.market(5);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < Market.STEPS_PER_DAY * 400; i++) {
            market.step().forEach(news -> seen.add(news.id()));
        }
        assertTrue(seen.containsAll(List.of("regime_bull", "regime_bear", "regime_neutral")), seen.toString());
        for (MarketEvent event : TestCompanies.EVENTS) {
            assertTrue(seen.contains(event.id()), event.id() + " should come up eventually");
        }
    }

    /** A restart mustn't forget what a company is used to, or every restart would give a farmed company its lift again. */
    @Test
    void theUsualActivitySurvivesASave() {
        Exchange exchange = TestCompanies.exchange(9);
        for (int i = 0; i < 3 * Market.STEPS_PER_DAY; i++) {
            exchange.market().addActivity("CROP", 1e6);
            exchange.step(false);
        }
        JsonElement json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        for (int i = 0; i < Market.STEPS_PER_DAY; i++) {
            exchange.market().addActivity("CROP", 1e6);
            loaded.market().addActivity("CROP", 1e6);
            exchange.step(false);
            loaded.step(false);
        }
        assertEquals(exchange.market().stock("CROP").logFair, loaded.market().stock("CROP").logFair, 1e-12);
        assertEquals(exchange.market().stock("CROP").heldActivity, loaded.market().stock("CROP").heldActivity, 1e-12, "and what's held for the report");
        assertTrue(loaded.market().stock("CROP").heldActivity > 0);
    }

    /** A report books the activity held since the last one into fair value, so a busy week shows as a better report. */
    @Test
    void aReportBooksTheActivityHeldSinceTheLast() {
        Exchange busy = TestCompanies.exchange(9);
        Exchange quiet = TestCompanies.exchange(9);
        for (int i = 0; i < 2 * Market.STEPS_PER_DAY; i++) {
            busy.market().addActivity("CROP", 1e12);
            busy.step(false);
            quiet.step(false);
        }
        Market.Stock stock = busy.market().stock("CROP");
        double held = stock.heldActivity;
        assertTrue(held > 0.01);
        double fair = stock.logFair;
        double gap = fair + held - stock.logPrice;
        busy.market().reportNow("CROP");
        assertEquals(fair + held, stock.logFair, 1e-12);
        assertEquals(0, stock.heldActivity);
        quiet.market().reportNow("CROP");
        assertEquals(quiet.market().stock("CROP").logFair + held, stock.logFair, 1e-9, "the quiet world's report books nothing");
        assertTrue(gap > 0);
    }

    @Test
    void activityBoostIsCappedHoweverMuchPlayersGrind() {
        Company crop = TestCompanies.ALL.getFirst();
        assertEquals(Market.MAX_ACTIVITY_BOOST / 2, Market.activityBoost(crop, crop.activityTarget()), 1e-12);
        assertTrue(Market.activityBoost(crop, 1e12) <= Market.MAX_ACTIVITY_BOOST);
        assertEquals(0, Market.activityBoost(crop, 0));

        Market busy = TestCompanies.market(9);
        Market quiet = TestCompanies.market(9);
        for (int i = 0; i < Market.STEPS_PER_DAY; i++) {
            busy.addActivity("CROP", 1e12);
            busy.step();
            quiet.step();
        }
        assertEquals(quiet.stock("CROP").logFair, busy.stock("CROP").logFair, 1e-12, "activity waits for the report");
        double gain = busy.stock("CROP").heldActivity - quiet.stock("CROP").heldActivity;
        // Each hour's boost is measured against the usual boost, which catches up by 1/ACTIVITY_MEMORY an hour.
        double expected = Market.MAX_ACTIVITY_BOOST * Market.ACTIVITY_MEMORY
                * (1 - Math.pow(1 - 1 / Market.ACTIVITY_MEMORY, Market.STEPS_PER_DAY));
        assertEquals(expected, gain, 1e-6);
        assertTrue(gain < Market.STEPS_PER_DAY * Market.MAX_ACTIVITY_BOOST, "the boost already fades on the first day");
        assertEquals(quiet.stock("IRON").logFair, busy.stock("IRON").logFair, 1e-12, "only the company players helped");
        assertTrue(busy.news().stream().anyMatch(news -> news.id().equals("activity_crop")));
    }

    @Test
    void marketStateAndNewsSurviveASave() {
        Market market = TestCompanies.market(5);
        for (int i = 0; i < Market.STEPS_PER_DAY * 60; i++) {
            market.step();
        }
        JsonElement json = Market.CODEC.encodeStart(JsonOps.INSTANCE, market).getOrThrow();
        Market loaded = TestCompanies.synced(Market.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(market.news(), loaded.news());
        for (int i = 0; i < Market.STEPS_PER_DAY * 60; i++) {
            assertEquals(market.step(), loaded.step(), "a reloaded market carries on exactly the same");
        }
        assertEquals(market.stock("ENDR").midCents(), loaded.stock("ENDR").midCents());
    }

    @Test
    void worldsFromBeforeTheLivingMarketLoadAndGainTheNewCompanies() {
        Market market = TestCompanies.market(5);
        JsonObject json = Market.CODEC.encodeStart(JsonOps.INSTANCE, market).getOrThrow().getAsJsonObject();
        json.remove("regime");
        json.remove("regime_until");
        json.remove("regime_news_at");
        json.remove("news");
        JsonArray stocks = new JsonArray();
        for (JsonElement stock : json.getAsJsonArray("stocks")) {
            if (List.of("CROP", "IRON", "PAGE").contains(stock.getAsJsonObject().get("ticker").getAsString())) {
                stocks.add(stock);
            }
        }
        json.add("stocks", stocks);
        Market loaded = TestCompanies.synced(Market.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(TestCompanies.ALL.size(), StreamSupport.stream(loaded.stocks().spliterator(), false).count());
        assertEquals(6000, loaded.stock("ENDR").midCents());
        loaded.step();
    }

    @Test
    void everyHeadlineAndCompanyHasText() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (MarketEvent event : TestCompanies.EVENTS) {
            assertTrue(lang.has("emeraldstreet.news." + event.id()), event.id());
        }
        for (Company company : TestCompanies.ALL) {
            assertTrue(lang.has(company.name()), company.name());
            assertTrue(lang.has("emeraldstreet.news.activity_" + company.ticker().toLowerCase(Locale.ROOT)), company.ticker());
        }
        for (String regime : List.of("bull", "bear", "neutral")) {
            assertTrue(lang.has("emeraldstreet.news.regime_" + regime), regime);
        }
    }

    @Test
    void shortingEarnsWhenThePriceFallsAndLosesWhenItRises() {
        Exchange exchange = funded(100);
        long start = exchange.account(ALICE).balance();
        assertEquals(Exchange.Result.OK, exchange.sellShort(ALICE, "IRON", 2));
        assertEquals(-2, exchange.account(ALICE).shares("IRON"));
        assertTrue(exchange.account(ALICE).cost("IRON") < 0, "a short's cost is minus what it was sold for");
        exchange.market().stock("IRON").move(-0.5);
        assertEquals(Exchange.Result.COVER_FIRST, exchange.buy(ALICE, "IRON", 3));
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 1));
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 1));
        assertEquals(0, exchange.account(ALICE).shares("IRON"));
        assertEquals(0, exchange.account(ALICE).cost("IRON"));
        long profit = exchange.account(ALICE).balance() - start;
        assertTrue(profit > 0, "the price fell, so the short should earn");
        assertEquals(profit, exchange.account(ALICE).realized());

        assertEquals(Exchange.Result.OK, exchange.sellShort(BOB, "PAGE", 2));
        exchange.market().stock("PAGE").move(0.5);
        long held = exchange.account(BOB).shares("PAGE");
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, "PAGE", -held));
        assertTrue(exchange.account(BOB).realized() < 0, "the price rose, so the short should lose");
    }

    @Test
    void shortsNeedMarginAndCantBeMixedWithHoldings() {
        Exchange exchange = funded(5);
        assertEquals(Exchange.Result.MARGIN_REQUIRED, exchange.sellShort(ALICE, "PAGE", 2), "needs half its value behind it");
        assertEquals(0, exchange.account(ALICE).shares("PAGE"), "a refused order leaves nothing behind");
        assertEquals(500, exchange.account(ALICE).balance());
        assertEquals(2500, exchange.market().stock("PAGE").midCents(), "and doesn't move the price");
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 1));
        assertEquals(Exchange.Result.LONG_FIRST, exchange.sellShort(ALICE, "CROP", 1));
    }

    @Test
    void anOrdinaryBuyNeverBorrows() {
        Exchange exchange = funded(10);
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buy(ALICE, "IRON", 2));
        assertEquals(Exchange.Result.OK, exchange.marginBuy(ALICE, "IRON", 1));
        assertEquals(Exchange.Result.OK, exchange.marginBuy(ALICE, "CROP", 1));
        assertTrue(exchange.account(ALICE).balance() < 0, "that took a loan");
        assertEquals(Exchange.Result.MARGIN_REQUIRED, exchange.marginBuy(ALICE, "IRON", 1), "but only up to half");
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buy(ALICE, "CROP", 1), "and cash orders stay cash orders");
        assertEquals(0, exchange.withdraw(ALICE, 5), "there's nothing to withdraw from a negative balance");
    }

    @Test
    void borrowingIsCappedHoweverMuchMoneyBacksIt() {
        Exchange exchange = funded(100_000);
        assertEquals(Exchange.Result.OK, exchange.sellShort(ALICE, "CROP", 100));
        assertEquals(Exchange.Result.BORROW_LIMIT, exchange.sellShort(ALICE, "CROP", 100));
    }

    @Test
    void depositsPayOffALoanFirst() {
        Exchange exchange = funded(10);
        assertEquals(Exchange.Result.OK, exchange.marginBuy(ALICE, "IRON", 1));
        long loan = exchange.account(ALICE).balance();
        assertTrue(loan < 0);
        exchange.deposit(ALICE, 2);
        assertEquals(loan + 200, exchange.account(ALICE).balance());
        assertEquals(0, exchange.withdraw(ALICE, 1));
    }

    /** With no market movement, trading and borrowing can never get more emeralds out than went in. */
    @Test
    void noSequenceOfOrdersCanWithdrawMoreThanWasDeposited() {
        Random random = new Random(99);
        for (int run = 0; run < 3000; run++) {
            Exchange exchange = TestCompanies.exchange(run);
            long deposited = 50 + random.nextInt(2000);
            exchange.deposit(ALICE, deposited);
            long withdrawn = 0;
            for (int order = random.nextInt(1, 30); order > 0; order--) {
                Company company = TestCompanies.ALL.get(random.nextInt(TestCompanies.ALL.size()));
                String ticker = company.ticker();
                long shares = 1 + random.nextLong((long) company.depthShares());
                long held = exchange.account(ALICE).shares(ticker);
                switch (random.nextInt(5)) {
                    case 0 -> exchange.buy(ALICE, ticker, shares);
                    case 1 -> exchange.marginBuy(ALICE, ticker, shares);
                    case 2 -> exchange.sellShort(ALICE, ticker, shares);
                    case 3 -> exchange.sell(ALICE, ticker, Math.max(1, Math.min(shares, held)));
                    default -> withdrawn += exchange.withdraw(ALICE, 1 + random.nextLong(deposited));
                }
            }
            for (Company company : TestCompanies.ALL) {
                closeAll(exchange, ALICE, company);
            }
            withdrawn += exchange.withdraw(ALICE, Long.MAX_VALUE / 2);
            assertTrue(withdrawn <= deposited, "run " + run + " took out " + withdrawn + " from " + deposited);
        }
    }

    private static void closeAll(Exchange exchange, UUID player, Company company) {
        String ticker = company.ticker();
        long held;
        while ((held = exchange.account(player).shares(ticker)) != 0) {
            long size = Math.min(Math.abs(held), (long) company.depthShares());
            assertEquals(Exchange.Result.OK, held > 0 ? exchange.sell(player, ticker, size) : exchange.buy(player, ticker, size));
        }
    }

    /**
     * The attack margin invites: one account borrows and is left holding the bad end of a trade, while a friend's account
     * trades the other way and keeps the winnings. If the borrower can end up owing more than it has, and simply never
     * deposits again, the difference is printed money. It's tried in both directions, with friends of every size.
     */
    @Test
    void aFriendCantCollectWhatABorrowerNeverRepays() {
        long worstDebt = 0;
        for (Company company : TestCompanies.ALL) {
            for (long stake : new long[] {50, 200, 500, 2000, 10_000}) {
                for (long friendStake : new long[] {50, 500, 5000, 50_000}) {
                    worstDebt = Math.max(worstDebt, Math.max(pumpAndDump(company, stake, friendStake), bearRaid(company, stake, friendStake)));
                }
            }
        }
        System.out.println("    worst debt a borrower was left with: " + Money.format(worstDebt));
    }

    /**
     * The same attack after the borrower has raised its limit, which grows with every fee it pays, by churning round trips with the
     * friend on the other side of each, so the friend keeps what the borrower's spread gives up. Every emerald of extra credit has
     * cost one in fees by then, which must be more than the debt the extra credit can leave behind.
     */
    @Test
    void aFriendCantCollectWhatABorrowerNeverRepaysEvenAfterChurningFeesForAHigherLimit() {
        long worstDebt = 0;
        long highestLimit = 0;
        for (Company company : TestCompanies.ALL) {
            for (long stake : new long[] {200, 2000}) {
                for (long friendStake : new long[] {500, 50_000}) {
                    for (long churned : new long[] {2000, 20_000}) {
                        long[] pump = churned(company, stake, friendStake, churned, true);
                        long[] raid = churned(company, stake, friendStake, churned, false);
                        worstDebt = Math.max(worstDebt, Math.max(pump[0], raid[0]));
                        highestLimit = Math.max(highestLimit, Math.max(pump[1], raid[1]));
                    }
                }
            }
        }
        System.out.println("    after churning, worst debt a borrower was left with: " + Money.format(worstDebt) + ", highest limit "
                + Money.format(highestLimit));
        assertTrue(highestLimit > 10_000 * Money.CENTS_PER_EMERALD, "churning should have raised the limit");
    }

    /** Returns the debt the borrower is left with and the limit it reached. */
    private static long[] churned(Company company, long stake, long friendStake, long churned, boolean pump) {
        String ticker = company.ticker();
        Exchange exchange = TestCompanies.exchange(3);
        exchange.deposit(ALICE, stake + churned);
        exchange.deposit(BOB, friendStake);
        long block = Math.min(Exchange.MAX_ORDER_SHARES, Math.max(1, (long) (company.depthShares() / 4)));
        long floor = stake * Money.CENTS_PER_EMERALD;
        while (exchange.account(ALICE).balance() > floor) {
            long before = exchange.account(ALICE).balance();
            long shares = block;
            while (shares > 1 && exchange.buy(ALICE, ticker, shares) != Exchange.Result.OK) {
                shares /= 2;
            }
            if (exchange.account(ALICE).shares(ticker) == 0) {
                break;
            }
            // The friend shorts at the top and covers at the bottom, taking back what the borrower's spread gives up.
            long shorted = exchange.sellShort(BOB, ticker, shares) == Exchange.Result.OK ? shares : 0;
            assertEquals(Exchange.Result.OK, exchange.sell(ALICE, ticker, shares));
            if (shorted > 0) {
                assertEquals(Exchange.Result.OK, exchange.buy(BOB, ticker, shorted));
            }
            if (exchange.account(ALICE).balance() >= before) {
                break;
            }
        }
        long limit = Exchange.borrowLimit(exchange.account(ALICE));
        if (pump) {
            pumpAndDump(exchange, company);
        } else {
            bearRaid(exchange, company);
        }
        return new long[] {checkPair(exchange, company, stake + churned, friendStake), limit};
    }

    /** The friend buys, the borrower buys on margin above it, and the friend sells. */
    private static long pumpAndDump(Company company, long stake, long friendStake) {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.deposit(ALICE, stake);
        exchange.deposit(BOB, friendStake);
        pumpAndDump(exchange, company);
        return checkPair(exchange, company, stake, friendStake);
    }

    private static void pumpAndDump(Exchange exchange, Company company) {
        String ticker = company.ticker();
        long friendShares = 0;
        while (friendShares < company.depthShares() && exchange.buy(BOB, ticker, 1) == Exchange.Result.OK) {
            friendShares++;
        }
        while (exchange.marginBuy(ALICE, ticker, 1) == Exchange.Result.OK) {
        }
        for (long i = 0; i < friendShares; i++) {
            assertEquals(Exchange.Result.OK, exchange.sell(BOB, ticker, 1));
        }
    }

    /** The friend shorts, the borrower shorts below it, and the friend covers. */
    private static long bearRaid(Company company, long stake, long friendStake) {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.deposit(ALICE, stake);
        exchange.deposit(BOB, friendStake);
        bearRaid(exchange, company);
        return checkPair(exchange, company, stake, friendStake);
    }

    private static void bearRaid(Exchange exchange, Company company) {
        String ticker = company.ticker();
        long friendShares = 0;
        while (friendShares < company.depthShares() && exchange.sellShort(BOB, ticker, 1) == Exchange.Result.OK) {
            friendShares++;
        }
        while (exchange.sellShort(ALICE, ticker, 1) == Exchange.Result.OK) {
        }
        for (long i = 0; i < friendShares; i++) {
            assertEquals(Exchange.Result.OK, exchange.buy(BOB, ticker, 1));
        }
    }

    /** Returns how much the borrower is left owing, after checking that the pair lost money overall. */
    private static long checkPair(Exchange exchange, Company company, long stake, long friendStake) {
        long friend = exchange.account(BOB).balance();
        long borrower = exchange.margin(ALICE).value();
        long putIn = (stake + friendStake) * Money.CENTS_PER_EMERALD;
        assertTrue(friend + Math.max(0, borrower) < putIn, company.ticker() + " stake " + stake + " with a friend of " + friendStake
                + " turned " + putIn + " into " + friend + " and left the borrower with " + borrower);
        return Math.max(0, -borrower);
    }

    @Test
    void fallingPricesForceAMarginCallWhichClosesPositions() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.OK, exchange.marginBuy(ALICE, "IRON", 15));
        assertTrue(exchange.account(ALICE).balance() < 0);
        exchange.market().stock("IRON").logPrice -= 0.65;
        exchange.market().stock("IRON").logFair -= 0.65;
        exchange.step(false);
        assertEquals(15, exchange.account(ALICE).shares("IRON"), "no forced sale while the market is closed");
        assertTrue(exchange.account(ALICE).takeNotices().stream().anyMatch(notice -> notice.key().equals("margin_warning")));

        exchange.step(true);
        assertTrue(exchange.account(ALICE).shares("IRON") < 15, "the exchange sells at the open");
        assertTrue(exchange.account(ALICE).takeNotices().stream().anyMatch(notice -> notice.key().equals("margin_call")));
        assertEquals(0, exchange.account(BOB).takeNotices().size(), "nothing happens to accounts without debt");
    }

    @Test
    void aCrashCanLeaveDebtThatDepositsMustClear() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.OK, exchange.marginBuy(ALICE, "IRON", 15));
        exchange.market().stock("IRON").logPrice -= 3;
        exchange.market().stock("IRON").logFair -= 3;
        exchange.step(true);
        assertEquals(0, exchange.account(ALICE).shares("IRON"));
        long debt = exchange.account(ALICE).balance();
        assertTrue(debt < 0, "the shares didn't cover the loan");
        assertEquals(0, exchange.withdraw(ALICE, 1));
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buy(ALICE, "CROP", 1));
        exchange.deposit(ALICE, 100);
        assertEquals(debt + 10_000, exchange.account(ALICE).balance());
    }

    @Test
    void cashOnlyAccountsNeverGetMarginCalled() {
        Exchange exchange = funded(100_000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 1200));
        exchange.market().stock("CROP").logPrice -= 3;
        exchange.market().stock("CROP").logFair -= 3;
        exchange.step(true);
        assertEquals(1200, exchange.account(ALICE).shares("CROP"));
    }

    @Test
    void shortProfitsCantBeWithdrawnBeyondTheMarginBehindThem() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.OK, exchange.sellShort(ALICE, "IRON", 2));
        long withdrawn = exchange.withdraw(ALICE, 1000);
        assertTrue(withdrawn < 100, "took " + withdrawn);
        Exchange.Margin margin = exchange.margin(ALICE);
        assertTrue(margin.value() >= Exchange.INITIAL_MARGIN * margin.exposure(), "still enough behind the short");
    }

    /** The Bank shows what's free to withdraw: it's what a withdrawal takes, to the whole emerald, with nothing held and with a short. */
    @Test
    void freeToWithdrawIsWhatAWithdrawalTakes() {
        Exchange plain = funded(100);
        assertEquals(100 * Money.CENTS_PER_EMERALD, plain.freeToWithdraw(ALICE));
        Exchange shorting = funded(100);
        assertEquals(Exchange.Result.OK, shorting.sellShort(ALICE, "IRON", 2));
        long free = shorting.freeToWithdraw(ALICE);
        assertTrue(free < shorting.account(ALICE).balance(), "what's behind the short is held back");
        assertEquals(free / Money.CENTS_PER_EMERALD, shorting.withdraw(ALICE, 1000));
        assertTrue(shorting.freeToWithdraw(ALICE) < Money.CENTS_PER_EMERALD, "nothing whole is left to take");
    }

    @Test
    void limitAndStopOrdersFillOnlyWhenOpenAndTriggered() {
        Exchange exchange = funded(1000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 10));
        long iron = exchange.market().stock("IRON").midCents();
        assertEquals(Exchange.Result.OK, exchange.placeOrder(ALICE, PendingOrder.Type.STOP_SELL, "IRON", 4, iron / 2));
        assertEquals(Exchange.Result.OK, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "CROP", 2, 5));
        assertEquals(Exchange.Result.OK, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_SELL, "IRON", 1, iron * 2));
        exchange.step(true);
        assertEquals(10, exchange.account(ALICE).shares("IRON"), "nothing triggered yet");
        assertEquals(3, exchange.account(ALICE).orders().size());

        exchange.market().stock("IRON").logPrice -= 2;
        exchange.market().stock("IRON").logFair -= 2;
        exchange.step(false);
        assertEquals(10, exchange.account(ALICE).shares("IRON"), "orders wait for the market to open");
        exchange.step(true);
        assertEquals(6, exchange.account(ALICE).shares("IRON"), "the stop-loss fired");
        assertEquals(2, exchange.account(ALICE).orders().size());
        assertTrue(exchange.account(ALICE).takeNotices().stream().anyMatch(notice -> notice.key().equals("stop_sell_filled")));

        exchange.market().stock("IRON").logPrice += 4;
        exchange.market().stock("IRON").logFair += 4;
        exchange.step(true);
        assertEquals(5, exchange.account(ALICE).shares("IRON"), "the limit sell fired");

        long order = exchange.account(ALICE).orders().getFirst().id();
        assertEquals(Exchange.Result.OK, exchange.cancelOrder(ALICE, order));
        assertEquals(Exchange.Result.NO_SUCH_ORDER, exchange.cancelOrder(ALICE, order));
        assertEquals(Exchange.Result.NO_SUCH_ORDER, exchange.cancelOrder(BOB, 12345));
    }

    @Test
    void ordersRejectBadRequestsAndAreLimited() {
        Exchange exchange = funded(10);
        assertEquals(Exchange.Result.UNKNOWN_COMPANY, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "NOPE", 1, 100));
        assertEquals(Exchange.Result.BAD_QUANTITY, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "CROP", -1, 100));
        assertEquals(Exchange.Result.BAD_PRICE, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "CROP", 1, 0));
        assertEquals(Exchange.Result.BAD_PRICE, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "CROP", 1, Long.MAX_VALUE));
        assertEquals(Exchange.Result.INSUFFICIENT_SHARES, exchange.placeOrder(ALICE, PendingOrder.Type.STOP_SELL, "CROP", 1, 100));
        assertEquals(Exchange.Result.INSUFFICIENT_SHARES, exchange.placeOrder(ALICE, PendingOrder.Type.STOP_COVER, "CROP", 1, 100));
        for (int i = 0; i < Exchange.MAX_ORDERS; i++) {
            assertEquals(Exchange.Result.OK, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "CROP", 1, 1));
        }
        assertEquals(Exchange.Result.TOO_MANY_ORDERS, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "CROP", 1, 1));
    }

    @Test
    void anOrderThatCantBePaidForIsCancelledWithANotice() {
        Exchange exchange = funded(1);
        assertEquals(Exchange.Result.OK, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "PAGE", 50, 10_000_000));
        exchange.step(true);
        assertEquals(0, exchange.account(ALICE).shares("PAGE"));
        assertEquals(0, exchange.account(ALICE).orders().size());
        assertTrue(exchange.account(ALICE).takeNotices().stream().anyMatch(notice -> notice.key().equals("order_failed")));
    }

    @Test
    void dividendsArePaidWeeklyAndShortsPayThem() {
        Exchange exchange = funded(1000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 10));
        assertEquals(Exchange.Result.OK, exchange.sellShort(BOB, "CROP", 10));
        long alice = exchange.account(ALICE).realized();
        for (int i = 0; i < Exchange.DIVIDEND_INTERVAL - 1; i++) {
            exchange.step(false);
        }
        assertEquals(alice, exchange.account(ALICE).realized(), "not until the week is over");
        List<News> news = exchange.step(false);
        assertTrue(news.stream().anyMatch(item -> item.id().equals("dividends")));
        assertTrue(exchange.account(ALICE).realized() > alice, "holders get paid");
        assertTrue(exchange.account(ALICE).takeNotices().stream().anyMatch(notice -> notice.key().equals("dividends_received")));
        assertTrue(exchange.account(BOB).takeNotices().stream().anyMatch(notice -> notice.key().equals("dividends_owed")));
    }

    /** Buying the day before a dividend and selling the day after must cost more than the dividend brings. */
    @Test
    void dividendsCantBeCapturedForFree() {
        for (Company company : TestCompanies.ALL) {
            Exchange exchange = TestCompanies.exchange(21);
            exchange.deposit(ALICE, 100_000);
            for (int i = 0; i < Exchange.DIVIDEND_INTERVAL - 1; i++) {
                exchange.market().step();
            }
            long before = exchange.account(ALICE).balance();
            double price = exchange.market().stock(company.ticker()).logPrice;
            assertEquals(Exchange.Result.OK, exchange.buy(ALICE, company.ticker(), 10));
            exchange.step(false);
            exchange.market().stock(company.ticker()).logPrice = price + Pricing.impact(company, 10);
            assertEquals(Exchange.Result.OK, exchange.sell(ALICE, company.ticker(), 10));
            assertTrue(exchange.account(ALICE).balance() < before, company.ticker() + " paid for the round trip");
        }
    }

    @Test
    void loansChargeInterestDaily() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.OK, exchange.marginBuy(ALICE, "IRON", 14));
        long balance = exchange.account(ALICE).balance();
        assertTrue(balance < 0);
        for (int i = 0; i < Market.STEPS_PER_DAY; i++) {
            exchange.step(false);
        }
        assertTrue(exchange.account(ALICE).balance() < balance, "the debt grew");
    }

    /**
     * A margin call can't sell anything for a debt with no shares behind it, so interest on it compounded forever and in about 29
     * game years wrapped past the limit of a long into a balance that could be withdrawn.
     */
    @Test
    void aDebtWithNoSharesLeftStopsGrowing() {
        Exchange exchange = funded(0);
        exchange.account(ALICE).addBalance(-5808_18);
        for (int i = 0; i < 30 * Market.STEPS_PER_DAY; i++) {
            exchange.step(i % Market.STEPS_PER_DAY < Market.STEPS_PER_DAY / 2);
        }
        assertEquals(-5808_18, exchange.account(ALICE).balance(), "the debt stays as it was until a deposit repays it");
        assertEquals(0, exchange.withdraw(ALICE, 1));
        exchange.deposit(ALICE, 6000);
        assertEquals(6000_00 - 5808_18, exchange.account(ALICE).balance());
    }

    @Test
    void aBalanceThatWouldOverflowFailsInsteadOfWrapping() {
        Account account = TestCompanies.exchange(1).account(ALICE);
        account.addBalance(-Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> account.addBalance(-2));
        assertThrows(ArithmeticException.class, () -> account.addIncome(-2));
        assertEquals(-Long.MAX_VALUE, account.balance(), "a refused change leaves the balance alone");
    }

    @Test
    void shortsOrdersAndNoticesSurviveASave() {
        Exchange exchange = funded(1000);
        assertEquals(Exchange.Result.OK, exchange.sellShort(ALICE, "IRON", 3));
        assertEquals(Exchange.Result.OK, exchange.placeOrder(ALICE, PendingOrder.Type.STOP_COVER, "IRON", 3, 99_999));
        exchange.account(ALICE).addNotice("margin_warning");
        JsonElement json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(-3, loaded.account(ALICE).shares("IRON"));
        assertEquals(exchange.account(ALICE).cost("IRON"), loaded.account(ALICE).cost("IRON"));
        assertEquals(exchange.account(ALICE).orders(), loaded.account(ALICE).orders());
        assertEquals(1, loaded.account(ALICE).takeNotices().size());
        assertEquals(Exchange.Result.OK, loaded.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "CROP", 1, 1));
        long ids = loaded.account(ALICE).orders().stream().mapToLong(PendingOrder::id).distinct().count();
        assertEquals(2, ids, "new orders don't reuse an id");
    }

    @Test
    void everyStatusAndNoticeHasText() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (Exchange.Result result : Exchange.Result.values()) {
            assertTrue(lang.has("emeraldstreet.status." + result.name().toLowerCase(Locale.ROOT)), result.name());
        }
        for (PendingOrder.Type type : PendingOrder.Type.values()) {
            assertTrue(lang.has("emeraldstreet.notice." + type.id() + "_filled"), type.id());
            assertTrue(lang.has("emeraldstreet.terminal." + type.id()), type.id());
        }
        assertTrue(lang.has("emeraldstreet.news.dividends"));
        assertTrue(lang.has("emeraldstreet.news.delisted"));
        for (Rankings.Board board : funded(1).rankings().boards()) {
            assertTrue(lang.has("emeraldstreet.rankings." + board.id()), board.id());
            assertTrue(lang.has("emeraldstreet.rankings." + board.id() + ".blurb"), board.id());
        }
        assertTrue(lang.has("emeraldstreet.news.split"));
        assertTrue(lang.has("emeraldstreet.news.reverse_split"));
        assertTrue(lang.has("emeraldstreet.news.distressed"));
        assertTrue(lang.has("emeraldstreet.news.bankrupt"));
        assertTrue(lang.has("emeraldstreet.news.relisted"));
        for (String key : List.of("delisted_paid", "delisted_owed", "order_delisted", "bankrupt_paid", "bankrupt_owed", "order_bankrupt",
                "order_split", "split", "reverse_split", "split_fraction_paid", "split_fraction_owed", "price_alert_rose", "price_alert_fell")) {
            assertTrue(lang.has("emeraldstreet.notice." + key), key);
        }
    }

    /** Moving these out of the code mustn't have changed the game, and changing them must be on purpose. */
    @Test
    void theCompanyFilesMatchWhatTheGameShippedWith() {
        Map<String, double[]> expected = new LinkedHashMap<>();
        expected.put("CROP", new double[] {400, 0.005, 0.5, 32, 0.007});
        expected.put("WOOL", new double[] {800, 0.006, 0.7, 16, 0.0055});
        expected.put("IRON", new double[] {1200, 0.0075, 1.0, 16, 0.005});
        expected.put("PAGE", new double[] {2500, 0.020, 0.8, 8, 0.0035});
        expected.put("DEEP", new double[] {3000, 0.020, 1.4, 64, 0.00225});
        expected.put("BAKE", new double[] {500, 0.005, 0.3, 16, 0.00325});
        expected.put("FISH", new double[] {600, 0.0055, 0.4, 16, 0.003});
        expected.put("HONY", new double[] {700, 0.006, 0.6, 8, 0.0025});
        expected.put("BRIK", new double[] {1000, 0.008, 1.1, 32, 0.00225});
        expected.put("RAIL", new double[] {1500, 0.0085, 1.2, 16, 0.0015});
        expected.put("RAID", new double[] {1800, 0.0075, 0.2, 4, 0.00225});
        expected.put("BREW", new double[] {2000, 0.020, 0.9, 8, 0.00125});
        expected.put("REDS", new double[] {3500, 0.022, 1.6, 16, 0});
        expected.put("NTHR", new double[] {4500, 0.030, 1.8, 32, 0});
        expected.put("ENDR", new double[] {6000, 0.030, 2.0, 4, 0});
        assertEquals(expected.keySet(), TestCompanies.ALL.stream().map(Company::ticker).collect(java.util.stream.Collectors.toSet()));
        for (Company company : TestCompanies.ALL) {
            double[] values = expected.get(company.ticker());
            assertArrayEquals(values, new double[] {company.startCents(), company.volatility(), company.beta(), company.activityTarget(), company.dividend()}, company.ticker());
            assertFalse(company.activity().isEmpty(), company.ticker());
        }
    }

    /**
     * A calm company's whole swing snaps back, as it always did. However wild a datapack makes one, its snap-back stays a calm
     * stock's, so blind daily rebalancing has nothing more to harvest, and its lasting swing stays a little over a reckless one's.
     */
    @Test
    void aCompanysSwingSplitsIntoABounceAndALastingPart() {
        Company calm = TestCompanies.ALL.stream().filter(c -> c.ticker().equals("CROP")).findFirst().orElseThrow();
        Company reckless = TestCompanies.ALL.stream().filter(c -> c.ticker().equals("ENDR")).findFirst().orElseThrow();
        Company wild = new Company("WILD", "WILD", 1000, Company.MAX_VOLATILITY, 1, 16, 0, List.of(), true);
        assertEquals(calm.volatility(), Market.bounce(calm));
        assertEquals(Market.FAIR_VOLATILITY, Market.lasting(calm), 1e-12);
        assertEquals(Market.BOUNCE_MOST, Market.bounce(reckless));
        assertEquals(Market.BOUNCE_MOST, Market.bounce(wild));
        assertTrue(Market.lasting(reckless) > 2 * Market.FAIR_VOLATILITY && Market.lasting(reckless) < Market.LASTING_MOST);
        assertEquals(Market.LASTING_MOST, Market.lasting(wild));
        assertTrue(Market.LASTING_MOST < 1.5 * Market.lasting(reckless));
    }

    private static Company company(String ticker, long startCents) {
        return new Company(ticker, ticker, startCents, 0.01, 1, 16, 0, List.of(), true);
    }

    private static List<Company> plus(Company... extra) {
        List<Company> list = new ArrayList<>(TestCompanies.ALL);
        list.addAll(List.of(extra));
        return list;
    }

    private static List<Company> without(String ticker) {
        return TestCompanies.ALL.stream().filter(company -> !company.ticker().equals(ticker)).toList();
    }

    private static JsonObject companyJson() {
        return JsonParser.parseString("""
                {"ticker": "ABC", "name": "Abc", "start_price": 5.25, "volatility": 0.01, "beta": 1, "activity_target": 8,
                 "activity": [{"stat": "mined", "target": "minecraft:stone"}]}""").getAsJsonObject();
    }

    @Test
    void companyFilesAreReadAndBadOnesAreRefused() {
        Company good = Company.CODEC.parse(JsonOps.INSTANCE, companyJson()).getOrThrow();
        assertEquals(525, good.startCents());
        assertEquals(0, good.dividend());
        assertTrue(good.enabled());
        assertEquals(1, good.activity().getFirst().weight());

        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("ticker", "lower");
        bad.put("start_price", 0);
        bad.put("volatility", 5);
        bad.put("beta", 100);
        bad.put("activity_target", 0);
        bad.put("dividend", 0.5);
        bad.forEach((field, value) -> {
            JsonObject json = companyJson();
            if (value instanceof String text) {
                json.addProperty(field, text);
            } else {
                json.addProperty(field, (Number) value);
            }
            assertTrue(Company.CODEC.parse(JsonOps.INSTANCE, json).isError(), field + " = " + value);
        });
    }

    /** A dividend at the highest allowed value must still not pay for buying just before it and selling just after. */
    @Test
    void theLargestAllowedDividendCantBeCaptured() {
        Company rich = new Company("RICH", "Rich", 1000, 0, 0, 16, Company.MAX_DIVIDEND, List.of(), true);
        Exchange exchange = TestCompanies.exchange(5);
        exchange.syncCompanies(plus(rich), true);
        exchange.deposit(ALICE, 100_000);
        for (int i = 0; i < Exchange.DIVIDEND_INTERVAL - 1; i++) {
            exchange.market().step();
        }
        long before = exchange.account(ALICE).balance();
        Market.Stock stock = exchange.market().stock("RICH");
        double price = stock.logPrice;
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "RICH", 100));
        double bought = stock.logPrice;
        exchange.step(false);
        stock.logPrice = bought;
        assertEquals(Exchange.Result.OK, exchange.sell(ALICE, "RICH", 100));
        assertTrue(exchange.account(ALICE).balance() < before, "started with " + before + " at log price " + price);
    }

    @Test
    void newCompaniesCanBeListedWithoutDisturbingTheOthers() {
        Exchange plain = TestCompanies.exchange(8);
        Exchange more = TestCompanies.exchange(8);
        // Sync without generic templates so NEW1 and NEW2 add no news entries and only per-ticker streams are compared.
        plain.syncEvents(TestCompanies.EVENTS);
        more.syncEvents(TestCompanies.EVENTS);
        more.syncCompanies(plus(company("NEW1", 1000), company("NEW2", 90_000)), true);
        for (int i = 0; i < 500; i++) {
            plain.step(true);
            more.step(true);
        }
        for (Company company : TestCompanies.ALL) {
            assertEquals(plain.market().stock(company.ticker()).midCents(), more.market().stock(company.ticker()).midCents(), company.ticker());
        }
        assertEquals(List.of("CROP", "BAKE", "FISH", "HONY", "WOOL", "BRIK", "NEW1", "IRON", "RAIL", "RAID", "BREW", "PAGE", "DEEP", "REDS", "NTHR",
                        "ENDR", "NEW2"),
                StreamSupport.stream(more.market().stocks().spliterator(), false).map(stock -> stock.company().ticker()).toList(), "cheapest first");
    }

    @Test
    void savedPricesSurviveAReloadAndChangedSettingsApply() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 8));
        long crop = exchange.market().stock("CROP").midCents();
        Company calmer = new Company("CROP", "Calmer", 400, 0.001, 0.1, 32, 0, List.of(), true);
        List<Company> changed = new ArrayList<>(without("CROP"));
        changed.add(calmer);
        assertEquals(List.of(), exchange.syncCompanies(changed, true));
        assertEquals(crop, exchange.market().stock("CROP").midCents());
        assertEquals("Calmer", exchange.market().stock("CROP").company().name());
        assertEquals(8, exchange.account(ALICE).shares("CROP"));
    }

    @Test
    void delistingPaysHoldersClosesShortsAndCancelsOrders() {
        Exchange exchange = funded(500);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "PAGE", 4));
        assertEquals(Exchange.Result.OK, exchange.sellShort(BOB, "PAGE", 4));
        assertEquals(Exchange.Result.OK, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_SELL, "PAGE", 1, 999));
        assertEquals(Exchange.Result.OK, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "CROP", 1, 1));
        exchange.account(ALICE).takeNotices();
        Market.Stock page = exchange.market().stock("PAGE");
        long low = Math.min(page.midCents(), Math.round(Math.exp(page.logFair)));
        long high = Math.max(page.midCents(), Math.round(Math.exp(page.logFair)));
        long alice = exchange.account(ALICE).balance();
        long bob = exchange.account(BOB).balance();

        List<News> news = exchange.syncCompanies(without("PAGE"), true);
        assertEquals("delisted", news.getFirst().id());
        assertNull(exchange.market().stock("PAGE"));
        assertEquals(0, exchange.account(ALICE).shares("PAGE"));
        assertEquals(0, exchange.account(BOB).shares("PAGE"));
        assertEquals(alice + 4 * low, exchange.account(ALICE).balance());
        assertEquals(bob - 4 * high, exchange.account(BOB).balance());
        assertEquals(0, exchange.account(ALICE).cost("PAGE"));
        assertEquals(1, exchange.account(ALICE).orders().size(), "only orders in that company go");
        assertEquals(Exchange.Result.UNKNOWN_COMPANY, exchange.buy(ALICE, "PAGE", 1));
        List<String> notices = exchange.account(ALICE).takeNotices().stream().map(Notice::key).toList();
        assertTrue(notices.contains("delisted_paid") && notices.contains("order_delisted"), notices.toString());
        assertTrue(exchange.account(BOB).takeNotices().stream().anyMatch(notice -> notice.key().equals("delisted_owed")));
        assertEquals(List.of(), exchange.syncCompanies(without("PAGE"), true), "it only happens once");
    }

    /** Steps to the last hour of a day, sets the price this far from the start in log terms, and steps into midnight. */
    private static List<News> splitAt(Exchange exchange, String ticker, double fromStart) {
        while (exchange.market().currentStep() % Market.STEPS_PER_DAY != Market.STEPS_PER_DAY - 1) {
            exchange.step(false);
        }
        Market.Stock stock = exchange.market().stock(ticker);
        stock.logPrice = Math.log(stock.company().startCents()) + fromStart;
        stock.logFair = stock.logPrice;
        return exchange.step(false);
    }

    @Test
    void aSplitMultipliesSharesAndChangesNoValue() {
        Exchange exchange = funded(5000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "PAGE", 6));
        assertEquals(Exchange.Result.OK, exchange.sellShort(BOB, "PAGE", 4));
        assertEquals(Exchange.Result.OK, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_SELL, "PAGE", 1, 99_999));
        long aliceCost = exchange.account(ALICE).cost("PAGE");
        long aliceBalance = exchange.account(ALICE).balance();
        Company before = exchange.market().stock("PAGE").company();
        exchange.account(ALICE).takeNotices();

        List<News> news = splitAt(exchange, "PAGE", Market.SPLIT_LOG + 0.2);
        Market.Stock page = exchange.market().stock("PAGE");
        assertTrue(news.stream().anyMatch(item -> item.id().equals("split") && item.args().equals(List.of("PAGE", "5"))), news.toString());
        assertEquals(1, page.company().splits());
        assertEquals(30, exchange.account(ALICE).shares("PAGE"));
        assertEquals(-20, exchange.account(BOB).shares("PAGE"));
        assertEquals(aliceCost, exchange.account(ALICE).cost("PAGE"), "a split costs nothing");
        assertEquals(aliceBalance, exchange.account(ALICE).balance());
        assertEquals(0, exchange.account(ALICE).orders().size());
        List<String> notices = exchange.account(ALICE).takeNotices().stream().map(Notice::key).toList();
        assertTrue(notices.contains("split") && notices.contains("order_split"), notices.toString());
        assertTrue(page.priceCents() < 1.5 * page.company().startCents(), "back near the start");
        assertTrue(page.history().stream().allMatch(cents -> cents < 2 * page.company().startCents()), "the chart is in the new shares");
        assertEquals(0, exchange.ledgerMismatch());

        // What an emerald does to the price, and what a position would bring in, are the same either side.
        double price = page.priceCents();
        assertEquals(Pricing.impact(before, 6), Pricing.impact(page.company(), 30), 1e-12);
        assertEquals(Pricing.sell(before, price * 5, 6).total(), Pricing.sell(page.company(), price, 30).total(), 1);
        assertEquals(Pricing.buy(before, price * 5, 4).total(), Pricing.buy(page.company(), price, 20).total(), 1);
        assertEquals(List.of(), splitAt(exchange, "PAGE", 0.1), "nothing more until it moves far again");
    }

    @Test
    void aReverseSplitSettlesWhatCantStayWhole() {
        Exchange exchange = funded(5000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "PAGE", 7));
        assertEquals(Exchange.Result.OK, exchange.sellShort(BOB, "PAGE", 8));
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, "IRON", 3));
        long aliceCost = exchange.account(ALICE).cost("PAGE");
        long alice = exchange.account(ALICE).balance();
        long bob = exchange.account(BOB).balance();

        List<News> news = splitAt(exchange, "PAGE", -Market.SPLIT_LOG - 0.2);
        Market.Stock page = exchange.market().stock("PAGE");
        assertTrue(news.stream().anyMatch(item -> item.id().equals("reverse_split")), news.toString());
        assertEquals(-1, page.company().splits());
        assertEquals(1, exchange.account(ALICE).shares("PAGE"));
        assertEquals(-1, exchange.account(BOB).shares("PAGE"));
        assertEquals(3, exchange.account(BOB).shares("IRON"), "other companies are untouched");
        // Two old shares are worth about two fifths of a new one.
        long oldShare = Math.round(page.priceCents() / 5);
        long paid = exchange.account(ALICE).balance() - alice;
        assertTrue(paid > 0 && paid <= 2 * oldShare + 2, paid + " for 2 at " + oldShare);
        long charged = bob - exchange.account(BOB).balance();
        assertTrue(charged >= 3 * oldShare - 3 && charged < 4 * oldShare, charged + " for 3 at " + oldShare);
        assertEquals(aliceCost - aliceCost * 2 / 7, exchange.account(ALICE).cost("PAGE"), 1);
        assertTrue(exchange.account(ALICE).takeNotices().stream().anyMatch(notice -> notice.key().equals("split_fraction_paid")));
        assertTrue(exchange.account(BOB).takeNotices().stream().anyMatch(notice -> notice.key().equals("split_fraction_owed")));
        assertTrue(exchange.ledger().total(Ledger.Line.SPLIT_LOSSES) > 0, "Alice sells at a fifth of what she paid");
        assertTrue(exchange.ledger().total(Ledger.Line.SPLIT_GAINS) > 0, "Bob settles part of his short at a fifth of what he sold it for");
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void splitsSurviveASaveAndOldSavesHaveNone() {
        Exchange exchange = funded(5000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "WOOL", 3));
        splitAt(exchange, "WOOL", Market.SPLIT_LOG + 0.1);
        splitAt(exchange, "WOOL", Market.SPLIT_LOG + 0.1);
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(2, loaded.market().stock("WOOL").company().splits());
        assertEquals(75, loaded.account(ALICE).shares("WOOL"));
        assertEquals(exchange.market().stock("WOOL").company().depthShares(), loaded.market().stock("WOOL").company().depthShares());

        for (JsonElement stock : json.getAsJsonObject("market").getAsJsonArray("stocks")) {
            stock.getAsJsonObject().remove("splits");
        }
        Exchange old = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(0, old.market().stock("WOOL").company().splits());
    }

    /** On a small server, holdings mustn't show one player's position. */
    @Test
    void holdingsAreOnlyToldOnceEnoughAccountsShareThem() {
        Exchange exchange = funded(1000);
        UUID carol = UUID.randomUUID();
        exchange.deposit(carol, 1000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 3));
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, "IRON", 2));
        assertEquals(Exchange.Result.OK, exchange.sellShort(carol, "IRON", 4));
        Exchange.Interest interest = exchange.interest("IRON");
        assertEquals(-1, interest.held(), "two holders could each work out the other's position");
        assertEquals(-1, interest.shorted());
        assertEquals(2, interest.holders());

        assertEquals(Exchange.Result.OK, exchange.buy(carol, "CROP", 1));
        UUID dave = UUID.randomUUID();
        exchange.deposit(dave, 1000);
        assertEquals(Exchange.Result.OK, exchange.buy(dave, "IRON", 1));
        interest = exchange.interest("IRON");
        assertEquals(6, interest.held());
        assertEquals(3, interest.holders());
        assertEquals(-1, interest.shorted(), "the short side is counted on its own");
    }

    @Test
    void hiddenTradersDontCountTowardHoldings() {
        Exchange exchange = TestCompanies.exchange(5);
        exchange.setTraders(true, false);
        for (int step = 0; step < 30 * Market.STEPS_PER_DAY; step++) {
            exchange.step(step % Market.STEPS_PER_DAY < Market.STEPS_PER_DAY / 2);
        }
        String traded = null;
        long most = -1;
        for (Market.Stock stock : exchange.market().stocks()) {
            String ticker = stock.company().ticker();
            long holders = exchange.traders().stream().filter(trader -> exchange.account(trader.id()).shares(ticker) > 0).count();
            if (holders > most) {
                most = holders;
                traded = ticker;
            }
        }
        assertEquals(0, exchange.interest(traded).holders());
        exchange.setTraders(true, true);
        assertTrue(exchange.interest(traded).holders() > 0);
    }

    @Test
    void everyCompanyHasWordsForItsTemperAndActivities() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        Set<String> swings = new HashSet<>();
        for (double volatility = 0; volatility <= 0.2; volatility += 0.001) {
            for (double beta = -5; beta <= 5; beta += 0.05) {
                Company company = new Company("X", "X", 100, volatility, beta, 1, 0, List.of(), true);
                swings.add(company.swingWord());
                assertTrue(lang.has("emeraldstreet.company.swing." + company.swingWord()), company.swingWord());
                assertTrue(lang.has("emeraldstreet.company.beta." + company.betaWord()), company.betaWord());
            }
        }
        assertEquals(4, swings.size());
        for (String stat : List.of("mined", "crafted", "picked_up", "used", "killed")) {
            assertTrue(lang.has("emeraldstreet.about.stat." + stat), stat);
        }
        Map<String, String> expected = Map.of("CROP", "sleepy", "IRON", "steady", "DEEP", "lively", "ENDR", "reckless");
        for (Company company : TestCompanies.ALL) {
            if (expected.containsKey(company.ticker())) {
                assertEquals(expected.get(company.ticker()), company.swingWord(), company.ticker());
            }
            company.activity().forEach(activity -> assertTrue(lang.has("emeraldstreet.about.stat." + activity.stat()), activity.stat()));
        }
    }

    @Test
    void theLastSplitIsRememberedAndSaved() {
        Exchange exchange = funded(1000);
        assertEquals(0, exchange.market().stock("WOOL").lastSplit());
        splitAt(exchange, "WOOL", -Market.SPLIT_LOG - 0.1);
        long when = exchange.market().currentStep();
        assertEquals(-when, exchange.market().stock("WOOL").lastSplit());
        JsonElement json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(-when, loaded.market().stock("WOOL").lastSplit());
    }

    /** A split changes what a share is, never what an emerald does, so buying before one and selling after earns nothing. */
    @Test
    void tradingAroundASplitDoesntPay() {
        for (double side : new double[] {1, -1}) {
            Exchange exchange = funded(10_000);
            long start = exchange.account(ALICE).balance();
            Market.Stock deep = exchange.market().stock("DEEP");
            // Just short of a split, so that the purchase itself takes the price over the line. Buying moves it up 0.04.
            deep.logPrice = Math.log(deep.company().startCents()) + (side > 0 ? Market.SPLIT_LOG - 0.01 : -Market.SPLIT_LOG - 0.15);
            deep.logFair = deep.logPrice;
            assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "DEEP", 20));
            double priceAfterBuy = deep.logPrice;
            splitAt(exchange, "DEEP", priceAfterBuy - Math.log(deep.company().startCents()));
            long held = exchange.account(ALICE).shares("DEEP");
            assertEquals(side > 0 ? 100 : 4, held);
            assertEquals(Exchange.Result.OK, exchange.sell(ALICE, "DEEP", held));
            assertTrue(exchange.account(ALICE).balance() < start, "side " + side + ": " + (exchange.account(ALICE).balance() - start));
            assertEquals(0, exchange.ledgerMismatch());
        }
    }

    /** Pumping a stock just before a delisting someone knows about must not pay. */
    @Test
    void pumpingBeforeADelistingLosesMoney() {
        Exchange exchange = funded(5000);
        long before = exchange.account(ALICE).balance();
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 200));
        exchange.syncCompanies(without("IRON"), true);
        assertTrue(exchange.account(ALICE).balance() < before);
    }

    @Test
    void aCompanyThatReturnsStartsAgainFresh() {
        Exchange exchange = funded(100);
        exchange.market().stock("CROP").logPrice += 1;
        exchange.syncCompanies(without("CROP"), true);
        exchange.syncCompanies(TestCompanies.ALL, true);
        assertEquals(400, exchange.market().stock("CROP").midCents());
    }

    /** A typo in one file must not cash everybody out. */
    @Test
    void anIncompleteLoadDelistsNothing() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 8));
        assertEquals(List.of(), exchange.syncCompanies(without("CROP"), false));
        assertEquals(8, exchange.account(ALICE).shares("CROP"));
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 1), "it's still listed");

        JsonElement json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange reloaded = Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        reloaded.syncEvents(TestCompanies.EVENTS);
        reloaded.syncStories(TestCompanies.STORIES, true);
        assertEquals(List.of(), reloaded.syncCompanies(without("CROP"), false));
        assertNull(reloaded.market().stock("CROP"), "after a restart its settings are gone until the file is fixed");
        assertEquals(9, reloaded.account(ALICE).shares("CROP"));

        JsonElement again = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, reloaded).getOrThrow();
        Exchange fixed = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, again).getOrThrow());
        assertEquals(exchange.market().stock("CROP").midCents(), fixed.market().stock("CROP").midCents(), "and fixing it brings it all back");
    }

    /** Shares in a company that can't be valued for now mustn't look like an account with nothing behind its loan. */
    @Test
    void noMarginCallsOrShortWithdrawalsWhileACompanyIsUnresolved() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.OK, exchange.marginBuy(ALICE, "CROP", 40));
        assertEquals(Exchange.Result.OK, exchange.sellShort(BOB, "IRON", 2));
        JsonElement json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange reloaded = Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        reloaded.syncEvents(TestCompanies.EVENTS);
        reloaded.syncStories(TestCompanies.STORIES, true);
        reloaded.syncCompanies(without("CROP"), false);
        reloaded.step(true);
        assertEquals(40, reloaded.account(ALICE).shares("CROP"));
        assertEquals(0, reloaded.withdraw(BOB, 1));
    }

    @Test
    void anEmptyExchangeStillSteps() {
        Exchange exchange = new Exchange(1);
        assertTrue(exchange.market().isEmpty());
        exchange.deposit(ALICE, 10);
        for (int i = 0; i < 1000; i++) {
            exchange.step(true);
        }
        assertEquals(1000, exchange.account(ALICE).balance() );
    }

    private static long amountOn(Exchange exchange, String board, UUID player) {
        return exchange.rankings().board(board).entries().stream().filter(entry -> entry.player().equals(player)).findFirst().orElseThrow().amount();
    }

    private static List<UUID> order(Exchange exchange, String board) {
        return exchange.rankings().board(board).entries().stream().map(Rankings.Entry::player).toList();
    }

    @Test
    void theRichestAreRankedByWhatTheyCouldActuallyGet() {
        Exchange exchange = TestCompanies.exchange(1);
        exchange.deposit(ALICE, 100);
        exchange.deposit(BOB, 300);
        exchange.account(UUID.randomUUID());
        assertEquals(List.of(BOB, ALICE), order(exchange, Rankings.RICHEST), "someone who only looked at a Terminal isn't ranked");
        assertEquals(30_000, amountOn(exchange, Rankings.RICHEST, BOB));
    }

    @Test
    void pumpingAStockWithYourOwnOrdersDoesNotClimbTheRankings() {
        Exchange exchange = funded(200_000);
        long richest = amountOn(exchange, Rankings.RICHEST, ALICE);
        for (int i = 0; i < 4; i++) {
            assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 1000));
            assertTrue(amountOn(exchange, Rankings.RICHEST, ALICE) < richest);
            assertTrue(amountOn(exchange, Rankings.WEEK, ALICE) < 0);
        }
    }

    @Test
    void depositsAndWithdrawalsAreNotProfit() {
        Exchange exchange = funded(100);
        exchange.buy(ALICE, "CROP", 4);
        long week = amountOn(exchange, Rankings.WEEK, ALICE);
        exchange.deposit(ALICE, 500);
        assertEquals(week, amountOn(exchange, Rankings.WEEK, ALICE));
        assertTrue(exchange.withdraw(ALICE, 50) > 0);
        assertEquals(week, amountOn(exchange, Rankings.WEEK, ALICE));
    }

    /** Profit comes out of the same sums as the Portfolio tab, for longs, shorts and closed trades alike. */
    @Test
    void profitMatchesThePositionsItCameFrom() {
        Exchange exchange = funded(1000);
        exchange.sellShort(ALICE, "IRON", 4);
        exchange.buy(ALICE, "IRON", 2);
        exchange.buy(ALICE, "CROP", 8);
        Account account = exchange.account(ALICE);
        Exchange.Margin margin = exchange.margin(ALICE);
        long closing = margin.value() - account.balance();
        assertEquals(closing - account.cost("IRON") - account.cost("CROP") + account.realized(), amountOn(exchange, Rankings.WEEK, ALICE));
        assertEquals(100_000 + amountOn(exchange, Rankings.WEEK, ALICE), margin.value(), "all that's left of the money is the deposit plus the profit");
    }

    @Test
    void theWeekEndsWithAWinnerAndStartsAgain() {
        Exchange exchange = funded(1000);
        exchange.account(ALICE).setName("Alice");
        exchange.account(BOB).setName("Bob");
        endWeek(exchange);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "ENDR", 8));
        // Fair value too, or the price would drift back down during the week.
        exchange.market().stock("ENDR").logPrice += 1;
        exchange.market().stock("ENDR").logFair += 1;
        endWeek(exchange);
        Exchange.Winner winner = exchange.takeNewWinner();
        assertEquals("Alice", winner.name());
        assertTrue(winner.profit() > 0);
        assertNull(exchange.takeNewWinner(), "it's only announced once");
        assertEquals("Alice", exchange.weekWinner().name());

        long started = amountOn(exchange, Rankings.WEEK, ALICE);
        assertTrue(Math.abs(started) < winner.profit(), "the new week starts from about nothing: " + started);
        JsonElement json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange reloaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(winner, reloaded.weekWinner());
        assertEquals("Alice", reloaded.account(ALICE).name());
        assertEquals(started, amountOn(reloaded, Rankings.WEEK, ALICE));
    }

    @Test
    void aWeekWithNoProfitHasNoWinner() {
        Exchange exchange = funded(100);
        endWeek(exchange);
        assertNull(exchange.takeNewWinner());
        assertNull(exchange.weekWinner());
    }

    @Test
    void theHallOfShameRecordsTheDamage() {
        Exchange exchange = funded(1000);
        assertEquals(List.of(), order(exchange, Rankings.FEES), "nobody has paid anything yet");
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "PAGE", 8));
        long fees = exchange.account(ALICE).feesPaid();
        assertTrue(fees > 0);
        exchange.market().stock("PAGE").logPrice -= 0.5;
        assertEquals(Exchange.Result.OK, exchange.sell(ALICE, "PAGE", 8));
        assertTrue(exchange.account(ALICE).feesPaid() > fees);
        assertEquals(exchange.account(ALICE).realized(), exchange.account(ALICE).worstTrade());
        assertEquals(List.of(ALICE), order(exchange, Rankings.WORST_TRADE));

        assertEquals(Exchange.Result.OK, exchange.marginBuy(BOB, "DEEP", 40));
        exchange.market().stock("DEEP").logPrice -= 3;
        exchange.market().stock("DEEP").logFair -= 3;
        exchange.step(true);
        assertEquals(List.of(BOB), order(exchange, Rankings.MARGIN_CALLS));
        assertTrue(exchange.account(BOB).worstMarginCall() > 0);
    }

    /** A refused borrow takes back the trade, so it mustn't leave a fee behind. */
    @Test
    void aRefusedOrderChargesNoFees() {
        Exchange exchange = funded(10);
        assertEquals(Exchange.Result.MARGIN_REQUIRED, exchange.marginBuy(ALICE, "CROP", 500));
        assertEquals(0, exchange.account(ALICE).feesPaid());
    }

    /** A save from before rankings: its past profit doesn't belong to any week, and nobody has a name until they return. */
    @Test
    void oldSavesStartTheirWeekFromZero() {
        Exchange exchange = funded(1000);
        exchange.buy(ALICE, "CROP", 10);
        exchange.market().stock("CROP").logPrice += 1;
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        JsonObject account = json.getAsJsonObject("accounts").getAsJsonObject(ALICE.toString());
        for (String field : List.of("name", "fees_paid", "worst_trade", "worst_margin_call", "week_start_profit")) {
            account.remove(field);
        }
        json.remove("week_winner");
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(0, amountOn(loaded, Rankings.WEEK, ALICE));
        assertEquals("", loaded.account(ALICE).name());
        assertTrue(amountOn(loaded, Rankings.RICHEST, ALICE) > 100_000);
    }

    @Test
    void rankingsAreSuspendedWhileACompanyIsMissing() {
        Exchange exchange = funded(100);
        exchange.buy(ALICE, "CROP", 8);
        JsonElement json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange reloaded = Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        reloaded.syncEvents(TestCompanies.EVENTS);
        reloaded.syncStories(TestCompanies.STORIES, true);
        reloaded.syncCompanies(without("CROP"), false);
        assertEquals(List.of(), reloaded.rankings().boards());
    }

    private static void assertEarned(Exchange exchange, UUID player, String... expected) {
        assertEquals(Set.of(expected), Set.copyOf(exchange.account(player).takeAchievements()));
    }

    private static Exchange fundedWithoutHistory(long emeralds) {
        Exchange exchange = funded(emeralds);
        exchange.account(ALICE).takeAchievements();
        exchange.account(BOB).takeAchievements();
        return exchange;
    }

    @Test
    void everyAchievementHasAnAdvancementFileAndText() throws IOException {
        JsonObject lang = JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(
                ExchangeTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))).getAsJsonObject();
        for (String id : Achievements.ALL) {
            try (var stream = ExchangeTest.class.getResourceAsStream("/data/emeraldstreet/advancement/" + id + ".json")) {
                JsonObject json = JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(stream, id))).getAsJsonObject();
                assertTrue(json.getAsJsonObject("criteria").has("achieved"), id);
                assertTrue(lang.has("advancements.emeraldstreet." + id + ".title"), id);
                assertTrue(lang.has("advancements.emeraldstreet." + id + ".description"), id);
                if (json.has("parent")) {
                    assertTrue(Achievements.ALL.contains(json.get("parent").getAsString().replace("emeraldstreet:", "")), id);
                }
            }
        }
        java.net.URL root = Objects.requireNonNull(ExchangeTest.class.getResource("/data/emeraldstreet/advancement"));
        try (var files = java.nio.file.Files.list(java.nio.file.Path.of(root.toURI()))) {
            List<String> onDisk = files.filter(java.nio.file.Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".json"))
                    .map(name -> name.substring(0, name.length() - 5))
                    .toList();
            for (String file : onDisk) {
                assertTrue(Achievements.ALL.contains(file), "unregistered advancement file: " + file);
            }
        } catch (java.net.URISyntaxException e) {
            throw new IOException(e);
        }
    }

    @Test
    void buyingIsVisionaryAndAWideEnoughPortfolioIsDiversified() {
        Exchange exchange = fundedWithoutHistory(1000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 1));
        assertEarned(exchange, ALICE, Achievements.VISIONARY);
        for (String ticker : List.of("WOOL", "IRON", "PAGE", "DEEP")) {
            exchange.buy(ALICE, ticker, 1);
        }
        assertEarned(exchange, ALICE, Achievements.VISIONARY);
        exchange.buy(ALICE, "ENDR", 1);
        assertEarned(exchange, ALICE, Achievements.VISIONARY, Achievements.DIVERSIFIED);
    }

    @Test
    void refusedOrdersEarnNothing() {
        Exchange exchange = fundedWithoutHistory(1);
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buy(ALICE, "IRON", 15));
        assertEquals(Exchange.Result.MARGIN_REQUIRED, exchange.marginBuy(ALICE, "IRON", 15));
        assertEarned(exchange, ALICE);
    }

    /** A borrowed order is tried on the account and undone if refused, which has to undo what the attempt earned. */
    @Test
    void undoingATradeUndoesItsAchievements() {
        Account account = new Account();
        account.recordShort("IRON", 4, 1000);
        Account before = account.copy();
        account.recordBuy("IRON", 4, 100);
        account.restore(before);
        assertEquals(List.of(), account.takeAchievements());
    }

    @Test
    void aBigEnoughOrderIsAWhale() {
        Exchange exchange = fundedWithoutHistory(5000);
        Company crop = exchange.market().stock("CROP").company();
        long small = (long) Math.floor(Achievements.WHALE_IMPACT * crop.depthShares()) - 1;
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", small));
        assertEarned(exchange, ALICE, Achievements.VISIONARY);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", small + 2));
        assertEarned(exchange, ALICE, Achievements.VISIONARY, Achievements.WHALE);
    }

    @Test
    void aProfitableShortEarnsItsAdvancement() {
        Exchange exchange = fundedWithoutHistory(1000);
        assertEquals(Exchange.Result.OK, exchange.sellShort(ALICE, "IRON", 4));
        assertEarned(exchange, ALICE);
        exchange.market().stock("IRON").logPrice -= 0.5;
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "IRON", 4));
        assertEarned(exchange, ALICE, Achievements.BEAR_MARKET_ENTHUSIAST);
    }

    @Test
    void sellingAtAHeavyLossIsNoted() {
        Exchange exchange = fundedWithoutHistory(1000);
        exchange.buy(ALICE, "PAGE", 4);
        exchange.account(ALICE).takeAchievements();
        exchange.market().stock("PAGE").logPrice -= 0.2;
        exchange.sell(ALICE, "PAGE", 2);
        assertEarned(exchange, ALICE);
        exchange.market().stock("PAGE").logPrice -= 1;
        exchange.sell(ALICE, "PAGE", 2);
        assertEarned(exchange, ALICE, Achievements.BUY_HIGH_SELL_LOW);

        exchange.sellShort(BOB, "IRON", 4);
        exchange.market().stock("IRON").logPrice += 1;
        exchange.buy(BOB, "IRON", 4);
        assertEarned(exchange, BOB, Achievements.BUY_HIGH_SELL_LOW);
    }

    @Test
    void diamondHandsNeedsARealDropAndARealProfit() {
        Exchange exchange = fundedWithoutHistory(1000);
        exchange.buy(ALICE, "IRON", 4);
        exchange.account(ALICE).takeAchievements();
        Market.Stock iron = exchange.market().stock("IRON");
        double bought = iron.logPrice;

        exchange.step(false);
        iron.logPrice = bought + 0.5;
        exchange.sell(ALICE, "IRON", 2);
        assertEarned(exchange, ALICE);

        iron.logPrice = bought - 1;
        iron.logFair = bought - 1;
        exchange.step(false);
        iron.logPrice = bought + 0.3;
        exchange.sell(ALICE, "IRON", 2);
        assertEarned(exchange, ALICE, Achievements.DIAMOND_HANDS);

        exchange.buy(ALICE, "IRON", 2);
        exchange.account(ALICE).takeAchievements();
        iron.logPrice += 0.3;
        exchange.sell(ALICE, "IRON", 2);
        assertEarned(exchange, ALICE);
    }

    @Test
    void marginTroubleEarnsItsWayDownTheTree() {
        Exchange exchange = fundedWithoutHistory(100);
        assertEquals(Exchange.Result.OK, exchange.marginBuy(ALICE, "IRON", 15));
        exchange.account(ALICE).takeAchievements();
        Market.Stock iron = exchange.market().stock("IRON");
        iron.logPrice -= 0.65;
        iron.logFair -= 0.65;
        exchange.step(false);
        assertEarned(exchange, ALICE, Achievements.STRONGLY_WORDED_LETTER);
        exchange.step(true);
        List<String> earned = exchange.account(ALICE).takeAchievements();
        assertTrue(earned.contains(Achievements.MARGIN_CALL), earned.toString());
        assertFalse(earned.contains(Achievements.TOO_BIG_TO_FAIL), earned.toString());
    }

    @Test
    void aMarginCallThatLeavesADebtIsTooBigToFail() {
        Exchange exchange = fundedWithoutHistory(100);
        assertEquals(Exchange.Result.OK, exchange.marginBuy(ALICE, "IRON", 15));
        Market.Stock iron = exchange.market().stock("IRON");
        iron.logPrice -= 3;
        iron.logFair -= 3;
        exchange.step(true);
        List<String> earned = exchange.account(ALICE).takeAchievements();
        assertTrue(earned.containsAll(List.of(Achievements.MARGIN_CALL, Achievements.TOO_BIG_TO_FAIL)), earned.toString());
        assertTrue(exchange.account(ALICE).balance() < 0);
    }

    @Test
    void milestonesThatArriveWithTimeAreEarned() {
        Exchange exchange = fundedWithoutHistory(12_000);
        exchange.account(ALICE).setName("Alice");
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "ENDR", 4));
        assertEquals(Exchange.Result.OK, exchange.placeOrder(BOB, PendingOrder.Type.LIMIT_BUY, "CROP", 1, Market.MAX_CENTS));
        exchange.step(true);
        assertTrue(exchange.account(BOB).takeAchievements().contains(Achievements.SET_IT_AND_FORGET_IT));
        List<String> early = exchange.account(ALICE).takeAchievements();
        assertTrue(early.contains(Achievements.EMERALD_MILLIONAIRE), "12,000 emeralds counts: " + early);
        exchange.account(ALICE).setName("Alice");
        Market.Stock endr = exchange.market().stock("ENDR");
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 10));
        endWeek(exchange);
        endr.logPrice += 1;
        endr.logFair += 1;
        endWeek(exchange);
        List<String> later = exchange.account(ALICE).takeAchievements();
        assertTrue(later.contains(Achievements.PASSIVE_INCOME), later.toString());
        assertTrue(later.contains(Achievements.EMPLOYEE_OF_THE_WEEK), later.toString());
    }

    @Test
    void streetTalkTradingMilestonesAreEarned() {
        Exchange exchange = fundedWithoutHistory(50_000);
        // Penny Stock: 500+ shares of a stock under 1 emerald.
        Market.Stock crop = exchange.market().stock("CROP");
        crop.logPrice = Math.log(50);
        crop.logFair = Math.log(50);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 499));
        assertFalse(exchange.account(ALICE).takeAchievements().contains(Achievements.PENNY_STOCK));
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "CROP", 500));
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.PENNY_STOCK));

        // To the Moon: selling a long position for at least double its cost.
        Market.Stock iron = exchange.market().stock("IRON");
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, "IRON", 4));
        exchange.account(BOB).takeAchievements();
        iron.logPrice += Math.log(2.5);
        assertEquals(Exchange.Result.OK, exchange.sell(BOB, "IRON", 4));
        assertTrue(exchange.account(BOB).takeAchievements().contains(Achievements.TO_THE_MOON));

        // Splits: 5-for-1 earns To the Moon; 1-for-5 reverse split earns Bagholder.
        Market.Stock wool = exchange.market().stock("WOOL");
        assertEquals(Exchange.Result.OK, exchange.buy(BOB, "WOOL", 5));
        exchange.account(BOB).takeAchievements();
        wool.logPrice = Math.log(wool.company().startCents() * 6.0);
        wool.logFair = wool.logPrice;
        TestCompanies.days(exchange, 1);
        assertTrue(exchange.account(BOB).takeAchievements().contains(Achievements.TO_THE_MOON));

        wool.logPrice = Math.log(wool.company().startCents() / 6.0);
        wool.logFair = wool.logPrice;
        TestCompanies.days(exchange, 1);
        assertTrue(exchange.account(BOB).takeAchievements().contains(Achievements.BAGHOLDER));

        // Churn: paying 500 emeralds in trading fees.
        Account churner = exchange.account(ALICE);
        churner.takeAchievements();
        churner.addFees(Achievements.CHURN_FEES_CENTS - 1 - churner.feesPaid());
        assertFalse(churner.takeAchievements().contains(Achievements.CHURN));
        churner.addFees(1);
        assertTrue(churner.takeAchievements().contains(Achievements.CHURN));
    }

    /** They might be offline for all of this, so what they've earned has to survive a restart until they return. */
    @Test
    void unclaimedAchievementsSurviveARestart() {
        Exchange exchange = fundedWithoutHistory(1000);
        exchange.buy(ALICE, "IRON", 4);
        Market.Stock iron = exchange.market().stock("IRON");
        iron.logPrice -= 1;
        iron.logFair -= 1;
        exchange.step(false);
        JsonElement json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange reloaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertTrue(reloaded.account(ALICE).takeAchievements().contains(Achievements.VISIONARY));
        reloaded.market().stock("IRON").logPrice = iron.logPrice + 3;
        assertEquals(Exchange.Result.OK, reloaded.sell(ALICE, "IRON", 4));
        assertEarned(reloaded, ALICE, Achievements.DIAMOND_HANDS, Achievements.TO_THE_MOON);
    }

    @Test
    void oversizedOrdersAreRefused() {
        Exchange exchange = funded(1_000_000_000);
        assertEquals(Exchange.Result.TOO_LARGE, exchange.buy(ALICE, "PAGE", 10_000));
    }

    @Test
    void saveRoundTripKeepsEverything() {
        Exchange exchange = funded(1000);
        exchange.buy(ALICE, "CROP", 10);
        for (int i = 0; i < 100; i++) {
            exchange.market().step();
        }
        JsonElement json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());

        assertEquals(exchange.account(ALICE).balance(), loaded.account(ALICE).balance());
        assertEquals(10, loaded.account(ALICE).shares("CROP"));
        assertEquals(exchange.account(BOB).balance(), loaded.account(BOB).balance());
        assertEquals(exchange.market().stock("CROP").history(), loaded.market().stock("CROP").history());

        exchange.market().step();
        loaded.market().step();
        assertEquals(exchange.market().stock("PAGE").midCents(), loaded.market().stock("PAGE").midCents(),
                "a loaded market must continue exactly where it left off");
    }

    /** Runs the market with it open the whole time, returning when it has this many hours behind it. */
    private static void openFor(Exchange exchange, int hours) {
        for (int i = 0; i < hours; i++) {
            exchange.step(true);
        }
    }

    @Test
    void eachCompanyReportsWeeklyOnItsOwnDayAndNeverOnDividendDay() {
        Exchange exchange = TestCompanies.exchange(11);
        openFor(exchange, 2 * Market.REPORT_INTERVAL);
        List<CompanyReport> reports = exchange.market().reports();
        Set<String> tickers = new HashSet<>();
        Set<Long> days = new HashSet<>();
        for (CompanyReport report : reports) {
            tickers.add(report.ticker());
            long day = report.step() % Market.REPORT_INTERVAL / Market.STEPS_PER_DAY;
            assertTrue(day != 0, "a report must not fall on dividend day, at step " + report.step());
            days.add(day);
        }
        assertEquals(TestCompanies.ALL.size() * 2, reports.size(), "every company reports once a week");
        assertEquals(TestCompanies.ALL.size(), tickers.size());
        assertEquals(Math.min(TestCompanies.ALL.size(), 6), days.size(), "the companies share the six days that aren't dividend day");
        Map<Long, Long> perDay = reports.stream().collect(java.util.stream.Collectors.groupingBy(
                report -> report.step() % Market.REPORT_INTERVAL / Market.STEPS_PER_DAY, java.util.stream.Collectors.counting()));
        assertTrue(Collections.max(perDay.values()) - Collections.min(perDay.values()) <= 2, "evenly: " + perDay);
    }

    @Test
    void aReportDueWhileClosedWaitsForTheOpenAndKeepsItsDate() {
        Exchange exchange = TestCompanies.exchange(11);
        Market.Stock stock = exchange.market().stock("CROP");
        long due = stock.nextReport();
        while (exchange.market().currentStep() < due + 3) {
            exchange.step(false);
        }
        assertTrue(exchange.market().reports().isEmpty(), "nothing comes out while the market is closed");
        exchange.step(true);
        assertEquals(due + 4, exchange.market().reports().stream().filter(r -> r.ticker().equals("CROP")).findFirst().orElseThrow().step());
        assertEquals(due + Market.REPORT_INTERVAL, stock.nextReport(), "a late report doesn't move the next one");
    }

    @Test
    void aReportMovesThePriceTowardValueAndLeavesValueAlone() {
        Market market = TestCompanies.exchange(11).market();
        Market.Stock stock = market.stock("IRON");
        stock.logFair = stock.logPrice + 0.2;
        double fair = stock.logFair;
        double price = stock.logPrice;
        market.reportNow("IRON");
        assertEquals(price + 0.2 * Market.REPORT_SHARE, stock.logPrice, 1e-9);
        assertEquals(fair, stock.logFair, 0, "a report must not create value");

        stock.logFair = stock.logPrice - 0.2;
        price = stock.logPrice;
        market.reportNow("IRON");
        assertEquals(price - 0.2 * Market.REPORT_SHARE, stock.logPrice, 1e-9);
    }

    @Test
    void aReportsResultComesFromTheChangeInValueSinceTheLastOne() {
        Market market = TestCompanies.exchange(11).market();
        Market.Stock stock = market.stock("WOOL");
        assertEquals(0, market.reportNow("WOOL").result(), "no change is in line");
        stock.logFair += 0.5;
        assertEquals(1, market.reportNow("WOOL").result());
        assertEquals(0, market.reportNow("WOOL").result(), "only the change since the last report counts");
        stock.logFair -= 0.5;
        assertEquals(-1, market.reportNow("WOOL").result());
        assertNull(market.reportNow("NOPE"));
    }

    @Test
    void reportsAndTheirDatesSurviveSavingAndOldWorldsGetDates() {
        Exchange exchange = TestCompanies.exchange(11);
        openFor(exchange, Market.REPORT_INTERVAL + 5);
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        loaded.syncEvents(TestCompanies.EVENTS);
        loaded.syncStories(TestCompanies.STORIES, true);
        loaded.syncCompanies(TestCompanies.ALL, true);
        assertEquals(exchange.market().reports(), loaded.market().reports());
        assertEquals(exchange.market().stock("DEEP").nextReport(), loaded.market().stock("DEEP").nextReport());
        assertEquals(exchange.market().stock("DEEP").fairAtReport, loaded.market().stock("DEEP").fairAtReport, 0);

        JsonObject market = json.getAsJsonObject("market");
        market.remove("reports");
        for (JsonElement stock : market.getAsJsonArray("stocks")) {
            stock.getAsJsonObject().remove("next_report");
            stock.getAsJsonObject().remove("fair_at_report");
        }
        Exchange old = Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        old.syncEvents(TestCompanies.EVENTS);
        old.syncStories(TestCompanies.STORIES, true);
        old.syncCompanies(TestCompanies.ALL, true);
        assertTrue(old.market().reports().isEmpty());
        for (Market.Stock stock : old.market().stocks()) {
            assertTrue(stock.nextReport() > old.market().currentStep(), stock.company().ticker() + " needs a date in the future");
            assertEquals(stock.logFair, stock.fairAtReport, 0, "an old world's first report only counts the change from now");
        }
    }

    @Test
    void aReportsWordsNeverShowAFigure() throws IOException {
        try (InputStreamReader reader = new InputStreamReader(Objects.requireNonNull(
                ExchangeTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            JsonObject lang = JsonParser.parseReader(reader).getAsJsonObject();
            for (String kind : List.of("beat", "in_line", "miss")) {
                for (int line = 0; line < Market.REPORT_LINES; line++) {
                    String text = lang.get("emeraldstreet.report." + kind + "." + line).getAsString();
                    assertTrue(text.contains("%s"), text);
                    assertFalse(text.matches(".*\\d.*"), "a report's words must not contain a figure: " + text);
                }
            }
        }
    }

    /** Adds up every balance and every position, so that a money path with no ledger line can't go unnoticed. */
    private static void assertBooksBalance(Exchange exchange, List<UUID> players, String when) {
        assertEquals(0, exchange.ledgerMismatch(), "the ledger must match every balance to the cent, " + when);
        long cost = players.stream().mapToLong(player -> exchange.account(player).totalCost()).sum();
        assertEquals(cost, exchange.ledger().total(Ledger.Line.TIED_UP), "tied up must match what positions cost, " + when);
        long spent = players.stream().mapToLong(player -> exchange.account(player).luxuriesSpent()).sum();
        assertEquals(spent, exchange.ledger().total(Ledger.Line.LUXURIES), "luxuries must match what accounts spent in the Shop, " + when);
    }

    @Test
    void theLedgerAddsUpToTheCentThroughEverythingThatMovesMoney() {
        List<UUID> players = List.of(ALICE, BOB, new UUID(0, 3), new UUID(0, 4));
        Exchange exchange = TestCompanies.exchange(5);
        players.forEach(player -> exchange.deposit(player, 400));
        List<String> tickers = TestCompanies.ALL.stream().map(Company::ticker).toList();
        List<String> events = TestCompanies.EVENTS.stream().map(MarketEvent::id).toList();
        Random random = new Random(99);
        for (int action = 0; action < 6000; action++) {
            UUID player = players.get(random.nextInt(players.size()));
            String ticker = tickers.get(random.nextInt(tickers.size()));
            long shares = 1 + random.nextInt(40);
            String kind = "kind " + action;
            Luxury luxury = TestCompanies.LUXURIES.get(random.nextInt(TestCompanies.LUXURIES.size()));
            switch (random.nextInt(14)) {
                case 0 -> exchange.deposit(player, random.nextInt(50));
                case 1 -> exchange.withdraw(player, random.nextInt(50));
                case 2 -> exchange.buy(player, ticker, shares);
                case 3 -> exchange.marginBuy(player, ticker, shares);
                case 4 -> exchange.marginBuy(player, ticker, 100_000);
                case 5 -> exchange.sell(player, ticker, Math.max(1, exchange.account(player).shares(ticker)));
                case 6 -> exchange.sellShort(player, ticker, shares);
                case 7 -> exchange.buy(player, ticker, Math.max(1, -exchange.account(player).shares(ticker)));
                case 8 -> {
                    Market.Stock stock = exchange.market().stock(ticker);
                    if (stock != null) {
                        exchange.placeOrder(player, PendingOrder.Type.LIMIT_BUY, ticker, shares, stock.midCents());
                    }
                }
                case 9 -> exchange.market().trigger(events.get(random.nextInt(events.size())));
                case 10 -> exchange.buyLuxury(player, luxury.id(), exchange.luxuryPrice(luxury));
                case 11 -> exchange.setLuxuryRenewing(player, luxury.id(), random.nextBoolean());
                case 12 -> {
                    // A bank card: ordered or replaced, cancelled now and then, and presented by anyone at a villager's.
                    UUID holder = players.get(random.nextInt(players.size()));
                    switch (random.nextInt(4)) {
                        case 0 -> exchange.orderCard(player);
                        case 1 -> exchange.cancelCard(player);
                        default -> exchange.payByCard(player, exchange.account(player).card().number(), holder, "holder", 1 + random.nextInt(64));
                    }
                    exchange.account(player).takeCard();
                }
                default -> exchange.step(random.nextInt(4) != 0);
            }
            assertBooksBalance(exchange, players, kind);
            if (action == 5000) {
                exchange.syncCompanies(TestCompanies.ALL.stream().filter(company -> !company.ticker().equals("PAGE")).toList(), true);
                tickers = tickers.stream().filter(name -> !name.equals("PAGE")).toList();
                assertBooksBalance(exchange, players, "after a delisting");
            }
        }
        // A margin call, which a random run may or may not reach.
        UUID borrower = new UUID(0, 5);
        List<UUID> everyone = new ArrayList<>(players);
        everyone.add(borrower);
        exchange.deposit(borrower, 100);
        for (long shares = 500; shares > 0 && exchange.account(borrower).shares("IRON") == 0; shares--) {
            exchange.marginBuy(borrower, "IRON", shares);
        }
        exchange.market().stock("IRON").logPrice -= 0.65;
        exchange.market().stock("IRON").logFair -= 0.65;
        exchange.step(true);
        assertBooksBalance(exchange, everyone, "after a margin call");
        // A short over dividend day, which a random run may or may not reach either.
        UUID shorter = new UUID(0, 6);
        everyone.add(shorter);
        exchange.deposit(shorter, 100);
        assertEquals(Exchange.Result.OK, exchange.sellShort(shorter, "CROP", 5));
        for (int hour = 0; hour < Market.REPORT_INTERVAL && exchange.ledger().total(Ledger.Line.DIVIDENDS_OWED) == 0; hour++) {
            exchange.step(true);
        }
        assertBooksBalance(exchange, everyone, "after a short paid a dividend");

        Ledger ledger = exchange.ledger();
        for (Ledger.Line line : List.of(Ledger.Line.DEPOSITED, Ledger.Line.WITHDRAWN, Ledger.Line.TRADES_WON, Ledger.Line.TRADES_LOST,
                Ledger.Line.DIVIDENDS_PAID, Ledger.Line.DIVIDENDS_OWED, Ledger.Line.INTEREST, Ledger.Line.FEES, Ledger.Line.FORCED_LOSSES,
                Ledger.Line.LUXURIES, Ledger.Line.CARD_FEES, Ledger.Line.CARD_PAYMENTS)) {
            assertTrue(ledger.total(line) > 0, line + " should have been exercised by this run");
        }
        assertTrue(ledger.total(Ledger.Line.DELISTING_GAINS) + ledger.total(Ledger.Line.DELISTING_LOSSES) > 0, "the delisting should have settled something");
    }

    @Test
    void theLedgerAddsUpThroughFullProductionEconomy() {
        UUID owner = new UUID(90, 1);
        UUID buyer = new UUID(90, 2);
        UUID third = new UUID(90, 3);
        List<UUID> players = List.of(owner, buyer, third);
        Exchange exchange = TestCompanies.exchange(29);
        exchange.setTraders(true, true);
        exchange.setTaxEnabled(true);
        exchange.setLoansEnabled(true);
        exchange.setMinistryEnabled(true);
        exchange.setDormancyEnabled(true);
        exchange.setPensionFundEnabled(true);
        players.forEach(p -> exchange.deposit(p, 30_000));
        exchange.step(true);

        // Regular trading profit -> realized tax later.
        assertEquals(Exchange.Result.OK, exchange.buy(buyer, "CROP", 20));
        exchange.market().stock("CROP").logPrice += 0.5;
        exchange.market().stock("CROP").logFair += 0.5;
        assertEquals(Exchange.Result.OK, exchange.sell(buyer, "CROP", 20));

        // Found with a Treasury loan, repay it, hire staff, trigger a cover-up, and grow.
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "farmers_coop", "Full Economy Co", true));
        for (Person applicant : TestCompanies.applicants(exchange)) {
            if (exchange.hire(owner, applicant.id(), Staff.Role.WORKER) != Exchange.Result.OK) {
                break;
            }
        }
        assertEquals(1_500, exchange.fundCompany(owner, 1_500));
        assertEquals(Exchange.Result.OK, exchange.forceScandal(owner));
        assertEquals(Exchange.Result.OK, exchange.answerScandal(owner, Scandal.DISCLOSE));
        TestCompanies.checkedDays(exchange, 2, players);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(owner, 200 * Money.CENTS_PER_EMERALD));

        // Advance to IPO eligibility, list, trade on OrderBook, and allow PensionFund co-investment.
        for (int d = 0; d < Listing.MIN_DAYS + 2; d++) {
            TestCompanies.checkedDay(exchange, players);
            TestCompanies.grantRaises(exchange, owner);
        }
        PlayerCompany co = exchange.company(owner).orElseThrow();
        if (co.lastWeekEarnedCents() <= co.lastWeekPaidCents()) {
            TestCompanies.earn(exchange, owner, 300 * Money.CENTS_PER_EMERALD);
            TestCompanies.checkedDays(exchange, PlayerCompany.PAYDAY_INTERVAL, players);
        }
        assertEquals(Exchange.Result.OK, exchange.goPublic(owner, "FULL", 0, 20, 50));
        assertEquals(Exchange.Result.OK, exchange.buy(buyer, "FULL", 10));
        long bookPrice = (long) Math.max(Market.MIN_CENTS, Math.floor(co.bookPerShare()));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(third, "FULL", true, 2, bookPrice));
        assertTrue(exchange.ledger().total(Ledger.Line.IN_ORDER_BOOK) > 0);
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(buyer, "FULL", false, 2, bookPrice));

        for (int d = 0; d < PensionFund.HUMANS_FIRST_DAYS + 3; d++) {
            TestCompanies.checkedDay(exchange, players);
            TestCompanies.grantRaises(exchange, owner);
        }

        // Enacted luxury tax, Shop purchase, and bank card payment.
        exchange.enact(Ministry.Measure.LUXURY_TAX);
        Luxury club = TestCompanies.luxury("emerald_club");
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(buyer, club.id(), exchange.luxuryTotal(club)));
        assertEquals(Exchange.Result.OK, exchange.orderCard(buyer));
        assertEquals(Exchange.Result.OK, exchange.payByCard(buyer, 1, buyer, "Buyer", 5));

        for (int d = 0; d < Ministry.NOTICE_DAYS + 2; d++) {
            TestCompanies.checkedDay(exchange, players);
            TestCompanies.grantRaises(exchange, owner);
        }
        TestCompanies.assertBooksBalance(exchange, "after full production economy");

        Ledger ledger = exchange.ledger();
        for (Ledger.Line line : List.of(Ledger.Line.FOUNDING_FEES, Ledger.Line.COMPANY_EARNINGS, Ledger.Line.COMPANY_WAGES,
                Ledger.Line.COMPANY_LOSSES, Ledger.Line.LOANS_LENT, Ledger.Line.LOAN_INTEREST, Ledger.Line.LOANS_REPAID,
                Ledger.Line.LISTING_FEES, Ledger.Line.GROWTH_FEES, Ledger.Line.PENSION_INVESTED,
                Ledger.Line.POLICY_LEVIES, Ledger.Line.TAX, Ledger.Line.LUXURIES,
                Ledger.Line.CARD_FEES, Ledger.Line.CARD_PAYMENTS, Ledger.Line.FEES)) {
            assertTrue(ledger.total(line) > 0, line + " should be positive after full economy run");
        }
        assertTrue(exchange.traderBook().total(Ledger.Line.HIRED_WAGES) + exchange.traderBook().total(Ledger.Line.WAGES_EARNED) > 0,
                "trader book should record wages paid");
    }

    @Test
    void aRefusedBorrowedOrderRecordsNothing() {
        Exchange exchange = funded(1);
        List<Long> before = Arrays.stream(Ledger.Line.values()).map(exchange.ledger()::total).toList();
        assertEquals(Exchange.Result.MARGIN_REQUIRED, exchange.marginBuy(ALICE, "PAGE", 50));
        assertEquals(Exchange.Result.MARGIN_REQUIRED, exchange.sellShort(ALICE, "PAGE", 50));
        assertEquals(before, Arrays.stream(Ledger.Line.values()).map(exchange.ledger()::total).toList());
    }

    @Test
    void aShortSaleAndABuyAreNeitherCreatedNorRemoved() {
        Exchange exchange = funded(1000);
        exchange.buy(ALICE, "CROP", 10);
        exchange.sellShort(BOB, "IRON", 5);
        assertEquals(0, exchange.ledger().netCreated(), "nothing has closed yet");
        assertTrue(exchange.ledger().total(Ledger.Line.FEES) > 0);
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void anOldWorldOpensItsLedgerExactlyBalanced() {
        Exchange exchange = funded(1000);
        exchange.buy(ALICE, "CROP", 10);
        exchange.sell(ALICE, "CROP", 4);
        exchange.sellShort(BOB, "IRON", 5);
        exchange.withdraw(BOB, 100);
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        json.remove("ledger");

        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        Ledger ledger = loaded.ledger();
        assertEquals(0, loaded.ledgerMismatch());
        assertBooksBalance(loaded, List.of(ALICE, BOB), "after opening");
        assertEquals(190_000, ledger.total(Ledger.Line.EARLIER_DEPOSITS), "deposits less withdrawals come from the accounts");
        assertEquals(190_000, ledger.vault());
        assertEquals(exchange.account(ALICE).realized(), ledger.total(Ledger.Line.EARLIER_PROFIT));
        assertEquals(exchange.account(ALICE).feesPaid() + exchange.account(BOB).feesPaid(), ledger.total(Ledger.Line.FEES));
        assertEquals(0, ledger.total(Ledger.Line.DEPOSITED));

        loaded.buy(ALICE, "CROP", 3);
        assertBooksBalance(loaded, List.of(ALICE, BOB), "after trading on");
    }

    @Test
    void theLedgerAndItsStatementsSurviveSaving() {
        Exchange exchange = funded(1000);
        exchange.buy(ALICE, "CROP", 10);
        for (int i = 0; i < Market.STEPS_PER_DAY * 15; i++) {
            exchange.step(true);
        }
        JsonElement json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        for (Ledger.Line line : Ledger.Line.values()) {
            assertEquals(exchange.ledger().total(line), loaded.ledger().total(line), line.id());
        }
        assertEquals(exchange.ledger().statements(), loaded.ledger().statements());
        assertEquals(2, loaded.ledger().latest().orElseThrow().week());
        assertEquals(0, loaded.ledgerMismatch());
    }

    @Test
    void theWeeklyStatementAddsUp() {
        Exchange exchange = funded(1000);
        exchange.buy(ALICE, "CROP", 50);
        exchange.sellShort(BOB, "IRON", 5);
        exchange.withdraw(ALICE, 100);
        assertTrue(exchange.ledger().latest().isEmpty());
        assertFalse(exchange.takeNewStatement());
        for (int i = 0; i < Market.STEPS_PER_DAY * 7; i++) {
            exchange.step(true);
        }
        assertTrue(exchange.takeNewStatement());
        assertFalse(exchange.takeNewStatement());
        Ledger.Statement statement = exchange.ledger().latest().orElseThrow();
        assertEquals(1, statement.week());
        assertTrue(statement.valued());
        assertEquals(exchange.account(ALICE).balance() + exchange.account(BOB).balance(), statement.cash());
        assertEquals(190_000, statement.vault());
        assertEquals(statement.cash() + statement.positions() + statement.debts(), statement.promises());
        // Everything made up is either already created or a paper gain on what's still open.
        assertEquals(statement.netCreated() + statement.positions() - statement.line(Ledger.Line.TIED_UP) + statement.debts(), statement.conjured());
        assertEquals(0, statement.conjuredChange(), "there's nothing to compare the first statement with");
        assertTrue(exchange.market().news().stream().anyMatch(item -> item.id().equals(statement.minister())), "the Minister comments in the news");
    }

    @Test
    void onlyTheLastFewStatementsAreKept() {
        Exchange exchange = funded(10);
        for (int i = 0; i < Market.STEPS_PER_DAY * 7 * (Ledger.STATEMENT_HISTORY + 3); i++) {
            exchange.step(true);
        }
        assertEquals(Ledger.STATEMENT_HISTORY, exchange.ledger().statements().size());
        assertEquals(Ledger.STATEMENT_HISTORY + 3, exchange.ledger().latest().orElseThrow().week());
    }

    @Test
    void anEmptyExchangeHasAnIdleMinister() {
        Exchange exchange = TestCompanies.exchange(3);
        for (int i = 0; i < Market.STEPS_PER_DAY * 7; i++) {
            exchange.step(true);
        }
        assertTrue(exchange.ledger().latest().orElseThrow().minister().startsWith("minister_idle_"));
    }

    @Test
    void everyMinisterLineExists() throws IOException {
        try (InputStreamReader reader = new InputStreamReader(Objects.requireNonNull(
                ExchangeTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            JsonObject lang = JsonParser.parseReader(reader).getAsJsonObject();
            for (String state : Ledger.MINISTER_STATES) {
                for (int line = 0; line < Ledger.MINISTER_LINES; line++) {
                    assertTrue(lang.has("emeraldstreet.news.minister_" + state + "_" + line), state + " " + line);
                }
            }
        }
    }

    private static Exchange withTraders(long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        return exchange;
    }

    private static void run(Exchange exchange, int steps) {
        for (int i = 0; i < steps; i++) {
            exchange.step(exchange.market().currentStep() % Market.STEPS_PER_DAY < Market.STEPS_PER_DAY / 2);
        }
    }

    private static long totalTraded(Exchange exchange) {
        return exchange.traders().stream().mapToLong(trader -> exchange.account(trader.id()).feesPaid()).sum();
    }

    @Test
    void tradersStayAwayUnlessTheServerWantsThem() {
        Exchange exchange = TestCompanies.exchange(1);
        run(exchange, 100);
        assertTrue(exchange.traders().isEmpty());
    }

    @Test
    void theMixOfTradersIsFixedAndTheirNamesCantBePlayers() {
        Exchange exchange = withTraders(2);
        run(exchange, 1);
        assertEquals(8, exchange.traders().size());
        Map<Trader.Personality, Long> mix = exchange.traders().stream().collect(Collectors.groupingBy(Trader::personality, Collectors.counting()));
        assertEquals(Map.of(Trader.Personality.TREND_CHASER, 2L, Trader.Personality.RUMOR_BELIEVER, 2L,
                Trader.Personality.VALUE_INVESTOR, 3L, Trader.Personality.PERMABEAR, 1L), mix);
        assertEquals(8, exchange.traders().stream().map(Trader::name).distinct().count());
        assertTrue(exchange.traders().stream().allMatch(trader -> trader.name().contains(" ")), "a Minecraft name has no spaces");
    }

    @Test
    void everyPersonalityGetsAroundToTrading() {
        Exchange exchange = withTraders(3);
        run(exchange, 60 * Market.STEPS_PER_DAY);
        for (Trader trader : exchange.traders()) {
            assertTrue(exchange.account(trader.id()).feesPaid() > 0, trader.personality() + " never traded");
        }
    }

    @Test
    void tradersMoneyStaysOutOfThePlayersLedger() {
        Exchange exchange = withTraders(4);
        exchange.deposit(ALICE, 100);
        run(exchange, 60 * Market.STEPS_PER_DAY);
        assertTrue(totalTraded(exchange) > 0);
        assertEquals(0, exchange.ledgerMismatch());
        Ledger ledger = exchange.ledger();
        assertEquals(10_000, ledger.total(Ledger.Line.DEPOSITED), "only Alice has deposited");
        assertEquals(0, ledger.total(Ledger.Line.FEES));
        assertEquals(0, ledger.netCreated());
        assertEquals(10_000, exchange.audit().promises(), "the exchange owes real emeralds only to players");
        assertTrue(exchange.traderBook().total(Ledger.Line.DEPOSITED) > 0);
        assertTrue(exchange.traderBook().total(Ledger.Line.FEES) > 0);
    }

    @Test
    void theBooksBalanceWithPlayersAndTradersThroughEverything() {
        Exchange exchange = withTraders(5);
        List<String> tickers = TestCompanies.ALL.stream().map(Company::ticker).toList();
        List<String> events = TestCompanies.EVENTS.stream().map(MarketEvent::id).toList();
        exchange.deposit(ALICE, 400);
        Random random = new Random(7);
        for (int action = 0; action < 4000; action++) {
            String ticker = tickers.get(random.nextInt(tickers.size()));
            switch (random.nextInt(6)) {
                case 0 -> exchange.marginBuy(ALICE, ticker, 1 + random.nextInt(20));
                case 1 -> exchange.sell(ALICE, ticker, Math.max(1, exchange.account(ALICE).shares(ticker)));
                case 2 -> exchange.market().trigger(events.get(random.nextInt(events.size())));
                default -> run(exchange, 1);
            }
            assertEquals(0, exchange.ledgerMismatch(), "after action " + action);
            if (action == 3000) {
                exchange.syncCompanies(TestCompanies.ALL.stream().filter(company -> !company.ticker().equals("CROP")).toList(), true);
                tickers = tickers.stream().filter(name -> !name.equals("CROP")).toList();
                assertEquals(0, exchange.ledgerMismatch(), "after a delisting");
            }
        }
    }

    /** Reversion, noise and fair value are the same with and without traders, so whatever's left over in the gap between the prices is theirs. */
    @Test
    void tradersNeverMoveAPriceMoreThanTheCapInAnHour() {
        Exchange with = withTraders(6);
        Exchange without = TestCompanies.exchange(6);
        for (Company company : TestCompanies.ALL) {
            assertTrue(Math.abs(with.market().stock(company.ticker()).logPrice - without.market().stock(company.ticker()).logPrice) < 1e-12);
        }
        Map<String, Double> lastGap = new HashMap<>();
        double largest = 0;
        for (int step = 0; step < 90 * Market.STEPS_PER_DAY; step++) {
            long reportsBefore = with.market().reports().size() == 0 ? -1 : with.market().reports().getLast().step();
            run(with, 1);
            run(without, 1);
            boolean reported = !with.market().reports().isEmpty() && with.market().reports().getLast().step() != reportsBefore;
            for (Company company : TestCompanies.ALL) {
                String ticker = company.ticker();
                double gap = with.market().stock(ticker).logPrice - without.market().stock(ticker).logPrice;
                double previous = lastGap.getOrDefault(ticker, 0.0);
                if (!reported) {
                    double move = Math.abs(gap - (1 - Market.REVERSION) * previous);
                    largest = Math.max(largest, move);
                    assertTrue(move <= TraderDesk.MAX_HOUR_MOVE + 1e-9, ticker + " moved " + move + " on step " + step);
                }
                lastGap.put(ticker, gap);
            }
        }
        assertTrue(largest > 0, "they should have traded");
    }

    @Test
    void tradersLeaveACompanyAloneIfOneShareWouldMoveItPastTheCap() {
        Exchange exchange = withTraders(8);
        // No shipped company's share is that dear, so this one is made up: 200 emeralds a share.
        assertEquals(List.of(), exchange.syncCompanies(plus(company("GOLD", 20_000)), true));
        run(exchange, 60 * Market.STEPS_PER_DAY);
        assertTrue(1 / exchange.market().stock("GOLD").company().depthShares() > TraderDesk.MAX_ORDER_MOVE);
        for (Trader trader : exchange.traders()) {
            assertEquals(0, exchange.account(trader.id()).shares("GOLD"));
        }
    }

    @Test
    void aReloadedWorldTradesExactlyTheSame() {
        Exchange original = withTraders(9);
        run(original, 20 * Market.STEPS_PER_DAY);
        JsonElement saved = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, original).getOrThrow();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow());
        loaded.setTraders(true, true);
        run(original, 20 * Market.STEPS_PER_DAY);
        run(loaded, 20 * Market.STEPS_PER_DAY);
        for (Trader trader : original.traders()) {
            assertEquals(original.account(trader.id()).balance(), loaded.account(trader.id()).balance(), trader.name());
        }
        for (Company company : TestCompanies.ALL) {
            assertEquals(original.market().stock(company.ticker()).logPrice, loaded.market().stock(company.ticker()).logPrice, 1e-9);
        }
        assertEquals(0, loaded.ledgerMismatch());
    }

    @Test
    void aSaveFromBeforeTradersStillLoads() {
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, funded(100)).getOrThrow().getAsJsonObject();
        json.remove("trader_desk");
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertTrue(loaded.traders().isEmpty());
        loaded.setTraders(true, true);
        run(loaded, 30);
        assertEquals(8, loaded.traders().size());
        assertEquals(0, loaded.ledgerMismatch());
    }

    @Test
    void everyShippedTraderFileIsReadByTheTests() throws Exception {
        java.io.File folder = new java.io.File(Objects.requireNonNull(getClass().getResource("/data/emeraldstreet/emeraldstreet/trader")).toURI());
        Set<String> files = Arrays.stream(Objects.requireNonNull(folder.list())).map(name -> "emeraldstreet:" + name.replace(".json", "")).collect(Collectors.toSet());
        assertEquals(files, TestCompanies.TRADERS.keySet());
    }

    @Test
    void tradersAreWhoTheirFilesSay() {
        Exchange exchange = withTraders(11);
        run(exchange, 1);
        for (Trader trader : exchange.traders()) {
            TraderProfile profile = TestCompanies.TRADERS.get(trader.key());
            assertEquals(profile.name(), trader.name());
            assertEquals(profile.personality(), trader.personality());
            assertEquals(profile.name(), exchange.account(trader.id()).name());
        }
    }

    @Test
    void theSameFileGivesADifferentTraderInEachWorld() {
        Exchange one = withTraders(12);
        Exchange two = withTraders(13);
        run(one, 1);
        run(two, 1);
        Trader first = one.traders().getFirst();
        Trader second = two.traders().stream().filter(trader -> trader.key().equals(first.key())).findFirst().orElseThrow();
        assertFalse(first.id().equals(second.id()));
        assertFalse(first.positionShare == second.positionShare && first.lookback == second.lookback);
    }

    private static TraderProfile parseTrader(String json) {
        return TraderProfile.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(json)).result().orElse(null);
    }

    @Test
    void aFileCanOnlySetHabitsInsideTheRangeTheyreDrawnFrom() {
        TraderProfile set = parseTrader("""
                {"name": "Test Trader", "personality": "trend_chaser", "stake": 300, "position_share": 0.2, "lookback": 10, "threshold": 0.03,
                 "hold": 20, "attention": 0.6, "value_margin": 0.1}""");
        assertTrue(set != null);
        Trader trader = new Trader(UUID.randomUUID(), "test:trader", set, 0);
        assertEquals(300 * Money.CENTS_PER_EMERALD, trader.stakeCents);
        assertEquals(0.2, trader.positionShare);
        assertEquals(10, trader.lookback);
        assertEquals(0.03, trader.threshold);
        assertEquals(20, trader.hold);
        assertEquals(0.6, trader.attention);
        assertEquals(0.1, trader.valueMargin);
        assertNull(parseTrader("{\"name\": \"Test Trader\", \"personality\": \"trend_chaser\", \"position_share\": 0.5}"));
        assertNull(parseTrader("{\"name\": \"Test Trader\", \"personality\": \"trend_chaser\", \"stake\": 100000}"));
        assertNull(parseTrader("{\"name\": \"Test Trader\", \"personality\": \"trend_chaser\", \"hold\": 1}"));
        assertNull(parseTrader("{\"name\": \"Notch\", \"personality\": \"trend_chaser\"}"), "a name without a space could be a player's");
        assertNull(parseTrader("{\"name\": \"A Very Long Trader Name Indeed\", \"personality\": \"trend_chaser\"}"));
        assertNull(parseTrader("{\"name\": \"Test Trader\", \"personality\": \"insider\"}"));
        Trader drawn = new Trader(UUID.randomUUID(), "test:drawn", TraderProfile.of("Test Trader", Trader.Personality.VALUE_INVESTOR), 0);
        assertTrue(drawn.stakeCents >= TraderProfile.MIN_STAKE * Money.CENTS_PER_EMERALD && drawn.stakeCents <= TraderProfile.MAX_STAKE * Money.CENTS_PER_EMERALD);
    }

    /** Runs until this trader holds something, so that retiring it has something to close. */
    private static Trader someoneHolding(Exchange exchange) {
        for (int hour = 0; hour < 60 * Market.STEPS_PER_DAY; hour++) {
            run(exchange, 1);
            for (Trader trader : exchange.traders()) {
                if (exchange.margin(trader.id()).exposure() > 0) {
                    return trader;
                }
            }
        }
        throw new AssertionError("nobody traded");
    }

    @Test
    void aTraderWhoseFileIsRemovedClosesUpAndDropsOutOfSight() {
        Exchange exchange = withTraders(14);
        Trader leaving = someoneHolding(exchange);
        Map<String, TraderProfile> without = new LinkedHashMap<>(TestCompanies.TRADERS);
        without.remove(leaving.key());
        exchange.syncTraders(without, true);
        assertTrue(exchange.retired(leaving));
        long weeks = leaving.record().weeksTraded();
        run(exchange, 14 * Market.STEPS_PER_DAY);
        assertEquals(0, exchange.margin(leaving.id()).exposure(), "it closes everything it held");
        assertEquals(weeks, leaving.record().weeksTraded(), "its record stops");
        for (Rankings.Board board : exchange.rankings().boards()) {
            assertTrue(board.entries().stream().noneMatch(entry -> entry.player().equals(leaving.id())));
        }
        long fees = exchange.account(leaving.id()).feesPaid();
        run(exchange, 7 * Market.STEPS_PER_DAY);
        assertEquals(fees, exchange.account(leaving.id()).feesPaid(), "it doesn't trade again");
        assertEquals(8, exchange.traders().size());
        assertEquals(0, exchange.ledgerMismatch());

        exchange.syncTraders(TestCompanies.TRADERS, true);
        assertFalse(exchange.retired(leaving));
        run(exchange, 1);
        assertEquals(8, exchange.traders().size(), "it comes back as the same trader");
    }

    @Test
    void aDisabledFileRetiresItsTraderAndANewFileIsHired() {
        Exchange exchange = withTraders(15);
        run(exchange, 1);
        Map<String, TraderProfile> changed = new LinkedHashMap<>(TestCompanies.TRADERS);
        String first = changed.keySet().iterator().next();
        TraderProfile old = changed.get(first);
        changed.put(first, new TraderProfile(old.name(), old.personality(), false, old.stake(), old.positionShare(), old.lookback(), old.threshold(),
                old.hold(), old.attention(), old.valueMargin(), old.look()));
        changed.put("test:newcomer", TraderProfile.of("New Comer", Trader.Personality.VALUE_INVESTOR));
        exchange.syncTraders(changed, true);
        run(exchange, 1);
        assertEquals(9, exchange.traders().size());
        assertTrue(exchange.retired(exchange.traders().stream().filter(trader -> trader.key().equals(first)).findFirst().orElseThrow()));
        Trader newcomer = exchange.traders().stream().filter(trader -> trader.key().equals("test:newcomer")).findFirst().orElseThrow();
        assertEquals("New Comer", exchange.account(newcomer.id()).name());
        assertTrue(exchange.account(newcomer.id()).balance() > 0);
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void aLoadWithAnErrorRetiresNobody() {
        Exchange exchange = withTraders(16);
        run(exchange, 1);
        exchange.syncTraders(Map.of(), false);
        assertTrue(exchange.traders().stream().noneMatch(exchange::retired));
    }

    @Test
    void aRenamedOrChangedFileKeepsItsTrader() {
        Exchange exchange = withTraders(17);
        Trader trader = someoneHolding(exchange);
        UUID id = trader.id();
        Map<String, TraderProfile> changed = new LinkedHashMap<>(TestCompanies.TRADERS);
        Trader.Personality other = trader.personality() == Trader.Personality.PERMABEAR ? Trader.Personality.VALUE_INVESTOR : Trader.Personality.PERMABEAR;
        changed.put(trader.key(), TraderProfile.of("Renamed Person", other));
        exchange.syncTraders(changed, true);
        assertEquals(id, trader.id());
        assertEquals("Renamed Person", exchange.account(id).name());
        assertEquals(other, trader.personality());
        run(exchange, Market.STEPS_PER_DAY);
        assertEquals(0, exchange.ledgerMismatch());
    }

    /** Traders saved before there were files have no key. Each file adopts one of the same personality, which keeps its account. */
    @Test
    void tradersHiredBeforeFilesAreAdoptedByThem() {
        Exchange original = withTraders(18);
        run(original, 3 * Market.STEPS_PER_DAY);
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, original).getOrThrow().getAsJsonObject();
        for (JsonElement trader : json.getAsJsonObject("trader_desk").getAsJsonArray("traders")) {
            trader.getAsJsonObject().remove("key");
            trader.getAsJsonObject().addProperty("name", "Old Name");
        }
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        loaded.setTraders(true, true);
        Set<UUID> before = original.traders().stream().map(Trader::id).collect(Collectors.toSet());
        run(loaded, 1);
        assertEquals(8, loaded.traders().size(), "nobody new is hired");
        assertEquals(before, loaded.traders().stream().map(Trader::id).collect(Collectors.toSet()));
        for (Trader trader : loaded.traders()) {
            assertEquals(TestCompanies.TRADERS.get(trader.key()).personality(), trader.personality());
            assertEquals(TestCompanies.TRADERS.get(trader.key()).name(), loaded.account(trader.id()).name());
            assertFalse(loaded.retired(trader));
        }
    }

    @Test
    void aBustTraderKeepsItsNameAndItsRecordAndMakesTheNews() {
        Exchange exchange = withTraders(10);
        run(exchange, 1);
        Trader trader = exchange.traders().getFirst();
        Account account = exchange.account(trader.id());
        long stake = account.balance();
        account.addIncome(-stake);
        // The same amount has to leave its book, or this test's own theft would look like a bug.
        exchange.traderBook().add(Ledger.Line.INTEREST, stake);
        for (int i = 0; i < 48 && trader.record().bankruptcies() == 0; i++) {
            run(exchange, 1);
        }
        assertEquals(1, trader.record().bankruptcies());
        assertTrue(exchange.margin(trader.id()).value() > 0, "it's been given another stake");
        assertTrue(exchange.market().news().stream().anyMatch(news -> news.id().startsWith("trader_bust_") && news.args().contains(trader.name())));
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void aTraderCanNeverTakeOutRealEmeralds() {
        Exchange exchange = withTraders(11);
        run(exchange, 30 * Market.STEPS_PER_DAY);
        assertEquals(0, exchange.ledger().total(Ledger.Line.WITHDRAWN));
        assertEquals(0, exchange.traderBook().total(Ledger.Line.WITHDRAWN));
    }

    @Test
    void tradersCompeteInTheRankingsUntilHidden() {
        Exchange exchange = withTraders(12);
        exchange.deposit(ALICE, 10);
        exchange.account(ALICE).setName("Alice");
        int weeks = 0;
        while (exchange.traders().stream().mapToLong(trader -> trader.record().employeeOfTheWeek()).sum() == 0 && weeks++ < 20) {
            run(exchange, Exchange.DIVIDEND_INTERVAL);
        }
        assertTrue(exchange.traders().stream().mapToLong(trader -> trader.record().employeeOfTheWeek()).sum() > 0, "a trader should win a week eventually");
        assertTrue(exchange.traders().stream().allMatch(trader -> trader.record().weeksTraded() > 0));
        assertEquals(9, exchange.rankings().board(Rankings.RICHEST).entries().size());

        exchange.setTraders(true, false);
        assertEquals(List.of("Alice"), exchange.rankings().board(Rankings.RICHEST).entries().stream().map(Rankings.Entry::name).toList());
        long fees = totalTraded(exchange);
        int newsBefore = (int) exchange.market().news().stream().filter(news -> news.id().startsWith("trader_")).count();
        run(exchange, Exchange.DIVIDEND_INTERVAL);
        assertTrue(totalTraded(exchange) > fees, "hidden traders keep trading");
        assertTrue(exchange.market().news().stream().filter(news -> news.id().startsWith("trader_")).count() <= newsBefore, "but stay out of the news");
    }

    @Test
    void turningTradersOffClosesTheirPositionsAndKeepsThemStill() {
        Exchange exchange = withTraders(13);
        run(exchange, 30 * Market.STEPS_PER_DAY);
        exchange.setTraders(false, true);
        run(exchange, 20 * Market.STEPS_PER_DAY);
        for (Trader trader : exchange.traders()) {
            assertEquals(0, exchange.margin(trader.id()).exposure(), trader.name() + " should have closed everything");
        }
        long fees = totalTraded(exchange);
        run(exchange, 10 * Market.STEPS_PER_DAY);
        assertEquals(fees, totalTraded(exchange));
        assertTrue(exchange.rankings().board(Rankings.RICHEST).entries().isEmpty());
        exchange.setTraders(true, true);
        run(exchange, 30 * Market.STEPS_PER_DAY);
        assertTrue(totalTraded(exchange) > fees, "they can come back");
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void tradersHeadlinesAreRareAndNeverReachChat() {
        Exchange exchange = withTraders(14);
        Set<String> seen = new HashSet<>();
        long last = -100;
        for (int i = 0; i < 90 * Market.STEPS_PER_DAY; i++) {
            List<String> before = exchange.market().news().stream().map(News::id).toList();
            for (News news : exchange.step(i % Market.STEPS_PER_DAY < Market.STEPS_PER_DAY / 2)) {
                assertFalse(news.id().startsWith("trader_"), "the step's headlines go to chat");
            }
            for (News news : exchange.market().news()) {
                if (news.id().startsWith("trader_") && !news.id().startsWith("trader_bust_") && news.step() > last) {
                    assertTrue(news.step() - last >= TraderDesk.HOURS_BETWEEN_HEADLINES, "too many headlines");
                    last = news.step();
                    seen.add(news.id());
                }
            }
        }
        assertFalse(seen.isEmpty(), "large trades should make the news sometimes");
    }

    @Test
    void everyTraderHeadlineHasText() throws IOException {
        try (InputStream stream = ExchangeTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")) {
            JsonObject lang = JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(stream))).getAsJsonObject();
            for (String kind : TraderDesk.HEADLINE_KINDS) {
                for (int line = 0; line < TraderDesk.HEADLINE_LINES; line++) {
                    assertTrue(lang.has("emeraldstreet.news.trader_" + kind + "_" + line), kind + " " + line);
                }
            }
        }
    }

    @Test
    void statementGovernmentNetIncludesGrowthFeesWithoutDoubleCounting() {
        Exchange exchange = funded(5_000);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, ALICE, "quarry", "Rock Co"));
        TestCompanies.earn(exchange, ALICE, 500 * Money.CENTS_PER_EMERALD);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(ALICE, 100 * Money.CENTS_PER_EMERALD));
        endWeek(exchange);

        Ledger.Statement stmt = exchange.ledger().latest().orElseThrow();
        long growthFees = stmt.line(Ledger.Line.GROWTH_FEES);
        assertTrue(growthFees > 0, "growth fee should be recorded on ledger");
        assertEquals(-(exchange.treasury().balance() - exchange.treasury().fund()), stmt.governmentNet(),
                "statement governmentNet must match Treasury net position including growth fees");
        long partitioned = stmt.line(Ledger.Line.TRADES_WON) - stmt.line(Ledger.Line.TRADES_LOST)
                + stmt.line(Ledger.Line.DIVIDENDS_PAID) - stmt.line(Ledger.Line.DIVIDENDS_OWED)
                - stmt.line(Ledger.Line.INTEREST)
                + stmt.line(Ledger.Line.DELISTING_GAINS) - stmt.line(Ledger.Line.DELISTING_LOSSES)
                + stmt.line(Ledger.Line.BANKRUPTCY_GAINS) - stmt.line(Ledger.Line.BANKRUPTCY_LOSSES)
                + stmt.line(Ledger.Line.SPLIT_GAINS) - stmt.line(Ledger.Line.SPLIT_LOSSES)
                + stmt.line(Ledger.Line.EARLIER_PROFIT)
                + stmt.companyNet() + stmt.governmentNet()
                - stmt.line(Ledger.Line.LUXURIES) - stmt.line(Ledger.Line.CARD_FEES);
        assertEquals(stmt.netCreated(), partitioned, "companyNet and governmentNet must not double-count growth fees");
    }

    @Test
    void ledgerMismatchDetectsCompanyVaultDiscrepancy() {
        Exchange exchange = funded(5_000);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, ALICE, "quarry", "Rock Co"));
        assertEquals(0, exchange.ledgerMismatch());
        exchange.company(ALICE).orElseThrow().addToVault(123);
        assertEquals(123, exchange.ledgerMismatch());
    }

    @Test
    void pendingActivityReturnsZeroForUnknownTicker() {
        Exchange exchange = TestCompanies.exchange(1);
        assertEquals(0.0, exchange.market().pendingActivity("NOPE"));
    }

    /** Advances to the next midnight and returns the news published on that step. */
    private static List<News> stepToMidnight(Exchange exchange) {
        long steps = Market.STEPS_PER_DAY - Math.floorMod(exchange.market().currentStep(), Market.STEPS_PER_DAY);
        List<News> news = List.of();
        for (int i = 0; i < steps; i++) {
            news = exchange.step(false);
        }
        return news;
    }

    @Test
    void aCompanyWhoseFairValueFallsFarEnoughFilesForBankruptcyAndRelistsFresh() {
        Exchange exchange = funded(5_000);
        exchange.deposit(BOB, 5_000);
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, "ENDR", 5));
        assertEquals(Exchange.Result.OK, exchange.sellShort(BOB, "ENDR", 5));
        assertEquals(Exchange.Result.OK, exchange.placeOrder(ALICE, PendingOrder.Type.LIMIT_BUY, "ENDR", 5, 1000));
        assertEquals(Exchange.Result.OK, exchange.setFavourite(ALICE, "ENDR", true));
        assertEquals(Exchange.Result.OK, exchange.setAlert(ALICE, "ENDR", 5000));
        double originalDepth = exchange.market().stock("ENDR").company().depthShares();

        // Crash cumulative fair value past 1/25 (-2 * SPLIT_LOG) and price alongside it.
        Market.Stock endr = exchange.market().stock("ENDR");
        endr.logFair = Math.log(endr.company().startCents()) + Market.BANKRUPTCY_LOG - 0.3;
        endr.logPrice = Math.log(endr.company().startCents()) + Market.BANKRUPTCY_LOG - 0.2;
        long aliceBefore = exchange.account(ALICE).balance();
        long bobBefore = exchange.account(BOB).balance();

        List<News> news = stepToMidnight(exchange);
        assertTrue(news.stream().anyMatch(item -> item.id().equals("bankrupt") && item.args().equals(List.of("ENDR"))), news.toString());
        assertNull(exchange.market().stock("ENDR"), "bankrupt stock should leave the board");
        assertTrue(exchange.market().isRestructuring("ENDR"));
        assertEquals(0, exchange.account(ALICE).shares("ENDR"));
        assertEquals(0, exchange.account(BOB).shares("ENDR"));
        assertTrue(exchange.account(ALICE).orders().isEmpty(), "pending orders cancelled on bankruptcy");
        assertFalse(exchange.account(ALICE).favourites().contains("ENDR"));
        assertTrue(exchange.account(ALICE).alerts().isEmpty());
        assertTrue(exchange.account(ALICE).balance() > aliceBefore, "long receives liquidation value");
        assertTrue(exchange.account(BOB).balance() < bobBefore, "short pays liquidation value to close");
        assertTrue(exchange.account(ALICE).takeNotices().stream().anyMatch(n -> n.key().equals("bankrupt_paid")));
        assertTrue(exchange.account(BOB).takeNotices().stream().anyMatch(n -> n.key().equals("bankrupt_owed")));
        assertTrue(exchange.ledger().total(Ledger.Line.BANKRUPTCY_LOSSES) > 0, "Alice's bankruptcy loss recorded");
        assertTrue(exchange.ledger().total(Ledger.Line.BANKRUPTCY_GAINS) > 0, "Bob's bankruptcy gain recorded");
        assertEquals(0, exchange.ledgerMismatch());

        // Stays off the board for RESTRUCTURING_DAYS - 1 days, then relists fresh on day RESTRUCTURING_DAYS.
        for (int day = 1; day < Market.RESTRUCTURING_DAYS; day++) {
            stepToMidnight(exchange);
            assertNull(exchange.market().stock("ENDR"), "still restructuring on day " + day);
        }
        List<News> relistNews = stepToMidnight(exchange);
        assertTrue(relistNews.stream().anyMatch(item -> item.id().equals("relisted") && item.args().equals(List.of("ENDR"))), relistNews.toString());
        Market.Stock fresh = exchange.market().stock("ENDR");
        assertNotNull(fresh, "company should relist after restructuring cooldown");
        assertFalse(exchange.market().isRestructuring("ENDR"));
        assertEquals(0, fresh.company().splits());
        assertFalse(fresh.distressed());
        assertEquals(fresh.company().startCents(), fresh.midCents());
        assertEquals(originalDepth, fresh.company().depthShares(), 1e-6);
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void pushingAPriceDownDoesNotForceBankruptcyAndPumpingDoesNotStopIt() {
        Exchange exchange = funded(10_000);
        Market.Stock page = exchange.market().stock("PAGE");
        // Price way below 1/25, but fair value still healthy at start: must NOT go bankrupt.
        page.logPrice = Math.log(page.company().startCents()) + Market.BANKRUPTCY_LOG - 0.5;
        stepToMidnight(exchange);
        assertNotNull(exchange.market().stock("PAGE"), "low price alone must not trigger bankruptcy");

        // Now fair value collapses below 1/25 while price is pumped above start: MUST go bankrupt.
        page = exchange.market().stock("PAGE");
        page.logFair = Math.log(page.company().startCents()) - page.company().splits() * Market.SPLIT_LOG + Market.BANKRUPTCY_LOG - 0.5;
        page.logPrice = Math.log(page.company().startCents()) + 0.5;
        stepToMidnight(exchange);
        assertNull(exchange.market().stock("PAGE"), "pumping price must not stop bankruptcy when fair value collapsed");
        assertTrue(exchange.market().isRestructuring("PAGE"));
    }

    @Test
    void distressWatchFollowsVisiblePriceOnlyAndClearsOnRecovery() {
        Exchange exchange = TestCompanies.exchange(1);
        Market.Stock deep = exchange.market().stock("DEEP");
        double startLog = Math.log(deep.company().startCents());

        // Fair value below 1/10 (but above 1/25) while visible price is near start: must NOT show distressed.
        deep.logFair = startLog + Market.DISTRESS_LOG - 0.2;
        deep.logPrice = startLog;
        List<News> news = stepToMidnight(exchange);
        assertFalse(exchange.market().stock("DEEP").distressed(), "distress must not leak hidden fair value");
        assertTrue(news.stream().noneMatch(item -> item.id().equals("distressed")));

        // Visible price drops to 1/12 (below 1/10, above 1/25): reverse-splits and enters distress once.
        deep.logFair = startLog + Market.DISTRESS_LOG - 0.2;
        deep.logPrice = startLog - Math.log(12);
        news = stepToMidnight(exchange);
        assertTrue(exchange.market().stock("DEEP").distressed());
        assertEquals(1, news.stream().filter(item -> item.id().equals("distressed") && item.args().equals(List.of("DEEP"))).count());

        // Staying distressed on the next midnight must not spam headlines.
        news = stepToMidnight(exchange);
        assertTrue(exchange.market().stock("DEEP").distressed());
        assertTrue(news.stream().noneMatch(item -> item.id().equals("distressed")));

        // Recovering above 1/5 clears distress.
        deep = exchange.market().stock("DEEP");
        deep.logFair = startLog - deep.company().splits() * Market.SPLIT_LOG;
        deep.logPrice = startLog - deep.company().splits() * Market.SPLIT_LOG;
        stepToMidnight(exchange);
        assertFalse(exchange.market().stock("DEEP").distressed(), "recovery above 1/5 should clear creditor watch");
    }

    @Test
    void restructuringSurvivesSaveLoadAndDatapackSync() {
        Exchange exchange = funded(2_000);
        Market.Stock endr = exchange.market().stock("ENDR");
        endr.logFair = Math.log(endr.company().startCents()) + Market.BANKRUPTCY_LOG - 0.5;
        stepToMidnight(exchange);
        assertTrue(exchange.market().isRestructuring("ENDR"));

        // Save, reload, and sync with all companies: ENDR must stay in restructuring, not resurrect early.
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertNull(loaded.market().stock("ENDR"));
        assertTrue(loaded.market().isRestructuring("ENDR"));

        // Removing ENDR from datapacks while restructuring drops it cleanly.
        List<Company> withoutEndr = TestCompanies.ALL.stream().filter(c -> !c.ticker().equals("ENDR")).toList();
        loaded.syncCompanies(withoutEndr, true);
        assertFalse(loaded.market().isRestructuring("ENDR"));
        assertNull(loaded.market().stock("ENDR"));

        // Old save without "restructuring" or "distressed" fields still loads cleanly.
        json.getAsJsonObject("market").remove("restructuring");
        for (JsonElement stock : json.getAsJsonObject("market").getAsJsonArray("stocks")) {
            stock.getAsJsonObject().remove("distressed");
        }
        Exchange old = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertNotNull(old.market().stock("ENDR"));
        assertFalse(old.market().stock("ENDR").distressed());
    }

    @Test
    void companyStartPriceBoundsKeepDepthTradable() {
        JsonObject low = new JsonObject();
        low.addProperty("ticker", "TINY");
        low.addProperty("name", "Tiny");
        low.addProperty("start_price", 0.10);
        low.addProperty("volatility", 0.01);
        low.addProperty("beta", 1.0);
        low.addProperty("activity_target", 8.0);
        assertTrue(Company.CODEC.parse(JsonOps.INSTANCE, low).isError(), "start_price below 0.25E should fail validation");

        JsonObject high = low.deepCopy();
        high.addProperty("ticker", "HUGE");
        high.addProperty("start_price", 1000.0);
        assertTrue(Company.CODEC.parse(JsonOps.INSTANCE, high).isError(), "start_price above 500E should fail validation");

        JsonObject ok = low.deepCopy();
        ok.addProperty("ticker", "FINE");
        ok.addProperty("start_price", 500.0);
        Company parsed = Company.CODEC.parse(JsonOps.INSTANCE, ok).getOrThrow();
        assertTrue(parsed.withSplits(-2).depthShares() > 1.0, "even at 1/25 depth stays above 1 share");
    }
}
