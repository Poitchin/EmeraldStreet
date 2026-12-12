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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A quarry's depth and safety, which the owner sets from a weekly survey of the rock. */
class DigTest {
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");

    /** A quarry with a full team of workers, hired in name order so that two runs with one seed have the same team. */
    private static Exchange quarry(long seed) {
        return quarry(seed, false);
    }

    private static Exchange quarry(long seed, boolean manager) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.step(true);
        exchange.deposit(ALICE, 2200);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, QUARRY.id(), "Deep Holdings"));
        for (int i = 0; i < QUARRY.teamSize(); i++) {
            assertEquals(Exchange.Result.OK, exchange.hire(ALICE, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER));
        }
        if (manager) {
            assertEquals(Exchange.Result.OK, exchange.hire(ALICE, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.MANAGER));
        }
        return exchange;
    }

    private static Dig dig(Exchange exchange) {
        return exchange.company(ALICE).orElseThrow().decision(Dig.class).orElseThrow();
    }

    /** Headlines about a cave-in since this step. The news only keeps the latest, so count often. */
    private static long collapsesSince(Exchange exchange, long step) {
        return exchange.market().news().stream().filter(news -> news.id().equals("quarry_collapse") && news.step() >= step).count();
    }

    @Test
    void anOwnerWhoNeverChoosesDigsShallowAndPaysForInspections() {
        Exchange exchange = quarry(1);
        assertEquals(Dig.Depth.SHALLOW, dig(exchange).depth(), "the cautious default");
        assertTrue(dig(exchange).inspecting());
        dayGrantingRaises(exchange, ALICE);
        dayGrantingRaises(exchange, ALICE);
        long fee = Dig.inspectionFeeCents(Dig.Depth.SHALLOW, QUARRY.capitalCents());
        assertTrue(fee > 0);
        assertTrue(exchange.ledger().total(Ledger.Line.COMPANY_LOSSES) >= fee, "inspections cost something every day");
        assertTrue(exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS) > 0, "and the quarry earns every day");
        for (int days = 0; days < 60; days++) {
            dayGrantingRaises(exchange, ALICE);
        }
        assertEquals(Dig.Depth.SHALLOW, dig(exchange).depth(), "an owner who says nothing keeps digging shallow");
        assertBooksBalance(exchange, "after two months shallow");
    }

    @Test
    void plansAreOnlyTakenFromAQuarrysOwner() {
        Exchange exchange = quarry(2);
        assertEquals(Exchange.Result.NO_COMPANY, exchange.decide(BOB, new Dig.Plan("deep", true)));
        exchange.deposit(BOB, 2000);
        foundCompany(exchange, BOB, COOP.id(), "Turnip Trust");
        assertEquals(Exchange.Result.NO_DIG, exchange.decide(BOB, new Dig.Plan("deep", true)), "a co-op doesn't dig");
        assertTrue(exchange.company(BOB).orElseThrow().decision(Dig.class).isEmpty());
        assertEquals(Exchange.Result.UNKNOWN_DEPTH, exchange.decide(ALICE, new Dig.Plan("nether", true)));

        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Dig.Plan("deepest", false)));
        assertEquals(Dig.Depth.DEEPEST, dig(exchange).depth());
        assertFalse(dig(exchange).inspecting());
        long losses = exchange.ledger().total(Ledger.Line.COMPANY_LOSSES);
        dayGrantingRaises(exchange, ALICE);
        // A cave-in could still happen, but no inspection fee is paid.
        long spent = exchange.ledger().total(Ledger.Line.COMPANY_LOSSES) - losses;
        assertTrue(spent == 0 || spent >= Math.round(Dig.Depth.DEEPEST.caveInCost * QUARRY.capitalCents()), "nobody inspects for free");
    }

    /** Skipping inspections at depth brings cave-ins, and one nobody inspected for makes the news. An inspected one doesn't. */
    @Test
    void anUninspectedCaveInMakesTheNews() {
        for (boolean inspect : List.of(false, true)) {
            int caveIns = 0;
            long headlines = 0;
            for (long seed = 0; seed < 4; seed++) {
                Exchange exchange = quarry(seed);
                exchange.decide(ALICE, new Dig.Plan("deepest", inspect));
                for (int days = 0; days < 90 && exchange.company(ALICE).isPresent(); days++) {
                    long step = exchange.market().currentStep();
                    dayGrantingRaises(exchange, ALICE);
                    headlines += collapsesSince(exchange, step);
                    List<String> keys = exchange.account(ALICE).takeNotices().stream().map(Notice::key).toList();
                    if (keys.contains("company_disaster_quarry_uninspected") || keys.contains("company_disaster_quarry")) {
                        caveIns++;
                        assertEquals(!inspect, keys.contains("company_disaster_quarry_uninspected"));
                    }
                }
                assertBooksBalance(exchange, "after digging deepest, seed " + seed);
            }
            assertTrue(caveIns > 0, "the deepest rock caves in sometimes");
            assertEquals(inspect ? 0 : caveIns, headlines, "only a cave-in nobody inspected for is news");
        }
    }

    /** Over the weeks, inspections cost about what they save: they're worth it on bad rock and wasted on sound rock. */
    @Test
    void inspectionsBreakEvenOverTheWeeks() {
        long capital = QUARRY.capitalCents();
        for (Dig.Depth depth : Dig.Depth.values()) {
            Dig inspected = new Dig();
            Dig not = new Dig();
            inspected.plan(depth, true);
            not.plan(depth, false);
            long fees = 0;
            long saved = 0;
            for (int week = 0; week < 20_000; week++) {
                for (int day = 0; day < PlayerCompany.PAYDAY_INTERVAL; day++) {
                    Dig.Outcome with = inspected.work(new SplittableRandom(week * 7L + day), capital);
                    Dig.Outcome without = not.work(new SplittableRandom(week * 7L + day), capital);
                    assertTrue(!with.collapsed() || without.collapsed(), "inspections only ever prevent a cave-in");
                    fees += with.fee();
                    saved += without.caveIn() - with.caveIn();
                }
                inspected.survey(new SplittableRandom(-week));
                not.survey(new SplittableRandom(-week));
            }
            assertEquals(1, saved / (double) fees, 0.15, depth.id() + ": inspections save about what they cost");
        }
    }

    @Test
    void aDigSurvivesSavingAndAnOlderSaveDigsShallow() {
        Exchange exchange = quarry(4);
        exchange.decide(ALICE, new Dig.Plan("deep", false));
        for (int days = 0; days < 10; days++) {
            dayGrantingRaises(exchange, ALICE);
        }
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        loaded.setTraders(true, true);
        assertEquals(dig(exchange).depth(), dig(loaded).depth());
        assertEquals(dig(exchange).inspecting(), dig(loaded).inspecting());
        assertEquals(dig(exchange).rockTier(), dig(loaded).rockTier(), "the survey is saved");
        for (int i = 0; i < 30; i++) {
            dayGrantingRaises(exchange, ALICE);
            dayGrantingRaises(loaded, ALICE);
        }
        assertEquals(exchange.company(ALICE).orElseThrow().vaultCents(), loaded.company(ALICE).orElseThrow().vaultCents(), "a reloaded world digs the same");

        for (var company : json.getAsJsonObject("companies").entrySet()) {
            company.getValue().getAsJsonObject().remove("dig");
        }
        Dig fresh = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow()).company(ALICE).orElseThrow().decision(Dig.class).orElseThrow();
        assertEquals(Dig.Depth.SHALLOW, fresh.depth(), "a quarry from before depths digs shallow");
        assertTrue(fresh.inspecting());
    }

    /**
     * The point of the decision: with the same team and the same rock, an owner who follows the surveys earns clearly more than
     * any fixed plan, and every fixed plan earns about what the cautious default does.
     */
    @Test
    void followingTheSurveysOutEarnsAnyFixedPlan() {
        int seeds = 8;
        int months = 12;
        double month = QUARRY.capitalCents() * (double) months * seeds;
        double best = 0;
        double absent = 0;
        StringBuilder printed = new StringBuilder("Quarry, a month on capital:");
        for (Dig.Depth depth : Dig.Depth.values()) {
            for (boolean inspect : List.of(true, false)) {
                long total = 0;
                for (long seed = 0; seed < seeds; seed++) {
                    total += profit(quarry(seed), months, dig -> new Plan(depth, inspect));
                }
                printed.append(String.format(Locale.ROOT, " %s%s %.1f%%", depth.id(), inspect ? "+" : "-", 100 * total / month));
                best = Math.max(best, total / month);
                if (depth == Dig.Depth.SHALLOW && inspect) {
                    absent = total / month;
                }
            }
        }
        long total = 0;
        long most = 0;
        for (long seed = 0; seed < seeds; seed++) {
            long profit = profit(quarry(seed), months, DigTest::bestLooking);
            total += profit;
            most = Math.max(most, profit);
        }
        double reader = total / month;
        System.out.println(printed.append(String.format(Locale.ROOT, ", following the surveys %.1f%%", 100 * reader)));
        assertTrue(absent > 0, "an owner on holiday still covers wages on average");
        assertTrue(reader > best + 0.01, "following the surveys beats any fixed plan");
        assertTrue(most < QUARRY.monthlyCapCents() * (months + QUARRY.bankMonths()), "and stays under the monthly limit");
    }

    private record Plan(Dig.Depth depth, boolean inspect) {
    }

    /** A manager advises after every survey, which changes nothing by itself, and following them beats the cautious default. */
    @Test
    void aManagersAdviceIsWorthFollowing() {
        int seeds = 8;
        int months = 12;
        long kept = 0;
        long advised = 0;
        int advice = 0;
        for (long seed = 0; seed < seeds; seed++) {
            Exchange exchange = quarry(seed, true);
            for (int days = 0; days < 14; days++) {
                dayGrantingRaises(exchange, ALICE);
                advice += dig(exchange).advice().given() ? 1 : 0;
            }
            assertEquals(Dig.Depth.SHALLOW, dig(exchange).depth(), "advice isn't taken unless the owner takes it");
            kept += profit(quarry(seed, true), months, dig -> new Plan(Dig.Depth.SHALLOW, true));
            advised += profit(quarry(seed, true), months, dig -> dig.advice().given()
                    ? new Plan(Dig.advisedDepth(dig.advice().choice()), Dig.advisedInspect(dig.advice().choice()))
                    : new Plan(Dig.Depth.SHALLOW, true));
        }
        double month = QUARRY.capitalCents() * (double) months * seeds;
        System.out.println(String.format(Locale.ROOT, "Quarry with a manager, a month on capital: shallow and inspected %.1f%%, following them %.1f%%",
                100 * kept / month, 100 * advised / month));
        assertTrue(advice >= seeds * 7, "a manager advises from the first survey on");
        assertTrue(advised > kept + 0.01 * month, "following a manager pays");
    }

    /** The plan that looks best from the survey's word and what the blurbs tell a player, for ordinary workers. */
    private static Plan bestLooking(Dig dig) {
        double[] middles = {-1.4, -0.6, 0, 0.6, 1.4};
        double danger = Math.exp(Dig.PERSISTENCE * middles[dig.rockTier()] * Dig.SPREAD - Dig.SPREAD * Dig.SPREAD / 2);
        double usual = QUARRY.teamSize() * QUARRY.earnPerSkill();
        Plan best = null;
        double bestValue = Double.NEGATIVE_INFINITY;
        for (Dig.Depth depth : Dig.Depth.values()) {
            for (boolean inspect : List.of(true, false)) {
                double chance = depth.danger * danger * (inspect ? Dig.INSPECTED_SHARE : 1);
                double value = usual * depth.ore - (inspect ? Dig.inspectionFeeCents(depth, QUARRY.capitalCents()) : 0)
                        - chance * depth.caveInCost * QUARRY.capitalCents();
                if (value > bestValue) {
                    best = new Plan(depth, inspect);
                    bestValue = value;
                }
            }
        }
        return best;
    }

    /** What the company made after wages and losses, in hundredths of an emerald, following {@code choose} each day. */
    private static long profit(Exchange exchange, int months, Function<Dig, Plan> choose) {
        for (int days = 0; days < months * PlayerCompany.DAYS_PER_MONTH && exchange.company(ALICE).isPresent(); days++) {
            Plan plan = choose.apply(dig(exchange));
            exchange.decide(ALICE, new Dig.Plan(plan.depth().id(), plan.inspect()));
            dayGrantingRaises(exchange, ALICE);
        }
        assertBooksBalance(exchange, "after a year of digging");
        Ledger ledger = exchange.ledger();
        // Wages earned since the last payday count too, as the monthly limit does.
        long owed = exchange.company(ALICE).map(PlayerCompany::wagesDueCents).orElse(0L);
        return ledger.total(Ledger.Line.COMPANY_EARNINGS) - ledger.total(Ledger.Line.COMPANY_WAGES) - ledger.total(Ledger.Line.COMPANY_LOSSES) - owed;
    }

    @Test
    void everyQuarryWordHasTextAndNoneGivesAwayTheOdds() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (Dig.Depth depth : Dig.Depth.values()) {
            String id = depth.id();
            for (String key : List.of("dig.depth." + id, "dig.depth." + id + ".blurb", "dig.depth." + id + ".slogan", "status.dig_planned." + id, "status.dig_planned_uninspected." + id)) {
                assertTrue(lang.has("emeraldstreet." + key), key);
            }
        }
        for (int i = 0; i < Dig.ROCK_TIERS; i++) {
            assertTrue(lang.has("emeraldstreet.dig.rock." + i));
            assertTrue(lang.has("emeraldstreet.notice.dig_survey_" + i));
        }
        for (Exchange.Result result : List.of(Exchange.Result.NO_DIG, Exchange.Result.UNKNOWN_DEPTH)) {
            assertTrue(lang.has("emeraldstreet.status." + result.name().toLowerCase(Locale.ROOT)), result.name());
        }
        for (String key : List.of("notice.company_disaster_quarry_uninspected", "news.quarry_collapse", "dig.digging", "dig.digging_uninspected", "dig.inspected", "dig.uninspected", "dig.site",
                "dig.no_workers", "dig.next_survey", "card.quarry.title", "card.signal.rock", "card.tomorrow", "dig.inspect_on", "dig.inspect_off", "dig.advice.inspected",
                "dig.advice.uninspected")) {
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
        for (int line = 0; line < Advice.LINES; line++) {
            String key = "dig.advice." + line;
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
        // Words only: the danger is a survey's word, and a depth's blurb must not state its odds.
        for (String key : lang.keySet()) {
            if (key.startsWith("emeraldstreet.dig.") || key.startsWith("emeraldstreet.notice.dig_survey_") || key.startsWith("emeraldstreet.card.signal.")) {
                assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
            }
        }
    }
}
