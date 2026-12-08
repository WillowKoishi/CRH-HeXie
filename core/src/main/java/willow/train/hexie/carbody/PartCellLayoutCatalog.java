package willow.train.hexie.carbody;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.util.MiniJson;

/**
 * Pure-Java {@link MiniJson} loader &amp; cache for {@code /data/hexie/crh2a_parts/<model>.json}
 * 16-cell modular part layouts and exact per-cell clipped bounding boxes, migrated verbatim from
 * original {@code H:\hexie} {@code CRH2PartShapes} &amp; {@code CRH2PartBlock}.
 *
 * <p>Shared by CRH2A, CRH1A, and Carriage25G modular panels, floors, carports, and skirts
 * ({@code part=0..15}) across both thin compat wrappers ({@code Crh2PartCellLayout}) and
 * pure-Java carriage collision baking ({@code CarriageCollisionBaker}).
 */
public final class PartCellLayoutCatalog {
    public static final int MAX_PARTS = 16;
    private static final String SINGLE_FALLBACK_KEY = "__single__";
    private static final Cell ORIGIN_CELL = new Cell(0, 0, 0);
    private static final AABB UNIT_BOX = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
    private static final double CELL_EPS = 1e-7;

    private static final Face[] HORIZONTALS = {Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST};

    private static final Map<String, PartLayout> CACHE = new ConcurrentHashMap<>();

    private PartCellLayoutCatalog() {}

