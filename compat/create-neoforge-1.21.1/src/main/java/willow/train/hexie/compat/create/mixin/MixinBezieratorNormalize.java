package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.track.BezierConnection;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Normalizes endpoint axes in Create's {@code BezierConnection$Bezierator} so curved sleepers
 * ({@code SegmentAngles}) and HeXie curved ballast/slab beds ({@code BallastCurveGeometry}) follow the
 * exact same normalized cubic Bezier as {@code BezierConnection$Runtime.getPosition(t)},
 * {@code TrackRailSurface} ({@code CurveRailModel} steel rails), and train wheel physics on diagonal
 * and ascending tracks. Uses {@code @Inject(RETURN)} so it composes cleanly with RailX's
 * {@code BezieratorMixin} without {@code @Redirect} conflicts.
 */
@Mixin(targets = "com.simibubi.create.content.trains.track.BezierConnection$Bezierator", remap = false)
public abstract class MixinBezieratorNormalize {
    @Shadow @Final private Vec3 end1;
    @Shadow @Final private Vec3 end2;
    @Shadow @Final @Mutable private Vec3 finish1;
    @Shadow @Final @Mutable private Vec3 finish2;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void hexie$normalizeHandles(BezierConnection bc, Vec3 offset, CallbackInfo ci) {
        if (bc == null || bc.axes == null) {
            return;
        }
        double handle = bc.getHandleLength();
        Vec3 axis1 = bc.axes.getFirst();
        Vec3 axis2 = bc.axes.getSecond();
        if (axis1 != null && axis1.lengthSqr() > 1e-12) {
            this.finish1 = this.end1.add(axis1.normalize().scale(handle));
        }
        if (axis2 != null && axis2.lengthSqr() > 1e-12) {
            this.finish2 = this.end2.add(axis2.normalize().scale(handle));
        }
    }
}
