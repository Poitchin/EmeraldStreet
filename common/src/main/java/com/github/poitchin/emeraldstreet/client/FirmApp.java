package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Growth;
import com.github.poitchin.emeraldstreet.market.Listing;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.PlayerCompany;
import com.github.poitchin.emeraldstreet.market.Staff;
import com.github.poitchin.emeraldstreet.market.Treasury;
import com.github.poitchin.emeraldstreet.market.Venture;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The Firm app: founding a company, and then everything about running it, a tab each. The Overview has its vault, funding, profit,
 * growth, listing and staff at a glance; Decisions are the owner's as head of the company ({@link BoardroomApp}); Staff, For hire and
 * Rivals are people, a list and a page each ({@link HiringApp}). Before there's a company there's only the founding form, with no tabs.
 */
final class FirmApp extends TerminalApp {
    static final int OVERVIEW = 0;
    static final int DECISIONS = 1;
    static final int STAFF = 2;
    static final int FOR_HIRE = 3;
    static final int RIVALS = 4;
    /** The server's badges for what waits on the Decisions tab and the Staff tab, which the Firm's icon adds up. */
    static final String DECISIONS_BADGE = "boardroom";
    static final String STAFF_BADGE = "hiring";
    private static final int PERSON_ROW_HEIGHT = 11;
    /** The most staff rows a page can have, whatever its size. The list scrolls past them. */
    private static final int MAX_STAFF_ROWS = 16;
    /** Where the Overview puts its row of growing and listing keys, and its staff list, under its four lines of figures. */
    private static final int KEYS_TOP = 45;
    private static final int STAFF_TOP = 65;
    /** Row offsets inside the Listing / Shares sub-view, below {@code pageTop}. */
    private static final int LISTING_PRE_Y = 24;
    private static final int LISTING_ROW1_Y = 54;
    private static final int LISTING_ROW2_Y = 83;
    private final BoardroomApp boardroom;
    private final HiringApp hiring;
    private Tabs tabs;
    /** Where the Overview starts, under the tabs, and the founding form, which has none. */
    private int pageTop;
    private int formY;
    private int businessIndex;

    /** Whether the founding form asks the Ministry to lend all but the deposit. */
    private boolean borrowing;

    /** Premiums an owner can ask for new shares, in percent, cycled by one button. */
    private static final int[] PREMIUMS = {0, 10, 25, 50, 100, 200};
    private int premiumIndex;

    /** Founder's carries an owner can list with, in percent. Once listed, the button only lowers it. */
    private static final int[] CARRIES = {0, 5, 10, 20};
    private int carryIndex;
    /** Automatic payday dividend policy percentages cycled by one button. */
    private static final int[] PAYOUTS = com.github.poitchin.emeraldstreet.market.Listing.PAYOUT_PERCENTS;
    private int payoutIndex;
    /** Whether the Overview is showing the in-app Listing / Shares sub-view. */
    private boolean listingView;
    /** Whether the Overview is showing the in-app Weekly Breakdown sub-view. */
    private boolean reportView;
    private EditBox tickerBox;
    private EditBox founderSellQtyBox;
    private EditBox founderSellPriceBox;

    /** Emeralds to grow by, or empty for all the spare money. */
    private EditBox growBox;
    private Button reportButton;
    private Button sharesButton;
    private Button backButton;
    private Button offeringButton;
    private Button payoutButton;
    private Button buybackButton;
    private Button founderSellButton;
    private Button premiumButton;
    private Button carryButton;
    private Button listButton;
    private Button takePrivateButton;
    private Button growButton;
    private Button borrowButton;
    /** Emeralds moved into the vault per click of Fund. */
    private static final long[] FUND_AMOUNTS = {64, 256, 1024, 4096};
    private int fundAmountIndex;
    private boolean closeArmed;
    private boolean takePrivateArmed;
    private boolean carryArmed;
    private boolean payoutCutArmed;
    private final List<AbstractWidget> foundWidgets = new ArrayList<>();
    private final List<AbstractWidget> companyWidgets = new ArrayList<>();
    private final List<AbstractWidget> listingWidgets = new ArrayList<>();
    private final List<Button> staffButtons = new ArrayList<>();
    private Button businessButton;
    private Button foundButton;
    private Button fundAmountButton;
    private Button fundButton;
    private Button profitButton;
    private EditBox nameBox;
    private Button suggestButton;
    /** Draws suggested names; nothing of it is saved or sent. */
    private final Random names = new Random();
    private Button closeCompanyButton;
    /** How many staff rows fit the panel, and how far the list is scrolled. */
    private int staffRows;
    private int staffOffset;
    private Button staffUp;
    private Button staffDown;
    private Scroller reportScroller;

    FirmApp(TerminalScreen screen) {
        super(screen);
        boardroom = new BoardroomApp(screen);
        hiring = new HiringApp(screen);
    }

    @Override
    void init(int x, int y) {
        // The screen is laid out again whenever the window changes size, which keeps the tab showing.
        int showing = tabs == null ? OVERVIEW : tabs.selected();
        tabs = new Tabs(x, y, pageWidth(), page -> turnTo(page), Component.translatable("emeraldstreet.company.overview"),
                Component.translatable("emeraldstreet.company.decisions"), Component.translatable("emeraldstreet.company.your_staff"),
                Component.translatable("emeraldstreet.company.for_hire"), Component.translatable("emeraldstreet.company.rivals"));
        tabs.select(showing);
        pageTop = tabs.bottom();
        initCompanyWidgets(x, y);
        boardroom.init(x, pageTop);
        hiring.init(x, pageTop);
    }

    /** A tab was clicked: the people tabs start at the top of their list, with nobody chosen. */
    private void turnTo(int page) {
        listingView = false;
        reportView = false;
        takePrivateArmed = false;
        carryArmed = false;
        payoutCutArmed = false;
        reportScroller.reset();
        boardroom.resetScroll();
        if (page >= STAFF) {
            hiring.setHiringPage(page - STAFF);
        }
        refreshWidgets();
    }

    /** Opens on a tab, as a notice in the Inbox does, keeping whoever was chosen. */
    void showTab(int page) {
        listingView = false;
        reportView = false;
        takePrivateArmed = false;
        carryArmed = false;
        payoutCutArmed = false;
        reportScroller.reset();
        boardroom.resetScroll();
        tabs.select(page);
        if (page >= STAFF) {
            hiring.showPage(page - STAFF);
            hiring.resetDetail();
        }
    }

    @Override
    boolean showing(TerminalApp page) {
        int tab = tabs == null ? OVERVIEW : tabs.selected();
        return running() && (page == boardroom && tab == DECISIONS || page == hiring && tab >= STAFF);
    }

    @Override
    boolean hasBar() {
        return !showing(boardroom);
    }

    private boolean running() {
        return company() != null && company().hasCompany();
    }

