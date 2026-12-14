package willow.train.hexie.flow;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.bench.BlockStateRotator;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.MountType;
import willow.train.hexie.running.bogey.BogeyModel;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BogeyType;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.running.bogey.BuiltinBogeyProfile;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.coupler.CouplerType;

/**
 * Pure-Java builder that converts a CarriageFlow prefab carriage's normalized block map into a
 * self-contained {@link CrhArchive} ({@link CrhArchive.Kind#CARRIAGE}), persists the encoded
 * {@code .crh} v3.1 bytes into {@link ContentAssetStore} ({@link AssetKind#CRH_ARCHIVE}), retains
 * its SHA-256 {@link AssetHash}, and returns a lightweight {@link StorageMediaRef} for Harmony
 * Floppy deployment and Assembly Bench expansion.
 *
 * <h3>Locked V3 Invariants</h3>
 * <ul>
 *   <li>ZERO raw {@code .crh} bytes ever touch item NBT (item carries only lightweight metadata /
 *       SHA-256 {@link StorageMediaRef});</li>
 *   <li>ZERO SuperGlue, dimension IDs, world origins, or stale UUIDs inside the generated archive;</li>
 *   <li>Canonical unshifted bogey Y invariant: {@link CrhArchive.BogeySnapshot#localPosition()}
 *       stores unshifted block-center coordinates ({@code cell + 0.5 + longitudinalDisplacement});
 *       floor offset is never baked into {@code y()};</li>
 *   <li>Canonical coupler model ID {@code "hexie:knuckle"} ({@link CouplerCellData#CANONICAL_KNUCKLE_MODEL});</li>
 *   <li>Deterministic cell ordering and {@code createdAtMs = 0L} so identical prefabs hash to the
 *       exact same SHA-256 {@link AssetHash} in {@link ContentAssetStore}.</li>
 * </ul>
 */
public final class PrefabCarriageArchiveBuilder {
    public static final String DEFAULT_AUTHOR = "hexie";
    public static final String DEFAULT_MOD_VERSION = "3.0.0";

    /** Exact 16 canonical standalone bogey blocks matching {@code CarriageAssemblyBench}. */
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

    /** Canonical built-in coupler and end-face blocks using canonical {@code "hexie:knuckle"}. */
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

    private static final Comparator<Map.Entry<Cell, BlockStateData>> CELL_ORDER =
            Comparator.comparingInt((Map.Entry<Cell, BlockStateData> e) -> e.getKey().x())
                    .thenComparingInt(e -> e.getKey().y())
                    .thenComparingInt(e -> e.getKey().z());

    /** Result pairing the lightweight {@link StorageMediaRef} with the built {@link CrhArchive}. */
    public record BuiltPrefab(StorageMediaRef mediaRef, CrhArchive archive) {
        public BuiltPrefab {
            Objects.requireNonNull(mediaRef, "mediaRef");
            Objects.requireNonNull(archive, "archive");
        }
    }

    private PrefabCarriageArchiveBuilder() {}

    /**
     * Converts {@code normalizedCells} into a canonical {@link CrhArchive.Kind#CARRIAGE} archive,
     * encodes and stores it in {@code assetStore} under {@link AssetKind#CRH_ARCHIVE}, retains its
     * SHA-256 {@link AssetHash}, and returns the resulting {@link BuiltPrefab}.
     *
     * <p>Air and track blocks are stripped cleanly. Uncentered {@code [0..size-1]} inputs (such as
     * raw bundled {@code *_cart.nbt} files) are centered canonically in X/Z with {@code minY == 0}
     * so they expand cleanly on {@code CarriageAssemblyBench} and deploy centered onto floating rail;
     * already-centered inputs preserve their existing X/Z alignment with {@code minY == 0}.
     */
    public static BuiltPrefab buildAndStore(
            String title,
            Map<Cell, BlockStateData> normalizedCells,
            int defaultFloorHeight,
            ContentAssetStore assetStore,
            BogeyRegistry bogeys,
            CouplerRegistry couplers
    ) throws IOException {
        CrhArchive archive = buildArchive(title, normalizedCells, defaultFloorHeight, assetStore, bogeys, couplers);
        byte[] encoded = CrhArchiveCodec.encode(archive);
        AssetHash hash = assetStore.put(AssetKind.CRH_ARCHIVE, encoded);
        assetStore.retain(hash);
        StorageMediaRef ref = StorageMediaRef.fromArchive(StorageMediaRef.MediaKind.FLOPPY, hash, archive);
        return new BuiltPrefab(ref, archive);
    }

