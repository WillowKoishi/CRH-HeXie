package dev.hexie.renderer.mc;

import dev.hexie.renderer.Bounds;
import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.Triangle;
import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;

/**
 * An immutable view of this frame's corner positions with the source triangle IDs.
 * Light and shadow culling can share the bounds without expanding all triangles.
 */
public final class DeformedTriangles extends AbstractList<Triangle> implements RandomAccess {
    private final List<Triangle> rest;
    private final long baseId;
    private final ProceduralDeform sample;
    private volatile Bounds bounds;

    DeformedTriangles(RendererBackend.Section section, ProceduralDeform sample) {
        rest = section.triangles();
        baseId = section.revision().groupId() << 20;
        this.sample = sample;
    }

    @Override public int size() {
        return sample.frameVertices().size() / 3;
    }

    @Override public Triangle get(int index) {
        Objects.checkIndex(index, size());
        int start = index * 3;
        var positions = sample.frameVertices();
        long id = rest.isEmpty() ? baseId + index : rest.get(index).id();
        return new Triangle(id, positions.get(start), positions.get(start + 1), positions.get(start + 2));
    }

    /** Null for an empty sample. Concurrent readers may compute the same immutable value. */
    public Bounds bounds() {
        Bounds result = bounds;
        if (result == null) bounds = result = sample.localBounds();
        return result;
    }
}
