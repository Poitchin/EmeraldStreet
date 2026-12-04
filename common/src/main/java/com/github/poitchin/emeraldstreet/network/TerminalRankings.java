package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;

/**
 * The Terminal's Rankings tab. It's only sent to those looking at it, because working it out means valuing every account.
 *
 * @param winnerProfit        the last full week's winner's profit, or 0 if nobody made any
 * @param claimableTrophyWeek the week number of this player's latest unclaimed Trader of the Week trophy, or 0 if none
 */
public record TerminalRankings(List<Board> boards, String winner, long winnerProfit, long claimableTrophyWeek) implements CustomPacketPayload {
    /**
     * @param name empty for an account that hasn't used a Terminal since names were recorded
     * @param club whether their Emerald Club membership is paid this week, which puts a small emerald by their name
     */
    public record Row(String name, long amount, boolean club) {
        static final StreamCodec<ByteBuf, Row> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Row::name,
                ByteBufCodecs.VAR_LONG, Row::amount,
                ByteBufCodecs.BOOL, Row::club,
                Row::new);
    }

    /** @param yourRank starting at 1, or 0 if this player isn't on the board */
    public record Board(String id, List<Row> rows, int yourRank, long yourAmount) {
        static final StreamCodec<ByteBuf, Board> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(32), Board::id,
                Row.STREAM_CODEC.apply(ByteBufCodecs.list(32)), Board::rows,
                ByteBufCodecs.VAR_INT, Board::yourRank,
                ByteBufCodecs.VAR_LONG, Board::yourAmount,
                Board::new);
    }

    public static final Type<TerminalRankings> TYPE = new Type<>(Constants.id("terminal_rankings"));
    public static final StreamCodec<ByteBuf, TerminalRankings> STREAM_CODEC = StreamCodec.composite(
            Board.STREAM_CODEC.apply(ByteBufCodecs.list(16)), TerminalRankings::boards,
            ByteBufCodecs.stringUtf8(TextLimits.LINE), TerminalRankings::winner,
            ByteBufCodecs.VAR_LONG, TerminalRankings::winnerProfit,
            ByteBufCodecs.VAR_LONG, TerminalRankings::claimableTrophyWeek,
            TerminalRankings::new);

    @Override
    public Type<TerminalRankings> type() {
        return TYPE;
    }
}
