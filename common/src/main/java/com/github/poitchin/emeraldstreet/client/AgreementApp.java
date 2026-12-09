package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.network.TerminalAction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The account agreement: all a new player's Terminal shows until they agree to it, which opens their account, and then the Prospectus.
 * Until then they have no account, the screen has no Home key, and Escape closes the Terminal; the server refuses anything else they ask.
 *
 * <p>Its clauses are dry, and a few are not, for whoever reads that far. The key to agree waits, greyed out, until the page has been
 * scrolled to its end, as such keys do. Every word is in the lang file.
 */
final class AgreementApp extends TerminalApp {
    /** The agreement's clauses, in order, each a heading and a paragraph, {@code emeraldstreet.agreement.<id>} and {@code .<id>.text}. */
    private static final String[] CLAUSES = {"definitions", "account", "risk", "nature", "indemnity", "conduct", "notices", "fees",
            "advice", "changes", "law", "whole"};
    private Scroller pages;
    private Button agreeButton;
    /** Whether the page has been scrolled to its end since it was opened, which agreeing needs. */
    private boolean readToEnd;

    AgreementApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        Component agree = Component.translatable("emeraldstreet.agreement.agree");
        int width = fit(60, agree);
        pages = new Scroller(x, y, pageWidth(), aboveBar() - y);
        agreeButton = add(button(agree, b -> agree()).bounds(left() + panelWidth() - PADDING - width, barY(), width, BAR_HEIGHT)
                .help(agreeHelp()).build());
    }

    @Override
    void refresh(boolean shown) {
        pages.refresh(shown);
        agreeButton.visible = shown;
        agreeButton.active = readToEnd;
        ((ThemedButton) agreeButton).setHelp(agreeHelp());
    }

    /** The key's tooltip: while it waits for the end of the page it says so; once ready it states what pressing it does. */
    private Component agreeHelp() {
        return Component.translatable(readToEnd ? "emeraldstreet.agreement.agree.help" : "emeraldstreet.agreement.agree.locked");
    }

    @Override
    void scroll(int rows) {
        pages.scroll(rows);
    }

    @Override
    void viewChanged() {
        if (!shown()) {
            pages.reset();
            readToEnd = false;
        }
    }

    /**
     * With no account there's no desktop to go back to: Escape leaves the Terminal, and the agreement waits for next time. Someone who has
     * agreed already, shown it again, goes back to the desktop.
     */
    @Override
    boolean escape() {
        if (state().desk().signed()) {
            return false;
        }
        screen.onClose();
        return true;
    }

    /** Agrees, and goes on to the Prospectus, as a new account's paperwork does. The server's answer shows on the status line under it. */
    private void agree() {
        send(new TerminalAction.Sign());
        ClientPrefs.markProspectusSeen();
        screen.setView(TerminalScreen.App.PROSPECTUS);
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        int x = pages.x();
        int width = pages.inner();
        pages.begin(graphics);
        Column column = new Column(graphics, font(), x, pages.top(), width)
                .text(Component.translatable("emeraldstreet.agreement.preamble"), textColor());
        for (int i = 0; i < CLAUSES.length; i++) {
            column.gap(5);
            column.line(Component.translatable("emeraldstreet.agreement.clause", i + 1,
                    Component.translatable("emeraldstreet.agreement." + CLAUSES[i])), costColor());
            column.gap(1);
            column.text(Component.translatable("emeraldstreet.agreement." + CLAUSES[i] + ".text"), textColor());
        }
        column.gap(5).rule().gap(2);
        column.text(Component.translatable("emeraldstreet.agreement.end"), mutedColor());
        column.gap(4);
        var player = Minecraft.getInstance().player;
        Component holder = player == null ? Component.translatable("emeraldstreet.agreement.holder_unknown") : player.getName();
        column.text(Component.translatable("emeraldstreet.agreement.holder", holder), textColor());
        column.text(Component.translatable("emeraldstreet.agreement.countersigned"), mutedColor());
        int next = column.y() + 2;
        pages.end(graphics, next);
        if (!readToEnd && next <= pages.bottom()) {
            // Scrolled to the foot, or a panel tall enough to show it all: the reader may now agree.
            readToEnd = true;
            agreeButton.active = true;
            ((ThemedButton) agreeButton).setHelp(agreeHelp());
        }
    }
}
