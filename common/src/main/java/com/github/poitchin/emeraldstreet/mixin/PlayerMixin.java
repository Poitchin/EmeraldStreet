package com.github.poitchin.emeraldstreet.mixin;

import com.github.poitchin.emeraldstreet.content.ClubMark;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The Emerald Club's mark after a paid-up member's display name, which chat and the name over their head both use ({@link ClubMark}). */
@Mixin(Player.class)
abstract class PlayerMixin {
    @Inject(method = "getDisplayName", at = @At("RETURN"), cancellable = true)
    private void emeraldstreet$clubMark(CallbackInfoReturnable<Component> name) {
        name.setReturnValue(ClubMark.decorate((Player) (Object) this, name.getReturnValue()));
    }
}