    @Override
    void refresh(boolean shown) {
        boolean showing = shown && company() != null;
        boolean founding = showing && company().enabled() && !company().hasCompany();
        boolean running = showing && company().hasCompany();
        if (!running) {
            listingView = false;
            reportView = false;
        }
        tabs.refresh(running);
        boolean onOverviewTab = running && tabs.selected() == OVERVIEW;
        if (!onOverviewTab) {
            listingView = false;
            reportView = false;
        }
        boolean overview = onOverviewTab && !listingView && !reportView;
        boolean inListing = onOverviewTab && listingView;
        boolean inReport = onOverviewTab && reportView;
        hiring.showPage(Math.max(0, tabs.selected() - STAFF));
        boardroom.refresh(running && tabs.selected() == DECISIONS);
        tabs.reserveRight(boardroom.reservedTabRight());
        hiring.refresh(running && tabs.selected() >= STAFF);
        for (AbstractWidget widget : foundWidgets) {
            widget.visible = founding;
        }
        for (AbstractWidget widget : companyWidgets) {
            widget.visible = overview;
        }
        for (AbstractWidget widget : listingWidgets) {
            widget.visible = false;
        }
        BusinessType type = BusinessType.ALL.get(businessIndex);
        businessButton.setMessage(Component.translatable("emeraldstreet.company.type", Component.translatable("emeraldstreet.business." + type.id())));
        borrowButton.setMessage(Component.translatable(borrowing ? "emeraldstreet.company.borrow_yes" : "emeraldstreet.company.borrow_no"));
        foundButton.active = !borrowing || canBorrow(type);
        int staffCount = overview ? company().staff().size() : 0;
        staffOffset = Math.clamp(staffOffset, 0, Math.max(0, staffCount - staffRows));
        for (int i = 0; i < staffButtons.size(); i++) {
            Button staff = staffButtons.get(i);
            int index = staffOffset + i;
            staff.visible = overview && i < staffRows && index < staffCount;
            if (staff.visible) {
                TerminalCompany.PersonView person = company().staff().get(index);
                staff.setMessage(Component.translatable("emeraldstreet.company.staff_line", hiring.personLine(person, false), Money.format(person.pay()), staffPulse(person)));
            }
        }
        staffUp.visible = overview && staffCount > staffRows;
        // The rows take the scroll bar's room while there's nothing to scroll.
        int rowWidth = staffUp.visible ? pageWidth() - SCROLL_BAR - 2 : pageWidth();
        staffButtons.forEach(row -> row.setWidth(rowWidth));
        staffDown.visible = staffUp.visible;
        staffUp.active = staffOffset > 0;
        staffDown.active = staffOffset < staffCount - staffRows;
        closeCompanyButton.setMessage(Component.translatable(closeArmed ? "emeraldstreet.company.close_confirm" : "emeraldstreet.company.close"));
        fundAmountButton.setMessage(Component.literal(Long.toString(FUND_AMOUNTS[fundAmountIndex])));
        ((ThemedButton) fundButton).setHelp(Component.translatable("emeraldstreet.company.fund_help", FUND_AMOUNTS[fundAmountIndex]));
        boolean inReceivership = company() != null && company().listingView().inReceivership();
        profitButton.active = !inReceivership;
        ((ThemedButton) profitButton).setHelp(inReceivership
                ? Component.translatable("emeraldstreet.status.in_receivership")
                : Glossary.TAKE_PROFIT.help());
        if (overview) {
            Component[] fundSizes = java.util.Arrays.stream(FUND_AMOUNTS)
                    .mapToObj(a -> (Component) Component.literal(Long.toString(a))).toArray(Component[]::new);
            int[] barWidths = spread(pageWidth() - KEY_GAP, KEY_GAP,
                    fit(44, closeCompanyButton.getMessage()),
                    fit(24, fundSizes),
                    fit(32, fundButton.getMessage()),
                    fit(44, profitButton.getMessage()));
            closeCompanyButton.setWidth(barWidths[0]);
            fundAmountButton.setWidth(barWidths[1]);
            fundButton.setWidth(barWidths[2]);
            profitButton.setWidth(barWidths[3]);
        }
        // The bar along the foot: closing at the left, away from the rest, and what the owner does most at the right.
        rowFromLeft(left() + PADDING, barY(), BAR_HEIGHT, closeCompanyButton);
        rowFromRight(left() + panelWidth() - PADDING, barY(), BAR_HEIGHT, fundAmountButton, fundButton, profitButton);
        rowFromRight(left() + panelWidth() - PADDING, barY(), BAR_HEIGHT, foundButton);

        boolean listed = onOverviewTab && company().listed();
        // A startup is never listed: the exchange won't take a company that has never turned a profit.
        boolean listable = onOverviewTab && !company().listed() && company().loan() == 0 && !company().startup().exists();
        if (!listed || !inListing) {
            takePrivateArmed = false;
            carryArmed = false;
            payoutCutArmed = false;
        }
        boolean startup = overview && company().startup().exists();
        boolean showShares = overview && (listed || !startup);
        sharesButton.visible = showShares;
        sharesButton.active = listed || listable;
        ((ThemedButton) sharesButton).setHelp(showShares && !listed && !listable
                ? Component.translatable("emeraldstreet.status.loan_unpaid") : null);
        reportButton.visible = overview;
        if (overview) {
            int x = left() + PADDING;
            int maxRight = left() + panelWidth() - PADDING;
            Component reportLabel = Component.translatable("emeraldstreet.company.report_menu");
            reportButton.setMessage(reportLabel);
            int boxWant = 40;
            int growWant = fit(34, growButton.getMessage());
            int reportWant = fit(48, reportLabel);
            if (showShares) {
                Component sharesLabel = Component.translatable(listed ? "emeraldstreet.company.shares_menu" : "emeraldstreet.company.go_public");
                sharesButton.setMessage(sharesLabel);
                int sharesWant = fit(56, sharesLabel);
                int[] w = spread(pageWidth(), KEY_GAP, boxWant, growWant, reportWant, sharesWant);
                growBox.setX(x);
                growBox.setWidth(w[0]);
                growButton.setX(x + w[0] + 2);
                growButton.setWidth(w[1]);
                sharesButton.setWidth(w[3]);
                sharesButton.setX(maxRight - w[3]);
                reportButton.setWidth(w[2]);
                reportButton.setX(sharesButton.getX() - KEY_GAP - w[2]);
            } else if (startup) {
                int[] w = spread(pageWidth(), KEY_GAP, growWant, reportWant);
                growButton.setX(x);
                growButton.setWidth(w[0]);
                reportButton.setWidth(w[1]);
                reportButton.setX(maxRight - w[1]);
            } else {
                int[] w = spread(pageWidth(), KEY_GAP, boxWant, growWant, reportWant);
                growBox.setX(x);
                growBox.setWidth(w[0]);
                growButton.setX(x + w[0] + 2);
                growButton.setWidth(w[1]);
                reportButton.setWidth(w[2]);
                reportButton.setX(maxRight - w[2]);
            }
        }

        if (inReport) {
            backButton.visible = true;
            backButton.setWidth(fit(44, backButton.getMessage()));
            rowFromLeft(left() + PADDING, barY(), BAR_HEIGHT, backButton);
        }
        reportScroller.refresh(inReport);
        if (!inReport && inListing) {
            backButton.visible = true;
            backButton.setWidth(fit(44, backButton.getMessage()));
            rowFromLeft(left() + PADDING, barY(), BAR_HEIGHT, backButton);
            premiumButton.visible = listed || listable;
            premiumButton.setMessage(Component.translatable("emeraldstreet.company.premium", PREMIUMS[premiumIndex()]));
            carryButton.visible = listed || listable;
            if (carryIndex() == 0) {
                carryArmed = false;
            }
            int nextCarryPct = CARRIES[Math.max(0, carryIndex() - 1)];
            carryButton.active = !listed || carryIndex() > 0;
            carryButton.setMessage(carryArmed
                    ? Component.translatable("emeraldstreet.company.carry_confirm", nextCarryPct)
                    : Component.translatable("emeraldstreet.company.carry", CARRIES[carryIndex()]));
            ((ThemedButton) carryButton).setHelp(carryArmed
                    ? Component.translatable("emeraldstreet.company.carry_confirm_help", nextCarryPct)
                    : Glossary.CARRY.help());
            payoutButton.visible = listed || listable;
            int currentPayoutIdx = payoutIndex();
            int nextPayoutIdx = (currentPayoutIdx + 1) % PAYOUTS.length;
            boolean payoutNextIsCut = listed && PAYOUTS[nextPayoutIdx] < PAYOUTS[currentPayoutIdx];
            if (!payoutNextIsCut) {
                payoutCutArmed = false;
            }
            payoutButton.setMessage(payoutCutArmed
                    ? Component.translatable("emeraldstreet.company.payout_cut_confirm", PAYOUTS[nextPayoutIdx])
                    : Component.translatable("emeraldstreet.company.payout", PAYOUTS[currentPayoutIdx]));
            ((ThemedButton) payoutButton).setHelp(payoutCutArmed
                    ? Component.translatable("emeraldstreet.company.payout_cut_confirm_help", PAYOUTS[nextPayoutIdx], Listing.DIVIDEND_NOTICE_DAYS)
                    : Glossary.PAYOUT.help());
            if (listable) {
                tickerBox.visible = true;
                listButton.visible = true;
                listButton.active = company().daysToListing() == 0;
                rowFromRight(left() + panelWidth() - PADDING, barY(), BAR_HEIGHT, listButton);
                placePreIpoRow();
            } else if (listed) {
                TerminalCompany.ListingView lv = company().listingView();
                offeringButton.visible = true;
                offeringButton.setMessage(Component.translatable(lv.offeringShares() == 0
                        ? "emeraldstreet.company.offering_closed" : "emeraldstreet.company.offering_open"));
                buybackButton.visible = true;
                buybackButton.active = !lv.inReceivership() && lv.buybackRoomCents() > 0 && lv.askSharesAtBook() > 0;
                founderSellQtyBox.visible = true;
                founderSellPriceBox.visible = true;
                founderSellButton.visible = true;
                founderSellButton.active = !lv.inReceivership() && lv.maxFounderSell() > 0;
                takePrivateButton.visible = true;
                takePrivateButton.setMessage(Component.translatable(takePrivateArmed
                        ? "emeraldstreet.company.take_private_confirm" : "emeraldstreet.company.take_private"));
                ((ThemedButton) takePrivateButton).setHelp(company().publicShares() <= 0
                        ? Component.translatable("emeraldstreet.company.take_private_free")
                        : Component.translatable("emeraldstreet.company.take_private_cost", company().publicShares(),
                                Money.format(company().takePrivateCost())));
                int[] barW = spread(pageWidth(), KEY_GAP, fit(44, backButton.getMessage()), fit(48, takePrivateButton.getMessage()));
                backButton.setWidth(barW[0]);
                takePrivateButton.setWidth(barW[1]);
                // Destructive Delist stays on the left beside Back, away from the right-hand primary action slot.
                rowFromLeft(left() + PADDING, barY(), BAR_HEIGHT, backButton, takePrivateButton);
                placePostIpoRows();
            }
        }
        growBox.visible = overview && !startup;
        growButton.visible = overview;
        if (overview) {
            BusinessType grown = BusinessType.byId(company().business());
            long asked = growEmeralds() * Money.CENTS_PER_EMERALD;
            long amount = asked > 0 ? asked : company().growthRoom();
            double slope = Growth.feeSlope(company().listed(), company().founderShares(), company().publicShares(),
                    company().listingView().carryShares());
            long credit = company().listingView().primaryCreditCents();
            long fee = grown == null ? 0 : Growth.fee(grown, company().capital(), amount, slope, credit);
            growButton.active = !startup && !company().listingView().inReceivership() && amount > 0 && amount + fee <= company().profitAvailable()
                    && (grown == null || company().capital() + amount <= company().maxCapitalCents());
            boolean atCap = company().maxCapitalCents() > 0 && company().capital() >= company().maxCapitalCents();
            boolean atFullCap = grown != null && company().maxCapitalCents() >= Growth.maxCapital(grown, true);
            long nextRate = grown == null || credit > amount ? 0 : Math.round(Growth.feeRate(grown, company().capital() + amount, slope) * 100);
            ((ThemedButton) growButton).setHelp(startup ? Component.translatable("emeraldstreet.company.grow_startup")
                    : atCap
                    ? (!company().listed()
                            ? Component.translatable("emeraldstreet.company.grow_private_cap", (int) Growth.PRIVATE_MAX_SCALE, (int) Growth.MAX_SCALE,
                                    company().leads(), company().leadPlaces())
                            : !atFullCap
                            ? Component.translatable("emeraldstreet.company.grow_float_cap",
                                    String.format(java.util.Locale.ROOT, "%.1f", Growth.maxScale(true, company().founderShares(), company().publicShares(),
                                            company().listingView().carryShares())),
                                    (int) Growth.MAX_SCALE, company().leads(), company().leadPlaces())
                            : Component.translatable("emeraldstreet.company.grow_full", (int) Growth.MAX_SCALE, company().leads(), company().leadPlaces()))
                    : company().growthRoom() <= 0 && asked <= 0
                    ? Component.translatable("emeraldstreet.company.grow_nothing", company().leads(), company().leadPlaces())
                    : Component.translatable("emeraldstreet.company.grow_tooltip", Money.format(amount), Money.format(fee),
                            nextRate, scale(Growth.maxScale(company().listed(), company().founderShares(), company().publicShares(),
                                    company().listingView().carryShares())),
                            scale(grown == null ? 1 : (double) company().capital() / grown.capitalCents()),
                            company().leads(), company().leadPlaces()));
        }
    }

