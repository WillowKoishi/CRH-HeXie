package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.content.trains.station.StationBlockEntity;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;

/** Prevents Create train stations from disassembling or entering assembly mode on a V3 shadow train. */
@Mixin(value = StationBlockEntity.class, remap = false)
public abstract class MixinShadowStationGuard {
    @Shadow
    public abstract GlobalStation getStation();

    @Inject(method = "tryDisassembleTrain", at = @At("HEAD"), cancellable = true)
    private void hexie$blockStationDisassembly(ServerPlayer sender, CallbackInfoReturnable<Boolean> cir) {
        GlobalStation station = getStation();
        if (station != null && station.getPresentTrain() instanceof HexieShadowTrain) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "enterAssemblyMode", at = @At("HEAD"), cancellable = true)
    private void hexie$blockStationAssemblyOnShadow(ServerPlayer sender, CallbackInfoReturnable<Boolean> cir) {
        GlobalStation station = getStation();
        if (station != null && station.getPresentTrain() instanceof HexieShadowTrain) {
            cir.setReturnValue(false);
        }
    }
}
