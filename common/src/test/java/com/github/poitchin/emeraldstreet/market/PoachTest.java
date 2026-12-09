package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.checkedDay;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.checkedDays;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rival companies poaching each other's staff. */
class PoachTest {
    private static final UUID BOSS = new UUID(0, 1);
    private static final UUID RIVAL = new UUID(0, 2);
    private static final BusinessType QUARRY = BusinessType.byId("quarry");

    /** The boss runs a fully staffed quarry, and the rival an empty one with room for anyone. Both are founded on the same day. */
    private static Exchange founded(long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.step(true);
        exchange.deposit(BOSS, 20_000);
        exchange.deposit(RIVAL, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOSS, QUARRY.id(), "Boss Quarry"));
        assertEquals(Exchange.Result.OK, foundCompany(exchange, RIVAL, QUARRY.id(), "Rival Quarry"));
        List<Person> people = TestCompanies.applicants(exchange);
        int next = 0;
        exchange.hire(BOSS, people.get(next++).id(), Staff.Role.MANAGER);
        exchange.hire(BOSS, people.get(next++).id(), Staff.Role.ACCOUNTANT);
        for (int i = 0; i < QUARRY.teamSize() && next < people.size(); i++) {
            exchange.hire(BOSS, people.get(next++).id(), Staff.Role.WORKER);
        }
        return exchange;
    }

    private static long today(Exchange exchange) {
        return exchange.market().currentStep() / Market.STEPS_PER_DAY;
    }

    private static PlayerCompany boss(Exchange exchange) {
        return exchange.company(BOSS).orElseThrow();
    }

    private static PlayerCompany rival(Exchange exchange) {
        return exchange.company(RIVAL).orElseThrow();
    }

    /** The boss's first worker, once they've settled in. */
    private static Exchange.Employed target(Exchange exchange) {
        return exchange.rivalStaff(RIVAL).stream().filter(entry -> entry.staff().role() == Staff.Role.WORKER).findFirst().orElseThrow();
    }

    private static long asking(Exchange exchange, Exchange.Employed target) {
        return exchange.applicant(RIVAL, target.person(), Staff.Role.WORKER).payCents();
    }

    /** Runs days until the trader has taken the rival's offer to the boss, failing if they never do. */
    private static void untilTempted(Exchange exchange) {
        for (int d = 0; d < 8; d++) {
            checkedDay(exchange);
            if (rival(exchange).offer().map(Offer::tempted).orElse(false)) {
                return;
            }
        }
        throw new AssertionError("a generous offer was never taken to the boss");
    }

    /** A worker approached as soon as rivals may, with the most a rival may offer. */
    private static Exchange tempted(long seed) {
        Exchange exchange = founded(seed);
        checkedDays(exchange, Offer.SETTLING_DAYS);
        Exchange.Employed target = target(exchange);
        long offer = Offer.MAX_MULTIPLE * asking(exchange, target);
        assertEquals(Exchange.Result.OK, exchange.makeOffer(RIVAL, target.person().id(), Staff.Role.WORKER, offer));
        untilTempted(exchange);
        return exchange;
    }

    @Test
    void aRivalCantApproachSomeoneStillSettlingIn() {
        Exchange exchange = founded(3);
        Exchange.Employed target = target(exchange);
        assertEquals(Exchange.Result.NOT_APPROACHABLE, exchange.makeOffer(RIVAL, target.person().id(), Staff.Role.WORKER, asking(exchange, target)));
        checkedDays(exchange, Offer.SETTLING_DAYS);
        assertEquals(Exchange.Result.BAD_OFFER, exchange.makeOffer(RIVAL, target.person().id(), Staff.Role.WORKER, asking(exchange, target) - 1));
        assertEquals(Exchange.Result.BAD_OFFER,
                exchange.makeOffer(RIVAL, target.person().id(), Staff.Role.WORKER, Offer.MAX_MULTIPLE * asking(exchange, target) + 1));
        assertEquals(Exchange.Result.NO_SUCH_PERSON, exchange.makeOffer(BOSS, target.person().id(), Staff.Role.WORKER, asking(exchange, target)),
                "nobody poaches their own staff");
        assertEquals(Exchange.Result.OK, exchange.makeOffer(RIVAL, target.person().id(), Staff.Role.WORKER, asking(exchange, target)));
        assertEquals(Exchange.Result.OFFER_OPEN, exchange.makeOffer(RIVAL, exchange.rivalStaff(RIVAL).getLast().person().id(),
                Staff.Role.WORKER, asking(exchange, target)), "one open offer at a time");
    }

    /** The headhunter's retainer is paid at once and kept whatever happens, and their fee only on the move. */
    @Test
    void theRetainerIsPaidAtOnceAndTheFeeOnTheMove() {
        Exchange exchange = founded(5);
        checkedDays(exchange, Offer.SETTLING_DAYS);
        Exchange.Employed target = target(exchange);
        long offer = Offer.MAX_MULTIPLE * asking(exchange, target);
        long vault = rival(exchange).vaultCents();
        assertEquals(Exchange.Result.OK, exchange.makeOffer(RIVAL, target.person().id(), Staff.Role.WORKER, offer));
        assertEquals(vault - Offer.RETAINER_DAYS * offer, rival(exchange).vaultCents());
        assertEquals(Offer.RETAINER_DAYS * offer, exchange.ledger().total(Ledger.Line.HEADHUNTER_FEES));
        untilTempted(exchange);
        assertTrue(exchange.account(BOSS).takeNotices().stream().anyMatch(notice -> notice.key().equals("poach_tempted")));
        UUID trader = target.person().id();
        for (int d = 0; d < 7 && boss(exchange).employee(trader) != null; d++) {
            checkedDay(exchange);
        }
        assertNull(boss(exchange).employee(trader), "silence lets them go");
        Staff moved = rival(exchange).employee(trader);
        assertNotNull(moved);
        assertEquals(offer, moved.payCents());
        assertEquals(Staff.Role.WORKER, moved.role());
        assertTrue(rival(exchange).offer().isEmpty());
        assertEquals((Offer.RETAINER_DAYS + Offer.FEE_DAYS) * offer, exchange.ledger().total(Ledger.Line.HEADHUNTER_FEES));
        assertFalse(boss(exchange).welcomes(trader), "they won't go straight back");
        assertFalse(moved.approachable(today(exchange)), "a new hire settles in before anyone can approach them");
        assertTrue(exchange.account(RIVAL).takeNotices().stream().anyMatch(notice -> notice.key().equals("poach_joined")));
        assertTrue(exchange.market().news().stream().anyMatch(news -> news.id().equals("company_poached")
                && news.args().equals(List.of(moved.name(), "Rival Quarry", "Boss Quarry"))), "a move is a public headline");
        assertEquals("Boss Quarry", exchange.career(trader).lastEmployer(), "career records the employer they left");
        assertEquals(2, exchange.career(trader).jobsHeld(), "career counts the new post");
    }

    /** The boss matches the offer: they stay on that pay, and the rival is out its retainer. */
    @Test
    void aMatchedOfferKeepsThemOnThatPay() {
        Exchange exchange = tempted(7);
        Offer offer = rival(exchange).offer().orElseThrow();
        assertEquals(Exchange.Result.NO_SUCH_OFFER, exchange.answerOffer(BOSS, offer.trader(), true, offer.payCents() + 1));
        assertEquals(Exchange.Result.NO_SUCH_PERSON, exchange.answerOffer(RIVAL, offer.trader(), true, offer.payCents()));
        assertEquals(Exchange.Result.OK, exchange.answerOffer(BOSS, offer.trader(), true, offer.payCents()));
        for (int d = 0; d < 7 && rival(exchange).offer().isPresent(); d++) {
            checkedDay(exchange);
        }
        Staff kept = boss(exchange).employee(offer.trader());
        assertNotNull(kept);
        assertEquals(offer.payCents(), kept.payCents());
        assertNull(rival(exchange).employee(offer.trader()));
        assertEquals(Offer.RETAINER_DAYS * offer.payCents(), exchange.ledger().total(Ledger.Line.HEADHUNTER_FEES));
        assertFalse(kept.approachable(today(exchange)), "a matched offer leaves them alone for a while");
        assertEquals(Exchange.Result.NOT_APPROACHABLE, exchange.makeOffer(RIVAL, offer.trader(), Staff.Role.WORKER, offer.payCents()));
        checkedDays(exchange, Offer.MEMORY_DAYS);
        assertTrue(boss(exchange).employee(offer.trader()).approachable(today(exchange)));
    }

    /** Silence must take exactly the path that letting them go does, or a boss who never reads the Terminal could do better. */
    @Test
    void silenceIsExactlyLettingThemGo() {
        for (long seed = 0; seed < 3; seed++) {
            Exchange answered = tempted(seed);
            Exchange silent = tempted(seed);
            Offer offer = answered.company(RIVAL).orElseThrow().offer().orElseThrow();
            assertEquals(Exchange.Result.OK, answered.answerOffer(BOSS, offer.trader(), false, offer.payCents()));
            checkedDays(answered, 30);
            checkedDays(silent, 30);
            assertEquals(staffOf(answered, BOSS), staffOf(silent, BOSS), "seed " + seed);
            assertEquals(staffOf(answered, RIVAL), staffOf(silent, RIVAL), "seed " + seed);
            assertEquals(answered.company(BOSS).orElseThrow().vaultCents(), silent.company(BOSS).orElseThrow().vaultCents());
            assertEquals(answered.company(RIVAL).orElseThrow().vaultCents(), silent.company(RIVAL).orElseThrow().vaultCents());
        }
    }

    private static List<String> staffOf(Exchange exchange, UUID owner) {
        List<String> staff = new ArrayList<>();
        exchange.company(owner).orElseThrow().staff().forEach(person -> staff.add(person.name() + " " + person.payCents() + " " + person.morale()));
        return staff;
    }

    /**
     * Moving your own staff to your second account's company must cost more than firing them, or poaching would be the way to fire.
     * Nobody is tempted by less than their pay, and the retainer and fee are more days of it than severance is.
     */
    @Test
    void aMoveAlwaysCostsMoreThanAFiring() {
        Exchange exchange = founded(11);
        checkedDays(exchange, 30);
        for (Staff person : boss(exchange).staff()) {
            for (int mood = 0; mood < Staff.MOOD_TIERS; mood++) {
                person.spirits.mood = mood;
                assertFalse(person.tempted(person.payCents() - 1, 0), "tempted by a pay cut");
            }
        }
        assertTrue(Offer.RETAINER_DAYS + Offer.FEE_DAYS > PlayerCompany.SEVERANCE_DAYS);
    }

    /** An offer turned down leaves them alone for a while. */
    @Test
    void aDeclinedOfferLeavesThemAloneForAWhile() {
        Exchange exchange = founded(13);
        checkedDays(exchange, Offer.SETTLING_DAYS);
        // Someone content, whose asking pay is what they earn now. Nobody content is tempted by that.
        Exchange.Employed target = exchange.rivalStaff(RIVAL).stream()
                .filter(entry -> entry.staff().role() == Staff.Role.WORKER && entry.staff().mood() == 0).findFirst().orElseThrow();
        assertEquals(target.staff().payCents(), asking(exchange, target));
        UUID trader = target.person().id();
        assertEquals(Exchange.Result.OK, exchange.makeOffer(RIVAL, trader, Staff.Role.WORKER, asking(exchange, target)));
        for (int d = 0; d < 8 && rival(exchange).offer().isPresent(); d++) {
            checkedDay(exchange);
        }
        assertTrue(rival(exchange).offer().isEmpty());
        assertTrue(exchange.account(RIVAL).takeNotices().stream().anyMatch(notice -> notice.key().equals("poach_declined")));
        assertTrue(exchange.account(BOSS).takeNotices().stream().noneMatch(notice -> notice.key().startsWith("poach_")),
                "an offer turned down never reaches the boss");
        assertEquals(Exchange.Result.NOT_APPROACHABLE, exchange.makeOffer(RIVAL, trader, Staff.Role.WORKER, asking(exchange, target)));
        checkedDays(exchange, Offer.MEMORY_DAYS);
        assertEquals(Exchange.Result.OK, exchange.makeOffer(RIVAL, trader, Staff.Role.WORKER, asking(exchange, target)));
    }

    /** An offer to someone who has left their job lapses, and the retainer is gone. */
    @Test
    void anOfferLapsesWhenTheyLeave() {
        Exchange exchange = founded(17);
        checkedDays(exchange, Offer.SETTLING_DAYS);
        Exchange.Employed target = target(exchange);
        assertEquals(Exchange.Result.OK, exchange.makeOffer(RIVAL, target.person().id(), Staff.Role.WORKER, asking(exchange, target)));
        assertEquals(Exchange.Result.OK, exchange.fire(BOSS, target.person().id()));
        checkedDay(exchange);
        assertTrue(rival(exchange).offer().isEmpty());
        assertTrue(exchange.account(RIVAL).takeNotices().stream().anyMatch(notice -> notice.key().equals("poach_lapsed")));
    }

    /** An offer with the boss, and when someone was last approached, come back from a save. */
    @Test
    void offersSurviveASave() {
        Exchange exchange = tempted(19);
        Offer offer = rival(exchange).offer().orElseThrow();
        exchange.answerOffer(BOSS, offer.trader(), true, offer.payCents());
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        loaded.setTraders(true, true);
        assertEquals(offer.answered(true), rival(loaded).offer().orElseThrow());
        for (int d = 0; d < 7 && rival(loaded).offer().isPresent(); d++) {
            checkedDay(loaded);
        }
        Staff kept = boss(loaded).employee(offer.trader());
        assertEquals(offer.payCents(), kept.payCents());
        Exchange again = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, loaded).getOrThrow()).getOrThrow());
        assertFalse(boss(again).employee(offer.trader()).approachable(today(again)), "when they were approached is saved");
    }
}
