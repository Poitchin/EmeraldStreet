package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Money;
import com.github.poitchin.emeraldstreet.network.NewsText;
import com.github.poitchin.emeraldstreet.network.TerminalAction;
import com.github.poitchin.emeraldstreet.network.TerminalUpdate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.locale.Language;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * The Shop: a shelf of the luxuries this server sells at the left, each with its picture and price, and a card for the one
 * chosen, with who made it, what it costs, what it does in small print, and the keys to buy it and to stop or start its weekly charge.
 * Every figure is the server's: a purchase names the price shown, and the server refuses it if that price has changed.
 */
final class ShopApp extends TerminalApp {
    private static final int ROW_HEIGHT = 20;
    private static final int MAX_ROWS = 12;
    private final List<Button> rows = new ArrayList<>();
    private final Map<String, ItemStack> pictures = new HashMap<>();
    private Button up;
    private Button down;
    private Scroller cardScroller;
    private Button buyButton;
    private Button renewButton;
    private int shownRows;
    private int offset;
    /** The luxury the card shows, by ID, or empty for the first on the shelf. */
    private String chosen = "";

    ShopApp(TerminalScreen screen) {
        super(screen);
    }

    @Override
    void init(int x, int y) {
        rows.clear();
        int listTop = y + 2;
        shownRows = Math.min(MAX_ROWS, (top() + pageBottom() - listTop) / ROW_HEIGHT);
        int rowWidth = LIST_WIDTH - SCROLL_BAR - 2;
        for (int i = 0; i < MAX_ROWS; i++) {
            int row = i;
            // A row's message is its luxury's name for accessibility/narration; the painter draws the picture and price.
            rows.add(add(button(Component.empty(), b -> choose(offset + row))
                    .bounds(x, listTop + Math.min(i, shownRows) * ROW_HEIGHT, rowWidth, ROW_HEIGHT - 1)
                    .row(() -> shelf(offset + row) != null && shelf(offset + row).id().equals(chosen().id()))
                    .paint((graphics, b, color) -> paintRow(graphics, b, offset + row, color))
                    .narrate(() -> shelf(offset + row) == null ? Component.empty() : price(shelf(offset + row))).build()));
        }
        Button[] bar = scrollBar(x + LIST_WIDTH - SCROLL_BAR, listTop, shownRows * ROW_HEIGHT - 1, b -> scroll(-1), b -> scroll(1));
        up = bar[0];
        down = bar[1];
        // The luxury's card scrolls as a whole, frame and all, as the Firm's cards do, when it runs past the action bar.
        cardScroller = new Scroller(chartX(), y, chartWidth(), Math.max(LINE, aboveBar() - y));
        // What to do with the luxury chosen goes on the action bar under its card, Buy last.
        buyButton = add(button(Component.translatable("emeraldstreet.shop.buy"), b -> buy())
                .bounds(0, barY(), fit(40, Component.translatable("emeraldstreet.shop.buy")), BAR_HEIGHT).help(Glossary.LUXURY.help()).build());
        renewButton = add(button(Component.empty(), b -> renew()).bounds(0, barY(), fit(40, Component.translatable("emeraldstreet.shop.renew"),
                Component.translatable("emeraldstreet.shop.cancel")), BAR_HEIGHT).help(Glossary.WEEKLY_CHARGE.help()).build());
    }

    private List<TerminalUpdate.Shelf> shelf() {
        return state().desk().shop().shelf();
    }

    private TerminalUpdate.Shelf shelf(int index) {
        return index >= 0 && index < shelf().size() ? shelf().get(index) : null;
    }

    /** The luxury the card shows: the one chosen, or the first if it's no longer sold. Null on an empty shelf. */
    private TerminalUpdate.Shelf chosen() {
        for (TerminalUpdate.Shelf luxury : shelf()) {
            if (luxury.id().equals(chosen)) {
                return luxury;
            }
        }
        return shelf().isEmpty() ? null : shelf().getFirst();
    }

    private void choose(int index) {
        TerminalUpdate.Shelf luxury = shelf(index);
        if (luxury != null) {
            boolean changed = !luxury.id().equals(chosen);
            if (changed) {
                cardScroller.reset();
            }
            chosen = luxury.id();
            refreshWidgets();
            if (changed) {
                narratePage();
            }
        }
    }

