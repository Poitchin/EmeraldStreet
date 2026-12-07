package com.github.poitchin.emeraldstreet.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.serialization.JsonOps;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** The Shop's money side: paid only from what could be withdrawn, removed on its own line, and nothing else. */
class ShopTest {
    private static final UUID PLAYER = new UUID(41, 1);
    private static final long E = Money.CENTS_PER_EMERALD;
    private static final Luxury SUIT = TestCompanies.luxury("suit");
    private static final Luxury CLUB = TestCompanies.luxury("emerald_club");
    private static final Luxury COVER = TestCompanies.luxury("comprehensive_cover");

    private static Exchange funded(long emeralds) {
        Exchange exchange = TestCompanies.exchange(41);
        exchange.deposit(PLAYER, emeralds);
        return exchange;
    }

    /** Runs to the first hour of the next week, when its charges are due. */
    private static void nextWeek(Exchange exchange, boolean seen) {
        long week = exchange.week();
        while (exchange.week() == week) {
            if (seen) {
                exchange.markSeen(PLAYER);
            }
            exchange.step(EconomySimulation.open(exchange.market().currentStep()));
        }
        if (seen) {
            exchange.markSeen(PLAYER);
        }
        // The week's first hour, which charges it.
        exchange.step(EconomySimulation.open(exchange.market().currentStep()));
    }

