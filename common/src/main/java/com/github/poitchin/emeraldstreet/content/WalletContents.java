package com.github.poitchin.emeraldstreet.content;

import com.mojang.serialization.Codec;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The cards in a wallet, oldest first, saved on the wallet. Each stack is copied in and out, so nothing outside ever holds one of these.
 * Only cards {@link WalletItem#holds} lets go in, at most {@link WalletItem#ROOM}.
 *
 * <p>{@code selected} is the card picked by scrolling over the wallet, counted from the newest as a bundle counts, or -1 for none. As
 * with a bundle it is neither saved nor sent, and two wallets that differ only in it are equal: each side keeps its own, the client's set
 * as the player scrolls and the server's by the packet that scroll sends, and it only says which card a right-click takes out.
 *
 * @param cards the cards, one a stack
 * @param selected the picked card, counted from the newest, or -1
 */
public record WalletContents(List<ItemStack> cards, int selected) {
    public static final int NONE = -1;
    public static final WalletContents EMPTY = new WalletContents(List.of());
    public static final Codec<WalletContents> CODEC = ItemStack.CODEC.listOf(0, WalletItem.ROOM).xmap(WalletContents::new, WalletContents::cards);

    public WalletContents {
        cards = cards.stream().map(ItemStack::copy).toList();
        selected = selected >= 0 && selected < cards.size() ? selected : NONE;
    }

    public WalletContents(List<ItemStack> cards) {
        this(cards, NONE);
    }

    public boolean isEmpty() {
        return cards.isEmpty();
    }

    public int size() {
        return cards.size();
    }

    /** These cards and one more, last, with nothing picked. */
    public WalletContents with(ItemStack card) {
        List<ItemStack> more = new ArrayList<>(cards);
        more.add(card);
        return new WalletContents(more);
    }

    /** The card picked, counting from the newest, toggled as a bundle's is: picking the one already picked, or one not there, picks none. */
    public WalletContents select(int fromNewest) {
        return new WalletContents(cards, fromNewest != selected ? fromNewest : NONE);
    }

    /** The card a right-click takes out: the picked one, or else the newest. */
    public ItemStack next() {
        return cards.get(nextIndex()).copy();
    }

    /** These cards less {@link #next}, with nothing picked. */
    public WalletContents withoutNext() {
        List<ItemStack> fewer = new ArrayList<>(cards);
        fewer.remove(nextIndex());
        return new WalletContents(fewer);
    }

    /** Replaces or removes the card at {@code index} (oldest-first), e.g. as a gift card inside is spent. */
    public WalletContents withReplaced(int index, @Nullable ItemStack updated) {
        List<ItemStack> next = new ArrayList<>(cards);
        if (updated == null || updated.isEmpty()) {
            next.remove(index);
            return new WalletContents(next);
        }
        next.set(index, updated);
        return new WalletContents(next, selected);
    }

    /** The card picked, or null. */
    public @Nullable ItemStack selectedCard() {
        return selected == NONE ? null : cards.get(cards.size() - 1 - selected).copy();
    }

    /** The cards newest first, the order they're picked in and shown. */
    public List<ItemStack> newestFirst() {
        return cards.reversed();
    }

    private int nextIndex() {
        return cards.size() - 1 - Math.max(selected, 0);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof WalletContents contents && ItemStack.listMatches(cards, contents.cards);
    }

    @Override
    public int hashCode() {
        return ItemStack.hashStackList(cards);
    }
}
