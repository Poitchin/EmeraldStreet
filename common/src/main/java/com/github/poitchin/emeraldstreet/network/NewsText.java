package com.github.poitchin.emeraldstreet.network;

import com.github.poitchin.emeraldstreet.market.MarketEvent;
import com.github.poitchin.emeraldstreet.market.Venture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The text of a headline or a notice, for both chat and the Terminal. */
public final class NewsText {
    private static final String ACTIVITY_PREFIX = "activity_";
    /** A notice that's an answer the Terminal gave, kept in the Inbox because money moved: its text is the status line's. */
    public static final String ANSWER_PREFIX = "answer_";

    private NewsText() {
    }

    /** @param company what to call the company, since a report's text works for any of them */
    public static Component report(int result, int line, Component company) {
        String kind = result > 0 ? "beat" : result < 0 ? "miss" : "in_line";
        return Component.translatable("emeraldstreet.report." + kind + "." + line, company);
    }

    /**
     * A headline in one of its event's wordings: 0 is the first, {@code emeraldstreet.news.<id>}, and {@code n} is
     * {@code emeraldstreet.news.<id>.<n>}. A datapack event's own text, carried in its arguments, has only the one wording.
     * Template events carry {@code template:<ticker>} and the company's name (plus any datapack fallback headline).
     */
    public static Component of(String id, List<String> args, int wording) {
        if (!args.isEmpty() && args.getFirst().startsWith(MarketEvent.TEMPLATE_ARG) && args.size() >= 2) {
            Component company = Component.translatableWithFallback(args.get(1), args.get(1));
            if (args.size() >= 3) {
                return Component.translatableWithFallback("emeraldstreet.news." + id, escapeTemplateFallback(args.get(2)), company);
            }
            String key = wording <= 0 ? "emeraldstreet.news." + id : "emeraldstreet.news." + id + "." + wording;
            return Component.translatable(key, company);
        }
        return wording <= 0 || !args.isEmpty() ? of(id, args) : Component.translatable("emeraldstreet.news." + id + "." + wording);
    }

    /** Turns a datapack template headline into a {@code TranslatableContents} fallback pattern, escaping stray {@code %}. */
    private static String escapeTemplateFallback(String raw) {
        return raw.replace("%", "%%").replace("%%company%%", "%s");
    }

    /** @param args what the text fills in, such as a trader's name */
    public static Component of(String id, List<String> args) {
        if (!args.isEmpty() && args.getFirst().startsWith(MarketEvent.TEMPLATE_ARG) && args.size() >= 2) {
            return of(id, args, 0);
        }
        // An event from a datapack carries its own headline, shown when the lang file has none.
        return args.isEmpty() ? of(id) : Component.translatableWithFallback("emeraldstreet.news." + id, "%s", ideas(args));
    }

    /** The Shop's answers and notices, whose first argument is a luxury's ID. */
    private static final Set<String> NAMES_A_LUXURY = Set.of("unknown_luxury", "price_changed", "already_subscribed", "not_subscribed",
            "luxury_bought", "luxury_bought_waiting", "luxury_renewed", "luxury_cancelled", "luxury_lapsed", "luxury_receipt", "sold_out",
            "claim_lapsed");
    /** A policy's letters, whose arguments are all item IDs: what was lost and what's paid. */
    private static final Set<String> NAMES_ITEMS = Set.of("claim_settled", "claim_settled_sundries");

    /** The arguments, with any startup idea's name ({@link Venture#ideaArg}) in the reader's language. */
    private static Object[] ideas(List<String> args) {
        Object[] filled = args.toArray();
        for (int i = 0; i < filled.length; i++) {
            if (args.get(i).startsWith(Venture.IDEA_ARG)) {
                filled[i] = idea(args.get(i));
            }
        }
        return filled;
    }