    /** A size as times the starting capital, to one decimal, without a trailing ".0". */
    private static String scale(double times) {
        String text = String.format(java.util.Locale.ROOT, "%.1f", times);
        return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
    }

    /** Subtle overview status for one employee: mood or dragging cue, never a blunt hidden-skill grade. */
    private Component staffPulse(TerminalCompany.PersonView person) {
        if (company() != null && company().picket().strikers().contains(person.id())) {
            return Component.translatable("emeraldstreet.staff.pulse.strike");
        }
        if (person.mood() >= 2) {
            return Component.translatable("emeraldstreet.staff.mood." + person.mood());
        }
        TerminalCompany.ReviewView rv = person.reviewView();
        if (rv.latestPulse() == Staff.PULSE_DRAGGING) {
            return Component.translatable("emeraldstreet.staff.pulse.dragging");
        }
        if (person.mood() == 1) {
            return Component.translatable("emeraldstreet.staff.mood.1");
        }
        if (rv.notes().isEmpty() && rv.output() == Staff.NO_REVIEW) {
            return Component.translatable("emeraldstreet.staff.pulse.new");
        }
        return Component.translatable(rv.audited() ? "emeraldstreet.staff.pulse.audited" : "emeraldstreet.staff.pulse.reviewed");
    }

    private int staffPulseColor(TerminalCompany.PersonView person, ThemedButton row, int rowColor) {
        if (row.isHoveredOrFocused()) {
            return rowColor;
        }
        if (company() != null && company().picket().strikers().contains(person.id())) {
            return downColor();
        }
        if (person.mood() >= 2) {
            return downColor();
        }
        if (person.reviewView().latestPulse() == Staff.PULSE_DRAGGING || person.mood() == 1) {
            return costColor();
        }
        return mutedColor();
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        if (!running()) {
            extractBalance(graphics, left, top);
            extractCompany(graphics, left, top);
            return;
        }
        int cashColor = state().balance() < 0 ? downColor() : mutedColor();
        Component heading = Component.translatable("emeraldstreet.terminal.balance", Money.format(state().balance())).withColor(cashColor)
                .append(Component.literal(" · ").withColor(mutedColor()))
                .append(Component.literal(company().name() + " (")
                        .append(Component.translatable("emeraldstreet.business." + company().business())).append(")").withColor(textColor()));
        extractHeading(graphics, left, top, heading, mutedColor());
        tabs.draw(graphics);
        switch (tabs.selected()) {
            case DECISIONS -> boardroom.extract(graphics, left, top, mouseX, mouseY);
            case STAFF, FOR_HIRE, RIVALS -> hiring.extract(graphics, left, top, mouseX, mouseY);
            default -> extractCompany(graphics, left, top);
        }
    }

    /** What waits for an answer on each tab, counted on it as on the desktop's icon. */
    @Override
    void extractOver(GuiGraphicsExtractor graphics) {
        if (running()) {
            tabs.badge(graphics, DECISIONS, state().desk().badge(DECISIONS_BADGE));
            tabs.badge(graphics, STAFF, state().desk().badge(STAFF_BADGE));
        }
    }

    @Override
    void ask() {
        send(new TerminalAction.AskCompany());
    }

    @Override
    boolean escape() {
        if (reportView || listingView) {
            reportView = false;
            listingView = false;
            takePrivateArmed = false;
            carryArmed = false;
            payoutCutArmed = false;
            reportScroller.reset();
            refreshWidgets();
            narratePage();
            return true;
        }
        return false;
    }

