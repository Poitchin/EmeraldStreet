package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.content.Purchase;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * The deed to a Nether estate held up to look at ({@link HeldUpScreen}), drawn by {@link DeedRenderer}. It shows only what the deed
 * carries, its buyer and its number from the purchase, and asks the server nothing.
 */
public final class DeedScreen extends HeldUpScreen {
    private final @Nullable Purchase owner;

    private DeedScreen(@Nullable Purchase owner) {
        super(Component.translatable("item.emeraldstreet.estate_deed"));
        this.owner = owner;
    }

    /** Holds up a deed. The client's entrypoint gives this to the deed item. */
    public static void open(ItemStack deed) {
        Minecraft.getInstance().gui.setScreen(new DeedScreen(deed.get(ModContent.purchase())));
    }

    @Override
    protected float reach() {
        return DeedRenderer.REACH;
    }

    @Override
    public Component getNarrationMessage() {
        if (showingBack()) {
            return CommonComponents.joinForNarration(title,
                    Component.translatable("emeraldstreet.deed.docket"),
                    owner == null ? Component.translatable("item.emeraldstreet.estate_deed.small_print")
                            : Component.translatable("emeraldstreet.luxury.bought_by", owner.name()));
        }
        return owner == null ? title : Component.translatable("emeraldstreet.club_card.narration", title, owner.name());
    }

    @Override
    protected void picture(int x0, int y0, int x1, int y1, float width, float yaw, float pitch) {
        minecraft.gameRenderer.gameRenderState().guiRenderState.addPicturesInPictureState(
                new DeedRenderer.State(owner, yaw, pitch, x0, y0, x1, y1, width / 2.0F));
    }
}
