package dev.hexie.renderer.neoforge;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import org.lwjgl.system.MemoryUtil;

/**
 * Render-thread scratch for one instancing backend. Pose and style data are built in parallel,
 * but GL consumes each native upload before the next one starts. Never retain a returned buffer.
 */
final class InstanceUploadBuffer implements AutoCloseable {
    private static final float[] EMPTY = new float[0];
    private float[] poses = EMPTY;
    private float[] styles = EMPTY;
    private ByteBuffer bytes;
    private FloatBuffer floats;

    float[] poses(int count) {
        if (poses.length < count) poses = new float[Math.max(count, Math.max(4096, poses.length * 2))];
        return poses;
    }

    float[] styles(int count) {
        if (styles.length < count) styles = new float[Math.max(count, Math.max(1024, styles.length * 2))];
        return styles;
    }

    ByteBuffer begin(int size) {
        if (bytes == null || bytes.capacity() < size) {
            int capacity = bytes == null ? 65536 : bytes.capacity() + bytes.capacity() / 2;
            var next = MemoryUtil.memAlloc(Math.max(size, capacity)).order(ByteOrder.nativeOrder());
            if (bytes != null) MemoryUtil.memFree(bytes);
            bytes = next;
            floats = next.asFloatBuffer();
        }
        return bytes.clear().limit(size);
    }

    ByteBuffer pack(float[] data, int count) {
        ByteBuffer buffer = begin(Math.multiplyExact(count, Float.BYTES));
        floats.clear().put(data, 0, count);
        return buffer;
    }

    @Override
    public void close() {
        if (bytes != null) MemoryUtil.memFree(bytes);
        bytes = null;
        floats = null;
        poses = styles = EMPTY;
    }
}
