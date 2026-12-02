package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.*;
import dev.hexie.renderer.mc.*;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.sable.ShipSpace;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.common.Tags;

/**
 * Per-section incrementally cached terrain VoxelShape casters (16x16x16 section cache so placing/breaking
 * a light only rescans ONE section in ~0.2ms instead of 228k blocks!), full multi-light emitter extraction
 * (up to 128 individual lights, zero 4x4x4 light deletion, zero emitter self-occlusion), and cached
 * exact world-space triangles for static carriage shells, custom-cut windows, and moving Create trains.
 */
final class WorldCasters {
    private static final int MAX_FORWARD_LAMPS = 1024;
    private static final int MAX_BOXES = 65536;
    private static final int MAX_TRIANGLES = 196608;
    private static final int SECTION_RADIUS_XZ = 8; // 17x17 chunks = 272x272 blocks (covers full 256x96x256 3D light grid!)
    private static final int SECTION_RADIUS_Y = 3;  // 7 sections = 112 blocks tall
    private static final int MAX_NEW_SECTIONS_PER_FRAME = 20;

    private static final int STRIP_CLUSTER_SPAN = 2;

    private record StripEmitter(BlockState state, int lx, int ly, int lz, int wx, int wy, int wz,
                                int emission, boolean isCeilingRoof, double ceilingY) {}

    private static final class StripCluster {
        final BlockState state;
        final Block block;
        final int ly, wy;
        final boolean isCeilingRoof;
        final long idPos;
        int minLx, maxLx, minLz, maxLz;
        int repLx, repLz;
        int maxEmission;
        double sumX, sumY, sumZ;
        int count;
        final List<StripEmitter> members = new ArrayList<>(4);

        StripCluster(StripEmitter first) {
            this.state = first.state;
            this.block = first.state.getBlock();
            this.ly = first.ly;
            this.wy = first.wy;
            this.isCeilingRoof = first.isCeilingRoof;
            this.idPos = BlockPos.asLong(first.wx, first.wy, first.wz);
            this.minLx = this.maxLx = this.repLx = first.lx;
            this.minLz = this.maxLz = this.repLz = first.lz;
            this.maxEmission = first.emission;
            add(first);
        }

        void add(StripEmitter e) {
            if (e.lx < minLx) minLx = e.lx;
            if (e.lx > maxLx) maxLx = e.lx;
            if (e.lz < minLz) minLz = e.lz;
            if (e.lz > maxLz) maxLz = e.lz;
            if (e.emission > maxEmission) maxEmission = e.emission;
            sumX += e.wx + 0.5;
            sumY += e.wy + (e.isCeilingRoof ? e.ceilingY : 0.5);
            sumZ += e.wz + 0.5;
            count++;
            members.add(e);
        }
    }

    private record CachedSection(int secX, int secY, int secZ,
                                 List<ForwardLight.Box> boxes,
                                 List<ForwardLight.Lamp> emitters,
                                 List<ForwardLight.CasterTri> extraTris) {
        static CachedSection empty(int sx, int sy, int sz) {
            return new CachedSection(sx, sy, sz, List.of(), List.of(), List.of());
        }
    }

    private record PackedShadow(float[] verts, int opaqueVertCount) {
        static final PackedShadow EMPTY = new PackedShadow(new float[0], 0);
    }
    private record CachedSectionShadowMesh(long revision, PackedShadow packed) {}

    private final GpuShadowMap shadowMap = new GpuShadowMap();
    private final Map<Long, CachedSection> sectionCache = new HashMap<>();
    private final Map<Long, CachedSectionShadowMesh> dynamicSectionMeshCache = new HashMap<>();
    private final Map<CompiledMesh, PackedShadow> sharedCompiledShadowCache = new WeakHashMap<>();
    private final Set<Long> dirtySections = new HashSet<>();
    private List<ForwardLight.Box> cachedBoxes = List.of();
    private List<GpuShadowMap.GeometryRange> cachedBoxRanges = List.of();
    private long cachedBoxSignature = Long.MIN_VALUE;
    private List<ForwardLight.Lamp> emitters = List.of(), nearest = List.of();
    private List<ForwardLight.CasterTri> terrainExtraTris = List.of();
    private List<GpuShadowMap.GeometryRange> terrainExtraTriRanges = List.of();
    private List<ForwardLight.CasterTri> cachedStaticTris = List.of();
    private List<GpuShadowMap.GeometryRange> cachedStaticTriRanges = List.of();
    private Vec rankedCenter;
    private long cachedTriSignature = Long.MIN_VALUE;
    private ClientLevel previous;
    private int lastCenterSecX = Integer.MIN_VALUE, lastCenterSecY = Integer.MIN_VALUE, lastCenterSecZ = Integer.MIN_VALUE;
    private long lastSectionRevision = Long.MIN_VALUE;
    private long lastMemoryBytes;

    void dispose() {
        shadowMap.dispose();
        sectionCache.clear();
        dynamicSectionMeshCache.clear();
        sharedCompiledShadowCache.clear();
        dirtySections.clear();
        cachedBoxes = List.of();
        cachedBoxRanges = List.of();
        cachedStaticTris = List.of();
        cachedStaticTriRanges = List.of();
        terrainExtraTris = List.of();
        terrainExtraTriRanges = List.of();
        emitters = List.of();
        nearest = List.of();
        cachedBoxSignature = Long.MIN_VALUE;
        cachedTriSignature = Long.MIN_VALUE;
        previous = null;
    }

    void prepare(ClientLevel level, RendererBackend.Snapshot scene, WorldLightVolume volume,
                 RenderSettings settings, boolean sable, int rayBudget) {
        if (level == null) {
            ForwardLight.clear();
            return;
        }
        int maxActive = Math.min(MAX_FORWARD_LAMPS, settings.get(RenderSettings.Field.ACTIVE_LIGHTS));
        if (maxActive <= 0) {
            ForwardLight.clear();
            return;
        }

        var mc = Minecraft.getInstance();
        Vec focus = Vec.ZERO;
        if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null && mc.gameRenderer.getMainCamera().isInitialized()) {
            var cp = mc.gameRenderer.getMainCamera().getPosition();
            focus = new Vec(cp.x, cp.y, cp.z);
        } else if (mc != null && mc.player != null) {
            var pp = mc.player.position();
            focus = new Vec(pp.x, pp.y, pp.z);
        }

        long memoryBytes = (long) settings.get(RenderSettings.Field.MEMORY_MIB) << 20;
        int boxLimit = (int) Math.min(MAX_BOXES, Math.max(1024L, memoryBytes / 64));

        int centerSecX = (int) Math.floor(focus.x()) >> 4;
        int centerSecY = Math.clamp((int) Math.floor(focus.y()) >> 4, level.getMinSection(), level.getMaxSection() - 1);
        int centerSecZ = (int) Math.floor(focus.z()) >> 4;

        boolean levelChanged = level != previous || memoryBytes != lastMemoryBytes;
        if (levelChanged) {
            sectionCache.clear();
            dynamicSectionMeshCache.clear();
            dirtySections.clear();
            previous = level;
            lastMemoryBytes = memoryBytes;
            lastCenterSecX = Integer.MIN_VALUE;
            cachedTriSignature = Long.MIN_VALUE;
        }

        dirtySections.clear();
        ClientRenderState.drainDirtyCasterSections(dirtySections);
        boolean windowChanged = centerSecX != lastCenterSecX || centerSecY != lastCenterSecY || centerSecZ != lastCenterSecZ;
        boolean revBumpedWithoutDirty = lastSectionRevision != ClientRenderState.sectionRevision && dirtySections.isEmpty();