    @Test
    void aLuxuryIsPaidInFullAndRemovedOnItsOwnLine() {
        Exchange exchange = funded(300);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents()));
        Account account = exchange.account(PLAYER);
        assertEquals(50 * E, account.balance());
        assertEquals(250 * E, account.luxuriesSpent());
        assertEquals(250 * E, exchange.ledger().total(Ledger.Line.LUXURIES));
        assertEquals(-250 * E, exchange.ledger().netCreated(), "the money is removed, not tied up");
        assertEquals(List.of(SUIT.id()), account.luxuriesOwed());
        assertEquals(0, exchange.ledgerMismatch());
        assertTrue(account.subscriptions().isEmpty(), "a suit is bought once");
    }

    @Test
    void aPriceThePlayerDidntSeeOrAnUnknownLuxuryChargesNothing() {
        Exchange exchange = funded(300);
        assertEquals(Exchange.Result.PRICE_CHANGED, exchange.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents() - 1));
        assertEquals(Exchange.Result.UNKNOWN_LUXURY, exchange.buyLuxury(PLAYER, "superyacht", 3000 * E));
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buyLuxury(PLAYER, TestCompanies.luxury("corner_office").id(),
                TestCompanies.luxury("corner_office").priceCents()));
        assertEquals(300 * E, exchange.account(PLAYER).balance());
        assertEquals(0, exchange.ledger().total(Ledger.Line.LUXURIES));
        assertTrue(exchange.account(PLAYER).luxuriesOwed().isEmpty());
    }

    /** Like plain Buy, the Shop never borrows: cash in shares, or a loan, buys nothing, and tax owed so far isn't spendable either. */
    @Test
    void theShopNeverLends() {
        Exchange exchange = funded(300);
        exchange.step(true);
        long shares = (long) (290 * E / exchange.market().stock("IRON").priceCents());
        assertEquals(Exchange.Result.OK, exchange.buy(PLAYER, "IRON", shares));
        assertTrue(exchange.account(PLAYER).balance() < SUIT.priceCents());
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents()));
        // Shares bought on margin leave a loan: still nothing to spend.
        assertEquals(Exchange.Result.OK, exchange.marginBuy(PLAYER, "IRON", shares / 2));
        assertTrue(exchange.account(PLAYER).balance() < 0);
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buyLuxury(PLAYER, "emeraldstreet:nether_fizz", 10 * E));
        assertEquals(0, exchange.ledger().total(Ledger.Line.LUXURIES));
    }

    @Test
    void taxOwedSoFarCantBeSpentInTheShop() {
        Exchange exchange = funded(1000);
        exchange.setTaxEnabled(true);
        exchange.step(true);
        Account account = exchange.account(PLAYER);
        // Realized profit not yet taxed, as a dividend would leave.
        account.addIncome(2000 * E);
        exchange.ledger.add(Ledger.Line.DIVIDENDS_PAID, 2000 * E);
        long owed = exchange.taxOwed(account);
        assertTrue(owed > 0);
        long spendable = exchange.brokerage.withdrawable(PLAYER, account);
        assertEquals(account.balance() - owed, spendable);
        // Spend all but a few emeralds of it on Fizz, and the next bottle is refused even though the balance would pay for it.
        while (exchange.brokerage.withdrawable(PLAYER, account) >= 10 * E) {
            assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, "emeraldstreet:nether_fizz", 10 * E), "bought " + account.luxuriesOwed().size());
            account.takeLuxuries();
        }
        assertTrue(account.balance() >= owed, "tax owed is still there to pay");
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buyLuxury(PLAYER, "emeraldstreet:nether_fizz", 10 * E));
        assertEquals(0, exchange.ledgerMismatch());
    }

    /**
     * The Shop holds back what a withdrawal does for a company: the gap between its vault and its loan, and what a cover-up could cost
     * if it came out. What's left is all a luxury can take, and a dearer one is refused.
     */
    @Test
    void aLoanGapOrACoverUpsRiskCantBeSpentInTheShop() {
        for (String hold : List.of("loan gap", "cover-up")) {
            Exchange exchange = funded(5_000);
            long held = TestCompanies.holdBack(exchange, PLAYER, hold);
            assertTrue(held > 0, "nothing was held back for " + hold);
            Account account = exchange.account(PLAYER);
            long room = exchange.luxuryRoom(PLAYER);
            assertEquals(exchange.freeToWithdraw(PLAYER), room, hold);
            assertTrue(room < account.balance(), "the Shop stops short of the balance for " + hold);
            // The cheapest luxury, bought until the next would cut into what's held back.
            Luxury cheapest = exchange.luxuries().stream().min(java.util.Comparator.comparingLong(exchange::luxuryTotal)).orElseThrow();
            while (exchange.luxuryRoom(PLAYER) >= exchange.luxuryTotal(cheapest)) {
                assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, cheapest.id(), exchange.luxuryTotal(cheapest)), hold);
                account.takeLuxuries();
            }
            assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buyLuxury(PLAYER, cheapest.id(), exchange.luxuryTotal(cheapest)), hold);
            assertTrue(account.balance() >= held, "what's held back for " + hold + " is still there");
            assertEquals(0, exchange.ledgerMismatch(), hold);
        }
    }

    /** Spending to raise a credit limit would be a loop, and a luxury is no expense against tax: neither moves. */
    @Test
    void aLuxuryRaisesNoBorrowingLimitAndIsNoLossForTax() {
        Exchange exchange = funded(1000);
        exchange.step(true);
        Account account = exchange.account(PLAYER);
        long limit = Exchange.borrowLimit(account);
        long realized = account.realized();
        long profit = exchange.profit(account);
        long fees = account.feesPaid();
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, "emeraldstreet:portrait", 300 * E));
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()));
        assertEquals(limit, Exchange.borrowLimit(account));
        assertEquals(realized, account.realized());
        assertEquals(profit, exchange.profit(account), "profit, and so the week's winner and tax, ignore what was spent");
        assertEquals(fees, account.feesPaid());
        assertTrue(exchange.margin(PLAYER).value() < 1000 * E - 300 * E, "but the player is that much poorer in the Richest ranking");
    }

    @Test
    void aWeeklyLuxuryIsChargedEachWeekTheOwnerIsSeen() {
        Exchange exchange = funded(350);
        exchange.setDormancyEnabled(true);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()));
        Account account = exchange.account(PLAYER);
        long week = exchange.week();
        assertTrue(account.subscription(CLUB.id()).orElseThrow().active(week), "the price includes the first week");
        assertEquals(CLUB.priceCents(), account.luxuriesSpent());

        nextWeek(exchange, true);
        assertTrue(account.subscription(CLUB.id()).orElseThrow().active(week + 1));
        assertEquals(CLUB.priceCents() + CLUB.weeklyCents(), account.luxuriesSpent());

        // A week away isn't charged, and isn't paid for either: the mark is gone while nobody is there to see it.
        nextWeek(exchange, false);
        nextWeek(exchange, false);
        assertFalse(account.subscription(CLUB.id()).orElseThrow().active(week + 2));
        assertFalse(account.subscription(CLUB.id()).orElseThrow().active(week + 3));
        assertTrue(account.subscription(CLUB.id()).orElseThrow().renewing(), "and it isn't cancelled");
        assertEquals(CLUB.priceCents() + CLUB.weeklyCents(), account.luxuriesSpent());

        // Back during a week, and that week is charged.
        exchange.markSeen(PLAYER);
        exchange.step(EconomySimulation.open(exchange.market().currentStep()));
        assertTrue(account.subscription(CLUB.id()).orElseThrow().active(week + 3));
        assertEquals(CLUB.priceCents() + 2 * CLUB.weeklyCents(), account.luxuriesSpent());
        assertEquals(account.luxuriesSpent(), exchange.ledger().total(Ledger.Line.LUXURIES));
        assertEquals(0, exchange.ledgerMismatch());
    }

    /** A week the player can't pay lapses the subscription with a notice. Never arrears, a fine or a debt. */
    @Test
    void aWeekThatCantBePaidLapsesAndOwesNothing() {
        Exchange exchange = funded(210);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()));
        Account account = exchange.account(PLAYER);
        account.takeNotices();
        nextWeek(exchange, true);
        Luxury.Subscription club = account.subscription(CLUB.id()).orElseThrow();
        assertFalse(club.active(exchange.week()), "the membership lapsed");
        assertFalse(club.renewing());
        assertEquals(10 * E, account.balance(), "and nothing more was taken");
        assertEquals(0, account.arrears());
        assertEquals(0, account.finesPaid());
        assertTrue(account.takeNotices().stream().anyMatch(notice -> notice.key().equals("luxury_lapsed")));
        // Nor is it tried again.
        exchange.deposit(PLAYER, 100);
        nextWeek(exchange, true);
        assertEquals(CLUB.priceCents(), account.luxuriesSpent());
        // Renewing pays for this week at once.
        assertEquals(Exchange.Result.OK, exchange.setLuxuryRenewing(PLAYER, CLUB.id(), true));
        assertTrue(account.subscription(CLUB.id()).orElseThrow().active(exchange.week()));
        assertEquals(CLUB.priceCents() + CLUB.weeklyCents(), account.luxuriesSpent());
        assertEquals(0, exchange.ledgerMismatch());
    }

    /**
     * A membership is joined once. While the account has one, paid, ending or lapsed, a second purchase is refused and charges nothing:
     * one that lapsed comes back by renewing it at the weekly price, never by paying to join again.
     */
    @Test
    void aMembershipIsBoughtOnceAndALapsedOneIsRenewedNotBoughtAgain() {
        Exchange exchange = funded(210);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()));
        Account account = exchange.account(PLAYER);
        assertEquals(Exchange.Result.ALREADY_SUBSCRIBED, exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()));
        assertEquals(1, account.luxuriesOwed().size(), "no second card");
        assertEquals(CLUB.priceCents(), account.luxuriesSpent());
        assertEquals(Exchange.Result.OK, exchange.setLuxuryRenewing(PLAYER, CLUB.id(), false));
        assertEquals(Exchange.Result.ALREADY_SUBSCRIBED, exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()), "nor while it's ending");
        exchange.deposit(PLAYER, 100);
        nextWeek(exchange, true);
        assertFalse(account.subscription(CLUB.id()).orElseThrow().active(exchange.week()));
        assertEquals(Exchange.Result.ALREADY_SUBSCRIBED, exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()), "nor once it's lapsed");
        assertEquals(CLUB.priceCents(), account.luxuriesSpent());
        assertEquals(Exchange.Result.OK, exchange.setLuxuryRenewing(PLAYER, CLUB.id(), true));
        assertTrue(account.subscription(CLUB.id()).orElseThrow().active(exchange.week()), "renewing brings it back");
        assertEquals(CLUB.priceCents() + CLUB.weeklyCents(), account.luxuriesSpent());
        // Anything not weekly can still be bought as often as anyone likes.
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, "emeraldstreet:nether_fizz", 10 * E));
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, "emeraldstreet:nether_fizz", 10 * E));
        assertEquals(0, exchange.ledgerMismatch());
    }

    /**
     * A weekly luxury whose file is gone, as the smart lamp's was when it left the catalogue, has no card to cancel it from: it's charged
     * nothing while it's gone, and again once it's back.
     */
    @Test
    void aWeeklyLuxuryNoLongerSoldChargesNothingUntilItsBack() {
        Exchange exchange = funded(500);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()));
        Account account = exchange.account(PLAYER);
        List<Luxury> without = TestCompanies.LUXURIES.stream().filter(luxury -> !luxury.weekly()).toList();
        exchange.syncLuxuries(without);
        nextWeek(exchange, true);
        nextWeek(exchange, true);
        assertEquals(CLUB.priceCents(), account.luxuriesSpent(), "nothing is charged for what isn't sold");
        assertFalse(account.subscription(CLUB.id()).orElseThrow().active(exchange.week()));
        assertTrue(account.subscription(CLUB.id()).orElseThrow().renewing(), "nor is it cancelled, in case the file was only broken");
        assertEquals(Exchange.Result.UNKNOWN_LUXURY, exchange.setLuxuryRenewing(PLAYER, CLUB.id(), true),
                "restarting a removed luxury is refused");
        assertEquals(CLUB.priceCents(), account.luxuriesSpent());
        exchange.syncLuxuries(TestCompanies.LUXURIES);
        exchange.markSeen(PLAYER);
        exchange.step(EconomySimulation.open(exchange.market().currentStep()));
        assertEquals(CLUB.priceCents() + CLUB.weeklyCents(), account.luxuriesSpent(), "back on the shelf, this week is charged at the next hour");
        assertTrue(account.subscription(CLUB.id()).orElseThrow().active(exchange.week()));
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void cancellingRunsOutTheWeekPaidAndChargesNoMore() {
        Exchange exchange = funded(500);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()));
        assertEquals(Exchange.Result.NOT_SUBSCRIBED, exchange.setLuxuryRenewing(PLAYER, SUIT.id(), false));
        assertEquals(Exchange.Result.OK, exchange.setLuxuryRenewing(PLAYER, CLUB.id(), false));
        Account account = exchange.account(PLAYER);
        assertTrue(account.subscription(CLUB.id()).orElseThrow().active(exchange.week()), "the week paid still runs");
        nextWeek(exchange, true);
        assertFalse(account.subscription(CLUB.id()).orElseThrow().active(exchange.week()));
        assertEquals(CLUB.priceCents(), account.luxuriesSpent());
        // Renewing within a week already paid charges nothing extra.
        assertEquals(Exchange.Result.OK, exchange.setLuxuryRenewing(PLAYER, CLUB.id(), true));
        long spent = account.luxuriesSpent();
        assertEquals(Exchange.Result.OK, exchange.setLuxuryRenewing(PLAYER, CLUB.id(), true));
        assertEquals(spent, account.luxuriesSpent());
    }

    @Test
    void tradersBuyNothingAndPurchasesWaitingStopTheShop() {
        Exchange exchange = funded(5000);
        exchange.setTraders(true, true);
        Trader trader = exchange.traders().getFirst();
        assertEquals(Exchange.Result.UNKNOWN_LUXURY, exchange.buyLuxury(trader.id(), "emeraldstreet:nether_fizz", 10 * E));
        for (int i = 0; i < Account.MAX_LUXURIES_OWED; i++) {
            assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, "emeraldstreet:nether_fizz", 10 * E));
        }
        assertEquals(Exchange.Result.TOO_MANY_WAITING, exchange.buyLuxury(PLAYER, "emeraldstreet:nether_fizz", 10 * E));
        Account account = exchange.account(PLAYER);
        List<Luxury.Owed> taken = account.takeLuxuries();
        account.stillOwe(taken.subList(1, taken.size()));
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, "emeraldstreet:nether_fizz", 10 * E));
    }

    /** What the Shop keeps survives a save, and an account from before the Shop loads with none of it. */
    @Test
    void theShopsRecordsAreSaved() {
        Exchange exchange = funded(1000);
        exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents());
        exchange.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents());
        exchange.setLuxuryRenewing(PLAYER, CLUB.id(), false);
        Account account = exchange.account(PLAYER);
        Account loaded = Account.CODEC.parse(JsonOps.INSTANCE, Account.CODEC.encodeStart(JsonOps.INSTANCE, account).getOrThrow()).getOrThrow();
        assertEquals(account.luxuriesSpent(), loaded.luxuriesSpent());
        assertEquals(account.subscriptions(), loaded.subscriptions());
        assertEquals(account.luxuriesOwed(), loaded.luxuriesOwed());
        assertEquals(account.luxuriesSpent(), account.copy().luxuriesSpent());

        com.google.gson.JsonObject old = Account.CODEC.encodeStart(JsonOps.INSTANCE, new Account()).getOrThrow().getAsJsonObject();
        old.remove("luxuries_spent");
        old.remove("subscriptions");
        old.remove("luxuries_owed");
        Account before = Account.CODEC.parse(JsonOps.INSTANCE, old).getOrThrow();
        assertEquals(0, before.luxuriesSpent());
        assertTrue(before.subscriptions().isEmpty());
    }

    /**
     * The thermostat sees a purchase in the Shop exactly as it sees withdrawing the same emeralds to spend at a villager: not at all, so
     * showing off never sways policy. The ledger still records it as removed.
     */
    @Test
    void theThermostatReadsAPurchaseLikeAWithdrawal() {
        Exchange shopped = funded(1000);
        Exchange withdrew = funded(1000);
        shopped.setMinistryEnabled(true);
        withdrew.setMinistryEnabled(true);
        assertEquals(Exchange.Result.OK, shopped.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents()));
        assertEquals(Exchange.Result.OK, shopped.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()));
        withdrew.withdraw(PLAYER, 300);
        for (int hour = 0; hour < 3 * Exchange.DIVIDEND_INTERVAL; hour++) {
            shopped.step(EconomySimulation.open(hour));
            withdrew.step(EconomySimulation.open(hour));
        }
        assertTrue(shopped.ledger().netCreated() < withdrew.ledger().netCreated(), "the ledger records the spending as removed");
        assertEquals(withdrew.ledger().thermostatNet(), shopped.ledger().thermostatNet(), "but the thermostat reads the same");
        assertEquals(shopped.ledger().netCreated() + shopped.ledger().total(Ledger.Line.LUXURIES), shopped.ledger().thermostatNet());
    }

    /**
     * A levy on luxuries is on top of the price, and both must fit in what could be withdrawn, so a levy never lends and having only the
     * price to hand doesn't dodge it. Neither a levy nor a grant is profit.
     */
    @Test
    void aLuxuryLevyNeverLendsAndIsNeverIncome() {
        Policy doubling = (flow, type, cents) -> flow == Policy.Flow.LUXURY ? -cents : 0;
        Exchange exchange = funded(260);
        exchange.setPolicies(List.of(doubling));
        long realized = exchange.account(PLAYER).realized();
        assertEquals(500 * E, exchange.luxuryTotal(SUIT), "the levy is shown on top of the price");
        assertEquals(Exchange.Result.PRICE_CHANGED, exchange.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents()), "the price without the levy");
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buyLuxury(PLAYER, SUIT.id(), 500 * E), "the price fits, the levy doesn't");
        assertEquals(260 * E, exchange.account(PLAYER).balance());
        assertEquals(0, exchange.ledger().total(Ledger.Line.POLICY_LEVIES));

        Exchange paid = funded(510);
        paid.setPolicies(List.of(doubling));
        assertEquals(Exchange.Result.OK, paid.buyLuxury(PLAYER, SUIT.id(), 500 * E));
        Account account = paid.account(PLAYER);
        assertEquals(10 * E, account.balance());
        assertEquals(250 * E, paid.ledger().total(Ledger.Line.POLICY_LEVIES));
        assertEquals(250 * E, account.luxuriesSpent(), "the levy is the Ministry's, not spent in the Shop");
        assertEquals(realized, account.realized());
        assertEquals(0, paid.ledgerMismatch());

        Exchange granted = funded(300);
        granted.setPolicies(List.of((flow, type, cents) -> flow == Policy.Flow.LUXURY ? cents / 10 : 0));
        assertEquals(SUIT.priceCents(), granted.luxuryTotal(SUIT), "a discount comes after, never off the price shown");
        assertEquals(Exchange.Result.OK, granted.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents()));
        assertEquals(75 * E, granted.account(PLAYER).balance(), "a tenth back, from the Treasury");
        assertEquals(realized, granted.account(PLAYER).realized());
        assertEquals(0, granted.ledgerMismatch());
    }

    /**
     * The Ministry's luxury tax: a fifth on top of a purchase and of each week after, into the Treasury. A week whose tax can't be paid
     * lapses like one whose charge can't, and owes nothing.
     */
    @Test
    void theLuxuryTaxIsAFifthOnTopOfEveryPurchaseAndEveryWeek() {
        Exchange exchange = funded(300);
        exchange.setPolicies(List.of(Ministry.Measure.LUXURY_TAX));
        assertEquals(300 * E, exchange.luxuryTotal(SUIT));
        assertEquals(CLUB.weeklyCents() / 5, exchange.luxuryTax(CLUB.weeklyCents()));
        long treasury = exchange.treasury().balance();
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, SUIT.id(), 300 * E));
        assertEquals(0, exchange.account(PLAYER).balance());
        assertEquals(50 * E, exchange.treasury().balance() - treasury);
        assertEquals(0, exchange.ledgerMismatch());

        long clubTotal = CLUB.priceCents() + CLUB.priceCents() / 5;
        // Enough for the membership, its tax and one more week, but not that week's tax.
        Exchange club = funded((clubTotal + CLUB.weeklyCents()) / E);
        club.setPolicies(List.of(Ministry.Measure.LUXURY_TAX));
        assertEquals(Exchange.Result.OK, club.buyLuxury(PLAYER, CLUB.id(), clubTotal));
        Account account = club.account(PLAYER);
        assertEquals(CLUB.weeklyCents(), account.balance());
        nextWeek(club, true);
        assertFalse(account.subscription(CLUB.id()).orElseThrow().renewing(), "the week fit, its tax didn't: it lapses");
        assertEquals(CLUB.weeklyCents(), account.balance(), "and nothing was taken");
        assertTrue(account.arrears() == 0, "nor owed");
        assertEquals(0, club.ledgerMismatch());
    }

    /** The luxury tax is a Ministry levy that moves only once someone has been buying, and never touches another flow. */
    @Test
    void theLuxuryTaxTouchesOnlyLuxuries() {
        for (Policy.Flow flow : Policy.Flow.values()) {
            for (String type : new String[] {null, "farmers_coop", "quarry"}) {
                long change = Ministry.Measure.LUXURY_TAX.adjust(flow, type, 1_000 * E);
                assertEquals(flow == Policy.Flow.LUXURY ? -200 * E : 0, change, flow + " " + type);
            }
        }
        assertEquals(-1, Ministry.Measure.LUXURY_TAX.stance());
        Ministry ministry = new Ministry();
        assertFalse(ministry.moves(Ministry.Measure.LUXURY_TAX));
        ministry.tally(Policy.Flow.LUXURY, null, 250 * E);
        assertTrue(ministry.moves(Ministry.Measure.LUXURY_TAX));
    }

    /** A covered death with a tool lost settles for its stand-in, once a week, and moves no money. */
    @Test
    void aCoveredDeathSettlesInGoodsOnceAWeekAndMovesNoMoney() {
        Exchange exchange = funded(300);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, COVER.id(), COVER.priceCents()));
        Account account = exchange.account(PLAYER);
        account.takeNotices();
        long balance = account.balance();
        long net = exchange.ledger().netCreated();

        assertEquals(Claim.SETTLED, exchange.claimCover(PLAYER, COVER.id(), "", "minecraft:diamond_pickaxe", "minecraft:wooden_pickaxe"));
        assertEquals(List.of("minecraft:wooden_pickaxe"), account.settlementsOwed());
        assertEquals(List.of("claim_settled"), account.takeNotices().stream().map(Notice::key).toList());
        assertEquals(Claim.ALREADY_CLAIMED, exchange.claimCover(PLAYER, COVER.id(), "", "minecraft:iron_sword", "minecraft:wooden_sword"));
        assertEquals(1, account.settlementsOwed().size(), "one claim a week");
        assertEquals(List.of("claim_already_settled"), account.takeNotices().stream().map(Notice::key).toList());

        assertEquals(balance, account.balance(), "a settlement is goods, never money");
        assertEquals(net, exchange.ledger().netCreated());
        assertEquals(0, exchange.ledgerMismatch());

        nextWeek(exchange, true);
        assertEquals(Claim.SETTLED, exchange.claimCover(PLAYER, COVER.id(), "", "", "minecraft:bread"));
        assertEquals(List.of("minecraft:wooden_pickaxe", "minecraft:bread"), account.takeSettlements());
        assertEquals(List.of("claim_settled_sundries"), account.takeNotices().stream()
                .map(Notice::key).filter(key -> key.startsWith("claim_")).toList());
    }

    /** A declined death never uses the week's claim, and no policy writes no letter. */
    @Test
    void anExcludedOrEmptyHandedDeathIsDeclinedWithoutUsingTheWeeksClaim() {
        Exchange exchange = funded(300);
        Account account = exchange.account(PLAYER);
        assertEquals(Claim.NOT_INSURED, exchange.claimCover(PLAYER, COVER.id(), "", "minecraft:diamond_pickaxe", "minecraft:wooden_pickaxe"));
        assertEquals(Claim.NOT_INSURED, exchange.claimCover(new UUID(41, 99), COVER.id(), "", "", "minecraft:bread"));
        assertFalse(exchange.hasAccount(new UUID(41, 99)), "a death opens no account");
        assertTrue(account.takeNotices().isEmpty());

        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, COVER.id(), COVER.priceCents()));
        account.takeNotices();
        for (String clause : Claim.EXCLUSIONS) {
            assertEquals(Claim.EXCLUDED, exchange.claimCover(PLAYER, COVER.id(), clause, "minecraft:diamond_pickaxe", "minecraft:wooden_pickaxe"));
            assertEquals(List.of("claim_excluded_" + clause), account.takeNotices().stream().map(Notice::key).toList());
        }
        assertEquals(Claim.NOTHING_LOST, exchange.claimCover(PLAYER, COVER.id(), "", "", ""));
        assertTrue(account.settlementsOwed().isEmpty());
        assertEquals(Claim.SETTLED, exchange.claimCover(PLAYER, COVER.id(), "", "minecraft:diamond_pickaxe", "minecraft:wooden_pickaxe"),
                "none of those used the week's claim");
    }

    /** A week not paid for covers nothing: cancelled and run out, or lapsed, the claim is declined until it's renewed. */
    @Test
    void aPolicyNotPaidForThisWeekCoversNothing() {
        Exchange exchange = funded(300);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, COVER.id(), COVER.priceCents()));
        assertEquals(Exchange.Result.OK, exchange.setLuxuryRenewing(PLAYER, COVER.id(), false));
        Account account = exchange.account(PLAYER);
        assertEquals(Claim.SETTLED, exchange.claimCover(PLAYER, COVER.id(), "", "", "minecraft:bread"), "the week paid still covers");
        nextWeek(exchange, true);
        account.takeNotices();
        assertEquals(Claim.LAPSED, exchange.claimCover(PLAYER, COVER.id(), "", "", "minecraft:bread"));
        assertEquals(List.of("claim_lapsed"), account.takeNotices().stream().map(Notice::key).toList());
        assertEquals(List.of("minecraft:bread"), account.settlementsOwed());

        assertEquals(Exchange.Result.OK, exchange.setLuxuryRenewing(PLAYER, COVER.id(), true));
        assertEquals(Claim.SETTLED, exchange.claimCover(PLAYER, COVER.id(), "", "", "minecraft:bread"));
    }

    /** The claimed week and the settlements waiting survive a save, and a save from before claims still loads. */
    @Test
    void claimsSurviveASave() {
        Exchange exchange = funded(300);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, COVER.id(), COVER.priceCents()));
        assertEquals(Claim.SETTLED, exchange.claimCover(PLAYER, COVER.id(), "", "", "minecraft:bread"));
        Account loaded = Account.CODEC.parse(JsonOps.INSTANCE, Account.CODEC.encodeStart(JsonOps.INSTANCE, exchange.account(PLAYER)).getOrThrow()).getOrThrow();
        assertEquals(List.of("minecraft:bread"), loaded.settlementsOwed());
        assertEquals(exchange.week(), loaded.subscription(COVER.id()).orElseThrow().claimedWeek());

        var old = Luxury.Subscription.CODEC.parse(JsonOps.INSTANCE, com.google.gson.JsonParser.parseString(
                "{\"luxury\": \"emeraldstreet:emerald_club\", \"weekly\": 5000, \"paid_week\": 3, \"renewing\": true}")).getOrThrow();
        assertEquals(-1, old.claimedWeek());
    }

    /** Settlements waiting are capped so an uncollected postbox rejects new claims without burning the week's allowance. */
    @Test
    void settlementsWaitingAreCapped() {
        Exchange exchange = funded(300);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, COVER.id(), COVER.priceCents()));
        for (int week = 0; week < Account.MAX_SETTLEMENTS_OWED; week++) {
            assertEquals(Claim.SETTLED, exchange.claimCover(PLAYER, COVER.id(), "", "", "minecraft:bread"));
            nextWeek(exchange, true);
        }
        Account account = exchange.account(PLAYER);
        assertEquals(Account.MAX_SETTLEMENTS_OWED, account.settlementsOwed().size());
        account.takeNotices();
        assertEquals(Claim.UNCOLLECTED, exchange.claimCover(PLAYER, COVER.id(), "", "", "minecraft:bread"));
        assertEquals(List.of("claim_uncollected"), account.takeNotices().stream().map(Notice::key).toList());
        assertTrue(account.subscription(COVER.id()).orElseThrow().claimedWeek() < exchange.week(),
                "uncollected rejection must not consume this week's claim");
        assertEquals(Account.MAX_SETTLEMENTS_OWED, account.settlementsOwed().size());

        account.takeSettlements();
        assertEquals(Claim.SETTLED, exchange.claimCover(PLAYER, COVER.id(), "", "", "minecraft:bread"),
                "clearing room allows the claim to settle in the same week");
        assertEquals(List.of("minecraft:bread"), account.settlementsOwed());
    }

    /** The shipped files are the whole catalogue, at its prices, each made by a listed company or by nobody. */
    @Test
    void theShippedLuxuriesAreTheCatalogueAtTheDocsPrices() {
        assertEquals(List.of("emeraldstreet:comprehensive_cover", "emeraldstreet:corner_office", "emeraldstreet:emerald_club",
                "emeraldstreet:gilded_terminal", "emeraldstreet:gold_leaf_cake", "emeraldstreet:how_i_got_rich", "emeraldstreet:nether_estate",
                "emeraldstreet:nether_fizz", "emeraldstreet:portrait", "emeraldstreet:private_minecart", "emeraldstreet:suit",
                "emeraldstreet:superyacht", "emeraldstreet:top_hat"),
                TestCompanies.LUXURIES.stream().map(Luxury::id).toList());
        assertEquals(100 * E, TestCompanies.luxury("top_hat").priceCents());
        assertEquals(1_000 * E, TestCompanies.luxury("gilded_terminal").priceCents());
        assertEquals(450 * E, TestCompanies.luxury("corner_office").priceCents());
        assertEquals(3_000 * E, TestCompanies.luxury("superyacht").priceCents());
        assertEquals(500 * E, TestCompanies.luxury("private_minecart").priceCents());
        assertEquals(1_500 * E, TestCompanies.luxury("nether_estate").priceCents());
        assertEquals(40 * E, TestCompanies.luxury("gold_leaf_cake").priceCents());
        assertEquals(60 * E, COVER.priceCents());
        assertEquals(10 * E, COVER.weeklyCents());
        assertEquals(250 * E, SUIT.priceCents());
        assertEquals(10 * E, TestCompanies.luxury("nether_fizz").priceCents());
        assertEquals(300 * E, TestCompanies.luxury("portrait").priceCents());
        assertEquals(30 * E, TestCompanies.luxury("how_i_got_rich").priceCents());
        assertEquals(200 * E, CLUB.priceCents());
        assertEquals(50 * E, CLUB.weeklyCents());
        assertEquals(List.of(COVER, CLUB), TestCompanies.LUXURIES.stream().filter(Luxury::weekly).toList(),
                "only the club and the cover charge weekly");
        List<String> tickers = TestCompanies.ALL.stream().map(Company::ticker).toList();
        for (Luxury luxury : TestCompanies.LUXURIES) {
            assertTrue(luxury.maker().isEmpty() || tickers.contains(luxury.maker()), luxury.id() + " is made by a listed company");
        }
        assertEquals("", CLUB.maker(), "the club is nobody's");
    }

    /** A price in a file is emeralds to the cent: a fraction of a cent, nothing, or a fortune is a bad file, never a rounded charge. */
    @Test
    void aLuxuryFilesPriceIsEmeraldsToTheCent() {
        Luxury read = parse("{\"price\": 2.5, \"weekly\": 0.05, \"maker\": \"WOOL\", \"items\": []}").getOrThrow();
        assertEquals(250, read.priceCents());
        assertEquals(5, read.weeklyCents());
        assertEquals("WOOL", read.maker());
        assertEquals(0, parse("{\"price\": 1}").getOrThrow().weeklyCents(), "weekly is optional");
        assertTrue(parse("{\"price\": 2.505}").isError(), "no fraction of a cent");
        assertTrue(parse("{\"weekly\": 5}").isError(), "a price is required");
        assertThrowsOnRead("{\"price\": 0}");
        assertThrowsOnRead("{\"price\": -3}");
        assertThrowsOnRead("{\"price\": 10, \"weekly\": -1}");
        assertTrue(parse("{\"price\": 1e12}").isError(), "a price no account could hold is a typo");
    }

    private static com.mojang.serialization.DataResult<Luxury> parse(String json) {
        return Luxury.codec("test:luxury").codec().parse(JsonOps.INSTANCE, com.google.gson.JsonParser.parseString(json));
    }

    private static void assertThrowsOnRead(String json) {
        assertTrue(parse(json).isError(), json);
    }

    /** Buying anything is New Money, the suit is Dressed for Success, and neither is a fool's errand while nothing was made to outspend. */
    @Test
    void buyingEarnsTheShopsAdvancementsAndNothingElse() {
        Exchange exchange = funded(300);
        Account account = exchange.account(PLAYER);
        Luxury fizz = TestCompanies.luxury("nether_fizz");
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, fizz.id(), fizz.priceCents()));
        assertEquals(List.of(Achievements.NEW_MONEY), account.takeAchievements());
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents()));
        List<String> earned = account.takeAchievements();
        assertTrue(earned.contains(Achievements.DRESSED_FOR_SUCCESS) && !earned.contains(Achievements.A_FOOL_AND_HIS_MONEY), String.valueOf(earned));
        assertEquals(Exchange.Result.PRICE_CHANGED, exchange.buyLuxury(PLAYER, fizz.id(), 1));
        assertTrue(account.takeAchievements().isEmpty(), "a refused purchase earns nothing");
    }

    /** Landed Gentry is the deed's, and only the deed's. */
    @Test
    void theDeedMakesLandedGentry() {
        Exchange exchange = funded(3000);
        Account account = exchange.account(PLAYER);
        Luxury hat = TestCompanies.luxury("top_hat");
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, hat.id(), hat.priceCents()));
        assertFalse(account.takeAchievements().contains(Achievements.LANDED_GENTRY));
        Luxury deed = TestCompanies.luxury("nether_estate");
        assertEquals(Achievements.NETHER_ESTATE, deed.id());
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, deed.id(), deed.priceCents()));
        assertTrue(account.takeAchievements().contains(Achievements.LANDED_GENTRY));
    }

    @Test
    void clubAndCoverEarnTheirAdvancements() {
        Exchange exchange = funded(1000);
        Account account = exchange.account(PLAYER);
        Luxury club = TestCompanies.luxury("emerald_club");
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, club.id(), club.priceCents()));
        assertTrue(account.takeAchievements().contains(Achievements.MEMBERS_ONLY));

        Luxury cover = TestCompanies.luxury("comprehensive_cover");
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, cover.id(), cover.priceCents()));
        account.takeAchievements();
        assertEquals(Claim.EXCLUDED, exchange.claimCover(PLAYER, cover.id(), "fire", "minecraft:diamond_pickaxe", "minecraft:wooden_pickaxe"));
        assertTrue(account.takeAchievements().contains(Achievements.READ_THE_FINE_PRINT));
        assertEquals(Claim.SETTLED, exchange.claimCover(PLAYER, cover.id(), "", "minecraft:diamond_pickaxe", "minecraft:wooden_pickaxe"));
        assertTrue(account.takeAchievements().contains(Achievements.LIKE_FOR_LIKE));
    }

    /** A Fool and His Money: more spent in the Shop than the account has made, counted only once it has made something. */
    @Test
    void aFoolHasMadeAProfitAndSpentMoreThanIt() {
        Exchange exchange = funded(1000);
        Market.Stock stock = exchange.market().stocks().iterator().next();
        assertEquals(Exchange.Result.OK, exchange.buy(PLAYER, stock.company().ticker(), 20));
        stock.move(Math.log(1.5));
        assertEquals(Exchange.Result.OK, exchange.sell(PLAYER, stock.company().ticker(), 20));
        Account account = exchange.account(PLAYER);
        long profit = exchange.profit(account);
        assertTrue(profit > 0 && profit < 400 * E, "the trade should have made a modest profit: " + Money.format(profit));
        account.takeAchievements();
        Luxury fizz = TestCompanies.luxury("nether_fizz");
        while (account.luxuriesSpent() + fizz.priceCents() <= profit) {
            assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, fizz.id(), fizz.priceCents()));
            assertFalse(account.takeAchievements().contains(Achievements.A_FOOL_AND_HIS_MONEY), "not yet more than the profit");
        }
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, fizz.id(), fizz.priceCents()));
        assertTrue(account.takeAchievements().contains(Achievements.A_FOOL_AND_HIS_MONEY));
        assertEquals(profit, exchange.profit(account), "spending isn't a loss, so the profit it outspent stays as it was");
    }

    /** Most Conspicuous ranks what each player spent, and leaves out those who spent nothing. */
    @Test
    void mostConspicuousRanksWhatWasSpent() {
        Exchange exchange = funded(300);
        UUID other = new UUID(41, 3);
        UUID thrifty = new UUID(41, 4);
        exchange.deposit(other, 300);
        exchange.deposit(thrifty, 300);
        Luxury fizz = TestCompanies.luxury("nether_fizz");
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(other, fizz.id(), fizz.priceCents()));
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents()));
        List<Rankings.Entry> board = exchange.rankings().board(Rankings.CONSPICUOUS).entries();
        assertEquals(List.of(PLAYER, other), board.stream().map(Rankings.Entry::player).toList());
        assertEquals(List.of(SUIT.priceCents(), fizz.priceCents()), board.stream().map(Rankings.Entry::amount).toList());
    }

    /** A player who spends their entire balance in the Shop still appears in the rankings. */
    @Test
    void zeroBalanceShopSpenderAppearsInRankings() {
        Exchange exchange = funded(SUIT.priceCents() / E);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents()));
        assertEquals(0, exchange.account(PLAYER).balance());
        assertTrue(exchange.rankings().board(Rankings.CONSPICUOUS).entries().stream()
                .anyMatch(entry -> entry.player().equals(PLAYER) && entry.amount() == SUIT.priceCents()));
        assertTrue(exchange.rankings().board(Rankings.RICHEST).entries().stream()
                .anyMatch(entry -> entry.player().equals(PLAYER)));
    }

    /**
     * The club's mark asks each second whether every online player's week is paid, which opens no account for a player the exchange has
     * never seen.
     */
    @Test
    void askingWhetherAMemberIsPaidOpensNoAccount() {
        Exchange exchange = funded(500);
        assertFalse(exchange.luxuryPaidUp(PLAYER, CLUB.id()));
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, CLUB.id(), CLUB.priceCents()));
        assertTrue(exchange.luxuryPaidUp(PLAYER, CLUB.id()));
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents()));
        assertFalse(exchange.luxuryPaidUp(PLAYER, SUIT.id()), "something bought once has no week to pay");
        assertEquals(Luxury.EMERALD_CLUB, CLUB.id(), "the rankings and the mark know members by this ID");
        UUID stranger = new UUID(41, 2);
        assertFalse(exchange.luxuryPaidUp(stranger, CLUB.id()));
        assertFalse(Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().toString().contains(stranger.toString()),
                "asking about a stranger opened no account");
    }

    /** A three-copy edition at 100 emeralds, each 10 more than the last, sold beside the shipped catalogue. */
    private static final Luxury NUMBERED = new Luxury("test:numbered", "", 100 * E, 0, 3, 10 * E);

    private static Exchange withEdition(long emeralds) {
        Exchange exchange = funded(emeralds);
        exchange.syncLuxuries(java.util.stream.Stream.concat(TestCompanies.LUXURIES.stream(), java.util.stream.Stream.of(NUMBERED)).toList());
        return exchange;
    }

    /** Each one of an edition is numbered in the order it sold and costs more than the last; after the last, nothing is sold or charged. */
    @Test
    void anEditionIsNumberedRisesAndSellsOut() {
        Exchange exchange = withEdition(1000);
        Account account = exchange.account(PLAYER);
        assertEquals(3, exchange.luxuriesLeft(NUMBERED));
        assertEquals(-1, exchange.luxuriesLeft(SUIT), "the suit has no edition");
        for (int copy = 0; copy < 3; copy++) {
            long price = exchange.luxuryPrice(NUMBERED);
            assertEquals((100 + 10 * copy) * E, price);
            assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, NUMBERED.id(), price));
        }
        assertEquals(0, exchange.luxuriesLeft(NUMBERED));
        assertEquals(330 * E, account.luxuriesSpent());
        assertEquals(330 * E, exchange.ledger().total(Ledger.Line.LUXURIES));
        assertEquals(Exchange.Result.SOLD_OUT, exchange.buyLuxury(PLAYER, NUMBERED.id(), exchange.luxuryPrice(NUMBERED)));
        assertEquals(330 * E, account.luxuriesSpent(), "a sold-out edition charges nothing");
        assertEquals(List.of(new Luxury.Owed(NUMBERED.id(), 1, 3), new Luxury.Owed(NUMBERED.id(), 2, 3), new Luxury.Owed(NUMBERED.id(), 3, 3)),
                account.takeLuxuries());
        assertEquals(SUIT.priceCents(), exchange.luxuryPrice(SUIT), "a luxury with no edition keeps its price");
        assertEquals(0, exchange.ledgerMismatch());
    }

    /** Two players who saw the same price can't both buy at it, and two who saw the last one can't both have it. */
    @Test
    void twoBuyersCantBothHaveTheSameCopy() {
        UUID other = new UUID(41, 2);
        Exchange exchange = withEdition(1000);
        exchange.deposit(other, 1000);
        long seen = exchange.luxuryPrice(NUMBERED);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, NUMBERED.id(), seen));
        assertEquals(Exchange.Result.PRICE_CHANGED, exchange.buyLuxury(other, NUMBERED.id(), seen), "the price was revised meanwhile");
        assertEquals(0, exchange.account(other).luxuriesSpent());
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, NUMBERED.id(), exchange.luxuryPrice(NUMBERED)));
        long last = exchange.luxuryPrice(NUMBERED);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(other, NUMBERED.id(), last));
        assertEquals(Exchange.Result.SOLD_OUT, exchange.buyLuxury(PLAYER, NUMBERED.id(), last), "the last one is the other player's");
        assertEquals(List.of(new Luxury.Owed(NUMBERED.id(), 3, 3)), exchange.account(other).takeLuxuries());
    }

    /** A purchase the player can't afford takes no number, so the edition's numbers have no gaps. */
    @Test
    void aRefusedPurchaseTakesNoNumber() {
        Exchange exchange = withEdition(100);
        assertEquals(Exchange.Result.OK, exchange.buyLuxury(PLAYER, NUMBERED.id(), 100 * E));
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.buyLuxury(PLAYER, NUMBERED.id(), 110 * E));
        assertEquals(1, exchange.luxuriesSold(NUMBERED));
        assertEquals(2, exchange.luxuriesLeft(NUMBERED));
    }

    /**
     * How many have sold is saved with the exchange and outlives the file: a luxury taken off sale and put back carries on from its
     * numbers. A world from before editions has sold none, and a luxury owed from then, saved as its ID alone, still loads.
     */
    @Test
    void theEditionsCountIsSavedWithTheExchange() {
        Exchange exchange = withEdition(1000);
        exchange.buyLuxury(PLAYER, NUMBERED.id(), exchange.luxuryPrice(NUMBERED));
        exchange.buyLuxury(PLAYER, SUIT.id(), SUIT.priceCents());
        exchange.syncLuxuries(TestCompanies.LUXURIES);
        com.google.gson.JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        loaded.syncLuxuries(List.of(NUMBERED));
        assertEquals(1, loaded.luxuriesSold(NUMBERED));
        assertEquals(110 * E, loaded.luxuryPrice(NUMBERED));
        assertEquals(List.of(new Luxury.Owed(NUMBERED.id(), 1, 3), Luxury.Owed.of(SUIT.id())), loaded.account(PLAYER).takeLuxuries());

        json.remove("luxuries_sold");
        com.google.gson.JsonArray owed = new com.google.gson.JsonArray();
        owed.add(SUIT.id());
        json.getAsJsonObject("accounts").getAsJsonObject(PLAYER.toString()).add("luxuries_owed", owed);
        Exchange old = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        old.syncLuxuries(List.of(NUMBERED));
        assertEquals(0, old.luxuriesSold(NUMBERED));
        assertEquals(List.of(Luxury.Owed.of(SUIT.id())), old.account(PLAYER).takeLuxuries());
    }

    /** An edition in a file is a size and a rise in emeralds; a rise with no edition, or an edition no item could be exclusive in, is a bad file. */
    @Test
    void anEditionsFileNamesItsSizeAndRise() {
        Luxury read = parse("{\"price\": 10, \"edition\": 5, \"rise\": 2.5}").getOrThrow();
        assertEquals(5, read.edition());
        assertEquals(250, read.riseCents());
        assertEquals(10 * E + 4 * 250, read.priceAfter(99), "the last copy's price is as high as it goes");
        assertFalse(parse("{\"price\": 10}").getOrThrow().limited(), "an edition is optional");
        assertThrowsOnRead("{\"price\": 10, \"rise\": 1}");
        assertThrowsOnRead("{\"price\": 10, \"edition\": -1}");
        assertThrowsOnRead("{\"price\": 10, \"edition\": " + (Luxury.MAX_EDITION + 1) + "}");
        assertThrowsOnRead("{\"price\": 10, \"edition\": 1000, \"rise\": 999999}");
        Luxury yacht = TestCompanies.luxury("superyacht");
        assertEquals(10, yacht.edition());
        assertEquals(300 * E, yacht.riseCents());
        Luxury estate = TestCompanies.luxury("nether_estate");
        assertEquals(25, estate.edition());
        assertEquals(100 * E, estate.riseCents());
        assertEquals(List.of(estate, yacht), TestCompanies.LUXURIES.stream().filter(Luxury::limited).toList(), "only the estate and the yacht are numbered");
    }
}
