package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.days;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Ministry's policies and the thermostat that chooses them: announced a week ahead, in force for a term, leaning against how fast
 * the players' ledger says emeralds are created, and paid from the Treasury like any policy.
 */
class MinistryTest {
    private static final UUID ALICE = new UUID(0, 1);
    private static final long E = Money.CENTS_PER_EMERALD;
    private static final long OWED = 100_000 * E;

    private static List<String> headlines(Exchange exchange, long since) {
        return exchange.market().news().stream().filter(news -> news.step() > since).map(News::id).toList();
    }

    /** Feeds the tally a large amount of every flow, as a busy server would, so that every measure moves something. */
    private static void busy(Ministry ministry) {
        for (Policy.Flow flow : Policy.Flow.values()) {
            for (String type : new String[] {null, "farmers_coop", "quarry"}) {
                ministry.tally(flow, type, 1_000 * E);
            }
        }
    }

    /** A measure does nothing for its week of notice, then works for its whole term, then lapses, with a headline at each turn. */
    @Test
    void aMeasureIsAnnouncedAWeekAheadAndLapsesAfterItsTerm() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.setMinistryEnabled(true);
        exchange.deposit(ALICE, 1_000);
        exchange.step(true);
        // A short pays interest every day, which the measure takes a third off.
        assertEquals(Exchange.Result.OK, exchange.sellShort(ALICE, "CROP", 20));
        assertTrue(exchange.enact(Ministry.Measure.CHEAP_CREDIT) != null);
        long grants = exchange.ledger().total(Ledger.Line.POLICY_GRANTS);
        long since = exchange.market().currentStep();
        days(exchange, Ministry.NOTICE_DAYS - 1);
        assertEquals(grants, exchange.ledger().total(Ledger.Line.POLICY_GRANTS), "nothing is granted during the notice");
        days(exchange, 2);
        assertTrue(headlines(exchange, since).contains("policy_starts_cheap_credit"));
        long early = exchange.ledger().total(Ledger.Line.POLICY_GRANTS);
        assertTrue(early > grants, "interest should be cheaper once it takes effect");
        days(exchange, Ministry.TERM_DAYS);
        assertTrue(headlines(exchange, since).contains("policy_ends_cheap_credit"));
        long ended = exchange.ledger().total(Ledger.Line.POLICY_GRANTS);
        days(exchange, 3);
        assertEquals(ended, exchange.ledger().total(Ledger.Line.POLICY_GRANTS), "nothing is granted after the term");
        assertTrue(exchange.ministry().enacted().isEmpty());
        assertEquals(0, exchange.ledgerMismatch());
    }

    /** The reading follows net created against what's owed, and a server too small to read says nothing. */
    @Test
    void theThermostatReadsNetCreatedAgainstWhatIsOwed() {
        assertEquals(Ministry.Reading.PLENTIFUL, Ministry.read((long) (OWED * (Ministry.TIGHTEN_ABOVE + 0.001)), OWED));
        assertEquals(Ministry.Reading.SCARCE, Ministry.read((long) (OWED * (Ministry.EASE_BELOW - 0.001)), OWED));
        assertEquals(Ministry.Reading.STEADY, Ministry.read(0, OWED));
        assertEquals(Ministry.Reading.STEADY, Ministry.read(-Ministry.QUIET_BELOW_CENTS, Ministry.QUIET_BELOW_CENTS - 1));
    }

    /**
     * Plenty brings levies and scarcity brings grants, never both at once and never more than two, and each review announces at most
     * one. A measure only lapses after its term.
     */
    @Test
    void theThermostatLeansAgainstTheLedgerAndKeepsToTwo() {
        Ministry ministry = new Ministry();
        busy(ministry);
        long net = 0;
        ministry.run(0, net, () -> Optional.of(OWED), 5);
        List<Ministry.Enacted> announced = new ArrayList<>();
        for (int review = 1; review <= 4; review++) {
            net += (long) (OWED * Ministry.TIGHTEN_ABOVE * 2);
            busy(ministry);
            Ministry.Day day = ministry.run(review * Ministry.REVIEW_DAYS, net, () -> Optional.of(OWED), 5);
            assertTrue(day.announced().size() <= 1);
            announced.addAll(day.announced());
            assertTrue(ministry.enacted().size() <= Ministry.MAX_MEASURES);
            assertTrue(ministry.enacted().stream().allMatch(e -> e.measure().stance() < 0), "plenty should bring only levies");
        }
        assertEquals(Ministry.MAX_MEASURES, ministry.enacted().size());
        assertEquals(Ministry.Reading.PLENTIFUL, ministry.reading());
        // Scarcity now, but nothing that eases while a levy is still announced or in force. The review that sees the last levy lapse
        // may announce a grant.
        long day = 4L * Ministry.REVIEW_DAYS;
        List<Ministry.Enacted> eased = new ArrayList<>();
        while (eased.isEmpty()) {
            day += Ministry.REVIEW_DAYS;
            net -= (long) (OWED * -Ministry.EASE_BELOW * 2);
            busy(ministry);
            Ministry.Day today = ministry.run(day, net, () -> Optional.of(OWED), 5);
            eased.addAll(today.announced());
            assertTrue(ministry.enacted().stream().allMatch(e -> e.measure().stance() < 0)
                    || ministry.enacted().stream().allMatch(e -> e.measure().stance() > 0), "never both ways at once");
            assertTrue(day < 20 * Ministry.REVIEW_DAYS, "the levies should lapse");
        }
        assertEquals(1, eased.size());
        assertTrue(eased.getFirst().measure().stance() > 0, "scarcity should bring a grant");
        assertTrue(eased.getFirst().starts() >= announced.getLast().ends() - Ministry.REVIEW_DAYS, "a grant came before the levies lapsed");
        // A review that can't value the accounts waits for one that can.
        Ministry.Reading before = ministry.reading();
        ministry.run(day + Ministry.REVIEW_DAYS, net + OWED, Optional::empty, 5);
        assertEquals(before, ministry.reading());
    }

    /**
     * A measure that would move nothing, such as a corporate tax cut where no owner takes profit out, is never chosen, so that
     * scarcity isn't answered with a grant nobody receives. With nothing at all to move, the thermostat waits.
     */
    @Test
    void aMeasureThatWouldMoveNothingIsNeverChosen() {
        Ministry ministry = new Ministry();
        long net = 0;
        ministry.run(0, net, () -> Optional.of(OWED), 5);
        net -= (long) (OWED * -Ministry.EASE_BELOW * 2);
        Ministry.Day idle = ministry.run(Ministry.REVIEW_DAYS, net, () -> Optional.of(OWED), 5);
        assertEquals(Ministry.Reading.SCARCE, ministry.reading());
        assertTrue(idle.announced().isEmpty(), "nothing moves anything yet");
        long day = Ministry.REVIEW_DAYS;
        List<Ministry.Measure> chosen = new ArrayList<>();
        for (long seed = 0; seed < 40; seed++) {
            Ministry fresh = new Ministry();
            fresh.run(0, 0, () -> Optional.of(OWED), seed);
            // Every flow but corporate tax.
            for (Policy.Flow flow : Policy.Flow.values()) {
                if (flow != Policy.Flow.CORPORATE_TAX) {
                    for (String type : new String[] {null, "farmers_coop", "quarry"}) {
                        fresh.tally(flow, type, 1_000 * E);
                    }
                }
            }
            fresh.run(day, net, () -> Optional.of(OWED), seed);
            fresh.enacted().forEach(e -> chosen.add(e.measure()));
        }
        assertTrue(chosen.size() >= 40, "every world should have chosen something: " + chosen);
        assertFalse(chosen.contains(Ministry.Measure.CORPORATE_TAX_CUT), "a cut on a tax nobody pays was chosen");
    }

    /** No measure grants more than the flow it rides on, or takes more than all of it, so none can print emeralds or seize. */
    @Test
    void noMeasureMovesMoreThanItsFlow() {
        long cents = 12_345;
        for (Ministry.Measure measure : Ministry.Measure.values()) {
            boolean touches = false;
            for (Policy.Flow flow : Policy.Flow.values()) {
                for (BusinessType type : BusinessType.ALL) {
                    long change = measure.adjust(flow, flow.company() || flow == Policy.Flow.FOUNDING_FEE ? type.id() : null, cents);
                    assertTrue(Math.abs(change) < cents, measure + " on " + flow);
                    assertTrue(change == 0 || Long.signum(change) == measure.stance(), measure + " goes the wrong way on " + flow);
                    touches |= change != 0;
                }
            }
            assertTrue(touches, measure + " changes nothing");
        }
    }

    /**
     * Two years of every habit on a server as it ships: the Ministry announces measures both ways, the books still add up, and the
     * Treasury never pays out what it didn't take in.
     */
    @Test
    void aGovernedServerKeepsItsBooks() {
        Set<Ministry.Measure> seen = EnumSet.noneOf(Ministry.Measure.class);
        for (long seed : new long[] {11, 31_348}) {
            long[] readTo = {-1};
            EconomySimulation.Result result = EconomySimulation.runGoverned(EconomySimulation.Habit.values().length * 2, seed, 2,
                    (exchange, players) -> {
                        for (News news : exchange.market().news()) {
                            if (news.step() > readTo[0] && news.id().startsWith("policy_announced_")) {
                                Ministry.Measure.byId(news.id().substring("policy_announced_".length())).ifPresent(seen::add);
                            }
                        }
                        readTo[0] = exchange.market().currentStep();
                        assertTrue(exchange.treasury().balance() >= 0);
                    });
            assertEquals(0, result.ledgerErrors(), "weeks that ended with the ledger off");
        }
        assertTrue(seen.stream().anyMatch(m -> m.stance() > 0), "the Ministry never eased: " + seen);
        assertTrue(seen.stream().anyMatch(m -> m.stance() < 0), "the Ministry never tightened: " + seen);
    }

    /** Switching policies off repeals everything at once, and nothing is announced while they're off. */
    @Test
    void turningItOffRepealsEverything() {
        Exchange exchange = TestCompanies.exchange(3);
        exchange.setMinistryEnabled(true);
        exchange.step(true);
        exchange.enact(Ministry.Measure.DIVIDEND_LEVY);
        assertFalse(exchange.ministry().enacted().isEmpty());
        exchange.setMinistryEnabled(false);
        assertTrue(exchange.ministry().enacted().isEmpty());
        assertEquals(null, exchange.enact(Ministry.Measure.DIVIDEND_LEVY));
        long since = exchange.market().currentStep();
        days(exchange, 3 * Ministry.REVIEW_DAYS);
        assertTrue(headlines(exchange, since).stream().noneMatch(id -> id.startsWith("policy_")));
    }

    /** Measures, the thermostat's mark and the tally survive a save, take effect again on load, and older saves load cleanly. */
    @Test
    void savesKeepTheMeasuresAndOldOnesLoadWithout() {
        Ministry ministry = new Ministry();
        ministry.run(0, 0, () -> Optional.of(OWED), 5);
        ministry.tally(Policy.Flow.DIVIDENDS_PAID, null, 300 * E);
        ministry.enact(Ministry.Measure.FARM_SUBSIDY, 0);
        JsonObject json = Ministry.CODEC.encodeStart(JsonOps.INSTANCE, ministry).getOrThrow().getAsJsonObject();
        Ministry loaded = Ministry.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertEquals(ministry.enacted(), loaded.enacted());
        assertEquals(ministry.nextReview(3), loaded.nextReview(3));
        for (Ministry.Measure measure : Ministry.Measure.values()) {
            assertEquals(ministry.tallied(measure), loaded.tallied(measure));
        }
        assertTrue(loaded.tallied(Ministry.Measure.DIVIDEND_LEVY) > 0, "dividends should have been tallied");
        loaded.refresh(Ministry.NOTICE_DAYS);
        assertEquals(List.of(Ministry.Measure.FARM_SUBSIDY), loaded.inForce());
        Ministry old = Ministry.CODEC.parse(JsonOps.INSTANCE, new JsonObject()).getOrThrow();
        assertTrue(old.enacted().isEmpty());
        assertEquals(Ministry.Reading.UNREAD, old.reading());
        assertEquals(0, old.tallied(Ministry.Measure.DIVIDEND_LEVY));
    }
}
