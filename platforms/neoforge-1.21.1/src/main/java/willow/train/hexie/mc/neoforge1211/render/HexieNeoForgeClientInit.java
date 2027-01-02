package willow.train.hexie.mc.neoforge1211.render;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.hexie.renderer.neoforge.HexieClient;
import dev.hexie.renderer.neoforge.text.VectorSurfaceManager;
import java.awt.image.BufferedImage;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.coupler.BellowsDeformation;
import willow.train.hexie.animation.coupler.BuiltinCableShapes;
import willow.train.hexie.animation.coupler.CableDeformation;
import willow.train.hexie.animation.coupler.CouplerCoverKinematics;
import willow.train.hexie.animation.coupler.CouplerRenderEmitter;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.animation.coupler.InterCarriageVisualEmitter;
import willow.train.hexie.animation.emitter.BlockLightInspector;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.emitter.CarriageLightingEmitter;
import willow.train.hexie.animation.emitter.ConsistVisualOrchestrator;
import willow.train.hexie.animation.emitter.WorldVisualEmitter;
import willow.train.hexie.animation.graph.ActionGroupGraph;
import willow.train.hexie.base.collision.AabbCollisionSolver;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.collision.CarriageCollisionVolume;
import willow.train.hexie.base.collision.SupportFrame;
import willow.train.hexie.base.spatial.RayIndex;
import willow.train.hexie.consist.collision.CarriageCollisionBaker;
import willow.train.hexie.consist.hunting.ClientHuntingController;
import willow.train.hexie.consist.hunting.HuntingFrame;
import willow.train.hexie.consist.hunting.VehicleHuntingMotion;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.sync.BodyCells;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation;
import willow.train.hexie.consist.sync.SyncMessage;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;
import willow.train.hexie.render.DeformedMeshSubmission;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.LightSubmission;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2Panel;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.sync.ClientTrackMotionSolver;
import willow.train.hexie.running.sync.TrainMotionProtocol;
import willow.train.hexie.signage.SignageSurfaceEmitter;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.mc.neoforge1211.audio.HexieWillowAudioManager;
import willow.train.hexie.mc.neoforge1211.base.LargeBlockEntityUpdates;
import willow.train.hexie.mc.neoforge1211.base.NeoForgeBaseRegistries;
import willow.train.hexie.mc.neoforge1211.builder.AssemblyBenchScreen;
import willow.train.hexie.mc.neoforge1211.builder.McIntosh128KScreen;
import willow.train.hexie.mc.neoforge1211.builder.NeoForgeBuilderRegistries;
import willow.train.hexie.mc.neoforge1211.consist.CarriageRayScene;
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
 * <p>Vehicle geometry uses API-6. Native Minecraft item displays use the item renderer.
 */
public final class HexieNeoForgeClientInit {
    private static HexieV3NeoForgeRenderConsumer consumer;
    private static NeoForgeWorldRenderBridge worldRenderBridge;

    private HexieNeoForgeClientInit() {}

