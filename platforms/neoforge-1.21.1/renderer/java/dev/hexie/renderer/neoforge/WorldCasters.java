package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.*;
import dev.hexie.renderer.mc.*;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.sable.ShipSpace;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.MultiPartBakedModel;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.client.resources.model.WeightedBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.AzaleaBlock;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.PinkPetalsBlock;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.WaterlilyBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.common.Tags;

/**
 * Per-section incrementally cached terrain shadow geometry:
 * - Greedy-merged opaque full cubes (instanced boxes) for fast terrain occlusion
 * - Exact BakedModel opaque & alpha-tested cutout triangles for ALL non-full / cutout vanilla & modded blocks
 *   (leaves, iron bars, copper grates, stairs, slabs, fences, walls, doors, trapdoors, chains, lanterns,
 *   Create tracks/girders/signals/copycats, FramedBlocks slopes/arches, HeXie signals/catenary/windows!)
 * - Cached exact world-space & GPU-instanced triangles for static carriage shells and moving Create trains
 * - Full multi-light emitter extraction & Photon-style atmospheric daylight/weather computation.
 */
final class WorldCasters {
    private static final int MAX_FORWARD_LAMPS = 1024;
    private static final int MAX_BOXES = 65536;
    private static final int MAX_OPAQUE_TRIS = 393216;
    private static final int MAX_CUTOUT_TRIS = 196608;
    private static final int TRI_FLOATS = 3 * GpuShadowMap.TRI_STRIDE_FLOATS; // 18 floats per triangle
    private static final int SECTION_RADIUS_XZ = 8; // 17x17 chunks = 272x272 blocks (matches 128-block sun shadow + 256x96x256 light grid!)
    private static final int SECTION_RADIUS_Y = 3;  // 7 sections = 112 blocks tall
    private static final int MAX_NEW_SECTIONS_PER_FRAME = 20;
    private static final int MAX_NEW_SECTIONS_FAST_MOVE = 24;
    private static final long MAX_SCAN_BUDGET_NS = 1_500_000L;      // Smooth 1.5ms/frame when stationary
    private static final long MAX_SCAN_BUDGET_FAST_NS = 1_200_000L; // Bounded 1.2ms/frame budget even at 200-350 km/h
    private static final long REPACK_THROTTLE_NS = 90_000_000L;
    private static final long REPACK_THROTTLE_FAST_NS = 60_000_000L;
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final float[] EMPTY_FLOATS = new float[0];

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

    private static final class FloatBuf {
        float[] data;
        int size;

        FloatBuf(int initial) {
            this.data = initial > 0 ? new float[initial] : EMPTY_FLOATS;
        }

        void ensure(int add) {
            int need = size + add;
            if (need <= data.length) return;
            int cap = Math.max(need, Math.max(288, data.length * 2));
            data = Arrays.copyOf(data, cap);
        }

        void pushTri(float ax, float ay, float az, float ua, float va,
                     float bx, float by, float bz, float ub, float vb,
                     float cx, float cy, float cz, float uc, float vc, float cutFlag) {
            ensure(TRI_FLOATS);
            int o = size;
            float[] d = data;
            d[o++] = ax; d[o++] = ay; d[o++] = az; d[o++] = ua; d[o++] = va; d[o++] = cutFlag;
            d[o++] = bx; d[o++] = by; d[o++] = bz; d[o++] = ub; d[o++] = vb; d[o++] = cutFlag;
            d[o++] = cx; d[o++] = cy; d[o++] = cz; d[o++] = uc; d[o++] = vc; d[o++] = cutFlag;
            size = o;
        }

        void appendTranslated(float[] local, float tx, float ty, float tz) {
            if (local == null || local.length == 0) return;
            ensure(local.length);
            float[] d = data;
            int o = size;
            for (int i = 0; i < local.length; i += 6) {
                d[o++] = local[i] + tx;
                d[o++] = local[i + 1] + ty;
                d[o++] = local[i + 2] + tz;
                d[o++] = local[i + 3];
                d[o++] = local[i + 4];
                d[o++] = local[i + 5];
            }
            size = o;
        }

        void appendRaw(float[] src, int len) {
            if (src == null || len <= 0) return;
            ensure(len);
            System.arraycopy(src, 0, data, size, len);
            size += len;
        }

        float[] toArray() {
            return size == 0 ? EMPTY_FLOATS : (size == data.length ? data : Arrays.copyOf(data, size));
        }
    }

    /** Cached local-space shadow triangles per BlockState for static JSON/multipart/weighted models (0..5 = Direction, 6 = uncullable). */
    private static final class CachedBlockModel {
        static final CachedBlockModel EMPTY = new CachedBlockModel(new float[7][], new float[7][], true, false);
        static final CachedBlockModel TRANSLUCENT = new CachedBlockModel(new float[7][], new float[7][], true, true);
        final float[][] opaque;
        final float[][] cutout;
        final boolean empty;
        final boolean skipFallback;

        CachedBlockModel(float[][] opaque, float[][] cutout, boolean empty, boolean skipFallback) {
            this.opaque = opaque;
            this.cutout = cutout;
            this.empty = empty;
            this.skipFallback = skipFallback;
        }
    }

    private record CachedSection(int secX, int secY, int secZ,
                                 List<ForwardLight.Box> boxes,
                                 List<ForwardLight.Lamp> emitters,
                                 float[] opaqueVerts,
                                 float[] cutoutVerts,
                                 long contentHash) {
        static CachedSection empty(int sx, int sy, int sz) {
            return new CachedSection(sx, sy, sz, List.of(), List.of(), EMPTY_FLOATS, EMPTY_FLOATS, 0L);
        }

        boolean hasShadowGeometry() {
            return !boxes.isEmpty() || !emitters.isEmpty() || opaqueVerts.length > 0 || cutoutVerts.length > 0;
        }
    }

    private static long hashSectionContent(List<ForwardLight.Box> boxes, List<ForwardLight.Lamp> emitters,
                                           float[] op, float[] cut) {
        if (boxes.isEmpty() && emitters.isEmpty() && op.length == 0 && cut.length == 0) return 0L;
        long h = 1469598103934665603L;
        h = (h ^ boxes.size()) * 1099511628211L;
        for (int i = 0, n = boxes.size(); i < n; i++) {
            var b = boxes.get(i);
            h = (h ^ Double.doubleToLongBits(b.low().x())) * 1099511628211L;
            h = (h ^ Double.doubleToLongBits(b.low().y())) * 1099511628211L;
            h = (h ^ Double.doubleToLongBits(b.low().z())) * 1099511628211L;
            h = (h ^ Double.doubleToLongBits(b.high().x())) * 1099511628211L;
            h = (h ^ Double.doubleToLongBits(b.high().y())) * 1099511628211L;
            h = (h ^ Double.doubleToLongBits(b.high().z())) * 1099511628211L;
        }
        h = (h ^ emitters.size()) * 1099511628211L;
        for (int i = 0, n = emitters.size(); i < n; i++) {
            var e = emitters.get(i);
            h = (h ^ e.source().lightId()) * 1099511628211L;
            h = (h ^ Double.doubleToLongBits(e.source().intensity())) * 1099511628211L;
        }
        h = (h ^ op.length) * 1099511628211L;
        for (int i = 0; i < op.length; i += 3) {
            h = (h ^ Float.floatToRawIntBits(op[i])) * 1099511628211L;
        }
        h = (h ^ cut.length) * 1099511628211L;
        for (int i = 0; i < cut.length; i += 3) {
            h = (h ^ Float.floatToRawIntBits(cut[i])) * 1099511628211L;
        }
        return h == 0L ? 1L : h;
    }

    private record PackedShadow(float[] verts, int opaqueVertCount) {
        static final PackedShadow EMPTY = new PackedShadow(new float[0], 0);
    }
    private record CachedSectionShadowMesh(long revision, PackedShadow packed) {}
    private record CachedDynamicGroup(RendererBackend.Section section, Pose pose, ClientRenderState.DynamicShadowMesh mesh) {}
    private record StaticSectionCand(long group, RendererBackend.Section section, Pose pose, AABB box) {}
    private static boolean isFixedWorldGroup(long groupId) {
        int prefix = (int) (groupId >>> 32);
        return prefix == 0x48585300   // StaticShellSections
                || prefix == 0x48584F80 // DoorGroups settled world chunks
                || prefix == 0x48585080 // CouplerGroups settled world chunks
                || prefix == 0x48584D00 // MarkingGroups world chunks
                || prefix == 0x4858434E // ConsoleGroups world chunks
                || prefix == 0x48584400 // DecalGroups world decals
                || prefix == 0x48584300 // CutGroups world cuts
                || prefix == 0x48584600;// FreePlaceGroups world items
    }

    private static final class DynamicGroupRef {
        final Long boxedGroup;
        final long group;
        final RendererBackend.Section section;
        final boolean fixedWorldPose;
        Pose lastPose;
        boolean hasPose;
        double px, py, pz;
        boolean lastInWindow;
        ClientRenderState.DynamicShadowMesh lastMesh;
        boolean shadowResolved;
        PackedShadow cachedPacked;
        long cachedMeshKey;
        long cachedContentRev;
        Pose singleInstLocalPose;
        final float[] pooledMat4 = new float[16];
        ClientRenderState.DynamicShadowMesh pooledMesh;

        DynamicGroupRef(Long boxedGroup, long group, RendererBackend.Section section) {
            this.boxedGroup = boxedGroup;
            this.group = group;
            this.section = section;
            this.fixedWorldPose = section.revision().fixedWorldPose()
                    || (section.revision().host() instanceof StructureRevision.SurfaceHostId.World
                        && isFixedWorldGroup(group));
        }

