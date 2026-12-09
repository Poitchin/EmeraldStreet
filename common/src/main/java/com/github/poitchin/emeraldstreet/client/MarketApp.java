package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Company;
import com.github.poitchin.emeraldstreet.market.Market;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.Pricing;
import com.github.poitchin.emeraldstreet.market.PendingOrder;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The Market app: a table of every stock at the left and the selected stock's page at the right, its Chart, About page and Orders as
 * tabs across the top, with the keys that trade it on the action bar along the foot. The table and chart take the room the panel gives them, and the large panel
 * adds a sparkline to each row. Over the table, a search box, the order it's sorted in and whether it shows every stock or only those held
 * ({@link MarketView}); a player's company has a little player after its ticker.
 */
final class MarketApp extends TerminalApp {
    private static final int ROW_HEIGHT = 12;
    /** The row over the list: the search box, the sort key and the filter key. */
    private static final int HEAD_HEIGHT = KEY_HEIGHT + 2;
    /** After a player company's ticker in the list: a player's head and shoulders, a 7-pixel sprite that sits on the text's baseline. */
    private static final String PLAYER_MARK = "icon/player_small";
    private static final int PLAYER_MARK_SIZE = 7;
    /** A starred stock's mark, after its ticker, and the key under the list that stars or unstars the selected one. */
    private static final String STAR_ON = "icon/star_on";
    private static final String STAR_OFF = "icon/star_off";
    private static final int STAR_KEY = 14;
    /** What sits under the list: the company's name and what the player owns, then the action bar. */
    private static final int BELOW_LIST = 2 * LINE + 5 + BAR_HEIGHT;
    /** Up to 8 open orders plus 8 price alerts, scrolled when more than fit. */
    private static final int MAX_ORDER_ROWS = 16;
    /** An open order's line, as tall as its cancel key and a pixel's gap. */
    private static final int ORDER_ROW_HEIGHT = 14;
    /** The cancel key beside each open order. */
    private static final int CANCEL_WIDTH = 14;
    private static final int CANCEL_HEIGHT = 13;
    private static final int SPARK_DAYS = 10;
    /** How close the mouse has to be to a headline's mark on the chart to read it. */
    private static final int MARK_REACH = 2;
    private static final long[] ORDER_SIZES = {1, 8, 32, 64, 256};
    private static final int CHART = 0;
    private static final int ABOUT = 1;
    private static final int ORDERS = 2;
    private Tabs tabs;
    /** The selected stock, as its place in the update's quotes, whether or not the list is showing it. */
    private int selected;
    /** The quotes the list shows, as places in the update's quotes, in the order shown. */
    private List<Integer> view = List.of();
    private MarketView.Sort sort = MarketView.Sort.of(ClientPrefs.get(ClientPrefs.MARKET_SORT, MarketView.Sort.ids()));
    private MarketView.Filter filter = MarketView.Filter.of(ClientPrefs.get(ClientPrefs.MARKET_FILTER, MarketView.Filter.ids()));
    private EditBox searchBox;
    private Button sortButton;
    private Button filterButton;
    private int listOffset;
    private int listRows;
    private int sizeIndex;
    private boolean showDays;

    /** Whether Buy may borrow. It's off every time the screen opens, so that nobody takes out a loan by accident. */
    private boolean useMargin;
    private final List<Button> companyButtons = new ArrayList<>();
    private final List<AbstractWidget> marketWidgets = new ArrayList<>();
    private Button listUpButton;
    private Button listDownButton;
    /** The chart's range, both shown, the one in use pressed in. */
    private Button hoursButton;
    private Button daysButton;
    private static final int RANGE_HEIGHT = 12;
    private Button sizeButton;
    private Button buyButton;
    private Button sellButton;
    private Button shortButton;
    private Button marginButton;
    private final List<AbstractWidget> orderWidgets = new ArrayList<>();
    private final List<Button> cancelButtons = new ArrayList<>();
    private Button orderSizeButton;
    private Button limitBuyButton;
    private Button limitSellButton;
    private Button stopButton;
    private Button alertButton;
    private EditBox priceBox;
    /** Star and unstar the selected stock: one of the two shows, at the end of its name's line. */
    private Button starButton;
    private Button unstarButton;
    private Scroller aboutScroller;
    private Scroller ordersScroller;
    private Scroller bookScroller;
    private boolean shown;

    MarketApp(TerminalScreen screen) {
        super(screen);
    }

    /** The list's width, without its scroll bar. */
    private static int listWidth() {
        return large() ? 178 : 124;
    }

    @Override
    int chartX() {
        return left() + PADDING + listWidth() + SCROLL_BAR + 6;
    }

    @Override
    int chartWidth() {
        return left() + panelWidth() - PADDING - chartX();
    }

    /** The chart's bottom, above the estimate and the action bar. */
    private int chartBottom() {
        return barY() - LINE - 4;
    }

    private int pageTab() {
        return tabs.selected();
    }

    @Override
    void init(int x, int y) {
        companyButtons.clear();
        marketWidgets.clear();
        orderWidgets.clear();
        cancelButtons.clear();
        listRows = (pageBottom() - CONTENT_TOP - UNDER_TABS - HEAD_HEIGHT - BELOW_LIST) / ROW_HEIGHT;
        int listWidth = listWidth();
        int tabsY = y;
        y = underTabs(y);
        int headY = y;
        y += HEAD_HEIGHT;
        for (int i = 0; i < listRows; i++) {
            int row = i;
            Button button = add(button(Component.empty(), b -> {
                if (listOffset + row < view.size()) {
                    int next = view.get(listOffset + row);
                    if (next != selected) {
                        selected = next;
                        resetRightScrollers();
                        narratePage();
                    }
                }
                refreshWidgets();
            }).bounds(x, y + i * ROW_HEIGHT, listWidth, ROW_HEIGHT - 1).row(() -> listOffset + row < view.size() && view.get(listOffset + row) == selected)
                    .paint((graphics, b, color) -> paintRow(graphics, b, listOffset + row, color)).build());
            companyButtons.add(button);
            marketWidgets.add(button);
        }
        Button[] bar = scrollBar(x + listWidth, y, listRows * ROW_HEIGHT - 1, b -> scrollList(-1), b -> scrollList(1));
        listUpButton = bar[0];
        listDownButton = bar[1];
        initHead(x, headY, listWidth + SCROLL_BAR);
        // Star and unstar: a key with only its picture, at the right of the selected company's name, which is narrowed to leave it room.
        int starX = x + listWidth + SCROLL_BAR - STAR_KEY;
        starButton = add(button(Component.empty(), b -> star(true)).bounds(starX, detailsY() - 2, STAR_KEY, 12).icon(STAR_OFF)
                .help(Component.translatable("emeraldstreet.terminal.star")).build());
        unstarButton = add(button(Component.empty(), b -> star(false)).bounds(starX, detailsY() - 2, STAR_KEY, 12).icon(STAR_ON)
                .help(Component.translatable("emeraldstreet.terminal.unstar")).build());

        // The selected stock's pages, as tabs across the page.
        int showing = tabs == null ? CHART : tabs.selected();
        tabs = new Tabs(x, tabsY, pageWidth(), page -> {
            resetRightScrollers();
            refreshWidgets();
        }, Component.translatable("emeraldstreet.terminal.chart"),
                Component.translatable("emeraldstreet.terminal.range_about"), Component.translatable("emeraldstreet.terminal.orders_button", 0));
        tabs.select(showing);
        aboutScroller = new Scroller(chartX() + 2, tabs.bottom() + 2, chartWidth() - 4, chartBottom() - tabs.bottom() - 4);
        ordersScroller = new Scroller(chartX(), tabs.bottom() + LINE + 4, chartWidth(),
                Math.max(ORDER_ROW_HEIGHT, aboveBar() - (tabs.bottom() + LINE + 4)), () -> placeCancelKeys(shown));
        bookScroller = new Scroller(chartX(), bookMineTop(), chartWidth(),
                Math.max(ORDER_ROW_HEIGHT, aboveBar() - bookMineTop()), () -> placeCancelKeys(shown));
        // The chart's range: one toggle, centred across the chart's top. The compact panel has room only for the number of days, between
        // the highest price and the change, so there the words are its tooltip.
        Component hoursWords = Component.translatable("emeraldstreet.terminal.range_hours");
        Component daysWords = Component.translatable("emeraldstreet.terminal.range_days");
        Component hours = large() ? hoursWords : Component.translatable("emeraldstreet.terminal.range_hours_short");
        Component days = large() ? daysWords : Component.translatable("emeraldstreet.terminal.range_days_short");
        hoursButton = add(button(hours, b -> {
            showDays = false;
            refreshWidgets();
            narratePage();
        }).bounds(chartX(), y, font().width(hours) + 8, RANGE_HEIGHT).toggle(() -> !showDays).help(large() ? null : hoursWords).build());
        daysButton = add(button(days, b -> {
            showDays = true;
            refreshWidgets();
            narratePage();
        }).bounds(chartX(), y, font().width(days) + 8, RANGE_HEIGHT).toggle(() -> showDays).help(large() ? null : daysWords).build());

        // The action bar: the order's size and whether it may borrow at the left, and what to do with it at the right.
        Component[] sizes = new Component[ORDER_SIZES.length];
        for (int i = 0; i < sizes.length; i++) {
            sizes[i] = Component.translatable("emeraldstreet.terminal.size", ORDER_SIZES[i]);
        }
        Component[] margins = {Component.translatable("emeraldstreet.terminal.margin_off"), Component.translatable("emeraldstreet.terminal.margin_on")};
        int[] barWidths = spread(pageWidth(), KEY_GAP,
                fit(30, sizes),
                fit(40, margins),
                fit(36, Component.translatable("emeraldstreet.terminal.buy"), Component.translatable("emeraldstreet.terminal.cover")),
                fit(36, Component.translatable("emeraldstreet.terminal.sell"), Component.translatable("emeraldstreet.terminal.redeem")),
                fit(36, Component.translatable("emeraldstreet.terminal.short")));
        int rowY = barY();
        sizeButton = add(button(Component.empty(), b -> {
            sizeIndex = (sizeIndex + 1) % ORDER_SIZES.length;
            refreshWidgets();
        }).bounds(x, rowY, barWidths[0], BAR_HEIGHT).build());
        marginButton = add(button(Component.empty(), b -> {
            useMargin = !useMargin;
            refreshWidgets();
        }).bounds(x, rowY, barWidths[1], BAR_HEIGHT).build()); // its help, with the player's own figures, comes with each refresh
        buyButton = add(button(Component.empty(), b -> buy()).bounds(x, rowY, barWidths[2], BAR_HEIGHT).build());
        sellButton = add(button(Component.translatable("emeraldstreet.terminal.sell"),
                b -> {
                    TerminalUpdate.Quote q = selectedQuote();
                    if (q != null) {
                        send(new TerminalAction.Sell(q.ticker(), orderSize()));
                    }
                })
                .bounds(x, rowY, barWidths[3], BAR_HEIGHT).build());
        shortButton = add(button(Component.translatable("emeraldstreet.terminal.short"),
                b -> {
                    TerminalUpdate.Quote q = selectedQuote();
                    if (q != null) {
                        send(new TerminalAction.SellShort(q.ticker(), orderSize()));
                    }
                })
                .bounds(x, rowY, barWidths[4], BAR_HEIGHT).help(Glossary.SHORT.help()).build());
        marketWidgets.addAll(List.of(sizeButton, marginButton, buyButton, sellButton, shortButton));

        initOrderWidgets(tabs.bottom(), sizes);
    }

