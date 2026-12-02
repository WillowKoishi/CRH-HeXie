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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.sticker.ContraptionStickerHost;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.sticker.StickerEntry;

/**
 * S2C broadcast applying live contraption Sticker (随心贴) or FreePlace (随心放) drag updates
 * from iTrains CarriageFlow on tracking clients and refreshing both Create and HeXie renderers.
 */
public record CreateiTrainsCarriageFlowDragSyncPacket(
        int entityId,
        UUID entityUuid,
        CreateiTrainsCarriageFlowDragPacket.Kind kind,
        List<StickerEntry> stickers,
        BlockPos blockPos,
        float ox,
        float oy,
        float oz) implements CustomPacketPayload {

    public static final Type<CreateiTrainsCarriageFlowDragSyncPacket> TYPE =
            new Type<>(HexieConstants.asResource("itrains_carriage_flow_drag_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateiTrainsCarriageFlowDragSyncPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeVarInt(pkt.entityId);
                buf.writeUUID(pkt.entityUuid);
                buf.writeEnum(pkt.kind);
                buf.writeVarInt(pkt.stickers.size());
                for (StickerEntry e : pkt.stickers) {
                    e.writeBuf(buf);
                }
                buf.writeBlockPos(pkt.blockPos);
                buf.writeFloat(pkt.ox);
                buf.writeFloat(pkt.oy);
                buf.writeFloat(pkt.oz);
            },
            buf -> {
                int eid = buf.readVarInt();
                UUID uuid = buf.readUUID();
                var kind = buf.readEnum(CreateiTrainsCarriageFlowDragPacket.Kind.class);
                int count = Math.max(0, Math.min(256, buf.readVarInt()));
                List<StickerEntry> list = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    list.add(StickerEntry.readBuf(buf));
                }
                return new CreateiTrainsCarriageFlowDragSyncPacket(
                        eid, uuid, kind, List.copyOf(list),
                        buf.readBlockPos(), buf.readFloat(), buf.readFloat(), buf.readFloat());
            });

    public static CreateiTrainsCarriageFlowDragSyncPacket stickerSync(int entityId, UUID entityUuid,
            List<StickerEntry> stickers) {
        return new CreateiTrainsCarriageFlowDragSyncPacket(
                entityId, entityUuid, CreateiTrainsCarriageFlowDragPacket.Kind.STICKER,
                List.copyOf(stickers), BlockPos.ZERO, 0f, 0f, 0f);
    }

    public static CreateiTrainsCarriageFlowDragSyncPacket freePlaceSync(int entityId, UUID entityUuid,
            BlockPos rawPos, float ox, float oy, float oz) {
        return new CreateiTrainsCarriageFlowDragSyncPacket(
                entityId, entityUuid, CreateiTrainsCarriageFlowDragPacket.Kind.FREE_PLACE,
                List.of(), rawPos, ox, oy, oz);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            Level level = context.player().level();
            if (!level.isClientSide) return;
            if (!(level.getEntity(entityId) instanceof AbstractContraptionEntity carrier)
                    || !carrier.getUUID().equals(entityUuid)
                    || carrier.getContraption() == null) {
                return;
            }
            Contraption contraption = carrier.getContraption();
            if (kind == CreateiTrainsCarriageFlowDragPacket.Kind.STICKER) {
                if (contraption instanceof ContraptionStickerHost host) {
                    host.hexie$setStickers(stickers);
                    contraption.invalidateClientContraptionStructure();
                }
            } else {
                StructureBlockInfo prev = contraption.getBlocks().get(blockPos);
                if (prev == null || !(prev.state().getBlock() instanceof FreePlaceBlockType fpType)) return;
                FreePlaceConfig cur = fpType.normalizeConfig(FreePlaceConfig.readNbt(prev.nbt()));
                FreePlaceConfig nextCfg = fpType.normalizeConfig(cur.withOffset(ox, oy, oz));
                CompoundTag data = prev.nbt() == null ? new CompoundTag() : prev.nbt().copy();
                nextCfg.writeNbt(data);
                CreateiTrainsCarriageFlowDragPacket.writeFreePlaceToContraption(contraption, blockPos, prev, data);

                var clientBe = contraption.getBlockEntityClientSide(blockPos);
                if (clientBe != null) {
                    clientBe.loadWithComponents(data, level.registryAccess());
                    clientBe.setChanged();
                }
                contraption.invalidateClientContraptionStructure();
            }
        });
    }
}
