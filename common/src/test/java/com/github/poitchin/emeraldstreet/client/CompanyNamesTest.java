package com.github.poitchin.emeraldstreet.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Exchange;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The founding form's suggested names: every one the server takes, every type has its own, and never the name already in the box. */
class CompanyNamesTest {
    @Test
    void everyNameTheListsCanMakeIsOneTheServerTakes() {
        for (BusinessType type : BusinessType.ALL) {
            CompanyNames.Words words = CompanyNames.WORDS.get(type.id());
            assertTrue(words != null, type.id() + " has no words for names");
            assertTrue(words.firsts().size() >= 5 && words.lasts().size() >= 5, type.id() + " needs words enough to roll more than a few names");
            for (String first : words.firsts()) {
                for (String last : words.lasts()) {
                    assertTrue(Exchange.validName(first + " " + last), type.id() + " suggests a name the server refuses: " + first + " " + last);
                }
            }
        }
    }

    @Test
    void eachTradeHasWordsOfItsOwn() {
        Set<String> seen = new HashSet<>();
        for (CompanyNames.Words words : CompanyNames.WORDS.values()) {
            assertTrue(seen.add(String.join(",", words.firsts())), "two trades share their words");
        }
    }

    @Test
    void aSuggestionIsNeverTheNameAlreadyInTheBox() {
        Random random = new Random(1);
        String name = "";
        for (int i = 0; i < 200; i++) {
            String next = CompanyNames.suggest("quarry", name, random).orElseThrow();
            assertNotEquals(name.toLowerCase(), next.toLowerCase());
            name = next;
        }
        assertFalse(CompanyNames.suggest("no_such_trade", "", random).isPresent(), "a type with no words suggests nothing");
    }
}
