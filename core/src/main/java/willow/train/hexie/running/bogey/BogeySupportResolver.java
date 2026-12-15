package willow.train.hexie.running.bogey;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;

/**
 * Pure-Java port of {@code AssemblyBogeySupport}, {@code HeadBogey} mount resolution, and
 * {@code SnapshotFloorInteraction} carriage-bogey index matching over unified {@link BlockSpace},
 * {@link BogeyCellData}, {@link HeadCellData.Crh2Head}, and {@link HeadLayoutMath}.
 *
 * <p>Supports BOTH standalone bogey blocks (all 16 built-ins plus registered addon bogeys) AND
 * static/running {@code crh2a_head} integrated DT206 bogeys ({@code crh2a_head_floor} with
 * {@code part == 17} resolving to its root {@code crh2a_head} when {@code bogeyEnabled == true}
 * and horizontal {@code facing} matches).
 */
public final class BogeySupportResolver {
    public static final BlockId CRH2A_HEAD_BLOCK = BlockId.hexie("crh2a_head");
    public static final BlockId CRH2A_PHYSICAL_HEAD_BLOCK = BlockId.hexie("crh2a_physical_head");
    public static final BlockId CRH2A_HEAD_FLOOR_BLOCK = BlockId.hexie("crh2a_head_floor");
    public static final BlockId DT206_BOGEY_BLOCK = BlockId.hexie("dt206_bogey");

    public static final int CRH2A_BOGEY_PART = HeadLayoutMath.CRH2A_BOGEY_PART;
    public static final double MATCH_TOLERANCE_BLOCKS = 0.6;

    private static final Map<BlockId, BuiltinBogeyModel> BUILTIN_BOGEY_BLOCKS;
    static {
        Map<BlockId, BuiltinBogeyModel> map = new LinkedHashMap<>();
        for (BuiltinBogeyModel model : BuiltinBogeyModel.values()) {
            String blockPath = model == BuiltinBogeyModel.CW2
                    ? "hx_standard_bogey"
                    : (model.id().path() + "_bogey");
            map.put(BlockId.hexie(blockPath), model);
        }
        BUILTIN_BOGEY_BLOCKS = Map.copyOf(map);
    }

    /**
     * Pure-Java equivalent of {@code AssemblyBogeySupport}: describes a resolved bogey support whose
     * {@link #ownerCell()} is the real owning block in the {@link BlockSpace} (the standalone bogey
     * itself, or the root {@code crh2a_head} for an integrated head bogey) and whose {@link #mountCell()}
     * is the bogey support position (the standalone bogey cell, or the {@code part == 17} head floor cell).
     */
    public record ResolvedSupport(
            Cell ownerCell,
            Cell mountCell,
            BlockStateData effectiveBogeyState,
            BogeyCellData bogeyData,
            boolean headMounted,
            boolean xAxis,
            boolean integratedHead
    ) {
        public ResolvedSupport {
            Objects.requireNonNull(ownerCell, "ownerCell");
            Objects.requireNonNull(mountCell, "mountCell");
            Objects.requireNonNull(effectiveBogeyState, "effectiveBogeyState");
            Objects.requireNonNull(bogeyData, "bogeyData");
        }

        public boolean isStandalone() {
            return !integratedHead && ownerCell.equals(mountCell);
        }
    }

    /**
     * Deterministically matched bogey mount inside a live {@link CarriageDefinition}, independent of
     * {@link BlockSpace} cell iteration order.
     */
    public record OwnedBogeyMount(
            int bogeyIndex,
            UUID bogeyId,
            Cell ownerCell,
            Cell mountCell,
            boolean headMounted,
            boolean xAxis
    ) {
        public OwnedBogeyMount {
            if (bogeyIndex < 0) throw new IllegalArgumentException("bogeyIndex must be non-negative: " + bogeyIndex);
            Objects.requireNonNull(bogeyId, "bogeyId");
            Objects.requireNonNull(ownerCell, "ownerCell");
            Objects.requireNonNull(mountCell, "mountCell");
        }
    }

