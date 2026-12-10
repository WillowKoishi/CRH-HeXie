package willow.train.hexie.render;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Top-level immutable unidirectional frame bundle submitted across API-6 ({@code Core -> Renderer}).
 * Aggregates all six contract channels (A–F) for one logical presentation stream ({@link #sourceId()},
 * e.g. {@code "world"}, {@code "consist"}, {@code "preview"}) so independent subsystems never overwrite
 * or evict one another's active render groups or vector surfaces.
 */
public record RenderSubmission(
        String sourceId,
        long frameId,
        float partialTick,
        List<ActionGroupFrame> groups,
        List<DeformedMeshSubmission> deformedMeshes,
        List<LightSubmission> lights,
        List<DynamicTextureSpec> dynamicTextures,
        List<VectorTextSurface> vectorTextSurfaces,
        List<Viewport3DRequest> viewport3DRequests,
        List<GizmoOverlaySubmission> gizmoOverlays,
        List<OpeningCutoutSubmission> openings,
        List<Long> removedGroupIds,
        List<ProceduralMeshSpec> proceduralMeshes
) {
    public static final String DEFAULT_SOURCE = "default";
    public static final String SOURCE_WORLD = "world";
    public static final String SOURCE_WORLD_ANIM = "hexie:world_anim";
    public static final String SOURCE_CONSIST = "consist";
    public static final String SOURCE_PREVIEW = "preview";

    public RenderSubmission(
            long frameId,
            float partialTick,
            List<ActionGroupFrame> groups,
            List<DeformedMeshSubmission> deformedMeshes,
            List<LightSubmission> lights,
            List<DynamicTextureSpec> dynamicTextures,
            List<VectorTextSurface> vectorTextSurfaces,
            List<Viewport3DRequest> viewport3DRequests,
            List<GizmoOverlaySubmission> gizmoOverlays,
            List<OpeningCutoutSubmission> openings,
            List<Long> removedGroupIds,
            List<ProceduralMeshSpec> proceduralMeshes
    ) {
        this(DEFAULT_SOURCE, frameId, partialTick, groups, deformedMeshes, lights, dynamicTextures,
                vectorTextSurfaces, viewport3DRequests, gizmoOverlays, openings, removedGroupIds, proceduralMeshes);
    }

    public RenderSubmission(
            long frameId,
            float partialTick,
            List<ActionGroupFrame> groups,
            List<DeformedMeshSubmission> deformedMeshes,
            List<LightSubmission> lights,
            List<DynamicTextureSpec> dynamicTextures,
            List<VectorTextSurface> vectorTextSurfaces,
            List<Viewport3DRequest> viewport3DRequests,
            List<GizmoOverlaySubmission> gizmoOverlays,
            List<OpeningCutoutSubmission> openings,
            List<Long> removedGroupIds
    ) {
        this(DEFAULT_SOURCE, frameId, partialTick, groups, deformedMeshes, lights, dynamicTextures,
                vectorTextSurfaces, viewport3DRequests, gizmoOverlays, openings, removedGroupIds, List.of());
    }

    public RenderSubmission {
        sourceId = (sourceId == null || sourceId.isBlank()) ? DEFAULT_SOURCE : sourceId;
        if (!Float.isFinite(partialTick) || partialTick < 0.0f || partialTick > 1.0f) {
            throw new IllegalArgumentException("partialTick out of [0, 1]: " + partialTick);
        }
        groups = (groups == null || groups.isEmpty()) ? List.of() : List.copyOf(groups);
        deformedMeshes = (deformedMeshes == null || deformedMeshes.isEmpty()) ? List.of() : List.copyOf(deformedMeshes);
        lights = (lights == null || lights.isEmpty()) ? List.of() : List.copyOf(lights);
        dynamicTextures = (dynamicTextures == null || dynamicTextures.isEmpty()) ? List.of() : List.copyOf(dynamicTextures);
        vectorTextSurfaces = (vectorTextSurfaces == null || vectorTextSurfaces.isEmpty()) ? List.of() : List.copyOf(vectorTextSurfaces);
        viewport3DRequests = (viewport3DRequests == null || viewport3DRequests.isEmpty()) ? List.of() : List.copyOf(viewport3DRequests);
        gizmoOverlays = (gizmoOverlays == null || gizmoOverlays.isEmpty()) ? List.of() : List.copyOf(gizmoOverlays);
        openings = (openings == null || openings.isEmpty()) ? List.of() : List.copyOf(openings);
        removedGroupIds = (removedGroupIds == null || removedGroupIds.isEmpty()) ? List.of() : List.copyOf(removedGroupIds);
        proceduralMeshes = (proceduralMeshes == null || proceduralMeshes.isEmpty()) ? List.of() : List.copyOf(proceduralMeshes);

        int gSize = groups.size();
        if (gSize == 1) {
            Objects.requireNonNull(groups.get(0), "group");
        } else if (gSize > 1) {
            // Zero-boxing primitive open-addressed duplicate check (eliminates per-frame HashSet<Long> churn).
            int cap = 16;
            while (cap < gSize * 2) cap <<= 1;
            int mask = cap - 1;
            long[] table = new long[cap];
            boolean hasZero = false;
            for (int i = 0; i < gSize; i++) {
                ActionGroupFrame g = Objects.requireNonNull(groups.get(i), "group");
                long id = g.groupId();
                if (id == 0L) {
                    if (hasZero) throw new IllegalArgumentException("Duplicate ActionGroupFrame groupId in submission: 0");
                    hasZero = true;
                    continue;
                }
                int slot = (int) ((id ^ (id >>> 32)) * 0x9E3779B97F4A7C15L >>> 32) & mask;
                while (true) {
                    long cur = table[slot];
                    if (cur == 0L) {
                        table[slot] = id;
                        break;
                    }
                    if (cur == id) {
                        throw new IllegalArgumentException("Duplicate ActionGroupFrame groupId in submission: " + id);
                    }
                    slot = (slot + 1) & mask;
                }
            }
        }
    }

    public static Builder builder(long frameId, float partialTick) {
        return new Builder(DEFAULT_SOURCE, frameId, partialTick);
    }

    public static Builder builder(String sourceId, long frameId, float partialTick) {
        return new Builder(sourceId, frameId, partialTick);
    }

    public static final class Builder {
        private final String sourceId;
        private long frameId;
        private float partialTick;
        private final List<ActionGroupFrame> groups = new ArrayList<>();
        private final List<DeformedMeshSubmission> deformedMeshes = new ArrayList<>();
        private final List<LightSubmission> lights = new ArrayList<>();
        private final List<DynamicTextureSpec> dynamicTextures = new ArrayList<>();
        private final List<VectorTextSurface> vectorTextSurfaces = new ArrayList<>();
        private final List<Viewport3DRequest> viewport3DRequests = new ArrayList<>();
        private final List<GizmoOverlaySubmission> gizmoOverlays = new ArrayList<>();
        private final List<OpeningCutoutSubmission> openings = new ArrayList<>();
        private final List<Long> removedGroupIds = new ArrayList<>();
        private final List<ProceduralMeshSpec> proceduralMeshes = new ArrayList<>();

        private Builder(String sourceId, long frameId, float partialTick) {
            this.sourceId = (sourceId == null || sourceId.isBlank()) ? DEFAULT_SOURCE : sourceId;
            this.frameId = frameId;
            this.partialTick = partialTick;
        }

        public void reset(long frameId, float partialTick) {
            this.frameId = frameId;
            this.partialTick = partialTick;
            groups.clear();
            deformedMeshes.clear();
            lights.clear();
            dynamicTextures.clear();
            vectorTextSurfaces.clear();
            viewport3DRequests.clear();
            gizmoOverlays.clear();
            openings.clear();
            removedGroupIds.clear();
            proceduralMeshes.clear();
        }

        public List<ActionGroupFrame> groups() { return groups; }
        public List<DeformedMeshSubmission> deformedMeshes() { return deformedMeshes; }
        public List<LightSubmission> lights() { return lights; }
        public List<DynamicTextureSpec> dynamicTextures() { return dynamicTextures; }
        public List<VectorTextSurface> vectorTextSurfaces() { return vectorTextSurfaces; }
        public List<Viewport3DRequest> viewport3DRequests() { return viewport3DRequests; }
        public List<GizmoOverlaySubmission> gizmoOverlays() { return gizmoOverlays; }
        public List<OpeningCutoutSubmission> openings() { return openings; }
        public List<Long> removedGroupIds() { return removedGroupIds; }
        public List<ProceduralMeshSpec> proceduralMeshes() { return proceduralMeshes; }

        public Builder addGroup(ActionGroupFrame group) { groups.add(Objects.requireNonNull(group)); return this; }
        public Builder addGroups(List<ActionGroupFrame> list) { groups.addAll(Objects.requireNonNull(list)); return this; }
        public Builder addDeformedMesh(DeformedMeshSubmission mesh) { deformedMeshes.add(Objects.requireNonNull(mesh)); return this; }
        public Builder addLight(LightSubmission light) { lights.add(Objects.requireNonNull(light)); return this; }
        public Builder addDynamicTexture(DynamicTextureSpec tex) { dynamicTextures.add(Objects.requireNonNull(tex)); return this; }
        public Builder addVectorTextSurface(VectorTextSurface surface) { vectorTextSurfaces.add(Objects.requireNonNull(surface)); return this; }
        public Builder addViewport3DRequest(Viewport3DRequest req) { viewport3DRequests.add(Objects.requireNonNull(req)); return this; }
        public Builder addGizmoOverlay(GizmoOverlaySubmission gizmo) { gizmoOverlays.add(Objects.requireNonNull(gizmo)); return this; }
        public Builder addOpening(OpeningCutoutSubmission opening) { openings.add(Objects.requireNonNull(opening)); return this; }
        public Builder removeGroup(long groupId) { removedGroupIds.add(groupId); return this; }
        public Builder addProceduralMesh(ProceduralMeshSpec mesh) { proceduralMeshes.add(Objects.requireNonNull(mesh)); return this; }

        public RenderSubmission build() {
            return new RenderSubmission(sourceId, frameId, partialTick, groups, deformedMeshes, lights,
                    dynamicTextures, vectorTextSurfaces, viewport3DRequests, gizmoOverlays, openings,
                    removedGroupIds, proceduralMeshes);
        }
    }
}
