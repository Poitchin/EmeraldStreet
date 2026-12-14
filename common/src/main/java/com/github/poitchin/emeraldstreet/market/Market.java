package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.SplittableRandom;

/**
 * Share prices, one per company, shared by every player in the world.
 *
 * <p>Each step the price drifts toward a slowly wandering fair value, plus noise. Player orders push the price away
 * from fair value and the pull brings it back, so nobody can hold a price up forever.
 *
 * <p>News is what makes paying attention worthwhile. A real event moves fair value at once but the price only part of
 * the way, so the rest arrives over the following days. A rumor moves the price and not fair value, so it fades again.
 * The two look the same when they are announced.
 *
 * <p>Reports give each company a date in the calendar: once a week its price moves part of the way to fair value, and a few
 * words say how that value changed since the last one. They never show a figure. What players' activity did to the company since the
 * last report is held aside and booked into fair value by the next one, so a server busy with a company's resource makes its report
 * more likely to beat expectations, and a player who knows what the server has been doing has a hunch nobody else gets.
 */
public final class Market {
    public static final int HISTORY_LENGTH = 48;
    public static final int DAILY_LENGTH = 60;
    public static final int STEPS_PER_DAY = 24;
    public static final long MIN_CENTS = 1;
    public static final long MAX_CENTS = 10_000_000;
    /** About two weeks of headlines with fifteen companies. */
    public static final int NEWS_LENGTH = 48;
    /** Two weeks of reports with fifteen companies, and some over. */
    public static final int REPORTS_LENGTH = 36;
    /** How many wordings the lang file has for each report result. */
    public static final int REPORT_LINES = 4;
    static final int REPORT_INTERVAL = 7 * STEPS_PER_DAY;
    /** The market is open for this many hours at the start of a day, if the clock and the step number agree. */
    private static final int REPORT_HOURS = 12;

    /** A price this far from the starting price in log terms splits back toward it. */
    static final double SPLIT_LOG = Math.log(Company.SPLIT_RATIO);
    /** Cumulative fair-value drop from launch (1/25, down 96%) at which a non-player company files for bankruptcy at midnight. */
    static final double BANKRUPTCY_LOG = -2 * SPLIT_LOG;
    /** Cumulative visible-price drop from launch (1/10, down 90%) that puts a company on creditor watch at midnight. */
    static final double DISTRESS_LOG = -Math.log(10);
    /** Cumulative visible-price level (1/5, down 80%) above which creditor watch clears, providing hysteresis. */
    static final double RECOVERY_LOG = -SPLIT_LOG;
    /** Game days a bankrupt company stays off the board restructuring before relisting fresh at its starting price. */
    public static final int RESTRUCTURING_DAYS = 7;
    /** Fraction of the gap to fair value closed per step. */
    static final double REVERSION = 0.02;
    /** Standard deviation of the fair value's hourly wander for every company, the least of its lasting swing. */
    static final double FAIR_VOLATILITY = 0.004;
    /**
     * The most of an hour's swing that snaps back toward fair value: a calm stock's. Whoever rebalances a basket every day buys
     * yesterday's losers, and a snap-back pays them for it; at more than this, the liveliest stocks paid a blind daily
     * rebalancer about 5% a month over rebalancing monthly ({@code BalanceTest.rebalancingLivelyStocksDoesNotPrintEmeralds}).
     * A livelier company's swing beyond this lasts instead ({@link #lasting}).
     */
    static final double BOUNCE_MOST = 0.0099;
    /**
     * How much of the hourly variance beyond {@link #BOUNCE_MOST} lasts. A lasting move doesn't fade over the day as a bounce
     * does, and it adds up over the months, so it takes less than all of it to keep the liveliest stocks' ordinary day well
     * apart from the others': a reckless stock moves about twice what a sleepy one does in a day.
     */
    static final double LASTING_SHARE = 0.09;
    /**
     * The most a lasting move can be in an hour, a little over a reckless stock's. A datapack company with a wilder
     * volatility than that swings no more, rather than going bankrupt within months.
     */
    static final double LASTING_MOST = 0.012;

    /** The part of a company's hourly swing that snaps back toward fair value. */
    static double bounce(Company company) {
        return Math.min(company.volatility(), BOUNCE_MOST);
    }

    /**
     * The part of a company's hourly swing that lasts, moving fair value and price together: every company's fair value wanders a
     * little, and a lively one's further. A dip may keep going, and only the news or the reports say whether it will.
     */
    static double lasting(Company company) {
        double bounce = bounce(company);
        double beyond = Math.max(0, company.volatility() * company.volatility() - bounce * bounce);
        return Math.min(LASTING_MOST, Math.sqrt(FAIR_VOLATILITY * FAIR_VOLATILITY + LASTING_SHARE * beyond));
    }

    /**
     * Hours between one event's headlines on average, so that each company keeps its rate of news however many others are listed.
     * At most one headline comes in an hour, drawn from every event that could happen. With one chance for the whole market, more
     * companies only spread the same news thinner, and the news edge, which depth fixes per headline, didn't grow at all. 450 was
     * what the first fifteen events had between them at one in 30 hours; stories then added a third more news to each company, so
     * 620 gives events and stories together what events moved alone.
     */
    static final double HOURS_PER_EVENT = 620;
    /** Share of headlines that are nonsense. */
    static final double RUMOR_CHANCE = 0.2;
    /** Share of an event's effect that reaches the price the moment it is announced. */
    static final double IMMEDIATE_SHARE = 0.4;
    /**
     * Share of a knock-on's effect that reaches its company's price at once: none, since the market reads only the company a headline
     * names, and the price finds the rest over the days. At 40%, like a named company, fees ate what was left: a reader who traded
     * only the knock-ons broke even ({@code BalanceTest.tradingTheKnockOnsPaysALittleButDoesNotPrintEmeralds}).
     */
    static final double KNOCK_ON_IMMEDIATE_SHARE = 0;
    /** Most that player activity can add to log fair value in one hour, however much of it there is. It's held until the next report. */
    static final double MAX_ACTIVITY_BOOST = 0.0008;
    /**
     * Hours over which a company gets used to its level of activity. Each hour adds its activity's boost less the usual boost, so
     * steady activity, from an AFK farm or a big server, stops adding anything: a boost that never faded printed about 27% a
     * month for whoever held a farmed stock. A change of activity moves log fair value by at most this times the boost.
     */
    static final double ACTIVITY_MEMORY = 72;
    /** A day's activity, in hours of {@link Company#activityTarget()}, that earns a company a headline. */
    private static final double ACTIVITY_HEADLINE = 8;
    /**
     * Share of the gap to fair value that a report closes. Simulated with {@code TraderSimulation}: a smaller move leaves more
     * for players to chase after a report, and a larger one pays more for guessing fair value before it.
     */
    static final double REPORT_SHARE = 0.5;
    /**
     * How far log fair value must have moved since the last report to be a beat or a miss. Analysts expect no change, which is
     * the typical week once bad news and bear markets are allowed for, and this gives about a third of each result.
     */
    static final double REPORT_SURPRISE = 0.10;
    /** Standard deviation of the error in judging that change, so that a result can't be read as a fact about fair value. */
    static final double REPORT_NOISE = 0.02;
    /** Analysts only recognize a bull or bear market two days after it starts. */
    private static final int REGIME_NEWS_DELAY = 2 * STEPS_PER_DAY;
    /** Random stream for market-wide decisions. Each stock's stream comes from its ticker, so listing one changes no other. */
    private static final long MARKET_STREAM = 1000;
    private static final long REPORT_STREAM = 2000;
    /** Random stream for which wording a headline is published in, apart from the market's so that words never move a price. */
    private static final long WORDING_STREAM = 4000;
    /** Random stream for a story's ending, drawn only when it's due. */
    private static final long STORY_STREAM = 3000;
    /** Most stories open at once across the market, so that the News app doesn't fill with cliffhangers. */
    static final int MAX_OPEN_STORIES = 3;
    /** Dedicated events a non-player company is expected to have before template events stop filling the gap. */
    static final int TARGET_OWN_EVENTS = 2;

