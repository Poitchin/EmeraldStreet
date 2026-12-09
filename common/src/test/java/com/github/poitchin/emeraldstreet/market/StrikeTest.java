package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.day;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Staff working to rule over pay. */
class StrikeTest {
    private static final UUID OWNER = new UUID(0, 1);
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    /** The first payday on which anyone hired on day 0 has a mood. */
    private static final long FIRST_PAYDAY = 2L * PlayerCompany.PAYDAY_INTERVAL - 1;
    private static final double DISGRUNTLED = 0.36;
    private static final double CONTENT = 0.9;

    private static List<Trader> traders() {
        Exchange exchange = TestCompanies.exchange(5);
        exchange.setTraders(true, true);
        exchange.step(true);
        return exchange.traders();
    }

    /** A quarry whose staff are pinned at the given morale, so that only a strike decides who stays. */
    private record Pinned(PlayerCompany company, List<Staff> staff, List<Double> morale) {
        PlayerCompany.Day run(long day) {
            // Each run is the company's next day, so the days given must follow on.
            assertEquals(company.clock() + 1, day, "days run in order");
            PlayerCompany.Day result = company.runDay(0, Map.of());
            for (int i = 0; i < staff.size(); i++) {
                staff.get(i).spirits.morale = morale.get(i);
            }
            return result;
        }

        /** Runs every day from {@code from} to {@code to}, and returns the staff news of them all. */
        List<PlayerCompany.StaffNews> runTo(long from, long to) {
            List<PlayerCompany.StaffNews> news = new ArrayList<>();
            for (long day = from; day <= to; day++) {
                news.addAll(run(day).staffNews());
            }
            return news;
        }
    }

    private static Pinned pinned(List<Trader> people, List<Double> morale) {
        PlayerCompany company = PlayerCompany.found("Picket Line Ltd", QUARRY, 1, 0, PlayerCompany.Legacy.NONE, 0);
        List<Staff> staff = new ArrayList<>();
        for (Trader trader : people) {
            Staff person = Staff.applicant(trader.person(), QUARRY, Staff.Role.WORKER);
            company.hire(person);
            staff.add(person);
        }
        Pinned pinned = new Pinned(company, staff, morale);
        for (int i = 0; i < staff.size(); i++) {
            staff.get(i).spirits.morale = morale.get(i);
        }
        return pinned;
    }

    private static List<Trader> strikers(int count) {
        return traders().stream().filter(trader -> trader.personality() != Trader.Personality.PERMABEAR).limit(count).toList();
    }

    private static List<Double> moods(int disgruntled, int content) {
        List<Double> morale = new ArrayList<>();
        for (int i = 0; i < disgruntled; i++) {
            morale.add(DISGRUNTLED);
        }
        for (int i = 0; i < content; i++) {
            morale.add(CONTENT);
        }
        return morale;
    }

    private static boolean started(List<PlayerCompany.StaffNews> news) {
        return news.stream().anyMatch(item -> item.kind() == PlayerCompany.StaffNews.Kind.STRIKE_STARTED);
    }

    @Test
    void itTakesTwoAndHalfTheStaff() {
        assertFalse(started(pinned(strikers(1), moods(1, 0)).runTo(1, FIRST_PAYDAY)), "one person alone just asks for a raise");
        assertFalse(started(pinned(strikers(5), moods(2, 3)).runTo(1, FIRST_PAYDAY)), "two of five isn't half");
        Pinned half = pinned(strikers(4), moods(2, 2));
        assertFalse(started(half.runTo(1, FIRST_PAYDAY - PlayerCompany.PAYDAY_INTERVAL)), "nobody has a mood in their first week");
        List<PlayerCompany.StaffNews> news = half.runTo(FIRST_PAYDAY - PlayerCompany.PAYDAY_INTERVAL + 1, FIRST_PAYDAY);
        assertTrue(started(news), "two of four is");
        Strike strike = half.company().strike().orElseThrow();
        assertEquals(2, strike.demands().size());
        assertTrue(strike.striking(half.staff().get(0).person()) && strike.striking(half.staff().get(1).person()));
        assertFalse(strike.striking(half.staff().get(2).person()), "the content ones keep working");

        Trader bear = traders().stream().filter(trader -> trader.personality() == Trader.Personality.PERMABEAR).findFirst().orElseThrow();
        assertFalse(started(pinned(List.of(bear, strikers(1).getFirst()), moods(2, 0)).runTo(1, FIRST_PAYDAY)),
                "a permabear never expected better, so one other is alone");
    }

