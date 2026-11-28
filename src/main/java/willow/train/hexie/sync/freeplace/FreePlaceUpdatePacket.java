package willow.train.hexie.sync.freeplace;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.freeplace.FreePlaceConfig;

/** Client-to-server update for a placed Free Place (随心放) block's model, rotation, and offset. */
public record FreePlaceUpdatePacket(BlockPos pos, FreePlaceConfig config) implements CustomPacketPayload {
    public static final Type<FreePlaceUpdatePacket> TYPE =
            new Type<>(HexieConstants.asResource("free_place_update"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FreePlaceUpdatePacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeBlockPos(pkt.pos);
                pkt.config.writeBuf(buf);
            },
            buf -> new FreePlaceUpdatePacket(buf.readBlockPos(), FreePlaceConfig.readBuf(buf)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (player.isSpectator() || !player.mayBuild()) return;
            var level = player.serverLevel();
            if (!level.isLoaded(pos)) return;
            if (player.distanceToSqr(Vec3.atCenterOf(pos)) > 144.0) return;
            if (level.getBlockEntity(pos) instanceof FreePlaceBlockEntityView view) {
                view.setConfig(config.withModel(view.config().modelId()));
            }
        });
    }
}
