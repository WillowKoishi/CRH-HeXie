package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;

/** CRN keeps a TrackedTrain by UUID across a same-tick shadow replacement. Retain its learned times. */
@Pseudo
@Mixin(targets = "de.mrjulsen.crn.core.train.TrackedTrain", remap = false)
public abstract class MixinCrnTrackedTrain {
    @Shadow @Final @Mutable private transient Train train;
    @Shadow @Final private Object updateLock;
    @Shadow public abstract void requestSoftReset();

    @Inject(method = {"tickLive(J)V", "prepareFullUpdate(J)V"}, at = @At("HEAD"), require = 0)
    private void hexie$refreshTrain(long now, CallbackInfo ci) {
        if (!(train instanceof HexieShadowTrain) || !train.invalid || Create.RAILWAYS == null) return;
        Train current = Create.RAILWAYS.trains.get(train.id);
        if (current instanceof HexieShadowTrain && current != train && !current.invalid) {
            synchronized (updateLock) {
                train = current;
                requestSoftReset();
            }
        }
    }
}
