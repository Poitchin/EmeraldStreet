package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Saved enums and UUIDs: what is written never changes, and a value that can't be read is handled on purpose, never thrown. */
class SavedCodecsTest {
    private static <T> T read(Codec<T> codec, JsonElement json) {
        return codec.parse(JsonOps.INSTANCE, json).getOrThrow();
    }

    private static <T> JsonElement write(Codec<T> codec, T value) {
        return codec.encodeStart(JsonOps.INSTANCE, value).getOrThrow();
    }

    @Test
    void aRoundTripKeepsTheValueAndWritesTheSameText() {
        for (Keepsake.Kind kind : Keepsake.Kind.values()) {
            assertEquals(new JsonPrimitive(kind.name().toLowerCase(java.util.Locale.ROOT)), write(Keepsake.Kind.CODEC, kind));
            assertEquals(kind, read(Keepsake.Kind.CODEC, write(Keepsake.Kind.CODEC, kind)));
        }
        for (Ministry.Reading reading : Ministry.Reading.values()) {
            assertEquals(reading, read(Ministry.Reading.CODEC, write(Ministry.Reading.CODEC, reading)));
        }
        UUID id = new UUID(17, 42);
        assertEquals(new JsonPrimitive(id.toString()), write(SavedCodecs.UUID, id));
        assertEquals(id, read(SavedCodecs.UUID, write(SavedCodecs.UUID, id)));
    }

    @Test
    void personalitiesStayInUpperCase() {
        assertEquals(new JsonPrimitive("TREND_CHASER"), write(Trader.Personality.CODEC, Trader.Personality.TREND_CHASER));
        assertEquals(Trader.Personality.PERMABEAR, read(Trader.Personality.CODEC, new JsonPrimitive("PERMABEAR")));
    }

    @Test
    void temperamentsWriteLowerCaseAndReadLegacyPersonalities() {
        for (Temperament temperament : Temperament.values()) {
            assertEquals(new JsonPrimitive(temperament.id()), write(Temperament.CODEC, temperament));
            assertEquals(temperament, read(Temperament.CODEC, new JsonPrimitive(temperament.id())));
        }
        assertEquals(Temperament.MOMENTUM, read(Temperament.CODEC, new JsonPrimitive("TREND_CHASER")));
        assertEquals(Temperament.MAVERICK, read(Temperament.CODEC, new JsonPrimitive("RUMOR_BELIEVER")));
        assertEquals(Temperament.METHODICAL, read(Temperament.CODEC, new JsonPrimitive("VALUE_INVESTOR")));
        assertEquals(Temperament.STOIC, read(Temperament.CODEC, new JsonPrimitive("PERMABEAR")));
        assertEquals(Temperament.METHODICAL, read(Temperament.CODEC, new JsonPrimitive("unknown_temperament")));
    }

    @Test
    void poolCareerRoundTripsAndDefaultsMissingFields() {
        Pool.Career career = new Pool.Career(3, 25, 1, "Rock Solid");
        assertEquals(career, read(Pool.Career.CODEC, write(Pool.Career.CODEC, career)));
        assertEquals(Pool.Career.NONE, read(Pool.Career.CODEC, new JsonObject()));
    }

    @Test
    void employeeFeedbackCodecsRoundTripAndDefaultMissingFields() {
        PlayerCompany.WeeklySummary summary = new PlayerCompany.WeeklySummary(1200, 300, 150, -50, 40, true, true, 700, 420, 95, 210, 350);
        assertEquals(summary, read(PlayerCompany.WeeklySummary.CODEC, write(PlayerCompany.WeeklySummary.CODEC, summary)));
        assertEquals(PlayerCompany.WeeklySummary.NONE, read(PlayerCompany.WeeklySummary.CODEC, new JsonObject()));

        JsonObject legacy = new JsonObject();
        legacy.addProperty("base_earned", 1200L);
        legacy.addProperty("has_summary", true);
        legacy.addProperty("manager_wage", 700L);
        PlayerCompany.WeeklySummary loadedLegacy = read(PlayerCompany.WeeklySummary.CODEC, legacy);
        assertEquals(1200L, loadedLegacy.baseEarnedCents());
        assertEquals(700L, loadedLegacy.managerWageCents());
        assertEquals(0L, loadedLegacy.otherCostsCents());
        assertEquals(0L, loadedLegacy.crewPayCents());
        assertEquals(0L, loadedLegacy.leadsWageCents());

        UUID manager = new UUID(11, 22);
        PlayerCompany.AdviceRecord advice = new PlayerCompany.AdviceRecord(Optional.of(manager), 5, 4, 1);
        assertEquals(advice, read(PlayerCompany.AdviceRecord.CODEC, write(PlayerCompany.AdviceRecord.CODEC, advice)));
        assertEquals(PlayerCompany.AdviceRecord.NONE, read(PlayerCompany.AdviceRecord.CODEC, new JsonObject()));

        Staff.ReviewState state = read(Staff.ReviewState.CODEC, new JsonObject());
        assertEquals(0, state.weight);
        assertEquals(Staff.NO_REVIEW, state.output);
        assertEquals(Staff.NO_FIT, state.fit);
        assertEquals(Staff.NO_VALUE, state.value);
        assertEquals(0, state.moodCauses);
    }

