package willow.train.hexie.sync.paint;

import java.util.List;
import java.util.Map;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.PaintLimits;

/** Repairs only already registered resources. Each packet contains at most one 16 KiB PNG. */
public record PaintRestoreC2SPacket(String hash, byte[] png) implements CustomPacketPayload {
    public static final Type<PaintRestoreC2SPacket> TYPE = new Type<>(HexieConstants.asResource("paint_restore"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PaintRestoreC2SPacket> CODEC = StreamCodec.of(
            (buf, packet) -> { buf.writeUtf(packet.hash, 64); buf.writeByteArray(packet.png); },
            buf -> new PaintRestoreC2SPacket(buf.readUtf(64), buf.readByteArray(PaintLimits.MAX_PNG_BYTES)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || player.getServer() == null) return;
            var server = player.getServer();
            var store = HexieBridges.freePaint();
            if (!PaintLimits.isValidHash(hash) || !hash.equals(PaintLimits.sha256Hex(png))
                    || !store.manifestSnapshot(server).activeHashes().contains(hash) || store.hasBlob(server, hash)) return;
            var saved = store.saveBlob(server, png);
            if (saved != null) PaintSyncEvents.broadcastDelta(server, saved.manifestVersion(), List.of(hash), List.of(),
                    List.of(), List.of(), Map.of(hash, png));
        });
    }
}
