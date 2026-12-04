package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.CardDesign;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.network.NewsText;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalActivity;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The Bank app: everything the account is worth. The Account tab has what the player is worth, cash and stocks (and what's borrowed),
 * then what they can actually spend and what's held back, and what they've banked, with deposit and withdrawal on its action bar; the
 * Holdings tab only the stocks, each with a Print key for its certificate, and a click on one opens it in the Market, where it's traded;
 * the Borrowing tab, there only while the player is on credit or short, has what's borrowed against what the brokers trust them for,
 * and the margin. Borrowing itself is done by buying on margin in the Market, and repaying by selling or depositing, so this page has no
 * keys of its own for it. The Card tab shows the player's card as it is, with what it can spend, its daily limit and when it was last
 * used; picking a look is part of ordering or replacing one. The server checks each request again.
 */
final class BankApp extends TerminalApp {
    static final int ACCOUNT = 0;
    static final int HOLDINGS = 1;
    static final int BORROWING = 2;
    static final int CARD = 3;
    /** Where margin calls sell, and where the margin shows as a warning before that, in percent. */
    static final int MARGIN_CALL_PERCENT = 25;
    static final int MARGIN_WARNING_PERCENT = 35;
    /** The amounts the amount key cycles through, in emeralds; the last is everything that can be moved. */
    private static final long[] AMOUNTS = {1, 16, 64, Long.MAX_VALUE};
    private Tabs tabs;
    private final HoldingsView holdings;
    private int amountIndex;
    private Button amountButton;
    private Button withdrawButton;
    private Button depositButton;
    private Button cancelCardButton;
    private Button replaceCardButton;
    private Button orderCardButton;
    /** The look the next card is ordered in, cycled by the design key; it starts at the look of the card the account has. */
    private Button designButton;
    private int designIndex = -1;
    /** The card's preview, the size of its texture: a card's width and height in pixels. */
    private static final int PREVIEW_WIDTH = 64;
    private static final int PREVIEW_HEIGHT = 40;
    /** The daily limits the limit key cycles through, in emeralds, 0 for none: the server's list. */
    private static final java.util.List<Long> LIMITS = com.github.poitchin.emeraldstreet.market.Exchange.CARD_LIMITS;
    private Button limitButton;
    private Button backButton;
    private Button activityButton;
    private Scroller activityScroller;
    /** Whether the Account tab is showing the recent cash activity list rather than the summary. */
    private boolean activityView;
    /** Whether the Card tab is picking the look of a replacement, rather than showing the card. */
    private boolean picking;

    BankApp(TerminalScreen screen) {
        super(screen);
        holdings = new HoldingsView(screen, screen::showCompany);
    }

    /** What closing everything would leave, as a share of what's borrowed, in percent: 0 with nothing borrowed against. */
    static int marginLevel(TerminalUpdate state) {
        return state.exposure() > 0 ? (int) (state.marginValue() * 100 / state.exposure()) : 0;
    }

    /** Whether the player is on credit or short now, which is when the Borrowing tab is there. */
    private boolean borrowing() {
        // Exposure counts every position, long ones paid in full too, so a short is told by what's owned.
        return state().borrowed() > 0 || state().quotes().stream().anyMatch(quote -> quote.owned() < 0);
    }

    @Override
    void init(int x, int y) {
        int showing = tabs == null ? ACCOUNT : tabs.selected();
        tabs = new Tabs(x, y, pageWidth(), page -> {
            activityView = false;
            if (activityScroller != null) {
                activityScroller.reset();
            }
            refreshWidgets();
        }, Component.translatable("emeraldstreet.bank.account"),
                Component.translatable("emeraldstreet.bank.holdings"), Component.translatable("emeraldstreet.bank.borrowing"), Component.translatable("emeraldstreet.bank.card"));
        tabs.select(showing);
        holdings.init(x, tabs.bottom());
        activityScroller = new Scroller(x, tabs.bottom() + 14, pageWidth(), Math.max(LINE, aboveBar() - (tabs.bottom() + 14)));
        Component[] amounts = new Component[AMOUNTS.length];
        for (int i = 0; i < amounts.length; i++) {
            amounts[i] = amountLabel(AMOUNTS[i]);
        }
        Component activityLabel = Component.translatable("emeraldstreet.bank.activity");
        Component withdraw = Component.translatable("emeraldstreet.bank.withdraw");
        Component deposit = Component.translatable("emeraldstreet.bank.deposit");
        int[] widths = spread(pageWidth(), KEY_GAP, fit(30, amounts), fit(44, activityLabel), fit(44, withdraw), fit(44, deposit));
        int barY = barY();
        amountButton = add(button(Component.empty(), b -> {
            amountIndex = (amountIndex + 1) % AMOUNTS.length;
            refreshWidgets();
        }).bounds(x, barY, widths[0], BAR_HEIGHT).help(Component.translatable("emeraldstreet.bank.amount.help")).build());
        activityButton = add(button(activityLabel, b -> {
            activityView = true;
            activityScroller.reset();
            send(new TerminalAction.AskActivity());
            refreshWidgets();
            narratePage();
        }).bounds(x, barY, widths[1], BAR_HEIGHT).help(Component.translatable("emeraldstreet.bank.activity.help")).build());
        withdrawButton = add(button(withdraw, b -> send(new TerminalAction.Withdraw(AMOUNTS[amountIndex])))
                .bounds(x, barY, widths[2], BAR_HEIGHT).help(Component.translatable("emeraldstreet.bank.withdraw.help")).build());
        depositButton = add(button(deposit, b -> send(new TerminalAction.Deposit(AMOUNTS[amountIndex])))
                .bounds(x, barY, widths[3], BAR_HEIGHT).help(Component.translatable("emeraldstreet.bank.deposit.help")).build());
        Component cancel = Component.translatable("emeraldstreet.bank.card.cancel");
        Component replace = Component.translatable("emeraldstreet.bank.card.replace");
        Component order = Component.translatable("emeraldstreet.bank.card.order");
        cancelCardButton = add(button(cancel, b -> send(new TerminalAction.CancelCard())).bounds(x, barY, fit(44, cancel), BAR_HEIGHT)
                .help(Component.translatable("emeraldstreet.bank.card.cancel.help")).build());
        Component[] designs = CardDesign.ALL.stream().map(BankApp::designLabel).toArray(Component[]::new);
        designButton = add(button(Component.empty(), b -> {
            designIndex = (design() + 1) % CardDesign.ALL.size();
            refreshWidgets();
        }).bounds(x, barY, fit(44, designs), BAR_HEIGHT).help(Component.translatable("emeraldstreet.bank.card.design.help")).build());
        replaceCardButton = add(button(replace, b -> {
            if (picking) {
                picking = false;
                send(new TerminalAction.OrderCard(CardDesign.ALL.get(design())));
            } else {
                picking = true;
                refreshWidgets();
                narratePage();
            }
        }).bounds(x, barY, fit(44, replace), BAR_HEIGHT)
                .help(Component.translatable("emeraldstreet.bank.card.replace.help")).build());
        Component back = Component.translatable("emeraldstreet.bank.card.back");
        backButton = add(button(back, b -> {
            if (activityView) {
                activityView = false;
                activityScroller.reset();
            } else {
                picking = false;
                designIndex = -1;
            }
            refreshWidgets();
            narratePage();
        }).bounds(x, barY, fit(30, back), BAR_HEIGHT).build());
        Component[] limits = LIMITS.stream().map(BankApp::limitLabel).toArray(Component[]::new);
        limitButton = add(button(Component.empty(), b -> {
            long next = LIMITS.get((LIMITS.indexOf(state().tax().owing().card().use().perDay()) + 1) % LIMITS.size());
            send(new TerminalAction.SetCardLimit(next));
        }).bounds(x, barY, fit(44, limits), BAR_HEIGHT).help(Component.translatable("emeraldstreet.bank.card.limit.help")).build());
        orderCardButton = add(button(order, b -> send(new TerminalAction.OrderCard(CardDesign.ALL.get(design())))).bounds(x, barY, fit(44, order), BAR_HEIGHT)
                .help(Component.translatable("emeraldstreet.bank.card.order.help")).build());
    }

    private static Component limitLabel(long perDay) {
        return perDay == 0 ? Component.translatable("emeraldstreet.bank.card.limit_key_none")
                : Component.translatable("emeraldstreet.bank.card.limit_key", perDay);
    }

    private static Component designLabel(String design) {
        return Component.translatable("emeraldstreet.bank.card.design", Component.translatable("emeraldstreet.bank.card.design." + design));
    }

    /** Which design is picked: the player's choice, or until they make one, the look of the card they have. */
    private int design() {
        if (designIndex >= 0) {
            return designIndex;
        }
        int current = CardDesign.ALL.indexOf(state().tax().owing().card().design());
        return Math.max(0, current);
    }

    private static Component amountLabel(long emeralds) {
        return emeralds == Long.MAX_VALUE ? Component.translatable("emeraldstreet.terminal.all") : Component.literal(Long.toString(emeralds));
    }

    /** Opens on a tab, as a notice does for what it's about: Holdings for a margin call, the Card tab for a card someone else used. */
    void showTab(int tab) {
        if (tabs != null) {
            activityView = false;
            tabs.select(tab);
        }
    }

    @Override
    void ask() {
        if (tabs != null && tabs.selected() == ACCOUNT && activityView) {
            send(new TerminalAction.AskActivity());
        }
    }

    @Override
    void refresh(boolean shown) {
        if (tabs.selected() == BORROWING && !borrowing()) {
            tabs.select(ACCOUNT);
        }
        tabs.hide(BORROWING, !borrowing());
        tabs.refresh(shown);
        holdings.refresh(shown && tabs.selected() == HOLDINGS);
        boolean account = shown && tabs.selected() == ACCOUNT;
        if (!account) {
            activityView = false;
        }
        boolean showingActivity = account && activityView;
        activityScroller.refresh(showingActivity);
        amountButton.visible = account && !showingActivity;
        activityButton.visible = account && !showingActivity;
        withdrawButton.visible = account && !showingActivity;
        depositButton.visible = account && !showingActivity;
        amountButton.setMessage(amountLabel(AMOUNTS[amountIndex]));
        boolean card = shown && tabs.selected() == CARD;
        TerminalUpdate.Owing owing = state().tax().owing();
        if (!owing.cardActive() || !card) {
            picking = false;
        }
        // A card that's honoured shows itself, with its limit, and can be cancelled or replaced; Replace first picks the new one's look,
        // then orders it. With none, or a cancelled one, the look is picked for a new card.
        boolean showingCard = card && owing.cardActive() && !picking;
        cancelCardButton.visible = showingCard;
        limitButton.visible = showingCard;
        limitButton.setMessage(limitLabel(owing.card().use().perDay()));
        replaceCardButton.visible = card && owing.cardActive();
        replaceCardButton.active = !owing.cardOwed();
        replaceCardButton.setMessage(picking ? Component.translatable("emeraldstreet.bank.card.replace_for", Money.format(owing.cardFee()))
                : Component.translatable("emeraldstreet.bank.card.replace"));
        backButton.visible = (card && picking) || showingActivity;
        orderCardButton.visible = card && !owing.cardActive();
        designButton.visible = card && !showingCard;
        designButton.setMessage(designLabel(CardDesign.ALL.get(design())));
        if (showingActivity) {
            backButton.setWidth(fit(30, backButton.getMessage()));
        } else if (showingCard) {
            int[] w = spread(pageWidth(), KEY_GAP,
                    fit(44, limitButton.getMessage()),
                    fit(44, cancelCardButton.getMessage()),
                    fit(44, replaceCardButton.getMessage()));
            limitButton.setWidth(w[0]);
            cancelCardButton.setWidth(w[1]);
            replaceCardButton.setWidth(w[2]);
        } else if (card && picking) {
            int[] w = spread(pageWidth(), KEY_GAP,
                    fit(44, designButton.getMessage()),
                    fit(30, backButton.getMessage()),
                    fit(44, replaceCardButton.getMessage()));
            designButton.setWidth(w[0]);
            backButton.setWidth(w[1]);
            replaceCardButton.setWidth(w[2]);
        } else if (card) {
            int[] w = spread(pageWidth(), KEY_GAP,
                    fit(44, designButton.getMessage()),
                    fit(44, orderCardButton.getMessage()));
            designButton.setWidth(w[0]);
            orderCardButton.setWidth(w[1]);
        }
        rowFromLeft(left() + PADDING, barY(), BAR_HEIGHT, amountButton, activityButton, designButton, limitButton, showingActivity ? backButton : null);
        rowFromRight(left() + panelWidth() - PADDING, barY(), BAR_HEIGHT, withdrawButton, depositButton);
        rowFromRight(left() + panelWidth() - PADDING, barY(), BAR_HEIGHT, cancelCardButton, showingActivity ? null : backButton, replaceCardButton, orderCardButton);
    }

    @Override
    boolean escape() {
        if (activityView) {
            activityView = false;
            activityScroller.reset();
            refreshWidgets();
            narratePage();
            return true;
        }
        if (picking) {
            picking = false;
            designIndex = -1;
            refreshWidgets();
            narratePage();
            return true;
        }
        return false;
    }

    @Override
    void viewChanged() {
        if (!shown()) {
            activityView = false;
            picking = false;
            if (activityScroller != null) {
                activityScroller.reset();
            }
        }
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        extractBalance(graphics, left, top);
        tabs.draw(graphics);
        if (tabs.selected() == HOLDINGS) {
            holdings.extract(graphics, left, top, mouseX, mouseY);
            return;
        }
        int x = left + PADDING;
        Column column = new Column(graphics, font(), x, tabs.bottom() + 2, pageWidth());
        if (tabs.selected() == BORROWING) {
            extractBorrowing(graphics, column);
        } else if (tabs.selected() == CARD) {
            if (state().tax().owing().cardActive() && !picking) {
                extractOwnCard(graphics, x, tabs.bottom() + 4);
            } else {
                // The look picked, at the page's right, beside what's said about the card.
                cardPreview(graphics, CardDesign.ALL.get(design()), left + panelWidth() - PADDING - PREVIEW_WIDTH, tabs.bottom() + 4,
                        PREVIEW_WIDTH, PREVIEW_HEIGHT);
                extractCard(new Column(graphics, font(), x, tabs.bottom() + 2, pageWidth() - PREVIEW_WIDTH - 6));
            }
        } else if (activityView) {
            extractActivity(graphics, x, tabs.bottom());
        } else {
            extractAccount(graphics, column);
        }
    }

    @Override
    void scroll(int rows) {
        if (tabs.selected() == HOLDINGS) {
            holdings.scroll(rows);
        } else if (tabs.selected() == ACCOUNT && activityView && activityScroller != null) {
            activityScroller.scroll(rows);
        }
    }

    /** Recent cash movements on this account: day, what happened, and the signed amount. */
    private void extractActivity(GuiGraphicsExtractor graphics, int x, int y) {
        Table table = new Table(x, activityScroller.inner(), Cell.left(large() ? 56 : 48), Cell.left(0), Cell.right(large() ? 72 : 62));
        table.cell(graphics, font(), 0, y + 2, Component.translatable("emeraldstreet.bank.activity.day"), mutedColor());
        table.cell(graphics, font(), 1, y + 2, Component.translatable("emeraldstreet.bank.activity.entry"), mutedColor());
        table.cell(graphics, font(), 2, y + 2, Component.translatable("emeraldstreet.bank.activity.amount"), mutedColor());
        graphics.horizontalLine(x, left() + panelWidth() - PADDING - 1, y + 12, gridColor());
        activityScroller.begin(graphics);
        int rowY = activityScroller.top() + 1;
        TerminalActivity data = activity();
        if (data == null || data.entries().isEmpty()) {
            new Column(graphics, font(), x, rowY, activityScroller.inner())
                    .text(Component.translatable("emeraldstreet.bank.activity.empty"), mutedColor());
            activityScroller.end(graphics, rowY + LINE);
            return;
        }
        long today = dayOf(hour());
        for (TerminalActivity.Entry entry : data.entries()) {
            table.cell(graphics, font(), 0, rowY, dayHeading(entry.day(), today), mutedColor());
            table.cell(graphics, font(), 1, rowY, NewsText.activity(entry.kind(), entry.args()), textColor());
            table.cell(graphics, font(), 2, rowY, signedArrow(entry.cents()), changeColor(entry.cents()));
            rowY += LINE + 1;
        }
        activityScroller.end(graphics, rowY);
    }

    @Override
    boolean click(double mouseX, double mouseY) {
        return tabs.selected() == HOLDINGS && holdings.click(mouseX, mouseY);
    }

    @Override
    boolean showing(TerminalApp page) {
        return page == holdings && tabs != null && tabs.selected() == HOLDINGS;
    }

    /**
     * What the player is worth, what they can spend, and what they've banked: aligned rows with sub-lines indented under their total.
     * Worth is brokerage cash and stocks at today's prices, less what's borrowed; spendable is what could be withdrawn, which is also
     * what the card spends.
     */
    private void extractAccount(GuiGraphicsExtractor graphics, Column column) {
        TerminalUpdate state = state();
        long stocks = holdings();
        long cash = Math.max(0, state.balance());
        long borrowed = Math.max(0, -state.balance());
        long free = state.tax().owing().withdrawable();
        long heldBack = Math.max(0, state.balance() - free);
        long taxSetAside = Math.min(heldBack, Math.max(0, state.tax().owed()));
        int x = column.x();
        int width = Math.min(pageWidth(), large() ? 240 : 220);
        int y = column.y();
        y = figure(graphics, x, width, 0, y, Component.translatable("emeraldstreet.bank.worth"), Money.format(state.balance() + stocks),
                textColor(), textColor(), Component.translatable("emeraldstreet.help.net_worth"));
        y = figure(graphics, x, width, 6, y, Component.translatable("emeraldstreet.bank.cash"), Money.format(cash),
                mutedColor(), mutedColor(), null);
        y = figure(graphics, x, width, 6, y, Component.translatable("emeraldstreet.bank.stocks"), Money.format(stocks),
                mutedColor(), mutedColor(), null);
        if (borrowed > 0) {
            y = figure(graphics, x, width, 6, y, Component.translatable("emeraldstreet.bank.borrowed"), Money.format(-borrowed),
                    downColor(), downColor(), null);
        }
        y = figureRule(graphics, x, width, y);
        y = figure(graphics, x, width, 0, y, Component.translatable("emeraldstreet.bank.can_spend"), Money.format(free),
                textColor(), textColor(), Component.translatable("emeraldstreet.help.free_to_withdraw"));
        if (heldBack > 0) {
            y = figure(graphics, x, width, 6, y, Component.translatable("emeraldstreet.bank.held_back_line"), Money.format(heldBack),
                    mutedColor(), mutedColor(), Component.translatable("emeraldstreet.help.held_back"));
            if (taxSetAside > 0) {
                y = figure(graphics, x, width, 12, y, Component.translatable("emeraldstreet.bank.tax_set_aside_line"), Money.format(taxSetAside),
                        mutedColor(), mutedColor(), null);
            }
        }
        y = figureRule(graphics, x, width, y);
        y = figure(graphics, x, width, 0, y, Component.translatable("emeraldstreet.bank.realized_line"), signedArrow(state.realized()),
                mutedColor(), changeColor(state.realized()), help("realized"));
        if (state.tax().arrears() > 0) {
            column.gap(y - column.y() + 4).line(Component.translatable("emeraldstreet.bank.arrears"), downColor());
        }
    }

    private void extractCard(Column column) {
        TerminalUpdate.Owing owing = state().tax().owing();
        String fee = Money.format(owing.cardFee());
        if (owing.cardNumber() == 0) {
            column.text(Component.translatable("emeraldstreet.bank.card.none"), textColor())
                    .gap(4)
                    .text(Component.translatable("emeraldstreet.bank.card.fee", fee), mutedColor());
            return;
        }
        String digits = cardDigits(owing.cardNumber());
        if (owing.cardActive()) {
            // Picking the look of a replacement.
            column.line(Component.translatable("emeraldstreet.bank.card.replacing", digits), textColor())
                    .gap(4)
                    .text(Component.translatable("emeraldstreet.bank.card.replace_fee", fee), mutedColor());
            return;
        }
        column.line(Component.translatable("emeraldstreet.bank.card.cancelled", digits), downColor())
                .gap(4)
                .text(Component.translatable("emeraldstreet.bank.card.fee", fee), mutedColor());
    }

    /** How wide the card is drawn on the Card tab: as big as the page allows beside its figures. */
    private int cardWidth() {
        return large() ? 136 : 104;
    }

    private int cardHeight() {
        return cardWidth() * PREVIEW_HEIGHT / PREVIEW_WIDTH;
    }

    /**
     * The player's own card, drawn as it's held up ({@link ClubCardRenderer}) with their name and number; beside
     * it what it can spend, its daily limit and when it was last used, never by whom (the Inbox says that).
     */
    private void extractOwnCard(GuiGraphicsExtractor graphics, int x, int y) {
        TerminalUpdate.Owing owing = state().tax().owing();
        var player = net.minecraft.client.Minecraft.getInstance().player;
        com.github.poitchin.emeraldstreet.content.BankCard card = player == null ? null
                : new com.github.poitchin.emeraldstreet.content.BankCard(player.getUUID(), player.getName().getString(), owing.cardNumber(),
                owing.card().design());
        int width = cardWidth();
        int height = cardHeight();
        // The picture is square and a little wider than the card, so a corner tipped toward the reader isn't cut.
        int side = Math.round(width * 1.3F);
        int x0 = x + width / 2 - side / 2;
        int y0 = y + height / 2 - side / 2;
        if (card != null) {
            net.minecraft.client.Minecraft.getInstance().gameRenderer.gameRenderState().guiRenderState.addPicturesInPictureState(
                    new ClubCardRenderer.State(ClubCardRenderer.Kind.bank(card.design()), null,
                            Component.translatable("emeraldstreet.bank_card.bank").getString(), card.embossed(),
                            card.name().toUpperCase(java.util.Locale.ROOT), Component.empty(),
                            0.0F, 0.0F, x0, y0, x0 + side, y0 + side, width / 2.0F));
        }

        TerminalUpdate.CardInfo.Use use = owing.card().use();
        Column column = new Column(graphics, font(), x + width + 10, y - 2, pageWidth() - width - 10);
        column.line(Component.translatable("emeraldstreet.bank.card.active", cardDigits(owing.cardNumber())), textColor());
        if (owing.cardOwed()) {
            column.line(Component.translatable("emeraldstreet.bank.card.waiting"), mutedColor());
        }
        column.line(Component.translatable("emeraldstreet.bank.card.spends", Money.format(
                        Math.min(owing.withdrawable(), use.perDay() == 0 ? Long.MAX_VALUE
                                : Math.max(0, use.perDay() - use.spentToday()) * com.github.poitchin.emeraldstreet.market.Money.CENTS_PER_EMERALD))), textColor())
                .help(Component.translatable("emeraldstreet.help.card_spends"));
        column.line(use.perDay() == 0 ? Component.translatable("emeraldstreet.bank.card.no_limit")
                : Component.translatable("emeraldstreet.bank.card.limit", use.perDay(), use.spentToday()), mutedColor());
        column.line(use.hoursAgo() < 0 ? Component.translatable("emeraldstreet.bank.card.never_used")
                : Component.translatable(use.byOther() ? "emeraldstreet.bank.card.used_by_other" : "emeraldstreet.bank.card.used_by_you",
                ago(use.hoursAgo())), use.byOther() ? downColor() : mutedColor());
    }

    /** The last four digits on the player's own card with this number, as embossed on it. */
    private static String cardDigits(int number) {
        var player = net.minecraft.client.Minecraft.getInstance().player;
        return player == null ? "" : com.github.poitchin.emeraldstreet.content.BankCard.lastDigits(player.getUUID(), number);
    }

    private void extractBorrowing(GuiGraphicsExtractor graphics, Column column) {
        TerminalUpdate state = state();
        int level = marginLevel(state);
        int x = column.x();
        int width = Math.min(pageWidth(), large() ? 240 : 220);
        int y = column.y();
        y = figure(graphics, x, width, 0, y, Component.translatable("emeraldstreet.bank.borrowed"),
                Component.translatable("emeraldstreet.bank.of_limit", Money.format(state.borrowed()),
                        Money.format(state.tax().owing().trusted())).getString(),
                textColor(), textColor(), trustHelp("borrowed"));
        y = figure(graphics, x, width, 0, y, Component.translatable("emeraldstreet.bank.margin_line"), level + "%",
                textColor(), level < MARGIN_WARNING_PERCENT ? downColor() : textColor(), help("margin_level"));
        y = figure(graphics, x, width, 0, y, Component.translatable("emeraldstreet.bank.margin_call_line"), MARGIN_CALL_PERCENT + "%",
                mutedColor(), mutedColor(), null);
        graphics.horizontalLine(x, x + width - 1, y + 1, gridColor());
        column.gap(y - column.y() + 6)
                .text(Component.translatable("emeraldstreet.bank.interest"), mutedColor())
                .text(Component.translatable("emeraldstreet.bank.repaying"), mutedColor());
    }
}