    @Test
    void anUnknownIdGetsItsEnumsFallback() {
        assertEquals(Keepsake.Kind.SHARES, read(Keepsake.Kind.CODEC, new JsonPrimitive("medal")));
        assertEquals(Staff.Role.WORKER, read(Staff.Role.CODEC, new JsonPrimitive("intern")));
        assertEquals(Harvest.Crop.WHEAT, read(Harvest.Crop.CODEC, new JsonPrimitive("rice")));
        assertEquals(Trader.Personality.VALUE_INVESTOR, read(Trader.Personality.CODEC, new JsonPrimitive("trend_chaser")));
    }

    @Test
    void anUnknownStrictIdIsAnErrorNotAnException() {
        assertTrue(PendingOrder.Type.CODEC.parse(JsonOps.INSTANCE, new JsonPrimitive("trailing_stop")).isError());
    }

    @Test
    void aBadUuidIsAnErrorNotAnException() {
        assertTrue(SavedCodecs.UUID.parse(JsonOps.INSTANCE, new JsonPrimitive("not-a-uuid")).isError());
        assertEquals(Optional.empty(), SavedCodecs.uuid("not-a-uuid"));
    }

    @Test
    void anOrderOfAnUnknownTypeIsDroppedAndTheRestKept() {
        PendingOrder kept = new PendingOrder(1, PendingOrder.Type.LIMIT_BUY, "ABC", 5, 1200);
        JsonArray orders = write(PendingOrder.CODEC.listOf(), List.of(kept)).getAsJsonArray();
        JsonObject unknown = orders.get(0).getAsJsonObject().deepCopy();
        unknown.addProperty("id", 2);
        unknown.addProperty("type", "trailing_stop");
        orders.add(unknown);
        assertEquals(List.of(kept), read(SavedCodecs.droppingBad(PendingOrder.CODEC), orders));
        assertEquals(write(PendingOrder.CODEC.listOf(), List.of(kept)), write(SavedCodecs.droppingBad(PendingOrder.CODEC), List.of(kept)));
    }

    @Test
    void aCoverUpsUnreadableAccountantCountsAsUnknown() {
        Scandal scandal = new Scandal(3, 500, Scandal.NO_ANSWER, Optional.of(new UUID(1, 2)));
        JsonObject json = write(Scandal.CODEC, scandal).getAsJsonObject();
        json.addProperty("accountant", "nobody");
        assertEquals(Optional.empty(), read(Scandal.CODEC, json).accountant());
    }

    private static JsonObject minimalStockJson(String ticker) {
        JsonObject stock = new JsonObject();
        stock.addProperty("ticker", ticker);
        stock.addProperty("log_price", Math.log(1000.0));
        stock.addProperty("log_fair", Math.log(1000.0));
        JsonArray history = new JsonArray();
        history.add(1000L);
        stock.add("history", history);
        return stock;
    }

    private static JsonObject minimalAccountJson(long balance, String ticker, long shares) {
        JsonObject account = new JsonObject();
        account.addProperty("balance", balance);
        JsonObject holdings = new JsonObject();
        if (shares != 0) {
            holdings.addProperty(ticker, shares);
        }
        account.add("shares", holdings);
        return account;
    }

    private static JsonObject minimalMarketJson(long seed, long step, String ticker) {
        JsonObject market = new JsonObject();
        market.addProperty("seed", seed);
        market.addProperty("step", step);
        JsonArray stocks = new JsonArray();
        stocks.add(minimalStockJson(ticker));
        market.add("stocks", stocks);
        return market;
    }

