package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.assertBooksBalance;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.calendarDays;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.earn;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.toTaxDay;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Corporate tax: 15% of what an owner takes out of their companies beyond what they put in, on tax day, into the Treasury. Capital
 * and money moved into a vault come back tax-free, a company that lost money leaves a loss the next one's profit makes up first, and
 * capital still locked in an open company can't shield profit taken from it.
 */
class CorporateTaxTest {
    private static final UUID OWNER = new UUID(11, 1);
    private static final long E = Money.CENTS_PER_EMERALD;
    private static final BusinessType QUARRY = BusinessType.byId("quarry");

    private static Exchange taxed() {
        Exchange exchange = TestCompanies.exchange(5);
        exchange.setTaxEnabled(true);
        exchange.step(true);
        exchange.deposit(OWNER, 10_000);
        return exchange;
    }

    private static long fee() {
        return QUARRY.feeCents();
    }

    @Test
    void capitalAndFundingComeBackTaxFree() {
        Exchange exchange = taxed();
        Account account = exchange.account(OWNER);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Honest Rock"));
        assertEquals(QUARRY.capitalCents() + fee(), account.companyBasis());
        assertEquals(100, exchange.fundCompany(OWNER, 100));
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        assertEquals(0, account.companyGains(), "getting your own money back isn't profit");
        assertEquals(fee(), account.companyBasis(), "the fee is a loss carried forward");
        toTaxDay(exchange);
        assertEquals(0, exchange.ledger().total(Ledger.Line.CORPORATE_TAX));
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void profitTakenIsTaxedOnTaxDayIntoTheTreasury() {
        Exchange exchange = taxed();
        Account account = exchange.account(OWNER);
        foundCompany(exchange, OWNER, QUARRY.id(), "Gravel Bros");
        earn(exchange, OWNER, 1000 * E);
        long taken = exchange.takeCompanyProfit(OWNER);
        assertEquals(1000 * E, taken);
        // The fee is a cost of doing business. The capital still locked in the vault shields nothing.
        assertEquals(1000 * E - fee(), account.companyGains());
        long owed = exchange.corporateTaxOwed(account);
        assertEquals(Treasury.taxOn(1000 * E - fee()), owed);

        long treasury = exchange.treasury().balance();
        long incomeTax = exchange.ledger().total(Ledger.Line.TAX);
        toTaxDay(exchange);
        long incomeTaxed = exchange.ledger().total(Ledger.Line.TAX) - incomeTax;
        assertEquals(owed, exchange.ledger().total(Ledger.Line.CORPORATE_TAX));
        assertEquals(owed, account.corporateTaxPaid());
        assertEquals(treasury + owed + incomeTaxed, exchange.treasury().balance());
        assertEquals(0, account.companyGains());
        assertEquals(0, exchange.corporateTaxOwed(account));
        assertTrue(account.takeNotices().stream().anyMatch(notice -> notice.key().equals("tax_paid")));
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void aLossCarriesToTheNextCompany() {
        Exchange exchange = taxed();
        Account account = exchange.account(OWNER);
        foundCompany(exchange, OWNER, QUARRY.id(), "Sinkhole");
        // Half the capital lost to a cave-in.
        PlayerCompany company = exchange.company(OWNER).orElseThrow();
        long lost = QUARRY.capitalCents() / 2;
        company.addToVault(-lost);
        exchange.ledger().add(Ledger.Line.COMPANY_LOSSES, lost);
        exchange.ledger().add(Ledger.Line.IN_COMPANIES, -lost);
        exchange.closeCompany(OWNER);
        assertEquals(lost + fee(), account.companyBasis());

        foundCompany(exchange, OWNER, QUARRY.id(), "Second Wind");
        earn(exchange, OWNER, lost + 2 * fee() + 500 * E);
        exchange.takeCompanyProfit(OWNER);
        assertEquals(500 * E, account.companyGains(), "only profit beyond the first company's loss is taxed");
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void closingAProfitableCompanyTaxesWhatTheCapitalEarned() {
        Exchange exchange = taxed();
        Account account = exchange.account(OWNER);
        foundCompany(exchange, OWNER, QUARRY.id(), "Late Bloomer");
        earn(exchange, OWNER, 300 * E);
        exchange.closeCompany(OWNER);
        assertEquals(300 * E - fee(), account.companyGains());
        assertEquals(0, account.companyBasis());
    }

    @Test
    void corporateTaxOwedIsHeldBackFromWithdrawals() {
        Exchange exchange = taxed();
        Account account = exchange.account(OWNER);
        foundCompany(exchange, OWNER, QUARRY.id(), "Quick Exit");
        earn(exchange, OWNER, 2000 * E);
        exchange.takeCompanyProfit(OWNER);
        long owed = exchange.corporateTaxOwed(account);
        exchange.withdraw(OWNER, 1_000_000);
        assertTrue(account.balance() >= owed, "the tax should have stayed behind");
        assertTrue(account.balance() < owed + E);
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
    }

    @Test
    void aCorporateTaxCutRebatesAThird() {
        Exchange exchange = taxed();
        exchange.setPolicies(List.of(Ministry.Measure.CORPORATE_TAX_CUT));
        Account account = exchange.account(OWNER);
        foundCompany(exchange, OWNER, QUARRY.id(), "Lobbyist Ltd");
        earn(exchange, OWNER, 1000 * E);
        exchange.takeCompanyProfit(OWNER);
        long owed = exchange.corporateTaxOwed(account);
        long grants = exchange.ledger().total(Ledger.Line.POLICY_GRANTS);
        toTaxDay(exchange);
        assertEquals(owed, exchange.ledger().total(Ledger.Line.CORPORATE_TAX));
        assertEquals(owed - owed / 3, account.corporateTaxPaid());
        assertEquals(owed / 3, exchange.ledger().total(Ledger.Line.POLICY_GRANTS) - grants);
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void savesKeepTheBooksAndOldOnesStartFromTheCapital() {
        Exchange exchange = taxed();
        Account account = exchange.account(OWNER);
        foundCompany(exchange, OWNER, QUARRY.id(), "Archive");
        earn(exchange, OWNER, 400 * E);
        exchange.takeCompanyProfit(OWNER);
        JsonObject json = Account.CODEC.encodeStart(JsonOps.INSTANCE, account).getOrThrow().getAsJsonObject();
        Account loaded = Account.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertEquals(account.companyBasis(), loaded.companyBasis());
        assertEquals(account.companyGains(), loaded.companyGains());
        assertEquals(account.corporateTaxPaid(), loaded.corporateTaxPaid());

        // A save from before corporate tax: the capital the owner paid for comes back tax-free when the company closes.
        JsonObject world = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        JsonObject saved = world.getAsJsonObject("accounts").getAsJsonObject(OWNER.toString());
        assertTrue(saved.has("company_basis") && saved.has("company_gains"));
        for (String field : List.of("company_basis", "company_gains", "corporate_tax_paid")) {
            saved.remove(field);
        }
        Exchange old = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, world).getOrThrow());
        assertTrue(old.account(OWNER).companyBasisUnset());
        assertEquals(Exchange.Result.OK, old.closeCompany(OWNER));
        assertEquals(0, old.account(OWNER).companyGains());
        assertEquals(0, old.ledgerMismatch());
    }

    /** Expanding a company from vault earnings must not trap the owner's founding fee or carried losses behind the new capital. */
    @Test
    void vaultFundedGrowthDoesNotTrapFoundingFeeOrCarriedLoss() {
        Exchange exchange = taxed();
        Account account = exchange.account(OWNER);
        foundCompany(exchange, OWNER, QUARRY.id(), "First Try");
        PlayerCompany first = exchange.company(OWNER).orElseThrow();
        long lost = QUARRY.capitalCents() / 2;
        first.addToVault(-lost);
        exchange.ledger().add(Ledger.Line.COMPANY_LOSSES, lost);
        exchange.ledger().add(Ledger.Line.IN_COMPANIES, -lost);
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        assertEquals(lost + fee(), account.companyBasis());

        foundCompany(exchange, OWNER, QUARRY.id(), "Growing Rock");
        // Earn enough to expand by 500 emeralds from vault earnings, plus extra profit to withdraw.
        earn(exchange, OWNER, 1_500 * E);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 500 * E));
        assertEquals(QUARRY.capitalCents() + 500 * E, exchange.company(OWNER).orElseThrow().capitalCents());

        long withdraw = lost + 2 * fee() + 400 * E;
        earn(exchange, OWNER, withdraw);
        long taken = exchange.takeCompanyProfit(OWNER);
        assertTrue(taken >= withdraw);
        assertEquals(taken - (lost + 2 * fee()), account.companyGains(),
                "carried loss and both founding fees remain deductible after vault-funded growth");
        assertEquals(QUARRY.capitalCents(), account.companyBasis(), "only the owner's starting capital stays locked");

        // Closing returns the remaining vault (starting capital + 500 E of locked earnings); the 500 E is taxed at close.
        long gainsBeforeClose = account.companyGains();
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        assertEquals(gainsBeforeClose + 500 * E, account.companyGains());
        assertEquals(0, account.companyBasis());
        assertEquals(0, exchange.ledgerMismatch());
    }

