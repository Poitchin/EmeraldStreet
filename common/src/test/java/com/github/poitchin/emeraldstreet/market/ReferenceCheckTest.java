package com.github.poitchin.emeraldstreet.market;

import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests for paid reference checks: ledger parity, policy flow, listing cost, persistence, accuracy, and lang safety. */
class ReferenceCheckTest {
    private static Exchange exchangeWithFunds(UUID owner) {
        Exchange exchange = TestCompanies.exchange(11L);
        exchange.deposit(owner, 500_000);
        return exchange;
    }

    @Test
    void checkingApplicantChargesVaultUpdatesLedgerPolicyAndPacket() {
        UUID owner = new UUID(43, 1);
        Exchange exchange = exchangeWithFunds(owner);
        List<Long> policyLosses = new ArrayList<>();
        exchange.setPolicies(List.of((flow, type, cents) -> {
            if (flow == Policy.Flow.COMPANY_LOSSES) {
                policyLosses.add(cents);
            }
            return 0;
        }));
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Granite Co", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        Person candidate = TestCompanies.applicants(exchange).getFirst();
        long fee = PlayerCompany.referenceFeeCents(BusinessType.byId("quarry"));
        assertEquals(PlayerCompany.REFERENCE_DAYS * BusinessType.byId("quarry").wageCents(), fee);
        long vaultBefore = company.vaultCents();

        assertTrue(exchange.reference(owner, candidate.id()).isEmpty());
        assertEquals(Exchange.Result.OK, exchange.checkReference(owner, candidate.id()));
        assertEquals(vaultBefore - fee, company.vaultCents());
        assertEquals(fee, exchange.ledger().total(Ledger.Line.REFERENCE_FEES));
        assertEquals(List.of(fee), policyLosses);
        assertEquals(0, exchange.ledgerMismatch());
        assertEquals(0, exchange.wagesMismatch());

        Staff.Reference ref = exchange.reference(owner, candidate.id()).orElseThrow();
        assertTrue(ref.temperamentTell() >= 0 && ref.temperamentTell() < Staff.REFERENCE_TELLS);
        assertTrue(ref.valueTier() >= 0 && ref.valueTier() < Staff.REFERENCE_VALUE_TIERS);
        assertTrue(ref.loyaltyNote() >= 0 && ref.loyaltyNote() < Staff.REFERENCE_LOYALTY_NOTES);

        // Checking the same candidate a second time is refused and charges nothing.
        assertEquals(Exchange.Result.ALREADY_CHECKED, exchange.checkReference(owner, candidate.id()));
        assertEquals(vaultBefore - fee, company.vaultCents());

        // Packet includes the ReferenceView only for the checked candidate.
        TerminalCompany packet = TerminalCompany.of(exchange, company, owner);
        assertEquals(fee, packet.referenceFee());
        TerminalCompany.PersonView checked = packet.candidates().stream()
                .filter(p -> p.id().equals(exchange.shownId(candidate.id()).toString())).findFirst().orElseThrow();
        assertTrue(checked.reference().checked());
        assertEquals(ref.temperamentTell(), checked.reference().temperamentTell());
        assertEquals(ref.valueTier(), checked.reference().valueTier());
        assertEquals(ref.loyaltyNote(), checked.reference().loyaltyNote());

        TerminalCompany.PersonView unchecked = packet.candidates().stream()
                .filter(p -> !p.id().equals(exchange.shownId(candidate.id()).toString())).findFirst().orElseThrow();
        assertFalse(unchecked.reference().checked());
    }

    @Test
    void rivalEmployeesCanBeCheckedAndOwnStaffCannot() {
        UUID ownerA = new UUID(43, 2);
        UUID ownerB = new UUID(43, 3);
        Exchange exchange = TestCompanies.exchange(12L);
        exchange.deposit(ownerA, 500_000);
        exchange.deposit(ownerB, 500_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ownerA, "quarry", "Alpha Rock", false));
        assertEquals(Exchange.Result.OK, exchange.foundCompany(ownerB, "quarry", "Beta Stone", false));

