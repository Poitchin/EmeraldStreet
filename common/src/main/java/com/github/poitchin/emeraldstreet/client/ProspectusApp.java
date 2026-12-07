package com.github.poitchin.emeraldstreet.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The Prospectus: a short guide given the first time a player opens a Terminal, and kept behind a key on the Settings page. It says
 * what a share is, how to make a first trade, what each app is for, where the Trader's Handbook comes from, and that none of it is
 * financial advice. The handbook explains the rest. Every word is in the lang file.
 */
final class ProspectusApp extends TerminalApp {
    /** The guide's sections, each a heading and a paragraph, {@code emeraldstreet.prospectus.<id>} and {@code .<id>.text}. */
    private static final String[] SECTIONS = {"shares", "deposit", "apps", "handbook", "advice"};
    private static final int ICON = 16;
    /** The room above the list of apps and under each of them, so that each reads as its own entry. */
    private static final int APP_GAP = 6;
    private Scroller pages;
    private Button doneButton;

    ProspectusApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        Component done = Component.translatable("emeraldstreet.prospectus.done");
        int doneWidth = fit(50, done);
        int keyY = barY();
        pages = new Scroller(x, y, pageWidth(), aboveBar() - y);
        doneButton = add(button(done, b -> screen.setView(null)).bounds(left() + panelWidth() - PADDING - doneWidth, keyY, doneWidth, BAR_HEIGHT).build());
    }

    @Override
    void refresh(boolean shown) {
        pages.refresh(shown);
        doneButton.visible = shown;
    }

    @Override
    void scroll(int rows) {
        pages.scroll(rows);
    }

    @Override
    void viewChanged() {
        if (!shown()) {
            pages.reset();
        }
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        int x = pages.x();
        int width = pages.inner();
        pages.begin(graphics);
        Column column = new Column(graphics, font(), x, pages.top(), width)
                .text(Component.translatable("emeraldstreet.prospectus.welcome"), textColor());
        for (String section : SECTIONS) {
            column.gap(4).rule().gap(2);
            column.line(Component.translatable("emeraldstreet.prospectus." + section), costColor());
            column.gap(1);
            column.text(Component.translatable("emeraldstreet.prospectus." + section + ".text"), textColor());
            if (section.equals("apps")) {
                column.gap(APP_GAP);
                int textX = x + ICON + 6;
                int textWidth = width - ICON - 6;
                int index = 0;
                for (TerminalScreen.App app : TerminalScreen.App.values()) {
                    if (!app.tile) {
                        continue;
                    }
                    // Each app as its own entry: its icon at the left, its number key and name on the first line, what it's for under them.
                    int rowY = column.y();
                    blit(graphics, "icon/" + app.icon, x, rowY, ICON, ICON);
                    Column entry = new Column(graphics, font(), textX, rowY, textWidth)
                            .line(Component.translatable("emeraldstreet.prospectus.app", TerminalScreen.numberOf(index++),
                                    Component.translatable("emeraldstreet.terminal." + app.label)), textColor())
                            .text(Component.translatable("emeraldstreet.prospectus.app." + app.icon), mutedColor());
                    column.gap(Math.max(ICON, entry.y() - rowY) + APP_GAP);
                }
            }
        }
        column.gap(4).rule().gap(2);
        column.text(Component.translatable("emeraldstreet.prospectus.again"), mutedColor());
        pages.end(graphics, column.y() + 2);
    }
}
