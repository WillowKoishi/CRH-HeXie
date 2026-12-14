package willow.train.hexie.builder.bench;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpace.TouchingAttachment;
import willow.train.hexie.base.space.BlockSpace.WriteMode;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.archive.MissingBlockMigration;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.bogey.BogeyArchiveParticipant;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.running.bogey.BuiltinBogeyProfile;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.coupler.CouplerType;

/**
 * Z6 Carriage Assembly Bench (造车台) pure-Java domain state machine.
 *
 * <h3>Locked V3 Rules</h3>
 * <ul>
 *   <li>Build area floats {@link #ELEVATION_Y} = 3 blocks above the bench floor.</li>
 *   <li>Floor height parameter is {@code 10..30} (default {@code 24}), matching {@link BogeyTuning}.</li>
 *   <li>Capture box dimensions belong strictly to the Assembly Bench (NEVER coupled to Harmony Wrench scroll
 *       or {@code FloorHeightSettingsScreen}).</li>
 *   <li>Inserting a loaded Harmony Floppy runs a non-destructive pre-expand conflict check first (via
 *       {@link BlockSpaceOps#isTargetVacant}); any occupied world cells abort expansion without touching the
 *       world and emit Channel E red conflict highlight gizmos.</li>
 *   <li>Both expansion and capture-box clearing execute inside {@link BlockSpace#runBulkStructureEdit(Runnable)}
 *       using {@link WriteMode#STRUCTURE_RAW} and two-phase block/payload writes with FULL atomic rollback,
 *       including outside-anchored {@link TouchingAttachment}s re-anchored on pack and restored at their
 *       {@link TouchingAttachment#originalWorldAnchor()} on failure.</li>
 *   <li>Zero SNBT strings or regex parsing: reads strong-typed Z0 {@code CellPayload}s ({@link BogeyCellData},
 *       {@link HeadCellData.Crh2Head}, {@link CouplerCellData}) and delegates 100% of property and payload
 *       rotation to {@link BlockStateRotator}.</li>
 * </ul>
 */
public final class CarriageAssemblyBench {
    public static final int ELEVATION_Y = 3;
    public static final int MIN_FLOOR_HEIGHT = BogeyTuning.MIN_HEIGHT;          // 10
    public static final int MAX_FLOOR_HEIGHT = BogeyTuning.MAX_HEIGHT;          // 30
    public static final int DEFAULT_FLOOR_HEIGHT = BogeyTuning.DEFAULT_HEIGHT;  // 20 (2.0)

    public static final int MIN_WIDTH_X = 3;
    public static final int MAX_WIDTH_X = 9;
    public static final int DEFAULT_WIDTH_X = 5;

    public static final int MIN_HEIGHT_Y = 3;
    public static final int MAX_HEIGHT_Y = 12;
    public static final int DEFAULT_HEIGHT_Y = 6;

    public static final int MIN_LENGTH_Z = 4;
    public static final int MAX_LENGTH_Z = 48;
    public static final int DEFAULT_LENGTH_Z = 24;

    public static final int MIN_OFFSET = -16;
    public static final int MAX_OFFSET = 16;

    public enum SlotState { EMPTY, LOADED_EDITING, CONFLICT_BLOCKED }

    public record ExpandResult(
            boolean success,
            List<Cell> conflictingWorldCells,
            String message,
            boolean requiresOverwriteConfirm) {
        public ExpandResult { conflictingWorldCells = List.copyOf(conflictingWorldCells); }

        public ExpandResult(boolean success, List<Cell> conflictingWorldCells, String message) {
            this(success, conflictingWorldCells, message, false);
        }
    }

    public record ExtractResult(boolean success, StorageMediaRef floppyRef, CrhArchive archive, String message) {}

    private record SavedOutsideAttachment(Cell originalWorldAnchor, AttachmentData originalAttachment) {}

    private final Cell benchPos;
    private final Face benchFacing;
    private int floorHeight = DEFAULT_FLOOR_HEIGHT;
    private boolean floorHeightExplicitlySet = false;
    private int widthX = DEFAULT_WIDTH_X;
    private int heightY = DEFAULT_HEIGHT_Y;
    private int lengthZ = DEFAULT_LENGTH_Z;
    private int offsetX = 0;
    private int offsetY = 0;
    private int offsetZ = 0;
    private boolean voidHelperActive = false;
    private String carriageTitle = "";
    private String trainName = "";
    private SlotState slotState = SlotState.EMPTY;
    private StorageMediaRef insertedFloppy;
    private List<Cell> lastConflicts = List.of();
    private List<CrhArchive.BogeySnapshot> configuredBogeys = List.of();
    private List<CrhArchive.CouplerSnapshot> configuredCouplers = List.of();

    public CarriageAssemblyBench(Cell benchPos, Face benchFacing) {
        this.benchPos = Objects.requireNonNull(benchPos, "benchPos");
        Objects.requireNonNull(benchFacing, "benchFacing");
        if (benchFacing == Face.UP || benchFacing == Face.DOWN) {
            throw new IllegalArgumentException("Assembly Bench facing must be horizontal: " + benchFacing);
        }
        this.benchFacing = benchFacing;
    }

    public Cell benchPos() { return benchPos; }
    public Face benchFacing() { return benchFacing; }
    public int floorHeight() { return floorHeight; }
    public int widthX() { return widthX; }
    public int heightY() { return heightY; }
    public int lengthZ() { return lengthZ; }
    public int offsetX() { return offsetX; }
    public int offsetY() { return offsetY; }
    public int offsetZ() { return offsetZ; }
    public boolean voidHelperActive() { return voidHelperActive; }
    public void setVoidHelperActive(boolean active) { this.voidHelperActive = active; }
    public String carriageTitle() { return carriageTitle; }
    public String trainName() { return trainName; }
    public SlotState slotState() { return slotState; }
    public Optional<StorageMediaRef> insertedFloppy() { return Optional.ofNullable(insertedFloppy); }
    public List<Cell> lastConflicts() { return lastConflicts; }

    /**
     * World origin of local cell (0, 0, 0) in the elevated capture box, shifted by the bench-local
     * {@code (offsetX, offsetY, offsetZ)} rotated with {@link #benchFacing()}.
     */
    public Cell captureOrigin() {
        Cell base = new Cell(benchPos.x(), benchPos.y() + ELEVATION_Y, benchPos.z());
        int rotSteps = BlockStateRotator.cwStepsFromNorth(benchFacing);
        return BlockStateRotator.toWorldCell(base, new Cell(offsetX, offsetY, offsetZ), rotSteps);
    }

    /** Returns {@code true} if the current capture box includes {@link #benchPos()}. */
    public boolean containsBenchPos() {
        return wouldContainBenchPos(benchFacing, widthX, heightY, lengthZ, offsetX, offsetY, offsetZ);
    }

    /** Returns {@code true} if a capture box with the given parameters would include {@link #benchPos()}. */
    public boolean wouldContainBenchPos(Face facing, int w, int h, int l, int ox, int oy, int oz) {
        Face resolvedFacing = (facing == null || facing == Face.UP || facing == Face.DOWN) ? benchFacing : facing;
        Cell base = new Cell(benchPos.x(), benchPos.y() + ELEVATION_Y, benchPos.z());
        int rotSteps = BlockStateRotator.cwStepsFromNorth(resolvedFacing);
        Cell origin = BlockStateRotator.toWorldCell(base, new Cell(ox, oy, oz), rotSteps);
        int minX = -(w / 2);
        int maxX = minX + w - 1;
        int minZ = -(l / 2);
        int maxZ = minZ + l - 1;
        Cell c0 = BlockStateRotator.toWorldCell(origin, new Cell(minX, 0, minZ), rotSteps);
        Cell c1 = BlockStateRotator.toWorldCell(origin, new Cell(maxX, h - 1, maxZ), rotSteps);
        int worldMinX = Math.min(c0.x(), c1.x());
        int worldMaxX = Math.max(c0.x(), c1.x());
        int worldMinY = Math.min(c0.y(), c1.y());
        int worldMaxY = Math.max(c0.y(), c1.y());
        int worldMinZ = Math.min(c0.z(), c1.z());
        int worldMaxZ = Math.max(c0.z(), c1.z());
        return benchPos.x() >= worldMinX && benchPos.x() <= worldMaxX
                && benchPos.y() >= worldMinY && benchPos.y() <= worldMaxY
                && benchPos.z() >= worldMinZ && benchPos.z() <= worldMaxZ;
    }

    /** Inclusive minimum world cell of the elevated capture box. */
    public Cell boxMin() {
        Cell origin = captureOrigin();
        int rotSteps = BlockStateRotator.cwStepsFromNorth(benchFacing);
        int minX = -(widthX / 2);
        int maxX = minX + widthX - 1;
        int minZ = -(lengthZ / 2);
        int maxZ = minZ + lengthZ - 1;
        Cell c0 = BlockStateRotator.toWorldCell(origin, new Cell(minX, 0, minZ), rotSteps);
        Cell c1 = BlockStateRotator.toWorldCell(origin, new Cell(maxX, heightY - 1, maxZ), rotSteps);
        return new Cell(Math.min(c0.x(), c1.x()), Math.min(c0.y(), c1.y()), Math.min(c0.z(), c1.z()));
    }

