package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.market.Achievements;
import com.github.poitchin.emeraldstreet.market.Edition;
import com.github.poitchin.emeraldstreet.server.ExchangeData;
import com.github.poitchin.emeraldstreet.server.TerminalService;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

import java.util.function.Consumer;

/**
 * The exchange's paper. Its edition is a data component of IDs and arguments, translated by whoever reads it, and it stays as printed.
 * A paper with no edition, as a Banker's trade or the creative tab gives it, is printed with today's the first time it's in a player's
 * inventory. It has no value on the exchange.
 */
public class NewspaperItem extends Item {
    /** Opens the paper's page. Set by the client, so that this class never names a client class. */
    public static Consumer<Edition> reader = edition -> {
    };

    public NewspaperItem(Properties properties) {
        super(properties);
    }

    /** Today's paper, as a paper stack hands it out. */
    public static ItemStack today(ServerLevel level) {
        ItemStack paper = new ItemStack(ModContent.newspaper());
        paper.set(ModContent.edition(), Edition.print(ExchangeData.get(level.getServer()).exchange()));
        return paper;
    }

    public static Edition edition(ItemStack stack) {
        return stack.get(ModContent.edition());
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        Edition edition = edition(player.getItemInHand(hand));
        if (level.isClientSide() && edition != null) {
            reader.accept(edition);
        }
        return InteractionResult.SUCCESS;
    }

    /** Sneaking, a paper pins to the wall it's used on, or onto pinned papers with room. Otherwise it's read, as {@link #use} does. */
    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null || !player.isSecondaryUseActive()
                || !PinnedPapersBlock.pin(context.getLevel(), player, context.getClickedPos(), context.getClickedFace(), context.getItemInHand())) {
            return InteractionResult.PASS;
        }
        context.getItemInHand().consume(1, player);
        if (player instanceof ServerPlayer serverPlayer) {
            TerminalService.award(serverPlayer, Achievements.EXTRA_EXTRA);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void inventoryTick(ItemStack stack, ServerLevel level, Entity entity, EquipmentSlot slot) {
        if (edition(stack) == null && !ExchangeData.get(level.getServer()).exchange().market().isEmpty()) {
            stack.set(ModContent.edition(), Edition.print(ExchangeData.get(level.getServer()).exchange()));
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        Edition edition = edition(stack);
        if (edition != null) {
            tooltip.accept(Component.translatable("emeraldstreet.paper.edition", edition.day()).withStyle(ChatFormatting.GRAY));
        }
    }
}
