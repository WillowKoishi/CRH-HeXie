package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;

/**
 * Direct client-side {@link ClientLevel#sendBlockUpdated} hook so client BlockEntity data mutations
 * update ONLY the affected block position without chunk-wide polling.
 */
@Mixin(ClientLevel.class)
public abstract class MixinClientLevelBlockUpdate {
    @Inject(method = "sendBlockUpdated", at = @At("TAIL"))
    private void hexie$onClientSendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState,
                                                int flags, CallbackInfo ci) {
        if (pos != null) {
            NeoForgeWorldRenderBridge.onClientBlockUpdated(
                    (ClientLevel) (Object) this, pos, oldState, newState);
        }
    }
}
