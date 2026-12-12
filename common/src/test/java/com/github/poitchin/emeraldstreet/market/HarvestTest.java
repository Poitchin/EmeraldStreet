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
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.function.Function;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.assertBooksBalance;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.dayGrantingRaises;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.noticed;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A farmers' co-op's harvests, where the owner chooses the crop. */
class HarvestTest {
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");
    private static final BusinessType EXPEDITION = BusinessType.byId("end_expedition");

    /** A co-op with a full team of workers, hired in name order so that two runs with one seed have the same team. */
    private static Exchange coop(long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.step(true);
        exchange.deposit(ALICE, 2000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, COOP.id(), "Turnip Trust"));
        for (int i = 0; i < COOP.teamSize(); i++) {
            assertEquals(Exchange.Result.OK, exchange.hire(ALICE, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER));
        }
        return exchange;
    }

    private static Harvest harvest(Exchange exchange) {
        return exchange.company(ALICE).orElseThrow().decision(Harvest.class).orElseThrow();
    }

    /** Runs whole days until the season's work has been sold, and returns how many it took. */
    private static int untilHarvest(Exchange exchange) {
        for (int days = 1; days <= Harvest.SEASON_DAYS + 1; days++) {
            long field = harvest(exchange).fieldCents();
            dayGrantingRaises(exchange, ALICE);
            if (field > 0 && harvest(exchange).fieldCents() == 0) {
                return days;
            }
        }
        throw new AssertionError("no harvest in a season");
    }

    @Test
    void anOwnerWhoNeverChoosesGrowsWheatAndSellsItOnPayday() {
        Exchange exchange = coop(1);
        assertEquals(Harvest.Crop.WHEAT, harvest(exchange).planted(), "the cautious default");
        dayGrantingRaises(exchange, ALICE);
        dayGrantingRaises(exchange, ALICE);
        assertTrue(harvest(exchange).fieldCents() > 0, "the workers' days grow in the field");
        assertEquals(0, exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS), "nothing is earned until the harvest sells");
        exchange.account(ALICE).takeNotices();

        untilHarvest(exchange);
        assertTrue(exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS) > 0, "the harvest is earned");
        assertTrue(noticed(exchange, ALICE, "crop_harvest"), "and the owner hears about it");
        assertEquals(Harvest.Crop.WHEAT, harvest(exchange).planted(), "an owner who says nothing keeps growing wheat");
        assertEquals(PlayerCompany.PAYDAY_INTERVAL, untilHarvest(exchange), "a season is a week, from one payday to the next");
        assertBooksBalance(exchange, "after two harvests");
    }

    @Test
    void plansAreOnlyTakenFromACoopsOwnerAndApplyFromTheNextSeason() {
        Exchange exchange = coop(2);
        assertEquals(Exchange.Result.NO_COMPANY, exchange.decide(BOB, new Harvest.Plan("melons", false)));
        exchange.deposit(BOB, 7000);
        foundCompany(exchange, BOB, EXPEDITION.id(), "Void Ventures");
        assertEquals(Exchange.Result.NO_CROPS, exchange.decide(BOB, new Harvest.Plan("melons", false)), "an expedition grows nothing");
        assertTrue(exchange.company(BOB).orElseThrow().decision(Harvest.class).isEmpty());
        assertEquals(Exchange.Result.UNKNOWN_CROP, exchange.decide(ALICE, new Harvest.Plan("beetroot", false)));

        dayGrantingRaises(exchange, ALICE);
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Harvest.Plan("melons", true)));
        assertEquals(Harvest.Crop.WHEAT, harvest(exchange).planted(), "what's in the ground stays until the harvest");
        assertEquals(Harvest.Crop.MELONS, harvest(exchange).next());
        assertTrue(harvest(exchange).insureNext());
        assertFalse(harvest(exchange).insured());
        untilHarvest(exchange);
        assertTrue(harvest(exchange).fallow(), "the fields lie bare for a day after the harvest");
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Harvest.Plan("pumpkins", true)), "which is the last chance to change plans");
        dayGrantingRaises(exchange, ALICE);
        assertFalse(harvest(exchange).fallow());
        assertEquals(Harvest.Crop.PUMPKINS, harvest(exchange).planted());
        assertTrue(harvest(exchange).insured());
        assertEquals(Harvest.Crop.PUMPKINS, harvest(exchange).next(), "a plan stands until it's changed");
    }

    /** Blight ruins a harvest, nether wart's most often. Insurance pays most of it back, for a fee charged on every harvest. */
    @Test
    void insurancePaysMostOfABlightedHarvestForAFee() {
        int seasons = 4000;
        long field = 10_000;
        for (boolean insure : List.of(false, true)) {
            Harvest harvest = new Harvest();
            harvest.plan(Harvest.Crop.NETHER_WART, insure);
            harvest.reap(new SplittableRandom(0));
            harvest.grow(0);
            int blighted = 0;
            long fees = 0;
            long paidOut = 0;
            for (int season = 0; season < seasons; season++) {
                harvest.grow(field / Harvest.Crop.NETHER_WART.mean);
                long grown = harvest.fieldCents();
                Harvest.Outcome outcome = harvest.reap(new SplittableRandom(season));
                assertEquals(Harvest.Crop.NETHER_WART, outcome.crop());
                fees += outcome.fee();
                if (outcome.blighted()) {
                    blighted++;
                    assertEquals(insure ? Math.round(grown * Harvest.INSURED_SHARE) : 0, outcome.earned());
                    paidOut += outcome.earned();
                } else {
                    assertTrue(outcome.earned() > 0);
                }
            }
            double rate = blighted / (double) seasons;
            assertEquals(Harvest.Crop.NETHER_WART.blight, rate, 0.02, "blight strikes as often as it should");
            if (insure) {
                assertTrue(fees > paidOut, "insurers make money on average");
                assertTrue(fees < paidOut * 1.3, "but not much");
            } else {
                assertEquals(0, fees, "nobody pays for insurance they didn't buy");
            }
        }
    }

    @Test
    void aHarvestSurvivesSavingAndAnOlderSaveGrowsWheat() {
        Exchange exchange = coop(4);
        exchange.decide(ALICE, new Harvest.Plan("pumpkins", false));
        untilHarvest(exchange);
        exchange.decide(ALICE, new Harvest.Plan("nether_wart", true));
        dayGrantingRaises(exchange, ALICE);
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        loaded.setTraders(true, true);
        Harvest original = harvest(exchange);
        Harvest copy = harvest(loaded);
        assertEquals(original.planted(), copy.planted());
        assertEquals(original.next(), copy.next());
        assertEquals(original.insureNext(), copy.insureNext());
        assertEquals(original.fieldCents(), copy.fieldCents());
        assertEquals(original.fallow(), copy.fallow());
        for (Harvest.Crop crop : Harvest.Crop.values()) {
            assertEquals(original.priceTier(crop), copy.priceTier(crop), "prices are saved, " + crop.id());
        }
        for (int i = 0; i < 30; i++) {
            dayGrantingRaises(exchange, ALICE);
            dayGrantingRaises(loaded, ALICE);
        }
        assertEquals(exchange.company(ALICE).orElseThrow().vaultCents(), loaded.company(ALICE).orElseThrow().vaultCents(), "a reloaded world grows the same");

        for (var company : json.getAsJsonObject("companies").entrySet()) {
            company.getValue().getAsJsonObject().remove("harvest");
        }
        Exchange old = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        Harvest fresh = old.company(ALICE).orElseThrow().decision(Harvest.class).orElseThrow();
        assertEquals(Harvest.Crop.WHEAT, fresh.planted(), "a co-op from before crops grows wheat");
        assertEquals(0, fresh.fieldCents());
    }

    /**
     * The point of the decision: with the same team and the same prices, an owner who plants whatever has been selling well earns
     * clearly more than one who never chooses, who still covers wages, and no crop planted blind does as well. Nobody comes near
     * the monthly limit, so no emeralds are added.
     */
    @Test
    void readingThePricesOutEarnsAnyCropPlantedBlind() {
        int seeds = 8;
        int months = 12;
        double month = COOP.capitalCents() * (double) months * seeds;
        double reader = 0;
        double best = 0;
        StringBuilder printed = new StringBuilder("Crops, a month on capital:");
        for (Harvest.Crop blind : Harvest.Crop.values()) {
            long total = 0;
            for (long seed = 0; seed < seeds; seed++) {
                total += profit(coop(seed), months, harvest -> blind);
            }
            printed.append(String.format(Locale.ROOT, " %s %.1f%%", blind.id(), 100 * total / month));
            best = Math.max(best, total / month);
            if (blind == Harvest.Crop.WHEAT) {
                assertTrue(total > 0, "an owner on holiday still covers wages on average");
            }
        }
        long total = 0;
        long most = 0;
        for (long seed = 0; seed < seeds; seed++) {
            long profit = profit(coop(seed), months, HarvestTest::bestLooking);
            total += profit;
            most = Math.max(most, profit);
        }
        reader = total / month;
        System.out.println(printed.append(String.format(Locale.ROOT, ", reading the prices %.1f%%", 100 * reader)));
        assertTrue(reader > best + 0.005, "reading the prices beats any crop planted blind");
        assertTrue(most < COOP.monthlyCapCents() * (months + COOP.bankMonths()), "and stays under the monthly limit");
    }

    /** The crop whose price word promises most, from what a player can see and the blurbs tell them. */
    private static Harvest.Crop bestLooking(Harvest harvest) {
        double[] middles = {-1.4, -0.6, 0, 0.6, 1.4};
        Harvest.Crop best = Harvest.Crop.WHEAT;
        double bestValue = 0;
        for (Harvest.Crop crop : Harvest.Crop.values()) {
            double value = crop.mean * (1 - crop.blight) * Math.exp(Harvest.PERSISTENCE * middles[harvest.priceTier(crop)] * crop.spread);
            if (value > bestValue) {
                best = crop;
                bestValue = value;
            }
        }
        return best;
    }

    /** What the company made after wages and losses, in hundredths of an emerald, planting what {@code choose} picks each day. */
    private static long profit(Exchange exchange, int months, Function<Harvest, Harvest.Crop> choose) {
        for (int days = 0; days < months * PlayerCompany.DAYS_PER_MONTH && exchange.company(ALICE).isPresent(); days++) {
            exchange.decide(ALICE, new Harvest.Plan(choose.apply(harvest(exchange)).id(), false));
            dayGrantingRaises(exchange, ALICE);
        }
        assertBooksBalance(exchange, "after a year of crops");
        Ledger ledger = exchange.ledger();
        return ledger.total(Ledger.Line.COMPANY_EARNINGS) - ledger.total(Ledger.Line.COMPANY_WAGES) - ledger.total(Ledger.Line.COMPANY_LOSSES);
    }

    @Test
    void everyCropWordHasTextAndNoneGivesAwayAPrice() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (Harvest.Crop crop : Harvest.Crop.values()) {
            String id = crop.id();
            for (String key : List.of("crop." + id, "crop." + id + ".blurb", "crop." + id + ".slogan", "status.crop_planned." + id, "status.crop_planned_insured." + id)) {
                assertTrue(lang.has("emeraldstreet." + key), key);
            }
        }
        for (int i = 0; i < Harvest.PRICE_TIERS; i++) {
            assertTrue(lang.has("emeraldstreet.crop.price." + i));
        }
        for (Exchange.Result result : List.of(Exchange.Result.NO_CROPS, Exchange.Result.UNKNOWN_CROP)) {
            assertTrue(lang.has("emeraldstreet.status." + result.name().toLowerCase(Locale.ROOT)), result.name());
        }
        for (String key : List.of("notice.crop_harvest", "notice.crop_blight", "notice.crop_blight_insured", "crop.growing", "crop.growing_insured", "crop.packet",
                "crop.no_workers", "crop.fallow", "crop.field", "card.farm.title", "card.farm.tomorrow", "card.farm.payday", "crop.insurance_on", "crop.insurance_off")) {
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
        // Words only: a price is a word, and a crop's blurb must not state its odds.
        for (String key : lang.keySet()) {
            if (key.startsWith("emeraldstreet.crop.price.") || key.endsWith(".blurb") && key.startsWith("emeraldstreet.crop.")) {
                assertFalse(lang.get(key).getAsString().matches(".*[\\d%].*"), key);
            }
        }
    }
}
