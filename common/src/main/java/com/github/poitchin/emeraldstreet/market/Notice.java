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
 * @param read whether the player has read it, in the Inbox or at the foot of the Terminal's screen. Only an Inbox letter is ever
 *             unread; saves from before letters were read have every one read
 */
public record Notice(String key, List<String> args, long step, boolean read) {
    public static final long UNDATED = -1;
    public static final Codec<Notice> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("key").forGetter(Notice::key),
            Codec.STRING.listOf().fieldOf("args").forGetter(Notice::args),
            Codec.LONG.optionalFieldOf("step", UNDATED).forGetter(Notice::step),
            Codec.BOOL.optionalFieldOf("read", true).forGetter(Notice::read)
    ).apply(i, Notice::new));

    public Notice(String key, List<String> args, long step) {
        this(key, args, step, true);
    }

    /**
     * The notices that want something of the owner soon, or tell them their firm is gone: a margin warning or call, a camp, a harvest to
     * replant, a scandal, a strike, a raise request, a tempting offer, a missed payday, a bankruptcy and unpaid tax. They play a sound when
     * they arrive and show even when only urgent ones are wanted. Whether something still waits for an answer is read from the state,
     * never from these.
     */
    private static final Set<String> URGENT = Set.of("margin_warning", "margin_call", "voyage_camped", "voyage_camped_push",
            "voyage_camped_turn_back", "crop_harvest", "crop_blight", "crop_blight_insured", "scandal_found", "strike_started",
            "company_raise_asked", "poach_tempted", "company_missed_payday", "company_bankrupt", "company_owner_away", "company_receivership",
            "tax_debt", "tax_fined");

    public Notice(String key, List<String> args) {
        this(key, args, UNDATED);
    }

    public boolean dated() {
        return step != UNDATED;
    }

    Notice datedAt(long hour) {
        return dated() ? this : new Notice(key, args, hour, read);
    }

    Notice unread() {
        return new Notice(key, args, step, false);
    }

    Notice asRead() {
        return read ? this : new Notice(key, args, step, true);
    }

    /** Whether this says what {@code key} and {@code args} say. */
    boolean says(String key, List<String> args) {
        return this.key.equals(key) && this.args.equals(args);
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
