package willow.train.hexie.compat.create.paint;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.FreePaintConfig;

/** S2C update refreshing an assembled Create contraption's FreePaint panel on all tracking clients. */
public record CreateFreePaintSyncS2CPacket(
        int entityId,
        UUID entityUuid,
        BlockPos localPos,
        FreePaintConfig config
) implements CustomPacketPayload {
    public static final Type<CreateFreePaintSyncS2CPacket> TYPE =
            new Type<>(HexieConstants.asResource("create_free_paint_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateFreePaintSyncS2CPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeVarInt(pkt.entityId);
                buf.writeUUID(pkt.entityUuid);
                buf.writeBlockPos(pkt.localPos);
                pkt.config.encode(buf);
            },
            buf -> new CreateFreePaintSyncS2CPacket(
                    buf.readVarInt(), buf.readUUID(), buf.readBlockPos(), FreePaintConfig.decode(buf))
    );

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
            StructureBlockInfo prev = contraption.getBlocks().get(localPos);
            if (prev == null || prev.state() == null
                    || !CreateFreePaintApplyC2SPacket.FREE_PAINT_BLOCK_ID.equals(
                            BuiltInRegistries.BLOCK.getKey(prev.state().getBlock()))) {
                return;
            }
            CompoundTag data = prev.nbt() == null ? new CompoundTag() : prev.nbt().copy();
            data.put(FreePaintConfig.NBT_KEY, config.writeNbt());
            CreateFreePaintApplyC2SPacket.writeToContraption(contraption, localPos, prev, data);

            var clientBe = contraption.getBlockEntityClientSide(localPos);
            if (clientBe instanceof FreePaintPanelBlockEntityView view) {
                view.setConfig(config);
            } else if (clientBe != null) {
                clientBe.loadWithComponents(data, level.registryAccess());
                clientBe.setChanged();
            }
            contraption.invalidateClientContraptionStructure();
        });
    }
}
