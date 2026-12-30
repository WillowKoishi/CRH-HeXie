package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import willow.train.hexie.itrains.ITrainsCutaway.Part;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowAssets;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPreview;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowRenderLayer;
import willow.train.hexie.mc.neoforge1211.flow.CarriagePreviewWorld;

/** Split at the longitudinal center plane once, even for one-piece roofs or painted mesh crowns. */
final class ITrainsRoofSplit {
    private ITrainsRoofSplit() {}

    static Map<Part, CarriageFlowRenderLayer> bake(CarriagePreviewWorld world, List<CarriageFlowAssets.Cell> cells,
                                                   boolean alongX, float center) {
        return CarriageFlowRenderLayer.captureGroups(groups -> {
            Map<RenderType, Splitter> consumers = new IdentityHashMap<>();
            MultiBufferSource destination = type -> {
                // Non-polygon effects (e.g. a custom renderer's wire overlay) have no splittable faces.
                if (type.mode() != VertexFormat.Mode.QUADS && type.mode() != VertexFormat.Mode.TRIANGLES)
                    return groups.apply(Part.ROOF_CENTER).getBuffer(type);
                return consumers.computeIfAbsent(type, t -> new Splitter(alongX, center,
                        t.mode() == VertexFormat.Mode.QUADS ? 4 : 3,
                        groups.apply(Part.ROOF_NEG).getBuffer(t), groups.apply(Part.ROOF_POS).getBuffer(t)));
            };
            CarriageFlowPreview.emitShell(world, cells, destination);
            consumers.values().forEach(Splitter::flush);
        });
    }

    private static final class Vertex {
        float x,y,z,u,v,nx,ny,nz,distance;
        int r,g,b,a,overlayX,overlayY,lightX,lightY;

        void emit(VertexConsumer to) {
            to.addVertex(x,y,z).setColor(r,g,b,a).setUv(u,v)
                    .setUv1(overlayX,overlayY).setUv2(lightX,lightY).setNormal(nx,ny,nz);
        }

        void between(Vertex from, Vertex to) {
            float t = from.distance / (from.distance - to.distance);
            x = lerp(t, from.x, to.x); y = lerp(t, from.y, to.y); z = lerp(t, from.z, to.z);
            u = lerp(t, from.u, to.u); v = lerp(t, from.v, to.v);
            nx = lerp(t, from.nx, to.nx); ny = lerp(t, from.ny, to.ny); nz = lerp(t, from.nz, to.nz);
            r = Math.round(lerp(t,from.r,to.r)); g = Math.round(lerp(t,from.g,to.g));
            b = Math.round(lerp(t,from.b,to.b)); a = Math.round(lerp(t,from.a,to.a));
            overlayX = from.overlayX; overlayY = from.overlayY;
            lightX = Math.round(lerp(t,from.lightX,to.lightX)); lightY = Math.round(lerp(t,from.lightY,to.lightY));
        }
        private static float lerp(float t, float a, float b) { return a + (b-a) * t; }
    }

    static final class Splitter implements VertexConsumer {
        final boolean alongX;
        final float center;
        final int size;
        final VertexConsumer negative, positive;
        final Vertex[] in = {new Vertex(), new Vertex(), new Vertex(), new Vertex()};
        final Vertex[] out = new Vertex[4];
        final Vertex[] edge = {new Vertex(), new Vertex()};
        int used;
        Vertex current;

        Splitter(boolean alongX, float center, int size, VertexConsumer negative, VertexConsumer positive) {
            this.alongX = alongX;
            this.center = center;
            this.size = size;
            this.negative = negative;
            this.positive = positive;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            if (used == size) flush();
            current = in[used++];
            current.x = x; current.y = y; current.z = z;
            current.distance = (alongX ? z : x) - center;
            return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            current.r = r; current.g = g; current.b = b; current.a = a; return this;
        }
        @Override public VertexConsumer setUv(float u, float v) { current.u = u; current.v = v; return this; }
        @Override public VertexConsumer setUv1(int x, int y) { current.overlayX = x; current.overlayY = y; return this; }
        @Override public VertexConsumer setUv2(int x, int y) { current.lightX = x; current.lightY = y; return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) {
            current.nx = x; current.ny = y; current.nz = z; return this;
        }

        void flush() {
            if (used < size) return;
            used = 0;
            boolean neg = false, pos = false;
            for (int i = 0; i < size; i++) {
                neg |= in[i].distance < 0;
                pos |= in[i].distance > 0;
            }
            if (!neg || !pos) {
                for (int i = 0; i < size; i++) in[i].emit(neg ? negative : positive);
                return;
            }
            // Preserve the native diagonal and interpolate the original texture coordinates.
            for (int i = 1; i + 1 < size; i++) {
                clip(negative, i, -1);
                clip(positive, i, 1);
            }
        }

        private void clip(VertexConsumer stream, int middle, int sign) {
            int count = 0, cuts = 0;
            Vertex prev = in[middle + 1];
            for (int j = 0; j < 3; ++j) {
                Vertex next = in[j == 0 ? 0 : middle + j - 1];
                if (prev.distance * next.distance < 0) {
                    Vertex hit = edge[cuts++];
                    hit.between(prev, next);
                    out[count++] = hit;
                }
                if (sign * next.distance >= 0) out[count++] = next;
                prev = next;
            }
            for (int j = 1; j + 1 < count; ++j) {
                out[0].emit(stream); out[j].emit(stream); out[j+1].emit(stream);
                if (size == 4) out[j+1].emit(stream);
            }
        }
    }
}