    /** A pre-corporate-tax save whose cover-up is exposed before any other company action must keep its initial capital basis. */
    @Test
    void preCorporateTaxSavePreservesBasisOnCoverUpExposure() {
        Exchange old = null;
        long coverUpsBefore = 0;
        long charged = 0;
        for (long seed = 1; seed < 60 && charged == 0; seed++) {
            Exchange exchange = TestCompanies.exchange(seed);
            exchange.setTaxEnabled(true);
            exchange.step(true);
            exchange.deposit(OWNER, 10_000);
            foundCompany(exchange, OWNER, QUARRY.id(), "Old Books");
            assertEquals(Exchange.Result.OK, exchange.forceScandal(OWNER));
            assertEquals(Exchange.Result.OK, exchange.answerScandal(OWNER, Scandal.COVER_UP));
            // Advance to payday so the cover-up is recorded on the owner's legacy.
            for (int i = 0; i < PlayerCompany.PAYDAY_INTERVAL * Market.STEPS_PER_DAY; i++) {
                exchange.step(i % Market.STEPS_PER_DAY < 12);
            }
            assertFalse(exchange.coverUps(OWNER).isEmpty());

            // Simulate a save from before corporate tax (no company_basis field).
            JsonObject world = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
            JsonObject saved = world.getAsJsonObject("accounts").getAsJsonObject(OWNER.toString());
            saved.remove("company_basis");
            saved.remove("company_gains");
            saved.remove("corporate_tax_paid");
            old = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, world).getOrThrow());
            assertTrue(old.account(OWNER).companyBasisUnset());