    /** Inclusive maximum world cell of the elevated capture box. */
    public Cell boxMax() {
        Cell origin = captureOrigin();
        int rotSteps = BlockStateRotator.cwStepsFromNorth(benchFacing);
        int minX = -(widthX / 2);
        int maxX = minX + widthX - 1;
        int minZ = -(lengthZ / 2);
        int maxZ = minZ + lengthZ - 1;
        Cell c0 = BlockStateRotator.toWorldCell(origin, new Cell(minX, 0, minZ), rotSteps);
        Cell c1 = BlockStateRotator.toWorldCell(origin, new Cell(maxX, heightY - 1, maxZ), rotSteps);
        return new Cell(Math.max(c0.x(), c1.x()), Math.max(c0.y(), c1.y()), Math.max(c0.z(), c1.z()));
    }

    public void setFloorHeight(int floorHeight) {
        if (floorHeight < MIN_FLOOR_HEIGHT || floorHeight > MAX_FLOOR_HEIGHT) {
            throw new IllegalArgumentException("floorHeight outside [" + MIN_FLOOR_HEIGHT + ", " + MAX_FLOOR_HEIGHT + "]");
        }
        if (this.floorHeight != floorHeight) {
            this.floorHeightExplicitlySet = true;
        }
        this.floorHeight = floorHeight;
    }

    public void setCaptureBounds(int widthX, int heightY, int lengthZ) {
        if (widthX < MIN_WIDTH_X || widthX > MAX_WIDTH_X) throw new IllegalArgumentException("widthX out of range");
        if (heightY < MIN_HEIGHT_Y || heightY > MAX_HEIGHT_Y) throw new IllegalArgumentException("heightY out of range");
        if (lengthZ < MIN_LENGTH_Z || lengthZ > MAX_LENGTH_Z) throw new IllegalArgumentException("lengthZ out of range");
        this.widthX = widthX;
        this.heightY = heightY;
        this.lengthZ = lengthZ;
    }

    public void setCaptureOffset(int offsetX, int offsetY, int offsetZ) {
        if (offsetX < MIN_OFFSET || offsetX > MAX_OFFSET) throw new IllegalArgumentException("offsetX out of range");
        if (offsetY < MIN_OFFSET || offsetY > MAX_OFFSET) throw new IllegalArgumentException("offsetY out of range");
        if (offsetZ < MIN_OFFSET || offsetZ > MAX_OFFSET) throw new IllegalArgumentException("offsetZ out of range");
        if (wouldContainBenchPos(benchFacing, widthX, heightY, lengthZ, offsetX, offsetY, offsetZ)) {
            throw new IllegalArgumentException("Capture area cannot overlap the Assembly Bench block");
        }
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        this.offsetZ = offsetZ;
    }

    /** Restores persisted/copied offset safely (clamped, falling back to 0,0,0 if it would overlap the bench). */
    public void restoreCaptureOffset(int offsetX, int offsetY, int offsetZ) {
        int cx = Math.max(MIN_OFFSET, Math.min(MAX_OFFSET, offsetX));
        int cy = Math.max(MIN_OFFSET, Math.min(MAX_OFFSET, offsetY));
        int cz = Math.max(MIN_OFFSET, Math.min(MAX_OFFSET, offsetZ));
        if (wouldContainBenchPos(benchFacing, widthX, heightY, lengthZ, cx, cy, cz)) {
            this.offsetX = 0;
            this.offsetY = 0;
            this.offsetZ = 0;
        } else {
            this.offsetX = cx;
            this.offsetY = cy;
            this.offsetZ = cz;
        }
    }

    public void setCarriageTitle(String title) {
        this.carriageTitle = title == null ? "" : title.trim();
    }

    public void setTrainName(String trainName) {
        this.trainName = TrainName.normalize(trainName);
    }

    /** Atomically validates and updates carriage title, floor height, and capture box dimensions. */
    public void configure(String title, int floorHeight, int widthX, int heightY, int lengthZ) {
        configure(title, floorHeight, widthX, heightY, lengthZ, this.offsetX, this.offsetY, this.offsetZ);
    }

    /** Atomically validates and updates carriage title, floor height, capture box dimensions, and bench-local offset. */
    public void configure(
            String title, int floorHeight, int widthX, int heightY, int lengthZ,
            int offsetX, int offsetY, int offsetZ) {
        if (floorHeight < MIN_FLOOR_HEIGHT || floorHeight > MAX_FLOOR_HEIGHT) {
            throw new IllegalArgumentException("floorHeight outside [" + MIN_FLOOR_HEIGHT + ", " + MAX_FLOOR_HEIGHT + "]");
        }
        if (widthX < MIN_WIDTH_X || widthX > MAX_WIDTH_X) throw new IllegalArgumentException("widthX out of range");
        if (heightY < MIN_HEIGHT_Y || heightY > MAX_HEIGHT_Y) throw new IllegalArgumentException("heightY out of range");
        if (lengthZ < MIN_LENGTH_Z || lengthZ > MAX_LENGTH_Z) throw new IllegalArgumentException("lengthZ out of range");
        if (offsetX < MIN_OFFSET || offsetX > MAX_OFFSET) throw new IllegalArgumentException("offsetX out of range");
        if (offsetY < MIN_OFFSET || offsetY > MAX_OFFSET) throw new IllegalArgumentException("offsetY out of range");
        if (offsetZ < MIN_OFFSET || offsetZ > MAX_OFFSET) throw new IllegalArgumentException("offsetZ out of range");
        if (wouldContainBenchPos(benchFacing, widthX, heightY, lengthZ, offsetX, offsetY, offsetZ)) {
            throw new IllegalArgumentException("Capture area cannot overlap the Assembly Bench block");
        }
        setCarriageTitle(title);
        setFloorHeight(floorHeight);
        setCaptureBounds(widthX, heightY, lengthZ);
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        this.offsetZ = offsetZ;
    }

    public void setConfiguredBogeys(List<CrhArchive.BogeySnapshot> bogeys) {
        this.configuredBogeys = List.copyOf(Objects.requireNonNull(bogeys, "bogeys"));
    }

    public void setConfiguredCouplers(List<CrhArchive.CouplerSnapshot> couplers) {
        this.configuredCouplers = List.copyOf(Objects.requireNonNull(couplers, "couplers"));
    }

    /** Clears recorded pre-expand conflicts and transitions {@link SlotState#CONFLICT_BLOCKED} back to {@link SlotState#EMPTY}. */
    public void clearConflicts() {
        restoreConflictState(List.of());
    }

    /**
     * Restores exact persisted floppy slot state during world/chunk reload without losing
     * loaded {@link StorageMediaRef#archiveHash()} or title metadata.
     */
    public void restoreSlotState(StorageMediaRef floppy, SlotState state) {
        this.insertedFloppy = floppy;
        if (state == SlotState.LOADED_EDITING && floppy == null) {
            this.slotState = SlotState.EMPTY;
        } else {
            this.slotState = state == null ? SlotState.EMPTY : state;
        }
    }

    /** Restores replicated conflict cells on client copies so Channel E overlays render exact red blocks. */
    public void restoreConflictState(List<Cell> conflicts) {
        if (conflicts == null || conflicts.isEmpty()) {
            this.lastConflicts = List.of();
            if (this.slotState == SlotState.CONFLICT_BLOCKED) this.slotState = SlotState.EMPTY;
        } else {
            this.lastConflicts = List.copyOf(conflicts);
            this.slotState = SlotState.CONFLICT_BLOCKED;
        }
    }

    /**
     * Non-destructively scans the entire current elevated capture box ({@link #boxMin()}..{@link #boxMax()})
     * via {@link BlockSpaceOps#isTargetVacant(BlockSpace, Cell, BlockStateData)} and returns all occupied
     * world cells.
     */
    public List<Cell> findOccupiedCaptureBoxCells(BlockSpace worldSpace) {
        Objects.requireNonNull(worldSpace, "worldSpace");
        Cell min = boxMin();
        Cell max = boxMax();
        List<Cell> occupied = new ArrayList<>();
        for (int x = min.x(); x <= max.x(); x++) {
            for (int y = min.y(); y <= max.y(); y++) {
                for (int z = min.z(); z <= max.z(); z++) {
                    Cell cell = new Cell(x, y, z);
                    if (!BlockSpaceOps.isTargetVacant(worldSpace, cell, null)) {
                        occupied.add(cell);
                    }
                }
            }
        }
        return List.copyOf(occupied);
    }

    /** Inserts an empty Harmony Floppy to start building a fresh carriage in the elevated capture box. */
    public ExpandResult insertEmptyFloppy(StorageMediaRef floppy) {
        Objects.requireNonNull(floppy, "floppy");
        if (floppy.mediaKind() != StorageMediaRef.MediaKind.FLOPPY || !floppy.isEmpty()) {
            return new ExpandResult(false, List.of(), "Requires an empty Harmony Floppy");
        }
        if (slotState == SlotState.LOADED_EDITING) {
            return new ExpandResult(false, List.of(), "Bench already holds an active floppy");
        }
        if (containsBenchPos()) {
            return new ExpandResult(false, List.of(benchPos), "Capture area cannot overlap the Assembly Bench block");
        }
        if (!floppy.title().isBlank()) setCarriageTitle(floppy.title());
        if (!floppy.trainName().isBlank()) setTrainName(floppy.trainName());
        this.insertedFloppy = floppy;
        this.slotState = SlotState.LOADED_EDITING;
        this.lastConflicts = List.of();
        this.configuredBogeys = List.of();
        this.configuredCouplers = List.of();
        return new ExpandResult(true, List.of(), "Empty floppy inserted; build inside capture frame");
    }

    /**
     * Inserts an empty Harmony Floppy to start building or packing directly in the elevated capture box
     * without requiring the build area to be cleared first.
     */
    public ExpandResult insertEmptyFloppy(StorageMediaRef floppy, BlockSpace worldSpace) {
        Objects.requireNonNull(floppy, "floppy");
        Objects.requireNonNull(worldSpace, "worldSpace");
        return insertEmptyFloppy(floppy);
    }