    /** A held prefab can be inspected without creating a world blob or retaining its hash. */
    public static CrhArchive buildArchive(String title, Map<Cell, BlockStateData> normalizedCells,
                                          int defaultFloorHeight, ContentAssetStore assetStore,
                                          BogeyRegistry bogeys, CouplerRegistry couplers) throws IOException {
        Objects.requireNonNull(normalizedCells, "normalizedCells");
        Objects.requireNonNull(assetStore, "assetStore");

        List<Map.Entry<Cell, BlockStateData>> filtered = new ArrayList<>(normalizedCells.size());
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;

        for (Map.Entry<Cell, BlockStateData> entry : normalizedCells.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            if (cell == null || state == null || state.isAir()
                    || CarriageFlowCatalog.isTrackBlock(state)) {
                continue;
            }
            filtered.add(entry);
            minX = Math.min(minX, cell.x());
            maxX = Math.max(maxX, cell.x());
            minY = Math.min(minY, cell.y());
            maxY = Math.max(maxY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxZ = Math.max(maxZ, cell.z());
        }

        if (filtered.isEmpty()) {
            throw new IllegalArgumentException("Prefab carriage contains no non-air blocks");
        }

        int sizeX = maxX - minX + 1;
        int sizeY = maxY - minY + 1;
        int sizeZ = maxZ - minZ + 1;

        // Preserve already-centered X/Z coordinates while centering raw [0..size-1] structure boxes.
        boolean centeredX = (minX == 0 && maxX == 0) || (minX < 0 && maxX > 0);
        boolean centeredZ = (minZ == 0 && maxZ == 0) || (minZ < 0 && maxZ > 0);
        int shiftX = centeredX ? 0 : -(minX + sizeX / 2);
        int shiftY = -minY;
        int shiftZ = centeredZ ? 0 : -(minZ + sizeZ / 2);

        filtered.sort(CELL_ORDER);
        Map<Cell, BlockStateData> canonicalBlocks = new LinkedHashMap<>(filtered.size());
        for (Map.Entry<Cell, BlockStateData> entry : filtered) {
            Cell src = entry.getKey();
            Cell dst = (shiftX == 0 && shiftY == 0 && shiftZ == 0)
                    ? src
                    : new Cell(src.x() + shiftX, src.y() + shiftY, src.z() + shiftZ);
            canonicalBlocks.put(dst, markAssembledIfSupported(entry.getValue()));
        }

        List<CrhArchive.BogeySnapshot> bogeySnapshots = new ArrayList<>();
        List<CrhArchive.CouplerSnapshot> couplerSnapshots = new ArrayList<>();
        int fallbackFloorHeight = CrhArchive.clampFloorHeight(defaultFloorHeight);
        int effectiveFloorHeight = inferRunningGear(
                canonicalBlocks, fallbackFloorHeight, bogeys, couplers, bogeySnapshots, couplerSnapshots);

        Map<AssetHash, CrhArchive.EmbeddedAsset> embeddedAssets = collectEmbeddedAssets(canonicalBlocks, assetStore);

        double halfLengthFront = sizeZ * 0.5;
        double halfLengthRear = sizeZ * 0.5;
        String cleanTitle = title == null ? "" : title.trim();

        CrhArchive.CarriageEntry carriage = new CrhArchive.CarriageEntry(
                sizeX,
                sizeY,
                sizeZ,
                halfLengthFront,
                halfLengthRear,
                false,
                effectiveFloorHeight,
                canonicalBlocks,
                bogeySnapshots,
                couplerSnapshots,
                Map.of()
        );

        return new CrhArchive(
                CrhArchive.Kind.CARRIAGE,
                cleanTitle,
                DEFAULT_AUTHOR,
                0L,
                DEFAULT_MOD_VERSION,
                effectiveFloorHeight,
                List.of(carriage),
                List.of(),
                embeddedAssets
        );
    }

    // =========================================================================
    // Running-Gear Inference (1:1 Parity with CarriageAssemblyBench)
    // =========================================================================

    private static int inferRunningGear(
            Map<Cell, BlockStateData> canonicalBlocks,
            int fallbackFloorHeight,
            BogeyRegistry bogeys,
            CouplerRegistry couplers,
            List<CrhArchive.BogeySnapshot> outBogeys,
            List<CrhArchive.CouplerSnapshot> outCouplers
    ) {
        Integer scannedTunedFloorHeight = null;
        boolean tunedHeightsConsistent = true;
        Set<Cell> seenBogeyMountCells = new HashSet<>();
        Set<Cell> standaloneBogeyCells = new HashSet<>();

        // Pass 1: Standalone bogey blocks (registered BogeyRegistry types, 16 built-ins, or BogeyCellData payload)
        for (Map.Entry<Cell, BlockStateData> entry : canonicalBlocks.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            BlockId blockId = state.blockId();
            BogeyType regType = bogeys != null ? bogeys.findByBlockId(blockId).orElse(null) : null;
            BuiltinBogeyModel builtinDefault = blockId.isHexie() ? BOGEY_BLOCK_DEFAULTS.get(blockId.path()) : null;
            Optional<BogeyCellData> bogeyOpt = state.payloadAs(BogeyCellData.class);

            if (regType == null && builtinDefault == null && bogeyOpt.isEmpty()) {
                continue;
            }
            standaloneBogeyCells.add(cell);

            BogeyCellData bogeyData = bogeyOpt.orElse(null);

            if (seenBogeyMountCells.add(cell)) {
                String modelId = resolveBogeyModelId(bogeyData, regType, builtinDefault);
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
                BogeyMetrics metrics = resolveBogeyMetrics(modelId, regType, builtinDefault, bogeys);
                boolean xAxis = "x".equalsIgnoreCase(state.propertyOrDefault("axis", "z"));
                Point3 disp = BogeyTuning.longitudinalDisplacement(xAxis, longTicks);
                // Canonical unshifted block-center coordinates (floorOffset is NEVER baked into y())
                Point3 bodyPoint = new Point3(
                        cell.x() + 0.5 + disp.x(),
                        cell.y() + 0.5,
                        cell.z() + 0.5 + disp.z());
                outBogeys.add(new CrhArchive.BogeySnapshot(
                        modelId,
                        -bodyPoint.z(),
                        metrics.mountType(),
                        bodyPoint,
                        metrics.lateralLimit(),
                        reversed
                ));
            }
        }

        // Pass 2: CRH2A integrated head bogeys & couplers
        for (Map.Entry<Cell, BlockStateData> entry : canonicalBlocks.entrySet()) {
            Cell cell = entry.getKey();
            if (standaloneBogeyCells.contains(cell)) {
                continue;
            }
            BlockStateData state = entry.getValue();
            BlockId blockId = state.blockId();
            boolean isHexie = blockId.isHexie();
            String path = blockId.path();

            // 2a. CRH2A integrated head bogey
            if (isHexie && "crh2a_head".equals(path)) {
                Optional<HeadCellData.Crh2Head> headOpt = state.payloadAs(HeadCellData.Crh2Head.class);
                if (headOpt.isPresent() && headOpt.get().bogeyEnabled()) {
                    BogeyCellData headBogey = headOpt.get().bogey();
                    int h = BogeyTuning.clampHeight(headBogey.floorHeight());
                    if (scannedTunedFloorHeight == null) {
                        scannedTunedFloorHeight = h;
                    } else if (scannedTunedFloorHeight != h) {
                        tunedHeightsConsistent = false;
                    }
                    Face headFacing = HeadLayoutMath.normalizeHorizontal(
                            BlockStateData.parseHorizontalFace(state.properties().get("facing")));
                    Cell mountCell = BlockStateRotator.crh2aHeadBogeyCell(cell, headFacing);
                    if (seenBogeyMountCells.add(mountCell)) {
                        String modelId = resolveBogeyModelId(headBogey, null, BuiltinBogeyModel.DT206);
                        int longTicks = BogeyTuning.clampLongitudinal(headBogey.longitudinal());
                        boolean reversed = headBogey.reversed();
                        BogeyMetrics metrics = resolveBogeyMetrics(modelId, null, BuiltinBogeyModel.DT206, bogeys);
                        boolean xAxis = BogeyTuning.isXAxis(headFacing);
                        Point3 disp = BogeyTuning.longitudinalDisplacement(xAxis, longTicks);
                        Point3 bodyPoint = new Point3(
                                mountCell.x() + 0.5 + disp.x(),
                                mountCell.y() + 0.5,
                                mountCell.z() + 0.5 + disp.z());
                        outBogeys.add(new CrhArchive.BogeySnapshot(
                                modelId,
                                -bodyPoint.z(),
                                metrics.mountType(),
                                bodyPoint,
                                metrics.lateralLimit(),
                                reversed
                        ));
                    }
                }
            }

            // 2b. Couplers: CouplerRegistry -> CouplerCatalog -> built-in defaults -> *coupler* / CouplerCellData fallback
            CrhArchive.CouplerSnapshot couplerSnapshot = resolveCouplerSnapshot(cell, state, couplers);
            if (couplerSnapshot != null) {
                outCouplers.add(couplerSnapshot);
            }
        }

        if (tunedHeightsConsistent && scannedTunedFloorHeight != null) {
            return scannedTunedFloorHeight;
        }
        return fallbackFloorHeight;
    }

    private static CrhArchive.CouplerSnapshot resolveCouplerSnapshot(
            Cell cell, BlockStateData state, CouplerRegistry couplers) {
        BlockId blockId = state.blockId();
        Point3 pivotLocal = new Point3(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);

        if (couplers != null) {
            Optional<CouplerType> regCoupler = couplers.findType(blockId);
            if (regCoupler.isPresent()) {
                CouplerType ct = regCoupler.get();
                CouplingFacing facing = parseCouplingFacing(state.properties().get("facing"), cell.z() <= 0);
                return new CrhArchive.CouplerSnapshot(
                        facing,
                        pivotLocal,
                        ct.axis().x(),
                        ct.axis().z(),
                        ct.kind(),
                        ct.maxExtension(),
                        CouplerCellData.canonicalizeCouplerModel(ct.model())
                );
            }
        }

        Optional<CouplerCatalog.ResolvedDefinition> datapackCoupler = Optional.empty();
        try {
            datapackCoupler = CouplerCatalog.instance().resolve(state);
        } catch (IllegalArgumentException ignored) {
            // Missing facing property on a matched datapack block falls back to built-in defaults.
        }
        if (datapackCoupler.isPresent()) {
            CouplerCatalog.ResolvedDefinition def = datapackCoupler.get();
            return new CrhArchive.CouplerSnapshot(
                    BlockStateRotator.toCouplingFacing(def.direction()),
                    pivotLocal,
                    def.axis().x(),
                    def.axis().z(),
                    CouplingKind.RIGID,
                    def.maxExtension(),
                    CouplerCellData.canonicalizeCouplerModel(def.model())
            );
        }

        String path = blockId.path();
        String defaultModel = blockId.isHexie() ? COUPLER_BLOCK_DEFAULTS.get(path) : null;
        if (defaultModel != null) {
            CouplingFacing facing = parseCouplingFacing(state.properties().get("facing"), cell.z() <= 0);
            return new CrhArchive.CouplerSnapshot(
                    facing,
                    pivotLocal,
                    0.0,
                    0.0,
                    CouplingKind.RIGID,
                    0.0,
                    CouplerCellData.canonicalizeCouplerModel(defaultModel)
            );
        }

        if (path.contains("coupler") || state.payloadAs(CouplerCellData.class).isPresent()) {
            CouplingFacing facing = parseCouplingFacing(state.properties().get("facing"), cell.z() <= 0);
            return new CrhArchive.CouplerSnapshot(
                    facing,
                    pivotLocal,
                    0.0,
                    0.0,
                    CouplingKind.RIGID,
                    0.0,
                    CouplerCellData.CANONICAL_KNUCKLE_MODEL
            );
        }
        return null;
    }

    private static BlockStateData markAssembledIfSupported(BlockStateData state) {
        if (state == null || state.isAir()) {
            return state;
        }
        boolean supported = state.properties().containsKey("assembled")
                || (state.blockId().isHexie() && switch (state.blockId().path()) {
                    case "crh2a_endface", "crh1a_endface", "carriage25g_endface_dc600",
                            "general_janney_coupler", "scharfenberg_coupler", "crh2a_auto_coupler" -> true;
                    default -> false;
                });
        if (!supported || "true".equals(state.properties().get("assembled"))) {
            return state;
        }
        return state.withProperty("assembled", "true");
    }

    private static Map<AssetHash, CrhArchive.EmbeddedAsset> collectEmbeddedAssets(
            Map<Cell, BlockStateData> canonicalBlocks, ContentAssetStore assetStore) throws IOException {
        Map<AssetHash, CrhArchive.EmbeddedAsset> embedded = new LinkedHashMap<>();
        for (BlockStateData state : canonicalBlocks.values()) {
            for (AssetHash hash : state.referencedAssets()) {
                if (embedded.containsKey(hash)) {
                    continue;
                }
                Optional<ContentAssetStore.BlobMeta> meta = assetStore.meta(hash);
                if (meta.isEmpty()) {
                    throw new IOException("Missing metadata for referenced embedded asset: " + hash);
                }
                Optional<byte[]> bytes = assetStore.get(hash);
                if (bytes.isEmpty()) {
                    throw new IOException("Missing bytes for referenced embedded asset: " + hash);
                }
                embedded.put(hash, new CrhArchive.EmbeddedAsset(meta.get().kind(), bytes.get()));
            }
        }
        return embedded;
    }

    private record BogeyMetrics(MountType mountType, double lateralLimit) {}

    private static BogeyMetrics resolveBogeyMetrics(
            String modelId, BogeyType regType, BuiltinBogeyModel blockDefault, BogeyRegistry bogeys) {
        if (bogeys != null && modelId != null && !modelId.isBlank()) {
            BlockId parsed = tryParseBlockId(modelId);
            if (parsed != null) {
                Optional<BogeyType> found = bogeys.find(parsed);
                if (found.isPresent()) {
                    BogeyModel bm = found.get().model();
                    return new BogeyMetrics(bm.type(), bm.lateralLimit());
                }
            }
        }
        if (regType != null) {
            BogeyModel bm = regType.model();
            return new BogeyMetrics(bm.type(), bm.lateralLimit());
        }
        if (modelId != null) {
            for (BuiltinBogeyModel m : BuiltinBogeyModel.values()) {
                if (m.id().toString().equals(modelId) || m.id().path().equals(modelId)) {
                    BuiltinBogeyProfile p = m.profile();
                    return new BogeyMetrics(p.mountType(), p.lateralLimit());
                }
            }
        }
        BuiltinBogeyProfile fallback = blockDefault != null ? blockDefault.profile() : BuiltinBogeyProfile.CW2;
        return new BogeyMetrics(fallback.mountType(), fallback.lateralLimit());
    }

    private static String resolveBogeyModelId(
            BogeyCellData bogeyData, BogeyType regType, BuiltinBogeyModel blockDefault) {
        String rawId = bogeyData != null ? bogeyData.bogeyTypeId() : "";
        if (rawId != null && !rawId.isBlank()) {
            String trimmed = rawId.trim();
            if ((regType == null && blockDefault == null) || !isBogeyStyleFamilyId(trimmed, regType, blockDefault)) {
                return trimmed;
            }
        }
        if (regType != null) {
            return regType.id().toString();
        }
        return blockDefault != null ? blockDefault.id().toString() : BuiltinBogeyModel.CW2.id().toString();
    }

    private static boolean isBogeyStyleFamilyId(
            String candidate, BogeyType regType, BuiltinBogeyModel blockDefault) {
        String lower = candidate.toLowerCase(Locale.ROOT);
        if (regType != null
                && (lower.equals(regType.styleId().toString()) || lower.equals(regType.styleId().path()))) {
            return true;
        }
        if (blockDefault != null
                && (lower.equals(blockDefault.style().toString()) || lower.equals(blockDefault.style().path()))) {
            return true;
        }
        return "hexie:crhbogey".equals(lower)
                || "crhbogey".equals(lower)
                || "hexie:hxstandardbogey".equals(lower)
                || "hxstandardbogey".equals(lower)
                || "hexie:loco".equals(lower)
                || "loco".equals(lower)
                || "hexie:steambogey".equals(lower)
                || "steambogey".equals(lower)
                || "hexie:df11gbogey".equals(lower)
                || "df11gbogey".equals(lower);
    }

    private static BlockId tryParseBlockId(String raw) {
        try {
            return BlockId.parse(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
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
}
