package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Claim;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.codec.RegistryCodecs;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.core.component.DataComponents;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Claims on a policy when its holder dies. A luxury whose file has a {@code cover} block is a policy: its
 * {@code settlements} say what each kind of thing lost is replaced by, and {@code otherwise} what a death that lost none of them gets.
 * The exchange decides whether the policy pays ({@link Exchange#claimCover}); this decides what killed the holder, which clause of the
 * book excludes it, and what they lost. Settlements are goods, never money, and come half worn.
 *
 * Each loader calls {@link #dying} while the inventory is still whole and {@link #died} once the death is certain, so a totem of
 * undying never makes a claim.
 */
public final class CoverClaims {
    /** What one policy settles with, read from its luxury file. */
    record Cover(List<Settlement> settlements, Holder<Item> otherwise) {
        static final Codec<Cover> CODEC = RecordCodecBuilder.create(i -> i.group(
                Settlement.CODEC.listOf(0, 64).fieldOf("settlements").forGetter(Cover::settlements),
                Item.CODEC.fieldOf("otherwise").forGetter(Cover::otherwise)
        ).apply(i, Cover::new));
    }

    /** Anything in {@code lost} is replaced by one {@code paid}. */
    record Settlement(HolderSet<Item> lost, Holder<Item> paid) {
        static final Codec<Settlement> CODEC = RecordCodecBuilder.create(i -> i.group(
                RegistryCodecs.holderSet(Registries.ITEM).fieldOf("lost").forGetter(Settlement::lost),
                Item.CODEC.fieldOf("paid").forGetter(Settlement::paid)
        ).apply(i, Settlement::new));
    }

    /** The damage each clause of Section 2 names, as tags a datapack can add to. Raids, mobs and the Nether are checked here. */
    private static final Map<String, TagKey<DamageType>> EXCLUDED = Map.of(
            "fire", excluded("fire"), "water", excluded("water"), "falling", excluded("falling"), "notch", excluded("notch"));

    private static TagKey<DamageType> excluded(String clause) {
        return TagKey.create(Registries.DAMAGE_TYPE, Constants.id("excluded_from_cover/" + clause));
    }

    /** The policies sold here, by luxury ID, from {@link LuxuryCatalog}. */
    private static Map<String, Cover> covers = Map.of();
    /** What each dying player had on them, taken by {@link #dying} before the drops. */
    private static final Map<UUID, List<ItemStack>> DYING = new HashMap<>();

    private CoverClaims() {
    }

    static void sync(Map<String, Cover> read) {
        covers = Map.copyOf(read);
    }

    /** The server stopped. */
    static void forget() {
        covers = Map.of();
        DYING.clear();
    }

    /** Whether this luxury is a policy. */
    static boolean isCover(String luxury) {
        return covers.containsKey(luxury);
    }

    /**
     * The player is taking fatal damage. Notes what they'd lose, in the order a claim looks for it: the held item, armour, the offhand,
     * then the rest of the inventory, hotbar first. With keepInventory nothing is lost.
     */
    public static void dying(ServerPlayer player) {
        if (covers.isEmpty()) {
            return;
        }
        List<ItemStack> lost = new ArrayList<>();
        if (!player.level().getGameRules().get(GameRules.KEEP_INVENTORY)) {
            Inventory inventory = player.getInventory();
            add(lost, inventory.getSelectedItem());
            for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND)) {
                add(lost, player.getItemBySlot(slot));
            }
            for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
                if (slot != inventory.getSelectedSlot()) {
                    add(lost, inventory.getItem(slot));
                }
            }
        }
        noteLost(player.getUUID(), lost);
    }

    static void noteLost(UUID player, List<ItemStack> lost) {
        DYING.put(player, lost);
    }

    /**
     * Forgets what the dying had on them if their death never came. On Fabric that's noted when the fatal damage lands, before a totem or
     * another mod can call the death off, and claimed when it's certain, within the same blow: anything still here at the next tick was a
     * death that didn't happen, and would otherwise keep a copy of the player's whole inventory until they next died.
     */
    static void forgetUnclaimed() {
        DYING.clear();
    }

    /** How many deaths have been noted and not yet claimed, for tests. */
    static int unclaimed() {
        return DYING.size();
    }

    private static void add(List<ItemStack> lost, ItemStack stack) {
        if (!stack.isEmpty()) {
            lost.add(stack.copy());
        }
    }

    /** The player died: a claim on each policy they hold, settled or declined by letter. */
    public static void died(ServerPlayer player, DamageSource source) {
        List<ItemStack> lost = DYING.remove(player.getUUID());
        if (covers.isEmpty() || lost == null) {
            return;
        }
        ExchangeData data = ExchangeData.get(player.level().getServer());
        Exchange exchange = data.exchange();
        String exclusion = exclusion(player, source);
        boolean changed = false;
        for (Map.Entry<String, Cover> entry : covers.entrySet()) {
            String[] settled = settlement(entry.getValue(), lost);
            Claim claim = exchange.claimCover(player.getUUID(), entry.getKey(), exclusion, settled[0], settled[1]);
            changed |= claim != Claim.NOT_INSURED;
        }
        if (changed) {
            data.setDirty();
        }
    }

    /** Which clause of Section 2 excludes this death, checked in {@link Claim#EXCLUSIONS}' order, or empty for a covered one. */
    static String exclusion(ServerPlayer player, DamageSource source) {
        ServerLevel level = player.level();
        Raid raid = level.getRaidAt(player.blockPosition());
        if (raid != null && raid.isActive()) {
            return "raid";
        }
        if (level.dimension() == Level.NETHER) {
            return "nether";
        }
        for (String clause : List.of("fire", "water", "falling", "notch")) {
            if (source.is(EXCLUDED.get(clause))) {
                return clause;
            }
        }
        if (isMob(source.getEntity()) || isMob(source.getDirectEntity())) {
            return "mob";
        }
        return "";
    }

    private static boolean isMob(Entity entity) {
        return entity instanceof LivingEntity && !(entity instanceof Player);
    }

    /**
     * What a claim replaces and pays, as item IDs: the first thing lost that a settlement names, replaced by its {@code paid};
     * otherwise, if anything at all was lost, nothing named and the policy's {@code otherwise}; if nothing was, nothing.
     */
    static String[] settlement(Cover cover, List<ItemStack> lost) {
        for (ItemStack stack : lost) {
            for (Settlement settlement : cover.settlements()) {
                if (settlement.lost().contains(stack.typeHolder())) {
                    return new String[]{id(stack.typeHolder()), id(settlement.paid())};
                }
            }
        }
        return lost.isEmpty() ? new String[]{"", ""} : new String[]{"", id(cover.otherwise())};
    }

    private static String id(Holder<Item> item) {
        return BuiltInRegistries.ITEM.getKey(item.value()).toString();
    }

    /**
     * A settlement to hand over: the item, half worn if it wears, "allowing for depreciation", with the insurer's line of lore. Empty
     * if the item is no longer registered.
     */
    static ItemStack stack(String id) {
        Identifier key = Identifier.tryParse(id);
        Optional<Holder.Reference<Item>> item = key == null ? Optional.empty() : BuiltInRegistries.ITEM.get(key);
        if (item.isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = new ItemStack(item.get());
        if (stack.isDamageableItem()) {
            stack.setDamageValue(stack.getMaxDamage() / 2);
        }
        stack.set(DataComponents.LORE, stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).withLineAdded(
                Component.translatable("emeraldstreet.cover.settlement").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC)));
        return stack;
    }
}
