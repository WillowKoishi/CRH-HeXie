package willow.train.hexie.render.sticker;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;

/** Heap-backed preview geometry, independent of GPU allocations and shared chunk builders. */
final class StickerPreviewMesh implements VertexConsumer {
    private static final int STRIDE = 9;
    private final IntArrayList vertices = new IntArrayList();
    private int current;

    int vertexCount() { return vertices.size() / STRIDE; }

    @Override public VertexConsumer addVertex(float x, float y, float z) {
        current = vertices.size();
        vertices.add(Float.floatToRawIntBits(x));
        vertices.add(Float.floatToRawIntBits(y));
        vertices.add(Float.floatToRawIntBits(z));
        vertices.add(0xFFFFFFFF);
        vertices.add(0);
        vertices.add(0);
        vertices.add(OverlayTexture.NO_OVERLAY);
        vertices.add(LightTexture.FULL_BRIGHT);
        vertices.add(0);
        return this;
    }

    @Override public VertexConsumer setColor(int r, int g, int b, int a) {
        vertices.set(current + 3, (a << 24) | (r << 16) | (g << 8) | b);
        return this;
    }
    @Override public VertexConsumer setUv(float u, float v) {
        vertices.set(current + 4, Float.floatToRawIntBits(u));
        vertices.set(current + 5, Float.floatToRawIntBits(v));
        return this;
    }
    @Override public VertexConsumer setUv1(int u, int v) { vertices.set(current + 6, (u & 0xFFFF) | (v << 16)); return this; }
    @Override public VertexConsumer setUv2(int u, int v) { vertices.set(current + 7, (u & 0xFFFF) | (v << 16)); return this; }
    @Override public VertexConsumer setNormal(float x, float y, float z) {
        vertices.set(current + 8, ((int) (x * 127) & 255) | (((int) (y * 127) & 255) << 8)
                | (((int) (z * 127) & 255) << 16));
        return this;
    }

    void render(PoseStack pose, VertexConsumer output) {
        var matrix = pose.last();
        for (int i = 0; i < vertices.size(); i += STRIDE) {
            int normal = vertices.getInt(i + 8);
            output.addVertex(matrix, Float.intBitsToFloat(vertices.getInt(i)), Float.intBitsToFloat(vertices.getInt(i + 1)),
                            Float.intBitsToFloat(vertices.getInt(i + 2)))
                    .setColor(vertices.getInt(i + 3))
                    .setUv(Float.intBitsToFloat(vertices.getInt(i + 4)), Float.intBitsToFloat(vertices.getInt(i + 5)))
                    .setOverlay(vertices.getInt(i + 6)).setLight(vertices.getInt(i + 7))
                    .setNormal(matrix, (byte) normal / 127f, (byte) (normal >> 8) / 127f, (byte) (normal >> 16) / 127f);
        }
    }
}
