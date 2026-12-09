package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.assertBooksBalance;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.days;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerCompanyTest {
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");
    private static final BusinessType QUARRY = BusinessType.byId("quarry");

    private static Exchange funded(long emeralds) {
        Exchange exchange = withTraders(3);
        exchange.deposit(ALICE, emeralds);
        exchange.deposit(BOB, emeralds);
        return exchange;
    }

    /** A new world has pool applicants immediately, before the first hour of trading and regardless of whether NPC traders are on. */
    @Test
    void aNewWorldHasStaffBeforeItsFirstHourOfTrading() {
        Exchange off = TestCompanies.exchange(5);
        assertEquals(Pool.BASE, TestCompanies.applicants(off).size(), "pool is ready before the first hour, even with traders off");
        Exchange on = new Exchange(5);
        on.syncEvents(TestCompanies.EVENTS);
        on.syncStories(TestCompanies.STORIES, true);
        on.setTraders(true, true);
        on.syncCompanies(TestCompanies.ALL, true);
        on.syncTraders(TestCompanies.TRADERS, true);
        assertEquals(Pool.BASE, TestCompanies.applicants(on).size(), "switching traders on does not add traders to applicants");
        assertEquals(TestCompanies.applicants(off).stream().map(Person::id).toList(), TestCompanies.applicants(on).stream().map(Person::id).toList());
    }

    /**
     * Closing a company and founding another mustn't undo what the first one's choices cost. Refounding used to clear who had
     * just left, draw a fresh startup idea with no rebuilding, and refill the earnings allowance, so it beat pivoting.
     */
    @Test
    void refoundingDoesntBringBackStaffWhoJustLeft() {
        Exchange exchange = funded(30_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "quarry", "First Rock"));
        UUID worker = TestCompanies.applicants(exchange).get(0).id();
        assertEquals(Exchange.Result.OK, exchange.hire(ALICE, worker, Staff.Role.WORKER));
        days(exchange, 1);
        assertEquals(Exchange.Result.OK, exchange.closeCompany(ALICE));
        exchange = saveAndLoad(exchange);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "quarry", "Second Rock"));
        assertEquals(Exchange.Result.WONT_RETURN, exchange.hire(ALICE, worker, Staff.Role.WORKER), "staff from the closed company, after a save");
        days(exchange, PlayerCompany.RETURN_DAYS);
        assertEquals(Exchange.Result.OK, exchange.hire(ALICE, worker, Staff.Role.WORKER), "after the usual wait");
        assertBooksBalance(exchange, "after refounding");
    }

    @Test
    void aStartupKeepsItsIdeaThroughRefounding() {
        Exchange exchange = funded(30_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "disruptive_startup", "Idea One"));
        String idea = ideaOf(exchange);
        days(exchange, 1);
        assertEquals(Exchange.Result.OK, exchange.closeCompany(ALICE));
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "quarry", "Detour"));
        days(exchange, 1);
        assertEquals(Exchange.Result.OK, exchange.closeCompany(ALICE));
        exchange = saveAndLoad(exchange);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "disruptive_startup", "Idea Two"));
        assertEquals(idea, ideaOf(exchange), "the same idea, through a quarry in between and a save");
        // Someone who never ran a startup still gets a fresh idea of their own.
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOB, "disruptive_startup", "Other Idea"));
        assertTrue(exchange.company(BOB).flatMap(company -> company.decision(Venture.class)).isPresent());
        // The operator's test command starts from nothing.
        assertEquals(Exchange.Result.OK, exchange.closeCompany(ALICE));
        exchange.forgetCompanyHistory(ALICE);
        exchange.step(true);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "disruptive_startup", "Idea Three"));
        assertNotEquals(idea, ideaOf(exchange), "a forgotten history draws a new idea");
    }

    @Test
    void aNewCompanyStartsWithOneMonthOfAllowance() {
        Exchange exchange = funded(30_000);
        for (int founding = 0; founding < 2; founding++) {
            assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "quarry", "Allowance " + founding));
            assertEquals(QUARRY.monthlyCapCents(), exchange.company(ALICE).orElseThrow().allowanceCents(), "founding " + founding);
            days(exchange, 3);
            assertEquals(Exchange.Result.OK, exchange.closeCompany(ALICE));
        }
        assertTrue(QUARRY.bankMonths() > 1, "a company that fills its bank over time should start below it");
    }

    @Test
    void theOwnerSeesDemandAsTheCapItself() {
        Exchange exchange = funded(30_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "quarry", "Demand"));
        days(exchange, 5);
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        assertEquals(QUARRY.monthlyCapCents(), company.monthlyDemandCents(), "demand a month is the monthly cap at the starting size");
        assertEquals(Math.round(QUARRY.monthlyCapCents() * QUARRY.bankMonths()), company.mostDemandCents());
        com.github.poitchin.emeraldstreet.network.TerminalCompany view =
                com.github.poitchin.emeraldstreet.network.TerminalCompany.of(exchange, company, ALICE);
        assertEquals(company.allowanceCents(), view.demandLeft(), "the Overview shows exactly what may still be earned");
        assertEquals(company.monthlyDemandCents(), view.monthlyDemand());
        assertTrue(view.figures().size() <= com.github.poitchin.emeraldstreet.network.TerminalCompany.MAX_FIGURES,
                "the figures list fits the packet's limit");
    }

    /** Saves and loads a world, switching its traders back on as {@code ExchangeData} does from its own setting. */
    private static Exchange saveAndLoad(Exchange exchange) {
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        loaded.setTraders(true, true);
        return loaded;
    }

    private static String ideaOf(Exchange exchange) {
        Venture venture = exchange.company(ALICE).flatMap(company -> company.decision(Venture.class)).orElseThrow();
        return Venture.CODEC.encodeStart(JsonOps.INSTANCE, venture).getOrThrow().toString();
    }

    private static Exchange withTraders(long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(true, true);
        exchange.step(true);
        assertEquals(Pool.BASE, TestCompanies.applicants(exchange).size());
        return exchange;
    }

    /**
     * Hires the most skilled applicants available, which no player can see, as a manager and an accountant where the type has
     * them and workers for the rest: close to the most a company can earn.
     */
    private static void hireTheBest(Exchange exchange, UUID owner) {
        BusinessType type = exchange.company(owner).orElseThrow().type().orElseThrow();
        List<Person> best = TestCompanies.applicants(exchange).stream().sorted(Comparator.comparingDouble(person -> -person.skill())).toList();
        int next = 0;
        if (type.officeStaff()) {
            assertEquals(Exchange.Result.OK, exchange.hire(owner, best.get(next++).id(), Staff.Role.MANAGER));
            assertEquals(Exchange.Result.OK, exchange.hire(owner, best.get(next++).id(), Staff.Role.ACCOUNTANT));
        }
        for (int i = 0; i < type.teamSize() && next < best.size(); i++) {
            assertEquals(Exchange.Result.OK, exchange.hire(owner, best.get(next++).id(), Staff.Role.WORKER));
        }
    }

    /** The first applicant in the pool. */
    private static Person anyApplicant(Exchange exchange) {
        return TestCompanies.applicants(exchange).getFirst();
    }

    private static long richest(Exchange exchange, UUID player) {
        return exchange.rankings().board(Rankings.RICHEST).entries().stream().filter(entry -> entry.player().equals(player))
                .findFirst().orElseThrow().amount();
    }

    /**
     * Founding a company used to move a player down Richest by the whole capital, since a vault isn't part of the account. Now it costs
     * the founding fee and no more, moving cash into the vault costs nothing, and what the company earns has a board of its own.
     */
    @Test
    void foundingAndFundingACompanyCostOnlyTheFeeOnTheBoards() {
        for (boolean taxed : List.of(false, true)) {
            Exchange exchange = funded(30_000);
            exchange.setTaxEnabled(taxed);
            long before = richest(exchange, ALICE);
            assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, QUARRY.id(), "Board Rock"));
            assertEquals(before - QUARRY.feeCents(), richest(exchange, ALICE), "taxed: " + taxed);
            assertEquals(QUARRY.capitalCents(), exchange.companyStake(ALICE), "nothing put in is taxed on the way out");
            assertEquals(100, exchange.fundCompany(ALICE, 100));
            assertEquals(before - QUARRY.feeCents(), richest(exchange, ALICE), "moving cash into the vault, taxed: " + taxed);
            for (Person trader : TestCompanies.applicants(exchange).stream().limit(4).toList()) {
                assertEquals(Exchange.Result.OK, exchange.hire(ALICE, trader.id(), Staff.Role.WORKER));
            }
            days(exchange, 14);
            assertEquals(exchange.margin(ALICE).value() + exchange.companyStake(ALICE), richest(exchange, ALICE));
            long profit = exchange.account(ALICE).companyProfit();
            assertNotEquals(0, profit, "two weeks of quarrying earn or lose something");
            assertEquals(profit, exchange.rankings().board(Rankings.COMPANIES).entries().stream()
                    .filter(entry -> entry.player().equals(ALICE)).findFirst().orElseThrow().amount());
            assertTrue(exchange.rankings().board(Rankings.COMPANIES).entries().stream().noneMatch(entry -> entry.player().equals(BOB)),
                    "no company, no place on the board");
            assertEquals(Exchange.Result.OK, exchange.closeCompany(ALICE));
            exchange = saveAndLoad(exchange);
            assertEquals(profit, exchange.account(ALICE).companyProfit(), "closing and a save keep the record");
            assertEquals(0, exchange.companyStake(ALICE));
            assertBooksBalance(exchange, "after the boards' company, taxed: " + taxed);
        }
    }

    @Test
    void foundingLocksTheCapitalAndChargesAFee() {
        Exchange exchange = funded(2000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, COOP.id(), "Turnip Trust"));
        long expected = 2000 * Money.CENTS_PER_EMERALD - COOP.capitalCents() - COOP.feeCents();
        assertEquals(expected, exchange.account(ALICE).balance());
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        assertEquals(COOP.capitalCents(), company.vaultCents());
        assertEquals(0, company.profitAvailableCents(), "capital is locked");
        assertTrue(company.staff().isEmpty());
        assertEquals(-COOP.feeCents(), exchange.account(ALICE).realized(), "the fee is a loss");
        assertBooksBalance(exchange, "after founding");
    }

    @Test
    void foundingIsRefusedForTheRightReasons() {
        Exchange exchange = funded(1000);
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, foundCompany(exchange, ALICE, COOP.id(), "Turnip Trust"), "the fee is on top of the capital");
        exchange.deposit(ALICE, 100);
        assertEquals(Exchange.Result.UNKNOWN_BUSINESS, foundCompany(exchange, ALICE, "bank_of_alice", "Turnip Trust"));
        for (String bad : List.of("", "ab", " Spaces", "Spaces ", "Two  spaces", "Way too long a company name", "Bad§Name", "Emoji😀")) {
            assertEquals(Exchange.Result.BAD_NAME, foundCompany(exchange, ALICE, COOP.id(), bad), bad);
        }
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, COOP.id(), "Turnip Trust"));
        assertEquals(Exchange.Result.ALREADY_FOUNDED, foundCompany(exchange, ALICE, COOP.id(), "Second Go"));
        exchange.deposit(BOB, 100);
        assertEquals(Exchange.Result.NAME_TAKEN, foundCompany(exchange, BOB, COOP.id(), "TURNIP TRUST"));
        exchange.setCompaniesEnabled(false);
        assertEquals(Exchange.Result.COMPANIES_DISABLED, foundCompany(exchange, BOB, COOP.id(), "Bob & Sons"));
    }

    @Test
    void capitalCantBeBorrowed() {
        long cost = COOP.capitalCents() + COOP.feeCents();
        Exchange exchange = TestCompanies.exchange(3);
        // Shares are worth plenty of margin, but only cash may found a company.
        exchange.deposit(ALICE, 1500);
        while (exchange.account(ALICE).balance() >= cost) {
            exchange.buy(ALICE, "IRON", 1);
        }
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, foundCompany(exchange, ALICE, COOP.id(), "Leverage Ltd"));

        exchange.deposit(BOB, 1000);
        while (exchange.account(BOB).balance() < cost + 10 * Money.CENTS_PER_EMERALD) {
            assertEquals(Exchange.Result.OK, exchange.sellShort(BOB, "IRON", 1));
        }
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, foundCompany(exchange, BOB, COOP.id(), "Short Sellers"),
                "money from a short sale isn't the account's to spend");
    }

    @Test
    void hiringRespectsTheTeamTheTypeAndOtherEmployers() {
        Exchange exchange = funded(5000);
        foundCompany(exchange, ALICE, COOP.id(), "Turnip Trust");
        PlayerCompany coop = exchange.company(ALICE).orElseThrow();
        assertEquals(Exchange.Result.NO_SUCH_PERSON, exchange.hire(ALICE, new UUID(9, 9), Staff.Role.WORKER), "only applicants can be hired");
        assertEquals(Exchange.Result.NO_SUCH_PERSON, exchange.hire(ALICE, exchange.traders().getFirst().id(), Staff.Role.WORKER),
                "NPC stock traders cannot be hired");
        assertEquals(Exchange.Result.NO_VACANCY, exchange.hire(ALICE, anyApplicant(exchange).id(), Staff.Role.MANAGER), "a co-op has no office");
        while (exchange.hire(ALICE, anyApplicant(exchange).id(), Staff.Role.WORKER) == Exchange.Result.OK) {
            assertTrue(coop.staff().size() <= COOP.teamSize());
        }
        assertEquals(COOP.teamSize(), coop.staff().size(), "no more workers than the team size");
        assertEquals(Pool.target(1) - COOP.teamSize(), TestCompanies.applicants(exchange).size(), "someone with a job isn't for hire");

        foundCompany(exchange, BOB, QUARRY.id(), "Rock Solid");
        UUID taken = coop.staff().getFirst().person();
        assertEquals(Exchange.Result.NO_SUCH_PERSON, exchange.hire(BOB, taken, Staff.Role.WORKER), "someone works for one company at a time");
        assertEquals(Exchange.Result.OK, exchange.hire(BOB, anyApplicant(exchange).id(), Staff.Role.MANAGER));
        assertEquals(Exchange.Result.NO_VACANCY, exchange.hire(BOB, anyApplicant(exchange).id(), Staff.Role.MANAGER));
        assertEquals(Exchange.Result.OK, exchange.hire(BOB, anyApplicant(exchange).id(), Staff.Role.ACCOUNTANT));
        assertEquals(Exchange.Result.NO_COMPANY, exchange.hire(new UUID(0, 9), anyApplicant(exchange).id(), Staff.Role.WORKER));

        List<UUID> beforeOff = TestCompanies.applicants(exchange).stream().map(Person::id).toList();
        exchange.setTraders(false, true);
        assertEquals(beforeOff, TestCompanies.applicants(exchange).stream().map(Person::id).toList(), "switching traders off leaves applicants untouched");
        assertEquals(Exchange.Result.OK, exchange.hire(BOB, beforeOff.getFirst(), Staff.Role.WORKER));
        assertEquals(COOP.teamSize(), coop.staff().size(), "nobody already working leaves");
    }

    @Test
    void aCvIsTheSameEachTimeAndPaysMoreForAManager() {
        Exchange exchange = funded(5000);
        foundCompany(exchange, ALICE, QUARRY.id(), "Rock Solid");
        for (Person trader : TestCompanies.applicants(exchange)) {
            Staff once = exchange.applicant(ALICE, trader, Staff.Role.WORKER);
            Staff again = exchange.applicant(ALICE, trader, Staff.Role.WORKER);
            assertEquals(once.claimTier(), again.claimTier(), "asking again doesn't get a better story");
            assertEquals(once.payCents(), again.payCents());
            assertTrue(exchange.applicant(ALICE, trader, Staff.Role.MANAGER).payCents() > once.payCents());
            assertEquals(trader.name(), once.name());
        }
        assertNotEquals(1, TestCompanies.applicants(exchange).stream().mapToDouble(trader -> trader.skill()).distinct().count(), "traders differ");
    }

    @Test
    void firingPaysTheTraderWhatTheyAreOwedAndSeverance() {
        Exchange exchange = funded(2000);
        foundCompany(exchange, ALICE, COOP.id(), "Turnip Trust");
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        Person applicant = anyApplicant(exchange);
        exchange.hire(ALICE, applicant.id(), Staff.Role.WORKER);
        days(exchange, 3);
        Staff person = company.employee(applicant.id());
        long owed = person.owedCents();
        assertTrue(owed > 0, "pay builds up between paydays");
        long vault = company.vaultCents();
        long earned = exchange.traderBook().total(Ledger.Line.HIRED_WAGES);
        assertEquals(Exchange.Result.OK, exchange.fire(ALICE, applicant.id()));
        long paid = owed + PlayerCompany.SEVERANCE_DAYS * person.payCents();
        assertEquals(vault - paid, company.vaultCents());
        assertEquals(earned + paid, exchange.traderBook().total(Ledger.Line.HIRED_WAGES), "the worker got it all");
        assertEquals(Exchange.Result.NO_SUCH_PERSON, exchange.fire(ALICE, applicant.id()));
        assertTrue(TestCompanies.applicants(exchange).contains(applicant), "free to work again");
        assertEquals("Turnip Trust", exchange.career(applicant.id()).lastEmployer());
        assertEquals(1, exchange.career(applicant.id()).jobsHeld());
        assertEquals(0, exchange.career(applicant.id()).jobsQuit());
        assertBooksBalance(exchange, "after firing");
    }

    @Test
    void aTraderWhoRetiresLeavesWithWhatTheyAreOwed() {
        Exchange exchange = funded(2000);
        foundCompany(exchange, ALICE, COOP.id(), "Turnip Trust");
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        // Legacy employed trader from an older save.
        Trader trader = exchange.traders().getFirst();
        company.hire(Staff.applicant(trader.person(), COOP, Staff.Role.WORKER));
        days(exchange, 2);
        Map<String, TraderProfile> without = new LinkedHashMap<>(TestCompanies.TRADERS);
        without.remove(trader.key());
        exchange.syncTraders(without, true);
        days(exchange, 1);
        assertTrue(company.staff().isEmpty());
        assertFalse(TestCompanies.applicants(exchange).contains(trader.person()), "a retired trader can't be hired");
        assertTrue(exchange.account(ALICE).takeNotices().stream().anyMatch(notice -> notice.key().equals("company_staff_left")));
        assertTrue(exchange.traderBook().total(Ledger.Line.WAGES_EARNED) > 0);
        assertBooksBalance(exchange, "after a trader retired");
    }

    @Test
    void wagesArePaidOnPaydayAndReviewsFollow() {
        Exchange exchange = funded(2000);
        foundCompany(exchange, ALICE, COOP.id(), "Turnip Trust");
        hireTheBest(exchange, ALICE);
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        assertTrue(company.staff().stream().allMatch(person -> person.review() == Staff.NO_REVIEW));
        days(exchange, PlayerCompany.PAYDAY_INTERVAL + 1);
        assertTrue(exchange.ledger().total(Ledger.Line.COMPANY_WAGES) > 0, "a payday has passed");
        assertTrue(exchange.traderBook().total(Ledger.Line.HIRED_WAGES) > 0, "and the staff were paid");
        assertTrue(exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS) > 0);
        assertTrue(company.lastWeekPaidCents() > 0);
        days(exchange, PlayerCompany.PAYDAY_INTERVAL);
        assertTrue(company.staff().stream().allMatch(person -> person.review() != Staff.NO_REVIEW), "everyone has worked a week");
        assertTrue(company.staff().stream().allMatch(person -> exchange.career(person.person()).weeksWorked() >= 2));
        assertBooksBalance(exchange, "after two paydays");
    }

    @Test
    void anEmptyVaultMissesPaydaysAndThenGoesBankrupt() {
        Exchange exchange = funded(5000);
        // A startup earns almost nothing on a typical day, so nothing refills the vault.
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "disruptive_startup", "Synergy.io"));
        hireTheBest(exchange, ALICE);
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        List<UUID> staffIds = company.staff().stream().map(Staff::person).toList();
        // As if a run of disasters had emptied it. The ledger is no longer balanced after this, so it isn't checked.
        company.addToVault(-company.vaultCents());
        for (int day = 0; day < 4 * PlayerCompany.PAYDAY_INTERVAL && exchange.company(ALICE).isPresent(); day++) {
            days(exchange, 1);
        }
        assertFalse(exchange.company(ALICE).isPresent(), "three missed paydays wind it up");
        List<Notice> notices = exchange.account(ALICE).takeNotices();
        assertTrue(notices.stream().anyMatch(notice -> notice.key().equals("company_missed_payday")));
        assertTrue(notices.stream().anyMatch(notice -> notice.key().equals("company_bankrupt")));
        assertTrue(exchange.market().news().stream().anyMatch(news -> news.id().equals("company_bankrupt")));
        assertEquals(exchange.pool().size(), TestCompanies.applicants(exchange).size(), "the staff are free again, unpaid");
        assertTrue(staffIds.stream().allMatch(id -> "Synergy.io".equals(exchange.career(id).lastEmployer())));
        exchange.deposit(ALICE, 1050);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, COOP.id(), "Synergy.io"), "a bankrupt founder may try again");
    }

    @Test
    void ownersCanOnlyTakeProfitAboveCapitalAndGetEverythingBackOnClosing() {
        Exchange exchange = funded(6000);
        foundCompany(exchange, ALICE, COOP.id(), "Turnip Trust");
        hireTheBest(exchange, ALICE);
        days(exchange, 60);
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        // Whatever luck the co-op had, money paid in beyond the capital can come back out.
        assertEquals(200, exchange.fundCompany(ALICE, 200));
        long before = exchange.account(ALICE).balance();
        long taken = exchange.takeCompanyProfit(ALICE);
        assertTrue(taken > 0);
        assertEquals(before + taken, exchange.account(ALICE).balance());
        assertEquals(company.capitalCents() + company.wagesDueCents(), company.vaultCents(), "the capital and wages owed stay");
        assertEquals(0, exchange.takeCompanyProfit(ALICE));
        assertBooksBalance(exchange, "after taking profit");

        long vault = company.vaultCents();
        long owed = company.wagesDueCents() + company.staff().stream().mapToLong(PlayerCompany::severanceCents).sum();
        long balance = exchange.account(ALICE).balance();
        long earned = exchange.traderBook().total(Ledger.Line.WAGES_EARNED) + exchange.traderBook().total(Ledger.Line.HIRED_WAGES);
        assertEquals(Exchange.Result.OK, exchange.closeCompany(ALICE));
        assertEquals(balance + vault - owed, exchange.account(ALICE).balance());
        assertEquals(earned + owed, exchange.traderBook().total(Ledger.Line.WAGES_EARNED) + exchange.traderBook().total(Ledger.Line.HIRED_WAGES),
                "the staff are paid off");
        assertEquals(exchange.pool().size(), TestCompanies.applicants(exchange).size(), "everyone is free again");
        assertFalse(exchange.company(ALICE).isPresent());
        assertEquals(Exchange.Result.NO_COMPANY, exchange.closeCompany(ALICE));
        assertBooksBalance(exchange, "after closing");
    }

    @Test
    void theLedgerAddsUpThroughEverythingACompanyDoes() {
        Exchange exchange = funded(12000);
        Random random = new Random(7);
        List<UUID> owners = List.of(ALICE, BOB);
        List<String> types = BusinessType.ALL.stream().map(BusinessType::id).toList();
        for (int action = 0; action < 3000; action++) {
            UUID owner = owners.get(random.nextInt(owners.size()));
            PlayerCompany company = exchange.company(owner).orElse(null);
            switch (random.nextInt(10)) {
                case 0 -> foundCompany(exchange, owner, types.get(random.nextInt(types.size())), "Firm " + action);
                case 1 -> {
                    List<Person> available = TestCompanies.applicants(exchange);
                    if (!available.isEmpty()) {
                        exchange.hire(owner, available.get(random.nextInt(available.size())).id(), Staff.Role.values()[random.nextInt(3)]);
                    }
                }
                case 2 -> {
                    if (company != null && !company.staff().isEmpty()) {
                        exchange.fire(owner, company.staff().get(random.nextInt(company.staff().size())).person());
                    }
                }
                case 3 -> exchange.fundCompany(owner, random.nextInt(100));
                case 4 -> exchange.takeCompanyProfit(owner);
                case 5 -> {
                    if (random.nextInt(20) == 0) {
                        exchange.closeCompany(owner);
                    }
                }
                case 6 -> exchange.buy(owner, "IRON", 1 + random.nextInt(10));
                case 7 -> {
                    if (company != null) {
                        for (Staff person : company.staff()) {
                            if (person.requestCents() > 0) {
                                exchange.answerRaise(owner, person.person(), random.nextBoolean(), person.requestCents());
                            }
                        }
                    }
                }
                default -> days(exchange, 1);
            }
            if (company != null && action % 50 == 0) {
                List<Person> available = TestCompanies.applicants(exchange);
                if (!available.isEmpty()) {
                    exchange.checkReference(owner, available.getFirst().id());
                }
                if (!company.staff().isEmpty()) {
                    exchange.transferRole(owner, company.staff().getFirst().person(),
                            Staff.Role.values()[(action / 50) % Staff.Role.values().length]);
                }
            }
            assertBooksBalance(exchange, "action " + action);
        }
        for (Ledger.Line line : List.of(Ledger.Line.FOUNDING_FEES, Ledger.Line.COMPANY_EARNINGS, Ledger.Line.COMPANY_WAGES,
                Ledger.Line.COMPANY_LOSSES, Ledger.Line.REFERENCE_FEES)) {
            assertTrue(exchange.ledger().total(line) > 0, line + " should have been exercised by this run");
        }
    }

    /**
     * The best possible owner, who can see every hidden skill, still earns no more than the monthly limit allows. This is what
     * keeps a company from being an emerald printer.
     */
    @Test
    void evenAPerfectOwnerStaysUnderTheMonthlyLimit() {
        for (BusinessType type : BusinessType.ALL) {
            for (long seed = 0; seed < 5; seed++) {
                Exchange exchange = withTraders(seed);
                exchange.deposit(ALICE, 10_000);
                foundCompany(exchange, ALICE, type.id(), "Perfect Co");
                hireTheBest(exchange, ALICE);
                Ledger before = exchange.ledger();
                long fees = before.total(Ledger.Line.FOUNDING_FEES);
                int months = 6;
                days(exchange, months * PlayerCompany.DAYS_PER_MONTH);
                Ledger ledger = exchange.ledger();
                long profit = ledger.total(Ledger.Line.COMPANY_EARNINGS) - ledger.total(Ledger.Line.COMPANY_WAGES)
                        - ledger.total(Ledger.Line.COMPANY_LOSSES) - ledger.total(Ledger.Line.FOUNDING_FEES) + fees;
                long most = Math.round(type.monthlyCapCents() * (months + type.bankMonths())) + 1000;
                assertTrue(profit <= most, type.id() + " seed " + seed + " made " + Money.format(profit) + " against a limit of " + Money.format(most));
            }
        }
    }

    @Test
    void aCompanySurvivesSavingAndAnOldSaveLoadsWithoutOne() {
        Exchange exchange = funded(2000);
        foundCompany(exchange, ALICE, COOP.id(), "Turnip Trust");
        hireTheBest(exchange, ALICE);
        days(exchange, 10);
        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        // The server saves this switch, not the exchange.
        loaded.setTraders(true, true);
        PlayerCompany original = exchange.company(ALICE).orElseThrow();
        PlayerCompany copy = loaded.company(ALICE).orElseThrow();
        assertEquals(original.vaultCents(), copy.vaultCents());
        assertEquals(original.staff().size(), copy.staff().size());
        assertEquals(original.staff().getFirst().skill, copy.staff().getFirst().skill);
        days(exchange, 20);
        days(loaded, 20);
        assertEquals(exchange.company(ALICE).orElseThrow().vaultCents(), loaded.company(ALICE).orElseThrow().vaultCents(),
                "a reloaded world runs the same");

        json.remove("companies");
        json.remove("companies_enabled");
        Exchange old = Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        old.syncEvents(TestCompanies.EVENTS);
        old.syncStories(TestCompanies.STORIES, true);
        assertFalse(old.company(ALICE).isPresent());
        assertTrue(old.companiesEnabled());
    }

    @Test
    void everyCompanyWordHasText() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (BusinessType type : BusinessType.ALL) {
            for (String key : List.of("business." + type.id(), "business." + type.id() + ".blurb", "notice.company_disaster_" + type.id())) {
                assertTrue(lang.has("emeraldstreet." + key), key);
            }
        }
        for (Staff.Role role : Staff.Role.values()) {
            assertTrue(lang.has("emeraldstreet.staff.role." + role.id()), role.id());
        }
        for (int i = 0; i < Staff.CLAIM_TIERS; i++) {
            assertTrue(lang.has("emeraldstreet.staff.claim." + i), "claim." + i);
            for (int v = 1; v < Staff.CLAIM_VARIANTS; v++) {
                assertTrue(lang.has("emeraldstreet.staff.claim." + i + "_" + v), "claim." + i + "_" + v);
            }
        }
        java.util.Set<String> seenClaimKeys = new java.util.HashSet<>();
        for (int i = 0; i < 64; i++) {
            String id = new UUID(10L + i, 20L + i * 17L).toString();
            String key = Staff.claimKey(2, id);
            assertEquals(key, Staff.claimKey(2, id), "claimKey must be deterministic");
            assertTrue(lang.has(key), key);
            seenClaimKeys.add(key);
        }
        assertEquals(Staff.CLAIM_VARIANTS, seenClaimKeys.size(), "every claim variant should be reachable");
        for (int i = 0; i < Staff.REVIEW_TIERS; i++) {
            assertTrue(lang.has("emeraldstreet.staff.review." + i));
        }
        for (int i = 0; i < Staff.CV_LINES; i++) {
            assertTrue(lang.has("emeraldstreet.staff.cv." + i));
        }
        for (int i = 0; i < Staff.MOOD_TIERS; i++) {
            assertTrue(lang.has("emeraldstreet.staff.mood." + i));
        }
        for (int i = 0; i < PlayerCompany.QUIT_LINES; i++) {
            assertTrue(lang.has("emeraldstreet.notice.company_staff_quit_" + i));
        }
        for (String key : List.of("notice.scandal_found", "notice.company_missed_payday", "notice.company_bankrupt", "news.company_bankrupt",
                "statement.companies", "staff.review.none", "notice.company_staff_left", "company.career_fresh", "company.career_summary", "company.career_last",
                "company.hire_as", "company.no_candidates", "company.asks", "company.paid_daily", "company.overview", "terminal.orders_button",
                "company.your_staff", "terminal.home", "terminal.chart", "notice.company_staff_leaving", "notice.company_raise_asked",
                "notice.company_raise_ignored", "company.mood", "card.raise.title", "card.raise.text", "card.raise.none", "card.raise.grant", "card.raise.refuse", "company.grant",
                "company.refuse", "status.raise_granted", "status.raise_refused")) {
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
        // Words only: a CV or review that showed a figure would give away the hidden skill.
        for (String key : lang.keySet()) {
            if (key.startsWith("emeraldstreet.staff.claim.") || key.startsWith("emeraldstreet.staff.review.") || key.startsWith("emeraldstreet.staff.mood.")) {
                assertFalse(lang.get(key).getAsString().matches(".*\\d.*") && !lang.get(key).getAsString().contains("10x"), key);
            }
        }
    }

    @Test
    void aTraderKeepsItsLookAndOnlyItsLatestWeeks() {
        Exchange exchange = withTraders(3);
        Map<UUID, String> looks = new LinkedHashMap<>();
        for (Trader trader : exchange.traders()) {
            assertTrue(Trader.LOOKS.contains(trader.look()), trader.look());
            looks.put(trader.id(), trader.look());
        }
        // A file can choose a look, and the rest stay as they were.
        Map<String, TraderProfile> changed = new LinkedHashMap<>(TestCompanies.TRADERS);
        String first = changed.keySet().iterator().next();
        TraderProfile old = changed.get(first);
        changed.put(first, new TraderProfile(old.name(), old.personality(), true, old.stake(), old.positionShare(), old.lookback(), old.threshold(),
                old.hold(), old.attention(), old.valueMargin(), java.util.Optional.of("snow")));
        exchange.syncTraders(changed, true);
        for (Trader trader : exchange.traders()) {
            assertEquals(trader.key().equals(first) ? "snow" : looks.get(trader.id()), trader.look(), trader.name());
        }
        assertTrue(TraderProfile.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"name\": \"Bad Look\", \"personality\": \"permabear\", \"look\": \"nether\"}"))
                .isError());

        Trader.Record record = new Trader.Record(0, 0, 0, 0, 0);
        for (long week = 0; week < 10; week++) {
            record.noteWeek(week, false);
        }
        assertEquals(List.of(2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L), record.recentWeeks());
        Trader.Record loaded = Trader.Record.CODEC.parse(JsonOps.INSTANCE, Trader.Record.CODEC.encodeStart(JsonOps.INSTANCE, record).getOrThrow()).getOrThrow();
        assertEquals(record.recentWeeks(), loaded.recentWeeks());
        // Saves from before recent weeks still load.
        assertEquals(List.of(), Trader.Record.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"weeks_traded\": 4}")).getOrThrow().recentWeeks());
    }

    /** Companies leaderboard ranks profits above losses (signed), while Worst Trade still ranks largest losses first. */
    @Test
    void companiesBoardRanksProfitsAboveLosses() {
        Exchange exchange = funded(1000);
        exchange.deposit(BOB, 1000);
        exchange.account(ALICE).addCompanyProfit(1_000 * Money.CENTS_PER_EMERALD);
        exchange.account(BOB).addCompanyProfit(-5_000 * Money.CENTS_PER_EMERALD);
        List<Rankings.Entry> companies = exchange.rankings().board(Rankings.COMPANIES).entries();
        assertEquals(List.of(ALICE, BOB), companies.stream().map(Rankings.Entry::player).toList());
        assertEquals(List.of(1_000 * Money.CENTS_PER_EMERALD, -5_000 * Money.CENTS_PER_EMERALD),
                companies.stream().map(Rankings.Entry::amount).toList());
    }

    /** Retired traders keep their records but do not count against MAX_TRADERS when hiring replacements. */
    @Test
    void retiredTradersDoNotCountAgainstMaxTraders() {
        Exchange exchange = TestCompanies.exchange(17);
        TraderProfile template = TestCompanies.TRADERS.values().iterator().next();
        Map<String, TraderProfile> wave1 = new LinkedHashMap<>();
        for (int i = 0; i < TraderDesk.MAX_TRADERS; i++) {
            wave1.put("old_" + i, new TraderProfile("Old " + i, template.personality(), true, template.stake(), template.positionShare(),
                    template.lookback(), template.threshold(), template.hold(), template.attention(), template.valueMargin(), java.util.Optional.empty()));
        }
        exchange.syncTraders(wave1, true);
        exchange.setTraders(true, true);
        assertEquals(TraderDesk.MAX_TRADERS, exchange.traders().size());

        // Replace all traders with a new wave: the old ones retire and new ones can still be hired.
        Map<String, TraderProfile> wave2 = new LinkedHashMap<>();
        for (int i = 0; i < 4; i++) {
            wave2.put("new_" + i, new TraderProfile("New " + i, template.personality(), true, template.stake(), template.positionShare(),
                    template.lookback(), template.threshold(), template.hold(), template.attention(), template.valueMargin(), java.util.Optional.empty()));
        }
        exchange.syncTraders(wave2, true);
        exchange.step(true);
        assertEquals(TraderDesk.MAX_TRADERS + 4, exchange.traders().size());
        long active = exchange.traders().stream().filter(t -> wave2.containsKey(t.key())).count();
        assertEquals(4, active);
    }
}
