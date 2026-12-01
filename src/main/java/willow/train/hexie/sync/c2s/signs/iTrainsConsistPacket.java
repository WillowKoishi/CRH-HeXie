package willow.train.hexie.sync.c2s.signs;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.ui.MenuBridge.iTrainsMenuView;
import willow.train.hexie.core.itrains.iTrainsConsistAction;
import willow.train.hexie.sync.c2s.HexiePacket;

/** C2S consist structural request (drag-reorder or 180-degree flip) from the iTrains screen. */
public record iTrainsConsistPacket(
        int menuId,
        iTrainsConsistAction action,
        int fromIndex,
        int toIndex) implements HexiePacket {

    public iTrainsConsistPacket {
        action = action == null ? iTrainsConsistAction.REORDER : action;
        fromIndex = Math.max(0, fromIndex);
        toIndex = Math.max(0, toIndex);
    }

    public iTrainsConsistPacket(FriendlyByteBuf buf) {
        this(
                buf.readVarInt(),
                buf.readEnum(iTrainsConsistAction.class),
                buf.readVarInt(),
                buf.readVarInt());
    }

    @Override
    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(menuId);
        buf.writeEnum(action);
        buf.writeVarInt(fromIndex);
        buf.writeVarInt(toIndex);
    }

    @Override
    public boolean handle(IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (player.containerMenu instanceof iTrainsMenuView menu
                    && menu.asMenu().containerId == menuId) {
                menu.handleConsistAction(player, action, fromIndex, toIndex);
            }
        });
        return true;
    }
}
