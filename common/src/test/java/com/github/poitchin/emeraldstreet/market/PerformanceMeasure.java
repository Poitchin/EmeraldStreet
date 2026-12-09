package com.github.poitchin.emeraldstreet.market;

import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import com.github.poitchin.emeraldstreet.server.TerminalService;
import com.github.poitchin.emeraldstreet.server.TerminalUpdates;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.zip.Deflater;

/**
 * Times what the release review's Track 5 only estimated: an hour of the market at a few server sizes, a full {@code MAX_CATCH_UP}
 * of 240 hours, a night slept through, and the Terminal update a trade sends every viewer. It only measures:
 * {@code EMERALDSTREET_LONGRUN=1 ./gradlew :common:test --tests '*PerformanceMeasure*' --rerun -i}.
 * {@code EMERALDSTREET_ACCOUNTS} picks the sizes (default {@code 50,300,1000}), {@code EMERALDSTREET_VIEWERS} the players at a Terminal
 * (default 15). The update is built by {@code TerminalUpdates}, as every player's is, which needs no server.
 */
class PerformanceMeasure {
    private static final int DAY = Market.STEPS_PER_DAY;
    private static final int CATCH_UP = 240;
    private static final int REPEATS = 5;
    private static final BusinessType STARTUP = BusinessType.byId("disruptive_startup");

    @Test
    void measure() throws Exception {
        Assumptions.assumeTrue(System.getenv("EMERALDSTREET_LONGRUN") != null);
        int[] sizes = Arrays.stream(System.getenv().getOrDefault("EMERALDSTREET_ACCOUNTS", "50,300,1000").split(","))
                .mapToInt(Integer::parseInt).toArray();
        int viewers = Integer.parseInt(System.getenv().getOrDefault("EMERALDSTREET_VIEWERS", "15"));
        System.out.printf(Locale.ROOT, "Track 5 measurement (JVM %s, %d cores)%n", System.getProperty("java.version"),
                Runtime.getRuntime().availableProcessors());
        for (int size : sizes) {
            World world = build(size, 41L + size);
            report(world, viewers);
        }
        emptyVisitors(viewers);
        listedStartup();
    }

    /**
     * Lists a Disruptive Startup and encodes the update every Terminal viewer is then sent. This is how the review found that
     * {@code Prospectus.businessType} was written with a 16-character limit, two short of {@code disruptive_startup}, which disconnected
     * everyone at a Terminal; {@code TerminalCompanyTest.everyBusinessTypeFitsAProspectus} now guards it.
     */
    static void listedStartup() throws Exception {
        System.out.printf(Locale.ROOT, "%n== a listed Disruptive Startup ==%n");
        Exchange exchange = TestCompanies.exchange(5);
        UUID owner = new UUID(99, 1);
        exchange.deposit(owner, STARTUP.capitalCents() / Money.CENTS_PER_EMERALD * 2);
        exchange.markSeen(owner);
        TestCompanies.foundCompany(exchange, owner, STARTUP.id(), "Hype");
        hire(exchange, owner);
        seenDays(exchange, List.of(owner), List.of(owner), Listing.MIN_DAYS + 1);
        Exchange.Result listed = exchange.goPublic(owner, "HYPE", 0, 20, 50);
        System.out.println("  goPublic: " + listed);
        try {
            byte[] bytes = encode(new Builder().update(exchange, owner));
            System.out.printf(Locale.ROOT, "  TerminalUpdate encodes: %.1f KiB%n", bytes.length / 1024.0);
        } catch (RuntimeException e) {
            System.out.println("  TerminalUpdate FAILS to encode: " + e);
        }
    }

    /** A busy server: every account holds stocks, some on margin or short, with alerts and limit orders; firms, some listed, with book orders. */
    record World(Exchange exchange, List<UUID> players, List<UUID> online, List<String> listed, int pendingOrders, int bookOrders) {
    }

