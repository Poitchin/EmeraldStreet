package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.WalletContents;
import com.github.poitchin.emeraldstreet.content.WalletItem;
import com.github.poitchin.emeraldstreet.content.WalletTooltip;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * A wallet's tooltip, drawn as a bundle's is and with its sprites: the cards in slots, newest first, three to a row, the picked one
 * highlighted and its name above them ({@link WalletItem#cardName}, so bank cards are told apart by holder and digits). No fill bar: a
 * wallet's room is counted in cards, and six slots show it.
 */
public class ClientWalletTooltip implements ClientTooltipComponent {
    private static final Identifier SLOT = Identifier.withDefaultNamespace("container/bundle/slot_background");
    private static final Identifier HIGHLIGHT_BACK = Identifier.withDefaultNamespace("container/bundle/slot_highlight_back");
    private static final Identifier HIGHLIGHT_FRONT = Identifier.withDefaultNamespace("container/bundle/slot_highlight_front");
    private static final int SLOT_SIZE = 24;
    private static final int COLUMNS = 3;
    private static final int MARGIN = 4;

    private final WalletContents contents;

    public ClientWalletTooltip(WalletTooltip tooltip) {
        this.contents = tooltip.contents();
    }

    private int rows() {
        return (contents.size() + COLUMNS - 1) / COLUMNS;
    }

    private int columns() {
        return Math.min(contents.size(), COLUMNS);
    }

    @Override
    public int getHeight(Font font) {
        return rows() * SLOT_SIZE + MARGIN;
    }

    @Override
    public int getWidth(Font font) {
        return COLUMNS * SLOT_SIZE;
    }

    @Override
    public boolean showTooltipWithItemInHand() {
        return true;
    }

    @Override
    public void extractImage(Font font, int x, int y, int w, int h, GuiGraphicsExtractor graphics) {
        List<ItemStack> cards = contents.newestFirst();
        int left = x + (w - columns() * SLOT_SIZE) / 2;
        for (int i = 0; i < cards.size(); i++) {
            int slotX = left + (i % COLUMNS) * SLOT_SIZE;
            int slotY = y + (i / COLUMNS) * SLOT_SIZE;
            boolean picked = i == contents.selected();
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, picked ? HIGHLIGHT_BACK : SLOT, slotX, slotY, SLOT_SIZE, SLOT_SIZE);
            graphics.item(cards.get(i), slotX + MARGIN, slotY + MARGIN, i);
            if (picked) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HIGHLIGHT_FRONT, slotX, slotY, SLOT_SIZE, SLOT_SIZE);
            }
        }
        ItemStack picked = contents.selectedCard();
        if (picked != null) {
            Component name = WalletItem.cardName(picked);
            int width = font.width(name.getVisualOrderText());
            graphics.tooltip(font, List.of(ClientTooltipComponent.create(name.getVisualOrderText())), x + w / 2 - 12 - width / 2, y - 15,
                    DefaultTooltipPositioner.INSTANCE, picked.get(DataComponents.TOOLTIP_STYLE), false);
        }
    }
}
