package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;
import java.util.UUID;

/**
 * Who of the players online is a paid-up member of the Emerald Club this week, so that every client can put the club's mark after their
 * names ({@code content/ClubMark}). The rankings already show every member's mark to anyone, so this says nothing new. Sent to everyone
 * when it changes, and to each player as they arrive.
 */
public record ClubMembers(List<UUID> members) implements CustomPacketPayload {
    public static final Type<ClubMembers> TYPE = new Type<>(Constants.id("club_members"));
    /** At most this many members are marked: more players than a server holds. */
    static final int MAX_MEMBERS = 1024;

    public static final StreamCodec<ByteBuf, ClubMembers> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_MEMBERS)), ClubMembers::members,
            ClubMembers::new);

    @Override
    public Type<ClubMembers> type() {
        return TYPE;
    }
}