    @Override
    void refresh(boolean shown) {
        refreshStocks(shown);
    }

    /** The list, the selected stock's pages and the action bar. */
    private void refreshStocks(boolean shown) {
        this.shown = shown;
        updateView();
        boolean showOrders = pageTab() == ORDERS;
        for (AbstractWidget widget : marketWidgets) {
            widget.visible = shown && (!showOrders || companyButtons.contains(widget));
        }
        TerminalUpdate.Quote quote = selectedQuote();
        boolean listed = quote != null && quote.listed().exists();
        int bookItems = quote != null ? quote.listed().book().mine().size() + listedAlerts(quote.ticker()).size() : 0;
        tabs.label(ORDERS, listed
                ? Component.translatable("emeraldstreet.terminal.book_button", bookItems)
                : Component.translatable("emeraldstreet.terminal.orders_button", state().orders().size() + alerts().size()));
        tabs.refresh(shown);
        aboutScroller.refresh(shown && pageTab() == ABOUT);
        ordersScroller.refresh(shown && showOrders && !listed);
        bookScroller.refresh(shown && showOrders && listed);
        hoursButton.visible = shown && pageTab() == CHART;
        daysButton.visible = hoursButton.visible;
        hoursButton.active = showDays;
        daysButton.active = !showDays;
        // Centred in the room between the highest price at the chart's top left and its change at the top right, so that neither is
        // covered on the compact panel, which is the chart's middle when they're alike. The room is the narrower of the two ranges', so
        // switching range moves nothing.
        int rangeWidth = hoursButton.getWidth() + daysButton.getWidth() + 2 * TOGGLE_MARGIN;
        int roomLeft = chartX() + 3 + Math.max(font().width(Money.format(chartHigh(false))), font().width(Money.format(chartHigh(true))));
        int roomRight = chartX() + chartWidth() - 2
                - Math.max(font().width(percent(chartChange(false))), font().width(percent(chartChange(true))));
        hoursButton.setX((roomLeft + roomRight - rangeWidth) / 2 + TOGGLE_MARGIN);
        hoursButton.setY(tabs.bottom() + 2 + TOGGLE_MARGIN);
        daysButton.setX(hoursButton.getX() + hoursButton.getWidth());
        daysButton.setY(hoursButton.getY());
        for (int row = 0; row < companyButtons.size(); row++) {
            int index = listOffset + row;
            ThemedButton button = (ThemedButton) companyButtons.get(row);
            if (index < view.size()) {
                TerminalUpdate.Quote q = state().quotes().get(view.get(index));
                // The label is used for narration. The row draws it as a table.
                button.setMessage(Component.literal(q.ticker() + "  " + Money.format(q.mid()) + "  " + percent(dayChange(q))));
                button.setHelp(q.listed().exists() ? Component.translatable(isMine(q)
                        ? "emeraldstreet.terminal.player_company_yours" : "emeraldstreet.terminal.player_company", q.listed().prospectus().ownerName()) : null);
            } else {
                button.visible = false;
            }
        }
        boolean listScrolls = view.size() > listRows;
        listUpButton.visible = shown && listScrolls;
        listDownButton.visible = shown && listScrolls;
        listUpButton.active = listOffset > 0;
        listDownButton.active = listOffset < view.size() - listRows;
        boolean starred = quote != null && state().desk().watch().starred(quote.ticker());
        starButton.visible = shown && quote != null && !starred;
        unstarButton.visible = shown && quote != null && starred;
        searchBox.visible = shown;
        sortButton.visible = shown;
        filterButton.visible = shown;
        sortButton.setMessage(Component.translatable("emeraldstreet.terminal.sort." + sort.id));
        ((ThemedButton) sortButton).setHelp(Component.translatable("emeraldstreet.terminal.sort." + sort.id + ".help"));
        filterButton.setMessage(Component.translatable("emeraldstreet.terminal.filter." + filter.id));
        ((ThemedButton) filterButton).setHelp(Component.translatable("emeraldstreet.terminal.filter." + filter.id + ".help"));
        for (AbstractWidget widget : orderWidgets) {
            widget.visible = shown && showOrders;
        }
        if (listed && showOrders) {
            stopButton.visible = false;
        }
        placeCancelKeys(shown);
        rowFromLeft(left() + PADDING, barY(), BAR_HEIGHT, sizeButton, marginButton, orderSizeButton);
        priceBox.setX(orderSizeButton.getX() + orderSizeButton.getWidth() + KEY_GAP);
        rowFromRight(left() + panelWidth() - PADDING, barY(), BAR_HEIGHT, buyButton, sellButton, shortButton);
        if (listed) {
            rowFromRight(left() + panelWidth() - PADDING, barY(), BAR_HEIGHT, alertButton, limitBuyButton, limitSellButton);
        } else {
            rowFromRight(left() + panelWidth() - PADDING, barY(), BAR_HEIGHT, alertButton, limitBuyButton, limitSellButton, stopButton);
        }
        orderSizeButton.setMessage(Component.translatable("emeraldstreet.terminal.size", orderSize()));
        if (listed) {
            marginButton.active = false;
            marginButton.setMessage(Component.translatable("emeraldstreet.terminal.margin_off"));
            ((ThemedButton) marginButton).setHelp(Component.translatable("emeraldstreet.terminal.margin_listed_help"));
        } else {
            marginButton.active = true;
            marginButton.setMessage(Component.translatable(useMargin ? "emeraldstreet.terminal.margin_on" : "emeraldstreet.terminal.margin_off"));
            ((ThemedButton) marginButton).setHelp(trustHelp(Glossary.MARGIN));
        }
        sizeButton.setMessage(Component.translatable("emeraldstreet.terminal.size", orderSize()));
        if (quote == null) {
            stopButton.setMessage(Component.translatable("emeraldstreet.terminal.stop_sell"));
            buyButton.setMessage(Component.translatable("emeraldstreet.terminal.buy"));
            sellButton.setMessage(Component.translatable("emeraldstreet.terminal.sell"));
            ((ThemedButton) buyButton).setHelp(null);
            ((ThemedButton) sellButton).setHelp(null);
            ((ThemedButton) shortButton).setHelp(Glossary.SHORT.help());
            buyButton.active = false;
            sellButton.active = false;
            shortButton.active = false;
            limitBuyButton.active = false;
            limitSellButton.active = false;
            stopButton.active = false;
            alertButton.active = false;
            return;
        }
        limitBuyButton.setMessage(Component.translatable(listed ? "emeraldstreet.terminal.book_limit_bid" : "emeraldstreet.terminal.limit_buy"));
        limitSellButton.setMessage(Component.translatable(listed ? "emeraldstreet.terminal.book_limit_ask" : "emeraldstreet.terminal.limit_sell"));
        alertButton.active = true;
        stopButton.active = !listed;
        stopButton.setMessage(Component.translatable(quote.owned() < 0 ? "emeraldstreet.terminal.stop_cover" : "emeraldstreet.terminal.stop_sell"));
        buyButton.setMessage(Component.translatable(quote.owned() < 0 ? "emeraldstreet.terminal.cover" : "emeraldstreet.terminal.buy"));
        boolean marketOpen = state().marketOpen();
        shortButton.active = marketOpen && quote.owned() <= 0 && !listed;
        ((ThemedButton) shortButton).setHelp(listed ? Component.translatable("emeraldstreet.status.no_shorts")
                : !marketOpen ? Component.translatable("emeraldstreet.status.market_closed")
                : quote.owned() > 0 ? Component.translatable("emeraldstreet.status.long_first")
                : Glossary.SHORT.help());
        if (listed) {
            TerminalUpdate.Listed info = quote.listed();
            boolean rec = info.inReceivership();
            limitBuyButton.active = !rec;
            limitSellButton.active = !rec;
            ((ThemedButton) limitBuyButton).setHelp(rec ? Component.translatable("emeraldstreet.status.in_receivership") : Glossary.BOOK_BID.help());
            ((ThemedButton) limitSellButton).setHelp(rec ? Component.translatable("emeraldstreet.status.in_receivership") : Glossary.BOOK_ASK.help());
            if (rec) {
                buyButton.active = false;
                ((ThemedButton) buyButton).setHelp(Component.translatable("emeraldstreet.status.in_receivership"));
                sellButton.setMessage(Component.translatable("emeraldstreet.terminal.redeem"));
                sellButton.active = quote.owned() >= orderSize();
                ((ThemedButton) sellButton).setHelp(quote.owned() < orderSize()
                        ? Component.translatable("emeraldstreet.terminal.help_need_shares", orderSize())
                        : Component.translatable("emeraldstreet.terminal.help_redeem"));
            } else {
                boolean hasSupply = info.offeringLeft() > 0 || info.book().bestAsk() > 0;
                buyButton.active = marketOpen && hasSupply;
                ((ThemedButton) buyButton).setHelp(!marketOpen ? Component.translatable("emeraldstreet.status.market_closed")
                        : !hasSupply ? Component.translatable("emeraldstreet.terminal.help_no_asks")
                        : null);
                sellButton.setMessage(Component.translatable("emeraldstreet.terminal.sell"));
                boolean hasBid = info.book().bestBid() > 0;
                sellButton.active = marketOpen && quote.owned() >= orderSize() && hasBid;
                ((ThemedButton) sellButton).setHelp(!marketOpen ? Component.translatable("emeraldstreet.status.market_closed")
                        : quote.owned() < orderSize() ? Component.translatable("emeraldstreet.terminal.help_need_shares", orderSize())
                        : !hasBid ? Component.translatable("emeraldstreet.terminal.help_no_bids")
                        : null);
            }
        } else {
            limitBuyButton.active = true;
            limitSellButton.active = true;
            ((ThemedButton) limitBuyButton).setHelp(Glossary.LIMIT.help());
            ((ThemedButton) limitSellButton).setHelp(Glossary.LIMIT.help());
            buyButton.active = marketOpen;
            ((ThemedButton) buyButton).setHelp(!marketOpen ? Component.translatable("emeraldstreet.status.market_closed")
                    : quote.owned() < 0 ? Glossary.COVER.help() : null);
            sellButton.setMessage(Component.translatable("emeraldstreet.terminal.sell"));
            sellButton.active = marketOpen && quote.owned() >= orderSize();
            ((ThemedButton) sellButton).setHelp(!marketOpen ? Component.translatable("emeraldstreet.status.market_closed")
                    : quote.owned() < orderSize() ? Component.translatable("emeraldstreet.terminal.help_need_shares", orderSize())
                    : null);
        }
    }

