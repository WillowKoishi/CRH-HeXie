package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.neoforge.text.VectorSurfaceManager;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import willow.train.hexie.render.VectorTextSurface;

/** A surface can move between submission sources during a split, reattachment or preview. */
final class SubmittedSurfaces {
    private record Source(List<VectorTextSurface> ordered, Map<String, VectorTextSurface> byId) {
        static Source of(List<VectorTextSurface> list) {
            var byId = LinkedHashMap.<String, VectorTextSurface>newLinkedHashMap(list.size());
            for (var surface : list) byId.put(surface.surfaceId(), surface);
            return new Source(list, byId);
        }

        boolean matches(List<VectorTextSurface> next) {
            if (ordered == next) return true;
            if (ordered.size() != next.size()) return false;
            for (int i = 0; i < next.size(); i++) {
                if (!sameSurface(ordered.get(i), next.get(i))) return false;
            }
            return true;
        }
    }

    private record Visible(String source, VectorTextSurface surface) {}

    private final LinkedHashMap<String, Source> sources = new LinkedHashMap<>();
    private final Map<String, Visible> visible = new HashMap<>();
    private final LongSupplier revision;

    SubmittedSurfaces(LongSupplier revision) {
        this.revision = revision;
    }

    synchronized void replace(String source, List<VectorTextSurface> next, VectorSurfaceManager manager,
                              HexieRenderEngine engine) {
        Source previous = sources.get(source);
        if (previous == null && next.isEmpty()) return;
        if (previous != null && previous.matches(next)) {
            // A world or renderer reset can remove the uploaded surface without a text edit.
            for (int i = 0; i < next.size(); i++) {
                String id = next.get(i).surfaceId();
                if (!manager.hasSurface(id)) publish(manager, visible.get(id).surface());
            }
            return;
        }

        Map<String, VectorTextSurface> current;
        if (next.isEmpty()) {
            sources.remove(source);
            current = Map.of();
        } else {
            Source updated = Source.of(next);
            sources.putLast(source, updated);
            current = updated.byId();
            for (var surface : current.values()) show(manager, source, surface);
        }
        if (previous == null) return;
        for (String id : previous.byId().keySet()) {
            if (!current.containsKey(id) && visible.get(id).source().equals(source)) {
                restore(id, manager, engine);
            }
        }
    }

    private void restore(String id, VectorSurfaceManager manager, HexieRenderEngine engine) {
        // Last changed source wins. An unchanged submission must not steal the sign back.
        for (var entry : sources.reversed().entrySet()) {
            VectorTextSurface fallback = entry.getValue().byId().get(id);
            if (fallback != null) {
                show(manager, entry.getKey(), fallback);
                return;
            }
        }
        visible.remove(id);
        manager.remove(id, engine);
    }

    private void show(VectorSurfaceManager manager, String source, VectorTextSurface surface) {
        String id = surface.surfaceId();
        Visible old = visible.get(id);
        if (old != null && old.source().equals(source) && sameSurface(old.surface(), surface)
                && manager.hasSurface(id)) return;
        if (old == null || !surface.equals(old.surface()) || !manager.hasSurface(id)) publish(manager, surface);
        visible.put(id, new Visible(source, surface));
    }

    private static boolean sameSurface(VectorTextSurface a, VectorTextSurface b) {
        // The revision covers text and artwork. Mounts may change independently of the pixels.
        return a == b || a.revision() == b.revision() && a.ownerGroupId() == b.ownerGroupId()
                && a.surfaceId().equals(b.surfaceId()) && a.localPose().equals(b.localPose())
                && a.physicalWidthMeters() == b.physicalWidthMeters() && a.physicalHeightMeters() == b.physicalHeightMeters()
                && a.canvasWidthPx() == b.canvasWidthPx() && a.canvasHeightPx() == b.canvasHeightPx()
                && a.emissive() == b.emissive() && a.opaque() == b.opaque() && a.doubleSided() == b.doubleSided()
                && a.dynamicSurface() == b.dynamicSurface() && a.backgroundArgb() == b.backgroundArgb()
                && a.verticalDepthProfile().equals(b.verticalDepthProfile());
    }

    private void publish(VectorSurfaceManager manager, VectorTextSurface surface) {
        manager.submit(HexieV3NeoForgeRenderConsumer.toVectorSurfaceSpec(surface, revision.getAsLong()));
    }

    synchronized void clear() {
        sources.clear();
        visible.clear();
    }
}
