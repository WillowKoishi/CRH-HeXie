package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.data.Siding;
import org.mtr.core.simulation.Simulator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.mtr.automation.MtrServiceController;
import willow.train.hexie.compat.mtr.track.MtrSimulatorAccess;

/** A dedicated siding has a timetable but no MTR vehicles. Its actual calls come from HeXie's arrival feed. */
@Mixin(value = Siding.class, remap = false)
public abstract class MixinSidingArrivals {
    @Inject(method = "getArrivals", at = @At("HEAD"), cancellable = true, require = 0)
    private void hexie$dedicatedSiding(CallbackInfo ci) {
        var siding = (Siding) (Object) this;
        if (!siding.getVehicleCars().isEmpty() || !((MtrSidingAccessor) this).hexie$vehicles().isEmpty()) return;
        if (((MtrDataOwner) this).hexie$owner() instanceof Simulator sim
                && MtrServiceController.ownsSiding(MtrSimulatorAccess.toMcDimensionId(sim.dimension), siding.getId())) {
            ci.cancel();
        }
    }
}
