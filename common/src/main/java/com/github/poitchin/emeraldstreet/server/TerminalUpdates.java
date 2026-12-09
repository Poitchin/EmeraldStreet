package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.market.Account;
import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Company;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Ledger;
import com.github.poitchin.emeraldstreet.market.Listing;
import com.github.poitchin.emeraldstreet.market.Luxury;
import com.github.poitchin.emeraldstreet.market.Market;
import com.github.poitchin.emeraldstreet.market.Ministry;
import com.github.poitchin.emeraldstreet.market.PlayerCompany;
import com.github.poitchin.emeraldstreet.market.Treasury;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Builds the Terminal's update for one viewer, from the exchange alone, so that tests and measures build exactly what a player is sent.
 * Most of an update is the same for everyone: each stock's profile, which counts every account's holding, the listed companies' prospectuses
 * and books, the news and the reports. A broadcast builds that once, as {@link Shared}, and only each viewer's own parts for each viewer.
 */
public final class TerminalUpdates {
    /** Every headline and report the market still keeps, all of which were public when they came: the News app scrolls through them. */
    private static final int NEWS_SENT = Market.NEWS_LENGTH;
    private static final int REPORTS_SENT = Market.REPORTS_LENGTH;

    private TerminalUpdates() {
    }

    /** The parts of an update that every viewer is sent alike, by ticker. */
    public record Shared(Map<String, TerminalUpdate.Profile> profiles, Map<String, TerminalUpdate.Listed> listed,
                         List<TerminalUpdate.Headline> news, List<TerminalUpdate.Report> reports) {
    }

    public static Shared shared(Exchange exchange) {
        Market market = exchange.market();
        Map<String, TerminalUpdate.Profile> profiles = new HashMap<>();
        Map<String, TerminalUpdate.Listed> listed = new HashMap<>();
        for (Market.Stock stock : market.stocks()) {
            String ticker = stock.company().ticker();
            profiles.put(ticker, profile(exchange, stock));
            listed.put(ticker, listed(exchange, ticker));
        }
        List<TerminalUpdate.Headline> news = market.news().reversed().stream().limit(NEWS_SENT)
                .map(item -> new TerminalUpdate.Headline(item.id(), item.direction(), market.currentStep() - item.step(), item.args(),
                        market.tickerOf(item), market.storyOf(item), market.developing(item), item.wording()))
                .toList();
        List<TerminalUpdate.Report> reports = market.reports().reversed().stream().limit(REPORTS_SENT)
                .map(item -> new TerminalUpdate.Report(item.ticker(), item.result(), item.line(), market.currentStep() - item.step()))
                .toList();
        return new Shared(profiles, listed, news, reports);
    }

    /** One viewer's update, built on its own. */
    public static TerminalUpdate update(Exchange exchange, UUID viewer, TerminalUpdate.Opens opens, long clock, TerminalUpdate.Answer answer) {
        return update(exchange, viewer, shared(exchange), opens, clock, answer);
    }