        if (windowChanged) {
            lastCenterSecX = centerSecX;
            lastCenterSecY = centerSecY;
            lastCenterSecZ = centerSecZ;
            int minX = (centerSecX - SECTION_RADIUS_XZ) << 4;
            int minY = Math.max(level.getMinBuildHeight(), (centerSecY - SECTION_RADIUS_Y) << 4);
            int minZ = (centerSecZ - SECTION_RADIUS_XZ) << 4;
            int maxX = ((centerSecX + SECTION_RADIUS_XZ) << 4) + 15;
            int maxY = Math.min(level.getMaxBuildHeight() - 1, ((centerSecY + SECTION_RADIUS_Y) << 4) + 15);
            int maxZ = ((centerSecZ + SECTION_RADIUS_XZ) << 4) + 15;
            volume.trackCasters(new Vec(minX, minY, minZ), new Vec(maxX, maxY, maxZ));
        }

        boolean cacheChanged = levelChanged || windowChanged;
        if (!dirtySections.isEmpty()) {
            for (long key : dirtySections) {
                if (sectionCache.remove(key) != null) cacheChanged = true;
            }
        } else if (revBumpedWithoutDirty) {
            // e.g. custom-window edit listener bumped sectionRevision directly: refresh only center 3x3x3 sections
            for (int sx = centerSecX - 1; sx <= centerSecX + 1; sx++) {
                for (int sy = centerSecY - 1; sy <= centerSecY + 1; sy++) {
                    for (int sz = centerSecZ - 1; sz <= centerSecZ + 1; sz++) {
                        sectionCache.remove(ClientRenderState.packSectionKey(sx, sy, sz));
                    }
                }
            }
            cacheChanged = true;
        }
        lastSectionRevision = ClientRenderState.sectionRevision;

        int minSecY = Math.max(level.getMinSection(), centerSecY - SECTION_RADIUS_Y);
        int maxSecY = Math.min(level.getMaxSection() - 1, centerSecY + SECTION_RADIUS_Y);

        // Scan ONLY missing or dirty 16x16x16 sections (rate-limited when flying fast so chunk streaming never stutters!)
        int scannedThisFrame = 0;
        for (int radius = 0; radius <= SECTION_RADIUS_XZ && scannedThisFrame < MAX_NEW_SECTIONS_PER_FRAME; radius++) {
            for (int sx = centerSecX - radius; sx <= centerSecX + radius && scannedThisFrame < MAX_NEW_SECTIONS_PER_FRAME; sx++) {
                for (int sz = centerSecZ - radius; sz <= centerSecZ + radius && scannedThisFrame < MAX_NEW_SECTIONS_PER_FRAME; sz++) {
                    if (radius > 0 && Math.abs(sx - centerSecX) != radius && Math.abs(sz - centerSecZ) != radius) continue;
                    if (!level.hasChunk(sx, sz)) continue;
                    LevelChunkSection[] sections = level.getChunk(sx, sz).getSections();
                    for (int sy = minSecY; sy <= maxSecY; sy++) {
                        long key = ClientRenderState.packSectionKey(sx, sy, sz);
                        if (sectionCache.containsKey(key)) continue;
                        int idx = level.getSectionIndexFromSectionY(sy);
                        LevelChunkSection sec = (idx >= 0 && idx < sections.length) ? sections[idx] : null;
                        CachedSection built = scanSection(level, sec, sx, sy, sz);
                        sectionCache.put(key, built);
                        cacheChanged = true;
                        scannedThisFrame++;
                        if (scannedThisFrame >= MAX_NEW_SECTIONS_PER_FRAME) break;
                    }
                }
            }
        }

        // Evict sections far outside the active window
        if (windowChanged && sectionCache.size() > 2600) {
            sectionCache.entrySet().removeIf(e -> {
                CachedSection s = e.getValue();
                return Math.abs(s.secX - centerSecX) > SECTION_RADIUS_XZ + 1
                        || Math.abs(s.secY - centerSecY) > SECTION_RADIUS_Y + 1
                        || Math.abs(s.secZ - centerSecZ) > SECTION_RADIUS_XZ + 1;
            });
        }

        if (cacheChanged) {
            ClientRenderState.timings.terrainScans++;
            // Order active sections nearest-first so near shadow geometry & emitters always get highest priority!
            var activeSections = new ArrayList<CachedSection>(256);
            for (int sx = centerSecX - SECTION_RADIUS_XZ; sx <= centerSecX + SECTION_RADIUS_XZ; sx++) {
                for (int sz = centerSecZ - SECTION_RADIUS_XZ; sz <= centerSecZ + SECTION_RADIUS_XZ; sz++) {
                    for (int sy = minSecY; sy <= maxSecY; sy++) {
                        CachedSection cs = sectionCache.get(ClientRenderState.packSectionKey(sx, sy, sz));
                        if (cs != null && (!cs.boxes.isEmpty() || !cs.emitters.isEmpty() || !cs.extraTris.isEmpty())) {
                            activeSections.add(cs);
                        }
                    }
                }
            }
            final double fx = focus.x(), fy = focus.y(), fz = focus.z();
            activeSections.sort(Comparator.comparingDouble(s -> {
                double dx = (s.secX << 4) + 8 - fx;
                double dy = (s.secY << 4) + 8 - fy;
                double dz = (s.secZ << 4) + 8 - fz;
                return dx * dx + dy * dy + dz * dz;
            }));

            var allBoxes = new ArrayList<ForwardLight.Box>(2048);
            var allBoxRanges = new ArrayList<GpuShadowMap.GeometryRange>(activeSections.size());
            var allEmitters = new ArrayList<ForwardLight.Lamp>(64);
            var allExtraTris = new ArrayList<ForwardLight.CasterTri>(128);
            var allExtraTriRanges = new ArrayList<GpuShadowMap.GeometryRange>(64);
            for (var cs : activeSections) {
                float sx0 = cs.secX << 4, sy0 = cs.secY << 4, sz0 = cs.secZ << 4;
                if (!cs.boxes.isEmpty() && allBoxes.size() < boxLimit) {
                    int first = allBoxes.size();
                    int take = Math.min(cs.boxes.size(), boxLimit - first);
                    for (int i = 0; i < take; i++) allBoxes.add(cs.boxes.get(i));
                    if (take > 0) {
                        allBoxRanges.add(new GpuShadowMap.GeometryRange(
                                first, take, sx0, sy0, sz0, sx0 + 16f, sy0 + 16f, sz0 + 16f));
                    }
                }
                allEmitters.addAll(cs.emitters);
                if (!cs.extraTris.isEmpty() && allExtraTris.size() < MAX_TRIANGLES) {
                    int firstTri = allExtraTris.size();
                    int take = Math.min(cs.extraTris.size(), MAX_TRIANGLES - firstTri);
                    for (int i = 0; i < take; i++) allExtraTris.add(cs.extraTris.get(i));
                    if (take > 0) {
                        // Pad extra-tri section AABB by 1 block for overhanging custom block models (e.g. ceiling/roof trim)
                        allExtraTriRanges.add(new GpuShadowMap.GeometryRange(
                                firstTri * 3, take * 3,
                                sx0 - 1f, sy0 - 1f, sz0 - 1f, sx0 + 17f, sy0 + 17f, sz0 + 17f));
                    }
                }
            }
            cachedBoxes = allBoxes.isEmpty() ? List.of() : List.copyOf(allBoxes);
            cachedBoxRanges = allBoxRanges.isEmpty() ? List.of() : List.copyOf(allBoxRanges);
            cachedBoxSignature++;
            emitters = allEmitters.isEmpty() ? List.of() : List.copyOf(allEmitters);
            boolean extraChanged = allExtraTris.size() != terrainExtraTris.size() || !allExtraTris.equals(terrainExtraTris);
            if (extraChanged) {
                terrainExtraTris = allExtraTris.isEmpty() ? List.of() : List.copyOf(allExtraTris);
                terrainExtraTriRanges = allExtraTriRanges.isEmpty() ? List.of() : List.copyOf(allExtraTriRanges);
                cachedTriSignature = Long.MIN_VALUE;
            }
            rankedCenter = null;
        }