        boolean matchesPose(Pose p) {
            if (p == lastPose) return true;
            if (!hasPose || lastPose == null || p == null) return false;
            Vec t = p.translation();
            if (t.x() == px && t.y() == py && t.z() == pz && p.linearEquals(lastPose)) {
                lastPose = p;
                return true;
            }
            return false;
        }

        void cachePose(Pose p, boolean inWindow, ClientRenderState.DynamicShadowMesh mesh) {
            Vec t = p.translation();
            this.lastPose = p;
            this.hasPose = true;
            this.px = t.x(); this.py = t.y(); this.pz = t.z();
            this.lastInWindow = inWindow;
            this.lastMesh = mesh;
        }
    }

    private final float[] linearScratch = new float[9];

    private final GpuShadowMap shadowMap = new GpuShadowMap();
    private final Map<Long, CachedSection> sectionCache = new HashMap<>();
    private final Map<BlockState, CachedBlockModel> blockModelCache = new IdentityHashMap<>(512);
    private final Map<Long, CachedSectionShadowMesh> dynamicSectionMeshCache = new HashMap<>();
    private final Map<Long, PackedShadow> sharedMultiInstanceShadowCache = new HashMap<>(64);
    private final Map<Long, CachedDynamicGroup> dynamicGroupPoseCache = new HashMap<>();
    private long lastPrunedDynSectionsVer = Long.MIN_VALUE;
    private long cachedPartSecVer = Long.MIN_VALUE;
    private int cachedPartSecX = Integer.MIN_VALUE, cachedPartSecY = Integer.MIN_VALUE, cachedPartSecZ = Integer.MIN_VALUE;
    private int cachedPartWorldSize = -1;
    private boolean cachedPartHadDeformed;
    private long cachedStaticWorldTriSig = 17L;
    private final ArrayList<StaticSectionCand> cachedStaticWorldCands = new ArrayList<>(256);
    private final ArrayList<DynamicGroupRef> cachedDynamicGroupRefs = new ArrayList<>(64);
    private final ArrayList<ClientRenderState.DynamicShadowMesh> dynamicMeshesScratch = new ArrayList<>(64);
    private final ArrayList<ForwardLight.Lamp> dynamicLampsScratch = new ArrayList<>(64);
    private final ArrayList<ForwardLight.Lamp> lampsScratch = new ArrayList<>(128);
    private final Map<CompiledMesh, PackedShadow> sharedCompiledShadowCache = new WeakHashMap<>();
    private final Set<Long> dirtySections = new HashSet<>();
    private final Set<Long> pendingDirtySections = new HashSet<>();
    private final List<double[]> accumulatedDirtyBounds = new ArrayList<>();
    private boolean pendingRepack;
    private boolean pendingGlobalStaticDirty;
    private long lastRepackNanos;
    private final FloatBuf repackOpaqueBuf = new FloatBuf(4096);
    private final FloatBuf repackCutoutBuf = new FloatBuf(4096);
    private final FloatBuf combinedOpaqueBuf = new FloatBuf(4096);
    private final FloatBuf combinedCutoutBuf = new FloatBuf(4096);
    private List<ForwardLight.Box> cachedBoxes = List.of();
    private List<GpuShadowMap.GeometryRange> cachedBoxRanges = List.of();
    private long cachedBoxSignature = Long.MIN_VALUE;
    private List<ForwardLight.Lamp> emitters = List.of(), nearest = List.of();
    private float[] terrainOpaqueVerts = EMPTY_FLOATS;
    private int terrainOpaqueFloats;
    private float[] terrainCutoutVerts = EMPTY_FLOATS;
    private int terrainCutoutFloats;
    private List<GpuShadowMap.GeometryRange> terrainOpaqueRanges = List.of();
    private List<GpuShadowMap.GeometryRange> terrainCutoutRanges = List.of();
    private long terrainTriRevision = 1L;
    private GpuShadowMap.PackedStaticTris cachedStaticTris = GpuShadowMap.PackedStaticTris.EMPTY;
    private Vec rankedCenter;
    private long cachedTriSignature = Long.MIN_VALUE;
    private ClientLevel previous;
    private int lastCenterSecX = Integer.MIN_VALUE, lastCenterSecY = Integer.MIN_VALUE, lastCenterSecZ = Integer.MIN_VALUE;
    private long lastSectionRevision = Long.MIN_VALUE;
    private boolean windowFullyScanned;
    private int unloadedRetryCountdown;
    private long lastMemoryBytes;
    private boolean lastExactBlockShapes = true;
    private record CachedDeformedShadow(List<Triangle> trisRef, long rev, PackedShadow packed) {}
    private final Map<Long, CachedDeformedShadow> deformedShadowCache = new HashMap<>();
    private long nextDeformedShadowRev = 1L;
    private float currentWetness;
    private long lastWetnessNanos;
    private double lastCamX, lastCamZ;
    private long lastCamNs;
    private double smoothVelX, smoothVelZ;
    private boolean hasLastCam;

    void dispose() {
        shadowMap.dispose();
        sectionCache.clear();
        blockModelCache.clear();
        dynamicSectionMeshCache.clear();
        sharedMultiInstanceShadowCache.clear();
        deformedShadowCache.clear();
        dynamicGroupPoseCache.clear();
        hasLastCam = false;
        smoothVelX = smoothVelZ = 0.0;
        cachedStaticWorldCands.clear();
        cachedDynamicGroupRefs.clear();
        cachedPartSecVer = Long.MIN_VALUE;
        cachedPartWorldSize = -1;
        windowFullyScanned = false;
        unloadedRetryCountdown = 0;
        sharedCompiledShadowCache.clear();
        dirtySections.clear();
        pendingDirtySections.clear();
        accumulatedDirtyBounds.clear();
        pendingRepack = false;
        pendingGlobalStaticDirty = false;
        lastRepackNanos = 0L;
        cachedBoxes = List.of();
        cachedBoxRanges = List.of();
        cachedStaticTris = GpuShadowMap.PackedStaticTris.EMPTY;
        terrainOpaqueVerts = EMPTY_FLOATS;
        terrainOpaqueFloats = 0;
        terrainCutoutVerts = EMPTY_FLOATS;
        terrainCutoutFloats = 0;
        terrainOpaqueRanges = List.of();
        terrainCutoutRanges = List.of();
        emitters = List.of();
        nearest = List.of();
        cachedBoxSignature = Long.MIN_VALUE;
        cachedTriSignature = Long.MIN_VALUE;
        previous = null;
        currentWetness = 0f;
        lastWetnessNanos = 0L;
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

        // Track smoothed horizontal velocity to shift shadow-caster scanning ahead of high-speed trains (200-350 km/h)!
        long velNowNs = System.nanoTime();
        double camSpeedBps = 0.0;
        double leadX = 0.0, leadZ = 0.0;
        if (hasLastCam && level == previous) {
            double dt = Math.max(0.001, (velNowNs - lastCamNs) * 1e-9);
            if (dt < 0.5) {
                double dx = focus.x() - lastCamX;
                double dz = focus.z() - lastCamZ;
                if (dx * dx + dz * dz < 128.0 * 128.0) {
                    double alpha = Math.min(1.0, dt * 8.0);
                    smoothVelX += (dx / dt - smoothVelX) * alpha;
                    smoothVelZ += (dz / dt - smoothVelZ) * alpha;
                } else {
                    smoothVelX = smoothVelZ = 0.0;
                }
            } else {
                smoothVelX = smoothVelZ = 0.0;
            }
            camSpeedBps = Math.hypot(smoothVelX, smoothVelZ);
            if (camSpeedBps > 10.0) {
                double scale = Math.min(48.0, camSpeedBps * 0.55) / camSpeedBps;
                leadX = smoothVelX * scale;
                leadZ = smoothVelZ * scale;
            }
        } else {
            smoothVelX = smoothVelZ = 0.0;
        }
        lastCamX = focus.x();
        lastCamZ = focus.z();
        lastCamNs = velNowNs;
        hasLastCam = true;
        boolean fastMoving = camSpeedBps > 10.0;

        int centerSecX = (int) Math.floor(focus.x() + leadX) >> 4;
        int centerSecY = Math.clamp((int) Math.floor(focus.y()) >> 4, level.getMinSection(), level.getMaxSection() - 1);
        int centerSecZ = (int) Math.floor(focus.z() + leadZ) >> 4;

        boolean exactBlockShapes = settings.get(RenderSettings.Field.BLOCK_SHAPE_SHADOWS) != 0;
        boolean levelChanged = level != previous || memoryBytes != lastMemoryBytes || exactBlockShapes != lastExactBlockShapes;
        if (levelChanged) {
            sectionCache.clear();
            blockModelCache.clear();
            dynamicSectionMeshCache.clear();
        sharedMultiInstanceShadowCache.clear();
            deformedShadowCache.clear();
            dynamicGroupPoseCache.clear();
            cachedStaticWorldCands.clear();
            cachedDynamicGroupRefs.clear();
            cachedPartSecVer = Long.MIN_VALUE;
            cachedPartWorldSize = -1;
            lastPrunedDynSectionsVer = Long.MIN_VALUE;
            dirtySections.clear();
            pendingDirtySections.clear();
            accumulatedDirtyBounds.clear();
            pendingRepack = true;
            pendingGlobalStaticDirty = true;
            previous = level;
            lastMemoryBytes = memoryBytes;
            lastExactBlockShapes = exactBlockShapes;
            lastCenterSecX = Integer.MIN_VALUE;
            cachedTriSignature = Long.MIN_VALUE;
            currentWetness = level.getRainLevel(scene != null ? scene.frame().partialTick() : 0f);
            lastWetnessNanos = System.nanoTime();
        }

        dirtySections.clear();
        ClientRenderState.drainDirtyCasterSections(dirtySections);
        if (!dirtySections.isEmpty()) {
            pendingDirtySections.addAll(dirtySections);
        }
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
            pendingRepack = true;
            // Do NOT set pendingGlobalStaticDirty on chunk-border scroll: existing static lamps inside the
            // station stay cached, while newly scanned outer sections report their exact dirty AABBs below!
        }

