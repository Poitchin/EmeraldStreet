package com.github.poitchin.emeraldstreet.market;

import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for employee feedback: clue-bearing CVs, converging 3-part reviews, mood causes, weekly breakdown, and advice tracking. */
class EmployeeFeedbackTest {
    private static Exchange exchangeWithFunds(UUID owner) {
        Exchange exchange = TestCompanies.exchange(1L);
        exchange.deposit(owner, 500_000);
        return exchange;
    }

    @Test
    void habitLinesAreDeterministicAndCorrelatedWithTemperament() {
        int total = 400;
        int matched = 0;
        for (int i = 0; i < total; i++) {
            UUID id = new UUID(1000L + i, 2000L + i * 31L);
            Temperament temperament = Temperament.values()[i % Temperament.values().length];
            Person person = Person.drawn(id, "Villager " + i, temperament, null);
            int line = person.habitLine();
            assertEquals(line, person.habitLine(), "habitLine must be deterministic");
            assertTrue(line >= 0 && line < Staff.HABIT_LINES);
            if (line / Staff.HABIT_LINES_PER_TEMPERAMENT == temperament.ordinal()) {
                matched++;
            }
        }
        double rate = (double) matched / total;
        assertTrue(rate > 0.55 && rate < 0.85, "expected ~70% correlation, got " + rate);
    }

    @Test
    void reviewsConvergeAndAccountantDoublesReviewWeight() {
        BusinessType quarry = BusinessType.byId("quarry");
        Person workerPerson = Person.drawn(new UUID(1, 2), "Ada Ashdown", Temperament.METHODICAL, null);
        Staff solo = Staff.applicant(workerPerson, quarry, Staff.Role.WORKER);
        solo.hire(0);
        assertEquals(Staff.NO_REVIEW, solo.review());
        assertEquals(Staff.NO_CONFIDENCE, solo.confidenceTier());
        assertEquals(Staff.NO_FIT, solo.fitKey());
        assertEquals(Staff.NO_VALUE, solo.valueTier());

        // Without an Accountant: week 1 is Early, no fit yet; week 2 unlocks Forming + fit; week 5 reaches Settled.
        SplittableRandom rng = new SplittableRandom(42);
        solo.writeReview(quarry, false, rng);
        assertEquals(1, solo.reviewWeight());
        assertEquals(0, solo.confidenceTier());
        assertFalse(solo.audited());
        assertEquals(Staff.NO_FIT, solo.fitKey());
        assertNotEquals(Staff.NO_VALUE, solo.valueTier());

        solo.writeReview(quarry, false, rng);
        assertEquals(2, solo.reviewWeight());
        assertEquals(1, solo.confidenceTier());
        assertEquals("crew_methodical", solo.fitKey());

        for (int w = 0; w < 3; w++) {
            solo.writeReview(quarry, false, rng);
        }
        assertEquals(5, solo.reviewWeight());
        assertEquals(2, solo.confidenceTier());

        // With an Accountant: week 1 immediately reaches weight 2 (Forming, Audited, role fit unlocked).
        Staff audited = Staff.applicant(workerPerson, quarry, Staff.Role.ACCOUNTANT);
        audited.hire(0);
        audited.writeReview(quarry, true, new SplittableRandom(42));
        assertEquals(2, audited.reviewWeight());
        assertEquals(1, audited.confidenceTier());
        assertTrue(audited.audited());
        assertEquals("accountant_methodical", audited.fitKey());
    }

    @Test
    void roleFitCoversEveryRoleAndTemperament() {
        for (Staff.Role role : Staff.Role.values()) {
            for (Temperament temperament : Temperament.values()) {
                String key = Staff.roleFitKey(role, temperament);
                assertTrue(Staff.allFitKeys().contains(key), key);
            }
        }
    }