    /**
     * One viewer's update, with the parts everyone is sent alike from {@code shared}, which must have been built from the exchange as it
     * stands.
     *
     * @param clock the overworld's clock, for whether the market is open and how long until the bell
     */
    public static TerminalUpdate update(Exchange exchange, UUID viewer, Shared shared, TerminalUpdate.Opens opens, long clock,
                                        TerminalUpdate.Answer answer) {
        Market market = exchange.market();
        // Someone who hasn't agreed to the account agreement has no account, and being sent an update mustn't open one.
        boolean opened = exchange.hasAccount(viewer);
        Account account = opened ? exchange.account(viewer) : new Account();
        List<TerminalUpdate.Quote> quotes = new ArrayList<>();
        for (Market.Stock stock : market.stocks()) {
            String ticker = stock.company().ticker();
            quotes.add(new TerminalUpdate.Quote(ticker, stock.company().name(), stock.company().startCents(), stock.midCents(),
                    account.shares(ticker), account.cost(ticker), List.copyOf(stock.history()), List.copyOf(stock.daily()),
                    Math.max(0, stock.nextReport() - market.currentStep()), stock.company().splits(),
                    shared.profiles().getOrDefault(ticker, TerminalUpdate.Profile.NONE),
                    mine(exchange, viewer, ticker, shared.listed().getOrDefault(ticker, TerminalUpdate.Listed.NONE))));
        }
        Exchange.Margin margin = opened ? exchange.margin(viewer) : new Exchange.Margin(0, 0, 0);
        List<TerminalUpdate.Order> orders = account.orders().stream()
                .map(order -> new TerminalUpdate.Order(order.id(), order.type().id(), order.ticker(), order.shares(), order.triggerCents()))
                .toList();
        return new TerminalUpdate(opens, TerminalService.isMarketOpen(clock), account.balance(), account.realized(),
                margin.value(), margin.exposure(), margin.borrowed(), quotes, shared.news(), shared.reports(), orders, answer,
                opened ? tax(exchange, viewer) : TerminalUpdate.Tax.NONE, opened ? desk(exchange, viewer, clock)
                : new TerminalUpdate.Desk(List.of(), Map.of(), market.currentStep(), hoursToBell(clock), TerminalUpdate.Shop.NONE,
                TerminalUpdate.Watch.NONE, false));
    }

    /** Game hours, rounded up, until the market next opens or closes. */
    public static int hoursToBell(long clock) {
        long time = Math.floorMod(clock, TerminalService.TICKS_PER_DAY);
        long ticks = time < TerminalService.CLOSING_TIME ? TerminalService.CLOSING_TIME - time : TerminalService.TICKS_PER_DAY - time;
        return (int) ((ticks + TerminalService.TICKS_PER_STEP - 1) / TerminalService.TICKS_PER_STEP);
    }

    private static TerminalUpdate.Desk desk(Exchange exchange, UUID player, long clock) {
        Account account = exchange.account(player);
        List<TerminalUpdate.Letter> inbox = account.inbox().reversed().stream()
                .map(notice -> new TerminalUpdate.Letter(notice.key(), notice.args(),
                        notice.dated() ? notice.step() / Market.STEPS_PER_DAY : -1, notice.urgent(), !notice.read()))
                .toList();
        Exchange.Waiting waiting = exchange.waiting(player);
        Map<String, Integer> badges = new HashMap<>();
        if (waiting.boardroom() > 0) {
            badges.put("boardroom", waiting.boardroom());
        }
        if (waiting.hiring() > 0) {
            badges.put("hiring", waiting.hiring());
        }
        if (account.unread() > 0) {
            badges.put("inbox", account.unread());
        }
        TerminalUpdate.Watch watch = new TerminalUpdate.Watch(List.copyOf(account.favourites()), account.alerts().stream()
                .map(alert -> new TerminalUpdate.Alert(alert.ticker(), alert.cents(), alert.rising())).toList());
        return new TerminalUpdate.Desk(inbox, badges, exchange.market().currentStep(), hoursToBell(clock),
                shop(exchange, player), watch, true);
    }

    /** What the Shop sells, which every player sees alike, and where this player stands: what they could spend, and their weekly charges. */
    private static TerminalUpdate.Shop shop(Exchange exchange, UUID player) {
        Account account = exchange.account(player);
        if (account.isTrader()) {
            return TerminalUpdate.Shop.NONE;
        }
        long week = exchange.week();
        List<String> owed = account.luxuriesOwed();
        List<TerminalUpdate.Shelf> shelf = new ArrayList<>();
        for (Luxury luxury : exchange.luxuries()) {
            String plan = account.subscription(luxury.id()).map(subscription -> subscription.active(week)
                    ? subscription.renewing() ? "on" : "ending"
                    : subscription.renewing() ? "due" : "off").orElse("none");
            int waiting = (int) owed.stream().filter(luxury.id()::equals).count();
            long price = exchange.luxuryPrice(luxury);
            shelf.add(new TerminalUpdate.Shelf(luxury.id(), LuxuryCatalog.firstItem(luxury.id()), luxury.maker(), price,
                    luxury.weeklyCents(), plan, waiting, exchange.luxuriesLeft(luxury), price != luxury.priceCents(),
                    exchange.luxuryTotal(luxury) - price, exchange.luxuryTax(luxury.weeklyCents())));
        }
        return new TerminalUpdate.Shop(exchange.luxuryRoom(player), shelf);
    }

