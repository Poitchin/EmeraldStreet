package com.github.poitchin.emeraldstreet.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Listing;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.PlayerCompany;
import com.github.poitchin.emeraldstreet.market.Staff;
import com.github.poitchin.emeraldstreet.market.TestCompanies;
import com.github.poitchin.emeraldstreet.market.Voyage;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The Terminal's handlers for the actions no in-game run clicks: each is run as a click runs it, and must answer with a status line that
 * exists, with what it fills in, and tell everyone else at a Terminal only when what they see changed. The exchange's side of each action
 * has its own tests; these check what the handler adds: reading the action, the answer, and the broadcast.
 */
class TerminalHandlersTest {
    private static final UUID OWNER = new UUID(31, 1);
    private static final UUID BUYER = new UUID(31, 2);
    private static JsonObject lang;

    @BeforeAll
    static void readLang() throws IOException {
        try (InputStream in = Objects.requireNonNull(TerminalHandlersTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json"))) {
            lang = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static TerminalService.Answer company(Exchange exchange, TerminalAction action) {
        return checked(TerminalService.companyAction(exchange, OWNER, action));
    }

    private static TerminalService.Answer account(Exchange exchange, UUID player, TerminalAction action) {
        return checked(TerminalService.accountAction(exchange, player, action));
    }

    private static TerminalService.Answer checked(TerminalService.Answer answer) {
        assertTrue(lang.has("emeraldstreet.status." + answer.status()), "no status line for " + answer.status());
        return answer;
    }

    /** A company of this type with its full team, as the Firm app's founding form leaves it. */
    private static Exchange founded(String type) {
        BusinessType business = BusinessType.byId(type);
        Exchange exchange = TestCompanies.exchange(5);
        exchange.setTraders(true, true);
        exchange.step(true);
        exchange.deposit(OWNER, business.capitalCents() / Money.CENTS_PER_EMERALD * 2);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, OWNER, type, "Handler Test"));
        for (int i = 0; i < business.teamSize(); i++) {
            assertEquals(Exchange.Result.OK, exchange.hire(OWNER, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER));
        }
        return exchange;
    }

    /** A quarry listed as ROCK, a month old, with a buyer holding some of its shares. */
    private static Exchange listed() {
        Exchange exchange = TestCompanies.exchange(9);
        exchange.deposit(OWNER, 5_000);
        exchange.deposit(BUYER, 10_000);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, OWNER, "quarry", "Gravel Bros"));
        TestCompanies.calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, exchange.goPublic(OWNER, "ROCK", 0, 0));
        assertEquals(Exchange.Result.OK, exchange.buy(BUYER, "ROCK", 10));
        return exchange;
    }

    @Test
    void decisionsAreReadAndAnswered() {
        Exchange quarry = founded("quarry");
        assertEquals("dig_planned.deep", company(quarry, new TerminalAction.PlanDig("deep", true)).status());
        assertEquals("dig_planned_uninspected.shallow", company(quarry, new TerminalAction.PlanDig("shallow", false)).status());
        assertEquals("unknown_depth", company(quarry, new TerminalAction.PlanDig("hollow", true)).status());

        Exchange post = founded("trading_post");
        assertEquals("shelves_stocked.luxuries", company(post, new TerminalAction.StockShelves("luxuries")).status());
        assertEquals("unknown_goods", company(post, new TerminalAction.StockShelves("contraband")).status());
        assertEquals("no_shelves", company(quarry, new TerminalAction.StockShelves("luxuries")).status(), "a quarry has no shelves");

        Exchange startup = founded("disruptive_startup");
        assertEquals("pivot_ordered", company(startup, new TerminalAction.Pivot(true)).status());
        assertEquals("pivot_cancelled", company(startup, new TerminalAction.Pivot(false)).status());

        Exchange expedition = founded("end_expedition");
        assertEquals("no_orders_needed", company(expedition, new TerminalAction.VoyageOrders(true)).status(), "nobody is camped in port");
        assertEquals("destination_set.city", company(expedition, new TerminalAction.SetDestination("city")).status());
        assertEquals("unknown_destination", company(expedition, new TerminalAction.SetDestination("atlantis")).status());
        for (int day = 0; day < 60 && !expedition.company(OWNER).orElseThrow().decision(Voyage.class).orElseThrow().awaitingOrders(); day++) {
            TestCompanies.days(expedition, 1);
            TestCompanies.grantRaises(expedition, OWNER);
        }
        assertEquals("orders_push", company(expedition, new TerminalAction.VoyageOrders(true)).status(), "camped, waiting for orders");
        assertEquals("orders_turn_back", company(expedition, new TerminalAction.VoyageOrders(false)).status());

        for (Exchange unlisted : List.of(quarry, post, startup, expedition)) {
            assertFalse(company(unlisted, new TerminalAction.TakeProfit()).broadcast(), "a private company is nobody else's business");
        }
    }

    @Test
    void aRoleChangesHandsByName() {
        Exchange exchange = founded("trading_post");
        Staff worker = exchange.company(OWNER).orElseThrow().staff().getFirst();
        TerminalService.Answer answer = company(exchange, new TerminalAction.TransferRole(exchange.shownId(worker.person()), Staff.Role.MANAGER));
        assertEquals("role_transferred.manager", answer.status());
        assertEquals(List.of(worker.name()), answer.args());
        assertEquals("transfer_cooldown", company(exchange, new TerminalAction.TransferRole(exchange.shownId(worker.person()), Staff.Role.WORKER)).status(),
                "not straight back");
        assertEquals("no_such_person", company(exchange, new TerminalAction.TransferRole(new UUID(0, 99), Staff.Role.MANAGER)).status());
    }

    /** Clients never learn a person's own ID, so every action that names someone takes the ID they're shown by, and only that. */
    @Test
    void peopleAreNamedOnlyByTheIdTheyAreShownBy() {
        Exchange exchange = founded("trading_post");
        UUID rival = new UUID(31, 3);
        exchange.deposit(rival, BusinessType.byId("trading_post").capitalCents() / Money.CENTS_PER_EMERALD * 2);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, rival, "trading_post", "Rival Test"));
        UUID theirs = TestCompanies.applicants(exchange).getLast().id();
        assertEquals(Exchange.Result.OK, exchange.hire(rival, theirs, Staff.Role.WORKER));
        UUID mine = exchange.company(OWNER).orElseThrow().staff().getFirst().person();
        UUID applicant = TestCompanies.applicants(exchange).getFirst().id();

        // Firing comes last, since it changes who works here.
        Map<UUID, List<Function<UUID, TerminalAction>>> actions = new LinkedHashMap<>();
        actions.put(applicant, List.of(TerminalAction.CheckReference::new, id -> new TerminalAction.Hire(id, Staff.Role.MANAGER)));
        actions.put(theirs, List.of(id -> new TerminalAction.Poach(id, Staff.Role.WORKER, 1)));
        actions.put(mine, List.of(id -> new TerminalAction.AnswerRaise(id, true, 1), id -> new TerminalAction.AnswerPoach(id, true, 1),
                id -> new TerminalAction.TransferRole(id, Staff.Role.ACCOUNTANT), TerminalAction.Fire::new));
        actions.forEach((person, kinds) -> kinds.forEach(kind -> {
            assertEquals("no_such_person", company(exchange, kind.apply(person)).status(), kind.apply(person) + " by their own ID");
            TerminalAction shown = kind.apply(exchange.shownId(person));
            assertNotEquals("no_such_person", company(exchange, shown).status(), shown + " by the ID they're shown by");
        }));
    }

    @Test
    void aStrikeIsAnswered() {
        Exchange exchange = founded("farmers_coop");
        assertEquals("no_strike", company(exchange, new TerminalAction.AnswerStrike(true)).status());
        // Staff strike over pay they've had a week to resent.
        for (int day = 0; day < 8; day++) {
            TestCompanies.days(exchange, 1);
            TestCompanies.grantRaises(exchange, OWNER);
        }
        assertEquals(Exchange.Result.OK, exchange.forceStrike(OWNER));
        assertEquals("strike_refusing", company(exchange, new TerminalAction.AnswerStrike(false)).status());
        assertEquals("strike_granting", company(exchange, new TerminalAction.AnswerStrike(true)).status());
    }

    @Test
    void aListedCompanysTermsAreEveryonesBusiness() {
        Exchange exchange = listed();
        TerminalService.Answer premium = company(exchange, new TerminalAction.SetPremium(20));
        assertEquals("premium_set", premium.status());
        assertEquals(List.of("20%"), premium.args());
        assertTrue(premium.broadcast(), "the premium is on everyone's Market");
        assertEquals("bad_premium", company(exchange, new TerminalAction.SetPremium(Listing.MAX_PREMIUM_PERCENT + 1)).status());

        TerminalService.Answer closed = company(exchange, new TerminalAction.SetOffering(0));
        assertEquals("offering_closed", closed.status());
        assertTrue(closed.broadcast(), "the shares on offer are on everyone's Market");

        TerminalService.Answer again = company(exchange, new TerminalAction.SetPremium(20));
        assertEquals("premium_set", again.status());
        assertFalse(again.broadcast(), "nothing anyone else sees changed");
    }

    @Test
    void aBuybackSaysWhatItRetiredAndSpent() {
        Exchange exchange = listed();
        long book = Math.round(exchange.company(OWNER).orElseThrow().bookPerShare());
        assertEquals(Exchange.Result.OK, exchange.placeBookOrder(BUYER, "ROCK", false, 4, book));
        assertEquals("bad_quantity", company(exchange, new TerminalAction.Buyback(-1)).status());
        long publicBefore = exchange.company(OWNER).flatMap(PlayerCompany::listing).orElseThrow().publicShares();
        TerminalService.Answer answer = company(exchange, new TerminalAction.Buyback(0));
        assertEquals("buyback_done", answer.status());
        long retired = publicBefore - exchange.company(OWNER).flatMap(PlayerCompany::listing).orElseThrow().publicShares();
        assertEquals(4, retired);
        assertEquals("4", answer.args().getFirst());
        assertTrue(answer.broadcast());
    }

    @Test
    void takingACompanyPrivateNamesIt() {
        Exchange exchange = listed();
        TerminalService.Answer answer = company(exchange, new TerminalAction.TakePrivate());
        assertEquals("company_taken_private", answer.status());
        assertEquals(List.of("Gravel Bros", "ROCK"), answer.args());
        assertTrue(answer.broadcast(), "a company leaving the Market is everyone's business");
    }

    @Test
    void cardSettingsAreAnswered() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.deposit(BUYER, 500);
        assertEquals("card_limit_set", account(exchange, BUYER, new TerminalAction.SetCardLimit(64)).status());
        assertEquals(List.of("64"), account(exchange, BUYER, new TerminalAction.SetCardLimit(64)).args());
        assertEquals("card_limit_off", account(exchange, BUYER, new TerminalAction.SetCardLimit(0)).status());
        assertEquals("bad_quantity", account(exchange, BUYER, new TerminalAction.SetCardLimit(65)).status(), "only the limits offered");
        assertEquals("no_card", account(exchange, BUYER, new TerminalAction.CancelCard()).status());
        assertEquals(Exchange.Result.OK, exchange.orderCard(BUYER));
        assertEquals("card_cancelled", account(exchange, BUYER, new TerminalAction.CancelCard()).status());
    }

    @Test
    void aBookOrderIsPlacedAndCancelledForEveryoneToSee() {
        Exchange exchange = listed();
        TerminalService.Answer placed = account(exchange, BUYER, new TerminalAction.PlaceBookOrder("ROCK", false, 2, 10_000));
        assertEquals("book_ask_placed", placed.status());
        assertTrue(placed.broadcast());
        long id = exchange.orderBook().playerOrders(BUYER, "ROCK").getFirst().id();
        assertEquals("no_such_order", account(exchange, BUYER, new TerminalAction.CancelBookOrder(id + 1000)).status());
        TerminalService.Answer cancelled = account(exchange, BUYER, new TerminalAction.CancelBookOrder(id));
        assertEquals("order_cancelled", cancelled.status());
        assertTrue(cancelled.broadcast());
        assertTrue(exchange.orderBook().playerOrders(BUYER, "ROCK").isEmpty());
    }

    @Test
    void placeBookOrderDistinguishesRestingImmediateFillAndPartialFill() {
        Exchange exchange = listed();
        long book = Math.round(exchange.company(OWNER).orElseThrow().bookPerShare());
        // Rest 4 asks from BUYER above any bids.
        assertEquals("book_ask_placed",
                account(exchange, BUYER, new TerminalAction.PlaceBookOrder("ROCK", false, 4, book + 100)).status());

        UUID bidder = new UUID(31, 3);
        exchange.deposit(bidder, 5_000);
        // Crossing bid for 2 fills immediately with nothing resting.
        assertEquals("book_bid_filled",
                account(exchange, bidder, new TerminalAction.PlaceBookOrder("ROCK", true, 2, book + 100)).status());
        // Crossing bid for 5 fills the remaining 2 asks and leaves 3 resting.
        assertEquals("book_bid_partial",
                account(exchange, bidder, new TerminalAction.PlaceBookOrder("ROCK", true, 5, book + 100)).status());
        // Crossing sell from BUYER hits the 3 resting bids, leaving 0 resting if 3 sold or partial if more.
        assertEquals("book_ask_partial",
                account(exchange, BUYER, new TerminalAction.PlaceBookOrder("ROCK", false, 5, book + 100)).status());
    }

    @Test
    void insufficientFundsSuggestsMarginOnlyOnNpcCashBuys() {
        Exchange exchange = listed();
        UUID broke = new UUID(31, 4);
        assertEquals("insufficient_funds_margin",
                TerminalService.tradeAction(exchange, broke, true, TerminalService.Trade.BUY, "CROP", 10).status());
        assertEquals("insufficient_funds",
                TerminalService.tradeAction(exchange, broke, true, TerminalService.Trade.BUY, "ROCK", 1).status());
        assertEquals("insufficient_funds",
                account(exchange, broke, new TerminalAction.PlaceBookOrder("ROCK", true, 1, 1_000)).status());
        while (exchange.freeToWithdraw(OWNER) >= Money.CENTS_PER_EMERALD) {
            company(exchange, new TerminalAction.FundCompany(2304));
        }
        assertEquals("insufficient_funds",
                company(exchange, new TerminalAction.FundCompany(64)).status());
        assertEquals("insufficient_funds",
                checked(TerminalService.companyAction(exchange, broke,
                        new TerminalAction.FoundCompany("Broke Co", "farmers_coop", false))).status());
    }

    @Test
    void takeProfitInReceivershipReturnsInReceivership() {
        Exchange exchange = listed();
        exchange.setDormancyEnabled(true);
        // Public shareholders hold 10 ROCK; advance offline days into receivership without seeing OWNER.
        for (int i = 0; i < Listing.RECEIVERSHIP_DAYS + 5; i++) {
            exchange.markSeen(BUYER);
            TestCompanies.days(exchange, 1);
            TestCompanies.grantRaises(exchange, OWNER);
        }
        assertTrue(exchange.company(OWNER).flatMap(PlayerCompany::listing).orElseThrow().receivership());
        assertEquals("in_receivership", company(exchange, new TerminalAction.TakeProfit()).status());
    }

    @Test
    void zeroTransfersReportNoUnusedArguments() {
        TerminalService.Outcome zeroDeposit = TerminalService.depositResult(0);
        assertEquals("nothing_to_deposit", zeroDeposit.status());
        assertEquals(List.of(), zeroDeposit.args());
        assertEquals(0, lang.get("emeraldstreet.status.nothing_to_deposit").getAsString().split("%s", -1).length - 1);

        TerminalService.Outcome zeroWithdraw = TerminalService.withdrawResult(0);
        assertEquals("nothing_to_withdraw", zeroWithdraw.status());
        assertEquals(List.of(), zeroWithdraw.args());
        assertEquals(0, lang.get("emeraldstreet.status.nothing_to_withdraw").getAsString().split("%s", -1).length - 1);
    }

    /**
     * A new player has no account until they agree to the account agreement. Being sent the Terminal's updates meanwhile opens none and
     * shows an empty one; agreeing opens it, under their name, and agreeing again changes nothing.
     */
    @Test
    void agreeingToTheAgreementIsWhatOpensAnAccount() {
        Exchange exchange = TestCompanies.exchange(3);
        UUID visitor = new UUID(31, 9);
        TerminalUpdate before = TerminalUpdates.update(exchange, visitor, TerminalUpdate.Opens.TERMINAL, 0, TerminalUpdate.Answer.REFRESH);
        assertFalse(exchange.hasAccount(visitor), "looking at the agreement opens no account");
        assertFalse(before.desk().signed());
        assertEquals(0, before.balance());
        assertFalse(before.quotes().isEmpty(), "the market is drawn behind it all the same");

        TerminalService.Outcome agreed = TerminalService.sign(exchange, visitor, "Visitor");
        assertEquals("signed", agreed.status());
        assertTrue(lang.has("emeraldstreet.status.signed"));
        assertTrue(lang.has("emeraldstreet.status.agreement_first"), "what anything else asked before agreeing is answered");
        assertTrue(agreed.changed());
        assertTrue(exchange.hasAccount(visitor));
        assertEquals("Visitor", exchange.account(visitor).name());
        assertTrue(TerminalUpdates.update(exchange, visitor, TerminalUpdate.Opens.TERMINAL, 0, TerminalUpdate.Answer.REFRESH).desk().signed());

        exchange.deposit(visitor, 5);
        TerminalService.Outcome again = TerminalService.sign(exchange, visitor, "Someone Else");
        assertEquals("signed", again.status());
        assertFalse(again.changed(), "agreed to again, nothing changes");
        assertEquals("Visitor", exchange.account(visitor).name());
        assertEquals(5 * Money.CENTS_PER_EMERALD, exchange.account(visitor).balance());
        assertEquals(0, exchange.ledgerMismatch());
    }
}