    @Test
    void strikersWorkToRuleOnFullPayAndMakeOneRequest() {
        Pinned pinned = pinned(strikers(3), moods(3, 0));
        List<PlayerCompany.StaffNews> news = pinned.runTo(1, FIRST_PAYDAY);
        Strike strike = pinned.company().strike().orElseThrow();
        assertTrue(news.stream().noneMatch(item -> item.kind() == PlayerCompany.StaffNews.Kind.ASKED), "the strike is their request");
        long extra = 0;
        for (Staff person : pinned.staff()) {
            assertEquals(0, person.requestCents(), "any request of their own is withdrawn");
            assertTrue(strike.demand(person.person()) > person.payCents(), "and each asks for more");
            assertEquals(person.workFactor() * Strike.WORK_SHARE, pinned.company().work(person), 1e-12, "doing half their work");
            extra += strike.demand(person.person()) - person.payCents();
        }
        PlayerCompany.StaffNews start = news.stream().filter(item -> item.kind() == PlayerCompany.StaffNews.Kind.STRIKE_STARTED).findFirst().orElseThrow();
        assertEquals(extra, start.cents(), "the notice says what granting it adds to a day's wages");
        assertEquals(3, start.line());

        long owedBefore = pinned.company().wagesDueCents();
        pinned.run(FIRST_PAYDAY + 1);
        assertEquals(owedBefore + pinned.staff().stream().mapToLong(Staff::payCents).sum(), pinned.company().wagesDueCents(),
                "and paid in full");
    }

    @Test
    void grantingPaysWhatTheyAskedAndEndsIt() {
        Pinned pinned = pinned(strikers(2), moods(2, 0));
        pinned.runTo(1, FIRST_PAYDAY);
        Strike strike = pinned.company().strike().orElseThrow();
        pinned.company().answerStrike(Staff.GRANTED);
        List<PlayerCompany.StaffNews> news = pinned.runTo(FIRST_PAYDAY + 1, FIRST_PAYDAY + PlayerCompany.PAYDAY_INTERVAL);
        assertTrue(news.stream().anyMatch(item -> item.kind() == PlayerCompany.StaffNews.Kind.STRIKE_GRANTED));
        assertTrue(pinned.company().strike().isEmpty());
        for (Staff person : pinned.staff()) {
            assertEquals(strike.demand(person.person()), person.payCents());
            assertEquals(person.workFactor(), pinned.company().work(person), 1e-12, "back to work");
        }
        assertFalse(started(pinned.runTo(FIRST_PAYDAY + PlayerCompany.PAYDAY_INTERVAL + 1, FIRST_PAYDAY + Strike.COOLDOWN_DAYS - 1)),
                "still disgruntled, but the last strike was too recent");
        assertTrue(started(pinned.runTo(FIRST_PAYDAY + Strike.COOLDOWN_DAYS, FIRST_PAYDAY + Strike.COOLDOWN_DAYS)),
                "until four weeks have passed");
    }

