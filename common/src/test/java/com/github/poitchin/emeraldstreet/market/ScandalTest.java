package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.function.Predicate;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.checkedDay;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Creative accounting that comes to light, disclosed or covered up. */
class ScandalTest {
    private static final UUID OWNER = new UUID(0, 1);
    private static final BusinessType QUARRY = BusinessType.byId("quarry");

    /**
     * A quarry with nobody in it, so that its vault moves only for the scandal: no work, no wages, no disasters. The scandal comes to
     * light the day after founding.
     */
    private static Exchange scandal(long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.step(true);
        exchange.deposit(OWNER, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Cooked Books"));
        checkedDay(exchange);
        assertEquals(Exchange.Result.OK, exchange.forceScandal(OWNER));
        assertEquals(Exchange.Result.SCANDAL_OPEN, exchange.forceScandal(OWNER), "one at a time");
        return exchange;
    }

    private static PlayerCompany company(Exchange exchange) {
        return exchange.company(OWNER).orElseThrow();
    }

    /** Runs days until the scandal has been settled on payday, failing if it takes longer than a week. */
    private static void untilSettled(Exchange exchange) {
        for (int d = 0; d <= PlayerCompany.PAYDAY_INTERVAL; d++) {
            if (exchange.company(OWNER).flatMap(PlayerCompany::scandal).isEmpty()) {
                return;
            }
            checkedDay(exchange);
        }
        throw new AssertionError("the scandal was never settled");
    }

    /** Runs days until the owner has no cover-up left, which is either when it comes out or when it's buried. */
    private static void untilCoverUpEnds(Exchange exchange) {
        for (int d = 0; d <= Scandal.HIDDEN_DAYS + 1; d++) {
            if (exchange.coverUps(OWNER).isEmpty()) {
                return;
            }
            checkedDay(exchange);
        }
        throw new AssertionError("a cover-up outlived its days");
    }

    private static boolean exposedAt(Exchange exchange) {
        return exchange.market().news().stream().anyMatch(news -> news.id().startsWith("cover_up_exposed_"));
    }

    /** The first seed whose cover-up does or doesn't come out, with the scandal covered up and settled. */
    private static Exchange coveredUp(Predicate<Exchange> wanted, boolean closeAfterwards) {
        for (long seed = 1; seed < 60; seed++) {
            Exchange exchange = scandal(seed);
            exchange.answerScandal(OWNER, Scandal.COVER_UP);
            untilSettled(exchange);
            assertEquals(1, exchange.coverUps(OWNER).size());
            if (closeAfterwards) {
                exchange.closeCompany(OWNER);
            }
            Exchange copy = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                    Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
            untilCoverUpEnds(copy);
            if (wanted.test(copy)) {
                return TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                        Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
            }
        }
        throw new AssertionError("no seed gave the cover-up wanted");
    }

    private static long base(Exchange exchange) {
        return exchange.coverUps(OWNER).getFirst().baseCents();
    }

    @Test
    void nothingIsChargedUntilPaydayAndThenATenthIfDisclosed() {
        Exchange exchange = scandal(3);
        long vault = company(exchange).vaultCents();
        Scandal scandal = company(exchange).scandal().orElseThrow();
        assertEquals(QUARRY.capitalCents(), scandal.baseCents());
        long daysToAnswer = company(exchange).daysToAnswer();
        assertTrue(daysToAnswer >= 1 && daysToAnswer <= PlayerCompany.PAYDAY_INTERVAL);
        int days = 0;
        long losses = exchange.ledger().total(Ledger.Line.COMPANY_LOSSES);
        while (company(exchange).scandal().isPresent()) {
            assertEquals(vault, company(exchange).vaultCents(), "nothing is charged before payday");
            checkedDay(exchange);
            days++;
        }
        assertEquals(daysToAnswer, days, "the owner is told when it will be settled");
        assertEquals(vault - Math.round(QUARRY.capitalCents() * Scandal.DISCLOSE_SHARE), company(exchange).vaultCents());
        assertEquals(scandal.discloseCents(), exchange.ledger().total(Ledger.Line.COMPANY_LOSSES) - losses);
        assertTrue(exchange.market().news().stream().anyMatch(news -> news.id().equals("company_restating")), "disclosing makes a headline");
        assertTrue(exchange.coverUps(OWNER).isEmpty());
        assertTrue(exchange.account(OWNER).takeNotices().stream().anyMatch(notice -> notice.key().equals("scandal_disclosed")));
    }

    /**
     * A private company grown to twice its size before the scandal came to light pays a share of all its capital, and growing again
     * before payday changes nothing, since the cost is a share of the capital on the day it came to light.
     */
    @Test
    void aGrownPrivateCompanysScandalCostsAShareOfAllItsCapital() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.step(true);
        exchange.deposit(OWNER, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Cooked Books"));
        exchange.fundCompany(OWNER, 4_000);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, QUARRY.capitalCents()));
        assertTrue(company(exchange).listing().isEmpty());
        checkedDay(exchange);
        assertEquals(Exchange.Result.OK, exchange.forceScandal(OWNER));
        long base = 2 * QUARRY.capitalCents();
        assertEquals(base, company(exchange).scandal().orElseThrow().baseCents());
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 500 * Money.CENTS_PER_EMERALD), "growing after it came to light");
        assertEquals(base, company(exchange).scandal().orElseThrow().baseCents(), "changes nothing");
        long vault = company(exchange).vaultCents();
        exchange.answerScandal(OWNER, Scandal.COVER_UP);
        untilSettled(exchange);
        assertEquals(vault - Math.round(base * Scandal.COVER_UP_SHARE), company(exchange).vaultCents());
        assertEquals(base, base(exchange), "the cover-up follows the owner at the grown size");

        // Closed with the cover-up still hidden, the owner answers for all of it from their own account.
        long balance = exchange.account(OWNER).balance();
        exchange.closeCompany(OWNER);
        long back = exchange.account(OWNER).balance() - balance;
        assertTrue(back > base, "the grown capital comes back with the vault");
        long risk = Math.round(base * Scandal.EXPOSED_SHARE) + Math.round(base * Scandal.FINE_SHARE);
        exchange.withdraw(OWNER, 1_000_000);
        assertTrue(exchange.account(OWNER).balance() >= risk, "what the grown cover-up could cost is held back");
        assertEquals(0, exchange.ledgerMismatch());
    }

    /** Found on a payday, after that day's business, it waits a whole week for the next one. */
    @Test
    void oneFoundOnAPaydayWaitsForTheNext() {
        Exchange exchange = TestCompanies.exchange(19);
        exchange.step(true);
        exchange.deposit(OWNER, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Cooked Books"));
        while (!company(exchange).isPayday()) {
            checkedDay(exchange);
        }
        assertEquals(Exchange.Result.OK, exchange.forceScandal(OWNER));
        assertEquals(PlayerCompany.PAYDAY_INTERVAL, company(exchange).daysToAnswer());
        for (int d = 1; d < PlayerCompany.PAYDAY_INTERVAL; d++) {
            checkedDay(exchange);
            assertTrue(company(exchange).scandal().isPresent());
        }
        checkedDay(exchange);
        assertTrue(company(exchange).scandal().isEmpty());
    }

    @Test
    void silenceIsExactlyDisclosing() {
        Exchange silent = scandal(5);
        Exchange disclosing = scandal(5);
        assertEquals(Exchange.Result.BAD_QUANTITY, disclosing.answerScandal(OWNER, Scandal.NO_ANSWER), "silence can't be sent as an answer");
        assertEquals(Exchange.Result.OK, disclosing.answerScandal(OWNER, Scandal.COVER_UP));
        assertEquals(Exchange.Result.OK, disclosing.answerScandal(OWNER, Scandal.DISCLOSE), "the answer can change until payday");
        for (int d = 0; d < 2 * PlayerCompany.PAYDAY_INTERVAL; d++) {
            checkedDay(silent);
            checkedDay(disclosing);
        }
        assertEquals(company(disclosing).vaultCents(), company(silent).vaultCents());
        for (Ledger.Line line : Ledger.Line.values()) {
            assertEquals(disclosing.ledger().total(line), silent.ledger().total(line), line.id());
        }
        assertEquals(disclosing.market().news().stream().map(News::id).toList(), silent.market().news().stream().map(News::id).toList());
        assertTrue(silent.coverUps(OWNER).isEmpty());
        assertEquals(Exchange.Result.NO_SCANDAL, silent.answerScandal(OWNER, Scandal.COVER_UP), "nothing is left to answer");
    }

    @Test
    void coveringUpCostsLessNowWithNoHeadline() {
        Exchange exchange = scandal(7);
        long vault = company(exchange).vaultCents();
        exchange.answerScandal(OWNER, Scandal.COVER_UP);
        untilSettled(exchange);
        assertEquals(vault - Math.round(QUARRY.capitalCents() * Scandal.COVER_UP_SHARE), company(exchange).vaultCents());
        assertFalse(exchange.market().news().stream().anyMatch(news -> news.id().equals("company_restating")));
        assertEquals(1, exchange.coverUps(OWNER).size());
        assertEquals(Exchange.Result.NO_SCANDAL, exchange.answerScandal(OWNER, Scandal.DISCLOSE), "nothing to answer once it's settled");
    }

    /** The share of cover-ups that come out within their days, with the accountant who knows in {@code mood} all along. */
    private static double exposedShare(int mood, long seed, int runs) {
        SplittableRandom seeds = new SplittableRandom(seed);
        int exposed = 0;
        for (int i = 0; i < runs; i++) {
            long day = seeds.nextInt(10_000);
            Scandal.CoverUp coverUp = new Scandal.CoverUp(0, "", day, 100_000, seeds.nextLong(), Optional.of(OWNER));
            for (long d = day + 1; d <= coverUp.lastDay(); d++) {
                if (coverUp.exposedOn(d, mood)) {
                    exposed++;
                    break;
                }
            }
            assertFalse(coverUp.exposedOn(day + Scandal.HIDDEN_DAYS + 1, Scandal.GONE), "a buried cover-up never comes out");
            assertFalse(coverUp.exposedOn(day, Scandal.GONE), "nor on the day it's made");
        }
        return exposed / (double) runs;
    }

    private static double coverUpCost(double exposedShare) {
        return Scandal.COVER_UP_SHARE + exposedShare * (Scandal.EXPOSED_SHARE + Scandal.FINE_SHARE);
    }

    /**
     * The claim in the design: covering up pays against disclosing's 10% with a content accountant and loses in every other mood, and
     * over the moods alike it loses by as much as it did when the chance was a half for everyone (15.5%).
     */
    @Test
    void coveringUpPaysOnlyWithAContentAccountantAndLosesOnAverage() {
        int runs = 40_000;
        double total = 0;
        for (int mood = 0; mood < Staff.MOOD_TIERS; mood++) {
            double share = exposedShare(mood, 11 + mood, runs);
            double cost = coverUpCost(share);
            System.out.printf("mood %d: cover-ups exposed %.3f, average cost %.4f of capital, disclosing %.4f%n", mood, share, cost,
                    Scandal.DISCLOSE_SHARE);
            assertEquals(Scandal.EXPOSED_CHANCES[mood], share, 0.015);
            if (mood == 0) {
                assertTrue(cost < Scandal.DISCLOSE_SHARE - 0.02, "a content accountant's silence is worth buying");
            } else {
                assertTrue(cost > Scandal.DISCLOSE_SHARE, "anything less than content and it loses");
            }
            total += cost;
        }
        double average = total / Staff.MOOD_TIERS;
        System.out.printf("over the moods alike: %.4f of capital%n", average);
        assertTrue(average > Scandal.DISCLOSE_SHARE + 0.04, "a cover-up is a gamble that loses on average");
        assertEquals(Staff.MOOD_TIERS, Scandal.EXPOSED_CHANCES.length);
        assertEquals(Scandal.EXPOSED_CHANCE, exposedShare(Scandal.UNKNOWN, 7, runs), 0.015, "an old world's cover-ups keep a half");
    }

    @Test
    void aHappierAccountantNeverMakesItComeOut() {
        SplittableRandom seeds = new SplittableRandom(5);
        for (int i = 0; i < 2_000; i++) {
            Scandal.CoverUp coverUp = new Scandal.CoverUp(0, "", 100, 100_000, seeds.nextLong(), Optional.of(OWNER));
            for (long d = 101; d <= coverUp.lastDay(); d++) {
                for (int mood = 1; mood < Staff.MOOD_TIERS; mood++) {
                    if (coverUp.exposedOn(d, mood - 1)) {
                        assertTrue(coverUp.exposedOn(d, mood), "the same day's draw, so only the threshold moves");
                    }
                }
            }
        }
    }

    /** The mood that counts is the accountant's who knew, while they stay. Once they're fired, or the company closes, they talk. */
    @Test
    void theAccountantWhoKnowsDecidesUntilTheyLeave() {
        for (boolean fire : new boolean[]{true, false}) {
            Exchange exchange = TestCompanies.exchange(3);
            exchange.step(true);
            exchange.deposit(OWNER, 20_000);
            assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Cooked Books"));
            UUID accountant = TestCompanies.applicants(exchange).getFirst().id();
            assertEquals(Exchange.Result.OK, exchange.hire(OWNER, accountant, Staff.Role.ACCOUNTANT));
            checkedDay(exchange);
            assertEquals(Exchange.Result.OK, exchange.forceScandal(OWNER));
            assertEquals(Optional.of(accountant), company(exchange).scandal().orElseThrow().accountant(), "it remembers who knows");
            exchange.answerScandal(OWNER, Scandal.COVER_UP);
            untilSettled(exchange);
            Scandal.CoverUp coverUp = exchange.coverUps(OWNER).getFirst();
            assertEquals(Optional.of(accountant), coverUp.accountant());
            Staff knower = company(exchange).employee(accountant);
            int mood = knower.mood() == Staff.NO_MOOD ? Scandal.UNREVIEWED : knower.mood();
            assertEquals(mood, exchange.knowerMood(OWNER, coverUp), "their mood as the owner last read it");
            Exchange copy = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                    Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
            assertEquals(coverUp, copy.coverUps(OWNER).getFirst(), "who knows is saved");
            if (fire) {
                assertEquals(Exchange.Result.OK, exchange.fire(OWNER, accountant));
            } else {
                assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
            }
            assertEquals(Scandal.GONE, exchange.knowerMood(OWNER, coverUp), fire ? "a fired accountant talks" : "so does a closed company's");
        }
    }

    /** A cover-up saved before moods counted, or forced on a company with no accountant, keeps the old chance. */
    @Test
    void aCoverUpWithNobodyWhoKnowsKeepsTheOldChance() {
        Exchange exchange = scandal(1);
        assertTrue(company(exchange).scandal().orElseThrow().accountant().isEmpty());
        exchange.answerScandal(OWNER, Scandal.COVER_UP);
        untilSettled(exchange);
        assertEquals(Scandal.UNKNOWN, exchange.knowerMood(OWNER, exchange.coverUps(OWNER).getFirst()));
    }

    @Test
    void aCoverUpThatComesOutChargesTheCompanyAndFinesTheOwner() {
        Exchange exchange = coveredUp(ScandalTest::exposedAt, false);
        long base = base(exchange);
        long vault = company(exchange).vaultCents();
        long balance = exchange.account(OWNER).balance();
        long treasury = exchange.treasury().balance();
        long fines = exchange.ledger().total(Ledger.Line.FINES);
        exchange.account(OWNER).takeNotices();
        untilCoverUpEnds(exchange);
        assertTrue(exposedAt(exchange));
        long cost = Math.round(base * Scandal.EXPOSED_SHARE);
        long fine = Math.round(base * Scandal.FINE_SHARE);
        assertEquals(vault - cost, company(exchange).vaultCents(), "the company that covered it up pays");
        assertEquals(balance - fine, exchange.account(OWNER).balance(), "the owner pays the fine");
        assertEquals(fine, exchange.ledger().total(Ledger.Line.FINES) - fines);
        assertEquals(treasury + fine, exchange.treasury().balance());
        assertEquals(fine, exchange.account(OWNER).finesPaid());
        assertFalse(exchange.account(OWNER).taxFrozen(), "a fine for a cover-up isn't arrears");
        assertTrue(exchange.account(OWNER).takeNotices().stream().anyMatch(notice -> notice.key().equals("scandal_exposed")));
        News headline = exchange.market().news().stream().filter(news -> news.id().startsWith("cover_up_exposed_")).findFirst().orElseThrow();
        assertEquals(List.of("Cooked Books", "?"), headline.args(), "the headline names the company and its owner");
    }

    @Test
    void closingTheCompanyDoesntEscapeACoverUp() {
        Exchange exchange = coveredUp(ScandalTest::exposedAt, true);
        assertTrue(exchange.company(OWNER).isEmpty());
        long base = base(exchange);
        long balance = exchange.account(OWNER).balance();
        long basis = exchange.account(OWNER).companyBasis();
        untilCoverUpEnds(exchange);
        long cost = Math.round(base * Scandal.EXPOSED_SHARE);
        long fine = Math.round(base * Scandal.FINE_SHARE);
        assertEquals(balance - cost - fine, exchange.account(OWNER).balance(), "the owner pays it all once the company is gone");
        assertEquals(cost, exchange.ledger().total(Ledger.Line.COVER_UPS));
        assertEquals(basis + cost, exchange.account(OWNER).companyBasis(), "paying a company's cost counts as putting money in");
    }

    @Test
    void whatACoverUpCouldCostIsHeldBackFromWithdrawals() {
        Exchange exchange = coveredUp(ScandalTest::exposedAt, true);
        long risk = Math.round(base(exchange) * Scandal.EXPOSED_SHARE) + Math.round(base(exchange) * Scandal.FINE_SHARE);
        exchange.withdraw(OWNER, 1_000_000);
        assertTrue(exchange.account(OWNER).balance() >= risk, "withdrawing everything leaves what it could cost");
        long left = exchange.account(OWNER).balance();
        untilCoverUpEnds(exchange);
        assertEquals(left - risk, exchange.account(OWNER).balance(), "so it's paid in full when it comes out");
    }

    /**
     * A cover-up that comes out with closing everything not enough to pay for it, because the money held back for it went into shares
     * that then fell: they're sold by a margin call the day after.
     */
    private record Unpaid(Exchange exchange, long cost, long fine) {
    }

    private static Unpaid unpaidCoverUp(boolean taxed) {
        Exchange exchange = coveredUp(ScandalTest::exposedAt, true);
        exchange.setTaxEnabled(taxed);
        long cost = Math.round(base(exchange) * Scandal.EXPOSED_SHARE);
        long fine = Math.round(base(exchange) * Scandal.FINE_SHARE);
        exchange.withdraw(OWNER, 1_000_000);
        Market.Stock stock = exchange.market().stock("CROP");
        long shares = (long) (exchange.account(OWNER).balance() * 0.9 / stock.priceCents());
        assertEquals(Exchange.Result.OK, exchange.buy(OWNER, "CROP", shares), "held-back money can buy shares that keep their value");
        // Fair value too, or the price drifts back up before the cover-up comes out.
        stock.move(Math.log(0.02));
        stock.logFair += Math.log(0.02);
        long left = exchange.account(OWNER).balance() + Pricing.sell(stock.company(), stock.priceCents(), shares).total();
        assertTrue(left < cost / 2, "closing everything no longer pays for it");
        untilCoverUpEnds(exchange);
        assertTrue(exposedAt(exchange));
        checkedDay(exchange);
        assertEquals(0, exchange.account(OWNER).shares("CROP"), "a margin call sold the shares");
        return new Unpaid(exchange, cost, fine);
    }

    /** Runs hours up to and including the next week's end, which is tax day. */
    private static void toWeekEnd(Exchange exchange) {
        do {
            exchange.step(EconomySimulation.open(exchange.market().currentStep()));
            assertEquals(0, exchange.ledgerMismatch());
        } while (exchange.market().currentStep() % Exchange.DIVIDEND_INTERVAL != 0);
    }

    /**
     * What's held back can still be spent on shares, which can lose value. Whatever closing everything wouldn't pay stays a debt, as
     * arrears, the way unpaid tax does, rather than being forgiven. With tax off, arrears are never fined, as unpaid tax isn't.
     */
    @Test
    void whatACoverUpCantCollectStaysADebt() {
        Unpaid unpaid = unpaidCoverUp(false);
        Exchange exchange = unpaid.exchange();
        long cost = unpaid.cost();
        long fine = unpaid.fine();
        Account account = exchange.account(OWNER);
        assertEquals(cost, exchange.ledger().total(Ledger.Line.COVER_UPS), "charged in full");
        assertEquals(fine, account.finesPaid(), "and fined in full");
        assertTrue(account.balance() < 0, "leaving a debt of what the shares didn't pay");
        assertEquals(-account.balance(), account.arrears(), "kept as arrears once the shares are gone");
        long debt = account.balance();
        for (int week = 0; week < 3; week++) {
            toWeekEnd(exchange);
        }
        assertEquals(debt, account.balance(), "a debt with no shares behind it doesn't grow");
        assertEquals(fine, account.finesPaid(), "with tax off, nobody fines arrears");
        assertFalse(account.taxFrozen());
    }

    /**
     * A cover-up's arrears get at least the week a tax day's do before they're fined, however close to a tax day it comes out, and its
     * own fine is never fined again, as a tax day's fine isn't.
     */
    @Test
    void aCoverUpsDebtWaitsAWeekAndItsFineIsNeverFinedAgain() {
        Unpaid unpaid = unpaidCoverUp(true);
        // Through a save, which must keep how much is still waiting.
        Exchange exchange = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, unpaid.exchange()).getOrThrow()).getOrThrow());
        exchange.setTaxEnabled(true);
        long fine = unpaid.fine();
        Account account = exchange.account(OWNER);
        long arrears = account.arrears();
        assertTrue(arrears > fine, "more is unpaid than the fine: " + Money.format(arrears));
        toWeekEnd(exchange);
        assertEquals(fine, account.finesPaid(), "not fined at the first tax day after it came out");
        assertFalse(account.taxFrozen());
        for (int week = 0; week < 2 && account.finesPaid() == fine; week++) {
            toWeekEnd(exchange);
        }
        assertEquals(fine + Treasury.fineOn(arrears - fine), account.finesPaid(), "fined once, on everything but the cover-up's own fine");
        assertTrue(account.taxFrozen());
        toWeekEnd(exchange);
        assertEquals(fine + Treasury.fineOn(arrears - fine), account.finesPaid(), "and never again");
    }

    @Test
    void aCoverUpNobodyFindsIsBuriedAndReleased() {
        Exchange exchange = coveredUp(e -> !exposedAt(e), true);
        long balance = exchange.account(OWNER).balance();
        exchange.account(OWNER).takeNotices();
        untilCoverUpEnds(exchange);
        assertEquals(balance, exchange.account(OWNER).balance());
        assertTrue(exchange.account(OWNER).takeNotices().stream().anyMatch(notice -> notice.key().equals("scandal_buried")));
        exchange.withdraw(OWNER, 1_000_000);
        assertTrue(exchange.account(OWNER).balance() < Money.CENTS_PER_EMERALD, "nothing is held back once it's buried");
    }

    @Test
    void closingBeforePaydaySettlesItAsAnswered() {
        Exchange exchange = scandal(13);
        exchange.answerScandal(OWNER, Scandal.COVER_UP);
        long losses = exchange.ledger().total(Ledger.Line.COMPANY_LOSSES);
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        assertEquals(Math.round(QUARRY.capitalCents() * Scandal.COVER_UP_SHARE), exchange.ledger().total(Ledger.Line.COMPANY_LOSSES) - losses);
        assertEquals(1, exchange.coverUps(OWNER).size(), "the cover-up goes with the owner");
        assertEquals(0, exchange.ledgerMismatch());

        Exchange silent = scandal(13);
        silent.closeCompany(OWNER);
        assertTrue(silent.coverUps(OWNER).isEmpty());
        assertTrue(silent.market().news().stream().anyMatch(news -> news.id().equals("company_restating")), "closing doesn't hide it");
    }

    @Test
    void refoundingKeepsTheCoverUpWithTheOwner() {
        Exchange exchange = coveredUp(ScandalTest::exposedAt, true);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Clean Slate"));
        long vault = company(exchange).vaultCents();
        long balance = exchange.account(OWNER).balance();
        long base = base(exchange);
        exchange.forgetCompanyHistory(OWNER);
        assertEquals(1, exchange.coverUps(OWNER).size(), "an operator's fresh start isn't a pardon");
        untilCoverUpEnds(exchange);
        assertEquals(vault, company(exchange).vaultCents(), "the new company owes nothing for the old one");
        assertEquals(balance - Math.round(base * Scandal.EXPOSED_SHARE) - Math.round(base * Scandal.FINE_SHARE), exchange.account(OWNER).balance());
    }

    @Test
    void scandalsAndCoverUpsAreSaved() {
        Exchange exchange = scandal(17);
        exchange.answerScandal(OWNER, Scandal.COVER_UP);
        untilSettled(exchange);
        assertEquals(Exchange.Result.OK, exchange.forceScandal(OWNER));
        exchange.answerScandal(OWNER, Scandal.COVER_UP);
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        assertEquals(company(exchange).scandal(), company(loaded).scandal());
        assertEquals(exchange.coverUps(OWNER), loaded.coverUps(OWNER));
        for (int d = 0; d < 30; d++) {
            checkedDay(exchange);
            checkedDay(loaded);
        }
        assertEquals(exchange.account(OWNER).balance(), loaded.account(OWNER).balance());
        assertEquals(company(exchange).vaultCents(), company(loaded).vaultCents());
        assertEquals(exchange.coverUps(OWNER), loaded.coverUps(OWNER));
    }
}