    /** How often a neutral stretch turns into a bull market rather than a bear market. */
    private static final double BULL_CHANCE = 0.6;

    /**
     * How much of a bull or bear market's trend reaches share prices. At the full trend, selling everything when a bear market was
     * announced and buying back when it ended beat holding in 89% of worlds and nearly doubled a small account's year. At half,
     * high-beta baskets still nearly doubled holding once quiet-hour event compensators were removed; at 0.30, timing both the
     * whole market and high-beta baskets stays bounded, so holding stays the best plan over years.
     * {@code BalanceTest.readingTheRegimesDoesNotBeatHolding} guards this.
     */
    static final double REGIME_PRICE_SHARE = 0.30;

    enum Regime {
        NEUTRAL(0, 3, 8), BULL(0.0008, 5, 12), BEAR(-0.0010, 5, 12);

        /** What it does to business an hour, which companies follow in full. */
        final double trend;
        /** What it does to log fair value an hour, before each company's beta. */
        final double drift;
        final int minDays;
        final int maxDays;

        Regime(double trend, int minDays, int maxDays) {
            this.trend = trend;
            this.drift = trend * REGIME_PRICE_SHARE;
            this.minDays = minDays;
            this.maxDays = maxDays;
        }

        private double averageDays() {
            return (minDays + maxDays) / 2.0;
        }

        /** The long-run average of {@link #drift}: each neutral stretch is followed by a bull market or a bear market. */
        static double averageDrift() {
            double turn = BULL_CHANCE * BULL.drift * BULL.averageDays() + (1 - BULL_CHANCE) * BEAR.drift * BEAR.averageDays();
            double cycle = NEUTRAL.averageDays() + BULL_CHANCE * BULL.averageDays() + (1 - BULL_CHANCE) * BEAR.averageDays();
            return turn / cycle;
        }

        long duration(SplittableRandom random) {
            return (long) random.nextInt(minDays * STEPS_PER_DAY, maxDays * STEPS_PER_DAY + 1);
        }

        static Regime parse(String name) {
            for (Regime regime : values()) {
                if (regime.name().equals(name)) {
                    return regime;
                }
            }
            return NEUTRAL;
        }
    }

    public static final class Stock {
        Company company;
        double logPrice;
        double logFair;
        final List<Long> history;
        final List<Long> daily;
        double pendingActivity;
        double dayActivity;
        /** The boost this company's activity has been giving lately, which each hour's boost is measured against. */
        double usualBoost;
        /**
         * What activity has added to log fair value since the last report, held aside until the next one books it. Server only: it's
         * part of fair value that nobody, not even the price, has seen yet.
         */
        double heldActivity;
        /** The step of its last split, negative for a reverse split, or 0 if it has never split. */
        long lastSplit;
        /** Whether this company is currently on creditor watch, driven by visible price alone. */
        boolean distressed;
        /** The step its next report is due, or -1 before it has a date. */
        long nextReport = -1;
        double fairAtReport;

        Stock(Company company, double logPrice, double logFair, List<Long> history, List<Long> daily) {
            this.company = company;
            this.logPrice = logPrice;
            this.logFair = logFair;
            this.history = new ArrayList<>(history);
            this.daily = new ArrayList<>(daily);
        }

        public Company company() {
            return company;
        }

        public long midCents() {
            return toCents(logPrice);
        }

        /** The exact price orders are filled at. {@link #midCents()} is this rounded for display. */
        public double priceCents() {
            return Math.exp(logPrice);
        }

        /** Whether moving the log price this far stays in bounds. Clamping an order's move would make it free. */
        boolean canMove(double logDelta) {
            double moved = logPrice + logDelta;
            return moved >= Math.log(MIN_CENTS) && moved <= Math.log(MAX_CENTS);
        }

        public List<Long> history() {
            return history;
        }

        /** The step this company's next report is due. If the market is closed by then, it waits for the open. */
        public long nextReport() {
            return nextReport;
        }

        /** Each day's closing price for the last two months, oldest first. */
        public List<Long> daily() {
            return daily;
        }

        /** Cumulative log price relative to the starting price, undoing past splits and merges. */
        double cumulativeLogPrice() {
            return logPrice + company.splits() * SPLIT_LOG - Math.log(company.startCents());
        }

        /** Cumulative log fair value relative to the starting price, undoing past splits and merges. */
        double cumulativeLogFair() {
            return logFair + company.splits() * SPLIT_LOG - Math.log(company.startCents());
        }

        /** Whether this non-player company's cumulative fair value has fallen far enough to file for bankruptcy. */
        boolean bankruptDue() {
            return !company.player() && cumulativeLogFair() <= BANKRUPTCY_LOG;
        }

        /** Whether this company is on creditor watch, based on visible price alone. */
        public boolean distressed() {
            return distressed;
        }

        /**
         * Updates creditor-watch status from visible price alone. Returns true only when it newly enters distress,
         * so a headline is published once rather than repeated each midnight.
         */
        boolean updateDistress() {
            if (company.player()) {
                return false;
            }
            double fromStart = cumulativeLogPrice();
            if (!distressed && fromStart <= DISTRESS_LOG) {
                distressed = true;
                return true;
            }
            if (distressed && fromStart >= RECOVERY_LOG) {
                distressed = false;
            }
            return false;
        }

