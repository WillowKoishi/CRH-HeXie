package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.LightState;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Triangle;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.mc.RenderSettings;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.mc.WorldPoseTable;
import dev.hexie.renderer.neoforge.ShadowBatch.GeometryRange;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.sable.ShipSpace;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static dev.hexie.renderer.neoforge.ShadowVertexBuffer.TRI_FLOATS;
import static dev.hexie.renderer.neoforge.TerrainShadowCache.MAX_CUTOUT_TRIS;
import static dev.hexie.renderer.neoforge.TerrainShadowCache.MAX_OPAQUE_TRIS;

/** Combines resident terrain, static models, moving groups and ship casters for the forward lighting pass. */
final class WorldCasters {
    private static final int MAX_FORWARD_LAMPS = 1024;

    private record PackedShadow(float[] verts, int opaqueVertCount, long generation) {
        static final PackedShadow EMPTY = new PackedShadow(new float[0], 0, 0);
    }
    private record CachedSectionShadowMesh(RendererBackend.Section section, PackedShadow packed) {}
    private record StaticSectionCand(long group, RendererBackend.Section section, AABB box) {}

    private static final class DynamicGroupRef {
        final Long boxedGroup;
        final long group;
        final RendererBackend.Section section;
        Pose lastPose;
        boolean rigidResolved;
        Pose localPose = Pose.IDENTITY;
        ClientRenderState.DynamicShadowMesh rigidMesh;
        ClientRenderState.DynamicShadowMesh lastMesh;
        WorldLightVolume.LocalBounds rigidBounds;
        List<Triangle> deformation;
        List<Triangle> lastDeformation;
        WorldLightVolume.LocalBounds deformedBounds;
        ClientRenderState.DynamicShadowMesh deformedMesh;

        private int row = -1;

        DynamicGroupRef(Long group, RendererBackend.Section section) {
            this.boxedGroup = group;
            this.group = group;
            this.section = section;
        }

        Pose pose(Map<Long, Pose> world) {
            if (!(world instanceof WorldPoseTable table)) return world.get(boxedGroup);
            row = table.row(group, row);
            return table.poseAt(row);
        }
    }

    private void resolveRigidShadow(DynamicGroupRef ref) {
        var section = ref.section;
        var instances = section.sharedInstances();
        PackedShadow packed;
        if (instances.size() == 1) {
            var inst = instances.getFirst();
            packed = getOrPackCompiledShadowVerts(inst.mesh());
            if (!Pose.IDENTITY.equals(inst.localPose())) ref.localPose = inst.localPose();
        } else if (!instances.isEmpty()) {
            packed = getOrPackMultiInstanceShadowVerts(ref.group, section, instances);
        } else {
            CompiledMesh mesh = section.compiled();
            packed = mesh != null && !mesh.isEmpty() && mesh.triangles().size() == section.triangles().size()
                    ? getOrPackCompiledShadowVerts(mesh) : getOrPackSectionShadowVerts(ref.group, section);
        }
        if (packed.verts().length >= GpuShadowMap.TRI_STRIDE_FLOATS * 3) {
            // A packed generation identifies the actual vertex data, shared by
            // all instances of a compiled model without identity-hash collisions.
            ref.rigidMesh = new ClientRenderState.DynamicShadowMesh(
                    0x48455853_00000000L ^ packed.generation(), packed.generation(),
                    packed.verts(), new float[16], GpuShadowMap.TRI_STRIDE_FLOATS, packed.opaqueVertCount());
            // Single instances can carry a separate local transform. In that
            // case the group's box and the uploaded vertices use different axes.
            if (ref.localPose == Pose.IDENTITY && packed.verts().length >= 1024 && ref.rigidBounds != null) {
                shadowMap.reuseRigidBounds(ref.rigidMesh, ref.rigidBounds.box());
            }
        }
        ref.rigidResolved = true;
    }

    private boolean staticPosesChanged(RendererBackend.Snapshot scene) {
        var poses = scene.world();
        var deformed = scene.deformed();
        for (int i = 0; i < cachedStaticWorldIds.size(); i++) {
            Long id = cachedStaticWorldIds.get(i);
            Pose pose = poses.get(id);
            if (pose == null || !pose.isLinearIdentity() || !Vec.ZERO.equals(pose.translation())
                    || !deformed.isEmpty() && deformed.containsKey(id)) return true;
        }
        return false;
    }

    private final float[] linearScratch = new float[9];

