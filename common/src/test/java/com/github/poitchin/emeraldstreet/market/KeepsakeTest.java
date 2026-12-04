package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.endWeek;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.goPublic;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Certificates and trophies are decoration: one prints only a holding the player has, takes a sheet of paper only
 * when it prints, and changes no account and no ledger line. The founder's certificate and the trophy are owed once, kept through a save
 * while their player is away, and come with a notice.
 */
class KeepsakeTest {
    private static final UUID HOLDER = new UUID(31, 1);
    private static final UUID SHORTER = new UUID(31, 2);
    private static final UUID OWNER = new UUID(31, 3);

    private static String ticker(Exchange exchange) {
        return exchange.market().stocks().iterator().next().company().ticker();
    }

    /** A paper the test can count: it hands one over as long as it has any. */
    private static final class Paper implements java.util.function.BooleanSupplier {
        private int sheets;
        private final AtomicInteger asked = new AtomicInteger();

        Paper(int sheets) {
            this.sheets = sheets;
        }

        @Override
        public boolean getAsBoolean() {
            asked.incrementAndGet();
            if (sheets <= 0) {
                return false;
            }
            sheets--;
            return true;
        }
    }

    private static JsonElement saved(Exchange exchange, UUID id) {
        return Account.CODEC.encodeStart(JsonOps.INSTANCE, exchange.account(id)).getOrThrow();
    }

    private static List<Long> ledger(Exchange exchange) {
        return java.util.Arrays.stream(Ledger.Line.values()).map(line -> exchange.ledger().total(line)).toList();
    }

    @Test
    void withoutAHoldingNothingPrintsAndNoPaperIsTaken() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.deposit(HOLDER, 1_000);
        exchange.deposit(SHORTER, 1_000);
        String ticker = ticker(exchange);
        assertEquals(Exchange.Result.OK, exchange.sellShort(SHORTER, ticker, 5));