    /**
     * Inserts a loaded Harmony Floppy and expands its carriage into the world capture box using
     * {@link MissingBlockMigration.BlockCapabilities#DEFAULT} for seamless legacy archive migration.
     *
     * <p>Performs a strict non-destructive pre-expand check across the capture box and every target cell first;
     * if ANY cell is occupied while {@code allowOverwrite} is {@code false}, refuses expansion without touching
     * the world and flags {@link ExpandResult#requiresOverwriteConfirm()}.
     */
    public ExpandResult insertAndExpand(
            StorageMediaRef floppy,
            BlockSpace worldSpace,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants) throws IOException {
        return insertAndExpand(
                floppy, worldSpace, assetStore, participants, MissingBlockMigration.BlockCapabilities.DEFAULT, false);
    }

    /**
     * Inserts a loaded Harmony Floppy and expands its carriage into {@code worldSpace}, optionally
     * overwriting overlapping cells and merging with non-overlapping blocks when {@code allowOverwrite} is {@code true}.
     */
    public ExpandResult insertAndExpand(
            StorageMediaRef floppy,
            BlockSpace worldSpace,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            boolean allowOverwrite) throws IOException {
        return insertAndExpand(
                floppy, worldSpace, assetStore, participants, MissingBlockMigration.BlockCapabilities.DEFAULT, allowOverwrite);
    }

    /**
     * Inserts a loaded Harmony Floppy and expands its carriage into {@code worldSpace} with optional
     * {@link MissingBlockMigration.BlockCapabilities} (pass {@code null} for strict non-migrating decode).
     */
    public ExpandResult insertAndExpand(
            StorageMediaRef floppy,
            BlockSpace worldSpace,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            MissingBlockMigration.BlockCapabilities migrationCapabilities) throws IOException {
        return insertAndExpand(floppy, worldSpace, assetStore, participants, migrationCapabilities, false);
    }

