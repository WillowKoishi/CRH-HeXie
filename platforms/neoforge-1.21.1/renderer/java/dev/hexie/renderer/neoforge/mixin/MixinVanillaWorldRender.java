package dev.hexie.renderer.neoforge.mixin;

import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.ForwardLight;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Brackets {@link LevelRenderer#renderLevel} with world-pass camera/inverse-view state so patched
 * Vanilla terrain, BlockEntity, and Entity shaders receive exact world coordinates and NEVER fire
 * during GUI, HUD, held-item, or Iris shadow rendering.
 */
@Mixin(value = LevelRenderer.class, remap = false)
abstract class MixinVanillaWorldRender {
    @Unique private static final Matrix4f HEXIE_INV_VIEW = new Matrix4f();
    @Unique private static final float[] HEXIE_INV_VIEW_ARR = new float[16];

    @Inject(
            method = "renderLevel(Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V",
            at = @At("HEAD"))
    private void hexie$beginVanillaWorldPass(
            DeltaTracker deltaTracker,
            boolean renderBlockOutline,
            Camera camera,
            GameRenderer gameRenderer,
            LightTexture lightTexture,
            Matrix4f frustumMatrix,
            Matrix4f projectionMatrix,
            CallbackInfo ci) {
        if (camera == null || frustumMatrix == null
                || !ForwardLight.isActive()
                || ClientRenderState.isIrisShaderPackActive()) {
            ForwardLight.endWorldPass();
            return;
        }
        HEXIE_INV_VIEW.set(frustumMatrix).invert();
        HEXIE_INV_VIEW.get(HEXIE_INV_VIEW_ARR);
        var pos = camera.getPosition();
        ForwardLight.beginWorldPass(pos.x, pos.y, pos.z, HEXIE_INV_VIEW_ARR);
    }

    @Inject(
            method = "renderLevel(Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V",
            at = @At("RETURN"))
    private void hexie$endVanillaWorldPass(
            DeltaTracker deltaTracker,
            boolean renderBlockOutline,
            Camera camera,
            GameRenderer gameRenderer,
            LightTexture lightTexture,
            Matrix4f frustumMatrix,
            Matrix4f projectionMatrix,
            CallbackInfo ci) {
        ForwardLight.endWorldPass();
    }
}
