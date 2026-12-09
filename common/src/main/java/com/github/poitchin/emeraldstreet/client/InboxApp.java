package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.network.NewsText;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The Inbox: the last notices the player was sent, newest first, with their day, in full. A line that some app answers opens it when
 * clicked. Looking at it reads every letter and clears the count on its icon, but those that were new stay bright, the rest greyed, until
 * the player leaves it. What still waits for an answer is other icons' badges, read from the state, which looking doesn't clear.
 */
final class InboxApp extends TerminalApp {
    private Scroller list;
    /** Where each letter on screen was drawn, for clicks. */
    private final List<Drawn> drawn = new ArrayList<>();

    /** The letters that were new when this visit to the page began, or came during it. */
    private final Set<Seen> fresh = new HashSet<>();

    private record Drawn(Place place, int y0, int y1) {
    }

    /** A letter as it's told apart, whether or not it's been read. */
    private record Seen(String key, List<String> args, long day) {
        static Seen of(TerminalUpdate.Letter letter) {
            return new Seen(letter.key(), letter.args(), letter.day());
        }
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
        // With every update too, so that what comes while the page is open isn't counted as missed. The server's answer has no badge.
        if (shown) {
            letters().stream().filter(TerminalUpdate.Letter::fresh).map(Seen::of).forEach(fresh::add);
        }
        if (shown && state().desk().badge(TerminalScreen.App.INBOX.icon) > 0) {
            send(new TerminalAction.ReadInbox());
        }
    }

    @Override
    void scroll(int rows) {
        list.scroll(rows);
    }

    @Override
    void viewChanged() {
        if (!shown()) {
            list.reset();
            fresh.clear();
        } else {
            // Every notice waiting its turn at the foot of the screen is on this page.
            NoticeStrip.INSTANCE.clear();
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
        // A pixel down, so that the mark on an urgent first letter isn't clipped.
        int y = list.top() + 1;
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
            boolean isNew = isNew(letter);
            Component day = letter.day() < 0 ? Component.translatable("emeraldstreet.inbox.earlier")
                    : dayHeading(letter.day(), dayOf(hour()));
            if (isNew) {
                // Said in words as well as drawn brighter.
                day = Component.translatable("emeraldstreet.inbox.new", day);
            }
            int dayX = x;
            if (letter.urgent()) {
                urgent(graphics, x, y + 1);
                dayX += URGENT_WIDTH;
                // Said as well as drawn.
                speak(Component.translatable("emeraldstreet.narration.urgent_mark"));
            }
            int dayWidth = width - 2 - (dayX - x);
            // Read letters are greyed, new ones bright; an urgent new one keeps its colour.
            int dayColor = hot ? textColor() : !isNew ? mutedColor() : letter.urgent() ? costColor() : textColor();
            if (app != null) {
                Component open = Component.translatable("emeraldstreet.inbox.open", Component.translatable("emeraldstreet.terminal." + app.label));
                Table header = new Table(dayX, dayWidth, Cell.left(0), Cell.right(Math.min(width / 2, font().width(open))));
                header.cell(graphics, font(), 0, y + 1, day, dayColor);
                header.cell(graphics, font(), 1, y + 1, open, hot ? textColor() : mutedColor());
            } else {
                ThemedButton.slide(graphics, font(), day, dayX, y + 1, dayWidth, dayColor);
                speak(day);
            }
            int lineY = y + 11;
            for (FormattedCharSequence line : lines) {
                graphics.text(font(), line, x, lineY, hot || isNew ? textColor() : mutedColor(), theme().shadow());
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

    /** Whether a letter is new on this visit: unread, or read by opening the page this time. */
    boolean isNew(TerminalUpdate.Letter letter) {
        return letter.fresh() || fresh.contains(Seen.of(letter));
    }

    /** How many letters show as new. */
    int newCount() {
        return (int) letters().stream().filter(this::isNew).count();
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