    /**
     * Inserts a loaded Harmony Floppy and expands its carriage into {@code worldSpace} with optional
     * {@link MissingBlockMigration.BlockCapabilities} and overwrite-and-merge control.
     */
    public ExpandResult insertAndExpand(
            StorageMediaRef floppy,
            BlockSpace worldSpace,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            MissingBlockMigration.BlockCapabilities migrationCapabilities,
            boolean allowOverwrite) throws IOException {
        Objects.requireNonNull(floppy, "floppy");
        Objects.requireNonNull(worldSpace, "worldSpace");
        Objects.requireNonNull(assetStore, "assetStore");
        Objects.requireNonNull(participants, "participants");

        if (floppy.mediaKind() != StorageMediaRef.MediaKind.FLOPPY) {
            return new ExpandResult(false, List.of(),
                    "Assembly Bench accepts Harmony Floppy only (use Blueprint Table for Magneto-Optical Disc)");
        }
        if (floppy.isEmpty()) {
            return insertEmptyFloppy(floppy);
        }
        if (slotState == SlotState.LOADED_EDITING) {
            return new ExpandResult(false, List.of(), "Bench already holds an active floppy");
        }
        if (containsBenchPos()) {
            return new ExpandResult(false, List.of(benchPos), "Capture area cannot overlap the Assembly Bench block");
        }

        Optional<byte[]> rawOpt = assetStore.get(floppy.archiveHash());
        if (rawOpt.isEmpty()) {
            return new ExpandResult(false, List.of(),
                    "Missing .crh archive blob in ContentAssetStore: " + floppy.archiveHash());
        }
        CrhArchive archive = migrationCapabilities != null
                ? CrhArchiveCodec.decode(rawOpt.get(), migrationCapabilities)
                : CrhArchiveCodec.decode(rawOpt.get());
        if (archive.kind() != CrhArchive.Kind.CARRIAGE) {
            return new ExpandResult(false, List.of(), "Harmony Floppy archive is not a single CARRIAGE");
        }
        CrhArchive.CarriageEntry car = archive.carriages().get(0);

        // 1. Pre-expand bounds check across blocks and active participant sections (strictly non-destructive!)
        int minLx = 0, maxLx = 0, minLy = 0, maxLy = 0, minLz = 0, maxLz = 0;
        for (Cell c : car.blocks().keySet()) {
            if (c.x() < minLx) minLx = c.x();
            if (c.x() > maxLx) maxLx = c.x();
            if (c.y() < minLy) minLy = c.y();
            if (c.y() > maxLy) maxLy = c.y();
            if (c.z() < minLz) minLz = c.z();
            if (c.z() > maxLz) maxLz = c.z();
        }
        for (Map.Entry<String, ArchiveParticipant.SectionData> secEntry : car.participantSections().entrySet()) {
            if (participants.get(secEntry.getKey()) == null) continue;
            ArchiveParticipant.SectionData sec = secEntry.getValue();
            for (Cell c : sec.blocks().keySet()) {
                if (c.x() < minLx) minLx = c.x();
                if (c.x() > maxLx) maxLx = c.x();
                if (c.y() < minLy) minLy = c.y();
                if (c.y() > maxLy) maxLy = c.y();
                if (c.z() < minLz) minLz = c.z();
                if (c.z() > maxLz) maxLz = c.z();
            }
            for (Cell c : sec.attachments().keySet()) {
                if (c.x() < minLx) minLx = c.x();
                if (c.x() > maxLx) maxLx = c.x();
                if (c.y() < minLy) minLy = c.y();
                if (c.y() > maxLy) maxLy = c.y();
                if (c.z() < minLz) minLz = c.z();
                if (c.z() > maxLz) maxLz = c.z();
            }
        }
        int neededW = Math.max(car.sizeX(), Math.max(-minLx * 2, maxLx * 2 + 1));
        int neededH = Math.max(car.sizeY(), maxLy + 1);
        int neededL = Math.max(car.sizeZ(), Math.max(-minLz * 2, maxLz * 2 + 1));
        if (minLy < 0 || neededW > MAX_WIDTH_X || neededH > MAX_HEIGHT_Y || neededL > MAX_LENGTH_Z) {
            return new ExpandResult(false, List.of(),
                    "Expansion rejected: carriage bounds (" + neededW + "x" + neededH + "x" + neededL
                            + ", minY=" + minLy + ") exceed bench limits ("
                            + MAX_WIDTH_X + "x" + MAX_HEIGHT_Y + "x" + MAX_LENGTH_Z + ")");
        }
        int finalW = Math.min(MAX_WIDTH_X, Math.max(widthX, neededW));
        int finalH = Math.min(MAX_HEIGHT_Y, Math.max(heightY, neededH));
        int finalL = Math.min(MAX_LENGTH_Z, Math.max(lengthZ, neededL));
        if (wouldContainBenchPos(benchFacing, finalW, finalH, finalL, offsetX, offsetY, offsetZ)) {
            return new ExpandResult(false, List.of(benchPos),
                    "Capture area cannot overlap the Assembly Bench block");
        }

        // 2. Rotate every canonical NORTH blockstate + strong-typed CellPayload to benchFacing via BlockStateRotator
        Cell origin = captureOrigin();
        int rotSteps = BlockStateRotator.cwStepsFromNorth(benchFacing);
        Map<Cell, BlockStateData> targetWorldBlocks = new LinkedHashMap<>(car.blocks().size());
        for (Map.Entry<Cell, BlockStateData> entry : car.blocks().entrySet()) {
            Cell worldCell = BlockStateRotator.toWorldCell(origin, entry.getKey(), rotSteps);
            BlockStateData rotatedState = normalizeAssembledProperty(
                    BlockStateRotator.expandFromCanonicalNorth(entry.getValue(), benchFacing), false);
            targetWorldBlocks.put(worldCell, rotatedState);
        }

        // Also map any registered participant block overrides for conflict preflight and rollback
        Map<Cell, BlockStateData> extraParticipantTargetBlocks = new LinkedHashMap<>();
        Set<Cell> sectionAttachmentWorldCells = new LinkedHashSet<>();
        for (Map.Entry<String, ArchiveParticipant.SectionData> secEntry : car.participantSections().entrySet()) {
            if (participants.get(secEntry.getKey()) == null) continue;
            ArchiveParticipant.SectionData sec = secEntry.getValue();
            for (Map.Entry<Cell, BlockStateData> be : sec.blocks().entrySet()) {
                Cell worldCell = BlockStateRotator.toWorldCell(origin, be.getKey(), rotSteps);
                if (!targetWorldBlocks.containsKey(worldCell)) {
                    extraParticipantTargetBlocks.put(
                            worldCell, BlockStateRotator.expandFromCanonicalNorth(be.getValue(), benchFacing));
                }
            }
            for (Cell rel : sec.attachments().keySet()) {
                sectionAttachmentWorldCells.add(BlockStateRotator.toWorldCell(origin, rel, rotSteps));
            }
        }

        // Always enforce world-bounds checks on every target cell before touching the world.
        Set<Cell> outOfBounds = new LinkedHashSet<>();
        for (Cell wc : targetWorldBlocks.keySet()) {
            if (!worldSpace.inBounds(wc)) {
                outOfBounds.add(wc);
            }
        }
        for (Cell wc : extraParticipantTargetBlocks.keySet()) {
            if (!worldSpace.inBounds(wc)) {
                outOfBounds.add(wc);
            }
        }
        for (Cell wc : sectionAttachmentWorldCells) {
            if (!worldSpace.inBounds(wc)) {
                outOfBounds.add(wc);
            }
        }
        if (!outOfBounds.isEmpty()) {
            this.lastConflicts = List.copyOf(outOfBounds);
            this.slotState = SlotState.CONFLICT_BLOCKED;
            return new ExpandResult(false, this.lastConflicts,
                    "Expansion blocked: " + this.lastConflicts.size() + " cell(s) out of world bounds",
                    false);
        }

        // Non-destructive occupied-block scan: when overwrite is not confirmed, reject if ANY non-vacant
        // block exists in the capture box (boxMin..boxMax) or at any target archive / participant cell.
        if (!allowOverwrite) {
            Set<Cell> conflictSet = new LinkedHashSet<>();
            Cell bMin = boxMin();
            Cell bMax = boxMax();
            for (int x = bMin.x(); x <= bMax.x(); x++) {
                for (int y = bMin.y(); y <= bMax.y(); y++) {
                    for (int z = bMin.z(); z <= bMax.z(); z++) {
                        Cell cell = new Cell(x, y, z);
                        if (!BlockSpaceOps.isTargetVacant(worldSpace, cell, targetWorldBlocks.get(cell))) {
                            conflictSet.add(cell);
                        }
                    }
                }
            }
            conflictSet.addAll(BlockSpaceOps.findConflicts(worldSpace, targetWorldBlocks));
            if (!extraParticipantTargetBlocks.isEmpty()) {
                conflictSet.addAll(BlockSpaceOps.findConflicts(worldSpace, extraParticipantTargetBlocks));
            }
            if (!conflictSet.isEmpty()) {
                return new ExpandResult(false, List.copyOf(conflictSet),
                        "Expansion requires confirmation: " + conflictSet.size() + " occupied cell(s) in capture area",
                        true);
            }
        }

        // Snapshot pre-existing attachment IDs inside the capture volume (including air cells) and prior states
        // of any extra participant-overridden cells so rollback never destroys pre-existing world state.
        int checkW = Math.max(widthX, neededW);
        int checkH = Math.max(heightY, neededH);
        int checkL = Math.max(lengthZ, neededL);
        Set<UUID> preExistingAttachments = new HashSet<>();
        int halfCheckX = checkW / 2;
        int halfCheckZ = checkL / 2;
        for (int lx = -halfCheckX; lx <= halfCheckX; lx++) {
            for (int ly = 0; ly < checkH; ly++) {
                for (int lz = -halfCheckZ; lz <= halfCheckZ; lz++) {
                    Cell wc = BlockStateRotator.toWorldCell(origin, new Cell(lx, ly, lz), rotSteps);
                    for (AttachmentData att : worldSpace.attachmentsAt(wc)) {
                        preExistingAttachments.add(att.attachmentId());
                    }
                }
            }
        }
        for (Cell wc : sectionAttachmentWorldCells) {
            for (AttachmentData att : worldSpace.attachmentsAt(wc)) {
                preExistingAttachments.add(att.attachmentId());
            }
        }
        Map<Cell, BlockStateData> priorExtraBlocks = new LinkedHashMap<>();
        for (Cell wc : extraParticipantTargetBlocks.keySet()) {
            priorExtraBlocks.put(wc, worldSpace.getBlock(wc));
        }

        // 3. Import embedded assets and atomically expand blocks + typed participant sections via STRUCTURE_RAW
        List<AssetHash> retainedAssets = new ArrayList<>();
        try {
            for (Map.Entry<AssetHash, CrhArchive.EmbeddedAsset> entry : archive.embeddedAssets().entrySet()) {
                assetStore.putVerified(entry.getValue().kind(), entry.getKey(), entry.getValue().bytes());
                assetStore.retain(entry.getKey());
                retainedAssets.add(entry.getKey());
            }

            BlockSpaceOps.runAtomic(worldSpace, WriteMode.STRUCTURE_RAW, tx -> {
                if (allowOverwrite) {
                    // Replace attachments only on cells overwritten by the incoming carriage; keep non-overlapping attachments intact.
                    Set<Cell> overwrittenCells = new LinkedHashSet<>(targetWorldBlocks.keySet());
                    overwrittenCells.addAll(extraParticipantTargetBlocks.keySet());
                    for (Cell wc : overwrittenCells) {
                        List<AttachmentData> existingAtts = List.copyOf(worldSpace.attachmentsAt(wc));
                        for (AttachmentData att : existingAtts) {
                            tx.removeAttachment(wc, att.attachmentId());
                        }
                    }
                }
                tx.installTwoPhase(targetWorldBlocks);
                ArchiveParticipant.ExpandContext expandCtx = new ArchiveParticipant.ExpandContext(
                        worldSpace, origin, rotSteps, WriteMode.STRUCTURE_RAW, true);
                participants.expandAll(expandCtx, car.participantSections());
            });
        } catch (Throwable failure) {
            // Restore any extra blocks written directly by participants outside tx (two-phase, reverse order)
            // and remove all newly added attachments via STRUCTURE_RAW.
            try {
                worldSpace.runBulkStructureEdit(() -> {
                    List<Map.Entry<Cell, BlockStateData>> priorExtraList = new ArrayList<>(priorExtraBlocks.entrySet());
                    List<Map.Entry<Cell, BlockStateData>> priorExtraPayloads = new ArrayList<>();
                    for (int i = priorExtraList.size() - 1; i >= 0; i--) {
                        Map.Entry<Cell, BlockStateData> e = priorExtraList.get(i);
                        try {
                            worldSpace.setBlock(e.getKey(), e.getValue().withoutPayload(), WriteMode.STRUCTURE_RAW);
                            if (e.getValue().payload().isPresent()) {
                                priorExtraPayloads.add(e);
                            }
                        } catch (Throwable err) {
                            failure.addSuppressed(err);
                        }
                    }
                    for (Map.Entry<Cell, BlockStateData> e : priorExtraPayloads) {
                        try {
                            worldSpace.setBlock(e.getKey(), e.getValue(), WriteMode.STRUCTURE_RAW);
                        } catch (Throwable err) {
                            failure.addSuppressed(err);
                        }
                    }
                    for (int lx = -halfCheckX; lx <= halfCheckX; lx++) {
                        for (int ly = 0; ly < checkH; ly++) {
                            for (int lz = -halfCheckZ; lz <= halfCheckZ; lz++) {
                                Cell wc = BlockStateRotator.toWorldCell(origin, new Cell(lx, ly, lz), rotSteps);
                                removeNewAttachmentsAt(worldSpace, wc, preExistingAttachments, failure);
                            }
                        }
                    }
                    for (Cell wc : sectionAttachmentWorldCells) {
                        removeNewAttachmentsAt(worldSpace, wc, preExistingAttachments, failure);
                    }
                });
            } catch (Throwable rollbackErr) {
                failure.addSuppressed(rollbackErr);
            }
            try {
                assetStore.releaseAll(retainedAssets);
            } catch (Throwable releaseErr) {
                failure.addSuppressed(releaseErr);
            }
            return new ExpandResult(false, List.of(), "Expand aborted and rolled back: " + failure.getMessage());
        }

        // Capture bounds already cover all carriage blocks and registered participant blocks/attachments.
        setCaptureBounds(
                Math.min(MAX_WIDTH_X, Math.max(widthX, neededW)),
                Math.min(MAX_HEIGHT_Y, Math.max(heightY, neededH)),
                Math.min(MAX_LENGTH_Z, Math.max(lengthZ, neededL)));

        int carFloorHeight = car.floorHeight();
        Map<Cell, List<BogeyAttachmentPayload>> carAttachedBogeys = new LinkedHashMap<>();
        ArchiveParticipant.SectionData carBogeySec = car.participantSections().get(BogeyArchiveParticipant.SECTION_ID);
        if (carBogeySec != null && !carBogeySec.attachments().isEmpty()) {
            for (Map.Entry<Cell, List<AttachmentData>> e : carBogeySec.attachments().entrySet()) {
                for (AttachmentData att : e.getValue()) {
                    if (att != null && att.payload() instanceof BogeyAttachmentPayload bp) {
                        carAttachedBogeys.computeIfAbsent(e.getKey(), ignored -> new ArrayList<>(1)).add(bp);
                    }
                }
            }
        }
        List<CrhArchive.BogeySnapshot> scannedCarBogeys = new ArrayList<>();
        List<CrhArchive.CouplerSnapshot> scannedCarCouplers = new ArrayList<>();
        RunningGearScanResult scannedCarGear = scanRunningGear(
                car.blocks(), carAttachedBogeys, carFloorHeight, false, null, scannedCarBogeys, scannedCarCouplers);
        int inferredFromBogeys = scannedCarGear.effectiveFloorHeight();
        this.floorHeight = carFloorHeight;
        this.floorHeightExplicitlySet = (inferredFromBogeys != carFloorHeight);
        this.carriageTitle = archive.title();
        this.trainName = archive.trainName();
        this.configuredBogeys = scannedCarBogeys.isEmpty() ? car.bogeys() : List.of();
        this.configuredCouplers = scannedCarCouplers.isEmpty() ? car.couplers() : List.of();
        this.insertedFloppy = StorageMediaRef.fromArchive(floppy.mediaKind(), floppy.archiveHash(), archive);
        this.slotState = SlotState.LOADED_EDITING;
        this.lastConflicts = List.of();
        return new ExpandResult(true, List.of(), "Expanded carriage '" + archive.title() + "' into bench");
    }

