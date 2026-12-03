package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.mc.RenderSettings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.InventoryMenu;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static org.lwjgl.opengl.GL45C.*;

/**
 * Pure-Geometry GPU Shadow Engine (ZERO voxel grids!):
 * 1. 2048x2048 Non-Linear Distorted GPU Sun/Moon Shadow Map (160-block radius = 320-block diameter) for PCSS soft shadows.
 * 2. 4096x3072 Exact-Geometry 6-Face Perspective Cubemap Point-Light Shadow Atlas (32 shadowed lamps x 6 faces @ 256x256, 24-bit depth)
 *    reusing the exact same VRAM VBOs (instanced terrain AABBs + static CRH1/CRH2 shells, rounded cut windows, cached
 *    HeXie models + persistent local GPU VBOs for moving Create trains).
 *    Static lamps cache their 6 shadow faces in VRAM (0.00 ms/frame on steady frames!) and only re-render when geometry
 *    or a lamp moves — giving millimeter-accurate shadows through thin curved walls & window cutouts with ZERO light bleed!
 */
final class GpuShadowMap {
    record GeometryRange(int first, int count, float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {}
    record PackedStaticTris(float[] opaqueVerts, int opaqueVertCount, List<GeometryRange> opaqueRanges,
                            float[] cutoutVerts, int cutoutVertCount, List<GeometryRange> cutoutRanges,
                            long signature) {
        static final PackedStaticTris EMPTY = new PackedStaticTris(
                new float[0], 0, List.of(), new float[0], 0, List.of(), 0L);
    }

    static final float SHADOW_DEPTH_HALF = 192.0f;

    static final int MAX_POINT_LAMPS = ForwardLight.MAX_POINT_LAMPS; // 512
    static final int POINT_COLS = ForwardLight.POINT_ATLAS_COLS;   // 64
    static final int POINT_ROWS = ForwardLight.POINT_ATLAS_ROWS;   // 48 (64*48 = 3072 tiles = 512 lamps x 6 faces)
    static final float POINT_NEAR = 0.14f;
    private static final double SLOT_HYSTERESIS_BLOCKS = 4.0;
    private static final double MAX_POINT_LAMP_RANGE = 136.0;
    private static final int GRID_W = ForwardLight.GRID_X * ForwardLight.GRID_TEXELS_PER_CELL; // 32 * 6 = 192
    private static final int GRID_H = ForwardLight.GRID_Y * ForwardLight.GRID_Z;               // 12 * 32 = 384
    private static final int CELL_MAX_LAMPS = ForwardLight.GRID_TEXELS_PER_CELL * 4;           // 24 lamps per 8x8x8 cell

    private static final String BOX_VS = """
        #version 450 core
        layout(location = 0) in vec3 a_Corner;
        layout(location = 1) in vec3 a_Lo;
        layout(location = 2) in vec3 a_Hi;
        uniform mat4 u_SunMat;
        uniform vec3 u_CamOrigin;
        void main() {
            vec3 relPos = mix(a_Lo, a_Hi, a_Corner) - u_CamOrigin;
            vec4 clip = u_SunMat * vec4(relPos, 1.0);
            float r2 = dot(clip.xy, clip.xy);
            clip.xy /= (0.35 + 0.65 * sqrt(r2 + 0.0025));
            clip.z *= 0.5;
            gl_Position = clip;
        }
        """;

    static final int TRI_STRIDE_FLOATS = 6; // x, y, z, u, v, cutoutFlag
    static final int TRI_STRIDE_BYTES = TRI_STRIDE_FLOATS * Float.BYTES;

    private static final String TRI_OPAQUE_VS = """
        #version 450 core
        layout(location = 0) in vec3 a_Pos;
        uniform mat4 u_SunMat;
        uniform mat4 u_ModelMat;
        uniform vec3 u_CamOrigin;
        void main() {
            vec3 worldPos = (u_ModelMat * vec4(a_Pos, 1.0)).xyz;
            vec3 relPos = worldPos - u_CamOrigin;
            vec4 clip = u_SunMat * vec4(relPos, 1.0);
            float r2 = dot(clip.xy, clip.xy);
            clip.xy /= (0.35 + 0.65 * sqrt(r2 + 0.0025));
            clip.z *= 0.5;
            gl_Position = clip;
        }
        """;

    private static final String TRI_VS = """
        #version 450 core
        layout(location = 0) in vec3 a_Pos;
        layout(location = 1) in vec2 a_Uv;
        layout(location = 2) in float a_Cutout;
        uniform mat4 u_SunMat;
        uniform mat4 u_ModelMat;
        uniform vec3 u_CamOrigin;
        out vec2 v_Uv;
        out float v_Cutout;
        void main() {
            vec3 worldPos = (u_ModelMat * vec4(a_Pos, 1.0)).xyz;
            vec3 relPos = worldPos - u_CamOrigin;
            vec4 clip = u_SunMat * vec4(relPos, 1.0);
            float r2 = dot(clip.xy, clip.xy);
            clip.xy /= (0.35 + 0.65 * sqrt(r2 + 0.0025));
            clip.z *= 0.5;
            v_Uv = a_Uv;
            v_Cutout = a_Cutout;
            gl_Position = clip;
        }
        """;

    // Linear 90-degree perspective shaders for point-light cubemap faces (zero curved-edge distortion on long walls!)
    private static final String POINT_BOX_VS = """
        #version 450 core
        layout(location = 0) in vec3 a_Corner;
        layout(location = 1) in vec3 a_Lo;
        layout(location = 2) in vec3 a_Hi;
        uniform mat4 u_FaceMat;
        uniform vec3 u_LampOrigin;
        void main() {
            vec3 relPos = mix(a_Lo, a_Hi, a_Corner) - u_LampOrigin;
            gl_Position = u_FaceMat * vec4(relPos, 1.0);
        }
        """;

    private static final String POINT_TRI_OPAQUE_VS = """
        #version 450 core
        layout(location = 0) in vec3 a_Pos;
        uniform mat4 u_FaceMat;
        uniform mat4 u_ModelMat;
        uniform vec3 u_LampOrigin;
        void main() {
            vec3 worldPos = (u_ModelMat * vec4(a_Pos, 1.0)).xyz;
            gl_Position = u_FaceMat * vec4(worldPos - u_LampOrigin, 1.0);
        }
        """;

    private static final String POINT_TRI_VS = """
        #version 450 core
        layout(location = 0) in vec3 a_Pos;
        layout(location = 1) in vec2 a_Uv;
        layout(location = 2) in float a_Cutout;
        uniform mat4 u_FaceMat;
        uniform mat4 u_ModelMat;
        uniform vec3 u_LampOrigin;
        out vec2 v_Uv;
        out float v_Cutout;
        void main() {
            vec3 worldPos = (u_ModelMat * vec4(a_Pos, 1.0)).xyz;
            v_Uv = a_Uv;
            v_Cutout = a_Cutout;
            gl_Position = u_FaceMat * vec4(worldPos - u_LampOrigin, 1.0);
        }
        """;

    private static final String DEPTH_FS = """
        #version 450 core
        void main() {}
        """;

    private static final String TRI_DEPTH_FS = """
        #version 450 core
        in vec2 v_Uv;
        in float v_Cutout;
        uniform sampler2D u_Atlas;
        void main() {
            if (v_Cutout > 0.5 && texture(u_Atlas, v_Uv).a < 0.5) discard;
        }
        """;

    // Unit cube (36 vertices, 12 triangles, coords in {0, 1})
    private static final float[] UNIT_CUBE = {
        // -Z
        0,0,0, 0,1,0, 1,1,0,  0,0,0, 1,1,0, 1,0,0,
        // +Z
        0,0,1, 1,1,1, 0,1,1,  0,0,1, 1,0,1, 1,1,1,
        // -X
        0,0,0, 0,0,1, 0,1,1,  0,0,0, 0,1,1, 0,1,0,
        // +X
        1,0,0, 1,1,1, 1,0,1,  1,0,0, 1,1,0, 1,1,1,
        // -Y
        0,0,0, 1,0,1, 0,0,1,  0,0,0, 1,0,0, 1,0,1,
        // +Y
        0,1,0, 0,1,1, 1,1,1,  0,1,0, 1,1,1, 1,1,0
    };

    // Exact 6 cubemap face lookAt matrices (verified to 2e-16 against ForwardLight GLSL selector!)
    private static final Matrix4f[] FACE_VIEWS = {
        new Matrix4f().lookAt(0, 0, 0,  1,  0,  0,  0, -1,  0), // 0: +X
        new Matrix4f().lookAt(0, 0, 0, -1,  0,  0,  0, -1,  0), // 1: -X
        new Matrix4f().lookAt(0, 0, 0,  0,  1,  0,  0,  0,  1), // 2: +Y
        new Matrix4f().lookAt(0, 0, 0,  0, -1,  0,  0,  0, -1), // 3: -Y
        new Matrix4f().lookAt(0, 0, 0,  0,  0,  1,  0, -1,  0), // 4: +Z
        new Matrix4f().lookAt(0, 0, 0,  0,  0, -1,  0, -1,  0)  // 5: -Z
    };

    private static final class CachedDynVbo {
        int vbo;
        long contentRev;
        int opaqueVertexCount;
        int cutoutVertexCount;
        int vertexCount;
        long lastUsedFrame;
        float minX, minY, minZ, maxX, maxY, maxZ;
        float[] lastMatRef;
        double[] cachedBounds;
        long cachedMatSig;
    }

    private static final class PointSlot {
        boolean occupied;
        boolean rendered;
        int renderedFaceMask; // 6-bit mask (0x3F when all 6 faces are complete!)
        int dirtyFaceMask;    // faces queued for refresh while keeping previous completed cubemap valid
        long lampId;
        double px, py, pz, radius;
        double renderedPx, renderedPy, renderedPz;
        long lastBoxSig = Long.MIN_VALUE;
        long lastTriSig = Long.MIN_VALUE;
        long lastDynSig = Long.MIN_VALUE;
        long lastUsedFrame;
    }

    private int fbo, depthTex, compareSampler, rawSampler;
    private int pointFbo, pointAtlasTex, pointCompareSampler;
    private int lampDataTex, lightGridTex;
    private int sunRes = 2048;
    private float sunRadius = 128.0f;
    private int pointTileSize = 128;

    private int boxProg, boxVao, unitCubeVbo, boxInstanceVbo, boxInstanceCap, boxCount;
    private int boxLocSunMat, boxLocCamOrigin;
    private long lastBoxSig = Long.MIN_VALUE;
    private List<GeometryRange> boxRanges = List.of();

    private int triOpaqueProg, triOpLocSunMat, triOpLocModelMat, triOpLocCamOrigin;
    private int triProg, triVao;
    private int staticOpaqueTriVbo, staticOpaqueTriCap, staticOpaqueTriVerts;
    private int staticCutoutTriVbo, staticCutoutTriCap, staticCutoutTriVerts;
    private int triLocSunMat, triLocModelMat, triLocCamOrigin;
    private long lastStaticTriSig = Long.MIN_VALUE;
    private List<GeometryRange> opaqueTriRanges = List.of();
    private List<GeometryRange> cutoutTriRanges = List.of();

    private int pointBoxProg, pBoxLocFaceMat, pBoxLocOrigin;
    private int pointTriOpaqueProg, pTriOpLocFaceMat, pTriOpLocModelMat, pTriOpLocOrigin;
    private int pointTriProg, pTriLocFaceMat, pTriLocModelMat, pTriLocOrigin;

    private final Map<Long, CachedDynVbo> dynVbos = new HashMap<>();
    private final PointSlot[] pointSlots = new PointSlot[MAX_POINT_LAMPS];
    private final Matrix4f sunMatrix = new Matrix4f();
    private final Matrix4f faceProj = new Matrix4f();
    private final Matrix4f faceVp = new Matrix4f();
    private final float[] sunMatrixArr = new float[16];
    private final float[] faceVpArr = new float[16];
    private final float[] identityArr = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private final float[] lampDataBuf = new float[MAX_POINT_LAMPS * 2 * 4];
    private final short[] lightGridBuf = new short[GRID_W * GRID_H * 4];
    private final float[] cellLampScoreBuf = new float[GRID_W * GRID_H * 4];
    private final int[] cellCountBuf = new int[ForwardLight.GRID_X * ForwardLight.GRID_Y * ForwardLight.GRID_Z];
    private float[] scratch = new float[0];
    private java.nio.ByteBuffer directUploadBuf;
    private java.nio.FloatBuffer directUploadFloats;

    private java.nio.ByteBuffer ensureDirectUploadFloats(int floatCount) {
        int bytes = floatCount * Float.BYTES;
        if (directUploadBuf == null || directUploadBuf.capacity() < bytes) {
            if (directUploadBuf != null) org.lwjgl.system.MemoryUtil.memFree(directUploadBuf);
            directUploadBuf = org.lwjgl.system.MemoryUtil.memAlloc(Math.max(bytes, 262144))
                    .order(java.nio.ByteOrder.nativeOrder());
            directUploadFloats = directUploadBuf.asFloatBuffer();
        }
        directUploadBuf.clear().limit(bytes);
        return directUploadBuf;
    }

    private void uploadFloatSlice(int vbo, float[] src, int floatCount, boolean realloc) {
        java.nio.ByteBuffer buf = ensureDirectUploadFloats(floatCount);
        directUploadFloats.clear();
        directUploadFloats.put(src, 0, floatCount);
        buf.position(0).limit(floatCount * Float.BYTES);
        if (realloc) {
            glNamedBufferData(vbo, buf, GL_DYNAMIC_DRAW);
        } else {
            glNamedBufferSubData(vbo, 0L, buf);
        }
    }
    private long renderFrame;
    private Vec renderedOrigin = Vec.ZERO;
    private Vec gridOrigin = Vec.ZERO;
    private long lastUploadSig = Long.MIN_VALUE;
    private long lastSunSig = Long.MIN_VALUE;
    private List<double[]> prevDynBounds = List.of();
    private boolean sunValid;
    private boolean pointValid;
    private List<ForwardLight.ShadowedLamp> publishedPointLamps = List.of();

    GpuShadowMap() {
        for (int i = 0; i < MAX_POINT_LAMPS; i++) pointSlots[i] = new PointSlot();
    }

    int depthTexture() { return depthTex; }
    int compareSampler() { return compareSampler; }
    int rawSampler() { return rawSampler; }
    int pointAtlasTexture() { return pointAtlasTex; }
    int pointCompareSampler() { return pointCompareSampler; }
    int lampDataTexture() { return lampDataTex; }
    int lightGridTexture() { return lightGridTex; }
    float[] sunMatrixArray() { return sunMatrixArr; }
    float sunRange() { return sunRadius; }
    Vec renderedOrigin() { return renderedOrigin; }
    Vec gridOrigin() { return gridOrigin; }
    boolean isSunValid() { return sunValid && depthTex != 0; }
    boolean isPointValid() { return pointValid && pointAtlasTex != 0 && lampDataTex != 0 && lightGridTex != 0 && !publishedPointLamps.isEmpty(); }
    int publishedPointLampCount() { return publishedPointLamps.size(); }
    int boxCount() { return boxCount; }
    int staticTriCount() { return (staticOpaqueTriVerts + staticCutoutTriVerts) / 3; }

    void render(Vec focus, RenderSettings settings, ForwardLight.Sun sun,
                List<ForwardLight.Box> terrainBoxes, List<GeometryRange> terrainBoxRanges, long boxSig,
                PackedStaticTris staticTris,
                List<ClientRenderState.DynamicShadowMesh> dynamicMeshes,
                List<ForwardLight.Lamp> sortedLamps,
                List<double[]> dirtyStaticBounds) {
        if (focus == null || settings == null || settings.isDisabled()) {
            sunValid = false;
            pointValid = false;
            publishedPointLamps = List.of();
            return;
        }
        int desiredCsmRes = Math.clamp(settings.get(RenderSettings.Field.CSM_RES), 0, Math.min(2048, ClientRenderState.maxTextureSize));
        int allocSunRes = desiredCsmRes > 0 ? Math.max(512, desiredCsmRes) : Math.max(512, sunRes);
        int desiredTileSize = ClientRenderState.maxTextureSize >= POINT_COLS * 128 ? 128 : 64;
        if (!ensureResources(allocSunRes, desiredTileSize)) {
            sunValid = false;
            pointValid = false;
            publishedPointLamps = List.of();
            return;
        }
        renderFrame++;
        double ox = Math.floor(focus.x());
        double oy = Math.floor(focus.y());
        double oz = Math.floor(focus.z());
        renderedOrigin = new Vec(ox, oy, oz);

        // Upload static terrain boxes & exact static triangles ONLY when sections change (zero CPU work on steady frames!)
        if (boxSig != lastBoxSig) {
            uploadBoxes(terrainBoxes);
            boxRanges = terrainBoxRanges == null ? List.of() : terrainBoxRanges;
            lastBoxSig = boxSig;
        }
        PackedStaticTris packedStatic = staticTris == null ? PackedStaticTris.EMPTY : staticTris;
        long staticTriSig = packedStatic.signature();
        if (staticTriSig != lastStaticTriSig) {
            uploadPackedStaticTris(packedStatic);
            opaqueTriRanges = packedStatic.opaqueRanges() == null ? List.of() : packedStatic.opaqueRanges();
            cutoutTriRanges = packedStatic.cutoutRanges() == null ? List.of() : packedStatic.cutoutRanges();
            lastStaticTriSig = staticTriSig;
        }

        int mapFacesBudget = Math.max(0, settings.get(RenderSettings.Field.MAP_FACES));
        int desiredCsmDist = Math.clamp(settings.get(RenderSettings.Field.CSM_DISTANCE), 0, 160);
        boolean wantSun = sun != null && !sun.color().equals(Vec.ZERO) && sun.direction().y() > 0.008
                && desiredCsmRes > 0 && desiredCsmDist > 0 && mapFacesBudget > 0;
        if (wantSun) sunRadius = desiredCsmDist;

        // Upload/resolve persistent local VBOs for moving Create trains once per frame and compute world AABBs
        var activeDynVbos = new ArrayList<CachedDynVbo>(dynamicMeshes == null ? 0 : dynamicMeshes.size());
        var activeDynMats = new ArrayList<float[]>(dynamicMeshes == null ? 0 : dynamicMeshes.size());
        var curDynBounds = new ArrayList<double[]>(dynamicMeshes == null ? 0 : dynamicMeshes.size());
        double sunBound = sunRadius + 24.0;
        double sunMinX = ox - sunBound, sunMaxX = ox + sunBound;
        double sunMinZ = oz - sunBound, sunMaxZ = oz + sunBound;
        long dynSig = 17L;
        long sunDynSig = 17L;
        if (dynamicMeshes != null && !dynamicMeshes.isEmpty()) {
            for (var dm : dynamicMeshes) {
                CachedDynVbo cv = getOrUploadDynVbo(dm);
                if (cv == null || cv.vertexCount <= 0) continue;
                float[] m = dm.modelMatrix();
                activeDynVbos.add(cv);
                activeDynMats.add(m);
                double[] worldB;
                long matSig;
                if (cv.lastMatRef == m && cv.cachedBounds != null) {
                    worldB = cv.cachedBounds;
                    matSig = cv.cachedMatSig;
                } else {
                    worldB = transformBounds(cv, m);
                    matSig = 17L;
                    for (int k = 0; k < 16; k++) matSig = matSig * 31L + Math.round(m[k] * 16.0f);
                    cv.lastMatRef = m;
                    cv.cachedBounds = worldB;
                    cv.cachedMatSig = matSig;
                }
                curDynBounds.add(worldB);
                dynSig = dynSig * 31L + dm.meshKey();
                dynSig = dynSig * 31L + dm.contentRev();
                dynSig = dynSig * 31L + matSig;
                if (worldB[3] >= sunMinX && worldB[0] <= sunMaxX && worldB[5] >= sunMinZ && worldB[2] <= sunMaxZ) {
                    sunDynSig = sunDynSig * 31L + dm.meshKey();
                    sunDynSig = sunDynSig * 31L + dm.contentRev();
                    sunDynSig = sunDynSig * 31L + matSig;
                }
            }
        }

        int pointFacesBudget = Math.max(0, mapFacesBudget - (wantSun ? 1 : 0));
        boolean allowPoints = settings.get(RenderSettings.Field.POINT_LIGHTS) != 0 && mapFacesBudget > 0;
        int maxLampsAllowed = Math.min(MAX_POINT_LAMPS, Math.max(0, settings.get(RenderSettings.Field.ACTIVE_LIGHTS)));

        // Assign cubemap shadow slots to up to 512 active lamps (within 136 blocks of camera) with slot hysteresis
        // and strict MAP_FACES per-frame budgeting (12 LOW / 30 MEDIUM / 60 HIGH)!
        var selectedLamps = new ArrayList<ForwardLight.ShadowedLamp>(Math.min(maxLampsAllowed, 128));
        record FaceJob(int slotIdx, int faceMask, boolean initialBuild) {}
        var faceJobs = new ArrayList<FaceJob>(16);

        if (allowPoints && maxLampsAllowed > 0 && sortedLamps != null && !sortedLamps.isEmpty()) {
            var occupiedByLampId = new HashMap<Long, Integer>(MAX_POINT_LAMPS * 2);
            for (int s = 0; s < MAX_POINT_LAMPS; s++) {
                if (pointSlots[s].occupied && pointSlots[s].rendered) {
                    occupiedByLampId.put(pointSlots[s].lampId, s);
                }
            }

            record LampCand(ForwardLight.Lamp lamp, double effDist) {}
            var cands = new ArrayList<LampCand>(Math.min(sortedLamps.size(), maxLampsAllowed));
            double maxRangeSq = MAX_POINT_LAMP_RANGE * MAX_POINT_LAMP_RANGE;
            for (int i = 0; i < sortedLamps.size(); i++) {
                var lamp = sortedLamps.get(i);
                var src = lamp.source();
                if (!src.enabled() || src.intensity() <= 0.0 || src.radius() <= 0.25) continue;
                Vec d = lamp.position().minus(focus);
                double d2 = d.dot(d);
                if (d2 > maxRangeSq) continue;
                double dist = Math.sqrt(d2);
                double effDist = occupiedByLampId.containsKey(src.lightId())
                        ? Math.max(0.0, dist - SLOT_HYSTERESIS_BLOCKS) : dist;
                cands.add(new LampCand(lamp, effDist));
            }
            if (cands.size() > maxLampsAllowed) {
                cands.sort(Comparator.comparingDouble(LampCand::effDist));
            }

            int count = Math.min(cands.size(), maxLampsAllowed);
            var assigned = new boolean[MAX_POINT_LAMPS];
            var pending = new ArrayList<ForwardLight.Lamp>(count);
            var matchedSlot = new int[count];
            Arrays.fill(matchedSlot, -1);
            for (int i = 0; i < count; i++) pending.add(cands.get(i).lamp);

            // Pass 1: preserve existing cubemap slots so static lamps stay cached at 0 ms/frame!
            for (int i = 0; i < pending.size(); i++) {
                long id = pending.get(i).source().lightId();
                Integer existing = occupiedByLampId.get(id);
                if (existing != null && !assigned[existing]) {
                    assigned[existing] = true;
                    matchedSlot[i] = existing;
                    continue;
                }
                for (int s = 0; s < MAX_POINT_LAMPS; s++) {
                    if (!assigned[s] && pointSlots[s].occupied && pointSlots[s].lampId == id) {
                        assigned[s] = true;
                        matchedSlot[i] = s;
                        break;
                    }
                }
            }

            // Pass 2: allocate free or LRU slots for newly visible lamps
            for (int i = 0; i < pending.size(); i++) {
                if (matchedSlot[i] >= 0) continue;
                int best = -1;
                long oldest = Long.MAX_VALUE;
                for (int s = 0; s < MAX_POINT_LAMPS; s++) {
                    if (assigned[s]) continue;
                    if (!pointSlots[s].occupied) {
                        best = s;
                        break;
                    }
                    if (pointSlots[s].lastUsedFrame < oldest) {
                        oldest = pointSlots[s].lastUsedFrame;
                        best = s;
                    }
                }
                if (best < 0) break;
                assigned[best] = true;
                matchedSlot[i] = best;
            }

            // Pass 3: update slot state, invalidate moved/reassigned slots, and queue face jobs strictly within MAP_FACES!
            // Note: pending is already nearest-first, so urgentSlots & movedRefreshSlots preserve nearest-camera priority!
            var urgentSlots = new ArrayList<Integer>();
            var movedRefreshSlots = new ArrayList<Integer>();
            var refreshSlots = new ArrayList<Integer>();
            for (int i = 0; i < pending.size(); i++) {
                int s = matchedSlot[i];
                if (s < 0) continue;
                var lamp = pending.get(i);
                var slot = pointSlots[s];
                long id = lamp.source().lightId();
                double lx = lamp.position().x(), ly = lamp.position().y(), lz = lamp.position().z();
                double lr = Math.max(2.0, lamp.source().radius());
                boolean reassigned = !slot.occupied || slot.lampId != id;
                double distFromCam = Math.hypot(lx - focus.x(), lz - focus.z());
                double moveThresh = distFromCam > 24.0 ? 0.32 : 0.14;
                double movedDist = reassigned ? 0.0
                        : Math.abs(slot.renderedPx - lx) + Math.abs(slot.renderedPy - ly) + Math.abs(slot.renderedPz - lz);
                boolean moved = !reassigned && (movedDist > moveThresh || Math.abs(slot.radius - lr) > 0.08);
                if (reassigned) {
                    // Brand-new or reassigned slot: never sample an evicted lamp's stale cubemap!
                    slot.rendered = false;
                    slot.renderedFaceMask = 0;
                    slot.dirtyFaceMask = 0x3F;
                    slot.renderedPx = lx; slot.renderedPy = ly; slot.renderedPz = lz;
                } else if (moved) {
                    // Existing moving train lamp: keep last valid cubemap visible (zero flicker!) and refresh immediately.
                    slot.dirtyFaceMask = 0x3F;
                }
                boolean staticWorldDirty = false;
                if (slot.lastBoxSig != boxSig || slot.lastTriSig != staticTriSig) {
                    if (slot.lastBoxSig == Long.MIN_VALUE || dirtyStaticBounds == null
                            || intersectsAny(lx, ly, lz, lr + 1.0, dirtyStaticBounds)) {
                        staticWorldDirty = true;
                    } else {
                        // Static change occurred outside this lamp's radius -> keep cached cubemap at 0.00 ms/frame!
                        slot.lastBoxSig = boxSig;
                        slot.lastTriSig = staticTriSig;
                    }
                }
                boolean dynWorldDirty = false;
                if (slot.lastDynSig != dynSig) {
                    if (slot.lastDynSig == Long.MIN_VALUE
                            || intersectsAny(lx, ly, lz, lr + 1.0, curDynBounds)
                            || intersectsAny(lx, ly, lz, lr + 1.0, prevDynBounds)) {
                        dynWorldDirty = true;
                    } else {
                        // Moving train is outside this static lamp's radius -> keep cached cubemap at 0.00 ms/frame!
                        slot.lastDynSig = dynSig;
                    }
                }
                if (staticWorldDirty || dynWorldDirty) {
                    slot.dirtyFaceMask = 0x3F;
                }
                slot.occupied = true;
                slot.lampId = id;
                slot.px = lx; slot.py = ly; slot.pz = lz; slot.radius = lr;
                slot.lastUsedFrame = renderFrame;
                if (!slot.rendered) {
                    urgentSlots.add(s);
                } else if (moved && movedDist > 1.0) {
                    movedRefreshSlots.add(s);
                } else if (slot.dirtyFaceMask != 0) {
                    refreshSlots.add(s);
                }
            }

            int remainingFaces = pointFacesBudget;
            var willComplete = new boolean[MAX_POINT_LAMPS];
            for (int s : urgentSlots) {
                if (remainingFaces <= 0) break;
                PointSlot slot = pointSlots[s];
                int missing = (~slot.renderedFaceMask) & 0x3F;
                int maskToRender = takeFaceBits(missing, remainingFaces);
                int countBits = Integer.bitCount(maskToRender);
                if (countBits > 0) {
                    faceJobs.add(new FaceJob(s, maskToRender, true));
                    remainingFaces -= countBits;
                    if ((slot.renderedFaceMask | maskToRender) == 0x3F) {
                        willComplete[s] = true;
                    }
                }
            }
            // Fast-moving train lamps get high priority & dynamic budget so interior/headlight shadows never lag,
            // while static station-lamp refreshes stay strictly capped at 6 faces/frame so dense stations never lag!
            int movingBudget = Math.min(remainingFaces, Math.max(18, pointFacesBudget / 2));
            for (int s : movedRefreshSlots) {
                if (movingBudget <= 0) break;
                PointSlot slot = pointSlots[s];
                int maskToRender = takeFaceBits(slot.dirtyFaceMask & 0x3F, movingBudget);
                int countBits = Integer.bitCount(maskToRender);
                if (countBits > 0) {
                    faceJobs.add(new FaceJob(s, maskToRender, false));
                    movingBudget -= countBits;
                    remainingFaces -= countBits;
                }
            }
            int staticRefreshBudget = Math.min(remainingFaces, 6);
            for (int s : refreshSlots) {
                if (staticRefreshBudget <= 0) break;
                PointSlot slot = pointSlots[s];
                int maskToRender = takeFaceBits(slot.dirtyFaceMask & 0x3F, staticRefreshBudget);
                int countBits = Integer.bitCount(maskToRender);
                if (countBits > 0) {
                    faceJobs.add(new FaceJob(s, maskToRender, false));
                    staticRefreshBudget -= countBits;
                }
            }

            for (int i = 0; i < pending.size(); i++) {
                int s = matchedSlot[i];
                if (s < 0) continue;
                if (pointSlots[s].rendered || willComplete[s]) {
                    selectedLamps.add(new ForwardLight.ShadowedLamp(pending.get(i), s));
                }
            }
        }
        prevDynBounds = curDynBounds.isEmpty() ? List.of() : curDynBounds;
        publishedPointLamps = selectedLamps.isEmpty() ? List.of() : List.copyOf(selectedLamps);
        pointValid = !publishedPointLamps.isEmpty();

        // Update 512-lamp RGBA32F data texture + 32x12x32 RGBA16UI 3D spatial light grid (0.00 ms when unchanged!)
        if (pointValid) {
            uploadLampGridAndData(focus, renderedOrigin, publishedPointLamps);
        }

        long sunSig = 17L;
        if (wantSun) {
            sunSig = sunSig * 31L + (long) ox;
            sunSig = sunSig * 31L + (long) oy;
            sunSig = sunSig * 31L + (long) oz;
            sunSig = sunSig * 31L + Math.round(sun.direction().x() * 512.0);
            sunSig = sunSig * 31L + Math.round(sun.direction().y() * 512.0);
            sunSig = sunSig * 31L + Math.round(sun.direction().z() * 512.0);
            sunSig = sunSig * 31L + sunRes;
            sunSig = sunSig * 31L + Float.floatToIntBits(sunRadius);
            sunSig = sunSig * 31L + boxSig;
            sunSig = sunSig * 31L + staticTriSig;
            sunSig = sunSig * 31L + sunDynSig;
        }
        boolean needSunRender = wantSun && (!sunValid || sunSig != lastSunSig);
        if (!wantSun) sunValid = false;

        if (!needSunRender && faceJobs.isEmpty()) {
            evictStaleDynVbos();
            return;
        }

        // Zero-glGet* GL state setup via GlStateManager/RenderSystem (keeps MC's FBO, viewport, scissor & texture caches 100% in sync!)
        var mc = Minecraft.getInstance();
        try {
            BufferUploader.reset();
            if (mc != null && mc.getTextureManager() != null) {
                int atlasTex = mc.getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS).getId();
                GlStateManager._activeTexture(GL_TEXTURE0);
                GlStateManager._bindTexture(atlasTex);
                glBindSampler(0, 0);
            }
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL_LEQUAL);
            RenderSystem.depthMask(true);
            glClearDepth(1.0);
            RenderSystem.colorMask(false, false, false, false);
            glEnable(GL_POLYGON_OFFSET_FILL);

            // 1. Sun/Moon Distorted Shadow Map (cached when sun/camera-block/geometry/trains are unchanged!)
            if (needSunRender) {
                Vector3f sunDir = new Vector3f((float) sun.direction().x(), (float) sun.direction().y(), (float) sun.direction().z()).normalize();
                Vector3f up = Math.abs(sunDir.y) > 0.96f ? new Vector3f(0f, 0f, 1f) : new Vector3f(0f, 1f, 0f);
                Matrix4f view = new Matrix4f().lookAt(
                        sunDir.x * SHADOW_DEPTH_HALF, sunDir.y * SHADOW_DEPTH_HALF, sunDir.z * SHADOW_DEPTH_HALF,
                        0f, 0f, 0f,
                        up.x, up.y, up.z);
                Matrix4f proj = new Matrix4f().ortho(
                        -sunRadius, sunRadius,
                        -sunRadius, sunRadius,
                        1.0f, SHADOW_DEPTH_HALF * 2.0f + 64.0f);
                sunMatrix.set(proj).mul(view);
                sunMatrix.get(sunMatrixArr);

                GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                GlStateManager._viewport(0, 0, sunRes, sunRes);
                GlStateManager._disableScissorTest();
                glEnable(GL_DEPTH_CLAMP);
                glPolygonOffset(1.1f, 1.8f);
                glClear(GL_DEPTH_BUFFER_BIT);

                if (boxCount > 0) {
                    glUseProgram(boxProg);
                    glBindVertexArray(boxVao);
                    glUniformMatrix4fv(boxLocSunMat, false, sunMatrixArr);
                    glUniform3f(boxLocCamOrigin, (float) ox, (float) oy, (float) oz);
                    glDrawArraysInstanced(GL_TRIANGLES, 0, 36, boxCount);
                }
                if (staticOpaqueTriVerts > 0 && staticOpaqueTriVbo != 0) {
                    glUseProgram(triOpaqueProg);
                    glUniformMatrix4fv(triOpLocSunMat, false, sunMatrixArr);
                    glUniform3f(triOpLocCamOrigin, (float) ox, (float) oy, (float) oz);
                    glUniformMatrix4fv(triOpLocModelMat, false, identityArr);
                    glBindVertexArray(triVao);
                    glVertexArrayVertexBuffer(triVao, 0, staticOpaqueTriVbo, 0L, TRI_STRIDE_BYTES);
                    glDrawArrays(GL_TRIANGLES, 0, staticOpaqueTriVerts);
                }
                if (staticCutoutTriVerts > 0 && staticCutoutTriVbo != 0) {
                    glUseProgram(triProg);
                    glUniformMatrix4fv(triLocSunMat, false, sunMatrixArr);
                    glUniform3f(triLocCamOrigin, (float) ox, (float) oy, (float) oz);
                    glUniformMatrix4fv(triLocModelMat, false, identityArr);
                    glBindVertexArray(triVao);
                    glVertexArrayVertexBuffer(triVao, 0, staticCutoutTriVbo, 0L, TRI_STRIDE_BYTES);
                    glDrawArrays(GL_TRIANGLES, 0, staticCutoutTriVerts);
                }
                if (!activeDynVbos.isEmpty()) {
                    glBindVertexArray(triVao);
                    boolean boundOp = false, boundCut = false;
                    // Pass A: ALL opaque dynamic geometry within sun shadow range (zero-discard hardware Z-only!)
                    for (int i = 0; i < activeDynVbos.size(); i++) {
                        CachedDynVbo cv = activeDynVbos.get(i);
                        if (cv.opaqueVertexCount <= 0) continue;
                        double[] b = curDynBounds.get(i);
                        if (b[3] < sunMinX || b[0] > sunMaxX || b[5] < sunMinZ || b[2] > sunMaxZ) continue;
                        if (!boundOp) {
                            glUseProgram(triOpaqueProg);
                            glUniformMatrix4fv(triOpLocSunMat, false, sunMatrixArr);
                            glUniform3f(triOpLocCamOrigin, (float) ox, (float) oy, (float) oz);
                            boundOp = true;
                        }
                        glUniformMatrix4fv(triOpLocModelMat, false, activeDynMats.get(i));
                        glVertexArrayVertexBuffer(triVao, 0, cv.vbo, 0L, TRI_STRIDE_BYTES);
                        glDrawArrays(GL_TRIANGLES, 0, cv.opaqueVertexCount);
                    }
                    // Pass B: ONLY cutout triangles within sun shadow range run alpha-tested fragment discard!
                    for (int i = 0; i < activeDynVbos.size(); i++) {
                        CachedDynVbo cv = activeDynVbos.get(i);
                        if (cv.cutoutVertexCount <= 0) continue;
                        double[] b = curDynBounds.get(i);
                        if (b[3] < sunMinX || b[0] > sunMaxX || b[5] < sunMinZ || b[2] > sunMaxZ) continue;
                        if (!boundCut) {
                            glUseProgram(triProg);
                            glUniformMatrix4fv(triLocSunMat, false, sunMatrixArr);
                            glUniform3f(triLocCamOrigin, (float) ox, (float) oy, (float) oz);
                            boundCut = true;
                        }
                        glUniformMatrix4fv(triLocModelMat, false, activeDynMats.get(i));
                        glVertexArrayVertexBuffer(triVao, 0, cv.vbo, 0L, TRI_STRIDE_BYTES);
                        glDrawArrays(GL_TRIANGLES, cv.opaqueVertexCount, cv.cutoutVertexCount);
                    }
                }
                sunValid = true;
                lastSunSig = sunSig;
            } else if (!wantSun) {
                sunValid = false;
            }

            // 2. Dirty Point-Light Exact-Geometry Cubemap Faces (spatially + half-space culled to [L-R, L+R], strictly <= MAP_FACES!)
            if (!faceJobs.isEmpty()) {
                GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, pointFbo);
                GlStateManager._enableScissorTest();
                glDisable(GL_DEPTH_CLAMP); // clip geometry closer than POINT_NEAR=0.14 (avoids lamp self-occlusion!)
                glPolygonOffset(0.8f, 1.0f);

                float tanHalf = (pointTileSize + 4.0f) / pointTileSize;
                float fovRad = (float) (2.0 * Math.atan(tanHalf));
                var localBoxes = new ArrayList<GeometryRange>(16);
                var localOpaqueTris = new ArrayList<GeometryRange>(16);
                var localCutoutTris = new ArrayList<GeometryRange>(16);
                var localDyns = new ArrayList<Integer>(4);
                for (var job : faceJobs) {
                    int slotIdx = job.slotIdx;
                    PointSlot slot = pointSlots[slotIdx];
                    float lx = (float) slot.px, ly = (float) slot.py, lz = (float) slot.pz;
                    float far = (float) Math.max(2.0, slot.radius);
                    float rMinX = lx - far, rMaxX = lx + far;
                    float rMinY = ly - far, rMaxY = ly + far;
                    float rMinZ = lz - far, rMaxZ = lz + far;

                    // Pre-cull all world sections/groups/trains against lamp's 30x30x30 local cube ONCE per lamp!
                    localBoxes.clear();
                    for (int i = 0; i < boxRanges.size(); i++) {
                        var gr = boxRanges.get(i);
                        if (gr.maxX >= rMinX && gr.minX <= rMaxX
                                && gr.maxY >= rMinY && gr.minY <= rMaxY
                                && gr.maxZ >= rMinZ && gr.minZ <= rMaxZ) {
                            localBoxes.add(gr);
                        }
                    }
                    localOpaqueTris.clear();
                    for (int i = 0; i < opaqueTriRanges.size(); i++) {
                        var gr = opaqueTriRanges.get(i);
                        if (gr.maxX >= rMinX && gr.minX <= rMaxX
                                && gr.maxY >= rMinY && gr.minY <= rMaxY
                                && gr.maxZ >= rMinZ && gr.minZ <= rMaxZ) {
                            localOpaqueTris.add(gr);
                        }
                    }
                    localCutoutTris.clear();
                    for (int i = 0; i < cutoutTriRanges.size(); i++) {
                        var gr = cutoutTriRanges.get(i);
                        if (gr.maxX >= rMinX && gr.minX <= rMaxX
                                && gr.maxY >= rMinY && gr.minY <= rMaxY
                                && gr.maxZ >= rMinZ && gr.minZ <= rMaxZ) {
                            localCutoutTris.add(gr);
                        }
                    }
                    localDyns.clear();
                    for (int i = 0; i < curDynBounds.size(); i++) {
                        double[] b = curDynBounds.get(i);
                        if (b[3] >= rMinX && b[0] <= rMaxX
                                && b[4] >= rMinY && b[1] <= rMaxY
                                && b[5] >= rMinZ && b[2] <= rMaxZ) {
                            localDyns.add(i);
                        }
                    }

                    faceProj.setPerspective(fovRad, 1.0f, POINT_NEAR, far);

                    for (int face = 0; face < 6; face++) {
                        if ((job.faceMask & (1 << face)) == 0) continue;
                        int tile = slotIdx * 6 + face;
                        int tx = (tile % POINT_COLS) * pointTileSize;
                        int ty = (tile / POINT_COLS) * pointTileSize;
                        GlStateManager._viewport(tx, ty, pointTileSize, pointTileSize);
                        GlStateManager._scissorBox(tx, ty, pointTileSize, pointTileSize);
                        glClear(GL_DEPTH_BUFFER_BIT);

                        faceVp.set(faceProj).mul(FACE_VIEWS[face]);
                        faceVp.get(faceVpArr);

                        if (!localBoxes.isEmpty()) {
                            boolean boundBox = false;
                            for (int i = 0; i < localBoxes.size(); i++) {
                                var gr = localBoxes.get(i);
                                if (!inFaceHalfSpace(face, lx, ly, lz, gr.minX, gr.minY, gr.minZ, gr.maxX, gr.maxY, gr.maxZ)) continue;
                                if (!boundBox) {
                                    glUseProgram(pointBoxProg);
                                    glBindVertexArray(boxVao);
                                    glUniformMatrix4fv(pBoxLocFaceMat, false, faceVpArr);
                                    glUniform3f(pBoxLocOrigin, lx, ly, lz);
                                    boundBox = true;
                                }
                                glDrawArraysInstancedBaseInstance(GL_TRIANGLES, 0, 36, gr.count, gr.first);
                            }
                        } else if (boxRanges.isEmpty() && boxCount > 0) {
                            glUseProgram(pointBoxProg);
                            glBindVertexArray(boxVao);
                            glUniformMatrix4fv(pBoxLocFaceMat, false, faceVpArr);
                            glUniform3f(pBoxLocOrigin, lx, ly, lz);
                            glDrawArraysInstanced(GL_TRIANGLES, 0, 36, boxCount);
                        }

                        if (!localOpaqueTris.isEmpty() && staticOpaqueTriVbo != 0) {
                            boolean boundOpStatic = false;
                            for (int i = 0; i < localOpaqueTris.size(); i++) {
                                var gr = localOpaqueTris.get(i);
                                if (!inFaceHalfSpace(face, lx, ly, lz, gr.minX, gr.minY, gr.minZ, gr.maxX, gr.maxY, gr.maxZ)) continue;
                                if (!boundOpStatic) {
                                    glUseProgram(pointTriOpaqueProg);
                                    glBindVertexArray(triVao);
                                    glUniformMatrix4fv(pTriOpLocFaceMat, false, faceVpArr);
                                    glUniform3f(pTriOpLocOrigin, lx, ly, lz);
                                    glUniformMatrix4fv(pTriOpLocModelMat, false, identityArr);
                                    glVertexArrayVertexBuffer(triVao, 0, staticOpaqueTriVbo, 0L, TRI_STRIDE_BYTES);
                                    boundOpStatic = true;
                                }
                                glDrawArrays(GL_TRIANGLES, gr.first, gr.count);
                            }
                        } else if (opaqueTriRanges.isEmpty() && staticOpaqueTriVerts > 0 && staticOpaqueTriVbo != 0) {
                            glUseProgram(pointTriOpaqueProg);
                            glBindVertexArray(triVao);
                            glUniformMatrix4fv(pTriOpLocFaceMat, false, faceVpArr);
                            glUniform3f(pTriOpLocOrigin, lx, ly, lz);
                            glUniformMatrix4fv(pTriOpLocModelMat, false, identityArr);
                            glVertexArrayVertexBuffer(triVao, 0, staticOpaqueTriVbo, 0L, TRI_STRIDE_BYTES);
                            glDrawArrays(GL_TRIANGLES, 0, staticOpaqueTriVerts);
                        }

                        if (!localCutoutTris.isEmpty() && staticCutoutTriVbo != 0) {
                            boolean boundCutStatic = false;
                            for (int i = 0; i < localCutoutTris.size(); i++) {
                                var gr = localCutoutTris.get(i);
                                if (!inFaceHalfSpace(face, lx, ly, lz, gr.minX, gr.minY, gr.minZ, gr.maxX, gr.maxY, gr.maxZ)) continue;
                                if (!boundCutStatic) {
                                    glUseProgram(pointTriProg);
                                    glBindVertexArray(triVao);
                                    glUniformMatrix4fv(pTriLocFaceMat, false, faceVpArr);
                                    glUniform3f(pTriLocOrigin, lx, ly, lz);
                                    glUniformMatrix4fv(pTriLocModelMat, false, identityArr);
                                    glVertexArrayVertexBuffer(triVao, 0, staticCutoutTriVbo, 0L, TRI_STRIDE_BYTES);
                                    boundCutStatic = true;
                                }
                                glDrawArrays(GL_TRIANGLES, gr.first, gr.count);
                            }
                        } else if (cutoutTriRanges.isEmpty() && staticCutoutTriVerts > 0 && staticCutoutTriVbo != 0) {
                            glUseProgram(pointTriProg);
                            glBindVertexArray(triVao);
                            glUniformMatrix4fv(pTriLocFaceMat, false, faceVpArr);
                            glUniform3f(pTriLocOrigin, lx, ly, lz);
                            glUniformMatrix4fv(pTriLocModelMat, false, identityArr);
                            glVertexArrayVertexBuffer(triVao, 0, staticCutoutTriVbo, 0L, TRI_STRIDE_BYTES);
                            glDrawArrays(GL_TRIANGLES, 0, staticCutoutTriVerts);
                        }

                        if (!localDyns.isEmpty()) {
                            boolean boundOp = false, boundCut = false;
                            for (int k = 0; k < localDyns.size(); k++) {
                                int di = localDyns.get(k);
                                CachedDynVbo cv = activeDynVbos.get(di);
                                if (cv.opaqueVertexCount <= 0) continue;
                                double[] b = curDynBounds.get(di);
                                if (!inFaceHalfSpace(face, lx, ly, lz,
                                        (float) b[0], (float) b[1], (float) b[2],
                                        (float) b[3], (float) b[4], (float) b[5])) continue;
                                if (!boundOp) {
                                    glUseProgram(pointTriOpaqueProg);
                                    glBindVertexArray(triVao);
                                    glUniformMatrix4fv(pTriOpLocFaceMat, false, faceVpArr);
                                    glUniform3f(pTriOpLocOrigin, lx, ly, lz);
                                    boundOp = true;
                                }
                                glUniformMatrix4fv(pTriOpLocModelMat, false, activeDynMats.get(di));
                                glVertexArrayVertexBuffer(triVao, 0, cv.vbo, 0L, TRI_STRIDE_BYTES);
                                glDrawArrays(GL_TRIANGLES, 0, cv.opaqueVertexCount);
                            }
                            for (int k = 0; k < localDyns.size(); k++) {
                                int di = localDyns.get(k);
                                CachedDynVbo cv = activeDynVbos.get(di);
                                if (cv.cutoutVertexCount <= 0) continue;
                                double[] b = curDynBounds.get(di);
                                if (!inFaceHalfSpace(face, lx, ly, lz,
                                        (float) b[0], (float) b[1], (float) b[2],
                                        (float) b[3], (float) b[4], (float) b[5])) continue;
                                if (!boundCut) {
                                    glUseProgram(pointTriProg);
                                    glBindVertexArray(triVao);
                                    glUniformMatrix4fv(pTriLocFaceMat, false, faceVpArr);
                                    glUniform3f(pTriLocOrigin, lx, ly, lz);
                                    boundCut = true;
                                }
                                glUniformMatrix4fv(pTriLocModelMat, false, activeDynMats.get(di));
                                glVertexArrayVertexBuffer(triVao, 0, cv.vbo, 0L, TRI_STRIDE_BYTES);
                                glDrawArrays(GL_TRIANGLES, cv.opaqueVertexCount, cv.cutoutVertexCount);
                            }
                        }
                    }

                    slot.renderedFaceMask |= job.faceMask;
                    slot.dirtyFaceMask &= ~job.faceMask;
                    if (slot.renderedFaceMask == 0x3F) {
                        slot.rendered = true;
                    }
                    if (slot.dirtyFaceMask == 0) {
                        slot.renderedPx = slot.px;
                        slot.renderedPy = slot.py;
                        slot.renderedPz = slot.pz;
                        slot.lastBoxSig = boxSig;
                        slot.lastTriSig = staticTriSig;
                        slot.lastDynSig = dynSig;
                    }
                }
            }
        } finally {
            GlStateManager._glUseProgram(0);
            glUseProgram(0);
            GlStateManager._glBindVertexArray(0);
            glBindVertexArray(0);
            BufferUploader.reset();
            GlStateManager._activeTexture(GL_TEXTURE0);
            GlStateManager._bindTexture(0);
            glBindSampler(0, 0);
            glDisable(GL_DEPTH_CLAMP);
            GlStateManager._disableScissorTest();
            glDisable(GL_POLYGON_OFFSET_FILL);
            glPolygonOffset(0f, 0f);
            glClearDepth(1.0);
            RenderSystem.depthFunc(GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.colorMask(true, true, true, true);
            if (mc != null && mc.getMainRenderTarget() != null) {
                mc.getMainRenderTarget().bindWrite(true);
            } else {
                GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, 0);
            }
        }

        evictStaleDynVbos();
    }

    private void evictStaleDynVbos() {
        if ((renderFrame & 63L) == 0L && !dynVbos.isEmpty()) {
            var it = dynVbos.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                if (renderFrame - e.getValue().lastUsedFrame > 120L) {
                    if (e.getValue().vbo != 0) glDeleteBuffers(e.getValue().vbo);
                    it.remove();
                }
            }
        }
    }

    private static int takeFaceBits(int mask, int limit) {
        int out = 0, taken = 0;
        for (int face = 0; face < 6 && taken < limit; face++) {
            int bit = 1 << face;
            if ((mask & bit) != 0) {
                out |= bit;
                taken++;
            }
        }
        return out;
    }

    private static boolean inFaceHalfSpace(int face, float lx, float ly, float lz,
                                           float minX, float minY, float minZ,
                                           float maxX, float maxY, float maxZ) {
        return switch (face) {
            case 0 -> maxX >= lx;
            case 1 -> minX <= lx;
            case 2 -> maxY >= ly;
            case 3 -> minY <= ly;
            case 4 -> maxZ >= lz;
            default -> minZ <= lz;
        };
    }

    private static double[] transformBounds(CachedDynVbo cv, float[] m) {
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            float x = (i & 1) == 0 ? cv.minX : cv.maxX;
            float y = (i & 2) == 0 ? cv.minY : cv.maxY;
            float z = (i & 4) == 0 ? cv.minZ : cv.maxZ;
            double wx = m[0] * x + m[4] * y + m[8] * z + m[12];
            double wy = m[1] * x + m[5] * y + m[9] * z + m[13];
            double wz = m[2] * x + m[6] * y + m[10] * z + m[14];
            if (wx < minX) minX = wx; if (wx > maxX) maxX = wx;
            if (wy < minY) minY = wy; if (wy > maxY) maxY = wy;
            if (wz < minZ) minZ = wz; if (wz > maxZ) maxZ = wz;
        }
        return new double[]{minX, minY, minZ, maxX, maxY, maxZ};
    }

    private static boolean intersectsAny(double px, double py, double pz, double r, List<double[]> bounds) {
        if (bounds.isEmpty()) return false;
        double r2 = r * r;
        for (double[] b : bounds) {
            double dx = clampDist(px, b[0], b[3]);
            double dy = clampDist(py, b[1], b[4]);
            double dz = clampDist(pz, b[2], b[5]);
            if (dx * dx + dy * dy + dz * dz <= r2) return true;
        }
        return false;
    }

    private static double clampDist(double v, double lo, double hi) {
        if (v < lo) return lo - v;
        if (v > hi) return v - hi;
        return 0.0;
    }

    private void uploadLampGridAndData(Vec focus, Vec origin, List<ForwardLight.ShadowedLamp> lamps) {
        double gx = Math.floor(focus.x() / ForwardLight.GRID_CELL_SIZE) * ForwardLight.GRID_CELL_SIZE
                - (ForwardLight.GRID_X * ForwardLight.GRID_CELL_SIZE * 0.5);
        double gy = Math.floor(focus.y() / ForwardLight.GRID_CELL_SIZE) * ForwardLight.GRID_CELL_SIZE
                - (ForwardLight.GRID_Y * ForwardLight.GRID_CELL_SIZE * 0.5);
        double gz = Math.floor(focus.z() / ForwardLight.GRID_CELL_SIZE) * ForwardLight.GRID_CELL_SIZE
                - (ForwardLight.GRID_Z * ForwardLight.GRID_CELL_SIZE * 0.5);
        gridOrigin = new Vec(gx, gy, gz);

        int count = Math.min(lamps.size(), MAX_POINT_LAMPS);
        long sig = 17L;
        sig = sig * 31L + Double.doubleToLongBits(origin.x());
        sig = sig * 31L + Double.doubleToLongBits(origin.y());
        sig = sig * 31L + Double.doubleToLongBits(origin.z());
        sig = sig * 31L + Double.doubleToLongBits(gx);
        sig = sig * 31L + Double.doubleToLongBits(gy);
        sig = sig * 31L + Double.doubleToLongBits(gz);
        sig = sig * 31L + count;
        for (int i = 0; i < count; i++) {
            var sl = lamps.get(i);
            var l = sl.lamp();
            sig = sig * 31L + sl.atlasSlot();
            sig = sig * 31L + Math.round(l.position().x() * 64.0);
            sig = sig * 31L + Math.round(l.position().y() * 64.0);
            sig = sig * 31L + Math.round(l.position().z() * 64.0);
            sig = sig * 31L + Math.round(l.source().radius() * 16.0);
            sig = sig * 31L + Math.round(l.source().intensity() * 64.0);
        }
        if (sig == lastUploadSig) return;
        lastUploadSig = sig;

        // Fill 256x2 RGBA32F Lamp Data buffer (Row 0 = pos relative to renderedOrigin + signedR, Row 1 = linearRGB + atlasSlot)
        int row1Base = MAX_POINT_LAMPS * 4;
        for (int i = 0; i < count; i++) {
            var sl = lamps.get(i);
            var lamp = sl.lamp();
            var src = lamp.source();
            float r = (float) Math.max(2.0, src.radius());
            boolean ceilingDown = (lamp.targetMask() & ForwardLight.TARGET_CEILING_DOWN) != 0;
            int o0 = i * 4;
            lampDataBuf[o0]     = (float) (lamp.position().x() - origin.x());
            lampDataBuf[o0 + 1] = (float) (lamp.position().y() - origin.y());
            lampDataBuf[o0 + 2] = (float) (lamp.position().z() - origin.z());
            lampDataBuf[o0 + 3] = ceilingDown ? -r : r;
            float scale = (float) (src.intensity() * 0.68);
            int o1 = row1Base + o0;
            lampDataBuf[o1]     = (float) (src.linearRgb().x() * scale);
            lampDataBuf[o1 + 1] = (float) (src.linearRgb().y() * scale);
            lampDataBuf[o1 + 2] = (float) (src.linearRgb().z() * scale);
            lampDataBuf[o1 + 3] = (float) sl.atlasSlot();
        }

        // Fill 24x8x24 spatial cell grid (exact AABB-sphere culling, up to 24 lamps per 8x8x8 cell, 0xFFFF sentinel)
        Arrays.fill(lightGridBuf, (short) 0xFFFF);
        Arrays.fill(cellCountBuf, 0);
        final int gxMax = ForwardLight.GRID_X - 1;
        final int gyMax = ForwardLight.GRID_Y - 1;
        final int gzMax = ForwardLight.GRID_Z - 1;
        final double cs = ForwardLight.GRID_CELL_SIZE;
        final double invCs = 1.0 / cs;
        for (int i = 0; i < count; i++) {
            var lamp = lamps.get(i).lamp();
            double lx = lamp.position().x(), ly = lamp.position().y(), lz = lamp.position().z();
            double r = Math.max(2.0, lamp.source().radius());
            double r2 = r * r;
            int x0 = Math.max(0, (int) Math.floor((lx - r - gx) * invCs));
            int x1 = Math.min(gxMax, (int) Math.floor((lx + r - gx) * invCs));
            int y0 = Math.max(0, (int) Math.floor((ly - r - gy) * invCs));
            int y1 = Math.min(gyMax, (int) Math.floor((ly + r - gy) * invCs));
            int z0 = Math.max(0, (int) Math.floor((lz - r - gz) * invCs));
            int z1 = Math.min(gzMax, (int) Math.floor((lz + r - gz) * invCs));
            short idxShort = (short) i;
            for (int cy = y0; cy <= y1; cy++) {
                double cellY0 = gy + cy * cs;
                double dy = clampDist(ly, cellY0, cellY0 + cs);
                double dy2 = dy * dy;
                if (dy2 >= r2) continue;
                int yRowBase = cy * ForwardLight.GRID_Z;
                for (int cz = z0; cz <= z1; cz++) {
                    double cellZ0 = gz + cz * cs;
                    double dz = clampDist(lz, cellZ0, cellZ0 + cs);
                    double dyz2 = dy2 + dz * dz;
                    if (dyz2 >= r2) continue;
                    int cellRow = yRowBase + cz;
                    int texRowOff = cellRow * GRID_W * 4;
                    int countRowOff = cellRow * ForwardLight.GRID_X;
                    for (int cx = x0; cx <= x1; cx++) {
                        double cellX0 = gx + cx * cs;
                        double dx = clampDist(lx, cellX0, cellX0 + cs);
                        double d2 = dyz2 + dx * dx;
                        if (d2 >= r2) continue;
                        float normDist2 = (float) (d2 / r2);
                        int cIdx = countRowOff + cx;
                        int slotInCell = cellCountBuf[cIdx];
                        int cellBase = texRowOff + cx * CELL_MAX_LAMPS;
                        if (slotInCell < CELL_MAX_LAMPS) {
                            cellCountBuf[cIdx] = slotInCell + 1;
                            lightGridBuf[cellBase + slotInCell] = idxShort;
                            cellLampScoreBuf[cellBase + slotInCell] = normDist2;
                        } else {
                            // Overflow (>24 lamps touching one 8x8x8 cell): keep the 24 closest lamps to THIS cell
                            // so nearby outdoor streetlamps are never evicted by distant dense train light strips!
                            int worstIdx = -1;
                            float worstScore = normDist2;
                            for (int s = 0; s < CELL_MAX_LAMPS; s++) {
                                float sc = cellLampScoreBuf[cellBase + s];
                                if (sc > worstScore) {
                                    worstScore = sc;
                                    worstIdx = s;
                                }
                            }
                            if (worstIdx >= 0) {
                                lightGridBuf[cellBase + worstIdx] = idxShort;
                                cellLampScoreBuf[cellBase + worstIdx] = normDist2;
                            }
                        }
                    }
                }
            }
        }

        // Zero glGetInteger driver stalls! Both RGBA32F (16B/px) and RGBA16UI (8B/px) are 8-byte aligned.
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
        glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
        glTextureSubImage2D(lampDataTex, 0, 0, 0, MAX_POINT_LAMPS, 2, GL_RGBA, GL_FLOAT, lampDataBuf);
        glTextureSubImage2D(lightGridTex, 0, 0, 0, GRID_W, GRID_H, GL_RGBA_INTEGER, GL_UNSIGNED_SHORT, lightGridBuf);
    }

    private CachedDynVbo getOrUploadDynVbo(ClientRenderState.DynamicShadowMesh dm) {
        CachedDynVbo cv = dynVbos.get(dm.meshKey());
        if (cv == null) {
            cv = new CachedDynVbo();
            dynVbos.put(dm.meshKey(), cv);
        }
        cv.lastUsedFrame = renderFrame;
        if (cv.vbo != 0 && cv.contentRev == dm.contentRev()) return cv;
        float[] raw = dm.localVertexPositions();
        int stride = dm.strideFloats() == TRI_STRIDE_FLOATS ? TRI_STRIDE_FLOATS : 3;
        if (raw == null || raw.length < stride * 3) {
            cv.vertexCount = 0;
            cv.contentRev = dm.contentRev();
            cv.minX = cv.minY = cv.minZ = cv.maxX = cv.maxY = cv.maxZ = 0f;
            return cv;
        }
        int vertCount = raw.length / stride;
        float[] upload;
        if (stride == TRI_STRIDE_FLOATS) {
            upload = raw;
        } else {
            upload = new float[vertCount * TRI_STRIDE_FLOATS];
            for (int v = 0; v < vertCount; v++) {
                int s = v * 3;
                int d = v * TRI_STRIDE_FLOATS;
                upload[d]     = raw[s];
                upload[d + 1] = raw[s + 1];
                upload[d + 2] = raw[s + 2];
                upload[d + 3] = 0f;
                upload[d + 4] = 0f;
                upload[d + 5] = 0f;
            }
        }
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < vertCount * TRI_STRIDE_FLOATS; i += TRI_STRIDE_FLOATS) {
            float x = upload[i], y = upload[i + 1], z = upload[i + 2];
            if (x < minX) minX = x; if (x > maxX) maxX = x;
            if (y < minY) minY = y; if (y > maxY) maxY = y;
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z;
        }
        cv.minX = minX; cv.minY = minY; cv.minZ = minZ;
        cv.maxX = maxX; cv.maxY = maxY; cv.maxZ = maxZ;
        if (cv.vbo == 0) cv.vbo = glCreateBuffers();
        glNamedBufferData(cv.vbo, upload, GL_STATIC_DRAW);
        cv.vertexCount = vertCount;
        int opVerts = Math.max(0, Math.min(vertCount, dm.opaqueVertexCount()));
        cv.opaqueVertexCount = opVerts;
        cv.cutoutVertexCount = vertCount - opVerts;
        cv.contentRev = dm.contentRev();
        return cv;
    }

    private void uploadBoxes(List<ForwardLight.Box> boxes) {
        int n = boxes == null ? 0 : boxes.size();
        boxCount = n;
        if (n == 0) return;
        int needed = n * 6;
        if (scratch.length < needed) scratch = new float[Math.max(needed, Math.max(4096, scratch.length * 2))];
        int o = 0;
        for (int i = 0; i < n; i++) {
            var b = boxes.get(i);
            scratch[o++] = (float) b.low().x();
            scratch[o++] = (float) b.low().y();
            scratch[o++] = (float) b.low().z();
            scratch[o++] = (float) b.high().x();
            scratch[o++] = (float) b.high().y();
            scratch[o++] = (float) b.high().z();
        }
        if (needed > boxInstanceCap) {
            uploadFloatSlice(boxInstanceVbo, scratch, o, true);
            boxInstanceCap = needed;
        } else {
            uploadFloatSlice(boxInstanceVbo, scratch, o, false);
        }
    }

    private void uploadPackedStaticTris(PackedStaticTris packed) {
        int opVerts = packed.opaqueVertCount();
        staticOpaqueTriVerts = opVerts;
        if (opVerts > 0 && packed.opaqueVerts() != null) {
            int needed = opVerts * TRI_STRIDE_FLOATS;
            if (needed > staticOpaqueTriCap) {
                uploadFloatSlice(staticOpaqueTriVbo, packed.opaqueVerts(), needed, true);
                staticOpaqueTriCap = needed;
            } else {
                uploadFloatSlice(staticOpaqueTriVbo, packed.opaqueVerts(), needed, false);
            }
        }
        int cutVerts = packed.cutoutVertCount();
        staticCutoutTriVerts = cutVerts;
        if (cutVerts > 0 && packed.cutoutVerts() != null) {
            int needed = cutVerts * TRI_STRIDE_FLOATS;
            if (needed > staticCutoutTriCap) {
                uploadFloatSlice(staticCutoutTriVbo, packed.cutoutVerts(), needed, true);
                staticCutoutTriCap = needed;
            } else {
                uploadFloatSlice(staticCutoutTriVbo, packed.cutoutVerts(), needed, false);
            }
        }
    }

    private boolean ensureResources(int targetSunRes, int targetTileSize) {
        if (fbo != 0 && pointFbo != 0 && lampDataTex != 0 && lightGridTex != 0
                && boxProg != 0 && triOpaqueProg != 0 && triProg != 0 && pointBoxProg != 0 && pointTriOpaqueProg != 0 && pointTriProg != 0) {
            if (sunRes != targetSunRes) {
                if (depthTex != 0) glDeleteTextures(depthTex);
                sunRes = targetSunRes;
                depthTex = glCreateTextures(GL_TEXTURE_2D);
                glTextureStorage2D(depthTex, 1, GL_DEPTH_COMPONENT24, sunRes, sunRes);
                glTextureParameteri(depthTex, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTextureParameteri(depthTex, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                glTextureParameteri(depthTex, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_BORDER);
                glTextureParameteri(depthTex, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_BORDER);
                glTextureParameterfv(depthTex, GL_TEXTURE_BORDER_COLOR, new float[]{1f, 1f, 1f, 1f});
                glNamedFramebufferTexture(fbo, GL_DEPTH_ATTACHMENT, depthTex, 0);
            }
            if (pointTileSize != targetTileSize) {
                if (pointAtlasTex != 0) glDeleteTextures(pointAtlasTex);
                pointTileSize = targetTileSize;
                int atlasW = pointTileSize * POINT_COLS;
                int atlasH = pointTileSize * POINT_ROWS;
                pointAtlasTex = glCreateTextures(GL_TEXTURE_2D);
                glTextureStorage2D(pointAtlasTex, 1, GL_DEPTH_COMPONENT24, atlasW, atlasH);
                glTextureParameteri(pointAtlasTex, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTextureParameteri(pointAtlasTex, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                glTextureParameteri(pointAtlasTex, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                glTextureParameteri(pointAtlasTex, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                glNamedFramebufferTexture(pointFbo, GL_DEPTH_ATTACHMENT, pointAtlasTex, 0);
                for (var s : pointSlots) {
                    s.rendered = false;
                    s.renderedFaceMask = 0;
                    s.dirtyFaceMask = 0x3F;
                }
                lastUploadSig = Long.MIN_VALUE;
            }
            return true;
        }
        sunRes = targetSunRes;
        pointTileSize = targetTileSize;
        boxProg = linkProgram(BOX_VS, DEPTH_FS);
        triOpaqueProg = linkProgram(TRI_OPAQUE_VS, DEPTH_FS);
        triProg = linkProgram(TRI_VS, TRI_DEPTH_FS);
        pointBoxProg = linkProgram(POINT_BOX_VS, DEPTH_FS);
        pointTriOpaqueProg = linkProgram(POINT_TRI_OPAQUE_VS, DEPTH_FS);
        pointTriProg = linkProgram(POINT_TRI_VS, TRI_DEPTH_FS);
        if (boxProg == 0 || triOpaqueProg == 0 || triProg == 0
                || pointBoxProg == 0 || pointTriOpaqueProg == 0 || pointTriProg == 0) {
            dispose();
            return false;
        }
        int triAtlasLoc = glGetUniformLocation(triProg, "u_Atlas");
        if (triAtlasLoc >= 0) glProgramUniform1i(triProg, triAtlasLoc, 0);
        int pTriAtlasLoc = glGetUniformLocation(pointTriProg, "u_Atlas");
        if (pTriAtlasLoc >= 0) glProgramUniform1i(pointTriProg, pTriAtlasLoc, 0);
        boxLocSunMat = glGetUniformLocation(boxProg, "u_SunMat");
        boxLocCamOrigin = glGetUniformLocation(boxProg, "u_CamOrigin");
        triOpLocSunMat = glGetUniformLocation(triOpaqueProg, "u_SunMat");
        triOpLocModelMat = glGetUniformLocation(triOpaqueProg, "u_ModelMat");
        triOpLocCamOrigin = glGetUniformLocation(triOpaqueProg, "u_CamOrigin");
        triLocSunMat = glGetUniformLocation(triProg, "u_SunMat");
        triLocModelMat = glGetUniformLocation(triProg, "u_ModelMat");
        triLocCamOrigin = glGetUniformLocation(triProg, "u_CamOrigin");
        pBoxLocFaceMat = glGetUniformLocation(pointBoxProg, "u_FaceMat");
        pBoxLocOrigin = glGetUniformLocation(pointBoxProg, "u_LampOrigin");
        pTriOpLocFaceMat = glGetUniformLocation(pointTriOpaqueProg, "u_FaceMat");
        pTriOpLocModelMat = glGetUniformLocation(pointTriOpaqueProg, "u_ModelMat");
        pTriOpLocOrigin = glGetUniformLocation(pointTriOpaqueProg, "u_LampOrigin");
        pTriLocFaceMat = glGetUniformLocation(pointTriProg, "u_FaceMat");
        pTriLocModelMat = glGetUniformLocation(pointTriProg, "u_ModelMat");
        pTriLocOrigin = glGetUniformLocation(pointTriProg, "u_LampOrigin");

        // Sun shadow depth texture
        depthTex = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(depthTex, 1, GL_DEPTH_COMPONENT24, sunRes, sunRes);
        glTextureParameteri(depthTex, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTextureParameteri(depthTex, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTextureParameteri(depthTex, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_BORDER);
        glTextureParameteri(depthTex, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_BORDER);
        glTextureParameterfv(depthTex, GL_TEXTURE_BORDER_COLOR, new float[]{1f, 1f, 1f, 1f});

        compareSampler = glCreateSamplers();
        glSamplerParameteri(compareSampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glSamplerParameteri(compareSampler, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glSamplerParameteri(compareSampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_BORDER);
        glSamplerParameteri(compareSampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_BORDER);
        glSamplerParameterfv(compareSampler, GL_TEXTURE_BORDER_COLOR, new float[]{1f, 1f, 1f, 1f});
        glSamplerParameteri(compareSampler, GL_TEXTURE_COMPARE_MODE, GL_COMPARE_REF_TO_TEXTURE);
        glSamplerParameteri(compareSampler, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL);

        rawSampler = glCreateSamplers();
        glSamplerParameteri(rawSampler, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glSamplerParameteri(rawSampler, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glSamplerParameteri(rawSampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_BORDER);
        glSamplerParameteri(rawSampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_BORDER);
        glSamplerParameterfv(rawSampler, GL_TEXTURE_BORDER_COLOR, new float[]{1f, 1f, 1f, 1f});
        glSamplerParameteri(rawSampler, GL_TEXTURE_COMPARE_MODE, GL_NONE);

        fbo = glCreateFramebuffers();
        glNamedFramebufferTexture(fbo, GL_DEPTH_ATTACHMENT, depthTex, 0);
        glNamedFramebufferDrawBuffer(fbo, GL_NONE);
        glNamedFramebufferReadBuffer(fbo, GL_NONE);
        if (glCheckNamedFramebufferStatus(fbo, GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
            dispose();
            return false;
        }

        // Point-light cubemap shadow atlas (64x48 = 3072 tiles = 512 lamps x 6 faces @ 64..128px, 24-bit depth!)
        int atlasW = pointTileSize * POINT_COLS;
        int atlasH = pointTileSize * POINT_ROWS;
        pointAtlasTex = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(pointAtlasTex, 1, GL_DEPTH_COMPONENT24, atlasW, atlasH);
        glTextureParameteri(pointAtlasTex, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTextureParameteri(pointAtlasTex, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTextureParameteri(pointAtlasTex, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTextureParameteri(pointAtlasTex, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        pointCompareSampler = glCreateSamplers();
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_COMPARE_MODE, GL_COMPARE_REF_TO_TEXTURE);
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL);

        pointFbo = glCreateFramebuffers();
        glNamedFramebufferTexture(pointFbo, GL_DEPTH_ATTACHMENT, pointAtlasTex, 0);
        glNamedFramebufferDrawBuffer(pointFbo, GL_NONE);
        glNamedFramebufferReadBuffer(pointFbo, GL_NONE);
        if (glCheckNamedFramebufferStatus(pointFbo, GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
            dispose();
            return false;
        }

        // 256x2 RGBA32F Lamp Data Texture + 144x192 RGBA16UI 3D Spatial Light Grid (192x64x192 blocks, 24 lamps/cell!)
        lampDataTex = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(lampDataTex, 1, GL_RGBA32F, MAX_POINT_LAMPS, 2);
        glTextureParameteri(lampDataTex, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTextureParameteri(lampDataTex, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTextureParameteri(lampDataTex, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTextureParameteri(lampDataTex, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        lightGridTex = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(lightGridTex, 1, GL_RGBA16UI, GRID_W, GRID_H);
        glTextureParameteri(lightGridTex, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTextureParameteri(lightGridTex, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTextureParameteri(lightGridTex, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTextureParameteri(lightGridTex, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        // Instanced box VAO (shared by sun & point shadow passes!)
        unitCubeVbo = glCreateBuffers();
        glNamedBufferData(unitCubeVbo, UNIT_CUBE, GL_STATIC_DRAW);
        boxInstanceVbo = glCreateBuffers();
        boxVao = glCreateVertexArrays();
        glVertexArrayVertexBuffer(boxVao, 0, unitCubeVbo, 0L, 3 * Float.BYTES);
        glVertexArrayVertexBuffer(boxVao, 1, boxInstanceVbo, 0L, 6 * Float.BYTES);
        glVertexArrayBindingDivisor(boxVao, 1, 1);
        glEnableVertexArrayAttrib(boxVao, 0);
        glVertexArrayAttribFormat(boxVao, 0, 3, GL_FLOAT, false, 0);
        glVertexArrayAttribBinding(boxVao, 0, 0);
        glEnableVertexArrayAttrib(boxVao, 1);
        glVertexArrayAttribFormat(boxVao, 1, 3, GL_FLOAT, false, 0);
        glVertexArrayAttribBinding(boxVao, 1, 1);
        glEnableVertexArrayAttrib(boxVao, 2);
        glVertexArrayAttribFormat(boxVao, 2, 3, GL_FLOAT, false, 3 * Float.BYTES);
        glVertexArrayAttribBinding(boxVao, 2, 1);

        // Triangle VAO (shared by sun & point shadow passes; 6 floats/vert = pos + uv + cutoutFlag)
        staticOpaqueTriVbo = glCreateBuffers();
        staticCutoutTriVbo = glCreateBuffers();
        triVao = glCreateVertexArrays();
        glEnableVertexArrayAttrib(triVao, 0);
        glVertexArrayAttribFormat(triVao, 0, 3, GL_FLOAT, false, 0);
        glVertexArrayAttribBinding(triVao, 0, 0);
        glEnableVertexArrayAttrib(triVao, 1);
        glVertexArrayAttribFormat(triVao, 1, 2, GL_FLOAT, false, 3 * Float.BYTES);
        glVertexArrayAttribBinding(triVao, 1, 0);
        glEnableVertexArrayAttrib(triVao, 2);
        glVertexArrayAttribFormat(triVao, 2, 1, GL_FLOAT, false, 5 * Float.BYTES);
        glVertexArrayAttribBinding(triVao, 2, 0);
        return true;
    }

    private static int linkProgram(String vsSrc, String fsSrc) {
        int vs = compile(GL_VERTEX_SHADER, vsSrc);
        if (vs == 0) return 0;
        int fs = compile(GL_FRAGMENT_SHADER, fsSrc);
        if (fs == 0) { glDeleteShader(vs); return 0; }
        int p = glCreateProgram();
        glAttachShader(p, vs);
        glAttachShader(p, fs);
        glLinkProgram(p);
        glDeleteShader(vs);
        glDeleteShader(fs);
        if (glGetProgrami(p, GL_LINK_STATUS) != GL_TRUE) {
            glDeleteProgram(p);
            return 0;
        }
        return p;
    }

    private static int compile(int type, String src) {
        int id = glCreateShader(type);
        glShaderSource(id, src);
        glCompileShader(id);
        if (glGetShaderi(id, GL_COMPILE_STATUS) != GL_TRUE) {
            glDeleteShader(id);
            return 0;
        }
        return id;
    }

    void dispose() {
        if (fbo != 0) glDeleteFramebuffers(fbo);
        if (depthTex != 0) glDeleteTextures(depthTex);
        if (compareSampler != 0) glDeleteSamplers(compareSampler);
        if (rawSampler != 0) glDeleteSamplers(rawSampler);
        if (pointFbo != 0) glDeleteFramebuffers(pointFbo);
        if (pointAtlasTex != 0) glDeleteTextures(pointAtlasTex);
        if (pointCompareSampler != 0) glDeleteSamplers(pointCompareSampler);
        if (lampDataTex != 0) glDeleteTextures(lampDataTex);
        if (lightGridTex != 0) glDeleteTextures(lightGridTex);
        if (boxProg != 0) glDeleteProgram(boxProg);
        if (triOpaqueProg != 0) glDeleteProgram(triOpaqueProg);
        if (triProg != 0) glDeleteProgram(triProg);
        if (pointBoxProg != 0) glDeleteProgram(pointBoxProg);
        if (pointTriOpaqueProg != 0) glDeleteProgram(pointTriOpaqueProg);
        if (pointTriProg != 0) glDeleteProgram(pointTriProg);
        if (boxVao != 0) glDeleteVertexArrays(boxVao);
        if (triVao != 0) glDeleteVertexArrays(triVao);
        if (unitCubeVbo != 0) glDeleteBuffers(unitCubeVbo);
        if (boxInstanceVbo != 0) glDeleteBuffers(boxInstanceVbo);
        if (staticOpaqueTriVbo != 0) glDeleteBuffers(staticOpaqueTriVbo);
        if (staticCutoutTriVbo != 0) glDeleteBuffers(staticCutoutTriVbo);
        if (directUploadBuf != null) {
            org.lwjgl.system.MemoryUtil.memFree(directUploadBuf);
            directUploadBuf = null;
            directUploadFloats = null;
        }
        for (var cv : dynVbos.values()) {
            if (cv.vbo != 0) glDeleteBuffers(cv.vbo);
        }
        dynVbos.clear();
        for (var s : pointSlots) {
            s.occupied = s.rendered = false;
            s.renderedFaceMask = s.dirtyFaceMask = 0;
            s.lastBoxSig = s.lastTriSig = s.lastDynSig = Long.MIN_VALUE;
        }
        boxRanges = List.of();
        opaqueTriRanges = List.of();
        cutoutTriRanges = List.of();
        fbo = depthTex = compareSampler = rawSampler = 0;
        pointFbo = pointAtlasTex = pointCompareSampler = lampDataTex = lightGridTex = 0;
        boxProg = triOpaqueProg = triProg = pointBoxProg = pointTriOpaqueProg = pointTriProg = 0;
        boxVao = triVao = unitCubeVbo = boxInstanceVbo = staticOpaqueTriVbo = staticCutoutTriVbo = 0;
        boxInstanceCap = staticOpaqueTriCap = staticCutoutTriCap = boxCount = staticOpaqueTriVerts = staticCutoutTriVerts = 0;
        lastBoxSig = lastStaticTriSig = lastUploadSig = lastSunSig = Long.MIN_VALUE;
        prevDynBounds = List.of();
        sunValid = pointValid = false;
        publishedPointLamps = List.of();
    }
}
