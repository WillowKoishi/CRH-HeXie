package willow.train.hexie.compat.create.client;

import com.simibubi.create.content.contraptions.actors.trainControls.ControlsHandler;
import com.simibubi.create.content.contraptions.actors.trainControls.ControlsInputPacket;
import com.simibubi.create.content.trains.schedule.ScheduleItem;
import java.util.List;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.blocks.SemaphoreEntityInit;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.compat.create.shadow.NavigatorDisplay;
import willow.train.hexie.compat.create.shadow.ShadowCarriageContraption.RenderRules;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController;

/** Client-only registration entry point for HeXie Create compatibility. */
public final class CreateCompatClientInit {
    private CreateCompatClientInit() {}

    /** The HeXie picker sends a server click without Create's local click callback. */
    public static void syncControls(ShadowCarriageEntity entity, BlockPos pos) {
        var player = Minecraft.getInstance().player;
        var previous = ControlsHandler.getContraption();
        if (player == null) return;
        if (pos == null || !player.getUUID().equals(entity.getControllingPlayer().orElse(null))) {
            if (previous == entity) ControlsHandler.stopControlling();
            return;
        }
        if (previous != null && previous != entity && !previous.isRemoved()) {
            // Do not overwrite a live native Create session.
            CatnipServices.NETWORK.sendToServer(new ControlsInputPacket(List.of(), false, entity.getId(), pos, true));
            return;
        }
        if (previous == entity && pos.equals(ControlsHandler.getControlsPos())) return;
        if (previous != null) ControlsHandler.stopControlling();
        ControlsHandler.startControlling(entity, pos);
    }

    public static void register(IEventBus modBus) {
        CreateCompatPartialModels.init();
        CarriageParts.install(modBus);
        if (willow.train.hexie.compat.create.cee.CeeCompat.isLoaded()) {
            modBus.addListener(willow.train.hexie.compat.create.cee.PantographBaseModels::onBaking);
        }

        modBus.addListener(CreateCompatClientInit::onRegisterMenuScreens);
        modBus.addListener(CreateCompatClientInit::onRegisterRenderers);
        modBus.addListener(CreateCompatClientInit::onRegisterClientExtensions);

        BallastCurveBuffers.register(modBus);
        RailxCompat.registerClient(modBus);
        NeoForge.EVENT_BUS.register(CurvedBallastInteraction.class);
        NeoForge.EVENT_BUS.register(SemaphoreScreenEvents.class);

        // V3 owns the base mesh and the moving attachments. The shadow keeps Create's live state.
        NeoForgeModelMeshCompiler.setExternalDynamicBlockFilter(RenderRules::isCreateDynamicRenderedBlock);
        NeoForgeModelMeshCompiler.setExternalBlockStateTransform(RenderRules::transformStaticCarbodyState);
        NeoForgeConsistClientBridge.setExternalActorDoor(RenderRules::isActorDoor);
        NeoForgeConsistClientBridge.setExternalInteractiveBlockPredicate(RenderRules::isCreateInteractiveBlockData);
        NeoForgeConsistClientBridge.setExternalClientInteraction(NavigatorDisplay::interact);
        // Yield console direct-click when holding a Create ScheduleItem or sneaking empty-hand so timetable
        // insertion/extraction always reaches the server even when aiming directly at a handle or button.
        NeoForgeCabClientController.setExternalDirectClickBypassPredicate((mc, hand, sneaking) -> {
            if (mc == null || mc.player == null) return false;
            ItemStack held = mc.player.getItemInHand(hand);
            if (held.getItem() instanceof ScheduleItem) {
                return true;
            }
            InteractionHand other = hand == InteractionHand.MAIN_HAND
                    ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            if (mc.player.getItemInHand(other).getItem() instanceof ScheduleItem) {
                return true;
            }
            return sneaking && held.isEmpty();
        });
    }

    private static void onRegisterMenuScreens(RegisterMenuScreensEvent event) {
        event.register(CreateTrackRegistries.STANDARD_TRACK_PAVING_MENU.get(), StandardTrackPavingScreen::new);
        event.register(CreateTrackRegistries.CUSTOM_CONSOLE_CREATE_FREQ_MENU.get(), CreateFrequencyPickerScreen::new);
    }

    private static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(SemaphoreEntityInit.HX_SEMAPHORE.get(), ThroughSignalRenderer::new);
        event.registerBlockEntityRenderer(SemaphoreEntityInit.ADJUSTABLE_SEMAPHORE.get(), AdjustableSignalRenderer::new);
    }

    private static void onRegisterClientExtensions(RegisterClientExtensionsEvent event) {
        event.registerBlock(new StandardTrackRenderProperties(), CreateTrackRegistries.allTrackBlocks());
    }
}
