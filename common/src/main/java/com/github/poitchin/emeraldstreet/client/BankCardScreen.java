package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.BankCard;
import com.github.poitchin.emeraldstreet.content.ModContent;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.Locale;

/**
 * The bank card held up to look at ({@link HeldUpScreen}), drawn by {@link ClubCardRenderer} in the bank's green. It shows only what
 * the card itself carries, its owner's name and its number (a bank card carries its network's mark, never a face), and asks the server nothing: whether the card is still honoured is
 * for a villager to find out.
 */
public final class BankCardScreen extends HeldUpScreen {
    private final @Nullable BankCard card;
    private final String design;

    private BankCardScreen(@Nullable BankCard card, String design) {
        super(Component.translatable("item.emeraldstreet.bank_card"));
        this.card = card;
        this.design = design;
    }

    /** Holds up a card. The client's entrypoint gives this to the card item. */
    public static void open(ItemStack card) {
        Minecraft.getInstance().gui.setScreen(new BankCardScreen(card.get(ModContent.bankCard()), ModContent.cardLook(card)));
    }

    @Override
    protected float reach() {
        return ClubCardRenderer.REACH;
    }

    @Override
    public Component getNarrationMessage() {
        return card == null ? title : Component.translatable("emeraldstreet.club_card.narration", title, card.name());
    }

    @Override
    protected void picture(int x0, int y0, int x1, int y1, float width, float yaw, float pitch) {
        String number = card == null ? "0000 0000 0000 0000" : card.embossed();
        String name = card == null ? "" : card.name().toUpperCase(Locale.ROOT);
        minecraft.gameRenderer.gameRenderState().guiRenderState.addPicturesInPictureState(new ClubCardRenderer.State(
                ClubCardRenderer.Kind.bank(design),
                null, Component.translatable("emeraldstreet.bank_card.bank").getString(), number, name,
                Component.empty(), yaw, pitch, x0, y0, x1, y1, width / 2.0F));
    }
}
