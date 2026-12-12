package com.github.poitchin.emeraldstreet.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Util;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Every button on the Terminal, drawn from the theme's sprites. It's still a {@link Button} with its label as its message, so the test
 * driver finds it by label like any other. Which sprite it uses depends on its {@link Kind} and state.
 */
final class ThemedButton extends Button {
    /** What a button is, which decides its sprites. */
    enum Kind {
        /**
         * A plain key: a cap standing on the screen, its shadow down and to the right. One of a set of choices ({@link Builder#choice})
         * that can't be pressed is the choice made, drawn pressed in with its label moved down with the cap; any other key that can't be
         * pressed is drawn flat and dull where it stands.
         */
        KEY,
        /** One of a row of pages. The page showing is the one that can't be pressed, and it's drawn joined to the page. */
        TAB,
        /** A line of a list, highlighted across its width when it's the one chosen. */
        ROW,
        /** The two halves of a list's scroll bar. Their labels stay {@code ^} and {@code v}, and an arrow is drawn instead. */
        SCROLL_UP, SCROLL_DOWN,
        /** A desktop icon: the app's picture over its name. */
        TILE,
        /**
         * One side of a toggle, whose sides sit side by side in one groove ({@link TerminalStyle#groove}, drawn by the page under them).
         * The side that's on stands in the groove as a slider; the others are only their label in it, lit while under the mouse.
         */
        TOGGLE
    }

    /** Draws a row's contents in place of its label, such as the cells of a table. Its label stays used for narration. */
    interface Painter {
        void paint(GuiGraphicsExtractor graphics, ThemedButton button, int color);
    }

    /**
     * A key's cap: the sprite less its skirt and its shadow, a column on the right and three rows below. Labels and icons are centred
     * on the cap's face, inside its one-pixel rim, so they sit in the middle of what is seen rather than of the sprite.
     */
    private static final int CAP_RIGHT = 1;
    private static final int CAP_BOTTOM = 2;

    private final Kind kind;
    private final BooleanSupplier chosen;
    /** Whether this key is one of a set of choices, so that while it can't be pressed it's the choice made. */
    private final boolean choice;
    private final Painter painter;
    /** The sprite drawn on the button, or null. A tile draws it above the label, a key left of it. */
    private final String icon;
    /** The label as set. Vanilla greys an inactive button's message, and the theme colours it instead. */
    private Component label;
    /** What the key or its jargon means, shown as the theme's tooltip and read after the label. Null for none. */
    private Component help;
    /** What a row or tile shows besides its label, read after it: a row's cells, an icon's badge. Null for nothing more. */
    private final Supplier<Component> value;
    /** A small mark in a tile's corner, such as the number key that opens it. Null for none. */
    private final String corner;

    private ThemedButton(Builder builder) {
        super(builder.x, builder.y, builder.width, builder.height, builder.label, builder.onPress, DEFAULT_NARRATION);
        this.kind = builder.kind;
        this.chosen = builder.chosen;
        this.choice = builder.choice;
        this.painter = builder.painter;
        this.icon = builder.icon;
        this.label = builder.label;
        this.help = builder.help;
        this.value = builder.value;
        this.corner = builder.corner;
    }

    /** Changes what the key means, for a key whose tooltip depends on the state. Null for none. */
    void setHelp(Component help) {
        this.help = help;
    }

    /**
     * The theme's tooltip, under the mouse while it's over the key, or under the key while it was reached with the keyboard. Vanilla's
     * own would be drawn in its colours, whatever the theme.
     */
    @Override
    protected void extractTooltipForNextRenderPass(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (help == null || !visible || !ClientPrefs.help()) {
            return;
        }
        if (isHovered()) {
            TerminalStyle.tooltip(graphics, Minecraft.getInstance().font, help, mouseX, mouseY);
        } else if (isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard()) {
            TerminalStyle.tooltip(graphics, Minecraft.getInstance().font, help, getX(), getY() + getHeight() + 12);
        }
    }

    /** The label, then what the row or tile shows besides it, so a painted row reads as it looks. */
    @Override
    protected MutableComponent createNarrationMessage() {
        Component extra = value == null ? null : value.get();
        Component said = TerminalStyle.forNarrator(label);
        if (extra == null || extra.getString().isBlank()) {
            return wrapDefaultNarrationMessage(said);
        }
        return wrapDefaultNarrationMessage(Component.translatable("emeraldstreet.narration.value", said, TerminalStyle.forNarrator(extra)));
    }

    @Override
    public void updateWidgetNarration(NarrationElementOutput output) {
        super.updateWidgetNarration(output);
        if (help != null) {
            output.add(NarratedElementType.HINT, help);
        }
    }

