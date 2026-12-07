package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.market.BusinessType;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.Offer;
import com.github.poitchin.emeraldstreet.market.PlayerCompany;
import com.github.poitchin.emeraldstreet.market.Staff;
import com.github.poitchin.emeraldstreet.market.Trader;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerData;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The Firm's three people tabs: its own staff, people for hire and rivals' staff, each a list with a page of what can be known about
 * whoever is chosen. The {@link FirmApp} shows it as a page of its own and turns its tabs.
 */
final class HiringApp extends TerminalApp {
    /** The most rows the list can have, whatever the panel's size. It scrolls past them. */
    private static final int MAX_PEOPLE_ROWS = 20;
    private static final int PEOPLE_ROW_HEIGHT = 12;
    /** The pages, in the order of the Firm's tabs from Staff on. */
    static final int HIRING_STAFF = 0;
    static final int HIRING_FOR_HIRE = 1;
    static final int HIRING_RIVALS = 2;

    /** What an offer to a rival's staff can be, in percent of what they'd ask here. The server allows up to {@link Offer#MAX_MULTIPLE} times. */
    private static final int[] OFFER_PERCENTS = {100, 125, 150, 200, 300};
    private static final int PORTRAIT_WIDTH = 52;
    /** How many rows of the list fit the panel. */
    private int peopleRows;
    private Button peopleUp;
    private Button peopleDown;
    private Scroller detailScroller;
    private boolean hiringShown;
    /** The card for whatever the chosen member of staff waits on, rebuilt with every refresh and frame. */
    private Card card;

    /** The trader ID of the employee or applicant last clicked, or empty. */
    private String chosenPerson = "";

    /** The role an applicant would be hired as. */
    private Staff.Role hireRole = Staff.Role.WORKER;
    /** The open role a member of staff would be transferred into. */
    private Staff.Role transferRole = Staff.Role.WORKER;
    private int offerIndex = 2;
    /** Firing requires a second click to confirm, like closing the firm or delisting. */
    private boolean fireArmed;

    /** How far the list of traders for hire is scrolled, since a server can have more than fit. */
    private int candidateOffset;
    private int hiringPage = HIRING_STAFF;
    /** Where the list and the person's page start, under the Firm's tabs. */
    private int pageTop;
    private final List<Button> peopleButtons = new ArrayList<>();
    private final List<AbstractWidget> hiringWidgets = new ArrayList<>();
    private Button checkRefButton;
    private Button transferRoleButton;
    private Button transferButton;
    private Button bonusButton;
    private Button offerPercentButton;
    private Button personButton;
    private Button roleButton;
    private Button grantButton;
    private Button refuseButton;

    /** A villager for each look, only ever drawn, never added to the world. */
    private final java.util.Map<String, Villager> portraits = new java.util.HashMap<>();

    HiringApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        initHiringWidgets(x, y);
    }

    @Override
    void refresh(boolean shown) {
        boolean hiring = shown && company() != null && company().hasCompany();
        this.hiringShown = hiring;
        for (AbstractWidget widget : hiringWidgets) {
            widget.visible = hiring;
        }
        List<TerminalCompany.PersonView> people = people();
        candidateOffset = Math.clamp(candidateOffset, 0, Math.max(0, people.size() - peopleRows));
        TerminalCompany.PersonView chosen = chosen();
        for (int i = 0; i < peopleButtons.size(); i++) {
            Button row = peopleButtons.get(i);
            row.visible = hiring && i < peopleRows && candidateOffset + i < people.size();
            if (row.visible) {
                TerminalCompany.PersonView person = people.get(candidateOffset + i);
                row.setMessage(Component.literal(personLine(person, person == chosen)));
            }
        }
        peopleUp.visible = hiring && people.size() > peopleRows;
        // The rows take the scroll bar's room while there's nothing to scroll.
        int rowWidth = peopleUp.visible ? listWidth() - SCROLL_BAR - 2 : listWidth();
        peopleButtons.forEach(row -> row.setWidth(rowWidth));
        peopleDown.visible = peopleUp.visible;
        peopleUp.active = candidateOffset > 0;
        peopleDown.active = candidateOffset < people.size() - peopleRows;
        boolean forHire = hiringPage == HIRING_FOR_HIRE;
        boolean rivals = hiringPage == HIRING_RIVALS;
        boolean offering = rivals && canOffer(chosenRival());
        if (!canHireAs(hireRole)) {
            hireRole = Staff.Role.WORKER;
        }
        if (!hiring || chosen == null || forHire || rivals) {
            fireArmed = false;
        }
        personButton.visible = hiring && chosen != null && (!rivals || offering);
        personButton.setMessage(Component.translatable(forHire ? "emeraldstreet.company.hire"
                : rivals ? "emeraldstreet.company.offer"
                : fireArmed ? "emeraldstreet.company.fire_confirm" : "emeraldstreet.company.fire"));
        if (hiring && chosen != null) {
            boolean inReceivership = company().listingView().inReceivership();
            long freeVault = company().vault() - company().wagesDue();
            if (forHire) {
                boolean vacancy = hasVacancy(hireRole);
                personButton.active = !inReceivership && vacancy;
                ((ThemedButton) personButton).setHelp(inReceivership
                        ? Component.translatable("emeraldstreet.status.in_receivership")
                        : !vacancy ? Component.translatable("emeraldstreet.status.no_vacancy")
                        : Glossary.HIRE_PERSON.help(chosen.name(),
                                Component.translatable("emeraldstreet.staff.role." + hireRole.id()), Money.format(chosen.payAs(hireRole))));
            } else if (rivals) {
                boolean vacancy = hasVacancy(hireRole);
                long retainer = offerPay(chosen) * Offer.RETAINER_DAYS;
                personButton.active = !inReceivership && vacancy && freeVault >= retainer;
                ((ThemedButton) personButton).setHelp(inReceivership
                        ? Component.translatable("emeraldstreet.status.in_receivership")
                        : !vacancy ? Component.translatable("emeraldstreet.status.no_vacancy")
                        : freeVault < retainer ? Component.translatable("emeraldstreet.status.vault_too_low")
                        : Glossary.HEADHUNTER.help());
            } else {
                long severance = PlayerCompany.SEVERANCE_DAYS * chosen.pay();
                boolean canFire = freeVault >= severance;
                if (!canFire) {
                    fireArmed = false;
                    personButton.setMessage(Component.translatable("emeraldstreet.company.fire"));
                }
                personButton.active = canFire;
                ((ThemedButton) personButton).setHelp(canFire
                        ? Glossary.FIRE_PERSON.help(chosen.name(),
                                Money.format(severance), PlayerCompany.SEVERANCE_DAYS, PlayerCompany.RETURN_DAYS)
                        : Component.translatable("emeraldstreet.status.vault_too_low"));
            }
        } else {
            personButton.active = false;
            ((ThemedButton) personButton).setHelp(null);
        }
        roleButton.visible = hiring && chosen != null && (forHire || offering);
        roleButton.active = canHireAs(Staff.Role.MANAGER) || canHireAs(Staff.Role.LEAD);
        roleButton.setMessage(Component.translatable("emeraldstreet.company.hire_as", Component.translatable("emeraldstreet.staff.role." + hireRole.id())));
        ((ThemedButton) roleButton).setHelp(Glossary.role(hireRole).help());
        offerPercentButton.visible = hiring && offering;
        offerPercentButton.setMessage(Component.literal(OFFER_PERCENTS[offerIndex] + "%"));
        boolean canCheckRef = hiring && chosen != null && (forHire || rivals) && !chosen.reference().checked();
        checkRefButton.visible = canCheckRef;
        checkRefButton.setMessage(Component.translatable(offering ? "emeraldstreet.company.check_ref_short" : "emeraldstreet.company.check_ref"));
        long refFee = company() == null ? 0 : company().referenceFee();
        boolean refInReceivership = company() != null && company().listingView().inReceivership();
        boolean refShort = company() != null && company().vault() - company().wagesDue() < refFee;
        checkRefButton.active = canCheckRef && company() != null && !refInReceivership && !refShort;
        ((ThemedButton) checkRefButton).setHelp(refInReceivership
                ? Component.translatable("emeraldstreet.status.in_receivership")
                : refShort
                ? Component.translatable("emeraldstreet.status.vault_too_low")
                : Glossary.CHECK_REFERENCE.help(Money.format(refFee)));
        List<Staff.Role> openTransfers = hiring && hiringPage == HIRING_STAFF && chosen != null ? openTransferRoles(chosen) : List.of();
        if (!openTransfers.isEmpty() && !openTransfers.contains(transferRole)) {
            transferRole = openTransfers.getFirst();
        }
        boolean canTransferAny = !openTransfers.isEmpty();
        boolean transferAllowed = canTransferAny && chosen.reviewView().canTransfer();
        transferRoleButton.visible = canTransferAny;
        transferRoleButton.active = transferAllowed && openTransfers.size() > 1;
        transferRoleButton.setMessage(Component.translatable("emeraldstreet.company.move_to",
                Component.translatable("emeraldstreet.staff.role." + transferRole.id())));
        ((ThemedButton) transferRoleButton).setHelp(Glossary.role(transferRole).help());
        transferButton.visible = canTransferAny;
        transferButton.active = transferAllowed;
        int transferStatus = chosen == null ? 0 : chosen.reviewView().transferStatus();
        ((ThemedButton) transferButton).setHelp(transferStatus > 0
                ? Component.translatable("emeraldstreet.company.transfer_ready_in", transferStatus)
                : transferStatus == TerminalCompany.ReviewView.TRANSFER_BLOCKED
                ? Component.translatable("emeraldstreet.status.cannot_transfer")
                : Glossary.TRANSFER_ROLE.help());
        boolean staffChosen = hiring && hiringPage == HIRING_STAFF && chosen != null;
        bonusButton.visible = staffChosen;
        if (staffChosen) {
            boolean inReceivership = company().listingView().inReceivership();
            long freeVault = company().vault() - company().wagesDue();
            long bonus = Math.multiplyExact(chosen.pay(), Staff.BONUS_DAYS);
            int bonusStatus = chosen.reviewView().bonusStatus();
            bonusButton.active = !inReceivership && chosen.reviewView().canBonus() && freeVault >= bonus;
            ((ThemedButton) bonusButton).setHelp(inReceivership
                    ? Component.translatable("emeraldstreet.status.in_receivership")
                    : bonusStatus == TerminalCompany.ReviewView.BONUS_BLOCKED
                    ? Component.translatable("emeraldstreet.status.cannot_bonus")
                    : bonusStatus > 0
                    ? Component.translatable("emeraldstreet.company.bonus_ready_in", bonusStatus)
                    : freeVault < bonus
                    ? Component.translatable("emeraldstreet.status.vault_too_low")
                    : Glossary.BONUS.help(Money.format(bonus)));
        } else {
            bonusButton.active = false;
            ((ThemedButton) bonusButton).setHelp(null);
        }
        TerminalCompany.Approach offer = hiring && hiringPage == HIRING_STAFF ? incomingOffer(chosen) : TerminalCompany.Approach.NONE;
        boolean poached = offer.exists();
        boolean asking = hiring && chosen != null && hiringPage == HIRING_STAFF && chosen.request() > 0 && !poached;
        grantButton.visible = asking || poached;
        refuseButton.visible = asking || poached;
        grantButton.setMessage(Component.translatable(poached ? "emeraldstreet.company.match" : "emeraldstreet.company.grant"));
        refuseButton.setMessage(Component.translatable(poached ? "emeraldstreet.company.let_go" : "emeraldstreet.company.refuse"));
        grantButton.active = poached ? offer.answer() != Offer.MATCH : asking && chosen.answer() != Staff.GRANTED;
        refuseButton.active = poached ? offer.answer() != Offer.LET_GO : asking && chosen.answer() != Staff.REFUSED;
        placeKeys();
        card = hiring ? decisionCard(chosen) : null;
        placeCardKeys(hiring);
        detailScroller.refresh(hiring && chosen != null);
    }

    /** Places the decision card inside the detail scroller and hides its keys if scrolled out of view. */
    private void placeCardKeys(boolean shown) {
        if (card == null) {
            return;
        }
        card.place(detailScroller.x(), detailScroller.top(), detailScroller.inner());
        for (Button key : card.keys()) {
            detailScroller.showInside(key, shown);
        }
    }

    /** The list's width: a little wider on the large panel, which has room for whole names. */
    private static int listWidth() {
        return large() ? 150 : LIST_WIDTH;
    }

    /** Where a person's page starts, right of the list, and how wide it is. */
    private int personX() {
        return left() + PADDING + listWidth() + PADDING;
    }

    private int personWidth() {
        return panelWidth() - listWidth() - 3 * PADDING;
    }

    /**
     * The person's keys on the action bar under their page: modes and destructive actions at the left, primary actions at the right.
     * Every visible key shares {@code personWidth()} through {@link #spread} so nothing crosses into the list column under long labels.
     */
    private void placeKeys() {
        Button[] leftGroup = hiringPage == HIRING_STAFF
                ? new Button[]{personButton}
                : new Button[]{checkRefButton, offerPercentButton, roleButton};
        Button[] rightGroup = hiringPage == HIRING_STAFF
                ? new Button[]{transferRoleButton, transferButton, bonusButton}
                : new Button[]{personButton};
        List<Button> visible = new ArrayList<>();
        List<Integer> wanted = new ArrayList<>();
        for (Button key : leftGroup) {
            if (key.visible) {
                visible.add(key);
                wanted.add(wantKeyWidth(key));
            }
        }
        for (Button key : rightGroup) {
            if (key.visible) {
                visible.add(key);
                wanted.add(wantKeyWidth(key));
            }
        }
        if (!visible.isEmpty()) {
            int[] widths = spread(personWidth(), KEY_GAP, wanted.stream().mapToInt(Integer::intValue).toArray());
            for (int i = 0; i < visible.size(); i++) {
                visible.get(i).setWidth(widths[i]);
            }
        }
        rowFromLeft(personX(), keysTop(), BAR_HEIGHT, leftGroup);
        rowFromRight(left() + panelWidth() - PADDING, keysTop(), BAR_HEIGHT, rightGroup);
    }

    private int wantKeyWidth(Button key) {
        if (key == roleButton) {
            return fitRole();
        }
        int min = key == offerPercentButton ? 30 : key == transferRoleButton ? 50 : 34;
        return fit(min, key.getMessage());
    }

    /** The role key is as wide as its widest label, so it doesn't jump about as it cycles. */
    private int fitRole() {
        Component[] labels = java.util.Arrays.stream(Staff.Role.values()).map(role -> (Component) Component.translatable("emeraldstreet.company.hire_as",
                Component.translatable("emeraldstreet.staff.role." + role.id()))).toArray(Component[]::new);
        return Math.min(fit(60, labels), personWidth() - 36 - 44 - 2 * KEY_GAP);
    }

    /** Where the person's keys sit: the action bar. */
    private int keysTop() {
        return barY();
    }

    /** The portrait's height: shorter on the compact panel, to leave room for a card under it above the bar. */
    private static int portraitHeight() {
        return large() ? 64 : 42;
    }

    /**
     * A decision about the chosen member of staff, as the Boardroom's cards are: a raise they asked for, or a rival's offer that tempts
     * them. What's happening, the choice and the deadline, with what silence means. Null when nothing waits.
     */
    private Card decisionCard(TerminalCompany.PersonView person) {
        if (person == null || hiringPage != HIRING_STAFF) {
            return null;
        }
        long payday = company().daysToPayday();
        TerminalCompany.Approach offer = incomingOffer(person);
        if (offer.exists()) {
            String answer = offer.answer() == Offer.MATCH ? "match" : offer.answer() == Offer.LET_GO ? "let_go" : "none";
            return new Card(font()).title(Component.translatable("emeraldstreet.card.poach.title", offer.company()))
                    .text(Component.translatable("emeraldstreet.card.poach.text", Money.format(offer.pay()), Money.format(person.pay())), textColor(),
                            Glossary.POACHING.help())
                    .keys(grantButton, refuseButton)
                    .deadline(Component.translatable("emeraldstreet.card.poach." + answer, payday));
        }
        if (person.request() > 0) {
            String answer = person.answer() == Staff.GRANTED ? "grant" : person.answer() == Staff.REFUSED ? "refuse" : "none";
            return new Card(font()).title(Component.translatable("emeraldstreet.card.raise.title"))
                    .text(Component.translatable("emeraldstreet.card.raise.text", Money.format(person.pay()), Money.format(person.request())), textColor(),
                            Glossary.RAISE.help())
                    .keys(grantButton, refuseButton)
                    .deadline(Component.translatable("emeraldstreet.card.raise." + answer, payday));
        }
        return null;
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        extractHiring(graphics, left, top, mouseX, mouseY);
    }

    @Override
    void scroll(int rows) {
        if (chosen() != null && detailScroller.containsAny(mouseX(), mouseY())) {
            detailScroller.scroll(rows);
            return;
        }
        candidateOffset = Math.clamp(candidateOffset + rows, 0, Math.max(0, people().size() - peopleRows));
        refreshWidgets();
    }

    @Override
    void viewChanged() {
        fireArmed = false;
        if (!shown()) {
            detailScroller.reset();
        }
    }

    void resetDetail() {
        if (detailScroller != null) {
            detailScroller.reset();
        }
    }

    /** Turns to a page, keeping whoever was chosen: {@link #HIRING_STAFF}, {@link #HIRING_FOR_HIRE} or {@link #HIRING_RIVALS}. */
    void showPage(int page) {
        hiringPage = page;
    }

    /** Opens a member of staff's page, for the Overview's staff list, scrolling the list so they are visible. */
    void showStaff(String person) {
        chosenPerson = person;
        fireArmed = false;
        hiringPage = HIRING_STAFF;
        if (company() != null && peopleRows > 0) {
            List<TerminalCompany.PersonView> staff = company().staff();
            for (int i = 0; i < staff.size(); i++) {
                if (staff.get(i).id().equals(person)) {
                    if (i < candidateOffset) {
                        candidateOffset = i;
                    } else if (i >= candidateOffset + peopleRows) {
                        candidateOffset = i - peopleRows + 1;
                    }
                    break;
                }
            }
        }
        detailScroller.reset();
    }

    private void initHiringWidgets(int x, int y) {
        hiringWidgets.clear();
        peopleButtons.clear();
        pageTop = y;
        int listTop = y + LINE + 2;
        peopleRows = Math.min(MAX_PEOPLE_ROWS, (top() + pageBottom() - listTop) / PEOPLE_ROW_HEIGHT);
        int rowWidth = listWidth() - SCROLL_BAR - 2;
        for (int i = 0; i < MAX_PEOPLE_ROWS; i++) {
            int row = i;
            peopleButtons.add(add(button(Component.empty(), b -> choosePerson(candidateOffset + row))
                    .bounds(x, listTop + Math.min(i, peopleRows) * PEOPLE_ROW_HEIGHT, rowWidth, PEOPLE_ROW_HEIGHT - 1)
                    .row(() -> isChosen(candidateOffset + row))
                    .paint((graphics, b, color) -> paintPerson(graphics, b, candidateOffset + row, color)).build()));
        }
        Button[] bar = scrollBar(x + listWidth() - SCROLL_BAR, listTop, peopleRows * PEOPLE_ROW_HEIGHT - 1, b -> scroll(-1), b -> scroll(1));
        peopleUp = bar[0];
        peopleDown = bar[1];
        int detailTop = pageTop + portraitHeight() + 4;
        detailScroller = new Scroller(personX(), detailTop, personWidth(), Math.max(LINE, aboveBar() - detailTop), () -> placeCardKeys(hiringShown));
        // Placed along the foot of the person's page whenever the widgets are refreshed, each as wide as its label.
        int buttonY = keysTop();
        personButton = add(button(Component.empty(), b -> actOnPerson()).bounds(x, buttonY, 56, BAR_HEIGHT).build());
        roleButton = add(button(Component.empty(), b -> {
            Staff.Role[] roles = Staff.Role.values();
            do {
                hireRole = roles[(hireRole.ordinal() + 1) % roles.length];
            } while (!canHireAs(hireRole));
            refreshWidgets();
        }).bounds(x, buttonY, 92, BAR_HEIGHT).build());
        offerPercentButton = add(button(Component.empty(), b -> {
            offerIndex = (offerIndex + 1) % OFFER_PERCENTS.length;
            refreshWidgets();
        }).bounds(x, buttonY, 36, BAR_HEIGHT).help(Glossary.OFFER_PERCENT.help()).build());
        checkRefButton = add(button(Component.translatable("emeraldstreet.company.check_ref"), b -> checkReference())
                .bounds(x, buttonY, 54, BAR_HEIGHT).build());
        transferRoleButton = add(button(Component.empty(), b -> cycleTransferRole())
                .bounds(x, buttonY, 64, BAR_HEIGHT).build());
        transferButton = add(button(Component.translatable("emeraldstreet.company.move"), b -> transferSelected())
                .bounds(x, buttonY, 38, BAR_HEIGHT).help(Glossary.TRANSFER_ROLE.help()).build());
        bonusButton = add(button(Component.translatable("emeraldstreet.company.bonus"), b -> payBonusSelected())
                .bounds(x, buttonY, 42, BAR_HEIGHT).build());
        // On the card for a raise request or a rival's offer. The answer is heard on payday, so either can be pressed again until then.
        grantButton = add(button(Component.translatable("emeraldstreet.company.grant"), b -> answerRaise(true))
                .bounds(x, buttonY, 45, KEY_HEIGHT).choice().build());
        refuseButton = add(button(Component.translatable("emeraldstreet.company.refuse"), b -> answerRaise(false))
                .bounds(x, buttonY, 45, KEY_HEIGHT).choice().build());
        hiringWidgets.addAll(List.of(checkRefButton, transferRoleButton, transferButton, bonusButton, personButton, roleButton, offerPercentButton,
                grantButton, refuseButton));
    }

    /**
     * A row of the list: the role and name at the left, cut short if they must be, and the marks at the right, so a star or a question
     * waiting is never cut off. Its label stays the whole line for narration.
     */
    private void paintPerson(GuiGraphicsExtractor graphics, ThemedButton row, int index, int color) {
        List<TerminalCompany.PersonView> people = people();
        if (index >= people.size()) {
            return;
        }
        TerminalCompany.PersonView person = people.get(index);
        String marks = marks(person);
        String cue = hiringPage == HIRING_STAFF ? marks
                : Money.format(person.payAs(hireRole)) + (marks.isEmpty() ? "" : " " + marks);
        // Without a right cue the name has the whole row: a column of width 0 would share the room with it, halving it.
        Table table = cue.isEmpty() ? new Table(row.getX() + 4, row.getWidth() - 7, Cell.left(0))
                : new Table(row.getX() + 4, row.getWidth() - 7, Cell.left(0), Cell.right(font().width(cue)));
        int y = row.getY() + (row.getHeight() - 8) / 2;
        boolean lit = row.chosen() || row.isHoveredOrFocused();
        table.cell(graphics, font(), 0, y, rolePrefix(person) + person.name(), color);
        if (!cue.isEmpty()) {
            table.cell(graphics, font(), 1, y, cue, lit || hiringPage == HIRING_STAFF ? color : mutedColor());
        }
    }

    /** A tab was clicked: its list starts at the top, with nobody chosen. */
    void setHiringPage(int page) {
        hiringPage = page;
        candidateOffset = 0;
        chosenPerson = "";
        fireArmed = false;
        detailScroller.reset();
        refreshWidgets();
    }

    /** Who the Hiring app lists on its current page. */
    private List<TerminalCompany.PersonView> people() {
        if (company() == null || !company().hasCompany()) {
            return List.of();
        }
        return switch (hiringPage) {
            case HIRING_STAFF -> company().staff();
            case HIRING_RIVALS -> company().rivalry().rivals().stream().map(TerminalCompany.Rival::person).toList();
            default -> company().candidates();
        };
    }

    private TerminalCompany.Rivalry rivalry() {
        return company() == null ? TerminalCompany.Rivalry.NONE : company().rivalry();
    }

    /** The chosen person on the Rivals page, with where they work. */
    private TerminalCompany.Rival chosenRival() {
        TerminalCompany.PersonView person = hiringPage == HIRING_RIVALS ? chosen() : null;
        return person == null ? null : rivalry().rivals().stream().filter(rival -> rival.person() == person).findFirst().orElse(null);
    }

    /** A rival's offer to the chosen member of staff that is waiting for the owner's answer, or {@link TerminalCompany.Approach#NONE}. */
    private TerminalCompany.Approach incomingOffer(TerminalCompany.PersonView person) {
        return person == null ? TerminalCompany.Approach.NONE : rivalry().incomingFor(person.id());
    }

    /** Whether an offer can be made to this rival's member of staff now. The server checks again. */
    private boolean canOffer(TerminalCompany.Rival rival) {
        return rival != null && rival.approachable() && !rivalry().outgoing().exists();
    }

    private long offerPay(TerminalCompany.PersonView person) {
        return person.payAs(hireRole) * OFFER_PERCENTS[offerIndex] / 100;
    }

    /** The person whose page is open. The first on the list until someone is clicked, so the page is never empty. */
    private TerminalCompany.PersonView chosen() {
        List<TerminalCompany.PersonView> people = people();
        for (TerminalCompany.PersonView person : people) {
            if (person.id().equals(chosenPerson)) {
                return person;
            }
        }
        return people.isEmpty() ? null : people.getFirst();
    }

    private boolean isChosen(int index) {
        List<TerminalCompany.PersonView> people = people();
        return index < people.size() && people.get(index) == chosen();
    }

    private void choosePerson(int row) {
        List<TerminalCompany.PersonView> people = people();
        if (row >= people.size()) {
            return;
        }
        String nextId = people.get(row).id();
        boolean changed = !nextId.equals(chosenPerson);
        if (changed) {
            detailScroller.reset();
            fireArmed = false;
        }
        chosenPerson = nextId;
        if (hiringPage != HIRING_STAFF && !canHireAs(hireRole)) {
            hireRole = Staff.Role.WORKER;
        }
        refreshWidgets();
        if (changed) {
            narratePage();
        }
    }

    /** Only office types have managers and accountants, and only a grown company has places for crew leads. The server checks again. */
    private boolean canHireAs(Staff.Role role) {
        BusinessType type = company() == null ? null : BusinessType.byId(company().business());
        return switch (role) {
            case WORKER -> true;
            case MANAGER, ACCOUNTANT -> type != null && type.officeStaff();
            case LEAD -> company() != null && company().leads() < company().leadPlaces();
        };
    }

    /** Whether there is currently an open slot for hiring or poaching into this role. The server checks again. */
    private boolean hasVacancy(Staff.Role role) {
        BusinessType type = company() == null ? null : BusinessType.byId(company().business());
        if (type == null) {
            return false;
        }
        return switch (role) {
            case WORKER -> countRole(Staff.Role.WORKER) < type.teamSize();
            case MANAGER, ACCOUNTANT -> type.officeStaff() && countRole(role) == 0;
            case LEAD -> company().leads() < company().leadPlaces();
        };
    }

    /** Other roles that currently have an open slot for an internal transfer. The server checks again. */
    private List<Staff.Role> openTransferRoles(TerminalCompany.PersonView person) {
        BusinessType type = company() == null ? null : BusinessType.byId(company().business());
        if (type == null || person == null) {
            return List.of();
        }
        List<Staff.Role> open = new ArrayList<>();
        for (Staff.Role role : Staff.Role.values()) {
            if (role.id().equals(person.role())) {
                continue;
            }
            boolean room = switch (role) {
                case WORKER -> countRole(Staff.Role.WORKER) < type.teamSize();
                case MANAGER, ACCOUNTANT -> type.officeStaff() && countRole(role) == 0;
                case LEAD -> countRole(Staff.Role.LEAD) < company().leadPlaces();
            };
            if (room) {
                open.add(role);
            }
        }
        return open;
    }

    private void checkReference() {
        TerminalCompany.PersonView person = chosen();
        UUID id = person == null ? null : idOf(person);
        if (id != null && (hiringPage == HIRING_FOR_HIRE || hiringPage == HIRING_RIVALS)) {
            send(new TerminalAction.CheckReference(id));
        }
    }

    private void cycleTransferRole() {
        List<Staff.Role> open = openTransferRoles(chosen());
        if (open.size() <= 1) {
            return;
        }
        int next = (open.indexOf(transferRole) + 1) % open.size();
        transferRole = open.get(next);
        refreshWidgets();
    }

    private void transferSelected() {
        TerminalCompany.PersonView person = chosen();
        UUID id = person == null ? null : idOf(person);
        if (id != null && hiringPage == HIRING_STAFF && openTransferRoles(person).contains(transferRole)) {
            send(new TerminalAction.TransferRole(id, transferRole));
        }
    }

    private void payBonusSelected() {
        TerminalCompany.PersonView person = chosen();
        UUID id = person == null ? null : idOf(person);
        if (id != null && hiringPage == HIRING_STAFF) {
            send(new TerminalAction.PayBonus(id));
        }
    }

    private void actOnPerson() {
        TerminalCompany.PersonView person = chosen();
        UUID id = person == null ? null : idOf(person);
        if (id == null) {
            return;
        }
        if (hiringPage == HIRING_FOR_HIRE) {
            send(new TerminalAction.Hire(id, hireRole));
        } else if (hiringPage == HIRING_RIVALS) {
            // They stay chosen, so the page shows the offer going in.
            send(new TerminalAction.Poach(id, hireRole, offerPay(person)));
            return;
        } else {
            if (!fireArmed) {
                fireArmed = true;
                refreshWidgets();
                return;
            }
            fireArmed = false;
            send(new TerminalAction.Fire(id));
        }
        detailScroller.reset();
        chosenPerson = "";
    }

    private void answerRaise(boolean grant) {
        TerminalCompany.PersonView person = chosen();
        if (hiringPage != HIRING_STAFF) {
            return;
        }
        UUID id = person == null ? null : idOf(person);
        if (id == null) {
            return;
        }
        TerminalCompany.Approach offer = incomingOffer(person);
        if (offer.exists()) {
            // The same two buttons match a rival's offer or let them go.
            send(new TerminalAction.AnswerPoach(id, grant, offer.pay()));
        } else if (person.request() > 0) {
            send(new TerminalAction.AnswerRaise(id, grant, person.request()));
        }
    }

    String personLine(TerminalCompany.PersonView person, boolean chosen) {
        String marks = marks(person);
        return (chosen ? "> " : "") + rolePrefix(person) + person.name() + (marks.isEmpty() ? "" : " " + marks);
    }

    private static String rolePrefix(TerminalCompany.PersonView person) {
        return person.role().equals(Staff.Role.WORKER.id()) ? "" : "[" + person.role().substring(0, 1).toUpperCase(java.util.Locale.ROOT) + "] ";
    }

    /** What marks a person out on a list: someone waiting for an answer, or whoever this company is trying to poach. */
    private String marks(TerminalCompany.PersonView person) {
        TerminalCompany.Approach offer = incomingOffer(person);
        boolean waiting = offer.exists() ? offer.answer() == Offer.NO_ANSWER : person.request() > 0 && person.answer() == Staff.NO_ANSWER;
        boolean courted = hiringPage == HIRING_RIVALS && rivalry().outgoing().trader().equals(person.id());
        return waiting ? "(!)" : courted ? "*" : "";
    }

    /** A person's ID as the server sent it, or null if it somehow isn't one. */
    private static UUID idOf(TerminalCompany.PersonView person) {
        try {
            return UUID.fromString(person.id());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Someone's page: a villager portrait, their CV (self-claim and factual career history), exchange reputation clue,
     * optional paid reference check, and — for current staff — their weekly performance notes, morale causes, and
     * Manager advice tendency. A raise or rival offer waiting for an answer appears as a card under the portrait.
     */
    private void extractHiring(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        int x = left + PADDING;
        int y = pageTop;
        if (company() == null || !company().hasCompany()) {
            return;
        }
        boolean forHire = hiringPage == HIRING_FOR_HIRE;
        boolean rivals = hiringPage == HIRING_RIVALS;
        // Open role-slot strip above the list, sliding cleanly if wider than the list column.
        Component slots = roleSlotsLine();
        new Table(x, listWidth(), Cell.left(0)).cell(graphics, font(), 0, y + 1, slots, mutedColor());
        jargon(graphics, font(), x, y + 1, Math.min(listWidth(), font().width(slots)), LINE, Glossary.ROLE_SLOTS.help());
        if (people().isEmpty()) {
            String empty = forHire ? "emeraldstreet.company.no_candidates" : rivals ? "emeraldstreet.company.no_rivals" : "emeraldstreet.company.no_staff";
            new Column(graphics, font(), x, y + LINE + 4, listWidth()).text(Component.translatable(empty), mutedColor());
        }
        TerminalCompany.PersonView person = chosen();
        if (person == null) {
            return;
        }
        int pageX = personX();
        int pageWidth = personWidth();
        int portraitBottom = y + portraitHeight();
        inset(graphics, pageX, y, pageX + PORTRAIT_WIDTH, portraitBottom);
        Villager villager = portrait(person.look());
        if (villager != null) {
            InventoryScreen.extractEntityInInventoryFollowsMouse(graphics, pageX, y, pageX + PORTRAIT_WIDTH, portraitBottom, large() ? 27 : 18, 0.0625F,
                    mouseX, mouseY, villager);
        }

        // Beside the portrait: name, role/employer, daily pay, and reference or mood status.
        int textX = pageX + PORTRAIT_WIDTH + 6;
        int textWidth = pageWidth - PORTRAIT_WIDTH - 6;
        Column side = new Column(graphics, font(), textX, y + 1, textWidth);
        new Table(textX, textWidth, Cell.left(0)).cell(graphics, font(), 0, side.y(), Component.literal(person.name()), textColor());
        side.gap(LINE + 1);
        TerminalCompany.Rival rival = chosenRival();
        boolean striking = company().picket().strikers().contains(person.id());
        boolean moodExplained = false;
        if (forHire || rivals) {
            if (rival != null) {
                side.line(Component.translatable("emeraldstreet.company.works_at",
                        Component.translatable("emeraldstreet.staff.role." + person.role()), rival.employer()), costColor());
            }
            if (forHire || canOffer(rival)) {
                side.line(Component.translatable("emeraldstreet.company.asks_as", Money.format(person.payAs(hireRole)),
                        Component.translatable("emeraldstreet.staff.role." + hireRole.id())), forHire ? costColor() : textColor());
            } else {
                side.line(Component.translatable("emeraldstreet.company.asks", Money.format(person.payAs(hireRole))), textColor());
            }
            if (side.y() + LINE <= portraitBottom) {
                if (person.reference().checked()) {
                    side.line(Component.translatable("emeraldstreet.company.ref_checked_tag"), upColor());
                } else {
                    side.line(Component.translatable("emeraldstreet.company.ref_unchecked_fee", Money.format(company().referenceFee())), mutedColor())
                            .help(Glossary.CHECK_REFERENCE.help(Money.format(company().referenceFee())));
                }
            }
        } else {
            side.line(Component.translatable("emeraldstreet.staff.role." + person.role()), costColor());
            side.line(Component.translatable("emeraldstreet.company.paid_daily", Money.format(person.pay())), textColor());
            TerminalCompany.ReviewView rv = person.reviewView();
            if (card != null) {
                side.line(briefPulseLine(person, rv), pulseColor(person, rv));
                if (large() && person.mood() != Staff.NO_MOOD && side.y() + LINE <= portraitBottom) {
                    side.line(moodLine(person.mood(), rv.moodCauses()), person.mood() >= 2 ? downColor() : mutedColor())
                            .help(Glossary.MORALE.help());
                    moodExplained = true;
                }
            } else if (striking) {
                side.line(Component.translatable("emeraldstreet.staff.pulse.strike"), downColor()).help(Glossary.STRIKE.help());
            } else if (person.mood() != Staff.NO_MOOD) {
                side.line(Component.translatable("emeraldstreet.company.mood",
                        Component.translatable("emeraldstreet.staff.mood." + person.mood())),
                        person.mood() >= 2 ? downColor() : person.mood() == 1 ? costColor() : mutedColor()).help(Glossary.MORALE.help());
                moodExplained = true;
            }
        }

        detailScroller.begin(graphics);
        int startY = detailScroller.top();
        if (card != null) {
            card.place(detailScroller.x(), startY, detailScroller.inner());
            card.draw(graphics);
            startY = card.bottom() + 4;
        }
        Column col = new Column(graphics, font(), detailScroller.x(), startY, detailScroller.inner());
        boolean first = true;
        if (forHire || rivals) {
            if (rivals && rival != null) {
                first = section(col, "emeraldstreet.company.section_offer", costColor(), first);
                col.text(poachLine(rival), upColor());
                if (canOffer(rival)) {
                    col.help(Glossary.HEADHUNTER.help());
                }
            }
            if (person.reference().checked()) {
                first = drawReferenceSection(col, person.reference(), first);
            }
            first = drawCvSection(col, person, costColor(), first);
            drawReputationSection(col, person, first);
        } else {
            TerminalCompany.ReviewView rv = person.reviewView();
            first = section(col, "emeraldstreet.company.section_review", costColor(), first);
            if (rv.notes().isEmpty()) {
                col.text(Component.translatable(rv.output() == Staff.NO_REVIEW
                        ? "emeraldstreet.company.review_none_yet" : "emeraldstreet.company.review_pending_note"), mutedColor());
            } else {
                Component impression = impressionLine(rv);
                if (impression != null) {
                    col.line(impression, mutedColor());
                }
                TerminalCompany.NoteView latest = rv.notes().getFirst();
                int latestColor = striking ? downColor()
                        : latest.pulse() == Staff.PULSE_DRAGGING ? costColor() : textColor();
                col.text(Component.translatable("emeraldstreet.staff.note." + latest.key()), latestColor);
                if (rv.notes().size() >= 2) {
                    col.gap(2);
                    col.text(Component.translatable("emeraldstreet.company.review_prior",
                            Component.translatable("emeraldstreet.staff.note." + rv.notes().get(1).key())), mutedColor());
                }
                if (rv.notes().size() >= 3) {
                    col.gap(1);
                    col.text(Component.translatable("emeraldstreet.company.review_earlier",
                            Component.translatable("emeraldstreet.staff.note." + rv.notes().get(2).key())), mutedColor());
                }
            }
            if (rv.adviceTotal() >= PlayerCompany.AdviceRecord.MIN_CALLS) {
                col.gap(2);
                col.text(adviceTendencyLine(rv.adviceTotal(), rv.adviceBold(), rv.adviceCautious()), mutedColor());
            }
            if (person.mood() >= 1 || rv.transferStatus() > 0 || rv.bonusStatus() > 0) {
                first = section(col, "emeraldstreet.company.section_morale", costColor(), first);
                if (person.mood() >= 1) {
                    col.text(moodLine(person.mood(), rv.moodCauses()),
                            person.mood() >= 2 ? downColor() : costColor());
                    if (!moodExplained) {
                        col.help(Glossary.MORALE.help());
                    }
                }
                if (rv.bonusStatus() > 0) {
                    col.text(Component.translatable("emeraldstreet.company.bonus_ready_in", rv.bonusStatus()), mutedColor());
                }
                if (rv.transferStatus() > 0) {
                    col.text(Component.translatable("emeraldstreet.company.transfer_ready_in", rv.transferStatus()), mutedColor());
                }
            }
            if (person.reference().checked()) {
                first = drawReferenceSection(col, person.reference(), first);
            }
            drawBackgroundSection(col, person, first);
        }
        detailScroller.end(graphics, col.y() + 2);
    }

    private static boolean section(Column col, String headingKey, int color, boolean first) {
        if (!first) {
            col.gap(3).rule().gap(1);
        }
        col.line(Component.translatable(headingKey), color);
        return false;
    }

    private static boolean drawReferenceSection(Column col, TerminalCompany.ReferenceView ref, boolean first) {
        first = section(col, "emeraldstreet.company.section_reference", upColor(), first);
        int tell = Math.floorMod(ref.temperamentTell(), Staff.REFERENCE_TELLS);
        int val = Math.floorMod(ref.valueTier(), Staff.REFERENCE_VALUE_TIERS);
        int loy = Math.floorMod(ref.loyaltyNote(), Staff.REFERENCE_LOYALTY_NOTES);
        col.text(Component.translatable("emeraldstreet.staff.ref_tell." + tell), textColor());
        col.text(Component.translatable("emeraldstreet.company.ref_value_line",
                        Component.translatable("emeraldstreet.staff.ref_value." + val)),
                val == 0 ? upColor() : val == 2 ? costColor() : textColor());
        col.text(Component.translatable("emeraldstreet.company.ref_loyalty_line",
                        Component.translatable("emeraldstreet.staff.ref_loyalty." + loy)),
                loy == 0 ? upColor() : loy >= 2 ? costColor() : mutedColor());
        return first;
    }

    private boolean drawCvSection(Column col, TerminalCompany.PersonView person, int headingColor, boolean first) {
        first = section(col, "emeraldstreet.company.section_cv", headingColor, first);
        col.text(Component.translatable("emeraldstreet.company.cv_claim",
                        Component.translatable(Staff.claimKey(person.claim(), person.id()))), textColor())
                .help(Glossary.CV_CLAIM.help());
        col.gap(2);
        drawCareerLines(col, person.career(), textColor(), mutedColor());
        return first;
    }

    private boolean drawReputationSection(Column col, TerminalCompany.PersonView person, boolean first) {
        first = section(col, "emeraldstreet.company.section_reputation", costColor(), first);
        col.text(Component.translatable("emeraldstreet.staff.habit." + Math.floorMod(person.habitLine(), Staff.HABIT_LINES)), textColor())
                .help(Glossary.REPUTATION.help());
        return first;
    }

    private boolean drawBackgroundSection(Column col, TerminalCompany.PersonView person, boolean first) {
        first = section(col, "emeraldstreet.company.section_background", mutedColor(), first);
        col.text(Component.translatable("emeraldstreet.company.cv_claim",
                        Component.translatable(Staff.claimKey(person.claim(), person.id()))), mutedColor())
                .help(Glossary.CV_CLAIM.help());
        col.gap(1);
        col.text(Component.translatable("emeraldstreet.staff.habit." + Math.floorMod(person.habitLine(), Staff.HABIT_LINES)), mutedColor())
                .help(Glossary.REPUTATION.help());
        col.gap(2);
        drawCareerLines(col, person.career(), mutedColor(), mutedColor());
        return first;
    }

    private static void drawCareerLines(Column col, TerminalCompany.CareerView career, int primaryColor, int secondaryColor) {
        if (career.empty()) {
            col.text(Component.translatable("emeraldstreet.company.career_fresh"), secondaryColor);
        } else {
            col.text(Component.translatable("emeraldstreet.company.career_summary", career.jobsHeld(), career.weeksWorked(),
                    career.jobsQuit()), primaryColor);
            if (!career.lastEmployer().isEmpty()) {
                col.text(Component.translatable("emeraldstreet.company.career_last", career.lastEmployer()), secondaryColor);
            }
        }
    }

    private int pulseColor(TerminalCompany.PersonView person, TerminalCompany.ReviewView rv) {
        if (company() != null && company().picket().strikers().contains(person.id())) {
            return downColor();
        }
        return rv.latestPulse() == Staff.PULSE_DRAGGING ? costColor() : mutedColor();
    }

    private Component briefPulseLine(TerminalCompany.PersonView person, TerminalCompany.ReviewView rv) {
        if (company() != null && company().picket().strikers().contains(person.id())) {
            return Component.translatable("emeraldstreet.staff.pulse.strike");
        }
        if (rv.notes().isEmpty() && rv.output() == Staff.NO_REVIEW) {
            return Component.translatable("emeraldstreet.staff.pulse.new");
        }
        Component status = Component.translatable(rv.latestPulse() == Staff.PULSE_DRAGGING
                ? "emeraldstreet.staff.pulse.dragging"
                : rv.audited() ? "emeraldstreet.staff.pulse.audited" : "emeraldstreet.staff.pulse.reviewed");
        if (rv.confidence() < 0 || rv.confidence() >= Staff.CONFIDENCE_TIERS) {
            return status;
        }
        return Component.translatable("emeraldstreet.company.review_brief", status,
                Component.translatable("emeraldstreet.staff.confidence." + rv.confidence()));
    }

    /** Compact open-slot summary strip above the list (e.g. W 3/5 · M 0/1 · A 0/1 · L 0/1). */
    Component roleSlotsLine() {
        BusinessType type = BusinessType.byId(company().business());
        int workers = countRole(Staff.Role.WORKER);
        int maxWorkers = type == null ? 0 : type.teamSize();
        net.minecraft.network.chat.MutableComponent line = Component.translatable("emeraldstreet.company.slot.worker", workers, maxWorkers);
        if (type != null && type.officeStaff()) {
            line.append("  ").append(Component.translatable("emeraldstreet.company.slot.manager", countRole(Staff.Role.MANAGER)))
                    .append("  ").append(Component.translatable("emeraldstreet.company.slot.accountant", countRole(Staff.Role.ACCOUNTANT)));
        }
        if (company().leadPlaces() > 0) {
            line.append("  ").append(Component.translatable("emeraldstreet.company.slot.lead", company().leads(), company().leadPlaces()));
        }
        return line;
    }

    private int countRole(Staff.Role role) {
        return (int) company().staff().stream().filter(p -> p.role().equals(role.id())).count();
    }

    private static Component impressionLine(TerminalCompany.ReviewView rv) {
        if (rv.confidence() < 0 || rv.confidence() >= Staff.CONFIDENCE_TIERS) {
            return null;
        }
        Component conf = Component.translatable("emeraldstreet.staff.confidence." + rv.confidence());
        if (rv.audited()) {
            return Component.translatable("emeraldstreet.company.review_impression_audited", conf);
        }
        return Component.translatable("emeraldstreet.company.review_impression", conf);
    }

    private static Component moodLine(int mood, int causesMask) {
        Component word = Component.translatable("emeraldstreet.staff.mood." + mood);
        if (mood < 1 || causesMask == 0) {
            return Component.translatable("emeraldstreet.company.mood", word);
        }
        // Up to 2 most salient mood causes so the line stays compact.
        int[] priority = {Staff.CAUSE_MISSED_PAYDAY, Staff.CAUSE_REFUSED_RAISE, Staff.CAUSE_DEMOTED, Staff.CAUSE_UNDERPAID,
                Staff.CAUSE_GLOOMY_BOSS, Staff.CAUSE_LOW_SAVINGS, Staff.CAUSE_BAD_WEEK};
        String[] keys = {"missed_payday", "refused_raise", "demoted", "underpaid", "gloomy_boss", "low_savings", "bad_week"};
        List<Component> found = new ArrayList<>(2);
        for (int i = 0; i < priority.length && found.size() < 2; i++) {
            if ((causesMask & priority[i]) != 0) {
                found.add(Component.translatable("emeraldstreet.staff.cause." + keys[i]));
            }
        }
        if (found.isEmpty()) {
            return Component.translatable("emeraldstreet.company.mood", word);
        }
        Component joined = found.size() == 1 ? found.getFirst()
                : found.get(0).copy().append(", ").append(found.get(1));
        return Component.translatable("emeraldstreet.company.mood_causes", word, joined);
    }

    private static Component adviceTendencyLine(int total, int bold, int cautious) {
        if (bold * 3 >= total * 2) {
            return Component.translatable("emeraldstreet.company.advice_bold", bold, total);
        }
        if (cautious * 3 >= total * 2) {
            return Component.translatable("emeraldstreet.company.advice_cautious", cautious, total);
        }
        return Component.translatable("emeraldstreet.company.advice_balanced", bold, total);
    }

    /** Where an offer to a rival's member of staff stands, or what one would cost. */
    private Component poachLine(TerminalCompany.Rival rival) {
        TerminalCompany.Approach outgoing = rivalry().outgoing();
        if (outgoing.trader().equals(rival.person().id())) {
            return Component.translatable(outgoing.tempted() ? "emeraldstreet.company.offer_considering" : "emeraldstreet.company.offer_waiting",
                    Money.format(outgoing.pay()));
        }
        if (outgoing.exists()) {
            return Component.translatable("emeraldstreet.company.offer_elsewhere", outgoing.name());
        }
        if (!rival.approachable()) {
            return Component.translatable("emeraldstreet.company.not_approachable");
        }
        long pay = offerPay(rival.person());
        return Component.translatable("emeraldstreet.company.offering", Money.format(pay),
                Component.translatable("emeraldstreet.staff.role." + hireRole.id()), Money.format(pay * Offer.RETAINER_DAYS), Money.format(pay * Offer.FEE_DAYS));
    }

    /** A villager in a Banker's coat, dressed for the person's look. Null if the world isn't there to make one in. */
    private Villager portrait(String look) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return null;
        }
        return portraits.computeIfAbsent(look, key -> {
            Villager villager = new Villager(EntityTypes.VILLAGER, level);
            // Never in the world, so it gets an ID no real entity has, which rendering needs.
            villager.setId(-1000 - Trader.LOOKS.indexOf(key));
            RegistryAccess registries = level.registryAccess();
            VillagerData data = villager.getVillagerData()
                    .withType(registries, ResourceKey.create(Registries.VILLAGER_TYPE, Identifier.withDefaultNamespace(key)))
                    .withProfession(registries, ResourceKey.create(Registries.VILLAGER_PROFESSION, ModContent.BANKER_ID))
                    .withLevel(3);
            villager.setVillagerData(data);
            return villager;
        });
    }
}
