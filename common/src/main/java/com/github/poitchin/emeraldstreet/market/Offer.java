package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.UUID;

/**
 * A company's job offer to a trader working for another player's company: poaching. The trader decides at their employer's next
 * payday whether it's worth taking to their boss, with no dice roll, and if it is, their boss matches it or lets them go by the
 * payday after. Silence lets them go, exactly as saying so does.
 *
 * <p>It's kept on the company that made it, so it goes when that company closes or fails.
 *
 * @param trader      who is being approached
 * @param employer    the owner of the company they work for when the offer was made. If they've left it since, the offer lapses
 * @param role        what they're offered
 * @param payCents    a day's pay offered
 * @param madeDay     the day it was made
 * @param temptedDay  the payday they took it to their boss, or {@link #NOT_YET}
 * @param answer      their boss's answer so far: {@link #NO_ANSWER}, {@link #MATCH} or {@link #LET_GO}
 */
public record Offer(UUID trader, UUID employer, Staff.Role role, long payCents, long madeDay, long temptedDay, int answer) {
    public static final long NOT_YET = -1;
    public static final int NO_ANSWER = 0;
    public static final int MATCH = 1;
    public static final int LET_GO = 2;

    /** How long someone must have worked somewhere before a rival may approach them, so a new hire can't be snatched at once. */
    public static final int SETTLING_DAYS = 14;
    /** How long someone is left alone after an offer was declined, matched or taken up. */
    public static final int MEMORY_DAYS = 28;
    /** The headhunter's retainer, in days of the offered pay, paid when the offer is made and kept whatever happens. */
    public static final int RETAINER_DAYS = 3;
    /** The headhunter's fee, in days of the offered pay, paid when they move. With the retainer it's always more than a firing's severance. */
    public static final int FEE_DAYS = PlayerCompany.SEVERANCE_DAYS;
    /** The most an offer can be, as a multiple of their asking pay for that role at the offering company. */
    public static final int MAX_MULTIPLE = 3;

    static final Codec<Offer> CODEC = RecordCodecBuilder.create(i -> i.group(
            SavedCodecs.UUID.fieldOf("trader").forGetter(Offer::trader),
            SavedCodecs.UUID.fieldOf("employer").forGetter(Offer::employer),
            Staff.Role.CODEC.fieldOf("role").forGetter(Offer::role),
            Codec.LONG.fieldOf("pay").forGetter(Offer::payCents),
            Codec.LONG.fieldOf("made_day").forGetter(Offer::madeDay),
            Codec.LONG.optionalFieldOf("tempted_day", NOT_YET).forGetter(Offer::temptedDay),
            Codec.INT.optionalFieldOf("answer", NO_ANSWER).forGetter(Offer::answer)
    ).apply(i, Offer::new));

    public boolean tempted() {
        return temptedDay != NOT_YET;
    }

    long retainerCents() {
        return RETAINER_DAYS * payCents;
    }

    long feeCents() {
        return FEE_DAYS * payCents;
    }

    Offer tempt(long day) {
        return new Offer(trader, employer, role, payCents, madeDay, day, NO_ANSWER);
    }

    Offer answered(boolean match) {
        return new Offer(trader, employer, role, payCents, madeDay, temptedDay, match ? MATCH : LET_GO);
    }
}
