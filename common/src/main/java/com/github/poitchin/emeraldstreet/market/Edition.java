package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A day's edition of the exchange's paper: the record of yesterday for anyone who wasn't watching. It's
 * saved in the paper item as headline IDs and arguments, never as text, so whoever reads it reads it in their own language, and it stays
 * as printed: the server keeps nothing.
 *
 * <p>It says nothing the News app didn't say yesterday. Every line is a headline the market kept, a report it published, a date the
 * Market app already shows, or the week's winner, which was broadcast. The headlines are in order of how big their event is, as its data
 * file says, which is no figure of its own.
 *
 * @param day       the market day it was printed for, the same all day, counted like the News app's day headings
 * @param headlines yesterday's headlines, each story once, at most {@link #MAX_HEADLINES}, largest first: the first is the lead story
 * @param ministry  what the Ministry announced yesterday: policies and the minister's statements
 * @param reports   reports published yesterday
 * @param due       companies whose report is due today, or was published today
 * @param mood      the last bull or bear market headline before today, if any is still kept
 * @param winner    the week's winner, on the day after a week ends
 * @param advert    which advertisement runs, below {@link #ADVERTS}
 * @param developing the IDs of headlines here that opened a story with no ending by the end of yesterday, printed as developing
 * @param replies   for each headline here that ends a story, the headline that opened it, printed above it as the News app shows it
 */
public record Edition(long day, List<News> headlines, List<News> ministry, List<Filing> reports, List<Filing> due, Optional<News> mood,
                      Optional<Exchange.Winner> winner, int advert, List<String> developing, List<Reply> replies) {
    public static final int MAX_HEADLINES = 8;
    /** How many advertisements the lang file has, {@code emeraldstreet.paper.ad.<n>} and {@code .<n>.text}. */
    public static final int ADVERTS = 8;
    /** Headlines that are the Ministry's, which get a column of their own. */
    private static final List<String> MINISTRY_PREFIXES = List.of("policy_", "minister_");
    private static final String REGIME_PREFIX = "regime_";
    /** A bull or bear market moves every company, so it leads over any one company's news. */
    private static final double REGIME_SIZE = 10;

    /**
     * A company's report, or its date. Its name is the company's lang key or, for a player's company, its name.
     *
     * @param result 1 for a beat, 0 for in line and -1 for a miss, as {@link CompanyReport} has it, and 0 for a date
     * @param line   which wording of the result, or -1 for a report that's only due
     */
    public record Filing(String ticker, String name, int result, int line) {
        public static final Codec<Filing> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("ticker").forGetter(Filing::ticker),
                Codec.STRING.optionalFieldOf("name", "").forGetter(Filing::name),
                Codec.INT.optionalFieldOf("result", 0).forGetter(Filing::result),
                Codec.INT.optionalFieldOf("line", -1).forGetter(Filing::line)
        ).apply(i, Filing::new));
    }

    /**
     * A story's ending and the headline that opened it.
     *
     * @param ending the ending's headline ID
     */
    public record Reply(String ending, News opening) {
        public static final Codec<Reply> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("ending").forGetter(Reply::ending),
                News.CODEC.fieldOf("opening").forGetter(Reply::opening)
        ).apply(i, Reply::new));
    }

    /** Every field but the day is optional, so that an edition printed before a field existed still reads. */
    public static final Codec<Edition> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("day").forGetter(Edition::day),
            News.CODEC.listOf().optionalFieldOf("headlines", List.of()).forGetter(Edition::headlines),
            News.CODEC.listOf().optionalFieldOf("ministry", List.of()).forGetter(Edition::ministry),
            Filing.CODEC.listOf().optionalFieldOf("reports", List.of()).forGetter(Edition::reports),
            Filing.CODEC.listOf().optionalFieldOf("due", List.of()).forGetter(Edition::due),
            News.CODEC.optionalFieldOf("mood").forGetter(Edition::mood),
            Exchange.Winner.CODEC.optionalFieldOf("winner").forGetter(Edition::winner),
            Codec.INT.optionalFieldOf("advert", 0).forGetter(Edition::advert),
            Codec.STRING.listOf().optionalFieldOf("developing", List.of()).forGetter(Edition::developing),
            Reply.CODEC.listOf().optionalFieldOf("replies", List.of()).forGetter(Edition::replies)
    ).apply(i, Edition::new));

    public Edition {
        headlines = List.copyOf(headlines);
        ministry = List.copyOf(ministry);
        reports = List.copyOf(reports);
        due = List.copyOf(due);
        developing = List.copyOf(developing);
        replies = List.copyOf(replies);
    }

    public Edition(long day, List<News> headlines, List<News> ministry, List<Filing> reports, List<Filing> due, Optional<News> mood,
                   Optional<Exchange.Winner> winner, int advert) {
        this(day, headlines, ministry, reports, due, mood, winner, advert, List.of(), List.of());
    }

    /** The headline that opened the story this headline ends, if it ends one and the paper has it. */
    public Optional<News> openingOf(News headline) {
        return replies.stream().filter(reply -> reply.ending().equals(headline.id())).map(Reply::opening).findFirst();
    }

    /** Whether this headline opened a story that hadn't ended by the time the paper went to print. */
    public boolean developing(News headline) {
        return developing.contains(headline.id());
    }

    /** The market day an hour falls on, as the News app counts it. */
    public static long dayOf(long step) {
        return Math.floorDiv(step, Market.STEPS_PER_DAY);
    }

    /** Today's market day. */
    public static long today(Exchange exchange) {
        return dayOf(exchange.market().currentStep());
    }

    /** Today's edition. It's the same whenever today it's printed, since it reads only yesterday and today's dates. */
    public static Edition print(Exchange exchange) {
        Market market = exchange.market();
        long today = today(exchange);
        long yesterday = today - 1;
        List<News> told = market.news();

        List<News> headlines = new ArrayList<>();
        List<News> ministry = new ArrayList<>();
        boolean weekEnded = false;
        for (News news : told) {
            if (dayOf(news.step()) != yesterday) {
                continue;
            }
            weekEnded |= news.id().equals("dividends");
            (isMinistry(news.id()) ? ministry : headlines).add(news);
        }
        // A story opened and answered yesterday is printed once, as its ending under its opening, as the News app shows it.
        headlines = answered(market, headlines);
        // Newest first among headlines of the same size, then the largest first. The same story twice in a day is printed once.
        headlines = distinct(headlines.reversed()).stream().sorted(Comparator.comparingDouble((News news) -> -size(market, news)))
                .limit(MAX_HEADLINES).toList();
        ministry = distinct(ministry);

        List<Filing> reports = market.reports().stream().filter(report -> dayOf(report.step()) == yesterday)
                .map(report -> new Filing(report.ticker(), name(market, report.ticker()), report.result(), report.line())).toList();
        java.util.Map<String, Filing> dueByTicker = new java.util.TreeMap<>();
        for (Market.Stock stock : market.stocks()) {
            if (!stock.company().player() && stock.nextReport() >= 0 && dayOf(stock.nextReport()) <= today) {
                String ticker = stock.company().ticker();
                dueByTicker.putIfAbsent(ticker, new Filing(ticker, stock.company().name(), 0, -1));
            }
        }
        market.reports().stream().filter(report -> dayOf(report.step()) == today)
                .filter(report -> {
                    Market.Stock stock = market.stock(report.ticker());
                    return stock == null || !stock.company().player();
                })
                .forEach(report -> dueByTicker.putIfAbsent(report.ticker(), new Filing(report.ticker(), name(market, report.ticker()), 0, -1)));
        List<Filing> due = List.copyOf(dueByTicker.values());

        Optional<News> mood = told.reversed().stream().filter(news -> news.id().startsWith(REGIME_PREFIX) && dayOf(news.step()) < today).findFirst();
        Optional<Exchange.Winner> winner = weekEnded ? Optional.ofNullable(exchange.weekWinner()) : Optional.empty();
        // Five steps round eight, so the advertisements come in a shuffled order and each runs once in eight days.
        int advert = (int) Math.floorMod(today * 5, ADVERTS);

        // Stories, read only from the headlines the News app kept, as of the end of yesterday so the paper is the same all day.
        List<String> developing = new ArrayList<>();
        List<Reply> replies = new ArrayList<>();
        for (News news : headlines) {
            String story = market.storyOf(news);
            if (story.isEmpty()) {
                continue;
            }
            if (story.equals(news.id())) {
                boolean ended = told.stream().anyMatch(later -> later.step() > news.step() && dayOf(later.step()) < today
                        && !later.id().equals(story) && market.storyOf(later).equals(story));
                if (!ended) {
                    developing.add(news.id());
                }
            } else {
                told.reversed().stream().filter(earlier -> earlier.id().equals(story) && earlier.step() <= news.step()).findFirst()
                        .ifPresent(opening -> replies.add(new Reply(news.id(), opening)));
            }
        }
        return new Edition(today, headlines, ministry, reports, due, mood, winner, advert, developing, replies);
    }

    /**
     * These headlines, oldest first, without the opening of any story whose ending comes later among them: the ending carries its opening
     * above it.
     */
    static List<News> answered(Market market, List<News> headlines) {
        List<News> kept = new ArrayList<>();
        for (int i = 0; i < headlines.size(); i++) {
            News news = headlines.get(i);
            String story = market.storyOf(news);
            boolean answered = story.equals(news.id()) && headlines.subList(i + 1, headlines.size()).stream()
                    .anyMatch(later -> !later.id().equals(story) && market.storyOf(later).equals(story));
            if (!answered) {
                kept.add(news);
            }
        }
        return kept;
    }

    /** The headlines with one of each story, by its ID and arguments, in the order given. */
    public static List<News> distinct(List<News> headlines) {
        List<News> once = new ArrayList<>();
        for (News news : headlines) {
            if (once.stream().noneMatch(kept -> kept.id().equals(news.id()) && kept.args().equals(news.args()))) {
                once.add(news);
            }
        }
        return once;
    }

    public static boolean isMinistry(String id) {
        return MINISTRY_PREFIXES.stream().anyMatch(id::startsWith);
    }

    /** How big a headline's news is: its event's size in its data file, the most for a bull or bear market, and nothing for the rest. */
    private static double size(Market market, News news) {
        if (news.id().startsWith(REGIME_PREFIX)) {
            return REGIME_SIZE;
        }
        MarketEvent event = market.event(news.id());
        return event == null ? 0 : Math.abs(event.magnitude());
    }

    private static String name(Market market, String ticker) {
        Market.Stock stock = market.stock(ticker);
        return stock == null ? ticker : stock.company().name();
    }

    /** Whether there's anything in it, for a paper printed before the market had news. */
    public boolean empty() {
        // Developing marks and replies belong to headlines, so they're empty with them.
        return headlines.isEmpty() && ministry.isEmpty() && reports.isEmpty() && due.isEmpty() && mood.isEmpty() && winner.isEmpty();
    }
}
