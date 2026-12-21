package willow.train.hexie.base.spatial;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/** The block faces covered by a window or rotated decal. Shared by placement, capture and picking. */
public final class StickerFootprint implements Iterable<Cell> {
    public static final float MAX_SIZE = 16f;
    public static final float MAX_OFFSET = 16f;
    private static final double EPSILON = 1e-10;
    private static final Vec X = new Vec(1, 0, 0);
    private static final Vec Y = new Vec(0, 1, 0);
    private static final Vec Z = new Vec(0, 0, 1);
    private static final Vec NEG_X = new Vec(-1, 0, 0);
    private static final Vec NEG_Z = new Vec(0, 0, -1);

    private final Cell anchor;
    private final Face face;
    private final Vec u, v;
    private final double offsetU, offsetV, cos, sin, limitX, limitY;
    private final int minU, maxU, minV, maxV;

    public StickerFootprint(Cell anchor, Face face, float width, float height,
                            float offsetU, float offsetV, float rotationDegrees) {
        this.anchor = Objects.requireNonNull(anchor);
        this.face = Objects.requireNonNull(face);
        if (!(width > 0 && width <= MAX_SIZE && height > 0 && height <= MAX_SIZE
                && Math.abs(offsetU) <= MAX_OFFSET && Math.abs(offsetV) <= MAX_OFFSET && Float.isFinite(rotationDegrees))) {
            throw new IllegalArgumentException("Invalid sticker dimensions or placement");
        }
        u = axisU(face);
        v = axisV(face);
        this.offsetU = offsetU;
        this.offsetV = offsetV;
        double radians = Math.toRadians(rotationDegrees);
        cos = Math.cos(radians);
        sin = Math.sin(radians);
        double c = Math.abs(cos), s = Math.abs(sin);
        double halfU = (width * c + height * s) * 0.5;
        double halfV = (width * s + height * c) * 0.5;
        // First two separating axes are the grid axes. Sharing an edge has no area.
        minU = (int) Math.floor(offsetU - halfU + 0.5 + EPSILON);
        maxU = (int) Math.ceil(offsetU + halfU - 0.5 - EPSILON);
        minV = (int) Math.floor(offsetV - halfV + 0.5 + EPSILON);
        maxV = (int) Math.ceil(offsetV + halfV - 0.5 - EPSILON);
        // For the two sticker axes, project half of a square block face onto each axis.
        double blockRadius = (c + s) * 0.5;
        limitX = width * 0.5 + blockRadius - EPSILON;
        limitY = height * 0.5 + blockRadius - EPSILON;
    }

    public static Vec axisU(Face face) {
        return switch (face) {
            case NORTH -> NEG_X;
            case SOUTH, UP, DOWN -> X;
            case EAST -> NEG_Z;
            case WEST -> Z;
        };
    }

    public static Vec axisV(Face face) {
        return switch (face) {
            case UP -> NEG_Z;
            case DOWN -> Z;
            default -> Y;
        };
    }

    public boolean contains(Cell cell) {
        double x = (double) cell.x() - anchor.x();
        double y = (double) cell.y() - anchor.y();
        double z = (double) cell.z() - anchor.z();
        if (x * face.dx() + y * face.dy() + z * face.dz() != 0) return false;
        double du = x * u.x() + y * u.y() + z * u.z();
        double dv = x * v.x() + y * v.y() + z * v.z();
        return du >= minU && du <= maxU && dv >= minV && dv <= maxV && overlaps(du, dv);
    }

    private boolean overlaps(double du, double dv) {
        double x = du - offsetU, y = dv - offsetV;
        return Math.abs(cos * x + sin * y) < limitX && Math.abs(cos * y - sin * x) < limitY;
    }

    /** Prefer the first solid host in planar order. An air cell can still host an attachment. */
    public Cell findHost(Set<?> captured, Predicate<Cell> solid) {
        Cell fallback = null;
        for (Cell cell : this) {
            if (!captured.contains(cell)) continue;
            if (solid.test(cell)) return cell;
            if (fallback == null) fallback = cell;
        }
        return fallback;
    }

    public Set<Cell> cells() {
        Set<Cell> result = new LinkedHashSet<>();
        for (Cell cell : this) result.add(cell);
        return result;
    }

    @Override
    public Iterator<Cell> iterator() {
        return new Iterator<>() {
            int du = minU, dv = minV;
            Cell next = advance();

            private Cell advance() {
                while (du <= maxU) {
                    int a = du, b = dv++;
                    if (dv > maxV) {
                        dv = minV;
                        du++;
                    }
                    if (!overlaps(a, b)) continue;
                    return new Cell(anchor.x() + (int) (a * u.x() + b * v.x()),
                            anchor.y() + (int) (a * u.y() + b * v.y()),
                            anchor.z() + (int) (a * u.z() + b * v.z()));
                }
                return null;
            }

            @Override public boolean hasNext() { return next != null; }

            @Override public Cell next() {
                if (next == null) throw new NoSuchElementException();
                Cell result = next;
                next = advance();
                return result;
            }
        };
    }
}
