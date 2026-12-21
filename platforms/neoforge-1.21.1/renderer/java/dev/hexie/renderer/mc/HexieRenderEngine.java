package dev.hexie.renderer.mc;

import dev.hexie.renderer.*;
import dev.hexie.renderer.parse.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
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

    /** Opt-in only. No access to a live level, a renderer or the GL context. */
    @FunctionalInterface
    public interface ParallelOpeningResolver extends OpeningMeshResolver {}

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
    private final Map<String, CompiledMesh> registeredCompiled = new ConcurrentHashMap<>(256);
    private final Map<String, List<Triangle>> registeredTriangles = new ConcurrentHashMap<>();
    private final Function<StructureRevision.ModelRef, List<Triangle>> models;
    private final Function<StructureRevision.ModelRef, CompiledMesh> compiledModels;
    private final RendererBackend backend;
    private RendererBackend.Snapshot snapshot;
    private long poseVersion;

    /** Changes whenever the resolved transforms or inherited instance styles can change. */
    public long poseVersion() {
        return poseVersion;
    }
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
        } else if (registeredCompiled.get(geometryId) != mesh) {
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

    @Override
    public synchronized void structure(StructureRevision revision) {
        prepareStructure(revision, null);
    }

    /**
     * One render-thread collection. A model is resolved here, immediately, while
     * its registered geometry is current. Only immutable inputs to CPU cutting
     * leave the thread. Install in submission order before this frame is shown.
     */
    public final class StructureBatch implements AutoCloseable {
        private final long generation = clearGen;
        private ArrayDeque<CompletableFuture<RendererBackend.Section>> pending;

        public void submit(StructureRevision revision) {
            synchronized (HexieRenderEngine.this) {
                if (generation != clearGen) throw new IllegalStateException("Scene reset during collection");
                if (pending != null) {
                    while (!pending.isEmpty() && (pending.size() >= 64 || pending.getFirst().isDone())) {
                        publish(pending.removeFirst().join());
                    }
                }
                prepareStructure(revision, this);
            }
        }

        @Override public void close() {
            if (pending == null) return;
            synchronized (HexieRenderEngine.this) {
                while (!pending.isEmpty()) {
                    var section = pending.removeFirst().join();
                    if (generation == clearGen) publish(section);
                }
            }
        }
    }

    private void publish(RendererBackend.Section section) {
        var revision = section.revision();
        var old = sections.get(revision.groupId());
        if (old != null && old.revision().revision() >= revision.revision()) return;
        sections.put(revision.groupId(), section);
        sectionsSnapshot = null;
        sectionsVersion++;
        recordGroupMutation(revision.groupId());
    }

    private void ready(StructureBatch batch, RendererBackend.Section section) {
        if (batch != null && batch.pending != null && !batch.pending.isEmpty()) {
            batch.pending.addLast(CompletableFuture.completedFuture(section));
        } else {
            publish(section);
        }
    }

    private void prepareStructure(StructureRevision revision, StructureBatch batch) {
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
            ready(batch, new RendererBackend.Section(revision, triangles, submeshes));
            return;
        }
        // Uncut registered models can share their indexed mesh across every carriage.
        if (revision.openings().isEmpty() && !revision.models().isEmpty()) {
            var instances = new ArrayList<RendererBackend.SharedInstance>(revision.models().size());
            boolean allRegistered = true;
            for (var model : revision.models()) {
                CompiledMesh cm = registeredCompiled.get(model.geometryId());
                if (cm == null) {
                    allRegistered = false;
                    break;
                }
                if (!cm.isEmpty()) {
                    instances.add(new RendererBackend.SharedInstance(
                            model.geometryId(), cm, model.localTransform(), model.style()));
                }
            }
            if (allRegistered) {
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
                    ready(batch, new RendererBackend.Section(revision, List.of(), submeshes, single, instances));
                } else {
                    ready(batch, new RendererBackend.Section(
                            revision, List.of(), List.of(), CompiledMesh.EMPTY, instances));
                }
                return;
            }
        }
        // Bake tint and UV transforms before cutting. Lighting and shader overrides stay on the instances.
        int modelCount = revision.models().size();
        var baseParts = new ArrayList<CompiledMesh>(modelCount);
        var partResiduals = new ArrayList<InstanceStyle>(modelCount);
        boolean hasWindow = false;
        for (var opening : revision.openings()) {
            String mask = opening.cutMask().orElse("");
            if (!mask.startsWith("decal:") && !mask.startsWith("decal_overlay:")) {
                hasWindow = true;
                break;
            }
        }
        for (var model : revision.models()) {
            // Static shell and paint instances are placed at block origins. Body/cluster meshes
            // already carry the original cell of every face, even after material sorting.
            var pose = model.localTransform();
            var owner = hasWindow ? StructureRevision.Cell.containing(pose.translation()) : null;
            CompiledMesh part = resolveCompiled(model).transform(pose, owner);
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
            ready(batch, new RendererBackend.Section(revision, triangles, submeshes, baked, sharedInstances));
            return;
        }

        var resolver = openingMeshResolver;
        if (batch != null && resolver instanceof ParallelOpeningResolver
                && revision.host() instanceof StructureRevision.SurfaceHostId.Carriage
                && !StickerModifiedModelCache.isAnyOpeningTransient(revision.openings())) {
            if (batch.pending == null) batch.pending = new ArrayDeque<>();
            batch.pending.addLast(IndexedLodMesh.prepareAsync(
                    () -> OpeningSection.build(revision, baseParts, partResiduals, resolver)));
        } else {
            ready(batch, OpeningSection.build(revision, baseParts, partResiduals, resolver));
        }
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

    // Keep the previous snapshot readable throughout presentation and drawing of the next one.
    private WorldPoseTable worldPoseBufA = new WorldPoseTable();
    private WorldPoseTable worldPoseBufB = new WorldPoseTable();

    private static boolean samePoseInputs(PresentationFrame before, PresentationFrame next) {
        var poses = next.poses();
        if (before.poses() != poses) return false;
        if (before.partialTick() == next.partialTick()) return true;
        for (int i = 0; i < poses.size(); i++) {
            if (poses.get(i).prevForInterp().isPresent()) return false;
        }
        return true;
    }

    @Override
    public synchronized void present(PresentationFrame frame) {
        if (snapshot != null && snapshot.frame().frameId() == frame.frameId()) return;
        // Resolve the merged frame before checking deformations. All backends
        // must see the very same attachments, including those reading frame.poses().
        WorldPoseTable previous = snapshot == null ? null : (WorldPoseTable) snapshot.world();
        WorldPoseTable worldPoses = previous;
        if (previous == null || !samePoseInputs(snapshot.frame(), frame)) {
            worldPoses = previous == worldPoseBufA ? worldPoseBufB : worldPoseBufA;
            frame = worldPoses.resolve(frame, previous);
        }
        Map<Long, RendererBackend.Section> secSnap = sectionsSnapshot;
        if (secSnap == null) {
            secSnap = sections.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(sections));
            sectionsSnapshot = secSnap;
        }
        FrameDeformations deformations = FrameDeformations.resolve(frame.deforms(), secSnap, snapshot);
        if (worldPoses != previous) poseVersion++;
        var next = new RendererBackend.Snapshot(
                frame, secSnap, worldPoses, deformations.triangles(), worldPoses.overrides(), deformations.normals());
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
        worldPoseBufA = new WorldPoseTable();
        worldPoseBufB = new WorldPoseTable();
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
