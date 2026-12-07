package com.github.poitchin.emeraldstreet.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.github.poitchin.emeraldstreet.market.Staff;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** Every word the Terminal explains is one {@link Glossary} entry, and its line says no figure the code doesn't fill in. */
class HandbookTest {
    private static final String PREFIX = "emeraldstreet.help.";
    private static final Pattern PLACEHOLDER = Pattern.compile("%(\\d+\\$)?s");

    private static JsonObject lang() throws IOException {
        try (InputStreamReader reader = new InputStreamReader(Objects.requireNonNull(
                HandbookTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    @Test
    void everyExplanationIsAGlossaryEntryAndEveryEntryHasOne() throws IOException {
        JsonObject lang = lang();
        Set<String> inLang = new TreeSet<>();
        for (String key : lang.keySet()) {
            if (key.startsWith(PREFIX)) {
                inLang.add(key);
            }
        }
        Set<String> inGlossary = new TreeSet<>();
        for (Glossary term : Glossary.values()) {
            if (term.tooltip()) {
                inGlossary.add(term.key());
            }
        }
        Set<String> stray = new TreeSet<>(inLang);
        stray.removeAll(inGlossary);
        assertEquals(Set.of(), stray, "help lines with no Glossary entry");
        Set<String> missing = new TreeSet<>(inGlossary);
        missing.removeAll(inLang);
        assertEquals(Set.of(), missing, "Glossary entries with no help line");
    }

    @Test
    void everyFigureIsFilledInByTheCodeNeverWrittenByHand() throws IOException {
        JsonObject lang = lang();
        for (Glossary term : Glossary.values()) {
            if (!term.tooltip()) {
                continue;
            }
            String text = lang.get(term.key()).getAsString();
            String bare = text.replace("%%", "");
            Matcher matcher = PLACEHOLDER.matcher(bare);
            int placeholders = 0;
            while (matcher.find()) {
                placeholders++;
            }
            assertEquals(term.constants().length + term.ownFigures(), placeholders, term + ": " + text);
            assertFalse(PLACEHOLDER.matcher(bare).replaceAll("").matches("(?s).*\\d.*"), term + " writes a figure by hand: " + text);
            for (Object constant : term.constants()) {
                assertInstanceOf(Number.class, constant, term.toString());
            }
        }
    }

    @Test
    void aTermIsGivenExactlyTheFiguresItTakes() {
        for (Glossary term : Glossary.values()) {
            if (!term.tooltip()) {
                assertThrows(IllegalStateException.class, term::help, term + " has no tooltip to show");
                continue;
            }
            Object[] right = new Object[term.ownFigures()];
            Arrays.fill(right, "x");
            assertNotNull(term.help(right), term.toString());
            assertThrows(IllegalArgumentException.class, () -> term.help(new Object[term.ownFigures() + 1]), term.toString());
        }
    }

    @Test
    void everyRoleIsExplained() {
        for (Staff.Role role : Staff.Role.values()) {
            assertEquals(PREFIX + "role_" + role.id(), Glossary.role(role).key());
        }
    }

    @Test
    void everyChapterHasSomethingInItAndTheTooltipOnlyTermsAreAChoice() {
        Set<Glossary.Chapter> used = EnumSet.noneOf(Glossary.Chapter.class);
        Set<Glossary> tooltipOnly = EnumSet.noneOf(Glossary.class);
        for (Glossary term : Glossary.values()) {
            used.add(term.chapter());
            if (term.chapter() == Glossary.Chapter.NONE) {
                tooltipOnly.add(term);
            }
        }
        assertEquals(EnumSet.allOf(Glossary.Chapter.class), used);
        // Instructions for one key or field, not words to learn. Leaving a word out of the handbook is a choice made here.
        assertEquals(EnumSet.of(Glossary.HOLDINGS_MARGIN, Glossary.OFFER_PERCENT, Glossary.ROLE_SLOTS, Glossary.HIRE_PERSON,
                Glossary.FIRE_PERSON, Glossary.FIRM_REPORT), tooltipOnly);
    }

    /** Every term in a chapter has its name in the book, and a term whose tooltip takes the player's own figures says it in general words. */
    @Test
    void everyEntryInTheBookHasItsNameAndWordsAnyoneCanRead() throws IOException {
        JsonObject lang = lang();
        for (Glossary term : Glossary.values()) {
            boolean inBook = term.chapter() != Glossary.Chapter.NONE;
            assertEquals(inBook, lang.has(term.termKey()), term + (inBook ? " has no name in the book" : " is tooltip only, so has no name"));
            if (!term.tooltip()) {
                assertTrue(inBook, term + " has neither a tooltip nor a place in the book");
                assertTrue(lang.has(term.entryKey()), term + " is in the book only, so needs its entry");
            }
            boolean general = inBook && term.ownFigures() > 0;
            assertEquals(general, lang.has(term.shortKey()), term + (general ? " needs words in general" : " needs no words in general"));
            if (general) {
                String text = lang.get(term.shortKey()).getAsString().replace("%%", "");
                Matcher matcher = PLACEHOLDER.matcher(text);
                int placeholders = 0;
                while (matcher.find()) {
                    placeholders++;
                }
                assertEquals(term.shortConstants().length, placeholders, term + ": " + text);
            }
        }
        for (Glossary.Chapter chapter : Glossary.Chapter.values()) {
            String key = "emeraldstreet.handbook.chapter." + chapter.name().toLowerCase(java.util.Locale.ROOT);
            assertEquals(chapter != Glossary.Chapter.NONE, lang.has(key), key);
            assertEquals(chapter != Glossary.Chapter.NONE, lang.has(key + ".intro"), key + ".intro");
        }
    }

    /** No line of the book's own writes a figure: page numbers and counts are filled in by the screen. */
    @Test
    void noHandbookLineWritesAFigure() throws IOException {
        JsonObject lang = lang();
        for (String key : lang.keySet()) {
            if (key.startsWith("emeraldstreet.handbook.")) {
                String text = lang.get(key).getAsString().replace("%%", "");
                assertFalse(PLACEHOLDER.matcher(text).replaceAll("").matches("(?s).*\\d.*"), key + " writes a figure by hand: " + text);
            }
        }
    }

    private static int placeholders(JsonObject lang, String key) {
        Matcher matcher = PLACEHOLDER.matcher(lang.get(key).getAsString().replace("%%", ""));
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    /** An entry's body and aside, where the book has them, are filled with exactly the figures the code gives them. */
    @Test
    void entriesAndAsidesTakeTheirFigures() throws IOException {
        JsonObject lang = lang();
        for (Glossary term : Glossary.values()) {
            if (term.chapter() == Glossary.Chapter.NONE) {
                assertFalse(lang.has(term.entryKey()) || lang.has(term.asideKey()), term + " is tooltip only, so has no entry");
                continue;
            }
            if (lang.has(term.entryKey())) {
                assertEquals(term.entryFigures().length, placeholders(lang, term.entryKey()), term.entryKey());
            } else {
                assertEquals(0, term.entryFigures().length, term + " fills figures into an entry it doesn't have");
            }
            if (lang.has(term.asideKey())) {
                assertEquals(0, placeholders(lang, term.asideKey()), term.asideKey());
            }
        }
    }

    /** Every explainer has its title and exactly its paragraphs, each with the figures it's given, and the terms it leans on. */
    @Test
    void everyExplainerHasItsTitleAndParagraphs() throws IOException {
        JsonObject lang = lang();
        for (Handbook.Piece piece : Handbook.Piece.values()) {
            assertTrue(lang.has(piece.titleKey()), piece.titleKey());
            assertTrue(piece.paragraphs() > 0, piece + " has no paragraphs");
            for (int p = 1; p <= piece.paragraphs(); p++) {
                assertTrue(lang.has(piece.paragraphKey(p)), piece.paragraphKey(p));
                assertEquals(piece.figures(p).length, placeholders(lang, piece.paragraphKey(p)), piece.paragraphKey(p));
            }
            assertFalse(lang.has(piece.paragraphKey(piece.paragraphs() + 1)), piece + " has a paragraph it doesn't count");
            assertFalse(piece.see().isEmpty(), piece + " leans on no terms");
            for (Glossary term : piece.see()) {
                assertNotEquals(Glossary.Chapter.NONE, term.chapter(), piece + " links to " + term + ", which isn't in the book");
            }
            assertNotEquals(Glossary.Chapter.NONE, piece.chapter(), piece.toString());
        }
        String prefix = "emeraldstreet.handbook.piece.";
        for (String key : lang.keySet()) {
            if (key.startsWith(prefix)) {
                String id = key.substring(prefix.length(), key.lastIndexOf('.'));
                assertTrue(Arrays.stream(Handbook.Piece.values()).anyMatch(piece -> piece.id().equals(id)), key + " belongs to no explainer");
            }
        }
    }

    /** The foreword and Street Talk have all their lines, which take no figures: slang describes nothing in the game. */
    @Test
    void theForewordAndStreetTalkAreWritten() throws IOException {
        JsonObject lang = lang();
        List<String> keys = new ArrayList<>(List.of("emeraldstreet.handbook.foreword", "emeraldstreet.handbook.street_talk",
                "emeraldstreet.handbook.street_talk.intro"));
        for (int p = 1; p <= Handbook.FOREWORD_PARAGRAPHS; p++) {
            keys.add("emeraldstreet.handbook.foreword." + p);
        }
        for (Handbook.Slang slang : Handbook.Slang.values()) {
            keys.add(slang.termKey());
            keys.add(slang.key());
        }
        for (String key : keys) {
            assertTrue(lang.has(key), key);
            assertEquals(0, placeholders(lang, key), key);
        }
    }

    /** Every {@code emeraldstreet.handbook.*} line belongs to the book's frame, a chapter, a term or an explainer. */
    @Test
    void everyHandbookLineBelongsToTheBook() throws IOException {
        JsonObject lang = lang();
        Set<String> valid = new TreeSet<>(Set.of(
                "emeraldstreet.handbook.subtitle", "emeraldstreet.handbook.issued", "emeraldstreet.handbook.contents",
                "emeraldstreet.handbook.index", "emeraldstreet.handbook.index_help", "emeraldstreet.handbook.small_print",
                "emeraldstreet.handbook.continued", "emeraldstreet.handbook.see_also", "emeraldstreet.handbook.foreword",
                "emeraldstreet.handbook.street_talk", "emeraldstreet.handbook.street_talk.intro"));
        for (int p = 1; p <= Handbook.FOREWORD_PARAGRAPHS; p++) {
            valid.add("emeraldstreet.handbook.foreword." + p);
        }
        for (Handbook.Slang slang : Handbook.Slang.values()) {
            valid.add(slang.termKey());
            valid.add(slang.key());
        }
        for (Glossary.Chapter chapter : Glossary.Chapter.values()) {
            if (chapter != Glossary.Chapter.NONE) {
                String id = "emeraldstreet.handbook.chapter." + chapter.name().toLowerCase(java.util.Locale.ROOT);
                valid.add(id);
                valid.add(id + ".intro");
            }
        }
        for (Glossary term : Glossary.values()) {
            if (term.chapter() != Glossary.Chapter.NONE) {
                valid.add(term.termKey());
                valid.add(term.entryKey());
                valid.add(term.asideKey());
                if (term.ownFigures() > 0) {
                    valid.add(term.shortKey());
                }
            }
        }
        for (Handbook.Piece piece : Handbook.Piece.values()) {
            valid.add(piece.titleKey());
            for (int p = 1; p <= piece.paragraphs(); p++) {
                valid.add(piece.paragraphKey(p));
            }
        }
        Set<String> stray = new TreeSet<>();
        for (String key : lang.keySet()) {
            if (key.startsWith("emeraldstreet.handbook.") && !valid.contains(key)) {
                stray.add(key);
            }
        }
        assertEquals(Set.of(), stray, "stray handbook lang lines");
    }

    /**
     * Every piece of the book names the parts of the game it describes, and every part's files are there, so a change to them can
     * find the prose to read again.
     */
    @Test
    void everyPieceNamesWhatItDescribes() {
        for (Glossary term : Glossary.values()) {
            assertEquals(term.chapter() != Glossary.Chapter.NONE, !term.topics().isEmpty(), term + "'s topics");
        }
        for (Handbook.Piece piece : Handbook.Piece.values()) {
            assertFalse(piece.topics().isEmpty(), piece + "'s topics");
        }
        for (Handbook.Topic topic : Handbook.Topic.values()) {
            for (String file : topic.files()) {
                assertTrue(java.nio.file.Files.exists(java.nio.file.Path.of("src/main/java/com/github/poitchin/emeraldstreet", file)),
                        topic + " names " + file + ", which isn't there");
            }
        }
    }
}
