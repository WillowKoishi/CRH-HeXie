package willow.train.hexie.compat.create.mixin;

import java.util.Optional;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Access the actual layer state. Debug strings are not texture identifiers. */
@Mixin(targets = "net.minecraft.client.renderer.RenderType$CompositeRenderType", remap = false)
public interface CarriageRenderTypeAccess {
    @Accessor("state")
    RenderType.CompositeState hexie$state();

    @Mixin(value = RenderType.CompositeState.class, remap = false)
    interface State {
        @Accessor("textureState")
        RenderStateShard.EmptyTextureStateShard hexie$texture();

        @Accessor("transparencyState")
        RenderStateShard.TransparencyStateShard hexie$transparency();

        @Accessor("texturingState")
        RenderStateShard.TexturingStateShard hexie$texturing();
    }

    @Mixin(value = RenderStateShard.EmptyTextureStateShard.class, remap = false)
    interface Texture {
        @Invoker("cutoutTexture")
        Optional<ResourceLocation> hexie$location();
    }
}
