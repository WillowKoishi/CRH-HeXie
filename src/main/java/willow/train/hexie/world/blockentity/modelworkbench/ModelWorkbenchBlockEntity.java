package willow.train.hexie.world.blockentity.modelworkbench;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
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
import willow.train.hexie.bridge.world.BlockEntityViews;
import willow.train.hexie.core.modelworkbench.CollisionBoxEntry;
import willow.train.hexie.core.modelworkbench.ModelWorkbenchConfig;
import willow.train.hexie.world.blockentity.base.HexieBlockEntity;
import willow.train.hexie.world.blocks.modelworkbench.ModelWorkbenchBlock;
import willow.train.hexie.world.blocks.modelworkbench.ModelWorkbenchColliderBlock;
import willow.train.hexie.world.registry.blocks.BlockInit;
import willow.train.hexie.world.registry.core.BlockEntitiesInit;

/**
 * BlockEntity holding the complete Model Workbench scene hierarchy, smooth door animation state,
 * and cross-block collision proxy tracking.
 */
public class ModelWorkbenchBlockEntity extends HexieBlockEntity
        implements BlockEntityViews.ModelWorkbenchBlockEntityView {

    private ModelWorkbenchConfig config = ModelWorkbenchConfig.EMPTY;
    private final Set<BlockPos> spawnedColliders = new HashSet<>();

    // Cached local anchor-cell shapes
    private long cachedShapeSig = Long.MIN_VALUE;
    private VoxelShape cachedClosedShape = Shapes.empty();
    private VoxelShape cachedOpenShape = Shapes.empty();
    private VoxelShape cachedSelectionShape = Shapes.empty();

    // Smooth door animation state (world + Create contraption driven)
    private boolean open;
    private boolean contraptionDriven;
    private float prevProgress;
    private float currProgress;
    private long lastAnimTick = Long.MIN_VALUE;
    private BlockState lastSyncedState;
    private boolean settled;

    public ModelWorkbenchBlockEntity(BlockPos pos, BlockState state) {
        super(BlockEntitiesInit.MODEL_WORKBENCH.get(), pos, state);
        this.open = state.hasProperty(ModelWorkbenchBlock.OPEN) && state.getValue(ModelWorkbenchBlock.OPEN);
        this.prevProgress = this.currProgress = this.open ? 1f : 0f;
    }

    @Override
    public ModelWorkbenchConfig config() {
        return config;
    }

    @Override
    public void setConfig(ModelWorkbenchConfig next) {
        this.config = next == null ? ModelWorkbenchConfig.EMPTY : next;
        this.cachedShapeSig = Long.MIN_VALUE;
        if (this.level instanceof ServerLevel sl) {
            syncCrossBlockColliders(sl);
        }
        setChanged();
        notifyUpdate();
    }

    @Override
    public boolean isDoorOpen() {
        BlockState st = getBlockState();
        return st.hasProperty(ModelWorkbenchBlock.OPEN) ? st.getValue(ModelWorkbenchBlock.OPEN) : open;
    }

    @Override
    public float doorProgress(float partialTick) {
        syncWorldAnimation();
        float t = Math.max(0f, Math.min(1f, partialTick));
        return prevProgress + (currProgress - prevProgress) * t;
    }

    @Override
    public void setCarriageDoorAnimation(boolean open, float previous, float current) {
        this.contraptionDriven = true;
        this.open = open;
        this.prevProgress = previous;
        this.currProgress = current;
    }

    @Override
    public void setBlockState(BlockState newState) {
        if (!contraptionDriven && level != null && newState != null && newState.hasProperty(ModelWorkbenchBlock.OPEN)) {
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
        if (contraptionDriven || level == null) return;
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
            if (open) currProgress = Math.min(1f, currProgress + step);
            else currProgress = Math.max(0f, currProgress - step);
            if (prevProgress == target && currProgress == target) break;
        }
    }

    public VoxelShape anchorCellCollisionShape(boolean doorOpen) {
        ensureShapes();
        return doorOpen ? cachedOpenShape : cachedClosedShape;
    }

    public VoxelShape anchorCellSelectionShape() {
        ensureShapes();
        return cachedSelectionShape;
    }

    private void ensureShapes() {
        long sig = config.collisionSignature();
        if (cachedShapeSig == sig) return;
        cachedShapeSig = sig;
        cachedClosedShape = buildCellShape(config.activeCollisionBoxes(false), 0, 0, 0);
        cachedOpenShape = buildCellShape(config.activeCollisionBoxes(true), 0, 0, 0);
        cachedSelectionShape = buildCellShape(config.allCollisionBoxesIncludingDoors(), 0, 0, 0);
    }

    /** Clips a list of anchor-relative collision boxes into the unit cell [dx..dx+1, dy..dy+1, dz..dz+1]. */
    public static VoxelShape buildCellShape(List<CollisionBoxEntry> boxes, int dx, int dy, int dz) {
        VoxelShape shape = Shapes.empty();
        for (var cb : boxes) {
            if (!cb.enabled()) continue;
            double x0 = Math.max(0.0, cb.minX() - dx);
            double y0 = Math.max(0.0, cb.minY() - dy);
            double z0 = Math.max(0.0, cb.minZ() - dz);
            double x1 = Math.min(1.0, cb.maxX() - dx);
            double y1 = Math.min(1.0, cb.maxY() - dy);
            double z1 = Math.min(1.0, cb.maxZ() - dz);
            if (x1 - x0 > 1e-4 && y1 - y0 > 1e-4 && z1 - z0 > 1e-4) {
                shape = Shapes.or(shape, Shapes.box(x0, y0, z0, x1, y1, z1));
            }
        }
        return shape;
    }

    private record CellData(List<AABB> staticBoxes, List<AABB> doorBoxes) {}

    /**
     * Synchronizes invisible cross-block {@link ModelWorkbenchColliderBlock} proxies in the world so
     * collision boxes spanning multiple blocks work seamlessly in both vanilla physics and Create contraptions.
     */
    public void syncCrossBlockColliders(ServerLevel sl) {
        Map<BlockPos, CellData> desired = new HashMap<>();

        collectClippedCells(config.staticCollisionBoxes(), true, desired);
        collectClippedCells(config.doorCollisionBoxes(), false, desired);
        desired.remove(this.worldPosition); // anchor cell handled directly by ModelWorkbenchBlock

        // Remove stale colliders no longer covered
        var it = spawnedColliders.iterator();
        while (it.hasNext()) {
            BlockPos oldPos = it.next();
            if (!desired.containsKey(oldPos)) {
                if (sl.getBlockEntity(oldPos) instanceof ModelWorkbenchColliderBlockEntity proxy
                        && this.worldPosition.equals(proxy.anchorPos())) {
                    sl.setBlock(oldPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                }
                it.remove();
            }
        }

        // Place or update covered cells
        boolean isOpen = isDoorOpen();
        Block colliderBlock = BlockInit.MODEL_WORKBENCH_COLLIDER.get();
        for (var entry : desired.entrySet()) {
            BlockPos targetPos = entry.getKey();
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
    }

    public void syncColliderOpenState(ServerLevel sl, boolean nextOpen) {
        Block colliderBlock = BlockInit.MODEL_WORKBENCH_COLLIDER.get();
        for (BlockPos pos : spawnedColliders) {
            BlockState st = sl.getBlockState(pos);
            if (st.is(colliderBlock) && st.getValue(ModelWorkbenchColliderBlock.OPEN) != nextOpen) {
                sl.setBlock(pos, st.setValue(ModelWorkbenchColliderBlock.OPEN, nextOpen), Block.UPDATE_ALL);
            }
        }
    }

    public void removeAllCrossBlockColliders(ServerLevel sl) {
        for (BlockPos pos : spawnedColliders) {
            if (sl.getBlockEntity(pos) instanceof ModelWorkbenchColliderBlockEntity proxy
                    && this.worldPosition.equals(proxy.anchorPos())) {
                sl.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
        spawnedColliders.clear();
    }

    public List<BlockPos> spawnedColliderOffsets() {
        var out = new ArrayList<BlockPos>(spawnedColliders.size());
        for (BlockPos p : spawnedColliders) {
            out.add(p.subtract(this.worldPosition));
        }
        return out;
    }

    private void collectClippedCells(List<CollisionBoxEntry> entries, boolean isStatic,
                                     Map<BlockPos, CellData> map) {
        for (var cb : entries) {
            if (!cb.enabled()) continue;
            int minDx = Math.max(-12, (int) Math.floor(cb.minX()));
            int minDy = Math.max(-12, (int) Math.floor(cb.minY()));
            int minDz = Math.max(-12, (int) Math.floor(cb.minZ()));
            int maxDx = Math.min(12, (int) Math.ceil(cb.maxX()) - 1);
            int maxDy = Math.min(12, (int) Math.ceil(cb.maxY()) - 1);
            int maxDz = Math.min(12, (int) Math.ceil(cb.maxZ()) - 1);
            for (int dx = minDx; dx <= maxDx; dx++) {
                for (int dy = minDy; dy <= maxDy; dy++) {
                    for (int dz = minDz; dz <= maxDz; dz++) {
                        double x0 = Math.max(0.0, cb.minX() - dx);
                        double y0 = Math.max(0.0, cb.minY() - dy);
                        double z0 = Math.max(0.0, cb.minZ() - dz);
                        double x1 = Math.min(1.0, cb.maxX() - dx);
                        double y1 = Math.min(1.0, cb.maxY() - dy);
                        double z1 = Math.min(1.0, cb.maxZ() - dz);
                        if (x1 - x0 <= 1e-4 || y1 - y0 <= 1e-4 || z1 - z0 <= 1e-4) continue;
                        BlockPos cellPos = this.worldPosition.offset(dx, dy, dz);
                        AABB clipped = new AABB(x0, y0, z0, x1, y1, z1);
                        CellData cd = map.computeIfAbsent(cellPos, k -> new CellData(new ArrayList<>(), new ArrayList<>()));
                        if (isStatic) cd.staticBoxes().add(clipped);
                        else cd.doorBoxes().add(clipped);
                    }
                }
            }
        }
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        config.writeNbt(tag);
        if (!clientPacket && !spawnedColliders.isEmpty()) {
            ListTag list = new ListTag();
            for (BlockPos p : spawnedColliders) {
                list.add(LongTag.valueOf(p.asLong()));
            }
            tag.put("wb_colliders", list);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.config = ModelWorkbenchConfig.readNbt(tag);
        this.cachedShapeSig = Long.MIN_VALUE;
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
