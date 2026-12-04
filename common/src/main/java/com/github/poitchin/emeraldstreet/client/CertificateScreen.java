package com.github.poitchin.emeraldstreet.client;

import com.github.poitchin.emeraldstreet.content.CertificateItem;
import com.github.poitchin.emeraldstreet.content.ModContent;
import com.github.poitchin.emeraldstreet.market.Keepsake;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * A share certificate or a founder's certificate held up to look at ({@link HeldUpScreen}), drawn by {@link CertificateRenderer}. It
 * shows only the keepsake the certificate carries and asks the server nothing.
 */
public final class CertificateScreen extends HeldUpScreen {
    private final CertificateRenderer.Kind kind;
    private final @Nullable Keepsake keepsake;

    private CertificateScreen(Component title, CertificateRenderer.Kind kind, @Nullable Keepsake keepsake) {
        super(title);
        this.kind = kind;
        this.keepsake = keepsake;
    }

    /** Holds up a certificate. The client's entrypoint gives this to the certificate items. */
    public static void open(ItemStack certificate) {
        Keepsake keepsake = CertificateItem.keepsake(certificate);
        boolean founder = keepsake == null ? certificate.is(ModContent.foundersCertificate()) : keepsake.kind() == Keepsake.Kind.FOUNDER;
        Minecraft.getInstance().gui.setScreen(new CertificateScreen(certificate.getHoverName(),
                founder ? CertificateRenderer.Kind.FOUNDER : CertificateRenderer.Kind.SHARES, keepsake));
    }

    @Override
    protected float reach() {
        return CertificateRenderer.REACH;
    }

    @Override
    public Component getNarrationMessage() {
        if (showingBack()) {
            return CommonComponents.joinForNarration(title,
                    Component.translatable("emeraldstreet.certificate.back.heading"),
                    Component.translatable("emeraldstreet.certificate.back.notice"));
        }
        return CommonComponents.joinForNarration(title, CommonComponents.joinLines(CertificateItem.lines(keepsake, false)));
    }

    @Override
    protected void picture(int x0, int y0, int x1, int y1, float width, float yaw, float pitch) {
        minecraft.gameRenderer.gameRenderState().guiRenderState.addPicturesInPictureState(
                new CertificateRenderer.State(kind, keepsake, yaw, pitch, x0, y0, x1, y1, width / 2.0F));
    }
}
