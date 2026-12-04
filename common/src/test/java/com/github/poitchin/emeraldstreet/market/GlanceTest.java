package com.github.poitchin.emeraldstreet.market;

import com.github.poitchin.emeraldstreet.network.TerminalGlance;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The glance says only what the Market and News apps already show: each price and the price a day ago from the hourly history the
 * Terminal sends, a line made from those same prices, and the newest headline as the News app has it.
 */
class GlanceTest {
    @Test
    void itShowsWhatTheTerminalShows() {
        Exchange exchange = TestCompanies.exchange(7);
        List<String> events = TestCompanies.EVENTS.stream().map(MarketEvent::id).toList();
        for (int hour = 0; hour < Market.STEPS_PER_DAY * 3; hour++) {
            if (hour == 50) {
                exchange.market().trigger(events.getFirst());
            }
            exchange.step(hour % Market.STEPS_PER_DAY < 12);
        }
        TerminalGlance glance = TerminalGlance.of(exchange, true);
        assertTrue(glance.open());
        List<Market.Stock> stocks = new ArrayList<>();
        exchange.market().stocks().forEach(stocks::add);
        assertEquals(stocks.size(), glance.ticks().size());
        double sum = 0;
        for (int i = 0; i < stocks.size(); i++) {
            Market.Stock stock = stocks.get(i);
            TerminalGlance.Tick tick = glance.ticks().get(i);
            List<Long> history = stock.history();
            long dayAgo = history.get(Math.max(0, history.size() - 1 - Market.STEPS_PER_DAY));
            assertEquals(stock.company().ticker(), tick.ticker());
            assertEquals(stock.midCents(), tick.cents(), "the price the Market app shows");
            assertEquals(dayAgo, tick.dayAgoCents(), "the price a day ago, as the Market app's day change reads it");
            sum += (stock.midCents() - dayAgo) / (double) dayAgo;
        }
        assertEquals(Market.STEPS_PER_DAY + 1, glance.line().size());
        assertEquals(0, glance.line().getFirst(), "the line starts where the day did");
        assertEquals(Math.round(sum / stocks.size() * 10_000), glance.line().getLast().longValue(), "and ends at the average day's change");
        News newest = exchange.market().news().getLast();
        assertEquals(newest.id(), glance.latest().id());
        assertEquals(newest.args(), glance.latest().args());
        assertEquals(newest.direction(), glance.latest().direction());
    }

    @Test
    void anEmptyMarketGlancesAtNothing() {
        TerminalGlance glance = TerminalGlance.of(new Exchange(1), false);
        assertTrue(glance.ticks().isEmpty());
        assertTrue(glance.latest().isNone());
        assertEquals(0, glance.direction());
    }
}
