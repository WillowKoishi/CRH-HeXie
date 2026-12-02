package willow.train.hexie.compat.create.itrains;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.sticker.ContraptionStickerHost;
import willow.train.hexie.bridge.ui.MenuBridge.iTrainsMenuView;
import willow.train.hexie.compat.create.assembly.IndexedContraptionActors;
import willow.train.hexie.compat.mixins.create.ContraptionUpdateTagsAccessor;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.sticker.StickerEntry;
import willow.train.hexie.core.sticker.StickerMode;

/**
 * C2S payload for dragging contraption-attached Stickers (随心贴) or FreePlace blocks (随心放)
 * along their current plane directly inside the iTrains Overview 3D CarriageFlow.
 */
public record CreateiTrainsCarriageFlowDragPacket(
        int containerId,
        int entityId,
        Kind kind,
        UUID stickerId,
        BlockPos blockPos,
        float xOrU,
        float yOrV,
        float z) implements CustomPacketPayload {

    public enum Kind {
        STICKER,
        FREE_PLACE
    }

    public static final Type<CreateiTrainsCarriageFlowDragPacket> TYPE =
            new Type<>(HexieConstants.asResource("itrains_carriage_flow_drag"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateiTrainsCarriageFlowDragPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeVarInt(pkt.containerId);
                buf.writeVarInt(pkt.entityId);
                buf.writeEnum(pkt.kind);
                buf.writeUUID(pkt.stickerId);
                buf.writeBlockPos(pkt.blockPos);
                buf.writeFloat(pkt.xOrU);
                buf.writeFloat(pkt.yOrV);
                buf.writeFloat(pkt.z);
            },
            buf -> new CreateiTrainsCarriageFlowDragPacket(
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readEnum(Kind.class),
                    buf.readUUID(),
                    buf.readBlockPos(),
                    buf.readFloat(),
                    buf.readFloat(),
                    buf.readFloat()));

    public static CreateiTrainsCarriageFlowDragPacket stickerMove(int containerId, int entityId,
            UUID stickerId, float u, float v) {
        return new CreateiTrainsCarriageFlowDragPacket(
                containerId, entityId, Kind.STICKER, stickerId, BlockPos.ZERO, u, v, 0f);
    }

    public static CreateiTrainsCarriageFlowDragPacket freePlaceMove(int containerId, int entityId,
            BlockPos rawPos, float ox, float oy, float oz) {
        return new CreateiTrainsCarriageFlowDragPacket(
                containerId, entityId, Kind.FREE_PLACE, new UUID(0L, 0L), rawPos, ox, oy, oz);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (player.isSpectator() || !player.mayBuild()) return;
            if (!(player.containerMenu instanceof iTrainsMenuView)
                    || player.containerMenu.containerId != containerId
                    || !player.containerMenu.stillValid(player)) {
                return;
            }
            if (!(player.level().getEntity(entityId) instanceof AbstractContraptionEntity carrier)
                    || carrier.isRemoved() || carrier.getContraption() == null) {
                return;
            }
            Contraption contraption = carrier.getContraption();
            if (kind == Kind.STICKER) {
                applyStickerMove(carrier, contraption);
            } else {
                applyFreePlaceMove(carrier, contraption);
            }
        });
    }

    private void applyStickerMove(AbstractContraptionEntity carrier, Contraption contraption) {
        if (!(contraption instanceof ContraptionStickerHost host)) return;
        if (!Float.isFinite(xOrU) || !Float.isFinite(yOrV)) return;
        List<StickerEntry> existing = host.hexie$stickers();
        if (existing.isEmpty()) return;

        List<StickerEntry> updated = new ArrayList<>(existing.size());
        StickerEntry changed = null;
        for (StickerEntry e : existing) {
            if (e.id().equals(stickerId)) {
                StickerEntry next = e.mode() == StickerMode.WINDOW
                        ? e.withWindow(e.window().withOffset(xOrU, yOrV))
                        : e.withDecal(e.decal().withOffset(xOrU, yOrV));
                updated.add(next);
                changed = next;
            } else {
                updated.add(e);
            }
        }
        if (changed == null) return;
        host.hexie$setStickers(updated);
        PacketDistributor.sendToPlayersTrackingEntity(carrier,
                CreateiTrainsCarriageFlowDragSyncPacket.stickerSync(carrier.getId(), carrier.getUUID(), updated));
    }

    private void applyFreePlaceMove(AbstractContraptionEntity carrier, Contraption contraption) {
        if (!Float.isFinite(xOrU) || !Float.isFinite(yOrV) || !Float.isFinite(z)) return;
        StructureBlockInfo prev = contraption.getBlocks().get(blockPos);
        if (prev == null || !(prev.state().getBlock() instanceof FreePlaceBlockType fpType)) return;

        FreePlaceConfig cur = fpType.normalizeConfig(FreePlaceConfig.readNbt(prev.nbt()));
        FreePlaceConfig nextCfg = fpType.normalizeConfig(cur.withOffset(xOrU, yOrV, z));
        if (nextCfg.equals(cur)) return;

        CompoundTag data = prev.nbt() == null ? new CompoundTag() : prev.nbt().copy();
        nextCfg.writeNbt(data);
        writeFreePlaceToContraption(contraption, blockPos, prev, data);

        PacketDistributor.sendToPlayersTrackingEntity(carrier,
                CreateiTrainsCarriageFlowDragSyncPacket.freePlaceSync(
                        carrier.getId(), carrier.getUUID(), blockPos,
                        nextCfg.offsetX(), nextCfg.offsetY(), nextCfg.offsetZ()));
    }

    static void writeFreePlaceToContraption(Contraption contraption, BlockPos pos, StructureBlockInfo prev, CompoundTag data) {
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
