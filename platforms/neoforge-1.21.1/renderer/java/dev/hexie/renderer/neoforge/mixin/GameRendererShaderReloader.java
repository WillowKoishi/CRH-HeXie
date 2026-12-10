package dev.hexie.renderer.neoforge.mixin;

import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Invoker for {@code GameRenderer.reloadShaders(ResourceProvider)} so toggling HeXie lighting
 * between {@code Preset.OFF} (100% unpatched native Vanilla/Sodium shaders) and {@code LOW/MEDIUM/HIGH}
 * recompiles shaders immediately without a full resource-pack reload.
 */
@Mixin(value = GameRenderer.class, remap = false)
public interface GameRendererShaderReloader {
    @Invoker("reloadShaders")
    void hexie$reloadShaders(ResourceProvider provider);
}