    @Override
    void scroll(int rows) {
        if (!running()) {
            return;
        }
        switch (tabs.selected()) {
            case DECISIONS -> boardroom.scroll(rows);
            case STAFF, FOR_HIRE, RIVALS -> hiring.scroll(rows);
            default -> {
                if (reportView) {
                    reportScroller.scroll(rows);
                } else if (!listingView) {
                    staffOffset += rows;
                    refreshWidgets();
                }
            }
        }
    }

    /** Closing and taking private have to be pressed twice, and leaving the app disarms them. */
    @Override
    void viewChanged() {
        closeArmed = false;
        takePrivateArmed = false;
        carryArmed = false;
        payoutCutArmed = false;
        listingView = false;
        reportView = false;
        reportScroller.reset();
        boardroom.viewChanged();
        hiring.viewChanged();
    }

    /** A person's line as their row reads, with their marks. */
    String personLine(TerminalCompany.PersonView person, boolean chosen) {
        return hiring.personLine(person, chosen);
    }

    /** Fills the name box with a name for the chosen business type, from {@link CompanyNames}. */
    private void suggestName() {
        CompanyNames.suggest(BusinessType.ALL.get(businessIndex).id(), nameBox.getValue(), names).ifPresent(nameBox::setValue);
    }

    /** Where the founding form's keys go: under its introduction, however many lines that wraps to. */
    private int formTop(int y) {
        return y + 2 + Column.height(font(), Component.translatable("emeraldstreet.company.found_intro"), pageWidth()) + 4;
    }

    private void initCompanyWidgets(int x, int y) {
        foundWidgets.clear();
        companyWidgets.clear();
        listingWidgets.clear();
        staffButtons.clear();
        formY = formTop(y);
        Component[] types = BusinessType.ALL.stream().map(type -> (Component) Component.translatable("emeraldstreet.company.type",
                Component.translatable("emeraldstreet.business." + type.id()))).toArray(Component[]::new);
        int[] form = spread(pageWidth(), 4, fit(100, types), fit(60, Component.translatable("emeraldstreet.company.borrow_no"),
                Component.translatable("emeraldstreet.company.borrow_yes")));
        businessButton = add(button(Component.empty(), b -> {
            businessIndex = (businessIndex + 1) % BusinessType.ALL.size();
            refreshWidgets();
        }).bounds(x, formY, form[0], KEY_HEIGHT).build());
        borrowButton = add(button(Component.empty(), b -> {
            borrowing = !borrowing;
            refreshWidgets();
        }).bounds(x + form[0] + 4, formY, form[1], KEY_HEIGHT).help(Glossary.LOAN.help()).build());
        nameBox = add(textBox(font(), x, formY + 20, 120, FIELD_HEIGHT, Component.translatable("emeraldstreet.company.name_hint")));
        nameBox.setMaxLength(PlayerCompany.MAX_NAME_LENGTH);
        nameBox.setHint(Component.translatable("emeraldstreet.company.name_hint"));
        Component suggestLabel = Component.translatable("emeraldstreet.company.suggest");
        suggestButton = add(button(suggestLabel, b -> suggestName()).bounds(x + 124, formY + 20, fit(44, suggestLabel), KEY_HEIGHT)
                .build());
        // Founding is the form's whole point, so it's the action bar's key, placed with the bar's others in refresh.
        Component foundLabel = Component.translatable("emeraldstreet.company.found");
        foundButton = add(button(foundLabel,
                b -> send(new TerminalAction.FoundCompany(nameBox.getValue().strip(), BusinessType.ALL.get(businessIndex).id(), borrowing)))
                .bounds(x, barY(), fit(50, foundLabel), BAR_HEIGHT).build());
        foundWidgets.addAll(List.of(businessButton, borrowButton, nameBox, suggestButton, foundButton));

        // The Overview's action bar: what the owner does with the company, each key as wide as its label.
        Component fundLabel = Component.translatable("emeraldstreet.company.fund");
        Component profitLabel = Component.translatable("emeraldstreet.company.take_profit");
        Component[] closeLabels = {Component.translatable("emeraldstreet.company.close"), Component.translatable("emeraldstreet.company.close_confirm")};
        int[] keys = spread(pageWidth() - 2 * KEY_GAP, KEY_GAP, fit(44, closeLabels), 30, fit(34, fundLabel), fit(44, profitLabel));
        int keyY = barY();
        int keyX = x;
        fundAmountButton = add(button(Component.empty(), b -> {
            fundAmountIndex = (fundAmountIndex + 1) % FUND_AMOUNTS.length;
            refreshWidgets();
        }).bounds(keyX, keyY, keys[1], BAR_HEIGHT).help(Component.translatable("emeraldstreet.company.fund_amount.help")).build());
        fundButton = add(button(fundLabel, b -> send(new TerminalAction.FundCompany(FUND_AMOUNTS[fundAmountIndex])))
                .bounds(keyX, keyY, keys[2], BAR_HEIGHT).build());
        profitButton = add(button(profitLabel, b -> send(new TerminalAction.TakeProfit())).bounds(keyX, keyY, keys[3], BAR_HEIGHT)
                .help(Glossary.TAKE_PROFIT.help()).build());
        closeCompanyButton = add(button(Component.empty(), b -> {
            if (closeArmed) {
                send(new TerminalAction.CloseCompany());
                closeArmed = false;
            } else {
                closeArmed = true;
            }
            refreshWidgets();
        }).bounds(keyX, keyY, keys[0], BAR_HEIGHT).build());
        companyWidgets.addAll(List.of(fundAmountButton, fundButton, profitButton, closeCompanyButton));
        // Buttons on Overview opening the in-app Listing / Shares and Weekly Breakdown sub-views.
        int listY = pageTop + KEYS_TOP;
        reportButton = add(button(Component.translatable("emeraldstreet.company.report_menu"), b -> {
            reportView = true;
            listingView = false;
            reportScroller.reset();
            refreshWidgets();
            narratePage();
        }).bounds(x, listY, 54, KEY_HEIGHT).help(Glossary.FIRM_REPORT.help()).build());
        sharesButton = add(button(Component.translatable("emeraldstreet.company.go_public"), b -> {
            listingView = true;
            reportView = false;
            takePrivateArmed = false;
            carryArmed = false;
            payoutCutArmed = false;
            refreshWidgets();
            narratePage();
        }).bounds(x, listY, 64, KEY_HEIGHT).build());
        backButton = add(button(Component.translatable("emeraldstreet.company.back"), b -> {
            listingView = false;
            reportView = false;
            takePrivateArmed = false;
            carryArmed = false;
            payoutCutArmed = false;
            reportScroller.reset();
            refreshWidgets();
            narratePage();
        }).bounds(x, barY(), fit(44, Component.translatable("emeraldstreet.company.back")), BAR_HEIGHT).build());

        // Listing / Shares sub-view controls.
        int preY = pageTop + LISTING_PRE_Y;
        int row1Y = pageTop + LISTING_ROW1_Y;
        int row2Y = pageTop + LISTING_ROW2_Y;
        tickerBox = add(textBox(font(), x, preY, 44, FIELD_HEIGHT, Component.translatable("emeraldstreet.company.ticker_hint")));
        tickerBox.setMaxLength(5);
        tickerBox.setHint(Component.translatable("emeraldstreet.company.ticker_hint"));
        offeringButton = add(button(Component.empty(), b -> {
            if (company() != null && company().listed()) {
                long next = company().listingView().offeringShares() == 0
                        ? com.github.poitchin.emeraldstreet.market.Listing.OFFERING_OPEN : 0;
                send(new TerminalAction.SetOffering(next));
            }
        }).bounds(x, row1Y, 60, KEY_HEIGHT).help(Glossary.OFFERING.help()).build());
        premiumButton = add(button(Component.empty(), b -> {
            int next = (premiumIndex() + 1) % PREMIUMS.length;
            if (company() != null && company().listed()) {
                send(new TerminalAction.SetPremium(PREMIUMS[next]));
            }
            premiumIndex = next;
            refreshWidgets();
        }).bounds(x, row1Y, 36, KEY_HEIGHT).help(Glossary.PREMIUM.help()).build());
        carryButton = add(button(Component.empty(), b -> {
            if (company() != null && company().listed()) {
                int index = carryIndex();
                if (index > 0) {
                    payoutCutArmed = false;
                    if (carryArmed) {
                        carryArmed = false;
                        send(new TerminalAction.SetCarry(CARRIES[index - 1]));
                    } else {
                        carryArmed = true;
                    }
                }
            } else {
                carryIndex = (carryIndex + 1) % CARRIES.length;
            }
            refreshWidgets();
        }).bounds(x, row1Y, 48, KEY_HEIGHT).help(Glossary.CARRY.help()).build());
        payoutButton = add(button(Component.empty(), b -> {
            int current = payoutIndex();
            int next = (current + 1) % PAYOUTS.length;
            if (company() != null && company().listed()) {
                carryArmed = false;
                if (PAYOUTS[next] < PAYOUTS[current] && !payoutCutArmed) {
                    payoutCutArmed = true;
                    refreshWidgets();
                    return;
                }
                payoutCutArmed = false;
                send(new TerminalAction.SetDividendPolicy(PAYOUTS[next]));
            }
            payoutIndex = next;
            refreshWidgets();
        }).bounds(x, row1Y, 52, KEY_HEIGHT).help(Glossary.PAYOUT.help()).build());
        listButton = add(button(Component.translatable("emeraldstreet.company.list"),
                b -> send(new TerminalAction.GoPublic(tickerBox.getValue().toUpperCase(java.util.Locale.ROOT), PREMIUMS[premiumIndex],
                        CARRIES[carryIndex], PAYOUTS[payoutIndex])))
                .help(Glossary.INTERIM.help())
                .bounds(x, barY(), fit(44, Component.translatable("emeraldstreet.company.list")), BAR_HEIGHT).build());
        buybackButton = add(button(Component.translatable("emeraldstreet.company.buyback"),
                b -> send(new TerminalAction.Buyback(0)))
                .help(Glossary.BUYBACK.help())
                .bounds(x, row2Y, 56, KEY_HEIGHT).build());
        founderSellQtyBox = add(textBox(font(), x, row2Y, 36, FIELD_HEIGHT, Component.translatable("emeraldstreet.company.qty_hint")));
        founderSellQtyBox.setMaxLength(6);
        founderSellQtyBox.setHint(Component.translatable("emeraldstreet.company.qty_hint"));
        founderSellPriceBox = add(textBox(font(), x, row2Y, 44, FIELD_HEIGHT, Component.translatable("emeraldstreet.terminal.price")));
        founderSellPriceBox.setMaxLength(10);
        founderSellPriceBox.setHint(Component.translatable("emeraldstreet.terminal.price"));
        founderSellButton = add(button(Component.translatable("emeraldstreet.company.sell_founder"), b -> {
            if (company() != null && company().listed()) {
                send(new TerminalAction.PlaceBookOrder(company().ticker(), false, parseQty(founderSellQtyBox.getValue()),
                        parsePrice(founderSellPriceBox.getValue())));
            }
        }).help(Glossary.SELL_FOUNDER.help()).bounds(x, row2Y, 64, KEY_HEIGHT).build());
        takePrivateButton = add(button(Component.empty(), b -> {
            if (takePrivateArmed) {
                send(new TerminalAction.TakePrivate());
                takePrivateArmed = false;
            } else {
                takePrivateArmed = true;
            }
            refreshWidgets();
        }).bounds(x, barY(), 54, BAR_HEIGHT).build());
        listingWidgets.addAll(List.of(backButton, tickerBox, offeringButton, premiumButton, carryButton, payoutButton,
                listButton, buybackButton, founderSellQtyBox, founderSellPriceBox, founderSellButton, takePrivateButton));
        // Growing, at the left of the same row, since a private company grows too.
        growBox = add(textBox(font(), x, listY, 40, FIELD_HEIGHT, Component.translatable("emeraldstreet.company.grow_hint")));
        growBox.setMaxLength(6);
        growBox.setHint(Component.translatable("emeraldstreet.company.grow_hint"));
        growBox.setResponder(text -> refreshWidgets());
        Component growLabel = Component.translatable("emeraldstreet.company.grow");
        growButton = add(button(growLabel, b -> send(new TerminalAction.Expand(growEmeralds()))).bounds(x + 42, listY, fit(34, growLabel), KEY_HEIGHT).build());
        companyWidgets.addAll(List.of(growBox, growButton));
        // The staff, as many rows as there's room for above the bar, each opening that person's page on the Staff tab.
        int listTop = pageTop + STAFF_TOP + LINE + 1;
        staffRows = Math.min(MAX_STAFF_ROWS, (aboveBar() - listTop) / PERSON_ROW_HEIGHT);
        int rowWidth = pageWidth();
        for (int i = 0; i < MAX_STAFF_ROWS; i++) {
            int row = i;
            staffButtons.add(add(button(Component.empty(), b -> {
                if (company() != null && staffOffset + row < company().staff().size()) {
                    hiring.showStaff(company().staff().get(staffOffset + row).id());
                    tabs.select(STAFF);
                    refreshWidgets();
                }
            }).bounds(x, listTop + Math.min(i, staffRows) * PERSON_ROW_HEIGHT, rowWidth, PERSON_ROW_HEIGHT - 1).kind(ThemedButton.Kind.ROW)
                    .paint((graphics, b, color) -> paintStaff(graphics, staffTable(b.getX(), b.getWidth()), b, staffOffset + row, color)).build()));
        }
        Button[] bar = scrollBar(x + pageWidth() - SCROLL_BAR, listTop, staffRows * PERSON_ROW_HEIGHT - 1, b -> scroll(-1), b -> scroll(1));
        staffUp = bar[0];
        staffDown = bar[1];
        reportScroller = new Scroller(x, pageTop, pageWidth(), aboveBar() - pageTop);
    }

