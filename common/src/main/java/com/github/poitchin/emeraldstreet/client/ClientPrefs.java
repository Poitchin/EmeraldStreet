package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.Constants;
import com.github.poitchin.emeraldstreet.content.ChatLine;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/**
 * What this computer remembers, in {@code config/emeraldstreet-client.properties}: the choices on the Settings page, inside the Terminal
 * and out ({@link ClientSetting}: look, panel size, notices, chat and sounds), and whether the Prospectus has been seen. Nothing here reaches a server, and
 * losing the file only puts every choice back to its default.
 */
final class ClientPrefs {
    private static final String PROSPECTUS_SEEN = "prospectus_seen";

    /** Resolves {@code config/emeraldstreet-client.properties} under Minecraft's game directory, falling back to CWD in plain unit tests. */
    static Path configFile() {
        if (configOverride != null) {
            return configOverride;
        }
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft != null && minecraft.gameDirectory != null) {
                return minecraft.gameDirectory.toPath().resolve("config").resolve("emeraldstreet-client.properties");
            }
        } catch (Throwable ignored) {
            // Plain unit tests without a running Minecraft instance fall back to CWD.
        }
        return Path.of("config", "emeraldstreet-client.properties");
    }

    static void useFile(Path file) {
        configOverride = file;
        cached = null;
    }

    /** The look, which {@link TerminalTheme} also reads as it starts. */
    static final String THEME = "terminal_theme";
    /** The panel's size: {@link #PANELS}. */
    static final String PANEL = "panel_size";
    /** Which notices show on the Terminal's screen as they come: {@link #NOTICES}. Named for when they were toasts. */
    static final String NOTICES_KEY = "toasts";
    /** Which of the mod's lines show in chat: {@link #CHAT}. */
    static final String CHAT_KEY = "chat";
    /** Whether the Terminal makes its sounds: {@link #SOUNDS}. */
    static final String SOUNDS_KEY = "sounds";
    /** Whether keys and jargon explain themselves as tooltips: {@link #HELP}. The narrator reads them either way. */
    static final String HELP_KEY = "help";

    /** The order the Market's list is in ({@link MarketView.Sort}), and which stocks it shows ({@link MarketView.Filter}). Kept as left, not on Settings. */
    static final String MARKET_SORT = "market_sort";
    static final String MARKET_FILTER = "market_filter";

    /** Fit the window (the large panel whenever there's room for it), or always compact. The first is the default. */
    static final List<String> PANELS = List.of("fit", "compact");
    /** Every notice, urgent ones only, or none. The Inbox keeps them all whichever. */
    static final List<String> NOTICES = List.of("all", "urgent", "off");
    /** Every line the mod says in chat, only those to this player, or none. Nobody else's chat, and no command's answer, is touched. */
    static final List<String> CHAT = List.of("all", "mine", "off");
    static final List<String> SOUNDS = List.of("on", "off");
    static final List<String> HELP = List.of("on", "off");

    private static Properties cached;
    private static Path configOverride;

    private ClientPrefs() {
    }

    static boolean prospectusSeen() {
        return Boolean.parseBoolean(load().getProperty(PROSPECTUS_SEEN, "false"));
    }

    static void markProspectusSeen() {
        set(PROSPECTUS_SEEN, "true");
    }

    /** A choice, or the first of {@code choices} if there's none or it isn't one of them. */
    static String get(String key, List<String> choices) {
        String value = load().getProperty(key);
        return value != null && choices.contains(value.trim()) ? value.trim() : choices.getFirst();
    }

    static String panel() {
        return get(PANEL, PANELS);
    }

    static String notices() {
        return get(NOTICES_KEY, NOTICES);
    }

    static boolean sounds() {
        return get(SOUNDS_KEY, SOUNDS).equals("on");
    }

    static boolean help() {
        return get(HELP_KEY, HELP).equals("on");
    }

    /** Whether a notice shows on the Terminal's screen under this choice. */
    static boolean showsNotice(String choice, boolean urgent) {
        return switch (choice) {
            case "off" -> false;
            case "urgent" -> urgent;
            default -> true;
        };
    }

    /** Whether a message reaches the chat under the choice made: anything that isn't one of the mod's own lines always does. */
    static boolean showsChat(Component message) {
        ChatLine.Kind kind = ChatLine.kindOf(message);
        return kind == null || switch (get(CHAT_KEY, CHAT)) {
            case "off" -> false;
            case "mine" -> kind == ChatLine.Kind.PERSONAL;
            default -> true;
        };
    }

    /** Remembers a choice, at once, in the file. */
    static void set(String key, String value) {
        Properties properties = load();
        properties.setProperty(key, value);
        Path file = configFile();
        try {
            Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(file)) {
                properties.store(writer, "Emerald Street's client settings");
            }
        } catch (IOException e) {
            Constants.LOG.warn("Couldn't save {}: {}", file, e.getMessage());
        }
    }

    /** The file, read once: every later choice is made here and written through. */
    private static Properties load() {
        if (cached == null) {
            cached = read();
        }
        return cached;
    }

    private static Properties read() {
        Properties properties = new Properties();
        Path file = configFile();
        if (Files.isRegularFile(file)) {
            try (Reader reader = Files.newBufferedReader(file)) {
                properties.load(reader);
            } catch (IOException | IllegalArgumentException e) {
                return new Properties();
            }
        }
        return properties;
    }
}
