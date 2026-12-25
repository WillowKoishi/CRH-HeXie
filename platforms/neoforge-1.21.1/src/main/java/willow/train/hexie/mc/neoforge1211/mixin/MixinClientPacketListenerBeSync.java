package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;

/**
 * Forward block entity updates and chunk removal to the client renderer without a periodic sweep.
 */
@Mixin(ClientPacketListener.class)
public abstract class MixinClientPacketListenerBeSync {
    @Shadow private ClientLevel level;

    @Inject(method = "handleForgetLevelChunk", at = @At("TAIL"))
    private void hexie$forgetChunk(ClientboundForgetLevelChunkPacket packet, CallbackInfo ci) {
        NeoForgeWorldRenderBridge.onClientForgetChunk(level, packet.pos());
    }

    @Inject(method = "handleBlockEntityData", at = @At("TAIL"))
    private void hexie$onClientBlockEntityData(ClientboundBlockEntityDataPacket packet, CallbackInfo ci) {
        if (this.level != null && packet != null && packet.getPos() != null) {
            NeoForgeWorldRenderBridge.onClientBlockEntityPacket(this.level, packet.getPos());
        }
    }
}