    /** A listed company's shares as everyone sees them, without anyone's own resting orders. */
    static TerminalUpdate.Listed listed(Exchange exchange, String ticker) {
        return exchange.listedCompany(ticker).flatMap(company -> company.listing().map(listing -> {
            long lockedFounder = exchange.orderBook().lockedFounderAskShares(ticker);
            long changeDays = listing.pendingPayoutPercent() >= 0 ? Math.max(0, listing.payoutChangeDay() - exchange.today()) : 0;
            List<TerminalUpdate.BookLevel> bids = exchange.orderBook().bidLevels(ticker, 5).stream()
                    .map(l -> new TerminalUpdate.BookLevel(l.priceCents(), l.shares())).toList();
            List<TerminalUpdate.BookLevel> asks = exchange.orderBook().askLevels(ticker, 5).stream()
                    .map(l -> new TerminalUpdate.BookLevel(l.priceCents(), l.shares())).toList();
            long lastTradeDaysAgo = listing.lastTradeDay() < 0 ? -1L : Math.max(0, exchange.today() - listing.lastTradeDay());
            return new TerminalUpdate.Listed(listing.founderShares(), listing.publicShares(), listing.premiumPercent(),
                    Math.round(company.bookPerShare()), company.buybackRoomCents(), listing.carryPercent(),
                    (int) Math.round(company.scale() * 100), prospectus(exchange, ticker, company, listing),
                    listing.payoutPercent(), listing.pendingPayoutPercent(), changeDays,
                    listing.primaryAvailable(lockedFounder), new TerminalUpdate.BookView(bids, asks, List.of(), lastTradeDaysAgo));
        })).orElse(TerminalUpdate.Listed.NONE);
    }

    /** The shares as everyone sees them, with this viewer's own resting orders. */
    private static TerminalUpdate.Listed mine(Exchange exchange, UUID viewer, String ticker, TerminalUpdate.Listed listed) {
        if (listed == TerminalUpdate.Listed.NONE) {
            return listed;
        }
        List<TerminalUpdate.BookOrder> mine = exchange.orderBook().playerOrders(viewer, ticker).stream()
                .map(e -> new TerminalUpdate.BookOrder(e.id(), e.buy(), e.shares(), e.priceCents(), e.founder())).toList();
        return mine.isEmpty() ? listed : listed.withMine(mine);
    }

    private static TerminalUpdate.Prospectus prospectus(Exchange exchange, String ticker, PlayerCompany company, Listing listing) {
        Account ownerAccount = exchange.listedOwner(ticker).map(exchange::account).orElse(null);
        String ownerName = ownerAccount == null || ownerAccount.name().isEmpty() ? "?" : ownerAccount.name();
        long today = exchange.today();
        long lastSeen = ownerAccount == null ? Account.NEVER_SEEN : ownerAccount.lastSeenDay();
        long awayDays = Math.max(lastSeen == Account.NEVER_SEEN ? 0 : today - lastSeen > 1 ? today - lastSeen : 0, listing.offlineDays());
        long daysListed = Math.max(0, today - listing.listedDay());
        List<Account> publicAccounts = exchange.holders(ticker);
        List<TerminalUpdate.Holder> major = publicAccounts.stream()
                .sorted(java.util.Comparator.comparingLong((Account a) -> a.shares(ticker)).reversed()
                        .thenComparing(Account::name))
                .limit(3)
                .map(a -> new TerminalUpdate.Holder(a.name().isEmpty() ? "?" : a.name(), a.shares(ticker)))
                .toList();
        boolean needsManager = company.type().map(BusinessType::officeStaff).orElse(false);
        boolean interimCeo = listing.interimActive() && (company.hasManager() || !needsManager);
        boolean noManager = needsManager && !company.hasManager();
        long fundShares = exchange.pensionFund().shares(ticker);
        int pensionPercent = fundShares > 0 && listing.totalShares() > 0
                ? Math.max(1, (int) Math.round(100.0 * fundShares / listing.totalShares()))
                : 0;
        return new TerminalUpdate.Prospectus(ownerName, company.typeId(), company.daysRun(), daysListed, awayDays,
                weekTier(company), listing.dividendsPaid(), publicAccounts.size(), major, interimCeo, listing.offlinePaused(),
                listing.receivership(), noManager, pensionPercent);
    }