        boolean urgentRepack = levelChanged || windowChanged;
        int minSecY = Math.max(level.getMinSection(), centerSecY - SECTION_RADIUS_Y);
        int maxSecY = Math.min(level.getMaxSection() - 1, centerSecY + SECTION_RADIUS_Y);

        if (revBumpedWithoutDirty) {
            // e.g. custom-window edit listener bumped sectionRevision directly: queue center 3x3x3 sections
            for (int sx = centerSecX - 1; sx <= centerSecX + 1; sx++) {
                for (int sy = Math.max(minSecY, centerSecY - 1); sy <= Math.min(maxSecY, centerSecY + 1); sy++) {
                    for (int sz = centerSecZ - 1; sz <= centerSecZ + 1; sz++) {
                        pendingDirtySections.add(ClientRenderState.packSectionKey(sx, sy, sz));
                    }
                }
            }
        }
        lastSectionRevision = ClientRenderState.sectionRevision;

        // Re-scan dirty sections with strict per-frame count & time budgets (never stalls a frame on bursts!)
        if (!pendingDirtySections.isEmpty()) {
            int nearRescanned = 0;
            int distantRescanned = 0;
            long dirtyStartNs = System.nanoTime();
            var it = pendingDirtySections.iterator();
            while (it.hasNext()) {
                long key = it.next();
                int sx = ClientRenderState.unpackSectionX(key);
                int sy = ClientRenderState.unpackSectionY(key);
                int sz = ClientRenderState.unpackSectionZ(key);
                if (Math.abs(sx - centerSecX) > SECTION_RADIUS_XZ
                        || Math.abs(sz - centerSecZ) > SECTION_RADIUS_XZ
                        || sy < minSecY || sy > maxSecY) {
                    sectionCache.remove(key);
                    it.remove();
                    continue;
                }
                boolean isNear = Math.abs(sx - centerSecX) <= 2 && Math.abs(sz - centerSecZ) <= 2 && Math.abs(sy - centerSecY) <= 2;
                if (isNear && nearRescanned >= 8) continue;
                if (!isNear && distantRescanned >= 4) continue;
                if ((nearRescanned + distantRescanned) > 0 && (System.nanoTime() - dirtyStartNs) > 800_000L) break;
                it.remove();
                CachedSection old = sectionCache.get(key);
                if (old == null) continue; // will be scanned by normal missing-section pass below
                if (!level.hasChunk(sx, sz)) continue;
                LevelChunkSection[] sections = level.getChunk(sx, sz).getSections();
                int idx = level.getSectionIndexFromSectionY(sy);
                LevelChunkSection sec = (idx >= 0 && idx < sections.length) ? sections[idx] : null;
                CachedSection rebuilt = scanSection(level, sec, sx, sy, sz, blockModelCache, exactBlockShapes);
                if (isNear) nearRescanned++;
                else distantRescanned++;
                if (rebuilt.contentHash != old.contentHash) {
                    sectionCache.put(key, rebuilt);
                    pendingRepack = true;
                    if (isNear) urgentRepack = true;
                    if (!pendingGlobalStaticDirty) {
                        double x0 = sx << 4, y0 = sy << 4, z0 = sz << 4;
                        accumulatedDirtyBounds.add(new double[]{x0 - 1.0, y0 - 1.0, z0 - 1.0, x0 + 17.0, y0 + 17.0, z0 + 17.0});
                    }
                }
            }
        }

        // Scan ONLY missing 16x16x16 sections under a strict 1.5ms/frame budget; once every section in the
        // 17x17x7 window is cached, skip all 289 level.getChunk() + 2,023 sectionCache.containsKey() probes!
        if (levelChanged || windowChanged || !pendingDirtySections.isEmpty()) {
            windowFullyScanned = false;
            unloadedRetryCountdown = 0;
        }
        if (!windowFullyScanned) {
            if (unloadedRetryCountdown > 0) {
                unloadedRetryCountdown--;
            } else {
                int scanBudget = (fastMoving || windowChanged || pendingRepack) ? MAX_NEW_SECTIONS_FAST_MOVE : MAX_NEW_SECTIONS_PER_FRAME;
                long scanTimeLimitNs = fastMoving ? MAX_SCAN_BUDGET_FAST_NS : MAX_SCAN_BUDGET_NS;
                int scannedThisFrame = 0;
                boolean anyUnloadedChunk = false;
                boolean hitBudget = false;
                long scanStartNs = System.nanoTime();
                int camSecX = (int) Math.floor(focus.x()) >> 4;
                int camSecZ = (int) Math.floor(focus.z()) >> 4;
                int passes = fastMoving ? 2 : 1;
                scanLoop:
                for (int pass = 0; pass < passes && scannedThisFrame < scanBudget; pass++) {
                    for (int radius = 0; radius <= SECTION_RADIUS_XZ && scannedThisFrame < scanBudget; radius++) {
                        for (int sx = centerSecX - radius; sx <= centerSecX + radius && scannedThisFrame < scanBudget; sx++) {
                            for (int sz = centerSecZ - radius; sz <= centerSecZ + radius && scannedThisFrame < scanBudget; sz++) {
                                if (radius > 0 && Math.abs(sx - centerSecX) != radius && Math.abs(sz - centerSecZ) != radius) continue;
                                if (fastMoving) {
                                    double forwardDot = (sx - camSecX) * smoothVelX + (sz - camSecZ) * smoothVelZ;
                                    boolean inForwardCone = forwardDot >= -camSpeedBps;
                                    if (pass == 0 && !inForwardCone) continue;
                                    if (pass == 1 && inForwardCone) continue;
                                }
                                if (!level.hasChunk(sx, sz)) {
                                    anyUnloadedChunk = true;
                                    continue;
                                }
                                LevelChunkSection[] sections = null;
                                for (int sy = minSecY; sy <= maxSecY; sy++) {
                                    long key = ClientRenderState.packSectionKey(sx, sy, sz);
                                    if (sectionCache.containsKey(key)) continue;
                                    if (sections == null) sections = level.getChunk(sx, sz).getSections();
                                    int idx = level.getSectionIndexFromSectionY(sy);
                                    LevelChunkSection sec = (idx >= 0 && idx < sections.length) ? sections[idx] : null;
                                    CachedSection built = scanSection(level, sec, sx, sy, sz, blockModelCache, exactBlockShapes);
                                    sectionCache.put(key, built);
                                    if (built.hasShadowGeometry()) {
                                        pendingRepack = true;
                                        if (radius <= 1) urgentRepack = true;
                                        if (!pendingGlobalStaticDirty) {
                                            double x0 = sx << 4, y0 = sy << 4, z0 = sz << 4;
                                            accumulatedDirtyBounds.add(new double[]{x0 - 1.0, y0 - 1.0, z0 - 1.0, x0 + 17.0, y0 + 17.0, z0 + 17.0});
                                        }
                                    }
                                    scannedThisFrame++;
                                    if (scannedThisFrame >= scanBudget) {
                                        hitBudget = true;
                                        break scanLoop;
                                    }
                                    if ((scannedThisFrame & 3) == 0 && System.nanoTime() - scanStartNs >= scanTimeLimitNs) {
                                        hitBudget = true;
                                        break scanLoop;
                                    }
                                }
                            }
                        }
                    }
                }
                if (!hitBudget) {
                    if (!anyUnloadedChunk) {
                        windowFullyScanned = true;
                    } else {
                        unloadedRetryCountdown = 15;
                    }
                }
            }
        }

        // Evict sections far outside the active 17x17x7 window
        if (windowChanged && sectionCache.size() > 2600) {
            sectionCache.entrySet().removeIf(e -> {
                CachedSection s = e.getValue();
                return Math.abs(s.secX - centerSecX) > SECTION_RADIUS_XZ + 1
                        || Math.abs(s.secY - centerSecY) > SECTION_RADIUS_Y + 1
                        || Math.abs(s.secZ - centerSecZ) > SECTION_RADIUS_XZ + 1;
            });
        }

