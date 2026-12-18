package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * V3 text attachments keep their font render types, including polygon offset. Glyphs
 * can scroll or clip every frame without publishing a new structure or GPU mesh.
 * Positions remain local until the engine resolves the complete parent pose.
 */
public final class AttachedText {
    private static final Map<RenderType, ArrayList<Layer>> batches = new LinkedHashMap<>();
    private static final float[] linear = new float[9];
    private static final BlockPos.MutableBlockPos sample = new BlockPos.MutableBlockPos();
    private static ByteBufferBuilder storage;
    private static MultiBufferSource.BufferSource buffers;
    private final ArrayList<Layer> layers = new ArrayList<>(3);
    private long group;
    private Vec offset;

    public static boolean accepts(RenderType type) {
        // NeoForge supplies its own render types for all of the Font display modes.
        return type.mode() == VertexFormat.Mode.QUADS
                && (type.format() == DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP
                || type == RenderType.textBackground() || type == RenderType.textBackgroundSeeThrough());
    }

    public void reset() {
        for (int i = layers.size() - 1; i >= 0; i--) {
            var layer = layers.get(i);
            if (layer.size == 0) layers.remove(i);
            else layer.size = 0;
        }
    }

    public VertexConsumer getBuffer(RenderType type) {
        for (int i = 0; i < layers.size(); i++) {
            var layer = layers.get(i);
            if (layer.type == type) return layer;
        }
        var layer = new Layer(type);
        layers.add(layer);
        return layer;
    }

    public boolean submit(long group, Vec offset) {
        this.group = group;
        this.offset = offset;
        for (int i = 0; i < layers.size(); i++) {
            if (layers.get(i).size % (4 * Layer.STRIDE) != 0)
                throw new UnsupportedOperationException("Incomplete text quad");
        }
        boolean submitted = false;
        for (int i = 0; i < layers.size(); i++) {
            var layer = layers.get(i);
            if (layer.size == 0) continue;
            batches.computeIfAbsent(layer.type, ignored -> new ArrayList<>()).add(layer);
            submitted = true;
        }
        return submitted;
    }

    static void beginFrame() {
        batches.clear();
    }

    static void clear() {
        batches.clear();
        buffers = null;
        if (storage != null) {
            storage.close();
            storage = null;
        }
    }

    static void draw(RenderLevelStageEvent event) {
        if (batches.isEmpty()) return;
        var scene = ClientRenderState.engine().snapshot();
        if (scene == null) return;
        if (storage == null) {
            storage = new ByteBufferBuilder(65536);
            buffers = MultiBufferSource.immediate(storage);
        }
        // Backgrounds and icons precede the depth-biased lettering, even when a
        // different display happened to submit a font texture first.
        for (int pass = 0; pass < 2; pass++) {
            for (var batch : batches.entrySet()) {
                var type = batch.getKey();
                if (type.name.contains("polygon_offset") != (pass == 1)) continue;
                var layers = batch.getValue();
                var out = buffers.getBuffer(type);
                for (int i = 0; i < layers.size(); i++) {
                    var layer = layers.get(i);
                    var pose = scene.world().get(layer.group());
                    if (pose != null) layer.draw(event, pose, out);
                }
                buffers.endBatch(type);
            }
        }
    }

    private final class Layer implements VertexConsumer {
        private static final int STRIDE = 7;
        private final RenderType type;
        private int[] data = new int[STRIDE * 16];
        private int size;

        Layer(RenderType type) { this.type = type; }

        long group() { return group; }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            if (size == data.length) data = Arrays.copyOf(data, size * 2);
            data[size++] = Float.floatToRawIntBits(x);
            data[size++] = Float.floatToRawIntBits(y);
            data[size++] = Float.floatToRawIntBits(z);
            data[size++] = -1;
            data[size++] = 0;
            data[size++] = 0;
            data[size++] = 0;
            return this;
        }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            data[size - 4] = a << 24 | (r & 255) << 16 | (g & 255) << 8 | (b & 255);
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) {
            data[size - 3] = Float.floatToRawIntBits(u);
            data[size - 2] = Float.floatToRawIntBits(v);
            return this;
        }

        @Override public VertexConsumer setUv2(int block, int sky) {
            data[size - 1] = (block & 0xffff) | sky << 16;
            return this;
        }

        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }

        void draw(RenderLevelStageEvent event, Pose parent, VertexConsumer out) {
            var camera = event.getCamera().getPosition();
            var origin = parent.apply(offset);
            float ox = (float) (origin.x() - camera.x);
            float oy = (float) (origin.y() - camera.y);
            float oz = (float) (origin.z() - camera.z);
            parent.writeLinear3x3(linear);
            var m = linear;
            int sampled = -1;
            var matrix = event.getPoseStack().last().pose();
            for (int i = 0; i < size; i += STRIDE) {
                float x = Float.intBitsToFloat(data[i]);
                float y = Float.intBitsToFloat(data[i + 1]);
                float z = Float.intBitsToFloat(data[i + 2]);
                int light = data[i + 6];
                if (light == 0) {
                    if (sampled == -1) {
                        sample.set(origin.x() + .5 * (m[0] + m[3] + m[6]),
                                origin.y() + .5 * (m[1] + m[4] + m[7]), origin.z() + .5 * (m[2] + m[5] + m[8]));
                        sampled = LevelRenderer.getLightColor(Minecraft.getInstance().level, sample);
                    }
                    light = sampled;
                }
                out.addVertex(matrix, ox + m[0] * x + m[3] * y + m[6] * z,
                        oy + m[1] * x + m[4] * y + m[7] * z, oz + m[2] * x + m[5] * y + m[8] * z)
                        .setColor(data[i + 3]).setUv(Float.intBitsToFloat(data[i + 4]), Float.intBitsToFloat(data[i + 5]))
                        .setLight(light);
            }
        }
    }
}
