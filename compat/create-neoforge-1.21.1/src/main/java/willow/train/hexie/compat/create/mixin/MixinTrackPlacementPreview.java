package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackPlacement;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.client.TrackOverlay;
import willow.train.hexie.compat.create.track.TrackRailSurface;

/** Changes only the two guide lines, leaving Create's connection and placement data intact. */
@Mixin(value = TrackPlacement.class, remap = false)
abstract class MixinTrackPlacementPreview {
    // The straight models, including Create's 1:1 ramps, measure height vertically.
    @ModifyExpressionValue(method = "clientTick", at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 hexie$straightHeight(Vec3 up, @Local TrackPlacement.PlacementInfo info) {
        return CreateTrackRegistries.supports(info.trackMaterial)
                ? new Vec3(0, TrackRailSurface.surfaceHeight(info.trackMaterial), 0) : up;
    }

    // The first live Vec3 is the shared offset added to both rails after each normal is sampled.
    @ModifyExpressionValue(method = "clientTick", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/trains/track/BezierConnection;getNormal(D)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 hexie$curveHeight(Vec3 normal, @Local BezierConnection curve,
                                          @Local(ordinal = 0) LocalRef<Vec3> up) {
        if (CreateTrackRegistries.supports(curve.getMaterial())) {
            up.set(TrackOverlay.rotatedOffset(normal, TrackRailSurface.surfaceHeight(curve.getMaterial())));
        }
        return normal;
    }

    @ModifyExpressionValue(method = "clientTick", at = @At(value = "CONSTANT", args = "doubleValue=0.9375"), require = 0)
    private static double hexie$halfGauge(double width, @Local TrackPlacement.PlacementInfo info) {
        return CreateTrackRegistries.supports(info.trackMaterial) ? TrackRailSurface.HALF_GAUGE : width;
    }
}
