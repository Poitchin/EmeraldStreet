package com.github.poitchin.emeraldstreet.market;

import java.math.BigInteger;

/** Money is a long count of hundredths of an emerald ("cents"), so balances never pick up floating-point errors. */
public final class Money {
    public static final long CENTS_PER_EMERALD = 100;

    private Money() {
    }

    public static String format(long cents) {
        String sign = cents < 0 ? "-" : "";
        long abs = Math.abs(cents);
        return "%s%d.%02d".formatted(sign, abs / CENTS_PER_EMERALD, abs % CENTS_PER_EMERALD);
    }

    /** Pro-rata share {@code amount * part / total}, using exact integer math so large amounts never overflow {@code long}. */
    public static long share(long amount, long part, long total) {
        return BigInteger.valueOf(amount).multiply(BigInteger.valueOf(part)).divide(BigInteger.valueOf(total)).longValueExact();
    }
}
