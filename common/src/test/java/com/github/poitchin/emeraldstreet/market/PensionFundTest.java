package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.calendarDays;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.earn;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.goPublic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Ministry Pension Fund ({@link PensionFund}): Treasury-backed secondary liquidity and modest par co-investment for
 * proven listed player companies, with strict anti-extraction and ledger invariants.
 */
class PensionFundTest {
    private static final UUID OWNER = new UUID(51, 1);
    private static final UUID BUYER = new UUID(51, 2);
    private static final UUID OWNER2 = new UUID(51, 3);
    private static final long E = Money.CENTS_PER_EMERALD;
    private static final BusinessType COOP = BusinessType.byId("farmers_coop");
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    private static final String TICKER = "FARM";

    /** A staffed, profitable listed co-op with the Pension Fund enabled and a full month of earnings behind it. */
    private static Exchange listedHealthyCoop(long seed, int premium, int carry) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setPensionFundEnabled(true);
        exchange.deposit(OWNER, 10_000);
        exchange.deposit(BUYER, 10_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, COOP.id(), "Green Acres"));
        for (Person applicant : TestCompanies.applicants(exchange)) {
            if (exchange.hire(OWNER, applicant.id(), Staff.Role.WORKER) != Exchange.Result.OK) {
                break;
            }
        }
        calendarDays(exchange, Listing.MIN_DAYS + 7);
        TestCompanies.grantRaises(exchange, OWNER);
        // Ensure positive last-week net even on unlucky seeds.
        PlayerCompany company = exchange.company(OWNER).orElseThrow();
        if (company.lastWeekEarnedCents() <= company.lastWeekPaidCents()) {
            earn(exchange, OWNER, 200 * E);
            calendarDays(exchange, PlayerCompany.PAYDAY_INTERVAL);
        }
        assertEquals(Exchange.Result.OK, exchange.goPublic(OWNER, TICKER, premium, carry, 25));
        TestCompanies.assertBooksBalance(exchange, "after listing");
        return exchange;
    }

    @Test
    void primaryCoInvestmentWaitsForHumansAndShrinksWithHumanFloat() {
        Exchange exchange = listedHealthyCoop(11, 0, 20);
        PlayerCompany company = exchange.company(OWNER).orElseThrow();
        long initialTreasury = exchange.treasury().balance();
        long initialThermostat = exchange.ledger().thermostatNet();

        // During the 7-day humans-first window, Fund does not buy primary shares.
        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS - 1);
        assertEquals(0, exchange.pensionFund().shares(TICKER), "no primary co-investment before humans-first window ends");

        // After the humans-first window, Fund subscribes at 1.00x par up to ~20% of total shares.
        calendarDays(exchange, 2);
        long fundShares = exchange.pensionFund().shares(TICKER);
        assertTrue(fundShares > 0, "Fund should co-invest after humans-first window");
        Listing listing = company.listing().orElseThrow();
        assertEquals(fundShares, listing.publicShares());
        assertTrue(fundShares <= Math.floor(PensionFund.MAX_FLOAT_SHARE * listing.totalShares()) + 1,
                "Fund respects 20% float cap");
        assertEquals(0, listing.primaryCreditCents(), "Fund money never grants fee-free growth credit");
        assertTrue(exchange.treasury().balance() < initialTreasury, "paid from real Treasury balance");
        assertEquals(initialTreasury - exchange.treasury().balance(),
                exchange.ledger().total(Ledger.Line.PENSION_INVESTED) - exchange.ledger().total(Ledger.Line.PENSION_RETURNED));
        // Thermostat net excludes PensionFund transfers (only company earnings/wages moved it).
        assertEquals(exchange.ledger().netCreated() + exchange.ledger().total(Ledger.Line.LUXURIES)
                        - exchange.ledger().total(Ledger.Line.PENSION_INVESTED) + exchange.ledger().total(Ledger.Line.PENSION_RETURNED),
                exchange.ledger().thermostatNet());
        assertTrue(exchange.ledger().thermostatNet() != initialThermostat || exchange.ledger().total(Ledger.Line.COMPANY_EARNINGS) == 0);
        TestCompanies.assertBooksBalance(exchange, "after primary co-investment");

        // Now test a second world where a human buys > 20% during the humans-first window: Fund buys 0 primary.
        Exchange humanFirst = listedHealthyCoop(11, 0, 20);
        long founderShares = humanFirst.company(OWNER).orElseThrow().listing().orElseThrow().founderShares();
        long humanQty = Math.max(1, founderShares / 3); // 25% of total after issue
        assertEquals(Exchange.Result.OK, humanFirst.buy(BUYER, TICKER, humanQty));
        calendarDays(humanFirst, (int) PensionFund.HUMANS_FIRST_DAYS + 3);
        assertEquals(0, humanFirst.pensionFund().shares(TICKER), "Fund steps aside when human float >= 20%");
        TestCompanies.assertBooksBalance(humanFirst, "after human-first IPO");
    }

    @Test
    void fundNeverPaysCarryAndNeverBuysAbovePar() {
        Exchange exchange = listedHealthyCoop(19, 10, 20); // 10% premium -> Fund must NOT subscribe primary
        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS + 5);
        assertEquals(0, exchange.pensionFund().shares(TICKER), "Fund never buys primary at a premium");

        // Lower premium to 0 -> humans-first window restarts from today, then Fund subscribes; carry stays 0 because humanPublic == 0.
        assertEquals(Exchange.Result.OK, exchange.setIssuePremium(OWNER, 0));
        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS - 1);
        assertEquals(0, exchange.pensionFund().shares(TICKER), "lowering premium to 0 restarts the humans-first window");
        calendarDays(exchange, 2);
        assertTrue(exchange.pensionFund().shares(TICKER) > 0);
        long founderBefore = exchange.company(OWNER).orElseThrow().listing().orElseThrow().founderShares();
        earn(exchange, OWNER, 1_000 * E);
        calendarDays(exchange, 14);
        Listing after = exchange.company(OWNER).orElseThrow().listing().orElseThrow();
        assertEquals(0, after.carryShares(), "Fund shares never pay founder carry");
        assertEquals(founderBefore, after.founderShares(), "no carry shares minted from Fund earnings");
        TestCompanies.assertBooksBalance(exchange, "after earnings with Fund only");
    }

    @Test
    void carryWithHumanAndFundNeverDilutesFundOrExtractsPrincipal() {
        Exchange exchange = listedHealthyCoop(19, 0, 20);
        // Fire staff right before Fund subscribes so zero severance runs during the volatility test.
        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS - 1);
        PlayerCompany company = exchange.company(OWNER).orElseThrow();
        for (Staff staff : company.staff()) {
            exchange.fire(OWNER, staff.person());
        }
        calendarDays(exchange, 1);
        long fundInitial = exchange.pensionFund().shares(TICKER);
        assertTrue(fundInitial > 0);
        long fundInvested = exchange.ledger().total(Ledger.Line.PENSION_INVESTED);
        long fundReturnedBefore = exchange.ledger().total(Ledger.Line.PENSION_RETURNED);
        // Alt buys 1 single share alongside the Fund (and then 15 more shares in a second check).
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 1));
        Listing beforeEarn = company.listing().orElseThrow();
        double fundFracBefore = (double) exchange.pensionFund().shares(TICKER) / beforeEarn.totalShares();

        // Huge gain followed by offsetting loss (0 net profit).
        earn(exchange, OWNER, 1_000 * E);
        double bookBefore = company.bookPerShare();
        company.addToVault(1_000 * E);
        exchange.ledger().add(Ledger.Line.COMPANY_EARNINGS, 1_000 * E);
        exchange.ledger().add(Ledger.Line.IN_COMPANIES, 1_000 * E);
        Listing.CarryMint mint = company.listing().orElseThrow().earnWithFund(company.bookPerShare() - bookBefore, company.bookCents(),
                exchange.pensionFund().shares(TICKER));
        company.setListing(mint.listing());
        if (mint.fundSharesAdded() > 0) {
            exchange.pensionFund().addShares(TICKER, mint.fundSharesAdded());
        }
        Listing afterGain = company.listing().orElseThrow();
        assertEquals(exchange.account(BUYER).shares(TICKER) + exchange.pensionFund().shares(TICKER), afterGain.publicShares(),
                "publicShares matches human + Fund after carry anti-dilution mint");
        double fundFracAfter = (double) exchange.pensionFund().shares(TICKER) / afterGain.totalShares();
        assertTrue(fundFracAfter >= fundFracBefore - 1e-12,
                "Fund ownership fraction must never shrink from carry: before=" + fundFracBefore + " after=" + fundFracAfter);

        // Now reverse the +2,000E gain as losses and close: Fund must recover >= 100% of principal invested.
        company.payFromVault(2_000 * E);
        exchange.ledger().add(Ledger.Line.COMPANY_LOSSES, 2_000 * E);
        exchange.ledger().add(Ledger.Line.IN_COMPANIES, -2_000 * E);
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        long fundReturned = exchange.ledger().total(Ledger.Line.PENSION_RETURNED) - fundReturnedBefore;
        assertTrue(fundReturned >= fundInvested,
                "carry volatility must never extract Treasury principal: invested=" + fundInvested + " returned=" + fundReturned);
        TestCompanies.assertBooksBalance(exchange, "after carry anti-dilution volatility test");

        // Also verify SMP case (20 human shares alongside Fund): carry DOES pay founder while preserving Fund fraction.
        Exchange smp = listedHealthyCoop(19, 0, 20);
        calendarDays(smp, (int) PensionFund.HUMANS_FIRST_DAYS + 2);
        assertEquals(Exchange.Result.OK, smp.buy(BUYER, TICKER, 20));
        PlayerCompany smpCo = smp.company(OWNER).orElseThrow();
        Listing smpBefore = smpCo.listing().orElseThrow();
        double smpFundFracBefore = (double) smp.pensionFund().shares(TICKER) / smpBefore.totalShares();
        double smpBookBefore = smpCo.bookPerShare();
        smpCo.addToVault(1_000 * E);
        smp.ledger().add(Ledger.Line.COMPANY_EARNINGS, 1_000 * E);
        smp.ledger().add(Ledger.Line.IN_COMPANIES, 1_000 * E);
        Listing.CarryMint smpMint = smpCo.listing().orElseThrow().earnWithFund(smpCo.bookPerShare() - smpBookBefore, smpCo.bookCents(),
                smp.pensionFund().shares(TICKER));
        smpCo.setListing(smpMint.listing());
        if (smpMint.fundSharesAdded() > 0) {
            smp.pensionFund().addShares(TICKER, smpMint.fundSharesAdded());
        }
        assertTrue(smpMint.listing().carryShares() > 0, "founder still earns carry on human shares");
        assertTrue(smpMint.fundSharesAdded() > 0, "Fund receives proportional anti-dilution shares");
        double smpFundFracAfter = (double) smp.pensionFund().shares(TICKER) / smpMint.listing().totalShares();
        assertTrue(smpFundFracAfter >= smpFundFracBefore - 1e-12, "Fund fraction preserved on SMP carry");
        assertEquals(smp.account(BUYER).shares(TICKER) + smp.pensionFund().shares(TICKER), smpMint.listing().publicShares());
        TestCompanies.assertBooksBalance(smp, "after SMP carry anti-dilution");
    }

    @Test
    void secondaryBackstopAndResellWorkForHumanInvestorsOnly() {
        Exchange exchange = listedHealthyCoop(23, 0, 10);
        PlayerCompany company = exchange.company(OWNER).orElseThrow();
        // Human buys 20 shares during humans-first window.
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 20));
        // Advance 1 day so midnight PensionFund posts its 0.90x backstop bid.
        calendarDays(exchange, 1);
        long expectedBid = (long) Math.floor(company.bookPerShare() * PensionFund.BACKSTOP_BID_RATIO);
        assertTrue(exchange.orderBook().bestBid(TICKER) > 0, "Fund posts a standing backstop bid");
        assertTrue(exchange.orderBook().bestBid(TICKER) <= expectedBid + 1);

        // Non-founder human market-sells 10 shares into the Fund's 0.90x backstop.
        long treasuryBefore = exchange.treasury().balance();
        long buyerBefore = exchange.account(BUYER).balance();
        assertEquals(Exchange.Result.OK, exchange.sell(BUYER, TICKER, 10));
        assertEquals(10, exchange.account(BUYER).shares(TICKER));
        assertEquals(10, exchange.pensionFund().shares(TICKER));
        assertTrue(exchange.account(BUYER).balance() > buyerBefore);
        assertTrue(exchange.treasury().balance() < treasuryBefore);
        TestCompanies.assertBooksBalance(exchange, "after human sells to Fund backstop");

        // Founder closes primary offering -> next midnight Fund posts resell ask at >= 1.00x book.
        assertEquals(Exchange.Result.OK, exchange.setOffering(OWNER, 0));
        calendarDays(exchange, 1);
        long bestAsk = exchange.orderBook().bestAsk(TICKER);
        long bookCeil = (long) Math.ceil(company.bookPerShare());
        assertTrue(bestAsk >= bookCeil, "Fund resell ask is >= 1.00x book");

        // Human buys back 10 shares from Fund's resell ask -> Treasury recovers >= 1.00x book (net profit for Treasury!).
        long treasuryBeforeResell = exchange.treasury().balance();
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 10));
        assertEquals(0, exchange.pensionFund().shares(TICKER));
        assertEquals(20, exchange.account(BUYER).shares(TICKER));
        assertTrue(exchange.treasury().balance() > treasuryBeforeResell);
        TestCompanies.assertBooksBalance(exchange, "after human buys back from Fund resell");
    }

    @Test
    void founderCannotDumpExcessSharesIntoBackstop() {
        Exchange exchange = listedHealthyCoop(29, 0, 0);
        // Fund posts 0.90x backstop bid on midnight.
        calendarDays(exchange, 1);
        long bidPrice = exchange.orderBook().bestBid(TICKER);
        assertTrue(bidPrice > 0, "Fund backstop bid is resting");

        // Founder tries market sell of excess founder shares -> must fail with NO_BIDS!
        assertEquals(Exchange.Result.NO_BIDS, exchange.sell(OWNER, TICKER, 5));
        assertEquals(0, exchange.pensionFund().shares(TICKER));

        // Founder places a limit ask BELOW the Fund's bid -> must rest without matching the Fund, even across midnight!
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(OWNER, TICKER, false, 5, Math.max(Market.MIN_CENTS, bidPrice - 10)));
        assertEquals(0, exchange.pensionFund().shares(TICKER), "founder ask never fills against Fund bid immediately");
        calendarDays(exchange, 1);
        assertEquals(0, exchange.pensionFund().shares(TICKER), "founder ask never fills against Fund bid at midnight");
        TestCompanies.assertBooksBalance(exchange, "after founder dump attempt");
    }

    @Test
    void dividendsBuybacksTakePrivateAndReceivershipReturnMoneyToTreasury() {
        // 1. Dividends + Take-Private
        Exchange exchange = listedHealthyCoop(31, 0, 0);
        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS + 2);
        long fundShares = exchange.pensionFund().shares(TICKER);
        assertTrue(fundShares > 0);
        long returnedBefore = exchange.ledger().total(Ledger.Line.PENSION_RETURNED);
        earn(exchange, OWNER, 400 * E);
        exchange.takeCompanyProfit(OWNER);
        assertTrue(exchange.ledger().total(Ledger.Line.PENSION_RETURNED) > returnedBefore, "dividends return to Treasury");
        TestCompanies.assertBooksBalance(exchange, "after Fund dividend");

        long treasuryBeforeTakePrivate = exchange.treasury().balance();
        assertEquals(Exchange.Result.OK, exchange.takePrivate(OWNER));
        assertEquals(0, exchange.pensionFund().shares(TICKER));
        assertTrue(exchange.treasury().balance() > treasuryBeforeTakePrivate, "take-private buyout pays Treasury");
        TestCompanies.assertBooksBalance(exchange, "after take-private with Fund");

        // 2. Voluntary Vault Buyback of Fund resell ask (works even when bookPerShare is fractional!)
        Exchange buybackEx = listedHealthyCoop(37, 0, 0);
        calendarDays(buybackEx, (int) PensionFund.HUMANS_FIRST_DAYS + 2);
        assertTrue(buybackEx.pensionFund().shares(TICKER) > 0);
        assertEquals(Exchange.Result.OK, buybackEx.setOffering(OWNER, 0));
        earn(buybackEx, OWNER, 500 * E + 37); // force fractional bookPerShare
        calendarDays(buybackEx, 1);
        long treasuryBeforeBuyback = buybackEx.treasury().balance();
        assertTrue(buybackEx.orderBook().buybackEligibleAskShares(TICKER, buybackEx.company(OWNER).orElseThrow().bookPerShare()) > 0);
        assertEquals(Exchange.Result.OK, buybackEx.buyback(OWNER, 0));
        assertTrue(buybackEx.treasury().balance() > treasuryBeforeBuyback, "buyback returns cash to Treasury even on fractional book");
        assertTrue(buybackEx.company(OWNER).orElseThrow().listing().orElseThrow().primaryRetiredCents() > 0,
                "buying back Fund shares increments primaryRetiredCents to prevent growth-fee laundering");
        TestCompanies.assertBooksBalance(buybackEx, "after buyback check");

        // 3. Receivership redemption
        Exchange recvEx = listedHealthyCoop(41, 0, 0);
        recvEx.setDormancyEnabled(true);
        recvEx.markSeen(OWNER);
        for (int d = 0; d < PensionFund.HUMANS_FIRST_DAYS + 2; d++) {
            recvEx.markSeen(OWNER);
            calendarDays(recvEx, 1);
        }
        assertTrue(recvEx.pensionFund().shares(TICKER) > 0);
        long treasuryBeforeRecv = recvEx.treasury().balance();
        // Owner goes offline for RECEIVERSHIP_DAYS -> company enters Receivership and Fund redeems at exact book -> auto-delists!
        calendarDays(recvEx, Listing.RECEIVERSHIP_DAYS + 2);
        assertEquals(0, recvEx.pensionFund().shares(TICKER), "Fund redeemed all shares in Receivership");
        assertTrue(recvEx.treasury().balance() > treasuryBeforeRecv, "Receivership redemption returned cash to Treasury");
        assertTrue(recvEx.company(OWNER).orElseThrow().listing().isEmpty(), "auto-delisted once Fund redeemed the last public shares");
        TestCompanies.assertBooksBalance(recvEx, "after Receivership redemption");
    }

    @Test
    void treasuryCapIsNeverExceededAcrossMultipleCompanies() {
        Exchange exchange = TestCompanies.exchange(43);
        exchange.setPensionFundEnabled(true);
        exchange.deposit(OWNER, 50_000);
        exchange.deposit(OWNER2, 50_000);
        // Use expensive quarries so 20% of two grown quarries would easily exceed 25% of Treasury's 5,000E starting fund.
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Granite One"));
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER2, QUARRY.id(), "Granite Two"));
        for (Person applicant : TestCompanies.applicants(exchange)) {
            if (exchange.hire(OWNER, applicant.id(), Staff.Role.WORKER) != Exchange.Result.OK) {
                if (exchange.hire(OWNER2, applicant.id(), Staff.Role.WORKER) != Exchange.Result.OK) {
                    break;
                }
            }
        }
        calendarDays(exchange, Listing.MIN_DAYS + 7);
        TestCompanies.grantRaises(exchange, OWNER);
        TestCompanies.grantRaises(exchange, OWNER2);
        earn(exchange, OWNER, 2_000 * E);
        earn(exchange, OWNER2, 2_000 * E);
        calendarDays(exchange, PlayerCompany.PAYDAY_INTERVAL);
        assertEquals(Exchange.Result.OK, goPublic(exchange, OWNER, "GRNA", 0));
        assertEquals(Exchange.Result.OK, goPublic(exchange, OWNER2, "GRNB", 0));

        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS + 3);
        long deployed = exchange.pensionFund().deployedCents(exchange);
        long pool = exchange.treasury().balance() + deployed;
        assertTrue(deployed > 0, "Fund invested some capital");
        assertTrue(deployed <= Math.floor(pool * PensionFund.TREASURY_CAP_SHARE) + 100,
                "Fund deployment stays within 25% Treasury cap: deployed=" + deployed + " pool=" + pool);
        TestCompanies.assertBooksBalance(exchange, "after multi-company cap check");
    }

    @Test
    void antiDrainSubscribeAndCloseExtractsZeroPrincipal() {
        // 1. Paired world: going public just to let the Fund subscribe and immediately close loses money vs staying private.
        Exchange withFund = listedHealthyCoop(47, 0, 20);
        calendarDays(withFund, (int) PensionFund.HUMANS_FIRST_DAYS + 2);
        assertTrue(withFund.pensionFund().shares(TICKER) > 0);
        assertEquals(Exchange.Result.OK, withFund.closeCompany(OWNER));
        assertEquals(0, withFund.pensionFund().shares(TICKER));
        TestCompanies.assertBooksBalance(withFund, "after subscribe-and-close");

        Exchange stayedPrivate = TestCompanies.exchange(47);
        stayedPrivate.deposit(OWNER, 10_000);
        stayedPrivate.deposit(BUYER, 10_000);
        assertEquals(Exchange.Result.OK, foundCompany(stayedPrivate, OWNER, COOP.id(), "Green Acres"));
        for (Person applicant : TestCompanies.applicants(stayedPrivate)) {
            if (stayedPrivate.hire(OWNER, applicant.id(), Staff.Role.WORKER) != Exchange.Result.OK) {
                break;
            }
        }
        calendarDays(stayedPrivate, Listing.MIN_DAYS + 7);
        TestCompanies.grantRaises(stayedPrivate, OWNER);
        if (stayedPrivate.company(OWNER).orElseThrow().lastWeekEarnedCents() <= stayedPrivate.company(OWNER).orElseThrow().lastWeekPaidCents()) {
            earn(stayedPrivate, OWNER, 200 * E);
            calendarDays(stayedPrivate, PlayerCompany.PAYDAY_INTERVAL);
        }
        calendarDays(stayedPrivate, (int) PensionFund.HUMANS_FIRST_DAYS + 2);
        assertEquals(Exchange.Result.OK, stayedPrivate.closeCompany(OWNER));
        assertTrue(withFund.account(OWNER).balance() < stayedPrivate.account(OWNER).balance(),
                "listing for Fund subscription and closing must lose money vs staying private");

        // 2. Pure principal check (no staff severance on close): fire staff right before Fund subscribes so close has 0 severance.
        Exchange noStaff = listedHealthyCoop(47, 0, 20);
        calendarDays(noStaff, (int) PensionFund.HUMANS_FIRST_DAYS - 1);
        PlayerCompany co = noStaff.company(OWNER).orElseThrow();
        for (Staff s : co.staff()) {
            noStaff.fire(OWNER, s.person());
        }
        long treasuryBefore = noStaff.treasury().balance();
        calendarDays(noStaff, 1);
        assertTrue(noStaff.pensionFund().shares(TICKER) > 0, "Fund subscribed while last week was still profitable");
        assertEquals(Exchange.Result.OK, noStaff.closeCompany(OWNER));
        long netOutflow = noStaff.ledger().total(Ledger.Line.PENSION_INVESTED) - noStaff.ledger().total(Ledger.Line.PENSION_RETURNED);
        assertTrue(netOutflow <= 0, "zero-severance subscribe-and-close must extract <= 0 principal: netOutflow=" + netOutflow);
        assertTrue(noStaff.treasury().balance() >= treasuryBefore, "Treasury balance did not shrink");
        TestCompanies.assertBooksBalance(noStaff, "after zero-severance subscribe-and-close");
    }

    @Test
    void antiDrainScandalPanicAndCloseExtractsZeroPrincipal() {
        Exchange exchange = listedHealthyCoop(53, 0, 0);
        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS + 2);
        assertTrue(exchange.pensionFund().shares(TICKER) > 0);
        // Trigger a scandal and cover it up, then simulate an exposed cover-up via noteExposed.
        assertEquals(Exchange.Result.OK, exchange.forceScandal(OWNER));
        assertEquals(Exchange.Result.OK, exchange.answerScandal(OWNER, Scandal.COVER_UP));
        calendarDays(exchange, PlayerCompany.PAYDAY_INTERVAL);
        // Mark exposed -> next midnight Fund pulls its 0.90x backstop bid and posts a >= 1.00x exit ask.
        exchange.pensionFund().noteExposed(TICKER, exchange.today());
        calendarDays(exchange, 1);
        assertEquals(0, exchange.orderBook().bestBid(TICKER), "Fund withdraws backstop bid after exposed cover-up");
        assertTrue(exchange.orderBook().bestAsk(TICKER) >= (long) Math.ceil(exchange.company(OWNER).orElseThrow().bookPerShare()),
                "Fund posts >= 1.00x exit ask on trouble");
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        assertEquals(0, exchange.pensionFund().shares(TICKER));
        TestCompanies.assertBooksBalance(exchange, "after scandal-panic-and-close");

        // Compare against staying private in the same world with the same scandal: listing + Fund still leaves founder worse off.
        Exchange stayedPrivate = TestCompanies.exchange(53);
        stayedPrivate.deposit(OWNER, 10_000);
        stayedPrivate.deposit(BUYER, 10_000);
        assertEquals(Exchange.Result.OK, foundCompany(stayedPrivate, OWNER, COOP.id(), "Green Acres"));
        for (Person applicant : TestCompanies.applicants(stayedPrivate)) {
            if (stayedPrivate.hire(OWNER, applicant.id(), Staff.Role.WORKER) != Exchange.Result.OK) {
                break;
            }
        }
        calendarDays(stayedPrivate, Listing.MIN_DAYS + 7);
        TestCompanies.grantRaises(stayedPrivate, OWNER);
        if (stayedPrivate.company(OWNER).orElseThrow().lastWeekEarnedCents() <= stayedPrivate.company(OWNER).orElseThrow().lastWeekPaidCents()) {
            earn(stayedPrivate, OWNER, 200 * E);
            calendarDays(stayedPrivate, PlayerCompany.PAYDAY_INTERVAL);
        }
        calendarDays(stayedPrivate, (int) PensionFund.HUMANS_FIRST_DAYS + 2);
        assertEquals(Exchange.Result.OK, stayedPrivate.forceScandal(OWNER));
        assertEquals(Exchange.Result.OK, stayedPrivate.answerScandal(OWNER, Scandal.COVER_UP));
        calendarDays(stayedPrivate, PlayerCompany.PAYDAY_INTERVAL + 1);
        assertEquals(Exchange.Result.OK, stayedPrivate.closeCompany(OWNER));
        assertTrue(exchange.account(OWNER).balance() < stayedPrivate.account(OWNER).balance(),
                "scandal-panic-and-close with Fund must leave founder worse off than staying private");
    }

    @Test
    void antiDrainExpandAndRedeemAndTwoAccountCollusionExtractZeroPrincipal() {
        Exchange exchange = listedHealthyCoop(59, 0, 20);
        // Fund subscribes at par, founder expands (paying normal growth fees to Treasury, no primaryCredit from Fund).
        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS + 2);
        assertTrue(exchange.pensionFund().shares(TICKER) > 0);
        earn(exchange, OWNER, 600 * E);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 0));
        assertTrue(exchange.ledger().total(Ledger.Line.GROWTH_FEES) > 0, "growing on Fund capital pays growth fees");

        // Colluding alt buys primary shares, dumps them into the Fund's 0.90x backstop, then founder closes the company.
        calendarDays(exchange, 1);
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 10));
        calendarDays(exchange, 1);
        assertTrue(exchange.orderBook().bestBid(TICKER) > 0, "Fund backstop bid must be active for collusion dump");
        assertEquals(Exchange.Result.OK,
                exchange.sell(BUYER, TICKER, Math.min(10, exchange.orderBook().bids(TICKER).getFirst().shares())));
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        long netOutflow = exchange.ledger().total(Ledger.Line.PENSION_INVESTED) - exchange.ledger().total(Ledger.Line.PENSION_RETURNED);
        assertTrue(netOutflow <= 0, "expand-and-redeem / two-account collusion must never extract Treasury principal: netOutflow=" + netOutflow);
        TestCompanies.assertBooksBalance(exchange, "after expand-and-collusion");
    }

    @Test
    void codecRoundTripPreservesFundHoldingsAndOldSavesLoad() {
        Exchange exchange = listedHealthyCoop(61, 0, 0);
        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS + 2);
        long held = exchange.pensionFund().shares(TICKER);
        assertTrue(held > 0);

        var encoded = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow();
        Exchange loaded = Exchange.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
        assertEquals(held, loaded.pensionFund().shares(TICKER));
        assertEquals(0, loaded.ledgerMismatch());

        // Old save without "pension_fund" loads cleanly.
        var without = encoded.getAsJsonObject().deepCopy();
        without.remove("pension_fund");
        Exchange oldLoaded = Exchange.CODEC.parse(JsonOps.INSTANCE, without).getOrThrow();
        assertEquals(0, oldLoaded.pensionFund().shares(TICKER));
        assertFalse(oldLoaded.pensionFundEnabled());
    }

    @Test
    void antiDrainStaleIntradayBidAndTakeProfitCannotDrainTreasury() {
        // Variant A: 200% premium pump -> midnight bid -> takeCompanyProfit() -> Alt market-sell into Fund bid -> close.
        Exchange exchange = listedHealthyCoop(67, 200, 0);
        exchange.setTaxEnabled(true);
        PlayerCompany company = exchange.company(OWNER).orElseThrow();
        // Fire staff so zero severance obscures the pure principal check.
        for (Staff staff : company.staff()) {
            exchange.fire(OWNER, staff.person());
        }
        long startTreasury = exchange.treasury().balance();
        long startPlayers = exchange.account(OWNER).balance() + exchange.account(BUYER).balance();
        long founderShares = company.listing().orElseThrow().founderShares();
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, founderShares));
        calendarDays(exchange, 1);
        long highBid = exchange.orderBook().bestBid(TICKER);
        assertTrue(highBid > 0);

        // Drain spare vault cash -> Fund's resting bid MUST immediately reprice down to <= 0.90x new book!
        exchange.takeCompanyProfit(OWNER);
        long liveMaxBid = (long) Math.floor(company.bookPerShare() * PensionFund.BACKSTOP_BID_RATIO);
        long repricedBid = exchange.orderBook().bestBid(TICKER);
        assertTrue(repricedBid > 0 && repricedBid <= liveMaxBid, "Fund bid repriced intraday: bid=" + repricedBid + " max=" + liveMaxBid);

        // Alt attempts to dump shares into Fund bid, then owner closes.
        long bidQty = exchange.orderBook().bids(TICKER).getFirst().shares();
        assertEquals(Exchange.Result.OK, exchange.sell(BUYER, TICKER, Math.min(bidQty, exchange.account(BUYER).shares(TICKER))));
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        long netOutflow = exchange.ledger().total(Ledger.Line.PENSION_INVESTED) - exchange.ledger().total(Ledger.Line.PENSION_RETURNED);
        assertTrue(netOutflow <= 0, "intraday takeProfit dump must never extract Treasury principal: netOutflow=" + netOutflow);
        assertTrue(exchange.treasury().balance() >= startTreasury, "Treasury gained or stayed whole");
        assertTrue(exchange.account(OWNER).balance() + exchange.account(BUYER).balance() < startPlayers + company.capitalCents(),
                "colluding owner+alt cannot profit from intraday backstop dump");
        TestCompanies.assertBooksBalance(exchange, "after stale-bid anti-drain test");
    }

    @Test
    void antiDrainPendingScandalOfferingToggleAndIntradayBuybackCap() {
        // 1. Pending scandal front-run: wait > 7 days with offering closed, forceScandal, reopen offering -> Fund buys 0!
        Exchange exchange = listedHealthyCoop(71, 0, 0);
        assertEquals(Exchange.Result.OK, exchange.setOffering(OWNER, 0));
        calendarDays(exchange, (int) PensionFund.HUMANS_FIRST_DAYS + 3);
        assertEquals(0, exchange.pensionFund().shares(TICKER));
        assertEquals(Exchange.Result.OK, exchange.forceScandal(OWNER));
        assertEquals(Exchange.Result.OK, exchange.setOffering(OWNER, Listing.OFFERING_OPEN));
        calendarDays(exchange, 1);
        assertEquals(0, exchange.pensionFund().shares(TICKER), "Fund refuses primary co-investment on pending scandal / freshly reopened offering");
        assertEquals(0, exchange.orderBook().bestBid(TICKER), "Fund withdraws backstop bid while a scandal is pending");
        TestCompanies.assertBooksBalance(exchange, "after pending-scandal front-run check");

        // 2. Intraday buyback reduces totalShares -> Fund must never exceed MAX_FLOAT_SHARE (20%) when human sells into bid!
        Exchange capEx = listedHealthyCoop(73, 0, 0);
        PlayerCompany co = capEx.company(OWNER).orElseThrow();
        long founderShares = co.listing().orElseThrow().founderShares();
        assertEquals(Exchange.Result.OK, capEx.buy(BUYER, TICKER, founderShares));
        earn(capEx, OWNER, 1_500 * E);
        calendarDays(capEx, 1);
        assertTrue(capEx.orderBook().bestBid(TICKER) > 0);
        // Human lists half their shares at floor(book) and owner buys them back intraday, shrinking totalShares.
        long retireQty = founderShares / 2;
        assertEquals(Exchange.Result.OK, capEx.placeBookOrder(BUYER, TICKER, false, retireQty, (long) Math.floor(co.bookPerShare())));
        assertEquals(Exchange.Result.OK, capEx.buyback(OWNER, 0));
        // Human now tries to sell remaining shares into Fund's bid.
        long remainingHuman = capEx.account(BUYER).shares(TICKER);
        assertEquals(Exchange.Result.OK, capEx.placeBookOrder(BUYER, TICKER, false, remainingHuman, Market.MIN_CENTS));
        Listing after = co.listing().orElseThrow();
        assertTrue(capEx.pensionFund().shares(TICKER) > 0, "Fund should have filled part of the human sell");
        assertTrue(capEx.pensionFund().shares(TICKER) <= Math.floor(PensionFund.MAX_FLOAT_SHARE * after.totalShares()),
                "Fund never exceeds 20% float after intraday buyback: fund=" + capEx.pensionFund().shares(TICKER)
                        + " total=" + after.totalShares());
        TestCompanies.assertBooksBalance(capEx, "after intraday buyback cap check");
    }

    /**
     * When book value or health changes between midnights, the Fund's new orders first fill whatever human orders they reach, as at
     * midnight, so they never rest crossed with a human's: a bid that rises past a resting ask buys it, and an ask posted under a resting bid
     * sells to it, each at the human's price.
     */
    @Test
    void aRefreshBetweenMidnightsFillsTheHumanOrdersTheFundsNewOrdersReach() {
        // A rising book lifts the Fund's bid past a resting human ask.
        Exchange exchange = listedHealthyCoop(23, 0, 10);
        PlayerCompany company = exchange.company(OWNER).orElseThrow();
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 20));
        calendarDays(exchange, 1);
        long bid = exchange.orderBook().bestBid(TICKER);
        assertTrue(bid > 0, "the Fund's backstop bid rests");
        long askPrice = bid + 5;
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BUYER, TICKER, false, 5, askPrice));
        earn(exchange, OWNER, company.bookCents() / 2);
        assertEquals(Exchange.Result.OK, exchange.setIssuePremium(OWNER, 0));
        assertTrue(Math.floor(company.bookPerShare() * PensionFund.BACKSTOP_BID_RATIO) > askPrice, "the new bid reaches the ask");
        assertNotCrossed(exchange, "after the Fund's bid rose");
        assertEquals(5, exchange.pensionFund().shares(TICKER), "the Fund bought the ask it reached");
        assertEquals(15, exchange.account(BUYER).shares(TICKER));
        TestCompanies.assertBooksBalance(exchange, "after a rising bid filled an ask");

        // Closing the offering puts the Fund's resell ask under a resting human bid.
        Exchange resell = listedHealthyCoop(11, 0, 20);
        PlayerCompany coop = resell.company(OWNER).orElseThrow();
        calendarDays(resell, PensionFund.HUMANS_FIRST_DAYS + 2);
        long held = resell.pensionFund().shares(TICKER);
        assertTrue(held > 0, "the Fund co-invested");
        long bidPrice = (long) Math.ceil(coop.bookPerShare()) + 10;
        assertEquals(Exchange.Result.OK, resell.placeBookOrder(BUYER, TICKER, true, 3, bidPrice));
        assertEquals(0, resell.account(BUYER).shares(TICKER), "nothing to buy yet: the bid rests");
        assertEquals(Exchange.Result.OK, resell.setOffering(OWNER, 0));
        assertNotCrossed(resell, "after the Fund's resell ask was posted");
        assertEquals(3, resell.account(BUYER).shares(TICKER), "the Fund sold to the bid its ask reached");
        assertEquals(held - 3, resell.pensionFund().shares(TICKER));
        TestCompanies.assertBooksBalance(resell, "after a new ask filled a bid");
    }

    private static void assertNotCrossed(Exchange exchange, String when) {
        long bid = exchange.orderBook().bestBid(TICKER);
        long ask = exchange.orderBook().bestAsk(TICKER);
        assertTrue(bid == 0 || ask == 0 || bid < ask, "crossed book " + when + ": bid " + bid + ", ask " + ask);
    }

    /**
     * A listed company that goes bankrupt takes everything on its book with it: what's left of human bids is refunded, asks and the
     * Fund's orders go, and the Fund's shares are gone with the shareholders', at nothing. Its ticker is free again, and a new listing
     * of it starts with no Fund shares.
     */
    @Test
    void aBankruptcyClearsTheBookAndTheFundsShares() {
        Exchange exchange = listedHealthyCoop(37, 0, 0);
        calendarDays(exchange, PensionFund.HUMANS_FIRST_DAYS + 2);
        assertTrue(exchange.pensionFund().shares(TICKER) > 0, "the Fund co-invested");
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 10));
        PlayerCompany company = exchange.company(OWNER).orElseThrow();
        long book = (long) Math.ceil(company.bookPerShare());
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BUYER, TICKER, false, 5, book * 2));
        UUID bidder = new UUID(51, 4);
        exchange.deposit(bidder, 1_000);
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(bidder, TICKER, true, 5, Math.max(Market.MIN_CENTS, book / 4)));
        long bidderCash = exchange.account(bidder).balance() + exchange.orderBook().escrowedCash(bidder);

        // Wages no harvest could pay, and a run of losses emptying the vault every hour, until missed paydays wind it up.
        company.staff().forEach(person -> person.grant(1_000 * E));
        for (int hour = 0; hour < 6 * PlayerCompany.PAYDAY_INTERVAL * Market.STEPS_PER_DAY && exchange.company(OWNER).isPresent(); hour++) {
            long vault = company.vaultCents();
            company.payFromVault(vault);
            exchange.ledger().add(Ledger.Line.COMPANY_LOSSES, vault);
            exchange.ledger().add(Ledger.Line.IN_COMPANIES, -vault);
            exchange.step(EconomySimulation.open(exchange.market().currentStep()));
        }
        assertTrue(exchange.company(OWNER).isEmpty(), "the company went bankrupt");
        assertTrue(exchange.orderBook().bids(TICKER).isEmpty() && exchange.orderBook().asks(TICKER).isEmpty(), "nothing rests on its book");
        assertEquals(0, exchange.ledger().total(Ledger.Line.IN_ORDER_BOOK));
        // The Fund's exit ask may have sold the bidder some shares on the way down; the rest of the bid came back.
        assertEquals(bidderCash + exchange.account(bidder).realized(), exchange.account(bidder).balance(),
                "the bidder is short only what it paid for shares the bankruptcy took");
        assertEquals(0, exchange.account(BUYER).shares(TICKER));
        assertEquals(0, exchange.pensionFund().shares(TICKER), "the Fund's shares went with everyone else's");
        assertTrue(exchange.ledger().total(Ledger.Line.PENSION_INVESTED) > exchange.ledger().total(Ledger.Line.PENSION_RETURNED),
                "the Treasury lost what the Fund put in, as any shareholder did");
        TestCompanies.assertBooksBalance(exchange, "after a listed bankruptcy");

        exchange.deposit(OWNER, 5_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, COOP.id(), "Second Acres"));
        calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, exchange.goPublic(OWNER, TICKER, 0, 0, 0), "the ticker is free again");
        assertEquals(0, exchange.pensionFund().shares(TICKER), "a new listing of it owes the Fund nothing");
    }

    /**
     * A cover-up that comes out through the company's own day turns the Fund away at once: the same hour its backstop bid is gone and
     * it asks to leave at book or better. The mark is saved, so after a reload the next midnight does the same.
     */
    @Test
    void anExposedCoverUpTurnsTheFundAwayAtOnceAndAfterAReload() {
        for (long seed : new long[] {53, 59, 61, 67, 71, 79, 83, 89}) {
            Exchange exchange = listedHealthyCoop(seed, 0, 0);
            // A human holding part of the float leaves the Fund room under its share to bid for more.
            assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, exchange.company(OWNER).orElseThrow().listing().orElseThrow().founderShares() / 10));
            calendarDays(exchange, PensionFund.HUMANS_FIRST_DAYS + 2);
            if (exchange.pensionFund().shares(TICKER) == 0) {
                continue;
            }
            assertEquals(Exchange.Result.OK, exchange.forceScandal(OWNER));
            assertEquals(Exchange.Result.OK, exchange.answerScandal(OWNER, Scandal.COVER_UP));
            boolean bidding = false;
            boolean exposed = false;
            for (int hour = 0; hour < (PlayerCompany.PAYDAY_INTERVAL + Scandal.HIDDEN_DAYS + 2) * Market.STEPS_PER_DAY && !exposed; hour++) {
                exchange.step(EconomySimulation.open(exchange.market().currentStep()));
                exposed = TestCompanies.noticed(exchange, OWNER, "scandal_exposed");
                bidding |= !exposed && !exchange.coverUps(OWNER).isEmpty() && exchange.orderBook().bestBid(TICKER) > 0;
            }
            if (!exposed || !bidding) {
                continue;
            }
            PlayerCompany company = exchange.company(OWNER).orElseThrow();
            assertEquals(0, exchange.orderBook().bestBid(TICKER), "the hour it comes out, the Fund's backstop bid is gone");
            assertTrue(exchange.orderBook().bestAsk(TICKER) >= (long) Math.ceil(company.bookPerShare()), "and it asks to leave at book");
            TestCompanies.assertBooksBalance(exchange, "after an exposed cover-up");

            Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                    Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
            calendarDays(loaded, 1);
            assertEquals(0, loaded.orderBook().bestBid(TICKER), "after a reload, the mark still keeps the Fund away");
            assertTrue(loaded.orderBook().bestAsk(TICKER) > 0);
            return;
        }
        throw new AssertionError("no world's cover-up came out while the Fund was bidding");
    }

    /**
     * A listed company's own days pay its founder carry on human shares only: the Fund's share of the company never shrinks for it, and
     * what the shares add up to stays what humans and the Fund hold.
     */
    @Test
    void aCompanysOwnDaysPayCarryOnHumanSharesAndNeverDiluteTheFund() {
        Exchange exchange = listedHealthyCoop(19, 0, 20);
        calendarDays(exchange, PensionFund.HUMANS_FIRST_DAYS + 2);
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 20));
        PlayerCompany company = exchange.company(OWNER).orElseThrow();
        long fund = exchange.pensionFund().shares(TICKER);
        assertTrue(fund > 0, "the Fund co-invested");
        double fraction = (double) fund / company.listing().orElseThrow().totalShares();
        long carry = company.listing().orElseThrow().carryShares();
        // A grant on the company's earnings, paid into the vault during its day, so they count as that day's business.
        exchange.setPolicies(List.of((flow, type, cents) -> flow == Policy.Flow.COMPANY_EARNINGS ? 3 * cents : 0));
        for (int day = 0; day < 14; day++) {
            calendarDays(exchange, 1);
            Listing listing = company.listing().orElseThrow();
            assertEquals(exchange.account(BUYER).shares(TICKER) + exchange.pensionFund().shares(TICKER), listing.publicShares(),
                    "public shares are what humans and the Fund hold, on day " + day);
            double now = (double) exchange.pensionFund().shares(TICKER) / listing.totalShares();
            assertTrue(now >= fraction - 1e-12, "the Fund's share shrank on day " + day + ": " + fraction + " to " + now);
            fraction = now;
        }
        assertTrue(company.listing().orElseThrow().carryShares() > carry, "the founder earned carry on the human shares");
        TestCompanies.assertBooksBalance(exchange, "after two weeks of carry beside the Fund");
    }
}
