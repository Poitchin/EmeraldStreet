package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * A company's regular report. It holds words and nothing else, so that it can't give away hidden value. Its text is in the
 * lang file under {@code emeraldstreet.report.<beat|in_line|miss>.<line>}.
 *
 * @param result 1 for a beat, 0 for in line and -1 for a miss
 * @param line   which of the wordings for that result, below {@link Market#REPORT_LINES}
 */
public record CompanyReport(long step, String ticker, int result, int line) {
    public static final Codec<CompanyReport> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("step").forGetter(CompanyReport::step),
            Codec.STRING.fieldOf("ticker").forGetter(CompanyReport::ticker),
            Codec.INT.fieldOf("result").forGetter(CompanyReport::result),
            Codec.INT.fieldOf("line").forGetter(CompanyReport::line)
    ).apply(i, CompanyReport::new));
}
