package willow.train.hexie.compat.create.paint;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.paint.FreePaintBridge;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.PaintLimits;

/**
 * C2S packet for editing a Free Paint Roof (随心涂·车棚) directly inside an assembled Create / Snapshot contraption.
 */
public record CreateFreePaintRoofApplyC2SPacket(
        int entityId,
        UUID entityUuid,
        BlockPos localPos,
        FreePaintRoofConfig config,
        Map<String, byte[]> newBlobs
) implements CustomPacketPayload {
    private static final int MAX_UPLOAD_BLOBS = 12;
    public static final ResourceLocation FREE_PAINT_ROOF_BLOCK_ID = HexieConstants.asResource("free_paint_roof");
    public static final Type<CreateFreePaintRoofApplyC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("create_free_paint_roof_apply"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateFreePaintRoofApplyC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeVarInt(pkt.entityId);
                buf.writeUUID(pkt.entityUuid);
                buf.writeBlockPos(pkt.localPos);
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
                int eid = buf.readVarInt();
                UUID uuid = buf.readUUID();
                BlockPos pos = buf.readBlockPos();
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
                return new CreateFreePaintRoofApplyC2SPacket(eid, uuid, pos, cfg, Map.copyOf(blobs));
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
            if (!(sp.level().getEntity(entityId) instanceof AbstractContraptionEntity carrier)
                    || carrier.isRemoved()
                    || !carrier.getUUID().equals(entityUuid)
                    || carrier.getContraption() == null) {
                return;
            }
            if (sp.distanceToSqr(carrier) > 128.0 * 128.0) return;

            Contraption contraption = carrier.getContraption();
            StructureBlockInfo prev = contraption.getBlocks().get(localPos);
            if (prev == null || prev.state() == null
                    || !FREE_PAINT_ROOF_BLOCK_ID.equals(BuiltInRegistries.BLOCK.getKey(prev.state().getBlock()))) {
                return;
            }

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

            FreePaintRoofConfig oldCfg = FreePaintRoofConfig.readNbt(prev.nbt());
            store.onHashesApplied(sp.level(), oldCfg.allReferencedHashes(), config.allReferencedHashes());

            CompoundTag data = prev.nbt() == null ? new CompoundTag() : prev.nbt().copy();
            data.put(FreePaintRoofConfig.NBT_KEY, config.writeNbt());
            CreateFreePaintApplyC2SPacket.writeToContraption(contraption, localPos, prev, data);

            if (!newlyAdded.isEmpty()) {
                HexieBridges.sync().broadcastPaintDelta(
                        server, manifestVer, newlyAdded, List.of(), List.of(), List.of(), pushedBlobs);
            }
            PacketDistributor.sendToPlayersTrackingEntity(carrier,
                    new CreateFreePaintRoofSyncS2CPacket(carrier.getId(), carrier.getUUID(), localPos, config));
        });
    }
}
