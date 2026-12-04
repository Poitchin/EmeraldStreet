package com.github.poitchin.emeraldstreet.market;

import com.github.poitchin.emeraldstreet.network.TerminalActivity;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActivityTest {
    private static final UUID OWNER = new UUID(1, 1);
    private static final UUID FRIEND = new UUID(2, 2);

    private static Exchange exchange() {
        return TestCompanies.exchange(42L);
    }

    @Test
    void cashMovementsAreRecordedAndCardSwipesCoalesceByDay() {
        Exchange exchange = exchange();
        exchange.deposit(OWNER, 200);
        exchange.withdraw(OWNER, 20);
        assertEquals(Exchange.Result.OK, exchange.buy(OWNER, "CROP", 2));
        assertEquals(Exchange.Result.OK, exchange.sell(OWNER, "CROP", 1));
        assertEquals(Exchange.Result.OK, exchange.orderCard(OWNER));
        exchange.account(OWNER).takeCard();
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, OWNER, "Owner", 3));
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, OWNER, "Owner", 4));
        assertEquals(Exchange.Result.OK, exchange.payByCard(OWNER, 1, FRIEND, "Friend", 5));

        List<Account.Entry> log = exchange.account(OWNER).activity();
        assertEquals(7, log.size());
        assertEquals("deposit", log.get(0).kind());
        assertEquals(20_000, log.get(0).cents());
        assertEquals("withdraw", log.get(1).kind());
        assertEquals(-2_000, log.get(1).cents());
        assertEquals("buy", log.get(2).kind());
        assertEquals(List.of("2", "CROP"), log.get(2).args());
        assertTrue(log.get(2).cents() < 0);
        assertEquals("sell", log.get(3).kind());
        assertTrue(log.get(3).cents() > 0);
        assertEquals("card_fee", log.get(4).kind());
        assertEquals(-Brokerage.CARD_FEE_CENTS, log.get(4).cents());
        assertEquals("card", log.get(5).kind());
        assertEquals(-700, log.get(5).cents(), "repeated own card swipes on the same day coalesce");
        assertEquals("card_other", log.get(6).kind());
        assertEquals(List.of("Friend"), log.get(6).args());
        assertEquals(-500, log.get(6).cents());
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void refusedBorrowedOrderLeavesNoActivityAndCapIsBounded() {
        Exchange exchange = exchange();
        exchange.deposit(OWNER, 10);
        int before = exchange.account(OWNER).activity().size();
        assertEquals(Exchange.Result.MARGIN_REQUIRED, exchange.marginBuy(OWNER, "DEEP", 100));
        assertEquals(before, exchange.account(OWNER).activity().size(), "rolled-back trade leaves no phantom entry");

        for (int i = 0; i < Account.MAX_ACTIVITY + 10; i++) {
            exchange.deposit(OWNER, 1);
        }
        assertEquals(Account.MAX_ACTIVITY, exchange.account(OWNER).activity().size());
        assertEquals(0, exchange.ledgerMismatch());
    }

    @Test
    void activityRoundTripsThroughAccountCodecAndPacketCodec() {
        Exchange exchange = exchange();
        exchange.deposit(OWNER, 50);
        exchange.buy(OWNER, "CROP", 1);

        Account saved = Account.CODEC.parse(JsonOps.INSTANCE,
                Account.CODEC.encodeStart(JsonOps.INSTANCE, exchange.account(OWNER)).getOrThrow()).getOrThrow();
        assertEquals(exchange.account(OWNER).activity(), saved.activity());
        assertTrue(new Account().activity().isEmpty());

        TerminalActivity packet = new TerminalActivity(saved.activity().reversed().stream().map(TerminalActivity.Entry::of).toList());
        ByteBuf buf = Unpooled.buffer();
        TerminalActivity.STREAM_CODEC.encode(buf, packet);
        TerminalActivity decoded = TerminalActivity.STREAM_CODEC.decode(buf);
        assertEquals(packet, decoded);
        assertEquals(0, buf.readableBytes());
    }
}
