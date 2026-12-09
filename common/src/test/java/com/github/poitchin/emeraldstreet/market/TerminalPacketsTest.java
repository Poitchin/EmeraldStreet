package com.github.poitchin.emeraldstreet.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.emeraldstreet.network.TerminalActivity;
import com.github.poitchin.emeraldstreet.network.TerminalClosed;
import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import com.github.poitchin.emeraldstreet.network.TerminalGlance;
import com.github.poitchin.emeraldstreet.network.TerminalNotice;
import com.github.poitchin.emeraldstreet.network.TerminalRankings;
import com.github.poitchin.emeraldstreet.network.TerminalStatement;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import com.github.poitchin.emeraldstreet.server.TerminalService;
import com.github.poitchin.emeraldstreet.server.TerminalUpdates;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.EncoderException;
import net.minecraft.network.codec.StreamCodec;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Every packet a player in a busy world is sent survives being written and read back. A field too long for its codec doesn't fail until a
 * world has something that long in it: listing a Disruptive Startup, whose type is 18 characters, broke every update for everyone at a
 * Terminal, and nothing noticed, because the tests built packets by hand with short values. These build them from a world as the server
 * does: listed firms with book orders, margin and short positions, alerts, limit orders, loans, letters in Inboxes, and a listed startup.
 */
class TerminalPacketsTest {
    private static final UUID STARTUP_OWNER = new UUID(99, 1);
    private static final UUID VISITOR = new UUID(99, 2);
    private static Exchange exchange;
    private static List<UUID> viewers;