        long nowNs = System.nanoTime();
        long repackThrottle = fastMoving ? REPACK_THROTTLE_FAST_NS : REPACK_THROTTLE_NS;
        boolean cacheChanged = pendingRepack && (urgentRepack || (nowNs - lastRepackNanos >= repackThrottle));
        List<double[]> dirtyStaticBoundsForShadow = List.of();
        if (cacheChanged) {
            pendingRepack = false;
            lastRepackNanos = nowNs;
            if (pendingGlobalStaticDirty) {
                dirtyStaticBoundsForShadow = null; // null signals global static rebuild
                pendingGlobalStaticDirty = false;
            } else if (!accumulatedDirtyBounds.isEmpty()) {
                dirtyStaticBoundsForShadow = new ArrayList<>(accumulatedDirtyBounds);
            }
            accumulatedDirtyBounds.clear();
            ClientRenderState.timings.terrainScans++;
            // Order active sections nearest-first so near shadow geometry & emitters always get highest priority!
            var activeSections = new ArrayList<CachedSection>(256);
            for (int sx = centerSecX - SECTION_RADIUS_XZ; sx <= centerSecX + SECTION_RADIUS_XZ; sx++) {
                for (int sz = centerSecZ - SECTION_RADIUS_XZ; sz <= centerSecZ + SECTION_RADIUS_XZ; sz++) {
                    for (int sy = minSecY; sy <= maxSecY; sy++) {
                        CachedSection cs = sectionCache.get(ClientRenderState.packSectionKey(sx, sy, sz));
                        if (cs != null && cs.hasShadowGeometry()) {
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
            repackOpaqueBuf.size = 0;
            repackCutoutBuf.size = 0;
            FloatBuf allOpaqueBuf = repackOpaqueBuf;
            FloatBuf allCutoutBuf = repackCutoutBuf;
            var allOpaqueRanges = new ArrayList<GpuShadowMap.GeometryRange>(activeSections.size());
            var allCutoutRanges = new ArrayList<GpuShadowMap.GeometryRange>(activeSections.size());
            final int maxOpaqueFloats = MAX_OPAQUE_TRIS * TRI_FLOATS;
            final int maxCutoutFloats = MAX_CUTOUT_TRIS * TRI_FLOATS;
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
                if (cs.opaqueVerts.length > 0 && allOpaqueBuf.size < maxOpaqueFloats) {
                    int firstVert = allOpaqueBuf.size / GpuShadowMap.TRI_STRIDE_FLOATS;
                    int avail = maxOpaqueFloats - allOpaqueBuf.size;
                    int takeFloats = Math.min(cs.opaqueVerts.length, (avail / TRI_FLOATS) * TRI_FLOATS);
                    if (takeFloats > 0) {
                        allOpaqueBuf.appendRaw(cs.opaqueVerts, takeFloats);
                        allOpaqueRanges.add(new GpuShadowMap.GeometryRange(
                                firstVert, takeFloats / GpuShadowMap.TRI_STRIDE_FLOATS,
                                sx0 - 1f, sy0 - 1f, sz0 - 1f, sx0 + 17f, sy0 + 17f, sz0 + 17f));
                    }
                }
                if (cs.cutoutVerts.length > 0 && allCutoutBuf.size < maxCutoutFloats) {
                    int firstVert = allCutoutBuf.size / GpuShadowMap.TRI_STRIDE_FLOATS;
                    int avail = maxCutoutFloats - allCutoutBuf.size;
                    int takeFloats = Math.min(cs.cutoutVerts.length, (avail / TRI_FLOATS) * TRI_FLOATS);
                    if (takeFloats > 0) {
                        allCutoutBuf.appendRaw(cs.cutoutVerts, takeFloats);
                        allCutoutRanges.add(new GpuShadowMap.GeometryRange(
                                firstVert, takeFloats / GpuShadowMap.TRI_STRIDE_FLOATS,
                                sx0 - 1f, sy0 - 1f, sz0 - 1f, sx0 + 17f, sy0 + 17f, sz0 + 17f));
                    }
                }
            }
            cachedBoxes = allBoxes.isEmpty() ? List.of() : List.copyOf(allBoxes);
            cachedBoxRanges = allBoxRanges.isEmpty() ? List.of() : List.copyOf(allBoxRanges);
            cachedBoxSignature++;
            emitters = allEmitters.isEmpty() ? List.of() : List.copyOf(allEmitters);
            // Zero-allocation reuse of backing float[] (eliminates 25-40MB GC spikes on every shadow repack!)
            terrainOpaqueVerts = allOpaqueBuf.data;
            terrainOpaqueFloats = allOpaqueBuf.size;
            terrainCutoutVerts = allCutoutBuf.data;
            terrainCutoutFloats = allCutoutBuf.size;
            terrainOpaqueRanges = allOpaqueRanges.isEmpty() ? List.of() : List.copyOf(allOpaqueRanges);
            terrainCutoutRanges = allCutoutRanges.isEmpty() ? List.of() : List.copyOf(allCutoutRanges);
            terrainTriRevision++;
            cachedTriSignature = Long.MIN_VALUE;
            rankedCenter = null;
        }

        var dynamicMeshes = dynamicMeshesScratch;
        var dynamicLamps = dynamicLampsScratch;
        dynamicMeshes.clear();
        dynamicLamps.clear();
        float partial = scene != null ? scene.frame().partialTick() : 0.0f;
        ClientRenderState.collectDynamicShadowMeshes(level, focus, partial, dynamicMeshes, dynamicLamps);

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
        lamps.addAll(dynamicLamps);
        var sun = daylight(level, partial);
        var atmo = atmosphere(level, partial, settings);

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
            final double fx = focus.x(), fy = focus.y(), fz = focus.z();
            lamps.sort(Comparator.comparingDouble(l -> {
                Vec p = l.position();
                double dx = p.x() - fx, dy = p.y() - fy, dz = p.z() - fz;
                return dx * dx + dy * dy + dz * dz;
            }));
        }

        double winMinX = (centerSecX - SECTION_RADIUS_XZ) << 4;
        double winMinY = minSecY << 4;
        double winMinZ = (centerSecZ - SECTION_RADIUS_XZ) << 4;
        double winMaxX = ((centerSecX + SECTION_RADIUS_XZ + 1) << 4);
        double winMaxY = ((maxSecY + 1) << 4);
        double winMaxZ = ((centerSecZ + SECTION_RADIUS_XZ + 1) << 4);

        boolean hasSections = scene != null && !scene.sections().isEmpty();
        boolean hasTerrainTris = terrainOpaqueFloats > 0 || terrainCutoutFloats > 0;
        if (hasSections || hasTerrainTris) {
            long triSig = 17L;
            triSig = triSig * 31L + terrainTriRevision;
            triSig = triSig * 31L + terrainOpaqueFloats;
            triSig = triSig * 31L + terrainCutoutFloats;
            record SectionCand(long group, RendererBackend.Section section, Pose pose, AABB box, double dist2) {}
            var cands = new ArrayList<SectionCand>();
            var focusVec3 = new Vec3(focus.x(), focus.y(), focus.z());
            if (hasSections) {
                long secVer = ClientRenderState.engine().sectionsVersion();
                if (secVer != lastPrunedDynSectionsVer) {
                    lastPrunedDynSectionsVer = secVer;
                    if (!dynamicSectionMeshCache.isEmpty()) {
                        dynamicSectionMeshCache.keySet().removeIf(gid -> !scene.sections().containsKey(gid));
                    }
                    if (!deformedShadowCache.isEmpty()) {
                        deformedShadowCache.keySet().removeIf(gid -> !scene.sections().containsKey(gid));
                    }
                    if (!dynamicGroupPoseCache.isEmpty()) {
                        dynamicGroupPoseCache.keySet().removeIf(gid -> !scene.sections().containsKey(gid));
                    }
                }
                var worldPoses = scene.world();
                var deformedMap = scene.deformed();
                boolean hasDeformed = !deformedMap.isEmpty();
                int worldPoseSize = worldPoses.size();
                // Partition static world sections vs dynamic/deformed groups ONCE per (sectionsVersion, chunk window)!
                // Deformed groups (coupler bellows/cables) are non-SurfaceHostId.World and already live in cachedDynamicGroupRefs,
                // so active coupled trains NEVER invalidate the static world partition!
                boolean needRepartition = secVer != cachedPartSecVer
                        || centerSecX != cachedPartSecX || centerSecY != cachedPartSecY || centerSecZ != cachedPartSecZ
                        || worldPoseSize != cachedPartWorldSize;
                if (needRepartition) {
                    cachedPartSecVer = secVer;
                    cachedPartSecX = centerSecX;
                    cachedPartSecY = centerSecY;
                    cachedPartSecZ = centerSecZ;
                    cachedPartWorldSize = worldPoseSize;
                    cachedStaticWorldCands.clear();
                    cachedDynamicGroupRefs.clear();
                    long staticSig = 17L;
                    for (var entry : scene.sections().entrySet()) {
                        Long boxedGroup = entry.getKey();
                        long group = boxedGroup.longValue();
                        var pose = worldPoses.get(boxedGroup);
                        if (pose == null) continue;
                        var sec = entry.getValue();
                        if (!hasShadowGeometry(sec)) continue;
                        boolean isDeformed = hasDeformed && deformedMap.containsKey(boxedGroup);
                        int groupPrefix = (int) (group >>> 32);
                        boolean isChunkDynamicWorld = groupPrefix == 0x48584F80 || groupPrefix == 0x48585080;
                        boolean isStaticWorld = !isDeformed && !isChunkDynamicWorld
                                && (sec.revision().fixedWorldPose()
                                    || sec.revision().host() instanceof StructureRevision.SurfaceHostId.World)
                                && pose.isLinearIdentity()
                                && pose.translation().equals(Vec.ZERO);
                        if (isStaticWorld) {
                            AABB box = volume.groupBounds(scene, boxedGroup, sec, pose, false);
                            if (box != null && (box.maxX < winMinX || box.minX > winMaxX
                                    || box.maxY < winMinY || box.minY > winMaxY
                                    || box.maxZ < winMinZ || box.minZ > winMaxZ)) {
                                continue;
                            }
                            cachedStaticWorldCands.add(new StaticSectionCand(group, sec, pose, box));
                            staticSig = staticSig * 31L + group;
                            staticSig = staticSig * 31L + sec.revision().revision();
                        } else {
                            cachedDynamicGroupRefs.add(new DynamicGroupRef(boxedGroup, group, sec));
                        }
                    }
                    cachedStaticWorldTriSig = staticSig;
                }
                triSig = triSig * 31L + cachedStaticWorldTriSig;

                // Only touch the small dynamic/deformed subset per frame, with O(1) primitive Pose fast path!
                boolean anyDeformedCand = false;
                for (int di = 0, ds = cachedDynamicGroupRefs.size(); di < ds; di++) {
                    var ref = cachedDynamicGroupRefs.get(di);
                    if (ref.fixedWorldPose && ref.hasPose) {
                        if (ref.lastInWindow && ref.lastMesh != null) {
                            dynamicMeshes.add(ref.lastMesh);
                        }
                        continue;
                    }
                    Long boxedGroup = ref.boxedGroup;
                    var pose = worldPoses.get(boxedGroup);
                    if (pose == null) continue;
                    boolean isDeformed = hasDeformed && deformedMap.containsKey(boxedGroup);
                    if (!isDeformed && ref.matchesPose(pose)) {
                        if (ref.lastInWindow && ref.lastMesh != null) {
                            dynamicMeshes.add(ref.lastMesh);
                        }
                        continue;
                    }
                    long group = ref.group;
                    var sec = ref.section;
                    AABB box = volume.groupBounds(scene, boxedGroup, sec, pose, isDeformed);
                    boolean inWindow = box == null || !(box.maxX < winMinX || box.minX > winMaxX
                            || box.maxY < winMinY || box.minY > winMaxY
                            || box.maxZ < winMinZ || box.minZ > winMaxZ);
                    if (!inWindow) {
                        if (!isDeformed) {
                            ref.cachePose(pose, false, null);
                        }
                        continue;
                    }
                    if (!isDeformed) {
                        if (!ref.shadowResolved) {
                            ref.shadowResolved = true;
                            var sharedInsts = sec.sharedInstances();
                            if (sharedInsts.size() == 1) {
                                var inst = sharedInsts.getFirst();
                                CompiledMesh cm = inst.mesh();
                                PackedShadow ps = getOrPackCompiledShadowVerts(cm);
                                if (ps.verts().length >= GpuShadowMap.TRI_STRIDE_FLOATS * 3) {
                                    ref.cachedPacked = ps;
                                    ref.cachedMeshKey = 0x48455853_00000000L ^ (((long) System.identityHashCode(cm)) & 0xFFFFFFFFL);
                                    ref.cachedContentRev = 1L;
                                    Pose lp = inst.localPose();
                                    ref.singleInstLocalPose = (lp == Pose.IDENTITY || lp.equals(Pose.IDENTITY)) ? null : lp;
                                }
                            } else if (sharedInsts.size() > 1) {
                                long contentKey = computeMultiInstanceShadowKey(sharedInsts);
                                PackedShadow ps = getOrPackMultiInstanceShadowVertsShared(contentKey, sharedInsts);
                                if (ps.verts().length >= GpuShadowMap.TRI_STRIDE_FLOATS * 3) {
                                    ref.cachedPacked = ps;
                                    ref.cachedMeshKey = 0x4845584D_00000000L ^ contentKey;
                                    ref.cachedContentRev = 1L;
                                }
                            } else {
                                CompiledMesh compiled = sec.compiled();
                                if (compiled != null && !compiled.isEmpty() && compiled.triangles().size() == sec.triangles().size()) {
                                    PackedShadow ps = getOrPackCompiledShadowVerts(compiled);
                                    if (ps.verts().length >= GpuShadowMap.TRI_STRIDE_FLOATS * 3) {
                                        ref.cachedPacked = ps;
                                        ref.cachedMeshKey = 0x48455853_00000000L ^ (((long) System.identityHashCode(compiled)) & 0xFFFFFFFFL);
                                        ref.cachedContentRev = 1L;
                                    }
                                } else {
                                    PackedShadow ps = getOrPackSectionShadowVerts(group, sec, scene);
                                    if (ps.verts().length >= GpuShadowMap.TRI_STRIDE_FLOATS * 3) {
                                        ref.cachedPacked = ps;
                                        ref.cachedMeshKey = 0x48455849_00000000L ^ group;
                                        ref.cachedContentRev = sec.revision().revision();
                                    }
                                }
                            }
                        }
                        ClientRenderState.DynamicShadowMesh builtDyn = null;
                        PackedShadow ps = ref.cachedPacked;
                        if (ps != null) {
                            Pose instPose = (ref.singleInstLocalPose == null) ? pose : pose.compose(ref.singleInstLocalPose);
                            writePoseToColumnMajorMat4(instPose, ref.pooledMat4);
                            if (ref.pooledMesh == null
                                    || ref.pooledMesh.meshKey() != ref.cachedMeshKey
                                    || ref.pooledMesh.contentRev() != ref.cachedContentRev
                                    || ref.pooledMesh.localVertexPositions() != ps.verts()) {
                                ref.pooledMesh = new ClientRenderState.DynamicShadowMesh(
                                        ref.cachedMeshKey, ref.cachedContentRev, ps.verts(),
                                        ref.pooledMat4,
                                        GpuShadowMap.TRI_STRIDE_FLOATS, ps.opaqueVertCount());
                            }
                            builtDyn = ref.pooledMesh;
                        }
                        ref.cachePose(pose, true, builtDyn);
                        if (builtDyn != null) dynamicMeshes.add(builtDyn);
                        continue;
                    }
                    // Route deformed groups (e.g. moving coupled train bellows/cables) into tiny per-group DynamicShadowMesh
                    // instead of dirtying triSig & repacking all 393K static terrain triangles every frame!
                    List<Triangle> defTris = deformedMap.get(boxedGroup);
                    if (defTris != null && !defTris.isEmpty()) {
                        CachedDeformedShadow cds = getOrPackDeformedShadowVerts(group, sec, defTris);
                        if (cds.packed.verts().length >= GpuShadowMap.TRI_STRIDE_FLOATS * 3) {
                            dynamicMeshes.add(new ClientRenderState.DynamicShadowMesh(
                                    0x48455844_00000000L ^ group,
                                    cds.rev,
                                    cds.packed.verts(),
                                    poseToColumnMajorMat4(pose),
                                    GpuShadowMap.TRI_STRIDE_FLOATS,
                                    cds.packed.opaqueVertCount()));
                        }
                    }
                }
                // Only materialize static world SectionCand wrappers when triSig actually changed (rare chunk/section edits!)
                if (triSig != cachedTriSignature && !cachedStaticWorldCands.isEmpty()) {
                    for (int si = 0, ss = cachedStaticWorldCands.size(); si < ss; si++) {
                        StaticSectionCand sc = cachedStaticWorldCands.get(si);
                        double d2 = sc.box == null ? 0.0 : sc.box.distanceToSqr(focusVec3);
                        cands.add(new SectionCand(sc.group, sc.section, sc.pose, sc.box, d2));
                    }
                }
            }
            if (triSig != cachedTriSignature) {
                if (cands.isEmpty()) {
                    cachedStaticTris = new GpuShadowMap.PackedStaticTris(
                            terrainOpaqueVerts, terrainOpaqueFloats / GpuShadowMap.TRI_STRIDE_FLOATS, terrainOpaqueRanges,
                            terrainCutoutVerts, terrainCutoutFloats / GpuShadowMap.TRI_STRIDE_FLOATS, terrainCutoutRanges,
                            triSig);
                } else {
                    cands.sort(Comparator.comparingDouble(SectionCand::dist2));
                    combinedOpaqueBuf.size = 0;
                    combinedCutoutBuf.size = 0;
                    var opBuf = combinedOpaqueBuf;
                    var cutBuf = combinedCutoutBuf;
                    var opRangesOut = new ArrayList<GpuShadowMap.GeometryRange>(terrainOpaqueRanges.size() + cands.size());
                    var cutRangesOut = new ArrayList<GpuShadowMap.GeometryRange>(terrainCutoutRanges.size() + cands.size());
                    if (terrainOpaqueFloats > 0) {
                        opBuf.appendRaw(terrainOpaqueVerts, terrainOpaqueFloats);
                        opRangesOut.addAll(terrainOpaqueRanges);
                    }
                    if (terrainCutoutFloats > 0) {
                        cutBuf.appendRaw(terrainCutoutVerts, terrainCutoutFloats);
                        cutRangesOut.addAll(terrainCutoutRanges);
                    }
                    final int maxOpFloats = MAX_OPAQUE_TRIS * TRI_FLOATS;
                    final int maxCutFloats = MAX_CUTOUT_TRIS * TRI_FLOATS;
                    for (var cand : cands) {
                        var sharedInsts = cand.section.sharedInstances();
                        int groupOpFirst = opBuf.size / GpuShadowMap.TRI_STRIDE_FLOATS;
                        int groupCutFirst = cutBuf.size / GpuShadowMap.TRI_STRIDE_FLOATS;
                        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
                        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
                        if (!sharedInsts.isEmpty() && !scene.deformed().containsKey(cand.group)) {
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
                                    FloatBuf target = cutout ? cutBuf : opBuf;
                                    int limit = cutout ? maxCutFloats : maxOpFloats;
                                    float flag = cutout ? 1f : 0f;
                                    for (int i = sub.start(); i < sub.end(); i++) {
                                        if (target.size >= limit) break;
                                        var ct = cmTris.get(i);
                                        Vec wa = instPose.apply(ct.a().pos());
                                        Vec wb = instPose.apply(ct.b().pos());
                                        Vec wc = instPose.apply(ct.c().pos());
                                        target.pushTri(
                                                (float) wa.x(), (float) wa.y(), (float) wa.z(),
                                                cutout ? (float) ct.a().u() : 0f, cutout ? (float) ct.a().v() : 0f,
                                                (float) wb.x(), (float) wb.y(), (float) wb.z(),
                                                cutout ? (float) ct.b().u() : 0f, cutout ? (float) ct.b().v() : 0f,
                                                (float) wc.x(), (float) wc.y(), (float) wc.z(),
                                                cutout ? (float) ct.c().u() : 0f, cutout ? (float) ct.c().v() : 0f,
                                                flag);
                                        if (cand.box == null) {
                                            double ax = wa.x(), ay = wa.y(), az = wa.z();
                                            double bx = wb.x(), by = wb.y(), bz = wb.z();
                                            double cx = wc.x(), cy = wc.y(), cz = wc.z();
                                            minX = Math.min(minX, Math.min(ax, Math.min(bx, cx)));
                                            minY = Math.min(minY, Math.min(ay, Math.min(by, cy)));
                                            minZ = Math.min(minZ, Math.min(az, Math.min(bz, cz)));
                                            maxX = Math.max(maxX, Math.max(ax, Math.max(bx, cx)));
                                            maxY = Math.max(maxY, Math.max(ay, Math.max(by, cy)));
                                            maxZ = Math.max(maxZ, Math.max(az, Math.max(bz, cz)));
                                        }
                                    }
                                }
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
                                boolean cutout = useCompiledUv && isCutoutMaterial(mesh.material());
                                FloatBuf target = cutout ? cutBuf : opBuf;
                                int limit = cutout ? maxCutFloats : maxOpFloats;
                                float flag = cutout ? 1f : 0f;
                                for (int i = mesh.start(); i < mesh.end(); i++) {
                                    if (target.size >= limit) break;
                                    Triangle wt = tris.get(i).transform(cand.pose);
                                    Vec wa = wt.a(), wb = wt.b(), wc = wt.c();
                                    if (cutout) {
                                        var ct = compiled.triangles().get(i);
                                        target.pushTri(
                                                (float) wa.x(), (float) wa.y(), (float) wa.z(), (float) ct.a().u(), (float) ct.a().v(),
                                                (float) wb.x(), (float) wb.y(), (float) wb.z(), (float) ct.b().u(), (float) ct.b().v(),
                                                (float) wc.x(), (float) wc.y(), (float) wc.z(), (float) ct.c().u(), (float) ct.c().v(),
                                                flag);
                                    } else {
                                        target.pushTri(
                                                (float) wa.x(), (float) wa.y(), (float) wa.z(), 0f, 0f,
                                                (float) wb.x(), (float) wb.y(), (float) wb.z(), 0f, 0f,
                                                (float) wc.x(), (float) wc.y(), (float) wc.z(), 0f, 0f,
                                                0f);
                                    }
                                    if (cand.box == null) {
                                        Vec lo = wt.low(), hi = wt.high();
                                        if (lo.x() < minX) minX = lo.x(); if (hi.x() > maxX) maxX = hi.x();
                                        if (lo.y() < minY) minY = lo.y(); if (hi.y() > maxY) maxY = hi.y();
                                        if (lo.z() < minZ) minZ = lo.z(); if (hi.z() > maxZ) maxZ = hi.z();
                                    }
                                }
                            }
                        }
                        float bx0 = cand.box != null ? (float) cand.box.minX : (float) minX;
                        float by0 = cand.box != null ? (float) cand.box.minY : (float) minY;
                        float bz0 = cand.box != null ? (float) cand.box.minZ : (float) minZ;
                        float bx1 = cand.box != null ? (float) cand.box.maxX : (float) maxX;
                        float by1 = cand.box != null ? (float) cand.box.maxY : (float) maxY;
                        float bz1 = cand.box != null ? (float) cand.box.maxZ : (float) maxZ;
                        int addedOp = (opBuf.size / GpuShadowMap.TRI_STRIDE_FLOATS) - groupOpFirst;
                        if (addedOp > 0) {
                            opRangesOut.add(new GpuShadowMap.GeometryRange(groupOpFirst, addedOp, bx0, by0, bz0, bx1, by1, bz1));
                        }
                        int addedCut = (cutBuf.size / GpuShadowMap.TRI_STRIDE_FLOATS) - groupCutFirst;
                        if (addedCut > 0) {
                            cutRangesOut.add(new GpuShadowMap.GeometryRange(groupCutFirst, addedCut, bx0, by0, bz0, bx1, by1, bz1));
                        }
                    }
                    cachedStaticTris = new GpuShadowMap.PackedStaticTris(
                            opBuf.data, opBuf.size / GpuShadowMap.TRI_STRIDE_FLOATS,
                            opRangesOut.isEmpty() ? List.of() : List.copyOf(opRangesOut),
                            cutBuf.data, cutBuf.size / GpuShadowMap.TRI_STRIDE_FLOATS,
                            cutRangesOut.isEmpty() ? List.of() : List.copyOf(cutRangesOut),
                            triSig);
                }
                cachedTriSignature = triSig;
            }
        } else {
            cachedStaticTris = GpuShadowMap.PackedStaticTris.EMPTY;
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
                cachedStaticTris, dynamicMeshes, lamps, dirtyStaticBoundsForShadow);