    /**
     * Loads and caches the modular part layout for {@code modelName} from
     * {@code /data/hexie/crh2a_parts/<modelName>.json}. Falls back cleanly to a single-cell
     * unit-cube layout when {@code modelName} is null/blank or the resource is absent.
     */
    public static PartLayout load(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return CACHE.computeIfAbsent(SINGLE_FALLBACK_KEY, PartCellLayoutCatalog::singleFallback);
        }
        return CACHE.computeIfAbsent(modelName, PartCellLayoutCatalog::loadFromClasspath);
    }

    /** Parses a {@code crh2a_parts/<model>.json} document directly from an {@link InputStream}. */
    public static PartLayout load(String modelName, InputStream stream) throws IOException {
        Objects.requireNonNull(stream, "stream");
        String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        return parseJson(modelName == null || modelName.isBlank() ? SINGLE_FALLBACK_KEY : modelName, json);
    }

    /** Parses a {@code crh2a_parts/<model>.json} JSON document using {@link MiniJson}. */
    public static PartLayout parseJson(String modelName, String json) throws IOException {
        Objects.requireNonNull(json, "json");
        String resolvedName = modelName == null || modelName.isBlank() ? SINGLE_FALLBACK_KEY : modelName;
        MiniJson.Obj data = MiniJson.parseObject(json);

        Cell mount = ORIGIN_CELL;
        MiniJson.Arr mountArr = data.getArr("mount");
        if (mountArr != null && mountArr.size() >= 3) {
            mount = new Cell(mountArr.get(0).asInt(), mountArr.get(1).asInt(), mountArr.get(2).asInt());
        }

        boolean side = data.getBoolean("side", false);
        boolean remote = data.getBoolean("remote", false);
        boolean checkSide = data.getBoolean("check_side", false);

        AABB fullBounds = UNIT_BOX;
        MiniJson.Arr boundsArr = data.getArr("bounds");
        if (boundsArr != null && boundsArr.size() >= 6) {
            fullBounds = readBox(boundsArr);
        }

        List<AABB> rawBoxes = new ArrayList<>();
        MiniJson.Arr boxesArr = data.getArr("boxes");
        if (boxesArr != null) {
            for (int i = 0; i < boxesArr.size(); i++) {
                MiniJson.Value item = boxesArr.get(i);
                if (item.isArr() && item.asArr().size() >= 6) {
                    rawBoxes.add(readBox(item.asArr()));
                }
            }
        }

        List<Cell> cells = new ArrayList<>();
        cells.add(ORIGIN_CELL);
        if (side && !remote && !rawBoxes.isEmpty()) {
            AABB slab = rawBoxes.get(0);
            int minX = (int) Math.floor(slab.minX() + CELL_EPS);
            int maxX = (int) Math.ceil(slab.maxX() - CELL_EPS);
            int maxY = (int) Math.ceil(slab.maxY() - CELL_EPS);
            for (int x = minX; x < maxX; x++) {
                for (int y = 0; y < maxY; y++) {
                    if (x != 0 || y != 0) {
                        cells.add(new Cell(x, y, 0));
                    }
                }
            }
        }
        if (cells.size() > MAX_PARTS) {
            throw new IllegalStateException("Too many side cells (" + cells.size() + "): " + resolvedName);
        }
        if (rawBoxes.isEmpty()) {
            rawBoxes.add(fullBounds);
        }

        return new PartLayout(resolvedName, mount, side, remote, checkSide, cells, fullBounds, rawBoxes);
    }

    /** Clears the layout cache (useful for deterministic reload / tests). */
    public static void clearCache() {
        CACHE.clear();
    }

    /** Rotates a local north-facing cell offset clockwise for the given horizontal facing (verbatim {@code CRH2PartShapes.rotate}). */
    public static Cell rotateCell(Cell p, Face facing) {
        Objects.requireNonNull(p, "p");
        if (facing == null) return p;
        return switch (facing) {
            case EAST -> new Cell(-p.z(), p.y(), p.x());
            case SOUTH -> new Cell(-p.x(), p.y(), -p.z());
            case WEST -> new Cell(p.z(), p.y(), -p.x());
            default -> p;
        };
    }

    /** Rotates a local north-facing AABB clockwise around {@code (0.5, y, 0.5)} (verbatim {@code CRH2PartShapes.rotate}). */
    public static AABB rotateBox(AABB b, Face facing) {
        Objects.requireNonNull(b, "b");
        if (facing == null) return b;
        return switch (facing) {
            case EAST -> new AABB(1.0 - b.maxZ(), b.minY(), b.minX(), 1.0 - b.minZ(), b.maxY(), b.maxX());
            case SOUTH -> new AABB(1.0 - b.maxX(), b.minY(), 1.0 - b.maxZ(), 1.0 - b.minX(), b.maxY(), 1.0 - b.minZ());
            case WEST -> new AABB(b.minZ(), b.minY(), 1.0 - b.maxX(), b.maxZ(), b.maxY(), 1.0 - b.minX());
            default -> b;
        };
    }

    /** Reflects a local north-facing AABB across {@code x = 0.5} for right-hinged panels (verbatim {@code CRH2PartShapes.reflect}). */
    public static AABB reflectX(AABB b) {
        Objects.requireNonNull(b, "b");
        return new AABB(1.0 - b.maxX(), b.minY(), b.minZ(), 1.0 - b.minX(), b.maxY(), b.maxZ());
    }

    private static PartLayout loadFromClasspath(String modelName) {
        String resourcePath = "/data/hexie/crh2a_parts/" + modelName + ".json";
        InputStream stream = openResource(resourcePath);
        if (stream == null) {
            return singleFallback(modelName);
        }
        try (InputStream in = stream) {
            return load(modelName, in);
        } catch (IOException ex) {
            return singleFallback(modelName);
        }
    }

    private static InputStream openResource(String resourcePath) {
        InputStream stream = PartCellLayoutCatalog.class.getResourceAsStream(resourcePath);
        if (stream != null) return stream;
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) return null;
        String relative = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
        return cl.getResourceAsStream(relative);
    }

    private static PartLayout singleFallback(String modelName) {
        return new PartLayout(
                modelName,
                ORIGIN_CELL,
                false,
                false,
                false,
                List.of(ORIGIN_CELL),
                UNIT_BOX,
                List.of(UNIT_BOX));
    }

    private static AABB readBox(MiniJson.Arr b) {
        double x0 = b.get(0).asDouble();
        double y0 = b.get(1).asDouble();
        double z0 = b.get(2).asDouble();
        double x1 = b.get(3).asDouble();
        double y1 = b.get(4).asDouble();
        double z1 = b.get(5).asDouble();
        return new AABB(
                Math.min(x0, x1), Math.min(y0, y1), Math.min(z0, z1),
                Math.max(x0, x1), Math.max(y0, y1), Math.max(z0, z1));
    }

    private static int horizontalIndex(Face facing) {
        if (facing == null) return 0;
        return switch (facing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
    }

    /**
     * Immutable precomputed modular part layout for all 4 horizontal facings, left/right hinge
     * reflections, and up to 16 clipped cell pieces ({@code part=0..15}).
     */
    public static final class PartLayout {
        private final String modelName;
        private final Cell mount;
        private final boolean side;
        private final boolean remote;
        private final boolean checkSide;
        private final List<Cell> northCells;
        private final AABB northBounds;
        private final List<AABB> northBoxes;

        private final AABB[] bounds = new AABB[4];
        private final AABB[] rightBounds = new AABB[4];
        private final List<AABB>[] shapes;
        private final List<AABB>[] rightShapes;
        private final List<AABB>[][] pieces;
        private final List<AABB>[][] rightPieces;

        public PartLayout(
                String modelName,
                Cell mount,
                boolean side,
                boolean remote,
                boolean checkSide,
                List<Cell> northCells,
                AABB northBounds) {
            this(modelName, mount, side, remote, checkSide, northCells, northBounds, List.of(northBounds));
        }

        @SuppressWarnings("unchecked")
        public PartLayout(
                String modelName,
                Cell mount,
                boolean side,
                boolean remote,
                boolean checkSide,
                List<Cell> northCells,
                AABB northBounds,
                List<AABB> northBoxes) {
            this.modelName = Objects.requireNonNull(modelName, "modelName");
            this.mount = Objects.requireNonNull(mount, "mount");
            this.side = side;
            this.remote = remote;
            this.checkSide = checkSide;
            this.northCells = List.copyOf(Objects.requireNonNull(northCells, "northCells"));
            this.northBounds = Objects.requireNonNull(northBounds, "northBounds");
            List<AABB> boxesCopy = List.copyOf(Objects.requireNonNull(northBoxes, "northBoxes"));
            this.northBoxes = boxesCopy.isEmpty() ? List.of(northBounds) : boxesCopy;
            if (this.northCells.size() > MAX_PARTS) {
                throw new IllegalArgumentException("Too many cells (" + this.northCells.size() + ") for " + modelName);
            }

            this.shapes = (List<AABB>[]) new List<?>[4];
            this.rightShapes = (List<AABB>[]) new List<?>[4];
            this.pieces = (List<AABB>[][]) new List<?>[4][MAX_PARTS];
            this.rightPieces = (List<AABB>[][]) new List<?>[4][MAX_PARTS];

            for (int d = 0; d < 4; d++) {
                Face facing = HORIZONTALS[d];
                this.bounds[d] = rotateBox(this.northBounds, facing);

                List<AABB> rotatedBoxes = new ArrayList<>(this.northBoxes.size());
                for (AABB b : this.northBoxes) {
                    rotatedBoxes.add(rotateBox(b, facing));
                }
                this.shapes[d] = List.copyOf(rotatedBoxes);

                for (int i = 0; i < MAX_PARTS; i++) {
                    this.pieces[d][i] = List.of();
                }
                for (int i = 0; i < this.northCells.size(); i++) {
                    Cell cell = this.northCells.get(i);
                    if (!this.side || this.remote) {
                        this.pieces[d][i] = this.shapes[d];
                        continue;
                    }
                    // Split only along the side plane; cell.y == 0 extends down to -16 so skirts keep under-floor geometry.
                    AABB clip = new AABB(
                            cell.x(),
                            cell.y() == 0 ? -16.0 : cell.y(),
                            -16.0,
                            cell.x() + 1.0,
                            cell.y() + 1.0,
                            16.0);
                    AABB rotatedClip = rotateBox(clip, facing);
                    Cell offset = rotateCell(cell, facing);
                    this.pieces[d][i] = clipAndTranslate(this.shapes[d], rotatedClip, offset);
                }
            }

            // Right-hinge variants: reflect NORTH boxes across x = 0.5, then rotate to each facing.
            for (int d = 0; d < 4; d++) {
                Face facing = HORIZONTALS[d];
                this.rightBounds[d] = rotateBox(reflectX(this.bounds[0]), facing);
                this.rightShapes[d] = reflectedRotation(this.shapes[0], facing);
                for (int i = 0; i < MAX_PARTS; i++) {
                    this.rightPieces[d][i] = reflectedRotation(this.pieces[0][i], facing);
                }
            }
        }

        public String modelName() { return modelName; }
        public Cell mount() { return mount; }
        public boolean side() { return side; }
        public boolean remote() { return remote; }
        public boolean checkSide() { return checkSide; }
        public List<Cell> northCells() { return northCells; }
        public AABB northBounds() { return northBounds; }
        public List<AABB> northBoxes() { return northBoxes; }
        public int partCount() { return northCells.size(); }

        /** Computes the rotated cell offset from root for {@code part} (0..{@code partCount()-1}). */
        public Cell offset(int part, Face facing, boolean right) {
            Cell p = northCells.get(part);
            if (right) {
                p = new Cell(-p.x(), p.y(), p.z());
            }
            return rotateCell(p, facing);
        }

        /** Returns the rotated overall render/placement bounds for {@code facing} and {@code right} hinge. */
        public AABB bounds(Face facing, boolean right) {
            int d = horizontalIndex(facing);
            return right ? rightBounds[d] : bounds[d];
        }

        /** Returns the unclipped rotated shape boxes for {@code facing} and {@code right} hinge. */
        public List<AABB> shapeBoxes(Face facing, boolean right) {
            int d = horizontalIndex(facing);
            return right ? rightShapes[d] : shapes[d];
        }

        /** Returns the exact per-cell clipped boxes in cell-local coordinates for {@code part} (0..15). */
        public List<AABB> pieceBoxes(int part, Face facing, boolean right) {
            if (part < 0 || part >= MAX_PARTS) return List.of();
            int d = horizontalIndex(facing);
            return right ? rightPieces[d][part] : pieces[d][part];
        }

        private static List<AABB> clipAndTranslate(List<AABB> boxes, AABB clip, Cell offset) {
            List<AABB> out = new ArrayList<>(boxes.size());
            for (AABB b : boxes) {
                double ix0 = Math.max(b.minX(), clip.minX());
                double iy0 = Math.max(b.minY(), clip.minY());
                double iz0 = Math.max(b.minZ(), clip.minZ());
                double ix1 = Math.min(b.maxX(), clip.maxX());
                double iy1 = Math.min(b.maxY(), clip.maxY());
                double iz1 = Math.min(b.maxZ(), clip.maxZ());
                if (ix1 - ix0 > CELL_EPS && iy1 - iy0 > CELL_EPS && iz1 - iz0 > CELL_EPS) {
                    out.add(new AABB(
                            ix0 - offset.x(), iy0 - offset.y(), iz0 - offset.z(),
                            ix1 - offset.x(), iy1 - offset.y(), iz1 - offset.z()));
                }
            }
            return List.copyOf(out);
        }

        private static List<AABB> reflectedRotation(List<AABB> northBoxes, Face facing) {
            if (northBoxes.isEmpty()) return List.of();
            List<AABB> out = new ArrayList<>(northBoxes.size());
            for (AABB b : northBoxes) {
                out.add(rotateBox(reflectX(b), facing));
            }
            return List.copyOf(out);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PartLayout that)) return false;
            return side == that.side
                    && remote == that.remote
                    && checkSide == that.checkSide
                    && modelName.equals(that.modelName)
                    && mount.equals(that.mount)
                    && northCells.equals(that.northCells)
                    && northBounds.equals(that.northBounds)
                    && northBoxes.equals(that.northBoxes);
        }

        @Override
        public int hashCode() {
            return Objects.hash(modelName, mount, side, remote, checkSide, northCells, northBounds, northBoxes);
        }

        @Override
        public String toString() {
            return "PartLayout[modelName=" + modelName
                    + ", mount=" + mount
                    + ", side=" + side
                    + ", remote=" + remote
                    + ", checkSide=" + checkSide
                    + ", partCount=" + northCells.size() + "]";
        }
    }
}
