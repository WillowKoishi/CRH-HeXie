package dev.hexie.renderer.neoforge;

import java.util.Arrays;

/** XYZ, UV and the cutout flag, in the same order as the shadow shaders. */
final class ShadowVertexBuffer {
    static final int TRI_FLOATS = 3 * GpuShadowMap.TRI_STRIDE_FLOATS;
    static final float[] EMPTY = new float[0];
    float[] data;
    int size;

    ShadowVertexBuffer(int initial) {
        this.data = initial > 0 ? new float[initial] : EMPTY;
    }

    private void ensure(int add) {
        int need = size + add;
        if (need <= data.length) return;
        int cap = Math.max(need, Math.max(288, data.length * 2));
        data = Arrays.copyOf(data, cap);
    }

    void pushTri(float ax, float ay, float az, float ua, float va,
                 float bx, float by, float bz, float ub, float vb,
                 float cx, float cy, float cz, float uc, float vc, float cutFlag) {
        ensure(TRI_FLOATS);
        int o = size;
        float[] d = data;
        d[o++] = ax; d[o++] = ay; d[o++] = az; d[o++] = ua; d[o++] = va; d[o++] = cutFlag;
        d[o++] = bx; d[o++] = by; d[o++] = bz; d[o++] = ub; d[o++] = vb; d[o++] = cutFlag;
        d[o++] = cx; d[o++] = cy; d[o++] = cz; d[o++] = uc; d[o++] = vc; d[o++] = cutFlag;
        size = o;
    }

    void appendTranslated(float[] local, float tx, float ty, float tz) {
        if (local == null || local.length == 0) return;
        ensure(local.length);
        float[] d = data;
        int o = size;
        for (int i = 0; i < local.length; i += 6) {
            d[o++] = local[i] + tx;
            d[o++] = local[i + 1] + ty;
            d[o++] = local[i + 2] + tz;
            d[o++] = local[i + 3];
            d[o++] = local[i + 4];
            d[o++] = local[i + 5];
        }
        size = o;
    }

    void appendTriangles(float[] source, int start, int length, int limit) {
        int available = Math.min(length, limit - size);
        int count = (available / TRI_FLOATS) * TRI_FLOATS;
        if (count <= 0) return;
        ensure(count);
        System.arraycopy(source, start, data, size, count);
        size += count;
    }

    int vertexCount() {
        return size / GpuShadowMap.TRI_STRIDE_FLOATS;
    }

    float[] toArray() {
        return size == 0 ? EMPTY : (size == data.length ? data : Arrays.copyOf(data, size));
    }
}
