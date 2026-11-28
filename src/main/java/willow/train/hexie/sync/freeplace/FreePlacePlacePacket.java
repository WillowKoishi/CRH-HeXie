package willow.train.hexie.sync.freeplace;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.freeplace.FreePlaceConfig;

/** Client-to-server placement of a Free Place (随心放) block with exact facing & Ctrl 16x16 offset. */
public record FreePlacePlacePacket(BlockPos placePos, InteractionHand hand, FreePlaceConfig config)
        implements CustomPacketPayload {
    public static final Type<FreePlacePlacePacket> TYPE =
            new Type<>(HexieConstants.asResource("free_place_place"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FreePlacePlacePacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeBlockPos(pkt.placePos);
                buf.writeEnum(pkt.hand);
                pkt.config.writeBuf(buf);
            },
            buf -> new FreePlacePlacePacket(buf.readBlockPos(), buf.readEnum(InteractionHand.class), FreePlaceConfig.readBuf(buf)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (player.isSpectator() || !player.mayBuild()) return;
            ItemStack stack = player.getItemInHand(hand);
            if (stack.isEmpty()) return;
            var itemKey = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (itemKey == null || !HexieConstants.MOD_ID.equals(itemKey.getNamespace()) || !"free_place".equals(itemKey.getPath())) {
                return;
            }
            var level = player.serverLevel();
            if (!level.isLoaded(placePos)) return;
            if (player.distanceToSqr(Vec3.atCenterOf(placePos)) > 100.0) return;
            if (!level.getBlockState(placePos).canBeReplaced()) return;

            Block block = BuiltInRegistries.BLOCK.get(HexieConstants.asResource("free_place"));
            if (block == Blocks.AIR) return;
            BlockState placedState = block.defaultBlockState();
            if (!level.setBlock(placePos, placedState, Block.UPDATE_ALL)) return;

            if (level.getBlockEntity(placePos) instanceof FreePlaceBlockEntityView view) {
                view.setConfig(config);
            }
            SoundType sound = placedState.getSoundType(level, placePos, player);
            level.playSound(null, placePos, sound.getPlaceSound(), SoundSource.BLOCKS,
                    (sound.getVolume() + 1.0f) / 2.0f, sound.getPitch() * 0.8f);
            if (!player.getAbilities().instabuild) {
                stack.shrink(1);
            }
        });
    }
}
