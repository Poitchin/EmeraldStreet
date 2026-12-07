package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.content.BankCard;
import com.github.poitchin.emeraldstreet.content.Coupon;
import com.github.poitchin.emeraldstreet.content.GiftCard;
import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.WalletContents;
import com.github.poitchin.emeraldstreet.content.WalletItem;
import com.github.poitchin.emeraldstreet.market.Achievements;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.github.poitchin.emeraldstreet.network.MerchantShop;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Supplier;

/**
 * Bank cards, gift cards, wallets and profession coupons at a villager's, for the {@code mixin/Merchant*} mixins.
 *
 * <p>A villager wanting emeralds takes a bank card, a gift card or a wallet holding one if it can cover the price now, and charges it
 * only when the goods are taken, in the same call that hands them over. A wallet spends a gift card inside it that covers the trade before
 * falling back to its honoured bank card. A profession coupon placed in the other payment slot discounts a single-cost emerald trade for a
 * matching merchant and is consumed on take.
 *
 * <p>The vanilla trade code also runs on the client, which knows nobody's account. There a bank card is taken on trust and the server's
 * answer, synced a tick later, replaces the client's guess. In singleplayer both sides share this class, so the server thread is told
 * apart by {@link MinecraftServer#isSameThread()}.
 */
public final class CardPayments {
    /** The server whose thread decides, kept from its ticks and dropped when it stops. */
    private static @Nullable MinecraftServer server;
    /** The stack whose payment went through, while the vanilla take that follows it runs: a card's trade is never taken without one. */
    private static final ThreadLocal<ItemStack> PAID = new ThreadLocal<>();
    /** The merchant shop currently being evaluated on this thread (server entity's profession, or client screen's synced shop). */
    private static final ThreadLocal<@Nullable String> ACTIVE_SHOP = new ThreadLocal<>();
    /** Set while a coupon is redeemed in {@code MerchantResultSlot.onTake}, so the immediate slot update doesn't scold the player. */
    private static final ThreadLocal<Boolean> JUST_REDEEMED = new ThreadLocal<>();

    private CardPayments() {
    }

    static void serving(MinecraftServer running) {
        server = running;
    }

    static void forget() {
        server = null;
        MerchantShop.clearClient();
    }

    /** Resolves a merchant entity's shop ID ({@code "armorer"}, {@code "wandering_trader"}, etc.), or empty if not a known shop. */
    public static String shopOf(@Nullable Merchant merchant) {
        if (merchant instanceof Villager villager) {
            return villager.getVillagerData().profession().unwrapKey()
                    .map(key -> key.identifier().getPath())
                    .orElse("");
        }
        if (merchant instanceof WanderingTrader) {
            return "wandering_trader";
        }
        return "";
    }

    /**
     * The shop a trade window is with: the merchant's own on the server, and on the client, whose merchant is a stand-in that knows no
     * profession, the one the server synced for the window {@code trading} has open.
     */
    public static String shopOf(Merchant merchant, @Nullable Player trading) {
        if (merchant.isClientSide()) {
            return trading == null ? "" : MerchantShop.clientShop(trading.containerMenu.containerId);
        }
        return shopOf(merchant);
    }

