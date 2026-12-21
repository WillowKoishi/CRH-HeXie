package dev.hexie.renderer.mc;

import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.mc.RendererBackend.Section;
import dev.hexie.renderer.mc.RendererBackend.SharedInstance;
import dev.hexie.renderer.mc.RendererBackend.Submesh;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.CompiledMesh.Tri;
import dev.hexie.renderer.parse.IndexedLodMesh;
import dev.hexie.renderer.parse.StickerModifiedModelCache;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Rebuilds material ranges and upload groups after a window cut can reorder or split faces. */
final class OpeningSection {
    private final CompiledMesh mesh;
    private final String id;
    private final List<Submesh> ranges;
    private final List<SharedInstance> instances = new ArrayList<>(2);

    private OpeningSection(long groupId, CompiledMesh mesh) {
        this.mesh = mesh;
        id = "opening:" + groupId;
        ranges = new ArrayList<>(mesh.submeshes().size());
    }

    static Section build(StructureRevision revision, List<CompiledMesh> parts, List<InstanceStyle> styles,
                         HexieRenderEngine.OpeningMeshResolver resolver) {
        InstanceStyle uniform = uniformStyle(parts, styles);
        var palette = uniform == null ? new ArrayList<InstanceStyle>() : null;
        CompiledMesh host = palette == null
                ? (parts.size() == 1 ? parts.getFirst() : CompiledMesh.merge(parts))
                : taggedHost(parts, styles, palette);
        var mesh = resolver == null
                ? StickerModifiedModelCache.applyOpeningsInOrder(host, revision.openings())
                : resolver.resolve(host, revision.openings());
        if (mesh == null || mesh.isEmpty()) {
            return new Section(revision, List.of(), List.of(), CompiledMesh.EMPTY, List.of());
        }

        var section = new OpeningSection(revision.groupId(), mesh);
        if (palette == null) section.uniform(uniform);
        else section.mixed(palette);
        return new Section(revision, mesh.toRendererTriangles(revision.groupId() << 20),
                section.ranges, mesh, section.instances);
    }

    private static InstanceStyle uniformStyle(List<CompiledMesh> parts, List<InstanceStyle> styles) {
        InstanceStyle first = null;
        for (int i = 0; i < parts.size(); i++) {
            if (parts.get(i).isEmpty()) continue;
            if (first == null) first = styles.get(i);
            else if (!first.equals(styles.get(i))) return null;
        }
        return first == null ? InstanceStyle.DEFAULT : first;
    }

    /** The cutter propagates negative face IDs. Zero in the palette is reserved for overlays. */
    private static CompiledMesh taggedHost(List<CompiledMesh> parts, List<InstanceStyle> styles,
                                           List<InstanceStyle> palette) {
        var ids = new HashMap<InstanceStyle, Integer>();
        ids.put(InstanceStyle.DEFAULT, 0);
        palette.add(InstanceStyle.DEFAULT);
        int[] faceIds = new int[parts.size()];
        for (int i = 0; i < faceIds.length; i++) {
            if (parts.get(i).isEmpty()) continue;
            int index = ids.computeIfAbsent(styles.get(i), style -> {
                palette.add(style);
                return palette.size() - 1;
            });
            faceIds[i] = ~index;
        }
        return CompiledMesh.mergeWithFaceIds(parts, faceIds);
    }

    private static boolean overlay(String material) {
        return "hexie:window_frame".equals(material) || "hexie:window_glass".equals(material)
                || material != null && material.startsWith("decal:");
    }

    private void upload(String suffix, CompiledMesh part, InstanceStyle style) {
        if (part.isEmpty()) return;
        IndexedLodMesh.prewarmAsync(part);
        instances.add(new SharedInstance(id + suffix, part, Pose.IDENTITY, style));
    }

    private void uniform(InstanceStyle style) {
        boolean split = false;
        for (var sub : mesh.submeshes()) {
            boolean overlay = overlay(sub.materialId());
            split |= !style.isDefault() && overlay;
            ranges.add(new Submesh(sub.materialId(), sub.start(), sub.end(), sub.argb(),
                    sub.translucent(), overlay ? InstanceStyle.DEFAULT : style));
        }
        if (!split) {
            upload("", mesh, style);
            return;
        }

        var host = new ArrayList<Tri>(mesh.triangles().size());
        var overlays = new ArrayList<Tri>();
        for (Tri face : mesh.triangles()) {
            (overlay(face.materialId()) ? overlays : host).add(face);
        }
        upload(":host", mesh.withTriangles(host), style);
        upload(":ovl", mesh.withTriangles(overlays), InstanceStyle.DEFAULT);
    }

    /** Assign IDs by first appearance in the finished mesh, including generated overlay faces. */
    private void mixed(List<InstanceStyle> palette) {
        var groups = new Group[palette.size()];
        var order = new ArrayList<Group>(palette.size());
        var faces = mesh.triangles();
        int start = 0, color = 0;
        String material = null;
        boolean translucent = false;
        Group current = null;
        for (int i = 0; i < faces.size(); i++) {
            Tri face = faces.get(i);
            String mat = CompiledMesh.normalizeMaterialId(face.materialId());
            boolean alpha = CompiledMesh.normalizeTranslucent(mat, face.argb(), face.translucent());
            int index = ~face.originalFaceId();
            if (index < 0 || index >= groups.length || overlay(mat)) index = 0;
            Group group = groups[index];
            if (group == null) {
                group = groups[index] = new Group(palette.get(index), new ArrayList<>());
                order.add(group);
            }
            group.faces.add(face);
            if (group != current || color != face.argb() || translucent != alpha || !mat.equals(material)) {
                if (current != null) ranges.add(new Submesh(material, start, i, color, translucent, current.style));
                current = group;
                material = mat;
                color = face.argb();
                translucent = alpha;
                start = i;
            }
        }
        ranges.add(new Submesh(material, start, faces.size(), color, translucent, current.style));
        for (int i = 0; i < order.size(); i++) {
            var group = order.get(i);
            upload(":s" + i, mesh.withTriangles(group.faces), group.style);
        }
    }

    private record Group(InstanceStyle style, List<Tri> faces) {}
}
