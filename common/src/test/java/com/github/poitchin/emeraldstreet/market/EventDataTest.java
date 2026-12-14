package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** News events are data files, so a datapack company can have news of its own. */
class EventDataTest {
    private static final Company GOLD = new Company("GOLD", "Gold Rush Ltd", 2000, 0.01, 0, 16, 0, List.of(), true);
    private static final MarketEvent GOLD_RUSH = new MarketEvent("gold_rush", "GOLD", 0.3, "Gold found in a hole", true);
    private static final MarketEvent GOLD_BUST = new MarketEvent("gold_bust", "GOLD", -0.5);
    private static final MarketEvent NOBODY = new MarketEvent("nobody_news", "NOBODY", 0.3);

    private static Market market(long seed, List<MarketEvent> events, List<Company> companies) {
        Market market = new Market(seed);
        market.syncEvents(events);
        market.sync(companies, true);
        return market;
    }

    private static List<MarketEvent> plus(MarketEvent... extra) {
        List<MarketEvent> events = new ArrayList<>(TestCompanies.EVENTS);
        events.addAll(List.of(extra));
        return events;
    }

    private static List<Company> withGold() {
        List<Company> companies = new ArrayList<>(TestCompanies.ALL);
        companies.add(GOLD);
        return companies;
    }

    @Test
    void aDatapackCompanyGetsItsOwnNewsAndAnUnlistedCompanysNewsIsSkipped() {
        Market market = market(3, plus(GOLD_RUSH, GOLD_BUST, NOBODY), withGold());
        Set<String> seen = new HashSet<>();
        List<String> rushArgs = new ArrayList<>();
        for (int i = 0; i < Market.STEPS_PER_DAY * 400; i++) {
            for (News news : market.step()) {
                seen.add(news.id());
                if (news.id().equals("gold_rush")) {
                    rushArgs = news.args();
                }
            }
        }
        assertTrue(seen.containsAll(List.of("gold_rush", "gold_bust")), seen.toString());
        assertFalse(seen.contains("nobody_news"), "NOBODY isn't listed");
        assertEquals(List.of("Gold found in a hole"), rushArgs, "its headline goes to clients with it");
        assertNull(market.trigger("nobody_news"), "an operator can't make it happen either");
        assertNotNull(market.trigger("gold_bust"));
        assertTrue(market.tickerTaken("NOBODY"), "a player company can't take a ticker some event names");
    }

    /** Which event happens is drawn from a list, which must not depend on the order a server happened to read the files in. */
    @Test
    void theOrderTheFilesAreReadInChangesNoPrice() {
        List<MarketEvent> shuffled = plus(GOLD_RUSH, GOLD_BUST, NOBODY);
        Collections.shuffle(shuffled, new Random(7));
        Market one = market(11, plus(GOLD_RUSH, GOLD_BUST, NOBODY), withGold());
        Market other = market(11, shuffled, withGold());
        for (int i = 0; i < Market.STEPS_PER_DAY * 200; i++) {
            assertEquals(one.step(), other.step());
        }
        for (Market.Stock stock : one.stocks()) {
            assertEquals(stock.logPrice, other.stock(stock.company().ticker()).logPrice, 0);
        }
    }

    /**
     * Events are drawn by company in listing order, then those about everyone, each largest first, as {@link TestCompanies#EVENTS} has
     * them. A story that could open is one more entry, after its company's events.
     */
    @Test
    void theShippedEventsAreDrawnInListingOrder() {
        List<MarketEvent> possible = TestCompanies.market(1).possibleEvents();
        assertEquals(TestCompanies.EVENTS, possible.stream().filter(event -> !event.id().startsWith(Story.PREFIX) && !event.template()).toList());
        assertEquals(List.of("crop_bumper", "crop_blight", "story_crop_drought", "bake_cake", "bake_burnt", "story_bake_delivery"),
                possible.stream().map(MarketEvent::id).limit(6).toList());
        assertEquals(List.of("story_market_pillagers", "story_market_vault"), possible.subList(possible.size() - 2, possible.size()).stream()
                .map(MarketEvent::id).toList(), "the stories about everyone come last");
    }