    /** Runs {@code action} with {@code shop} bound as the active merchant shop on this thread. */
    public static <T> T withShop(String shop, Supplier<T> action) {
        String previous = ACTIVE_SHOP.get();
        ACTIVE_SHOP.set(shop == null ? "" : shop);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                ACTIVE_SHOP.remove();
            } else {
                ACTIVE_SHOP.set(previous);
            }
        }
    }

    /** The merchant shop for the current evaluation: server-bound on the server thread, or the client's synced shop on the client. */
    public static String activeShop() {
        String bound = ACTIVE_SHOP.get();
        if (bound != null) {
            return bound;
        }
        return deciding() == null ? MerchantShop.activeClientShop() : "";
    }

    /**
     * Whether this stack pays as a card: an issued bank card, a gift card with emeralds left, or a wallet holding one.
     */
    public static boolean isCard(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        if (stack.get(ModContent.bankCard()) != null) {
            return true;
        }
        GiftCard gift = stack.get(ModContent.giftCard());
        if (gift != null && !gift.isEmpty()) {
            return true;
        }
        if (stack.is(ModContent.wallet())) {
            for (ItemStack inside : WalletItem.contents(stack).cards()) {
                if (inside.get(ModContent.bankCard()) != null) {
                    return true;
                }
                GiftCard insideGift = inside.get(ModContent.giftCard());
                if (insideGift != null && !insideGift.isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether this stack is a profession coupon. */
    public static boolean isCoupon(ItemStack stack) {
        return !stack.isEmpty() && stack.get(ModContent.coupon()) != null;
    }

    /**
     * How many empty inventory slots must remain open on shift-click so items sitting in the merchant's payment slots (cards, wallets,
     * and coupons) aren't dropped on the floor when the window closes.
     */
    public static int paymentItemsToKeep(ItemStack first, ItemStack second) {
        int keep = 0;
        if (isCard(first) || isCoupon(first)) {
            keep++;
        }
        if (isCard(second) || isCoupon(second)) {
            keep++;
        }
        return keep;
    }

    /**
     * The coupon on {@code stack} if it applies to {@code offer} at {@code shop}, or null. Only single-cost emerald trades priced above
     * one emerald accept a coupon.
     */
    public static @Nullable Coupon couponFor(ItemStack stack, MerchantOffer offer, String shop) {
        if (stack.isEmpty()) {
            return null;
        }
        Coupon coupon = stack.get(ModContent.coupon());
        if (coupon == null || !couponApplies(coupon, shop, offer)) {
            return null;
        }
        return coupon;
    }

    /** Whether {@code coupon} applies to {@code offer} at {@code shop}. */
    public static boolean couponApplies(Coupon coupon, String shop, MerchantOffer offer) {
        return !coupon.expired()
                && coupon.matches(shop)
                && offer.getItemCostB().isEmpty()
                && paysFor(offer.getItemCostA())
                && !offer.isOutOfStock()
                && offer.getCostA().getCount() > 1;
    }

    /** Marks a redeemed coupon as expired in place, and suppresses the immediate post-take refusal check. */
    public static void redeemCoupon(ItemStack stack) {
        Coupon coupon = stack.get(ModContent.coupon());
        if (coupon != null && !coupon.expired()) {
            stack.set(ModContent.coupon(), coupon.expire());
            JUST_REDEEMED.set(Boolean.TRUE);
        }
    }

    /** Whether a coupon was just redeemed in the current {@code onTake} call. */
    public static boolean justRedeemedCoupon() {
        return Boolean.TRUE.equals(JUST_REDEEMED.get());
    }

    /** Clears the post-take coupon flag once {@code onTake} finishes. */
    public static void clearJustRedeemed() {
        JUST_REDEEMED.remove();
    }

    /** The emerald cost of {@code offer} after any applicable coupon in {@code buyB} at {@code shop}. */
    public static int effectiveCost(MerchantOffer offer, ItemStack buyB, String shop) {
        int base = offer.getCostA().getCount();
        Coupon coupon = couponFor(buyB, offer, shop);
        return coupon != null ? coupon.discount(base) : base;
    }

    /** Whether this stack carries a bank card (directly or inside a wallet), as opposed to a gift card alone. */
    public static boolean hasBankCard(ItemStack stack) {
        return card(stack) != null;
    }

    /**
     * The bank card this stack pays with: its own, or a wallet's. A wallet picks the first bank card in it that its account still honours,
     * so an old or cancelled card left in it doesn't get in the way; on the client, which can't tell, or if none is, its first bank card.
     */
    static @Nullable BankCard card(ItemStack stack) {
        BankCard own = stack.get(ModContent.bankCard());
        if (own != null || !stack.is(ModContent.wallet())) {
            return own;
        }
        Exchange exchange = deciding();
        BankCard first = null;
        for (ItemStack inside : WalletItem.contents(stack).cards()) {
            BankCard card = inside.get(ModContent.bankCard());
            if (card == null) {
                continue;
            }
            if (exchange == null || exchange.cardRoom(card.owner(), card.number()) >= 0) {
                return card;
            }
            if (first == null) {
                first = card;
            }
        }
        return first;
    }

    /** Index of the first gift card in a wallet whose balance covers {@code emeralds}, or -1. */
    private static int coveringGiftCardIndex(WalletContents contents, int emeralds) {
        List<ItemStack> cards = contents.cards();
        for (int i = 0; i < cards.size(); i++) {
            GiftCard gift = cards.get(i).get(ModContent.giftCard());
            if (gift != null && gift.covers(emeralds)) {
                return i;
            }
        }
        return -1;
    }

    /** Highest remaining balance among gift cards in a wallet, or -1 if the wallet holds no gift card. */
    private static int bestGiftCardBalance(WalletContents contents) {
        int best = -1;
        for (ItemStack inside : contents.cards()) {
            GiftCard gift = inside.get(ModContent.giftCard());
            if (gift != null && !gift.isEmpty()) {
                best = Math.max(best, gift.balance());
            }
        }
        return best;
    }

    /** Whether a card can stand in for this cost: plain emeralds, as a villager's price is. */
    public static boolean paysFor(ItemCost cost) {
        return cost.item().value() == Items.EMERALD && cost.components().isEmpty();
    }

    private static @Nullable Exchange deciding() {
        MinecraftServer running = server;
        return running != null && running.isSameThread() ? ExchangeData.get(running).exchange() : null;
    }

    /** Whether this card or wallet could pay {@code emeralds} now. For bank cards on the client, a guess the server corrects. */
    public static boolean covers(ItemStack stack, int emeralds) {
        if (stack.isEmpty() || emeralds <= 0) {
            return false;
        }
        GiftCard gift = stack.get(ModContent.giftCard());
        if (gift != null) {
            return gift.covers(emeralds);
        }
        if (stack.is(ModContent.wallet())) {
            WalletContents contents = WalletItem.contents(stack);
            if (coveringGiftCardIndex(contents, emeralds) >= 0) {
                return true;
            }
        }
        BankCard data = card(stack);
        if (data == null) {
            return false;
        }
        Exchange exchange = deciding();
        return exchange == null || exchange.cardRoom(data.owner(), data.number()) >= emeralds;
    }

    /**
     * Why a villager won't take this card or wallet for {@code emeralds}, in the world's voice, or null if it would, or on the client for
     * bank cards. Shown to the player over the hotbar so they know what to do about it.
     */
    public static @Nullable Component refusal(ItemStack stack, int emeralds) {
        if (stack.isEmpty()) {
            return null;
        }
        GiftCard gift = stack.get(ModContent.giftCard());
        if (gift != null) {
            return gift.covers(emeralds) ? null
                    : Component.translatable("emeraldstreet.gift_card.short", gift.balance(), emeralds);
        }
        if (stack.is(ModContent.wallet())) {
            WalletContents contents = WalletItem.contents(stack);
            if (coveringGiftCardIndex(contents, emeralds) >= 0) {
                return null;
            }
            BankCard bank = card(stack);
            if (bank == null) {
                int best = bestGiftCardBalance(contents);
                return best >= 0 ? Component.translatable("emeraldstreet.gift_card.short", best, emeralds) : null;
            }
        }
        BankCard data = card(stack);
        Exchange exchange = deciding();
        if (data == null || exchange == null) {
            return null;
        }
        long room = exchange.cardRoom(data.owner(), data.number());
        if (room < 0) {
            return Component.translatable("emeraldstreet.bank_card.refused");
        }
        if (room >= emeralds) {
            return null;
        }
        // The owner's own daily limit, if that's what stops it, said as theirs, so they know where to change it.
        long limitLeft = exchange.cardLimitLeft(data.owner());
        return limitLeft == room ? Component.translatable("emeraldstreet.bank_card.limit", exchange.account(data.owner()).cardUse().perDay(), room, emeralds)
                : Component.translatable("emeraldstreet.bank_card.short", room, emeralds);
    }

    /** Why a coupon in the trade slots wasn't accepted for {@code offer} at {@code shop}, or null if it applies or is just waiting. */
    public static @Nullable Component couponRefusal(ItemStack couponStack, MerchantOffer offer, String shop, boolean hasPayment) {
        Coupon coupon = couponStack.get(ModContent.coupon());
        if (coupon == null) {
            return null;
        }
        if (coupon.expired()) {
            return Component.translatable("emeraldstreet.coupon.expired");
        }
        if (!coupon.matches(shop)) {
            return Component.translatable("emeraldstreet.coupon.wrong_shop", coupon.shopName());
        }
        if (!hasPayment) {
            return null;
        }
        if (!paysFor(offer.getItemCostA())) {
            return Component.translatable("emeraldstreet.coupon.emeralds_only");
        }
        if (offer.getItemCostB().isPresent()) {
            return Component.translatable("emeraldstreet.coupon.two_item");
        }
        if (offer.getCostA().getCount() <= 1) {
            return Component.translatable("emeraldstreet.coupon.already_minimum");
        }
        return null;
    }

    /**
     * Charges the card or wallet for a trade {@code holder} is taking. A wallet spends a covering gift card before touching a bank card.
     * For bank cards, only the server's answer counts: on the client this returns true and the server's slots overwrite the guess.
     */
    public static boolean pay(Player holder, ItemStack stack, int emeralds) {
        if (stack.isEmpty() || emeralds <= 0) {
            return false;
        }
        GiftCard gift = stack.get(ModContent.giftCard());
        if (gift != null) {
            if (!gift.covers(emeralds)) {
                return false;
            }
            stack.set(ModContent.giftCard(), gift.spend(emeralds));
            return true;
        }
        if (stack.is(ModContent.wallet())) {
            WalletContents contents = WalletItem.contents(stack);
            int giftIndex = coveringGiftCardIndex(contents, emeralds);
            if (giftIndex >= 0) {
                ItemStack giftStack = contents.cards().get(giftIndex).copy();
                GiftCard spent = giftStack.get(ModContent.giftCard()).spend(emeralds);
                WalletContents next;
                if (spent.isEmpty()) {
                    next = contents.withReplaced(giftIndex, null);
                } else {
                    giftStack.set(ModContent.giftCard(), spent);
                    next = contents.withReplaced(giftIndex, giftStack);
                }
                if (next.isEmpty()) {
                    stack.remove(ModContent.walletContents());
                } else {
                    stack.set(ModContent.walletContents(), next);
                }
                return true;
            }
        }
        BankCard data = card(stack);
        if (data == null) {
            return false;
        }
        Exchange exchange = deciding();
        if (exchange == null) {
            return true;
        }
        boolean paid = exchange.payByCard(data.owner(), data.number(), holder.getUUID(), holder.getName().getString(), emeralds)
                == Exchange.Result.OK;
        if (paid) {
            ExchangeData.get(server).setDirty();
            if (holder instanceof ServerPlayer serverPlayer) {
                TerminalService.award(serverPlayer, Achievements.CONTACTLESS);
                if (!data.owner().equals(holder.getUUID())) {
                    TerminalService.award(serverPlayer, Achievements.COMPANY_CARD);
                }
            }
        }
        return paid;
    }

    /** Consumes a bare gift card once its last emerald has been spent. */
    public static void consumeIfDepleted(ItemStack stack) {
        GiftCard gift = stack.get(ModContent.giftCard());
        if (gift != null && gift.isEmpty()) {
            stack.shrink(1);
        }
    }

    /** Runs the vanilla take for a card trade just paid for, which then gives up the card's share of it without charging again. */
    public static boolean afterPaying(ItemStack card, java.util.function.BooleanSupplier take) {
        PAID.set(card);
        try {
            return take.getAsBoolean();
        } finally {
            PAID.remove();
        }
    }

    /** Whether this card's trade was just paid for, by {@link #afterPaying}. */
    public static boolean paidFor(ItemStack card) {
        return PAID.get() == card;
    }
}
