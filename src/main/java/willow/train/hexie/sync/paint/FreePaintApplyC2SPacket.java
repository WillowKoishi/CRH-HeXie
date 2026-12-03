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
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintLimits;

/**
 * C2S packet applying an edited {@link FreePaintConfig} to a world FreePaint panel block.
 * Carries optional front/back PNG bytes ONLY if the server manifest does not already contain those hashes.
 */
public record FreePaintApplyC2SPacket(
        BlockPos pos,
        FreePaintConfig config,
        byte[] frontPng,
        byte[] backPng
) implements CustomPacketPayload {
    public static final Type<FreePaintApplyC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("free_paint_apply"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FreePaintApplyC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeBlockPos(pkt.pos);
                pkt.config.encode(buf);
                buf.writeBoolean(pkt.frontPng != null && pkt.frontPng.length > 0);
                if (pkt.frontPng != null && pkt.frontPng.length > 0) buf.writeByteArray(pkt.frontPng);
                buf.writeBoolean(pkt.backPng != null && pkt.backPng.length > 0);
                if (pkt.backPng != null && pkt.backPng.length > 0) buf.writeByteArray(pkt.backPng);
            },
            buf -> {
                BlockPos p = buf.readBlockPos();
                FreePaintConfig cfg = FreePaintConfig.decode(buf);
                byte[] front = buf.readBoolean() ? buf.readByteArray(PaintLimits.MAX_PNG_BYTES) : null;
                byte[] back = buf.readBoolean() ? buf.readByteArray(PaintLimits.MAX_PNG_BYTES) : null;
                return new FreePaintApplyC2SPacket(p, cfg, front, back);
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
            if (!(be instanceof FreePaintPanelBlockEntityView view)) return;

            var server = sp.getServer();
            if (server == null) return;
            var store = HexieBridges.freePaint();
            List<String> newlyAdded = new ArrayList<>(2);
            Map<String, byte[]> pushedBlobs = new LinkedHashMap<>(2);
            FreePaintConfig resolved = config;
            long manifestVer = store.manifestSnapshot(server).version();

            if (frontPng != null && frontPng.length > 0) {
                FreePaintBridge.SaveBlobResult res = store.saveBlob(server, frontPng);
                if (res == null) return; // Invalid PNG
                resolved = resolved.withFrontHash(res.hash());
                manifestVer = res.manifestVersion();
                if (res.newlyAdded()) {
                    newlyAdded.add(res.hash());
                    pushedBlobs.put(res.hash(), frontPng);
                }
            }
            if (backPng != null && backPng.length > 0) {
                FreePaintBridge.SaveBlobResult res = store.saveBlob(server, backPng);
                if (res == null) return;
                resolved = resolved.withBackHash(res.hash());
                manifestVer = res.manifestVersion();
                if (res.newlyAdded() && !pushedBlobs.containsKey(res.hash())) {
                    newlyAdded.add(res.hash());
                    pushedBlobs.put(res.hash(), backPng);
                }
            }

            view.setConfig(resolved);
            PaintSyncEvents.markPlayerHasHashes(sp, resolved.frontHash(), resolved.backHash());

            if (!newlyAdded.isEmpty()) {
                HexieBridges.sync().broadcastPaintDelta(
                        server, manifestVer, newlyAdded, List.of(), List.of(), List.of(), pushedBlobs);
            }
        });
    }
}