    /** Each event has its own chance an hour, so listing a company doesn't thin out anyone else's news. */
    @Test
    void eachEventKeepsItsChanceWhateverElseIsListed() {
        // One in 620 hours each (Market.HOURS_PER_EVENT): fifteen events give a headline about every 41 hours.
        assertEquals(15 / 620.0, Market.eventChance(15), 0);
        assertEquals(2 * Market.eventChance(15), Market.eventChance(30), 1e-15);
        assertEquals(1, Market.eventChance(10_000), 0);
    }

    /** An event that only ever hurts must not sink its company: each hour takes back what the loaded events add on average. */
    @Test
    void lopsidedNewsFromADatapackBuildsInNoDirection() {
        double total = 0;
        int worlds = 24;
        for (int world = 0; world < worlds; world++) {
            Market market = market(100 + world, plus(GOLD_BUST), withGold());
            double start = market.stock("GOLD").logFair;
            for (int i = 0; i < Market.STEPS_PER_DAY * 400; i++) {
                market.step();
            }
            total += market.stock("GOLD").logFair - start;
        }
        // Without the correction this is about -8: some 20 busts of 0.5, four in five real.
        assertEquals(0, total / worlds, 1.0);
    }

    /**
     * {@link Market#expectedDrift} keeps long-run log fair value flat even for lopsided datapacks, but the shipped vanilla events,
     * knock-ons and stories should stay near zero on their own so quiet hours don't drift strongly up (or invert bear markets).
     */
    @Test
    void shippedEventsAndStoriesStayNearZeroDrift() {
        assertNearZeroDrift(TestCompanies.market(1), TestCompanies.ALL);
    }

    private static void assertNearZeroDrift(Market market, List<Company> companies) {
        List<MarketEvent> possible = market.possibleEvents();
        double maxCompensatorPerWeek = 0.025;
        for (Company company : companies) {
            double driftPerHour = market.expectedDrift(company, possible);
            double weeklyCompensator = -driftPerHour * Market.REPORT_INTERVAL;
            assertTrue(Math.abs(weeklyCompensator) < maxCompensatorPerWeek,
                    company.ticker() + " relies too heavily on expectedDrift: " + String.format("%.2f%%/wk", weeklyCompensator * 100));
            double bearQuietPerHour = Market.Regime.BEAR.drift * company.beta() - driftPerHour;
            assertTrue(bearQuietPerHour < 0,
                    company.ticker() + " drifts up during quiet bear-market hours: " + String.format("%.2f%%/wk", bearQuietPerHour * Market.REPORT_INTERVAL * 100));
        }
    }

    /** Every shipped event has three wordings, so the same news reads fresh the third time it comes round. */
    @Test
    void theShippedEventsHaveThreeWordings() {
        for (MarketEvent event : TestCompanies.EVENTS) {
            assertEquals(3, event.wordings(), event.id());
        }
    }

    /**
     * Which wording a headline is published in is words only: the same world draws the same events and the same prices with one wording
     * or three, and the wording is drawn from a stream of its own.
     */
    @Test
    void aWordingNeverMovesAPrice() {
        List<MarketEvent> plain = TestCompanies.EVENTS.stream().map(event -> new MarketEvent(event.id(), event.ticker(), event.magnitude(),
                event.headline(), event.enabled(), event.also(), 1)).toList();
        Map<Integer, Integer> used = new HashMap<>();
        for (long seed = 1; seed <= 4; seed++) {
            Market worded = market(seed, TestCompanies.EVENTS, TestCompanies.ALL);
            Market one = market(seed, plain, TestCompanies.ALL);
            for (int i = 0; i < Market.STEPS_PER_DAY * 120; i++) {
                List<News> a = worded.step();
                List<News> b = one.step();
                assertEquals(b.stream().map(News::id).toList(), a.stream().map(News::id).toList());
                a.forEach(news -> used.merge(news.wording(), 1, Integer::sum));
                assertTrue(b.stream().allMatch(news -> news.wording() == 0), "one wording is always the first");
            }
            for (Market.Stock stock : worded.stocks()) {
                assertEquals(one.stock(stock.company().ticker()).logPrice, stock.logPrice, 0, stock.company().ticker());
            }
        }
        assertEquals(java.util.Set.of(0, 1, 2), used.keySet(), "every wording is used: " + used);
    }

