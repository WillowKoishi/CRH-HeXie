package willow.train.hexie.mc.neoforge1211.custom.client;

import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.custom.CustomClientHooks;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.itrains.ITrainsConsistOp;
import willow.train.hexie.itrains.ITrainsSnapshot;
import willow.train.hexie.mc.neoforge1211.itrains.NeoForgeITrainsBridge;
import willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsScreen;

/**
 * Client-only wiring for Z9 Custom studios/editors, Z0 iTrains Aqua screen, asset cache, and Channel F stickers.
 *
 * <p>All 3D studio turntables, custom item icons, and world gizmos route exclusively through API-6 Channels B/D/E.</p>
 */
public final class CustomClientInit {
    private static boolean installed;

    private CustomClientInit() {}

    public static synchronized void install(IEventBus modBus) {
        if (installed) return;
        installed = true;

        CustomClientHooks.setPaintHooks(
                pos -> {
                    Minecraft mc = Minecraft.getInstance();
                    PanelConfig initial = (mc.level != null && mc.level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be)
                            ? be.config() : CustomClientAssetCache.activeBrushPanelConfig();
                    var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromBlock(pos);
                    mc.setScreen(new FreePaintStudioScreen(initial, anchor, cfg -> {
                        CustomClientAssetCache.setActiveBrushPanelConfig(cfg);
                        CustomClientAssetCache.uploadMissingPaintBlobs(cfg.allReferencedHashes());
                        CustomNetworkHandlers.sendPaintPanelApply(pos, cfg);
                    }));
                },
                pos -> {
                    Minecraft mc = Minecraft.getInstance();
                    RoofConfig initial = (mc.level != null && mc.level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be)
                            ? be.config() : CustomClientAssetCache.activeBrushRoofConfig();
                    boolean acOpen = mc.level != null
                            && mc.level.getBlockState(pos).hasProperty(FreePaintRoofBlock.OPEN)
                            && mc.level.getBlockState(pos).getValue(FreePaintRoofBlock.OPEN);
                    var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromBlock(pos);
                    mc.setScreen(new FreePaintRoofStudioScreen(initial, anchor, acOpen, cfg -> {
                        CustomClientAssetCache.setActiveBrushRoofConfig(cfg);
                        CustomClientAssetCache.uploadMissingPaintBlobs(cfg.allReferencedHashes());
                        CustomNetworkHandlers.sendPaintRoofApply(pos, cfg);
                    }));
                },
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromHit();
                    mc.setScreen(new FreePaintStudioScreen(
                            CustomClientAssetCache.activeBrushPanelConfig(), anchor,
                            CustomClientAssetCache::setActiveBrushPanelConfig));
                },
                (level, pos, isRoof, sample) -> {
                    var player = Minecraft.getInstance().player;
                    if (isRoof) {
                        RoofConfig active = CustomClientAssetCache.activeBrushRoofConfig();
                        boolean hasActive = active != null && (active.hasAnyTexture()
                                || active.wallHeight() != RoofConfig.DEFAULT_WALL_HEIGHT
                                || active.verticalOffset() != 0);
                        if (!sample && hasActive) {
                            CustomClientAssetCache.uploadMissingPaintBlobs(active.allReferencedHashes());
                            CustomNetworkHandlers.sendPaintRoofApply(pos, active);
                            if (player != null) {
                                player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                            }
                        } else if (level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be) {
                            CustomClientAssetCache.setActiveBrushRoofConfig(be.config());
                            if (player != null) {
                                player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                            }
                        }
                    } else {
                        PanelConfig active = CustomClientAssetCache.activeBrushPanelConfig();
                        boolean hasActive = active != null && active.hasAnyTexture();
                        if (!sample && hasActive) {
                            CustomClientAssetCache.uploadMissingPaintBlobs(active.allReferencedHashes());
                            CustomNetworkHandlers.sendPaintPanelApply(pos, active);
                            if (player != null) {
                                player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                            }
                        } else if (level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be) {
                            CustomClientAssetCache.setActiveBrushPanelConfig(be.config());
                            if (player != null) {
                                player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                            }
                        }
                    }
                });