    /** A startup idea's name, in the reader's language, from {@link Venture#ideaArg}'s form: its wording and the two things it names. */
    public static Component idea(String arg) {
        String[] parts = arg.substring(Venture.IDEA_ARG.length()).split("\\.");
        if (parts.length != 3) {
            return Component.literal(arg);
        }
        try {
            return idea(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        } catch (NumberFormatException e) {
            return Component.literal(arg);
        }
    }

    public static Component idea(int template, int first, int second) {
        return Component.translatable("emeraldstreet.venture.idea." + Math.floorMod(template, Venture.IDEA_TEMPLATES),
                Component.translatable("emeraldstreet.venture.thing." + Math.floorMod(first, Venture.IDEA_THINGS)),
                Component.translatable("emeraldstreet.venture.thing." + Math.floorMod(second, Venture.IDEA_THINGS)));
    }

    /** How many taglines a startup's pitch can have ({@code emeraldstreet.venture.tagline.<n>}). */
    public static final int IDEA_TAGLINES = 16;

    /**
     * The tagline a startup pitches its idea with, in quotes, picked from the idea's name alone: the same name always has the same one,
     * and since the name says nothing of the idea, nor does its tagline.
     */
    public static Component tagline(int template, int first, int second) {
        int pick = Math.floorMod(Math.floorMod(template, Venture.IDEA_TEMPLATES) * 1031
                + Math.floorMod(first, Venture.IDEA_THINGS) * 131 + Math.floorMod(second, Venture.IDEA_THINGS) * 17, IDEA_TAGLINES);
        return Component.translatable("emeraldstreet.venture.quoted", Component.translatable("emeraldstreet.venture.tagline." + pick));
    }

    /** An item's name, in the reader's language, from its ID. One no longer registered is called by its ID. */
    public static Component item(String id) {
        Identifier key = Identifier.tryParse(id);
        return key == null ? Component.literal(id) : BuiltInRegistries.ITEM.getOptional(key)
                .map(item -> item.getDefaultInstance().getHoverName()).orElse(Component.literal(id));
    }

    /**
     * A luxury's name, in the reader's language: {@code emeraldstreet.luxury.<namespace>.<path>}. One from a datapack with no lang line
     * is called by its ID.
     */
    public static Component luxury(String id) {
        return Component.translatableWithFallback(luxuryKey(id), id);
    }

    public static String luxuryKey(String id) {
        return "emeraldstreet.luxury." + id.replace(':', '.');
    }

    /** What the Terminal said to a request, as its status line shows it. */
    public static Component status(String key, List<String> args) {
        Object[] filled = args.toArray();
        if (NAMES_A_LUXURY.contains(key) && filled.length > 0) {
            filled[0] = luxury(args.getFirst());
        }
        return Component.translatable("emeraldstreet.status." + key, filled);
    }

    /** A notice, in full, as the Inbox shows it. */
    public static Component notice(String key, List<String> args) {
        if (key.startsWith(ANSWER_PREFIX)) {
            return status(key.substring(ANSWER_PREFIX.length()), args);
        }
        Object[] filled = ideas(args);
        if (NAMES_A_LUXURY.contains(key) && filled.length > 0) {
            filled[0] = luxury(args.getFirst());
        }
        if (NAMES_ITEMS.contains(key)) {
            for (int i = 0; i < filled.length; i++) {
                filled[i] = item(args.get(i));
            }
        }
        if (key.equals("card_used") && args.size() == 3 && args.get(2).equals("1")) {
            return Component.translatable("emeraldstreet.notice.card_used_one", filled);
        }
        return Component.translatable("emeraldstreet.notice." + key, filled);
    }

    /** One line of an account's cash activity, for the Bank's Activity view. */
    public static Component activity(String kind, List<String> args) {
        Object[] filled = args.toArray();
        if (kind.equals("shop") && filled.length > 0) {
            filled[0] = luxury(args.getFirst());
        }
        return Component.translatable("emeraldstreet.activity." + kind, filled);
    }

    public static Component of(String id) {
        String key = "emeraldstreet.news." + id;
        if (id.startsWith(ACTIVITY_PREFIX)) {
            // A company from a datapack won't have a headline written for it.
            return Component.translatableWithFallback(key, "Investors rush to %s after a week of suspiciously hard work",
                    id.substring(ACTIVITY_PREFIX.length()).toUpperCase(Locale.ROOT));
        }
        return Component.translatable(key);
    }
}
