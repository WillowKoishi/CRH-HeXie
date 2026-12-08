package willow.train.hexie.base.space;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.BlockSpace.TouchingAttachment;
import willow.train.hexie.base.space.BlockSpace.WriteMode;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.CouplerCellData.AdapterRecord;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java operations over unified {@link BlockSpace} (API-3), replacing legacy platform
 * {@code BlockSpaceMutator} and providing faithful {@code CarriageWorldBlocks} /
 * {@code CarriageAssemblyTransactions} bulk capture, clear, restore, two-phase structure placement,
 * atomic rollback transactions, region copy/rotate, and content-addressed asset harvesting.
 */
public final class BlockSpaceOps {

    private BlockSpaceOps() {}

    // =========================================================================
    // 1. Single-Cell Strong-Typed Property & Payload Mutators
    // =========================================================================

    /** Toggles a boolean blockstate property ({@code "true" <-> "false"}) if strictly boolean on a non-air cell. */
    public static boolean toggleBoolean(BlockSpace space, Cell cell, String propertyKey) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(propertyKey, "propertyKey");
        BlockStateData state = space.getBlock(cell);
        String raw = state.isAir() ? null : state.properties().get(propertyKey);
        if (!"true".equals(raw) && !"false".equals(raw)) {
            return false;
        }
        boolean next = !"true".equals(raw);
        return space.setBlock(cell, state.withProperty(propertyKey, Boolean.toString(next)));
    }

    /** Cycles an enum/string blockstate property forward through {@code allowedValues} if present. */
    public static Optional<String> cycleEnum(
            BlockSpace space, Cell cell, String propertyKey, List<String> allowedValues) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(propertyKey, "propertyKey");
        Objects.requireNonNull(allowedValues, "allowedValues");
        if (allowedValues.isEmpty()) {
            return Optional.empty();
        }
        BlockStateData state = space.getBlock(cell);
        if (state.isAir() || !state.properties().containsKey(propertyKey)) {
            return Optional.empty();
        }
        String current = state.properties().get(propertyKey);
        int idx = allowedValues.indexOf(current);
        String next = allowedValues.get((idx + 1) % allowedValues.size());
        return space.setBlock(cell, state.withProperty(propertyKey, next))
                ? Optional.of(next)
                : Optional.empty();
    }

    /** Cycles an integer blockstate property across {@code [minInclusive, maxInclusive]} if present. */
    public static Optional<Integer> cycleInt(
            BlockSpace space, Cell cell, String propertyKey, int minInclusive, int maxInclusive) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(propertyKey, "propertyKey");
        if (minInclusive > maxInclusive) {
            throw new IllegalArgumentException("minInclusive > maxInclusive: " + minInclusive + " > " + maxInclusive);
        }
        BlockStateData state = space.getBlock(cell);
        String raw = state.isAir() ? null : state.properties().get(propertyKey);
        if (raw == null) {
            return Optional.empty();
        }
        int cur;
        try {
            cur = Integer.parseInt(raw);
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
        int next = (cur < minInclusive || cur >= maxInclusive) ? minInclusive : cur + 1;
        return space.setBlock(cell, state.withProperty(propertyKey, Integer.toString(next)))
                ? Optional.of(next)
                : Optional.empty();
    }

    /** Sets a single property on a non-air cell, preserving its strong-typed {@link CellPayload}. */
    public static boolean setProperty(BlockSpace space, Cell cell, String propertyKey, String value) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(propertyKey, "propertyKey");
        Objects.requireNonNull(value, "value");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) {
            return false;
        }
        BlockStateData updated = state.withProperty(propertyKey, value);
        if (updated.equals(state)) {
            return false;
        }
        return space.setBlock(cell, updated);
    }

    /**
     * Strong-typed in-place updater for an existing {@link CellPayload} of type {@code payloadType}.
     * Returning {@code null} from {@code updater} removes the payload; returning an equal value is a no-op.
     */
    public static <T extends CellPayload> boolean updatePayload(
            BlockSpace space, Cell cell, Class<T> payloadType, UnaryOperator<T> updater) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(payloadType, "payloadType");
        Objects.requireNonNull(updater, "updater");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) {
            return false;
        }
        Optional<T> currentOpt = state.payloadAs(payloadType);
        if (currentOpt.isEmpty()) {
            return false;
        }
        T current = currentOpt.get();
        T next = updater.apply(current);
        if (Objects.equals(current, next)) {
            return false;
        }
        return space.setBlock(cell, state.withPayload(next));
    }

    /**
     * Strong-typed updater that initializes a missing payload via {@code defaultSupplier} when the cell
     * currently has {@link Optional#empty()} payload (never overwrites a different {@link CellPayload} type).
     */
    public static <T extends CellPayload> boolean updateOrCreatePayload(
            BlockSpace space,
            Cell cell,
            Class<T> payloadType,
            Supplier<T> defaultSupplier,
            UnaryOperator<T> updater) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(payloadType, "payloadType");
        Objects.requireNonNull(defaultSupplier, "defaultSupplier");
        Objects.requireNonNull(updater, "updater");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) {
            return false;
        }
        T current;
        if (state.payload().isEmpty()) {
            current = Objects.requireNonNull(defaultSupplier.get(), "defaultSupplier returned null");
        } else if (payloadType.isInstance(state.payload().get())) {
            current = payloadType.cast(state.payload().get());
        } else {
            return false;
        }
        T next = updater.apply(current);
        if (Objects.equals(current, next)) {
            return false;
        }
        BlockStateData updated = state.withPayload(next);
        if (updated.equals(state)) {
            return false;
        }
        return space.setBlock(cell, updated);
    }

    /**
     * Mounts or unmounts a coupler adapter on a coupler cell's {@link CouplerCellData}.
     * When {@code adapterToMount == null} or its {@link AdapterRecord#itemId()} already matches the
     * outermost installed adapter, removes the outermost layer; otherwise appends {@code adapterToMount}.
     */
    public static boolean toggleCouplerRescueAdapter(
            BlockSpace space, Cell cell, String baseModel, AdapterRecord adapterToMount) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(baseModel, "baseModel");
        return updateOrCreatePayload(space, cell, CouplerCellData.class, () -> CouplerCellData.EMPTY, coupler -> {
            AdapterRecord installed = coupler.adapter().orElse(null);
            if (adapterToMount == null) {
                if (installed == null) return coupler;
                return coupler.withAdapter(installed.withoutOuter(baseModel));
            }
            if (installed != null && installed.outer().itemId().equals(adapterToMount.itemId())) {
                return coupler.withAdapter(installed.withoutOuter(baseModel));
            }
            return coupler.withAdapter(AdapterRecord.append(baseModel, installed, adapterToMount));
        });
    }

    // =========================================================================
    // 2. CarriageWorldBlocks Vacant State, Preflight & Two-Phase Placement
    // =========================================================================

    /** Verbatim {@code CarriageWorldBlocks.vacantState}: {@code WATER} if waterlogged, else {@code AIR}. */
    public static BlockStateData vacantState(BlockStateData state) {
        return state != null && state.isWaterlogged() ? BlockStateData.WATER : BlockStateData.AIR;
    }

    /**
     * Verbatim {@code CarriageWorldBlocks.checkTarget}: true iff {@code targetCell} is in bounds,
     * has no block-entity payload, and is either air or a still water source block ({@link BlockStateData#isWaterSource()})
     * when {@code incomingState} is waterlogged.
     */
    public static boolean isTargetVacant(BlockSpace space, Cell targetCell, BlockStateData incomingState) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(targetCell, "targetCell");
        if (!space.inBounds(targetCell)) {
            return false;
        }
        BlockStateData current = space.getBlock(targetCell);
        if (current.payload().isPresent()) {
            return false;
        }
        return current.isAir()
                || (incomingState != null && incomingState.isWaterlogged() && current.isWaterSource());
    }

    /**
     * Non-destructive preflight conflict scan matching {@code CarriageWorldBlocks.checkTarget}:
     * returns all target cells that are out of bounds or not vacant for their incoming state.
     */
    public static List<Cell> findConflicts(BlockSpace space, Map<Cell, BlockStateData> targetBlocks) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(targetBlocks, "targetBlocks");
        List<Cell> conflicts = new ArrayList<>();
        for (Map.Entry<Cell, BlockStateData> entry : targetBlocks.entrySet()) {
            if (!isTargetVacant(space, entry.getKey(), entry.getValue())) {
                conflicts.add(entry.getKey());
            }
        }
        return List.copyOf(conflicts);
    }

    /** Strict non-destructive air-only scan returning every cell that is out of bounds or non-air. */
    public static List<Cell> findOccupiedCells(BlockSpace space, Collection<Cell> targetCells) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(targetCells, "targetCells");
        List<Cell> occupied = new ArrayList<>();
        for (Cell cell : targetCells) {
            if (!space.inBounds(cell) || !space.getBlock(cell).isAir()) {
                occupied.add(cell);
            }
        }
        return List.copyOf(occupied);
    }

    /**
     * Two-phase structure installation matching {@code CarriageWorldBlocks} / {@code CarriageAssemblyTransactions}:
     * <ol>
     *   <li>Phase 1: writes every block state without payload so all neighboring parts exist first.</li>
     *   <li>Phase 2: writes full states for cells carrying a {@link CellPayload} so payloads/BEs
     *       initialize against complete neighbor geometry.</li>
     * </ol>
     * Both phases execute inside {@link BlockSpace#runBulkStructureEdit(Runnable)} so static worlds
     * suppress intermediate cascades and flush delayed neighbor updates once at batch completion.
     */
    public static void installTwoPhase(BlockSpace space, Map<Cell, BlockStateData> targetBlocks, WriteMode mode) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(targetBlocks, "targetBlocks");
        Objects.requireNonNull(mode, "mode");
        if (targetBlocks.isEmpty()) {
            return;
        }
        space.runBulkStructureEdit(() -> writeTwoPhaseUnwrapped(space, targetBlocks, mode));
    }

    private static void writeTwoPhaseUnwrapped(BlockSpace space, Map<Cell, BlockStateData> targetBlocks, WriteMode mode) {
        for (Map.Entry<Cell, BlockStateData> entry : targetBlocks.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "cell");
            Objects.requireNonNull(entry.getValue(), "state");
        }
        List<Map.Entry<Cell, BlockStateData>> withPayloads = new ArrayList<>();
        for (Map.Entry<Cell, BlockStateData> entry : targetBlocks.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            requireStateApplied(space, cell, state.withoutPayload(), mode, "Block space refused state write");
            if (state.payload().isPresent()) {
                withPayloads.add(entry);
            }
        }
        for (Map.Entry<Cell, BlockStateData> entry : withPayloads) {
            requireStateApplied(space, entry.getKey(), entry.getValue(), mode, "Block space refused payload write");
        }
    }

    private static void requireStateApplied(
            BlockSpace space, Cell cell, BlockStateData expected, WriteMode mode, String failureContext) {
        if (!space.inBounds(cell)) {
            throw new IllegalStateException(failureContext + " (out of bounds) at " + cell);
        }
        boolean ok = space.setBlock(cell, expected, mode);
        if (!ok && !stateMatchesExpected(space.getBlock(cell), expected)) {
            throw new IllegalStateException(failureContext + " at " + cell);
        }
    }

    private static void requireBlockRemoved(
            BlockSpace space, Cell cell, WriteMode mode, String failureContext) {
        if (!space.inBounds(cell)) {
            throw new IllegalStateException(failureContext + " (out of bounds) at " + cell);
        }
        boolean ok = space.removeBlock(cell, mode);
        if (!ok && !stateMatchesExpected(space.getBlock(cell), BlockStateData.AIR)) {
            throw new IllegalStateException(failureContext + " at " + cell);
        }
    }

    private static boolean stateMatchesExpected(BlockStateData actual, BlockStateData expected) {
        if (actual == null || expected == null) {
            return false;
        }
        if (actual.equals(expected)) {
            return true;
        }
        if (actual.payload().isPresent() || expected.payload().isPresent()) {
            return false;
        }
        if (expected.isAir()) {
            return actual.isAir();
        }
        if (expected.isWaterSource()) {
            return actual.isWaterSource();
        }
        return false;
    }

    // =========================================================================
    // 3. Bulk Capture, Clear, Restore & Atomic Rollback Transactions
    // =========================================================================

    /**
     * Immutable snapshot of blocks, cell-anchored attachments (including attachments on air cells),
     * and outside-anchored {@link TouchingAttachment}s captured from a {@link BlockSpace}.
     */
    public record RegionSnapshot(
            Map<Cell, BlockStateData> blocks,
            Map<Cell, List<AttachmentData>> attachments,
            List<TouchingAttachment> outsideAttachments
    ) {
        public static final RegionSnapshot EMPTY = new RegionSnapshot(Map.of(), Map.of(), List.of());

        public RegionSnapshot {
            Objects.requireNonNull(blocks, "blocks");
            Objects.requireNonNull(attachments, "attachments");
            Objects.requireNonNull(outsideAttachments, "outsideAttachments");
            Map<Cell, BlockStateData> blockCopy = new LinkedHashMap<>(blocks.size());
            for (Map.Entry<Cell, BlockStateData> e : blocks.entrySet()) {
                blockCopy.put(Objects.requireNonNull(e.getKey(), "cell"),
                        Objects.requireNonNull(e.getValue(), "state"));
            }
            blocks = Collections.unmodifiableMap(blockCopy);

            Map<Cell, List<AttachmentData>> attCopy = new LinkedHashMap<>(attachments.size());
            for (Map.Entry<Cell, List<AttachmentData>> e : attachments.entrySet()) {
                Cell cell = Objects.requireNonNull(e.getKey(), "attachment cell");
                List<AttachmentData> list = e.getValue();
                if (list != null && !list.isEmpty()) {
                    attCopy.put(cell, List.copyOf(list));
                }
            }
            attachments = Collections.unmodifiableMap(attCopy);
            outsideAttachments = List.copyOf(outsideAttachments);
        }

        public RegionSnapshot(Map<Cell, BlockStateData> blocks, Map<Cell, List<AttachmentData>> attachments) {
            this(blocks, attachments, List.of());
        }

        public boolean isEmpty() {
            return blocks.isEmpty() && attachments.isEmpty() && outsideAttachments.isEmpty();
        }

        public Set<AssetHash> referencedAssets() {
            return collectReferencedAssets(this);
        }
    }

    /** Captures all non-air blocks, cell-anchored attachments, and outside touching attachments for {@code worldCells}. */
    public static RegionSnapshot capture(BlockSpace space, Collection<Cell> worldCells) {
        return capture(space, worldCells, true);
    }

    /** Captures all non-air blocks, cell-anchored attachments (including on air cells), and optionally outside touching attachments. */
    public static RegionSnapshot capture(
            BlockSpace space, Collection<Cell> worldCells, boolean includeOutsideTouching) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(worldCells, "worldCells");
        if (worldCells.isEmpty()) {
            return RegionSnapshot.EMPTY;
        }
        Map<Cell, BlockStateData> blocks = new LinkedHashMap<>();
        Map<Cell, List<AttachmentData>> attachments = new LinkedHashMap<>();
        Set<Cell> uniqueCells = new LinkedHashSet<>(worldCells.size());
        for (Cell cell : worldCells) {
            if (cell == null || !uniqueCells.add(cell)) continue;
            BlockStateData state = space.getBlock(cell);
            if (!state.isAir()) {
                blocks.put(cell, state);
            }
            Collection<AttachmentData> atts = space.attachmentsAt(cell);
            if (atts != null && !atts.isEmpty()) {
                attachments.put(cell, List.copyOf(atts));
            }
        }
        List<TouchingAttachment> outside = includeOutsideTouching
                ? space.touchingAttachmentsOutside(uniqueCells)
                : List.of();
        return new RegionSnapshot(blocks, attachments, outside == null ? List.of() : outside);
    }

    /** Captures all blocks and attachments inside a bounded axis-aligned {@link AABB} region. */
    public static RegionSnapshot captureRegion(BlockSpace space, AABB region, boolean includeOutsideTouching) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(region, "region");
        List<Cell> cells = cellsInRegion(region);
        if (cells.isEmpty()) {
            return RegionSnapshot.EMPTY;
        }
        RegionSnapshot base = capture(space, cells, false);
        if (!includeOutsideTouching) {
            return base;
        }
        List<TouchingAttachment> outside = space.touchingAttachmentsOutside(region);
        return new RegionSnapshot(base.blocks(), base.attachments(), outside == null ? List.of() : outside);
    }

    /** Clears all blocks, inside attachments, and outside touching attachments in {@code snapshot}. */
    public static void clear(BlockSpace space, RegionSnapshot snapshot, WriteMode mode) {
        clear(space, snapshot, mode, false);
    }

    /**
     * Clears all blocks, inside attachments, and outside touching attachments in {@code snapshot}
     * inside {@link BlockSpace#runBulkStructureEdit(Runnable)}.
     *
     * @param preserveWaterlogged when {@code true}, waterlogged blocks clear to {@link BlockStateData#WATER}
     *                            verbatim to {@code CarriageWorldBlocks.vacantState}; otherwise clears to {@code AIR}.
     */
    public static void clear(
            BlockSpace space, RegionSnapshot snapshot, WriteMode mode, boolean preserveWaterlogged) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(mode, "mode");
        if (snapshot.isEmpty()) {
            return;
        }
        space.runBulkStructureEdit(() -> {
            for (Map.Entry<Cell, BlockStateData> entry : snapshot.blocks().entrySet()) {
                Cell cell = entry.getKey();
                if (preserveWaterlogged) {
                    requireStateApplied(space, cell, vacantState(entry.getValue()), mode, "Failed to clear block");
                } else {
                    requireBlockRemoved(space, cell, mode, "Failed to clear block");
                }
            }
            for (List<AttachmentData> list : snapshot.attachments().values()) {
                for (AttachmentData att : list) {
                    space.removeAttachment(att.attachmentId());
                }
            }
            for (TouchingAttachment ta : snapshot.outsideAttachments()) {
                space.removeAttachment(ta.attachment().attachmentId());
            }
        });
    }

    /**
     * Restores all blocks (two-phase), inside attachments, and outside touching attachments
     * (re-anchored back to their {@link TouchingAttachment#originalAnchorCell()}) verbatim.
     */
    public static void restore(BlockSpace space, RegionSnapshot snapshot, WriteMode mode) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(mode, "mode");
        if (snapshot.isEmpty()) {
            return;
        }
        space.runBulkStructureEdit(() -> {
            writeTwoPhaseUnwrapped(space, snapshot.blocks(), mode);
            for (Map.Entry<Cell, List<AttachmentData>> entry : snapshot.attachments().entrySet()) {
                Cell cell = entry.getKey();
                for (AttachmentData att : entry.getValue()) {
                    space.putAttachment(cell, att);
                }
            }
            for (TouchingAttachment ta : snapshot.outsideAttachments()) {
                AttachmentData restored = reanchorAttachment(ta.attachment(), ta.originalAnchorCell());
                space.putAttachment(ta.originalAnchorCell(), restored);
            }
        });
    }

    /** Begins an explicit rollback-capable transaction against {@code space} using {@link WriteMode#STRUCTURE_RAW}. */
    public static Transaction beginTransaction(BlockSpace space) {
        return new Transaction(space, WriteMode.STRUCTURE_RAW);
    }

    /** Begins an explicit rollback-capable transaction against {@code space} using {@code mode}. */
    public static Transaction beginTransaction(BlockSpace space, WriteMode mode) {
        return new Transaction(space, mode);
    }

    /**
     * Executes {@code action} inside {@link BlockSpace#runBulkStructureEdit(Runnable)} with a
     * rollback {@link Transaction}. Commits on normal return; on any {@link Throwable}, rolls back
     * every recorded block and attachment change (attaching any rollback failure as suppressed) and rethrows.
     */
    public static <R> R runAtomic(BlockSpace space, WriteMode mode, Function<Transaction, R> action) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(action, "action");
        Transaction tx = new Transaction(space, mode, true);
        Object[] box = new Object[1];
        try {
            space.runBulkStructureEdit(() -> box[0] = action.apply(tx));
            tx.commit();
            @SuppressWarnings("unchecked")
            R result = (R) box[0];
            return result;
        } catch (Throwable failure) {
            try {
                tx.rollback();
            } catch (Throwable rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw rethrowUnchecked(failure);
        }
    }

    /** Void convenience overload of {@link #runAtomic(BlockSpace, WriteMode, Function)}. */
    public static void runAtomic(BlockSpace space, WriteMode mode, Consumer<Transaction> action) {
        Objects.requireNonNull(action, "action");
        runAtomic(space, mode, tx -> {
            action.accept(tx);
            return null;
        });
    }

    /**
     * Pure-Java atomic rollback transaction recording prior cell states and attachment states
     * before every mutation, matching {@code CarriageAssemblyTransactions} rollback guarantees:
     * every touched cell is attempted in reverse order even if an individual rollback throws,
     * and secondary rollback exceptions are attached via {@link Throwable#addSuppressed(Throwable)}.
     */
    public static final class Transaction implements AutoCloseable {
        private record SavedAttachment(Cell anchorCell, AttachmentData prior) {}

        private final BlockSpace space;
        private final WriteMode mode;
        private final boolean insideBulkEdit;
        private final Map<Cell, BlockStateData> priorBlocks = new LinkedHashMap<>();
        private final Map<UUID, SavedAttachment> priorAttachments = new LinkedHashMap<>();
        private boolean committed;
        private boolean rolledBack;

        public Transaction(BlockSpace space, WriteMode mode) {
            this(space, mode, false);
        }

        private Transaction(BlockSpace space, WriteMode mode, boolean insideBulkEdit) {
            this.space = Objects.requireNonNull(space, "space");
            this.mode = Objects.requireNonNull(mode, "mode");
            this.insideBulkEdit = insideBulkEdit;
        }

        public BlockSpace space() {
            return space;
        }

        public WriteMode mode() {
            return mode;
        }

        public boolean isCommitted() {
            return committed;
        }

        public boolean isRolledBack() {
            return rolledBack;
        }

        public Map<Cell, BlockStateData> recordedPriorBlocks() {
            return Collections.unmodifiableMap(priorBlocks);
        }

        public boolean setBlock(Cell cell, BlockStateData nextState) {
            ensureOpen();
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(nextState, "nextState");
            if (!space.inBounds(cell)) {
                return false;
            }
            recordBlockIfAbsent(cell);
            return space.setBlock(cell, nextState, mode);
        }

        public boolean removeBlock(Cell cell) {
            ensureOpen();
            Objects.requireNonNull(cell, "cell");
            if (!space.inBounds(cell)) {
                return false;
            }
            recordBlockIfAbsent(cell);
            return space.removeBlock(cell, mode);
        }

        /** Removes {@code cell}, leaving {@link BlockStateData#WATER} if previously waterlogged. */
        public boolean removeBlockPreservingWater(Cell cell) {
            ensureOpen();
            Objects.requireNonNull(cell, "cell");
            if (!space.inBounds(cell)) {
                return false;
            }
            BlockStateData prior = recordBlockIfAbsent(cell);
            return space.setBlock(cell, vacantState(prior), mode);
        }

        /** Performs two-phase block installation while recording each cell's prior state immediately before attempting it. */
        public void installTwoPhase(Map<Cell, BlockStateData> targetBlocks) {
            ensureOpen();
            Objects.requireNonNull(targetBlocks, "targetBlocks");
            if (targetBlocks.isEmpty()) {
                return;
            }
            for (Map.Entry<Cell, BlockStateData> entry : targetBlocks.entrySet()) {
                Objects.requireNonNull(entry.getKey(), "cell");
                Objects.requireNonNull(entry.getValue(), "state");
            }
            Runnable installAction = () -> {
                List<Map.Entry<Cell, BlockStateData>> withPayloads = new ArrayList<>();
                for (Map.Entry<Cell, BlockStateData> entry : targetBlocks.entrySet()) {
                    Cell cell = entry.getKey();
                    BlockStateData state = entry.getValue();
                    if (!space.inBounds(cell)) {
                        throw new IllegalStateException("Block space refused state write (out of bounds) at " + cell);
                    }
                    recordBlockIfAbsent(cell);
                    requireStateApplied(space, cell, state.withoutPayload(), mode, "Block space refused state write");
                    if (state.payload().isPresent()) {
                        withPayloads.add(entry);
                    }
                }
                for (Map.Entry<Cell, BlockStateData> entry : withPayloads) {
                    requireStateApplied(space, entry.getKey(), entry.getValue(), mode, "Block space refused payload write");
                }
            };
            if (insideBulkEdit) {
                installAction.run();
            } else {
                space.runBulkStructureEdit(installAction);
            }
        }

        public void putAttachment(Cell cell, AttachmentData attachment) {
            ensureOpen();
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(attachment, "attachment");
            UUID id = attachment.attachmentId();
            if (!priorAttachments.containsKey(id)) {
                Optional<AttachmentData> existing = findAttachmentAt(cell, id);
                Cell priorAnchor = cell;
                if (existing.isEmpty()) {
                    existing = space.attachment(id);
                    if (existing.isPresent()) {
                        priorAnchor = existing.get().anchorCell().orElse(cell);
                    }
                }
                priorAttachments.put(id, new SavedAttachment(priorAnchor, existing.orElse(null)));
            }
            space.putAttachment(cell, attachment);
        }

        public boolean removeAttachment(Cell knownAnchorCell, UUID attachmentId) {
            ensureOpen();
            Objects.requireNonNull(knownAnchorCell, "knownAnchorCell");
            Objects.requireNonNull(attachmentId, "attachmentId");
            if (!priorAttachments.containsKey(attachmentId)) {
                Optional<AttachmentData> existing = findAttachmentAt(knownAnchorCell, attachmentId);
                if (existing.isEmpty()) {
                    existing = space.attachment(attachmentId);
                }
                if (existing.isPresent()) {
                    Cell priorAnchor = existing.get().anchorCell().orElse(knownAnchorCell);
                    priorAttachments.put(attachmentId, new SavedAttachment(priorAnchor, existing.get()));
                }
            }
            return space.removeAttachment(attachmentId);
        }

        /** Removes an outside touching attachment while recording its exact original anchor for rollback. */
        public boolean removeTouchingAttachment(TouchingAttachment touching) {
            ensureOpen();
            Objects.requireNonNull(touching, "touching");
            UUID id = touching.attachment().attachmentId();
            if (!priorAttachments.containsKey(id)) {
                AttachmentData original = reanchorAttachment(touching.attachment(), touching.originalAnchorCell());
                priorAttachments.put(id, new SavedAttachment(touching.originalAnchorCell(), original));
            }
            return space.removeAttachment(id);
        }

        public void commit() {
            if (rolledBack) {
                throw new IllegalStateException("Cannot commit a rolled-back transaction");
            }
            committed = true;
        }

        /**
         * Rolls back all recorded block and attachment changes in reverse order using two-phase
         * block restoration. Safe to call multiple times (no-op after first rollback or commit).
         */
        public void rollback() {
            if (committed || rolledBack) {
                return;
            }
            rolledBack = true;
            if (priorBlocks.isEmpty() && priorAttachments.isEmpty()) {
                return;
            }
            List<Throwable> errors = new ArrayList<>();
            try {
                space.runBulkStructureEdit(() -> {
                    List<Map.Entry<Cell, BlockStateData>> blockEntries = new ArrayList<>(priorBlocks.entrySet());
                    List<Map.Entry<Cell, BlockStateData>> payloadEntries = new ArrayList<>();
                    // Phase 1: restore bare block states in reverse order.
                    for (int i = blockEntries.size() - 1; i >= 0; i--) {
                        Map.Entry<Cell, BlockStateData> e = blockEntries.get(i);
                        try {
                            BlockStateData prior = e.getValue();
                            requireStateApplied(space, e.getKey(), prior.withoutPayload(), mode,
                                    "Rollback failed restoring block state");
                            if (prior.payload().isPresent()) {
                                payloadEntries.add(e);
                            }
                        } catch (Throwable t) {
                            errors.add(t);
                        }
                    }
                    // Phase 2: restore payloads/BEs once all neighbor block states exist.
                    for (Map.Entry<Cell, BlockStateData> e : payloadEntries) {
                        try {
                            requireStateApplied(space, e.getKey(), e.getValue(), mode,
                                    "Rollback failed restoring block payload");
                        } catch (Throwable t) {
                            errors.add(t);
                        }
                    }
                    // Restore attachments in reverse order.
                    List<Map.Entry<UUID, SavedAttachment>> attEntries = new ArrayList<>(priorAttachments.entrySet());
                    for (int i = attEntries.size() - 1; i >= 0; i--) {
                        Map.Entry<UUID, SavedAttachment> e = attEntries.get(i);
                        try {
                            SavedAttachment saved = e.getValue();
                            if (saved.prior() == null) {
                                space.removeAttachment(e.getKey());
                            } else {
                                space.putAttachment(saved.anchorCell(), saved.prior());
                            }
                        } catch (Throwable t) {
                            errors.add(t);
                        }
                    }
                });
            } catch (Throwable outer) {
                errors.add(outer);
            }
            if (!errors.isEmpty()) {
                IllegalStateException ex = new IllegalStateException(
                        "BlockSpaceOps transaction rollback encountered " + errors.size() + " error(s)");
                for (Throwable t : errors) {
                    ex.addSuppressed(t);
                }
                throw ex;
            }
        }

        @Override
        public void close() {
            if (!committed && !rolledBack) {
                rollback();
            }
        }

        private BlockStateData recordBlockIfAbsent(Cell cell) {
            BlockStateData existing = priorBlocks.get(cell);
            if (existing != null) {
                return existing;
            }
            BlockStateData current = space.getBlock(cell);
            priorBlocks.put(cell, current);
            return current;
        }

        private Optional<AttachmentData> findAttachmentAt(Cell cell, UUID id) {
            Collection<AttachmentData> atts = space.attachmentsAt(cell);
            if (atts != null) {
                for (AttachmentData a : atts) {
                    if (id.equals(a.attachmentId())) {
                        return Optional.of(a);
                    }
                }
            }
            return Optional.empty();
        }

        private void ensureOpen() {
            if (committed) {
                throw new IllegalStateException("Transaction already committed");
            }
            if (rolledBack) {
                throw new IllegalStateException("Transaction already rolled back");
            }
        }
    }

    // =========================================================================
    // 4. Region Copy / Rotate & Coordinate Helpers
    // =========================================================================

    /** Number of clockwise 90-degree turns from canonical {@link Face#NORTH} to {@code horizontalFacing}. */
    public static int cwStepsFromNorth(Face horizontalFacing) {
        if (horizontalFacing == null) return 0;
        return switch (horizontalFacing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
    }

    /** Rotates a relative cell coordinate {@code (x, y, z)} CW around Y origin {@code (0, 0, 0)}. */
    public static Cell rotateCellCW(Cell relative, int cwSteps) {
        Objects.requireNonNull(relative, "relative");
        int s = CellPayload.normalizeQuarterTurns(cwSteps);
        return switch (s) {
            case 1 -> new Cell(-relative.z(), relative.y(), relative.x());
            case 2 -> new Cell(-relative.x(), relative.y(), -relative.z());
            case 3 -> new Cell(relative.z(), relative.y(), -relative.x());
            default -> relative;
        };
    }

    /** Rotates a {@link Face} CW around Y ({@link Face#UP}/{@link Face#DOWN} unchanged). */
    public static Face rotateFaceCW(Face face, int cwSteps) {
        Objects.requireNonNull(face, "face");
        int s = CellPayload.normalizeQuarterTurns(cwSteps);
        if (s == 0 || face == Face.UP || face == Face.DOWN) {
            return face;
        }
        Face cur = face;
        for (int i = 0; i < s; i++) {
            cur = switch (cur) {
                case NORTH -> Face.EAST;
                case EAST -> Face.SOUTH;
                case SOUTH -> Face.WEST;
                case WEST -> Face.NORTH;
                default -> cur;
            };
        }
        return cur;
    }

    /** Maps a local relative cell into world coordinates rotated CW around {@code origin}. */
    public static Cell toWorldCell(Cell origin, Cell localRelative, int cwSteps) {
        Objects.requireNonNull(origin, "origin");
        Cell r = rotateCellCW(localRelative, cwSteps);
        return new Cell(origin.x() + r.x(), origin.y() + r.y(), origin.z() + r.z());
    }

    /** Inverse of {@link #toWorldCell(Cell, Cell, int)}: maps a world cell into canonical local coordinates. */
    public static Cell toLocalCell(Cell origin, Cell worldCell, int cwSteps) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(worldCell, "worldCell");
        Cell rel = new Cell(worldCell.x() - origin.x(), worldCell.y() - origin.y(), worldCell.z() - origin.z());
        return rotateCellCW(rel, -cwSteps);
    }

    /** Expands a finite bounded {@link AABB} into all integer cells covered by it (capped at {@link BlockSpace#MAX_TOUCHING_REGION_CELLS}). */
    public static List<Cell> cellsInRegion(AABB region) {
        Objects.requireNonNull(region, "region");
        if (!Double.isFinite(region.minX()) || !Double.isFinite(region.minY()) || !Double.isFinite(region.minZ())
                || !Double.isFinite(region.maxX()) || !Double.isFinite(region.maxY()) || !Double.isFinite(region.maxZ())) {
            return List.of();
        }
        int ix0 = (int) Math.floor(region.minX());
        int iy0 = (int) Math.floor(region.minY());
        int iz0 = (int) Math.floor(region.minZ());
        int ix1 = (int) Math.ceil(region.maxX()) - 1;
        int iy1 = (int) Math.ceil(region.maxY()) - 1;
        int iz1 = (int) Math.ceil(region.maxZ()) - 1;
        if (ix1 < ix0 || iy1 < iy0 || iz1 < iz0) {
            return List.of();
        }
        long dx = (long) ix1 - ix0 + 1L;
        long dy = (long) iy1 - iy0 + 1L;
        long dz = (long) iz1 - iz0 + 1L;
        if (dx <= 0L || dy <= 0L || dz <= 0L
                || dx > BlockSpace.MAX_TOUCHING_REGION_CELLS
                || dy > BlockSpace.MAX_TOUCHING_REGION_CELLS
                || dz > BlockSpace.MAX_TOUCHING_REGION_CELLS
                || dx * dy > BlockSpace.MAX_TOUCHING_REGION_CELLS
                || dx * dy * dz > BlockSpace.MAX_TOUCHING_REGION_CELLS) {
            throw new IllegalArgumentException("Region exceeds maximum cell count: " + dx + "x" + dy + "x" + dz);
        }
        List<Cell> cells = new ArrayList<>((int) (dx * dy * dz));
        for (int x = ix0; x <= ix1; x++) {
            for (int y = iy0; y <= iy1; y++) {
                for (int z = iz0; z <= iz1; z++) {
                    cells.add(new Cell(x, y, z));
                }
            }
        }
        return List.copyOf(cells);
    }

    /**
     * Re-anchors an attachment onto {@code targetAnchorCell} while preserving world-space placement.
     * For {@link StickerAttachmentPayload}, shifts planar {@code (offsetU, offsetV)} by the exact
     * projection of {@code (oldAnchor - targetAnchor)} onto the sticker face's {@code (U, V)} basis.
     */
    public static AttachmentData reanchorAttachment(AttachmentData attachment, Cell targetAnchorCell) {
        Objects.requireNonNull(attachment, "attachment");
        Objects.requireNonNull(targetAnchorCell, "targetAnchorCell");
        if (attachment.payload() instanceof StickerAttachmentPayload s) {
            if (s.anchorCell().equals(targetAnchorCell)) {
                return attachment;
            }
            Vec delta = new Vec(
                    s.anchorCell().x() - targetAnchorCell.x(),
                    s.anchorCell().y() - targetAnchorCell.y(),
                    s.anchorCell().z() - targetAnchorCell.z());
            float du = (float) delta.dot(stickerAxisU(s.faceDir()));
            float dv = (float) delta.dot(stickerAxisV(s.faceDir()));
            StickerAttachmentPayload next = s.kind() == StickerAttachmentPayload.Kind.WINDOW
                    ? new StickerAttachmentPayload(
                            s.id(), s.kind(), s.faceDir(), targetAnchorCell,
                            s.window().withOffset(s.window().offsetU() + du, s.window().offsetV() + dv),
                            s.decal(), s.revision())
                    : new StickerAttachmentPayload(
                            s.id(), s.kind(), s.faceDir(), targetAnchorCell,
                            s.window(),
                            s.decal().withOffset(s.decal().offsetU() + du, s.decal().offsetV() + dv),
                            s.revision());
            return attachment.withPayload(next);
        }
        return attachment;
    }

    /**
     * Pure-Java region copy + CW rotation transforming every block via {@link BlockStateData#rotateCW(int)}
     * and every attachment (including folded outside touching attachments) via {@link AttachmentData#rotateCW(int, Cell)}.
     */
    public static RegionSnapshot copyAndRotate(
            RegionSnapshot source,
            Cell sourceOrigin,
            Cell targetOrigin,
            int cwSteps,
            boolean mintNewAttachmentIds) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(sourceOrigin, "sourceOrigin");
        Objects.requireNonNull(targetOrigin, "targetOrigin");
        if (source.isEmpty()) {
            return RegionSnapshot.EMPTY;
        }
        int s = CellPayload.normalizeQuarterTurns(cwSteps);

        Map<Cell, BlockStateData> outBlocks = new LinkedHashMap<>(source.blocks().size());
        for (Map.Entry<Cell, BlockStateData> entry : source.blocks().entrySet()) {
            Cell dstCell = mapCell(entry.getKey(), sourceOrigin, targetOrigin, s);
            outBlocks.put(dstCell, entry.getValue().rotateCW(s));
        }

        Map<Cell, List<AttachmentData>> outAtts = new LinkedHashMap<>();
        for (Map.Entry<Cell, List<AttachmentData>> entry : source.attachments().entrySet()) {
            Cell dstCell = mapCell(entry.getKey(), sourceOrigin, targetOrigin, s);
            List<AttachmentData> bucket = outAtts.computeIfAbsent(dstCell, k -> new ArrayList<>());
            for (AttachmentData att : entry.getValue()) {
                AttachmentData rotated = att.rotateCW(s, dstCell);
                if (mintNewAttachmentIds) {
                    rotated = rotated.withId(UUID.randomUUID());
                }
                bucket.add(rotated);
            }
        }
        for (TouchingAttachment ta : source.outsideAttachments()) {
            Cell dstHost = mapCell(ta.hostCell(), sourceOrigin, targetOrigin, s);
            AttachmentData rotated = ta.attachment().rotateCW(s, dstHost);
            if (mintNewAttachmentIds) {
                rotated = rotated.withId(UUID.randomUUID());
            }
            outAtts.computeIfAbsent(dstHost, k -> new ArrayList<>()).add(rotated);
        }
        return new RegionSnapshot(outBlocks, outAtts, List.of());
    }

    /** Captures {@code sourceWorldCells} from {@code sourceSpace} and returns a rotated copy centered at {@code targetOrigin}. */
    public static RegionSnapshot copyAndRotate(
            BlockSpace sourceSpace,
            Collection<Cell> sourceWorldCells,
            Cell sourceOrigin,
            Cell targetOrigin,
            int cwSteps,
            boolean includeOutsideTouching,
            boolean mintNewAttachmentIds) {
        RegionSnapshot captured = capture(sourceSpace, sourceWorldCells, includeOutsideTouching);
        return copyAndRotate(captured, sourceOrigin, targetOrigin, cwSteps, mintNewAttachmentIds);
    }

    /**
     * Atomically installs a {@link RegionSnapshot} into {@code targetSpace} using two-phase block placement
     * and full rollback on any conflict or write error.
     */
    public static void placeRegionAtomically(
            BlockSpace targetSpace, RegionSnapshot region, WriteMode mode, boolean requireVacant) {
        Objects.requireNonNull(targetSpace, "targetSpace");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(mode, "mode");
        if (region.isEmpty()) {
            return;
        }
        if (requireVacant) {
            List<Cell> conflicts = findConflicts(targetSpace, region.blocks());
            if (!conflicts.isEmpty()) {
                throw new IllegalStateException(
                        "Target region has " + conflicts.size() + " occupied/out-of-bounds cell(s), first="
                                + conflicts.get(0));
            }
        }
        runAtomic(targetSpace, mode, tx -> {
            tx.installTwoPhase(region.blocks());
            for (Map.Entry<Cell, List<AttachmentData>> entry : region.attachments().entrySet()) {
                Cell cell = entry.getKey();
                for (AttachmentData att : entry.getValue()) {
                    tx.putAttachment(cell, att);
                }
            }
            for (TouchingAttachment ta : region.outsideAttachments()) {
                tx.putAttachment(ta.hostCell(), ta.attachment());
            }
        });
    }

    // =========================================================================
    // 5. Content-Addressed Asset Reference Harvesting
    // =========================================================================

    public static Set<AssetHash> collectReferencedAssets(BlockStateData state) {
        return state == null ? Set.of() : state.referencedAssets();
    }

    public static Set<AssetHash> collectReferencedAssets(AttachmentData attachment) {
        return attachment == null ? Set.of() : attachment.referencedAssets();
    }

    /** Collects every distinct SHA-256 {@link AssetHash} referenced by blocks and attachments in {@code snapshot}. */
    public static Set<AssetHash> collectReferencedAssets(RegionSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (snapshot.isEmpty()) {
            return Set.of();
        }
        Set<AssetHash> out = new LinkedHashSet<>();
        for (BlockStateData state : snapshot.blocks().values()) {
            out.addAll(state.referencedAssets());
        }
        for (List<AttachmentData> list : snapshot.attachments().values()) {
            for (AttachmentData att : list) {
                out.addAll(att.referencedAssets());
            }
        }
        for (TouchingAttachment ta : snapshot.outsideAttachments()) {
            out.addAll(ta.attachment().referencedAssets());
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    /** Collects every distinct SHA-256 {@link AssetHash} referenced across {@code cells} in {@code space}. */
    public static Set<AssetHash> collectReferencedAssets(
            BlockSpace space, Collection<Cell> cells, boolean includeOutsideTouching) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cells, "cells");
        if (cells.isEmpty()) {
            return Set.of();
        }
        Set<AssetHash> out = new LinkedHashSet<>();
        Set<Cell> uniqueCells = new LinkedHashSet<>(cells.size());
        for (Cell cell : cells) {
            if (cell == null || !uniqueCells.add(cell)) continue;
            BlockStateData state = space.getBlock(cell);
            if (!state.isAir()) {
                out.addAll(state.referencedAssets());
            }
            Collection<AttachmentData> atts = space.attachmentsAt(cell);
            if (atts != null) {
                for (AttachmentData att : atts) {
                    out.addAll(att.referencedAssets());
                }
            }
        }
        if (includeOutsideTouching) {
            List<TouchingAttachment> outside = space.touchingAttachmentsOutside(uniqueCells);
            if (outside != null) {
                for (TouchingAttachment ta : outside) {
                    out.addAll(ta.attachment().referencedAssets());
                }
            }
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    /** Collects every distinct SHA-256 {@link AssetHash} referenced across {@link BlockSpace#enumeratedCells()}. */
    public static Set<AssetHash> collectReferencedAssets(BlockSpace space) {
        Objects.requireNonNull(space, "space");
        return collectReferencedAssets(space, space.enumeratedCells(), false);
    }

    // =========================================================================
    // Internal Pure-Java Helpers
    // =========================================================================

    private static Cell mapCell(Cell worldCell, Cell sourceOrigin, Cell targetOrigin, int cwSteps) {
        Cell rel = new Cell(
                worldCell.x() - sourceOrigin.x(),
                worldCell.y() - sourceOrigin.y(),
                worldCell.z() - sourceOrigin.z());
        Cell rot = rotateCellCW(rel, cwSteps);
        return new Cell(targetOrigin.x() + rot.x(), targetOrigin.y() + rot.y(), targetOrigin.z() + rot.z());
    }

    private static Vec stickerAxisU(Face face) {
        return switch (face) {
            case NORTH -> new Vec(-1, 0, 0);
            case SOUTH -> new Vec(1, 0, 0);
            case EAST -> new Vec(0, 0, -1);
            case WEST -> new Vec(0, 0, 1);
            case UP, DOWN -> new Vec(1, 0, 0);
        };
    }

    private static Vec stickerAxisV(Face face) {
        return switch (face) {
            case UP -> new Vec(0, 0, -1);
            case DOWN -> new Vec(0, 0, 1);
            default -> new Vec(0, 1, 0);
        };
    }

    private static RuntimeException rethrowUnchecked(Throwable t) {
        if (t instanceof RuntimeException re) {
            return re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        return new IllegalStateException(t);
    }
}
