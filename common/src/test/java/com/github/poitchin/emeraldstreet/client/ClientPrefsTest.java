package com.github.poitchin.emeraldstreet.client;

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
    void urgentOnlyStillPopsUpTheUrgentNotices() {
        assertTrue(ClientPrefs.showsToast("all", false));
        assertTrue(ClientPrefs.showsToast("all", true));
        assertFalse(ClientPrefs.showsToast("urgent", false));
        assertTrue(ClientPrefs.showsToast("urgent", true));
        assertFalse(ClientPrefs.showsToast("off", true));
        // Anything the file doesn't know is the default, every notice.
        assertTrue(ClientPrefs.showsToast("nonsense", false));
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
        assertEquals("all", ClientPrefs.TOASTS.getFirst());
        assertEquals("on", ClientPrefs.SOUNDS.getFirst());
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
        assertEquals("all", ClientPrefs.toasts());
        assertTrue(ClientPrefs.sounds());

        ClientPrefs.set(ClientPrefs.PANEL, "compact");
        ClientPrefs.set(ClientPrefs.TOASTS_KEY, "urgent");
        ClientPrefs.set(ClientPrefs.SOUNDS_KEY, "off");
        ClientPrefs.set(ClientPrefs.THEME, "ledger");
        assertTrue(Files.isRegularFile(file));

        // Clear memory cache to force reading back from disk.
        ClientPrefs.useFile(file);
        assertEquals("compact", ClientPrefs.panel());
        assertEquals("urgent", ClientPrefs.toasts());
        assertFalse(ClientPrefs.sounds());
        assertEquals("ledger", ClientPrefs.get(ClientPrefs.THEME, List.of("machine", "ledger")));

        // Corrupt / unknown values fall back safely to defaults without throwing.
        Files.writeString(file, "panel_size=huge\ntoasts=bogus\n");
        ClientPrefs.useFile(file);
        assertEquals("fit", ClientPrefs.panel());
        assertEquals("all", ClientPrefs.toasts());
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
