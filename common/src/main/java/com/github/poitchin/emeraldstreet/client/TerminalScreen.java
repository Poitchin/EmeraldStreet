package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalActivity;
import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import com.github.poitchin.emeraldstreet.network.TerminalNotice;
import com.github.poitchin.emeraldstreet.network.TerminalRankings;
import com.github.poitchin.emeraldstreet.network.TerminalStatement;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The trading screen. It holds no authority: every button sends a request and what it shows comes from the server's
 * latest {@link TerminalUpdate}. Everything it and its apps draw comes from {@link TerminalStyle}'s theme.
 *
 * <p>It's a desktop of apps, each a {@link TerminalApp} with its own widgets and page. This class keeps the packets the apps show,
 * the desktop, the heading, the status line and the maker's nameplate, and opens one app at a time.
 */
public class TerminalScreen extends Screen {
    private static final int APP_COLUMNS = 4;
    private static final int APP_GAP = 5;
    /** How long an answer shows on the status line, and how much of that it spends fading, in ticks. */
    private static final int STATUS_TICKS = 120;
    private static final int STATUS_FADE_TICKS = 30;
    /** The Market's fine print, which takes turns at the foot of its page, one every this many ticks. */
    private static final int DISCLAIMER_COUNT = 6;
    private static final int DISCLAIMER_TICKS = 240;
    /** The space between the nameplate's ends and the maker's name. */
    private static final int PLATE_MARGIN = 7;
    private static final int PLATE_HEIGHT = 9;
    /** The answers that mean an order was filled, which get the theme's stamp beside them. */
    private static final int STAMP_WIDTH = 26;
    private static final int STAMP_HEIGHT = 16;
    private static final Set<String> FILLED = TerminalSounds.FILLED;

    private TerminalUpdate state;
    private TerminalRankings rankings;
    private TerminalStatement statement;
    private TerminalActivity activity;
    private TerminalCompany company;
    private int age;
    /** The open app, or null on the desktop. */
    private App view;
    private Component status = Component.empty();
    private final NoticeStrip notices = NoticeStrip.INSTANCE;
    private boolean statusFilled;
    /** When the answer on the status line came, in the screen's ticks. */
    private int statusAge = -STATUS_TICKS;
    /** Where the desktop's summary starts, under its icons. */
    private int summaryTop;
    private final Map<App, Button> appButtons = new EnumMap<>(App.class);
    private Button homeButton;
    private Button settingsButton;
    private final Map<App, TerminalApp> apps = new EnumMap<>(App.class);
    /** What the open page said the last time it was drawn for the narrator, read with the screen's title. */
    private Component pageSaid = Component.empty();
    /** Whether the next frame should collect what the page says, which it does after the page or its contents change. */
    private boolean listening = true;
    /** The case round the screen: the opened Terminal's, plain or gilded, whatever the theme. */
    private TerminalCase terminalCase;
    private final MarketApp market;
    private final BankApp bank;
    private final FirmApp firm;

    public TerminalScreen(TerminalUpdate state) {
        super(Component.translatable("emeraldstreet.terminal.title"));
        this.state = state;
        this.terminalCase = TerminalCase.of(state.opens());
        for (App app : App.values()) {
            apps.put(app, app.make.apply(this));
        }
        market = (MarketApp) apps.get(App.MARKET);
        bank = (BankApp) apps.get(App.BANK);
        firm = (FirmApp) apps.get(App.FIRM);
        // A player with no account on this server sees only the account agreement, which opens one when they agree and leads on to the
        // Prospectus. Otherwise the first Terminal a player opens starts with the Prospectus, which this computer keeps.
        if (!state.desk().signed()) {
            view = App.AGREEMENT;
        } else if (!ClientPrefs.prospectusSeen()) {
            view = App.PROSPECTUS;
            ClientPrefs.markProspectusSeen();
        }
    }

    public TerminalUpdate state() {
        return state;
    }

    public TerminalRankings rankings() {
        return rankings;
    }

    public void applyRankings(TerminalRankings rankings) {
        boolean first = this.rankings == null;
        this.rankings = rankings;
        if (first && view == App.RANKINGS) {
            listening = true;
        }
        refreshWidgets();
    }

    public TerminalCompany company() {
        return company;
    }

