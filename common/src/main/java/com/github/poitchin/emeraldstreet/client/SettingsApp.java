package com.github.poitchin.emeraldstreet.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * Settings, reached from the desktop, on two tabs ({@link ClientSetting#TABS}): Screen (the look, the panel's size, tips) and Alerts
 * (which notices show, what the mod says in chat, the Terminal's sounds), kept in {@link ClientPrefs} and never sent anywhere. {@link SettingsScreen} has the same choices outside the
 * Terminal. Headlines never go to chat; they're read on the News app and in the paper.
 */
final class SettingsApp extends TerminalApp {
    /** Room between a setting's name and its keys. */
    private static final int NAME_GAP = 8;

    private final List<Row> settings = new ArrayList<>();
    private Tabs tabs;
    /** The tab open, kept while the Terminal is, so a relayout (the Panel setting) stays on it. */
    private int tab;
    private Button prospectusButton;
    private int rowsTop;
    private int rowStep;
    private int nameRoom;

    /** One of this computer's choices, on tab {@code tab} at line {@code line}, with a key for each choice, the one made pressed in. */
    private record Row(ClientSetting setting, int tab, int line, List<Button> keys) {
    }

    SettingsApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        settings.clear();
        for (int page = 0; page < ClientSetting.TABS.size(); page++) {
            List<ClientSetting> onTab = ClientSetting.TABS.get(page);
            for (int line = 0; line < onTab.size(); line++) {
                settings.add(new Row(onTab.get(line), page, line, new ArrayList<>()));
            }
        }
        tabs = new Tabs(x, y, pageWidth(), page -> {
            tab = page;
            refreshWidgets();
        }, Component.translatable("emeraldstreet.settings.tab.screen"), Component.translatable("emeraldstreet.settings.tab.alerts"));
        tabs.select(tab);
        // The names in a column of their own, capped so a long translation never crushes the keys beside them.
        int names = 0;
        for (Row row : settings) {
            names = Math.max(names, font().width(row.setting().name()));
        }
        nameRoom = Math.min(names, pageWidth() / 3);
        int keysLeft = x + nameRoom + NAME_GAP;
        int room = x + pageWidth() - keysLeft;
        rowsTop = tabs.bottom() + 4;
        rowStep = large() ? BAR_HEIGHT + 6 : BAR_HEIGHT + 4;
        for (Row row : settings) {
            ClientSetting setting = row.setting();
            List<Button> keys = row.keys();
            int[] wanted = setting.choices().stream().mapToInt(choice -> fit(40, setting.label(choice))).toArray();
            int[] keyWidths = spread(room, KEY_GAP, wanted);
            int at = keysLeft;
            for (int i = 0; i < setting.choices().size(); i++) {
                String choice = setting.choices().get(i);
                keys.add(add(button(setting.label(choice), b -> {
                    setting.choose().accept(choice);
                    if (setting == ClientSetting.PANEL) {
                        // The pages are laid out from the panel's size, so they're laid out again; the open page stays.
                        screen.relayout();
                    } else {
                        refreshWidgets();
                    }
                }).bounds(at, rowsTop + row.line() * rowStep, keyWidths[i], BAR_HEIGHT).choice().build()));
                at += keyWidths[i] + KEY_GAP;
            }
        }

        // The Prospectus can be read again from here, at the foot of the page.
        Component prospectus = Component.translatable("emeraldstreet.settings.prospectus");
        int width = fit(60, prospectus);
        prospectusButton = add(button(prospectus, b -> screen.setView(TerminalScreen.App.PROSPECTUS))
                .bounds(left() + panelWidth() - PADDING - width, barY(), width, BAR_HEIGHT)
                .help(Component.translatable("emeraldstreet.settings.prospectus.about")).build());
    }

    @Override
    void refresh(boolean shown) {
        tabs.refresh(shown);
        for (Row row : settings) {
            String made = row.setting().chosen().get();
            for (int i = 0; i < row.keys().size(); i++) {
                row.keys().get(i).visible = shown && row.tab() == tab;
                row.keys().get(i).active = !row.setting().choices().get(i).equals(made);
            }
        }
        prospectusButton.visible = shown;
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        int x = left + PADDING;
        tabs.draw(graphics);
        extractComputer(graphics, x);
        // Beside the key that reopens it, kept inside the action bar's height so a long translation never climbs into the content above.
        Component about = Component.translatable("emeraldstreet.settings.prospectus.about");
        int aboutWidth = Math.max(1, prospectusButton.getX() - x - 6);
        int lines = font().split(about, aboutWidth).size();
        if (lines <= 2) {
            int aboutY = prospectusButton.getY() + Math.max(0, (BAR_HEIGHT - lines * LINE) / 2);
            new Column(graphics, font(), x, aboutY, aboutWidth).text(about, mutedColor());
        } else {
            new Column(graphics, font(), x, prospectusButton.getY() + (BAR_HEIGHT - 8) / 2, aboutWidth).line(about, mutedColor());
        }
    }

    private void extractComputer(GuiGraphicsExtractor graphics, int x) {
        for (Row row : settings) {
            if (row.tab() != tab) {
                continue;
            }
            int y = rowsTop + row.line() * rowStep + (BAR_HEIGHT - 8) / 2;
            Component name = row.setting().name();
            ThemedButton.slide(graphics, font(), name, x, y, Math.max(1, nameRoom), textColor());
            speak(name);
        }
    }
}
