package dev.hexie.renderer.mc;

import dev.hexie.renderer.*;
import dev.hexie.renderer.parse.*;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import willow.train.hexie.mc.client.renderbridge.RenderBridge;

public final class HexieRenderEngine implements RenderBridge {
    /**
     * Pluggable opening/decal CSG resolver (wired by {@code StickerModifiedModelCache} in REN-C07
     * so openings-present structures benefit from append-only disk caching and transient drag bypass).
     */
    @FunctionalInterface
    public interface OpeningMeshResolver {
        CompiledMesh resolve(CompiledMesh host, List<StructureRevision.OpeningRequest> openings);
    }

    private static volatile OpeningMeshResolver openingMeshResolver;

    public static void setOpeningMeshResolver(OpeningMeshResolver resolver) {
        openingMeshResolver = resolver;
    }

    public static OpeningMeshResolver openingMeshResolver() {
        return openingMeshResolver;
    }

    private static final int CHANGE_LOG_CAP = 4096;
    private static final int CHANGE_LOG_MASK = CHANGE_LOG_CAP - 1;
    private final Map<Long, RendererBackend.Section> sections = new LinkedHashMap<>();
    private Map<Long, RendererBackend.Section> sectionsSnapshot = Map.of();
    private volatile long sectionsVersion = 1L;
    private volatile long clearGen = 1L;
    private final long[] changeLogGroupIds = new long[CHANGE_LOG_CAP];
    private long changeLogSeq = 0L;
    private final Object imageLock = new Object();
    private final Map<String, ImageSource> imageSources = new ConcurrentHashMap<>();
    private final Set<String> dirtyImageIds = ConcurrentHashMap.newKeySet();
    private final Set<String> removedImageIds = ConcurrentHashMap.newKeySet();
    private final Map<String, GizmoOverlay> gizmoOverlays = new ConcurrentHashMap<>();
    private final Map<String, CompiledMesh> registeredCompiled = new ConcurrentHashMap<>();
    private final Map<String, List<Triangle>> registeredTriangles = new ConcurrentHashMap<>();
    private final Function<StructureRevision.ModelRef, List<Triangle>> models;
    private final Function<StructureRevision.ModelRef, CompiledMesh> compiledModels;
    private final RendererBackend backend;
    private RendererBackend.Snapshot snapshot;
    private RendererBackend.Lighting lighting = RendererBackend.Lighting.OFF;
    private final FrameRoute route = new FrameRoute();
    private final ViewPassOwnership ownership = new ViewPassOwnership();
    private RenderSettings settings = RenderSettings.of(RenderSettings.Preset.OFF);

    public HexieRenderEngine(Function<StructureRevision.ModelRef, List<Triangle>> models, RendererBackend backend) {
        this(models, null, backend);
    }

    public HexieRenderEngine(Function<StructureRevision.ModelRef, List<Triangle>> models,
                             Function<StructureRevision.ModelRef, CompiledMesh> compiledModels,
                             RendererBackend backend) {
        this.models = models;
        this.compiledModels = compiledModels;
        this.backend = backend;
    }

    public void registerImageSource(String imageId, ImageSource source) {
        if (imageId == null || imageId.isEmpty()) return;
        synchronized (imageLock) {
            if (source == null) {
                ImageSource prev = imageSources.remove(imageId);
                dirtyImageIds.remove(imageId);
                removedImageIds.add(imageId);
                if (prev instanceof PixelImageSource pis) {
                    pis.removeNext();
                }
            } else {
                imageSources.put(imageId, source);
                removedImageIds.remove(imageId);
                dirtyImageIds.add(imageId);
            }
        }
    }

    /**
     * Marks an already-registered image source as dirty for in-place GPU texture upload
     * ({@code glTexSubImage2D}) without bumping {@link #sectionsVersion()}.
     */
    public void markImageDirty(String imageId) {
        if (imageId == null || imageId.isEmpty()) return;
        synchronized (imageLock) {
            if (imageSources.containsKey(imageId)) {
                removedImageIds.remove(imageId);
                dirtyImageIds.add(imageId);
            }
        }
    }

