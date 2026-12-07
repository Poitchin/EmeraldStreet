package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.network.NewsText;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The Inbox: the last notices the player was sent, newest first, with their day, in full. A line that some app answers opens it when
 * clicked. What still waits for an answer is the desktop's badges, read from the state, so nothing here is marked as read.
 */
final class InboxApp extends TerminalApp {
    private Scroller list;
    /** Where each letter on screen was drawn, for clicks. */
    private final List<Drawn> drawn = new ArrayList<>();

    private record Drawn(Place place, int y0, int y1) {
    }

    /** Where a notice is answered: an app, and the tab it opens on, which only the Firm has. */
    record Place(TerminalScreen.App app, int tab) {
        Place(TerminalScreen.App app) {
            this(app, 0);
        }
    }

    InboxApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        list = new Scroller(x, y, pageWidth(), top() + pageBottom() - y);
    }

    private List<TerminalUpdate.Letter> letters() {
        return state().desk().inbox();
    }

    @Override
    void refresh(boolean shown) {
        list.refresh(shown);
    }

    @Override
    void scroll(int rows) {
        list.scroll(rows);
    }

    @Override
    void viewChanged() {
        if (!shown()) {
            list.reset();
        }
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        drawn.clear();
        int x = list.x();
        int width = list.inner();
        List<TerminalUpdate.Letter> letters = letters();
        if (letters.isEmpty()) {
            list.begin(graphics);
            Column col = new Column(graphics, font(), x, list.top() + 2, width)
                    .text(Component.translatable("emeraldstreet.inbox.empty"), mutedColor());
            list.end(graphics, col.y() + 2);
            return;
        }
        list.begin(graphics);
        int y = list.top();
        for (TerminalUpdate.Letter letter : letters) {
            Place place = answeredIn(letter.key());
            TerminalScreen.App app = place == null ? null : place.app();
            Component notice = NewsText.notice(letter.key(), letter.args());
            List<FormattedCharSequence> lines = font().split(notice, width - 4);
            int height = 11 + lines.size() * LINE + 2;
            boolean hot = app != null && list.contains(mouseX, mouseY) && mouseY >= y && mouseY < y + height;
            if (hot) {
                blit(graphics, "row_hover", x - 2, y - 1, width + 4, height);
            }
            Component day = letter.day() < 0 ? Component.translatable("emeraldstreet.inbox.earlier")
                    : dayHeading(letter.day(), dayOf(hour()));
            if (letter.urgent()) {
                day = Component.literal("! ").append(day);
            }
            int dayColor = hot ? textColor() : letter.urgent() ? costColor() : mutedColor();
            if (app != null) {
                Component open = Component.translatable("emeraldstreet.inbox.open", Component.translatable("emeraldstreet.terminal." + app.label));
                Table header = new Table(x, width - 2, Cell.left(0), Cell.right(Math.min(width / 2, font().width(open))));
                header.cell(graphics, font(), 0, y + 1, day, dayColor);
                header.cell(graphics, font(), 1, y + 1, open, hot ? textColor() : mutedColor());
            } else {
                ThemedButton.slide(graphics, font(), day, x, y + 1, width - 2, dayColor);
                speak(day);
            }
            int lineY = y + 11;
            for (FormattedCharSequence line : lines) {
                graphics.text(font(), line, x, lineY, textColor(), theme().shadow());
                lineY += LINE;
            }
            speak(notice);
            if (app != null) {
                drawn.add(new Drawn(place, y, y + height));
            }
            y += height;
            graphics.horizontalLine(x, x + width - 1, y - 1, gridColor());
            y += 2;
        }
        list.end(graphics, y);
    }

    @Override
    boolean click(double mouseX, double mouseY) {
        if (!list.contains(mouseX, mouseY)) {
            return false;
        }
        for (Drawn letter : drawn) {
            if (mouseY >= letter.y0() && mouseY < letter.y1()) {
                screen.open(letter.place().app(), letter.place().tab());
                return true;
            }
        }
        return false;
    }

    /** The app that answers or acts on a notice, or null for one that only tells. */
    static Place answeredIn(String key) {
        if (key.startsWith("voyage_camped") || key.startsWith("crop_") || key.equals("scandal_found") || key.equals("strike_started")
                || key.startsWith("dig_survey_") || key.startsWith("venture_traction_")) {
            return new Place(TerminalScreen.App.FIRM, FirmApp.DECISIONS);
        }
        if (key.equals("company_raise_asked") || key.equals("poach_tempted") || key.equals("company_staff_leaving")) {
            return new Place(TerminalScreen.App.FIRM, FirmApp.STAFF);
        }
        if (key.startsWith("margin_")) {
            return new Place(TerminalScreen.App.BANK, BankApp.HOLDINGS);
        }
        if (key.equals("card_used")) {
            return new Place(TerminalScreen.App.BANK, BankApp.CARD);
        }
        if (key.startsWith("dividends_") || key.equals("company_dividend") || key.equals("taken_private_paid")
                || key.startsWith("delisted_") || key.startsWith("bankrupt_")) {
            return new Place(TerminalScreen.App.BANK, BankApp.ACCOUNT);
        }
        if (key.startsWith("price_alert_") || key.endsWith("_filled") || key.startsWith("order_")
                || key.startsWith("shareholder_") || key.equals("dividend_cut_notice") || key.equals("loan_bid_cancelled")) {
            return new Place(TerminalScreen.App.MARKET);
        }
        if (key.startsWith("tax_") || key.equals("loan_charged") || key.equals("loan_default")) {
            return new Place(TerminalScreen.App.MINISTRY);
        }
        if (key.equals("luxury_lapsed") || key.equals("luxury_receipt") || key.startsWith("claim_")) {
            return new Place(TerminalScreen.App.SHOP);
        }
        if (key.equals("company_missed_payday") || key.equals("company_receivership") || key.equals("company_owner_away")
                || key.equals("loan_repaid")) {
            return new Place(TerminalScreen.App.FIRM, FirmApp.OVERVIEW);
        }
        return null;
    }
}
