package com.github.poitchin.emeraldstreet.market;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One player's brokerage account. A negative balance is a margin loan and negative shares are a short position.
 * {@link Exchange} decides when those are allowed.
 */
public final class Account {
    /** The most notices kept waiting for a player who's away, and the most kept in their Inbox. */
    public static final int MAX_NOTICES = 30;
    /** The most recent cash movements kept for the Bank's Activity view. */
    public static final int MAX_ACTIVITY = 30;
    /** Most keepsakes kept for a player who's away: the newest, so a long absence can't grow a save without end. */
    public static final int MAX_KEEPSAKES_OWED = 16;
    /** Stocks a player can star in the Market's list. */
    public static final int MAX_FAVOURITES = 32;
    /** Price alerts a player can have set at once, as many as open orders. */
    public static final int MAX_ALERTS = 8;
    /** Most luxuries kept waiting to be handed over. Past this the Shop sells nothing more until some are collected. */
    public static final int MAX_LUXURIES_OWED = 64;
    /** Most settlements waiting at once. With one claim a week, that's two months of them unclaimed. */
    public static final int MAX_SETTLEMENTS_OWED = 8;
    /** For saves from before weeks were tracked, whose profit so far doesn't belong to any week. */
    private static final long UNSET = Long.MIN_VALUE;
    /** The {@link #lastSeenDay()} of someone never seen online, including everyone from a world before it was kept. */
    public static final long NEVER_SEEN = -1;

