package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.simulation.Simulator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.mtr.automation.MtrDepotBridge;
import willow.train.hexie.compat.mtr.signal.MtrOccupancyBridge;

/**
 * Injects HeXie consist rail occupancy into MTR 4.1's TSC {@link Simulator#tick(long)} immediately
 * after {@code Rail.tick1}/{@code Rail.tick2} and immediately BEFORE {@code Siding.simulateVehicles},
 * guaranteeing bidirectional signal-block anti-collision and physical 3D signal light updates.
 */
@Mixin(value = Simulator.class, remap = false)
public abstract class MixinSimulatorTick {
    @Inject(
            method = "tick(J)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lorg/mtr/libraries/it/unimi/dsi/fastutil/longs/LongOpenHashSet;clear()V",
                    shift = At.Shift.AFTER),
            require = 0)
    private void hexie$applyMtrOccupancyBeforeVehicles(long millisElapsed, CallbackInfo ci) {
        Simulator simulator = (Simulator) (Object) this;
        MtrOccupancyBridge.applyHeXieOccupancyOnSimulatorThread(simulator);
        MtrDepotBridge.capture(simulator, millisElapsed);
    }
}
