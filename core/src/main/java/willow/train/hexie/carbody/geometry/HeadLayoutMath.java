package willow.train.hexie.carbody.geometry;

import java.util.Objects;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java multi-block head layout offsets, P1-22 horizontal mirror mappings, and
 * block-local rotation math ported verbatim from original {@code H:\hexie}:
 * <ul>
 *   <li>6-part heads (CRH1A &amp; SS7D): {@code HEAD6_PARTS = 6}, {@code HEAD6_ROOT_PART = 4},
 *       {@code x = part % 3 - 1}, {@code z = part / 3 - 1}.</li>
 *   <li>45-part head (CRH2A): {@code HEAD45_PARTS = 45}, {@code HEAD45_ROOT_PART = 42},
 *       {@code CRH2A_BOGEY_PART = 17}, {@code x = part % 5 - 2}, {@code z = part / 5 - 8}.</li>
 * </ul>
 */
public final class HeadLayoutMath {
    public static final int HEAD6_PARTS = 6;
    public static final int HEAD6_ROOT_PART = 4;
    public static final int CRH1A_LEGACY_BOGEY_PART = 1;

    public static final int HEAD45_PARTS = 45;
    public static final int HEAD45_ROOT_PART = 42;
    public static final int CRH2A_BOGEY_PART = 17;

    private HeadLayoutMath() {}

    /** Normalizes any {@link Face} (including {@code null}, {@code UP}, {@code DOWN}) to a horizontal facing, defaulting to {@link Face#NORTH}. */
    public static Face normalizeHorizontal(Face facing) {
        if (facing == null || facing == Face.UP || facing == Face.DOWN) {
            return Face.NORTH;
        }
        return facing;
    }

    /** Returns the inverse horizontal facing rotation relative to {@link Face#NORTH} ({@code EAST <-> WEST}, {@code SOUTH <-> SOUTH}, {@code NORTH <-> NORTH}). */
    public static Face inverseHorizontal(Face facing) {
        return switch (normalizeHorizontal(facing)) {
            case EAST -> Face.WEST;
            case WEST -> Face.EAST;
            case SOUTH -> Face.SOUTH;
            default -> Face.NORTH;
        };
    }

    public static boolean isValidPart6(int part) {
        return part >= 0 && part < HEAD6_PARTS;
    }

    public static boolean isValidPart45(int part) {
        return part >= 0 && part < HEAD45_PARTS;
    }

    /**
     * Cell offset from the head root for a 6-part head (CRH1A / SS7D), verbatim from
     * {@code CRH1HeadBlock.offset} and {@code SS7DHeadBlock.offset}.
     */
    public static Cell offset6(int part, Face facing) {
        if (part < 0 || part >= HEAD6_PARTS) {
            throw new IllegalArgumentException("Head6 part index outside [0, 5]: " + part);
        }
        int x = part % 3 - 1;
        int z = part / 3 - 1;
        return rotateOffset(new Cell(x, 0, z), facing);
    }

    /**
     * Cell offset from the head root for the 45-part CRH2A head, verbatim from {@code HeadGeometry.offset}.
     */
    public static Cell offset45(int part, Face facing) {
        if (part < 0 || part >= HEAD45_PARTS) {
            throw new IllegalArgumentException("Head45 part index outside [0, 44]: " + part);
        }
        int x = part % 5 - 2;
        int z = part / 5 - 8;
        return rotateOffset(new Cell(x, 0, z), facing);
    }

    /**
     * P1-22: Horizontal mirror of a 6-part head floor index ({@code 0<->2, 1->1, 3<->5, 4->4}),
     * verbatim from {@code CRH1HeadFloorBlock.mirror} and {@code SS7DHeadFloorBlock.mirror}.
     */
    public static int mirrorPart6(int part) {
        if (part < 0 || part >= HEAD6_PARTS) {
            throw new IllegalArgumentException("Head6 part index outside [0, 5]: " + part);
        }
        return (part / 3) * 3 + 2 - (part % 3);
    }

    /**
     * P1-22: Conditional horizontal mirror of a 6-part head floor index.
     * When {@code mirrorX} is {@code false} (e.g. {@code Mirror.NONE}), returns {@code part} unchanged.
     */
    public static int mirrorPart6(int part, boolean mirrorX) {
        if (part < 0 || part >= HEAD6_PARTS) {
            throw new IllegalArgumentException("Head6 part index outside [0, 5]: " + part);
        }
        return mirrorX ? (part / 3) * 3 + 2 - (part % 3) : part;
    }

    /**
     * P1-22: Horizontal mirror of a 45-part CRH2A head floor index ({@code col c <-> 4 - c}),
     * verbatim from {@code HeadFloorBlock.mirror}.
     */
    public static int mirrorPart45(int part) {
        if (part < 0 || part >= HEAD45_PARTS) {
            throw new IllegalArgumentException("Head45 part index outside [0, 44]: " + part);
        }
        return (part / 5) * 5 + 4 - (part % 5);
    }

    /**
     * P1-22: Conditional horizontal mirror of a 45-part CRH2A head floor index.
     * When {@code mirrorX} is {@code false} (e.g. {@code Mirror.NONE}), returns {@code part} unchanged.
     */
    public static int mirrorPart45(int part, boolean mirrorX) {
        if (part < 0 || part >= HEAD45_PARTS) {
            throw new IllegalArgumentException("Head45 part index outside [0, 44]: " + part);
        }
        return mirrorX ? (part / 5) * 5 + 4 - (part % 5) : part;
    }

