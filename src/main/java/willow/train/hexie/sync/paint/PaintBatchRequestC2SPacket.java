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

/** C2S lazy on-demand batch request for up to 16 missing paint texture blobs. */
public record PaintBatchRequestC2SPacket(List<String> hashes) implements CustomPacketPayload {
    public static final Type<PaintBatchRequestC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("paint_batch_request"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PaintBatchRequestC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                int n = Math.min(pkt.hashes.size(), PaintLimits.MAX_BATCH_REQUEST);
                buf.writeVarInt(n);
                for (int i = 0; i < n; i++) buf.writeUtf(pkt.hashes.get(i), 64);
            },
            buf -> {
                int n = Math.min(buf.readVarInt(), PaintLimits.MAX_BATCH_REQUEST);
                List<String> list = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    String h = buf.readUtf(64);
                    if (PaintLimits.isValidHash(h)) list.add(h);
                }
                return new PaintBatchRequestC2SPacket(List.copyOf(list));
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer sp) {
                PaintSyncEvents.handleBatchRequest(sp, hashes);
            }
        });
    }
}
