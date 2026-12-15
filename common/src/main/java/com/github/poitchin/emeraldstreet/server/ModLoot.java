package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.content.Coupon;
import com.github.poitchin.emeraldstreet.content.GiftCard;
import com.github.poitchin.emeraldstreet.content.ModContent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.SetComponentsFunction;
import net.minecraft.world.level.storage.loot.predicates.LootItemKilledByPlayerCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemRandomChanceCondition;

import java.util.List;
import java.util.function.Consumer;

/**
 * Adds gift cards and profession coupons to vanilla loot tables: zombie villagers (who never got to spend theirs), rare regular zombies,
 * village chests, pillager outposts and the chests and barrels of abandoned camps. Each loader hooks its own loot-table event and
 * forwards here.
 */
public final class ModLoot {
    /** The abandoned camps' chests and barrels (tents included), stocked like an outpost: a camp is somebody's lost belongings. */
    static final List<String> CAMP_TABLES = List.of(
            "chests/abandoned_camp_common_chest", "chests/abandoned_camp_secret_chest", "barrels/abandoned_camp_barrel");

    private ModLoot() {
    }

    /** Appends our loot pool to {@code tableId} if it is one of the vanilla tables that drops gift cards or coupons. */
    public static void modify(Identifier tableId, Consumer<LootPool.Builder> addPool) {
        if (!Identifier.DEFAULT_NAMESPACE.equals(tableId.getNamespace())) {
            return;
        }
        String path = tableId.getPath();
        if ("entities/zombie_villager".equals(path)) {
            addPool.accept(mobPool(0.10F, 4, 2, 1, new int[]{8, 16}, new int[]{6, 3}));
        } else if ("entities/zombie".equals(path)) {
            addPool.accept(mobPool(0.015F, 4, 2, 1, new int[]{8}, new int[]{6}));
        } else if (path.startsWith("chests/village/")) {
            addPool.accept(chestPool(0.18F, 4, 2, 1, new int[]{16, 24, 32}, new int[]{8, 6, 2}));
        } else if ("chests/pillager_outpost".equals(path) || CAMP_TABLES.contains(path)) {
            addPool.accept(chestPool(0.25F, 2, 2, 1, new int[]{16, 24, 32}, new int[]{10, 8, 4}));
        }
    }

    private static LootPool.Builder mobPool(float chance, int w25, int w50, int wExpired, int[] giftAmounts, int[] giftWeights) {
        LootPool.Builder pool = LootPool.lootPool()
                .when(LootItemKilledByPlayerCondition.killedByPlayer())
                .when(LootItemRandomChanceCondition.randomChance(chance));
        addEntries(pool, w25, w50, wExpired, giftAmounts, giftWeights);
        return pool;
    }

    private static LootPool.Builder chestPool(float chance, int w25, int w50, int wExpired, int[] giftAmounts, int[] giftWeights) {
        LootPool.Builder pool = LootPool.lootPool()
                .when(LootItemRandomChanceCondition.randomChance(chance));
        addEntries(pool, w25, w50, wExpired, giftAmounts, giftWeights);
        return pool;
    }

    private static void addEntries(LootPool.Builder pool, int w25, int w50, int wExpired, int[] giftAmounts, int[] giftWeights) {
        for (String shop : Coupon.SHOPS) {
            pool.add(LootItem.lootTableItem(ModContent.couponItem())
                    .setWeight(w25)
                    .apply(SetComponentsFunction.setComponent(ModContent.coupon(), new Coupon(shop, 25))));
            pool.add(LootItem.lootTableItem(ModContent.couponItem())
                    .setWeight(w50)
                    .apply(SetComponentsFunction.setComponent(ModContent.coupon(), new Coupon(shop, 50))));
            pool.add(LootItem.lootTableItem(ModContent.couponItem())
                    .setWeight(wExpired)
                    .apply(SetComponentsFunction.setComponent(ModContent.coupon(), new Coupon(shop, 50, true))));
        }
        for (int i = 0; i < giftAmounts.length; i++) {
            pool.add(LootItem.lootTableItem(ModContent.giftCardItem())
                    .setWeight(giftWeights[i])
                    .apply(SetComponentsFunction.setComponent(ModContent.giftCard(), GiftCard.full(giftAmounts[i]))));
        }
    }
}