    @BeforeAll
    static void busyWorld() {
        PerformanceMeasure.World world = PerformanceMeasure.build(50, 11);
        exchange = world.exchange();
        BusinessType startup = BusinessType.byId("disruptive_startup");
        exchange.deposit(STARTUP_OWNER, startup.capitalCents() / Money.CENTS_PER_EMERALD * 2);
        // The longest a Minecraft name and a company name can be.
        exchange.account(STARTUP_OWNER).setName("HypeFounder12345");
        exchange.markSeen(STARTUP_OWNER);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, STARTUP_OWNER, startup.id(), "Hypothetical Ltd"));
        for (Person person : TestCompanies.applicants(exchange)) {
            if (exchange.company(STARTUP_OWNER).orElseThrow().staff().size() < startup.teamSize()) {
                exchange.hire(STARTUP_OWNER, person.id(), Staff.Role.WORKER);
            }
        }
        for (int day = 0; day < Listing.MIN_DAYS + 1; day++) {
            for (int hour = 0; hour < Market.STEPS_PER_DAY; hour++) {
                exchange.markSeen(STARTUP_OWNER);
                world.players().forEach(exchange::markSeen);
                exchange.step(EconomySimulation.open(exchange.market().currentStep()));
            }
            TestCompanies.grantRaises(exchange, STARTUP_OWNER);
        }
        // A startup can't list now, but one listed before then still trades.
        assertEquals(Exchange.Result.STARTUP_CANT_LIST, exchange.goPublic(STARTUP_OWNER, "HYPE", 0, 20, 50));
        assertEquals(Exchange.Result.OK, exchange.listings.goPublic(STARTUP_OWNER, "HYPE", 0, 20, 50, true));
        exchange.placeBookOrder(world.players().get(5), "HYPE", true, 3, 1);
        TestCompanies.days(exchange, 2);
        viewers = new ArrayList<>(world.players());
        viewers.add(STARTUP_OWNER);
        viewers.add(VISITOR);
    }

    @Test
    void everyViewersUpdateRoundTrips() {
        long clock = exchange.market().currentStep() * TerminalService.TICKS_PER_STEP;
        boolean sawListedStartup = false;
        boolean sawOwnBookOrder = false;
        for (UUID viewer : viewers) {
            TerminalUpdate update = TerminalUpdates.update(exchange, viewer, TerminalUpdate.Opens.GILDED_TERMINAL, clock,
                    new TerminalUpdate.Answer("book_bid_placed", List.of("3", "HYPE", "0.01E"), true));
            roundTrips(TerminalUpdate.STREAM_CODEC, update, viewer.toString());
            for (TerminalUpdate.Quote quote : update.quotes()) {
                sawListedStartup |= quote.ticker().equals("HYPE") && quote.listed().prospectus().businessType().equals("disruptive_startup");
                sawOwnBookOrder |= !quote.listed().book().mine().isEmpty();
            }
        }
        assertTrue(sawListedStartup, "the startup is listed");
        assertTrue(sawOwnBookOrder, "someone has an order resting on a book");
    }

    /** A broadcast builds the parts everyone sees alike once: each viewer must still be sent exactly what they'd be sent on their own. */
    @Test
    void aBroadcastSendsEachViewerWhatTheyWouldBeSentAlone() {
        long clock = exchange.market().currentStep() * TerminalService.TICKS_PER_STEP;
        TerminalUpdates.Shared shared = TerminalUpdates.shared(exchange);
        for (UUID viewer : viewers) {
            assertEquals(TerminalUpdates.update(exchange, viewer, TerminalUpdate.Opens.NOTHING, clock, TerminalUpdate.Answer.QUIET),
                    TerminalUpdates.update(exchange, viewer, shared, TerminalUpdate.Opens.NOTHING, clock, TerminalUpdate.Answer.QUIET),
                    viewer.toString());
        }
    }

    @Test
    void everyOwnersCompanyRoundTrips() {
        assertFalse(exchange.companies().isEmpty());
        for (Map.Entry<UUID, PlayerCompany> entry : exchange.companies().entrySet()) {
            roundTrips(TerminalCompany.STREAM_CODEC, TerminalCompany.of(exchange, entry.getValue(), entry.getKey()), entry.getValue().name());
        }
        roundTrips(TerminalCompany.STREAM_CODEC, TerminalCompany.NONE, "none");
        roundTrips(TerminalCompany.STREAM_CODEC, TerminalCompany.NONE_DISABLED, "disabled");
    }

    /** Every letter anyone was written in this world, sent as the toast it arrives as. */
    @Test
    void everyNoticeRoundTrips() {
        int notices = 0;
        for (UUID viewer : viewers) {
            // Taken as the server takes them when the player is next at hand, which files them in the Inbox.
            exchange.account(viewer).takeNotices(exchange.market().currentStep());
            for (Notice notice : exchange.account(viewer).inbox()) {
                roundTrips(TerminalNotice.STREAM_CODEC, new TerminalNotice(notice.key(), notice.args(), notice.urgent()), notice.key());
                notices++;
            }
        }
        assertTrue(notices > 0, "nobody was written to");
    }

    @Test
    void theStatementActivityGlanceAndClosedRoundTrip() {
        TerminalStatement statement = exchange.ledger().latest().map(TerminalStatement::of).orElseThrow();
        roundTrips(TerminalStatement.STREAM_CODEC, statement, "statement");
        roundTrips(TerminalStatement.STREAM_CODEC, TerminalStatement.NONE, "no statement");
        for (UUID viewer : viewers) {
            roundTrips(TerminalActivity.STREAM_CODEC, new TerminalActivity(exchange.account(viewer).activity().reversed().stream()
                    .map(TerminalActivity.Entry::of).toList()), viewer.toString());
        }
        roundTrips(TerminalGlance.STREAM_CODEC, TerminalGlance.of(exchange, true), "glance");
        roundTrips(TerminalClosed.STREAM_CODEC, new TerminalClosed(), "closed");
    }

    @Test
    void quotesCapMatchesWireLimitAndRankingsAndStatementListsAreBounded() {
        assertEquals(Listing.MAX_QUOTES, TerminalUpdate.MAX_QUOTES);

        List<TerminalRankings.Row> validRows = List.of(new TerminalRankings.Row("Alice", 100L, true));
        TerminalRankings validRankings = new TerminalRankings(List.of(new TerminalRankings.Board("richest", validRows, 1, 100L)), "Alice", 50L, 3L);
        roundTrips(TerminalRankings.STREAM_CODEC, validRankings, "rankings");

        List<TerminalRankings.Row> tooManyRows = new ArrayList<>();
        for (int i = 0; i < 33; i++) {
            tooManyRows.add(new TerminalRankings.Row("P" + i, i, false));
        }
        TerminalRankings overRows = new TerminalRankings(List.of(new TerminalRankings.Board("richest", tooManyRows, 0, 0)), "", 0, 0);
        assertThrows(EncoderException.class, () -> TerminalRankings.STREAM_CODEC.encode(Unpooled.buffer(), overRows));

        List<TerminalRankings.Board> tooManyBoards = new ArrayList<>();
        for (int i = 0; i < 17; i++) {
            tooManyBoards.add(new TerminalRankings.Board("b" + i, List.of(), 0, 0));
        }
        TerminalRankings overBoards = new TerminalRankings(tooManyBoards, "", 0, 0);
        assertThrows(EncoderException.class, () -> TerminalRankings.STREAM_CODEC.encode(Unpooled.buffer(), overBoards));

        List<Long> tooManyLines = new ArrayList<>(java.util.Collections.nCopies(65, 1L));
        TerminalStatement overLines = new TerminalStatement(1L, tooManyLines, true, 0, 0, 0, 0, 0, "");
        assertThrows(EncoderException.class, () -> TerminalStatement.STREAM_CODEC.encode(Unpooled.buffer(), overLines));
    }

    private static <T> void roundTrips(StreamCodec<ByteBuf, T> codec, T value, String what) {
        ByteBuf buffer = Unpooled.buffer();
        codec.encode(buffer, value);
        assertEquals(value, codec.decode(buffer), what);
        assertEquals(0, buffer.readableBytes(), what);
    }
}
