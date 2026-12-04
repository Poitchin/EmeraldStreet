package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.market.Notice;
import com.github.poitchin.emeraldstreet.network.NewsText;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

import static com.github.poitchin.emeraldstreet.client.TerminalStyle.*;

/**
 * A notice as it arrives: a short title from what it's about, and the first line of its text, in the Terminal's theme. The whole text is
 * in the Inbox. An urgent one says so in its title, so that it doesn't rest on the sound.
 */
final class NoticeToast implements Toast {
    private static final int WIDTH = 200;
    private static final int HEIGHT = 32;
    private static final long SHOWN_MILLIS = 5000;
    private static final long URGENT_MILLIS = 8000;

    private final String kind;
    private final boolean urgent;
    private final Component message;
    private Visibility visibility = Visibility.SHOW;

    NoticeToast(String key, List<String> args, boolean urgent) {
        this.kind = Notice.kind(key);
        this.urgent = urgent;
        this.message = NewsText.notice(key, args);
    }

    @Override
    public Visibility getWantedVisibility() {
        return visibility;
    }

    @Override
    public void update(ToastManager manager, long fullyVisibleForMs) {
        long shown = (long) ((urgent ? URGENT_MILLIS : SHOWN_MILLIS) * manager.getNotificationDisplayTimeMultiplier());
        visibility = fullyVisibleForMs < shown ? Visibility.SHOW : Visibility.HIDE;
    }

    @Override
    public int width() {
        return WIDTH;
    }

    @Override
    public int height() {
        return HEIGHT;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, Font font, long fullyVisibleForMs) {
        // A little Terminal of its own in the machine, a slip of the page in the ledger.
        blit(graphics, "toast", 0, 0, WIDTH, HEIGHT);
        blit(graphics, "icon/" + icon(kind), 7, 8, 16, 16);
        Component title = Component.translatable(urgent ? "emeraldstreet.toast.urgent" : "emeraldstreet.toast." + kind);
        graphics.text(font, title, 30, 7, urgent ? costColor() : textColor(), theme().shadow());
        int room = WIDTH - 36;
        List<FormattedCharSequence> lines = font.split(message, room);
        if (!lines.isEmpty()) {
            FormattedCharSequence first = lines.getFirst();
            if (lines.size() > 1) {
                // There's more in the Inbox.
                List<FormattedCharSequence> trimmed = font.split(message, Math.max(1, room - font.width("…")));
                first = FormattedCharSequence.composite(trimmed.isEmpty() ? first : trimmed.getFirst(), Component.literal("…").getVisualOrderText());
            }
            graphics.text(font, first, 30, 18, mutedColor(), theme().shadow());
        }
    }

    /** The desktop icon a notice's kind is drawn with. */
    static String icon(String kind) {
        return switch (kind) {
            case "company" -> "firm";
            case "ministry" -> "ministry";
            default -> "market";
        };
    }
}
