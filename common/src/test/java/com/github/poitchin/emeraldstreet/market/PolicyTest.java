package com.github.poitchin.emeraldstreet.market;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** The place government policies plug into. No real policy exists yet, so these use made-up ones. */
class PolicyTest {
    private static final int DAY = EconomySimulation.DAY;
    private static final UUID OWNER = new UUID(7, 1);

    /** A policy that adds nothing must leave a whole server exactly as it was, or the hooks themselves move money. */
    @Test
    void aPolicyThatAddsNothingChangesNothing() {
        EconomySimulation.Result without = EconomySimulation.run(EconomySimulation.Habit.values().length, 5, 1);
        EconomySimulation.Result with = EconomySimulation.run(EconomySimulation.Habit.values().length, 5, 1,
                List.of((flow, type, cents) -> 0L));
        assertEquals(without.multiples(), with.multiples());
        assertEquals(without.worstBalance(), with.worstBalance());
        assertEquals(without.staffEmployed(), with.staffEmployed());
    }

    /**
     * Every cost and payout reaches the policies, with the type of business only where there is one, and what they add and take
     * keeps the ledger, the vaults and the traders' wages adding up to the cent.
     */
    @Test
    void everyFlowReachesThePoliciesAndTheLedgerStillAddsUp() {
        Set<Policy.Flow> seen = EnumSet.noneOf(Policy.Flow.class);
        List<String> wrongType = new ArrayList<>();
        // Grants a tenth of every payout and takes a tenth of every cost, like a subsidy and a tax at once.
        Policy tenth = (flow, type, cents) -> {
            seen.add(flow);
            boolean hasType = flow.company() || flow == Policy.Flow.FOUNDING_FEE;
            if (hasType != (type != null)) {
                wrongType.add(flow + " with " + type);
            }
            boolean payout = flow == Policy.Flow.DIVIDENDS_PAID || flow == Policy.Flow.COMPANY_EARNINGS;
            return payout ? cents / 10 : -(cents / 10);
        };
        for (long seed : new long[] {17, 104_746}) {
            EconomySimulation.Result result = EconomySimulation.runTaxed(EconomySimulation.Habit.values().length, seed, 2, List.of(tenth));
            assertEquals(0, result.ledgerErrors(), "weeks that ended with the ledger off");
        }
        // The simulated founders borrow, repay their loans within two years and then take profit out, so corporate tax is seen too.
        assertEquals(EnumSet.allOf(Policy.Flow.class), seen, "flows the policies never saw");
        assertTrue(wrongType.isEmpty(), "flows given the wrong business type: " + wrongType);
    }

    /** A levy far bigger than a company could pay takes the vault and nothing more, and the ledger follows it. */
    @Test
    void aLevyNeverTakesMoreThanAVaultHolds() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.setTraders(true, true);
        exchange.setPolicies(List.of((flow, type, cents) -> flow.company() ? -Exchange.BORROW_BASE_CENTS : 0));
        exchange.deposit(OWNER, 4000);
        exchange.step(true);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, "quarry", "Bottomless"));
        for (Person trader : TestCompanies.applicants(exchange)) {
            exchange.hire(OWNER, trader.id(), Staff.Role.WORKER);
        }
        boolean emptied = false;
        for (int step = 0; step < 60 * DAY; step++) {
            exchange.step(EconomySimulation.open(step));
            long vault = exchange.company(OWNER).map(PlayerCompany::vaultCents).orElse(0L);
            assertTrue(vault >= 0, "a vault went below 0: " + vault);
            emptied |= exchange.company(OWNER).isPresent() && vault == 0;
            assertEquals(0, exchange.ledgerMismatch(), "the ledger is off from the balances");
            assertFalse(EconomySimulation.companiesMismatch(exchange), "the ledger is off from the vaults or the wages");
        }
        assertTrue(emptied || exchange.company(OWNER).isEmpty(), "the levy should have emptied the vault");
        assertTrue(exchange.ledger().total(Ledger.Line.POLICY_LEVIES) > 0, "the levy should be on its own line");
    }
}
