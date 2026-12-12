package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.WalletItem;
import com.github.poitchin.emeraldstreet.market.Account;
import com.github.poitchin.emeraldstreet.market.Company;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Listing;
import com.github.poitchin.emeraldstreet.market.Market;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.PensionFund;
import com.github.poitchin.emeraldstreet.market.PlayerCompany;
import com.github.poitchin.emeraldstreet.market.Pricing;
import com.github.poitchin.emeraldstreet.market.Staff;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Every piece of jargon the Terminal explains, and the Trader's Handbook's terms, one entry per term. Each entry's tooltip is the
 * lang line {@code emeraldstreet.help.<name>}, so a missing explanation is a compile error rather than a raw key on screen; a few
 * words have the book's entry only. Any figure in a line is filled in here or by the caller, never written by hand, so the words
 * follow the numbers when they change.
 */
public enum Glossary {
    NET_WORTH(Chapter.FIRST_WEEK),
    // Words the Terminal uses without a tooltip, since its keys already say what they do: the book's entry only.
    SHARE(Chapter.FIRST_WEEK, false),
    FEE(Chapter.FIRST_WEEK, false),
    DEPOSIT(Chapter.FIRST_WEEK, false),
    WITHDRAW(Chapter.FIRST_WEEK, false),
    INBOX(Chapter.FIRST_WEEK, false),

    LIMIT(Chapter.FLOOR),
    STOP(Chapter.FLOOR),
    DIVIDEND(Chapter.FLOOR),
    REGIMES(Chapter.FLOOR),
    /** How many times over a price grows before each share becomes that many. */
    SPLIT(Chapter.FLOOR, () -> new Object[] {Company.SPLIT_RATIO, Company.SPLIT_RATIO}),
    MERGE(Chapter.FLOOR, () -> new Object[] {Company.SPLIT_RATIO, Company.SPLIT_RATIO}),
    REPORT(Chapter.FLOOR),
    DELISTING(Chapter.FLOOR, false),
    RESTRUCTURING(Chapter.FLOOR, () -> new Object[] {Market.RESTRUCTURING_DAYS}),
    PRICE_ALERT(Chapter.FLOOR, false),
    FAVOURITE(Chapter.FLOOR, false),

    FREE_TO_WITHDRAW(Chapter.BANK),
    HELD_BACK(Chapter.BANK),
    CARD_SPENDS(Chapter.BANK),
    BANK_CARD(Chapter.BANK, false),
    DAILY_LIMIT(Chapter.BANK, false),
    WALLET(Chapter.BANK, false),
    GIFT_CARD(Chapter.BANK, false),
    COUPON(Chapter.BANK, false),

    SHORT(Chapter.BORROWING),
    COVER(Chapter.BORROWING),
    /** How far the brokers trust this player, then the part everyone gets on trust. */
    MARGIN(Chapter.BORROWING, 2),
    MARGIN_LEVEL(Chapter.BORROWING, () -> new Object[] {percent(Exchange.MAINTENANCE_MARGIN)}),
    /** Same two figures as {@link #MARGIN}. */
    BORROWED(Chapter.BORROWING, 2),
    MARGIN_CALL(Chapter.BORROWING, () -> new Object[] {percent(Exchange.MAINTENANCE_MARGIN)}),

    VAULT(Chapter.FIRM),
    /** The demand built up so far, the company's monthly demand and how many months of it build up, which depends on its type. */
    DEMAND(Chapter.FIRM, 3),
    TAKE_PROFIT(Chapter.FIRM),
    LOAN(Chapter.FIRM),
    INSURANCE(Chapter.FIRM),
    INSPECTIONS(Chapter.FIRM),
    COVER_UP(Chapter.FIRM),
    ROLE_WORKER(Chapter.FIRM),
    ROLE_MANAGER(Chapter.FIRM),
    ROLE_ACCOUNTANT(Chapter.FIRM),
    ROLE_LEAD(Chapter.FIRM),
    HEADHUNTER(Chapter.FIRM),
    /** The fee, which depends on the kind of business. */
    CHECK_REFERENCE(Chapter.FIRM, 1),
    CV_CLAIM(Chapter.FIRM),
    REPUTATION(Chapter.FIRM),
    TRANSFER_ROLE(Chapter.FIRM),
    MORALE(Chapter.FIRM),
    /** The bonus days, the cooldown days, and this employee's bonus cost from the vault. */
    BONUS(Chapter.FIRM, () -> new Object[] {Staff.BONUS_DAYS, Staff.BONUS_COOLDOWN_DAYS}, 1),
    RAISE(Chapter.FIRM),
    STRIKE(Chapter.FIRM),
    WALKING_OUT(Chapter.FIRM, () -> new Object[] {PlayerCompany.SEVERANCE_DAYS}),
    POACHING(Chapter.FIRM),
    SCANDAL(Chapter.FIRM),
    SEVERANCE(Chapter.FIRM, false),
    STARTUP(Chapter.FIRM, false),
    STARTUP_BUYOUT(Chapter.FIRM, false),
    OWNER_AWAY(Chapter.FIRM, false),

