package willow.train.hexie.sync.paint;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.PaintLimits;

/**
 * C2S acknowledgement after comparing the login manifest against client local disk cache.
 * Tells the server which hashes are missing (if any immediate preset previews are needed) and records
 * the client's synced manifest version so the server only pushes deltas going forward.
 */
public record PaintSyncAckC2SPacket(long manifestVersion, List<String> missingHashes) implements CustomPacketPayload {
    public static final Type<PaintSyncAckC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("paint_sync_ack"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PaintSyncAckC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeVarLong(pkt.manifestVersion);
                int count = Math.min(pkt.missingHashes.size(), PaintLimits.MAX_BATCH_REQUEST);
                buf.writeVarInt(count);
                for (int i = 0; i < count; i++) {
                    buf.writeUtf(pkt.missingHashes.get(i), 64);
                }
            },
            buf -> {
                long ver = buf.readVarLong();
                int count = Math.min(buf.readVarInt(), PaintLimits.MAX_BATCH_REQUEST);
                List<String> list = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    String h = buf.readUtf(64);
                    if (PaintLimits.isValidHash(h)) list.add(h);
                }
                return new PaintSyncAckC2SPacket(ver, List.copyOf(list));
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer sp) {
                PaintSyncEvents.onClientAck(sp, manifestVersion, missingHashes);
            }
        });
    }
}
