package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.function.Predicate;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.assertBooksBalance;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.day;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A startup's hidden idea, its weekly traction reports, and the owner's pivots. */
class VentureTest {
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final BusinessType STARTUP = BusinessType.byId("disruptive_startup");
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");

    private static Exchange startup(long seed, boolean manager) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.step(true);
        exchange.deposit(ALICE, 4400);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, STARTUP.id(), "Uber for Sheep"));
        for (int i = 0; i < STARTUP.teamSize(); i++) {
            assertEquals(Exchange.Result.OK, exchange.hire(ALICE, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER));
        }
        if (manager) {
            assertEquals(Exchange.Result.OK, exchange.hire(ALICE, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.MANAGER));
        }
        return exchange;
    }

    private static Venture venture(Exchange exchange) {
        return exchange.company(ALICE).orElseThrow().decision(Venture.class).orElseThrow();
    }

    private static List<String> notices(Exchange exchange) {
        return exchange.account(ALICE).takeNotices().stream().map(Notice::key).toList();
    }

    @Test
    void everyPaydayBringsATractionReportAndNobodyPivotsUnasked() {
        Exchange exchange = startup(1, false);
        double idea = venture(exchange).winFactor();
        int reports = 0;
        // Five weeks, well inside a startup's runway; this seed's isn't bought in them.
        int days = 5 * PlayerCompany.PAYDAY_INTERVAL;
        for (int day = 0; day < days; day++) {
            day(exchange);
            reports += (int) notices(exchange).stream().filter(key -> key.startsWith("venture_traction_")).count();
        }
        assertEquals(days / PlayerCompany.PAYDAY_INTERVAL, reports, "one report a week");
        assertEquals(reports, venture(exchange).weeks());
        assertEquals(idea, venture(exchange).winFactor(), "an owner who says nothing keeps the idea");
        assertFalse(venture(exchange).advice().given(), "nobody advises without a manager");
        assertBooksBalance(exchange, "after five weeks");
    }

    @Test
    void aPivotRebuildsForAMonthWithNoWinsAndComesBackWithAFreshIdea() {
        Exchange exchange = startup(2, false);
        assertEquals(Exchange.Result.NO_COMPANY, exchange.decide(BOB, new Venture.Pivot(true)));
        exchange.deposit(BOB, 2000);
        foundCompany(exchange, BOB, COOP.id(), "Turnip Trust");
        assertEquals(Exchange.Result.NO_VENTURE, exchange.decide(BOB, new Venture.Pivot(true)), "a co-op has no idea to pivot from");

        for (int days = 0; days < 14; days++) {
            day(exchange);
        }
        assertTrue(venture(exchange).weeks() > 0);
        double before = venture(exchange).winFactor();
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Venture.Pivot(true)));
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Venture.Pivot(false)), "an order can be called off before it starts");
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Venture.Pivot(true)));
        notices(exchange);
        day(exchange);
        assertTrue(notices(exchange).contains("venture_pivoting"));
        assertEquals(Exchange.Result.REBUILDING, exchange.decide(ALICE, new Venture.Pivot(true)), "no pivoting while rebuilding");
        assertEquals(0, venture(exchange).weeks(), "the reports start again");
        assertEquals(0, venture(exchange).winFactor(), "nothing is won while rebuilding");
        long earned = exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS);
        boolean relaunched = false;
        for (int days = 1; days < Venture.PIVOT_DAYS; days++) {
            day(exchange);
            List<String> keys = notices(exchange);
            assertFalse(keys.stream().anyMatch(key -> key.startsWith("venture_traction_")), "nothing to report while rebuilding");
            relaunched |= keys.contains("venture_relaunched");
        }
        assertTrue(relaunched, "the new idea launches after the rebuild");
        assertEquals(earned, exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS), "and earned nothing until then");
        assertTrue(venture(exchange).winFactor() > 0);
        assertTrue(venture(exchange).winFactor() != before, "a fresh idea");
        assertBooksBalance(exchange, "after a pivot");
    }

    @Test
    void aVentureSurvivesSavingAndAnOlderSaveHasAnAverageIdea() {
        Exchange exchange = startup(4, true);
        for (int days = 0; days < 10; days++) {
            day(exchange);
        }
        exchange.decide(ALICE, new Venture.Pivot(true));
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        loaded.setTraders(true, true);
        assertEquals(venture(exchange).winFactor(), venture(loaded).winFactor());
        assertEquals(venture(exchange).tractionTier(), venture(loaded).tractionTier());
        assertEquals(venture(exchange).advice(), venture(loaded).advice());
        assertTrue(venture(loaded).pivotOrdered());
        assertEquals(venture(exchange).ideaArg(), venture(loaded).ideaArg(), "the idea keeps its name");
        // Past the pivot and a week of reports, well inside the runway.
        for (int i = 0; i < Venture.PIVOT_DAYS + PlayerCompany.PAYDAY_INTERVAL; i++) {
            day(exchange);
            day(loaded);
        }
        assertEquals(venture(exchange).winFactor(), venture(loaded).winFactor(), "a reloaded world pivots the same");
        assertEquals(venture(exchange).ideaArg(), venture(loaded).ideaArg(), "to the same name");
        assertEquals(exchange.company(ALICE).orElseThrow().vaultCents(), loaded.company(ALICE).orElseThrow().vaultCents());

        for (var company : json.getAsJsonObject("companies").entrySet()) {
            company.getValue().getAsJsonObject().remove("venture");
        }
        Venture fresh = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow()).company(ALICE).orElseThrow().decision(Venture.class).orElseThrow();
        assertEquals(Math.exp(-Venture.IDEA_SPREAD * Venture.IDEA_SPREAD / 2), fresh.winFactor(), 1e-9, "a startup from before ideas has an average one");
        assertEquals(Venture.TRACTION_TIERS / 2, fresh.tractionTier(), "and no reports to judge it by");
    }

    /** The reports firm up: early on they rarely say anything strong, and after months they mostly say what the idea is. */
    @Test
    void reportsFirmUpOverTheWeeks() {
        int early = 0;
        int late = 0;
        int worlds = 2000;
        for (int world = 0; world < worlds; world++) {
            Venture venture = Venture.pitch(new SplittableRandom(world));
            for (int week = 1; week <= 26; week++) {
                venture.report(new SplittableRandom(-world * 100L - week), null, true);
                int tier = venture.tractionTier();
                boolean strong = tier == 0 || tier == Venture.TRACTION_TIERS - 1;
                if (week == 1 && strong) {
                    early++;
                }
                if (week == 26 && strong) {
                    late++;
                }
            }
        }
        assertTrue(early < worlds / 10, "one week's report rarely says anything strong");
        assertTrue(late > 2 * early, "half a year's usually does");
    }

    /**
     * The point of the decision. Each attempt is a run against the vault: a startup lasts about {@link #runway} days without a buyer,
     * and its chance of one is the day's chance, multiplied by what the idea makes of it, added up over those days. On the same ideas,
     * an owner who pivots when the reports turn poor is bought clearly more often than one who never pivots, and one who pivots at
     * every report is bought less.
     */
    @Test
    void pivotingOnPoorReportsFindsABuyerMoreOften() {
        int worlds = 4000;
        double never = exitChance(worlds, venture -> false);
        double reader = exitChance(worlds, venture -> venture.weeks() >= 2 && venture.tractionTier() <= 1);
        double restless = exitChance(worlds, venture -> true);
        System.out.println(String.format(Locale.ROOT, "Startup, the chance of a buyer before the money runs out (%d days): never pivoting %.3f, "
                + "pivoting on poor reports %.3f, at every report %.3f", runway(), never, reader, restless));
        double average = 1 - Math.exp(-Venture.ACQUISITION_CHANCE * runway());
        assertTrue(never < average, "keeping whatever idea came first does no better than an average idea every day");
        assertTrue(reader > never * 1.1, "pivoting on poor reports pays");
        assertTrue(restless < never, "and pivoting blindly doesn't");
    }

    /** How many days a usual full team's wages take to empty a startup's vault with average sales, and the three missed paydays after. */
    static int runway() {
        double burn = STARTUP.teamSize() * (STARTUP.wageCents() - STARTUP.earnPerSkill());
        return (int) (STARTUP.capitalCents() / burn) + 3 * PlayerCompany.PAYDAY_INTERVAL;
    }

    /** The chance of a buyer over one attempt's {@link #runway}, averaged over worlds, with a usual full team. */
    private static double exitChance(int worlds, Predicate<Venture> pivot) {
        double total = 0;
        for (int world = 0; world < worlds; world++) {
            Venture venture = Venture.pitch(new SplittableRandom(world));
            double hazard = 0;
            for (int day = 1; day <= runway(); day++) {
                venture.begin(new SplittableRandom(world * 1000L + day));
                hazard += Venture.ACQUISITION_CHANCE * venture.buyerFactor();
                if (day % PlayerCompany.PAYDAY_INTERVAL == 0 && venture.report(new SplittableRandom(-world * 1000L - day), null, true)) {
                    venture.orderPivot(pivot.test(venture));
                }
                venture.end();
            }
            total += 1 - Math.exp(-hazard);
        }
        return total / worlds;
    }

    /** A good idea makes a buyer likelier and a poor one rarer, and an average one is average; rebuilding makes one impossible. */
    @Test
    void aBuyersChanceFollowsTheIdea() {
        double sum = 0;
        int ideas = 20_000;
        for (int world = 0; world < ideas; world++) {
            sum += Venture.pitch(new SplittableRandom(world)).buyerFactor();
        }
        assertEquals(1, sum / ideas, 0.05, "an average idea, on average");
        Venture venture = Venture.pitch(new SplittableRandom(3));
        venture.orderPivot(true);
        venture.begin(new SplittableRandom(4));
        assertEquals(0, venture.buyerFactor(), "nobody buys a company in the middle of a pivot");
        assertEquals(0, venture.winFactor());
    }

    /**
     * What a buyer pays scales with the capital, and their chance with the team: none without workers, less for a skeleton crew than
     * for a usual full team, and no more for a bigger company of the same team.
     */
    @Test
    void theTeamMovesABuyersChanceAndTheCapitalTheirPrice() {
        double perTeam = STARTUP.earnPerSkill() * STARTUP.teamSize();
        long capital = STARTUP.capitalCents();
        assertEquals(1, Venture.team(workday(perTeam, capital, 4)), 1e-9);
        assertEquals(0.25, Venture.team(workday(perTeam / 4, capital, 1)), 1e-9, "a skeleton crew");
        assertEquals(0, Venture.team(workday(0, capital, 0)), "nobody building anything");
        assertEquals(1, Venture.team(workday(2 * perTeam, 2 * capital, 4)), 1e-9, "twice the size, with crews to match");
        assertEquals(Venture.MOST_TEAM, Venture.team(workday(10 * perTeam, capital, 4)), 1e-9, "a strong team helps, but not without end");

        Venture venture = Venture.pitch(new SplittableRandom(5));
        int sold = 0;
        for (int day = 0; day < 20_000; day++) {
            long seed = day;
            Decision.Takings small = venture.takings(workday(perTeam, capital, 4, seed), new SplittableRandom(seed));
            Decision.Takings large = venture.takings(workday(2 * perTeam, 2 * capital, 4, seed), new SplittableRandom(seed));
            assertEquals(small.acquired() > 0, large.acquired() > 0, "the same buyers come along");
            if (small.acquired() > 0) {
                sold++;
                assertEquals(2 * small.acquired(), large.acquired(), 1, "for twice the price");
            }
        }
        assertTrue(sold > 0);
    }

    private static Decision.Workday workday(double usual, long capital, int workers) {
        return workday(usual, capital, workers, 0);
    }

    private static Decision.Workday workday(double usual, long capital, int workers, long seed) {
        return new Decision.Workday(STARTUP, false, usual, capital, 0, true, null, workers, stream -> new SplittableRandom(seed * 100 + stream));
    }

    /** An idea's name says nothing of the idea: on many first ideas, no wording and no thing goes with better or worse ones. */
    /** A pitch's tagline comes from the idea's name and nothing else, so it says no more of the idea than the name does; every one is used. */
    @Test
    void everyTaglineIsPitchedAndTheSameNameAlwaysHasTheSameOne() {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int template = 0; template < Venture.IDEA_TEMPLATES; template++) {
            for (int first = 0; first < Venture.IDEA_THINGS; first++) {
                for (int second = 0; second < Venture.IDEA_THINGS; second++) {
                    String tagline = com.github.poitchin.emeraldstreet.network.NewsText.tagline(template, first, second).toString();
                    assertEquals(tagline, com.github.poitchin.emeraldstreet.network.NewsText.tagline(
                            template + Venture.IDEA_TEMPLATES, first, second + Venture.IDEA_THINGS).toString());
                    seen.add(tagline);
                }
            }
        }
        assertEquals(com.github.poitchin.emeraldstreet.network.NewsText.IDEA_TAGLINES, seen.size());
    }

    @Test
    void anIdeasNameSaysNothingOfIt() {
        int worlds = 40_000;
        double[] byTemplate = new double[Venture.IDEA_TEMPLATES];
        int[] templates = new int[Venture.IDEA_TEMPLATES];
        double[] byThing = new double[Venture.IDEA_THINGS];
        int[] things = new int[Venture.IDEA_THINGS];
        for (int world = 0; world < worlds; world++) {
            long seed = world;
            Venture venture = Venture.pitch(stream -> new SplittableRandom(seed * 100 + stream));
            double idea = Math.log(venture.winFactor()) + Venture.IDEA_SPREAD * Venture.IDEA_SPREAD / 2;
            byTemplate[venture.ideaTemplate()] += idea;
            templates[venture.ideaTemplate()]++;
            byThing[venture.ideaFirst()] += idea;
            things[venture.ideaFirst()]++;
            assertTrue(venture.ideaFirst() != venture.ideaSecond(), "two different things");
        }
        for (int i = 0; i < Venture.IDEA_TEMPLATES; i++) {
            assertEquals(0, byTemplate[i] / templates[i], 4.5 * Venture.IDEA_SPREAD / Math.sqrt(templates[i]), "wording " + i);
        }
        for (int i = 0; i < Venture.IDEA_THINGS; i++) {
            assertEquals(0, byThing[i] / things[i], 4.5 * Venture.IDEA_SPREAD / Math.sqrt(things[i]), "thing " + i);
        }
    }

    /**
     * A buyer pays into the vault, outside the month's demand, and the company closes as if its owner had closed it: the staff get
     * their severance, the Treasury its loan, the owner the rest, and everyone hears. The idea was sold, so the next startup has its own.
     */
    @Test
    void aBuyerPaysOutAndClosesTheStartup() {
        for (long seed = 0; seed < 80; seed++) {
            Exchange exchange = TestCompanies.exchange(seed);
            exchange.setTraders(true, true);
            exchange.step(true);
            exchange.deposit(ALICE, 3000);
            assertEquals(Exchange.Result.OK, exchange.foundCompany(ALICE, STARTUP.id(), "Seed" + seed, false));
            for (int i = 0; i < STARTUP.teamSize(); i++) {
                exchange.hire(ALICE, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER);
            }
            double idea = venture(exchange).winFactor();
            List<Notice> kept = new ArrayList<>();
            long before = exchange.account(ALICE).balance();
            for (int day = 0; day < 120 && exchange.company(ALICE).isPresent(); day++) {
                before = exchange.account(ALICE).balance();
                day(exchange);
                kept.addAll(exchange.account(ALICE).takeNotices());
            }
            assertBooksBalance(exchange, "seed " + seed);
            assertEquals(0, exchange.ledgerMismatch());
            Notice sold = kept.stream().filter(notice -> notice.key().equals("venture_acquired")).findFirst().orElse(null);
            if (sold == null) {
                continue;
            }
            assertTrue(exchange.company(ALICE).isEmpty(), "a bought company closes");
            assertTrue(exchange.ledger().total(Ledger.Line.ACQUISITIONS) > 0);
            assertTrue(sold.args().get(2).startsWith(Venture.IDEA_ARG), "the notice names the idea");
            assertTrue(exchange.account(ALICE).balance() > before, "the vault is paid out to the owner");
            assertTrue(exchange.market().news().stream().anyMatch(news -> news.id().equals("company_acquired") && news.direction() == 1),
                    "everyone hears, and a sale is good news");
            exchange.deposit(ALICE, 3000);
            assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, STARTUP.id(), "Again" + seed));
            assertTrue(venture(exchange).winFactor() != idea, "the idea was sold, so the next startup has its own");
            return;
        }
        throw new AssertionError("no startup was bought in 80 worlds");
    }

    /** A startup burns its capital, so it can't grow, can't list, and can't borrow from the Treasury. */
    @Test
    void aStartupNeitherGrowsListsNorBorrows() {
        Exchange loanExchange = TestCompanies.exchange(6);
        loanExchange.setTraders(true, true);
        loanExchange.step(true);
        loanExchange.deposit(ALICE, 1000);
        assertEquals(Exchange.Result.STARTUP_CANT_BORROW, loanExchange.foundCompany(ALICE, STARTUP.id(), "Debt Co", true));

        Exchange exchange = startup(6, false);
        assertEquals(0, Exchange.growthRoomCents(exchange.company(ALICE).orElseThrow()));
        assertEquals(Exchange.Result.STARTUP_CANT_GROW, exchange.expandCompany(ALICE, 0));
        for (int day = 0; day < Listing.MIN_DAYS + 1 && exchange.company(ALICE).isPresent(); day++) {
            day(exchange);
        }
        if (exchange.company(ALICE).isPresent()) {
            assertEquals(Exchange.Result.STARTUP_CANT_LIST, exchange.goPublic(ALICE, "HYPE", 0, 0));
        }
    }

    /** Without workers nobody is building or pitching: no traction reports, no manager opinion, and rebuilding pauses. */
    @Test
    void emptyAndSkeletonCrewsCannotScoutOrRebuildCheaply() {
        Exchange empty = TestCompanies.exchange(11);
        empty.setTraders(true, true);
        empty.step(true);
        empty.deposit(ALICE, 5000);
        assertEquals(Exchange.Result.OK, foundCompany(empty, ALICE, STARTUP.id(), "Solo Idea"));
        // Even with a manager, zero workers produce no traction reports and no manager opinion.
        assertEquals(Exchange.Result.OK, empty.hire(ALICE, TestCompanies.applicants(empty).getFirst().id(), Staff.Role.MANAGER));
        for (int d = 0; d < 21; d++) {
            day(empty);
        }
        assertEquals(0, venture(empty).weeks(), "no traction reports with zero workers");
        assertFalse(venture(empty).advice().given(), "no manager opinion with zero workers");

        // Rebuilding pauses with zero workers.
        assertEquals(Exchange.Result.OK, empty.decide(ALICE, new Venture.Pivot(true)));
        day(empty);
        assertEquals(Venture.PIVOT_DAYS, venture(empty).rebuildingDays());
        for (int d = 0; d < 10; d++) {
            day(empty);
        }
        assertEquals(Venture.PIVOT_DAYS, venture(empty).rebuildingDays(), "rebuilding pauses with zero workers");

        // A 1-of-4 skeleton crew rebuilds at a quarter speed (takes 4 days per day of rebuild work).
        assertEquals(Exchange.Result.OK, empty.hire(ALICE, TestCompanies.applicants(empty).getFirst().id(), Staff.Role.WORKER));
        for (int d = 0; d < 3; d++) {
            day(empty);
        }
        assertEquals(Venture.PIVOT_DAYS, venture(empty).rebuildingDays(), "3 days of 1 worker is still under 1 full day of work");
        day(empty);
        assertEquals(Venture.PIVOT_DAYS - 1, venture(empty).rebuildingDays(), "4 days of 1 worker finishes 1 day of rebuild work");
        assertBooksBalance(empty, "after empty and skeleton crew checks");
    }

    /** Closing voluntarily keeps the idea (so closing isn't a free pivot), while going bankrupt lets the next startup pitch afresh. */
    @Test
    void voluntaryCloseKeepsTheIdeaButBankruptcyStartsFresh() {
        Exchange closeEx = startup(12, false);
        double original = venture(closeEx).winFactor();
        String originalName = venture(closeEx).ideaArg();
        day(closeEx);
        assertEquals(Exchange.Result.OK, closeEx.closeCompany(ALICE));
        closeEx.deposit(ALICE, 3000);
        assertEquals(Exchange.Result.OK, foundCompany(closeEx, ALICE, STARTUP.id(), "Second Try"));
        assertEquals(original, venture(closeEx).winFactor(), "closing voluntarily keeps the idea");
        assertEquals(originalName, venture(closeEx).ideaArg());

        for (long seed = 0; seed < 40; seed++) {
            Exchange bustEx = startup(seed, false);
            double deadIdea = venture(bustEx).winFactor();
            boolean wentBust = false;
            for (int d = 0; d < 180 && bustEx.company(ALICE).isPresent(); d++) {
                day(bustEx);
                if (notices(bustEx).contains("company_bankrupt")) {
                    wentBust = true;
                    break;
                }
            }
            if (!wentBust) {
                continue;
            }
            bustEx.deposit(ALICE, 3000);
            assertEquals(Exchange.Result.OK, foundCompany(bustEx, ALICE, STARTUP.id(), "Fresh Start"));
            assertTrue(venture(bustEx).winFactor() != deadIdea, "after bankruptcy, the next startup starts with a fresh idea");
            assertEquals(0, venture(bustEx).weeks(), "with no stale traction reports");
            assertEquals(0, venture(bustEx).rebuildingDays());
            assertBooksBalance(bustEx, "after bankruptcy refound");
            return;
        }
        throw new AssertionError("no startup went bankrupt in 40 worlds");
    }

    /** When a buyer acquires a startup on payday, it never stiffs staff on wages or sends missed-payday / traction / strike notices. */
    @Test
    void acquisitionOnPaydayNeverMissesPaydayOrSpamsNotices() {
        int acquisitions = 0;
        for (long seed = 0; seed < 300; seed++) {
            Exchange ex = startup(seed, false);
            for (int d = 0; d < 130 && ex.company(ALICE).isPresent(); d++) {
                day(ex);
                List<String> keys = notices(ex);
                if (keys.contains("venture_acquired")) {
                    acquisitions++;
                    assertFalse(keys.contains("company_missed_payday"), "seed " + seed + ": " + keys);
                    assertFalse(keys.contains("strike_started"), "seed " + seed + ": " + keys);
                    assertFalse(keys.contains("strike_walkout"), "seed " + seed + ": " + keys);
                    assertFalse(keys.stream().anyMatch(k -> k.startsWith("venture_traction_")), "seed " + seed + ": " + keys);
                    assertBooksBalance(ex, "seed " + seed);
                    assertEquals(0, ex.ledgerMismatch());
                    break;
                }
            }
        }
        assertTrue(acquisitions >= 15, "checked enough acquisitions: " + acquisitions);
    }

    /**
     * On the real exchange, with the same team and the same first idea, following a manager's advice makes a buyer likelier than never
     * pivoting, counted as the chance of one each day while both are still in business.
     */
    @Test
    void aManagersAdviceIsWorthFollowing() {
        double never = 0;
        double advised = 0;
        // Which manager a world's pool offers swings a few worlds a long way, so enough worlds that no one draw decides it.
        int seeds = 48;
        int days = 300;
        int counted = 0;
        for (long seed = 0; seed < seeds; seed++) {
            Exchange keeping = startup(seed, true);
            Exchange listening = startup(seed, true);
            // A startup can run dry between wins, so only while both are still in business.
            for (int day = 0; day < days && keeping.company(ALICE).isPresent() && listening.company(ALICE).isPresent(); day++) {
                counted++;
                Advice advice = venture(listening).advice();
                exchange(listening, advice.given() && advice.choice() == Venture.ADVISE_PIVOT);
                never += venture(keeping).buyerFactor();
                advised += venture(listening).buyerFactor();
                day(keeping);
                day(listening);
            }
        }
        System.out.println(String.format(Locale.ROOT, "Startup with a manager, a buyer's chance from the idea a day: never pivoting %.2f, following them %.2f",
                never / counted, advised / counted));
        assertTrue(advised > never * 1.1, "a manager's advice is worth following");
    }

    private static void exchange(Exchange exchange, boolean pivot) {
        if (venture(exchange).rebuildingDays() == 0) {
            exchange.decide(ALICE, new Venture.Pivot(pivot));
        }
    }

    @Test
    void everyStartupWordHasTextAndNoneGivesAwayAFigure() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (int i = 0; i < Venture.TRACTION_TIERS; i++) {
            assertTrue(lang.has("emeraldstreet.venture.traction." + i), "traction " + i);
            assertTrue(lang.has("emeraldstreet.notice.venture_traction_" + i), "notice " + i);
        }
        for (String said : List.of("stay", "pivot")) {
            for (int line = 0; line < Advice.LINES; line++) {
                assertTrue(lang.has("emeraldstreet.venture.advice." + said + "." + line), said + " " + line);
            }
        }
        for (Exchange.Result result : List.of(Exchange.Result.NO_VENTURE, Exchange.Result.REBUILDING)) {
            assertTrue(lang.has("emeraldstreet.status." + result.name().toLowerCase(Locale.ROOT)), result.name());
        }
        for (int i = 0; i < Venture.IDEA_TEMPLATES; i++) {
            assertTrue(lang.has("emeraldstreet.venture.idea." + i), "wording " + i);
        }
        for (int i = 0; i < Venture.IDEA_THINGS; i++) {
            assertTrue(lang.has("emeraldstreet.venture.thing." + i), "thing " + i);
        }
        for (int i = 0; i < com.github.poitchin.emeraldstreet.network.NewsText.IDEA_TAGLINES; i++) {
            assertTrue(lang.has("emeraldstreet.venture.tagline." + i), "tagline " + i);
        }
        for (Exchange.Result result : List.of(Exchange.Result.STARTUP_CANT_GROW, Exchange.Result.STARTUP_CANT_LIST, Exchange.Result.STARTUP_CANT_BORROW)) {
            assertTrue(lang.has("emeraldstreet.status." + result.name().toLowerCase(Locale.ROOT)), result.name());
        }
        for (String key : List.of("notice.venture_pivoting", "notice.venture_relaunched", "notice.venture_acquired", "news.company_acquired",
                "venture.building", "venture.runway", "venture.runway_one", "venture.runway_out", "company.grow_startup", "company.startup_cant_borrow",
                "venture.selling", "venture.no_workers", "venture.rebuilding", "venture.rebuilding_no_workers",
                "venture.traction", "venture.pivot", "venture.pivot_ordered", "venture.cancel_pivot", "venture.blurb",
                "status.pivot_ordered", "status.pivot_cancelled", "venture.wordmark", "venture.quoted", "venture.stealth",
                "venture.stealth_name")) {
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
        for (String key : lang.keySet()) {
            if (key.startsWith("emeraldstreet.venture.traction.") || key.startsWith("emeraldstreet.venture.advice.")
                    || key.startsWith("emeraldstreet.venture.tagline.")) {
                assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
            }
        }
    }
}