        var dynamicMeshes = new ArrayList<ClientRenderState.DynamicShadowMesh>();
        var dynamicLamps = new ArrayList<ForwardLight.Lamp>();
        float partial = scene != null ? scene.frame().partialTick() : 0.0f;
        ClientRenderState.collectDynamicShadowMeshes(level, focus, partial, dynamicMeshes, dynamicLamps);

        var lamps = new ArrayList<ForwardLight.Lamp>();
        if (scene != null) {
            for (var l : scene.frame().lights()) {
                if (!l.enabled() || l.intensity() <= 0 || l.support(64) != LightState.Support.SUPPORTED) continue;
                var ownerPose = scene.world().get(l.attachment());
                if (ownerPose == null) continue;
                Vec pos = ownerPose.apply(l.localPosition());
                lamps.add(new ForwardLight.Lamp(pos, l));
                if (lamps.size() >= maxActive) break;
            }
        }
        lamps.addAll(dynamicLamps);
        var sun = daylight(level, partial);

        if (lamps.size() < maxActive && !emitters.isEmpty()) {
            Vec quantizedFocus = new Vec(Math.floor(focus.x() / 4.0) * 4.0, Math.floor(focus.y() / 4.0) * 4.0, Math.floor(focus.z() / 4.0) * 4.0);
            if (!quantizedFocus.equals(rankedCenter)) {
                record Candidate(ForwardLight.Lamp lamp, double d2) {}
                nearest = emitters.stream().map(l -> {
                    Vec d = l.position().minus(quantizedFocus);
                    return new Candidate(l, d.dot(d));
                }).sorted(Comparator.comparingDouble(Candidate::d2))
                        .limit(MAX_FORWARD_LAMPS).map(Candidate::lamp).toList();
                rankedCenter = quantizedFocus;
            }
            lamps.addAll(nearest.subList(0, Math.min(nearest.size(), maxActive - lamps.size())));
        }
        if (lamps.size() > 1) {
            final Vec lampFocus = focus;
            lamps.sort(Comparator.comparingDouble(l -> {
                Vec d = l.position().minus(lampFocus);
                return d.dot(d);
            }));
        }

        double winMinX = (centerSecX - SECTION_RADIUS_XZ) << 4;
        double winMinY = minSecY << 4;
        double winMinZ = (centerSecZ - SECTION_RADIUS_XZ) << 4;
        double winMaxX = ((centerSecX + SECTION_RADIUS_XZ + 1) << 4);
        double winMaxY = ((maxSecY + 1) << 4);
        double winMaxZ = ((centerSecZ + SECTION_RADIUS_XZ + 1) << 4);

