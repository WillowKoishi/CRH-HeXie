package willow.train.hexie.compat.aeronautics.mixin.drivebywire;

import edn.stratodonut.drivebywire.wire.WireNetworkManager;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.compat.aeronautics.sable.SableWireConsoleBridge;
import willow.train.hexie.mc.neoforge1211.compat.CustomConsoleCompatHooks;

/** Drive-By-Wire drops unwired values. Seed a newly connected sink from the current console state. */
@Mixin(value = WireNetworkManager.class, remap = false)
abstract class MixinConsoleWireSignal {
    @Inject(method = "getCurrentSignal", at = @At("HEAD"), cancellable = true)
    private void hexie$readConsoleChannel(Level level, BlockPos pos, String channel,
                                          CallbackInfoReturnable<Integer> result) {
        if (channel == null) return;
        int index = SableWireConsoleBridge.CHANNELS.indexOf(channel);
        if (index >= 0) {
            CustomConsoleCompatHooks.findSableChannel(level, pos, index + 1).ifPresent(result::setReturnValue);
        }
    }
}
