package com.github.poitchin.emeraldstreet.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * A text box drawn from the theme's sprites and colours. Vanilla draws its own sprite only when {@link #isBordered()}, so this reports
 * false there and draws the theme's, while keeping the bordered box's inner width and nudging its text down and right so it sits centred
 * inside the field's rim rather than tight against the upper left corner.
 */
final class ThemedBox extends EditBox {
    /** Extra inset beyond vanilla's bordered (4, (height - 8) / 2) position, clearing the two-pixel top/left bevel and centring 7px capitals. */
    private static final int PAD_X = 1;
    private static final int PAD_Y = 1;

    private Component hint;

    ThemedBox(Font font, int x, int y, int width, int height, Component narration) {
        super(font, x, y, width, height, narration);
    }

    @Override
    public void setHint(Component hint) {
        this.hint = hint;
    }

    @Override
    public boolean isBordered() {
        return false;
    }

    @Override
    public int getInnerWidth() {
        return getWidth() - 8 - 2 * PAD_X;
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        super.onClick(new MouseButtonEvent(event.x() - PAD_X, event.y() - PAD_Y, event.buttonInfo()), doubleClick);
    }

    @Override
    protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
        super.onDrag(new MouseButtonEvent(event.x() - PAD_X, event.y() - PAD_Y, event.buttonInfo()), dragX, dragY);
    }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        if (!isVisible()) {
            return;
        }
        TerminalTheme theme = TerminalStyle.theme();
        TerminalStyle.blit(graphics, isFocused() ? "field_on" : "field", getX(), getY(), getWidth(), getHeight());
        setTextColor(theme.text());
        setTextColorUneditable(theme.muted());
        setTextShadow(theme.shadow());
        graphics.pose().pushMatrix();
        graphics.pose().translate(PAD_X, PAD_Y);
        super.extractWidgetRenderState(graphics, mouseX, mouseY, a);
        // Vanilla draws the hint with a shadow whatever the theme, so it's drawn here instead.
        if (hint != null && getValue().isEmpty() && !isFocused()) {
            graphics.text(Minecraft.getInstance().font, hint, getX() + 4, getY() + (getHeight() - 8) / 2, theme.muted(), theme.shadow());
        }
        graphics.pose().popMatrix();
    }
}