    static World build(int accounts, long seed) {
        Exchange exchange = TestCompanies.exchange(seed);
        TestCompanies.asShipped(exchange);
        exchange.setLoansEnabled(true);
        TestCompanies.days(exchange, 1);
        Random random = new Random(seed);
        List<String> npc = new ArrayList<>();
        exchange.market().stocks().forEach(stock -> npc.add(stock.company().ticker()));
        List<UUID> players = new ArrayList<>();
        for (int i = 0; i < accounts; i++) {
            UUID id = new UUID(77, i);
            players.add(id);
            exchange.deposit(id, 3000);
            exchange.account(id).setName("P" + i);
            exchange.markSeen(id);
        }
        // Firms: one owner in every 25 accounts, at least four; half of them listed once they are old enough.
        int firms = Math.max(4, accounts / 25);
        List<UUID> owners = new ArrayList<>();
        for (int f = 0; f < firms && f < players.size(); f++) {
            UUID owner = players.get(f);
            BusinessType type = BusinessType.ALL.get(f % BusinessType.ALL.size());
            exchange.deposit(owner, type.capitalCents() / Money.CENTS_PER_EMERALD * 2);
            if (TestCompanies.foundCompany(exchange, owner, type.id(), "Firm " + f) == Exchange.Result.OK) {
                hire(exchange, owner);
                owners.add(owner);
            }
        }
        seenDays(exchange, players, owners, Listing.MIN_DAYS + 1);
        List<String> listed = new ArrayList<>();
        Map<Exchange.Result, Integer> refused = new java.util.TreeMap<>();
        for (int f = 0; f < owners.size(); f += 2) {
            // Not a startup, so these worlds stay the ones the release review's figures were measured on (a startup's listing broke
            // the update then; listedStartup checks it on its own).
            if (exchange.company(owners.get(f)).flatMap(PlayerCompany::type).filter(STARTUP::equals).isPresent()) {
                continue;
            }
            String ticker = "Q" + (char) ('A' + f / 26 % 26) + (char) ('A' + f % 26);
            Exchange.Result result = exchange.goPublic(owners.get(f), ticker, 0, 20, 50);
            if (result == Exchange.Result.OK) {
                listed.add(ticker);
            } else {
                refused.merge(result, 1, Integer::sum);
            }
        }
        if (!refused.isEmpty()) {
            System.out.println("  (listings refused: " + refused + ")");
        }
        seenDays(exchange, players, owners, 1);
        int orders = 0;
        int book = 0;
        for (int i = 0; i < players.size(); i++) {
            UUID id = players.get(i);
            for (int k = 0; k < 3; k++) {
                exchange.buy(id, npc.get(random.nextInt(npc.size())), 5 + random.nextInt(20));
            }
            if (i % 3 == 0) {
                exchange.marginBuy(id, npc.get(random.nextInt(npc.size())), 10 + random.nextInt(20));
            }
            if (i % 10 == 0) {
                exchange.sellShort(id, npc.get(random.nextInt(npc.size())), 5 + random.nextInt(10));
            }
            for (int k = 0; k < 2; k++) {
                Market.Stock stock = exchange.market().stock(npc.get(random.nextInt(npc.size())));
                exchange.setAlert(id, stock.company().ticker(), Math.max(Market.MIN_CENTS, stock.midCents() + (random.nextBoolean() ? 1 : -1) * (50 + random.nextInt(200))));
            }
            // About a hundred limit orders on a 300-account server, as the finding assumed.
            if (random.nextInt(6) == 0) {
                Market.Stock stock = exchange.market().stock(npc.get(random.nextInt(npc.size())));
                if (exchange.placeOrder(id, PendingOrder.Type.LIMIT_BUY, stock.company().ticker(), 5, Math.max(Market.MIN_CENTS, stock.midCents() * 8 / 10)) == Exchange.Result.OK) {
                    orders++;
                }
                if (exchange.placeOrder(id, PendingOrder.Type.LIMIT_SELL, stock.company().ticker(), 1, stock.midCents() * 13 / 10) == Exchange.Result.OK) {
                    orders++;
                }
            }
            if (!listed.isEmpty()) {
                String ticker = listed.get(random.nextInt(listed.size()));
                long book0 = exchange.listedCompany(ticker).map(c -> Math.max(1L, Math.round(c.bookPerShare()))).orElse(100L);
                exchange.buy(id, ticker, 1 + random.nextInt(5));
                if (random.nextInt(4) == 0 && exchange.placeBookOrder(id, ticker, true, 1 + random.nextInt(5), Math.max(1, book0 * (80 + random.nextInt(15)) / 100)) == Exchange.Result.OK) {
                    book++;
                }
                if (random.nextInt(6) == 0 && exchange.account(id).shares(ticker) > 0
                        && exchange.placeBookOrder(id, ticker, false, 1, book0 * (110 + random.nextInt(20)) / 100) == Exchange.Result.OK) {
                    book++;
                }
            }
        }
        List<UUID> online = players.subList(0, Math.min(players.size(), 15));
        // Settle in for a few days with everyone seen, so nobody is dormant yet and the JIT has warmed up.
        seenDays(exchange, players, owners, 4);
        return new World(exchange, players, online, listed, orders, book);
    }

