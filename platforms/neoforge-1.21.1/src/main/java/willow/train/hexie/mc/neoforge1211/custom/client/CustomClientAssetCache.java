package willow.train.hexie.mc.neoforge1211.custom.client;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.AssetAvailability;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.asset.CustomClientAssetManager;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintModelCache;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.custom.workbench.ModelWorkbenchSessionManager;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.mc.neoforge1211.render.WindowModelParts;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.RenderPose;

/**
 * Thin NeoForge 1.21.1 client shell over pure {@code :core} {@link CustomClientAssetManager} and
 * {@link ModelWorkbenchSessionManager}.
 *
 * <p>Lifecycle invariants:
 * <ul>
 *   <li>Persistent SHA-256 disk caches ({@code hexie_cache/paints/}, {@code hexie_workbench_cache/},
 *       {@code hexie_cache/stickers/}) are strictly append-only and never evicted on manifest delta,
 *       resource reload, or disconnect.</li>
 *   <li>{@link #onResourceReload()} ({@code F3+T}) invalidates only the resource-pack-derived default
 *       25G front texture and bumps {@link #generation()}, preserving saved presets and server hashes.</li>
 *   <li>{@link #onServerDisconnect()} clears only temporary per-session manifest, preset, request,
 *       download, and workbench editor/door runtime state on logout.</li>
 * </ul>
 */
public final class CustomClientAssetCache {
    public record DecodedRgba(int width, int height, byte[] rgbaTopDown, long revision) {
        public static DecodedRgba from(CustomClientAssetManager.RgbaImage img) {
            return img == null ? null : new DecodedRgba(img.width(), img.height(), img.rgba(), img.revision());
        }
    }

    private static final ResourceLocation DEFAULT_25G_FRONT_RES =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/block/carriage25g_panel_bottom.png");

    private static final CustomClientAssetManager MANAGER = new CustomClientAssetManager();
    private static final ModelWorkbenchSessionManager WORKBENCH_SESSION = new ModelWorkbenchSessionManager(MANAGER);

    private static final Object CONFIG_LOCK = new Object();
    private static final Object PACK_TEX_LOCK = new Object();

    private static volatile Path overrideCacheDir;
    private static volatile boolean cacheDirConfigured;
    private static volatile boolean packDefault25GAttempted;
    private static final java.util.concurrent.ConcurrentHashMap<String, DynamicTextureSpec> CACHED_TEXTURE_SPECS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile Map<String, DynamicTextureSpec> cachedBuiltinDefaultSpecs;

