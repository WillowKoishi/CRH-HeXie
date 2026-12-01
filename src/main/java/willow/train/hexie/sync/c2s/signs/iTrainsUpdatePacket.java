package willow.train.hexie.sync.c2s.signs;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.ui.MenuBridge.iTrainsMenuView;
import willow.train.hexie.core.itrains.iTrainsAction;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.sync.c2s.HexiePacket;

/** C2S action from the Carriage Management Board screen to the player's active server menu session. */
public record iTrainsUpdatePacket(
        int menuId,
        int carriageIndex,
        iTrainsAction action,
        iTrainsData data,
        int categoryMask) implements HexiePacket {

    public iTrainsUpdatePacket {
        carriageIndex = Math.max(0, carriageIndex);
        action = action == null ? iTrainsAction.APPLY : action;
        data = data == null ? iTrainsData.DEFAULT : data.sanitized();
    }

    public iTrainsUpdatePacket(FriendlyByteBuf buf) {
        this(
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readEnum(iTrainsAction.class),
                iTrainsData.readBuf(buf),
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
            if (player.containerMenu instanceof iTrainsMenuView menu
                    && menu.asMenu().containerId == menuId) {
                menu.handleAction(player, carriageIndex, action, data, categoryMask);
            }
        });
        return true;
    }
}