    /**
     * Pure-Java extension point matching {@code OwnedBogeyMount} for custom multi-block structures
     * whose root cell supplies an optional bogey at a member cell.
     */
    public interface MountProvider {
        boolean isBogeyMount(BlockStateData state);

        Cell bogeyOwner(Cell position, BlockStateData state);

        BlockStateData bogeyState(BlockStateData ownerState);

        Optional<BogeyCellData> bogeyData(BlockStateData ownerState);
    }

    private BogeySupportResolver() {}

    /** True if {@code blockId} is one of the 16 built-in standalone bogey blocks. */
    public static boolean isBuiltinBogeyBlock(BlockId blockId) {
        return blockId != null && BUILTIN_BOGEY_BLOCKS.containsKey(blockId);
    }

    /** Resolves the canonical built-in bogey model for one of the 16 standalone bogey blocks, if any. */
    public static Optional<BuiltinBogeyModel> builtinBogeyModel(BlockId blockId) {
        return blockId == null ? Optional.empty() : Optional.ofNullable(BUILTIN_BOGEY_BLOCKS.get(blockId));
    }

    /** True if {@code state} is a {@code crh2a_head} (or {@code crh2a_physical_head}) root block. */
    public static boolean isCrh2aHeadRoot(BlockStateData state) {
        if (state == null || state.isAir()) return false;
        BlockId id = state.blockId();
        return CRH2A_HEAD_BLOCK.equals(id) || CRH2A_PHYSICAL_HEAD_BLOCK.equals(id);
    }

    /** True if {@code state} is a {@code crh2a_head_floor} cell at {@code part == 17}. */
    public static boolean isCrh2aHeadBogeyFloor(BlockStateData state) {
        return state != null
                && CRH2A_HEAD_FLOOR_BLOCK.equals(state.blockId())
                && state.intProperty("part", -1) == CRH2A_BOGEY_PART;
    }

    /**
     * Exact CRH2A integrated bogey mount cell from its head root and horizontal facing,
     * verbatim from {@code HeadBogey.mount(root, facing)} + {@code HeadGeometry.offset(17, facing)}.
     */
    public static Cell crh2aHeadMountCell(Cell headRoot, Face headFacing) {
        Objects.requireNonNull(headRoot, "headRoot");
        Face horizontal = HeadLayoutMath.normalizeHorizontal(headFacing);
        Cell offset = HeadLayoutMath.offset45(CRH2A_BOGEY_PART, horizontal);
        return new Cell(headRoot.x() + offset.x(), headRoot.y() + offset.y(), headRoot.z() + offset.z());
    }

    /** Inverse of {@link #crh2aHeadMountCell(Cell, Face)}: recovers the head root cell from a {@code part == 17} floor cell. */
    public static Cell crh2aHeadRootFromMount(Cell mountCell, Face floorFacing) {
        Objects.requireNonNull(mountCell, "mountCell");
        Face horizontal = HeadLayoutMath.normalizeHorizontal(floorFacing);
        Cell offset = HeadLayoutMath.offset45(CRH2A_BOGEY_PART, horizontal);
        return new Cell(mountCell.x() - offset.x(), mountCell.y() - offset.y(), mountCell.z() - offset.z());
    }

    /**
     * Logical effective bogey state for a CRH2A integrated head bogey ({@code hexie:dt206_bogey},
     * {@code axis=x|z}, {@code head_mounted=true}), matching {@code HeadBogey.state(facing)}.
     * Never placed into the world.
     */
    public static BlockStateData effectiveCrh2aHeadBogeyState(Face headFacing, BogeyCellData bogeyData) {
        Face horizontal = HeadLayoutMath.normalizeHorizontal(headFacing);
        String axis = BogeyTuning.isXAxis(horizontal) ? "x" : "z";
        BogeyCellData data = (bogeyData != null ? bogeyData : BogeyCellData.defaultHeadBogey(horizontal))
                .withHeadMounted(true);
        return new BlockStateData(
                DT206_BOGEY_BLOCK,
                Map.of("axis", axis, "head_mounted", "true"),
                Optional.of(data));
    }

