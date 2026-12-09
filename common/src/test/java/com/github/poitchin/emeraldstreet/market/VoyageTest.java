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
import java.util.function.Predicate;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.assertBooksBalance;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.day;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.noticed;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An End expedition's voyages, where the owner chooses where to go and whether to push on. */
class VoyageTest {
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final BusinessType EXPEDITION = BusinessType.byId("end_expedition");
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");

    /** An expedition with a full crew of workers, hired in name order so that two runs with one seed have the same crew. */
    private static Exchange expedition(long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.step(true);
        exchange.deposit(ALICE, 7000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, EXPEDITION.id(), "Void Ventures"));
        for (int i = 0; i < EXPEDITION.teamSize(); i++) {
            assertEquals(Exchange.Result.OK, exchange.hire(ALICE, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER));
        }
        return exchange;
    }

    private static Voyage voyage(Exchange exchange) {
        return exchange.company(ALICE).orElseThrow().decision(Voyage.class).orElseThrow();
    }

    /** Runs whole days until the voyage matches, and fails if it takes longer than a voyage could. */
    private static void until(Exchange exchange, Predicate<Voyage> wanted, String what) {
        for (int days = 0; days < 60; days++) {
            if (exchange.company(ALICE).isEmpty()) {
                break;
            }
            if (wanted.test(voyage(exchange))) {
                return;
            }
            day(exchange);
        }
        throw new AssertionError("never " + what);
    }

    @Test
    void anOwnerWhoNeverAnswersGoesToTheRuinsAndTurnsBack() {
        Exchange exchange = expedition(1);
        assertEquals(Voyage.Stage.PORT, voyage(exchange).stage());
        until(exchange, Voyage::awaitingOrders, "made camp");
        Voyage voyage = voyage(exchange);
        assertEquals(Voyage.Destination.RUINS, voyage.destination(), "the cautious default");
        assertEquals(1, voyage.leg());
        long hold = voyage.holdCents();
        assertTrue(hold > 0, "the first leg found something");
        assertTrue(noticed(exchange, ALICE, "voyage_camped"), "the owner is told the crew want orders");
        long earned = exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS);
        assertEquals(0, earned, "nothing is earned until the hold gets home");

        day(exchange);
        assertEquals(Voyage.Stage.RETURNING, voyage(exchange).stage(), "silence means turn back");
        until(exchange, v -> v.stage() == Voyage.Stage.PORT, "got home");
        assertTrue(exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS) >= hold, "the hold is earned once home");
        assertTrue(noticed(exchange, ALICE, "voyage_home"));
        assertEquals(0, voyage(exchange).holdCents());
        assertBooksBalance(exchange, "after a voyage");
    }

    @Test
    void ordersAreOnlyTakenFromAnExpeditionsOwnerAtCamp() {
        Exchange exchange = expedition(2);
        assertEquals(Exchange.Result.NO_COMPANY, exchange.decide(BOB, new Voyage.Head("city")));
        assertEquals(Exchange.Result.NO_COMPANY, exchange.decide(BOB, new Voyage.Orders(true)));
        exchange.deposit(BOB, 2000);
        foundCompany(exchange, BOB, COOP.id(), "Turnip Trust");
        assertEquals(Exchange.Result.NO_VOYAGES, exchange.decide(BOB, new Voyage.Head("city")), "a co-op doesn't sail");
        assertEquals(Exchange.Result.NO_VOYAGES, exchange.decide(BOB, new Voyage.Orders(true)));
        assertTrue(exchange.company(BOB).orElseThrow().decision(Voyage.class).isEmpty());

        assertEquals(Exchange.Result.UNKNOWN_DESTINATION, exchange.decide(ALICE, new Voyage.Head("atlantis")));
        assertEquals(Exchange.Result.NO_ORDERS_NEEDED, exchange.decide(ALICE, new Voyage.Orders(true)), "nobody is camped in port");
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Voyage.Head("city")));
        until(exchange, Voyage::awaitingOrders, "made camp");
        assertEquals(Voyage.Destination.CITY, voyage(exchange).destination());
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Voyage.Head("islands")));
        assertEquals(Voyage.Destination.CITY, voyage(exchange).destination(), "a voyage under way carries on where it was going");
        assertEquals(Voyage.Destination.ISLANDS, voyage(exchange).next());

        assertEquals(1, exchange.waiting(ALICE).boardroom(), "a camp waits for orders");
        assertFalse(voyage(exchange).ordered());
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Voyage.Orders(false)), "the default can be confirmed");
        assertFalse(voyage(exchange).pushing());
        assertTrue(voyage(exchange).ordered());
        assertEquals(0, exchange.waiting(ALICE).boardroom(), "confirming the default answers the camp");
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Voyage.Orders(true)));
        assertTrue(voyage(exchange).pushing());
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Voyage.Orders(false)), "orders can change until the crew act");
        assertFalse(voyage(exchange).pushing());
        assertEquals(Exchange.Result.OK, exchange.decide(ALICE, new Voyage.Orders(true)));
        day(exchange);
        assertEquals(Voyage.Stage.SAILING, voyage(exchange).stage(), "the latest orders count");
        assertEquals(Exchange.Result.NO_ORDERS_NEEDED, exchange.decide(ALICE, new Voyage.Orders(false)), "the crew have already left");
    }

    /** Always pushing on reaches the furthest legs, where ships are lost, and a lost ship costs its hold and part of the capital. */
    @Test
    void pushingOnRisksTheShipItsHoldAndPartOfTheCapital() {
        int lost = 0;
        int furthest = 0;
        for (long seed = 0; seed < 6; seed++) {
            Exchange exchange = expedition(seed);
            exchange.decide(ALICE, new Voyage.Head("islands"));
            for (int days = 0; days < 120 && exchange.company(ALICE).isPresent(); days++) {
                Voyage voyage = voyage(exchange);
                if (voyage.awaitingOrders()) {
                    exchange.decide(ALICE, new Voyage.Orders(true));
                }
                furthest = Math.max(furthest, voyage.leg());
                long losses = exchange.ledger().total(Ledger.Line.COMPANY_LOSSES);
                day(exchange);
                if (noticed(exchange, ALICE, "voyage_lost")) {
                    lost++;
                    long cost = Math.round(Voyage.Destination.ISLANDS.lossShare * EXPEDITION.capitalCents());
                    assertEquals(cost, exchange.ledger().total(Ledger.Line.COMPANY_LOSSES) - losses, "a lost ship costs a share of the capital");
                    assertEquals(0, voyage(exchange).holdCents(), "the hold went down with it");
                }
            }
            assertBooksBalance(exchange, "after pushing on, seed " + seed);
        }
        assertTrue(lost > 0, "pushing on to the outer islands loses ships");
        assertEquals(Voyage.Destination.ISLANDS.legs(), furthest, "and sometimes reaches the last leg");
    }

    @Test
    void aVoyageSurvivesSavingAndAnOlderSaveStartsInPort() {
        Exchange exchange = expedition(4);
        exchange.decide(ALICE, new Voyage.Head("city"));
        until(exchange, Voyage::awaitingOrders, "made camp");
        exchange.decide(ALICE, new Voyage.Orders(true));
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        loaded.setTraders(true, true);
        Voyage original = voyage(exchange);
        Voyage copy = voyage(loaded);
        assertEquals(original.stage(), copy.stage());
        assertEquals(original.destination(), copy.destination());
        assertEquals(original.holdCents(), copy.holdCents());
        assertEquals(original.daysLeft(), copy.daysLeft());
        assertTrue(copy.pushing(), "orders given before saving still stand");
        assertTrue(copy.ordered(), "and still count as given");
        for (int i = 0; i < 30; i++) {
            day(exchange);
            day(loaded);
        }
        assertEquals(exchange.company(ALICE).orElseThrow().vaultCents(), loaded.company(ALICE).orElseThrow().vaultCents(), "a reloaded world sails the same");

        for (var company : json.getAsJsonObject("companies").entrySet()) {
            company.getValue().getAsJsonObject().remove("voyage");
        }
        Exchange old = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        Voyage fresh = old.company(ALICE).orElseThrow().decision(Voyage.class).orElseThrow();
        assertEquals(Voyage.Stage.PORT, fresh.stage(), "an expedition from before voyages starts in port");
        assertEquals(Voyage.Destination.RUINS, fresh.next());
    }

    /**
     * The point of decisions: with the same crew and the same luck, an owner who takes sensible risks earns clearly more than one
     * who never answers, who still covers wages. A sensible owner here sails to the outer islands and pushes on from the first camp
     * only. That an owner who never answers earns less than a holder of everything is checked in {@code OwnerAgainstHolder}, which
     * has the holder to compare with.
     */
    @Test
    void aCarefulOwnerOutEarnsAnAbsentOneWhoStillCoversWages() {
        int seeds = 8;
        int months = 6;
        long absentTotal = 0;
        long carefulTotal = 0;
        long most = 0;
        for (long seed = 0; seed < seeds; seed++) {
            long absent = profit(expedition(seed), months, false);
            long careful = profit(expedition(seed), months, true);
            absentTotal += absent;
            carefulTotal += careful;
            most = Math.max(most, careful);
        }
        double month = EXPEDITION.capitalCents() * (double) months * seeds;
        System.out.printf(Locale.ROOT, "Voyages: absent owner %.1f%% a month, careful owner %.1f%% a month%n",
                100 * absentTotal / month, 100 * carefulTotal / month);
        assertTrue(absentTotal > 0, "an owner on holiday still covers wages on average");
        assertTrue(carefulTotal > 2 * absentTotal, "decisions are worth making");
        assertTrue(most < EXPEDITION.monthlyCapCents() * (months + EXPEDITION.bankMonths()), "and always under the monthly limit");
    }

    /** What the company made after wages and losses, in hundredths of an emerald. */
    private static long profit(Exchange exchange, int months, boolean careful) {
        if (careful) {
            exchange.decide(ALICE, new Voyage.Head("islands"));
        }
        for (int days = 0; days < months * PlayerCompany.DAYS_PER_MONTH && exchange.company(ALICE).isPresent(); days++) {
            Voyage voyage = voyage(exchange);
            if (careful && voyage.awaitingOrders()) {
                exchange.decide(ALICE, new Voyage.Orders(voyage.leg() == 1));
            }
            day(exchange);
        }
        assertBooksBalance(exchange, careful ? "after a careful owner" : "after an absent owner");
        Ledger ledger = exchange.ledger();
        return ledger.total(Ledger.Line.COMPANY_EARNINGS) - ledger.total(Ledger.Line.COMPANY_WAGES) - ledger.total(Ledger.Line.COMPANY_LOSSES);
    }

    @Test
    void aManagerAdvisesAtEachCampAndTheAdviceIsSaved() {
        Exchange exchange = expedition(5);
        until(exchange, Voyage::awaitingOrders, "made camp");
        assertEquals(Voyage.NO_ADVICE, voyage(exchange).advice(), "nobody advises without a manager");
        assertTrue(noticed(exchange, ALICE, "voyage_camped"));

        Exchange managed = expedition(5);
        Person trader = TestCompanies.applicants(managed).getFirst();
        assertEquals(Exchange.Result.OK, managed.hire(ALICE, trader.id(), Staff.Role.MANAGER));
        until(managed, Voyage::awaitingOrders, "made camp");
        Voyage voyage = voyage(managed);
        assertTrue(voyage.advice() == Voyage.ADVISE_PUSH || voyage.advice() == Voyage.ADVISE_TURN_BACK);
        assertEquals(trader.name(), voyage.advisor());
        String said = voyage.advice() == Voyage.ADVISE_PUSH ? "voyage_camped_push" : "voyage_camped_turn_back";
        assertTrue(noticed(managed, ALICE, said), "the notice passes the advice on");

        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, managed).getOrThrow().getAsJsonObject();
        Voyage copy = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow()).company(ALICE).orElseThrow().decision(Voyage.class).orElseThrow();
        assertEquals(voyage.advice(), copy.advice(), "advice is saved, so reloading can't change it");
        assertEquals(voyage.advisor(), copy.advisor());
        assertEquals(voyage.adviceLine(), copy.adviceLine());

        managed.decide(ALICE, new Voyage.Orders(true));
        day(managed);
        assertEquals(Voyage.NO_ADVICE, voyage(managed).advice(), "advice is for one camp");
    }

    private enum Captain { NEVER, ONCE, ALWAYS, FOLLOW }

    /**
     * What an owner earns a day at a destination, in days of the crew's usual earnings, by driving one voyage after another
     * directly. The crew and capital are an expedition's: five workers of usual skill.
     */
    private static double rate(Voyage.Destination destination, Captain captain, Temperament temperament, double skill, int days) {
        double crewDaily = EXPEDITION.earnPerSkill() * EXPEDITION.teamSize();
        long capital = EXPEDITION.capitalCents();
        Voyage voyage = new Voyage();
        voyage.setNext(destination);
        double total = 0;
        for (int day = 0; day < days; day++) {
            if (voyage.awaitingOrders()) {
                voyage.order(switch (captain) {
                    case NEVER -> false;
                    case ONCE -> voyage.leg() == 1;
                    case ALWAYS -> true;
                    case FOLLOW -> voyage.advice() == Voyage.ADVISE_PUSH;
                });
            }
            Voyage.Advisor advisor = new Voyage.Advisor("Advisor", skill, temperament, capital, new SplittableRandom(day * 31L + 5));
            Voyage.Outcome outcome = voyage.sail(crewDaily, new SplittableRandom(day * 1_000_003L + 4), advisor);
            total += outcome.banked() - outcome.lossShare() * capital;
        }
        return total / days / crewDaily;
    }

    /**
     * A skilled methodical manager's advice is worth following, nearly as good as an owner who has worked out when to stop, and a
     * stoic's is no better than never answering. Advice helps an owner who listens, not one who's away, so absent owners
     * earn no more for having a manager.
     */
    @Test
    void aSkilledValueInvestorIsWorthHearingAndAPermabearIsNot() {
        int days = 40_000;
        for (Voyage.Destination destination : Voyage.Destination.values()) {
            double never = rate(destination, Captain.NEVER, Temperament.METHODICAL, 1, days);
            double once = rate(destination, Captain.ONCE, Temperament.METHODICAL, 1, days);
            double sage = rate(destination, Captain.FOLLOW, Temperament.METHODICAL, 1.4, days);
            double usual = rate(destination, Captain.FOLLOW, Temperament.METHODICAL, 1.0, days);
            double bear = rate(destination, Captain.FOLLOW, Temperament.STOIC, 1.0, days);
            double rumor = rate(destination, Captain.FOLLOW, Temperament.MAVERICK, 1.0, days);
            double chaser = rate(destination, Captain.FOLLOW, Temperament.MOMENTUM, 1.0, days);
            System.out.printf(Locale.ROOT, "Advice at %s: never %.3f, push once %.3f, following methodical %.3f (skilled %.3f), "
                    + "maverick %.3f, momentum %.3f, stoic %.3f%n", destination.id(), never, once, usual, sage, rumor, chaser, bear);
            assertTrue(sage > never + 0.03, destination.id() + ": good advice beats never answering");
            assertTrue(sage > once - 0.06, destination.id() + ": and comes close to an owner who knows when to stop");
            assertTrue(bear < usual, destination.id() + ": a stoic's advice is worth less than a methodical manager's");
        }
    }

    /**
     * Turning back at the right time is the decision, so an owner who never turns back must earn clearly less than one who pushes
     * on once, wherever they sail. Without this, pushing on at the city every time came within a point of a careful owner.
     */
    @Test
    void pushingOnEveryTimeEarnsClearlyLessThanTurningBackInTime() {
        int days = 40_000;
        for (Voyage.Destination destination : Voyage.Destination.values()) {
            double once = rate(destination, Captain.ONCE, Temperament.METHODICAL, 1, days);
            double always = rate(destination, Captain.ALWAYS, Temperament.METHODICAL, 1, days);
            System.out.printf(Locale.ROOT, "Pushing on at %s: once %.3f, every time %.3f%n", destination.id(), once, always);
            assertTrue(always < once - 0.2, destination.id() + ": pushing on every time loses to turning back in time");
        }
    }

    @Test
    void everyVoyageWordHasTextAndNoneGivesAwayTheOdds() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (Voyage.Destination destination : Voyage.Destination.values()) {
            String id = destination.id();
            for (String key : List.of("voyage.destination." + id, "voyage.destination." + id + ".button", "voyage.destination." + id + ".blurb",
                    "status.destination_set." + id)) {
                assertTrue(lang.has("emeraldstreet." + key), key);
            }
        }
        for (Voyage.Stage stage : Voyage.Stage.values()) {
            assertTrue(lang.has("emeraldstreet.voyage.stage." + stage.id()), stage.id());
        }
        for (int i = 0; i < Voyage.MOOD_TIERS; i++) {
            assertTrue(lang.has("emeraldstreet.voyage.mood." + i));
        }
        for (Exchange.Result result : List.of(Exchange.Result.NO_VOYAGES, Exchange.Result.UNKNOWN_DESTINATION, Exchange.Result.NO_ORDERS_NEEDED)) {
            assertTrue(lang.has("emeraldstreet.status." + result.name().toLowerCase(Locale.ROOT)), result.name());
        }
        for (String key : List.of("notice.voyage_camped", "notice.voyage_lost", "notice.voyage_home", "status.orders_push", "status.orders_turn_back",
                "company.decisions", "voyage.stage.no_crew", "voyage.nothing_to_decide", "voyage.hold", "card.voyage.title", "card.voyage.camp", "card.voyage.question", "card.voyage.deadline", "card.signal.crew",
                "voyage.push", "voyage.turn_back", "voyage.next")) {
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
        // Words only: the danger is a mood, and a destination's blurb must not state its odds.
        for (String key : lang.keySet()) {
            if (key.startsWith("emeraldstreet.voyage.mood.") || key.endsWith(".blurb") && key.startsWith("emeraldstreet.voyage.")) {
                assertFalse(lang.get(key).getAsString().matches(".*[\\d%].*"), key);
            }
        }
    }
}
