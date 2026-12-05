package willow.train.hexie.ui.modelworkbench;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.modelworkbench.ModelWorkbenchClientBridge;
import willow.train.hexie.bridge.world.BlockEntityViews.ModelWorkbenchBlockEntityView;
import willow.train.hexie.core.modelworkbench.ModelWorkbenchConfig;
import willow.train.hexie.core.modelworkbench.WorkbenchMeshData;

/**
 * Client-side controller for the Model Workbench ("忘了"):
 * <ul>
 *   <li>Manages disk + memory caching and lazy server download of imported .hxmb meshes and .png textures.</li>
 *   <li>Tracks the active {@link ModelWorkbenchScreen} for live GPU preview & orbit camera override.</li>
 *   <li>Hooks NeoForge client render events to suppress HUD/hand and render 3D editor gizmos & grids.</li>
 * </ul>
 */
public final class ModelWorkbenchClientController implements ModelWorkbenchClientBridge {
    private static final ModelWorkbenchClientController INSTANCE = new ModelWorkbenchClientController();
    private static final int MAX_MEM_BLOBS = 256;
    private static final long REQUEST_COOLDOWN_MS = 3000L;

    private final Map<String, byte[]> blobCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                    return size() > MAX_MEM_BLOBS;
                }
            });
    private final Map<String, WorkbenchMeshData> meshCache = new ConcurrentHashMap<>();
    private final Map<String, Long> lastRequestMs = new ConcurrentHashMap<>();
    private volatile long cacheRevision = 1L;

    private volatile ModelWorkbenchScreen activeScreen;

    private ModelWorkbenchClientController() {}

    public static void install() {
        HexieBridges.Client.registerModelWorkbenchClient(INSTANCE);
        NeoForge.EVENT_BUS.addListener(INSTANCE::onRenderHand);
        NeoForge.EVENT_BUS.addListener(INSTANCE::onRenderGuiLayer);
        NeoForge.EVENT_BUS.addListener(INSTANCE::onComputeFov);
        NeoForge.EVENT_BUS.addListener(INSTANCE::onRenderLevelStage);
    }

    static ModelWorkbenchClientController instance() {
        return INSTANCE;
    }

    void setActiveScreen(ModelWorkbenchScreen screen) {
        this.activeScreen = screen;
    }

    private static Path cacheDir() {
        Minecraft mc = Minecraft.getInstance();
        Path base = (mc != null && mc.gameDirectory != null) ? mc.gameDirectory.toPath() : Path.of(".");
        return base.resolve("hexie_workbench_cache");
    }

    @Override
    public void openEditor(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || pos == null) return;
        ModelWorkbenchConfig initial = ModelWorkbenchConfig.EMPTY;
        if (mc.level.getBlockEntity(pos) instanceof ModelWorkbenchBlockEntityView view) {
            initial = view.config();
        }
        mc.setScreen(new ModelWorkbenchScreen(pos.immutable(), initial));
    }

    @Override
    public BlockPos activeEditorPos() {
        ModelWorkbenchScreen s = activeScreen;
        Minecraft mc = Minecraft.getInstance();
        return (s != null && mc != null && mc.screen == s) ? s.anchorPos() : null;
    }

    @Override
    public ModelWorkbenchConfig activeEditorDraft(BlockPos pos) {
        ModelWorkbenchScreen s = activeScreen;
        if (s != null && pos != null && pos.equals(s.anchorPos())) {
            return s.currentDraft();
        }
        return null;
    }

    @Override
    public float activeEditorDoorPreview(BlockPos pos) {
        ModelWorkbenchScreen s = activeScreen;
        if (s != null && pos != null && pos.equals(s.anchorPos())) {
            return s.doorPreviewProgress();
        }
        return Float.NaN;
    }

    @Override
    public boolean isCameraOverrideActive() {
        ModelWorkbenchScreen s = activeScreen;
        Minecraft mc = Minecraft.getInstance();
        return s != null && mc != null && mc.screen == s;
    }

    @Override
    public boolean fillCameraOverride(double[] out6) {
        ModelWorkbenchScreen s = activeScreen;
        Minecraft mc = Minecraft.getInstance();
        if (s == null || mc == null || mc.screen != s || out6 == null || out6.length < 6) {
            return false;
        }
        s.fillCameraState(out6);
        return true;
    }

    @Override
    public byte[] getOrRequestBlob(String hash) {
        if (hash == null || hash.isEmpty() || hash.startsWith("builtin:")) return null;
        byte[] hit = blobCache.get(hash);
        if (hit != null) return hit;

        // Check client disk cache first
        try {
            Path f = cacheDir().resolve(hash + ".bin");
            if (Files.isRegularFile(f)) {
                byte[] disk = Files.readAllBytes(f);
                if (disk.length > 0 && disk.length <= WorkbenchMeshData.MAX_BLOB_BYTES) {
                    blobCache.put(hash, disk);
                    return disk;
                }
            }
        } catch (Exception ignored) {}

        // Lazy request from server (rate-limited)
        long now = System.currentTimeMillis();
        Long last = lastRequestMs.get(hash);
        if (last == null || now - last >= REQUEST_COOLDOWN_MS) {
            lastRequestMs.put(hash, now);
            HexieBridges.sync().sendModelWorkbenchAssetRequest(hash);
        }
        return null;
    }

    @Override
    public WorkbenchMeshData getOrRequestMesh(String meshHash) {
        if (meshHash == null || meshHash.isEmpty()) return null;
        if (WorkbenchNode_isCube(meshHash)) return WorkbenchMeshData.BUILTIN_CUBE;
        WorkbenchMeshData cached = meshCache.get(meshHash);
        if (cached != null) return cached;
        byte[] raw = getOrRequestBlob(meshHash);
        if (raw == null) return null;
        try {
            WorkbenchMeshData decoded = WorkbenchMeshData.decodeGzip(raw);
            if (decoded != null && !decoded.isEmpty()) {
                meshCache.put(meshHash, decoded);
                return decoded;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static boolean WorkbenchNode_isCube(String hash) {
        return willow.train.hexie.core.modelworkbench.WorkbenchNode.BUILTIN_CUBE_HASH.equals(hash);
    }

    @Override
    public void receiveBlob(String hash, byte[] bytes) {
        if (hash == null || hash.isEmpty() || bytes == null || bytes.length == 0) return;
        blobCache.put(hash, bytes);
        meshCache.remove(hash);
        lastRequestMs.remove(hash);
        try {
            Path dir = cacheDir();
            Files.createDirectories(dir);
            Path f = dir.resolve(hash + ".bin");
            if (!Files.exists(f)) {
                Files.write(f, bytes);
            }
        } catch (Exception ignored) {}
        cacheRevision++;
    }

    /** Stores newly imported local assets into cache AND uploads them to the server. */
    void storeAndUploadBlobs(Map<String, byte[]> blobs) {
        if (blobs == null || blobs.isEmpty()) return;
        for (var e : blobs.entrySet()) {
            receiveBlob(e.getKey(), e.getValue());
            HexieBridges.sync().sendModelWorkbenchAssetUpload(e.getKey(), e.getValue());
        }
    }

    @Override
    public long assetCacheRevision() {
        return cacheRevision;
    }

    private void onRenderHand(RenderHandEvent event) {
        if (isCameraOverrideActive()) {
            event.setCanceled(true);
        }
    }

    private void onRenderGuiLayer(RenderGuiLayerEvent.Pre event) {
        if (isCameraOverrideActive()) {
            event.setCanceled(true);
        }
    }

    private void onComputeFov(ViewportEvent.ComputeFov event) {
        ModelWorkbenchScreen s = activeScreen;
        Minecraft mc = Minecraft.getInstance();
        if (s != null && mc != null && mc.screen == s) {
            event.setFOV(s.cameraFov());
        }
    }

    private void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        ModelWorkbenchScreen s = activeScreen;
        Minecraft mc = Minecraft.getInstance();
        if (s == null || mc == null || mc.screen != s) return;
        ModelWorkbenchOverlayRenderer.render(event, s);
    }
}
