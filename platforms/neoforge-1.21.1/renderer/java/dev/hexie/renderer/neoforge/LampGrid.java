package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ForwardLight.ShadowedLamp;
import java.util.Arrays;
import java.util.List;

import static dev.hexie.renderer.mc.ForwardLight.*;

/** Packs forward-light data and the shader's spatial index, independently of OpenGL. */
final class LampGrid {
    static final int WIDTH = GRID_X * GRID_TEXELS_PER_CELL;
    static final int HEIGHT = GRID_Y * GRID_Z;
    private static final int CAPACITY = GRID_TEXELS_PER_CELL * 4;
    private static final int CELLS = GRID_X * HEIGHT;
    private static final int COLOR_ROW = MAX_POINT_LAMPS * 4;
    private static final short END = (short) 0xFFFF;
    private static final double PADDING = 1.0;

    // Two RGBA32F rows: position / signed radius, then linear RGB / shadow atlas slot.
    final float[] data = new float[COLOR_ROW * 2];
    final short[] indices = new short[CELLS * CAPACITY];
    private final Cell[] cells = new Cell[CELLS];
    private final Cell[] active = new Cell[CELLS];
    private int activeCount;

    // Sphere centers and radii at the last rebuild, independent of the camera-relative data.
    private final Vec[] centers = new Vec[MAX_POINT_LAMPS];
    private final double[] radii = new double[MAX_POINT_LAMPS];
    private final boolean[] crowded = new boolean[MAX_POINT_LAMPS];
    private int size = -1;
    private Vec origin = Vec.ZERO;
    private boolean dataChanged;
    private int firstRow, endRow;

    LampGrid() {
        Arrays.fill(indices, END);
        invalidate();
    }

    Vec origin() { return origin; }
    boolean dataChanged() { return dataChanged; }
    boolean gridChanged() { return endRow > firstRow; }
    int firstRow() { return firstRow; }
    int rowCount() { return Math.max(0, endRow - firstRow); }

    void invalidate() {
        size = -1;
        dataChanged = true;
        firstRow = 0;
        endRow = HEIGHT;
    }

    void uploaded() {
        dataChanged = false;
        firstRow = HEIGHT;
        endRow = 0;
    }

    void prepare(Vec focus, Vec renderOrigin, List<ShadowedLamp> lamps) {
        int count = Math.min(lamps.size(), MAX_POINT_LAMPS);
        double x = corner(focus.x(), GRID_X);
        double y = corner(focus.y(), GRID_Y);
        double z = corner(focus.z(), GRID_Z);
        boolean rebuild = count != size || origin.x() != x || origin.y() != y || origin.z() != z;
        for (int i = 0; i < count; i++) {
            var entry = lamps.get(i);
            var lamp = entry.lamp();
            var src = lamp.source();
            Vec p = lamp.position();
            double radius = Math.max(2, src.radius());
            if (!rebuild && !covers(i, p, radius)) rebuild = true;

            int base = i * 4;
            float r = (float) radius;
            if ((lamp.targetMask() & TARGET_CEILING_DOWN) != 0) r = -r;
            store(base, (float) (p.x() - renderOrigin.x()), (float) (p.y() - renderOrigin.y()),
                    (float) (p.z() - renderOrigin.z()), r);
            float scale = (float) (src.intensity() * 0.68);
            Vec rgb = src.linearRgb();
            store(COLOR_ROW + base, (float) (rgb.x() * scale), (float) (rgb.y() * scale),
                    (float) (rgb.z() * scale), entry.atlasSlot());
        }
        if (!rebuild) return;
        origin = new Vec(x, y, z);
        size = count;
        Arrays.fill(crowded, false);
        for (int i = 0; i < count; i++) {
            var lamp = lamps.get(i).lamp();
            centers[i] = lamp.position();
            radii[i] = Math.max(2, lamp.source().radius());
            index(i, centers[i], radii[i]);
        }
        finishCells();
    }

    private static double corner(double focus, int cells) {
        return (Math.floor(focus / GRID_CELL_SIZE) - cells * 0.5) * GRID_CELL_SIZE;
    }

    private void store(int i, float x, float y, float z, float w) {
        if (data[i] == x && data[i + 1] == y && data[i + 2] == z && data[i + 3] == w) return;
        dataChanged = true;
        data[i] = x;
        data[i + 1] = y;
        data[i + 2] = z;
        data[i + 3] = w;
    }

