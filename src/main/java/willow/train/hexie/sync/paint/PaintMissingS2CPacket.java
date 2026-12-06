package willow.train.hexie.sync.paint;

import java.util.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.PacketDistributor;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.PaintLimits;

/** Explicit missing response; an optional recovery request lets a peer restore its verified local copy. */
public record PaintMissingS2CPacket(List<String> hashes, boolean requestRecovery) implements CustomPacketPayload {
    public static final Type<PaintMissingS2CPacket> TYPE = new Type<>(HexieConstants.asResource("paint_missing"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PaintMissingS2CPacket> CODEC = StreamCodec.of(
            (buf, packet) -> {
                buf.writeBoolean(packet.requestRecovery);
                buf.writeVarInt(packet.hashes.size());
                packet.hashes.forEach(hash -> buf.writeUtf(hash, 64));
            }, buf -> {
                boolean recovery = buf.readBoolean();
                int count = buf.readVarInt();
                if (count < 0 || count > PaintLimits.MAX_BATCH_REQUEST) throw new IllegalArgumentException("Invalid hash count");
                List<String> hashes = new ArrayList<>(count);
                for (int i = 0; i < count; i++) hashes.add(buf.readUtf(64));
                return new PaintMissingS2CPacket(List.copyOf(hashes), recovery);
            });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            var client = HexieBridges.Client.freePaintClient();
            if (client == null) return;
            client.onManifestDelta(0L, List.of(), hashes, List.of(), List.of());
            if (requestRecovery) for (String hash : hashes) {
                byte[] bytes = client.getCachedBlob(hash);
                if (bytes != null) PacketDistributor.sendToServer(new PaintRestoreC2SPacket(hash, bytes));
            }
        });
    }
}