        CustomClientHooks.setPaintExtraHooks(
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.setScreen(new FreePaintRoofStudioScreen(
                            CustomClientAssetCache.activeBrushRoofConfig(),
                            FreePaintEntranceAnimator.WorldAnchor.NONE, false,
                            CustomClientAssetCache::setActiveBrushRoofConfig));
                },
                (carriageId, cell, initial, isBrushShift) -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (isBrushShift) {
                        PanelConfig active = CustomClientAssetCache.activeBrushPanelConfig();
                        if (active != null && active.hasAnyTexture()) {
                            var blobs = CustomClientAssetCache.collectMissingBlobsForUpload(active.allReferencedHashes());
                            CustomNetworkHandlers.sendCarriagePaintPanelApply(carriageId, cell, active, blobs);
                            if (mc.player != null) {
                                mc.player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                            }
                        } else {
                            CustomClientAssetCache.setActiveBrushPanelConfig(initial);
                            if (mc.player != null) {
                                mc.player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                            }
                        }
                        return;
                    }
                    var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromHit();
                    mc.setScreen(new FreePaintStudioScreen(initial, anchor, cfg -> {
                        CustomClientAssetCache.setActiveBrushPanelConfig(cfg);
                        var blobs = CustomClientAssetCache.collectMissingBlobsForUpload(cfg.allReferencedHashes());
                        CustomNetworkHandlers.sendCarriagePaintPanelApply(carriageId, cell, cfg, blobs);
                    }));
                },
                (carriageId, cell, initial, acOpen, isBrushShift) -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (isBrushShift) {
                        RoofConfig active = CustomClientAssetCache.activeBrushRoofConfig();
                        if (active != null && (active.hasAnyTexture()
                                || active.wallHeight() != RoofConfig.DEFAULT_WALL_HEIGHT
                                || active.verticalOffset() != 0)) {
                            var blobs = CustomClientAssetCache.collectMissingBlobsForUpload(active.allReferencedHashes());
                            CustomNetworkHandlers.sendCarriagePaintRoofApply(carriageId, cell, active, blobs);
                            if (mc.player != null) {
                                mc.player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                            }
                        } else {
                            CustomClientAssetCache.setActiveBrushRoofConfig(initial);
                            if (mc.player != null) {
                                mc.player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                            }
                        }
                        return;
                    }
                    var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromHit();
                    mc.setScreen(new FreePaintRoofStudioScreen(initial, anchor, acOpen, cfg -> {
                        CustomClientAssetCache.setActiveBrushRoofConfig(cfg);
                        var blobs = CustomClientAssetCache.collectMissingBlobsForUpload(cfg.allReferencedHashes());
                        CustomNetworkHandlers.sendCarriagePaintRoofApply(carriageId, cell, cfg, blobs);
                    }));
                });

        CustomClientHooks.setPaintOmniHooks(
                pos -> {
                    Minecraft mc = Minecraft.getInstance();
                    OmniConfig initial = (mc.level != null && mc.level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be)
                            ? be.config() : CustomClientAssetCache.activeBrushOmniConfig();
                    var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromBlock(pos);
                    mc.setScreen(new FreePaintOmniStudioScreen(initial, anchor, cfg -> {
                        CustomClientAssetCache.setActiveBrushOmniConfig(cfg);
                        CustomClientAssetCache.uploadMissingPaintBlobs(cfg.allReferencedHashes());
                        CustomNetworkHandlers.sendPaintOmniApply(pos, cfg);
                    }));
                },
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.setScreen(new FreePaintOmniStudioScreen(
                            CustomClientAssetCache.activeBrushOmniConfig(),
                            FreePaintEntranceAnimator.WorldAnchor.NONE,
                            CustomClientAssetCache::setActiveBrushOmniConfig));
                },
                (level, pos, sample) -> {
                    var player = Minecraft.getInstance().player;
                    OmniConfig active = CustomClientAssetCache.activeBrushOmniConfig();
                    boolean hasActive = active != null && (active.hasAnyTexture()
                            || Float.compare(active.sizeX(), OmniConfig.DEFAULT_SIZE) != 0
                            || Float.compare(active.sizeY(), OmniConfig.DEFAULT_SIZE) != 0
                            || Float.compare(active.sizeZ(), OmniConfig.DEFAULT_SIZE) != 0
                            || Float.compare(active.offsetX(), 0.0f) != 0
                            || Float.compare(active.offsetY(), 0.0f) != 0
                            || Float.compare(active.offsetZ(), 0.0f) != 0
                            || active.noCollision());
                    if (!sample && hasActive) {
                        CustomClientAssetCache.uploadMissingPaintBlobs(active.allReferencedHashes());
                        CustomNetworkHandlers.sendPaintOmniApply(pos, active);
                        if (player != null) {
                            player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                        }
                    } else if (level.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be) {
                        CustomClientAssetCache.setActiveBrushOmniConfig(be.config());
                        if (player != null) {
                            player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                        }
                    }
                },
                (carriageId, cell, initial, isBrushShift) -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (isBrushShift) {
                        OmniConfig active = CustomClientAssetCache.activeBrushOmniConfig();
                        boolean hasActive = active != null && (active.hasAnyTexture()
                                || Float.compare(active.sizeX(), OmniConfig.DEFAULT_SIZE) != 0
                                || Float.compare(active.sizeY(), OmniConfig.DEFAULT_SIZE) != 0
                                || Float.compare(active.sizeZ(), OmniConfig.DEFAULT_SIZE) != 0);
                        if (hasActive) {
                            var blobs = CustomClientAssetCache.collectMissingBlobsForUpload(active.allReferencedHashes());
                            CustomNetworkHandlers.sendCarriagePaintOmniApply(carriageId, cell, active, blobs);
                            if (mc.player != null) {
                                mc.player.displayClientMessage(Component.translatable("message.hexie.free_paint.stamped"), true);
                            }
                        } else {
                            CustomClientAssetCache.setActiveBrushOmniConfig(initial);
                            if (mc.player != null) {
                                mc.player.displayClientMessage(Component.translatable("message.hexie.free_paint.sampled"), true);
                            }
                        }
                        return;
                    }
                    var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromHit();
                    mc.setScreen(new FreePaintOmniStudioScreen(initial, anchor, cfg -> {
                        CustomClientAssetCache.setActiveBrushOmniConfig(cfg);
                        var blobs = CustomClientAssetCache.collectMissingBlobsForUpload(cfg.allReferencedHashes());
                        CustomNetworkHandlers.sendCarriagePaintOmniApply(carriageId, cell, cfg, blobs);
                    }));
                });

        CustomClientHooks.setStickerEditorOpener((pos, face, mode) ->
                Minecraft.getInstance().setScreen(new StickerEditorScreen(pos, face, mode)));
        CustomClientHooks.setStickerBlockClickHandler(StickerClientController::handleRightClickBlock);

        StickerClientController.installInputHooks();

        CustomClientHooks.setStickerModeOpener(mode ->
                Minecraft.getInstance().setScreen(new StickerModeScreen(mode)));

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

        CustomClientHooks.setITrainsOpener(payload -> {
            if (payload == null || payload.length == 0) return;
            ITrainsSnapshot.SessionBundle bundle = NeoForgeITrainsBridge.readSessionBundleBuf(
                    new FriendlyByteBuf(Unpooled.wrappedBuffer(payload)));
            if (bundle.carriages().isEmpty()) return;
            Minecraft.getInstance().execute(() -> Minecraft.getInstance().setScreen(new ITrainsScreen(bundle)));
        });

        CustomClientHooks.setITrainsConsistResultHandler(payload -> {
            if (payload == null || payload.length == 0) return;
            ITrainsConsistOp.Result result = NeoForgeITrainsBridge.readConsistResultBuf(
                    new FriendlyByteBuf(Unpooled.wrappedBuffer(payload)));
            Minecraft.getInstance().execute(() -> {
                if (Minecraft.getInstance().screen instanceof ITrainsScreen screen) {
                    screen.onConsistResult(result);
                }
            });
        });

        CustomNetworkHandlers.setClientReceivers(
                CustomClientAssetCache::putLocalBlob,
                StickerClientController::onChunkSync,
                StickerClientController::hasStickerTouching);
        CustomNetworkHandlers.setClientPaintSyncReceivers(
                CustomClientAssetCache::onPaintManifestSync,
                CustomClientAssetCache::onPaintManifestDelta,
                CustomClientAssetCache::onPaintBatchReceived);

        modBus.addListener(CustomClientInit::registerReloadListeners);
        modBus.addListener(CustomClientInit::registerClientExtensions);
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            CustomClientAssetCache.tickPaintBatchQueue();
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.level != null && !mc.isPaused()) {
                CustomClientAssetCache.workbenchSession().tickAll20Hz();
            }
        });
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent event) -> {
            if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
                FreePaintEntranceAnimator.recordWorldCamera(
                        event.getModelViewMatrix(),
                        event.getProjectionMatrix(),
                        event.getCamera().getPosition());
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            // Reclaim ONLY temporary per-session state on disconnect; persistent SHA-256 disk caches stay intact.
            StickerClientController.clearAll();
            CustomClientAssetCache.onServerDisconnect(event.getConnection());
            CrhPanelStorage.clearSessionUploads();
            CustomNetworkHandlers.clearClientDownloadStaging();
        });
    }

    private static void registerClientExtensions(RegisterClientExtensionsEvent event) {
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
