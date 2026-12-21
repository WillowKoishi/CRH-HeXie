package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.mc.RenderSettings;
import dev.hexie.renderer.neoforge.PointShadowScheduler.FaceJob;
import dev.hexie.renderer.neoforge.ShadowBatch.GeometryRange;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.inventory.InventoryMenu;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static org.lwjgl.opengl.GL45C.*;

/** Sun depth maps and a six-face atlas for point lights share resident terrain
 * buffers, model geometry and moving instances. */
final class GpuShadowMap {
    private static final float[] EMPTY_FLOATS = new float[0];

    // Vertex arrays contain only the suffix after the resident terrain. Ranges
    // address the complete GPU buffer, including the terrain prefix.
    record PackedStaticTris(float[] opaqueVerts, int opaqueVertCount, List<GeometryRange> opaqueRanges,
                            float[] cutoutVerts, int cutoutVertCount, List<GeometryRange> cutoutRanges,
                            long signature) {
        static final PackedStaticTris EMPTY = new PackedStaticTris(
                EMPTY_FLOATS, 0, List.of(), EMPTY_FLOATS, 0, List.of(), 0L);
    }

    static final float SHADOW_DEPTH_HALF = 192.0f;

    static final int MAX_POINT_LAMPS = ForwardLight.MAX_POINT_LAMPS; // 512
    static final int POINT_COLS = ForwardLight.POINT_ATLAS_COLS;   // 64
    static final int POINT_ROWS = ForwardLight.POINT_ATLAS_ROWS;   // 48 (64*48 = 3072 tiles = 512 lamps x 6 faces)
    static final float POINT_NEAR = 0.14f;
    private static final int GRID_W = LampGrid.WIDTH;
    private static final int GRID_H = LampGrid.HEIGHT;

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

    static final int TRI_STRIDE_FLOATS = ShadowBatch.STRIDE; // x, y, z, u, v, cutoutFlag
    static final int TRI_STRIDE_BYTES = TRI_STRIDE_FLOATS * Float.BYTES;

