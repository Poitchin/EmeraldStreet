package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.WalletItem;
import com.github.poitchin.emeraldstreet.market.Account;
import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Company;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Growth;
import com.github.poitchin.emeraldstreet.market.Listing;
import com.github.poitchin.emeraldstreet.market.Market;
import com.github.poitchin.emeraldstreet.market.Ministry;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.Offer;
import com.github.poitchin.emeraldstreet.market.PlayerCompany;
import com.github.poitchin.emeraldstreet.market.Pricing;
import com.github.poitchin.emeraldstreet.market.Scandal;
import com.github.poitchin.emeraldstreet.market.Staff;
import com.github.poitchin.emeraldstreet.market.Treasury;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What the Trader's Handbook says beyond the {@link Glossary}'s terms: its explainers, and the parts of the game each piece of it
 * describes. Every figure in its lines is filled from a constant here, never written by hand.
 */
public final class Handbook {
    private Handbook() {
    }

    /**
     * A part of the game the book describes, by the source files that decide how it works, under the mod's package. When a change
     * touches one of them, the pieces of the book on that topic should be read again, since longer prose is what goes stale.
     */
    public enum Topic {
        ACCOUNTS("market/Account.java", "market/Brokerage.java", "server/TerminalService.java"),
        WORLD("server/WorldActivity.java"),
        TRADING("market/Pricing.java", "market/Brokerage.java"),
        PRICES("market/Market.java", "market/Company.java", "market/MarketEvent.java", "market/CompanyReport.java",
                "market/Story.java"),
        NEWS("market/News.java", "market/Edition.java", "content/PaperStackBlock.java", "content/PinnedPapersBlock.java",
                "content/TickerTapeBlock.java", "content/MarketBell.java"),
        RANKINGS("market/Rankings.java", "market/Achievements.java"),
        NOTICES("market/Notice.java", "market/Account.java"),
        ORDERS("market/PendingOrder.java", "market/PriceAlert.java"),
        BORROWING("market/Brokerage.java"),
        CARD("content/BankCard.java", "server/CardPayments.java", "content/WalletItem.java", "content/GiftCard.java",
                "content/Coupon.java", "server/ModLoot.java"),
        FIRM("market/PlayerCompany.java", "market/Companies.java", "market/BusinessType.java"),
        DECISIONS("market/Decision.java", "market/Harvest.java", "market/Dig.java", "market/Shelves.java", "market/Voyage.java",
                "market/Venture.java"),
        STAFF("market/Staff.java", "market/Person.java", "market/Pool.java"),
        TROUBLE("market/Scandal.java", "market/Strike.java", "market/Offer.java"),
        GROWTH("market/Growth.java"),
        LOANS("market/Treasury.java"),
        LISTING("market/Listing.java", "market/Listings.java", "market/OrderBook.java"),
        PENSION("market/PensionFund.java"),
        TAX("market/TaxOffice.java", "market/Treasury.java"),
        MINISTRY("market/Ministry.java", "market/Policy.java", "market/Ledger.java"),
        SHOP("market/Shop.java", "market/Luxury.java"),
        COVER("market/Claim.java", "server/CoverClaims.java"),
        KEEPSAKES("market/Keepsake.java");

        private final List<String> files;

        Topic(String... files) {
            this.files = List.of(files);
        }

        /** The files, as paths under the mod's package, {@code com/github/poitchin/emeraldstreet/}. */
        public List<String> files() {
            return files;
        }
    }