    @Override
    void refresh(boolean shown) {
        int count = shelf().size();
        offset = Math.clamp(offset, 0, Math.max(0, count - shownRows));
        for (int i = 0; i < rows.size(); i++) {
            TerminalUpdate.Shelf luxury = shelf(offset + i);
            Button row = rows.get(i);
            row.visible = shown && i < shownRows && luxury != null;
            row.setMessage(luxury == null ? Component.empty() : name(luxury));
        }
        up.visible = shown && count > shownRows;
        int rowWidth = up.visible ? LIST_WIDTH - SCROLL_BAR - 2 : LIST_WIDTH;
        rows.forEach(row -> row.setWidth(rowWidth));
        down.visible = up.visible;
        up.active = offset > 0;
        down.active = offset < count - shownRows;
        TerminalUpdate.Shelf luxury = chosen();
        cardScroller.refresh(shown && luxury != null);
        buyButton.visible = shown && luxury != null;
        renewButton.visible = shown && luxury != null && !luxury.plan().equals("none");
        if (luxury == null) {
            return;
        }
        // The server checks again, and refuses anything this page got wrong, but a key that can't work says so by not pressing.
        // A weekly luxury is bought once: after that, Renew brings it back.
        long spendable = state().desk().shop().spendable();
        buyButton.active = !luxury.soldOut() && luxury.plan().equals("none") && spendable >= luxury.totalCents();
        ((ThemedButton) buyButton).setHelp(luxury.soldOut()
                ? Component.translatable("emeraldstreet.shop.buy.sold_out")
                : !luxury.plan().equals("none")
                ? Component.translatable("emeraldstreet.shop.buy.subscribed")
                : spendable < luxury.totalCents()
                ? Component.translatable("emeraldstreet.shop.buy.short", Money.format(luxury.totalCents()),
                        Money.format(luxury.totalCents() - spendable))
                : Glossary.LUXURY.help());
        boolean renewing = luxury.plan().equals("on") || luxury.plan().equals("due");
        renewButton.setMessage(Component.translatable(renewing ? "emeraldstreet.shop.cancel" : "emeraldstreet.shop.renew"));
        int buyWant = fit(40, buyButton.getMessage());
        if (renewButton.visible) {
            int[] w = spread(chartWidth(), KEY_GAP, fit(40, renewButton.getMessage()), buyWant);
            renewButton.setWidth(w[0]);
            buyButton.setWidth(w[1]);
        } else {
            buyButton.setWidth(Math.min(buyWant, chartWidth()));
        }
        rowFromRight(left() + panelWidth() - PADDING, barY(), BAR_HEIGHT, renewButton, buyButton);
    }

    @Override
    void scroll(int rows) {
        if (chosen() != null && cardScroller != null && mouseX() >= chartX()) {
            cardScroller.scroll(rows);
            return;
        }
        offset = Math.clamp(offset + rows, 0, Math.max(0, shelf().size() - shownRows));
        refreshWidgets();
    }

    @Override
    void viewChanged() {
        if (!shown()) {
            offset = 0;
            cardScroller.reset();
        }
    }

    @Override
    void extract(GuiGraphicsExtractor graphics, int left, int top, int mouseX, int mouseY) {
        TerminalUpdate.Shop shop = state().desk().shop();
        Component spendable = Component.translatable("emeraldstreet.shop.spendable", Money.format(shop.spendable()));
        extractHeading(graphics, left, top, spendable, mutedColor());
        TerminalUpdate.Shelf luxury = chosen();
        if (luxury == null) {
            new Column(graphics, font(), left + PADDING, top + CONTENT_TOP + 2, pageWidth())
                    .text(Component.translatable("emeraldstreet.shop.empty"), mutedColor());
            return;
        }
        cardScroller.begin(graphics);
        Card card = card(luxury);
        card.place(cardScroller.x(), cardScroller.top(), cardScroller.inner());
        card.draw(graphics);
        cardScroller.end(graphics, card.bottom() + 2);
    }

