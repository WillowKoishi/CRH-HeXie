package willow.train.hexie.flow;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.bench.RunningGearScanner;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.coupler.CouplerRegistry;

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
            canonicalBlocks.put(dst, RunningGearScanner.withAssembled(entry.getValue(), true));
        }

        var gear = RunningGearScanner.fromTemplate(canonicalBlocks, Map.of(), bogeys, couplers);
        int effectiveFloorHeight = gear.floorHeightOr(CrhArchive.clampFloorHeight(defaultFloorHeight));
        Set<AssetHash> refs = new LinkedHashSet<>();
        for (BlockStateData state : canonicalBlocks.values()) refs.addAll(state.referencedAssets());
        Map<AssetHash, CrhArchive.EmbeddedAsset> embeddedAssets = CrhArchiveCodec.collectEmbeddedAssets(refs, assetStore);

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
                gear.bogeys(),
                gear.couplers(),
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
}
