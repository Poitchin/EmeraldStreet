package com.github.poitchin.emeraldstreet.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** The Shop app's packet and words, and the luxuries'. */
class TerminalShopTest {
    private static final List<String> PLANS = List.of("none", "on", "due", "ending", "off");

    private static JsonObject lang() throws IOException {
        try (InputStreamReader reader = new InputStreamReader(Objects.requireNonNull(
                TerminalShopTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")))) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static Path luxuryFolder() {
        try {
            return Path.of(Objects.requireNonNull(TerminalShopTest.class.getResource("/data/emeraldstreet/emeraldstreet/luxury")).toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The luxury files the mod ships, by ID. */
    private static List<String> shippedLuxuries() throws IOException {
        Path folder = luxuryFolder();
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(file -> "emeraldstreet:" + file.getFileName().toString().replace(".json", "")).sorted().toList();
        }
    }

    @Test
    void theShelfCrossesTheWireAsItWasSent() {
        TerminalUpdate.Shop shop = new TerminalUpdate.Shop(12_345, List.of(
                new TerminalUpdate.Shelf("emeraldstreet:emerald_club", "emeraldstreet:emerald_club_card", "", 5_000, 5_000, "ending", 2, -1, false, 1_000, 1_000),
                new TerminalUpdate.Shelf("other:dragon_head", "minecraft:dragon_head", "", 100_000_000, 0, "none", 0, 3, true, 0, 0),
                new TerminalUpdate.Shelf("emeraldstreet:superyacht", "minecraft:cherry_boat", "FISH", 600_000, 0, "none", 0, 0, true, 0, 0)));
        TerminalUpdate.Desk desk = new TerminalUpdate.Desk(List.of(), Map.of("boardroom", 1), 300, 4, shop, TerminalUpdate.Watch.NONE, true);
        ByteBuf buffer = Unpooled.buffer();
        TerminalUpdate.Desk.STREAM_CODEC.encode(buffer, desk);
        assertEquals(desk, TerminalUpdate.Desk.STREAM_CODEC.decode(buffer));
    }

    /** A rankings row says whether its player is a paid-up member of the Emerald Club, for the mark by their name. */
    @Test
    void aRankingsRowCarriesTheClubMark() {
        TerminalRankings rankings = new TerminalRankings(List.of(new TerminalRankings.Board("conspicuous",
                List.of(new TerminalRankings.Row("Steve", 25_000, true), new TerminalRankings.Row("", 1_000, false)), 1, 25_000)), "Steve", 300, 2);
        ByteBuf buffer = Unpooled.buffer();
        TerminalRankings.STREAM_CODEC.encode(buffer, rankings);
        assertEquals(rankings, TerminalRankings.STREAM_CODEC.decode(buffer));
    }

    /** Who is in the club, for the mark after their names in chat, over their heads and in the player list. */
    @Test
    void theClubsMembersCrossTheWire() {
        ClubMembers members = new ClubMembers(List.of(new java.util.UUID(1, 2), new java.util.UUID(3, 4)));
        ByteBuf buffer = Unpooled.buffer();
        ClubMembers.STREAM_CODEC.encode(buffer, members);
        assertEquals(members, ClubMembers.STREAM_CODEC.decode(buffer));
    }

    @Test
    void everyShippedLuxuryAndEveryPlanHasItsWords() throws IOException {
        JsonObject lang = lang();
        List<String> shipped = shippedLuxuries();
        assertEquals(13, shipped.size(), String.valueOf(shipped));
        for (String id : shipped) {
            assertTrue(lang.has(NewsText.luxuryKey(id)), "a name for " + id);
            assertTrue(lang.has(NewsText.luxuryKey(id) + ".blurb"), "a blurb for " + id);
        }
        for (String plan : PLANS) {
            assertTrue(lang.has("emeraldstreet.shop.plan." + plan), plan);
        }
        assertTrue(lang.has("emeraldstreet.terminal.tab_shop") && lang.has("emeraldstreet.prospectus.app.shop"), "the Shop on the desktop");
        for (String key : List.of("emeraldstreet.notice.luxury_receipt", "emeraldstreet.rankings.conspicuous", "emeraldstreet.rankings.conspicuous.blurb",
                "emeraldstreet.rankings.club")) {
            assertTrue(lang.has(key), key);
        }
    }

    /**
     * Every item of ours a shipped luxury hands over has its name, its small print and its model, and every line a file's own components
     * translate, such as the superyacht's crew or a book's pages, or name it after its buyer, is in the lang file.
     */
    @Test
    void everyItemAShippedLuxuryHandsOverHasItsWordsAndModel() throws IOException {
        JsonObject lang = lang();
        Path folder = luxuryFolder();
        List<Path> files;
        try (Stream<Path> listed = Files.list(folder)) {
            files = listed.sorted().toList();
        }
        Pattern translated = Pattern.compile("\"translate\"\\s*:\\s*\"([^\"]+)\"");
        for (Path file : files) {
            String text = Files.readString(file);
            JsonObject luxury = JsonParser.parseString(text).getAsJsonObject();
            for (var element : luxury.getAsJsonArray("items")) {
                String item = element.getAsJsonObject().get("id").getAsString();
                if (!item.startsWith("emeraldstreet:")) {
                    continue;
                }
                String name = item.substring("emeraldstreet:".length());
                String key = lang.has("item.emeraldstreet." + name) ? "item.emeraldstreet." + name : "block.emeraldstreet." + name;
                assertTrue(lang.has(key), "a name for " + item);
                assertTrue(lang.has(key + ".small_print"), "small print for " + item);
                assertTrue(TerminalShopTest.class.getResource("/assets/emeraldstreet/items/" + name + ".json") != null, "a model for " + item);
            }
            if (luxury.has("christen")) {
                assertTrue(lang.has(luxury.get("christen").getAsString()), file.getFileName() + " christens with a line that's translated");
            }
            Matcher matcher = translated.matcher(text);
            while (matcher.find()) {
                assertTrue(lang.has(matcher.group(1)), file.getFileName() + " translates " + matcher.group(1));
            }
        }
    }

    /** A status line or notice from the Shop names the luxury in the reader's language, never by its ID. */
    @Test
    void theShopsAnswersNameTheLuxuryNotItsId() {
        String club = "emeraldstreet:emerald_club";
        for (Component said : List.of(NewsText.status("luxury_bought", List.of(club, "50.00")),
                NewsText.status("already_subscribed", List.of(club)),
                NewsText.notice("luxury_lapsed", List.of(club)),
                NewsText.notice("luxury_receipt", List.of(club, "50.00")),
                NewsText.notice(NewsText.ANSWER_PREFIX + "luxury_renewed", List.of(club)))) {
            TranslatableContents contents = assertInstanceOf(TranslatableContents.class, said.getContents());
            Component named = assertInstanceOf(Component.class, contents.getArgs()[0]);
            TranslatableContents name = assertInstanceOf(TranslatableContents.class, named.getContents());
            assertEquals("emeraldstreet.luxury.emeraldstreet.emerald_club", name.getKey());
            assertEquals(club, name.getFallback(), "one from a datapack with no lang line is called by its ID");
        }
        TranslatableContents other = assertInstanceOf(TranslatableContents.class, NewsText.status("bought", List.of("4", "IRON")).getContents());
        assertEquals("4", other.getArgs()[0], "other answers are as they were");
    }

    /** A datapack luxury ID up to {@link com.github.poitchin.emeraldstreet.market.Luxury#MAX_ID_LENGTH} crosses every Shop packet. */
    @Test
    void maxLengthLuxuryIdRoundTripsAcrossShopPackets() {
        String maxId = "datapack:" + "a".repeat(com.github.poitchin.emeraldstreet.market.Luxury.MAX_ID_LENGTH - "datapack:".length());
        assertEquals(com.github.poitchin.emeraldstreet.market.Luxury.MAX_ID_LENGTH, maxId.length());

        TerminalUpdate.Shelf shelf = new TerminalUpdate.Shelf(maxId, "minecraft:diamond", "", 10_000, 0, "none", 0, -1, false, 0, 0);
        ByteBuf shelfBuf = Unpooled.buffer();
        TerminalUpdate.Shelf.STREAM_CODEC.encode(shelfBuf, shelf);
        assertEquals(shelf, TerminalUpdate.Shelf.STREAM_CODEC.decode(shelfBuf));

        for (TerminalAction action : List.of(new TerminalAction.ShopBuy(maxId, 10_000), new TerminalAction.ShopRenew(maxId, true))) {
            ByteBuf buf = Unpooled.buffer();
            TerminalAction.STREAM_CODEC.encode(buf, action);
            assertEquals(action, TerminalAction.STREAM_CODEC.decode(buf));
        }

        TerminalUpdate.Answer answer = new TerminalUpdate.Answer("already_subscribed", List.of(maxId), true);
        ByteBuf answerBuf = Unpooled.buffer();
        TerminalUpdate.Answer.STREAM_CODEC.encode(answerBuf, answer);
        assertEquals(answer, TerminalUpdate.Answer.STREAM_CODEC.decode(answerBuf));

        assertTrue(com.github.poitchin.emeraldstreet.market.Luxury.codec(maxId).codec()
                .parse(com.mojang.serialization.JsonOps.INSTANCE, JsonParser.parseString("{\"price\": 10}")).isSuccess());
        assertTrue(com.github.poitchin.emeraldstreet.market.Luxury.codec(maxId + "x").codec()
                .parse(com.mojang.serialization.JsonOps.INSTANCE, JsonParser.parseString("{\"price\": 10}")).isError());
    }
}
