package com.github.poitchin.emeraldstreet.content;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

import java.util.function.Consumer;

/**
 * Lets the client draw the Terminal's face, from its own copy of the market at a glance, and keeps a gilded Terminal's
 * {@link Purchase} while it stands so breaking it gives the buyer's name and edition number back. A plain Terminal has no purchase,
 * so it saves nothing and a face lighting up or going dark writes nothing to the world.
 */
public class TerminalBlockEntity extends BlockEntity {
    /** Each client tick, for the start-up and shut-down of a Terminal nearby. Set by the client, so that this class never names a client class. */
    public static Consumer<TerminalBlockEntity> ambience = terminal -> {
    };

    private @Nullable Purchase purchase;

    public TerminalBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.terminalEntity(), pos, state);
    }

    static void clientTick(Level level, BlockPos pos, BlockState state, TerminalBlockEntity terminal) {
        ambience.accept(terminal);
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
}
