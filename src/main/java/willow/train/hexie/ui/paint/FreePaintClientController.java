package willow.train.hexie.ui.paint;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.paint.FreePaintClientBridge;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintOmniBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintPresetEntry;
import willow.train.hexie.core.util.general.ItemData;

/**
 * Client-side controller implementing {@link FreePaintClientBridge}:
 * - Event-driven manifest comparison on login (compares once against disk cache index, zero per-tick scans).
 * - Batched lazy fetch queue for hashes referenced by visible blocks/contraptions or saved presets.
 * - Live saved presets catalog synchronized into Creative Mode inventory.
 */
public final class FreePaintClientController implements FreePaintClientBridge {
    private static final FreePaintClientController INSTANCE = new FreePaintClientController();
    private static final long REQUEST_COOLDOWN_MS = 3000L;

    private final PaintClientDiskCache diskCache = new PaintClientDiskCache();
    private final Set<String> serverKnownHashes = ConcurrentHashMap.newKeySet();
    private final Map<String, PaintPresetEntry> savedPresets = new LinkedHashMap<>();
    private final Map<String, Long> pendingRequests = new ConcurrentHashMap<>();
    private final Set<String> queuedBatchHashes = ConcurrentHashMap.newKeySet();
    private final List<Runnable> presetListeners = new CopyOnWriteArrayList<>();
    private final AtomicLong textureCacheRevision = new AtomicLong(1L);

    private volatile FreePaintConfig activeStampConfig = FreePaintConfig.DEFAULT;
    private volatile FreePaintRoofConfig activeRoofStampConfig = FreePaintRoofConfig.DEFAULT;
    private volatile FreePaintOmniConfig activeOmniStampConfig = FreePaintOmniConfig.DEFAULT;
    private volatile long serverManifestVersion = 0L;

    private FreePaintClientController() {}

    public static void install() {
        HexieBridges.Client.registerFreePaintClient(INSTANCE);
        NeoForge.EVENT_BUS.register(INSTANCE);
    }

    public static FreePaintClientController get() {
        return INSTANCE;
    }

    @SubscribeEvent
    public void onClientTick(ClientTickEvent.Post event) {
        if (queuedBatchHashes.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.getConnection() == null) {
            queuedBatchHashes.clear();
            return;
        }
        long now = System.currentTimeMillis();
        List<String> batch = new ArrayList<>(PaintLimits.MAX_BATCH_REQUEST);
        var it = queuedBatchHashes.iterator();
        while (it.hasNext() && batch.size() < PaintLimits.MAX_BATCH_REQUEST) {
            String hash = it.next();
            it.remove();
            if (diskCache.hasHash(hash)) continue;
            Long lastReq = pendingRequests.get(hash);
            if (lastReq != null && now - lastReq < REQUEST_COOLDOWN_MS) continue;
            pendingRequests.put(hash, now);
            batch.add(hash);
        }
        if (!batch.isEmpty()) {
            HexieBridges.sync().sendPaintBatchRequest(batch);
        }
    }

    @SubscribeEvent
    public void onRenderLevelCameraCapture(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        FreePaintEntranceAnimator.recordWorldCamera(
                event.getModelViewMatrix(),
                event.getProjectionMatrix(),
                event.getCamera().getPosition());
    }

    @SubscribeEvent
    public void onDisconnectEvent(ClientPlayerNetworkEvent.LoggingOut event) {
        onDisconnect();
    }

    @Override
    public void openWorldEditor(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return;
        BlockEntity be = mc.level.getBlockEntity(pos);
        FreePaintConfig initial = (be instanceof FreePaintPanelBlockEntityView view)
                ? view.config() : FreePaintConfig.DEFAULT;
        var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromBlock(pos);
        mc.setScreen(new FreePaintScreen(initial, "", anchor, updated -> {
            activeStampConfig = updated;
            Map<String, byte[]> blobs = new LinkedHashMap<>();
            for (String h : updated.allReferencedHashes()) {
                if (!serverKnowsHash(h)) {
                    byte[] data = diskCache.get(h);
                    if (data != null && data.length > 0) blobs.put(h, data);
                }
            }
            HexieBridges.sync().sendFreePaintApply(pos, updated, blobs);
        }));
    }

