package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Advice;
import com.github.poitchin.emeraldstreet.market.Dig;
import com.github.poitchin.emeraldstreet.market.Harvest;
import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.market.PlayerCompany;
import com.github.poitchin.emeraldstreet.market.Scandal;
import com.github.poitchin.emeraldstreet.market.Shelves;
import com.github.poitchin.emeraldstreet.market.Staff;
import com.github.poitchin.emeraldstreet.market.Venture;
import com.github.poitchin.emeraldstreet.market.Voyage;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.NewsText;
import com.github.poitchin.emeraldstreet.network.TerminalCompany;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import java.util.ArrayList;
import java.util.List;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The Firm's Decisions tab: the owner's decisions as head of the company, and a scandal or a strike when one waits for an answer. Each is a
 * {@link TerminalApp.Card}, in the same order whatever the company: what's happening, the signal, the manager's advice, the choice, and the
 * deadline. A five-step signal is drawn as pips beside the word it already was, and nothing is shown that the packet didn't say in words.
 */
final class BoardroomApp extends TerminalApp {
    /**
     * What kind of card the Firm's Decisions tab displays in order. Package-private for unit tests.
     */
    enum CardKind {
        SCANDAL,
        STRIKE,
        BUSINESS
    }

    /** Every key the Boardroom has, which a card shows while it's on the page. */
    private final List<Button> allKeys = new ArrayList<>();
    private final List<Button> destinationButtons = new ArrayList<>();
    private Button pushButton;
    private Button turnBackButton;
    private final List<Button> cropButtons = new ArrayList<>();
    private Button insureButton;
    private final List<Button> depthButtons = new ArrayList<>();
    private Button inspectButton;
    private final List<Button> goodsButtons = new ArrayList<>();
    private Button pivotButton;
    private Button discloseButton;
    private Button coverUpButton;
    private Button grantStrikeButton;
    private Button refuseStrikeButton;

    /** Switches between a scandal and a strike, when the Boardroom has both to answer. */
    private Button crisisButton;
    private boolean showingStrike;
    private Scroller cardsScroller;
    private boolean boardShown;

    BoardroomApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        initBoardroomWidgets(x, y);
    }

    @Override
    void refresh(boolean shown) {
        this.boardShown = shown;
        boolean scandal = shown && company() != null && company().scandalPending();
        boolean strike = shown && company() != null && company().picket().exists();
        if (!strike) {
            showingStrike = false;
        }
        crisisButton.visible = scandal && strike;
        crisisButton.setMessage(Component.translatable(strikePage() ? "emeraldstreet.strike.show_scandal" : "emeraldstreet.strike.show_strike"));
        cardsScroller.refresh(shown);
        placeCardKeys(shown);
    }

    /** Places every card's keys at their scrolled positions and hides any that have scrolled outside the viewport. */
    private void placeCardKeys(boolean shown) {
        for (Button key : allKeys) {
            key.visible = false;
        }
        if (!shown) {
            return;
        }
        for (Card card : layout()) {
            for (Button key : card.keys()) {
                cardsScroller.showInside(key, true);
            }
        }
    }

    @Override
    void scroll(int rows) {
        if (cardsScroller != null) {
            cardsScroller.scroll(rows);
        }
    }

    void resetScroll() {
        if (cardsScroller != null) {
            cardsScroller.reset();
        }
    }

    @Override
    void viewChanged() {
        if (!shown()) {
            showingStrike = false;
            resetScroll();
        }
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        if (company() == null || !company().hasCompany()) {
            return;
        }
        cardsScroller.begin(graphics);
        List<Card> cards = layout();
        if (cards.isEmpty()) {
            Column col = new Column(graphics, font(), cardsScroller.x(), cardsScroller.top() + 2, cardsScroller.inner())
                    .text(Component.translatable("emeraldstreet.voyage.nothing_to_decide"), mutedColor());
            cardsScroller.end(graphics, col.y() + 2);
            return;
        }
        for (Card card : cards) {
            card.draw(graphics);
        }
        cardsScroller.end(graphics, cards.getLast().bottom() + 2);
    }

    /** The cards on the page now, laid out down the scroller, with their keys labelled and moved into place. */
    private List<Card> layout() {
        List<Card> cards = cards();
        int x = cardsScroller.x();
        int y = cardsScroller.top();
        int width = cardsScroller.inner();
        for (Card card : cards) {
            y = card.place(x, y, width) + 4;
        }
        return cards;
    }

    /**
     * Builds the cards for whatever waits: any active crisis and the company's normal operating decisions, so a pending strike or
     * scandal never locks out farm, quarry, store, startup, or expedition choices.
     */
    private List<Card> cards() {
        if (company() == null || !company().hasCompany()) {
            return List.of();
        }
        boolean scandal = company().scandalPending();
        boolean scandalAnswered = company().scandalAnswer() != Scandal.NO_ANSWER;
        boolean strike = company().picket().exists();
        boolean strikeAnswered = company().picket().answer() != Staff.NO_ANSWER;
        boolean hasBusiness = company().farm().exists() || company().quarry().exists() || company().store().exists()
                || company().startup().exists() || company().expedition().exists();
        List<Card> list = new ArrayList<>();
        for (CardKind kind : cardOrder(scandal, scandalAnswered, strike, strikeAnswered, showingStrike, hasBusiness)) {
            switch (kind) {
                case SCANDAL -> list.add(scandalCard());
                case STRIKE -> list.add(strikeCard());
                case BUSINESS -> list.addAll(businessCards());
            }
        }
        return list;
    }

    /** Computes card display order: an already-answered single crisis yields top billing to normal operating decisions. */
    static List<CardKind> cardOrder(boolean scandal, boolean scandalAnswered, boolean strike, boolean strikeAnswered,
                                    boolean showingStrike, boolean hasBusiness) {
        CardKind crisis = strike && (showingStrike || !scandal) ? CardKind.STRIKE : scandal ? CardKind.SCANDAL : null;
        if (crisis == null) {
            return hasBusiness ? List.of(CardKind.BUSINESS) : List.of();
        }
        boolean singleAnswered = (scandal && !strike && scandalAnswered) || (strike && !scandal && strikeAnswered);
        if (!hasBusiness) {
            return List.of(crisis);
        }
        return singleAnswered ? List.of(CardKind.BUSINESS, crisis) : List.of(crisis, CardKind.BUSINESS);
    }

    private List<Card> businessCards() {
        if (company().farm().exists()) {
            return List.of(farmCard());
        }
        if (company().quarry().exists()) {
            return List.of(quarryCard());
        }
        if (company().store().exists()) {
            return List.of(storeCard());
        }
        if (company().startup().exists()) {
            return List.of(startupCard());
        }
        if (company().expedition().exists()) {
            return voyageCards();
        }
        return List.of();
    }

    /** Orders for a camped crew, and where the next voyage goes. Both are only requests: the server checks them. */
    private void initBoardroomWidgets(int x, int y) {
        allKeys.clear();
        destinationButtons.clear();
        pushButton = add(button(Component.translatable("emeraldstreet.voyage.push"), b -> send(new TerminalAction.VoyageOrders(true)))
                .bounds(x, y, 80, KEY_HEIGHT).choice().build());
        turnBackButton = add(button(Component.translatable("emeraldstreet.voyage.turn_back"), b -> send(new TerminalAction.VoyageOrders(false)))
                .bounds(x, y, 80, KEY_HEIGHT).choice().build());
        for (Voyage.Destination destination : Voyage.Destination.values()) {
            destinationButtons.add(add(button(Component.translatable("emeraldstreet.voyage.destination." + destination.id() + ".button"),
                    b -> send(new TerminalAction.SetDestination(destination.id())))
                    .help(Component.translatable("emeraldstreet.voyage.destination." + destination.id() + ".blurb")).bounds(x, y, 80, KEY_HEIGHT).choice().build()));
        }

        cropButtons.clear();
        for (Harvest.Crop crop : Harvest.Crop.values()) {
            cropButtons.add(add(button(Component.translatable("emeraldstreet.crop." + crop.id()),
                    b -> send(new TerminalAction.PlanCrop(crop.id(), farm().insureNext())))
                    .help(Component.translatable("emeraldstreet.crop." + crop.id() + ".blurb")).bounds(x, y, 60, KEY_HEIGHT).choice().build()));
        }
        insureButton = add(button(Component.empty(), b -> send(new TerminalAction.PlanCrop(farm().next(), !farm().insureNext())))
                .help(Glossary.INSURANCE.help()).bounds(x, y, 154, KEY_HEIGHT).build());

        depthButtons.clear();
        for (Dig.Depth depth : Dig.Depth.values()) {
            depthButtons.add(add(button(Component.translatable("emeraldstreet.dig.depth." + depth.id()),
                    b -> send(new TerminalAction.PlanDig(depth.id(), quarry().inspecting())))
                    .help(Component.translatable("emeraldstreet.dig.depth." + depth.id() + ".blurb")).bounds(x, y, 80, KEY_HEIGHT).choice().build()));
        }
        inspectButton = add(button(Component.empty(), b -> send(new TerminalAction.PlanDig(quarry().depth(), !quarry().inspecting())))
                .help(Glossary.INSPECTIONS.help()).bounds(x, y, 154, KEY_HEIGHT).build());

        goodsButtons.clear();
        for (Shelves.Goods kind : Shelves.Goods.values()) {
            goodsButtons.add(add(button(Component.translatable("emeraldstreet.shelves.goods." + kind.id()),
                    b -> send(new TerminalAction.StockShelves(kind.id())))
                    .help(Component.translatable("emeraldstreet.shelves.goods." + kind.id() + ".blurb")).bounds(x, y, 80, KEY_HEIGHT).choice().build()));
        }
        pivotButton = add(button(Component.empty(), b -> send(new TerminalAction.Pivot(!startup().pivotOrdered())))
                .help(Component.translatable("emeraldstreet.venture.blurb")).bounds(x, y, 154, KEY_HEIGHT).build());
        // Crisis choices remain editable until payday alongside the company's operating decisions.
        discloseButton = add(button(Component.translatable("emeraldstreet.scandal.disclose"),
                b -> send(new TerminalAction.AnswerScandal(false))).bounds(x, y, 80, KEY_HEIGHT).choice().build());
        coverUpButton = add(button(Component.translatable("emeraldstreet.scandal.cover_up"),
                b -> send(new TerminalAction.AnswerScandal(true))).help(Glossary.COVER_UP.help()).bounds(x, y, 80, KEY_HEIGHT).choice().build());
        grantStrikeButton = add(button(Component.translatable("emeraldstreet.strike.grant"),
                b -> send(new TerminalAction.AnswerStrike(true))).bounds(x, y, 80, KEY_HEIGHT).choice().build());
        refuseStrikeButton = add(button(Component.translatable("emeraldstreet.strike.refuse"),
                b -> send(new TerminalAction.AnswerStrike(false))).bounds(x, y, 80, KEY_HEIGHT).choice().build());
        allKeys.addAll(List.of(pushButton, turnBackButton));
        allKeys.addAll(destinationButtons);
        allKeys.addAll(cropButtons);
        allKeys.add(insureButton);
        allKeys.addAll(depthButtons);
        allKeys.add(inspectButton);
        allKeys.addAll(goodsButtons);
        allKeys.addAll(List.of(pivotButton, discloseButton, coverUpButton, grantStrikeButton, refuseStrikeButton));
        cardsScroller = new Scroller(x, y, pageWidth(), Math.max(LINE, top() + pageBottom() - y), () -> placeCardKeys(boardShown));
        // At the right end of the tab strip, where what changes how a page shows goes: it switches between the two crises.
        Component[] crises = {Component.translatable("emeraldstreet.strike.show_scandal"), Component.translatable("emeraldstreet.strike.show_strike")};
        int crisisWidth = Math.min(fit(50, crises), pageWidth() / 3);
        crisisButton = add(button(Component.empty(), b -> {
            showingStrike = !showingStrike;
            cardsScroller.reset();
            refreshWidgets();
            narratePage();
        }).bounds(left() + panelWidth() - PADDING - crisisWidth, y - UNDER_TABS, crisisWidth, TAB_HEIGHT).build());
    }

    /** Room the Firm's tab strip leaves at its right end for the crisis toggle while both a scandal and a strike wait. */
    int reservedTabRight() {
        return crisisButton != null && crisisButton.visible ? crisisButton.getWidth() + 4 : 0;
    }

    private TerminalCompany.Store store() {
        return company() == null ? TerminalCompany.Store.NONE : company().store();
    }

    private TerminalCompany.Startup startup() {
        return company() == null ? TerminalCompany.Startup.NONE : company().startup();
    }

    private TerminalCompany.Quarry quarry() {
        return company() == null ? TerminalCompany.Quarry.NONE : company().quarry();
    }

    private TerminalCompany.Farm farm() {
        return company() == null ? TerminalCompany.Farm.NONE : company().farm();
    }

    private boolean crewless() {
        return company().staff().stream().noneMatch(person -> person.role().equals(Staff.Role.WORKER.id()));
    }

    private Card card() {
        return new Card(font());
    }

    /** A co-op's fields: what's growing, how each crop sold at the last harvest, and what to plant next. Co-ops have no manager. */
    private Card farmCard() {
        TerminalCompany.Farm farm = farm();
        Component crop = Component.translatable("emeraldstreet.crop." + farm.planted());
        Component line = crewless() ? Component.translatable("emeraldstreet.crop.no_workers")
                : farm.fallow() ? Component.translatable("emeraldstreet.crop.fallow")
                : Component.translatable(farm.insured() ? "emeraldstreet.crop.growing_insured" : "emeraldstreet.crop.growing", crop, company().daysToPayday());
        // The plants grow from seed on the day after a harvest to ripe on the eve of the next, which the line says in days.
        int growth = PlayerCompany.PAYDAY_INTERVAL - (int) Math.min(company().daysToPayday(), PlayerCompany.PAYDAY_INTERVAL);
        int stage = crewless() || farm.fallow() ? -1
                : Math.clamp(growth * Card.Sprouts.RIPE / (PlayerCompany.PAYDAY_INTERVAL - 1), 0, Card.Sprouts.RIPE);
        Component packet = Component.translatable("emeraldstreet.crop.packet", crop);
        Component slogan = Component.translatable("emeraldstreet.crop." + farm.planted() + ".slogan");
        Card card = card().title(Component.translatable("emeraldstreet.card.farm.title"))
                .sign(Card.SignKind.PACKET, packet, slogan, Component.translatable("emeraldstreet.narration.sign", packet, slogan),
                        new Card.Sprouts(stage))
                .text(line, textColor())
                .text(Component.translatable("emeraldstreet.crop.field", Money.format(farm.field())), costColor());
        Harvest.Crop[] crops = Harvest.Crop.values();
        for (int i = 0; i < crops.length; i++) {
            int tier = farm.priceTier(crops[i]);
            card.signalLine(Component.translatable("emeraldstreet.crop." + crops[i].id()), tier, Component.translatable("emeraldstreet.crop.price." + tier));
            cropButtons.get(i).active = !crops[i].id().equals(farm.next());
        }
        insureButton.setMessage(Component.translatable(farm.insureNext() ? "emeraldstreet.crop.insurance_on" : "emeraldstreet.crop.insurance_off"));
        card.keys(cropButtons.toArray(Button[]::new)).keys(insureButton);
        if (large()) {
            card.text(Component.translatable("emeraldstreet.crop." + farm.next() + ".blurb"), mutedColor());
        }
        return card.deadline(farm.fallow() ? Component.translatable("emeraldstreet.card.farm.tomorrow")
                : Component.translatable("emeraldstreet.card.farm.payday", Component.translatable("emeraldstreet.crop." + farm.next()), company().daysToPayday()));
    }

    /** A quarry's depth and safety, and the last survey of the rock, which is all the owner learns of the danger. */
    private Card quarryCard() {
        TerminalCompany.Quarry quarry = quarry();
        Component depth = Component.translatable("emeraldstreet.dig.depth." + quarry.depth());
        Component line = crewless() ? Component.translatable("emeraldstreet.dig.no_workers")
                : Component.translatable(quarry.inspecting() ? "emeraldstreet.dig.inspected" : "emeraldstreet.dig.uninspected");
        Component site = Component.translatable("emeraldstreet.dig.site", depth);
        Component slogan = Component.translatable("emeraldstreet.dig.depth." + quarry.depth() + ".slogan");
        Component said = Component.translatable("emeraldstreet.narration.sign",
                Component.translatable(quarry.inspecting() ? "emeraldstreet.dig.digging" : "emeraldstreet.dig.digging_uninspected", depth), slogan);
        Card card = card().title(Component.translatable("emeraldstreet.card.quarry.title"))
                .sign(Card.SignKind.HAZARD, site, slogan, said, null)
                .text(line, textColor())
                .signal(Component.translatable("emeraldstreet.card.signal.rock"), quarry.rock(), Component.translatable("emeraldstreet.dig.rock." + quarry.rock()))
                .text(Component.translatable("emeraldstreet.dig.next_survey", company().daysToPayday()), mutedColor());
        Advice advice = quarry.advice();
        if (advice.given()) {
            // Their reasons never hint at their personality.
            Component plan = Component.translatable(Dig.advisedInspect(advice.choice()) ? "emeraldstreet.dig.advice.inspected" : "emeraldstreet.dig.advice.uninspected",
                    Component.translatable("emeraldstreet.dig.depth." + Dig.advisedDepth(advice.choice()).id()));
            card.advice(Component.translatable("emeraldstreet.dig.advice." + advice.line(), advice.advisor(), plan));
        }
        Dig.Depth[] depths = Dig.Depth.values();
        for (int i = 0; i < depths.length; i++) {
            depthButtons.get(i).active = !depths[i].id().equals(quarry.depth());
        }
        inspectButton.setMessage(Component.translatable(quarry.inspecting() ? "emeraldstreet.dig.inspect_on" : "emeraldstreet.dig.inspect_off"));
        card.keys(depthButtons.toArray(Button[]::new)).keys(inspectButton);
        if (large()) {
            card.text(Component.translatable("emeraldstreet.dig.depth." + quarry.depth() + ".blurb"), mutedColor());
        }
        return card.deadline(Component.translatable("emeraldstreet.card.tomorrow"));
    }

    /** A trading post's shelves, which sell with the market or against it. Its signal is the market's news, which it points to. */
    private Card storeCard() {
        TerminalCompany.Store store = store();
        Component goods = Component.translatable("emeraldstreet.shelves.goods." + store.goods());
        Component slogan = Component.translatable("emeraldstreet.shelves.goods." + store.goods() + ".slogan");
        Card card = card().title(Component.translatable("emeraldstreet.card.store.title"))
                .sign(Card.SignKind.AWNING, goods, slogan, Component.translatable("emeraldstreet.narration.sign",
                        Component.translatable("emeraldstreet.shelves.selling", goods), slogan), null);
        if (crewless()) {
            card.text(Component.translatable("emeraldstreet.shelves.no_workers"), textColor());
        }
        card.text(Component.translatable("emeraldstreet.shelves.news"), mutedColor(), Glossary.REGIMES.help());
        Advice advice = store.advice();
        if (advice.given() && advice.choice() >= 0 && advice.choice() < Shelves.Goods.values().length) {
            Component advised = Component.translatable("emeraldstreet.shelves.goods." + Shelves.Goods.values()[advice.choice()].id());
            card.advice(Component.translatable("emeraldstreet.shelves.advice." + advice.line(), advice.advisor(), advised));
        }
        Shelves.Goods[] all = Shelves.Goods.values();
        for (int i = 0; i < all.length; i++) {
            goodsButtons.get(i).active = !all[i].id().equals(store.goods());
        }
        card.keys(goodsButtons.toArray(Button[]::new));
        if (large()) {
            card.text(Component.translatable("emeraldstreet.shelves.goods." + store.goods() + ".blurb"), mutedColor());
        }
        return card.deadline(Component.translatable("emeraldstreet.card.restock"));
    }

    /** A startup's idea, which the owner only knows from its traction in words, and whether to pivot. */
    private Card startupCard() {
        TerminalCompany.Startup startup = startup();
        Component line = startup.rebuilding() > 0
                ? Component.translatable(crewless() ? "emeraldstreet.venture.rebuilding_no_workers" : "emeraldstreet.venture.rebuilding", startup.rebuilding())
                : crewless() ? Component.translatable("emeraldstreet.venture.no_workers")
                : Component.translatable("emeraldstreet.venture.selling");
        // "The idea", with the idea in italics, as a founder would say it.
        Card card = card().title(Component.translatable("emeraldstreet.card.startup.title",
                Component.translatable("emeraldstreet.card.startup.idea").withStyle(net.minecraft.ChatFormatting.ITALIC)));
        if (startup.rebuilding() == 0) {
            Component idea = NewsText.idea(startup.template(), startup.first(), startup.second());
            Component tagline = NewsText.tagline(startup.template(), startup.first(), startup.second());
            card.sign(Card.SignKind.SLIDE, Component.translatable("emeraldstreet.venture.wordmark", idea), tagline,
                    Component.translatable("emeraldstreet.venture.building", idea, tagline), null);
        } else {
            // While pivoting the new idea isn't chosen yet: its slide is a name scrambled in Minecraft's own magic letters.
            Component stealth = Component.translatable("emeraldstreet.venture.stealth");
            card.sign(Card.SignKind.SLIDE, Component.translatable("emeraldstreet.venture.stealth_name").withStyle(net.minecraft.ChatFormatting.OBFUSCATED),
                    stealth, stealth, null);
        }
        card.text(line, textColor());
        if (startup.runwayDays() >= 0) {
            // What the vault pays with no sales at all, which says nothing of the idea. Short is told before it bites.
            int weeks = startup.runwayDays() / PlayerCompany.PAYDAY_INTERVAL;
            card.text(weeks < 1 ? Component.translatable("emeraldstreet.venture.runway_out")
                    : weeks == 1 ? Component.translatable("emeraldstreet.venture.runway_one")
                    : Component.translatable("emeraldstreet.venture.runway", weeks), weeks < 4 ? costColor() : mutedColor());
        }
        if (startup.rebuilding() == 0) {
            if (startup.weeks() == 0) {
                card.signal(Component.translatable("emeraldstreet.card.signal.traction"), -1,
                        Component.translatable("emeraldstreet.card.traction_none"));
            } else if (startup.weeks() == 1) {
                card.signal(Component.translatable("emeraldstreet.card.signal.traction"), startup.traction(), Component.translatable("emeraldstreet.card.traction_one",
                        Component.translatable("emeraldstreet.venture.traction." + startup.traction())));
            } else {
                card.signal(Component.translatable("emeraldstreet.card.signal.traction"), startup.traction(), Component.translatable("emeraldstreet.card.traction",
                        Component.translatable("emeraldstreet.venture.traction." + startup.traction()), startup.weeks()));
            }
        }
        Advice advice = startup.advice();
        if (advice.given() && startup.rebuilding() == 0) {
            String said = advice.choice() == Venture.ADVISE_PIVOT ? "pivot" : "stay";
            card.advice(Component.translatable("emeraldstreet.venture.advice." + said + "." + advice.line(), advice.advisor()));
        }
        pivotButton.active = startup.rebuilding() == 0;
        pivotButton.setMessage(Component.translatable(startup.pivotOrdered() ? "emeraldstreet.venture.cancel_pivot" : "emeraldstreet.venture.pivot"));
        card.keys(pivotButton);
        if (startup.pivotOrdered()) {
            card.text(Component.translatable("emeraldstreet.venture.pivot_ordered"), costColor());
        }
        if (large()) {
            card.text(Component.translatable("emeraldstreet.venture.blurb"), mutedColor());
        }
        // When a pivot would start, and when the next report comes: never while rebuilding, when there's none.
        return card.deadline(startup.rebuilding() > 0 ? Component.translatable("emeraldstreet.card.next_report_rebuilding")
                : startup.pivotOrdered() ? Component.translatable("emeraldstreet.card.next_report_pivoting")
                : Component.translatable("emeraldstreet.card.next_report", company().daysToPayday()));
    }

    /**
     * An End expedition: where the crew are, how they feel about the leg ahead and, at a camp, the orders to push on or turn back. A
     * second card chooses the next voyage. The danger is shown only as the crew's mood. On the compact panel, a camp's orders leave no
     * room for the next voyage, which can wait until they're given.
     */
    private List<Card> voyageCards() {
        TerminalCompany.Expedition expedition = company().expedition();
        boolean crewless = crewless();
        Component where = Component.translatable("emeraldstreet.voyage.destination." + expedition.destination());
        Component line = switch (Voyage.Stage.parse(expedition.stage())) {
            case PORT -> crewless ? Component.translatable("emeraldstreet.voyage.stage.no_crew")
                    : Component.translatable("emeraldstreet.voyage.stage.port", Component.translatable("emeraldstreet.voyage.destination." + expedition.next()));
            case SAILING -> Component.translatable("emeraldstreet.voyage.stage.sailing", where, expedition.leg() + 1, expedition.legs(), expedition.daysLeft());
            case CAMPED -> Component.translatable("emeraldstreet.voyage.stage.camped", where, expedition.leg(), expedition.legs());
            case RETURNING -> Component.translatable("emeraldstreet.voyage.stage.returning", where, expedition.daysLeft());
        };
        boolean camp = expedition.awaitingOrders();
        // The chart: where the ship is bound, the route there with the ship on it, and the line above as the log's entry.
        Voyage.Stage stage = Voyage.Stage.parse(expedition.stage());
        Component bound = Component.translatable("emeraldstreet.voyage.destination."
                + (stage == Voyage.Stage.PORT ? expedition.next() : expedition.destination()) + ".button");
        Card.Route route = new Card.Route(expedition.legs(), stage == Voyage.Stage.PORT ? 0 : expedition.leg(),
                stage == Voyage.Stage.SAILING || stage == Voyage.Stage.RETURNING, stage == Voyage.Stage.RETURNING);
        Card voyage = card().title(Component.translatable(camp ? "emeraldstreet.card.voyage.camp" : "emeraldstreet.card.voyage.title"))
                .sign(Card.SignKind.CHART, bound, line.copy().withStyle(net.minecraft.ChatFormatting.ITALIC), textColor(),
                        Component.translatable("emeraldstreet.narration.sign", bound, line), route)
                .text(Component.translatable("emeraldstreet.voyage.hold", Money.format(expedition.hold())), costColor());
        if (expedition.mood() != Voyage.NO_MOOD && !crewless) {
            voyage.signal(Component.translatable("emeraldstreet.card.signal.crew"), expedition.mood(),
                    Component.translatable("emeraldstreet.voyage.mood." + expedition.mood()));
        }
        if (camp) {
            if (expedition.advice() != Voyage.NO_ADVICE) {
                // Their reasons never hint at their personality.
                String said = expedition.advice() == Voyage.ADVISE_PUSH ? "push" : "turn_back";
                voyage.advice(Component.translatable("emeraldstreet.voyage.advice." + said + "." + expedition.adviceLine(), expedition.advisor()));
            } else {
                voyage.text(Component.translatable("emeraldstreet.card.voyage.question"), mutedColor());
            }
            // The orders given so far look pressed in, and can still be changed until the crew act on them.
            // Until the owner answers, both keys are live, so they can confirm turning back, the default, and clear the badge.
            pushButton.active = !expedition.ordered() || !expedition.pushing();
            turnBackButton.active = !expedition.ordered() || expedition.pushing();
            voyage.keys(pushButton, turnBackButton).deadline(Component.translatable("emeraldstreet.card.voyage.deadline"));
        }
        Voyage.Destination[] destinations = Voyage.Destination.values();
        for (int i = 0; i < destinations.length; i++) {
            destinationButtons.get(i).active = !destinations[i].id().equals(expedition.next());
        }
        Card next = card().title(Component.translatable("emeraldstreet.voyage.next"))
                .keys(destinationButtons.toArray(Button[]::new))
                .text(Component.translatable("emeraldstreet.voyage.destination." + expedition.next() + ".blurb"), mutedColor());
        return List.of(voyage, next);
    }

    /** Creative accounting that came to light: what disclosing and covering up cost, and the answer so far. Never the odds of a day. */
    private Card scandalCard() {
        String answer = switch (company().scandalAnswer()) {
            case Scandal.DISCLOSE -> "answer_disclose";
            case Scandal.COVER_UP -> "answer_cover_up";
            default -> "answer_none";
        };
        // The answer given so far looks pressed in, and can be changed until payday.
        discloseButton.active = company().scandalAnswer() != Scandal.DISCLOSE;
        coverUpButton.active = company().scandalAnswer() != Scandal.COVER_UP;
        return card().title(Component.translatable("emeraldstreet.scandal.title"))
                .text(Component.translatable("emeraldstreet.scandal.explain"), mutedColor(), Glossary.SCANDAL.help())
                .text(Component.translatable("emeraldstreet.scandal.disclose_cost", Money.format(company().discloseCents())), textColor())
                .text(Component.translatable("emeraldstreet.scandal.cover_up_cost", Money.format(company().coverUpCents()),
                        Scandal.HIDDEN_DAYS, Money.format(company().exposedCents())), textColor(), Glossary.COVER_UP.help())
                .text(Component.translatable("emeraldstreet.scandal.who_talks"), mutedColor())
                .keys(discloseButton, coverUpButton)
                .deadline(Component.translatable("emeraldstreet.card.board_deadline", Component.translatable("emeraldstreet.scandal." + answer),
                        company().daysToAnswer()));
    }

    /** Whether the Boardroom shows a strike: whenever there is one, unless there's a scandal too and the owner chose that. */
    private boolean strikePage() {
        if (!shown() || company() == null || !company().picket().exists()) {
            return false;
        }
        return showingStrike || !company().scandalPending();
    }

    /** Staff working to rule: who they are, what they ask, and what refusing again would lead to. Never anyone's mood. */
    private Card strikeCard() {
        TerminalCompany.Picket picket = company().picket();
        List<Component> names = new ArrayList<>();
        List<Component> figures = new ArrayList<>();
        long extra = 0;
        for (TerminalCompany.PersonView person : company().staff()) {
            long demand = picket.demand(person.id());
            if (demand == 0) {
                continue;
            }
            long pay = person.pays().isEmpty() ? 0 : person.pays().getFirst();
            extra += demand - pay;
            names.add(Component.literal(person.name()));
            figures.add(Component.translatable("emeraldstreet.strike.demand", Money.format(pay), Money.format(demand)));
        }
        String answer = switch (picket.answer()) {
            case Staff.GRANTED -> "answer_grant";
            case Staff.REFUSED -> "answer_refuse";
            default -> "answer_none";
        };
        grantStrikeButton.active = picket.answer() != Staff.GRANTED;
        refuseStrikeButton.active = picket.answer() != Staff.REFUSED;
        return card().title(Component.translatable("emeraldstreet.strike.title"))
                .text(Component.translatable("emeraldstreet.strike.explain", picket.strikers().size()), mutedColor(), Glossary.STRIKE.help())
                .figures(names, figures)
                .text(Component.translatable("emeraldstreet.strike.extra", Money.format(extra)), textColor())
                .text(Component.translatable(picket.refusals() > 0 ? "emeraldstreet.strike.last_chance" : "emeraldstreet.strike.warning"),
                        picket.refusals() > 0 ? costColor() : mutedColor())
                .keys(grantStrikeButton, refuseStrikeButton)
                .deadline(Component.translatable("emeraldstreet.card.board_deadline", Component.translatable("emeraldstreet.strike." + answer),
                        company().daysToAnswer()));
    }
}
