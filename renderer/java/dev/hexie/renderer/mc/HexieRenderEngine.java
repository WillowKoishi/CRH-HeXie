package dev.hexie.renderer.mc;

import dev.hexie.renderer.*;
import dev.hexie.renderer.parse.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import willow.train.hexie.mc.client.renderbridge.RenderBridge;

public final class HexieRenderEngine implements RenderBridge {
    private final Map<Long,RendererBackend.Section> sections = new LinkedHashMap<>();
    private record CachedDeformation(RendererBackend.Section section, long revision, List<Vec> vertices, List<Triangle> triangles) {}
    private final Map<Long,CachedDeformation> deformedSections = new HashMap<>();
    private Map<Long,RendererBackend.Section> sectionsSnapshot = Map.of();
    private long sectionsVersion = 1L;
    private volatile long clearGen = 1L;
    private final Map<String,ImageSource> imageSources = new ConcurrentHashMap<>();
    private final Map<String,CompiledMesh> registeredCompiled = new ConcurrentHashMap<>();
    private final Map<String,List<Triangle>> registeredTriangles = new ConcurrentHashMap<>();
    private final Function<StructureRevision.ModelRef,List<Triangle>> models;
    private final Function<StructureRevision.ModelRef,CompiledMesh> compiledModels;
    private final RendererBackend backend;
    private RendererBackend.Snapshot snapshot;
    private RendererBackend.Lighting lighting = RendererBackend.Lighting.OFF;
    private final FrameRoute route = new FrameRoute();
    private final ViewPassOwnership ownership = new ViewPassOwnership();
    private RenderSettings settings = RenderSettings.of(RenderSettings.Preset.OFF);

    public HexieRenderEngine(Function<StructureRevision.ModelRef,List<Triangle>> models,RendererBackend backend) {
        this(models, null, backend);
    }

    public HexieRenderEngine(Function<StructureRevision.ModelRef,List<Triangle>> models,
                             Function<StructureRevision.ModelRef,CompiledMesh> compiledModels,
                             RendererBackend backend) {
        this.models=models;
        this.compiledModels=compiledModels;
        this.backend=backend;
    }

    public void registerImageSource(String imageId, ImageSource source) {
        if (source == null) imageSources.remove(imageId);
        else imageSources.put(imageId, source);
    }

    public Optional<ImageSource> imageSource(String imageId) {
        return Optional.ofNullable(imageSources.get(imageId));
    }

    public void registerCompiledModel(String geometryId, CompiledMesh mesh) {
        if (mesh == null) {
            registeredCompiled.remove(geometryId);
        } else {
            CompiledMesh prev = registeredCompiled.put(geometryId, mesh);
            if (prev != mesh) {
                IndexedLodMesh.prewarmAsync(mesh);
            }
        }
    }

    public void registerModel(String geometryId, List<Triangle> triangles) {
        if (triangles == null) registeredTriangles.remove(geometryId);
        else registeredTriangles.put(geometryId, List.copyOf(triangles));
    }

    public void unregisterModel(String geometryId) {
        registeredCompiled.remove(geometryId);
        registeredTriangles.remove(geometryId);
    }

    public synchronized void removeGroup(long groupId) {
        deformedSections.remove(groupId);
        if (sections.remove(groupId) != null) {
            sectionsSnapshot = null;
            sectionsVersion++;
        }
    }

    public synchronized boolean hasGroup(long groupId) {
        return sections.containsKey(groupId);
    }

    public synchronized int sectionCount() {
        return sections.size();
    }

    public synchronized long sectionsVersion() {
        return sectionsVersion;
    }

    public long clearGeneration() {
        return clearGen;
    }

