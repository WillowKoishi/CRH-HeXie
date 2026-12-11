package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.generated.operation.ArrivalsRequestSchema;
import org.mtr.core.operation.ArrivalsRequest;
import org.mtr.core.operation.ArrivalsResponse;
import org.mtr.core.simulation.Simulator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.compat.mtr.signal.MtrSignalDispatchBridge;

/**
 * Appends live HeXie consist arrivals into MTR 4.1 {@link ArrivalsRequest#getArrivals(Simulator)}
 * responses so MTR PIDS screens, Arrival Projectors, and Web Map show approaching HeXie trains.
 */
@Mixin(value = ArrivalsRequest.class, remap = false)
public abstract class MixinArrivalsRequest extends ArrivalsRequestSchema {
    protected MixinArrivalsRequest(long maxCountPerPlatform, long maxCountTotal) {
        super(maxCountPerPlatform, maxCountTotal);
    }

    @Inject(method = "getArrivals", at = @At("RETURN"), require = 0)
    private void hexie$appendHeXieArrivals(Simulator simulator, CallbackInfoReturnable<ArrivalsResponse> cir) {
        ArrivalsResponse response = cir.getReturnValue();
        if (response != null) {
            MtrSignalDispatchBridge.appendHeXieArrivals(
                    simulator,
                    this.platformIds,
                    this.platformIdsHex,
                    this.stationIds,
                    this.stationIdsHex,
                    this.maxCountTotal,
                    response);
        }
    }
}
