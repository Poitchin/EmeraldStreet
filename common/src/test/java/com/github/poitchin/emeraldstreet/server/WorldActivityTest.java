package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.market.Company;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.market.Market;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.stats.Stat;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Turns players' vanilla statistics into market activity deltas: baselines on join, weighted positive deltas on updates, pruning when
 * players leave, and resilience to unknown targets or reloads.
 */
class WorldActivityTest {
    private static final UUID ALICE = new UUID(51, 1);
    private static final UUID BOB = new UUID(51, 2);

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    @AfterEach
    void resetState() {
        WorldActivity.forget();
    }

    private static Exchange exchangeWith(Company... companies) {
        Exchange exchange = new Exchange(1L);
        exchange.syncCompanies(List.of(companies), true);
        return exchange;
    }

    @Test
    void firstReadSetsBaselineAndLaterPositiveDeltasAddWeightedActivityAcrossAllStatKinds() {
        Company quarry = new Company("QUAR", "Quarry", 10_000, 0.01, 1.0, 10.0, 0.0, List.of(
                new Company.Activity("mined", "minecraft:stone", 2.0),
                new Company.Activity("crafted", "minecraft:bread", 0.5),
                new Company.Activity("picked_up", "minecraft:iron_ingot", 1.5),
                new Company.Activity("used", "minecraft:torch", 0.25),
                new Company.Activity("killed", "minecraft:pillager", 3.0)
        ), true);
        Market market = exchangeWith(quarry).market();
        EntityType<?> pillager = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.withDefaultNamespace("pillager"));

        Map<Stat<?>, Integer> aliceStats = new HashMap<>();
        aliceStats.put(Stats.BLOCK_MINED.get(Blocks.STONE), 100);
        aliceStats.put(Stats.ITEM_CRAFTED.get(Items.BREAD), 10);
        aliceStats.put(Stats.ITEM_PICKED_UP.get(Items.IRON_INGOT), 4);
        aliceStats.put(Stats.ITEM_USED.get(Items.TORCH), 8);
        aliceStats.put(Stats.ENTITY_KILLED.get(pillager), 2);

        WorldActivity.collect(Map.of(ALICE, stat -> aliceStats.getOrDefault(stat, 0)), market);
        assertEquals(0.0, market.pendingActivity("QUAR"), 1e-9, "first sight only records the baseline");

        aliceStats.put(Stats.BLOCK_MINED.get(Blocks.STONE), 103);      // +3 * 2.0 = 6.0
        aliceStats.put(Stats.ITEM_CRAFTED.get(Items.BREAD), 14);       // +4 * 0.5 = 2.0
        aliceStats.put(Stats.ITEM_PICKED_UP.get(Items.IRON_INGOT), 2); // decreased -> clamped to 0
        aliceStats.put(Stats.ITEM_USED.get(Items.TORCH), 12);          // +4 * 0.25 = 1.0
        aliceStats.put(Stats.ENTITY_KILLED.get(pillager), 3);          // +1 * 3.0 = 3.0

        WorldActivity.collect(Map.of(ALICE, stat -> aliceStats.getOrDefault(stat, 0)), market);
        assertEquals(12.0, market.pendingActivity("QUAR"), 1e-9);
    }

    @Test
    void leavingPrunesPlayerAndResetRefreshesCompanySources() {
        Company wood = new Company("WOOD", "Lumber", 10_000, 0.01, 1.0, 10.0, 0.0, List.of(
                new Company.Activity("mined", "minecraft:oak_log", 1.0),
                new Company.Activity("bogus_stat", "minecraft:stone", 5.0),
                new Company.Activity("mined", "not a valid id", 5.0),
                new Company.Activity("mined", "minecraft:does_not_exist_ever", 5.0)
        ), true);
        Exchange exchange = exchangeWith(wood);
        Market market = exchange.market();

        Map<Stat<?>, Integer> bobStats = new HashMap<>();
        bobStats.put(Stats.BLOCK_MINED.get(Blocks.OAK_LOG), 50);
        WorldActivity.collect(Map.of(BOB, stat -> bobStats.getOrDefault(stat, 0)), market);

        // Bob goes offline (only empty Alice is online), pruning Bob's baseline.
        WorldActivity.collect(Map.of(ALICE, stat -> 0), market);

        // Bob comes back with higher stats: treated as a new baseline with no retrospective boost.
        bobStats.put(Stats.BLOCK_MINED.get(Blocks.OAK_LOG), 80);
        WorldActivity.collect(Map.of(BOB, stat -> bobStats.getOrDefault(stat, 0)), market);
        assertEquals(0.0, market.pendingActivity("WOOD"), 1e-9, "rejoining resets baseline");

        // Reload adds a new company; reset() causes its sources to be discovered cleanly.
        Company coal = new Company("COAL", "Coal", 10_000, 0.01, 1.0, 10.0, 0.0, List.of(
                new Company.Activity("mined", "minecraft:coal_ore", 2.0)
        ), true);
        exchange.syncCompanies(List.of(wood, coal), true);
        WorldActivity.reset();

        bobStats.put(Stats.BLOCK_MINED.get(Blocks.COAL_ORE), 10);
        WorldActivity.collect(Map.of(BOB, stat -> bobStats.getOrDefault(stat, 0)), market);
        assertEquals(0.0, market.pendingActivity("COAL"), 1e-9, "first collect after reset establishes new source baseline");

        bobStats.put(Stats.BLOCK_MINED.get(Blocks.COAL_ORE), 15);
        WorldActivity.collect(Map.of(BOB, stat -> bobStats.getOrDefault(stat, 0)), market);
        assertEquals(10.0, market.pendingActivity("COAL"), 1e-9);
    }
}
