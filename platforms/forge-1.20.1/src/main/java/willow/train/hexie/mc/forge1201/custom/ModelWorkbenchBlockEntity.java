package willow.train.hexie.mc.forge1201.custom;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.forge1201.base.HexieBlockEntity;

/**
 * BlockEntity holding the complete Model Workbench scene hierarchy, smooth door animation state,
 * and automatic cross-block {@link ModelWorkbenchColliderBlock} proxy management.
 */
public class ModelWorkbenchBlockEntity extends HexieBlockEntity {
    private static final ThreadLocal<Integer> INTERNAL_COLLIDER_MUTATION_DEPTH = ThreadLocal.withInitial(() -> 0);

    private SceneConfig config = SceneConfig.EMPTY;
    private final Set<BlockPos> spawnedColliders = new HashSet<>();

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
        super(ForgeCustomRegistries.MODEL_WORKBENCH_BE.get(), pos, state);
        this.open = state.hasProperty(ModelWorkbenchBlock.OPEN) && state.getValue(ModelWorkbenchBlock.OPEN);
        this.prevProgress = this.currProgress = this.open ? 1f : 0f;
    }

    public SceneConfig config() { return config; }

    public void setConfig(SceneConfig next) {
        SceneConfig safe = next == null ? SceneConfig.EMPTY : next;
        SceneConfig prev = this.config;
        this.config = safe;
        this.configRevision++;
        this.cachedShapeRevision = -1;
        this.cachedShapeProgress = Float.NaN;
        if (this.level instanceof ServerLevel sl) {
            FreePaintServerStore.onHashesApplied(prev.referencedAssetHashes(), safe.referencedAssetHashes());
            syncCrossBlockColliders(sl);
        }
        setChanged();
        notifyUpdate();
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
        VoxelShape shape = Shapes.empty();
        for (var b : SceneConfig.clipBoxesToCell(boxes, dx, dy, dz)) {
            shape = Shapes.or(shape, Shapes.box(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()));
        }
        return shape;
    }

    private record CellData(List<AABB> staticBoxes, List<AABB> doorBoxes) {}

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
        Map<BlockPos, CellData> desired = new HashMap<>();
        for (Cell c : config.spannedExternalCells()) {
            List<AABB> sb = toMcBoxes(SceneConfig.clipBoxesToCell(config.staticCollisionBoxes(), c.x(), c.y(), c.z()));
            List<AABB> db = toMcBoxes(SceneConfig.clipBoxesToCell(config.doorCollisionBoxes(0.0f), c.x(), c.y(), c.z()));
            if (!sb.isEmpty() || !db.isEmpty() || config.hasDoorRoots()) {
                desired.put(this.worldPosition.offset(c.x(), c.y(), c.z()), new CellData(sb, db));
            }
        }

        runInternalColliderMutation(() -> {
            var it = spawnedColliders.iterator();
            while (it.hasNext()) {
                BlockPos oldPos = it.next();
                if (!desired.containsKey(oldPos)) {
                    if (sl.isLoaded(oldPos)
                            && sl.getBlockEntity(oldPos) instanceof ModelWorkbenchColliderBlockEntity proxy
                            && this.worldPosition.equals(proxy.anchorPos())) {
                        sl.setBlock(oldPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                    it.remove();
                }
            }

            boolean isOpen = isDoorOpen();
            Block colliderBlock = ForgeCustomRegistries.MODEL_WORKBENCH_COLLIDER.get();
            for (var entry : desired.entrySet()) {
                BlockPos targetPos = entry.getKey();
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
                    proxy.configure(this.worldPosition, entry.getValue().staticBoxes(), entry.getValue().doorBoxes());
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
        Block colliderBlock = ForgeCustomRegistries.MODEL_WORKBENCH_COLLIDER.get();
        for (BlockPos pos : spawnedColliders) {
            if (!sl.isLoaded(pos)) continue;
            BlockState st = sl.getBlockState(pos);
            if (st.is(colliderBlock) && st.getValue(ModelWorkbenchColliderBlock.OPEN) != nextOpen) {
                sl.setBlock(pos, st.setValue(ModelWorkbenchColliderBlock.OPEN, nextOpen), Block.UPDATE_ALL);
            }
        }
    }

    public void removeAllCrossBlockColliders(ServerLevel sl) {
        Set<BlockPos> toRemove = new HashSet<>(spawnedColliders);
        for (Cell rel : config.spannedExternalCells()) {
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

    private static List<AABB> toMcBoxes(List<willow.train.hexie.base.spatial.model.AABB> coreBoxes) {
        List<AABB> out = new ArrayList<>(coreBoxes.size());
        for (var b : coreBoxes) out.add(new AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()));
        return out;
    }

    @Override
    protected void write(CompoundTag tag, boolean clientPacket) {
        super.write(tag, clientPacket);
        if (clientPacket) {
            WorkbenchNbtCodec.writeSceneCompact(tag, config);
        } else {
            WorkbenchNbtCodec.writeScene(tag, config);
            if (!spawnedColliders.isEmpty()) {
                ListTag list = new ListTag();
                for (BlockPos p : spawnedColliders) list.add(LongTag.valueOf(p.asLong()));
                tag.put("wb_colliders", list);
            }
        }
    }

    @Override
    protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        this.config = WorkbenchNbtCodec.readScene(tag);
        this.configRevision++;
        this.cachedShapeRevision = -1;
        this.cachedShapeProgress = Float.NaN;
        if (!clientPacket) {
            spawnedColliders.clear();
            if (tag.contains("wb_colliders", Tag.TAG_LIST)) {
                ListTag list = tag.getList("wb_colliders", Tag.TAG_LONG);
                for (int i = 0; i < list.size(); i++) {
                    spawnedColliders.add(BlockPos.of(((LongTag) list.get(i)).getAsLong()));
                }
            }
        }
    }
}
