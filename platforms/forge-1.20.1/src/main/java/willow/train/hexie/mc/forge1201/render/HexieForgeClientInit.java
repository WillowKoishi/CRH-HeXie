package willow.train.hexie.mc.forge1201.render;

import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.base.ForgeBaseRegistries;
import willow.train.hexie.mc.forge1201.builder.BlueprintTableScreen;
import willow.train.hexie.mc.forge1201.builder.ForgeBuilderRegistries;
import willow.train.hexie.mc.forge1201.consist.ForgeConsistClientBridge;
import willow.train.hexie.mc.forge1201.consist.ForgeConsistRegistries;
import willow.train.hexie.mc.forge1201.custom.client.CustomClientInit;
import willow.train.hexie.mc.forge1201.host.ForgeRayPickClientHooks;
import willow.train.hexie.mc.forge1201.host.ForgeWorldRenderBridge;
import willow.train.hexie.mc.forge1201.running.BogeySelectionScreen;
import willow.train.hexie.mc.forge1201.running.ForgeRunningRegistries;
import willow.train.hexie.mc.forge1201.signage.ForgeSignageRegistries;
import willow.train.hexie.mc.forge1201.signage.client.CarriageMarkingScreen;
import willow.train.hexie.mc.forge1201.signage.client.CarriageNoSignEditScreen;
import willow.train.hexie.mc.forge1201.signage.client.CarriageNumberScreen;
import willow.train.hexie.mc.forge1201.signage.client.CarriageTypeSignEditScreen;
import willow.train.hexie.mc.forge1201.signage.client.LacqueredBoardEditScreen;
import willow.train.hexie.mc.forge1201.signage.client.PanelTextScreen;
import willow.train.hexie.mc.forge1201.signage.client.PassengerPanelModels;
import willow.train.hexie.mc.forge1201.signage.client.TrainSpeedSignEditScreen;
import willow.train.hexie.mc.forge1201.station.ForgeStationRegistries;
import willow.train.hexie.mc.forge1201.station.client.GroundStationSignScreen;
import willow.train.hexie.mc.forge1201.station.client.TicketVendorScreen;
import willow.train.hexie.mc.forge1201.traincontrol.Ctcs2DmiScreen;

/**
 * Client-only Forge 1.20.1 bootstrap (100% symmetric with NeoForge 1.21.1) registering
 * {@link HexieV3ForgeRenderConsumer} into {@link HexieCore#renderer()}, entity NoopRenderers,
 * all menu screens, Z0 capture hooks, Z8/Z9 client UIs, and API-6 world/consist render feeds.
 * ZERO {@code BlockEntityRenderer}, ZERO {@code VertexConsumer}, ZERO {@code MultiBufferSource}.
 */
public final class HexieForgeClientInit {
    private static HexieV3ForgeRenderConsumer consumer;
    private static ForgeWorldRenderBridge worldRenderBridge;

    private HexieForgeClientInit() {}

    public static synchronized void install(IEventBus modBus) {
        if (consumer != null) return;
        consumer = new HexieV3ForgeRenderConsumer();
        HexieCore.renderer().register(consumer);

        worldRenderBridge = new ForgeWorldRenderBridge();
        worldRenderBridge.install();

        ForgeRayPickClientHooks.install();
        ForgeConsistClientBridge.install();
        Ctcs2DmiScreen.installClientHandler();

        PassengerPanelModels.register(modBus);
        modBus.addListener(net.minecraftforge.eventbus.api.EventPriority.LOWEST, InventoryBlockModels::register);
        CustomClientInit.install(modBus);
        modBus.addListener(HexieForgeClientInit::registerEntityRenderers);
        modBus.addListener(HexieForgeClientInit::onClientSetup);
        modBus.addListener(HexieForgeClientInit::registerReloadListeners);
    }

    public static HexieV3ForgeRenderConsumer renderConsumer() {
        return consumer;
    }

    private static void registerEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ForgeBaseRegistries.SEAT_ENTITY.get(), NoopRenderer::new);
        event.registerEntityRenderer(ForgeConsistRegistries.CARRIAGE_ENTITY.get(), NoopRenderer::new);
    }

    private static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            MenuScreens.register(ForgeBuilderRegistries.BLUEPRINT_TABLE_MENU.get(), BlueprintTableScreen::new);
            MenuScreens.register(ForgeRunningRegistries.BOGEY_SELECTION_MENU.get(), BogeySelectionScreen::new);
            MenuScreens.register(ForgeStationRegistries.GROUND_STATION_SIGN_MENU.get(), GroundStationSignScreen::new);
            MenuScreens.register(ForgeStationRegistries.TICKET_VENDOR_MENU.get(), TicketVendorScreen::new);
            MenuScreens.register(ForgeSignageRegistries.CARRIAGE_TYPE_SIGN_EDIT_MENU.get(), CarriageTypeSignEditScreen::new);
            MenuScreens.register(ForgeSignageRegistries.CARRIAGE_NO_SIGN_EDIT_MENU.get(), CarriageNoSignEditScreen::new);
            MenuScreens.register(ForgeSignageRegistries.LAQUERED_BOARD_EDIT_MENU.get(), LacqueredBoardEditScreen::new);
            MenuScreens.register(ForgeSignageRegistries.TRAIN_SPEED_SIGN_EDIT_MENU.get(), TrainSpeedSignEditScreen::new);
            MenuScreens.register(ForgeSignageRegistries.CARRIAGE_NUMBER_MENU.get(), CarriageNumberScreen::new);
            MenuScreens.register(ForgeSignageRegistries.PANEL_TEXT_MENU.get(), PanelTextScreen::new);
            MenuScreens.register(ForgeSignageRegistries.CARRIAGE_MARKING_MENU.get(), CarriageMarkingScreen::new);
        });
    }

    private static void registerReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            if (worldRenderBridge != null) {
                worldRenderBridge.onResourceReload();
            }
        });
    }
}
