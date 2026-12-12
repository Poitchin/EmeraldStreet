package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Ledger;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.network.NewsText;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The News app: headlines and company reports as one kind of feed, grouped by day and scrolled, each line tagged with its company's
 * ticker and opening that company on the Market app when clicked; and the exchange's weekly statement, a summary with the full table
 * behind a key.
 */
final class NewsApp extends TerminalApp {
    private static final int NEWS_HEADLINES = 0;
    private static final int NEWS_REPORTS = 1;
    private static final int NEWS_STATEMENT = 2;
    private static final int STATEMENT_ROW_HEIGHT = 9;
    private Tabs tabs;
    private Button detailsButton;
    private Scroller headlines;
    private Scroller reports;
    private Scroller statementScroller;
    private int newsPage = NEWS_HEADLINES;
    /** Whether the Statement shows its full table, not its summary. */
    private boolean details;
    /** Where each line of the feed on screen was drawn, for clicks. */
    private final List<Drawn> drawn = new ArrayList<>();

    private record Drawn(String ticker, int y0, int y1) {
    }

    /**
     * One line of a feed: its company, its text and colour, and how long ago it came.
     *
     * @param opening for a story's ending, the headline that opened it, shown above it so the ending reads as its reply, or null
     */
    private record Item(String ticker, Component text, int color, long hoursAgo, Component opening) {
        Item(String ticker, Component text, int color, long hoursAgo) {
            this(ticker, text, color, hoursAgo, null);
        }
    }

    NewsApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        tabs = new Tabs(x, y, pageWidth(), this::setNewsPage,
                Component.translatable("emeraldstreet.terminal.headlines"),
                Component.translatable("emeraldstreet.terminal.reports"),
                Component.translatable("emeraldstreet.terminal.statement"));
        tabs.select(newsPage);
        int listTop = tabs.bottom();
        int bottom = top() + pageBottom();
        headlines = new Scroller(x, listTop, pageWidth(), bottom - listTop);
        reports = new Scroller(x, listTop, pageWidth(), bottom - listTop);
        statementScroller = new Scroller(x, listTop, pageWidth(), aboveBar() - listTop);
        Component detailsLabel = Component.translatable("emeraldstreet.statement.details");
        Component summaryLabel = Component.translatable("emeraldstreet.statement.summary");
        detailsButton = add(button(detailsLabel, b -> {
            details = !details;
            statementScroller.reset();
            refreshWidgets();
            narratePage();
        }).bounds(x, barY(), fit(56, detailsLabel, summaryLabel), BAR_HEIGHT).build());
        // A page's own action goes at the right of its action bar.
        rowFromRight(left() + panelWidth() - PADDING, barY(), BAR_HEIGHT, detailsButton);
    }

    @Override
    void refresh(boolean shown) {
        boolean hasStatement = newsPage == NEWS_STATEMENT && statement() != null && statement().week() > 0;
        tabs.refresh(shown);
        headlines.refresh(shown && newsPage == NEWS_HEADLINES);
        reports.refresh(shown && newsPage == NEWS_REPORTS);
        detailsButton.visible = shown && hasStatement;
        detailsButton.setMessage(Component.translatable(details ? "emeraldstreet.statement.summary" : "emeraldstreet.statement.details"));
        statementScroller.setHeight(hasStatement ? aboveBar() - tabs.bottom() : top() + pageBottom() - tabs.bottom());
        statementScroller.refresh(shown && newsPage == NEWS_STATEMENT);
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        drawn.clear();
        tabs.draw(graphics);
        switch (newsPage) {
            case NEWS_REPORTS -> extractReports(graphics, left, top, mouseX, mouseY);
            case NEWS_STATEMENT -> extractStatement(graphics, left, top);
            default -> extractHeadlines(graphics, mouseX, mouseY);
        }
    }

    /** The statement is a packet of its own, asked for only while it's on screen. */
    @Override
    void ask() {
        if (newsPage == NEWS_STATEMENT) {
            send(new TerminalAction.AskStatement());
        }
    }

    @Override
    boolean escape() {
        if (newsPage == NEWS_STATEMENT && details) {
            details = false;
            statementScroller.reset();
            refreshWidgets();
            narratePage();
            return true;
        }
        return false;
    }

    @Override
    void viewChanged() {
        if (!shown()) {
            headlines.reset();
            reports.reset();
            statementScroller.reset();
            details = false;
        }
    }

    @Override
    void scroll(int rows) {
        if (newsPage == NEWS_HEADLINES) {
            headlines.scroll(rows);
        } else if (newsPage == NEWS_REPORTS) {
            reports.scroll(rows);
        } else if (newsPage == NEWS_STATEMENT) {
            statementScroller.scroll(rows);
        }
    }

    @Override
    boolean click(double mouseX, double mouseY) {
        Scroller list = newsPage == NEWS_HEADLINES ? headlines : newsPage == NEWS_REPORTS ? reports : null;
        if (list == null || !list.contains(mouseX, mouseY)) {
            return false;
        }
        for (Drawn line : drawn) {
            if (mouseY >= line.y0() && mouseY < line.y1()) {
                screen.showCompany(line.ticker());
                return true;
            }
        }
        return false;
    }

    private void setNewsPage(int page) {
        newsPage = page;
        statementScroller.reset();
        if (page == NEWS_STATEMENT) {
            send(new TerminalAction.AskStatement());
        }
        refreshWidgets();
    }

    private void extractHeadlines(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        List<Item> items = headlineItems(state().news());
        extractFeed(graphics, headlines, items, Component.translatable("emeraldstreet.terminal.no_news"), mouseX, mouseY);
    }

    /**
     * The headlines as feed lines, newest first. A story's ending comes with its opening above it, at the ending's time, so a verdict is
     * read with the question it answers; that opening isn't shown again lower down. An opening still waiting for its ending is marked
     * as developing by {@link TerminalStyle#markedHeadline}.
     */
    private static List<Item> headlineItems(List<TerminalUpdate.Headline> news) {
        List<Item> items = new ArrayList<>();
        boolean[] shown = new boolean[news.size()];
        for (int i = 0; i < news.size(); i++) {
            if (shown[i]) {
                continue;
            }
            TerminalUpdate.Headline item = news.get(i);
            Component opening = null;
            if (item.endsStory()) {
                for (int j = i + 1; j < news.size(); j++) {
                    TerminalUpdate.Headline older = news.get(j);
                    if (older.id().equals(item.story())) {
                        shown[j] = true;
                        opening = markedHeadline(older);
                        break;
                    }
                }
            }
            Component text = opening == null ? markedHeadline(item)
                    : Component.translatable("emeraldstreet.news.reply", markedHeadline(item));
            items.add(new Item(item.ticker(), text, newsColor(item), item.hoursAgo(), opening));
        }
        return items;
    }

    private void extractReports(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        state().quotes().stream().filter(quote -> !quote.listed().exists()).min(Comparator.comparingLong(TerminalUpdate.Quote::hoursToReport))
                .ifPresent(next -> extractHeading(graphics, left, top, Component.translatable("emeraldstreet.terminal.report_next",
                        companyName(next.ticker()), reportTime(next.hoursToReport())), mutedColor()));
        List<Item> items = state().reports().stream().map(report -> new Item(report.ticker(),
                Component.literal(arrow(report.result())).append(NewsText.report(report.result(), report.line(), companyName(report.ticker()))),
                changeColor(report.result()), report.hoursAgo())).toList();
        extractFeed(graphics, reports, items, Component.translatable("emeraldstreet.terminal.no_reports"), mouseX, mouseY);
    }

    /**
     * A feed, newest first, under a heading for each day. Each line has its company's ticker as a tag, its text wrapped to its real height
     * and how long ago it came in words. A line about a listed company lights up under the mouse, and a click opens it on the Market.
     */
    private void extractFeed(GuiGraphicsExtractor graphics, Scroller list, List<Item> items, Component empty, int mouseX, int mouseY) {
        int x = list.x();
        int width = list.inner();
        if (items.isEmpty()) {
            list.begin(graphics);
            new Column(graphics, font(), x, list.top(), width).text(empty, mutedColor());
            list.end(graphics, list.top());
            return;
        }
        Component market = Component.translatable("emeraldstreet.news.tag_market");
        int tagWidth = font().width(market);
        for (Item item : items) {
            tagWidth = Math.max(tagWidth, font().width(item.ticker()));
        }
        tagWidth = Math.min(tagWidth, 40) + 6;
        long today = dayOf(hour());
        long shownDay = Long.MIN_VALUE;
        list.begin(graphics);
        int y = list.top();
        for (Item item : items) {
            long day = dayOf(hour() - item.hoursAgo());
            if (day != shownDay) {
                if (shownDay != Long.MIN_VALUE) {
                    y += 3;
                }
                Component heading = dayHeading(day, today);
                text(graphics, font(), heading, x, y + 1, width, textColor());
                speak(heading);
                graphics.horizontalLine(x, x + width - 1, y + 10, gridColor());
                y += 13;
                shownDay = day;
            }
            // The heading names an earlier day, so only today's lines say how long ago they came.
            Component text = day != today ? item.text() : Component.empty().append(item.text())
                    .append(Component.literal("  ").append(when(item.hoursAgo())).withColor(mutedColor()));
            List<FormattedCharSequence> above = item.opening() == null ? List.of() : font().split(item.opening(), width - tagWidth);
            List<FormattedCharSequence> lines = font().split(text, width - tagWidth);
            int height = (above.size() + lines.size()) * LINE + 2;
            boolean listed = !item.ticker().isEmpty() && state().quotes().stream().anyMatch(quote -> quote.ticker().equals(item.ticker()));
            boolean hot = listed && list.contains(mouseX, mouseY) && mouseY >= y && mouseY < y + height;
            if (hot) {
                blit(graphics, "row_hover", x - 2, y - 1, width + 4, height);
            }
            Component tag = item.ticker().isEmpty() ? market : Component.literal(item.ticker());
            // A lit line is drawn in the plain text colour, which reads on the light: its arrow still gives the direction.
            ThemedButton.slide(graphics, font(), tag, x, y + 1, Math.max(1, tagWidth - 4), hot ? textColor() : mutedColor());
            int lineY = y + 1;
            int bodyWidth = Math.max(1, width - tagWidth);
            for (FormattedCharSequence line : above) {
                line(graphics, font(), line, x + tagWidth, lineY, bodyWidth, hot ? textColor() : mutedColor());
                lineY += LINE;
            }
            for (FormattedCharSequence line : lines) {
                line(graphics, font(), line, x + tagWidth, lineY, bodyWidth, hot ? textColor() : item.color());
                lineY += LINE;
            }
            speak(tag);
            if (item.opening() != null) {
                speak(item.opening());
            }
            speak(text);
            if (listed) {
                drawn.add(new Drawn(item.ticker(), y, y + height));
            }
            y += height + 1;
        }
        list.end(graphics, y);
    }

    /**
     * The exchange's accounts as of the last dividend day. It opens on what a player wants to know: what the minister makes of it, how
     * many emeralds the exchange has promised that it doesn't have, and what trading has created for players. The full table is behind a
     * key.
     */
    private void extractStatement(GuiGraphicsExtractor graphics, int left, int top) {
        int sx = statementScroller.x();
        int width = statementScroller.inner();
        if (statement() == null || statement().week() == 0) {
            statementScroller.begin(graphics);
            Column col = new Column(graphics, font(), sx, statementScroller.top(), width)
                    .text(Component.translatable("emeraldstreet.statement.none"), mutedColor());
            statementScroller.end(graphics, col.y() + 2);
            return;
        }
        Ledger.Statement figures = statement().statement();
        extractHeading(graphics, left, top, Component.translatable("emeraldstreet.statement.week", figures.week()), mutedColor());
        statementScroller.begin(graphics);
        int startY = statementScroller.top() + 2;
        if (details) {
            int endY = extractStatementTable(graphics, figures, sx, startY, width);
            statementScroller.end(graphics, endY + 2);
            return;
        }
        Column column = new Column(graphics, font(), sx, startY, width)
                .line(Component.translatable("emeraldstreet.statement.minister"), mutedColor())
                .text(NewsText.of(figures.minister()), textColor())
                .gap(6);
        if (figures.valued()) {
            column.text(Component.translatable("emeraldstreet.statement.conjured", Money.format(figures.conjured()), signedArrow(figures.conjuredChange())),
                    figures.conjured() > 0 ? downColor() : upColor()).help(Glossary.CONJURED.help());
        } else {
            column.text(Component.translatable("emeraldstreet.statement.unvalued"), mutedColor());
        }
        column.gap(2).text(Component.translatable("emeraldstreet.statement.net_created_line", signedArrow(figures.netCreated())), costColor())
                .help(Glossary.NET_CREATED.help());
        statementScroller.end(graphics, column.y() + 2);
    }

    /** Every line of the statement, in two tables side by side. */
    private int extractStatementTable(GuiGraphicsExtractor graphics, Ledger.Statement figures, int x, int y, int width) {
        int columnGap = large() ? 12 : 8;
        int columnWidth = (width - columnGap) / 2;
        int valueWidth = large() ? 60 : 46;
        Table leftTable = new Table(x, columnWidth, Cell.left(0), Cell.right(valueWidth));
        Table rightTable = new Table(x + columnWidth + columnGap, columnWidth, Cell.left(0), Cell.right(valueWidth));
        int leftY = y;
        leftY = statementRow(graphics, leftTable, leftY, "deposited", figures.line(Ledger.Line.DEPOSITED), textColor());
        leftY = statementRow(graphics, leftTable, leftY, "withdrawn", -figures.line(Ledger.Line.WITHDRAWN), textColor());
        if (figures.line(Ledger.Line.EARLIER_DEPOSITS) != 0) {
            leftY = statementRow(graphics, leftTable, leftY, "earlier_deposits", figures.line(Ledger.Line.EARLIER_DEPOSITS), mutedColor());
        }
        leftY = statementRow(graphics, leftTable, leftY, "vault", figures.vault(), figures.vault() < 0 ? downColor() : costColor());
        leftY = statementRow(graphics, leftTable, leftY, "trades_won", figures.line(Ledger.Line.TRADES_WON), textColor());
        leftY = statementRow(graphics, leftTable, leftY, "dividends_paid", figures.line(Ledger.Line.DIVIDENDS_PAID), textColor());
        leftY = statementRow(graphics, leftTable, leftY, "delisting", figures.line(Ledger.Line.DELISTING_GAINS) - figures.line(Ledger.Line.DELISTING_LOSSES)
                + figures.line(Ledger.Line.BANKRUPTCY_GAINS) - figures.line(Ledger.Line.BANKRUPTCY_LOSSES)
                + figures.line(Ledger.Line.SPLIT_GAINS) - figures.line(Ledger.Line.SPLIT_LOSSES), textColor());
        leftY = statementRow(graphics, leftTable, leftY, "companies", figures.companyNet(), textColor());
        if (figures.governmentNet() != 0) {
            leftY = statementRow(graphics, leftTable, leftY, "government", figures.governmentNet(), textColor());
        }
        if (figures.line(Ledger.Line.EARLIER_PROFIT) != 0) {
            leftY = statementRow(graphics, leftTable, leftY, "earlier_profit", figures.line(Ledger.Line.EARLIER_PROFIT), mutedColor());
        }

        int rightY = y;
        rightY = statementRow(graphics, rightTable, rightY, "trades_lost", -figures.line(Ledger.Line.TRADES_LOST), textColor());
        rightY = statementRow(graphics, rightTable, rightY, "fees", figures.line(Ledger.Line.FEES), mutedColor());
        rightY = statementRow(graphics, rightTable, rightY, "interest", -figures.line(Ledger.Line.INTEREST), textColor());
        rightY = statementRow(graphics, rightTable, rightY, "dividends_owed", -figures.line(Ledger.Line.DIVIDENDS_OWED), textColor());
        rightY = statementRow(graphics, rightTable, rightY, "net_created", figures.netCreated(), costColor(), Glossary.NET_CREATED.help());
        rightY = statementRow(graphics, rightTable, rightY, "cash", figures.cash(), textColor());
        if (figures.valued()) {
            rightY = statementRow(graphics, rightTable, rightY, "positions", figures.positions(), textColor());
            rightY = statementRow(graphics, rightTable, rightY, "debts", figures.debts(), textColor());
            rightY = statementRow(graphics, rightTable, rightY, "promises", figures.promises(), costColor(), Glossary.PROMISES.help());
        }
        return Math.max(leftY, rightY);
    }

    private int statementRow(GuiGraphicsExtractor graphics, Table table, int y, String label, long cents, int color) {
        return statementRow(graphics, table, y, label, cents, color, null);
    }

    private int statementRow(GuiGraphicsExtractor graphics, Table table, int y, String label, long cents, int color,
                             @org.jspecify.annotations.Nullable Component help) {
        Component name = Component.translatable("emeraldstreet.statement." + label);
        table.cell(graphics, font(), 0, y, name, color == textColor() ? mutedColor() : color);
        table.cell(graphics, font(), 1, y, Money.format(cents), color);
        if (help != null) {
            jargon(graphics, font(), table.left(0), y, Math.min(font().width(name), table.left(1) - table.left(0)), LINE, help);
        }
        return y + STATEMENT_ROW_HEIGHT;
    }
}
