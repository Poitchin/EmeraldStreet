package com.github.poitchin.emeraldstreet.content;

import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Vanilla's registries with the mod's data components and its card items in them, for unit tests that hold real stacks: a bank card, a
 * gift card, a coupon, a wallet. The loaders register these at startup; here the frozen built-in registries are opened, filled through
 * {@link ModContent#register} and frozen again. Blocks and the rest stay out, as they need more of the game than a test has.
 */
public final class TestContent {
    private static boolean registered;

    private TestContent() {
    }

    public static synchronized void register() {
        if (registered) {
            return;
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Named only after the bootstrap: loading ModContent reaches vanilla's registries.
        Set<Identifier> items = Set.of(ModContent.BANK_CARD_ID, ModContent.GIFT_CARD_ID, ModContent.COUPON_ID, ModContent.WALLET_ID);
        Set<Registry<?>> opened = new LinkedHashSet<>();
        ModContent.register(new ModContent.Registrar() {
            @Override
            public <T> void register(ResourceKey<? extends Registry<T>> key, Identifier id, Supplier<T> value) {
                boolean wanted = key.equals(Registries.DATA_COMPONENT_TYPE) || key.equals(Registries.ITEM) && items.contains(id);
                if (!wanted) {
                    return;
                }
                @SuppressWarnings("unchecked")
                Registry<T> registry = (Registry<T>) BuiltInRegistries.REGISTRY.getValue(key.identifier());
                if (opened.add(registry)) {
                    open(registry, key.equals(Registries.ITEM));
                }
                Registry.register(registry, id, value.get());
            }
        });
        opened.forEach(Registry::freeze);
        bindComponents();
        registered = true;
    }

    /**
     * Gives every item its components, as loading a world's registries would, from the built-in registries alone: an item whose
     * components reach for a datapack's registry gets those it could make without it.
     */
    private static void bindComponents() {
        try {
            Field field = DataComponentInitializers.class.getDeclaredField("initializers");
            field.setAccessible(true);
            HolderLookup.Provider context = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            Map<ResourceKey<?>, DataComponentMap.Builder> built = new HashMap<>();
            for (Object entry : (List<?>) field.get(BuiltInRegistries.DATA_COMPONENT_INITIALIZERS)) {
                Method key = entry.getClass().getDeclaredMethod("key");
                key.setAccessible(true);
                ResourceKey<?> id = (ResourceKey<?>) key.invoke(entry);
                if (!id.isFor(Registries.ITEM)) {
                    continue;
                }
                Method run = entry.getClass().getDeclaredMethod("run", DataComponentMap.Builder.class, HolderLookup.Provider.class);
                run.setAccessible(true);
                try {
                    run.invoke(entry, built.computeIfAbsent(id, k -> DataComponentMap.builder()), context);
                } catch (java.lang.reflect.InvocationTargetException needsADatapack) {
                    // Left out: no test here reads those components.
                }
            }
            BuiltInRegistries.ITEM.listElements().forEach(item -> {
                DataComponentMap.Builder components = built.get(item.key());
                item.bindComponents(components == null ? DataComponentMap.EMPTY : components.build());
            });
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Can't give the card items their components", e);
        }
    }

    /** Undoes a built-in registry's freeze, so that it takes new entries, and items, whose holders are intrusive, can make theirs. */
    private static void open(Registry<?> registry, boolean intrusiveHolders) {
        try {
            Field frozen = MappedRegistry.class.getDeclaredField("frozen");
            frozen.setAccessible(true);
            frozen.setBoolean(registry, false);
            // Freezing builds the tag set again from the tags the registry kept, and won't if it's still there.
            Field tags = MappedRegistry.class.getDeclaredField("allTags");
            tags.setAccessible(true);
            java.lang.reflect.Method unbound = Class.forName(MappedRegistry.class.getName() + "$TagSet").getDeclaredMethod("unbound");
            unbound.setAccessible(true);
            tags.set(registry, unbound.invoke(null));
            if (intrusiveHolders) {
                Field intrusive = MappedRegistry.class.getDeclaredField("unregisteredIntrusiveHolders");
                intrusive.setAccessible(true);
                intrusive.set(registry, new IdentityHashMap<>());
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Can't open " + registry.key() + " for a test", e);
        }
    }
}
