package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.network.MerchantShop;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Gift cards, profession coupons and the merchant-shop sync packet. */
class GiftCardAndCouponTest {
    @Test
    void giftCardTracksBalanceAndDrainsToEmpty() {
        GiftCard card = GiftCard.full(16);
        assertTrue(card.covers(16));
        assertTrue(card.covers(5));
        assertFalse(card.covers(17));
        assertFalse(card.covers(0));
        assertFalse(card.isEmpty());

        GiftCard after = card.spend(10);
        assertEquals(6, after.balance());
        assertTrue(after.covers(6));
        assertFalse(after.covers(7));

        GiftCard empty = after.spend(6);
        assertTrue(empty.isEmpty());
        assertEquals(0, empty.balance());
        assertFalse(empty.covers(1));
    }

    @Test
    void giftCardClampsInvalidValuesAndRoundTripsThroughCodec() {
        assertEquals(new GiftCard(0), new GiftCard(-5));

        GiftCard card = new GiftCard(10);
        var encoded = GiftCard.CODEC.encodeStart(JsonOps.INSTANCE, card).getOrThrow();
        assertEquals(card, GiftCard.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
    }

    @Test
    void couponMatchesOnlyItsShopOrAnyAndDiscountsSafely() {
        Coupon half = new Coupon("armorer", 50);
        assertFalse(half.isAny());
        assertTrue(half.matches("armorer"));
        assertFalse(half.matches("cleric"));
        assertFalse(half.matches(""));

        Coupon universal = new Coupon(Coupon.ANY, 50);
        assertTrue(universal.isAny());
        assertTrue(universal.matches("armorer"));
        assertTrue(universal.matches("cleric"));
        assertTrue(universal.matches("wandering_trader"));

        assertEquals(1, half.discount(1), "a one-emerald trade is never discounted further");
        assertEquals(1, half.discount(2));
        assertEquals(2, half.discount(3));
        assertEquals(3, half.discount(5));
        assertEquals(8, half.discount(15));
        assertEquals(10, half.discount(20));

        Coupon quarter = new Coupon("wandering_trader", 25);
        assertEquals(1, quarter.discount(1));
        assertEquals(1, quarter.discount(2), "any trade above one emerald saves at least one");
        assertEquals(2, quarter.discount(3));
        assertEquals(3, quarter.discount(4));
        assertEquals(15, quarter.discount(20));
    }

    @Test
    void couponLootShopsExcludeTwoSlotProfessionsAndCodecRoundTrips() {
        assertTrue(Coupon.SHOPS.contains("armorer"));
        assertTrue(Coupon.SHOPS.contains("wandering_trader"));
        assertFalse(Coupon.SHOPS.contains("librarian"));
        assertFalse(Coupon.SHOPS.contains("cartographer"));

        Coupon clamped = new Coupon("cleric", 150);
        assertEquals(90, clamped.percent());
        assertFalse(clamped.expired());
        assertTrue(clamped.expire().expired());

        var encoded = Coupon.CODEC.encodeStart(JsonOps.INSTANCE, new Coupon("farmer", 25)).getOrThrow();
        assertEquals(new Coupon("farmer", 25), Coupon.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());

        Coupon expired = new Coupon("armorer", 50, true);
        var encodedExpired = Coupon.CODEC.encodeStart(JsonOps.INSTANCE, expired).getOrThrow();
        assertEquals(expired, Coupon.CODEC.parse(JsonOps.INSTANCE, encodedExpired).getOrThrow());

        var withoutExpired = com.google.gson.JsonParser.parseString("{\"shop\":\"mason\",\"percent\":25}");
        assertEquals(new Coupon("mason", 25, false), Coupon.CODEC.parse(JsonOps.INSTANCE, withoutExpired).getOrThrow());
    }

    @Test
    void merchantShopPacketRoundTrips() {
        MerchantShop packet = new MerchantShop(7, "armorer");
        var buf = Unpooled.buffer();
        MerchantShop.STREAM_CODEC.encode(buf, packet);
        assertEquals(packet, MerchantShop.STREAM_CODEC.decode(buf));
    }

    @Test
    void olderItemComponentsDefaultOptionalFieldsAndClampInvalidBalances() {
        UUID owner = new UUID(9, 4);
        BankCard bankCard = new BankCard(owner, "Alex", 3, "ore");
        JsonObject cardJson = BankCard.CODEC.encodeStart(JsonOps.INSTANCE, bankCard).getOrThrow().getAsJsonObject();
        assertNotNull(cardJson.remove("design"));
        BankCard legacyCard = BankCard.CODEC.parse(JsonOps.INSTANCE, cardJson).getOrThrow();
        assertEquals(CardDesign.EMERALD, legacyCard.design());
        assertEquals(3, legacyCard.number());

        Purchase purchase = new Purchase(owner, "Alex", "emeraldstreet:watch", 2, 10);
        JsonObject purchaseJson = Purchase.CODEC.encodeStart(JsonOps.INSTANCE, purchase).getOrThrow().getAsJsonObject();
        assertNotNull(purchaseJson.remove("number"));
        assertNotNull(purchaseJson.remove("of"));
        Purchase legacyPurchase = Purchase.CODEC.parse(JsonOps.INSTANCE, purchaseJson).getOrThrow();
        assertEquals(0, legacyPurchase.number());
        assertEquals(0, legacyPurchase.of());
        assertEquals("emeraldstreet:watch", legacyPurchase.luxury());

        GiftCard negativeGift = GiftCard.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"balance\":-12}")).getOrThrow();
        assertEquals(0, negativeGift.balance());
        assertTrue(negativeGift.isEmpty());
    }

    @Test
    void couponShopNameUsesBankerAndVanillaTranslationKeys() throws IOException {
        JsonObject lang;
        try (InputStreamReader reader = new InputStreamReader(
                Objects.requireNonNull(GiftCardAndCouponTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")),
                StandardCharsets.UTF_8)) {
            lang = JsonParser.parseReader(reader).getAsJsonObject();
        }
        String bankerKey = ((TranslatableContents) new Coupon("banker", 25).shopName().getContents()).getKey();
        assertEquals("entity.emeraldstreet.villager.banker", bankerKey);
        assertTrue(lang.has(bankerKey), "banker translation key exists");

        assertEquals("entity.minecraft.wandering_trader",
                ((TranslatableContents) new Coupon("wandering_trader", 25).shopName().getContents()).getKey());
        assertEquals("entity.minecraft.villager.farmer",
                ((TranslatableContents) new Coupon("farmer", 25).shopName().getContents()).getKey());
    }
}
