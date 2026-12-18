package dev.hexie.renderer.iris.mixin;

import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Allows layers using the very same shader supplier to share a layout check. */
@Mixin(targets = "net.minecraft.client.renderer.RenderType$CompositeRenderType", remap = false)
public interface IrisLayerAccess {
    @Accessor("state")
    RenderType.CompositeState hexie$irisState();

    @Mixin(value = RenderType.CompositeState.class, remap = false)
    interface State {
        @Accessor("shaderState")
        RenderStateShard.ShaderStateShard hexie$irisShader();
    }
}