    /** Days with everyone seen every hour and every owner granting what their staff ask, so no firm closes over pay. */
    private static void seenDays(Exchange exchange, List<UUID> players, List<UUID> owners, long days) {
        for (long day = 0; day < days; day++) {
            for (int hour = 0; hour < DAY; hour++) {
                players.forEach(exchange::markSeen);
                exchange.step(EconomySimulation.open(exchange.market().currentStep()));
            }
            owners.forEach(owner -> TestCompanies.grantRaises(exchange, owner));
        }
    }

    private static void hire(Exchange exchange, UUID owner) {
        PlayerCompany company = exchange.company(owner).orElseThrow();
        BusinessType type = company.type().orElseThrow();
        for (Person person : TestCompanies.applicants(exchange)) {
            Staff.Role role = company.hasRoomFor(Staff.Role.MANAGER, type) ? Staff.Role.MANAGER
                    : company.hasRoomFor(Staff.Role.ACCOUNTANT, type) ? Staff.Role.ACCOUNTANT
                    : company.hasRoomFor(Staff.Role.WORKER, type) ? Staff.Role.WORKER
                    : company.hasRoomFor(Staff.Role.LEAD, type) ? Staff.Role.LEAD : null;
            if (role != null) {
                exchange.hire(owner, person.id(), role);
            }
        }
    }

