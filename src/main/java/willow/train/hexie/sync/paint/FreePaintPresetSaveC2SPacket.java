package willow.train.hexie.sync.paint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.paint.FreePaintBridge;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintPresetEntry;

/** C2S packet saving a 6-face custom livery preset into server SavedData so it appears in Creative Mode inventory. */
public record FreePaintPresetSaveC2SPacket(
        String presetId,
        String presetName,
        FreePaintConfig config,
        Map<String, byte[]> newBlobs
) implements CustomPacketPayload {
    private static final int MAX_UPLOAD_BLOBS = 6;

    public static final Type<FreePaintPresetSaveC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("free_paint_preset_save"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FreePaintPresetSaveC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeUtf(pkt.presetId == null ? "" : pkt.presetId, 64);
                buf.writeUtf(pkt.presetName == null ? "" : pkt.presetName, PaintLimits.MAX_PRESET_NAME_LENGTH);
                pkt.config.encode(buf);
                int count = pkt.newBlobs == null ? 0 : Math.min(pkt.newBlobs.size(), MAX_UPLOAD_BLOBS);
                buf.writeVarInt(count);
                if (count > 0) {
                    int written = 0;
                    for (var e : pkt.newBlobs.entrySet()) {
                        if (written >= count) break;
                        buf.writeUtf(e.getKey(), 64);
                        buf.writeByteArray(e.getValue());
                        written++;
                    }
                }
            },
            buf -> {
                String pid = buf.readUtf(64);
                String pname = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
                FreePaintConfig cfg = FreePaintConfig.decode(buf);
                int count = Math.min(buf.readVarInt(), MAX_UPLOAD_BLOBS);
                Map<String, byte[]> blobs = new LinkedHashMap<>(count);
                for (int i = 0; i < count; i++) {
                    String h = buf.readUtf(64);
                    byte[] bytes = buf.readByteArray(PaintLimits.MAX_PNG_BYTES);
                    if (PaintLimits.isValidHash(h) && bytes.length > 0) {
                        blobs.put(h, bytes);
                    }
                }
                return new FreePaintPresetSaveC2SPacket(pid, pname, cfg, Map.copyOf(blobs));
            }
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
            if (server == null) return;

            var store = HexieBridges.freePaint();
            List<String> newlyAdded = new ArrayList<>(6);
            Map<String, byte[]> pushedBlobs = new LinkedHashMap<>(6);

            if (newBlobs != null && !newBlobs.isEmpty()) {
                for (var e : newBlobs.entrySet()) {
                    byte[] png = e.getValue();
                    if (png == null || png.length == 0) continue;
                    FreePaintBridge.SaveBlobResult res = store.saveBlob(server, png);
                    if (res == null) return;
                    if (res.newlyAdded() && !pushedBlobs.containsKey(res.hash())) {
                        newlyAdded.add(res.hash());
                        pushedBlobs.put(res.hash(), png);
                    }
                }
            }

            String id = (presetId != null && !presetId.isBlank()) ? presetId.trim() : UUID.randomUUID().toString();
            String name = PaintLimits.sanitizePresetName(presetName);
            if (name.isEmpty()) name = "Custom Livery";
            FreePaintConfig resolved = config.withPreset(id, name);

            PaintPresetEntry entry = new PaintPresetEntry(
                    id, name, resolved, sp.getGameProfile().getName(), System.currentTimeMillis());
            long ver = store.upsertPreset(server, entry);
            PaintSyncEvents.markPlayerHasHashes(sp, resolved.allReferencedHashes().toArray(String[]::new));

            HexieBridges.sync().broadcastPaintDelta(
                    server, ver, newlyAdded, List.of(), List.of(entry), List.of(), pushedBlobs);
        });
    }
}