    @Test
    void theSecondRefusalSendsThemOutTogetherWithHalfTheirSeverance() {
        Pinned pinned = pinned(strikers(3), moods(2, 1));
        pinned.runTo(1, FIRST_PAYDAY);
        Staff first = pinned.staff().get(0);
        Staff second = pinned.staff().get(1);
        Staff content = pinned.staff().get(2);
        long refusedDay = FIRST_PAYDAY + PlayerCompany.PAYDAY_INTERVAL;
        pinned.company().answerStrike(Staff.REFUSED);
        List<PlayerCompany.StaffNews> news = pinned.runTo(FIRST_PAYDAY + 1, refusedDay);
        assertTrue(news.stream().anyMatch(item -> item.kind() == PlayerCompany.StaffNews.Kind.STRIKE_REFUSED && item.line() == 1));
        assertEquals(1, pinned.company().strike().orElseThrow().refusals(), "it goes on");
        assertEquals(refusedDay, first.spirits.refusedDay, "and each of them takes it as a refusal");

        long walkoutDay = refusedDay + PlayerCompany.PAYDAY_INTERVAL;
        pinned.runTo(refusedDay + 1, walkoutDay - 1);
        long firstWeek = first.owedCents() + first.payCents();
        long firstSeverance = PlayerCompany.severanceCents(first) / 2;
        PlayerCompany.Day day = pinned.run(walkoutDay);
        List<PlayerCompany.StaffNews> out = day.staffNews().stream().filter(item -> item.kind() == PlayerCompany.StaffNews.Kind.WALKED_OUT).toList();
        assertEquals(2, out.size(), "silence the second time is a refusal too");
        assertEquals(firstSeverance, out.get(0).cents(), "the week's pay goes out with everyone's, and half the severance on top");
        assertEquals(PlayerCompany.severanceCents(second) / 2, out.get(1).cents());
        assertEquals(firstWeek + firstSeverance, day.paid().get(first.person()));
        assertEquals(List.of(content), pinned.company().staff());
        assertTrue(pinned.company().strike().isEmpty());
        assertFalse(pinned.company().welcomes(first.person()), "and they won't be back for a while");
    }

    @Test
    void someoneFiredOrPaidWhatTheyAskedLeavesTheStrike() {
        Pinned pinned = pinned(strikers(3), moods(3, 0));
        pinned.runTo(1, FIRST_PAYDAY);
        Strike strike = pinned.company().strike().orElseThrow();
        pinned.company().leave(pinned.staff().get(0));
        pinned.staff().get(1).grant(strike.demand(pinned.staff().get(1).person()));
        pinned.runTo(FIRST_PAYDAY + 1, FIRST_PAYDAY + PlayerCompany.PAYDAY_INTERVAL);
        Strike now = pinned.company().strike().orElseThrow();
        assertEquals(List.of(pinned.staff().get(2).person().toString()), List.copyOf(now.demands().keySet()));
        assertEquals(1, now.refusals());
    }

    /** What an owner does about raises and strikes, and what a run of their company came to. */
    private enum Answer { REFUSE, SILENT }

    private record Run(int strikes, int walkouts, long vault, long wages, List<Long> pays) {
    }

