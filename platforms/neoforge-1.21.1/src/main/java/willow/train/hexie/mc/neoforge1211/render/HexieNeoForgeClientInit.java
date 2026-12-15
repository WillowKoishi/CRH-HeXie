package willow.train.hexie.mc.neoforge1211.render;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.hexie.renderer.neoforge.HexieClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.emitter.BlockLightInspector;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.mc.neoforge1211.audio.HexieWillowAudioManager;
import willow.train.hexie.mc.neoforge1211.base.NeoForgeBaseRegistries;
import willow.train.hexie.mc.neoforge1211.builder.AssemblyBenchScreen;
import willow.train.hexie.mc.neoforge1211.builder.McIntosh128KScreen;
import willow.train.hexie.mc.neoforge1211.builder.NeoForgeBuilderRegistries;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistRegistries;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientInit;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickClientHooks;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.mc.neoforge1211.running.BogeySelectionScreen;
import willow.train.hexie.mc.neoforge1211.running.NeoForgeRunningRegistries;
import willow.train.hexie.mc.neoforge1211.signage.NeoForgeSignageRegistries;
import willow.train.hexie.mc.neoforge1211.signage.client.CarriageMarkingScreen;
import willow.train.hexie.mc.neoforge1211.signage.client.CarriageNoSignEditScreen;
import willow.train.hexie.mc.neoforge1211.signage.client.CarriageNumberScreen;
import willow.train.hexie.mc.neoforge1211.signage.client.CarriageTypeSignEditScreen;
import willow.train.hexie.mc.neoforge1211.signage.client.LacqueredBoardEditScreen;
import willow.train.hexie.mc.neoforge1211.signage.client.PanelTextScreen;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelGlassOverlay;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelModels;
import willow.train.hexie.mc.neoforge1211.signage.client.TrainSpeedSignEditScreen;
import willow.train.hexie.mc.neoforge1211.station.NeoForgeStationRegistries;
import willow.train.hexie.mc.neoforge1211.station.client.GroundStationSignScreen;
import willow.train.hexie.mc.neoforge1211.station.client.TicketVendorScreen;
import willow.train.hexie.traincontrol.cab.CabDmiClientState;

/**
 * Client-only bootstrap isolating standalone renderer installation, model registration,
 * resource reload invalidation, unified zero-BER API-6 world/consist render feeds,
 * Z0 capture hooks, and menu screens.
 *
 * <p>ZERO {@code BlockEntityRenderer} registrations; ZERO {@code EntityModel} layer definitions;
 * all display capabilities flow strictly through API-6 into {@code dev.hexie.renderer.*}.
 */
public final class HexieNeoForgeClientInit {
    private static HexieV3NeoForgeRenderConsumer consumer;
    private static NeoForgeWorldRenderBridge worldRenderBridge;

    private HexieNeoForgeClientInit() {}

    public static synchronized void install(IEventBus modBus) {
        if (consumer != null) return;
        HexieClient.install(modBus);
        NeoForgeSignMetricsProvider.install();
        consumer = new HexieV3NeoForgeRenderConsumer();
        consumer.attachToRenderer();
        HexieCore.renderer().register(consumer);

        // Override #3: release ONLY temporary session/surface/preview VRAM on explicit disconnect/logout (NEVER ChunkEvent.Unload).
        NeoForge.EVENT_BUS.addListener(HexieNeoForgeClientInit::onLoggingOut);

        worldRenderBridge = new NeoForgeWorldRenderBridge();
        worldRenderBridge.install(consumer);

        NeoForgeRayPickClientHooks.install();
        NeoForgeConsistClientBridge.install();
        willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController.install();
        willow.train.hexie.mc.neoforge1211.consist.CarriageCamera.install();
        CabDmiClientState.installClientHandler(HexieCore.network());
        willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController.install();
        willow.train.hexie.mc.neoforge1211.traincontrol.HudFonts.register(modBus);
        willow.train.hexie.mc.neoforge1211.traincontrol.DrivingConsoleHud.install();
        modBus.addListener(willow.train.hexie.mc.neoforge1211.traincontrol.SurfaceControlCaption::register);
        willow.train.hexie.mc.neoforge1211.base.client.StartupWarningScreen.register();

        PassengerPanelModels.register(modBus);
        modBus.addListener(net.neoforged.bus.api.EventPriority.LOWEST, InventoryBlockModels::register);
        PassengerPanelGlassOverlay.register();
        willow.train.hexie.mc.neoforge1211.builder.McIntosh128KClientRenderer.install(modBus);
        modBus.addListener(willow.train.hexie.mc.neoforge1211.running.BogeyTopModel::register);
        modBus.addListener(SmoothShellNormals::register);
        modBus.addListener(net.neoforged.bus.api.EventPriority.LOW, consumer.compiler()::wrapStaticShellModels);
        CustomClientInit.install(modBus);
        modBus.addListener(willow.train.hexie.mc.neoforge1211.custom.client.ModelWorkbenchItemRenderer::registerClientExtensions);
        modBus.addListener(willow.train.hexie.mc.neoforge1211.custom.client.ModelWorkbenchItemRenderer::onModifyBakingResult);
        willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache.manager().loadPaintIndexAsync();
        willow.train.hexie.mc.neoforge1211.packs.client.PackClientInit.install();
        willow.train.hexie.mc.neoforge1211.packs.client.HXInventoryEvents.install();
        willow.train.hexie.mc.neoforge1211.packs.client.HarmonyWrenchTooltip.install();
        willow.train.hexie.mc.neoforge1211.packs.client.LocalizedItemTooltips.install();
        willow.train.hexie.mc.neoforge1211.running.HarmonyWrenchClientHooks.install();
        willow.train.hexie.mc.neoforge1211.flow.CarriageFlowClient.register(modBus);
        willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsScreen.installClientBridge();
        HexieWillowAudioManager.install();
        modBus.addListener(
                net.neoforged.neoforge.client.event.sound.SoundEngineLoadEvent.class,
                event -> HexieWillowAudioManager.instance().onSoundEngineLoaded());
        modBus.addListener(HexieNeoForgeClientInit::registerEntityRenderers);
        modBus.addListener(HexieNeoForgeClientInit::registerScreens);
        modBus.addListener(HexieNeoForgeClientInit::registerAdditionalModels);
        modBus.addListener(HexieNeoForgeClientInit::onModelsBaked);
        modBus.addListener(HexieNeoForgeClientInit::registerReloadListeners);
        modBus.addListener(NeoForgeGenieEffectBridge::registerShader);
    }