    static void report(World world, int viewers) throws Exception {
        Exchange exchange = world.exchange();
        System.out.printf(Locale.ROOT, "%n== %d accounts: %d stocks, %d firms (%d listed), %d limit orders, %d book orders, %d online ==%n",
                world.players().size(), count(exchange.market().stocks()), exchange.companies.size(), world.listed().size(),
                world.pendingOrders(), world.bookOrders(), world.online().size());

        // A full catch-up as TerminalService.advance runs it: everyone online marked seen each hour, half the hours open.
        Map<String, long[]> phases = new LinkedHashMap<>();
        for (Exchange.Phase phase : Exchange.PHASES) {
            phases.put(phase.name(), new long[REPEATS]);
        }
        long[] totals = new long[REPEATS];
        long[] worst = new long[REPEATS];
        for (int r = 0; r < REPEATS; r++) {
            long start = System.nanoTime();
            for (int i = 0; i < CATCH_UP; i++) {
                long hourStart = System.nanoTime();
                world.online().forEach(exchange::markSeen);
                timedStep(exchange, EconomySimulation.open(exchange.market().currentStep()), phases, r);
                worst[r] = Math.max(worst[r], System.nanoTime() - hourStart);
            }
            totals[r] = System.nanoTime() - start;
        }
        System.out.printf(Locale.ROOT, "  240-hour catch-up in one tick: median %.1f ms (min %.1f, max %.1f); slowest single hour %.2f ms%n",
                ms(median(totals)), ms(Arrays.stream(totals).min().orElse(0)), ms(Arrays.stream(totals).max().orElse(0)), ms(median(worst)));
        System.out.printf(Locale.ROOT, "  per hour on average: %.3f ms, so a night slept through (12 hours) is about %.1f ms%n",
                ms(median(totals)) / CATCH_UP, ms(median(totals)) / CATCH_UP * 12);
        System.out.println("  where the catch-up's time goes (median over runs, whole 240 hours):");
        phases.entrySet().stream()
                .sorted((a, b) -> Long.compare(median(b.getValue()), median(a.getValue())))
                .limit(8)
                .forEach(e -> System.out.printf(Locale.ROOT, "    %-24s %8.2f ms  (%4.1f%%)%n", e.getKey(), ms(median(e.getValue())),
                        100.0 * median(e.getValue()) / Math.max(1, median(totals))));

        // A broadcast: one update per viewer at a Terminal, built from the same helpers TerminalService.update uses.
        Builder builder = new Builder();
        List<UUID> watching = world.players().subList(0, Math.min(viewers, world.players().size()));
        TerminalUpdate sample = null;
        for (int warm = 0; warm < 200; warm++) {
            sample = builder.update(exchange, watching.get(warm % watching.size()));
        }
        long[] broadcastNanos = new long[REPEATS * 4];
        for (int r = 0; r < broadcastNanos.length; r++) {
            long start = System.nanoTime();
            TerminalUpdates.Shared shared = TerminalUpdates.shared(exchange);
            for (UUID viewer : watching) {
                builder.update(exchange, viewer, shared);
            }
            broadcastNanos[r] = System.nanoTime() - start;
        }
        int[] raw = new int[watching.size()];
        int[] packed = new int[watching.size()];
        for (int v = 0; v < watching.size(); v++) {
            byte[] bytes = encode(builder.update(exchange, watching.get(v)));
            raw[v] = bytes.length;
            packed[v] = deflate(bytes);
        }
        double rawMean = Arrays.stream(raw).average().orElse(0);
        double packedMean = Arrays.stream(packed).average().orElse(0);
        System.out.printf(Locale.ROOT, "  one broadcast to %d viewers: median %.2f ms to build (%.3f ms per viewer)%n",
                watching.size(), ms(median(broadcastNanos)), ms(median(broadcastNanos)) / watching.size());
        System.out.printf(Locale.ROOT, "  TerminalUpdate per viewer: %.1f KiB encoded, %.1f KiB after the network's zlib (max %.1f / %.1f KiB)%n",
                rawMean / 1024, packedMean / 1024, Arrays.stream(raw).max().orElse(0) / 1024.0, Arrays.stream(packed).max().orElse(0) / 1024.0);
        System.out.printf(Locale.ROOT, "  at 5 broadcasts a second: %.1f ms of server tick a second, %.0f KiB/s sent after compression (%.0f KiB/s before)%n",
                5 * ms(median(broadcastNanos)), 5 * watching.size() * packedMean / 1024, 5 * watching.size() * rawMean / 1024);
        if (sample == null) {
            throw new AssertionError("no update built");
        }
    }

