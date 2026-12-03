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

/** C2S packet saving a custom livery preset into server SavedData so it appears in Creative Mode inventory. */
public record FreePaintPresetSaveC2SPacket(
        String presetId,
        String presetName,
        FreePaintConfig config,
        byte[] frontPng,
        byte[] backPng
) implements CustomPacketPayload {
    public static final Type<FreePaintPresetSaveC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("free_paint_preset_save"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FreePaintPresetSaveC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeUtf(pkt.presetId == null ? "" : pkt.presetId, 64);
                buf.writeUtf(pkt.presetName == null ? "" : pkt.presetName, PaintLimits.MAX_PRESET_NAME_LENGTH);
                pkt.config.encode(buf);
                buf.writeBoolean(pkt.frontPng != null && pkt.frontPng.length > 0);
                if (pkt.frontPng != null && pkt.frontPng.length > 0) buf.writeByteArray(pkt.frontPng);
                buf.writeBoolean(pkt.backPng != null && pkt.backPng.length > 0);
                if (pkt.backPng != null && pkt.backPng.length > 0) buf.writeByteArray(pkt.backPng);
            },
            buf -> {
                String pid = buf.readUtf(64);
                String pname = buf.readUtf(PaintLimits.MAX_PRESET_NAME_LENGTH);
                FreePaintConfig cfg = FreePaintConfig.decode(buf);
                byte[] front = buf.readBoolean() ? buf.readByteArray(PaintLimits.MAX_PNG_BYTES) : null;
                byte[] back = buf.readBoolean() ? buf.readByteArray(PaintLimits.MAX_PNG_BYTES) : null;
                return new FreePaintPresetSaveC2SPacket(pid, pname, cfg, front, back);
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
            List<String> newlyAdded = new ArrayList<>(2);
            Map<String, byte[]> pushedBlobs = new LinkedHashMap<>(2);
            FreePaintConfig resolved = config;

            if (frontPng != null && frontPng.length > 0) {
                FreePaintBridge.SaveBlobResult res = store.saveBlob(server, frontPng);
                if (res == null) return;
                resolved = resolved.withFrontHash(res.hash());
                if (res.newlyAdded()) {
                    newlyAdded.add(res.hash());
                    pushedBlobs.put(res.hash(), frontPng);
                }
            }
            if (backPng != null && backPng.length > 0) {
                FreePaintBridge.SaveBlobResult res = store.saveBlob(server, backPng);
                if (res == null) return;
                resolved = resolved.withBackHash(res.hash());
                if (res.newlyAdded() && !pushedBlobs.containsKey(res.hash())) {
                    newlyAdded.add(res.hash());
                    pushedBlobs.put(res.hash(), backPng);
                }
            }

            String id = (presetId != null && !presetId.isBlank()) ? presetId.trim() : UUID.randomUUID().toString();
            String name = PaintLimits.sanitizePresetName(presetName);
            if (name.isEmpty()) name = "Custom Livery";
            resolved = resolved.withPreset(id, name);

            PaintPresetEntry entry = new PaintPresetEntry(
                    id, name, resolved, sp.getGameProfile().getName(), System.currentTimeMillis());
            long ver = store.upsertPreset(server, entry);
            PaintSyncEvents.markPlayerHasHashes(sp, resolved.frontHash(), resolved.backHash());

            HexieBridges.sync().broadcastPaintDelta(
                    server, ver, newlyAdded, List.of(), List.of(entry), List.of(), pushedBlobs);
        });
    }
}
