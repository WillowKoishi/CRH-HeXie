package dev.hexie.renderer.neoforge;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Dense terrain prefix of a shadow VBO. Selection is nearest first, but storage order
 * stays stable across camera moves. Only depth is written by these passes.
 * Each nonempty source array belongs to one section and is immutable after publication.
 */
final class ShadowBatch {
    record GeometryRange(int first, int count, float minX, float minY, float minZ,
                         float maxX, float maxY, float maxZ) {
        double[] bounds() { return new double[]{minX, minY, minZ, maxX, maxY, maxZ}; }
    }

    // Both a box instance and a shadow vertex occupy six floats.
    static final int STRIDE = 6;
    private record Origin(int x, int y, int z) {}

    private static final class Part {
        float[] source;
        int selected;
        GeometryRange range;
    }

    private final LinkedHashMap<Origin, Part> parts = new LinkedHashMap<>();
    private final int padding;
    private int requested;
    private int size;
    private float[] packed = new float[0];
    private List<GeometryRange> ranges = List.of();
    private int dirtyFrom = Integer.MAX_VALUE;
    private int dirtyTo;

    ShadowBatch(int padding) {
        this.padding = padding;
    }

    void select(float[] src, int maxRecords, int x, int y, int z) {
        if (src.length == 0 || requested >= maxRecords) return;
        Part part = parts.computeIfAbsent(new Origin(x, y, z), key -> new Part());
        if (part.source != src) {
            part.source = src;
            part.range = null;
        }
        part.selected = Math.min(src.length / STRIDE, maxRecords - requested);
        requested += part.selected;
    }

    boolean finish(List<double[]> changedBounds) {
        int required = requested * STRIDE;
        if (required > packed.length) {
            packed = Arrays.copyOf(packed, Math.max(required, packed.length + packed.length / 2));
        }
        int first = 0;
        boolean changed = false;
        var it = parts.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Origin origin = entry.getKey();
            Part part = entry.getValue();
            int count = part.selected;
            part.selected = 0;
            GeometryRange old = part.range;
            if (old == null || old.count != count) {
                if (changedBounds != null) {
                    changedBounds.add(new double[]{origin.x - 1, origin.y - 1, origin.z - 1,
                            origin.x + 17, origin.y + 17, origin.z + 17});
                }
                changed = true;
            }
            if (count == 0) {
                it.remove();
                continue;
            }
            if (old == null || old.first != first || old.count != count) {
                int start = first * STRIDE;
                System.arraycopy(part.source, 0, packed, start, count * STRIDE);
                dirtyFrom = Math.min(dirtyFrom, start);
                dirtyTo = Math.max(dirtyTo, start + count * STRIDE);
                part.range = new GeometryRange(first, count,
                        origin.x - padding, origin.y - padding, origin.z - padding,
                        origin.x + 16 + padding, origin.y + 16 + padding, origin.z + 16 + padding);
                changed = true;
            }
            first += count;
        }
        size = first;
        requested = 0;
        dirtyTo = Math.min(dirtyTo, required);
        if (changed) {
            var next = new ArrayList<GeometryRange>(parts.size());
            for (Part part : parts.values()) next.add(part.range);
            ranges = List.copyOf(next);
        }
        return changed;
    }

    int count() { return size; }
    float[] data() { return packed; }
    List<GeometryRange> ranges() { return ranges; }
    int dirtyFrom() { return Math.min(dirtyFrom, dirtyTo); }
    int dirtyTo() { return dirtyTo; }

    void uploaded() {
        dirtyFrom = Integer.MAX_VALUE;
        dirtyTo = 0;
    }
}
