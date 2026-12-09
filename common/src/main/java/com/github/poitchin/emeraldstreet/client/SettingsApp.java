package com.github.poitchin.emeraldstreet.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * Settings, reached from the desktop: this computer's look, the panel's size, which notices show, what the mod says in chat and whether
 * the Terminal makes sounds, kept in {@link ClientPrefs} and never sent anywhere. {@link SettingsScreen} has the same choices outside the
 * Terminal. Headlines never go to chat; they're read on the News app and in the paper.
 */
final class SettingsApp extends TerminalApp {
    /** Room between a setting's name and its keys. */
    private static final int NAME_GAP = 8;

    private final List<Row> settings = new ArrayList<>();
    private Button prospectusButton;
    private Scroller computerNoteScroller;
    private int rowsTop;
    private int rowStep;
    private int nameRoom;

    /** One of this computer's choices, with a key for each choice on its row, the one made pressed in. */
    private record Row(ClientSetting setting, List<Button> keys) {
    }

    SettingsApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        settings.clear();
        for (ClientSetting setting : ClientSetting.ALL) {
            settings.add(new Row(setting, new ArrayList<>()));
        }
        // The names in a column of their own, capped so a long translation never crushes the keys beside them.
        int names = 0;
        for (Row row : settings) {
            names = Math.max(names, font().width(row.setting().name()));
        }
        nameRoom = Math.min(names, pageWidth() / 3);
        int keysLeft = x + nameRoom + NAME_GAP;
        int room = x + pageWidth() - keysLeft;
        rowsTop = y + 2;
        rowStep = large() ? BAR_HEIGHT + 6 : BAR_HEIGHT + 4;
        for (int row = 0; row < settings.size(); row++) {
            ClientSetting setting = settings.get(row).setting();
            List<Button> keys = settings.get(row).keys();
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
                }).bounds(at, rowsTop + row * rowStep, keyWidths[i], BAR_HEIGHT).choice().build()));
                at += keyWidths[i] + KEY_GAP;
            }
        }
        int noteTop = rowsTop + settings.size() * rowStep + 2;
        computerNoteScroller = new Scroller(x, noteTop, pageWidth(), Math.max(LINE, aboveBar() - noteTop));

        // The Prospectus can be read again from here, at the foot of the page.
        Component prospectus = Component.translatable("emeraldstreet.settings.prospectus");
        int width = fit(60, prospectus);
        prospectusButton = add(button(prospectus, b -> screen.setView(TerminalScreen.App.PROSPECTUS))
                .bounds(left() + panelWidth() - PADDING - width, barY(), width, BAR_HEIGHT)
                .help(Component.translatable("emeraldstreet.settings.prospectus.about")).build());
    }

    @Override
    void refresh(boolean shown) {
        for (Row row : settings) {
            String made = row.setting().chosen().get();
            for (int i = 0; i < row.keys().size(); i++) {
                row.keys().get(i).visible = shown;
                row.keys().get(i).active = !row.setting().choices().get(i).equals(made);
            }
        }
        prospectusButton.visible = shown;
        computerNoteScroller.refresh(shown);
    }

    @Override
    void scroll(int rows) {
        computerNoteScroller.scroll(rows);
    }

    @Override
    void viewChanged() {
        if (!shown()) {
            computerNoteScroller.reset();
        }
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        int x = left + PADDING;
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
        for (int row = 0; row < settings.size(); row++) {
            int y = rowsTop + row * rowStep + (BAR_HEIGHT - 8) / 2;
            Component name = settings.get(row).setting().name();
            ThemedButton.slide(graphics, font(), name, x, y, Math.max(1, nameRoom), textColor());
            speak(name);
        }
        computerNoteScroller.begin(graphics);
        Column col = new Column(graphics, font(), computerNoteScroller.x(), computerNoteScroller.top(), computerNoteScroller.inner())
                .text(Component.translatable("emeraldstreet.settings.computer.about"), mutedColor());
        computerNoteScroller.end(graphics, col.y() + 2);
    }
}
