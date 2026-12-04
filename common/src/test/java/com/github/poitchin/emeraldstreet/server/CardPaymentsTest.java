package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.content.BankCard;
import com.github.poitchin.emeraldstreet.content.Coupon;
import com.github.poitchin.emeraldstreet.content.GiftCard;
import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.TestContent;
import com.github.poitchin.emeraldstreet.content.WalletContents;
import com.github.poitchin.emeraldstreet.content.WalletItem;
import com.github.poitchin.emeraldstreet.network.MerchantShop;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cards, wallets and coupons at a villager's, as the client sees them: no server is deciding, so a bank card is taken on trust, and gift
 * cards and coupons are settled on the stacks themselves. What only the server can tell (an account's room, a cancelled card) is the
 * in-game card section's.
 */
class CardPaymentsTest {
    private static final UUID OWNER = new UUID(0, 1);

    @BeforeAll
    static void content() {
        TestContent.register();
    }

    @AfterEach
    void forgetTheClientsShop() {
        CardPayments.forget();
        MerchantShop.clearClient();
    }

    private static ItemStack bankCard(int number) {
        return ModContent.bankCardStack(OWNER, "Owner", number, "classic");
    }

    private static ItemStack wallet(ItemStack... cards) {
        ItemStack wallet = new ItemStack(ModContent.wallet());
        wallet.set(ModContent.walletContents(), new WalletContents(List.of(cards)));
        return wallet;
    }

    private static int balance(ItemStack stack) {
        GiftCard gift = stack.get(ModContent.giftCard());
        return gift == null ? -1 : gift.balance();
    }

    private static List<ItemStack> inside(ItemStack wallet) {
        return WalletItem.contents(wallet).cards();
    }

    private static @Nullable String key(@Nullable Component component) {
        return component != null && component.getContents() instanceof TranslatableContents translatable ? translatable.getKey() : null;
    }

    private static MerchantOffer emeralds(int price) {
        return new MerchantOffer(new ItemCost(Items.EMERALD, price), new ItemStack(Items.BREAD, 6), 12, 1, 0.05F);
    }

    @Test
    void aCardIsABankCardAGiftCardWithEmeraldsLeftOrAWalletHoldingOne() {
        assertTrue(CardPayments.isCard(bankCard(1)));
        assertTrue(CardPayments.isCard(ModContent.giftCardStack(16)));
        ItemStack spent = ModContent.giftCardStack(16);
        spent.set(ModContent.giftCard(), GiftCard.full(16).spend(16));
        assertFalse(CardPayments.isCard(spent), "a spent gift card pays for nothing");
        assertTrue(CardPayments.isCard(wallet(ModContent.couponStack("farmer", 50), bankCard(1))));
        assertTrue(CardPayments.isCard(wallet(ModContent.giftCardStack(4))));
        assertFalse(CardPayments.isCard(wallet(ModContent.couponStack("farmer", 50))), "a wallet of coupons isn't a card");
        assertFalse(CardPayments.isCard(wallet(spent)));
        assertFalse(CardPayments.isCard(new ItemStack(ModContent.wallet())));
        assertFalse(CardPayments.isCard(new ItemStack(Items.EMERALD, 64)));
        assertFalse(CardPayments.isCard(ItemStack.EMPTY));
    }

    @Test
    void aBareGiftCardPaysWhatItHoldsAndIsUsedUpWithItsLastEmerald() {
        ItemStack gift = ModContent.giftCardStack(16);
        assertTrue(CardPayments.covers(gift, 16));
        assertFalse(CardPayments.covers(gift, 17));
        assertFalse(CardPayments.pay(null, gift, 17), "a gift card short of the price pays nothing");
        assertEquals(16, balance(gift));

        assertTrue(CardPayments.pay(null, gift, 10));
        assertEquals(6, balance(gift));
        CardPayments.consumeIfDepleted(gift);
        assertEquals(1, gift.getCount(), "a gift card with emeralds left is kept");

        assertTrue(CardPayments.pay(null, gift, 6));
        assertEquals(0, balance(gift));
        CardPayments.consumeIfDepleted(gift);
        assertTrue(gift.isEmpty(), "the last emerald spent uses the card up");
    }

    @Test
    void aWalletSpendsAGiftCardThatCoversThePriceBeforeItsBankCard() {
        ItemStack bank = bankCard(1);
        ItemStack wallet = wallet(bank, ModContent.giftCardStack(3), ModContent.giftCardStack(10));
        assertTrue(CardPayments.pay(null, wallet, 6));
        List<ItemStack> after = inside(wallet);
        assertEquals(3, after.size());
        assertTrue(ItemStack.matches(bank, after.get(0)), "the bank card isn't touched");
        assertEquals(3, balance(after.get(1)), "a gift card that can't cover the price is passed over");
        assertEquals(4, balance(after.get(2)), "the first gift card that covers it pays");

        assertTrue(CardPayments.pay(null, wallet, 4));
        assertEquals(2, inside(wallet).size(), "a gift card spent to nothing leaves the wallet");
        assertEquals(3, balance(inside(wallet).get(1)));

        // No gift card covers 5, so the bank card pays: on the client, taken on trust, and nothing in the wallet changes.
        assertTrue(CardPayments.pay(null, wallet, 5));
        assertEquals(2, inside(wallet).size());
        assertEquals(3, balance(inside(wallet).get(1)));
    }

    @Test
    void aWalletWhoseLastGiftCardIsSpentIsEmpty() {
        ItemStack wallet = wallet(ModContent.giftCardStack(5));
        assertTrue(CardPayments.pay(null, wallet, 5));
        assertFalse(wallet.has(ModContent.walletContents()), "an empty wallet carries no contents, so it stacks and compares as new");
        assertFalse(CardPayments.isCard(wallet));
        assertFalse(CardPayments.pay(null, wallet, 1));
    }

    @Test
    void aWalletPaysWithItsFirstBankCardWhenNoServerCanTellWhichIsHonoured() {
        ItemStack wallet = wallet(ModContent.couponStack("farmer", 50), bankCard(1), bankCard(2));
        BankCard card = CardPayments.card(wallet);
        assertEquals(1, card == null ? -1 : card.number());
        assertSame(null, CardPayments.card(new ItemStack(ModContent.wallet())));
        assertEquals(2, CardPayments.card(bankCard(2)).number());
    }

    @Test
    void aRefusalSaysWhatTheGiftCardsHoldAndNothingForTheClientsBankCard() {
        assertEquals("emeraldstreet.gift_card.short", key(CardPayments.refusal(ModContent.giftCardStack(4), 5)));
        assertNull(CardPayments.refusal(ModContent.giftCardStack(5), 5));
        Component short_ = CardPayments.refusal(wallet(ModContent.giftCardStack(2), ModContent.giftCardStack(4)), 5);
        assertEquals("emeraldstreet.gift_card.short", key(short_));
        assertEquals(4, ((TranslatableContents) short_.getContents()).getArgs()[0], "the best balance in the wallet is named");
        assertNull(CardPayments.refusal(wallet(ModContent.giftCardStack(2), bankCard(1)), 5), "the bank card behind it may pay");
        assertNull(CardPayments.refusal(bankCard(1), 500), "only the server knows an account's room");
    }

    @Test
    void aCouponTakesItsShareOffASingleEmeraldPriceAtItsOwnShop() {
        Coupon half = new Coupon("farmer", 50);
        MerchantOffer bread = emeralds(10);
        assertTrue(CardPayments.couponApplies(half, "farmer", bread));
        assertTrue(CardPayments.couponApplies(new Coupon(Coupon.ANY, 50), "armorer", bread));
        assertFalse(CardPayments.couponApplies(half, "armorer", bread), "another shop's coupon");
        assertFalse(CardPayments.couponApplies(half, "", bread), "a merchant with no shop");
        assertFalse(CardPayments.couponApplies(half.expire(), "farmer", bread), "a spent coupon");
        assertFalse(CardPayments.couponApplies(half, "farmer", emeralds(1)), "a price already at one emerald");
        assertFalse(CardPayments.couponApplies(half, "farmer", new MerchantOffer(new ItemCost(Items.EMERALD, 10),
                Optional.of(new ItemCost(Items.WHEAT, 2)), new ItemStack(Items.BREAD), 12, 1, 0.05F)), "a two-item price");
        assertFalse(CardPayments.couponApplies(half, "farmer", new MerchantOffer(new ItemCost(Items.GOLD_INGOT, 10),
                new ItemStack(Items.BREAD), 12, 1, 0.05F)), "a price not in emeralds");
        assertFalse(CardPayments.couponApplies(half, "farmer", new MerchantOffer(new ItemCost(Items.EMERALD, 10), Optional.empty(),
                new ItemStack(Items.BREAD), 12, 12, 1, 0.05F)), "a trade out of stock");

        ItemStack coupon = ModContent.couponStack("farmer", 50);
        assertEquals(5, CardPayments.effectiveCost(bread, coupon, "farmer"));
        assertEquals(10, CardPayments.effectiveCost(bread, coupon, "armorer"));
        assertEquals(10, CardPayments.effectiveCost(bread, new ItemStack(Items.EMERALD), "farmer"));
    }

    @Test
    void aCouponThatWontApplySaysWhy() {
        ItemStack coupon = ModContent.couponStack("farmer", 50);
        MerchantOffer bread = emeralds(10);
        assertNull(CardPayments.couponRefusal(coupon, bread, "farmer", true));
        assertEquals("emeraldstreet.coupon.wrong_shop", key(CardPayments.couponRefusal(coupon, bread, "armorer", false)));
        assertNull(CardPayments.couponRefusal(coupon, new MerchantOffer(new ItemCost(Items.GOLD_INGOT, 10), new ItemStack(Items.BREAD),
                12, 1, 0.05F), "farmer", false), "waiting for a payment, it says nothing yet");
        assertEquals("emeraldstreet.coupon.emeralds_only", key(CardPayments.couponRefusal(coupon,
                new MerchantOffer(new ItemCost(Items.GOLD_INGOT, 10), new ItemStack(Items.BREAD), 12, 1, 0.05F), "farmer", true)));
        assertEquals("emeraldstreet.coupon.two_item", key(CardPayments.couponRefusal(coupon, new MerchantOffer(new ItemCost(Items.EMERALD, 10),
                Optional.of(new ItemCost(Items.WHEAT, 2)), new ItemStack(Items.BREAD), 12, 1, 0.05F), "farmer", true)));
        assertEquals("emeraldstreet.coupon.already_minimum", key(CardPayments.couponRefusal(coupon, emeralds(1), "farmer", true)));
        ItemStack spent = coupon.copy();
        CardPayments.redeemCoupon(spent);
        CardPayments.clearJustRedeemed();
        assertTrue(spent.get(ModContent.coupon()).expired(), "a redeemed coupon is kept, spent");
        assertEquals("emeraldstreet.coupon.expired", key(CardPayments.couponRefusal(spent, bread, "farmer", true)));
        assertNull(CardPayments.couponRefusal(new ItemStack(Items.EMERALD), bread, "farmer", true));
    }

    @Test
    void theClientsShopIsTheOneSyncedForTheWindowOpen() {
        assertEquals("", MerchantShop.clientShop(3));
        MerchantShop.received(3, "farmer");
        assertEquals("farmer", MerchantShop.clientShop(3));
        assertEquals("", MerchantShop.clientShop(4), "another window's shop isn't this one's");
        MerchantShop.received(4, "");
        assertEquals("", MerchantShop.clientShop(4), "a merchant with no shop clears the last one");
        assertEquals("", MerchantShop.clientShop(3));
    }

    @Test
    void aBoundShopHoldsOnlyWhileItsActionRuns() {
        MerchantShop.received(3, "farmer");
        assertEquals("farmer", CardPayments.activeShop(), "unbound on the client, the synced shop");
        assertEquals("cleric|armorer|cleric", CardPayments.withShop("cleric", () -> CardPayments.activeShop()
                + "|" + CardPayments.withShop("armorer", CardPayments::activeShop) + "|" + CardPayments.activeShop()));
        assertEquals("", CardPayments.withShop(null, CardPayments::activeShop), "bound to none, no coupon applies");
        assertEquals("farmer", CardPayments.activeShop());
    }

    @Test
    void emptyWalletAndBankCardShowDiscoveryTooltips() {
        ItemStack emptyWallet = new ItemStack(ModContent.wallet());
        List<Component> emptyLines = new java.util.ArrayList<>();
        ModContent.wallet().appendHoverText(emptyWallet, Item.TooltipContext.EMPTY, TooltipDisplay.DEFAULT, emptyLines::add, TooltipFlag.NORMAL);
        assertEquals(List.of("item.emeraldstreet.wallet.empty"), emptyLines.stream().map(CardPaymentsTest::key).toList());

        ItemStack fullWallet = wallet(bankCard(1));
        List<Component> fullLines = new java.util.ArrayList<>();
        ModContent.wallet().appendHoverText(fullWallet, Item.TooltipContext.EMPTY, TooltipDisplay.DEFAULT, fullLines::add, TooltipFlag.NORMAL);
        assertTrue(fullLines.isEmpty(), "non-empty wallet relies on its visual bundle tooltip");

        List<Component> cardLines = new java.util.ArrayList<>();
        ModContent.bankCardItem().appendHoverText(bankCard(1), Item.TooltipContext.EMPTY, TooltipDisplay.DEFAULT, cardLines::add, TooltipFlag.NORMAL);
        assertEquals(List.of("item.emeraldstreet.bank_card.owner", "item.emeraldstreet.bank_card.hint"),
                cardLines.stream().map(CardPaymentsTest::key).toList());
    }

    @Test
    void paymentItemsToKeepCountsCardsWalletsAndCouponsInBothSlots() {
        ItemStack card = bankCard(1);
        ItemStack wallet = wallet(card);
        ItemStack coupon = ModContent.couponStack("farmer", 50);
        ItemStack emerald = new ItemStack(Items.EMERALD, 8);

        assertEquals(0, CardPayments.paymentItemsToKeep(ItemStack.EMPTY, ItemStack.EMPTY));
        assertEquals(0, CardPayments.paymentItemsToKeep(emerald, ItemStack.EMPTY));
        assertEquals(1, CardPayments.paymentItemsToKeep(card, ItemStack.EMPTY));
        assertEquals(1, CardPayments.paymentItemsToKeep(emerald, coupon));
        assertEquals(1, CardPayments.paymentItemsToKeep(wallet, emerald));
        assertEquals(2, CardPayments.paymentItemsToKeep(card, coupon));
        assertEquals(2, CardPayments.paymentItemsToKeep(wallet, coupon));
    }
}
