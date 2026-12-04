package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The Bank app's Holdings tab: a table of every position, with net worth and profit under it. Each holding's row has a Print key,
 * which prints a share certificate of it on a sheet of paper: decoration, and the server checks everything again. Clicking a row's
 * stock opens it in the Market. What's borrowed is one line here, and the whole of it on the Borrowing tab.
 */
final class HoldingsView extends TerminalApp {
    /** As tall as a Print key that holds its label with room for the hover outline. */
    private static final int ROW_HEIGHT = 14;
    /** The row's text, centred on its Print key. */
    private static final int TEXT_DROP = 1;
    /** Room for the footer's lines: stocks, on paper, and the margin while borrowing. */
    private static final int SUMMARY_HEIGHT = 3 * LINE;
    /** One Print key for each row the list can have, moved onto its row and hidden when it's scrolled out or a short. */
    private static final int MAX_PRINT_KEYS = 32;
    private final Consumer<String> open;
    private Scroller rows;
    private final List<AbstractWidget> printKeys = new ArrayList<>();
    private int printWidth;
    private int rowsTop;
    private boolean shown;

    /** {@code open} shows a stock in the Market, for a click on its row. */
    HoldingsView(TerminalScreen screen, Consumer<String> open) {
        super(screen);
        this.open = open;
    }

    private int summaryTop() {
        return top() + pageBottom() - SUMMARY_HEIGHT;
    }

    @Override
    void init(int x, int y) {
        rowsTop = y + 14;
        rows = new Scroller(x, rowsTop, pageWidth(), summaryTop() - 6 - rowsTop, () -> placePrintKeys(shown));
        printKeys.clear();
        Component print = Component.translatable("emeraldstreet.portfolio.print");
        printWidth = fit(24, print);
        for (int i = 0; i < MAX_PRINT_KEYS; i++) {
            int row = i;
            printKeys.add(add(button(print, b -> print(row)).bounds(x + rows.inner() - printWidth, rowsTop, printWidth, ROW_HEIGHT - 1)
                    .help(help("certificate")).build()));
        }
        placePrintKeys(false);
    }

    private void print(int row) {
        List<TerminalUpdate.Quote> positions = positions();
        if (row < positions.size() && positions.get(row).owned() > 0) {
            send(new TerminalAction.PrintCertificate(positions.get(row).ticker()));
        }
    }

    /** Each key onto its row as the list is scrolled, shown only for a holding whose whole row is in view. */
    private void placePrintKeys(boolean shown) {
        List<TerminalUpdate.Quote> positions = state() == null ? List.of() : positions();
        for (int i = 0; i < printKeys.size(); i++) {
            AbstractWidget key = printKeys.get(i);
            int rowY = rows.top() + i * ROW_HEIGHT;
            key.setY(rowY - 1);
            key.visible = shown && i < positions.size() && positions.get(i).owned() > 0
                    && rowY >= rowsTop && rowY + ROW_HEIGHT - 2 <= rows.bottom();
        }
    }

    @Override
    void refresh(boolean shown) {
        this.shown = shown;
        rows.refresh(shown);
        placePrintKeys(shown);
    }

    @Override
    void scroll(int rows) {
        if (this.rows != null) {
            this.rows.scroll(rows);
        }
    }

    /** A click on a row's stock, left of its Print key, opens it in the Market. */
    @Override
    boolean click(double mouseX, double mouseY) {
        if (!rows.contains(mouseX, mouseY) || mouseX >= rows.x() + rows.inner() - printWidth) {
            return false;
        }
        int row = (int) Math.floor((mouseY - rows.top()) / ROW_HEIGHT);
        List<TerminalUpdate.Quote> positions = positions();
        if (row < 0 || row >= positions.size()) {
            return false;
        }
        open.accept(positions.get(row).ticker());
        return true;
    }