    /** The staff table's columns: who, then their pay and review lined up at the right. */
    private Table staffTable(int x, int width) {
        return new Table(x + 4, width - 8, Cell.left(large() ? 150 : 110), Cell.right(56), Cell.left(0));
    }

    private void paintStaff(GuiGraphicsExtractor graphics, Table table, ThemedButton row, int index, int color) {
        if (company() == null || index >= company().staff().size()) {
            return;
        }
        TerminalCompany.PersonView person = company().staff().get(index);
        int y = row.getY() + (row.getHeight() - 8) / 2;
        table.cell(graphics, font(), 0, y, Component.literal(hiring.personLine(person, false)), color);
        table.cell(graphics, font(), 1, y, Component.translatable("emeraldstreet.company.a_day", Money.format(person.pay())), color);
        table.cell(graphics, font(), 2, y, staffPulse(person), staffPulseColor(person, row, color));
    }

    private void placePreIpoRow() {
        int x = left() + PADDING;
        int y = pageTop + LISTING_PRE_Y;
        AbstractWidget[] row = {tickerBox, premiumButton, carryButton, payoutButton};
        int[] widths = spread(pageWidth(), 3, 44, fit(34, premiumButton.getMessage()),
                fit(44, carryButton.getMessage()), fit(48, payoutButton.getMessage()));
        int cx = x;
        for (int i = 0; i < row.length; i++) {
            row[i].setX(cx);
            row[i].setY(y);
            row[i].setWidth(widths[i]);
            cx += widths[i] + 3;
        }
    }

    private void placePostIpoRows() {
        int x = left() + PADDING;
        int row1Y = pageTop + LISTING_ROW1_Y;
        AbstractWidget[] row1 = {offeringButton, premiumButton, carryButton, payoutButton};
        int[] w1 = spread(pageWidth(), 3, fit(52, offeringButton.getMessage()), fit(34, premiumButton.getMessage()),
                fit(44, carryButton.getMessage()), fit(48, payoutButton.getMessage()));
        int cx = x;
        for (int i = 0; i < row1.length; i++) {
            row1[i].setX(cx);
            row1[i].setY(row1Y);
            row1[i].setWidth(w1[i]);
            cx += w1[i] + 3;
        }
        int row2Y = pageTop + LISTING_ROW2_Y;
        AbstractWidget[] row2 = {buybackButton, founderSellQtyBox, founderSellPriceBox, founderSellButton};
        int[] w2 = spread(pageWidth(), 3, fit(48, buybackButton.getMessage()), 36, 44, fit(58, founderSellButton.getMessage()));
        cx = x;
        for (int i = 0; i < row2.length; i++) {
            row2[i].setX(cx);
            row2[i].setY(row2Y);
            row2[i].setWidth(w2[i]);
            cx += w2[i] + 3;
        }
    }

