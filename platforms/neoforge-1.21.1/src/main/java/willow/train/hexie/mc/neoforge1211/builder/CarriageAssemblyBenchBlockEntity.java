package willow.train.hexie.mc.neoforge1211.builder;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPrefabBridge;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlockEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * MC 1.21.1 BlockEntity owning a live {@link CarriageAssemblyBench} state machine and persisting/syncing
 * its independent capture bounds, floor height ({@code 10..30}, default {@code 24}), carriage title,
 * lightweight {@link StorageMediaRef} (summary + SHA-256 hash ONLY — zero raw {@code .crh} bytes),
 * and conflict cells for Channel E wireframe &amp; red conflict overlay rendering.
 */
public final class CarriageAssemblyBenchBlockEntity extends BlockEntity {
    private static final Map<Level, Set<BlockPos>> LOADED_BENCHES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private CarriageAssemblyBench bench;
    // Snapshot changes only on successful insertion/extraction and chunk load.
    private ItemStack insertedStack = ItemStack.EMPTY;

    public CarriageAssemblyBenchBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeBuilderRegistries.CARRIAGE_ASSEMBLY_BENCH_BE.get(), pos, state);
        Direction facing = state.hasProperty(CarriageAssemblyBenchBlock.FACING)
                ? state.getValue(CarriageAssemblyBenchBlock.FACING) : Direction.NORTH;
        this.bench = new CarriageAssemblyBench(NeoForgeLevelBlockSpace.toCell(pos), NeoForgeLevelBlockSpace.toFace(facing));
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null) {
            LOADED_BENCHES.computeIfAbsent(level, l -> ConcurrentHashMap.newKeySet()).add(worldPosition.immutable());
        }
    }

    @Override
    public void setRemoved() {
        unregisterLoadedBench();
        super.setRemoved();
    }

    @Override
    public void onChunkUnloaded() {
        unregisterLoadedBench();
        super.onChunkUnloaded();
    }

    private void unregisterLoadedBench() {
        if (level != null) {
            Set<BlockPos> set = LOADED_BENCHES.get(level);
            if (set != null) {
                set.remove(worldPosition);
            }
        }
    }

    /**
     * Finds the nearest loaded bench in this level whose capture box contains {@code pos}.
     * Overlapping boxes at equal distance use the natural block position order.
     */
    public static Optional<CarriageAssemblyBenchBlockEntity> findContainingBench(Level level, BlockPos pos) {
        if (level == null || pos == null) return Optional.empty();
        Set<BlockPos> positions = LOADED_BENCHES.get(level);
        if (positions == null || positions.isEmpty()) return Optional.empty();
        CarriageAssemblyBenchBlockEntity nearest = null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        for (BlockPos benchPos : positions) {
            if (!level.isLoaded(benchPos)) continue;
            if (!(level.getBlockEntity(benchPos) instanceof CarriageAssemblyBenchBlockEntity be)) continue;
            if (be.isRemoved() || !be.containsInCaptureBox(pos)) continue;
            double distance = benchPos.distSqr(pos);
            if (nearest == null || distance < nearestDistance
                    || (distance == nearestDistance && benchPos.compareTo(nearest.getBlockPos()) < 0)) {
                nearest = be;
                nearestDistance = distance;
            }
        }
        return Optional.ofNullable(nearest);
    }

    /** Aligns newly placed standalone bogeys with the same bench selected for editing. */
    public static Optional<Direction.Axis> findContainingBenchAxis(Level level, BlockPos pos) {
        return findContainingBench(level, pos).map(CarriageAssemblyBenchBlockEntity::carriageAxis);
    }

    public boolean containsInCaptureBox(BlockPos pos) {
        Cell min = bench.boxMin();
        Cell max = bench.boxMax();
        return pos.getX() >= min.x() && pos.getX() <= max.x()
                && pos.getY() >= min.y() && pos.getY() <= max.y()
                && pos.getZ() >= min.z() && pos.getZ() <= max.z();
    }

    public Direction.Axis carriageAxis() {
        Face f = bench.benchFacing();
        return (f == Face.EAST || f == Face.WEST) ? Direction.Axis.X : Direction.Axis.Z;
    }

    public void setAxis(Level level, Direction.Axis targetAxis) {
        if (level == null || targetAxis == null || !targetAxis.isHorizontal()) return;
        BlockState state = getBlockState();
        if (!state.hasProperty(CarriageAssemblyBenchBlock.FACING)) return;
        Direction cur = state.getValue(CarriageAssemblyBenchBlock.FACING);
        if (cur.getAxis() == targetAxis) return;
        Direction next = targetAxis == Direction.Axis.X
                ? (cur == Direction.SOUTH ? Direction.WEST : Direction.EAST)
                : (cur == Direction.WEST ? Direction.SOUTH : Direction.NORTH);
        level.setBlock(worldPosition, state.setValue(CarriageAssemblyBenchBlock.FACING, next), Block.UPDATE_ALL);
    }

    /**
     * Aligns all non-head-mounted bogeys inside this bench's current capture box — both
     * {@link BogeyAttachmentPayload} entries stored in {@link BogeyAttachmentStore} (primary
     * arbitrary-block bogeys rendered via {@code WorldVisualEmitter}) and legacy
     * {@link StandaloneBogeyBlock} blocks — to match {@link #carriageAxis()}.
     */
    public int alignBogeysInBox(Level level) {
        if (level == null || level.isClientSide) return 0;
        Direction.Axis targetAxis = carriageAxis();
        boolean targetXAxis = targetAxis == Direction.Axis.X;
        Cell min = bench.boxMin();
        Cell max = bench.boxMax();
        int updated = 0;

        // 1. Primary attached bogeys persisted in BogeyAttachmentStore (CHUNK_BOGEYS)
        if (level instanceof ServerLevel sl) {
            int minCx = min.x() >> 4;
            int maxCx = max.x() >> 4;
            int minCz = min.z() >> 4;
            int maxCz = max.z() >> 4;
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    List<BogeyAttachmentPayload> entries = BogeyAttachmentStore.entriesInChunk(sl, cx, cz);
                    if (entries.isEmpty()) continue;
                    for (BogeyAttachmentPayload bp : entries) {
                        Cell c = bp.anchorCell();
                        if (c.x() < min.x() || c.x() > max.x()
                                || c.y() < min.y() || c.y() > max.y()
                                || c.z() < min.z() || c.z() > max.z()) {
                            continue;
                        }
                        if (bp.xAxis() == targetXAxis) continue;
                        BlockPos anchorPos = new BlockPos(c.x(), c.y(), c.z());
                        if (!sl.isLoaded(anchorPos)) continue;
                        BlockState anchorState = sl.getBlockState(anchorPos);
                        if (Crh2aHeadBlocks.owner(sl, anchorPos, anchorState) != null) {
                            continue;
                        }
                        BogeyAttachmentStore.upsert(sl, bp.withXAxis(targetXAxis));
                        updated++;
                    }
                }
            }
        }

        // 2. Standalone bogey blocks (non-head-mounted)
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = min.x(); x <= max.x(); x++) {
            for (int y = min.y(); y <= max.y(); y++) {
                for (int z = min.z(); z <= max.z(); z++) {
                    cursor.set(x, y, z);
                    if (!level.isLoaded(cursor)) continue;
                    BlockState bs = level.getBlockState(cursor);
                    if (!(bs.getBlock() instanceof StandaloneBogeyBlock)) continue;
                    if (bs.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)
                            && bs.getValue(StandaloneBogeyBlock.HEAD_MOUNTED)) {
                        continue;
                    }
                    if (bs.hasProperty(StandaloneBogeyBlock.HORIZONTAL_AXIS)
                            && bs.getValue(StandaloneBogeyBlock.HORIZONTAL_AXIS) != targetAxis) {
                        BlockState rotated = bs.setValue(StandaloneBogeyBlock.HORIZONTAL_AXIS, targetAxis);
                        level.setBlock(cursor, rotated, Block.UPDATE_ALL);
                        if (level.getBlockEntity(cursor) instanceof StandaloneBogeyBlockEntity bogeyBe) {
                            bogeyBe.notifyUpdate();
                        }
                        updated++;
                    }
                }
            }
        }
        return updated;
    }

    public CarriageAssemblyBench bench() { return bench; }

    public record FloppyOpResult(
            boolean success,
            String message,
            ItemStack floppy,
            int conflictCount,
            boolean requiresOverwriteConfirm) {
        public FloppyOpResult(boolean success, String message, ItemStack floppy) {
            this(success, message, floppy, 0, false);
        }

        public FloppyOpResult(boolean success, String message, ItemStack floppy, int conflictCount) {
            this(success, message, floppy, conflictCount, false);
        }
    }

    public ItemStack mirrorFloppyStack() {
        return insertedStack.copy();
    }

    /** Non-allocating read-only view of the inserted floppy for client tabletop rendering, or {@link ItemStack#EMPTY}. */
    public ItemStack insertedFloppyForRender() {
        return insertedStack;
    }

    /** Horizontal facing of this Assembly Bench block. */
    public Direction facing() {
        BlockState state = getBlockState();
        return state.hasProperty(CarriageAssemblyBenchBlock.FACING)
                ? state.getValue(CarriageAssemblyBenchBlock.FACING)
                : Direction.NORTH;
    }

    boolean matchesFloppy(ItemStack current) {
        return ItemStack.matches(current, insertedStack);
    }

    private static ItemStack shellOf(ItemStack source) {
        ItemStack shell = new ItemStack(NeoForgeBuilderRegistries.HARMONY_FLOPPY.get());
        if (source.has(DataComponents.CUSTOM_NAME)) shell.set(DataComponents.CUSTOM_NAME, source.get(DataComponents.CUSTOM_NAME));
        if (source.has(NeoForgeBuilderRegistries.MEDIA_STYLE.get())) {
            shell.set(NeoForgeBuilderRegistries.MEDIA_STYLE.get(), NeoForgeMediaItemCodec.style(source));
        }
        return shell;
    }

    public FloppyOpResult insertFloppyStack(Level level, ItemStack stack) {
        return insertFloppyStack(level, stack, false);
    }

    public FloppyOpResult insertFloppyStack(Level level, ItemStack stack, boolean allowOverwrite) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof HarmonyMediaItem mediaItem)) {
            return new FloppyOpResult(false, "Requires a Harmony Floppy", ItemStack.EMPTY);
        }
        if (mediaItem.mediaKind() != StorageMediaRef.MediaKind.FLOPPY) {
            return new FloppyOpResult(false,
                    "Assembly Bench accepts Harmony Floppy only (use Blueprint Table for Magneto-Optical Disc)",
                    ItemStack.EMPTY);
        }
        if (bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
            return new FloppyOpResult(false, "Bench already holds an active floppy", ItemStack.EMPTY);
        }
        Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
        if (storeOpt.isEmpty()) {
            return new FloppyOpResult(false, "Asset store unavailable", ItemStack.EMPTY);
        }
        ContentAssetStore assetStore = storeOpt.get();
        StorageMediaRef ref = mediaItem.readRef(stack);
        try {
            if (ref.isEmpty()) {
                boolean taggedPrefab = HarmonyMediaItem.hasPrefabSchematic(stack);
                Optional<StorageMediaRef> prefabOpt = CarriageFlowPrefabBridge.resolveIfPrefab(
                        stack, assetStore, HexieCore.bogeys(), HexieCore.couplers());
                if (prefabOpt.isPresent() && prefabOpt.get().isLoaded()) {
                    ref = prefabOpt.get();
                } else if (taggedPrefab) {
                    return new FloppyOpResult(false, "Invalid prefab carriage schematic", ItemStack.EMPTY);
                }
            }
            var res = bench.insertAndExpand(
                    ref, new NeoForgeLevelBlockSpace(level), assetStore, HexieCore.archives(), allowOverwrite);
            if (res.success()) {
                insertedStack = shellOf(stack);
                NeoForgeMediaItemCodec.write(insertedStack, bench.insertedFloppy().orElseThrow());
            }
            if (!res.requiresOverwriteConfirm()) {
                syncToClients();
            }
            return new FloppyOpResult(
                    res.success(),
                    res.message(),
                    res.success() ? mirrorFloppyStack() : ItemStack.EMPTY,
                    res.conflictingWorldCells().size(),
                    res.requiresOverwriteConfirm());
        } catch (IOException e) {
            return new FloppyOpResult(false, "Bench error: " + e.getMessage(), ItemStack.EMPTY);
        }
    }

    public FloppyOpResult insertConvertedFloppyRef(Level level, StorageMediaRef ref, boolean allowOverwrite) {
        if (ref == null || !ref.isLoaded() || ref.mediaKind() != StorageMediaRef.MediaKind.FLOPPY) {
            return new FloppyOpResult(false, "Requires a loaded Harmony Floppy reference", ItemStack.EMPTY);
        }
        if (bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
            return new FloppyOpResult(false, "Bench already holds an active floppy", ItemStack.EMPTY);
        }
        Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
        if (storeOpt.isEmpty()) {
            return new FloppyOpResult(false, "Asset store unavailable", ItemStack.EMPTY);
        }
        ContentAssetStore assetStore = storeOpt.get();
        try {
            var res = bench.insertAndExpand(
                    ref, new NeoForgeLevelBlockSpace(level), assetStore, HexieCore.archives(), allowOverwrite);
            if (res.success()) {
                insertedStack = new ItemStack(NeoForgeBuilderRegistries.HARMONY_FLOPPY.get());
                NeoForgeMediaItemCodec.write(insertedStack, bench.insertedFloppy().orElseThrow());
            }
            if (!res.requiresOverwriteConfirm()) {
                syncToClients();
            }
            return new FloppyOpResult(
                    res.success(),
                    res.message(),
                    res.success() ? mirrorFloppyStack() : ItemStack.EMPTY,
                    res.conflictingWorldCells().size(),
                    res.requiresOverwriteConfirm());
        } catch (IOException e) {
            return new FloppyOpResult(false, "Bench error: " + e.getMessage(), ItemStack.EMPTY);
        }
    }

    public FloppyOpResult extractFloppyStack(Level level, String authorName) {
        if (bench.slotState() != CarriageAssemblyBench.SlotState.LOADED_EDITING) {
            return new FloppyOpResult(false, "No active floppy inserted in Assembly Bench", ItemStack.EMPTY);
        }
        Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
        if (storeOpt.isEmpty()) {
            return new FloppyOpResult(false, "Asset store unavailable", ItemStack.EMPTY);
        }
        var res = bench.extractPackAndClear(
                new NeoForgeLevelBlockSpace(level),
                storeOpt.get(),
                HexieCore.archives(),
                HexieCore.couplers(),
                authorName,
                System.currentTimeMillis(),
                "3.0.0");
        if (res.success() && res.floppyRef() != null) {
            ItemStack out = shellOf(insertedStack);
            StorageMediaRef packed = res.floppyRef();
            if (packed.isEmpty()) {
                StorageMediaRef previous = NeoForgeMediaItemCodec.read(insertedStack, StorageMediaRef.MediaKind.FLOPPY);
                packed = StorageMediaRef.draft(previous.mediaKind(), bench.carriageTitle(), previous.author(), bench.trainName());
            }
            NeoForgeMediaItemCodec.write(out, packed);
            insertedStack = ItemStack.EMPTY;
            syncToClients();
            return new FloppyOpResult(true, res.message(), out);
        }
        syncToClients();
        return new FloppyOpResult(false, res.message(), ItemStack.EMPTY);
    }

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
            rebuilt.setTrainName(this.bench.trainName());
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
        tag.putString("TrainName", bench.trainName());
        tag.putString("SlotState", bench.slotState().name());
        bench.insertedFloppy().ifPresent(ref -> tag.put("InsertedFloppy", NeoForgeMediaItemCodec.writeTag(ref)));
        if (!insertedStack.isEmpty()) tag.put("FloppyShell", shellOf(insertedStack).save(registries));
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
        restored.setTrainName(tag.getString("TrainName"));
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
            if (!tag.contains("TrainName", Tag.TAG_STRING)) restored.setTrainName(ref.trainName());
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
        insertedStack = ItemStack.EMPTY;
        if (restored.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING && restored.insertedFloppy().isPresent()) {
            ItemStack shell = tag.contains("FloppyShell", Tag.TAG_COMPOUND)
                    ? ItemStack.parseOptional(registries, tag.getCompound("FloppyShell")) : ItemStack.EMPTY;
            insertedStack = shellOf(shell);
            NeoForgeMediaItemCodec.writeSummary(insertedStack, restored.insertedFloppy().get());
        }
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
