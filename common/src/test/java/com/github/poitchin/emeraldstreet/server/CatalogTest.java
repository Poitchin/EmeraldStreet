package com.github.poitchin.emeraldstreet.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.emeraldstreet.content.TestContent;
import com.google.gson.JsonElement;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Unit tests for {@link DataFolder}, {@link CompanyCatalog}, {@link TraderCatalog}, and {@link LuxuryCatalog}. */
class CatalogTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        TestContent.register();
    }

    @Test
    void dataFolderReadsInIdOrderAndFlagsMalformedOrRejectedFiles() {
        ResourceManager manager = resources(Map.of(
                "emeraldstreet:test/b.json", "{\"v\":2}",
                "emeraldstreet:test/a.json", "{\"v\":1}",
                "other:test/c.json", "{not valid json",
                "emeraldstreet:test/d.json", "{\"v\":4}"));

        List<String> seenNames = new ArrayList<>();
        boolean complete = DataFolder.read(manager, "test", DataFolder.Naming.NAMESPACED, "test", (file, name, json) -> {
            seenNames.add(name);
            return json.getAsJsonObject().get("v").getAsInt() != 4;
        });

        assertFalse(complete);
        assertEquals(List.of("emeraldstreet:a", "emeraldstreet:b", "emeraldstreet:d"), seenNames);

        List<String> pathOnlyNames = new ArrayList<>();
        boolean completePathOnly = DataFolder.read(
                resources(Map.of("other:event/boom.json", "{\"ok\":true}")),
                "event",
                DataFolder.Naming.PATH_ONLY,
                "event",
                (file, name, json) -> {
                    pathOnlyNames.add(name);
                    return true;
                });
        assertTrue(completePathOnly);
        assertEquals(List.of("boom"), pathOnlyNames);

        boolean threw = DataFolder.read(
                resources(Map.of("emeraldstreet:test/throw.json", "{}")),
                "test",
                DataFolder.Naming.NAMESPACED,
                "test",
                (file, name, json) -> {
                    throw new IllegalStateException("boom");
                });
        assertFalse(threw);
    }

    @Test
    void companyCatalogLoadsValidSetAndRejectsDuplicatesAndOverflow() {
        CompanyCatalog.Loaded valid = CompanyCatalog.load(resources(Map.of(
                "emeraldstreet:emeraldstreet/company/coal.json", companyJson("COAL", true),
                "emeraldstreet:emeraldstreet/company/disabled.json", companyJson("GONE", false),
                "emeraldstreet:emeraldstreet/event/boom.json", "{\"ticker\":\"COAL\",\"magnitude\":0.10,\"wordings\":2}",
                "emeraldstreet:emeraldstreet/story/arc.json", storyJson("COAL", "end_a", "end_b"))));
        assertTrue(valid.complete());
        assertEquals(1, valid.companies().size());
        assertEquals("COAL", valid.companies().getFirst().ticker());
        assertEquals(1, valid.events().size());
        assertEquals(1, valid.stories().size());

        // Duplicate ticker marks load incomplete.
        CompanyCatalog.Loaded dupTicker = CompanyCatalog.load(resources(Map.of(
                "emeraldstreet:emeraldstreet/company/one.json", companyJson("COAL", true),
                "emeraldstreet:emeraldstreet/company/two.json", companyJson("COAL", true))));
        assertFalse(dupTicker.complete());

        // Duplicate PATH_ONLY event across namespaces marks load incomplete.
        CompanyCatalog.Loaded dupEvent = CompanyCatalog.load(resources(Map.of(
                "emeraldstreet:emeraldstreet/company/one.json", companyJson("COAL", true),
                "emeraldstreet:emeraldstreet/event/same.json", "{\"ticker\":\"COAL\",\"magnitude\":0.10,\"wordings\":1}",
                "addon:emeraldstreet/event/same.json", "{\"ticker\":\"COAL\",\"magnitude\":-0.10,\"wordings\":1}")));
        assertFalse(dupEvent.complete());

        // Colliding story headline IDs (`story_<id>` / `story_<id>_<ending>`) mark load incomplete.
        CompanyCatalog.Loaded collidingStory = CompanyCatalog.load(resources(Map.of(
                "emeraldstreet:emeraldstreet/company/one.json", companyJson("COAL", true),
                "emeraldstreet:emeraldstreet/story/foo.json", storyJson("COAL", "bar_baz", "other"),
                "emeraldstreet:emeraldstreet/story/foo_bar.json", storyJson("COAL", "baz", "other2"))));
        assertFalse(collidingStory.complete());

        // >64 enabled companies truncates to 64 and marks load incomplete.
        Map<String, String> many = new LinkedHashMap<>();
        for (int i = 0; i < 65; i++) {
            String ticker = String.format("C%03d", i);
            many.put("emeraldstreet:emeraldstreet/company/c" + i + ".json", companyJson(ticker, true));
        }
        CompanyCatalog.Loaded overflow = CompanyCatalog.load(resources(many));
        assertFalse(overflow.complete());
        assertEquals(64, overflow.companies().size());

        // No enabled companies -> incomplete.
        CompanyCatalog.Loaded empty = CompanyCatalog.load(resources(Map.of(
                "emeraldstreet:emeraldstreet/company/disabled.json", companyJson("GONE", false))));
        assertFalse(empty.complete());
    }

    @Test
    void traderCatalogValidatesUniqueNamesAndCompleteness() {
        TraderCatalog.Loaded valid = TraderCatalog.load(resources(Map.of(
                "emeraldstreet:emeraldstreet/trader/agatha.json", "{\"name\":\"Agatha Ledgerwood\",\"personality\":\"value_investor\"}")));
        assertTrue(valid.complete());
        assertEquals(1, valid.profiles().size());
        assertEquals("Agatha Ledgerwood", valid.profiles().get("emeraldstreet:agatha").name());

        TraderCatalog.Loaded duplicateName = TraderCatalog.load(resources(Map.of(
                "emeraldstreet:emeraldstreet/trader/a.json", "{\"name\":\"Agatha Ledgerwood\",\"personality\":\"value_investor\"}",
                "emeraldstreet:emeraldstreet/trader/b.json", "{\"name\":\"Agatha Ledgerwood\",\"personality\":\"trend_chaser\"}")));
        assertFalse(duplicateName.complete());
        assertEquals(1, duplicateName.profiles().size());

        TraderCatalog.Loaded malformed = TraderCatalog.load(resources(Map.of(
                "emeraldstreet:emeraldstreet/trader/bad.json", "{invalid")));
        assertFalse(malformed.complete());

        TraderCatalog.Loaded empty = TraderCatalog.load(resources(Map.of()));
        assertTrue(empty.complete());
        assertTrue(empty.profiles().isEmpty());
    }

    @Test
    void luxuryCatalogLoadsValidItemsCoversAndSkipsInvalidFilesWithoutBreakingOthers() {
        DynamicOps<JsonElement> ops = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
                .createSerializationContext(JsonOps.INSTANCE);

        Map<String, String> files = new LinkedHashMap<>();
        files.put("emeraldstreet:emeraldstreet/luxury/valid_policy.json", """
                {
                  "maker": "RAID",
                  "price": 60,
                  "weekly": 10,
                  "christen": "emeraldstreet.item.christen.yacht",
                  "cover": {
                    "settlements": [
                      { "lost": ["minecraft:diamond_sword"], "paid": "minecraft:wooden_sword" }
                    ],
                    "otherwise": "minecraft:bread"
                  },
                  "items": [
                    { "id": "minecraft:emerald", "count": 2 }
                  ]
                }
                """);
        files.put("emeraldstreet:emeraldstreet/luxury/non_weekly_cover.json", """
                {
                  "maker": "RAID",
                  "price": 40,
                  "cover": {
                    "settlements": [],
                    "otherwise": "minecraft:bread"
                  },
                  "items": [
                    { "id": "minecraft:emerald", "count": 1 }
                  ]
                }
                """);
        files.put("emeraldstreet:emeraldstreet/luxury/oversized_stack.json", """
                {
                  "maker": "RAID",
                  "price": 10,
                  "items": [
                    { "id": "minecraft:diamond_sword", "count": 2 }
                  ]
                }
                """);
        files.put("emeraldstreet:emeraldstreet/luxury/bad_json.json", "{");

        LuxuryCatalog.Loaded loaded = LuxuryCatalog.load(resources(files), ops);
        assertEquals(1, loaded.luxuries().size());
        assertEquals("emeraldstreet:valid_policy", loaded.luxuries().getFirst().id());
        assertEquals("emeraldstreet.item.christen.yacht", loaded.christenings().get("emeraldstreet:valid_policy"));
        assertTrue(loaded.covers().containsKey("emeraldstreet:valid_policy"));
        assertEquals(2, loaded.items().get("emeraldstreet:valid_policy").getFirst().getCount());

        // MAX_LUXURIES (64) cap leaves excess files unsold.
        Map<String, String> many = new LinkedHashMap<>();
        for (int i = 0; i < 66; i++) {
            many.put(String.format("emeraldstreet:emeraldstreet/luxury/item_%02d.json", i), """
                    {
                      "maker": "BAKE",
                      "price": 5,
                      "items": [ { "id": "minecraft:emerald", "count": 1 } ]
                    }
                    """);
        }
        LuxuryCatalog.Loaded capped = LuxuryCatalog.load(resources(many), ops);
        assertEquals(64, capped.luxuries().size());
    }

    private static String companyJson(String ticker, boolean enabled) {
        return """
                {
                  "ticker": "%s",
                  "name": "emeraldstreet.company.test",
                  "enabled": %s,
                  "start_price": 5.0,
                  "volatility": 0.01,
                  "beta": 0.3,
                  "activity_target": 16,
                  "dividend": 0.002,
                  "activity": []
                }
                """.formatted(ticker, enabled);
    }

    private static String storyJson(String ticker, String endingOne, String endingTwo) {
        return """
                {
                  "ticker": "%s",
                  "opening": 0.03,
                  "days": [2, 4],
                  "endings": [
                    { "id": "%s", "weight": 1, "magnitude": 0.10 },
                    { "id": "%s", "weight": 1, "magnitude": -0.10 }
                  ]
                }
                """.formatted(ticker, endingOne, endingTwo);
    }

    private static ResourceManager resources(Map<String, String> entries) {
        Map<Identifier, String> parsed = new LinkedHashMap<>();
        entries.forEach((id, body) -> parsed.put(Identifier.parse(id), body));
        return (ResourceManager) Proxy.newProxyInstance(
                CatalogTest.class.getClassLoader(),
                new Class<?>[]{ResourceManager.class},
                (proxy, method, args) -> {
                    if ("listResources".equals(method.getName()) && args != null && args.length == 2) {
                        String folder = (String) args[0];
                        ResourceManager.Selector filter = (ResourceManager.Selector) args[1];
                        String prefix = folder + "/";
                        Map<Identifier, Resource> result = new LinkedHashMap<>();
                        for (Map.Entry<Identifier, String> entry : parsed.entrySet()) {
                            Identifier id = entry.getKey();
                            if (id.getPath().startsWith(prefix) && filter.isIncluded(id)) {
                                byte[] bytes = entry.getValue().getBytes(StandardCharsets.UTF_8);
                                IoSupplier<InputStream> stream = () -> new ByteArrayInputStream(bytes);
                                result.put(id, new Resource((PackResources) null, stream));
                            }
                        }
                        return result;
                    }
                    throw new UnsupportedOperationException("Unexpected ResourceManager call: " + method.getName());
                });
    }
}