    /** Places each open order's X key on its scrolled row, hiding any that have scrolled out of the list's viewport. */
    private void placeCancelKeys(boolean shown) {
        boolean showOrders = shown && pageTab() == ORDERS;
        TerminalUpdate.Quote quote = state() == null ? null : selectedQuote();
        boolean listed = quote != null && quote.listed().exists();
        Scroller scroller = listed ? bookScroller : ordersScroller;
        int ordersCount = quote == null ? 0 : listed ? quote.listed().book().mine().size() : state().orders().size();
        int alertsCount = quote == null ? 0 : listed ? listedAlerts(quote.ticker()).size() : alerts().size();
        int total = ordersCount + alertsCount;
        int topEdge = listed ? bookMineTop() : tabs.bottom() + LINE + 4;
        int keyX = scroller.x() + scroller.inner() - CANCEL_WIDTH;
        for (int i = 0; i < cancelButtons.size(); i++) {
            Button cancel = cancelButtons.get(i);
            int rowY = scroller.top() + i * ORDER_ROW_HEIGHT;
            cancel.setX(keyX);
            cancel.setY(rowY);
            cancel.visible = showOrders && i < total && rowY >= topEdge && rowY + CANCEL_HEIGHT <= scroller.bottom();
            if (cancel.visible) {
                ((ThemedButton) cancel).setHelp(Component.translatable(i >= ordersCount
                        ? "emeraldstreet.terminal.clear_alert" : "emeraldstreet.terminal.cancel_order"));
            }
        }
    }

    private void resetRightScrollers() {
        if (aboutScroller != null) {
            aboutScroller.reset();
        }
        if (ordersScroller != null) {
            ordersScroller.reset();
        }
        if (bookScroller != null) {
            bookScroller.reset();
        }
    }

    /** Where the viewer's resting orders start on the Order Book view (below header + 4 depth rows). */
    private int bookMineTop() {
        return tabs.bottom() + LINE + 4 + LINE + 4 * 10 + LINE + 4;
    }

    /** A row of the list as a table: ticker, a sparkline when there's room, price, and the day's change with its arrow. */
    private void paintRow(GuiGraphicsExtractor graphics, ThemedButton button, int row, int color) {
        if (row >= view.size()) {
            return;
        }
        int index = view.get(row);
        TerminalUpdate.Quote quote = state().quotes().get(index);
        int y = button.getY() + (button.getHeight() - 7) / 2;
        double change = dayChange(quote);
        Table table = large()
                ? new Table(button.getX() + 4, button.getWidth() - 7, Cell.left(36), Cell.left(36), Cell.right(0), Cell.right(44))
                : new Table(button.getX() + 4, button.getWidth() - 7, Cell.left(38), Cell.right(0), Cell.right(42));
        table.cell(graphics, font(), 0, y, quote.ticker(), color);
        // A player's company has a player after the ticker, where it fits; the row's tooltip says whose it is.
        int markX = table.left(0) + font().width(quote.ticker()) + 2;
        // A starred stock has a star there first. The sprite is 9 pixels with the star in its middle 7.
        if (state().desk().watch().starred(quote.ticker()) && markX + PLAYER_MARK_SIZE <= table.right(0)) {
            blit(graphics, STAR_ON, markX - 1, y - 1, 9, 9);
            markX += PLAYER_MARK_SIZE + 1;
        }
        if (quote.listed().exists() && markX + PLAYER_MARK_SIZE <= table.right(0)) {
            blit(graphics, PLAYER_MARK, markX, y, PLAYER_MARK_SIZE, PLAYER_MARK_SIZE);
        }
        if (large()) {
            sparkline(graphics, quote, table.left(1), button.getY() + 2, table.right(1) - table.left(1), button.getHeight() - 4);
        }
        int last = large() ? 3 : 2;
        table.cell(graphics, font(), last - 1, y, Money.format(quote.mid()), color);
        // A lit row's figures take its label's colour, which reads on it: the arrow still gives the direction.
        boolean lit = button.chosen() || button.isHoveredOrFocused();
        table.cell(graphics, font(), last, y, percent(change), lit ? color : changeColor(change));
    }

    /** The last few days' closes and the price now, as a line in the direction's colour. */
    private void sparkline(GuiGraphicsExtractor graphics, TerminalUpdate.Quote quote, int x, int y, int width, int height) {
        List<Long> daily = quote.daily();
        List<Long> points = new ArrayList<>(daily.subList(Math.max(0, daily.size() - SPARK_DAYS), daily.size()));
        points.add(quote.mid());
        if (points.size() < 2) {
            return;
        }
        long min = points.stream().mapToLong(Long::longValue).min().orElseThrow();
        long max = points.stream().mapToLong(Long::longValue).max().orElseThrow();
        double range = Math.max(1, max - min);
        priceLine(graphics, points, min, range, x, width - 1, y + height - 1, height - 1, changeColor(points.getLast() - points.getFirst()));
    }

