package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.assertBooksBalance;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.dayGrantingRaises;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a trading post stocks, which the owner picks from the news of bull and bear markets. */
class ShelvesTest {
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final BusinessType POST = BusinessType.byId("trading_post");
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");

    /** A trading post with a full team of workers, and a manager if asked, hired in name order so that one seed has one team. */
    private static Exchange post(long seed, boolean manager) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.step(true);
        exchange.deposit(ALICE, 2200);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, POST.id(), "Corner Shop"));
        for (int i = 0; i < POST.teamSize(); i++) {
            assertEquals(Exchange.Result.OK, exchange.hire(ALICE, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER));
        }
        if (manager) {
            assertEquals(Exchange.Result.OK, exchange.hire(ALICE, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.MANAGER));
        }
        return exchange;
    }

    private static Shelves shelves(Exchange exchange) {
        return exchange.company(ALICE).orElseThrow().decision(Shelves.class).orElseThrow();
    }

    @Test
    void anOwnerWhoNeverChoosesSellsStaples() {
        Exchange exchange = post(1, false);
        assertEquals(Shelves.Goods.STAPLES, shelves(exchange).goods(), "the cautious default");
        for (int days = 0; days < 60; days++) {
            dayGrantingRaises(exchange, ALICE);
        }
        assertEquals(Shelves.Goods.STAPLES, shelves(exchange).goods());
        assertFalse(shelves(exchange).advice().given(), "nobody advises without a manager");
        assertTrue(exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS) > 0);
        assertBooksBalance(exchange, "after two months of staples");
    }

    @Test
    void goodsAreOnlyStockedByATradingPostsOwner() {
        Exchange exchange = post(2, false);
        assertEquals(Exchange.Result.NO_COMPANY, exchange.decide(BOB, new Shelves.Stock("luxuries")));
        exchange.deposit(BOB, 2000);
        foundCompany(exchange, BOB, COOP.id(), "Turnip Trust");
        assertEquals(Exchange.Result.NO_SHELVES, exchange.decide(BOB, new Shelves.Stock("luxuries")), "a co-op has no shelves");
        assertTrue(exchange.company(BOB).orElseThrow().decision(Shelves.class).isEmpty());
        assertEquals(Exchange.Result.UNKNOWN_GOODS, exchange.decide(ALICE, new Shelves.Stock("contraband")));
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Shelves.Stock("luxuries")));
        assertEquals(Shelves.Goods.LUXURIES, shelves(exchange).goods());
    }

    /** Luxuries are what move with the market, staples barely do, and in a calm market staples sell best. */
    @Test
    void luxuriesFollowTheMarketAndStaplesDont() {
        double bull = Market.Regime.BULL.trend;
        double bear = Market.Regime.BEAR.trend;
        assertTrue(Shelves.Goods.LUXURIES.sales(bull * PlayerCompany.TREND_SCALE) > 1.4);
        assertTrue(Shelves.Goods.LUXURIES.sales(bear * PlayerCompany.TREND_SCALE) < 0.5);
        assertEquals(1, Shelves.Goods.STAPLES.sales(bull * PlayerCompany.TREND_SCALE), 0.06);
        assertEquals(1, Shelves.Goods.STAPLES.sales(bear * PlayerCompany.TREND_SCALE), 0.07);
        for (Shelves.Goods goods : Shelves.Goods.values()) {
            assertTrue(goods.sales(0) <= Shelves.Goods.STAPLES.sales(0), goods.id());
        }
    }

    @Test
    void shelvesSurviveSavingAndAnOlderSaveSellsStaples() {
        Exchange exchange = post(4, true);
        exchange.decide(ALICE, new Shelves.Stock("general"));
        for (int days = 0; days < 10; days++) {
            dayGrantingRaises(exchange, ALICE);
        }
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        loaded.setTraders(true, true);
        assertEquals(shelves(exchange).goods(), shelves(loaded).goods());
        assertEquals(shelves(exchange).advice(), shelves(loaded).advice(), "the advice is saved");
        for (int i = 0; i < 30; i++) {
            dayGrantingRaises(exchange, ALICE);
            dayGrantingRaises(loaded, ALICE);
        }
        assertEquals(exchange.company(ALICE).orElseThrow().vaultCents(), loaded.company(ALICE).orElseThrow().vaultCents(), "a reloaded world trades the same");
        assertEquals(shelves(exchange).advice(), shelves(loaded).advice(), "and advises the same");

        for (var company : json.getAsJsonObject("companies").entrySet()) {
            company.getValue().getAsJsonObject().getAsJsonObject("shelves").getAsJsonObject("advice").addProperty("choice", 99);
        }
        Shelves badAdvice = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow())
                .company(ALICE).orElseThrow().decision(Shelves.class).orElseThrow();
        assertEquals(Advice.NONE, badAdvice.advice(), "out-of-range advice choice is dropped on load");

        for (var company : json.getAsJsonObject("companies").entrySet()) {
            company.getValue().getAsJsonObject().remove("shelves");
        }
        Shelves fresh = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow()).company(ALICE).orElseThrow().decision(Shelves.class).orElseThrow();
        assertEquals(Shelves.Goods.STAPLES, fresh.goods(), "a trading post from before shelves sells staples");
    }

    /** A manager changes nothing about what the shop earns, only what the owner hears. */
    @Test
    void aManagersAdviceChangesNothingByItself() {
        Exchange exchange = post(5, true);
        int advised = 0;
        for (int days = 0; days < 60; days++) {
            dayGrantingRaises(exchange, ALICE);
            Advice advice = shelves(exchange).advice();
            if (advice.given()) {
                advised++;
                assertTrue(advice.choice() < Shelves.Goods.values().length);
                assertFalse(advice.advisor().isEmpty());
            }
        }
        assertTrue(advised > 50, "a manager advises every day");
        assertEquals(Shelves.Goods.STAPLES, shelves(exchange).goods(), "and an owner who doesn't listen keeps staples");
    }

    /**
     * The point of the decision: with the same team and the same market, an owner who restocks on the news earns clearly more
     * than any goods kept blind, and every goods kept blind earns about what staples do. Following a manager pays too.
     */
    @Test
    void restockingOnTheNewsOutEarnsAnyFixedGoods() {
        int seeds = 8;
        int months = 12;
        double month = POST.capitalCents() * (double) months * seeds;
        double best = 0;
        double worst = Double.MAX_VALUE;
        double staples = 0;
        StringBuilder printed = new StringBuilder("Trading post, a month on capital:");
        for (Shelves.Goods goods : Shelves.Goods.values()) {
            long total = 0;
            for (long seed = 0; seed < seeds; seed++) {
                total += profit(post(seed, false), months, (exchange, regime) -> goods);
            }
            printed.append(String.format(Locale.ROOT, " %s %.1f%%", goods.id(), 100 * total / month));
            best = Math.max(best, total / month);
            worst = Math.min(worst, total / month);
            if (goods == Shelves.Goods.STAPLES) {
                staples = total / month;
            }
        }
        long total = 0;
        for (long seed = 0; seed < seeds; seed++) {
            total += profit(post(seed, false), months, ShelvesTest::onTheNews);
        }
        double reader = total / month;
        long staffed = 0;
        long advised = 0;
        for (long seed = 0; seed < seeds; seed++) {
            staffed += profit(post(seed, true), months, (exchange, regime) -> Shelves.Goods.STAPLES);
            advised += profit(post(seed, true), months, (exchange, regime) -> {
                Advice advice = shelves(exchange).advice();
                return advice.given() ? Shelves.Goods.values()[advice.choice()] : Shelves.Goods.STAPLES;
            });
        }
        System.out.println(printed.append(String.format(Locale.ROOT, ", restocking on the news %.1f%%; with a manager %.1f%%, following them %.1f%%",
                100 * reader, 100 * staffed / month, 100 * advised / month)));
        assertTrue(staples > 0, "an owner on holiday still covers wages on average");
        assertTrue(best - worst < 0.01, "blind, every kind of goods earns about the same");
        assertTrue(reader > best + 0.01, "restocking on the news beats any fixed goods");
        assertTrue(advised > staffed + 0.01 * POST.capitalCents() * months * seeds, "and a manager's advice is worth following");
    }

    /** Luxuries once analysts confirm a bull market, and staples otherwise. */
    private static Shelves.Goods onTheNews(Exchange exchange, String regime) {
        return regime.equals("regime_bull") ? Shelves.Goods.LUXURIES : Shelves.Goods.STAPLES;
    }

    /** What the company made after wages and losses, in hundredths of an emerald, stocking what {@code choose} says each day. */
    private static long profit(Exchange exchange, int months, BiFunction<Exchange, String, Shelves.Goods> choose) {
        String regime = "regime_neutral";
        for (int days = 0; days < months * PlayerCompany.DAYS_PER_MONTH && exchange.company(ALICE).isPresent(); days++) {
            exchange.decide(ALICE, new Shelves.Stock(choose.apply(exchange, regime).id()));
            long step = exchange.market().currentStep();
            dayGrantingRaises(exchange, ALICE);
            // Only what a player reads in the news.
            for (News news : exchange.market().news()) {
                if (news.id().startsWith("regime_") && news.step() >= step) {
                    regime = news.id();
                }
            }
        }
        assertBooksBalance(exchange, "after a year of trading");
        Ledger ledger = exchange.ledger();
        long owed = exchange.company(ALICE).map(PlayerCompany::wagesDueCents).orElse(0L);
        return ledger.total(Ledger.Line.COMPANY_EARNINGS) - ledger.total(Ledger.Line.COMPANY_WAGES) - ledger.total(Ledger.Line.COMPANY_LOSSES) - owed;
    }

    @Test
    void everyShelfWordHasTextAndNoneGivesAwayAFigure() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (Shelves.Goods goods : Shelves.Goods.values()) {
            String id = goods.id();
            for (String key : List.of("shelves.goods." + id, "shelves.goods." + id + ".blurb", "shelves.goods." + id + ".slogan", "status.shelves_stocked." + id)) {
                assertTrue(lang.has("emeraldstreet." + key), key);
            }
        }
        for (int line = 0; line < Advice.LINES; line++) {
            assertTrue(lang.has("emeraldstreet.shelves.advice." + line), "advice " + line);
        }
        for (Exchange.Result result : List.of(Exchange.Result.NO_SHELVES, Exchange.Result.UNKNOWN_GOODS)) {
            assertTrue(lang.has("emeraldstreet.status." + result.name().toLowerCase(Locale.ROOT)), result.name());
        }
        for (String key : List.of("shelves.selling", "shelves.no_workers", "shelves.news", "card.store.title", "card.restock")) {
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
        for (String key : lang.keySet()) {
            if (key.startsWith("emeraldstreet.shelves.")) {
                assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
            }
        }
    }
}
