package com.github.poitchin.emeraldstreet.market;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The bank card: issued for a fee, replaced and cancelled, and paying villagers only what could be withdrawn, whoever presents it. */
class CardTest {
    private static final UUID OWNER = new UUID(0, 1);
    private static final UUID FRIEND = new UUID(0, 2);
    private static final long EMERALD = Money.CENTS_PER_EMERALD;

    private static Exchange funded(long emeralds) {
        Exchange exchange = TestCompanies.exchange(1);
        exchange.deposit(OWNER, emeralds);
        return exchange;
    }

    @Test
    void orderingACardTakesTheFeeOnItsOwnLineAndOwesTheCard() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.OK, exchange.orderCard(OWNER));
        assertEquals(100 * EMERALD - Brokerage.CARD_FEE_CENTS, exchange.account(OWNER).balance());
        assertEquals(Brokerage.CARD_FEE_CENTS, exchange.ledger().total(Ledger.Line.CARD_FEES));
        assertEquals(new Account.Card(1, true, true), exchange.account(OWNER).card());
        assertEquals(0, exchange.ledgerMismatch());
        assertEquals(Exchange.Result.CARD_WAITING, exchange.orderCard(OWNER), "one card waits at a time");
        assertTrue(exchange.account(OWNER).takeCard());
        assertFalse(exchange.account(OWNER).card().owed());
    }

    @Test
    void aCardsLookIsOnlyALook() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.OK, exchange.orderCard(OWNER, "slate"));
        assertEquals(new Account.Card(1, true, true, "slate"), exchange.account(OWNER).card());
        exchange.account(OWNER).takeCard();
        assertEquals("slate", exchange.account(OWNER).card().design(), "handing it over keeps its look");
        // A new look is a replacement, for the same fee as any card.
        assertEquals(Exchange.Result.OK, exchange.orderCard(OWNER, "night"));
        assertEquals(new Account.Card(2, true, true, "night"), exchange.account(OWNER).card());
        assertEquals(100 * EMERALD - 2 * Brokerage.CARD_FEE_CENTS, exchange.account(OWNER).balance());
        assertEquals(Exchange.Result.OK, exchange.cancelCard(OWNER));
        assertEquals("night", exchange.account(OWNER).card().design());
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void theFeeComesOnlyFromWhatCouldBeWithdrawn() {
        Exchange exchange = funded(10);
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.orderCard(OWNER));
        assertEquals(Account.Card.NONE, exchange.account(OWNER).card());
        assertEquals(10 * EMERALD, exchange.account(OWNER).balance());
        // Credit never pays for one: an account with nothing of its own is refused, however far the brokers trust it.
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.orderCard(FRIEND));
        assertEquals(0, exchange.account(FRIEND).balance());
    }

    @Test
    void aReplacementRefusesEveryCardBeforeIt() {
        Exchange exchange = funded(100);
        exchange.orderCard(OWNER);
        exchange.account(OWNER).takeCard();
        exchange.orderCard(OWNER);
        exchange.account(OWNER).takeCard();
        assertEquals(2, exchange.account(OWNER).card().number());
        assertEquals(-1, exchange.cardRoom(OWNER, 1));
        assertEquals(Exchange.Result.CARD_REFUSED, exchange.payByCard(OWNER, 1, FRIEND, "Friend", 5));
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 2, FRIEND, "Friend", 5));
        assertEquals(2 * Brokerage.CARD_FEE_CENTS, exchange.ledger().total(Ledger.Line.CARD_FEES), "a replacement costs the same");
    }

    @Test
    void cancellingIsFreeAndRefusesTheCardUntilTheNext() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.NO_CARD, exchange.cancelCard(OWNER));
        exchange.orderCard(OWNER);
        exchange.account(OWNER).takeCard();
        long before = exchange.account(OWNER).balance();
        assertEquals(Exchange.Result.OK, exchange.cancelCard(OWNER));
        assertEquals(before, exchange.account(OWNER).balance());
        assertEquals(Exchange.Result.CARD_REFUSED, exchange.payByCard(OWNER, 1, OWNER, "Owner", 1));
        assertEquals(Exchange.Result.OK, exchange.orderCard(OWNER));
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 2, OWNER, "Owner", 1));
    }

    @Test
    void aPaymentIsAWithdrawalAndTheOwnerHearsOfOthersPresentingIt() {
        Exchange exchange = funded(100);
        exchange.orderCard(OWNER);
        exchange.account(OWNER).takeCard();
        exchange.account(OWNER).takeNotices();
        long withdrawn = exchange.ledger().total(Ledger.Line.WITHDRAWN);
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, OWNER, "Owner", 3));
        assertTrue(exchange.account(OWNER).takeNotices().isEmpty(), "the owner's own trades need no note");
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, FRIEND, "Friend", 4));
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, FRIEND, "Friend", 6));
        assertEquals(withdrawn + 13 * EMERALD, exchange.ledger().total(Ledger.Line.WITHDRAWN));
        assertEquals(13 * EMERALD, exchange.ledger().total(Ledger.Line.CARD_PAYMENTS));
        assertEquals(0, exchange.ledgerMismatch());
        List<Notice> notices = exchange.account(OWNER).takeNotices();
        assertEquals(1, notices.size(), "a run of trades by one person is one note");
        assertEquals(List.of("Friend", "10", "2"), notices.getFirst().args());
        assertFalse(exchange.hasAccount(FRIEND), "presenting someone's card opens no account");
    }

    @Test
    void aCardSpendsOnlyWhatAWithdrawalCould() {
        Exchange exchange = funded(100);
        exchange.orderCard(OWNER);
        exchange.account(OWNER).takeCard();
        long free = exchange.freeToWithdraw(OWNER) / EMERALD;
        assertEquals(free, exchange.cardRoom(OWNER, 1));
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.payByCard(OWNER, 1, FRIEND, "Friend", free + 1));
        // Shorting holds money back behind the position, and the card can't reach it either.
        assertEquals(Exchange.Result.OK, exchange.sellShort(OWNER, "IRON", 2));
        long held = exchange.freeToWithdraw(OWNER) / EMERALD;
        assertTrue(held < exchange.account(OWNER).balance() / EMERALD);
        assertEquals(held, exchange.cardRoom(OWNER, 1));
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, FRIEND, "Friend", held));
        assertEquals(0, exchange.cardRoom(OWNER, 1));
    }

    /**
     * A card variant of {@code ExchangeTest.aFriendCantCollectWhatABorrowerNeverRepays}: a borrower buys on margin as far as the brokers
     * trust them and hands their card to a friend, who spends everything it will pay. The card pays nothing that was borrowed, so the
     * borrower's debt is never the friend's emeralds.
     */
    @Test
    void aFriendCantSpendWhatABorrowerBorrowed() {
        for (long stake : new long[] {30, 100, 500}) {
            // The stake is what's left once the card is paid for, all of it to borrow against.
            Exchange exchange = funded(stake + Brokerage.CARD_FEE_CENTS / EMERALD);
            exchange.orderCard(OWNER);
            exchange.account(OWNER).takeCard();
            for (long shares = 2000; shares > 0; shares /= 2) {
                exchange.marginBuy(OWNER, "IRON", shares);
            }
            assertTrue(exchange.account(OWNER).balance() < 0, "the borrower should be on credit");
            long spent = 0;
            for (int trade = 0; trade < 100; trade++) {
                if (exchange.payByCard(OWNER, 1, FRIEND, "Friend", 1) == Exchange.Result.OK) {
                    spent++;
                }
            }
            assertEquals(0, spent, "nothing borrowed leaves by card, with a stake of " + stake);
        }
    }

    @Test
    void aDailyLimitRefusesWhatsPastItUntilTheDayTurnsAndMovesNoMoney() {
        Exchange exchange = funded(200);
        exchange.orderCard(OWNER);
        exchange.account(OWNER).takeCard();
        assertEquals(Exchange.Result.BAD_QUANTITY, exchange.setCardLimit(OWNER, 17), "only the limits the Card tab offers");
        long before = exchange.account(OWNER).balance();
        assertEquals(Exchange.Result.OK, exchange.setCardLimit(OWNER, 16));
        assertEquals(before, exchange.account(OWNER).balance(), "setting a limit is free");
        assertEquals(16, exchange.cardRoom(OWNER, 1), "the limit, not the balance, is what the card can spend");
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, OWNER, "Owner", 10));
        assertEquals(6, exchange.cardRoom(OWNER, 1));
        assertEquals(6, exchange.cardLimitLeft(OWNER));
        // Whoever presents it, the same limit: a friend can't run up more than the owner allowed.
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.payByCard(OWNER, 1, FRIEND, "Friend", 7));
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, FRIEND, "Friend", 6));
        assertEquals(0, exchange.cardRoom(OWNER, 1));
        Account.CardUse use = exchange.account(OWNER).cardUse();
        assertTrue(use.lastByOther(), "the last use was the friend's");
        assertEquals(16, use.spentOn(exchange.today()));
        // A replacement keeps the owner's limit and what's been spent today.
        exchange.orderCard(OWNER);
        exchange.account(OWNER).takeCard();
        assertEquals(0, exchange.cardRoom(OWNER, 2));
        for (int hour = 0; hour < Market.STEPS_PER_DAY; hour++) {
            exchange.step(true);
        }
        assertEquals(16, exchange.cardRoom(OWNER, 2), "a new day, a new allowance");
        assertEquals(Exchange.Result.OK, exchange.setCardLimit(OWNER, 0));
        assertTrue(exchange.cardRoom(OWNER, 2) > 16, "no limit again: only what could be withdrawn");
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void savedCardUseComesBackAndOldSavesHaveNone() {
        Exchange exchange = funded(100);
        assertEquals(Exchange.Result.OK, exchange.orderCard(OWNER));
        assertEquals(Exchange.Result.OK, exchange.setCardLimit(OWNER, 64));
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, OWNER, "Owner", 3));
        com.google.gson.JsonObject encoded = Account.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE,
                exchange.account(OWNER)).getOrThrow().getAsJsonObject();
        Account saved = Account.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, encoded).getOrThrow();
        assertEquals(exchange.account(OWNER).cardUse(), saved.cardUse());

        com.google.gson.JsonObject oldJson = encoded.deepCopy();
        oldJson.remove("card_use");
        oldJson.remove("card");
        Account oldAccount = Account.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, oldJson).getOrThrow();
        assertEquals(Account.CardUse.NONE, oldAccount.cardUse());
        assertFalse(oldAccount.card().active());
    }

    /**
     * Everything a withdrawal holds back, a card holds back too: tax owed so far, corporate tax owed, what a cover-up could cost if it
     * came out, and the gap between a company's vault and its loan. A card pays exactly what could be withdrawn, and the rest stays.
     */
    @Test
    void aCardHoldsBackEverythingAWithdrawalDoes() {
        for (String hold : List.of("tax", "corporate tax", "cover-up", "loan gap")) {
            Exchange exchange = funded(5_000);
            exchange.orderCard(OWNER);
            exchange.account(OWNER).takeCard();
            long held = TestCompanies.holdBack(exchange, OWNER, hold);
            assertTrue(held > 0, "nothing was held back for " + hold);
            Account account = exchange.account(OWNER);
            long room = exchange.cardRoom(OWNER, 1);
            assertEquals(exchange.freeToWithdraw(OWNER) / EMERALD, room, hold);
            assertTrue(room < account.balance() / EMERALD, "the card stops short of the balance for " + hold);
            assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.payByCard(OWNER, 1, FRIEND, "Friend", room + 1), hold);
            assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, FRIEND, "Friend", room), hold);
            assertEquals(0, exchange.cardRoom(OWNER, 1), hold);
            assertTrue(account.balance() >= held, "what's held back for " + hold + " is still there");
            assertEquals(0, exchange.ledgerMismatch(), hold);
        }
    }

    /**
     * A levy on the card fee is shown in the fee, must fit in what could be withdrawn alongside it, and goes to the Treasury, while the
     * fee itself is gone.
     */
    @Test
    void aLevyOnTheCardFeeIsShownMustFitAndGoesToTheTreasury() {
        long fee = Brokerage.CARD_FEE_CENTS;
        Exchange exchange = funded(fee / EMERALD + 5);
        exchange.setPolicies(List.of((flow, type, cents) -> flow == Policy.Flow.CARD_FEE ? -cents * 2 / 5 : 0));
        long levy = fee * 2 / 5;
        assertTrue(levy > 5 * EMERALD, "the levy is more than the room left beside the fee");
        assertEquals(fee + levy, exchange.cardFee(), "the fee shown includes the levy");
        assertEquals(Exchange.Result.INSUFFICIENT_FUNDS, exchange.orderCard(OWNER), "the fee fits, but not with the levy");
        assertEquals(0, exchange.ledger().total(Ledger.Line.CARD_FEES), "a refused card costs nothing");

        exchange.deposit(OWNER, levy / EMERALD);
        long treasury = exchange.treasury().balance();
        long balance = exchange.account(OWNER).balance();
        assertEquals(Exchange.Result.OK, exchange.orderCard(OWNER));
        assertEquals(balance - fee - levy, exchange.account(OWNER).balance());
        assertEquals(fee, exchange.ledger().total(Ledger.Line.CARD_FEES));
        assertEquals(treasury + levy, exchange.treasury().balance(), "the levy went to the Treasury");
        assertEquals(0, exchange.ledgerMismatch());
    }
}
