package willow.train.hexie.mc.neoforge1211.custom.client;

import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.custom.CustomClientHooks;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleClientHooks;
import willow.train.hexie.mc.neoforge1211.omniconsole.client.OmniConsoleEditorScreen;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.itrains.ITrainsConsistOp;
import willow.train.hexie.itrains.ITrainsSnapshot;
import willow.train.hexie.mc.neoforge1211.itrains.NeoForgeITrainsBridge;
import willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsScreen;
import willow.train.hexie.mc.neoforge1211.network.PacketBuffers;

/** Binds client-only controllers and render lifecycle callbacks once per game. */
public final class CustomClientInit {
    private static boolean installed;

    private CustomClientInit() {}

    public static synchronized void install(IEventBus modBus) {
        if (installed) return;
        installed = true;

        FreePaintBrush.install();
        willow.train.hexie.mc.neoforge1211.luggage.client.SuitcaseHeldClientRenderer.install();
        installEditors();
        installITrains();
        installAssetReceivers();
        modBus.addListener(CustomClientInit::registerReloadListeners);
        modBus.addListener(CustomClientInit::registerClientExtensions);
        NeoForge.EVENT_BUS.addListener(CustomClientInit::onTick);
        NeoForge.EVENT_BUS.addListener(CustomClientInit::afterLevel);
        NeoForge.EVENT_BUS.addListener(CustomClientInit::onLogout);
    }

    private static void installEditors() {
        CustomClientHooks.setStickerEditorOpener((pos, face, mode) ->
                Minecraft.getInstance().setScreen(new StickerEditorScreen(pos, face, mode)));
        CustomClientHooks.setStickerBlockClickHandler(StickerClientController::handleRightClickBlock);

        StickerClientController.installInputHooks();

        CustomClientHooks.setStickerModeOpener(StickerClientController::openSettingsScreen);

        CustomClientHooks.setFreePlaceEditorOpener(pos -> {
            Minecraft mc = Minecraft.getInstance();
            FreePlaceConfig initial = (mc.level != null && mc.level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be)
                    ? be.config() : FreePlaceConfig.DEFAULT;
            mc.setScreen(new FreePlaceEditScreen(pos, initial));
        });
        CustomClientHooks.setFreePlaceHandlers(
                FreePlaceClientController::handlePlaceBlock,
                FreePlaceClientController::handlePlaceAir);
        FreePlaceClientController.install();

        CustomClientHooks.setWorkbenchHooks(
                pos -> {
                    Minecraft mc = Minecraft.getInstance();
                    SceneConfig initial = (mc.level != null && mc.level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntity be)
                            ? be.config() : SceneConfig.EMPTY;
                    mc.setScreen(new ModelWorkbenchScreen(pos, initial));
                },
                (pos, face) -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.setScreen(new ModelWorkbenchScreen(pos, SceneConfig.EMPTY));
                });
        ModelWorkbenchScreen.installClientHooks();

        OmniConsoleClientHooks.setEditorOpener((pos, selectedUid) -> {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> mc.setScreen(new OmniConsoleEditorScreen(pos, selectedUid)));
        });
        OmniConsoleClientHooks.setRenderInvalidator(pos -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.level != null && pos != null) {
                NeoForgeWorldRenderBridge.onClientBlockEntityPacket(mc.level, pos);
            }
        });
        OmniConsoleEditorScreen.installClientHooks();
    }

    private static void installITrains() {
        CustomClientHooks.setITrainsOpener(payload -> {
            if (payload == null || payload.length == 0) return;
            ITrainsSnapshot.SessionBundle bundle = PacketBuffers.decode(payload, NeoForgeITrainsBridge::readSessionBundleBuf);
            if (bundle.carriages().isEmpty()) return;
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> mc.setScreen(new ITrainsScreen(bundle)));
        });
        CustomClientHooks.setITrainsConsistResultHandler(payload -> {
            if (payload == null || payload.length == 0) return;
            ITrainsConsistOp.Result result = PacketBuffers.decode(payload, NeoForgeITrainsBridge::readConsistResultBuf);
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (mc.screen instanceof ITrainsScreen screen) screen.onConsistResult(result);
            });
        });
    }

    private static void installAssetReceivers() {
        CustomNetworkHandlers.setClientReceivers(
                CustomClientAssetCache::onAssetDownload,
                StickerClientController::onChunkSync,
                StickerClientController::hasStickerTouching);
        CustomNetworkHandlers.setClientPaintSyncReceivers(
                CustomClientAssetCache::onPaintManifestSync,
                CustomClientAssetCache::onPaintManifestDelta,
                CustomClientAssetCache::onPaintBatchReceived);
    }

    private static void onTick(ClientTickEvent.Post event) {
        CustomClientAssetCache.tickPaintBatchQueue();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.level != null && !mc.isPaused()) {
            CustomClientAssetCache.workbenchSession().tickAll20Hz();
        }
    }

    private static void afterLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        FreePaintEntranceAnimator.recordWorldCamera(
                event.getModelViewMatrix(),
                event.getProjectionMatrix(),
                event.getCamera().getPosition());
    }

    private static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        StickerClientController.clearAll();
        CustomClientAssetCache.onServerDisconnect(event.getConnection());
        CrhPanelStorage.clearSessionUploads();
        CustomNetworkHandlers.clearClientDownloadStaging(event.getConnection());
    }

    private static void registerClientExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(new LuggageRackVisual(), NeoForgeCustomRegistries.FREE_PLACE_LUGGAGE_RACK_ITEM.get());
        event.registerItem(FreePaintItemClientExtensions.panelExtensions(),
                NeoForgeCustomRegistries.FREE_PAINT_PANEL_ITEM.get());
        event.registerItem(FreePaintItemClientExtensions.roofExtensions(),
                NeoForgeCustomRegistries.FREE_PAINT_ROOF_ITEM.get());
        event.registerItem(FreePaintItemClientExtensions.omniExtensions(),
                NeoForgeCustomRegistries.FREE_PAINT_OMNI_ITEM.get());
    }

    private static void registerReloadListeners(RegisterClientReloadListenersEvent event) {
        // F3+T invalidates ONLY resource-pack default textures & bumps generation; presets and server hashes persist.
        event.registerReloadListener((ResourceManagerReloadListener) manager -> CustomClientAssetCache.onResourceReload());
    }
}