    public boolean hasPendingImageUpdates() {
        return !removedImageIds.isEmpty() || !dirtyImageIds.isEmpty();
    }

    public int drainRemovedImageIds(Collection<String> out) {
        synchronized (imageLock) {
            return drainSet(removedImageIds, out);
        }
    }

    public int drainDirtyImageIds(Collection<String> out) {
        synchronized (imageLock) {
            return drainSet(dirtyImageIds, out);
        }
    }

    private static int drainSet(Set<String> src, Collection<String> out) {
        if (src.isEmpty()) return 0;
        int n = 0;
        var it = src.iterator();
        while (it.hasNext()) {
            String id = it.next();
            it.remove();
            out.add(id);
            n++;
        }
        return n;
    }

    public Optional<ImageSource> imageSource(String imageId) {
        synchronized (imageLock) {
            return Optional.ofNullable(imageSources.get(imageId));
        }
    }

    public void setGizmoOverlay(GizmoOverlay overlay) {
        if (overlay == null) return;
        String channelId = overlay.channelId();
        if (channelId.isEmpty()) return;
        if (overlay.isEmpty()) gizmoOverlays.remove(channelId);
        else gizmoOverlays.put(channelId, overlay);
    }

    public void removeGizmoOverlay(String channelId) {
        if (channelId != null) gizmoOverlays.remove(channelId);
    }

    public void clearGizmoOverlays() {
        gizmoOverlays.clear();
    }

    public Collection<GizmoOverlay> gizmoOverlays() {
        return gizmoOverlays.isEmpty() ? List.of() : Collections.unmodifiableCollection(gizmoOverlays.values());
    }

    public void registerCompiledModel(String geometryId, CompiledMesh mesh) {
        if (mesh == null) {
            registeredCompiled.remove(geometryId);
        } else {
            // NEVER force canonicalize() here: ProceduralDeform relies on exact input LOD0 triangle/vertex order!
            // Registration only binds a scene reference. The compiler schedules new meshes;
            // already shared meshes and disk hits go straight to the indexed draw lookup.
            registeredCompiled.put(geometryId, mesh);
        }
    }

    public Optional<CompiledMesh> compiledModel(String geometryId) {
        return Optional.ofNullable(registeredCompiled.get(geometryId));
    }

    public void registerModel(String geometryId, List<Triangle> triangles) {
        if (triangles == null) registeredTriangles.remove(geometryId);
        else registeredTriangles.put(geometryId, List.copyOf(triangles));
    }

    public void unregisterModel(String geometryId) {
        registeredCompiled.remove(geometryId);
        registeredTriangles.remove(geometryId);
    }

    private void recordGroupMutation(long groupId) {
        changeLogGroupIds[(int) (changeLogSeq & CHANGE_LOG_MASK)] = groupId;
        changeLogSeq++;
    }

    /**
     * Copies ONLY the {@code groupId}s added, replaced, or removed since {@code sinceSeq} into {@code outChanged}.
     * Returns the latest {@code changeLogSeq}, or {@code -1L} if {@code clearGen} changed or the ring overflowed
     * (signaling the caller to perform a full sync).
     */
    public synchronized long copyChangedGroupsSince(
            long sinceSeq, long expectedClearGen, it.unimi.dsi.fastutil.longs.LongOpenHashSet outChanged) {
        if (expectedClearGen != clearGen || sinceSeq < 0L || sinceSeq > changeLogSeq) {
            return -1L;
        }
        long delta = changeLogSeq - sinceSeq;
        if (delta == 0L) {
            return changeLogSeq;
        }
        if (delta > CHANGE_LOG_CAP) {
            return -1L;
        }
        for (long s = sinceSeq; s < changeLogSeq; s++) {
            outChanged.add(changeLogGroupIds[(int) (s & CHANGE_LOG_MASK)]);
        }
        return changeLogSeq;
    }

    public synchronized long currentChangeLogSeq() {
        return changeLogSeq;
    }

    public synchronized void removeGroup(long groupId) {
        if (sections.remove(groupId) != null) {
            sectionsSnapshot = null;
            sectionsVersion++;
            recordGroupMutation(groupId);
        }
    }

    public synchronized boolean hasGroup(long groupId) {
        return sections.containsKey(groupId);
    }

