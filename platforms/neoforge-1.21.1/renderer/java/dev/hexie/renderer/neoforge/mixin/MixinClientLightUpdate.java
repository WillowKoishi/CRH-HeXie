package dev.hexie.renderer.neoforge.mixin;

import dev.hexie.renderer.mc.ClientRenderState;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Notifies {@link ClientRenderState} / {@code WorldLightVolume} immediately on ANY sky or block
 * light update, ensuring instant relighting both with and without Sodium.
 */
@Mixin(value = ClientChunkCache.class, remap = false)
abstract class MixinClientLightUpdate {
    @Inject(
            method = "onLightUpdate(Lnet/minecraft/world/level/LightLayer;Lnet/minecraft/core/SectionPos;)V",
            at = @At("TAIL"))
    private void hexie$onLightUpdate(LightLayer layer, SectionPos pos, CallbackInfo ci) {
        if (pos != null) {
            ClientRenderState.onLightUpdated(pos.x(), pos.y(), pos.z());
        }
    }
}
