package com.github.poitchin.emeraldstreet.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.emeraldstreet.market.Claim;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The comprehensive cover's data names only what the game has: a damage type or tag the server doesn't know
 * stops it loading, and an item it doesn't know is a settlement nobody gets.
 */
class CoverDataTest {
    private static final List<String> TAGGED_CLAUSES = List.of("fire", "water", "falling", "notch");

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static JsonObject read(String path) throws IOException {
        try (InputStream in = Objects.requireNonNull(CoverDataTest.class.getResourceAsStream(path), path)) {
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    /** A vanilla data file, such as a damage type or a tag, is on the test's classpath with the game. */
    private static void assertVanilla(String folder, String tagFolder, String entry) {
        boolean tag = entry.startsWith("#");
        Identifier id = Identifier.parse(tag ? entry.substring(1) : entry);
        String path = "/data/" + id.getNamespace() + "/" + (tag ? tagFolder : folder) + "/" + id.getPath() + ".json";
        assertNotNull(CoverDataTest.class.getResource(path), entry + " is in the game (" + path + ")");
    }

    @Test
    void everyExclusionTagNamesDamageTheGameHas() throws IOException {
        assertTrue(Claim.EXCLUSIONS.containsAll(TAGGED_CLAUSES), "each tag is a clause of Section 2");
        for (String clause : TAGGED_CLAUSES) {
            JsonObject tag = read("/data/emeraldstreet/tags/damage_type/excluded_from_cover/" + clause + ".json");
            assertFalse(tag.getAsJsonArray("values").isEmpty(), clause);
            for (JsonElement value : tag.getAsJsonArray("values")) {
                assertVanilla("damage_type", "tags/damage_type", value.getAsString());
            }
        }
    }

    @Test
    void theCoversSettlementsNameItemsTheGameHas() throws IOException {
        JsonObject cover = read("/data/emeraldstreet/emeraldstreet/luxury/comprehensive_cover.json").getAsJsonObject("cover");
        List<String> paid = new ArrayList<>();
        for (JsonElement element : cover.getAsJsonArray("settlements")) {
            JsonObject settlement = element.getAsJsonObject();
            JsonElement lost = settlement.get("lost");
            for (JsonElement entry : lost.isJsonArray() ? lost.getAsJsonArray().asList() : List.of(lost)) {
                String name = entry.getAsString();
                if (name.startsWith("#")) {
                    assertVanilla("item", "tags/item", name);
                } else {
                    assertTrue(BuiltInRegistries.ITEM.containsKey(Identifier.parse(name)), name);
                }
            }
            paid.add(settlement.get("paid").getAsString());
        }
        paid.add(cover.get("otherwise").getAsString());
        for (String item : paid) {
            assertTrue(BuiltInRegistries.ITEM.containsKey(Identifier.parse(item)), item);
        }
        assertEquals("minecraft:bread", cover.get("otherwise").getAsString());
    }

    /** A death called off after the inventory was noted (on Fabric, by a totem or another mod) mustn't keep a copy of it for good. */
    @Test
    void aDeathThatNeverCameIsForgotten() {
        CoverClaims.noteLost(new java.util.UUID(51, 1), List.of());
        assertEquals(1, CoverClaims.unclaimed());
        CoverClaims.forgetUnclaimed();
        assertEquals(0, CoverClaims.unclaimed());
    }
}
