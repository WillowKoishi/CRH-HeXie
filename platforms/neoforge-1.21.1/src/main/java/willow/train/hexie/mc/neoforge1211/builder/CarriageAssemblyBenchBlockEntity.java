package willow.train.hexie.mc.neoforge1211.builder;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * MC 1.21.1 BlockEntity owning a live {@link CarriageAssemblyBench} state machine and persisting/syncing
 * its independent capture bounds, floor height ({@code 10..30}, default {@code 24}), carriage title,
 * lightweight {@link StorageMediaRef} (summary + SHA-256 hash ONLY — zero raw {@code .crh} bytes),
 * and conflict cells for Channel E wireframe &amp; red conflict overlay rendering.
 */
public final class CarriageAssemblyBenchBlockEntity extends BlockEntity {
    private CarriageAssemblyBench bench;

    public CarriageAssemblyBenchBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeBuilderRegistries.CARRIAGE_ASSEMBLY_BENCH_BE.get(), pos, state);
        Direction facing = state.hasProperty(CarriageAssemblyBenchBlock.FACING)
                ? state.getValue(CarriageAssemblyBenchBlock.FACING) : Direction.NORTH;
        this.bench = new CarriageAssemblyBench(NeoForgeLevelBlockSpace.toCell(pos), NeoForgeLevelBlockSpace.toFace(facing));
    }

    public CarriageAssemblyBench bench() { return bench; }

    public void syncToClients() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    public void setBlockState(BlockState state) {
        super.setBlockState(state);
        if (this.bench == null) return;
        Direction facing = state.hasProperty(CarriageAssemblyBenchBlock.FACING)
                ? state.getValue(CarriageAssemblyBenchBlock.FACING) : Direction.NORTH;
        Face newFace = NeoForgeLevelBlockSpace.toFace(facing);
        if (newFace != this.bench.benchFacing()) {
            CarriageAssemblyBench rebuilt = new CarriageAssemblyBench(
                    NeoForgeLevelBlockSpace.toCell(getBlockPos()), newFace);
            rebuilt.setFloorHeight(this.bench.floorHeight());
            rebuilt.setCaptureBounds(this.bench.widthX(), this.bench.heightY(), this.bench.lengthZ());
            rebuilt.setCarriageTitle(this.bench.carriageTitle());
            rebuilt.restoreSlotState(this.bench.insertedFloppy().orElse(null), this.bench.slotState());
            if (!this.bench.lastConflicts().isEmpty()) {
                rebuilt.restoreConflictState(this.bench.lastConflicts());
            }
            this.bench = rebuilt;
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("FloorHeight", bench.floorHeight());
        tag.putInt("WidthX", bench.widthX());
        tag.putInt("HeightY", bench.heightY());
        tag.putInt("LengthZ", bench.lengthZ());
        tag.putString("CarriageTitle", bench.carriageTitle());
        tag.putString("SlotState", bench.slotState().name());
        bench.insertedFloppy().ifPresent(ref -> tag.put("InsertedFloppy", NeoForgeMediaItemCodec.writeTag(ref)));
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
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        Direction facing = getBlockState().hasProperty(CarriageAssemblyBenchBlock.FACING)
                ? getBlockState().getValue(CarriageAssemblyBenchBlock.FACING) : Direction.NORTH;
        CarriageAssemblyBench restored = new CarriageAssemblyBench(
                NeoForgeLevelBlockSpace.toCell(getBlockPos()), NeoForgeLevelBlockSpace.toFace(facing));
        if (tag.contains("FloorHeight", Tag.TAG_ANY_NUMERIC)) {
            restored.setFloorHeight(Math.max(CarriageAssemblyBench.MIN_FLOOR_HEIGHT,
                    Math.min(CarriageAssemblyBench.MAX_FLOOR_HEIGHT, tag.getInt("FloorHeight"))));
        }
        if (tag.contains("WidthX", Tag.TAG_ANY_NUMERIC)
                && tag.contains("HeightY", Tag.TAG_ANY_NUMERIC)
                && tag.contains("LengthZ", Tag.TAG_ANY_NUMERIC)) {
            restored.setCaptureBounds(
                    Math.max(CarriageAssemblyBench.MIN_WIDTH_X, Math.min(CarriageAssemblyBench.MAX_WIDTH_X, tag.getInt("WidthX"))),
                    Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y, Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, tag.getInt("HeightY"))),
                    Math.max(CarriageAssemblyBench.MIN_LENGTH_Z, Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, tag.getInt("LengthZ"))));
        }
        if (tag.contains("CarriageTitle", Tag.TAG_STRING)) {
            restored.setCarriageTitle(tag.getString("CarriageTitle"));
        }
        CarriageAssemblyBench.SlotState parsedState = CarriageAssemblyBench.SlotState.EMPTY;
        if (tag.contains("SlotState", Tag.TAG_STRING)) {
            try {
                parsedState = CarriageAssemblyBench.SlotState.valueOf(tag.getString("SlotState"));
            } catch (IllegalArgumentException ex) {
                HexieNeoForgeMod.LOGGER.debug("Unknown bench SlotState '{}', defaulting to EMPTY", tag.getString("SlotState"), ex);
            }
        }
        if (tag.contains("InsertedFloppy", Tag.TAG_COMPOUND)) {
            StorageMediaRef ref = NeoForgeMediaItemCodec.readTag(
                    tag.getCompound("InsertedFloppy"), StorageMediaRef.MediaKind.FLOPPY);
            restored.restoreSlotState(ref, parsedState);
            if (ref.isLoaded() && restored.carriageTitle().isBlank()) {
                restored.setCarriageTitle(ref.title());
            }
        } else if (parsedState != CarriageAssemblyBench.SlotState.EMPTY) {
            restored.restoreSlotState(null, parsedState);
        }
        if (tag.contains("Conflicts", Tag.TAG_INT_ARRAY)) {
            int[] packed = tag.getIntArray("Conflicts");
            List<Cell> list = new ArrayList<>(packed.length / 3);
            for (int i = 0; i + 2 < packed.length; i += 3) {
                list.add(new Cell(packed[i], packed[i + 1], packed[i + 2]));
            }
            restored.restoreConflictState(list);
        } else if (restored.slotState() == CarriageAssemblyBench.SlotState.CONFLICT_BLOCKED) {
            restored.clearConflicts();
        }
        this.bench = restored;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveCustomOnly(registries);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