    public static HexieV3NeoForgeRenderConsumer renderConsumer() {
        return consumer;
    }

    public static PartTriangleSource partTriangleSource() {
        HexieV3NeoForgeRenderConsumer rc = consumer;
        return rc != null ? rc.partTriangleSource() : PartTriangleSource.EMPTY;
    }

    public static BlockLightInspector blockLightInspector() {
        HexieV3NeoForgeRenderConsumer rc = consumer;
        return rc != null ? rc.blockLightInspector() : BlockLightInspector.pureJavaFallback();
    }

    public static NeoForgeWorldRenderBridge worldRenderBridge() {
        return worldRenderBridge;
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        HexieWillowAudioManager.instance().onLoggingOut();
        willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore.clearClientCache();
        PassengerPanelGlassOverlay.clear();
        willow.train.hexie.mc.neoforge1211.builder.McIntosh128KClientRenderer.clear();
        willow.train.hexie.mc.neoforge1211.custom.client.ModelWorkbenchItemRenderer.clearCache();
        HexieV3NeoForgeRenderConsumer rc = consumer;
        if (rc == null) return;
        if (RenderSystem.isOnRenderThread()) {
            rc.clear();
        } else {
            Minecraft mc = Minecraft.getInstance();
            final var departing = mc != null ? mc.level : null;
            RenderSystem.recordRenderCall(() -> {
                Minecraft curMc = Minecraft.getInstance();
                var curLevel = curMc != null ? curMc.level : null;
                if (curLevel == null || curLevel == departing) {
                    rc.clear();
                }
            });
        }
    }

