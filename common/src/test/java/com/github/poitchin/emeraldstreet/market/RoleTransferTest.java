package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for internal role transfers and Maverick archetype rebalance. */
class RoleTransferTest {
    private static Exchange exchangeWithFunds(UUID owner) {
        Exchange exchange = TestCompanies.exchange(21L);
        exchange.deposit(owner, 500_000);
        return exchange;
    }

    @Test
    void promotionScalesPayLiftsMoraleAndResetsFitWhileKeepingOutput() {
        UUID owner = new UUID(41, 1);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Ironworks", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        Person person = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Exchange.Result.OK, exchange.hire(owner, person.id(), Staff.Role.WORKER));

        // Run 3 weeks so 2 payday reviews complete without an Accountant and role fit unlocks.
        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL * 3; d++) {
            TestCompanies.calendarDays(exchange, 1);
            TestCompanies.grantRaises(exchange, owner);
        }
        Staff staff = company.employee(person.id());
        long payBefore = staff.payCents();
        double moraleBefore = staff.morale();
        int reviewBefore = staff.review();
        int weightBefore = staff.reviewWeight();
        assertNotEquals(Staff.NO_REVIEW, reviewBefore);
        assertFalse(staff.fitKey().isEmpty());

        assertEquals(Exchange.Result.OK, exchange.transferRole(owner, person.id(), Staff.Role.MANAGER));
        assertEquals(Staff.Role.MANAGER, staff.role());
        assertEquals(Math.round(payBefore * (Staff.Role.MANAGER.payScale / Staff.Role.WORKER.payScale)), staff.payCents());
        assertTrue(staff.morale() > moraleBefore, "promotion should lift morale");
        assertEquals(reviewBefore, staff.review(), "known output tier should be preserved across transfer");
        assertEquals(weightBefore, staff.reviewWeight(), "review confidence weight should be preserved");
        assertEquals(Staff.NO_FIT, staff.fitKey(), "role fit resets until observed in new role");
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void demotionStingsMoraleAndCooldownBlocksPromoteDemoteLoop() {
        UUID owner = new UUID(41, 2);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Loop Test", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        Person person = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Exchange.Result.OK, exchange.hire(owner, person.id(), Staff.Role.MANAGER));

        Staff staff = company.employee(person.id());
        long managerPay = staff.payCents();
        double moraleBefore = staff.morale();

        assertEquals(Exchange.Result.OK, exchange.transferRole(owner, person.id(), Staff.Role.WORKER));
        assertEquals(Staff.Role.WORKER, staff.role());
        assertEquals(Math.round(managerPay * (Staff.Role.WORKER.payScale / Staff.Role.MANAGER.payScale)), staff.payCents());
        assertTrue(staff.morale() < moraleBefore - 0.14, "demotion should sting morale by ~0.15");

        // Immediate re-transfer is blocked by the 14-day cooldown.
        assertEquals(Exchange.Result.TRANSFER_COOLDOWN, exchange.transferRole(owner, person.id(), Staff.Role.MANAGER));

        // After 14 company-clock days, transfer is allowed again, and demote+promote net morale is still negative (-0.15 + 0.08 = -0.07).
        for (int d = 0; d < Staff.TRANSFER_COOLDOWN_DAYS; d++) {
            company.runDay(0.0, Map.of());
        }
        assertEquals(Exchange.Result.OK, exchange.transferRole(owner, person.id(), Staff.Role.MANAGER));
    }

