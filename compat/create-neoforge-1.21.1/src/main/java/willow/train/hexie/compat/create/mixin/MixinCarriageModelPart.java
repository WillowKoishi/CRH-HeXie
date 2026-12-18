package willow.train.hexie.compat.create.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.client.CarriagePartials;

/** The renderer has already decided visibility and applied the animation to the stack. */
@Mixin(value = ModelPart.class, remap = false)
public abstract class MixinCarriageModelPart {
    @Shadow @Final private List<ModelPart.Cube> cubes;

    @Inject(method = "compile", at = @At("HEAD"), cancellable = true, require = 0)
    private void hexie$begin(PoseStack.Pose pose, VertexConsumer out, int light, int overlay,
                             int color, CallbackInfo ci) {
        TextureAtlasSprite sprite = null;
        if (out.getClass() == SpriteCoordinateExpander.class && out instanceof SpriteAccess access) {
            sprite = access.hexie$sprite();
            out = access.hexie$delegate();
        }
        if (out instanceof CarriagePartials.Receiver sink && sink.cubes(cubes, pose, light, overlay, color, sprite)) {
            ci.cancel();
        }
    }

    @Inject(method = "compile", at = @At("RETURN"), require = 0)
    private void hexie$end(PoseStack.Pose pose, VertexConsumer out, int light, int overlay,
                           int color, CallbackInfo ci) {
        if (out.getClass() == SpriteCoordinateExpander.class && out instanceof SpriteAccess access) {
            out = access.hexie$delegate();
        }
        if (out instanceof CarriagePartials.Receiver sink) sink.endCubes();
    }

    @Mixin(value = SpriteCoordinateExpander.class, remap = false)
    public interface SpriteAccess {
        @Accessor("sprite")
        TextureAtlasSprite hexie$sprite();

        @Accessor("delegate")
        VertexConsumer hexie$delegate();
    }

    @Mixin(value = PoseStack.Pose.class, remap = false)
    public interface NormalAccess {
        @Accessor("trustedNormals")
        boolean hexie$trustedNormals();
    }
}
