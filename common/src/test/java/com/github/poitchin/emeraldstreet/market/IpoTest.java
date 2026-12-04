package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.calendarDays;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.earn;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.goPublic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Going public: a listed player company's shares are claims on its vault, issued and bought back at book value, so a seller is paid from
 * real money, nobody's shares lose value to anyone else's order, and an owner can never take more of the public's money than their own
 * shares' part of it.
 */
class IpoTest {
    private static final UUID OWNER = new UUID(21, 1);
    private static final UUID BUYER = new UUID(21, 2);
    private static final UUID BORROWER = new UUID(21, 3);
    private static final long E = Money.CENTS_PER_EMERALD;
    private static final BusinessType QUARRY = BusinessType.byId("quarry");
    private static final String TICKER = "ROCK";

    /** A quarry with no staff, a month old, so its vault is still exactly its capital. */
    private static Exchange aged() {
        Exchange exchange = TestCompanies.exchange(9);
        exchange.deposit(OWNER, 5_000);
        exchange.deposit(BUYER, 10_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Gravel Bros"));
        calendarDays(exchange, Listing.MIN_DAYS);
        return exchange;
    }

    private static Exchange listed(int premiumPercent) {
        Exchange exchange = aged();
        assertEquals(Exchange.Result.OK, goPublic(exchange, OWNER, TICKER, premiumPercent));
        return exchange;
    }

    private static PlayerCompany company(Exchange exchange) {
        return exchange.company(OWNER).orElseThrow();
    }

    private static Listing listing(Exchange exchange) {
        return company(exchange).listing().orElseThrow();
    }

    /** The books balance, and the public's shares are what the buyer and the borrower hold. */
    private static void assertBooksAndShares(Exchange exchange, String when) {
        TestCompanies.assertBooksBalance(exchange, when);
        exchange.company(OWNER).flatMap(PlayerCompany::listing).ifPresent(listing ->
                assertEquals(listing.publicShares(), exchange.account(BUYER).shares(TICKER) + exchange.account(BORROWER).shares(TICKER),
                        "the public's shares are what accounts hold, " + when));
    }

    @Test
    void listingNeedsAMonthsRecordAFreeTickerAndNoLoan() {
        Exchange exchange = TestCompanies.exchange(9);
        exchange.deposit(OWNER, 5_000);
        exchange.deposit(BORROWER, 5_000);
        foundCompany(exchange, OWNER, QUARRY.id(), "Gravel Bros");
        exchange.foundCompany(BORROWER, QUARRY.id(), "Leveraged Rock", true);
        assertEquals(Exchange.Result.TOO_YOUNG, goPublic(exchange, OWNER, TICKER, 0));
        calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.LOAN_UNPAID, goPublic(exchange, BORROWER, "LEVR", 0), "the Treasury comes before any shareholder");
        assertEquals(Exchange.Result.BAD_TICKER, goPublic(exchange, OWNER, "rock", 0));
        assertEquals(Exchange.Result.BAD_TICKER, goPublic(exchange, OWNER, "ROCKET", 0));
        assertEquals(Exchange.Result.TICKER_TAKEN, goPublic(exchange, OWNER, "CROP", 0), "a company file's ticker");
        assertEquals(Exchange.Result.BAD_PREMIUM, goPublic(exchange, OWNER, TICKER, Listing.MAX_PREMIUM_PERCENT + 1));
        assertEquals(Exchange.Result.NOT_LISTED, exchange.setIssuePremium(OWNER, 10));

        long balance = exchange.account(OWNER).balance();
        assertEquals(Exchange.Result.OK, goPublic(exchange, OWNER, TICKER, 0));
        long fee = Exchange.listingFee(company(exchange));
        assertEquals(balance - fee, exchange.account(OWNER).balance());
        assertEquals(fee, exchange.ledger().total(Ledger.Line.LISTING_FEES));
        assertEquals(Exchange.Result.ALREADY_LISTED, goPublic(exchange, OWNER, "ROCKS", 0));

        Market.Stock stock = exchange.market().stock(TICKER);
        assertTrue(stock.company().player());
        assertEquals("Gravel Bros", stock.company().name());
        assertEquals(QUARRY.capitalCents() / Listing.LISTING_PRICE_CENTS, listing(exchange).founderShares());
        assertEquals(Listing.LISTING_PRICE_CENTS, stock.midCents(), "a share starts at book value");
        assertTrue(exchange.market().news().stream().anyMatch(news -> news.id().equals("company_listed")));
        assertBooksAndShares(exchange, "after listing");
    }