    public static final Codec<Account> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("balance").forGetter(Account::balance),
            Codec.unboundedMap(Codec.STRING, Codec.LONG).fieldOf("shares").forGetter(a -> a.shares),
            Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("cost", Map.of()).forGetter(a -> a.cost),
            Codec.LONG.optionalFieldOf("realized", 0L).forGetter(Account::realized),
            SavedCodecs.droppingBad(PendingOrder.CODEC).optionalFieldOf("orders", List.of()).forGetter(a -> a.orders),
            Notice.CODEC.listOf().optionalFieldOf("notices", List.of()).forGetter(a -> a.notices),
            Codec.LONG.optionalFieldOf("next_order_id", 1L).forGetter(a -> a.nextOrderId),
            Codec.BOOL.optionalFieldOf("margin_warned", false).forGetter(a -> a.marginWarned),
            Codec.STRING.optionalFieldOf("name", "").forGetter(Account::name),
            Codec.LONG.optionalFieldOf("fees_paid", 0L).forGetter(Account::feesPaid),
            Codec.LONG.optionalFieldOf("worst_trade", 0L).forGetter(Account::worstTrade),
            Codec.LONG.optionalFieldOf("worst_margin_call", 0L).forGetter(Account::worstMarginCall),
            Codec.LONG.optionalFieldOf("week_start_profit", UNSET).forGetter(a -> a.weekStartProfit),
            Codec.STRING.listOf().optionalFieldOf("achievements", List.of()).forGetter(a -> List.copyOf(a.achievements)),
            Codec.STRING.listOf().optionalFieldOf("underwater", List.of()).forGetter(a -> List.copyOf(a.underwater)),
            Codec.mapPair(Later.CODEC, Codec.mapPair(Mail.CODEC, Shopping.CODEC)).forGetter(a -> Pair.of(new Later(a.trader, a.taxedTo, a.taxPaid, a.arrears, a.finesPaid,
                    a.frozen, a.arrearsMark, a.arrearsFined, a.companyBasis, a.companyGains, a.corporateTaxPaid, a.companyProfit,
                    a.lastSeenDay, a.arrearsWaiting), Pair.of(new Mail(List.copyOf(a.inbox), List.copyOf(a.owed),
                    Optional.ofNullable(a.unclaimedTrophy), List.copyOf(a.favourites), List.copyOf(a.alerts), List.copyOf(a.activity)),
                    new Shopping(a.luxuriesSpent, List.copyOf(a.subscriptions.values()), List.copyOf(a.luxuriesOwed), List.copyOf(a.settlementsOwed),
                            a.card, a.cardUse))))
    ).apply(i, (balance, shares, cost, realized, orders, notices, nextOrderId, marginWarned, name, feesPaid, worstTrade, worstMarginCall,
                weekStartProfit, achievements, underwater, saved) -> {
        Later later = saved.getFirst();
        return new Account(balance, shares, cost, realized, orders, notices, nextOrderId, marginWarned, name, feesPaid, worstTrade,
                worstMarginCall, weekStartProfit, achievements, underwater, later.trader, later.taxedTo, later.taxPaid, later.arrears,
                later.finesPaid, later.frozen, later.arrearsMark, later.arrearsFined)
                .withCompanyBooks(later.companyBasis, later.companyGains, later.corporateTaxPaid, later.companyProfit).seenOn(later.lastSeenDay)
                .withArrearsWaiting(later.arrearsWaiting)
                .withMail(saved.getSecond().getFirst().inbox(), saved.getSecond().getFirst().owed(),
                        saved.getSecond().getFirst().unclaimedTrophy(), saved.getSecond().getFirst().activity())
                .withWatch(saved.getSecond().getFirst().favourites(), saved.getSecond().getFirst().alerts())
                .withShopping(saved.getSecond().getSecond());
    }));

    /** One cash movement on this account, for the Bank's Activity view. Purely a record; moves no money. */
    public record Entry(long day, String kind, List<String> args, long cents) {
        static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.LONG.fieldOf("day").forGetter(Entry::day),
                Codec.STRING.fieldOf("kind").forGetter(Entry::kind),
                Codec.STRING.listOf().optionalFieldOf("args", List.of()).forGetter(Entry::args),
                Codec.LONG.fieldOf("cents").forGetter(Entry::cents)
        ).apply(i, Entry::new));
    }

    /**
     * The Inbox, the keepsakes owed, the stocks the player watches (starred, and price alerts), and the account's
     * recent cash activity, kept apart from {@link Later} for the same reason.
     */
    private record Mail(List<Notice> inbox, List<Keepsake> owed, Optional<Keepsake> unclaimedTrophy, List<String> favourites,
                        List<PriceAlert> alerts, List<Entry> activity) {
        static final MapCodec<Mail> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Notice.CODEC.listOf().optionalFieldOf("inbox", List.of()).forGetter(Mail::inbox),
                Keepsake.CODEC.listOf().optionalFieldOf("keepsakes_owed", List.of()).forGetter(Mail::owed),
                Keepsake.CODEC.optionalFieldOf("unclaimed_trophy").forGetter(Mail::unclaimedTrophy),
                Codec.STRING.listOf().optionalFieldOf("favourites", List.of()).forGetter(Mail::favourites),
                SavedCodecs.droppingBad(PriceAlert.CODEC).optionalFieldOf("price_alerts", List.of()).forGetter(Mail::alerts),
                SavedCodecs.droppingBad(Entry.CODEC).optionalFieldOf("activity", List.of()).forGetter(Mail::activity)
        ).apply(i, Mail::new));
    }

    /**
     * What the player has spent in the Shop, their weekly charges and what's bought but not handed over yet ({@link Luxury}), and their
     * bank card.
     */
    private record Shopping(long spent, List<Luxury.Subscription> subscriptions, List<Luxury.Owed> owed, List<String> settlements, Card card,
                            CardUse cardUse) {
        static final MapCodec<Shopping> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Codec.LONG.optionalFieldOf("luxuries_spent", 0L).forGetter(Shopping::spent),
                Luxury.Subscription.CODEC.listOf().optionalFieldOf("subscriptions", List.of()).forGetter(Shopping::subscriptions),
                Luxury.Owed.CODEC.listOf().optionalFieldOf("luxuries_owed", List.of()).forGetter(Shopping::owed),
                Codec.STRING.listOf().optionalFieldOf("settlements_owed", List.of()).forGetter(Shopping::settlements),
                Card.CODEC.optionalFieldOf("card", Card.NONE).forGetter(Shopping::card),
                CardUse.CODEC.optionalFieldOf("card_use", CardUse.NONE).forGetter(Shopping::cardUse)
        ).apply(i, Shopping::new));
    }

    /**
     * The account's bank card, which pays villagers from it: whoever holds the card spends from this account, and only a card with the
     * current number is honoured. Ordering one again bumps the number, so every card issued before is refused.
     *
     * @param number how many cards were ever issued to this account, and so the number on the latest; 0 before the first
     * @param active whether the latest card is honoured. Cancelling clears it and leaves the number, so no card works until the next
     * @param owed   whether the latest card is paid for and waits to be handed over
     * @param design the look the latest card was ordered in; only drawn
     */
    public record Card(int number, boolean active, boolean owed, String design) {
        /** The look of a card ordered before there was a choice: the exchange's green. */
        public static final String FIRST_DESIGN = "emerald";
        public static final Card NONE = new Card(0, false, false);
        static final Codec<Card> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.fieldOf("number").forGetter(Card::number),
                Codec.BOOL.fieldOf("active").forGetter(Card::active),
                Codec.BOOL.optionalFieldOf("owed", false).forGetter(Card::owed),
                Codec.STRING.optionalFieldOf("design", FIRST_DESIGN).forGetter(Card::design)
        ).apply(i, Card::new));

        public Card(int number, boolean active, boolean owed) {
            this(number, active, owed, FIRST_DESIGN);
        }

        /** Whether a card with this number would be honoured now. */
        public boolean honours(int cardNumber) {
            return active && cardNumber == number;
        }
    }

    /**
     * How the account's cards are used, kept across replacements: the daily limit the owner set, what cards spent on the day it was
     * last spent, and when a card was last used and whether by someone else. A limit only refuses payments; it moves no money.
     *
     * @param perDay       whole emeralds a day the owner lets cards spend, or 0 for no limit
     * @param day          the exchange's day {@code spent} was spent on
     * @param spent        whole emeralds cards spent that day
     * @param lastHour     the exchange's hour a card was last used, or -1 if never
     * @param lastByOther  whether that was someone other than the owner
     */
    public record CardUse(long perDay, long day, long spent, long lastHour, boolean lastByOther) {
        public static final CardUse NONE = new CardUse(0, -1, 0, -1, false);
        static final Codec<CardUse> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.LONG.optionalFieldOf("per_day", 0L).forGetter(CardUse::perDay),
                Codec.LONG.optionalFieldOf("day", -1L).forGetter(CardUse::day),
                Codec.LONG.optionalFieldOf("spent", 0L).forGetter(CardUse::spent),
                Codec.LONG.optionalFieldOf("last_hour", -1L).forGetter(CardUse::lastHour),
                Codec.BOOL.optionalFieldOf("last_by_other", false).forGetter(CardUse::lastByOther)
        ).apply(i, CardUse::new));

        /** What cards spent on {@code today}: nothing once the day has turned. */
        public long spentOn(long today) {
            return day == today ? spent : 0;
        }

        /** What cards may still spend on {@code today}, or {@link Long#MAX_VALUE} with no limit. */
        public long leftOn(long today) {
            return perDay == 0 ? Long.MAX_VALUE : Math.max(0, perDay - spentOn(today));
        }

        CardUse withLimit(long emeraldsPerDay) {
            return new CardUse(emeraldsPerDay, day, spent, lastHour, lastByOther);
        }

        CardUse spend(long today, long hour, long emeralds, boolean byOther) {
            return new CardUse(perDay, today, Math.addExact(spentOn(today), emeralds), hour, byOther);
        }
    }

    /** Fields saved alongside the others, kept apart only because a codec can't have more than 16. */
    private record Later(boolean trader, long taxedTo, long taxPaid, long arrears, long finesPaid, boolean frozen,
                         long arrearsMark, long arrearsFined, long companyBasis, long companyGains, long corporateTaxPaid,
                         long companyProfit, long lastSeenDay, long arrearsWaiting) {
        static final MapCodec<Later> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Codec.BOOL.optionalFieldOf("trader", false).forGetter(Later::trader),
                Codec.LONG.optionalFieldOf("taxed_to", UNSET).forGetter(Later::taxedTo),
                Codec.LONG.optionalFieldOf("tax_paid", 0L).forGetter(Later::taxPaid),
                Codec.LONG.optionalFieldOf("arrears", 0L).forGetter(Later::arrears),
                Codec.LONG.optionalFieldOf("fines_paid", 0L).forGetter(Later::finesPaid),
                Codec.BOOL.optionalFieldOf("frozen", false).forGetter(Later::frozen),
                Codec.LONG.optionalFieldOf("arrears_mark", 0L).forGetter(Later::arrearsMark),
                Codec.LONG.optionalFieldOf("arrears_fined", 0L).forGetter(Later::arrearsFined),
                Codec.LONG.optionalFieldOf("company_basis", UNSET).forGetter(Later::companyBasis),
                Codec.LONG.optionalFieldOf("company_gains", 0L).forGetter(Later::companyGains),
                Codec.LONG.optionalFieldOf("corporate_tax_paid", 0L).forGetter(Later::corporateTaxPaid),
                Codec.LONG.optionalFieldOf("company_profit", 0L).forGetter(Later::companyProfit),
                Codec.LONG.optionalFieldOf("last_seen_day", NEVER_SEEN).forGetter(Later::lastSeenDay),
                Codec.LONG.optionalFieldOf("arrears_waiting", 0L).forGetter(Later::arrearsWaiting)
        ).apply(i, Later::new));
    }

    private long balance;
    private final Map<String, Long> shares;
    /**
     * For a long position, what the shares still held cost in total, fees included. For a short one, minus what they
     * were sold for. That way a position's profit is always {@code shares * price - cost}.
     */
    private final Map<String, Long> cost;
    private long realized;
    private final List<PendingOrder> orders;
    private final List<Notice> notices;
    private long nextOrderId;
    private boolean marginWarned;
    /** The name the player last used a Terminal under, for the rankings. */
    private String name;
    private long feesPaid;
    /** The most lost by closing one position, or part of one, as a negative number. */
    private long worstTrade;
    /** The most realized losses from one margin call. */
    private long worstMarginCall;
    private long weekStartProfit;
    /** Earned but not yet handed to the player, who might be offline. */
    private final Set<String> achievements;
    /** Companies held through a large fall below their cost, since the position was opened. */
    private final Set<String> underwater;
    /** Whether an NPC owns this. Its money is made up, so it goes in a separate book from the players'. */
    private boolean trader;
    /**
     * The realized profit that tax has been settled up to. Realized profit above it is taxed on the next tax day, and below it is a
     * loss carried forward, which later profit has to make up before it's taxed again. Unset for saves from before tax, whose
     * profit so far isn't taxed.
     */
    private long taxedTo;
    /** Lifetime tax paid, less any rebates. */
    private long taxPaid;
    /** Tax and fines left unpaid, as of the last {@link #settleArrears}. See {@link #arrears()}. */
    private long arrears;
    /** The balance at the last {@link #settleArrears}: anything above it since has paid arrears. */
    private long arrearsMark;
    /** How much of the arrears has already been fined, so that none is fined twice. */
    private long arrearsFined;
    /**
     * How much of the unfined arrears came after the last tax day, from an exposed cover-up, and so isn't fined until the tax day after
     * the next: a tax day's own arrears get a full week before they're fined, and these get at least as long.
     */
    private long arrearsWaiting;
    /** Lifetime fines. Like tax, they lower the balance without being a loss, so they're never deducted from taxable profit. */
    private long finesPaid;
    /** Whether arrears have been fined, which stops new buying and shorting until they're paid. */
    private boolean frozen;
    /**
     * What the owner has put into companies and not yet had back: capital from their own pocket, founding fees, money moved into a
     * vault and loans they were charged for. Money coming out of a company repays this first, tax-free, and only what's beyond it is
     * profit. It's kept across companies, so a company that lost money leaves a loss that the next one's profit makes up first.
     * Unset for saves from before corporate tax, until {@link Exchange} works it out from the company they own.
     */
    private long companyBasis = UNSET;
    /** Profit taken out of companies since the last tax day, to be taxed on the next. */
    private long companyGains;
    /** Lifetime corporate tax paid, less any rebates. */
    private long corporateTaxPaid;
    /**
     * What every company this account has owned earned, less its losses and wages, for the rankings. It's kept across companies, so
     * closing one and founding another doesn't wipe the record.
     */
    private long companyProfit;
    /**
     * The last day the player was online while the market moved. A private company only runs on days its owner was seen, so it's
     * saved: a set held in memory would forget a day's visit at a restart.
     */
    private long lastSeenDay = NEVER_SEEN;
    /** Notices already handed to the player, newest last, at most {@link #MAX_NOTICES}. */
    private final List<Notice> inbox = new ArrayList<>();
    /** How many notices have gone into the Inbox since the player last looked at it. */
    /** Recent cash movements on this account, newest last, at most {@link #MAX_ACTIVITY}. */
    private final List<Entry> activity = new ArrayList<>();
    /** Founder's certificates the player hasn't been handed yet, since they were away (or trophies from older saves). */
    private final List<Keepsake> owed = new ArrayList<>();
    /** The latest Trader of the Week trophy this player won and hasn't claimed on the Rankings board yet, or null. */
    private Keepsake unclaimedTrophy;
    /** Tickers starred in the Market's list, in the order starred. Seen only by their owner. */
    private final Set<String> favourites = new LinkedHashSet<>();
    /** Price alerts waiting to go off, in the order set. */
    private final List<PriceAlert> alerts = new ArrayList<>();
    /** Everything spent in the Shop, weekly charges included. It's gone: no part of it counts as a loss, a fee or a stake. */
    private long luxuriesSpent;
    /** Weekly charges, by luxury, in the order they were first bought. */
    private final Map<String, Luxury.Subscription> subscriptions = new LinkedHashMap<>();
    /**
     * Luxuries bought and paid for but not handed over yet, by ID, oldest first: the inventory was full, or the player wasn't there. Never
     * cut short, since they're paid for: {@link #MAX_LUXURIES_OWED} stops new purchases instead.
     */
    private final List<Luxury.Owed> luxuriesOwed = new ArrayList<>();
    /**
     * What a policy's settled claims pay, by item ID, waiting to be handed over. Goods, never money: nothing
     * here is read for a price, a fee or a payout. At most {@link #MAX_SETTLEMENTS_OWED}; one past that is never owed.
     */
    private final List<String> settlementsOwed = new ArrayList<>();
    private Card card = Card.NONE;
    private CardUse cardUse = CardUse.NONE;

    public Account() {
        this(0, Map.of(), Map.of(), 0, List.of(), List.of(), 1, false, "", 0, 0, 0, 0, List.of(), List.of(), false, 0, 0, 0, 0, false, 0, 0);
    }

    private Account(long balance, Map<String, Long> shares, Map<String, Long> cost, long realized, List<PendingOrder> orders,
                    List<Notice> notices, long nextOrderId, boolean marginWarned, String name, long feesPaid, long worstTrade,
                    long worstMarginCall, long weekStartProfit, List<String> achievements, List<String> underwater, boolean trader,
                    long taxedTo, long taxPaid, long arrears, long finesPaid, boolean frozen,
                    long arrearsMark, long arrearsFined) {
        this.balance = balance;
        this.shares = new HashMap<>(shares);
        this.cost = new HashMap<>(cost);
        this.realized = realized;
        this.orders = new ArrayList<>(orders);
        this.notices = new ArrayList<>(notices);
        this.nextOrderId = nextOrderId;
        this.marginWarned = marginWarned;
        this.name = name;
        this.feesPaid = feesPaid;
        this.worstTrade = worstTrade;
        this.worstMarginCall = worstMarginCall;
        this.weekStartProfit = weekStartProfit;
        this.achievements = new LinkedHashSet<>(achievements);
        this.underwater = new LinkedHashSet<>(underwater);
        this.trader = trader;
        this.taxedTo = taxedTo;
        this.taxPaid = taxPaid;
        this.arrears = arrears;
        this.finesPaid = finesPaid;
        this.frozen = frozen;
        this.arrearsMark = arrearsMark;
        this.arrearsFined = arrearsFined;
    }

    Account copy() {
        return new Account(balance, shares, cost, realized, orders, notices, nextOrderId, marginWarned, name, feesPaid, worstTrade, worstMarginCall, weekStartProfit,
                List.copyOf(achievements), List.copyOf(underwater), trader, taxedTo, taxPaid, arrears, finesPaid, frozen,
                arrearsMark, arrearsFined).withCompanyBooks(companyBasis, companyGains, corporateTaxPaid, companyProfit).seenOn(lastSeenDay)
                .withArrearsWaiting(arrearsWaiting).withMail(inbox, owed, Optional.ofNullable(unclaimedTrophy), activity).withWatch(favourites, alerts)
                .withShopping(new Shopping(luxuriesSpent, List.copyOf(subscriptions.values()), List.copyOf(luxuriesOwed), List.copyOf(settlementsOwed),
                        card, cardUse));
    }

    private Account withShopping(Shopping saved) {
        luxuriesSpent = saved.spent();
        subscriptions.clear();
        saved.subscriptions().forEach(subscription -> subscriptions.put(subscription.luxury(), subscription));
        luxuriesOwed.clear();
        luxuriesOwed.addAll(saved.owed());
        settlementsOwed.clear();
        settlementsOwed.addAll(saved.settlements());
        card = saved.card();
        cardUse = saved.cardUse();
        return this;
    }

    private Account withMail(List<Notice> saved, List<Keepsake> keepsakes, Optional<Keepsake> trophy, List<Entry> entries) {
        List<Notice> kept = List.copyOf(saved.subList(Math.max(0, saved.size() - MAX_NOTICES), saved.size()));
        inbox.clear();
        inbox.addAll(kept);
        List<Keepsake> owedNow = List.copyOf(keepsakes);
        owed.clear();
        owed.addAll(owedNow.subList(Math.max(0, owedNow.size() - MAX_KEEPSAKES_OWED), owedNow.size()));
        unclaimedTrophy = trophy.orElse(null);
        List<Entry> keptActivity = List.copyOf(entries.subList(Math.max(0, entries.size() - MAX_ACTIVITY), entries.size()));
        activity.clear();
        activity.addAll(keptActivity);
        return this;
    }

    private Account withWatch(java.util.Collection<String> starred, List<PriceAlert> set) {
        List<String> starredNow = List.copyOf(starred);
        List<PriceAlert> setNow = List.copyOf(set);
        favourites.clear();
        starredNow.stream().limit(MAX_FAVOURITES).forEach(favourites::add);
        alerts.clear();
        alerts.addAll(setNow.subList(0, Math.min(MAX_ALERTS, setNow.size())));
        return this;
    }

    private Account withArrearsWaiting(long cents) {
        arrearsWaiting = cents;
        return this;
    }

    private Account withCompanyBooks(long basis, long gains, long paid, long profit) {
        companyBasis = basis;
        companyGains = gains;
        corporateTaxPaid = paid;
        companyProfit = profit;
        return this;
    }

    private Account seenOn(long day) {
        lastSeenDay = day;
        return this;
    }

    /** The last day the player was online while the market moved, or {@link #NEVER_SEEN}. */
    public long lastSeenDay() {
        return lastSeenDay;
    }

    /** Notes that the player is online today. */
    void see(long day) {
        lastSeenDay = Math.max(lastSeenDay, day);
    }

    void restore(Account saved) {
        balance = saved.balance;
        shares.clear();
        shares.putAll(saved.shares);
        cost.clear();
        cost.putAll(saved.cost);
        realized = saved.realized;
        feesPaid = saved.feesPaid;
        worstTrade = saved.worstTrade;
        achievements.clear();
        achievements.addAll(saved.achievements);
        // A refused borrowed order is tried first, and must leave no word of a fill.
        notices.clear();
        notices.addAll(saved.notices);
        activity.clear();
        activity.addAll(saved.activity);
        underwater.clear();
        underwater.addAll(saved.underwater);
    }

    public long balance() {
        return balance;
    }

    public boolean isTrader() {
        return trader;
    }

    void markTrader() {
        trader = true;
    }

    public long shares(String ticker) {
        return shares.getOrDefault(ticker, 0L);
    }

    public long cost(String ticker) {
        return cost.getOrDefault(ticker, 0L);
    }

    /** Lifetime profit or loss on closed positions, plus dividends and interest, after fees. */
    public long realized() {
        return realized;
    }

    public String name() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    /** Realized profit since tax was last settled that hasn't been taxed yet, after losses carried forward. */
    public long taxable() {
        return taxedTo == UNSET ? 0 : Math.max(0, realized - taxedTo);
    }

    /** Realized losses that later profit must make up before it's taxed again. */
    public long lossCarried() {
        return taxedTo == UNSET ? 0 : Math.max(0, taxedTo - realized);
    }

    public long taxPaid() {
        return taxPaid;
    }

    /**
     * Tax and fines still unpaid. Any money that comes in pays them first: whatever the balance has risen since the tax day, or since
     * the last {@link #settleArrears}, has paid that much. They're never more than the debt itself. A margin borrower pays them by
     * selling that much, not by repaying the whole loan.
     */
    public long arrears() {
        long paid = Math.max(0, balance - arrearsMark);
        return Math.clamp(arrears - paid, 0, Math.max(0, -balance));
    }

    long arrearsFined() {
        return Math.min(arrearsFined, arrears());
    }

    /** Arrears that may be fined at this tax day: neither fined already nor still waiting out their first week. */
    long arrearsDue() {
        long unfined = arrears() - arrearsFined();
        return unfined - Math.min(arrearsWaiting, unfined);
    }

    /** At a tax day, after any fine: arrears noted since the last one have now waited a tax day, and are due at the next. */
    void arrearsWaited() {
        arrearsWaiting = 0;
    }

    /**
     * Makes what has been paid so far stick, so that borrowing again later can't bring paid arrears back. Called every hour and
     * before every buy, which is why selling and buying back in one go pays nothing.
     */
    void settleArrears() {
        arrears = arrears();
        arrearsFined = Math.min(arrearsFined, arrears);
        arrearsWaiting = Math.min(arrearsWaiting, arrears - arrearsFined);
        arrearsMark = balance;
        frozen &= arrears > 0;
    }

    public long finesPaid() {
        return finesPaid;
    }

    /** Whether new buying and shorting is frozen until the arrears are paid. */
    public boolean taxFrozen() {
        return frozen && arrears() > 0;
    }

    /** Adds what a tax day left unpaid to the arrears, as far as it took the balance below 0. Clears a freeze that was paid off. */
    void noteArrears(long unpaid) {
        settleArrears();
        arrears = Math.min(arrears + Math.max(0, unpaid), Math.max(0, -balance));
        frozen &= arrears > 0;
    }

    /**
     * Adds what an exposed cover-up left unpaid to the arrears, as far as it took the balance below 0. They wait until the tax day after
     * the next before they're fined, so they get at least the week a tax day's arrears do, and the cover-up's own fine, {@code fined},
     * which was charged last and so is the first part left unpaid, counts as fined already, as a tax day's fine does.
     */
    void noteLateArrears(long unpaid, long fined) {
        settleArrears();
        long before = arrears;
        arrears = Math.min(arrears + Math.max(0, unpaid), Math.max(0, -balance));
        long added = arrears - before;
        long finePart = Math.min(added, Math.max(0, fined));
        arrearsFined += finePart;
        arrearsWaiting += added - finePart;
        frozen &= arrears > 0;
    }

    /** A fine on arrears: added to the debt and to the arrears, and buying freezes until it's all paid. */
    void fine(long cents) {
        settleArrears();
        balance = Math.subtractExact(balance, cents);
        finesPaid = Math.addExact(finesPaid, cents);
        arrears = Math.addExact(arrears, cents);
        arrearsFined = arrears - arrearsWaiting;
        arrearsMark = balance;
        frozen = true;
    }

    /** Pays a fine for breaking the rules, out of a balance the caller has checked. Unlike arrears, it freezes nothing. */
    void payFine(long cents) {
        settleArrears();
        balance = Math.subtractExact(balance, cents);
        finesPaid = Math.addExact(finesPaid, cents);
        arrearsMark = balance;
    }

    boolean taxUnset() {
        return taxedTo == UNSET;
    }

    /** Settles tax up to the realized profit so far, after this much was paid for it. A loss stays carried forward. */
    void payTax(long cents) {
        balance = Math.subtractExact(balance, cents);
        taxPaid = Math.addExact(taxPaid, cents);
        taxedTo = taxedTo == UNSET ? realized : Math.max(taxedTo, realized);
    }

    /** Forgets profit and losses so far without taxing them, for a save from before tax or while an operator has it off. */
    void forgiveTax() {
        taxedTo = realized;
        companyGains = 0;
    }

    /** See {@link #companyBasis}. 0 while it's unset. */
    public long companyBasis() {
        return Math.max(0, companyBasis);
    }

    boolean companyBasisUnset() {
        return companyBasis == UNSET;
    }

    void setCompanyBasis(long cents) {
        companyBasis = Math.max(0, cents);
    }

    /** Profit taken out of companies since the last tax day, which corporate tax is due on. */
    public long companyGains() {
        return companyGains;
    }

    public long corporateTaxPaid() {
        return corporateTaxPaid;
    }

    /** See {@link #companyProfit}. */
    public long companyProfit() {
        return companyProfit;
    }

    void addCompanyProfit(long cents) {
        companyProfit = Math.addExact(companyProfit, cents);
    }

    /** Notes money the owner put into a company from their own pocket. */
    void putIntoCompany(long cents) {
        companyBasis = Math.addExact(companyBasis(), Math.max(0, cents));
    }

    /**
     * Notes money that came out of a company to the owner: it repays what they put in first, and only the rest is profit.
     *
     * @param locked what the owner put in that's still locked in an open company as its capital. That comes back only when it
     *               closes, so profit taken before then can't hide behind it
     */
    void takeFromCompany(long cents, long locked) {
        long free = Math.max(0, companyBasis() - Math.max(0, locked));
        companyGains = Math.addExact(companyGains, Math.max(0, cents - free));
        companyBasis = companyBasis() - Math.min(cents, free);
    }

    /** Pays corporate tax on the profit taken out so far, which settles it. */
    void payCorporateTax(long cents) {
        balance = Math.subtractExact(balance, cents);
        corporateTaxPaid = Math.addExact(corporateTaxPaid, cents);
        companyGains = 0;
    }

    /** What a policy adds to or takes from corporate tax paid. Company profit isn't part of realized profit, so this isn't either. */
    void adjustCorporateTax(long cents) {
        balance = Math.addExact(balance, cents);
        corporateTaxPaid = Math.subtractExact(corporateTaxPaid, cents);
    }

    /**
     * What a policy adds to or takes from tax paid. It's neither profit nor loss, so it moves where tax is settled to with it and
     * is never taxed itself.
     */
    void adjustTax(long cents) {
        addIncome(cents);
        taxPaid = Math.subtractExact(taxPaid, cents);
        if (taxedTo != UNSET) {
            taxedTo = Math.addExact(taxedTo, cents);
        }
    }

    public long feesPaid() {
        return feesPaid;
    }

    public long worstTrade() {
        return worstTrade;
    }

    public long worstMarginCall() {
        return worstMarginCall;
    }

    public void addAchievement(String id) {
        achievements.add(id);
    }

    /** Hands over what this player has earned, which they have now been given. */
    public List<String> takeAchievements() {
        List<String> taken = List.copyOf(achievements);
        achievements.clear();
        return taken;
    }

    /** A founder's certificate to hand the player once they're online, with a notice saying so, since it arrives unasked. */
    void owe(Keepsake keepsake) {
        addNotice("keepsake_" + keepsake.kind().id(), keepsake.kind() == Keepsake.Kind.TROPHY ? Long.toString(keepsake.date()) : keepsake.company());
        owed.add(keepsake);
        while (owed.size() > MAX_KEEPSAKES_OWED) {
            owed.removeFirst();
        }
    }

    /**
     * Holds the latest Trader of the Week trophy for this player to claim on the Rankings board, replacing any earlier unclaimed one so
     * repeated wins never pile up unasked in their inventory.
     */
    void awardTrophy(Keepsake trophy) {
        addNotice("keepsake_trophy", Long.toString(trophy.date()));
        unclaimedTrophy = trophy;
    }

    /** The latest Trader of the Week trophy waiting to be claimed by this player, if any. */
    public Optional<Keepsake> unclaimedTrophy() {
        return Optional.ofNullable(unclaimedTrophy);
    }

    /** Claims the waiting Trader of the Week trophy, if any, clearing it so it's handed over once. */
    public Optional<Keepsake> claimTrophy() {
        Keepsake taken = unclaimedTrophy;
        unclaimedTrophy = null;
        return Optional.ofNullable(taken);
    }

    /** The keepsakes owed, which are then the caller's to hand over. */
    public List<Keepsake> takeKeepsakes() {
        List<Keepsake> taken = List.copyOf(owed);
        owed.clear();
        return taken;
    }

    public List<Keepsake> keepsakesOwed() {
        return List.copyOf(owed);
    }

    /** Everything spent in the Shop, weekly charges included. */
    public long luxuriesSpent() {
        return luxuriesSpent;
    }

    /** Pays for a luxury or a week of one, out of cash the caller has checked may leave the account. It's neither a loss nor a fee. */
    void spendOnLuxury(long cents) {
        balance = Math.subtractExact(balance, cents);
        luxuriesSpent = Math.addExact(luxuriesSpent, cents);
    }

    public Card card() {
        return card;
    }

    void setCard(Card card) {
        this.card = card;
    }

    public CardUse cardUse() {
        return cardUse;
    }

    void setCardUse(CardUse cardUse) {
        this.cardUse = cardUse;
    }

    /** Whether the latest card waits to be handed over, which also clears it: the caller hands it over, or gives it back with {@link #stillOweCard}. */
    public boolean takeCard() {
        boolean owedNow = card.owed();
        card = new Card(card.number(), card.active(), false, card.design());
        return owedNow;
    }

    /** The latest card couldn't be handed over after all, so it waits again. Nothing if it's no longer honoured. */
    public void stillOweCard() {
        if (card.active()) {
            card = new Card(card.number(), true, true, card.design());
        }
    }

    /**
     * Tells the owner that someone else paid with their card. Trades by the same person within the hour are added to one notice, so a
     * shift-click through a villager's stock is one line in the Inbox.
     */
    void noteCardUsed(String holder, long emeralds) {
        if (!notices.isEmpty()) {
            Notice last = notices.getLast();
            if (last.key().equals("card_used") && !last.dated() && last.args().size() == 3 && last.args().getFirst().equals(holder)) {
                notices.set(notices.size() - 1, new Notice("card_used", List.of(holder,
                        Long.toString(Long.parseLong(last.args().get(1)) + emeralds), Long.toString(Long.parseLong(last.args().get(2)) + 1))));
                return;
            }
        }
        addNotice("card_used", holder, Long.toString(emeralds), "1");
    }

    /** A luxury paid for, to hand over as soon as there's room for it. */
    void oweLuxury(Luxury.Owed owed) {
        luxuriesOwed.add(owed);
    }

    /** The IDs of the luxuries owed, oldest first. */
    public List<String> luxuriesOwed() {
        return luxuriesOwed.stream().map(Luxury.Owed::luxury).toList();
    }

    /** The luxuries owed, which are then the caller's to hand over. Any it can't are given back with {@link #stillOwe}. */
    public List<Luxury.Owed> takeLuxuries() {
        List<Luxury.Owed> taken = List.copyOf(luxuriesOwed);
        luxuriesOwed.clear();
        return taken;
    }

    /** Luxuries {@link #takeLuxuries} handed over that couldn't be given, back at the front of the queue in the same order. */
    public void stillOwe(List<Luxury.Owed> owed) {
        luxuriesOwed.addAll(0, owed);
    }

    /** Whether another settlement could wait to be handed over. */
    boolean roomForSettlement() {
        return settlementsOwed.size() < MAX_SETTLEMENTS_OWED;
    }

    void oweSettlement(String item) {
        if (roomForSettlement()) {
            settlementsOwed.add(item);
        }
    }

    public List<String> settlementsOwed() {
        return List.copyOf(settlementsOwed);
    }

    /** Hands every settlement waiting over at once, by item ID. */
    public List<String> takeSettlements() {
        List<String> taken = List.copyOf(settlementsOwed);
        settlementsOwed.clear();
        return taken;
    }

    public java.util.Optional<Luxury.Subscription> subscription(String luxury) {
        return java.util.Optional.ofNullable(subscriptions.get(luxury));
    }

    public List<Luxury.Subscription> subscriptions() {
        return List.copyOf(subscriptions.values());
    }

    void setSubscription(Luxury.Subscription subscription) {
        subscriptions.put(subscription.luxury(), subscription);
    }

    /** How many companies this account holds shares in, not counting shorts. */
    int companiesHeld() {
        return (int) shares.values().stream().filter(count -> count > 0).count();
    }

    /** Remembers if a position has fallen far below what it cost. */
    void notePrice(String ticker, long midCents) {
        long held = shares(ticker);
        if (held > 0 && cost(ticker) > 0 && (double) held * midCents <= Achievements.DIAMOND_HANDS_LEVEL * cost(ticker)) {
            underwater.add(ticker);
        }
    }

    /** The stocks starred in the Market's list, in the order starred. */
    public Set<String> favourites() {
        return java.util.Collections.unmodifiableSet(favourites);
    }

    /** Stars a stock, or takes its star away. False if it would be one more than {@link #MAX_FAVOURITES}. */
    boolean setFavourite(String ticker, boolean starred) {
        if (!starred) {
            favourites.remove(ticker);
            return true;
        }
        if (!favourites.contains(ticker) && favourites.size() >= MAX_FAVOURITES) {
            return false;
        }
        favourites.add(ticker);
        return true;
    }

    public List<PriceAlert> alerts() {
        return List.copyOf(alerts);
    }

    void addAlert(PriceAlert alert) {
        alerts.add(alert);
    }

    /** Takes away the alert on this stock at this price. False if there is none. */
    boolean removeAlert(String ticker, long cents) {
        return alerts.removeIf(alert -> alert.ticker().equals(ticker) && alert.cents() == cents);
    }

    /** Each alert whose stock's price has reached it goes off: a notice, and it's gone. A stock not trading now is left waiting. */
    void checkAlerts(Market market) {
        alerts.removeIf(alert -> {
            Market.Stock stock = market.stock(alert.ticker());
            if (stock == null || !alert.reached(stock.midCents())) {
                return false;
            }
            addNotice(alert.rising() ? "price_alert_rose" : "price_alert_fell", alert.ticker(), Money.format(stock.midCents()),
                    Money.format(alert.cents()));
            return true;
        });
    }

    /** A delisted stock's star and alerts go with it. */
    void forgetStock(String ticker) {
        favourites.remove(ticker);
        alerts.removeIf(alert -> alert.ticker().equals(ticker));
    }

    void addFees(long cents) {
        feesPaid += cents;
        if (feesPaid >= Achievements.CHURN_FEES_CENTS) {
            addAchievement(Achievements.CHURN);
        }
    }

    void recordMarginCallLoss(long cents) {
        worstMarginCall = Math.max(worstMarginCall, cents);
    }

    boolean weekStartUnset() {
        return weekStartProfit == UNSET;
    }

    long weekStartProfit() {
        return weekStartProfit;
    }

    void setWeekStartProfit(long cents) {
        weekStartProfit = cents;
    }

    /** What the shares still held cost, less what the shorts were sold for. */
    long totalCost() {
        return cost.values().stream().mapToLong(Long::longValue).sum();
    }

    /** Whether any position is open, long or short, in a listed stock or one waiting to be resolved. */
    boolean holdsShares() {
        return !shares.isEmpty();
    }

    /** Whether this account has ever done anything, rather than just having looked at a Terminal. */
    boolean isActive() {
        return balance != 0 || realized != 0 || feesPaid != 0 || !shares.isEmpty()
                || luxuriesSpent != 0 || companyProfit != 0;
    }

    public List<PendingOrder> orders() {
        return List.copyOf(orders);
    }

    boolean hasShorts() {
        return shares.values().stream().anyMatch(count -> count < 0);
    }

    /** Buys shares, or buys back part of a short position. It never crosses from short to long in one order. */
    void recordBuy(String ticker, long count, long paid) {
        long held = shares(ticker);
        addBalance(-paid);
        if (held >= 0) {
            cost.merge(ticker, paid, Long::sum);
        } else {
            long closedBasis = closeBasis(ticker, count, -held);
            long profit = -closedBasis - paid;
            realizeTrade(profit);
            if (profit > 0) {
                addAchievement(Achievements.BEAR_MARKET_ENTHUSIAST);
            } else if (-profit >= Achievements.HEAVY_LOSS * -closedBasis) {
                addAchievement(Achievements.BUY_HIGH_SELL_LOW);
            }
        }
        addShares(ticker, count);
    }

    /**
     * Buys long shares whose cost was already escrowed in {@link OrderBook}. {@code refund} is any unused escrow returned to the
     * balance (price improvement or leftover fee escrow), while {@code paid} is the actual cost basis added to the position.
     */
    void recordEscrowedBuy(String ticker, long count, long paid, long refund) {
        if (refund > 0) {
            addBalance(refund);
        }
        cost.merge(ticker, paid, Long::sum);
        addShares(ticker, count);
    }

    /** Sells shares held. */
    void recordSell(String ticker, long count, long received) {
        long closedBasis = closeBasis(ticker, count, shares(ticker));
        addBalance(received);
        addShares(ticker, -count);
        realizeTrade(received - closedBasis);
        if (received > closedBasis && underwater.contains(ticker)) {
            addAchievement(Achievements.DIAMOND_HANDS);
        } else if (closedBasis > 0 && received <= Achievements.HEAVY_LOSS * closedBasis) {
            addAchievement(Achievements.BUY_HIGH_SELL_LOW);
        }
        if (closedBasis > 0 && (double) received >= Achievements.TO_THE_MOON_MULTIPLE * closedBasis) {
            addAchievement(Achievements.TO_THE_MOON);
        }
        if (shares(ticker) == 0) {
            underwater.remove(ticker);
        }
    }

    private void realizeTrade(long profit) {
        realized += profit;
        worstTrade = Math.min(worstTrade, profit);
    }

    /** Sells borrowed shares. */
    void recordShort(String ticker, long count, long received) {
        addBalance(received);
        addShares(ticker, -count);
        cost.merge(ticker, -received, Long::sum);
    }

    /**
     * Settles shares that a reverse split can't turn into whole ones: sells that many of a long for {@code cents}, or buys back
     * that many of a short for it. Unlike a trade it earns no achievements, since the player didn't choose it.
     */
    void settleFraction(String ticker, long count, long cents) {
        long held = shares(ticker);
        if (held > 0) {
            long closedBasis = closeBasis(ticker, count, held);
            addBalance(cents);
            addShares(ticker, -count);
            realized += cents - closedBasis;
        } else if (held < 0) {
            long closedBasis = closeBasis(ticker, count, -held);
            addBalance(-cents);
            addShares(ticker, count);
            realized += -closedBasis - cents;
        }
        if (shares(ticker) == 0) {
            underwater.remove(ticker);
        }
    }

    /** Multiplies a holding by {@code ratio} for a split, or divides it for a reverse split. A reverse split needs a whole result. */
    void splitShares(String ticker, int direction, int ratio) {
        alerts.replaceAll(alert -> alert.ticker().equals(ticker) ? alert.split(direction, ratio) : alert);
        long held = shares(ticker);
        if (held != 0) {
            shares.put(ticker, direction > 0 ? Math.multiplyExact(held, ratio) : held / ratio);
        }
    }

    /** Takes this many of {@code held} shares' worth out of the position's cost and returns that amount. */
    private long closeBasis(String ticker, long count, long held) {
        long basis = cost(ticker);
        if (count >= held) {
            cost.remove(ticker);
            return basis;
        }
        long closed = Money.share(basis, count, held);
        cost.put(ticker, basis - closed);
        return closed;
    }

    /** Money that isn't from a trade: dividends if positive, interest and dividends owed if negative. */
    void addIncome(long cents) {
        balance = Math.addExact(balance, cents);
        realized = Math.addExact(realized, cents);
    }

    /** For saves from before costs were tracked: treats shares with no known cost as bought at this price. */
    void assumeCostIfMissing(String ticker, long pricePerShare) {
        if (shares(ticker) > 0 && !cost.containsKey(ticker)) {
            cost.put(ticker, shares(ticker) * pricePerShare);
        }
    }

    /** Records a cash movement on the account, newest last, capped at {@link #MAX_ACTIVITY}. NPC traders record nothing. */
    void recordActivity(long day, String kind, long cents, String... args) {
        if (trader || cents == 0) {
            return;
        }
        List<String> list = List.of(args);
        if (!activity.isEmpty() && (kind.equals("card") || kind.equals("card_other"))) {
            Entry last = activity.getLast();
            if (last.day() == day && last.kind().equals(kind) && last.args().equals(list)) {
                activity.set(activity.size() - 1, new Entry(day, kind, list, Math.addExact(last.cents(), cents)));
                return;
            }
        }
        activity.add(new Entry(day, kind, list, cents));
        while (activity.size() > MAX_ACTIVITY) {
            activity.removeFirst();
        }
    }

    /** Recent cash movements, oldest first, at most {@link #MAX_ACTIVITY}. */
    public List<Entry> activity() {
        return List.copyOf(activity);
    }

    /** Overflow throws rather than wrapping, because a wrapped debt becomes a fortune that can be withdrawn. */
    void addBalance(long cents) {
        balance = Math.addExact(balance, cents);
    }

    void addShares(String ticker, long count) {
        long updated = shares(ticker) + count;
        if (updated == 0) {
            shares.remove(ticker);
        } else {
            shares.put(ticker, updated);
        }
    }

    PendingOrder addOrder(PendingOrder.Type type, String ticker, long count, long trigger) {
        PendingOrder order = new PendingOrder(nextOrderId++, type, ticker, count, trigger);
        orders.add(order);
        return order;
    }

    boolean removeOrder(long id) {
        return orders.removeIf(order -> order.id() == id);
    }

    void addNotice(Notice notice) {
        addNotice(notice.key(), notice.args().toArray(String[]::new));
    }

    void addNotice(String key, String... args) {
        notices.add(new Notice(key, List.of(args)));
        if (notices.size() > MAX_NOTICES) {
            notices.removeFirst();
        }
    }

    /** Gives every notice written since the last hour ended that hour, for the Inbox. */
    void dateNotices(long hour) {
        notices.replaceAll(notice -> notice.datedAt(hour));
    }

    /** How many notices are waiting for the player. */
    public int noticesWaiting() {
        return notices.size();
    }

    /**
     * Hands over the notices waiting for this player and keeps them in the Inbox, unread until they open it ({@link #readInbox}). Any not dated yet get
     * {@code hour}, which is now.
     */
    public List<Notice> takeNotices(long hour) {
        dateNotices(hour);
        List<Notice> taken = notices.stream().map(Notice::unread).toList();
        notices.clear();
        inbox.addAll(taken);
        while (inbox.size() > MAX_NOTICES) {
            inbox.removeFirst();
        }
        return taken;
    }

    /** Hands over the notices waiting, undated. For tests and code that reads them without a clock. */
    public List<Notice> takeNotices() {
        return takeNotices(Notice.UNDATED);
    }

    /** Throws away the notices waiting, for an account nobody reads. */
    void clearNotices() {
        notices.clear();
    }

    /**
     * Keeps something the player was just told on the Terminal in the Inbox, dated {@code hour}, without handing it over as a notice: the
     * player is looking at it already.
     */
    public void file(String key, List<String> args, long hour) {
        inbox.add(new Notice(key, List.copyOf(args), hour));
        while (inbox.size() > MAX_NOTICES) {
            inbox.removeFirst();
        }
    }

    /** How many letters in the Inbox the player hasn't read. Receipts the player just saw on the Terminal are read. */
    public int unread() {
        return (int) inbox.stream().filter(notice -> !notice.read()).count();
    }

    /** The player is looking at their Inbox: they've read everything in it. Whether anything was unread. */
    public boolean readInbox() {
        boolean any = false;
        for (int i = 0; i < inbox.size(); i++) {
            if (!inbox.get(i).read()) {
                inbox.set(i, inbox.get(i).asRead());
                any = true;
            }
        }
        return any;
    }

    /**
     * The player read a notice where it showed, at the foot of the Terminal's screen: its letter, the newest unread one that says the same,
     * is read. Whether there was one.
     */
    public boolean readNotice(String key, List<String> args) {
        for (int i = inbox.size() - 1; i >= 0; i--) {
            if (!inbox.get(i).read() && inbox.get(i).says(key, args)) {
                inbox.set(i, inbox.get(i).asRead());
                return true;
            }
        }
        return false;
    }

    /** What the player has been told, oldest first. */
    public List<Notice> inbox() {
        return List.copyOf(inbox);
    }

    boolean marginWarned() {
        return marginWarned;
    }

    void setMarginWarned(boolean warned) {
        marginWarned = warned;
    }
}
