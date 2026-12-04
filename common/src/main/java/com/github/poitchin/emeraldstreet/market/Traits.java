package com.github.poitchin.emeraldstreet.market;

/**
 * How a personality does each job, in one place. All hidden: a player only sees what these do to results, never the figures. Any
 * person can take any role, and their personality decides how they go wrong in it.
 *
 * @param managerWell  how much of a usual manager's boost they give while the company is doing well
 * @param managerPoor  and while it isn't
 * @param saving       how much of a usual accountant's saving they find
 * @param fraud        how likely their books are to turn out creative, against the usual
 * @param needy        how much more pay they want while their savings are gone
 * @param companyMood  how strongly the company's results move their morale, against the usual
 * @param gloom        how far below everyone else their morale settles
 * @param expectations how fast what they think they're worth grows, against the usual
 * @param envious      whether a windfall week of their own trading makes the job feel beneath them
 * @param stoic        whether they expected nothing better: they never strike, and never quit over morale
 * @param gloomsOthers whether managing, they lower everyone else's morale
 * @param voyage       how far they lean at an End camp, as a share of the leg's haul, after a good leg and after a loss
 * @param shelves      how far they lean in reading the market for a trading post
 * @param venture      how far they lean in judging a startup's idea
 * @param dig          how far they lean in reading the rock, where more is more dangerous
 * @param contentBoost extra work multiplier as Worker or Crew Lead while content ({@code morale >= USUAL_MORALE})
 * @param raiseLift    morale lift when a raise or counter-offer is granted
 */
record Traits(double managerWell, double managerPoor, double saving, double fraud, double needy, double companyMood, double gloom,
              double expectations, boolean envious, boolean stoic, boolean gloomsOthers, Lean voyage, Lean shelves, Lean venture, Lean dig,
              double contentBoost, double raiseLift) {
    private static final double NEEDY = 1.1;
    private static final double USUAL_RAISE_LIFT = 0.15;

    /** Momentum: the best manager while things go well and makes a bad run worse. Whatever worked last time. */
    static final Traits MOMENTUM = new Traits(1.4, -0.5, 1.0, 1.0, NEEDY, 3, 0, 1, true, false, false,
            new Lean(0.25, -0.5), new Lean(0.08, -0.08), new Lean(0.25, -0.25), new Lean(-0.3, 0.3), 1.0, USUAL_RAISE_LIFT);
    /** Maverick: high-energy crew while content and quick to rally on raises, but creative books and reckless counsel. */
    static final Traits MAVERICK = new Traits(1.0, 1.0, 0.75, 3.0, 1.2, 1, 0, 1, false, false, false,
            Lean.flat(0.35), Lean.flat(0.1), Lean.flat(0.35), Lean.flat(-0.4), 1.08, 0.20);
    /** Methodical: manages cautiously, finds the most savings and wants raises slowest. */
    static final Traits METHODICAL = new Traits(0.7, 0.7, 1.25, 0.25, NEEDY, 1, 0, 0.5, false, false, false,
            Lean.flat(0), Lean.flat(0), Lean.flat(0), Lean.flat(0), 1.0, USUAL_RAISE_LIFT);
    /** Stoic: expects nothing better, never strikes or quits, and dampens morale as manager. */
    static final Traits STOIC = new Traits(0.6, 0.6, 1.0, 0.5, NEEDY, 1, 0.1, 1, false, true, true,
            Lean.flat(-0.7), Lean.flat(-0.12), Lean.flat(-0.35), Lean.flat(0.5), 1.0, USUAL_RAISE_LIFT);

    static Traits of(Temperament temperament) {
        return switch (temperament) {
            case MOMENTUM -> MOMENTUM;
            case MAVERICK -> MAVERICK;
            case METHODICAL -> METHODICAL;
            case STOIC -> STOIC;
        };
    }

    double manager(boolean doingWell) {
        return doingWell ? managerWell : managerPoor;
    }

    /** A tilt to someone's judgement, which can depend on whether things are going well. */
    record Lean(double good, double bad) {
        static Lean flat(double lean) {
            return new Lean(lean, lean);
        }

        double on(boolean going) {
            return going ? good : bad;
        }
    }
}
