package willow.train.hexie.mc.forge1201.builder;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.forge1201.world.ForgeLevelBlockSpace;

/**
 * MC 1.20.1 BlockEntity owning a live {@link CarriageAssemblyBench} state machine and persisting/syncing
 * its independent capture bounds, floor height, title, lightweight {@link StorageMediaRef}, and conflict cells.
 */
public final class CarriageAssemblyBenchBlockEntity extends BlockEntity {
    private CarriageAssemblyBench bench;

    public CarriageAssemblyBenchBlockEntity(BlockPos pos, BlockState state) {
        super(ForgeBuilderRegistries.CARRIAGE_ASSEMBLY_BENCH_BE.get(), pos, state);
        Direction facing = state.hasProperty(CarriageAssemblyBenchBlock.FACING)
                ? state.getValue(CarriageAssemblyBenchBlock.FACING) : Direction.NORTH;
        this.bench = new CarriageAssemblyBench(ForgeLevelBlockSpace.toCell(pos), ForgeLevelBlockSpace.toFace(facing));
    }

    public CarriageAssemblyBench bench() {
        return bench;
    }

    public void syncToClients() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putInt("FloorHeight", bench.floorHeight());
        tag.putInt("WidthX", bench.widthX());
        tag.putInt("HeightY", bench.heightY());
        tag.putInt("LengthZ", bench.lengthZ());
        tag.putString("CarriageTitle", bench.carriageTitle());
        tag.putString("SlotState", bench.slotState().name());
        bench.insertedFloppy().ifPresent(ref -> tag.put("InsertedFloppy", ForgeMediaItemCodec.writeTag(ref)));
        List<Cell> conflicts = bench.lastConflicts();
        if (!conflicts.isEmpty()) {
            int[] packed = new int[conflicts.size() * 3];
            for (int i = 0; i < conflicts.size(); i++) {
                packed[i * 3] = conflicts.get(i).x();
                packed[i * 3 + 1] = conflicts.get(i).y();
                packed[i * 3 + 2] = conflicts.get(i).z();
            }
            tag.putIntArray("Conflicts", packed);
        }
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        Direction facing = getBlockState().hasProperty(CarriageAssemblyBenchBlock.FACING)
                ? getBlockState().getValue(CarriageAssemblyBenchBlock.FACING) : Direction.NORTH;
        CarriageAssemblyBench restored = new CarriageAssemblyBench(
                ForgeLevelBlockSpace.toCell(getBlockPos()), ForgeLevelBlockSpace.toFace(facing));
        if (tag.contains("FloorHeight")) {
            int fh = Math.max(CarriageAssemblyBench.MIN_FLOOR_HEIGHT,
                    Math.min(CarriageAssemblyBench.MAX_FLOOR_HEIGHT, tag.getInt("FloorHeight")));
            restored.setFloorHeight(fh);
        }
        if (tag.contains("WidthX") && tag.contains("HeightY") && tag.contains("LengthZ")) {
            int wx = Math.max(CarriageAssemblyBench.MIN_WIDTH_X, Math.min(CarriageAssemblyBench.MAX_WIDTH_X, tag.getInt("WidthX")));
            int hy = Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y, Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, tag.getInt("HeightY")));
            int lz = Math.max(CarriageAssemblyBench.MIN_LENGTH_Z, Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, tag.getInt("LengthZ")));
            restored.setCaptureBounds(wx, hy, lz);
        }
        restored.setCarriageTitle(tag.getString("CarriageTitle"));
        if (tag.contains("InsertedFloppy", CompoundTag.TAG_COMPOUND)) {
            StorageMediaRef ref = ForgeMediaItemCodec.readTag(
                    tag.getCompound("InsertedFloppy"), StorageMediaRef.MediaKind.FLOPPY);
            if ("LOADED_EDITING".equals(tag.getString("SlotState"))) {
                restored.insertEmptyFloppy(StorageMediaRef.empty(StorageMediaRef.MediaKind.FLOPPY));
                if (ref.isLoaded()) {
                    restored.setCarriageTitle(ref.title());
                }
            }
        }
        if (tag.contains("Conflicts")) {
            int[] packed = tag.getIntArray("Conflicts");
            List<Cell> list = new ArrayList<>(packed.length / 3);
            for (int i = 0; i + 2 < packed.length; i += 3) {
                list.add(new Cell(packed[i], packed[i + 1], packed[i + 2]));
            }
            restored.restoreConflictState(list);
        }
        this.bench = restored;
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
