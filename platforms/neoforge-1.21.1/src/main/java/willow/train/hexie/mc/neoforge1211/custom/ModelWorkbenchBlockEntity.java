package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.workbench.WorkbenchColliderPlanner;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;

/**
 * Thin MC 1.21.1 BlockEntity holding the Model Workbench scene hierarchy, smooth door animation state,
 * and automatic cross-block {@link ModelWorkbenchColliderBlock} proxy management.
 *
 * <p>Delegates collision slicing/diffing to {@link WorkbenchColliderPlanner}, world NBT serialization
 * to {@link WorkbenchNbtCodec} (100% original keys {@code wb_ver}, {@code wb_roots}, {@code wb_colliders}),
 * and server asset leases idempotently to {@link FreePaintServerStore} (NEVER releasing leases in
 * {@code setRemoved()} on chunk unload — released strictly in {@link ModelWorkbenchBlock#onRemove}).
 */
public class ModelWorkbenchBlockEntity extends HexieBlockEntity {
    private static final ThreadLocal<Integer> INTERNAL_COLLIDER_MUTATION_DEPTH = ThreadLocal.withInitial(() -> 0);

    private SceneConfig config = SceneConfig.EMPTY;
    private final Set<BlockPos> spawnedColliders = new LinkedHashSet<>();

    private int configRevision = 0;
    private int cachedShapeRevision = -1;
    private float cachedShapeProgress = Float.NaN;
    private VoxelShape cachedAnchorShape = Shapes.empty();

    private boolean open;
    private boolean carriageDriven;
    private float prevProgress;
    private float currProgress;
    private long lastAnimTick = Long.MIN_VALUE;
    private BlockState lastSyncedState;
    private boolean settled;