    private final TerrainShadowCache terrain = new TerrainShadowCache();
    private final GpuShadowMap shadowMap = new GpuShadowMap(terrain.boxes, terrain.opaque, terrain.cutout);
    private final Map<Long, CachedSectionShadowMesh> dynamicSectionMeshCache = new HashMap<>();
    private long lastPrunedDynSectionsVer = Long.MIN_VALUE;
    private long cachedPartSecVer = Long.MIN_VALUE;
    private int cachedPartWorldSize = -1;
    private AABB shadowWindow;
    private long cachedStaticWorldTriSig = 17L;
    private final ArrayList<Long> cachedStaticWorldIds = new ArrayList<>();
    private final ArrayList<StaticSectionCand> cachedStaticWorldCands = new ArrayList<>(256);
    private final Map<Long, DynamicGroupRef> dynamicGroups = new LinkedHashMap<>();
    private final List<DynamicGroupRef> deformedGroups = new ArrayList<>();
    private final ArrayList<ClientRenderState.DynamicShadowMesh> dynamicMeshesScratch = new ArrayList<>(64);
    private final ArrayList<ClientRenderState.DynamicShadowMesh> externalMeshes = new ArrayList<>();
    private long movingPoseVersion = -1;
    private Map<Long, List<Triangle>> movingDeformations;
    private final ArrayList<ForwardLight.Lamp> dynamicLampsScratch = new ArrayList<>(64);
    private final ArrayList<ForwardLight.Lamp> lampsScratch = new ArrayList<>(128);
    private final Map<CompiledMesh, PackedShadow> sharedCompiledShadowCache = new WeakHashMap<>();
    // Section instance lists are immutable. Matching every model and local
    // transform permits repeated carriages to share one packed GPU upload.
    private final Map<List<RendererBackend.SharedInstance>, PackedShadow> sharedLayouts = new WeakHashMap<>();
    private final ShadowVertexBuffer combinedOpaqueBuf = new ShadowVertexBuffer(4096);
    private final ShadowVertexBuffer combinedCutoutBuf = new ShadowVertexBuffer(4096);
    private long cachedBoxSignature;
    private List<ForwardLight.Box> lastShipBoxes = List.of();
    private GeometryRange lastShipRange;
    private List<ForwardLight.Lamp> emitters = List.of(), nearest = List.of();
    private boolean staticWorldAtLimit;
    private GpuShadowMap.PackedStaticTris cachedStaticTris = GpuShadowMap.PackedStaticTris.EMPTY;
    private Vec rankedCenter;
    private long cachedTriSignature = Long.MIN_VALUE;
    private long nextShadowGeneration = 1L;
    private float currentWetness;
    private long lastWetnessNanos;

    void prepareSunPrograms() {
        shadowMap.prepareSunPrograms();
    }

    void dispose() {
        shadowMap.dispose();
        externalMeshes.clear();
        dynamicLampsScratch.clear();
        lampsScratch.clear();
        terrain.clear();
        clearSections();
        sharedCompiledShadowCache.clear();
        cachedStaticTris = GpuShadowMap.PackedStaticTris.EMPTY;
        emitters = nearest = List.of();
        rankedCenter = null;
        cachedBoxSignature = 0L;
        lastShipBoxes = List.of();
        lastShipRange = null;
        cachedTriSignature = Long.MIN_VALUE;
        currentWetness = 0f;
        lastWetnessNanos = 0L;
    }

    private void resetGroups() {
        cachedStaticWorldCands.clear();
        cachedStaticWorldIds.clear();
        dynamicGroups.clear();
        deformedGroups.clear();
        dynamicMeshesScratch.clear();
        movingPoseVersion = -1;
        movingDeformations = null;
    }

    private void clearSections() {
        resetGroups();
        cachedPartSecVer = lastPrunedDynSectionsVer = Long.MIN_VALUE;
        cachedPartWorldSize = -1;
        cachedStaticWorldTriSig = 17L;
        shadowWindow = null;
        dynamicSectionMeshCache.clear();
        sharedLayouts.clear();
    }

    void prepare(ClientLevel level, RendererBackend.Snapshot scene, WorldLightVolume volume,
                 RenderSettings settings, boolean sable) {
        int maxActive = level == null ? 0 : Math.min(MAX_FORWARD_LAMPS, settings.get(RenderSettings.Field.ACTIVE_LIGHTS));
        if (maxActive <= 0) {
            ForwardLight.clear();
            return;
        }

        Vec focus = cameraFocus();
        float partial = scene == null ? 0.0f : scene.frame().partialTick();
        if (terrain.update(level, focus, settings, staticWorldAtLimit)) {
            clearSections();
            cachedTriSignature = Long.MIN_VALUE;
            currentWetness = level.getRainLevel(partial);
            lastWetnessNanos = System.nanoTime();
        }

        if (terrain.boxesChanged()) cachedBoxSignature++;
        externalMeshes.clear();
        dynamicLampsScratch.clear();
        ClientRenderState.collectDynamicShadowMeshes(level, focus, partial, externalMeshes, dynamicLampsScratch);
        collectLamps(scene, focus, maxActive);
        var sun = daylight(level, partial);
        var atmo = atmosphere(level, partial, settings);
        boolean refreshAll = prepareSections(scene, volume, focus);
        List<double[]> changes = refreshAll ? null : terrain.dirtyBounds();
        renderShadows(level, focus, settings, sun, sable && scene != null, partial, changes);
        publish(sun, atmo);
    }

    private static Vec cameraFocus() {
        var mc = Minecraft.getInstance();
        if (mc == null) return Vec.ZERO;
        var camera = mc.gameRenderer == null ? null : mc.gameRenderer.getMainCamera();
        if (camera != null && camera.isInitialized()) {
            var pos = camera.getPosition();
            return new Vec(pos.x, pos.y, pos.z);
        }
        if (mc.player == null) return Vec.ZERO;
        var pos = mc.player.position();
        return new Vec(pos.x, pos.y, pos.z);
    }

