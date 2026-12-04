package willow.train.hexie.sync.paint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.paint.FreePaintBridge;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.PaintLimits;

/**
 * C2S packet applying an edited 9-slot {@link FreePaintRoofConfig} to a world FreePaint roof block.
 * Carries {@code newBlobs} ONLY for hashes not already known to the server manifest.
 */
public record FreePaintRoofApplyC2SPacket(
        BlockPos pos,
        FreePaintRoofConfig config,
        Map<String, byte[]> newBlobs
) implements CustomPacketPayload {
    private static final int MAX_UPLOAD_BLOBS = 12;

    public static final Type<FreePaintRoofApplyC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("free_paint_roof_apply"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FreePaintRoofApplyC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeBlockPos(pkt.pos);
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
                BlockPos p = buf.readBlockPos();
                FreePaintRoofConfig cfg = FreePaintRoofConfig.decode(buf);
                int count = Math.min(buf.readVarInt(), MAX_UPLOAD_BLOBS);
                Map<String, byte[]> blobs = new LinkedHashMap<>(count);
                for (int i = 0; i < count; i++) {
                    String h = buf.readUtf(64);
                    byte[] bytes = buf.readByteArray(PaintLimits.MAX_PNG_BYTES);
                    if (PaintLimits.isValidHash(h) && bytes.length > 0) {
                        blobs.put(h, bytes);
                    }
                }
                return new FreePaintRoofApplyC2SPacket(p, cfg, Map.copyOf(blobs));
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
            if (sp.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 128.0 * 128.0) return;
            ServerLevel level = sp.serverLevel();
            if (!level.isLoaded(pos)) return;
            BlockEntity be = level.getBlockEntity(pos);
            if (!(be instanceof FreePaintRoofBlockEntityView view)) return;

            var server = sp.getServer();
            if (server == null) return;
            var store = HexieBridges.freePaint();
            List<String> newlyAdded = new ArrayList<>(9);
            Map<String, byte[]> pushedBlobs = new LinkedHashMap<>(9);
            long manifestVer = store.manifestSnapshot(server).version();

            if (newBlobs != null && !newBlobs.isEmpty()) {
                for (var e : newBlobs.entrySet()) {
                    byte[] png = e.getValue();
                    if (png == null || png.length == 0) continue;
                    FreePaintBridge.SaveBlobResult res = store.saveBlob(server, png);
                    if (res == null) return;
                    manifestVer = res.manifestVersion();
                    if (res.newlyAdded() && !pushedBlobs.containsKey(res.hash())) {
                        newlyAdded.add(res.hash());
                        pushedBlobs.put(res.hash(), png);
                    }
                }
            }

            view.setConfig(config);
            PaintSyncEvents.markPlayerHasHashes(sp, config.allReferencedHashes().toArray(String[]::new));

            if (!newlyAdded.isEmpty()) {
                HexieBridges.sync().broadcastPaintDelta(
                        server, manifestVer, newlyAdded, List.of(), List.of(), List.of(), pushedBlobs);
            }
        });
    }
}