    /**
     * Prices as a stepped line, evenly across {@code width} from {@code left}: along from each point, then up or down to the next. The
     * lowest, {@code min}, is on {@code bottom}, and {@code range} above it is {@code height} higher.
     */
    private static void priceLine(GuiGraphicsExtractor graphics, List<Long> prices, long min, double range, int left, int width, int bottom,
                                  int height, int color) {
        int previousX = left;
        int previousY = bottom - (int) ((prices.getFirst() - min) / range * height);
        for (int i = 1; i < prices.size(); i++) {
            int pointX = pointX(i, prices.size(), left, width);
            int pointY = bottom - (int) ((prices.get(i) - min) / range * height);
            graphics.fill(previousX, previousY, pointX + 1, previousY + 1, color);
            graphics.fill(pointX, Math.min(previousY, pointY), pointX + 1, Math.max(previousY, pointY) + 1, color);
            previousX = pointX;
            previousY = pointY;
        }
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        Component market = Component.translatable(state().marketOpen()
                ? "emeraldstreet.terminal.open" : "emeraldstreet.terminal.closed");
        graphics.text(font(), market, screen.homeX() - 6 - font().width(market), top + PADDING,
                state().marketOpen() ? upColor() : downColor(), theme().shadow());
        extractBalance(graphics, left, top);
        tabs.draw(graphics);
        if (view.isEmpty() && !state().quotes().isEmpty()) {
            // Nothing the search or the filter keeps: say so where the rows would be.
            boolean searching = !searchBox.getValue().isBlank();
            Component none = Component.translatable(searching || filter == MarketView.Filter.ALL ? "emeraldstreet.terminal.list_none_found"
                    : filter == MarketView.Filter.OWNED ? "emeraldstreet.terminal.list_none_owned" : "emeraldstreet.terminal.list_none_starred");
            new Column(graphics, font(), left + PADDING + 2, top + CONTENT_TOP + UNDER_TABS + HEAD_HEIGHT + 2, listWidth() - 4)
                    .text(none, mutedColor());
        }
        extractCompanyDetails(graphics, left, top);
        TerminalUpdate.Quote quote = selectedQuote();
        if (quote != null) {
            boolean inReceivership = quote.listed().exists() && quote.listed().inReceivership();
            long tradedDaysAgo = quote.listed().exists() ? quote.listed().book().lastTradeDaysAgo() : -1;
            Component above = quote.listed().exists()
                    ? inReceivership
                            ? Component.translatable("emeraldstreet.terminal.receivership_book", Money.format(quote.listed().bookCents()))
                            : tradedDaysAgo >= 0
                                    ? Component.translatable("emeraldstreet.terminal.book_value_traded", Money.format(quote.listed().bookCents()),
                                            tradedAgo(tradedDaysAgo))
                                    : Component.translatable("emeraldstreet.terminal.book_value", Money.format(quote.listed().bookCents()))
                    : Component.translatable("emeraldstreet.terminal.report_in", reportTime(quote.hoursToReport()));
            int aboveWidth = font().width(above);
            int maxAboveWidth = chartWidth();
            int aboveX = left + panelWidth() - PADDING - Math.min(aboveWidth, maxAboveWidth);
            if (aboveWidth > maxAboveWidth) {
                ThemedButton.slide(graphics, font(), above, chartX(), top + 20, maxAboveWidth, inReceivership ? downColor() : mutedColor());
            } else {
                graphics.text(font(), above, aboveX, top + 20, inReceivership ? downColor() : mutedColor(), theme().shadow());
            }
            jargon(graphics, font(), aboveX, top + 20, Math.min(aboveWidth, maxAboveWidth), LINE, !quote.listed().exists()
                    ? Glossary.REPORT.help() : inReceivership ? Glossary.RECEIVERSHIP.help() : Glossary.BOOK_VALUE.help());
        }
        if (pageTab() == ORDERS) {
            extractOrders(graphics, top);
            return;
        }
        if (quote == null) {
            return;
        }
        int height = chartBottom() - tabs.bottom();
        if (pageTab() == ABOUT) {
            extractAbout(graphics, chartX(), tabs.bottom(), chartWidth(), height);
        } else {
            extractChart(graphics, chartX(), tabs.bottom(), chartWidth(), height, mouseX, mouseY);
        }
    }

    /** Leaving the app leaves its Orders tab: the chart is what it opens on. */
    @Override
    void viewChanged() {
        if (!shown()) {
            if (tabs.selected() == ORDERS) {
                tabs.select(CHART);
            }
            resetRightScrollers();
        }
    }

    @Override
    void scroll(int rows) {
        if (mouseX() >= chartX()) {
            if (pageTab() == ABOUT && aboutScroller != null) {
                aboutScroller.scroll(rows);
                return;
            }
            if (pageTab() == ORDERS) {
                TerminalUpdate.Quote quote = selectedQuote();
                Scroller scroller = quote != null && quote.listed().exists() ? bookScroller : ordersScroller;
                if (scroller != null) {
                    scroller.scroll(rows);
                    return;
                }
            }
        }
        scrollList(rows);
    }

    /** The ticker selected, so that the selection can stay with the same company when the list changes. */
    String selectedTicker() {
        TerminalUpdate.Quote quote = selectedQuote();
        return quote == null ? "" : quote.ticker();
    }

    /** Selects this ticker in a new update, or the first if it has gone. */
    void reselect(String ticker) {
        selected = Math.max(0, indexOf(ticker));
    }

    /** Opens on this company's chart, scrolled to it, as a headline about it asks. False if it isn't listed. */
    boolean show(String ticker) {
        int i = indexOf(ticker);
        if (i < 0) {
            return false;
        }
        selected = i;
        tabs.select(CHART);
        resetRightScrollers();
        updateView();
        if (!view.contains(i)) {
            // A headline asks for a company the list hides: show the whole list, as the headline can't be wrong about it.
            searchBox.setValue("");
            filter = MarketView.Filter.ALL;
            updateView();
        }
        listOffset = Math.clamp(view.indexOf(i) - listRows / 2, 0, Math.max(0, view.size() - listRows));
        return true;
    }