    private void collectLamps(RendererBackend.Snapshot scene, Vec focus, int maxActive) {
        var lamps = lampsScratch;
        lamps.clear();
        if (scene != null) {
            for (var l : scene.frame().lights()) {
                if (!l.enabled() || l.intensity() <= 0 || l.support(64) != LightState.Support.SUPPORTED) continue;
                Vec pos;
                if (l.attachment() == GroupPose.ROOT) {
                    pos = l.localPosition();
                } else {
                    var ownerPose = scene.world().get(l.attachment());
                    if (ownerPose == null) continue;
                    pos = ownerPose.apply(l.localPosition());
                }
                lamps.add(new ForwardLight.Lamp(pos, l));
                if (lamps.size() >= maxActive) break;
            }
        }
        lamps.addAll(dynamicLampsScratch);
        if (emitters != terrain.emitters()) {
            emitters = terrain.emitters();
            rankedCenter = null;
        }
        if (lamps.size() < maxActive && !emitters.isEmpty()) {
            rankEmitters(focus);
            lamps.addAll(nearest.subList(0, Math.min(nearest.size(), maxActive - lamps.size())));
        }
        if (lamps.size() > 1) lamps.sort(Comparator.comparingDouble(l -> distanceSquared(l.position(), focus)));
    }

    private static double distanceSquared(Vec a, Vec b) {
        double x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return x * x + y * y + z * z;
    }

    private void rankEmitters(Vec focus) {
        Vec center = new Vec(Math.floor(focus.x() / 4.0) * 4.0, Math.floor(focus.y() / 4.0) * 4.0,
                Math.floor(focus.z() / 4.0) * 4.0);
        if (center.equals(rankedCenter)) return;
        record Candidate(ForwardLight.Lamp lamp, double d2) {}
        nearest = emitters.stream().map(l -> new Candidate(l, distanceSquared(l.position(), center)))
                .sorted(Comparator.comparingDouble(Candidate::d2))
                .limit(MAX_FORWARD_LAMPS).map(Candidate::lamp).toList();
        rankedCenter = center;
    }

    /** Returns true when changes outside the terrain edits require a full point-atlas refresh. */
    private boolean prepareSections(RendererBackend.Snapshot scene, WorldLightVolume volume, Vec focus) {
        boolean refreshAll = false;
        boolean hasSections = scene != null && !scene.sections().isEmpty();
        if (hasSections) {
            refreshAll = partitionSections(scene, volume);
            collectMovingGroups(scene, volume);
        } else if (cachedPartSecVer != Long.MIN_VALUE) {
            refreshAll = !cachedStaticWorldCands.isEmpty();
            clearSections();
        }

        int opaqueFloats = terrain.opaque.count() * GpuShadowMap.TRI_STRIDE_FLOATS;
        int cutoutFloats = terrain.cutout.count() * GpuShadowMap.TRI_STRIDE_FLOATS;
        if (!hasSections && opaqueFloats == 0 && cutoutFloats == 0) {
            staticWorldAtLimit = false;
            cachedStaticTris = GpuShadowMap.PackedStaticTris.EMPTY;
            cachedTriSignature = Long.MIN_VALUE;
            return refreshAll;
        }

        long triSig = 17L * 31L + terrain.triangleRevision();
        triSig = triSig * 31L + opaqueFloats;
        triSig = triSig * 31L + cutoutFloats;
        if (!cachedStaticWorldCands.isEmpty()) triSig = triSig * 31L + cachedStaticWorldTriSig;
        if (triSig == cachedTriSignature) return refreshAll;

        var priorTris = cachedStaticTris;
        boolean wasAtLimit = staticWorldAtLimit;
        cachedStaticTris = packStaticModels(focus, triSig, opaqueFloats, cutoutFloats);
        cachedTriSignature = triSig;
        // A change in the truncated selection can affect lamps far from the edited terrain.
        return refreshAll || wasAtLimit || staticWorldAtLimit
                || priorTris.opaqueVertCount() != cachedStaticTris.opaqueVertCount()
                || priorTris.cutoutVertCount() != cachedStaticTris.cutoutVertCount();
    }

    private boolean partitionSections(RendererBackend.Snapshot scene, WorldLightVolume volume) {
        long secVer = ClientRenderState.engine().sectionsVersion();
        if (secVer != lastPrunedDynSectionsVer) {
            lastPrunedDynSectionsVer = secVer;
            var groups = scene.sections().keySet();
            volume.retainGroupBounds(groups);
            dynamicSectionMeshCache.keySet().retainAll(groups);
        }
        // Deformed couplers already belong to the dynamic partition. Their motion
        // alone must not cause every stationary model to be rebuilt.
        if (secVer == cachedPartSecVer && shadowWindow == terrain.window()
                && scene.world().size() == cachedPartWorldSize
                && (sameMovingPoses(scene) || !staticPosesChanged(scene))) return false;
        cachedPartSecVer = secVer;
        cachedPartWorldSize = scene.world().size();
        shadowWindow = terrain.window();
        resetGroups();
        long signature = 17L;
        for (var entry : scene.sections().entrySet()) {
            Long id = entry.getKey();
            var section = entry.getValue();
            if (!hasShadowGeometry(section)) continue;
            Pose pose = scene.world().get(id);
            if (!isStaticGroup(id, section, pose) || scene.deformed().containsKey(id)) {
                dynamicGroups.put(id, new DynamicGroupRef(id, section));
                continue;
            }
            cachedStaticWorldIds.add(id);
            AABB box = volume.groupBounds(id, section, pose, null);
            if (box == null || !GeometryBounds.overlaps(box, shadowWindow)) continue;
            cachedStaticWorldCands.add(new StaticSectionCand(id, section, box));
            signature = signature * 31L + id;
            signature = signature * 31L + section.revision().revision();
        }
        boolean changed = signature != cachedStaticWorldTriSig;
        cachedStaticWorldTriSig = signature;
        return changed;
    }

