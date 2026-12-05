package willow.train.hexie.sync.modelworkbench;

import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;

/**
 * S2C chunked delivery of a requested Model Workbench asset blob to a client.
 */
public record ModelWorkbenchAssetChunkS2CPacket(
        String hash,
        int chunkIndex,
        int totalChunks,
        byte[] data
) implements CustomPacketPayload {
    public static final Type<ModelWorkbenchAssetChunkS2CPacket> TYPE =
            new Type<>(HexieConstants.asResource("model_workbench_asset_dn"));

    public static final StreamCodec<FriendlyByteBuf, ModelWorkbenchAssetChunkS2CPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeUtf(pkt.hash, 80);
                buf.writeVarInt(pkt.chunkIndex);
                buf.writeVarInt(pkt.totalChunks);
                buf.writeByteArray(pkt.data);
            },
            buf -> new ModelWorkbenchAssetChunkS2CPacket(
                    buf.readUtf(80),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readByteArray(ModelWorkbenchAssetChunkC2SPacket.CHUNK_SIZE + 1024))
    );

    private static final class Assembly {
        final int totalChunks;
        final byte[][] parts;
        int received;
        Assembly(int total) {
            this.totalChunks = total;
            this.parts = new byte[total][];
        }
    }

    private static final Map<String, Assembly> IN_FLIGHT = new ConcurrentHashMap<>();

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            var client = HexieBridges.Client.modelWorkbenchClient();
            if (client == null) return;
            if (totalChunks <= 0 || totalChunks > ModelWorkbenchAssetChunkC2SPacket.MAX_CHUNKS
                    || chunkIndex < 0 || chunkIndex >= totalChunks) return;
            if (data == null || data.length == 0) return;

            if (totalChunks == 1) {
                client.receiveBlob(hash, data);
                return;
            }
            Assembly asm = IN_FLIGHT.computeIfAbsent(hash, k -> new Assembly(totalChunks));
            if (asm.totalChunks != totalChunks) {
                IN_FLIGHT.remove(hash);
                return;
            }
            if (asm.parts[chunkIndex] == null) {
                asm.parts[chunkIndex] = data;
                asm.received++;
            }
            if (asm.received >= asm.totalChunks) {
                IN_FLIGHT.remove(hash);
                int totalLen = 0;
                for (byte[] p : asm.parts) {
                    if (p == null) return;
                    totalLen += p.length;
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream(totalLen);
                for (byte[] p : asm.parts) baos.writeBytes(p);
                client.receiveBlob(hash, baos.toByteArray());
            }
        });
    }
}