    BOOK_VALUE(Chapter.GOING_PUBLIC),
    BOOK_BID(Chapter.GOING_PUBLIC),
    BOOK_ASK(Chapter.GOING_PUBLIC),
    PREMIUM(Chapter.GOING_PUBLIC, () -> new Object[] {PensionFund.HUMANS_FIRST_DAYS}),
    CARRY(Chapter.GOING_PUBLIC),
    PENSION_FUND(Chapter.GOING_PUBLIC,
            () -> new Object[] {PensionFund.HUMANS_FIRST_DAYS, percent(PensionFund.BACKSTOP_BID_RATIO)}),
    OFFERING(Chapter.GOING_PUBLIC, () -> new Object[] {percent(Pricing.FEE)}),
    PAYOUT(Chapter.GOING_PUBLIC, () -> new Object[] {Listing.DIVIDEND_NOTICE_DAYS}),
    BUYBACK(Chapter.GOING_PUBLIC),
    SELL_FOUNDER(Chapter.GOING_PUBLIC),
    INTERIM(Chapter.GOING_PUBLIC, () -> new Object[] {Listing.INTERIM_MAX_DAYS, Listing.RECEIVERSHIP_DAYS}),
    RECEIVERSHIP(Chapter.GOING_PUBLIC, () -> new Object[] {Listing.RECEIVERSHIP_DAYS}),
    LISTING(Chapter.GOING_PUBLIC, false),
    FOUNDERS_SHARES(Chapter.GOING_PUBLIC, false),

    TAX(Chapter.MINISTRY),
    REALIZED(Chapter.MINISTRY),
    CARRIED(Chapter.MINISTRY),
    ARREARS(Chapter.MINISTRY),
    CORPORATE_TAX(Chapter.MINISTRY),
    BASIS(Chapter.MINISTRY),
    CONJURED(Chapter.MINISTRY),
    NET_CREATED(Chapter.MINISTRY),
    PROMISES(Chapter.MINISTRY),
    TREASURY(Chapter.MINISTRY),
    MEASURE(Chapter.MINISTRY, false),
    FINE(Chapter.MINISTRY, false),

    LUXURY(Chapter.FINER_THINGS),
    WEEKLY_CHARGE(Chapter.FINER_THINGS),
    CERTIFICATE(Chapter.FINER_THINGS),
    TROPHY(Chapter.FINER_THINGS, false),
    EMERALD_CLUB(Chapter.FINER_THINGS, false),
    COVER_POLICY(Chapter.FINER_THINGS, false),
    CLAIM(Chapter.FINER_THINGS, false),

    // Instructions for one key or field rather than a word to learn: tooltips only.
    HOLDINGS_MARGIN(Chapter.NONE),
    OFFER_PERCENT(Chapter.NONE),
    ROLE_SLOTS(Chapter.NONE),
    /** The person's name, the role, their pay. */
    HIRE_PERSON(Chapter.NONE, 3),
    /** The person's name, the severance, its days of pay, and the days before they can be hired back. */
    FIRE_PERSON(Chapter.NONE, 4),
    FIRM_REPORT(Chapter.NONE);

    /** Where a term sits in the handbook. {@link #NONE} is tooltip only. */
    public enum Chapter {
        FIRST_WEEK, FLOOR, BANK, BORROWING, FIRM, GOING_PUBLIC, MINISTRY, FINER_THINGS, NONE
    }

    private static final Object[] NO_FIGURES = {};

    private final Chapter chapter;
    private final Supplier<Object[]> constants;
    private final int ownFigures;
    private final boolean tooltip;

    Glossary(Chapter chapter) {
        this(chapter, () -> new Object[0], 0);
    }

    /** A term with a tooltip, or with the book's entry only. */
    Glossary(Chapter chapter, boolean tooltip) {
        this(chapter, () -> new Object[0], 0, tooltip);
    }

