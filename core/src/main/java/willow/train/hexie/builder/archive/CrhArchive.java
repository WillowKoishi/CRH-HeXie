package willow.train.hexie.builder.archive;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.MountType;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Self-contained {@code .crh} v3 archive model supporting both single carriages (Harmony Floppy)
 * and full consists (Harmony Magneto-Optical Disc).
 *
 * <h3>Hard V3 Cleanliness &amp; Floor-Height Invariants</h3>
 * <ul>
 *   <li>Archives NEVER store SuperGlue, dimension IDs, world origin coordinates, or previous
 *       carriage/train UUIDs. All cells are canonical local coordinates relative to {@code (0, 0, 0)}
 *       facing North ({@code -Z}).</li>
 *   <li>Each {@link CarriageEntry} carries its own canonical integer {@link CarriageEntry#floorHeight()}
 *       clamped to {@code [10, 30]} (default {@link #DEFAULT_FLOOR_HEIGHT} = {@code 24}), enabling
 *       heterogeneous multi-carriage Magneto-Optical Disc consists without losing per-carriage floor height.</li>
 *   <li>Archive-level {@link #floorHeight()} ALWAYS equals {@code carriages.get(0).floorHeight()}
 *       for summary display ({@code StorageMediaRef}).</li>
 *   <li>Every {@link BogeySnapshot#localPosition()} stores canonical <strong>unshifted</strong>
 *       carriage-local coordinates (floor offset NOT subtracted or baked into {@code y()}); floor
 *       offset is applied once per carriage on deploy/read so repeated pickup/deploy cycles incur
 *       zero vertical drift ({@code deltaY == 0}).</li>
 *   <li>All block-entity data and participant sections are strictly strong-typed Z0 {@code CellPayload}
 *       and {@link ArchiveParticipant.SectionData} structures (zero raw SNBT strings or opaque byte
 *       section blobs).</li>
 * </ul>
 */
public record CrhArchive(
        Kind kind,
        String title,
        String author,
        String trainName,
        long createdAtMs,
        String modVersion,
        int floorHeight,
        List<CarriageEntry> carriages,
        List<CouplingSpec> couplings,
        Map<AssetHash, EmbeddedAsset> embeddedAssets,
        TrainState trainState
) {
    public static final int MIN_FLOOR_HEIGHT = BogeyTuning.MIN_HEIGHT;          // 10
    public static final int MAX_FLOOR_HEIGHT = BogeyTuning.MAX_HEIGHT;          // 30
    public static final int DEFAULT_FLOOR_HEIGHT = BogeyTuning.DEFAULT_HEIGHT;  // 20 (2.0m)

    public enum Kind {
        CARRIAGE(1),
        CONSIST(2);

        private final int wireId;

        Kind(int wireId) {
            this.wireId = wireId;
        }

        public int wireId() {
            return wireId;
        }

        public static Kind fromWireId(int id) {
            for (Kind k : values()) {
                if (k.wireId == id) return k;
            }
            throw new IllegalArgumentException("Unknown .crh archive kind id: " + id);
        }
    }

    /**
     * Canonical bogey mount snapshot inside a {@link CarriageEntry}.
     *
     * <p><strong>Canonical unshifted Y invariant:</strong> {@link #localPosition()} holds the
     * canonical unshifted carriage-local mount point (matching {@code CarriageDefinition.baseBogeys()},
     * with {@code BogeyTuning.floorOffset(floorHeight)} NOT subtracted or baked into {@code y()}).
     */
    public record BogeySnapshot(
            String modelId,
            double longitudinal,
            MountType mountType,
            Point3 localPosition,
            double lateralLimit,
            boolean reversed
    ) {
        public BogeySnapshot {
            Objects.requireNonNull(modelId, "modelId");
            Objects.requireNonNull(mountType, "mountType");
            Objects.requireNonNull(localPosition, "localPosition");
            if (!Double.isFinite(longitudinal) || !Double.isFinite(lateralLimit) || lateralLimit < 0.0) {
                throw new IllegalArgumentException("Invalid BogeySnapshot metrics");
            }
        }

        /** Explicit alias emphasizing that {@link #localPosition()} is canonical unshifted carriage-local coordinates. */
        public Point3 canonicalLocalPosition() {
            return localPosition;
        }

        /** Derives the solver-shifted local position for {@code floorHeight} by subtracting {@link BogeyTuning#floorOffset(int)} once. */
        public Point3 shiftedLocalPosition(int floorHeight) {
            double offset = BogeyTuning.floorOffset(clampFloorHeight(floorHeight));
            return offset == 0.0 ? localPosition : localPosition.plus(new Point3(0.0, -offset, 0.0));
        }

        /**
         * Builds a canonical unshifted {@link BogeySnapshot} from an already floor-shifted solver
         * mount position by restoring {@code +BogeyTuning.floorOffset(floorHeight)} to {@code y()}.
         */
        public static BogeySnapshot fromShiftedLocalPosition(
                String modelId,
                double longitudinal,
                MountType mountType,
                Point3 shiftedLocalPosition,
                int floorHeight,
                double lateralLimit,
                boolean reversed) {
            Objects.requireNonNull(shiftedLocalPosition, "shiftedLocalPosition");
            double offset = BogeyTuning.floorOffset(clampFloorHeight(floorHeight));
            Point3 canonical = offset == 0.0
                    ? shiftedLocalPosition
                    : shiftedLocalPosition.plus(new Point3(0.0, offset, 0.0));
            return new BogeySnapshot(modelId, longitudinal, mountType, canonical, lateralLimit, reversed);
        }
    }

    public record CouplerSnapshot(
            CouplingFacing facing,
            Point3 pivotLocal,
            double axisX,
            double axisZ,
            CouplingKind couplingKind,
            double reachMeters,
            String profileId,
            Point3 start, Point3 complete, CouplerAdapter adapter, CouplingEndpoint.Visual visual
    ) {
        public CouplerSnapshot(CouplingFacing facing, Point3 pivotLocal, double axisX, double axisZ,
                               CouplingKind couplingKind, double reachMeters, String profileId) {
            this(facing, pivotLocal, axisX, axisZ, couplingKind, reachMeters, profileId, null, null, null, null);
        }

        public CouplerSnapshot(CouplingEndpoint ep) {
            this(ep.facing(), ep.blockCenter(), ep.axis().x(), ep.axis().z(), ep.kind(), ep.maxExtension(),
                    ep.model(), ep.start(), ep.complete(), ep.adapter(), ep.visual());
        }

        public CouplerSnapshot {
            if ((start == null) != (complete == null) || (start == null && (adapter != null || visual != null)))
                throw new IllegalArgumentException("Incomplete coupler geometry");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(pivotLocal, "pivotLocal");
            Objects.requireNonNull(couplingKind, "couplingKind");
            Objects.requireNonNull(profileId, "profileId");
            if (!Double.isFinite(axisX) || !Double.isFinite(axisZ)
                    || !Double.isFinite(reachMeters) || reachMeters < 0.0) {
                throw new IllegalArgumentException("Invalid CouplerSnapshot metrics");
            }
        }
    }

    /** Gear retained when an archive has no corresponding blocks or attachments in the world. */
    public record RunningGear(List<BogeySnapshot> bogeys, List<CouplerSnapshot> couplers) {
        public static final RunningGear EMPTY = new RunningGear(List.of(), List.of());

        public RunningGear {
            bogeys = List.copyOf(bogeys);
            couplers = List.copyOf(couplers);
        }

        public boolean isEmpty() {
            return bogeys.isEmpty() && couplers.isEmpty();
        }
    }

    /**
     * Single canonical-North carriage entry inside a {@link CrhArchive}.
     *
     * <p>Carries per-carriage {@link #floorHeight()} clamped to {@code [10, 30]} (default {@code 24}),
     * strong-typed {@link BlockStateData} cells (carrying {@code Optional<CellPayload>}), canonical
     * unshifted {@link BogeySnapshot}s, {@link CouplerSnapshot}s, and strong-typed API-4
     * {@link ArchiveParticipant.SectionData} entries keyed by participant section ID.
     */
    public record CarriageEntry(
            int sizeX,
            int sizeY,
            int sizeZ,
            double halfLengthFront,
            double halfLengthRear,
            boolean reversedInConsist,
            int floorHeight,
            Map<Cell, BlockStateData> blocks,
            List<BogeySnapshot> bogeys,
            List<CouplerSnapshot> couplers,
            Map<String, ArchiveParticipant.SectionData> participantSections
    ) {
        /**
         * Backward-compatible convenience constructor defaulting per-carriage {@code floorHeight}
         * to {@link #DEFAULT_FLOOR_HEIGHT} ({@code 24}).
         */
        public CarriageEntry(
                int sizeX,
                int sizeY,
                int sizeZ,
                double halfLengthFront,
                double halfLengthRear,
                boolean reversedInConsist,
                Map<Cell, BlockStateData> blocks,
                List<BogeySnapshot> bogeys,
                List<CouplerSnapshot> couplers,
                Map<String, ArchiveParticipant.SectionData> participantSections) {
            this(sizeX, sizeY, sizeZ, halfLengthFront, halfLengthRear, reversedInConsist,
                    DEFAULT_FLOOR_HEIGHT, blocks, bogeys, couplers, participantSections);
        }

        public CarriageEntry {
            if (sizeX < 0 || sizeY < 0 || sizeZ < 0) {
                throw new IllegalArgumentException("Negative carriage bounds");
            }
            if (!Double.isFinite(halfLengthFront) || halfLengthFront < 0.0
                    || !Double.isFinite(halfLengthRear) || halfLengthRear < 0.0) {
                throw new IllegalArgumentException("Invalid carriage half-lengths");
            }
            floorHeight = clampFloorHeight(floorHeight);

            Objects.requireNonNull(blocks, "blocks");
            if (blocks.isEmpty()) {
                blocks = Map.of();
            } else {
                Map<Cell, BlockStateData> blockCopy = new LinkedHashMap<>(blocks.size());
                for (Map.Entry<Cell, BlockStateData> entry : blocks.entrySet()) {
                    blockCopy.put(
                            Objects.requireNonNull(entry.getKey(), "block cell"),
                            Objects.requireNonNull(entry.getValue(), "block state"));
                }
                blocks = Collections.unmodifiableMap(blockCopy);
            }

            bogeys = List.copyOf(Objects.requireNonNull(bogeys, "bogeys"));
            couplers = List.copyOf(Objects.requireNonNull(couplers, "couplers"));

            Map<String, ArchiveParticipant.SectionData> sectionCopy = new LinkedHashMap<>();
            if (participantSections != null) {
                for (Map.Entry<String, ArchiveParticipant.SectionData> entry : participantSections.entrySet()) {
                    String sectionId = entry.getKey();
                    ArchiveParticipant.SectionData data = entry.getValue();
                    if (sectionId != null && !sectionId.isBlank() && data != null && !data.isEmpty()) {
                        sectionCopy.put(sectionId.trim(), data);
                    }
                }
            }
            participantSections = sectionCopy.isEmpty()
                    ? Map.of()
                    : Collections.unmodifiableMap(sectionCopy);
        }

        /** Physical vertical floor offset in blocks derived from this carriage's {@link #floorHeight()}. */
        public double floorOffset() {
            return BogeyTuning.floorOffset(floorHeight);
        }

        /** Returns a copy with {@link #floorHeight()} updated (clamped to {@code [10, 30]}). */
        public CarriageEntry withFloorHeight(int nextFloorHeight) {
            int clamped = clampFloorHeight(nextFloorHeight);
            if (clamped == floorHeight) {
                return this;
            }
            return new CarriageEntry(
                    sizeX, sizeY, sizeZ, halfLengthFront, halfLengthRear, reversedInConsist,
                    clamped, blocks, bogeys, couplers, participantSections);
        }

        /** Returns the typed {@link ArchiveParticipant.SectionData} for {@code sectionId}, or {@link ArchiveParticipant.SectionData#EMPTY}. */
        public ArchiveParticipant.SectionData section(String sectionId) {
            if (sectionId == null) {
                return ArchiveParticipant.SectionData.EMPTY;
            }
            return participantSections.getOrDefault(sectionId, ArchiveParticipant.SectionData.EMPTY);
        }

        /** Returns the typed {@link ArchiveParticipant.SectionData} for {@code sectionId}, if present. */
        public Optional<ArchiveParticipant.SectionData> findSection(String sectionId) {
            return sectionId == null ? Optional.empty() : Optional.ofNullable(participantSections.get(sectionId));
        }

        /** Collects every SHA-256 {@link AssetHash} referenced by this carriage's blocks and participant sections. */
        public Set<AssetHash> referencedAssets() {
            Set<AssetHash> out = new LinkedHashSet<>();
            for (BlockStateData state : blocks.values()) {
                out.addAll(state.referencedAssets());
            }
            for (ArchiveParticipant.SectionData section : participantSections.values()) {
                out.addAll(section.referencedAssets());
            }
            return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
        }
    }

    /** Endpoint indices refer to each carriage's own couplers list. Older media only identify cars. */
    public record CouplingSpec(int frontCarriageIndex, int rearCarriageIndex, CouplingKind kind,
                               int frontEndpoint, int rearEndpoint) {
        public CouplingSpec(int frontCarriageIndex, int rearCarriageIndex, CouplingKind kind) {
            this(frontCarriageIndex, rearCarriageIndex, kind, -1, -1);
        }

        public CouplingSpec {
            Objects.requireNonNull(kind, "kind");
            if (frontEndpoint < -1 || rearEndpoint < -1 || (frontEndpoint < 0) != (rearEndpoint < 0))
                throw new IllegalArgumentException("Invalid coupling endpoint indices");
            if (frontCarriageIndex < 0 || rearCarriageIndex < 0 || frontCarriageIndex == rearCarriageIndex) {
                throw new IllegalArgumentException("Invalid coupling indices");
            }
        }
    }

    public record EmbeddedAsset(AssetKind kind, byte[] bytes) {
        public EmbeddedAsset {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(bytes, "bytes");
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        int byteLength() {
            return bytes.length;
        }

        // The codec can stream an immutable asset without cloning the entire mesh or image.
        void writeTo(OutputStream out) throws IOException {
            out.write(bytes);
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof EmbeddedAsset that
                    && kind == that.kind
                    && Arrays.equals(bytes, that.bytes);
        }

        @Override
        public int hashCode() {
            return 31 * kind.hashCode() + Arrays.hashCode(bytes);
        }

        @Override
        public String toString() {
            return "EmbeddedAsset[kind=" + kind + ", bytes=" + bytes.length + "B]";
        }
    }

    /**
     * Optional train-level owner identity and native backend schedule preserved when picking up a live
     * consist/carriage into storage media (e.g. Create {@code Train.owner} + resolved player name and
     * conductor/blaze-burner {@code ScheduleRuntime} outside HeXie driving consoles).
     */
    public record TrainState(
            UUID ownerId,
            String ownerName,
            String nativeScheduleFormat,
            byte[] nativeScheduleData
    ) {
        public static final int MAX_OWNER_NAME_BYTES = TrainName.MAX_UTF8_BYTES;
        public static final int MAX_SCHEDULE_FORMAT_BYTES = 128;
        public static final int MAX_NATIVE_SCHEDULE_BYTES = 2 * 1024 * 1024;
        public static final TrainState EMPTY = new TrainState(null, "", "", new byte[0]);

        public TrainState {
            ownerName = TrainName.normalize(ownerName);
            nativeScheduleFormat = nativeScheduleFormat == null ? "" : nativeScheduleFormat.trim();
            if (nativeScheduleData == null || nativeScheduleData.length == 0) {
                nativeScheduleData = new byte[0];
                nativeScheduleFormat = "";
            } else {
                if (nativeScheduleFormat.isEmpty()) {
                    throw new IllegalArgumentException("nativeScheduleFormat must be non-blank when nativeScheduleData is non-empty");
                }
                if (nativeScheduleData.length > MAX_NATIVE_SCHEDULE_BYTES) {
                    throw new IllegalArgumentException("nativeScheduleData exceeds max bytes: " + nativeScheduleData.length);
                }
                nativeScheduleData = nativeScheduleData.clone();
            }
        }

        public static TrainState ofOwner(UUID ownerId, String ownerName) {
            String normalized = TrainName.normalize(ownerName);
            if (ownerId == null && normalized.isEmpty()) return EMPTY;
            return new TrainState(ownerId, normalized, "", new byte[0]);
        }

        @Override
        public byte[] nativeScheduleData() {
            return nativeScheduleData.clone();
        }

        int nativeScheduleByteLength() {
            return nativeScheduleData.length;
        }

        void writeNativeScheduleTo(OutputStream out) throws IOException {
            out.write(nativeScheduleData);
        }

        public boolean hasOwner() {
            return ownerId != null || !ownerName.isEmpty();
        }

        public boolean hasNativeSchedule() {
            return nativeScheduleData.length > 0 && !nativeScheduleFormat.isEmpty();
        }

        public boolean isEmpty() {
            return !hasOwner() && !hasNativeSchedule();
        }

        public TrainState withoutNativeSchedule() {
            return hasNativeSchedule() ? ofOwner(ownerId, ownerName) : this;
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof TrainState that
                    && Objects.equals(ownerId, that.ownerId)
                    && ownerName.equals(that.ownerName)
                    && nativeScheduleFormat.equals(that.nativeScheduleFormat)
                    && Arrays.equals(nativeScheduleData, that.nativeScheduleData);
        }

        @Override
        public int hashCode() {
            int h = Objects.hash(ownerId, ownerName, nativeScheduleFormat);
            return 31 * h + Arrays.hashCode(nativeScheduleData);
        }

        @Override
        public String toString() {
            return "TrainState[ownerId=" + ownerId + ", ownerName=" + ownerName
                    + ", nativeScheduleFormat=" + nativeScheduleFormat
                    + ", nativeScheduleBytes=" + nativeScheduleData.length + "B]";
        }
    }

    /**
     * Convenience constructor deriving archive-level summary {@link #floorHeight()} directly from
     * {@code carriages.get(0).floorHeight()}.
     */
    public CrhArchive(
            Kind kind,
            String title,
            String author,
            long createdAtMs,
            String modVersion,
            List<CarriageEntry> carriages,
            List<CouplingSpec> couplings,
            Map<AssetHash, EmbeddedAsset> embeddedAssets) {
        this(kind, title, author, createdAtMs, modVersion,
                (carriages == null || carriages.isEmpty() || carriages.get(0) == null)
                        ? DEFAULT_FLOOR_HEIGHT
                        : carriages.get(0).floorHeight(),
                carriages, couplings, embeddedAssets);
    }

    public CrhArchive(Kind kind, String title, String author, long createdAtMs, String modVersion,
                      int floorHeight, List<CarriageEntry> carriages, List<CouplingSpec> couplings,
                      Map<AssetHash, EmbeddedAsset> embeddedAssets) {
        this(kind, title, author, "", createdAtMs, modVersion, floorHeight, carriages, couplings, embeddedAssets, TrainState.EMPTY);
    }

    public CrhArchive(Kind kind, String title, String author, String trainName, long createdAtMs, String modVersion,
                      int floorHeight, List<CarriageEntry> carriages, List<CouplingSpec> couplings,
                      Map<AssetHash, EmbeddedAsset> embeddedAssets) {
        this(kind, title, author, trainName, createdAtMs, modVersion, floorHeight, carriages, couplings, embeddedAssets, TrainState.EMPTY);
    }

    public CrhArchive {
        Objects.requireNonNull(kind, "kind");
        title = title == null ? "" : title.trim();
        author = author == null ? "" : author.trim();
        trainName = TrainName.normalize(trainName);
        modVersion = modVersion == null ? "3.0.0" : modVersion.trim();
        carriages = List.copyOf(Objects.requireNonNull(carriages, "carriages"));
        couplings = List.copyOf(Objects.requireNonNull(couplings, "couplings"));
        trainState = trainState == null ? TrainState.EMPTY : trainState;
        Objects.requireNonNull(embeddedAssets, "embeddedAssets");
        if (embeddedAssets.isEmpty()) {
            embeddedAssets = Map.of();
        } else {
            Map<AssetHash, EmbeddedAsset> assetCopy = new LinkedHashMap<>(embeddedAssets.size());
            for (Map.Entry<AssetHash, EmbeddedAsset> entry : embeddedAssets.entrySet()) {
                assetCopy.put(
                        Objects.requireNonNull(entry.getKey(), "embeddedAsset hash"),
                        Objects.requireNonNull(entry.getValue(), "embeddedAsset value"));
            }
            embeddedAssets = Collections.unmodifiableMap(assetCopy);
        }
        if (carriages.isEmpty()) {
            throw new IllegalArgumentException("CrhArchive requires at least one carriage");
        }
        if (kind == Kind.CARRIAGE && carriages.size() != 1) {
            throw new IllegalArgumentException("CARRIAGE archive must contain exactly 1 carriage, got " + carriages.size());
        }
        for (CouplingSpec c : couplings) {
            if (c.frontCarriageIndex() >= carriages.size() || c.rearCarriageIndex() >= carriages.size()) {
                throw new IllegalArgumentException("Coupling index out of range");
            }
            if (c.frontEndpoint() >= carriages.get(c.frontCarriageIndex()).couplers().size()
                    || c.rearEndpoint() >= carriages.get(c.rearCarriageIndex()).couplers().size())
                throw new IllegalArgumentException("Coupling endpoint index out of range");
        }
        // Archive-level summary floorHeight ALWAYS reflects carriages.get(0).floorHeight()
        // while preserving distinct per-carriage floorHeight values across multi-carriage consists.
        floorHeight = carriages.get(0).floorHeight();
    }

    /**
     * Convenience factory applying a uniform {@code uniformFloorHeight} (clamped {@code 10..30})
     * across every carriage in {@code carriages} (e.g. migrating legacy callers that did not assign
     * per-carriage floor heights on each {@link CarriageEntry}).
     */
    public static CrhArchive withUniformFloorHeight(
            Kind kind,
            String title,
            String author,
            long createdAtMs,
            String modVersion,
            int uniformFloorHeight,
            List<CarriageEntry> carriages,
            List<CouplingSpec> couplings,
            Map<AssetHash, EmbeddedAsset> embeddedAssets) {
        Objects.requireNonNull(carriages, "carriages");
        int clamped = clampFloorHeight(uniformFloorHeight);
        List<CarriageEntry> stamped = new ArrayList<>(carriages.size());
        for (CarriageEntry car : carriages) {
            stamped.add(Objects.requireNonNull(car, "carriage").withFloorHeight(clamped));
        }
        return new CrhArchive(kind, title, author, createdAtMs, modVersion, clamped, stamped, couplings, embeddedAssets);
    }

    /** Clamps any integer floor height into the canonical {@code [10, 30]} range. */
    public static int clampFloorHeight(int floorHeight) {
        return BogeyTuning.clampHeight(floorHeight);
    }

    public int totalBlockCount() {
        int sum = 0;
        for (CarriageEntry c : carriages) {
            sum += c.blocks().size();
        }
        return sum;
    }

    public double totalLengthMeters() {
        double sum = 0.0;
        for (CarriageEntry c : carriages) {
            double len = c.halfLengthFront() + c.halfLengthRear();
            sum += len > 0.0 ? len : c.sizeZ();
        }
        return sum;
    }

    /** Collects every SHA-256 {@link AssetHash} referenced across all carriages in this archive. */
    public Set<AssetHash> allReferencedAssets() {
        Set<AssetHash> out = new LinkedHashSet<>();
        for (CarriageEntry c : carriages) {
            out.addAll(c.referencedAssets());
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }
}
