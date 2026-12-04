package com.github.poitchin.emeraldstreet.content;

import java.util.List;

/**
 * The looks a bank card can be ordered in, chosen on the Bank's Card tab. Only a look: every design pays the same, and the server keeps
 * the one chosen with the account's card so the card handed over wears it. The first is the exchange's green, which cards ordered before
 * there was a choice keep.
 */
public final class CardDesign {
    public static final String EMERALD = "emerald";
    public static final List<String> ALL = List.of(EMERALD, "slate", "banknote", "ore", "night");

    private CardDesign() {
    }

    /** The design asked for if it's one there is, else the exchange's green: a card's saved design is never trusted beyond its look. */
    public static String known(String design) {
        return ALL.contains(design) ? design : EMERALD;
    }
}