    public ModelWorkbenchBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.MODEL_WORKBENCH_BE.get(), pos, state);
        this.open = state.hasProperty(ModelWorkbenchBlock.OPEN) && state.getValue(ModelWorkbenchBlock.OPEN);
        this.prevProgress = this.currProgress = this.open ? 1f : 0f;
    }

    public SceneConfig config() { return config; }

    public ModelWorkbenchCellData toCellData() {
        return WorkbenchModels.toCellData(config, isDoorOpen(), spawnedColliderCellOffsets());
    }

    /** Collects direct scene asset hashes PLUS nested texture PNG hashes embedded inside .hxmb mesh blobs. */
    public static Set<String> collectAllRetainedHashes(SceneConfig cfg) {
        if (cfg == null) return Set.of();
        Set<String> direct = cfg.referencedAssetHashes();
        if (direct.isEmpty()) return Set.of();
        Set<String> out = new LinkedHashSet<>(direct);
        for (String h : direct) {
            FreePaintServerStore.getAsset(h).ifPresent(bytes -> {
                if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0x1F && (bytes[1] & 0xFF) == 0x8B) {
                    try {
                        WorkbenchMeshData mesh = WorkbenchMeshData.decodeGzip(bytes);
                        out.addAll(mesh.referencedTextureHashes());
                    } catch (Exception ignored) {
                        // Not a valid gzipped .hxmb mesh blob
                    }
                }
            });
        }
        return Set.copyOf(out);
    }

    public void setConfig(SceneConfig next) {
        SceneConfig safe = next == null ? SceneConfig.EMPTY : next;
        this.config = safe;
        stripCopiedSceneComponent();
        this.configRevision++;
        this.cachedShapeRevision = -1;
        this.cachedShapeProgress = Float.NaN;
        if (this.level instanceof ServerLevel sl) {
            syncServerAssetLeases(sl, safe);
            syncCrossBlockColliders(sl);
        }
        setChanged();
        notifyUpdate();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        stripCopiedSceneComponent();
        if (this.level instanceof ServerLevel sl) {
            syncServerAssetLeases(sl, this.config);
        }
    }

    /**
     * Strips any {@link ModelWorkbenchItem#COPIED_SCENE_KEY} copied into {@code BlockEntity.components}
     * when placing a cloned {@link ModelWorkbenchItem}, preventing duplicate multi-MB scene storage in
     * chunk NBT ({@code components.minecraft:custom_data}) alongside {@code wb_roots}/{@code wb_gz}.
     */
    private void stripCopiedSceneComponent() {
        DataComponentMap current = components();
        if (current == null || current.isEmpty()) return;
        CustomData cd = current.get(DataComponents.CUSTOM_DATA);
        if (cd == null || !cd.contains(ModelWorkbenchItem.COPIED_SCENE_KEY)) return;
        CompoundTag cleaned = cd.copyTag();
        cleaned.remove(ModelWorkbenchItem.COPIED_SCENE_KEY);
        DataComponentMap.Builder builder = DataComponentMap.builder().addAll(current);
        builder.set(DataComponents.CUSTOM_DATA, cleaned.isEmpty() ? null : CustomData.of(cleaned));
        setComponents(builder.build());
    }

    private void syncServerAssetLeases(ServerLevel sl, SceneConfig cfg) {
        Set<String> allHashes = collectAllRetainedHashes(cfg);
        if (allHashes.equals(cfg.referencedAssetHashes())) {
            FreePaintServerStore.upsertWorldWorkbench(sl, this.worldPosition, cfg);
        } else {
            FreePaintServerStore.upsertWorldCellHashes(sl, this.worldPosition, allHashes);
        }
    }

    public boolean isDoorOpen() {
        BlockState st = getBlockState();
        return st.hasProperty(ModelWorkbenchBlock.OPEN) ? st.getValue(ModelWorkbenchBlock.OPEN) : open;
    }

    public float doorProgress(float partialTick) {
        syncWorldAnimation();
        float t = Math.max(0f, Math.min(1f, partialTick));
        return prevProgress + (currProgress - prevProgress) * t;
    }

    public void setCarriageDoorAnimation(boolean open, float previous, float current) {
        this.carriageDriven = true;
        this.open = open;
        this.prevProgress = previous;
        this.currProgress = current;
    }

    @Override
    public void setBlockState(BlockState newState) {
        if (!carriageDriven && level != null && newState != null && newState.hasProperty(ModelWorkbenchBlock.OPEN)) {
            syncWorldAnimation();
            boolean nextOpen = newState.getValue(ModelWorkbenchBlock.OPEN);
            if (nextOpen != this.open) {
                this.open = nextOpen;
                this.lastAnimTick = level.getGameTime();
                this.settled = false;
                this.lastSyncedState = newState;
            }
        }
        super.setBlockState(newState);
    }

    private void syncWorldAnimation() {
        if (carriageDriven || level == null) return;
        BlockState st = getBlockState();
        if (settled && st == lastSyncedState) return;
        boolean stateOpen = st.hasProperty(ModelWorkbenchBlock.OPEN) && st.getValue(ModelWorkbenchBlock.OPEN);
        long nowTick = level.getGameTime();
        if (lastAnimTick == Long.MIN_VALUE) {
            this.open = stateOpen;
            this.prevProgress = this.currProgress = stateOpen ? 1f : 0f;
            this.lastAnimTick = nowTick;
            this.lastSyncedState = st;
            this.settled = true;
            return;
        }
        if (stateOpen != this.open) {
            advanceTicks(nowTick - lastAnimTick);
            this.open = stateOpen;
            this.lastAnimTick = nowTick;
            this.lastSyncedState = st;
            this.settled = false;
            return;
        }
        long elapsed = nowTick - lastAnimTick;
        if (elapsed > 0) {
            advanceTicks(elapsed);
            this.lastAnimTick = nowTick;
        } else if (elapsed < 0) {
            this.lastAnimTick = nowTick;
        }
        float target = this.open ? 1f : 0f;
        this.lastSyncedState = st;
        this.settled = (prevProgress == target && currProgress == target);
    }

    private void advanceTicks(long elapsed) {
        if (elapsed <= 0) return;
        int dur = Math.max(2, config.doorDurationTicks());
        float step = 1.0f / dur;
        float target = open ? 1f : 0f;
        int n = (int) Math.min(elapsed, 128L);
        for (int i = 0; i < n; i++) {
            prevProgress = currProgress;
            currProgress = open ? Math.min(1f, currProgress + step) : Math.max(0f, currProgress - step);
            if (prevProgress == target && currProgress == target) break;
        }
    }

    public int configRevision() {
        return configRevision;
    }

    public float currentDoorProgress() {
        if (carriageDriven) {
            return currProgress;
        }
        if (level != null) {
            syncWorldAnimation();
            return currProgress;
        }
        return isDoorOpen() ? 1.0f : 0.0f;
    }

    public VoxelShape anchorCellCollisionShape() {
        return anchorCellShape(currentDoorProgress());
    }

    public VoxelShape anchorCellCollisionShape(boolean doorOpen) {
        return anchorCellShape(doorOpen ? 1.0f : 0.0f);
    }

    public VoxelShape anchorCellSelectionShape() {
        return anchorCellShape(currentDoorProgress());
    }

    private VoxelShape anchorCellShape(float progress) {
        if (cachedShapeRevision == configRevision && Float.compare(cachedShapeProgress, progress) == 0) {
            return cachedAnchorShape;
        }
        cachedShapeRevision = configRevision;
        cachedShapeProgress = progress;
        cachedAnchorShape = buildCellShape(config.activeCollisionBoxes(progress), 0, 0, 0);
        return cachedAnchorShape;
    }

    public static VoxelShape buildCellShape(List<CollisionBox> boxes, int dx, int dy, int dz) {
        return buildShapeFromCoreBoxes(WorkbenchColliderPlanner.clipToCell(boxes, dx, dy, dz));
    }

    private static VoxelShape buildShapeFromCoreBoxes(List<willow.train.hexie.base.spatial.model.AABB> boxes) {
        VoxelShape shape = Shapes.empty();
        for (willow.train.hexie.base.spatial.model.AABB b : boxes) {
            shape = Shapes.or(shape, Shapes.create(new AABB(
                    b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ())));
        }
        return shape;
    }

    public static boolean isInternalColliderMutation() {
        return INTERNAL_COLLIDER_MUTATION_DEPTH.get() > 0;
    }

    static void runInternalColliderMutation(Runnable action) {
        int prev = INTERNAL_COLLIDER_MUTATION_DEPTH.get();
        INTERNAL_COLLIDER_MUTATION_DEPTH.set(prev + 1);
        try {
            action.run();
        } finally {
            if (prev == 0) {
                INTERNAL_COLLIDER_MUTATION_DEPTH.remove();
            } else {
                INTERNAL_COLLIDER_MUTATION_DEPTH.set(prev);
            }
        }
    }

    public void syncCrossBlockColliders(ServerLevel sl) {
        WorkbenchColliderPlanner.ColliderLayout layout = WorkbenchColliderPlanner.plan(config);
        WorkbenchColliderPlanner.SyncDiff diff = WorkbenchColliderPlanner.diff(spawnedColliderCellOffsets(), layout);

        runInternalColliderMutation(() -> {
            // Remove stale colliders no longer covered
            for (Cell staleRel : diff.toRemove()) {
                BlockPos oldPos = this.worldPosition.offset(staleRel.x(), staleRel.y(), staleRel.z());
                if (sl.isLoaded(oldPos)
                        && sl.getBlockEntity(oldPos) instanceof ModelWorkbenchColliderBlockEntity proxy
                        && this.worldPosition.equals(proxy.anchorPos())) {
                    sl.setBlock(oldPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                }
                spawnedColliders.remove(oldPos);
            }

            // Place or update covered cells
            boolean isOpen = isDoorOpen();
            Block colliderBlock = NeoForgeCustomRegistries.MODEL_WORKBENCH_COLLIDER.get();
            for (Map.Entry<Cell, WorkbenchColliderCellData> entry : diff.toUpsert().entrySet()) {
                Cell rel = entry.getKey();
                BlockPos targetPos = this.worldPosition.offset(rel.x(), rel.y(), rel.z());
                if (!sl.isLoaded(targetPos)) continue;
                BlockState existing = sl.getBlockState(targetPos);
                boolean canOccupy = existing.isAir()
                        || (existing.is(colliderBlock)
                        && sl.getBlockEntity(targetPos) instanceof ModelWorkbenchColliderBlockEntity p
                        && this.worldPosition.equals(p.anchorPos()));
                if (!canOccupy) continue;

                BlockState desiredState = colliderBlock.defaultBlockState()
                        .setValue(ModelWorkbenchColliderBlock.OPEN, isOpen);
                if (!existing.equals(desiredState)) {
                    sl.setBlock(targetPos, desiredState, Block.UPDATE_ALL);
                }
                if (sl.getBlockEntity(targetPos) instanceof ModelWorkbenchColliderBlockEntity proxy) {
                    proxy.configure(entry.getValue());
                }
                spawnedColliders.add(targetPos.immutable());
            }
        });
    }

    public void syncColliderOpenState(ServerLevel sl, boolean nextOpen) {
        if (config.hasDoorRoots()) {
            boolean missing = false;
            for (Cell rel : config.spannedExternalCells()) {
                if (!spawnedColliders.contains(this.worldPosition.offset(rel.x(), rel.y(), rel.z()))) {
                    missing = true;
                    break;
                }
            }
            if (missing) {
                syncCrossBlockColliders(sl);
            }
        }
        Block colliderBlock = NeoForgeCustomRegistries.MODEL_WORKBENCH_COLLIDER.get();
        for (BlockPos pos : spawnedColliders) {
            if (!sl.isLoaded(pos)) continue;
            BlockState st = sl.getBlockState(pos);
            if (st.is(colliderBlock) && st.getValue(ModelWorkbenchColliderBlock.OPEN) != nextOpen) {
                sl.setBlock(pos, st.setValue(ModelWorkbenchColliderBlock.OPEN, nextOpen), Block.UPDATE_ALL);
            }
        }
    }

    public void removeAllCrossBlockColliders(ServerLevel sl) {
        Set<BlockPos> toRemove = new LinkedHashSet<>(spawnedColliders);
        for (Cell rel : WorkbenchColliderPlanner.plan(config).proxyCells().keySet()) {
            toRemove.add(this.worldPosition.offset(rel.x(), rel.y(), rel.z()));
        }
        spawnedColliders.clear();
        runInternalColliderMutation(() -> {
            for (BlockPos pos : toRemove) {
                if (sl.isLoaded(pos)
                        && sl.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity proxy
                        && this.worldPosition.equals(proxy.anchorPos())) {
                    sl.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                }
            }
        });
    }

    public List<BlockPos> spawnedColliderOffsets() {
        List<BlockPos> out = new ArrayList<>(spawnedColliders.size());
        for (BlockPos p : spawnedColliders) {
            out.add(p.subtract(this.worldPosition));
        }
        return out;
    }

    public List<Cell> spawnedColliderCellOffsets() {
        if (spawnedColliders.isEmpty()) return List.of();
        List<Cell> out = new ArrayList<>(spawnedColliders.size());
        for (BlockPos p : spawnedColliders) {
            out.add(new Cell(
                    p.getX() - this.worldPosition.getX(),
                    p.getY() - this.worldPosition.getY(),
                    p.getZ() - this.worldPosition.getZ()));
        }
        return out;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        stripCopiedSceneComponent();
        if (clientPacket) {
            WorkbenchNbtCodec.writeSceneCompact(tag, config);
        } else {
            WorkbenchNbtCodec.writeScene(tag, config);
            WorkbenchNbtCodec.writeSpawnedColliderPositions(tag, spawnedColliders);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.config = WorkbenchNbtCodec.readScene(tag);
        this.configRevision++;
        this.cachedShapeRevision = -1;
        this.cachedShapeProgress = Float.NaN;
        if (!clientPacket) {
            spawnedColliders.clear();
            spawnedColliders.addAll(WorkbenchNbtCodec.readSpawnedColliderPositions(tag));
            if (this.level instanceof ServerLevel sl) {
                syncServerAssetLeases(sl, this.config);
            }
        }
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        WorkbenchNbtCodec.writeScene(tag, config);
    }
}
