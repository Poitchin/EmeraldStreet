package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToLongBiFunction;
import java.util.stream.Collectors;

/**
 * The market plus every player's account. It has no game dependencies, so its rules can be tested without a server.
 * The server only calls it from its main thread, so each order is atomic: two players trading in the same tick are
 * filled one after the other, and the second sees the price the first one moved.
 *
 * <p>It holds what everything shares: the market, the accounts, the ledger, the Treasury and the switches, and the codec that saves
 * them. The work is done by its parts, {@link Brokerage}, {@link Companies}, {@link Listings} and {@link TaxOffice}, and its public
 * methods hand each request to the part that does it, where its rules are documented. {@link #step} runs an hour as an ordered list of
 * {@link Phase}s.
 */
public final class Exchange {
    public static final long MAX_ORDER_SHARES = 10_000;
    public static final long MAX_BALANCE_CENTS = 1_000_000_000_000_000L;
    public static final long MAX_HOLDING = 10_000_000;
    public static final int MAX_ORDERS = 8;
    /** An order that borrows must leave the account's value at this share of its positions. */
    public static final double INITIAL_MARGIN = 0.5;
    /** Below this, the exchange starts closing positions. */
    public static final double MAINTENANCE_MARGIN = 0.25;
    public static final double WARNING_MARGIN = 0.35;
    /** What every account may borrow before it has paid anything: see {@link Brokerage#borrowLimit}. */
    public static final long BORROW_BASE_CENTS = 500 * Money.CENTS_PER_EMERALD;
    /** Charged each day on loans and on the value of shorts. */
    static final double DAILY_INTEREST = 0.003;
    public static final int DIVIDEND_INTERVAL = 7 * Market.STEPS_PER_DAY;
    /** How many different headlines a tax scandal has. */
    static final int TAX_SCANDAL_LINES = 3;

    public static final Codec<Exchange> CODEC = RecordCodecBuilder.create(i -> i.group(
            Market.CODEC.fieldOf("market").forGetter(Exchange::market),
            Codec.unboundedMap(Codec.STRING, Account.CODEC).fieldOf("accounts").forGetter(Exchange::saveAccounts),
            Winner.CODEC.optionalFieldOf("week_winner").forGetter(exchange -> Optional.ofNullable(exchange.weekWinner)),
            Ledger.CODEC.optionalFieldOf("ledger").forGetter(exchange -> Optional.of(exchange.ledger)),
            TraderDesk.CODEC.optionalFieldOf("trader_desk").forGetter(exchange -> Optional.of(exchange.desk)),
            Codec.unboundedMap(Codec.STRING, PlayerCompany.CODEC).optionalFieldOf("companies", Map.of()).forGetter(Exchange::saveCompanies),
            Codec.BOOL.optionalFieldOf("companies_enabled", true).forGetter(Exchange::companiesEnabled),
            Codec.unboundedMap(Codec.STRING, PlayerCompany.Legacy.CODEC).optionalFieldOf("company_legacies", Map.of()).forGetter(Exchange::saveLegacies),
            Treasury.CODEC.optionalFieldOf("treasury").forGetter(exchange -> Optional.of(exchange.treasury)),
            Ministry.CODEC.optionalFieldOf("ministry").forGetter(exchange -> Optional.of(exchange.ministry)),
            Pool.CODEC.optionalFieldOf("pool").forGetter(exchange -> Optional.of(exchange.pool)),
            Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("luxuries_sold", Map.of()).forGetter(exchange -> Map.copyOf(exchange.shop.sold)),
            OrderBook.CODEC.optionalFieldOf("order_book").forGetter(exchange -> Optional.of(exchange.orderBook)),
            PensionFund.CODEC.optionalFieldOf("pension_fund").forGetter(exchange -> Optional.of(exchange.pensionFund))
    ).apply(i, Exchange::load));

    public enum Result {
        OK, UNKNOWN_COMPANY, BAD_QUANTITY, TOO_LARGE, INSUFFICIENT_FUNDS, INSUFFICIENT_SHARES, WORTHLESS, LIMIT_REACHED,
        MARGIN_REQUIRED, BORROW_LIMIT, COVER_FIRST, LONG_FIRST, BAD_PRICE, TOO_MANY_ORDERS, NO_SUCH_ORDER,
        COMPANIES_DISABLED, NO_COMPANY, ALREADY_FOUNDED, UNKNOWN_BUSINESS, BAD_NAME, NAME_TAKEN, NO_SUCH_PERSON, NO_VACANCY,
        VAULT_TOO_LOW, NO_VOYAGES, UNKNOWN_DESTINATION, NO_ORDERS_NEEDED, NO_CROPS, UNKNOWN_CROP, NO_DIG, UNKNOWN_DEPTH, NO_SHELVES, UNKNOWN_GOODS, NO_VENTURE,
        REBUILDING, WONT_RETURN, NO_SUCH_REQUEST, LOANS_DISABLED, LOAN_BANNED, TREASURY_SHORT, TAX_FROZEN,
        OWN_SHARES, NO_SHORTS, NO_STANDING_ORDERS, BUYBACK_SHORT, NO_SHARES_LEFT, ALREADY_LISTED, NOT_LISTED, TOO_YOUNG, LOAN_UNPAID, BAD_TICKER, TICKER_TAKEN,
        BAD_PREMIUM, BAD_CARRY, BAD_PAYOUT, SELF_TRADE, NO_BIDS, NO_ASKS, CONTROL_FLOOR, IN_RECEIVERSHIP, FULL_SIZE, NO_SPARE, NOT_APPROACHABLE, OFFER_OPEN, BAD_OFFER, NO_SUCH_OFFER, NO_SCANDAL, SCANDAL_OPEN, NO_STRIKE, STRIKE_OPEN,
        /** Their company's owner is away, and its staff can't be approached until they're back. */
        UNAVAILABLE,
        /** The Shop doesn't sell it, or doesn't sell it to this account. */
        UNKNOWN_LUXURY,
        /** A price alert at the price the stock stands at now. */
        ALERT_AT_PRICE,
        TOO_MANY_ALERTS,
        NO_SUCH_ALERT,
        TOO_MANY_FAVOURITES,
        /** The price isn't the one the player saw, so nothing was charged. */
        PRICE_CHANGED,
        /** So many luxuries are waiting to be handed over that the Shop sells nothing more until some are collected. */
        TOO_MANY_WAITING,
        /** There's no weekly charge for that luxury to stop or start. */
        NOT_SUBSCRIBED,
        /** The account already has that weekly luxury, paid or lapsed: it's renewed, never bought twice. */
        ALREADY_SUBSCRIBED,
        /** Every one of that luxury's edition has sold. */
        SOLD_OUT,
        /** This company has already checked that candidate's references. */
        ALREADY_CHECKED,
        /** The employee is already in that role. */
        SAME_ROLE,
        /** That employee transferred roles recently and must settle in first. */
        TRANSFER_COOLDOWN,
        /** That employee is on strike or considering a rival's offer and cannot be transferred now. */
        CANNOT_TRANSFER,
        /** That employee received a bonus recently and must wait out the cooldown. */
        BONUS_COOLDOWN,
        /** That employee is currently on strike and cannot be given a bonus instead of answering the strike. */
        CANNOT_BONUS,
        /** The account has no card that's honoured, so there's nothing to cancel. */
        NO_CARD,
        /** A card is already paid for and waits to be handed over: room in the inventory first, then another. */
        CARD_WAITING,
        /** The card was cancelled or replaced, so it's refused. */
        CARD_REFUSED,
        /** A startup burns its capital, so it has nothing spare to grow with, and nobody funds scaling it. */
        STARTUP_CANT_GROW,
        /** A startup has never turned a profit, so the exchange won't list it. */
        STARTUP_CANT_LIST,
        /** A startup burns its capital, so the Ministry won't lend towards it. */
        STARTUP_CANT_BORROW,
        /** The ticker board already holds as many quotes as the wire packet carries. */
        EXCHANGE_FULL
    }