    public void applyCompany(TerminalCompany company) {
        boolean first = this.company == null;
        this.company = company;
        if (first && view == App.FIRM) {
            listening = true;
        }
        refreshWidgets();
    }

    public TerminalStatement statement() {
        return statement;
    }

    public void applyStatement(TerminalStatement statement) {
        boolean first = this.statement == null;
        this.statement = statement;
        if (first && view == App.NEWS) {
            listening = true;
        }
        // The News app's Details key shows only once there's a statement to detail.
        refreshWidgets();
    }

    public TerminalActivity activity() {
        return activity;
    }

    public void applyActivity(TerminalActivity activity) {
        boolean first = this.activity == null;
        this.activity = activity;
        if (first && view == App.BANK) {
            listening = true;
        }
        refreshWidgets();
    }

    public void apply(TerminalUpdate update) {
        // Only when the server says so: when every viewer asked after every trade anyone made, each trade cost a second round trip per viewer.
        if (view != null && update.refresh()) {
            apps.get(view).ask();
        }
        // Companies can come and go while the screen is open, and the selection should stay with the same one.
        String ticker = market.selectedTicker();
        if (update.opening()) {
            terminalCase = TerminalCase.of(update.opens());
        }
        state = update;
        market.reselect(ticker);
        market.scroll(0);
        if (!update.status().isEmpty()) {
            status = com.github.poitchin.emeraldstreet.network.NewsText.status(update.status(), update.statusArgs());
            statusFilled = FILLED.contains(update.status());
            TerminalSounds.answered(TerminalApp.lastSent, update.status());
            TerminalApp.lastSent = null;
            statusAge = age;
            listening = true;
        }
        refreshWidgets();
    }

    /** Opens an app, or the desktop for null. */
    void setView(App view) {
        this.view = view;
        setFocused(null);
        apps.values().forEach(TerminalApp::viewChanged);
        if (view != null) {
            apps.get(view).ask();
        }
        refreshWidgets();
        listening = true;
    }

    /** Triggers screen-reader collection on the next rendered frame after an intra-page view change. */
    void narratePage() {
        listening = true;
    }

    /** Lays every page out again, keeping the open app and its tab, e.g. after the panel's size is chosen on the Settings page. */
    public void relayout() {
        rebuildWidgets();
    }

    /** Opens the Market app on this company, as clicking a headline about it does. Nothing for a company no longer listed. */
    void showCompany(String ticker) {
        if (market.show(ticker)) {
            setView(App.MARKET);
        }
    }

    /** Whether this app, or this page of the open app, is on screen. */
    boolean isOpen(TerminalApp app) {
        return view != null && (apps.get(view) == app || apps.get(view).showing(app));
    }

    /** Whether the Inbox is on screen, which already shows every incoming notice at the top of its list. */
    boolean showingInbox() {
        return view == App.INBOX;
    }

    /** Opens an app on one of its tabs, as a notice in the Inbox does for what it's about: a Firm's tab, the Bank's Holdings or Card. */
    void open(App app, int tab) {
        if (app == App.FIRM) {
            firm.showTab(tab);
        } else if (app == App.BANK) {
            bank.showTab(tab);
        }
        setView(app);
    }

    Font font() {
        return font;
    }

    int left() {
        return (width - panelWidth()) / 2;
    }

    /** The panel with its bezel above and its footer below sits in the middle of the screen. */
    int top() {
        return Math.max(BEZEL_OUTSIDE, (height - panelHeight() - BEZEL_OUTSIDE - FOOTER_HEIGHT) / 2 + BEZEL_OUTSIDE);
    }

    /** Where the Home button starts, which the Market app's open or closed sign sits left of. */
    int homeX() {
        return homeButton.getX();
    }

    <T extends GuiEventListener & Renderable & NarratableEntry> T add(T widget) {
        return addRenderableWidget(widget);
    }

