package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;

/**
 * A villager's workplace temperament. Hidden from players: it only shows in how they perform in each role, how their morale reacts
 * to company results, and how their advice leans. Decoupled from {@link Trader.Personality} so employees and NPC stock traders evolve
 * independently, while reading legacy uppercase {@link Trader.Personality} names from older saves.
 */
public enum Temperament {
    /** Thrives on good weeks, rattles in bad ones; strong Manager on steady firms, volatile morale. */
    MOMENTUM,
    /** Bold and creative, for better or worse; weak Accountant, reckless advice. */
    MAVERICK,
    /** Steady, careful and frugal; strong Accountant, unbiased advice, slow raise creep. */
    METHODICAL,
    /** Unflappable and gloomy; never strikes or quits over morale, dampens the office as Manager. */
    STOIC;

    public String id() {
        return SavedCodecs.lowerCase(this);
    }

    /** Maps a legacy {@link Trader.Personality} to its matching workplace temperament. */
    static Temperament from(Trader.Personality personality) {
        return switch (personality) {
            case TREND_CHASER -> MOMENTUM;
            case RUMOR_BELIEVER -> MAVERICK;
            case VALUE_INVESTOR -> METHODICAL;
            case PERMABEAR -> STOIC;
        };
    }

    /** Writes lowercase IDs and reads both lowercase IDs and legacy uppercase {@link Trader.Personality} names. */
    static final Codec<Temperament> CODEC = Codec.STRING.xmap(key -> switch (key) {
        case "momentum", "TREND_CHASER" -> MOMENTUM;
        case "maverick", "RUMOR_BELIEVER" -> MAVERICK;
        case "methodical", "VALUE_INVESTOR" -> METHODICAL;
        case "stoic", "PERMABEAR" -> STOIC;
        default -> METHODICAL;
    }, Temperament::id);
}
