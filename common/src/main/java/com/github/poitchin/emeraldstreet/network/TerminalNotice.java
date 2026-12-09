package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;

/**
 * Something that happened to this player, as it happens, which the client shows on its Terminal, now or when it's next opened. Its text is
 * {@code emeraldstreet.notice.<key>}, and an urgent one, which wants an answer or action soon, also plays a sound if it's open. It's already in the
 * player's Inbox, so a client that misses it loses nothing.
 */
public record TerminalNotice(String key, List<String> args, boolean urgent) implements CustomPacketPayload {
    public static final Type<TerminalNotice> TYPE = new Type<>(Constants.id("terminal_notice"));
    public static final StreamCodec<ByteBuf, TerminalNotice> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(TextLimits.LINE), TerminalNotice::key,
            ByteBufCodecs.stringUtf8(256).apply(ByteBufCodecs.list(8)), TerminalNotice::args,
            ByteBufCodecs.BOOL, TerminalNotice::urgent,
            TerminalNotice::new);

    @Override
    public Type<TerminalNotice> type() {
        return TYPE;
    }
}
