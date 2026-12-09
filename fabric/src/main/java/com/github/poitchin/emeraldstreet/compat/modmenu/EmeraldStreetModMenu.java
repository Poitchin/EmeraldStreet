package com.github.poitchin.emeraldstreet.compat.modmenu;

import com.github.poitchin.emeraldstreet.client.SettingsScreen;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** The settings key beside the mod in Mod Menu's list, for players who have Mod Menu; only it loads this class. */
public final class EmeraldStreetModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return SettingsScreen::new;
    }
}