    @Test
    void minimalV1ExchangeSaveLoadsSyncsTradesAndRoundTrips() {
        UUID player = new UUID(101, 1);
        JsonObject root = new JsonObject();
        root.add("market", minimalMarketJson(7L, Market.STEPS_PER_DAY * 3L, "CROP"));
        JsonObject accounts = new JsonObject();
        accounts.add(player.toString(), minimalAccountJson(50_000L, "CROP", 10L));
        accounts.add("not-a-uuid", minimalAccountJson(100L, "CROP", 0L));
        root.add("accounts", accounts);

        Exchange loaded = TestCompanies.synced(read(Exchange.CODEC, root));
        assertTrue(loaded.companiesEnabled());
        assertFalse(TestCompanies.applicants(loaded).isEmpty(), "a save without a pool tops one up on load");
        assertEquals(1, loaded.accounts.size(), "non-UUID account keys are dropped on load");
        assertEquals(0L, loaded.ledgerMismatch());
        assertEquals(0L, loaded.wagesMismatch());

        Account account = loaded.account(player);
        long mid = loaded.market().stock("CROP").midCents();
        assertEquals(10L, account.shares("CROP"));
        assertEquals(10L * mid, account.cost("CROP"));
        assertEquals(0L, account.realized());
        assertTrue(account.orders().isEmpty());
        assertEquals(0, account.noticesWaiting());
        assertTrue(account.inbox().isEmpty());
        assertTrue(account.favourites().isEmpty());
        assertTrue(account.alerts().isEmpty());
        assertTrue(account.activity().isEmpty());
        assertEquals(0L, account.luxuriesSpent());
        assertEquals(Account.Card.NONE, account.card());
        assertEquals(Account.CardUse.NONE, account.cardUse());
        assertEquals(Account.NEVER_SEEN, account.lastSeenDay());
        assertFalse(account.taxUnset());
        assertEquals(0L, account.arrears());
        assertFalse(account.taxFrozen());

        assertEquals(Exchange.Result.OK, loaded.sell(player, "CROP", 5));
        assertEquals(Exchange.Result.OK, loaded.buy(player, "CROP", 2));
        for (int s = 0; s < Market.STEPS_PER_DAY * 7; s++) {
            loaded.step(false);
        }
        assertEquals(0L, loaded.ledgerMismatch());

        Exchange roundTripped = TestCompanies.synced(read(Exchange.CODEC, write(Exchange.CODEC, loaded)));
        assertEquals(7L, roundTripped.account(player).shares("CROP"));
        assertEquals(loaded.account(player).balance(), roundTripped.account(player).balance());
        assertEquals(0L, roundTripped.ledgerMismatch());
    }

    @Test
    void accountSubCodecsDefaultMissingFieldsAndDropBadEntries() {
        JsonObject cardJson = new JsonObject();
        cardJson.addProperty("number", 2);
        cardJson.addProperty("active", true);
        Account.Card card = read(Account.Card.CODEC, cardJson);
        assertEquals(2, card.number());
        assertTrue(card.active());
        assertFalse(card.owed());
        assertEquals(Account.Card.FIRST_DESIGN, card.design());

        assertEquals(Account.CardUse.NONE, read(Account.CardUse.CODEC, new JsonObject()));

        JsonObject entryJson = new JsonObject();
        entryJson.addProperty("day", 5L);
        entryJson.addProperty("kind", "deposit");
        entryJson.addProperty("cents", 100L);
        Account.Entry entry = read(Account.Entry.CODEC, entryJson);
        assertTrue(entry.args().isEmpty());

        JsonObject accountJson = minimalAccountJson(10_000L, "CROP", 0L);
        JsonArray orders = new JsonArray();
        orders.add(write(PendingOrder.CODEC, new PendingOrder(1L, PendingOrder.Type.LIMIT_BUY, "CROP", 2L, 900L)));
        JsonObject badOrder = new JsonObject();
        badOrder.addProperty("id", 2L);
        badOrder.addProperty("type", "trailing_stop");
        orders.add(badOrder);
        accountJson.add("orders", orders);

        JsonArray alerts = new JsonArray();
        alerts.add(write(PriceAlert.CODEC, new PriceAlert("CROP", 1500L, true)));
        JsonObject badAlert = new JsonObject();
        badAlert.addProperty("ticker", "CROP");
        alerts.add(badAlert);
        accountJson.add("price_alerts", alerts);

        JsonArray activity = new JsonArray();
        activity.add(entryJson);
        JsonObject badActivity = new JsonObject();
        badActivity.addProperty("kind", "deposit");
        activity.add(badActivity);
        accountJson.add("activity", activity);

        Account loaded = read(Account.CODEC, accountJson);
        assertEquals(1, loaded.orders().size());
        assertEquals(1, loaded.alerts().size());
        assertEquals(List.of(entry), loaded.activity());
    }