    /**
     * An explainer: a few paragraphs on how something works from start to finish, which a tooltip can never be. Its lines are
     * {@code handbook.piece.<id>.title} and {@code .1} up to its number of paragraphs, kept apart so a page can turn between them. Under
     * it, the terms it leans on, as links to their entries.
     */
    public enum Piece {
        OPENING_AN_ACCOUNT(Glossary.Chapter.FIRST_WEEK, 3,
                List.of(Glossary.DEPOSIT, Glossary.WITHDRAW, Glossary.FREE_TO_WITHDRAW, Glossary.HELD_BACK), Set.of(Topic.ACCOUNTS)),
        YOUR_FIRST_SHARE(Glossary.Chapter.FIRST_WEEK, 4,
                List.of(Glossary.SHARE, Glossary.FEE, Glossary.DIVIDEND, Glossary.LIMIT, Glossary.NET_WORTH),
                Set.of(Topic.TRADING, Topic.PRICES, Topic.NEWS)),
        READING_THE_NEWS(Glossary.Chapter.FIRST_WEEK, 3, List.of(Glossary.REPORT, Glossary.REGIMES), Set.of(Topic.NEWS, Topic.PRICES)),
        KEEPING_SCORE(Glossary.Chapter.FIRST_WEEK, 4, List.of(Glossary.NET_WORTH, Glossary.INBOX),
                Set.of(Topic.RANKINGS, Topic.NOTICES, Topic.KEEPSAKES)),

        WHY_PRICES_MOVE(Glossary.Chapter.FLOOR, 4, List.of(Glossary.REPORT, Glossary.REGIMES),
                Set.of(Topic.PRICES, Topic.TRADING, Topic.WORLD)),
        ORDERS_THAT_WAIT(Glossary.Chapter.FLOOR, 3, List.of(Glossary.LIMIT, Glossary.STOP, Glossary.PRICE_ALERT, Glossary.FAVOURITE),
                Set.of(Topic.ORDERS)),
        SPLITS_MERGES_AND_DELISTINGS(Glossary.Chapter.FLOOR, 4,
                List.of(Glossary.SPLIT, Glossary.MERGE, Glossary.DELISTING, Glossary.RESTRUCTURING),
                Set.of(Topic.PRICES, Topic.ORDERS)),

        MONEY_IN_MONEY_OUT(Glossary.Chapter.BANK, 3, List.of(Glossary.FREE_TO_WITHDRAW, Glossary.HELD_BACK, Glossary.WITHDRAW),
                Set.of(Topic.ACCOUNTS, Topic.TAX, Topic.BORROWING)),
        PAYING_WITH_A_CARD(Glossary.Chapter.BANK, 4,
                List.of(Glossary.BANK_CARD, Glossary.CARD_SPENDS, Glossary.DAILY_LIMIT, Glossary.WALLET, Glossary.GIFT_CARD, Glossary.COUPON),
                Set.of(Topic.CARD)),

        SELLING_WHAT_YOU_DONT_OWN(Glossary.Chapter.BORROWING, 3, List.of(Glossary.SHORT, Glossary.COVER, Glossary.STOP, Glossary.DIVIDEND),
                Set.of(Topic.BORROWING, Topic.TRADING)),
        WHEN_THE_BROKERS_CALL(Glossary.Chapter.BORROWING, 4,
                List.of(Glossary.MARGIN, Glossary.BORROWED, Glossary.MARGIN_LEVEL, Glossary.MARGIN_CALL), Set.of(Topic.BORROWING)),

        STARTING_A_FIRM(Glossary.Chapter.FIRM, 5,
                List.of(Glossary.VAULT, Glossary.DEMAND, Glossary.TAKE_PROFIT, Glossary.INSURANCE, Glossary.INSPECTIONS, Glossary.STARTUP),
                Set.of(Topic.FIRM, Topic.DECISIONS)),
        PEOPLE(Glossary.Chapter.FIRM, 5,
                List.of(Glossary.CHECK_REFERENCE, Glossary.CV_CLAIM, Glossary.MORALE, Glossary.BONUS, Glossary.RAISE, Glossary.STRIKE,
                        Glossary.WALKING_OUT, Glossary.SEVERANCE),
                Set.of(Topic.STAFF, Topic.TROUBLE, Topic.FIRM)),
        WHEN_THINGS_GO_WRONG(Glossary.Chapter.FIRM, 4,
                List.of(Glossary.SCANDAL, Glossary.COVER_UP, Glossary.POACHING, Glossary.HEADHUNTER), Set.of(Topic.TROUBLE, Topic.FIRM)),
        GROWING(Glossary.Chapter.FIRM, 3, List.of(Glossary.LOAN, Glossary.DEMAND, Glossary.ROLE_LEAD), Set.of(Topic.GROWTH, Topic.LOANS)),
        WHEN_YOURE_AWAY(Glossary.Chapter.FIRM, 2, List.of(Glossary.OWNER_AWAY, Glossary.INTERIM, Glossary.RECEIVERSHIP),
                Set.of(Topic.FIRM, Topic.LISTING)),