    private static void registerEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        // Invisible entity shells: satisfy MC dispatcher cleanly; all carriage visuals render via API-6.
        event.registerEntityRenderer(NeoForgeBaseRegistries.SEAT_ENTITY.get(), NoopRenderer::new);
        event.registerEntityRenderer(NeoForgeConsistRegistries.CARRIAGE_ENTITY.get(), NoopRenderer::new);
        event.registerBlockEntityRenderer(
                NeoForgeBuilderRegistries.CARRIAGE_ASSEMBLY_BENCH_BE.get(),
                willow.train.hexie.mc.neoforge1211.builder.CarriageAssemblyBenchBlockEntityRenderer::new);
    }

    private static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(NeoForgeBuilderRegistries.MCINTOSH128K_MENU.get(), McIntosh128KScreen::new);
        event.register(NeoForgeBuilderRegistries.ASSEMBLY_BENCH_MENU.get(), AssemblyBenchScreen::new);
        event.register(NeoForgeRunningRegistries.BOGEY_SELECTION_MENU.get(), BogeySelectionScreen::new);
        event.register(NeoForgeStationRegistries.GROUND_STATION_SIGN_MENU.get(), GroundStationSignScreen::new);
        event.register(NeoForgeStationRegistries.TICKET_VENDOR_MENU.get(), TicketVendorScreen::new);
        event.register(NeoForgeSignageRegistries.CARRIAGE_TYPE_SIGN_EDIT_MENU.get(), CarriageTypeSignEditScreen::new);
        event.register(NeoForgeSignageRegistries.CARRIAGE_NO_SIGN_EDIT_MENU.get(), CarriageNoSignEditScreen::new);
        event.register(NeoForgeSignageRegistries.LAQUERED_BOARD_EDIT_MENU.get(), LacqueredBoardEditScreen::new);
        event.register(NeoForgeSignageRegistries.TRAIN_SPEED_SIGN_EDIT_MENU.get(), TrainSpeedSignEditScreen::new);
        event.register(NeoForgeSignageRegistries.CARRIAGE_NUMBER_MENU.get(), CarriageNumberScreen::new);
        event.register(NeoForgeSignageRegistries.PANEL_TEXT_MENU.get(), PanelTextScreen::new);
        event.register(NeoForgeSignageRegistries.CARRIAGE_MARKING_MENU.get(), CarriageMarkingScreen::new);
    }

    private static void registerAdditionalModels(ModelEvent.RegisterAdditional event) {
        if (consumer == null) return;
        for (net.minecraft.world.level.block.Block block : willow.train.hexie.mc.neoforge1211.carbody.NeoForgeCarbodyRegistries.doorBlocks()) {
            if (block instanceof willow.train.hexie.mc.neoforge1211.carbody.CustomRenderedDoorBlock door) {
                registerDoorLocations(door.getLeftDoorModelLocations());
                registerDoorLocations(door.getRightDoorModelLocations());
            }
        }
        for (net.minecraft.world.level.block.Block block : willow.train.hexie.mc.neoforge1211.carbody.NeoForgeCarbodyRegistries.endFaceBlocks()) {
            if (block instanceof willow.train.hexie.mc.neoforge1211.carbody.OBJRenderableEndFaceBlock endFace) {
                registerDoorLocations(endFace.getDoorModelLocations());
            }
        }
        consumer.compiler().registerStandaloneModel(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "block/locos/ss7d/head/wiper_left"));
        consumer.compiler().registerStandaloneModel(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "block/locos/ss7d/head/wiper_right"));
        consumer.compiler().registerStandaloneModel(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "block/locos/ss7d/head/side_plates"));
        consumer.compiler().registerStandaloneModel(
                willow.train.hexie.mc.neoforge1211.flow.CarriageFlowAssetsAdapter.STANDARD_TRACK_MODEL);
        for (String modelPath : willow.train.hexie.animation.coupler.CouplerRenderEmitter.allRequiredModelPaths()) {
            ResourceLocation rl = ResourceLocation.tryParse(modelPath);
            if (rl != null) consumer.compiler().registerStandaloneModel(rl);
        }
        registerStandalonePath(willow.train.hexie.animation.coupler.InterCarriageVisualEmitter.CR200J_FAIRING_LEFT);
        registerStandalonePath(willow.train.hexie.animation.coupler.InterCarriageVisualEmitter.CR200J_FAIRING_RIGHT);
        registerStandalonePath(willow.train.hexie.animation.coupler.InterCarriageVisualEmitter.CR200J_WIND_SHIELD_1);
        registerStandalonePath(willow.train.hexie.animation.coupler.InterCarriageVisualEmitter.CR200J_WIND_SHIELD_2);
        registerStandalonePath(willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.OBJ_CR200J_DOOR_LEFT);
        registerStandalonePath(willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.OBJ_CR200J_DOOR_RIGHT);
        for (ResourceLocation loc : consumer.compiler().standaloneModels()) {
            event.register(ModelResourceLocation.standalone(loc));
        }
    }

    private static void registerStandalonePath(String modelPath) {
        if (consumer == null || modelPath == null || modelPath.isBlank()) return;
        ResourceLocation rl = ResourceLocation.tryParse(modelPath);
        if (rl != null) consumer.compiler().registerStandaloneModel(rl);
    }

    private static void onModelsBaked(ModelEvent.BakingCompleted event) {
        HexieClient.precompileShaders();
        if (consumer != null) {
            // Invalidate stale baked meshes BEFORE prewarming the newly baked model set so the trailing
            // ResourceManagerReloadListener pass never wipes freshly prewarmed canonical caches.
            consumer.compiler().invalidateModelCaches();
            consumer.compiler().prewarmModelCaches(event.getModels());
        }
    }

    private static void registerDoorLocations(willow.train.hexie.mc.neoforge1211.carbody.DoorModelLocations locs) {
        if (locs == null || consumer == null) return;
        if (locs.first() != null) consumer.compiler().registerStandaloneModel(locs.first());
        if (locs.second() != null) consumer.compiler().registerStandaloneModel(locs.second());
    }

    private static void registerReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            HexieWillowAudioManager.instance().onResourceReload(manager);
            if (consumer != null) {
                consumer.onResourceReload();
            }
            if (worldRenderBridge != null) {
                worldRenderBridge.onResourceReload();
            }
            NeoForgeConsistClientBridge.onResourceReload();
            willow.train.hexie.mc.neoforge1211.builder.McIntosh128KClientRenderer.onResourceReload();
            willow.train.hexie.mc.neoforge1211.custom.client.ModelWorkbenchItemRenderer.clearCache();
        });
    }
}