    @Override
    protected void init() {
        fitPanel(width, height);
        int x = left() + PADDING;
        int y = top() + CONTENT_TOP;
        appButtons.clear();
        List<App> tiles = java.util.Arrays.stream(App.values()).filter(app -> app.tile).toList();
        // The compact panel closes the icons up a little, so that the longest name ("Boardroom") stays inside its key.
        int gap = large() ? APP_GAP : 3;
        int appWidth = Math.min(64, (pageWidth() - (APP_COLUMNS - 1) * gap) / APP_COLUMNS);
        int appHeight = large() ? 50 : 42;
        int rows = (tiles.size() + APP_COLUMNS - 1) / APP_COLUMNS;
        summaryTop = y + 2 + rows * (appHeight + APP_GAP) + 2;
        for (int i = 0; i < tiles.size(); i++) {
            App app = tiles.get(i);
            int appX = left() + (panelWidth() - APP_COLUMNS * appWidth - (APP_COLUMNS - 1) * gap) / 2 + i % APP_COLUMNS * (appWidth + gap);
            int appY = y + 2 + i / APP_COLUMNS * (appHeight + APP_GAP);
            // The name is the icon's message for narration and accessibility.
            // Each icon has the number key that opens it in its corner, and is read with its badge: how many things in it wait for an answer, or are new.
            appButtons.put(app, addRenderableWidget(button(Component.translatable("emeraldstreet.terminal." + app.label), b -> setView(app))
                    .bounds(appX, appY, appWidth, appHeight).kind(ThemedButton.Kind.TILE).icon("icon/" + app.icon).corner(numberOf(i))
                    .narrate(() -> app.badge(state.desk()) > 0 ? Component.translatable(app == App.INBOX ? "emeraldstreet.narration.unread" : "emeraldstreet.narration.badge", app.badge(state.desk()))
                            : Component.empty()).build()));
        }
        Component home = Component.translatable("emeraldstreet.terminal.home");
        int homeWidth = Math.max(40, font.width(home) + 21);
        homeButton = addRenderableWidget(button(home, b -> setView(null))
                .bounds(left() + panelWidth() - PADDING - homeWidth, top() + 5, homeWidth, TerminalApp.TAB_HEIGHT).icon("icon/home_small").build());
        // Settings sit where Home is, on the desktop, which has no Home.
        Component settings = Component.translatable("emeraldstreet.terminal." + App.SETTINGS.label);
        int settingsWidth = Math.max(58, font.width(settings) + 21);
        settingsButton = addRenderableWidget(button(settings, b -> setView(App.SETTINGS))
                .bounds(left() + panelWidth() - PADDING - settingsWidth, top() + 5, settingsWidth, TerminalApp.TAB_HEIGHT).icon("icon/settings_small").build());
        for (TerminalApp app : apps.values()) {
            app.init(x, y);
        }
        refreshWidgets();
        listening = true;
    }

    void refreshWidgets() {
        if (homeButton == null) {
            return;
        }
        for (Button app : appButtons.values()) {
            app.visible = view == null;
        }
        // The agreement is all a player without an account can see, so it has no way back to a desktop.
        homeButton.visible = view != null && view != App.AGREEMENT;
        settingsButton.visible = view == null;
        apps.forEach((app, screen) -> screen.refresh(app == view));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        TerminalNotice notice = notices.shown();
        if (notice != null && !answering(0) && NoticeStrip.contains(left(), top(), event.x(), event.y())) {
            // As the Inbox does: where it's answered, or the Inbox itself for one that only tells.
            InboxApp.Place place = InboxApp.answeredIn(notice.key());
            notices.dismiss();
            TerminalApp.send(new TerminalAction.ReadNotice(notice.key(), notice.args()));
            if (place == null) {
                setView(App.INBOX);
            } else {
                open(place.app(), place.tab());
            }
            return true;
        }
        return view != null && apps.get(view).click(event.x(), event.y());
    }

