package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Stories: news in two parts, an opening and, a few days later, an ending drawn only when it's due. */
class StoryTest {
    private static final Company GOLD = new Company("GOLD", "Gold Rush Ltd", 2000, 0.01, 0, 16, 0, List.of(), true);

    private static Market market(long seed, List<Story> stories, List<Company> companies) {
        Market market = new Market(seed);
        market.syncEvents(TestCompanies.EVENTS);
        market.syncStories(stories, true);
        market.sync(companies, true);
        return market;
    }

    private static List<Company> withGold() {
        List<Company> companies = new ArrayList<>(TestCompanies.ALL);
        companies.add(GOLD);
        return companies;
    }

    private static Optional<Story> parse(String id, String json) {
        return Story.codec(id).parse(JsonOps.INSTANCE, JsonParser.parseString(json)).result();
    }

    private static JsonObject lang() {
        return JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(
                StoryTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))).getAsJsonObject();
    }

    private static boolean isOpen(Exchange exchange, String story) {
        return exchange.market().openStories().stream().anyMatch(open -> open.story().equals(story));
    }

    /** Steps an exchange until its market reaches this step, the market open or not. */
    private static void stepTo(Exchange exchange, long step, boolean open, List<News> heard) {
        while (exchange.market().currentStep() < step) {
            heard.addAll(exchange.step(open));
        }
    }

    @Test
    void anOpenStorySavesAndLoadsAndNothingAboutItsEndingIsSaved() {
        Exchange exchange = TestCompanies.exchange(5);
        News opening = exchange.market().startStory("brew_inspection");
        assertNotNull(opening);
        assertEquals("story_brew_inspection", opening.id());
        Market.OpenStory open = exchange.market().openStories().getFirst();
        assertTrue(open.due() - open.opened() >= 2 * Market.STEPS_PER_DAY && open.due() - open.opened() <= 4 * Market.STEPS_PER_DAY,
                "due within the story's days: " + open);

        JsonObject json = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        JsonObject saved = json.getAsJsonObject("market").getAsJsonArray("stories").get(0).getAsJsonObject();
        assertEquals(Set.of("story", "opened", "due"), saved.keySet(), "only when it opened and when it's due, never how it ends");

        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertEquals(exchange.market().openStories(), loaded.market().openStories());
        assertTrue(loaded.market().developing(opening), "the loaded opening is still developing");

        // Both reach the same ending on the same hour: it comes from the market's seeded stream, not from anything saved.
        List<News> heard = new ArrayList<>();
        List<News> heardLoaded = new ArrayList<>();
        stepTo(exchange, open.due() + Market.STEPS_PER_DAY, true, heard);
        stepTo(loaded, open.due() + Market.STEPS_PER_DAY, true, heardLoaded);
        List<News> endings = heard.stream().filter(news -> news.id().startsWith("story_brew_inspection_")).toList();
        assertEquals(1, endings.size(), "one ending: " + heard);
        assertEquals(endings, heardLoaded.stream().filter(news -> news.id().startsWith("story_brew_inspection_")).toList());
        assertFalse(isOpen(exchange, "brew_inspection"));
        assertFalse(exchange.market().developing(opening), "an ended story isn't developing");

        // A world from before stories loads with none open.
        json.getAsJsonObject("market").remove("stories");
        Exchange old = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
        assertTrue(old.market().openStories().isEmpty());
    }

    @Test
    void anEndingWaitsForTheOpen() {
        Exchange exchange = TestCompanies.exchange(8);
        exchange.market().startStory("wool_futures");
        Market.OpenStory open = exchange.market().openStories().getFirst();
        List<News> heard = new ArrayList<>();
        stepTo(exchange, open.due() + 12, false, heard);
        assertTrue(heard.stream().noneMatch(news -> news.id().startsWith("story_wool_futures_")), "no verdict while the market is shut");
        assertTrue(isOpen(exchange, "wool_futures"), "still open");
        heard.addAll(exchange.step(true));
        assertTrue(heard.stream().anyMatch(news -> news.id().startsWith("story_wool_futures_")), "the verdict comes at the open");
        assertFalse(isOpen(exchange, "wool_futures"));
    }

    @Test
    void delistingACompanyDropsItsStoryWithoutAHeadline() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.market().startStory("wool_futures");
        exchange.market().startStory("market_vault");
        List<Company> withoutWool = TestCompanies.ALL.stream().filter(company -> !company.ticker().equals("WOOL")).toList();
        exchange.syncCompanies(withoutWool, false);
        assertEquals(2, exchange.market().openStories().size(), "a load with a bad file delists nothing, so the story waits");
        exchange.syncCompanies(withoutWool, true);
        assertEquals(List.of("market_vault"), exchange.market().openStories().stream().map(Market.OpenStory::story).toList());
        List<News> heard = new ArrayList<>();
        stepTo(exchange, exchange.market().currentStep() + 6 * Market.STEPS_PER_DAY, true, heard);
        assertTrue(heard.stream().noneMatch(news -> news.id().startsWith("story_wool_futures")), "no ending for a company that's gone");

        // A story file taken out by a complete load goes the same way, and one missing from an incomplete load waits.
        exchange.market().endStory("bake_delivery", null);
        assertNotNull(exchange.market().startStory("bake_delivery"));
        exchange.syncStories(TestCompanies.STORIES.stream().filter(story -> !story.id().equals("bake_delivery")).toList(), false);
        assertTrue(isOpen(exchange, "bake_delivery"));
        exchange.syncStories(TestCompanies.STORIES.stream().filter(story -> !story.id().equals("bake_delivery")).toList(), true);
        assertFalse(isOpen(exchange, "bake_delivery"));
    }

    @Test
    void aCompanyHasOneStoryOpenAtATime() {
        Story rival = new Story("crop_locusts", "CROP", -0.05, 2, 3, List.of(new Story.Ending("gone", 1, 0.1), new Story.Ending("stayed", 1, -0.1)));
        List<Story> stories = new ArrayList<>(TestCompanies.STORIES);
        stories.add(rival);
        Market market = market(4, stories, TestCompanies.ALL);
        assertTrue(market.possibleEvents().stream().anyMatch(event -> event.id().equals("story_crop_locusts")));
        assertNotNull(market.startStory("crop_drought"));
        assertNull(market.startStory("crop_drought"), "the same story twice");
        assertNull(market.startStory("crop_locusts"), "another story about the same company");
        assertTrue(market.possibleEvents().stream().noneMatch(event -> event.id().startsWith(Story.PREFIX + "crop_")),
                "neither can be drawn while one is open");
        assertTrue(market.possibleEvents().stream().anyMatch(event -> event.id().equals("crop_blight")), "its events still can");
        assertNotNull(market.endStory("crop_drought", "rain"));
        assertNull(market.endStory("crop_drought", "rain"), "it has ended");
        assertTrue(market.possibleEvents().stream().anyMatch(event -> event.id().equals("story_crop_locusts")), "and the other may open");
    }

    @Test
    void atMostThreeStoriesAreOpenAtOnce() {
        int most = 0;
        int opened = 0;
        for (long seed = 1; seed <= 6; seed++) {
            Exchange exchange = TestCompanies.exchange(seed);
            for (int hour = 0; hour < 120 * Market.STEPS_PER_DAY; hour++) {
                for (News news : exchange.step(hour % Market.STEPS_PER_DAY < 12)) {
                    opened += exchange.market().developing(news) ? 1 : 0;
                }
                int open = exchange.market().openStories().size();
                most = Math.max(most, open);
                assertTrue(open <= Market.MAX_OPEN_STORIES, "at most three cliffhangers: " + open);
                if (open == Market.MAX_OPEN_STORIES) {
                    assertTrue(exchange.market().possibleEvents().stream().noneMatch(event -> event.id().startsWith(Story.PREFIX)),
                            "no story can be drawn while three are open");
                }
                Set<String> tickers = new HashSet<>();
                for (Market.OpenStory story : exchange.market().openStories()) {
                    String ticker = exchange.market().story(story.story()).ticker();
                    assertTrue(ticker == null || tickers.add(ticker), "one story a company");
                }
            }
        }
        assertEquals(Market.MAX_OPEN_STORIES, most, "the test reached the most open at once");
        assertTrue(opened > 100, "stories opened on their own: " + opened);
    }

    /** A story that only ever hurts, opening and ending, mustn't sink its company: each hour takes back what it adds on average. */
    @Test
    void lopsidedStoriesBuildInNoDirection() {
        Story bust = new Story("gold_inquiry", "GOLD", -0.2, 2, 3,
                List.of(new Story.Ending("fined", 2, -0.3), new Story.Ending("jailed", 1, -0.5, null, List.of(new MarketEvent.Link("IRON", -1)))));
        double gold = 0;
        double iron = 0;
        int stories = 0;
        int worlds = 24;
        for (int world = 0; world < worlds; world++) {
            Exchange exchange = new Exchange(100 + world);
            exchange.syncEvents(TestCompanies.EVENTS);
            exchange.syncStories(List.of(bust), true);
            exchange.syncCompanies(withGold(), true);
            double goldStart = exchange.market().stock("GOLD").logFair;
            double ironStart = exchange.market().stock("IRON").logFair;
            for (int i = 0; i < Market.STEPS_PER_DAY * 400; i++) {
                for (News news : exchange.step(i % Market.STEPS_PER_DAY < 12)) {
                    stories += news.id().equals("story_gold_inquiry") ? 1 : 0;
                }
            }
            gold += exchange.market().stock("GOLD").logFair - goldStart;
            iron += exchange.market().stock("IRON").logFair - ironStart;
        }
        assertTrue(stories > worlds * 10, "the story was told: " + stories);
        // Without the correction GOLD falls by about 0.57 a story, some 20 stories a world.
        assertEquals(0, gold / worlds, 1.0, "GOLD");
        assertEquals(0, iron / worlds, 1.0, "IRON, which gains when GOLD's boss is jailed");
    }

    @Test
    void anEndingIsDrawnByWeightAndMovesItsCompanyLikeAnEvent() {
        Map<String, Integer> endings = new HashMap<>();
        for (long seed = 1; seed <= 300; seed++) {
            Exchange exchange = TestCompanies.exchange(seed);
            Market market = exchange.market();
            Market.Stock brew = market.stock("BREW");
            double fair = brew.logFair;
            double price = brew.logPrice;
            market.startStory("brew_inspection");
            assertEquals(fair - 0.02, brew.logFair, 1e-9, "the opening moves fair value at once");
            assertEquals(price - 0.02 * Market.IMMEDIATE_SHARE, brew.logPrice, 1e-9, "and the price part of the way");
            long due = market.openStories().getFirst().due();
            List<News> heard = new ArrayList<>();
            stepTo(exchange, due + Market.STEPS_PER_DAY, true, heard);
            heard.stream().filter(news -> news.id().startsWith("story_brew_inspection_")).forEach(news -> endings.merge(news.id(), 1, Integer::sum));
        }
        assertEquals(300, endings.values().stream().mapToInt(Integer::intValue).sum());
        int cleared = endings.getOrDefault("story_brew_inspection_cleared", 0);
        assertTrue(cleared > 170 && cleared < 230, "two in three cleared: " + endings);

        Market market = TestCompanies.market(2);
        Market.Stock crop = market.stock("CROP");
        Market.Stock bake = market.stock("BAKE");
        market.startStory("crop_drought");
        double cropFair = crop.logFair;
        double cropPrice = crop.logPrice;
        double bakeFair = bake.logFair;
        double bakePrice = bake.logPrice;
        News ending = market.endStory("crop_drought", "drought");
        assertEquals("story_crop_drought_drought", ending.id());
        assertEquals(-1, ending.direction());
        assertEquals(cropFair - 0.15, crop.logFair, 1e-9);
        assertEquals(cropPrice - 0.15 * Market.IMMEDIATE_SHARE, crop.logPrice, 1e-9);
        assertEquals(bakeFair - 0.075, bake.logFair, 1e-9, "the knock-on moves fair value");
        assertEquals(bakePrice - 0.075 * Market.KNOCK_ON_IMMEDIATE_SHARE, bake.logPrice, 1e-9, "and only that");
        assertNull(market.endStory("crop_drought", null), "it has ended");
        assertNotNull(market.startStory("crop_drought"));
        assertNull(market.endStory("crop_drought", "hail"), "no such ending");
    }

    @Test
    void storyHeadlinesAreTaggedAndReadLikeEvents() {
        Exchange exchange = TestCompanies.exchange(6);
        Market market = exchange.market();
        News opening = market.startStory("rail_merger");
        News ending = market.endStory("rail_merger", "done");
        assertEquals("RAIL", market.tickerOf(opening));
        assertEquals("RAIL", market.tickerOf(ending), "the tag is the company named, not the one it touches");
        assertEquals("story_rail_merger", market.storyOf(opening));
        assertEquals("story_rail_merger", market.storyOf(ending));
        assertEquals("", market.storyOf(new News(0, "crop_blight", -1)));
        assertNull(market.trigger("story_rail_merger"), "a story isn't an event an operator can trigger");
        assertTrue(market.events().stream().noneMatch(event -> event.id().startsWith(Story.PREFIX)));
    }

    @Test
    void playerCompaniesNeverGetStories() {
        Exchange exchange = TestCompanies.exchange(9);
        UUID owner = new UUID(9, 9);
        exchange.deposit(owner, 5_000);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, owner, "quarry", "Plot Twist Ltd"));
        TestCompanies.calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, TestCompanies.goPublic(exchange, owner, "PLOT", 0));
        Story plot = new Story("plot_twist", "PLOT", 0.1, 2, 3, List.of(new Story.Ending("a", 1, 0.1), new Story.Ending("b", 1, -0.1)));
        List<Story> stories = new ArrayList<>(TestCompanies.STORIES);
        stories.add(plot);
        exchange.syncStories(stories, true);
        assertNull(exchange.market().startStory("plot_twist"));
        assertTrue(exchange.market().possibleEvents().stream().noneMatch(event -> event.id().equals("story_plot_twist")));
    }

    @Test
    void aBadStoryFileIsRefused() {
        String endings = "\"endings\": [{\"id\": \"cleared\", \"weight\": 2, \"magnitude\": 0.1}, {\"id\": \"charged\", \"magnitude\": -0.2}]";
        Story good = parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": -0.05, \"days\": [2, 5], " + endings + "}").orElseThrow();
        assertEquals(2, good.minDays());
        assertEquals(5, good.maxDays());
        assertEquals(1, good.endings().get(1).weight(), 0, "weight is 1 by default");
        assertTrue(good.enabled());
        assertTrue(parse("market_audit", "{\"opening\": -0.02, \"days\": [2, 3], " + endings + "}").isPresent(), "about everyone");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"days\": [2, 5], " + endings + "}").isPresent(), "no opening");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0, \"days\": [5, 2], " + endings + "}").isPresent(), "days backwards");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0, \"days\": [0, 2], " + endings + "}").isPresent(), "no days");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0, \"days\": [3], " + endings + "}").isPresent(), "one number");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0, \"days\": [2, 30], " + endings + "}").isPresent(), "too long");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0, \"days\": [2, 3], \"endings\": [{\"id\": \"a\", \"magnitude\": 0.1}]}")
                .isPresent(), "one ending is no question");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0.7, \"days\": [2, 3], " + endings + "}").isPresent(), "a large opening");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0, \"days\": [2, 3], \"endings\": [{\"id\": \"a\", \"magnitude\": 0.7}, "
                + "{\"id\": \"b\", \"magnitude\": -0.1}]}").isPresent(), "a large ending");
        // Each part within bounds, but on average the story is a fortune.
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0.4, \"days\": [2, 3], \"endings\": [{\"id\": \"a\", \"magnitude\": 0.5}, "
                + "{\"id\": \"b\", \"magnitude\": 0.3}]}").isPresent(), "an expected total past the largest event");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0, \"days\": [2, 3], \"endings\": [{\"id\": \"a\", \"magnitude\": 0.1}, "
                + "{\"id\": \"a\", \"magnitude\": -0.1}]}").isPresent(), "two endings of one name");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0, \"days\": [2, 3], \"endings\": [{\"id\": \"a\", \"weight\": 0, \"magnitude\": 0.1}, "
                + "{\"id\": \"b\", \"magnitude\": -0.1}]}").isPresent(), "an ending that can't happen");
        assertFalse(parse("Brew-Audit", "{\"ticker\": \"BREW\", \"opening\": 0, \"days\": [2, 3], " + endings + "}").isPresent(), "a bad name");
        assertFalse(parse("market_audit", "{\"opening\": 0, \"days\": [2, 3], \"endings\": [{\"id\": \"a\", \"magnitude\": 0.1, "
                + "\"also\": [{\"ticker\": \"BAKE\", \"share\": 0.5}]}, {\"id\": \"b\", \"magnitude\": -0.1}]}").isPresent(), "a knock-on of everyone");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": 0, \"days\": [2, 3], \"endings\": [{\"id\": \"a\", \"magnitude\": 0.1, "
                + "\"also\": [{\"ticker\": \"BREW\", \"share\": 0.5}]}, {\"id\": \"b\", \"magnitude\": -0.1}]}").isPresent(), "a knock-on of itself");
        assertFalse(parse("brew_audit", "{\"ticker\": \"BREW\", \"opening\": -0.05, \"days\": [2, 5], \"enabled\": false, " + endings + "}")
                .orElseThrow().enabled());
        assertFalse(MarketEvent.codec("story_brew").parse(JsonOps.INSTANCE, JsonParser.parseString("{\"magnitude\": 0.1}")).result().isPresent(),
                "an event can't be named like a story's headline");
    }

    /**
     * The shipped stories: one per company and two about everyone, each a few game days long, each with a
     * lang line for its opening and every ending that names its company, and each a real bet: near zero on average with plenty either
     * way.
     */
    @Test
    void theShippedStoriesAreOnePerCompanyFairAndTold() {
        JsonObject lang = lang();
        Map<String, Integer> perTicker = new HashMap<>();
        Set<String> tickers = new HashSet<>(TestCompanies.ALL.stream().map(Company::ticker).toList());
        for (Story story : TestCompanies.STORIES) {
            perTicker.merge(String.valueOf(story.ticker()), 1, Integer::sum);
            assertTrue(story.ticker() == null || tickers.contains(story.ticker()), story.id());
            assertTrue(story.minDays() >= 2 && story.maxDays() <= 5, story.id() + " runs 2 to 5 game days");
            assertTrue(Math.abs(story.expectedTotal()) <= 0.1, story.id() + " should be near zero on average: " + story.expectedTotal());
            double best = story.endings().stream().mapToDouble(Story.Ending::magnitude).max().orElseThrow();
            double worst = story.endings().stream().mapToDouble(Story.Ending::magnitude).min().orElseThrow();
            assertTrue(best > 0 && worst < 0 && best - worst >= 0.14, story.id() + " should be a real bet either way");
            assertTrue(story.opening() != 0, story.id() + "'s opening should lean, so the words give a feel for which way");
            String own = story.ticker() == null ? null
                    : lang.get("emeraldstreet.company." + story.ticker().toLowerCase(Locale.ROOT)).getAsString().split(" ")[0];
            for (String id : story.headlineIds()) {
                assertTrue(lang.has("emeraldstreet.news." + id), "a lang line for " + id);
                String text = lang.get("emeraldstreet.news." + id).getAsString();
                assertTrue(own == null || text.contains(own), id + " should name " + own);
                assertFalse(text.matches("(?s).*\\d.*"), id + " shows no figure");
            }
            for (Story.Ending ending : story.endings()) {
                for (MarketEvent.Link link : ending.also()) {
                    assertTrue(tickers.contains(link.ticker()), story.id() + " links to " + link.ticker());
                }
            }
        }
        for (String ticker : tickers) {
            assertEquals(1, perTicker.getOrDefault(ticker, 0), ticker + " has one story");
        }
        assertEquals(2, perTicker.getOrDefault("null", 0), "two stories about the whole market");
    }
}