        boolean hasSections = scene != null && !scene.sections().isEmpty();
        if (hasSections || !terrainExtraTris.isEmpty()) {
            long triSig = 17L;
            triSig = triSig * 31L + terrainExtraTris.size();
            if (!terrainExtraTris.isEmpty()) {
                triSig = triSig * 31L + terrainExtraTris.getFirst().triangle().id();
                triSig = triSig * 31L + terrainExtraTris.getLast().triangle().id();
            }
            record SectionCand(long group, RendererBackend.Section section, Pose pose, AABB box, double dist2) {}
            var cands = new ArrayList<SectionCand>();
            var focusVec3 = new Vec3(focus.x(), focus.y(), focus.z());
            if (hasSections) {
                if (!dynamicSectionMeshCache.isEmpty()) {
                    dynamicSectionMeshCache.keySet().removeIf(gid -> !scene.sections().containsKey(gid));
                }
                for (var entry : scene.sections().entrySet()) {
                    long group = entry.getKey();
                    var pose = scene.world().get(group);
                    if (pose == null) continue;
                    var sec = entry.getValue();
                    boolean isStaticWorld = sec.revision().host() instanceof StructureRevision.SurfaceHostId.World
                            && pose.x() == 0.0 && pose.y() == 0.0 && pose.z() == 0.0
                            && pose.translation().equals(Vec.ZERO)
                            && !scene.deformed().containsKey(group);
                    AABB box = volume.groupBounds(scene, group);
                    if (box != null && (box.maxX < winMinX || box.minX > winMaxX
                            || box.maxY < winMinY || box.minY > winMaxY
                            || box.maxZ < winMinZ || box.minZ > winMaxZ)) {
                        continue;
                    }
                    if (!isStaticWorld && !scene.deformed().containsKey(group)) {
                        // Submit moving carriages / dynamic groups / shared high-poly models directly as GPU-transformed
                        // DynamicShadowMesh! Single-instance doors share 1 VBO by CompiledMesh identity; multi-panel
                        // rigid carriages batch into 1 VBO + 1 AABB per carriage (20x fewer shadow draws & AABB checks!).
                        var sharedInsts = sec.sharedInstances();
                        if (sharedInsts.size() == 1) {
                            var inst = sharedInsts.getFirst();
                            CompiledMesh cm = inst.mesh();
                            PackedShadow ps = getOrPackCompiledShadowVerts(cm);
                            if (ps.verts().length >= GpuShadowMap.TRI_STRIDE_FLOATS * 3) {
                                long sharedKey = 0x48455853_00000000L ^ (((long) System.identityHashCode(cm)) & 0xFFFFFFFFL);
                                Pose instPose = inst.localPose().equals(Pose.IDENTITY) ? pose : pose.compose(inst.localPose());
                                dynamicMeshes.add(new ClientRenderState.DynamicShadowMesh(
                                        sharedKey, 1L, ps.verts(), poseToColumnMajorMat4(instPose),
                                        GpuShadowMap.TRI_STRIDE_FLOATS, ps.opaqueVertCount()));
                            }
                            continue;
                        }
                        if (sharedInsts.size() > 1) {
                            PackedShadow ps = getOrPackMultiInstanceShadowVerts(group, sec, sharedInsts);
                            if (ps.verts().length >= GpuShadowMap.TRI_STRIDE_FLOATS * 3) {
                                dynamicMeshes.add(new ClientRenderState.DynamicShadowMesh(
                                        0x48455849_00000000L ^ group,
                                        sec.revision().revision(),
                                        ps.verts(),
                                        poseToColumnMajorMat4(pose),
                                        GpuShadowMap.TRI_STRIDE_FLOATS,
                                        ps.opaqueVertCount()));
                            }
                            continue;
                        }
                        CompiledMesh compiled = sec.compiled();
                        if (compiled != null && !compiled.isEmpty() && compiled.triangles().size() == sec.triangles().size()) {
                            PackedShadow ps = getOrPackCompiledShadowVerts(compiled);
                            if (ps.verts().length >= GpuShadowMap.TRI_STRIDE_FLOATS * 3) {
                                long sharedKey = 0x48455853_00000000L ^ (((long) System.identityHashCode(compiled)) & 0xFFFFFFFFL);
                                dynamicMeshes.add(new ClientRenderState.DynamicShadowMesh(
                                        sharedKey, 1L, ps.verts(), poseToColumnMajorMat4(pose),
                                        GpuShadowMap.TRI_STRIDE_FLOATS, ps.opaqueVertCount()));
                            }
                        } else {
                            PackedShadow ps = getOrPackSectionShadowVerts(group, sec, scene);
                            if (ps.verts().length >= GpuShadowMap.TRI_STRIDE_FLOATS * 3) {
                                dynamicMeshes.add(new ClientRenderState.DynamicShadowMesh(
                                        0x48455849_00000000L ^ group,
                                        sec.revision().revision(),
                                        ps.verts(),
                                        poseToColumnMajorMat4(pose),
                                        GpuShadowMap.TRI_STRIDE_FLOATS,
                                        ps.opaqueVertCount()));
                            }
                        }
                        continue;
                    }
                    double d2 = box == null ? 0.0 : box.distanceToSqr(focusVec3);
                    cands.add(new SectionCand(group, sec, pose, box, d2));
                    triSig = triSig * 31L + group;
                    triSig = triSig * 31L + sec.revision().revision();
                    if (!isStaticWorld) {
                        triSig = triSig * 31L + pose.hashCode();
                    }
                }
            }
            if (triSig != cachedTriSignature) {
                cands.sort(Comparator.comparingDouble(SectionCand::dist2));
                var triangles = new ArrayList<ForwardLight.CasterTri>(Math.min(MAX_TRIANGLES, terrainExtraTris.size() + 256));
                var triRangesOut = new ArrayList<GpuShadowMap.GeometryRange>(terrainExtraTriRanges.size() + cands.size());
                for (var et : terrainExtraTris) {
                    if (triangles.size() >= MAX_TRIANGLES) break;
                    triangles.add(et);
                }
                int extraVertLimit = triangles.size() * 3;
                for (var r : terrainExtraTriRanges) {
                    if (r.first() >= extraVertLimit) break;
                    int cnt = Math.min(r.count(), extraVertLimit - r.first());
                    if (cnt > 0) {
                        triRangesOut.add(new GpuShadowMap.GeometryRange(
                                r.first(), cnt, r.minX(), r.minY(), r.minZ(), r.maxX(), r.maxY(), r.maxZ()));
                    }
                }
                for (var cand : cands) {
                    var sharedInsts = cand.section.sharedInstances();
                    int groupFirstTri = triangles.size();
                    double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
                    double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
                    if (!sharedInsts.isEmpty() && !scene.deformed().containsKey(cand.group)) {
                        long triIdBase = cand.group << 20;
                        long seq = 0;
                        for (var inst : sharedInsts) {
                            CompiledMesh cm = inst.mesh();
                            Pose instPose = inst.localPose().equals(Pose.IDENTITY) ? cand.pose : cand.pose.compose(inst.localPose());
                            var cmTris = cm.triangles();
                            for (var sub : cm.submeshes()) {
                                if (sub.translucent() || sub.materialId().equals("translucent")
                                        || sub.materialId().endsWith(":translucent") || sub.materialId().startsWith("decal:")) {
                                    continue;
                                }
                                boolean cutout = isCutoutMaterial(sub.materialId());
                                int mode = cutout ? 1 : 0;
                                for (int i = sub.start(); i < sub.end(); i++) {
                                    if (triangles.size() >= MAX_TRIANGLES) break;
                                    var ct = cmTris.get(i);
                                    Vec wa = instPose.apply(ct.a().pos());
                                    Vec wb = instPose.apply(ct.b().pos());
                                    Vec wc = instPose.apply(ct.c().pos());
                                    Triangle wt = new Triangle(triIdBase + (seq++), wa, wb, wc);
                                    if (cutout) {
                                        triangles.add(new ForwardLight.CasterTri(wt, mode,
                                                (float) ct.a().u(), (float) ct.a().v(),
                                                (float) ct.b().u(), (float) ct.b().v(),
                                                (float) ct.c().u(), (float) ct.c().v()));
                                    } else {
                                        triangles.add(new ForwardLight.CasterTri(wt, 0));
                                    }
                                    if (cand.box == null) {
                                        Vec lo = wt.low(), hi = wt.high();
                                        if (lo.x() < minX) minX = lo.x(); if (hi.x() > maxX) maxX = hi.x();
                                        if (lo.y() < minY) minY = lo.y(); if (hi.y() > maxY) maxY = hi.y();
                                        if (lo.z() < minZ) minZ = lo.z(); if (hi.z() > maxZ) maxZ = hi.z();
                                    }
                                }
                                if (triangles.size() >= MAX_TRIANGLES) break;
                            }
                            if (triangles.size() >= MAX_TRIANGLES) break;
                        }
                    } else {
                        var tris = scene.triangles(cand.group);
                        CompiledMesh compiled = cand.section.compiled();
                        boolean useCompiledUv = compiled != null && !compiled.isEmpty() && compiled.triangles().size() == tris.size();
                        for (var mesh : cand.section.submeshes()) {
                            if (mesh.translucent() || mesh.material().equals("translucent")
                                    || mesh.material().endsWith(":translucent") || mesh.material().startsWith("decal:")) {
                                continue;
                            }
                            boolean cutout = isCutoutMaterial(mesh.material());
                            int mode = cutout ? 1 : 0;
                            for (int i = mesh.start(); i < mesh.end(); i++) {
                                if (triangles.size() >= MAX_TRIANGLES) break;
                                Triangle wt = tris.get(i).transform(cand.pose);
                                if (useCompiledUv && cutout) {
                                    var ct = compiled.triangles().get(i);
                                    triangles.add(new ForwardLight.CasterTri(wt, mode,
                                            (float) ct.a().u(), (float) ct.a().v(),
                                            (float) ct.b().u(), (float) ct.b().v(),
                                            (float) ct.c().u(), (float) ct.c().v()));
                                } else {
                                    triangles.add(new ForwardLight.CasterTri(wt, 0));
                                }
                                if (cand.box == null) {
                                    Vec lo = wt.low(), hi = wt.high();
                                    if (lo.x() < minX) minX = lo.x(); if (hi.x() > maxX) maxX = hi.x();
                                    if (lo.y() < minY) minY = lo.y(); if (hi.y() > maxY) maxY = hi.y();
                                    if (lo.z() < minZ) minZ = lo.z(); if (hi.z() > maxZ) maxZ = hi.z();
                                }
                            }
                            if (triangles.size() >= MAX_TRIANGLES) break;
                        }
                    }
                    int added = triangles.size() - groupFirstTri;
                    if (added > 0) {
                        if (cand.box != null) {
                            triRangesOut.add(new GpuShadowMap.GeometryRange(
                                    groupFirstTri * 3, added * 3,
                                    (float) cand.box.minX, (float) cand.box.minY, (float) cand.box.minZ,
                                    (float) cand.box.maxX, (float) cand.box.maxY, (float) cand.box.maxZ));
                        } else {
                            triRangesOut.add(new GpuShadowMap.GeometryRange(
                                    groupFirstTri * 3, added * 3,
                                    (float) minX, (float) minY, (float) minZ,
                                    (float) maxX, (float) maxY, (float) maxZ));
                        }
                    }
                    if (triangles.size() >= MAX_TRIANGLES) break;
                }
                cachedStaticTris = triangles.isEmpty() ? List.of() : List.copyOf(triangles);
                cachedStaticTriRanges = triRangesOut.isEmpty() ? List.of() : List.copyOf(triRangesOut);
                cachedTriSignature = triSig;
            }
        } else {
            cachedStaticTris = List.of();
            cachedStaticTriRanges = List.of();
        }

        List<ForwardLight.Box> renderBoxes = cachedBoxes;
        List<GpuShadowMap.GeometryRange> renderBoxRanges = cachedBoxRanges;
        long boxSig = cachedBoxSignature;
        if (sable && scene != null) {
            var shipBoxes = new ArrayList<ForwardLight.Box>();
            Vec center = new Vec((winMinX + winMaxX) * 0.5, (winMinY + winMaxY) * 0.5, (winMinZ + winMaxZ) * 0.5);
            if (ShipSpace.appendCasters(level, center, 128.0, scene.frame().partialTick(), shipBoxes,
                    Math.max(0, boxLimit - cachedBoxes.size())) && !shipBoxes.isEmpty()) {
                var combined = new ArrayList<ForwardLight.Box>(cachedBoxes.size() + shipBoxes.size());
                combined.addAll(cachedBoxes);
                combined.addAll(shipBoxes);
                var combinedRanges = new ArrayList<GpuShadowMap.GeometryRange>(cachedBoxRanges.size() + 1);
                combinedRanges.addAll(cachedBoxRanges);
                double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
                double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
                for (var sb : shipBoxes) {
                    if (sb.low().x() < minX) minX = sb.low().x(); if (sb.high().x() > maxX) maxX = sb.high().x();
                    if (sb.low().y() < minY) minY = sb.low().y(); if (sb.high().y() > maxY) maxY = sb.high().y();
                    if (sb.low().z() < minZ) minZ = sb.low().z(); if (sb.high().z() > maxZ) maxZ = sb.high().z();
                }
                combinedRanges.add(new GpuShadowMap.GeometryRange(
                        cachedBoxes.size(), shipBoxes.size(),
                        (float) minX, (float) minY, (float) minZ,
                        (float) maxX, (float) maxY, (float) maxZ));
                renderBoxes = combined;
                renderBoxRanges = combinedRanges;
                boxSig = boxSig * 31L + shipBoxes.hashCode();
            }
        }