    /**
     * Escape goes back to the desktop from an app, unless the app has a use for it first, and closes the Terminal from the desktop. On the desktop, the number keys open the icon
     * with that number, unless a text box is being typed in.
     */
    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE && view != null) {
            if (!apps.get(view).escape()) {
                setView(null);
            }
            return true;
        }
        if (view == null && !(getFocused() instanceof EditBox)) {
            int number = numberKey(event.key());
            List<App> tiles = java.util.Arrays.stream(App.values()).filter(app -> app.tile).toList();
            if (number >= 1 && number <= tiles.size()) {
                setView(tiles.get(number - 1));
                return true;
            }
        }
        return super.keyPressed(event);
    }

    /**
     * The number on a number key, on the row above the letters or the keypad, or -1 for any other key. The 0 key opens the tenth icon,
     * as it sits after the 9.
     */
    private static int numberKey(int key) {
        if (key >= InputConstants.KEY_1 && key <= InputConstants.KEY_9) {
            return key - InputConstants.KEY_1 + 1;
        }
        if (key >= InputConstants.KEY_NUMPAD1 && key <= InputConstants.KEY_NUMPAD9) {
            return key - InputConstants.KEY_NUMPAD1 + 1;
        }
        if (key == InputConstants.KEY_0 || key == InputConstants.KEY_NUMPAD0) {
            return 10;
        }
        return -1;
    }

    /** The number key that opens the icon at this index, as its corner and the Prospectus show it: 1 to 9, then 0. */
    static String numberOf(int index) {
        return Integer.toString((index + 1) % 10);
    }

    /** The screen's title, the app open, and what its page says, so that the narrator reads the page as well as the key in focus. */
    @Override
    public Component getNarrationMessage() {
        Component heading = view == null ? title : title.copy().append(" / ").append(Component.translatable("emeraldstreet.terminal." + view.label));
        return pageSaid.getString().isEmpty() ? heading : Component.translatable("emeraldstreet.narration.page", heading, pageSaid);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int rows = scrollY > 0 ? -1 : scrollY < 0 ? 1 : 0;
        if (view != null) {
            TerminalApp.mouse((int) mouseX, (int) mouseY);
            apps.get(view).scroll(rows);
        }
        return true;
    }

    @Override
    public void tick() {
        age++;
        boolean hovered = NoticeStrip.contains(left(), top(), TerminalApp.mouseX(), TerminalApp.mouseY());
        if (notices.tick(answering(0) || notices.shown() != null && hovered)) {
            listening = true;
        }
    }

    @Override
    public boolean isPauseScreen() {
        // The market waits for nobody, and on a server pausing would mean nothing anyway.
        return false;
    }

    @Override
    public void removed() {
        // Put away whatever was already on screen so reopening later doesn't flash a half-faded notice; anything that arrives while closed still queues.
        notices.dismiss();
        TerminalApp.send(new TerminalAction.Close());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int left = left();
        int top = top();
        panel(graphics, terminalCase, left, top);

        Component heading = view == null ? title : title.copy().append(" / ").append(Component.translatable("emeraldstreet.terminal." + view.label));
        graphics.text(font, heading, left + PADDING, top + PADDING, textColor(), theme().shadow());
        TerminalApp.mouse(mouseX, mouseY);
        boolean listen = listening;
        if (listen) {
            startSpeaking();
        }
        if (view == null) {
            extractHome(graphics, left, top);
        } else {
            apps.get(view).extract(graphics, left, top, mouseX, mouseY);
        }
        extractStatus(graphics, left, top, mouseX, mouseY, partialTick);
        if (listen) {
            listening = false;
            pageSaid = said(stopSpeaking());
            scheduleNarration();
        }
        extractNameplate(graphics, left, top + panelHeight() + BEZEL_OUTSIDE);

        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        if (view == null) {
            // Over the icons: how many things wait for an answer in each.
            appButtons.forEach((app, button) -> badge(graphics, font, button.getX() + button.getWidth(), button.getY(), app.badge(state.desk())));
        } else {
            apps.get(view).extractOver(graphics);
        }
        scanlines(graphics, left, top, age + partialTick);
    }

    /** What a page said, as one text for the narrator: its pieces in the order drawn, with arrows read as words. */
    private static Component said(List<Component> pieces) {
        StringBuilder text = new StringBuilder();
        for (Component piece : pieces) {
            if (!text.isEmpty()) {
                text.append(". ");
            }
            text.append(forNarrator(piece).getString());
        }
        return Component.literal(text.toString());
    }

    private float statusOpacity(float partialTick) {
        float shown = age - statusAge + partialTick;
        return status.getString().isEmpty() ? 0 : Math.clamp((STATUS_TICKS - shown) / STATUS_FADE_TICKS, 0, 1);
    }

    /** Whether an answer is on the status line. Text any fainter would be drawn solid, so it stops a little before nothing. */
    private boolean answering(float partialTick) {
        return statusOpacity(partialTick) >= 0.05F;
    }

    /**
     * The answer to the last request, for a few seconds, then fading away, so that an old answer never sits under a page it isn't about.
     * An answer about money is kept in the Inbox too, by the server. With no answer to show, the line is the notices'.
     */
    private void extractStatus(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY, float partialTick) {
        float opacity = statusOpacity(partialTick);
        if (view == App.MARKET) {
            extractFinePrint(graphics, left, top, 1 - Math.max(opacity, notices.opacity(partialTick)));
        }
        if (!answering(partialTick)) {
            notices.extract(graphics, font, left, top, mouseX, mouseY, partialTick);
            return;
        }
        int statusWidth = pageWidth();
        int rule = top + pageBottom();
        graphics.horizontalLine(left + PADDING, left + panelWidth() - PADDING - 1, rule, faded(gridColor(), opacity));
        if (statusFilled) {
            // A filled order is stamped at the end of the line, in the theme's own way, centred in the strip like a notice icon.
            statusWidth -= STAMP_WIDTH + 4;
            blit(graphics, "stamp", left + panelWidth() - PADDING - STAMP_WIDTH, rule + STATUS_TEXT, STAMP_WIDTH, STAMP_HEIGHT, opacity);
        }
        List<net.minecraft.util.FormattedCharSequence> lines = font.split(status, statusWidth);
        int textY = statusLineY(rule, lines.size());
        for (int i = 0; i < Math.min(2, lines.size()); i++) {
            graphics.text(font, lines.get(i), left + PADDING, textY + i * 9, faded(textColor(), opacity), theme().shadow());
        }
        speak(status);
    }

    /**
     * The legal department's fine print, at the foot of the Market's page where the status line goes, making way while an answer shows.
     * It starts with past performance each time the Terminal opens.
     */
    private void extractFinePrint(GuiGraphicsExtractor graphics, int left, int top, float opacity) {
        if (opacity < 0.05F) {
            return;
        }
        Component line = Component.translatable("emeraldstreet.disclaimer." + age / DISCLAIMER_TICKS % DISCLAIMER_COUNT);
        int y = statusLineY(top + pageBottom(), 1);
        ThemedButton.slide(graphics, font, line, left + PADDING, y, pageWidth(), faded(mutedColor(), opacity));
    }

    /**
     * The chin under the panel is the Terminal's case, not its screen, so nothing on it changes with the page or the theme: only the
     * maker's name, on a plate in the middle. The maker is Redstone Dynamics, which sells the gilded Terminal in the Shop, in capitals as if stamped.
     */
    private void extractNameplate(GuiGraphicsExtractor graphics, int left, int y) {
        blit(graphics, terminalCase, "footer", left - BEZEL_OUTSIDE, y, panelWidth() + 2 * BEZEL_OUTSIDE, 11);
        Component maker = Component.literal(Component.translatable("emeraldstreet.company.reds").getString().toUpperCase(java.util.Locale.ROOT));
        int nameWidth = font.width(maker) - 1;
        int plateWidth = nameWidth + 2 * PLATE_MARGIN;
        int plateX = left + (panelWidth() - plateWidth) / 2;
        blit(graphics, terminalCase, "plate", plateX, y + 1, plateWidth, PLATE_HEIGHT);
        graphics.text(font, maker, plateX + PLATE_MARGIN, y + 2, terminalCase.maker(), false);
    }

    /**
     * The desktop: one icon per app, and a glance at where things stand: net worth and how it moved today, whether the market is open and
     * when that changes, the next report, the latest headline, and what's held and ordered. What's new or waits for an answer is the icons' badges.
     */
    private void extractHome(GuiGraphicsExtractor graphics, int left, int top) {
        int x = left + PADDING;
        TerminalApp.Column column = new TerminalApp.Column(graphics, font, x, summaryTop, pageWidth()).rule();
        long gain = market.dayGain();
        Component today = Component.translatable("emeraldstreet.home.today", signedArrow(gain));
        TerminalApp.Table worthRow = new TerminalApp.Table(x, pageWidth(), TerminalApp.Cell.left(0), TerminalApp.Cell.right(font.width(today)));
        worthRow.cell(graphics, font, 0, column.y(), Component.translatable("emeraldstreet.portfolio.net_worth", Money.format(state.balance() + market.holdings())), textColor());
        worthRow.cell(graphics, font, 1, column.y(), today, changeColor(gain));
        column.gap(LINE);
        Component bell = Component.translatable(state.marketOpen() ? "emeraldstreet.home.open" : "emeraldstreet.home.closed",
                duration(state.desk().toBell()));
        column.line(bell, state.marketOpen() ? upColor() : mutedColor());
        state.quotes().stream().filter(quote -> !quote.listed().exists()).min(java.util.Comparator.comparingLong(TerminalUpdate.Quote::hoursToReport))
                .ifPresent(next -> column.line(Component.translatable("emeraldstreet.terminal.report_next", market.companyName(next.ticker()),
                        reportTime(next.hoursToReport())), mutedColor()));
        Component greeting = greeting();
        if (state.news().isEmpty()) {
            column.line(Component.translatable("emeraldstreet.terminal.no_news"), mutedColor());
        } else {
            TerminalUpdate.Headline latest = state.news().getFirst();
            Component line = Component.translatable("emeraldstreet.home.latest", market.when(latest.hoursAgo()), markedHeadline(latest));
            int availForLatest = top + pageBottom() - column.y() - LINE - (greeting != null ? LINE : 0);
            // The large panel wraps the headline when it fits above the summary and greeting without reaching the status strip.
            if (large() && TerminalApp.Column.height(font, line, pageWidth()) <= availForLatest) {
                column.text(line, newsColor(latest));
            } else {
                column.line(line, newsColor(latest));
            }
        }
        column.line(Component.translatable("emeraldstreet.terminal.home_summary", market.positions().size(), state.orders().size()), mutedColor());
        if (greeting != null) {
            column.line(greeting, mutedColor());
        }
    }

    /**
     * How the Terminal greets a player in the suit, a member of the Emerald Club, or both: only words, from what this client
     * already knows, the jacket on its own player and the club's members it was sent. Null for everyone else.
     */
    public @org.jspecify.annotations.Nullable Component greeting() {
        net.minecraft.world.entity.player.Player player = minecraft == null ? null : minecraft.player;
        if (player == null) {
            return null;
        }
        boolean suited = player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(com.github.poitchin.emeraldstreet.content.ModContent.suitJacket());
        boolean member = com.github.poitchin.emeraldstreet.content.ClubMark.memberOnClient(player.getUUID());
        return suited && member ? Component.translatable("emeraldstreet.home.greet_both")
                : suited ? Component.translatable("emeraldstreet.home.greet_suit")
                : member ? Component.translatable("emeraldstreet.home.greet_club") : null;
    }

    /** The desktop's icons, in order, and the app each opens. */
    enum App {
        MARKET("tab_market", "market", MarketApp::new),
        /** Everything the account is worth: its money, its holdings, borrowing and the bank card. */
        BANK("tab_bank", "bank", BankApp::new),
        NEWS("tab_news", "news", NewsApp::new),
        RANKINGS("tab_rankings", "rankings", RankingsApp::new),
        /** The company: its overview, its decisions, its staff, people for hire and rivals' staff, each a tab. */
        FIRM("tab_company", "firm", FirmApp::new),
        MINISTRY("tab_ministry", "ministry", MinistryApp::new),
        INBOX("tab_inbox", "inbox", InboxApp::new),
        SHOP("tab_shop", "shop", ShopApp::new),
        /** Reached from a key on the desktop, not an icon. */
        SETTINGS("tab_settings", "settings", SettingsApp::new, false),
        /** The guide a player is given the first time they open a Terminal, and can read again from Settings. */
        PROSPECTUS("tab_prospectus", "prospectus", ProspectusApp::new, false),
        /** All a Terminal shows a player with no account on this server, until they agree to it; it leads on to the Prospectus. */
        AGREEMENT("tab_agreement", "agreement", AgreementApp::new, false);

        final String label;
        /** The icon's sprite in the theme's {@code icon} folder, and the app's ID for its badge. */
        final String icon;
        /** How many things wait for an answer in the app: the Firm's counts those in its Boardroom and its staff too. */
        int badge(TerminalUpdate.Desk desk) {
            return this == FIRM ? desk.badge(icon) + desk.badge(FirmApp.DECISIONS_BADGE) + desk.badge(FirmApp.STAFF_BADGE) : desk.badge(icon);
        }

        final Function<TerminalScreen, TerminalApp> make;
        /** Whether it has an icon on the desktop. */
        final boolean tile;

        App(String label, String icon, Function<TerminalScreen, TerminalApp> make) {
            this(label, icon, make, true);
        }

        App(String label, String icon, Function<TerminalScreen, TerminalApp> make, boolean tile) {
            this.label = label;
            this.icon = icon;
            this.make = make;
            this.tile = tile;
        }
    }
}