    /** What the review's first finding is about: accounts that exist only because their owner once logged in, hour after hour. */
    static void emptyVisitors(int viewers) throws Exception {
        System.out.printf(Locale.ROOT, "%n== 300 active accounts, then 2000 visitors who never traded ==%n");
        World world = build(300, 7);
        Exchange exchange = world.exchange();
        Map<String, long[]> beforePhases = new LinkedHashMap<>();
        long before = hourCost(exchange, world.online(), beforePhases);
        int beforeSave = saveSize(exchange);
        for (int i = 0; i < 2000; i++) {
            exchange.account(new UUID(88, i));
        }
        Map<String, long[]> afterPhases = new LinkedHashMap<>();
        long after = hourCost(exchange, world.online(), afterPhases);
        int afterSave = saveSize(exchange);
        System.out.printf(Locale.ROOT, "  an hour: %.3f ms -> %.3f ms; a 240-hour catch-up: %.0f ms -> %.0f ms%n",
                ms(before), ms(after), ms(before) * CATCH_UP, ms(after) * CATCH_UP);
        System.out.printf(Locale.ROOT, "  saved exchange (gzip NBT, as on disk): %.1f KiB -> %.1f KiB, %.0f bytes per empty account%n",
                beforeSave / 1024.0, afterSave / 1024.0, (afterSave - beforeSave) / 2000.0);
        System.out.println("  phases that grew most (ms per hour, before -> after):");
        afterPhases.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue()[0] - beforePhases.get(b.getKey())[0], a.getValue()[0] - beforePhases.get(a.getKey())[0]))
                .limit(5)
                .forEach(e -> System.out.printf(Locale.ROOT, "    %-24s %.3f -> %.3f%n", e.getKey(),
                        ms(beforePhases.get(e.getKey())[0]) / (DAY * 10), ms(e.getValue()[0]) / (DAY * 10)));
        Builder builder = new Builder();
        byte[] bytes = encode(builder.update(exchange, world.players().get(0)));
        System.out.printf(Locale.ROOT, "  a viewer's TerminalUpdate is still %.1f KiB (accounts aren't listed in it)%n", bytes.length / 1024.0);
    }

    private static long hourCost(Exchange exchange, List<UUID> online, Map<String, long[]> phases) {
        for (Exchange.Phase phase : Exchange.PHASES) {
            phases.put(phase.name(), new long[1]);
        }
        long[] hours = new long[DAY * 10];
        for (int i = 0; i < hours.length; i++) {
            long start = System.nanoTime();
            online.forEach(exchange::markSeen);
            timedStep(exchange, EconomySimulation.open(exchange.market().currentStep()), phases, 0);
            hours[i] = System.nanoTime() - start;
        }
        return Arrays.stream(hours).sum() / hours.length;
    }

    private static void timedStep(Exchange exchange, boolean open, Map<String, long[]> phases, int run) {
        Exchange.Hour hour = new Exchange.Hour(open);
        for (Exchange.Phase phase : Exchange.PHASES) {
            long start = System.nanoTime();
            if (phase.when().test(exchange, hour)) {
                phase.run().accept(exchange, hour);
            }
            phases.get(phase.name())[run] += System.nanoTime() - start;
        }
    }

    private static int saveSize(Exchange exchange) throws IOException {
        Tag tag = Exchange.CODEC.encodeStart(NbtOps.INSTANCE, exchange).getOrThrow();
        CompoundTag root = new CompoundTag();
        root.put("exchange", tag);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(root, out);
        return out.size();
    }

    private static byte[] encode(TerminalUpdate update) {
        ByteBuf buffer = Unpooled.buffer();
        TerminalUpdate.STREAM_CODEC.encode(buffer, update);
        byte[] bytes = new byte[buffer.readableBytes()];
        buffer.readBytes(bytes);
        return bytes;
    }

    /** The size Minecraft's connection sends, which deflates every packet over its threshold at the default level. */
    private static int deflate(byte[] bytes) {
        Deflater deflater = new Deflater();
        deflater.setInput(bytes);
        deflater.finish();
        byte[] out = new byte[bytes.length + 64];
        int size = 0;
        while (!deflater.finished()) {
            size += deflater.deflate(out);
        }
        deflater.end();
        return size;
    }

    private static int count(Iterable<?> items) {
        int n = 0;
        for (Object ignored : items) {
            n++;
        }
        return n;
    }

    private static long median(long[] values) {
        long[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    private static double ms(long nanos) {
        return nanos / 1e6;
    }

    /** What a viewer is sent: {@code TerminalUpdates}, which {@code TerminalService} builds every update with, at the exchange's own hour. */
    static final class Builder {
        TerminalUpdate update(Exchange exchange, UUID player) {
            return update(exchange, player, TerminalUpdates.shared(exchange));
        }

        TerminalUpdate update(Exchange exchange, UUID player, TerminalUpdates.Shared shared) {
            long clock = exchange.market().currentStep() * TerminalService.TICKS_PER_STEP;
            return TerminalUpdates.update(exchange, player, shared, TerminalUpdate.Opens.NOTHING, clock, TerminalUpdate.Answer.QUIET);
        }
    }
}