        Person hiredByB = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Exchange.Result.OK, exchange.hire(ownerB, hiredByB.id(), Staff.Role.WORKER));

        // B cannot check its own employee; A can check B's employee on the Rivals tab.
        assertEquals(Exchange.Result.NO_SUCH_PERSON, exchange.checkReference(ownerB, hiredByB.id()));
        assertEquals(Exchange.Result.OK, exchange.checkReference(ownerA, hiredByB.id()));
        assertTrue(exchange.reference(ownerA, hiredByB.id()).isPresent());
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void referenceCheckRespectsVaultFloorAndUpdatesListingCost() {
        UUID owner = new UUID(43, 4);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Listed Quarry", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        // Run enough days to allow going public.
        for (int i = 0; i < Listing.MIN_DAYS * Market.STEPS_PER_DAY; i++) {
            exchange.step(true);
        }
        assertEquals(Exchange.Result.OK, exchange.goPublic(owner, "LQR", 0, 10));
        UUID buyer = new UUID(43, 5);
        exchange.deposit(buyer, 50_000);
        assertEquals(Exchange.Result.OK, exchange.buy(buyer, "LQR", 5));
        Listing before = company.listing().orElseThrow();
        double unpaidBefore = before.unpaidGain();
        double bookBefore = company.bookPerShare();

        Person candidate = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Exchange.Result.OK, exchange.checkReference(owner, candidate.id()));
        assertTrue(company.bookPerShare() < bookBefore, "paying reference fee from vault lowers book per share");
        assertTrue(company.listing().orElseThrow().unpaidGain() < unpaidBefore,
                "reference fee updates listing cost so carry isn't charged to earn it back");
        assertEquals(0, exchange.ledgerMismatch());

        // Drain vault below fee by closing and founding a fresh company with a huge wage due or low vault.
        UUID poor = new UUID(43, 6);
        exchange.deposit(poor, 500_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(poor, "farmers_coop", "Tiny Farm", false));
        PlayerCompany poorCompany = exchange.company(poor).orElseThrow();
        poorCompany.payFromVault(poorCompany.vaultCents());
        assertEquals(Exchange.Result.VAULT_TOO_LOW, exchange.checkReference(poor, TestCompanies.applicants(exchange).getFirst().id()));
    }

    @Test
    void checkedReferencesSurviveSaveLoadRoundtrip() {
        UUID owner = new UUID(43, 7);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Saved Co", false));
        Person candidate = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Exchange.Result.OK, exchange.checkReference(owner, candidate.id()));
        Staff.Reference before = exchange.reference(owner, candidate.id()).orElseThrow();

        JsonElement saved = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = Exchange.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
        assertEquals(0, loaded.ledgerMismatch());
        assertEquals(before, loaded.reference(owner, candidate.id()).orElseThrow());
        assertEquals(Exchange.Result.ALREADY_CHECKED, loaded.checkReference(owner, candidate.id()));
    }

    @Test
    void referenceTellsAreDeterministicAndHighlyAccurate() {
        BusinessType quarry = BusinessType.byId("quarry");
        int total = 400;
        int honest = 0;
        for (int i = 0; i < total; i++) {
            UUID id = new UUID(500L + i, 900L + i * 17L);
            Temperament t = Temperament.values()[i % Temperament.values().length];
            Person person = Person.drawn(id, "Ref " + i, t, null);
            Staff.Reference ref = Staff.reference(person, quarry, 12345L);
            assertEquals(ref, Staff.reference(person, quarry, 12345L));
            if (ref.temperamentTell() / Staff.REFERENCE_TELLS_PER_TEMPERAMENT == t.ordinal()) {
                honest++;
            }
        }
        double rate = (double) honest / total;
        assertTrue(rate > 0.88 && rate <= 1.0, "expected ~95% honest temperament tells, got " + rate);
    }

    @Test
    void referenceCheckRespectsReceivershipFormerStaffAndStaysVisibleAfterHiring() {
        UUID owner = new UUID(43, 8);
        Exchange exchange = exchangeWithFunds(owner);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, "quarry", "Ref Guard Co", false));
        PlayerCompany company = exchange.company(owner).orElseThrow();
        Person first = TestCompanies.applicants(exchange).get(0);
        Person second = TestCompanies.applicants(exchange).get(1);

        // Checking a candidate and hiring them keeps the paid reference report visible on Staff.
        assertEquals(Exchange.Result.OK, exchange.checkReference(owner, first.id()));
        Staff.Reference ref = exchange.reference(owner, first.id()).orElseThrow();
        assertEquals(Exchange.Result.OK, exchange.hire(owner, first.id(), Staff.Role.WORKER));
        TerminalCompany packet = TerminalCompany.of(exchange, company, owner);
        TerminalCompany.PersonView hiredView = packet.staff().stream()
                .filter(p -> p.id().equals(exchange.shownId(first.id()).toString())).findFirst().orElseThrow();
        assertTrue(hiredView.reference().checked());
        assertEquals(ref.temperamentTell(), hiredView.reference().temperamentTell());
        assertEquals(ref.loyaltyNote(), hiredView.reference().loyaltyNote());

        // A fired employee under RETURN_DAYS lockout cannot be reference-checked.
        assertEquals(Exchange.Result.OK, exchange.fire(owner, first.id()));
        assertEquals(Exchange.Result.WONT_RETURN, exchange.checkReference(owner, first.id()));

        // A listed company in Receivership cannot spend vault cash on reference checks.
        for (int i = 0; i < Listing.MIN_DAYS * Market.STEPS_PER_DAY; i++) {
            exchange.step(true);
        }
        assertEquals(Exchange.Result.OK, exchange.goPublic(owner, "RGC", 0, 10));
        company.setListing(company.listing().orElseThrow().withOffline(Listing.RECEIVERSHIP_DAYS, true));
        assertEquals(Exchange.Result.IN_RECEIVERSHIP, exchange.checkReference(owner, second.id()));

        // A non-greedy Stoic never gets "Keeps one eye on the door" (loyaltyNote == 3).
        BusinessType quarry = BusinessType.byId("quarry");
        for (int i = 0; i < 200; i++) {
            Person stoic = Person.drawn(new UUID(300L, i), "Stoic " + i, Temperament.STOIC, null);
            if (stoic.greed() < 0.65 && stoic.loyalty() < 0.35) {
                assertEquals(0, Staff.reference(stoic, quarry, 1L).loyaltyNote());
            }
        }
    }

    @Test
    void referenceLangLinesExistAndContainNoDigits() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (int i = 0; i < Staff.REFERENCE_TELLS; i++) {
            String key = "emeraldstreet.staff.ref_tell." + i;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (int i = 0; i < Staff.REFERENCE_VALUE_TIERS; i++) {
            String key = "emeraldstreet.staff.ref_value." + i;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (int i = 0; i < Staff.REFERENCE_LOYALTY_NOTES; i++) {
            String key = "emeraldstreet.staff.ref_loyalty." + i;
            assertTrue(lang.has(key), key);
            assertFalse(lang.get(key).getAsString().matches(".*\\d.*"), key);
        }
        for (String key : List.of("company.check_ref", "company.check_ref_short",
                "help.check_reference", "status.reference_checked", "status.already_checked")) {
            assertTrue(lang.has("emeraldstreet." + key), key);
        }
    }
}
