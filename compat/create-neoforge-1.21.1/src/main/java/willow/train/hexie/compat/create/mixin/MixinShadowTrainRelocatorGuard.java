package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TrainRelocator;
import com.simibubi.create.content.trains.track.BezierTrackPointLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/** Prevents Create's wrench relocator from moving Z2-owned HeXie trains (moved strictly via Harmony Floppy/Disk). */
@Mixin(value = TrainRelocator.class, remap = false)
public abstract class MixinShadowTrainRelocatorGuard {
    @Inject(method = "relocate", at = @At("HEAD"), cancellable = true)
    private static void hexie$blockRelocate(
            Train train,
            Level level,
            BlockPos pos,
            BezierTrackPointLocation bezier,
            boolean bezierDirection,
            Vec3 lookAngle,
            boolean simulate,
            CallbackInfoReturnable<Boolean> cir) {
        if (train instanceof HexieShadowTrain) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "carriageWrenched", at = @At("HEAD"), cancellable = true)
    private static void hexie$blockCarriageWrenched(
            Vec3 vec, CarriageContraptionEntity entity, CallbackInfoReturnable<Boolean> cir) {
        if (entity instanceof ShadowCarriageEntity
                || (entity != null && entity.getCarriage() != null
                        && entity.getCarriage().train instanceof HexieShadowTrain)) {
            cir.setReturnValue(false);
        }
    }
}
