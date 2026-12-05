package willow.train.hexie.world.blockentity.modelworkbench;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.world.BlockEntityViews;
import willow.train.hexie.world.blockentity.base.HexieBlockEntity;
import willow.train.hexie.world.registry.core.BlockEntitiesInit;

/**
 * Stores the clipped cell-local static & door collision boxes for a single cross-block collision proxy cell,
 * plus a back-reference to its anchor {@link ModelWorkbenchBlockEntity}.
 */
public class ModelWorkbenchColliderBlockEntity extends HexieBlockEntity
        implements BlockEntityViews.ModelWorkbenchColliderBlockEntityView {

    private BlockPos anchorPos;
    private List<AABB> staticBoxes = List.of();
    private List<AABB> doorBoxes = List.of();

    private VoxelShape cachedClosedShape;
    private VoxelShape cachedOpenShape;

    public ModelWorkbenchColliderBlockEntity(BlockPos pos, BlockState state) {
        super(BlockEntitiesInit.MODEL_WORKBENCH_COLLIDER.get(), pos, state);
    }

    @Override
    public BlockPos anchorPos() {
        return anchorPos;
    }

    public boolean hasDoorBoxes() {
        return !doorBoxes.isEmpty();
    }

    public void configure(BlockPos anchor, List<AABB> staticCellBoxes, List<AABB> doorCellBoxes) {
        this.anchorPos = anchor != null ? anchor.immutable() : null;
        this.staticBoxes = staticCellBoxes == null ? List.of() : List.copyOf(staticCellBoxes);
        this.doorBoxes = doorCellBoxes == null ? List.of() : List.copyOf(doorCellBoxes);
        this.cachedClosedShape = null;
        this.cachedOpenShape = null;
        setChanged();
        notifyUpdate();
    }

    public VoxelShape collisionShape(boolean open) {
        if (open) {
            if (cachedOpenShape == null) {
                cachedOpenShape = combine(staticBoxes, List.of());
            }
            return cachedOpenShape;
        } else {
            if (cachedClosedShape == null) {
                cachedClosedShape = combine(staticBoxes, doorBoxes);
            }
            return cachedClosedShape;
        }
    }

    private static VoxelShape combine(List<AABB> a, List<AABB> b) {
        VoxelShape s = Shapes.empty();
        for (AABB box : a) s = Shapes.or(s, Shapes.create(box));
        for (AABB box : b) s = Shapes.or(s, Shapes.create(box));
        return s;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        if (anchorPos != null) {
            tag.putLong("wb_anchor", anchorPos.asLong());
        }
        writeAabbList(tag, "wb_sb", staticBoxes);
        writeAabbList(tag, "wb_db", doorBoxes);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        anchorPos = tag.contains("wb_anchor") ? BlockPos.of(tag.getLong("wb_anchor")) : null;
        staticBoxes = readAabbList(tag, "wb_sb");
        doorBoxes = readAabbList(tag, "wb_db");
        cachedClosedShape = null;
        cachedOpenShape = null;
    }

    private static void writeAabbList(CompoundTag tag, String key, List<AABB> boxes) {
        if (boxes.isEmpty()) return;
        ListTag list = new ListTag();
        for (AABB b : boxes) {
            CompoundTag bt = new CompoundTag();
            bt.putFloat("x0", (float) b.minX); bt.putFloat("y0", (float) b.minY); bt.putFloat("z0", (float) b.minZ);
            bt.putFloat("x1", (float) b.maxX); bt.putFloat("y1", (float) b.maxY); bt.putFloat("z1", (float) b.maxZ);
            list.add(bt);
        }
        tag.put(key, list);
    }

    private static List<AABB> readAabbList(CompoundTag tag, String key) {
        if (!tag.contains(key, Tag.TAG_LIST)) return List.of();
        ListTag list = tag.getList(key, Tag.TAG_COMPOUND);
        var out = new ArrayList<AABB>(list.size());
        for (int i = 0; i < list.size(); i++) {
            CompoundTag bt = list.getCompound(i);
            out.add(new AABB(
                    bt.getFloat("x0"), bt.getFloat("y0"), bt.getFloat("z0"),
                    bt.getFloat("x1"), bt.getFloat("y1"), bt.getFloat("z1")));
        }
        return out;
    }
}
