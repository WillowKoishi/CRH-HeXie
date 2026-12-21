package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.concurrent.Future;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.signal.CreateOccupancyBridge;

/** Observe the task submitted on the server thread without wrapping or rescheduling it. */
@Pseudo
@Mixin(targets = "de.mrjulsen.ctt.CreateThreadedTrains", remap = false)
public abstract class MixinCreateThreadedTrains {
    @ModifyExpressionValue(
            method = "preTick(Lnet/minecraft/server/MinecraftServer;)V",
            at = @At(value = "INVOKE", target = "Lde/mrjulsen/ctt/WorkerThread;submitTask(Ljava/lang/Runnable;)Ljava/util/concurrent/Future;"),
            require = 0)
    private static Future<?> hexie$trackRailwayUpdate(Future<?> update) {
        CreateOccupancyBridge.trackRailwayUpdate(update);
        return update;
    }
}
