package willow.train.hexie.sync.modelworkbench;

import java.util.Arrays;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;

/**
 * C2S request for a missing Model Workbench asset blob by SHA-256 hash.
 */
public record ModelWorkbenchAssetRequestC2SPacket(String hash) implements CustomPacketPayload {
    public static final Type<ModelWorkbenchAssetRequestC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("model_workbench_asset_req"));

    public static final StreamCodec<FriendlyByteBuf, ModelWorkbenchAssetRequestC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> buf.writeUtf(pkt.hash, 80),
            buf -> new ModelWorkbenchAssetRequestC2SPacket(buf.readUtf(80))
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            var server = player.getServer();
            if (server == null) return;
            byte[] bytes = HexieBridges.modelWorkbench().getAsset(server, hash);
            if (bytes == null || bytes.length == 0) return;

            int chunkSize = ModelWorkbenchAssetChunkC2SPacket.CHUNK_SIZE;
            int total = (bytes.length + chunkSize - 1) / chunkSize;
            for (int i = 0; i < total; i++) {
                int start = i * chunkSize;
                int end = Math.min(bytes.length, start + chunkSize);
                byte[] slice = Arrays.copyOfRange(bytes, start, end);
                PacketDistributor.sendToPlayer(player,
                        new ModelWorkbenchAssetChunkS2CPacket(hash, i, total, slice));
            }
        });
    }
}
