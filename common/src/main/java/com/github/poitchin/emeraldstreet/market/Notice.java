package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;
import java.util.Set;

/**
 * A private message for an account's owner, kept until they are online and then in their Inbox. Its text is
 * {@code emeraldstreet.notice.<key>}.
 *
 * @param step the market hour it happened in, or {@link #UNDATED} until the hour it was written in ends. Saves from before the Inbox
 *             have none, and get the hour they're next dated in
 */
public record Notice(String key, List<String> args, long step) {
    public static final long UNDATED = -1;
    public static final Codec<Notice> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("key").forGetter(Notice::key),
            Codec.STRING.listOf().fieldOf("args").forGetter(Notice::args),
            Codec.LONG.optionalFieldOf("step", UNDATED).forGetter(Notice::step)
    ).apply(i, Notice::new));

    /**
     * The notices that want something of the owner soon: a margin warning or call, a camp, a harvest to replant, a scandal, a strike, a
     * raise request, a tempting offer, a missed payday and unpaid tax. They play a sound when they arrive. Whether something still waits
     * for an answer is read from the state, never from these.
     */
    private static final Set<String> URGENT = Set.of("margin_warning", "margin_call", "voyage_camped", "voyage_camped_push",
            "voyage_camped_turn_back", "crop_harvest", "crop_blight", "crop_blight_insured", "scandal_found", "strike_started",
            "company_raise_asked", "poach_tempted", "company_missed_payday", "company_owner_away", "company_receivership",
            "tax_debt", "tax_fined");

    public Notice(String key, List<String> args) {
        this(key, args, UNDATED);
    }

    public boolean dated() {
        return step != UNDATED;
    }

    Notice datedAt(long hour) {
        return dated() ? this : new Notice(key, args, hour);
    }

    public boolean urgent() {
        return URGENT.contains(key);
    }

    /** What a notice is about, for its title: {@code market}, {@code company} or {@code ministry}. */
    public static String kind(String key) {
        if (key.startsWith("tax_") || key.startsWith("loan_")) {
            return "ministry";
        }
        if (key.startsWith("company_") || key.startsWith("strike_") || key.startsWith("scandal_") || key.startsWith("poach_")
                || key.startsWith("voyage_") || key.startsWith("crop_") || key.startsWith("dig_") || key.startsWith("venture_")
                || key.startsWith("shelves_")) {
            return "company";
        }
        return "market";
    }
}