    @Test
    void aBadEventFileIsRefused() {
        assertTrue(parse("crop_hail", "{\"ticker\": \"CROP\", \"magnitude\": -0.2}").isPresent());
        assertTrue(parse("market_hail", "{\"magnitude\": -0.05, \"headline\": \"Hail\"}").isPresent());
        assertFalse(parse("crop_hail", "{\"ticker\": \"CROP\"}").isPresent(), "no magnitude");
        assertFalse(parse("crop_hail", "{\"ticker\": \"crop\", \"magnitude\": 0.2}").isPresent(), "a ticker in lowercase");
        assertFalse(parse("crop_hail", "{\"ticker\": \"CROP\", \"magnitude\": 0.9}").isPresent(), "too large");
        assertFalse(parse("crop_hail", "{\"ticker\": \"CROP\", \"magnitude\": \"NaN\"}").isPresent(), "not a number");
        assertFalse(parse("regime_bull", "{\"magnitude\": 0.2}").isPresent(), "named like another kind of headline");
        assertFalse(parse("minister_easing_0", "{\"magnitude\": 0.2}").isPresent(), "named like a minister headline");
        assertFalse(parse("Crop-Hail", "{\"magnitude\": 0.2}").isPresent(), "a name that isn't a lang key");
        assertFalse(parse("crop_hail", "{\"magnitude\": 0.2, \"headline\": \" \"}").isPresent(), "an empty headline");
        assertTrue(parse("crop_hail", "{\"magnitude\": 0.2, \"headline\": \"" + "a".repeat(MarketEvent.MAX_HEADLINE_LENGTH) + "\"}").isPresent(),
                "a headline at the wire limit");
        assertFalse(parse("crop_hail", "{\"magnitude\": 0.2, \"headline\": \"" + "a".repeat(MarketEvent.MAX_HEADLINE_LENGTH + 1) + "\"}").isPresent(),
                "a headline past the wire limit");
        assertFalse(parse("crop_hail", "{\"ticker\": \"CROP\", \"magnitude\": -0.2, \"enabled\": false}").orElseThrow().enabled());
        assertEquals(1, parse("crop_hail", "{\"magnitude\": 0.2}").orElseThrow().wordings(), "one wording by default");
        assertEquals(3, parse("crop_hail", "{\"magnitude\": 0.2, \"wordings\": 3}").orElseThrow().wordings());
        assertFalse(parse("crop_hail", "{\"magnitude\": 0.2, \"wordings\": 0}").isPresent(), "no wording");
        assertFalse(parse("crop_hail", "{\"magnitude\": 0.2, \"wordings\": 9}").isPresent(), "too many wordings");
    }

    /**
     * A knock-on moves the company it names by its share of the event in fair value, and its price only by
     * {@link Market#KNOCK_ON_IMMEDIATE_SHARE}, since the market reads only the company named. No other company moves.
     */
    @Test
    void aKnockOnMovesItsCompanyByItsShareAndNobodyElse() {
        MarketEvent rush = new MarketEvent("gold_rush", "GOLD", 0.3, null, true,
                List.of(new MarketEvent.Link("IRON", -0.5), new MarketEvent.Link("NOBODY", 1)));
        Market market = market(3, plus(rush), withGold());
        Map<String, double[]> before = new HashMap<>();
        for (Market.Stock stock : market.stocks()) {
            before.put(stock.company().ticker(), new double[] {stock.logFair, stock.logPrice});
        }
        assertNotNull(market.trigger("gold_rush"), "a link to a company that isn't listed is harmless");
        for (Market.Stock stock : market.stocks()) {
            String ticker = stock.company().ticker();
            double expected = ticker.equals("GOLD") ? 0.3 : ticker.equals("IRON") ? -0.15 : 0;
            assertEquals(expected, stock.logFair - before.get(ticker)[0], 1e-12, ticker + "'s fair value");
            double share = ticker.equals("GOLD") ? Market.IMMEDIATE_SHARE : Market.KNOCK_ON_IMMEDIATE_SHARE;
            assertEquals(expected * share, stock.logPrice - before.get(ticker)[1], 1e-12, ticker + "'s price");
        }
        assertEquals("GOLD", market.tickerOf(new News(0, "gold_rush", 1)), "the Terminal tags only the company the headline names");
    }

