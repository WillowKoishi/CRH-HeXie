package willow.train.hexie.compat.create.mixin;

import com.lhwdev.minecraft.railx.flexiTrack.FlexiPlacementInfo;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.simibubi.create.content.trains.track.BezierConnection;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.client.TrackOverlay;
import willow.train.hexie.compat.create.railx.RailxTracks;
import willow.train.hexie.compat.create.track.TrackRailSurface;

/** RailX draws its own guides and cancels Create's client tick for flexible placement. */
@Pseudo
@Mixin(targets = "com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackPlacementClient", remap = false)
abstract class MixinRailxTrackPlacementPreview {
    @Shadow private static FlexiPlacementInfo lastOverlay;

    // Both ends share the same up vector. A flexible end rotates around the track pivot.
    @WrapOperation(method = "clientTick", at = @At(value = "INVOKE",
            target = "Lcom/lhwdev/minecraft/railx/flexiTrack/FlexiPlacementInfo$TrackEnd;getNormalizedNormal()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 hexie$straightHeight(FlexiPlacementInfo.TrackEnd end, Operation<Vec3> original,
                                       @Local(ordinal = 0) LocalRef<Vec3> up) {
        Vec3 normal = original.call(end);
        if (lastOverlay != null && CreateTrackRegistries.supports(lastOverlay.getMaterial())) {
            double height = TrackRailSurface.surfaceHeight(lastOverlay.getMaterial());
            up.set(RailxTracks.isFlexible(end.getState())
                    ? TrackOverlay.rotatedOffset(normal, height) : new Vec3(0, height, 0));
        }
        return normal;
    }

    @ModifyExpressionValue(method = "clientTick", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/trains/track/BezierConnection;getNormal(D)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 hexie$curveHeight(Vec3 normal, @Local BezierConnection curve,
                                   @Local(ordinal = 0) LocalRef<Vec3> up) {
        if (CreateTrackRegistries.supports(curve.getMaterial())) {
            up.set(TrackOverlay.rotatedOffset(normal, TrackRailSurface.surfaceHeight(curve.getMaterial())));
        }
        return normal;
    }

    @ModifyExpressionValue(method = "clientTick", at = @At(value = "CONSTANT", args = "doubleValue=0.9375"), require = 0)
    private double hexie$halfGauge(double width) {
        return lastOverlay != null && CreateTrackRegistries.supports(lastOverlay.getMaterial())
                ? TrackRailSurface.HALF_GAUGE : width;
    }
}
