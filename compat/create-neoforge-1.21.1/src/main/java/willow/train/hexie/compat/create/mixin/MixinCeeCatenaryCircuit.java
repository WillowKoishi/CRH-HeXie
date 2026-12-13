package willow.train.hexie.compat.create.mixin;

import com.george_vi.electroenergetics.content.railway_electrification.pantograph.TrainPantographEntry;
import com.george_vi.electroenergetics.mixin_interfaces.IPantographList;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.Train;
import java.util.Set;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.cee.PantographMounting;
import willow.train.hexie.compat.create.shadow.CreateShadowTrainManager;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;

@Pseudo
@Mixin(targets = "com.george_vi.electroenergetics.simulation.infrastructure.CatenaryModule", remap = false)
public abstract class MixinCeeCatenaryCircuit {
    @Shadow @Final private Set<Train> allTrains;

    @Inject(method = "buildCircuit", at = @At("HEAD"), require = 0)
    private void hexie$forgetReplaced(CallbackInfo ci) {
        allTrains.removeIf(train -> train instanceof HexieShadowTrain && train.invalid);
    }

    @ModifyExpressionValue(method = "buildCircuit", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/george_vi/electroenergetics/mixin_interfaces/IPantographList;electroEnergetics$hasElectricMotor()Z"))
    private boolean hexie$trainBus(boolean motor, @Local Carriage carriage) {
        if (motor || !(carriage.train instanceof HexieShadowTrain)
                || !(carriage instanceof IPantographList list) || list.electroEnergetics$getPantographList().isEmpty()) return motor;
        for (Carriage member : carriage.train.carriages) {
            if (member instanceof IPantographList equipment && equipment.electroEnergetics$hasElectricMotor()) return true;
        }
        return false;
    }

    @ModifyExpressionValue(method = "buildCircuit", require = 0, at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/world/phys/Vec3;add(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 hexie$contact(Vec3 original, @Local Carriage carriage, @Local TrainPantographEntry entry) {
        if (carriage.train instanceof HexieShadowTrain) {
            Vec3 point = CreateShadowTrainManager.projectContact(carriage, entry.originalPos,
                    entry.type.reach * 0.5 + entry.type.topOffset,
                    entry.type.backOffset * (entry.facingForward ? -1 : 1));
            if (point != null) return point;
        }
        return original.add(0, PantographMounting.movingOffset(carriage, entry.originalPos), 0);
    }
}
