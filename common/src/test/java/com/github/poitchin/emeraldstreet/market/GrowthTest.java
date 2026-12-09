package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.assertBooksBalance;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.calendarDays;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.expandCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Growth: any company can lock spare money into its capital, any amount at a time and up to {@link Growth#MAX_SCALE} times its type's,
 * which multiplies everything it does, for a fee that rises with size. Each full step of size opens a place for a crew lead, whom that
 * step's hired hands copy. A listed company's owner can take a carry on what the public's shares earn.
 */
class GrowthTest {
    private static final UUID OWNER = new UUID(22, 1);
    private static final UUID BUYER = new UUID(22, 2);
    private static final long E = Money.CENTS_PER_EMERALD;
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    private static final String TICKER = "GROW";

    private static Exchange listed(int premiumPercent, int carryPercent, boolean staffed) {
        return listed(11, premiumPercent, carryPercent, staffed);
    }

    private static Exchange listed(long seed, int premiumPercent, int carryPercent, boolean staffed) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.deposit(OWNER, 10_000);
        exchange.deposit(BUYER, 10_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Big Rock"));
        if (staffed) {
            TestCompanies.applicants(exchange).stream().limit(QUARRY.teamSize())
                    .forEach(worker -> exchange.hire(OWNER, worker.id(), Staff.Role.WORKER));
        }
        for (int day = 0; day < Listing.MIN_DAYS; day++) {
            calendarDays(exchange, 1);
            TestCompanies.grantRaises(exchange, OWNER);
        }
        assertEquals(Exchange.Result.OK, exchange.goPublic(OWNER, TICKER, premiumPercent, carryPercent));
        return exchange;
    }

    private static PlayerCompany company(Exchange exchange) {
        return exchange.company(OWNER).orElseThrow();
    }

    private static Listing listing(Exchange exchange) {
        return company(exchange).listing().orElseThrow();
    }

    @Test
    void anyCompanyGrowsFromSpareMoneyForAFeeThatRisesWithSize() {
        Exchange exchange = TestCompanies.exchange(11);
        exchange.deposit(OWNER, 100_000);
        foundCompany(exchange, OWNER, QUARRY.id(), "Big Rock");
        PlayerCompany company = company(exchange);
        assertEquals(Exchange.Result.NO_SPARE, expandCompany(exchange, OWNER), "the capital itself can't be locked twice");
        exchange.fundCompany(OWNER, 1_000);
        long vault = company.vaultCents();
        long treasury = exchange.treasury().balance();
        assertEquals(Exchange.Result.FULL_SIZE, exchange.expandCompany(OWNER, Growth.maxCapital(QUARRY)), "never past the limit");
        assertEquals(Exchange.Result.NO_SPARE, exchange.expandCompany(OWNER, 1_000 * E), "the fee is paid from the spare money too");
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 500 * E), "a private company grows");
        // 2,000 x 0.25 x 0.25 squared / 2.
        long fee = 1563;
        assertEquals(fee, Growth.fee(QUARRY, QUARRY.capitalCents(), 500 * E));
        assertEquals(QUARRY.capitalCents() + 500 * E, company.capitalCents());
        assertEquals(1.25, company.scale(), 1e-9);
        assertEquals(vault - fee, company.vaultCents(), "only the fee leaves the vault");
        assertEquals(treasury + fee, exchange.treasury().balance(), "and goes to the Treasury");
        assertEquals(fee, exchange.ledger().total(Ledger.Line.GROWTH_FEES));
        assertBooksBalance(exchange, "after growing");

        // The fee on each emerald is a quarter of the size above the start, so the next 500 cost three times as much.
        assertEquals(3 * fee, Growth.fee(QUARRY, company.capitalCents(), 500 * E), 2);
        assertEquals(0.0625, Growth.feeRate(QUARRY, company.capitalCents()), 1e-9);

        exchange.fundCompany(OWNER, 60_000);
        assertEquals(Exchange.Result.OK, expandCompany(exchange, OWNER), "as much as the spare money allows");
        assertEquals(Growth.PRIVATE_MAX_SCALE, company.scale(), 1e-9, "a private company stops at the private cap");
        assertEquals(Exchange.Result.FULL_SIZE, expandCompany(exchange, OWNER));
        assertEquals(Growth.feeTo(QUARRY, company.capitalCents()), exchange.ledger().total(Ledger.Line.GROWTH_FEES),
                "the fees add up to the fee for the whole growth");
        assertEquals((int) Growth.PRIVATE_MAX_SCALE - 1, company.leadPlaces(), "a place for each full step above the start");
        assertBooksBalance(exchange, "after growing to the private limit");

        // Going public with 0 public shares stays at the private cap; selling the 50% float unlocks Growth.MAX_SCALE (x10).
        calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, exchange.goPublic(OWNER, TICKER, 0, 0));
        assertEquals(Exchange.Result.FULL_SIZE, expandCompany(exchange, OWNER), "a 0-share listing must not bypass the private cap");
        assertEquals(Growth.PRIVATE_MAX_SCALE, company.scale(), 1e-9);
        exchange.deposit(BUYER, 100_000);
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, listing(exchange).sharesLeft()));
        assertEquals(Exchange.Result.OK, expandCompany(exchange, OWNER), "selling the public float unlocks scaling past the private cap");
        assertEquals(Growth.MAX_SCALE, company.scale(), 1e-9);
        assertEquals(Exchange.Result.FULL_SIZE, expandCompany(exchange, OWNER));
        assertEquals(9, company.leadPlaces(), "nine lead places at x10");
        assertBooksBalance(exchange, "after growing to the public limit");
    }

    /**
     * Public growth: a 0-share listing gets no fee discount, primary public issuance waives growth fees on the deployed capital
     * (path-independently, and clamped if paid out as dividends instead), and the slope falls linearly to PUBLIC_FEE_SLOPE at 50% float.
     */
    @Test
    void publicFloatLowersSlopeAndPrimaryIssuanceWaivesGrowthFees() {
        Exchange exchange = listed(0, 0, false);
        PlayerCompany company = company(exchange);
        // 0 public shares -> slope is still the private FEE_SLOPE.
        assertEquals(Growth.FEE_SLOPE, Growth.feeSlope(company), 1e-9);

        // 1 share bought -> barely moves the slope (blocks 1-share alt discount exploits).
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 1));
        assertTrue(Growth.feeSlope(company) > Growth.FEE_SLOPE - 0.002, "one share must not unlock the public slope");

        // Buy the rest of the 50% float -> slope reaches PUBLIC_FEE_SLOPE and primaryCredit covers the issued capital.
        long left = listing(exchange).sharesLeft();
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, left));
        assertEquals(Growth.PUBLIC_FEE_SLOPE, Growth.feeSlope(company), 1e-9);
        long credit = listing(exchange).primaryCreditCents();
        assertEquals(QUARRY.capitalCents(), credit, "primary proceeds equal the vault inflow");

        // Deploying the primary proceeds into capital pays 0 growth fee and leaves book value untouched.
        double bookBefore = company.bookPerShare();
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, credit));
        assertEquals(0, exchange.ledger().total(Ledger.Line.GROWTH_FEES), "primary-funded growth pays no fee");
        assertEquals(0, listing(exchange).primaryCreditCents());
        assertEquals(bookBefore, company.bookPerShare(), 1e-9, "buyers take zero immediate book-value haircut");
        assertEquals(2.0, company.scale(), 1e-9);

        // Further growth from retained earnings (keeping 50% float) pays PUBLIC_FEE_SLOPE (0.15) instead of 0.25.
        TestCompanies.earn(exchange, OWNER, 5_000 * E);
        long capBefore = company.capitalCents();
        long extra = QUARRY.capitalCents(); // x2 -> x3
        long expectedPublicFee = Growth.fee(QUARRY, capBefore, extra, Growth.PUBLIC_FEE_SLOPE, 0);
        long privateFee = Growth.fee(QUARRY, capBefore, extra, Growth.FEE_SLOPE, 0);
        assertTrue(expectedPublicFee < privateFee, "public slope is gentler than private");
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, extra));
        assertEquals(expectedPublicFee, exchange.ledger().total(Ledger.Line.GROWTH_FEES));
        assertBooksBalance(exchange, "after public growth");

        // Taking private after growing past PRIVATE_MAX_SCALE preserves locked capital and blocks further private expansion.
        exchange.fundCompany(OWNER, 5_000);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 500 * E)); // x3.25
        assertTrue(company.scale() > Growth.PRIVATE_MAX_SCALE);
        exchange.deposit(OWNER, 10_000);
        assertEquals(Exchange.Result.OK, exchange.takePrivate(OWNER));
        assertEquals(3.25, company.scale(), 1e-9, "locked growth survives take-private");
        assertEquals(Exchange.Result.FULL_SIZE, expandCompany(exchange, OWNER), "cannot expand further while private above cap");
        assertBooksBalance(exchange, "after take-private above private cap");
    }

    /** Primary-funded growth credit is path-independent and clamped when spare cash is paid out as dividends instead of locked. */
    @Test
    void primaryCreditIsPathIndependentAndClampedOnPayout() {
        long[] fees = new long[2];
        for (int split = 0; split < 2; split++) {
            Exchange exchange = listed(0, 0, false);
            assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 50)); // 500e primary credit
            exchange.fundCompany(OWNER, 2_000);
            if (split == 0) {
                assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 1_500 * E + 19));
            } else {
                for (int i = 0; i < 1_500; i++) {
                    assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, E));
                }
                assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 19));
            }
            fees[split] = exchange.ledger().total(Ledger.Line.GROWTH_FEES);
            assertBooksBalance(exchange, "after primary-credit growth split=" + split);
        }
        assertTrue(fees[0] > 0);
        assertEquals(fees[0], fees[1], "primary credit growth must be path-independent to the cent");

        // Paying out IPO proceeds as a dividend clears the unused primary credit.
        Exchange payout = listed(0, 0, false);
        assertEquals(Exchange.Result.OK, payout.buy(BUYER, TICKER, 50));
        assertTrue(listing(payout).primaryCreditCents() > 0);
        payout.takeCompanyProfit(OWNER);
        assertEquals(0, listing(payout).primaryCreditCents(), "paying out spare cash forfeits unused primary growth credit");
        assertBooksBalance(payout, "after dividend clamps primary credit");
    }

    /**
     * Buyback followed by primary re-issuance must not launder retained earnings into fee-free primaryCreditCents.
     */
    @Test
    void buybackAndPrimaryReissueCannotLaunderRetainedEarningsIntoFeeFreeCredit() {
        Exchange exchange = listed(0, 0, false);
        PlayerCompany company = company(exchange);
        long floatShares = listing(exchange).sharesLeft();
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, floatShares));
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, listing(exchange).primaryCreditCents()));
        assertEquals(0, exchange.ledger().total(Ledger.Line.GROWTH_FEES));

        // Company earns retained profit (0 primary credit).
        TestCompanies.earn(exchange, OWNER, 10_000 * E);
        assertEquals(0, listing(exchange).primaryCreditCents());

        // Alt sells shares to a vault buyback at book value and immediately re-buys them as primary shares.
        long bookPx = (long) Math.floor(company.bookPerShare());
        long qty = Math.min(floatShares, company.profitAvailableCents() / bookPx);
        assertTrue(qty > 0);
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BUYER, TICKER, false, qty, bookPx));
        assertEquals(Exchange.Result.OK, exchange.buyback(OWNER, qty * bookPx));
        assertTrue(listing(exchange).primaryRetiredCents() >= qty * bookPx, "buyback from retained earnings records retired primary debt");

        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, qty));
        assertEquals(0, listing(exchange).primaryCreditCents(), "re-issuing retired shares must not mint fee-free growth credit");
        long extra = QUARRY.capitalCents();
        long expectedFee = Growth.fee(QUARRY, company.capitalCents(), extra, Growth.PUBLIC_FEE_SLOPE, 0);
        assertTrue(expectedFee > 0);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, extra));
        assertEquals(expectedFee, exchange.ledger().total(Ledger.Line.GROWTH_FEES), "laundered cash still pays the full public growth fee");
        assertBooksBalance(exchange, "after blocked buyback-reissue laundering");
    }

    /**
     * If a founder sells excess founder shares down to carryShares (so baseFounder == 0 while publicShares > 0), the company is still
     * fully floated and must keep PUBLIC_FEE_SLOPE and MAX_SCALE rather than snapping back to private limits.
     */
    @Test
    void sellingFounderSharesDownToCarrySharesKeepsPublicSlopeAndScale() {
        assertEquals(Growth.PUBLIC_FEE_SLOPE, Growth.feeSlope(true, 250, 250, 250), 1e-9);
        assertEquals(Growth.MAX_SCALE, Growth.maxScale(true, 250, 250, 250), 1e-9);
        assertEquals(Growth.FEE_SLOPE, Growth.feeSlope(true, 250, 0, 250), 1e-9);
        assertEquals(Growth.PRIVATE_MAX_SCALE, Growth.maxScale(true, 250, 0, 250), 1e-9);
    }

    /** Growing in many small steps costs exactly what growing in one does, to the cent, so nobody can split a growth to save on it. */
    @Test
    void theFeeIsTheSameHoweverTheGrowthIsSplit() {
        long[] fees = new long[2];
        for (int split = 0; split < 2; split++) {
            Exchange exchange = TestCompanies.exchange(11);
            exchange.deposit(OWNER, 20_000);
            foundCompany(exchange, OWNER, QUARRY.id(), "Big Rock");
            exchange.fundCompany(OWNER, 8_000);
            if (split == 0) {
                assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 3_000 * E + 37));
            } else {
                for (int i = 0; i < 3_000; i++) {
                    assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, E));
                }
                assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 37));
            }
            fees[split] = exchange.ledger().total(Ledger.Line.GROWTH_FEES);
            assertBooksBalance(exchange, "after growing in " + (split == 0 ? "one step" : "3,001"));
        }
        assertTrue(fees[0] > 0);
        assertEquals(fees[0], fees[1]);
    }

    @Test
    void aCompanyWithALoanCantGrow() {
        Exchange exchange = TestCompanies.exchange(11);
        exchange.deposit(OWNER, 10_000);
        assertEquals(Exchange.Result.OK, exchange.foundCompany(OWNER, QUARRY.id(), "Big Rock", true));
        exchange.fundCompany(OWNER, 500);
        assertEquals(Exchange.Result.NO_SPARE, exchange.expandCompany(OWNER, 100 * E), "spare money repays the loan first");
    }

    @Test
    void eachFullStepOpensAPlaceForACrewLead() {
        Exchange exchange = TestCompanies.exchange(11);
        exchange.deposit(OWNER, 20_000);
        foundCompany(exchange, OWNER, QUARRY.id(), "Big Rock");
        PlayerCompany company = company(exchange);
        List<Person> people = TestCompanies.applicants(exchange);
        assertEquals(Exchange.Result.NO_VACANCY, exchange.hire(OWNER, people.get(0).id(), Staff.Role.LEAD), "no place before a full step");
        exchange.fundCompany(OWNER, 5_000);
        exchange.expandCompany(OWNER, QUARRY.capitalCents() - E);
        assertEquals(0, company.leadPlaces(), "a step isn't full until it's whole");
        int pool = exchange.pool().size();
        exchange.expandCompany(OWNER, E);
        assertEquals(1, company.leadPlaces());
        assertEquals(pool + 1, exchange.pool().size(), "the pool draws someone for the new place");
        assertEquals(Exchange.Result.OK, exchange.hire(OWNER, people.get(0).id(), Staff.Role.LEAD));
        assertEquals(Exchange.Result.NO_VACANCY, exchange.hire(OWNER, people.get(1).id(), Staff.Role.LEAD), "one place for one step");
        assertEquals(Staff.Role.LEAD, company.employee(people.get(0).id()).role());
    }

    /**
     * Someone alike in every way, hidden or not, to every other twin: in the pool with the same savings, and hired on the same day at the
     * same pay, so they all feel and work the same every day.
     */
    private static Staff twin(Exchange exchange, int index, Staff.Role role) {
        UUID id = new UUID(99, index);
        JsonObject person = new JsonObject();
        person.addProperty("id", id.toString());
        person.addProperty("name", "Twin " + index);
        person.addProperty("personality", Temperament.MOMENTUM.id());
        person.addProperty("skill", 1.1);
        person.addProperty("greed", 0.5);
        person.addProperty("loyalty", 0.5);
        person.addProperty("cv_line", 0);
        exchange.pool().admit(Person.CODEC.parse(JsonOps.INSTANCE, person).getOrThrow(), Pool.COMFORTABLE_CENTS);
        JsonObject staff = new JsonObject();
        staff.addProperty("person", id.toString());
        staff.addProperty("name", "Twin " + index);
        staff.addProperty("personality", Temperament.MOMENTUM.id());
        staff.addProperty("role", role.id());
        staff.addProperty("skill", 1.1);
        staff.addProperty("claim", 1.2);
        staff.addProperty("pay", 230);
        return Staff.CODEC.parse(JsonOps.INSTANCE, staff).getOrThrow();
    }

    /**
     * A quarry of identical workers, run for 120 days in four worlds at this scale, optionally with a crew lead identical to them.
     * Returns its profit.
     */
    private static long twinsProfit(double scale, boolean lead) {
        long profit = 0;
        for (long seed = 11; seed < 15; seed++) {
            Exchange exchange = TestCompanies.exchange(seed);
            exchange.deposit(OWNER, 20_000);
            foundCompany(exchange, OWNER, QUARRY.id(), "Big Rock");
            PlayerCompany company = company(exchange);
            for (int i = 0; i < QUARRY.teamSize(); i++) {
                company.hire(twin(exchange, i, Staff.Role.WORKER));
            }
            long grow = Math.round(QUARRY.capitalCents() * (scale - 1));
            if (grow > 0) {
                exchange.fundCompany(OWNER, (grow + Growth.fee(QUARRY, QUARRY.capitalCents(), grow)) / E + 1);
                assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, grow));
            }
            if (lead) {
                assertTrue(company.hasRoomFor(Staff.Role.LEAD, QUARRY));
                company.hire(twin(exchange, QUARRY.teamSize(), Staff.Role.LEAD));
            }
            long start = company.vaultCents() - company.capitalCents() - company.wagesDueCents();
            for (int day = 0; day < 120; day++) {
                calendarDays(exchange, 1);
                TestCompanies.grantRaises(exchange, OWNER);
            }
            assertTrue(exchange.company(OWNER).isPresent());
            profit += company.vaultCents() - company.capitalCents() - company.wagesDueCents() - start;
            assertEquals(0, exchange.ledgerMismatch());
        }
        return profit;
    }

    /**
     * Twice the size with a crew lead equal to the workers earns twice as much, and a place left empty earns what a lead equal to
     * them would, so growing before the place is filled loses nothing.
     */
    @Test
    void anEqualLeadEarnsWhatAnEmptyPlaceDoes() {
        long one = twinsProfit(1, false);
        long empty = twinsProfit(2, false);
        long led = twinsProfit(2, true);
        System.out.printf("growth: 120 days of a quarry of twins in 4 worlds earned %s at scale 1, %s at scale 2 and %s at scale 2 with an equal lead%n",
                Money.format(one), Money.format(empty), Money.format(led));
        assertTrue(one > 0, "the quarry should make money in these worlds");
        assertEquals(empty, led, "an equal lead changes nothing, to the cent");
        assertEquals(2.0, led / (double) one, 0.02, "twice the size with an equal lead, twice the profit");
    }

    /** The hands of a step without a lead copy the staff exactly as before leads existed, and so do those of the part of a step at the top. */
    @Test
    void anEmptyPlaceEarnsExactlyWhatTodaysHandsDo() {
        Exchange exchange = TestCompanies.exchange(11);
        exchange.deposit(OWNER, 20_000);
        foundCompany(exchange, OWNER, QUARRY.id(), "Big Rock");
        PlayerCompany company = company(exchange);
        for (int i = 0; i < QUARRY.teamSize(); i++) {
            company.hire(twin(exchange, i, Staff.Role.WORKER));
        }
        List<Staff> workers = company.staff();
        double skill = workers.stream().mapToDouble(person -> person.skill * company.work(person)).sum();
        long wages = workers.stream().mapToLong(Staff::payCents).sum();
        for (double scale : new double[]{1, 1.37, 2, 2.6, 3.4}) {
            PlayerCompany.Crews crews = company.crews(scale, workers, List.of());
            assertEquals(skill * scale, crews.skill(), "skill at x" + scale);
            assertEquals(Math.round(wages * (scale - 1)), crews.pay(), "pay at x" + scale);
        }
        // With a lead in the first place, the half step above x2 still copies the staff.
        Staff lead = twin(exchange, 9, Staff.Role.LEAD);
        PlayerCompany.Crews half = company.crews(2.5, workers, List.of(lead));
        double leadSkill = workers.size() * lead.skill * company.work(lead);
        assertEquals(skill * 1.5 + leadSkill, half.skill(), 1e-9);
        assertEquals(Math.round(wages * 0.5 + wages - lead.payCents()), half.pay());
    }

    /** A better lead's step earns more, and the other hands of that step are paid what the lead is. */
    @Test
    void aLeadsStepCopiesTheLead() {
        Exchange exchange = TestCompanies.exchange(11);
        exchange.deposit(OWNER, 20_000);
        foundCompany(exchange, OWNER, QUARRY.id(), "Big Rock");
        PlayerCompany company = company(exchange);
        for (int i = 0; i < QUARRY.teamSize(); i++) {
            company.hire(twin(exchange, i, Staff.Role.WORKER));
        }
        List<Staff> workers = company.staff();
        Person better = TestCompanies.applicants(exchange).stream().max(Comparator.comparingDouble(Person::skill)).orElseThrow();
        Staff lead = Staff.applicant(better, QUARRY, Staff.Role.LEAD);
        PlayerCompany.Crews empty = company.crews(2, workers, List.of());
        PlayerCompany.Crews led = company.crews(2, workers, List.of(lead));
        double base = workers.stream().mapToDouble(person -> person.skill * company.work(person)).sum();
        assertEquals(base + workers.size() * lead.skill * company.work(lead), led.skill(), 1e-9);
        assertTrue(lead.skill > workers.getFirst().skill, "the best of the pool beats the twins");
        assertTrue(led.skill() > empty.skill());
        assertEquals((workers.size() - 1) * lead.payCents(), led.pay(), "the other hands are paid what the lead is");
        assertEquals(workers.size() * workers.getFirst().payCents(), empty.pay());
    }

    /**
     * The same company in the same world, at its starting size and at twice it, with the same staff and the new place empty. Every
     * figure doubles, so the bigger one earns twice as much and no more: growth never pays better per emerald of capital than founding a
     * second company would. {@link #anEqualLeadEarnsWhatAnEmptyPlaceDoes} checks the same with a lead equal to the staff.
     */
    @Test
    void twiceTheSizeEarnsTwiceAsMuchAndNoMore() {
        long[] profits = new long[2];
        for (long seed = 11; seed < 15; seed++) for (int doubled = 0; doubled < 2; doubled++) {
            Exchange exchange = listed(seed, 0, 0, true);
            PlayerCompany company = company(exchange);
            if (doubled == 1) {
                exchange.fundCompany(OWNER, (QUARRY.capitalCents() + Growth.fee(QUARRY, QUARRY.capitalCents(), QUARRY.capitalCents())) / E + 1);
                assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, QUARRY.capitalCents()));
                assertEquals(2, company.scale(), 1e-9);
                assertEquals(1, company.leadPlaces(), "its place is left empty, so its hands copy the staff");
            }
            long start = company.vaultCents() - company.capitalCents() - company.wagesDueCents();
            for (int day = 0; day < 120; day++) {
                calendarDays(exchange, 1);
                TestCompanies.grantRaises(exchange, OWNER);
            }
            assertTrue(exchange.company(OWNER).isPresent());
            profits[doubled] += company.vaultCents() - company.capitalCents() - company.wagesDueCents() - start;
            assertBooksBalance(exchange, "after 120 days at scale " + (doubled + 1));
        }
        System.out.printf("growth: 120 days of a quarry in 4 worlds earned %s at scale 1 and %s at scale 2%n", Money.format(profits[0]), Money.format(profits[1]));
        assertTrue(profits[0] > 0, "the quarry should make money in this world");
        assertEquals(2.0, profits[1] / (double) profits[0], 0.02, "twice the size, twice the profit");
    }

    @Test
    void theCarryIsPaidInSharesWorthExactlyItsPartOfTheGain() {
        // 200 founder shares and 100 public, with a book value of 10 emeralds a share.
        Listing listing = new Listing(TICKER, 200, 100, 0, 0, 20, 0);
        long book = 300 * 10 * E;
        // Each share earns an emerald: the public's 100 emeralds owe 20 of carry.
        Listing paid = listing.earn(E, book + 300 * E);
        long shares = paid.founderShares() - listing.founderShares();
        assertTrue(shares > 0);
        double before = 100.0 * (book + 300 * E) / 300;
        double after = 100.0 * (book + 300 * E) / paid.totalShares();
        double charged = before - after;
        assertTrue(charged <= 20 * E + 1e-6, "never more than the carry: " + charged);
        double share = (double) (book + 300 * E) / paid.totalShares();
        assertTrue(charged > 20 * E - share, "and short of it by less than a share: " + charged);
        assertEquals(20 * E - charged, paid.unpaidGain() * 0.2 * 100, 1e-6, "what a whole share couldn't pay waits");

        // A loss has to be earned back before any more is paid.
        Listing lost = paid.earn(-2 * E, book);
        assertEquals(paid.founderShares(), lost.founderShares());
        assertTrue(lost.unpaidGain() < 0);
        Listing recovered = lost.earn(E, book);
        assertEquals(paid.founderShares(), recovered.founderShares(), "half the loss is still to earn back");

        // Nobody else earned anything while the public held nothing, and a zero carry pays nothing.
        assertEquals(0, new Listing(TICKER, 200, 0, 0, 0, 20, 0).earn(E, book).unpaidGain());
        assertEquals(200, new Listing(TICKER, 200, 100, 0, 0, 0, 0).earn(E, book).founderShares());
    }

    @Test
    void theCarryIsNeverChargedOnMoneyPaidIn() {
        Exchange exchange = listed(100, 20, false);
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 100), "a premium raises book value");
        exchange.fundCompany(OWNER, 500);
        long foundersAfterFund = listing(exchange).founderShares();
        exchange.takeCompanyProfit(OWNER);
        exchange.buy(BUYER, TICKER, 20);
        calendarDays(exchange, 3);
        assertEquals(0, listing(exchange).carryShares(), "a company with no staff earns nothing, so it owes no carry");
        assertEquals(foundersAfterFund, listing(exchange).founderShares(), "no carry shares were minted after funding");
        assertBooksBalance(exchange, "after money in and out");
    }

    /**
     * The same staffed company in the same world, listed with and without a carry, and the same buyer. The vaults are identical, so the
     * carry only moves value from the public's shares to the owner's, and it's a fifth of the public's gain, counted from its high point.
     */
    @Test
    void theCarryMovesAFifthOfThePublicsGainToTheOwnerAndNothingElse() {
        long[] vaults = new long[2];
        double[] buyerValue = new double[2];
        double peakGain = 0;
        double netGain = 0;
        double share = 0;
        for (int run = 0; run < 2; run++) {
            int carry = run == 0 ? 0 : 20;
            Exchange exchange = listed(0, carry, true);
            assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 100));
            PlayerCompany company = company(exchange);
            long founders = listing(exchange).founderShares();
            double start = company.bookPerShare();
            for (int day = 0; day < 90; day++) {
                calendarDays(exchange, 1);
                TestCompanies.grantRaises(exchange, OWNER);
                if (run == 0) {
                    peakGain = Math.max(peakGain, company.bookPerShare() - start);
                }
            }
            vaults[run] = company.vaultCents();
            buyerValue[run] = 100 * company.bookPerShare();
            if (run == 0) {
                netGain = company.bookPerShare() - start;
                share = company.bookPerShare();
            } else {
                assertTrue(listing(exchange).founderShares() > founders, "the owner was paid in shares");
            }
            assertBooksBalance(exchange, "after 90 days with a carry of " + carry);
        }
        assertEquals(vaults[0], vaults[1], "a carry never touches the vault");
        double charged = buyerValue[0] - buyerValue[1];
        System.out.printf("carry: the public's 100 shares gained %s, peaked at %s, and paid %s of carry%n", Money.format(Math.round(100 * netGain)),
                Money.format(Math.round(100 * peakGain)), Money.format(Math.round(charged)));
        assertTrue(netGain > 0, "the quarry should make money in this world");
        assertTrue(charged >= 0.2 * 100 * netGain - 2 * share, "at least a fifth of what the public kept: " + charged);
        assertTrue(charged <= 0.2 * 100 * peakGain + 1, "at most a fifth of its best: " + charged);
    }

    /**
     * The same as {@link #theCarryMovesAFifthOfThePublicsGainToTheOwnerAndNothingElse}, for a listed company that grows with all its spare
     * money towards x3. The growth fees leave the vault outside a day's run, so they count as losses the carry waits for: without that, the
     * public paid a carry on the earnings that only made up for the fees, about 21% of its gain instead of 20.
     */
    @Test
    void aGrowingCompanysCarryWaitsForItsFeesToBeEarnedBack() {
        long target = 3 * QUARRY.capitalCents();
        double[] buyerValue = new double[2];
        long[] fees = new long[2];
        double peakGain = 0;
        double netGain = 0;
        double share = 0;
        for (int run = 0; run < 2; run++) {
            int carry = run == 0 ? 0 : 20;
            Exchange exchange = listed(0, carry, true);
            assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 100));
            PlayerCompany company = company(exchange);
            double start = company.bookPerShare();
            for (int day = 0; day < 360; day++) {
                calendarDays(exchange, 1);
                TestCompanies.grantRaises(exchange, OWNER);
                long room = Math.min(target - company.capitalCents(), Exchange.growthRoomCents(company));
                if (room > 0) {
                    assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, room));
                }
                if (run == 0) {
                    peakGain = Math.max(peakGain, company.bookPerShare() - start);
                }
            }
            buyerValue[run] = 100 * company.bookPerShare();
            fees[run] = exchange.ledger().total(Ledger.Line.GROWTH_FEES);
            if (run == 0) {
                netGain = company.bookPerShare() - start;
                share = company.bookPerShare();
            }
            assertTrue(company.scale() > 2, "it grew most of the way: x" + company.scale());
            assertBooksBalance(exchange, "after a year of growing with a carry of " + carry);
        }
        assertEquals(fees[0], fees[1], "a carry never changes the growth");
        double charged = buyerValue[0] - buyerValue[1];
        System.out.printf("carry while growing: the public's 100 shares gained %s after %s of growth fees, peaked at %s, and paid %s of carry%n",
                Money.format(Math.round(100 * netGain)), Money.format(fees[0]), Money.format(Math.round(100 * peakGain)), Money.format(Math.round(charged)));
        assertTrue(netGain > 0, "the quarry should make money in this world");
        assertTrue(charged >= 0.2 * 100 * netGain - 2 * share, "at least a fifth of what the public kept: " + charged);
        assertTrue(charged <= 0.2 * 100 * peakGain + 1, "at most a fifth of its best: " + charged);
    }

    @Test
    void theCarryCanOnlyComeDown() {
        Exchange exchange = TestCompanies.exchange(11);
        exchange.deposit(OWNER, 10_000);
        foundCompany(exchange, OWNER, QUARRY.id(), "Big Rock");
        calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.BAD_CARRY, exchange.goPublic(OWNER, TICKER, 0, Listing.MAX_CARRY_PERCENT + 1));
        assertEquals(Exchange.Result.NOT_LISTED, exchange.setCarry(OWNER, 5));
        assertEquals(Exchange.Result.OK, exchange.goPublic(OWNER, TICKER, 0, 10));
        assertEquals(Exchange.Result.BAD_CARRY, exchange.setCarry(OWNER, 20), "buyers paid for the carry it had");
        assertEquals(Exchange.Result.OK, exchange.setCarry(OWNER, 5));
        assertEquals(5, listing(exchange).carryPercent());
    }

    @Test
    void closingAGrownCompanyPaysEveryShareItsPartOfAllOfIt() {
        Exchange exchange = listed(0, 20, false);
        exchange.buy(BUYER, TICKER, 100);
        assertEquals(Exchange.Result.OK, expandCompany(exchange, OWNER));
        long vault = company(exchange).vaultCents();
        long total = listing(exchange).totalShares();
        long balance = exchange.account(BUYER).balance();
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        assertEquals(vault * 100 / total, exchange.account(BUYER).balance() - balance, "the expansion comes back with the rest");
        assertBooksBalance(exchange, "after closing a grown company");
    }

    @Test
    void savesKeepTheSizeAndTheCarry() {
        Exchange exchange = listed(0, 20, true);
        exchange.buy(BUYER, TICKER, 100);
        expandCompany(exchange, OWNER);
        calendarDays(exchange, 10);
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        assertEquals(company(exchange).capitalCents(), loaded.company(OWNER).orElseThrow().capitalCents());
        assertEquals(listing(exchange), loaded.company(OWNER).orElseThrow().listing().orElseThrow());
        assertEquals(0, loaded.ledgerMismatch());
    }

    /** Firing severance and headhunter fees paid from a listed company's vault count as Listing.cost so carry isn't charged on earning them back. */
    @Test
    void firingAndHeadhunterCostsReduceUnpaidGainForCarry() {
        Exchange exchange = listed(0, 20, false);
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 50));
        Person worker = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Exchange.Result.OK, exchange.hire(OWNER, worker.id(), Staff.Role.WORKER));
        double bookBeforeFire = company(exchange).bookPerShare();
        assertEquals(Exchange.Result.OK, exchange.fire(OWNER, worker.id()));
        double fireCost = bookBeforeFire - company(exchange).bookPerShare();
        assertTrue(fireCost > 0, "firing severance lowered book value");
        assertEquals(-fireCost, listing(exchange).unpaidGain(), 1e-9, "severance reduces unpaidGain");

        // Poaching retainer paid via payHeadhunter also reduces unpaidGain.
        UUID rival = new UUID(22, 9);
        exchange.deposit(rival, 10_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, rival, QUARRY.id(), "Rival Rock"));
        Person target = TestCompanies.applicants(exchange).stream().filter(p -> !p.id().equals(worker.id())).findFirst().orElseThrow();
        assertEquals(Exchange.Result.OK, exchange.hire(rival, target.id(), Staff.Role.WORKER));
        calendarDays(exchange, Offer.SETTLING_DAYS + 1);
        double gainBeforeOffer = listing(exchange).unpaidGain();
        double bookBeforeOffer = company(exchange).bookPerShare();
        long asking = exchange.applicant(OWNER, target, Staff.Role.WORKER).payCents();
        assertEquals(Exchange.Result.OK, exchange.makeOffer(OWNER, target.id(), Staff.Role.WORKER, asking * 2));
        double retainerCost = bookBeforeOffer - company(exchange).bookPerShare();
        assertTrue(retainerCost > 0, "headhunter retainer lowered book value");
        assertEquals(gainBeforeOffer - retainerCost, listing(exchange).unpaidGain(), 1e-9, "headhunter retainer reduces unpaidGain");
        assertBooksBalance(exchange, "after firing and poaching retainer");
    }
}