        THE_LIFE_OF_A_LISTED_COMPANY(Glossary.Chapter.GOING_PUBLIC, 4,
                List.of(Glossary.LISTING, Glossary.BOOK_VALUE, Glossary.OFFERING, Glossary.PAYOUT, Glossary.BUYBACK, Glossary.RECEIVERSHIP),
                Set.of(Topic.LISTING)),
        THE_ORDER_BOOK(Glossary.Chapter.GOING_PUBLIC, 3, List.of(Glossary.BOOK_BID, Glossary.BOOK_ASK, Glossary.PENSION_FUND),
                Set.of(Topic.LISTING, Topic.PENSION)),

        WHERE_YOUR_TAX_GOES(Glossary.Chapter.MINISTRY, 3,
                List.of(Glossary.TAX, Glossary.REALIZED, Glossary.CORPORATE_TAX, Glossary.ARREARS, Glossary.TREASURY), Set.of(Topic.TAX)),
        THE_MINISTRYS_MEASURES(Glossary.Chapter.MINISTRY, 2, List.of(Glossary.MEASURE, Glossary.NET_CREATED), Set.of(Topic.MINISTRY)),

        THE_SHOP(Glossary.Chapter.FINER_THINGS, 2, List.of(Glossary.LUXURY, Glossary.WEEKLY_CHARGE, Glossary.EMERALD_CLUB),
                Set.of(Topic.SHOP, Topic.MINISTRY)),
        PEACE_OF_MIND(Glossary.Chapter.FINER_THINGS, 2, List.of(Glossary.COVER_POLICY, Glossary.CLAIM), Set.of(Topic.COVER, Topic.SHOP));

        private final Glossary.Chapter chapter;
        private final int paragraphs;
        private final List<Glossary> see;
        private final Set<Topic> topics;

        Piece(Glossary.Chapter chapter, int paragraphs, List<Glossary> see, Set<Topic> topics) {
            this.chapter = chapter;
            this.paragraphs = paragraphs;
            this.see = see;
            this.topics = topics;
        }

        public Glossary.Chapter chapter() {
            return chapter;
        }

        public int paragraphs() {
            return paragraphs;
        }

        /** The terms it leans on, linked under it. */
        public List<Glossary> see() {
            return see;
        }