    /** Whether this is the row chosen, which is drawn highlighted across its width. */
    boolean chosen() {
        return chosen.getAsBoolean();
    }

    /** Which kind of button this is, for layout consistency checks. */
    Kind kind() {
        return kind;
    }

    @Override
    public void setMessage(Component message) {
        super.setMessage(message);
        label = message;
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        TerminalTheme theme = TerminalStyle.theme();
        boolean hot = isHoveredOrFocused();
        String sprite = switch (kind) {
            case KEY -> !active ? (choice ? "key_on" : "key_off") : hot ? "key_hover" : "key";
            case TAB -> !active ? "tab_on" : hot ? "tab_hover" : "tab";
            case ROW -> chosen.getAsBoolean() ? "row_on" : hot && active ? "row_hover" : "row";
            case SCROLL_UP, SCROLL_DOWN -> !active ? "scroll_off" : hot ? "scroll_hover" : "scroll";
            case TILE -> hot ? "tile_hover" : "tile";
            case TOGGLE -> chosen.getAsBoolean() ? "toggle_on" : hot ? "toggle_hover" : null;
        };
        if (sprite != null) {
            TerminalStyle.blit(graphics, sprite, getX(), getY(), getWidth(), getHeight());
        }
        Font font = Minecraft.getInstance().font;
        int color = switch (kind) {
            case KEY -> active ? theme.keyText() : choice ? theme.text() : theme.keyTextOff();
            case TAB -> active ? theme.keyTextOff() : theme.text();
            case ROW -> chosen.getAsBoolean() ? theme.text() : theme.keyText();
            case TOGGLE -> chosen.getAsBoolean() || hot ? theme.text() : theme.muted();
            default -> theme.keyText();
        };
        switch (kind) {
            case SCROLL_UP, SCROLL_DOWN -> {
                if (active) {
                    String arrow = kind == Kind.SCROLL_UP ? "arrow_up" : "arrow_down";
                    TerminalStyle.blit(graphics, arrow, getX() + (getWidth() - 6) / 2, getY() + (getHeight() - 4) / 2, 6, 4);
                }
            }
            case TILE -> {
                if (icon != null) {
                    TerminalStyle.blit(graphics, icon, capLeft(16), getY() + 8, 16, 16);
                }
                if (corner != null) {
                    graphics.text(font, corner, getX() + 4, getY() + 4, color, theme.shadow());
                }
                int textLeft = getX() + 2;
                int room = getWidth() - 4 - CAP_RIGHT;
                int textY = getY() + getHeight() - 16;
                if (font.width(label) > room) {
                    slide(graphics, font, label, textLeft, textY, room, color);
                } else {
                    graphics.text(font, label, capLeft(font.width(label) - 1), textY, color, theme.shadow());
                }
            }
            case ROW -> {
                if (painter != null) {
                    painter.paint(graphics, this, color);
                } else {
                    label(graphics, font, getX() + 4, color, false);
                }
            }
            default -> {
                if (icon != null) {
                    // The icon is 7 pixels drawn in the middle of a 9 by 9 sprite, then a gap, so the picture and the letters are centred
                    // together. Too wide to fit, the icon pins to the left and the label slides beside it.
                    int textWidth = font.width(label);
                    int totalWidth = 7 + 3 + textWidth - 1;
                    int minLeft = getX() + 2 + (pressedIn() ? 1 : 0);
                    int left = Math.max(minLeft, capLeft(totalWidth) - 1);
                    int right = getX() + getWidth() - 2 - (kind == Kind.KEY ? CAP_RIGHT : 0);
                    TerminalStyle.blit(graphics, icon, left, capTop(9), 9, 9);
                    int textLeft = left + 11;
                    int room = Math.max(1, right - textLeft);
                    if (textWidth > room) {
                        slide(graphics, font, label, textLeft, capTop(7), room, color);
                    } else {
                        graphics.text(font, label, textLeft, capTop(7), color, theme.shadow());
                    }
                } else {
                    label(graphics, font, 0, color, true);
                }
            }
        }
    }

    /** Whether this is a key drawn pressed in, the choice made, whose cap and label sit a pixel down and to the right. */
    private boolean pressedIn() {
        return kind == Kind.KEY && !active && choice;
    }

    /** Whether this is drawn as a cap with a skirt and a shadow, a key or a tile, rather than a row or a tab. */
    private boolean capped() {
        return kind == Kind.KEY || kind == Kind.TILE;
    }

