package willow.train.hexie.sync.c2s.signs;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.ui.MenuBridge.CarriageBoardMenuView;
import willow.train.hexie.core.board.CarriageBoardAction;
import willow.train.hexie.core.board.CarriageBoardData;
import willow.train.hexie.sync.c2s.HexiePacket;

/** C2S action from the Carriage Management Board screen to the player's active server menu session. */
public record CarriageBoardUpdatePacket(
        int menuId,
        int carriageIndex,
        CarriageBoardAction action,
        CarriageBoardData data,
        int categoryMask) implements HexiePacket {

    public CarriageBoardUpdatePacket {
        carriageIndex = Math.max(0, carriageIndex);
        action = action == null ? CarriageBoardAction.APPLY : action;
        data = data == null ? CarriageBoardData.DEFAULT : data.sanitized();
    }

    public CarriageBoardUpdatePacket(FriendlyByteBuf buf) {
        this(
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readEnum(CarriageBoardAction.class),
                CarriageBoardData.readBuf(buf),
                buf.readVarInt());
    }

    @Override
    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(menuId);
        buf.writeVarInt(carriageIndex);
        buf.writeEnum(action);
        data.writeBuf(buf);
        buf.writeVarInt(categoryMask);
    }

    @Override
    public boolean handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (player.containerMenu instanceof CarriageBoardMenuView menu
                    && menu.asMenu().containerId == menuId) {
                menu.handleAction(player, carriageIndex, action, data, categoryMask);
            }
        });
        return true;
    }
}
