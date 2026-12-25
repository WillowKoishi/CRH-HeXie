package dev.hexie.renderer.mc;

import dev.hexie.renderer.*;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.*;

public interface RendererBackend {
    String WINDOW_PREVIEW = "hexie:ghost_sticker_window";

    static String bakedPaintPath(String id) {
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-') continue;
            return "baked_paint/" + id.replaceAll("[^a-z0-9_.-]", "_");
        }
        return "baked_paint/" + id;
    }

    /** Shared by world, carriage, held-item and GUI submissions, including legacy compiled models. */
    static String drawMaterial(String material) {
        if (material == null || !material.startsWith("paint:")) return material;
        int suffix = material.indexOf(':', 6);
        String id = material.substring(6, suffix < 0 ? material.length() : suffix);
        return "tex:hexie:" + bakedPaintPath(id) + (material.endsWith(":cutout") ? ":cutout" : "");
    }

    record Submesh(String material, int start, int end, int argb, boolean translucent, InstanceStyle style) {
        public Submesh {
            // Normalize once at submission, including meshes restored from old compiled caches.
            String address = drawMaterial(material);
            if (address != material) translucent |= material.endsWith(":translucent");
            material = address;
            style = style == null ? InstanceStyle.DEFAULT : style;
        }
        public Submesh(String material, int start, int end) {
            this(material, start, end, 0xFFFFFFFF, false, InstanceStyle.DEFAULT);
        }
        public Submesh(String material, int start, int end, int argb, boolean translucent) {
            this(material, start, end, argb, translucent, InstanceStyle.DEFAULT);
        }
    }

    record SharedInstance(String geometryId, CompiledMesh mesh, Pose localPose, InstanceStyle style) {
        public SharedInstance {
            localPose = localPose == null ? Pose.IDENTITY : localPose;
            style = style == null ? InstanceStyle.DEFAULT : style;
        }
        public SharedInstance(String geometryId, CompiledMesh mesh, Pose localPose) {
            this(geometryId, mesh, localPose, InstanceStyle.DEFAULT);
        }
    }

    record Section(StructureRevision revision, List<Triangle> triangles, List<Submesh> submeshes,
                   CompiledMesh compiled, List<SharedInstance> sharedInstances) {
        public Section {
            if (!(triangles instanceof CompiledMesh.TriangleView)) triangles = List.copyOf(triangles);
            submeshes = List.copyOf(submeshes);
            sharedInstances = sharedInstances == null ? List.of() : List.copyOf(sharedInstances);
        }
        public Section(StructureRevision revision, List<Triangle> triangles, List<Submesh> submeshes, CompiledMesh compiled) {
            this(revision, triangles, submeshes, compiled, List.of());
        }
        public Section(StructureRevision revision, List<Triangle> triangles, List<Submesh> submeshes) {
            this(revision, triangles, submeshes, CompiledMesh.EMPTY, List.of());
        }
    }

    record Snapshot(PresentationFrame frame,
                    Map<Long, Section> sections,
                    Map<Long, Pose> world,
                    Map<Long, List<Triangle>> deformed,
                    Map<Long, InstanceStyle> groupStyles,
                    Map<Long, List<Vec>> deformedNormals) {
        public Snapshot {
            groupStyles = groupStyles == null ? Map.of() : groupStyles;
            deformedNormals = deformedNormals == null ? Map.of() : deformedNormals;
        }
        public Snapshot(PresentationFrame frame, Map<Long, Section> sections,
                        Map<Long, Pose> world, Map<Long, List<Triangle>> deformed) {
            this(frame, sections, world, deformed, Map.of(), Map.of());
        }
        public List<Triangle> triangles(long group) {
            List<Triangle> def = deformed.get(group);
            if (def != null) return def;
            Section sec = sections.get(group);
            return sec != null ? sec.triangles() : List.of();
        }
        public InstanceStyle groupStyle(long group) {
            return groupStyles.getOrDefault(group, InstanceStyle.DEFAULT);
        }
        public boolean hasGroupStyles() {
            return !groupStyles.isEmpty();
        }
        public List<Vec> deformedNormals(long group) {
            return deformedNormals.getOrDefault(group, List.of());
        }
    }

    record Receiver(Object owner, Object material, Object view, Vec camera, float[] rotation, boolean packedNormal) {}

    interface Lighting extends AutoCloseable {
        Lighting OFF = new Lighting() {};
        default double energy(long group, int triangleIndex) { return 0; }
        default void drawReceiver(Receiver receiver, Runnable original) { original.run(); }
        default int blockLight(Vec low, Vec high) { return 0; }
        default int lights() { return 0; }
        default int faces() { return 0; }
        default int rays() { return 0; }
        @Override default void close() {}
    }

    Lighting prepare(Snapshot scene, RenderSettings budget);
    default void clear() {}
    default int effective(RenderSettings settings, RenderSettings.Field field, RenderSettings.Tier tier) {
        return settings.effective(field, tier);
    }
}
