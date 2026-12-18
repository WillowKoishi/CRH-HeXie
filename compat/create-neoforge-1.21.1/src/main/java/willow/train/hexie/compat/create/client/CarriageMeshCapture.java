package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.neoforge.AttachedText;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.createmod.catnip.render.SuperByteBuffer;
import net.createmod.catnip.render.TemplateMesh;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.inventory.InventoryMenu;
import org.joml.Matrix4f;
import willow.train.hexie.compat.create.mixin.CarriageRenderTypeAccess;

/**
 * Local-space model sink for both block entities and movement behaviours. Each layer gets
 * its own cursor, since a renderer may retain and interleave multiple vertex consumers.
 * Only the first occurrence of a distinct mesh allocates vertices or compiles triangles.
 */
final class CarriageMeshCapture implements MultiBufferSource {
    // Layer, position, UV, normal, ARGB. Lighting is evaluated at the instance's world pose.
    private static final int STRIDE = 10;
    private final Map<RenderType, Writer> writers = new WeakHashMap<>();
    private final Map<Layer, Integer> ids = new HashMap<>();
    private final ArrayList<Layer> layers = new ArrayList<>();
    private Shape probe = new Shape(new int[STRIDE * 256], 0);
    private Shape boneProbe;
    private Shape previous;
    private final ArrayList<CarriageDraw> recorded = new ArrayList<>();
    private CarriageDraw pending;
    private int replayed;
    private boolean recording;
    private AttachedText text;
    private CarriageParts.Car car;
    private CarriagePartSource source;

    private record Layer(String name, String material, boolean translucent, int corners) {
        static Layer from(RenderType type) {
            int corners = switch (type.mode()) {
                case QUADS -> 4;
                case TRIANGLES -> 3;
                default -> throw new UnsupportedOperationException("Primitive " + type.mode());
            };
            if (!(type instanceof CarriageRenderTypeAccess access))
                throw new UnsupportedOperationException("Custom render layer " + type.name);
            var state = (CarriageRenderTypeAccess.State) (Object) access.hexie$state();
            boolean translucent = state.hexie$transparency() == RenderStateShard.TRANSLUCENT_TRANSPARENCY;
            if ((!translucent && state.hexie$transparency() != RenderStateShard.NO_TRANSPARENCY)
                    || state.hexie$texturing() != RenderStateShard.DEFAULT_TEXTURING) {
                throw new UnsupportedOperationException("Special render pass " + type.name);
            }
            var texture = ((CarriageRenderTypeAccess.Texture) state.hexie$texture()).hexie$location()
                    .orElseThrow(() -> new UnsupportedOperationException("Untextured pass " + type.name));
            String material = texture.equals(InventoryMenu.BLOCK_ATLAS)
                    ? (translucent ? "atlas:blocks:translucent" : "atlas:blocks:cutout")
                    : "tex:" + texture + (translucent ? "" : ":cutout");
            return new Layer(type.name, material, translucent, corners);
        }
    }

    /** The live probe is never inserted in the pool. Keys own an exact-length copy. */
    static final class Shape {
        private int[] data;
        private int size;
        private int hash;
        private boolean fullBright;
        private boolean lightSeen;
        // Optional acceleration data, never part of shape equality or the disk cache.
        private CarriageDraw[] draws;

        private Shape(int[] data, int size) {
            this.data = data;
            this.size = size;
        }

        Shape freeze() {
            var copy = new Shape(Arrays.copyOf(data, size), size);
            copy.fullBright = fullBright;
            copy.hash = hash;
            return copy;
        }

        boolean empty() { return size == 0; }
        boolean fullBright() { return fullBright; }

        @Override
        public int hashCode() {
            if (hash == 0) {
                int h = fullBright ? 1231 : 1237;
                for (int i = 0; i < size; i++) h = h * 31 + data[i];
                hash = h;
            }
            return hash;
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof Shape s && size == s.size && fullBright == s.fullBright
                    && Arrays.equals(data, 0, size, s.data, 0, size);
        }

        private float value(int i) { return Float.intBitsToFloat(data[i]); }

        private CompiledMesh.Vertex vertex(int i) {
            return new CompiledMesh.Vertex(new Vec(value(i + 1), value(i + 2), value(i + 3)),
                    new Vec(value(i + 6), value(i + 7), value(i + 8)), value(i + 4), value(i + 5));
        }
    }

    void begin(AttachedText previousText, CarriageParts.Car car, CarriagePartSource source, Shape last, boolean stable) {
        this.car = car;
        this.source = source;
        text = previousText;
        if (text != null) text.reset();
        resetProbe();
        previous = last;
        replayed = 0;
        recording = stable && last != null && last.draws == null;
    }

