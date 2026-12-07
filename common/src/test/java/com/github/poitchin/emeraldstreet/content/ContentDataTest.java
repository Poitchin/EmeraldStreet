package com.github.poitchin.emeraldstreet.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.network.ClubMembers;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

/** Guardrail tests for block loot tables, reflection touchpoints, block transforms and client-scoped club state. */
class ContentDataTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /**
     * Every block loot table decodes with MC 26.3's {@link LootTable#DIRECT_CODEC}, uses no legacy {@code conditions} arrays,
     * and every non-empty pool carries a decoded {@code condition} (such as {@code survives_explosion}).
     */
    @Test
    void everyBlockLootTableParsesWithMinecraft263CodecAndHasConditions() throws Exception {
        Path folder = Path.of(Objects.requireNonNull(
                ContentDataTest.class.getResource("/data/emeraldstreet/loot_table/blocks")).toURI());
        List<Path> files;
        try (Stream<Path> listed = Files.list(folder)) {
            files = listed.filter(path -> path.toString().endsWith(".json")).sorted().toList();
        }
        assertFalse(files.isEmpty());
        Field poolsField = LootTable.class.getDeclaredField("pools");
        poolsField.setAccessible(true);
        Field conditionField = LootPool.class.getDeclaredField("condition");
        conditionField.setAccessible(true);

        for (Path file : files) {
            String name = file.getFileName().toString();
            JsonObject raw = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            for (JsonElement pool : raw.getAsJsonArray("pools")) {
                assertFalse(pool.getAsJsonObject().has("conditions"),
                        name + " still uses pre-26.3 'conditions' array instead of 'condition'");
            }
            // Mod items and components aren't registered in BuiltInRegistries during unit tests; verify their IDs against
            // ModContent and substitute vanilla stand-ins so LootTable.DIRECT_CODEC validates the entire 26.3 schema.
            JsonObject normalized = substituteModIds(raw.deepCopy(), name, modIds());
            DataResult<LootTable> parsed = LootTable.DIRECT_CODEC.parse(JsonOps.INSTANCE, normalized);
            assertTrue(parsed.isSuccess(), name + " failed to decode: " + parsed.error().map(DataResult.Error::message).orElse(""));
            @SuppressWarnings("unchecked")
            List<LootPool> pools = (List<LootPool>) poolsField.get(parsed.getOrThrow());
            for (LootPool pool : pools) {
                Object condition = conditionField.get(pool);
                assertNotNull(condition, name + " pool decoded with null condition");
                assertFalse(condition instanceof Optional<?> opt && opt.isEmpty(),
                        name + " pool decoded with empty condition (survives_explosion was ignored)");
            }
        }
    }

    private static java.util.Set<String> modIds() throws IllegalAccessException {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Field field : ModContent.class.getFields()) {
            if (field.getType() == Identifier.class && java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                ids.add(field.get(null).toString());
            }
        }
        return ids;
    }

    private static JsonObject substituteModIds(JsonObject root, String name, java.util.Set<String> knownIds) {
        for (JsonElement poolEl : root.getAsJsonArray("pools")) {
            JsonObject pool = poolEl.getAsJsonObject();
            if (!pool.has("entries")) {
                continue;
            }
            for (JsonElement entryEl : pool.getAsJsonArray("entries")) {
                JsonObject entry = entryEl.getAsJsonObject();
                if (entry.has("name") && entry.get("name").getAsString().startsWith("emeraldstreet:")) {
                    String id = entry.get("name").getAsString();
                    assertTrue(knownIds.contains(id), name + " names unknown mod item " + id);
                    entry.addProperty("name", "minecraft:stone");
                }
                if (entry.has("modifier")) {
                    JsonObject mod = entry.getAsJsonObject("modifier");
                    if (mod.has("include")) {
                        JsonArray include = mod.getAsJsonArray("include");
                        for (int i = 0; i < include.size(); i++) {
                            if (include.get(i).getAsString().startsWith("emeraldstreet:")) {
                                String id = include.get(i).getAsString();
                                assertTrue(knownIds.contains(id), name + " names unknown mod component " + id);
                                include.set(i, new JsonPrimitive("minecraft:custom_name"));
                            }
                        }
                    }
                }
            }
        }
        return root;
    }

    /**
     * Every chest loot table decodes with MC 26.3's {@link LootTable#DIRECT_CODEC}, uses no legacy {@code conditions} or
     * {@code functions} arrays, and names only real vanilla items (or mod items).
     */
    @Test
    void everyChestLootTableParsesWithMinecraft263Codec() throws Exception {
        Path folder = Path.of(Objects.requireNonNull(
                ContentDataTest.class.getResource("/data/emeraldstreet/loot_table/chests")).toURI());
        List<Path> files;
        try (Stream<Path> listed = Files.list(folder)) {
            files = listed.filter(path -> path.toString().endsWith(".json")).sorted().toList();
        }
        assertFalse(files.isEmpty());
        for (Path file : files) {
            String name = file.getFileName().toString();
            JsonObject raw = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            for (JsonElement poolEl : raw.getAsJsonArray("pools")) {
                JsonObject pool = poolEl.getAsJsonObject();
                assertFalse(pool.has("conditions"), name + " uses legacy 'conditions' array instead of 'condition'");
                for (JsonElement entryEl : pool.getAsJsonArray("entries")) {
                    JsonObject entry = entryEl.getAsJsonObject();
                    assertFalse(entry.has("functions"), name + " uses legacy 'functions' array instead of 'modifier'");
                    assertFalse(entry.has("conditions"), name + " uses legacy 'conditions' array instead of 'condition'");
                    if (entry.has("name")) {
                        String id = entry.get("name").getAsString();
                        if (!id.startsWith(Constants.MOD_ID + ":")) {
                            assertTrue(BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)), name + " names no item " + id);
                        }
                    }
                }
            }
            JsonObject normalized = substituteModIds(raw.deepCopy(), name, modIds());
            DataResult<LootTable> parsed = LootTable.DIRECT_CODEC.parse(JsonOps.INSTANCE, normalized);
            assertTrue(parsed.isSuccess(), name + " failed to decode: " + parsed.error().map(DataResult.Error::message).orElse(""));
        }
    }

    /** {@link VillageExchange} reflects on two vanilla fields; fail fast if a Minecraft upgrade renames them. */
    @Test
    void villageExchangeReflectionFieldsExist() throws NoSuchFieldException {
        assertNotNull(StructureTemplatePool.class.getDeclaredField("templates"));
        assertNotNull(SinglePoolElement.class.getDeclaredField("processors"));
    }

    /**
     * Each village style's Exchange is written, names only blocks the game has (a misspelt block in a structure palette would place
     * as air), and joins that style's own streets and villagers.
     */
    @Test
    void everyVillageStyleHasAnExchangeOfRealBlocks() throws Exception {
        java.util.Set<String> knownIds = modIds();
        for (VillageExchange.Style style : VillageExchange.STYLES) {
            Identifier piece = Identifier.parse(style.piece());
            String file = "/data/" + piece.getNamespace() + "/structure/" + piece.getPath() + ".nbt";
            CompoundTag root;
            try (InputStream in = ContentDataTest.class.getResourceAsStream(file)) {
                assertNotNull(in, file);
                root = NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
            }
            ListTag palette = root.getListOrEmpty("palette");
            assertFalse(palette.isEmpty(), file);
            java.util.Set<String> ids = new java.util.HashSet<>();
            for (int i = 0; i < palette.size(); i++) {
                String id = palette.getCompoundOrEmpty(i).getStringOr("id", "");
                ids.add(id);
                if (id.startsWith(Constants.MOD_ID + ":")) {
                    assertTrue(knownIds.contains(id), file + " names unknown mod block " + id);
                } else {
                    assertTrue(BuiltInRegistries.BLOCK.containsKey(Identifier.parse(id)), file + " names no block " + id);
                }
            }
            for (String required : List.of("emeraldstreet:trading_terminal", "emeraldstreet:trading_bell",
                    "emeraldstreet:ticker_tape", "emeraldstreet:office_desk",
                    "emeraldstreet:name_plaque")) {
                assertTrue(ids.contains(required), file + " is missing " + required);
            }
            assertFalse(ids.contains("minecraft:ladder"), file + " still uses ladders instead of the central spiral stair");
            ListTag blocks = root.getListOrEmpty("blocks");
            int jigsaws = 0;
            int lootChests = 0;
            for (int i = 0; i < blocks.size(); i++) {
                CompoundTag nbt = blocks.getCompoundOrEmpty(i).getCompoundOrEmpty("nbt");
                String id = nbt.getStringOr("id", "");
                if (id.equals("minecraft:jigsaw")) {
                    String pool = nbt.getStringOr("pool", "");
                    assertTrue(pool.equals("minecraft:village/" + style.name() + "/streets")
                            || pool.equals("minecraft:village/" + style.name() + "/villagers"), file + " joins " + pool);
                    jigsaws++;
                } else if (id.equals("minecraft:chest")) {
                    String table = nbt.getStringOr("LootTable", "");
                    assertTrue(table.equals("emeraldstreet:chests/exchange"), file + " chest has loot table " + table);
                    Identifier tableId = Identifier.parse(table);
                    assertNotNull(ContentDataTest.class.getResource(
                            "/data/" + tableId.getNamespace() + "/loot_table/" + tableId.getPath() + ".json"),
                            file + " references missing loot table " + table);
                    lootChests++;
                }
            }
            assertTrue(jigsaws == 2, file + " has " + jigsaws + " jigsaws, not 2");
            assertTrue(lootChests >= 1, file + " has no chest with an Exchange loot table");
        }
    }

    /** {@link ClubMark}'s client member set belongs to the connection it came on and clears on disconnect or server switch. */
    @Test
    void clubMarkClientStateIsScopedToConnection() {
        Supplier<Object> previous = ClubMark.clientConnection;
        try {
            Object serverA = new Object();
            Object serverB = new Object();
            Object[] current = {serverA};
            ClubMark.clientConnection = () -> current[0];
            UUID member = new UUID(10, 20);
            ClubMark.received(new ClubMembers(List.of(member)));
            assertTrue(ClubMark.memberOnClient(member), "member is marked on the server that sent it");
            current[0] = null;
            assertFalse(ClubMark.memberOnClient(member), "cleared on disconnect");
            current[0] = serverB;
            assertFalse(ClubMark.memberOnClient(member), "not carried onto another server");
        } finally {
            ClubMark.clientConnection = previous;
        }
    }

    /** Rotating or mirroring an {@link OfficeDeskBlock} moves each side's join round with the piece. */
    @Test
    void officeDeskRotateAndMirrorTransformJoinSides() {
        // A state with only the desk's four sides, on a vanilla block, as the desk itself needs an unfrozen block registry.
        StateDefinition<Block, BlockState> sides = new StateDefinition.Builder<Block, BlockState>(Blocks.STONE)
                .add(OfficeDeskBlock.NORTH, OfficeDeskBlock.EAST, OfficeDeskBlock.SOUTH, OfficeDeskBlock.WEST)
                .create(Block::defaultBlockState, BlockState::new);
        BlockState joinedNorthTopEast = sides.any()
                .setValue(OfficeDeskBlock.NORTH, OfficeDeskBlock.Join.JOINED)
                .setValue(OfficeDeskBlock.EAST, OfficeDeskBlock.Join.TOP)
                .setValue(OfficeDeskBlock.SOUTH, OfficeDeskBlock.Join.NONE)
                .setValue(OfficeDeskBlock.WEST, OfficeDeskBlock.Join.NONE);

        BlockState cw90 = OfficeDeskBlock.rotateSides(joinedNorthTopEast, Rotation.CLOCKWISE_90);
        assertEquals(OfficeDeskBlock.Join.JOINED, cw90.getValue(OfficeDeskBlock.EAST));
        assertEquals(OfficeDeskBlock.Join.TOP, cw90.getValue(OfficeDeskBlock.SOUTH));
        assertEquals(OfficeDeskBlock.Join.NONE, cw90.getValue(OfficeDeskBlock.NORTH));

        BlockState ccw90 = OfficeDeskBlock.rotateSides(joinedNorthTopEast, Rotation.COUNTERCLOCKWISE_90);
        assertEquals(OfficeDeskBlock.Join.JOINED, ccw90.getValue(OfficeDeskBlock.WEST));
        assertEquals(OfficeDeskBlock.Join.TOP, ccw90.getValue(OfficeDeskBlock.NORTH));
        assertEquals(OfficeDeskBlock.Join.NONE, ccw90.getValue(OfficeDeskBlock.EAST));

        BlockState rot180 = OfficeDeskBlock.rotateSides(joinedNorthTopEast, Rotation.CLOCKWISE_180);
        assertEquals(OfficeDeskBlock.Join.JOINED, rot180.getValue(OfficeDeskBlock.SOUTH));
        assertEquals(OfficeDeskBlock.Join.TOP, rot180.getValue(OfficeDeskBlock.WEST));
        assertEquals(OfficeDeskBlock.Join.NONE, rot180.getValue(OfficeDeskBlock.NORTH));

        BlockState mirroredLR = OfficeDeskBlock.mirrorSides(joinedNorthTopEast, Mirror.LEFT_RIGHT);
        assertEquals(OfficeDeskBlock.Join.JOINED, mirroredLR.getValue(OfficeDeskBlock.SOUTH));
        assertEquals(OfficeDeskBlock.Join.TOP, mirroredLR.getValue(OfficeDeskBlock.EAST));
        assertEquals(OfficeDeskBlock.Join.NONE, mirroredLR.getValue(OfficeDeskBlock.NORTH));

        BlockState mirroredFB = OfficeDeskBlock.mirrorSides(joinedNorthTopEast, Mirror.FRONT_BACK);
        assertEquals(OfficeDeskBlock.Join.JOINED, mirroredFB.getValue(OfficeDeskBlock.NORTH));
        assertEquals(OfficeDeskBlock.Join.TOP, mirroredFB.getValue(OfficeDeskBlock.WEST));
        assertEquals(OfficeDeskBlock.Join.NONE, mirroredFB.getValue(OfficeDeskBlock.EAST));
    }

    /** Breaking a trophy copies both its engraving and rarity back onto the dropped item. */
    @Test
    void employeeTrophyLootPreservesKeepsakeAndRarity() throws Exception {
        JsonObject raw = readJsonResource("/data/emeraldstreet/loot_table/blocks/employee_trophy.json");
        JsonArray include = raw.getAsJsonArray("pools")
                .get(0).getAsJsonObject()
                .getAsJsonArray("entries")
                .get(0).getAsJsonObject()
                .getAsJsonObject("modifier")
                .getAsJsonArray("include");
        Set<String> copied = new HashSet<>();
        include.forEach(el -> copied.add(el.getAsString()));
        assertTrue(copied.contains("emeraldstreet:keepsake"), "trophy loot must preserve emeraldstreet:keepsake");
        assertTrue(copied.contains("minecraft:rarity"), "trophy loot must preserve minecraft:rarity");
    }

    /** Every recipe names real items and has a matching Recipe Book unlock advancement with valid triggers. */
    @Test
    void everyRecipeIsValidAndHasAnUnlockAdvancement() throws Exception {
        Set<String> knownModIds = modIds();
        Path recipesDir = resourceDir("/data/emeraldstreet/recipe");
        List<Path> recipeFiles = listJsonFiles(recipesDir, false);
        assertFalse(recipeFiles.isEmpty());

        Set<String> recipeIds = new HashSet<>();
        for (Path file : recipeFiles) {
            String recipeName = file.getFileName().toString().replaceFirst("\\.json$", "");
            String recipeId = Constants.MOD_ID + ":" + recipeName;
            recipeIds.add(recipeId);
            JsonObject recipe = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            String resultId = recipe.getAsJsonObject("result").get("id").getAsString();
            assertItemExists(resultId, knownModIds, file.getFileName().toString());
            if (recipe.has("key")) {
                for (Map.Entry<String, JsonElement> entry : recipe.getAsJsonObject("key").entrySet()) {
                    assertIngredientValid(entry.getValue(), knownModIds, file.getFileName().toString());
                }
            }
            if (recipe.has("ingredients")) {
                for (JsonElement ing : recipe.getAsJsonArray("ingredients")) {
                    assertIngredientValid(ing, knownModIds, file.getFileName().toString());
                }
            }
        }

        Path advDir = resourceDir("/data/emeraldstreet/advancement/recipes");
        List<Path> advFiles = listJsonFiles(advDir, true);
        Set<String> unlockedRecipes = new HashSet<>();
        boolean checkedWalletTriggers = false;
        for (Path file : advFiles) {
            String rel = advDir.relativize(file).toString();
            JsonObject adv = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            JsonArray rewards = adv.getAsJsonObject("rewards").getAsJsonArray("recipes");
            for (JsonElement reward : rewards) {
                unlockedRecipes.add(reward.getAsString());
            }
            JsonObject criteria = adv.getAsJsonObject("criteria");
            for (Map.Entry<String, JsonElement> criterion : criteria.entrySet()) {
                JsonObject c = criterion.getValue().getAsJsonObject();
                if (!"minecraft:inventory_changed".equals(c.get("trigger").getAsString())) {
                    continue;
                }
                for (JsonElement matcher : c.getAsJsonObject("conditions").getAsJsonArray("items")) {
                    JsonArray items = matcher.getAsJsonObject().getAsJsonArray("items");
                    Set<String> triggerItems = new HashSet<>();
                    for (JsonElement itemEl : items) {
                        String id = itemEl.getAsString();
                        assertItemExists(id, knownModIds, rel);
                        triggerItems.add(id);
                    }
                    if (file.getFileName().toString().equals("wallet.json")) {
                        assertTrue(triggerItems.containsAll(List.of(
                                "emeraldstreet:bank_card",
                                "emeraldstreet:emerald_club_card",
                                "emeraldstreet:gift_card",
                                "emeraldstreet:coupon")),
                                "wallet unlock must trigger on all card, gift card, and coupon items: " + triggerItems);
                        checkedWalletTriggers = true;
                    }
                }
            }
        }
        assertTrue(checkedWalletTriggers, "missing wallet recipe advancement");
        for (String recipeId : recipeIds) {
            assertTrue(unlockedRecipes.contains(recipeId), "missing unlock advancement for recipe " + recipeId);
        }
    }

    /** Every Banker trade references real items/tags, is bounded, and cannot loop emeralds under worst-case discounts. */
    @Test
    void everyBankerTradeIsValidAndCannotLoopEmeralds() throws Exception {
        Set<String> knownModIds = modIds();
        record Trade(String name, String wantsId, int wantsCount, String givesId, int givesCount, double discount) { }
        List<Trade> allTrades = new java.util.ArrayList<>();

        for (int level = 1; level <= 5; level++) {
            JsonObject set = readJsonResource("/data/emeraldstreet/trade_set/banker/level_" + level + ".json");
            assertEquals("#emeraldstreet:banker/level_" + level, set.get("trades").getAsString());

            JsonObject tag = readJsonResource("/data/emeraldstreet/tags/villager_trade/banker/level_" + level + ".json");
            JsonArray values = tag.getAsJsonArray("values");
            assertFalse(values.isEmpty(), "empty banker level_" + level + " tag");
            for (JsonElement value : values) {
                Identifier tradeId = Identifier.parse(value.getAsString());
                assertEquals(Constants.MOD_ID, tradeId.getNamespace());
                String tradePath = "/data/emeraldstreet/villager_trade/" + tradeId.getPath() + ".json";
                JsonObject tradeJson = readJsonResource(tradePath);
                JsonObject wants = tradeJson.getAsJsonObject("wants");
                JsonObject gives = tradeJson.getAsJsonObject("gives");
                String wantsId = wants.get("id").getAsString();
                String givesId = gives.get("id").getAsString();
                int wantsCount = wants.has("count") ? wants.get("count").getAsInt() : 1;
                int givesCount = gives.has("count") ? gives.get("count").getAsInt() : 1;
                int maxUses = tradeJson.get("max_uses").getAsInt();
                double discount = tradeJson.get("reputation_discount").getAsDouble();

                assertItemExists(wantsId, knownModIds, tradePath);
                assertItemExists(givesId, knownModIds, tradePath);
                // A second cost, as the handbook's book: it only makes a trade dearer, so the loop check below can leave it out.
                if (tradeJson.has("additional_wants")) {
                    JsonObject also = tradeJson.getAsJsonObject("additional_wants");
                    assertItemExists(also.get("id").getAsString(), knownModIds, tradePath);
                    assertTrue(!also.has("count") || also.get("count").getAsInt() > 0, tradePath);
                }
                assertTrue(wantsCount > 0 && givesCount > 0 && maxUses > 0 && discount >= 0.0, tradePath);
                allTrades.add(new Trade(tradePath, wantsId, wantsCount, givesId, givesCount, discount));
            }
        }

        // Worst-case villager discount: 1 cure (-25 major + -100 minor -> 125 reputation) + Hero of the Village V (-55%).
        Map<String, Double> bestEmeraldYieldPerUnit = new HashMap<>();
        bestEmeraldYieldPerUnit.put("minecraft:emerald", 1.0);
        // Vanilla cured + HotV V comparables for items converted back at vanilla villagers:
        // Cleric: 1 gold_ingot -> 1 emerald; 1 gold_block = 9 gold_ingots -> 9 emeralds.
        bestEmeraldYieldPerUnit.put("minecraft:gold_ingot", 1.0);
        bestEmeraldYieldPerUnit.put("minecraft:gold_block", 9.0);
        // Librarian: 24 paper -> 1 emerald discounted by cure (floor(24*0.05)=1) + HotV V -> 10 paper/em,
        // or multiple cures down to 1..5 paper -> 1 emerald (test checks 5 paper -> 1 emerald floor = 0.2/paper).
        bestEmeraldYieldPerUnit.put("minecraft:paper", 0.2);

        for (Trade t : allTrades) {
            if ("minecraft:emerald".equals(t.givesId())) {
                int curedMinCost = discountedVillagerCost(t.wantsCount(), t.discount());
                double yieldPerUnit = (double) t.givesCount() / curedMinCost;
                bestEmeraldYieldPerUnit.merge(t.wantsId(), yieldPerUnit, Math::max);
            }
        }
        // Propagate 1 gold_block <-> 9 gold_ingot equivalence.
        bestEmeraldYieldPerUnit.merge("minecraft:gold_block", bestEmeraldYieldPerUnit.get("minecraft:gold_ingot") * 9.0, Math::max);

        for (Trade t : allTrades) {
            if (!"minecraft:emerald".equals(t.wantsId())) {
                continue;
            }
            int minEmeraldCost = discountedVillagerCost(t.wantsCount(), t.discount());
            double sellBackYield = bestEmeraldYieldPerUnit.getOrDefault(t.givesId(), 0.0) * t.givesCount();
            assertTrue(sellBackYield < minEmeraldCost,
                    t.name() + " buys " + t.givesCount() + "x " + t.givesId() + " for min " + minEmeraldCost
                            + " emeralds, which can sell back for " + sellBackYield + " emeralds");
        }
    }

    private static int discountedVillagerCost(int baseCount, double reputationDiscount) {
        int afterCure = baseCount - (int) Math.floor(125.0 * reputationDiscount);
        int afterHotv5 = afterCure - (int) Math.floor(baseCount * 0.55);
        return Math.max(1, afterHotv5);
    }

    /**
     * {@link OfficeChair} sets its sitter down front, right, left or back (preferring floored spaces), and every Exchange has a chair
     * standing in the open on a floor, with somewhere to get up to.
     */
    @Test
    void officeChairDismountPrefersOpenFlooredSideAndWorksInEveryExchange() throws Exception {
        BlockPos chair = new BlockPos(5, 10, 5);
        Set<BlockPos> blocked = new HashSet<>();
        Set<BlockPos> noFloor = new HashSet<>();
        java.util.function.Predicate<BlockPos> isOpen = pos -> !blocked.contains(pos);
        java.util.function.Predicate<BlockPos> hasFloor = pos -> !blocked.contains(pos) && !noFloor.contains(pos);

        // Front open with floor -> chooses front.
        assertEquals(Optional.of(chair.north()), OfficeChair.dismountCandidate(chair, Direction.NORTH, isOpen, hasFloor));

        // Front blocked -> chooses right (east for NORTH).
        blocked.add(chair.north());
        assertEquals(Optional.of(chair.east()), OfficeChair.dismountCandidate(chair, Direction.NORTH, isOpen, hasFloor));

        // Right has no floor while left has a floor -> prefers left (floored).
        noFloor.add(chair.east().below());
        assertEquals(Optional.of(chair.west()), OfficeChair.dismountCandidate(chair, Direction.NORTH, isOpen, hasFloor));

        // Left also blocked -> chooses back (south), floored.
        blocked.add(chair.west());
        assertEquals(Optional.of(chair.south()), OfficeChair.dismountCandidate(chair, Direction.NORTH, isOpen, hasFloor));

        // Back also blocked -> falls back to open-but-unfloored right.
        blocked.add(chair.south());
        assertEquals(Optional.of(chair.east()), OfficeChair.dismountCandidate(chair, Direction.NORTH, isOpen, hasFloor));

        // All 4 blocked -> empty.
        blocked.add(chair.east());
        assertEquals(Optional.empty(), OfficeChair.dismountCandidate(chair, Direction.NORTH, isOpen, hasFloor));

        // Every chair across all 5 village Exchange structures stands in the open on a floor, with an open, floored dismount spot.
        for (VillageExchange.Style style : VillageExchange.STYLES) {
            Identifier piece = Identifier.parse(style.piece());
            String file = "/data/" + piece.getNamespace() + "/structure/" + piece.getPath() + ".nbt";
            CompoundTag root;
            try (InputStream in = ContentDataTest.class.getResourceAsStream(file)) {
                assertNotNull(in, file);
                root = NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
            }
            ListTag palette = root.getListOrEmpty("palette");
            ListTag blocks = root.getListOrEmpty("blocks");
            Map<BlockPos, String> worldBlocks = new HashMap<>();
            for (int i = 0; i < blocks.size(); i++) {
                CompoundTag entry = blocks.getCompoundOrEmpty(i);
                ListTag posTag = entry.getListOrEmpty("pos");
                BlockPos pos = new BlockPos(posTag.getIntOr(0, 0), posTag.getIntOr(1, 0), posTag.getIntOr(2, 0));
                CompoundTag stateTag = palette.getCompoundOrEmpty(entry.getIntOr("state", 0));
                worldBlocks.put(pos, stateTag.getStringOr("Name", stateTag.getStringOr("id", "")));
            }
            ListTag entities = root.getListOrEmpty("entities");
            int chairs = 0;
            for (int i = 0; i < entities.size(); i++) {
                CompoundTag entry = entities.getCompoundOrEmpty(i);
                CompoundTag nbt = entry.getCompoundOrEmpty("nbt");
                if (!"emeraldstreet:office_chair".equals(nbt.getStringOr("id", ""))) {
                    continue;
                }
                chairs++;
                ListTag posTag = entry.getListOrEmpty("blockPos");
                BlockPos placed = new BlockPos(posTag.getIntOr(0, 0), posTag.getIntOr(1, 0), posTag.getIntOr(2, 0));
                ListTag exact = entry.getListOrEmpty("pos");
                assertEquals(placed.getY(), exact.getDoubleOr(1, -1), 1.0E-6, file + " chair at " + placed + " isn't standing on its floor");
                assertTrue(isNonSolidInStructure(worldBlocks.getOrDefault(placed, "minecraft:air")), file + " chair at " + placed + " is in a block");
                assertTrue(isNonSolidInStructure(worldBlocks.getOrDefault(placed.above(), "minecraft:air")),
                        file + " chair at " + placed + " has its back in a block");
                assertFalse(isNonSolidInStructure(worldBlocks.getOrDefault(placed.below(), "minecraft:air")), file + " chair at " + placed + " has no floor");
                Direction facing = Direction.fromYRot(nbt.getListOrEmpty("Rotation").getFloatOr(0, 0.0F));
                Optional<BlockPos> candidate = OfficeChair.dismountCandidate(placed, facing,
                        pos -> isNonSolidInStructure(worldBlocks.getOrDefault(pos, "minecraft:air")),
                        pos -> !isNonSolidInStructure(worldBlocks.getOrDefault(pos, "minecraft:air")));
                assertTrue(candidate.isPresent(), file + " chair at " + placed + " facing " + facing + " has no open dismount spot");
            }
            assertEquals(1, chairs, file + " should have its one office chair");
        }
    }

    private static boolean isNonSolidInStructure(String id) {
        return id.isEmpty()
                || "minecraft:air".equals(id)
                || "minecraft:cave_air".equals(id)
                || "minecraft:void_air".equals(id)
                || "minecraft:wall_torch".equals(id)
                || "minecraft:torch".equals(id)
                || id.endsWith("_carpet")
                || "emeraldstreet:pinned_papers".equals(id)
                || "emeraldstreet:name_plaque".equals(id);
    }

    /** Every block, POI, and cover-exclusion tag has valid entries and names real mod IDs where namespaced to us. */
    @Test
    void everyTagNamesRealEntries() throws Exception {
        Set<String> knownModIds = modIds();
        List<String> tagPaths = List.of(
                "/data/minecraft/tags/block/mineable/axe.json",
                "/data/minecraft/tags/block/mineable/pickaxe.json",
                "/data/minecraft/tags/block/needs_stone_tool.json",
                "/data/minecraft/tags/point_of_interest_type/acquirable_job_site.json",
                "/data/emeraldstreet/tags/damage_type/excluded_from_cover/falling.json",
                "/data/emeraldstreet/tags/damage_type/excluded_from_cover/fire.json",
                "/data/emeraldstreet/tags/damage_type/excluded_from_cover/notch.json",
                "/data/emeraldstreet/tags/damage_type/excluded_from_cover/water.json");
        for (String tagPath : tagPaths) {
            JsonObject tag = readJsonResource(tagPath);
            JsonArray values = tag.getAsJsonArray("values");
            assertNotNull(values, tagPath + " missing values");
            assertFalse(values.isEmpty(), tagPath + " is empty");
            for (JsonElement el : values) {
                String val = el.getAsString();
                if (val.startsWith("emeraldstreet:")) {
                    assertTrue(knownModIds.contains(val), tagPath + " names unknown mod entry " + val);
                } else {
                    assertFalse(val.isBlank(), tagPath + " contains blank value");
                }
            }
        }
    }

    /** Every blockstate, item definition, model parent/texture, and sound entry resolves to an existing asset or lang subtitle. */
    @Test
    void everyBlockstateItemModelAndSoundAssetResolves() throws Exception {
        for (Path bs : listJsonFiles(resourceDir("/assets/emeraldstreet/blockstates"), false)) {
            JsonElement root = JsonParser.parseString(Files.readString(bs));
            collectStringProperty(root, "model").forEach(model -> assertModelExists(model, bs.getFileName().toString()));
        }
        for (Path itemDef : listJsonFiles(resourceDir("/assets/emeraldstreet/items"), false)) {
            JsonElement root = JsonParser.parseString(Files.readString(itemDef));
            collectStringProperty(root, "model").forEach(model -> assertModelExists(model, itemDef.getFileName().toString()));
        }
        for (Path modelFile : listJsonFiles(resourceDir("/assets/emeraldstreet/models"), true)) {
            JsonObject obj = JsonParser.parseString(Files.readString(modelFile)).getAsJsonObject();
            String name = modelFile.getFileName().toString();
            if (obj.has("parent")) {
                assertModelExists(obj.get("parent").getAsString(), name);
            }
            if (obj.has("textures")) {
                for (Map.Entry<String, JsonElement> tex : obj.getAsJsonObject("textures").entrySet()) {
                    String value = tex.getValue().getAsString();
                    if (value.startsWith("emeraldstreet:")) {
                        String path = value.substring("emeraldstreet:".length());
                        assertNotNull(ContentDataTest.class.getResource("/assets/emeraldstreet/textures/" + path + ".png"),
                                name + " references missing texture " + value);
                    }
                }
            }
        }

        JsonObject sounds = readJsonResource("/assets/emeraldstreet/sounds.json");
        JsonObject lang = readJsonResource("/assets/emeraldstreet/lang/en_us.json");
        for (ModSounds modSound : ModSounds.values()) {
            String key = modSound.id.getPath();
            assertTrue(sounds.has(key), "sounds.json missing ModSounds." + modSound.name() + " (" + key + ")");
            JsonObject entry = sounds.getAsJsonObject(key);
            String subtitle = entry.get("subtitle").getAsString();
            assertTrue(lang.has(subtitle), "en_us.json missing subtitle " + subtitle);
            for (JsonElement soundEl : entry.getAsJsonArray("sounds")) {
                if (soundEl.isJsonObject()) {
                    JsonObject sObj = soundEl.getAsJsonObject();
                    String type = sObj.has("type") ? sObj.get("type").getAsString() : "file";
                    String sName = sObj.get("name").getAsString();
                    if (!"event".equals(type) && sName.startsWith("emeraldstreet:")) {
                        String path = sName.substring("emeraldstreet:".length());
                        assertNotNull(ContentDataTest.class.getResource("/assets/emeraldstreet/sounds/" + path + ".ogg"),
                                "sounds.json entry " + key + " references missing ogg " + sName);
                    }
                }
            }
        }
    }

    /** Guardrail for Step 6 recipe & copy fixes so corrected tooltips, JEI text, and tab names don't regress. */
    @Test
    void correctedCopyAndBellRecipeStayAccurate() throws Exception {
        JsonObject bellRecipe = readJsonResource("/data/emeraldstreet/recipe/trading_bell.json");
        assertEquals("#minecraft:wooden_slabs", bellRecipe.getAsJsonObject("key").get("W").getAsString());

        JsonObject lang = readJsonResource("/assets/emeraldstreet/lang/en_us.json");
        assertTrue(lang.get("emeraldstreet.certificate.blank").getAsString().contains("Bank"));
        assertFalse(lang.get("emeraldstreet.certificate.blank").getAsString().contains("Market"));
        assertTrue(lang.get("jei.emeraldstreet.info.share_certificate").getAsString().contains("Bank"));
        assertFalse(lang.get("jei.emeraldstreet.info.share_certificate").getAsString().contains("Market"));
        assertFalse(lang.get("jei.emeraldstreet.info.newspaper").getAsString().contains("News app"));
        assertFalse(lang.get("jei.emeraldstreet.info.trading_bell").getAsString().contains("rung by hand"));
        String terminalJei = lang.get("jei.emeraldstreet.info.trading_terminal").getAsString();
        for (VillageExchange.Style style : VillageExchange.STYLES) {
            assertTrue(terminalJei.contains(style.name()), "JEI trading_terminal missing biome style " + style.name());
        }
        assertFalse(lang.get("emeraldstreet.status.insufficient_funds").getAsString().contains("Margin"));
        assertTrue(lang.get("emeraldstreet.status.insufficient_funds_margin").getAsString().contains("Margin"));
        for (Map.Entry<String, JsonElement> entry : lang.entrySet()) {
            assertFalse(entry.getValue().getAsString().contains("Boardroom"),
                    entry.getKey() + " still says Boardroom instead of Firm's Decisions");
        }
    }

    private static JsonObject readJsonResource(String path) throws Exception {
        try (InputStream in = ContentDataTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "missing resource " + path);
            return JsonParser.parseString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static Path resourceDir(String path) throws Exception {
        return Path.of(Objects.requireNonNull(ContentDataTest.class.getResource(path), "missing dir " + path).toURI());
    }

    private static List<Path> listJsonFiles(Path dir, boolean recursive) throws Exception {
        try (Stream<Path> walk = recursive ? Files.walk(dir) : Files.list(dir)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    private static void assertItemExists(String id, Set<String> knownModIds, String context) {
        if (id.startsWith("emeraldstreet:")) {
            assertTrue(knownModIds.contains(id), context + " names unknown mod item " + id);
        } else {
            assertTrue(BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)), context + " names no vanilla item " + id);
        }
    }

    private static void assertIngredientValid(JsonElement ing, Set<String> knownModIds, String context) {
        if (ing.isJsonPrimitive()) {
            String value = ing.getAsString();
            if (!value.startsWith("#")) {
                assertItemExists(value, knownModIds, context);
            }
        } else if (ing.isJsonArray()) {
            ing.getAsJsonArray().forEach(el -> assertIngredientValid(el, knownModIds, context));
        } else if (ing.isJsonObject()) {
            JsonObject obj = ing.getAsJsonObject();
            if (obj.has("item")) {
                assertItemExists(obj.get("item").getAsString(), knownModIds, context);
            }
        }
    }

    private static List<String> collectStringProperty(JsonElement el, String property) {
        List<String> found = new java.util.ArrayList<>();
        if (el.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : el.getAsJsonObject().entrySet()) {
                if (property.equals(entry.getKey()) && entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString()) {
                    found.add(entry.getValue().getAsString());
                } else {
                    found.addAll(collectStringProperty(entry.getValue(), property));
                }
            }
        } else if (el.isJsonArray()) {
            el.getAsJsonArray().forEach(child -> found.addAll(collectStringProperty(child, property)));
        }
        return found;
    }

    private static void assertModelExists(String model, String context) {
        if (model.startsWith("emeraldstreet:")) {
            String path = model.substring("emeraldstreet:".length());
            assertNotNull(ContentDataTest.class.getResource("/assets/emeraldstreet/models/" + path + ".json"),
                    context + " references missing model " + model);
        }
    }
}
