package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.ClubMark;
import com.github.poitchin.emeraldstreet.content.ModSounds;
import com.github.poitchin.emeraldstreet.network.MerchantShop;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalNotice;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Unit tests covering Step 6 UX fixes (Boardroom ordering, depth estimates, sounds, Inbox links, disconnect cleanup). */
class ClientUxTest {

    @Test
    void boardroomNeverLocksOutOperatingDecisionsDuringCrises() {
        assertEquals(List.of(BoardroomApp.CardKind.BUSINESS),
                BoardroomApp.cardOrder(false, false, false, false, false, true));

        // Unanswered crisis shows first, with operating decisions right below.
        assertEquals(List.of(BoardroomApp.CardKind.SCANDAL, BoardroomApp.CardKind.BUSINESS),
                BoardroomApp.cardOrder(true, false, false, false, false, true));
        assertEquals(List.of(BoardroomApp.CardKind.STRIKE, BoardroomApp.CardKind.BUSINESS),
                BoardroomApp.cardOrder(false, false, true, false, false, true));

        // Answered single crisis yields top spot to normal operating decisions so players don't wait until payday.
        assertEquals(List.of(BoardroomApp.CardKind.BUSINESS, BoardroomApp.CardKind.SCANDAL),
                BoardroomApp.cardOrder(true, true, false, false, false, true));
        assertEquals(List.of(BoardroomApp.CardKind.BUSINESS, BoardroomApp.CardKind.STRIKE),
                BoardroomApp.cardOrder(false, false, true, true, false, true));

        // Both crises active still keep operating decisions accessible and honour the Crisis toggle.
        assertEquals(List.of(BoardroomApp.CardKind.SCANDAL, BoardroomApp.CardKind.BUSINESS),
                BoardroomApp.cardOrder(true, true, true, true, false, true));
        assertEquals(List.of(BoardroomApp.CardKind.STRIKE, BoardroomApp.CardKind.BUSINESS),
                BoardroomApp.cardOrder(true, true, true, true, true, true));

        // No business decision leaves only the crisis card.
        assertEquals(List.of(BoardroomApp.CardKind.STRIKE),
                BoardroomApp.cardOrder(false, false, true, false, false, false));
    }

    @Test
    void listedOrderEstimatesWalkBookDepthAndPrimaryOffering() {
        TerminalUpdate.Listed listed = new TerminalUpdate.Listed(
                100, 50, 10, 1000, 0, 0, 100, TerminalUpdate.Prospectus.NONE,
                0, -1, 0, 5,
                new TerminalUpdate.BookView(
                        List.of(new TerminalUpdate.BookLevel(1000, 4), new TerminalUpdate.BookLevel(900, 10)),
                        List.of(new TerminalUpdate.BookLevel(1050, 3), new TerminalUpdate.BookLevel(1200, 10)),
                        List.of(), 0));

        // Buy 8: 3 from cheap ask @ 1050 + 5 from IPO @ 1100 (1000 + 10%):
        // ask: 3*1050=3150 + 1% fee (32) = 3182; primary: ceil(5*1100)=5500 + 1% fee (55) = 5555 -> total 8737
        MarketApp.Estimate buy8 = MarketApp.estimateListedBuy(listed, 8);
        assertEquals(8737L, buy8.cents());
        assertEquals(false, buy8.partial());

        // Buy 10: walks cheap ask (3) -> primary (5) -> dear ask @ 1200 (2):
        // dear slice: 2*1200=2400 + 1% fee (24) = 2424 -> total 8737 + 2424 = 11161
        MarketApp.Estimate buy10 = MarketApp.estimateListedBuy(listed, 10);
        assertEquals(11161L, buy10.cents());
        assertEquals(false, buy10.partial());

        // Insufficient shallow depth (< 5 ask levels) yields 0 ("--") instead of extrapolating bestAsk * size.
        MarketApp.Estimate buy20 = MarketApp.estimateListedBuy(listed, 20);
        assertEquals(0L, buy20.cents());

        // Sell 8: 4 @ 1000 (4000 - 40 = 3960) + 4 @ 900 (3600 - 36 = 3564) = 7524
        MarketApp.Estimate sell8 = MarketApp.estimateListedSell(listed, 8);
        assertEquals(7524L, sell8.cents());
        assertEquals(false, sell8.partial());

        // Full 5 bid levels with size exceeding visible top 5 depth returns partial = true ("...+")
        TerminalUpdate.Listed deepBook = new TerminalUpdate.Listed(
                100, 50, 0, 1000, 0, 0, 100, TerminalUpdate.Prospectus.NONE,
                0, -1, 0, 0,
                new TerminalUpdate.BookView(
                        List.of(
                                new TerminalUpdate.BookLevel(1000, 2),
                                new TerminalUpdate.BookLevel(990, 2),
                                new TerminalUpdate.BookLevel(980, 2),
                                new TerminalUpdate.BookLevel(970, 2),
                                new TerminalUpdate.BookLevel(960, 2)),
                        List.of(), List.of(), 0));
        MarketApp.Estimate deepSell = MarketApp.estimateListedSell(deepBook, 32);
        assertTrue(deepSell.cents() > 0);
        assertTrue(deepSell.partial());

        // Receivership redemption values directly at bookCents with no fee and no buy.
        TerminalUpdate.Listed rec = new TerminalUpdate.Listed(
                100, 50, 0, 1000, 0, 0, 100,
                new TerminalUpdate.Prospectus("", "", 0, 0, 0, 0, 0, 0, List.of(), false, false, true, false, 0),
                0, -1, 0, 0, TerminalUpdate.BookView.NONE);
        assertEquals(0L, MarketApp.estimateListedBuy(rec, 1).cents());
        assertEquals(8000L, MarketApp.estimateListedSell(rec, 8).cents());
    }

