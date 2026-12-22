package willow.train.hexie.compat.mtr.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.mtr.core.data.RoutePlatformData;
import org.mtr.core.generated.data.RouteSchema;
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.mtr.track.MtrRouteStops;

@Mixin(value = RouteSchema.class, remap = false)
public abstract class MixinMtrRouteStops {
    @ModifyExpressionValue(method = "<init>", at = @At(value = "NEW",
            target = "org/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArrayList"))
    private ObjectArrayList<RoutePlatformData> hexie$stops(ObjectArrayList<RoutePlatformData> stops) {
        return ((MtrDataOwner) this).hexie$owner() instanceof Simulator simulator
                ? new MtrRouteStops<>(simulator) : stops;
    }
}
