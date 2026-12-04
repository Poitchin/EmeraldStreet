package com.github.poitchin.emeraldstreet.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Staff;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class TerminalCompanyTest {
    /**
     * A server loads {@link TerminalCompany} before any of its nested records, so a codec that a nested record reads from the outer class
     * while the outer class is still being set up is null, and opening the Firm app disconnects the player. Other tests in the same JVM may
     * already have loaded these classes in a safe order, so this one loads them fresh.
     */
    @Test
    void thePacketEncodesWhenItsClassIsLoadedFirst() throws Exception {
        List<URL> urls = new ArrayList<>();
        for (String path : System.getProperty("java.class.path").split(File.pathSeparator)) {
            urls.add(new File(path).toURI().toURL());
        }
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            Class<?> packet = Class.forName(TerminalCompany.class.getName(), true, loader);
            Object none = packet.getField("NONE").get(null);
            Object codec = packet.getField("STREAM_CODEC").get(null);
            for (String record : List.of("Decisions", "ListingView", "TeamSummary", "CareerView", "NoteView", "ReviewView", "ReferenceView", "Quarry", "Store", "Startup")) {
                Class<?> nested = Class.forName(TerminalCompany.class.getName() + "$" + record, true, loader);
                if (!record.equals("NoteView")) {
                    assertNotNull(nested.getField("NONE").get(null), record + ".NONE");
                }
            }
            Object buffer = Class.forName("io.netty.buffer.Unpooled", true, loader).getMethod("buffer").invoke(null);
            Method encode = Class.forName("net.minecraft.network.codec.StreamEncoder", true, loader).getMethod("encode", Object.class, Object.class);
            encode.invoke(codec, buffer, none);
            int written = (int) buffer.getClass().getMethod("readableBytes").invoke(buffer);
            assertTrue(written > 0);
        }
    }

    @Test
    void terminalUpdateEncodesWhenLoadedFirst() throws Exception {
        List<URL> urls = new ArrayList<>();
        for (String path : System.getProperty("java.class.path").split(File.pathSeparator)) {
            urls.add(new File(path).toURI().toURL());
        }
        try (URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            Class<?> packet = Class.forName(TerminalUpdate.class.getName(), true, loader);
            assertNotNull(packet.getField("STREAM_CODEC").get(null));
            Class<?> listed = Class.forName(TerminalUpdate.class.getName() + "$Listed", true, loader);
            Class<?> prospectus = Class.forName(TerminalUpdate.class.getName() + "$Prospectus", true, loader);
            Class<?> bookView = Class.forName(TerminalUpdate.class.getName() + "$BookView", true, loader);
            assertNotNull(prospectus.getField("NONE").get(null));
            assertNotNull(bookView.getField("NONE").get(null));
            Object none = listed.getField("NONE").get(null);
            java.lang.reflect.Field codecField = listed.getDeclaredField("STREAM_CODEC");
            codecField.setAccessible(true);
            Object codec = codecField.get(null);
            Object buffer = Class.forName("io.netty.buffer.Unpooled", true, loader).getMethod("buffer").invoke(null);
            Method encode = Class.forName("net.minecraft.network.codec.StreamEncoder", true, loader).getMethod("encode", Object.class, Object.class);
            encode.invoke(codec, buffer, none);
            int written = (int) buffer.getClass().getMethod("readableBytes").invoke(buffer);
            assertTrue(written > 0);
        }
    }

    @Test
    void everyRoleFitKeyRoundTripsInReviewView() {
        for (String fit : Staff.allFitKeys()) {
            TerminalCompany.ReviewView view = new TerminalCompany.ReviewView(2, 2, true, fit, 1, 0, 3, 2, 1,
                    TerminalCompany.ReviewView.TRANSFER_OK,
                    List.of(new TerminalCompany.NoteView("worker_quarry_3_0", Staff.PULSE_STANDOUT, true)), 2);
            ByteBuf buffer = Unpooled.buffer();
            TerminalCompany.ReviewView.STREAM_CODEC.encode(buffer, view);
            TerminalCompany.ReviewView decoded = TerminalCompany.ReviewView.STREAM_CODEC.decode(buffer);
            assertEquals(view, decoded, fit);
            assertEquals(0, buffer.readableBytes(), fit);
        }
    }

    @Test
    void everyWeeklyNoteKeyRoundTripsInReviewView() {
        for (String noteKey : Staff.allNoteKeys()) {
            TerminalCompany.ReviewView view = new TerminalCompany.ReviewView(2, 1, false, Staff.NO_FIT, 1, 0, 0, 0, 0,
                    TerminalCompany.ReviewView.TRANSFER_OK,
                    List.of(new TerminalCompany.NoteView(noteKey, Staff.PULSE_STEADY, false)), 1);
            ByteBuf buffer = Unpooled.buffer();
            TerminalCompany.ReviewView.STREAM_CODEC.encode(buffer, view);
            TerminalCompany.ReviewView decoded = TerminalCompany.ReviewView.STREAM_CODEC.decode(buffer);
            assertEquals(view, decoded, noteKey);
            assertEquals(0, buffer.readableBytes(), noteKey);
        }
    }

    /**
     * Every listed company's prospectus rides in every Terminal update, so a business type too long for its field made the update fail to
     * encode, and listing a Disruptive Startup disconnected everyone at a Terminal.
     */
    @Test
    void everyBusinessTypeFitsAProspectus() {
        for (BusinessType type : BusinessType.ALL) {
            TerminalUpdate.Prospectus prospectus = new TerminalUpdate.Prospectus("Owner", type.id(), 30, 2, 0, 3, 100, 4,
                    List.of(new TerminalUpdate.Holder("Holder", 10)));
            ByteBuf buffer = Unpooled.buffer();
            TerminalUpdate.Prospectus.STREAM_CODEC.encode(buffer, prospectus);
            assertEquals(prospectus, TerminalUpdate.Prospectus.STREAM_CODEC.decode(buffer), type.id());
            assertEquals(0, buffer.readableBytes(), type.id());
        }
    }
}