    private boolean covers(int i, Vec p, double radius) {
        if (radius != radii[i]) return false;
        Vec center = centers[i];
        if (crowded[i]) return center.equals(p);
        // The padded sphere covers a full block of travel in any direction, even across a block edge.
        double dx = p.x() - center.x(), dy = p.y() - center.y(), dz = p.z() - center.z();
        return dx * dx + dy * dy + dz * dz <= PADDING * PADDING;
    }

    private void index(int i, Vec p, double radius) {
        double x = p.x() - origin.x(), y = p.y() - origin.y(), z = p.z() - origin.z();
        double reach = radius + PADDING;
        double limit = reach * reach;
        int x0 = Math.max(0, cell(x - reach)), x1 = Math.min(GRID_X - 1, cell(x + reach));
        int y0 = Math.max(0, cell(y - reach)), y1 = Math.min(GRID_Y - 1, cell(y + reach));
        int z0 = Math.max(0, cell(z - reach)), z1 = Math.min(GRID_Z - 1, cell(z + reach));
        for (int cy = y0; cy <= y1; cy++) {
            double dy2 = distanceSquared(y, cy);
            if (dy2 >= limit) continue;
            for (int cz = z0; cz <= z1; cz++) {
                double yz = dy2 + distanceSquared(z, cz);
                if (yz >= limit) continue;
                int row = (cy * GRID_Z + cz) * GRID_X;
                for (int cx = x0; cx <= x1; cx++) {
                    double d2 = yz + distanceSquared(x, cx);
                    // Score physical influence, so a padding-only entry never displaces a real light.
                    if (d2 < limit) offer(row + cx, i, (float) (d2 / (radius * radius)));
                }
            }
        }
    }

    private static int cell(double x) {
        return (int) Math.floor(x / GRID_CELL_SIZE);
    }

    private static double distanceSquared(double p, int cell) {
        double lo = cell * GRID_CELL_SIZE;
        double d = GeometryBounds.intervalDistance(p, lo, lo + GRID_CELL_SIZE);
        return d * d;
    }

    // Reuse storage up to the peak number of occupied cells, instead of reserving 24
    // candidates and 24 scores for every cell in the whole camera volume.
    private void offer(int id, int lamp, float score) {
        Cell cell = cells[id];
        if (cell == null) {
            cell = active[activeCount];
            if (cell == null) active[activeCount] = cell = new Cell();
            activeCount++;
            cell.id = id;
            cells[id] = cell;
        }
        cell.offer((short) lamp, score, crowded);
    }

    private static final class Cell {
        final short[] lamps = new short[CAPACITY];
        final float[] scores = new float[CAPACITY];
        int id, count;
        int worst = -1;

        void offer(short lamp, float score, boolean[] crowded) {
            if (count < CAPACITY) {
                lamps[count] = lamp;
                scores[count++] = score;
                return;
            }
            // Re-rank every participant in an overflow on even a small movement.
            crowded[lamp] = true;
            if (worst < 0) {
                for (short candidate : lamps) crowded[candidate] = true;
                worst = farthest();
            }
            if (score < scores[worst]) {
                lamps[worst] = lamp;
                scores[worst] = score;
                worst = farthest();
            }
        }

        private int farthest() {
            int slot = 0;
            for (int i = 1; i < CAPACITY; i++) if (scores[i] > scores[slot]) slot = i;
            return slot;
        }

        boolean publish(short[] indices) {
            int base = id * CAPACITY;
            int length = count;
            if (count < CAPACITY) lamps[length++] = END;
            if (Arrays.equals(indices, base, base + length, lamps, 0, length)) return false;
            System.arraycopy(lamps, 0, indices, base, length);
            return true;
        }
    }

    private void finishCells() {
        for (int i = activeCount - 1; i >= 0; i--) {
            Cell cell = active[i];
            if (cell.publish(indices)) {
                int row = cell.id / GRID_X;
                firstRow = Math.min(firstRow, row);
                endRow = Math.max(endRow, row + 1);
            }
            if (cell.count == 0) {
                // Its final END marker cleared the old GPU entry. Return the cell to the pool.
                cells[cell.id] = null;
                active[i] = active[--activeCount];
                active[activeCount] = cell;
            }
            cell.count = 0;
            cell.worst = -1;
        }
    }
}