    // Never pollute CACHED_TEXTURE_SPECS with substitutes. Conflicting fallbacks for a shared
    // hash keep their normal per-face materials until the actual image is available.
    private record PaintBase(String texture, int rgb) {}
    private record PendingPaint(PaintBase base, DynamicTextureSpec pixels) {}
    // Limit even permanently missing hashes. Excess requests keep the original material.
    private static final int MAX_PENDING_PAINT = 256;
    private static final Map<String, PendingPaint> PENDING_PAINT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong PREVIEW_REV =
            new java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE + 1);

    static {
        WORKBENCH_SESSION.setAssetRequestHandler(hash -> {
            if (canSendToServer() && hash != null && !hash.isEmpty()) {
                MANAGER.requestMissingAsset(hash.toLowerCase(Locale.ROOT));
            }
        });
        installRecoveryReceivers();
    }

    public static void installRecoveryReceivers() {
        CustomNetworkHandlers.setClientTransferHooks(CustomClientAssetCache::playConnection, MANAGER::onDownloadProgress,
                MANAGER::onDownloadInterrupted, (kind, hash) -> {
                    if (kind == AssetKind.PAINT_PNG) MANAGER.markServerKnowsHash(hash);
                    if (kind == AssetKind.STICKER_PNG) StickerClientController.onDecalStored(hash);
                }, () -> {
                    var player = Minecraft.getInstance().player;
                    if (player != null) player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                            CustomNetworkHandlers.MSG_TRANSFER_BUSY), true);
                });
        CustomNetworkHandlers.setClientRecoveryReceivers(
                CustomClientAssetCache::onPaintMissing,
                CustomClientAssetCache::onStickerImageMissing,
                (hash, png) -> manager().enqueueStickerImage(hash, png),
                CustomClientAssetCache::getVerifiedPaintBlob);
    }

    private CustomClientAssetCache() {}

    public static CustomClientAssetManager manager() {
        ensureConfigured();
        return MANAGER;
    }

    public static ModelWorkbenchSessionManager workbenchSession() {
        ensureConfigured();
        return WORKBENCH_SESSION;
    }

    public static void setCacheDirOverride(Path dir) {
        synchronized (CONFIG_LOCK) {
            overrideCacheDir = dir;
            if (dir != null) {
                MANAGER.configureCacheDir(dir);
                cacheDirConfigured = true;
            } else {
                cacheDirConfigured = false;
            }
        }
    }

    private static void ensureConfigured() {
        if (cacheDirConfigured) return;
        synchronized (CONFIG_LOCK) {
            if (cacheDirConfigured) return;
            Path override = overrideCacheDir;
            if (override != null) {
                MANAGER.configureCacheDir(override);
                cacheDirConfigured = true;
                return;
            }
            Minecraft mc = safeMinecraft();
            if (mc != null && mc.gameDirectory != null) {
                MANAGER.configureGameDir(mc.gameDirectory.toPath());
                cacheDirConfigured = true;
            }
        }
    }

    public static long generation() {
        return MANAGER.generation();
    }

    public static long presetRevision() {
        return MANAGER.presetRevision();
    }

    public static long serverManifestVersion() {
        return MANAGER.serverManifestVersion();
    }

    public static PanelConfig activeBrushPanelConfig() {
        return MANAGER.activeStampConfig();
    }

    public static void setActiveBrushPanelConfig(PanelConfig cfg) {
        MANAGER.setActiveStampConfig(cfg);
    }

    public static RoofConfig activeBrushRoofConfig() {
        return MANAGER.activeRoofStampConfig();
    }

    public static void setActiveBrushRoofConfig(RoofConfig cfg) {
        MANAGER.setActiveRoofStampConfig(cfg);
    }

    public static OmniConfig activeBrushOmniConfig() {
        return MANAGER.activeOmniStampConfig();
    }

    public static void setActiveBrushOmniConfig(OmniConfig cfg) {
        MANAGER.setActiveOmniStampConfig(cfg);
    }

    public static void putLocalBlob(String hash, byte[] bytes) {
        ensureConfigured();
        MANAGER.putBlob(hash, bytes, true);
    }

    public static boolean putLocalBlob(AssetKind kind, String hash, byte[] bytes) {
        ensureConfigured();
        return MANAGER.putBlob(kind, hash, bytes, true);
    }

    public static byte[] acceptDownloadChunk(String hash, int idx, int total, byte[] chunk) {
        ensureConfigured();
        return MANAGER.acceptDownloadChunk(hash, idx, total, chunk);
    }

    public static byte[] acceptDownloadChunk(AssetKind kind, String hash, int idx, int total, byte[] chunk) {
        ensureConfigured();
        return MANAGER.acceptDownloadChunk(kind, hash, idx, total, chunk, true);
    }

    public static boolean hasCachedBlob(String hash) {
        ensureConfigured();
        return MANAGER.hasCachedBlob(hash);
    }

    public static Set<String> indexedPaintHashesSnapshot() {
        ensureConfigured();
        return MANAGER.indexedPaintHashesSnapshot();
    }

    public static byte[] getCachedBlob(String hash) {
        ensureConfigured();
        return MANAGER.rawBlob(hash);
    }

    public static byte[] getVerifiedPaintBlob(String hash) {
        ensureConfigured();
        return MANAGER.getVerifiedPaintBlob(hash);
    }

    public static byte[] getRawBlob(String hash) {
        ensureConfigured();
        byte[] hit = MANAGER.rawBlob(hash);
        if (hit != null) return hit;
        requestAssetOnMiss(hash);
        return null;
    }

    public static byte[] getOrRequestPaintBlob(String hash) {
        ensureConfigured();
        return MANAGER.rawBlobOrRequest(hash);
    }

    public static void requestMissingPaintHashes(Collection<String> hashes) {
        ensureConfigured();
        MANAGER.requestMissingAll(hashes);
    }

    public static void requestMissingStickerHash(String hash) {
        ensureConfigured();
        MANAGER.requestMissingSticker(hash);
    }

    public static boolean serverKnowsHash(String hash) {
        return MANAGER.serverKnowsHash(hash);
    }

    public static void markServerKnowsHash(String hash) {
        MANAGER.markServerKnowsHash(hash);
    }

    public static Set<String> serverKnownHashes() {
        return MANAGER.serverKnownHashes();
    }

    public static Map<String, byte[]> collectMissingBlobsForUpload(Collection<String> hashes) {
        ensureConfigured();
        return MANAGER.collectVerifiedPaintBlobs(hashes);
    }

    public static Map<String, byte[]> collectVerifiedPaintBlobs(Collection<String> hashes) {
        ensureConfigured();
        return MANAGER.collectVerifiedPaintBlobs(hashes);
    }

    public static void uploadMissingPaintBlobs(Collection<String> hashes) {
        ensureConfigured();
        Map<String, byte[]> blobs = MANAGER.collectVerifiedPaintBlobs(hashes);
        for (var e : blobs.entrySet()) {
            CustomNetworkHandlers.sendAssetUpload(AssetKind.PAINT_PNG, e.getKey(), e.getValue());
        }
    }

    public static List<PaintPresetEntry> savedPresets() {
        return MANAGER.savedPresets();
    }

    public static List<PaintPresetEntry> savedPanelPresets() {
        return MANAGER.savedPanelPresets();
    }

    public static List<PaintPresetEntry> savedRoofPresets() {
        return MANAGER.savedRoofPresets();
    }

    public static List<PaintPresetEntry> savedOmniPresets() {
        return MANAGER.savedOmniPresets();
    }

    public static List<ItemStack> buildSyncedPresetStacks() {
        List<PaintPresetEntry> presets = MANAGER.savedPresets();
        if (presets.isEmpty()) return List.of();
        List<ItemStack> out = new ArrayList<>(presets.size());
        for (PaintPresetEntry entry : presets) {
            if (entry.isOmni() && entry.omniConfig() != null) {
                out.add(FreePaintOmniBlockItem.withConfig(
                        NeoForgeCustomRegistries.FREE_PAINT_OMNI_ITEM.get(),
                        entry.omniConfig().withPreset(entry.id(), entry.name())));
            } else if (entry.isRoof() && entry.roofConfig() != null) {
                out.add(FreePaintRoofBlockItem.withConfig(
                        NeoForgeCustomRegistries.FREE_PAINT_ROOF_ITEM.get(),
                        entry.roofConfig().withPreset(entry.id(), entry.name())));
            } else {
                out.add(FreePaintPanelBlockItem.withConfig(
                        NeoForgeCustomRegistries.FREE_PAINT_PANEL_ITEM.get(),
                        entry.panelConfig().withPreset(entry.id(), entry.name())));
            }
        }
        return out;
    }

    public static void addPresetChangeListener(Runnable listener) {
        MANAGER.addPresetChangeListener(listener);
    }

    public static void removePresetChangeListener(Runnable listener) {
        MANAGER.removePresetChangeListener(listener);
    }

    public static void onPaintManifestSync(long version, Set<String> serverHashes, List<PaintPresetEntry> presets) {
        if (!acceptPaintPacket()) return;
        ensureConfigured();
        MANAGER.applyManifest(version, serverHashes, presets);
    }

    public static void onPaintManifestDelta(long version, List<String> addedHashes, List<String> removedHashes,
                                            List<PaintPresetEntry> upsertedPresets, List<String> removedPresetIds) {
        if (!acceptPaintPacket()) return;
        ensureConfigured();
        MANAGER.applyManifestDelta(version, addedHashes, removedHashes, upsertedPresets, removedPresetIds);
    }

    public static void onPaintBatchReceived(Map<String, byte[]> blobs) {
        if (!acceptPaintPacket()) return;
        ensureConfigured();
        MANAGER.enqueuePaintBatch(blobs);
    }

    public static void onAssetDownload(String hash, byte[] bytes) {
        if (!acceptPaintPacket()) return;
        ensureConfigured();
        MANAGER.enqueueDownload(hash, bytes);
    }

    public static void onPaintMissing(List<String> missingHashes, boolean requestRecovery) {
        if (!acceptPaintPacket()) return;
        ensureConfigured();
        if (requestRecovery) MANAGER.enqueuePaintRecovery(missingHashes);
        else MANAGER.onServerReportedMissingPaint(missingHashes, false);
    }

    public static void onStickerImageReceived(String hash, byte[] pngBytes) {
        ensureConfigured();
        MANAGER.onStickerImageReceived(hash, pngBytes);
    }

    public static void onStickerImageMissing(String hash) {
        ensureConfigured();
        MANAGER.pauseMissingSticker(hash);
        CustomNetworkHandlers.queueStickerRecovery(hash, MANAGER::getVerifiedStickerBlob);
    }

    /** Drains image demand and generic asset retries on the active play connection. */
    public static void tickPaintBatchQueue() {
        Connection connection = playConnection();
        var action = MANAGER.tickPaintLogin(connection);
        CustomNetworkHandlers.tickClientTransfers();
        if (connection == null) return;
        ensureConfigured();
        if (action == CustomClientAssetManager.LoginAction.REQUEST_MANIFEST) {
            CustomNetworkHandlers.requestPaintManifest();
        } else if (action == CustomClientAssetManager.LoginAction.READY) {
            MANAGER.pollPaintRecovery().forEach(CustomNetworkHandlers::sendPaintRestore);
            MANAGER.pollPaintSync(true, PaintLimits.MAX_BATCH_REQUEST).ifPresent(request -> {
                if (request.ackVersion() >= 0) {
                    CustomNetworkHandlers.sendPaintSyncAck(request.ackVersion(), request.hashes());
                } else {
                    CustomNetworkHandlers.sendPaintBatchRequest(request.hashes());
                }
            });
        }
        List<String> stickerBatch = MANAGER.drainPendingStickerRequests(1);
        for (String hash : stickerBatch) {
            CustomNetworkHandlers.sendStickerImageRequest(hash);
        }
        List<String> assetBatch = MANAGER.drainPendingAssetRequests(4);
        for (String hash : assetBatch) {
            CustomNetworkHandlers.sendAssetRequest(hash);
        }
    }

    /**
     * Returns decoded image data immediately on a warm hit. Cold reads and decoding run off-thread.
     */
    public static DecodedRgba rgbaForHash(String hash) {
        ensureConfigured();
        CustomClientAssetManager.RgbaImage img =
                MANAGER.rgbaForHashNonBlocking(hash, CustomClientAssetCache::requestAssetOnMiss);
        return img != null ? DecodedRgba.from(img) : null;
    }

    /**
     * Returns decoded mesh data immediately on a warm hit. Cold reads and decoding run off-thread.
     */
    public static WorkbenchMeshData meshForHash(String hash) {
        ensureConfigured();
        return MANAGER.meshForHashNonBlocking(hash, CustomClientAssetCache::requestAssetOnMiss);
    }

    public static DecodedRgba default25GFrontRgba() {
        if (!packDefault25GAttempted) {
            synchronized (PACK_TEX_LOCK) {
                if (!packDefault25GAttempted) {
                    Minecraft mc = safeMinecraft();
                    if (mc != null && mc.getResourceManager() != null) {
                        packDefault25GAttempted = true;
                        CustomClientAssetManager.RgbaImage fromRes = tryLoadResourceRgba(mc, DEFAULT_25G_FRONT_RES);
                        if (fromRes != null) {
                            MANAGER.setDefault25GFront(fromRes);
                        }
                    }
                }
            }
        }
        return DecodedRgba.from(MANAGER.default25GFront());
    }

    public static DecodedRgba default25GBackRgba() {
        return DecodedRgba.from(MANAGER.default25GBack());
    }

    public static DecodedRgba defaultRoofSlotRgba(RoofPaintSlot slot) {
        return DecodedRgba.from(MANAGER.defaultRoofSlot(slot));
    }

    public static DecodedRgba defaultOmniFaceRgba(PaintFace face) {
        return DecodedRgba.from(MANAGER.defaultOmniFace(face));
    }

    public static DynamicTextureSpec paintTexture(String hash) {
        return textureForHash("paint:" + hash, hash);
    }

    // A finished texture outlives the decoder LRU. Only exact, immutable content IDs
    // can bypass the source revision check. Smooth alpha variants are different pixels.
    public static DynamicTextureSpec textureForHash(String textureId, String hash) {
        if (textureId == null || hash == null || hash.isEmpty()) return null;
        boolean translucent = textureId.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX);
        boolean smooth = translucent || textureId.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX);
        String prefix = smooth ? (translucent ? CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX
                                             : CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX)
                : textureId.startsWith("decal:") ? "decal:" : "paint:";
        if (!textureId.startsWith(prefix) || textureId.length() != prefix.length() + hash.length()
                || !textureId.endsWith(hash)) return null;
        DynamicTextureSpec cached = CACHED_TEXTURE_SPECS.get(textureId);
        if (cached != null && AssetHash.isValidHex(hash)) return cached;
        DecodedRgba rgba = switch (prefix) {
            case "paint:" -> DecodedRgba.from(manager().paintForRender(hash));
            case "decal:" -> DecodedRgba.from(manager().stickerForRender(hash));
            default -> rgbaForHash(hash);
        };
        if (rgba == null) return null;
        return smooth ? toWorkbenchSmoothTextureSpec(textureId, hash, rgba, translucent)
                : toTextureSpec(textureId, rgba);
    }

    public static CustomClientAssetManager.AssetChanges changesSince(long previous) {
        return MANAGER.changesSince(previous);
    }

    private static PaintBase paintBase(PaintModelCache.Key key, String hash) {
        PaintBase match = null;
        if (key.roof() != null) {
            for (var slot : RoofPaintSlot.values()) {
                if (!hash.equals(key.roof().hash(slot))) continue;
                if (match != null) return null;
                match = new PaintBase(CustomSceneEmitter.defaultRoofSlotTexId(slot), 0);
            }
        } else {
            for (var face : PaintFace.values()) {
                var panel = key.panel();
                if (!hash.equals(panel != null ? panel.effectiveHash(face) : key.omni().effectiveHash(face))) continue;
                PaintBase base = panel == null ? new PaintBase(CustomSceneEmitter.defaultOmniFaceTexId(face), 0)
                        : switch (face) {
                            case FRONT -> new PaintBase(CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, 0);
                            case BACK -> new PaintBase(CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID, 0);
                            default -> new PaintBase(null, panel.edgeColorRgb());
                        };
                if (match != null && !match.equals(base)) return null;
                match = base;
            }
        }
        return match;
    }

    private static PendingPaint preview(String hash, PaintBase base) {
        String id = "paint:" + hash;
        long rev = PREVIEW_REV.getAndIncrement();
        if (base.texture() == null) {
            int rgb = base.rgb();
            byte[] color = {(byte)(rgb >> 16), (byte)(rgb >> 8), (byte)rgb, -1};
            return new PendingPaint(base, DynamicTextureSpec.tightTopDown(id, rev, 1, 1, color));
        }
        var d = cachedBuiltinDefaultTextureSpecs().get(base.texture());
        if (d == null || d.width() > 64 || d.height() > 64) return null;
        return new PendingPaint(base, DynamicTextureSpec.tightTopDown(id, rev, d.width(), d.height(), d.rgbaPixelsCopy()));
    }

    public static AssetAvailability renderAssets(Runnable onMissing) {
        return renderAssets(hash -> onMissing.run(), CustomClientAssetCache::generation);
    }

    public static AssetAvailability renderAssets(java.util.function.Consumer<String> onMissing,
                                                  java.util.function.LongSupplier revision) {
        return renderAssets(onMissing, revision, false);
    }

    private static AssetAvailability renderAssets(java.util.function.Consumer<String> onMissing,
                                                  java.util.function.LongSupplier revision, boolean train) {
        return new AssetAvailability() {
            @Override public willow.train.hexie.custom.freeplace.LuggageRackDisplay rackItem(String cargo) {
                return RackCargoAssets.display(cargo);
            }
            @Override public long itemModelGeneration() { return RackCargoAssets.generation(); }

            @Override public AssetAvailability trackMissing(java.util.function.Consumer<String> missing,
                                                            java.util.function.LongSupplier version) {
                return renderAssets(missing, version, true);
            }
            @Override public boolean hasTexture(String hash) {
                if (textureForHash("paint:" + hash, hash) != null) return true;
                onMissing.accept(hash);
                return false;
            }

            @Override public boolean bindPaintFallback(PaintModelCache.Key key, String hash) {
                if (!train || !AssetHash.isValidHex(hash)) return false;
                if (bindPreview(key, hash)) return true;
                MANAGER.prioritizePaintForRender(hash);
                return false;
            }

            private boolean bindPreview(PaintModelCache.Key key, String hash) {
                PaintBase base = paintBase(key, hash);
                if (base == null) return false;
                PendingPaint known = PENDING_PAINT.get(hash);
                if (known != null) return known.base().equals(base);
                if (PENDING_PAINT.size() >= MAX_PENDING_PAINT) return false;
                PendingPaint p = PENDING_PAINT.computeIfAbsent(hash, h -> preview(h, base));
                return p != null && p.base().equals(base);
            }

            @Override public boolean streamWorkbenchMeshes() { return train; }

            @Override public boolean hasWorkbenchTexture(String hash) {
                // The hash already identifies the final material. The queued image may still be a placeholder.
                if (train && AssetHash.isValidHex(hash)) return true;
                return textureSpec(CustomSceneEmitter.workbenchSmoothTextureId(hash, false), hash) != null
                        && textureSpec(CustomSceneEmitter.workbenchSmoothTextureId(hash, true), hash) != null;
            }

            @Override public RenderPose windowPose(Cell cell, BlockStateData state, String key) {
                return WindowModelParts.pose(cell, state, key);
            }

            @Override public boolean hasDecalTexture(String hash) {
                return textureSpec("decal:" + hash, hash) != null;
            }

            @Override public DynamicTextureSpec textureSpec(String id, String hash) {
                DynamicTextureSpec spec = textureForHash(id, hash);
                if (spec != null && id.startsWith("paint:") && id.length() == 70) PENDING_PAINT.remove(hash);
                if (spec == null) {
                    onMissing.accept(hash);
                    if (train && id != null && id.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX)
                            && AssetHash.isValidHex(hash) && id.endsWith(hash)) {
                        var retained = retainedPaintTextures();
                        var previous = retained == null ? null : retained.get(id);
                        if (previous != null) return previous;
                        // White preserves vertex tint. Keep it out of the verified content cache.
                        byte alpha = id.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX)
                                ? (byte) 96 : (byte) 255;
                        return DynamicTextureSpec.tightTopDown(id, Long.MIN_VALUE, 1, 1,
                                new byte[] { -1, -1, -1, alpha });
                    }
                    if (train && id != null && id.startsWith("paint:") && hash != null
                            && id.length() == 70 && id.endsWith(hash)) {
                        var p = PENDING_PAINT.get(hash);
                        if (p != null) return p.pixels();
                    }
                    if (id != null && id.startsWith("decal:") && hash != null && !hash.isEmpty()) {
                        requestMissingStickerHash(hash);
                        // A decal's footprint is known before its PNG arrives. Project it once with
                        // the windows. Only the pixels change when this train's request completes.
                        if (train && id.length() == 70 && id.endsWith(hash) && AssetHash.isValidHex(hash)) {
                            var retained = retainedPaintTextures();
                            var previous = retained == null ? null : retained.get(id);
                            if (previous != null) return previous;
                            // Bypass the decoded image cache. Never treat this as a verified asset.
                            return DynamicTextureSpec.tightTopDown(id, Long.MIN_VALUE, 1, 1, new byte[4]);
                        }
                    }
                }
                return spec;
            }

            @Override public WorkbenchMeshData meshForHash(String hash) {
                WorkbenchMeshData mesh = CustomClientAssetCache.meshForHash(hash);
                if (mesh == null || mesh.isEmpty()) onMissing.accept(hash);
                return mesh;
            }

            @Override public long assetGeneration() { return revision.getAsLong(); }

            @Override public Map<String, DynamicTextureSpec> retainedPaintTextures() {
                var rc = willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit.renderConsumer();
                return rc == null ? null : rc.retainedPaintTextures();
            }

            @Override public Map<String, DynamicTextureSpec> builtinDefaultTextures() {
                return cachedBuiltinDefaultTextureSpecs();
            }

            @Override public boolean hasCompiledGeometry(String geometryId, long revision) {
                var rc = willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit.renderConsumer();
                return rc != null && rc.compiler().tryRestoreProceduralFromCache(geometryId, revision);
            }
        };
    }

    public static DynamicTextureSpec toTextureSpec(String textureId, DecodedRgba img) {
        if (textureId == null || img == null) return null;
        DynamicTextureSpec cached = CACHED_TEXTURE_SPECS.get(textureId);
        if (cached != null && cached.revision() == img.revision()
                && cached.width() == img.width() && cached.height() == img.height()) {
            return cached;
        }
        DynamicTextureSpec built = DynamicTextureSpec.tightTopDown(
                textureId, img.revision(), img.width(), img.height(), img.rgbaTopDown());
        CACHED_TEXTURE_SPECS.put(textureId, built);
        return built;
    }

    public static DynamicTextureSpec toWorkbenchSmoothTextureSpec(
            String textureId, String hash, DecodedRgba img, boolean translucent) {
        if (textureId == null || hash == null || img == null) return null;
        DynamicTextureSpec cached = CACHED_TEXTURE_SPECS.get(textureId);
        if (cached != null && cached.revision() == img.revision()
                && cached.width() == img.width() && cached.height() == img.height()) {
            return cached;
        }
        // Cache the original alpha first. Most workbench PNGs already have binary alpha.
        String originalId = CustomSceneEmitter.workbenchSmoothTextureId(hash, true);
        DynamicTextureSpec original = CACHED_TEXTURE_SPECS.get(originalId);
        if (original == null || original.revision() != img.revision()
                || original.width() != img.width() || original.height() != img.height()) {
            original = CustomSceneEmitter.buildWorkbenchSmoothTextureSpec(
                    hash, img.revision(), img.width(), img.height(), img.rgbaTopDown(), true);
            CACHED_TEXTURE_SPECS.put(originalId, original);
        }
        if (translucent) return original;
        int threshold = CustomSceneEmitter.workbenchCutoutThreshold(img.rgbaTopDown(), img.width(), img.height());
        DynamicTextureSpec cutout = original.cutoutAs(textureId, threshold);
        CACHED_TEXTURE_SPECS.put(textureId, cutout);
        return cutout;
    }

    public static Map<String, DynamicTextureSpec> cachedBuiltinDefaultTextureSpecs() {
        Map<String, DynamicTextureSpec> existing = cachedBuiltinDefaultSpecs;
        if (existing != null && packDefault25GAttempted) {
            return existing;
        }
        Map<String, DynamicTextureSpec> map = new java.util.LinkedHashMap<>(20);
        map.put(CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID,
                toTextureSpec(CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, default25GFrontRgba()));
        map.put(CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID,
                toTextureSpec(CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID, default25GBackRgba()));
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            String texId = CustomSceneEmitter.defaultRoofSlotTexId(slot);
            map.put(texId, toTextureSpec(texId, defaultRoofSlotRgba(slot)));
        }
        for (PaintFace pf : PaintFace.values()) {
            String texId = CustomSceneEmitter.defaultOmniFaceTexId(pf);
            map.put(texId, toTextureSpec(texId, defaultOmniFaceRgba(pf)));
        }
        for (var desk : willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog.deskStyles()) {
            if (desk.customModel() || desk.paintTextureId().isEmpty() || desk.resourceTexturePath().isEmpty()) continue;
            DynamicTextureSpec spec = loadResourceTextureSpec(desk.paintTextureId(), desk.resourceTexturePath());
            if (spec != null) map.put(desk.paintTextureId(), spec);
        }
        Map<String, DynamicTextureSpec> immutable = java.util.Collections.unmodifiableMap(map);
        cachedBuiltinDefaultSpecs = immutable;
        return immutable;
    }

    private static DynamicTextureSpec loadResourceTextureSpec(String textureId, String resourcePath) {
        DynamicTextureSpec cached = CACHED_TEXTURE_SPECS.get(textureId);
        if (cached != null) return cached;
        Minecraft mc = safeMinecraft();
        if (mc == null || mc.getResourceManager() == null) return null;
        ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, resourcePath);
        try {
            var resOpt = mc.getResourceManager().getResource(rl);
            if (resOpt.isEmpty()) return null;
            try (InputStream in = resOpt.get().open()) {
                BufferedImage img = ImageIO.read(in);
                if (img == null) return null;
                int w = img.getWidth(), h = img.getHeight();
                byte[] rgba = new byte[w * h * 4];
                int idx = 0;
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int argb = img.getRGB(x, y);
                        rgba[idx++] = (byte) ((argb >>> 16) & 0xFF);
                        rgba[idx++] = (byte) ((argb >>> 8) & 0xFF);
                        rgba[idx++] = (byte) (argb & 0xFF);
                        rgba[idx++] = (byte) ((argb >>> 24) & 0xFF);
                    }
                }
                DynamicTextureSpec built = DynamicTextureSpec.tightTopDown(textureId, 1L, w, h, rgba);
                CACHED_TEXTURE_SPECS.put(textureId, built);
                return built;
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    public static DynamicTextureSpec toTextureSpec(String textureId, CustomClientAssetManager.RgbaImage img) {
        if (textureId == null || img == null) return null;
        DynamicTextureSpec cached = CACHED_TEXTURE_SPECS.get(textureId);
        if (cached != null && cached.revision() == img.revision()
                && cached.width() == img.width() && cached.height() == img.height()) {
            return cached;
        }
        DynamicTextureSpec built = img.toTextureSpec(textureId);
        CACHED_TEXTURE_SPECS.put(textureId, built);
        return built;
    }

    /**
     * Resource-pack reload hook ({@code F3+T}): invalidates ONLY the pack-derived default 25G front
     * texture and bumps {@link #generation()}, preserving saved presets, server hashes, and all caches.
     */
    public static void onResourceReload() {
        synchronized (PACK_TEX_LOCK) {
            packDefault25GAttempted = false;
            PENDING_PAINT.clear();
            cachedBuiltinDefaultSpecs = null;
            CACHED_TEXTURE_SPECS.remove(CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID);
        }
        WORKBENCH_SESSION.onResourceReload();
    }

    /**
     * Server disconnect hook: clears ONLY temporary per-session state (manifest, presets, fetch queues,
     * download staging, workbench editor/door runtimes); persistent SHA-256 disk caches stay intact.
     */
    public static void onServerDisconnect(Connection connection) {
        if (connection == null || MANAGER.isCurrentConnection(connection) || MANAGER.isCurrentConnection(null)) {
            onServerDisconnect();
        }
    }

    public static void onServerDisconnect() {
        PENDING_PAINT.clear();
        WORKBENCH_SESSION.onServerDisconnect();
    }

    /** Compatibility alias delegating to {@link #onServerDisconnect()} (never invoke on F3+T reload). */
    public static void clearTemporarySession() {
        onServerDisconnect();
    }

    /** Full in-memory reset (primarily for tests); persistent SHA-256 disk caches remain intact. */
    public static void clearAll() {
        synchronized (PACK_TEX_LOCK) {
            packDefault25GAttempted = false;
            PENDING_PAINT.clear();
            cachedBuiltinDefaultSpecs = null;
            CACHED_TEXTURE_SPECS.clear();
        }
        WORKBENCH_SESSION.onServerDisconnect();
        MANAGER.clearMemoryCachesForTest();
    }

    private static void requestAssetOnMiss(String hash) {
        if (!canSendToServer() || hash == null) return;
        String key = hash.trim().toLowerCase(Locale.ROOT);
        if (MANAGER.serverKnowsHash(key)) {
            MANAGER.requestMissing(key);
        } else if (StickerClientController.isKnownDecalHash(key)) {
            MANAGER.requestMissingSticker(key);
        } else {
            MANAGER.requestMissingAsset(key);
        }
    }

    private static boolean acceptPaintPacket() {
        Connection connection = playConnection();
        if (connection == null) return false;
        MANAGER.observeConnection(connection);
        return true;
    }

    private static Connection playConnection() {
        Minecraft mc = safeMinecraft();
        var listener = mc == null ? null : mc.getConnection();
        if (listener == null || mc.player == null || mc.level == null) return null;
        Connection connection = listener.getConnection();
        return connection.isConnected() && connection.getPacketListener() == listener ? connection : null;
    }

    private static boolean canSendToServer() {
        return playConnection() != null;
    }

    private static Minecraft safeMinecraft() {
        try {
            return Minecraft.getInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static CustomClientAssetManager.RgbaImage tryLoadResourceRgba(Minecraft mc, ResourceLocation loc) {
        try {
            var res = mc.getResourceManager().getResource(loc);
            if (res.isEmpty()) return null;
            try (InputStream in = res.get().open()) {
                BufferedImage img = ImageIO.read(in);
                if (img == null || img.getWidth() <= 0 || img.getHeight() <= 0) return null;
                int w = img.getWidth();
                int h = img.getHeight();
                int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
                long rev = Math.max(1L, MANAGER.generation() + 1L);
                return new CustomClientAssetManager.RgbaImage(w, h, CustomClientAssetManager.argbToRgba(argb), rev);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }
}