    /** Good news for someone else that is always bad for this company mustn't sink it: each hour takes back the links too. */
    @Test
    void lopsidedKnockOnsBuildInNoDirection() {
        MarketEvent rot = new MarketEvent("crop_rot", "CROP", 0.2, null, true, List.of(new MarketEvent.Link("GOLD", -1)));
        double total = 0;
        int worlds = 24;
        for (int world = 0; world < worlds; world++) {
            Market market = market(100 + world, plus(rot), withGold());
            double start = market.stock("GOLD").logFair;
            for (int i = 0; i < Market.STEPS_PER_DAY * 400; i++) {
                market.step();
            }
            total += market.stock("GOLD").logFair - start;
        }
        // Without the correction this is about -3: some 20 knock-ons of 0.2, four in five real.
        assertEquals(0, total / worlds, 1.0);
    }

    @Test
    void aBadKnockOnIsRefused() {
        String crop = "{\"ticker\": \"CROP\", \"magnitude\": -0.2, \"also\": ";
        assertEquals(List.of(new MarketEvent.Link("BAKE", 0.5)),
                parse("crop_hail", crop + "[{\"ticker\": \"BAKE\", \"share\": 0.5}]}").orElseThrow().also());
        assertEquals(List.of(), parse("crop_hail", "{\"ticker\": \"CROP\", \"magnitude\": -0.2}").orElseThrow().also(), "none by default");
        assertFalse(parse("market_hail", "{\"magnitude\": -0.05, \"also\": [{\"ticker\": \"BAKE\", \"share\": 0.5}]}").isPresent(),
                "on an event about everyone");
        assertFalse(parse("crop_hail", crop + "[{\"ticker\": \"CROP\", \"share\": 0.5}]}").isPresent(), "its own company");
        assertFalse(parse("crop_hail", crop + "[{\"ticker\": \"bake\", \"share\": 0.5}]}").isPresent(), "a ticker in lowercase");
        assertFalse(parse("crop_hail", crop + "[{\"ticker\": \"BAKE\", \"share\": 1.5}]}").isPresent(), "more than the event itself");
        assertFalse(parse("crop_hail", crop + "[{\"ticker\": \"BAKE\", \"share\": 0}]}").isPresent(), "a share of nothing");
        assertFalse(parse("crop_hail", crop + "[{\"ticker\": \"BAKE\", \"share\": \"NaN\"}]}").isPresent(), "not a number");
        assertFalse(parse("crop_hail", crop + "[{\"ticker\": \"BAKE\", \"share\": 0.5}, {\"ticker\": \"BAKE\", \"share\": 0.2}]}")
                .isPresent(), "the same company twice");
        assertFalse(parse("crop_hail", crop + "[{\"ticker\": \"BAKE\", \"share\": 0.1}, {\"ticker\": \"IRON\", \"share\": 0.1}, "
                + "{\"ticker\": \"WOOL\", \"share\": 0.1}, {\"ticker\": \"FISH\", \"share\": 0.1}]}").isPresent(), "too many");
    }

