package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.market.Keepsake;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

import java.util.List;
import java.util.function.Consumer;

/**
 * A share certificate or a founder's certificate: a print of one moment, for an item frame. Nothing on the server reads it back, so it
 * can't be redeemed, traded on or checked, and its tooltip says so. One with no keepsake, as the creative tab gives it, is blank. Used,
 * it's held up to look at, turned in the hand and over to its back (client/CertificateScreen), and that is all.
 */
public class CertificateItem extends Item {
    /** Holds the certificate up to look at. Set by the client, so that this class never names a client class. */
    public static Consumer<ItemStack> viewer = stack -> {
    };

    public CertificateItem(Properties properties) {
        super(properties);
    }

    public static Keepsake keepsake(ItemStack stack) {
        return stack.get(ModContent.keepsake());
    }

    /**
     * The company a keepsake names: a listed company's name is a lang key, read in the reader's language, and a player's company's is
     * its own words, kept as they are.
     */
    public static Component company(Keepsake keepsake) {
        return Component.translatableWithFallback(keepsake.company(), keepsake.company().isEmpty() ? keepsake.ticker() : keepsake.company());
    }

    /** The lines a keepsake reads, for the tooltip and for a trophy used by hand. */
    public static List<Component> lines(Keepsake keepsake, boolean trophy) {
        if (keepsake == null) {
            return List.of(Component.translatable(trophy ? "emeraldstreet.trophy.blank" : "emeraldstreet.certificate.blank"));
        }
        Component holder = keepsake.holder().isEmpty() ? Component.translatable("emeraldstreet.rankings.anonymous")
                : Component.literal(keepsake.holder());
        return switch (keepsake.kind()) {
            case SHARES -> List.of(
                    Component.translatable("emeraldstreet.certificate.shares", keepsake.shares(), company(keepsake), keepsake.ticker()),
                    Component.translatable("emeraldstreet.certificate.held", holder, keepsake.date()));
            case FOUNDER -> List.of(
                    Component.translatable("emeraldstreet.certificate.founder", company(keepsake), keepsake.ticker()),
                    Component.translatable("emeraldstreet.certificate.listed", holder, keepsake.date(), keepsake.shares()));
            case TROPHY -> List.of(
                    Component.translatable("emeraldstreet.trophy.winner", holder),
                    Component.translatable("emeraldstreet.trophy.week", keepsake.date()));
        };
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide()) {
            viewer.accept(player.getItemInHand(hand).copy());
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        Keepsake keepsake = keepsake(stack);
        lines(keepsake, false).forEach(line -> tooltip.accept(line.copy().withStyle(ChatFormatting.GRAY)));
        if (keepsake != null) {
            tooltip.accept(Component.translatable("emeraldstreet.certificate.decorative").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        }
    }
}