    /**
     * @param value    what the account would be left with after closing everything now, slippage and fees included. Using
     *                 the displayed price instead would let a player pump a stock with their own orders and borrow
     *                 against the result
     * @param exposure the size of all its positions at the current price
     * @param borrowed its loan plus the value of its shorts
     */
    public record Margin(long value, long exposure, long borrowed) {
        boolean below(double level) {
            return value < level * exposure;
        }
    }

    /** The most profitable account of the last full week. Its only prize is being told so. */
    public record Winner(String name, long profit) {
        static final Codec<Winner> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("name").forGetter(Winner::name),
                Codec.LONG.fieldOf("profit").forGetter(Winner::profit)
        ).apply(i, Winner::new));
    }

    final Market market;
    final Map<UUID, Account> accounts = new HashMap<>();
    Winner weekWinner;
    /** Whether {@link #weekWinner} hasn't been announced yet. */
    private boolean winnerIsNew;
    Ledger ledger = new Ledger();
    /** Each player's company, by owner. One each for now. */
    final Map<UUID, PlayerCompany> companies = new HashMap<>();
    /** An operator's switch. While off, nobody can found a company and existing ones stand still, but owners can still close them. */
    boolean companiesEnabled = true;
    boolean dormancyEnabled;
    /** What each owner's next company takes over from their last, by owner. See {@link PlayerCompany.Legacy}. */
    final Map<UUID, PlayerCompany.Legacy> legacies = new HashMap<>();
    /** The owner of each listed player company, by ticker. Not saved: it comes from the companies. */
    final Map<String, UUID> listedOwners = new HashMap<>();
    /** Policies set from outside, for tests. The Ministry's own are in {@link #ministry}. */
    List<Policy> policies = List.of();
    /** The Ministry's measures and the thermostat that chooses them. */
    Ministry ministry = new Ministry();
    /** Whether the Ministry sets policies. The server's setting, saved by whoever holds this exchange, and off in tests. */
    boolean ministryEnabled;
    /** Where tax and levies go and grants come from. A world from before it gets a new one with the starting fund. */
    Treasury treasury = Treasury.founded();
    /** Whether players' realized profit is taxed. The server's setting, saved by whoever holds this exchange, and off in tests. */
    boolean taxEnabled;
    /** Whether the Treasury lends to new companies. The server's setting, saved by whoever holds this exchange. */
    boolean loansEnabled = true;
    /** Whether the balances haven't been checked against the latest statement yet. */
    private boolean statementIsNew;
    TraderDesk desk = new TraderDesk();
    /** The ordinary hires, who aren't traders. A world from before them gets its first at the next founding or week. */
    Pool pool = new Pool();
    /** Whether NPC traders trade. The server's setting, saved by whoever holds this exchange. */
    boolean tradersEnabled;
    /** Whether NPC traders appear in the rankings and the news. */
    boolean tradersShown;
    /** Orders, margin, interest and dividends. */
    final Brokerage brokerage = new Brokerage(this);
    /** Player companies: founding, staff, offers, scandals, strikes, loans and growth, and each day's business. */
    final Companies firms = new Companies(this);
    /** Player companies' shares on the exchange. */
    final Listings listings = new Listings(this);
    /** Tax, arrears, policies and the Ministry. */
    final TaxOffice taxOffice = new TaxOffice(this);
    /** Luxuries and their weekly charges. */
    final Shop shop = new Shop(this);
    /** Player-to-player limit order book for listed player companies. */
    OrderBook orderBook = new OrderBook();
    /** Treasury-backed Ministry Pension Fund for listed player companies. */
    PensionFund pensionFund = new PensionFund();
    /** Whether the Ministry Pension Fund co-invests and posts backstop bids. Off in tests, on in {@code ExchangeData}. */
    boolean pensionFundEnabled;

    public Exchange(long seed) {
        this(new Market(seed));
        firms.topUpPool();
    }

    Exchange(Market market) {
        this.market = market;
    }

    static Exchange load(Market market, Map<String, Account> saved, Optional<Winner> winner, Optional<Ledger> ledger, Optional<TraderDesk> desk,
                                 Map<String, PlayerCompany> companies, boolean companiesEnabled, Map<String, PlayerCompany.Legacy> legacies,
                                 Optional<Treasury> treasury, Optional<Ministry> ministry, Optional<Pool> pool, Map<String, Integer> luxuriesSold,
                                 Optional<OrderBook> orderBook, Optional<PensionFund> pensionFund) {
        Exchange exchange = new Exchange(market);
        exchange.shop.sold.putAll(luxuriesSold);
        orderBook.ifPresent(found -> exchange.orderBook = found);
        pensionFund.ifPresent(found -> exchange.pensionFund = found);
        companies.forEach((id, company) -> SavedCodecs.uuid(id).ifPresent(owner -> exchange.companies.put(owner, company)));
        exchange.companies.forEach((owner, company) -> company.listing().ifPresent(listing -> exchange.listedOwners.put(listing.ticker(), owner)));
        legacies.forEach((id, legacy) -> SavedCodecs.uuid(id).ifPresent(owner -> exchange.legacies.put(owner, legacy)));
        exchange.companiesEnabled = companiesEnabled;
        exchange.weekWinner = winner.orElse(null);
        // A key that isn't a UUID was never written by the mod: drop it rather than lose the world.
        saved.forEach((id, account) -> SavedCodecs.uuid(id).ifPresent(player -> exchange.accounts.put(player, account)));
        exchange.ledger = ledger.orElseGet(() -> Ledger.opening(exchange.accounts.values()));
        desk.ifPresent(found -> exchange.desk = found);
        treasury.ifPresent(found -> exchange.treasury = found);
        ministry.ifPresent(found -> exchange.ministry = found);
        pool.ifPresent(found -> exchange.pool = found);
        // A world from before the pool gets one at once, or its companies would have nobody to hire until the week ends.
        if (pool.isEmpty()) {
            exchange.firms.topUpPool();
        }
        exchange.ministry.refresh(exchange.today());
        exchange.companies.values().forEach(company -> company.settleClock(exchange.today()));
        return exchange;
    }

    /** Makes these the news events that can happen, from the event files. An event whose company isn't listed waits until it is. */
    public void syncEvents(List<MarketEvent> events) {
        market.syncEvents(events);
    }

    /**
     * Makes these the stories that can happen, from the story files. Call it before {@link #syncCompanies}, so that a company that has
     * left takes its open story with it.
     *
     * @param complete whether every file could be read; if not, an open story whose file is missing waits rather than being dropped
     */
    public void syncStories(List<Story> stories, boolean complete) {
        market.syncStories(stories, complete);
    }

    /**
     * Brings the exchange in line with the company files. Holders of a company that has left are settled in cash, and any
     * open orders in it are cancelled. Long positions get the lower of its price and fair value and shorts pay the higher,
     * so that nobody profits from pushing a price just before a delisting they know is coming. A short can leave a debt.
     *
     * @param complete whether every company file could be read. See {@link Market#sync}
     * @return the headlines this caused
     */
    public List<News> syncCompanies(List<Company> companies, boolean complete) {
        List<News> news = new ArrayList<>();
        List<Account> everyone = accounts.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList();
        // A listed player company keeps its ticker, and a company file that wants it waits until that company closes.
        List<Company> listed = new ArrayList<>(companies.stream().filter(company -> !listedOwners.containsKey(company.ticker())).toList());
        listedOwners.forEach((ticker, owner) -> {
            PlayerCompany company = this.companies.get(owner);
            listed.add(company.listing().orElseThrow().company(company.name(), company.bookCents()));
        });
        for (Market.Delisted delisted : market.sync(listed, complete)) {
            everyone.forEach(account -> settle(account, delisted));
            news.add(market.report("delisted", -1));
        }
        for (Account account : everyone) {
            for (Market.Stock stock : market.stocks()) {
                // For saves from before costs were tracked.
                account.assumeCostIfMissing(stock.company().ticker(), stock.midCents());
            }
            if (account.weekStartUnset() && !market.hasUnresolved()) {
                account.setWeekStartProfit(profit(account));
            }
            if (account.taxUnset()) {
                // Profit from before there was a tax is never taxed.
                account.forgiveTax();
            }
        }
        listings.refreshListings();
        return news;
    }

    private void settle(Account account, Market.Delisted delisted) {
        settle(account, delisted, false);
    }

    private void settle(Account account, Market.Delisted delisted, boolean bankrupt) {
        String ticker = delisted.ticker();
        account.forgetStock(ticker);
        String orderNotice = bankrupt ? "order_bankrupt" : "order_delisted";
        for (PendingOrder order : account.orders()) {
            if (order.ticker().equals(ticker)) {
                account.removeOrder(order.id());
                account.addNotice(orderNotice, Long.toString(order.shares()), ticker);
            }
        }
        long held = account.shares(ticker);
        Ledger.Before before = Ledger.Before.of(account);
        String activity = bankrupt ? "bankrupt" : "delist";
        if (held > 0) {
            long received = held * delisted.lowCents();
            account.recordSell(ticker, held, received);
            account.recordActivity(today(), activity, received, ticker);
            account.addNotice(bankrupt ? "bankrupt_paid" : "delisted_paid", Long.toString(held), ticker, Money.format(received));
        } else if (held < 0) {
            long paid = -held * delisted.highCents();
            account.recordBuy(ticker, -held, paid);
            account.recordActivity(today(), activity, -paid, ticker);
            account.addNotice(bankrupt ? "bankrupt_owed" : "delisted_owed", Long.toString(-held), ticker, Money.format(paid));
        }
        if (bankrupt) {
            ledgerOf(account).recordBankruptcy(before, account);
        } else {
            ledgerOf(account).recordDelisting(before, account);
        }
    }

    /**
     * Liquidates any non-player company whose cumulative fair value has fallen to {@link Market#BANKRUPTCY_LOG} and
     * relists any company whose restructuring cooldown has ended. Runs at midnight, before splits.
     */
    private List<News> restructure() {
        List<News> news = new ArrayList<>();
        List<Market.Delisted> bankrupt = market.bankruptDue();
        if (!bankrupt.isEmpty()) {
            List<Account> everyone = accounts.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList();
            for (Market.Delisted delisted : bankrupt) {
                everyone.forEach(account -> settle(account, delisted, true));
                desk.forget(delisted.ticker());
                news.add(market.report("bankrupt", -1, delisted.ticker()));
            }
        }
        for (String ticker : market.relistDue()) {
            news.add(market.report("relisted", 1, ticker));
        }
        return news;
    }

    /**
     * Splits each stock that has risen to {@link Company#SPLIT_RATIO} times its starting price, and reverse splits each that has
     * fallen to one over it, so that a share stays something a player can buy and a price can still move by a cent. A split
     * changes no position's value. Shares a reverse split can't keep whole are settled like a delisting, between price and fair
     * value, so pushing a price toward a split pays nothing. Also updates visible-price creditor watch. Runs at midnight.
     */
    private List<News> splitShares() {
        List<News> news = new ArrayList<>();
        List<Account> everyone = accounts.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList();
        for (Market.Stock stock : market.stocks()) {
            for (int round = 0; round < 4; round++) {
                int direction = stock.splitDue();
                if (direction == 0) {
                    break;
                }
                String ticker = stock.company().ticker();
                int ratio = Company.SPLIT_RATIO;
                double price = stock.priceCents();
                double fair = Math.exp(stock.logFair);
                for (Account account : everyone) {
                    for (PendingOrder order : account.orders()) {
                        if (order.ticker().equals(ticker)) {
                            account.removeOrder(order.id());
                            account.addNotice("order_split", Long.toString(order.shares()), ticker);
                        }
                    }
                    long held = account.shares(ticker);
                    long left = direction < 0 ? held % ratio : 0;
                    if (left != 0) {
                        Ledger.Before before = Ledger.Before.of(account);
                        long count = Math.abs(left);
                        long cents = left > 0 ? (long) Math.floor(count * Math.min(price, fair)) : (long) Math.ceil(count * Math.max(price, fair));
                        account.settleFraction(ticker, count, cents);
                        ledgerOf(account).recordSplit(before, account);
                        account.addNotice(left > 0 ? "split_fraction_paid" : "split_fraction_owed", Long.toString(count), ticker, Money.format(cents));
                    }
                    account.splitShares(ticker, direction, ratio);
                    if (held > 0) {
                        account.addAchievement(direction > 0 ? Achievements.TO_THE_MOON : Achievements.BAGHOLDER);
                    }
                    if (held != 0) {
                        account.addNotice(direction > 0 ? "split" : "reverse_split", ticker, Long.toString(Math.abs(account.shares(ticker))));
                    }
                }
                stock.split(direction, market.currentStep());
                desk.split(ticker, direction);
                news.add(market.report(direction > 0 ? "split" : "reverse_split", direction, ticker, Integer.toString(ratio)));
            }
            if (stock.updateDistress()) {
                news.add(market.report("distressed", -1, stock.company().ticker()));
            }
        }
        return news;
    }

    private Map<String, PlayerCompany> saveCompanies() {
        return companies.entrySet().stream().collect(Collectors.toMap(e -> e.getKey().toString(), Map.Entry::getValue));
    }

    private Map<String, Account> saveAccounts() {
        return accounts.entrySet().stream().collect(Collectors.toMap(e -> e.getKey().toString(), Map.Entry::getValue));
    }

    public Market market() {
        return market;
    }

    /** A trader's made-up money must never count as a player's deposit, so each kind of account has its own book. */
    Ledger ledgerOf(Account account) {
        return account.isTrader() ? desk.book() : ledger;
    }

    public List<Trader> traders() {
        return desk.traders();
    }

    /** What the traders have been handed and what they've done with it. Only ever money inside the exchange. */
    public Ledger traderBook() {
        return desk.book();
    }

    public boolean tradersEnabled() {
        return tradersEnabled;
    }

    public boolean tradersShown() {
        return tradersShown;
    }

    /** A trader that's been turned off has gone home, so it doesn't appear anywhere either. */
    private boolean tradersVisible() {
        return tradersEnabled && tradersShown;
    }

    /** Whether this account is a trader that nobody should see: all of them while they're hidden, and any that has retired. */
    private boolean unseen(UUID id, Account account) {
        return account.isTrader() && (!tradersVisible() || desk.retired(id));
    }

    /**
     * Takes the server's trader files. Until this is called no trader is hired. New files are hired at once while traders are on,
     * so that a new world has staff to hire before its first hour of trading.
     *
     * @param profiles every file by its ID, disabled ones included, in the order to hire them
     * @param complete false if any file couldn't be read, so that no trader retires because of the error
     */
    public void syncTraders(Map<String, TraderProfile> profiles, boolean complete) {
        desk.sync(this, profiles, complete);
        if (tradersEnabled) {
            desk.hireNew(this);
        }
    }

    /** Whether this trader has no file any more, or a disabled one, and is closing what it holds. */
    public boolean retired(Trader trader) {
        return desk.retired(trader);
    }

    /**
     * @param enabled false makes them close what they hold and then stop
     * @param shown   false keeps them out of the rankings and the news, while they carry on trading
     */
    public void setTraders(boolean enabled, boolean shown) {
        tradersEnabled = enabled;
        tradersShown = shown;
        if (enabled) {
            desk.hireNew(this);
        }
    }

    /** Gives a trader money that doesn't exist. It has no way to ever become real emeralds, since nobody can withdraw for it. */
    void stakeTrader(Account account, long cents) {
        account.addBalance(cents);
        desk.book().add(Ledger.Line.DEPOSITED, cents);
    }

    /** Whether this player has ever had an account opened, without opening one. */
    public boolean hasAccount(UUID player) {
        return accounts.containsKey(player);
    }

    public Account account(UUID player) {
        return accounts.computeIfAbsent(player, id -> new Account());
    }

    public long depositRoom(UUID player) {
        return brokerage.depositRoom(player);
    }

    public Margin margin(UUID player) {
        return brokerage.margin(player);
    }

    public void deposit(UUID player, long emeralds) {
        brokerage.deposit(player, emeralds);
    }

    public long withdraw(UUID player, long emeralds) {
        return brokerage.withdraw(player, emeralds);
    }

    public Result buy(UUID player, String ticker, long shares) {
        return brokerage.buy(player, ticker, shares);
    }

    public Result marginBuy(UUID player, String ticker, long shares) {
        return brokerage.marginBuy(player, ticker, shares);
    }

    public Result sellShort(UUID player, String ticker, long shares) {
        return brokerage.sellShort(player, ticker, shares);
    }

    public static long borrowLimit(Account account) {
        return Brokerage.borrowLimit(account);
    }

    public Result placeOrder(UUID player, PendingOrder.Type type, String ticker, long shares, long triggerCents) {
        return brokerage.placeOrder(player, type, ticker, shares, triggerCents);
    }

    public Result cancelOrder(UUID player, long id) {
        return brokerage.cancelOrder(player, id);
    }

    /**
     * Sets an alert on this stock at this price, rising or falling as the price must go from where it stands now. Refused at the price
     * itself, where it would go off at once, and past {@link Account#MAX_ALERTS}.
     */
    public Result setAlert(UUID player, String ticker, long cents) {
        Market.Stock stock = market.stock(ticker);
        if (stock == null) {
            return Result.UNKNOWN_COMPANY;
        }
        if (cents < Market.MIN_CENTS || cents > Market.MAX_CENTS) {
            return Result.BAD_PRICE;
        }
        long now = stock.midCents();
        if (cents == now) {
            return Result.ALERT_AT_PRICE;
        }
        Account account = account(player);
        if (account.alerts().size() >= Account.MAX_ALERTS) {
            return Result.TOO_MANY_ALERTS;
        }
        account.addAlert(new PriceAlert(ticker, cents, cents > now));
        return Result.OK;
    }

    public Result clearAlert(UUID player, String ticker, long cents) {
        return account(player).removeAlert(ticker, cents) ? Result.OK : Result.NO_SUCH_ALERT;
    }

    /** Stars a listed stock in the player's Market list, or takes its star away, which works for any ticker. */
    public Result setFavourite(UUID player, String ticker, boolean starred) {
        if (starred && market.stock(ticker) == null) {
            return Result.UNKNOWN_COMPANY;
        }
        return account(player).setFavourite(ticker, starred) ? Result.OK : Result.TOO_MANY_FAVOURITES;
    }

    /**
     * Moves everything forward one hour and returns the new headlines. Orders only fill and margin calls only happen while
     * the market is open. Accounts are visited in a fixed order, so a reloaded world behaves the same.
     */
    public List<News> step(boolean marketOpen) {
        Hour hour = new Hour(marketOpen);
        for (Phase phase : PHASES) {
            if (phase.when().test(this, hour)) {
                phase.run().accept(this, hour);
            }
        }
        return hour.news;
    }

    /** What an hour's phases share: whether the market is open, the headlines so far, and everyone, once the traders have traded. */
    static final class Hour {
        final boolean marketOpen;
        final List<News> news = new ArrayList<>();
        /** Every account in a fixed order, as it was once the traders had traded. Later phases of the hour use this same list. */
        List<Account> everyone = List.of();

        Hour(boolean marketOpen) {
            this.marketOpen = marketOpen;
        }
    }

    /** A part of an hour, which runs when its condition holds, after every phase before it. */
    record Phase(String name, BiPredicate<Exchange, Hour> when, BiConsumer<Exchange, Hour> run) {
    }

    private static final BiPredicate<Exchange, Hour> ALWAYS = (exchange, hour) -> true;
    private static final BiPredicate<Exchange, Hour> OPEN = (exchange, hour) -> hour.marketOpen;
    private static final BiPredicate<Exchange, Hour> RESOLVED = (exchange, hour) -> !exchange.market.hasUnresolved();
    private static final BiPredicate<Exchange, Hour> MIDNIGHT = (exchange, hour) -> exchange.market.currentStep() % Market.STEPS_PER_DAY == 0;
    private static final BiPredicate<Exchange, Hour> WEEK_END = (exchange, hour) -> exchange.market.currentStep() % DIVIDEND_INTERVAL == 0;

    /**
     * An hour, in order. Much depends on the order: interest is charged before a company's day, dividends are paid just after the
     * week ends and before tax is collected, and the ledger's statement comes last, once everything that moves money has.
     */
    static final List<Phase> PHASES = List.of(
            new Phase("prices", ALWAYS, (exchange, hour) -> hour.news.addAll(exchange.market.step())),
            new Phase("restructuring", MIDNIGHT, (exchange, hour) -> hour.news.addAll(exchange.restructure())),
            new Phase("splits", MIDNIGHT, (exchange, hour) -> hour.news.addAll(exchange.splitShares())),
            new Phase("reports", OPEN, (exchange, hour) -> exchange.market.publishReports()),
            // A story's verdict waits for the open, as a report does, so nobody misses one overnight.
            new Phase("stories", OPEN, (exchange, hour) -> hour.news.addAll(exchange.market.endStories())),
            new Phase("traders", OPEN.and(RESOLVED), (exchange, hour) -> exchange.desk.trade(exchange, exchange.tradersEnabled, exchange.tradersVisible())),
            new Phase("arrears and prices seen", ALWAYS, (exchange, hour) -> {
                hour.everyone = exchange.sortedAccounts().stream().map(Map.Entry::getValue).toList();
                for (Account account : hour.everyone) {
                    account.settleArrears();
                    for (Market.Stock stock : exchange.market.stocks()) {
                        account.notePrice(stock.company().ticker(), stock.midCents());
                    }
                }
            }),
            // Every hour, open or shut, since prices move either way; after the traders, so an alert hears the hour's last price.
            new Phase("price alerts", ALWAYS, (exchange, hour) -> hour.everyone.forEach(account -> account.checkAlerts(exchange.market))),
            new Phase("orders", OPEN, (exchange, hour) -> exchange.sortedAccounts()
                    .forEach(entry -> exchange.brokerage.fillOrders(entry.getKey(), entry.getValue()))),
            new Phase("margin calls", RESOLVED, (exchange, hour) -> exchange.sortedAccounts()
                    .forEach(entry -> exchange.brokerage.checkMargin(entry.getKey(), entry.getValue(), hour.marketOpen))),
            new Phase("weekly charges", ALWAYS, (exchange, hour) -> exchange.shop.chargeWeeks()),
            new Phase("ministry", MIDNIGHT.and((exchange, hour) -> exchange.ministryEnabled), (exchange, hour) -> exchange.taxOffice.runMinistry(hour.news)),
            new Phase("interest", MIDNIGHT, (exchange, hour) -> hour.everyone.forEach(exchange.brokerage::chargeInterest)),
            new Phase("companies", MIDNIGHT, (exchange, hour) -> exchange.firms.runCompanies(exchange.today(), hour.news)),
            new Phase("pool's day", MIDNIGHT, (exchange, hour) -> exchange.pool.spendDay()),
            new Phase("listings", MIDNIGHT, (exchange, hour) -> exchange.listings.refreshListings()),
            new Phase("pension fund", MIDNIGHT, (exchange, hour) -> exchange.pensionFund.runDay(exchange)),
            new Phase("pool top-up", WEEK_END, (exchange, hour) -> exchange.firms.topUpPool()),
            new Phase("week's end", WEEK_END, (exchange, hour) -> exchange.closeWeek()),
            new Phase("dividends", WEEK_END, (exchange, hour) -> {
                hour.everyone.forEach(exchange.brokerage::payDividends);
                hour.news.add(exchange.market.report("dividends", 0));
            }),
            new Phase("tax", WEEK_END, (exchange, hour) -> hour.everyone.forEach(account -> exchange.taxOffice.collectTax(account, hour.news))),
            new Phase("statement", WEEK_END, (exchange, hour) -> {
                String minister = exchange.ledger.publish(exchange.audit()).minister();
                exchange.statementIsNew = true;
                hour.news.add(exchange.market.report(minister, Ledger.ministerDirection(minister)));
            }),
            // After everything that writes a notice, so that each is dated by the hour it happened in, for the Inbox.
            new Phase("notices dated", ALWAYS, (exchange, hour) -> exchange.accounts.values()
                    .forEach(account -> account.dateNotices(exchange.market.currentStep()))));

    /** Every account by its owner, in a fixed order, so that a reloaded world behaves the same. */
    List<Map.Entry<UUID, Account>> sortedAccounts() {
        return accounts.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList();
    }

    public long taxOwed(Account account) {
        return taxOffice.taxOwed(account);
    }

    public long corporateTaxOwed(Account account) {
        return taxOffice.corporateTaxOwed(account);
    }

    public Result sell(UUID player, String ticker, long shares) {
        return brokerage.sell(player, ticker, shares);
    }

    /**
     * Everything this account has made or lost: closed trades, dividends and interest, plus what closing its positions now
     * would make after slippage and fees. Deposits and withdrawals don't change it, and pumping a stock with your own
     * orders can only lower it.
     */
    long profit(Account account) {
        return brokerage.margin(account).value() - account.balance() - account.totalCost() + account.realized() - account.taxPaid() - account.finesPaid();
    }

    private long weekProfit(Account account) {
        return account.weekStartUnset() ? 0 : profit(account) - account.weekStartProfit();
    }

    private boolean isActiveAccount(UUID id, Account account) {
        return account.isActive() || orderBook.escrowedCash(id) > 0;
    }

    /** Names the week's best account and starts everyone's next week from where they stand. */
    private void closeWeek() {
        if (market.hasUnresolved()) {
            return;
        }
        List<Map.Entry<UUID, Account>> active = accounts.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .filter(entry -> isActiveAccount(entry.getKey(), entry.getValue())).toList();
        List<Account> everyone = active.stream().map(Map.Entry::getValue).toList();
        Winner best = null;
        Account bestAccount = null;
        for (Map.Entry<UUID, Account> entry : active) {
            Account account = entry.getValue();
            long profit = weekProfit(account);
            if (unseen(entry.getKey(), account)) {
                continue;
            }
            if (profit > 0 && (best == null || profit > best.profit())) {
                best = new Winner(account.name(), profit);
                bestAccount = account;
            }
        }
        weekWinner = best;
        winnerIsNew = best != null;
        if (bestAccount != null) {
            bestAccount.addAchievement(Achievements.EMPLOYEE_OF_THE_WEEK);
            if (!bestAccount.isTrader()) {
                // A trader has nobody to hand a trophy to; a player claims theirs from the Rankings board if they want it.
                bestAccount.awardTrophy(Keepsake.trophy(bestAccount.name(), market.currentStep() / DIVIDEND_INTERVAL));
            }
        }
        if (tradersEnabled) {
            Account winner = bestAccount;
            desk.closeWeek(trader -> weekProfit(account(trader.id())), trader -> account(trader.id()) == winner);
        }
        everyone.forEach(account -> account.setWeekStartProfit(profit(account)));
    }

    // Player companies. Every emerald that moves between an account and a vault, or in or out of one, has a ledger line.

    public Optional<PlayerCompany> company(UUID owner) {
        return Optional.ofNullable(companies.get(owner));
    }

    /**
     * What waits for the owner's answer, read from the state and never from the notices, so it clears itself once they answer or the
     * deadline passes. The Boardroom answers camps, scandals and strikes, and the Hiring app raise requests and tempting offers.
     */
    public record Waiting(int camps, int scandals, int strikes, int raises, int tempted) {
        public static final Waiting NONE = new Waiting(0, 0, 0, 0, 0);

        public int boardroom() {
            return camps + scandals + strikes;
        }

        public int hiring() {
            return raises + tempted;
        }

        public int total() {
            return boardroom() + hiring();
        }
    }

    public Waiting waiting(UUID owner) {
        PlayerCompany company = companies.get(owner);
        if (company == null) {
            return Waiting.NONE;
        }
        int camps = company.decision(Voyage.class).filter(Voyage::awaitingOrders).filter(voyage -> !voyage.ordered()).isPresent() ? 1 : 0;
        int scandals = company.scandal().filter(scandal -> scandal.answer() == Scandal.NO_ANSWER).isPresent() ? 1 : 0;
        int strikes = company.strike().filter(strike -> strike.answer() == Staff.NO_ANSWER).isPresent() ? 1 : 0;
        int raises = 0;
        int tempted = 0;
        for (Staff person : company.staff()) {
            Optional<Offer> offer = offerFor(person.person()).filter(Offer::tempted).filter(o -> o.employer().equals(owner));
            if (offer.isPresent()) {
                // A tempting offer withdraws any raise request, and the same buttons answer it.
                tempted += offer.get().answer() == Offer.NO_ANSWER ? 1 : 0;
            } else if (person.requestCents() > 0 && person.answer() == Staff.NO_ANSWER) {
                raises++;
            }
        }
        return new Waiting(camps, scandals, strikes, raises, tempted);
    }

    /** Every player company, by owner, for operators. */
    public Map<UUID, PlayerCompany> companies() {
        return Collections.unmodifiableMap(companies);
    }

    public boolean companiesEnabled() {
        return companiesEnabled;
    }

    public void setCompaniesEnabled(boolean enabled) {
        companiesEnabled = enabled;
    }

    /** Whether a private company only runs on days its owner was online. Off unless turned on, like tax, so that tests stay put. */
    public boolean dormancyEnabled() {
        return dormancyEnabled;
    }

    public void setDormancyEnabled(boolean enabled) {
        dormancyEnabled = enabled;
    }

    public void markSeen(UUID player) {
        firms.markSeen(player);
    }

    public boolean dormant(UUID owner) {
        return firms.dormant(owner);
    }

    /** Whether one order may be for this many shares. */
    static boolean validShares(long shares) {
        return shares > 0 && shares <= MAX_ORDER_SHARES;
    }

    /** What {@code action} returns for the owner's company, or {@link Result#NO_COMPANY} if they have none. */
    Result withCompany(UUID owner, Function<PlayerCompany, Result> action) {
        PlayerCompany company = companies.get(owner);
        return company == null ? Result.NO_COMPANY : action.apply(company);
    }

    /** The day number the market is on. */
    public long today() {
        return market.currentStep() / Market.STEPS_PER_DAY;
    }

    /** The week it is, counted the way weeks end ({@link #DIVIDEND_INTERVAL}): a weekly charge pays for one of these. */
    public long week() {
        return market.currentStep() / DIVIDEND_INTERVAL;
    }

    /** Makes these what the Shop sells, from the luxury files. What players already bought, and their weekly charges, stay as they are. */
    public void syncLuxuries(List<Luxury> luxuries) {
        shop.sync(luxuries);
    }

    /** What the Shop sells, in the files' order. */
    public List<Luxury> luxuries() {
        return shop.catalogue();
    }

    public Optional<Luxury> luxury(String id) {
        return shop.luxury(id);
    }

    /** What the next one of this luxury costs: its listed price, raised for each one of its edition already sold. */
    public long luxuryPrice(Luxury luxury) {
        return shop.price(luxury);
    }

    /** What the next of this luxury costs with any luxury tax in force on top, as the Shop shows it and a purchase must match. */
    public long luxuryTotal(Luxury luxury) {
        return shop.total(luxury);
    }

    /** What the policies in force would add on top of a luxury, or of a week of one, costing this much. */
    public long luxuryTax(long cents) {
        return taxOffice.luxuryLevy(cents);
    }

    /** How many of this luxury's edition are still to sell, or -1 if it has none. */
    public int luxuriesLeft(Luxury luxury) {
        return shop.left(luxury);
    }

    /** How many of this luxury's edition have sold on this server. */
    public int luxuriesSold(Luxury luxury) {
        return shop.sold(luxury);
    }

    /**
     * Buys a luxury at the price the player saw, luxury tax included ({@link #luxuryTotal}), from what they could withdraw, never
     * borrowing. The money is gone, on {@link Ledger.Line#LUXURIES} and the tax on {@link Ledger.Line#POLICY_LEVIES}, and the luxury waits in {@link Account#luxuriesOwed} for the server to hand over.
     */
    public Result buyLuxury(UUID player, String id, long seenCents) {
        return shop.buy(player, id, seenCents);
    }

    /**
     * What could leave this player's account now, in cents: what a withdrawal could take before it's rounded down to whole emeralds. The
     * balance less tax set aside, what stands behind shorts, a cover-up's risk and any gap between a company's vault and its loan.
     */
    public long freeToWithdraw(UUID player) {
        return Math.max(0, brokerage.withdrawable(player, account(player)) - firms.loanGap(player));
    }

    /**
     * Orders the account a bank card for {@link Brokerage#CARD_FEE_CENTS}, from what they could withdraw, never borrowing. A card already
     * issued is replaced: its number is bumped, so the old one is refused from now on. The new card waits in {@link Account#card()} for the
     * server to hand over. The fee is gone, on {@link Ledger.Line#CARD_FEES}.
     */
    public Result orderCard(UUID player) {
        return orderCard(player, Account.Card.FIRST_DESIGN);
    }

    /** Orders a card in this look; a replacement takes the new look too. */
    public Result orderCard(UUID player, String design) {
        return brokerage.orderCard(player, design);
    }

    /** What a bank card costs now: {@link Brokerage#CARD_FEE_CENTS}, and any levy the Ministry puts on top. */
    public long cardFee() {
        return Brokerage.CARD_FEE_CENTS + taxOffice.spendLevy(Policy.Flow.CARD_FEE, Brokerage.CARD_FEE_CENTS);
    }

    /** Cancels the account's card, at once and free: no card of theirs is honoured until they order another. */
    public Result cancelCard(UUID player) {
        return brokerage.cancelCard(player);
    }

    /**
     * Pays whole emeralds from {@code owner}'s account for a trade with a villager, presented by {@code holder} on the card numbered
     * {@code number}: only from what the owner could withdraw, as a withdrawal, on {@link Ledger.Line#WITHDRAWN} and
     * {@link Ledger.Line#CARD_PAYMENTS}. The owner is told when someone else presented it. Opens no account.
     */
    public Result payByCard(UUID owner, int number, UUID holder, String holderName, long emeralds) {
        return brokerage.payByCard(owner, number, holder, holderName, emeralds);
    }

    /**
     * How many whole emeralds the card numbered {@code number} could pay from {@code owner}'s account now, or -1 if that card is
     * refused: cancelled, replaced, or never issued. Changes nothing, and opens no account.
     */
    public long cardRoom(UUID owner, int number) {
        return brokerage.cardRoom(owner, number);
    }

    /** The daily limits an owner can set on their cards, in whole emeralds; 0 is none. */
    public static final java.util.List<Long> CARD_LIMITS = Brokerage.CARD_LIMITS;

    /**
     * Sets how many whole emeralds a day the account's cards may spend, one of {@link #CARD_LIMITS}, 0 for none. Kept across replacements,
     * since it's the owner's rule, not the card's. Changes no balance.
     */
    public Result setCardLimit(UUID player, long emeraldsPerDay) {
        return brokerage.setCardLimit(player, emeraldsPerDay);
    }

    /** What the owner's cards may still spend today under their daily limit, or {@link Long#MAX_VALUE} with none. Opens no account. */
    public long cardLimitLeft(UUID owner) {
        return hasAccount(owner) ? account(owner).cardUse().leftOn(today()) : Long.MAX_VALUE;
    }

    /** What this player could spend in the Shop now: what they could withdraw, less any gap between a company's vault and its loan. */
    public long luxuryRoom(UUID player) {
        return shop.spendable(player, account(player));
    }

    /** Cancels a luxury's weekly charge after the week already paid, or starts it again, paying for this week if it isn't paid. */
    public Result setLuxuryRenewing(UUID player, String id, boolean renew) {
        return shop.setRenewing(player, id, renew);
    }

    /** A policy's holder died: settles or declines their claim, in goods, never money. See {@link Shop#claim}. */
    public Claim claimCover(UUID player, String luxury, String exclusion, String lost, String paid) {
        // Opens no account: a player who never used the exchange holds no policy.
        return accounts.containsKey(player) ? shop.claim(player, luxury, exclusion, lost, paid) : Claim.NOT_INSURED;
    }

    /**
     * Whether this player's weekly charge for this luxury is paid for this week: the Emerald Club's mark asks, for each
     * player online, each second. Opens no account, since a player online might never have used the exchange.
     */
    public boolean luxuryPaidUp(UUID player, String id) {
        Account account = accounts.get(player);
        return account != null && account.subscription(id).filter(subscription -> subscription.active(week())).isPresent();
    }

    public static boolean validName(String name) {
        return Companies.validName(name);
    }

    public Result foundCompany(UUID owner, String typeId, String name, boolean borrow) {
        return firms.foundCompany(owner, typeId, name, borrow);
    }

    public List<Person> applicants() {
        return firms.applicants();
    }

    public Person person(UUID id) {
        return firms.person(id);
    }

    /** The ID clients know this person by, which tells them nothing. Every packet that names someone sends this, never their own. */
    public UUID shownId(UUID personId) {
        return firms.shownId(personId);
    }

    /** The own ID of whoever clients know by {@code shown}, if there is such a person. */
    public Optional<UUID> personShownAs(UUID shown) {
        return firms.personShownAs(shown);
    }

    /** Server-side employment history for this person. */
    public Pool.Career career(UUID id) {
        return firms.career(id);
    }

    /** The hiring pool, for tests. */
    Pool pool() {
        return pool;
    }

    public Staff applicant(UUID owner, Person person, Staff.Role role) {
        return firms.applicant(owner, person, role);
    }

    public Result hire(UUID owner, UUID personId, Staff.Role role) {
        return firms.hire(owner, personId, role);
    }

    public Result fire(UUID owner, UUID personId) {
        return firms.fire(owner, personId);
    }

    public Result checkReference(UUID owner, UUID personId) {
        return firms.checkReference(owner, personId);
    }

    public Optional<Staff.Reference> reference(UUID owner, UUID personId) {
        return firms.reference(owner, personId);
    }

    public Result transferRole(UUID owner, UUID personId, Staff.Role newRole) {
        return firms.transferRole(owner, personId, newRole);
    }

    public Result payBonus(UUID owner, UUID personId) {
        return firms.payBonus(owner, personId);
    }

    public Result answerRaise(UUID owner, UUID personId, boolean grant, long cents) {
        return firms.answerRaise(owner, personId, grant, cents);
    }

    /**
     * Someone working at another player's company, as a rival sees them: who they are, where they work and whether they can be
     * approached now. Their pay, mood and reviews stay with their employer.
     */
    public record Employed(Person person, UUID employerOwner, PlayerCompany employer, Staff staff) {
    }

    public List<Employed> rivalStaff(UUID owner) {
        return firms.rivalStaff(owner);
    }

    public Optional<Offer> offerFor(UUID trader) {
        return firms.offerFor(trader);
    }

    public Optional<PlayerCompany> offeredBy(UUID trader) {
        return firms.offeredBy(trader);
    }

    public Result makeOffer(UUID owner, UUID personId, Staff.Role role, long payCents) {
        return firms.makeOffer(owner, personId, role, payCents);
    }

    public Result answerOffer(UUID owner, UUID personId, boolean match, long payCents) {
        return firms.answerOffer(owner, personId, match, payCents);
    }

    public Result answerStrike(UUID owner, boolean grant) {
        return firms.answerStrike(owner, grant);
    }

    public Result forceStrike(UUID owner) {
        return firms.forceStrike(owner);
    }

    public Result answerScandal(UUID owner, int answer) {
        return firms.answerScandal(owner, answer);
    }

    public Result forceScandal(UUID owner) {
        return firms.forceScandal(owner);
    }

    public List<Scandal.CoverUp> coverUps(UUID owner) {
        return firms.coverUps(owner);
    }

    int knowerMood(UUID owner, Scandal.CoverUp coverUp) {
        return firms.knowerMood(owner, coverUp);
    }

    public long fundCompany(UUID owner, long emeralds) {
        return firms.fundCompany(owner, emeralds);
    }

    public long takeCompanyProfit(UUID owner) {
        return firms.takeCompanyProfit(owner);
    }

    public long takeCompanyProfit(UUID owner, long wantedCents) {
        return firms.takeCompanyProfit(owner, wantedCents);
    }

    public Result decide(UUID owner, Decision.Choice choice) {
        return firms.decide(owner, choice);
    }

    public Result closeCompany(UUID owner) {
        return firms.closeCompany(owner);
    }

    public Result goPublic(UUID owner, String ticker, int premiumPercent, int carryPercent) {
        return listings.goPublic(owner, ticker, premiumPercent, carryPercent);
    }

    public Result goPublic(UUID owner, String ticker, int premiumPercent, int carryPercent, int payoutPercent) {
        return listings.goPublic(owner, ticker, premiumPercent, carryPercent, payoutPercent);
    }

    public static long listingFee(PlayerCompany company) {
        return Listings.listingFee(company);
    }

    public static long takePrivateCost(PlayerCompany company) {
        return Listings.takePrivateCost(company);
    }

    public Result takePrivate(UUID owner) {
        return listings.takePrivate(owner);
    }

    /** Public accounts holding shares in this listed ticker, in a fixed order. */
    public List<Account> holders(String ticker) {
        return listings.holders(ticker);
    }

    public Result setIssuePremium(UUID owner, int premiumPercent) {
        return listings.setIssuePremium(owner, premiumPercent);
    }

    public Result setCarry(UUID owner, int carryPercent) {
        return listings.setCarry(owner, carryPercent);
    }

    public Result setOffering(UUID owner, long shares) {
        return listings.setOffering(owner, shares);
    }

    public Result setDividendPolicy(UUID owner, int payoutPercent) {
        return listings.setDividendPolicy(owner, payoutPercent);
    }

    public Result placeBookOrder(UUID player, String ticker, boolean buy, long shares, long priceCents) {
        return listings.placeBookOrder(player, ticker, buy, shares, priceCents);
    }

    public Result cancelBookOrder(UUID player, long orderId) {
        return listings.cancelBookOrder(player, orderId);
    }

    public Result buyback(UUID owner, long maxCents) {
        return listings.buyback(owner, maxCents);
    }

    /** Redeems public shares of a listed company in Receivership directly from its vault at exact book value per share. */
    public Result redeemReceivership(UUID player, String ticker, long shares) {
        return listings.redeemReceivership(player, ticker, shares);
    }

    public OrderBook orderBook() {
        return orderBook;
    }

    public PensionFund pensionFund() {
        return pensionFund;
    }

    public boolean pensionFundEnabled() {
        return pensionFundEnabled;
    }

    public void setPensionFundEnabled(boolean enabled) {
        pensionFundEnabled = enabled;
    }

    public static long growthRoomCents(PlayerCompany company) {
        return Companies.growthRoomCents(company);
    }

    public Result expandCompany(UUID owner, long cents) {
        return firms.expandCompany(owner, cents);
    }

    public Optional<PlayerCompany> listedCompany(String ticker) {
        return listings.listedCompany(ticker);
    }

    public Optional<UUID> listedOwner(String ticker) {
        return listings.listedOwner(ticker);
    }

    public long loanGap(UUID owner) {
        return firms.loanGap(owner);
    }

    public void forgetCompanyHistory(UUID owner) {
        firms.forgetCompanyHistory(owner);
    }

    private Map<String, PlayerCompany.Legacy> saveLegacies() {
        Map<String, PlayerCompany.Legacy> saved = new HashMap<>();
        legacies.forEach((owner, legacy) -> saved.put(owner.toString(), legacy));
        return saved;
    }

    public Ledger ledger() {
        return ledger;
    }

    /** The government policies in force, applied in order to every cost and payout. See {@link Policy}. */
    public List<Policy> policies() {
        return policies;
    }

    public void setPolicies(List<Policy> policies) {
        this.policies = List.copyOf(policies);
    }

    public Ministry ministry() {
        return ministry;
    }

    public boolean ministryEnabled() {
        return ministryEnabled;
    }

    /** Turns the Ministry's policies on or off. Turning them off repeals everything announced or in force. */
    public void setMinistryEnabled(boolean enabled) {
        if (!enabled) {
            ministry.repealAll();
        }
        ministryEnabled = enabled;
    }

    public News enact(Ministry.Measure measure) {
        return taxOffice.enact(measure);
    }

    /** Makes an event happen now, for operators: {@link Market#trigger}. Returns the headline, or null if there is no such event. */
    public News triggerEvent(String id) {
        return market.trigger(id);
    }

    /** Makes a template event happen for a specific company now, for operators: {@link Market#trigger(String, String)}. */
    public News triggerEvent(String id, String ticker) {
        return market.trigger(id, ticker);
    }

    /** Opens a story now, for operators: {@link Market#startStory}. Returns the headline, or null if it can't open. */
    public News startStory(String id) {
        return market.startStory(id);
    }

    /** Ends an open story now, for operators: {@link Market#endStory}. Returns the headline, or null if it can't end so. */
    public News endStory(String id, String endingId) {
        return market.endStory(id, endingId);
    }

    /** Makes a company report now, for operators: {@link Market#reportNow}. Returns false if there is no such company. */
    public boolean reportNow(String ticker) {
        return market.reportNow(ticker) != null;
    }

    public Treasury treasury() {
        return treasury;
    }

    public boolean taxEnabled() {
        return taxEnabled;
    }

    public long loansOutstanding() {
        return firms.loansOutstanding();
    }

    public long loanBanDays(UUID owner) {
        return firms.loanBanDays(owner);
    }

    public boolean loansEnabled() {
        return loansEnabled;
    }

    /** Turns new small business loans on or off. Loans already made are repaid as usual. */
    public void setLoansEnabled(boolean enabled) {
        loansEnabled = enabled;
    }

    /** Turns tax on or off. Turning it on taxes what was realized since the last tax day, as it would have been anyway. */
    public void setTaxEnabled(boolean enabled) {
        taxEnabled = enabled;
    }

    /** What the exchange would owe if everyone closed everything now. It values every account, so don't call it every tick. */
    public Ledger.Audit audit() {
        List<Account> players = accounts.values().stream().filter(account -> !account.isTrader()).toList();
        long cash = players.stream().mapToLong(Account::balance).sum();
        if (market.hasUnresolved()) {
            return new Ledger.Audit(false, cash, 0, 0, 0);
        }
        long total = 0;
        long debts = 0;
        for (Account account : players) {
            long value = brokerage.margin(account).value();
            total += value;
            debts += Math.max(0, -value);
        }
        // A vault is owed to its owner in the end, less any loan, which goes back to the Treasury, so it counts like a position. The public's
        // part of a listed company's is in their positions already. Escrowed bid cash is held in the order book and returned if cancelled.
        long vaults = companies.values().stream().mapToLong(company -> Companies.ownersPart(company, Math.max(0, company.vaultCents() - company.loanCents()))).sum();
        long escrowed = orderBook.totalEscrowedCash();
        return new Ledger.Audit(true, cash, total - cash + vaults + escrowed, debts, total + debts + vaults + escrowed);
    }

    /**
     * How far the sums of all balances are from what the players' ledger and the traders' book say they should be, plus how far
     * the Treasury is from what the players' ledger says went in and out of it, companies' vaults from {@link Ledger.Line#IN_COMPANIES},
     * escrowed bids from {@link Ledger.Line#IN_ORDER_BOOK}, and companies' loans from what was lent. Anything
     * but 0 means that some money moved without a ledger line. It's only reported, because correcting it would hide the bug.
     */
    public long ledgerMismatch() {
        long players = accounts.values().stream().filter(account -> !account.isTrader()).mapToLong(Account::balance).sum();
        long traders = accounts.values().stream().filter(Account::isTrader).mapToLong(Account::balance).sum();
        long vaults = companies.values().stream().mapToLong(PlayerCompany::vaultCents).sum();
        long loans = firms.loansOutstanding();
        long escrowed = orderBook.totalEscrowedCash();
        return Math.abs(players - ledger.expectedBalances()) + Math.abs(traders - desk.book().expectedBalances())
                + Math.abs(treasury.balance() - treasury.expected(ledger)) + Math.abs(vaults - ledger.total(Ledger.Line.IN_COMPANIES))
                + Math.abs(loans - ledger.expectedLoans()) + Math.abs(escrowed - ledger.total(Ledger.Line.IN_ORDER_BOOK));
    }

    /**
     * How far the wages that left vaults are from what the traders' book says arrived: in traders' accounts, or with someone from the
     * pool. Anything but 0 means wages went somewhere without a line.
     */
    public long wagesMismatch() {
        return Math.abs(ledger.total(Ledger.Line.COMPANY_WAGES) - desk.book().total(Ledger.Line.WAGES_EARNED) - desk.book().total(Ledger.Line.HIRED_WAGES));
    }

    /** Whether a statement has been published since this was last asked. */
    public boolean takeNewStatement() {
        boolean fresh = statementIsNew;
        statementIsNew = false;
        return fresh;
    }

    public Winner weekWinner() {
        return weekWinner;
    }

    /** The week's winner if nobody has announced it yet. */
    public Winner takeNewWinner() {
        Winner winner = winnerIsNew ? weekWinner : null;
        winnerIsNew = false;
        return winner;
    }

    /** Claims this player's latest unclaimed Trader of the Week trophy, if any. Changes no balance or ledger line. */
    public Optional<Keepsake> claimTrophy(UUID player) {
        return hasAccount(player) ? account(player).claimTrophy() : Optional.empty();
    }

    /**
     * How much of a company accounts hold and have sold short. Each side is only told once {@link #MIN_DISCLOSED} accounts are
     * on it, so that on a small server it can't be used to read one player's position. Hidden traders aren't counted.
     *
     * @param held    shares held, or -1 if fewer than {@link #MIN_DISCLOSED} accounts hold any
     * @param shorted shares sold short, or -1 if fewer than {@link #MIN_DISCLOSED} accounts are short
     */
    public record Interest(long held, int holders, long shorted, int shorters) {
    }

    public static final int MIN_DISCLOSED = 3;

    public Interest interest(String ticker) {
        long held = 0;
        long shorted = 0;
        int holders = 0;
        int shorters = 0;
        for (Map.Entry<UUID, Account> entry : accounts.entrySet()) {
            Account account = entry.getValue();
            if (unseen(entry.getKey(), account)) {
                continue;
            }
            long shares = account.shares(ticker);
            if (shares > 0) {
                held += shares;
                holders++;
            } else if (shares < 0) {
                shorted -= shares;
                shorters++;
            }
        }
        return new Interest(holders >= MIN_DISCLOSED ? held : -1, holders, shorters >= MIN_DISCLOSED ? shorted : -1, shorters);
    }

    public long companyStake(UUID owner) {
        return firms.companyStake(owner);
    }

    public Rankings rankings() {
        if (market.hasUnresolved()) {
            return new Rankings(List.of());
        }
        List<Map.Entry<UUID, Account>> active = accounts.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .filter(entry -> (isActiveAccount(entry.getKey(), entry.getValue()) || companies.containsKey(entry.getKey())) && !unseen(entry.getKey(), entry.getValue()))
                .toList();
        return new Rankings(List.of(
                board(Rankings.RICHEST, active, (id, account) -> brokerage.margin(account).value() + firms.companyStake(id, account) + orderBook.escrowedCash(id), true, false),
                board(Rankings.WEEK, active, (id, account) -> weekProfit(account), true, false),
                board(Rankings.COMPANIES, active, (id, account) -> account.companyProfit(), false, false),
                board(Rankings.CONSPICUOUS, active, (id, account) -> account.luxuriesSpent(), false, false),
                board(Rankings.MARGIN_CALLS, active, (id, account) -> account.worstMarginCall(), false, false),
                board(Rankings.FEES, active, (id, account) -> account.feesPaid(), false, false),
                board(Rankings.WORST_TRADE, active, (id, account) -> account.worstTrade(), false, true)));
    }

    /**
     * @param everyone    whether an account with nothing to show still appears
     * @param byMagnitude whether to sort largest magnitude first (for boards of losses such as {@link Rankings#WORST_TRADE}),
     *                    rather than highest signed amount first
     */
    static Rankings.Board board(String id, List<Map.Entry<UUID, Account>> accounts, ToLongBiFunction<UUID, Account> amount,
                                boolean everyone, boolean byMagnitude) {
        Comparator<Rankings.Entry> order = Comparator.comparingLong(
                (Rankings.Entry entry) -> byMagnitude ? Math.abs(entry.amount()) : entry.amount()).reversed();
        List<Rankings.Entry> entries = accounts.stream()
                .map(entry -> new Rankings.Entry(entry.getKey(), entry.getValue().name(), amount.applyAsLong(entry.getKey(), entry.getValue())))
                .filter(entry -> everyone || entry.amount() != 0)
                .sorted(order)
                .toList();
        return new Rankings.Board(id, entries);
    }

    /** Balance plus shares at the current mid price (or book value for listed player companies), plus escrowed bid cash. */
    public long netWorth(UUID player) {
        Account account = account(player);
        long worth = account.balance() + orderBook.escrowedCash(player);
        for (Market.Stock stock : market.stocks()) {
            long price = stock.company().player() ? Math.round(listings.bookPerShare(stock.company().ticker())) : stock.midCents();
            worth += account.shares(stock.company().ticker()) * price;
        }
        return worth;
    }
}
