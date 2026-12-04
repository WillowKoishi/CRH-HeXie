package willow.train.hexie.sync.modelworkbench;

import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.modelworkbench.WorkbenchMeshData;

/**
 * C2S chunked upload of an imported mesh (.hxmb) or texture (.png) blob keyed by SHA-256 hash.
 */
public record ModelWorkbenchAssetChunkC2SPacket(
        String hash,
        int chunkIndex,
        int totalChunks,
        byte[] data
) implements CustomPacketPayload {
    public static final int CHUNK_SIZE = 64 * 1024;
    public static final int MAX_CHUNKS = 256;

    public static final Type<ModelWorkbenchAssetChunkC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("model_workbench_asset_up"));

    public static final StreamCodec<FriendlyByteBuf, ModelWorkbenchAssetChunkC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeUtf(pkt.hash, 80);
                buf.writeVarInt(pkt.chunkIndex);
                buf.writeVarInt(pkt.totalChunks);
                buf.writeByteArray(pkt.data);
            },
            buf -> new ModelWorkbenchAssetChunkC2SPacket(
                    buf.readUtf(80),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readByteArray(CHUNK_SIZE + 1024))
    );

    private static final class Assembly {
        final int totalChunks;
        final byte[][] parts;
        int received;
        long lastTouchedMs;

        Assembly(int totalChunks) {
            this.totalChunks = totalChunks;
            this.parts = new byte[totalChunks][];
            this.lastTouchedMs = System.currentTimeMillis();
        }
    }

    private static final Map<String, Assembly> IN_FLIGHT = new ConcurrentHashMap<>();

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            var server = player.getServer();
            if (server == null) return;
            if (totalChunks <= 0 || totalChunks > MAX_CHUNKS || chunkIndex < 0 || chunkIndex >= totalChunks) return;
            if (data == null || data.length == 0 || data.length > CHUNK_SIZE + 1024) return;

            if (totalChunks == 1) {
                HexieBridges.modelWorkbench().putAsset(server, hash, data);
                return;
            }

            UUID pid = player.getUUID();
            String key = pid + ":" + hash;
            Assembly asm = IN_FLIGHT.computeIfAbsent(key, k -> new Assembly(totalChunks));
            if (asm.totalChunks != totalChunks) {
                IN_FLIGHT.remove(key);
                return;
            }
            asm.lastTouchedMs = System.currentTimeMillis();
            if (asm.parts[chunkIndex] == null) {
                asm.parts[chunkIndex] = data;
                asm.received++;
            }
            if (asm.received >= asm.totalChunks) {
                IN_FLIGHT.remove(key);
                int totalLen = 0;
                for (byte[] p : asm.parts) {
                    if (p == null) return;
                    totalLen += p.length;
                }
                if (totalLen <= 0 || totalLen > WorkbenchMeshData.MAX_BLOB_BYTES) return;
                ByteArrayOutputStream baos = new ByteArrayOutputStream(totalLen);
                for (byte[] p : asm.parts) baos.writeBytes(p);
                HexieBridges.modelWorkbench().putAsset(server, hash, baos.toByteArray());
            }
            // Prune stale assemblies older than 60s
            if (IN_FLIGHT.size() > 64) {
                long cutoff = System.currentTimeMillis() - 60_000L;
                IN_FLIGHT.entrySet().removeIf(e -> e.getValue().lastTouchedMs < cutoff);
            }
        });
    }
}
