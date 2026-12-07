package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.SplittableRandom;
import java.util.UUID;

/**
 * Every NPC trader. They use the same order code as players, so they pay the same fees and get the same margin calls.
 *
 * <p>Three rules keep them from printing emeralds, since the exchange pays every seller and a predictable trader could be drained
 * by buying just before it does:
 * <ul>
 *   <li>They read only what a player can see: prices, headlines and their own account. Never fair value, because value investors
 *   who could see it won nearly every week in simulation and made the best attack far stronger.
 *   <li>Their combined effect on a price is capped well below what one player can do with an ordinary stake.
 *   <li>Who acts in an hour, and when a headline gets noticed, is random, from a stream players can't see.
 * </ul>
 *
 * <p>Who they are comes from data files, read by the server and passed to {@link #sync}. The mix the mod ships with matters far
 * more than the number of traders: too many chasers or believers was the most exploitable setup simulated, so a datapack that
 * changes it should be checked with {@code BalanceTest}. Their money is made up, so it's in its own book and never counts as
 * player deposits.
 *
 * <p>A trader whose file is removed or disabled retires: it closes what it holds, is never rescued, and drops out of the rankings
 * and the news. It keeps its account and record, so if its file comes back it's the same trader.
 */
final class TraderDesk {
    /** Most one order may move a price. A company whose single share moves it further doesn't get traded. */
    static final double MAX_ORDER_MOVE = 0.007;
    /** Most that all traders together may move a price in one hour. */
    static final double MAX_HOUR_MOVE = 0.014;
    /** The chance that a trader does anything in a given hour. */
    static final double ACT_CHANCE = 0.75;
    /** Below this share of its stake, a trader is finished. */
    static final double BUST_LEVEL = 0.15;
    /** How much of its stake it can trade with, however well it's doing. */
    private static final double MAX_CAPITAL = 3;
    /** Without this, every wobble in price would pay the spread to rebalance a share or two. */
    private static final int REBALANCE_DIVISOR = 5;
    /** An order that moves a price this far can make the news. */
    static final double HEADLINE_MOVE = 0.005;
    /** So that traders can't push real news off the screen. */
    static final long HOURS_BETWEEN_HEADLINES = 36;
    /** How many wordings the lang file has for each kind of headline. */
    static final int HEADLINE_LINES = 3;
    static final List<String> HEADLINE_KINDS = List.of("buy", "sell", "short", "cover", "bust");
    private static final long TRADER_STREAM = 3000;
    private static final long DESK_STREAM = 4000;

    /** Most traders hired at once. Their combined moves are capped anyway, but each one is valued for the rankings. */
    static final int MAX_TRADERS = 16;

    static final Codec<TraderDesk> CODEC = RecordCodecBuilder.create(i -> i.group(
            SavedCodecs.droppingBad(Trader.CODEC).optionalFieldOf("traders", List.of()).forGetter(desk -> desk.traders),
            Ledger.CODEC.optionalFieldOf("book", new Ledger()).forGetter(TraderDesk::book),
            Codec.LONG.optionalFieldOf("last_headline", -HOURS_BETWEEN_HEADLINES).forGetter(desk -> desk.lastHeadline)
    ).apply(i, TraderDesk::new));

    private final List<Trader> traders;
    private final Ledger book;
    private long lastHeadline;
    /** How far traders have moved each price this hour. */
    private final Map<String, Double> hourMoves = new HashMap<>();
    /** Every trader file by its ID, including disabled ones, or null before the server has read them. */
    private Map<String, TraderProfile> profiles;
    /** Whether every file was read, so that a missing one really was removed. */
    private boolean complete;

    TraderDesk() {
        this(List.of(), new Ledger(), -HOURS_BETWEEN_HEADLINES);
    }

    private TraderDesk(List<Trader> traders, Ledger book, long lastHeadline) {
        this.traders = new ArrayList<>(traders);
        this.book = book;
        this.lastHeadline = lastHeadline;
    }

    List<Trader> traders() {
        return List.copyOf(traders);
    }

    /** Their made-up money, kept apart from the players' ledger. */
    Ledger book() {
        return book;
    }