    @Test
    void minimalPlayerCompanyStaffListingAndLegacySavesLoadWithDefaults() {
        JsonObject quarryJson = new JsonObject();
        quarryJson.addProperty("name", "Minimal Quarry");
        quarryJson.addProperty("type", "quarry");
        quarryJson.addProperty("seed", 42L);
        quarryJson.addProperty("founded_day", 5L);
        quarryJson.addProperty("vault", 200_000L);
        quarryJson.addProperty("capital", 200_000L);

        UUID advisor = new UUID(50, 1);
        JsonObject legacyStaff = new JsonObject();
        legacyStaff.addProperty("trader", advisor.toString());
        legacyStaff.addProperty("name", "Old Hand");
        legacyStaff.addProperty("personality", "TREND_CHASER");
        legacyStaff.addProperty("role", "worker");
        legacyStaff.addProperty("skill", 1.1);
        legacyStaff.addProperty("claim", 1.0);
        legacyStaff.addProperty("pay", 200L);
        legacyStaff.addProperty("review", 2);

        JsonObject badStaff = new JsonObject();
        badStaff.addProperty("trader", "not-a-uuid");
        badStaff.addProperty("name", "Ghost");
        JsonArray staffList = new JsonArray();
        staffList.add(legacyStaff);
        staffList.add(badStaff);
        quarryJson.add("staff", staffList);

        JsonObject badOffer = new JsonObject();
        badOffer.addProperty("trader", "not-a-uuid");
        quarryJson.add("offer", badOffer);

        PlayerCompany quarry = read(PlayerCompany.CODEC, quarryJson);
        assertEquals(0L, quarry.allowanceCents());
        assertEquals(0, quarry.missedPaydays());
        assertEquals(0L, quarry.loanCents());
        assertEquals(0L, quarry.borrowedCents());
        assertTrue(quarry.listing().isEmpty());
        assertTrue(quarry.offer().isEmpty(), "corrupt lenientOptionalFieldOf offer is dropped without losing the company");
        assertTrue(quarry.scandal().isEmpty());
        assertTrue(quarry.strike().isEmpty());
        assertEquals(-1L, quarry.daysRun());
        quarry.settleClock(15L);
        assertEquals(10L, quarry.daysRun());
        assertEquals(PlayerCompany.WeeklySummary.NONE, quarry.lastWeekSummary());
        assertEquals(PlayerCompany.AdviceRecord.NONE, quarry.adviceRecord());
        assertFalse(quarry.referenceChecked(advisor));
        assertTrue(quarry.decision(Dig.class).isPresent());

        assertEquals(1, quarry.staff().size(), "bad staff entry is dropped while valid legacy entry survives");
        Staff worker = quarry.staff().getFirst();
        assertEquals(advisor, worker.person());
        assertEquals(Temperament.MOMENTUM, worker.temperament);
        assertEquals(2, worker.reviewState.output);
        assertEquals(-1L, worker.hiredDay());
        assertEquals(0L, worker.owedCents());
        assertEquals(-1.0, worker.spirits.morale);
        assertEquals(-1L, worker.spirits.weeksSeen);
        assertEquals(-Staff.TRANSFER_COOLDOWN_DAYS, worker.transferredDay());
        assertEquals(0L, worker.severanceFloor());

        JsonObject unknownType = quarryJson.deepCopy();
        unknownType.remove("staff");
        unknownType.remove("offer");
        unknownType.addProperty("type", "removed_type");
        PlayerCompany missingType = read(PlayerCompany.CODEC, unknownType);
        assertTrue(missingType.type().isEmpty());
        assertTrue(missingType.decision().isEmpty());

        assertEquals(PlayerCompany.Legacy.NONE, read(PlayerCompany.Legacy.CODEC, new JsonObject()));

        Staff.Spirits emptySpirits = read(Staff.Spirits.CODEC, new JsonObject());
        assertEquals(-1.0, emptySpirits.morale);
        assertEquals(Staff.NO_ANSWER, emptySpirits.answer);
        assertEquals(Staff.NO_MOOD, emptySpirits.mood);
        assertEquals(-1L, emptySpirits.weeksSeen);

        JsonObject minimalNote = new JsonObject();
        minimalNote.addProperty("key", "worker_solid_0");
        Staff.WeeklyNote note = read(Staff.WeeklyNote.CODEC, minimalNote);
        assertEquals(Staff.PULSE_STEADY, note.pulse());
        assertFalse(note.audited());

        JsonObject clampedNoteJson = new JsonObject();
        clampedNoteJson.addProperty("key", "worker_solid_0");
        clampedNoteJson.addProperty("pulse", 99);
        assertEquals(Staff.PULSE_STANDOUT, read(Staff.WeeklyNote.CODEC, clampedNoteJson).pulse());

        JsonObject stateJson = new JsonObject();
        stateJson.addProperty("output", 99);
        stateJson.addProperty("value", -5);
        stateJson.addProperty("share_tier", 99);
        JsonArray stateNotes = new JsonArray();
        JsonObject emptyKeyNote = new JsonObject();
        emptyKeyNote.addProperty("key", "");
        stateNotes.add(emptyKeyNote);
        stateNotes.add(minimalNote);
        stateJson.add("notes", stateNotes);
        Staff.ReviewState state = read(Staff.ReviewState.CODEC, stateJson);
        assertEquals(Staff.NO_REVIEW, state.output);
        assertEquals(Staff.NO_VALUE, state.value);
        assertEquals(Staff.SHARE_NONE, state.shareTier);
        assertEquals(1, state.notes.size());

        JsonObject minimalListing = new JsonObject();
        minimalListing.addProperty("ticker", "TEST");
        minimalListing.addProperty("founder_shares", 100L);
        Listing listing = read(Listing.CODEC, minimalListing);
        assertEquals(0L, listing.publicShares());
        assertEquals(Listing.OFFERING_OPEN, listing.offeringShares());
        assertEquals(-1, listing.pendingPayoutPercent());
        assertEquals(-1L, listing.payoutChangeDay());
        assertEquals(0, listing.offlineDays());
        assertFalse(listing.receivership());
        assertEquals(-1L, listing.lastTradeDay());
        assertEquals(0L, listing.offeringOpenedDay());

        JsonObject listedDayFallback = minimalListing.deepCopy();
        listedDayFallback.addProperty("listed_day", 42L);
        listedDayFallback.addProperty("offline_days", -5);
        Listing fallbackListing = read(Listing.CODEC, listedDayFallback);
        assertEquals(42L, fallbackListing.offeringOpenedDay());
        assertEquals(0, fallbackListing.offlineDays());
    }