    @Override
    public void openCustomEditor(FreePaintConfig initialConfig, String titleSuffix, Consumer<FreePaintConfig> onApply) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromHit();
        mc.setScreen(new FreePaintScreen(
                initialConfig != null ? initialConfig : FreePaintConfig.DEFAULT,
                titleSuffix != null ? titleSuffix : "",
                anchor,
                updated -> {
                    activeStampConfig = updated;
                    if (onApply != null) onApply.accept(updated);
                }));
    }

    @Override
    public void openStudioEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        mc.setScreen(new FreePaintScreen(activeStampConfig, "Studio", updated -> activeStampConfig = updated));
    }

    @Override
    public FreePaintConfig activeStampConfig() {
        return activeStampConfig;
    }

    @Override
    public void setActiveStampConfig(FreePaintConfig config) {
        if (config != null) {
            this.activeStampConfig = config;
        }
    }

    @Override
    public void openWorldRoofEditor(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return;
        BlockEntity be = mc.level.getBlockEntity(pos);
        FreePaintRoofConfig initial = (be instanceof FreePaintRoofBlockEntityView view)
                ? view.config() : FreePaintRoofConfig.DEFAULT;
        BlockState state = mc.level.getBlockState(pos);
        boolean acOpen = state.hasProperty(BlockStateProperties.OPEN)
                && state.getValue(BlockStateProperties.OPEN);
        var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromBlock(pos);
        mc.setScreen(new FreePaintRoofScreen(initial, "", anchor, acOpen, updated -> {
            activeRoofStampConfig = updated;
            Map<String, byte[]> blobs = new LinkedHashMap<>();
            for (String h : updated.allReferencedHashes()) {
                if (!serverKnowsHash(h)) {
                    byte[] data = diskCache.get(h);
                    if (data != null && data.length > 0) blobs.put(h, data);
                }
            }
            HexieBridges.sync().sendFreePaintRoofApply(pos, updated, blobs);
        }));
    }

    @Override
    public void openCustomRoofEditor(FreePaintRoofConfig initialConfig, String titleSuffix,
                                     Consumer<FreePaintRoofConfig> onApply) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromHit();
        mc.setScreen(new FreePaintRoofScreen(
                initialConfig != null ? initialConfig : FreePaintRoofConfig.DEFAULT,
                titleSuffix != null ? titleSuffix : "",
                anchor,
                false,
                updated -> {
                    activeRoofStampConfig = updated;
                    if (onApply != null) onApply.accept(updated);
                }));
    }

    @Override
    public void openRoofStudioEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        mc.setScreen(new FreePaintRoofScreen(activeRoofStampConfig, "Studio", updated -> activeRoofStampConfig = updated));
    }

    @Override
    public FreePaintRoofConfig activeRoofStampConfig() {
        return activeRoofStampConfig;
    }

    @Override
    public void setActiveRoofStampConfig(FreePaintRoofConfig config) {
        if (config != null) {
            this.activeRoofStampConfig = config;
        }
    }

    @Override
    public void openWorldOmniEditor(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return;
        BlockEntity be = mc.level.getBlockEntity(pos);
        FreePaintOmniConfig initial = (be instanceof FreePaintOmniBlockEntityView view)
                ? view.config() : FreePaintOmniConfig.DEFAULT;
        var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromBlock(pos);
        mc.setScreen(new FreePaintOmniScreen(initial, "", anchor, updated -> {
            activeOmniStampConfig = updated;
            Map<String, byte[]> blobs = new LinkedHashMap<>();
            for (String h : updated.allReferencedHashes()) {
                if (!serverKnowsHash(h)) {
                    byte[] data = diskCache.get(h);
                    if (data != null && data.length > 0) blobs.put(h, data);
                }
            }
            HexieBridges.sync().sendFreePaintOmniApply(pos, updated, blobs);
        }));
    }

    @Override
    public void openCustomOmniEditor(FreePaintOmniConfig initialConfig, String titleSuffix,
                                     Consumer<FreePaintOmniConfig> onApply) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        var anchor = FreePaintEntranceAnimator.WorldAnchor.captureFromHit();
        mc.setScreen(new FreePaintOmniScreen(
                initialConfig != null ? initialConfig : FreePaintOmniConfig.DEFAULT,
                titleSuffix != null ? titleSuffix : "",
                anchor,
                updated -> {
                    activeOmniStampConfig = updated;
                    if (onApply != null) onApply.accept(updated);
                }));
    }

    @Override
    public void openOmniStudioEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        mc.setScreen(new FreePaintOmniScreen(activeOmniStampConfig, "Studio",
                updated -> activeOmniStampConfig = updated));
    }

    @Override
    public FreePaintOmniConfig activeOmniStampConfig() {
        return activeOmniStampConfig;
    }

    @Override
    public void setActiveOmniStampConfig(FreePaintOmniConfig config) {
        if (config != null) {
            this.activeOmniStampConfig = config;
        }
    }

    @Override
    public byte[] getOrRequestBlob(String hash) {
        if (!PaintLimits.isValidHash(hash)) return null;
        byte[] data = diskCache.get(hash);
        if (data != null) return data;
        queuedBatchHashes.add(hash);
        return null;
    }

    @Override
    public byte[] getCachedBlob(String hash) {
        if (!PaintLimits.isValidHash(hash)) return null;
        return diskCache.get(hash);
    }

    @Override
    public void putLocalBlob(String hash, byte[] pngBytes) {
        if (diskCache.put(hash, pngBytes)) {
            textureCacheRevision.incrementAndGet();
        }
    }

    @Override
    public void onManifestSync(long manifestVersion, Set<String> serverActiveHashes, List<PaintPresetEntry> presets) {
        diskCache.ensureLoaded();
        this.serverManifestVersion = manifestVersion;
        serverKnownHashes.clear();
        if (serverActiveHashes != null) {
            serverKnownHashes.addAll(serverActiveHashes);
        }
        synchronized (savedPresets) {
            savedPresets.clear();
            if (presets != null) {
                for (PaintPresetEntry p : presets) {
                    savedPresets.put(p.id(), p);
                }
            }
        }
        // Single diff on login: identify missing preset previews so saved Creative items preview immediately;
        // other world blocks fetch lazily on demand when rendered.
        List<String> immediateMissing = new ArrayList<>();
        if (presets != null) {
            for (PaintPresetEntry p : presets) {
                for (String h : p.allReferencedHashes()) {
                    if (!diskCache.hasHash(h) && immediateMissing.size() < PaintLimits.MAX_BATCH_REQUEST
                            && !immediateMissing.contains(h)) {
                        immediateMissing.add(h);
                    }
                }
            }
        }
        HexieBridges.sync().sendPaintSyncAck(manifestVersion, immediateMissing);
        notifyPresetListeners();
        textureCacheRevision.incrementAndGet();
    }

    @Override
    public void onManifestDelta(long manifestVersion, List<String> addedHashes, List<String> removedHashes,
                                List<PaintPresetEntry> upsertedPresets, List<String> removedPresetIds) {
        this.serverManifestVersion = Math.max(this.serverManifestVersion, manifestVersion);
        if (addedHashes != null) {
            serverKnownHashes.addAll(addedHashes);
        }
        if (removedHashes != null && !removedHashes.isEmpty()) {
            serverKnownHashes.removeAll(removedHashes);
            for (String hash : removedHashes) {
                diskCache.evict(hash);
            }
            textureCacheRevision.incrementAndGet();
        }
        boolean presetsChanged = false;
        synchronized (savedPresets) {
            if (removedPresetIds != null) {
                for (String id : removedPresetIds) {
                    if (savedPresets.remove(id) != null) presetsChanged = true;
                }
            }
            if (upsertedPresets != null) {
                for (PaintPresetEntry p : upsertedPresets) {
                    savedPresets.put(p.id(), p);
                    presetsChanged = true;
                    // Queue missing preset textures lazily across all faces / roof slots
                    for (String h : p.allReferencedHashes()) {
                        if (!diskCache.hasHash(h)) {
                            queuedBatchHashes.add(h);
                        }
                    }
                }
            }
        }
        if (presetsChanged) {
            notifyPresetListeners();
        }
    }

    @Override
    public void onBlobsReceived(Map<String, byte[]> blobs) {
        if (blobs == null || blobs.isEmpty()) return;
        boolean anyStored = false;
        for (var e : blobs.entrySet()) {
            pendingRequests.remove(e.getKey());
            queuedBatchHashes.remove(e.getKey());
            if (diskCache.put(e.getKey(), e.getValue())) {
                anyStored = true;
            }
        }
        if (anyStored) {
            textureCacheRevision.incrementAndGet();
        }
    }

    @Override
    public boolean serverKnowsHash(String hash) {
        return PaintLimits.isValidHash(hash) && serverKnownHashes.contains(hash);
    }

    @Override
    public List<PaintPresetEntry> savedPresets() {
        synchronized (savedPresets) {
            var list = new ArrayList<>(savedPresets.values());
            list.sort(Comparator.comparingLong(PaintPresetEntry::updatedAtEpochMs).reversed()
                    .thenComparing(PaintPresetEntry::name));
            return List.copyOf(list);
        }
    }

    @Override
    public List<ItemStack> buildPresetItemStacks() {
        List<PaintPresetEntry> list = savedPresets();
        if (list.isEmpty()) return List.of();
        Item panelItem = HexieBridges.worldRegistry().blockInit().freePaintPanel().asItem();
        Item roofItem = HexieBridges.worldRegistry().blockInit().freePaintRoof().asItem();
        Item omniItem = HexieBridges.worldRegistry().blockInit().freePaintOmni().asItem();
        List<ItemStack> stacks = new ArrayList<>(list.size());
        for (PaintPresetEntry entry : list) {
            if (entry.isRoof() && entry.roofConfig() != null) {
                ItemStack stack = new ItemStack(roofItem);
                ItemData.setTagElement(stack, FreePaintRoofConfig.NBT_KEY,
                        entry.roofConfig().withPreset(entry.id(), entry.name()).writeNbt());
                stacks.add(stack);
            } else if (entry.isOmni() && entry.omniConfig() != null) {
                ItemStack stack = new ItemStack(omniItem);
                ItemData.setTagElement(stack, FreePaintOmniConfig.NBT_KEY,
                        entry.omniConfig().withPreset(entry.id(), entry.name()).writeNbt());
                stacks.add(stack);
            } else {
                ItemStack stack = new ItemStack(panelItem);
                ItemData.setTagElement(stack, FreePaintConfig.NBT_KEY,
                        entry.config().withPreset(entry.id(), entry.name()).writeNbt());
                stacks.add(stack);
            }
        }
        return stacks;
    }

    @Override
    public long textureCacheRevision() {
        return textureCacheRevision.get();
    }

    @Override
    public void addPresetChangeListener(Runnable listener) {
        if (listener != null) presetListeners.add(listener);
    }

    @Override
    public void onDisconnect() {
        serverKnownHashes.clear();
        pendingRequests.clear();
        queuedBatchHashes.clear();
        serverManifestVersion = 0L;
        synchronized (savedPresets) {
            savedPresets.clear();
        }
        notifyPresetListeners();
    }

    @Override
    public void requestMissingHashes(Collection<String> hashes) {
        if (hashes == null) return;
        for (String h : hashes) {
            if (PaintLimits.isValidHash(h) && !diskCache.hasHash(h)) {
                queuedBatchHashes.add(h);
            }
        }
    }

    private void notifyPresetListeners() {
        for (Runnable r : presetListeners) {
            try {
                r.run();
            } catch (Throwable ignored) {}
        }
    }
}