    /**
     * Atomically extracts every block, inside attachment, and outside-anchored {@link TouchingAttachment}
     * from the capture box, packs a self-contained {@code .crh} v3.1 archive with all embedded assets,
     * clears the capture box inside {@link BlockSpace#runBulkStructureEdit(Runnable)} using
     * {@link WriteMode#STRUCTURE_RAW}, and releases the populated Harmony Floppy.
     *
     * <p><strong>Full Rollback Guarantee:</strong> If packing, validation, asset collection, or clearing throws
     * any error, all previously snapshotted cells, inside attachments, and outside touching attachments (at their
     * exact {@link TouchingAttachment#originalWorldAnchor()}) are restored verbatim via {@link WriteMode#STRUCTURE_RAW}.
     */
    public ExtractResult extractPackAndClear(
            BlockSpace worldSpace,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            String author,
            long nowMs,
            String modVersion) {
        return extractPackAndClear(worldSpace, assetStore, participants, null, author, nowMs, modVersion);
    }

    public ExtractResult extractPackAndClear(
            BlockSpace worldSpace,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            CouplerRegistry couplerRegistry,
            String author,
            long nowMs,
            String modVersion) {
        Objects.requireNonNull(worldSpace, "worldSpace");
        Objects.requireNonNull(assetStore, "assetStore");
        Objects.requireNonNull(participants, "participants");

        if (slotState != SlotState.LOADED_EDITING || insertedFloppy == null) {
            return new ExtractResult(false, null, null, "No active floppy loaded on Assembly Bench");
        }
        if (containsBenchPos()) {
            return new ExtractResult(false, null, null, "Capture area cannot overlap the Assembly Bench block");
        }

        Cell origin = captureOrigin();
        int rotSteps = BlockStateRotator.cwStepsFromNorth(benchFacing);

        // 1. Capture pre-clear rollback snapshot of all non-air cells & attachments inside capture box
        Map<Cell, BlockStateData> worldSnapshot = new LinkedHashMap<>();
        Map<Cell, List<AttachmentData>> attachmentSnapshot = new LinkedHashMap<>();
        Map<Cell, BlockStateData> canonicalBlocks = new LinkedHashMap<>();
        Set<Cell> relativeCells = new LinkedHashSet<>();
        Set<Cell> capturedWorldCells = new LinkedHashSet<>();
        Set<UUID> capturedAttachmentIds = new HashSet<>();

        int halfW = widthX / 2;
        int minX = -halfW, maxX = minX + widthX - 1;
        int minZ = -(lengthZ / 2), maxZ = minZ + lengthZ - 1;

        for (int lx = minX; lx <= maxX; lx++) {
            for (int ly = 0; ly < heightY; ly++) {
                for (int lz = minZ; lz <= maxZ; lz++) {
                    Cell localCanonical = new Cell(lx, ly, lz);
                    Cell worldCell = BlockStateRotator.toWorldCell(origin, localCanonical, rotSteps);
                    BlockStateData state = worldSpace.getBlock(worldCell);
                    Collection<AttachmentData> atts = worldSpace.attachmentsAt(worldCell);
                    if (!state.isAir()) {
                        worldSnapshot.put(worldCell, state);
                        capturedWorldCells.add(worldCell);
                        canonicalBlocks.put(localCanonical, normalizeAssembledProperty(
                                BlockStateRotator.packToCanonicalNorth(state, benchFacing), true));
                        relativeCells.add(localCanonical);
                    }
                    if (atts != null && !atts.isEmpty()) {
                        List<AttachmentData> copy = List.copyOf(atts);
                        attachmentSnapshot.put(worldCell, copy);
                        for (AttachmentData att : copy) {
                            capturedAttachmentIds.add(att.attachmentId());
                        }
                        if (state.isAir()) {
                            // Include air cells carrying attachments so participants never drop air-cell attachments!
                            relativeCells.add(localCanonical);
                        }
                    }
                }
            }
        }

        if (canonicalBlocks.isEmpty()) {
            if (!attachmentSnapshot.isEmpty()) {
                worldSpace.runBulkStructureEdit(() -> {
                    for (List<AttachmentData> atts : attachmentSnapshot.values()) {
                        for (AttachmentData att : atts) {
                            worldSpace.removeAttachment(att.attachmentId());
                        }
                    }
                });
            }
            this.insertedFloppy = null;
            this.slotState = SlotState.EMPTY;
            this.lastConflicts = List.of();
            this.configuredBogeys = List.of();
            this.configuredCouplers = List.of();
            return new ExtractResult(true, StorageMediaRef.empty(StorageMediaRef.MediaKind.FLOPPY), null,
                    "Ejected empty Harmony Floppy");
        }

        // Capture outside-anchored touching attachments (deduplicated against inside attachments so
        // participants never double-count and rollback restores each at its exact originalWorldAnchor).
        List<TouchingAttachment> outsideTouching = new ArrayList<>();
        List<SavedOutsideAttachment> savedOutsideAttachments = new ArrayList<>();
        List<TouchingAttachment> rawOutside = worldSpace.touchingAttachmentsOutside(capturedWorldCells);
        if (rawOutside != null && !rawOutside.isEmpty()) {
            for (TouchingAttachment ta : rawOutside) {
                if (ta == null) continue;
                UUID attId = ta.attachment().attachmentId();
                if (!capturedAttachmentIds.add(attId)) {
                    continue;
                }
                outsideTouching.add(ta);
                AttachmentData originalAtt = worldSpace.attachment(attId)
                        .orElseGet(() -> BlockSpaceOps.reanchorAttachment(ta.attachment(), ta.originalWorldAnchor()));
                savedOutsideAttachments.add(new SavedOutsideAttachment(ta.originalWorldAnchor(), originalAtt));
            }
        }
        List<TouchingAttachment> immutableOutsideTouching = List.copyOf(outsideTouching);

        AssetHash retainedArchiveHash = null;
        List<Map.Entry<Cell, BlockStateData>> clearedBlocks = new ArrayList<>(worldSnapshot.size());
        List<Map.Entry<Cell, AttachmentData>> removedInsideAttachments = new ArrayList<>();
        List<SavedOutsideAttachment> removedOutsideAttachments = new ArrayList<>(savedOutsideAttachments.size());
        try {
            // 2. Extract strong-typed API-4 ArchiveParticipant sections and gather ALL referenced SHA-256 asset blobs
            ArchiveParticipant.ExtractContext extractCtx = new ArchiveParticipant.ExtractContext(
                    worldSpace, origin, rotSteps, relativeCells, canonicalBlocks, immutableOutsideTouching);
            Map<String, ArchiveParticipant.SectionData> sections = participants.extractAll(extractCtx);

            Set<AssetHash> referencedHashes = new LinkedHashSet<>();
            for (BlockStateData state : canonicalBlocks.values()) {
                referencedHashes.addAll(state.referencedAssets());
            }
            for (ArchiveParticipant.SectionData sec : sections.values()) {
                referencedHashes.addAll(sec.referencedAssets());
            }
            Map<Cell, List<AttachmentData>> canonicalCapturedAttachments = new LinkedHashMap<>(attachmentSnapshot.size());
            for (Map.Entry<Cell, List<AttachmentData>> e : attachmentSnapshot.entrySet()) {
                Cell localCell = BlockStateRotator.toLocalCell(origin, e.getKey(), rotSteps);
                canonicalCapturedAttachments.computeIfAbsent(localCell, k -> new ArrayList<>()).addAll(e.getValue());
            }
            for (TouchingAttachment ta : immutableOutsideTouching) {
                Cell localHost = BlockStateRotator.toLocalCell(origin, ta.capturedAnchor(), rotSteps);
                canonicalCapturedAttachments.computeIfAbsent(localHost, k -> new ArrayList<>()).add(ta.attachment());
            }
            referencedHashes.addAll(participants.collectAllAssets(
                    new ArchiveParticipant.AssetContext(canonicalBlocks, canonicalCapturedAttachments)));

            Map<AssetHash, CrhArchive.EmbeddedAsset> embedded =
                    CrhArchiveCodec.collectEmbeddedAssets(referencedHashes, assetStore);

            // 3. Scan actual bogey & coupler blocks + arbitrary-block BogeyAttachmentPayloads via strong-typed payloads
            Map<Cell, List<BogeyAttachmentPayload>> canonicalAttachedBogeys = new LinkedHashMap<>();
            ArchiveParticipant.SectionData bogeySec = sections.get(BogeyArchiveParticipant.SECTION_ID);
            if (bogeySec != null && !bogeySec.attachments().isEmpty()) {
                for (Map.Entry<Cell, List<AttachmentData>> e : bogeySec.attachments().entrySet()) {
                    for (AttachmentData att : e.getValue()) {
                        if (att != null && att.payload() instanceof BogeyAttachmentPayload bp) {
                            canonicalAttachedBogeys.computeIfAbsent(e.getKey(), ignored -> new ArrayList<>(1)).add(bp);
                        }
                    }
                }
            } else {
                int packSteps = (4 - (rotSteps & 3)) & 3;
                for (Map.Entry<Cell, List<AttachmentData>> e : canonicalCapturedAttachments.entrySet()) {
                    for (AttachmentData att : e.getValue()) {
                        if (att != null && att.payload() instanceof BogeyAttachmentPayload bp) {
                            canonicalAttachedBogeys.computeIfAbsent(e.getKey(), ignored -> new ArrayList<>(1))
                                    .add(bp.rotateCW(packSteps, e.getKey()));
                        }
                    }
                }
            }
            List<CrhArchive.BogeySnapshot> scannedBogeys = new ArrayList<>();
            List<CrhArchive.CouplerSnapshot> scannedCouplers = new ArrayList<>();
            RunningGearScanResult scanResult = scanRunningGear(
                    canonicalBlocks, canonicalAttachedBogeys, floorHeight, floorHeightExplicitlySet, couplerRegistry, scannedBogeys, scannedCouplers);
            if (!scanResult.tunedHeightsConsistent()) {
                return new ExtractResult(false, null, null,
                        "Inconsistent bogey floor heights inside capture area; all bogeys must share the same floor height");
            }
            int effectiveFloorHeight = scanResult.effectiveFloorHeight();
            List<CrhArchive.BogeySnapshot> finalBogeys = scannedBogeys.isEmpty()
                    ? configuredBogeys
                    : List.copyOf(scannedBogeys);
            List<CrhArchive.CouplerSnapshot> finalCouplers = scannedCouplers.isEmpty()
                    ? configuredCouplers
                    : List.copyOf(scannedCouplers);

            // 4. Build self-contained .crh v3.1 archive (NO glue/dimension/origin/old UUIDs!) and verify decode BEFORE clearing!
            double halfLen = lengthZ * 0.5;
            CrhArchive.CarriageEntry carEntry = new CrhArchive.CarriageEntry(
                    widthX, heightY, lengthZ, halfLen, halfLen, false,
                    effectiveFloorHeight, canonicalBlocks, finalBogeys, finalCouplers, sections);
            CrhArchive archive = new CrhArchive(
                    CrhArchive.Kind.CARRIAGE, carriageTitle,
                    insertedFloppy.author().isBlank() ? author : insertedFloppy.author(), trainName, nowMs, modVersion,
                    effectiveFloorHeight, List.of(carEntry), List.of(), embedded);

            byte[] encoded = CrhArchiveCodec.encode(archive);
            CrhArchiveCodec.decode(encoded); // Mandatory round-trip validation prior to destructive capture-box clear!
            AssetHash archiveHash = assetStore.put(AssetKind.CRH_ARCHIVE, encoded);
            assetStore.retain(archiveHash);
            retainedArchiveHash = archiveHash;
            StorageMediaRef populatedFloppy = StorageMediaRef.fromArchive(
                    StorageMediaRef.MediaKind.FLOPPY, archiveHash, archive);

            // 5. Clear capture box and outside touching attachments atomically inside runBulkStructureEdit via STRUCTURE_RAW
            worldSpace.runBulkStructureEdit(() -> {
                for (Map.Entry<Cell, BlockStateData> entry : worldSnapshot.entrySet()) {
                    Cell worldCell = entry.getKey();
                    clearedBlocks.add(entry);
                    if (!worldSpace.removeBlock(worldCell, WriteMode.STRUCTURE_RAW)
                            && !worldSpace.getBlock(worldCell).isAir()) {
                        throw new IllegalStateException("Failed to clear block at " + worldCell);
                    }
                }
                for (Map.Entry<Cell, List<AttachmentData>> entry : attachmentSnapshot.entrySet()) {
                    Cell worldCell = entry.getKey();
                    for (AttachmentData att : entry.getValue()) {
                        removedInsideAttachments.add(Map.entry(worldCell, att));
                        worldSpace.removeAttachment(att.attachmentId());
                    }
                }
                for (SavedOutsideAttachment saved : savedOutsideAttachments) {
                    removedOutsideAttachments.add(saved);
                    worldSpace.removeAttachment(saved.originalAttachment().attachmentId());
                }
            });

            this.insertedFloppy = null;
            this.slotState = SlotState.EMPTY;
            this.lastConflicts = List.of();
            this.configuredBogeys = List.of();
            this.configuredCouplers = List.of();
            return new ExtractResult(true, populatedFloppy, archive, "Packed carriage into Harmony Floppy");
        } catch (Throwable failure) {
            if (retainedArchiveHash != null) {
                try {
                    assetStore.release(retainedArchiveHash);
                } catch (Throwable releaseErr) {
                    failure.addSuppressed(releaseErr);
                }
            }
            if (!clearedBlocks.isEmpty() || !removedInsideAttachments.isEmpty() || !removedOutsideAttachments.isEmpty()) {
                // FULL ROLLBACK: restore every attempted block (reverse order, two-phase STRUCTURE_RAW),
                // inside attachment, and outside touching attachment (at its exact originalWorldAnchor) verbatim.
                try {
                    worldSpace.runBulkStructureEdit(() -> {
                        List<Map.Entry<Cell, BlockStateData>> payloadEntries = new ArrayList<>();
                        for (int i = clearedBlocks.size() - 1; i >= 0; i--) {
                            Map.Entry<Cell, BlockStateData> e = clearedBlocks.get(i);
                            try {
                                worldSpace.setBlock(e.getKey(), e.getValue().withoutPayload(), WriteMode.STRUCTURE_RAW);
                                if (e.getValue().payload().isPresent()) {
                                    payloadEntries.add(e);
                                }
                            } catch (Throwable err) {
                                failure.addSuppressed(err);
                            }
                        }
                        for (Map.Entry<Cell, BlockStateData> e : payloadEntries) {
                            try {
                                worldSpace.setBlock(e.getKey(), e.getValue(), WriteMode.STRUCTURE_RAW);
                            } catch (Throwable err) {
                                failure.addSuppressed(err);
                            }
                        }
                        for (int i = removedInsideAttachments.size() - 1; i >= 0; i--) {
                            Map.Entry<Cell, AttachmentData> e = removedInsideAttachments.get(i);
                            try {
                                worldSpace.putAttachment(e.getKey(), e.getValue());
                            } catch (Throwable err) {
                                failure.addSuppressed(err);
                            }
                        }
                        for (int i = removedOutsideAttachments.size() - 1; i >= 0; i--) {
                            SavedOutsideAttachment saved = removedOutsideAttachments.get(i);
                            try {
                                worldSpace.putAttachment(saved.originalWorldAnchor(), saved.originalAttachment());
                            } catch (Throwable err) {
                                failure.addSuppressed(err);
                            }
                        }
                    });
                } catch (Throwable rollbackErr) {
                    failure.addSuppressed(rollbackErr);
                }
            }
            return new ExtractResult(false, null, null, "Pack/clear aborted and rolled back: " + failure.getMessage());
        }
    }