    @Test
    void orderBookPensionFundLedgerPoolMinistryTreasuryAndTraderDeskOptionalFields() {
        OrderBook emptyBook = read(OrderBook.CODEC, new JsonObject());
        assertEquals(0L, emptyBook.totalEscrowedCash());
        assertTrue(emptyBook.bids("TEST").isEmpty());

        UUID alice = new UUID(60, 1);
        JsonObject minimalOrder = new JsonObject();
        minimalOrder.addProperty("id", 7L);
        minimalOrder.addProperty("ticker", "TEST");
        minimalOrder.addProperty("player", alice.toString());
        minimalOrder.addProperty("buy", false);
        minimalOrder.addProperty("shares", 3L);
        minimalOrder.addProperty("price", 1200L);
        OrderBook.Entry order = read(OrderBook.Entry.CODEC, minimalOrder);
        assertEquals(0L, order.escrowedCents());
        assertFalse(order.founder());

        JsonObject badOrder = minimalOrder.deepCopy();
        badOrder.addProperty("player", "not-a-uuid");
        JsonArray bookEntries = new JsonArray();
        bookEntries.add(minimalOrder);
        bookEntries.add(badOrder);
        JsonObject bookJson = new JsonObject();
        bookJson.add("entries", bookEntries);
        OrderBook filteredBook = read(OrderBook.CODEC, bookJson);
        assertEquals(1, filteredBook.asks("TEST").size());

        assertTrue(read(PensionFund.CODEC, new JsonObject()).holdings().isEmpty());
        JsonObject fundJson = new JsonObject();
        JsonObject holdings = new JsonObject();
        holdings.addProperty("GOOD", 15L);
        holdings.addProperty("ZERO", 0L);
        holdings.addProperty("NEG", -5L);
        fundJson.add("holdings", holdings);
        PensionFund fund = read(PensionFund.CODEC, fundJson);
        assertEquals(Map.of("GOOD", 15L), fund.holdings());

        Ledger emptyLedger = read(Ledger.CODEC, new JsonObject());
        assertEquals(0L, emptyLedger.weeks());
        assertEquals(0L, emptyLedger.total(Ledger.Line.DEPOSITED));

        JsonObject statementJson = new JsonObject();
        statementJson.addProperty("week", 3L);
        JsonObject stmtLines = new JsonObject();
        stmtLines.addProperty("deposited", 500L);
        stmtLines.addProperty("unknown_line", 999L);
        statementJson.add("lines", stmtLines);
        Ledger.Statement stmt = read(Ledger.Statement.CODEC, statementJson);
        assertEquals(500L, stmt.line(Ledger.Line.DEPOSITED));
        assertFalse(stmt.valued());
        assertEquals("", stmt.minister());

        assertEquals(0, read(Pool.CODEC, new JsonObject()).size());
        JsonObject minimalPerson = new JsonObject();
        minimalPerson.addProperty("id", alice.toString());
        minimalPerson.addProperty("name", "Pat");
        minimalPerson.addProperty("personality", "methodical");
        minimalPerson.addProperty("skill", 1.0);
        minimalPerson.addProperty("greed", 0.5);
        minimalPerson.addProperty("loyalty", 0.5);
        minimalPerson.addProperty("cv_line", 0);
        assertEquals(Trader.LOOKS.getFirst(), read(Person.CODEC, minimalPerson).look());

        JsonObject badLookPerson = minimalPerson.deepCopy();
        badLookPerson.addProperty("look", "nether");
        assertEquals(Trader.LOOKS.getFirst(), read(Person.CODEC, badLookPerson).look());

        JsonObject memberJson = new JsonObject();
        memberJson.addProperty("index", 4);
        memberJson.add("person", minimalPerson);
        memberJson.addProperty("savings", -100L);
        Pool.Member member = read(Pool.Member.CODEC, memberJson);
        assertEquals(0L, member.savingsCents);
        assertEquals(Pool.Career.NONE, member.career);

        JsonObject badMember = memberJson.deepCopy();
        JsonObject brokenPerson = minimalPerson.deepCopy();
        brokenPerson.addProperty("id", "bad-uuid");
        badMember.add("person", brokenPerson);
        JsonArray members = new JsonArray();
        members.add(memberJson);
        members.add(badMember);
        JsonObject poolJson = new JsonObject();
        poolJson.add("members", members);
        Pool pool = read(Pool.CODEC, poolJson);
        assertEquals(1, pool.size());
        pool.admit(read(Person.CODEC, minimalPerson), 0);
        assertEquals(2, pool.size());

        Ministry emptyMinistry = read(Ministry.CODEC, new JsonObject());
        assertEquals(Ministry.Reading.UNREAD, emptyMinistry.reading());
        assertTrue(emptyMinistry.enacted().isEmpty());

        JsonObject ministryJson = new JsonObject();
        ministryJson.addProperty("reading", "confused");
        JsonArray enacted = new JsonArray();
        JsonObject unknownEnacted = new JsonObject();
        unknownEnacted.addProperty("measure", "removed_measure");
        unknownEnacted.addProperty("starts", 1L);
        unknownEnacted.addProperty("ends", 10L);
        enacted.add(unknownEnacted);
        ministryJson.add("enacted", enacted);
        JsonObject tally = new JsonObject();
        tally.addProperty("removed_measure", 5000L);
        ministryJson.add("tally", tally);
        Ministry loadedMinistry = read(Ministry.CODEC, ministryJson);
        assertEquals(Ministry.Reading.UNREAD, loadedMinistry.reading());
        assertTrue(loadedMinistry.enacted().isEmpty());

        JsonObject treasuryJson = new JsonObject();
        treasuryJson.addProperty("balance", 1000L);
        treasuryJson.addProperty("fund", 1000L);
        Treasury treasury = read(Treasury.CODEC, treasuryJson);
        assertEquals(1000L, treasury.balance());
        assertEquals(0L, treasury.banDaysLeft(alice, 0L));

        assertTrue(read(TraderDesk.CODEC, new JsonObject()).traders().isEmpty());
        assertEquals(0L, read(Trader.Record.CODEC, new JsonObject()).weeksTraded());

        JsonObject validTrader = new JsonObject();
        validTrader.addProperty("id", alice.toString());
        validTrader.addProperty("name", "Bob");
        validTrader.addProperty("personality", "TREND_CHASER");
        Trader parsedTrader = read(Trader.CODEC, validTrader);
        assertEquals("", parsedTrader.key());
        assertTrue(parsedTrader.plans.isEmpty());

        JsonObject badTrader = validTrader.deepCopy();
        badTrader.addProperty("id", "bad-uuid");
        JsonArray traders = new JsonArray();
        traders.add(validTrader);
        traders.add(badTrader);
        JsonObject deskJson = new JsonObject();
        deskJson.add("traders", traders);
        assertEquals(1, read(TraderDesk.CODEC, deskJson).traders().size());
    }

