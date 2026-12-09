package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.checkedDay;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.checkedDays;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.goPublic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A private company only runs on days its owner was online, so an owner who logs off while friends play comes back to the company
 * as they left it.
 */
class DormancyTest {
    private static final UUID BOSS = new UUID(0, 1);
    private static final UUID RIVAL = new UUID(0, 2);
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    private static final List<Ledger.Line> COMPANY_LINES = List.of(Ledger.Line.COMPANY_EARNINGS, Ledger.Line.COMPANY_WAGES,
            Ledger.Line.COMPANY_LOSSES, Ledger.Line.IN_COMPANIES, Ledger.Line.LOAN_INTEREST, Ledger.Line.HEADHUNTER_FEES);

    /** A server as it ships, with the boss running a fully staffed quarry on a loan, and the rival an empty one. */
    private static Exchange founded(long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.setDormancyEnabled(true);
        exchange.step(true);
        exchange.deposit(BOSS, 20_000);
        exchange.deposit(RIVAL, 20_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(BOSS, QUARRY.id(), "Boss Quarry", true));
        assertTrue(boss(exchange).loanCents() > 0);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, RIVAL, QUARRY.id(), "Rival Quarry"));
        List<Person> traders = TestCompanies.applicants(exchange);
        int next = 0;
        exchange.hire(BOSS, traders.get(next++).id(), Staff.Role.MANAGER);
        exchange.hire(BOSS, traders.get(next++).id(), Staff.Role.ACCOUNTANT);
        for (int i = 0; i < QUARRY.teamSize() && next < traders.size(); i++) {
            exchange.hire(BOSS, traders.get(next++).id(), Staff.Role.WORKER);
        }
        toMidnight(exchange, Set.of(BOSS, RIVAL));
        assertEquals(1, boss(exchange).daysRun(), "the founding day runs, since its owner was there");
        return exchange;
    }

    /** Runs the rest of today, so that each {@link #day} after is a whole day on the calendar. */
    private static void toMidnight(Exchange exchange, Set<UUID> online) {
        do {
            online.forEach(exchange::markSeen);
            exchange.step(false);
            assertEquals(0, exchange.ledgerMismatch(), "the books balance");
        } while (exchange.market().currentStep() % Market.STEPS_PER_DAY != 0);
    }

    private static PlayerCompany boss(Exchange exchange) {
        return exchange.company(BOSS).orElseThrow();
    }

    private static PlayerCompany rival(Exchange exchange) {
        return exchange.company(RIVAL).orElseThrow();
    }

    private static String saved(PlayerCompany company) {
        return PlayerCompany.CODEC.encodeStart(JsonOps.INSTANCE, company).getOrThrow().toString();
    }

    private static List<Long> companyLines(Exchange exchange) {
        List<Long> totals = new ArrayList<>(COMPANY_LINES.stream().map(line -> exchange.ledger().total(line)).toList());
        totals.add(exchange.traderBook().total(Ledger.Line.WAGES_EARNED));
        return totals;
    }

    @Test
    void aSkippedDayMovesNoMoneyAndChangesNoMorale() {
        Exchange exchange = founded(3);
        // Long enough for reviews, moods and a raise request or two.
        checkedDays(exchange, 3 * PlayerCompany.PAYDAY_INTERVAL, Set.of(BOSS, RIVAL));
        // The boss has gone, and the company won't run tonight.
        assertTrue(exchange.dormant(BOSS));
        String before = saved(boss(exchange));
        List<Long> lines = companyLines(exchange);
        long vault = boss(exchange).vaultCents();
        long loan = boss(exchange).loanCents();
        for (int d = 0; d < 2 * PlayerCompany.PAYDAY_INTERVAL + 3; d++) {
            checkedDay(exchange, Set.of(RIVAL));
            assertTrue(exchange.dormant(BOSS));
            assertEquals(before, saved(boss(exchange)), "nothing about the company changes, morale and every deadline included");
            assertEquals(lines, companyLines(exchange), "no earnings, wages, losses or interest");
            assertEquals(vault, boss(exchange).vaultCents());
            assertEquals(loan, boss(exchange).loanCents(), "a loan doesn't grow while the company waits");
        }
        long run = boss(exchange).daysRun();
        checkedDay(exchange, Set.of(BOSS, RIVAL));
        assertEquals(run + 1, boss(exchange).daysRun(), "it picks up where it left off");
        assertNotEquals(before, saved(boss(exchange)));
    }

    @Test
    void nobodyCanPoachWhileTheOwnerIsAway() {
        Exchange exchange = founded(5);
        checkedDays(exchange, Offer.SETTLING_DAYS + 1, Set.of(BOSS, RIVAL));
        Exchange.Employed target = exchange.rivalStaff(RIVAL).stream().filter(entry -> entry.staff().role() == Staff.Role.WORKER)
                .findFirst().orElseThrow();
        long asking = exchange.applicant(RIVAL, target.person(), Staff.Role.WORKER).payCents();
        // A new day the boss hasn't been seen in: the company is shut, and its staff can't be approached.
        checkedDay(exchange, Set.of(RIVAL));
        assertTrue(exchange.dormant(BOSS));
        assertEquals(Exchange.Result.UNAVAILABLE, exchange.makeOffer(RIVAL, target.person().id(), Staff.Role.WORKER, asking));
        assertTrue(rival(exchange).offer().isEmpty());

        // Back for a minute: it runs tonight, and an offer can be made.
        exchange.markSeen(BOSS);
        assertFalse(exchange.dormant(BOSS));
        assertEquals(Exchange.Result.OK, exchange.makeOffer(RIVAL, target.person().id(), Staff.Role.WORKER, asking));
        // An offer made, and then the boss logs off: it waits for the boss's payday, which waits for the boss.
        checkedDay(exchange, Set.of(RIVAL));
        long run = boss(exchange).daysRun();
        var made = rival(exchange).offer();
        checkedDays(exchange, 3 * PlayerCompany.PAYDAY_INTERVAL, Set.of(RIVAL));
        assertEquals(run, boss(exchange).daysRun());
        assertEquals(made, rival(exchange).offer(), "nobody hears an offer while the boss is away");
        assertTrue(boss(exchange).employee(target.person().id()) != null, "and nobody leaves");
    }

    @Test
    void aListedCompanyKeepsRunning() {
        Exchange exchange = TestCompanies.exchange(7);
        exchange.setTraders(true, true);
        exchange.setDormancyEnabled(true);
        exchange.step(true);
        exchange.deposit(BOSS, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOSS, QUARRY.id(), "Public Quarry"));
        for (Person trader : TestCompanies.applicants(exchange)) {
            if (!boss(exchange).hasRoomFor(Staff.Role.WORKER, QUARRY)) {
                break;
            }
            exchange.hire(BOSS, trader.id(), Staff.Role.WORKER);
        }
        checkedDays(exchange, (int) Listing.MIN_DAYS + 1, Set.of(BOSS));
        assertEquals(Exchange.Result.OK, goPublic(exchange, BOSS, "PUBQ", 0));
        long run = boss(exchange).daysRun();
        long earned = exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS);
        long wages = exchange.ledger().total(Ledger.Line.COMPANY_WAGES);
        checkedDays(exchange, 2 * PlayerCompany.PAYDAY_INTERVAL, Set.of());
        assertFalse(exchange.dormant(BOSS), "shareholders depend on it");
        assertEquals(run + 2 * PlayerCompany.PAYDAY_INTERVAL, boss(exchange).daysRun());
        assertTrue(exchange.ledger().total(Ledger.Line.COMPANY_WAGES) > wages, "its staff are paid");
        assertTrue(exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS) > earned, "and it earns");
    }

    /** Seen in one hour of a day, the company runs that night, and on no other: the clock counts days run, not days passed. */
    @Test
    void anOwnerSeenForAMinuteADayGetsExactlyTheDaysTheyWereSeen() {
        Exchange exchange = founded(11);
        SplittableRandom random = new SplittableRandom(11);
        long founded = boss(exchange).foundedDay();
        // The day it was founded counts: its owner was there.
        int seenDays = 1;
        int paydays = 0;
        for (int d = 0; d < 120; d++) {
            // One hour of the day, at any time of it, or not at all.
            int hour = random.nextBoolean() ? random.nextInt(Market.STEPS_PER_DAY) : -1;
            for (int i = 0; i < Market.STEPS_PER_DAY; i++) {
                if (i == hour) {
                    exchange.markSeen(BOSS);
                }
                exchange.markSeen(RIVAL);
                long before = boss(exchange).daysRun();
                exchange.step(i < 12);
                assertEquals(0, exchange.ledgerMismatch(), "the books balance");
                if (boss(exchange).daysRun() > before) {
                    paydays += boss(exchange).isPayday() ? 1 : 0;
                }
            }
            seenDays += hour >= 0 ? 1 : 0;
            assertEquals(seenDays, boss(exchange).daysRun(), "one day of business for each day seen");
            TestCompanies.grantRaises(exchange, BOSS);
        }
        assertTrue(seenDays > 40 && seenDays < 81, "about half the days");
        assertEquals(founded + seenDays, boss(exchange).clock());
        // The first payday is the sixth day run, as it always was, and then every seventh.
        assertEquals((seenDays + 1) / PlayerCompany.PAYDAY_INTERVAL, paydays, "paydays come every seventh day run");
        assertEquals(0, exchange.wagesMismatch());
    }

    @Test
    void whenTheOwnerWasSeenAndTheDaysRunAreSaved() {
        Exchange exchange = founded(13);
        checkedDays(exchange, 9, Set.of(BOSS, RIVAL));
        checkedDays(exchange, 4, Set.of(RIVAL));
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        assertEquals(exchange.account(BOSS).lastSeenDay(), loaded.account(BOSS).lastSeenDay());
        assertEquals(boss(exchange).daysRun(), boss(loaded).daysRun());
        assertEquals(saved(boss(exchange)), saved(boss(loaded)));
    }

    /** A company from a world before dormancy ran every day so far, and an owner from before it hasn't been seen yet. */
    @Test
    void aWorldFromBeforeDormancyTakesItsCompaniesToHaveRunEveryDay() {
        Exchange exchange = founded(17);
        checkedDays(exchange, 10, Set.of(BOSS, RIVAL));
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        json.getAsJsonObject("companies").entrySet()
                .forEach(entry -> assertNotNull(entry.getValue().getAsJsonObject().remove("days_run")));
        JsonObject accounts = json.getAsJsonObject("accounts");
        assertNotNull(accounts.getAsJsonObject(BOSS.toString()).remove("last_seen_day"));
        accounts.entrySet().forEach(entry -> entry.getValue().getAsJsonObject().remove("last_seen_day"));
        assertFalse(accounts.getAsJsonObject(BOSS.toString()).has("last_seen_day"));
        String serialized = json.toString();
        assertFalse(serialized.contains("\"days_run\"") || serialized.contains("\"last_seen_day\""));
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        long today = loaded.market().currentStep() / Market.STEPS_PER_DAY;
        assertEquals(today - boss(loaded).foundedDay(), boss(loaded).daysRun());
        assertEquals(boss(exchange).daysToPayday(), boss(loaded).daysToPayday());
        assertEquals(Account.NEVER_SEEN, loaded.account(BOSS).lastSeenDay());
    }

    /** Sets up a listed quarry with a Manager, workers, and optional public buyers. */
    private static Exchange listedQuarry(long seed, boolean withManager) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.setDormancyEnabled(true);
        exchange.step(true);
        exchange.deposit(BOSS, 30_000);
        exchange.deposit(RIVAL, 30_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOSS, QUARRY.id(), "Public Quarry"));
        List<Person> applicants = TestCompanies.applicants(exchange);
        int next = 0;
        if (withManager) {
            assertEquals(Exchange.Result.OK, exchange.hire(BOSS, applicants.get(next++).id(), Staff.Role.MANAGER));
        }
        for (int i = 0; i < QUARRY.teamSize() && next < applicants.size(); i++) {
            assertEquals(Exchange.Result.OK, exchange.hire(BOSS, applicants.get(next++).id(), Staff.Role.WORKER));
        }
        toMidnight(exchange, Set.of(BOSS, RIVAL));
        checkedDays(exchange, (int) Listing.MIN_DAYS, Set.of(BOSS, RIVAL));
        assertEquals(Exchange.Result.OK, goPublic(exchange, BOSS, "PUBQ", 0));
        return exchange;
    }

    @Test
    void managerActsAsInterimCeoDuringGraceWindow() {
        Exchange exchange = listedQuarry(23, true);
        // Ensure a payday has occurred so the manager has formed Dig advice.
        Dig dig = boss(exchange).decision(Dig.class).orElseThrow();
        int guard = 0;
        while (!dig.advice().given() && guard++ < PlayerCompany.PAYDAY_INTERVAL * 2) {
            checkedDay(exchange, Set.of(BOSS));
        }
        assertTrue(dig.advice().given(), "manager gave quarry advice on payday");
        Dig.Depth advisedDepth = Dig.advisedDepth(dig.advice().choice());
        boolean advisedInspect = Dig.advisedInspect(dig.advice().choice());
        // Deliberately pick a different plan before logging off.
        Dig.Depth otherDepth = advisedDepth == Dig.Depth.SHALLOW ? Dig.Depth.DEEP : Dig.Depth.SHALLOW;
        assertEquals(Exchange.Result.OK, exchange.decide(BOSS, new Dig.Plan(otherDepth.id(), !advisedInspect)));
        assertEquals(otherDepth, dig.depth());

        // One day offline: Interim CEO applies the manager's saved advice.
        checkedDay(exchange, Set.of());
        Listing listing = boss(exchange).listing().orElseThrow();
        assertEquals(1, listing.offlineDays());
        assertTrue(listing.interimActive());
        assertFalse(listing.receivership());
        assertEquals(advisedDepth, dig.depth(), "Interim CEO applied manager's advised depth");
        assertEquals(advisedInspect, dig.inspecting(), "Interim CEO applied manager's advised inspection");
        assertEquals(0, exchange.ledgerMismatch());
        assertEquals(0, exchange.wagesMismatch());
    }

    @Test
    void day14WarningPauseWindowAndAutoDelistWithNoPublicShares() {
        Exchange exchange = listedQuarry(29, true);
        assertEquals(0, boss(exchange).listing().orElseThrow().publicShares());

        // Offline for 14 days: still listed, urgent warning sent on day 14.
        checkedDays(exchange, Listing.INTERIM_MAX_DAYS, Set.of());
        Listing at14 = boss(exchange).listing().orElseThrow();
        assertEquals(Listing.INTERIM_MAX_DAYS, at14.offlineDays());
        assertFalse(at14.offlinePaused());
        assertFalse(at14.receivership());
        assertTrue(exchange.account(BOSS).takeNotices().stream().anyMatch(n -> n.key().equals("company_owner_away") && n.urgent()),
                "owner receives urgent day-14 away warning");

        // Days 15..(RECEIVERSHIP_DAYS - 1): operations pause cleanly (no runDay, no wages, dormant for poaching).
        long runAt14 = boss(exchange).daysRun();
        long vaultAt14 = boss(exchange).vaultCents();
        checkedDays(exchange, 10, Set.of());
        Listing paused = boss(exchange).listing().orElseThrow();
        assertTrue(paused.offlinePaused(), "operations paused after Interim CEO window");
        assertFalse(paused.receivership());
        assertTrue(exchange.dormant(BOSS), "paused listed company blocks poaching");
        assertEquals(runAt14, boss(exchange).daysRun(), "no days run while paused");
        assertEquals(vaultAt14, boss(exchange).vaultCents(), "no wages or losses while paused");

        // Offline through RECEIVERSHIP_DAYS with 0 public shares: auto-delists to private dormancy and frees ticker.
        checkedDays(exchange, Listing.RECEIVERSHIP_DAYS - Listing.INTERIM_MAX_DAYS - 10, Set.of());
        assertTrue(boss(exchange).listing().isEmpty(), "auto-delisted back to private");
        assertTrue(exchange.market().stock("PUBQ") == null, "ticker freed");
        assertTrue(exchange.dormant(BOSS), "now privately dormant");
        assertTrue(exchange.account(BOSS).takeNotices().stream().anyMatch(n -> n.key().equals("company_auto_delisted")));
        assertEquals(0, exchange.ledgerMismatch());
        assertEquals(0, exchange.wagesMismatch());
    }

    @Test
    void pauseWindowKeepsOrderBookOpenAndResumesOnOwnerReturn() {
        Exchange exchange = listedQuarry(30, true);
        assertEquals(Exchange.Result.OK, exchange.buy(RIVAL, "PUBQ", 10));
        long book = Math.round(boss(exchange).bookPerShare());

        // Enter pause window (day 15+).
        checkedDays(exchange, Listing.INTERIM_MAX_DAYS + 5, Set.of(RIVAL));
        Listing paused = boss(exchange).listing().orElseThrow();
        assertTrue(paused.offlinePaused());
        assertFalse(paused.receivership());
        assertTrue(exchange.dormant(BOSS));

        // Order book remains open during pause window.
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(RIVAL, "PUBQ", false, 5, book));
        assertFalse(exchange.orderBook().asks("PUBQ").isEmpty(), "order book stays open while paused");

        // Owner logs back in: pause clears and operations resume on the next day.
        long runBefore = boss(exchange).daysRun();
        exchange.markSeen(BOSS);
        assertFalse(boss(exchange).listing().orElseThrow().offlinePaused());
        assertEquals(0, boss(exchange).listing().orElseThrow().offlineDays());
        assertFalse(exchange.dormant(BOSS));
        checkedDay(exchange, Set.of(BOSS, RIVAL));
        assertEquals(runBefore + 1, boss(exchange).daysRun(), "company resumed running after owner returned");
        assertEquals(0, exchange.ledgerMismatch());
        assertEquals(0, exchange.wagesMismatch());
    }

    @Test
    void day180WithPublicSharesEntersReceivershipCancelsOrdersAndAllowsExactBookRedemption() {
        Exchange exchange = listedQuarry(31, true);
        UUID holderB = new UUID(0, 3);
        exchange.deposit(holderB, 30_000);
        // Two public shareholders buy primary shares, plus place resting order-book orders.
        assertEquals(Exchange.Result.OK, exchange.buy(RIVAL, "PUBQ", 20));
        assertEquals(Exchange.Result.OK, exchange.buy(holderB, "PUBQ", 20));
        long bookBeforeOrders = Math.round(boss(exchange).bookPerShare());
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(RIVAL, "PUBQ", true, 5, Math.max(Market.MIN_CENTS, bookBeforeOrders / 2)));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(holderB, "PUBQ", false, 5, bookBeforeOrders * 2));
        assertTrue(exchange.orderBook().totalEscrowedCash() > 0);

        // 14 days offline: warning sent to owner and public shareholders.
        checkedDays(exchange, Listing.INTERIM_MAX_DAYS, Set.of(RIVAL, holderB));
        assertTrue(exchange.account(RIVAL).takeNotices().stream().anyMatch(n -> n.key().equals("company_owner_away") && n.urgent()));
        assertTrue(exchange.account(holderB).takeNotices().stream().anyMatch(n -> n.key().equals("company_owner_away") && n.urgent()));

        // Mid-pause (day 24): operations paused, but order book remains open until Receivership.
        long runAt14 = boss(exchange).daysRun();
        checkedDays(exchange, 10, Set.of(RIVAL, holderB));
        assertTrue(boss(exchange).listing().orElseThrow().offlinePaused());
        assertFalse(boss(exchange).listing().orElseThrow().receivership());
        assertEquals(runAt14, boss(exchange).daysRun());
        assertTrue(exchange.orderBook().totalEscrowedCash() > 0, "order book stays open during pause window");

        // Reach RECEIVERSHIP_DAYS (180 total): enters Receivership.
        checkedDays(exchange, Listing.RECEIVERSHIP_DAYS - Listing.INTERIM_MAX_DAYS - 10, Set.of(RIVAL, holderB));
        Listing inRec = boss(exchange).listing().orElseThrow();
        assertTrue(inRec.receivership(), "company entered receivership");
        assertTrue(exchange.dormant(BOSS), "paused company in receivership blocks poaching");
        assertEquals(0, exchange.orderBook().totalEscrowedCash(), "open order-book bids cancelled and refunded");
        assertTrue(exchange.orderBook().asks("PUBQ").isEmpty(), "open order-book asks cancelled");
        assertTrue(exchange.account(RIVAL).takeNotices().stream().anyMatch(n -> n.key().equals("company_receivership") && n.urgent()));

        // Operations stay paused while in Receivership.
        long runAtRec = boss(exchange).daysRun();
        long vaultAtRec = boss(exchange).vaultCents();
        checkedDays(exchange, 5, Set.of(RIVAL, holderB));
        assertEquals(runAtRec, boss(exchange).daysRun(), "no days run while in receivership");
        assertEquals(vaultAtRec, boss(exchange).vaultCents(), "no wages or losses while in receivership");

        // New buys and book orders are rejected in Receivership.
        assertEquals(Exchange.Result.IN_RECEIVERSHIP, exchange.buy(RIVAL, "PUBQ", 1));
        assertEquals(Exchange.Result.IN_RECEIVERSHIP, exchange.placeBookOrder(RIVAL, "PUBQ", true, 1, bookBeforeOrders));

        // Holder A redeems at exact bookPerShare; bookPerShare stays unchanged for Holder B.
        double bookBeforeRedeem = boss(exchange).bookPerShare();
        long rivalCashBefore = exchange.account(RIVAL).balance();
        long expectedPayoutA = Money.share(boss(exchange).bookCents(), 20, inRec.totalShares());
        assertEquals(Exchange.Result.OK, exchange.sell(RIVAL, "PUBQ", 20));
        assertEquals(0, exchange.account(RIVAL).shares("PUBQ"));
        assertEquals(rivalCashBefore + expectedPayoutA, exchange.account(RIVAL).balance());
        assertEquals(bookBeforeRedeem, boss(exchange).bookPerShare(), 1.0, "bookPerShare preserved for remaining holders");
        assertEquals(0, exchange.ledgerMismatch());

        // Holder B redeems all remaining public shares -> auto-delists back to private dormancy and frees ticker.
        long holderBCashBefore = exchange.account(holderB).balance();
        long expectedPayoutB = Money.share(boss(exchange).bookCents(), 20, boss(exchange).listing().orElseThrow().totalShares());
        assertEquals(Exchange.Result.OK, exchange.redeemReceivership(holderB, "PUBQ", 20));
        assertEquals(0, exchange.account(holderB).shares("PUBQ"));
        assertEquals(holderBCashBefore + expectedPayoutB, exchange.account(holderB).balance());
        assertTrue(boss(exchange).listing().isEmpty(), "reverted to private dormancy once all public shares redeemed");
        assertTrue(exchange.market().stock("PUBQ") == null, "ticker freed");
        assertEquals(0, exchange.ledgerMismatch());
        assertEquals(0, exchange.wagesMismatch());
    }

    @Test
    void ownerReturningFromReceivershipResumesAndTopsUpIfNeeded() {
        Exchange exchange = listedQuarry(37, true);
        assertEquals(Exchange.Result.OK, exchange.buy(RIVAL, "PUBQ", 10));
        checkedDays(exchange, Listing.RECEIVERSHIP_DAYS, Set.of(RIVAL));
        assertTrue(boss(exchange).listing().orElseThrow().receivership());

        // Save & reload preserves receivership and offlineDays.
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        assertTrue(boss(loaded).listing().orElseThrow().receivership());
        assertEquals(Listing.RECEIVERSHIP_DAYS, boss(loaded).listing().orElseThrow().offlineDays());

        // Owner returns while capital >= type.capitalCents() -> resumes immediately.
        exchange.markSeen(BOSS);
        assertFalse(boss(exchange).listing().orElseThrow().receivership(), "resumed immediately on owner return");
        assertEquals(0, boss(exchange).listing().orElseThrow().offlineDays());
        long runBefore = boss(exchange).daysRun();
        checkedDay(exchange, Set.of(BOSS, RIVAL));
        assertEquals(runBefore + 1, boss(exchange).daysRun(), "company resumed running");
        assertEquals(0, exchange.ledgerMismatch());

        // Now test under-capitalized recovery: redeem enough to dip capital below type.capitalCents().
        assertEquals(Exchange.Result.OK, exchange.buy(RIVAL, "PUBQ", 40));
        // Distribute any spare profit so vault == capital.
        exchange.takeCompanyProfit(BOSS);
        checkedDays(exchange, Listing.RECEIVERSHIP_DAYS, Set.of(RIVAL));
        assertTrue(boss(exchange).listing().orElseThrow().receivership());
        assertEquals(Exchange.Result.OK, exchange.redeemReceivership(RIVAL, "PUBQ", 45));
        assertTrue(boss(exchange).capitalCents() < QUARRY.capitalCents(), "redemption scaled capital below starting capital");

        // Owner returns: stays paused until topped up back to starting capital.
        exchange.markSeen(BOSS);
        assertTrue(boss(exchange).listing().orElseThrow().receivership(), "stays paused while under-capitalized");
        long runPaused = boss(exchange).daysRun();
        checkedDay(exchange, Set.of(BOSS, RIVAL));
        assertEquals(runPaused, boss(exchange).daysRun(), "does not run while under-capitalized");

        // Owner funds the shortfall -> capital restored and receivership ends.
        long shortfallEmeralds = (QUARRY.capitalCents() - boss(exchange).capitalCents() + Money.CENTS_PER_EMERALD - 1) / Money.CENTS_PER_EMERALD + 1;
        exchange.deposit(BOSS, shortfallEmeralds * Money.CENTS_PER_EMERALD);
        assertTrue(exchange.fundCompany(BOSS, shortfallEmeralds) > 0);
        assertTrue(boss(exchange).capitalCents() >= QUARRY.capitalCents());
        assertFalse(boss(exchange).listing().orElseThrow().receivership(), "resumed once topped up");
        checkedDay(exchange, Set.of(BOSS, RIVAL));
        assertEquals(runPaused + 1, boss(exchange).daysRun(), "runs normally after top-up");
        assertEquals(0, exchange.ledgerMismatch());
        assertEquals(0, exchange.wagesMismatch());
    }

    @Test
    void receivershipGuardsAndOldListingSavesLoadCleanly() {
        Exchange exchange = listedQuarry(41, true);
        assertEquals(Exchange.Result.OK, exchange.buy(RIVAL, "PUBQ", 30));
        exchange.takeCompanyProfit(BOSS);
        checkedDays(exchange, Listing.RECEIVERSHIP_DAYS, Set.of(RIVAL));
        assertTrue(boss(exchange).listing().orElseThrow().receivership());

        // Operations rejected while in Receivership.
        assertEquals(Exchange.Result.IN_RECEIVERSHIP, exchange.expandCompany(BOSS, 100));
        assertEquals(Exchange.Result.IN_RECEIVERSHIP, exchange.buyback(BOSS, 100));
        assertEquals(0, exchange.takeCompanyProfit(BOSS));
        assertEquals(Exchange.Result.OWN_SHARES, exchange.redeemReceivership(BOSS, "PUBQ", 1));

        // Headlines resolve their ticker in Market.tickerOf.
        assertTrue(exchange.market().news().stream()
                .anyMatch(n -> n.id().equals("company_receivership") && "PUBQ".equals(exchange.market().tickerOf(n))));

        // Listing JSON without offline_days or receivership loads cleanly with defaults.
        JsonObject listingJson = Listing.CODEC.encodeStart(JsonOps.INSTANCE, boss(exchange).listing().orElseThrow()).getOrThrow().getAsJsonObject();
        assertNotNull(listingJson.remove("offline_days"));
        assertNotNull(listingJson.remove("receivership"));
        Listing oldLoaded = Listing.CODEC.parse(JsonOps.INSTANCE, listingJson).getOrThrow();
        assertEquals(0, oldLoaded.offlineDays());
        assertFalse(oldLoaded.receivership());

        // Full redemption scaling capital below starting capital auto-delists and blocks re-listing until topped up.
        assertEquals(Exchange.Result.OK, exchange.redeemReceivership(RIVAL, "PUBQ", 30));
        assertTrue(boss(exchange).listing().isEmpty());
        assertTrue(boss(exchange).capitalCents() < QUARRY.capitalCents());
        assertEquals(Exchange.Result.VAULT_TOO_LOW, goPublic(exchange, BOSS, "PUBQ", 0));
        assertEquals(0, exchange.ledgerMismatch());
    }
}