    private static boolean isStaticGroup(long group, RendererBackend.Section section, Pose pose) {
        if (pose == null || !pose.isLinearIdentity() || !pose.translation().equals(Vec.ZERO)) return false;
        int prefix = (int) (group >>> 32);
        // Settled doors, couplers and free paint still update independently of the terrain.
        if (prefix == 0x48584F80 || prefix == 0x48585080 || prefix == 0x48584650) return false;
        return section.revision().fixedWorldPose()
                || section.revision().host() instanceof StructureRevision.SurfaceHostId.World;
    }

    private boolean sameMovingPoses(RendererBackend.Snapshot scene) {
        var engine = ClientRenderState.engine();
        return scene == engine.snapshot() && movingPoseVersion == engine.poseVersion()
                && movingDeformations == scene.deformed();
    }

    private void collectMovingGroups(RendererBackend.Snapshot scene, WorldLightVolume volume) {
        // Changes to the terrain window or sections invalidate this list in partitionSections.
        // A deformation can change even when the group transform is still identical.
        if (sameMovingPoses(scene)) return;
        movingPoseVersion = -1;
        if (scene.deformed() != movingDeformations) bindDeformations(scene.deformed());
        dynamicMeshesScratch.clear();
        var worldPoses = scene.world();
        for (var ref : dynamicGroups.values()) {
            var pose = ref.pose(worldPoses);
            if (pose == null) continue;
            if (ref.deformation == null) collectRigid(volume, ref, pose);
            else collectDeformed(ref, pose, ref.deformation);
        }
        var engine = ClientRenderState.engine();
        if (scene == engine.snapshot()) movingPoseVersion = engine.poseVersion();
    }

    // Most groups are rigid. Bind the few sampled groups and keep the original section draw order.
    private void bindDeformations(Map<Long, List<Triangle>> deformedMap) {
        movingDeformations = null;
        for (var ref : deformedGroups) ref.deformation = null;
        deformedGroups.clear();
        deformedMap.forEach((id, shape) -> {
            var ref = dynamicGroups.get(id);
            if (ref != null) {
                ref.deformation = shape;
                deformedGroups.add(ref);
            }
        });
        movingDeformations = deformedMap;
    }

    private void collectRigid(WorldLightVolume volume, DynamicGroupRef ref, Pose pose) {
        if (pose != ref.lastPose && !pose.equals(ref.lastPose)) {
            ref.lastPose = pose;
            ref.lastMesh = null;
            if (ref.rigidBounds == null) ref.rigidBounds = volume.rigidBounds(ref.boxedGroup, ref.section);
            if (!WorldLightVolume.inWindow(ref.rigidBounds, pose, shadowWindow)) return;
            if (!ref.rigidResolved) resolveRigidShadow(ref);
            if (ref.rigidMesh != null) {
                Pose combined = ref.localPose == Pose.IDENTITY ? pose : pose.compose(ref.localPose);
                writeModelMatrix(combined, ref.rigidMesh.modelMatrix());
                ref.lastMesh = ref.rigidMesh;
            }
        }
        if (ref.lastMesh != null) dynamicMeshesScratch.add(ref.lastMesh);
    }

    private void collectDeformed(DynamicGroupRef ref, Pose pose, List<Triangle> shape) {
        if (shape.isEmpty()) return;
        if (ref.lastDeformation != shape) {
            ref.deformedBounds = WorldLightVolume.triangleBounds(ref.section, shape);
            ref.deformedMesh = null;
            ref.lastDeformation = shape;
        }
        if (!WorldLightVolume.inWindow(ref.deformedBounds, pose, shadowWindow)) return;
        if (ref.deformedMesh == null) {
            var packed = packRawShadow(ref.section, shape);
            ref.deformedMesh = packed.verts().length < GpuShadowMap.TRI_STRIDE_FLOATS * 3 ? null
                    : new ClientRenderState.DynamicShadowMesh(
                            0x48455844_00000000L ^ ref.group, packed.generation(), packed.verts(),
                            new float[16], GpuShadowMap.TRI_STRIDE_FLOATS, packed.opaqueVertCount());
        }
        if (ref.deformedMesh != null) {
            writeModelMatrix(pose, ref.deformedMesh.modelMatrix());
            dynamicMeshesScratch.add(ref.deformedMesh);
        }
    }

    private List<ClientRenderState.DynamicShadowMesh> shadowMeshes() {
        if (externalMeshes.isEmpty()) return dynamicMeshesScratch;
        // Providers submit independently each frame, before local train geometry.
        externalMeshes.addAll(dynamicMeshesScratch);
        return externalMeshes;
    }