    Shape finish() {
        if (replayed != 0 && probe.size == 0 && previous.draws[replayed - 1].end == previous.size) {
            return previous;
        }
        materializePrefix();
        if (recording && pending == null && previous.equals(probe)) {
            previous.draws = recorded.toArray(CarriageDraw[]::new);
            return previous;
        }
        return probe;
    }

    // A hit can defer copying the entire prefix. On any different or unknown draw,
    // recover it before appending fresh vertices, including when the new model is shorter.
    private void materializePrefix() {
        if (replayed == 0 || probe == boneProbe) return;
        CarriageDraw last = previous.draws[replayed - 1];
        if (last.end > probe.data.length) probe.data = new int[last.end];
        System.arraycopy(previous.data, 0, probe.data, 0, last.end);
        probe.size = last.end;
        probe.fullBright = last.fullBright;
        probe.lightSeen = last.lightSeen;
        replayed = 0;
    }

    private CarriageDraw expected() {
        if (previous == null || previous.draws == null || probe == boneProbe || probe.size != 0
                || replayed == previous.draws.length) return null;
        return previous.draws[replayed];
    }

    private boolean canRecord() {
        if (!recording || probe == boneProbe || pending != null) return false;
        return probe.size == (recorded.isEmpty() ? 0 : recorded.getLast().end);
    }

    private PoseStack.Pose snapshot(PoseStack.Pose pose) {
        return CarriageDraw.snapshot(pose, recorded.isEmpty() ? null : recorded.getLast());
    }

    private void finishDraw() {
        if (pending == null || probe == boneProbe) return;
        if (probe.size > (recorded.isEmpty() ? 0 : recorded.getLast().end)) {
            pending.end = probe.size;
            pending.fullBright = probe.fullBright;
            pending.lightSeen = probe.lightSeen;
            recorded.add(pending);
        }
        pending = null;
    }

    private void resetProbe() {
        probe.size = 0;
        probe.hash = 0;
        probe.fullBright = false;
        probe.lightSeen = false;
    }

    AttachedText text() { return text; }

    void end() {
        recorded.clear();
        previous = null;
        pending = null;
        car = null;
        source = null;
        text = null;
    }

    @Override
    public VertexConsumer getBuffer(RenderType type) {
        if (AttachedText.accepts(type)) {
            if (text == null) text = new AttachedText();
            return text.getBuffer(type);
        }
        Writer writer = writers.get(type);
        if (writer == null) {
            Layer layer = Layer.from(type);
            int index = ids.computeIfAbsent(layer, key -> {
                layers.add(key);
                return layers.size() - 1;
            });
            writer = new Writer(index);
            writers.put(type, writer);
        }
        return writer;
    }

    private final class Writer implements VertexConsumer, CarriagePartials.Receiver {
        private final int layer;
        private int offset;

        Writer(int layer) { this.layer = layer; }

        @Override
        public boolean cubes(List<ModelPart.Cube> cubes, PoseStack.Pose pose, int light, int overlay,
                             int color, TextureAtlasSprite sprite) {
            CarriageDraw draw = expected();
            if (draw != null && draw.matches(layer, pose, light, overlay) && draw.sameCubes(cubes, color, sprite)) {
                replayed++;
                return true;
            }
            if (canRecord() && !cubes.isEmpty()) {
                for (int i = 0; i < cubes.size(); i++) {
                    if (cubes.get(i).getClass() != ModelPart.Cube.class) return false;
                }
                pending = CarriageDraw.cubes(layer, snapshot(pose), light, overlay, cubes, color, sprite);
            }
            return false;
        }

        @Override public void endCubes() { finishDraw(); }

        @Override
        public void putBulkData(PoseStack.Pose pose, BakedQuad quad, float r, float g, float b, float a,
                                int light, int overlay) {
            putBulkData(pose, quad, r, g, b, a, light, overlay, false);
        }

        @Override
        public void putBulkData(PoseStack.Pose pose, BakedQuad quad, float r, float g, float b, float a,
                                int light, int overlay, boolean tint) {
            CarriageDraw draw = expected();
            if (draw != null && draw.matches(layer, pose, light, overlay) && draw.sameQuad(quad, tint, r, g, b, a)) {
                replayed++;
                return;
            }
            boolean remember = canRecord() && quad.getVertices().length == 32;
            if (remember) pending = CarriageDraw.quad(layer, snapshot(pose), light, overlay, quad, tint, r, g, b, a);
            VertexConsumer.super.putBulkData(pose, quad, r, g, b, a, light, overlay, tint);
            if (remember) finishDraw();
        }

        @Override
        public boolean partial(TemplateMesh mesh, Matrix4f parent, Matrix4f local,
                               SuperByteBuffer.SpriteShiftFunc shift, int light, int tint) {
            var partials = source.partials(car, false);
            return partials != null && partials.draw(layer, mesh, parent, local, shift, light, tint);
        }

