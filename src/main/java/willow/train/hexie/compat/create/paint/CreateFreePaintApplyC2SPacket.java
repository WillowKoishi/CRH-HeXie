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
import willow.train.hexie.compat.create.assembly.IndexedContraptionActors;
import willow.train.hexie.compat.mixins.create.ContraptionUpdateTagsAccessor;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintLimits;

/**
 * C2S packet for editing a 6-face FreePaint panel directly inside an assembled Create / Snapshot contraption.
 * Updates all 3 Create persisted copies (blocks map, IndexedContraptionActors, updateTags), updates server
 * blob refcounts, and broadcasts {@link CreateFreePaintSyncS2CPacket} to tracking players.
 */
public record CreateFreePaintApplyC2SPacket(
        int entityId,
        UUID entityUuid,
        BlockPos localPos,
        FreePaintConfig config,
        Map<String, byte[]> newBlobs
) implements CustomPacketPayload {
    private static final int MAX_UPLOAD_BLOBS = 6;
    public static final ResourceLocation FREE_PAINT_BLOCK_ID = HexieConstants.asResource("free_paint_panel");
    public static final Type<CreateFreePaintApplyC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("create_free_paint_apply"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateFreePaintApplyC2SPacket> CODEC = StreamCodec.of(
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
                return new CreateFreePaintApplyC2SPacket(eid, uuid, pos, cfg, Map.copyOf(blobs));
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
                    || !FREE_PAINT_BLOCK_ID.equals(BuiltInRegistries.BLOCK.getKey(prev.state().getBlock()))) {
                return;
            }

            var server = sp.getServer();
            if (server == null) return;
            var store = HexieBridges.freePaint();
            List<String> newlyAdded = new ArrayList<>(6);
            Map<String, byte[]> pushedBlobs = new LinkedHashMap<>(6);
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

            FreePaintConfig oldCfg = FreePaintConfig.readNbt(prev.nbt());
            store.onConfigApplied(sp.level(), oldCfg, config);

            CompoundTag data = prev.nbt() == null ? new CompoundTag() : prev.nbt().copy();
            data.put(FreePaintConfig.NBT_KEY, config.writeNbt());
            writeToContraption(contraption, localPos, prev, data);

            if (!newlyAdded.isEmpty()) {
                HexieBridges.sync().broadcastPaintDelta(
                        server, manifestVer, newlyAdded, List.of(), List.of(), List.of(), pushedBlobs);
            }
            PacketDistributor.sendToPlayersTrackingEntity(carrier,
                    new CreateFreePaintSyncS2CPacket(carrier.getId(), carrier.getUUID(), localPos, config));
        });
    }

    static void writeToContraption(Contraption contraption, BlockPos pos, StructureBlockInfo prev, CompoundTag data) {
        StructureBlockInfo next = new StructureBlockInfo(pos, prev.state(), data);
        contraption.getBlocks().put(pos, next);
        var actor = IndexedContraptionActors.get(contraption, pos);
        if (actor != null) {
            actor.left = next;
            if (actor.right != null) {
                CompoundTag actorData = actor.right.blockEntityData == null ? new CompoundTag() : actor.right.blockEntityData.copy();
                actorData.merge(data);
                actor.right.blockEntityData = actorData;
            }
        }
        var tags = ((ContraptionUpdateTagsAccessor) contraption).hexie$getUpdateTags();
        CompoundTag update = tags.containsKey(pos) ? tags.get(pos).copy() : new CompoundTag();
        update.merge(data);
        tags.put(pos, update);
    }
}
