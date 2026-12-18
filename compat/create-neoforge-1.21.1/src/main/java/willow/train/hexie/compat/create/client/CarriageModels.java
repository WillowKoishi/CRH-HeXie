package willow.train.hexie.compat.create.client;

import dev.engine_room.flywheel.api.model.Model;
import dev.engine_room.flywheel.lib.memory.MemoryBlock;
import dev.engine_room.flywheel.lib.model.QuadMesh;
import dev.engine_room.flywheel.lib.vertex.FullVertexView;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.world.inventory.InventoryMenu;

/** A model belongs to the scene, not to a train. No animation frame goes into the disk cache. */
final class CarriageModels {
    final HexieRenderEngine engine;
    final CarriageMeshCapture capture = new CarriageMeshCapture();
    final Map<CarriageDoorGeometry.Key, Entry> currentDoors = new HashMap<>();
    private final Map<Model, Entry> visuals = new IdentityHashMap<>();
    private final Map<Model, Entry> fluids = new IdentityHashMap<>();
    private final Map<CarriageMeshCapture.Shape, Entry> shapes = new HashMap<>();
    private static long nextModel;
    private long revision;

    CarriageModels(HexieRenderEngine engine) { this.engine = engine; }

    long nextRevision() { return ++revision; }

    final class Entry {
        final String key = "hexie:carriage_parts/" + ++nextModel;
        final Model model;
        final CarriageMeshCapture.Shape shape;
        final InstanceStyle style;
        private int references;

        Entry(Model model, CarriageMeshCapture.Shape shape, CompiledMesh mesh) {
            this.model = model;
            this.shape = shape;
            style = shape != null && shape.fullBright()
                    ? InstanceStyle.DEFAULT.withLightOverrides(15, 15) : InstanceStyle.DEFAULT;
            if (mesh.isEmpty()) throw new UnsupportedOperationException("Empty model");
            engine.registerCompiledModel(key, mesh.withoutDiskCache());
        }

        boolean acquire() {
            if (references == 0) return false;
            references++;
            return true;
        }

        void release() {
            if (--references != 0) return;
            if (model == null) shapes.remove(shape);
            else if (!visuals.remove(model, this)) fluids.remove(model, this);
            engine.unregisterModel(key);
        }
    }

    Entry retain(CarriageMeshCapture.Shape probe) {
        Entry entry = shapes.get(probe);
        if (entry == null) {
            var shape = probe.freeze();
            entry = new Entry(null, shape, capture.compile(shape));
            shapes.put(shape, entry);
        }
        entry.references++;
        return entry;
    }

    Entry retain(Model model, boolean fluid) {
        var pool = fluid ? fluids : visuals;
        Entry entry = pool.get(model);
        if (entry == null) {
            entry = new Entry(model, null, compile(model, fluid));
            pool.put(model, entry);
        }
        entry.references++;
        return entry;
    }

    private static CompiledMesh compile(Model model, boolean fluid) {
        var faces = new ArrayList<CompiledMesh.Tri>();
        for (var part : model.meshes()) {
            var mesh = part.mesh();
            int count = mesh.vertexCount();
            if (count == 0) continue;
            if (!(mesh instanceof QuadMesh) || (count & 3) != 0)
                throw new UnsupportedOperationException("Non-quad Flywheel mesh");
            var material = part.material();
            boolean translucent = switch (material.transparency()) {
                case OPAQUE -> false;
                case TRANSLUCENT, ORDER_INDEPENDENT -> true;
                default -> throw new UnsupportedOperationException("Blend " + material.transparency());
            };
            String texture = material.texture().equals(InventoryMenu.BLOCK_ATLAS)
                    ? (translucent ? "atlas:blocks:translucent" : "atlas:blocks:cutout")
                    : "tex:" + material.texture() + (translucent ? "" : ":cutout");
            var view = new FullVertexView();
            var memory = MemoryBlock.malloc(Math.multiplyExact((long) count, view.stride()));
            try {
                view.ptr(memory.ptr());
                view.vertexCount(count);
                mesh.write(view);
                for (int i = 0; i < count; i += 4) {
                    var a = vertex(view, i, fluid);
                    var b = vertex(view, i + 1, fluid);
                    var c = vertex(view, i + 2, fluid);
                    var d = vertex(view, i + 3, fluid);
                    int argb = fluid ? -1 : color(view.a(i)) << 24 | color(view.r(i)) << 16
                            | color(view.g(i)) << 8 | color(view.b(i));
                    faces.add(new CompiledMesh.Tri(faces.size(), a, b, c, texture, argb, translucent));
                    faces.add(new CompiledMesh.Tri(faces.size(), a, c, d, texture, argb, translucent));
                }
            } finally {
                memory.free();
            }
        }
        return CompiledMesh.of(faces);
    }

    private static int color(float channel) {
        return Math.clamp(Math.round(channel * 255), 0, 255);
    }

    private static CompiledMesh.Vertex vertex(FullVertexView view, int i, boolean fluid) {
        // Create's fluid shader derives V from the scaled local height. Keep the
        // unscaled height in the shared mesh and animate its scale on the instance.
        return new CompiledMesh.Vertex(new Vec(view.x(i), view.y(i), view.z(i)),
                new Vec(view.normalX(i), view.normalY(i), view.normalZ(i)), view.u(i), fluid ? view.y(i) : view.v(i));
    }
}
