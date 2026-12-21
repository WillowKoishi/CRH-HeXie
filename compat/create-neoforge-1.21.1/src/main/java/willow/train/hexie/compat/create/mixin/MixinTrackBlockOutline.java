package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlockOutline;
import com.simibubi.create.content.trains.track.TrackBlockOutline.BezierPointSelection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.client.TrackSelection;

@Mixin(value = TrackBlockOutline.class, remap = false)
public abstract class MixinTrackBlockOutline {
    @Inject(method = "drawCustomBlockSelection", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V"))
    private static void hexie$blockOutline(RenderHighlightEvent.Block event, CallbackInfo ci,
                                           @Local BlockPos pos, @Local BlockState state) {
        TrackSelection.block(event.getPoseStack(), Minecraft.getInstance().level, pos, state);
    }

    // Replace the two final ray coordinates, keeping the original anchor for Create's removal packet.
    @ModifyExpressionValue(method = "pickCurves", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/createmod/catnip/math/VecHelper;rotate(Lnet/minecraft/world/phys/Vec3;DLnet/minecraft/core/Direction$Axis;)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 hexie$rayOrigin(Vec3 original, @Local BezierConnection curve,
                                       @Local(name = "i") int segment, @Local(ordinal = 0) Vec3 origin) {
        return TrackSelection.rayOrigin(original, curve, segment, origin);
    }

    @ModifyExpressionValue(method = "pickCurves", at = @At(value = "INVOKE", ordinal = 3,
            target = "Lnet/createmod/catnip/math/VecHelper;rotate(Lnet/minecraft/world/phys/Vec3;DLnet/minecraft/core/Direction$Axis;)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 hexie$rayDirection(Vec3 original, @Local BezierConnection curve,
                                          @Local(name = "i") int segment, @Local(ordinal = 0) Vec3 origin,
                                          @Local(ordinal = 1) Vec3 target) {
        return TrackSelection.rayDirection(original, curve, segment, origin, target);
    }

    @Inject(method = "drawCurveSelection", at = @At(value = "INVOKE", ordinal = 1, shift = At.Shift.AFTER,
            target = "Ldev/engine_room/flywheel/lib/transform/PoseTransformStack;translate(DDD)Ldev/engine_room/flywheel/lib/transform/Translate;"))
    private static void hexie$curveOutline(PoseStack pose, MultiBufferSource buffer, Vec3 camera, CallbackInfo ci,
                                          @Local BezierPointSelection selected) {
        var location = selected.loc();
        var curve = selected.blockEntity().getConnections().get(location.curveTarget());
        TrackSelection.curve(pose, camera, curve, location.segment(), false);
    }
}
