package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Advice;
import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Dig;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Growth;
import com.github.poitchin.emeraldstreet.market.Harvest;
import com.github.poitchin.emeraldstreet.market.Listing;
import com.github.poitchin.emeraldstreet.market.Offer;
import com.github.poitchin.emeraldstreet.market.Person;
import com.github.poitchin.emeraldstreet.market.PlayerCompany;
import com.github.poitchin.emeraldstreet.market.Pool;
import com.github.poitchin.emeraldstreet.market.SavedCodecs;
import com.github.poitchin.emeraldstreet.market.Scandal;
import com.github.poitchin.emeraldstreet.market.Strike;
import com.github.poitchin.emeraldstreet.market.Shelves;
import com.github.poitchin.emeraldstreet.market.Staff;
import com.github.poitchin.emeraldstreet.market.Trader;
import com.github.poitchin.emeraldstreet.market.Venture;
import com.github.poitchin.emeraldstreet.market.Voyage;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * A player's own company, sent only to them while they look at the Firm tab. Hidden values, such as a trader's real skill or
 * personality, are never in it: only the words a CV or review uses, and the public trading record.
 *
 * @param name    empty if the player has no company
 * @param ticker  the company's ticker, or empty while it's private
 * @param figures see the accessors below
 */
public record TerminalCompany(boolean enabled, String name, String business, String ticker, List<Long> figures, List<PersonView> staff,
                              List<PersonView> candidates, Decisions decisions, Rivalry rivalry, Picket picket,
                              ListingView listingView, TeamSummary teamSummary) implements CustomPacketPayload {
    public static final TerminalCompany NONE_DISABLED = new TerminalCompany(false, "", "", "", List.of(), List.of(), List.of(),
            Decisions.NONE, Rivalry.NONE, Picket.NONE, ListingView.NONE, TeamSummary.NONE);
    public static final TerminalCompany NONE = new TerminalCompany(true, "", "", "", List.of(), List.of(), List.of(),
            Decisions.NONE, Rivalry.NONE, Picket.NONE, ListingView.NONE, TeamSummary.NONE);

    /** Coarse last-week earnings breakdown by role, sent only to the company's owner. */
    public record TeamSummary(long baseEarned, long managerDelta, long accountantSaved, long leadsDelta, long capped,
                              boolean managerUnderstaffed, boolean hasSummary, long managerWage, long accountantWage,
                              long otherCosts, long crewPay, long leadsWage) {
        public static final TeamSummary NONE = new TeamSummary(0, 0, 0, 0, 0, false, false, 0, 0, 0, 0, 0);
        static final StreamCodec<ByteBuf, TeamSummary> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, TeamSummary::baseEarned,
                ByteBufCodecs.VAR_LONG, TeamSummary::managerDelta,
                ByteBufCodecs.VAR_LONG, TeamSummary::accountantSaved,
                ByteBufCodecs.VAR_LONG, TeamSummary::leadsDelta,
                ByteBufCodecs.VAR_LONG, TeamSummary::capped,
                ByteBufCodecs.BOOL, TeamSummary::managerUnderstaffed,
                ByteBufCodecs.BOOL, TeamSummary::hasSummary,
                ByteBufCodecs.VAR_LONG, TeamSummary::managerWage,
                ByteBufCodecs.VAR_LONG, TeamSummary::accountantWage,
                ByteBufCodecs.VAR_LONG, TeamSummary::otherCosts,
                ByteBufCodecs.VAR_LONG, TeamSummary::crewPay,
                ByteBufCodecs.VAR_LONG, TeamSummary::leadsWage,
                TeamSummary::new);

        public TeamSummary(long baseEarned, long managerDelta, long accountantSaved, long leadsDelta, long capped,
                           boolean managerUnderstaffed, boolean hasSummary) {
            this(baseEarned, managerDelta, accountantSaved, leadsDelta, capped, managerUnderstaffed, hasSummary, 0, 0, 0, 0, 0);
        }

        public TeamSummary(long baseEarned, long managerDelta, long accountantSaved, long leadsDelta, long capped,
                           boolean managerUnderstaffed, boolean hasSummary, long managerWage, long accountantWage) {
            this(baseEarned, managerDelta, accountantSaved, leadsDelta, capped, managerUnderstaffed, hasSummary,
                    managerWage, accountantWage, 0, 0, 0);
        }

        static TeamSummary of(PlayerCompany.WeeklySummary summary) {
            return new TeamSummary(summary.baseEarnedCents(), summary.managerDeltaCents(), summary.accountantSavedCents(),
                    summary.leadsDeltaCents(), summary.cappedCents(), summary.managerUnderstaffed(), summary.hasSummary(),
                    summary.managerWageCents(), summary.accountantWageCents(), summary.otherCostsCents(),
                    summary.crewPayCents(), summary.leadsWageCents());
        }
    }

    /** All five business-type decisions grouped into one sub-record so {@link TerminalCompany} stays well under the 14-field codec limit. */
    public record Decisions(Expedition expedition, Farm farm, Quarry quarry, Store store, Startup startup) {
        public static final Decisions NONE = new Decisions(Expedition.NONE, Farm.NONE, Quarry.NONE, Store.NONE, Startup.NONE);
        static final StreamCodec<ByteBuf, Decisions> STREAM_CODEC = StreamCodec.composite(
                Expedition.STREAM_CODEC, Decisions::expedition,
                Farm.STREAM_CODEC, Decisions::farm,
                Quarry.STREAM_CODEC, Decisions::quarry,
                Store.STREAM_CODEC, Decisions::store,
                Startup.STREAM_CODEC, Decisions::startup,
                Decisions::new);
    }

    /**
     * Public-company listing controls and market snapshot for the owner's Firm app.
     *
     * @param marketPriceCents     current displayed market price (last trade or book value)
     * @param offeringShares       configured primary offering cap (-1 = open, 0 = closed, >0 = capped)
     * @param offeringLeft         primary shares currently available to issue
     * @param maxFounderSell       excess founder shares still sellable above the 50% control floor
     * @param payoutPercent        current automatic payday dividend policy (0, 25, 50, or 75%)
     * @param pendingPayoutPercent scheduled lower payout policy waiting out its 7-day notice period, or -1
     * @param payoutChangeDays     days remaining until {@code pendingPayoutPercent} takes effect, or 0
     * @param buybackRoomCents     vault cash available for voluntary buybacks
     * @param askSharesAtBook      public ask shares currently resting at or below book value
     * @param bestBidCents         highest resting bid on the order book, or 0
     * @param bestAskCents         lowest resting ask on the order book, or 0
     */
    public record ListingView(long marketPriceCents, long offeringShares, long offeringLeft, long maxFounderSell, int payoutPercent,
                              int pendingPayoutPercent, long payoutChangeDays, long buybackRoomCents, long askSharesAtBook,
                              long bestBidCents, long bestAskCents, long primaryCreditCents, long carryShares, int offlineState) {
        public static final int OFFLINE_NORMAL = 0;
        public static final int OFFLINE_INTERIM = 1;
        public static final int OFFLINE_RECEIVERSHIP = 2;
        public static final int OFFLINE_PAUSED = 3;
        public static final ListingView NONE = new ListingView(0, Listing.OFFERING_OPEN, 0, 0, 0, -1, 0, 0, 0, 0, 0, 0, 0, OFFLINE_NORMAL);
        static final StreamCodec<ByteBuf, ListingView> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, ListingView::marketPriceCents,
                ByteBufCodecs.VAR_LONG, ListingView::offeringShares,
                ByteBufCodecs.VAR_LONG, ListingView::offeringLeft,
                ByteBufCodecs.VAR_LONG, ListingView::maxFounderSell,
                ByteBufCodecs.VAR_INT, ListingView::payoutPercent,
                ByteBufCodecs.VAR_INT, ListingView::pendingPayoutPercent,
                ByteBufCodecs.VAR_LONG, ListingView::payoutChangeDays,
                ByteBufCodecs.VAR_LONG, ListingView::buybackRoomCents,
                ByteBufCodecs.VAR_LONG, ListingView::askSharesAtBook,
                ByteBufCodecs.VAR_LONG, ListingView::bestBidCents,
                ByteBufCodecs.VAR_LONG, ListingView::bestAskCents,
                ByteBufCodecs.VAR_LONG, ListingView::primaryCreditCents,
                ByteBufCodecs.VAR_LONG, ListingView::carryShares,
                ByteBufCodecs.VAR_INT, ListingView::offlineState,
                ListingView::new);

        public ListingView(long marketPriceCents, long offeringShares, long offeringLeft, long maxFounderSell, int payoutPercent,
                           int pendingPayoutPercent, long payoutChangeDays, long buybackRoomCents, long askSharesAtBook,
                           long bestBidCents, long bestAskCents, long primaryCreditCents, long carryShares) {
            this(marketPriceCents, offeringShares, offeringLeft, maxFounderSell, payoutPercent, pendingPayoutPercent, payoutChangeDays,
                    buybackRoomCents, askSharesAtBook, bestBidCents, bestAskCents, primaryCreditCents, carryShares, OFFLINE_NORMAL);
        }

        public boolean inReceivership() {
            return offlineState == OFFLINE_RECEIVERSHIP;
        }
    }

    public Expedition expedition() {
        return decisions.expedition();
    }

    public Farm farm() {
        return decisions.farm();
    }

    public Quarry quarry() {
        return decisions.quarry();
    }

    public Store store() {
        return decisions.store();
    }

    public Startup startup() {
        return decisions.startup();
    }

    /**
     * A manager's advice, which is the same {@link Advice} the server keeps: a choice, their name and which words they use. It's in a class of
     * its own because building {@link #NONE} loads {@link Quarry} and the others, whose codecs need this one before this class has set it.
     */
    private static final class AdviceCodec {
        static final StreamCodec<ByteBuf, Advice> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, advice -> advice.choice() + 1,
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Advice::advisor,
                ByteBufCodecs.VAR_INT, Advice::line,
                (choice, advisor, line) -> new Advice(choice - 1, advisor, line));
    }

    /**
     * A company's voyage as its owner sees it. The danger is only ever a word for the crew's mood, never the odds.
     *
     * @param stage       a {@link Voyage.Stage}'s ID, or empty for a company that makes no voyages
     * @param destination where the voyage under way is going, or the last one went
     * @param next        where the next voyage will go
     * @param legs        legs finished, and the most a voyage to the destination has
     * @param hold        what the crew carry, which is only earned if they get home
     * @param mood        from 0 to {@link Voyage#MOOD_TIERS} - 1, or {@link Voyage#NO_MOOD}
     * @param orders      the orders given at this camp: {@link #NO_ORDERS} until the owner answers, then {@link #TURN_BACK} or
     *                    {@link #PUSH_ON}
     * @param advice      the manager's advice at this camp, or {@link Voyage#NO_ADVICE}
     * @param adviceLine  which of the {@link Voyage#ADVICE_LINES} ways of saying it
     */
    public record Expedition(String stage, String destination, String next, int leg, int legs, long hold, int daysLeft, int mood,
                             int orders, int advice, String advisor, int adviceLine) {
        public static final Expedition NONE = new Expedition("", "", "", 0, 0, 0, 0, Voyage.NO_MOOD, 0, Voyage.NO_ADVICE, "", 0);
        static final StreamCodec<ByteBuf, Expedition> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Expedition::stage,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Expedition::destination,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Expedition::next,
                ByteBufCodecs.VAR_INT, Expedition::leg,
                ByteBufCodecs.VAR_INT, Expedition::legs,
                ByteBufCodecs.VAR_LONG, Expedition::hold,
                ByteBufCodecs.VAR_INT, Expedition::daysLeft,
                ByteBufCodecs.VAR_INT, Expedition::mood,
                ByteBufCodecs.VAR_INT, Expedition::orders,
                ByteBufCodecs.VAR_INT, Expedition::advice,
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Expedition::advisor,
                ByteBufCodecs.VAR_INT, Expedition::adviceLine,
                Expedition::new);

        static Expedition of(Voyage voyage) {
            return new Expedition(voyage.stage().id(), voyage.destination().id(), voyage.next().id(), voyage.leg(), voyage.destination().legs(),
                    voyage.holdCents(), Math.max(0, voyage.daysLeft()), voyage.mood(),
                    voyage.ordered() ? (voyage.pushing() ? PUSH_ON : TURN_BACK) : NO_ORDERS, voyage.advice(), voyage.advisor(),
                    voyage.adviceLine());
        }

        public static final int NO_ORDERS = 0;
        public static final int TURN_BACK = 1;
        public static final int PUSH_ON = 2;

        public boolean exists() {
            return !stage.isEmpty();
        }

        /** The orders that stand, given or not: silence turns back. */
        public boolean pushing() {
            return orders == PUSH_ON;
        }

        /** Whether the owner has answered at this camp, either way. */
        public boolean ordered() {
            return orders != NO_ORDERS;
        }

        public boolean awaitingOrders() {
            return stage.equals(Voyage.Stage.CAMPED.id());
        }
    }

    /**
     * A co-op's fields as its owner sees them. Prices are only ever words, never figures.
     *
     * @param planted    a {@link Harvest.Crop}'s ID, or empty for a company without crops
     * @param fallow     whether the harvest is in and the next crop goes in tomorrow
     * @param field      the season's work so far, at the planted crop's usual price
     * @param priceTiers how each crop has been selling, in the order of {@link Harvest.Crop}, from 0 to
     *                   {@link Harvest#PRICE_TIERS} - 1
     */
    public record Farm(String planted, boolean insured, String next, boolean insureNext, boolean fallow, long field, List<Integer> priceTiers) {
        public static final Farm NONE = new Farm("", false, "", false, false, 0, List.of());
        static final StreamCodec<ByteBuf, Farm> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Farm::planted,
                ByteBufCodecs.BOOL, Farm::insured,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Farm::next,
                ByteBufCodecs.BOOL, Farm::insureNext,
                ByteBufCodecs.BOOL, Farm::fallow,
                ByteBufCodecs.VAR_LONG, Farm::field,
                ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(8)), Farm::priceTiers,
                Farm::new);

        static Farm of(Harvest harvest) {
            return new Farm(harvest.planted().id(), harvest.insured(), harvest.next().id(), harvest.insureNext(), harvest.fallow(), harvest.fieldCents(),
                    Stream.of(Harvest.Crop.values()).map(harvest::priceTier).toList());
        }

        public boolean exists() {
            return !planted.isEmpty();
        }

        public int priceTier(Harvest.Crop crop) {
            return crop.ordinal() < priceTiers.size() ? priceTiers.get(crop.ordinal()) : Harvest.PRICE_TIERS / 2;
        }
    }

    /**
     * A quarry's depth and safety as its owner sees them. The danger is only ever the survey's word for the rock.
     *
     * @param depth   a {@link Dig.Depth}'s ID, or empty for a company that doesn't dig
     * @param rock    from 0 (sound) to {@link Dig#ROCK_TIERS} - 1 (groaning)
     */
    public record Quarry(String depth, boolean inspecting, int rock, Advice advice) {
        public static final Quarry NONE = new Quarry("", true, 0, Advice.NONE);
        static final StreamCodec<ByteBuf, Quarry> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Quarry::depth,
                ByteBufCodecs.BOOL, Quarry::inspecting,
                ByteBufCodecs.VAR_INT, Quarry::rock,
                AdviceCodec.CODEC, Quarry::advice,
                Quarry::new);

        static Quarry of(Dig dig) {
            return new Quarry(dig.depth().id(), dig.inspecting(), dig.rockTier(), dig.advice());
        }

        public boolean exists() {
            return !depth.isEmpty();
        }
    }

    /**
     * A trading post's shelves as its owner sees them.
     *
     * @param goods  a {@link Shelves.Goods}'s ID, or empty for a company without shelves
     * @param advice the manager's view, whose choice is a {@link Shelves.Goods}'s ordinal
     */
    public record Store(String goods, Advice advice) {
        public static final Store NONE = new Store("", Advice.NONE);
        static final StreamCodec<ByteBuf, Store> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Store::goods,
                AdviceCodec.CODEC, Store::advice,
                Store::new);

        static Store of(Shelves shelves) {
            return new Store(shelves.goods().id(), shelves.advice());
        }

        public boolean exists() {
            return !goods.isEmpty();
        }
    }

    /**
     * A startup's idea as its owner sees it: only what the traction reports say, in words.
     *
     * @param traction   from 0 to {@link Venture#TRACTION_TIERS} - 1
     * @param weeks      reports since the idea launched
     * @param rebuilding days left rebuilding after a pivot
     * @param advice     the manager's view, whose choice is {@link Venture#ADVISE_STAY} or {@link Venture#ADVISE_PIVOT}
     */
    /**
     * @param template   the idea's name: its wording, and the two things it names (see {@code NewsText.idea})
     * @param runwayDays how many days the vault would pay today's wages with no sales at all, or -1 with nobody to pay
     */
    public record Startup(boolean exists, int traction, int weeks, int rebuilding, boolean pivotOrdered, Advice advice, int template,
                          int first, int second, int runwayDays) {
        public static final Startup NONE = new Startup(false, 0, 0, 0, false, Advice.NONE, 0, 0, 1, -1);
        static final StreamCodec<ByteBuf, Startup> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, Startup::exists,
                ByteBufCodecs.VAR_INT, Startup::traction,
                ByteBufCodecs.VAR_INT, Startup::weeks,
                ByteBufCodecs.VAR_INT, Startup::rebuilding,
                ByteBufCodecs.BOOL, Startup::pivotOrdered,
                AdviceCodec.CODEC, Startup::advice,
                ByteBufCodecs.VAR_INT, Startup::template,
                ByteBufCodecs.VAR_INT, Startup::first,
                ByteBufCodecs.VAR_INT, Startup::second,
                ByteBufCodecs.VAR_INT, Startup::runwayDays,
                Startup::new);

        static Startup of(PlayerCompany company, Venture venture) {
            return new Startup(true, venture.tractionTier(), venture.weeks(), venture.rebuildingDays(), venture.pivotOrdered(), venture.advice(),
                    venture.ideaTemplate(), venture.ideaFirst(), venture.ideaSecond(), company.runwayDays());
        }
    }

    /** How many figures one update may carry: room above what {@code of} sends today. */
    public static final int MAX_FIGURES = 48;

    /** The most applicants or rivals sent. */
    static final int MAX_APPLICANTS = 32;

    /**
     * Factual server-side employment history for an employee or candidate.
     *
     * @param jobsHeld     how many posts they've been hired into
     * @param weeksWorked  complete weeks worked on player companies
     * @param jobsQuit     how many jobs they walked out of (fired/closed do not count)
     * @param lastEmployer name of the last company they left, or empty
     */
    public record CareerView(int jobsHeld, long weeksWorked, int jobsQuit, String lastEmployer) {
        public static final CareerView NONE = new CareerView(0, 0, 0, "");
        static final StreamCodec<ByteBuf, CareerView> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, CareerView::jobsHeld,
                ByteBufCodecs.VAR_LONG, CareerView::weeksWorked,
                ByteBufCodecs.VAR_INT, CareerView::jobsQuit,
                ByteBufCodecs.stringUtf8(PlayerCompany.MAX_NAME_LENGTH * 4), CareerView::lastEmployer,
                CareerView::new);

        static CareerView of(Pool.Career career) {
            return new CareerView(career.jobsHeld(), career.weeksWorked(), career.jobsQuit(), career.lastEmployer());
        }

        public boolean empty() {
            return jobsHeld == 0 && weeksWorked == 0 && jobsQuit == 0 && lastEmployer.isEmpty();
        }
    }

    /** Words-only report from a paid reference check on a candidate or rival employee. */
    public record ReferenceView(boolean checked, int temperamentTell, int valueTier, int loyaltyNote) {
        public static final ReferenceView NONE = new ReferenceView(false, -1, -1, -1);
        static final StreamCodec<ByteBuf, ReferenceView> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, ReferenceView::checked,
                ByteBufCodecs.VAR_INT, ReferenceView::temperamentTell,
                ByteBufCodecs.VAR_INT, ReferenceView::valueTier,
                ByteBufCodecs.VAR_INT, ReferenceView::loyaltyNote,
                ReferenceView::new);

        static ReferenceView of(java.util.Optional<Staff.Reference> reference) {
            return reference.map(r -> new ReferenceView(true, r.temperamentTell(), r.valueTier(), r.loyaltyNote())).orElse(NONE);
        }
    }

    /** One payday's weekly performance note for an employee, synced to their owner only. */
    public record NoteView(String key, int pulse, boolean audited) {
        static final StreamCodec<ByteBuf, NoteView> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.LINE), NoteView::key,
                ByteBufCodecs.VAR_INT, NoteView::pulse,
                ByteBufCodecs.BOOL, NoteView::audited,
                NoteView::new);

        static NoteView of(Staff.WeeklyNote note) {
            return new NoteView(note.key(), note.pulse(), note.audited());
        }
    }

    /**
     * Converging staff review trail, qualitative crew share, mood causes, and Manager advice tendency. Words and tiers only,
     * never raw hidden stats.
     *
     * @param output         legacy output tier (0..4) or {@link Staff#NO_REVIEW}
     * @param confidence     confidence tier (0=Early, 1=Forming, 2=Settled) or {@link Staff#NO_CONFIDENCE}
     * @param audited        whether an Accountant was present on the latest review
     * @param fit            role-fit lang key suffix once unlocked, or {@link Staff#NO_FIT}
     * @param value          legacy value tier (0..3) or {@link Staff#NO_VALUE}
     * @param moodCauses     bitmask of {@code Staff.CAUSE_*} flags for any non-content mood
     * @param adviceTotal    total advice calls recorded for this Manager (0 for non-managers)
     * @param adviceBold     how many of those calls leaned bold
     * @param adviceCautious how many of those calls leaned cautious
     * @param transferStatus {@link #TRANSFER_OK}, {@link #TRANSFER_BLOCKED}, or remaining cooldown days (> 0)
     * @param notes          most recent weekly performance notes, newest first (at most {@link Staff#MAX_WEEKLY_NOTES})
     * @param shareTier      qualitative share of crew output for workers (0..{@link Staff#SHARE_TIERS} - 1), or {@link Staff#SHARE_NONE}
     * @param bonusStatus    {@link #BONUS_OK}, {@link #BONUS_BLOCKED} (striking), or remaining bonus cooldown days (> 0)
     */
    public record ReviewView(int output, int confidence, boolean audited, String fit, int value, int moodCauses,
                             int adviceTotal, int adviceBold, int adviceCautious, int transferStatus,
                             List<NoteView> notes, int shareTier, int bonusStatus) {
        public static final int TRANSFER_OK = 0;
        public static final int TRANSFER_BLOCKED = -1;
        public static final int BONUS_OK = 0;
        public static final int BONUS_BLOCKED = -1;
        public static final ReviewView NONE = new ReviewView(Staff.NO_REVIEW, Staff.NO_CONFIDENCE, false, Staff.NO_FIT,
                Staff.NO_VALUE, 0, 0, 0, 0, TRANSFER_BLOCKED, List.of(), Staff.SHARE_NONE, BONUS_BLOCKED);
        static final StreamCodec<ByteBuf, ReviewView> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ReviewView::output,
                ByteBufCodecs.VAR_INT, ReviewView::confidence,
                ByteBufCodecs.BOOL, ReviewView::audited,
                ByteBufCodecs.stringUtf8(TextLimits.LINE), ReviewView::fit,
                ByteBufCodecs.VAR_INT, ReviewView::value,
                ByteBufCodecs.VAR_INT, ReviewView::moodCauses,
                ByteBufCodecs.VAR_INT, ReviewView::adviceTotal,
                ByteBufCodecs.VAR_INT, ReviewView::adviceBold,
                ByteBufCodecs.VAR_INT, ReviewView::adviceCautious,
                ByteBufCodecs.VAR_INT, ReviewView::transferStatus,
                NoteView.STREAM_CODEC.apply(ByteBufCodecs.list(Staff.MAX_WEEKLY_NOTES)), ReviewView::notes,
                ByteBufCodecs.VAR_INT, ReviewView::shareTier,
                ByteBufCodecs.VAR_INT, ReviewView::bonusStatus,
                ReviewView::new);

        public ReviewView(int output, int confidence, boolean audited, String fit, int value, int moodCauses,
                          int adviceTotal, int adviceBold, int adviceCautious, int transferStatus,
                          List<NoteView> notes, int shareTier) {
            this(output, confidence, audited, fit, value, moodCauses, adviceTotal, adviceBold, adviceCautious,
                    transferStatus, notes, shareTier, BONUS_OK);
        }

        public ReviewView(int output, int confidence, boolean audited, String fit, int value, int moodCauses,
                          int adviceTotal, int adviceBold, int adviceCautious, int transferStatus) {
            this(output, confidence, audited, fit, value, moodCauses, adviceTotal, adviceBold, adviceCautious,
                    transferStatus, List.of(), Staff.SHARE_NONE, BONUS_OK);
        }

        public boolean canTransfer() {
            return transferStatus == TRANSFER_OK;
        }

        public boolean canBonus() {
            return bonusStatus == BONUS_OK;
        }

        public int latestPulse() {
            return notes.isEmpty() ? Staff.PULSE_NEW : notes.getFirst().pulse();
        }

        static ReviewView of(Exchange exchange, PlayerCompany company, Staff staff) {
            if (staff == null) {
                return NONE;
            }
            PlayerCompany.AdviceRecord advice = company.adviceRecord();
            boolean isAdvisor = staff.role() == Staff.Role.MANAGER
                    && advice.advisorId().map(id -> id.equals(staff.person())).orElse(false);
            boolean striking = company.strike().map(s -> s.striking(staff.person())).orElse(false);
            int transferStatus = (striking || staff.requestCents() > 0 || exchange.offerFor(staff.person()).isPresent())
                    ? TRANSFER_BLOCKED : staff.transferCooldownDays(company.clock());
            int bonusStatus = striking ? BONUS_BLOCKED : staff.bonusCooldownDays(company.clock());
            List<NoteView> notes = staff.weeklyNotes().stream().map(NoteView::of).toList();
            return new ReviewView(staff.review(), staff.confidenceTier(), staff.audited(), staff.fitKey(), staff.valueTier(),
                    staff.moodCauses(), isAdvisor ? advice.totalCalls() : 0, isAdvisor ? advice.boldCalls() : 0,
                    isAdvisor ? advice.cautiousCalls() : 0, transferStatus, notes, staff.shareTier(), bonusStatus);
        }
    }

    /**
     * Someone on the staff or applying, as the owner sees them. Their real skill and temperament are never in it: only the words a CV
     * or review uses, and their factual career history.
     *
     * @param id         the ID clients know them by ({@link Exchange#shownId}), never their own, which would give away all that's hidden
     * @param pays       a day's pay: one figure for staff, and what they'd ask as each {@link Staff.Role} for an applicant
     * @param claim      how much their CV boasts, from 0 to {@link Staff#CLAIM_TIERS} - 1
     * @param reviewView converging 3-part review, mood causes, and Manager advice tendency (empty for applicants/rivals)
     * @param habitLine  temperament-hinting CV habit line index ({@code 0..Staff.HABIT_LINES - 1})
     * @param career     factual server-side career record
     * @param look       which villager type to draw them as, from {@link Trader#LOOKS}
     * @param mood       their mood in words, from 0 to {@link Staff#LEAVING}, or {@link Staff#NO_MOOD}. Never for an applicant
     * @param request    a day's pay they've asked for, or 0
     * @param answer     what the owner has said to it so far, as {@link Staff#NO_ANSWER}, {@link Staff#GRANTED} or {@link Staff#REFUSED}
     * @param reference  paid pre-hire reference check report, if this company has already checked them
     */
    public record PersonView(String id, String name, String role, List<Long> pays, int claim, ReviewView reviewView, int habitLine,
                             CareerView career, String look, int mood, long request, int answer, ReferenceView reference) {
        static final StreamCodec<ByteBuf, PersonView> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.UUID), PersonView::id,
                ByteBufCodecs.stringUtf8(TextLimits.LINE), PersonView::name,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), PersonView::role,
                ByteBufCodecs.VAR_LONG.apply(ByteBufCodecs.list(8)), PersonView::pays,
                ByteBufCodecs.VAR_INT, PersonView::claim,
                ReviewView.STREAM_CODEC, PersonView::reviewView,
                ByteBufCodecs.VAR_INT, PersonView::habitLine,
                CareerView.STREAM_CODEC, PersonView::career,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), PersonView::look,
                ByteBufCodecs.VAR_INT, PersonView::mood,
                ByteBufCodecs.VAR_LONG, PersonView::request,
                ByteBufCodecs.VAR_INT, PersonView::answer,
                ReferenceView.STREAM_CODEC, PersonView::reference,
                PersonView::new);

        public int review() {
            return reviewView.output();
        }

        public long pay() {
            return pays.isEmpty() ? 0 : pays.getFirst();
        }

        public long payAs(Staff.Role role) {
            return role.ordinal() < pays.size() ? pays.get(role.ordinal()) : pay();
        }
    }

    /**
     * Someone working for a rival, as anyone may see them: the public record, their CV and what they'd ask here, but not their pay,
     * mood or reviews, which stay with their employer.
     *
     * @param person      with {@link PersonView#pays} what they'd ask as each role here, and {@link PersonView#role} their role there
     * @param employer    the name of the company they work for
     * @param approachable whether an offer may be made to them now: settled in, not approached lately and with no other offer open
     */
    public record Rival(PersonView person, String employer, boolean approachable) {
        static final StreamCodec<ByteBuf, Rival> STREAM_CODEC = StreamCodec.composite(
                PersonView.STREAM_CODEC, Rival::person,
                ByteBufCodecs.stringUtf8(PlayerCompany.MAX_NAME_LENGTH * 4), Rival::employer,
                ByteBufCodecs.BOOL, Rival::approachable,
                Rival::new);
    }

    /**
     * A job offer, from either side. The company making it sees only whether they've taken it to their boss, never the boss's answer,
     * and the boss sees it only once it's been taken to them.
     *
     * @param trader  the ID clients know them by ({@link Exchange#shownId}), matching {@link PersonView#id}
     * @param company the other company: the rival's name for the boss, and the employer's for the rival
     * @param answer  the boss's answer so far, for the boss only: {@link Offer#NO_ANSWER}, {@link Offer#MATCH} or {@link Offer#LET_GO}
     */
    public record Approach(String trader, String name, String company, String role, long pay, boolean tempted, int answer) {
        public static final Approach NONE = new Approach("", "", "", "", 0, false, Offer.NO_ANSWER);
        static final StreamCodec<ByteBuf, Approach> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.UUID), Approach::trader,
                ByteBufCodecs.stringUtf8(TextLimits.LINE), Approach::name,
                ByteBufCodecs.stringUtf8(PlayerCompany.MAX_NAME_LENGTH * 4), Approach::company,
                ByteBufCodecs.stringUtf8(TextLimits.WORD), Approach::role,
                ByteBufCodecs.VAR_LONG, Approach::pay,
                ByteBufCodecs.BOOL, Approach::tempted,
                ByteBufCodecs.VAR_INT, Approach::answer,
                Approach::new);

        public boolean exists() {
            return !trader.isEmpty();
        }
    }

    /**
     * Poaching, as an owner sees it.
     *
     * @param rivals   everyone working at other players' companies
     * @param incoming offers to this company's staff that they've taken to the owner
     * @param outgoing this company's own open offer, or {@link Approach#NONE}
     */
    public record Rivalry(List<Rival> rivals, List<Approach> incoming, Approach outgoing) {
        public static final Rivalry NONE = new Rivalry(List.of(), List.of(), Approach.NONE);
        static final StreamCodec<ByteBuf, Rivalry> STREAM_CODEC = StreamCodec.composite(
                Rival.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_APPLICANTS)), Rivalry::rivals,
                Approach.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_APPLICANTS)), Rivalry::incoming,
                Approach.STREAM_CODEC, Rivalry::outgoing,
                Rivalry::new);

        /** The offer this owner has to answer for a member of staff, or {@link Approach#NONE}. */
        public Approach incomingFor(String trader) {
            return incoming.stream().filter(approach -> approach.trader().equals(trader)).findFirst().orElse(Approach.NONE);
        }
    }

    /**
     * Staff on strike, as their boss sees them: who they are and what they ask, never how disgruntled the rest are.
     *
     * @param strikers IDs as in {@link PersonView}, in the order of {@code demands}
     * @param demands  a day's pay each asks for
     * @param answer   {@link Staff#NO_ANSWER}, {@link Staff#GRANTED} or {@link Staff#REFUSED}
     * @param refusals paydays it has already been refused
     */
    public record Picket(List<String> strikers, List<Long> demands, int answer, int refusals) {
        public static final Picket NONE = new Picket(List.of(), List.of(), Staff.NO_ANSWER, 0);
        static final StreamCodec<ByteBuf, Picket> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(TextLimits.UUID).apply(ByteBufCodecs.list(32)), Picket::strikers,
                ByteBufCodecs.VAR_LONG.apply(ByteBufCodecs.list(32)), Picket::demands,
                ByteBufCodecs.VAR_INT, Picket::answer,
                ByteBufCodecs.VAR_INT, Picket::refusals,
                Picket::new);

        static Picket of(Exchange exchange, Strike strike) {
            Map<String, Long> demands = new TreeMap<>();
            strike.demands().forEach((id, cents) -> SavedCodecs.uuid(id).ifPresent(uuid -> demands.put(exchange.shownId(uuid).toString(), cents)));
            return new Picket(List.copyOf(demands.keySet()), List.copyOf(demands.values()), strike.answer(), strike.refusals());
        }

        public boolean exists() {
            return !strikers.isEmpty();
        }

        /** What this person asks for, or 0 if they aren't on strike. */
        public long demand(String trader) {
            int index = strikers.indexOf(trader);
            return index < 0 ? 0 : demands.get(index);
        }
    }

    private static Rivalry rivalry(Exchange exchange, PlayerCompany company, UUID owner) {
        List<Rival> rivals = new ArrayList<>();
        for (Exchange.Employed employed : exchange.rivalStaff(owner)) {
            if (rivals.size() >= MAX_APPLICANTS) {
                break;
            }
            Person who = employed.person();
            Staff cv = exchange.applicant(owner, who, Staff.Role.WORKER);
            if (cv == null) {
                break;
            }
            List<Long> pays = Stream.of(Staff.Role.values()).map(role -> exchange.applicant(owner, who, role).payCents()).toList();
            PersonView person = person(exchange, owner, who.id(), who.look(), who.name(), employed.staff().role().id(), pays,
                    cv.claimTier(), ReviewView.NONE, cv.habitLine(), null);
            boolean approachable = !exchange.dormant(employed.employerOwner()) && employed.staff().approachable(employed.employer().clock())
                    && exchange.offerFor(who.id()).isEmpty();
            rivals.add(new Rival(person, employed.employer().name(), approachable));
        }
        List<Approach> incoming = new ArrayList<>();
        for (Staff person : company.staff()) {
            Offer offer = exchange.offerFor(person.person()).filter(Offer::tempted).filter(o -> o.employer().equals(owner)).orElse(null);
            if (offer != null && incoming.size() < MAX_APPLICANTS) {
                String rival = exchange.offeredBy(person.person()).map(PlayerCompany::name).orElse("");
                incoming.add(new Approach(exchange.shownId(person.person()).toString(), person.name(), rival, offer.role().id(), offer.payCents(),
                        true, offer.answer()));
            }
        }
        Approach outgoing = company.offer().map(offer -> {
            Person who = exchange.person(offer.trader());
            String name = who == null ? "" : who.name();
            String employer = exchange.company(offer.employer()).map(PlayerCompany::name).orElse("");
            return new Approach(exchange.shownId(offer.trader()).toString(), name, employer, offer.role().id(), offer.payCents(), offer.tempted(),
                    Offer.NO_ANSWER);
        }).orElse(Approach.NONE);
        return new Rivalry(rivals, incoming, outgoing);
    }

    /** What the owner sees of someone: their CV, review, mood, reference check, and factual server career record. */
    private static PersonView person(Exchange exchange, UUID owner, UUID personId, String look, String name, String role, List<Long> pays,
                                     int claim, ReviewView reviewView, int habitLine, Staff staff) {
        ReferenceView reference = ReferenceView.of(exchange.reference(owner, personId));
        return new PersonView(exchange.shownId(personId).toString(), name, role, pays, claim, reviewView, habitLine,
                CareerView.of(exchange.career(personId)), look, staff == null ? Staff.NO_MOOD : staff.mood(), staff == null ? 0 : staff.requestCents(),
                staff == null ? Staff.NO_ANSWER : staff.answer(), reference);
    }

    public static final Type<TerminalCompany> TYPE = new Type<>(Constants.id("terminal_company"));
    public static final StreamCodec<ByteBuf, TerminalCompany> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, TerminalCompany::enabled,
            ByteBufCodecs.stringUtf8(PlayerCompany.MAX_NAME_LENGTH * 4), TerminalCompany::name,
            ByteBufCodecs.stringUtf8(TextLimits.LINE), TerminalCompany::business,
            ByteBufCodecs.stringUtf8(TextLimits.WORD), TerminalCompany::ticker,
            ByteBufCodecs.VAR_LONG.apply(ByteBufCodecs.list(MAX_FIGURES)), TerminalCompany::figures,
            PersonView.STREAM_CODEC.apply(ByteBufCodecs.list(32)), TerminalCompany::staff,
            PersonView.STREAM_CODEC.apply(ByteBufCodecs.list(32)), TerminalCompany::candidates,
            Decisions.STREAM_CODEC, TerminalCompany::decisions,
            Rivalry.STREAM_CODEC, TerminalCompany::rivalry,
            Picket.STREAM_CODEC, TerminalCompany::picket,
            ListingView.STREAM_CODEC, TerminalCompany::listingView,
            TeamSummary.STREAM_CODEC, TerminalCompany::teamSummary,
            TerminalCompany::new);

    public static TerminalCompany of(Exchange exchange, PlayerCompany company, UUID owner) {
        Scandal scandal = company.scandal().orElse(null);
        long growthRoom = Exchange.growthRoomCents(company);
        List<Long> figures = List.of(company.vaultCents(), company.capitalCents(), company.wagesDueCents(), company.profitAvailableCents(),
                company.daysToPayday(), (long) company.missedPaydays(), company.lastWeekEarnedCents(), company.lastWeekPaidCents(),
                company.loanCents(), company.borrowedCents(),
                company.listing().map(Listing::founderShares).orElse(0L), company.listing().map(Listing::publicShares).orElse(0L),
                (long) company.listing().map(Listing::premiumPercent).orElse(0), Math.round(company.bookPerShare()), Exchange.listingFee(company),
                Math.max(0, Listing.MIN_DAYS - company.daysRun()),
                (long) company.listing().map(Listing::carryPercent).orElse(0), growthRoom,
                Growth.maxCapital(company),
                scandal == null ? -1L : scandal.answer(), scandal == null ? 0 : scandal.discloseCents(), scandal == null ? 0 : scandal.coverUpCents(),
                scandal == null ? 0 : scandal.exposedCents(), company.daysToAnswer(),
                Growth.fee(company, growthRoom),
                (long) company.leadPlaces(), company.staff().stream().filter(person -> person.role() == Staff.Role.LEAD).count(),
                Exchange.takePrivateCost(company),
                company.referenceFeeCents(),
                company.allowanceCents(), company.monthlyDemandCents(),
                company.weekEarnedCents(),
                company.weekPaidCents(),
                company.daysRun());
        List<PersonView> staff = company.staff().stream().map(person -> {
            Person who = exchange.person(person.person());
            String look = who != null ? who.look() : Trader.LOOKS.getFirst();
            return person(exchange, owner, person.person(), look, person.name(), person.role().id(),
                    List.of(person.payCents()), person.claimTier(), ReviewView.of(exchange, company, person), person.habitLine(), person);
        }).toList();
        List<PersonView> applicants = new ArrayList<>();
        for (Person who : exchange.applicants()) {
            if (applicants.size() >= MAX_APPLICANTS) {
                break;
            }
            if (!company.welcomes(who.id())) {
                continue;
            }
            Staff cv = exchange.applicant(owner, who, Staff.Role.WORKER);
            if (cv == null) {
                break;
            }
            List<Long> pays = Stream.of(Staff.Role.values()).map(role -> exchange.applicant(owner, who, role).payCents()).toList();
            applicants.add(person(exchange, owner, who.id(), who.look(), who.name(), Staff.Role.WORKER.id(), pays,
                    cv.claimTier(), ReviewView.NONE, cv.habitLine(), null));
        }
        Decisions decisions = new Decisions(
                company.decision(Voyage.class).map(Expedition::of).orElse(Expedition.NONE),
                company.decision(Harvest.class).map(Farm::of).orElse(Farm.NONE),
                company.decision(Dig.class).map(Quarry::of).orElse(Quarry.NONE),
                company.decision(Shelves.class).map(Store::of).orElse(Store.NONE),
                company.decision(Venture.class).map(venture -> Startup.of(company, venture)).orElse(Startup.NONE));
        ListingView listingView = company.listing().map(listing -> {
            String t = listing.ticker();
            long lockedFounder = exchange.orderBook().lockedFounderAskShares(t);
            com.github.poitchin.emeraldstreet.market.Market.Stock stock = exchange.market().stock(t);
            long marketPrice = stock != null ? stock.midCents() : Math.round(company.bookPerShare());
            long changeDays = listing.pendingPayoutPercent() >= 0 ? Math.max(0, listing.payoutChangeDay() - exchange.today()) : 0;
            int offlineState = listing.receivership() ? ListingView.OFFLINE_RECEIVERSHIP
                    : listing.offlinePaused() ? ListingView.OFFLINE_PAUSED
                    : listing.interimActive() ? ListingView.OFFLINE_INTERIM : ListingView.OFFLINE_NORMAL;
            return new ListingView(marketPrice, listing.offeringShares(), listing.primaryAvailable(lockedFounder),
                    listing.maxFounderSell(lockedFounder), listing.payoutPercent(), listing.pendingPayoutPercent(), changeDays,
                    company.buybackRoomCents(), exchange.orderBook().buybackEligibleAskShares(t, company.bookPerShare()),
                    exchange.orderBook().bestBid(t), exchange.orderBook().bestAsk(t), listing.primaryCreditCents(), listing.carryShares(),
                    offlineState);
        }).orElse(ListingView.NONE);
        return new TerminalCompany(exchange.companiesEnabled(), company.name(), company.typeId(),
                company.listing().map(Listing::ticker).orElse(""), figures, staff, applicants,
                decisions, rivalry(exchange, company, owner),
                company.strike().map(strike -> Picket.of(exchange, strike)).orElse(Picket.NONE), listingView, TeamSummary.of(company.lastWeekSummary()));
    }

    public boolean hasCompany() {
        return !name.isEmpty();
    }

    private long figure(int index) {
        return index < figures.size() ? figures.get(index) : 0;
    }

    public long vault() {
        return figure(0);
    }

    public long capital() {
        return figure(1);
    }

    public long wagesDue() {
        return figure(2);
    }

    public long profitAvailable() {
        return figure(3);
    }

    public long daysToPayday() {
        return figure(4);
    }

    public long missedPaydays() {
        return figure(5);
    }

    public long lastWeekEarned() {
        return figure(6);
    }

    public long lastWeekPaid() {
        return figure(7);
    }

    /** What the company still owes the Treasury, interest included. */
    public long loan() {
        return figure(8);
    }

    public long borrowed() {
        return figure(9);
    }

    public boolean listed() {
        return !ticker.isEmpty();
    }

    public long founderShares() {
        return figure(10);
    }

    public long publicShares() {
        return figure(11);
    }

    public int premiumPercent() {
        return (int) figure(12);
    }

    /** Book value per share while listed, in cents. */
    public long bookPerShare() {
        return figure(13);
    }

    /** What listing would cost. */
    public long listingFee() {
        return figure(14);
    }

    /** Days until the company has the record it needs to list. */
    public long daysToListing() {
        return figure(15);
    }

    /** The founder's carry while listed, in percent. */
    public int carryPercent() {
        return (int) figure(16);
    }

    /** The most growing could lock into the capital now, from spare money after the fee. */
    public long growthRoom() {
        return figure(17);
    }

    /** The most capital it can grow to. */
    public long maxCapitalCents() {
        return figure(18);
    }

    /** Whether there's spare money to grow with now. */
    public boolean canGrow() {
        return growthRoom() > 0;
    }

    /** How many times its type's starting capital it has, in percent. */
    public long scalePercent() {
        BusinessType type = BusinessType.byId(business);
        return type == null ? 100 : Math.round(capital() * 100.0 / type.capitalCents());
    }

    /** The growth fee for locking all of {@link #growthRoom()}. */
    public long growthFee() {
        return figure(24);
    }

    /** Places for crew leads: one for each full step of size. */
    public int leadPlaces() {
        return (int) figure(25);
    }

    /** Crew leads on the staff. */
    public int leads() {
        return (int) figure(26);
    }

    /** Total cost in cents to take this listed company private now, or 0 if private or no public shares are out. */
    public long takePrivateCost() {
        return figure(27);
    }

    /** Cost in cents to check one candidate's references from the company vault. */
    public long referenceFee() {
        return figure(28);
    }

    /** Profit its customers are still waiting to buy: what it may earn before the rest goes unsold. */
    public long demandLeft() {
        return figure(29);
    }

    /** The most profit a month its customers will pay for at this size. */
    public long monthlyDemand() {
        return figure(30);
    }

    /** Whether there's less than a week of demand left, so a good week would go partly unsold. */
    public boolean demandLow() {
        return monthlyDemand() > 0 && demandLeft() < monthlyDemand() * 7 / PlayerCompany.DAYS_PER_MONTH;
    }

    /** Earnings accrued so far during the current incomplete week. */
    public long weekEarned() {
        return figure(31);
    }

    /** Wages and crew pay paid out so far during the current incomplete week. */
    public long weekPaid() {
        return figure(32);
    }

    /** Total business days this company has run since founding. */
    public long daysRun() {
        return figure(33);
    }

    /** Whether creative accounting has come to light and waits for an answer. */
    public boolean scandalPending() {
        return figures.size() > 19 && figure(19) >= 0;
    }

    /** The answer given so far: a {@link Scandal} answer. */
    public int scandalAnswer() {
        return (int) figure(19);
    }

    public long discloseCents() {
        return figure(20);
    }

    public long coverUpCents() {
        return figure(21);
    }

    /** Days until the board hears the answer. */
    public long daysToAnswer() {
        return figure(23);
    }

    /** What a cover-up costs if it comes out, the fine included. */
    public long exposedCents() {
        return figure(22);
    }

    @Override
    public Type<TerminalCompany> type() {
        return TYPE;
    }
}
