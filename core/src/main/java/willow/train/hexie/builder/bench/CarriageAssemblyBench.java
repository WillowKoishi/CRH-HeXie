package willow.train.hexie.builder.bench;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpace.TouchingAttachment;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.archive.MissingBlockMigration;
import willow.train.hexie.builder.carrier.RackCargo;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.bogey.BogeyArchiveParticipant;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.coupler.CouplerRegistry;

/**
 * Carriage assembly bench state and floppy lifecycle. Capture coordinates, archive conversion
 * and participant writes use one oriented volume. Slot changes follow successful world edits.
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
            boolean requiresOverwriteConfirm,
            boolean requiresMissingBlockConfirm,
            int missingBlockCount) {
        public ExpandResult {
            conflictingWorldCells = List.copyOf(conflictingWorldCells);
            missingBlockCount = Math.max(0, missingBlockCount);
        }

        public ExpandResult(boolean success, List<Cell> conflictingWorldCells, String message) {
            this(success, conflictingWorldCells, message, false, false, 0);
        }

        public ExpandResult(boolean success, List<Cell> conflictingWorldCells, String message,
                            boolean requiresOverwriteConfirm) {
            this(success, conflictingWorldCells, message, requiresOverwriteConfirm, false, 0);
        }
    }

    public record ExtractResult(boolean success, StorageMediaRef floppyRef, CrhArchive archive, String message) {}

    private final Cell benchPos;
    private Face benchFacing;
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
    private CrhArchive.RunningGear configuredGear = CrhArchive.RunningGear.EMPTY;

    public CarriageAssemblyBench(Cell benchPos, Face benchFacing) {
        this.benchPos = Objects.requireNonNull(benchPos, "benchPos");
        setBenchFacing(benchFacing);
    }

    /** Bounds, offsets and fallback gear are bench-local and rotate with the bench. */
    public void setBenchFacing(Face benchFacing) {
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
        return captureOrigin(benchFacing, offsetX, offsetY, offsetZ);
    }

    private Cell captureOrigin(Face facing, int x, int y, int z) {
        Cell base = new Cell(benchPos.x(), benchPos.y() + ELEVATION_Y, benchPos.z());
        return toWorldCell(base, new Cell(x, y, z), cwRotationsFromNorth(facing));
    }

    private BenchVolume volume() {
        return new BenchVolume(captureOrigin(), benchFacing, widthX, heightY, lengthZ);
    }

    /** Returns {@code true} if the current capture box includes {@link #benchPos()}. */
    public boolean containsBenchPos() {
        return volume().contains(benchPos);
    }

    /** Returns {@code true} if a capture box with the given parameters would include {@link #benchPos()}. */
    public boolean wouldContainBenchPos(Face facing, int w, int h, int l, int ox, int oy, int oz) {
        Face resolvedFacing = (facing == null || facing == Face.UP || facing == Face.DOWN) ? benchFacing : facing;
        Cell origin = captureOrigin(resolvedFacing, ox, oy, oz);
        return new BenchVolume(origin, resolvedFacing, w, h, l).contains(benchPos);
    }

    /** Inclusive minimum world cell of the elevated capture box. */
    public Cell boxMin() {
        return volume().min;
    }

    /** Inclusive maximum world cell of the elevated capture box. */
    public Cell boxMax() {
        return volume().max;
    }

    public boolean hasExplicitFloorHeight() { return floorHeightExplicitlySet; }

    public void setFloorHeight(int floorHeight) {
        restoreFloorHeight(floorHeight, floorHeightExplicitlySet || this.floorHeight != floorHeight);
    }

    public void restoreFloorHeight(int floorHeight, boolean explicit) {
        if (floorHeight < MIN_FLOOR_HEIGHT || floorHeight > MAX_FLOOR_HEIGHT) {
            throw new IllegalArgumentException("floorHeight outside [" + MIN_FLOOR_HEIGHT + ", " + MAX_FLOOR_HEIGHT + "]");
        }
        this.floorHeight = floorHeight;
        this.floorHeightExplicitlySet = explicit;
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

    public CrhArchive.RunningGear configuredGear() { return configuredGear; }

    public void setConfiguredGear(CrhArchive.RunningGear gear) {
        configuredGear = Objects.requireNonNull(gear, "gear");
    }

    public void setConfiguredBogeys(List<CrhArchive.BogeySnapshot> bogeys) {
        configuredGear = new CrhArchive.RunningGear(bogeys, configuredGear.couplers());
    }

    public void setConfiguredCouplers(List<CrhArchive.CouplerSnapshot> couplers) {
        configuredGear = new CrhArchive.RunningGear(configuredGear.bogeys(), couplers);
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
        return volume().conflicts(worldSpace, Map.of());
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
        this.configuredGear = CrhArchive.RunningGear.EMPTY;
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
     * Checks the final capture box, including any expansion needed for the archive.
     * An occupied cell requires explicit overwrite confirmation before the world can change.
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
        return insertAndExpand(
                floppy, worldSpace, assetStore, participants, migrationCapabilities, allowOverwrite, true);
    }

    /**
     * Inserts a loaded Harmony Floppy and expands its carriage into {@code worldSpace} with optional
     * {@link MissingBlockMigration.BlockCapabilities}, overwrite-and-merge control, and missing-block
     * confirmation gating.
     */
    public ExpandResult insertAndExpand(
            StorageMediaRef floppy,
            BlockSpace worldSpace,
            ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants,
            MissingBlockMigration.BlockCapabilities migrationCapabilities,
            boolean allowOverwrite,
            boolean allowMissingBlocks) throws IOException {
        return insertAndExpand(floppy, worldSpace, assetStore, participants, migrationCapabilities,
                allowOverwrite, allowMissingBlocks, RackCargo.EMPTY);
    }

    public ExpandResult insertAndExpand(
            StorageMediaRef floppy, BlockSpace worldSpace, ContentAssetStore assetStore,
            ArchiveParticipant.Registry participants, MissingBlockMigration.BlockCapabilities migrationCapabilities,
            boolean allowOverwrite, boolean allowMissingBlocks, RackCargo cargo) throws IOException {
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
        CrhArchive archive;
        int missingBlockCount = 0;
        if (migrationCapabilities != null) {
            CrhArchiveCodec.DecodedArchive decoded = CrhArchiveCodec.decodeWithReport(rawOpt.get(), migrationCapabilities);
            archive = decoded.archive();
            missingBlockCount = decoded.missingBlockCount();
        } else {
            archive = CrhArchiveCodec.decode(rawOpt.get());
        }
        if (archive.kind() != CrhArchive.Kind.CARRIAGE) {
            return new ExpandResult(false, List.of(), "Harmony Floppy archive is not a single CARRIAGE");
        }
        CrhArchive.CarriageEntry car = archive.carriages().get(0);

        var expansion = new BenchExpansion(car, participants);
        if (!expansion.fits()) return new ExpandResult(false, List.of(), expansion.rejection());
        BenchVolume target = expansion.expanded(volume());
        if (target.contains(benchPos)) {
            return new ExpandResult(false, List.of(benchPos), "Capture area cannot overlap the Assembly Bench block");
        }
        var targets = expansion.targets(target);
        List<Cell> outside = targets.outOfBounds(worldSpace);
        if (!outside.isEmpty()) {
            lastConflicts = outside;
            slotState = SlotState.CONFLICT_BLOCKED;
            return new ExpandResult(false, outside,
                    "Expansion blocked: " + outside.size() + " cell(s) out of world bounds", false);
        }
        if (!allowMissingBlocks && missingBlockCount > 0) {
            return new ExpandResult(false, List.of(),
                    "Expansion requires confirmation: " + missingBlockCount + " missing block(s) in floppy",
                    false, true, missingBlockCount);
        }
        if (!allowOverwrite) {
            List<Cell> conflicts = targets.conflicts(worldSpace);
            if (!conflicts.isEmpty()) {
                return new ExpandResult(false, conflicts,
                        "Expansion requires confirmation: " + conflicts.size() + " occupied cell(s) in capture area", true);
            }
        }

        var bogeys = car.participantSections().get(BogeyArchiveParticipant.SECTION_ID);
        var gear = RunningGearScanner.fromBench(car.blocks(), bogeys == null ? Map.of() : bogeys.attachments(), 0, null);
        var fallback = new CrhArchive.RunningGear(
                gear.bogeys().isEmpty() ? car.bogeys() : List.of(),
                gear.couplers().isEmpty() ? car.couplers() : List.of());
        var loaded = StorageMediaRef.fromArchive(floppy.mediaKind(), floppy.archiveHash(), archive);
        List<AssetHash> retainedAssets = new ArrayList<>();
        try {
            for (Map.Entry<AssetHash, CrhArchive.EmbeddedAsset> entry : archive.embeddedAssets().entrySet()) {
                assetStore.putVerified(entry.getValue().kind(), entry.getKey(), entry.getValue().bytes());
                assetStore.retain(entry.getKey());
                retainedAssets.add(entry.getKey());
            }

            targets.install(worldSpace, participants, allowOverwrite, cargo);
        } catch (Throwable failure) {
            try {
                assetStore.releaseAll(retainedAssets);
            } catch (Throwable releaseErr) {
                failure.addSuppressed(releaseErr);
            }
            return new ExpandResult(false, List.of(), editFailure("Expand", failure));
        }

        setCaptureBounds(target.width, target.height, target.length);
        restoreFloorHeight(car.floorHeight(), gear.floorHeightOr(car.floorHeight()) != car.floorHeight());
        this.carriageTitle = archive.title();
        this.trainName = archive.trainName();
        this.configuredGear = fallback;
        this.insertedFloppy = loaded;
        this.slotState = SlotState.LOADED_EDITING;
        this.lastConflicts = List.of();
        return new ExpandResult(true, List.of(), "Expanded carriage '" + archive.title() + "' into bench");
    }

    /**
     * Validates the encoded carriage before clearing any cells. The transaction keeps the
     * original anchor for each {@link TouchingAttachment} until the whole edit succeeds.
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

        AssetHash retainedArchiveHash = null;
        try {
            var capture = new BenchCapture(worldSpace, volume());
            if (!capture.hasBlocks()) {
                capture.clear();
                return eject(StorageMediaRef.empty(StorageMediaRef.MediaKind.FLOPPY), null, "Ejected empty Harmony Floppy");
            }

            var sections = capture.extract(participants);
            var scanResult = capture.runningGear(sections, couplerRegistry);
            if (!scanResult.tunedHeightsConsistent()) {
                return new ExtractResult(false, null, null,
                        "Inconsistent bogey floor heights inside capture area; all bogeys must share the same floor height");
            }
            int effectiveFloorHeight = floorHeightExplicitlySet ? floorHeight : scanResult.floorHeightOr(floorHeight);
            var car = capture.carriage(sections, scanResult, configuredGear, effectiveFloorHeight);
            var embedded = CrhArchiveCodec.collectEmbeddedAssets(capture.assets(car, participants), assetStore);
            CrhArchive archive = new CrhArchive(
                    CrhArchive.Kind.CARRIAGE, carriageTitle,
                    insertedFloppy.author().isBlank() ? author : insertedFloppy.author(), trainName, nowMs, modVersion,
                    effectiveFloorHeight, List.of(car), List.of(), embedded);
            byte[] encoded = CrhArchiveCodec.encode(archive);
            CrhArchiveCodec.decode(encoded);
            AssetHash archiveHash = assetStore.put(AssetKind.CRH_ARCHIVE, encoded);
            assetStore.retain(archiveHash);
            retainedArchiveHash = archiveHash;
            StorageMediaRef populatedFloppy = StorageMediaRef.fromArchive(
                    StorageMediaRef.MediaKind.FLOPPY, archiveHash, archive);

            capture.clear();
            return eject(populatedFloppy, archive, "Packed carriage into Harmony Floppy");
        } catch (Throwable failure) {
            if (retainedArchiveHash != null) {
                try {
                    assetStore.release(retainedArchiveHash);
                } catch (Throwable releaseErr) {
                    failure.addSuppressed(releaseErr);
                }
            }
            return new ExtractResult(false, null, null, editFailure("Pack/clear", failure));
        }
    }

    private static String editFailure(String operation, Throwable failure) {
        Throwable[] recovery = failure.getSuppressed();
        if (recovery.length == 0) return operation + " aborted and rolled back: " + failure.getMessage();
        return operation + " failed (" + failure.getMessage() + "). Recovery incomplete ("
                + recovery[0].getMessage() + ").";
    }

    private ExtractResult eject(StorageMediaRef floppy, CrhArchive archive, String message) {
        insertedFloppy = null;
        slotState = SlotState.EMPTY;
        lastConflicts = List.of();
        configuredGear = CrhArchive.RunningGear.EMPTY;
        return new ExtractResult(true, floppy, archive, message);
    }

    /**
     * Generates Channel E gizmo overlay primitives for the Assembly Bench wireframe frame
     * and any red pre-expand conflict boxes.
     */
    public GizmoOverlaySubmission buildOverlay(String channelId) {
        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>();
        BenchVolume current = volume();
        Cell mn = current.min;
        Cell mx = current.max;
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
}
