package com.github.poitchin.emeraldstreet.client;

import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * One of this computer's choices, as both the Terminal's Settings page and the screen outside it ({@link SettingsScreen}) offer it.
 *
 * @param prefix  the lang key its name and choices are under, {@code emeraldstreet.settings.<name>}
 * @param chosen  the choice in use
 * @param choose  what picking a choice does
 */
record ClientSetting(String prefix, List<String> choices, Supplier<String> chosen, Consumer<String> choose) {
    /** Changes the Terminal's panel size, so {@link SettingsApp} lays the screen out again when it's picked. */
    static final ClientSetting PANEL = kept("panel", ClientPrefs.PANEL, ClientPrefs.PANELS);

    static final List<ClientSetting> ALL = List.of(
            new ClientSetting("emeraldstreet.settings.theme", TerminalTheme.ids(), () -> TerminalTheme.current().id(), id -> {
                TerminalTheme.use(id);
                ClientPrefs.set(ClientPrefs.THEME, id);
            }),
            PANEL,
            new ClientSetting("emeraldstreet.settings.notices", ClientPrefs.NOTICES, ClientPrefs::notices, choice -> {
                ClientPrefs.set(ClientPrefs.NOTICES_KEY, choice);
                NoticeStrip.INSTANCE.keep(choice);
            }),
            kept("chat", ClientPrefs.CHAT_KEY, ClientPrefs.CHAT),
            kept("sounds", ClientPrefs.SOUNDS_KEY, ClientPrefs.SOUNDS));

    private static ClientSetting kept(String name, String key, List<String> choices) {
        return new ClientSetting("emeraldstreet.settings." + name, choices, () -> ClientPrefs.get(key, choices), choice -> ClientPrefs.set(key, choice));
    }

    Component name() {
        return Component.translatable(prefix);
    }

    Component label(String choice) {
        return Component.translatable(prefix + "." + choice);
    }

    /** What the choice changes, for the screen outside the Terminal, which has room for a tooltip on each. */
    Component about() {
        return Component.translatable(prefix + ".about");
    }
}
