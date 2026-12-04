package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.SplittableRandom;

/**
 * What a company's manager last advised the owner, kept until they change their mind. It's only ever shown, never acted on: an
 * owner who doesn't read it keeps whatever they chose, so advice can't pay an absent owner.
 *
 * @param choice  what they advise, whose meaning depends on the decision, or {@link #NO_CHOICE}
 * @param advisor the manager's name when they gave it
 * @param line    which of the {@link #LINES} ways of saying it. None of them hint at their personality
 */
public record Advice(int choice, String advisor, int line) {
    public static final int NO_CHOICE = -1;
    public static final int LINES = 3;
    public static final Advice NONE = new Advice(NO_CHOICE, "", 0);

    static final Codec<Advice> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("choice").forGetter(Advice::choice),
            Codec.STRING.optionalFieldOf("advisor", "").forGetter(Advice::advisor),
            Codec.INT.optionalFieldOf("line", 0).forGetter(Advice::line)
    ).apply(i, (choice, advisor, line) -> new Advice(Math.max(NO_CHOICE, choice), advisor, Math.floorMod(line, LINES))));

    public boolean given() {
        return choice != NO_CHOICE;
    }

    /** The manager's advice, keeping the same words if they're only repeating themselves. */
    Advice update(Staff manager, int choice, SplittableRandom random) {
        int newLine = random.nextInt(LINES);
        return choice == this.choice && manager.name().equals(advisor) ? this : new Advice(choice, manager.name(), newLine);
    }

    /** How far a manager of this skill misjudges, in units of their usual misjudgement. */
    static double noise(Staff manager) {
        return 1 / Math.max(0.25, manager.skill);
    }
}
