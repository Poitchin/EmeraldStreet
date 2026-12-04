package com.github.poitchin.emeraldstreet.content;

import com.github.poitchin.emeraldstreet.market.Keepsake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

/**
 * The trophy's engraving while it stands, taken from the item it was placed from and given back to the item it drops as. Sent to clients so
 * that they can draw the name on its plinth. The exchange never reads it.
 */
public class TrophyBlockEntity extends BlockEntity {
    private @Nullable Keepsake engraving;

    public TrophyBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.trophyEntity(), pos, state);
    }

    public @Nullable Keepsake engraving() {
        return engraving;
    }

    @Override
    protected void applyImplicitComponents(DataComponentGetter components) {
        super.applyImplicitComponents(components);
        engraving = components.get(ModContent.keepsake());
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder components) {
        super.collectImplicitComponents(components);
        if (engraving != null) {
            components.set(ModContent.keepsake(), engraving);
            components.set(net.minecraft.core.component.DataComponents.RARITY, ModContent.keepsakeRarity(engraving.kind()));
        }
    }

    @Override
    public void removeComponentsFromTag(ValueOutput output) {
        super.removeComponentsFromTag(output);
        output.discard("engraving");
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (engraving != null) {
            output.store("engraving", Keepsake.CODEC, engraving);
        }
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        engraving = input.read("engraving", Keepsake.CODEC).orElse(null);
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
