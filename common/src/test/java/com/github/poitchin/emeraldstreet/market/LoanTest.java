package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.assertBooksBalance;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.days;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.noticed;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Small business loans from the {@link Treasury}: the owner puts in a deposit, the Treasury lends the rest, and the vault keeps the
 * whole capital as runway. The loan is repaid before the owner sees any profit, and a failure is charged to the owner as far as their
 * account allows, so only a borrower with nothing else leaves the Treasury a loss.
 */
class LoanTest {
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    private static final BusinessType EXPEDITION = BusinessType.byId("end_expedition");
    private static final long E = Money.CENTS_PER_EMERALD;
    /** Takes a whole vault each day, through the interest flow, so that a test can empty one at will. */
    private static final Policy DRAIN = (flow, type, cents) -> flow == Policy.Flow.LOAN_INTEREST ? -Long.MAX_VALUE / 4 : 0;

    private static Exchange exchange() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.setTraders(true, true);
        exchange.step(true);
        return exchange;
    }

    /** What the owner of a company of this type needs in cash to borrow the rest: the deposit and the fee. */
    private static long needed(BusinessType type) {
        return type.capitalCents() - Treasury.loanFor(type) + type.feeCents();
    }

    @Test
    void aLoanFundsAllButTheDeposit() {
        Exchange exchange = exchange();
        long cash = needed(COOP);
        exchange.deposit(ALICE, cash / E + 1);
        exchange.deposit(BOB, cash / E + 1);
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, foundCompany(exchange, BOB, COOP.id(), "Turnip Trust"), "not enough to pay for it outright");
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ALICE, COOP.id(), "Turnip Trust", true));
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        assertEquals(COOP.capitalCents(), company.vaultCents(), "the whole capital is runway");
        assertEquals(Treasury.loanFor(COOP), company.loanCents());
        assertEquals(company.loanCents(), company.borrowedCents());
        assertEquals(COOP.capitalCents() / 3, Treasury.loanFor(COOP) / 2, 100, "two thirds of the capital, in whole emeralds");
        assertEquals(0, Treasury.loanFor(COOP) % E);
        assertEquals(E, exchange.account(ALICE).balance(), "the deposit and the fee came from the owner");
        assertEquals(Treasury.STARTING_FUND_CENTS - Treasury.loanFor(COOP), exchange.treasury().balance());
        assertEquals(Treasury.loanFor(COOP), exchange.loansOutstanding());
        assertBooksBalance(exchange, "after lending");
    }

    @Test
    void theLoanIsRepaidBeforeTheOwnerTakesProfit() {
        Exchange exchange = exchange();
        exchange.deposit(ALICE, 2_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ALICE, COOP.id(), "Turnip Trust", true));
        assertEquals(100, exchange.fundCompany(ALICE, 100));
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        assertEquals(0, company.profitAvailableCents(), "nothing while a loan is owed");
        long owed = company.loanCents();
        days(exchange, 1);
        long interest = exchange.ledger().total(Ledger.Line.LOAN_INTEREST);
        assertTrue(interest > 0, "a day's interest");
        assertEquals(Treasury.dailyInterest(owed), interest);
        assertEquals(owed + interest - 100 * E, company.loanCents(), "what was above the capital went to the Treasury");
        assertEquals(COOP.capitalCents(), company.vaultCents(), "and the capital stayed as runway");

        assertEquals(1_000, exchange.fundCompany(ALICE, 1_000));
        days(exchange, 1);
        assertEquals(0, company.loanCents());
        assertTrue(noticed(exchange, ALICE, "loan_repaid"));
        assertTrue(company.profitAvailableCents() > 0, "the rest is the owner's again");
        assertEquals(exchange.ledger().total(Ledger.Line.LOANS_LENT) + exchange.ledger().total(Ledger.Line.LOAN_INTEREST),
                exchange.ledger().total(Ledger.Line.LOANS_REPAID), "repaid with interest");
        assertEquals(Treasury.STARTING_FUND_CENTS + exchange.ledger().total(Ledger.Line.LOAN_INTEREST), exchange.treasury().balance());
        assertBooksBalance(exchange, "after repaying");
    }

    /** A failure costs a borrower with means what it would have cost them to pay for the company themselves. */
    @Test
    void anOwnerWithMeansAnswersForAShortfall() {
        Exchange exchange = exchange();
        exchange.deposit(ALICE, 5_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ALICE, COOP.id(), "Turnip Trust", true));
        exchange.setPolicies(List.of(DRAIN));
        days(exchange, 1);
        exchange.setPolicies(List.of());
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        assertEquals(0, company.vaultCents());
        long owed = company.loanCents();
        assertEquals(owed, exchange.loanGap(ALICE));

        long cash = exchange.account(ALICE).balance();
        long taken = exchange.withdraw(ALICE, 10_000);
        assertEquals((cash - owed) / E, taken, "the gap is held back from withdrawals");

        long before = exchange.account(ALICE).balance();
        assertEquals(Exchange.Result.OK, exchange.closeCompany(ALICE));
        assertEquals(before - owed, exchange.account(ALICE).balance(), "charged to the owner");
        assertTrue(noticed(exchange, ALICE, "loan_charged"));
        assertEquals(0, exchange.ledger().total(Ledger.Line.LOANS_WRITTEN_OFF));
        assertEquals(0, exchange.loanBanDays(ALICE), "no default");
        exchange.deposit(ALICE, 1_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ALICE, COOP.id(), "Second Field", true));
        assertBooksBalance(exchange, "after a charged failure");
    }

    /** A borrower with nothing else loses the deposit and the fee, and has to wait before borrowing again. */
    @Test
    void aBorrowerWithNothingDefaultsAndWaits() {
        Exchange exchange = exchange();
        exchange.deposit(BOB, needed(COOP) / E + 1);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(BOB, COOP.id(), "Turnip Trust", true));
        exchange.setPolicies(List.of(DRAIN));
        days(exchange, 1);
        exchange.setPolicies(List.of());
        long owed = exchange.company(BOB).orElseThrow().loanCents();
        assertEquals(Exchange.Result.OK, exchange.closeCompany(BOB));
        assertEquals(0, exchange.account(BOB).balance(), "the last emerald went towards it");
        assertEquals(owed - E, exchange.ledger().total(Ledger.Line.LOANS_WRITTEN_OFF));
        assertTrue(noticed(exchange, BOB, "loan_default"));
        assertEquals(Treasury.LOAN_BAN_DAYS, exchange.loanBanDays(BOB));
        assertBooksBalance(exchange, "after a default");

        exchange.deposit(BOB, needed(COOP) / E + 1);
        assertEquals(Exchange.Result.LOAN_BANNED, exchange.foundCompany(BOB, COOP.id(), "Turnip Trust", true));
        exchange = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        exchange.setTraders(true, true);
        assertEquals(Treasury.LOAN_BAN_DAYS, exchange.loanBanDays(BOB), "the ban is saved");
        days(exchange, Treasury.LOAN_BAN_DAYS);
        assertEquals(0, exchange.loanBanDays(BOB));
        assertEquals(Exchange.Result.OK, exchange.foundCompany(BOB, COOP.id(), "Turnip Trust", true), "after the wait");
        assertBooksBalance(exchange, "after borrowing again");
    }

    /** A bankruptcy repays the Treasury from what's left before the staff, then charges the owner, then writes off the rest. */
    @Test
    void aBankruptcyIsADefault() {
        Exchange exchange = exchange();
        exchange.deposit(BOB, needed(QUARRY) / E);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(BOB, QUARRY.id(), "Bottomless", true));
        assertEquals(Exchange.Result.OK, exchange.hire(BOB, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER));
        exchange.setPolicies(List.of(DRAIN));
        for (int day = 0; day < 5 * PlayerCompany.PAYDAY_INTERVAL && exchange.company(BOB).isPresent(); day++) {
            days(exchange, 1);
        }
        assertTrue(exchange.company(BOB).isEmpty(), "missed three paydays");
        assertTrue(exchange.ledger().total(Ledger.Line.LOANS_WRITTEN_OFF) > 0);
        assertEquals(Treasury.LOAN_BAN_DAYS, exchange.loanBanDays(BOB), 1);
        assertEquals(0, exchange.loansOutstanding());
        assertBooksBalance(exchange, "after a bankruptcy");
    }

    /**
     * A private company with a loan can't grow until it's repaid, and a grown one is lent and charged by its type, never its size: a
     * grown company that goes bankrupt owes the Treasury nothing, and its owner borrows only a type's loan for the next.
     */
    @Test
    void growingWaitsForTheLoanAndNeverRaisesWhatIsLent() {
        Exchange exchange = exchange();
        exchange.deposit(ALICE, 20_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ALICE, QUARRY.id(), "Deep Pockets", true));
        PlayerCompany company = exchange.company(ALICE).orElseThrow();
        exchange.fundCompany(ALICE, 6_000);
        assertEquals(Exchange.Result.NO_SPARE, exchange.expandCompany(ALICE, QUARRY.capitalCents()), "the loan comes first");
        days(exchange, 1);
        assertEquals(0, company.loanCents(), "repaid from the spare money");
        assertEquals(Exchange.Result.OK, exchange.expandCompany(ALICE, QUARRY.capitalCents()));
        assertEquals(2, company.scale(), 1e-9);
        assertTrue(company.listing().isEmpty());
        assertBooksBalance(exchange, "after growing a repaid company");

        // Levies on the growth fee and the earnings that take the whole vault, so that the grown company can't pay anyone.
        exchange.hire(ALICE, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER);
        exchange.fundCompany(ALICE, 1_000);
        exchange.setPolicies(List.of((flow, type, cents) ->
                flow == Policy.Flow.GROWTH_FEE || flow == Policy.Flow.COMPANY_EARNINGS ? -Long.MAX_VALUE / 4 : 0));
        assertEquals(Exchange.Result.OK, exchange.expandCompany(ALICE, 100 * E));
        assertEquals(0, company.vaultCents(), "a levy never takes more than the vault holds");
        assertBooksBalance(exchange, "after the levy");
        for (int day = 0; day < 5 * PlayerCompany.PAYDAY_INTERVAL && exchange.company(ALICE).isPresent(); day++) {
            days(exchange, 1);
        }
        exchange.setPolicies(List.of());
        assertTrue(exchange.company(ALICE).isEmpty(), "missed three paydays");
        assertEquals(0, exchange.ledger().total(Ledger.Line.LOANS_WRITTEN_OFF), "nothing was owed");
        assertEquals(0, exchange.loanBanDays(ALICE), "so no default");
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ALICE, QUARRY.id(), "Second Pit", true));
        assertEquals(Treasury.loanFor(QUARRY), exchange.company(ALICE).orElseThrow().borrowedCents(), "a type's loan, whatever the last one grew to");
        assertBooksBalance(exchange, "after borrowing again");
    }

    @Test
    void theTreasuryLendsOnlyWhatItHolds() {
        Exchange exchange = exchange();
        exchange.deposit(ALICE, 5_000);
        exchange.deposit(BOB, 5_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ALICE, EXPEDITION.id(), "Void Ventures", true));
        assertTrue(exchange.treasury().balance() < Treasury.loanFor(EXPEDITION));
        assertEquals(Exchange.Result.TREASURY_SHORT, exchange.foundCompany(BOB, EXPEDITION.id(), "Void Two", true));
        exchange.setLoansEnabled(false);
        assertEquals(Exchange.Result.LOANS_DISABLED, exchange.foundCompany(BOB, COOP.id(), "Turnip Trust", true));
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOB, COOP.id(), "Turnip Trust"), "paying outright still works");
        assertBooksBalance(exchange, "after a refusal");
    }

    @Test
    void savesKeepTheLoanAndOldOnesLoadWithout() {
        Exchange exchange = exchange();
        exchange.deposit(ALICE, 1_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ALICE, COOP.id(), "Turnip Trust", true));
        days(exchange, 1);
        PlayerCompany before = exchange.company(ALICE).orElseThrow();
        JsonObject json = PlayerCompany.CODEC.encodeStart(JsonOps.INSTANCE, before).getOrThrow().getAsJsonObject();
        PlayerCompany loaded = PlayerCompany.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertEquals(before.loanCents(), loaded.loanCents());
        assertEquals(before.borrowedCents(), loaded.borrowedCents());
        json.remove("loan");
        json.remove("borrowed");
        PlayerCompany old = PlayerCompany.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertEquals(0, old.loanCents(), "a company from before loans owes nothing");
        assertEquals(before.vaultCents(), old.vaultCents());
    }

    /**
     * Over a year of absent owners founding again after each failure, a borrower with means never leaves the Treasury a loss in the
     * riskiest types, so borrowing doesn't let them gamble with its money. {@code LongRunReview.loanBorrowers} has the full figures.
     */
    @Test
    void aBorrowerWithMeansNeverCostsTheTreasury() {
        UUID owner = new UUID(9, 9);
        Exchange refused = TestCompanies.exchange(13);
        refused.deposit(owner, 20_000);
        refused.step(true);
        assertEquals(Exchange.Result.STARTUP_CANT_BORROW, refused.foundCompany(owner, "disruptive_startup", "Burn Co", true));
        for (BusinessType type : List.of(QUARRY, EXPEDITION)) {
            for (int world = 0; world < 3; world++) {
                Exchange exchange = TestCompanies.exchange(world * 7919L + 13);
                exchange.setTraders(true, true);
                exchange.deposit(owner, 20_000);
                exchange.step(true);
                int step = 0;
                for (int day = 0; day < 360; day++) {
                    if (exchange.company(owner).isEmpty()) {
                        Exchange.Result founded = exchange.foundCompany(owner, type.id(), "Again " + day, true);
                        if (day == 0) {
                            assertEquals(Exchange.Result.OK, founded, type.id() + " in world " + world + " on day 0");
                        }
                        for (Person trader : TestCompanies.applicants(exchange)) {
                            exchange.hire(owner, trader.id(), Staff.Role.WORKER);
                        }
                    }
                    for (int hour = 0; hour < Market.STEPS_PER_DAY; hour++, step++) {
                        exchange.step(EconomySimulation.open(step));
                    }
                    TestCompanies.grantRaises(exchange, owner);
                }
                exchange.closeCompany(owner);
                Ledger ledger = exchange.ledger();
                assertTrue(ledger.total(Ledger.Line.LOANS_LENT) > 0, type.id() + " in world " + world + " should have taken a loan");
                assertEquals(0, ledger.total(Ledger.Line.LOANS_WRITTEN_OFF), type.id() + " in world " + world);
                assertTrue(ledger.total(Ledger.Line.LOANS_REPAID) >= ledger.total(Ledger.Line.LOANS_LENT), type.id() + " in world " + world);
                assertTrue(exchange.treasury().balance() >= Treasury.STARTING_FUND_CENTS);
                assertBooksBalance(exchange, type.id() + " after a year");
            }
        }
    }
}
