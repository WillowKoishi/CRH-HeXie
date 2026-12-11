package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;

/**
 * Direct client-side BE packet sync hook so server-synced BlockEntity NBT updates notify ONLY the
 * exact {@link net.minecraft.core.BlockPos} immediately instead of waiting on periodic chunk sweeps.
 */
@Mixin(ClientPacketListener.class)
public abstract class MixinClientPacketListenerBeSync {
    @Shadow private ClientLevel level;

    @Inject(method = "handleBlockEntityData", at = @At("TAIL"))
    private void hexie$onClientBlockEntityData(ClientboundBlockEntityDataPacket packet, CallbackInfo ci) {
        if (this.level != null && packet != null && packet.getPos() != null) {
            NeoForgeWorldRenderBridge.onClientBlockEntityPacket(this.level, packet.getPos());
        }
    }
}
