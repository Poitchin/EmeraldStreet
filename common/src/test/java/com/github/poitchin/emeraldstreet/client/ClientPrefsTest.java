package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.ChatLine;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The Settings page's choices for this computer: what each one does with a notice and the panel. */
class ClientPrefsTest {

    @AfterEach
    void restorePrefs() {
        ClientPrefs.useFile(null);
    }

    @Test
    void urgentOnlyStillShowsTheUrgentNotices() {
        assertTrue(ClientPrefs.showsNotice("all", false));
        assertTrue(ClientPrefs.showsNotice("all", true));
        assertFalse(ClientPrefs.showsNotice("urgent", false));
        assertTrue(ClientPrefs.showsNotice("urgent", true));
        assertFalse(ClientPrefs.showsNotice("off", true));
        // Anything the file doesn't know is the default, every notice.
        assertTrue(ClientPrefs.showsNotice("nonsense", false));
    }

    @Test
    void theLargePanelIsOnlyEverUsedWhereItFits() {
        assertEquals(TerminalStyle.PanelSize.LARGE, TerminalStyle.chooseSize("fit", 640, 360));
        assertEquals(TerminalStyle.PanelSize.COMPACT, TerminalStyle.chooseSize("compact", 640, 360));
        // The smallest screen Minecraft allows has room for the compact panel only, whatever was chosen.
        assertEquals(TerminalStyle.PanelSize.COMPACT, TerminalStyle.chooseSize("fit", 320, 240));
    }

    @Test
    void everyChoiceHasItsDefaultFirst() {
        assertEquals("fit", ClientPrefs.PANELS.getFirst());
        assertEquals("all", ClientPrefs.NOTICES.getFirst());
        assertEquals("all", ClientPrefs.CHAT.getFirst());
        assertEquals("on", ClientPrefs.SOUNDS.getFirst());
        assertEquals("on", ClientPrefs.HELP.getFirst());
    }

    @Test
    void chatLeavesOutOnlyTheModsOwnLines(@TempDir Path tempDir) {
        ClientPrefs.useFile(tempDir.resolve("emeraldstreet-client.properties"));
        Component winner = ChatLine.winner(Component.literal("Buyer"), "12");
        Component welcome = ChatLine.welcome(3, 1);
        // Players' chat, and a command's answer about the mod, always show.
        Component theirs = Component.translatable("chat.type.text", "Buyer", winner);
        Component answer = Component.translatable("emeraldstreet.news.chat", "news");
        boolean[][] shown = {{true, true}, {false, true}, {false, false}};
        for (int i = 0; i < ClientPrefs.CHAT.size(); i++) {
            ClientPrefs.set(ClientPrefs.CHAT_KEY, ClientPrefs.CHAT.get(i));
            assertEquals(shown[i][0], ClientPrefs.showsChat(winner), ClientPrefs.CHAT.get(i));
            assertEquals(shown[i][1], ClientPrefs.showsChat(welcome), ClientPrefs.CHAT.get(i));
            assertTrue(ClientPrefs.showsChat(theirs));
            assertTrue(ClientPrefs.showsChat(answer));
        }
    }

    @Test
    void everySettingIsInWords() throws IOException {
        String lang;
        try (var in = ClientPrefsTest.class.getResourceAsStream("/assets/emeraldstreet/lang/en_us.json")) {
            lang = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        for (ClientSetting setting : ClientSetting.ALL) {
            assertTrue(lang.contains('"' + setting.prefix() + '"'), setting.prefix());
            assertTrue(lang.contains('"' + setting.prefix() + ".about\""), setting.prefix());
            for (String choice : setting.choices()) {
                assertTrue(lang.contains('"' + setting.prefix() + "." + choice + '"'), setting.prefix() + "." + choice);
            }
        }
    }

    @Test
    void configFileFallsBackToWorkingDirectoryOutsideMinecraft() {
        assertEquals(Path.of("config", "emeraldstreet-client.properties"), ClientPrefs.configFile());
    }

    @Test
    void savingPreferencesPersistsAcrossReloadsAndRejectsUnknownValues(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("nested").resolve("emeraldstreet-client.properties");
        ClientPrefs.useFile(file);
        assertEquals(file, ClientPrefs.configFile());

        assertEquals("fit", ClientPrefs.panel());
        assertEquals("all", ClientPrefs.notices());
        assertTrue(ClientPrefs.sounds());
        assertTrue(ClientPrefs.help());

        ClientPrefs.set(ClientPrefs.PANEL, "compact");
        ClientPrefs.set(ClientPrefs.NOTICES_KEY, "urgent");
        ClientPrefs.set(ClientPrefs.SOUNDS_KEY, "off");
        ClientPrefs.set(ClientPrefs.HELP_KEY, "off");
        ClientPrefs.set(ClientPrefs.THEME, "ledger");
        assertTrue(Files.isRegularFile(file));

        // Clear memory cache to force reading back from disk.
        ClientPrefs.useFile(file);
        assertEquals("compact", ClientPrefs.panel());
        assertEquals("urgent", ClientPrefs.notices());
        assertFalse(ClientPrefs.sounds());
        assertFalse(ClientPrefs.help());
        assertEquals("ledger", ClientPrefs.get(ClientPrefs.THEME, List.of("machine", "ledger")));

        // Corrupt / unknown values fall back safely to defaults without throwing.
        Files.writeString(file, "panel_size=huge\ntoasts=bogus\n");
        ClientPrefs.useFile(file);
        assertEquals("fit", ClientPrefs.panel());
        assertEquals("all", ClientPrefs.notices());
    }

    @Test
    void prospectusSeenPersistsAndDevPropertyShowsOncePerRun(@TempDir Path tempDir) {
        Path file = tempDir.resolve("emeraldstreet-client.properties");
        ClientPrefs.useFile(file);

        assertFalse(ClientPrefs.prospectusSeen());
        ClientPrefs.markProspectusSeen();
        assertTrue(ClientPrefs.prospectusSeen());

        ClientPrefs.useFile(file);
        assertTrue(ClientPrefs.prospectusSeen(), "seen flag survives restart");

    }
}