            // Empty the vault so exposure charges the owner's personal account via putIntoCompany.
            PlayerCompany company = old.company(OWNER).orElseThrow();
            long vault = company.vaultCents();
            company.payFromVault(vault);
            old.ledger().add(Ledger.Line.COMPANY_LOSSES, vault);
            old.ledger().add(Ledger.Line.IN_COMPANIES, -vault);

            // Run days until the cover-up is exposed (without an accountant, knowerMood is UNKNOWN at 50% over HIDDEN_DAYS).
            coverUpsBefore = old.ledger().total(Ledger.Line.COVER_UPS);
            for (int day = 0; day < Scandal.HIDDEN_DAYS + 5 && old.ledger().total(Ledger.Line.COVER_UPS) == coverUpsBefore; day++) {
                for (int hour = 0; hour < Market.STEPS_PER_DAY; hour++) {
                    old.step(hour < 12);
                }
            }
            charged = old.ledger().total(Ledger.Line.COVER_UPS) - coverUpsBefore;
        }
        assertTrue(charged > 0, "cover-up must expose and charge the owner's account");
        assertEquals(QUARRY.capitalCents() + charged, old.account(OWNER).companyBasis(),
                "initial capital basis must be initialized before adding cover-up charge");
        assertEquals(0, old.ledgerMismatch());
    }

    @Test
    void founderSalesAtParReleaseProportionalBasisWithoutEarlyTax() {
        UUID buyer = new UUID(11, 2);

        // Scenario A: two par tranches and closure.
        Exchange twoTranches = taxed();
        twoTranches.deposit(buyer, 10_000);
        assertEquals(Exchange.Result.OK, foundCompany(twoTranches, OWNER, QUARRY.id(), "Par Quarry"));
        calendarDays(twoTranches, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, twoTranches.goPublic(OWNER, "PARQ", 0, 0));

        PlayerCompany company = twoTranches.company(OWNER).orElseThrow();
        assertEquals(QUARRY.capitalCents(), company.vaultCents());
        long par = Math.round(company.bookPerShare());
        Account ownerAcc = twoTranches.account(OWNER);
        long initialBasis = ownerAcc.companyBasis();

        // Tranche 1: 60 shares at par (more than founding + listing fees, so before the fix it taxed principal as gain).
        assertEquals(Exchange.Result.OK, twoTranches.placeBookOrder(buyer, "PARQ", true, 60, par));
        long basisBefore1 = ownerAcc.companyBasis();
        assertEquals(Exchange.Result.OK, twoTranches.sell(OWNER, "PARQ", 60));
        long fee1 = Pricing.bookFee(60 * par);
        long net1 = 60 * par - fee1;
        assertEquals(0, ownerAcc.companyGains(), "selling founder shares at par must incur no corporate tax gain");
        assertEquals(basisBefore1 - net1, ownerAcc.companyBasis(), "first par tranche reduces basis by net proceeds");

        // Tranche 2: 40 shares at par.
        assertEquals(Exchange.Result.OK, twoTranches.placeBookOrder(buyer, "PARQ", true, 40, par));
        long basisBefore2 = ownerAcc.companyBasis();
        assertEquals(Exchange.Result.OK, twoTranches.sell(OWNER, "PARQ", 40));
        long fee2 = Pricing.bookFee(40 * par);
        long net2 = 40 * par - fee2;
        assertEquals(0, ownerAcc.companyGains(), "second par tranche incurs no corporate tax gain");
        assertEquals(basisBefore2 - net2, ownerAcc.companyBasis(), "second par tranche reduces basis by net proceeds");

        long returnedAtClose = Companies.ownersPart(company, company.vaultCents());
        assertEquals(Exchange.Result.OK, twoTranches.closeCompany(OWNER));
        assertEquals(0, ownerAcc.companyGains(), "closing after par founder sales realizes zero gain");
        assertEquals(initialBasis - net1 - net2 - returnedAtClose, ownerAcc.companyBasis(),
                "only unrecovered founding, listing, and brokerage fees remain in basis");
        assertBooksBalance(twoTranches, "after two founder par tranches and close");

        // Scenario B: par founder sale after a primary public issue.
        Exchange afterPrimary = taxed();
        afterPrimary.deposit(buyer, 10_000);
        assertEquals(Exchange.Result.OK, foundCompany(afterPrimary, OWNER, QUARRY.id(), "Primary First"));
        calendarDays(afterPrimary, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, afterPrimary.goPublic(OWNER, "PRIM", 0, 0));
        assertEquals(Exchange.Result.OK, afterPrimary.buy(buyer, "PRIM", 50));

        PlayerCompany primaryCo = afterPrimary.company(OWNER).orElseThrow();
        long primaryPar = Math.round(primaryCo.bookPerShare());
        Account primaryOwner = afterPrimary.account(OWNER);
        long primaryBasisBefore = primaryOwner.companyBasis();
        assertEquals(Exchange.Result.OK, afterPrimary.placeBookOrder(buyer, "PRIM", true, 60, primaryPar));
        assertEquals(Exchange.Result.OK, afterPrimary.sell(OWNER, "PRIM", 60));
        long primaryNet = 60 * primaryPar - Pricing.bookFee(60 * primaryPar);
        assertEquals(0, primaryOwner.companyGains(), "par founder sale after primary issue incurs no corporate tax gain");
        assertEquals(primaryBasisBefore - primaryNet, primaryOwner.companyBasis());
        assertBooksBalance(afterPrimary, "after founder par sale following primary issue");

        // Scenario C: above-par founder sale taxes only profit beyond proportional basis.
        Exchange abovePar = taxed();
        abovePar.deposit(buyer, 10_000);
        assertEquals(Exchange.Result.OK, foundCompany(abovePar, OWNER, QUARRY.id(), "Premium Float"));
        calendarDays(abovePar, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, abovePar.goPublic(OWNER, "ABOV", 0, 0));
        // Withdraw the free fee basis first so remaining companyBasis equals starting capital.
        PlayerCompany aboveCo = abovePar.company(OWNER).orElseThrow();
        long freeFees = fee() + Listings.listingFee(aboveCo);
        earn(abovePar, OWNER, freeFees);
        assertEquals(freeFees, abovePar.takeCompanyProfit(OWNER));
        Account aboveOwner = abovePar.account(OWNER);
        assertEquals(QUARRY.capitalCents(), aboveOwner.companyBasis());
        assertEquals(0, aboveOwner.companyGains());

        long founderStart = aboveCo.listing().orElseThrow().founderShares();
        assertEquals(Exchange.Result.OK, abovePar.placeBookOrder(buyer, "ABOV", true, 20, 15 * E));
        assertEquals(Exchange.Result.OK, abovePar.sell(OWNER, "ABOV", 20));
        long aboveNet = 20 * 15 * E - Pricing.bookFee(20 * 15 * E);
        long remainingLocked = Money.share(aboveCo.bookCents(), founderStart - 20, founderStart);
        long releasedBasis = QUARRY.capitalCents() - Math.min(QUARRY.capitalCents(), remainingLocked);
        assertEquals(aboveNet - releasedBasis, aboveOwner.companyGains(),
                "above-par sale taxes only proceeds beyond proportional basis");
        assertEquals(Math.min(QUARRY.capitalCents(), remainingLocked), aboveOwner.companyBasis());
        assertBooksBalance(abovePar, "after above-par founder sale");
    }
}