    /**
     * Generates Channel E gizmo overlay primitives for the Assembly Bench wireframe frame
     * and any red pre-expand conflict boxes.
     */
    public GizmoOverlaySubmission buildOverlay(String channelId) {
        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>();
        Cell mn = boxMin();
        Cell mx = boxMax();
        Vec boxMinVec = new Vec(mn.x(), mn.y(), mn.z());
        Vec boxMaxVec = new Vec(mx.x() + 1.0, mx.y() + 1.0, mx.z() + 1.0);
        int frameColor = slotState == SlotState.CONFLICT_BLOCKED ? 0xFFFF3333 : 0xCC33CCFF;
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(boxMinVec, boxMaxVec, frameColor, 2.0f, true));

        if (voidHelperActive && slotState != SlotState.CONFLICT_BLOCKED) {
            double planeY = mn.y() + 1.0;
            double lineY = mn.y() + 1.02;
            double minX = mn.x();
            double maxX = mx.x() + 1.0;
            double minZ = mn.z();
            double maxZ = mx.z() + 1.0;
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.filledBox(
                    new Vec(minX, planeY, minZ), new Vec(maxX, planeY + 0.04, maxZ), 0x2233CCFF, true));
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    new Vec(minX, lineY, minZ), new Vec(maxX, lineY, minZ), 0x8855DDFF, 1.5f, true));
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    new Vec(maxX, lineY, minZ), new Vec(maxX, lineY, maxZ), 0x8855DDFF, 1.5f, true));
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    new Vec(maxX, lineY, maxZ), new Vec(minX, lineY, maxZ), 0x8855DDFF, 1.5f, true));
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    new Vec(minX, lineY, maxZ), new Vec(minX, lineY, minZ), 0x8855DDFF, 1.5f, true));
        }

        // Red highlight boxes on every pre-expand conflict cell
        for (Cell conflict : lastConflicts) {
            Vec cMin = new Vec(conflict.x(), conflict.y(), conflict.z());
            Vec cMax = new Vec(conflict.x() + 1.0, conflict.y() + 1.0, conflict.z() + 1.0);
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.filledBox(cMin, cMax, 0xAAFF2222, true));
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(cMin, cMax, 0xFFFF0000, 2.5f, false));
        }
        return new GizmoOverlaySubmission(channelId, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims);
    }

    public static int cwRotationsFromNorth(Face horizontalFacing) {
        return BlockStateRotator.cwStepsFromNorth(horizontalFacing);
    }

    public static Cell toWorldCell(Cell origin, Cell localCanonical, int cwSteps) {
        return BlockStateRotator.toWorldCell(origin, localCanonical, cwSteps);
    }

    public static Cell toLocalCell(Cell origin, Cell worldCell, int cwSteps) {
        return BlockStateRotator.toLocalCell(origin, worldCell, cwSteps);
    }

    private static void removeNewAttachmentsAt(
            BlockSpace worldSpace, Cell worldCell, Set<UUID> preExistingAttachments, Throwable failure) {
        Collection<AttachmentData> current = worldSpace.attachmentsAt(worldCell);
        if (current == null || current.isEmpty()) {
            return;
        }
        for (AttachmentData att : List.copyOf(current)) {
            if (!preExistingAttachments.contains(att.attachmentId())) {
                try {
                    worldSpace.removeAttachment(att.attachmentId());
                } catch (Throwable err) {
                    failure.addSuppressed(err);
                }
            }
        }
    }

    /** Exact 16 built-in standalone bogey blocks (zero retired/Simurail phantom entries). */
    private static final Map<String, BuiltinBogeyModel> BOGEY_BLOCK_DEFAULTS = Map.ofEntries(
            Map.entry("hx_standard_bogey", BuiltinBogeyModel.CW2),
            Map.entry("pk209p_bogey", BuiltinBogeyModel.PK209P),
            Map.entry("pk209p_no_motor_bogey", BuiltinBogeyModel.PK209P_NO_MOTOR),
            Map.entry("pk209p_backward_bogey", BuiltinBogeyModel.PK209P_BACKWARD),
            Map.entry("sw220k_bogey", BuiltinBogeyModel.SW220K),
            Map.entry("sw220k_backward_bogey", BuiltinBogeyModel.SW220K_BACKWARD),
            Map.entry("sw160_bogey", BuiltinBogeyModel.SW160),
            Map.entry("df11g_bogey", BuiltinBogeyModel.DF11G),
            Map.entry("df11g_backward_bogey", BuiltinBogeyModel.DF11G_BACKWARD),
            Map.entry("ss7d_front_bogey", BuiltinBogeyModel.SS7D_FRONT),
            Map.entry("qj_bogey", BuiltinBogeyModel.QJ),
            Map.entry("qj_backward_bogey", BuiltinBogeyModel.QJ_BACKWARD),
            Map.entry("dt206_bogey", BuiltinBogeyModel.DT206),
            Map.entry("sktb200_bogey", BuiltinBogeyModel.SKTB200),
            Map.entry("crh1a_motor_bogey", BuiltinBogeyModel.CRH1A_MOTOR),
            Map.entry("crh1a_trailer_bogey", BuiltinBogeyModel.CRH1A_TRAILER)
    );

    /** Canonical built-in coupler &amp; end-face defaults using canonical {@code "hexie:knuckle"} (zero retired entries). */
    private static final Map<String, String> COUPLER_BLOCK_DEFAULTS = Map.of(
            "general_janney_coupler", CouplerCellData.CANONICAL_KNUCKLE_MODEL,
            "scharfenberg_coupler", CouplerAdapterRules.SCHARFENBERG_MODEL,
            "crh1a_head", CouplerAdapterRules.SCHARFENBERG_MODEL,
            "crh2a_auto_coupler", CouplerAdapterRules.AUTO_MODEL,
            "crh2a_endface", CouplerAdapterRules.CRH2_SEMIAUTO_MODEL,
            "crh1a_endface", CouplerAdapterRules.CRH1A_SEMIPERMANENT_MODEL,
            "carriage25g_endface_dc600", CouplerCellData.CANONICAL_KNUCKLE_MODEL,
            "ss7d_head", CouplerCellData.CANONICAL_KNUCKLE_MODEL
    );

    private record RunningGearScanResult(int effectiveFloorHeight, boolean tunedHeightsConsistent) {}

    private static RunningGearScanResult scanRunningGear(
            Map<Cell, BlockStateData> canonicalBlocks,
            Map<Cell, List<BogeyAttachmentPayload>> canonicalAttachedBogeys,
            int benchFloorHeight,
            boolean floorHeightExplicitlySet,
            CouplerRegistry couplerRegistry,
            List<CrhArchive.BogeySnapshot> outBogeys,
            List<CrhArchive.CouplerSnapshot> outCouplers) {
        Integer scannedTunedFloorHeight = null;
        boolean tunedHeightsConsistent = true;
        Set<Cell> seenBogeyMountCells = new HashSet<>();

        // Pass 0: Arbitrary-block BogeyAttachmentPayloads created by BogeyToolItem (host block itself is the floor)
        if (canonicalAttachedBogeys != null) {
            for (Map.Entry<Cell, List<BogeyAttachmentPayload>> entry : canonicalAttachedBogeys.entrySet()) {
                Cell cell = entry.getKey();
                for (BogeyAttachmentPayload attached : entry.getValue()) {
                    if (attached == null || !seenBogeyMountCells.add(cell)) continue;
                    BogeyCellData bogeyData = attached.bogey();
                    String modelId = bogeyData.bogeyTypeId().isBlank()
                            ? BuiltinBogeyModel.CW2.id().toString()
                            : bogeyData.bogeyTypeId();
                    int h = BogeyTuning.clampHeight(bogeyData.floorHeight());
                    if (scannedTunedFloorHeight == null) {
                        scannedTunedFloorHeight = h;
                    } else if (scannedTunedFloorHeight != h) {
                        tunedHeightsConsistent = false;
                    }
                    int longTicks = BogeyTuning.clampLongitudinal(bogeyData.longitudinal());
                    boolean reversed = bogeyData.reversed();
                    BuiltinBogeyProfile profile = resolveProfile(modelId, BuiltinBogeyProfile.CW2);
                    Point3 disp = BogeyTuning.longitudinalDisplacement(attached.xAxis(), longTicks);
                    Point3 bodyPoint = new Point3(
                            cell.x() + 0.5 + disp.x(),
                            cell.y() + 0.5,
                            cell.z() + 0.5 + disp.z());
                    outBogeys.add(new CrhArchive.BogeySnapshot(
                            modelId,
                            -bodyPoint.z(),
                            profile.mountType(),
                            bodyPoint,
                            profile.lateralLimit(),
                            reversed));
                }
            }
        }

        // Pass 1: Standalone bogey blocks (all 16 built-ins OR any block carrying strong-typed BogeyCellData)
        // scanned before integrated head bogeys so standalone mounts claim their cells deterministically.
        for (Map.Entry<Cell, BlockStateData> entry : canonicalBlocks.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            if (state == null || state.isAir()) {
                continue;
            }
            boolean isHexie = state.blockId().isHexie();
            String path = state.blockId().path();

            BuiltinBogeyModel bogeyDefault = isHexie ? BOGEY_BLOCK_DEFAULTS.get(path) : null;
            Optional<BogeyCellData> bogeyPayloadOpt = state.payloadAs(BogeyCellData.class);
            if (bogeyDefault != null || bogeyPayloadOpt.isPresent()) {
                BogeyCellData bogeyData = bogeyPayloadOpt.orElse(null);
                if (seenBogeyMountCells.add(cell)) {
                    String modelId = resolveBogeyModelId(bogeyData, bogeyDefault);
                    int h = bogeyData != null
                            ? BogeyTuning.clampHeight(bogeyData.floorHeight())
                            : BogeyTuning.defaultFloorHeightFor(modelId);
                    if (scannedTunedFloorHeight == null) {
                        scannedTunedFloorHeight = h;
                    } else if (scannedTunedFloorHeight != h) {
                        tunedHeightsConsistent = false;
                    }
                    int longTicks = bogeyData != null ? BogeyTuning.clampLongitudinal(bogeyData.longitudinal()) : 0;
                    boolean reversed = bogeyData != null && bogeyData.reversed();
                    BuiltinBogeyProfile profile = resolveProfile(
                            modelId, bogeyDefault != null ? bogeyDefault.profile() : BuiltinBogeyProfile.CW2);
                    boolean xAxis = "x".equals(state.propertyOrDefault("axis", "z"));
                    Point3 disp = BogeyTuning.longitudinalDisplacement(xAxis, longTicks);
                    // Canonical unshifted block-center coordinates (cell + 0.5 + canonical displacement; floorOffset NOT baked in)
                    Point3 bodyPoint = new Point3(
                            cell.x() + 0.5 + disp.x(),
                            cell.y() + 0.5,
                            cell.z() + 0.5 + disp.z());
                    outBogeys.add(new CrhArchive.BogeySnapshot(
                            modelId,
                            -bodyPoint.z(),
                            profile.mountType(),
                            bodyPoint,
                            profile.lateralLimit(),
                            reversed
                    ));
                }
            }
        }

        // Pass 2: CRH2A integrated head bogeys & couplers (zero SNBT / zero regex)
        for (Map.Entry<Cell, BlockStateData> entry : canonicalBlocks.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            if (state == null || state.isAir()) {
                continue;
            }
            boolean isHexie = state.blockId().isHexie();
            String path = state.blockId().path();

            // Skip cells already handled as standalone bogeys
            if ((isHexie && BOGEY_BLOCK_DEFAULTS.containsKey(path)) || state.payloadAs(BogeyCellData.class).isPresent()) {
                continue;
            }

            // CRH2A integrated head bogey: reads strong-typed HeadCellData.Crh2Head#bogeyEnabled() directly;
            // places mount at HeadLayoutMath.offset45(CRH2A_BOGEY_PART, headFacing) using already-canonicalized bogey().
            if (isHexie && "crh2a_head".equals(path)) {
                Optional<HeadCellData.Crh2Head> headOpt = state.payloadAs(HeadCellData.Crh2Head.class);
                if (headOpt.isPresent() && headOpt.get().bogeyEnabled()) {
                    HeadCellData.Crh2Head hp = headOpt.get();
                    BogeyCellData headBogey = hp.bogey();
                    Face headFacing = HeadLayoutMath.normalizeHorizontal(
                            BlockStateData.parseHorizontalFace(state.properties().get("facing")));
                    Cell mountCell = BlockStateRotator.crh2aHeadBogeyCell(cell, headFacing);
                    if (isValidCrh2aHeadBogeyFloor(canonicalBlocks, mountCell, headFacing)
                            && seenBogeyMountCells.add(mountCell)) {
                        int h = BogeyTuning.clampHeight(headBogey.floorHeight());
                        if (scannedTunedFloorHeight == null) {
                            scannedTunedFloorHeight = h;
                        } else if (scannedTunedFloorHeight != h) {
                            tunedHeightsConsistent = false;
                        }
                        String modelId = resolveBogeyModelId(headBogey, BuiltinBogeyModel.DT206);
                        int longTicks = BogeyTuning.clampLongitudinal(headBogey.longitudinal());
                        boolean reversed = headBogey.reversed();
                        BuiltinBogeyProfile profile = resolveProfile(modelId, BuiltinBogeyProfile.DT206);
                        boolean xAxis = BogeyTuning.isXAxis(headFacing);
                        Point3 disp = BogeyTuning.longitudinalDisplacement(xAxis, longTicks);
                        Point3 bodyPoint = new Point3(
                                mountCell.x() + 0.5 + disp.x(),
                                mountCell.y() + 0.5,
                                mountCell.z() + 0.5 + disp.z());
                        outBogeys.add(new CrhArchive.BogeySnapshot(
                                modelId,
                                -bodyPoint.z(),
                                profile.mountType(),
                                bodyPoint,
                                profile.lateralLimit(),
                                reversed
                        ));
                    }
                }
            }

            // Coupler scan: ModelWorkbench coupler roots -> CouplerRegistry -> CouplerCatalog -> canonical defaults -> fallback
            if (isHexie && "model_workbench".equals(path)) {
                Optional<ModelWorkbenchCellData> wbOpt = state.payloadAs(ModelWorkbenchCellData.class);
                if (wbOpt.isPresent() && wbOpt.get().hasCouplerRoots()) {
                    Point3 center = new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
                    for (ModelWorkbenchCellData.WorkbenchNode root : wbOpt.get().couplerRoots()) {
                        if (!root.visible()) continue;
                        ModelWorkbenchCellData.CouplerSpec cs = root.couplerSpec() != null
                                ? root.couplerSpec() : ModelWorkbenchCellData.CouplerSpec.DEFAULT;
                        CouplingFacing facing = BlockStateRotator.toCouplingFacing(cs.effectiveFacing());
                        Point3 unrotPivot = unrotateByFacing(facing, cs.pivotX(), cs.pivotY() - 0.5, cs.pivotZ());
                        outCouplers.add(new CrhArchive.CouplerSnapshot(
                                facing,
                                center,
                                unrotPivot.x(),
                                unrotPivot.z(),
                                CouplingKind.RIGID,
                                cs.maxExtension(),
                                CouplerCellData.canonicalizeCouplerModel(cs.couplerModelId())
                        ));
                    }
                    continue;
                }
            }

            if (couplerRegistry != null) {
                Optional<CouplerType> regCoupler = couplerRegistry.findType(state.blockId());
                if (regCoupler.isPresent()) {
                    CouplerType ct = regCoupler.get();
                    CouplingFacing facing = parseCouplingFacing(state.properties().get("facing"), cell.z() <= 0);
                    outCouplers.add(new CrhArchive.CouplerSnapshot(
                            facing,
                            new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5),
                            ct.axis().x(),
                            ct.axis().z(),
                            ct.kind(),
                            ct.maxExtension(),
                            CouplerCellData.canonicalizeCouplerModel(ct.model())
                    ));
                    continue;
                }
            }

            Optional<CouplerCatalog.ResolvedDefinition> datapackCoupler = Optional.empty();
            try {
                datapackCoupler = CouplerCatalog.instance().resolve(state);
            } catch (IllegalArgumentException ignored) {
                // Missing facing property on a matched datapack block falls back cleanly to built-in defaults.
            }
            if (datapackCoupler.isPresent()) {
                CouplerCatalog.ResolvedDefinition def = datapackCoupler.get();
                CouplingFacing facing = BlockStateRotator.toCouplingFacing(def.direction());
                outCouplers.add(new CrhArchive.CouplerSnapshot(
                        facing,
                        new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5),
                        def.axis().x(),
                        def.axis().z(),
                        CouplingKind.RIGID,
                        def.maxExtension(),
                        CouplerCellData.canonicalizeCouplerModel(def.model())
                ));
                continue;
            }

            String defaultCoupler = isHexie ? COUPLER_BLOCK_DEFAULTS.get(path) : null;
            if (defaultCoupler != null) {
                CouplingFacing facing = parseCouplingFacing(state.properties().get("facing"), cell.z() <= 0);
                // Matches original H:\hexie couplers: block-center coordinates (cell + 0.5), CouplingKind.RIGID
                outCouplers.add(new CrhArchive.CouplerSnapshot(
                        facing,
                        new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5),
                        0.0,
                        0.0,
                        CouplingKind.RIGID,
                        0.0,
                        CouplerCellData.canonicalizeCouplerModel(defaultCoupler)
                ));
            } else if (path.contains("coupler") || state.payloadAs(CouplerCellData.class).isPresent()) {
                CouplingFacing facing = parseCouplingFacing(state.properties().get("facing"), cell.z() <= 0);
                outCouplers.add(new CrhArchive.CouplerSnapshot(
                        facing,
                        new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5),
                        0.0,
                        0.0,
                        CouplingKind.RIGID,
                        0.0,
                        CouplerCellData.CANONICAL_KNUCKLE_MODEL
                ));
            }
        }

        int effectiveFloorHeight = (!floorHeightExplicitlySet && tunedHeightsConsistent && scannedTunedFloorHeight != null)
                ? scannedTunedFloorHeight
                : benchFloorHeight;
        return new RunningGearScanResult(effectiveFloorHeight, tunedHeightsConsistent);
    }

    private static Point3 unrotateByFacing(CouplingFacing facing, double x, double y, double z) {
        return switch (facing) {
            case NORTH -> new Point3(x, y, z);
            case EAST -> new Point3(z, y, -x);
            case SOUTH -> new Point3(-x, y, -z);
            case WEST -> new Point3(-z, y, x);
        };
    }

    private static boolean isValidCrh2aHeadBogeyFloor(
            Map<Cell, BlockStateData> canonicalBlocks, Cell mountCell, Face headFacing) {
        BlockStateData mountState = canonicalBlocks.get(mountCell);
        if (mountState == null || mountState.isAir()) {
            return false;
        }
        if (!mountState.blockId().isHexie() || !"crh2a_head_floor".equals(mountState.blockId().path())) {
            return false;
        }
        if (!"17".equals(mountState.properties().get("part"))) {
            return false;
        }
        String mountFacingRaw = mountState.properties().get("facing");
        if (mountFacingRaw == null) {
            return false;
        }
        Face mountFacing = HeadLayoutMath.normalizeHorizontal(
                BlockStateData.parseHorizontalFace(mountFacingRaw));
        return mountFacing == headFacing;
    }

    private static String resolveBogeyModelId(BogeyCellData bogeyData, BuiltinBogeyModel blockDefault) {
        String rawId = bogeyData != null ? bogeyData.bogeyTypeId() : "";
        if (rawId != null && !rawId.isBlank()) {
            String trimmed = rawId.trim();
            if (blockDefault == null || !isBogeyStyleFamilyId(trimmed, blockDefault)) {
                return trimmed;
            }
        }
        return blockDefault != null ? blockDefault.id().toString() : BuiltinBogeyModel.CW2.id().toString();
    }

    private static boolean isBogeyStyleFamilyId(String candidate, BuiltinBogeyModel blockDefault) {
        if (candidate.equals(blockDefault.style().toString()) || candidate.equals(blockDefault.style().path())) {
            return true;
        }
        return "hexie:crhbogey".equals(candidate)
                || "crhbogey".equals(candidate)
                || "hexie:hxstandardbogey".equals(candidate)
                || "hxstandardbogey".equals(candidate)
                || "hexie:loco".equals(candidate)
                || "loco".equals(candidate)
                || "hexie:steambogey".equals(candidate)
                || "steambogey".equals(candidate)
                || "hexie:df11gbogey".equals(candidate)
                || "df11gbogey".equals(candidate);
    }

    private static BuiltinBogeyProfile resolveProfile(String modelId, BuiltinBogeyProfile fallback) {
        if (modelId != null) {
            for (BuiltinBogeyModel m : BuiltinBogeyModel.values()) {
                if (m.id().toString().equals(modelId) || m.id().path().equals(modelId)) {
                    return m.profile();
                }
            }
        }
        return fallback != null ? fallback : BuiltinBogeyProfile.CW2;
    }

    private static CouplingFacing parseCouplingFacing(String raw, boolean preferNorth) {
        if (raw != null) {
            switch (raw.toLowerCase(Locale.ROOT)) {
                case "north" -> { return CouplingFacing.NORTH; }
                case "south" -> { return CouplingFacing.SOUTH; }
                case "east" -> { return CouplingFacing.EAST; }
                case "west" -> { return CouplingFacing.WEST; }
            }
        }
        return preferNorth ? CouplingFacing.NORTH : CouplingFacing.SOUTH;
    }

    private static BlockStateData normalizeAssembledProperty(BlockStateData state, boolean assembled) {
        if (state == null || state.isAir() || !hasAssembledProperty(state)) {
            return state;
        }
        String value = Boolean.toString(assembled);
        return value.equals(state.properties().get("assembled")) ? state : state.withProperty("assembled", value);
    }

    private static boolean hasAssembledProperty(BlockStateData state) {
        if (state.properties().containsKey("assembled")) {
            return true;
        }
        if (!state.blockId().isHexie()) {
            return false;
        }
        return switch (state.blockId().path()) {
            case "crh2a_endface", "crh1a_endface", "carriage25g_endface_dc600",
                    "general_janney_coupler", "scharfenberg_coupler", "crh2a_auto_coupler" -> true;
            default -> false;
        };
    }
}
