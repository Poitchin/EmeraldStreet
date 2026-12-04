package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

/**
 * A placed luxury's {@link Purchase}, taken from the item it was placed from and given back to the item it drops as, like a trophy's
 * engraving. The portrait and the name plaque each have a type of it. One placed from the creative tab has no purchase.
 */
public class LuxuryBlockEntity extends BlockEntity {
    private @Nullable Purchase purchase;

    public LuxuryBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public @Nullable Purchase purchase() {
        return purchase;
    }

    /**
     * Tells a player, above their hotbar, whose luxury this is: {@code emeraldstreet.<key>.of} with the buyer's name, or
     * {@code emeraldstreet.<key>.nobody} for one with no purchase. Used by hand on the server, by the portrait and the name plaque.
     */
    static InteractionResult tellWhose(Level level, BlockPos pos, Player player, String key) {
        if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof LuxuryBlockEntity luxury) {
            Purchase owner = luxury.purchase();
            serverPlayer.sendOverlayMessage(owner == null ? Component.translatable("emeraldstreet." + key + ".nobody")
                    : Component.translatable("emeraldstreet." + key + ".of", owner.name()));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    protected void applyImplicitComponents(DataComponentGetter components) {
        super.applyImplicitComponents(components);
        purchase = components.get(ModContent.purchase());
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder components) {
        super.collectImplicitComponents(components);
        if (purchase != null) {
            components.set(ModContent.purchase(), purchase);
        }
    }

    @Override
    public void removeComponentsFromTag(ValueOutput output) {
        super.removeComponentsFromTag(output);
        output.discard("purchase");
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (purchase != null) {
            output.store("purchase", Purchase.CODEC, purchase);
        }
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        purchase = input.read("purchase", Purchase.CODEC).orElse(null);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }
}
