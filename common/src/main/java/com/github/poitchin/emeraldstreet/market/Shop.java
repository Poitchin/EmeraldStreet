package com.github.poitchin.emeraldstreet.market;

import com.github.poitchin.emeraldstreet.market.Exchange.Result;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The Terminal's Shop: luxuries bought from what the player could withdraw, and the weekly charges some of them carry.
 * Every emerald spent is removed on {@link Ledger.Line#LUXURIES}. Nothing here lends, buys back, raises the borrowing limit or counts as
 * a loss for tax, and nothing reads what a player bought to decide a price, a fee or a payout.
 */
final class Shop {
    private final Exchange exchange;
    /** What's for sale, from the server's luxury files, in their order. Not saved: the files are read at every start and reload. */
    private final Map<String, Luxury> catalogue = new LinkedHashMap<>();
    /**
     * How many of each edition have sold on this server, by luxury ID, saved with the exchange. Kept when a file goes or changes, so a
     * luxury that comes back doesn't start its numbers again.
     */
    final Map<String, Integer> sold = new HashMap<>();

    Shop(Exchange exchange) {
        this.exchange = exchange;
    }

    void sync(Collection<Luxury> luxuries) {
        catalogue.clear();
        luxuries.forEach(luxury -> catalogue.put(luxury.id(), luxury));
    }

    List<Luxury> catalogue() {
        return List.copyOf(catalogue.values());
    }

    Optional<Luxury> luxury(String id) {
        return Optional.ofNullable(catalogue.get(id));
    }

    /** What the next one costs: the listed price, raised for each of an edition already sold. */
    long price(Luxury luxury) {
        return luxury.priceAfter(sold(luxury));
    }

    int sold(Luxury luxury) {
        return sold.getOrDefault(luxury.id(), 0);
    }

    /** What the next one costs with any luxury tax in force on top: what the player is shown, and what they pay. */
    long total(Luxury luxury) {
        long price = price(luxury);
        return Math.addExact(price, exchange.taxOffice.luxuryLevy(price));
    }

    /** How many of an edition are still to sell, or -1 for a luxury with no edition. */
    int left(Luxury luxury) {
        return luxury.limited() ? Math.max(0, luxury.edition() - sold(luxury)) : -1;
    }

    /** What may leave the account for the Shop: what could be withdrawn, less any gap between a company's vault and its loan. */
    long spendable(UUID player, Account account) {
        return Math.max(0, exchange.brokerage.withdrawable(player, account) - exchange.firms.loanGap(player));
    }

    /**
     * Buys one luxury at the price the player saw, from what they could withdraw, and owes it to them to be handed over. A weekly one
     * starts its subscription with this week paid, since the price includes the first week. It's bought once: while the account has a
     * subscription to it, in any state, a second is refused, and one cancelled or lapsed comes back by renewing it at the weekly price.
     *
     * One of an edition is numbered in the order they sell. Once the last has sold the Shop sells no more, and since every purchase
     * carries the price its buyer saw, two players can't both buy the last one: the second sees a new price, or none at all.
     *
     * @param seenCents the price the player was shown, luxury tax included, so that a price or a tax changed meanwhile is refused
     *                  rather than charged
     */
    Result buy(UUID player, String id, long seenCents) {
        Luxury luxury = catalogue.get(id);
        if (luxury == null) {
            return Result.UNKNOWN_LUXURY;
        }
        if (left(luxury) == 0) {
            return Result.SOLD_OUT;
        }
        long price = price(luxury);
        if (total(luxury) != seenCents) {
            return Result.PRICE_CHANGED;
        }
        Account account = exchange.account(player);
        if (account.isTrader()) {
            return Result.UNKNOWN_LUXURY;
        }
        if (luxury.weekly() && account.subscription(id).isPresent()) {
            return Result.ALREADY_SUBSCRIBED;
        }
        if (account.luxuriesOwed().size() >= Account.MAX_LUXURIES_OWED) {
            return Result.TOO_MANY_WAITING;
        }
        if (!charge(player, account, id, price)) {
            return Result.INSUFFICIENT_FUNDS;
        }
        if (luxury.limited()) {
            int number = sold(luxury) + 1;
            sold.put(id, number);
            account.oweLuxury(new Luxury.Owed(id, number, luxury.edition()));
        } else {
            account.oweLuxury(Luxury.Owed.of(id));
        }
        account.addAchievement(Achievements.NEW_MONEY);
        if (id.equals(Achievements.SUIT)) {
            account.addAchievement(Achievements.DRESSED_FOR_SUCCESS);
        }
        if (id.equals(Achievements.EMERALD_CLUB)) {
            account.addAchievement(Achievements.MEMBERS_ONLY);
        }
        if (id.equals(Achievements.NETHER_ESTATE)) {
            account.addAchievement(Achievements.LANDED_GENTRY);
        }
        if (luxury.weekly()) {
            account.setSubscription(new Luxury.Subscription(id, luxury.weeklyCents(), exchange.week(), true));
        }
        return Result.OK;
    }

    /**
     * Stops a weekly charge, or starts it again. Stopping takes effect after the week already paid. Starting again pays for this week
     * at once if it isn't paid, at the weekly price agreed when it was bought.
     */
    Result setRenewing(UUID player, String id, boolean renew) {
        Account account = exchange.account(player);
        Optional<Luxury.Subscription> found = account.subscription(id);
        if (found.isEmpty()) {
            return Result.NOT_SUBSCRIBED;
        }
        Luxury.Subscription subscription = found.get();
        if (!renew) {
            account.setSubscription(subscription.stopped());
            return Result.OK;
        }
        if (!catalogue.containsKey(id)) {
            return Result.UNKNOWN_LUXURY;
        }
        long week = exchange.week();
        if (subscription.active(week)) {
            account.setSubscription(subscription.paidFor(subscription.paidWeek()));
            return Result.OK;
        }
        if (!charge(player, account, id, subscription.weeklyCents())) {
            return Result.INSUFFICIENT_FUNDS;
        }
        account.setSubscription(subscription.paidFor(week));
        return Result.OK;
    }

    /**
     * Charges each renewing subscription not paid for this week, if its owner was seen this week. A week that can't be paid lapses it,
     * with a notice: the membership lapses, and nothing is owed. A week the player isn't seen isn't charged, and
     * isn't paid either, like a dormant company. With dormancy off, everyone counts as seen. Nor is a luxury no longer sold here, its
     * file gone or bad: there's no card to cancel it from, so it waits, unpaid and still renewing, and is charged again only if the file
     * comes back.
     */
    void chargeWeeks() {
        long week = exchange.week();
        long weekStart = week * Exchange.DIVIDEND_INTERVAL / Market.STEPS_PER_DAY;
        for (Map.Entry<UUID, Account> entry : exchange.sortedAccounts()) {
            Account account = entry.getValue();
            if (account.subscriptions().isEmpty() || exchange.dormancyEnabled && account.lastSeenDay() < weekStart) {
                continue;
            }
            for (Luxury.Subscription subscription : account.subscriptions()) {
                if (!subscription.renewing() || subscription.active(week) || !catalogue.containsKey(subscription.luxury())) {
                    continue;
                }
                if (charge(entry.getKey(), account, subscription.luxury(), subscription.weeklyCents())) {
                    account.setSubscription(subscription.paidFor(week));
                } else {
                    account.setSubscription(subscription.stopped());
                    account.addNotice("luxury_lapsed", subscription.luxury());
                }
            }
        }
    }

    /**
     * A policy's holder died. Declines a claim when the week isn't paid for, when the death was excluded, or when
     * one was already settled this week; settles at nothing when nothing was lost; otherwise owes the settlement and uses the week's
     * claim. Only a settlement uses it, so a declined death never costs the holder their next. Every outcome but no policy writes a
     * letter. No money moves.
     *
     * @param exclusion one of {@link Claim#EXCLUSIONS} the death fell under, or empty for a covered death
     * @param lost      the item ID of what the settlement replaces, or empty when nothing the policy names was lost
     * @param paid      the item ID the settlement pays, or empty when the death lost nothing at all
     */
    Claim claim(UUID player, String id, String exclusion, String lost, String paid) {
        Account account = exchange.account(player);
        Optional<Luxury.Subscription> found = account.subscription(id);
        if (account.isTrader() || found.isEmpty()) {
            return Claim.NOT_INSURED;
        }
        if (!exclusion.isEmpty() && !Claim.EXCLUSIONS.contains(exclusion) || lost.length() > Luxury.MAX_ID_LENGTH
                || paid.length() > Luxury.MAX_ID_LENGTH || paid.isEmpty() && !lost.isEmpty()) {
            throw new IllegalArgumentException("Not a claim: " + exclusion + ", " + lost + ", " + paid);
        }
        Luxury.Subscription subscription = found.get();
        long week = exchange.week();
        if (!subscription.active(week)) {
            account.addNotice("claim_lapsed", id);
            return Claim.LAPSED;
        }
        if (!exclusion.isEmpty()) {
            account.addNotice("claim_excluded_" + exclusion);
            account.addAchievement(Achievements.READ_THE_FINE_PRINT);
            return Claim.EXCLUDED;
        }
        if (paid.isEmpty()) {
            account.addNotice("claim_nothing_lost");
            return Claim.NOTHING_LOST;
        }
        if (subscription.claimedWeek() >= week) {
            account.addNotice("claim_already_settled");
            return Claim.ALREADY_CLAIMED;
        }
        if (!account.roomForSettlement()) {
            account.addNotice("claim_uncollected");
            return Claim.UNCOLLECTED;
        }
        account.setSubscription(subscription.claimed(week));
        account.oweSettlement(paid);
        if (lost.isEmpty()) {
            account.addNotice("claim_settled_sundries", paid);
        } else {
            account.addNotice("claim_settled", lost, paid);
        }
        account.addAchievement(Achievements.LIKE_FOR_LIKE);
        return Claim.SETTLED;
    }

    /**
     * Takes the money for a luxury if it may leave the account, and offers it to the policies. Says whether it was paid. A luxury tax in
     * force is on top, so the price and the tax must both fit: buying with exactly the price to hand doesn't dodge it.
     */
    private boolean charge(UUID player, Account account, String id, long cents) {
        long room = spendable(player, account);
        if (cents > room || exchange.taxOffice.luxuryLevy(cents) > room - cents) {
            return false;
        }
        long before = account.balance();
        account.spendOnLuxury(cents);
        exchange.ledger.add(Ledger.Line.LUXURIES, cents);
        // Only once there's a profit to have outspent: otherwise a first purchase by anyone who hasn't traded would earn it.
        long profit = exchange.profit(account);
        if (profit > 0 && account.luxuriesSpent() > profit) {
            account.addAchievement(Achievements.A_FOOL_AND_HIS_MONEY);
        }
        exchange.taxOffice.applyLuxuryPolicies(account, cents, room - cents);
        account.recordActivity(exchange.today(), "shop", account.balance() - before, id);
        return true;
    }
}
