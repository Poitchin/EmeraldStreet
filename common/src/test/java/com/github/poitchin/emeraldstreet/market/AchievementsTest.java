package com.github.poitchin.emeraldstreet.market;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.checkedDay;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.checkedDays;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.days;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.toTaxDay;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Milestones earned through player companies, going public, and tax arrears. */
class AchievementsTest {
    private static final UUID ALICE = new UUID(77, 1);
    private static final UUID BOB = new UUID(77, 2);
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    private static final long E = Money.CENTS_PER_EMERALD;

    private static Exchange ready(long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.step(true);
        return exchange;
    }

    @Test
    void foundingCheckingReferencesFiringAndScalingEarnFirmAchievements() {
        Exchange exchange = ready(11);
        exchange.deposit(ALICE, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, QUARRY.id(), "Granite Holdings"));
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.UNDER_NEW_MANAGEMENT));

        List<Person> people = TestCompanies.applicants(exchange);
        Person worker = people.get(0);
        Person manager = people.get(1);
        assertEquals(Exchange.Result.OK, exchange.checkReference(ALICE, worker.id()));
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.DUE_DILIGENCE));

        // Firing an ordinary worker isn't a golden parachute; firing an executive is.
        assertEquals(Exchange.Result.OK, exchange.hire(ALICE, worker.id(), Staff.Role.WORKER));
        assertEquals(Exchange.Result.OK, exchange.hire(ALICE, manager.id(), Staff.Role.MANAGER));
        assertEquals(Exchange.Result.OK, exchange.fire(ALICE, worker.id()));
        assertFalse(exchange.account(ALICE).takeAchievements().contains(Achievements.GOLDEN_PARACHUTE));
        assertEquals(Exchange.Result.OK, exchange.fire(ALICE, manager.id()));
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.GOLDEN_PARACHUTE));

        // Expanding a company earns Scaling Up.
        assertTrue(exchange.fundCompany(ALICE, 2_000) > 0);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(ALICE, 0));
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.SCALING_UP));
    }

    @Test
    void strikesAndScandalCoverUpsEarnTheirAchievements() {
        Exchange exchange = ready(12);
        exchange.deposit(ALICE, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, QUARRY.id(), "Creative Books"));
        List<Person> people = TestCompanies.applicants(exchange);
        exchange.hire(ALICE, people.get(0).id(), Staff.Role.ACCOUNTANT);
        exchange.hire(ALICE, people.get(1).id(), Staff.Role.WORKER);
        exchange.hire(ALICE, people.get(2).id(), Staff.Role.WORKER);
        days(exchange, 8);
        exchange.account(ALICE).takeAchievements();

        assertEquals(Exchange.Result.OK, exchange.forceStrike(ALICE));
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.INDUSTRIAL_RELATIONS));

        // Cover up a scandal, then let the accountant leave so the cover-up is likely to come out within HIDDEN_DAYS.
        boolean exposed = false;
        for (int attempt = 0; attempt < 6 && !exposed; attempt++) {
            assertEquals(Exchange.Result.OK, exchange.forceScandal(ALICE));
            assertEquals(Exchange.Result.OK, exchange.answerScandal(ALICE, Scandal.COVER_UP));
            days(exchange, 7);
            List<String> settled = exchange.account(ALICE).takeAchievements();
            if (attempt == 0) {
                assertTrue(settled.contains(Achievements.WINDOW_DRESSING), String.valueOf(settled));
            }
            if (settled.contains(Achievements.NO_COMMENT)) {
                exposed = true;
                break;
            }
            // Firing the accountant raises the exposure chance to GONE (85% over 28 days).
            exchange.company(ALICE).ifPresent(c -> c.staff().stream()
                    .filter(s -> s.role() == Staff.Role.ACCOUNTANT)
                    .findFirst().ifPresent(a -> exchange.fire(ALICE, a.person())));
            for (int d = 0; d < Scandal.HIDDEN_DAYS + 2; d++) {
                days(exchange, 1);
                if (exchange.account(ALICE).takeAchievements().contains(Achievements.NO_COMMENT)) {
                    exposed = true;
                    break;
                }
            }
            if (!exposed) {
                exchange.hire(ALICE, TestCompanies.applicants(exchange).get(0).id(), Staff.Role.ACCOUNTANT);
            }
        }
        assertTrue(exposed, "a covered-up scandal whose accountant left should come to light");
    }

    @Test
    void poachingEarnsTalentAcquisition() {
        Exchange exchange = ready(13);
        exchange.deposit(ALICE, 20_000);
        exchange.deposit(BOB, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, QUARRY.id(), "Boss Quarry"));
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOB, QUARRY.id(), "Rival Quarry"));
        Person worker = TestCompanies.applicants(exchange).get(0);
        assertEquals(Exchange.Result.OK, exchange.hire(ALICE, worker.id(), Staff.Role.WORKER));
        checkedDays(exchange, Offer.SETTLING_DAYS);

        Exchange.Employed target = exchange.rivalStaff(BOB).stream()
                .filter(entry -> entry.staff().role() == Staff.Role.WORKER).findFirst().orElseThrow();
        long asking = exchange.applicant(BOB, target.person(), Staff.Role.WORKER).payCents();
        assertEquals(Exchange.Result.OK, exchange.makeOffer(BOB, target.person().id(), Staff.Role.WORKER, Offer.MAX_MULTIPLE * asking));
        exchange.account(BOB).takeAchievements();

        boolean poached = false;
        for (int d = 0; d < 20; d++) {
            checkedDay(exchange);
            if (exchange.account(BOB).takeAchievements().contains(Achievements.TALENT_ACQUISITION)) {
                poached = true;
                break;
            }
        }
        assertTrue(poached, "poaching a rival's worker should earn Talent Acquisition");
    }

    @Test
    void repayingAndDefaultingLoansEarnGoodCreditAndHaircut() {
        Exchange exchange = ready(14);
        exchange.deposit(ALICE, 2_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ALICE, COOP.id(), "Honest Farms", true));
        exchange.account(ALICE).takeAchievements();
        assertEquals(1_000, exchange.fundCompany(ALICE, 1_000));
        days(exchange, 1);
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.GOOD_CREDIT));

        // Defaulting on a loan: drain the vault via a policy and close with nothing in the owner's account.
        long cash = COOP.capitalCents() - Treasury.loanFor(COOP) + COOP.feeCents();
        exchange.deposit(BOB, cash / E + 1);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(BOB, COOP.id(), "Empty Co-op", true));
        exchange.withdraw(BOB, 1_000_000);
        exchange.setPolicies(List.of((flow, type, cents) -> flow == Policy.Flow.LOAN_INTEREST ? -Long.MAX_VALUE / 4 : 0));
        days(exchange, 1);
        exchange.account(BOB).takeAchievements();
        assertEquals(Exchange.Result.OK, exchange.closeCompany(BOB));
        assertTrue(exchange.account(BOB).takeAchievements().contains(Achievements.HAIRCUT));
    }

    @Test
    void startupAcquisitionEarnsExitStrategy() {
        boolean acquired = false;
        for (long seed = 1; seed <= 20 && !acquired; seed++) {
            Exchange exchange = ready(seed);
            exchange.deposit(ALICE, 50_000);
            assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "disruptive_startup", "BlockChain Ltd"));
            List<Person> people = TestCompanies.applicants(exchange);
            for (int i = 0; i < 4 && i < people.size(); i++) {
                exchange.hire(ALICE, people.get(i).id(), Staff.Role.WORKER);
            }
            exchange.account(ALICE).takeAchievements();
            for (int d = 0; d < 400 && exchange.company(ALICE).isPresent(); d++) {
                if (exchange.company(ALICE).orElseThrow().vaultCents() < 1500 * E) {
                    exchange.fundCompany(ALICE, 2000);
                }
                days(exchange, 1);
                if (exchange.account(ALICE).takeAchievements().contains(Achievements.EXIT_STRATEGY)) {
                    acquired = true;
                    break;
                }
            }
        }
        assertTrue(acquired, "a startup acquisition should earn Exit Strategy");
    }

    @Test
    void goingPublicSellingAboveBookAndReceivershipEarnListingAchievements() {
        Exchange exchange = ready(15);
        exchange.setDormancyEnabled(true);
        exchange.deposit(ALICE, 20_000);
        exchange.deposit(BOB, 20_000);
        exchange.markSeen(ALICE);
        exchange.markSeen(BOB);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, COOP.id(), "Public Greens"));
        for (int d = 0; d < Listing.MIN_DAYS + 1; d++) {
            exchange.markSeen(ALICE);
            exchange.markSeen(BOB);
            days(exchange, 1);
        }
        exchange.account(ALICE).takeAchievements();

        assertEquals(Exchange.Result.OK, exchange.goPublic(ALICE, "PUBG", 0, 10));
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.GOING_PUBLIC));

        // Founder offers shares on the book above book value; Bob buys them -> Alice earns The Greater Fool.
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        long aboveBook = Math.round(company.bookPerShare()) + 50;
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(ALICE, "PUBG", false, 5, aboveBook));
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BOB, "PUBG", true, 5, aboveBook));
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.GREATER_FOOL));

        // Alice goes offline until Receivership -> public shareholder Bob earns Bagholder.
        exchange.account(BOB).takeAchievements();
        for (int d = 0; d < Listing.RECEIVERSHIP_DAYS + 2; d++) {
            exchange.markSeen(BOB);
            days(exchange, 1);
        }
        assertTrue(exchange.company(ALICE).orElseThrow().listing().orElseThrow().receivership());
        assertTrue(exchange.account(BOB).takeAchievements().contains(Achievements.BAGHOLDER));
    }

    @Test
    void unpaidTaxArrearsEarnFrozenAssets() {
        Exchange exchange = ready(16);
        exchange.setTaxEnabled(true);
        exchange.deposit(ALICE, 1_000);
        Market.Stock stock = exchange.market().stocks().iterator().next();
        String ticker = stock.company().ticker();
        long shares = 500 * E / stock.midCents();
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, ticker, shares));
        stock.move(Math.log(1.5));
        assertEquals(Exchange.Result.OK, exchange.sell(ALICE, ticker, shares));
        long owed = exchange.taxOwed(exchange.account(ALICE));
        assertTrue(owed > 0);
        exchange.withdraw(ALICE, 1_000_000);
        exchange.deposit(ALICE, 300);
        long price = stock.midCents();
        assertEquals(Exchange.Result.OK, exchange.buy(ALICE, ticker, (exchange.account(ALICE).balance() - owed / 10) * 95 / 100 / price));

        toTaxDay(exchange);
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.DEATH_AND_TAXES));
        days(exchange, 7);
        assertTrue(exchange.account(ALICE).takeAchievements().contains(Achievements.FROZEN_ASSETS));
    }
}