        // 1. Render Pure-Geometry Sun Shadow Map + 512-Lamp Clustered Point-Light Cubemap Atlas (strictly <= MAP_FACES!)
        shadowMap.render(focus, settings, sun, renderBoxes, renderBoxRanges, boxSig,
                cachedStaticTris, cachedStaticTriRanges, cachedTriSignature, dynamicMeshes, lamps);

        // 2. Publish GPU shadow textures & 3D spatial light grid to all 4 forward receivers (Sodium, StandardGeometry, Flywheel, Sable)
        boolean pointValid = shadowMap.isPointValid();
        ForwardLight.publishGpuLighting(
                sun,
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
                lamps,
                shadowMap.boxCount() * 12 + shadowMap.staticTriCount()
        );
    }

    /** Scans a single 16x16x16 chunk section (~0.2ms): extracts all emitters, greedy-merged opaque boxes, and partial boxes. */
    private static CachedSection scanSection(ClientLevel level, LevelChunkSection section, int secX, int secY, int secZ) {
        if (section == null || section.hasOnlyAir()) return CachedSection.empty(secX, secY, secZ);
        int x0 = secX << 4, y0 = secY << 4, z0 = secZ << 4;
        boolean[] occ = new boolean[4096];
        var partial = new ArrayList<ForwardLight.Box>();
        var emittersOut = new ArrayList<ForwardLight.Lamp>();
        var stripEmitters = new ArrayList<StripEmitter>();
        var extraTris = new ArrayList<ForwardLight.CasterTri>();
        var cell = new BlockPos.MutableBlockPos();
        boolean anyFull = false;

        for (int ly = 0; ly < 16; ly++) {
            int wy = y0 + ly;
            for (int lz = 0; lz < 16; lz++) {
                int wz = z0 + lz;
                int row = (ly * 16 + lz) * 16;
                for (int lx = 0; lx < 16; lx++) {
                    BlockState state = section.getBlockState(lx, ly, lz);
                    if (state.isAir()) continue;
                    int wx = x0 + lx;
                    int emission = state.getLightEmission(level, cell.set(wx, wy, wz));
                    if (emission > 0) {
                        double ceilingY = ClientRenderState.ceilingEmitterOffsetY(state);
                        boolean isCeilingRoof = !Double.isNaN(ceilingY);
                        Block b = state.getBlock();
                        if (b instanceof TorchBlock || b instanceof LanternBlock) {
                            emittersOut.add(makeEmitter(state, cell, emission, isCeilingRoof, ceilingY));
                        } else {
                            stripEmitters.add(new StripEmitter(state, lx, ly, lz, wx, wy, wz, emission, isCeilingRoof, ceilingY));
                        }
                        if (!isCeilingRoof) continue;
                    }
                    if (collectCaster(level, state, cell, wx, wy, wz, partial, extraTris)) {
                        occ[row + lx] = true;
                        anyFull = true;
                    }
                }
            }
        }
        if (!stripEmitters.isEmpty()) {
            // Wall-safe 4x1x4 same-BlockState strip clustering: merges continuous same-side ceiling/wall strips
            // while keeping opposing left/right ceiling shelves directly above their own side windows!
            var clusters = new ArrayList<StripCluster>();
            for (var e : stripEmitters) {
                StripCluster target = null;
                Block eb = e.state.getBlock();
                for (var cl : clusters) {
                    if (cl.ly != e.ly || !cl.state.equals(e.state) || cl.isCeilingRoof != e.isCeilingRoof) continue;
                    if (Math.max(cl.maxLx, e.lx) - Math.min(cl.minLx, e.lx) >= STRIP_CLUSTER_SPAN) continue;
                    if (Math.max(cl.maxLz, e.lz) - Math.min(cl.minLz, e.lz) >= STRIP_CLUSTER_SPAN) continue;
                    if (isSectionLineBlocked(section, eb, e.ly, cl.repLx, cl.repLz, e.lx, e.lz)) continue;
                    target = cl;
                    break;
                }
                if (target != null) target.add(e);
                else clusters.add(new StripCluster(e));
            }
            for (var cl : clusters) {
                double inv = 1.0 / cl.count;
                double cx = cl.sumX * inv, cy = cl.sumY * inv, cz = cl.sumZ * inv;
                int clx = (int) Math.floor(cx) - x0;
                int clz = (int) Math.floor(cz) - z0;
                if (clx < 0 || clx >= 16 || clz < 0 || clz >= 16
                        || isSectionCellSolidBlocker(section.getBlockState(clx, cl.ly, clz), cl.block)) {
                    StripEmitter best = cl.members.getFirst();
                    double bestD2 = Double.POSITIVE_INFINITY;
                    for (var m : cl.members) {
                        double dx = (m.wx + 0.5) - cx, dz = (m.wz + 0.5) - cz;
                        double d2 = dx * dx + dz * dz;
                        if (d2 < bestD2) { bestD2 = d2; best = m; }
                    }
                    cx = best.wx + 0.5;
                    cy = best.wy + (best.isCeilingRoof ? best.ceilingY : 0.5);
                    cz = best.wz + 0.5;
                }
                double boost = Math.min(1.28, 1.0 + 0.09 * (cl.count - 1));
                emittersOut.add(makeClusteredEmitter(cl.state, cl.idPos,
                        new Vec(cx, cy, cz), cl.maxEmission, cl.isCeilingRoof, boost));
            }
        }

        var boxes = new ArrayList<ForwardLight.Box>();
        if (anyFull) {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        if (!occ[(y * 16 + z) * 16 + x]) continue;
                        int wx = 1;
                        while (x + wx < 16 && wx < 4 && occ[(y * 16 + z) * 16 + x + wx]) wx++;
                        int wz = 1;
                        outerZ:
                        while (z + wz < 16 && wz < 4) {
                            int r = (y * 16 + z + wz) * 16 + x;
                            for (int dx = 0; dx < wx; dx++) if (!occ[r + dx]) break outerZ;
                            wz++;
                        }
                        int wy = 1;
                        outerY:
                        while (y + wy < 16 && wy < 4) {
                            for (int dz = 0; dz < wz; dz++) {
                                int r = ((y + wy) * 16 + z + dz) * 16 + x;
                                for (int dx = 0; dx < wx; dx++) if (!occ[r + dx]) break outerY;
                            }
                            wy++;
                        }
                        for (int dy = 0; dy < wy; dy++) {
                            for (int dz = 0; dz < wz; dz++) {
                                int r = ((y + dy) * 16 + z + dz) * 16 + x;
                                for (int dx = 0; dx < wx; dx++) occ[r + dx] = false;
                            }
                        }
                        boxes.add(new ForwardLight.Box(
                                new Vec(x0 + x, y0 + y, z0 + z),
                                new Vec(x0 + x + wx, y0 + y + wy, z0 + z + wz)));
                    }
                }
            }
        }
        if (!partial.isEmpty()) {
            boxes.addAll(partial.size() <= 48 ? mergeExactBoxes(partial) : partial);
        }
        return new CachedSection(
                secX, secY, secZ,
                boxes.isEmpty() ? List.of() : List.copyOf(boxes),
                emittersOut.isEmpty() ? List.of() : List.copyOf(emittersOut),
                extraTris.isEmpty() ? List.of() : List.copyOf(extraTris));
    }

    private static boolean isSectionCellSolidBlocker(BlockState st, Block emitterBlock) {
        if (st == null || st.isAir() || st.getBlock() == emitterBlock) return false;
        return st.canOcclude() || st.blocksMotion();
    }

    private static boolean isSectionLineBlocked(LevelChunkSection section, Block emitterBlock, int ly,
                                                int x0, int z0, int x1, int z1) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(z1 - z0));
        if (steps <= 1) return false;
        for (int i = 1; i < steps; i++) {
            int ix = (int) Math.round(x0 + (x1 - x0) * (i / (double) steps));
            int iz = (int) Math.round(z0 + (z1 - z0) * (i / (double) steps));
            if (isSectionCellSolidBlocker(section.getBlockState(ix, ly, iz), emitterBlock)) return true;
        }
        return false;
    }

    private static ForwardLight.Sun daylight(ClientLevel level, float partial) {
        if (!level.dimensionType().hasSkyLight()) return ForwardLight.Sun.OFF;
        double tod = Math.floor(level.getTimeOfDay(partial) * 2400.0) / 2400.0;
        double angle = tod * (2 * Math.PI);
        double y = Math.cos(angle), sign = y >= 0 ? 1 : -1;
        // Match Minecraft's actual visible sky sun/moon direction exactly (no sideways shadow drift vs sky sun!).
        Vec direction = new Vec(-sign * Math.sin(angle), Math.abs(y), 0);
        double t = Math.clamp((direction.y() - .04) / .24, 0, 1);
        double rain = Math.floor(level.getRainLevel(partial) * 20.0) / 20.0;
        double thunder = Math.floor(level.getThunderLevel(partial) * 20.0) / 20.0;
        double strength = t * t * (3 - 2 * t) * (1 - .75 * rain) * (1 - .75 * thunder);
        if (strength == 0) return ForwardLight.Sun.OFF;
        // Rich warm golden sunlight (warming naturally toward sunset/sunrise) and cool silver-blue moonlight
        double horizonWarm = 1.0 - Math.clamp((direction.y() - 0.12) / 0.45, 0.0, 1.0);
        Vec dayColor = new Vec(
                1.48 + 0.30 * horizonWarm,
                1.34 - 0.25 * horizonWarm,
                1.12 - 0.45 * horizonWarm);
        Vec color = sign > 0 ? dayColor : new Vec(.14, .20, .34);
        return new ForwardLight.Sun(direction, color.times(strength));
    }

    private static ForwardLight.Lamp makeEmitter(BlockState state, BlockPos pos, int emission, boolean isCeilingRoof, double ceilingY) {
        double x = pos.getX() + .5, y = pos.getY() + .5, z = pos.getZ() + .5;
        if (state.getBlock() instanceof TorchBlock) {
            if (state.hasProperty(WallTorchBlock.FACING)) {
                var face = state.getValue(WallTorchBlock.FACING);
                x -= .27 * face.getStepX();
                z -= .27 * face.getStepZ();
                y = pos.getY() + .92;
            } else y = pos.getY() + .7;
        } else if (state.getBlock() instanceof LanternBlock) {
            y = pos.getY() + (state.getValue(LanternBlock.HANGING) ? .4375 : .3125);
        } else if (isCeilingRoof) {
            y = pos.getY() + ceilingY;
        }
        return makeClusteredEmitter(state, pos.asLong(), new Vec(x, y, z), emission, isCeilingRoof, 1.0);
    }

    private static ForwardLight.Lamp makeClusteredEmitter(BlockState state, long lightId, Vec pos, int emission,
                                                          boolean isCeilingRoof, double intensityBoost) {
        Vec color;
        if (state.is(Blocks.SOUL_TORCH) || state.is(Blocks.SOUL_WALL_TORCH) || state.is(Blocks.SOUL_LANTERN)
                || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.SOUL_FIRE)) color = new Vec(.22, .72, 1);
        else if (state.is(Blocks.SEA_LANTERN) || state.is(Blocks.END_ROD) || state.is(Blocks.BEACON)) color = new Vec(.78, .91, 1);
        else if (state.is(Blocks.REDSTONE_TORCH) || state.is(Blocks.REDSTONE_WALL_TORCH)) color = new Vec(1, .16, .07);
        else if (isCeilingRoof) color = new Vec(1.0, 0.94, 0.84);
        else color = new Vec(1, .64, .30);
        var source = new LightState(lightId, 0, 0, Vec.ZERO, color, 2.8 * intensityBoost * emission / 15.0, emission,
                true, LightState.LightKind.POINT, 0, 0);
        return new ForwardLight.Lamp(pos, source, ForwardLight.TARGET_ALL | (isCeilingRoof ? ForwardLight.TARGET_CEILING_DOWN : 0));
    }

    /** Append partial shapes and flag full cubes for the 16x16x16 greedy merge, accurately transmitting light through
     * glass, panes, invisible multi-block proxies, StaticShell carriage parts, and custom-cut windows. */
    private static boolean collectCaster(ClientLevel level, BlockState state, BlockPos.MutableBlockPos cell,
                                         int x, int y, int z, List<ForwardLight.Box> partial,
                                         List<ForwardLight.CasterTri> extraTris) {
        if (state.getRenderShape() == RenderShape.INVISIBLE) return false;
        if (ClientRenderState.skipVoxelBox(level, x, y, z, state)) {
            if (extraTris.size() < MAX_TRIANGLES) {
                ClientRenderState.appendExtraCasterTriangles(level, x, y, z, state, extraTris);
            }
            return false;
        }
        if (state.is(Blocks.IRON_BARS)) {
            appendIronBars(state, x, y, z, partial);
            return false;
        }
        if (!state.getFluidState().isEmpty() || state.getBlock() instanceof LeavesBlock) return false;
        if (state.getBlock() instanceof StainedGlassPaneBlock || state.is(Blocks.GLASS_PANE)
                || state.is(Tags.Blocks.GLASS_PANES)) {
            return false;
        }
        cell.set(x, y, z);
        if (state.getBlock() instanceof HalfTransparentBlock || state.is(Tags.Blocks.GLASS_BLOCKS)) {
            if (state.getLightBlock(level, cell) < 15) return false;
        }
        VoxelShape shape;
        if (state.canOcclude()) {
            shape = state.getOcclusionShape(level, cell);
            if (shape.isEmpty()) shape = state.getShape(level, cell);
        } else {
            if (state.getBlock() instanceof IronBarsBlock) {
                appendShape(state, state.getShape(level, cell), x, y, z, partial);
                return false;
            }
            if (!state.blocksMotion() && state.getVisualShape(level, cell, CollisionContext.empty()).isEmpty()) return false;
            shape = state.getShape(level, cell);
        }
        if (Block.isShapeFullBlock(shape)) return true;
        appendShape(state, shape, x, y, z, partial);
        return false;
    }

    /** Exact perforated metal-bar sub-boxes matching Minecraft's 16x16 iron_bars.png texture. */
    private static void appendIronBars(BlockState state, int wx, int wy, int wz, List<ForwardLight.Box> out) {
        final double P = 1.0 / 16.0;
        out.add(new ForwardLight.Box(new Vec(wx + 7 * P, wy, wz + 7 * P), new Vec(wx + 9 * P, wy + 1, wz + 9 * P)));
        if (state.getValue(CrossCollisionBlock.NORTH)) {
            out.add(new ForwardLight.Box(new Vec(wx + 7 * P, wy, wz + 2 * P), new Vec(wx + 9 * P, wy + 1, wz + 4 * P)));
            out.add(new ForwardLight.Box(new Vec(wx + 7 * P, wy + 12 * P, wz + 2 * P), new Vec(wx + 9 * P, wy + 14 * P, wz + 7 * P)));
            out.add(new ForwardLight.Box(new Vec(wx + 7 * P, wy + 7 * P, wz), new Vec(wx + 9 * P, wy + 9 * P, wz + 4 * P)));
        }
        if (state.getValue(CrossCollisionBlock.SOUTH)) {
            out.add(new ForwardLight.Box(new Vec(wx + 7 * P, wy, wz + 12 * P), new Vec(wx + 9 * P, wy + 1, wz + 14 * P)));
            out.add(new ForwardLight.Box(new Vec(wx + 7 * P, wy + 2 * P, wz + 9 * P), new Vec(wx + 9 * P, wy + 4 * P, wz + 14 * P)));
            out.add(new ForwardLight.Box(new Vec(wx + 7 * P, wy + 7 * P, wz + 12 * P), new Vec(wx + 9 * P, wy + 9 * P, wz + 1)));
        }
        if (state.getValue(CrossCollisionBlock.WEST)) {
            out.add(new ForwardLight.Box(new Vec(wx + 2 * P, wy, wz + 7 * P), new Vec(wx + 4 * P, wy + 1, wz + 9 * P)));
            out.add(new ForwardLight.Box(new Vec(wx + 2 * P, wy + 12 * P, wz + 7 * P), new Vec(wx + 7 * P, wy + 14 * P, wz + 9 * P)));
            out.add(new ForwardLight.Box(new Vec(wx, wy + 7 * P, wz + 7 * P), new Vec(wx + 4 * P, wy + 9 * P, wz + 9 * P)));
        }
        if (state.getValue(CrossCollisionBlock.EAST)) {
            out.add(new ForwardLight.Box(new Vec(wx + 12 * P, wy, wz + 7 * P), new Vec(wx + 14 * P, wy + 1, wz + 9 * P)));
            out.add(new ForwardLight.Box(new Vec(wx + 9 * P, wy + 2 * P, wz + 7 * P), new Vec(wx + 14 * P, wy + 4 * P, wz + 9 * P)));
            out.add(new ForwardLight.Box(new Vec(wx + 12 * P, wy + 7 * P, wz + 7 * P), new Vec(wx + 1, wy + 9 * P, wz + 9 * P)));
        }
    }

    private static boolean isFlatGroundCover(Block block) {
        return block instanceof CarpetBlock || block instanceof BaseRailBlock || block instanceof SnowLayerBlock
                || block instanceof BasePressurePlateBlock || block instanceof RedStoneWireBlock
                || block instanceof DiodeBlock;
    }

    private static void appendShape(BlockState state, VoxelShape shape, int wx, int wy, int wz, List<ForwardLight.Box> out) {
        if (shape.isEmpty()) return;
        boolean skipThinFloor = isFlatGroundCover(state.getBlock());
        for (AABB aabb : shape.toAabbs()) {
            // Skip paper-thin flat ground decorations (rails, carpets, snow layers <= 2px) while preserving thin carriage roof plates!
            if (aabb.getXsize() <= 1e-6 || aabb.getYsize() <= 1e-6 || aabb.getZsize() <= 1e-6) continue;
            if (skipThinFloor && aabb.minY <= 1e-4 && aabb.maxY <= 0.13) continue;
            out.add(new ForwardLight.Box(
                    new Vec(wx + aabb.minX, wy + aabb.minY, wz + aabb.minZ),
                    new Vec(wx + aabb.maxX, wy + aabb.maxY, wz + aabb.maxZ)));
        }
    }

    /** Exact merge of AABBs sharing two axes identically and touching/overlapping on the third. */
    private static List<ForwardLight.Box> mergeExactBoxes(List<ForwardLight.Box> input) {
        var list = new ArrayList<ForwardLight.Box>(new LinkedHashSet<>(input));
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < list.size(); i++) {
                var a = list.get(i);
                for (int j = i + 1; j < list.size(); j++) {
                    var b = list.get(j);
                    ForwardLight.Box merged = tryMerge(a, b);
                    if (merged != null) {
                        list.set(i, merged);
                        list.remove(j);
                        a = merged;
                        j--;
                        changed = true;
                    }
                }
            }
        }
        return list;
    }

    private static boolean eq(double a, double b) { return Math.abs(a - b) <= 1e-9; }

    private static ForwardLight.Box tryMerge(ForwardLight.Box a, ForwardLight.Box b) {
        boolean sameX = eq(a.low().x(), b.low().x()) && eq(a.high().x(), b.high().x());
        boolean sameY = eq(a.low().y(), b.low().y()) && eq(a.high().y(), b.high().y());
        boolean sameZ = eq(a.low().z(), b.low().z()) && eq(a.high().z(), b.high().z());
        if (sameX && sameY && a.low().z() <= b.high().z() + 1e-9 && b.low().z() <= a.high().z() + 1e-9)
            return new ForwardLight.Box(Vec.min(a.low(), b.low()), Vec.max(a.high(), b.high()));
        if (sameX && sameZ && a.low().y() <= b.high().y() + 1e-9 && b.low().y() <= a.high().y() + 1e-9)
            return new ForwardLight.Box(Vec.min(a.low(), b.low()), Vec.max(a.high(), b.high()));
        if (sameY && sameZ && a.low().x() <= b.high().x() + 1e-9 && b.low().x() <= a.high().x() + 1e-9)
            return new ForwardLight.Box(Vec.min(a.low(), b.low()), Vec.max(a.high(), b.high()));
        return null;
    }

    private static boolean isCutoutMaterial(String material) {
        return material != null && (material.equals("cutout") || material.endsWith(":cutout"));
    }

    private PackedShadow getOrPackCompiledShadowVerts(CompiledMesh compiled) {
        PackedShadow cached = sharedCompiledShadowCache.get(compiled);
        if (cached != null) return cached;
        var tris = compiled.triangles();
        int opaqueTris = 0, cutoutTris = 0;
        for (var sub : compiled.submeshes()) {
            if (sub.translucent() || sub.materialId().equals("translucent")
                    || sub.materialId().endsWith(":translucent") || sub.materialId().startsWith("decal:")) {
                continue;
            }
            int cnt = Math.max(0, sub.end() - sub.start());
            if (isCutoutMaterial(sub.materialId())) cutoutTris += cnt;
            else opaqueTris += cnt;
        }
        int totalTris = opaqueTris + cutoutTris;
        if (totalTris == 0) {
            sharedCompiledShadowCache.put(compiled, PackedShadow.EMPTY);
            return PackedShadow.EMPTY;
        }
        float[] verts = new float[totalTris * 3 * GpuShadowMap.TRI_STRIDE_FLOATS];
        int opCursor = 0;
        int cutCursor = opaqueTris * 3 * GpuShadowMap.TRI_STRIDE_FLOATS;
        for (var sub : compiled.submeshes()) {
            if (sub.translucent() || sub.materialId().equals("translucent")
                    || sub.materialId().endsWith(":translucent") || sub.materialId().startsWith("decal:")) {
                continue;
            }
            boolean isCut = isCutoutMaterial(sub.materialId());
            float cut = isCut ? 1.0f : 0.0f;
            int o = isCut ? cutCursor : opCursor;
            for (int i = sub.start(); i < sub.end(); i++) {
                var t = tris.get(i);
                var va = t.a(); var vb = t.b(); var vc = t.c();
                verts[o++] = (float) va.pos().x(); verts[o++] = (float) va.pos().y(); verts[o++] = (float) va.pos().z();
                verts[o++] = (float) va.u();       verts[o++] = (float) va.v();       verts[o++] = cut;
                verts[o++] = (float) vb.pos().x(); verts[o++] = (float) vb.pos().y(); verts[o++] = (float) vb.pos().z();
                verts[o++] = (float) vb.u();       verts[o++] = (float) vb.v();       verts[o++] = cut;
                verts[o++] = (float) vc.pos().x(); verts[o++] = (float) vc.pos().y(); verts[o++] = (float) vc.pos().z();
                verts[o++] = (float) vc.u();       verts[o++] = (float) vc.v();       verts[o++] = cut;
            }
            if (isCut) cutCursor = o;
            else opCursor = o;
        }
        PackedShadow result = new PackedShadow(verts, opaqueTris * 3);
        sharedCompiledShadowCache.put(compiled, result);
        return result;
    }

    private PackedShadow getOrPackMultiInstanceShadowVerts(long group, RendererBackend.Section sec,
                                                           List<RendererBackend.SharedInstance> instances) {
        long rev = sec.revision().revision();
        CachedSectionShadowMesh cached = dynamicSectionMeshCache.get(group);
        if (cached != null && cached.revision() == rev) {
            return cached.packed();
        }
        int opaqueTris = 0, cutoutTris = 0;
        for (var inst : instances) {
            for (var sub : inst.mesh().submeshes()) {
                if (sub.translucent() || sub.materialId().equals("translucent")
                        || sub.materialId().endsWith(":translucent") || sub.materialId().startsWith("decal:")) {
                    continue;
                }
                int cnt = Math.max(0, sub.end() - sub.start());
                if (isCutoutMaterial(sub.materialId())) cutoutTris += cnt;
                else opaqueTris += cnt;
            }
        }
        int totalTris = opaqueTris + cutoutTris;
        if (totalTris == 0) {
            dynamicSectionMeshCache.put(group, new CachedSectionShadowMesh(rev, PackedShadow.EMPTY));
            return PackedShadow.EMPTY;
        }
        float[] verts = new float[totalTris * 3 * GpuShadowMap.TRI_STRIDE_FLOATS];
        int opCursor = 0;
        int cutCursor = opaqueTris * 3 * GpuShadowMap.TRI_STRIDE_FLOATS;
        for (var inst : instances) {
            var tris = inst.mesh().triangles();
            Pose lp = inst.localPose();
            boolean identity = lp == Pose.IDENTITY || (lp.x() == 0.0 && lp.y() == 0.0 && lp.z() == 0.0 && lp.translation().equals(Vec.ZERO));
            boolean transOnly = !identity && lp.x() == 0.0 && lp.y() == 0.0 && lp.z() == 0.0;
            double tx = lp.translation().x(), ty = lp.translation().y(), tz = lp.translation().z();
            for (var sub : inst.mesh().submeshes()) {
                if (sub.translucent() || sub.materialId().equals("translucent")
                        || sub.materialId().endsWith(":translucent") || sub.materialId().startsWith("decal:")) {
                    continue;
                }
                boolean isCut = isCutoutMaterial(sub.materialId());
                float cut = isCut ? 1.0f : 0.0f;
                int o = isCut ? cutCursor : opCursor;
                for (int i = sub.start(); i < sub.end(); i++) {
                    var t = tris.get(i);
                    var va = t.a(); var vb = t.b(); var vc = t.c();
                    Vec pa = identity ? va.pos() : (transOnly ? new Vec(va.pos().x() + tx, va.pos().y() + ty, va.pos().z() + tz) : lp.apply(va.pos()));
                    Vec pb = identity ? vb.pos() : (transOnly ? new Vec(vb.pos().x() + tx, vb.pos().y() + ty, vb.pos().z() + tz) : lp.apply(vb.pos()));
                    Vec pc = identity ? vc.pos() : (transOnly ? new Vec(vc.pos().x() + tx, vc.pos().y() + ty, vc.pos().z() + tz) : lp.apply(vc.pos()));
                    verts[o++] = (float) pa.x(); verts[o++] = (float) pa.y(); verts[o++] = (float) pa.z();
                    verts[o++] = (float) va.u(); verts[o++] = (float) va.v(); verts[o++] = cut;
                    verts[o++] = (float) pb.x(); verts[o++] = (float) pb.y(); verts[o++] = (float) pb.z();
                    verts[o++] = (float) vb.u(); verts[o++] = (float) vb.v(); verts[o++] = cut;
                    verts[o++] = (float) pc.x(); verts[o++] = (float) pc.y(); verts[o++] = (float) pc.z();
                    verts[o++] = (float) vc.u(); verts[o++] = (float) vc.v(); verts[o++] = cut;
                }
                if (isCut) cutCursor = o;
                else opCursor = o;
            }
        }
        PackedShadow packed = new PackedShadow(verts, opaqueTris * 3);
        dynamicSectionMeshCache.put(group, new CachedSectionShadowMesh(rev, packed));
        return packed;
    }

    private PackedShadow getOrPackSectionShadowVerts(long group, RendererBackend.Section sec, RendererBackend.Snapshot scene) {
        long rev = sec.revision().revision();
        CachedSectionShadowMesh cached = dynamicSectionMeshCache.get(group);
        if (cached != null && cached.revision() == rev) {
            return cached.packed();
        }
        var tris = scene.triangles(group);
        int opaqueCount = 0;
        for (var mesh : sec.submeshes()) {
            if (mesh.translucent() || mesh.material().equals("translucent")
                    || mesh.material().endsWith(":translucent") || mesh.material().startsWith("decal:")) {
                continue;
            }
            opaqueCount += Math.max(0, mesh.end() - mesh.start());
        }
        if (opaqueCount == 0) {
            dynamicSectionMeshCache.put(group, new CachedSectionShadowMesh(rev, PackedShadow.EMPTY));
            return PackedShadow.EMPTY;
        }
        float[] verts = new float[opaqueCount * 3 * GpuShadowMap.TRI_STRIDE_FLOATS];
        int o = 0;
        for (var mesh : sec.submeshes()) {
            if (mesh.translucent() || mesh.material().equals("translucent")
                    || mesh.material().endsWith(":translucent") || mesh.material().startsWith("decal:")) {
                continue;
            }
            for (int i = mesh.start(); i < mesh.end(); i++) {
                Triangle t = tris.get(i);
                Vec a = t.a(), b = t.b(), c = t.c();
                verts[o++] = (float) a.x(); verts[o++] = (float) a.y(); verts[o++] = (float) a.z();
                verts[o++] = 0f;            verts[o++] = 0f;            verts[o++] = 0f;
                verts[o++] = (float) b.x(); verts[o++] = (float) b.y(); verts[o++] = (float) b.z();
                verts[o++] = 0f;            verts[o++] = 0f;            verts[o++] = 0f;
                verts[o++] = (float) c.x(); verts[o++] = (float) c.y(); verts[o++] = (float) c.z();
                verts[o++] = 0f;            verts[o++] = 0f;            verts[o++] = 0f;
            }
        }
        if (o != verts.length) verts = Arrays.copyOf(verts, o);
        PackedShadow packed = new PackedShadow(verts, verts.length / GpuShadowMap.TRI_STRIDE_FLOATS);
        dynamicSectionMeshCache.put(group, new CachedSectionShadowMesh(rev, packed));
        return packed;
    }

    private static float[] poseToColumnMajorMat4(Pose p) {
        double x = p.x(), y = p.y(), z = p.z(), w = p.w();
        double xx = x * x, yy = y * y, zz = z * z;
        double xy = x * y, xz = x * z, yz = y * z;
        double xw = x * w, yw = y * w, zw = z * w;
        Vec t = p.translation();
        return new float[]{
                (float) (1.0 - 2.0 * (yy + zz)), (float) (2.0 * (xy + zw)),       (float) (2.0 * (xz - yw)),       0f,
                (float) (2.0 * (xy - zw)),       (float) (1.0 - 2.0 * (xx + zz)), (float) (2.0 * (yz + xw)),       0f,
                (float) (2.0 * (xz + yw)),       (float) (2.0 * (yz - xw)),       (float) (1.0 - 2.0 * (xx + yy)), 0f,
                (float) t.x(),                   (float) t.y(),                   (float) t.z(),                   1f
        };
    }
}