    /** Words-only tier for last week's net result: 0 = new, 1 = loss, 2 = flat, 3 = steady, 4 = strong. */
    private static int weekTier(PlayerCompany company) {
        if (company.daysRun() < PlayerCompany.PAYDAY_INTERVAL) {
            return 0;
        }
        long net = company.lastWeekEarnedCents() - company.lastWeekPaidCents();
        if (net < 0) {
            return 1;
        }
        double ratio = (double) net / Math.max(1, company.capitalCents());
        if (ratio < 0.02) {
            return 2;
        }
        return ratio < 0.06 ? 3 : 4;
    }

    private static TerminalUpdate.Tax tax(Exchange exchange, UUID owner) {
        Account account = exchange.account(owner);
        long now = exchange.market().currentStep();
        long toTaxDay = Exchange.DIVIDEND_INTERVAL - Math.floorMod(now, Exchange.DIVIDEND_INTERVAL);
        return new TerminalUpdate.Tax(exchange.taxEnabled() ? (int) Math.round(Treasury.TAX_RATE * 100) : 0, account.taxable(), account.lossCarried(),
                exchange.taxOwed(account) + exchange.corporateTaxOwed(account), account.taxPaid(), toTaxDay, exchange.treasury().balance(),
                exchange.ledger().total(Ledger.Line.TAX), exchange.loansEnabled(), exchange.loansOutstanding(), exchange.loanBanDays(owner),
                policies(exchange), new TerminalUpdate.Owing(account.arrears(), account.taxFrozen(), account.companyGains(),
                        account.companyBasis(), account.corporateTaxPaid(), exchange.ledger().total(Ledger.Line.CORPORATE_TAX),
                        Exchange.borrowLimit(account), exchange.freeToWithdraw(owner), new TerminalUpdate.CardInfo(account.card().number(),
                        account.card().active(), account.card().owed(), exchange.cardFee(), account.card().design(), cardUse(exchange, account))));
    }

    private static TerminalUpdate.CardInfo.Use cardUse(Exchange exchange, Account account) {
        Account.CardUse use = account.cardUse();
        long hoursAgo = use.lastHour() < 0 ? -1 : Math.max(0, exchange.market().currentStep() - use.lastHour());
        return new TerminalUpdate.CardInfo.Use(use.perDay(), use.spentOn(exchange.today()), hoursAgo, use.lastByOther());
    }

    private static TerminalUpdate.Policies policies(Exchange exchange) {
        Ministry ministry = exchange.ministry();
        long today = exchange.today();
        List<TerminalUpdate.Measure> measures = ministry.enacted().stream()
                .map(e -> new TerminalUpdate.Measure(e.measure().id(), e.measure().stance(), Math.max(0, e.starts() - today), e.ends() - today))
                .toList();
        return new TerminalUpdate.Policies(exchange.ministryEnabled(), ministry.reading().id(), ministry.nextReview(today) - today, measures);
    }

    private static TerminalUpdate.Profile profile(Exchange exchange, Market.Stock stock) {
        Company company = stock.company();
        Exchange.Interest interest = exchange.interest(company.ticker());
        List<TerminalUpdate.Activity> activity = company.activity().stream().limit(16)
                .map(item -> new TerminalUpdate.Activity(item.stat(), item.target(), (float) item.weight())).toList();
        long lastSplit = stock.lastSplit();
        return new TerminalUpdate.Profile(company.swingWord(), company.betaWord(), (float) company.dividend(), activity,
                interest.held(), interest.holders(), interest.shorted(), interest.shorters(), Long.signum(lastSplit),
                lastSplit == 0 ? 0 : Math.max(1, exchange.market().currentStep() - Math.abs(lastSplit)), stock.distressed());
    }

}
