package willow.train.hexie.mc.neoforge1211.custom;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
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
    }
}
