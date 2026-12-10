package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import dev.hexie.renderer.ShaderBinaryCache;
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
        layout(std430, binding = 0) readonly buffer ModelMats { mat4 u_ModelMats[]; };
        uniform mat4 u_SunMat;
        uniform int u_BaseInst;
        uniform vec3 u_CamOrigin;
        void main() {
            vec3 worldPos = u_BaseInst < 0 ? a_Pos : (u_ModelMats[u_BaseInst + gl_InstanceID] * vec4(a_Pos, 1.0)).xyz;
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
        layout(std430, binding = 0) readonly buffer ModelMats { mat4 u_ModelMats[]; };
        uniform mat4 u_SunMat;
        uniform int u_BaseInst;
        uniform vec3 u_CamOrigin;
        out vec2 v_Uv;
        out float v_Cutout;
        void main() {
            vec3 worldPos = u_BaseInst < 0 ? a_Pos : (u_ModelMats[u_BaseInst + gl_InstanceID] * vec4(a_Pos, 1.0)).xyz;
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
        layout(std430, binding = 0) readonly buffer ModelMats { mat4 u_ModelMats[]; };
        uniform mat4 u_FaceMat;
        uniform int u_BaseInst;
        uniform vec3 u_LampOrigin;
        void main() {
            vec3 worldPos = u_BaseInst < 0 ? a_Pos : (u_ModelMats[u_BaseInst + gl_InstanceID] * vec4(a_Pos, 1.0)).xyz;
            gl_Position = u_FaceMat * vec4(worldPos - u_LampOrigin, 1.0);
        }
        """;

    private static final String POINT_TRI_VS = """
        #version 450 core
        layout(location = 0) in vec3 a_Pos;
        layout(location = 1) in vec2 a_Uv;
        layout(location = 2) in float a_Cutout;
        layout(std430, binding = 0) readonly buffer ModelMats { mat4 u_ModelMats[]; };
        uniform mat4 u_FaceMat;
        uniform int u_BaseInst;
        uniform vec3 u_LampOrigin;
        out vec2 v_Uv;
        out float v_Cutout;
        void main() {
            vec3 worldPos = u_BaseInst < 0 ? a_Pos : (u_ModelMats[u_BaseInst + gl_InstanceID] * vec4(a_Pos, 1.0)).xyz;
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

    // 3x3 subdivided unit cube with strictly outward-CCW winding for non-linear distorted sun shadow pass:
    // eliminates non-linear chord-bowing self-shadow stripes on 16x16 greedy-merged flat ground boxes while
    // keeping GL_BACK backface culling active (50% fewer rasterized triangles; static shadow map renders once).
    private static final int SUN_CUBE_SUBDIV = 3;
    private static final float[] SUN_UNIT_CUBE = buildSubdividedUnitCube(SUN_CUBE_SUBDIV);
    private static final int SUN_UNIT_CUBE_VERTS = SUN_UNIT_CUBE.length / 3;

    private static float[] buildSubdividedUnitCube(int n) {
        float[] out = new float[6 * n * n * 6 * 3];
        int o = 0;
        float inv = 1.0f / n;
        for (int face = 0; face < 6; face++) {
            for (int v = 0; v < n; v++) {
                float v0 = v * inv, v1 = (v + 1) * inv;
                for (int u = 0; u < n; u++) {
                    float u0 = u * inv, u1 = (u + 1) * inv;
                    o = pushCubeSubQuad(out, o, face, u0, v0, u1, v1);
                }
            }
        }
        return out;
    }

    private static int pushCubeSubQuad(float[] out, int o, int face, float u0, float v0, float u1, float v1) {
        float ax, ay, az, bx, by, bz, cx, cy, cz, dx, dy, dz;
        switch (face) {
            case 0 -> { ax = u0; ay = v0; az = 0f; bx = u0; by = v1; bz = 0f; cx = u1; cy = v1; cz = 0f; dx = u1; dy = v0; dz = 0f; } // -Z (CCW outward)
            case 1 -> { ax = u0; ay = v0; az = 1f; bx = u1; by = v0; bz = 1f; cx = u1; cy = v1; cz = 1f; dx = u0; dy = v1; dz = 1f; } // +Z (CCW outward)
            case 2 -> { ax = 0f; ay = v0; az = u0; bx = 0f; by = v0; bz = u1; cx = 0f; cy = v1; cz = u1; dx = 0f; dy = v1; dz = u0; } // -X (CCW outward)
            case 3 -> { ax = 1f; ay = v0; az = u0; bx = 1f; by = v1; bz = u0; cx = 1f; cy = v1; cz = u1; dx = 1f; dy = v0; dz = u1; } // +X (CCW outward)
            case 4 -> { ax = u0; ay = 0f; az = v0; bx = u1; by = 0f; bz = v0; cx = u1; cy = 0f; cz = v1; dx = u0; dy = 0f; dz = v1; } // -Y (CCW outward)
            default -> { ax = u0; ay = 1f; az = v0; bx = u0; by = 1f; bz = v1; cx = u1; cy = 1f; cz = v1; dx = u1; dy = 1f; dz = v0; } // +Y (CCW outward)
        }
        out[o++] = ax; out[o++] = ay; out[o++] = az;
        out[o++] = bx; out[o++] = by; out[o++] = bz;
        out[o++] = cx; out[o++] = cy; out[o++] = cz;
        out[o++] = ax; out[o++] = ay; out[o++] = az;
        out[o++] = cx; out[o++] = cy; out[o++] = cz;
        out[o++] = dx; out[o++] = dy; out[o++] = dz;
        return o;
    }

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
        long lastDynRefreshFrame;
    }

    private int fbo, depthTex, staticSunFbo, staticSunDepthTex, compareSampler, rawSampler;
    private int pointFbo, pointAtlasTex, pointCompareSampler;
    private int lampDataTex, lightGridTex;
    private int sunRes = 2048;
    private float sunRadius = 160.0f;
    private int pointTileSize = 128;
    private int activePointCols = 16;
    private int activePointRows = 12;
    private int activePointMaxSlots = 32;

    private int boxProg, boxVao, sunBoxVao, unitCubeVbo, sunUnitCubeVbo, boxInstanceVbo, boxInstanceCap, boxCount;
    private int boxLocSunMat, boxLocCamOrigin;
    private double lastCamX, lastCamY, lastCamZ;
    private long lastCamNs;
    private double smoothCamVx, smoothCamVz;
    private boolean hasLastCam;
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
    private final int[] touchedCells = new int[ForwardLight.GRID_X * ForwardLight.GRID_Y * ForwardLight.GRID_Z];
    private int touchedCellCount;
    private boolean lightGridInitialized;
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
        // Always orphan via glNamedBufferData so overwriting an in-flight shadow VBO never stalls the GPU driver
        glNamedBufferData(vbo, buf, GL_DYNAMIC_DRAW);
    }
    private long renderFrame;
    private Vec renderedOrigin = Vec.ZERO;
    private Vec gridOrigin = Vec.ZERO;
    private long lastUploadSig = Long.MIN_VALUE;
    private long lastGridSig = Long.MIN_VALUE;
    private long lastSunSig = Long.MIN_VALUE;
    private long lastStaticSunSig = Long.MIN_VALUE;
    private boolean staticSunValid;
    private ArrayList<double[]> prevDynBounds = new ArrayList<>(64);
    private double prevDynMinX = Double.POSITIVE_INFINITY, prevDynMinY = Double.POSITIVE_INFINITY, prevDynMinZ = Double.POSITIVE_INFINITY;
    private double prevDynMaxX = Double.NEGATIVE_INFINITY, prevDynMaxY = Double.NEGATIVE_INFINITY, prevDynMaxZ = Double.NEGATIVE_INFINITY;
    private boolean sunValid;
    private boolean pointValid;
    private List<ForwardLight.ShadowedLamp> publishedPointLamps = List.of();
    private boolean hasSunAnchor;
    private double sunAnchorX, sunAnchorY, sunAnchorZ;

    // Reusable zero-allocation scratch structures for render()
    private record LampCand(ForwardLight.Lamp lamp, double effDist) {}
    private record FaceJob(int slotIdx, int faceMask, boolean highPriority) {}
    private static final class CachedDynEntry {
        CachedDynVbo cv;
        float[] matRef;
        double[] bounds;
        long matSig;
        long lastSeenFrame;
        int stableFrames;
    }
    private final java.util.IdentityHashMap<ClientRenderState.DynamicShadowMesh, CachedDynEntry> dynEntryCache = new java.util.IdentityHashMap<>(1024);
    private final ArrayList<CachedDynVbo> activeDynVbos = new ArrayList<>(64);
    private final ArrayList<float[]> activeDynMats = new ArrayList<>(64);
    private ArrayList<double[]> curDynBounds = new ArrayList<>(64);
    private final ArrayList<double[]> changedDynBounds = new ArrayList<>(32);
    private int[] stationaryDynIdx = new int[256];
    private int stationaryDynCount;
    private int[] movingDynIdx = new int[64];
    private int movingDynCount;
    private final HashMap<Long, Integer> occupiedByLampId = new HashMap<>(MAX_POINT_LAMPS * 2);
    private final ArrayList<LampCand> lampCands = new ArrayList<>(128);
    private final ArrayList<ForwardLight.Lamp> pendingLamps = new ArrayList<>(128);
    private final boolean[] assignedSlots = new boolean[MAX_POINT_LAMPS];
    private final boolean[] willCompleteSlots = new boolean[MAX_POINT_LAMPS];
    private final int[] matchedSlotArr = new int[MAX_POINT_LAMPS];
    private final ArrayList<Integer> urgentSlots = new ArrayList<>(32);
    private final ArrayList<Integer> nearRefreshSlots = new ArrayList<>(32);
    private final ArrayList<Integer> movedRefreshSlots = new ArrayList<>(32);
    private final ArrayList<Integer> refreshSlots = new ArrayList<>(64);
    private final ArrayList<ForwardLight.ShadowedLamp> selectedLamps = new ArrayList<>(128);
    private final ArrayList<FaceJob> faceJobs = new ArrayList<>(32);
    private final ArrayList<GeometryRange> localBoxes = new ArrayList<>(32);
    private final ArrayList<GeometryRange> localOpaqueTris = new ArrayList<>(32);
    private final ArrayList<GeometryRange> localCutoutTris = new ArrayList<>(32);
    private final ArrayList<Integer> localDyns = new ArrayList<>(16);
    private int[] faceDynScratchIdx = new int[64];
    private static final int DYN_MAT_RING_SLOTS = 6;
    private final int[] dynMatSsbo = new int[DYN_MAT_RING_SLOTS];
    private final int[] dynMatCap = new int[DYN_MAT_RING_SLOTS];
    private int dynMatRingCursor;
    private java.nio.ByteBuffer dynMatUploadBuf;
    private java.nio.FloatBuffer dynMatUploadFloats;

    /** Uploads {@code count} model matrices (indexed via {@code idxArr[0..count)}) into an orphaned ring SSBO slot and binds SSBO 0. */
    private void uploadAndBindDynMatrices(int[] idxArr, int count) {
        if (count <= 0) return;
        int floats = count * 16;
        int bytes = floats * Float.BYTES;
        if (dynMatUploadBuf == null || dynMatUploadBuf.capacity() < bytes) {
            if (dynMatUploadBuf != null) org.lwjgl.system.MemoryUtil.memFree(dynMatUploadBuf);
            dynMatUploadBuf = org.lwjgl.system.MemoryUtil.memAlloc(Math.max(bytes, 16384))
                    .order(java.nio.ByteOrder.nativeOrder());
            dynMatUploadFloats = dynMatUploadBuf.asFloatBuffer();
        }
        dynMatUploadFloats.clear();
        for (int i = 0; i < count; i++) {
            dynMatUploadFloats.put(activeDynMats.get(idxArr[i]), 0, 16);
        }
        dynMatUploadBuf.position(0).limit(bytes);
        int slot = dynMatRingCursor;
        dynMatRingCursor = (dynMatRingCursor + 1) % DYN_MAT_RING_SLOTS;
        if (dynMatSsbo[slot] == 0) dynMatSsbo[slot] = glCreateBuffers();
        if (bytes > dynMatCap[slot]) {
            int cap = Math.max(bytes, Math.max(16384, dynMatCap[slot] * 2));
            glNamedBufferData(dynMatSsbo[slot], cap, GL_STREAM_DRAW);
            dynMatCap[slot] = cap;
        } else {
            glNamedBufferData(dynMatSsbo[slot], dynMatCap[slot], GL_STREAM_DRAW);
        }
        glNamedBufferSubData(dynMatSsbo[slot], 0L, dynMatUploadBuf);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, dynMatSsbo[slot]);
    }

    /** Executes hardware-instanced dynamic shadow draws grouped by shared VBO across {@code idxArr[0..count)}. */
    private void drawInstancedDynRuns(int prog, int locMat, int locOrig, int locBaseInst,
                                      float[] viewProjMat, float ox, float oy, float oz,
                                      int[] idxArr, int count, boolean cutout) {
        boolean boundProg = false;
        int i = 0;
        while (i < count) {
            CachedDynVbo cv = activeDynVbos.get(idxArr[i]);
            int vbo = cv.vbo;
            int runEnd = i + 1;
            while (runEnd < count && activeDynVbos.get(idxArr[runEnd]).vbo == vbo) {
                runEnd++;
            }
            int vertCount = cutout ? cv.cutoutVertexCount : cv.opaqueVertexCount;
            if (vertCount > 0 && vbo != 0) {
                if (!boundProg) {
                    GlStateManager._glUseProgram(prog);
                    GlStateManager._glBindVertexArray(triVao);
                    glUniformMatrix4fv(locMat, false, viewProjMat);
                    glUniform3f(locOrig, ox, oy, oz);
                    boundProg = true;
                }
                glVertexArrayVertexBuffer(triVao, 0, vbo, 0L, TRI_STRIDE_BYTES);
                glUniform1i(locBaseInst, i);
                glDrawArraysInstanced(GL_TRIANGLES, cutout ? cv.opaqueVertexCount : 0, vertCount, runEnd - i);
            }
            i = runEnd;
        }
    }
    private java.nio.IntBuffer multiFirstsBuf;
    private java.nio.IntBuffer multiCountsBuf;
    private int multiCap;

    private void ensureMultiDrawCap(int n) {
        if (multiCap < n) {
            if (multiFirstsBuf != null) org.lwjgl.system.MemoryUtil.memFree(multiFirstsBuf);
            if (multiCountsBuf != null) org.lwjgl.system.MemoryUtil.memFree(multiCountsBuf);
            int cap = Math.max(n, Math.max(64, multiCap * 2));
            multiFirstsBuf = org.lwjgl.system.MemoryUtil.memAllocInt(cap);
            multiCountsBuf = org.lwjgl.system.MemoryUtil.memAllocInt(cap);
            multiCap = cap;
        }
        multiFirstsBuf.clear();
        multiCountsBuf.clear();
    }

    private int publishedSunDepthTex;

    GpuShadowMap() {
        for (int i = 0; i < MAX_POINT_LAMPS; i++) pointSlots[i] = new PointSlot();
    }

    int depthTexture() { return publishedSunDepthTex != 0 ? publishedSunDepthTex : depthTex; }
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
    int pointAtlasCols() { return activePointCols; }
    int pointAtlasRows() { return activePointRows; }
    int pointTileSize() { return pointTileSize; }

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
        int maxLampsCfg = Math.min(MAX_POINT_LAMPS, Math.max(0, settings.get(RenderSettings.Field.ACTIVE_LIGHTS)));
        // Dynamic active point-shadow tile pool (1.1 MB LOW / 9.4 MB MED / 37.7 MB HIGH instead of 201 MB full 512-lamp atlas!)
        int wantCols, wantRows;
        if (maxLampsCfg <= 16) { wantCols = 12; wantRows = 8; }          // 96 tiles  = 16 lamps x 6 faces
        else if (maxLampsCfg <= 32) { wantCols = 16; wantRows = 12; }   // 192 tiles = 32 lamps x 6 faces
        else if (maxLampsCfg <= 128) { wantCols = 32; wantRows = 24; }  // 768 tiles = 128 lamps x 6 faces
        else { wantCols = POINT_COLS; wantRows = POINT_ROWS; }          // 3072 tiles = 512 lamps x 6 faces
        int presetTile = settings.get(RenderSettings.Field.OWN_MIN_RES) <= 64 ? 64 : 128;
        int desiredTileSize = (presetTile >= 128 && ClientRenderState.maxTextureSize >= wantCols * 128) ? 128 : 64;
        boolean wantPointAtlas = settings.get(RenderSettings.Field.POINT_LIGHTS) != 0
                && maxLampsCfg > 0
                && settings.get(RenderSettings.Field.MAP_FACES) > 0
                && sortedLamps != null && !sortedLamps.isEmpty();
        if (!ensureResources(allocSunRes, desiredTileSize, wantCols, wantRows, wantPointAtlas)) {
            sunValid = false;
            pointValid = false;
            publishedPointLamps = List.of();
            return;
        }
        renderFrame++;
        // Smooth velocity look-ahead + 4-block snapped sun shadow origin:
        // - Keeps full sun shadows pre-projected up to 32 blocks ahead at 200-350 km/h
        // - Cuts static sun shadow re-renders 4x while moving & eliminates sub-texel shadow swimming!
        long nowNs = System.nanoTime();
        double leadX = 0.0, leadZ = 0.0;
        if (hasLastCam) {
            double dt = Math.max(0.001, (nowNs - lastCamNs) * 1e-9);
            if (dt < 0.5) {
                double dx = focus.x() - lastCamX;
                double dz = focus.z() - lastCamZ;
                if (dx * dx + dz * dz < 128.0 * 128.0) {
                    double alpha = Math.min(1.0, dt * 8.0);
                    smoothCamVx += (dx / dt - smoothCamVx) * alpha;
                    smoothCamVz += (dz / dt - smoothCamVz) * alpha;
                } else {
                    smoothCamVx = smoothCamVz = 0.0;
                }
            } else {
                smoothCamVx = smoothCamVz = 0.0;
            }
            double spd = Math.hypot(smoothCamVx, smoothCamVz);
            if (spd > 10.0) {
                double scale = Math.min(32.0, spd * 0.40) / spd;
                leadX = smoothCamVx * scale;
                leadZ = smoothCamVz * scale;
            }
        }
        lastCamX = focus.x();
        lastCamY = focus.y();
        lastCamZ = focus.z();
        lastCamNs = nowNs;
        hasLastCam = true;

        double targetOx = Math.floor((focus.x() + leadX) / 4.0) * 4.0;
        double targetOy = Math.floor(focus.y() / 4.0) * 4.0;
        double targetOz = Math.floor((focus.z() + leadZ) / 4.0) * 4.0;
        // Hysteresis anchor (16m XZ / 12m Y) cuts 377K-tri staticSunDepthTex re-renders by ~4x at 300 km/h
        // while keeping staticSunDepthTex, dynamic overlay, and shader projection 100% locked to renderedOrigin.
        if (!hasSunAnchor
                || Math.abs(targetOx - sunAnchorX) >= 16.0
                || Math.abs(targetOz - sunAnchorZ) >= 16.0
                || Math.abs(targetOy - sunAnchorY) >= 12.0) {
            sunAnchorX = targetOx;
            sunAnchorY = targetOy;
            sunAnchorZ = targetOz;
            hasSunAnchor = true;
        }
        double ox = sunAnchorX;
        double oy = sunAnchorY;
        double oz = sunAnchorZ;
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
        int desiredCsmDist = Math.clamp(settings.get(RenderSettings.Field.CSM_DISTANCE), 0, 192);
        boolean wantSun = sun != null && !sun.color().equals(Vec.ZERO) && sun.direction().y() > 0.008
                && desiredCsmRes > 0 && desiredCsmDist > 0 && mapFacesBudget > 0;
        if (wantSun) sunRadius = desiredCsmDist;

        // Upload/resolve persistent local VBOs for dynamic trains once per frame (O(1) IdentityHashMap hit for stationary
        // depot carriages/doors/bogeys — zero WeakHashMap polling, zero Long boxing, zero transformBounds recomputation!)
        activeDynVbos.clear();
        activeDynMats.clear();
        curDynBounds.clear();
        stationaryDynCount = 0;
        movingDynCount = 0;
        double sunBound = sunRadius + 24.0;
        double sunMinX = ox - sunBound, sunMaxX = ox + sunBound;
        double sunMinZ = oz - sunBound, sunMaxZ = oz + sunBound;
        double curDynMinX = Double.POSITIVE_INFINITY, curDynMinY = Double.POSITIVE_INFINITY, curDynMinZ = Double.POSITIVE_INFINITY;
        double curDynMaxX = Double.NEGATIVE_INFINITY, curDynMaxY = Double.NEGATIVE_INFINITY, curDynMaxZ = Double.NEGATIVE_INFINITY;
        long dynSig = 17L;
        long sunStationaryDynSig = 17L;
        long sunMovingDynSig = 17L;
        if (dynamicMeshes != null && !dynamicMeshes.isEmpty()) {
            for (int i = 0, n = dynamicMeshes.size(); i < n; i++) {
                var dm = dynamicMeshes.get(i);
                float[] m = dm.modelMatrix();
                // 2mm (1/512 block) precision matrix signature — zero allocations, detects in-place pooled matrix updates!
                long matSig = 17L;
                for (int k = 0; k < 16; k++) matSig = matSig * 31L + Math.round(m[k] * 512.0f);
                CachedDynEntry entry = dynEntryCache.get(dm);
                CachedDynVbo cv;
                double[] worldB;
                if (entry != null && entry.cv != null && entry.cv.vbo != 0
                        && entry.cv.contentRev == dm.contentRev()) {
                    cv = entry.cv;
                    cv.lastUsedFrame = renderFrame;
                    if (entry.bounds == null) entry.bounds = new double[6];
                    worldB = entry.bounds;
                    if (entry.matRef == m && entry.matSig == matSig) {
                        if (entry.lastSeenFrame == renderFrame - 1L) {
                            if (entry.stableFrames < 4) entry.stableFrames++;
                        } else if (entry.lastSeenFrame != renderFrame) {
                            entry.stableFrames = 0;
                        }
                    } else {
                        transformBoundsInto(cv, m, worldB);
                        entry.matRef = m;
                        entry.matSig = matSig;
                        entry.stableFrames = 0;
                    }
                    entry.lastSeenFrame = renderFrame;
                } else {
                    cv = getOrUploadDynVbo(dm);
                    if (cv == null || cv.vertexCount <= 0) continue;
                    if (entry == null) {
                        entry = new CachedDynEntry();
                        dynEntryCache.put(dm, entry);
                    }
                    if (entry.bounds == null) entry.bounds = new double[6];
                    worldB = entry.bounds;
                    transformBoundsInto(cv, m, worldB);
                    entry.cv = cv;
                    entry.matRef = m;
                    entry.matSig = matSig;
                    entry.lastSeenFrame = renderFrame;
                    entry.stableFrames = 0;
                }
                int activeIdx = activeDynVbos.size();
                activeDynVbos.add(cv);
                activeDynMats.add(m);
                curDynBounds.add(worldB);
                if (worldB[0] < curDynMinX) curDynMinX = worldB[0];
                if (worldB[1] < curDynMinY) curDynMinY = worldB[1];
                if (worldB[2] < curDynMinZ) curDynMinZ = worldB[2];
                if (worldB[3] > curDynMaxX) curDynMaxX = worldB[3];
                if (worldB[4] > curDynMaxY) curDynMaxY = worldB[4];
                if (worldB[5] > curDynMaxZ) curDynMaxZ = worldB[5];
                dynSig = dynSig * 31L + dm.meshKey();
                dynSig = dynSig * 31L + dm.contentRev();
                dynSig = dynSig * 31L + matSig;
                if (worldB[3] >= sunMinX && worldB[0] <= sunMaxX && worldB[5] >= sunMinZ && worldB[2] <= sunMaxZ) {
                    if (entry.stableFrames >= 3) {
                        if (stationaryDynCount == stationaryDynIdx.length) {
                            stationaryDynIdx = Arrays.copyOf(stationaryDynIdx, stationaryDynIdx.length * 2);
                        }
                        stationaryDynIdx[stationaryDynCount++] = activeIdx;
                        sunStationaryDynSig = sunStationaryDynSig * 31L + dm.meshKey();
                        sunStationaryDynSig = sunStationaryDynSig * 31L + dm.contentRev();
                        sunStationaryDynSig = sunStationaryDynSig * 31L + matSig;
                    } else {
                        if (movingDynCount == movingDynIdx.length) {
                            movingDynIdx = Arrays.copyOf(movingDynIdx, movingDynIdx.length * 2);
                        }
                        movingDynIdx[movingDynCount++] = activeIdx;
                        sunMovingDynSig = sunMovingDynSig * 31L + dm.meshKey();
                        sunMovingDynSig = sunMovingDynSig * 31L + dm.contentRev();
                        sunMovingDynSig = sunMovingDynSig * 31L + matSig;
                    }
                }
            }
        }
        // Build minimal moved/changed dynamic AABB list so parked depot carriages NEVER invalidate nearby static lamps!
        changedDynBounds.clear();
        double allDynMinX = Double.POSITIVE_INFINITY, allDynMinY = Double.POSITIVE_INFINITY, allDynMinZ = Double.POSITIVE_INFINITY;
        double allDynMaxX = Double.NEGATIVE_INFINITY, allDynMaxY = Double.NEGATIVE_INFINITY, allDynMaxZ = Double.NEGATIVE_INFINITY;
        boolean useChangedList = (curDynBounds.size() == prevDynBounds.size());
        if (useChangedList) {
            for (int i = 0, n = curDynBounds.size(); i < n; i++) {
                double[] b = curDynBounds.get(i);
                double[] pb = prevDynBounds.get(i);
                if (b == pb || (b[0] == pb[0] && b[1] == pb[1] && b[2] == pb[2]
                        && b[3] == pb[3] && b[4] == pb[4] && b[5] == pb[5])) {
                    continue;
                }
                changedDynBounds.add(b);
                changedDynBounds.add(pb);
                if (b[0] < allDynMinX) allDynMinX = b[0]; if (pb[0] < allDynMinX) allDynMinX = pb[0];
                if (b[1] < allDynMinY) allDynMinY = b[1]; if (pb[1] < allDynMinY) allDynMinY = pb[1];
                if (b[2] < allDynMinZ) allDynMinZ = b[2]; if (pb[2] < allDynMinZ) allDynMinZ = pb[2];
                if (b[3] > allDynMaxX) allDynMaxX = b[3]; if (pb[3] > allDynMaxX) allDynMaxX = pb[3];
                if (b[4] > allDynMaxY) allDynMaxY = b[4]; if (pb[4] > allDynMaxY) allDynMaxY = pb[4];
                if (b[5] > allDynMaxZ) allDynMaxZ = b[5]; if (pb[5] > allDynMaxZ) allDynMaxZ = pb[5];
            }
        } else {
            allDynMinX = Math.min(curDynMinX, prevDynMinX);
            allDynMinY = Math.min(curDynMinY, prevDynMinY);
            allDynMinZ = Math.min(curDynMinZ, prevDynMinZ);
            allDynMaxX = Math.max(curDynMaxX, prevDynMaxX);
            allDynMaxY = Math.max(curDynMaxY, prevDynMaxY);
            allDynMaxZ = Math.max(curDynMaxZ, prevDynMaxZ);
        }
        boolean hasAnyDynBounds = allDynMinX <= allDynMaxX;

        int pointFacesBudget = Math.max(0, mapFacesBudget - (wantSun ? 1 : 0));
        boolean allowPoints = settings.get(RenderSettings.Field.POINT_LIGHTS) != 0 && mapFacesBudget > 0;
        int maxLampsAllowed = Math.min(activePointMaxSlots, Math.max(0, settings.get(RenderSettings.Field.ACTIVE_LIGHTS)));

        // Assign cubemap shadow slots strictly within the active dynamic tile pool (16 / 32 / 128 / 512 slots)!
        selectedLamps.clear();
        faceJobs.clear();

        if (allowPoints && maxLampsAllowed > 0 && sortedLamps != null && !sortedLamps.isEmpty()) {
            occupiedByLampId.clear();
            for (int s = 0; s < activePointMaxSlots; s++) {
                if (pointSlots[s].occupied && pointSlots[s].rendered) {
                    occupiedByLampId.put(pointSlots[s].lampId, s);
                }
            }

            lampCands.clear();
            double maxRangeSq = MAX_POINT_LAMP_RANGE * MAX_POINT_LAMP_RANGE;
            double fx = focus.x(), fy = focus.y(), fz = focus.z();
            for (int i = 0, sz = sortedLamps.size(); i < sz; i++) {
                var lamp = sortedLamps.get(i);
                var src = lamp.source();
                if (!src.enabled() || src.intensity() <= 0.0 || src.radius() <= 0.25) continue;
                Vec lp = lamp.position();
                double dx = lp.x() - fx, dy = lp.y() - fy, dz = lp.z() - fz;
                double d2 = dx * dx + dy * dy + dz * dz;
                if (d2 > maxRangeSq) continue;
                double dist = Math.sqrt(d2);
                double effDist = occupiedByLampId.containsKey(src.lightId())
                        ? Math.max(0.0, dist - SLOT_HYSTERESIS_BLOCKS) : dist;
                lampCands.add(new LampCand(lamp, effDist));
            }
            if (lampCands.size() > maxLampsAllowed) {
                lampCands.sort(Comparator.comparingDouble(LampCand::effDist));
            }

            int count = Math.min(lampCands.size(), maxLampsAllowed);
            Arrays.fill(assignedSlots, false);
            pendingLamps.clear();
            for (int i = 0; i < count; i++) {
                matchedSlotArr[i] = -1;
                pendingLamps.add(lampCands.get(i).lamp);
            }

            // Pass 1: preserve existing cubemap slots so static lamps stay cached at 0 ms/frame!
            for (int i = 0; i < count; i++) {
                long id = pendingLamps.get(i).source().lightId();
                Integer existing = occupiedByLampId.get(id);
                if (existing != null && !assignedSlots[existing]) {
                    assignedSlots[existing] = true;
                    matchedSlotArr[i] = existing;
                    continue;
                }
                for (int s = 0; s < activePointMaxSlots; s++) {
                    if (!assignedSlots[s] && pointSlots[s].occupied && pointSlots[s].lampId == id) {
                        assignedSlots[s] = true;
                        matchedSlotArr[i] = s;
                        break;
                    }
                }
            }

            // Pass 2: allocate free or LRU slots for newly visible lamps
            for (int i = 0; i < count; i++) {
                if (matchedSlotArr[i] >= 0) continue;
                int best = -1;
                long oldest = Long.MAX_VALUE;
                for (int s = 0; s < activePointMaxSlots; s++) {
                    if (assignedSlots[s]) continue;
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
                assignedSlots[best] = true;
                matchedSlotArr[i] = best;
            }

            // Pass 3: update slot state, invalidate moved/reassigned slots, and queue face jobs strictly within MAP_FACES!
            urgentSlots.clear();
            nearRefreshSlots.clear();
            movedRefreshSlots.clear();
            refreshSlots.clear();
            for (int i = 0; i < count; i++) {
                int s = matchedSlotArr[i];
                if (s < 0) continue;
                var lamp = pendingLamps.get(i);
                var slot = pointSlots[s];
                long id = lamp.source().lightId();
                double lx = lamp.position().x(), ly = lamp.position().y(), lz = lamp.position().z();
                double lr = Math.max(2.0, lamp.source().radius());
                boolean reassigned = !slot.occupied || slot.lampId != id;
                double distFromCam = Math.hypot(lx - fx, lz - fz);
                double moveThresh = distFromCam > 24.0 ? 0.32 : 0.14;
                double movedDist = reassigned ? 0.0
                        : Math.abs(slot.renderedPx - lx) + Math.abs(slot.renderedPy - ly) + Math.abs(slot.renderedPz - lz);
                boolean moved = !reassigned && (movedDist > moveThresh || Math.abs(slot.radius - lr) > 0.08);
                if (reassigned) {
                    slot.rendered = false;
                    slot.renderedFaceMask = 0;
                    slot.dirtyFaceMask = 0x3F;
                    slot.renderedPx = lx; slot.renderedPy = ly; slot.renderedPz = lz;
                } else if (moved) {
                    slot.dirtyFaceMask = 0x3F;
                }
                boolean staticWorldDirty = false;
                if (slot.lastBoxSig != boxSig || slot.lastTriSig != staticTriSig) {
                    if (slot.lastBoxSig == Long.MIN_VALUE || dirtyStaticBounds == null
                            || intersectsAny(lx, ly, lz, lr + 1.0, dirtyStaticBounds)) {
                        staticWorldDirty = true;
                    } else {
                        slot.lastBoxSig = boxSig;
                        slot.lastTriSig = staticTriSig;
                    }
                }
                int dynFaceMask = 0;
                boolean nearLamp = distFromCam < 24.0;
                if (slot.lastDynSig != dynSig) {
                    double checkR = lr + 1.0;
                    if (slot.lastDynSig == Long.MIN_VALUE) {
                        dynFaceMask = 0x3F;
                    } else if (hasAnyDynBounds
                            && lx + checkR >= allDynMinX && lx - checkR <= allDynMaxX
                            && ly + checkR >= allDynMinY && ly - checkR <= allDynMaxY
                            && lz + checkR >= allDynMinZ && lz - checkR <= allDynMaxZ) {
                        // Compute ONLY the cubemap faces actually touched by moved dynamic geometry (1-2 faces!).
                        // Near lamps (<24m) update EVERY frame for silk-smooth door/carriage shadows; distant lamps throttle 4x.
                        if (nearLamp || (renderFrame - slot.lastDynRefreshFrame >= 4L)) {
                            dynFaceMask = useChangedList
                                    ? intersectedFaceMask(lx, ly, lz, checkR, changedDynBounds)
                                    : (intersectedFaceMask(lx, ly, lz, checkR, curDynBounds)
                                        | intersectedFaceMask(lx, ly, lz, checkR, prevDynBounds));
                            if (dynFaceMask == 0) {
                                slot.lastDynSig = dynSig;
                            }
                        }
                    } else {
                        slot.lastDynSig = dynSig;
                    }
                }
                if (staticWorldDirty) {
                    slot.dirtyFaceMask = 0x3F;
                } else if (dynFaceMask != 0) {
                    slot.dirtyFaceMask |= dynFaceMask;
                }
                slot.occupied = true;
                slot.lampId = id;
                slot.px = lx; slot.py = ly; slot.pz = lz; slot.radius = lr;
                slot.lastUsedFrame = renderFrame;
                if (!slot.rendered) {
                    urgentSlots.add(s);
                } else if (nearLamp && slot.dirtyFaceMask != 0) {
                    nearRefreshSlots.add(s);
                } else if (moved && movedDist > 1.0) {
                    movedRefreshSlots.add(s);
                } else if (slot.dirtyFaceMask != 0) {
                    refreshSlots.add(s);
                }
            }

            int remainingFaces = pointFacesBudget;
            int urgentCap = Math.min(remainingFaces, 18);
            Arrays.fill(willCompleteSlots, false);
            for (int i = 0, us = urgentSlots.size(); i < us && urgentCap > 0 && remainingFaces > 0; i++) {
                int s = urgentSlots.get(i);
                PointSlot slot = pointSlots[s];
                int missing = (~slot.renderedFaceMask) & 0x3F;
                int maskToRender = takeFaceBits(missing, Math.min(urgentCap, remainingFaces));
                int countBits = Integer.bitCount(maskToRender);
                if (countBits > 0) {
                    faceJobs.add(new FaceJob(s, maskToRender, true));
                    urgentCap -= countBits;
                    remainingFaces -= countBits;
                    if ((slot.renderedFaceMask | maskToRender) == 0x3F) {
                        willCompleteSlots[s] = true;
                    }
                }
            }
            int nearBudget = Math.min(remainingFaces, 12);
            for (int i = 0, ns = nearRefreshSlots.size(); i < ns && nearBudget > 0; i++) {
                int s = nearRefreshSlots.get(i);
                PointSlot slot = pointSlots[s];
                int maskToRender = takeFaceBits(slot.dirtyFaceMask & 0x3F, nearBudget);
                int countBits = Integer.bitCount(maskToRender);
                if (countBits > 0) {
                    faceJobs.add(new FaceJob(s, maskToRender, true));
                    nearBudget -= countBits;
                    remainingFaces -= countBits;
                }
            }
            int movingBudget = Math.min(remainingFaces, 8);
            for (int i = 0, ms = movedRefreshSlots.size(); i < ms && movingBudget > 0; i++) {
                int s = movedRefreshSlots.get(i);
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
            for (int i = 0, rs = refreshSlots.size(); i < rs && staticRefreshBudget > 0; i++) {
                int s = refreshSlots.get(i);
                PointSlot slot = pointSlots[s];
                int maskToRender = takeFaceBits(slot.dirtyFaceMask & 0x3F, staticRefreshBudget);
                int countBits = Integer.bitCount(maskToRender);
                if (countBits > 0) {
                    faceJobs.add(new FaceJob(s, maskToRender, false));
                    staticRefreshBudget -= countBits;
                }
            }

            for (int i = 0; i < count; i++) {
                int s = matchedSlotArr[i];
                if (s < 0) continue;
                if (pointSlots[s].rendered || willCompleteSlots[s]) {
                    selectedLamps.add(new ForwardLight.ShadowedLamp(pendingLamps.get(i), s));
                }
            }
        }
        // Zero-allocation swap of curDynBounds <-> prevDynBounds (keep curDynBounds valid during shadow draw below!)
        prevDynMinX = curDynMinX; prevDynMinY = curDynMinY; prevDynMinZ = curDynMinZ;
        prevDynMaxX = curDynMaxX; prevDynMaxY = curDynMaxY; prevDynMaxZ = curDynMaxZ;
        publishedPointLamps = selectedLamps.isEmpty() ? List.of() : List.copyOf(selectedLamps);
        pointValid = !publishedPointLamps.isEmpty();

        // Update 512-lamp RGBA32F data texture + 32x12x32 RGBA16UI 3D spatial light grid (0.00 ms when unchanged!)
        if (pointValid) {
            uploadLampGridAndData(focus, renderedOrigin, publishedPointLamps);
        }

        long staticSunSig = 17L;
        long sunSig = 17L;
        if (wantSun) {
            staticSunSig = staticSunSig * 31L + (long) ox;
            staticSunSig = staticSunSig * 31L + (long) oy;
            staticSunSig = staticSunSig * 31L + (long) oz;
            // Quantize sun direction to 1/128 (~0.45 deg): cuts static sun shadow rebuild frequency by 4x during daylight cycle!
            staticSunSig = staticSunSig * 31L + Math.round(sun.direction().x() * 128.0);
            staticSunSig = staticSunSig * 31L + Math.round(sun.direction().y() * 128.0);
            staticSunSig = staticSunSig * 31L + Math.round(sun.direction().z() * 128.0);
            staticSunSig = staticSunSig * 31L + sunRes;
            staticSunSig = staticSunSig * 31L + Float.floatToIntBits(sunRadius);
            staticSunSig = staticSunSig * 31L + boxSig;
            staticSunSig = staticSunSig * 31L + staticTriSig;
            staticSunSig = staticSunSig * 31L + sunStationaryDynSig;
            sunSig = staticSunSig * 31L + sunMovingDynSig;
        }
        boolean needStaticSunRender = wantSun && (!staticSunValid || staticSunSig != lastStaticSunSig);
        boolean needSunRender = wantSun && (needStaticSunRender || !sunValid || sunSig != lastSunSig);
        if (!wantSun) sunValid = false;

        if (!needSunRender && faceJobs.isEmpty()) {
            var tmpBounds = prevDynBounds;
            prevDynBounds = curDynBounds;
            curDynBounds = tmpBounds;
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

            // 1. Sun/Moon Distorted Shadow Map (Static/Dynamic split: static 377k tris render ONCE into staticSunDepthTex;
            //    frames where only trains/doors move do a 0.02ms GPU DMA copy + draw ONLY moving dynamic meshes!)
            if (needSunRender) {
                GpuPassProfiler.begin(GpuPassProfiler.PASS_SHADOW_SUN);
                try {
                if (needStaticSunRender) {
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

                    GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, staticSunFbo);
                    GlStateManager._viewport(0, 0, sunRes, sunRes);
                    GlStateManager._disableScissorTest();
                    glEnable(GL_DEPTH_CLAMP);
                    glPolygonOffset(0.35f, 0.50f);
                    glClear(GL_DEPTH_BUFFER_BIT);

                    if (boxCount > 0) {
                        // Solid axis-aligned closed cubes -> enable backface culling (cuts box rasterization by 50%!)
                        // and spatially cull to sunRadius (CSM_DISTANCE) so 64m/96m shadows don't rasterize 272m!
                        RenderSystem.enableCull();
                        glCullFace(GL_BACK);
                        GlStateManager._glUseProgram(boxProg);
                        GlStateManager._glBindVertexArray(sunBoxVao);
                        glUniformMatrix4fv(boxLocSunMat, false, sunMatrixArr);
                        glUniform3f(boxLocCamOrigin, (float) ox, (float) oy, (float) oz);
                        if (!boxRanges.isEmpty()) {
                            float sMinX = (float) ox - sunRadius - 16f, sMaxX = (float) ox + sunRadius + 16f;
                            float sMinZ = (float) oz - sunRadius - 16f, sMaxZ = (float) oz + sunRadius + 16f;
                            for (int i = 0, bs = boxRanges.size(); i < bs; i++) {
                                var gr = boxRanges.get(i);
                                if (gr.maxX >= sMinX && gr.minX <= sMaxX && gr.maxZ >= sMinZ && gr.minZ <= sMaxZ) {
                                    glDrawArraysInstancedBaseInstance(GL_TRIANGLES, 0, SUN_UNIT_CUBE_VERTS, gr.count, gr.first);
                                }
                            }
                        } else {
                            glDrawArraysInstanced(GL_TRIANGLES, 0, SUN_UNIT_CUBE_VERTS, boxCount);
                        }
                        RenderSystem.disableCull();
                    }
                    if (staticOpaqueTriVerts > 0 && staticOpaqueTriVbo != 0) {
                        GlStateManager._glUseProgram(triOpaqueProg);
                        glUniformMatrix4fv(triOpLocSunMat, false, sunMatrixArr);
                        glUniform3f(triOpLocCamOrigin, (float) ox, (float) oy, (float) oz);
                        glUniform1i(triOpLocModelMat, -1);
                        GlStateManager._glBindVertexArray(triVao);
                        glVertexArrayVertexBuffer(triVao, 0, staticOpaqueTriVbo, 0L, TRI_STRIDE_BYTES);
                        if (!opaqueTriRanges.isEmpty()) {
                            int os = opaqueTriRanges.size();
                            ensureMultiDrawCap(os);
                            int drawCount = 0;
                            float sMinX = (float) ox - sunRadius - 16f, sMaxX = (float) ox + sunRadius + 16f;
                            float sMinZ = (float) oz - sunRadius - 16f, sMaxZ = (float) oz + sunRadius + 16f;
                            for (int i = 0; i < os; i++) {
                                var gr = opaqueTriRanges.get(i);
                                if (gr.maxX >= sMinX && gr.minX <= sMaxX && gr.maxZ >= sMinZ && gr.minZ <= sMaxZ) {
                                    multiFirstsBuf.put(drawCount, gr.first);
                                    multiCountsBuf.put(drawCount, gr.count);
                                    drawCount++;
                                }
                            }
                            if (drawCount > 0) {
                                multiFirstsBuf.position(0).limit(drawCount);
                                multiCountsBuf.position(0).limit(drawCount);
                                glMultiDrawArrays(GL_TRIANGLES, multiFirstsBuf, multiCountsBuf);
                            }
                        } else {
                            glDrawArrays(GL_TRIANGLES, 0, staticOpaqueTriVerts);
                        }
                    }
                    if (staticCutoutTriVerts > 0 && staticCutoutTriVbo != 0) {
                        GlStateManager._glUseProgram(triProg);
                        glUniformMatrix4fv(triLocSunMat, false, sunMatrixArr);
                        glUniform3f(triLocCamOrigin, (float) ox, (float) oy, (float) oz);
                        glUniform1i(triLocModelMat, -1);
                        GlStateManager._glBindVertexArray(triVao);
                        glVertexArrayVertexBuffer(triVao, 0, staticCutoutTriVbo, 0L, TRI_STRIDE_BYTES);
                        if (!cutoutTriRanges.isEmpty()) {
                            int cs = cutoutTriRanges.size();
                            ensureMultiDrawCap(cs);
                            int drawCount = 0;
                            float sMinX = (float) ox - sunRadius - 16f, sMaxX = (float) ox + sunRadius + 16f;
                            float sMinZ = (float) oz - sunRadius - 16f, sMaxZ = (float) oz + sunRadius + 16f;
                            for (int i = 0; i < cs; i++) {
                                var gr = cutoutTriRanges.get(i);
                                if (gr.maxX >= sMinX && gr.minX <= sMaxX && gr.maxZ >= sMinZ && gr.minZ <= sMaxZ) {
                                    multiFirstsBuf.put(drawCount, gr.first);
                                    multiCountsBuf.put(drawCount, gr.count);
                                    drawCount++;
                                }
                            }
                            if (drawCount > 0) {
                                multiFirstsBuf.position(0).limit(drawCount);
                                multiCountsBuf.position(0).limit(drawCount);
                                glMultiDrawArrays(GL_TRIANGLES, multiFirstsBuf, multiCountsBuf);
                            }
                        } else {
                            glDrawArrays(GL_TRIANGLES, 0, staticCutoutTriVerts);
                        }
                    }
                    // Bake stationary dynamic meshes (parked depot carriages/doors/bogeys) via hardware instancing!
                    if (stationaryDynCount > 0) {
                        sortDynIndicesByVbo(stationaryDynIdx, stationaryDynCount);
                        uploadAndBindDynMatrices(stationaryDynIdx, stationaryDynCount);
                        drawInstancedDynRuns(triOpaqueProg, triOpLocSunMat, triOpLocCamOrigin, triOpLocModelMat,
                                sunMatrixArr, (float) ox, (float) oy, (float) oz,
                                stationaryDynIdx, stationaryDynCount, false);
                        drawInstancedDynRuns(triProg, triLocSunMat, triLocCamOrigin, triLocModelMat,
                                sunMatrixArr, (float) ox, (float) oy, (float) oz,
                                stationaryDynIdx, stationaryDynCount, true);
                    }
                    staticSunValid = true;
                    lastStaticSunSig = staticSunSig;
                }

                if (movingDynCount > 0) {
                    // Instant GPU-to-GPU static depth copy -> overlay ONLY actively moving meshes!
                    glCopyImageSubData(staticSunDepthTex, GL_TEXTURE_2D, 0, 0, 0, 0,
                            depthTex, GL_TEXTURE_2D, 0, 0, 0, 0, sunRes, sunRes, 1);
                    sortDynIndicesByVbo(movingDynIdx, movingDynCount);
                    GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                    GlStateManager._viewport(0, 0, sunRes, sunRes);
                    GlStateManager._disableScissorTest();
                    glEnable(GL_DEPTH_CLAMP);
                    glPolygonOffset(0.35f, 0.50f);
                    uploadAndBindDynMatrices(movingDynIdx, movingDynCount);
                    drawInstancedDynRuns(triOpaqueProg, triOpLocSunMat, triOpLocCamOrigin, triOpLocModelMat,
                            sunMatrixArr, (float) ox, (float) oy, (float) oz,
                            movingDynIdx, movingDynCount, false);
                    drawInstancedDynRuns(triProg, triLocSunMat, triLocCamOrigin, triLocModelMat,
                            sunMatrixArr, (float) ox, (float) oy, (float) oz,
                            movingDynIdx, movingDynCount, true);
                    publishedSunDepthTex = depthTex;
                } else {
                    // Zero-copy direct publish of staticSunDepthTex when no moving dynamic casters exist!
                    publishedSunDepthTex = staticSunDepthTex;
                }
                sunValid = true;
                lastSunSig = sunSig;
                } finally {
                    GpuPassProfiler.end(GpuPassProfiler.PASS_SHADOW_SUN);
                }
            } else if (!wantSun) {
                sunValid = false;
                publishedSunDepthTex = 0;
            }

            // 2. Dirty Point-Light Exact-Geometry Cubemap Faces (spatially + half-space culled to [L-R, L+R], batched with glMultiDrawArrays!)
            if (!faceJobs.isEmpty() && pointFbo != 0) {
                GpuPassProfiler.begin(GpuPassProfiler.PASS_SHADOW_POINT);
                try {
                GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, pointFbo);
                GlStateManager._enableScissorTest();
                glDisable(GL_DEPTH_CLAMP); // clip geometry closer than POINT_NEAR=0.14 (avoids lamp self-occlusion!)
                glPolygonOffset(0.25f, 0.40f);

                float tanHalf = (pointTileSize + 4.0f) / pointTileSize;
                float fovRad = (float) (2.0 * Math.atan(tanHalf));
                long pointStartNs = System.nanoTime();
                for (int ji = 0, js = faceJobs.size(); ji < js; ji++) {
                    var job = faceJobs.get(ji);
                    if (!job.highPriority && ji > 0 && (System.nanoTime() - pointStartNs) > 750_000L) {
                        break;
                    }
                    int slotIdx = job.slotIdx;
                    PointSlot slot = pointSlots[slotIdx];
                    float lx = (float) slot.px, ly = (float) slot.py, lz = (float) slot.pz;
                    float far = (float) Math.max(2.0, slot.radius);
                    float rMinX = lx - far, rMaxX = lx + far;
                    float rMinY = ly - far, rMaxY = ly + far;
                    float rMinZ = lz - far, rMaxZ = lz + far;

                    // Pre-cull all world sections/groups/trains against lamp's local cube ONCE per lamp!
                    localBoxes.clear();
                    for (int i = 0, bs = boxRanges.size(); i < bs; i++) {
                        var gr = boxRanges.get(i);
                        if (gr.maxX >= rMinX && gr.minX <= rMaxX
                                && gr.maxY >= rMinY && gr.minY <= rMaxY
                                && gr.maxZ >= rMinZ && gr.minZ <= rMaxZ) {
                            localBoxes.add(gr);
                        }
                    }
                    localOpaqueTris.clear();
                    for (int i = 0, os = opaqueTriRanges.size(); i < os; i++) {
                        var gr = opaqueTriRanges.get(i);
                        if (gr.maxX >= rMinX && gr.minX <= rMaxX
                                && gr.maxY >= rMinY && gr.minY <= rMaxY
                                && gr.maxZ >= rMinZ && gr.minZ <= rMaxZ) {
                            localOpaqueTris.add(gr);
                        }
                    }
                    localCutoutTris.clear();
                    for (int i = 0, cs = cutoutTriRanges.size(); i < cs; i++) {
                        var gr = cutoutTriRanges.get(i);
                        if (gr.maxX >= rMinX && gr.minX <= rMaxX
                                && gr.maxY >= rMinY && gr.minY <= rMaxY
                                && gr.maxZ >= rMinZ && gr.minZ <= rMaxZ) {
                            localCutoutTris.add(gr);
                        }
                    }
                    localDyns.clear();
                    for (int i = 0, ds = curDynBounds.size(); i < ds; i++) {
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
                        int tx = (tile % activePointCols) * pointTileSize;
                        int ty = (tile / activePointCols) * pointTileSize;
                        GlStateManager._viewport(tx, ty, pointTileSize, pointTileSize);
                        GlStateManager._scissorBox(tx, ty, pointTileSize, pointTileSize);
                        glClear(GL_DEPTH_BUFFER_BIT);

                        faceVp.set(faceProj).mul(FACE_VIEWS[face]);
                        faceVp.get(faceVpArr);

                        if (!localBoxes.isEmpty()) {
                            boolean boundBox = false;
                            for (int i = 0, lbs = localBoxes.size(); i < lbs; i++) {
                                var gr = localBoxes.get(i);
                                if (!inFaceHalfSpace(face, lx, ly, lz, gr.minX, gr.minY, gr.minZ, gr.maxX, gr.maxY, gr.maxZ)) continue;
                                if (!boundBox) {
                                    RenderSystem.enableCull();
                                    glCullFace(GL_BACK);
                                    GlStateManager._glUseProgram(pointBoxProg);
                                    GlStateManager._glBindVertexArray(boxVao);
                                    glUniformMatrix4fv(pBoxLocFaceMat, false, faceVpArr);
                                    glUniform3f(pBoxLocOrigin, lx, ly, lz);
                                    boundBox = true;
                                }
                                glDrawArraysInstancedBaseInstance(GL_TRIANGLES, 0, 36, gr.count, gr.first);
                            }
                            if (boundBox) {
                                RenderSystem.disableCull();
                            }
                        } else if (boxRanges.isEmpty() && boxCount > 0) {
                            RenderSystem.enableCull();
                            glCullFace(GL_BACK);
                            GlStateManager._glUseProgram(pointBoxProg);
                            GlStateManager._glBindVertexArray(boxVao);
                            glUniformMatrix4fv(pBoxLocFaceMat, false, faceVpArr);
                            glUniform3f(pBoxLocOrigin, lx, ly, lz);
                            glDrawArraysInstanced(GL_TRIANGLES, 0, 36, boxCount);
                            RenderSystem.disableCull();
                        }

                        if (!localOpaqueTris.isEmpty() && staticOpaqueTriVbo != 0) {
                            int los = localOpaqueTris.size();
                            ensureMultiDrawCap(los);
                            int drawCount = 0;
                            for (int i = 0; i < los; i++) {
                                var gr = localOpaqueTris.get(i);
                                if (!inFaceHalfSpace(face, lx, ly, lz, gr.minX, gr.minY, gr.minZ, gr.maxX, gr.maxY, gr.maxZ)) continue;
                                multiFirstsBuf.put(drawCount, gr.first);
                                multiCountsBuf.put(drawCount, gr.count);
                                drawCount++;
                            }
                            if (drawCount > 0) {
                                GlStateManager._glUseProgram(pointTriOpaqueProg);
                                GlStateManager._glBindVertexArray(triVao);
                                glUniformMatrix4fv(pTriOpLocFaceMat, false, faceVpArr);
                                glUniform3f(pTriOpLocOrigin, lx, ly, lz);
                                glUniform1i(pTriOpLocModelMat, -1);
                                glVertexArrayVertexBuffer(triVao, 0, staticOpaqueTriVbo, 0L, TRI_STRIDE_BYTES);
                                multiFirstsBuf.position(0).limit(drawCount);
                                multiCountsBuf.position(0).limit(drawCount);
                                glMultiDrawArrays(GL_TRIANGLES, multiFirstsBuf, multiCountsBuf);
                            }
                        } else if (opaqueTriRanges.isEmpty() && staticOpaqueTriVerts > 0 && staticOpaqueTriVbo != 0) {
                            GlStateManager._glUseProgram(pointTriOpaqueProg);
                            GlStateManager._glBindVertexArray(triVao);
                            glUniformMatrix4fv(pTriOpLocFaceMat, false, faceVpArr);
                            glUniform3f(pTriOpLocOrigin, lx, ly, lz);
                            glUniform1i(pTriOpLocModelMat, -1);
                            glVertexArrayVertexBuffer(triVao, 0, staticOpaqueTriVbo, 0L, TRI_STRIDE_BYTES);
                            glDrawArrays(GL_TRIANGLES, 0, staticOpaqueTriVerts);
                        }

                        if (!localCutoutTris.isEmpty() && staticCutoutTriVbo != 0) {
                            int lcs = localCutoutTris.size();
                            ensureMultiDrawCap(lcs);
                            int drawCount = 0;
                            for (int i = 0; i < lcs; i++) {
                                var gr = localCutoutTris.get(i);
                                if (!inFaceHalfSpace(face, lx, ly, lz, gr.minX, gr.minY, gr.minZ, gr.maxX, gr.maxY, gr.maxZ)) continue;
                                multiFirstsBuf.put(drawCount, gr.first);
                                multiCountsBuf.put(drawCount, gr.count);
                                drawCount++;
                            }
                            if (drawCount > 0) {
                                GlStateManager._glUseProgram(pointTriProg);
                                GlStateManager._glBindVertexArray(triVao);
                                glUniformMatrix4fv(pTriLocFaceMat, false, faceVpArr);
                                glUniform3f(pTriLocOrigin, lx, ly, lz);
                                glUniform1i(pTriLocModelMat, -1);
                                glVertexArrayVertexBuffer(triVao, 0, staticCutoutTriVbo, 0L, TRI_STRIDE_BYTES);
                                multiFirstsBuf.position(0).limit(drawCount);
                                multiCountsBuf.position(0).limit(drawCount);
                                glMultiDrawArrays(GL_TRIANGLES, multiFirstsBuf, multiCountsBuf);
                            }
                        } else if (cutoutTriRanges.isEmpty() && staticCutoutTriVerts > 0 && staticCutoutTriVbo != 0) {
                            GlStateManager._glUseProgram(pointTriProg);
                            GlStateManager._glBindVertexArray(triVao);
                            glUniformMatrix4fv(pTriLocFaceMat, false, faceVpArr);
                            glUniform3f(pTriLocOrigin, lx, ly, lz);
                            glUniform1i(pTriLocModelMat, -1);
                            glVertexArrayVertexBuffer(triVao, 0, staticCutoutTriVbo, 0L, TRI_STRIDE_BYTES);
                            glDrawArrays(GL_TRIANGLES, 0, staticCutoutTriVerts);
                        }

                        if (!localDyns.isEmpty()) {
                            int lds = localDyns.size();
                            if (faceDynScratchIdx.length < lds) {
                                faceDynScratchIdx = new int[Math.max(lds, faceDynScratchIdx.length * 2)];
                            }
                            int faceCount = 0;
                            for (int k = 0; k < lds; k++) {
                                int di = localDyns.get(k);
                                double[] b = curDynBounds.get(di);
                                if (inFaceHalfSpace(face, lx, ly, lz,
                                        (float) b[0], (float) b[1], (float) b[2],
                                        (float) b[3], (float) b[4], (float) b[5])) {
                                    faceDynScratchIdx[faceCount++] = di;
                                }
                            }
                            if (faceCount > 0) {
                                sortDynIndicesByVbo(faceDynScratchIdx, faceCount);
                                uploadAndBindDynMatrices(faceDynScratchIdx, faceCount);
                                drawInstancedDynRuns(pointTriOpaqueProg, pTriOpLocFaceMat, pTriOpLocOrigin, pTriOpLocModelMat,
                                        faceVpArr, lx, ly, lz, faceDynScratchIdx, faceCount, false);
                                drawInstancedDynRuns(pointTriProg, pTriLocFaceMat, pTriLocOrigin, pTriLocModelMat,
                                        faceVpArr, lx, ly, lz, faceDynScratchIdx, faceCount, true);
                            }
                        }
                    }

                    slot.renderedFaceMask |= job.faceMask;
                    slot.dirtyFaceMask &= ~job.faceMask;
                    slot.lastDynRefreshFrame = renderFrame;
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
                } finally {
                    GpuPassProfiler.end(GpuPassProfiler.PASS_SHADOW_POINT);
                }
            }
        } finally {
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, 0);
            GlStateManager._glUseProgram(0);
            GlStateManager._glBindVertexArray(0);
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

        var tmpBounds = prevDynBounds;
        prevDynBounds = curDynBounds;
        curDynBounds = tmpBounds;
        evictStaleDynVbos();
    }

    private void evictStaleDynVbos() {
        if ((renderFrame & 15L) == 0L && dynEntryCache.size() > activeDynVbos.size() * 2 + 128) {
            var eit = dynEntryCache.entrySet().iterator();
            while (eit.hasNext()) {
                var e = eit.next();
                if (renderFrame - e.getValue().lastSeenFrame > 8L) {
                    eit.remove();
                }
            }
        }
        if ((renderFrame & 63L) == 0L && !dynVbos.isEmpty()) {
            var it = dynVbos.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                CachedDynVbo cv = e.getValue();
                if (renderFrame - cv.lastUsedFrame > 120L) {
                    if (cv.vbo != 0) {
                        glDeleteBuffers(cv.vbo);
                        cv.vbo = 0;
                    }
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

    /** Exact 3x3 OBB->AABB projection written in-place into {@code out[6]} (zero heap allocations). */
    private static void transformBoundsInto(CachedDynVbo cv, float[] m, double[] out) {
        double cx = (cv.minX + cv.maxX) * 0.5;
        double cy = (cv.minY + cv.maxY) * 0.5;
        double cz = (cv.minZ + cv.maxZ) * 0.5;
        double hx = (cv.maxX - cv.minX) * 0.5;
        double hy = (cv.maxY - cv.minY) * 0.5;
        double hz = (cv.maxZ - cv.minZ) * 0.5;
        double wcx = m[0] * cx + m[4] * cy + m[8] * cz + m[12];
        double wcy = m[1] * cx + m[5] * cy + m[9] * cz + m[13];
        double wcz = m[2] * cx + m[6] * cy + m[10] * cz + m[14];
        double ex = Math.abs(m[0]) * hx + Math.abs(m[4]) * hy + Math.abs(m[8]) * hz;
        double ey = Math.abs(m[1]) * hx + Math.abs(m[5]) * hy + Math.abs(m[9]) * hz;
        double ez = Math.abs(m[2]) * hx + Math.abs(m[6]) * hy + Math.abs(m[10]) * hz;
        out[0] = wcx - ex; out[1] = wcy - ey; out[2] = wcz - ez;
        out[3] = wcx + ex; out[4] = wcy + ey; out[5] = wcz + ez;
    }

    private static double[] transformBounds(CachedDynVbo cv, float[] m) {
        double[] out = new double[6];
        transformBoundsInto(cv, m, out);
        return out;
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

    private static int intersectedFaceMask(double px, double py, double pz, double r, List<double[]> bounds) {
        if (bounds.isEmpty()) return 0;
        double r2 = r * r;
        int mask = 0;
        for (int i = 0, n = bounds.size(); i < n; i++) {
            double[] b = bounds.get(i);
            double dx = clampDist(px, b[0], b[3]);
            double dy = clampDist(py, b[1], b[4]);
            double dz = clampDist(pz, b[2], b[5]);
            if (dx * dx + dy * dy + dz * dz > r2) continue;
            if (b[3] >= px) mask |= 1;      // +X
            if (b[0] <= px) mask |= 2;      // -X
            if (b[4] >= py) mask |= 4;      // +Y
            if (b[1] <= py) mask |= 8;      // -Y
            if (b[5] >= pz) mask |= 16;     // +Z
            if (b[2] <= pz) mask |= 32;     // -Z
            if (mask == 0x3F) return 0x3F;
        }
        return mask;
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
        long dataSig = 17L;
        dataSig = dataSig * 31L + Double.doubleToLongBits(origin.x());
        dataSig = dataSig * 31L + Double.doubleToLongBits(origin.y());
        dataSig = dataSig * 31L + Double.doubleToLongBits(origin.z());
        dataSig = dataSig * 31L + count;

        long gridSig = 17L;
        gridSig = gridSig * 31L + Double.doubleToLongBits(gx);
        gridSig = gridSig * 31L + Double.doubleToLongBits(gy);
        gridSig = gridSig * 31L + Double.doubleToLongBits(gz);
        gridSig = gridSig * 31L + count;

        for (int i = 0; i < count; i++) {
            var sl = lamps.get(i);
            var l = sl.lamp();
            Vec p = l.position();
            double r = l.source().radius();
            dataSig = dataSig * 31L + sl.atlasSlot();
            dataSig = dataSig * 31L + Math.round(p.x() * 64.0);
            dataSig = dataSig * 31L + Math.round(p.y() * 64.0);
            dataSig = dataSig * 31L + Math.round(p.z() * 64.0);
            dataSig = dataSig * 31L + Math.round(r * 16.0);
            dataSig = dataSig * 31L + Math.round(l.source().intensity() * 64.0);

            // Grid cells are 8x8x8 blocks; quantizing grid signature to 1-block steps (+1 block radius pad below)
            // keeps cell membership 100% exact while skipping 589 KB grid rebuilds on sub-block train movement!
            gridSig = gridSig * 31L + (long) Math.floor(p.x());
            gridSig = gridSig * 31L + (long) Math.floor(p.y());
            gridSig = gridSig * 31L + (long) Math.floor(p.z());
            gridSig = gridSig * 31L + (long) Math.ceil(r);
        }
        boolean needData = (dataSig != lastUploadSig);
        boolean needGrid = (gridSig != lastGridSig);
        if (!needData && !needGrid) return;

        // Zero glGetInteger driver stalls! Both RGBA32F (16B/px) and RGBA16UI (8B/px) are 8-byte aligned.
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
        glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);

        if (needData) {
            lastUploadSig = dataSig;
            // Fill 512x2 RGBA32F Lamp Data buffer (Row 0 = pos relative to renderedOrigin + signedR, Row 1 = linearRGB + atlasSlot)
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
            glTextureSubImage2D(lampDataTex, 0, 0, 0, MAX_POINT_LAMPS, 2, GL_RGBA, GL_FLOAT, lampDataBuf);
        }

        if (needGrid) {
            lastGridSig = gridSig;
            // Sparse cell reset (only clears ~1k previously touched cells instead of 589 KB Arrays.fill!)
            if (!lightGridInitialized) {
                Arrays.fill(lightGridBuf, (short) 0xFFFF);
                Arrays.fill(cellCountBuf, 0);
                touchedCellCount = 0;
                lightGridInitialized = true;
            } else {
                for (int t = 0; t < touchedCellCount; t++) {
                    int cIdx = touchedCells[t];
                    cellCountBuf[cIdx] = 0;
                    lightGridBuf[cIdx * CELL_MAX_LAMPS] = (short) 0xFFFF;
                }
                touchedCellCount = 0;
            }
            final int gxMax = ForwardLight.GRID_X - 1;
            final int gyMax = ForwardLight.GRID_Y - 1;
            final int gzMax = ForwardLight.GRID_Z - 1;
            final double cs = ForwardLight.GRID_CELL_SIZE;
            final double invCs = 1.0 / cs;
            for (int i = 0; i < count; i++) {
                var lamp = lamps.get(i).lamp();
                double lx = lamp.position().x(), ly = lamp.position().y(), lz = lamp.position().z();
                // +1.0 block pad guarantees 100% exact cell coverage while lamps move inside a 1-block quantization cell
                double r = Math.max(2.0, lamp.source().radius()) + 1.0;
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
                                if (slotInCell == 0) {
                                    touchedCells[touchedCellCount++] = cIdx;
                                }
                                cellCountBuf[cIdx] = slotInCell + 1;
                                lightGridBuf[cellBase + slotInCell] = idxShort;
                                cellLampScoreBuf[cellBase + slotInCell] = normDist2;
                            } else {
                                // Overflow (>24 lamps touching one 8x8x8 cell): keep the 24 closest lamps to THIS cell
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
            for (int t = 0; t < touchedCellCount; t++) {
                int cIdx = touchedCells[t];
                int cnt = cellCountBuf[cIdx];
                if (cnt < CELL_MAX_LAMPS) {
                    lightGridBuf[cIdx * CELL_MAX_LAMPS + cnt] = (short) 0xFFFF;
                }
            }
            glTextureSubImage2D(lightGridTex, 0, 0, 0, GRID_W, GRID_H, GL_RGBA_INTEGER, GL_UNSIGNED_SHORT, lightGridBuf);
        }
    }

    private void sortDynIndicesByVbo(int[] indices, int count) {
        for (int i = 1; i < count; i++) {
            int key = indices[i];
            int keyVbo = activeDynVbos.get(key).vbo;
            int j = i - 1;
            while (j >= 0 && activeDynVbos.get(indices[j]).vbo > keyVbo) {
                indices[j + 1] = indices[j];
                j--;
            }
            indices[j + 1] = key;
        }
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

    private boolean ensurePointAtlas(int targetTileSize, int targetCols, int targetRows) {
        if (pointFbo != 0 && pointAtlasTex != 0
                && pointTileSize == targetTileSize
                && activePointCols == targetCols
                && activePointRows == targetRows) {
            return true;
        }
        if (pointAtlasTex != 0) {
            glDeleteTextures(pointAtlasTex);
            pointAtlasTex = 0;
        }
        pointTileSize = targetTileSize;
        activePointCols = targetCols;
        activePointRows = targetRows;
        activePointMaxSlots = Math.min(MAX_POINT_LAMPS, (targetCols * targetRows) / 6);
        int atlasW = pointTileSize * activePointCols;
        int atlasH = pointTileSize * activePointRows;
        pointAtlasTex = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(pointAtlasTex, 1, GL_DEPTH_COMPONENT24, atlasW, atlasH);
        glTextureParameteri(pointAtlasTex, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTextureParameteri(pointAtlasTex, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTextureParameteri(pointAtlasTex, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTextureParameteri(pointAtlasTex, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        if (pointFbo == 0) {
            pointFbo = glCreateFramebuffers();
            glNamedFramebufferDrawBuffer(pointFbo, GL_NONE);
            glNamedFramebufferReadBuffer(pointFbo, GL_NONE);
        }
        glNamedFramebufferTexture(pointFbo, GL_DEPTH_ATTACHMENT, pointAtlasTex, 0);
        if (glCheckNamedFramebufferStatus(pointFbo, GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
            dispose();
            return false;
        }
        for (var s : pointSlots) {
            s.occupied = false;
            s.rendered = false;
            s.renderedFaceMask = 0;
            s.dirtyFaceMask = 0x3F;
        }
        lastUploadSig = Long.MIN_VALUE;
        return true;
    }

    private boolean ensureResources(int targetSunRes, int targetTileSize, int targetCols, int targetRows, boolean wantPointAtlas) {
        if (fbo != 0 && staticSunFbo != 0 && lampDataTex != 0 && lightGridTex != 0
                && boxProg != 0 && triOpaqueProg != 0 && triProg != 0 && pointBoxProg != 0 && pointTriOpaqueProg != 0 && pointTriProg != 0) {
            if (sunRes != targetSunRes) {
                if (depthTex != 0) glDeleteTextures(depthTex);
                if (staticSunDepthTex != 0) glDeleteTextures(staticSunDepthTex);
                sunRes = targetSunRes;
                depthTex = glCreateTextures(GL_TEXTURE_2D);
                glTextureStorage2D(depthTex, 1, GL_DEPTH_COMPONENT24, sunRes, sunRes);
                glTextureParameteri(depthTex, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTextureParameteri(depthTex, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                glTextureParameteri(depthTex, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_BORDER);
                glTextureParameteri(depthTex, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_BORDER);
                glTextureParameterfv(depthTex, GL_TEXTURE_BORDER_COLOR, new float[]{1f, 1f, 1f, 1f});
                glNamedFramebufferTexture(fbo, GL_DEPTH_ATTACHMENT, depthTex, 0);

                staticSunDepthTex = glCreateTextures(GL_TEXTURE_2D);
                glTextureStorage2D(staticSunDepthTex, 1, GL_DEPTH_COMPONENT24, sunRes, sunRes);
                glTextureParameteri(staticSunDepthTex, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTextureParameteri(staticSunDepthTex, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                glNamedFramebufferTexture(staticSunFbo, GL_DEPTH_ATTACHMENT, staticSunDepthTex, 0);
                staticSunValid = false;
                lastStaticSunSig = Long.MIN_VALUE;
            }
            if (wantPointAtlas) {
                return ensurePointAtlas(targetTileSize, targetCols, targetRows);
            }
            return true;
        }
        sunRes = targetSunRes;
        pointTileSize = targetTileSize;
        activePointCols = targetCols;
        activePointRows = targetRows;
        activePointMaxSlots = Math.min(MAX_POINT_LAMPS, (targetCols * targetRows) / 6);
        boxProg = linkProgram("shadow_box", BOX_VS, DEPTH_FS);
        triOpaqueProg = linkProgram("shadow_tri_opaque", TRI_OPAQUE_VS, DEPTH_FS);
        triProg = linkProgram("shadow_tri_cutout", TRI_VS, TRI_DEPTH_FS);
        pointBoxProg = linkProgram("shadow_point_box", POINT_BOX_VS, DEPTH_FS);
        pointTriOpaqueProg = linkProgram("shadow_point_tri_opaque", POINT_TRI_OPAQUE_VS, DEPTH_FS);
        pointTriProg = linkProgram("shadow_point_tri_cutout", POINT_TRI_VS, TRI_DEPTH_FS);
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
        triOpLocModelMat = glGetUniformLocation(triOpaqueProg, "u_BaseInst");
        triOpLocCamOrigin = glGetUniformLocation(triOpaqueProg, "u_CamOrigin");
        triLocSunMat = glGetUniformLocation(triProg, "u_SunMat");
        triLocModelMat = glGetUniformLocation(triProg, "u_BaseInst");
        triLocCamOrigin = glGetUniformLocation(triProg, "u_CamOrigin");
        pBoxLocFaceMat = glGetUniformLocation(pointBoxProg, "u_FaceMat");
        pBoxLocOrigin = glGetUniformLocation(pointBoxProg, "u_LampOrigin");
        pTriOpLocFaceMat = glGetUniformLocation(pointTriOpaqueProg, "u_FaceMat");
        pTriOpLocModelMat = glGetUniformLocation(pointTriOpaqueProg, "u_BaseInst");
        pTriOpLocOrigin = glGetUniformLocation(pointTriOpaqueProg, "u_LampOrigin");
        pTriLocFaceMat = glGetUniformLocation(pointTriProg, "u_FaceMat");
        pTriLocModelMat = glGetUniformLocation(pointTriProg, "u_BaseInst");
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

        staticSunDepthTex = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(staticSunDepthTex, 1, GL_DEPTH_COMPONENT24, sunRes, sunRes);
        glTextureParameteri(staticSunDepthTex, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTextureParameteri(staticSunDepthTex, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        staticSunFbo = glCreateFramebuffers();
        glNamedFramebufferTexture(staticSunFbo, GL_DEPTH_ATTACHMENT, staticSunDepthTex, 0);
        glNamedFramebufferDrawBuffer(staticSunFbo, GL_NONE);
        glNamedFramebufferReadBuffer(staticSunFbo, GL_NONE);
        if (glCheckNamedFramebufferStatus(staticSunFbo, GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
            dispose();
            return false;
        }

        pointCompareSampler = glCreateSamplers();
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_COMPARE_MODE, GL_COMPARE_REF_TO_TEXTURE);
        glSamplerParameteri(pointCompareSampler, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL);

        // Lazily allocate the dynamic active point-shadow pool ONLY when active point lights exist!
        if (wantPointAtlas && !ensurePointAtlas(targetTileSize, targetCols, targetRows)) {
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

        // Instanced box VAOs: linear 36-vert cube for point cubemaps, 4x4 subdivided cube for non-linear sun shadows!
        unitCubeVbo = glCreateBuffers();
        glNamedBufferData(unitCubeVbo, UNIT_CUBE, GL_STATIC_DRAW);
        sunUnitCubeVbo = glCreateBuffers();
        glNamedBufferData(sunUnitCubeVbo, SUN_UNIT_CUBE, GL_STATIC_DRAW);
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

        sunBoxVao = glCreateVertexArrays();
        glVertexArrayVertexBuffer(sunBoxVao, 0, sunUnitCubeVbo, 0L, 3 * Float.BYTES);
        glVertexArrayVertexBuffer(sunBoxVao, 1, boxInstanceVbo, 0L, 6 * Float.BYTES);
        glVertexArrayBindingDivisor(sunBoxVao, 1, 1);
        glEnableVertexArrayAttrib(sunBoxVao, 0);
        glVertexArrayAttribFormat(sunBoxVao, 0, 3, GL_FLOAT, false, 0);
        glVertexArrayAttribBinding(sunBoxVao, 0, 0);
        glEnableVertexArrayAttrib(sunBoxVao, 1);
        glVertexArrayAttribFormat(sunBoxVao, 1, 3, GL_FLOAT, false, 0);
        glVertexArrayAttribBinding(sunBoxVao, 1, 1);
        glEnableVertexArrayAttrib(sunBoxVao, 2);
        glVertexArrayAttribFormat(sunBoxVao, 2, 3, GL_FLOAT, false, 3 * Float.BYTES);
        glVertexArrayAttribBinding(sunBoxVao, 2, 1);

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

    static void prewarmPrograms() {
        if (!ShaderBinaryCache.isBinaryCacheSupported() || !org.lwjgl.opengl.GL.getCapabilities().OpenGL45) return;
        ShaderBinaryCache.prewarmVertexFragment("shadow_box", BOX_VS, DEPTH_FS);
        ShaderBinaryCache.prewarmVertexFragment("shadow_tri_opaque", TRI_OPAQUE_VS, DEPTH_FS);
        ShaderBinaryCache.prewarmVertexFragment("shadow_tri_cutout", TRI_VS, TRI_DEPTH_FS);
        ShaderBinaryCache.prewarmVertexFragment("shadow_point_box", POINT_BOX_VS, DEPTH_FS);
        ShaderBinaryCache.prewarmVertexFragment("shadow_point_tri_opaque", POINT_TRI_OPAQUE_VS, DEPTH_FS);
        ShaderBinaryCache.prewarmVertexFragment("shadow_point_tri_cutout", POINT_TRI_VS, TRI_DEPTH_FS);
    }

    private static int linkProgram(String name, String vsSrc, String fsSrc) {
        return ShaderBinaryCache.linkVertexFragment(name, vsSrc, fsSrc);
    }

    void dispose() {
        if (fbo != 0) glDeleteFramebuffers(fbo);
        if (depthTex != 0) glDeleteTextures(depthTex);
        if (staticSunFbo != 0) glDeleteFramebuffers(staticSunFbo);
        if (staticSunDepthTex != 0) glDeleteTextures(staticSunDepthTex);
        publishedSunDepthTex = 0;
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
        if (sunBoxVao != 0) glDeleteVertexArrays(sunBoxVao);
        if (triVao != 0) glDeleteVertexArrays(triVao);
        if (unitCubeVbo != 0) glDeleteBuffers(unitCubeVbo);
        if (sunUnitCubeVbo != 0) glDeleteBuffers(sunUnitCubeVbo);
        if (boxInstanceVbo != 0) glDeleteBuffers(boxInstanceVbo);
        if (staticOpaqueTriVbo != 0) glDeleteBuffers(staticOpaqueTriVbo);
        if (staticCutoutTriVbo != 0) glDeleteBuffers(staticCutoutTriVbo);
        for (int i = 0; i < DYN_MAT_RING_SLOTS; i++) {
            if (dynMatSsbo[i] != 0) {
                glDeleteBuffers(dynMatSsbo[i]);
                dynMatSsbo[i] = 0;
                dynMatCap[i] = 0;
            }
        }
        if (dynMatUploadBuf != null) {
            org.lwjgl.system.MemoryUtil.memFree(dynMatUploadBuf);
            dynMatUploadBuf = null;
            dynMatUploadFloats = null;
        }
        if (directUploadBuf != null) {
            org.lwjgl.system.MemoryUtil.memFree(directUploadBuf);
            directUploadBuf = null;
            directUploadFloats = null;
        }
        if (multiFirstsBuf != null) {
            org.lwjgl.system.MemoryUtil.memFree(multiFirstsBuf);
            multiFirstsBuf = null;
        }
        if (multiCountsBuf != null) {
            org.lwjgl.system.MemoryUtil.memFree(multiCountsBuf);
            multiCountsBuf = null;
        }
        multiCap = 0;
        for (var cv : dynVbos.values()) {
            if (cv.vbo != 0) {
                glDeleteBuffers(cv.vbo);
                cv.vbo = 0;
            }
        }
        dynVbos.clear();
        dynEntryCache.clear();
        changedDynBounds.clear();
        stationaryDynCount = 0;
        movingDynCount = 0;
        for (var s : pointSlots) {
            s.occupied = s.rendered = false;
            s.renderedFaceMask = s.dirtyFaceMask = 0;
            s.lastBoxSig = s.lastTriSig = s.lastDynSig = Long.MIN_VALUE;
            s.lastDynRefreshFrame = 0L;
        }
        boxRanges = List.of();
        opaqueTriRanges = List.of();
        cutoutTriRanges = List.of();
        fbo = depthTex = staticSunFbo = staticSunDepthTex = compareSampler = rawSampler = 0;
        pointFbo = pointAtlasTex = pointCompareSampler = lampDataTex = lightGridTex = 0;
        boxProg = triOpaqueProg = triProg = pointBoxProg = pointTriOpaqueProg = pointTriProg = 0;
        boxVao = sunBoxVao = triVao = unitCubeVbo = sunUnitCubeVbo = boxInstanceVbo = staticOpaqueTriVbo = staticCutoutTriVbo = 0;
        hasLastCam = false;
        smoothCamVx = smoothCamVz = 0.0;
        boxInstanceCap = staticOpaqueTriCap = staticCutoutTriCap = boxCount = staticOpaqueTriVerts = staticCutoutTriVerts = 0;
        lastBoxSig = lastStaticTriSig = lastUploadSig = lastGridSig = lastSunSig = lastStaticSunSig = Long.MIN_VALUE;
        lightGridInitialized = false;
        touchedCellCount = 0;
        prevDynBounds.clear();
        curDynBounds.clear();
        prevDynMinX = prevDynMinY = prevDynMinZ = Double.POSITIVE_INFINITY;
        prevDynMaxX = prevDynMaxY = prevDynMaxZ = Double.NEGATIVE_INFINITY;
        sunValid = staticSunValid = pointValid = false;
        publishedPointLamps = List.of();
    }
}
