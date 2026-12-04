package com.github.poitchin.emeraldstreet.mixin;

import com.github.poitchin.emeraldstreet.content.ClubMark;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The Emerald Club's mark in the player list, which names players by their profile rather than their display name ({@link ClubMark}). */
@Mixin(PlayerTabOverlay.class)
abstract class PlayerTabOverlayMixin {
    @Inject(method = "getNameForDisplay", at = @At("RETURN"), cancellable = true)
    private void emeraldstreet$clubMark(PlayerInfo info, CallbackInfoReturnable<Component> name) {
        name.setReturnValue(ClubMark.decorateClient(info.getProfile().id(), name.getReturnValue()));
    }
}