    @Test
    void decisionAndAuxiliaryCodecsDefaultMissingFieldsAndFallbackEnums() {
        JsonObject harvestJson = new JsonObject();
        harvestJson.addProperty("planted", "corn");
        harvestJson.addProperty("next", "corn");
        Harvest harvest = read(Harvest.CODEC, harvestJson);
        assertEquals(Harvest.Crop.WHEAT, harvest.planted());
        assertEquals(Harvest.Crop.WHEAT, harvest.next());

        JsonObject digJson = new JsonObject();
        digJson.addProperty("depth", "mantle");
        Dig dig = read(Dig.CODEC, digJson);
        assertEquals(Dig.Depth.SHALLOW, dig.depth());
        assertTrue(dig.inspecting());
        assertEquals(Advice.NONE, dig.advice());

        JsonObject shelvesJson = new JsonObject();
        shelvesJson.addProperty("goods", "gadgets");
        Shelves shelves = read(Shelves.CODEC, shelvesJson);
        assertEquals(Shelves.Goods.STAPLES, shelves.goods());
        assertEquals(Advice.NONE, shelves.advice());

        JsonObject voyageJson = new JsonObject();
        voyageJson.addProperty("stage", "orbit");
        voyageJson.addProperty("destination", "moon");
        voyageJson.addProperty("next", "moon");
        voyageJson.addProperty("leg", 0);
        voyageJson.addProperty("days_left", 0);
        voyageJson.addProperty("hold", 0L);
        Voyage voyage = read(Voyage.CODEC, voyageJson);
        assertEquals(Voyage.Stage.PORT, voyage.stage());
        assertEquals(Voyage.Destination.RUINS, voyage.destination());

        JsonObject minimalVenture = new JsonObject();
        minimalVenture.addProperty("idea", 0.4);
        Venture emptyVenture = read(Venture.CODEC, minimalVenture);
        assertEquals(0, emptyVenture.weeks());
        assertEquals(Advice.NONE, emptyVenture.advice());

        JsonObject legacyVenture = new JsonObject();
        legacyVenture.addProperty("idea", 0.4);
        legacyVenture.addProperty("weeks", 5);
        legacyVenture.addProperty("traction", 3.0);
        legacyVenture.addProperty("rebuilding", 99);
        Venture migrated = read(Venture.CODEC, legacyVenture);
        assertEquals(5, migrated.weeks());
        assertEquals(Venture.PIVOT_DAYS, migrated.rebuildingDays());
        assertTrue(migrated.tractionTier() > Venture.TRACTION_TIERS / 2);

        UUID id = new UUID(70, 1);
        JsonObject offerJson = new JsonObject();
        offerJson.addProperty("trader", id.toString());
        offerJson.addProperty("employer", new UUID(70, 2).toString());
        offerJson.addProperty("role", "worker");
        offerJson.addProperty("pay", 250L);
        offerJson.addProperty("made_day", 3L);
        Offer offer = read(Offer.CODEC, offerJson);
        assertFalse(offer.tempted());
        assertEquals(Offer.NO_ANSWER, offer.answer());

        JsonObject coverUpJson = new JsonObject();
        coverUpJson.addProperty("company_seed", 1L);
        coverUpJson.addProperty("company", "Old Co");
        coverUpJson.addProperty("day", 4L);
        coverUpJson.addProperty("base", 1000L);
        coverUpJson.addProperty("seed", 9L);
        assertEquals(Optional.empty(), read(Scandal.CoverUp.CODEC, coverUpJson).accountant());
        coverUpJson.addProperty("accountant", "not-a-uuid");
        assertEquals(Optional.empty(), read(Scandal.CoverUp.CODEC, coverUpJson).accountant());

        JsonObject strikeJson = new JsonObject();
        strikeJson.addProperty("start_day", 5L);
        strikeJson.add("demands", new JsonObject());
        strikeJson.addProperty("answer", 42);
        Strike strike = read(Strike.CODEC, strikeJson);
        assertEquals(Staff.NO_ANSWER, strike.answer());
        assertEquals(0, strike.refusals());

        JsonObject adviceJson = new JsonObject();
        adviceJson.addProperty("choice", 1);
        assertEquals("", read(Advice.CODEC, adviceJson).advisor());
        assertEquals(0, read(Advice.CODEC, adviceJson).line());

        JsonObject noticeJson = new JsonObject();
        noticeJson.addProperty("key", "margin_call");
        noticeJson.add("args", new JsonArray());
        assertEquals(Notice.UNDATED, read(Notice.CODEC, noticeJson).step());

        JsonObject newsJson = new JsonObject();
        newsJson.addProperty("step", 1L);
        newsJson.addProperty("id", "bull");
        newsJson.addProperty("direction", 1);
        News news = read(News.CODEC, newsJson);
        assertTrue(news.args().isEmpty());
        assertEquals(0, news.wording());

        JsonObject keepsakeJson = new JsonObject();
        keepsakeJson.addProperty("kind", "shares");
        Keepsake keepsake = read(Keepsake.CODEC, keepsakeJson);
        assertEquals("", keepsake.holder());
        assertEquals(0L, keepsake.shares());

        JsonObject filingJson = new JsonObject();
        filingJson.addProperty("ticker", "CROP");
        Edition.Filing filing = read(Edition.Filing.CODEC, filingJson);
        assertEquals("", filing.name());
        assertEquals(0, filing.result());
        assertEquals(-1, filing.line());

        JsonObject editionJson = new JsonObject();
        editionJson.addProperty("day", 2L);
        Edition edition = read(Edition.CODEC, editionJson);
        assertTrue(edition.headlines().isEmpty());
        assertTrue(edition.developing().isEmpty());
        assertTrue(edition.replies().isEmpty());

        assertEquals(Luxury.Owed.of("emeraldstreet:watch"), read(Luxury.Owed.CODEC, new JsonPrimitive("emeraldstreet:watch")));
        JsonObject numberedOwed = new JsonObject();
        numberedOwed.addProperty("luxury", "emeraldstreet:portrait");
        assertEquals(new Luxury.Owed("emeraldstreet:portrait", 0, 0), read(Luxury.Owed.CODEC, numberedOwed));

        JsonObject subJson = new JsonObject();
        subJson.addProperty("luxury", "emeraldstreet:cover");
        subJson.addProperty("weekly", 1000L);
        subJson.addProperty("paid_week", 2L);
        subJson.addProperty("renewing", true);
        assertEquals(-1L, read(Luxury.Subscription.CODEC, subJson).claimedWeek());

        assertEquals(Market.Regime.NEUTRAL, Market.Regime.parse("CHAOS"));
        JsonObject unknownRegimeMarket = minimalMarketJson(1L, 0L, "CROP");
        unknownRegimeMarket.addProperty("regime", "CHAOS");
        Market market = read(Market.CODEC, unknownRegimeMarket);
        assertFalse(write(Market.CODEC, market).getAsJsonObject().has("regime"),
                "unknown regime falls back to NEUTRAL (omitted on default re-encode)");
    }

