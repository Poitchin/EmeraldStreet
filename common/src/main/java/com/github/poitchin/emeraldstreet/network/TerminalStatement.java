package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Ledger;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;

/**
 * The exchange's latest weekly statement, sent to those looking at it. It holds server-wide totals and never one player's.
 *
 * @param week  counting from 1, or 0 if there hasn't been a statement yet
 * @param lines every {@link Ledger.Line} in order
 */
public record TerminalStatement(long week, List<Long> lines, boolean valued, long cash, long positions, long debts, long promises,
                                long conjuredChange, String minister) implements CustomPacketPayload {
    public static final TerminalStatement NONE = new TerminalStatement(0, List.of(), false, 0, 0, 0, 0, 0, "");

    public static final Type<TerminalStatement> TYPE = new Type<>(Constants.id("terminal_statement"));
    public static final StreamCodec<ByteBuf, TerminalStatement> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, TerminalStatement::week,
            ByteBufCodecs.VAR_LONG.apply(ByteBufCodecs.list(64)), TerminalStatement::lines,
            ByteBufCodecs.BOOL, TerminalStatement::valued,
            ByteBufCodecs.VAR_LONG, TerminalStatement::cash,
            ByteBufCodecs.VAR_LONG, TerminalStatement::positions,
            ByteBufCodecs.VAR_LONG, TerminalStatement::debts,
            ByteBufCodecs.VAR_LONG, TerminalStatement::promises,
            ByteBufCodecs.VAR_LONG, TerminalStatement::conjuredChange,
            ByteBufCodecs.stringUtf8(TextLimits.LINE), TerminalStatement::minister,
            TerminalStatement::new);

    public static TerminalStatement of(Ledger.Statement statement) {
        return new TerminalStatement(statement.week(), statement.lines(), statement.valued(), statement.cash(), statement.positions(), statement.debts(),
                statement.promises(), statement.conjuredChange(), statement.minister());
    }

    /** The same rules for the figures as on the server, which is why it's rebuilt instead of sending the sums too. */
    public Ledger.Statement statement() {
        return new Ledger.Statement(week, lines, valued, cash, positions, debts, promises, conjuredChange, minister);
    }

    @Override
    public Type<TerminalStatement> type() {
        return TYPE;
    }
}
