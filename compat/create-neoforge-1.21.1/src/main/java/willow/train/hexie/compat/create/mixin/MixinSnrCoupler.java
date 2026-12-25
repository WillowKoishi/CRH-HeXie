package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.entity.Train;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;

/** S&R may observe shadow trains. Its track couplers must leave both trains untouched. */
@Pseudo
@Mixin(targets = "com.railwayteam.railways.content.coupling.TrainUtils", remap = false)
public abstract class MixinSnrCoupler {
    @Inject(method = "splitTrain", at = @At("HEAD"), cancellable = true, require = 0)
    private static void hexie$split(Train train, int count, CallbackInfoReturnable<Train> ci) {
        if (train instanceof HexieShadowTrain) {
            ci.setReturnValue(train);
        }
    }

    @Inject(method = "combineTrains(Lcom/simibubi/create/content/trains/entity/Train;Lcom/simibubi/create/content/trains/entity/Train;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/level/Level;I)Lcom/simibubi/create/content/trains/entity/Train;",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void hexie$combine(Train a, Train b, Vec3 pos, Level level, int spacing, CallbackInfoReturnable<Train> ci) {
        if (a instanceof HexieShadowTrain || b instanceof HexieShadowTrain) {
            ci.setReturnValue(a);
        }
    }

    // Native parking translates wheel points directly, bypassing the physical train.
    @Inject(method = "tryToParkNearby", at = @At("HEAD"), cancellable = true, require = 0)
    private static void hexie$noTeleport(Train train, double range, CallbackInfo ci) {
        if (train instanceof HexieShadowTrain) ci.cancel();
    }

    @Inject(method = "discardTrain", at = @At("HEAD"), cancellable = true, require = 0)
    private static void hexie$keepPhysicalTrain(Train train, CallbackInfo ci) {
        if (train instanceof HexieShadowTrain) ci.cancel();
    }
}