    public static synchronized void install(IEventBus modBus) {
        if (consumer != null) return;
        HexieClient.install(modBus);
        LargeBlockEntityUpdates.setClientLevel(() -> Minecraft.getInstance().level);
        NeoForgeSignMetricsProvider.install();
        consumer = new HexieV3NeoForgeRenderConsumer();
        consumer.attachToRenderer(be ->
                be instanceof willow.train.hexie.mc.neoforge1211.station.MealTableEntity
                || be instanceof willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity placed
                        && willow.train.hexie.mc.neoforge1211.custom.client.LuggageRackRenderer.needsNative(placed));
        HexieCore.renderer().register(consumer);

        // Release temporary session and preview resources at logout, independent of chunk events.
        NeoForge.EVENT_BUS.addListener(HexieNeoForgeClientInit::onLoggingOut);

        worldRenderBridge = new NeoForgeWorldRenderBridge();
        worldRenderBridge.install(consumer);

        NeoForgeRayPickClientHooks.install();
        NeoForgeConsistClientBridge.install();
        ClientCarriagePhysicsController.install();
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
        willow.train.hexie.mc.neoforge1211.custom.client.LuggageRackRenderer.install();
        willow.train.hexie.mc.neoforge1211.station.client.DiningClient.install(modBus);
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
        event.registerBlockEntityRenderer(NeoForgeStationRegistries.TABLE_BE.get(),
                context -> new willow.train.hexie.mc.neoforge1211.station.client.MealRenderer());
        event.registerBlockEntityRenderer(
                willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries.FREE_PLACE_BE.get(),
                context -> new willow.train.hexie.mc.neoforge1211.custom.client.LuggageRackRenderer());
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
        registerStandalonePath(CarriageDynamicVisualEmitter.OBJ_CR200J_DOOR_LEFT);
        registerStandalonePath(CarriageDynamicVisualEmitter.OBJ_CR200J_DOOR_RIGHT);
        for (String modelPath : willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog.allRequiredModelPaths()) {
            registerStandalonePath(modelPath);
        }
        for (String modelPath : willow.train.hexie.luggage.SuitcaseCatalog.allRequiredModelPaths()) {
            registerStandalonePath(modelPath);
        }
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
        willow.train.hexie.mc.neoforge1211.custom.client.LuggageRackRenderer.clear();
        HexieClient.beginModelBake();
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
        event.registerReloadListener(new SimplePreparableReloadListener<Map<ResourceLocation, BufferedImage>>() {
            @Override
            protected Map<ResourceLocation, BufferedImage> prepare(ResourceManager manager, ProfilerFiller profiler) {
                // First use otherwise runs the mod loader's class transformations on the render thread.
                HexieClient.prepareRenderTypes();
                for (Class<?> type : new Class<?>[] {
                        WorldVisualEmitter.class, CarriageDynamicVisualEmitter.class, CarriageLightingEmitter.class,
                        ConsistVisualOrchestrator.class, NeoForgeConsistClientBridge.class, CarriagePoseInterpolation.class,
                        ClientHuntingController.class, VehicleHuntingMotion.class, HuntingFrame.class, SupportFrame.class,
                        ActionGroupGraph.class, BogeyMount.class, BogeyDefinition.class, CarriageDefinition.class,
                        CouplingEndpoint.class, CouplingFacing.class, CouplingConnection.class, HexieV3NeoForgeRenderConsumer.class,
                        NeoForgeBlockLightInspector.class, BlockLightInspector.class, NeoForgeModelMeshCompiler.class,
                        CarriageRayScene.class, RayIndex.class, BakedQuadCompiler.class,
                        SyncMessage.class, BodyCells.class, CarriageBody.class, CarriageInteractionProtocol.class,
                        TrainMotionProtocol.class, ClientTrackMotionSolver.class, TrainSimulationWorld.class,
                        CarriageCollisionBaker.class, CarriageCollisionShapeCatalog.class, CarriageCollisionVolume.class,
                        AabbCollisionSolver.class, ClientCarriagePhysicsController.class,
                        DynamicTextureSpec.class, VectorTextSurface.class, SignageSurfaceEmitter.class,
                        GizmoOverlaySubmission.class, Viewport3DRequest.class, LightSubmission.class,
                        CarriageDeform.class, DeformedMeshSubmission.class, PartTriangleSource.class,
                        InterCarriageVisualEmitter.class, EndFaceDeformEmitter.class, BellowsDeformation.class,
                        CouplerRenderEmitter.class, CouplerCatalog.class, CouplerCoverKinematics.class,
                        CableDeformation.class, BuiltinCableShapes.class, PassengerPanelGlassOverlay.class,
                        ControlSurface.class, Ctcs2Panel.class
                }) {
                    type.getNestMembers();
                }
                return VectorSurfaceManager.prepareImages(manager,
                        SignageSurfaceEmitter.TEX_LACQUERED_STICKER, SignageSurfaceEmitter.TEX_LACQUERED_LOGO,
                        SignageSurfaceEmitter.TEX_CARRIAGE_NO_SIGN, SignageSurfaceEmitter.TEX_25G_EMBLEM,
                        SignageSurfaceEmitter.TEX_HARMONY_LEFT, SignageSurfaceEmitter.TEX_HARMONY_RIGHT);
            }

            @Override
            protected void apply(Map<ResourceLocation, BufferedImage> images, ResourceManager manager, ProfilerFiller profiler) {
                VectorSurfaceManager.installImages(images);
                reloadClient(manager);
                // SignFontProfiles and the resource images are ready at this point.
                if (images.containsKey(ResourceLocation.parse(SignageSurfaceEmitter.TEX_CARRIAGE_NO_SIGN))) {
                    var plate = SignageSurfaceEmitter.buildCarriageNoSignSurface("default_plate", 0L, 1L,
                            new Cell(0, 0, 0), Face.NORTH, SignDataModels.CarriageNoSign.DEFAULT);
                    VectorSurfaceManager.prepareDefaultPlate(HexieV3NeoForgeRenderConsumer.toVectorSurfaceSpec(plate));
                }
            }
        });
    }

    private static void reloadClient(ResourceManager manager) {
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
    }
}
