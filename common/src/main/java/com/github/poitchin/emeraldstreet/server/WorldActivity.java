package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Company;
import com.github.poitchin.emeraldstreet.market.Market;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stat;
import net.minecraft.stats.Stats;
import net.minecraft.tags.TagKey;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * Turns what players do in the world into activity for the companies concerned. It reads vanilla's player statistics, so
 * both loaders work the same without any mixins or events, and machines don't count: only players earn statistics.
 *
 * <p>Some of this can be repeated on purpose, such as dropping and picking up wool. {@code Market} caps the effect per
 * hour, which is what stops that being worth doing.
 */
final class WorldActivity {
    private record Source(String ticker, Stat<?> stat, double weight) {
    }

    private static List<Source> sources;
    private static final Map<UUID, Map<Source, Integer>> SEEN = new HashMap<>();

    private WorldActivity() {
    }

    /** The company files changed. */
    static void reset() {
        sources = null;
    }

    /** The server stopped. In singleplayer, one game can open several worlds with different statistics. */
    static void forget() {
        sources = null;
        SEEN.clear();
    }

    private static List<Source> sources(Market market) {
        if (sources == null) {
            List<Source> list = new ArrayList<>();
            for (Market.Stock stock : market.stocks()) {
                for (Company.Activity activity : stock.company().activity()) {
                    resolve(activity, stat -> list.add(new Source(stock.company().ticker(), stat, activity.weight())));
                }
            }
            sources = list;
        }
        return sources;
    }

    private static void resolve(Company.Activity activity, Consumer<Stat<?>> out) {
        String target = activity.target();
        switch (activity.stat()) {
            case "mined" -> resolve(BuiltInRegistries.BLOCK, Registries.BLOCK, target, Stats.BLOCK_MINED::get, out);
            case "crafted" -> resolve(BuiltInRegistries.ITEM, Registries.ITEM, target, Stats.ITEM_CRAFTED::get, out);
            case "picked_up" -> resolve(BuiltInRegistries.ITEM, Registries.ITEM, target, Stats.ITEM_PICKED_UP::get, out);
            case "used" -> resolve(BuiltInRegistries.ITEM, Registries.ITEM, target, Stats.ITEM_USED::get, out);
            case "killed" -> resolve(BuiltInRegistries.ENTITY_TYPE, Registries.ENTITY_TYPE, target, Stats.ENTITY_KILLED::get, out);
            default -> Constants.LOG.warn("Unknown company activity statistic {}", activity.stat());
        }
    }

    private static <T> void resolve(Registry<T> registry, ResourceKey<? extends Registry<T>> key, String target, Function<T, Stat<?>> stat, Consumer<Stat<?>> out) {
        boolean isTag = target.startsWith("#");
        Identifier id = Identifier.tryParse(isTag ? target.substring(1) : target);
        if (id == null) {
            Constants.LOG.warn("Bad company activity target {}", target);
        } else if (isTag) {
            int matched = 0;
            for (Holder<T> holder : registry.getTagOrEmpty(TagKey.create(key, id))) {
                out.accept(stat.apply(holder.value()));
                matched++;
            }
            if (matched == 0) {
                Constants.LOG.warn("Company activity tag {} matched nothing", target);
            }
        } else if (registry.containsKey(id)) {
            out.accept(stat.apply(registry.getValue(id)));
        } else {
            Constants.LOG.warn("Unknown company activity target {}", target);
        }
    }

    /** Adds what online players have done since the last call. A player's first call only records where they stand. */
    static void collect(MinecraftServer server, Market market) {
        Map<UUID, ToIntFunction<Stat<?>>> online = new HashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            online.put(player.getUUID(), stat -> player.getStats().getValue(stat));
        }
        collect(online, market);
    }

    /** Delta-tracking loop over player stat readers, package-private for unit tests. */
    static void collect(Map<UUID, ToIntFunction<Stat<?>>> players, Market market) {
        Set<UUID> online = new HashSet<>(players.keySet());
        for (Map.Entry<UUID, ToIntFunction<Stat<?>>> entry : players.entrySet()) {
            UUID id = entry.getKey();
            ToIntFunction<Stat<?>> reader = entry.getValue();
            Map<Source, Integer> before = SEEN.get(id);
            Map<Source, Integer> now = new HashMap<>();
            for (Source source : sources(market)) {
                int value = reader.applyAsInt(source.stat());
                now.put(source, value);
                if (before != null) {
                    market.addActivity(source.ticker(), Math.max(0, value - before.getOrDefault(source, value)) * source.weight());
                }
            }
            SEEN.put(id, now);
        }
        SEEN.keySet().retainAll(online);
    }
}