    /**
     * Takes the latest trader files. Traders hired before there were files are adopted by a file of the same personality, keeping
     * their account, habits and record. New files are hired on the next hour of trading.
     *
     * @param profiles every file by its ID, in the order to hire them
     * @param complete false if a file couldn't be read, so that nobody retires just because of an error
     */
    void sync(Exchange exchange, Map<String, TraderProfile> profiles, boolean complete) {
        this.profiles = new java.util.LinkedHashMap<>(profiles);
        this.complete = complete;
        Map<String, Trader> byKey = new HashMap<>();
        for (Trader trader : traders) {
            if (!trader.key().isEmpty()) {
                byKey.put(trader.key(), trader);
            }
        }
        for (Map.Entry<String, TraderProfile> file : profiles.entrySet()) {
            Trader trader = byKey.get(file.getKey());
            if (trader == null && file.getValue().enabled()) {
                trader = traders.stream().filter(old -> old.key().isEmpty() && old.personality() == file.getValue().personality()).findFirst().orElse(null);
            }
            if (trader != null) {
                trader.adopt(file.getKey(), file.getValue());
                exchange.account(trader.id()).setName(trader.name());
            }
        }
    }

    /** Whether the server has passed in the trader files yet. Before then, nobody can tell who has retired. */
    boolean ready() {
        return profiles != null;
    }

    Trader trader(UUID id) {
        for (Trader trader : traders) {
            if (trader.id().equals(id)) {
                return trader;
            }
        }
        return null;
    }

    /** It has no file, or its file is disabled, so it's closing what it holds and won't trade again. */
    boolean retired(Trader trader) {
        if (profiles == null) {
            return false;
        }
        TraderProfile profile = profiles.get(trader.key());
        return profile != null ? !profile.enabled() : complete;
    }

    boolean retired(UUID id) {
        for (Trader trader : traders) {
            if (trader.id().equals(id)) {
                return retired(trader);
            }
        }
        return false;
    }

    /** One hour of trading. Traders who have been turned off close what they hold, then sit still. */
    void trade(Exchange exchange, boolean enabled, boolean shown) {
        Market market = exchange.market();
        if (market.isEmpty() || profiles == null) {
            return;
        }
        if (enabled) {
            hire(exchange);
        }
        long now = market.currentStep();
        hourMoves.clear();
        List<Market.Stock> tradable = new ArrayList<>();
        for (Market.Stock stock : market.stocks()) {
            // A player company's shares are paid from its vault, and traders' money is made up.
            if (!stock.company().player() && 1 / stock.company().depthShares() <= MAX_ORDER_MOVE) {
                tradable.add(stock);
            }
        }
        List<Trader> queue = new ArrayList<>(traders);
        Collections.shuffle(queue, new Random(exchange.market().seed() * 31 + now * 1_000_003L + DESK_STREAM));
        for (Trader trader : queue) {
            Account account = exchange.account(trader.id());
            // Nobody is ever going to read these.
            account.clearNotices();
            account.takeAchievements();
            SplittableRandom random = new SplittableRandom(market.seed() * 31 + now * 1_000_003L + TRADER_STREAM + trader.id().hashCode());
            boolean retired = retired(trader);
            if (!enabled || trader.windingUp || retired) {
                trader.plans.clear();
            } else {
                if (random.nextDouble() >= ACT_CHANCE) {
                    continue;
                }
                long value = exchange.margin(trader.id()).value();
                if (value < BUST_LEVEL * trader.stakeCents) {
                    trader.windingUp = true;
                    trader.plans.clear();
                } else {
                    decide(trader, market, tradable, Math.min(value, MAX_CAPITAL * trader.stakeCents), now, random);
                }
            }
            for (Market.Stock stock : market.stocks()) {
                if (!stock.company().player()) {
                    moveToward(exchange, trader, stock, now, shown && !retired, random);
                }
            }
            if (trader.windingUp && !retired && exchange.margin(trader.id()).exposure() < Money.CENTS_PER_EMERALD) {
                rescue(exchange, trader, shown, random);
            }
        }
    }

    /** Hires every enabled file that has no trader yet, once the files are in. */
    void hireNew(Exchange exchange) {
        if (profiles != null) {
            hire(exchange);
        }
    }

    /** Hires every enabled file that has no trader yet. Its ID comes from the world and the file, so it's the same one after a restart. */
    private void hire(Exchange exchange) {
        java.util.Set<String> hired = new java.util.HashSet<>();
        traders.forEach(trader -> hired.add(trader.key()));
        long active = traders.stream().filter(trader -> !retired(trader)).count();
        for (Map.Entry<String, TraderProfile> file : profiles.entrySet()) {
            if (!file.getValue().enabled() || hired.contains(file.getKey()) || active >= MAX_TRADERS) {
                continue;
            }
            UUID id = idFor(exchange.market().seed(), file.getKey());
            Trader trader = new Trader(id, file.getKey(), file.getValue(), exchange.market().currentStep());
            traders.add(trader);
            active++;
            Account account = exchange.account(id);
            account.markTrader();
            account.setName(trader.name());
            exchange.stakeTrader(account, trader.stakeCents);
        }
    }

