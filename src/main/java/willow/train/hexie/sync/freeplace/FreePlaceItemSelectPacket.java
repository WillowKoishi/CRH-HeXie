package willow.train.hexie.sync.freeplace;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.freeplace.FreePlaceModel;

/** Client-to-server selection of which model (硬座 / 软座) a held Free Place (随心放) item will place. */
public record FreePlaceItemSelectPacket(InteractionHand hand, String modelId) implements CustomPacketPayload {
    public static final Type<FreePlaceItemSelectPacket> TYPE =
            new Type<>(HexieConstants.asResource("free_place_item_select"));

    public static final StreamCodec<RegistryFriendlyByteBuf, FreePlaceItemSelectPacket> CODEC = StreamCodec.of(
            (buf, pkt) -> {
                buf.writeEnum(pkt.hand);
                buf.writeUtf(pkt.modelId, 64);
            },
            buf -> new FreePlaceItemSelectPacket(buf.readEnum(InteractionHand.class), buf.readUtf(64)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            ItemStack stack = player.getItemInHand(hand);
            if (stack.isEmpty()) return;
            var key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (key == null || !HexieConstants.MOD_ID.equals(key.getNamespace()) || !"free_place".equals(key.getPath())) {
                return;
            }
            FreePlaceConfig.writeItemModelId(stack, FreePlaceModel.fromId(modelId).id());
        });
    }
}