        Paper paper = new Paper(10);
        assertEquals(Keepsake.Printed.NOTHING_TO_PRINT, Keepsake.print(exchange, HOLDER, ticker, paper).status());
        assertEquals(Keepsake.Printed.NOTHING_TO_PRINT, Keepsake.print(exchange, SHORTER, ticker, paper).status(), "a short isn't a holding");
        assertEquals(Keepsake.Printed.NOTHING_TO_PRINT, Keepsake.print(exchange, new UUID(31, 99), ticker, paper).status(),
                "nor is an account that doesn't exist");
        assertEquals(Keepsake.Printed.UNKNOWN_COMPANY, Keepsake.print(exchange, HOLDER, "NOPE", paper).status());
        assertEquals(0, paper.asked.get(), "no paper is touched unless something will print");
        assertFalse(Keepsake.print(exchange, HOLDER, ticker, paper).printed());
    }

    @Test
    void withoutPaperNothingPrints() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.deposit(HOLDER, 1_000);
        String ticker = ticker(exchange);
        assertEquals(Exchange.Result.OK, exchange.buy(HOLDER, ticker, 4));
        Keepsake.Printed printed = Keepsake.print(exchange, HOLDER, ticker, new Paper(0));
        assertEquals(Keepsake.Printed.NO_PAPER, printed.status());
        assertNull(printed.certificate());
    }

    @Test
    void printingNamesTheHoldingAndChangesNoAccountOrLedger() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.deposit(HOLDER, 1_000);
        exchange.deposit(SHORTER, 1_000);
        exchange.account(HOLDER).setName("Alex");
        String ticker = ticker(exchange);
        assertEquals(Exchange.Result.OK, exchange.buy(HOLDER, ticker, 7));
        assertEquals(Exchange.Result.OK, exchange.sellShort(SHORTER, ticker, 3));
        JsonElement holderBefore = saved(exchange, HOLDER);
        JsonElement shorterBefore = saved(exchange, SHORTER);
        List<Long> ledgerBefore = ledger(exchange);
        long price = exchange.market().stock(ticker).midCents();

        Paper paper = new Paper(3);
        for (int i = 0; i < 3; i++) {
            Keepsake.Printed printed = Keepsake.print(exchange, HOLDER, ticker, paper);
            assertEquals(Keepsake.Printed.PRINTED, printed.status());
            Keepsake certificate = printed.certificate();
            assertNotNull(certificate);
            assertEquals(Keepsake.Kind.SHARES, certificate.kind());
            assertEquals(7, certificate.shares());
            assertEquals(ticker, certificate.ticker());
            assertEquals(exchange.market().stock(ticker).company().name(), certificate.company());
            assertEquals("Alex", certificate.holder());
            assertEquals(Edition.today(exchange), certificate.date());
        }
        assertEquals(0, paper.sheets, "each print takes exactly one sheet");
        assertEquals(Keepsake.Printed.NO_PAPER, Keepsake.print(exchange, HOLDER, ticker, paper).status());

        assertEquals(holderBefore, saved(exchange, HOLDER), "printing changes nothing in the holder's account");
        assertEquals(shorterBefore, saved(exchange, SHORTER), "nor anyone else's");
        assertEquals(ledgerBefore, ledger(exchange), "and moves no money");
        assertEquals(price, exchange.market().stock(ticker).midCents(), "nor the price");
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void aCertificateSurvivesTheCodecAsPrinted() {
        Keepsake printed = new Keepsake(Keepsake.Kind.FOUNDER, "Sam", "Gravel Bros", "ROCK", 500, 31);
        assertEquals(printed, Keepsake.CODEC.parse(JsonOps.INSTANCE, Keepsake.CODEC.encodeStart(JsonOps.INSTANCE, printed).getOrThrow())
                .getOrThrow());
    }

    @Test
    void aListingOwesItsFounderOneCertificateKeptThroughASave() {
        Exchange exchange = TestCompanies.exchange(9);
        exchange.deposit(OWNER, 5_000);
        exchange.account(OWNER).setName("Sam");
        assertEquals(Exchange.Result.OK, foundCompany(exchange, OWNER, BusinessType.byId("quarry").id(), "Gravel Bros"));
        for (long i = 0; i < Listing.MIN_DAYS * Market.STEPS_PER_DAY; i++) {
            exchange.step(EconomySimulation.open(exchange.market().currentStep()));
        }
        assertTrue(exchange.account(OWNER).keepsakesOwed().isEmpty());
        long balance = exchange.account(OWNER).balance();
        assertEquals(Exchange.Result.OK, goPublic(exchange, OWNER, "ROCK", 0));
        assertEquals(Exchange.Result.ALREADY_LISTED, goPublic(exchange, OWNER, "ROCK", 0));

        List<Keepsake> owed = exchange.account(OWNER).keepsakesOwed();
        assertEquals(1, owed.size(), "once, as the company lists");
        Keepsake certificate = owed.getFirst();
        assertEquals(Keepsake.Kind.FOUNDER, certificate.kind());
        assertEquals("Sam", certificate.holder());
        assertEquals("Gravel Bros", certificate.company());
        assertEquals("ROCK", certificate.ticker());
        assertEquals(exchange.company(OWNER).orElseThrow().listing().orElseThrow().founderShares(), certificate.shares());
        assertEquals(Edition.today(exchange), certificate.date());
        assertEquals(balance, exchange.account(OWNER).balance() + Exchange.listingFee(exchange.company(OWNER).orElseThrow()),
                "the certificate costs nothing beyond the listing fee");
        Account reloaded = Account.CODEC.parse(JsonOps.INSTANCE, saved(exchange, OWNER)).getOrThrow();
        assertTrue(exchange.account(OWNER).takeNotices().stream()
                .anyMatch(notice -> notice.key().equals("keepsake_founder") && notice.args().equals(List.of("Gravel Bros"))), "a notice says so");
        assertEquals(owed, reloaded.keepsakesOwed(), "a founder who's away still gets it later");
        assertEquals(owed, reloaded.takeKeepsakes());
        assertTrue(reloaded.keepsakesOwed().isEmpty(), "and only once");
    }

    @Test
    void theWeeksWinnerCanClaimOnlyTheirLatestUnclaimedTrophy() {
        Exchange exchange = TestCompanies.exchange(5);
        exchange.deposit(HOLDER, 1_000);
        exchange.deposit(SHORTER, 1_000);
        exchange.account(HOLDER).setName("Alex");
        exchange.account(SHORTER).setName("Robin");
        String ticker = ticker(exchange);
        endWeek(exchange);
        assertTrue(exchange.account(HOLDER).unclaimedTrophy().isEmpty(), "nobody made money in the first week");
        assertTrue(exchange.account(HOLDER).keepsakesOwed().isEmpty(), "trophies aren't auto-delivered");
        assertEquals(Exchange.Result.OK, exchange.buy(HOLDER, ticker, 8));
        // Fair value too, as ExchangeTest does, or the price would drift back down during the week.
        exchange.market().stock(ticker).logPrice += 1;
        exchange.market().stock(ticker).logFair += 1;
        endWeek(exchange);
        assertEquals("Alex", exchange.weekWinner().name());
        Keepsake weekTwo = new Keepsake(Keepsake.Kind.TROPHY, "Alex", "", "", 0, 2);
        assertEquals(weekTwo, exchange.account(HOLDER).unclaimedTrophy().orElseThrow(), "the second week's trophy waits to be claimed");
        assertTrue(exchange.account(HOLDER).keepsakesOwed().isEmpty(), "never shoved into inventory automatically");
        assertTrue(exchange.account(SHORTER).unclaimedTrophy().isEmpty());
        assertTrue(exchange.account(HOLDER).takeNotices().stream()
                .anyMatch(notice -> notice.key().equals("keepsake_trophy") && notice.args().equals(List.of("2"))), "a notice says it's ready");

        // Winning again without claiming replaces the older trophy instead of piling up a backlog.
        exchange.market().stock(ticker).logPrice += 1;
        exchange.market().stock(ticker).logFair += 1;
        endWeek(exchange);
        Keepsake weekThree = new Keepsake(Keepsake.Kind.TROPHY, "Alex", "", "", 0, 3);
        assertEquals(weekThree, exchange.account(HOLDER).unclaimedTrophy().orElseThrow(), "only the latest unclaimed trophy is kept");

        // Survives save/load and can be claimed exactly once without changing balances or the ledger.
        Account reloaded = Account.CODEC.parse(JsonOps.INSTANCE, saved(exchange, HOLDER)).getOrThrow();
        assertEquals(weekThree, reloaded.unclaimedTrophy().orElseThrow());
        List<Long> ledgerBefore = ledger(exchange);
        long balanceBefore = exchange.account(HOLDER).balance();
        assertEquals(weekThree, exchange.claimTrophy(HOLDER).orElseThrow());
        assertTrue(exchange.claimTrophy(HOLDER).isEmpty(), "claimed only once");
        assertTrue(exchange.account(HOLDER).unclaimedTrophy().isEmpty());
        assertEquals(balanceBefore, exchange.account(HOLDER).balance());
        assertEquals(ledgerBefore, ledger(exchange));
    }
}
