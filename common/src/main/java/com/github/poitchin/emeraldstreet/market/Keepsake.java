package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Something to hang on a wall: a share certificate, a founder's certificate or an Trader of the Week trophy. It's a print of one moment,
 * saved in the item as a data component the way the paper keeps its edition, and nothing reads it back: it can't be redeemed, traded on
 * or checked, so it is worth nothing on the exchange. A redeemable one would be shares outside an account, which the borrowing limit, tax,
 * rankings and the collusion guards all assume can't exist.
 *
 * <p>Everything on one is something its holder already sees on their Terminal. Printing one changes no account and moves no money.
 *
 * @param holder  the player's name as the exchange knows it
 * @param company the company's name, empty on a trophy
 * @param ticker  the company's ticker, empty on a trophy
 * @param shares  shares held, or the founder's shares at listing; 0 on a trophy
 * @param date    the market day it was printed ({@link Edition#dayOf}), or on a trophy the week it was won
 */
public record Keepsake(Kind kind, String holder, String company, String ticker, long shares, long date) {
    public enum Kind {
        SHARES, FOUNDER, TROPHY;

        static final Codec<Kind> CODEC = SavedCodecs.keyed(values(), Kind::id, SHARES);

        public String id() {
            return SavedCodecs.lowerCase(this);
        }
    }

    public static final Codec<Keepsake> CODEC = RecordCodecBuilder.create(i -> i.group(
            Kind.CODEC.fieldOf("kind").forGetter(Keepsake::kind),
            Codec.STRING.optionalFieldOf("holder", "").forGetter(Keepsake::holder),
            Codec.STRING.optionalFieldOf("company", "").forGetter(Keepsake::company),
            Codec.STRING.optionalFieldOf("ticker", "").forGetter(Keepsake::ticker),
            Codec.LONG.optionalFieldOf("shares", 0L).forGetter(Keepsake::shares),
            Codec.LONG.optionalFieldOf("date", 0L).forGetter(Keepsake::date)
    ).apply(i, Keepsake::new));

    /** What printing a share certificate came to: a status for the Terminal's status line, and the certificate if one was printed. */
    public record Printed(String status, Keepsake certificate) {
        public static final String PRINTED = "certificate_printed";
        public static final String UNKNOWN_COMPANY = "unknown_company";
        public static final String NOTHING_TO_PRINT = "nothing_to_print";
        public static final String NO_PAPER = "no_paper";

        public boolean printed() {
            return certificate != null;
        }
    }

    /**
     * Prints a certificate of the holder's shares in a company as they stand, taking a sheet of paper only once everything else is
     * right. A short, or no holding at all, prints nothing and takes no paper. Reads the exchange and never writes it.
     *
     * @param takePaper takes one sheet from the player, and says whether there was one
     */
    public static Printed print(Exchange exchange, UUID holder, String ticker, BooleanSupplier takePaper) {
        Market.Stock stock = exchange.market().stock(ticker);
        if (stock == null) {
            return new Printed(Printed.UNKNOWN_COMPANY, null);
        }
        Account account = exchange.accounts.get(holder);
        long shares = account == null ? 0 : account.shares(ticker);
        if (shares <= 0) {
            return new Printed(Printed.NOTHING_TO_PRINT, null);
        }
        if (!takePaper.getAsBoolean()) {
            return new Printed(Printed.NO_PAPER, null);
        }
        Company company = stock.company();
        return new Printed(Printed.PRINTED, new Keepsake(Kind.SHARES, account.name(), company.name(), company.ticker(), shares,
                Edition.today(exchange)));
    }

    /** The founder's certificate, given once as their company lists, for the founder's shares it listed with. */
    static Keepsake founder(String holder, String company, String ticker, long shares, long day) {
        return new Keepsake(Kind.FOUNDER, holder, company, ticker, shares, day);
    }

    /** The Trader of the Week's trophy, for the week numbered {@code week} from the market's first hour, counting from 1. */
    static Keepsake trophy(String holder, long week) {
        return new Keepsake(Kind.TROPHY, holder, "", "", 0, week);
    }
}
