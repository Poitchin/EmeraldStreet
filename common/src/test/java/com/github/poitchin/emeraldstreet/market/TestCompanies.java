package com.github.poitchin.emeraldstreet.market;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.github.poitchin.emeraldstreet.server.DataFolder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The companies and events the mod ships with, read from the same files the game reads. */
public final class TestCompanies {
    private static final String DATA = "/data/emeraldstreet/emeraldstreet/";

    /** Mod IDs with shipped hand-tuned compat packs inside Emerald Street's resources. */
    static final Set<String> SHIPPED_MODS = Set.of("farmersdelight", "ae2");

    /** Optional mod packs enabled for this test run via {@code EMERALDSTREET_MOD_PACKS} (comma-separated or {@code all}). */
    static final Set<String> ENABLED_MODS = parseEnabledMods();

    static final List<Company> ALL = companiesFor(ENABLED_MODS);

    /** Non-template events in listing order (by company as listed, then market-wide, largest first). */
    static final List<MarketEvent> EVENTS = eventsFor(ENABLED_MODS, ALL);

    /** Shipped generic template events, largest first. */
    static final List<MarketEvent> TEMPLATES = templatesFor(ENABLED_MODS);

    /** The stories the mod ships with for {@link #ENABLED_MODS}, by file name. */
    static final List<Story> STORIES = storiesFor(ENABLED_MODS);

    /** The traders the mod ships with, by key, in the order the server would read them. */
    static final Map<String, TraderProfile> TRADERS = traders();

    /** The Shop's luxuries the mod ships with, read from their files as the server reads them, in the same order. */
    static final List<Luxury> LUXURIES = files("luxury").stream().map(TestCompanies::readLuxury).toList();

    /** The shipped luxury with this file name, such as {@code suit}. */
    static Luxury luxury(String file) {
        return LUXURIES.stream().filter(luxury -> luxury.id().equals("emeraldstreet:" + file)).findFirst().orElseThrow();
    }

    private TestCompanies() {
    }

