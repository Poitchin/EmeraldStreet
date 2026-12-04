package com.github.poitchin.emeraldstreet.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;

/** Every packet the mod sends, for each loader to register. The client's handlers are in {@code client/TerminalClient}. */
public final class Payloads {
    /** A packet's type and how it's written. Vanilla's {@code TypeAndCodec} wants a {@code FriendlyByteBuf}; ours need only bytes. */
    public record Payload<T extends CustomPacketPayload>(CustomPacketPayload.Type<T> type, StreamCodec<ByteBuf, T> codec) {
    }

    /** The one packet a client sends. */
    public static final Payload<TerminalAction> SERVERBOUND =
            new Payload<>(TerminalAction.TYPE, TerminalAction.STREAM_CODEC);

    /** What the server sends. */
    public static final List<Payload<?>> CLIENTBOUND = List.of(
            new Payload<>(TerminalUpdate.TYPE, TerminalUpdate.STREAM_CODEC),
            new Payload<>(TerminalClosed.TYPE, TerminalClosed.STREAM_CODEC),
            new Payload<>(TerminalNotice.TYPE, TerminalNotice.STREAM_CODEC),
            new Payload<>(TerminalRankings.TYPE, TerminalRankings.STREAM_CODEC),
            new Payload<>(TerminalStatement.TYPE, TerminalStatement.STREAM_CODEC),
            new Payload<>(TerminalActivity.TYPE, TerminalActivity.STREAM_CODEC),
            new Payload<>(TerminalCompany.TYPE, TerminalCompany.STREAM_CODEC),
            new Payload<>(TerminalGlance.TYPE, TerminalGlance.STREAM_CODEC),
            new Payload<>(ClubMembers.TYPE, ClubMembers.STREAM_CODEC),
            new Payload<>(MerchantShop.TYPE, MerchantShop.STREAM_CODEC));

    private Payloads() {
    }
}
