package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.regex.Pattern;

/**
 * News in two parts, read from {@code data/<namespace>/emeraldstreet/story/<id>.json}: an opening headline says
 * something is going on with a company, or with everyone if {@code ticker} is null, and a few game days later one of its endings is drawn
 * and announced. The opening's headline is {@code emeraldstreet.news.story_<id>}, each ending's {@code emeraldstreet.news.story_<id>_<ending>}.
 *
 * <p>The ending is drawn only when it's due, from the market's seeded stream: nothing about it is saved before then, so no command, save
 * file or client can know it. A story is never a rumor. Its expected total move, the opening and its endings by weight, is within
 * {@link MarketEvent#MAX_MAGNITUDE} like an event's, and most shipped stories have one near zero with a large ending either way: the opening
 * is a bet with a deadline, not a tip.
 *
 * @param opening  the opening's change in log fair value before random scaling, as an event's magnitude
 * @param minDays  the fewest game days before the ending is due
 * @param maxDays  the most game days before the ending is due
 * @param headline the opening's text when the lang file has none, or null
 * @param enabled  false takes a story out of the news, for a datapack replacing one of these files
 */
public record Story(String id, String ticker, double opening, int minDays, int maxDays, List<Ending> endings, String headline, boolean enabled) {
    /** Every story's headlines start with this, which no event's name may ({@link MarketEvent#RESERVED}). */
    public static final String PREFIX = "story_";
    private static final Pattern ID = Pattern.compile("[a-z0-9_]{1,40}");
    private static final Pattern ENDING_ID = Pattern.compile("[a-z0-9_]{1,16}");
    /** Most endings one story may have, so that each is a real possibility a player can weigh. */
    static final int MAX_ENDINGS = 4;
    /** The longest a story may run. A verdict should land while the people who saw it open still remember it. */
    static final int MAX_DAYS = 14;

    /**
     * One way a story can end, chosen by {@code weight} among its story's endings.
     *
     * @param magnitude the change in log fair value before random scaling
     * @param headline  its text when the lang file has none, or null
     * @param also      other companies it touches, as an event's knock-ons: a merger can be one company's win and another's loss
     */
    public record Ending(String id, double weight, double magnitude, String headline, List<MarketEvent.Link> also) {
        public Ending {
            also = List.copyOf(also);
        }

        public Ending(String id, double weight, double magnitude) {
            this(id, weight, magnitude, null, List.of());
        }

