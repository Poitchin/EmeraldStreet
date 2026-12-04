package com.github.poitchin.emeraldstreet.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The market at a glance: it loads in any order, round trips, and carries only what it names. */
class TerminalGlanceTest {
    /**
     * Every field the glance carries, by name. A field added to it reaches every player once an hour, so it must be something every player
     * can already see on the Terminal: never fair value, held activity or a tuning figure. Add it here only after checking that.
     */
    @Test
    void itCarriesOnlyPublicFields() {
        assertEquals(List.of("open", "ticks", "line", "latest"), names(TerminalGlance.class));
        assertEquals(List.of("ticker", "cents", "dayAgoCents"), names(TerminalGlance.Tick.class));
        // The wording is which text of the headline everyone was shown, nothing more.
        assertEquals(List.of("id", "direction", "args", "wording"), names(TerminalGlance.Latest.class));
    }

    private static List<String> names(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).toList();
    }

    @Test
    void itRoundTrips() {
        TerminalGlance glance = new TerminalGlance(true, List.of(new TerminalGlance.Tick("IRON", 1234, 1200), new TerminalGlance.Tick("CROP", 900, 950)),
                List.of(0, 12, -40, 7), new TerminalGlance.Latest("deep_cavein", -1, List.of("Ann")));
        ByteBuf buffer = Unpooled.buffer();
        TerminalGlance.STREAM_CODEC.encode(buffer, glance);
        assertEquals(glance, TerminalGlance.STREAM_CODEC.decode(buffer));
        assertEquals(1, glance.ticks().get(0).direction());
        assertEquals(-1, glance.ticks().get(1).direction());
        assertEquals(1, glance.direction());
    }

    /** A datapack event headline up to {@link com.github.poitchin.emeraldstreet.market.MarketEvent#MAX_HEADLINE_LENGTH} crosses every packet. */
    @Test
    void maxLengthDatapackHeadlineRoundTripsAcrossPackets() {
        String maxHeadline = "H".repeat(com.github.poitchin.emeraldstreet.market.MarketEvent.MAX_HEADLINE_LENGTH);
        TerminalGlance glance = new TerminalGlance(true, List.of(), List.of(0), new TerminalGlance.Latest("custom_event", 1, List.of(maxHeadline)));
        ByteBuf glanceBuf = Unpooled.buffer();
        TerminalGlance.STREAM_CODEC.encode(glanceBuf, glance);
        assertEquals(glance, TerminalGlance.STREAM_CODEC.decode(glanceBuf));

        TerminalUpdate.Headline headline = new TerminalUpdate.Headline("custom_event", 1, 0, List.of(maxHeadline), "IRON");
        ByteBuf headlineBuf = Unpooled.buffer();
        TerminalUpdate.Headline.STREAM_CODEC.encode(headlineBuf, headline);
        assertEquals(headline, TerminalUpdate.Headline.STREAM_CODEC.decode(headlineBuf));
    }

    /** Like {@code TerminalCompanyTest}: the outer class loaded first must still find its nested records' codecs set. */
    @Test
    void thePacketEncodesWhenItsClassIsLoadedFirst() throws Exception {
        List<URL> urls = new ArrayList<>();
        for (String path : System.getProperty("java.class.path").split(File.pathSeparator)) {
            urls.add(new File(path).toURI().toURL());
        }
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            Class<?> packet = Class.forName(TerminalGlance.class.getName(), true, loader);
            Object codec = packet.getField("STREAM_CODEC").get(null);
            Class<?> latest = Class.forName(TerminalGlance.class.getName() + "$Latest", true, loader);
            Object none = latest.getField("NONE").get(null);
            Object glance = packet.getConstructors()[0].newInstance(false, List.of(), List.of(), none);
            Object buffer = Class.forName("io.netty.buffer.Unpooled", true, loader).getMethod("buffer").invoke(null);
            Method encode = Class.forName("net.minecraft.network.codec.StreamEncoder", true, loader).getMethod("encode", Object.class, Object.class);
            encode.invoke(codec, buffer, glance);
            int written = (int) buffer.getClass().getMethod("readableBytes").invoke(buffer);
            assertTrue(written > 0);
        }
    }
}