    /** A line filled from the game's constants: the same for every player. */
    Glossary(Chapter chapter, Supplier<Object[]> constants) {
        this(chapter, constants, 0);
    }

    /** A line filled with figures of the player's own, which the caller passes to {@link #help(Object...)}. */
    Glossary(Chapter chapter, int ownFigures) {
        this(chapter, () -> new Object[0], ownFigures);
    }

    Glossary(Chapter chapter, Supplier<Object[]> constants, int ownFigures) {
        this(chapter, constants, ownFigures, true);
    }

    Glossary(Chapter chapter, Supplier<Object[]> constants, int ownFigures, boolean tooltip) {
        this.chapter = chapter;
        this.constants = constants;
        this.ownFigures = ownFigures;
        this.tooltip = tooltip;
    }

    /** Whether the term has a tooltip, {@link #key()}. Without one it's in the book only. */
    public boolean tooltip() {
        return tooltip;
    }

    public Chapter chapter() {
        return chapter;
    }

    public String key() {
        return "emeraldstreet.help." + name().toLowerCase(Locale.ROOT);
    }

    /** The constants this entry's line is filled with. */
    public Object[] constants() {
        return constants.get();
    }

    /** How many figures of the player's own the caller fills in. */
    public int ownFigures() {
        return ownFigures;
    }

    /** The tooltip, for an entry with no figures of the player's own. */
    public Component help() {
        return help(NO_FIGURES);
    }

    /** The tooltip, with the player's own figures where the entry takes them. */
    public Component help(Object... figures) {
        if (!tooltip) {
            throw new IllegalStateException(this + " has no tooltip, only the book's entry");
        }
        if (figures.length != ownFigures) {
            throw new IllegalArgumentException(this + " takes " + ownFigures + " figures, given " + figures.length);
        }
        Object[] fixed = constants();
        if (fixed.length == 0) {
            return Component.translatable(key(), figures);
        }
        Object[] all = new Object[fixed.length + figures.length];
        System.arraycopy(fixed, 0, all, 0, fixed.length);
        System.arraycopy(figures, 0, all, fixed.length, figures.length);
        return Component.translatable(key(), all);
    }

    /** The term's name, as the handbook heads its entry and lists it in the index. */
    public Component term() {
        return Component.translatable(termKey());
    }

    public String termKey() {
        return "emeraldstreet.handbook.term." + name().toLowerCase(Locale.ROOT);
    }

    /**
     * The line that opens the term's entry in the handbook: the tooltip itself, or for a tooltip with the player's own figures, which a
     * book read by anyone can't fill in, the same said in general words ({@code emeraldstreet.handbook.short.<name>}), filled from
     * constants. Null for a term with no tooltip, whose entry is all its own.
     */
    public Component handbookText() {
        if (!tooltip) {
            return null;
        }
        return ownFigures == 0 ? help() : Component.translatable(shortKey(), shortConstants());
    }

    /** The entry's body, after its opening line: more than a tooltip can say. Optional for a term with a tooltip. */
    public String entryKey() {
        return "emeraldstreet.handbook.entry." + name().toLowerCase(Locale.ROOT);
    }

    public Component entry() {
        return Component.translatable(entryKey(), entryFigures());
    }

    /** The constants an entry's body is filled with. */
    public Object[] entryFigures() {
        return switch (this) {
            case FEE -> new Object[] {percent(Pricing.FEE)};
            case INBOX -> new Object[] {Account.MAX_NOTICES};
            case LIMIT, STOP -> new Object[] {Exchange.MAX_ORDERS};
            case PRICE_ALERT -> new Object[] {Account.MAX_ALERTS};
            case FAVOURITE -> new Object[] {Account.MAX_FAVOURITES};
            case DAILY_LIMIT -> new Object[] {Exchange.CARD_LIMITS.get(1), Exchange.CARD_LIMITS.get(2), Exchange.CARD_LIMITS.get(3)};
            case WALLET -> new Object[] {WalletItem.ROOM};
            case SEVERANCE -> new Object[] {PlayerCompany.SEVERANCE_DAYS, PlayerCompany.RETURN_DAYS};
            default -> new Object[0];
        };
    }

    /** A remark in the margin, in the book's own voice. Optional. */
    public String asideKey() {
        return "emeraldstreet.handbook.aside." + name().toLowerCase(Locale.ROOT);
    }