    @Test
    void legacySavesFromRemovedLobbyingAndPreReworkListedStartupsLoadCleanly() {
        UUID founder = new UUID(80, 1);
        UUID investor = new UUID(80, 2);
        Exchange exchange = TestCompanies.asShipped(TestCompanies.exchange(19));
        exchange.deposit(founder, 2_000_000L);
        exchange.deposit(investor, 1_000_000L);
        assertEquals(Exchange.Result.OK, TestCompanies.foundCompany(exchange, founder, "disruptive_startup", "Legacy Rocket"));
        TestCompanies.checkedDays(exchange, Listing.MIN_DAYS, java.util.Set.of(founder, investor));
        assertEquals(Exchange.Result.OK, exchange.listings.goPublic(founder, "STRT", 0, 0, 0, true));
        assertEquals(Exchange.Result.OK, exchange.buy(investor, "STRT", 20));
        assertNotNull(exchange.market().stock("STRT"));

        JsonObject root = write(Exchange.CODEC, exchange).getAsJsonObject();

        // Inject pre-removal lobbying fields on ministry, account, ledger, and statement.
        JsonObject ministry = root.getAsJsonObject("ministry");
        JsonObject fakeBill = new JsonObject();
        fakeBill.addProperty("measure", "lower_tax");
        ministry.add("bill", fakeBill);
        JsonObject accountJson = root.getAsJsonObject("accounts").getAsJsonObject(founder.toString());
        accountJson.addProperty("lobbied", 5000L);
        accountJson.addProperty("worth_peak", 900_000L);
        JsonObject ledger = root.getAsJsonObject("ledger");
        ledger.getAsJsonObject("lines").addProperty("in_lobbies", 2500L);
        JsonArray statements = ledger.getAsJsonArray("statements");
        if (statements != null && !statements.isEmpty()) {
            statements.get(0).getAsJsonObject().getAsJsonObject("lines").addProperty("in_lobbies", 2500L);
        }

        // Remove newly added Venture fields from a pre-rework listed startup save.
        JsonObject venture = root.getAsJsonObject("companies").getAsJsonObject(founder.toString()).getAsJsonObject("venture");
        assertNotNull(venture.remove("traction_weight"));
        venture.remove("week_work");
        venture.remove("rebuild_progress");

        Exchange reloaded = TestCompanies.asShipped(TestCompanies.synced(read(Exchange.CODEC, root)));
        assertNotNull(reloaded.market().stock("STRT"));
        assertEquals(20L, reloaded.account(investor).shares("STRT"));
        assertEquals(exchange.account(founder).balance(), reloaded.account(founder).balance());
        TestCompanies.checkedDays(reloaded, 1, java.util.Set.of(founder, investor));
        assertEquals(0L, reloaded.ledgerMismatch());
    }
}
