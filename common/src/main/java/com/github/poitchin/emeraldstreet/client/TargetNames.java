package com.github.poitchin.emeraldstreet.client;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;

/** The name a player knows for a block, item or mob in a company's file, or for a tag of them. */
final class TargetNames {
    private TargetNames() {
    }

    static Component of(String stat, String target) {
        boolean tag = target.startsWith("#");
        Identifier id = Identifier.tryParse(tag ? target.substring(1) : target);
        if (id == null) {
            return Component.literal(target);
        }
        String registry = switch (stat) {
            case "mined" -> "block";
            case "killed" -> "entity_type";
            default -> "item";
        };
        if (tag) {
            // Some tags have names, from vanilla or a loader's common tags. The rest get their path tidied up.
            String key = "tag." + registry + "." + id.getNamespace() + "." + id.getPath().replace('/', '.');
            return Component.translatableWithFallback(key, tidy(id.getPath()));
        }
        return switch (registry) {
            case "block" -> BuiltInRegistries.BLOCK.containsKey(id) ? BuiltInRegistries.BLOCK.getValue(id).getName() : Component.literal(tidy(id.getPath()));
            case "entity_type" -> BuiltInRegistries.ENTITY_TYPE.containsKey(id) ? BuiltInRegistries.ENTITY_TYPE.getValue(id).getDescription()
                    : Component.literal(tidy(id.getPath()));
            default -> BuiltInRegistries.ITEM.containsKey(id) ? new ItemStack(BuiltInRegistries.ITEM.getValue(id)).getHoverName()
                    : Component.literal(tidy(id.getPath()));
        };
    }

    /** "ender_pearls/rare" becomes "Ender pearls rare". */
    static String tidy(String path) {
        String words = path.replace('/', ' ').replace('_', ' ');
        return words.isEmpty() ? words : words.substring(0, 1).toUpperCase(Locale.ROOT) + words.substring(1);
    }
}
