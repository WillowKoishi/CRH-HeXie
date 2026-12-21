package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.trains.track.BezierConnection;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.client.TrackSelection;

/** RailX has a second picker for connections whose endpoints are outside the loaded chunks. */
@Pseudo
@Mixin(targets = "com.lhwdev.minecraft.railx.common.CommonTrackBlockOutline", remap = false)
public abstract class MixinRailxCurveOutline {
    @ModifyExpressionValue(method = "pickCurves", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/createmod/catnip/math/VecHelper;rotate(Lnet/minecraft/world/phys/Vec3;DLnet/minecraft/core/Direction$Axis;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 hexie$rayOrigin(Vec3 original, @Local BezierConnection curve,
                                @Local(name = "i") int segment, @Local(argsOnly = true, ordinal = 0) Vec3 origin) {
        return TrackSelection.rayOrigin(original, curve, segment, origin);
    }

    @ModifyExpressionValue(method = "pickCurves", at = @At(value = "INVOKE", ordinal = 3,
            target = "Lnet/createmod/catnip/math/VecHelper;rotate(Lnet/minecraft/world/phys/Vec3;DLnet/minecraft/core/Direction$Axis;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 hexie$rayDirection(Vec3 original, @Local BezierConnection curve, @Local(name = "i") int segment,
                                   @Local(argsOnly = true, ordinal = 0) Vec3 origin,
                                   @Local(argsOnly = true, ordinal = 1) Vec3 target) {
        return TrackSelection.rayDirection(original, curve, segment, origin, target);
    }
}
