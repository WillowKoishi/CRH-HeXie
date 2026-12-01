package willow.train.hexie.sync.s2c;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.ui.MenuBridge.iTrainsMenuView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.itrains.iTrainsConsistResult;

/** S2C authoritative result for a consist reorder or 180-degree carriage flip request. */
public record iTrainsConsistResultPacket(
        int menuId,
        iTrainsConsistResult result) implements CustomPacketPayload {

    public static final Type<iTrainsConsistResultPacket> TYPE =
            new Type<>(HexieConstants.asResource("itrains_consist_result"));

    public static final StreamCodec<RegistryFriendlyByteBuf, iTrainsConsistResultPacket> CODEC =
            StreamCodec.of(
                    (buf, packet) -> {
                        buf.writeVarInt(packet.menuId());
                        packet.result().writeBuf(buf);
                    },
                    buf -> new iTrainsConsistResultPacket(
                            buf.readVarInt(),
                            iTrainsConsistResult.readBuf(buf)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            var player = context.player();
            if (player != null
                    && player.containerMenu instanceof iTrainsMenuView menu
                    && menu.asMenu().containerId == menuId) {
                menu.applyConsistResult(result);
            }
        });
    }
}