        @Override
        public boolean bone(List<?> cubes, Matrix4f transform, int light, int tint, Runnable emit) {
            var partials = source.partials(car, true);
            if (partials == null) return false;
            if (partials.bone(layer, cubes, transform, light, tint)) return true;
            if (boneProbe == null) boneProbe = new Shape(new int[STRIDE * 64], 0);
            var outer = probe;
            probe = boneProbe;
            try {
                resetProbe();
                emit.run();
                partials.bindBone(layer, cubes, probe);
                return true;
            } finally {
                probe = outer;
            }
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            if (replayed != 0) materializePrefix();
            int i = offset = probe.size;
            if (i == probe.data.length) probe.data = Arrays.copyOf(probe.data, i * 2);
            probe.size += STRIDE;
            int[] data = probe.data;
            data[i] = layer;
            data[i + 1] = Float.floatToIntBits(x);
            data[i + 2] = Float.floatToIntBits(y);
            data[i + 3] = Float.floatToIntBits(z);
            data[i + 4] = data[i + 5] = data[i + 6] = data[i + 8] = 0;
            data[i + 7] = Float.floatToIntBits(1);
            data[i + 9] = -1;
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            probe.data[offset + 6] = Float.floatToIntBits(x);
            probe.data[offset + 7] = Float.floatToIntBits(y);
            probe.data[offset + 8] = Float.floatToIntBits(z);
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int alpha) {
            probe.data[offset + 9] = alpha << 24 | (r & 255) << 16 | (g & 255) << 8 | (b & 255);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            probe.data[offset + 4] = Float.floatToIntBits(u);
            probe.data[offset + 5] = Float.floatToIntBits(v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            if (u != 0 || (v != 10 && v != 0)) throw new UnsupportedOperationException("Damage overlay");
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            probe.fullBright = (!probe.lightSeen || probe.fullBright) && u == 240;
            probe.lightSeen = true;
            return this;
        }
    }

    // Catnip templates are immutable. Read them once in model space before the
    // actor pose or UV animation is applied, and use the regular exact mesh pool.
    static Shape template(int layer, TemplateMesh mesh) {
        int[] data = new int[Math.multiplyExact(mesh.vertexCount(), STRIDE)];
        var shape = new Shape(data, data.length);
        shape.fullBright = true;
        for (int i = 0, j = 0; i < mesh.vertexCount(); i++, j += STRIDE) {
            data[j] = layer;
            data[j + 1] = Float.floatToIntBits(mesh.x(i));
            data[j + 2] = Float.floatToIntBits(mesh.y(i));
            data[j + 3] = Float.floatToIntBits(mesh.z(i));
            data[j + 4] = Float.floatToIntBits(mesh.u(i));
            data[j + 5] = Float.floatToIntBits(mesh.v(i));
            int n = mesh.normal(i);
            data[j + 6] = Float.floatToIntBits((byte) n / 127f);
            data[j + 7] = Float.floatToIntBits((byte) (n >>> 8) / 127f);
            data[j + 8] = Float.floatToIntBits((byte) (n >>> 16) / 127f);
            int c = mesh.color(i);
            data[j + 9] = (c & 0xff00ff00) | (c & 255) << 16 | (c >>> 16 & 255);
            shape.fullBright &= (mesh.light(i) & 0xffff) == 240;
        }
        return shape;
    }

    CompiledMesh compile(Shape shape) {
        var triangles = new ArrayList<CompiledMesh.Tri>(shape.size / (2 * STRIDE));
        int[] counts = new int[layers.size()];
        int[] corners = new int[layers.size() * 4];
        for (int i = 0; i < shape.size; i += STRIDE) {
            int id = shape.data[i];
            Layer layer = layers.get(id);
            int base = id * 4;
            corners[base + counts[id]++] = i;
            if (counts[id] < layer.corners) continue;
            counts[id] = 0;
            int argb = shape.data[i + 9];
            for (int j = 0; j < layer.corners - 1; j++) {
                if (shape.data[corners[base + j] + 9] != argb)
                    throw new UnsupportedOperationException("Per-vertex gradient");
            }
            var a = shape.vertex(corners[base]);
            var b = shape.vertex(corners[base + 1]);
            var c = shape.vertex(corners[base + 2]);
            triangles.add(new CompiledMesh.Tri(triangles.size(), a, b, c, layer.material, argb, layer.translucent));
            if (layer.corners == 4) {
                triangles.add(new CompiledMesh.Tri(triangles.size(), a, c, shape.vertex(i),
                        layer.material, argb, layer.translucent));
            }
        }
        for (int count : counts) {
            if (count != 0) throw new UnsupportedOperationException("Incomplete face");
        }
        return CompiledMesh.of(triangles).withoutDiskCache();
    }
}
