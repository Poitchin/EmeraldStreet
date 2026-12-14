package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Something that happens to a company, or to everyone if {@code ticker} is null, read from
 * {@code data/<namespace>/emeraldstreet/event/<id>.json}. Its headline is {@code emeraldstreet.news.<id>} in the lang file.
 *
 * @param magnitude the change in log fair value before random scaling. Market-wide events are scaled by each company's beta too
 * @param headline  the text to show when the lang file has no headline for it, since a datapack can't add to the lang file. Null
 *                  for none
 * @param enabled   false takes an event out of the news, for a datapack replacing one of these files
 * @param also      other companies it touches, each by a share of its effect: a blight at the farmers is a bad week for the bakers.
 *                  Only for an event about one company. The headline names only that company, so working out who else it hits is
 *                  the reader's, and the Terminal tags only the company named
 * @param wordings  how many ways its headline is written in the lang file: {@code emeraldstreet.news.<id>} and then
 *                  {@code emeraldstreet.news.<id>.<n>} for each further one. Words only: which one is published changes nothing else
 * @param template  true for a generic event that can fire for any non-player company with fewer than {@link Market#TARGET_OWN_EVENTS}
 *                  dedicated events. Cannot name a {@code ticker} or {@code also} links; a datapack {@code headline} must contain
 *                  {@link #TEMPLATE_PLACEHOLDER}
 *
 * <p>Nothing limits how many events one company has. Depth caps what each headline can pay, not each month, so every event added
 * to a company widens its news edge and its swings: a datapack should give a company about two, as the shipped files do. A link
 * in {@code also} counts the same way, at its share, so the shipped links are under half size and add about a sixth to the news.
 */
public record MarketEvent(String id, String ticker, double magnitude, String headline, boolean enabled, List<Link> also, int wordings, boolean template) {
    /** Placeholder substituted with the company's name in a datapack template event's {@code headline}. */
    public static final String TEMPLATE_PLACEHOLDER = "%company%";
    /** Prefix on {@link News#args()}'s first entry marking a published template headline and carrying its target ticker. */
    public static final String TEMPLATE_ARG = "template:";
    /**
     * Another company an event touches, by {@code share} of its effect. A negative share helps a rival when the news is bad for the
     * company named, and hurts it when the news is good.
     */
    public record Link(String ticker, double share) {
        static final Codec<Link> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("ticker").forGetter(Link::ticker),
                Codec.DOUBLE.fieldOf("share").forGetter(Link::share)
        ).apply(i, Link::new));
    }

    private static final Pattern ID = Pattern.compile("[a-z0-9_]{1,64}");
    /**
     * The starts of every other headline's ID. An event's headline shares their IDs, and traders read any headline whose ID is an
     * event's as that event, so an event mustn't be named like one of them.
     */
    private static final List<String> RESERVED = List.of("activity_", "bankrupt", "company_", "cover_up_", "delisted", "distressed", "dividends",
            "minister_", "policy_", "quarry_", "regime_", "relisted", "reverse_split", "split", Story.PREFIX, "strike_", "tax_scandal_", "trader_");
    /** A little above the largest shipped event, ENDR's. At the fixed depth, a much larger one would make a single headline a fortune. */
    static final double MAX_MAGNITUDE = 0.6;
    /**
     * Most companies one event can touch besides its own. A link moves its company by up to the event's own size, so every link
     * adds to the news edge the way another event would: a few keep one headline from moving half the market.
     */
    static final int MAX_LINKS = 3;
    /** Most wordings one event's headline may have. */
    static final int MAX_WORDINGS = 8;
    /** Most characters a datapack headline may have, matching the packet limit. */
    public static final int MAX_HEADLINE_LENGTH = 256;

    public MarketEvent {
        also = List.copyOf(also);
    }

    public MarketEvent(String id, String ticker, double magnitude) {
        this(id, ticker, magnitude, null, true);
    }

    public MarketEvent(String id, String ticker, double magnitude, String headline, boolean enabled) {
        this(id, ticker, magnitude, headline, enabled, List.of());
    }

    public MarketEvent(String id, String ticker, double magnitude, String headline, boolean enabled, List<Link> also) {
        this(id, ticker, magnitude, headline, enabled, also, 1, false);
    }

    public MarketEvent(String id, String ticker, double magnitude, String headline, boolean enabled, List<Link> also, int wordings) {
        this(id, ticker, magnitude, headline, enabled, also, wordings, false);
    }

    /** Reads an event's file, whose ID is the file's name. */
    public static Codec<MarketEvent> codec(String id) {
        return RecordCodecBuilder.<MarketEvent>create(i -> i.group(
                Codec.STRING.optionalFieldOf("ticker").forGetter(event -> Optional.ofNullable(event.ticker())),
                Codec.DOUBLE.fieldOf("magnitude").forGetter(MarketEvent::magnitude),
                Codec.STRING.optionalFieldOf("headline").forGetter(event -> Optional.ofNullable(event.headline())),
                Codec.BOOL.optionalFieldOf("enabled", true).forGetter(MarketEvent::enabled),
                Link.CODEC.listOf().optionalFieldOf("also", List.of()).forGetter(MarketEvent::also),
                Codec.INT.optionalFieldOf("wordings", 1).forGetter(MarketEvent::wordings),
                Codec.BOOL.optionalFieldOf("template", false).forGetter(MarketEvent::template)
        ).apply(i, (ticker, magnitude, headline, enabled, also, wordings, template) -> new MarketEvent(id, ticker.orElse(null), magnitude,
                headline.orElse(null), enabled, also, wordings, template)))
                .validate(MarketEvent::validate);
    }

    private DataResult<MarketEvent> validate() {
        String problem = !ID.matcher(id).matches() ? "the file's name must be 1 to 64 lowercase letters, digits or underscores: " + id
                : RESERVED.stream().anyMatch(id::startsWith) ? "the file's name can't start like another kind of headline: " + id
                : template && ticker != null ? "a template event can't name a ticker: " + ticker
                : template && !also.isEmpty() ? "a template event can't have also links"
                : ticker != null && !Company.TICKER.matcher(ticker).matches() ? "ticker must be 1 to 6 capital letters or digits: " + ticker
                : !(Math.abs(magnitude) <= MAX_MAGNITUDE) ? "magnitude must be between -" + MAX_MAGNITUDE + " and " + MAX_MAGNITUDE
                : headline != null && headline.isBlank() ? "headline is empty"
                : headline != null && headline.length() > MAX_HEADLINE_LENGTH ? "headline must be at most " + MAX_HEADLINE_LENGTH + " characters"
                : template && headline != null && !headline.contains(TEMPLATE_PLACEHOLDER) ? "a template event's headline must contain " + TEMPLATE_PLACEHOLDER
                : wordings < 1 || wordings > MAX_WORDINGS ? "wordings must be from 1 to " + MAX_WORDINGS
                : linkProblem(ticker, also);
        return problem == null ? DataResult.success(this) : DataResult.error(() -> problem);
    }

    /** What's wrong with these knock-ons on news about this company, or null. A story's endings are held to the same. */
    static String linkProblem(String ticker, List<Link> also) {
        if (also.isEmpty()) {
            return null;
        }
        if (ticker == null) {
            return "also is only for news about one company: news about everyone already touches them all";
        }
        if (also.size() > MAX_LINKS) {
            return "also can name at most " + MAX_LINKS + " companies";
        }
        for (int index = 0; index < also.size(); index++) {
            Link link = also.get(index);
            String other = link.ticker();
            if (!Company.TICKER.matcher(other).matches()) {
                return "also's ticker must be 1 to 6 capital letters or digits: " + other;
            }
            if (other.equals(ticker)) {
                return "also can't name the company the news is about: " + other;
            }
            if (also.subList(0, index).stream().anyMatch(earlier -> earlier.ticker().equals(other))) {
                return "also names " + other + " twice";
            }
            if (!(Math.abs(link.share()) <= 1) || link.share() == 0) {
                return "also's share must be between -1 and 1, and not 0: " + other;
            }
        }
        return null;
    }

    /**
     * How much of its magnitude reaches this company: its beta for an event about everyone, 1 for the company it's about, a link's
     * share for one it touches, and otherwise 0. {@link Market} moves prices by this and takes it back out of the average hour.
     */
    public double effectOn(Company company) {
        if (ticker == null) {
            return company.beta();
        }
        if (ticker.equals(company.ticker())) {
            return 1;
        }
        for (Link link : also) {
            if (link.ticker().equals(company.ticker())) {
                return link.share();
            }
        }
        return 0;
    }

    /** What its headline carries for a client to show when the lang file has none: the headline, if it has one. */
    List<String> newsArgs() {
        return headline == null ? List.of() : List.of(headline);
    }

    /** What a published template headline carries: its target ticker, the company's name, and any datapack fallback text. */
    List<String> templateArgs(Company company) {
        return headline == null
                ? List.of(TEMPLATE_ARG + company.ticker(), company.name())
                : List.of(TEMPLATE_ARG + company.ticker(), company.name(), headline);
    }
}