    /** The chosen luxury's card, drawn inside {@link #cardScroller} so that a long one scrolls rather than running under the action bar. */
    private Card card(TerminalUpdate.Shelf luxury) {
        Card card = new Card(font()).title(name(luxury), Component.literal(luxury.maker()));
        card.text(luxury.maker().isEmpty() ? Component.translatable("emeraldstreet.shop.no_maker")
                : Component.translatable("emeraldstreet.shop.maker", companyName(luxury.maker())), mutedColor());
        card.text(price(luxury), costColor());
        if (luxury.taxCents() > 0 && !luxury.soldOut()) {
            card.text(tax(luxury), costColor());
            card.text(Component.translatable("emeraldstreet.shop.total", Money.format(luxury.totalCents())), costColor());
        }
        if (luxury.left() >= 0) {
            card.text(stock(luxury), luxury.soldOut() ? downColor() : costColor());
        }
        if (luxury.revised() && !luxury.soldOut()) {
            card.text(Component.translatable("emeraldstreet.shop.revised"), mutedColor());
        }
        String blurb = NewsText.luxuryKey(luxury.id()) + ".blurb";
        if (Language.getInstance().has(blurb)) {
            card.text(Component.translatable(blurb), textColor());
        }
        if (luxury.weeklyCents() > 0 || !luxury.plan().equals("none")) {
            card.text(Component.translatable("emeraldstreet.shop.plan." + luxury.plan()), luxury.plan().equals("off") ? downColor() : textColor());
        }
        if (luxury.waiting() > 0) {
            card.text(Component.translatable("emeraldstreet.shop.waiting", luxury.waiting()), costColor());
        }
        return card.deadline(Component.translatable("emeraldstreet.shop.small_print"));
    }

    private void paintRow(GuiGraphicsExtractor graphics, ThemedButton row, int index, int color) {
        TerminalUpdate.Shelf luxury = shelf(index);
        if (luxury == null) {
            return;
        }
        int x = row.getX() + 2;
        graphics.item(picture(luxury), x, row.getY() + (row.getHeight() - 16) / 2);
        int textX = x + 19;
        int room = row.getX() + row.getWidth() - 2 - textX;
        boolean lit = row.chosen() || row.isHoveredOrFocused();
        ThemedButton.slide(graphics, font(), name(luxury), textX, row.getY() + 1, room, color);
        ThemedButton.slide(graphics, font(), price(luxury), textX, row.getY() + 10, room, lit ? color : mutedColor());
    }

    /** How many of a limited edition are left, in words: "Only 3 left", "The last one", "Sold out". */
    private static Component stock(TerminalUpdate.Shelf luxury) {
        return switch (luxury.left()) {
            case 0 -> Component.translatable("emeraldstreet.shop.sold_out");
            case 1 -> Component.translatable("emeraldstreet.shop.last_one");
            default -> Component.translatable("emeraldstreet.shop.left", luxury.left());
        };
    }

    /** What it costs, and each week after the first if it charges weekly. Sold out, the shelf says so in place of a price. */
    private static Component price(TerminalUpdate.Shelf luxury) {
        if (luxury.soldOut()) {
            return Component.translatable("emeraldstreet.shop.sold_out");
        }
        return luxury.weeklyCents() > 0
                ? Component.translatable("emeraldstreet.shop.price_weekly", Money.format(luxury.priceCents()), Money.format(luxury.weeklyCents()))
                : Component.translatable("emeraldstreet.shop.price", Money.format(luxury.priceCents()));
    }

    /** The luxury tax on top of the price, and of each week if it charges weekly, which the Buy key and the receipt include. */
    private static Component tax(TerminalUpdate.Shelf luxury) {
        return luxury.weeklyTaxCents() > 0
                ? Component.translatable("emeraldstreet.shop.tax_weekly", Money.format(luxury.taxCents()), Money.format(luxury.weeklyTaxCents()))
                : Component.translatable("emeraldstreet.shop.tax", Money.format(luxury.taxCents()));
    }

    /** The luxury's own name from the lang file, or else its first item's, so that one from a datapack still reads as something. */
    private static Component name(TerminalUpdate.Shelf luxury) {
        if (Language.getInstance().has(NewsText.luxuryKey(luxury.id()))) {
            return NewsText.luxury(luxury.id());
        }
        return luxury.item().isEmpty() ? Component.literal(luxury.id()) : TargetNames.of("item", luxury.item());
    }

    private ItemStack picture(TerminalUpdate.Shelf luxury) {
        return pictures.computeIfAbsent(luxury.item(), item -> {
            Identifier id = Identifier.tryParse(item);
            return id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(ItemStack.EMPTY);
        });
    }

    private void buy() {
        TerminalUpdate.Shelf luxury = chosen();
        if (luxury != null) {
            send(new TerminalAction.ShopBuy(luxury.id(), luxury.totalCents()));
        }
    }

    private void renew() {
        TerminalUpdate.Shelf luxury = chosen();
        if (luxury != null) {
            send(new TerminalAction.ShopRenew(luxury.id(), !(luxury.plan().equals("on") || luxury.plan().equals("due"))));
        }
    }
}
