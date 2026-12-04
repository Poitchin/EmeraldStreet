package com.github.poitchin.emeraldstreet.market;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.List;

/**
 * A headline. Its text is in the lang file under {@code emeraldstreet.news.<id>}. {@code direction} is -1, 0 or 1.
 *
 * @param args    what the text fills in, such as a trader's name. Never a figure that could expose hidden value
 * @param wording which of its event's wordings it was published in: 0 is {@code emeraldstreet.news.<id>}, and {@code n} is
 *                {@code emeraldstreet.news.<id>.<n>}. Chosen when it's published, so the News app, chat and the paper agree
 */
public record News(long step, String id, int direction, List<String> args, int wording) {
    public static final Codec<News> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("step").forGetter(News::step),
            Codec.STRING.fieldOf("id").forGetter(News::id),
            Codec.INT.fieldOf("direction").forGetter(News::direction),
            Codec.STRING.listOf().optionalFieldOf("args", List.of()).forGetter(News::args),
            Codec.INT.optionalFieldOf("wording", 0).forGetter(News::wording)
    ).apply(i, News::new));

    public News(long step, String id, int direction, List<String> args) {
        this(step, id, direction, args, 0);
    }

    public News(long step, String id, int direction) {
        this(step, id, direction, List.of());
    }
}
