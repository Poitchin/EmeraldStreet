package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The paper says nothing the News app didn't say yesterday, never shows a figure of its own, and an
 * edition saved in an item reads back however much of it was saved.
 */
class PaperTest {

    private static JsonObject lang() throws IOException {
        try (InputStreamReader reader = new InputStreamReader(Objects.requireNonNull(
                PaperTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    /** The sibling of {@code ExchangeTest.aReportsWordsNeverShowAFigure}, for every line the paper itself adds. */
    @Test
    void aPapersWordsNeverShowAFigure() throws IOException {
        JsonObject lang = lang();
        int checked = 0;
        for (Map.Entry<String, com.google.gson.JsonElement> entry : lang.entrySet()) {
            if (!entry.getKey().startsWith("emeraldstreet.paper.") && !entry.getKey().startsWith("emeraldstreet.paper_stack.")) {
                continue;
            }
            // Only the arguments the edition carries may be figures: a day, a name and the winner's profit, which was broadcast.
            String words = entry.getValue().getAsString().replaceAll("%(\\d+\\$)?s", "");
            assertFalse(words.matches("(?s).*\\d.*"), "the paper's words must not contain a figure: " + entry.getKey() + " = " + entry.getValue());
            checked++;
        }
        assertTrue(checked > 20, "the paper's lines are in the lang file");
        for (int advert = 0; advert < Edition.ADVERTS; advert++) {
            assertTrue(lang.has("emeraldstreet.paper.ad." + advert) && lang.has("emeraldstreet.paper.ad." + advert + ".text"), "advert " + advert);
        }
        for (String regime : List.of("regime_bull", "regime_bear", "regime_neutral")) {
            assertTrue(lang.has("emeraldstreet.paper.mood." + regime), regime);
        }
        assertTrue(lang.has("item.emeraldstreet.newspaper"), "the paper's name is one line of the lang file");
    }

    @Test
    void aPaperSaysOnlyWhatTheNewsAppSaidYesterday() {
        int headlines = 0;
        int reports = 0;
        int moods = 0;
        for (long seed = 1; seed <= 6; seed++) {
            Exchange exchange = TestCompanies.exchange(seed);
            List<String> events = TestCompanies.EVENTS.stream().map(MarketEvent::id).toList();
            for (int day = 0; day < 40; day++) {
                for (int hour = 0; hour < Market.STEPS_PER_DAY; hour++) {
                    if (hour == 3) {
                        // Plenty of news, so that yesterday has more than a paper prints.
                        for (int i = 0; i < 5; i++) {
                            exchange.market().trigger(events.get((day * 7 + i * 3) % events.size()));
                        }
                    }
                    exchange.step(hour < 12);
                    if (hour == 0) {
                        Edition morning = Edition.print(exchange);
                        check(exchange, morning);
                        headlines += morning.headlines().size();
                        reports += morning.reports().size();
                        moods += morning.mood().isPresent() ? 1 : 0;
                    } else if (hour == Market.STEPS_PER_DAY - 2) {
                        // The same edition all day, however late it's printed.
                        Edition evening = Edition.print(exchange);
                        assertEquals(evening.day(), Edition.today(exchange));
                        check(exchange, evening);
                    }
                }
            }
        }
        assertTrue(headlines > 100 && reports > 20 && moods > 20, "the test saw papers with news in them: " + headlines + " " + reports + " " + moods);
    }

    private static void check(Exchange exchange, Edition edition) {
        Market market = exchange.market();
        long yesterday = edition.day() - 1;
        List<News> said = market.news().stream().filter(news -> Edition.dayOf(news.step()) == yesterday).toList();
        assertTrue(edition.headlines().size() <= Edition.MAX_HEADLINES);
        assertEquals(Math.min(Edition.MAX_HEADLINES, Edition.distinct(Edition.answered(market, said.stream().filter(news -> !Edition.isMinistry(news.id()))
                        .toList())).size()), edition.headlines().size(), "as many of yesterday's stories as fit, each once, an answered opening under its ending");
        assertEquals(Edition.distinct(edition.headlines()), edition.headlines(), "no story twice");
        for (News news : edition.headlines()) {
            assertTrue(said.contains(news), "a headline the News app had yesterday: " + news);
        }
        for (News news : edition.ministry()) {
            assertTrue(said.contains(news), "a Ministry headline the News app had yesterday: " + news);
        }
        List<Double> sizes = edition.headlines().stream().map(news -> {
            MarketEvent event = market.event(news.id());
            return news.id().startsWith("regime_") ? 10 : event == null ? 0 : Math.abs(event.magnitude());
        }).toList();
        assertEquals(sizes.stream().sorted(Comparator.reverseOrder()).toList(), sizes, "largest first");
        for (Edition.Filing filing : edition.reports()) {
            assertTrue(market.reports().stream().anyMatch(report -> Edition.dayOf(report.step()) == yesterday && report.ticker().equals(filing.ticker())
                    && report.result() == filing.result() && report.line() == filing.line()), "a report published yesterday: " + filing);
        }
        for (Edition.Filing filing : edition.due()) {
            Market.Stock stock = market.stock(filing.ticker());
            assertFalse(stock.company().player());
            assertEquals(-1, filing.line(), "a date carries no result");
        }
        // A story's marks are about headlines it prints, from what the News app had.
        for (String id : edition.developing()) {
            assertTrue(edition.headlines().stream().anyMatch(news -> news.id().equals(id) && market.storyOf(news).equals(id)), "a printed opening: " + id);
        }
        for (Edition.Reply reply : edition.replies()) {
            assertTrue(edition.headlines().stream().anyMatch(news -> news.id().equals(reply.ending())), "a printed ending: " + reply);
            assertTrue(market.news().contains(reply.opening()), "an opening the News app had: " + reply);
            assertEquals(market.storyOf(reply.opening()), reply.opening().id());
        }
        edition.mood().ifPresent(mood -> {
            assertTrue(mood.id().startsWith("regime_"));
            assertTrue(Edition.dayOf(mood.step()) < edition.day(), "a mood announced before the paper was");
            assertTrue(market.news().contains(mood));
        });
    }

    /**
     * A story opened yesterday is printed as developing until its ending, and its ending under its opening, as the News app shows them.
     * Both are read as of the end of yesterday, so the paper is the same all day even if a verdict comes in today.
     */
    @Test
    void aPaperPrintsAStoryAsTheNewsAppShowsIt() {
        Exchange exchange = TestCompanies.exchange(12);
        Market market = exchange.market();
        // Open it on day one, at the open.
        while (Edition.dayOf(market.currentStep()) < 1) {
            exchange.step(false);
        }
        News opening = market.startStory("deep_drilling");
        exchange.step(true);
        while (Edition.dayOf(market.currentStep()) < 2) {
            exchange.step(false);
        }
        Edition morning = Edition.print(exchange);
        assertTrue(morning.headlines().contains(opening));
        assertTrue(morning.developing(opening), "yesterday's opening is developing");
        check(exchange, morning);

        // A verdict today doesn't change today's paper.
        News ending = market.endStory("deep_drilling", "diamonds");
        assertEquals(morning, Edition.print(exchange), "the same edition all day");

        while (Edition.dayOf(market.currentStep()) < 3) {
            exchange.step(false);
        }
        Edition next = Edition.print(exchange);
        assertTrue(next.headlines().contains(ending));
        assertFalse(next.headlines().contains(opening), "an opening from before yesterday isn't yesterday's news");
        assertEquals(Optional.of(opening), next.openingOf(ending), "the ending is printed under its opening");
        assertFalse(next.developing(ending));
        check(exchange, next);
        assertEquals(next, Edition.CODEC.parse(JsonOps.INSTANCE, Edition.CODEC.encodeStart(JsonOps.INSTANCE, next).getOrThrow()).getOrThrow());
    }

    /** A story opened and answered on the same day is printed once: its ending, with its opening above it. */
    @Test
    void aStoryAnsweredTheSameDayIsPrintedOnce() {
        Exchange exchange = TestCompanies.exchange(13);
        Market market = exchange.market();
        while (Edition.dayOf(market.currentStep()) < 1) {
            exchange.step(false);
        }
        News opening = market.startStory("raid_army");
        exchange.step(true);
        News ending = market.endStory("raid_army", "left");
        while (Edition.dayOf(market.currentStep()) < 2) {
            exchange.step(false);
        }
        Edition edition = Edition.print(exchange);
        assertTrue(edition.headlines().contains(ending));
        assertFalse(edition.headlines().contains(opening), "the opening is printed above its ending, not again on its own");
        assertEquals(Optional.of(opening), edition.openingOf(ending));
        check(exchange, edition);
    }

    @Test
    void anEditionReadsBackAndLoadsWithFieldsMissing() {
        Exchange exchange = TestCompanies.exchange(2);
        for (int hour = 0; hour < 5 * Market.STEPS_PER_DAY; hour++) {
            if (hour % 7 == 0) {
                exchange.market().trigger(TestCompanies.EVENTS.get(hour % TestCompanies.EVENTS.size()).id());
            }
            exchange.step(true);
        }
        Edition edition = Edition.print(exchange);
        assertFalse(edition.empty());
        assertEquals(edition, Edition.CODEC.parse(JsonOps.INSTANCE, Edition.CODEC.encodeStart(JsonOps.INSTANCE, edition).getOrThrow()).getOrThrow());

        // An edition printed before a field existed still reads, with that part empty.
        JsonObject bare = new JsonObject();
        bare.addProperty("day", 12);
        Edition old = Edition.CODEC.parse(JsonOps.INSTANCE, bare).getOrThrow();
        assertEquals(new Edition(12, List.of(), List.of(), List.of(), List.of(), Optional.empty(), Optional.empty(), 0), old);
        assertTrue(old.empty());
    }

    /** Reporting twice on a stock's report day does not duplicate it in Edition.due, and reportNow refuses player stocks. */
    @Test
    void dueDeduplicatesReportsOnTheSameDayAndReportNowSkipsPlayerStocks() {
        Exchange exchange = TestCompanies.exchange(7);
        Market.Stock first = exchange.market().stocks().iterator().next();
        String ticker = first.company().ticker();
        // Advance to the stock's scheduled report day before its report hour, then trigger reportNow twice.
        while (Edition.dayOf(exchange.market().currentStep()) < Edition.dayOf(first.nextReport())) {
            exchange.step(false);
        }
        assertTrue(exchange.market().reportNow(ticker) != null);
        assertTrue(exchange.market().reportNow(ticker) != null);
        Edition edition = Edition.print(exchange);
        long count = edition.due().stream().filter(f -> f.ticker().equals(ticker)).count();
        assertEquals(1, count, "ticker appears once in due even after multiple reports on its due day");

        // Player-listed companies cannot have reports forced via reportNow, but publish on payday and appear in next morning's paper.
        java.util.UUID owner = new java.util.UUID(51, 1);
        exchange.deposit(owner, 5_000);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, owner, "quarry", "No Reports Ltd"));
        TestCompanies.calendarDays(exchange, Listing.MIN_DAYS);
        assertEquals(Exchange.Result.OK, TestCompanies.goPublic(exchange, owner, "NORE", 0));
        assertEquals(null, exchange.market().reportNow("NORE"));

        long daysToPayday = exchange.company(owner).orElseThrow().daysToPayday();
        TestCompanies.calendarDays(exchange, daysToPayday == 0 ? PlayerCompany.PAYDAY_INTERVAL : daysToPayday);
        assertTrue(exchange.market().reports().stream().anyMatch(r -> r.ticker().equals("NORE")), "listed firm publishes a payday report");
        Edition sameDay = Edition.print(exchange);
        assertTrue(sameDay.due().stream().noneMatch(f -> f.ticker().equals("NORE")), "player companies never appear in due");
        TestCompanies.calendarDays(exchange, 1);
        Edition nextMorning = Edition.print(exchange);
        assertTrue(nextMorning.reports().stream().anyMatch(f -> f.ticker().equals("NORE") && f.name().equals("No Reports Ltd")),
                "player company's payday report appears in the next morning's newspaper");
    }
}