        public Set<Topic> topics() {
            return topics;
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public String titleKey() {
            return "emeraldstreet.handbook.piece." + id() + ".title";
        }

        /** Paragraph {@code number}, counting from 1. */
        public String paragraphKey(int number) {
            return "emeraldstreet.handbook.piece." + id() + "." + number;
        }

        public Component title() {
            return Component.translatable(titleKey());
        }

        public Component paragraph(int number) {
            return Component.translatable(paragraphKey(number), figures(number));
        }

        /** The constants paragraph {@code number} is filled with. */
        public Object[] figures(int number) {
            return switch (this) {
                case YOUR_FIRST_SHARE -> number == 3 ? new Object[] {percent(Pricing.FEE), percent(Pricing.SPREAD)} : new Object[0];
                case KEEPING_SCORE -> number == 4 ? new Object[] {Account.MAX_NOTICES} : new Object[0];
                case ORDERS_THAT_WAIT -> switch (number) {
                    case 2 -> new Object[] {Exchange.MAX_ORDERS};
                    case 3 -> new Object[] {Account.MAX_ALERTS, Account.MAX_FAVOURITES};
                    default -> new Object[0];
                };
                case WHEN_THE_BROKERS_CALL -> switch (number) {
                    case 1 -> new Object[] {Exchange.BORROW_BASE_CENTS / Money.CENTS_PER_EMERALD, percent(Exchange.INITIAL_MARGIN)};
                    case 3 -> new Object[] {percent(Exchange.WARNING_MARGIN), percent(Exchange.MAINTENANCE_MARGIN)};
                    case 4 -> new Object[] {percent(Exchange.INITIAL_MARGIN)};
                    default -> new Object[0];
                };
                case THE_LIFE_OF_A_LISTED_COMPANY -> switch (number) {
                    case 1 -> new Object[] {Listing.MIN_DAYS, percent(Listing.LISTING_FEE)};
                    case 3 -> new Object[] {Listing.INTERIM_MAX_DAYS, Listing.RECEIVERSHIP_DAYS};
                    case 4 -> new Object[] {percent(Listing.BUYOUT_PREMIUM)};
                    default -> new Object[0];
                };
                case WHERE_YOUR_TAX_GOES -> switch (number) {
                    case 1 -> new Object[] {percent(Treasury.TAX_RATE)};
                    case 2 -> new Object[] {percent(Treasury.ARREARS_FINE)};
                    default -> new Object[0];
                };
                case THE_MINISTRYS_MEASURES -> number == 2 ? new Object[] {Ministry.NOTICE_DAYS, Ministry.TERM_DAYS} : new Object[0];
                case STARTING_A_FIRM -> number == 1 ? new Object[] {percent(BusinessType.FOUNDING_FEE)} : new Object[0];
                case PEOPLE -> number == 3 ? new Object[] {Staff.TRANSFER_COOLDOWN_DAYS} : new Object[0];
                case WHEN_THINGS_GO_WRONG -> switch (number) {
                    case 1 -> new Object[] {PlayerCompany.MAX_MISSED_PAYDAYS};
                    case 3 -> new Object[] {Scandal.HIDDEN_DAYS};
                    case 4 -> new Object[] {Offer.SETTLING_DAYS};
                    default -> new Object[0];
                };
                case GROWING -> switch (number) {
                    case 1 -> new Object[] {percent(Treasury.LOAN_DEPOSIT)};
                    case 2 -> new Object[] {Treasury.LOAN_BAN_DAYS};
                    case 3 -> new Object[] {Math.round(Growth.PRIVATE_MAX_SCALE)};
                    default -> new Object[0];
                };
                case SPLITS_MERGES_AND_DELISTINGS -> switch (number) {
                    case 1, 2 -> new Object[] {Company.SPLIT_RATIO, Company.SPLIT_RATIO};
                    case 4 -> new Object[] {Market.RESTRUCTURING_DAYS};
                    default -> new Object[0];
                };
                case PAYING_WITH_A_CARD -> switch (number) {
                    case 2 -> new Object[] {Exchange.CARD_LIMITS.get(1), Exchange.CARD_LIMITS.get(2), Exchange.CARD_LIMITS.get(3)};
                    case 3 -> new Object[] {WalletItem.ROOM};
                    default -> new Object[0];
                };
                default -> new Object[0];
            };
        }
    }

    /**
     * Street Talk: the trade's slang, at the back of the book. None of it describes how the game works, so none of it names a topic. Its
     * lines are {@code handbook.slang.<id>.term} and {@code handbook.slang.<id>}.
     */
    public enum Slang {
        BLUE_CHIP, DEAD_CAT_BOUNCE, BAGHOLDER, DIAMOND_HANDS, PAPER_HANDS, TO_THE_MOON,
        FALLING_KNIFE, GREATER_FOOL, WINDOW_DRESSING, CHURN, PENNY_STOCK, SMART_MONEY,
        CORRECTION, PRICED_IN, DUE_DILIGENCE, FAT_FINGER, WHALE, GOLDEN_PARACHUTE,
        HAIRCUT;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public String key() {
            return "emeraldstreet.handbook.slang." + id();
        }

        public String termKey() {
            return key() + ".term";
        }

        public Component term() {
            return Component.translatable(termKey());
        }

        public Component text() {
            return Component.translatable(key());
        }
    }

    /** How many paragraphs the foreword has: {@code handbook.foreword.1} and up. */
    public static final int FOREWORD_PARAGRAPHS = 3;

    static long percent(double share) {
        return Math.round(share * 100);
    }
}