    /** Where something {@code width} pixels wide starts to sit in the middle of the cap's face, or of a row or tab's width. */
    private int capLeft(int width) {
        if (!capped()) {
            return getX() + (getWidth() - width) / 2;
        }
        int face = getWidth() - 2 - CAP_RIGHT;
        return getX() + 1 + (face - width + 1) / 2 + (pressedIn() ? 1 : 0);
    }

    /** Where something {@code height} pixels tall starts to sit in the middle of the cap's face, or of a row or tab's height. */
    private int capTop(int height) {
        if (!capped()) {
            return getY() + (getHeight() - height) / 2;
        }
        int face = getHeight() - 2 - CAP_BOTTOM;
        return getY() + 1 + (face - height + 1) / 2 + (pressedIn() ? 1 : 0);
    }

    /**
     * The label in the middle of the cap, or scrolling across it when it's too wide to fit. A label's capitals are 7 pixels tall, and
     * {@link Font#width} counts a pixel's gap after the last letter, which is left out so the letters themselves are centred.
     */
    private void label(GuiGraphicsExtractor graphics, Font font, int x, int color, boolean centre) {
        Component message = label;
        int width = font.width(message);
        int y = capTop(7);
        int left = getX() + 2 + (pressedIn() ? 1 : 0);
        int room = getWidth() - 4 - (kind == Kind.KEY ? CAP_RIGHT : 0);
        if (width > room) {
            slide(graphics, font, message, left, y, room, color);
        } else {
            graphics.text(font, message, centre ? (capped() ? capLeft(width - 1) : getX() + getWidth() / 2 - width / 2) : x, y, color, TerminalStyle.theme().shadow());
        }
    }

    /**
     * Text at {@code x}, {@code y}, kept inside {@code room} pixels: too wide, it slides back and forth inside them, like vanilla's labels,
     * but in the theme's colour and shadow. Every key's label does this, and a painted row's text does it too, so that a long name is
     * read whole rather than cut.
     */
    static void slide(GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int room, int color) {
        int width = font.width(text);
        if (width <= room) {
            graphics.text(font, text, x, y, color, TerminalStyle.theme().shadow());
            return;
        }
        int travel = width - room;
        long period = 1000L + travel * 60L;
        double phase = Util.getMillis() % (2 * period) / (double) period;
        int offset = (int) Math.round(travel * (phase < 1 ? phase : 2 - phase));
        graphics.enableScissor(x, y - 1, x + room, y + 9);
        graphics.text(font, text, x - offset, y, color, TerminalStyle.theme().shadow());
        graphics.disableScissor();
    }

    /** Like {@link Button.Builder}, with what kind of button it is. */
    static final class Builder {
        private final Component label;
        private final OnPress onPress;
        private int x;
        private int y;
        private int width = 150;
        private int height = 20;
        private Component help;
        private Supplier<Component> value;
        private String corner;
        private Kind kind = Kind.KEY;
        private BooleanSupplier chosen = () -> false;
        private boolean choice;
        private Painter painter;
        private String icon;

        Builder(Component label, OnPress onPress) {
            this.label = label;
            this.onPress = onPress;
        }

        Builder bounds(int x, int y, int width, int height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            return this;
        }

        /** What the key means, shown as the theme's tooltip and read by the narrator: the place jargon is explained. */
        Builder help(Component help) {
            this.help = help;
            return this;
        }

        /** What the narrator reads after the label: a painted row's cells, or a tile's badge. */
        Builder narrate(Supplier<Component> value) {
            this.value = value;
            return this;
        }

        /** A small mark in a tile's corner. */
        Builder corner(String corner) {
            this.corner = corner;
            return this;
        }

        Builder kind(Kind kind) {
            this.kind = kind;
            return this;
        }

        /**
         * A key that's one of a set of choices, such as a crop or a page: while it can't be pressed it's the choice made, and drawn
         * pressed in rather than dead.
         */
        Builder choice() {
            this.choice = true;
            return this;
        }

        /** One side of a toggle, which is on while this holds. */
        Builder toggle(BooleanSupplier on) {
            this.kind = Kind.TOGGLE;
            this.chosen = on;
            return this;
        }

        /** A row that's highlighted while this holds. */
        Builder row(BooleanSupplier chosen) {
            this.kind = Kind.ROW;
            this.chosen = chosen;
            return this;
        }

        /** A row whose contents this draws, in place of its label. */
        Builder paint(Painter painter) {
            this.painter = painter;
            return this;
        }

        Builder icon(String icon) {
            this.icon = icon;
            return this;
        }

        ThemedButton build() {
            return new ThemedButton(this);
        }
    }
}
