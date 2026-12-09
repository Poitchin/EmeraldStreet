package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything a terminal screen shows. An update that {@code opens} a Terminal asks the client to open the screen, and says which
 * Terminal, plain or gilded, for its case; other updates only refresh a screen that is already open. {@code answer} is what the server said to the player's last request, if this update is the answer.
 */
public record TerminalUpdate(Opens opens, boolean marketOpen, long balance, long realized, long marginValue, long exposure, long borrowed,
                             List<Quote> quotes, List<Headline> news, List<Report> reports, List<Order> orders, Answer answer, Tax tax,
                             Desk desk) implements CustomPacketPayload {
    public TerminalUpdate(Opens opens, boolean marketOpen, long balance, long realized, long marginValue, long exposure, long borrowed,
                          List<Quote> quotes, List<Headline> news, List<Report> reports, List<Order> orders, String status, List<String> statusArgs,
                          Tax tax, Desk desk) {
        this(opens, marketOpen, balance, realized, marginValue, exposure, borrowed, quotes, news, reports, orders,
                new Answer(status, statusArgs, true), tax, desk);
    }

    /**
     * What an update opens: nothing, for one that refreshes a screen already open, or the screen of a plain or a gilded Terminal. It
     * rides in the flag that used to say only whether to open, as the update's codec has no room for another field.
     */
    public enum Opens {
        NOTHING, TERMINAL, GILDED_TERMINAL;

        static final StreamCodec<ByteBuf, Opens> STREAM_CODEC = ByteBufCodecs.VAR_INT.map(
                id -> id > 0 && id < values().length ? values()[id] : NOTHING, Opens::ordinal);
    }

    /** Whether this update asks the client to open the screen. */
    public boolean opening() {
        return opens != Opens.NOTHING;
    }

    /** A translation key under {@code emeraldstreet.status}, empty if this update reports nothing, and what it fills in. */
    public String status() {
        return answer.status();
    }

    public List<String> statusArgs() {
        return answer.args();
    }

    /** Whether the app on screen should ask again for its own packet (the Firm's company, the rankings and so on). */
    public boolean refresh() {
        return answer.refresh();
    }

    /**
     * The status line's key and arguments, kept apart only because a stream codec can't have more than 14 fields, and whether the app on
     * screen should ask again for its own packet. That's after the hour, after the player's own action, and for the owner of a company
     * someone else just traded; not after every trade anyone makes, which would have every viewer ask on every trade.
     */
    public record Answer(String status, List<String> args, boolean refresh) {
        /** An update that reports nothing and asks for nothing: what everyone else at a Terminal is sent after a trade. */
        public static final Answer QUIET = new Answer("", List.of(), false);
        /** An update that reports nothing, after which the app on screen asks again for its own packet. */
        public static final Answer REFRESH = new Answer("", List.of(), true);
        static final StreamCodec<ByteBuf, Answer> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.ID), Answer::status,
                ByteBufCodecs.stringUtf8(TextLimits.MESSAGE).apply(ByteBufCodecs.list(8)), Answer::args,
                ByteBufCodecs.BOOL, Answer::refresh,
                Answer::new);
    }

    /**
     * The player's own desk: their Inbox, newest first, and the count on each app's icon.
     *
     * @param badges an app's ID ({@code boardroom}, {@code hiring}) and how many things wait for an answer there, read from the state;
     *               and {@code inbox}, how many notices came since the player last opened it
     * @param hour   the market's hour now, counted from its first, so that the Terminal can say which day something happened on
     * @param toBell game hours until the market next opens or closes, whichever comes first
     * @param shop   what the Shop sells, and what this player could spend there
     * @param watch  the stocks this player starred and the price alerts they set
     * @param signed whether this player has agreed to the account agreement and so has an account. Until then a Terminal shows only the
     *               agreement, and this update shows an empty account
     */
    public record Desk(List<Letter> inbox, Map<String, Integer> badges, long hour, int toBell, Shop shop, Watch watch, boolean signed) {
        public static final Desk NONE = new Desk(List.of(), Map.of(), 0, 0, Shop.NONE, Watch.NONE, true);
        static final StreamCodec<ByteBuf, Desk> STREAM_CODEC = StreamCodec.composite(
                Letter.STREAM_CODEC.apply(ByteBufCodecs.list(64)), Desk::inbox,
                ByteBufCodecs.map(HashMap::new, ByteBufCodecs.stringUtf8(TextLimits.WORD), ByteBufCodecs.VAR_INT, 16), Desk::badges,
                ByteBufCodecs.VAR_LONG, Desk::hour,
                ByteBufCodecs.VAR_INT, Desk::toBell,
                Shop.STREAM_CODEC, Desk::shop,
                Watch.STREAM_CODEC, Desk::watch,
                ByteBufCodecs.BOOL, Desk::signed,
                Desk::new);

        public int badge(String app) {
            return badges.getOrDefault(app, 0);
        }
    }

    /** The stocks a player starred in the Market's list, and their price alerts, each their own and no one else's. */
    public record Watch(List<String> favourites, List<Alert> alerts) {
        public static final Watch NONE = new Watch(List.of(), List.of());
        static final StreamCodec<ByteBuf, Watch> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD).apply(ByteBufCodecs.list(64)), Watch::favourites,
                Alert.STREAM_CODEC.apply(ByteBufCodecs.list(16)), Watch::alerts,
                Watch::new);

        public boolean starred(String ticker) {
            return favourites.contains(ticker);
        }
    }

    /** A price alert: it goes off when the stock's price reaches {@code cents}, rising or falling to it. */
    public record Alert(String ticker, long cents, boolean rising) {
        static final StreamCodec<ByteBuf, Alert> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Alert::ticker,
                ByteBufCodecs.VAR_LONG, Alert::cents,
                ByteBufCodecs.BOOL, Alert::rising,
                Alert::new);
    }

    /**
     * The Shop app: the luxuries this server sells, in its files' order, and what this player could spend on them, which is what they
     * could withdraw. Prices are the ones a purchase must name: the server refuses a price that has changed.
     *
     * @param spendable what could leave the account for the Shop now
     */
    public record Shop(long spendable, List<Shelf> shelf) {
        public static final Shop NONE = new Shop(0, List.of());
        static final StreamCodec<ByteBuf, Shop> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, Shop::spendable,
                Shelf.STREAM_CODEC.apply(ByteBufCodecs.list(64)), Shop::shelf,
                Shop::new);
    }

    /**
     * One luxury on the Shop's shelf, and where this player stands with it.
     *
     * @param id      the luxury's ID with its namespace, such as {@code emeraldstreet:suit}
     * @param item    the ID of the first item it hands over, for its picture, and its name when the lang file has none
     * @param maker   the ticker printed on its label, or empty
     * @param plan    this player's weekly charge for it: {@code none}, {@code on} (this week paid, renewing), {@code ending} (this week paid,
     *                then it stops), {@code due} (renewing, this week not charged yet) or {@code off} (lapsed or cancelled)
     * @param waiting how many of it are bought and waiting at the counter for room in the inventory
     * @param left           how many of its limited edition are still to sell, 0 once it's sold out, or -1 for a luxury with no edition
     * @param revised        whether its price has risen since the edition opened. The Shop says so in words, never by how much
     * @param taxCents       the luxury tax in force on top of the price, or 0
     * @param weeklyTaxCents the same on top of each week after the first
     */
    public record Shelf(String id, String item, String maker, long priceCents, long weeklyCents, String plan, int waiting, int left,
                        boolean revised, long taxCents, long weeklyTaxCents) {
        public boolean soldOut() {
            return left == 0;
        }

        /** What buying one costs, tax included: what the Buy key sends, and the server must match. */
        public long totalCents() {
            return priceCents + taxCents;
        }

        static final StreamCodec<ByteBuf, Shelf> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.ID), Shelf::id,
                ByteBufCodecs.stringUtf8(TextLimits.ID), Shelf::item,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Shelf::maker,
                ByteBufCodecs.VAR_LONG, Shelf::priceCents,
                ByteBufCodecs.VAR_LONG, Shelf::weeklyCents,
                ByteBufCodecs.stringUtf8(8), Shelf::plan,
                ByteBufCodecs.VAR_INT, Shelf::waiting,
                ByteBufCodecs.VAR_INT, Shelf::left,
                ByteBufCodecs.BOOL, Shelf::revised,
                ByteBufCodecs.VAR_LONG, Shelf::taxCents,
                ByteBufCodecs.VAR_LONG, Shelf::weeklyTaxCents,
                Shelf::new);
    }

    /**
     * One notice in the Inbox.
     *
     * @param day     the market day it happened on, or -1 if that isn't known, as for one saved before the Inbox
     * @param urgent  whether it wanted something of the player soon, when it came
     */
    /** A letter in the Inbox; {@code fresh} until the player has read it. */
    public record Letter(String key, List<String> args, long day, boolean urgent, boolean fresh) {
        static final StreamCodec<ByteBuf, Letter> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Letter::key,
                ByteBufCodecs.stringUtf8(TextLimits.MESSAGE).apply(ByteBufCodecs.list(8)), Letter::args,
                ByteBufCodecs.VAR_LONG, Letter::day,
                ByteBufCodecs.BOOL, Letter::urgent,
                ByteBufCodecs.BOOL, Letter::fresh,
                Letter::new);
    }
    /**
     * The Ministry app: this player's tax and the Treasury, which is public.
     *
     * @param ratePercent    the tax rate, or 0 while an operator has tax off
     * @param taxable        realized profit since tax was last settled
     * @param carried        realized losses carried forward
     * @param owed           tax due on the next tax day so far, which can't be withdrawn
     * @param paid           tax paid to date
     * @param hoursToTaxDay  hours until the next tax day
     * @param collected      tax collected from every player to date
     */
    public record Tax(int ratePercent, long taxable, long carried, long owed, long paid, long hoursToTaxDay, long treasury, long collected,
                      boolean loans, long loansOut, long loanBanDays, Policies policies, Owing owing) {
        public static final Tax NONE = new Tax(0, 0, 0, 0, 0, 0, 0, 0, false, 0, 0, Policies.NONE, Owing.NONE);
        static final StreamCodec<ByteBuf, Tax> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Tax::ratePercent,
                ByteBufCodecs.VAR_LONG, Tax::taxable,
                ByteBufCodecs.VAR_LONG, Tax::carried,
                ByteBufCodecs.VAR_LONG, Tax::owed,
                ByteBufCodecs.VAR_LONG, Tax::paid,
                ByteBufCodecs.VAR_LONG, Tax::hoursToTaxDay,
                ByteBufCodecs.VAR_LONG, Tax::treasury,
                ByteBufCodecs.VAR_LONG, Tax::collected,
                ByteBufCodecs.BOOL, Tax::loans,
                ByteBufCodecs.VAR_LONG, Tax::loansOut,
                ByteBufCodecs.VAR_LONG, Tax::loanBanDays,
                Policies.STREAM_CODEC, Tax::policies,
                Owing.STREAM_CODEC, Tax::owing,
                Tax::new);

        public long arrears() {
            return owing.arrears();
        }

        public boolean frozen() {
            return owing.frozen();
        }
    }

    /**
     * Unpaid tax, this player's corporate tax, and how far the brokers trust them, kept apart from {@link Tax} only because a stream
     * codec can't have more than 14 fields.
     *
     * @param companyGains        profit taken out of companies since the last tax day, beyond what was put in
     * @param companyBasis        what the player has put into companies and not yet had back
     * @param corporatePaid       this player's corporate tax to date
     * @param corporateCollected  corporate tax from all players
     * @param trusted             the most this player may borrow, loans and shorts together ({@code Exchange.borrowLimit})
     * @param withdrawable        what could leave the account now ({@code Exchange.freeToWithdraw}): the balance less tax set aside,
     *                            what stands behind shorts and anything else held back
     * @param card                the account's bank card and what a new one costs
     */
    public record Owing(long arrears, boolean frozen, long companyGains, long companyBasis, long corporatePaid, long corporateCollected,
                        long trusted, long withdrawable, CardInfo card) {
        public static final Owing NONE = new Owing(0, false, 0, 0, 0, 0, 0, 0, CardInfo.NONE);
        static final StreamCodec<ByteBuf, Owing> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, Owing::arrears,
                ByteBufCodecs.BOOL, Owing::frozen,
                ByteBufCodecs.VAR_LONG, Owing::companyGains,
                ByteBufCodecs.VAR_LONG, Owing::companyBasis,
                ByteBufCodecs.VAR_LONG, Owing::corporatePaid,
                ByteBufCodecs.VAR_LONG, Owing::corporateCollected,
                ByteBufCodecs.VAR_LONG, Owing::trusted,
                ByteBufCodecs.VAR_LONG, Owing::withdrawable,
                CardInfo.STREAM_CODEC, Owing::card,
                Owing::new);

        public int cardNumber() {
            return card.number();
        }

        public boolean cardActive() {
            return card.active();
        }

        public boolean cardOwed() {
            return card.owed();
        }

        public long cardFee() {
            return card.fee();
        }
    }

    /**
     * The account's bank card: which number is the latest, whether it's honoured and still waits to be handed over, what a new one costs
     * now, and the look it was ordered in.
     *
     * @param number  how many bank cards the account was issued, and so the latest's number; 0 before the first
     * @param active  whether the latest card is honoured
     * @param owed    whether the latest card waits for room in the inventory
     * @param fee     what a card costs now, any levy on it included
     * @param design  the look the latest card was ordered in ({@code content/CardDesign})
     */
    public record CardInfo(int number, boolean active, boolean owed, long fee, String design, Use use) {
        public static final CardInfo NONE = new CardInfo(0, false, false, 0, "emerald", Use.NONE);
        static final StreamCodec<ByteBuf, CardInfo> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CardInfo::number,
                ByteBufCodecs.BOOL, CardInfo::active,
                ByteBufCodecs.BOOL, CardInfo::owed,
                ByteBufCodecs.VAR_LONG, CardInfo::fee,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), CardInfo::design,
                Use.STREAM_CODEC, CardInfo::use,
                CardInfo::new);

        /**
         * How the owner's cards are used: their daily limit, what's spent today, and when a card was last used and by whom (only
         * whether it was someone else, never who: the Inbox names them).
         *
         * @param perDay      whole emeralds a day, 0 for no limit
         * @param spentToday  whole emeralds spent today
         * @param hoursAgo    hours since a card was last used, or -1 if never
         * @param byOther     whether that was someone other than the owner
         */
        public record Use(long perDay, long spentToday, long hoursAgo, boolean byOther) {
            public static final Use NONE = new Use(0, 0, -1, false);
            static final StreamCodec<ByteBuf, Use> STREAM_CODEC = StreamCodec.composite(
                    ByteBufCodecs.VAR_LONG, Use::perDay,
                    ByteBufCodecs.VAR_LONG, Use::spentToday,
                    ByteBufCodecs.VAR_LONG, Use::hoursAgo,
                    ByteBufCodecs.BOOL, Use::byOther,
                    Use::new);
        }
    }

    /**
     * The Ministry's measures, which are public, and what its thermostat made of the ledger, as a word.
     *
     * @param reading       a {@code Ministry.Reading} id
     * @param daysToReview  days until the thermostat next reads the ledger
     */
    public record Policies(boolean enabled, String reading, long daysToReview, List<Measure> measures) {
        public static final Policies NONE = new Policies(false, "unread", 0, List.of());
        static final StreamCodec<ByteBuf, Policies> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, Policies::enabled,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Policies::reading,
                ByteBufCodecs.VAR_LONG, Policies::daysToReview,
                Measure.STREAM_CODEC.apply(ByteBufCodecs.list(8)), Policies::measures,
                Policies::new);
    }

    /**
     * One measure announced or in force.
     *
     * @param stance   1 if it eases, -1 if it tightens
     * @param startsIn days until it takes effect, 0 once it has
     * @param endsIn   days until it lapses
     */
    public record Measure(String id, int stance, long startsIn, long endsIn) {
        static final StreamCodec<ByteBuf, Measure> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(32), Measure::id,
                ByteBufCodecs.VAR_INT, Measure::stance,
                ByteBufCodecs.VAR_LONG, Measure::startsIn,
                ByteBufCodecs.VAR_LONG, Measure::endsIn,
                Measure::new);
    }

    public record Order(long id, String type, String ticker, long shares, long trigger) {
        static final StreamCodec<ByteBuf, Order> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, Order::id,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Order::type,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Order::ticker,
                ByteBufCodecs.VAR_LONG, Order::shares,
                ByteBufCodecs.VAR_LONG, Order::trigger,
                Order::new);
    }

    /**
     * Newest first.
     *
     * @param ticker the company the headline is about, as its own text already says, or empty for one about the whole market
     */
    public record Headline(String id, int direction, long hoursAgo, List<String> args, String ticker, String story, boolean developing, int wording) {
        static final StreamCodec<ByteBuf, Headline> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Headline::id,
                ByteBufCodecs.VAR_INT, Headline::direction,
                ByteBufCodecs.VAR_LONG, Headline::hoursAgo,
                ByteBufCodecs.stringUtf8(TextLimits.MESSAGE).apply(ByteBufCodecs.list(8)), Headline::args,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Headline::ticker,
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Headline::story,
                ByteBufCodecs.BOOL, Headline::developing,
                ByteBufCodecs.VAR_INT, Headline::wording,
                Headline::new);

        /** A headline that isn't part of a story. */
        public Headline(String id, int direction, long hoursAgo, List<String> args, String ticker) {
            this(id, direction, hoursAgo, args, ticker, "", false, 0);
        }

        /** Whether it's the opening of a story, rather than an ending or no story's. */
        public boolean opensStory() {
            return !story.isEmpty() && story.equals(id);
        }

        /** Whether it's a story's ending. */
        public boolean endsStory() {
            return !story.isEmpty() && !story.equals(id);
        }
    }

    /** Newest first. Words only: a report never carries a figure. */
    public record Report(String ticker, int result, int line, long hoursAgo) {
        static final StreamCodec<ByteBuf, Report> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Report::ticker,
                ByteBufCodecs.VAR_INT, Report::result,
                ByteBufCodecs.VAR_INT, Report::line,
                ByteBufCodecs.VAR_LONG, Report::hoursAgo,
                Report::new);
    }

    /**
     * @param name          a translation key, or the name itself if no translation has that key
     * @param hoursToReport hours until its next report is due, which is 0 if it's waiting for the open
     * @param splits        splits less reverse splits so far, which the client needs to estimate an order
     * @param listed        a player company's shares, or {@link Listed#NONE}
     */
    public record Quote(String ticker, String name, long startCents, long mid, long owned, long cost, List<Long> history, List<Long> daily,
                        long hoursToReport, int splits, Profile profile, Listed listed) {
        static final StreamCodec<ByteBuf, Quote> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Quote::ticker,
                ByteBufCodecs.stringUtf8(128), Quote::name,
                ByteBufCodecs.VAR_LONG, Quote::startCents,
                ByteBufCodecs.VAR_LONG, Quote::mid,
                ByteBufCodecs.VAR_LONG, Quote::owned,
                ByteBufCodecs.VAR_LONG, Quote::cost,
                ByteBufCodecs.VAR_LONG.apply(ByteBufCodecs.list(64)), Quote::history,
                ByteBufCodecs.VAR_LONG.apply(ByteBufCodecs.list(128)), Quote::daily,
                ByteBufCodecs.VAR_LONG, Quote::hoursToReport,
                ByteBufCodecs.VAR_INT, Quote::splits,
                Profile.STREAM_CODEC, Quote::profile,
                Listed.STREAM_CODEC, Quote::listed,
                Quote::new);
    }

    /** One major public shareholder of a listed player company. */
    public record Holder(String name, long shares) {
        static final StreamCodec<ByteBuf, Holder> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Holder::name,
                ByteBufCodecs.VAR_LONG, Holder::shares,
                Holder::new);
    }

    /**
     * Public prospectus of a listed player company, shown on the Market's About tab. Contains only observable public facts and
     * words-only performance tiers, never hidden staff skill or personality.
     *
     * @param ownerName     the founder's name
     * @param businessType  the {@code BusinessType}'s ID
     * @param daysRun       days of business the company has run
     * @param daysListed    calendar days since the company went public
     * @param awayDays      0 if the owner was seen recently, otherwise days since they were last online
     * @param weekTier      last week's performance tier (0 = new, 1 = loss, 2 = flat, 3 = steady, 4 = strong)
     * @param dividendsPaid total cents paid out to public shareholders as dividends
     * @param publicHolders total number of public accounts holding shares
     * @param majorHolders  up to the top 3 public shareholders by shares held
     * @param interimCeo    whether a Manager (or co-op grace window) is currently acting as Interim CEO while the owner is away
     * @param paused        whether operations are paused waiting for an absent owner (after Interim CEO expires, before Receivership)
     * @param receivership  whether the company is in Receivership (operations paused; public holders may redeem at book)
     * @param noManager     whether this non-co-op firm currently has no Manager employed (so it runs unattended while the owner is away)
     * @param pensionPercent whole percentage of total shares held by the Ministry Pension Fund, or 0 if none
     */
    public record Prospectus(String ownerName, String businessType, long daysRun, long daysListed, long awayDays, int weekTier,
                             long dividendsPaid, int publicHolders, List<Holder> majorHolders, boolean interimCeo,
                             boolean paused, boolean receivership, boolean noManager, int pensionPercent) {
        public static final Prospectus NONE = new Prospectus("", "", 0, 0, 0, 0, 0, 0, List.of(), false, false, false, false, 0);
        static final StreamCodec<ByteBuf, Prospectus> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Prospectus::ownerName,
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Prospectus::businessType,
                ByteBufCodecs.VAR_LONG, Prospectus::daysRun,
                ByteBufCodecs.VAR_LONG, Prospectus::daysListed,
                ByteBufCodecs.VAR_LONG, Prospectus::awayDays,
                ByteBufCodecs.VAR_INT, Prospectus::weekTier,
                ByteBufCodecs.VAR_LONG, Prospectus::dividendsPaid,
                ByteBufCodecs.VAR_INT, Prospectus::publicHolders,
                Holder.STREAM_CODEC.apply(ByteBufCodecs.list(3)), Prospectus::majorHolders,
                ByteBufCodecs.BOOL, Prospectus::interimCeo,
                ByteBufCodecs.BOOL, Prospectus::paused,
                ByteBufCodecs.BOOL, Prospectus::receivership,
                ByteBufCodecs.BOOL, Prospectus::noManager,
                ByteBufCodecs.VAR_INT, Prospectus::pensionPercent,
                Prospectus::new);

        public Prospectus(String ownerName, String businessType, long daysRun, long daysListed, long awayDays, int weekTier,
                          long dividendsPaid, int publicHolders, List<Holder> majorHolders, boolean interimCeo,
                          boolean paused, boolean receivership, boolean noManager) {
            this(ownerName, businessType, daysRun, daysListed, awayDays, weekTier, dividendsPaid, publicHolders, majorHolders,
                    interimCeo, paused, receivership, noManager, 0);
        }

        public Prospectus(String ownerName, String businessType, long daysRun, long daysListed, long awayDays, int weekTier,
                          long dividendsPaid, int publicHolders, List<Holder> majorHolders) {
            this(ownerName, businessType, daysRun, daysListed, awayDays, weekTier, dividendsPaid, publicHolders, majorHolders,
                    false, false, false, false, 0);
        }
    }

    /** One aggregated price level on a listed player company's order book. */
    public record BookLevel(long priceCents, long shares) {
        static final StreamCodec<ByteBuf, BookLevel> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, BookLevel::priceCents,
                ByteBufCodecs.VAR_LONG, BookLevel::shares,
                BookLevel::new);
    }

    /** One of the viewer's own resting orders on a listed player company's order book. */
    public record BookOrder(long id, boolean buy, long shares, long priceCents, boolean founder) {
        static final StreamCodec<ByteBuf, BookOrder> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, BookOrder::id,
                ByteBufCodecs.BOOL, BookOrder::buy,
                ByteBufCodecs.VAR_LONG, BookOrder::shares,
                ByteBufCodecs.VAR_LONG, BookOrder::priceCents,
                ByteBufCodecs.BOOL, BookOrder::founder,
                BookOrder::new);
    }

    /**
     * Top bid/ask depth and the viewer's resting orders for one listed player company.
     *
     * @param lastTradeDaysAgo calendar days since the last matched P2P/buyback trade, or {@code -1} if untraded
     */
    public record BookView(List<BookLevel> bids, List<BookLevel> asks, List<BookOrder> mine, long lastTradeDaysAgo) {
        public static final BookView NONE = new BookView(List.of(), List.of(), List.of(), -1L);
        static final StreamCodec<ByteBuf, BookView> STREAM_CODEC = StreamCodec.composite(
                BookLevel.STREAM_CODEC.apply(ByteBufCodecs.list(8)), BookView::bids,
                BookLevel.STREAM_CODEC.apply(ByteBufCodecs.list(8)), BookView::asks,
                BookOrder.STREAM_CODEC.apply(ByteBufCodecs.list(16)), BookView::mine,
                ByteBufCodecs.VAR_LONG, BookView::lastTradeDaysAgo,
                BookView::new);

        public BookView(List<BookLevel> bids, List<BookLevel> asks, List<BookOrder> mine) {
            this(bids, asks, mine, -1L);
        }

        public long bestBid() {
            return bids.isEmpty() ? 0 : bids.getFirst().priceCents();
        }

        public long bestAsk() {
            return asks.isEmpty() ? 0 : asks.getFirst().priceCents();
        }
    }

    /**
     * A listed player company, whose shares trade on the P2P order book alongside its primary offering. Book value is public: it's
     * what a share is a claim on.
     *
     * @param bookCents            book value per share
     * @param premiumPercent       what a new primary share costs above book value
     * @param buybackRoomCents     what the vault can spend on voluntary buybacks
     * @param payoutPercent        automatic payday dividend policy (0, 25, 50, or 75%)
     * @param pendingPayoutPercent scheduled lower payout policy waiting out its 7-day notice period, or -1
     * @param payoutChangeDays     days remaining until {@code pendingPayoutPercent} takes effect, or 0
     * @param offeringLeft         primary shares currently available to buy from the vault (0 if closed)
     * @param book                 top bids/asks and the viewer's resting orders for this ticker
     */
    public record Listed(long founderShares, long publicShares, int premiumPercent, long bookCents, long buybackRoomCents, int carryPercent,
                         int scalePercent, Prospectus prospectus, int payoutPercent, int pendingPayoutPercent, long payoutChangeDays,
                         long offeringLeft, BookView book) {
        public static final Listed NONE = new Listed(0, 0, 0, 0, 0, 0, 100, Prospectus.NONE, 0, -1, 0, 0, BookView.NONE);

        /** The same shares, with these as the viewer's own resting orders. */
        public Listed withMine(List<BookOrder> mine) {
            return new Listed(founderShares, publicShares, premiumPercent, bookCents, buybackRoomCents, carryPercent, scalePercent, prospectus,
                    payoutPercent, pendingPayoutPercent, payoutChangeDays, offeringLeft,
                    new BookView(book.bids(), book.asks(), mine, book.lastTradeDaysAgo()));
        }
        static final StreamCodec<ByteBuf, Listed> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, Listed::founderShares,
                ByteBufCodecs.VAR_LONG, Listed::publicShares,
                ByteBufCodecs.VAR_INT, Listed::premiumPercent,
                ByteBufCodecs.VAR_LONG, Listed::bookCents,
                ByteBufCodecs.VAR_LONG, Listed::buybackRoomCents,
                ByteBufCodecs.VAR_INT, Listed::carryPercent,
                ByteBufCodecs.VAR_INT, Listed::scalePercent,
                Prospectus.STREAM_CODEC, Listed::prospectus,
                ByteBufCodecs.VAR_INT, Listed::payoutPercent,
                ByteBufCodecs.VAR_INT, Listed::pendingPayoutPercent,
                ByteBufCodecs.VAR_LONG, Listed::payoutChangeDays,
                ByteBufCodecs.VAR_LONG, Listed::offeringLeft,
                BookView.STREAM_CODEC, Listed::book,
                Listed::new);

        public Listed(long founderShares, long publicShares, int premiumPercent, long bookCents, long buybackRoomCents, int carryPercent,
                      int scalePercent) {
            this(founderShares, publicShares, premiumPercent, bookCents, buybackRoomCents, carryPercent, scalePercent, Prospectus.NONE,
                    0, -1, 0, Math.max(0, founderShares - publicShares), BookView.NONE);
        }

        public Listed(long founderShares, long publicShares, int premiumPercent, long bookCents, long buybackRoomCents, int carryPercent,
                      int scalePercent, Prospectus prospectus) {
            this(founderShares, publicShares, premiumPercent, bookCents, buybackRoomCents, carryPercent, scalePercent, prospectus,
                    0, -1, 0, Math.max(0, founderShares - publicShares), BookView.NONE);
        }

        public boolean exists() {
            return founderShares > 0;
        }

        /** How many more primary shares the vault is currently offering. */
        public long sharesLeft() {
            return offeringLeft;
        }

        /** What a new primary share costs before the 1% brokerage fee. */
        public double issueCents() {
            return bookCents * (1 + premiumPercent / 100.0);
        }

        public boolean inReceivership() {
            return prospectus.receivership();
        }

        public boolean interimCeo() {
            return prospectus.interimCeo();
        }
    }

    /** What a player does that helps the company, straight from its file. The client finds the names. */
    public record Activity(String stat, String target, float weight) {
        static final StreamCodec<ByteBuf, Activity> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Activity::stat,
                ByteBufCodecs.stringUtf8(256), Activity::target,
                ByteBufCodecs.FLOAT, Activity::weight,
                Activity::new);
    }

    /**
     * The About page. Nothing here comes from fair value.
     *
     * @param swing          a word for how much its price moves, see {@code Company.swingWord}
     * @param beta           a word for how it follows the market, see {@code Company.betaWord}
     * @param dividend       the share of its price paid each week
     * @param held           shares held by accounts, or -1 if too few hold any to say
     * @param shorted        shares sold short, or -1 if too few are short to say
     * @param lastSplit      +1 if the last split was a split, -1 for a reverse split, 0 if never
     * @param splitHoursAgo  hours since that split
     * @param distressed     whether this company is currently on creditor watch (from visible price alone)
     */
    public record Profile(String swing, String beta, float dividend, List<Activity> activity, long held, int holders, long shorted,
                          int shorters, int lastSplit, long splitHoursAgo, boolean distressed) {
        public static final Profile NONE = new Profile("", "", 0, List.of(), -1, 0, -1, 0, 0, 0, false);
        static final StreamCodec<ByteBuf, Profile> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Profile::swing,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Profile::beta,
                ByteBufCodecs.FLOAT, Profile::dividend,
                Activity.STREAM_CODEC.apply(ByteBufCodecs.list(16)), Profile::activity,
                ByteBufCodecs.VAR_LONG, Profile::held,
                ByteBufCodecs.VAR_INT, Profile::holders,
                ByteBufCodecs.VAR_LONG, Profile::shorted,
                ByteBufCodecs.VAR_INT, Profile::shorters,
                ByteBufCodecs.VAR_INT, Profile::lastSplit,
                ByteBufCodecs.VAR_LONG, Profile::splitHoursAgo,
                ByteBufCodecs.BOOL, Profile::distressed,
                Profile::new);
    }

    public static final int MAX_QUOTES = 256;
    public static final Type<TerminalUpdate> TYPE = new Type<>(Constants.id("terminal_update"));
    public static final StreamCodec<ByteBuf, TerminalUpdate> STREAM_CODEC = StreamCodec.composite(
            Opens.STREAM_CODEC, TerminalUpdate::opens,
            ByteBufCodecs.BOOL, TerminalUpdate::marketOpen,
            ByteBufCodecs.VAR_LONG, TerminalUpdate::balance,
            ByteBufCodecs.VAR_LONG, TerminalUpdate::realized,
            ByteBufCodecs.VAR_LONG, TerminalUpdate::marginValue,
            ByteBufCodecs.VAR_LONG, TerminalUpdate::exposure,
            ByteBufCodecs.VAR_LONG, TerminalUpdate::borrowed,
            Quote.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_QUOTES)), TerminalUpdate::quotes,
            Headline.STREAM_CODEC.apply(ByteBufCodecs.list(64)), TerminalUpdate::news,
            Report.STREAM_CODEC.apply(ByteBufCodecs.list(64)), TerminalUpdate::reports,
            Order.STREAM_CODEC.apply(ByteBufCodecs.list(64)), TerminalUpdate::orders,
            Answer.STREAM_CODEC, TerminalUpdate::answer,
            Tax.STREAM_CODEC, TerminalUpdate::tax,
            Desk.STREAM_CODEC, TerminalUpdate::desk,
            TerminalUpdate::new);

    @Override
    public Type<TerminalUpdate> type() {
        return TYPE;
    }
}
