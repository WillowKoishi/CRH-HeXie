package dev.hexie.renderer.mc;

import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.Triangle;
import dev.hexie.renderer.Vec;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Read-only indices shared by drawing, lighting and shadow collection for one frame. */
record FrameDeformations(Map<Long, List<Triangle>> triangles, Map<Long, List<Vec>> normals) {
    private static final FrameDeformations EMPTY = new FrameDeformations(Map.of(), Map.of());

    static FrameDeformations resolve(List<ProceduralDeform> samples, Map<Long, RendererBackend.Section> sections,
                                     RendererBackend.Snapshot previous) {
        if (samples.isEmpty()) return EMPTY;
        if (previous != null && previous.sections() == sections && previous.frame().deforms() == samples) {
            return new FrameDeformations(previous.deformed(), previous.deformedNormals());
        }

        // Most groups have no deformation when a pass looks them up. Keep the table
        // sparse for those misses and retain the submission order.
        var triangles = new Long2ObjectLinkedOpenHashMap<List<Triangle>>(samples.size(), 0.5f);
        Long2ObjectLinkedOpenHashMap<List<Vec>> normals = null;
        var prior = previous == null ? List.<ProceduralDeform>of() : previous.frame().deforms();
        for (int index = 0; index < samples.size(); index++) {
            ProceduralDeform sample = samples.get(index);
            long id = sample.groupId();
            var section = sections.get(id);
            if (section == null || sample.instanceId() != id
                    || sample.frameVertices().size() != 3L * sectionTriangleCount(section)) {
                throw new IllegalArgumentException("stage-one deformation must match section LOD0");
            }
            ProceduralDeform before = index < prior.size() ? prior.get(index) : null;
            List<Triangle> view = null;
            if (before != null && before.groupId() == id && before.frameVertices() == sample.frameVertices()
                    && previous.sections().get(id) == section) {
                view = previous.deformed().get(id);
            }
            if (view == null) view = new DeformedTriangles(section, sample);
            if (triangles.put(id, view) != null) throw new IllegalArgumentException("duplicate deform");
            if (sample.hasFrameNormals()) {
                if (normals == null) normals = new Long2ObjectLinkedOpenHashMap<>(samples.size(), 0.5f);
                normals.put(id, sample.frameNormals());
            }
        }
        return new FrameDeformations(Collections.unmodifiableMap(triangles),
                normals == null ? Map.of() : Collections.unmodifiableMap(normals));
    }

    private static int sectionTriangleCount(RendererBackend.Section section) {
        if (!section.triangles().isEmpty()) return section.triangles().size();
        if (section.compiled() != null && !section.compiled().isEmpty()) {
            return section.compiled().triangles().size();
        }
        int total = 0;
        for (var inst : section.sharedInstances()) {
            if (inst.mesh() != null) total += inst.mesh().triangles().size();
        }
        return total;
    }
}
