package com.github.poitchin.emeraldstreet.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * A one-use villager discount coupon saved on a coupon item. Placed beside emeralds, a card or a wallet in a matching merchant's trade
 * window, it discounts a single-cost emerald trade by {@code percent} (always at least one emerald off, never below one emerald) and
 * becomes expired when the goods are taken. Already-expired coupons also drop rarely as loot.
 *
 * @param shop    villager profession path (e.g. {@code "armorer"}), {@code "wandering_trader"}, or {@link #ANY}
 * @param percent percentage off (1..90, typically 25 or 50)
 * @param expired whether the coupon has already been redeemed or was found expired
 */
public record Coupon(String shop, int percent, boolean expired) {
    /** Wildcard shop accepted by any villager or wandering trader (used for the creative tab's general coupon). */
    public static final String ANY = "any";

    /** The shops that loot drops coupons for: professions whose emerald-buy trades leave the second slot free. */
    public static final List<String> SHOPS = List.of(
            "armorer", "toolsmith", "weaponsmith", "cleric", "farmer", "mason", "butcher", "shepherd", "wandering_trader");

    public static final Codec<Coupon> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("shop").forGetter(Coupon::shop),
            Codec.INT.fieldOf("percent").forGetter(Coupon::percent),
            Codec.BOOL.optionalFieldOf("expired", false).forGetter(Coupon::expired)
    ).apply(i, Coupon::new));

    public Coupon(String shop, int percent) {
        this(shop, percent, false);
    }

    public Coupon {
        shop = shop == null ? "" : shop;
        percent = Math.clamp(percent, 1, 90);
    }

    /** Returns an expired copy of this coupon. */
    public Coupon expire() {
        return expired ? this : new Coupon(shop, percent, true);
    }

    /** Whether this coupon works at any villager or wandering trader. */
    public boolean isAny() {
        return ANY.equals(shop);
    }

    /** Whether this coupon is accepted by a merchant of {@code merchantShop}. */
    public boolean matches(String merchantShop) {
        return isAny() || (!shop.isEmpty() && shop.equals(merchantShop));
    }

    /**
     * The discounted emerald cost for a trade currently priced at {@code cost}. A trade already at one emerald is unchanged, so a coupon
     * is never wasted on it; any higher price saves at least one emerald and stays at least one.
     */
    public int discount(int cost) {
        if (cost <= 1) {
            return cost;
        }
        int off = Math.max(1, cost * percent / 100);
        return Math.max(1, cost - off);
    }

    /** The localized name of the merchant this coupon is valid at, using vanilla's own villager/trader keys or the Banker's. */
    public Component shopName() {
        if ("wandering_trader".equals(shop)) {
            return Component.translatable("entity.minecraft.wandering_trader");
        }
        if ("banker".equals(shop)) {
            return Component.translatable("entity.emeraldstreet.villager.banker");
        }
        return Component.translatable("entity.minecraft.villager." + shop);
    }
}
