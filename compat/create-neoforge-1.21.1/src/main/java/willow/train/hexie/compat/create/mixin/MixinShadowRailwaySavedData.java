package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.trains.RailwaySavedData;
import com.simibubi.create.content.trains.entity.Train;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;

/**
 * Prevents passive {@link HexieShadowTrain} instances from ever being persisted into Create's
 * {@code create_tracks.dat}. HeXie's Z2 {@code ConsistSavedData} is the sole authoritative train save.
 */
@Mixin(value = RailwaySavedData.class, remap = false)
public abstract class MixinShadowRailwaySavedData {
    @WrapOperation(
            method = "save",
            at = @At(value = "INVOKE", target = "Ljava/util/Map;values()Ljava/util/Collection;"))
    private Collection<?> hexie$excludeShadowTrainsFromSave(Map<?, ?> map, Operation<Collection<?>> original) {
        Collection<?> values = original.call(map);
        if (values == null || values.isEmpty()) {
            return values;
        }
        boolean hasShadow = false;
        for (Object o : values) {
            if (o instanceof HexieShadowTrain) {
                hasShadow = true;
                break;
            }
        }
        if (!hasShadow) {
            return values;
        }
        Collection<Object> filtered = new ArrayList<>(values.size());
        for (Object o : values) {
            if (!(o instanceof HexieShadowTrain)) {
                filtered.add(o);
            }
        }
        return filtered;
    }
}