        /** +1 if its price has risen far enough above its starting price to split, -1 if far enough below to reverse split, else 0. */
        int splitDue() {
            if (company.player()) {
                return 0;
            }
            double fromStart = logPrice - Math.log(company.startCents());
            return fromStart >= SPLIT_LOG ? 1 : fromStart <= -SPLIT_LOG ? -1 : 0;
        }

        /**
         * Changes what one share is: +1 turns each into {@link Company#SPLIT_RATIO}, -1 turns that many into one. Past prices
         * change with it, so that charts and anything reading them see no jump. Holdings are the exchange's to change.
         */
        void split(int direction, long step) {
            double shift = direction * SPLIT_LOG;
            logPrice = Math.clamp(logPrice - shift, Math.log(MIN_CENTS), Math.log(MAX_CENTS));
            logFair -= shift;
            fairAtReport -= shift;
            double factor = Math.pow(Company.SPLIT_RATIO, -direction);
            history.replaceAll(cents -> Math.clamp(Math.round(cents * factor), MIN_CENTS, MAX_CENTS));
            daily.replaceAll(cents -> Math.clamp(Math.round(cents * factor), MIN_CENTS, MAX_CENTS));
            company = company.withSplits(company.splits() + direction);
            lastSplit = direction * Math.max(1, step);
        }

        /** See {@link #lastSplit}. */
        public long lastSplit() {
            return lastSplit;
        }

        void move(double logDelta) {
            logPrice = Math.clamp(logPrice + logDelta, Math.log(MIN_CENTS), Math.log(MAX_CENTS));
        }

        /** Hourly prices for the last two days, oldest first. */
        void record(boolean endOfDay) {
            history.add(midCents());
            if (history.size() > HISTORY_LENGTH) {
                history.removeFirst();
            }
            if (endOfDay) {
                daily.add(midCents());
                if (daily.size() > DAILY_LENGTH) {
                    daily.removeFirst();
                }
            }
        }
    }

    private static long toCents(double logCents) {
        return Math.clamp(Math.round(Math.exp(logCents)), MIN_CENTS, MAX_CENTS);
    }

    /** A company that has left the exchange, with the prices its holders are settled between. */
    record Delisted(String ticker, long lowCents, long highCents) {
        static Delisted of(String ticker, double logPrice, double logFair) {
            long price = toCents(logPrice);
            long fair = toCents(logFair);
            return new Delisted(ticker, Math.min(price, fair), Math.max(price, fair));
        }
    }