        static final Codec<Ending> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("id").forGetter(Ending::id),
                Codec.DOUBLE.optionalFieldOf("weight", 1.0).forGetter(Ending::weight),
                Codec.DOUBLE.fieldOf("magnitude").forGetter(Ending::magnitude),
                Codec.STRING.optionalFieldOf("headline").forGetter(ending -> Optional.ofNullable(ending.headline())),
                MarketEvent.Link.CODEC.listOf().optionalFieldOf("also", List.of()).forGetter(Ending::also)
        ).apply(i, (id, weight, magnitude, headline, also) -> new Ending(id, weight, magnitude, headline.orElse(null), also)));
    }

    public Story {
        endings = List.copyOf(endings);
    }

    public Story(String id, String ticker, double opening, int minDays, int maxDays, List<Ending> endings) {
        this(id, ticker, opening, minDays, maxDays, endings, null, true);
    }

    /** Reads a story's file, whose ID is the file's name. */
    public static Codec<Story> codec(String id) {
        return RecordCodecBuilder.<Story>create(i -> i.group(
                Codec.STRING.optionalFieldOf("ticker").forGetter(story -> Optional.ofNullable(story.ticker())),
                Codec.DOUBLE.fieldOf("opening").forGetter(Story::opening),
                Codec.INT.listOf().fieldOf("days").forGetter(story -> List.of(story.minDays(), story.maxDays())),
                Ending.CODEC.listOf().fieldOf("endings").forGetter(Story::endings),
                Codec.STRING.optionalFieldOf("headline").forGetter(story -> Optional.ofNullable(story.headline())),
                Codec.BOOL.optionalFieldOf("enabled", true).forGetter(Story::enabled)
        ).apply(i, (ticker, opening, days, endings, headline, enabled) -> new Story(id, ticker.orElse(null), opening,
                days.isEmpty() ? 0 : days.getFirst(), days.size() == 2 ? days.get(1) : -1, endings, headline.orElse(null), enabled)))
                .validate(Story::validate);
    }

    private DataResult<Story> validate() {
        String problem = problem();
        return problem == null ? DataResult.success(this) : DataResult.error(() -> problem);
    }

    private String problem() {
        if (!ID.matcher(id).matches()) {
            return "the file's name must be 1 to 40 lowercase letters, digits or underscores: " + id;
        }
        if (ticker != null && !Company.TICKER.matcher(ticker).matches()) {
            return "ticker must be 1 to 6 capital letters or digits: " + ticker;
        }
        if (!(Math.abs(opening) <= MarketEvent.MAX_MAGNITUDE)) {
            return "opening must be between -" + MarketEvent.MAX_MAGNITUDE + " and " + MarketEvent.MAX_MAGNITUDE;
        }
        if (minDays < 1 || maxDays < minDays || maxDays > MAX_DAYS) {
            return "days must be [fewest, most], from 1 to " + MAX_DAYS;
        }
        if (endings.size() < 2 || endings.size() > MAX_ENDINGS) {
            return "a story needs 2 to " + MAX_ENDINGS + " endings";
        }
        String text = headlineProblem(headline);
        if (text != null) {
            return text;
        }
        for (int index = 0; index < endings.size(); index++) {
            Ending ending = endings.get(index);
            String name = ending.id();
            if (!ENDING_ID.matcher(name).matches()) {
                return "an ending's id must be 1 to 16 lowercase letters, digits or underscores: " + name;
            }
            if (endings.subList(0, index).stream().anyMatch(earlier -> earlier.id().equals(name))) {
                return "two endings are called " + name;
            }
            if (!(ending.weight() > 0) || Double.isInfinite(ending.weight())) {
                return "ending " + name + "'s weight must be above 0";
            }
            if (!(Math.abs(ending.magnitude()) <= MarketEvent.MAX_MAGNITUDE)) {
                return "ending " + name + "'s magnitude must be between -" + MarketEvent.MAX_MAGNITUDE + " and " + MarketEvent.MAX_MAGNITUDE;
            }
            text = headlineProblem(ending.headline());
            if (text != null) {
                return "ending " + name + ": " + text;
            }
            String link = MarketEvent.linkProblem(ticker, ending.also());
            if (link != null) {
                return "ending " + name + ": " + link;
            }
        }
        // The whole story, at its expected ending, is held to what one event may move, so it's no surer a fortune than an event.
        if (!(Math.abs(expectedTotal()) <= MarketEvent.MAX_MAGNITUDE)) {
            return "the opening and the endings by weight must add up to between -" + MarketEvent.MAX_MAGNITUDE + " and " + MarketEvent.MAX_MAGNITUDE;
        }
        return null;
    }

    private static String headlineProblem(String headline) {
        return headline != null && headline.isBlank() ? "headline is empty"
                : headline != null && headline.length() > MarketEvent.MAX_HEADLINE_LENGTH ? "headline must be at most " + MarketEvent.MAX_HEADLINE_LENGTH + " characters"
                : null;
    }

    /** The opening's headline ID, which the News app and the paper know this story by. */
    public String newsId() {
        return PREFIX + id;
    }

    /** The headline ID of one of its endings. */
    public String newsId(Ending ending) {
        return newsId() + "_" + ending.id();
    }

    /** The opening as an event: what the market applies, and what traders, tags and the paper read its headline as. */
    MarketEvent openingEvent() {
        return new MarketEvent(newsId(), ticker, opening, headline, true, List.of());
    }

    /** An ending as an event, the same way. */
    MarketEvent endingEvent(Ending ending) {
        return new MarketEvent(newsId(ending), ticker, ending.magnitude(), ending.headline(), true, ending.also());
    }

    /** Its ending with this ID, or null. */
    public Ending ending(String endingId) {
        return endings.stream().filter(ending -> ending.id().equals(endingId)).findFirst().orElse(null);
    }

    /** Draws an ending by weight. */
    Ending draw(SplittableRandom random) {
        double total = endings.stream().mapToDouble(Ending::weight).sum();
        double pick = random.nextDouble() * total;
        for (Ending ending : endings) {
            pick -= ending.weight();
            if (pick < 0) {
                return ending;
            }
        }
        return endings.getLast();
    }

    /** Its opening plus its endings' magnitudes by weight, at the company it's about: what it moves on average. */
    double expectedTotal() {
        double total = endings.stream().mapToDouble(Ending::weight).sum();
        double endingsBy = endings.stream().mapToDouble(ending -> ending.weight() * ending.magnitude()).sum();
        return opening + endingsBy / total;
    }

    /**
     * What it moves this company's log fair value by on average, opening and ending, knock-ons included: what {@link Market#expectedDrift}
     * takes back out for each chance of it.
     */
    double expectedEffectOn(Company company) {
        // As MarketEvent.effectOn would answer for the opening and each ending, without making them: this runs every hour for every company.
        if (ticker == null) {
            return expectedTotal() * company.beta();
        }
        if (ticker.equals(company.ticker())) {
            return expectedTotal();
        }
        double total = 0;
        double effect = 0;
        for (Ending ending : endings) {
            total += ending.weight();
            for (MarketEvent.Link link : ending.also()) {
                if (link.ticker().equals(company.ticker())) {
                    effect += ending.weight() * ending.magnitude() * link.share();
                }
            }
        }
        return effect / total;
    }

    /** Every headline ID it can produce: the opening's and each ending's. */
    public List<String> headlineIds() {
        List<String> ids = new ArrayList<>();
        ids.add(newsId());
        endings.forEach(ending -> ids.add(newsId(ending)));
        return ids;
    }
}
