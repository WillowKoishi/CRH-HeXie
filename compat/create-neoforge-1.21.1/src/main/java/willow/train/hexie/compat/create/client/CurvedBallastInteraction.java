package willow.train.hexie.compat.create.client;

import com.simibubi.create.content.trains.track.TrackBlockOutline;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries.TrackBed;
import willow.train.hexie.compat.create.blocks.TrackBallast;
import willow.train.hexie.compat.create.blocks.TrackBallastPacket;

/** Intercepts right-click with a full block on curved ballast tracks before Create's default interaction. */
public final class CurvedBallastInteraction {
    private CurvedBallastInteraction() {}

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onClickInput(InputEvent.InteractionKeyMappingTriggered event) {
        var minecraft = Minecraft.getInstance();
        var player = minecraft.player;
        var selection = TrackBlockOutline.result;
        if (minecraft.screen != null || !event.isUseItem() || selection == null || player == null
                || !TrackBallast.canPaint(player, player.getMainHandItem())) {
            return;
        }
        var curve = selection.blockEntity().getConnections().get(selection.loc().curveTarget());
        if (curve == null || CreateTrackRegistries.bed(curve.getMaterial()) != TrackBed.BALLAST) {
            return;
        }
        PacketDistributor.sendToServer(new TrackBallastPacket(
                selection.blockEntity().getBlockPos(),
                selection.loc().curveTarget(),
                selection.loc().segment()));
        player.swing(InteractionHand.MAIN_HAND);
        event.setCanceled(true);
    }
}
