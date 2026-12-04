package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Account;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;

/**
 * This player's recent cash movements, newest first, sent on demand when they open the Bank's Activity view.
 */
public record TerminalActivity(List<Entry> entries) implements CustomPacketPayload {
    public static final TerminalActivity NONE = new TerminalActivity(List.of());

    public record Entry(long day, String kind, List<String> args, long cents) {
        static final StreamCodec<ByteBuf, Entry> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, Entry::day,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Entry::kind,
                ByteBufCodecs.stringUtf8(TextLimits.MESSAGE).apply(ByteBufCodecs.list(4)), Entry::args,
                ByteBufCodecs.VAR_LONG, Entry::cents,
                Entry::new);

        public static Entry of(Account.Entry entry) {
            return new Entry(entry.day(), entry.kind(), entry.args(), entry.cents());
        }
    }

    public static final Type<TerminalActivity> TYPE = new Type<>(Constants.id("terminal_activity"));
    public static final StreamCodec<ByteBuf, TerminalActivity> STREAM_CODEC = StreamCodec.composite(
            Entry.STREAM_CODEC.apply(ByteBufCodecs.list(64)), TerminalActivity::entries,
            TerminalActivity::new);

    @Override
    public Type<TerminalActivity> type() {
        return TYPE;
    }
}