    private GpuShadowMap.PackedStaticTris packStaticModels(Vec focus, long signature,
                                                         int terrainOpaqueFloats, int terrainCutoutFloats) {
        staticWorldAtLimit = false;
        if (cachedStaticWorldCands.isEmpty()) {
            return new GpuShadowMap.PackedStaticTris(
                    ShadowVertexBuffer.EMPTY, 0, terrain.opaque.ranges(),
                    ShadowVertexBuffer.EMPTY, 0, terrain.cutout.ranges(), signature);
        }
        Vec3 camera = new Vec3(focus.x(), focus.y(), focus.z());
        var candidates = new ArrayList<>(cachedStaticWorldCands);
        candidates.sort(Comparator.comparingDouble(c -> c.box.distanceToSqr(camera)));

        // Only store the non-terrain suffix. The terrain prefix stays resident.
        combinedOpaqueBuf.size = combinedCutoutBuf.size = 0;
        var opaqueRanges = new ArrayList<>(terrain.opaque.ranges());
        var cutoutRanges = new ArrayList<>(terrain.cutout.ranges());
        int maxOpaque = MAX_OPAQUE_TRIS * TRI_FLOATS - terrainOpaqueFloats;
        int maxCutout = MAX_CUTOUT_TRIS * TRI_FLOATS - terrainCutoutFloats;
        for (var candidate : candidates) {
            int firstOpaque = combinedOpaqueBuf.vertexCount();
            int firstCutout = combinedCutoutBuf.vertexCount();
            appendStaticModel(candidate, maxOpaque, maxCutout);
            addRange(opaqueRanges, candidate.box, terrain.opaque.count() + firstOpaque,
                    combinedOpaqueBuf.vertexCount() - firstOpaque);
            addRange(cutoutRanges, candidate.box, terrain.cutout.count() + firstCutout,
                    combinedCutoutBuf.vertexCount() - firstCutout);
            if (combinedOpaqueBuf.size >= maxOpaque && combinedCutoutBuf.size >= maxCutout) break;
        }
        staticWorldAtLimit = (maxOpaque > 0 && combinedOpaqueBuf.size == maxOpaque)
                || (maxCutout > 0 && combinedCutoutBuf.size == maxCutout);
        return new GpuShadowMap.PackedStaticTris(
                combinedOpaqueBuf.data, combinedOpaqueBuf.vertexCount(), List.copyOf(opaqueRanges),
                combinedCutoutBuf.data, combinedCutoutBuf.vertexCount(), List.copyOf(cutoutRanges), signature);
    }

    private static void addRange(List<GeometryRange> ranges, AABB box, int first, int count) {
        if (count == 0) return;
        ranges.add(new GeometryRange(first, count, (float) box.minX, (float) box.minY, (float) box.minZ,
                (float) box.maxX, (float) box.maxY, (float) box.maxZ));
    }

    private void appendStaticModel(StaticSectionCand candidate, int maxOpaque, int maxCutout) {
        // Partitioning guarantees an identity world pose and no deformation.
        var section = candidate.section;
        var instances = section.sharedInstances();
        if (!instances.isEmpty()) {
            var packed = instances.size() == 1 && instances.getFirst().localPose().equals(Pose.IDENTITY)
                    ? getOrPackCompiledShadowVerts(instances.getFirst().mesh())
                    : getOrPackMultiInstanceShadowVerts(candidate.group, section, instances);
            float[] vertices = packed.verts();
            int opaque = packed.opaqueVertCount() * GpuShadowMap.TRI_STRIDE_FLOATS;
            combinedOpaqueBuf.appendTriangles(vertices, 0, opaque, maxOpaque);
            combinedCutoutBuf.appendTriangles(vertices, opaque, vertices.length - opaque, maxCutout);
            return;
        }

        var tris = section.triangles();
        CompiledMesh compiled = section.compiled();
        boolean useCompiledUv = compiled != null && !compiled.isEmpty() && compiled.triangles().size() == tris.size();
        for (var mesh : section.submeshes()) {
            if (!castsShadow(mesh.material(), mesh.translucent())) continue;
            boolean cutout = useCompiledUv && isCutoutMaterial(mesh.material());
            ShadowVertexBuffer target = cutout ? combinedCutoutBuf : combinedOpaqueBuf;
            int limit = cutout ? maxCutout : maxOpaque;
            for (int i = mesh.start(); i < mesh.end() && target.size < limit; i++) {
                var tri = tris.get(i);
                Vec a = tri.a(), b = tri.b(), c = tri.c();
                var uv = cutout ? compiled.triangles().get(i) : null;
                target.pushTri(
                        (float) a.x(), (float) a.y(), (float) a.z(), cutout ? (float) uv.a().u() : 0f, cutout ? (float) uv.a().v() : 0f,
                        (float) b.x(), (float) b.y(), (float) b.z(), cutout ? (float) uv.b().u() : 0f, cutout ? (float) uv.b().v() : 0f,
                        (float) c.x(), (float) c.y(), (float) c.z(), cutout ? (float) uv.c().u() : 0f, cutout ? (float) uv.c().v() : 0f,
                        cutout ? 1f : 0f);
            }
        }
    }

    private void renderShadows(ClientLevel level, Vec focus, RenderSettings settings, ForwardLight.Sun sun,
                               boolean includeShips, float partial, List<double[]> dirtyBounds) {
        AABB window = terrain.window();
        List<ForwardLight.Box> renderBoxes = List.of();
        List<GeometryRange> renderBoxRanges = terrain.boxes.ranges();
        GeometryRange shipRange = null;
        if (includeShips) {
            var shipBoxes = new ArrayList<ForwardLight.Box>();
            Vec center = new Vec((window.minX + window.maxX) * 0.5, (window.minY + window.maxY) * 0.5,
                    (window.minZ + window.maxZ) * 0.5);
            if (ShipSpace.appendCasters(level, center, 128.0, partial, shipBoxes,
                    Math.max(0, terrain.boxLimit() - terrain.boxes.count())) && !shipBoxes.isEmpty()) {
                var bounds = new GeometryBounds();
                for (var box : shipBoxes) {
                    bounds.include(box.low());
                    bounds.include(box.high());
                }
                var combined = new ArrayList<>(renderBoxRanges);
                addRange(combined, bounds.box(), terrain.boxes.count(), shipBoxes.size());
                shipRange = combined.getLast();
                renderBoxes = shipBoxes;
                renderBoxRanges = combined;
            }
        }

        if (!renderBoxes.equals(lastShipBoxes)) {
            if (dirtyBounds != null) {
                if (lastShipRange != null) dirtyBounds.add(lastShipRange.bounds());
                if (shipRange != null) dirtyBounds.add(shipRange.bounds());
            }
            lastShipRange = shipRange;
            lastShipBoxes = renderBoxes;
            cachedBoxSignature++;
        }

        shadowMap.render(focus, settings, sun, renderBoxes, renderBoxRanges, cachedBoxSignature,
                cachedStaticTris, shadowMeshes(), lampsScratch, dirtyBounds);
    }