    public static boolean isSupport(BlockSpace space, Cell pos) {
        return resolve(space, pos, null, List.of()).isPresent();
    }

    public static boolean isSupport(BlockSpace space, Cell pos, BogeyRegistry registry) {
        return resolve(space, pos, registry, List.of()).isPresent();
    }

    public static Optional<ResolvedSupport> resolve(BlockSpace space, Cell pos) {
        return resolve(space, pos, null, List.of());
    }

    public static Optional<ResolvedSupport> resolve(BlockSpace space, Cell pos, BogeyRegistry registry) {
        return resolve(space, pos, registry, List.of());
    }

    /**
     * Resolves a bogey support at {@code pos} inside {@code space} (either static world or running
     * carriage {@link BlockSpace}), verbatim to {@code AssemblyBogeySupport.resolve}.
     */
    public static Optional<ResolvedSupport> resolve(
            BlockSpace space,
            Cell pos,
            BogeyRegistry registry,
            List<MountProvider> customProviders) {
        if (space == null || pos == null || !space.inBounds(pos)) {
            return Optional.empty();
        }
        BlockStateData state = space.getBlock(pos);
        if (state == null || state.isAir()) {
            return Optional.empty();
        }

        // 1. Standalone bogey block (built-in, registered addon, or carrying BogeyCellData)
        if (isStandaloneBogey(state, registry)) {
            BogeyCellData rawData = state.payloadAs(BogeyCellData.class)
                    .orElseGet(() -> defaultStandaloneBogeyData(state, registry));
            boolean headMounted = state.booleanProperty("head_mounted", rawData.headMounted());
            BogeyCellData data = rawData.headMounted() == headMounted
                    ? rawData
                    : rawData.withHeadMounted(headMounted);
            boolean xAxis = isXAxisState(state);
            return Optional.of(new ResolvedSupport(pos, pos, state, data, headMounted, xAxis, false));
        }

        // 1b. Arbitrary-block bogey attachment (BogeyToolItem creates a bogey using any block as the floor)
        BogeyAttachmentPayload attached = findBogeyAttachment(space, pos);
        if (attached != null) {
            BogeyCellData data = attached.bogey().withHeadMounted(false);
            BlockStateData effective = effectiveAttachedBogeyState(data, attached.xAxis(), registry);
            return Optional.of(new ResolvedSupport(pos, pos, effective, data, false, attached.xAxis(), false));
        }

        // 2. Optional custom OwnedBogeyMount providers
        if (customProviders != null) {
            for (MountProvider provider : customProviders) {
                if (provider == null || !provider.isBogeyMount(state)) continue;
                Cell root = provider.bogeyOwner(pos, state);
                if (root == null || !space.inBounds(root)) return Optional.empty();
                BlockStateData ownerState = space.getBlock(root);
                if (ownerState == null || ownerState.isAir()) return Optional.empty();
                Optional<BogeyCellData> dataOpt = provider.bogeyData(ownerState);
                if (dataOpt.isEmpty()) return Optional.empty();
                BlockStateData effective = provider.bogeyState(ownerState);
                if (effective == null || effective.isAir()) return Optional.empty();
                BogeyCellData data = dataOpt.get();
                boolean headMounted = effective.booleanProperty("head_mounted", data.headMounted());
                boolean xAxis = isXAxisState(effective);
                return Optional.of(new ResolvedSupport(root, pos, effective, data, headMounted, xAxis, !root.equals(pos)));
            }
        }

        // 3. CRH2A integrated head bogey: crh2a_head_floor (part == 17) -> root crh2a_head
        if (!isCrh2aHeadBogeyFloor(state)) {
            return Optional.empty();
        }
        Face floorFacing = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
        if (floorFacing == null) {
            return Optional.empty();
        }
        Cell root = crh2aHeadRootFromMount(pos, floorFacing);
        if (!space.inBounds(root)) {
            return Optional.empty();
        }
        BlockStateData ownerState = space.getBlock(root);
        if (!isCrh2aHeadRoot(ownerState)) {
            return Optional.empty();
        }
        Face rootFacing = BlockStateData.parseHorizontalFace(ownerState.properties().get("facing"));
        if (rootFacing != floorFacing || !crh2aHeadMountCell(root, rootFacing).equals(pos)) {
            return Optional.empty();
        }
        Optional<HeadCellData.Crh2Head> headOpt = ownerState.payloadAs(HeadCellData.Crh2Head.class);
        if (headOpt.isEmpty() || !headOpt.get().bogeyEnabled()) {
            return Optional.empty();
        }
        BogeyCellData bogeyData = headOpt.get().bogey().withHeadMounted(true);
        BlockStateData effective = effectiveCrh2aHeadBogeyState(rootFacing, bogeyData);
        return Optional.of(new ResolvedSupport(
                root, pos, effective, bogeyData, true, BogeyTuning.isXAxis(rootFacing), true));
    }