    /** Rotates a north-relative integer cell offset clockwise to the given horizontal {@code facing}. */
    public static Cell rotateOffset(Cell local, Face facing) {
        Objects.requireNonNull(local, "local");
        int x = local.x();
        int y = local.y();
        int z = local.z();
        return switch (normalizeHorizontal(facing)) {
            case EAST -> new Cell(-z, y, x);
            case SOUTH -> new Cell(-x, y, -z);
            case WEST -> new Cell(z, y, -x);
            default -> local;
        };
    }

    /** Rotates a north-facing block-local AABB about {@code (0.5, y, 0.5)}, preserving normalized min &lt;= max. */
    public static AABB rotateBox(AABB northBox, Face facing) {
        Objects.requireNonNull(northBox, "northBox");
        return BlockRotation.rotate(northBox, normalizeHorizontal(facing));
    }

    /** Rotates a north-facing block-local point about {@code (0.5, y, 0.5)} to {@code facing}. */
    public static Vec rotatePoint(Vec northPt, Face facing) {
        Objects.requireNonNull(northPt, "northPt");
        return BlockRotation.rotate(northPt, normalizeHorizontal(facing));
    }

    /** {@link Point3} overload of {@link #rotatePoint(Vec, Face)}. */
    public static Point3 rotatePoint(Point3 northPt, Face facing) {
        Objects.requireNonNull(northPt, "northPt");
        Vec rotated = rotatePoint(toVec(northPt), facing);
        return toPoint3(rotated);
    }

    /** Transforms a block-local point in {@code facing} coordinates back into canonical {@link Face#NORTH} local space. */
    public static Vec toNorthLocal(Vec localPt, Face facing) {
        Objects.requireNonNull(localPt, "localPt");
        return BlockRotation.rotate(localPt, inverseHorizontal(facing));
    }

    /** {@link Point3} overload of {@link #toNorthLocal(Vec, Face)}. */
    public static Point3 toNorthLocal(Point3 localPt, Face facing) {
        Objects.requireNonNull(localPt, "localPt");
        return toPoint3(toNorthLocal(toVec(localPt), facing));
    }

    /** Rotates a north-facing direction/normal vector (without block-center translation) to {@code facing}. */
    public static Vec rotateVector(Vec northVec, Face facing) {
        Objects.requireNonNull(northVec, "northVec");
        return switch (normalizeHorizontal(facing)) {
            case EAST -> new Vec(-northVec.z(), northVec.y(), northVec.x());
            case SOUTH -> new Vec(-northVec.x(), northVec.y(), -northVec.z());
            case WEST -> new Vec(northVec.z(), northVec.y(), -northVec.x());
            default -> northVec;
        };
    }

    /** {@link Point3} overload of {@link #rotateVector(Vec, Face)}. */
    public static Point3 rotateVector(Point3 northVec, Face facing) {
        Objects.requireNonNull(northVec, "northVec");
        return toPoint3(rotateVector(toVec(northVec), facing));
    }

    /** Rotates a cardinal {@link Face} from {@link Face#NORTH} orientation to {@code facing} ({@code UP}/{@code DOWN} unchanged). */
    public static Face rotateFace(Face face, Face facing) {
        Objects.requireNonNull(face, "face");
        if (face == Face.UP || face == Face.DOWN) {
            return face;
        }
        return switch (normalizeHorizontal(facing)) {
            case EAST -> rotateHorizontalCw(face);
            case SOUTH -> face.opposite();
            case WEST -> rotateHorizontalCcw(face);
            default -> face;
        };
    }

    /** Maps a 3D vector to its nearest cardinal {@link Face}, matching vanilla {@code Direction.getNearest}. */
    public static Face nearestFace(Vec normal) {
        Objects.requireNonNull(normal, "normal");
        Face best = Face.NORTH;
        double bestDot = 0.0;
        for (Face candidate : Face.values()) {
            double dot = normal.x() * candidate.dx()
                    + normal.y() * candidate.dy()
                    + normal.z() * candidate.dz();
            if (dot > bestDot) {
                bestDot = dot;
                best = candidate;
            }
        }
        return best;
    }

    public static Vec toVec(Point3 point) {
        Objects.requireNonNull(point, "point");
        return new Vec(point.x(), point.y(), point.z());
    }

    public static Point3 toPoint3(Vec vec) {
        Objects.requireNonNull(vec, "vec");
        return new Point3(vec.x(), vec.y(), vec.z());
    }

    private static Face rotateHorizontalCw(Face face) {
        return switch (face) {
            case NORTH -> Face.EAST;
            case EAST -> Face.SOUTH;
            case SOUTH -> Face.WEST;
            case WEST -> Face.NORTH;
            default -> face;
        };
    }

    private static Face rotateHorizontalCcw(Face face) {
        return switch (face) {
            case NORTH -> Face.WEST;
            case WEST -> Face.SOUTH;
            case SOUTH -> Face.EAST;
            case EAST -> Face.NORTH;
            default -> face;
        };
    }
}
