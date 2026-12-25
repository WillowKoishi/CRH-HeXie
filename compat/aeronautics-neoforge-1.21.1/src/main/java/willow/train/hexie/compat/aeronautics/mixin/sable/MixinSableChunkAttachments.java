package willow.train.hexie.compat.aeronautics.mixin.sable;

import willow.train.hexie.mc.neoforge1211.custom.AttachmentSnapshots;
import java.util.function.Consumer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.custom.protocol.CustomNetOps;
import willow.train.hexie.mc.neoforge1211.custom.StickerServerStore;
import willow.train.hexie.mc.neoforge1211.network.NeoForgeNetworkChannel.RawEnvelope;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;

/** Plot chunks bypass NeoForge's ChunkWatchEvent.Sent. Keep attachments after the chunk in its bundle. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.plot.SubLevelPlayerChunkSender", remap = false)
abstract class MixinSableChunkAttachments {
    @Inject(method = "sendChunk", at = @At("RETURN"), remap = false)
    private static void hexie$appendAttachments(Consumer<Packet<? super ClientGamePacketListener>> packets,
                                                 LevelLightEngine light, LevelChunk chunk, CallbackInfo ci) {
        byte[] stickers = StickerServerStore.initialChunkPayload(chunk);
        if (stickers != null) {
            AttachmentSnapshots.send(CustomNetOps.STICKER_CHUNK_SYNC_S2C, stickers, (id, bytes) ->
                    packets.accept(new ClientboundCustomPayloadPacket(new RawEnvelope(id.toString(), bytes))));
        }
        byte[] bogeys = BogeyAttachmentStore.initialChunkPayload(chunk);
        if (bogeys != null) {
            packets.accept(new ClientboundCustomPayloadPacket(
                    new RawEnvelope(BogeyAttachmentStore.BOGEY_CHUNK_SYNC_S2C.toString(), bogeys)));
        }
    }
}
