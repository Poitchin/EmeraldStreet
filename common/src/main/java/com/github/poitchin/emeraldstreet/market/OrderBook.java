package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Player-to-player limit order book for listed player companies. Bids escrow cash in {@link Ledger.Line#IN_ORDER_BOOK}; asks lock
 * shares inside the seller's {@link Account} (or excess founder shares on the {@link Listing}) so sellers keep receiving dividends
 * while their asks rest. Matched by price-time priority at the resting order's price.
 */
public final class OrderBook {
    /** Most resting orders one player may have open across all listed stocks at once. */
    public static final int MAX_ORDERS_PER_PLAYER = Exchange.MAX_ORDERS;

    /**
     * One resting limit bid or ask.
     *
     * @param id            unique order ID, also giving time priority (lower is earlier)
     * @param ticker        the listed player company's ticker
     * @param player        the account that placed the order
     * @param buy           true for a bid, false for an ask
     * @param shares        shares still resting
     * @param priceCents    limit price per share, in cents
     * @param escrowedCents cash locked in {@link Ledger.Line#IN_ORDER_BOOK} for a bid, or 0 for an ask
     * @param founder       true if this ask sells the founder's excess {@link Listing#founderShares()} above the 50% floor
     */
    public record Entry(long id, String ticker, UUID player, boolean buy, long shares, long priceCents, long escrowedCents, boolean founder) {
        public static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.LONG.fieldOf("id").forGetter(Entry::id),
                Codec.STRING.fieldOf("ticker").forGetter(Entry::ticker),
                SavedCodecs.UUID.fieldOf("player").forGetter(Entry::player),
                Codec.BOOL.fieldOf("buy").forGetter(Entry::buy),
                Codec.LONG.fieldOf("shares").forGetter(Entry::shares),
                Codec.LONG.fieldOf("price").forGetter(Entry::priceCents),
                Codec.LONG.optionalFieldOf("escrow", 0L).forGetter(Entry::escrowedCents),
                Codec.BOOL.optionalFieldOf("founder", false).forGetter(Entry::founder)
        ).apply(i, Entry::new));

        Entry withRemaining(long remainingShares, long remainingEscrow) {
            return new Entry(id, ticker, player, buy, remainingShares, priceCents, remainingEscrow, founder);
        }
    }

    /** Aggregated depth at one price level, for UI display. */
    public record Level(long priceCents, long shares) {
    }

    public static final Codec<OrderBook> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.optionalFieldOf("next_id", 1L).forGetter(book -> book.nextId),
            SavedCodecs.droppingBad(Entry.CODEC).optionalFieldOf("entries", List.of()).forGetter(book -> List.copyOf(book.entries))
    ).apply(i, OrderBook::new));

    private static final Comparator<Entry> BID_ORDER = Comparator.comparingLong(Entry::priceCents).reversed().thenComparingLong(Entry::id);
    private static final Comparator<Entry> ASK_ORDER = Comparator.comparingLong(Entry::priceCents).thenComparingLong(Entry::id);

    private long nextId;
    private final List<Entry> entries;

    public OrderBook() {
        this(1, List.of());
    }

    private OrderBook(long nextId, List<Entry> entries) {
        this.nextId = Math.max(1, nextId);
        this.entries = new ArrayList<>(entries);
    }

    /**
     * Cash escrowed for a bid of {@code shares} at {@code priceCents}: gross plus enough fee escrow to cover the 1% brokerage fee
     * even across partial fills. Unused escrow is refunded on fill or cancel.
     */
    public static long bidEscrow(long shares, long priceCents) {
        long gross = Math.multiplyExact(shares, priceCents);
        long fee = Math.max(shares, (long) Math.ceil(gross * Pricing.FEE));
        return Math.addExact(gross, fee);
    }

    long nextId() {
        return nextId++;
    }

    void add(Entry entry) {
        entries.add(entry);
    }

    void replace(Entry oldEntry, Entry updated) {
        int idx = entries.indexOf(oldEntry);
        if (idx >= 0) {
            entries.set(idx, updated);
        }
    }

    boolean remove(Entry entry) {
        return entries.remove(entry);
    }

    Entry find(UUID player, long id) {
        for (Entry entry : entries) {
            if (entry.id() == id && entry.player().equals(player)) {
                return entry;
            }
        }
        return null;
    }

    /** Every resting bid for {@code ticker}, highest price then earliest first. */
    public List<Entry> bids(String ticker) {
        return entries.stream().filter(e -> e.buy() && e.ticker().equals(ticker)).sorted(BID_ORDER).toList();
    }

    /** Every resting ask for {@code ticker}, lowest price then earliest first. */
    public List<Entry> asks(String ticker) {
        return entries.stream().filter(e -> !e.buy() && e.ticker().equals(ticker)).sorted(ASK_ORDER).toList();
    }

    /** Resting orders placed by {@code player} in {@code ticker}, oldest first. */
    public List<Entry> playerOrders(UUID player, String ticker) {
        return entries.stream().filter(e -> e.player().equals(player) && e.ticker().equals(ticker))
                .sorted(Comparator.comparingLong(Entry::id)).toList();
    }

    /** Every resting bid placed by {@code player} across all tickers, oldest first. */
    List<Entry> bidsBy(UUID player) {
        return entries.stream().filter(e -> e.buy() && e.player().equals(player)).sorted(Comparator.comparingLong(Entry::id)).toList();
    }

    /** Total resting orders placed by {@code player} across all tickers. */
    public int orderCount(UUID player) {
        int count = 0;
        for (Entry entry : entries) {
            if (entry.player().equals(player)) {
                count++;
            }
        }
        return count;
    }

    /** Aggregated top bid levels for {@code ticker}, highest price first. */
    public List<Level> bidLevels(String ticker, int limit) {
        return aggregate(bids(ticker), limit);
    }

    /** Aggregated top ask levels for {@code ticker}, lowest price first. */
    public List<Level> askLevels(String ticker, int limit) {
        return aggregate(asks(ticker), limit);
    }

    private static List<Level> aggregate(List<Entry> sorted, int limit) {
        Map<Long, Long> byPrice = new LinkedHashMap<>();
        for (Entry entry : sorted) {
            if (byPrice.size() >= limit && !byPrice.containsKey(entry.priceCents())) {
                break;
            }
            byPrice.merge(entry.priceCents(), entry.shares(), Long::sum);
        }
        List<Level> levels = new ArrayList<>(byPrice.size());
        byPrice.forEach((price, shares) -> levels.add(new Level(price, shares)));
        return levels;
    }

    /** Highest resting bid price for {@code ticker}, or 0 if none. */
    public long bestBid(String ticker) {
        long best = 0;
        for (Entry entry : entries) {
            if (entry.buy() && entry.ticker().equals(ticker) && entry.priceCents() > best) {
                best = entry.priceCents();
            }
        }
        return best;
    }

    /** Lowest resting ask price for {@code ticker}, or 0 if none. */
    public long bestAsk(String ticker) {
        long best = Long.MAX_VALUE;
        for (Entry entry : entries) {
            if (!entry.buy() && entry.ticker().equals(ticker) && entry.priceCents() < best) {
                best = entry.priceCents();
            }
        }
        return best == Long.MAX_VALUE ? 0 : best;
    }

    /** Whether {@code player} has a resting order on the opposite side that would cross {@code priceCents}. */
    boolean wouldCrossOwn(UUID player, String ticker, boolean buy, long priceCents) {
        for (Entry entry : entries) {
            if (!entry.player().equals(player) || !entry.ticker().equals(ticker) || entry.buy() == buy) {
                continue;
            }
            if (buy ? entry.priceCents() <= priceCents : entry.priceCents() >= priceCents) {
                return true;
            }
        }
        return false;
    }

    /** Public shares of {@code ticker} locked in resting asks by {@code player}. */
    public long lockedAskShares(UUID player, String ticker) {
        long locked = 0;
        for (Entry entry : entries) {
            if (!entry.buy() && !entry.founder() && entry.player().equals(player) && entry.ticker().equals(ticker)) {
                locked += entry.shares();
            }
        }
        return locked;
    }

    /** Excess founder shares of {@code ticker} locked in resting founder asks. */
    public long lockedFounderAskShares(String ticker) {
        long locked = 0;
        for (Entry entry : entries) {
            if (!entry.buy() && entry.founder() && entry.ticker().equals(ticker)) {
                locked += entry.shares();
            }
        }
        return locked;
    }

    /** Shares {@code player} is currently bidding to buy in {@code ticker}. */
    public long bidShares(UUID player, String ticker) {
        long total = 0;
        for (Entry entry : entries) {
            if (entry.buy() && entry.player().equals(player) && entry.ticker().equals(ticker)) {
                total += entry.shares();
            }
        }
        return total;
    }

    /** Total public ask shares resting at or below {@code maxPriceCents}, for voluntary vault buybacks. */
    public long publicAskSharesUpTo(String ticker, long maxPriceCents) {
        long total = 0;
        for (Entry entry : entries) {
            if (!entry.buy() && !entry.founder() && entry.ticker().equals(ticker) && entry.priceCents() <= maxPriceCents) {
                total += entry.shares();
            }
        }
        return total;
    }

    /** Total public ask shares eligible for voluntary vault buyback (human asks at or below floor(book), Fund asks at or below ceil(book)). */
    public long buybackEligibleAskShares(String ticker, double bookPerShare) {
        long maxHuman = (long) Math.floor(bookPerShare);
        long maxFund = (long) Math.ceil(bookPerShare);
        long total = 0;
        for (Entry entry : entries) {
            if (!entry.buy() && !entry.founder() && entry.ticker().equals(ticker)) {
                long limit = PensionFund.isFund(entry.player()) ? maxFund : maxHuman;
                if (entry.priceCents() <= limit) {
                    total += entry.shares();
                }
            }
        }
        return total;
    }

    /** Cash currently escrowed in resting bids by {@code player}. */
    public long escrowedCash(UUID player) {
        long total = 0;
        for (Entry entry : entries) {
            if (entry.buy() && entry.player().equals(player)) {
                total = Math.addExact(total, entry.escrowedCents());
            }
        }
        return total;
    }

    /** Total cash escrowed across all resting bids in the order book. Checked against {@link Ledger.Line#IN_ORDER_BOOK}. */
    public long totalEscrowedCash() {
        long total = 0;
        for (Entry entry : entries) {
            if (entry.buy()) {
                total = Math.addExact(total, entry.escrowedCents());
            }
        }
        return total;
    }

    /** Cash currently escrowed in resting human bids for {@code ticker}, keyed by bidder. */
    Map<UUID, Long> escrowedCashForTicker(String ticker) {
        Map<UUID, Long> escrowed = new HashMap<>();
        for (Entry entry : entries) {
            if (entry.buy() && entry.ticker().equals(ticker) && !PensionFund.isFund(entry.player()) && entry.escrowedCents() > 0) {
                escrowed.merge(entry.player(), entry.escrowedCents(), Math::addExact);
            }
        }
        return escrowed;
    }

    /** Removes all resting orders placed by the {@link PensionFund} (which hold no player escrow). */
    void removeFundOrders() {
        entries.removeIf(e -> PensionFund.isFund(e.player()));
    }

    /** Removes all resting {@link PensionFund} orders for one ticker (used on intraday book refreshes). */
    void removeFundOrders(String ticker) {
        entries.removeIf(e -> PensionFund.isFund(e.player()) && e.ticker().equals(ticker));
    }

    /**
     * Cancels every resting order in {@code ticker}, refunding 100% of escrowed bid cash and notifying each owner. Called on
     * delisting, closing, bankruptcy, and take-private.
     */
    void cancelAll(String ticker, Exchange exchange) {
        List<Entry> removed = entries.stream().filter(e -> e.ticker().equals(ticker))
                .sorted(Comparator.comparingLong(Entry::id)).toList();
        if (removed.isEmpty()) {
            return;
        }
        entries.removeIf(e -> e.ticker().equals(ticker));
        for (Entry entry : removed) {
            if (PensionFund.isFund(entry.player())) {
                continue;
            }
            Account account = exchange.account(entry.player());
            if (entry.buy() && entry.escrowedCents() > 0) {
                account.addBalance(entry.escrowedCents());
                exchange.ledger.add(Ledger.Line.IN_ORDER_BOOK, -entry.escrowedCents());
            }
            account.addNotice("order_delisted", Long.toString(entry.shares()), ticker);
        }
    }
}