    /** Where this ticker is in the list, or -1 if it isn't listed. Tickers are unique. */
    private int indexOf(String ticker) {
        for (int i = 0; i < state().quotes().size(); i++) {
            if (state().quotes().get(i).ticker().equals(ticker)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The Orders tab: open orders in the chart's place, each with its cancel key on its row, and the order form on the action bar, the
     * size and price at the left and the kinds of order at the right. Orders are for whichever stock the list has selected.
     */
    private void initOrderWidgets(int y, Component[] sizes) {
        int x = left() + PADDING;
        int barY = barY();
        int[] widths = spread(pageWidth(), KEY_GAP,
                fit(30, sizes),
                56,
                fit(40, Component.translatable("emeraldstreet.terminal.limit_buy")),
                fit(40, Component.translatable("emeraldstreet.terminal.limit_sell")),
                fit(40, Component.translatable("emeraldstreet.terminal.stop_sell"), Component.translatable("emeraldstreet.terminal.stop_cover")),
                fit(30, Component.translatable("emeraldstreet.terminal.alert")));
        orderSizeButton = add(button(Component.empty(), b -> {
            sizeIndex = (sizeIndex + 1) % ORDER_SIZES.length;
            refreshWidgets();
        }).bounds(x, barY, widths[0], BAR_HEIGHT).build());
        priceBox = add(textBox(font(), x, barY, widths[1], BAR_HEIGHT - 2, Component.translatable("emeraldstreet.terminal.price")));
        priceBox.setMaxLength(10);
        priceBox.setHint(Component.translatable("emeraldstreet.terminal.price"));
        limitBuyButton = add(button(Component.translatable("emeraldstreet.terminal.limit_buy"), b -> placeOrder(PendingOrder.Type.LIMIT_BUY))
                .bounds(x, barY, widths[2], BAR_HEIGHT).help(Glossary.LIMIT.help()).build());
        limitSellButton = add(button(Component.translatable("emeraldstreet.terminal.limit_sell"), b -> placeOrder(PendingOrder.Type.LIMIT_SELL))
                .bounds(x, barY, widths[3], BAR_HEIGHT).help(Glossary.LIMIT.help()).build());
        stopButton = add(button(Component.empty(),
                b -> {
                    TerminalUpdate.Quote q = selectedQuote();
                    if (q != null) {
                        placeOrder(q.owned() < 0 ? PendingOrder.Type.STOP_COVER : PendingOrder.Type.STOP_SELL);
                    }
                })
                .bounds(x, barY, widths[4], BAR_HEIGHT).help(Glossary.STOP.help()).build());
        // An alert at the price typed: a notice when the stock gets there, which costs nothing and trades nothing.
        alertButton = add(button(Component.translatable("emeraldstreet.terminal.alert"),
                b -> {
                    TerminalUpdate.Quote q = selectedQuote();
                    if (q != null) {
                        send(new TerminalAction.SetAlert(q.ticker(), parsePrice(priceBox.getValue())));
                    }
                })
                .bounds(x, barY, widths[5], BAR_HEIGHT).help(Component.translatable("emeraldstreet.terminal.alert.help")).build());
        orderWidgets.addAll(List.of(orderSizeButton, priceBox, limitBuyButton, limitSellButton, stopButton, alertButton));
        for (int i = 0; i < MAX_ORDER_ROWS; i++) {
            int row = i;
            Button cancel = add(button(Component.literal("X"), b -> {
                TerminalUpdate.Quote q = selectedQuote();
                if (q != null && q.listed().exists()) {
                    List<TerminalUpdate.BookOrder> mine = q.listed().book().mine();
                    if (row < mine.size()) {
                        send(new TerminalAction.CancelBookOrder(mine.get(row).id()));
                    } else {
                        List<TerminalUpdate.Alert> stockAlerts = listedAlerts(q.ticker());
                        int alertIndex = row - mine.size();
                        if (alertIndex >= 0 && alertIndex < stockAlerts.size()) {
                            TerminalUpdate.Alert alert = stockAlerts.get(alertIndex);
                            send(new TerminalAction.ClearAlert(alert.ticker(), alert.cents()));
                        }
                    }
                } else if (row < state().orders().size()) {
                    send(new TerminalAction.CancelOrder(state().orders().get(row).id()));
                } else if (row - state().orders().size() < alerts().size()) {
                    TerminalUpdate.Alert alert = alerts().get(row - state().orders().size());
                    send(new TerminalAction.ClearAlert(alert.ticker(), alert.cents()));
                }
            }).bounds(left() + panelWidth() - PADDING - CANCEL_WIDTH, y + LINE + 4 + i * ORDER_ROW_HEIGHT, CANCEL_WIDTH, CANCEL_HEIGHT)
                    .help(Component.translatable("emeraldstreet.terminal.cancel_order")).build());
            cancelButtons.add(cancel);
        }
    }

    /** The row over the list: a search box taking what room is left, then the sort key and the filter key, each cycling. */
    private void initHead(int x, int y, int width) {
        Component[] sorts = java.util.Arrays.stream(MarketView.Sort.values())
                .map(s -> Component.translatable("emeraldstreet.terminal.sort." + s.id)).toArray(Component[]::new);
        Component[] filters = java.util.Arrays.stream(MarketView.Filter.values())
                .map(f -> Component.translatable("emeraldstreet.terminal.filter." + f.id)).toArray(Component[]::new);
        int[] widths = spread(width, KEY_GAP, 36, fit(28, sorts), fit(26, filters));
        String typed = searchBox == null ? "" : searchBox.getValue();
        searchBox = add(textBox(font(), x, y, widths[0], FIELD_HEIGHT, Component.translatable("emeraldstreet.terminal.search")));
        searchBox.setMaxLength(32);
        searchBox.setHint(Component.translatable("emeraldstreet.terminal.search"));
        searchBox.setValue(typed);
        searchBox.setResponder(text -> listChanged(true));
        sortButton = add(button(Component.empty(), b -> {
            sort = sort.next();
            ClientPrefs.set(ClientPrefs.MARKET_SORT, sort.id);
            listChanged(false);
        }).bounds(x + widths[0] + KEY_GAP, y, widths[1], KEY_HEIGHT).build());
        filterButton = add(button(Component.empty(), b -> {
            filter = filter.next();
            ClientPrefs.set(ClientPrefs.MARKET_FILTER, filter.id);
            listChanged(true);
        }).bounds(x + widths[0] + widths[1] + 2 * KEY_GAP, y, widths[2], KEY_HEIGHT).build());
        marketWidgets.addAll(List.of(searchBox, sortButton, filterButton));
    }

    /**
     * The list after a new search, sort or filter: back at its top. When the selected stock has left it, the first that's in it is
     * selected, so that the page beside the list is always about a row the player can see, if there is one.
     */
    private void listChanged(boolean narrowed) {
        updateView();
        listOffset = 0;
        if (narrowed && !view.isEmpty() && !view.contains(selected)) {
            selected = view.getFirst();
            resetRightScrollers();
            narratePage();
        }
        refreshWidgets();
    }

    private void updateView() {
        view = MarketView.rows(state().quotes(), sort, filter, state().desk().watch().favourites(), searchBox == null ? "" : searchBox.getValue(),
                q -> Component.translatableWithFallback(q.name(), q.name()).getString());
        listOffset = Math.clamp(listOffset, 0, Math.max(0, view.size() - listRows));
    }

    private void star(boolean starred) {
        TerminalUpdate.Quote quote = selectedQuote();
        if (quote != null) {
            send(new TerminalAction.SetFavourite(quote.ticker(), starred));
        }
    }

    /** Whether a listed company is the viewer's own, by its founder's name, which is all the prospectus says of who owns it. */
    private static boolean isMine(TerminalUpdate.Quote quote) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        return player != null && player.getName().getString().equals(quote.listed().prospectus().ownerName());
    }

    /** Escape first empties the search box being typed in, and only then goes back to the desktop. */
    @Override
    boolean escape() {
        if (searchBox != null && searchBox.isFocused() && !searchBox.getValue().isEmpty()) {
            searchBox.setValue("");
            return true;
        }
        return false;
    }

    private void scrollList(int rows) {
        listOffset = Math.clamp(listOffset + rows, 0, Math.max(0, view.size() - listRows));
        refreshWidgets();
    }

    private void buy() {
        TerminalUpdate.Quote quote = selectedQuote();
        if (quote == null) {
            return;
        }
        if (quote.owned() < 0) {
            send(new TerminalAction.Buy(quote.ticker(), Math.min(orderSize(), -quote.owned())));
        } else {
            // Shares in a player company's vault are never bought on credit.
            send(useMargin && !quote.listed().exists() ? new TerminalAction.MarginBuy(quote.ticker(), orderSize()) : new TerminalAction.Buy(quote.ticker(), orderSize()));
        }
    }

    private void placeOrder(PendingOrder.Type type) {
        TerminalUpdate.Quote quote = selectedQuote();
        if (quote == null) {
            return;
        }
        long price = parsePrice(priceBox.getValue());
        if (quote.listed().exists()) {
            send(new TerminalAction.PlaceBookOrder(quote.ticker(), type == PendingOrder.Type.LIMIT_BUY, orderSize(), price));
        } else {
            send(new TerminalAction.PlaceOrder(type, quote.ticker(), orderSize(), price));
        }
    }

    /** Emeralds as typed, in cents. Anything unreadable becomes 0, which the server refuses with an explanation. */
    private static long parsePrice(String typed) {
        try {
            return new java.math.BigDecimal(typed.trim().replace(',', '.')).movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            return 0;
        }
    }

    record Estimate(long cents, boolean partial) {
    }

    private static String formatEstimate(Estimate est) {
        return est.cents() > 0 ? Money.format(est.cents()) + (est.partial() ? "+" : "") : "--";
    }

    /** Walks resting ask levels plus primary offering in execution order to estimate a listed market buy. */
    static Estimate estimateListedBuy(TerminalUpdate.Listed listed, long size) {
        if (listed.inReceivership() || size <= 0) {
            return new Estimate(0, false);
        }
        long remaining = size;
        long total = 0;
        double primaryPrice = listed.issueCents();
        long primaryPriceCeil = listed.bookCents() > 0 ? (long) Math.ceil(primaryPrice) : Long.MAX_VALUE;
        List<TerminalUpdate.BookLevel> asks = listed.book().asks();
        for (TerminalUpdate.BookLevel level : asks) {
            if (remaining <= 0 || level.priceCents() > primaryPriceCeil) {
                break;
            }
            long qty = Math.min(remaining, level.shares());
            long gross = qty * level.priceCents();
            total += gross + Pricing.bookFee(gross);
            remaining -= qty;
        }
        if (remaining > 0 && listed.offeringLeft() > 0) {
            long primaryQty = Math.min(remaining, listed.offeringLeft());
            total += Pricing.issue(primaryPrice, primaryQty).total();
            remaining -= primaryQty;
        }
        for (TerminalUpdate.BookLevel level : asks) {
            if (remaining <= 0) {
                break;
            }
            if (level.priceCents() <= primaryPriceCeil) {
                continue;
            }
            long qty = Math.min(remaining, level.shares());
            long gross = qty * level.priceCents();
            total += gross + Pricing.bookFee(gross);
            remaining -= qty;
        }
        if (remaining == 0) {
            return new Estimate(total, false);
        }
        return asks.size() >= 5 && total > 0 ? new Estimate(total, true) : new Estimate(0, false);
    }

    /** Walks resting bid levels (or receivership book value) to estimate a listed market sell. */
    static Estimate estimateListedSell(TerminalUpdate.Listed listed, long size) {
        if (size <= 0) {
            return new Estimate(0, false);
        }
        if (listed.inReceivership()) {
            return new Estimate(size * listed.bookCents(), false);
        }
        long remaining = size;
        long total = 0;
        List<TerminalUpdate.BookLevel> bids = listed.book().bids();
        for (TerminalUpdate.BookLevel level : bids) {
            if (remaining <= 0) {
                break;
            }
            long qty = Math.min(remaining, level.shares());
            long gross = qty * level.priceCents();
            total += Math.max(0, gross - Pricing.bookFee(gross));
            remaining -= qty;
        }
        if (remaining == 0) {
            return new Estimate(total, false);
        }
        return bids.size() >= 5 && total > 0 ? new Estimate(total, true) : new Estimate(0, false);
    }

    private TerminalUpdate.@org.jspecify.annotations.Nullable Quote selectedQuote() {
        List<TerminalUpdate.Quote> quotes = state().quotes();
        if (quotes.isEmpty()) {
            return null;
        }
        if (selected < 0 || selected >= quotes.size()) {
            selected = 0;
        }
        return quotes.get(selected);
    }

    private List<TerminalUpdate.Alert> alerts() {
        return state().desk().watch().alerts();
    }

    private List<TerminalUpdate.Alert> listedAlerts(String ticker) {
        return alerts().stream().filter(alert -> alert.ticker().equals(ticker)).toList();
    }

    private long orderSize() {
        return ORDER_SIZES[sizeIndex];
    }

    /** The price now, which the form's price is set against, and every open order (or the P2P Order Book for listed stocks). */
    private void extractOrders(GuiGraphicsExtractor graphics, int top) {
        int x = chartX();
        int y = tabs.bottom();
        TerminalUpdate.Quote quote = selectedQuote();
        if (quote != null && quote.listed().exists()) {
            extractOrderBook(graphics, quote, x, y);
            return;
        }
        if (quote != null) {
            Component priceNow = Component.translatable("emeraldstreet.terminal.price_now", quote.ticker(), Money.format(quote.mid()));
            ThemedButton.slide(graphics, font(), priceNow, x, y + 1, chartWidth(), mutedColor());
            speak(priceNow);
        }
        ordersScroller.begin(graphics);
        int rowY = ordersScroller.top() + 2;
        if (state().orders().isEmpty() && alerts().isEmpty()) {
            new Column(graphics, font(), x, rowY, ordersScroller.inner()).text(Component.translatable("emeraldstreet.terminal.no_orders"), mutedColor());
            ordersScroller.end(graphics, rowY + LINE);
            return;
        }
        // Orders, then alerts, each level with the X on its cancel key.
        List<Component> lines = new ArrayList<>();
        for (TerminalUpdate.Order order : state().orders()) {
            lines.add(Component.translatable("emeraldstreet.terminal.order_line",
                    Component.translatable("emeraldstreet.terminal." + order.type()), order.shares(), order.ticker(), Money.format(order.trigger())));
        }
        for (TerminalUpdate.Alert alert : alerts()) {
            lines.add(Component.translatable(alert.rising() ? "emeraldstreet.terminal.alert_line_rising" : "emeraldstreet.terminal.alert_line_falling",
                    alert.ticker(), Money.format(alert.cents())));
        }
        int lineRoom = Math.max(1, ordersScroller.inner() - CANCEL_WIDTH - 4);
        for (int i = 0; i < Math.min(MAX_ORDER_ROWS, lines.size()); i++) {
            boolean alert = i >= state().orders().size();
            ThemedButton.slide(graphics, font(), lines.get(i), x, rowY, lineRoom, alert ? mutedColor() : textColor());
            speak(lines.get(i));
            rowY += ORDER_ROW_HEIGHT;
        }
        ordersScroller.end(graphics, rowY);
    }

    /** When the last P2P/buyback trade on a listed stock happened, in words. */
    private static Component tradedAgo(long days) {
        if (days <= 0) {
            return Component.translatable("emeraldstreet.terminal.traded_today");
        }
        return days == 1
                ? Component.translatable("emeraldstreet.terminal.traded_yesterday")
                : Component.translatable("emeraldstreet.terminal.traded_days", days);
    }

    /** P2P Order Book for a listed player stock: top bids & asks side by side, plus the viewer's resting orders with X cancel. */
    private void extractOrderBook(GuiGraphicsExtractor graphics, TerminalUpdate.Quote quote, int x, int y) {
        TerminalUpdate.Listed listed = quote.listed();
        TerminalUpdate.BookView book = listed.book();
        long tradedDaysAgo = book.lastTradeDaysAgo();
        Component header = tradedDaysAgo >= 0
                ? Component.translatable("emeraldstreet.terminal.book_header_traded", Money.format(quote.mid()), Money.format(listed.bookCents()),
                        tradedAgo(tradedDaysAgo))
                : Component.translatable("emeraldstreet.terminal.book_header", Money.format(quote.mid()), Money.format(listed.bookCents()));
        ThemedButton.slide(graphics, font(), header, x, y + 1, chartWidth(), mutedColor());
        speak(header);

        int half = (chartWidth() - 4) / 2;
        int colY = y + LINE + 4;
        Component bidsHeading = Component.translatable("emeraldstreet.terminal.book_bids");
        Component asksHeading = Component.translatable("emeraldstreet.terminal.book_asks");
        graphics.text(font(), bidsHeading, x, colY, upColor(), theme().shadow());
        graphics.text(font(), asksHeading, x + half + 4, colY, downColor(), theme().shadow());
        int rowY = colY + LINE;
        speak(bidsHeading);
        if (book.bids().isEmpty()) {
            Component none = Component.translatable("emeraldstreet.terminal.book_none");
            graphics.text(font(), none, x, rowY, mutedColor(), theme().shadow());
            speak(none);
        } else {
            for (int i = 0; i < Math.min(4, book.bids().size()); i++) {
                TerminalUpdate.BookLevel level = book.bids().get(i);
                Component bidLine = Component.literal(Money.format(level.priceCents()) + " x" + level.shares());
                ThemedButton.slide(graphics, font(), bidLine, x, rowY + i * 10, half, upColor());
                speak(bidLine);
            }
        }
        speak(asksHeading);
        int askRow = 0;
        for (int i = 0; i < Math.min(3, book.asks().size()); i++) {
            TerminalUpdate.BookLevel level = book.asks().get(i);
            Component askLine = Component.literal(Money.format(level.priceCents()) + " x" + level.shares());
            ThemedButton.slide(graphics, font(), askLine, x + half + 4, rowY + askRow * 10, half, downColor());
            speak(askLine);
            askRow++;
        }
        if (listed.offeringLeft() > 0 && askRow < 4) {
            Component ipoLine = Component.translatable("emeraldstreet.terminal.book_ipo", Money.format(Math.round(listed.issueCents())), listed.offeringLeft());
            ThemedButton.slide(graphics, font(), ipoLine, x + half + 4, rowY + askRow * 10, half, mutedColor());
            speak(ipoLine);
            askRow++;
        }
        if (askRow == 0) {
            Component none = Component.translatable("emeraldstreet.terminal.book_none");
            graphics.text(font(), none, x + half + 4, rowY, mutedColor(), theme().shadow());
            speak(none);
        }

        int mineLabelY = rowY + 4 * 10 + 2;
        Component yoursHeading = Component.translatable("emeraldstreet.terminal.book_yours");
        graphics.text(font(), yoursHeading, x, mineLabelY, mutedColor(), theme().shadow());
        speak(yoursHeading);
        bookScroller.begin(graphics);
        int mineY = bookScroller.top() + 2;
        List<TerminalUpdate.Alert> stockAlerts = listedAlerts(quote.ticker());
        if (book.mine().isEmpty() && stockAlerts.isEmpty()) {
            Component none = Component.translatable("emeraldstreet.terminal.book_none");
            graphics.text(font(), none, x, mineY, mutedColor(), theme().shadow());
            speak(none);
            bookScroller.end(graphics, mineY + LINE);
            return;
        }
        int mineRoom = Math.max(1, bookScroller.inner() - CANCEL_WIDTH - 4);
        int drawn = 0;
        for (int i = 0; i < book.mine().size() && drawn < MAX_ORDER_ROWS; i++, drawn++) {
            TerminalUpdate.BookOrder order = book.mine().get(i);
            String key = order.buy() ? "emeraldstreet.terminal.book_bid_line"
                    : order.founder() ? "emeraldstreet.terminal.book_founder_ask_line" : "emeraldstreet.terminal.book_ask_line";
            Component line = Component.translatable(key, order.shares(), Money.format(order.priceCents()));
            ThemedButton.slide(graphics, font(), line, x, mineY, mineRoom, textColor());
            speak(line);
            mineY += ORDER_ROW_HEIGHT;
        }
        for (int i = 0; i < stockAlerts.size() && drawn < MAX_ORDER_ROWS; i++, drawn++) {
            TerminalUpdate.Alert alert = stockAlerts.get(i);
            Component line = Component.translatable(alert.rising() ? "emeraldstreet.terminal.alert_line_rising" : "emeraldstreet.terminal.alert_line_falling",
                    alert.ticker(), Money.format(alert.cents()));
            ThemedButton.slide(graphics, font(), line, x, mineY, mineRoom, mutedColor());
            speak(line);
            mineY += ORDER_ROW_HEIGHT;
        }
        bookScroller.end(graphics, mineY);
    }

    /** The top of the selected company's name and holding, anchored above the action bar so its second line levels with the estimate. */
    private int detailsY() {
        return barY() - 2 * LINE - 1;
    }

    private void extractCompanyDetails(GuiGraphicsExtractor graphics, int left, int top) {
        TerminalUpdate.Quote quote = selectedQuote();
        if (quote == null) {
            return;
        }
        Company company = Company.forPricing(quote.ticker(), quote.startCents(), quote.splits(), false);
        Component holding;
        if (quote.owned() != 0) {
            long pnl = quote.owned() * quote.mid() - quote.cost();
            Component pnlText = Component.literal(signedArrow(pnl)).withColor(changeColor(pnl));
            holding = Component.translatable(quote.owned() > 0 ? "emeraldstreet.terminal.owned_pnl" : "emeraldstreet.terminal.shorted_pnl",
                    Math.abs(quote.owned()), pnlText);
        } else {
            holding = Component.translatable("emeraldstreet.terminal.owned", 0);
        }
        new Column(graphics, font(), left + PADDING, detailsY(), listWidth() + SCROLL_BAR - STAR_KEY - KEY_GAP)
                .line(Component.translatableWithFallback(quote.name(), quote.name()), textColor())
                .line(holding, mutedColor());

        if (pageTab() == ORDERS) {
            return;
        }
        long size = orderSize();
        TerminalUpdate.Listed listed = quote.listed();
        Component cost;
        if (listed.exists()) {
            Estimate buyEst = estimateListedBuy(listed, size);
            Estimate sellEst = estimateListedSell(listed, size);
            cost = Component.translatable("emeraldstreet.terminal.estimate",
                    formatEstimate(buyEst), formatEstimate(sellEst));
        } else if (quote.owned() < 0) {
            long coverSize = Math.min(size, -quote.owned());
            cost = Component.translatable("emeraldstreet.terminal.estimate_short",
                    Pricing.tooLarge(company, coverSize) ? "--" : Money.format(Pricing.buy(company, quote.mid(), coverSize).total()),
                    Pricing.tooLarge(company, size) ? "--" : Money.format(Pricing.sell(company, quote.mid(), size).total()));
        } else {
            cost = Pricing.tooLarge(company, size)
                    ? Component.translatable("emeraldstreet.terminal.too_large")
                    : Component.translatable("emeraldstreet.terminal.estimate", Money.format(Pricing.buy(company, quote.mid(), size).total()),
                            Money.format(Pricing.sell(company, quote.mid(), size).total()));
        }
        new Column(graphics, font(), chartX(), chartBottom() + 3, chartWidth()).line(cost, mutedColor());
    }

    /** What a player can know about a company without seeing its fair value: what helps it, its temper, and who holds it. */
    private void extractAbout(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
        inset(graphics, x, y, x + width, y + height);
        TerminalUpdate.Profile profile = selectedQuote().profile();
        aboutScroller.begin(graphics);
        int lineX = aboutScroller.x() + 2;
        int lineWidth = aboutScroller.inner() - 2;
        int lineY = aboutScroller.top() + 1;
        TerminalUpdate.Listed listed = selectedQuote().listed();
        if (listed.exists()) {
            lineY = extractListedAbout(graphics, listed, lineX, lineY, lineWidth);
            aboutScroller.end(graphics, lineY + 2);
            return;
        }
        Column col = new Column(graphics, font(), lineX, lineY, lineWidth);
        if (profile.distressed()) {
            col.text(Component.translatable("emeraldstreet.about.distressed"), downColor()).help(Glossary.RESTRUCTURING.help())
                    .gap(2).rule().gap(2);
        }
        aboutSection(col, "emeraldstreet.about.section.activity");
        if (profile.activity().isEmpty()) {
            col.text(Component.translatable("emeraldstreet.about.helps_nothing"), textColor());
        } else {
            for (Component row : activityLines(profile.activity())) {
                col.text(row, mutedColor()).gap(1);
            }
        }
        col.gap(2).rule().gap(2);
        aboutSection(col, "emeraldstreet.about.section.profile");
        aboutField(col, "emeraldstreet.about.swing",
                Component.translatable("emeraldstreet.company.swing." + profile.swing()));
        aboutField(col, "emeraldstreet.about.beta",
                Component.translatable("emeraldstreet.company.beta." + profile.beta()));
        aboutField(col, "emeraldstreet.about.dividend_label",
                profile.dividend() > 0
                        ? Component.translatable("emeraldstreet.about.dividend_value", String.format(java.util.Locale.ROOT, "%.1f", profile.dividend() * 100))
                        : Component.translatable("emeraldstreet.about.no_dividend"),
                Glossary.DIVIDEND.help());
        col.gap(3).rule().gap(2);
        aboutSection(col, "emeraldstreet.about.section.market");
        aboutField(col, "emeraldstreet.about.held_label",
                profile.held() >= 0
                        ? Component.translatable("emeraldstreet.about.held_value", profile.held(), profile.holders())
                        : Component.translatable("emeraldstreet.about.held_hidden"));
        aboutField(col, "emeraldstreet.about.shorted_label",
                profile.shorted() >= 0
                        ? Component.translatable("emeraldstreet.about.shorted_value", profile.shorted(), profile.shorters())
                        : Component.translatable("emeraldstreet.about.shorted_hidden"));
        aboutField(col, "emeraldstreet.about.splits_label",
                profile.lastSplit() == 0 ? Component.translatable("emeraldstreet.about.never_split")
                        : Component.translatable(profile.lastSplit() > 0 ? "emeraldstreet.about.split" : "emeraldstreet.about.reverse_split",
                                Company.SPLIT_RATIO, ago(profile.splitHoursAgo())),
                profile.lastSplit() < 0 ? Glossary.MERGE.help() : Glossary.SPLIT.help());
        aboutScroller.end(graphics, col.y() + 2);
    }

    /** A player company's public prospectus: owner, business type, age, recent performance in words, vault figures and major holders. */
    private int extractListedAbout(GuiGraphicsExtractor graphics, TerminalUpdate.Listed listed, int x, int y, int width) {
        TerminalUpdate.Prospectus prospectus = listed.prospectus();
        Column col = new Column(graphics, font(), x, y, width);
        aboutSection(col, "emeraldstreet.about.section.company");
        if (!prospectus.ownerName().isEmpty()) {
            Component status = prospectus.receivership()
                    ? Component.translatable("emeraldstreet.about.receivership")
                    : prospectus.paused()
                    ? Component.translatable("emeraldstreet.about.paused", prospectus.awayDays())
                    : prospectus.interimCeo()
                    ? Component.translatable("emeraldstreet.about.interim_ceo", prospectus.awayDays())
                    : prospectus.awayDays() > 0
                    ? Component.translatable("emeraldstreet.about.away", prospectus.awayDays())
                    : Component.translatable("emeraldstreet.about.active");
            Component type = Component.translatableWithFallback("emeraldstreet.business." + prospectus.businessType(), prospectus.businessType());
            Component owner = Component.translatable("emeraldstreet.about.prospectus_owner", prospectus.ownerName(), type, status);
            // An owner who's away is the jargon here: what the Interim CEO, the pause and receivership mean.
            col.text(owner, textColor());
            if (prospectus.receivership()) {
                col.help(Glossary.RECEIVERSHIP.help());
            } else if (prospectus.awayDays() > 0) {
                col.help(Glossary.INTERIM.help());
            }
            if (!prospectus.receivership() && prospectus.noManager()) {
                col.text(Component.translatable("emeraldstreet.about.no_manager"), downColor());
            }
            Component week = Component.translatable("emeraldstreet.about.week." + Math.clamp(prospectus.weekTier(), 0, 4));
            col.text(Component.translatable("emeraldstreet.about.prospectus_age", prospectus.daysRun(), prospectus.daysListed(), week), textColor());
        } else {
            col.text(Component.translatable("emeraldstreet.about.player_company"), textColor());
        }
        col.gap(3).rule().gap(2);
        aboutSection(col, "emeraldstreet.about.section.shares");
        col.text(listed.offeringLeft() > 0
                ? Component.translatable("emeraldstreet.about.prospectus_price", Money.format(listed.bookCents()),
                        Money.format(Math.round(listed.issueCents())), listed.premiumPercent())
                : Component.translatable("emeraldstreet.about.prospectus_price_closed", Money.format(listed.bookCents())), textColor())
                .help(Glossary.BOOK_VALUE.help());
        col.text(listed.pendingPayoutPercent() >= 0
                ? Component.translatable("emeraldstreet.about.prospectus_payout_cut", listed.payoutPercent(), listed.pendingPayoutPercent(), listed.payoutChangeDays())
                : Component.translatable("emeraldstreet.about.prospectus_payout", listed.payoutPercent()), textColor())
                .help(Glossary.PAYOUT.help());
        col.text(Component.translatable("emeraldstreet.about.public_shares", listed.publicShares(), listed.founderShares(),
                listed.sharesLeft()), textColor());
        col.text(Component.translatable("emeraldstreet.about.prospectus_vault", Money.format(listed.buybackRoomCents()),
                Money.format(prospectus.dividendsPaid())), textColor()).help(Glossary.BUYBACK.help());
        col.text(Component.translatable("emeraldstreet.about.carry", listed.carryPercent(), scaleText(listed.scalePercent())), textColor())
                .help(Glossary.CARRY.help());
        col.gap(3).rule().gap(2);
        aboutSection(col, "emeraldstreet.about.section.holders");
        if (prospectus.publicHolders() <= 0 || prospectus.majorHolders().isEmpty()) {
            col.text(Component.translatable("emeraldstreet.about.prospectus_no_holders"), textColor());
        } else {
            net.minecraft.network.chat.MutableComponent holders = Component.empty();
            for (int i = 0; i < prospectus.majorHolders().size(); i++) {
                if (i > 0) {
                    holders.append(Component.translatable("emeraldstreet.about.comma"));
                }
                TerminalUpdate.Holder holder = prospectus.majorHolders().get(i);
                holders.append(Component.translatable("emeraldstreet.about.prospectus_holder", holder.name(), holder.shares()));
            }
            col.text(Component.translatable("emeraldstreet.about.prospectus_holders", prospectus.publicHolders(), holders), textColor());
        }
        if (prospectus.pensionPercent() > 0) {
            col.text(Component.translatable("emeraldstreet.about.prospectus_pension", prospectus.pensionPercent()), textColor())
                    .help(Glossary.PENSION_FUND.help());
        }
        return col.y();
    }

    private void aboutSection(Column col, String headingKey) {
        col.text(Component.translatable(headingKey), mutedColor()).gap(1);
    }

    private void aboutField(Column col, String key, Component value) {
        col.text(Component.translatable(key, value.copy().withColor(textColor())), mutedColor()).gap(1);
    }

    private void aboutField(Column col, String key, Component value, Component help) {
        col.text(Component.translatable(key, value.copy().withColor(textColor())), mutedColor()).help(help).gap(1);
    }

    /** Groups what helps a company into one scannable line per stat kind, most rewarded first within each. */
    private List<Component> activityLines(List<TerminalUpdate.Activity> activity) {
        java.util.Map<String, List<TerminalUpdate.Activity>> byStat = new java.util.LinkedHashMap<>();
        activity.forEach(item -> byStat.computeIfAbsent(item.stat(), stat -> new ArrayList<>()).add(item));
        List<Component> lines = new ArrayList<>(byStat.size());
        for (java.util.Map.Entry<String, List<TerminalUpdate.Activity>> group : byStat.entrySet()) {
            net.minecraft.network.chat.MutableComponent targets = Component.empty();
            List<TerminalUpdate.Activity> items = group.getValue().stream()
                    .sorted(Comparator.comparingDouble(TerminalUpdate.Activity::weight).reversed()).toList();
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) {
                    targets.append(Component.translatable(i == items.size() - 1 ? "emeraldstreet.about.and" : "emeraldstreet.about.comma"));
                }
                targets.append(TargetNames.of(group.getKey(), items.get(i).target()));
            }
            lines.add(Component.translatableWithFallback("emeraldstreet.about.stat." + group.getKey(),
                    group.getKey() + ": %s", targets.withColor(textColor())));
        }
        return lines;
    }