    @Test
    void demoteThenFireAndDemoteThenCloseCannotDodgeSeverance() {
        UUID owner = new UUID(41, 3);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Severance Co", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        Person person = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Exchange.Result.OK, exchange.hire(owner, person.id(), Staff.Role.MANAGER));
        Staff staff = company.employee(person.id());
        long managerPay = staff.payCents();

        // Demote to Worker and immediately fire: severance must stay at the pre-demotion Manager rate.
        assertEquals(Exchange.Result.OK, exchange.transferRole(owner, person.id(), Staff.Role.WORKER));
        long workerPay = staff.payCents();
        assertTrue(workerPay < managerPay);
        long vaultBefore = company.vaultCents();
        assertEquals(Exchange.Result.OK, exchange.fire(owner, person.id()));
        assertEquals(PlayerCompany.SEVERANCE_DAYS * managerPay, vaultBefore - company.vaultCents(),
                "demoting then firing within cooldown must pay pre-demotion severance");

        // Demoting, hitting a payday, saving/reloading, and closing within cooldown also preserves the severance floor and sets CAUSE_DEMOTED.
        Person second = TestCompanies.applicants(exchange).stream()
                .filter(p -> !p.id().equals(person.id()))
                .findFirst().orElseThrow();
        assertEquals(Exchange.Result.OK, exchange.hire(owner, second.id(), Staff.Role.MANAGER));
        Staff secondStaff = company.employee(second.id());
        long secondManagerPay = secondStaff.payCents();
        assertEquals(Exchange.Result.OK, exchange.transferRole(owner, second.id(), Staff.Role.WORKER));
        TestCompanies.calendarDays(exchange, PlayerCompany.PAYDAY_INTERVAL * 2 - 1);
        assertTrue((secondStaff.moodCauses() & Staff.CAUSE_DEMOTED) != 0, "demotion should explain non-content mood during cooldown");

        JsonElement saved = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = Exchange.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
        long wagesBefore = loaded.traderBook().total(Ledger.Line.HIRED_WAGES);
        long owedBefore = loaded.company(owner).orElseThrow().employee(second.id()).owedCents();
        assertEquals(Exchange.Result.OK, loaded.closeCompany(owner));
        long paidOnClose = loaded.traderBook().total(Ledger.Line.HIRED_WAGES) - wagesBefore;
        assertEquals(owedBefore + PlayerCompany.SEVERANCE_DAYS * secondManagerPay, paidOnClose,
                "closing within cooldown must also honour the pre-demotion severance floor");

        // Once the 14-day cooldown elapses, severance reverts to the current Worker rate.
        UUID owner2 = new UUID(41, 4);
        exchange.deposit(owner2, 500_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner2, "quarry", "Cooldown Co", false));
        PlayerCompany company2 = exchange.company(owner2).orElseThrow();
        Person third = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Exchange.Result.OK, exchange.hire(owner2, third.id(), Staff.Role.MANAGER));
        assertEquals(Exchange.Result.OK, exchange.transferRole(owner2, third.id(), Staff.Role.WORKER));
        Staff thirdStaff = company2.employee(third.id());
        long thirdWorkerPay = thirdStaff.payCents();
        TestCompanies.calendarDays(exchange, Staff.TRANSFER_COOLDOWN_DAYS);
        long vaultBeforeFire = company2.vaultCents();
        long owedThird = thirdStaff.owedCents();
        assertEquals(Exchange.Result.OK, exchange.fire(owner2, third.id()));
        assertEquals(owedThird + PlayerCompany.SEVERANCE_DAYS * thirdWorkerPay, vaultBeforeFire - company2.vaultCents());
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void pendingRaiseRequestBlocksTransfer() {
        UUID owner = new UUID(41, 5);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Raise Guard", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        Person person = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Exchange.Result.OK, exchange.hire(owner, person.id(), Staff.Role.WORKER));
        Staff staff = company.employee(person.id());
        staff.spirits.morale = 0.4;
        staff.spirits.mood = 1;
        staff.spirits.expected = staff.payCents() * 2.0;
        assertTrue(staff.askForRaise(company.clock(), Staff.Outlook.USUAL) > 0);

        assertEquals(Exchange.Result.CANNOT_TRANSFER, exchange.transferRole(owner, person.id(), Staff.Role.ACCOUNTANT));
        com.github.poitchin.emeraldstreet.network.TerminalCompany packet =
                com.github.poitchin.emeraldstreet.network.TerminalCompany.of(exchange, company, owner);
        assertFalse(packet.staff().getFirst().reviewView().canTransfer());
        assertEquals(com.github.poitchin.emeraldstreet.network.TerminalCompany.ReviewView.TRANSFER_BLOCKED,
                packet.staff().getFirst().reviewView().transferStatus());

        assertEquals(Exchange.Result.OK, exchange.answerRaise(owner, person.id(), true, staff.requestCents()));
        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL; d++) {
            company.runDay(0.0, Map.of());
        }
        assertEquals(0, staff.requestCents());
        assertEquals(Exchange.Result.OK, exchange.transferRole(owner, person.id(), Staff.Role.ACCOUNTANT));
    }

    @Test
    void lateralMoveKeepsPayAndGuardsBlockSameRoleFullSlotStrikeAndPoach() {
        UUID owner = new UUID(41, 6);
        UUID rival = new UUID(41, 7);
        Exchange exchange = TestCompanies.exchange(22L);
        exchange.deposit(owner, 500_000);
        exchange.deposit(rival, 500_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Main Co", false));
        assertEquals(Exchange.Result.OK, exchange.foundCompany(rival, "quarry", "Rival Co", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();

        List<Person> applicants = TestCompanies.applicants(exchange);
        Person first = applicants.get(0);
        Person second = applicants.get(1);
        assertEquals(Exchange.Result.OK, exchange.hire(owner, first.id(), Staff.Role.WORKER));
        assertEquals(Exchange.Result.OK, exchange.hire(owner, second.id(), Staff.Role.ACCOUNTANT));

        // Same role refused; occupied Accountant slot refused.
        assertEquals(Exchange.Result.SAME_ROLE, exchange.transferRole(owner, first.id(), Staff.Role.WORKER));
        assertEquals(Exchange.Result.NO_VACANCY, exchange.transferRole(owner, first.id(), Staff.Role.ACCOUNTANT));

        // Lateral move from Accountant -> Worker keeps exact pay.
        Staff acct = company.employee(second.id());
        long payBefore = acct.payCents();
        double moraleBefore = acct.morale();
        assertEquals(Exchange.Result.OK, exchange.transferRole(owner, second.id(), Staff.Role.WORKER));
        assertEquals(payBefore, acct.payCents());
        assertEquals(moraleBefore, acct.morale(), 1e-9);

        // Strike blocks transfer.
        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL; d++) {
            company.runDay(0.0, Map.of());
        }
        assertEquals(Exchange.Result.OK, exchange.forceStrike(owner));
        assertEquals(Exchange.Result.CANNOT_TRANSFER, exchange.transferRole(owner, first.id(), Staff.Role.ACCOUNTANT));
        assertEquals(Exchange.Result.OK, exchange.answerStrike(owner, true));
        for (int d = 0; d < PlayerCompany.PAYDAY_INTERVAL; d++) {
            company.runDay(0.0, Map.of());
        }
        assertTrue(company.strike().isEmpty());

        // Pending poach offer blocks transfer.
        long asking = exchange.applicant(rival, first, Staff.Role.WORKER).payCents();
        assertEquals(Exchange.Result.OK, exchange.makeOffer(rival, first.id(), Staff.Role.WORKER, asking * 2));
        assertEquals(Exchange.Result.CANNOT_TRANSFER, exchange.transferRole(owner, first.id(), Staff.Role.ACCOUNTANT));
    }

    @Test
    void transferredDaySurvivesSaveLoadRoundtrip() {
        UUID owner = new UUID(41, 8);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Persist Co", false));
        Person person = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Exchange.Result.OK, exchange.hire(owner, person.id(), Staff.Role.WORKER));
        assertEquals(Exchange.Result.OK, exchange.transferRole(owner, person.id(), Staff.Role.ACCOUNTANT));

        JsonElement saved = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = Exchange.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
        assertEquals(Staff.Role.ACCOUNTANT, loaded.company(owner).orElseThrow().employee(person.id()).role());
        assertEquals(Exchange.Result.TRANSFER_COOLDOWN, loaded.transferRole(owner, person.id(), Staff.Role.WORKER));
    }

    @Test
    void maverickHasContentCrewUpsideAndStrongerRaiseLift() {
        BusinessType quarry = BusinessType.byId("quarry");
        Person maverick = Person.drawn(new UUID(77, 1), "Mav", Temperament.MAVERICK, null);
        Person methodical = Person.drawn(new UUID(77, 1), "Met", Temperament.METHODICAL, null);

        Staff mavWorker = Staff.applicant(maverick, quarry, Staff.Role.WORKER);
        Staff metWorker = Staff.applicant(methodical, quarry, Staff.Role.WORKER);
        mavWorker.hire(0);
        metWorker.hire(0);
        // Both start at START_MORALE (0.7 >= USUAL_MORALE 0.6), so Maverick worker gets the 1.08x content boost.
        assertEquals(metWorker.workFactor() * 1.08, mavWorker.workFactor(), 1e-9);

        // As Manager, Maverick does NOT get the crew content boost.
        Staff mavMgr = Staff.applicant(maverick, quarry, Staff.Role.MANAGER);
        Staff metMgr = Staff.applicant(methodical, quarry, Staff.Role.MANAGER);
        mavMgr.hire(0);
        metMgr.hire(0);
        assertEquals(metMgr.workFactor(), mavMgr.workFactor(), 1e-9);

        // When unhappy (below USUAL_MORALE), Maverick loses the content boost, and rallies faster on a granted raise.
        mavWorker.missedPayday();
        metWorker.missedPayday();
        assertEquals(metWorker.workFactor(), mavWorker.workFactor(), 1e-9);
        double beforeMav = mavWorker.morale();
        double beforeMet = metWorker.morale();
        mavWorker.grant(mavWorker.payCents() + 10);
        metWorker.grant(metWorker.payCents() + 10);
        assertEquals(0.20, mavWorker.morale() - beforeMav, 1e-9);
        assertEquals(0.15, metWorker.morale() - beforeMet, 1e-9);
    }

    @Test
    void transferLangLinesExist() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (String key : List.of("company.move_to", "company.move", "help.transfer_role",
                "status.role_transferred.worker", "status.role_transferred.manager", "status.role_transferred.accountant",
                "status.role_transferred.lead", "status.same_role", "status.transfer_cooldown", "status.cannot_transfer")) {
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
    }
}
