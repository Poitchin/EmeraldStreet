package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.Purchase;
import com.github.poitchin.emeraldstreet.market.Luxury;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads what the Shop sells from {@code data/<namespace>/emeraldstreet/luxury/<id>.json}, the same way {@link TraderCatalog} reads traders.
 * Each luxury's ID is its file's ID without the folder, such as {@code emeraldstreet:suit}. The exchange gets the money side
 * ({@link Luxury#codec}); the {@code items} handed over, as item stacks with any components, stay here. A bad file is left out and
 * the rest still sell: nothing is delisted or refunded, and what a player already bought waits for its file to come back.
 */
public final class LuxuryCatalog {
    private static final String FOLDER = "emeraldstreet/luxury";
    /** Most luxuries sold, since every Shop update will carry each one. */
    private static final int MAX_LUXURIES = 64;
    /** Most stacks one luxury hands over, so it always fits in an inventory with room. */
    static final int MAX_STACKS = 4;

    private static ResourceManager lastManager;
    private static Map<String, List<ItemStack>> items = Map.of();
    /** Each luxury's {@code christen}: a lang key that names what it hands over after its buyer, such as the superyacht's "S.Y. %s". */
    private static Map<String, String> christenings = Map.of();

    private LuxuryCatalog() {
    }

    record Loaded(
            List<Luxury> luxuries,
            Map<String, List<ItemStack>> items,
            Map<String, String> christenings,
            Map<String, CoverClaims.Cover> covers) {
    }

    /** The server stopped: the next one reads the files again. */
    static void forget() {
        lastManager = null;
        items = Map.of();
        christenings = Map.of();
        CoverClaims.forget();
    }

    static void sync(MinecraftServer server, ExchangeData data) {
        ResourceManager manager = server.getResourceManager();
        if (manager == lastManager) {
            return;
        }
        lastManager = manager;
        DynamicOps<JsonElement> ops = server.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        Loaded loaded = load(manager, ops);
        items = loaded.items();
        christenings = loaded.christenings();
        CoverClaims.sync(loaded.covers());
        data.exchange().syncLuxuries(loaded.luxuries());
    }

    static Loaded load(ResourceManager manager, DynamicOps<JsonElement> ops) {
        return load(manager, ops, DataFolder.modLoaded);
    }

    static Loaded load(ResourceManager manager, DynamicOps<JsonElement> ops, java.util.function.Predicate<String> modCheck) {
        Codec<List<ItemStack>> stacks = ItemStack.CODEC.listOf(1, MAX_STACKS);
        List<Luxury> luxuries = new ArrayList<>();
        Map<String, List<ItemStack>> read = new LinkedHashMap<>();
        Map<String, String> named = new LinkedHashMap<>();
        Map<String, CoverClaims.Cover> covers = new LinkedHashMap<>();
        // A bad file is left out and the rest still sell, so whether the load was complete doesn't matter here.
        DataFolder.read(manager, FOLDER, DataFolder.Naming.NAMESPACED, "luxury", modCheck, (file, id, json) -> {
            if (luxuries.size() == MAX_LUXURIES) {
                Constants.LOG.error("More luxury files than the limit of {}, so {} isn't sold", MAX_LUXURIES, file);
                return true;
            }
            Luxury luxury = Luxury.codec(id).codec().parse(JsonOps.INSTANCE, json).getOrThrow();
            List<ItemStack> handed = stacks.fieldOf("items").codec().parse(ops, json).getOrThrow();
            for (ItemStack stack : handed) {
                if (stack.getCount() > stack.getMaxStackSize()) {
                    throw new IllegalArgumentException("Stack of " + itemId(stack) + " has count " + stack.getCount()
                            + ", above its max stack size of " + stack.getMaxStackSize());
                }
            }
            // A policy: a weekly charge, since a claim is only paid in a week that's paid for.
            java.util.Optional<CoverClaims.Cover> cover = CoverClaims.Cover.CODEC.optionalFieldOf("cover").codec().parse(ops, json).getOrThrow();
            if (cover.isPresent() && !luxury.weekly()) {
                throw new IllegalArgumentException("A luxury with a cover must have a weekly charge");
            }
            luxuries.add(luxury);
            read.put(id, List.copyOf(handed));
            cover.ifPresent(found -> covers.put(id, found));
            Codec.STRING.optionalFieldOf("christen").codec().parse(JsonOps.INSTANCE, json).getOrThrow().ifPresent(key -> named.put(id, key));
            return true;
        });
        return new Loaded(luxuries, read, named, covers);
    }

    /**
     * What one of this luxury hands over, each stack naming its buyer, or nothing if it's no longer sold here. Fresh copies, to give
     * away. One of an edition carries its number on every stack. Our items' tooltips say it; anything else, such as the superyacht's
     * vanilla boat, gets a line of lore that does. A luxury with a {@code christen} key is named after its buyer, so a boat or cart
     * placed from it shows its owner's name to anyone who looks at it.
     */
    static List<ItemStack> stacks(Luxury.Owed owed, ServerPlayer buyer) {
        List<ItemStack> handed = new ArrayList<>();
        for (ItemStack template : items.getOrDefault(owed.luxury(), List.of())) {
            ItemStack stack = template.copy();
            Purchase purchase = new Purchase(buyer.getUUID(), buyer.getName().getString(), owed.luxury(), owed.number(), owed.of());
            stack.set(ModContent.purchase(), purchase);
            String christen = christenings.get(owed.luxury());
            if (christen != null) {
                stack.set(DataComponents.CUSTOM_NAME, Component.translatable(christen, purchase.name()).withStyle(style -> style.withItalic(false)));
            }
            if (purchase.number() > 0 && !Purchase.saysItsNumber(stack)) {
                stack.set(DataComponents.LORE, stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).withLineAdded(purchase.numbered()));
            }
            handed.add(stack);
        }
        return handed;
    }


    /** The ID of the first item a luxury hands over, which the Shop app shows it by, or empty if it's no longer sold here. */
    static String firstItem(String id) {
        List<ItemStack> handed = items.getOrDefault(id, List.of());
        return handed.isEmpty() ? "" : itemId(handed.getFirst());
    }

    /** What a luxury hands over, for the operator's list: each stack's count and item ID, such as {@code 1 emeraldstreet:suit_jacket}. */
    static String describe(String id) {
        List<ItemStack> handed = items.getOrDefault(id, List.of());
        return handed.isEmpty() ? "nothing" : String.join(" and ", handed.stream()
                .map(stack -> stack.getCount() + " " + itemId(stack)).toList());
    }

    private static String itemId(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }
}