    @Test
    void sharesAreIssuedAndBoughtBackAtBookValueSoOnlyTheTraderPays() {
        Exchange exchange = listed(0);
        double book = company(exchange).bookPerShare();
        long created = exchange.ledger().netCreated();
        long balance = exchange.account(BUYER).balance();

        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 50));
        long paid = balance - exchange.account(BUYER).balance();
        assertEquals(Pricing.issue(book, 50).total(), paid);
        assertEquals(QUARRY.capitalCents() + 50 * Listing.LISTING_PRICE_CENTS, company(exchange).vaultCents(), "book value went into the vault");
        assertEquals(book, company(exchange).bookPerShare(), 1e-9, "nobody else's shares changed value");
        assertEquals(50, listing(exchange).publicShares());

        // Buyer lists all 50 shares at book value and owner triggers a voluntary vault buyback.
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BUYER, TICKER, false, 50, (long) Math.floor(book)));
        assertEquals(Exchange.Result.OK, exchange.buyback(OWNER, 0));
        long lost = balance - exchange.account(BUYER).balance();
        long gross = 50 * (long) Math.floor(book);
        assertEquals(paid - (gross - Pricing.bookFee(gross)), lost);
        assertTrue(lost > 0 && lost < paid * 0.05, "a round trip costs only the brokerage fees, " + lost);
        assertEquals(book, company(exchange).bookPerShare(), 1e-9);
        assertEquals(QUARRY.capitalCents(), company(exchange).vaultCents());
        assertEquals(-lost, exchange.ledger().netCreated() - created, "nothing was made up: only the fees left");
        assertBooksAndShares(exchange, "after a round trip");
    }

    @Test
    void aPremiumStaysInTheVaultForEveryShare() {
        Exchange exchange = listed(100);
        double book = company(exchange).bookPerShare();
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 20));
        assertEquals(QUARRY.capitalCents() + 20 * 2 * Listing.LISTING_PRICE_CENTS, company(exchange).vaultCents());
        assertTrue(company(exchange).bookPerShare() > book, "the owner's shares gained what the buyer paid above book value");
        assertTrue(exchange.margin(BUYER).value() < exchange.account(BUYER).balance() + 20 * book * 1.5,
                "the buyer's shares are worth book value, well short of what they paid");

        assertEquals(Exchange.Result.OK, exchange.setIssuePremium(OWNER, 0));
        long before = exchange.account(BUYER).balance();
        exchange.buy(BUYER, TICKER, 10);
        assertEquals(Pricing.issue(company(exchange).bookPerShare(), 10).total(), before - exchange.account(BUYER).balance(), 1,
                "the new premium applies from now on");
        assertBooksAndShares(exchange, "after buying at a premium");
    }

    @Test
    void profitTakenIsADividendOnEveryShare() {
        Exchange exchange = listed(0);
        exchange.setTaxEnabled(true);
        exchange.buy(BUYER, TICKER, 100);
        earn(exchange, OWNER, 300 * E);
        PlayerCompany company = company(exchange);
        long spare = company.profitAvailableCents();
        long buyerBalance = exchange.account(BUYER).balance();
        long buyerRealized = exchange.account(BUYER).realized();
        exchange.account(BUYER).takeNotices();

        long own = exchange.takeCompanyProfit(OWNER);
        Listing listing = listing(exchange);
        long theirs = spare * 100 / listing.totalShares();
        assertEquals(spare - theirs, own, "the owner gets their founder shares' part, and the rounding");
        assertEquals(theirs, exchange.account(BUYER).balance() - buyerBalance);
        assertEquals(theirs, exchange.account(BUYER).realized() - buyerRealized, "a dividend is income, taxed like any");
        assertTrue(exchange.account(BUYER).takeNotices().stream().anyMatch(notice -> notice.key().equals("company_dividend")));
        assertEquals(QUARRY.capitalCents(), company.vaultCents());
        long putIn = QUARRY.capitalCents() + QUARRY.feeCents() + Exchange.listingFee(company);
        assertEquals(own - (putIn - QUARRY.capitalCents()), exchange.account(OWNER).companyGains(),
                "corporate tax is on the owner's part only, after the fees they paid");
        calendarDays(exchange, 1);
        assertEquals(Math.round(company.bookPerShare()), exchange.market().stock(TICKER).midCents(), "the price is book value");
        assertBooksAndShares(exchange, "after a dividend");
    }

    @Test
    void buybacksOnlySpendWhatsAboveTheLockedCapital() {
        Exchange exchange = listed(0);
        exchange.buy(BUYER, TICKER, 100);
        // The buyer's money is above the capital, so the owner can pay it out at once: as good as selling a third of the company.
        exchange.takeCompanyProfit(OWNER);
        assertEquals(0, company(exchange).buybackRoomCents());
        assertEquals(Exchange.Result.NO_BIDS, exchange.sell(BUYER, TICKER, 1), "selling requires resting bids on the order book");
        long book = (long) Math.floor(company(exchange).bookPerShare());
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BUYER, TICKER, false, 100, book));
        assertEquals(Exchange.Result.BUYBACK_SHORT, exchange.buyback(OWNER, 0), "the vault can't spend its capital");
        earn(exchange, OWNER, 100 * E);
        assertEquals(Exchange.Result.OK, exchange.buyback(OWNER, 0), "only as much as the spare money buys back");
        assertTrue(listing(exchange).publicShares() < 100 && listing(exchange).publicShares() > 0);
        earn(exchange, OWNER, 2_000 * E);
        assertEquals(Exchange.Result.OK, exchange.buyback(OWNER, 0));
        assertEquals(0, listing(exchange).publicShares());
        assertBooksAndShares(exchange, "after a buyback");
    }

    @Test
    void theOwnerCantTradeTheirOwnSharesNobodyShortsAndThePublicStaysTheSmallerPart() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OWN_SHARES, exchange.buy(OWNER, TICKER, 1));
        assertEquals(Exchange.Result.NO_SHORTS, exchange.sellShort(BUYER, TICKER, 1));
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.marginBuy(BORROWER, TICKER, 1), "shares in a vault are never bought on credit");
        long founder = listing(exchange).founderShares();
        assertEquals(Exchange.Result.NO_SHARES_LEFT, exchange.buy(BUYER, TICKER, founder + 1));
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, founder));
        assertEquals(Exchange.Result.NO_SHARES_LEFT, exchange.buy(BUYER, TICKER, 1));
        assertBooksAndShares(exchange, "after selling every share there is");
    }

    @Test
    void closingPaysEveryShareItsPartOfTheVault() {
        Exchange exchange = listed(0);
        exchange.buy(BUYER, TICKER, 100);
        earn(exchange, OWNER, 300 * E);
        long vault = company(exchange).vaultCents();
        long total = listing(exchange).totalShares();
        long buyerBalance = exchange.account(BUYER).balance();
        long ownerBalance = exchange.account(OWNER).balance();

        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        long theirs = vault * 100 / total;
        assertEquals(theirs, exchange.account(BUYER).balance() - buyerBalance);
        assertEquals(vault - theirs, exchange.account(OWNER).balance() - ownerBalance);
        assertEquals(0, exchange.account(BUYER).shares(TICKER));
        assertNull(exchange.market().stock(TICKER));
        assertTrue(exchange.listedOwner(TICKER).isEmpty());
        assertTrue(exchange.market().news().stream().anyMatch(news -> news.id().equals("company_delisted")));
        assertBooksAndShares(exchange, "after closing");

        // The ticker is free again.
        foundCompany(exchange, OWNER, QUARRY.id(), "Gravel Bros II");
        calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, goPublic(exchange, OWNER, TICKER, 0));
    }

    /** Pro-rata share math must not overflow long when vault and share counts are large. */
    @Test
    void proRataShareDoesNotOverflowOnLargeAmounts() {
        long halfMax = Long.MAX_VALUE / 2;
        assertEquals(halfMax / 2, Money.share(halfMax, 1_000_000L, 2_000_000L));
        assertEquals(-(halfMax / 2), Money.share(-halfMax, 1_000_000L, 2_000_000L));
    }

    @Test
    void aBankruptListedCompanyPaysItsShareholdersNothing() {
        Exchange exchange = TestCompanies.exchange(9);
        exchange.deposit(OWNER, 5_000);
        exchange.deposit(BUYER, 10_000);
        // A startup's sales never cover its wages, so nothing refills the vault. It can't list now, but one listed before then still trades.
        BusinessType startup = BusinessType.byId("disruptive_startup");
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, startup.id(), "Synergy.io"));
        calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, exchange.listings.goPublic(OWNER, TICKER, 0, 0, 0, true));
        exchange.setTraders(true, true);
        calendarDays(exchange, 1);
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 10));
        exchange.applicants().stream().sorted(Comparator.comparing(Person::name)).limit(startup.teamSize())
                .forEach(worker -> exchange.hire(OWNER, worker.id(), Staff.Role.WORKER));
        // As if a run of disasters had emptied it.
        long lost = company(exchange).vaultCents();
        company(exchange).payFromVault(lost);
        exchange.ledger().add(Ledger.Line.COMPANY_LOSSES, lost);
        exchange.ledger().add(Ledger.Line.IN_COMPANIES, -lost);
        long balance = exchange.account(BUYER).balance();
        for (int day = 0; day < 4 * PlayerCompany.PAYDAY_INTERVAL && exchange.company(OWNER).isPresent(); day++) {
            calendarDays(exchange, 1);
        }
        assertFalse(exchange.company(OWNER).isPresent(), "three missed paydays wind it up");
        assertEquals(0, exchange.account(BUYER).shares(TICKER));
        assertEquals(balance, exchange.account(BUYER).balance(), "limited liability: the shares are worth nothing");
        assertTrue(exchange.account(BUYER).realized() < 0);
        assertNull(exchange.market().stock(TICKER));
        assertEquals(0, exchange.ledgerMismatch());
    }

    /**
     * Pump and dump: list at the highest premium, sell to someone who believes in it, and close at once. The owner gets only their founder
     * shares' part of what the buyer paid above book value, since everything a listed company pays out goes to every share.
     */
    @Test
    void anOwnerWhoSellsAtAPremiumAndClosesKeepsOnlyTheirSharesPartOfIt() {
        Exchange exchange = listed(Listing.MAX_PREMIUM_PERCENT);
        long ownerStart = exchange.account(OWNER).balance();
        long vault = company(exchange).vaultCents();
        exchange.buy(BUYER, TICKER, 100);
        long premium = company(exchange).vaultCents() - vault - 100 * Listing.LISTING_PRICE_CENTS;
        long total = listing(exchange).totalShares();
        exchange.closeCompany(OWNER);
        long gained = exchange.account(OWNER).balance() - ownerStart - vault;
        assertEquals(premium * (total - 100) / total, gained, 1, "only the founder shares' part of the premium");
        assertTrue(gained < premium);
        assertBooksAndShares(exchange, "after a pump and dump");
    }

    @Test
    void savesKeepTheListingItsPriceAndItsShareholders() {
        Exchange exchange = listed(25);
        exchange.buy(BUYER, TICKER, 40);
        earn(exchange, OWNER, 120 * E);
        calendarDays(exchange, 1);
        long price = exchange.market().stock(TICKER).midCents();

        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        Market.Stock stock = loaded.market().stock(TICKER);
        assertTrue(stock.company().player());
        assertEquals(price, stock.midCents());
        assertEquals(OWNER, loaded.listedOwner(TICKER).orElseThrow());
        assertEquals(listing(exchange), listing(loaded));
        assertTrue(listing(loaded).primaryCreditCents() > 0, "primary growth credit is saved");
        assertEquals(40, loaded.account(BUYER).shares(TICKER));
        assertEquals(Exchange.Result.OK, loaded.placeBookOrder(BUYER, TICKER, false, 10, (long) Math.floor(company(loaded).bookPerShare())));
        assertEquals(Exchange.Result.OK, loaded.buyback(OWNER, 0));
        assertEquals(0, loaded.ledgerMismatch());

        // A company file that later claims the ticker waits until the player's company closes.
        List<Company> files = new java.util.ArrayList<>(TestCompanies.ALL);
        files.add(new Company(TICKER, "Datapack Rock", 500, 0.01, 1, 16, 0, List.of(), true));
        loaded.syncCompanies(files, true);
        assertTrue(loaded.market().stock(TICKER).company().player());
        assertEquals(30, loaded.account(BUYER).shares(TICKER));
    }

    @Test
    void tradersNeverTouchAListedCompany() {
        Exchange exchange = listed(0);
        exchange.setTraders(true, true);
        calendarDays(exchange, 14);
        assertTrue(exchange.traders().stream().allMatch(trader -> exchange.account(trader.id()).shares(TICKER) == 0));
        assertEquals(0, listing(exchange).publicShares());
    }

    @Test
    void fundingAListedCompanyMintsFounderSharesWithoutDilutingAnyone() {
        Exchange exchange = listed(0);
        exchange.setTaxEnabled(true);
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 50));
        double bookBefore = company(exchange).bookPerShare();
        long founderBefore = listing(exchange).founderShares();
        long basisBefore = exchange.account(OWNER).companyBasis();
        long buyerBefore = exchange.account(BUYER).balance();

        assertEquals(100, exchange.fundCompany(OWNER, 100));
        long expectedAdded = (long) Math.floor((100 * E) / bookBefore);
        assertEquals(founderBefore + expectedAdded, listing(exchange).founderShares());
        assertEquals(bookBefore, company(exchange).bookPerShare(), 1e-9, "public shareholders keep the exact same book value per share");
        assertEquals(basisBefore + 100 * E, exchange.account(OWNER).companyBasis(), "corporate-tax basis tracks the owner's funding");
        assertBooksAndShares(exchange, "after funding a listed company");

        // Closing returns the buyer only their original stake, never a gift from the owner's deposit.
        assertEquals(Exchange.Result.OK, exchange.closeCompany(OWNER));
        long buyerPaid = exchange.account(BUYER).balance() - buyerBefore;
        assertEquals(Math.round(50 * bookBefore), buyerPaid, 1);
        assertBooksAndShares(exchange, "after closing a funded listed company");
    }

    @Test
    void listingFeeUsesTypeCapitalEvenAfterPrivateGrowth() {
        Exchange exchange = aged();
        earn(exchange, OWNER, 2_000 * E);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 500 * E));
        assertTrue(company(exchange).capitalCents() > QUARRY.capitalCents());

        long expectedFee = Math.round(QUARRY.capitalCents() * Listing.LISTING_FEE);
        assertEquals(expectedFee, Exchange.listingFee(company(exchange)));
        long before = exchange.account(OWNER).balance();
        assertEquals(Exchange.Result.OK, goPublic(exchange, OWNER, TICKER, 0));
        assertEquals(before - expectedFee, exchange.account(OWNER).balance());
        assertEquals(expectedFee, exchange.ledger().total(Ledger.Line.LISTING_FEES));
        assertBooksAndShares(exchange, "after listing a privately grown company");
    }

    @Test
    void standingOrdersAreRefusedOnListedPlayerStocks() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 10));
        long price = exchange.market().stock(TICKER).midCents();
        assertEquals(Exchange.Result.NO_STANDING_ORDERS, exchange.placeOrder(BUYER, PendingOrder.Type.LIMIT_BUY, TICKER, 5, price));
        assertEquals(Exchange.Result.NO_STANDING_ORDERS, exchange.placeOrder(BUYER, PendingOrder.Type.LIMIT_SELL, TICKER, 5, price));
        assertEquals(Exchange.Result.NO_STANDING_ORDERS, exchange.placeOrder(BUYER, PendingOrder.Type.STOP_SELL, TICKER, 5, price));
        assertTrue(exchange.account(BUYER).orders().isEmpty());
    }

    @Test
    void takingPrivateWithNoPublicSharesDelistsForFreeAndRestoresDormancy() {
        Exchange exchange = listed(0);
        exchange.setDormancyEnabled(true);
        assertFalse(exchange.dormant(OWNER), "listed companies never go dormant");
        assertEquals(0, Exchange.takePrivateCost(company(exchange)));
        long balanceBefore = exchange.account(OWNER).balance();

        assertEquals(Exchange.Result.OK, exchange.takePrivate(OWNER));
        assertEquals(balanceBefore, exchange.account(OWNER).balance(), "free when no public shares are out");
        assertTrue(company(exchange).listing().isEmpty());
        assertNull(exchange.market().stock(TICKER));
        assertTrue(exchange.listedOwner(TICKER).isEmpty());
        assertTrue(exchange.dormant(OWNER), "dormancy returns once private");
        assertTrue(exchange.market().news().stream().anyMatch(news -> news.id().equals("company_taken_private")));
        assertEquals(Exchange.Result.NOT_LISTED, exchange.takePrivate(OWNER));
        assertBooksAndShares(exchange, "after free take-private");

        // Ticker is free and can be listed again without re-founding.
        assertEquals(Exchange.Result.OK, goPublic(exchange, OWNER, TICKER, 0));
        assertBooksAndShares(exchange, "after re-listing");
    }

    @Test
    void takingPrivateWithPublicSharesBuysOutHoldersAtTenPercentPremium() {
        Exchange exchange = listed(0);
        exchange.setTaxEnabled(true);
        exchange.deposit(BORROWER, 10_000);
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 50));
        assertEquals(Exchange.Result.OK, exchange.buy(BORROWER, TICKER, 25));
        // Lock part of the vault into growth so only a portion of the buyout can come from spare vault cash.
        earn(exchange, OWNER, 200 * E);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, 400 * E));
        long capitalBefore = company(exchange).capitalCents();

        long perShare = Listings.buyoutPricePerShare(company(exchange));
        assertEquals((long) Math.ceil(company(exchange).bookPerShare() * (1 + Listing.BUYOUT_PREMIUM)), perShare);
        long totalCost = 75 * perShare;
        assertEquals(totalCost, Exchange.takePrivateCost(company(exchange)));
        long spareBefore = company(exchange).buybackRoomCents();
        long fromVault = Math.min(spareBefore, totalCost);
        long fromOwner = totalCost - fromVault;
        assertTrue(fromOwner > 0, "owner must contribute personal cash beyond spare vault");

        // Withdraw owner's cash so they can't afford the buyout first.
        long ownerCash = exchange.account(OWNER).balance();
        exchange.withdraw(OWNER, ownerCash / E);
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.takePrivate(OWNER));
        assertTrue(company(exchange).listing().isPresent(), "failed buyout changes nothing");

        // Deposit enough and execute the buyout.
        exchange.deposit(OWNER, (fromOwner / E) + 100);
        long ownerBefore = exchange.account(OWNER).balance();
        long basisBefore = exchange.account(OWNER).companyBasis();
        long buyerBefore = exchange.account(BUYER).balance();
        long borrowerBefore = exchange.account(BORROWER).balance();
        exchange.account(BUYER).takeNotices();
        exchange.account(BORROWER).takeNotices();

        assertEquals(Exchange.Result.OK, exchange.takePrivate(OWNER));
        assertTrue(company(exchange).listing().isEmpty());
        assertEquals(capitalBefore, company(exchange).capitalCents(), "locked growth is preserved");
        assertEquals(ownerBefore - fromOwner, exchange.account(OWNER).balance());
        assertEquals(basisBefore + fromOwner, exchange.account(OWNER).companyBasis(), "owner's buyout cash adds to company basis");
        assertEquals(50 * perShare, exchange.account(BUYER).balance() - buyerBefore);
        assertEquals(25 * perShare, exchange.account(BORROWER).balance() - borrowerBefore);
        assertEquals(0, exchange.account(BUYER).shares(TICKER));
        assertEquals(0, exchange.account(BORROWER).shares(TICKER));
        assertTrue(exchange.account(BUYER).takeNotices().stream().anyMatch(n -> n.key().equals("taken_private_paid")));
        assertTrue(exchange.account(BORROWER).takeNotices().stream().anyMatch(n -> n.key().equals("taken_private_paid")));
        assertNull(exchange.market().stock(TICKER));
        assertBooksAndShares(exchange, "after take-private buyout");
    }

    @Test
    void dividendsPaidIsTrackedAndSaved() {
        Exchange exchange = listed(0);
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 50));
        earn(exchange, OWNER, 200 * E);
        long buyerBefore = exchange.account(BUYER).balance();
        exchange.takeCompanyProfit(OWNER);
        long buyerDividend = exchange.account(BUYER).balance() - buyerBefore;
        assertTrue(buyerDividend > 0);
        assertEquals(buyerDividend, listing(exchange).dividendsPaid());

        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        assertEquals(buyerDividend, listing(loaded).dividendsPaid());
    }

    @Test
    void shareholderNoticesFireOnStrikesWalkoutsScandalsMilestonesAndInterimCeo() {
        Exchange exchange = TestCompanies.exchange(17);
        exchange.setTraders(true, true);
        exchange.setDormancyEnabled(true);
        exchange.step(true);
        exchange.deposit(OWNER, 20_000);
        exchange.deposit(BUYER, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, QUARRY.id(), "Signal Quarry"));
        List<Person> people = exchange.applicants();
        int next = 0;
        assertEquals(Exchange.Result.OK, exchange.hire(OWNER, people.get(next++).id(), Staff.Role.MANAGER));
        assertEquals(Exchange.Result.OK, exchange.hire(OWNER, people.get(next++).id(), Staff.Role.ACCOUNTANT));
        for (int i = 0; i < QUARRY.teamSize() && next < people.size(); i++) {
            assertEquals(Exchange.Result.OK, exchange.hire(OWNER, people.get(next++).id(), Staff.Role.WORKER));
        }
        while (exchange.market().currentStep() % Market.STEPS_PER_DAY != 0) {
            exchange.markSeen(OWNER);
            exchange.markSeen(BUYER);
            exchange.step(false);
        }
        TestCompanies.checkedDays(exchange, (int) Listing.MIN_DAYS, java.util.Set.of(OWNER, BUYER));
        assertEquals(Exchange.Result.OK, goPublic(exchange, OWNER, TICKER, 0));
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, TICKER, 20));
        exchange.account(BUYER).takeNotices();

        // Scale milestone x2 notifies shareholders.
        earn(exchange, OWNER, 2_000 * E);
        assertEquals(Exchange.Result.OK, exchange.expandCompany(OWNER, QUARRY.capitalCents()));
        assertTrue(company(exchange).scale() >= 2.0);
        assertTrue(exchange.account(BUYER).takeNotices().stream()
                .anyMatch(n -> n.key().equals("shareholder_milestone") && n.args().equals(List.of("Signal Quarry", TICKER, "2"))),
                "x2 scale milestone notifies public shareholders");

        // Interim CEO takeover on offline day 1 notifies shareholders once (while Manager is still employed).
        exchange.account(BUYER).takeNotices();
        TestCompanies.checkedDay(exchange, java.util.Set.of(BUYER));
        assertTrue(exchange.account(BUYER).takeNotices().stream()
                .anyMatch(n -> n.key().equals("shareholder_interim_ceo") && n.args().equals(List.of("Signal Quarry", TICKER))),
                "Interim CEO takeover notifies public shareholders on offline day 1");
        TestCompanies.checkedDay(exchange, java.util.Set.of(BUYER));
        assertTrue(exchange.account(BUYER).takeNotices().stream().noneMatch(n -> n.key().equals("shareholder_interim_ceo")),
                "Interim CEO notice is not repeated on offline day 2");
        TestCompanies.checkedDay(exchange, java.util.Set.of(OWNER, BUYER));

        // Disclosed scandal notifies shareholders.
        exchange.account(BUYER).takeNotices();
        assertEquals(Exchange.Result.OK, exchange.forceScandal(OWNER));
        assertEquals(Exchange.Result.OK, exchange.answerScandal(OWNER, Scandal.DISCLOSE));
        long daysToPayday = company(exchange).daysToPayday();
        TestCompanies.checkedDays(exchange, (int) (daysToPayday == 0 ? PlayerCompany.PAYDAY_INTERVAL : daysToPayday), java.util.Set.of(OWNER, BUYER));
        assertTrue(exchange.account(BUYER).takeNotices().stream()
                .anyMatch(n -> n.key().equals("shareholder_scandal") && n.args().equals(List.of("Signal Quarry", TICKER))),
                "disclosed scandal notifies public shareholders");

        // Strike and double-refusal walkout notify shareholders.
        exchange.account(BUYER).takeNotices();
        assertEquals(Exchange.Result.OK, exchange.forceStrike(OWNER));
        assertTrue(exchange.account(BUYER).takeNotices().stream()
                .anyMatch(n -> n.key().equals("shareholder_strike") && n.args().equals(List.of("Signal Quarry", TICKER))),
                "strike notifies public shareholders");
        assertEquals(Exchange.Result.OK, exchange.answerStrike(OWNER, false));
        TestCompanies.checkedDays(exchange, PlayerCompany.PAYDAY_INTERVAL, java.util.Set.of(OWNER, BUYER));
        // Second refusal triggers walkout.
        exchange.account(BUYER).takeNotices();
        assertEquals(Exchange.Result.OK, exchange.answerStrike(OWNER, false));
        TestCompanies.checkedDays(exchange, PlayerCompany.PAYDAY_INTERVAL, java.util.Set.of(OWNER, BUYER));
        assertTrue(exchange.account(BUYER).takeNotices().stream()
                .anyMatch(n -> n.key().equals("shareholder_walkout") && n.args().equals(List.of("Signal Quarry", TICKER))),
                "walkout notifies public shareholders");
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void goPublicRefusesOnceMarketHoldsMaxQuotes() {
        Exchange exchange = TestCompanies.exchange(17);
        List<Company> many = new java.util.ArrayList<>();
        for (int i = 0; i < Listing.MAX_QUOTES; i++) {
            String ticker = "S" + String.format("%03d", i);
            many.add(new Company(ticker, "Filler " + i, 10 * E, 0.01, 1.0, 1.0, 0.0, List.of(), true));
        }
        exchange.syncCompanies(many, true);
        assertEquals(Listing.MAX_QUOTES, ((java.util.Collection<?>) exchange.market().stocks()).size());

        exchange.deposit(OWNER, 5_000);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, OWNER, "quarry", "Too Late Quarry"));
        TestCompanies.calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.EXCHANGE_FULL, exchange.goPublic(OWNER, "LATE", 0, 0));
    }
}