    /** The prices the chart plots: hourly history, or past daily closes with today's live price at the end. */
    private static List<Long> chartPrices(TerminalUpdate.Quote quote, boolean days) {
        if (!days) {
            return quote.history();
        }
        if (quote.daily().isEmpty()) {
            return List.of();
        }
        List<Long> points = new ArrayList<>(quote.daily().size() + 1);
        points.addAll(quote.daily());
        points.add(quote.mid());
        return points;
    }

    /**
     * The chart: the price over two days by the hour or sixty days by the day, with a time axis in days, the player's average cost as a
     * dashed line, their alerts as dotted ones, and a mark under each headline about the company, whose text shows when the mouse is on it.
     */
    private void extractChart(GuiGraphicsExtractor graphics, int x, int y, int chartWidth, int chartHeight, int mouseX, int mouseY) {
        inset(graphics, x, y, x + chartWidth, y + chartHeight);
        TerminalUpdate.Quote quote = selectedQuote();
        List<Long> prices = chartPrices(quote, showDays);
        // The range toggle is drawn whole whatever there is to show.
        groove(graphics, hoursButton, daysButton);
        if (prices.size() < 2) {
            new Column(graphics, font(), x + 6, y + 30, chartWidth - 12).text(Component.translatable("emeraldstreet.terminal.no_data"), mutedColor());
            return;
        }
        long averageCost = quote.owned() != 0 ? quote.cost() / quote.owned() : -1;
        long min = prices.stream().mapToLong(Long::longValue).min().orElseThrow();
        long max = prices.stream().mapToLong(Long::longValue).max().orElseThrow();
        // The average cost joins the scale when it's near enough to show without flattening the line.
        long spread = Math.max(1, max - min);
        boolean costShown = averageCost > 0 && averageCost >= min - spread && averageCost <= max + spread;
        if (costShown) {
            min = Math.min(min, averageCost);
            max = Math.max(max, averageCost);
        }
        double range = Math.max(1, max - min);
        int plotLeft = x + 2;
        int plotWidth = chartWidth - 4;
        int plotTop = y + RANGE_HEIGHT + 2 * TOGGLE_MARGIN + 3;
        int plotHeight = chartHeight - 42;
        int plotBottom = plotTop + plotHeight;
        double change = chartChange();
        int color = changeColor(change);

        for (int i = 0; i <= 3; i++) {
            graphics.horizontalLine(plotLeft, plotLeft + plotWidth, plotTop + i * plotHeight / 3, gridColor());
        }
        extractAxis(graphics, prices.size(), plotLeft, plotWidth, plotTop, plotBottom);

        if (costShown) {
            int costY = plotBottom - (int) ((averageCost - min) / range * plotHeight);
            for (int dash = plotLeft; dash < plotLeft + plotWidth; dash += 6) {
                graphics.horizontalLine(dash, dash + 2, costY, costColor());
            }
        }

        // The player's alerts on this stock as dotted lines, where they're inside the chart's range: unlike the cost, they never widen it.
        for (TerminalUpdate.Alert alert : alerts()) {
            if (alert.ticker().equals(quote.ticker()) && alert.cents() >= min && alert.cents() <= max) {
                int alertY = plotBottom - (int) ((alert.cents() - min) / range * plotHeight);
                for (int dot = plotLeft; dot < plotLeft + plotWidth; dot += 3) {
                    graphics.fill(dot, alertY, dot + 1, alertY + 1, mutedColor());
                }
            }
        }
        priceLine(graphics, prices, min, range, plotLeft, plotWidth, plotBottom, plotHeight, color);
        graphics.text(font(), Money.format(max), x + 3, y + 3, mutedColor(), theme().shadow());
        graphics.text(font(), Money.format(min), x + 3, y + chartHeight - 10, mutedColor(), theme().shadow());
        if (averageCost > 0 && !costShown) {
            // Too far off the scale to draw: an arrow at the top or foot says which way it is.
            boolean above = averageCost > max;
            Component off = Component.literal(arrow(above ? 1 : -1))
                    .append(Component.translatable("emeraldstreet.terminal.average_cost", Money.format(averageCost)));
            int offY = above ? plotTop + 2 : plotBottom - 10;
            ThemedButton.slide(graphics, font(), off, plotLeft + 4, offY, Math.max(1, plotWidth - 8), costColor());
        }
        String changeText = percent(change);
        // A line's width ends in a pixel of spacing, so a label against the right edge sits at -2 to match the left's 2 pixels of room.
        graphics.text(font(), changeText, x + chartWidth - 2 - font().width(changeText), y + 3, color, theme().shadow());

        List<TerminalUpdate.Headline> hovered = extractMarks(graphics, quote, prices.size(), plotLeft, plotWidth, plotTop, plotBottom, mouseX, mouseY);
        boolean onPlot = mouseX >= plotLeft && mouseX <= plotLeft + plotWidth && mouseY >= y && mouseY < y + chartHeight;
        Component label = null;
        int labelColor = textColor();
        if (onPlot) {
            int index = Math.clamp(Math.round((mouseX - plotLeft) * (prices.size() - 1) / (float) plotWidth), 0, prices.size() - 1);
            graphics.verticalLine(pointX(index, prices.size(), plotLeft, plotWidth), y, y + chartHeight - 1, crosshairColor());
            label = Component.translatable("emeraldstreet.terminal.chart_at", Money.format(prices.get(index)), when(hoursBack(index, prices.size())));
        } else if (averageCost > 0) {
            label = Component.translatable("emeraldstreet.terminal.average_cost", Money.format(averageCost));
            labelColor = costColor();
        }
        if (label != null) {
            int room = Math.max(1, chartWidth - 10 - font().width(Money.format(min)));
            int labelWidth = font().width(label);
            int labelX = x + chartWidth - 2 - Math.min(room, labelWidth);
            ThemedButton.slide(graphics, font(), label, labelX, y + chartHeight - 10, room, labelColor);
        }
        if (!hovered.isEmpty()) {
            net.minecraft.network.chat.MutableComponent text = Component.empty();
            for (int i = 0; i < hovered.size(); i++) {
                TerminalUpdate.Headline item = hovered.get(i);
                text.append(i == 0 ? Component.empty() : Component.literal("\n"))
                        .append(Component.translatable("emeraldstreet.home.latest", when(item.hoursAgo()), markedHeadline(item)));
            }
            tooltip(graphics, font(), text, mouseX, mouseY);
        }
    }