    private void publish(ForwardLight.Sun sun, ForwardLight.Atmosphere atmo) {
        boolean pointValid = shadowMap.isPointValid();
        ForwardLight.publishGpuLighting(
                sun, atmo,
                shadowMap.isSunValid() ? shadowMap.depthTexture() : 0,
                shadowMap.compareSampler(),
                shadowMap.rawSampler(),
                shadowMap.sunMatrixArray(),
                shadowMap.sunRange(),
                shadowMap.renderedOrigin(),
                pointValid ? shadowMap.pointAtlasTexture() : 0,
                shadowMap.pointCompareSampler(),
                pointValid ? shadowMap.lampDataTexture() : 0,
                pointValid ? shadowMap.lightGridTexture() : 0,
                shadowMap.gridOrigin(),
                pointValid ? shadowMap.publishedPointLampCount() : 0,
                lampsScratch,
                shadowMap.boxCount() * 12 + shadowMap.staticTriCount()
        );
    }

    private static ForwardLight.Sun daylight(ClientLevel level, float partial) {
        if (!level.dimensionType().hasSkyLight()) return ForwardLight.Sun.OFF;
        // Continuous sub-tick solar angle (no 0.5s stepping during sunset/sunrise!)
        double tod = level.getTimeOfDay(partial);
        double angle = tod * (2.0 * Math.PI);
        double sunY = Math.cos(angle);
        boolean isDay = sunY >= 0.0;
        // Active shadow caster: Sun while sunY > 0 (fades smoothly to 0 BEFORE sunY == 0),
        // then Moon while moonY = -sunY > 0 (fades smoothly IN from 0 across moonY in [0.02, 0.14]) -> ZERO dusk pop!
        Vec direction = isDay
                ? new Vec(-Math.sin(angle), sunY, 0.0)
                : new Vec(Math.sin(angle), -sunY, 0.0);
        double elev = direction.y();
        double t = isDay
                ? Math.clamp((elev - 0.004) / 0.070, 0.0, 1.0)
                : Math.clamp((elev - 0.025) / 0.125, 0.0, 1.0);
        double rain = level.getRainLevel(partial);
        double thunder = level.getThunderLevel(partial);
        double strength = t * t * (3.0 - 2.0 * t) * (1.0 - 0.78 * rain) * (1.0 - 0.70 * thunder);
        if (strength <= 1e-4) return ForwardLight.Sun.OFF;
        // Crisp balanced noon daylight (preserves sunlit concrete/ballast texture detail) -> rich golden-amber sunset
        double horizonWarm = 1.0 - Math.clamp((elev - 0.03) / 0.42, 0.0, 1.0);
        double hw = horizonWarm * horizonWarm;
        Vec dayColor = new Vec(
                1.14 + 0.68 * hw,
                1.10 - 0.14 * hw,
                1.03 - 0.64 * hw);
        Vec color = isDay ? dayColor : new Vec(0.11, 0.16, 0.27);
        return new ForwardLight.Sun(direction, color.times(strength));
    }

