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
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintOmniBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.FreePaintOmniConfig;

/** S2C update refreshing an assembled Create contraption's Free Paint Omni Block on all tracking clients. */
public record CreateFreePaintOmniSyncS2CPacket(
        int entityId,
        UUID entityUuid,
        BlockPos localPos,
        FreePaintOmniConfig config
) implements CustomPacketPayload {
    public static final Type<CreateFreePaintOmniSyncS2CPacket> TYPE =
            new Type<>(HexieConstants.asResource("create_free_paint_omni_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateFreePaintOmniSyncS2CPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeVarInt(pkt.entityId);
                buf.writeUUID(pkt.entityUuid);
                buf.writeBlockPos(pkt.localPos);
                pkt.config.encode(buf);
            },
            buf -> new CreateFreePaintOmniSyncS2CPacket(
                    buf.readVarInt(), buf.readUUID(), buf.readBlockPos(), FreePaintOmniConfig.decode(buf))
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
                    || !CreateFreePaintOmniApplyC2SPacket.FREE_PAINT_OMNI_BLOCK_ID.equals(
                            BuiltInRegistries.BLOCK.getKey(prev.state().getBlock()))) {
                return;
            }
            CompoundTag data = prev.nbt() == null ? new CompoundTag() : prev.nbt().copy();
            data.put(FreePaintOmniConfig.NBT_KEY, config.writeNbt());
            CreateFreePaintApplyC2SPacket.writeToContraption(contraption, localPos, prev, data);

            var clientBe = contraption.getBlockEntityClientSide(localPos);
            if (clientBe instanceof FreePaintOmniBlockEntityView view) {
                view.setConfig(config);
            } else if (clientBe != null) {
                clientBe.loadWithComponents(data, level.registryAccess());
                clientBe.setChanged();
            }
            contraption.invalidateClientContraptionStructure();
        });
    }
}
