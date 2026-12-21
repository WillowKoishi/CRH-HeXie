package willow.train.hexie.compat.create.mixin;

import com.lhwdev.minecraft.railx.middleTrack.MiddleBezierPointSelection;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.client.TrackSelection;

@Pseudo
@Mixin(targets = "com.lhwdev.minecraft.railx.middleTrack.MiddleTrackOutline", remap = false)
public abstract class MixinRailxMiddleTrackOutline {
    @Inject(method = "drawCurveSelection", at = @At(value = "INVOKE", ordinal = 1, shift = At.Shift.AFTER,
            target = "Ldev/engine_room/flywheel/lib/transform/PoseTransformStack;translate(DDD)Ldev/engine_room/flywheel/lib/transform/Translate;"))
    private void hexie$curveOutline(PoseStack pose, MultiBufferSource buffer, Vec3 camera, CallbackInfo ci,
                                     @Local MiddleBezierPointSelection selected) {
        TrackSelection.curve(pose, camera, selected.getCurve(), selected.getSegmentIndex(), true);
    }
}
