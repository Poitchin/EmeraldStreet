package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Market;
import com.github.poitchin.emeraldstreet.market.News;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.ArrayList;
import java.util.List;

/**
 * The market at a glance, for the blocks that show it in the world: the ticker tape, the Terminal's face. It's sent to every player once
 * a market hour, when the market opens or closes, and on login, and the client keeps the latest for the renderers.
 *
 * <p>Everything in it is already on every player's Market and News apps: each quote's price and the price a day before, whether the
 * market is open, a line of the whole market's day made from those same hourly prices, and the latest headline as an ID and arguments,
 * translated by the client. Never fair value, held activity or a tuning figure. {@code TerminalGlanceTest} names every field, so adding
 * one means saying why it's public.
 *
 * @param line  the average of every stock's change since a day ago, in hundredths of a percent, hour by hour, oldest first and ending now
 * @param latest the newest headline, or {@link Latest#NONE}
 */
public record TerminalGlance(boolean open, List<Tick> ticks, List<Integer> line, Latest latest) implements CustomPacketPayload {
    public static final Type<TerminalGlance> TYPE = new Type<>(Constants.id("terminal_glance"));
    /** At most this many quotes. A server with more companies than this shows the first, in listing order. */
    static final int MAX_TICKS = 64;
    /** The market line covers a day, plus the hour it starts from. */
    static final int LINE_POINTS = Market.STEPS_PER_DAY + 1;

    public static final StreamCodec<ByteBuf, TerminalGlance> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, TerminalGlance::open,
            Tick.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_TICKS)), TerminalGlance::ticks,
            ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(LINE_POINTS)), TerminalGlance::line,
            Latest.STREAM_CODEC, TerminalGlance::latest,
            TerminalGlance::new);

    /** One stock: its ticker, its price now and its price a day ago, as the Market app shows them. */
    public record Tick(String ticker, long cents, long dayAgoCents) {
        static final StreamCodec<ByteBuf, Tick> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Tick::ticker,
                ByteBufCodecs.VAR_LONG, Tick::cents,
                ByteBufCodecs.VAR_LONG, Tick::dayAgoCents,
                Tick::new);

        /** -1, 0 or 1: which way the price went over the day. */
        public int direction() {
            return Long.signum(cents - dayAgoCents);
        }
    }

    /** A headline as the News app has it: {@code emeraldstreet.news.<id>} with its arguments. An empty ID is no headline yet. */
    public record Latest(String id, int direction, List<String> args, int wording) {
        public static final Latest NONE = new Latest("", 0, List.of(), 0);
        static final StreamCodec<ByteBuf, Latest> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Latest::id,
                ByteBufCodecs.VAR_INT, Latest::direction,
                ByteBufCodecs.stringUtf8(TextLimits.MESSAGE).apply(ByteBufCodecs.list(8)), Latest::args,
                ByteBufCodecs.VAR_INT, Latest::wording,
                Latest::new);

        public Latest(String id, int direction, List<String> args) {
            this(id, direction, args, 0);
        }

        public boolean isNone() {
            return id.isEmpty();
        }
    }

    /** The glance at the exchange as it is now. {@code open} is the server's clock, as the Terminal's own updates read it. */
    public static TerminalGlance of(Exchange exchange, boolean open) {
        Market market = exchange.market();
        List<Tick> ticks = new ArrayList<>();
        List<List<Long>> histories = new ArrayList<>();
        for (Market.Stock stock : market.stocks()) {
            if (ticks.size() == MAX_TICKS) {
                break;
            }
            long now = stock.midCents();
            ticks.add(new Tick(stock.company().ticker(), now, priceHoursAgo(stock.history(), now, Market.STEPS_PER_DAY)));
            histories.add(stock.history());
        }
        List<Integer> line = new ArrayList<>();
        for (int hoursAgo = LINE_POINTS - 1; hoursAgo >= 0; hoursAgo--) {
            double sum = 0;
            for (int i = 0; i < ticks.size(); i++) {
                long start = ticks.get(i).dayAgoCents();
                long then = hoursAgo == 0 ? ticks.get(i).cents() : priceHoursAgo(histories.get(i), ticks.get(i).cents(), hoursAgo);
                sum += start <= 0 ? 0 : (then - start) / (double) start;
            }
            line.add(ticks.isEmpty() ? 0 : (int) Math.round(sum / ticks.size() * 10_000));
        }
        List<News> news = market.news();
        Latest latest = news.isEmpty() ? Latest.NONE : latest(news.getLast());
        return new TerminalGlance(open, List.copyOf(ticks), List.copyOf(line), latest);
    }

    private static Latest latest(News item) {
        List<String> args = item.args().size() > 8 ? item.args().subList(0, 8) : item.args();
        return new Latest(item.id(), item.direction(), List.copyOf(args), item.wording());
    }

    /** The price this many hours ago from the hourly history, or the oldest it has, as the Terminal's day change reads it. */
    static long priceHoursAgo(List<Long> history, long now, int hours) {
        if (history.isEmpty()) {
            return now;
        }
        return history.get(Math.max(0, history.size() - 1 - hours));
    }

    /** The market's day: up if the line ends above where it started a day ago. */
    public int direction() {
        return line.isEmpty() ? 0 : Integer.signum(line.getLast());
    }

    @Override
    public Type<TerminalGlance> type() {
        return TYPE;
    }
}