        // 2. Publish GPU shadow textures, atmosphere & 3D spatial light grid to all 4 forward receivers (Sodium, StandardGeometry, Flywheel, Sable)
        boolean pointValid = shadowMap.isPointValid();
        ForwardLight.setPointAtlasLayout(shadowMap.pointAtlasCols(), shadowMap.pointAtlasRows(), shadowMap.pointTileSize());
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
                lamps,
                shadowMap.boxCount() * 12 + shadowMap.staticTriCount()
        );
    }

    /** Scans a single 16x16x16 chunk section: extracts emitters, greedy-merged opaque full cubes,
     * and exact BakedModel opaque/cutout shadow triangles for ALL non-full vanilla & modded blocks! */
    private static CachedSection scanSection(ClientLevel level, LevelChunkSection section, int secX, int secY, int secZ,
                                             Map<BlockState, CachedBlockModel> modelCache, boolean exactBlockShapes) {
        if (section == null || section.hasOnlyAir()) return CachedSection.empty(secX, secY, secZ);
        int x0 = secX << 4, y0 = secY << 4, z0 = secZ << 4;
        boolean[] occ = new boolean[4096];
        var partial = new ArrayList<ForwardLight.Box>();
        var emittersOut = new ArrayList<ForwardLight.Lamp>();
        var stripEmitters = new ArrayList<StripEmitter>();
        var opBuf = new FloatBuf(0);
        var cutBuf = new FloatBuf(0);
        var extraScratch = new ArrayList<ForwardLight.CasterTri>(16);
        var cell = new BlockPos.MutableBlockPos();
        var neighborCell = new BlockPos.MutableBlockPos();
        var rand = RandomSource.create(42L);
        var mc = Minecraft.getInstance();
        BlockRenderDispatcher brd = mc != null ? mc.getBlockRenderer() : null;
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
                    if (collectCaster(level, section, exactBlockShapes ? brd : null, modelCache, rand, state, cell, neighborCell,
                            lx, ly, lz, wx, wy, wz, partial, opBuf, cutBuf, extraScratch)) {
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
                        while (x + wx < 16 && wx < 8 && occ[(y * 16 + z) * 16 + x + wx]) wx++;
                        int wz = 1;
                        outerZ:
                        while (z + wz < 16 && wz < 8) {
                            int r = (y * 16 + z + wz) * 16 + x;
                            for (int dx = 0; dx < wx; dx++) if (!occ[r + dx]) break outerZ;
                            wz++;
                        }
                        int wy = 1;
                        outerY:
                        while (y + wy < 16 && wy < 8) {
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
        List<ForwardLight.Box> finalBoxes = boxes.isEmpty() ? List.of() : List.copyOf(boxes);
        List<ForwardLight.Lamp> finalEmitters = emittersOut.isEmpty() ? List.of() : List.copyOf(emittersOut);
        float[] finalOp = opBuf.toArray();
        float[] finalCut = cutBuf.toArray();
        return new CachedSection(
                secX, secY, secZ,
                finalBoxes, finalEmitters, finalOp, finalCut,
                hashSectionContent(finalBoxes, finalEmitters, finalOp, finalCut));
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
        else color = new Vec(1.0, 0.62, 0.25);
        var source = new LightState(lightId, 0, 0, Vec.ZERO, color, 2.8 * intensityBoost * emission / 15.0, emission,
                true, LightState.LightKind.POINT, 0, 0);
        return new ForwardLight.Lamp(pos, source, ForwardLight.TARGET_ALL | (isCeilingRoof ? ForwardLight.TARGET_CEILING_DOWN : 0));
    }

    /**
     * Exact IterationRP-inspired vanilla & modded block-shape shadow collector:
     * - Full opaque cubes -> fast greedy-merged 16x16x16 instanced boxes
     * - Custom HeXie cut-window/shell overrides -> exact triangle emitters
     * - ALL other vanilla & modded blocks (leaves, iron bars, grates, stairs, slabs, fences, walls, doors,
     *   trapdoors, chains, lanterns, Create tracks/girders/signals/copycats, FramedBlocks slopes/arches, etc.)
     *   -> exact BakedModel opaque/cutout shadow triangles with neighbor-face culling & live ModelData!
     * - EntityBlock-animated blocks with 0 BakedModel quads (chests, beds, shulkers, banners) -> VoxelShape AABB fallback.
     */
    private static boolean collectCaster(ClientLevel level, LevelChunkSection section, BlockRenderDispatcher brd,
                                         Map<BlockState, CachedBlockModel> modelCache, RandomSource rand,
                                         BlockState state, BlockPos.MutableBlockPos cell, BlockPos.MutableBlockPos neighborCell,
                                         int lx, int ly, int lz, int x, int y, int z,
                                         List<ForwardLight.Box> partial, FloatBuf opBuf, FloatBuf cutBuf,
                                         List<ForwardLight.CasterTri> extraScratch) {
        RenderShape renderShape = state.getRenderShape();
        if (renderShape == RenderShape.INVISIBLE) return false;
        if (ClientRenderState.skipVoxelBox(level, x, y, z, state)) {
            extraScratch.clear();
            ClientRenderState.appendExtraCasterTriangles(level, x, y, z, state, extraScratch);
            for (int i = 0, n = extraScratch.size(); i < n; i++) {
                var ct = extraScratch.get(i);
                var t = ct.triangle();
                boolean isCut = ct.cutoutMode() > 0;
                FloatBuf dst = isCut ? cutBuf : opBuf;
                dst.pushTri(
                        (float) t.a().x(), (float) t.a().y(), (float) t.a().z(), ct.ua(), ct.va(),
                        (float) t.b().x(), (float) t.b().y(), (float) t.b().z(), ct.ub(), ct.vb(),
                        (float) t.c().x(), (float) t.c().y(), (float) t.c().z(), ct.uc(), ct.vc(),
                        isCut ? 1f : 0f);
            }
            return false;
        }
        if (!state.getFluidState().isEmpty()) return false;
        Block block = state.getBlock();
        if (block instanceof StainedGlassPaneBlock || state.is(Blocks.GLASS_PANE) || state.is(Tags.Blocks.GLASS_PANES)) {
            return false;
        }
        cell.set(x, y, z);
        if (block instanceof HalfTransparentBlock || state.is(Tags.Blocks.GLASS_BLOCKS)) {
            if (state.getLightBlock(level, cell) < 15) return false;
        }
        if (isIgnoredGroundClutter(state, block)) return false;

        // Fast path: true solid full opaque cubes go to the 4x4x4 greedy box merger!
        if (state.canOcclude() && state.isSolidRender(level, cell)
                && !(block instanceof LeavesBlock) && !(block instanceof HalfTransparentBlock)) {
            VoxelShape occShape = state.getOcclusionShape(level, cell);
            if (Block.isShapeFullBlock(occShape)) {
                return true;
            }
        }

        // Exact BakedModel geometry extraction for ALL non-full / cutout vanilla & modded blocks!
        if (brd != null && renderShape == RenderShape.MODEL) {
            BakedModel model = brd.getBlockModel(state);
            if (model != null) {
                boolean isLeaves = block instanceof LeavesBlock;
                int cullMask = computeNeighborCullMask(level, section, neighborCell, lx, ly, lz, x, y, z, isLeaves);
                Vec3 offset = state.getOffset(level, cell);
                float ox = x + (float) offset.x;
                float oy = y + (float) offset.y;
                float oz = z + (float) offset.z;

                ModelData baseData = state.hasBlockEntity() ? level.getModelData(cell) : ModelData.EMPTY;
                ModelData modelData = model.getModelData(level, cell, state, baseData == null ? ModelData.EMPTY : baseData);
                // Cache static models even for BlockEntity blocks (Create tracks, catenary, signs, panels) whenever ModelData is EMPTY!
                boolean cacheable = (modelData == null || modelData == ModelData.EMPTY)
                        && isCacheableStaticModel(model);

                boolean emitted;
                if (cacheable) {
                    CachedBlockModel cached = modelCache.computeIfAbsent(state, st -> bakeStaticModel(st, model, rand));
                    emitted = emitCachedModel(cached, cullMask, ox, oy, oz, opBuf, cutBuf);
                } else {
                    emitted = emitDynamicModel(state, model, modelData == null ? ModelData.EMPTY : modelData,
                            rand, cullMask, ox, oy, oz, opBuf, cutBuf);
                }
                if (emitted) return false;
            }
        }

        // Fallback for ENTITYBLOCK_ANIMATED (chests, beds, shulkers, banners, BER-only modded blocks) or empty models
        if (!state.canOcclude() && !state.blocksMotion()
                && state.getVisualShape(level, cell, CollisionContext.empty()).isEmpty()) {
            return false;
        }
        VoxelShape shape = state.getShape(level, cell);
        if (Block.isShapeFullBlock(shape) && state.canOcclude()) return true;
        appendShape(state, shape, x, y, z, partial);
        return false;
    }

    private static boolean isIgnoredGroundClutter(BlockState state, Block block) {
        if (block instanceof CarpetBlock || block instanceof PinkPetalsBlock
                || block instanceof WaterlilyBlock || block instanceof BaseRailBlock
                || block instanceof BasePressurePlateBlock || block instanceof RedStoneWireBlock
                || block instanceof DiodeBlock || block instanceof ButtonBlock || block instanceof LeverBlock
                || block instanceof FireBlock) {
            return true;
        }
        if (block instanceof SnowLayerBlock && state.hasProperty(SnowLayerBlock.LAYERS)
                && state.getValue(SnowLayerBlock.LAYERS) <= 2) {
            return true;
        }
        // Skip tiny 1-block grass/flowers/crops to keep shadow maps clean and fast, while keeping bushes, azaleas, bamboo & tall plants!
        return block instanceof BushBlock
                && !(block instanceof AzaleaBlock)
                && !(block instanceof SweetBerryBushBlock)
                && !(block instanceof DoublePlantBlock)
                && !(block instanceof BambooStalkBlock);
    }

    private static boolean isCacheableStaticModel(BakedModel model) {
        return model instanceof SimpleBakedModel || model instanceof MultiPartBakedModel || model instanceof WeightedBakedModel;
    }

    /** Bit i = 1 means cardinal face DIRECTIONS[i] is completely occluded by an adjacent opaque cube (or leaf for leaves). */
    private static int computeNeighborCullMask(ClientLevel level, LevelChunkSection section,
                                               BlockPos.MutableBlockPos npos,
                                               int lx, int ly, int lz, int wx, int wy, int wz, boolean isLeaves) {
        int mask = 0;
        for (int i = 0; i < DIRECTIONS.length; i++) {
            Direction dir = DIRECTIONS[i];
            int nlx = lx + dir.getStepX();
            int nly = ly + dir.getStepY();
            int nlz = lz + dir.getStepZ();
            BlockState ns;
            if ((nlx | nly | nlz) >= 0 && nlx < 16 && nly < 16 && nlz < 16) {
                ns = section.getBlockState(nlx, nly, nlz);
            } else {
                npos.set(wx + dir.getStepX(), wy + dir.getStepY(), wz + dir.getStepZ());
                ns = level.getBlockState(npos);
            }
            if (ns.isAir()) continue;
            if (isLeaves && ns.getBlock() instanceof LeavesBlock) {
                mask |= (1 << i);
                continue;
            }
            if (ns.canOcclude() && ns.isSolidRender(level, npos.set(wx + dir.getStepX(), wy + dir.getStepY(), wz + dir.getStepZ()))) {
                mask |= (1 << i);
            }
        }
        return mask;
    }

    private static CachedBlockModel bakeStaticModel(BlockState state, BakedModel model, RandomSource rand) {
        rand.setSeed(42L);
        ChunkRenderTypeSet layers = model.getRenderTypes(state, rand, ModelData.EMPTY);
        boolean hasTranslucentOnly = !layers.isEmpty()
                && !layers.contains(RenderType.solid())
                && !layers.contains(RenderType.cutout())
                && !layers.contains(RenderType.cutoutMipped());
        if (hasTranslucentOnly) return CachedBlockModel.TRANSLUCENT;

        float[][] opBuckets = new float[7][];
        float[][] cutBuckets = new float[7][];
        boolean any = false;
        var opTmp = new FloatBuf(0);
        var cutTmp = new FloatBuf(0);

        for (int faceIdx = 0; faceIdx < 7; faceIdx++) {
            Direction dir = faceIdx < 6 ? DIRECTIONS[faceIdx] : null;
            opTmp.size = 0;
            cutTmp.size = 0;
            boolean gotLayerQuad = false;
            for (RenderType rt : layers) {
                if (rt == RenderType.translucent() || rt == RenderType.tripwire()) continue;
                boolean isCut = (rt == RenderType.cutout() || rt == RenderType.cutoutMipped());
                rand.setSeed(42L);
                List<BakedQuad> quads = model.getQuads(state, dir, rand, ModelData.EMPTY, rt);
                if (quads != null && !quads.isEmpty()) {
                    gotLayerQuad = true;
                    appendQuads(quads, isCut ? cutTmp : opTmp, 0f, 0f, 0f, isCut ? 1f : 0f);
                }
            }
            if (!gotLayerQuad) {
                rand.setSeed(42L);
                List<BakedQuad> fallback = model.getQuads(state, dir, rand, ModelData.EMPTY, null);
                if (fallback != null && !fallback.isEmpty()) {
                    boolean isCut = !state.canOcclude();
                    appendQuads(fallback, isCut ? cutTmp : opTmp, 0f, 0f, 0f, isCut ? 1f : 0f);
                }
            }
            if (opTmp.size > 0) {
                opBuckets[faceIdx] = opTmp.toArray();
                any = true;
            }
            if (cutTmp.size > 0) {
                cutBuckets[faceIdx] = cutTmp.toArray();
                any = true;
            }
        }
        return any ? new CachedBlockModel(opBuckets, cutBuckets, false, false) : CachedBlockModel.EMPTY;
    }

    private static boolean emitCachedModel(CachedBlockModel cached, int cullMask, float ox, float oy, float oz,
                                           FloatBuf opBuf, FloatBuf cutBuf) {
        if (cached.empty) return cached.skipFallback;
        for (int i = 0; i < 6; i++) {
            if ((cullMask & (1 << i)) != 0) continue;
            if (cached.opaque[i] != null) opBuf.appendTranslated(cached.opaque[i], ox, oy, oz);
            if (cached.cutout[i] != null) cutBuf.appendTranslated(cached.cutout[i], ox, oy, oz);
        }
        if (cached.opaque[6] != null) opBuf.appendTranslated(cached.opaque[6], ox, oy, oz);
        if (cached.cutout[6] != null) cutBuf.appendTranslated(cached.cutout[6], ox, oy, oz);
        return true;
    }

    private static boolean emitDynamicModel(BlockState state, BakedModel model, ModelData modelData, RandomSource rand,
                                            int cullMask, float ox, float oy, float oz, FloatBuf opBuf, FloatBuf cutBuf) {
        rand.setSeed(42L);
        ChunkRenderTypeSet layers = model.getRenderTypes(state, rand, modelData);
        boolean hasTranslucentOnly = !layers.isEmpty()
                && !layers.contains(RenderType.solid())
                && !layers.contains(RenderType.cutout())
                && !layers.contains(RenderType.cutoutMipped());
        if (hasTranslucentOnly) return true; // intentionally transparent modded glass -> no solid shadow, no AABB fallback!

        int beforeOp = opBuf.size;
        int beforeCut = cutBuf.size;
        for (int faceIdx = 0; faceIdx < 7; faceIdx++) {
            if (faceIdx < 6 && (cullMask & (1 << faceIdx)) != 0) continue;
            Direction dir = faceIdx < 6 ? DIRECTIONS[faceIdx] : null;
            boolean gotLayerQuad = false;
            for (RenderType rt : layers) {
                if (rt == RenderType.translucent() || rt == RenderType.tripwire()) continue;
                boolean isCut = (rt == RenderType.cutout() || rt == RenderType.cutoutMipped());
                rand.setSeed(42L);
                List<BakedQuad> quads = model.getQuads(state, dir, rand, modelData, rt);
                if (quads != null && !quads.isEmpty()) {
                    gotLayerQuad = true;
                    appendQuads(quads, isCut ? cutBuf : opBuf, ox, oy, oz, isCut ? 1f : 0f);
                }
            }
            if (!gotLayerQuad) {
                rand.setSeed(42L);
                List<BakedQuad> fallback = model.getQuads(state, dir, rand, modelData, null);
                if (fallback != null && !fallback.isEmpty()) {
                    boolean isCut = !state.canOcclude();
                    appendQuads(fallback, isCut ? cutBuf : opBuf, ox, oy, oz, isCut ? 1f : 0f);
                }
            }
        }
        return opBuf.size > beforeOp || cutBuf.size > beforeCut;
    }

    private static void appendQuads(List<BakedQuad> quads, FloatBuf dst, float ox, float oy, float oz, float cutFlag) {
        for (int q = 0, qn = quads.size(); q < qn; q++) {
            BakedQuad quad = quads.get(q);
            if (quad == null) continue;
            int[] v = quad.getVertices();
            if (v == null || v.length < 32) continue;
            int step = v.length >> 2;
            float x0 = Float.intBitsToFloat(v[0]) + ox;
            float y0 = Float.intBitsToFloat(v[1]) + oy;
            float z0 = Float.intBitsToFloat(v[2]) + oz;
            float u0 = cutFlag > 0.5f ? Float.intBitsToFloat(v[4]) : 0f;
            float v0 = cutFlag > 0.5f ? Float.intBitsToFloat(v[5]) : 0f;

            int i1 = step;
            float x1 = Float.intBitsToFloat(v[i1]) + ox;
            float y1 = Float.intBitsToFloat(v[i1 + 1]) + oy;
            float z1 = Float.intBitsToFloat(v[i1 + 2]) + oz;
            float u1 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i1 + 4]) : 0f;
            float v1 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i1 + 5]) : 0f;

            int i2 = step * 2;
            float x2 = Float.intBitsToFloat(v[i2]) + ox;
            float y2 = Float.intBitsToFloat(v[i2 + 1]) + oy;
            float z2 = Float.intBitsToFloat(v[i2 + 2]) + oz;
            float u2 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i2 + 4]) : 0f;
            float v2 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i2 + 5]) : 0f;

            int i3 = step * 3;
            float x3 = Float.intBitsToFloat(v[i3]) + ox;
            float y3 = Float.intBitsToFloat(v[i3 + 1]) + oy;
            float z3 = Float.intBitsToFloat(v[i3 + 2]) + oz;
            float u3 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i3 + 4]) : 0f;
            float v3 = cutFlag > 0.5f ? Float.intBitsToFloat(v[i3 + 5]) : 0f;

            if (triAreaSq(x0, y0, z0, x1, y1, z1, x2, y2, z2) > 1e-9f) {
                dst.pushTri(x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, cutFlag);
            }
            if (triAreaSq(x0, y0, z0, x2, y2, z2, x3, y3, z3) > 1e-9f) {
                dst.pushTri(x0, y0, z0, u0, v0, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3, cutFlag);
            }
        }
    }

    private static float triAreaSq(float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz) {
        float abx = bx - ax, aby = by - ay, abz = bz - az;
        float acx = cx - ax, acy = cy - ay, acz = cz - az;
        float nx = aby * acz - abz * acy;
        float ny = abz * acx - abx * acz;
        float nz = abx * acy - aby * acx;
        return nx * nx + ny * ny + nz * nz;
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

    private static boolean hasShadowGeometry(RendererBackend.Section sec) {
        var shared = sec.sharedInstances();
        if (!shared.isEmpty()) {
            for (int i = 0, sz = shared.size(); i < sz; i++) {
                var subs = shared.get(i).mesh().submeshes();
                for (int j = 0, ssz = subs.size(); j < ssz; j++) {
                    var sub = subs.get(j);
                    if (!sub.translucent() && !sub.materialId().equals("translucent")
                            && !sub.materialId().endsWith(":translucent") && !sub.materialId().startsWith("decal:")) {
                        return true;
                    }
                }
            }
            return false;
        }
        var subs = sec.submeshes();
        for (int i = 0, sz = subs.size(); i < sz; i++) {
            var mesh = subs.get(i);
            if (!mesh.translucent() && !mesh.material().equals("translucent")
                    && !mesh.material().endsWith(":translucent") && !mesh.material().startsWith("decal:")) {
                return true;
            }
        }
        return false;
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

    private static long computeMultiInstanceShadowKey(List<RendererBackend.SharedInstance> instances) {
        long h = 0x9E3779B97F4A7C15L ^ instances.size();
        for (int i = 0, n = instances.size(); i < n; i++) {
            RendererBackend.SharedInstance inst = instances.get(i);
            h = h * 0xBF58476D1CE4E5B9L + System.identityHashCode(inst.mesh());
            h = h * 31L + inst.localPose().hashCode();
        }
        return h == 0L ? 1L : h;
    }

    /** Shares packed shadow triangles & GPU shadow VBO across all carriages/bogeys with identical sub-instances. */
    private PackedShadow getOrPackMultiInstanceShadowVertsShared(
            long contentKey, List<RendererBackend.SharedInstance> instances) {
        PackedShadow cached = sharedMultiInstanceShadowCache.get(contentKey);
        if (cached != null) {
            return cached;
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
            if (sharedMultiInstanceShadowCache.size() > 512) sharedMultiInstanceShadowCache.clear();
            sharedMultiInstanceShadowCache.put(contentKey, PackedShadow.EMPTY);
            return PackedShadow.EMPTY;
        }
        float[] verts = new float[totalTris * 3 * GpuShadowMap.TRI_STRIDE_FLOATS];
        int opCursor = 0;
        int cutCursor = opaqueTris * 3 * GpuShadowMap.TRI_STRIDE_FLOATS;
        for (var inst : instances) {
            var tris = inst.mesh().triangles();
            Pose lp = inst.localPose();
            boolean linId = lp == Pose.IDENTITY || lp.isLinearIdentity();
            boolean identity = lp == Pose.IDENTITY || (linId && lp.translation().equals(Vec.ZERO));
            boolean transOnly = !identity && linId;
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
        if (sharedMultiInstanceShadowCache.size() > 512) sharedMultiInstanceShadowCache.clear();
        sharedMultiInstanceShadowCache.put(contentKey, packed);
        return packed;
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
            boolean linId = lp == Pose.IDENTITY || lp.isLinearIdentity();
            boolean identity = lp == Pose.IDENTITY || (linId && lp.translation().equals(Vec.ZERO));
            boolean transOnly = !identity && linId;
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

    private CachedDeformedShadow getOrPackDeformedShadowVerts(long group, RendererBackend.Section sec, List<Triangle> tris) {
        CachedDeformedShadow prev = deformedShadowCache.get(group);
        if (prev != null && prev.trisRef == tris) {
            return prev;
        }
        int opaqueCount = 0;
        for (var mesh : sec.submeshes()) {
            if (mesh.translucent() || mesh.material().equals("translucent")
                    || mesh.material().endsWith(":translucent") || mesh.material().startsWith("decal:")) {
                continue;
            }
            opaqueCount += Math.max(0, Math.min(mesh.end(), tris.size()) - mesh.start());
        }
        if (opaqueCount == 0) {
            CachedDeformedShadow empty = new CachedDeformedShadow(tris, nextDeformedShadowRev++, PackedShadow.EMPTY);
            deformedShadowCache.put(group, empty);
            return empty;
        }
        float[] verts = new float[opaqueCount * 3 * GpuShadowMap.TRI_STRIDE_FLOATS];
        int o = 0;
        for (var mesh : sec.submeshes()) {
            if (mesh.translucent() || mesh.material().equals("translucent")
                    || mesh.material().endsWith(":translucent") || mesh.material().startsWith("decal:")) {
                continue;
            }
            int end = Math.min(mesh.end(), tris.size());
            for (int i = mesh.start(); i < end; i++) {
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
        CachedDeformedShadow built = new CachedDeformedShadow(tris, nextDeformedShadowRev++, packed);
        deformedShadowCache.put(group, built);
        return built;
    }

    private void writePoseToColumnMajorMat4(Pose p, float[] out) {
        float[] m = linearScratch;
        p.writeLinear3x3(m);
        Vec t = p.translation();
        out[0] = m[0];          out[1] = m[1];          out[2] = m[2];          out[3] = 0f;
        out[4] = m[3];          out[5] = m[4];          out[6] = m[5];          out[7] = 0f;
        out[8] = m[6];          out[9] = m[7];          out[10] = m[8];         out[11] = 0f;
        out[12] = (float) t.x(); out[13] = (float) t.y(); out[14] = (float) t.z(); out[15] = 1f;
    }

    private float[] poseToColumnMajorMat4(Pose p) {
        float[] out = new float[16];
        writePoseToColumnMajorMat4(p, out);
        return out;
    }
}
