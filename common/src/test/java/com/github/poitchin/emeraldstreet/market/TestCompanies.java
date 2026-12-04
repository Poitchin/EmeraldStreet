package com.github.poitchin.emeraldstreet.market;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

/** The companies and events the mod ships with, read from the same files the game reads. */
public final class TestCompanies {
    private static final String DATA = "/data/emeraldstreet/emeraldstreet/";

    static final List<Company> ALL = files("company").stream()
            .map(TestCompanies::read)
            .sorted(Comparator.comparingLong(Company::startCents))
            .toList();

    /** In the order a market with every shipped company draws them from: by company as listed, then those about everyone, largest first. */
    static final List<MarketEvent> EVENTS = files("event").stream().map(TestCompanies::readEvent)
            .sorted(Comparator.<MarketEvent>comparingInt(event -> event.ticker() == null ? Integer.MAX_VALUE
                            : ALL.stream().map(Company::ticker).toList().indexOf(event.ticker()))
                    .thenComparing(Comparator.comparingDouble(MarketEvent::magnitude).reversed())
                    .thenComparing(MarketEvent::id))
            .toList();

    /** The stories the mod ships with, by file name. */
    static final List<Story> STORIES = files("story").stream().map(TestCompanies::readStory).toList();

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

    private static Company read(String file) {
        try (InputStream stream = TestCompanies.class.getResourceAsStream(DATA + "company/" + file + ".json")) {
            return Company.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(stream)))).getOrThrow();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static MarketEvent readEvent(String file) {
        try (InputStream stream = TestCompanies.class.getResourceAsStream(DATA + "event/" + file + ".json")) {
            return MarketEvent.codec(file).parse(JsonOps.INSTANCE, JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(stream))))
                    .getOrThrow();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Story readStory(String file) {
        try (InputStream stream = TestCompanies.class.getResourceAsStream(DATA + "story/" + file + ".json")) {
            return Story.codec(file).parse(JsonOps.INSTANCE, JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(stream))))
                    .getOrThrow();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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

    /** The shipped event with this ID, or null if none has it. */
    static MarketEvent event(String id) {
        return EVENTS.stream().filter(event -> event.id().equals(id)).findFirst().orElse(null);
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
        exchange.syncEvents(EVENTS);
        exchange.syncStories(STORIES, true);
        exchange.syncCompanies(ALL, true);
        exchange.syncTraders(TRADERS, true);
        exchange.syncLuxuries(LUXURIES);
        return exchange;
    }

    static Market synced(Market market) {
        market.syncEvents(EVENTS);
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