    @Override public synchronized void structure(StructureRevision revision) {
        var old=sections.get(revision.groupId());
        if (old!=null && old.revision().revision()>=revision.revision()) return;
        boolean hasCompiled = compiledModels != null || revision.models().stream().anyMatch(m -> registeredCompiled.containsKey(m.geometryId()));
        if (revision.openings().isEmpty() && !hasCompiled) {
            List<Triangle> triangles=new ArrayList<>();
            var submeshes=new ArrayList<RendererBackend.Submesh>();
            for (var model:revision.models()) {
                int start=triangles.size();
                List<Triangle> raw = registeredTriangles.get(model.geometryId());
                if (raw == null) raw = models.apply(model);
                for (var t:raw) triangles.add(t.transform(model.localTransform()));
                submeshes.add(new RendererBackend.Submesh(model.materialId(),start,triangles.size()));
            }
            sections.put(revision.groupId(),new RendererBackend.Section(revision,triangles,submeshes));
            sectionsSnapshot = null;
            sectionsVersion++;
            return;
        }
        // Fast zero-copy shared-instance path for high-poly ModelRefs with no openings:
        // preserves exact CompiledMesh identity across all groups/carriages/chunks so StandardGeometry and
        // GpuShadowMap share ONE indexed VBO+IBO+LOD per unique high-poly model instead of cloning triangles on CPU!
        if (revision.openings().isEmpty() && !revision.models().isEmpty()) {
            boolean allRegistered = true;
            for (var model : revision.models()) {
                if (!registeredCompiled.containsKey(model.geometryId())) {
                    allRegistered = false;
                    break;
                }
            }
            if (allRegistered) {
                var instances = new ArrayList<RendererBackend.SharedInstance>(revision.models().size());
                for (var model : revision.models()) {
                    CompiledMesh cm = registeredCompiled.get(model.geometryId());
                    if (cm != null && !cm.isEmpty()) {
                        instances.add(new RendererBackend.SharedInstance(model.geometryId(), cm, model.localTransform()));
                    }
                }
                if (instances.size() == 1 && instances.getFirst().localPose().equals(Pose.IDENTITY)) {
                    CompiledMesh single = instances.getFirst().mesh();
                    var submeshes = new ArrayList<RendererBackend.Submesh>(single.submeshes().size());
                    for (var s : single.submeshes()) {
                        submeshes.add(new RendererBackend.Submesh(s.materialId(), s.start(), s.end(), s.argb(), s.translucent()));
                    }
                    sections.put(revision.groupId(), new RendererBackend.Section(revision, List.of(), submeshes, single, instances));
                } else {
                    sections.put(revision.groupId(), new RendererBackend.Section(revision, List.of(), List.of(), CompiledMesh.EMPTY, instances));
                }
                sectionsSnapshot = null;
                sectionsVersion++;
                return;
            }
        }
        // Build unculled LOD0 compiled mesh across all model refs (required when openings/CSG cut into host geometry)
        var baseParts = new ArrayList<CompiledMesh>(revision.models().size());
        for (var model : revision.models()) {
            CompiledMesh part = resolveCompiled(model);
            baseParts.add(part.transform(model.localTransform()));
        }
        CompiledMesh host = baseParts.size() == 1 ? baseParts.getFirst() : CompiledMesh.merge(baseParts);
        var overlayParts = new ArrayList<CompiledMesh>();
        boolean overlayOnly = !revision.openings().isEmpty();

        for (var req : revision.openings()) {
            PlaneFrame frame = PlaneFrame.fromInward(req.placement().translation(), req.inward());
            String mask = req.cutMask().orElse("");
            if (mask.startsWith("decal:") || mask.startsWith("decal_overlay:")) {
                boolean isOverlay = mask.startsWith("decal_overlay:");
                if (!isOverlay) overlayOnly = false;
                String imgId = mask.substring(isOverlay ? "decal_overlay:".length() : "decal:".length());
                var p = req.parameters();
                var spec = new DecalProjector.DecalSpec(
                        imgId,
                        PlaneFrame.CardinalFace.fromNormal(frame.outward()),
                        p.getOrDefault("offsetU", 0.0),
                        p.getOrDefault("offsetV", 0.0),
                        p.getOrDefault("width", 1.0),
                        p.getOrDefault("height", 1.0),
                        p.getOrDefault("rotation", 0.0));
                CompiledMesh decal = DecalProjector.project(host, frame, spec);
                if (!decal.isEmpty()) overlayParts.add(decal);
            } else {
                overlayOnly = false;
                var winSpec = ParametricWindowSpec.fromOpening(req);
                var cut = CoplanarLayerCutter.cutAndBuildWindow(host, frame, winSpec);
                host = cut.cutHost();
                if (!cut.windowFrame().isEmpty()) overlayParts.add(cut.windowFrame());
                if (!cut.windowGlass().isEmpty()) overlayParts.add(cut.windowGlass());
            }
        }

        CompiledMesh baked;
        if (!overlayOnly && overlayParts.isEmpty()) {
            baked = host;
        } else {
            var allParts = new ArrayList<CompiledMesh>(1 + overlayParts.size());
            if (!overlayOnly) allParts.add(host);
            allParts.addAll(overlayParts);
            baked = allParts.size() == 1 ? allParts.getFirst() : CompiledMesh.merge(allParts);
        }

        List<Triangle> triangles = baked.toRendererTriangles(revision.groupId() << 20);
        var submeshes = new ArrayList<RendererBackend.Submesh>(baked.submeshes().size());
        for (var s : baked.submeshes()) {
            submeshes.add(new RendererBackend.Submesh(s.materialId(), s.start(), s.end(), s.argb(), s.translucent()));
        }
        sections.put(revision.groupId(), new RendererBackend.Section(revision, triangles, submeshes, baked));
        sectionsSnapshot = null;
        sectionsVersion++;
    }

