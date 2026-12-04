package willow.train.hexie.sync.modelworkbench;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.world.BlockEntityViews.ModelWorkbenchBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.modelworkbench.ModelWorkbenchConfig;

/**
 * C2S packet applying an edited {@link ModelWorkbenchConfig} to a Model Workbench BlockEntity.
 */
public record ModelWorkbenchApplyC2SPacket(BlockPos pos, ModelWorkbenchConfig config) implements CustomPacketPayload {
    public static final Type<ModelWorkbenchApplyC2SPacket> TYPE =
            new Type<>(HexieConstants.asResource("model_workbench_apply"));

    public static final StreamCodec<FriendlyByteBuf, ModelWorkbenchApplyC2SPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeBlockPos(pkt.pos);
                pkt.config.writeBuf(buf);
            },
            buf -> new ModelWorkbenchApplyC2SPacket(buf.readBlockPos(), ModelWorkbenchConfig.readBuf(buf))
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            Level level = player.level();
            if (!level.isLoaded(pos)) return;
            if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 64.0 * 64.0) return;
            if (level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntityView view) {
                view.setConfig(config);
            }
        });
    }
}