    public synchronized int sectionCount() {
        return sections.size();
    }

    public long sectionsVersion() {
        return sectionsVersion;
    }

    public long clearGeneration() {
        return clearGen;
    }

    private static boolean isOpeningOverlayMaterial(String materialId) {
        String mat = CompiledMesh.normalizeMaterialId(materialId);
        return "hexie:window_frame".equals(mat)
                || "hexie:window_glass".equals(mat)
                || mat.startsWith("decal:");
    }

    private static CompiledMesh stampFaceId(CompiledMesh mesh, int faceId) {
        List<CompiledMesh.Tri> src = mesh.triangles();
        var stamped = new ArrayList<CompiledMesh.Tri>(src.size());
        for (int i = 0; i < src.size(); i++) {
            CompiledMesh.Tri t = src.get(i);
            stamped.add(new CompiledMesh.Tri(
                    faceId, t.a(), t.b(), t.c(), t.materialId(), t.argb(), t.translucent()));
        }
        return mesh.withTriangles(stamped);
    }

    private static int decodeStyleIndex(int originalFaceId, int paletteSize) {
        if (originalFaceId >= 0) return 0;
        int idx = -(originalFaceId + 1);
        return idx < paletteSize ? idx : 0;
    }

    @Override
    public synchronized void structure(StructureRevision revision) {
        var old = sections.get(revision.groupId());
        if (old != null && old.revision().revision() >= revision.revision()) return;
        boolean hasCompiled = compiledModels != null
                || revision.models().stream().anyMatch(m -> registeredCompiled.containsKey(m.geometryId()));
        if (revision.openings().isEmpty() && !hasCompiled) {
            List<Triangle> triangles = new ArrayList<>();
            var submeshes = new ArrayList<RendererBackend.Submesh>();
            for (var model : revision.models()) {
                int start = triangles.size();
                List<Triangle> raw = registeredTriangles.get(model.geometryId());
                if (raw == null) raw = models.apply(model);
                for (var t : raw) triangles.add(t.transform(model.localTransform()));
                InstanceStyle st = model.style();
                submeshes.add(new RendererBackend.Submesh(
                        model.materialId(), start, triangles.size(), 0xFFFFFFFF, st.isTranslucentTint(), st));
            }
            sections.put(revision.groupId(), new RendererBackend.Section(revision, triangles, submeshes));
            sectionsSnapshot = null;
            sectionsVersion++;
            recordGroupMutation(revision.groupId());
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
                        instances.add(new RendererBackend.SharedInstance(
                                model.geometryId(), cm, model.localTransform(), model.style()));
                    }
                }
                if (instances.size() == 1 && instances.getFirst().localPose().equals(Pose.IDENTITY)) {
                    var first = instances.getFirst();
                    CompiledMesh single = first.mesh();
                    InstanceStyle st = first.style();
                    var submeshes = new ArrayList<RendererBackend.Submesh>(single.submeshes().size());
                    for (var s : single.submeshes()) {
                        submeshes.add(new RendererBackend.Submesh(
                                s.materialId(), s.start(), s.end(), s.argb(),
                                s.translucent() || st.isTranslucentTint(), st));
                    }
                    sections.put(revision.groupId(),
                            new RendererBackend.Section(revision, List.of(), submeshes, single, instances));
                } else {
                    sections.put(revision.groupId(),
                            new RendererBackend.Section(revision, List.of(), List.of(), CompiledMesh.EMPTY, instances));
                }
                sectionsSnapshot = null;
                sectionsVersion++;
                recordGroupMutation(revision.groupId());
                return;
            }
        }
        // Build unculled LOD0 compiled mesh across all model refs (required when openings/CSG cut into host geometry
        // or when models are resolved dynamically via compiledModels). Preserves ALL ModelRef.style() fields (P0 #7 / Lock #6).
        int modelCount = revision.models().size();
        var baseParts = new ArrayList<CompiledMesh>(modelCount);
        var partResiduals = new ArrayList<InstanceStyle>(modelCount);
        for (var model : revision.models()) {
            CompiledMesh part = resolveCompiled(model).transform(model.localTransform());
            InstanceStyle st = model.style();
            if (st.hasTint() || st.hasUvTransform()) {
                part = part.applyTintAndUv(st.argbTint(), st.uvOffU(), st.uvOffV(), st.uvScaleU(), st.uvScaleV());
            }
            baseParts.add(part);
            partResiduals.add(st.withoutTintAndUv());
        }

        if (revision.openings().isEmpty()) {
            CompiledMesh baked = baseParts.size() == 1 ? baseParts.getFirst() : CompiledMesh.merge(baseParts);
            List<Triangle> triangles = baked.toRendererTriangles(revision.groupId() << 20);
            var submeshes = new ArrayList<RendererBackend.Submesh>();
            var sharedInstances = new ArrayList<RendererBackend.SharedInstance>(baseParts.size());
            int triOffset = 0;
            for (int i = 0; i < baseParts.size(); i++) {
                CompiledMesh part = baseParts.get(i);
                InstanceStyle residual = partResiduals.get(i);
                if (!part.isEmpty()) {
                    IndexedLodMesh.prewarmAsync(part);
                    sharedInstances.add(new RendererBackend.SharedInstance(
                            revision.models().get(i).geometryId(), part, Pose.IDENTITY, residual));
                }
                for (var s : part.submeshes()) {
                    submeshes.add(new RendererBackend.Submesh(
                            s.materialId(), triOffset + s.start(), triOffset + s.end(),
                            s.argb(), s.translucent(), residual));
                }
                triOffset += part.triangles().size();
            }
            sections.put(revision.groupId(),
                    new RendererBackend.Section(revision, triangles, submeshes, baked, sharedInstances));
            sectionsSnapshot = null;
            sectionsVersion++;
            recordGroupMutation(revision.groupId());
            return;
        }

        var residualPalette = new ArrayList<InstanceStyle>(4);
        residualPalette.add(InstanceStyle.DEFAULT);
        var styleIndexByResidual = new HashMap<InstanceStyle, Integer>(4);
        styleIndexByResidual.put(InstanceStyle.DEFAULT, 0);
        int[] partStyleIndices = new int[baseParts.size()];
        int firstNonEmptyStyleIdx = -1;
        boolean multipleHostStyles = false;
        for (int i = 0; i < baseParts.size(); i++) {
            if (baseParts.get(i).isEmpty()) continue;
            InstanceStyle residual = partResiduals.get(i);
            int idx = styleIndexByResidual.computeIfAbsent(residual, k -> {
                residualPalette.add(k);
                return residualPalette.size() - 1;
            });
            partStyleIndices[i] = idx;
            if (firstNonEmptyStyleIdx < 0) {
                firstNonEmptyStyleIdx = idx;
            } else if (firstNonEmptyStyleIdx != idx) {
                multipleHostStyles = true;
            }
        }

        if (multipleHostStyles) {
            for (int i = 0; i < baseParts.size(); i++) {
                CompiledMesh part = baseParts.get(i);
                if (!part.isEmpty()) {
                    baseParts.set(i, stampFaceId(part, -(partStyleIndices[i] + 1)));
                }
            }
        }
        CompiledMesh host = baseParts.size() == 1 ? baseParts.getFirst() : CompiledMesh.merge(baseParts);

        OpeningMeshResolver resolver = openingMeshResolver;
        CompiledMesh baked;
        if (resolver != null) {
            CompiledMesh resolved = resolver.resolve(host, revision.openings());
            baked = resolved != null ? resolved : CompiledMesh.EMPTY;
        } else {
            baked = applyOpeningsDefault(host, revision.openings());
        }

        List<Triangle> triangles = baked.toRendererTriangles(revision.groupId() << 20);
        List<RendererBackend.Submesh> submeshes;
        List<RendererBackend.SharedInstance> sharedInstances;
        if (baked.isEmpty()) {
            submeshes = List.of();
            sharedInstances = List.of();
        } else if (multipleHostStyles) {
            List<CompiledMesh.Tri> bakedTris = baked.triangles();
            int n = bakedTris.size();
            submeshes = new ArrayList<>(baked.submeshes().size());
            Map<InstanceStyle, ArrayList<CompiledMesh.Tri>> trisByStyle = new LinkedHashMap<>(4);
            if (n > 0) {
                CompiledMesh.Tri first = bakedTris.get(0);
                String curMat = CompiledMesh.normalizeMaterialId(first.materialId());
                int curArgb = first.argb();
                boolean curTr = CompiledMesh.normalizeTranslucent(curMat, curArgb, first.translucent());
                int curStyleIdx = isOpeningOverlayMaterial(curMat)
                        ? 0 : decodeStyleIndex(first.originalFaceId(), residualPalette.size());
                trisByStyle.computeIfAbsent(residualPalette.get(curStyleIdx), k -> new ArrayList<>()).add(first);
                int start = 0;
                for (int i = 1; i < n; i++) {
                    CompiledMesh.Tri t = bakedTris.get(i);
                    String mat = CompiledMesh.normalizeMaterialId(t.materialId());
                    int argb = t.argb();
                    boolean tr = CompiledMesh.normalizeTranslucent(mat, argb, t.translucent());
                    int styleIdx = isOpeningOverlayMaterial(mat)
                            ? 0 : decodeStyleIndex(t.originalFaceId(), residualPalette.size());
                    trisByStyle.computeIfAbsent(residualPalette.get(styleIdx), k -> new ArrayList<>()).add(t);
                    if (argb != curArgb || tr != curTr || styleIdx != curStyleIdx || !curMat.equals(mat)) {
                        submeshes.add(new RendererBackend.Submesh(
                                curMat, start, i, curArgb, curTr, residualPalette.get(curStyleIdx)));
                        curMat = mat;
                        curArgb = argb;
                        curTr = tr;
                        curStyleIdx = styleIdx;
                        start = i;
                    }
                }
                submeshes.add(new RendererBackend.Submesh(
                        curMat, start, n, curArgb, curTr, residualPalette.get(curStyleIdx)));
            }
            sharedInstances = new ArrayList<>(trisByStyle.size());
            int si = 0;
            for (var e : trisByStyle.entrySet()) {
                CompiledMesh styleMesh = baked.withTriangles(e.getValue());
                if (!styleMesh.isEmpty()) {
                    IndexedLodMesh.prewarmAsync(styleMesh);
                    sharedInstances.add(new RendererBackend.SharedInstance(
                            "opening:" + revision.groupId() + ":s" + (si++), styleMesh, Pose.IDENTITY, e.getKey()));
                }
            }
        } else {
            InstanceStyle singleHostStyle = firstNonEmptyStyleIdx > 0
                    ? residualPalette.get(firstNonEmptyStyleIdx)
                    : InstanceStyle.DEFAULT;
            submeshes = new ArrayList<>(baked.submeshes().size());
            boolean hasMixedOverlayStyle = false;
            for (var s : baked.submeshes()) {
                boolean isOverlay = isOpeningOverlayMaterial(s.materialId());
                InstanceStyle subStyle = (!singleHostStyle.isDefault() && !isOverlay)
                        ? singleHostStyle
                        : InstanceStyle.DEFAULT;
                if (!singleHostStyle.isDefault() && isOverlay) {
                    hasMixedOverlayStyle = true;
                }
                submeshes.add(new RendererBackend.Submesh(
                        s.materialId(), s.start(), s.end(), s.argb(), s.translucent(), subStyle));
            }
            if (!hasMixedOverlayStyle) {
                IndexedLodMesh.prewarmAsync(baked);
                sharedInstances = List.of(new RendererBackend.SharedInstance(
                        "opening:" + revision.groupId(), baked, Pose.IDENTITY, singleHostStyle));
            } else {
                var hostTris = new ArrayList<CompiledMesh.Tri>(baked.triangles().size());
                var overlayTris = new ArrayList<CompiledMesh.Tri>();
                for (var t : baked.triangles()) {
                    String mat = CompiledMesh.normalizeMaterialId(t.materialId());
                    if (isOpeningOverlayMaterial(mat)) overlayTris.add(t);
                    else hostTris.add(t);
                }
                sharedInstances = new ArrayList<>(2);
                if (!hostTris.isEmpty()) {
                    CompiledMesh hm = baked.withTriangles(hostTris);
                    IndexedLodMesh.prewarmAsync(hm);
                    sharedInstances.add(new RendererBackend.SharedInstance(
                            "opening:" + revision.groupId() + ":host", hm, Pose.IDENTITY, singleHostStyle));
                }
                if (!overlayTris.isEmpty()) {
                    CompiledMesh om = baked.withTriangles(overlayTris);
                    IndexedLodMesh.prewarmAsync(om);
                    sharedInstances.add(new RendererBackend.SharedInstance(
                            "opening:" + revision.groupId() + ":ovl", om, Pose.IDENTITY, InstanceStyle.DEFAULT));
                }
            }
        }
        sections.put(revision.groupId(),
                new RendererBackend.Section(revision, triangles, submeshes, baked, sharedInstances));
        sectionsSnapshot = null;
        sectionsVersion++;
        recordGroupMutation(revision.groupId());
    }

    private static CompiledMesh applyOpeningsDefault(CompiledMesh host, List<StructureRevision.OpeningRequest> openings) {
        var overlayParts = new ArrayList<CompiledMesh>();
        boolean overlayOnly = !openings.isEmpty();

        for (var req : openings) {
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

        if (!overlayOnly && overlayParts.isEmpty()) {
            return host;
        }
        var allParts = new ArrayList<CompiledMesh>(1 + overlayParts.size());
        if (!overlayOnly) allParts.add(host);
        allParts.addAll(overlayParts);
        return allParts.size() == 1 ? allParts.getFirst() : CompiledMesh.merge(allParts);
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

    private static final class CachedWorldPoseEntry {
        Pose lastParent;
        Pose lastLocal;
        Pose composed;
    }
    private final Long2ObjectOpenHashMap<CachedWorldPoseEntry> persistentWorldPoseEntries = new Long2ObjectOpenHashMap<>(256);
    // Double-buffered primitive world-pose maps: eliminates per-frame HashMap<Long, Pose> + Long boxing GC churn
    // while keeping the previous snapshot's map intact across frame swap.
    private final Long2ObjectOpenHashMap<Pose> worldPoseBufA = new Long2ObjectOpenHashMap<>(256);
    private final Long2ObjectOpenHashMap<Pose> worldPoseBufB = new Long2ObjectOpenHashMap<>(256);
    private final List<GroupPose> attachedScratch = new ArrayList<>(128);
    private boolean useWorldPoseBufB;

    private Map<Long, Pose> resolveWorldPosesIncremental(PresentationFrame frame) {
        List<GroupPose> poses = frame.poses();
        int n = poses.size();
        if (n == 0) {
            if (!persistentWorldPoseEntries.isEmpty()) persistentWorldPoseEntries.clear();
            return Map.of();
        }
        float pt = frame.partialTick();
        Long2ObjectOpenHashMap<Pose> world = useWorldPoseBufB ? worldPoseBufB : worldPoseBufA;
        useWorldPoseBufB = !useWorldPoseBufB;
        world.clear();
        attachedScratch.clear();
        for (int i = 0; i < n; i++) {
            GroupPose p = poses.get(i);
            long gid = p.groupId();
            if (gid == GroupPose.ROOT) throw new IllegalArgumentException("invalid group");
            if (p.attachParentId() == GroupPose.ROOT) {
                if (world.put(gid, p.localAt(pt)) != null) {
                    throw new IllegalArgumentException("invalid group");
                }
            } else {
                attachedScratch.add(p);
            }
        }
        int attachedSz = attachedScratch.size();
        if (attachedSz == 0) {
            return world;
        }
        // Multi-level parent-child tree resolution (e.g. ROOT -> bodyGid -> bogey:frame -> wheel):
        // resolves up to depth 4 in-place inside primitive double-buffered maps with ZERO HashMap allocations!
        int remaining = attachedSz;
        for (int pass = 0; pass < 4 && remaining > 0; pass++) {
            int resolvedThisPass = 0;
            for (int i = 0; i < attachedSz; i++) {
                GroupPose p = attachedScratch.get(i);
                if (p == null) continue;
                Pose parentPose = world.get(p.attachParentId());
                if (parentPose == null) continue;
                attachedScratch.set(i, null);
                remaining--;
                resolvedThisPass++;
                Pose local = p.localAt(pt);
                Pose composed;
                if (local == Pose.IDENTITY) {
                    composed = parentPose;
                } else {
                    long gid = p.groupId();
                    CachedWorldPoseEntry entry = persistentWorldPoseEntries.get(gid);
                    if (entry != null && entry.lastParent == parentPose && entry.lastLocal == local) {
                        composed = entry.composed;
                    } else {
                        composed = parentPose.compose(local);
                        if (entry == null) {
                            entry = new CachedWorldPoseEntry();
                            persistentWorldPoseEntries.put(gid, entry);
                        }
                        entry.lastParent = parentPose;
                        entry.lastLocal = local;
                        entry.composed = composed;
                    }
                }
                if (world.put(p.groupId(), composed) != null) {
                    throw new IllegalArgumentException("invalid group");
                }
            }
            if (resolvedThisPass == 0) break;
        }
        if (remaining > 0) {
            return frame.worldPoses();
        }
        if (persistentWorldPoseEntries.size() > attachedSz * 2 + 128) {
            var it = persistentWorldPoseEntries.long2ObjectEntrySet().fastIterator();
            while (it.hasNext()) {
                if (!world.containsKey(it.next().getLongKey())) {
                    it.remove();
                }
            }
        }
        return world;
    }

    private static Map<Long, InstanceStyle> resolveGroupStyles(List<GroupPose> poses) {
        int n = poses.size();
        if (n == 0) return Map.of();
        boolean anyStyled = false;
        boolean anyAttached = false;
        for (int i = 0; i < n; i++) {
            GroupPose p = poses.get(i);
            if (!p.style().isDefault()) anyStyled = true;
            if (p.attachParentId() != GroupPose.ROOT) anyAttached = true;
        }
        if (!anyStyled) return Map.of();

        Long2ObjectOpenHashMap<InstanceStyle> rootStyled = null;
        List<GroupPose> attached = anyAttached ? new ArrayList<>(Math.min(n, 64)) : null;
        for (int i = 0; i < n; i++) {
            GroupPose p = poses.get(i);
            InstanceStyle st = p.style();
            if (p.attachParentId() == GroupPose.ROOT) {
                if (!st.isDefault()) {
                    if (rootStyled == null) rootStyled = new Long2ObjectOpenHashMap<>(16);
                    rootStyled.put(p.groupId(), st);
                }
            } else {
                attached.add(p);
            }
        }
        if (attached == null) {
            return rootStyled;
        }

        // Fast path: rootStyled holds ONLY non-default roots (typically 0..5 entries instead of 1000+!).
        Long2ObjectOpenHashMap<InstanceStyle> nonDefault = rootStyled != null
                ? new Long2ObjectOpenHashMap<>(rootStyled) : new Long2ObjectOpenHashMap<>(16);
        for (int i = 0, sz = attached.size(); i < sz; i++) {
            GroupPose p = attached.get(i);
            long parentId = p.attachParentId();
            InstanceStyle parentStyle = rootStyled != null ? rootStyled.get(parentId) : null;
            if (parentStyle != null) {
                InstanceStyle combined = parentStyle.compose(p.style());
                if (!combined.isDefault()) {
                    nonDefault.put(p.groupId(), combined);
                }
            } else if (!p.style().isDefault()) {
                InstanceStyle attParent = nonDefault.get(parentId);
                if (attParent != null) {
                    InstanceStyle combined = attParent.compose(p.style());
                    if (!combined.isDefault()) nonDefault.put(p.groupId(), combined);
                } else {
                    nonDefault.put(p.groupId(), p.style());
                }
            } else {
                InstanceStyle attParent = nonDefault.get(parentId);
                if (attParent != null) {
                    nonDefault.put(p.groupId(), attParent);
                }
            }
        }
        return nonDefault.isEmpty() ? Map.of() : nonDefault;
    }

    @Override
    public synchronized void present(PresentationFrame frame) {
        if (snapshot != null && snapshot.frame().frameId() == frame.frameId()) return;
        Map<Long, List<Triangle>> deformedMap;
        Map<Long, List<Vec>> deformedNormalsMap;
        if (frame.deforms().isEmpty()) {
            deformedMap = Map.of();
            deformedNormalsMap = Map.of();
        } else {
            var deformed = new HashMap<Long, List<Triangle>>();
            Map<Long, List<Vec>> defNormals = null;
            for (var deform : frame.deforms()) {
                var section = sections.get(deform.groupId());
                int expectedTris = section != null ? sectionTriangleCount(section) : -1;
                if (section == null || deform.instanceId() != deform.groupId()
                        || deform.frameVertices().size() != 3L * expectedTris) {
                    throw new IllegalArgumentException("stage-one deformation must match section LOD0");
                }
                var triangles = new ArrayList<Triangle>(expectedTris);
                var v = deform.frameVertices();
                var secTris = section.triangles();
                if (!secTris.isEmpty()) {
                    for (int t = 0; t < expectedTris; t++) {
                        int i = 3 * t;
                        triangles.add(new Triangle(secTris.get(t).id(), v.get(i), v.get(i + 1), v.get(i + 2)));
                    }
                } else {
                    long baseId = section.revision().groupId() << 20;
                    for (int t = 0; t < expectedTris; t++) {
                        int i = 3 * t;
                        triangles.add(new Triangle(baseId + t, v.get(i), v.get(i + 1), v.get(i + 2)));
                    }
                }
                if (deformed.put(deform.groupId(), List.copyOf(triangles)) != null) {
                    throw new IllegalArgumentException("duplicate deform");
                }
                if (deform.hasFrameNormals()) {
                    if (defNormals == null) defNormals = new HashMap<>();
                    defNormals.put(deform.groupId(), deform.frameNormals());
                }
            }
            deformedMap = Map.copyOf(deformed);
            deformedNormalsMap = defNormals == null ? Map.of() : Map.copyOf(defNormals);
        }
        Map<Long, RendererBackend.Section> secSnap = sectionsSnapshot;
        if (secSnap == null) {
            secSnap = sections.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(sections));
            sectionsSnapshot = secSnap;
        }
        Map<Long, Pose> worldPoses = resolveWorldPosesIncremental(frame);
        Map<Long, InstanceStyle> groupStylesMap = resolveGroupStyles(frame.poses());
        var next = new RendererBackend.Snapshot(
                frame, secSnap, worldPoses, deformedMap, groupStylesMap, deformedNormalsMap);
        lighting.close();
        lighting = RendererBackend.Lighting.OFF;
        snapshot = next;
        ownership.beginFrame();
        if ((!frame.lights().isEmpty() || !next.sections().isEmpty())
                && settings.effective(RenderSettings.Field.ACTIVE_LIGHTS, route.tier()) > 0) {
            lighting = backend.prepare(next, settings);
        } else {
            ForwardLight.clear();
        }
    }

    public synchronized void clear() {
        lighting.close();
        backend.clear();
        lighting = RendererBackend.Lighting.OFF;
        snapshot = null;
        sections.clear();
        sectionsSnapshot = Map.of();
        persistentWorldPoseEntries.clear();
        worldPoseBufA.clear();
        worldPoseBufB.clear();
        sectionsVersion++;
        clearGen++;
        changeLogSeq = 0L;
        synchronized (imageLock) {
            dirtyImageIds.clear();
            for (var entry : imageSources.entrySet()) {
                removedImageIds.add(entry.getKey());
                if (entry.getValue() instanceof PixelImageSource pis) {
                    pis.removeNext();
                }
            }
            imageSources.clear();
        }
        gizmoOverlays.clear();
        ClientRenderState.clearFastSkipWorldBes();
        ownership.beginFrame();
    }

    public RendererBackend.Snapshot snapshot() { return snapshot; }
    public RendererBackend.Lighting lighting() { return lighting; }
    public ViewPassOwnership ownership() { return ownership; }
    public FrameRoute route() { return route; }
    public RenderSettings settings() { return settings; }
    public int effective(RenderSettings.Field field) { return backend.effective(settings, field, route.tier()); }
    public void settings(RenderSettings value) { settings = Objects.requireNonNull(value); }
}
