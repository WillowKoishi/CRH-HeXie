package willow.train.hexie.compat.create.panel;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.CarriageBoardItemView;

/** Intercepts right-clicks with the Carriage Management Board on assembled Create contraptions. */
public final class CreateCarriageBoardClient {
    private CreateCarriageBoardClient() {}

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void click(InputEvent.InteractionKeyMappingTriggered event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (!event.isUseItem() || player == null || mc.level == null || mc.screen != null
                || player.isSpectator() || !player.mayBuild()) return;
        var hand = boardHand(player, event.getHand());
        if (hand == null) return;
        var picked = CreatePanelInteractionRay.pick(player);
        if (picked == null) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        PacketDistributor.sendToServer(new CreateCarriageBoardOpenPacket(
                picked.carrier().getId(), picked.carrier().getUUID(), hand, picked.hit().getBlockPos()));
    }

    public static InteractionHand boardHand(Player player, InteractionHand requested) {
        if (player.getItemInHand(requested).getItem() instanceof CarriageBoardItemView) return requested;
        if (requested == InteractionHand.MAIN_HAND && player.getMainHandItem().isEmpty()
                && player.getOffhandItem().getItem() instanceof CarriageBoardItemView) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }
}
