package willow.train.hexie.compat.create.panel;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.core.HexieConstants;

/** C2S request to open the Carriage Management Board for the clicked single Create contraption carriage. */
public record CreateiTrainsOpenPacket(
        int entityId,
        UUID entityUuid,
        InteractionHand hand,
        BlockPos clickedPos) implements CustomPacketPayload {

    public static final Type<CreateiTrainsOpenPacket> TYPE =
            new Type<>(HexieConstants.asResource("open_itrains"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CreateiTrainsOpenPacket> CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeVarInt(value.entityId);
                buf.writeUUID(value.entityUuid);
                buf.writeEnum(value.hand);
                buf.writeBlockPos(value.clickedPos);
            },
            buf -> new CreateiTrainsOpenPacket(
                    buf.readVarInt(),
                    buf.readUUID(),
                    buf.readEnum(InteractionHand.class),
                    buf.readBlockPos()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (player.level().getEntity(entityId) instanceof AbstractContraptionEntity carrier
                    && carrier.getUUID().equals(entityUuid)) {
                CreateiTrainsTarget.open(player, carrier, hand, clickedPos);
            }
        });
    }
}