    @Test
    void valueTierDistinguishesBargainsFromOverpaidStaff() {
        BusinessType quarry = BusinessType.byId("quarry");
        // Find a high-skill person and a low-skill person deterministically.
        Person strong = null;
        Person weak = null;
        for (int i = 0; i < 200 && (strong == null || weak == null); i++) {
            Person p = Person.drawn(new UUID(99, i), "Test " + i, Temperament.METHODICAL, null);
            if (p.skill() > 1.4 && strong == null) {
                strong = p;
            }
            if (p.skill() < 0.7 && weak == null) {
                weak = p;
            }
        }
        Staff bargain = Staff.poached(strong, quarry, Staff.Role.WORKER, Math.round(quarry.wageCents() * 0.8), 0);
        bargain.hire(0);
        for (int w = 0; w < 8; w++) {
            bargain.writeReview(quarry, true, new SplittableRandom(7));
        }
        assertEquals(0, bargain.valueTier(), "high skill at below-base pay should be a bargain");

        Staff overpaid = Staff.poached(weak, quarry, Staff.Role.WORKER, Math.round(quarry.wageCents() * 1.8), 0);
        overpaid.hire(0);
        for (int w = 0; w < 8; w++) {
            overpaid.writeReview(quarry, true, new SplittableRandom(7));
        }
        assertEquals(3, overpaid.valueTier(), "low skill at inflated pay should be overpaid");
    }

    @Test
    void moodCausesExplainUnhappinessAndClearWhenContent() {
        BusinessType quarry = BusinessType.byId("quarry");
        Person person = Person.drawn(new UUID(5, 6), "Clem Bramble", Temperament.MOMENTUM, null);
        Staff staff = Staff.applicant(person, quarry, Staff.Role.WORKER);
        staff.hire(0);

        // Content staff get zero mood causes.
        staff.writeMood();
        assertEquals(0, staff.mood());
        staff.recordMoodCauses(7, false, true, new Staff.Outlook(0.5, 0.5, 0.1, -1, 0), 1);
        assertEquals(0, staff.moodCauses());

        // Drive morale down via refused raise, bad week, gloomy boss, low savings, and missed payday.
        staff.refuse(5);
        staff.missedPayday();
        Staff.Outlook needy = new Staff.Outlook(0.8, 0.2, 0.1, -1, 0);
        staff.feel(false, true, needy);
        staff.writeMood();
        assertTrue(staff.mood() >= 1);
        staff.recordMoodCauses(7, false, true, needy, 1);
        int causes = staff.moodCauses();
        assertTrue((causes & Staff.CAUSE_BAD_WEEK) != 0);
        assertTrue((causes & Staff.CAUSE_GLOOMY_BOSS) != 0);
        assertTrue((causes & Staff.CAUSE_LOW_SAVINGS) != 0);
        assertTrue((causes & Staff.CAUSE_REFUSED_RAISE) != 0);
        assertTrue((causes & Staff.CAUSE_MISSED_PAYDAY) != 0);
        assertTrue((causes & Staff.CAUSE_UNDERPAID) != 0);

        // Mild underpayment (e.g. 97% of wanted) that already makes someone restless still reports CAUSE_UNDERPAID.
        staff.spirits.refusedDay = -Staff.REFUSAL_MEMORY;
        staff.spirits.expected = staff.payCents() / 0.97;
        staff.recordMoodCauses(7, true, false, new Staff.Outlook(0.5, 0.5, 1.0, -1, 0), 0);
        assertTrue((staff.moodCauses() & Staff.CAUSE_UNDERPAID) != 0);
    }