    /**
     * The shipped links name shipped companies and stay under half the event's size. A link adds to the news edge like an event of
     * its share's size, so each is weighed that way: no company's second-hand news outweighs its own, and all of it together adds
     * about a sixth to the news. Weighing per company, not counting linked events, holds with or without the compat packs, and
     * still catches a pack that piles its links on one company.
     */
    @Test
    void theShippedKnockOnsAreFewAndSmall() {
        Set<String> tickers = new HashSet<>(TestCompanies.ALL.stream().map(Company::ticker).toList());
        Map<String, Double> own = new HashMap<>();
        Map<String, Double> secondHand = new HashMap<>();
        for (MarketEvent event : TestCompanies.EVENTS) {
            if (event.ticker() == null) {
                continue;
            }
            own.merge(event.ticker(), Math.abs(event.magnitude()), Double::sum);
            for (MarketEvent.Link link : event.also()) {
                assertTrue(tickers.contains(link.ticker()), event.id() + " links to " + link.ticker());
                assertTrue(Math.abs(link.share()) <= 0.5, event.id() + "'s link to " + link.ticker());
                secondHand.merge(link.ticker(), Math.abs(link.share() * event.magnitude()), Double::sum);
            }
        }
        assertFalse(secondHand.isEmpty(), "the shipped files have knock-ons");
        secondHand.forEach((ticker, weight) -> assertTrue(weight < own.getOrDefault(ticker, 0.0),
                ticker + "'s second-hand news (" + weight + ") outweighs its own (" + own.getOrDefault(ticker, 0.0) + ")"));
        double allSecondHand = secondHand.values().stream().mapToDouble(Double::doubleValue).sum();
        double allOwn = own.values().stream().mapToDouble(Double::doubleValue).sum();
        assertTrue(allSecondHand <= allOwn / 5, "knock-ons add " + allSecondHand / allOwn + " to the news");
    }

    /**
     * A knock-on's headline hints at the trade it touches, never the company: working out which ticker that is is the player's
     * puzzle. It also still names its own company. Every wording of it is held to the same, and a wording beyond the first
     * shows no figure.
     */
    @Test
    void aKnockOnsHeadlineNeverNamesTheCompanyItTouches() {
        com.google.gson.JsonObject lang = JsonParser.parseReader(new java.io.InputStreamReader(java.util.Objects.requireNonNull(
                EventDataTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))).getAsJsonObject();
        // A story's opening and endings are headlines too, and an ending can carry knock-ons.
        List<MarketEvent> headlines = new ArrayList<>(TestCompanies.EVENTS);
        for (Story story : TestCompanies.STORIES) {
            headlines.add(story.openingEvent());
            story.endings().forEach(ending -> headlines.add(story.endingEvent(ending)));
        }
        for (MarketEvent event : headlines) {
            for (int wording = 0; wording < event.wordings(); wording++) {
                String key = "emeraldstreet.news." + event.id() + (wording == 0 ? "" : "." + wording);
                assertTrue(lang.has(key), "a lang line for every wording: " + key);
                String headline = lang.get(key).getAsString();
                for (MarketEvent.Link link : event.also()) {
                    String name = lang.get("emeraldstreet.company." + link.ticker().toLowerCase(java.util.Locale.ROOT)).getAsString();
                    assertFalse(headline.contains(name) || headline.contains(link.ticker()), key + " gives away " + name);
                }
                if (event.ticker() != null) {
                    String own = lang.get("emeraldstreet.company." + event.ticker().toLowerCase(java.util.Locale.ROOT)).getAsString();
                    assertTrue(headline.contains(own.split(" ")[0]), key + " should name " + own);
                }
                assertFalse(headline.matches("(?s).*\\d.*") && wording > 0, key + " shows no figure");
            }
        }
    }

    @Test
    void aDisabledEventNeverHappens() {
        MarketEvent off = new MarketEvent("gold_rush", "GOLD", 0.3, null, false);
        Market market = market(3, plus(off), TestCompanies.ALL);
        assertNull(market.event("gold_rush"));
        assertFalse(market.tickerTaken("GOLD"), "a disabled event doesn't hold its ticker");
    }