    /** The price at the top of the chart's scale, which the chart writes at its top left: its highest, or the average cost if that's above. */
    private long chartHigh(boolean days) {
        TerminalUpdate.Quote quote = selectedQuote();
        if (quote == null) {
            return 0;
        }
        List<Long> prices = chartPrices(quote, days);
        if (prices.size() < 2) {
            return quote.mid();
        }
        long min = prices.stream().mapToLong(Long::longValue).min().orElseThrow();
        long max = prices.stream().mapToLong(Long::longValue).max().orElseThrow();
        long averageCost = quote.owned() != 0 ? quote.cost() / quote.owned() : -1;
        long spread = Math.max(1, max - min);
        return averageCost > 0 && averageCost >= min - spread && averageCost <= max + spread ? Math.max(max, averageCost) : max;
    }

    /** The selected stock's change over the chart's range, in percent, which the chart writes at its top right. */
    private double chartChange() {
        return chartChange(showDays);
    }

    private double chartChange(boolean days) {
        TerminalUpdate.Quote quote = selectedQuote();
        if (quote == null) {
            return 0;
        }
        List<Long> prices = chartPrices(quote, days);
        return prices.size() < 2 || prices.getFirst() <= 0 ? 0 : (prices.getLast() - prices.getFirst()) * 100.0 / prices.getFirst();
    }

