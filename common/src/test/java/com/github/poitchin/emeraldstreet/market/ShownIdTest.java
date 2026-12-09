package com.github.poitchin.emeraldstreet.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * A person's skill, greed, loyalty and temperament are drawn from their ID by code anyone can read, so a client that had the ID would have
 * them all. Clients are sent another ID in its place, which needs the market's seed to work out.
 */
class ShownIdTest {
    private static final UUID BOSS = new UUID(71, 1);
    private static final UUID RIVAL = new UUID(71, 2);
    private static final BusinessType QUARRY = BusinessType.byId("quarry");

    /** The boss's staff are on strike, and one has brought them the rival's offer: every way a packet names someone. */
    private static Exchange busy() throws ReflectiveOperationException {
        Exchange exchange = TestCompanies.exchange(17);
        exchange.step(true);
        for (UUID owner : List.of(BOSS, RIVAL)) {
            exchange.deposit(owner, 20_000);
            assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, owner, QUARRY.id(), owner.equals(BOSS) ? "Boss" : "Rival"));
            for (int i = 0; i < 2; i++) {
                assertEquals(Exchange.Result.OK, exchange.hire(owner, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER));
            }
        }
        PlayerCompany boss = exchange.company(BOSS).orElseThrow();
        Map<String, Long> demands = new HashMap<>();
        boss.staff().forEach(person -> demands.put(person.person().toString(), person.payCents() + 100));
        var strike = PlayerCompany.class.getDeclaredField("strike");
        strike.setAccessible(true);
        strike.set(boss, new Strike(exchange.today(), demands, Staff.NO_ANSWER, 0));
        exchange.company(RIVAL).orElseThrow().setOffer(new Offer(boss.staff().getFirst().person(), BOSS, Staff.Role.WORKER, 500,
                exchange.today(), exchange.today(), Offer.NO_ANSWER));
        return exchange;
    }

    private static TerminalCompany packet(Exchange exchange, UUID owner) {
        return TerminalCompany.of(exchange, exchange.company(owner).orElseThrow(), owner);
    }

    /** Looks through the bytes a client gets, written out or not, so it holds for any field added later. */
    @Test
    void noOnesOwnIdReachesAClient() throws ReflectiveOperationException {
        Exchange exchange = busy();
        TerminalCompany boss = packet(exchange, BOSS);
        assertFalse(boss.staff().isEmpty() || boss.candidates().isEmpty() || boss.rivalry().rivals().isEmpty()
                || boss.rivalry().incoming().isEmpty() || !boss.picket().exists(), "everything that names someone is in it");
        assertTrue(packet(exchange, RIVAL).rivalry().outgoing().exists());
        for (UUID owner : List.of(BOSS, RIVAL)) {
            ByteBuf buffer = Unpooled.buffer();
            TerminalCompany.STREAM_CODEC.encode(buffer, packet(exchange, owner));
            byte[] bytes = new byte[buffer.readableBytes()];
            buffer.readBytes(bytes);
            String sent = new String(bytes, StandardCharsets.ISO_8859_1);
            for (Person person : exchange.pool().people()) {
                UUID id = person.id();
                assertFalse(sent.contains(id.toString()), person.name());
                byte[] raw = Unpooled.buffer(16).writeLong(id.getMostSignificantBits()).writeLong(id.getLeastSignificantBits()).array();
                assertFalse(sent.contains(new String(raw, StandardCharsets.ISO_8859_1)), person.name());
            }
        }
    }

    /** The Firm app matches people between lists by ID: a striker or someone with an offer to the row they're on. */
    @Test
    void aPersonIsShownByTheSameIdEverywhere() throws ReflectiveOperationException {
        Exchange exchange = busy();
        TerminalCompany boss = packet(exchange, BOSS);
        for (TerminalCompany.PersonView person : boss.staff()) {
            assertTrue(boss.picket().demand(person.id()) == person.pay() + 100, person.name());
        }
        String courted = exchange.shownId(exchange.company(BOSS).orElseThrow().staff().getFirst().person()).toString();
        assertTrue(boss.rivalry().incomingFor(courted).exists());
        TerminalCompany.Rivalry rival = packet(exchange, RIVAL).rivalry();
        assertTrue(rival.rivals().stream().anyMatch(row -> row.person().id().equals(rival.outgoing().trader())));
    }

    @Test
    void everyoneIsFoundByTheIdTheyAreShownByAndKeepsItAfterARestart() throws ReflectiveOperationException {
        Exchange exchange = busy();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE,
                Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow()).getOrThrow());
        for (Person person : exchange.pool().people()) {
            UUID shown = exchange.shownId(person.id());
            assertEquals(Optional.of(person.id()), exchange.personShownAs(shown));
            assertEquals(Optional.of(person.id()), loaded.personShownAs(shown), "after a restart");
            assertEquals(Optional.empty(), exchange.personShownAs(person.id()), "their own ID names nobody");
            assertNotEquals(shown, TestCompanies.exchange(18).shownId(person.id()), "it takes the seed to work out");
        }
    }

    @Test
    void legacyEmployedTraderUsesStandInIdAndResolves() {
        Exchange exchange = TestCompanies.exchange(17);
        exchange.setTraders(true, true);
        exchange.step(true);
        Trader trader = exchange.traders().getFirst();
        assertFalse(exchange.pool().contains(trader.id()), "traders live outside the hiring pool");
        exchange.deposit(BOSS, 20_000);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, BOSS, QUARRY.id(), "Boss"));
        PlayerCompany boss = exchange.company(BOSS).orElseThrow();
        boss.hire(Staff.applicant(trader.person(), QUARRY, Staff.Role.WORKER));

        UUID shown = exchange.shownId(trader.id());
        assertEquals(Optional.of(trader.id()), exchange.personShownAs(shown));
        assertEquals(Optional.empty(), exchange.personShownAs(trader.id()));

        TerminalCompany packet = packet(exchange, BOSS);
        assertEquals(List.of(shown.toString()), packet.staff().stream().map(TerminalCompany.PersonView::id).toList());
        ByteBuf buffer = Unpooled.buffer();
        TerminalCompany.STREAM_CODEC.encode(buffer, packet);
        byte[] bytes = new byte[buffer.readableBytes()];
        buffer.readBytes(bytes);
        String sent = new String(bytes, StandardCharsets.ISO_8859_1);
        assertFalse(sent.contains(trader.id().toString()));
        byte[] raw = Unpooled.buffer(16).writeLong(trader.id().getMostSignificantBits()).writeLong(trader.id().getLeastSignificantBits()).array();
        assertFalse(sent.contains(new String(raw, StandardCharsets.ISO_8859_1)));
    }

    @Test
    void malformedStrikeKeysAreSkippedWithoutThrowing() throws ReflectiveOperationException {
        Exchange exchange = busy();
        PlayerCompany boss = exchange.company(BOSS).orElseThrow();
        Staff striker = boss.staff().getFirst();
        long demand = striker.payCents() + 150;
        Map<String, Long> demands = new HashMap<>();
        demands.put(striker.person().toString(), demand);
        demands.put("not-a-uuid", 999L);
        var strike = PlayerCompany.class.getDeclaredField("strike");
        strike.setAccessible(true);
        strike.set(boss, new Strike(exchange.today(), demands, Staff.NO_ANSWER, 0));

        TerminalCompany packet = packet(exchange, BOSS);
        TerminalCompany.STREAM_CODEC.encode(Unpooled.buffer(), packet);
        String shown = exchange.shownId(striker.person()).toString();
        assertEquals(List.of(shown), packet.picket().strikers());
        assertEquals(demand, packet.picket().demand(shown));
    }
}
