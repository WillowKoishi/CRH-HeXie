package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.data.NameColorDataBase;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Route;
import org.mtr.core.data.RoutePlatformData;
import org.mtr.core.data.Station;
import org.mtr.core.simulation.Simulator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.mtr.track.MtrSimulatorFeed;

@Mixin(value = {NameColorDataBase.class, Route.class, Platform.class, RoutePlatformData.class}, remap = false)
public abstract class MixinMtrDirectory {
    @Inject(method = {"setName", "setColor", "setRouteNumber", "setHidden", "setCircularState", "setDwellTime",
            "setCustomDestination"},
            at = @At("RETURN"), require = 0)
    private void hexie$edited(CallbackInfo ci) {
        Object value = this;
        if (value instanceof RoutePlatformData stop) value = stop.getPlatform();
        if ((value instanceof Route || value instanceof Platform || value instanceof Station)
                && ((MtrDataOwner) value).hexie$owner() instanceof Simulator simulator) {
            MtrSimulatorFeed.dataChanged(simulator);
        }
    }
}
