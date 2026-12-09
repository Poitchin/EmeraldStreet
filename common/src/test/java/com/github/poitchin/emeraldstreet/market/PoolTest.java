package com.github.poitchin.emeraldstreet.market;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.market.TestCompanies.checkedDays;
import static com.github.poitchin.emeraldstreet.market.TestCompanies.foundCompany;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The generated pool of ordinary hires. */
class PoolTest {
    private static final UUID BOSS = new UUID(0, 1);
    private static final UUID RIVAL = new UUID(0, 2);
    private static final BusinessType QUARRY = BusinessType.byId("quarry");

    private static Exchange open(long seed, boolean traders) {
        Exchange exchange = TestCompanies.exchange(seed);
        exchange.setTraders(traders, traders);
        exchange.step(true);
        exchange.deposit(BOSS, 20_000);
        exchange.deposit(RIVAL, 20_000);
        return exchange;
    }

    /** Fills every place the company has, from whoever applies first. */
    private static void staffFully(Exchange exchange, UUID owner, BusinessType type) {
        if (type.officeStaff()) {
            assertEquals(Exchange.Result.OK, exchange.hire(owner, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.MANAGER));
            assertEquals(Exchange.Result.OK, exchange.hire(owner, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.ACCOUNTANT));
        }
        for (int i = 0; i < type.teamSize(); i++) {
            assertEquals(Exchange.Result.OK, exchange.hire(owner, TestCompanies.applicants(exchange).getFirst().id(), Staff.Role.WORKER));
        }
    }

    @Test
    void theSameWorldDrawsTheSamePeople() {
        Exchange one = open(41, false);
        Exchange two = open(41, false);
        Exchange other = open(42, false);
        for (Exchange exchange : List.of(one, two, other)) {
            assertEquals(Exchange.Result.OK, foundCompany(exchange, BOSS, QUARRY.id(), "Quarry"));
        }
        List<UUID> ids = TestCompanies.applicants(one).stream().map(Person::id).toList();
        assertEquals(ids, TestCompanies.applicants(two).stream().map(Person::id).toList());
        assertEquals(TestCompanies.applicants(one).stream().map(Person::name).toList(), TestCompanies.applicants(two).stream().map(Person::name).toList());
        for (int i = 0; i < ids.size(); i++) {
            Person a = TestCompanies.applicants(one).get(i);
            Person b = TestCompanies.applicants(two).get(i);
            assertEquals(a.skill(), b.skill());
            assertEquals(a.greed(), b.greed());
            assertEquals(a.temperament(), b.temperament());
        }
        assertNotEquals(ids, TestCompanies.applicants(other).stream().map(Person::id).toList(), "another world draws other people");
        assertEquals(ids.size(), Set.copyOf(TestCompanies.applicants(one).stream().map(Person::name).toList()).size(), "nobody shares a name");
        List<String> listed = one.applicants().stream().map(Person::name).toList();
        assertEquals(listed.stream().sorted().toList(), listed, "applicants are listed in name order for the Terminal");
    }

    @Test
    void redrawingACollidingNameLeavesTemperamentAndSavingsAlone() {
        Pool.Member fresh = Pool.draw(41, 0, Set.of());
        Pool.Member redrawn = Pool.draw(41, 0, Set.of(fresh.person.name()));
        assertNotEquals(fresh.person.name(), redrawn.person.name());
        assertEquals(fresh.person.id(), redrawn.person.id());
        assertEquals(fresh.person.temperament(), redrawn.person.temperament());
        assertEquals(fresh.person.skill(), redrawn.person.skill());
        assertEquals(fresh.person.greed(), redrawn.person.greed());
        assertEquals(fresh.person.loyalty(), redrawn.person.loyalty());
        assertEquals(fresh.savingsCents, redrawn.savingsCents);
    }

    @Test
    void aPoolOfFourCompaniesRepeatsNoFirstNameOrSurname() {
        for (long seed = 1; seed <= 40; seed++) {
            Pool pool = new Pool();
            pool.topUp(seed, Pool.target(4), Set.of(), Set.of());
            List<String> names = pool.free(Set.of()).stream().map(Person::name).toList();
            assertEquals(Pool.target(4), names.size());
            assertEquals(names.size(), Set.copyOf(names.stream().map(name -> name.split(" ")[0]).toList()).size(),
                    "seed " + seed + " repeats a first name: " + names);
            assertEquals(names.size(), Set.copyOf(names.stream().map(name -> name.split(" ")[1]).toList()).size(),
                    "seed " + seed + " repeats a surname: " + names);
        }
    }