    private ForwardLight.Atmosphere atmosphere(ClientLevel level, float partial, RenderSettings settings) {
        float ambientScale = Math.clamp(settings.get(RenderSettings.Field.AMBIENT_BRIGHTNESS), 40, 180) / 100.0f;
        float shadowSoftness = Math.clamp(settings.get(RenderSettings.Field.SHADOW_SOFTNESS), 0, 200) / 100.0f;
        int reflQual = settings.get(RenderSettings.Field.REFLECTION_QUALITY);
        float reflScale = reflQual > 0 ? 1.0f : 0.0f;
        boolean ssrEnabled = reflQual >= 2;
        float wetEnabled = settings.get(RenderSettings.Field.WET_REFLECTIONS) != 0 ? 1.0f : 0.0f;

        if (!level.dimensionType().hasSkyLight()) {
            return new ForwardLight.Atmosphere(new Vec(0.03, 0.02, 0.02), new Vec(0.06, 0.04, 0.03),
                    new Vec(0.0, 1.0, 0.0), 0f, 0f, 0f, 0f, 0f,
                    ambientScale, shadowSoftness, reflScale, wetEnabled, ssrEnabled);
        }
        double tod = level.getTimeOfDay(partial);
        double angle = tod * (2.0 * Math.PI);
        double sunY = Math.cos(angle); // +1 noon, 0 horizon, -1 midnight
        // True continuous 3D sun direction (NEVER flips 180 deg at sunset -> smooth twilight afterglow & moonrise!)
        Vec realSunDir = new Vec(-Math.sin(angle), sunY, 0.0);
        float rain = Math.clamp(level.getRainLevel(partial), 0f, 1f);
        float thunder = Math.clamp(level.getThunderLevel(partial), 0f, 1f);
        long now = System.nanoTime();
        float dt = lastWetnessNanos == 0L ? 0.016f : Math.clamp((now - lastWetnessNanos) * 1e-9f, 0f, 0.25f);
        lastWetnessNanos = now;
        float wetTarget = Math.min(1f, rain + thunder * 0.25f);
        float wetRate = wetTarget > currentWetness ? 0.35f : 0.08f;
        currentWetness += (wetTarget - currentWetness) * Math.min(1f, dt * wetRate);

        // 4-phase C2 continuous sky interpolation: Day -> Golden Hour -> Civil/Nautical Twilight -> Deep Night
        float dayFactor = (float) Math.clamp((sunY + 0.14) / 0.32, 0.0, 1.0);
        dayFactor = dayFactor * dayFactor * (3f - 2f * dayFactor);
        float golden = (float) Math.exp(-Math.pow((sunY - 0.06) / 0.20, 2.0));
        // Twilight belt peaks right as sun dips below horizon (-0.06), fading cleanly to 0 by sunY = -0.24
        float twilight = (float) Math.exp(-Math.pow((sunY + 0.06) / 0.11, 2.0));
        float overcast = Math.clamp(rain * 0.85f + thunder * 0.25f, 0f, 1f);

        Vec noonZenith = new Vec(0.11, 0.34, 0.80);
        Vec noonHorizon = new Vec(0.52, 0.74, 0.96);
        Vec goldenZenith = new Vec(0.30, 0.34, 0.54);
        Vec goldenHorizon = new Vec(1.15, 0.62, 0.32);
        Vec twilightZenith = new Vec(0.055, 0.075, 0.175);
        Vec twilightHorizon = new Vec(0.42, 0.22, 0.26);
        Vec nightZenith = new Vec(0.008, 0.015, 0.032);
        Vec nightHorizon = new Vec(0.024, 0.038, 0.062);

        Vec baseZenith = lerpVec(nightZenith, noonZenith, dayFactor);
        Vec baseHorizon = lerpVec(nightHorizon, noonHorizon, dayFactor);
        Vec clearZenith = lerpVec(lerpVec(baseZenith, goldenZenith, golden * 0.82), twilightZenith, twilight * 0.70);
        Vec clearHorizon = lerpVec(lerpVec(baseHorizon, goldenHorizon, golden * 0.88), twilightHorizon, twilight * 0.65);

        Vec rainZenith = lerpVec(new Vec(0.018, 0.024, 0.036), new Vec(0.32, 0.38, 0.46), dayFactor);
        Vec rainHorizon = lerpVec(new Vec(0.032, 0.040, 0.054), new Vec(0.50, 0.56, 0.63), dayFactor);

        Vec skyZenith = lerpVec(clearZenith, rainZenith, overcast);
        Vec skyHorizon = lerpVec(clearHorizon, rainHorizon, overcast);
        return new ForwardLight.Atmosphere(skyZenith, skyHorizon, realSunDir, rain, currentWetness,
                (float) sunY, dayFactor, twilight,
                ambientScale, shadowSoftness, reflScale, wetEnabled, ssrEnabled);
    }

    private static Vec lerpVec(Vec a, Vec b, double t) {
        double c = Math.clamp(t, 0.0, 1.0);
        return new Vec(
                a.x() + (b.x() - a.x()) * c,
                a.y() + (b.y() - a.y()) * c,
                a.z() + (b.z() - a.z()) * c);
    }

    private static boolean hasShadowGeometry(RendererBackend.Section sec) {
        var shared = sec.sharedInstances();
        if (!shared.isEmpty()) {
            for (int i = 0, sz = shared.size(); i < sz; i++) {
                var subs = shared.get(i).mesh().submeshes();
                for (int j = 0, ssz = subs.size(); j < ssz; j++) {
                    var sub = subs.get(j);
                    if (castsShadow(sub.materialId(), sub.translucent())) return true;
                }
            }
            return false;
        }
        var subs = sec.submeshes();
        for (int i = 0, sz = subs.size(); i < sz; i++) {
            var mesh = subs.get(i);
            if (castsShadow(mesh.material(), mesh.translucent())) return true;
        }
        return false;
    }

    private static boolean isCutoutMaterial(String material) {
        return material != null && (material.equals("cutout") || material.endsWith(":cutout"));
    }

    private List<CompiledMesh> warmupModels;

    // Only called while the train scene is empty. Visible models always use the
    // normal lookup below and never wait for warmup to finish.
    void prepareResidentModels() {
        if (warmupModels == null) warmupModels = StandardGeometry.shadowWarmupModels();
        if (warmupModels.isEmpty()) return;
        long start = System.nanoTime();
        do {
            getOrPackCompiledShadowVerts(warmupModels.removeLast());
            if (System.nanoTime() - start >= 400_000L) break;
        } while (!warmupModels.isEmpty());
    }

    private PackedShadow getOrPackCompiledShadowVerts(CompiledMesh compiled) {
        PackedShadow cached = sharedCompiledShadowCache.get(compiled);
        if (cached != null) return cached;
        var writer = new ShadowWriter();
        writer.count(compiled);
        writer.allocate();
        writer.append(compiled, Pose.IDENTITY);
        PackedShadow packed = writer.finish(nextShadowGeneration++);
        sharedCompiledShadowCache.put(compiled, packed);
        return packed;
    }

