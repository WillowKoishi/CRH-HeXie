package willow.train.hexie.mc.neoforge1211.builder;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.carrier.RackCargo;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPrefabBridge;
import willow.train.hexie.mc.neoforge1211.packs.blocks.Crh2aHeadBlocks;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlockEntity;
import willow.train.hexie.mc.neoforge1211.world.LegacySnapshotMigrationHook;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * MC 1.21.1 BlockEntity owning a live {@link CarriageAssemblyBench} state machine and persisting/syncing
 * its independent capture bounds, floor height ({@code 10..30}, default {@code 24}), carriage title,
 * lightweight {@link StorageMediaRef} (summary + SHA-256 hash ONLY — zero raw {@code .crh} bytes),
 * and conflict cells for Channel E wireframe &amp; red conflict overlay rendering.
 */
public final class CarriageAssemblyBenchBlockEntity extends BlockEntity {
    private static final String EXPLICIT_FLOOR = "FloorHeightExplicit";
    private static final String FALLBACK_GEAR = "FallbackRunningGearV1";
    private static final Map<Level, Set<BlockPos>> LOADED_BENCHES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final int VOID_HELPER_SET_FLAGS =
            Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    private CarriageAssemblyBench bench;
    // Snapshot changes only on successful insertion/extraction and chunk load.
    private ItemStack insertedStack = ItemStack.EMPTY;
    // Transient server-side set of void-helper block positions managed by this bench.
    private final Set<BlockPos> activeVoidHelpers = new LinkedHashSet<>();

    public CarriageAssemblyBenchBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeBuilderRegistries.CARRIAGE_ASSEMBLY_BENCH_BE.get(), pos, state);
        this.bench = new CarriageAssemblyBench(NeoForgeLevelBlockSpace.toCell(pos), benchFacing(state));
    }

    private static Face benchFacing(BlockState state) {
        return NeoForgeLevelBlockSpace.toFace(state.getOptionalValue(CarriageAssemblyBenchBlock.FACING)
                .orElse(Direction.NORTH));
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null) {
            LOADED_BENCHES.computeIfAbsent(level, l -> ConcurrentHashMap.newKeySet()).add(worldPosition.immutable());
            if (level instanceof ServerLevel sl && CarriageAssemblyBenchBlock.isLegacy(getBlockState())) {
                scheduleLegacyUpgrade(sl);
            }
        }
    }

    void scheduleLegacyUpgrade(ServerLevel level) {
        if (level == null || isRemoved()) return;
        BlockPos immutable = worldPosition.immutable();
        level.getServer().execute(() -> tryUpgradeLegacyBenchAt(level, immutable));
    }

    static void tryUpgradeLegacyBenchAt(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.isLoaded(pos)) return;
        if (level.getBlockEntity(pos) instanceof CarriageAssemblyBenchBlockEntity be) {
            be.tryUpgradeLegacyBench(level);
        }
    }

    boolean tryUpgradeLegacyBench(ServerLevel level) {
        if (level == null || isRemoved() || !level.isLoaded(worldPosition)) return false;
        BlockState state = level.getBlockState(worldPosition);
        if (!state.is(NeoForgeBuilderRegistries.CARRIAGE_ASSEMBLY_BENCH.get())
                || !CarriageAssemblyBenchBlock.isLegacy(state)) {
            return false;
        }
        Direction facing = state.getValue(CarriageAssemblyBenchBlock.FACING);
        BlockPos secondary = CarriageAssemblyBenchBlock.secondaryPos(worldPosition, facing);
        if (!level.isInWorldBounds(secondary)
                || !level.isLoaded(secondary)
                || !level.getWorldBorder().isWithinBounds(secondary)
                || containsInCaptureBox(secondary)) {
            return false;
        }
        BlockState neighbor = level.getBlockState(secondary);
        if (!CarriageAssemblyBenchBlock.canAutoClaimForLegacy(neighbor)) {
            return false;
        }
        BlockState primaryState = state.setValue(
                CarriageAssemblyBenchBlock.PART, CarriageAssemblyBenchBlock.BenchPart.PRIMARY);
        BlockState secondaryState = state.setValue(
                CarriageAssemblyBenchBlock.PART, CarriageAssemblyBenchBlock.BenchPart.SECONDARY);
        CarriageAssemblyBenchBlock.runSuppressingPartnerUpdates(() -> {
            level.setBlock(worldPosition, primaryState, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            level.setBlock(secondary, secondaryState, Block.UPDATE_ALL | Block.UPDATE_KNOWN_SHAPE);
        });
        return true;
    }

    public Optional<BlockPos> secondaryPos() {
        BlockState state = getBlockState();
        if (!CarriageAssemblyBenchBlock.isPrimary(state)) {
            return Optional.empty();
        }
        return Optional.of(CarriageAssemblyBenchBlock.secondaryPos(worldPosition, facing()));
    }

    public boolean occupiesPos(BlockPos pos) {
        if (pos == null) return false;
        if (worldPosition.equals(pos)) return true;
        return secondaryPos().map(pos::equals).orElse(false);
    }

    boolean wouldOverlapBench(Face targetFacing, int w, int h, int l, int ox, int oy, int oz) {
        if (bench.wouldContainBenchPos(targetFacing, w, h, l, ox, oy, oz)) {
            return true;
        }
        BlockState state = getBlockState();
        if (CarriageAssemblyBenchBlock.isLegacy(state)) {
            return false;
        }
        Face resolved = (targetFacing == null || targetFacing == Face.UP || targetFacing == Face.DOWN)
                ? bench.benchFacing() : targetFacing;
        Direction dir = NeoForgeLevelBlockSpace.toDirection(resolved);
        BlockPos secondary = CarriageAssemblyBenchBlock.secondaryPos(worldPosition, dir);
        return wouldBoxContain(resolved, w, h, l, ox, oy, oz, secondary);
    }

    private boolean wouldBoxContain(Face resolvedFacing, int w, int h, int l, int ox, int oy, int oz, BlockPos pos) {
        if (bench.wouldContainBenchPos(resolvedFacing, w, h, l, ox, oy, oz)) {
            return true;
        }
        CarriageAssemblyBench probe = new CarriageAssemblyBench(bench.benchPos(), resolvedFacing);
        probe.setCaptureBounds(w, h, l);
        probe.setCaptureOffset(ox, oy, oz);
        Cell min = probe.boxMin();
        Cell max = probe.boxMax();
        return pos.getX() >= min.x() && pos.getX() <= max.x()
                && pos.getY() >= min.y() && pos.getY() <= max.y()
                && pos.getZ() >= min.z() && pos.getZ() <= max.z();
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

    public boolean isInLayer1(BlockPos pos) {
        if (pos == null) return false;
        Cell min = bench.boxMin();
        Cell max = bench.boxMax();
        return pos.getY() == min.y() + 1
                && pos.getX() >= min.x() && pos.getX() <= max.x()
                && pos.getZ() >= min.z() && pos.getZ() <= max.z();
    }

    /**
     * Captures any existing {@link BenchVoidHelperBlock} positions on the current {@code ly = 1} layer
     * into {@link #activeVoidHelpers} before bounds/offset/axis changes so reload-persisted helpers are
     * cleanly removed during the subsequent {@link #reconcileVoidHelpers(Level)} diff.
     */
    public void snapshotVoidHelpersBeforeGeometryChange(Level level) {
        if (level == null || level.isClientSide) return;
        Block helperBlock = NeoForgeBuilderRegistries.BENCH_VOID_HELPER.get();
        Cell min = bench.boxMin();
        Cell max = bench.boxMax();
        int layerY = min.y() + 1;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = min.x(); x <= max.x(); x++) {
            for (int z = min.z(); z <= max.z(); z++) {
                cursor.set(x, layerY, z);
                if (!level.isInWorldBounds(cursor) || !level.isLoaded(cursor)) continue;
                if (level.getBlockState(cursor).is(helperBlock)) {
                    activeVoidHelpers.add(cursor.immutable());
                }
            }
        }
    }

    public void reconcileVoidHelpers(Level level) {
        reconcileVoidHelpers(level, true);
    }

    public void reconcileVoidHelpers(Level level, boolean syncIfChanged) {
        if (level == null || level.isClientSide) return;
        Block helperBlock = NeoForgeBuilderRegistries.BENCH_VOID_HELPER.get();
        Cell min = bench.boxMin();
        Cell max = bench.boxMax();
        int layerY = min.y() + 1;

        boolean hasRealBlockOnLayer1 = false;
        Set<BlockPos> foundExistingOnLayer1 = new LinkedHashSet<>();
        Set<BlockPos> candidates = new LinkedHashSet<>();
        BlockPos secondary = secondaryPos().orElse(null);
        for (int x = min.x(); x <= max.x(); x++) {
            for (int z = min.z(); z <= max.z(); z++) {
                BlockPos p = new BlockPos(x, layerY, z);
                if (p.equals(worldPosition) || p.equals(secondary) || !level.isInWorldBounds(p) || !level.isLoaded(p)) continue;
                BlockState bs = level.getBlockState(p);
                if (bs.is(helperBlock)) {
                    foundExistingOnLayer1.add(p);
                    candidates.add(p);
                } else if (bs.isAir()) {
                    candidates.add(p);
                } else {
                    hasRealBlockOnLayer1 = true;
                }
            }
        }

        Set<BlockPos> desiredHelpers = (hasRealBlockOnLayer1 || isRemoved()) ? Set.of() : candidates;
        Set<BlockPos> existingToCheck = new LinkedHashSet<>(activeVoidHelpers);
        existingToCheck.addAll(foundExistingOnLayer1);

        boolean nextActive = !desiredHelpers.isEmpty();
        boolean changedActive = bench.voidHelperActive() != nextActive;
        bench.setVoidHelperActive(nextActive);

        BlockState helperState = helperBlock.defaultBlockState();
        BlockState airState = Blocks.AIR.defaultBlockState();
        BenchVoidHelperBlock.runSuppressingOnRemove(() -> {
            for (BlockPos oldPos : existingToCheck) {
                if (desiredHelpers.contains(oldPos)) continue;
                if (!level.isInWorldBounds(oldPos) || !level.isLoaded(oldPos)) continue;
                if (!level.getBlockState(oldPos).is(helperBlock)) continue;
                if (isClaimedByOtherActiveBench(level, oldPos)) continue;
                level.setBlock(oldPos, airState, VOID_HELPER_SET_FLAGS);
            }
            for (BlockPos newPos : desiredHelpers) {
                if (!level.isInWorldBounds(newPos) || !level.isLoaded(newPos)) continue;
                if (level.getBlockState(newPos).isAir()) {
                    level.setBlock(newPos, helperState, VOID_HELPER_SET_FLAGS);
                }
            }
        });

        activeVoidHelpers.clear();
        activeVoidHelpers.addAll(desiredHelpers);
        if (changedActive && syncIfChanged) {
            syncToClients();
        }
    }

    public void clearAllVoidHelpers(Level level) {
        if (level == null || level.isClientSide) return;
        snapshotVoidHelpersBeforeGeometryChange(level);
        bench.setVoidHelperActive(false);
        Block helperBlock = NeoForgeBuilderRegistries.BENCH_VOID_HELPER.get();
        BlockState airState = Blocks.AIR.defaultBlockState();
        BenchVoidHelperBlock.runSuppressingOnRemove(() -> {
            for (BlockPos oldPos : activeVoidHelpers) {
                if (!level.isInWorldBounds(oldPos) || !level.isLoaded(oldPos)) continue;
                if (!level.getBlockState(oldPos).is(helperBlock)) continue;
                if (isClaimedByOtherActiveBench(level, oldPos)) continue;
                level.setBlock(oldPos, airState, VOID_HELPER_SET_FLAGS);
            }
        });
        activeVoidHelpers.clear();
    }

    private boolean isClaimedByOtherActiveBench(Level level, BlockPos pos) {
        Set<BlockPos> positions = LOADED_BENCHES.get(level);
        if (positions == null || positions.isEmpty()) return false;
        for (BlockPos otherPos : positions) {
            if (otherPos.equals(worldPosition) || !level.isLoaded(otherPos)) continue;
            if (!(level.getBlockEntity(otherPos) instanceof CarriageAssemblyBenchBlockEntity other)) continue;
            if (other.isRemoved()) continue;
            if (other.bench.voidHelperActive() && other.isInLayer1(pos)) {
                return true;
            }
        }
        return false;
    }

    public static void onRealBlockPlaced(Level level, BlockPos pos) {
        reconcileBenchesAt(level, pos);
    }

    public static void reconcileBenchesAt(Level level, BlockPos pos) {
        if (level == null || level.isClientSide || pos == null) return;
        Set<BlockPos> positions = LOADED_BENCHES.get(level);
        if (positions == null || positions.isEmpty()) return;
        for (BlockPos benchPos : new ArrayList<>(positions)) {
            if (!level.isLoaded(benchPos)) continue;
            if (!(level.getBlockEntity(benchPos) instanceof CarriageAssemblyBenchBlockEntity be)) continue;
            if (be.isRemoved() || !be.isInLayer1(pos)) continue;
            be.reconcileVoidHelpers(level);
        }
    }

    public static void scheduleReconcileForAffectedBenches(Level level, BlockPos pos) {
        if (level == null || level.isClientSide || pos == null) return;
        if (level instanceof ServerLevel sl) {
            BlockPos immutable = pos.immutable();
            sl.getServer().execute(() -> reconcileBenchesAt(sl, immutable));
        } else {
            reconcileBenchesAt(level, pos);
        }
    }

    public Direction.Axis carriageAxis() {
        Face f = bench.benchFacing();
        return (f == Face.EAST || f == Face.WEST) ? Direction.Axis.X : Direction.Axis.Z;
    }

    Direction facingFor(Direction.Axis axis) {
        Direction current = facing();
        if (current.getAxis() == axis) return current;
        return axis == Direction.Axis.X
                ? (current == Direction.SOUTH ? Direction.WEST : Direction.EAST)
                : (current == Direction.WEST ? Direction.SOUTH : Direction.NORTH);
    }

    private boolean canPlaceSecondaryForRotation(Level level, Direction targetFacing) {
        BlockPos targetSecondary = CarriageAssemblyBenchBlock.secondaryPos(worldPosition, targetFacing);
        if (!level.isInWorldBounds(targetSecondary)
                || !level.isLoaded(targetSecondary)
                || !level.getWorldBorder().isWithinBounds(targetSecondary)) {
            return false;
        }
        if (CarriageAssemblyBenchBlock.isPrimary(getBlockState())
                && targetSecondary.equals(CarriageAssemblyBenchBlock.secondaryPos(worldPosition, facing()))) {
            return true;
        }
        return CarriageAssemblyBenchBlock.canOccupySecondary(level.getBlockState(targetSecondary));
    }

    @Nullable
    Direction resolveFacingForAxis(Level level, Direction.Axis targetAxis) {
        Direction current = facing();
        if (targetAxis == null || !targetAxis.isHorizontal() || current.getAxis() == targetAxis) {
            return current;
        }
        Direction preferred = facingFor(targetAxis);
        Direction alternate = preferred.getOpposite();
        if (CarriageAssemblyBenchBlock.isLegacy(getBlockState())) {
            if (canPlaceSecondaryForRotation(level, preferred)) return preferred;
            if (canPlaceSecondaryForRotation(level, alternate)) return alternate;
            return preferred;
        }
        if (canPlaceSecondaryForRotation(level, preferred)) return preferred;
        if (canPlaceSecondaryForRotation(level, alternate)) return alternate;
        return null;
    }

    public boolean setFacing(Level level, Direction next) {
        if (level == null || next == null || !next.getAxis().isHorizontal()) return false;
        BlockState state = getBlockState();
        if (!state.hasProperty(CarriageAssemblyBenchBlock.FACING)) return false;
        Direction current = facing();
        if (next == current) return true;

        if (CarriageAssemblyBenchBlock.isLegacy(state)) {
            snapshotVoidHelpersBeforeGeometryChange(level);
            level.setBlock(worldPosition, state.setValue(CarriageAssemblyBenchBlock.FACING, next), Block.UPDATE_ALL);
            return true;
        }

        if (!canPlaceSecondaryForRotation(level, next)) {
            return false;
        }
        BlockPos oldSecondary = CarriageAssemblyBenchBlock.secondaryPos(worldPosition, current);
        BlockPos newSecondary = CarriageAssemblyBenchBlock.secondaryPos(worldPosition, next);
        snapshotVoidHelpersBeforeGeometryChange(level);
        BlockState nextPrimary = state
                .setValue(CarriageAssemblyBenchBlock.FACING, next)
                .setValue(CarriageAssemblyBenchBlock.PART, CarriageAssemblyBenchBlock.BenchPart.PRIMARY);
        BlockState nextSecondary = nextPrimary
                .setValue(CarriageAssemblyBenchBlock.PART, CarriageAssemblyBenchBlock.BenchPart.SECONDARY);
        CarriageAssemblyBenchBlock.runSuppressingPartnerUpdates(() -> {
            if (level.isInWorldBounds(oldSecondary)
                    && level.isLoaded(oldSecondary)
                    && CarriageAssemblyBenchBlock.isMatchingSecondary(level.getBlockState(oldSecondary), current)) {
                level.setBlock(oldSecondary, Blocks.AIR.defaultBlockState(),
                        Block.UPDATE_ALL | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
            }
            level.setBlock(worldPosition, nextPrimary, Block.UPDATE_ALL | Block.UPDATE_KNOWN_SHAPE);
            level.setBlock(newSecondary, nextSecondary, Block.UPDATE_ALL | Block.UPDATE_KNOWN_SHAPE);
        });
        return true;
    }

    public boolean setAxis(Level level, Direction.Axis targetAxis) {
        if (level == null || targetAxis == null || !targetAxis.isHorizontal()) return false;
        Direction next = resolveFacingForAxis(level, targetAxis);
        return next != null && setFacing(level, next);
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
            boolean requiresOverwriteConfirm,
            boolean requiresMissingBlockConfirm,
            int missingBlockCount) {
        public FloppyOpResult(boolean success, String message, ItemStack floppy) {
            this(success, message, floppy, 0, false, false, 0);
        }

        public FloppyOpResult(boolean success, String message, ItemStack floppy, int conflictCount) {
            this(success, message, floppy, conflictCount, false, false, 0);
        }

        public FloppyOpResult(boolean success, String message, ItemStack floppy,
                              int conflictCount, boolean requiresOverwriteConfirm) {
            this(success, message, floppy, conflictCount, requiresOverwriteConfirm, false, 0);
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
        return getBlockState().getOptionalValue(CarriageAssemblyBenchBlock.FACING).orElse(Direction.NORTH);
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
        return insert(level, stack == null ? ItemStack.EMPTY : stack, null, allowOverwrite, null);
    }

    public FloppyOpResult insertConvertedFloppyRef(Level level, StorageMediaRef ref, boolean allowOverwrite) {
        return insert(level, null, ref, allowOverwrite, null);
    }

    FloppyOpResult insertFromMenu(Level level, ItemStack stack, BenchInsertion proposal) {
        return proposal.conversion == null
                ? insert(level, stack, null, false, proposal)
                : insert(level, null, proposal.conversion.floppyRef(), false, proposal);
    }

    private FloppyOpResult insert(Level level, @Nullable ItemStack stack, @Nullable StorageMediaRef converted,
                                  boolean overwrite, @Nullable BenchInsertion proposal) {
        if (stack == null && (converted == null || !converted.isLoaded()
                || converted.mediaKind() != StorageMediaRef.MediaKind.FLOPPY)) {
            return new FloppyOpResult(false, "Requires a loaded Harmony Floppy reference", ItemStack.EMPTY);
        }
        if (stack != null && !AssemblyBenchMenu.isHarmonyFloppy(stack)) {
            return new FloppyOpResult(false, stack.getItem() instanceof HarmonyMediaItem
                    ? "Assembly Bench accepts Harmony Floppy only (use Blueprint Table for Magneto-Optical Disc)"
                    : "Requires a Harmony Floppy", ItemStack.EMPTY);
        }
        if (bench.slotState() == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
            return new FloppyOpResult(false, "Bench already holds an active floppy", ItemStack.EMPTY);
        }
        if (secondaryPos().map(this::containsInCaptureBox).orElse(false)) {
            return new FloppyOpResult(false, "Capture area cannot overlap the Assembly Bench block", ItemStack.EMPTY);
        }
        var store = NeoForgeHexieServerState.assetStore().orElse(null);
        if (store == null) return new FloppyOpResult(false, "Asset store unavailable", ItemStack.EMPTY);

        StorageMediaRef ref = converted != null ? converted : ((HarmonyMediaItem) stack.getItem()).readRef(stack);
        boolean builtPrefab = false;
        boolean installed = false;
        try {
            if (ref.isEmpty() && HarmonyMediaItem.hasPrefabSchematic(stack)) {
                ref = CarriageFlowPrefabBridge.resolveIfPrefab(stack, store, HexieCore.bogeys(), HexieCore.couplers())
                        .orElse(null);
                if (ref == null || !ref.isLoaded()) {
                    return new FloppyOpResult(false, "Invalid prefab carriage schematic", ItemStack.EMPTY);
                }
                builtPrefab = true;
            }
            // A converted schematic snapshots the original helper layer before temporarily resizing.
            if (proposal == null || proposal.conversion == null) snapshotVoidHelpersBeforeGeometryChange(level);
            boolean allowMissing = proposal == null || proposal.missingBlocksApproved();
            CarriageAssemblyBench.ExpandResult result;
            try (var claim = MediaRackCargo.get(level).reserve(stack, ref)) {
                result = expand(ref, level, store, overwrite, allowMissing, claim.cargo);
                // Run the same non-destructive scan after the reply. Only the occupied cells
                // shown by that specific prompt may be overwritten.
                if (result.requiresOverwriteConfirm() && proposal != null
                        && proposal.approved(level, result.conflictingWorldCells())) {
                    result = expand(ref, level, store, true, allowMissing, claim.cargo);
                }
                installed = result.success();
                if (installed) claim.commit();
            }
            if (installed) {
                insertedStack = shellOf(stack == null ? ItemStack.EMPTY : stack);
                NeoForgeMediaItemCodec.write(insertedStack, bench.insertedFloppy().orElseThrow());
                reconcileVoidHelpers(level, false);
            }
            if (installed || (!result.requiresOverwriteConfirm() && !result.requiresMissingBlockConfirm() && proposal == null)) {
                syncToClients();
            }
            return new FloppyOpResult(installed, result.message(), installed ? mirrorFloppyStack() : ItemStack.EMPTY,
                    result.conflictingWorldCells().size(), result.requiresOverwriteConfirm(),
                    result.requiresMissingBlockConfirm(), result.missingBlockCount());
        } catch (IOException e) {
            return new FloppyOpResult(false, "Bench error: " + e.getMessage(), ItemStack.EMPTY);
        } finally {
            // Resolving a prefab creates a retained archive, including for a cancelled preview.
            if (builtPrefab && !installed) store.release(ref.archiveHash());
        }
    }

    private CarriageAssemblyBench.ExpandResult expand(StorageMediaRef ref, Level level, ContentAssetStore store,
                                                       boolean overwrite, boolean allowMissingBlocks, RackCargo cargo) throws IOException {
        var capabilities = LegacySnapshotMigrationHook.capabilitiesFor(
                level.registryAccess().registryOrThrow(Registries.BLOCK));
        return BenchVoidHelperBlock.suppressingOnRemove(() -> bench.insertAndExpand(
                ref, new NeoForgeLevelBlockSpace(level), store, HexieCore.archives(),
                capabilities, overwrite, allowMissingBlocks, cargo));
    }

    public FloppyOpResult extractFloppyStack(Level level, String authorName) {
        if (bench.slotState() != CarriageAssemblyBench.SlotState.LOADED_EDITING) {
            return new FloppyOpResult(false, "No active floppy inserted in Assembly Bench", ItemStack.EMPTY);
        }
        if (secondaryPos().map(this::containsInCaptureBox).orElse(false)) {
            return new FloppyOpResult(false, "Capture area cannot overlap the Assembly Bench block", ItemStack.EMPTY);
        }
        Optional<ContentAssetStore> storeOpt = NeoForgeHexieServerState.assetStore();
        if (storeOpt.isEmpty()) {
            return new FloppyOpResult(false, "Asset store unavailable", ItemStack.EMPTY);
        }
        var cargo = MediaRackCargo.get(level);
        var res = BenchVoidHelperBlock.suppressingOnRemove(() -> bench.extractPackAndClear(
                new NeoForgeLevelBlockSpace(level), storeOpt.get(), HexieCore.archives(), HexieCore.couplers(),
                authorName, System.currentTimeMillis(), "3.0.0"));
        if (res.success() && res.floppyRef() != null) {
            ItemStack out = shellOf(insertedStack);
            StorageMediaRef packed = res.floppyRef();
            if (packed.isEmpty()) {
                StorageMediaRef previous = NeoForgeMediaItemCodec.read(insertedStack, StorageMediaRef.MediaKind.FLOPPY);
                packed = StorageMediaRef.draft(previous.mediaKind(), bench.carriageTitle(), previous.author(), bench.trainName());
            }
            NeoForgeMediaItemCodec.write(out, packed);
            cargo.store(out, packed, res.archive());
            insertedStack = ItemStack.EMPTY;
            reconcileVoidHelpers(level, false);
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
        if (bench != null) bench.setBenchFacing(benchFacing(state));
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        writeBenchState(tag, registries);
        // Most gear is reconstructed from blocks. Only an archive's fallback gear needs saving.
        if (!bench.configuredGear().isEmpty()) {
            try {
                tag.putByteArray(FALLBACK_GEAR, CrhArchiveCodec.encodeRunningGear(bench.configuredGear()));
            } catch (IOException ex) {
                HexieNeoForgeMod.LOGGER.warn("Cannot encode fallback gear at {}", getBlockPos(), ex);
            }
        }
    }

    private void writeBenchState(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        // Old saves inferred an override from a non-default height.
        if (bench.hasExplicitFloorHeight() != (bench.floorHeight() != CarriageAssemblyBench.DEFAULT_FLOOR_HEIGHT)) {
            tag.putBoolean(EXPLICIT_FLOOR, bench.hasExplicitFloorHeight());
        }
        tag.putInt("FloorHeight", bench.floorHeight());
        tag.putInt("WidthX", bench.widthX());
        tag.putInt("HeightY", bench.heightY());
        tag.putInt("LengthZ", bench.lengthZ());
        tag.putInt("OffsetX", bench.offsetX());
        tag.putInt("OffsetY", bench.offsetY());
        tag.putInt("OffsetZ", bench.offsetZ());
        tag.putBoolean("VoidHelperActive", bench.voidHelperActive());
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
        CarriageAssemblyBench restored = new CarriageAssemblyBench(
                NeoForgeLevelBlockSpace.toCell(getBlockPos()), benchFacing(getBlockState()));
        if (tag.contains("FloorHeight", Tag.TAG_ANY_NUMERIC)) {
            int height = Math.clamp(tag.getInt("FloorHeight"),
                    CarriageAssemblyBench.MIN_FLOOR_HEIGHT, CarriageAssemblyBench.MAX_FLOOR_HEIGHT);
            boolean explicit = tag.contains(EXPLICIT_FLOOR, Tag.TAG_BYTE)
                    ? tag.getBoolean(EXPLICIT_FLOOR) : height != CarriageAssemblyBench.DEFAULT_FLOOR_HEIGHT;
            restored.restoreFloorHeight(height, explicit);
        }
        if (tag.contains(FALLBACK_GEAR, Tag.TAG_BYTE_ARRAY)) {
            try {
                restored.setConfiguredGear(CrhArchiveCodec.decodeRunningGear(tag.getByteArray(FALLBACK_GEAR)));
            } catch (IOException ex) {
                HexieNeoForgeMod.LOGGER.warn("Skipping unreadable fallback gear at {}", getBlockPos(), ex);
            }
        }
        if (tag.contains("WidthX", Tag.TAG_ANY_NUMERIC)
                && tag.contains("HeightY", Tag.TAG_ANY_NUMERIC)
                && tag.contains("LengthZ", Tag.TAG_ANY_NUMERIC)) {
            restored.setCaptureBounds(
                    Math.max(CarriageAssemblyBench.MIN_WIDTH_X, Math.min(CarriageAssemblyBench.MAX_WIDTH_X, tag.getInt("WidthX"))),
                    Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y, Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, tag.getInt("HeightY"))),
                    Math.max(CarriageAssemblyBench.MIN_LENGTH_Z, Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, tag.getInt("LengthZ"))));
        }
        int offsetX = tag.contains("OffsetX", Tag.TAG_ANY_NUMERIC) ? tag.getInt("OffsetX") : 0;
        int offsetY = tag.contains("OffsetY", Tag.TAG_ANY_NUMERIC) ? tag.getInt("OffsetY") : 0;
        int offsetZ = tag.contains("OffsetZ", Tag.TAG_ANY_NUMERIC) ? tag.getInt("OffsetZ") : 0;
        restored.restoreCaptureOffset(offsetX, offsetY, offsetZ);
        restored.setVoidHelperActive(tag.getBoolean("VoidHelperActive"));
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
        CompoundTag tag = new CompoundTag();
        writeBenchState(tag, registries);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
