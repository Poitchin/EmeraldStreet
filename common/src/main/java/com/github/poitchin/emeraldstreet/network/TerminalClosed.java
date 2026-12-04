package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Tells a client its terminal is gone: the player walked away, or someone broke the block. */
public record TerminalClosed() implements CustomPacketPayload {
    public static final Type<TerminalClosed> TYPE = new Type<>(Constants.id("terminal_closed"));
    public static final StreamCodec<ByteBuf, TerminalClosed> STREAM_CODEC = StreamCodec.unit(new TerminalClosed());

    @Override
    public Type<TerminalClosed> type() {
        return TYPE;
    }
}