    @Test
    void midWeekSavePreservesWeeklyBreakdownAndRoleWages() {
        UUID owner = new UUID(42, 1);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Midweek Co", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        List<Person> applicants = TestCompanies.applicants(exchange);
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(0).id(), Staff.Role.WORKER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(1).id(), Staff.Role.WORKER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(2).id(), Staff.Role.MANAGER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(3).id(), Staff.Role.ACCOUNTANT));
        long managerPay = company.employee(applicants.get(2).id()).payCents();
        long accountantPay = company.employee(applicants.get(3).id()).payCents();

        // Advance 3 days (mid-week), save & load, then finish the week to payday.
        for (int d = 0; d < 3; d++) {
            company.runDay(0.0, Map.of());
        }
        com.google.gson.JsonElement saved = Exchange.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = Exchange.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, saved).getOrThrow();
        PlayerCompany reloaded = loaded.company(owner).orElseThrow();
        for (int d = 3; d < PlayerCompany.PAYDAY_INTERVAL - 1; d++) {
            reloaded.runDay(0.0, Map.of());
        }
        PlayerCompany.WeeklySummary summary = reloaded.lastWeekSummary();
        assertTrue(summary.hasSummary());
        int firstWeekDays = PlayerCompany.PAYDAY_INTERVAL - 1;
        assertEquals(firstWeekDays * managerPay, summary.managerWageCents());
        assertEquals(firstWeekDays * accountantPay, summary.accountantWageCents());
        long reconstructed = summary.baseEarnedCents() + summary.managerDeltaCents() + summary.leadsDeltaCents()
                + summary.accountantSavedCents() - summary.cappedCents();
        assertEquals(reloaded.lastWeekEarnedCents(), reconstructed, "mid-week save/load must reconcile weekly breakdown");
    }

    @Test
    void ventureAdviceLeanMatchesTemperamentAndShelvesNeutralDoesNotCountAsCautious() {
        BusinessType startup = BusinessType.byId("disruptive_startup");
        Person maverickPerson = Person.drawn(new UUID(44, 1), "Mav Boss", Temperament.MAVERICK, null);
        Person stoicPerson = Person.drawn(new UUID(44, 2), "Stoic Boss", Temperament.STOIC, null);
        Staff mavMgr = Staff.applicant(maverickPerson, startup, Staff.Role.MANAGER);
        Staff stoicMgr = Staff.applicant(stoicPerson, startup, Staff.Role.MANAGER);

        // On an average idea (0.0), Maverick (+0.35) advises STAY (bold) while Stoic (-0.35) advises PIVOT (cautious).
        Venture venture = new Venture();
        for (int d = 1; d <= PlayerCompany.PAYDAY_INTERVAL; d++) {
            venture.endDay(new Decision.Workday(startup, d == PlayerCompany.PAYDAY_INTERVAL, 100.0, startup.capitalCents(), 0.0, true, mavMgr,
                    startup.teamSize(), stream -> new SplittableRandom(101 + stream)));
        }
        assertEquals(Venture.ADVISE_STAY, venture.advice().choice());
        assertEquals(Decision.AdviceLean.BOLD, venture.adviceToday());

        Venture venture2 = new Venture();
        for (int d = 1; d <= PlayerCompany.PAYDAY_INTERVAL; d++) {
            venture2.endDay(new Decision.Workday(startup, d == PlayerCompany.PAYDAY_INTERVAL, 100.0, startup.capitalCents(), 0.0, true, stoicMgr,
                    startup.teamSize(), stream -> new SplittableRandom(101 + stream)));
        }
        assertEquals(Venture.ADVISE_PIVOT, venture2.advice().choice());
        assertEquals(Decision.AdviceLean.CAUTIOUS, venture2.adviceToday());

        // At scaledTrend ~0.028, GENERAL beats both STAPLES and LUXURIES on Shelves, so advice leans NEUTRAL and does not count as cautious or bold.
        BusinessType tradingPost = BusinessType.byId("trading_post");
        Person methodicalPerson = Person.drawn(new UUID(44, 3), "Meth Boss", Temperament.METHODICAL, null);
        Staff methodicalMgr = Staff.applicant(methodicalPerson, tradingPost, Staff.Role.MANAGER);
        double neutralMarketTrend = 0.028 / PlayerCompany.TREND_SCALE;
        Shelves shelves = null;
        for (int seed = 0; seed <= 50; seed++) {
            Shelves candidate = new Shelves();
            int s = seed;
            candidate.endDay(new Decision.Workday(tradingPost, true, 100.0, tradingPost.capitalCents(), neutralMarketTrend, true,
                    methodicalMgr, 1, stream -> new SplittableRandom(s * 100L + stream)));
            if (candidate.advice().choice() == Shelves.Goods.GENERAL.ordinal()) {
                shelves = candidate;
                break;
            }
        }
        assertTrue(shelves != null, "expected a seed producing GENERAL advice at neutralMarketTrend");
        assertEquals(Decision.AdviceLean.NEUTRAL, shelves.adviceToday());
        PlayerCompany.AdviceRecord neutralRecord = new PlayerCompany.AdviceRecord(Optional.of(methodicalPerson.id()), 0, 0, 0)
                .record(Decision.AdviceLean.NEUTRAL);
        assertEquals(1, neutralRecord.totalCalls());
        assertEquals(0, neutralRecord.boldCalls());
        assertEquals(0, neutralRecord.cautiousCalls());

        // Real Trading Post with a STOIC manager (never quits over morale) at a trend centered on GENERAL (0.028 + 0.12 bias):
        // NEUTRAL calls raise totalCalls without inflating boldCalls or cautiousCalls in ReviewView.
        UUID owner = new UUID(42, 2);
        Exchange exchange = null;
        Person mgr = null;
        for (long seed = 1L; seed <= 20L; seed++) {
            Exchange candidate = TestCompanies.exchange(seed);
            Optional<Person> stoic = TestCompanies.applicants(candidate).stream()
                    .filter(p -> p.temperament() == Temperament.STOIC)
                    .findFirst();
            if (stoic.isPresent()) {
                exchange = candidate;
                mgr = stoic.get();
                break;
            }
        }
        assertTrue(exchange != null && mgr != null, "expected a STOIC applicant in the pool");
        exchange.deposit(owner, 500_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "trading_post", "Neutral Post", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        company.addToVault(500_000);
        assertEquals(Exchange.Result.OK, exchange.hire(owner, mgr.id(), Staff.Role.MANAGER));
        double stoicNeutralTrend = (0.028 + 0.12) / PlayerCompany.TREND_SCALE;
        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL * 60; d++) {
            company.runDay(stoicNeutralTrend, Map.of());
            if (company.adviceRecord().totalCalls() >= 4
                    && company.adviceRecord().boldCalls() + company.adviceRecord().cautiousCalls() < company.adviceRecord().totalCalls()) {
                break;
            }
        }
        assertTrue(company.adviceRecord().totalCalls() >= 4);
        TerminalCompany packet = TerminalCompany.of(exchange, company, owner);
        UUID mgrId = mgr.id();
        String mgrShown = exchange.shownId(mgrId).toString();
        TerminalCompany.ReviewView rv = packet.staff().stream()
                .filter(s -> s.id().equals(mgrShown))
                .findFirst().orElseThrow().reviewView();
        assertEquals(company.adviceRecord().totalCalls(), rv.adviceTotal());
        assertEquals(company.adviceRecord().boldCalls(), rv.adviceBold());
        assertEquals(company.adviceRecord().cautiousCalls(), rv.adviceCautious());
        assertTrue(rv.adviceBold() + rv.adviceCautious() < rv.adviceTotal());
    }

    @Test
    void weeklyBreakdownSumsExactlyAndFlagsUnderstaffedManager() {
        UUID owner = new UUID(42, 3);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Ironworks", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        List<Person> applicants = TestCompanies.applicants(exchange);
        // Hire 2 workers (< 4 MANAGER_FULL_TEAM), 1 Manager, 1 Accountant.
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(0).id(), Staff.Role.WORKER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(1).id(), Staff.Role.WORKER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(2).id(), Staff.Role.MANAGER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(3).id(), Staff.Role.ACCOUNTANT));

        assertFalse(company.lastWeekSummary().hasSummary());
        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL * 2; d++) {
            company.runDay(0.0, Map.of());
        }
        PlayerCompany.WeeklySummary summary = company.lastWeekSummary();
        assertTrue(summary.hasSummary());
        assertTrue(summary.accountantSavedCents() > 0, "accountant should record positive savings");
        assertTrue(summary.managerUnderstaffed(), "fewer than 4 workers should flag understaffed manager");
        long reconstructed = summary.baseEarnedCents() + summary.managerDeltaCents() + summary.leadsDeltaCents()
                + summary.accountantSavedCents() - summary.cappedCents();
        assertEquals(company.lastWeekEarnedCents(), reconstructed, "weekly breakdown must reconcile to lastWeekEarned to the cent");

        // TerminalCompany packet mirrors the summary and review state without leaking hidden values.
        TerminalCompany packet = TerminalCompany.of(exchange, company, owner);
        assertTrue(packet.teamSummary().hasSummary());
        assertEquals(summary.baseEarnedCents(), packet.teamSummary().baseEarned());
        assertEquals(summary.accountantSavedCents(), packet.teamSummary().accountantSaved());
        assertEquals(summary.otherCostsCents(), packet.teamSummary().otherCosts());
        assertEquals(summary.crewPayCents(), packet.teamSummary().crewPay());
        assertEquals(summary.leadsWageCents(), packet.teamSummary().leadsWage());
        assertEquals(company.weekEarnedCents(), packet.weekEarned());
        assertEquals(company.weekPaidCents(), packet.weekPaid());
        assertEquals(company.daysRun(), packet.daysRun());
        assertTrue(packet.staff().stream().allMatch(p -> p.reviewView().audited()));
    }

    @Test
    void weeklyReportCapturesCrewPayLeadsWageOperatingCostsAndMidWeekProgress() {
        UUID owner = new UUID(42, 4);
        Exchange exchange = exchangeWithFunds(owner);
        exchange.deposit(owner, 5_000_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Deep Works", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        // Grow to scale 2x so a Crew Lead place opens and hired crews accrue crewPay.
        long room = Exchange.growthRoomCents(company);
        long growthCost = Growth.fee(BusinessType.byId("quarry"), company.capitalCents(), room,
                Growth.feeSlope(false, 0, 0, 0), 0);
        company.addToVault(1_000_000);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(owner, 0));
        assertTrue(company.leadPlaces() >= 1);
        List<Person> applicants = TestCompanies.applicants(exchange);
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(0).id(), Staff.Role.WORKER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(1).id(), Staff.Role.LEAD));
        long leadPay = company.employee(applicants.get(1).id()).payCents();

        // Run a full week (quarry defaults to inspecting=true, so daily inspection costs accrue in otherCostsCents),
        // then run 3 days into the next week and save/load mid-week.
        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL; d++) {
            company.runDay(0.0, Map.of());
        }
        PlayerCompany.WeeklySummary summary = company.lastWeekSummary();
        assertTrue(summary.hasSummary());
        assertTrue(summary.crewPayCents() > 0, "grown scale should accrue crewPayCents");
        assertTrue(summary.otherCostsCents() > 0, "quarry inspections should accrue otherCostsCents");
        assertEquals((PlayerCompany.PAYDAY_INTERVAL - 1) * leadPay, summary.leadsWageCents());
        long reconstructed = summary.baseEarnedCents() + summary.managerDeltaCents() + summary.leadsDeltaCents()
                + summary.accountantSavedCents() - summary.cappedCents();
        assertEquals(company.lastWeekEarnedCents(), reconstructed);

        for (int d = 0; d < 3; d++) {
            company.runDay(0.0, Map.of());
        }
        com.google.gson.JsonElement saved = Exchange.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = Exchange.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, saved).getOrThrow();
        PlayerCompany reloaded = loaded.company(owner).orElseThrow();
        TerminalCompany midPacket = TerminalCompany.of(loaded, reloaded, owner);
        assertEquals(reloaded.weekEarnedCents(), midPacket.weekEarned());
        assertEquals(reloaded.weekPaidCents(), midPacket.weekPaid());
        assertEquals(reloaded.daysRun(), midPacket.daysRun());

        for (int d = 3; d < PlayerCompany.PAYDAY_INTERVAL; d++) {
            reloaded.runDay(0.0, Map.of());
        }
        PlayerCompany.WeeklySummary second = reloaded.lastWeekSummary();
        assertTrue(second.crewPayCents() > 0);
        assertTrue(second.otherCostsCents() > 0);
        assertEquals(PlayerCompany.PAYDAY_INTERVAL * leadPay, second.leadsWageCents());
    }

    @Test
    void adviceTrackRecordAccumulatesAndResetsWhenManagerChanges() {
        UUID owner = new UUID(42, 5);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Deep Dig", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        List<Person> applicants = TestCompanies.applicants(exchange);
        UUID firstManager = applicants.get(0).id();
        UUID secondManager = applicants.get(1).id();
        assertEquals(Exchange.Result.OK, exchange.hire(owner, firstManager, Staff.Role.MANAGER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, applicants.get(2).id(), Staff.Role.WORKER));

        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL * 3; d++) {
            company.runDay(0.0, Map.of());
        }
        PlayerCompany.AdviceRecord rec = company.adviceRecord();
        assertEquals(firstManager, rec.advisorId().orElseThrow());
        assertEquals(3, rec.totalCalls());
        assertEquals(3, rec.boldCalls() + rec.cautiousCalls());

        TerminalCompany packet = TerminalCompany.of(exchange, company, owner);
        TerminalCompany.PersonView managerView = packet.staff().stream()
                .filter(p -> p.id().equals(exchange.shownId(firstManager).toString())).findFirst().orElseThrow();
        assertEquals(3, managerView.reviewView().adviceTotal());

        // Replace manager and verify advice record resets cleanly.
        assertEquals(Exchange.Result.OK, exchange.fire(owner, firstManager));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, secondManager, Staff.Role.MANAGER));
        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL; d++) {
            company.runDay(0.0, Map.of());
        }
        assertEquals(secondManager, company.adviceRecord().advisorId().orElseThrow());
        assertEquals(1, company.adviceRecord().totalCalls());
    }

    @Test
    void everyFeedbackLangLineExistsAndContainsNoDigits() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (int i = 0; i < Staff.HABIT_LINES; i++) {
            String key = "emeraldstreet.staff.habit." + i;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (int i = 0; i < Staff.CONFIDENCE_TIERS; i++) {
            String key = "emeraldstreet.staff.confidence." + i;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (int i = 0; i < Staff.VALUE_TIERS; i++) {
            String key = "emeraldstreet.staff.value." + i;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (String fit : Staff.allFitKeys()) {
            String key = "emeraldstreet.staff.fit." + fit;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (String note : Staff.allNoteKeys()) {
            String key = "emeraldstreet.staff.note." + note;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (String pulse : List.of("new", "reviewed", "audited", "dragging", "strike")) {
            String key = "emeraldstreet.staff.pulse." + pulse;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (int i = 0; i < Staff.SHARE_TIERS; i++) {
            String key = "emeraldstreet.staff.share." + i;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (String cause : List.of("underpaid", "bad_week", "gloomy_boss", "low_savings", "refused_raise", "missed_payday", "demoted")) {
            String key = "emeraldstreet.staff.cause." + cause;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (Staff.Role role : Staff.Role.values()) {
            assertTrue(lang.has("emeraldstreet.help.role_" + role.id()), role.id());
        }
        for (String key : List.of("company.review_brief", "company.review_none_yet",
                "company.review_pending_note", "company.review_impression", "company.review_impression_audited",
                "company.review_prior", "company.review_earlier", "company.mood_causes", "company.advice_bold",
                "company.advice_cautious", "company.advice_balanced", "company.slot.worker", "company.slot.manager",
                "company.slot.accountant", "company.slot.lead", "company.report_menu", "company.report_title",
                "company.report_none", "company.report_manager",
                "company.report_manager_understaffed", "company.unsold_grow", "company.unsold_list", "company.demand_left", "help.demand",
                "help.role_slots", "company.transfer_ready_in",
                "company.report_age", "company.report_sec_ledger",
                "company.report_sec_roles", "company.report_sec_current", "company.report_sec_team", "company.report_row_base",
                "company.report_row_manager", "company.report_row_accountant", "company.report_row_leads", "company.report_row_unsold",
                "company.report_row_earned", "company.report_row_payroll", "company.report_row_crews", "company.report_row_costs",
                "company.report_row_net", "company.report_role_manager_net", "company.report_role_manager_detail",
                "company.report_role_accountant_net", "company.report_role_accountant_detail", "company.report_role_accountant_audit",
                "company.report_role_leads_detail", "company.report_crew_worker", "company.report_crew_note.farmers_coop",
                "company.report_crew_note.quarry", "company.report_crew_note.trading_post",
                "company.report_crew_note.end_expedition_dry", "company.report_crew_note.end_expedition_paid",
                "company.report_crew_note.disruptive_startup_dry", "company.report_crew_note.disruptive_startup_paid",
                "company.report_crew_note.default", "company.report_cur_earned", "company.report_cur_wages", "company.report_cur_payday",
                "company.report_in_days", "company.report_cur_loan", "company.report_slots", "company.report_daily_payroll",
                "company.report_weekly_payroll", "company.report_morale_good", "company.report_morale_mixed",
                "company.report_attention_strike", "company.report_attention_waiting", "company.report_reviews_summary",
                "company.section_cv", "company.section_reputation", "company.section_background",
                "company.section_reference", "company.cv_claim", "company.asks_as",
                "company.section_review", "company.section_morale", "company.section_offer", "company.ref_checked_tag",
                "company.ref_unchecked_fee", "company.ref_value_line",
                "company.ref_loyalty_line", "company.transfer_ready_in", "help.hire_person", "help.fire_person",
                "help.cv_claim", "help.reputation", "help.firm_report")) {
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
        // What goes unsold is told in each trade's own words, so every business type needs its line.
        for (BusinessType type : BusinessType.ALL) {
            assertTrue(lang.has("emeraldstreet.company.unsold." + type.id()), type.id());
        }
    }

    /**
     * A limit kept for balance or against exploits is told as a reason in the world, never as
     * "cap", "limit" or "clipped". "Limit ask" and the like are order types, not explanations, so they're left out of the check.
     */
    @Test
    void limitsAreToldAsReasonsInTheWorld() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        List<String> keys = new java.util.ArrayList<>(List.of("company.grow_private_cap", "company.grow_float_cap",
                "company.grow_full", "company.grow_startup", "company.startup_cant_borrow", "company.unsold_grow", "company.unsold_list",
                "portfolio.borrowed", "company.grow_tooltip", "status.borrow_limit", "status.limit_reached", "status.control_floor",
                "status.full_size", "status.bad_offer", "status.bad_carry", "status.bad_premium", "status.too_many_orders",
                "status.too_large", "status.startup_cant_grow", "status.startup_cant_list", "status.startup_cant_borrow",
                "status.exchange_full", "notice.claim_uncollected"));
        // Every explanation of a word too, since the handbook prints them, and every line of the handbook.
        for (String full : lang.keySet()) {
            if (full.startsWith("emeraldstreet.help.") || full.startsWith("emeraldstreet.handbook.")) {
                keys.add(full.substring("emeraldstreet.".length()));
            }
        }
        for (String key : keys) {
            String full = "emeraldstreet." + key;
            assertTrue(lang.has(full), full);
            String text = lang.get(full).getAsString().toLowerCase(java.util.Locale.ROOT)
                    .replaceAll("limit (ask|bid|buy|sell|order)s?|daily limits?", "");
            assertFalse(text.matches("(?s).*\\b(cap|caps|capped|limit|limits|limited|clipped)\\b.*"), full + ": " + text);
        }
        // How far the brokers trust the player, and the part everyone gets, both come from the code, never written by hand.
        for (String key : List.of("status.borrow_limit", "help.margin", "help.borrowed")) {
            String text = lang.get("emeraldstreet." + key).getAsString();
            assertEquals(2, text.split("%s", -1).length - 1, key);
            assertFalse(text.contains("500"), key);
        }
    }

    @Test
    void weeklyNotesKeepThreeWeekTrailPersistAndSyncToClient() {
        UUID owner = new UUID(42, 9);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Trail Works", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        company.addToVault(2_000_000);
        List<Person> applicants = TestCompanies.applicants(exchange);
        UUID workerA = applicants.get(0).id();
        UUID workerB = applicants.get(1).id();
        UUID accountant = applicants.get(2).id();
        assertEquals(Exchange.Result.OK, exchange.hire(owner, workerA, Staff.Role.WORKER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, workerB, Staff.Role.WORKER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, accountant, Staff.Role.ACCOUNTANT));

        // Before first payday: no notes and SHARE_NONE.
        Staff wA = company.employee(workerA);
        assertTrue(wA.weeklyNotes().isEmpty());
        assertEquals(Staff.SHARE_NONE, wA.shareTier());
        assertEquals(Staff.PULSE_NEW, wA.latestPulse());

        // Run 5 full weeks so notes exceed MAX_WEEKLY_NOTES and trim cleanly to 3.
        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL * 5; d++) {
            company.runDay(0.0, Map.of());
        }
        assertEquals(Staff.MAX_WEEKLY_NOTES, wA.weeklyNotes().size());
        assertTrue(wA.shareTier() >= 0 && wA.shareTier() < Staff.SHARE_TIERS);
        assertEquals(Staff.SHARE_NONE, company.employee(accountant).shareTier());
        for (Staff.WeeklyNote note : wA.weeklyNotes()) {
            assertTrue(Staff.allNoteKeys().contains(note.key()), "unexpected note key: " + note.key());
            assertTrue(note.audited(), "accountant present should mark notes audited");
        }

        // Save/load preserves the weekly note trail and share tier, and TerminalCompany mirrors them.
        com.google.gson.JsonElement saved = Exchange.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = Exchange.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, saved).getOrThrow();
        PlayerCompany reloaded = loaded.company(owner).orElseThrow();
        assertEquals(wA.weeklyNotes(), reloaded.employee(workerA).weeklyNotes());
        assertEquals(wA.shareTier(), reloaded.employee(workerA).shareTier());

        TerminalCompany packet = TerminalCompany.of(loaded, reloaded, owner);
        TerminalCompany.ReviewView rv = packet.staff().stream()
                .filter(p -> p.id().equals(loaded.shownId(workerA).toString())).findFirst().orElseThrow().reviewView();
        assertEquals(Staff.MAX_WEEKLY_NOTES, rv.notes().size());
        assertEquals(wA.weeklyNotes().getFirst().key(), rv.notes().getFirst().key());
        assertEquals(wA.shareTier(), rv.shareTier());
    }

    @Test
    void weeklyNotesReflectLiveSlumpsMoraleDragStrikesAndStartupModes() {
        BusinessType startup = BusinessType.byId("disruptive_startup");
        Person strong = null;
        for (int i = 0; i < 200 && strong == null; i++) {
            Person p = Person.drawn(new UUID(88, i), "Worker " + i, Temperament.METHODICAL, null);
            if (p.skill() > 1.25) {
                strong = p;
            }
        }
        assertTrue(strong != null);

        // Startup dry vs paid worker notes.
        Staff worker = Staff.applicant(strong, startup, Staff.Role.WORKER);
        worker.hire(0);
        SplittableRandom rng = new SplittableRandom(123);
        double seenDry = worker.observeSkill(true, rng);
        worker.recordWeeklyNote(startup, true, seenDry, worker.workFactor(), false, true, false, 2, 1.0, rng);
        assertTrue(worker.weeklyNotes().getFirst().key().startsWith("worker_disruptive_startup_dry_"),
                worker.weeklyNotes().getFirst().key());

        double seenPaid = worker.observeSkill(true, rng);
        worker.recordWeeklyNote(startup, true, seenPaid, worker.workFactor(), false, true, true, 2, 1.0, rng);
        assertTrue(worker.weeklyNotes().getFirst().key().startsWith("worker_disruptive_startup_paid_"),
                worker.weeklyNotes().getFirst().key());

        // Morale drag overrides with a dragging pulse when a capable worker's morale drops.
        worker.spirits.morale = 0.25;
        double seenDragged = worker.observeSkill(true, rng);
        worker.recordWeeklyNote(startup, true, seenDragged, worker.workFactor(), false, true, false, 2, 1.0, rng);
        assertTrue(worker.weeklyNotes().getFirst().key().startsWith("worker_morale_drag_"),
                worker.weeklyNotes().getFirst().key());
        assertEquals(Staff.PULSE_DRAGGING, worker.latestPulse());

        // Striking overrides with strike note and dragging pulse.
        double seenStrike = worker.observeSkill(true, rng);
        worker.recordWeeklyNote(startup, true, seenStrike, worker.workFactor() * Strike.WORK_SHARE, true, true, false, 2, 1.0, rng);
        assertTrue(worker.weeklyNotes().getFirst().key().startsWith("worker_strike_"),
                worker.weeklyNotes().getFirst().key());
        assertEquals(Staff.PULSE_DRAGGING, worker.latestPulse());

        // Momentum manager during a losing week produces a slump note with dragging pulse.
        Person momPerson = Person.drawn(new UUID(89, 1), "Boom Boss", Temperament.MOMENTUM, null);
        Staff manager = Staff.applicant(momPerson, startup, Staff.Role.MANAGER);
        manager.hire(0);
        double seenMgr = manager.observeSkill(false, rng);
        manager.recordWeeklyNote(startup, false, seenMgr, manager.workFactor(), false, false, false, 4, 1.0, rng);
        assertTrue(manager.weeklyNotes().getFirst().key().startsWith("manager_slump_"),
                manager.weeklyNotes().getFirst().key());
        assertEquals(Staff.PULSE_DRAGGING, manager.latestPulse());

        // Old save without notes or share_tier fields loads cleanly with empty trail and SHARE_NONE.
        JsonObject legacyState = JsonParser.parseString("{\"weight\":3,\"audited\":true,\"output\":2}").getAsJsonObject();
        Staff.ReviewState decoded = Staff.ReviewState.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, legacyState).getOrThrow();
        assertTrue(decoded.notes.isEmpty());
        assertEquals(Staff.SHARE_NONE, decoded.shareTier);
    }
}