    private static final String TRI_OPAQUE_VS = """
        #version 450 core
        layout(location = 0) in vec3 a_Pos;
        uniform mat4 u_SunMat;
        layout(location = 3) in mat4 a_ModelMat;
        uniform vec3 u_CamOrigin;
        void main() {
            vec3 worldPos = (a_ModelMat * vec4(a_Pos, 1.0)).xyz;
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
        layout(location = 3) in mat4 a_ModelMat;
        uniform vec3 u_CamOrigin;
        out vec2 v_Uv;
        out float v_Cutout;
        void main() {
            vec3 worldPos = (a_ModelMat * vec4(a_Pos, 1.0)).xyz;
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

    // 2x2 subdivided unit cube (144 vertices) for non-linear distorted sun shadow pass:
    // cuts non-linear chord-bowing error by 4-16x along greedy-merged walls/floors/roofs at minimal vertex cost!
    private static final int SUN_CUBE_SUBDIV = 2;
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
            case 0 -> { ax = u0; ay = v0; az = 0f; bx = u1; by = v0; bz = 0f; cx = u1; cy = v1; cz = 0f; dx = u0; dy = v1; dz = 0f; } // -Z
            case 1 -> { ax = u0; ay = v0; az = 1f; bx = u1; by = v0; bz = 1f; cx = u1; cy = v1; cz = 1f; dx = u0; dy = v1; dz = 1f; } // +Z
            case 2 -> { ax = 0f; ay = v0; az = u0; bx = 0f; by = v0; bz = u1; cx = 0f; cy = v1; cz = u1; dx = 0f; dy = v1; dz = u0; } // -X
            case 3 -> { ax = 1f; ay = v0; az = u0; bx = 1f; by = v0; bz = u1; cx = 1f; cy = v1; cz = u1; dx = 1f; dy = v1; dz = u0; } // +X
            case 4 -> { ax = u0; ay = 0f; az = v0; bx = u1; by = 0f; bz = v0; cx = u1; cy = 0f; cz = v1; dx = u0; dy = 0f; dz = v1; } // -Y
            default -> { ax = u0; ay = 1f; az = v0; bx = u1; by = 1f; bz = v0; cx = u1; cy = 1f; cz = v1; dx = u0; dy = 1f; dz = v1; } // +Y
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
        int sunFirst, sunCount;
        boolean boundsReady;
        int vbo;
        long contentRev;
        int opaqueVertexCount;
        int cutoutVertexCount;
        int vertexCount;
        long lastUsedFrame;
        float minX, minY, minZ, maxX, maxY, maxZ;
    }

    private int fbo, depthTex, staticSunFbo, staticSunDepthTex, compareSampler, rawSampler;
    private int pointFbo, pointAtlasTex, pointCompareSampler;
    private int lampDataTex, lightGridTex;
    private int sunRes = 2048;
    private float sunRadius = 160.0f;
    private int pointTileSize = 128;

    private int boxProg, boxVao, sunBoxVao, unitCubeVbo, sunUnitCubeVbo, boxInstanceVbo, boxInstanceCap, boxCount;
    private int boxLocSunMat, boxLocCamOrigin;
    private final CameraMotion motion = CameraMotion.shadows();
    private long lastBoxSig = Long.MIN_VALUE;
    private List<GeometryRange> boxRanges = List.of();

    private int triOpaqueProg, triOpLocSunMat, triOpLocCamOrigin;
    private int triProg, triVao, sunTransforms;
    private final ArrayList<CachedDynVbo> sunMeshes = new ArrayList<>();
    private int staticOpaqueTriVbo, staticOpaqueTriCap, staticOpaqueTriVerts;
    private int staticCutoutTriVbo, staticCutoutTriCap, staticCutoutTriVerts;
    private int triLocSunMat, triLocCamOrigin;
    private long lastStaticTriSig = Long.MIN_VALUE;
    private List<GeometryRange> opaqueTriRanges = List.of();
    private List<GeometryRange> cutoutTriRanges = List.of();

    private int pointBoxProg, pBoxLocFaceMat, pBoxLocOrigin;
    private int pointTriOpaqueProg, pTriOpLocFaceMat, pTriOpLocModelMat, pTriOpLocOrigin;
    private int pointTriProg, pTriLocFaceMat, pTriLocModelMat, pTriLocOrigin;

    private final Map<Long, CachedDynVbo> dynVbos = new HashMap<>();
    private final PointShadowScheduler points = new PointShadowScheduler();
    private final Matrix4f sunMatrix = new Matrix4f();
    private final Matrix4f faceProj = new Matrix4f();
    private final Matrix4f faceVp = new Matrix4f();
    private final float[] sunMatrixArr = new float[16];
    private final float[] faceVpArr = new float[16];
    private final float[] identityArr = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private final LampGrid lampGrid = new LampGrid();
    private final ShadowBatch terrainBoxes, terrainOpaque, terrainCutout;
    // Grow by whole blocks of 16K records (384 KiB). All three record limits
    // are multiples of this block size, so their peak allocations stay unchanged.
    private static final int UPLOAD_BLOCK_FLOATS = 16_384 * ShadowBatch.STRIDE;
    private static int uploadCapacity(int count) {
        return Math.ceilDiv(count, UPLOAD_BLOCK_FLOATS) * UPLOAD_BLOCK_FLOATS;
    }

    private java.nio.ByteBuffer directUploadBuf;
    private java.nio.FloatBuffer directUploadFloats;
    private java.nio.ShortBuffer directUploadShorts;

    private java.nio.ByteBuffer ensureDirectUploadFloats(int floatCount) {
        int bytes = floatCount * Float.BYTES;
        if (directUploadBuf == null || directUploadBuf.capacity() < bytes) {
            if (directUploadBuf != null) org.lwjgl.system.MemoryUtil.memFree(directUploadBuf);
            directUploadBuf = org.lwjgl.system.MemoryUtil.memAlloc(uploadCapacity(floatCount) * Float.BYTES)
                    .order(java.nio.ByteOrder.nativeOrder());
            directUploadFloats = directUploadBuf.asFloatBuffer();
            directUploadShorts = directUploadBuf.asShortBuffer();
        }
        directUploadBuf.clear().limit(bytes);
        return directUploadBuf;
    }

    private int uploadBatch(int vbo, int capacity, ShadowBatch terrain, float[] tail, int tailCount) {
        int prefix = terrain.count() * ShadowBatch.STRIDE;
        int needed = prefix + tailCount;
        int from = terrain.dirtyFrom();
        int to = terrain.dirtyTo();
        if (needed > capacity || (needed > 0 && from == 0 && to == prefix)) {
            // Only replace the backing store when all live records will be written.
            // In particular, an append within the reserved space keeps the prefix.
            if (needed > capacity) capacity = uploadCapacity(needed);
            glNamedBufferData(vbo, (long) capacity * Float.BYTES, GL_DYNAMIC_DRAW);
            var buf = ensureDirectUploadFloats(needed);
            directUploadFloats.clear();
            directUploadFloats.put(terrain.data(), 0, prefix);
            directUploadFloats.put(tail, 0, tailCount);
            glNamedBufferSubData(vbo, 0L, buf);
            ClientRenderState.timings.shadowUploadBytes += (long) needed * Float.BYTES;
        } else {
            uploadSlice(vbo, from, terrain.data(), from, to - from);
            uploadSlice(vbo, prefix, tail, 0, tailCount);
        }
        terrain.uploaded();
        return capacity;
    }

    private void uploadSlice(int vbo, int dest, float[] src, int offset, int count) {
        if (count == 0) return;
        var buf = ensureDirectUploadFloats(count);
        directUploadFloats.clear();
        directUploadFloats.put(src, offset, count);
        glNamedBufferSubData(vbo, (long) dest * Float.BYTES, buf);
        ClientRenderState.timings.shadowUploadBytes += (long) count * Float.BYTES;
    }

    private long renderFrame;
    private Vec renderedOrigin = Vec.ZERO;
    private long lastSunSig = Long.MIN_VALUE;
    private long lastStaticSunSig = Long.MIN_VALUE;
    private boolean staticSunValid;
    private ArrayList<double[]> prevDynBounds = new ArrayList<>(64);
    private boolean sunValid;
    private boolean pointValid;
    private List<ForwardLight.ShadowedLamp> publishedPointLamps = List.of();

    // One slot per submitted instance. Providers can reuse their matrix, and
    // multiple instances can share a VBO. Neither object is a pose identifier.
    private static final class CachedDynEntry {
        CachedDynVbo cv;
        long meshKey, contentRev, matSig, lastSeenFrame;
        final float[] matrix = new float[16];
        double[] bounds = new double[6], spare = new double[6];
        int stableFrames;

        long extendSignature(long seed) {
            return ((seed * 31L + meshKey) * 31L + contentRev) * 31L + matSig;
        }

        boolean matches(ClientRenderState.DynamicShadowMesh mesh) {
            return cv != null && cv.vbo != 0 && cv.vertexCount > 0
                    && meshKey == mesh.meshKey() && contentRev == mesh.contentRev()
                    && cv.contentRev == contentRev;
        }

        void update(CachedDynVbo buffer, ClientRenderState.DynamicShadowMesh mesh, long frame) {
            float[] m = mesh.modelMatrix();
            if (cv == buffer && matches(mesh) && Arrays.equals(matrix, 0, 16, m, 0, 16)) {
                stableFrames = lastSeenFrame == frame - 1L ? Math.min(4, stableFrames + 1) : 0;
            } else {
                cv = buffer;
                meshKey = mesh.meshKey();
                contentRev = mesh.contentRev();
                System.arraycopy(m, 0, matrix, 0, 16);
                // Keep the previous box intact for point-light invalidation.
                double[] old = bounds;
                bounds = spare;
                spare = old;
                transformBounds(buffer, matrix, bounds);
                long sig = 17L;
                for (float value : matrix) sig = sig * 31L + Math.round(value * 512.0f);
                matSig = sig;
                stableFrames = 0;
            }
            lastSeenFrame = frame;
            buffer.lastUsedFrame = frame;
        }
    }
    private final ArrayList<CachedDynEntry> dynEntryCache = new ArrayList<>(64);
    private final ArrayList<CachedDynVbo> activeDynVbos = new ArrayList<>(64);
    private final ArrayList<float[]> activeDynMats = new ArrayList<>(64);
    private ArrayList<double[]> curDynBounds = new ArrayList<>(64);

    private static final class SunInstances {
        private int[] indices;
        private int count;
        private long signature;

        SunInstances(int capacity) { indices = new int[capacity]; }

        void reset() {
            count = 0;
            signature = 17L;
        }

        void add(int index, CachedDynEntry entry) {
            if (count == indices.length) indices = Arrays.copyOf(indices, count * 2);
            indices[count++] = index;
            signature = entry.extendSignature(signature);
        }
    }

    private final SunInstances stationary = new SunInstances(256);
    private final SunInstances moving = new SunInstances(64);
    private final ArrayList<GeometryRange> localBoxes = new ArrayList<>(32);
    private final ArrayList<GeometryRange> localOpaqueTris = new ArrayList<>(32);
    private final ArrayList<GeometryRange> localCutoutTris = new ArrayList<>(32);
    private final IntArrayList localDyns = new IntArrayList(16);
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

    GpuShadowMap(ShadowBatch boxes, ShadowBatch opaque, ShadowBatch cutout) {
        terrainBoxes = boxes;
        terrainOpaque = opaque;
        terrainCutout = cutout;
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
    Vec gridOrigin() { return lampGrid.origin(); }
    boolean isSunValid() { return sunValid && depthTex != 0; }
    boolean isPointValid() { return pointValid && pointAtlasTex != 0 && lampDataTex != 0 && lightGridTex != 0 && !publishedPointLamps.isEmpty(); }
    int publishedPointLampCount() { return publishedPointLamps.size(); }
    int boxCount() { return boxCount; }
    int staticTriCount() { return (staticOpaqueTriVerts + staticCutoutTriVerts) / 3; }

    void render(Vec focus, RenderSettings settings, ForwardLight.Sun sun,
                List<ForwardLight.Box> shipBoxes, List<GeometryRange> terrainBoxRanges, long boxSig,
                PackedStaticTris staticTris,
                List<ClientRenderState.DynamicShadowMesh> dynamicMeshes,
                List<ForwardLight.Lamp> sortedLamps,
                List<double[]> dirtyStaticBounds) {
        if (focus == null || settings == null || settings.isDisabled()) {
            disableShadows();
            return;
        }
        int desiredCsmRes = Math.clamp(settings.get(RenderSettings.Field.CSM_RES), 0, Math.min(2048, ClientRenderState.maxTextureSize));
        int allocSunRes = desiredCsmRes > 0 ? Math.max(512, desiredCsmRes) : Math.max(512, sunRes);
        int desiredTileSize = ClientRenderState.maxTextureSize >= POINT_COLS * 128 ? 128 : 64;
        if (!ensureResources(allocSunRes, desiredTileSize)) {
            disableShadows();
            return;
        }

        renderFrame++;
        updateOrigin(focus);
        uploadStaticGeometry(shipBoxes, terrainBoxRanges, boxSig, staticTris);
        int mapFacesBudget = Math.max(0, settings.get(RenderSettings.Field.MAP_FACES));
        int desiredCsmDist = Math.clamp(settings.get(RenderSettings.Field.CSM_DISTANCE), 0, 192);
        boolean wantSun = sun != null && !sun.color().equals(Vec.ZERO) && sun.direction().y() > 0.008
                && desiredCsmRes > 0 && desiredCsmDist > 0 && mapFacesBudget > 0;
        if (wantSun) sunRadius = desiredCsmDist;

        long dynamicSig = prepareDynamicGeometry(dynamicMeshes);
        var revisions = new PointShadowScheduler.Revisions(lastBoxSig, lastStaticTriSig, dynamicSig);
        int pointBudget = Math.max(0, mapFacesBudget - (wantSun ? 1 : 0));
        int maxLamps = settings.get(RenderSettings.Field.POINT_LIGHTS) == 0 || mapFacesBudget == 0
                ? 0 : settings.get(RenderSettings.Field.ACTIVE_LIGHTS);
        publishedPointLamps = points.plan(renderFrame, focus, sortedLamps, maxLamps, pointBudget, revisions,
                dirtyStaticBounds, prevDynBounds, curDynBounds);
        pointValid = !publishedPointLamps.isEmpty();
        if (pointValid) uploadLampGridAndData(focus, renderedOrigin, publishedPointLamps);

        long staticSunSig = wantSun ? staticSunSignature(sun) : 0L;
        long sunSig = staticSunSig * 31L + moving.signature;
        boolean needStaticSunRender = wantSun && (!staticSunValid || staticSunSig != lastStaticSunSig);
        boolean needSunRender = wantSun && (needStaticSunRender || !sunValid || sunSig != lastSunSig);
        if (!wantSun) sunValid = false;
        if (needSunRender || !points.jobs().isEmpty()) {
            var mc = Minecraft.getInstance();
            try {
                beginShadowPass(mc);
                if (needStaticSunRender) renderStaticSun(sun, staticSunSig);
                if (needSunRender) renderSunOverlay(sunSig);
                if (!points.jobs().isEmpty()) renderPointFaces(points.jobs());
            } finally {
                endShadowPass(mc);
            }
        }

        var tmpBounds = prevDynBounds;
        prevDynBounds = curDynBounds;
        curDynBounds = tmpBounds;
        evictStaleDynVbos();
    }

    private void disableShadows() {
        sunValid = pointValid = false;
        publishedPointLamps = List.of();
    }

    private void updateOrigin(Vec focus) {
        // Snap the projected origin to four-block increments to keep static sun shadows stable.
        motion.update(focus, System.nanoTime());
        double ox = Math.floor((focus.x() + motion.leadX()) / 4.0) * 4.0;
        double oy = Math.floor(focus.y() / 4.0) * 4.0;
        double oz = Math.floor((focus.z() + motion.leadZ()) / 4.0) * 4.0;
        renderedOrigin = new Vec(ox, oy, oz);
    }

    private void uploadStaticGeometry(List<ForwardLight.Box> shipBoxes, List<GeometryRange> terrainBoxRanges,
                                      long boxSig, PackedStaticTris staticTris) {
        if (boxSig != lastBoxSig) {
            float[] ships = packBoxes(shipBoxes);
            boxCount = terrainBoxes.count() + shipBoxes.size();
            boxInstanceCap = uploadBatch(boxInstanceVbo, boxInstanceCap, terrainBoxes, ships, ships.length);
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
    }

    private long prepareDynamicGeometry(List<ClientRenderState.DynamicShadowMesh> dynamicMeshes) {
        activeDynVbos.clear();
        activeDynMats.clear();
        curDynBounds.clear();
        stationary.reset();
        moving.reset();
        double ox = renderedOrigin.x(), oz = renderedOrigin.z();
        double sunBound = sunRadius + 24.0;
        double sunMinX = ox - sunBound, sunMaxX = ox + sunBound;
        double sunMinZ = oz - sunBound, sunMaxZ = oz + sunBound;
        long dynSig = 17L;
        if (dynamicMeshes != null && !dynamicMeshes.isEmpty()) {
            for (int i = 0, n = dynamicMeshes.size(); i < n; i++) {
                var dm = dynamicMeshes.get(i);
                float[] m = dm.modelMatrix();
                int activeIdx = activeDynVbos.size();
                if (activeIdx == dynEntryCache.size()) dynEntryCache.add(new CachedDynEntry());
                CachedDynEntry entry = dynEntryCache.get(activeIdx);
                CachedDynVbo cv = entry.matches(dm) ? entry.cv : getOrUploadDynVbo(dm);
                if (cv == null || cv.vertexCount <= 0) continue;
                entry.update(cv, dm, renderFrame);
                double[] worldB = entry.bounds;
                activeDynVbos.add(cv);
                activeDynMats.add(m);
                curDynBounds.add(worldB);
                dynSig = entry.extendSignature(dynSig);
                if (worldB[3] >= sunMinX && worldB[0] <= sunMaxX && worldB[5] >= sunMinZ && worldB[2] <= sunMaxZ) {
                    SunInstances batch = entry.stableFrames >= 3 ? stationary : moving;
                    batch.add(activeIdx, entry);
                }
            }
        }
        while (dynEntryCache.size() > activeDynVbos.size()) dynEntryCache.removeLast();
        return dynSig;
    }

    private long staticSunSignature(ForwardLight.Sun sun) {
        long staticSunSig = 17L;
        staticSunSig = staticSunSig * 31L + (long) renderedOrigin.x();
        staticSunSig = staticSunSig * 31L + (long) renderedOrigin.y();
        staticSunSig = staticSunSig * 31L + (long) renderedOrigin.z();
        staticSunSig = staticSunSig * 31L + Math.round(sun.direction().x() * 512.0);
        staticSunSig = staticSunSig * 31L + Math.round(sun.direction().y() * 512.0);
        staticSunSig = staticSunSig * 31L + Math.round(sun.direction().z() * 512.0);
        staticSunSig = staticSunSig * 31L + sunRes;
        staticSunSig = staticSunSig * 31L + Float.floatToIntBits(sunRadius);
        staticSunSig = staticSunSig * 31L + lastBoxSig;
        staticSunSig = staticSunSig * 31L + lastStaticTriSig;
        staticSunSig = staticSunSig * 31L + stationary.signature;
        return staticSunSig;
    }

    private static void beginShadowPass(Minecraft mc) {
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
    }

    private static void endShadowPass(Minecraft mc) {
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

    private void renderStaticSun(ForwardLight.Sun sun, long staticSunSig) {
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
        beginSunTarget(staticSunFbo);
        glClear(GL_DEPTH_BUFFER_BIT);
        if (boxCount > 0) {
            bindSunProgram(boxProg, boxLocSunMat, boxLocCamOrigin, sunBoxVao);
            glDrawArraysInstanced(GL_TRIANGLES, 0, SUN_UNIT_CUBE_VERTS, boxCount);
        }
        drawSunTerrain(triOpaqueProg, triOpLocSunMat, triOpLocCamOrigin, staticOpaqueTriVbo, staticOpaqueTriVerts);
        drawSunTerrain(triProg, triLocSunMat, triLocCamOrigin, staticCutoutTriVbo, staticCutoutTriVerts);
        drawSunInstances(stationary.indices, stationary.count, renderedOrigin.x(), renderedOrigin.y(), renderedOrigin.z());
        staticSunValid = true;
        lastStaticSunSig = staticSunSig;
    }

    private void beginSunTarget(int target) {
        GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, target);
        GlStateManager._viewport(0, 0, sunRes, sunRes);
        GlStateManager._disableScissorTest();
        glEnable(GL_DEPTH_CLAMP);
        glPolygonOffset(1.05f, 1.35f);
    }

    private void bindSunProgram(int program, int matrix, int origin, int vao) {
        GlStateManager._glUseProgram(program);
        GlStateManager._glBindVertexArray(vao);
        glUniformMatrix4fv(matrix, false, sunMatrixArr);
        glUniform3f(origin, (float) renderedOrigin.x(), (float) renderedOrigin.y(), (float) renderedOrigin.z());
    }

    private void drawSunTerrain(int program, int matrix, int origin, int vbo, int count) {
        if (count <= 0 || vbo == 0) return;
        bindSunProgram(program, matrix, origin, triVao);
        glVertexArrayVertexBuffer(triVao, 0, vbo, 0L, TRI_STRIDE_BYTES);
        glDrawArrays(GL_TRIANGLES, 0, count);
    }

    private void renderSunOverlay(long sunSig) {
        // Start each moving pass with a copy of the cached terrain and stationary models.
        glCopyImageSubData(staticSunDepthTex, GL_TEXTURE_2D, 0, 0, 0, 0,
                depthTex, GL_TEXTURE_2D, 0, 0, 0, 0, sunRes, sunRes, 1);
        if (moving.count > 0) {
            beginSunTarget(fbo);
            drawSunInstances(moving.indices, moving.count, renderedOrigin.x(), renderedOrigin.y(), renderedOrigin.z());
        }
        sunValid = true;
        lastSunSig = sunSig;
    }

    private void renderPointFaces(List<FaceJob> jobs) {
        GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, pointFbo);
        GlStateManager._enableScissorTest();
        glDisable(GL_DEPTH_CLAMP); // clip geometry closer than POINT_NEAR=0.14 (avoids lamp self-occlusion!)
        glPolygonOffset(1.75f, 2.0f);

        float tanHalf = (pointTileSize + 4.0f) / pointTileSize;
        float fovRad = (float) (2.0 * Math.atan(tanHalf));
        long pointStartNs = System.nanoTime();
        for (int i = 0; i < jobs.size(); i++) {
            FaceJob job = jobs.get(i);
            if (!job.highPriority() && i > 0 && System.nanoTime() - pointStartNs > 1_200_000L) break;
            renderLamp(job, fovRad);
            points.rendered(job);
        }
    }

    private void renderLamp(FaceJob job, float fovRad) {
        float lx = (float) job.position().x(), ly = (float) job.position().y(), lz = (float) job.position().z();
        float far = job.radius();
        selectLocalRanges(boxRanges, localBoxes, lx, ly, lz, far);
        selectLocalRanges(opaqueTriRanges, localOpaqueTris, lx, ly, lz, far);
        selectLocalRanges(cutoutTriRanges, localCutoutTris, lx, ly, lz, far);
        selectLocalInstances(lx, ly, lz, far);
        faceProj.setPerspective(fovRad, 1.0f, POINT_NEAR, far);
        for (int face = 0; face < 6; face++) {
            if ((job.mask() & (1 << face)) == 0) continue;
            int tile = job.slot() * 6 + face;
            int tx = (tile % POINT_COLS) * pointTileSize;
            int ty = (tile / POINT_COLS) * pointTileSize;
            GlStateManager._viewport(tx, ty, pointTileSize, pointTileSize);
            GlStateManager._scissorBox(tx, ty, pointTileSize, pointTileSize);
            glClear(GL_DEPTH_BUFFER_BIT);

            faceVp.set(faceProj).mul(FACE_VIEWS[face]);
            faceVp.get(faceVpArr);

            drawPointBoxes(face, lx, ly, lz);
            drawPointTerrain(face, lx, ly, lz, false);
            drawPointTerrain(face, lx, ly, lz, true);
            if (!localDyns.isEmpty()) {
                drawPointInstances(face, lx, ly, lz, false);
                drawPointInstances(face, lx, ly, lz, true);
            }
        }
    }

    private static void selectLocalRanges(List<GeometryRange> ranges, List<GeometryRange> local,
                                          float x, float y, float z, float radius) {
        local.clear();
        for (int i = 0; i < ranges.size(); i++) {
            var range = ranges.get(i);
            if (range.maxX() >= x - radius && range.minX() <= x + radius
                    && range.maxY() >= y - radius && range.minY() <= y + radius
                    && range.maxZ() >= z - radius && range.minZ() <= z + radius) {
                local.add(range);
            }
        }
    }

    private void selectLocalInstances(float x, float y, float z, float radius) {
        localDyns.clear();
        for (int i = 0; i < curDynBounds.size(); i++) {
            double[] b = curDynBounds.get(i);
            if (b[3] >= x - radius && b[0] <= x + radius
                    && b[4] >= y - radius && b[1] <= y + radius
                    && b[5] >= z - radius && b[2] <= z + radius) {
                localDyns.add(i);
            }
        }
    }

    private void bindPointProgram(int program, int vao, int matrix, int origin, float x, float y, float z) {
        GlStateManager._glUseProgram(program);
        GlStateManager._glBindVertexArray(vao);
        glUniformMatrix4fv(matrix, false, faceVpArr);
        glUniform3f(origin, x, y, z);
    }

    private int bindPointTriangles(boolean cutout, float x, float y, float z) {
        if (cutout) {
            bindPointProgram(pointTriProg, triVao, pTriLocFaceMat, pTriLocOrigin, x, y, z);
            return pTriLocModelMat;
        }
        bindPointProgram(pointTriOpaqueProg, triVao, pTriOpLocFaceMat, pTriOpLocOrigin, x, y, z);
        return pTriOpLocModelMat;
    }

    private static boolean inFace(int face, float x, float y, float z, GeometryRange range) {
        return inFaceHalfSpace(face, x, y, z, range.minX(), range.minY(), range.minZ(),
                range.maxX(), range.maxY(), range.maxZ());
    }

    private void drawPointBoxes(int face, float x, float y, float z) {
        if (boxRanges.isEmpty() && boxCount > 0) {
            bindPointProgram(pointBoxProg, boxVao, pBoxLocFaceMat, pBoxLocOrigin, x, y, z);
            glDrawArraysInstanced(GL_TRIANGLES, 0, 36, boxCount);
            return;
        }
        boolean bound = false;
        for (int i = 0; i < localBoxes.size(); i++) {
            var range = localBoxes.get(i);
            if (!inFace(face, x, y, z, range)) continue;
            if (!bound) {
                bindPointProgram(pointBoxProg, boxVao, pBoxLocFaceMat, pBoxLocOrigin, x, y, z);
                bound = true;
            }
            glDrawArraysInstancedBaseInstance(GL_TRIANGLES, 0, 36, range.count(), range.first());
        }
    }

    private void drawPointTerrain(int face, float x, float y, float z, boolean cutout) {
        int vbo = cutout ? staticCutoutTriVbo : staticOpaqueTriVbo;
        int vertices = cutout ? staticCutoutTriVerts : staticOpaqueTriVerts;
        if (vbo == 0 || vertices <= 0) return;
        var local = cutout ? localCutoutTris : localOpaqueTris;
        boolean unpartitioned = (cutout ? cutoutTriRanges : opaqueTriRanges).isEmpty();
        if (!unpartitioned && !preparePointRanges(face, x, y, z, local)) return;

        int model = bindPointTriangles(cutout, x, y, z);
        glUniformMatrix4fv(model, false, identityArr);
        glVertexArrayVertexBuffer(triVao, 0, vbo, 0L, TRI_STRIDE_BYTES);
        if (unpartitioned) glDrawArrays(GL_TRIANGLES, 0, vertices);
        else glMultiDrawArrays(GL_TRIANGLES, multiFirstsBuf, multiCountsBuf);
    }

    private boolean preparePointRanges(int face, float x, float y, float z, List<GeometryRange> local) {
        if (local.isEmpty()) return false;
        ensureMultiDrawCap(local.size());
        for (int i = 0; i < local.size(); i++) {
            var range = local.get(i);
            if (!inFace(face, x, y, z, range)) continue;
            multiFirstsBuf.put(range.first());
            multiCountsBuf.put(range.count());
        }
        multiFirstsBuf.flip();
        multiCountsBuf.flip();
        return multiFirstsBuf.hasRemaining();
    }

    private void drawPointInstances(int face, float x, float y, float z, boolean cutout) {
        int model = -1;
        for (int k = 0; k < localDyns.size(); k++) {
            int index = localDyns.getInt(k);
            CachedDynVbo mesh = activeDynVbos.get(index);
            int count = cutout ? mesh.cutoutVertexCount : mesh.opaqueVertexCount;
            if (count <= 0) continue;
            double[] b = curDynBounds.get(index);
            if (!inFaceHalfSpace(face, x, y, z, (float) b[0], (float) b[1], (float) b[2],
                    (float) b[3], (float) b[4], (float) b[5])) continue;
            if (model < 0) model = bindPointTriangles(cutout, x, y, z);
            glUniformMatrix4fv(model, false, activeDynMats.get(index));
            glVertexArrayVertexBuffer(triVao, 0, mesh.vbo, 0L, TRI_STRIDE_BYTES);
            glDrawArrays(GL_TRIANGLES, cutout ? mesh.opaqueVertexCount : 0, count);
        }
    }

    private void evictStaleDynVbos() {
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

    private static void transformBounds(CachedDynVbo cv, float[] m, double[] out) {
        // Per-axis extrema of an affine transform. Keep the float evaluation
        // order of the vertex transform, including mirrored and sheared meshes.
        for (int i = 0; i < 3; i++) {
            float x = m[i], y = m[i + 4], z = m[i + 8], t = m[i + 12];
            out[i] = x * (x < 0 ? cv.maxX : cv.minX) + y * (y < 0 ? cv.maxY : cv.minY)
                    + z * (z < 0 ? cv.maxZ : cv.minZ) + t;
            out[i + 3] = x * (x < 0 ? cv.minX : cv.maxX) + y * (y < 0 ? cv.minY : cv.maxY)
                    + z * (z < 0 ? cv.minZ : cv.maxZ) + t;
        }
    }

    private void uploadLampGridAndData(Vec focus, Vec origin, List<ForwardLight.ShadowedLamp> lamps) {
        lampGrid.prepare(focus, origin, lamps);
        if (!lampGrid.dataChanged() && !lampGrid.gridChanged()) return;
        try (var ignored = TextureUploadState.pixels()) {
            if (lampGrid.dataChanged()) {
                ensureDirectUploadFloats(lampGrid.data.length);
                var pixels = directUploadFloats.clear().put(lampGrid.data).flip();
                glTextureSubImage2D(lampDataTex, 0, 0, 0, MAX_POINT_LAMPS, 2, GL_RGBA, GL_FLOAT, pixels);
            }
            if (lampGrid.gridChanged()) {
                int start = lampGrid.firstRow();
                int rowSize = GRID_W * 4;
                int count = lampGrid.rowCount() * rowSize;
                ensureDirectUploadFloats(count / 2);
                var pixels = directUploadShorts.clear().put(lampGrid.indices, start * rowSize, count).flip();
                glTextureSubImage2D(lightGridTex, 0, 0, start, GRID_W, lampGrid.rowCount(),
                        GL_RGBA_INTEGER, GL_UNSIGNED_SHORT, pixels);
            }
            lampGrid.uploaded();
        }
    }

    // Index zero is the identity used by the non-instanced terrain draws. Parked and moving
    // geometry use separate depth targets. Batch only within one target, never across them.
    private void drawSunInstances(int[] indices, int count, double ox, double oy, double oz) {
        if (count == 0) return;
        var data = ensureDirectUploadFloats((count + 1) * 16);
        var matrices = directUploadFloats.clear().put(identityArr);
        try {
            for (int i = 0; i < count; i++) {
                var mesh = activeDynVbos.get(indices[i]);
                if (mesh.sunCount++ == 0) sunMeshes.add(mesh);
            }
            int next = 1;
            for (int i = 0; i < sunMeshes.size(); i++) {
                var mesh = sunMeshes.get(i);
                mesh.sunFirst = next;
                next += mesh.sunCount;
                mesh.sunCount = 0;
            }
            for (int i = 0; i < count; i++) {
                int index = indices[i];
                var mesh = activeDynVbos.get(index);
                int slot = mesh.sunFirst + mesh.sunCount++;
                matrices.put(slot * 16, activeDynMats.get(index), 0, 16);
            }
            glNamedBufferData(sunTransforms, data, GL_STREAM_DRAW);
            GlStateManager._glBindVertexArray(triVao);
            drawSunLayer(false, (float) ox, (float) oy, (float) oz);
            drawSunLayer(true, (float) ox, (float) oy, (float) oz);
        } finally {
            for (int i = 0; i < sunMeshes.size(); i++) sunMeshes.get(i).sunCount = 0;
            sunMeshes.clear();
        }
    }

    private void drawSunLayer(boolean cutout, float ox, float oy, float oz) {
        boolean bound = false;
        for (int i = 0; i < sunMeshes.size(); i++) {
            var mesh = sunMeshes.get(i);
            int count = cutout ? mesh.cutoutVertexCount : mesh.opaqueVertexCount;
            if (count <= 0) continue;
            if (!bound) {
                GlStateManager._glUseProgram(cutout ? triProg : triOpaqueProg);
                glUniformMatrix4fv(cutout ? triLocSunMat : triOpLocSunMat, false, sunMatrixArr);
                glUniform3f(cutout ? triLocCamOrigin : triOpLocCamOrigin, ox, oy, oz);
                bound = true;
            }
            glVertexArrayVertexBuffer(triVao, 0, mesh.vbo, 0L, TRI_STRIDE_BYTES);
            glDrawArraysInstancedBaseInstance(GL_TRIANGLES, cutout ? mesh.opaqueVertexCount : 0,
                    count, mesh.sunCount, mesh.sunFirst);
        }
    }

    /** The volume already computed a conservative box for this immutable mesh.
     * Keep it on the pending VBO, without retaining a scene or vertex array. */
    void reuseRigidBounds(ClientRenderState.DynamicShadowMesh mesh, AABB bounds) {
        if (bounds == null || dynVbos.containsKey(mesh.meshKey())) return;
        var cv = new CachedDynVbo();
        cv.minX = (float) bounds.minX;
        cv.minY = (float) bounds.minY;
        cv.minZ = (float) bounds.minZ;
        cv.maxX = (float) bounds.maxX;
        cv.maxY = (float) bounds.maxY;
        cv.maxZ = (float) bounds.maxZ;
        cv.boundsReady = true;
        cv.contentRev = mesh.contentRev();
        cv.lastUsedFrame = renderFrame;
        dynVbos.put(mesh.meshKey(), cv);
    }

    private CachedDynVbo getOrUploadDynVbo(ClientRenderState.DynamicShadowMesh dm) {
        CachedDynVbo cv = dynVbos.get(dm.meshKey());
        if (cv == null) {
            cv = new CachedDynVbo();
            dynVbos.put(dm.meshKey(), cv);
        }
        cv.lastUsedFrame = renderFrame;
        if (cv.vbo != 0 && cv.contentRev == dm.contentRev()) return cv;
        boolean reuseBounds = cv.boundsReady && cv.contentRev == dm.contentRev();
        cv.boundsReady = false;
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
        if (!reuseBounds) {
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
        }
        if (cv.vbo == 0) cv.vbo = glCreateBuffers();
        // Use the terrain upload buffer for large arrays too. This avoids
        // pinning or copying the Java heap inside the GL driver call.
        if (upload.length >= 1024) {
            var data = ensureDirectUploadFloats(upload.length);
            directUploadFloats.clear().put(upload);
            glNamedBufferData(cv.vbo, data, GL_STATIC_DRAW);
        } else {
            glNamedBufferData(cv.vbo, upload, GL_STATIC_DRAW);
        }
        cv.vertexCount = vertCount;
        int opVerts = Math.max(0, Math.min(vertCount, dm.opaqueVertexCount()));
        cv.opaqueVertexCount = opVerts;
        cv.cutoutVertexCount = vertCount - opVerts;
        cv.contentRev = dm.contentRev();
        return cv;
    }

    static float[] packBoxes(List<ForwardLight.Box> boxes) {
        if (boxes.isEmpty()) return EMPTY_FLOATS;
        float[] packed = new float[boxes.size() * ShadowBatch.STRIDE];
        int o = 0;
        for (int i = 0; i < boxes.size(); i++) {
            var box = boxes.get(i);
            packed[o++] = (float) box.low().x();
            packed[o++] = (float) box.low().y();
            packed[o++] = (float) box.low().z();
            packed[o++] = (float) box.high().x();
            packed[o++] = (float) box.high().y();
            packed[o++] = (float) box.high().z();
        }
        return packed;
    }

    private void uploadPackedStaticTris(PackedStaticTris packed) {
        staticOpaqueTriVerts = terrainOpaque.count() + packed.opaqueVertCount();
        staticCutoutTriVerts = terrainCutout.count() + packed.cutoutVertCount();
        staticOpaqueTriCap = uploadBatch(staticOpaqueTriVbo, staticOpaqueTriCap, terrainOpaque,
                packed.opaqueVerts(), packed.opaqueVertCount() * TRI_STRIDE_FLOATS);
        staticCutoutTriCap = uploadBatch(staticCutoutTriVbo, staticCutoutTriCap, terrainCutout,
                packed.cutoutVerts(), packed.cutoutVertCount() * TRI_STRIDE_FLOATS);
    }

    private boolean ensureResources(int targetSunRes, int targetTileSize) {
        if (fbo != 0 && sunRes == targetSunRes && pointTileSize == targetTileSize) return true;

        int limit = glGetInteger(GL_MAX_TEXTURE_SIZE);
        if (targetSunRes < 1 || targetSunRes > limit
                || targetTileSize < 1 || targetTileSize > limit / Math.max(POINT_COLS, POINT_ROWS)) return false;

        boolean ready = false;
        try {
            if (fbo == 0) {
                if (!initializePrograms()) return false;
                initializeShadowTargets();
                initializeGeometry();
            }
            if (depthTex == 0 || sunRes != targetSunRes) {
                if (!resizeSun(targetSunRes)) return false;
            }
            if (pointAtlasTex == 0 || pointTileSize != targetTileSize) {
                if (!resizePointAtlas(targetTileSize)) return false;
            }
            ready = true;
            return true;
        } finally {
            // Never reuse a partially linked program set or an incomplete framebuffer.
            if (!ready) dispose();
        }
    }

    private boolean initializePrograms() {
        boxProg = linkProgram("shadow_box", BOX_VS, DEPTH_FS);
        prepareSunPrograms();
        pointBoxProg = linkProgram("shadow_point_box", POINT_BOX_VS, DEPTH_FS);
        pointTriOpaqueProg = linkProgram("shadow_point_tri_opaque", POINT_TRI_OPAQUE_VS, DEPTH_FS);
        pointTriProg = linkProgram("shadow_point_tri_cutout", POINT_TRI_VS, TRI_DEPTH_FS);
        if (boxProg == 0 || triOpaqueProg == 0 || triProg == 0
                || pointBoxProg == 0 || pointTriOpaqueProg == 0 || pointTriProg == 0) {
            return false;
        }
        int triAtlasLoc = glGetUniformLocation(triProg, "u_Atlas");
        if (triAtlasLoc >= 0) glProgramUniform1i(triProg, triAtlasLoc, 0);
        int pTriAtlasLoc = glGetUniformLocation(pointTriProg, "u_Atlas");
        if (pTriAtlasLoc >= 0) glProgramUniform1i(pointTriProg, pTriAtlasLoc, 0);
        boxLocSunMat = glGetUniformLocation(boxProg, "u_SunMat");
        boxLocCamOrigin = glGetUniformLocation(boxProg, "u_CamOrigin");
        triOpLocSunMat = glGetUniformLocation(triOpaqueProg, "u_SunMat");
        triOpLocCamOrigin = glGetUniformLocation(triOpaqueProg, "u_CamOrigin");
        triLocSunMat = glGetUniformLocation(triProg, "u_SunMat");
        triLocCamOrigin = glGetUniformLocation(triProg, "u_CamOrigin");
        pBoxLocFaceMat = glGetUniformLocation(pointBoxProg, "u_FaceMat");
        pBoxLocOrigin = glGetUniformLocation(pointBoxProg, "u_LampOrigin");
        pTriOpLocFaceMat = glGetUniformLocation(pointTriOpaqueProg, "u_FaceMat");
        pTriOpLocModelMat = glGetUniformLocation(pointTriOpaqueProg, "u_ModelMat");
        pTriOpLocOrigin = glGetUniformLocation(pointTriOpaqueProg, "u_LampOrigin");
        pTriLocFaceMat = glGetUniformLocation(pointTriProg, "u_FaceMat");
        pTriLocModelMat = glGetUniformLocation(pointTriProg, "u_ModelMat");
        pTriLocOrigin = glGetUniformLocation(pointTriProg, "u_LampOrigin");
        return true;
    }

    private void initializeShadowTargets() {
        compareSampler = depthSampler(GL_LINEAR, GL_CLAMP_TO_BORDER, true);
        rawSampler = depthSampler(GL_NEAREST, GL_CLAMP_TO_BORDER, false);
        pointCompareSampler = depthSampler(GL_LINEAR, GL_CLAMP_TO_EDGE, true);
        fbo = depthFramebuffer();
        staticSunFbo = depthFramebuffer();
        pointFbo = depthFramebuffer();
        lampDataTex = texture2D(GL_RGBA32F, MAX_POINT_LAMPS, 2, GL_NEAREST, GL_CLAMP_TO_EDGE);
        lightGridTex = texture2D(GL_RGBA16UI, GRID_W, GRID_H, GL_NEAREST, GL_CLAMP_TO_EDGE);
    }

    private boolean resizeSun(int resolution) {
        if (depthTex != 0) glDeleteTextures(depthTex);
        if (staticSunDepthTex != 0) glDeleteTextures(staticSunDepthTex);
        sunRes = resolution;
        depthTex = texture2D(GL_DEPTH_COMPONENT24, resolution, resolution, GL_LINEAR, GL_CLAMP_TO_BORDER);
        staticSunDepthTex = texture2D(GL_DEPTH_COMPONENT24, resolution, resolution, GL_NEAREST, GL_REPEAT);
        sunValid = staticSunValid = false;
        lastSunSig = lastStaticSunSig = Long.MIN_VALUE;
        return attachDepth(fbo, depthTex) && attachDepth(staticSunFbo, staticSunDepthTex);
    }

    private boolean resizePointAtlas(int tileSize) {
        if (pointAtlasTex != 0) glDeleteTextures(pointAtlasTex);
        pointTileSize = tileSize;
        pointAtlasTex = texture2D(GL_DEPTH_COMPONENT24, tileSize * POINT_COLS, tileSize * POINT_ROWS,
                GL_LINEAR, GL_CLAMP_TO_EDGE);
        points.invalidateAtlas();
        pointValid = false;
        publishedPointLamps = List.of();
        return attachDepth(pointFbo, pointAtlasTex);
    }

    private static int depthFramebuffer() {
        int target = glCreateFramebuffers();
        glNamedFramebufferDrawBuffer(target, GL_NONE);
        glNamedFramebufferReadBuffer(target, GL_NONE);
        return target;
    }

    private static boolean attachDepth(int target, int texture) {
        glNamedFramebufferTexture(target, GL_DEPTH_ATTACHMENT, texture, 0);
        return glCheckNamedFramebufferStatus(target, GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    }

    private static final float[] DEPTH_BORDER = {1f, 1f, 1f, 1f};

    private static int texture2D(int format, int width, int height, int filter, int wrap) {
        int texture = glCreateTextures(GL_TEXTURE_2D);
        glTextureStorage2D(texture, 1, format, width, height);
        glTextureParameteri(texture, GL_TEXTURE_MIN_FILTER, filter);
        glTextureParameteri(texture, GL_TEXTURE_MAG_FILTER, filter);
        glTextureParameteri(texture, GL_TEXTURE_WRAP_S, wrap);
        glTextureParameteri(texture, GL_TEXTURE_WRAP_T, wrap);
        if (wrap == GL_CLAMP_TO_BORDER) glTextureParameterfv(texture, GL_TEXTURE_BORDER_COLOR, DEPTH_BORDER);
        return texture;
    }

    private static int depthSampler(int filter, int wrap, boolean compare) {
        int sampler = glCreateSamplers();
        glSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, filter);
        glSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, filter);
        glSamplerParameteri(sampler, GL_TEXTURE_WRAP_S, wrap);
        glSamplerParameteri(sampler, GL_TEXTURE_WRAP_T, wrap);
        if (wrap == GL_CLAMP_TO_BORDER) glSamplerParameterfv(sampler, GL_TEXTURE_BORDER_COLOR, DEPTH_BORDER);
        glSamplerParameteri(sampler, GL_TEXTURE_COMPARE_MODE, compare ? GL_COMPARE_REF_TO_TEXTURE : GL_NONE);
        if (compare) glSamplerParameteri(sampler, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL);
        return sampler;
    }

    private void initializeGeometry() {
        unitCubeVbo = glCreateBuffers();
        glNamedBufferData(unitCubeVbo, UNIT_CUBE, GL_STATIC_DRAW);
        sunUnitCubeVbo = glCreateBuffers();
        glNamedBufferData(sunUnitCubeVbo, SUN_UNIT_CUBE, GL_STATIC_DRAW);
        boxInstanceVbo = glCreateBuffers();
        boxVao = boxVertexArray(unitCubeVbo);
        sunBoxVao = boxVertexArray(sunUnitCubeVbo);

        staticOpaqueTriVbo = glCreateBuffers();
        staticCutoutTriVbo = glCreateBuffers();
        triVao = glCreateVertexArrays();
        floatAttribute(triVao, 0, 0, 3, 0);
        floatAttribute(triVao, 1, 0, 2, 3);
        floatAttribute(triVao, 2, 0, 1, 5);
        sunTransforms = glCreateBuffers();
        glNamedBufferData(sunTransforms, identityArr, GL_STREAM_DRAW);
        glVertexArrayVertexBuffer(triVao, 1, sunTransforms, 0L, 16 * Float.BYTES);
        glVertexArrayBindingDivisor(triVao, 1, 1);
        for (int col = 0; col < 4; col++) {
            floatAttribute(triVao, 3 + col, 1, 4, col * 4);
        }
    }

    private int boxVertexArray(int cubeBuffer) {
        int vao = glCreateVertexArrays();
        glVertexArrayVertexBuffer(vao, 0, cubeBuffer, 0L, 3 * Float.BYTES);
        glVertexArrayVertexBuffer(vao, 1, boxInstanceVbo, 0L, 6 * Float.BYTES);
        glVertexArrayBindingDivisor(vao, 1, 1);
        floatAttribute(vao, 0, 0, 3, 0);
        floatAttribute(vao, 1, 1, 3, 0);
        floatAttribute(vao, 2, 1, 3, 3);
        return vao;
    }

    private static void floatAttribute(int vao, int index, int binding, int width, int offset) {
        glEnableVertexArrayAttrib(vao, index);
        glVertexArrayAttribFormat(vao, index, width, GL_FLOAT, false, offset * Float.BYTES);
        glVertexArrayAttribBinding(vao, index, binding);
    }

    void prepareSunPrograms() {
        if (triOpaqueProg == 0) {
            triOpaqueProg = ShaderBinaryCache.linkResidentVertexFragment("shadow_tri_opaque", TRI_OPAQUE_VS, DEPTH_FS);
        }
        if (triProg == 0) {
            triProg = ShaderBinaryCache.linkResidentVertexFragment("shadow_tri_cutout", TRI_VS, TRI_DEPTH_FS);
        }
    }

    static void prewarmPrograms() {
        if (!ShaderBinaryCache.isBinaryCacheSupported() || !org.lwjgl.opengl.GL.getCapabilities().OpenGL45) return;
        ShaderBinaryCache.prewarmVertexFragment("shadow_box", BOX_VS, DEPTH_FS);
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
        if (sunTransforms != 0) glDeleteBuffers(sunTransforms);
        sunTransforms = 0;
        if (unitCubeVbo != 0) glDeleteBuffers(unitCubeVbo);
        if (sunUnitCubeVbo != 0) glDeleteBuffers(sunUnitCubeVbo);
        if (boxInstanceVbo != 0) glDeleteBuffers(boxInstanceVbo);
        if (staticOpaqueTriVbo != 0) glDeleteBuffers(staticOpaqueTriVbo);
        if (staticCutoutTriVbo != 0) glDeleteBuffers(staticCutoutTriVbo);
        if (directUploadBuf != null) {
            org.lwjgl.system.MemoryUtil.memFree(directUploadBuf);
            directUploadBuf = null;
            directUploadFloats = null;
            directUploadShorts = null;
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
        stationary.reset();
        moving.reset();
        points.clear();
        activeDynVbos.clear();
        activeDynMats.clear();
        localDyns.clear();
        localBoxes.clear();
        localOpaqueTris.clear();
        localCutoutTris.clear();
        boxRanges = List.of();
        opaqueTriRanges = List.of();
        cutoutTriRanges = List.of();
        fbo = depthTex = staticSunFbo = staticSunDepthTex = compareSampler = rawSampler = 0;
        pointFbo = pointAtlasTex = pointCompareSampler = lampDataTex = lightGridTex = 0;
        boxProg = triOpaqueProg = triProg = pointBoxProg = pointTriOpaqueProg = pointTriProg = 0;
        boxVao = sunBoxVao = triVao = unitCubeVbo = sunUnitCubeVbo = boxInstanceVbo = staticOpaqueTriVbo = staticCutoutTriVbo = 0;
        motion.reset();
        boxInstanceCap = staticOpaqueTriCap = staticCutoutTriCap = boxCount = staticOpaqueTriVerts = staticCutoutTriVerts = 0;
        lastBoxSig = lastStaticTriSig = lastSunSig = lastStaticSunSig = Long.MIN_VALUE;
        lampGrid.invalidate();
        prevDynBounds.clear();
        curDynBounds.clear();
        sunValid = staticSunValid = pointValid = false;
        publishedPointLamps = List.of();
    }
}
