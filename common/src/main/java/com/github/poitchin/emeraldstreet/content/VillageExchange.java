package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.Constants;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.structure.pools.LegacySinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorList;

/**
 * The Exchange: a building in plains, desert, savanna, taiga and snowy villages with Terminals, a trading bell and a ticker tape
 * strip. Its structures are {@code data/emeraldstreet/structure/village/<style>/houses/<style>_exchange.nbt}, a skyscraper of each
 * style's own design and blocks, and each joins its village's street exactly as that style's houses do. The plains meeting point
 * with market stalls, {@code plains_meeting_point_2}, gets {@link NewsStallProcessor}, which makes one of its stalls the news stall,
 * so a player exploring finds the day's paper with no Terminal near.
 *
 * <p>A data pack can only replace a vanilla template pool, not add to one, so each loader calls {@link #addToVillages} as the server
 * starts, after the worldgen registries are loaded and before any chunk is generated. It adds each piece to its style's weighted list
 * of houses, and swaps the meeting point for the same piece with the processor, in memory: nothing is saved, so villages already
 * generated are untouched, and a world without the mod loses nothing.
 */
public final class VillageExchange {
    /**
     * A village style's Exchange: its houses' pool, its piece, the processors that style's houses are placed with (moss on plains
     * and taiga cobblestone, none elsewhere), and its weight. Plains has 8 of its 87 houses: at 2, only about one village in ten had
     * an Exchange (counted on 40 villages), since a hall this size often doesn't fit the plot a village offers; at 8, it's a regular
     * sight. The others keep about the same share of their own houses.
     */
    public record Style(String name, String processors, int weight) {
        public ResourceKey<StructureTemplatePool> houses() {
            return ResourceKey.create(Registries.TEMPLATE_POOL, Identifier.withDefaultNamespace("village/" + name + "/houses"));
        }

        public String piece() {
            return Constants.id("village/" + name + "/houses/" + name + "_exchange").toString();
        }
    }

    public static final List<Style> STYLES = List.of(
            new Style("plains", "mossify_10_percent", 8),
            new Style("desert", "empty", 7),
            new Style("savanna", "empty", 7),
            new Style("taiga", "mossify_10_percent", 7),
            new Style("snowy", "empty", 6));
    public static final ResourceKey<StructureTemplatePool> PLAINS_TOWN_CENTERS =
            ResourceKey.create(Registries.TEMPLATE_POOL, Identifier.withDefaultNamespace("village/plains/town_centers"));
    /** The one plains town centre with market stalls: one of four at equal weight, so about one plains village in four has it. */
    public static final Identifier MEETING_POINT_WITH_STALLS = Identifier.withDefaultNamespace("village/plains/town_centers/plains_meeting_point_2");

    /** The pools already given the piece: the integrated server loads new pools for each world, a restart of the same one doesn't. */
    private static final Set<StructureTemplatePool> DONE = Collections.newSetFromMap(new WeakHashMap<>());

    private VillageExchange() {
    }

    public static void addToVillages(RegistryAccess registries) {
        HolderLookup.RegistryLookup<StructureTemplatePool> pools = registries.lookupOrThrow(Registries.TEMPLATE_POOL);
        HolderLookup.RegistryLookup<StructureProcessorList> processors = registries.lookupOrThrow(Registries.PROCESSOR_LIST);
        for (Style style : STYLES) {
            StructureTemplatePool pool = pools.get(style.houses()).map(Holder::value).orElse(null);
            Holder<StructureProcessorList> list = processors.get(
                    ResourceKey.create(Registries.PROCESSOR_LIST, Identifier.withDefaultNamespace(style.processors()))).orElse(null);
            if (pool == null || list == null) {
                // A data pack removed this village style, or its processors: nothing to add to.
                Constants.LOG.warn("No {} village houses to add the Exchange to", style.name());
                continue;
            }
            synchronized (DONE) {
                if (!DONE.add(pool)) {
                    continue;
                }
            }
            add(pool, style, StructurePoolElement.legacy(style.piece(), list).apply(StructureTemplatePool.Projection.RIGID));
            if (style.name().equals("plains")) {
                pools.get(PLAINS_TOWN_CENTERS).map(Holder::value).ifPresentOrElse(VillageExchange::addNewsStall,
                        () -> Constants.LOG.warn("No plains town centres to give the news stall"));
            }
        }
    }

    /** Swaps each draw of the meeting point with stalls for the same piece with {@link NewsStallProcessor}, keeping its weight. */
    private static void addNewsStall(StructureTemplatePool pool) {
        try {
            ObjectArrayList<StructurePoolElement> weighted = weighted(pool);
            StructurePoolElement withStall = StructurePoolElement.legacy(MEETING_POINT_WITH_STALLS.toString(),
                    Holder.direct(new StructureProcessorList(List.of(NewsStallProcessor.INSTANCE)))).apply(StructureTemplatePool.Projection.RIGID);
            int swapped = 0;
            for (int i = 0; i < weighted.size(); i++) {
                // Vanilla's piece has no processors of its own, so swapping it loses nothing; a data pack's piece with some is left alone.
                if (weighted.get(i) instanceof LegacySinglePoolElement piece && piece.getTemplateLocation().equals(MEETING_POINT_WITH_STALLS)
                        && piece.getProjection() == StructureTemplatePool.Projection.RIGID && !hasProcessors(piece)) {
                    weighted.set(i, withStall);
                    swapped++;
                }
            }
            if (swapped == 0) {
                Constants.LOG.warn("No market stalls in {} to make a news stall of", PLAINS_TOWN_CENTERS.identifier());
            } else {
                Constants.LOG.info("Added the news stall to {} at weight {} of {}", MEETING_POINT_WITH_STALLS, swapped, weighted.size());
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Constants.LOG.error("Couldn't add the news stall to the plains meeting point", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static boolean hasProcessors(SinglePoolElement piece) throws ReflectiveOperationException {
        Field field = SinglePoolElement.class.getDeclaredField("processors");
        field.setAccessible(true);
        return !((Holder<StructureProcessorList>) field.get(piece)).value().list().isEmpty();
    }

    private static void add(StructureTemplatePool pool, Style style, StructurePoolElement element) {
        try {
            ObjectArrayList<StructurePoolElement> weighted = weighted(pool);
            for (int i = 0; i < style.weight(); i++) {
                weighted.add(element);
            }
            Constants.LOG.info("Added the Exchange to {} at weight {} of {}", style.houses().identifier(), style.weight(), weighted.size());
        } catch (ReflectiveOperationException | RuntimeException e) {
            // The game still runs without it: villages just go without.
            Constants.LOG.error("Couldn't add the Exchange to the {} village", style.name(), e);
        }
    }

    /**
     * The pool's list of elements, each repeated by its weight, which is what a village draws from. Read by name: 26.3 isn't
     * obfuscated on either loader, and a rename in a later version fails here, at the server's start, with the reason logged.
     */
    @SuppressWarnings("unchecked")
    private static ObjectArrayList<StructurePoolElement> weighted(StructureTemplatePool pool) throws ReflectiveOperationException {
        Field field = StructureTemplatePool.class.getDeclaredField("templates");
        field.setAccessible(true);
        return (ObjectArrayList<StructurePoolElement>) field.get(pool);
    }
}
