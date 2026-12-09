package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.TraderProfile;
import com.mojang.serialization.JsonOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.resources.ResourceManager;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Reads the NPC traders from {@code data/<namespace>/emeraldstreet/trader/*.json}, the same way {@link CompanyCatalog} reads
 * companies. Each trader's key is its file's ID without the folder, such as {@code emeraldstreet:barnaby_thorpe}.
 */
final class TraderCatalog {
    private static final String FOLDER = "emeraldstreet/trader";

    private static ResourceManager lastManager;

    private TraderCatalog() {
    }

    record Loaded(Map<String, TraderProfile> profiles, boolean complete) {
    }

    /** The server stopped: the next one reads the files again. */
    static void forget() {
        lastManager = null;
    }

    static void sync(MinecraftServer server, ExchangeData data) {
        ResourceManager manager = server.getResourceManager();
        if (manager == lastManager) {
            return;
        }
        lastManager = manager;
        Loaded loaded = load(manager);
        if (!loaded.complete()) {
            Constants.LOG.error("Not retiring any trader, because one might only be missing because of these errors");
        }
        // No files at all can only mean the mod's own data isn't loaded, such as in safe mode.
        data.exchange().syncTraders(loaded.profiles(), loaded.complete() && !loaded.profiles().isEmpty());
        data.setDirty();
    }

    static Loaded load(ResourceManager manager) {
        return load(manager, DataFolder.modLoaded);
    }

    static Loaded load(ResourceManager manager, java.util.function.Predicate<String> modCheck) {
        Map<String, TraderProfile> profiles = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        boolean complete = DataFolder.read(manager, FOLDER, DataFolder.Naming.NAMESPACED, "trader", modCheck, (file, key, json) -> {
            TraderProfile profile = TraderProfile.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
            if (!names.add(profile.name())) {
                Constants.LOG.error("Trader file {} repeats the name {}", file, profile.name());
                return false;
            }
            profiles.put(key, profile);
            return true;
        });
        return new Loaded(profiles, complete);
    }
}