    /**
     * Resolves the integrated CRH2A head bogey starting from a {@code crh2a_head} root cell
     * (useful when scanning head roots directly; requires {@code bogeyEnabled == true} and matching
     * {@code part == 17} floor cell at {@link #crh2aHeadMountCell(Cell, Face)}).
     */
    public static Optional<ResolvedSupport> resolveFromCrh2aHeadRoot(BlockSpace space, Cell rootCell) {
        if (space == null || rootCell == null || !space.inBounds(rootCell)) {
            return Optional.empty();
        }
        BlockStateData ownerState = space.getBlock(rootCell);
        if (!isCrh2aHeadRoot(ownerState)) {
            return Optional.empty();
        }
        Face rootFacing = BlockStateData.parseHorizontalFace(ownerState.properties().get("facing"));
        if (rootFacing == null) {
            return Optional.empty();
        }
        Optional<HeadCellData.Crh2Head> headOpt = ownerState.payloadAs(HeadCellData.Crh2Head.class);
        if (headOpt.isEmpty() || !headOpt.get().bogeyEnabled()) {
            return Optional.empty();
        }
        Cell mountCell = crh2aHeadMountCell(rootCell, rootFacing);
        if (!space.inBounds(mountCell)) {
            return Optional.empty();
        }
        BlockStateData floorState = space.getBlock(mountCell);
        if (!isCrh2aHeadBogeyFloor(floorState)) {
            return Optional.empty();
        }
        if (BlockStateData.parseHorizontalFace(floorState.properties().get("facing")) != rootFacing) {
            return Optional.empty();
        }
        BogeyCellData bogeyData = headOpt.get().bogey().withHeadMounted(true);
        BlockStateData effective = effectiveCrh2aHeadBogeyState(rootFacing, bogeyData);
        return Optional.of(new ResolvedSupport(
                rootCell, mountCell, effective, bogeyData, true, BogeyTuning.isXAxis(rootFacing), true));
    }

    /** Enumerates all resolved bogey supports inside a bounded {@link BlockSpace} (e.g. a running carriage). */
    public static List<ResolvedSupport> enumerateSupports(BlockSpace space) {
        return enumerateSupports(space, null);
    }

    public static List<ResolvedSupport> enumerateSupports(BlockSpace space, BogeyRegistry registry) {
        Objects.requireNonNull(space, "space");
        List<ResolvedSupport> supports = new ArrayList<>();
        Set<Cell> seenMounts = new LinkedHashSet<>();
        for (Cell cell : space.enumeratedCells()) {
            resolve(space, cell, registry).ifPresent(support -> {
                if (seenMounts.add(support.mountCell())) {
                    supports.add(support);
                }
            });
        }
        return List.copyOf(supports);
    }

