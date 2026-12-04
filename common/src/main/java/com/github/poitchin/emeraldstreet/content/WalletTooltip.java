package com.github.poitchin.emeraldstreet.content;

import net.minecraft.world.inventory.tooltip.TooltipComponent;

/** A wallet's cards for its tooltip, drawn by {@code client/ClientWalletTooltip}, registered per loader. */
public record WalletTooltip(WalletContents contents) implements TooltipComponent {
}
