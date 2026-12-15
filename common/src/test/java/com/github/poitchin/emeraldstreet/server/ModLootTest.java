package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.content.TestContent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.storage.loot.LootPool;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Which vanilla loot tables get gift cards and coupons, and that the tables named still exist in the game. */
class ModLootTest {
    @BeforeAll
    static void content() {
        TestContent.register();
    }

    private static int poolsAddedTo(String namespace, String path) {
        List<LootPool.Builder> pools = new ArrayList<>();
        ModLoot.modify(Identifier.fromNamespaceAndPath(namespace, path), pools::add);
        return pools.size();
    }

    @Test
    void abandonedCampsChestsAndBarrelsHoldCardsAndCoupons() {
        for (String table : ModLoot.CAMP_TABLES) {
            assertNotNull(ModLootTest.class.getClassLoader().getResource("data/minecraft/loot_table/" + table + ".json"),
                    table + " is no longer one of the game's loot tables");
            assertEquals(1, poolsAddedTo("minecraft", table), table);
        }
    }

    @Test
    void theOtherSourcesStayAndUnrelatedTablesAreLeftAlone() {
        for (String table : List.of("chests/pillager_outpost", "chests/village/village_weaponsmith", "entities/zombie",
                "entities/zombie_villager")) {
            assertEquals(1, poolsAddedTo("minecraft", table), table);
        }
        assertEquals(0, poolsAddedTo("minecraft", "chests/desert_pyramid"));
        assertEquals(0, poolsAddedTo("othermod", "chests/abandoned_camp_common_chest"));
    }
}
