package dev.hexie.renderer;

import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.function.IntFunction;

/** Final group-local LOD0 positions (and optional deformed vertex normals) shared by all consumers of this frame. */
public record ProceduralDeform(long groupId, long instanceId, long poseRevision,
                               List<Vec> frameVertices, List<Vec> frameNormals) {
    public ProceduralDeform {
        frameVertices = immutable(frameVertices);
        frameNormals = frameNormals == null ? List.of() : immutable(frameNormals);
        if (!frameNormals.isEmpty() && frameNormals.size() != frameVertices.size()) {
            throw new IllegalArgumentException("frameNormals size must match frameVertices");
        }
    }

    /** Pristine 4-argument constructor with empty {@link #frameNormals()}. */
    public ProceduralDeform(long groupId, long instanceId, long poseRevision, List<Vec> frameVertices) {
        this(groupId, instanceId, poseRevision, frameVertices, List.of());
    }

    private static List<Vec> immutable(List<Vec> input) {
        return input instanceof IndexedVectors ? input : List.copyOf(input);
    }

    /** Immutable references from triangle corners to the first corner with matching endpoints. */
    public static final class CornerLayout {
        private final int[] index, source;

        public CornerLayout(int[] first) {
            index = new int[first.length];
            int count = 0;
            for (int i = 0; i < first.length; i++) {
                int previous = first[i];
                if (previous < 0 || previous > i || first[previous] != previous)
                    throw new IllegalArgumentException("invalid corner index");
                index[i] = previous == i ? count++ : index[previous];
            }
            source = new int[count];
            for (int i = 0; i < first.length; i++) {
                if (first[i] == i) source[index[i]] = i;
            }
        }

        public int sourceCorner(int corner) {
            return source[index[corner]];
        }

        /** Build a fresh immutable sample. Older frames can remain in use by another view. */
        public List<Vec> sample(IntFunction<Vec> at) {
            Vec[] values = new Vec[source.length];
            for (int i = 0; i < source.length; i++) values[i] = Objects.requireNonNull(at.apply(source[i]));
            return new IndexedVectors(index, values);
        }
    }

    private static final class IndexedVectors extends AbstractList<Vec> implements RandomAccess {
        private final int[] index;
        private final Vec[] values;

        private IndexedVectors(int[] index, Vec[] values) {
            this.index = index;
            this.values = values;
        }
        @Override public Vec get(int i) { return values[index[i]]; }
        @Override public int size() { return index.length; }
    }

    public boolean hasFrameNormals() {
        return !frameNormals.isEmpty();
    }
}
