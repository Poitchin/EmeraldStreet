package com.github.poitchin.emeraldstreet.market;

import java.util.List;

/**
 * What became of a claim on a policy when its holder died. A policy is a weekly luxury whose file has a
 * {@code cover} block. Claims are settled in goods, never money, so nothing here touches a balance or the ledger: the premium is the
 * only money, and it's a weekly luxury charge like the club's. The server decides what killed the holder and what was lost; this only
 * decides whether the policy pays, and writes the letter.
 */
public enum Claim {
    /** Settled: an item waits in {@link Account#settlementsOwed}. The week's one claim is used. */
    SETTLED,
    /** Settled at nothing: the death lost nothing. Doesn't use the week's claim. */
    NOTHING_LOST,
    /** Declined under Section 2: the death was excluded. Doesn't use the week's claim. */
    EXCLUDED,
    /** Declined: this week wasn't paid for. */
    LAPSED,
    /** Declined under Section 3: a claim was already settled this week. */
    ALREADY_CLAIMED,
    /** Declined: too many earlier settlements are still waiting to be collected. Doesn't use the week's claim. */
    UNCOLLECTED,
    /** No policy, or the account is a trader's: no letter at all. */
    NOT_INSURED;

    /**
     * The book's exclusions, in the order a death is checked against them, each with its own letter
     * ({@code emeraldstreet.notice.claim_excluded_<word>}).
     */
    public static final List<String> EXCLUSIONS = List.of("raid", "nether", "fire", "water", "falling", "notch", "mob");
}