    private static int pointX(int index, int count, int plotLeft, int plotWidth) {
        return plotLeft + index * plotWidth / (count - 1);
    }

    /** How many hours before now a point of the chart is. The last point is always now (today's live price on the daily chart). */
    private long hoursBack(int index, int count) {
        return showDays ? (long) (count - 1 - index) * Market.STEPS_PER_DAY : count - 1 - index;
    }

    /** The market hour a point of the chart is at. */
    private long hourAt(int index, int count) {
        return hour() - hoursBack(index, count);
    }

    /** A tick at the start of each day, or each tenth day on the sixty day chart, with the day it starts under it. */
    private void extractAxis(GuiGraphicsExtractor graphics, int count, int plotLeft, int plotWidth, int plotTop, int plotBottom) {
        int labelRight = Integer.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            long hourAt = hourAt(i, count);
            long day = dayOf(hourAt);
            boolean tick = showDays ? Math.floorMod(day, 10) == 0 : Math.floorMod(hourAt, Market.STEPS_PER_DAY) == 0;
            if (!tick) {
                continue;
            }
            int tickX = pointX(i, count, plotLeft, plotWidth);
            graphics.verticalLine(tickX, plotTop, plotBottom + 3, gridColor());
            Component label = Component.translatable("emeraldstreet.inbox.day", day);
            int labelX = tickX + 2;
            if (labelX > labelRight + 4 && labelX + font().width(label) <= plotLeft + plotWidth) {
                graphics.text(font(), label, labelX, plotBottom + 3, mutedColor(), theme().shadow());
                labelRight = labelX + font().width(label);
            }
        }
    }

    /**
     * A mark at the foot of the chart for each headline about this company in its range, with the headline's arrow. Returns the headlines
     * under the mouse.
     */
    private List<TerminalUpdate.Headline> extractMarks(GuiGraphicsExtractor graphics, TerminalUpdate.Quote quote, int count, int plotLeft,
                                                       int plotWidth, int plotTop, int plotBottom, int mouseX, int mouseY) {
        List<TerminalUpdate.Headline> hovered = new ArrayList<>();
        for (TerminalUpdate.Headline item : state().news()) {
            if (!item.ticker().equals(quote.ticker())) {
                continue;
            }
            int index = showDays
                    ? count - 1 - (int) Math.max(0, dayOf(hour()) - dayOf(hour() - item.hoursAgo()))
                    : count - 1 - (int) item.hoursAgo();
            if (index < 0 || index >= count) {
                continue;
            }
            int markX = pointX(index, count, plotLeft, plotWidth);
            String glyph = item.direction() > 0 ? "▲" : item.direction() < 0 ? "▼" : "●";
            graphics.verticalLine(markX, plotBottom - 6, plotBottom, newsColor(item));
            // A glyph's width counts the pixel of space after it, so its middle, its point, is over the mark's line this way.
            graphics.text(font(), glyph, markX - (font().width(glyph) - 1) / 2, plotBottom - 14, newsColor(item), theme().shadow());
            if (Math.abs(mouseX - markX) <= MARK_REACH + 1 && mouseY >= plotTop && mouseY <= plotBottom + 3) {
                hovered.add(item);
            }
        }
        return hovered;
    }
}
