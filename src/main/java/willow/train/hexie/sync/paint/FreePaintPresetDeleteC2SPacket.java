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

/** C2S packet removing a saved livery preset from the server catalog. */
public record FreePaintPresetDeleteC2SPacket(String presetId) implements CustomPacketPayload {
    public static final Type<FreePaintPresetDeleteC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("free_paint_preset_delete"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FreePaintPresetDeleteC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> buf.writeUtf(pkt.presetId == null ? "" : pkt.presetId, 64),
            buf -> new FreePaintPresetDeleteC2SPacket(buf.readUtf(64))
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer sp)) return;
            if (!sp.mayBuild() || sp.isSpectator()) return;
            var server = sp.getServer();
            if (server == null || presetId == null || presetId.isBlank()) return;
            long ver = HexieBridges.freePaint().deletePreset(server, presetId);
            if (ver >= 0) {
                HexieBridges.sync().broadcastPaintDelta(
                        server, ver, List.of(), List.of(), List.of(), List.of(presetId), Map.of());
            }
        });
    }
}