    @Test
    void thePoolGrowsWithCompaniesAndNeverLosesAnyoneEmployed() {
        Exchange exchange = open(43, false);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOSS, QUARRY.id(), "Boss Quarry"));
        assertEquals(Pool.target(1), exchange.pool().size());
        assertEquals(Exchange.Result.OK, foundCompany(exchange, RIVAL, QUARRY.id(), "Rival Quarry"));
        assertEquals(Pool.target(2), exchange.pool().size());
        staffFully(exchange, BOSS, QUARRY);
        staffFully(exchange, RIVAL, QUARRY);
        exchange.closeCompany(RIVAL);
        checkedDays(exchange, 8, List.of(BOSS, RIVAL));
        assertEquals(Pool.target(1), exchange.pool().size(), "the weekly top-up shrinks it back");
        for (Staff person : exchange.company(BOSS).orElseThrow().staff()) {
            assertTrue(exchange.pool().contains(person.person()), "the boss's staff are still there");
        }
    }

    @Test
    void poolWagesGoOnTheirOwnLineAndPeopleNeverRetire() {
        Exchange exchange = open(44, true);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOSS, QUARRY.id(), "Boss Quarry"));
        // Everyone the boss hires is from the pool.
        List<Person> pool = TestCompanies.applicants(exchange);
        exchange.hire(BOSS, pool.get(0).id(), Staff.Role.MANAGER);
        exchange.hire(BOSS, pool.get(1).id(), Staff.Role.ACCOUNTANT);
        for (int i = 0; i < QUARRY.teamSize(); i++) {
            exchange.hire(BOSS, pool.get(2 + i).id(), Staff.Role.WORKER);
        }
        long savings = exchange.pool().member(pool.get(0).id()).savingsCents;
        exchange.setTraders(false, false);
        checkedDays(exchange, 30, List.of(BOSS, RIVAL));
        assertTrue(exchange.traderBook().total(Ledger.Line.HIRED_WAGES) > 0);
        assertEquals(0, exchange.traderBook().total(Ledger.Line.WAGES_EARNED));
        assertEquals(exchange.ledger().total(Ledger.Line.COMPANY_WAGES), exchange.traderBook().total(Ledger.Line.HIRED_WAGES));
        assertEquals(QUARRY.teamSize() + 2, exchange.company(BOSS).orElseThrow().staff().size(), "switching traders off sends nobody home");
        assertNotEquals(savings, exchange.pool().member(pool.get(0).id()).savingsCents, "wages and living move their savings");
    }

    @Test
    void aSoloPlayerCanFullyStaffAnyType() {
        for (BusinessType type : BusinessType.ALL) {
            for (boolean traders : new boolean[] {true, false}) {
                Exchange exchange = open(45, traders);
                exchange.deposit(BOSS, 1_000_000);
                assertEquals(Exchange.Result.OK, foundCompany(exchange, BOSS, type.id(), "Solo"), type.id());
                staffFully(exchange, BOSS, type);
                assertFalse(TestCompanies.applicants(exchange).isEmpty(), "there's still a choice left at " + type.id());
            }
        }
    }

    @Test
    void aDormantCompanysPoolStaffCantBeApproachedButAnActiveOnesCan() {
        Exchange exchange = open(46, false);
        exchange.setDormancyEnabled(true);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOSS, QUARRY.id(), "Boss Quarry"));
        assertEquals(Exchange.Result.OK, foundCompany(exchange, RIVAL, QUARRY.id(), "Rival Quarry"));
        staffFully(exchange, BOSS, QUARRY);
        checkedDays(exchange, 15, List.of(BOSS, RIVAL));
        Staff target = exchange.company(BOSS).orElseThrow().staff().getLast();
        assertTrue(exchange.pool().contains(target.person()));
        long pay = target.payCents() * 2;
        for (int i = 0; i < 2 * Market.STEPS_PER_DAY; i++) {
            exchange.markSeen(RIVAL);
            exchange.step(false);
        }
        assertEquals(Exchange.Result.UNAVAILABLE, exchange.makeOffer(RIVAL, target.person(), Staff.Role.WORKER, pay));
        exchange.markSeen(BOSS);
        assertEquals(Exchange.Result.OK, exchange.makeOffer(RIVAL, target.person(), Staff.Role.WORKER, pay));
    }

    /** A world from before the pool split: legacy traders saved under {@code trader} with uppercase personalities and no pool at all. */
    @Test
    void aWorldFromBeforeThePoolLoads() {
        Exchange exchange = open(47, true);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOSS, QUARRY.id(), "Boss Quarry"));
        List<Trader> traders = exchange.traders();
        PlayerCompany company = exchange.company(BOSS).orElseThrow();
        company.hire(Staff.applicant(traders.get(0).person(), QUARRY, Staff.Role.MANAGER));
        company.hire(Staff.applicant(traders.get(1).person(), QUARRY, Staff.Role.WORKER));
        checkedDays(exchange, 3, List.of(BOSS, RIVAL));
        JsonObject saved = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        assertTrue(saved.has("pool"));
        saved.remove("pool");
        int renamed = renameStaff(saved);
        assertEquals(2, renamed);
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow());
        loaded.setTraders(true, true);
        List<UUID> staff = loaded.company(BOSS).orElseThrow().staff().stream().map(Staff::person).toList();
        assertEquals(Set.of(traders.get(0).id(), traders.get(1).id()), Set.copyOf(staff), "staff saved as traders are still on the books");
        assertEquals(Pool.target(1), loaded.pool().size(), "an old world gets its pool on loading");
        assertTrue(TestCompanies.applicants(loaded).stream().allMatch(person -> loaded.pool().contains(person.id())), "applicants come purely from the pool");
        checkedDays(loaded, 8, List.of(BOSS, RIVAL));
        assertEquals(0, loaded.ledgerMismatch());
        assertEquals(0, loaded.wagesMismatch());
        assertTrue(loaded.traderBook().total(Ledger.Line.WAGES_EARNED) > 0, "legacy employed traders still get paid on WAGES_EARNED");
    }

    @Test
    void careerRecordsTrackPostsWeeksAndEmployerAcrossSaves() {
        Exchange exchange = open(48, false);
        assertEquals(Exchange.Result.OK, foundCompany(exchange, BOSS, QUARRY.id(), "Boss Quarry"));
        Person worker = TestCompanies.applicants(exchange).getFirst();
        assertEquals(Pool.Career.NONE, exchange.career(worker.id()));
        assertEquals(Exchange.Result.OK, exchange.hire(BOSS, worker.id(), Staff.Role.WORKER));
        assertEquals(1, exchange.career(worker.id()).jobsHeld());
        checkedDays(exchange, 14, List.of(BOSS));
        assertEquals(14, exchange.career(worker.id()).daysWorked());
        assertEquals(2, exchange.career(worker.id()).weeksWorked());
        assertEquals(Exchange.Result.OK, exchange.fire(BOSS, worker.id()));
        assertEquals("Boss Quarry", exchange.career(worker.id()).lastEmployer());
        assertEquals(0, exchange.career(worker.id()).jobsQuit());

        JsonObject saved = Exchange.CODEC.encodeStart(JsonOps.INSTANCE, exchange).getOrThrow().getAsJsonObject();
        Exchange loaded = TestCompanies.synced(Exchange.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow());
        assertEquals(exchange.career(worker.id()), loaded.career(worker.id()));
    }

    /** Renames each staff member's {@code person} field to the {@code trader} field older saves have, and returns how many. */
    private static int renameStaff(JsonElement element) {
        int renamed = 0;
        if (element instanceof JsonObject object) {
            if (object.has("person") && object.has("role") && object.get("person").isJsonPrimitive()) {
                object.add("trader", object.remove("person"));
                renamed++;
            }
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                renamed += renameStaff(entry.getValue());
            }
        } else if (element instanceof JsonArray array) {
            for (JsonElement item : array) {
                renamed += renameStaff(item);
            }
        }
        return renamed;
    }
}
