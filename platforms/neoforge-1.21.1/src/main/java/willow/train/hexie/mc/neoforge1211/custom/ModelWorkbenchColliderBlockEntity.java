package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.workbench.WorkbenchColliderPlanner;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 cross-block collision proxy BlockEntity backed by pure-relative `:core`
 * {@link WorkbenchColliderCellData} and {@link WorkbenchColliderPlanner}.
 *
 * <p>Preserves 100% original world BE NBT keys ({@code wb_anchor}, {@code wb_sb}, {@code wb_db})
 * via {@link WorkbenchNbtCodec}, converting {@code anchorPos - cellPos <-> anchorOffset} cleanly
 * with zero invented NBT keys.
 */
public class ModelWorkbenchColliderBlockEntity extends HexieBlockEntity {
    private WorkbenchColliderCellData cellData = WorkbenchColliderCellData.EMPTY;
    private VoxelShape cachedClosedShape;
    private VoxelShape cachedOpenShape;
    private int cachedAnchorRevision = -1;
    private float cachedAnchorProgress = Float.NaN;
    private VoxelShape cachedDynamicShape;

    public ModelWorkbenchColliderBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.MODEL_WORKBENCH_COLLIDER_BE.get(), pos, state);
    }

    public WorkbenchColliderCellData cellData() {
        return cellData;
    }

    @Nullable
    public BlockPos anchorPos() {
        return WorkbenchColliderPlanner.resolveAnchorCell(
                        NeoForgeLevelBlockSpace.toCell(this.worldPosition), this.cellData)
                .map(NeoForgeLevelBlockSpace::toBlockPos)
                .orElse(null);
    }

    public boolean hasDoorBoxes() {
        return cellData.hasDoorBoxes();
    }

    public void configure(WorkbenchColliderCellData nextData) {
        this.cellData = nextData == null ? WorkbenchColliderCellData.EMPTY : nextData;
        this.cachedClosedShape = null;
        this.cachedOpenShape = null;
        this.cachedDynamicShape = null;
        this.cachedAnchorRevision = -1;
        this.cachedAnchorProgress = Float.NaN;
        setChanged();
        notifyUpdate();
    }

    public void configure(@Nullable BlockPos anchor, List<AABB> staticCellBoxes, List<AABB> doorCellBoxes) {
        Optional<Cell> anchorOffset = anchor == null
                ? Optional.empty()
                : Optional.of(WorkbenchColliderPlanner.relativeAnchorOffset(
                        NeoForgeLevelBlockSpace.toCell(anchor),
                        NeoForgeLevelBlockSpace.toCell(this.worldPosition)));
        configure(new WorkbenchColliderCellData(
                anchorOffset,
                toCoreBoxes(staticCellBoxes),
                toCoreBoxes(doorCellBoxes)));
    }

    public VoxelShape collisionShape(boolean open) {
        if (open) {
            if (cachedOpenShape == null) {
                cachedOpenShape = toVoxelShape(WorkbenchColliderPlanner.activeBoxes(cellData, true));
            }
            return cachedOpenShape;
        }
        if (cachedClosedShape == null) {
            cachedClosedShape = toVoxelShape(WorkbenchColliderPlanner.activeBoxes(cellData, false));
        }
        return cachedClosedShape;
    }

    /**
     * Live cell-local collision &amp; selection shape: when the owning {@link ModelWorkbenchBlockEntity}
     * is loaded, clips {@code anchor.config().activeCollisionBoxes(anchor.currentDoorProgress())} to this
     * proxy cell (with O(1) revision+progress caching) so door boxes move dynamically with the door leaf
     * and leave opened doorways completely empty. Falls back to saved proxy boxes when anchor is unloaded.
     */
    public VoxelShape dynamicShape(BlockGetter level, boolean fallbackOpen) {
        BlockPos anchor = anchorPos();
        if (anchor != null && !anchor.equals(this.worldPosition)
                && (!(level instanceof LevelReader lr) || lr.isAreaLoaded(anchor, 0))
                && level.getBlockEntity(anchor) instanceof ModelWorkbenchBlockEntity anchorBe) {
            int rev = anchorBe.configRevision();
            float progress = anchorBe.currentDoorProgress();
            if (cachedDynamicShape != null
                    && cachedAnchorRevision == rev
                    && Float.compare(cachedAnchorProgress, progress) == 0) {
                return cachedDynamicShape;
            }
            int dx = this.worldPosition.getX() - anchor.getX();
            int dy = this.worldPosition.getY() - anchor.getY();
            int dz = this.worldPosition.getZ() - anchor.getZ();
            cachedDynamicShape = ModelWorkbenchBlockEntity.buildCellShape(
                    anchorBe.config().activeCollisionBoxes(progress), dx, dy, dz);
            cachedAnchorRevision = rev;
            cachedAnchorProgress = progress;
            return cachedDynamicShape;
        }
        return collisionShape(fallbackOpen);
    }

    /**
     * Outline / ray-pick shape fallback when anchor BE is unavailable: includes saved static and door boxes.
     */
    public VoxelShape selectionShape() {
        return collisionShape(false);
    }

    private static VoxelShape toVoxelShape(List<willow.train.hexie.base.spatial.model.AABB> boxes) {
        VoxelShape s = Shapes.empty();
        for (willow.train.hexie.base.spatial.model.AABB box : boxes) {
            s = Shapes.or(s, Shapes.create(new AABB(
                    box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())));
        }
        return s;
    }

    private static List<willow.train.hexie.base.spatial.model.AABB> toCoreBoxes(List<AABB> boxes) {
        if (boxes == null || boxes.isEmpty()) return List.of();
        List<willow.train.hexie.base.spatial.model.AABB> out = new ArrayList<>(boxes.size());
        for (AABB b : boxes) {
            out.add(new willow.train.hexie.base.spatial.model.AABB(
                    b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ));
        }
        return out;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        WorkbenchNbtCodec.writeColliderCellData(tag, this.cellData, this.worldPosition);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.cellData = WorkbenchNbtCodec.readColliderCellData(tag, this.worldPosition);
        this.cachedClosedShape = null;
        this.cachedOpenShape = null;
        this.cachedDynamicShape = null;
        this.cachedAnchorRevision = -1;
        this.cachedAnchorProgress = Float.NaN;
    }
}
