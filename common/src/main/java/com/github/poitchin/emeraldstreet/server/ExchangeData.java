package com.github.poitchin.emeraldstreet.server;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.market.Exchange;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** The world's one exchange, saved with the world. It is stored per server, not per dimension. */
public final class ExchangeData extends SavedData {
    private static final Codec<ExchangeData> CODEC = RecordCodecBuilder.create(i -> i.group(
            Exchange.CODEC.fieldOf("exchange").forGetter(ExchangeData::exchange),
            Codec.LONG.fieldOf("last_clock").forGetter(ExchangeData::lastClock),
            Codec.BOOL.optionalFieldOf("traders_enabled", true).forGetter(data -> data.exchange.tradersEnabled()),
            Codec.BOOL.optionalFieldOf("traders_shown", true).forGetter(data -> data.exchange.tradersShown()),
            Codec.BOOL.optionalFieldOf("tax_enabled", true).forGetter(data -> data.exchange.taxEnabled()),
            Codec.BOOL.optionalFieldOf("loans_enabled", true).forGetter(data -> data.exchange.loansEnabled()),
            Codec.BOOL.optionalFieldOf("policies_enabled", true).forGetter(data -> data.exchange.ministryEnabled())
    ).apply(i, ExchangeData::new));

    private static final SavedDataType<ExchangeData> TYPE = new SavedDataType<>(Constants.id("exchange"),
            () -> new ExchangeData(new Exchange(ThreadLocalRandom.current().nextLong()), -1, true, true, true, true, true), CODEC, null);

    private final Exchange exchange;
    private long lastClock;

    private ExchangeData(Exchange exchange, long lastClock, boolean tradersEnabled, boolean tradersShown, boolean taxEnabled,
                         boolean loansEnabled, boolean policiesEnabled) {
        this.exchange = exchange;
        this.lastClock = lastClock;
        exchange.setTraders(tradersEnabled, tradersShown);
        exchange.setTaxEnabled(taxEnabled);
        exchange.setLoansEnabled(loansEnabled);
        exchange.setMinistryEnabled(policiesEnabled);
        exchange.setDormancyEnabled(true);
        exchange.setPensionFundEnabled(true);
    }

    public static ExchangeData get(MinecraftServer server) {
        ExchangeData data = server.getDataStorage().computeIfAbsent(TYPE);
        boolean listingChanged = CompanyCatalog.sync(server, data) != null;
        TraderCatalog.sync(server, data);
        LuxuryCatalog.sync(server, data);
        if (listingChanged) {
            TerminalService.listingChanged(server);
        }
        return data;
    }

    public Exchange exchange() {
        return exchange;
    }

    public long lastClock() {
        return lastClock;
    }

    public void setLastClock(long clock) {
        lastClock = clock;
    }
}
