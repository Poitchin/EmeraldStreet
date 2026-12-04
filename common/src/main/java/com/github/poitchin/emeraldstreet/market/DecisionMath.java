package com.github.poitchin.emeraldstreet.market;

import java.util.SplittableRandom;

/** Small sums the decisions share. Each draws from the stream it is given exactly as the decision did before. */
final class DecisionMath {
    private DecisionMath() {
    }

    /** Which word a value earns: how many of the ascending {@code edges} it is above, from 0 to {@code edges.length}. */
    static int tier(double value, double[] edges) {
        int tier = 0;
        for (double edge : edges) {
            if (value > edge) {
                tier++;
            }
        }
        return tier;
    }

    /**
     * One step of a value that keeps {@code persistence} of itself each step, with fresh noise scaled so that it settles at a spread
     * of {@code spread}. Draws one Gaussian.
     */
    static double persistentStep(double value, double persistence, double spread, SplittableRandom random) {
        return persistence * value + Math.sqrt(1 - persistence * persistence) * spread * random.nextGaussian();
    }
}