    /** The columns: stock, shares, average cost, value and profit, and on the large panel the day's change. */
    private Table table(int x) {
        int width = rows.inner() - printWidth - 2;
        return large()
                ? new Table(x, width, Cell.left(44), Cell.right(38), Cell.right(0), Cell.right(0), Cell.right(46), Cell.right(0))
                : new Table(x, width, Cell.left(34), Cell.right(36), Cell.right(44), Cell.right(48), Cell.right(0));
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        int x = left + PADDING;
        int y = rowsTop - 14 + 2;
        Table table = table(x);
        String[] headers = large() ? new String[]{"ticker", "shares", "average", "value", "day", "profit"}
                : new String[]{"ticker", "shares", "average", "value", "profit"};
        for (int i = 0; i < headers.length; i++) {
            table.cell(graphics, font(), i, y, Component.translatable("emeraldstreet.portfolio." + headers[i]), mutedColor());
        }
        graphics.horizontalLine(x, left + panelWidth() - PADDING - 1, y + 10, gridColor());

        List<TerminalUpdate.Quote> positions = positions();
        rows.begin(graphics);
        int rowY = rows.top();
        int clickWidth = rows.inner() - printWidth - 2;
        for (TerminalUpdate.Quote quote : positions) {
            boolean hot = rows.contains(mouseX, mouseY) && mouseX < x + clickWidth && mouseY >= rowY && mouseY < rowY + ROW_HEIGHT;
            if (hot) {
                blit(graphics, "row_hover", x - 2, rowY - 1, clickWidth + 4, ROW_HEIGHT);
            }
            long value = quote.owned() * quote.mid();
            long profit = value - quote.cost();
            int column = 0;
            table.cell(graphics, font(), column++, rowY + TEXT_DROP, quote.ticker(), textColor());
            table.cell(graphics, font(), column++, rowY + TEXT_DROP, Long.toString(quote.owned()), textColor());
            table.cell(graphics, font(), column++, rowY + TEXT_DROP, Money.format(quote.cost() / quote.owned()), textColor());
            table.cell(graphics, font(), column++, rowY + TEXT_DROP, Money.format(value), textColor());
            if (large()) {
                double change = dayChange(quote);
                table.cell(graphics, font(), column++, rowY + TEXT_DROP, percent(change), hot ? textColor() : changeColor(change));
            }
            table.cell(graphics, font(), column, rowY + TEXT_DROP, signedArrow(profit), hot ? textColor() : changeColor(profit));
            rowY += ROW_HEIGHT;
        }
        if (positions.isEmpty()) {
            new Column(graphics, font(), x, rowY, rows.inner()).text(Component.translatable("emeraldstreet.portfolio.empty"), mutedColor());
            rowY += LINE;
        }
        rows.end(graphics, rowY);

        long holdings = holdings();
        long totalCost = state().quotes().stream().mapToLong(TerminalUpdate.Quote::cost).sum();
        long unrealized = holdings - totalCost;
        int summaryY = summaryTop();
        graphics.horizontalLine(x, left + panelWidth() - PADDING - 1, summaryY - 4, gridColor());
        // Only the stocks: what they're worth and what they'd make if sold now, a line each, and the margin under them while borrowing.
        Column column = new Column(graphics, font(), x, summaryY, pageWidth())
                .line(Component.translatable("emeraldstreet.holdings.stocks", Money.format(holdings)), textColor())
                .line(Component.translatable("emeraldstreet.holdings.on_paper",
                        Component.literal(signedArrow(unrealized)).withColor(changeColor(unrealized))), textColor());
        if (state().borrowed() > 0) {
            int level = BankApp.marginLevel(state());
            column.line(Component.translatable("emeraldstreet.holdings.margin", level, BankApp.MARGIN_CALL_PERCENT),
                            level < BankApp.MARGIN_WARNING_PERCENT ? downColor() : mutedColor())
                    .help(Component.translatable("emeraldstreet.help.holdings_margin"));
        }
    }
}