    static UUID idFor(long seed, String key) {
        return UUID.nameUUIDFromBytes((seed + DESK_STREAM + "/" + key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** It keeps its name and its record, and the record is what shows that this has happened before. */
    private void rescue(Exchange exchange, Trader trader, boolean shown, SplittableRandom random) {
        trader.windingUp = false;
        trader.record().noteBankruptcy();
        Account account = exchange.account(trader.id());
        long topUp = trader.stakeCents - account.balance();
        if (topUp > 0) {
            exchange.stakeTrader(account, topUp);
        }
        trader.readTo = exchange.market().currentStep();
        if (shown) {
            exchange.market().report("trader_bust_" + random.nextInt(HEADLINE_LINES), -1, trader.name());
        }
    }

    private void decide(Trader trader, Market market, List<Market.Stock> tradable, double capital, long now, SplittableRandom random) {
        trader.plans.keySet().removeIf(ticker -> market.stock(ticker) == null);
        if (tradable.isEmpty()) {
            return;
        }
        Strategy.of(trader.personality()).decide(trader, market, tradable, capital, now, random);
    }

    private void moveToward(Exchange exchange, Trader trader, Market.Stock stock, long now, boolean shown, SplittableRandom random) {
        String ticker = stock.company().ticker();
        long held = exchange.account(trader.id()).shares(ticker);
        Trader.Plan plan = trader.plans.get(ticker);
        long wanted = plan == null ? 0 : (long) (plan.target() / stock.priceCents());
        long change = wanted - held;
        if (change == 0 || (wanted != 0 && Math.abs(change) < Math.abs(wanted) / REBALANCE_DIVISOR)) {
            return;
        }
        double depth = stock.company().depthShares();
        double used = hourMoves.getOrDefault(ticker, 0.0);
        double room = Math.min(Math.abs(change) / depth, MAX_ORDER_MOVE);
        room = Math.min(room, change > 0 ? MAX_HOUR_MOVE - used : MAX_HOUR_MOVE + used);
        // Never crosses from long to short in one order, which is a rule for everybody.
        long shares = Math.min((long) (room * depth), held == 0 || (held > 0) == (change > 0) ? Long.MAX_VALUE : Math.abs(held));
        while (shares > 0) {
            Exchange.Result result = change > 0 ? exchange.buy(trader.id(), ticker, shares)
                    : held > 0 ? exchange.sell(trader.id(), ticker, shares) : exchange.sellShort(trader.id(), ticker, shares);
            if (result == Exchange.Result.OK) {
                double move = shares / depth;
                hourMoves.put(ticker, used + (change > 0 ? move : -move));
                if (shown && move >= HEADLINE_MOVE && now - lastHeadline >= HOURS_BETWEEN_HEADLINES) {
                    lastHeadline = now;
                    String kind = change > 0 ? (held < 0 ? "cover" : "buy") : (held > 0 ? "sell" : "short");
                    exchange.market().report("trader_" + kind + "_" + random.nextInt(HEADLINE_LINES), change > 0 ? 1 : -1, trader.name(), ticker);
                }
                return;
            }
            shares /= 2;
        }
    }

    /** Keeps each plan's entry price in the same shares as the market after a split, so a stop or target doesn't fire on it. */
    void split(String ticker, int direction) {
        for (Trader trader : traders) {
            trader.plans.computeIfPresent(ticker, (key, plan) -> new Trader.Plan(plan.target(), plan.opened(), plan.entryLog() - direction * Market.SPLIT_LOG));
        }
    }

    /** Drops any open plan for a ticker that just went bankrupt, so a later relist starts with no stale entry price. */
    void forget(String ticker) {
        for (Trader trader : traders) {
            trader.plans.remove(ticker);
        }
    }

    /** Called just before a week's results are cleared, with a way to get each trader's profit for the week. */
    void closeWeek(java.util.function.ToLongFunction<Trader> weekProfit, java.util.function.Predicate<Trader> won) {
        for (Trader trader : traders) {
            if (retired(trader)) {
                continue;
            }
            trader.record().noteWeek(weekProfit.applyAsLong(trader), won.test(trader));
        }
    }
}
