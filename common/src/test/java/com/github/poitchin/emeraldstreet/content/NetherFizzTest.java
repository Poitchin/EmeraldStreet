package com.github.poitchin.emeraldstreet.content;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Nether Fizz: popped, drunk, then thrown. Drinking, the first is only food, another within a round sways the world, and one more while it sways puts the lights out. */
class NetherFizzTest {
    @BeforeAll
    static void bootstrap() {
        // NetherFizzItem is an Item, whose class reaches vanilla's registries.
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void aRoundGoesFromAWarmGlowToSwayingToDark() {
        assertEquals(NetherFizzItem.Round.FIRST, NetherFizzItem.round(false, false), "the first bottle is only food");
        assertEquals(NetherFizzItem.Round.SWAYING, NetherFizzItem.round(true, false), "another within the round sways the world");
        assertEquals(NetherFizzItem.Round.BLIND, NetherFizzItem.round(true, true), "one more while it sways puts the lights out");
        // Swaying is what counts, whatever made it: the round's memory is lost when the server stops, the nausea isn't.
        assertEquals(NetherFizzItem.Round.BLIND, NetherFizzItem.round(false, true));
    }

    @Test
    void eachBottleSwaysLongerButNeverPastTheMost() {
        assertEquals(NetherFizzItem.NAUSEA_TICKS, NetherFizzItem.nauseaAfter(0));
        assertEquals(NetherFizzItem.NAUSEA_TICKS, NetherFizzItem.nauseaAfter(-5), "never less than a bottle's worth");
        int ticks = 0;
        for (int bottle = 0; bottle < 10; bottle++) {
            int after = NetherFizzItem.nauseaAfter(ticks);
            assertTrue(after >= ticks && after <= NetherFizzItem.MOST_NAUSEA_TICKS, "bottle " + bottle + ": " + after);
            ticks = after;
        }
        assertEquals(NetherFizzItem.MOST_NAUSEA_TICKS, ticks);
        assertTrue(NetherFizzItem.BLINDNESS_TICKS < NetherFizzItem.NAUSEA_TICKS, "a moment, not the evening");
        assertTrue(NetherFizzItem.NAUSEA_TICKS < NetherFizzItem.ROUND_TICKS, "the next bottle can still find the world swaying");
    }

    @Test
    void eachRoundIsToldOverTheHotbarAndEachBottleHasItsPictureAndSmallPrint() throws Exception {
        JsonObject lang = JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(
                NetherFizzTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")), StandardCharsets.UTF_8)).getAsJsonObject();
        for (NetherFizzItem.Round round : NetherFizzItem.Round.values()) {
            assertTrue(lang.has(round.key()), round.key());
        }
        // Sealed, opened and empty: each its own item, so each needs a name, small print, an item definition and a picture.
        for (String bottle : List.of("nether_fizz", "open_nether_fizz", "empty_nether_fizz")) {
            assertTrue(lang.has("item.emeraldstreet." + bottle), bottle);
            assertTrue(lang.has("item.emeraldstreet." + bottle + ".small_print"), bottle);
            assertNotNull(NetherFizzTest.class.getResource("/assets/emeraldstreet/items/" + bottle + ".json"), bottle);
            assertNotNull(NetherFizzTest.class.getResource("/assets/emeraldstreet/textures/item/" + bottle + ".png"), bottle);
        }
        assertTrue(lang.has("entity.emeraldstreet.thrown_fizz_bottle"), "a bottle in flight is named in death messages");
        assertNotNull(NetherFizzTest.class.getResource("/assets/emeraldstreet/textures/item/open_nether_fizz.png.mcmeta"),
                "the opened bottle bubbles and drips");
        // The cork pops once: nothing tells a player to spray or sneak any more.
        assertFalse(lang.get("item.emeraldstreet.nether_fizz.small_print").getAsString().toLowerCase(java.util.Locale.ROOT).contains("sneak"));
    }
}