    private static Exchange founded(long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.step(true);
        exchange.deposit(OWNER, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Strike Co"));
        List<Person> traders = TestCompanies.applicants(exchange);
        exchange.hire(OWNER, traders.get(0).id(), Staff.Role.MANAGER);
        exchange.hire(OWNER, traders.get(1).id(), Staff.Role.ACCOUNTANT);
        for (int i = 2; i < 2 + QUARRY.teamSize() && i < traders.size(); i++) {
            exchange.hire(OWNER, traders.get(i).id(), Staff.Role.WORKER);
        }
        return exchange;
    }

    private static Run run(long seed, Answer answer, int days) {
        Exchange exchange = founded(seed);
        int strikes = 0;
        int walkouts = 0;
        for (int d = 0; d < days && exchange.company(OWNER).isPresent(); d++) {
            if (d == 8) {
                // Always one strike, so that the comparison never passes on a run without any.
                assertEquals(Exchange.Result.OK, exchange.forceStrike(OWNER));
            }
            day(exchange);
            for (Notice notice : exchange.account(OWNER).takeNotices()) {
                strikes += notice.key().equals("strike_started") ? 1 : 0;
                walkouts += notice.key().equals("strike_walkout") ? 1 : 0;
            }
            PlayerCompany company = exchange.company(OWNER).orElse(null);
            if (answer == Answer.REFUSE && company != null) {
                for (Staff person : company.staff()) {
                    if (person.requestCents() > 0 && person.answer() == Staff.NO_ANSWER) {
                        exchange.answerRaise(OWNER, person.person(), false, person.requestCents());
                    }
                }
                if (company.strike().isPresent()) {
                    assertEquals(Exchange.Result.OK, exchange.answerStrike(OWNER, false));
                }
            }
            assertEquals(0, exchange.ledgerMismatch(), "the books balance through strikes and walkouts, day " + d);
            assertEquals(0, exchange.wagesMismatch());
        }
        PlayerCompany company = exchange.company(OWNER).orElse(null);
        return new Run(strikes, walkouts, company == null ? -1 : company.vaultCents(), exchange.ledger().total(Ledger.Line.COMPANY_WAGES),
                company == null ? List.of() : company.staff().stream().map(Staff::payCents).toList());
    }

    /** An owner who never reads the Terminal must never do better than one who answers, so silence is exactly a refusal. */
    @Test
    void silenceIsExactlyARefusal() {
        int strikes = 0;
        int walkouts = 0;
        for (long seed = 0; seed < 3; seed++) {
            Run refused = run(seed, Answer.REFUSE, 200);
            Run silent = run(seed, Answer.SILENT, 200);
            assertEquals(refused, silent, "seed " + seed);
            strikes += refused.strikes();
            walkouts += refused.walkouts();
        }
        System.out.printf("Strikes over 3 quarries refusing everything for 200 days: %d, %d of them ending in a walkout%n", strikes, walkouts);
        assertTrue(walkouts > 0, "refusing twice should end in a walkout");
    }

    @Test
    void answersAreChecked() {
        Exchange exchange = founded(2);
        assertEquals(Exchange.Result.NO_STRIKE, exchange.answerStrike(OWNER, true));
        assertEquals(Exchange.Result.NO_SUCH_PERSON, exchange.forceStrike(OWNER), "nobody has been here a week");
        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL; d++) {
            day(exchange);
        }
        assertEquals(Exchange.Result.OK, exchange.forceStrike(OWNER));
        assertEquals(Exchange.Result.STRIKE_OPEN, exchange.forceStrike(OWNER));
        assertTrue(exchange.account(OWNER).takeNotices().stream().anyMatch(notice -> notice.key().equals("strike_started")));
        assertEquals(Exchange.Result.OK, exchange.answerStrike(OWNER, true));
        assertEquals(Staff.GRANTED, exchange.company(OWNER).orElseThrow().strike().orElseThrow().answer());
        assertEquals(Exchange.Result.NO_COMPANY, exchange.answerStrike(new UUID(9, 9), true));
    }

    @Test
    void aStrikeIsSavedAndCompaniesFromBeforeStrikesStillLoad() {
        Pinned pinned = pinned(strikers(2), moods(2, 0));
        pinned.runTo(1, FIRST_PAYDAY);
        pinned.company().answerStrike(Staff.REFUSED);
        PlayerCompany loaded = PlayerCompany.CODEC.parse(JsonOps.INSTANCE,
                PlayerCompany.CODEC.encodeStart(JsonOps.INSTANCE, pinned.company()).getOrThrow()).getOrThrow();
        assertEquals(pinned.company().strike(), loaded.strike());

        var json = PlayerCompany.CODEC.encodeStart(JsonOps.INSTANCE, pinned.company()).getOrThrow().getAsJsonObject();
        json.remove("strike");
        json.remove("last_strike_day");
        PlayerCompany old = PlayerCompany.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertTrue(old.strike().isEmpty());
    }
}
