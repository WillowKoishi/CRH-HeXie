package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.entity.Train;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;

/**
 * Protects Z2-owned {@link HexieShadowTrain} instances from unauthorized external removal in Create
 * via either {@link GlobalRailwayManager#removeTrain(UUID)} or setting {@code train.invalid = true}
 * (which {@code tickTrains} would otherwise evict directly while bypassing {@code removeTrain}).
 */
@Mixin(value = GlobalRailwayManager.class, remap = false)
public abstract class MixinShadowGlobalRailwayManager {
    @Shadow
    public Map<UUID, Train> trains;

    @Shadow
    private List<Train> movingTrains;

    @Shadow
    private List<Train> waitingTrains;

    @Inject(method = "removeTrain", at = @At("HEAD"), cancellable = true)
    private void hexie$guardShadowRemoval(UUID id, CallbackInfo ci) {
        if (trains == null || id == null) {
            return;
        }
        Train existing = trains.get(id);
        if (existing instanceof HexieShadowTrain shadow && !shadow.allowRemovalFromManager) {
            shadow.invalid = false;
            ci.cancel();
        }
    }

    @Inject(method = "tickTrains", at = @At("HEAD"))
    private void hexie$preventUnauthorizedInvalidEviction(Level level, CallbackInfo ci) {
        if (!willow.train.hexie.compat.create.shadow.CreateShadowTrainManager.hasActiveShadows()) {
            return;
        }
        clearUnauthorizedInvalid(trains != null ? trains.values() : null);
        clearUnauthorizedInvalid(movingTrains);
        clearUnauthorizedInvalid(waitingTrains);
    }

    private static void clearUnauthorizedInvalid(Iterable<Train> list) {
        if (list == null) {
            return;
        }
        for (Train t : list) {
            if (t instanceof HexieShadowTrain shadow && shadow.invalid && !shadow.allowRemovalFromManager) {
                shadow.invalid = false;
            }
        }
    }
}
