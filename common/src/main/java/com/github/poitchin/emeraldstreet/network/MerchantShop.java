package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.Constants;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Which merchant shop is open in a player's trade screen (e.g. {@code "armorer"} or {@code "wandering_trader"}), sent when a
 * {@code MerchantMenu} opens. Lets the client preview coupon discounts in {@code MerchantScreen} even when a villager has been renamed;
 * the server always checks the real merchant entity itself.
 */
public record MerchantShop(int containerId, String shop) implements CustomPacketPayload {
    public static final Type<MerchantShop> TYPE = new Type<>(Constants.id("merchant_shop"));

    public static final StreamCodec<ByteBuf, MerchantShop> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, MerchantShop::containerId,
            ByteBufCodecs.stringUtf8(64), MerchantShop::shop,
            MerchantShop::new);

    /** Client-only: the last merchant shop received for an open {@code MerchantMenu}, keyed by container ID. */
    private static volatile int clientContainerId = -1;
    private static volatile String clientShop = "";

    /** Records the open merchant's shop on the client when this payload arrives. */
    public static void received(int containerId, String shop) {
        clientContainerId = containerId;
        clientShop = shop == null ? "" : shop;
    }

    /** The synced shop for an open client {@code MerchantMenu}, or empty if unknown. */
    public static String clientShop(int containerId) {
        return clientContainerId == containerId ? clientShop : "";
    }

    /** Last synced client merchant shop regardless of container ID (used as fallback when unbound). */
    public static String activeClientShop() {
        return clientShop;
    }

    /** Clears client merchant shop state on disconnect or cleanup. */
    public static void clearClient() {
        clientContainerId = -1;
        clientShop = "";
    }

    @Override
    public Type<MerchantShop> type() {
        return TYPE;
    }
}