    private static long parseQty(String typed) {
        try {
            return Long.parseLong(typed.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static long parsePrice(String typed) {
        try {
            return new java.math.BigDecimal(typed.trim().replace(',', '.')).movePointRight(2)
                    .setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            return 0;
        }
    }

    /** What the grow box asks for, or 0 for all the spare money. */
    private long growEmeralds() {
        try {
            return growBox.getValue().isBlank() ? 0 : Math.max(0, Long.parseLong(growBox.getValue().strip()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void extractCompany(GuiGraphicsExtractor graphics, int left, int top) {
        int x = left + PADDING;
        int y = top + CONTENT_TOP;
        int width = pageWidth();
        if (company() == null) {
            return;
        }
        if (company().hasCompany()) {
            y = pageTop;
            if (reportView) {
                extractReportView(graphics, x, y, width);
                return;
            }
            if (listingView) {
                extractListingView(graphics, x, y, width);
                return;
            }
        } else {
            if (!company().enabled()) {
                new Column(graphics, font(), x, y + 2, width).text(Component.translatable("emeraldstreet.company.disabled"), mutedColor());
                return;
            }
            new Column(graphics, font(), x, y + 2, width).text(Component.translatable("emeraldstreet.company.found_intro"), mutedColor());
            BusinessType type = BusinessType.ALL.get(businessIndex);
            new Column(graphics, font(), x, formY + 42, width)
                    .text(Component.translatable("emeraldstreet.business." + type.id() + ".blurb"), textColor()).gap(2)
                    .text(foundingCost(type), borrowing && !canBorrow(type) ? downColor() : costColor());
            return;
        }
        // Four lines of figures (the company name and business type sit in the persistent heading strip above the tabs).
        Column column = new Column(graphics, font(), x, y + 2, width);
        column.line(Component.translatable("emeraldstreet.company.vault", Money.format(company().vault())).append("  ")
                .append(Component.translatable("emeraldstreet.company.capital", Money.format(company().capital()))), costColor()).help(Glossary.VAULT.help());
        BusinessType ownType = BusinessType.byId(company().business());
        MutableComponent wages = Component.translatable("emeraldstreet.company.wages_due", Money.format(company().wagesDue())).append("  ")
                .append(Component.translatable("emeraldstreet.company.payday", company().daysToPayday()));
        if (ownType != null && company().monthlyDemand() > 0) {
            // Demand is the monthly cap in the company's own terms, shown before it bites so nothing goes unsold unexplained.
            column.line(wages.append("  ").append(Component.translatable("emeraldstreet.company.demand_left",
                    Money.format(company().demandLeft()))), company().demandLow() ? costColor() : mutedColor())
                    .help(Glossary.DEMAND.help(Money.format(company().demandLeft()), Money.format(company().monthlyDemand()),
                            Math.round(ownType.bankMonths())));
        } else {
            column.line(wages, mutedColor());
        }
        boolean inReceivership = company().listingView().inReceivership();
        long shortfall = ownType != null ? Math.max(0L, ownType.capitalCents() - company().capital()) : 0L;
        boolean pausedUnderCap = inReceivership || shortfall > 0;
        Component week = inReceivership
                ? Component.translatable("emeraldstreet.company.listing_receivership")
                : shortfall > 0
                ? Component.translatable("emeraldstreet.company.under_capitalized", Money.format(shortfall))
                : company().missedPaydays() > 0
                ? Component.translatable("emeraldstreet.company.missed", company().missedPaydays(), PlayerCompany.MAX_MISSED_PAYDAYS)
                : Component.translatable("emeraldstreet.company.last_week", Money.format(company().lastWeekEarned()), Money.format(company().lastWeekPaid()));
        column.line(week, pausedUnderCap || company().missedPaydays() > 0 ? downColor() : mutedColor());
        if (company().loan() > 0) {
            column.line(Component.translatable("emeraldstreet.company.loan", Money.format(company().loan()), Money.format(company().borrowed())), costColor())
                    .help(Glossary.LOAN.help());
        } else {
            column.line(Component.translatable("emeraldstreet.company.profit_available", Money.format(company().profitAvailable())), mutedColor())
                    .help(Glossary.TAKE_PROFIT.help());
        }
        int labelY = y + STAFF_TOP;
        Component staffLabel = Component.translatable("emeraldstreet.company.staff");
        text(graphics, font(), staffLabel, x, labelY, width, mutedColor());
        speak(staffLabel);
        Component shares = company().listed()
                ? Component.translatable("emeraldstreet.company.listed", company().ticker(), company().publicShares(), company().founderShares(),
                        Money.format(company().bookPerShare()), scaleText(company().scalePercent()))
                // A startup is never listed, so neither the wait nor the fee means anything to its owner.
                : company().startup().exists() ? Component.empty()
                : company().loan() > 0 ? Component.translatable("emeraldstreet.company.list_repay_loan")
                : company().daysToListing() > 0 ? Component.translatable("emeraldstreet.company.list_in", company().daysToListing())
                : Component.translatable("emeraldstreet.company.list_fee", Money.format(company().listingFee()));
        int sharesWidth = Math.min(font().width(shares), Math.max(0, width - font().width(staffLabel) - 8));
        if (sharesWidth > 0) {
            Table line = new Table(x + width - sharesWidth, sharesWidth, Cell.right(0));
            line.cell(graphics, font(), 0, labelY, shares, mutedColor());
            if (company().listed()) {
                jargon(graphics, font(), x + width - sharesWidth, labelY, sharesWidth, LINE, Glossary.BOOK_VALUE.help());
            }
        }
        if (company().staff().isEmpty()) {
            new Column(graphics, font(), x, labelY + LINE + 2, width).text(Component.translatable("emeraldstreet.company.no_staff"), mutedColor());
        }
    }

    private void extractReportView(GuiGraphicsExtractor graphics, int x, int y, int width) {
        reportScroller.begin(graphics);
        int rx = reportScroller.x();
        int inner = reportScroller.inner();
        Column col = new Column(graphics, font(), rx, reportScroller.top() + 2, inner);
        Component title = Component.translatable("emeraldstreet.company.report_title");
        Component age = Component.translatable("emeraldstreet.company.report_age", company().daysRun(),
                scaleText(company().scalePercent()));
        Table header = new Table(rx, inner, Cell.left(0), Cell.right(Math.min(inner / 2, font().width(age))));
        header.cell(graphics, font(), 0, col.y(), title, textColor());
        header.cell(graphics, font(), 1, col.y(), age, mutedColor());
        col.gap(LINE + 1);

        TerminalCompany.TeamSummary summary = company().teamSummary();
        Table table = new Table(rx, inner, Cell.left(0), Cell.right(72));
        boolean hasManager = company().staff().stream().anyMatch(p -> p.role().equals(Staff.Role.MANAGER.id()));
        boolean hasAccountant = company().staff().stream().anyMatch(p -> p.role().equals(Staff.Role.ACCOUNTANT.id()));

        reportSection(col, "emeraldstreet.company.report_sec_ledger");
        if (!summary.hasSummary()) {
            col.text(Component.translatable("emeraldstreet.company.report_none"), mutedColor());
        } else {
            reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_base"),
                    Component.literal(Money.format(summary.baseEarned())), textColor(), textColor());
            if (summary.managerDelta() != 0 || summary.managerUnderstaffed() || hasManager) {
                reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_manager"),
                        Component.literal(signedArrow(summary.managerDelta())), textColor(), changeColor(summary.managerDelta()));
            }
            if (summary.accountantSaved() > 0 || hasAccountant) {
                reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_accountant"),
                        Component.literal(signedArrow(summary.accountantSaved())), textColor(),
                        summary.accountantSaved() > 0 ? upColor() : mutedColor());
            }
            if (summary.leadsDelta() != 0 || company().leads() > 0) {
                reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_leads"),
                        Component.literal(signedArrow(summary.leadsDelta())), textColor(), changeColor(summary.leadsDelta()));
            }
            if (summary.capped() > 0) {
                reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_unsold"),
                        Component.literal("-" + Money.format(summary.capped())), costColor(), costColor());
            }
            col.gap(2);
            reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_earned"),
                    Component.literal(Money.format(company().lastWeekEarned())), textColor(), textColor());
            long staffPayroll = Math.max(0L, company().lastWeekPaid() - summary.crewPay());
            reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_payroll"),
                    Component.literal("-" + Money.format(staffPayroll)), mutedColor(), mutedColor());
            if (summary.crewPay() > 0) {
                reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_crews"),
                        Component.literal("-" + Money.format(summary.crewPay())), mutedColor(), mutedColor());
            }
            if (summary.otherCosts() > 0) {
                reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_costs"),
                        Component.literal("-" + Money.format(summary.otherCosts())), downColor(), downColor());
            }
            col.rule();
            long net = company().lastWeekEarned() - company().lastWeekPaid() - summary.otherCosts();
            reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_net"),
                    Component.literal(signedArrow(net)), textColor(), changeColor(net));
        }

        List<TerminalCompany.PersonView> workers = company().staff().stream()
                .filter(p -> p.role().equals(Staff.Role.WORKER.id())).toList();
        boolean hasOfficeOrLeads = hasManager || summary.managerDelta() != 0 || summary.managerWage() > 0
                || hasAccountant || summary.accountantSaved() > 0 || summary.accountantWage() > 0
                || company().leads() > 0 || summary.leadsDelta() != 0 || summary.leadsWage() > 0
                || summary.managerUnderstaffed() || summary.capped() > 0;
        boolean showRoles = summary.hasSummary() && (!workers.isEmpty() || hasOfficeOrLeads);
        if (showRoles) {
            reportSection(col, "emeraldstreet.company.report_sec_roles");
            if (!workers.isEmpty()) {
                col.text(Component.translatable(crewNoteKey(company().business(), summary.baseEarned() > 0)), mutedColor());
                Table crewTable = new Table(rx, inner, Cell.left(0), Cell.right(84));
                for (TerminalCompany.PersonView worker : workers) {
                    boolean striking = company().picket().strikers().contains(worker.id());
                    int share = worker.reviewView().shareTier();
                    Component workerLabel = Component.translatable("emeraldstreet.company.report_crew_worker",
                            worker.name(), Money.format(worker.pay() * PlayerCompany.PAYDAY_INTERVAL));
                    Component shareLabel;
                    int shareColor;
                    if (striking) {
                        shareLabel = Component.translatable("emeraldstreet.staff.pulse.strike");
                        shareColor = downColor();
                    } else if (share == Staff.SHARE_NONE) {
                        shareLabel = Component.translatable("emeraldstreet.staff.pulse.new");
                        shareColor = mutedColor();
                    } else {
                        shareLabel = Component.translatable("emeraldstreet.staff.share." + share);
                        shareColor = share == 3 ? upColor() : share == 2 ? textColor() : share == 0 ? costColor() : mutedColor();
                    }
                    reportRow(graphics, crewTable, col, workerLabel, shareLabel, textColor(), shareColor);
                }
                if (hasOfficeOrLeads) {
                    col.gap(2);
                }
            }
            if (hasManager || summary.managerDelta() != 0 || summary.managerWage() > 0) {
                if (summary.managerWage() > 0) {
                    long mgrNet = summary.managerDelta() - summary.managerWage();
                    reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_role_manager_net"),
                            Component.literal(signedArrow(mgrNet)), textColor(), changeColor(mgrNet));
                    col.text(Component.translatable("emeraldstreet.company.report_role_manager_detail",
                            signedArrow(summary.managerDelta()), Money.format(summary.managerWage())), mutedColor());
                } else {
                    reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_manager"),
                            Component.literal(signedArrow(summary.managerDelta())), textColor(), changeColor(summary.managerDelta()));
                }
                if (summary.managerUnderstaffed()) {
                    col.text(Component.translatable("emeraldstreet.company.report_manager_understaffed",
                            PlayerCompany.MANAGER_FULL_TEAM), costColor());
                }
            }
            if (hasAccountant || summary.accountantSaved() > 0 || summary.accountantWage() > 0) {
                if (summary.accountantWage() > 0) {
                    long acctNet = summary.accountantSaved() - summary.accountantWage();
                    reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_role_accountant_net"),
                            Component.literal(signedArrow(acctNet)), textColor(), changeColor(acctNet));
                    col.text(Component.translatable("emeraldstreet.company.report_role_accountant_detail",
                            Money.format(summary.accountantSaved()), Money.format(summary.accountantWage())), mutedColor());
                } else {
                    reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_accountant"),
                            Component.literal(signedArrow(summary.accountantSaved())), textColor(),
                            summary.accountantSaved() > 0 ? upColor() : mutedColor());
                }
                if (hasAccountant) {
                    col.text(Component.translatable("emeraldstreet.company.report_role_accountant_audit"), mutedColor());
                }
            }
            if (company().leads() > 0 || summary.leadsDelta() != 0 || summary.leadsWage() > 0) {
                reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_row_leads"),
                        Component.literal(signedArrow(summary.leadsDelta())), textColor(), changeColor(summary.leadsDelta()));
                if (summary.leadsWage() > 0) {
                    col.text(Component.translatable("emeraldstreet.company.report_role_leads_detail",
                            Money.format(summary.leadsWage()), scaleText(company().scalePercent())), mutedColor());
                }
            }
            if (summary.capped() > 0) {
                // Takings beyond demand are told as goods nobody bought, in the company's own trade, with what would reach more buyers.
                col.text(Component.translatable("emeraldstreet.company.unsold." + company().business(), Money.format(summary.capped())), costColor());
                boolean canStillGrow = company().maxCapitalCents() <= 0 || company().capital() < company().maxCapitalCents();
                if (canStillGrow) {
                    col.text(Component.translatable("emeraldstreet.company.unsold_grow"), mutedColor());
                } else if (!company().listed()) {
                    col.text(Component.translatable("emeraldstreet.company.unsold_list"), mutedColor());
                }
            }
        }

        reportSection(col, "emeraldstreet.company.report_sec_current");
        reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_cur_earned"),
                Component.literal(Money.format(company().weekEarned())), textColor(), textColor());
        reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_cur_wages"),
                Component.literal(Money.format(company().wagesDue())), mutedColor(), mutedColor());
        reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_cur_payday"),
                Component.translatable("emeraldstreet.company.report_in_days", company().daysToPayday()), mutedColor(), mutedColor());
        if (company().loan() > 0) {
            reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_cur_loan"),
                    Component.literal(Money.format(company().loan())), costColor(), costColor());
        }

        reportSection(col, "emeraldstreet.company.report_sec_team");
        col.line(Component.translatable("emeraldstreet.company.report_slots", hiring.roleSlotsLine()), textColor())
                .help(Glossary.ROLE_SLOTS.help());
        List<TerminalCompany.PersonView> staff = company().staff();
        if (staff.isEmpty()) {
            col.text(Component.translatable("emeraldstreet.company.no_staff"), mutedColor());
        } else {
            long dailyPay = staff.stream().mapToLong(TerminalCompany.PersonView::pay).sum();
            reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_daily_payroll"),
                    Component.literal(Money.format(dailyPay)), mutedColor(), mutedColor());
            reportRow(graphics, table, col, Component.translatable("emeraldstreet.company.report_weekly_payroll"),
                    Component.literal(Money.format(dailyPay * PlayerCompany.PAYDAY_INTERVAL)), mutedColor(), mutedColor());
            int content = 0;
            int restless = 0;
            int unhappy = 0;
            int settled = 0;
            int reviewed = 0;
            int waiting = 0;
            for (TerminalCompany.PersonView person : staff) {
                if (person.mood() == 0) {
                    content++;
                } else if (person.mood() == 1) {
                    restless++;
                } else if (person.mood() >= 2) {
                    unhappy++;
                }
                TerminalCompany.ReviewView rv = person.reviewView();
                if (rv.output() != Staff.NO_REVIEW || !rv.notes().isEmpty()) {
                    reviewed++;
                }
                if (rv.confidence() == 2) {
                    settled++;
                }
                TerminalCompany.Approach offer = company().rivalry().incomingFor(person.id());
                boolean pendingOffer = offer.exists() && offer.answer() == com.github.poitchin.emeraldstreet.market.Offer.NO_ANSWER;
                boolean pendingRaise = !offer.exists() && person.request() > 0 && person.answer() == Staff.NO_ANSWER;
                if (pendingOffer || pendingRaise) {
                    waiting++;
                }
            }
            if (restless == 0 && unhappy == 0) {
                col.text(Component.translatable("emeraldstreet.company.report_morale_good", content), upColor());
            } else {
                col.text(Component.translatable("emeraldstreet.company.report_morale_mixed", content, restless, unhappy),
                        unhappy > 0 ? downColor() : costColor());
            }
            if (company().picket().exists()) {
                col.text(Component.translatable("emeraldstreet.company.report_attention_strike",
                        company().picket().strikers().size()), downColor());
            } else if (waiting > 0) {
                col.text(Component.translatable("emeraldstreet.company.report_attention_waiting", waiting), costColor());
            }
            if (reviewed > 0) {
                col.text(Component.translatable("emeraldstreet.company.report_reviews_summary", settled, staff.size()), mutedColor());
            }
        }
        reportScroller.end(graphics, col.y() + 2);
    }

    private static String crewNoteKey(String business, boolean hadRevenue) {
        if ("disruptive_startup".equals(business) || "end_expedition".equals(business)) {
            return "emeraldstreet.company.report_crew_note." + business + (hadRevenue ? "_paid" : "_dry");
        }
        if ("farmers_coop".equals(business) || "quarry".equals(business) || "trading_post".equals(business)) {
            return "emeraldstreet.company.report_crew_note." + business;
        }
        return "emeraldstreet.company.report_crew_note.default";
    }

    private static void reportSection(Column col, String key) {
        col.gap(3).line(Component.translatable(key), costColor()).rule();
    }

    private void reportRow(GuiGraphicsExtractor graphics, Table table, Column col, Component label, Component value,
                           int labelColor, int valueColor) {
        table.cell(graphics, font(), 0, col.y(), label, labelColor);
        table.cell(graphics, font(), 1, col.y(), value, valueColor);
        col.gap(LINE);
    }

    private void extractListingView(GuiGraphicsExtractor graphics, int x, int y, int width) {
        if (!company().listed()) {
            new Column(graphics, font(), x, y + 2, width).line(company().daysToListing() > 0
                    ? Component.translatable("emeraldstreet.company.list_in", company().daysToListing())
                    : Component.translatable("emeraldstreet.company.list_fee", Money.format(company().listingFee())), costColor());
            boxLabel(graphics, tickerBox, "emeraldstreet.company.ticker_label");
            Column notes = new Column(graphics, font(), x, y + 44, width);
            notes.text(Glossary.INTERIM.help(), mutedColor());
            BusinessType type = BusinessType.byId(company().business());
            boolean needsManager = type != null && type.officeStaff();
            boolean hasManager = company().staff().stream().anyMatch(p -> p.role().equals(Staff.Role.MANAGER.id()));
            if (needsManager && !hasManager) {
                notes.gap(3).text(Component.translatable("emeraldstreet.company.list_no_manager"), downColor());
            }
            return;
        }
        TerminalCompany.ListingView lv = company().listingView();
        Column col = new Column(graphics, font(), x, y + 2, width);
        col.line(Component.translatable("emeraldstreet.company.listing_header", company().ticker(),
                Money.format(lv.marketPriceCents()), Money.format(company().bookPerShare())), textColor()).help(Glossary.BOOK_VALUE.help());
        col.line(Component.translatable("emeraldstreet.company.listing_shares", company().publicShares(),
                company().founderShares(), lv.maxFounderSell()), mutedColor());
        col.line(lv.offeringShares() == 0
                ? Component.translatable("emeraldstreet.company.listing_offering_closed")
                : Component.translatable("emeraldstreet.company.listing_offering_open", lv.offeringLeft(),
                        Money.format(Math.round(company().bookPerShare() * (1 + company().premiumPercent() / 100.0))), company().premiumPercent()),
                mutedColor());
        col.line(lv.pendingPayoutPercent() >= 0
                ? Component.translatable("emeraldstreet.company.listing_payout_pending", lv.payoutPercent(),
                        lv.pendingPayoutPercent(), lv.payoutChangeDays())
                : Component.translatable("emeraldstreet.company.listing_payout", lv.payoutPercent()), mutedColor());
        col.line(lv.inReceivership()
                ? Component.translatable("emeraldstreet.company.listing_receivership")
                : Component.translatable("emeraldstreet.company.listing_buyback", Money.format(lv.buybackRoomCents()),
                        lv.askSharesAtBook()), lv.inReceivership() ? downColor() : mutedColor());
        boxLabel(graphics, founderSellQtyBox, "emeraldstreet.company.qty_label");
        boxLabel(graphics, founderSellPriceBox, "emeraldstreet.company.price_label");
    }

    /** Draws a small label directly above an input box, sliding if a translation exceeds the box's width. */
    private void boxLabel(GuiGraphicsExtractor graphics, EditBox box, String key) {
        ThemedButton.slide(graphics, font(), Component.translatable(key), box.getX(), box.getY() - LINE, Math.max(1, box.getWidth()), mutedColor());
    }

    /** The payout policy shown: a listed company's own, or the one a private company will list with. */
    private int payoutIndex() {
        if (company() != null && company().listed()) {
            int current = company().listingView().payoutPercent();
            for (int i = 0; i < PAYOUTS.length; i++) {
                if (PAYOUTS[i] == current) {
                    return i;
                }
            }
            return 0;
        }
        return payoutIndex;
    }

    /** The carry shown: a listed company's own, or the one a private company will list with. */
    private int carryIndex() {
        if (company() != null && company().listed()) {
            int index = 0;
            for (int i = 0; i < CARRIES.length; i++) {
                if (CARRIES[i] <= company().carryPercent()) {
                    index = i;
                }
            }
            return index;
        }
        return carryIndex;
    }

    /** The premium shown: a listed company's own, or the one a private company will list with. */
    private int premiumIndex() {
        if (company() != null && company().listed()) {
            for (int i = 0; i < PREMIUMS.length; i++) {
                if (PREMIUMS[i] == company().premiumPercent()) {
                    return i;
                }
            }
            return 0;
        }
        return premiumIndex;
    }

    /** Whether the Ministry would lend towards this type now, as far as the client knows. The server checks again. */
    private boolean canBorrow(BusinessType type) {
        TerminalUpdate.Tax tax = state().tax();
        return type.decision() != Venture.KIND && tax.loans() && tax.loanBanDays() == 0 && tax.treasury() >= Treasury.loanFor(type);
    }

    private Component foundingCost(BusinessType type) {
        if (!borrowing) {
            return Component.translatable("emeraldstreet.company.cost", Money.format(type.capitalCents()), Money.format(type.feeCents()));
        }
        if (type.decision() == Venture.KIND) {
            return Component.translatable("emeraldstreet.company.startup_cant_borrow");
        }
        TerminalUpdate.Tax tax = state().tax();
        if (!tax.loans()) {
            return Component.translatable("emeraldstreet.company.loans_disabled");
        }
        if (tax.loanBanDays() > 0) {
            return Component.translatable("emeraldstreet.company.loan_banned", tax.loanBanDays());
        }
        if (tax.treasury() < Treasury.loanFor(type)) {
            return Component.translatable("emeraldstreet.company.treasury_short");
        }
        long loan = Treasury.loanFor(type);
        return Component.translatable("emeraldstreet.company.cost_borrowed", Money.format(type.capitalCents() - loan), Money.format(type.feeCents()),
                Money.format(loan), Math.round(Treasury.LOAN_MONTHLY_RATE * 100));
    }
}
