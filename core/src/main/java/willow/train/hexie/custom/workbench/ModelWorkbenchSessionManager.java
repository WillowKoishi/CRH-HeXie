package willow.train.hexie.custom.workbench;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.asset.CustomAssetSyncPolicy;
import willow.train.hexie.custom.asset.CustomClientAssetManager;
import willow.train.hexie.custom.protocol.CustomNetOps;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java 17 Model Workbench ("忘了") session manager, client asset bridge, and unified 20 Hz
 * door animation runtime for BOTH static world blocks and running carriages.
 *
 * <p>Unifies {@code ModelWorkbenchClientController}, {@code ModelWorkbenchDoorMovement},
 * {@code ModelWorkbenchDoorInteraction}, and {@code ModelWorkbenchBlockEntity}'s door interpolation
 * into one platform-independent {@code :core} service with ZERO Minecraft, NeoForge, Create, JOML,
 * or {@code HexieBridges} dependencies:</p>
 * <ul>
 *   <li>Tracks the active {@link ModelWorkbenchEditorState} (world cell or moving-carriage cell) for
 *       live preview draft override, door preview progress override, orbit camera override, FOV override,
 *       and HUD/hand suppression.</li>
 *   <li>Delegates client mesh/texture blob caching, rate-limited lazy requests ({@code 3000 ms}),
 *       S2C download chunk reassembly, and 64 KiB C2S upload chunking to {@link CustomClientAssetManager}
 *       and {@link CustomAssetSyncPolicy}.</li>
 *   <li>Drives all world and running-carriage keyframed doors via a single 20 Hz {@link #tickAll20Hz()}
 *       loop and continuous partial-tick {@link #sampleProgress(WorkbenchTarget, float)} sampler,
 *       emitting collider invalidation notifications on opening completion and planning linked-collider
 *       door toggle interactions across anchor + proxy blocks.</li>
 * </ul>
 */
public final class ModelWorkbenchSessionManager {

    public static final String DEFAULT_DIMENSION = "minecraft:overworld";
    public static final int DEFAULT_DOOR_DURATION_TICKS = 20;
    public static final int MIN_DOOR_DURATION_TICKS = 2;
    public static final int MAX_DOOR_DURATION_TICKS = 200;
    public static final int MAX_CATCHUP_TICKS = 128;
    public static final int MAX_COLLIDER_SEARCH_MANHATTAN = 36;

    /** Unified pure-Java identity for a Model Workbench block in either a static world or a running carriage. */
    public sealed interface WorkbenchTarget permits WorkbenchTarget.WorldCell, WorkbenchTarget.CarriageCell {
        Cell cell();

        static WorldCell world(String dimensionId, Cell pos) {
            return new WorldCell(dimensionId, pos);
        }

        static WorldCell world(Cell pos) {
            return new WorldCell(DEFAULT_DIMENSION, pos);
        }

        static CarriageCell carriage(UUID carriageId, Cell localCell) {
            return new CarriageCell(carriageId, localCell);
        }

        record WorldCell(String dimensionId, Cell pos) implements WorkbenchTarget {
            public WorldCell {
                dimensionId = (dimensionId == null || dimensionId.isBlank()) ? DEFAULT_DIMENSION : dimensionId;
                Objects.requireNonNull(pos, "pos");
            }

            @Override
            public Cell cell() {
                return pos;
            }
        }

        record CarriageCell(UUID carriageId, Cell localCell) implements WorkbenchTarget {
            public CarriageCell {
                Objects.requireNonNull(carriageId, "carriageId");
                Objects.requireNonNull(localCell, "localCell");
            }

            @Override
            public Cell cell() {
                return localCell;
            }
        }
    }

    /** Immutable snapshot of one tracked door animation runtime. */
    public record DoorSnapshot(
            WorkbenchTarget target,
            boolean open,
            boolean hasDoorRoots,
            int durationTicks,
            float prevProgress,
            float currProgress,
            boolean settled
    ) {}

    /** Pure-Java plan produced by right-clicking a workbench anchor or cross-block collider proxy. */
    public record DoorTogglePlan(
            Cell anchorCell,
            boolean nextOpen,
            List<Cell> colliderCellsToUpdate,
            boolean invalidateColliders
    ) {
        public DoorTogglePlan {
            Objects.requireNonNull(anchorCell, "anchorCell");
            colliderCellsToUpdate = colliderCellsToUpdate == null ? List.of() : List.copyOf(colliderCellsToUpdate);
        }
    }

    private static final class DoorRuntime {
        boolean open;
        boolean hasDoorRoots;
        int durationTicks;
        float prevProgress;
        float currProgress;
        boolean settled;

        DoorRuntime(boolean open, boolean hasDoorRoots, int durationTicks) {
            this.open = open;
            this.hasDoorRoots = hasDoorRoots;
            this.durationTicks = clampDuration(durationTicks);
            this.prevProgress = open ? 1.0f : 0.0f;
            this.currProgress = this.prevProgress;
            this.settled = true;
        }
    }

    private final CustomClientAssetManager assetManager;
    private final ModelWorkbenchGizmoEngine gizmoEngine = new ModelWorkbenchGizmoEngine();
    private final Map<WorkbenchTarget, DoorRuntime> doorRuntimes = new ConcurrentHashMap<>();

    private volatile WorkbenchTarget activeTarget;
    private volatile ModelWorkbenchEditorState activeState;
    private volatile boolean worldCameraOverrideEnabled = true;
    private volatile Consumer<String> assetRequestHandler;

    public ModelWorkbenchSessionManager() {
        this(new CustomClientAssetManager());
    }

    public ModelWorkbenchSessionManager(CustomClientAssetManager assetManager) {
        this.assetManager = Objects.requireNonNull(assetManager, "assetManager");
    }

    // ==================== Core Subsystems ====================

    public CustomClientAssetManager assetManager() {
        return assetManager;
    }

    public ModelWorkbenchGizmoEngine gizmoEngine() {
        return gizmoEngine;
    }

    public void setAssetRequestHandler(Consumer<String> onRequestMissing) {
        this.assetRequestHandler = onRequestMissing;
    }

    // ==================== Active Editor Session & Camera Override ====================

    public ModelWorkbenchEditorState openEditor(Cell worldPos, SceneConfig initial) {
        return openEditor(WorkbenchTarget.world(worldPos), initial);
    }

    public ModelWorkbenchEditorState openEditor(String dimensionId, Cell worldPos, SceneConfig initial) {
        return openEditor(WorkbenchTarget.world(dimensionId, worldPos), initial);
    }

    public ModelWorkbenchEditorState openEditor(WorkbenchTarget target, SceneConfig initial) {
        Objects.requireNonNull(target, "target");
        ModelWorkbenchEditorState state = new ModelWorkbenchEditorState(target.cell(), initial);
        attachSession(target, state);
        return state;
    }

    public void attachSession(WorkbenchTarget target, ModelWorkbenchEditorState state) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(state, "state");
        this.activeTarget = target;
        this.activeState = state;
    }

    public void closeActiveSession() {
        this.activeTarget = null;
        this.activeState = null;
        this.gizmoEngine.clearMatrices();
    }

    public boolean hasActiveSession() {
        return activeState != null && activeTarget != null;
    }

    public ModelWorkbenchEditorState activeState() {
        return activeState;
    }

    public WorkbenchTarget activeTarget() {
        return activeTarget;
    }

    public Cell activeEditorPos() {
        WorkbenchTarget t = activeTarget;
        return (activeState != null && t != null) ? t.cell() : null;
    }

    /** Returns the live editor draft when editing world block {@code pos}, or {@code null} otherwise. */
    public SceneConfig activeEditorDraft(Cell pos) {
        ModelWorkbenchEditorState s = activeState;
        WorkbenchTarget t = activeTarget;
        if (s != null && t instanceof WorkbenchTarget.WorldCell && pos != null && pos.equals(t.cell())) {
            return s.currentDraft();
        }
        return null;
    }

    public SceneConfig activeEditorDraft(WorkbenchTarget target) {
        ModelWorkbenchEditorState s = activeState;
        WorkbenchTarget t = activeTarget;
        if (s != null && t != null && t.equals(target)) {
            return s.currentDraft();
        }
        return null;
    }

    /** Returns live editor door preview progress when editing world block {@code pos}, or {@link Float#NaN} otherwise. */
    public float activeEditorDoorPreview(Cell pos) {
        ModelWorkbenchEditorState s = activeState;
        WorkbenchTarget t = activeTarget;
        if (s != null && t instanceof WorkbenchTarget.WorldCell && pos != null && pos.equals(t.cell())) {
            return s.doorPreviewProgress();
        }
        return Float.NaN;
    }

    public float activeEditorDoorPreview(WorkbenchTarget target) {
        ModelWorkbenchEditorState s = activeState;
        WorkbenchTarget t = activeTarget;
        if (s != null && t != null && t.equals(target)) {
            return s.doorPreviewProgress();
        }
        return Float.NaN;
    }

    public boolean isWorldCameraOverrideEnabled() {
        return worldCameraOverrideEnabled;
    }

    public void setWorldCameraOverrideEnabled(boolean enabled) {
        this.worldCameraOverrideEnabled = enabled;
    }

    public boolean isCameraOverrideActive() {
        return activeState != null && worldCameraOverrideEnabled;
    }

    /** Suppresses first-person hand &amp; vanilla HUD layers while the workbench orbit camera is active. */
    public boolean shouldSuppressHandAndHud() {
        return isCameraOverrideActive();
    }

    /** Populates {@code out6 = [x, y, z, yawDeg, pitchDeg, fovDeg]} for {@code MixinWorkbenchCamera}. */
    public boolean fillCameraOverride(double[] out6) {
        ModelWorkbenchEditorState s = activeState;
        if (s == null || !worldCameraOverrideEnabled || out6 == null || out6.length < 6) {
            return false;
        }
        s.fillCameraState(out6);
        return true;
    }

    public OptionalDouble cameraFovOverride() {
        ModelWorkbenchEditorState s = activeState;
        if (s == null || !worldCameraOverrideEnabled) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(s.cameraFov());
    }

    /** Builds the C2S world apply payload for the active session when targeting a world block. */
    public Optional<CustomNetOps.WorkbenchApplyMsg> planWorldApplyMessage() {
        ModelWorkbenchEditorState s = activeState;
        WorkbenchTarget t = activeTarget;
        if (s == null || !(t instanceof WorkbenchTarget.WorldCell wc)) {
            return Optional.empty();
        }
        return Optional.of(new CustomNetOps.WorkbenchApplyMsg(wc.pos(), s.currentDraft()));
    }

    /** Builds the C2S moving-carriage apply payload for the active session when targeting a carriage cell. */
    public Optional<CustomNetOps.CarriageWorkbenchApplyMsg> planCarriageApplyMessage() {
        ModelWorkbenchEditorState s = activeState;
        WorkbenchTarget t = activeTarget;
        if (s == null || !(t instanceof WorkbenchTarget.CarriageCell cc)) {
            return Optional.empty();
        }
        return Optional.of(new CustomNetOps.CarriageWorkbenchApplyMsg(cc.carriageId(), cc.localCell(), s.currentDraft()));
    }

    // ==================== Asset Caching, Lazy Request & Chunked Upload ====================

    public long assetCacheRevision() {
        return assetManager.generation();
    }

    public byte[] getOrRequestBlob(String hash) {
        return getOrRequestBlob(hash, assetRequestHandler);
    }

    public byte[] getOrRequestBlob(String hash, Consumer<String> onRequestMissing) {
        if (hash == null || hash.isEmpty() || hash.startsWith("builtin:")) {
            return null;
        }
        byte[] hit = assetManager.rawBlob(hash);
        if (hit != null) {
            return hit;
        }
        if (onRequestMissing != null) {
            if (assetManager.tryBeginAssetRequest(hash)) {
                onRequestMissing.accept(hash);
            }
        } else {
            assetManager.requestMissing(hash);
        }
        return null;
    }

    public WorkbenchMeshData getOrRequestMesh(String meshHash) {
        return getOrRequestMesh(meshHash, assetRequestHandler);
    }

    public WorkbenchMeshData getOrRequestMesh(String meshHash, Consumer<String> onRequestMissing) {
        if (meshHash == null || meshHash.isEmpty()) {
            return null;
        }
        if (Node.BUILTIN_CUBE_HASH.equals(meshHash)) {
            return WorkbenchMeshData.BUILTIN_CUBE;
        }
        WorkbenchMeshData cached = assetManager.meshForHash(meshHash);
        if (cached != null && !cached.isEmpty()) {
            return cached;
        }
        getOrRequestBlob(meshHash, onRequestMissing);
        return null;
    }

    public boolean receiveBlob(String hash, byte[] bytes) {
        if (hash == null || hash.isEmpty() || bytes == null || bytes.length == 0) {
            return false;
        }
        AssetKind kind = isPngBytes(bytes) ? AssetKind.WORKBENCH_PNG : AssetKind.WORKBENCH_MESH;
        return assetManager.putBlob(kind, hash, bytes, true);
    }

    public byte[] receiveDownloadChunk(String hash, int chunkIndex, int totalChunks, byte[] data) {
        return assetManager.acceptDownloadChunk(hash, chunkIndex, totalChunks, data);
    }

    /**
     * Persists newly imported local blobs into {@link CustomClientAssetManager} (append-only) and slices
     * every valid blob into 64 KiB {@link CustomNetOps.AssetChunkUploadMsg} packets ready for C2S upload.
     */
    public List<CustomNetOps.AssetChunkUploadMsg> storeAndPlanUploadChunks(Map<String, byte[]> blobs) {
        if (blobs == null || blobs.isEmpty()) {
            return List.of();
        }
        List<CustomNetOps.AssetChunkUploadMsg> out = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : blobs.entrySet()) {
            String hash = e.getKey();
            byte[] bytes = e.getValue();
            if (hash == null || hash.isEmpty() || bytes == null || bytes.length == 0) {
                continue;
            }
            String normalizedHash = hash.trim().toLowerCase(Locale.ROOT);
            AssetKind kind = isPngBytes(bytes) ? AssetKind.WORKBENCH_PNG : AssetKind.WORKBENCH_MESH;
            if (!assetManager.putBlob(kind, normalizedHash, bytes, true)) {
                continue;
            }
            List<CustomAssetSyncPolicy.BlobChunkSlice> slices = CustomAssetSyncPolicy.sliceForUpload(normalizedHash, bytes);
            for (CustomAssetSyncPolicy.BlobChunkSlice slice : slices) {
                out.add(new CustomNetOps.AssetChunkUploadMsg(
                        kind, slice.hash(), slice.chunkIndex(), slice.totalChunks(), slice.data()));
            }
        }
        return List.copyOf(out);
    }

    /** Resource-pack reload hook ({@code F3+T}): preserves session state, presets, and persistent disk caches. */
    public void onResourceReload() {
        assetManager.onResourceReload();
    }

    /** Server disconnect hook: clears active editor session &amp; runtime doors while preserving persistent disk caches. */
    public void onServerDisconnect() {
        closeActiveSession();
        doorRuntimes.clear();
        assetManager.onServerDisconnect();
    }

    // ==================== Unified 20 Hz Door Animation Runtime (World + Running Carriages) ====================

    public void registerWorldDoor(Cell pos, SceneConfig cfg, boolean initialOpen) {
        registerDoor(WorkbenchTarget.world(pos), cfg, initialOpen);
    }

    public void registerWorldDoor(String dimensionId, Cell pos, SceneConfig cfg, boolean initialOpen) {
        registerDoor(WorkbenchTarget.world(dimensionId, pos), cfg, initialOpen);
    }

    public void registerCarriageDoor(UUID carriageId, Cell localCell, SceneConfig cfg, boolean initialOpen) {
        registerDoor(WorkbenchTarget.carriage(carriageId, localCell), cfg, initialOpen);
    }

    public void registerDoor(WorkbenchTarget target, SceneConfig cfg, boolean initialOpen) {
        boolean hasDoors = cfg != null && cfg.hasDoorRoots();
        int dur = cfg != null ? cfg.doorDurationTicks() : DEFAULT_DOOR_DURATION_TICKS;
        registerDoor(target, dur, hasDoors, initialOpen);
    }

    public void registerDoor(WorkbenchTarget target, int durationTicks, boolean hasDoorRoots, boolean initialOpen) {
        Objects.requireNonNull(target, "target");
        int clampedDur = clampDuration(durationTicks);
        doorRuntimes.compute(target, (k, existing) -> {
            if (existing == null) {
                return new DoorRuntime(initialOpen, hasDoorRoots, clampedDur);
            }
            synchronized (existing) {
                existing.hasDoorRoots = hasDoorRoots;
                existing.durationTicks = clampedDur;
                if (existing.open != initialOpen) {
                    existing.open = initialOpen;
                    float goal = initialOpen ? 1.0f : 0.0f;
                    existing.settled = (existing.prevProgress == goal && existing.currProgress == goal);
                }
            }
            return existing;
        });
    }

    public void updateDoorConfig(WorkbenchTarget target, SceneConfig cfg) {
        if (target == null) return;
        DoorRuntime rt = doorRuntimes.get(target);
        if (rt == null) return;
        boolean hasDoors = cfg != null && cfg.hasDoorRoots();
        int dur = cfg != null ? clampDuration(cfg.doorDurationTicks()) : DEFAULT_DOOR_DURATION_TICKS;
        synchronized (rt) {
            rt.hasDoorRoots = hasDoors;
            rt.durationTicks = dur;
            if (!hasDoors) {
                float snap = rt.open ? 1.0f : 0.0f;
                rt.prevProgress = snap;
                rt.currProgress = snap;
                rt.settled = true;
            }
        }
    }

    public void setWorldDoorOpen(Cell pos, boolean open) {
        setDoorOpen(WorkbenchTarget.world(pos), open);
    }

    public void setWorldDoorOpen(String dimensionId, Cell pos, boolean open) {
        setDoorOpen(WorkbenchTarget.world(dimensionId, pos), open);
    }

    public void setCarriageDoorOpen(UUID carriageId, Cell localCell, boolean open) {
        setDoorOpen(WorkbenchTarget.carriage(carriageId, localCell), open);
    }

    public void setDoorOpen(WorkbenchTarget target, boolean open) {
        if (target == null) return;
        DoorRuntime rt = doorRuntimes.get(target);
        if (rt == null) return;
        synchronized (rt) {
            if (rt.open != open) {
                rt.open = open;
                float goal = open ? 1.0f : 0.0f;
                rt.settled = (rt.prevProgress == goal && rt.currProgress == goal);
            }
        }
    }

    public Optional<Boolean> toggleDoor(WorkbenchTarget target) {
        if (target == null) return Optional.empty();
        DoorRuntime rt = doorRuntimes.get(target);
        if (rt == null) return Optional.empty();
        synchronized (rt) {
            if (!rt.hasDoorRoots) return Optional.empty();
            rt.open = !rt.open;
            float goal = rt.open ? 1.0f : 0.0f;
            rt.settled = (rt.prevProgress == goal && rt.currProgress == goal);
            return Optional.of(rt.open);
        }
    }

    public void setDoorProgressDirect(WorkbenchTarget target, boolean open, float prevProgress, float currProgress) {
        Objects.requireNonNull(target, "target");
        float prev = clamp01(prevProgress);
        float curr = clamp01(currProgress);
        doorRuntimes.compute(target, (k, existing) -> {
            DoorRuntime rt = existing != null
                    ? existing
                    : new DoorRuntime(open, true, DEFAULT_DOOR_DURATION_TICKS);
            synchronized (rt) {
                rt.open = open;
                rt.prevProgress = prev;
                rt.currProgress = curr;
                float goal = open ? 1.0f : 0.0f;
                rt.settled = (prev == goal && curr == goal);
            }
            return rt;
        });
    }

    public void unregisterDoor(WorkbenchTarget target) {
        if (target != null) {
            doorRuntimes.remove(target);
        }
    }

    public void unregisterCarriage(UUID carriageId) {
        if (carriageId == null) return;
        doorRuntimes.keySet().removeIf(t -> t instanceof WorkbenchTarget.CarriageCell cc && carriageId.equals(cc.carriageId()));
    }

    public void unregisterDimension(String dimensionId) {
        if (dimensionId == null) return;
        doorRuntimes.keySet().removeIf(t -> t instanceof WorkbenchTarget.WorldCell wc && dimensionId.equals(wc.dimensionId()));
    }

    public void clearDoors() {
        doorRuntimes.clear();
    }

    public int trackedDoorCount() {
        return doorRuntimes.size();
    }

    public Optional<DoorSnapshot> doorSnapshot(WorkbenchTarget target) {
        if (target == null) return Optional.empty();
        DoorRuntime rt = doorRuntimes.get(target);
        if (rt == null) return Optional.empty();
        synchronized (rt) {
            return Optional.of(new DoorSnapshot(
                    target, rt.open, rt.hasDoorRoots, rt.durationTicks,
                    rt.prevProgress, rt.currProgress, rt.settled));
        }
    }

    /**
     * Unified 20 Hz simulation tick for ALL tracked world and running-carriage Model Workbench doors
     * (verbatim to {@code ModelWorkbenchDoorMovement.tick} + {@code ModelWorkbenchBlockEntity.advanceTicks}).
     *
     * @return list of targets that just completed opening ({@code open && prev < 1f && curr >= 1f})
     *         and require carriage/world collider invalidation
     */
    public List<WorkbenchTarget> tickAll20Hz() {
        List<WorkbenchTarget> colliderInvalidations = null;
        for (Map.Entry<WorkbenchTarget, DoorRuntime> e : doorRuntimes.entrySet()) {
            if (tickRuntimeOnce(e.getValue())) {
                if (colliderInvalidations == null) {
                    colliderInvalidations = new ArrayList<>();
                }
                colliderInvalidations.add(e.getKey());
            }
        }
        return colliderInvalidations == null ? List.of() : List.copyOf(colliderInvalidations);
    }

    /** Advances a single tracked door by one 20 Hz tick; returns {@code true} if opening just completed. */
    public boolean tickSingleDoor20Hz(WorkbenchTarget target) {
        if (target == null) return false;
        DoorRuntime rt = doorRuntimes.get(target);
        return rt != null && tickRuntimeOnce(rt);
    }

    /** Advances a single tracked door by up to {@value #MAX_CATCHUP_TICKS} ticks (world game-time catch-up). */
    public boolean advanceDoorTicks(WorkbenchTarget target, long elapsedTicks) {
        if (target == null || elapsedTicks <= 0L) return false;
        DoorRuntime rt = doorRuntimes.get(target);
        if (rt == null) return false;
        int n = (int) Math.min(elapsedTicks, MAX_CATCHUP_TICKS);
        boolean openedFully = false;
        synchronized (rt) {
            for (int i = 0; i < n; i++) {
                if (tickRuntimeOnceLocked(rt)) {
                    openedFully = true;
                }
                if (rt.settled) break;
            }
        }
        return openedFully;
    }

    private static boolean tickRuntimeOnce(DoorRuntime rt) {
        synchronized (rt) {
            return tickRuntimeOnceLocked(rt);
        }
    }

    private static boolean tickRuntimeOnceLocked(DoorRuntime rt) {
        if (!rt.hasDoorRoots) {
            float snap = rt.open ? 1.0f : 0.0f;
            rt.prevProgress = snap;
            rt.currProgress = snap;
            rt.settled = true;
            return false;
        }
        if (rt.settled) {
            return false;
        }
        float targetVal = rt.open ? 1.0f : 0.0f;
        float step = 1.0f / Math.max(MIN_DOOR_DURATION_TICKS, rt.durationTicks);
        float prev = rt.currProgress;
        rt.prevProgress = prev;
        float curr = rt.open ? Math.min(1.0f, prev + step) : Math.max(0.0f, prev - step);
        rt.currProgress = curr;
        boolean justFinishedOpening = rt.open && prev < 1.0f && curr >= 1.0f;
        rt.settled = (rt.prevProgress == targetVal && rt.currProgress == targetVal);
        return justFinishedOpening;
    }

    /**
     * Samples continuous interpolated door progress in {@code [0, 1]} for any world block or running carriage.
     * When the live workbench editor is open on {@code target}, returns the live editor preview progress;
     * otherwise linearly interpolates between the previous and current 20 Hz tick progress.
     */
    public float sampleProgress(WorkbenchTarget target, float partialTick) {
        if (target == null) return 0.0f;
        ModelWorkbenchEditorState s = activeState;
        WorkbenchTarget active = activeTarget;
        if (s != null && target.equals(active)) {
            return s.doorPreviewProgress();
        }
        return sampleRuntimeProgress(target, partialTick);
    }

    /** Samples runtime 20 Hz interpolated progress ignoring any active editor preview override. */
    public float sampleRuntimeProgress(WorkbenchTarget target, float partialTick) {
        if (target == null) return 0.0f;
        DoorRuntime rt = doorRuntimes.get(target);
        if (rt == null) return 0.0f;
        float t = clamp01(partialTick);
        synchronized (rt) {
            return rt.prevProgress + (rt.currProgress - rt.prevProgress) * t;
        }
    }

    public float sampleWorldProgress(Cell pos, float partialTick) {
        return sampleProgress(WorkbenchTarget.world(pos), partialTick);
    }

    public float sampleWorldProgress(String dimensionId, Cell pos, float partialTick) {
        return sampleProgress(WorkbenchTarget.world(dimensionId, pos), partialTick);
    }

    public float sampleCarriageProgress(UUID carriageId, Cell localCell, float partialTick) {
        return sampleProgress(WorkbenchTarget.carriage(carriageId, localCell), partialTick);
    }

    // ==================== Door Pose & Moving-Carriage / World Interaction Planning ====================

    /**
     * Evaluates the exact rigid door {@link RenderPose} for a top-level {@link Node} at {@code progress},
     * matching {@code ModelWorkbenchGroups.computeLocalDoorPose} bit-for-bit using pure `:core` math.
     */
    public static RenderPose computeDoorPose(double baseX, double baseY, double baseZ, Node doorRoot, float progress) {
        Objects.requireNonNull(doorRoot, "doorRoot");
        Keyframe kf = Keyframe.sample(doorRoot.doorKeyframes(), progress);
        double pivX = doorRoot.pivotX() + doorRoot.posX();
        double pivY = doorRoot.pivotY() + doorRoot.posY();
        double pivZ = doorRoot.pivotZ() + doorRoot.posZ();

        Quat q = Quat.rotationZ(Math.toRadians(kf.rotZ()))
                .mul(Quat.rotationY(Math.toRadians(kf.rotY())))
                .mul(Quat.rotationX(Math.toRadians(kf.rotX())))
                .normalize();

        Vec rotPiv = q.rotate(new Vec(pivX, pivY, pivZ));
        Vec translation = new Vec(
                baseX + kf.posX() + pivX - rotPiv.x(),
                baseY + kf.posY() + pivY - rotPiv.y(),
                baseZ + kf.posZ() + pivZ - rotPiv.z());
        return RenderPose.rigid(translation, q);
    }

    public static RenderPose computeWorldDoorPose(Cell anchorPos, Node doorRoot, float progress) {
        Objects.requireNonNull(anchorPos, "anchorPos");
        return computeDoorPose(anchorPos.x() + 0.5, anchorPos.y(), anchorPos.z() + 0.5, doorRoot, progress);
    }

    /**
     * Pure-Java port of {@code ModelWorkbenchDoorInteraction.handlePlayerInteraction} (Dir #6):
     * resolves right-clicking either a workbench anchor cell or any of its cross-block collider proxies,
     * toggles door open state if {@link SceneConfig#hasDoorRoots()}, and lists all linked collider cells
     * whose open state must be synchronized alongside collider invalidation.
     */
    public static Optional<DoorTogglePlan> planDoorInteraction(
            Cell clickedCell,
            Map<Cell, SceneConfig> anchors,
            Map<Cell, Boolean> anchorOpenStates,
            Map<Cell, WorkbenchColliderCellData> colliders
    ) {
        if (clickedCell == null || anchors == null || anchors.isEmpty()) {
            return Optional.empty();
        }
        Cell anchorLocal = clickedCell;
        if (!anchors.containsKey(anchorLocal)) {
            if (colliders == null || !colliders.containsKey(clickedCell)) {
                return Optional.empty();
            }
            WorkbenchColliderCellData proxy = colliders.get(clickedCell);
            Optional<Cell> resolved = WorkbenchColliderPlanner.resolveAnchorCell(clickedCell, proxy);
            if (resolved.isPresent() && anchors.containsKey(resolved.get())) {
                anchorLocal = resolved.get();
            } else {
                Optional<Cell> nearest = findNearestAnchorForCollider(clickedCell, anchors.keySet());
                if (nearest.isEmpty()) return Optional.empty();
                anchorLocal = nearest.get();
            }
        }
        SceneConfig cfg = anchors.get(anchorLocal);
        if (cfg == null || !cfg.hasDoorRoots()) {
            return Optional.empty();
        }
        boolean currentOpen = anchorOpenStates != null && Boolean.TRUE.equals(anchorOpenStates.get(anchorLocal));
        boolean nextOpen = !currentOpen;

        List<Cell> linkedColliders = new ArrayList<>();
        if (colliders != null && !colliders.isEmpty()) {
            for (Map.Entry<Cell, WorkbenchColliderCellData> entry : colliders.entrySet()) {
                Cell bp = entry.getKey();
                WorkbenchColliderCellData cd = entry.getValue();
                if (bp == null) continue;
                Optional<Cell> owner = WorkbenchColliderPlanner.resolveAnchorCell(bp, cd);
                boolean belongs = owner.isPresent()
                        ? owner.get().equals(anchorLocal)
                        : manhattanDistance(bp, anchorLocal) <= MAX_COLLIDER_SEARCH_MANHATTAN;
                if (belongs) {
                    linkedColliders.add(bp);
                }
            }
        }
        return Optional.of(new DoorTogglePlan(anchorLocal, nextOpen, linkedColliders, true));
    }

    /** Fallback nearest-anchor search within Manhattan distance {@value #MAX_COLLIDER_SEARCH_MANHATTAN} (verbatim to {@code ModelWorkbenchDoorInteraction}). */
    public static Optional<Cell> findNearestAnchorForCollider(Cell colliderCell, Collection<Cell> anchorCells) {
        if (colliderCell == null || anchorCells == null || anchorCells.isEmpty()) {
            return Optional.empty();
        }
        Cell best = null;
        int bestDist = Integer.MAX_VALUE;
        for (Cell candidate : anchorCells) {
            if (candidate == null) continue;
            int d = manhattanDistance(candidate, colliderCell);
            if (d < bestDist && d <= MAX_COLLIDER_SEARCH_MANHATTAN) {
                bestDist = d;
                best = candidate;
            }
        }
        return Optional.ofNullable(best);
    }

    private static int manhattanDistance(Cell a, Cell b) {
        return Math.abs(a.x() - b.x()) + Math.abs(a.y() - b.y()) + Math.abs(a.z() - b.z());
    }

    private static int clampDuration(int ticks) {
        int raw = ticks <= 0 ? DEFAULT_DOOR_DURATION_TICKS : ticks;
        return Math.max(MIN_DOOR_DURATION_TICKS, Math.min(MAX_DOOR_DURATION_TICKS, raw));
    }

    private static float clamp01(float v) {
        if (!Float.isFinite(v)) return 0.0f;
        return Math.max(0.0f, Math.min(1.0f, v));
    }

    private static boolean isPngBytes(byte[] bytes) {
        return bytes != null && bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 'P'
                && bytes[2] == 'N'
                && bytes[3] == 'G';
    }
}