    /** The names of the shipped files in this folder, without {@code .json}, sorted. */
    private static List<String> files(String folder) {
        try (Stream<Path> paths = Files.list(Path.of(Objects.requireNonNull(TestCompanies.class.getResource(DATA + folder)).toURI()))) {
            return paths.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".json"))
                    .map(name -> name.substring(0, name.length() - ".json".length())).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Set<String> parseEnabledMods() {
        String raw = System.getenv("EMERALDSTREET_MOD_PACKS");
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        if ("all".equalsIgnoreCase(raw.trim())) {
            return SHIPPED_MODS;
        }
        return Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    static List<Company> companiesFor(Set<String> mods) {
        return files("company").stream()
                .map(file -> readJson("company/" + file + ".json"))
                .filter(json -> matchesMods(json, mods))
                .map(json -> Company.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow())
                .sorted(Comparator.comparingLong(Company::startCents).thenComparing(Company::ticker))
                .toList();
    }

    static List<MarketEvent> eventsFor(Set<String> mods, List<Company> companies) {
        List<String> order = companies.stream().map(Company::ticker).toList();
        return files("event").stream()
                .map(file -> Map.entry(file, readJson("event/" + file + ".json")))
                .filter(entry -> matchesMods(entry.getValue(), mods))
                .map(entry -> MarketEvent.codec(entry.getKey()).parse(JsonOps.INSTANCE, entry.getValue()).getOrThrow())
                .filter(event -> !event.template())
                .sorted(Comparator.<MarketEvent>comparingInt(event -> event.ticker() == null ? Integer.MAX_VALUE : order.indexOf(event.ticker()))
                        .thenComparing(Comparator.comparingDouble(MarketEvent::magnitude).reversed())
                        .thenComparing(MarketEvent::id))
                .toList();
    }

    static List<MarketEvent> templatesFor(Set<String> mods) {
        return files("event").stream()
                .map(file -> Map.entry(file, readJson("event/" + file + ".json")))
                .filter(entry -> matchesMods(entry.getValue(), mods))
                .map(entry -> MarketEvent.codec(entry.getKey()).parse(JsonOps.INSTANCE, entry.getValue()).getOrThrow())
                .filter(MarketEvent::template)
                .sorted(Comparator.comparingDouble(MarketEvent::magnitude).reversed().thenComparing(MarketEvent::id))
                .toList();
    }

    static List<Story> storiesFor(Set<String> mods) {
        return files("story").stream()
                .map(file -> Map.entry(file, readJson("story/" + file + ".json")))
                .filter(entry -> matchesMods(entry.getValue(), mods))
                .map(entry -> Story.codec(entry.getKey()).parse(JsonOps.INSTANCE, entry.getValue()).getOrThrow())
                .toList();
    }

    private static boolean matchesMods(JsonElement json, Set<String> mods) {
        return DataFolder.requiredMods(json).stream().allMatch(mods::contains);
    }

    private static JsonElement readJson(String relativePath) {
        try (InputStream stream = TestCompanies.class.getResourceAsStream(DATA + relativePath)) {
            return JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(stream, relativePath)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<MarketEvent> allEvents() {
        List<MarketEvent> combined = new ArrayList<>(EVENTS);
        combined.addAll(TEMPLATES);
        return combined;
    }

    /** The shipped story with this file name, or null. */
    static Story story(String id) {
        return STORIES.stream().filter(story -> story.id().equals(id)).findFirst().orElse(null);
    }

    /**
     * The shipped event, or story opening or ending as the event it's read as, with this headline ID, or null if none has it. A reader of
     * the news treats every one the same way.
     */
    static MarketEvent headline(String id) {
        MarketEvent event = event(id);
        if (event != null) {
            return event;
        }
        for (Story story : STORIES) {
            if (story.newsId().equals(id)) {
                return story.openingEvent();
            }
            for (Story.Ending ending : story.endings()) {
                if (story.newsId(ending).equals(id)) {
                    return story.endingEvent(ending);
                }
            }
        }
        return null;
    }

    private static Luxury readLuxury(String file) {
        try (InputStream stream = TestCompanies.class.getResourceAsStream(DATA + "luxury/" + file + ".json")) {
            return Luxury.codec("emeraldstreet:" + file).codec()
                    .parse(JsonOps.INSTANCE, JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(stream)))).getOrThrow();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The shipped event with this ID (including templates), or null if none has it. */
    static MarketEvent event(String id) {
        return Stream.concat(EVENTS.stream(), TEMPLATES.stream()).filter(event -> event.id().equals(id)).findFirst().orElse(null);
    }

    private static Map<String, TraderProfile> traders() {
        Map<String, TraderProfile> traders = new LinkedHashMap<>();
        for (String file : files("trader")) {
            try (InputStream stream = TestCompanies.class.getResourceAsStream("/data/emeraldstreet/emeraldstreet/trader/" + file + ".json")) {
                traders.put("emeraldstreet:" + file, TraderProfile.CODEC.parse(JsonOps.INSTANCE,
                        JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(stream, file)))).getOrThrow());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return traders;
    }

    public static Exchange exchange(long seed) {
        return synced(new Exchange(seed));
    }

    static Market market(long seed) {
        return synced(new Market(seed));
    }

    static Exchange synced(Exchange exchange) {
        exchange.syncEvents(allEvents());
        exchange.syncStories(STORIES, true);
        exchange.syncCompanies(ALL, true);
        exchange.syncTraders(TRADERS, true);
        exchange.syncLuxuries(LUXURIES);
        return exchange;
    }

    static Market synced(Market market) {
        market.syncEvents(allEvents());
        market.syncStories(STORIES, true);
        market.sync(ALL, true);
        return market;
    }

    /**
     * Switches on everything a world has as it ships, as {@code ExchangeData} does: traders, tax, loans, the Ministry, dormancy and the
     * Pension Fund. A bare {@link Exchange} has the newer systems off, so a measure of a real server starts here.
     */
    static Exchange asShipped(Exchange exchange) {
        exchange.setTraders(true, true);
        exchange.setTaxEnabled(true);
        exchange.setLoansEnabled(true);
        exchange.setMinistryEnabled(true);
        exchange.setDormancyEnabled(true);
        exchange.setPensionFundEnabled(true);
        return exchange;
    }

    /**
     * Puts one of the things a withdrawal holds back on {@code owner}'s account, with enough deposited for it: {@code "tax"} owed so far,
     * {@code "corporate tax"} owed, a {@code "cover-up"} that could come out, or a {@code "loan gap"}. Returns how much it holds.
     */
    static long holdBack(Exchange exchange, UUID owner, String hold) {
        Account account = exchange.account(owner);
        BusinessType coop = BusinessType.byId("farmers_coop");
        switch (hold) {
            case "tax" -> {
                exchange.setTaxEnabled(true);
                exchange.step(true);
                // Realized profit not yet taxed, as a dividend would leave.
                account.addIncome(2_000 * Money.CENTS_PER_EMERALD);
                exchange.ledger().add(Ledger.Line.DIVIDENDS_PAID, 2_000 * Money.CENTS_PER_EMERALD);
                return exchange.taxOwed(account);
            }
            case "corporate tax" -> {
                exchange.setTaxEnabled(true);
                exchange.step(true);
                assertEquals(Exchange.Result.OK, foundCompany(exchange, owner, coop.id(), "Quick Exit"));
                earn(exchange, owner, 1_000 * Money.CENTS_PER_EMERALD);
                exchange.takeCompanyProfit(owner);
                return exchange.corporateTaxOwed(account);
            }
            case "cover-up" -> {
                assertEquals(Exchange.Result.OK, foundCompany(exchange, owner, coop.id(), "Hush Farm"));
                assertEquals(Exchange.Result.OK, exchange.forceScandal(owner));
                assertEquals(Exchange.Result.OK, exchange.answerScandal(owner, Scandal.COVER_UP));
                for (int day = 0; day < 2 * PlayerCompany.PAYDAY_INTERVAL && exchange.coverUps(owner).isEmpty(); day++) {
                    days(exchange, 1);
                }
                return exchange.firms.coverUpRisk(owner);
            }
            case "loan gap" -> {
                assertEquals(Exchange.Result.OK, exchange.foundCompany(owner, coop.id(), "Thin Field", true));
                exchange.setPolicies(List.of((flow, type, cents) -> flow == Policy.Flow.LOAN_INTEREST ? -Long.MAX_VALUE / 4 : 0));
                days(exchange, 1);
                exchange.setPolicies(List.of());
                return exchange.loanGap(owner);
            }
            default -> throw new IllegalArgumentException(hold);
        }
    }

    /**
     * Everyone free to hire, in the order the pool drew them. The Terminal lists them by name, but a test that hires "the first one"
     * goes by this order, so that changing the names a pool can draw never changes whom a test hires, nor its figures.
     */
    public static List<Person> applicants(Exchange exchange) {
        Set<UUID> free = exchange.applicants().stream().map(Person::id).collect(Collectors.toSet());
        return exchange.pool().people().stream().filter(person -> free.contains(person.id())).toList();
    }

    /** Founds a company without a Treasury loan. */
    public static Exchange.Result foundCompany(Exchange exchange, UUID owner, String typeId, String name) {
        return exchange.foundCompany(owner, typeId, name, false);
    }

    /** Lists the owner's company with no founder's carry. */
    static Exchange.Result goPublic(Exchange exchange, UUID owner, String ticker, int premiumPercent) {
        return exchange.goPublic(owner, ticker, premiumPercent, 0);
    }

    /** Grows the owner's company by as much as its spare money allows. */
    static Exchange.Result expandCompany(Exchange exchange, UUID owner) {
        return exchange.expandCompany(owner, 0);
    }

    /**
     * A careful owner's answer to every raise request: yes. Tests that compare an owner's decisions use this for every strategy, so
     * that staff walking out over pay doesn't swamp the decision being measured.
     */
    public static void grantRaises(Exchange exchange, UUID owner) {
        exchange.company(owner).ifPresent(company -> {
            for (Staff person : company.staff()) {
                if (person.requestCents() > 0 && person.answer() != Staff.GRANTED) {
                    exchange.answerRaise(owner, person.person(), true, person.requestCents());
                }
            }
            if (company.strike().isPresent()) {
                exchange.answerStrike(owner, true);
            }
        });
    }

    /** Advances one day: open for its first twelve hours, counted from now rather than from the calendar. */
    static void day(Exchange exchange) {
        days(exchange, 1);
    }

    /** Advances whole days, each open for its first twelve hours counted from now rather than from the calendar. */
    public static void days(Exchange exchange, long days) {
        for (long day = 0; day < days; day++) {
            for (int hour = 0; hour < Market.STEPS_PER_DAY; hour++) {
                exchange.step(hour < Market.STEPS_PER_DAY / 2);
            }
        }
    }

    /** Advances one day as {@link #day} does, then grants the owner's staff every raise and strike demand they made. */
    static void dayGrantingRaises(Exchange exchange, UUID owner) {
        day(exchange);
        grantRaises(exchange, owner);
    }

    /** Advances whole days, each hour open or closed by the calendar ({@link EconomySimulation#open}), as a simulation does. */
    public static void calendarDays(Exchange exchange, long days) {
        for (long hour = 0; hour < days * Market.STEPS_PER_DAY; hour++) {
            exchange.step(EconomySimulation.open(exchange.market().currentStep()));
        }
    }

    /** Advances one day as {@link #checkedDays} does, with nobody seen. */
    static void checkedDay(Exchange exchange) {
        checkedDays(exchange, 1, List.of());
    }

    /** Advances one day as {@link #checkedDays} does. */
    static void checkedDay(Exchange exchange, Collection<UUID> seen) {
        checkedDays(exchange, 1, seen);
    }

    /** Advances whole days as {@link #checkedDays} does, with nobody seen. */
    static void checkedDays(Exchange exchange, long days) {
        checkedDays(exchange, days, List.of());
    }

    /**
     * Advances whole days as {@link #days} does, marking the given players seen before each hour, and checks that the books balance
     * after every hour and that every wage arrived after every day.
     */
    static void checkedDays(Exchange exchange, long days, Collection<UUID> seen) {
        for (long day = 0; day < days; day++) {
            for (int hour = 0; hour < Market.STEPS_PER_DAY; hour++) {
                seen.forEach(exchange::markSeen);
                exchange.step(hour < Market.STEPS_PER_DAY / 2);
                assertEquals(0, exchange.ledgerMismatch(), "the books balance every hour");
            }
            assertEquals(0, exchange.wagesMismatch(), "every wage reached a trader or the pool");
        }
    }

    /** Steps with the calendar's hours until the next tax day (the next dividend), always at least one hour. */
    static void toTaxDay(Exchange exchange) {
        do {
            exchange.step(EconomySimulation.open(exchange.market().currentStep()));
        } while (exchange.market().currentStep() % Exchange.DIVIDEND_INTERVAL != 0);
    }

    /** Steps closed hours through the end of the current week, so that its dividend is paid. */
    static void endWeek(Exchange exchange) {
        while (exchange.market().currentStep() % Exchange.DIVIDEND_INTERVAL != Exchange.DIVIDEND_INTERVAL - 1) {
            exchange.step(false);
        }
        exchange.step(false);
    }

    /** Puts earnings straight into an owner's vault, booked as the company's earnings. */
    static void earn(Exchange exchange, UUID owner, long cents) {
        exchange.company(owner).orElseThrow().addToVault(cents);
        exchange.ledger().add(Ledger.Line.COMPANY_EARNINGS, cents);
        exchange.ledger().add(Ledger.Line.IN_COMPANIES, cents);
    }

    /** Whether the player had a notice with this key waiting; takes every waiting notice. */
    static boolean noticed(Exchange exchange, UUID player, String key) {
        return exchange.account(player).takeNotices().stream().anyMatch(notice -> notice.key().equals(key));
    }

    /**
     * Checks that the ledger matches every balance to the cent, that every wage arrived, and that money in companies is what all
     * their vaults hold.
     */
    static void assertBooksBalance(Exchange exchange, String when) {
        assertEquals(0, exchange.ledgerMismatch(), "the ledger must match every balance to the cent, " + when);
        assertEquals(0, exchange.wagesMismatch(), "every wage must arrive with a trader or someone from the pool, " + when);
        long vaults = exchange.companies().values().stream().mapToLong(PlayerCompany::vaultCents).sum();
        assertEquals(vaults, exchange.ledger().total(Ledger.Line.IN_COMPANIES), "in companies must match the vaults, " + when);
    }
}