    /** The parts of the game the term's entry describes. Empty for a tooltip only term. */
    public Set<Handbook.Topic> topics() {
        return switch (this) {
            case NET_WORTH, SHARE -> Set.of(Handbook.Topic.ACCOUNTS, Handbook.Topic.TRADING);
            case FEE -> Set.of(Handbook.Topic.TRADING);
            case DEPOSIT, WITHDRAW, FREE_TO_WITHDRAW, HELD_BACK -> Set.of(Handbook.Topic.ACCOUNTS);
            case INBOX -> Set.of(Handbook.Topic.NOTICES);
            case LIMIT, STOP, PRICE_ALERT, FAVOURITE -> Set.of(Handbook.Topic.ORDERS);
            case DIVIDEND, REGIMES, SPLIT, MERGE, REPORT, DELISTING, RESTRUCTURING -> Set.of(Handbook.Topic.PRICES);
            case CARD_SPENDS, BANK_CARD, DAILY_LIMIT, WALLET, GIFT_CARD, COUPON -> Set.of(Handbook.Topic.CARD);
            case SHORT, COVER, MARGIN, MARGIN_LEVEL, BORROWED, MARGIN_CALL -> Set.of(Handbook.Topic.BORROWING);
            case VAULT, OWNER_AWAY, ROLE_WORKER, ROLE_MANAGER, ROLE_ACCOUNTANT, ROLE_LEAD -> Set.of(Handbook.Topic.FIRM);
            case DEMAND, TAKE_PROFIT, INSURANCE, INSPECTIONS, STARTUP, STARTUP_BUYOUT -> Set.of(Handbook.Topic.DECISIONS);
            case LOAN -> Set.of(Handbook.Topic.LOANS);
            case COVER_UP, SCANDAL, STRIKE, POACHING -> Set.of(Handbook.Topic.TROUBLE);
            case HEADHUNTER, CHECK_REFERENCE, CV_CLAIM, REPUTATION, TRANSFER_ROLE, MORALE, BONUS, RAISE, WALKING_OUT, SEVERANCE ->
                    Set.of(Handbook.Topic.STAFF);
            case BOOK_VALUE, BOOK_BID, BOOK_ASK, PREMIUM, CARRY, OFFERING, PAYOUT, BUYBACK, SELL_FOUNDER, INTERIM, RECEIVERSHIP, LISTING,
                    FOUNDERS_SHARES ->
                    Set.of(Handbook.Topic.LISTING);
            case PENSION_FUND -> Set.of(Handbook.Topic.PENSION);
            case TAX, REALIZED, CARRIED, ARREARS, CORPORATE_TAX, BASIS -> Set.of(Handbook.Topic.TAX);
            case FINE -> Set.of(Handbook.Topic.TAX, Handbook.Topic.TROUBLE);
            case CONJURED, NET_CREATED, PROMISES, TREASURY, MEASURE -> Set.of(Handbook.Topic.MINISTRY);
            case COVER_POLICY, CLAIM -> Set.of(Handbook.Topic.COVER);
            case LUXURY, WEEKLY_CHARGE, EMERALD_CLUB -> Set.of(Handbook.Topic.SHOP);
            case CERTIFICATE, TROPHY -> Set.of(Handbook.Topic.KEEPSAKES);
            case HOLDINGS_MARGIN, OFFER_PERCENT, ROLE_SLOTS, HIRE_PERSON, FIRE_PERSON, FIRM_REPORT -> Set.of();
        };
    }

    public String shortKey() {
        return "emeraldstreet.handbook.short." + name().toLowerCase(Locale.ROOT);
    }

    /** The constants a general-words line is filled with. */
    public Object[] shortConstants() {
        return switch (this) {
            case MARGIN, BORROWED -> new Object[] {Exchange.BORROW_BASE_CENTS / Money.CENTS_PER_EMERALD};
            case BONUS -> new Object[] {Staff.BONUS_DAYS, Staff.BONUS_COOLDOWN_DAYS};
            default -> new Object[0];
        };
    }

    /** What a role does. */
    public static Glossary role(Staff.Role role) {
        return switch (role) {
            case WORKER -> ROLE_WORKER;
            case MANAGER -> ROLE_MANAGER;
            case ACCOUNTANT -> ROLE_ACCOUNTANT;
            case LEAD -> ROLE_LEAD;
        };
    }

    private static long percent(double share) {
        return Math.round(share * 100);
    }
}
