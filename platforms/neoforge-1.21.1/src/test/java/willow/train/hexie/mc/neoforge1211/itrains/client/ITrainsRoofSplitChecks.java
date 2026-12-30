package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.List;

/** Exercise the native vertex formats without a GL context. */
final class ITrainsRoofSplitChecks {
    static void run() {
        var formats = List.of(DefaultVertexFormat.NEW_ENTITY, DefaultVertexFormat.BLOCK,
                DefaultVertexFormat.POSITION_TEX, DefaultVertexFormat.POSITION_COLOR);
        try (var a = new ByteBufferBuilder(8192); var b = new ByteBufferBuilder(8192)) {
            for (int n : List.of(3, 4)) for (boolean alongX : List.of(false, true)) {
                var mode = n == 3 ? VertexFormat.Mode.TRIANGLES : VertexFormat.Mode.QUADS;
                for (int i = -18; i <= 18; i++) for (int j = -18; j <= 18; j++) {
                    var format = formats.get((i + j) & 3);
                    var neg = new BufferBuilder(a, mode, format);
                    var pos = new BufferBuilder(b, mode, format);
                    var split = new ITrainsRoofSplit.Splitter(alongX, .5f, n, neg, pos);
                    for (int k = 0; k < n; k++) {
                        float u = i / 16f + (k == 1 || k == 2 ? 1 : 0);
                        float v = j / 16f + (k > 1 ? 1 : 0);
                        split.addVertex(u, 2, v).setColor(17, 29, 37, 255).setUv(u, v)
                                .setUv1(0, 0).setUv2(15, 15).setNormal(0, 1, 0);
                    }
                    split.flush();
                    double total = area(neg, n, alongX, -1) + area(pos, n, alongX, 1);
                    assert Math.abs(total - (n == 4 ? 1 : .5)) < 1e-5 : "missing or duplicated roof";
                }
            }
        }
    }

    private static double area(BufferBuilder output, int n, boolean alongX, int side) {
        try (var mesh = output.build()) {
            if (mesh == null) return 0;
            var bytes = mesh.vertexBuffer();
            var format = mesh.drawState().format();
            int stride = format.getVertexSize();
            int count = mesh.drawState().vertexCount();
            assert count % n == 0;
            double total = 0;
            for (int i = 0; i < count; i += n) {
                double twice = 0;
                for (int k = 0; k < n; k++) {
                    int p = stride * (i + k), q = stride * (i + (k + 1) % n);
                    double x = bytes.getFloat(p), z = bytes.getFloat(p + 8);
                    assert side * ((alongX ? z : x) - .5) >= -1e-6;
                    if (format.contains(VertexFormatElement.UV0)) {
                        int uv = p + format.getOffset(VertexFormatElement.UV0);
                        assert Math.abs(x - bytes.getFloat(uv)) < 1e-5;
                        assert Math.abs(z - bytes.getFloat(uv + 4)) < 1e-5;
                    }
                    twice += x * bytes.getFloat(q + 8) - z * bytes.getFloat(q);
                }
                assert twice >= -1e-6 : "reversed winding";
                total += .5 * twice;
            }
            return total;
        }
    }
}