    @Test
    void templateEventsFillGapsUpToTwoWithoutTouchingVanillaCompanies() {
        MarketEvent recall = new MarketEvent("gen_recall", null, -0.20, "%company% recalls 50% of its batch", true, List.of(), 1, true);
        MarketEvent boom = new MarketEvent("gen_boom", null, 0.18, null, true, List.of(), 3, true);
        Company oneOwn = new Company("ONE", "One Event Ltd", 1000, 0.01, 0.5, 16, 0, List.of(), true);
        MarketEvent oneEv = new MarketEvent("one_ev", "ONE", 0.15);

        List<Company> companies = new ArrayList<>(withGold());
        companies.add(oneOwn);
        Market market = market(5, plus(recall, boom, oneEv), companies);

        List<MarketEvent> possible = market.possibleEvents();
        long goldSlots = possible.stream().filter(e -> e.template() && "GOLD".equals(e.ticker())).count();
        long oneSlots = possible.stream().filter(e -> e.template() && "ONE".equals(e.ticker())).count();
        long cropSlots = possible.stream().filter(e -> e.template() && "CROP".equals(e.ticker())).count();
        assertEquals(2, goldSlots, "0 own events -> 2 template slots");
        assertEquals(1, oneSlots, "1 own event -> 1 template slot");
        assertEquals(0, cropSlots, "2 own events -> 0 template slots (vanilla untouched)");

        // Triggering templates requires a non-player ticker; non-template refuses a ticker.
        assertNull(market.trigger("gen_recall"), "template without ticker is refused");
        assertNull(market.trigger("gen_recall", "NOBODY"), "unknown ticker is refused");
        assertNull(market.trigger("one_ev", "ONE"), "non-template with ticker is refused");

        double before = market.stock("GOLD").logFair;
        News triggered = market.trigger("gen_recall", "GOLD");
        assertNotNull(triggered);
        assertEquals("GOLD", market.tickerOf(triggered));
        assertEquals(-0.20, market.stock("GOLD").logFair - before, 1e-12);

        // NewsText substitutes %company% and safely escapes stray %.
        String rendered = com.github.poitchin.emeraldstreet.network.NewsText.of(triggered.id(), triggered.args(), triggered.wording()).getString();
        assertEquals("Gold Rush Ltd recalls 50% of its batch", rendered);

        // Templates actually fire during normal stepping for companies with < 2 own events.
        Set<String> firedForGold = new HashSet<>();
        for (int i = 0; i < Market.STEPS_PER_DAY * 400; i++) {
            for (News news : market.step()) {
                if ("GOLD".equals(market.tickerOf(news))) {
                    firedForGold.add(news.id());
                }
            }
        }
        assertTrue(firedForGold.containsAll(List.of("gen_recall", "gen_boom")), firedForGold.toString());
    }

    @Test
    void lopsidedTemplateEventsBuildInNoDirection() {
        MarketEvent badOnly = new MarketEvent("gen_bad", null, -0.45, "%company% drops its ledger", true, List.of(), 1, true);
        double total = 0;
        int worlds = 24;
        for (int world = 0; world < worlds; world++) {
            Market market = market(200 + world, plus(badOnly), withGold());
            double start = market.stock("GOLD").logFair;
            for (int i = 0; i < Market.STEPS_PER_DAY * 400; i++) {
                market.step();
            }
            total += market.stock("GOLD").logFair - start;
        }
        assertEquals(0, total / worlds, 1.0);
    }

    @Test
    void aBadTemplateEventIsRefused() {
        assertTrue(parse("gen_ok", "{\"template\": true, \"magnitude\": -0.15, \"wordings\": 3}").orElseThrow().template());
        assertTrue(parse("gen_fb", "{\"template\": true, \"magnitude\": -0.15, \"headline\": \"%company% slips\"}").isPresent());
        assertFalse(parse("gen_ticker", "{\"template\": true, \"ticker\": \"CROP\", \"magnitude\": -0.15}").isPresent(), "template with ticker");
        assertFalse(parse("gen_also", "{\"template\": true, \"magnitude\": -0.15, \"also\": [{\"ticker\": \"BAKE\", \"share\": 0.3}]}").isPresent(),
                "template with also");
        assertFalse(parse("gen_no_ph", "{\"template\": true, \"magnitude\": -0.15, \"headline\": \"Someone slips\"}").isPresent(),
                "template headline without %company%");
    }

