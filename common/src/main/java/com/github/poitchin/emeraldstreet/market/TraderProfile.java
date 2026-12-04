package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Optional;

/**
 * One trader's data file. Only its name and personality are required. Each habit left out is drawn from the trader's ID, so the
 * same file gives a slightly different trader in every world.
 *
 * <p>Every habit a file sets must lie in the same range the drawn ones come from. A datapack can choose where in that range a
 * trader sits, but can't make one that trades bigger or faster than {@code BalanceTest} has tried to exploit.
 *
 * @param name a display name, which must have a space so that it can't be mistaken for a player's
 * @param look which vanilla villager type it looks like on the Terminal, one of {@link Trader#LOOKS}
 */
public record TraderProfile(String name, Trader.Personality personality, boolean enabled, Optional<Integer> stake,
                            Optional<Double> positionShare, Optional<Integer> lookback, Optional<Double> threshold,
                            Optional<Integer> hold, Optional<Double> attention, Optional<Double> valueMargin,
                            Optional<String> look) {
    public static final int MIN_STAKE = 200;
    public static final int MAX_STAKE = 600;
    static final double MIN_POSITION_SHARE = 0.12;
    static final double MAX_POSITION_SHARE = 0.32;
    static final int MIN_LOOKBACK = 6;
    static final int MAX_LOOKBACK = 36;
    static final double MIN_THRESHOLD = 0.02;
    static final double MAX_THRESHOLD = 0.06;
    static final int MIN_HOLD = 12;
    static final int MAX_HOLD = 60;
    static final double MIN_ATTENTION = 0.5;
    static final double MAX_ATTENTION = 0.9;
    static final double MIN_VALUE_MARGIN = 0.05;
    static final double MAX_VALUE_MARGIN = 0.15;
    /** Fits the rankings and a headline. */
    static final int MAX_NAME_LENGTH = 24;

    private static final Codec<String> NAME = Codec.STRING.validate(name -> {
        String trimmed = name.strip();
        if (!trimmed.equals(name) || name.length() > MAX_NAME_LENGTH || !name.contains(" ")) {
            return DataResult.error(() -> "A trader's name needs a space and at most " + MAX_NAME_LENGTH + " characters: " + name);
        }
        return DataResult.success(name);
    });

    private static final Codec<Trader.Personality> PERSONALITY = SavedCodecs.strict(Trader.Personality.values(), SavedCodecs::lowerCase,
            "personality");

    private static final Codec<String> LOOK = Codec.STRING.validate(look -> Trader.LOOKS.contains(look)
            ? DataResult.success(look) : DataResult.error(() -> "Unknown look " + look + ", expected one of " + Trader.LOOKS));

    public static final Codec<TraderProfile> CODEC = RecordCodecBuilder.create(i -> i.group(
            NAME.fieldOf("name").forGetter(TraderProfile::name),
            PERSONALITY.fieldOf("personality").forGetter(TraderProfile::personality),
            Codec.BOOL.optionalFieldOf("enabled", true).forGetter(TraderProfile::enabled),
            Codec.intRange(MIN_STAKE, MAX_STAKE).optionalFieldOf("stake").forGetter(TraderProfile::stake),
            Codec.doubleRange(MIN_POSITION_SHARE, MAX_POSITION_SHARE).optionalFieldOf("position_share").forGetter(TraderProfile::positionShare),
            Codec.intRange(MIN_LOOKBACK, MAX_LOOKBACK).optionalFieldOf("lookback").forGetter(TraderProfile::lookback),
            Codec.doubleRange(MIN_THRESHOLD, MAX_THRESHOLD).optionalFieldOf("threshold").forGetter(TraderProfile::threshold),
            Codec.intRange(MIN_HOLD, MAX_HOLD).optionalFieldOf("hold").forGetter(TraderProfile::hold),
            Codec.doubleRange(MIN_ATTENTION, MAX_ATTENTION).optionalFieldOf("attention").forGetter(TraderProfile::attention),
            Codec.doubleRange(MIN_VALUE_MARGIN, MAX_VALUE_MARGIN).optionalFieldOf("value_margin").forGetter(TraderProfile::valueMargin),
            LOOK.optionalFieldOf("look").forGetter(TraderProfile::look)
    ).apply(i, TraderProfile::new));

    /** A profile with every habit drawn from the trader's ID. */
    public static TraderProfile of(String name, Trader.Personality personality) {
        return new TraderProfile(name, personality, true, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }
}
