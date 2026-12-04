package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.day;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Staff morale, raises and walkouts. */
class MoraleTest {
    private static final UUID OWNER = new UUID(0, 1);
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");

    /** How an owner answers raise requests. */
    private enum Policy { GRANT, REFUSE, SILENT }

    private static Exchange founded(long seed, BusinessType type) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.step(true);
        exchange.deposit(OWNER, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, type.id(), "Morale Co"));
        List<Person> traders = exchange.applicants();
        int next = 0;
        if (type.officeStaff()) {
            exchange.hire(OWNER, traders.get(next++).id(), Staff.Role.MANAGER);
            exchange.hire(OWNER, traders.get(next++).id(), Staff.Role.ACCOUNTANT);
        }
        for (int i = 0; i < type.teamSize() && next < traders.size(); i++) {
            exchange.hire(OWNER, traders.get(next++).id(), Staff.Role.WORKER);
        }
        return exchange;
    }

    private static void answer(Exchange exchange, Policy policy) {
        if (policy == Policy.SILENT) {
            return;
        }
        PlayerCompany company = exchange.company(OWNER).orElse(null);
        if (company == null) {
            return;
        }
        for (Staff person : company.staff()) {
            if (person.requestCents() > 0 && person.answer() == Staff.NO_ANSWER) {
                assertEquals(Exchange.Result.OK, exchange.answerRaise(OWNER, person.person(), policy == Policy.GRANT, person.requestCents()));
            }
        }
    }

    /** What a run of a company did, and checks along the way that nobody walked out unwarned. */
    private record Run(int quits, int requests, int strikes, long vault, long wages, List<Long> pays) {
    }

    private static Run run(long seed, BusinessType type, Policy policy, int days) {
        Exchange exchange = founded(seed, type);
        int quits = 0;
        int requests = 0;
        int strikes = 0;
        for (int d = 0; d < days && exchange.company(OWNER).isPresent(); d++) {
            Map<String, Staff> before = new HashMap<>();
            exchange.company(OWNER).orElseThrow().staff().forEach(person -> before.put(person.name(), person));
            Map<String, Integer> moods = new HashMap<>();
            before.forEach((name, person) -> moods.put(name, person.mood()));
            day(exchange);
            for (Notice notice : exchange.account(OWNER).takeNotices()) {
                if (notice.key().startsWith("company_staff_quit_")) {
                    quits++;
                    String name = notice.args().getFirst();
                    assertEquals(Staff.LEAVING, moods.get(name), name + " quit without their mood having warned the owner at an earlier payday");
                    assertNotEquals(Temperament.STOIC, before.get(name).temperament, "a stoic never quits over morale");
                    assertTrue(exchange.career(before.get(name).person()).jobsQuit() > 0, "the walkout goes on the career record");
                } else if (notice.key().equals("company_raise_asked")) {
                    requests++;
                } else if (notice.key().equals("strike_started")) {
                    strikes++;
                }
            }
            answer(exchange, policy);
            assertEquals(0, exchange.ledgerMismatch(), "the books balance through raises and walkouts, day " + d);
            assertEquals(0, exchange.wagesMismatch());
        }
        PlayerCompany company = exchange.company(OWNER).orElse(null);
        return new Run(quits, requests, strikes, company == null ? -1 : company.vaultCents(), exchange.ledger().total(Ledger.Line.COMPANY_WAGES),
                company == null ? List.of() : company.staff().stream().map(Staff::payCents).toList());
    }

    @Test
    void nobodyQuitsWithoutWarningAndRefusingCostsStaff() {
        int refusedQuits = 0;
        int grantedQuits = 0;
        int requests = 0;
        int refusedStrikes = 0;
        int grantedStrikes = 0;
        long refusedWages = 0;
        long grantedWages = 0;
        for (long seed = 0; seed < 4; seed++) {
            for (BusinessType type : List.of(QUARRY, COOP)) {
                Run refused = run(seed, type, Policy.REFUSE, 300);
                Run granted = run(seed, type, Policy.GRANT, 300);
                refusedQuits += refused.quits();
                grantedQuits += granted.quits();
                refusedWages += refused.wages();
                grantedWages += granted.wages();
                requests += refused.requests() + granted.requests();
                refusedStrikes += refused.strikes();
                grantedStrikes += granted.strikes();
            }
        }
        System.out.printf("Morale over 8 company-years: %d requests, %d walkouts refusing every raise, %d granting every raise%n",
                requests, refusedQuits, grantedQuits);
        System.out.printf("Strikes: %d refusing every raise, %d granting every raise%n", refusedStrikes, grantedStrikes);
        assertTrue(requests > 0, "someone should ask for a raise in a year");
        assertTrue(refusedQuits > 0, "an owner who refuses everything should lose someone in a year");
        assertTrue(grantedQuits < refusedQuits, "granting raises keeps staff");
        assertTrue(grantedWages > refusedWages, "and costs wages");
        assertTrue(refusedStrikes > grantedStrikes, "refusing everything brings the staff out on strike now and then");
    }

    /** An owner who never reads the Terminal must never do better than one who answers, so silence is exactly a refusal. */
    @Test
    void silenceIsExactlyARefusal() {
        for (long seed = 0; seed < 3; seed++) {
            Run refused = run(seed, QUARRY, Policy.REFUSE, 200);
            Run silent = run(seed, QUARRY, Policy.SILENT, 200);
            assertEquals(refused, silent, "seed " + seed);
        }
    }

    private static Person person(Temperament temperament) {
        Exchange exchange = TestCompanies.exchange(5);
        return exchange.applicants().stream().filter(p -> p.temperament() == temperament).findFirst().orElseThrow();
    }

    private static Staff hired(Person person, long day) {
        Staff staff = Staff.applicant(person, QUARRY, Staff.Role.WORKER);
        staff.hire(day);
        return staff;
    }

    /** Days of work and paydays for one person, returning the first day they asked for a raise, or -1. */
    private static long firstRequest(Staff person, Staff.Outlook outlook, int days) {
        for (long day = 1; day <= days; day++) {
            person.feel(true, false, outlook);
            if (day % PlayerCompany.PAYDAY_INTERVAL == 0) {
                person.writeMood();
                if (person.askForRaise(day, outlook) > 0) {
                    return day;
                }
            }
        }
        return -1;
    }

    @Test
    void wellPaidStaffStayContentForAWhileButAskEventually() {
        Staff.Outlook outlook = new Staff.Outlook(0.5, 0.5, 1, -1, 0);
        Staff person = hired(person(Temperament.MOMENTUM), 0);
        long asked = firstRequest(person, outlook, 365);
        assertTrue(asked > 45, "asked after " + asked + " days");
        assertTrue(asked > 0 && asked < 240, "but within a few months: " + asked);
        assertTrue(person.requestCents() > person.payCents());

        // Someone who has lost their savings needs the money at once.
        Staff broke = hired(person(Temperament.MAVERICK), 0);
        long needy = firstRequest(broke, new Staff.Outlook(0.5, 0.5, 0.3, -1, 0), 365);
        assertTrue(needy > 0 && needy <= 2 * PlayerCompany.PAYDAY_INTERVAL, "asked after " + needy + " days");
        assertTrue(broke.requestCents() > broke.payCents() * 1.15, "a maverick who lost their savings wants a lot more");
    }

    @Test
    void aGrantedRaiseIsPaidFromPaydayAndCheersThemUp() {
        Staff person = hired(person(Temperament.METHODICAL), 0);
        Staff.Outlook broke = new Staff.Outlook(0.5, 0.5, 0.3, -1, 0);
        assertTrue(firstRequest(person, broke, 60) > 0);
        long pay = person.payCents();
        long request = person.requestCents();
        assertTrue(person.answerRequest(true));
        assertEquals(pay, person.payCents(), "nothing changes until payday");
        double morale = person.morale();
        assertEquals(Staff.GRANTED, person.settleRequest(70));
        assertEquals(request, person.payCents());
        assertTrue(person.morale() > morale);
        assertEquals(0, person.requestCents());
        assertFalse(person.answerRequest(true), "nothing to answer now");
    }

    @Test
    void aTrendChaserWhoWinsBigFeelsAboveTheJob() {
        Staff chaser = hired(person(Temperament.MOMENTUM), 0);
        Staff investor = hired(person(Temperament.METHODICAL), 0);
        for (Staff person : List.of(chaser, investor)) {
            person.feel(true, false, new Staff.Outlook(0.5, 0.5, 1, 4, 0.1));
        }
        double chaserBefore = chaser.morale();
        double investorBefore = investor.morale();
        for (Staff person : List.of(chaser, investor)) {
            person.feel(true, false, new Staff.Outlook(0.5, 0.5, 1.6, 5, 0.6));
        }
        assertTrue(chaser.morale() < chaserBefore - 0.15, "a big week makes a momentum hire restless");
        assertTrue(investor.morale() > investorBefore - 0.05, "anyone else just banks it");
    }

    /** Sets someone up as having been "updating their CV" for a few paydays, and runs the next payday. */
    private static PlayerCompany.Day walkout(Person who, boolean refusedLately, double loyalty) {
        PlayerCompany company = PlayerCompany.found("Walkout Ltd", QUARRY, 1, 0, PlayerCompany.Legacy.NONE, 0);
        Staff person = hired(who, 0);
        company.hire(person);
        person.spirits.morale = 0;
        person.spirits.mood = Staff.LEAVING;
        person.spirits.leavingPaydays = 3;
        long payday = 2L * PlayerCompany.PAYDAY_INTERVAL - 1;
        person.spirits.refusedDay = refusedLately ? payday - 7 : payday - 100;
        Staff.Outlook outlook = new Staff.Outlook(0.5, loyalty, 1, -1, 0);
        for (long day = 1; day < payday; day++) {
            company.runDay(0, Map.of(person.person(), outlook));
            person.spirits.morale = 0;
        }
        return company.runDay(0, Map.of(person.person(), outlook));
    }

    @Test
    void aWalkoutAfterARefusalPaysHalfTheSeveranceAndTheyStayAway() {
        Person chaser = person(Temperament.MOMENTUM);
        long severance = PlayerCompany.severanceCents(Staff.applicant(chaser, QUARRY, Staff.Role.WORKER));

        PlayerCompany.Day driven = walkout(chaser, true, 0.9);
        PlayerCompany.StaffNews quit = driven.staffNews().stream().filter(news -> news.kind() == PlayerCompany.StaffNews.Kind.QUIT).findFirst().orElseThrow();
        assertEquals(severance / 2, quit.cents(), "constructive dismissal");

        PlayerCompany.Day free = walkout(chaser, false, 0.9);
        assertEquals(0, free.staffNews().stream().filter(news -> news.kind() == PlayerCompany.StaffNews.Kind.QUIT).findFirst().orElseThrow().cents());

        PlayerCompany.Day bear = walkout(person(Temperament.STOIC), true, 0);
        assertTrue(bear.staffNews().stream().noneMatch(news -> news.kind() == PlayerCompany.StaffNews.Kind.QUIT), "stoics expected nothing better");
    }

    @Test
    void someoneWhoLeftWontComeBackForAFewWeeks() {
        Exchange exchange = founded(2, COOP);
        PlayerCompany company = exchange.company(OWNER).orElseThrow();
        Staff person = company.staff().getFirst();
        assertEquals(Exchange.Result.OK, exchange.fire(OWNER, person.person()));
        assertEquals(Exchange.Result.WONT_RETURN, exchange.hire(OWNER, person.person(), Staff.Role.WORKER));
        for (int d = 0; d < PlayerCompany.RETURN_DAYS; d++) {
            day(exchange);
        }
        assertEquals(Exchange.Result.OK, exchange.hire(OWNER, person.person(), Staff.Role.WORKER), "but they'll come back in the end");
    }

    @Test
    void answersAreChecked() {
        Exchange exchange = founded(2, QUARRY);
        Staff person = exchange.company(OWNER).orElseThrow().staff().getFirst();
        assertEquals(Exchange.Result.NO_SUCH_REQUEST, exchange.answerRaise(OWNER, person.person(), true, 100), "nobody has asked");
        person.spirits.request = person.payCents() + 50;
        assertEquals(Exchange.Result.NO_SUCH_REQUEST, exchange.answerRaise(OWNER, person.person(), true, person.payCents() + 49),
                "an answer to a different request");
        assertEquals(Exchange.Result.OK, exchange.answerRaise(OWNER, person.person(), true, person.payCents() + 50));
        assertEquals(Exchange.Result.NO_SUCH_PERSON, exchange.answerRaise(OWNER, new UUID(5, 5), true, 1));
        assertEquals(Exchange.Result.NO_COMPANY, exchange.answerRaise(new UUID(9, 9), person.person(), true, 1));
    }

    @Test
    void spiritsAreSavedAndStaffFromBeforeMoraleStillLoad() {
        Staff person = hired(person(Temperament.MAVERICK), 0);
        firstRequest(person, new Staff.Outlook(0.5, 0.5, 0.3, -1, 0), 60);
        person.answerRequest(true);
        Staff loaded = Staff.CODEC.parse(JsonOps.INSTANCE, Staff.CODEC.encodeStart(JsonOps.INSTANCE, person).getOrThrow()).getOrThrow();
        assertEquals(person.morale(), loaded.morale());
        assertEquals(person.mood(), loaded.mood());
        assertEquals(person.requestCents(), loaded.requestCents());
        assertEquals(person.answer(), loaded.answer());
        assertEquals(person.spirits.expected, loaded.spirits.expected);

        var json = Staff.CODEC.encodeStart(JsonOps.INSTANCE, person).getOrThrow().getAsJsonObject();
        json.remove("spirits");
        Staff old = Staff.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertEquals(Staff.NO_MOOD, old.mood());
        old.feel(true, false, Staff.Outlook.USUAL);
        assertEquals(old.target(true, false, Staff.Outlook.USUAL), old.morale(), 1e-9, "someone from before morale starts at their target");
        assertTrue(Trader.Record.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"weeks_traded\": 4}")).getOrThrow().jobsQuit() == 0);
    }
}
