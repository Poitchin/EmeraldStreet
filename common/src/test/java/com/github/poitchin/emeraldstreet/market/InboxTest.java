package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Notices are dated and kept in an Inbox, what waits for an answer is read from the state, and the "my
 * holdings" chat setting picks the headlines about what a player holds. None of it moves money.
 */
class InboxTest {
    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);

    @Test
    void noticesAreDatedByTheHourTheyHappenedInAndKeptInTheInbox() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.step(true);
        Account account = exchange.account(ALICE);
        account.addNotice("margin_warning");
        exchange.step(true);
        long hour = exchange.market().currentStep();
        exchange.step(true);
        List<Notice> taken = account.takeNotices(exchange.market().currentStep());
        assertEquals(1, taken.size());
        assertEquals(hour, taken.getFirst().step(), "dated by the hour it was written in, not the hour it was read");
        assertTrue(taken.getFirst().urgent());
        assertTrue(new Notice("company_bankrupt", List.of("Starter Firm")).urgent(), "losing the firm gets through when only urgent notices show");
        assertEquals(taken, account.inbox());
        assertEquals(0, account.noticesWaiting());
    }

    @Test
    void theInboxKeepsTheLastThirty() {
        Account account = new Account();
        for (int i = 0; i < Account.MAX_NOTICES + 5; i++) {
            account.addNotice("tax_paid", Integer.toString(i));
            account.takeNotices(i);
        }
        assertEquals(Account.MAX_NOTICES, account.inbox().size());
        assertEquals("5", account.inbox().getFirst().args().getFirst(), "the oldest go first");
    }

    @Test
    void whatsNewInTheInboxIsCountedUntilItsOpened() {
        Exchange exchange = TestCompanies.exchange(5);
        exchange.deposit(ALICE, 10);
        Account account = exchange.account(ALICE);
        account.addNotice("tax_paid", "1.00");
        assertEquals(0, account.unread(), "not in the Inbox yet");
        account.takeNotices(30);
        account.file("luxury_receipt", List.of(), 30);
        assertEquals(1, account.unread(), "a receipt was just seen on the Terminal");
        assertEquals(1, account.copy().unread());

        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        assertEquals(1, Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().account(ALICE).unread());
        json.getAsJsonObject("accounts").getAsJsonObject(ALICE.toString()).getAsJsonArray("inbox")
                .forEach(letter -> letter.getAsJsonObject().remove("read"));
        assertEquals(0, Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().account(ALICE).unread(), "an older world's Inbox counts as read");

        account.addNotice("tax_paid", "2.00");
        account.addNotice("tax_paid", "3.00");
        account.takeNotices(31);
        assertEquals(3, account.unread());
        assertTrue(account.readNotice("tax_paid", List.of("2.00")), "a notice clicked at the foot of the screen has been read");
        assertEquals(List.of(false, true, true, false), account.inbox().stream().map(Notice::read).toList(),
                "that one, and only that one; the receipt was seen as it came");
        assertFalse(account.readNotice("tax_paid", List.of("2.00")), "it was read already");
        assertEquals(2, account.unread());
        assertTrue(account.readInbox());
        assertEquals(0, account.unread());
        assertFalse(account.readInbox());
        assertFalse(account.readNotice("tax_paid", List.of("3.00")), "nothing new to read");
        for (int i = 0; i < Account.MAX_NOTICES + 5; i++) {
            account.addNotice("tax_paid", "1.00");
            account.takeNotices(i);
        }
        assertEquals(Account.MAX_NOTICES, account.unread(), "no more than the Inbox holds");
    }

    @Test
    void restoringAnAccountUndoesItsNotices() {
        Account account = new Account();
        Account before = account.copy();
        account.addNotice("limit_buy_filled", "1", "CROP", "1.00");
        account.restore(before);
        assertEquals(0, account.noticesWaiting(), "a refused borrowed order leaves no word of a fill");
    }

    @Test
    void theInboxIsSavedAndOldWorldsLoadWithout() {
        Exchange exchange = TestCompanies.exchange(5);
        exchange.deposit(ALICE, 10);
        Account account = exchange.account(ALICE);
        account.addNotice("tax_paid", "1.00");
        account.takeNotices(30);
        account.addNotice("dividends_received", "2.00");

        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(account.inbox(), loaded.account(ALICE).inbox());
        assertEquals(1, loaded.account(ALICE).noticesWaiting());

        JsonObject saved = json.getAsJsonObject("accounts").getAsJsonObject(ALICE.toString());
        saved.remove("inbox");
        // Saves from when headlines could go to chat kept the setting; it's ignored now.
        saved.addProperty("chat", "all");
        saved.getAsJsonArray("notices").forEach(notice -> notice.getAsJsonObject().remove("step"));
        Exchange old = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertTrue(old.account(ALICE).inbox().isEmpty());
        assertEquals(Notice.UNDATED, old.account(ALICE).takeNotices().getFirst().step());
    }

    @Test
    void whatWaitsForAnAnswerIsReadFromTheStateAndClearsWhenAnswered() {
        Exchange exchange = TestCompanies.exchange(9);
        exchange.step(true);
        exchange.deposit(ALICE, 20_000);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, ALICE, "quarry", "Cooked Books"));
        assertEquals(Exchange.Waiting.NONE, exchange.waiting(ALICE));
        for (int i = 0; i < Market.STEPS_PER_DAY; i++) {
            exchange.step(i < 12);
        }
        assertEquals(Exchange.Result.OK, exchange.forceScandal(ALICE));
        assertEquals(1, exchange.waiting(ALICE).boardroom());
        exchange.account(ALICE).takeNotices();
        assertEquals(1, exchange.waiting(ALICE).total(), "taking the notices answers nothing");
        assertEquals(Exchange.Result.OK, exchange.answerScandal(ALICE, Scandal.DISCLOSE));
        assertEquals(0, exchange.waiting(ALICE).total());
        assertEquals(Exchange.Waiting.NONE, exchange.waiting(BOB), "nobody without a company waits on anything");
    }
}