    /** Every shipped template event and every shipped third-party mod compat pack has valid lang lines, 3 wordings, and safe knock-ons. */
    @Test
    void shippedTemplatesAndModCompatPacksAreCompleteAndFair() {
        com.google.gson.JsonObject lang = JsonParser.parseReader(new java.io.InputStreamReader(java.util.Objects.requireNonNull(
                EventDataTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))).getAsJsonObject();
        assertEquals(8, TestCompanies.TEMPLATES.size(), "shipped generic event templates");
        double meanTemplate = TestCompanies.TEMPLATES.stream().mapToDouble(MarketEvent::magnitude).average().orElseThrow();
        assertEquals(0.0, meanTemplate, 0.02, "shipped templates stay balanced around zero");
        for (MarketEvent template : TestCompanies.TEMPLATES) {
            assertEquals(3, template.wordings(), template.id());
            for (int w = 0; w < template.wordings(); w++) {
                String key = "emeraldstreet.news." + template.id() + (w == 0 ? "" : "." + w);
                assertTrue(lang.has(key), "missing lang key: " + key);
                String text = lang.get(key).getAsString();
                assertTrue(text.contains("%s"), key + " must contain %s for the company name");
                assertFalse(text.matches("(?s).*\\d.*"), key + " shows no figure");
            }
        }

        List<Company> allWithMods = TestCompanies.companiesFor(TestCompanies.SHIPPED_MODS);
        Set<String> allTickers = new HashSet<>();
        for (Company company : allWithMods) {
            assertTrue(allTickers.add(company.ticker()), "duplicate ticker across shipped packs: " + company.ticker());
            assertTrue(lang.has(company.name()), "missing company name lang key: " + company.name());
            String activityKey = "emeraldstreet.news.activity_" + company.ticker().toLowerCase(java.util.Locale.ROOT);
            assertTrue(lang.has(activityKey), "missing activity headline: " + activityKey);
        }
        assertEquals(TestCompanies.companiesFor(Set.of()).size() + TestCompanies.SHIPPED_MODS.size(), allWithMods.size(),
                "one shipped compat company per mod in SHIPPED_MODS");

        List<MarketEvent> allEvents = TestCompanies.eventsFor(TestCompanies.SHIPPED_MODS, allWithMods);
        List<Story> allStories = TestCompanies.storiesFor(TestCompanies.SHIPPED_MODS);
        Market withMods = new Market(1);
        List<MarketEvent> eventsAndTemplates = new ArrayList<>(allEvents);
        eventsAndTemplates.addAll(TestCompanies.TEMPLATES);
        withMods.syncEvents(eventsAndTemplates);
        withMods.syncStories(allStories, true);
        withMods.sync(allWithMods, true);
        assertNearZeroDrift(withMods, allWithMods);
        List<MarketEvent> headlines = new ArrayList<>(allEvents);
        for (Story story : allStories) {
            assertTrue(Math.abs(story.expectedTotal()) <= 0.1, story.id() + " expectedTotal near zero");
            headlines.add(story.openingEvent());
            story.endings().forEach(ending -> headlines.add(story.endingEvent(ending)));
        }
        for (MarketEvent event : headlines) {
            for (int w = 0; w < event.wordings(); w++) {
                String key = "emeraldstreet.news." + event.id() + (w == 0 ? "" : "." + w);
                assertTrue(lang.has(key), "missing lang key: " + key);
                String headline = lang.get(key).getAsString();
                for (MarketEvent.Link link : event.also()) {
                    assertTrue(allTickers.contains(link.ticker()), event.id() + " links to unknown " + link.ticker());
                    if (!event.id().startsWith(Story.PREFIX)) {
                        assertTrue(Math.abs(link.share()) <= 0.5, event.id() + " link share <= 0.5");
                    }
                    String linkedName = lang.get("emeraldstreet.company." + link.ticker().toLowerCase(java.util.Locale.ROOT)).getAsString();
                    assertFalse(headline.contains(linkedName) || headline.contains(link.ticker()), key + " gives away " + linkedName);
                }
                if (event.ticker() != null) {
                    String own = lang.get("emeraldstreet.company." + event.ticker().toLowerCase(java.util.Locale.ROOT)).getAsString();
                    assertTrue(headline.contains(own.split(" ")[0]), key + " should name " + own);
                }
                assertFalse(headline.matches("(?s).*\\d.*") && w > 0, key + " shows no figure");
            }
        }
    }

    private static java.util.Optional<MarketEvent> parse(String id, String json) {
        return MarketEvent.codec(id).parse(JsonOps.INSTANCE, JsonParser.parseString(json)).result();
    }
}
