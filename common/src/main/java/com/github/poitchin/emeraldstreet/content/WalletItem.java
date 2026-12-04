package com.github.poitchin.emeraldstreet.content;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.inventory.tooltip.TooltipComponent;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * A leather wallet for the mod's cards, filled and emptied as a bundle is: click a card onto it, or it onto a card, to put the card in;
 * right-click it on an empty slot, or with an empty hand, to take a card out. Scrolling over it picks which card that is, as over a bundle
 * ({@code client/WalletMouseActions}); with none picked it's the newest. The tooltip shows the cards as a bundle's does
 * ({@link WalletTooltip}), with no words of how: a wallet explains itself. The icon shows the picked card in the wallet. It holds bank cards and the Emerald Club's card, at
 * most {@link #ROOM}. Put where a villager wants emeralds, it pays with a bank card inside it, as that card would
 * ({@code server/CardPayments}), so a card never needs taking out to pay.
 */
public class WalletItem extends Item {
    /** How many cards a wallet holds: enough for every card a player has a use for, and a spare. */
    public static final int ROOM = 6;

    public WalletItem(Properties properties) {
        super(properties);
    }

    /** Whether a stack can go in a wallet: one of the mod's cards or a coupon. */
    public static boolean holds(ItemStack stack) {
        return stack.getCount() == 1 && (stack.is(ModContent.bankCardItem())
                || stack.is(ModContent.emeraldClubCard())
                || stack.is(ModContent.giftCardItem())
                || stack.is(ModContent.couponItem()));
    }

    public static WalletContents contents(ItemStack wallet) {
        return wallet.getOrDefault(ModContent.walletContents(), WalletContents.EMPTY);
    }

    private static boolean hasRoom(ItemStack wallet) {
        return contents(wallet).size() < ROOM;
    }

    private static void putIn(ItemStack wallet, ItemStack card, Player player) {
        wallet.set(ModContent.walletContents(), contents(wallet).with(card));
        player.playSound(SoundEvents.BUNDLE_INSERT, 0.8F, 0.8F + player.level().getRandom().nextFloat() * 0.4F);
    }

    /** Picks a card, counted from the newest, or none with -1: the client as the player scrolls, the server from that scroll's packet. */
    public static void select(ItemStack wallet, int fromNewest) {
        WalletContents contents = wallet.get(ModContent.walletContents());
        if (contents != null) {
            wallet.set(ModContent.walletContents(), contents.select(fromNewest));
        }
    }

    private static ItemStack takeOut(ItemStack wallet, Player player) {
        WalletContents contents = contents(wallet);
        ItemStack card = contents.next();
        WalletContents rest = contents.withoutNext();
        if (rest.isEmpty()) {
            wallet.remove(ModContent.walletContents());
        } else {
            wallet.set(ModContent.walletContents(), rest);
        }
        player.playSound(SoundEvents.BUNDLE_REMOVE_ONE, 0.8F, 0.8F + player.level().getRandom().nextFloat() * 0.4F);
        return card;
    }

    /** The wallet, held on the cursor, clicked on a slot. */
    @Override
    public boolean overrideStackedOnOther(ItemStack wallet, Slot slot, ClickAction action, Player player) {
        if (wallet.getCount() != 1) {
            return false;
        }
        ItemStack there = slot.getItem();
        if (action == ClickAction.PRIMARY && holds(there) && hasRoom(wallet) && slot.mayPickup(player)) {
            // A slot that gives nothing up (some other mod's) puts nothing in: an empty stack in a wallet can't be saved.
            ItemStack taken = slot.safeTake(1, 1, player);
            if (taken.isEmpty()) {
                return false;
            }
            putIn(wallet, taken, player);
            return true;
        }
        if (action == ClickAction.SECONDARY && there.isEmpty() && !contents(wallet).isEmpty() && slot.mayPlace(contents(wallet).next())) {
            ItemStack card = takeOut(wallet, player);
            ItemStack left = slot.safeInsert(card);
            // A slot that takes less than it said it would leaves the card in the wallet, not on the floor of nowhere.
            if (!left.isEmpty()) {
                wallet.set(ModContent.walletContents(), contents(wallet).with(left));
            }
            return true;
        }
        return false;
    }

    /** Something on the cursor clicked on the wallet in a slot. */
    @Override
    public boolean overrideOtherStackedOnMe(ItemStack wallet, ItemStack other, Slot slot, ClickAction action, Player player, SlotAccess access) {
        if (wallet.getCount() != 1 || !slot.allowModification(player)) {
            return false;
        }
        if (action == ClickAction.PRIMARY && holds(other) && hasRoom(wallet)) {
            putIn(wallet, other.split(1), player);
            return true;
        }
        if (action == ClickAction.SECONDARY && other.isEmpty() && !contents(wallet).isEmpty()) {
            access.set(takeOut(wallet, player));
            return true;
        }
        select(wallet, WalletContents.NONE);
        return false;
    }

    /** A wallet burnt or lost in the void drops its cards, as a bundle does. */
    @Override
    public void onDestroyed(ItemEntity entity) {
        ItemUtils.onContainerDestroyed(entity, contents(entity.getItem()).cards().stream());
    }

    /** A card or coupon as the wallet's tooltip names it, so multiples can be told apart when scrolling. */
    public static Component cardName(ItemStack card) {
        BankCard bank = card.get(ModContent.bankCard());
        if (bank != null) {
            return Component.translatable("item.emeraldstreet.wallet.bank_card", bank.name(), bank.lastDigits());
        }
        GiftCard gift = card.get(ModContent.giftCard());
        if (gift != null) {
            return Component.translatable("item.emeraldstreet.wallet.gift_card", gift.balance());
        }
        Coupon coupon = card.get(ModContent.coupon());
        if (coupon != null) {
            if (coupon.expired()) {
                return coupon.isAny()
                        ? Component.translatable("item.emeraldstreet.wallet.coupon_expired_any")
                        : Component.translatable("item.emeraldstreet.wallet.coupon_expired", coupon.shopName());
            }
            return coupon.isAny()
                    ? Component.translatable("item.emeraldstreet.wallet.coupon_any", coupon.percent())
                    : Component.translatable("item.emeraldstreet.wallet.coupon", coupon.shopName(), coupon.percent());
        }
        return card.getHoverName();
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        if (contents(stack).isEmpty()) {
            tooltip.accept(Component.translatable("item.emeraldstreet.wallet.empty").withStyle(ChatFormatting.GRAY));
        }
    }

    /** The cards, drawn as a bundle's contents are, with the picked one's name over them. */
    @Override
    public Optional<TooltipComponent> getTooltipImage(ItemStack stack) {
        WalletContents contents = contents(stack);
        return contents.isEmpty() ? Optional.empty() : Optional.of(new WalletTooltip(contents));
    }
}