    private record SavedStock(String ticker, double logPrice, double logFair, List<Long> history, List<Long> daily, long nextReport, double fairAtReport,
                              int splits, long lastSplit, double usualBoost, double heldActivity, boolean distressed) {
        static final Codec<SavedStock> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("ticker").forGetter(SavedStock::ticker),
                Codec.DOUBLE.fieldOf("log_price").forGetter(SavedStock::logPrice),
                Codec.DOUBLE.fieldOf("log_fair").forGetter(SavedStock::logFair),
                Codec.LONG.listOf().fieldOf("history").forGetter(SavedStock::history),
                Codec.LONG.listOf().optionalFieldOf("daily", List.of()).forGetter(SavedStock::daily),
                Codec.LONG.optionalFieldOf("next_report", -1L).forGetter(SavedStock::nextReport),
                Codec.DOUBLE.optionalFieldOf("fair_at_report", 0.0).forGetter(SavedStock::fairAtReport),
                Codec.INT.optionalFieldOf("splits", 0).forGetter(SavedStock::splits),
                Codec.LONG.optionalFieldOf("last_split", 0L).forGetter(SavedStock::lastSplit),
                Codec.DOUBLE.optionalFieldOf("usual_boost", 0.0).forGetter(SavedStock::usualBoost),
                Codec.DOUBLE.optionalFieldOf("held_activity", 0.0).forGetter(SavedStock::heldActivity),
                Codec.BOOL.optionalFieldOf("distressed", false).forGetter(SavedStock::distressed)
        ).apply(i, SavedStock::new));
    }

    /** A bankrupt company sitting off the board until its restructuring cooldown ends. */
    public record Restructuring(String ticker, long relistStep) {
        static final Codec<Restructuring> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("ticker").forGetter(Restructuring::ticker),
                Codec.LONG.fieldOf("relist_step").forGetter(Restructuring::relistStep)
        ).apply(i, Restructuring::new));
    }

    /**
     * A story whose opening has run and whose ending hasn't. Only when it opened and when its ending is due:
     * how it ends is drawn then, so nothing about it is saved before it's announced.
     *
     * @param story  the story's file name
     * @param opened the step its opening headline is dated
     * @param due    the step from which its ending is announced, at the next open
     */
    public record OpenStory(String story, long opened, long due) {
        static final Codec<OpenStory> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("story").forGetter(OpenStory::story),
                Codec.LONG.fieldOf("opened").forGetter(OpenStory::opened),
                Codec.LONG.fieldOf("due").forGetter(OpenStory::due)
        ).apply(i, OpenStory::new));
    }

    public static final Codec<Market> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("seed").forGetter(m -> m.seed),
            Codec.LONG.fieldOf("step").forGetter(m -> m.step),
            SavedStock.CODEC.listOf().fieldOf("stocks").forGetter(Market::saveStocks),
            Codec.STRING.optionalFieldOf("regime", Regime.NEUTRAL.name()).forGetter(m -> m.regime.name()),
            Codec.LONG.optionalFieldOf("regime_until", -1L).forGetter(m -> m.regimeUntil),
            Codec.LONG.optionalFieldOf("regime_news_at", -1L).forGetter(m -> m.regimeNewsAt),
            News.CODEC.listOf().optionalFieldOf("news", List.of()).forGetter(Market::news),
            CompanyReport.CODEC.listOf().optionalFieldOf("reports", List.of()).forGetter(Market::reports),
            OpenStory.CODEC.listOf().optionalFieldOf("stories", List.of()).forGetter(Market::openStories),
            Restructuring.CODEC.listOf().optionalFieldOf("restructuring", List.of()).forGetter(Market::restructuring)
    ).apply(i, Market::new));

    private final long seed;
    private long step;
    private final Map<String, Stock> stocks = new LinkedHashMap<>();
    /** Saved stocks no company file has claimed. Until {@link #sync} says otherwise they may only be temporarily missing. */
    private final Map<String, SavedStock> unresolved = new LinkedHashMap<>();
    /** Bankrupt companies waiting out their restructuring cooldown before relisting fresh. */
    private final Map<String, Restructuring> restructuring = new LinkedHashMap<>();
    /** Base non-player company definitions from the latest {@link #sync}, used to relist after restructuring. */
    private final Map<String, Company> catalog = new HashMap<>();
    private Regime regime;
    private long regimeUntil;
    private long regimeNewsAt;
    private final List<News> news;
    private final List<CompanyReport> reports;
    /** Every event in the data, by ID, whether or not its company is listed. Not saved: {@link #syncEvents} sets it. */
    private final Map<String, MarketEvent> events = new LinkedHashMap<>();
    /** The events about each company, and those about everyone under {@code null}, largest first, in the order they're drawn. */
    private final Map<String, List<MarketEvent>> eventsByTicker = new HashMap<>();
    /** Generic template events, largest first, drawn for non-player companies with fewer than {@link #TARGET_OWN_EVENTS} own events. */
    private final List<MarketEvent> templates = new ArrayList<>();
    /** Every story in the data, by file name, whether or not its company is listed. Not saved: {@link #syncStories} sets it. */
    private final Map<String, Story> stories = new LinkedHashMap<>();
    /** The stories about each company, and those about everyone under {@code null}, by file name, in the order they're drawn. */
    private final Map<String, List<Story>> storiesByTicker = new HashMap<>();
    /** Each story headline's ID, opening and endings, as the event it's applied and read as. */
    private final Map<String, MarketEvent> storyHeadlines = new HashMap<>();
    /** The story each story headline's ID belongs to. */
    private final Map<String, Story> storyOfHeadline = new HashMap<>();
    /** The story each opening headline's ID opens. */
    private final Map<String, Story> storyOfOpening = new HashMap<>();
    /** Stories that have opened and not yet ended, oldest first. */
    private final List<OpenStory> open;

    public Market(long seed) {
        this(seed, 0, List.of(), Regime.NEUTRAL.name(), -1, -1, List.of(), List.of(), List.of(), List.of());
    }

    private Market(long seed, long step, List<SavedStock> saved, String regime, long regimeUntil, long regimeNewsAt, List<News> news, List<CompanyReport> reports,
                   List<OpenStory> open, List<Restructuring> restructuring) {
        this.seed = seed;
        this.step = step;
        this.regime = Regime.parse(regime);
        this.regimeUntil = regimeUntil;
        this.regimeNewsAt = regimeNewsAt;
        this.news = new ArrayList<>(news);
        this.reports = new ArrayList<>(reports);
        this.open = new ArrayList<>(open);
        saved.forEach(stock -> unresolved.put(stock.ticker(), stock));
        restructuring.forEach(entry -> this.restructuring.put(entry.ticker(), entry));
    }

    /** Bankrupt companies currently waiting to relist. */
    public List<Restructuring> restructuring() {
        return List.copyOf(restructuring.values());
    }

    /** Whether this ticker is currently off the board in restructuring. */
    public boolean isRestructuring(String ticker) {
        return restructuring.containsKey(ticker);
    }

    private List<SavedStock> saveStocks() {
        List<SavedStock> saved = new ArrayList<>(unresolved.values());
        stocks.values().forEach(s -> saved.add(new SavedStock(s.company.ticker(), s.logPrice, s.logFair, List.copyOf(s.history), List.copyOf(s.daily), s.nextReport, s.fairAtReport,
                s.company.splits(), s.lastSplit, s.usualBoost, s.heldActivity, s.distressed)));
        return saved;
    }

    /**
     * Makes the exchange list these companies, cheapest first. New ones start at their starting price, and existing ones
     * keep their prices and take on any changed settings.
     *
     * @param complete whether every company file could be read. If not, a missing company might just be a typo in its
     *                 file, so nothing is delisted
     * @return the companies that have left, whose holders still need settling
     */
    List<Delisted> sync(List<Company> companies, boolean complete) {
        Map<String, Stock> listed = new LinkedHashMap<>();
        java.util.Set<String> present = new java.util.HashSet<>();
        companies.stream().sorted(Comparator.comparingLong(Company::startCents).thenComparing(Company::ticker)).forEach(company -> {
            present.add(company.ticker());
            if (!company.player()) {
                catalog.put(company.ticker(), company.withSplits(0));
            }
            if (restructuring.containsKey(company.ticker())) {
                unresolved.remove(company.ticker());
                return;
            }
            Stock stock = stocks.get(company.ticker());
            SavedStock saved = unresolved.remove(company.ticker());
            double start = Math.log(company.startCents());
            if (stock != null) {
                stock.company = company.withSplits(stock.company.splits());
            } else if (saved != null) {
                stock = new Stock(company.withSplits(saved.splits()), saved.logPrice(), saved.logFair(), saved.history(), saved.daily());
                stock.nextReport = saved.nextReport();
                stock.lastSplit = saved.lastSplit();
                stock.fairAtReport = saved.fairAtReport();
                stock.usualBoost = saved.usualBoost();
                stock.heldActivity = saved.heldActivity();
                stock.distressed = saved.distressed();
            } else {
                stock = new Stock(company, start, start, List.of(company.startCents()), List.of(company.startCents()));
            }
            listed.put(company.ticker(), stock);
        });

        List<Delisted> delisted = new ArrayList<>();
        for (Stock stock : stocks.values()) {
            String ticker = stock.company.ticker();
            if (!listed.containsKey(ticker) && !restructuring.containsKey(ticker)) {
                if (complete) {
                    delisted.add(Delisted.of(ticker, stock.logPrice, stock.logFair));
                } else {
                    listed.put(ticker, stock);
                }
            }
        }
        if (complete) {
            unresolved.values().forEach(saved -> delisted.add(Delisted.of(saved.ticker(), saved.logPrice(), saved.logFair())));
            unresolved.clear();
            restructuring.keySet().removeIf(ticker -> !present.contains(ticker));
            catalog.keySet().removeIf(ticker -> !present.contains(ticker));
        }
        stocks.clear();
        stocks.putAll(listed);
        scheduleReports();
        // A company that has left takes its open story with it, without a headline: there's nobody left to tell.
        open.removeIf(story -> {
            Story known = stories.get(story.story());
            return known != null && !applies(known.openingEvent());
        });
        return delisted;
    }

    /**
     * Gives each company without one a weekday of its own, as far as they last. Never dividend day, and at an hour that comes
     * from its ticker. A company keeps its date when others come and go.
     */
    private void scheduleReports() {
        for (Stock stock : stocks.values()) {
            if (stock.nextReport >= 0 || stock.company.player()) {
                continue;
            }
            int[] booked = new int[REPORT_INTERVAL / STEPS_PER_DAY];
            for (Stock other : stocks.values()) {
                if (other.nextReport >= 0 && !other.company.player()) {
                    booked[(int) (other.nextReport % REPORT_INTERVAL / STEPS_PER_DAY)]++;
                }
            }
            int day = 1;
            for (int candidate = 2; candidate < booked.length; candidate++) {
                if (booked[candidate] < booked[day]) {
                    day = candidate;
                }
            }
            long due = step - step % REPORT_INTERVAL + day * STEPS_PER_DAY + Math.floorMod(stock.company.ticker().hashCode(), REPORT_HOURS);
            stock.nextReport = due <= step ? due + REPORT_INTERVAL : due;
            stock.fairAtReport = stock.logFair;
        }
    }

    /**
     * Makes these the events that can happen. Which one happens is drawn from a list in a fixed order, the listed companies' events
     * in the order the companies are listed and then those about everyone, each largest first, so the order the files were read in
     * changes nothing.
     */
    void syncEvents(List<MarketEvent> loaded) {
        events.clear();
        eventsByTicker.clear();
        templates.clear();
        loaded.stream().filter(MarketEvent::enabled)
                .sorted(Comparator.comparingDouble(MarketEvent::magnitude).reversed().thenComparing(MarketEvent::id))
                .forEach(event -> {
                    events.put(event.id(), event);
                    if (event.template()) {
                        templates.add(event);
                    } else {
                        eventsByTicker.computeIfAbsent(event.ticker(), ticker -> new ArrayList<>()).add(event);
                    }
                });
    }

    /**
     * Makes these the stories that can happen. Like events, they're drawn in a fixed order: each listed company's after its events, and
     * those about everyone last, by file name.
     *
     * @param complete whether every file could be read. If so, an open story whose file is gone or disabled is dropped without a
     *                 headline; if not, it might only be missing because of a typo, so it waits
     */
    public void syncStories(List<Story> loaded, boolean complete) {
        stories.clear();
        storiesByTicker.clear();
        storyHeadlines.clear();
        storyOfHeadline.clear();
        storyOfOpening.clear();
        loaded.stream().filter(Story::enabled).sorted(Comparator.comparing(Story::id)).forEach(story -> {
            stories.put(story.id(), story);
            storiesByTicker.computeIfAbsent(story.ticker(), ticker -> new ArrayList<>()).add(story);
            storyHeadlines.put(story.newsId(), story.openingEvent());
            story.endings().forEach(ending -> storyHeadlines.put(story.newsId(ending), story.endingEvent(ending)));
            story.headlineIds().forEach(id -> storyOfHeadline.put(id, story));
            storyOfOpening.put(story.newsId(), story);
        });
        if (complete) {
            open.removeIf(story -> !stories.containsKey(story.story()));
        }
    }

    /**
     * The event with this ID, or null if there is none, whether or not its company is listed. A story's opening and endings are read
     * as events too, so the Terminal's tags, the traders and the paper treat them like any headline.
     */
    public MarketEvent event(String id) {
        MarketEvent event = events.get(id);
        return event != null ? event : storyHeadlines.get(id);
    }

    /** The story with this file name, or null, whether or not its company is listed. */
    public Story story(String id) {
        return stories.get(id);
    }

    /** Every story in the data, whether or not its company is listed. */
    public List<Story> stories() {
        return List.copyOf(stories.values());
    }

    /** Stories that have opened and not yet ended, oldest first. */
    public List<OpenStory> openStories() {
        return List.copyOf(open);
    }

    /** The opening's headline ID of the story this headline belongs to, its opening or an ending, or empty for any other headline. */
    public String storyOf(News item) {
        Story story = storyOfHeadline.get(item.id());
        return story == null ? "" : story.newsId();
    }

    /** Whether this headline opened a story that hasn't ended yet, which the News app and the paper mark as developing. */
    public boolean developing(News item) {
        Story story = storyOfHeadline.get(item.id());
        return story != null && item.id().equals(story.newsId())
                && open.stream().anyMatch(o -> o.story().equals(story.id()) && o.opened() == item.step());
    }

    /**
     * The company a headline is about, for the Terminal's tags and chart marks, or empty for one about the whole market or nobody.
     * It's read only from what the headline already says: its event's company, or a ticker its own text names.
     */
    public String tickerOf(News item) {
        if (!item.args().isEmpty() && item.args().getFirst().startsWith(MarketEvent.TEMPLATE_ARG)) {
            return item.args().getFirst().substring(MarketEvent.TEMPLATE_ARG.length());
        }
        String id = item.id();
        MarketEvent event = event(id);
        String ticker = null;
        if (event != null) {
            ticker = event.ticker();
        } else if (id.startsWith("activity_")) {
            ticker = id.substring("activity_".length()).toUpperCase(Locale.ROOT);
        } else if ((id.equals("split") || id.equals("reverse_split") || id.equals("bankrupt")
                || id.equals("relisted") || id.equals("distressed")) && !item.args().isEmpty()) {
            ticker = item.args().getFirst();
        } else if ((id.equals("company_listed") || id.equals("company_delisted") || id.equals("company_taken_private")
                || id.equals("company_dividend_cut") || id.equals("company_receivership") || id.equals("company_auto_delisted")
                || id.startsWith("trader_") && !id.startsWith("trader_bust"))
                && item.args().size() >= 2) {
            ticker = item.args().get(1);
        }
        return ticker == null ? "" : ticker;
    }

    /** Every event in the data, whether or not its company is listed. */
    public List<MarketEvent> events() {
        return List.copyOf(events.values());
    }

    /**
     * The events that can happen now, in the order they're drawn from. A story that could open is one more entry, as its opening's
     * event: not one already open, not one about a company with a story open, and none while {@link #MAX_OPEN_STORIES} are.
     */
    List<MarketEvent> possibleEvents() {
        List<MarketEvent> possible = new ArrayList<>();
        for (Stock stock : stocks.values()) {
            if (stock.company.player()) {
                continue;
            }
            String ticker = stock.company.ticker();
            List<MarketEvent> own = eventsByTicker.getOrDefault(ticker, List.of());
            possible.addAll(own);
            if (!templates.isEmpty() && own.size() < TARGET_OWN_EVENTS) {
                for (int i = own.size(); i < TARGET_OWN_EVENTS; i++) {
                    possible.add(new MarketEvent("", ticker, 0, null, true, List.of(), 1, true));
                }
            }
            addPossibleStories(possible, ticker);
        }
        possible.addAll(eventsByTicker.getOrDefault(null, List.of()));
        addPossibleStories(possible, null);
        return possible;
    }

    private void addPossibleStories(List<MarketEvent> possible, String ticker) {
        // One whose file is missing from an incomplete load can't end until it's back, so it doesn't hold a place.
        if (open.stream().filter(story -> stories.containsKey(story.story())).count() >= MAX_OPEN_STORIES) {
            return;
        }
        for (Story story : storiesByTicker.getOrDefault(ticker, List.of())) {
            if (canOpen(story)) {
                possible.add(storyHeadlines.get(story.newsId()));
            }
        }
    }

    /** Whether a story could open now, the number open aside: its company is listed, and neither it nor another about it is open. */
    private boolean canOpen(Story story) {
        if (!applies(storyHeadlines.get(story.newsId()))) {
            return false;
        }
        for (OpenStory other : open) {
            Story known = stories.get(other.story());
            if (other.story().equals(story.id()) || known != null && story.ticker() != null && story.ticker().equals(known.ticker())) {
                return false;
            }
        }
        return true;
    }

    /** Whether a company is listed under this ticker, restructuring, or a saved stock, a news event or a story uses it. */
    boolean tickerTaken(String ticker) {
        return stocks.containsKey(ticker) || unresolved.containsKey(ticker) || restructuring.containsKey(ticker)
                || eventsByTicker.containsKey(ticker) || storiesByTicker.containsKey(ticker);
    }

    /**
     * Takes off the board every non-player stock whose cumulative fair value has fallen to {@link #BANKRUPTCY_LOG},
     * placing it into restructuring for {@link #RESTRUCTURING_DAYS} days. Returns the liquidation prices for settlement.
     */
    List<Delisted> bankruptDue() {
        List<Delisted> bankrupt = new ArrayList<>();
        for (Stock stock : List.copyOf(stocks.values())) {
            if (!stock.bankruptDue()) {
                continue;
            }
            String ticker = stock.company.ticker();
            stocks.remove(ticker);
            catalog.putIfAbsent(ticker, stock.company.withSplits(0));
            restructuring.put(ticker, new Restructuring(ticker, step + (long) RESTRUCTURING_DAYS * STEPS_PER_DAY));
            bankrupt.add(Delisted.of(ticker, stock.logPrice, stock.logFair));
        }
        if (!bankrupt.isEmpty()) {
            open.removeIf(story -> {
                Story known = stories.get(story.story());
                return known != null && !applies(known.openingEvent());
            });
        }
        return bankrupt;
    }

    /**
     * Relists every restructuring company whose cooldown has elapsed, starting fresh at {@code startCents} with full depth.
     * Returns the relisted tickers.
     */
    List<String> relistDue() {
        List<String> relisted = new ArrayList<>();
        for (Restructuring entry : List.copyOf(restructuring.values())) {
            if (step < entry.relistStep()) {
                continue;
            }
            Company company = catalog.get(entry.ticker());
            if (company == null || stocks.containsKey(entry.ticker())) {
                continue;
            }
            restructuring.remove(entry.ticker());
            double start = Math.log(company.startCents());
            stocks.put(entry.ticker(), new Stock(company, start, start, List.of(company.startCents()), List.of(company.startCents())));
            relisted.add(entry.ticker());
        }
        if (!relisted.isEmpty()) {
            List<Stock> sorted = new ArrayList<>(stocks.values());
            sorted.sort(Comparator.comparingLong((Stock s) -> s.company.startCents()).thenComparing(s -> s.company.ticker()));
            stocks.clear();
            sorted.forEach(s -> stocks.put(s.company.ticker(), s));
            scheduleReports();
        }
        return relisted;
    }

    /** Lists a player company that went public, at its book value per share. */
    void list(Company company) {
        long start = company.startCents();
        stocks.put(company.ticker(), new Stock(company, Math.log(start), Math.log(start), List.of(start), List.of(start)));
    }

    /** Takes a player company off the exchange. Its holders have already been settled. */
    void delist(String ticker) {
        stocks.remove(ticker);
    }

    /** Sets a player company's price to its book value per share (when no secondary trade has occurred yet). */
    void setBook(String ticker, double centsPerShare) {
        Stock stock = stocks.get(ticker);
        if (stock != null) {
            double log = Math.log(Math.clamp(centsPerShare, MIN_CENTS, MAX_CENTS));
            stock.logPrice = log;
            stock.logFair = log;
        }
    }

    /** Sets a player company's displayed market price from a matched order-book trade, while keeping logFair at book value. */
    void setPlayerPrice(String ticker, long tradeCents, double bookCents) {
        Stock stock = stocks.get(ticker);
        if (stock != null) {
            stock.logPrice = Math.log(Math.clamp(tradeCents, MIN_CENTS, MAX_CENTS));
            stock.logFair = Math.log(Math.clamp(bookCents, MIN_CENTS, MAX_CENTS));
        }
    }

    /** Whether some saved stock has no company right now, so that positions in it can't be valued. */
    boolean hasUnresolved() {
        return !unresolved.isEmpty();
    }

    long seed() {
        return seed;
    }

    /** How strongly the current bull or bear market moves business an hour, which player companies follow. Prices feel half of it. */
    double regimeTrend() {
        return regime.trend;
    }

    public boolean isEmpty() {
        return stocks.isEmpty();
    }

    /** Moves the market forward one hour and returns any new headlines. */
    public List<News> step() {
        List<News> fresh = new ArrayList<>();
        SplittableRandom marketRandom = new SplittableRandom(seed * 31 + step * 1_000_003L + MARKET_STREAM);
        updateRegime(marketRandom, fresh);
        List<MarketEvent> possible = possibleEvents();
        if (marketRandom.nextDouble() < eventChance(possible.size())) {
            MarketEvent event = possible.isEmpty() ? null : possible.get(marketRandom.nextInt(possible.size()));
            double scale = 0.7 + 0.6 * marketRandom.nextDouble();
            boolean real = marketRandom.nextDouble() >= RUMOR_CHANCE;
            Story story = event == null ? null : openingOf(event.id());
            if (story != null) {
                // A story is never a rumor. Its ending's day is drawn now, and how it ends only when that day comes.
                long due = step + 1 + marketRandom.nextInt(story.minDays() * STEPS_PER_DAY, story.maxDays() * STEPS_PER_DAY + 1);
                fresh.add(open(story, scale, step + 1, due));
            } else if (event != null && event.template()) {
                Stock target = stocks.get(event.ticker());
                MarketEvent chosen = templates.get(marketRandom.nextInt(templates.size()));
                if (target != null) {
                    applyTo(target, chosen.magnitude() * scale, real);
                    fresh.add(new News(step + 1, chosen.id(), (int) Math.signum(chosen.magnitude()),
                            chosen.templateArgs(target.company), wording(chosen)));
                }
            } else if (event != null) {
                apply(event, event.magnitude() * scale, real);
                fresh.add(new News(step + 1, event.id(), (int) Math.signum(event.magnitude()), event.newsArgs(), wording(event)));
            }
        }

        for (Stock stock : stocks.values()) {
            if (stock.company.player()) {
                // Its price is its book value, which only its vault moves.
                stock.record((step + 1) % STEPS_PER_DAY == 0);
                continue;
            }
            // Derived from the step number, so no generator state needs saving.
            SplittableRandom random = new SplittableRandom(seed * 31 + step * 1_000_003L + stock.company.ticker().hashCode());
            double boost = activityBoost(stock.company, stock.pendingActivity);
            double lasting = lasting(stock.company) * random.nextGaussian();
            stock.logFair += regime.drift * stock.company.beta() - expectedDrift(stock.company, possible) + lasting;
            // Activity reaches fair value only at the next report, as a better or worse week than the analysts expected.
            stock.heldActivity += boost - stock.usualBoost;
            stock.usualBoost += (boost - stock.usualBoost) / ACTIVITY_MEMORY;
            stock.pendingActivity = 0;
            stock.move(lasting);
            stock.move(REVERSION * (stock.logFair - stock.logPrice) + bounce(stock.company) * random.nextGaussian());
            stock.record((step + 1) % STEPS_PER_DAY == 0);
        }
        if ((step + 1) % STEPS_PER_DAY == 0) {
            reportActivity(fresh);
        }
        step++;
        addNews(fresh);
        return fresh;
    }

    /**
     * What bull and bear markets and real news add to this company's log fair value in an average hour, which each hour takes
     * back out. Bad news is bigger than good and bear markets fall faster than bull markets rise, so without this the riskiest
     * companies sank toward nothing over a few hundred days, and a company with lopsided news drifted however its news leaned.
     * A company still goes anywhere in a long run, but no direction is built in, and it stays right when news changes.
     */
    double expectedDrift(Company company, List<MarketEvent> possible) {
        double templateMean = templates.isEmpty() ? 0 : templates.stream().mapToDouble(MarketEvent::magnitude).average().orElse(0);
        double news = 0;
        for (MarketEvent event : possible) {
            // A story is never a rumor, and moves its company by its opening and then, on average, its endings by weight.
            Story story = openingOf(event.id());
            if (story != null) {
                news += story.expectedEffectOn(company);
            } else if (event.template()) {
                if (company.ticker().equals(event.ticker())) {
                    news += (1 - RUMOR_CHANCE) * templateMean;
                }
            } else {
                news += (1 - RUMOR_CHANCE) * event.magnitude() * event.effectOn(company);
            }
        }
        double perEvent = possible.isEmpty() ? 0 : news / possible.size();
        return eventChance(possible.size()) * perEvent + Regime.averageDrift() * company.beta();
    }

    /** The story this is the opening headline of, or null. */
    private Story openingOf(String id) {
        return storyOfOpening.get(id);
    }

    /** The chance of a headline in an hour when this many events could happen. */
    static double eventChance(int possible) {
        return Math.min(1, possible / HOURS_PER_EVENT);
    }

    private void updateRegime(SplittableRandom random, List<News> fresh) {
        if (regimeUntil < 0) {
            regimeUntil = step + Regime.NEUTRAL.duration(random);
        }
        if (step >= regimeUntil) {
            // Every boom and bust is followed by a stretch of nobody knowing anything.
            regime = regime != Regime.NEUTRAL ? Regime.NEUTRAL : random.nextDouble() < BULL_CHANCE ? Regime.BULL : Regime.BEAR;
            regimeUntil = step + regime.duration(random);
            regimeNewsAt = step + REGIME_NEWS_DELAY;
        }
        if (regimeNewsAt >= 0 && step >= regimeNewsAt) {
            regimeNewsAt = -1;
            fresh.add(new News(step + 1, "regime_" + regime.name().toLowerCase(Locale.ROOT), (int) Math.signum(regime.trend)));
        }
    }

    private boolean applies(MarketEvent event) {
        return event.ticker() == null || stocks.containsKey(event.ticker()) && !stocks.get(event.ticker()).company.player();
    }

    private void apply(MarketEvent event, double magnitude, boolean real) {
        for (Stock stock : stocks.values()) {
            if (stock.company.player()) {
                continue;
            }
            double change = magnitude * event.effectOn(stock.company);
            if (real) {
                stock.logFair += change;
            }
            boolean named = event.ticker() == null || event.ticker().equals(stock.company.ticker());
            stock.move(change * (named ? IMMEDIATE_SHARE : KNOCK_ON_IMMEDIATE_SHARE));
        }
    }

    private void applyTo(Stock stock, double change, boolean real) {
        if (real) {
            stock.logFair += change;
        }
        stock.move(change * IMMEDIATE_SHARE);
    }

    /** Makes an event happen now, for real and at full size. For operators. Returns the headline, or null if there is no such event. */
    public News trigger(String id) {
        return trigger(id, null);
    }

    /**
     * Makes an event happen now, for real and at full size. Template events require a non-player {@code ticker}; non-template events
     * refuse one. Returns the headline, or null if there is no such event or target.
     */
    public News trigger(String id, String ticker) {
        MarketEvent event = events.get(id);
        if (event == null) {
            return null;
        }
        if (event.template()) {
            if (ticker == null) {
                return null;
            }
            Stock target = stocks.get(ticker);
            if (target == null || target.company.player()) {
                return null;
            }
            applyTo(target, event.magnitude(), true);
            News headline = new News(step, event.id(), (int) Math.signum(event.magnitude()), event.templateArgs(target.company), wording(event));
            addNews(List.of(headline));
            return headline;
        }
        if (ticker != null || !applies(event)) {
            return null;
        }
        apply(event, event.magnitude(), true);
        News headline = new News(step, event.id(), (int) Math.signum(event.magnitude()), event.newsArgs(), wording(event));
        addNews(List.of(headline));
        return headline;
    }

    /** Which of an event's wordings this hour's headline is published in, from a stream of its own, so the words never move a price. */
    private int wording(MarketEvent event) {
        return event.wordings() <= 1 ? 0
                : new SplittableRandom(seed * 31 + step * 1_000_003L + WORDING_STREAM + event.id().hashCode()).nextInt(event.wordings());
    }

    /** Opens a story: its opening moves its company like an event that's real, and its ending waits for its day. */
    private News open(Story story, double scale, long dated, long due) {
        MarketEvent opening = story.openingEvent();
        apply(opening, opening.magnitude() * scale, true);
        open.add(new OpenStory(story.id(), dated, due));
        return new News(dated, opening.id(), (int) Math.signum(opening.magnitude()), opening.newsArgs());
    }

    /**
     * Ends every story that is due, drawing each one's ending now. Only call this while the market is open, so that a verdict due
     * overnight waits for the open, as a report does. Returns the endings' headlines.
     */
    List<News> endStories() {
        List<News> endings = new ArrayList<>();
        for (OpenStory story : List.copyOf(open)) {
            Story known = stories.get(story.story());
            if (known != null && step >= story.due()) {
                endings.add(end(story, known, null));
            }
        }
        return endings;
    }

    private News end(OpenStory story, Story known, Story.Ending chosen) {
        open.remove(story);
        SplittableRandom random = new SplittableRandom(seed * 31 + step * 1_000_003L + STORY_STREAM + known.id().hashCode());
        Story.Ending ending = chosen != null ? chosen : known.draw(random);
        double scale = chosen != null ? 1 : 0.7 + 0.6 * random.nextDouble();
        MarketEvent event = known.endingEvent(ending);
        apply(event, event.magnitude() * scale, true);
        News headline = new News(step, event.id(), (int) Math.signum(event.magnitude()), event.newsArgs());
        addNews(List.of(headline));
        return headline;
    }

    /**
     * Opens a story now, at full size, if it could open but for how many are open. For operators. Its ending comes on its own day, or
     * by {@link #endStory}. Returns the headline, or null if there's no such story or it can't open.
     */
    public News startStory(String id) {
        Story story = stories.get(id);
        if (story == null || !canOpen(story)) {
            return null;
        }
        SplittableRandom random = new SplittableRandom(seed * 31 + step * 1_000_003L + STORY_STREAM + 1);
        long due = step + random.nextInt(story.minDays() * STEPS_PER_DAY, story.maxDays() * STEPS_PER_DAY + 1);
        News headline = open(story, 1, step, due);
        addNews(List.of(headline));
        return headline;
    }

    /**
     * Ends an open story now, open market or not: with this ending at full size, or one drawn as it would be if {@code endingId} is
     * null. For operators. Returns the headline, or null if the story isn't open or has no such ending.
     */
    public News endStory(String id, String endingId) {
        Story known = stories.get(id);
        OpenStory story = open.stream().filter(o -> o.story().equals(id)).findFirst().orElse(null);
        if (known == null || story == null) {
            return null;
        }
        Story.Ending ending = endingId == null ? null : known.ending(endingId);
        if (endingId != null && ending == null) {
            return null;
        }
        return end(story, known, ending);
    }

    /** Publishes every report that is due. Only call this while the market is open, so that one due overnight waits for the open. */
    void publishReports() {
        for (Stock stock : stocks.values()) {
            if (stock.nextReport >= 0 && step >= stock.nextReport) {
                publish(stock);
                while (stock.nextReport <= step) {
                    stock.nextReport += REPORT_INTERVAL;
                }
            }
        }
    }

    /** Makes this company report right now, without changing its date. For operators. Returns the report, or null if there is no such company. */
    public CompanyReport reportNow(String ticker) {
        Stock stock = stocks.get(ticker);
        return stock == null || stock.company.player() ? null : publish(stock);
    }

    private CompanyReport publish(Stock stock) {
        String ticker = stock.company.ticker();
        // The week's activity is booked now, so a busy server shows up as a report that beats expectations.
        stock.logFair += stock.heldActivity;
        stock.heldActivity = 0;
        SplittableRandom random = new SplittableRandom(seed * 31 + step * 1_000_003L + ticker.hashCode() + REPORT_STREAM);
        double surprise = stock.logFair - stock.fairAtReport + REPORT_NOISE * random.nextGaussian();
        int result = surprise > REPORT_SURPRISE ? 1 : surprise < -REPORT_SURPRISE ? -1 : 0;
        CompanyReport report = new CompanyReport(step, ticker, result, random.nextInt(REPORT_LINES));
        stock.move(REPORT_SHARE * (stock.logFair - stock.logPrice));
        stock.fairAtReport = stock.logFair;
        addReport(report);
        return report;
    }

    /** Adds a report published outside the market's own schedule, such as a listed player company's weekly payday report. */
    void addReport(CompanyReport report) {
        reports.add(report);
        while (reports.size() > REPORTS_LENGTH) {
            reports.removeFirst();
        }
    }

    /** Oldest first. */
    public List<CompanyReport> reports() {
        return List.copyOf(reports);
    }

    /** Adds a headline that something outside the market itself is responsible for. */
    News report(String id, int direction, String... args) {
        News headline = new News(step, id, direction, List.of(args));
        addNews(List.of(headline));
        return headline;
    }

    private void addNews(List<News> fresh) {
        news.addAll(fresh);
        while (news.size() > NEWS_LENGTH) {
            news.removeFirst();
        }
    }

    /** Oldest first. */
    public List<News> news() {
        return List.copyOf(news);
    }

    public long currentStep() {
        return step;
    }

    /** Players were busy helping this company. Takes effect at the next step, with diminishing returns. */
    public void addActivity(String ticker, double amount) {
        Stock stock = stocks.get(ticker);
        if (stock != null && amount > 0) {
            stock.pendingActivity += amount;
            stock.dayActivity += amount;
        }
    }

    public double pendingActivity(String ticker) {
        Stock stock = stocks.get(ticker);
        return stock == null ? 0.0 : stock.pendingActivity;
    }

    static double activityBoost(Company company, double activity) {
        return MAX_ACTIVITY_BOOST * activity / (activity + company.activityTarget());
    }

    /** At most one headline a day, for whichever company players helped the most. */
    private void reportActivity(List<News> fresh) {
        Stock busiest = null;
        double best = ACTIVITY_HEADLINE;
        for (Stock stock : stocks.values()) {
            double hours = stock.dayActivity / stock.company.activityTarget();
            if (hours >= best) {
                busiest = stock;
                best = hours;
            }
            stock.dayActivity = 0;
        }
        if (busiest != null) {
            fresh.add(new News(step + 1, "activity_" + busiest.company.ticker().toLowerCase(Locale.ROOT), 1));
        }
    }

    public Stock stock(String ticker) {
        return stocks.get(ticker);
    }

    public Iterable<Stock> stocks() {
        return stocks.values();
    }
}
