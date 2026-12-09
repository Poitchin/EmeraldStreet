package com.github.poitchin.emeraldstreet.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The Terminal's Settings page for someone with no Terminal to hand: the same choices ({@link ClientSetting}), opened from the mods list
 * or a key, in a world or at the title screen. It's one of the game's options screens, so it looks like those and not like a Terminal.
 */
public final class SettingsScreen extends OptionsSubScreen {
    /** Opens this screen, wherever the player is. On no key until they put it on one, in Controls. */
    public static final KeyMapping KEY = new KeyMapping("key.emeraldstreet.settings", InputConstants.UNKNOWN.getValue(), KeyMapping.Category.MISC);

    public SettingsScreen(@Nullable Screen last) {
        super(last, Minecraft.getInstance().options, Component.translatable("emeraldstreet.settings.title"));
    }

    /** Each client tick: opens the screen if its key was pressed while no other was open. */
    public static void tick(Minecraft minecraft) {
        while (KEY.consumeClick()) {
            if (minecraft.gui.screen() == null) {
                minecraft.gui.setScreen(new SettingsScreen(null));
            }
        }
    }

    @Override
    protected void addOptions() {
        List<AbstractWidget> keys = new ArrayList<>();
        for (ClientSetting setting : ClientSetting.ALL) {
            Tooltip about = Tooltip.create(setting.about());
            keys.add(CycleButton.builder(setting::label, setting.chosen().get())
                    .withValues(setting.choices())
                    .withTooltip(choice -> about)
                    .create(setting.name(), (button, choice) -> setting.choose().accept(choice)));
        }
        list.addSmall(keys);
    }
}
