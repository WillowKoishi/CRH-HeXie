package willow.train.hexie.sync.paint;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.PaintLimits;

/** S2C delivery of requested or newly pushed paint PNG blobs (capped per blob and per batch). */
public record PaintBatchDataS2CPacket(Map<String, byte[]> blobs) implements CustomPacketPayload {
    public static final Type<PaintBatchDataS2CPacket> TYPE =
            new Type<>(HexieConstants.asResource("paint_batch_data"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PaintBatchDataS2CPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                int count = Math.min(pkt.blobs.size(), PaintLimits.MAX_BATCH_REQUEST);
                buf.writeVarInt(count);
                int written = 0;
                for (var e : pkt.blobs.entrySet()) {
                    if (written >= count) break;
                    buf.writeUtf(e.getKey(), 64);
                    buf.writeByteArray(e.getValue());
                    written++;
                }
            },
            buf -> {
                int count = Math.min(buf.readVarInt(), PaintLimits.MAX_BATCH_REQUEST);
                Map<String, byte[]> map = new LinkedHashMap<>(count);
                for (int i = 0; i < count; i++) {
                    String hash = buf.readUtf(64);
                    byte[] bytes = buf.readByteArray(PaintLimits.MAX_PNG_BYTES);
                    if (PaintLimits.isValidHash(hash) && bytes.length > 0) {
                        map.put(hash, bytes);
                    }
                }
                return new PaintBatchDataS2CPacket(Map.copyOf(map));
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            var client = HexieBridges.Client.freePaintClient();
            if (client != null) {
                client.onBlobsReceived(blobs);
            }
        });
    }
}
