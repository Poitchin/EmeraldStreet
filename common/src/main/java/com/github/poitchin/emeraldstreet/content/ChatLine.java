package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.Constants;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.jspecify.annotations.Nullable;

/**
 * The mod's lines of chat: an icon, the exchange's name in emerald, then what it says, with the parts that matter picked out. The server
 * sends every line as ordinary chat; each client knows them by the key they're wrapped in and leaves out those its player turned off.
 */
public final class ChatLine {
    /** Who a line is for, which is what a player chooses by. */
    public enum Kind {
        /** Something the whole server hears: the Trader of the Week, with a trophy. */
        EVERYONE("emeraldstreet.chat.everyone", "\uE010"),
        /** Something only this player hears: what waits for them in the Inbox, with an envelope. */
        PERSONAL("emeraldstreet.chat.personal", "\uE011");

        private final String key;
        private final String icon;

        Kind(String key, String icon) {
            this.key = key;
            this.icon = icon;
        }
    }

    private static final FontDescription ICONS = new FontDescription.Resource(Constants.id("chat"));
    private static final TextColor EMERALD = TextColor.fromRgb(0x41F384);

    private ChatLine() {
    }

    /** The week's winner, for everyone. */
    public static Component winner(Component name, String profit) {
        return line(Kind.EVERYONE, Component.translatable("emeraldstreet.rankings.announcement",
                name.copy().withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
                Component.literal(profit).withStyle(ChatFormatting.GREEN),
                Component.translatable("emeraldstreet.rankings.no_prize").withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC)));
    }

    /** What a returning player finds in the Inbox, and how much of it waits for an answer, if any does. */
    public static Component welcome(int notices, int answers) {
        Component found = count(notices, ChatFormatting.YELLOW);
        return line(Kind.PERSONAL, answers > 0
                ? Component.translatable("emeraldstreet.inbox.welcome_answers", found, count(answers, ChatFormatting.RED))
                : Component.translatable("emeraldstreet.inbox.welcome", found));
    }

    private static Component count(int count, ChatFormatting color) {
        return Component.literal(Integer.toString(count)).withStyle(color, ChatFormatting.BOLD);
    }

    private static Component line(Kind kind, MutableComponent message) {
        Component icon = Component.literal(kind.icon).withStyle(style -> style.withFont(ICONS).withColor(ChatFormatting.WHITE));
        Component name = Component.translatable("emeraldstreet.chat.name").withStyle(style -> style.withColor(EMERALD));
        return Component.translatable(kind.key, icon, name, message.withStyle(ChatFormatting.WHITE)).withStyle(style -> style
                .withColor(ChatFormatting.GRAY)
                .withHoverEvent(new HoverEvent.ShowText(Component.translatable("emeraldstreet.chat.about"))));
    }

    /** Which of the mod's lines a message is, or null for anyone else's. */
    public static @Nullable Kind kindOf(Component message) {
        if (message.getContents() instanceof TranslatableContents contents) {
            for (Kind kind : Kind.values()) {
                if (kind.key.equals(contents.getKey())) {
                    return kind;
                }
            }
        }
        return null;
    }
}