    private PackedShadow getOrPackMultiInstanceShadowVerts(long group, RendererBackend.Section sec,
                                                           List<RendererBackend.SharedInstance> instances) {
        CachedSectionShadowMesh cached = dynamicSectionMeshCache.get(group);
        if (cached != null && cached.section == sec) return cached.packed;
        PackedShadow packed = sharedLayouts.get(instances);
        if (packed == null) {
            var writer = new ShadowWriter();
            for (var inst : instances) writer.count(inst.mesh());
            writer.allocate();
            for (var inst : instances) writer.append(inst.mesh(), inst.localPose());
            packed = writer.finish(nextShadowGeneration++);
            sharedLayouts.put(instances, packed);
        }
        dynamicSectionMeshCache.put(group, new CachedSectionShadowMesh(sec, packed));
        return packed;
    }

    private static boolean castsShadow(String material, boolean translucent) {
        return !translucent && !material.equals("translucent")
                && !material.endsWith(":translucent") && !material.startsWith("decal:");
    }

    /** The GPU draws opaque vertices first, then alpha-tested vertices. Most carriage
     * cells are translated instances and need no transformed Vec objects. */
    private static final class ShadowWriter {
        private int opaque, cutout, nextOpaque, nextCutout;
        private float[] vertices;
        private Pose rotation;
        private Vec offset;

        void count(CompiledMesh mesh) {
            for (var sub : mesh.submeshes()) {
                if (!castsShadow(sub.materialId(), sub.translucent())) continue;
                int count = Math.max(0, sub.end() - sub.start()) * 3;
                if (isCutoutMaterial(sub.materialId())) cutout += count;
                else opaque += count;
            }
        }

        void allocate() {
            if (opaque + cutout == 0) return;
            vertices = new float[(opaque + cutout) * GpuShadowMap.TRI_STRIDE_FLOATS];
            nextCutout = opaque * GpuShadowMap.TRI_STRIDE_FLOATS;
        }

        void append(CompiledMesh mesh, Pose local) {
            if (vertices == null) return;
            rotation = local.isLinearIdentity() ? null : local;
            offset = rotation == null ? local.translation() : Vec.ZERO;
            var triangles = mesh.triangles();
            for (var sub : mesh.submeshes()) {
                if (!castsShadow(sub.materialId(), sub.translucent())) continue;
                boolean alpha = isCutoutMaterial(sub.materialId());
                float flag = alpha ? 1f : 0f;
                int o = alpha ? nextCutout : nextOpaque;
                for (int i = sub.start(); i < sub.end(); i++) {
                    var t = triangles.get(i);
                    o = put(o, t.a(), flag);
                    o = put(o, t.b(), flag);
                    o = put(o, t.c(), flag);
                }
                if (alpha) nextCutout = o;
                else nextOpaque = o;
            }
        }

        int put(int o, CompiledMesh.Vertex vertex, float flag) {
            Vec p = rotation == null ? vertex.pos() : rotation.apply(vertex.pos());
            vertices[o++] = (float) (p.x() + offset.x());
            vertices[o++] = (float) (p.y() + offset.y());
            vertices[o++] = (float) (p.z() + offset.z());
            vertices[o++] = (float) vertex.u();
            vertices[o++] = (float) vertex.v();
            vertices[o++] = flag;
            return o;
        }

        PackedShadow finish(long generation) {
            return vertices == null ? PackedShadow.EMPTY : new PackedShadow(vertices, opaque, generation);
        }
    }

    private PackedShadow getOrPackSectionShadowVerts(long group, RendererBackend.Section sec) {
        CachedSectionShadowMesh cached = dynamicSectionMeshCache.get(group);
        if (cached != null && cached.section == sec) return cached.packed;
        PackedShadow packed = packRawShadow(sec, sec.triangles());
        dynamicSectionMeshCache.put(group, new CachedSectionShadowMesh(sec, packed));
        return packed;
    }

    private PackedShadow packRawShadow(RendererBackend.Section sec, List<Triangle> tris) {
        int count = 0;
        for (var mesh : sec.submeshes()) {
            if (!castsShadow(mesh.material(), mesh.translucent())) continue;
            count += Math.max(0, Math.min(mesh.end(), tris.size()) - mesh.start());
        }
        if (count == 0) return PackedShadow.EMPTY;
        float[] verts = new float[count * 3 * GpuShadowMap.TRI_STRIDE_FLOATS];
        int o = 0;
        for (var mesh : sec.submeshes()) {
            if (!castsShadow(mesh.material(), mesh.translucent())) continue;
            int end = Math.min(mesh.end(), tris.size());
            for (int i = mesh.start(); i < end; i++) {
                Triangle t = tris.get(i);
                o = putRawShadowVertex(verts, o, t.a());
                o = putRawShadowVertex(verts, o, t.b());
                o = putRawShadowVertex(verts, o, t.c());
            }
        }
        return new PackedShadow(verts, count * 3, nextShadowGeneration++);
    }

    private static int putRawShadowVertex(float[] vertices, int offset, Vec p) {
        vertices[offset] = (float) p.x();
        vertices[offset + 1] = (float) p.y();
        vertices[offset + 2] = (float) p.z();
        return offset + GpuShadowMap.TRI_STRIDE_FLOATS;
    }

    private void writeModelMatrix(Pose p, float[] out) {
        float[] m = linearScratch;
        p.writeLinear3x3(m);
        Vec t = p.translation();
        out[0] = m[0]; out[1] = m[1]; out[2] = m[2]; out[3] = 0;
        out[4] = m[3]; out[5] = m[4]; out[6] = m[5]; out[7] = 0;
        out[8] = m[6]; out[9] = m[7]; out[10] = m[8]; out[11] = 0;
        out[12] = (float) t.x(); out[13] = (float) t.y(); out[14] = (float) t.z(); out[15] = 1;
    }
}