    private CompiledMesh resolveCompiled(StructureRevision.ModelRef model) {
        CompiledMesh reg = registeredCompiled.get(model.geometryId());
        if (reg != null) return reg;
        if (compiledModels != null) {
            CompiledMesh cm = compiledModels.apply(model);
            if (cm != null) return cm;
        }
        List<Triangle> raw = registeredTriangles.get(model.geometryId());
        if (raw == null) raw = models.apply(model);
        var tris = new ArrayList<CompiledMesh.Tri>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Triangle t = raw.get(i);
            Vec fn = t.b().minus(t.a()).cross(t.c().minus(t.a()));
            double len = Math.sqrt(fn.dot(fn));
            Vec n = len > 1e-12 ? fn.times(1.0 / len) : new Vec(0, 1, 0);
            tris.add(new CompiledMesh.Tri(i,
                    new CompiledMesh.Vertex(t.a(), n, 0, 0),
                    new CompiledMesh.Vertex(t.b(), n, 1, 0),
                    new CompiledMesh.Vertex(t.c(), n, 1, 1),
                    model.materialId(), 0xFFFFFFFF, false));
        }
        return CompiledMesh.of(tris);
    }
    /** Shared instances omit CPU topology until a group actually needs per-vertex deformation. */
    private RendererBackend.Section materializeDeformationSection(long group, RendererBackend.Section section) {
        if (section.sharedInstances().isEmpty()) return section;
        var parts = new ArrayList<CompiledMesh>();
        for (var instance : section.sharedInstances()) parts.add(instance.mesh().transform(instance.localPose()));
        CompiledMesh compiled = parts.size() == 1 ? parts.getFirst() : CompiledMesh.merge(parts);
        var submeshes = new ArrayList<RendererBackend.Submesh>();
        for (var sub : compiled.submeshes())
            submeshes.add(new RendererBackend.Submesh(sub.materialId(), sub.start(), sub.end(), sub.argb(), sub.translucent()));
        var materialized = new RendererBackend.Section(section.revision(), compiled.toRendererTriangles(group << 20), submeshes, compiled);
        sections.put(group, materialized);
        sectionsSnapshot = null;
        sectionsVersion++;
        return materialized;
    }

    @Override public synchronized void present(PresentationFrame frame) {
        if (snapshot!=null && snapshot.frame().frameId()==frame.frameId()) return;
        Map<Long,List<Triangle>> deformedMap;
        if (frame.deforms().isEmpty()) {
            deformedMap = Map.of();
            deformedSections.clear();
        } else {
            var deformed=new HashMap<Long,List<Triangle>>();
            for (var deform:frame.deforms()) {
                var section=sections.get(deform.groupId());
                long triangleCount = section == null ? -1 : section.sharedInstances().isEmpty() ? section.triangles().size()
                        : section.sharedInstances().stream().mapToLong(instance -> instance.mesh().triangles().size()).sum();
                if (section==null || deform.instanceId()!=deform.groupId()
                        || deform.frameVertices().size()!=3L*triangleCount)
                    throw new IllegalArgumentException("stage-one deformation must match section LOD0");
                var v=deform.frameVertices();
                section = materializeDeformationSection(deform.groupId(), section);
                var cached = deformedSections.get(deform.groupId());
                if (cached == null || cached.section() != section || cached.revision() != deform.poseRevision() || cached.vertices() != v) {
                    var triangles=new ArrayList<Triangle>(section.triangles().size());
                    for (var rest:section.triangles()) {
                        int i=3*triangles.size();
                        triangles.add(new Triangle(rest.id(),v.get(i),v.get(i+1),v.get(i+2)));
                    }
                    cached = new CachedDeformation(section, deform.poseRevision(), v, List.copyOf(triangles));
                    deformedSections.put(deform.groupId(), cached);
                }
                if (deformed.put(deform.groupId(),cached.triangles())!=null) throw new IllegalArgumentException("duplicate deform");
            }
            deformedSections.keySet().retainAll(deformed.keySet());
            deformedMap = Map.copyOf(deformed);
        }
        Map<Long,RendererBackend.Section> secSnap = sectionsSnapshot;
        if (secSnap == null) {
            secSnap = sections.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(sections));
            sectionsSnapshot = secSnap;
        }
        var next=new RendererBackend.Snapshot(frame,secSnap,frame.worldPoses(),deformedMap);
        lighting.close();
        lighting=RendererBackend.Lighting.OFF;
        snapshot=next;
        ownership.beginFrame();
        if ((!frame.lights().isEmpty() || !next.sections().isEmpty())
                && settings.effective(RenderSettings.Field.ACTIVE_LIGHTS,route.tier())>0) {
            lighting=backend.prepare(next,settings);
        } else {
            ForwardLight.clear();
        }
    }
    public synchronized void clear() {
        lighting.close();
        backend.clear();
        lighting=RendererBackend.Lighting.OFF;
        snapshot=null;
        sections.clear();
        deformedSections.clear();
        sectionsSnapshot = Map.of();
        sectionsVersion++;
        clearGen++;
        ClientRenderState.clearFastSkipWorldBes();
        ownership.beginFrame();
    }
    public RendererBackend.Snapshot snapshot() { return snapshot; }
    public RendererBackend.Lighting lighting() { return lighting; }
    public ViewPassOwnership ownership() { return ownership; }
    public FrameRoute route() { return route; }
    public RenderSettings settings() { return settings; }
    public int effective(RenderSettings.Field field) { return backend.effective(settings,field,route.tier()); }
    public void settings(RenderSettings value) { settings=Objects.requireNonNull(value); }
}
