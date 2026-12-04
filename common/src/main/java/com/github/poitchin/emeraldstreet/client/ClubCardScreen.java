package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.Purchase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.UUID;

/**
 * The Emerald Club card held up to look at ({@link HeldUpScreen}), drawn by {@link ClubCardRenderer}. It shows only what the card itself
 * carries, its buyer from the purchase, and asks the server nothing.
 */
public final class ClubCardScreen extends HeldUpScreen {
    private final @Nullable Purchase member;
    private final String number;

    private ClubCardScreen(@Nullable Purchase member) {
        super(Component.translatable("item.emeraldstreet.emerald_club_card"));
        this.member = member;
        this.number = number(member == null ? null : member.buyer());
    }

    /** Holds up a card. The client's entrypoint gives this to the card item. */
    public static void open(ItemStack card) {
        Minecraft.getInstance().gui.setScreen(new ClubCardScreen(card.get(ModContent.purchase())));
    }

    /**
     * The card's number, in four groups of four: from its member's ID, so their card always has the same one, and all noughts on a card
     * nobody bought. It stands for nothing: the club keeps no accounts by it.
     */
    static String number(@Nullable UUID member) {
        long bits = member == null ? 0 : member.getMostSignificantBits() ^ member.getLeastSignificantBits();
        String digits = String.format(Locale.ROOT, "%016d", Long.remainderUnsigned(bits, 10_000_000_000_000_000L));
        return digits.substring(0, 4) + " " + digits.substring(4, 8) + " " + digits.substring(8, 12) + " " + digits.substring(12);
    }

    @Override
    protected float reach() {
        return ClubCardRenderer.REACH;
    }

    @Override
    public Component getNarrationMessage() {
        Component front = member == null ? title : Component.translatable("emeraldstreet.club_card.narration", title, member.name());
        return showingBack() ? CommonComponents.joinForNarration(front, Component.translatable("item.emeraldstreet.emerald_club_card.small_print")) : front;
    }

    @Override
    protected void picture(int x0, int y0, int x1, int y1, float width, float yaw, float pitch) {
        RenderType face = member == null ? null : PortraitRenderer.skin(member, minecraft.playerSkinRenderCache());
        String name = member == null ? "" : member.name().toUpperCase(Locale.ROOT);
        minecraft.gameRenderer.gameRenderState().guiRenderState.addPicturesInPictureState(new ClubCardRenderer.State(ClubCardRenderer.Kind.CLUB, face,
                Component.translatable("emeraldstreet.club_card.club").getString(), number, name,
                Component.translatable("item.emeraldstreet.emerald_club_card.small_print"), yaw, pitch, x0, y0, x1, y1, width / 2.0F));
    }
}
