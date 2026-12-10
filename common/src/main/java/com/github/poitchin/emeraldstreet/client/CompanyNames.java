package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Exchange;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

/**
 * Names the founding form suggests: a first word and a last from the business type's lists, joined by a space. They're proper
 * names, so like staff names ({@code Person.FIRST_NAMES}) they're the same in every language. Only text for the name box: the
 * player can change it, and the server checks it like any typed name.
 */
final class CompanyNames {
    /** Each type's first and last words; every pairing is a name the server takes ({@code CompanyNamesTest}). */
    static final Map<String, Words> WORDS = Map.of(
            "farmers_coop", new Words(
                    List.of("Haybale", "Pumpkin", "Beetroot", "Furrow", "Wheatley", "Carrot", "Barnaby", "Muddy"),
                    List.of("Co-op", "Growers", "Farms", "& Sons", "Acres", "Harvest", "Mutual")),
            "quarry", new Words(
                    List.of("Flint", "Gravel", "Bedrock", "Deepdown", "Granite", "Cobble", "Tuff", "Shaft"),
                    List.of("Works", "Quarry", "& Sons", "Mining", "Digs", "Holes", "Pits")),
            "trading_post", new Words(
                    List.of("Haggle", "Barter", "Bargain", "Emerald", "Discount", "Markup", "Counter", "Shelfy"),
                    List.of("Mart", "Bazaar", "& Co.", "Traders", "Goods", "Depot", "Stores")),
            "end_expedition", new Words(
                    List.of("Voidward", "Chorus", "Elytra", "Shulker", "Farstar", "Outer", "Purpur", "Dragon"),
                    List.of("Voyages", "Charter", "Survey", "Company", "Outfit", "Ltd.", "Trust")),
            "disruptive_startup", new Words(
                    List.of("Blockly", "Synergy", "Pivotr", "Cubify", "Craftly", "Minr", "Disrupt", "Hustl"),
                    List.of("Labs", "AI", "Inc", "Hub", "Dynamics", "Studio", "Systems", "Cloud")));
    /** How many pairings are tried for one that isn't the name already in the box. */
    private static final int TRIES = 64;

    record Words(List<String> firsts, List<String> lasts) {
    }

    private CompanyNames() {
    }

    /** A name for the type that the server would take and that isn't {@code current}, or empty when the type has no words. */
    static Optional<String> suggest(String typeId, String current, Random random) {
        Words words = WORDS.get(typeId);
        if (words == null) {
            return Optional.empty();
        }
        for (int i = 0; i < TRIES; i++) {
            String name = words.firsts().get(random.nextInt(words.firsts().size())) + " "
                    + words.lasts().get(random.nextInt(words.lasts().size()));
            if (Exchange.validName(name) && !name.equalsIgnoreCase(current.strip())) {
                return Optional.of(name);
            }
        }
        return Optional.empty();
    }
}
