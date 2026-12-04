package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Staff working to rule together until the owner answers their demands. It starts on a payday when at least {@link #MIN_STRIKERS} of
 * the staff, and at least half of them, are disgruntled or worse. Each striker asks what they'd ask in a raise request, all as one
 * request, and does {@link #WORK_SHARE} of their usual work until it ends, paid in full, so a strike never saves money.
 *
 * <p>The answer is heard on the next payday. Granting pays each striker what they asked and ends it. Refusing, or silence, is a
 * refusal for each of them and the strike goes on, and the {@link #WALKOUT_REFUSALS}th refusal sends them out together, each paid
 * what they're owed and half their severance. Nothing here is random. {@code StrikeTest} checks that silence is exactly a refusal.
 *
 * @param startDay the payday it started
 * @param demands  a day's pay each striker asks for, by trader ID
 * @param answer   {@link Staff#NO_ANSWER}, {@link Staff#GRANTED} or {@link Staff#REFUSED}, which can be changed until payday
 * @param refusals paydays it has already been refused, or met with silence
 */
public record Strike(long startDay, Map<String, Long> demands, int answer, int refusals) {
    public static final int MIN_STRIKERS = 2;
    /** Days after a strike starts before the next can. */
    public static final int COOLDOWN_DAYS = 28;
    /** How much of their usual work a striker does. */
    public static final double WORK_SHARE = 0.5;
    /** The refusal that ends it in a walkout. */
    public static final int WALKOUT_REFUSALS = 2;
    /** The worst moods, from disgruntled on, that bring someone out. */
    static final int STRIKING_MOOD = 2;

    public static final Codec<Strike> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("start_day").forGetter(Strike::startDay),
            Codec.unboundedMap(Codec.STRING, Codec.LONG).fieldOf("demands").forGetter(Strike::demands),
            Codec.INT.optionalFieldOf("answer", Staff.NO_ANSWER).forGetter(Strike::answer),
            Codec.INT.optionalFieldOf("refusals", 0).forGetter(Strike::refusals)
    ).apply(i, Strike::new));

    public Strike {
        demands = Map.copyOf(new LinkedHashMap<>(demands));
        answer = answer == Staff.GRANTED || answer == Staff.REFUSED ? answer : Staff.NO_ANSWER;
    }

    public boolean striking(UUID trader) {
        return demands.containsKey(trader.toString());
    }

    /** What the striker asks for, or 0 for someone not on strike. */
    public long demand(UUID trader) {
        return demands.getOrDefault(trader.toString(), 0L);
    }

    Strike answered(int answer) {
        return new Strike(startDay, demands, answer, refusals);
    }

    /** Refused once more, waiting for the next payday's answer. */
    Strike refused() {
        return new Strike(startDay, demands, Staff.NO_ANSWER, refusals + 1);
    }

    Strike with(Map<String, Long> demands) {
        return new Strike(startDay, demands, answer, refusals);
    }
}