    /**
     * Writes updated {@link BogeyCellData} back to the real owning cell of {@code support} in
     * {@code space} (updating {@link HeadCellData.Crh2Head#withBogey(boolean, BogeyCellData)} for an
     * integrated CRH2A head bogey, or replacing the standalone bogey's {@link BogeyCellData} payload).
     */
    public static boolean writeBogeyData(BlockSpace space, ResolvedSupport support, BogeyCellData updated) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(support, "support");
        Objects.requireNonNull(updated, "updated");
        Cell owner = support.ownerCell();
        if (!space.inBounds(owner)) {
            return false;
        }
        BlockStateData ownerState = space.getBlock(owner);
        if (ownerState == null || ownerState.isAir()) {
            return false;
        }
        if (support.integratedHead()) {
            if (!isCrh2aHeadRoot(ownerState)) {
                return false;
            }
            Optional<HeadCellData.Crh2Head> headOpt = ownerState.payloadAs(HeadCellData.Crh2Head.class);
            if (headOpt.isEmpty() || !headOpt.get().bogeyEnabled()) {
                return false;
            }
            HeadCellData.Crh2Head nextHead = headOpt.get().withBogey(true, updated.withHeadMounted(true));
            BlockStateData nextState = ownerState.withPayload(nextHead);
            return nextState.equals(ownerState) || space.setBlock(owner, nextState);
        }
        BogeyAttachmentPayload attached = findBogeyAttachment(space, owner);
        if (attached != null) {
            BogeyAttachmentPayload nextAttached = attached.withBogey(updated.withHeadMounted(false));
            if (nextAttached.equals(attached)) {
                return true;
            }
            space.putAttachment(owner, AttachmentData.bogey(nextAttached));
            return true;
        }
        if (!ownerState.blockId().equals(support.effectiveBogeyState().blockId())) {
            return false;
        }
        BlockStateData nextState = ownerState.withPayload(updated.withHeadMounted(support.headMounted()));
        return nextState.equals(ownerState) || space.setBlock(owner, nextState);
    }

    /** Finds the first {@link BogeyAttachmentPayload} bound to {@code cell} in {@code space}, or {@code null}. */
    public static BogeyAttachmentPayload findBogeyAttachment(BlockSpace space, Cell cell) {
        if (space == null || cell == null || !space.inBounds(cell)) return null;
        return findBogeyAttachment(space.attachmentsAt(cell));
    }

    public static BogeyAttachmentPayload findBogeyAttachment(Collection<AttachmentData> attachments) {
        for (AttachmentData att : attachments) {
            if (att != null && att.payload() instanceof BogeyAttachmentPayload bp) {
                return bp;
            }
        }
        return null;
    }

    /** Synthesizes the canonical standalone bogey {@link BlockStateData} for a {@link BogeyAttachmentPayload}. */
    public static BlockStateData effectiveAttachedBogeyState(BogeyCellData data, boolean xAxis, BogeyRegistry registry) {
        BlockId blockId = resolveBogeyBlockId(data != null ? data.bogeyTypeId() : "", registry);
        return new BlockStateData(
                blockId,
                Map.of("axis", xAxis ? "x" : "z", "head_mounted", "false"),
                Optional.ofNullable(data));
    }

    /** Resolves the canonical standalone bogey block ID for a bogey type ID (for bolster geometry &amp; resolver lookup). */
    public static BlockId resolveBogeyBlockId(String bogeyTypeId, BogeyRegistry registry) {
        if (bogeyTypeId != null && !bogeyTypeId.isBlank()) {
            if (registry != null) {
                try {
                    Optional<BogeyType> found = registry.find(BlockId.parse(bogeyTypeId));
                    if (found.isPresent()) return found.get().blockId();
                } catch (IllegalArgumentException ignored) {
                    // Fall through to built-in lookup
                }
            }
            for (Map.Entry<BlockId, BuiltinBogeyModel> e : BUILTIN_BOGEY_BLOCKS.entrySet()) {
                BuiltinBogeyModel m = e.getValue();
                if (m.id().toString().equalsIgnoreCase(bogeyTypeId) || m.id().path().equalsIgnoreCase(bogeyTypeId)) {
                    return e.getKey();
                }
            }
        }
        return BlockId.hexie("hx_standard_bogey");
    }

    public static boolean writeFloorHeight(BlockSpace space, ResolvedSupport support, int floorHeight) {
        if (!BogeyTuning.validHeight(floorHeight)) {
            throw new IllegalArgumentException("Floor height must be between 10 and 30: " + floorHeight);
        }
        return writeBogeyData(space, support, support.bogeyData().withFloorHeight(floorHeight));
    }

    public static boolean writeLongitudinal(BlockSpace space, ResolvedSupport support, int longitudinal) {
        if (!BogeyTuning.validLongitudinal(longitudinal)) {
            throw new IllegalArgumentException("Bogey offset must be -8..8: " + longitudinal);
        }
        return writeBogeyData(space, support, support.bogeyData().withLongitudinal(longitudinal));
    }

    public static boolean writeReversed(BlockSpace space, ResolvedSupport support, boolean reversed) {
        return writeBogeyData(space, support, support.bogeyData().withReversed(reversed));
    }

    /**
     * Applies one uniform floor height across EVERY resolved bogey support in a carriage {@link BlockSpace}
     * (matching {@code SnapshotFloorInteraction.apply}: one assembled carriage always changes floor height as a whole).
     */
    public static int writeCarriageFloorHeight(BlockSpace space, int floorHeight, BogeyRegistry registry) {
        if (!BogeyTuning.validHeight(floorHeight)) {
            throw new IllegalArgumentException("Floor height must be between 10 and 30: " + floorHeight);
        }
        int updated = 0;
        for (ResolvedSupport support : enumerateSupports(space, registry)) {
            if (writeFloorHeight(space, support, floorHeight)) {
                updated++;
            }
        }
        return updated;
    }

    /**
     * Rotates a horizontal block-space vector into the runtime's north-forward carriage frame,
     * verbatim from {@code VehicleAssemblyPreparer.northForward(Vec3, Direction)}.
     */
    public static Point3 northForward(Point3 offset, Face forward) {
        Objects.requireNonNull(offset, "offset");
        Objects.requireNonNull(forward, "forward");
        return switch (forward) {
            case NORTH -> new Point3(offset.x(), offset.y(), offset.z());
            case EAST -> new Point3(offset.z(), offset.y(), -offset.x());
            case SOUTH -> new Point3(-offset.x(), offset.y(), -offset.z());
            case WEST -> new Point3(-offset.z(), offset.y(), offset.x());
            default -> throw new IllegalArgumentException("Carriage forward direction must be horizontal: " + forward);
        };
    }

    /** Exact longitudinal shift delta in block-space coordinates for {@code oldLongitudinal -> newLongitudinal}. */
    public static Point3 longitudinalDelta(boolean xAxis, int oldLongitudinal, int newLongitudinal) {
        return BogeyTuning.longitudinalDisplacement(xAxis, newLongitudinal)
                .minus(BogeyTuning.longitudinalDisplacement(xAxis, oldLongitudinal));
    }

    /** Longitudinal shift delta rotated into the runtime's north-forward frame for a carriage with {@code carriageForward}. */
    public static Point3 longitudinalDeltaNorthForward(
            boolean xAxis, int oldLongitudinal, int newLongitudinal, Face carriageForward) {
        return northForward(longitudinalDelta(xAxis, oldLongitudinal, newLongitudinal), carriageForward);
    }

    /**
     * Deterministically matches a clicked carriage-local cell (standalone bogey cell OR CRH2A head
     * root/floor cell) to its exact index in {@link CarriageDefinition#baseBogeys()} by comparing
     * canonical {@link BogeyDefinition#mount()} {@code bodyPoint (x, z)} coordinates (within
     * {@link #MATCH_TOLERANCE_BLOCKS} = {@code 0.6m}, nearest tie-break), NEVER relying on unordered
     * map iteration order.
     */
    public static OptionalInt matchBogeyIndex(
            CarriageDefinition def,
            Cell localBlockCell,
            boolean headMounted,
            Cell headMountCell) {
        Objects.requireNonNull(def, "def");
        Objects.requireNonNull(localBlockCell, "localBlockCell");
        Cell effectiveMount = (headMounted && headMountCell != null) ? headMountCell : localBlockCell;

        // Tier 1: canonical block-center coordinates (cell + 0.5, matching CarriageAssemblyBench)
        OptionalInt centered = findNearestBogeyIndex(
                def.baseBogeys(),
                effectiveMount.x() + 0.5,
                effectiveMount.y() + 0.5,
                effectiveMount.z() + 0.5,
                MATCH_TOLERANCE_BLOCKS);
        if (centered.isPresent()) {
            return centered;
        }
        // Tier 2: integer-origin coordinates (cell + 0.0, matching VehicleAssemblyPreparer / unit tests)
        return findNearestBogeyIndex(
                def.baseBogeys(),
                effectiveMount.x(),
                effectiveMount.y(),
                effectiveMount.z(),
                MATCH_TOLERANCE_BLOCKS);
    }

    /**
     * Exact {@link ResolvedSupport}-aware overload of {@link #matchBogeyIndex(CarriageDefinition, Cell, boolean, Cell)}
     * incorporating the bogey's current longitudinal displacement for zero-error matching even on closely spaced bogeys.
     */
    public static OptionalInt matchBogeyIndex(CarriageDefinition def, ResolvedSupport support) {
        Objects.requireNonNull(def, "def");
        Objects.requireNonNull(support, "support");
        Cell mount = support.mountCell();
        Point3 disp = BogeyTuning.longitudinalDisplacement(support.xAxis(), support.bogeyData().longitudinal());

        OptionalInt centeredDisplaced = findNearestBogeyIndex(
                def.baseBogeys(),
                mount.x() + 0.5 + disp.x(),
                mount.y() + 0.5,
                mount.z() + 0.5 + disp.z(),
                MATCH_TOLERANCE_BLOCKS);
        if (centeredDisplaced.isPresent()) {
            return centeredDisplaced;
        }
        OptionalInt originDisplaced = findNearestBogeyIndex(
                def.baseBogeys(),
                mount.x() + disp.x(),
                mount.y(),
                mount.z() + disp.z(),
                MATCH_TOLERANCE_BLOCKS);
        if (originDisplaced.isPresent()) {
            return originDisplaced;
        }
        return matchBogeyIndex(def, mount, support.headMounted(), mount);
    }

    /**
     * Resolves {@code clickedCell} inside a carriage {@link BlockSpace} and matches it deterministically
     * to its {@link OwnedBogeyMount} inside {@code def}.
     */
    public static Optional<OwnedBogeyMount> resolveCarriageMount(
            CarriageDefinition def,
            BlockSpace space,
            Cell clickedCell,
            BogeyRegistry registry) {
        Objects.requireNonNull(def, "def");
        Optional<ResolvedSupport> supportOpt = resolve(space, clickedCell, registry);
        if (supportOpt.isEmpty()) {
            return Optional.empty();
        }
        ResolvedSupport support = supportOpt.get();
        OptionalInt indexOpt = matchBogeyIndex(def, support);
        if (indexOpt.isEmpty()) {
            return Optional.empty();
        }
        int index = indexOpt.getAsInt();
        UUID bogeyId = def.baseBogeys().get(index).id();
        return Optional.of(new OwnedBogeyMount(
                index,
                bogeyId,
                support.ownerCell(),
                support.mountCell(),
                support.headMounted(),
                support.xAxis()));
    }

    /** True if every bogey in {@code bogeys} shares the same integer {@code floorHeight}. */
    public static boolean hasUniformFloorHeight(List<BogeyCellData> bogeys) {
        if (bogeys == null || bogeys.size() <= 1) return true;
        int expected = Objects.requireNonNull(bogeys.get(0), "bogey").floorHeight();
        for (int i = 1; i < bogeys.size(); i++) {
            if (Objects.requireNonNull(bogeys.get(i), "bogey").floorHeight() != expected) {
                return false;
            }
        }
        return true;
    }

    /**
     * Resolves the uniform carriage-wide floor height ({@code 10..30}) across all carriage bogeys,
     * throwing {@link IllegalArgumentException} if bogeys disagree (verbatim {@code VehicleAssemblyPreparer}).
     */
    public static int carriageFloorHeight(List<BogeyCellData> bogeys) {
        if (bogeys == null || bogeys.isEmpty()) {
            return BogeyTuning.DEFAULT_HEIGHT;
        }
        int floorHeight = Objects.requireNonNull(bogeys.get(0), "bogey").floorHeight();
        for (int i = 1; i < bogeys.size(); i++) {
            int other = Objects.requireNonNull(bogeys.get(i), "bogey").floorHeight();
            if (other != floorHeight) {
                throw new IllegalArgumentException(
                        "同一节车厢的转向架地板高度设置不一致，请统一后再组装。");
            }
        }
        return floorHeight;
    }

    /**
     * Resolves the carriage-wide physical floor height offset in blocks across all carriage bogeys,
     * rejecting inconsistent bogey floor heights.
     */
    public static double carriageFloorOffset(List<BogeyCellData> bogeys) {
        return BogeyTuning.heightOffset(carriageFloorHeight(bogeys));
    }

    private static OptionalInt findNearestBogeyIndex(
            List<BogeyDefinition> bogeys, double targetX, double targetY, double targetZ, double tolerance) {
        double maxDistSq = tolerance * tolerance;
        int bestIndex = -1;
        double bestDistSq = Double.POSITIVE_INFINITY;
        double bestDy = Double.POSITIVE_INFINITY;

        for (int i = 0; i < bogeys.size(); i++) {
            Point3 bp = bogeys.get(i).mount().bodyPoint();
            double dx = bp.x() - targetX;
            double dz = bp.z() - targetZ;
            double distSq = dx * dx + dz * dz;
            if (distSq > maxDistSq + 1e-9) continue;
            double dy = Math.abs(bp.y() - targetY);
            if (bestIndex < 0
                    || distSq < bestDistSq - 1e-9
                    || (Math.abs(distSq - bestDistSq) <= 1e-9 && dy < bestDy - 1e-9)) {
                bestIndex = i;
                bestDistSq = distSq;
                bestDy = dy;
            }
        }
        return bestIndex >= 0 ? OptionalInt.of(bestIndex) : OptionalInt.empty();
    }

    private static boolean isStandaloneBogey(BlockStateData state, BogeyRegistry registry) {
        BlockId id = state.blockId();
        if (registry != null && registry.isBogeyBlock(id)) return true;
        if (BUILTIN_BOGEY_BLOCKS.containsKey(id)) return true;
        return state.payloadAs(BogeyCellData.class).isPresent();
    }

    public static BogeyCellData defaultStandaloneBogeyData(BlockStateData state, BogeyRegistry registry) {
        BlockId id = state.blockId();
        String typeId = "";
        if (registry != null) {
            Optional<BogeyType> found = registry.findByBlockId(id);
            if (found.isPresent()) {
                typeId = found.get().id().toString();
            }
        }
        if (typeId.isEmpty()) {
            BuiltinBogeyModel builtin = BUILTIN_BOGEY_BLOCKS.get(id);
            if (builtin != null) {
                typeId = builtin.id().toString();
            }
        }
        boolean headMounted = state.booleanProperty("head_mounted", false);
        return new BogeyCellData(typeId, BogeyTuning.DEFAULT_HEIGHT, 0, false, headMounted, false);
    }

    private static boolean isXAxisState(BlockStateData state) {
        // Matches BogeyFloorData.displacement: defaults to Z axis when property is absent.
        return "x".equals(state.propertyOrDefault("axis", "z"));
    }
}