    @Test
    void terminalSoundsCoverListedFillsBookOrdersAndPriceAlerts() {
        TerminalAction bookOrder = new TerminalAction.PlaceBookOrder("GRVL", true, 5, 1000);
        assertEquals(ModSounds.ORDER_FILLED, TerminalSounds.soundForAnswer(null, "redeemed"));
        assertEquals(ModSounds.ORDER_FILLED, TerminalSounds.soundForAnswer(bookOrder, "book_bid_filled"));
        assertEquals(ModSounds.ORDER_FILLED, TerminalSounds.soundForAnswer(bookOrder, "book_ask_filled"));
        assertEquals(ModSounds.ORDER_FILLED, TerminalSounds.soundForAnswer(bookOrder, "book_bid_partial"));
        assertEquals(ModSounds.ORDER_FILLED, TerminalSounds.soundForAnswer(bookOrder, "book_ask_partial"));
        assertNull(TerminalSounds.soundForAnswer(bookOrder, "book_bid_placed"), "resting bid is not a refusal");
        assertNull(TerminalSounds.soundForAnswer(bookOrder, "book_ask_placed"), "resting ask is not a refusal");
        assertEquals(ModSounds.ORDER_REFUSED, TerminalSounds.soundForAnswer(bookOrder, "insufficient_funds"));
        assertEquals(ModSounds.ORDER_REFUSED,
                TerminalSounds.soundForAnswer(new TerminalAction.Buy("CROP", 8), "insufficient_funds_margin"));

        assertEquals(ModSounds.URGENT_NOTICE, TerminalSounds.soundForNotice("price_alert_rose", false));
        assertEquals(ModSounds.URGENT_NOTICE, TerminalSounds.soundForNotice("price_alert_fell", false));
        assertEquals(ModSounds.ORDER_FILLED, TerminalSounds.soundForNotice("book_bid_filled", false));
        assertEquals(ModSounds.MARGIN_CALL, TerminalSounds.soundForNotice("margin_warning", true));
    }

    @Test
    void inboxLinksAlertsFillsDividendsTaxAndLoansToTheirApps() {
        assertEquals(new InboxApp.Place(TerminalScreen.App.MARKET), InboxApp.answeredIn("price_alert_rose"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.MARKET), InboxApp.answeredIn("limit_buy_filled"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.MARKET), InboxApp.answeredIn("book_ask_filled"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.MARKET), InboxApp.answeredIn("order_split"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.MARKET), InboxApp.answeredIn("shareholder_strike"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.MARKET), InboxApp.answeredIn("dividend_cut_notice"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.MARKET), InboxApp.answeredIn("loan_bid_cancelled"));

        assertEquals(new InboxApp.Place(TerminalScreen.App.BANK, BankApp.ACCOUNT), InboxApp.answeredIn("dividends_received"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.BANK, BankApp.ACCOUNT), InboxApp.answeredIn("company_dividend"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.BANK, BankApp.ACCOUNT), InboxApp.answeredIn("taken_private_paid"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.BANK, BankApp.ACCOUNT), InboxApp.answeredIn("delisted_paid"));

        assertEquals(new InboxApp.Place(TerminalScreen.App.MINISTRY), InboxApp.answeredIn("tax_paid"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.MINISTRY), InboxApp.answeredIn("loan_charged"));
        assertEquals(new InboxApp.Place(TerminalScreen.App.MINISTRY), InboxApp.answeredIn("loan_default"));

        assertEquals(new InboxApp.Place(TerminalScreen.App.FIRM, FirmApp.OVERVIEW), InboxApp.answeredIn("loan_repaid"));
    }

    @Test
    void disconnectClearsClientConnectionAndCachesCleanly() {
        MerchantShop.received(7, "farmer");
        assertEquals("farmer", MerchantShop.clientShop(7));
        TerminalApp.lastSent = new TerminalAction.Buy("CROP", 1);
        NoticeStrip.INSTANCE.add(new TerminalNotice("dividends_received", List.of("1.00"), false));
        NoticeStrip.INSTANCE.tick(false);
        NoticeStrip.INSTANCE.add(new TerminalNotice("margin_warning", List.of(), true));

        TerminalClient.disconnected();

        assertEquals("", MerchantShop.clientShop(7));
        assertEquals("", MerchantShop.activeClientShop());
        assertNull(TerminalApp.lastSent);
        assertNull(NoticeStrip.INSTANCE.shown());
        assertFalse(NoticeStrip.INSTANCE.tick(false));
        ClubMark.clearClient();
        Glance.clear();
        TerminalAmbience.clear();
        TickerTapeRenderer.clearCaches();
    }
}
