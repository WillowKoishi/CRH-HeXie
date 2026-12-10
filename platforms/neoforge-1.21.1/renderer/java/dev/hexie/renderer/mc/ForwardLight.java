package dev.hexie.renderer.mc;

import dev.hexie.renderer.*;
import java.util.*;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.Platform;
import static org.lwjgl.opengl.GL45C.*;

/**
 * Pure-Geometry Clustered Forward+ GPU Lighting for Sodium terrain, HeXie StaticShell/cut-window geometry,
 * Flywheel trains, and Sable ships (ZERO voxel grids!):
 * - Unit 4: Non-Linear Distorted GPU Sun/Moon Shadow Map (hardware PCF compare sampler, res/dist from RenderSettings)
 * - Unit 5: Exact-Geometry 6-Face Cubemap Point-Light Shadow Atlas (512 shadowed lamps x 6 faces = 64x48 tiles, 24-bit depth)
 * - Unit 6: 512x2 RGBA32F Lamp Data Texture (world-relative positions, radii, linear RGB, atlas slots)
 * - Unit 7: Raw Sun Depth Sampler for PCSS Blocker Search
 * - Unit 8: 192x384 RGBA16UI 3D Spatial Light Grid (32x12x32 cells of 8x8x8 blocks = 256x96x256 coverage, up to 24 lamps/cell!)
 */
public final class ForwardLight {
    public record Box(Vec low, Vec high) {}
    public static final int TARGET_WORLD = 1, TARGET_GEOMETRY = 2, TARGET_ALL = 3, TARGET_BLOCK_EMITTER = 4, TARGET_CEILING_DOWN = 8;
    public static final int MAX_POINT_LAMPS = 512;
    public static final int POINT_ATLAS_COLS = 64;
    public static final int POINT_ATLAS_ROWS = 48; // 64 * 48 = 3072 tiles = 512 lamps x 6 faces
    public static final int GRID_X = 32, GRID_Y = 12, GRID_Z = 32; // 256 x 96 x 256 blocks!
    public static final int GRID_CELL_SIZE = 8;
    public static final int GRID_TEXELS_PER_CELL = 6; // 6 * 4 = 24 overlapping lamps per 8x8x8 cell!

    public record Lamp(Vec position, LightState source, int targetMask) {
        public Lamp(Vec position, LightState source) { this(position, source, TARGET_ALL); }
    }
    public record ShadowedLamp(Lamp lamp, int atlasSlot) {}
    public record Sun(Vec direction, Vec color) {
        public static final Sun OFF = new Sun(Vec.ZERO, Vec.ZERO);
    }
    /** Linear-space sky, weather & user-tuned visual parameters shared across forward shading and post-processing. */
    public record Atmosphere(Vec skyZenith, Vec skyHorizon, Vec realSunDir, float rain, float wetness,
                             float sunElevation, float dayFactor, float twilightFactor,
                             float ambientScale, float shadowSoftness, float reflScale, float wetEnabled, boolean ssrEnabled) {
        public Atmosphere(Vec skyZenith, Vec skyHorizon, float rain, float wetness, float sunElevation, float dayFactor) {
            this(skyZenith, skyHorizon, new Vec(0.0, 1.0, 0.0), rain, wetness, sunElevation, dayFactor, 0f,
                    1f, 1f, 1f, 1f, true);
        }
        public static final Atmosphere DEFAULT = new Atmosphere(
                new Vec(0.14, 0.35, 0.76), new Vec(0.64, 0.79, 0.96), new Vec(0.0, 1.0, 0.0),
                0f, 0f, 0.7f, 1.0f, 0f,
                1f, 1f, 1f, 1f, true);
    }
    /** cutoutMode: 0 = solid opaque, >=1 = atlas alpha-tested cutout using triangle UVs. */
    public record CasterTri(Triangle triangle, int cutoutMode,
                            float ua, float va, float ub, float vb, float uc, float vc) {
        public CasterTri(Triangle triangle, int cutoutMode) {
            this(triangle, cutoutMode, 0f, 0f, 0f, 0f, 0f, 0f);
        }
    }

    /** Lightweight compatibility wrapper kept for public/internal callers. */
    public static final class BoxTree {
        final List<Box> boxes;
        BoxTree(List<Box> boxes) { this.boxes = boxes; }
        public int boxCount() { return boxes.size(); }
        public List<Box> boxes() { return boxes; }
    }

    /** Lightweight compatibility wrapper kept for public/internal callers. */
    public static final class TriTree {
        final List<CasterTri> tris;
        TriTree(List<CasterTri> tris) { this.tris = tris; }
        public int triangleCount() { return tris.size(); }
    }

    public static final TriTree EMPTY_TRI_TREE = new TriTree(List.of());

    private static final int UNIT_SHADOW_CMP = 4;
    private static final int UNIT_POINT_ATLAS = 5;
    private static final int UNIT_LAMP_DATA = 6;
    private static final int UNIT_SHADOW_RAW = 7;
    private static final int UNIT_LIGHT_GRID = 8;
    private static final int UNIT_OPAQUE_COLOR = 9;
    private static final int UNIT_OPAQUE_DEPTH = 10;

    private static boolean active;
    private static int shadowDepthTex, shadowCompareSampler, shadowRawSampler;
    private static int pointAtlasTex, pointCompareSampler, lampDataTex, lightGridTex;
    private static int opaqueColorTex, opaqueDepthTex;
    private static boolean ssrReady;
    private static long ssrPublishSeq = 1L;
    private static float[] sunMatrix = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private static final float[] viewProjMatrix = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private static final float[] invViewProjMatrix = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private static float waterCamX, waterCamY, waterCamZ, waterTimeSec;
    private static float ssrProjM22 = -1.0001f, ssrProjM32 = -0.1f, ssrInvW = 1f / 1920f, ssrInvH = 1f / 1080f;
    private static Vec shadowOrigin = Vec.ZERO;
    private static Vec gridOrigin = Vec.ZERO;
    private static float sunShadowRange = 128.0f;
    private static Sun sun = Sun.OFF;
    private static Atmosphere atmosphere = Atmosphere.DEFAULT;
    private static int activePointLampCount;
    private static float pointAtlasCols = 64.0f, pointAtlasRows = 48.0f, pointAtlasTilePx = 128.0f;
    private static List<Lamp> fallbackEntityLamps = List.of();
    private static int reportedLights, reportedFaces;

    private static final class ProgramLayout {
        final int enabled, sunDir, sunColor, sunMat, sunRange, shadowCamOff, gridOrigin,
                hasShadow, hasPointAtlas, rotation, hasNormal,
                shadowMap, shadowDepth, pointAtlas, lampData, lightGrid, lampCount,
                skyZenith, skyHorizon, weather, lookParams, viewProj, invViewProj, projZ, waterCam, hasSsr, opaqueColor, opaqueDepth,
                invViewMat, pointAtlasLayout;
        boolean samplersBound;
        boolean vanillaEnabledActive;
        long lastFrameId = Long.MIN_VALUE;
        long lastSsrSeq = Long.MIN_VALUE;
        long lastWorldPassSeq = Long.MIN_VALUE;
        double lastCamX = Double.NaN, lastCamY = Double.NaN, lastCamZ = Double.NaN;
        float[] lastRotationRef;
        byte lastPackedNormal = -1;

        ProgramLayout(int enabled, int sunDir, int sunColor, int sunMat, int sunRange, int shadowCamOff,
                      int gridOrigin, int hasShadow, int hasPointAtlas, int rotation, int hasNormal,
                      int shadowMap, int shadowDepth, int pointAtlas, int lampData, int lightGrid, int lampCount,
                      int skyZenith, int skyHorizon, int weather, int lookParams, int viewProj, int invViewProj,
                      int projZ, int waterCam, int hasSsr, int opaqueColor, int opaqueDepth, int invViewMat,
                      int pointAtlasLayout) {
            this.enabled = enabled; this.sunDir = sunDir; this.sunColor = sunColor; this.sunMat = sunMat;
            this.sunRange = sunRange; this.shadowCamOff = shadowCamOff; this.gridOrigin = gridOrigin;
            this.hasShadow = hasShadow; this.hasPointAtlas = hasPointAtlas; this.rotation = rotation;
            this.hasNormal = hasNormal; this.shadowMap = shadowMap; this.shadowDepth = shadowDepth;
            this.pointAtlas = pointAtlas; this.lampData = lampData; this.lightGrid = lightGrid; this.lampCount = lampCount;
            this.skyZenith = skyZenith; this.skyHorizon = skyHorizon; this.weather = weather; this.lookParams = lookParams;
            this.viewProj = viewProj; this.invViewProj = invViewProj; this.projZ = projZ; this.waterCam = waterCam;
            this.hasSsr = hasSsr; this.opaqueColor = opaqueColor; this.opaqueDepth = opaqueDepth;
            this.invViewMat = invViewMat; this.pointAtlasLayout = pointAtlasLayout;
        }
    }

    private static final ProgramLayout NONE = new ProgramLayout(
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1,
            -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1);
    private static final float[] IDENTITY_ROT_3X3 = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    private static final float[] worldInvViewMat = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private static boolean worldPassActive;
    private static long worldPassSeq = 1L;
    private static double worldCamX, worldCamY, worldCamZ;
    private static final Map<Integer, ProgramLayout> PROGRAM_CACHE = new HashMap<>();
    private static final Set<Integer> SANITIZED_INACTIVE = new HashSet<>();
    private static long sanitizeGeneration = 1L;
    private static int hotSanitizedProgram;
    private static int hotProgramId;
    private static ProgramLayout hotProgramMeta;
    // Flat cache-hot lamp array for O(1)-rejected entity light queries (zero List/Vec pointer chasing)
    private static float[] flatEntityLamps = new float[0];
    private static int flatEntityLampCount = 0;
    private static double flatLampMinX, flatLampMinY, flatLampMinZ, flatLampMaxX, flatLampMaxY, flatLampMaxZ;

    public static long inactiveSanitizeGeneration() { return sanitizeGeneration; }

    public static void ensureInactiveSanitized(int program) {
        if (program > 0) bindSafeInactiveSamplers(program);
    }
    private static byte cachedGpuForward = -1; // -1 unknown, 0 false, 1 true
    private static long publishedFrameSeq = 1L;
    private static long boundUnitsFrameSeq = Long.MIN_VALUE;
    private static long boundUnitsSsrSeq = Long.MIN_VALUE;
    private static boolean samplersBoundActive;

    private ForwardLight() {}

    /** True only when the active GL context can run HeXie's GL 4.5 forward lighting pipeline (never on macOS GL 4.1). */
    public static boolean supportsGpuForward() {
        byte c = cachedGpuForward;
        if (c >= 0) return c == 1;
        if (Platform.get() == Platform.MACOSX) {
            cachedGpuForward = 0;
            return false;
        }
        try {
            boolean ok = GL.getCapabilities().OpenGL45;
            cachedGpuForward = ok ? (byte) 1 : (byte) 0;
            return ok;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    public static boolean isActive() {
        return active;
    }

    public static boolean needsInactiveSanitize() {
        return !PROGRAM_CACHE.isEmpty() && SANITIZED_INACTIVE.size() < PROGRAM_CACHE.size();
    }

    /** O(1), zero-GL-query check for callers that already hold the bound GL program ID. */
    public static boolean isSanitizedInactive(int program) {
        if (program <= 0) return false;
        if (program == hotSanitizedProgram) return true;
        if (SANITIZED_INACTIVE.contains(program)) {
            hotSanitizedProgram = program;
            return true;
        }
        return false;
    }

    /** Sanitizes inactive samplers for {@code knownProgram} without stalling the GL driver when already sanitized. */
    public static void ensureSafeInactiveSamplers(int knownProgram) {
        if (!supportsGpuForward()) return;
        bindSafeInactiveSamplers(knownProgram);
    }

    public static BoxTree buildBoxTree(List<Box> boxes) {
        return new BoxTree(boxes == null ? List.of() : List.copyOf(boxes));
    }

    public static TriTree buildTriTree(List<CasterTri> triangles) {
        return new TriTree(triangles == null ? List.of() : List.copyOf(triangles));
    }

    public static void clear() {
        endFrameSamplers();
        active = false;
        shadowDepthTex = shadowCompareSampler = shadowRawSampler = 0;
        pointAtlasTex = pointCompareSampler = lampDataTex = lightGridTex = 0;
        opaqueColorTex = opaqueDepthTex = 0;
        ssrReady = false;
        boundUnitsFrameSeq = Long.MIN_VALUE;
        boundUnitsSsrSeq = Long.MIN_VALUE;
        sun = Sun.OFF;
        atmosphere = Atmosphere.DEFAULT;
        activePointLampCount = 0;
        fallbackEntityLamps = List.of();
        flatEntityLampCount = 0;
        reportedLights = reportedFaces = 0;
    }

    /**
     * Returns false on {@code Preset.OFF} so Vanilla and Sodium terrain/entity shaders compile 100%
     * unpatched with zero VGPR bloat or extra varyings; toggling OFF <-> LOW/MED/HIGH triggers an
     * instant shader-only reload via {@code GameRendererShaderReloader}.
     */
    public static boolean isShaderPatchEnabled() {
        return ClientRenderState.demo == null || !ClientRenderState.engine().settings().isDisabled();
    }

    /** Releases compare/raw sampler bindings on dedicated units 4/5/7 once per frame after world rendering. */
    public static void endFrameSamplers() {
        if (!samplersBoundActive) return;
        samplersBoundActive = false;
        boundUnitsFrameSeq = Long.MIN_VALUE;
        boundUnitsSsrSeq = Long.MIN_VALUE;
        if (supportsGpuForward()) {
            glBindSampler(UNIT_SHADOW_CMP, 0);
            glBindSampler(UNIT_SHADOW_RAW, 0);
            glBindSampler(UNIT_POINT_ATLAS, 0);
        }
    }

    public static void clearSsrSnapshot() {
        if (ssrReady) {
            ssrReady = false;
            ssrPublishSeq++;
        }
    }

    public static void publishSsrSnapshot(int colorTex, int depthTex, float[] viewProj16) {
        publishSsrSnapshot(colorTex, depthTex, viewProj16, null, 0f, 0f, 0f, 0f);
    }

    public static void publishSsrSnapshot(int colorTex, int depthTex, float[] viewProj16, float[] invViewProj16,
                                          float camWrapX, float camY, float camWrapZ, float timeSec) {
        publishSsrSnapshot(colorTex, depthTex, viewProj16, invViewProj16,
                -1.0001f, -0.1f, 1920, 1080, camWrapX, camY, camWrapZ, timeSec);
    }

    public static void publishSsrSnapshot(int colorTex, int depthTex, float[] viewProj16, float[] invViewProj16,
                                          float projM22, float projM32, int texW, int texH,
                                          float camWrapX, float camY, float camWrapZ, float timeSec) {
        if (colorTex != 0 && depthTex != 0 && viewProj16 != null && viewProj16.length == 16) {
            opaqueColorTex = colorTex;
            opaqueDepthTex = depthTex;
            System.arraycopy(viewProj16, 0, viewProjMatrix, 0, 16);
            if (invViewProj16 != null && invViewProj16.length == 16) {
                System.arraycopy(invViewProj16, 0, invViewProjMatrix, 0, 16);
            }
            ssrProjM22 = projM22;
            ssrProjM32 = projM32;
            ssrInvW = 1.0f / Math.max(1, texW);
            ssrInvH = 1.0f / Math.max(1, texH);
            waterCamX = camWrapX;
            waterCamY = camY;
            waterCamZ = camWrapZ;
            waterTimeSec = timeSec;
            ssrReady = true;
            ssrPublishSeq++;
        } else {
            clearSsrSnapshot();
        }
    }

    public static Sun currentSun() { return sun; }
    public static Atmosphere currentAtmosphere() { return atmosphere; }

    public static void dispose() {
        clear();
        invalidatePrograms();
    }

    public static void invalidatePrograms() {
        PROGRAM_CACHE.clear();
        SANITIZED_INACTIVE.clear();
        sanitizeGeneration++;
        hotSanitizedProgram = 0;
        hotProgramId = 0;
        hotProgramMeta = null;
    }

    /** Publishes the current frame's Exact-Geometry Sun Shadow Map + 512-Lamp Clustered Point-Light Cubemap Atlas. */
    public static void setPointAtlasLayout(int cols, int rows, int tilePx) {
        pointAtlasCols = Math.max(1, cols);
        pointAtlasRows = Math.max(1, rows);
        pointAtlasTilePx = Math.max(16, tilePx);
    }

    public static void publishGpuLighting(
            Sun daylight,
            int shadowTex, int compareSampler, int rawSampler, float[] sunMat, float sunRange, Vec shadowOrig,
            int ptAtlasTex, int ptCompareSampler, int dataTex, int gridTex, Vec gridOrig, int pointCount,
            List<Lamp> allLampsForEntityFallback, int casterFaceCount) {
        publishGpuLighting(daylight, Atmosphere.DEFAULT, shadowTex, compareSampler, rawSampler, sunMat, sunRange, shadowOrig,
                ptAtlasTex, ptCompareSampler, dataTex, gridTex, gridOrig, pointCount, allLampsForEntityFallback, casterFaceCount);
    }

    public static void publishGpuLighting(
            Sun daylight, Atmosphere atmo,
            int shadowTex, int compareSampler, int rawSampler, float[] sunMat, float sunRange, Vec shadowOrig,
            int ptAtlasTex, int ptCompareSampler, int dataTex, int gridTex, Vec gridOrig, int pointCount,
            List<Lamp> allLampsForEntityFallback, int casterFaceCount) {
        boolean hasSun = daylight != null && !daylight.color().equals(Vec.ZERO) && shadowTex != 0;
        boolean hasPoints = ptAtlasTex != 0 && dataTex != 0 && gridTex != 0 && pointCount > 0;
        // Keep FULL-tier sky, atmosphere, clouds & ambient shading continuously active even at the exact twilight moment
        // when sunY == 0 and no local lamps are nearby (eliminates vanilla flash/pop during dusk -> night transitions!).
        active = true;
        publishedFrameSeq++;
        SANITIZED_INACTIVE.clear();
        sanitizeGeneration++;
        hotSanitizedProgram = 0;
        sun = daylight != null ? daylight : Sun.OFF;
        atmosphere = atmo != null ? atmo : Atmosphere.DEFAULT;
        shadowDepthTex = hasSun ? shadowTex : 0;
        shadowCompareSampler = compareSampler;
        shadowRawSampler = rawSampler;
        if (sunMat != null && sunMat.length == 16) sunMatrix = sunMat;
        sunShadowRange = Math.max(16.0f, sunRange);
        shadowOrigin = shadowOrig != null ? shadowOrig : Vec.ZERO;
        pointAtlasTex = hasPoints ? ptAtlasTex : 0;
        pointCompareSampler = ptCompareSampler;
        lampDataTex = hasPoints ? dataTex : 0;
        lightGridTex = hasPoints ? gridTex : 0;
        gridOrigin = gridOrig != null ? gridOrig : Vec.ZERO;
        activePointLampCount = hasPoints ? Math.min(pointCount, MAX_POINT_LAMPS) : 0;
        fallbackEntityLamps = allLampsForEntityFallback != null ? allLampsForEntityFallback : List.of();
        rebuildFlatEntityLamps(fallbackEntityLamps);
        reportedLights = Math.max(activePointLampCount, fallbackEntityLamps.size());
        reportedFaces = casterFaceCount;
    }

    private static void rebuildFlatEntityLamps(List<Lamp> lamps) {
        int n = lamps.size();
        flatEntityLampCount = n;
        if (n == 0) return;
        int needed = n * 5;
        if (flatEntityLamps.length < needed) {
            flatEntityLamps = new float[Math.max(needed, 256)];
        }
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int i = 0, o = 0; i < n; i++, o += 5) {
            var lamp = lamps.get(i);
            Vec p = lamp.position();
            double x = p.x(), y = p.y(), z = p.z();
            double r = lamp.source().radius();
            flatEntityLamps[o] = (float) x;
            flatEntityLamps[o + 1] = (float) y;
            flatEntityLamps[o + 2] = (float) z;
            flatEntityLamps[o + 3] = (float) r;
            flatEntityLamps[o + 4] = (float) (r * r);
            if (x - r < minX) minX = x - r;
            if (y - r < minY) minY = y - r;
            if (z - r < minZ) minZ = z - r;
            if (x + r > maxX) maxX = x + r;
            if (y + r > maxY) maxY = y + r;
            if (z + r > maxZ) maxZ = z + r;
        }
        flatLampMinX = minX; flatLampMinY = minY; flatLampMinZ = minZ;
        flatLampMaxX = maxX; flatLampMaxY = maxY; flatLampMaxZ = maxZ;
    }

    public static int publishedLamps() { return reportedLights; }
    public static int publishedTriangles() { return reportedFaces; }
    public static int usedRays() { return active ? (shadowDepthTex != 0 ? 12 : 0) + activePointLampCount * 2 : 0; }

    /** Zero-allocation AABB-culled flat-array entity block-light query used by MixinVanillaEntityLight. */
    public static int blockLightAt(double cx, double cy, double cz) {
        int n = flatEntityLampCount;
        if (n == 0) return 0;
        if (cx < flatLampMinX || cx > flatLampMaxX
                || cy < flatLampMinY || cy > flatLampMaxY
                || cz < flatLampMinZ || cz > flatLampMaxZ) {
            return 0;
        }
        float[] data = flatEntityLamps;
        float fx = (float) cx, fy = (float) cy, fz = (float) cz;
        int best = 0;
        for (int i = 0, len = n * 5; i < len; i += 5) {
            float dx = fx - data[i];
            float dy = fy - data[i + 1];
            float dz = fz - data[i + 2];
            float d2 = dx * dx + dy * dy + dz * dz;
            if (d2 >= data[i + 4]) continue;
            int level = Math.round(data[i + 3] - (float) Math.sqrt(d2));
            if (level > best) {
                best = level;
                if (best >= 15) return 15;
            }
        }
        return best;
    }

    /** Fast entity block-light query used by EntityLightMixin. */
    public static int blockLight(Vec lo, Vec hi) {
        return blockLightAt((lo.x() + hi.x()) * 0.5, (lo.y() + hi.y()) * 0.5, (lo.z() + hi.z()) * 0.5);
    }

    public static void draw(Vec camera, float[] rotation, boolean packedNormal, Runnable original) {
        draw(camera, rotation, packedNormal, TARGET_WORLD, original);
    }

    public static void draw(Vec camera, float[] rotation, boolean packedNormal, int receiverMask, Runnable original) {
        long start = receiverMask == TARGET_WORLD ? System.nanoTime() : 0;
        try {
            drawReceiver(0, camera.x(), camera.y(), camera.z(), rotation, packedNormal, original);
        } finally {
            if (receiverMask == TARGET_WORLD) ClientRenderState.timings.terrainDrawNs += System.nanoTime() - start;
        }
    }

    /** Zero-glGetInteger fast path when the caller already knows the currently bound OpenGL program ID. */
    public static void drawWithProgram(int knownProgram, Vec camera, float[] rotation, boolean packedNormal, int receiverMask, Runnable original) {
        drawWithProgram(knownProgram, camera.x(), camera.y(), camera.z(), rotation, packedNormal, receiverMask, original);
    }

    /** Zero-allocation, zero-glGetInteger fast path for Sodium terrain batches. */
    public static void drawWithProgram(int knownProgram, double camX, double camY, double camZ,
                                       float[] rotation, boolean packedNormal, int receiverMask, Runnable original) {
        long start = receiverMask == TARGET_WORLD ? System.nanoTime() : 0;
        try {
            drawReceiver(knownProgram, camX, camY, camZ, rotation, packedNormal, original);
        } finally {
            if (receiverMask == TARGET_WORLD) ClientRenderState.timings.terrainDrawNs += System.nanoTime() - start;
        }
    }

    private static ProgramLayout programMeta(int program) {
        if (program == hotProgramId) {
            return hotProgramMeta;
        }
        ProgramLayout cached = PROGRAM_CACHE.computeIfAbsent(program, p -> {
            int enabled = glGetUniformLocation(p, "hexieEnabled");
            if (enabled < 0) return NONE;
            return new ProgramLayout(
                    enabled,
                    glGetUniformLocation(p, "hexieSunDir"),
                    glGetUniformLocation(p, "hexieSunColor"),
                    glGetUniformLocation(p, "u_HexieSunMat"),
                    glGetUniformLocation(p, "u_HexieSunRange"),
                    glGetUniformLocation(p, "u_HexieShadowCamOff"),
                    glGetUniformLocation(p, "u_HexieGridOrigin"),
                    glGetUniformLocation(p, "u_HexieHasShadow"),
                    glGetUniformLocation(p, "u_HexieHasPointAtlas"),
                    glGetUniformLocation(p, "hexieRotation"),
                    glGetUniformLocation(p, "hexieHasNormal"),
                    glGetUniformLocation(p, "u_HexieShadowMap"),
                    glGetUniformLocation(p, "u_HexieShadowDepth"),
                    glGetUniformLocation(p, "u_HexiePointAtlas"),
                    glGetUniformLocation(p, "u_HexieLampData"),
                    glGetUniformLocation(p, "u_HexieLightGrid"),
                    glGetUniformLocation(p, "u_HexieLampCount"),
                    glGetUniformLocation(p, "u_HexieSkyZenith"),
                    glGetUniformLocation(p, "u_HexieSkyHorizon"),
                    glGetUniformLocation(p, "u_HexieWeather"),
                    glGetUniformLocation(p, "u_HexieLook"),
                    glGetUniformLocation(p, "u_HexieViewProj"),
                    glGetUniformLocation(p, "u_HexieInvViewProj"),
                    glGetUniformLocation(p, "u_HexieProjZ"),
                    glGetUniformLocation(p, "u_HexieWaterCam"),
                    glGetUniformLocation(p, "u_HexieHasSsr"),
                    glGetUniformLocation(p, "u_HexieOpaqueColor"),
                    glGetUniformLocation(p, "u_HexieOpaqueDepth"),
                    glGetUniformLocation(p, "u_HexieInvViewMat"),
                    glGetUniformLocation(p, "u_HexiePointAtlasLayout")
            );
        });
        ProgramLayout resolved = cached == NONE ? null : cached;
        hotProgramId = program;
        hotProgramMeta = resolved;
        return resolved;
    }

    /** Moves inactive shadow & integer grid samplers off unit 0 so sampler2DShadow/usampler2D never collide with unit 0. */
    private static void bindSafeInactiveSamplers(int knownProgram) {
        if (ClientRenderState.demo != null
                && ClientRenderState.engine().route().tier() == RenderSettings.Tier.IRIS
                && !needsInactiveSanitize()) {
            return;
        }
        if (knownProgram > 0) {
            if (knownProgram == hotSanitizedProgram) return;
            if (SANITIZED_INACTIVE.contains(knownProgram)) {
                hotSanitizedProgram = knownProgram;
                return;
            }
        }
        int program = knownProgram > 0 ? knownProgram : glGetInteger(GL_CURRENT_PROGRAM);
        if (program == 0) return;
        if (program == hotSanitizedProgram || SANITIZED_INACTIVE.contains(program)) {
            hotSanitizedProgram = program;
            return;
        }
        ProgramLayout meta = programMeta(program);
        if (meta == null) {
            SANITIZED_INACTIVE.add(program);
            hotSanitizedProgram = program;
            return;
        }
        if (meta.shadowMap >= 0) glUniform1i(meta.shadowMap, UNIT_SHADOW_CMP);
        if (meta.shadowDepth >= 0) glUniform1i(meta.shadowDepth, UNIT_SHADOW_RAW);
        if (meta.pointAtlas >= 0) glUniform1i(meta.pointAtlas, UNIT_POINT_ATLAS);
        if (meta.lampData >= 0) glUniform1i(meta.lampData, UNIT_LAMP_DATA);
        if (meta.lightGrid >= 0) glUniform1i(meta.lightGrid, UNIT_LIGHT_GRID);
        if (meta.opaqueColor >= 0) glUniform1i(meta.opaqueColor, UNIT_OPAQUE_COLOR);
        if (meta.opaqueDepth >= 0) glUniform1i(meta.opaqueDepth, UNIT_OPAQUE_DEPTH);
        if (meta.hasSsr >= 0) glUniform1i(meta.hasSsr, 0);
        if (meta.enabled >= 0) glUniform1i(meta.enabled, 0);
        SANITIZED_INACTIVE.add(program);
        hotSanitizedProgram = program;
    }

    /** Brackets {@code LevelRenderer.renderLevel} so patched Vanilla terrain/BE/entity shaders activate ONLY in world rendering. */
    public static void beginWorldPass(double camX, double camY, double camZ, float[] invViewMat16) {
        if (!supportsGpuForward() || !active
                || ClientRenderState.demo == null
                || ClientRenderState.engine().route().tier() != RenderSettings.Tier.FULL) {
            worldPassActive = false;
            return;
        }
        worldCamX = camX;
        worldCamY = camY;
        worldCamZ = camZ;
        if (invViewMat16 != null && invViewMat16.length >= 16) {
            System.arraycopy(invViewMat16, 0, worldInvViewMat, 0, 16);
        }
        worldPassSeq++;
        worldPassActive = true;
    }

    public static void endWorldPass() {
        worldPassActive = false;
    }

    public static boolean isWorldPassActive() {
        return worldPassActive && active;
    }

    /**
     * Binds {@link ForwardLight} uniforms onto a patched Vanilla {@code ShaderInstance} during world rendering,
     * or cleanly disables it during GUI/held-item/Iris/BASIC rendering with near-zero GL state overhead.
     */
    public static void bindForVanillaShader(int program) {
        if (program <= 0 || !supportsGpuForward()) return;
        if (!worldPassActive || !active
                || ClientRenderState.demo == null
                || ClientRenderState.engine().route().tier() != RenderSettings.Tier.FULL) {
            ProgramLayout meta = programMeta(program);
            if (meta != null && meta.vanillaEnabledActive) {
                glUniform1i(meta.enabled, 0);
                meta.vanillaEnabledActive = false;
            }
            bindSafeInactiveSamplers(program);
            return;
        }
        ProgramLayout meta = programMeta(program);
        if (meta == null) return;

        boolean hasPoints = pointAtlasTex != 0 && lampDataTex != 0 && lightGridTex != 0 && activePointLampCount > 0;
        if (boundUnitsFrameSeq != publishedFrameSeq) {
            if (shadowDepthTex != 0) {
                glBindTextureUnit(UNIT_SHADOW_CMP, shadowDepthTex);
                glBindSampler(UNIT_SHADOW_CMP, shadowCompareSampler);
                glBindTextureUnit(UNIT_SHADOW_RAW, shadowDepthTex);
                glBindSampler(UNIT_SHADOW_RAW, shadowRawSampler);
                samplersBoundActive = true;
            }
            if (hasPoints) {
                glBindTextureUnit(UNIT_POINT_ATLAS, pointAtlasTex);
                glBindSampler(UNIT_POINT_ATLAS, pointCompareSampler);
                glBindTextureUnit(UNIT_LAMP_DATA, lampDataTex);
                glBindSampler(UNIT_LAMP_DATA, 0);
                glBindTextureUnit(UNIT_LIGHT_GRID, lightGridTex);
                glBindSampler(UNIT_LIGHT_GRID, 0);
                samplersBoundActive = true;
            }
            boundUnitsFrameSeq = publishedFrameSeq;
        }
        boolean hasSsr = ssrReady && atmosphere.ssrEnabled() && opaqueColorTex != 0 && opaqueDepthTex != 0;
        if (boundUnitsSsrSeq != ssrPublishSeq) {
            if (hasSsr) {
                glBindTextureUnit(UNIT_OPAQUE_COLOR, opaqueColorTex);
                glBindSampler(UNIT_OPAQUE_COLOR, 0);
                glBindTextureUnit(UNIT_OPAQUE_DEPTH, opaqueDepthTex);
                glBindSampler(UNIT_OPAQUE_DEPTH, 0);
            }
            boundUnitsSsrSeq = ssrPublishSeq;
        }

        if (!meta.samplersBound) {
            if (meta.shadowMap >= 0) glUniform1i(meta.shadowMap, UNIT_SHADOW_CMP);
            if (meta.shadowDepth >= 0) glUniform1i(meta.shadowDepth, UNIT_SHADOW_RAW);
            if (meta.pointAtlas >= 0) glUniform1i(meta.pointAtlas, UNIT_POINT_ATLAS);
            if (meta.lampData >= 0) glUniform1i(meta.lampData, UNIT_LAMP_DATA);
            if (meta.lightGrid >= 0) glUniform1i(meta.lightGrid, UNIT_LIGHT_GRID);
            if (meta.opaqueColor >= 0) glUniform1i(meta.opaqueColor, UNIT_OPAQUE_COLOR);
            if (meta.opaqueDepth >= 0) glUniform1i(meta.opaqueDepth, UNIT_OPAQUE_DEPTH);
            meta.samplersBound = true;
        }
        if (meta.lastFrameId != publishedFrameSeq) {
            if (meta.sunDir >= 0) setVec(meta.sunDir, sun.direction());
            if (meta.sunColor >= 0) setVec(meta.sunColor, sun.color());
            if (meta.sunMat >= 0) glUniformMatrix4fv(meta.sunMat, false, sunMatrix);
            if (meta.sunRange >= 0) glUniform1f(meta.sunRange, sunShadowRange);
            if (meta.gridOrigin >= 0) setVec(meta.gridOrigin, gridOrigin.minus(shadowOrigin));
            if (meta.hasShadow >= 0) glUniform1i(meta.hasShadow, shadowDepthTex != 0 ? 1 : 0);
            if (meta.hasPointAtlas >= 0) glUniform1i(meta.hasPointAtlas, hasPoints ? 1 : 0);
            if (meta.pointAtlasLayout >= 0) glUniform3f(meta.pointAtlasLayout, pointAtlasCols, pointAtlasRows, pointAtlasTilePx);
            if (meta.lampCount >= 0) glUniform1i(meta.lampCount, hasPoints ? activePointLampCount : 0);
            if (meta.skyZenith >= 0) setVec(meta.skyZenith, atmosphere.skyZenith());
            if (meta.skyHorizon >= 0) setVec(meta.skyHorizon, atmosphere.skyHorizon());
            if (meta.weather >= 0) {
                glUniform4f(meta.weather, atmosphere.rain(), atmosphere.wetness(),
                        atmosphere.sunElevation(), atmosphere.dayFactor());
            }
            if (meta.lookParams >= 0) {
                glUniform4f(meta.lookParams, atmosphere.ambientScale(), atmosphere.shadowSoftness(),
                        atmosphere.reflScale(), atmosphere.wetEnabled());
            }
            meta.lastFrameId = publishedFrameSeq;
            meta.lastCamX = Double.NaN;
        }
        if (meta.lastSsrSeq != ssrPublishSeq) {
            if (meta.hasSsr >= 0) glUniform1i(meta.hasSsr, hasSsr ? 1 : 0);
            if (hasSsr && meta.viewProj >= 0) glUniformMatrix4fv(meta.viewProj, false, viewProjMatrix);
            if (hasSsr && meta.invViewProj >= 0) glUniformMatrix4fv(meta.invViewProj, false, invViewProjMatrix);
            if (hasSsr && meta.projZ >= 0) glUniform4f(meta.projZ, ssrProjM22, ssrProjM32, ssrInvW, ssrInvH);
            if (meta.waterCam >= 0) glUniform4f(meta.waterCam, waterCamX, waterCamY, waterCamZ, waterTimeSec);
            meta.lastSsrSeq = ssrPublishSeq;
        }
        if (meta.shadowCamOff >= 0 && (worldCamX != meta.lastCamX || worldCamY != meta.lastCamY || worldCamZ != meta.lastCamZ)) {
            glUniform3f(meta.shadowCamOff,
                    (float) (worldCamX - shadowOrigin.x()),
                    (float) (worldCamY - shadowOrigin.y()),
                    (float) (worldCamZ - shadowOrigin.z()));
            meta.lastCamX = worldCamX; meta.lastCamY = worldCamY; meta.lastCamZ = worldCamZ;
        }
        if (meta.rotation >= 0 && meta.lastRotationRef != IDENTITY_ROT_3X3) {
            glUniformMatrix3fv(meta.rotation, false, IDENTITY_ROT_3X3);
            meta.lastRotationRef = IDENTITY_ROT_3X3;
        }
        if (meta.invViewMat >= 0 && meta.lastWorldPassSeq != worldPassSeq) {
            glUniformMatrix4fv(meta.invViewMat, false, worldInvViewMat);
            meta.lastWorldPassSeq = worldPassSeq;
        }
        if (!meta.vanillaEnabledActive) {
            glUniform1i(meta.enabled, 1);
            meta.vanillaEnabledActive = true;
            SANITIZED_INACTIVE.remove(program);
            if (hotSanitizedProgram == program) hotSanitizedProgram = 0;
        }
    }

    private static void drawReceiver(int knownProgram, double cx, double cy, double cz, float[] rotation, boolean packedNormal, Runnable original) {
        if (!supportsGpuForward()) {
            original.run();
            return;
        }
        if (!active || ClientRenderState.engine().route().tier() != RenderSettings.Tier.FULL) {
            bindSafeInactiveSamplers(knownProgram);
            original.run();
            return;
        }
        int program = knownProgram > 0 ? knownProgram : glGetInteger(GL_CURRENT_PROGRAM);
        ProgramLayout meta = program == 0 ? null : programMeta(program);
        if (meta == null) {
            original.run();
            return;
        }

        // OpenGL 4.5 DSA dedicated units 4..10: bind ONCE per frame / SSR snapshot (released once at endFrameSamplers!)
        boolean hasPoints = pointAtlasTex != 0 && lampDataTex != 0 && lightGridTex != 0 && activePointLampCount > 0;
        if (boundUnitsFrameSeq != publishedFrameSeq) {
            if (shadowDepthTex != 0) {
                glBindTextureUnit(UNIT_SHADOW_CMP, shadowDepthTex);
                glBindSampler(UNIT_SHADOW_CMP, shadowCompareSampler);
                glBindTextureUnit(UNIT_SHADOW_RAW, shadowDepthTex);
                glBindSampler(UNIT_SHADOW_RAW, shadowRawSampler);
                samplersBoundActive = true;
            }
            if (hasPoints) {
                glBindTextureUnit(UNIT_POINT_ATLAS, pointAtlasTex);
                glBindSampler(UNIT_POINT_ATLAS, pointCompareSampler);
                glBindTextureUnit(UNIT_LAMP_DATA, lampDataTex);
                glBindSampler(UNIT_LAMP_DATA, 0);
                glBindTextureUnit(UNIT_LIGHT_GRID, lightGridTex);
                glBindSampler(UNIT_LIGHT_GRID, 0);
                samplersBoundActive = true;
            }
            boundUnitsFrameSeq = publishedFrameSeq;
        }
        boolean hasSsr = ssrReady && atmosphere.ssrEnabled() && opaqueColorTex != 0 && opaqueDepthTex != 0;
        if (boundUnitsSsrSeq != ssrPublishSeq) {
            if (hasSsr) {
                glBindTextureUnit(UNIT_OPAQUE_COLOR, opaqueColorTex);
                glBindSampler(UNIT_OPAQUE_COLOR, 0);
                glBindTextureUnit(UNIT_OPAQUE_DEPTH, opaqueDepthTex);
                glBindSampler(UNIT_OPAQUE_DEPTH, 0);
            }
            boundUnitsSsrSeq = ssrPublishSeq;
        }

        if (!meta.samplersBound) {
            if (meta.shadowMap >= 0) glUniform1i(meta.shadowMap, UNIT_SHADOW_CMP);
            if (meta.shadowDepth >= 0) glUniform1i(meta.shadowDepth, UNIT_SHADOW_RAW);
            if (meta.pointAtlas >= 0) glUniform1i(meta.pointAtlas, UNIT_POINT_ATLAS);
            if (meta.lampData >= 0) glUniform1i(meta.lampData, UNIT_LAMP_DATA);
            if (meta.lightGrid >= 0) glUniform1i(meta.lightGrid, UNIT_LIGHT_GRID);
            if (meta.opaqueColor >= 0) glUniform1i(meta.opaqueColor, UNIT_OPAQUE_COLOR);
            if (meta.opaqueDepth >= 0) glUniform1i(meta.opaqueDepth, UNIT_OPAQUE_DEPTH);
            meta.samplersBound = true;
        }

        if (meta.lastFrameId != publishedFrameSeq) {
            if (meta.sunDir >= 0) setVec(meta.sunDir, sun.direction());
            if (meta.sunColor >= 0) setVec(meta.sunColor, sun.color());
            if (meta.sunMat >= 0) glUniformMatrix4fv(meta.sunMat, false, sunMatrix);
            if (meta.sunRange >= 0) glUniform1f(meta.sunRange, sunShadowRange);
            if (meta.gridOrigin >= 0) setVec(meta.gridOrigin, gridOrigin.minus(shadowOrigin));
            if (meta.hasShadow >= 0) glUniform1i(meta.hasShadow, shadowDepthTex != 0 ? 1 : 0);
            if (meta.hasPointAtlas >= 0) glUniform1i(meta.hasPointAtlas, hasPoints ? 1 : 0);
            if (meta.pointAtlasLayout >= 0) glUniform3f(meta.pointAtlasLayout, pointAtlasCols, pointAtlasRows, pointAtlasTilePx);
            if (meta.lampCount >= 0) glUniform1i(meta.lampCount, hasPoints ? activePointLampCount : 0);
            if (meta.skyZenith >= 0) setVec(meta.skyZenith, atmosphere.skyZenith());
            if (meta.skyHorizon >= 0) setVec(meta.skyHorizon, atmosphere.skyHorizon());
            if (meta.weather >= 0) {
                glUniform4f(meta.weather, atmosphere.rain(), atmosphere.wetness(),
                        atmosphere.sunElevation(), atmosphere.dayFactor());
            }
            if (meta.lookParams >= 0) {
                glUniform4f(meta.lookParams, atmosphere.ambientScale(), atmosphere.shadowSoftness(),
                        atmosphere.reflScale(), atmosphere.wetEnabled());
            }
            meta.lastFrameId = publishedFrameSeq;
            meta.lastCamX = Double.NaN;
        }
        if (meta.lastSsrSeq != ssrPublishSeq) {
            if (meta.hasSsr >= 0) glUniform1i(meta.hasSsr, hasSsr ? 1 : 0);
            if (hasSsr && meta.viewProj >= 0) glUniformMatrix4fv(meta.viewProj, false, viewProjMatrix);
            if (hasSsr && meta.invViewProj >= 0) glUniformMatrix4fv(meta.invViewProj, false, invViewProjMatrix);
            if (hasSsr && meta.projZ >= 0) glUniform4f(meta.projZ, ssrProjM22, ssrProjM32, ssrInvW, ssrInvH);
            if (meta.waterCam >= 0) glUniform4f(meta.waterCam, waterCamX, waterCamY, waterCamZ, waterTimeSec);
            meta.lastSsrSeq = ssrPublishSeq;
        }

        if (meta.shadowCamOff >= 0 && (cx != meta.lastCamX || cy != meta.lastCamY || cz != meta.lastCamZ)) {
            glUniform3f(meta.shadowCamOff,
                    (float) (cx - shadowOrigin.x()),
                    (float) (cy - shadowOrigin.y()),
                    (float) (cz - shadowOrigin.z()));
            meta.lastCamX = cx; meta.lastCamY = cy; meta.lastCamZ = cz;
        }

        if (meta.rotation >= 0) {
            boolean isId = rotation[0] == 1f && rotation[4] == 1f && rotation[8] == 1f
                    && rotation[1] == 0f && rotation[2] == 0f && rotation[3] == 0f
                    && rotation[5] == 0f && rotation[6] == 0f && rotation[7] == 0f;
            if (!isId || meta.lastRotationRef != rotation) {
                glUniformMatrix3fv(meta.rotation, false, rotation);
                meta.lastRotationRef = isId ? rotation : null;
            }
        }
        byte packedByte = packedNormal ? (byte) 1 : (byte) 0;
        if (meta.hasNormal >= 0 && meta.lastPackedNormal != packedByte) {
            glUniform1i(meta.hasNormal, packedByte);
            meta.lastPackedNormal = packedByte;
        }
        glUniform1i(meta.enabled, 1);

        try {
            original.run();
        } finally {
            glProgramUniform1i(program, meta.enabled, 0);
        }
    }

    private static void setVec(int location, Vec v) {
        glUniform3f(location, (float) v.x(), (float) v.y(), (float) v.z());
    }

    /**
     * Pure-Geometry Clustered Forward+ Shading GLSL snippet (GLSL 330+ compatible, ZERO voxel grids!):
     * - High-density Non-Linear Distorted PCSS Sun/Moon Soft Shadows (4-tap Vogel blocker search + 12-tap hardware PCF)
     * - Exact-Geometry 6-Face Cubemap Point-Light Shadow Atlas (512 shadowed lamps via 32x12x32 3D cell grid, 4-tap PCF)
     * - Crisp Photon-style Sky/Ground Hemisphere Indirect Fill + GGX Specular + Clearcoat Sky-IBL + Wetness Reflections
     * - Real-time Screen-Space Reflections (SSR) with analytical sky-dome fallback for carriage windows, glass, and water!
     */
    public static final String FRAGMENT = """
        uniform int hexieEnabled;
        uniform int u_HexieHasShadow;
        uniform int u_HexieHasPointAtlas;
        uniform int u_HexieHasSsr;
        uniform vec3 hexieSunDir, hexieSunColor;
        uniform vec3 u_HexieSkyZenith, u_HexieSkyHorizon;
        uniform vec4 u_HexieWeather;
        uniform vec4 u_HexieLook; // x = ambientScale, y = shadowSoftness, z = reflScale, w = wetEnabled
        uniform mat4 u_HexieSunMat;
        uniform mat4 u_HexieViewProj;
        uniform mat4 u_HexieInvViewProj;
        uniform vec4 u_HexieProjZ;    // x = proj.m22, y = proj.m32, zw = 1/opaqueSize
        uniform vec4 u_HexieWaterCam; // xyz = wrapped world camera pos, w = timeSec
        uniform float u_HexieSunRange;
        uniform vec3 u_HexieShadowCamOff;
        uniform vec3 u_HexieGridOrigin;
        uniform mat3 hexieRotation;
        uniform sampler2DShadow u_HexieShadowMap;
        uniform sampler2D u_HexieShadowDepth;
        uniform sampler2DShadow u_HexiePointAtlas;
        uniform sampler2D u_HexieLampData;
        uniform usampler2D u_HexieLightGrid;
        uniform sampler2D u_HexieOpaqueColor;
        uniform sampler2D u_HexieOpaqueDepth;
        uniform int u_HexieLampCount;
        uniform vec3 u_HexiePointAtlasLayout; // x = cols, y = rows, z = tilePx (dynamic point-shadow pool!)

        vec3 hexieToLinear(vec3 c) {
            vec3 x = max(c, vec3(0.0));
            return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878);
        }

        vec3 hexieToSrgb(vec3 c) {
            vec3 x = max(c, vec3(0.0));
            vec3 s1 = sqrt(x);
            vec3 s2 = sqrt(s1);
            vec3 s3 = sqrt(s2);
            return max(vec3(0.0), 0.585122381 * s1 + 0.783140355 * s2 - 0.368262736 * s3);
        }

        // Smooth highlight shoulder preserving texture detail on sunlit concrete/ballast & pure white train shells
        vec3 hexieSoftHighlight(vec3 lin) {
            vec3 excess = max(lin - vec3(0.68), vec3(0.0));
            return min(lin, vec3(0.68)) + excess * (0.34 / (excess + vec3(0.34)));
        }

        float hexieIgn(vec2 px) {
            return fract(52.9829189 * fract(dot(px, vec2(0.06711056, 0.00583715))));
        }

        const vec2 HEXIE_DISK4[4] = vec2[4](
            vec2( 0.35355,  0.00000),
            vec2(-0.45175,  0.41391),
            vec2( 0.06923, -0.78757),
            vec2( 0.67428,  0.64844)
        );

        const vec2 HEXIE_DISK12[12] = vec2[12](
            vec2( 0.20412,  0.00000),
            vec2(-0.26082,  0.23897),
            vec2( 0.03997, -0.45470),
            vec2( 0.38929,  0.37438),
            vec2(-0.60665, -0.08499),
            vec2( 0.49495, -0.46188),
            vec2(-0.13171,  0.72439),
            vec2(-0.40276, -0.68027),
            vec2( 0.78973,  0.25870),
            vec2(-0.77983,  0.40836),
            vec2( 0.29943, -0.88573),
            vec2( 0.43173,  0.86349)
        );

        // Energy-conserving Trowbridge-Reitz GGX + Schlick-GGX + Schlick Fresnel specular BRDF
        float hexieGgxSpec(vec3 nn, vec3 viewDir, vec3 lightDir, float roughness, float f0) {
            float ndl = max(0.0, dot(nn, lightDir));
            float ndv = max(1e-4, dot(nn, viewDir));
            if (ndl <= 0.0) return 0.0;
            vec3 halfVec = normalize(lightDir + viewDir);
            float ndh = max(0.0, dot(nn, halfVec));
            float vdh = max(0.0, dot(viewDir, halfVec));
            float a = roughness * roughness;
            float a2 = a * a;
            float denom = ndh * ndh * (a2 - 1.0) + 1.0;
            float D = a2 / max(3.14159265 * denom * denom, 1e-5);
            float k = (roughness + 1.0);
            k = (k * k) * 0.125;
            float gv = ndv / (ndv * (1.0 - k) + k);
            float gl = ndl / (ndl * (1.0 - k) + k);
            float omv = 1.0 - vdh;
            float omv2 = omv * omv;
            float F = f0 + (1.0 - f0) * (omv2 * omv2 * omv);
            return min(8.0, (D * gv * gl * F) / max(4.0 * ndv * ndl, 1e-4)) * ndl;
        }

        // Analytical Photon-style physical sky dome for crisp IBL & SSR miss fallback
        vec3 hexieEvalSkyEnv(vec3 dir, float rain) {
            float h = clamp(dir.y, -1.0, 1.0);
            float upT = sqrt(clamp(h, 0.0, 1.0));
            vec3 skyCol = mix(u_HexieSkyHorizon, u_HexieSkyZenith, upT);
            if (any(greaterThan(hexieSunColor, vec3(0.0)))) {
                float sunDot = max(0.0, dot(dir, hexieSunDir));
                float sd2 = sunDot * sunDot;
                float sd4 = sd2 * sd2;
                float sd8 = sd4 * sd4;
                float sd16 = sd8 * sd8;
                float sd64 = sd16 * sd16 * sd16 * sd16;
                float mie = (sd8 * sd2 * 0.18 + sd64 * sd16 * 0.55) * (1.0 - rain * 0.82);
                skyCol += hexieSunColor * mie;
            }
            vec3 groundCol = mix(u_HexieSkyHorizon * 0.30, vec3(0.24, 0.26, 0.25) * max(u_HexieWeather.w, 0.06), 0.55);
            return h >= 0.0 ? skyCol : mix(u_HexieSkyHorizon * 0.68, groundCol, clamp(-h * 3.2, 0.0, 1.0));
        }

        // Exact linear camera-space depth in meters from OpenGL [0,1] depth buffer texel (2 ALU ops!)
        float hexieLinearDepth(float d) {
            return u_HexieProjZ.y / min((d * 2.0 - 1.0) + u_HexieProjZ.x, -1e-6);
        }

        // Physical sky reflection with exact on-screen volumetric cloud sampling from full-res opaque snapshot
        vec3 hexieSampleSkyRefl(vec3 reflDir, float rain) {
            vec3 env = hexieEvalSkyEnv(reflDir, rain);
            if (u_HexieHasSsr != 0 && reflDir.y > 0.008) {
                vec4 skyClip = u_HexieViewProj * vec4(reflDir, 0.0);
                if (skyClip.w > 1e-4) {
                    vec2 skyUv = (skyClip.xy / skyClip.w) * 0.5 + 0.5;
                    if (all(greaterThanEqual(skyUv, vec2(0.003))) && all(lessThanEqual(skyUv, vec2(0.997)))) {
                        float sd = textureLod(u_HexieOpaqueDepth, skyUv, 0.0).r;
                        if (sd >= 0.99994) {
                            vec2 edge = smoothstep(vec2(0.003), vec2(0.045), skyUv)
                                      * smoothstep(vec2(0.997), vec2(0.955), skyUv);
                            vec3 cloudSky = hexieToLinear(textureLod(u_HexieOpaqueColor, skyUv, 0.0).rgb);
                            return mix(env, cloudSky, edge.x * edge.y);
                        }
                    }
                }
            }
            return env;
        }

        // Perspective-Accelerated Screen-Space Ray Marching SSR (20 steps up to 224m + single-use 3-step binary refinement,
        // capped at <=23 depth fetches/ray instead of 336, with underwater-bed rejection!)
        vec4 hexieTraceSsr(vec3 fragPos, vec3 reflDir, float ign, bool waterSurface) {
            if (u_HexieHasSsr == 0 || dot(fragPos, fragPos) > 144.0 * 144.0) return vec4(0.0);
            const float MAX_DIST = 224.0;
            const int STEPS = 20;

            vec3 origin = waterSurface ? (fragPos + vec3(0.0, 0.06, 0.0)) : (fragPos + reflDir * 0.08);
            vec4 c0 = u_HexieViewProj * vec4(origin, 1.0);
            if (c0.w <= 0.08) return vec4(0.0);

            vec3 p1 = origin + reflDir * MAX_DIST;
            vec4 c1 = u_HexieViewProj * vec4(p1, 1.0);
            if (c1.w < 0.12) {
                float k = (c0.w - 0.12) / max(c0.w - c1.w, 1e-5);
                c1 = mix(c0, c1, clamp(k, 0.0, 1.0));
            }
            if (c1.w <= 0.08) return vec4(0.0);

            vec2 uv0 = (c0.xy / c0.w) * 0.5 + 0.5;
            vec2 uv1 = (c1.xy / c1.w) * 0.5 + 0.5;
            float invZ0 = 1.0 / c0.w;
            float invZ1 = 1.0 / c1.w;

            vec2 duv = uv1 - uv0;
            float maxS = 1.0;
            if (duv.x > 1e-6)       maxS = min(maxS, (0.999 - uv0.x) / duv.x);
            else if (duv.x < -1e-6) maxS = min(maxS, (0.001 - uv0.x) / duv.x);
            if (duv.y > 1e-6)       maxS = min(maxS, (0.999 - uv0.y) / duv.y);
            else if (duv.y < -1e-6) maxS = min(maxS, (0.001 - uv0.y) / duv.y);
            maxS = clamp(maxS, 0.0, 1.0);
            if (maxS <= 1e-4) return vec4(0.0);

            vec2 uvDelta = duv * maxS;
            float invZDelta = (invZ1 - invZ0) * maxS;
            float invSteps = 1.0 / float(STEPS);
            float prevS = 0.0;
            float prevRayZ = c0.w;
            int refineBudget = 1;

            for (int i = 0; i < STEPS; i++) {
                float u = (float(i) + 0.35 + 0.65 * ign) * invSteps;
                float s = min(1.0, mix(u, u * u, 0.50));
                vec2 uv = uv0 + uvDelta * s;
                if (any(lessThan(uv, vec2(0.001))) || any(greaterThan(uv, vec2(0.999)))) break;
                float rayZ = 1.0 / max(invZ0 + invZDelta * s, 1e-6);
                float sceneDepth = textureLod(u_HexieOpaqueDepth, uv, 0.0).r;
                if (sceneDepth < 0.99994) {
                    float sceneZ = hexieLinearDepth(sceneDepth);
                    float dz = rayZ - sceneZ;
                    float stepDZ = abs(rayZ - prevRayZ);
                    float maxThick = max(1.1, stepDZ * 1.85 + sceneZ * 0.04);
                    if (dz > 0.0 && dz < maxThick) {
                        vec2 hitUv = uv;
                        float hitDepth = sceneDepth;
                        float hitRayZ = rayZ;
                        float hitSceneZ = sceneZ;
                        if (refineBudget > 0) {
                            refineBudget--;
                            float loS = prevS;
                            float hiS = s;
                            for (int b = 0; b < 3; b++) {
                                float midS = 0.5 * (loS + hiS);
                                vec2 muv = clamp(uv0 + uvDelta * midS, vec2(0.001), vec2(0.999));
                                float mRayZ = 1.0 / max(invZ0 + invZDelta * midS, 1e-6);
                                float msd = textureLod(u_HexieOpaqueDepth, muv, 0.0).r;
                                float mSceneZ = msd < 0.99994 ? hexieLinearDepth(msd) : 1e6;
                                if (mRayZ > mSceneZ && (mRayZ - mSceneZ) < maxThick * 1.25) {
                                    hiS = midS;
                                    hitUv = muv;
                                    hitDepth = msd;
                                    hitRayZ = mRayZ;
                                    hitSceneZ = mSceneZ;
                                } else {
                                    loS = midS;
                                }
                            }
                        }
                        float finalDz = hitRayZ - hitSceneZ;
                        if (hitDepth >= 0.99994 || finalDz > max(1.4, stepDZ * 1.6 + hitSceneZ * 0.04)) {
                            prevS = s;
                            prevRayZ = rayZ;
                            continue;
                        }
                        if (waterSurface) {
                            vec4 hitW = u_HexieInvViewProj * vec4(hitUv * 2.0 - 1.0, hitDepth * 2.0 - 1.0, 1.0);
                            if (abs(hitW.w) > 1e-5 && (hitW.y / hitW.w) < fragPos.y - 0.08) {
                                prevS = s;
                                prevRayZ = rayZ;
                                continue;
                            }
                        }
                        vec2 edge = smoothstep(vec2(0.001), vec2(0.035), hitUv)
                                  * smoothstep(vec2(0.999), vec2(0.965), hitUv);
                        float distFade = 1.0 - smoothstep(160.0, MAX_DIST, hitRayZ);
                        float conf = clamp(edge.x * edge.y * distFade, 0.0, 1.0);
                        vec3 hitCol = hexieToLinear(textureLod(u_HexieOpaqueColor, clamp(hitUv, vec2(0.001), vec2(0.999)), 0.0).rgb);
                        return vec4(hitCol, conf);
                    }
                }
                prevS = s;
                prevRayZ = rayZ;
            }
            return vec4(0.0);
        }

        // Exact-Geometry 6-Face Cubemap Point-Light Shadow Atlas (64x48 tiles = 512 lamps x 6 faces, rotated hardware PCF)
        float hexieSamplePointShadow(vec3 d, float farPlane, int slot, mat2 rot, vec2 atlasSz, float camDist) {
            if (u_HexieHasPointAtlas == 0) return 1.0;
            vec3 ad = abs(d);
            int face;
            float u, v, zAxis;
            if (ad.x >= ad.y && ad.x >= ad.z) {
                if (d.x >= 0.0) { face = 0; u = -d.z / d.x;  v = -d.y / d.x;  zAxis = d.x; }
                else            { face = 1; u =  d.z / -d.x; v = -d.y / -d.x; zAxis = -d.x; }
            } else if (ad.y >= ad.z) {
                if (d.y >= 0.0) { face = 2; u =  d.x / d.y;  v =  d.z / d.y;  zAxis = d.y; }
                else            { face = 3; u =  d.x / -d.y; v = -d.z / -d.y; zAxis = -d.y; }
            } else {
                if (d.z >= 0.0) { face = 4; u =  d.x / d.z;  v = -d.y / d.z;  zAxis = d.z; }
                else            { face = 5; u = -d.x / -d.z; v = -d.y / -d.z; zAxis = -d.z; }
            }
            if (zAxis <= 0.145) return 1.0;

            float atlasCols = max(1.0, u_HexiePointAtlasLayout.x);
            float atlasRows = max(1.0, u_HexiePointAtlasLayout.y);
            float tilePx = max(16.0, u_HexiePointAtlasLayout.z);
            float invTanHalf = tilePx / (tilePx + 4.0);
            float uvPad = 1.8 / tilePx;
            float borderPad = 1.5 / tilePx;
            const float NEAR = 0.14;
            vec2 tileUv = clamp(vec2(u, v) * (0.5 * invTanHalf) + 0.5, vec2(uvPad), vec2(1.0 - uvPad));

            float ndcZ = (farPlane + NEAR) / (farPlane - NEAR) - (2.0 * farPlane * NEAR) / ((farPlane - NEAR) * zAxis);
            float refDepth = clamp(ndcZ * 0.5 + 0.5, 0.0, 0.9999);

            int colsI = int(atlasCols + 0.5);
            int tile = slot * 6 + face;
            float col = float(tile % colsI);
            float row = float(tile / colsI);
            vec2 tileScale = vec2(1.0 / atlasCols, 1.0 / atlasRows);
            vec2 tileMin = (vec2(col, row) + vec2(borderPad)) * tileScale;
            vec2 tileMax = (vec2(col, row) + vec2(1.0 - borderPad)) * tileScale;
            vec2 baseUv = (vec2(col, row) + tileUv) * tileScale;

            // Distance-adaptive hardware PCF (each sampler2DShadow tap performs 2x2 hardware bilinear comparisons = 4..8x!)
            vec2 pcfRad = vec2(0.55) / atlasSz;
            if (camDist > 14.0) {
                return texture(u_HexiePointAtlas, vec3(clamp(baseUv, tileMin, tileMax), refDepth));
            }
            vec2 o0 = (rot * HEXIE_DISK4[1]) * pcfRad;
            vec2 o1 = (rot * HEXIE_DISK4[3]) * pcfRad;
            float vis = texture(u_HexiePointAtlas, vec3(clamp(baseUv + o0, tileMin, tileMax), refDepth))
                      + texture(u_HexiePointAtlas, vec3(clamp(baseUv + o1, tileMin, tileMax), refDepth));
            return vis * 0.5;
        }

        // Clustered 3D-Grid Shadowed Local Point & Ceiling Lamps (512 shadowed lamps, capped shadow tests & daylight early-out!)
        vec3 hexiePointLights(vec3 fragPos, vec3 nn, float roughness, float specStrength, mat2 rot) {
            if (u_HexieLampCount <= 0 || u_HexieHasPointAtlas == 0) return vec3(0.0);
            float camDist2 = dot(fragPos, fragPos);
            if (camDist2 >= 124.0 * 124.0) return vec3(0.0);
            float camDist = sqrt(camDist2);
            float rangeFade = 1.0 - smoothstep(108.0, 124.0, camDist);
            if (rangeFade <= 1e-4) return vec3(0.0);

            vec3 worldRel = fragPos + u_HexieShadowCamOff;
            ivec3 cell = ivec3(floor((worldRel - u_HexieGridOrigin) * 0.125));
            if (any(lessThan(cell, ivec3(0))) || any(greaterThanEqual(cell, ivec3(32, 12, 32)))) return vec3(0.0);

            vec3 total = vec3(0.0);
            vec3 viewDir = normalize(-fragPos);
            vec2 atlasSz = vec2(textureSize(u_HexiePointAtlas, 0));
            int cellY = cell.y * 32 + cell.z;
            int cellX = cell.x * 6;
            int shadowTests = 0;
            int evalCount = 0;
            for (int g = 0; g < 6; g++) {
                uvec4 pack = texelFetch(u_HexieLightGrid, ivec2(cellX + g, cellY), 0);
                if (pack.x == 65535u) break;
                bool done = false;
                for (int k = 0; k < 4; k++) {
                    uint idx = pack[k];
                    if (idx == 65535u) { done = true; break; }
                    int li = int(idx);
                    vec4 lp = texelFetch(u_HexieLampData, ivec2(li, 0), 0);
                    float signedR = lp.w;
                    float r = abs(signedR);
                    vec3 toLamp = lp.xyz - worldRel;
                    float d2 = dot(toLamp, toLamp);
                    if (d2 >= r * r || d2 < 1e-6) continue;

                    float invD = inversesqrt(d2);
                    vec3 L = toLamp * invD;
                    float ndl = dot(nn, L);
                    if (ndl <= 0.0) continue;
                    float ceilMask = signedR < 0.0 ? smoothstep(-0.30, 0.25, L.y) : 1.0;
                    if (ceilMask <= 1e-4) continue;

                    float dist = d2 * invD;
                    float q = dist / r;
                    float w = max(0.0, 1.0 - q * q);
                    float window = w * w;
                    float atten = (window / (0.72 + 0.14 * d2)) * ceilMask;
                    vec4 lc = texelFetch(u_HexieLampData, ivec2(li, 1), 0);
                    float maxContrib = atten * (ndl + 0.08 * sqrt(ndl)) * max(lc.r, max(lc.g, lc.b));
                    if (maxContrib < 0.004) continue;

                    // Cap shadow tests BEFORE sampling the 201MB atlas so dense stations never stall on 24-lamp shadow loops!
                    float vis;
                    if (shadowTests < 6) {
                        shadowTests++;
                        float nBias = 0.006 + 0.008 * (1.0 - ndl);
                        vec3 biasedWorldRel = worldRel + nn * nBias;
                        int slot = int(lc.w + 0.5);
                        vis = hexieSamplePointShadow(biasedWorldRel - lp.xyz, r, slot, rot, atlasSz, camDist);
                    } else {
                        vis = 0.0;
                    }
                    if (vis > 1e-4) {
                        evalCount++;
                        vec3 lampRad = lc.rgb * (atten * vis);
                        total += lampRad * (ndl + 0.08 * sqrt(ndl));

                        if (specStrength >= 0.16 && camDist < 36.0) {
                            float spec = hexieGgxSpec(nn, viewDir, L, roughness, 0.04) * specStrength * 0.45;
                            total += lampRad * spec;
                        }
                        if (evalCount >= 6 || shadowTests >= 6) { done = true; break; }
                    } else if (shadowTests >= 6) {
                        done = true; break;
                    }
                }
                if (done) break;
            }
            float lum = dot(total, vec3(0.2126, 0.7152, 0.0722));
            if (lum > 1e-4) {
                total *= 1.0 / (1.0 + lum * 0.55);
            }
            return total * rangeFade;
        }

        // High-Density Non-Linear Distorted PCSS Soft Sun Shadow (single mat4 multiply + IGN-rotated hardware PCF!)
        float hexieSampleSunShadow(vec3 p, vec3 nn, float ndl, float sky, mat2 rot) {
            float farSunFallback = smoothstep(0.84, 0.98, sky);
            if (u_HexieHasShadow == 0) return farSunFallback;
            vec3 fragPos = hexieRotation * p;
            float sunFar = max(u_HexieSunRange, 16.0);
            float dist2 = dot(fragPos, fragPos);
            if (dist2 >= sunFar * sunFar) return farSunFallback;
            float dist = sqrt(dist2);
            float distFade = 1.0 - smoothstep(sunFar * 0.78, sunFar * 0.98, dist);
            if (distFade <= 1e-4) return farSunFallback;

            vec3 baseShadowRel = fragPos + u_HexieShadowCamOff;
            vec4 preClip = u_HexieSunMat * vec4(baseShadowRel, 1.0);
            float preDistort = 0.35 + 0.65 * sqrt(dot(preClip.xy, preClip.xy) + 0.0025);
            float slopeBias = (0.008 + 0.016 * (1.0 - ndl)) * mix(0.65, 1.35, preDistort);
            vec3 clipXyz = preClip.xyz + mat3(u_HexieSunMat) * (nn * slopeBias);
            float r2 = dot(clipXyz.xy, clipXyz.xy);
            float distort = 0.35 + 0.65 * sqrt(r2 + 0.0025);
            vec2 distortedXY = clipXyz.xy / distort;
            float zDepth = clipXyz.z * 0.5;
            vec3 sc = vec3(distortedXY * 0.5 + 0.5, zDepth * 0.5 + 0.5);
            if (any(lessThan(sc.xy, vec2(0.002))) || any(greaterThan(sc.xy, vec2(0.998))) || sc.z <= 0.0 || sc.z >= 1.0) {
                return farSunFallback;
            }
            vec2 uvBorder = min(sc.xy, vec2(1.0) - sc.xy);
            float borderFade = smoothstep(0.004, 0.055, min(uvBorder.x, uvBorder.y));
            float mapFade = distFade * borderFade;

            float invDistort = 1.0 / max(distort, 0.35);
            float softScale = max(0.25, u_HexieLook.y);

            // Distance-adaptive hardware PCF/PCSS with continuous depth bias (zero 36m/72m ring seams!)
            float depthBias = mix(0.00008, 0.00012, clamp(dist / sunFar, 0.0, 1.0));
            if (dist > 72.0) {
                float v = texture(u_HexieShadowMap, vec3(sc.xy, sc.z - depthBias));
                return mix(farSunFallback, v, mapFade);
            }
            if (dist > 36.0) {
                float rad = 0.0013 * invDistort * softScale;
                float v = texture(u_HexieShadowMap, vec3(sc.xy + (rot * HEXIE_DISK4[0]) * rad, sc.z - depthBias))
                        + texture(u_HexieShadowMap, vec3(sc.xy + (rot * HEXIE_DISK4[1]) * rad, sc.z - depthBias))
                        + texture(u_HexieShadowMap, vec3(sc.xy + (rot * HEXIE_DISK4[2]) * rad, sc.z - depthBias));
                return mix(farSunFallback, v * (1.0 / 3.0), mapFade);
            }

            float searchRadius = 0.0024 * invDistort * softScale;
            float blockerSum = 0.0;
            float blockerCount = 0.0;
            float centerD = textureLod(u_HexieShadowDepth, sc.xy, 0.0).r;
            if (centerD < sc.z - depthBias) {
                blockerSum += (sc.z - centerD);
                blockerCount += 1.0;
            }
            for (int i = 1; i < 4; i++) {
                vec2 off = (rot * HEXIE_DISK4[i]) * searchRadius;
                float d = textureLod(u_HexieShadowDepth, sc.xy + off, 0.0).r;
                if (d < sc.z - depthBias) {
                    blockerSum += (sc.z - d);
                    blockerCount += 1.0;
                }
            }
            if (blockerCount < 0.5) return mix(farSunFallback, 1.0, mapFade);

            float avgBlocker = blockerSum / blockerCount;
            float penumbra = clamp(avgBlocker * 0.16, 0.00028, 0.0036) * invDistort * softScale;

            float vis = 0.0;
            for (int i = 0; i < 8; i++) {
                vec2 off = (rot * HEXIE_DISK12[i]) * penumbra;
                vis += texture(u_HexieShadowMap, vec3(sc.xy + off, sc.z - depthBias));
            }
            vis *= (1.0 / 8.0);
            return mix(farSunFallback, vis, mapFade);
        }

        // Legacy-compatible hooks (used by Sable ships & simple receivers)
        float hexieRoofShade(vec3 p, vec3 nrm) { return 1.0; }

        vec3 hexieDirect(vec3 p, vec3 albedo, vec3 nrm) {
            if (hexieEnabled == 0 || u_HexieLampCount <= 0) return vec3(0.0);
            float nLen2 = dot(nrm, nrm);
            if (!(nLen2 > 1e-12)) return vec3(0.0);
            vec3 nn = nrm * inversesqrt(nLen2);
            vec3 fragPos = hexieRotation * p;
            if (dot(nn, -fragPos) < 0.0) nn = -nn;
            float phi = hexieIgn(gl_FragCoord.xy) * 6.2831853;
            float sPhi = sin(phi), cPhi = cos(phi);
            mat2 rot = mat2(cPhi, -sPhi, sPhi, cPhi);
            vec3 linAlb = hexieToLinear(albedo);
            return hexieToSrgb(hexieSoftHighlight(linAlb * hexiePointLights(fragPos, nn, 0.55, 0.0, rot)));
        }

        vec3 hexieDaylight(vec3 p, vec3 albedo, vec3 nrm, float sky) {
            if (hexieEnabled == 0 || sky <= 0.0 || !any(greaterThan(hexieSunColor, vec3(0.0)))) return vec3(0.0);
            float nLen2 = dot(nrm, nrm);
            if (!(nLen2 > 1e-12)) return vec3(0.0);
            vec3 nn = nrm * inversesqrt(nLen2);
            float ndl = dot(nn, hexieSunDir);
            if (ndl <= 0.0) return vec3(0.0);
            float phi = hexieIgn(gl_FragCoord.xy) * 6.2831853;
            float sPhi = sin(phi), cPhi = cos(phi);
            mat2 rot = mat2(cPhi, -sPhi, sPhi, cPhi);
            float sunVis = hexieSampleSunShadow(p, nn, ndl, sky, rot);
            if (sunVis <= 1e-4) return vec3(0.0);
            vec3 linAlb = hexieToLinear(albedo);
            return hexieToSrgb(hexieSoftHighlight(linAlb * hexieSunColor * (ndl * sunVis * sky)));
        }

        /** Exact match to Minecraft {@code ClientLevel.getShade(dir, true)} for unified Vanilla/Sodium/HeXie face shading. */
        float hexieVanillaFaceShade(vec3 n) {
            vec3 an = abs(n);
            if (an.y >= an.x && an.y >= an.z) return n.y >= 0.0 ? 1.0 : 0.5;
            if (an.z >= an.x) return 0.8;
            return 0.6;
        }

        /**
         * Unified Pure-Geometry Crisp Photon-Style Linear PBR Shading (ZERO voxel grids!):
         * - Physically-tinted Sky/Ground Hemisphere Indirect Fill (clear sky-blue shadows + sunlit ground bounce)
         * - High-density Distorted 12-tap PCSS Soft Sun/Moon Shadows + GGX Specular
         * - Analytical Sky-Dome IBL & Clearcoat Reflections (train shells + rain-wet surfaces, sky-masked indoors!)
         * - Exact-Geometry 6-Face Cubemap Shadowed Local Point & Ceiling Lamps
         */
        // === 4-Layer Unified LightingCore Contract: DecodeSurface -> EvaluateMaterial -> LightingCore -> EncodeTarget ===
        struct HexieSurface {
            vec3  pos;
            vec3  albedo;
            float alpha;
            vec3  normal;
            vec3  vanillaLight;
            float sky;
            float emissive;
            float specStrength;
            int   materialKind; // 0 = opaque/cutout, 1 = glass, 2 = water
            vec3  waterTint;
        };

        struct HexieMaterialEval {
            vec3  linAlbedo;
            float roughness;
            float effSpec;
            float wetMask;
        };

        // Layer 2: EvaluateMaterial (unified linear albedo, wetness & roughness)
        HexieMaterialEval hexieEvaluateMaterial(vec3 albedo, vec3 nn, float sky, float specStrength) {
            float wetness = u_HexieWeather.y * u_HexieLook.w;
            float reflScaleSetting = u_HexieLook.z;
            float wetMask = wetness * smoothstep(0.55, 0.92, sky) * smoothstep(0.35, 0.82, nn.y);
            float gloss = smoothstep(0.10, 0.28, specStrength);
            float baseRough = mix(0.68, 0.26, gloss);
            float roughness = mix(baseRough, 0.16, wetMask * 0.85);
            float effSpec = max(specStrength, wetMask * 0.52) * reflScaleSetting;
            vec3 linAlb = hexieToLinear(albedo) * mix(1.0, 0.84, wetMask * mix(1.0, 0.30, gloss));
            return HexieMaterialEval(linAlb, roughness, effSpec, wetMask);
        }

        // Layer 4: EncodeTarget (unified soft highlight shoulder + sRGB output)
        vec3 hexieEncodeTarget(vec3 linColor) {
            return hexieToSrgb(hexieSoftHighlight(linColor));
        }

        // Layer 3: LightingCore (unified linear-space sun PCSS + hemisphere indirect + clustered cubemap point lights + GGX)
        vec3 hexieShadeSurfaceEx(vec3 p, vec3 albedo, vec3 nrm, vec3 vanillaLightRgb, float sky, float specStrength, out float outSunVis) {
            outSunVis = 0.0;
            float nLen2 = dot(nrm, nrm);
            vec3 nn = nLen2 > 1e-12 ? nrm * inversesqrt(nLen2) : vec3(0.0, 1.0, 0.0);
            if (hexieEnabled == 0) {
                return albedo * vanillaLightRgb * hexieVanillaFaceShade(nn);
            }
            vec3 fragPos = hexieRotation * p;

            float rain = u_HexieWeather.x;
            float dayFactor = u_HexieWeather.w;
            HexieMaterialEval mat = hexieEvaluateMaterial(albedo, nn, sky, specStrength);
            float wetMask = mat.wetMask;
            float roughness = mat.roughness;
            float effSpec = mat.effSpec;
            vec3 linAlb = mat.linAlbedo;
            vec3 linBaseLight = hexieToLinear(vanillaLightRgb);
            bool hasSun = any(greaterThan(hexieSunColor, vec3(0.0)));
            bool needRot = (hasSun && sky > 0.01) || (u_HexieLampCount > 0 && u_HexieHasPointAtlas != 0);
            mat2 rot = mat2(1.0, 0.0, 0.0, 1.0);
            if (needRot) {
                float phi = hexieIgn(gl_FragCoord.xy) * 6.2831853;
                float sPhi = sin(phi), cPhi = cos(phi);
                rot = mat2(cPhi, -sPhi, sPhi, cPhi);
            }

            float directionalShade = 0.80 + 0.20 * max(-0.40, nn.y);
            vec3 ambientLight = linBaseLight * directionalShade * u_HexieLook.x;
            if (sky > 0.01) {
                vec3 skyFill = mix(u_HexieSkyHorizon, u_HexieSkyZenith, 0.38);
                float fillLum = max(0.04, dot(skyFill, vec3(0.2126, 0.7152, 0.0722)));
                vec3 normSky = clamp(skyFill / fillLum, vec3(0.55), vec3(1.38));
                vec3 skyTint = mix(vec3(0.76, 0.86, 1.16), normSky, 0.65);
                vec3 sideBounce = mix(vec3(0.64, 0.74, 0.96), vec3(0.78, 0.84, 0.95), dayFactor) * (1.0 - rain * 0.14);
                vec3 groundBounce = mix(vec3(0.46, 0.52, 0.66), vec3(0.60, 0.64, 0.60), dayFactor) * (1.0 - rain * 0.18);
                float skyScale = mix(0.46, 0.74, dayFactor) * u_HexieLook.x;
                vec3 canopyBounce = mix(linBaseLight, sqrt(max(linBaseLight, vec3(0.0))),
                        0.50 * dayFactor * smoothstep(0.06, 0.52, sky));
                vec3 hemiCol = nn.y >= 0.0
                        ? mix(sideBounce, skyTint, sqrt(clamp(nn.y, 0.0, 1.0)))
                        : mix(sideBounce, groundBounce, clamp(-nn.y, 0.0, 1.0));
                vec3 hemiAmb = canopyBounce * hemiCol * skyScale;
                ambientLight = mix(ambientLight, hemiAmb, sky);
            }
            vec3 linColor = linAlb * ambientLight;

            vec3 viewDir = normalize(-fragPos);
            float ndv = max(1e-4, dot(nn, viewDir));
            float sunVis = 0.0;
            float sunNdl = 0.0;
            if (hasSun && sky > 0.01) {
                sunNdl = max(0.0, dot(nn, hexieSunDir));
                if (sunNdl > 0.0) {
                    sunVis = hexieSampleSunShadow(p, nn, sunNdl, sky, rot);
                    outSunVis = sunVis;
                    if (sunVis > 1e-4) {
                        vec3 sunRad = hexieSunColor * (sunVis * sky);
                        float lowSunLift = smoothstep(0.35, 0.04, hexieSunDir.y) * max(0.0, nn.y) * 0.16;
                        float effNdl = max(sunNdl, lowSunLift);
                        linColor += linAlb * sunRad * effNdl;
                        if (effSpec > 0.001) {
                            float spec = hexieGgxSpec(nn, viewDir, hexieSunDir, roughness, 0.04);
                            linColor += sunRad * (spec * effSpec);
                        }
                    }
                }
            }

            if (effSpec > 0.01 && sky > 0.08) {
                float camDist2 = dot(fragPos, fragPos);
                if (specStrength >= 0.22 || camDist2 < 64.0 * 64.0) {
                    vec3 reflDir = reflect(-viewDir, nn);
                    vec3 envCol = hexieEvalSkyEnv(reflDir, rain);
                    float omv = 1.0 - ndv;
                    float omv2 = omv * omv;
                    float fresnel = 0.03 + (max(1.0 - roughness, 0.04) - 0.03) * (omv2 * omv2 * omv);
                    float reflDistFade = specStrength >= 0.22 ? 1.0 : (1.0 - smoothstep(44.0 * 44.0, 64.0 * 64.0, camDist2));
                    float reflScale = mix(0.14, 0.42, wetMask) * reflDistFade * effSpec * smoothstep(0.08, 0.72, sky);
                    linColor += envCol * (fresnel * reflScale);
                }
            }

            // Skip entire clustered point-light grid lookup on bright sunlit outdoor surfaces where lamps are washed out!
            if (u_HexieLampCount > 0 && u_HexieHasPointAtlas != 0) {
                float dayLum = hasSun ? max(0.0, dot(hexieSunColor, vec3(0.2126, 0.7152, 0.0722)) - 0.35) : 0.0;
                float daylightFlux = dayLum * sky * (0.35 + 1.25 * sunNdl * sunVis);
                float dayAdapt = 1.0 / (1.0 + daylightFlux * 5.0);
                if (dayAdapt > 0.08) {
                    linColor += linAlb * hexiePointLights(fragPos, nn, roughness, effSpec, rot) * dayAdapt;
                }
            }

            return hexieEncodeTarget(linColor);
        }

        vec3 hexieShadeSurface(vec3 p, vec3 albedo, vec3 nrm, vec3 vanillaLightRgb, float sky, float specStrength) {
            float unusedSunVis;
            return hexieShadeSurfaceEx(p, albedo, nrm, vanillaLightRgb, sky, specStrength, unusedSunVis);
        }

        /**
         * Crisp Realistic Glass & Water Shading (reuses sunVis from hexieShadeSurfaceEx — zero duplicate PCSS!)
         */
        vec4 hexieShadeGlass(vec3 p, vec3 albedo, float baseAlpha, vec3 nrm, vec3 vanillaLightRgb, float sky) {
            float nLen2 = dot(nrm, nrm);
            vec3 nn = nLen2 > 1e-12 ? nrm * inversesqrt(nLen2) : vec3(0.0, 1.0, 0.0);
            if (hexieEnabled == 0) {
                return vec4(albedo * vanillaLightRgb * hexieVanillaFaceShade(nn), baseAlpha);
            }
            vec3 fragPos = hexieRotation * p;
            vec3 viewDir = normalize(-fragPos);
            float ndv = max(1e-4, dot(nn, viewDir));
            float rain = u_HexieWeather.x;
            float ign = hexieIgn(gl_FragCoord.xy);

            // Base transmitted tint + capture sunVis (eliminates redundant 2nd sun PCSS!)
            float sunVis = 0.0;
            vec3 baseRgb = hexieToLinear(hexieShadeSurfaceEx(p, albedo, nn, vanillaLightRgb, sky, 0.08, sunVis));
            if (u_HexieLook.z <= 0.001) {
                return vec4(hexieToSrgb(hexieSoftHighlight(baseRgb)), baseAlpha);
            }

            float f0 = 0.045;
            float omv = 1.0 - ndv;
            float omv2 = omv * omv;
            float fresnel = f0 + (1.0 - f0) * (omv2 * omv2 * omv);

            vec3 reflDir = reflect(-viewDir, nn);
            vec3 skyFallback = hexieSampleSkyRefl(reflDir, rain) * smoothstep(0.05, 0.65, sky);
            vec4 ssr = hexieTraceSsr(fragPos, reflDir, ign, false);
            vec3 reflCol = mix(skyFallback, ssr.rgb, ssr.a);

            vec3 sunGlint = vec3(0.0);
            if (sunVis > 1e-4 && sky > 0.05) {
                sunGlint = hexieSunColor * (hexieGgxSpec(nn, viewDir, hexieSunDir, 0.065, 0.05) * sunVis * sky * 0.65);
            }

            float reflWeight = clamp(fresnel * mix(0.55, 1.0, max(sky, ssr.a)), 0.0, 0.85);
            float outAlpha = clamp(baseAlpha + reflWeight * 0.42 + min(0.25, dot(sunGlint, vec3(0.33))), baseAlpha, 0.92);
            vec3 outLin = mix(baseRgb, reflCol, reflWeight) + sunGlint;
            return vec4(hexieToSrgb(hexieSoftHighlight(outLin)), outAlpha);
        }

        // Isotropic 6-direction organic water ripples (golden-angle spaced -> ZERO horizontal washboard stripes!)
        vec2 hexieWaterWaveGrad(vec2 xz, float t) {
            const vec2 d0 = vec2( 0.96,  0.28);
            const vec2 d1 = vec2(-0.42,  0.91);
            const vec2 d2 = vec2(-0.84, -0.54);
            const vec2 d3 = vec2( 0.52, -0.85);
            const vec2 d4 = vec2( 0.24,  0.97);
            const vec2 d5 = vec2(-0.98,  0.19);
            float p0 = dot(xz, d0 * 1.45) + t * 1.15;
            float p1 = dot(xz, d1 * 1.78) - t * 1.02;
            float p2 = dot(xz, d2 * 2.35) + t * 1.48;
            float p3 = dot(xz, d3 * 3.10) - t * 1.85;
            float p4 = dot(xz, d4 * 4.40) + t * 2.30;
            float p5 = dot(xz, d5 * 5.80) - t * 2.75;
            vec2 g = d0 * (cos(p0) * 0.011)
                   + d1 * (cos(p1) * 0.010)
                   + d2 * (cos(p2) * 0.008)
                   + d3 * (cos(p3) * 0.006)
                   + d4 * (cos(p4) * 0.004)
                   + d5 * (cos(p5) * 0.003);
            return g;
        }

        /**
         * Crystal-Clear Realistic Water Shading (True Vertical-Depth Transparency + Organic Ripples + 96m SSR):
         * - Uses true vertical water column depth (NOT slanted grazing ray distance) so 1-block rice paddies
         *   stay crystal-clear transparent showing submerged beds/plants cleanly!
         * - Isotropic 6-direction organic micro-ripples eliminate both vanilla 16x16 grid & horizontal washboard bands
         * - Full 24+4 SSR with underwater-bed rejection cleanly mirrors stations, trains & blue sky at grazing angles
         */
        vec4 hexieShadeWater(vec3 p, vec3 albedo, float baseAlpha, vec3 nrm, vec3 vanillaLightRgb, float sky, vec3 waterTint) {
            if (hexieEnabled == 0) {
                return vec4(albedo * vanillaLightRgb, baseAlpha);
            }
            float nLen2 = dot(nrm, nrm);
            vec3 nn = nLen2 > 1e-12 ? nrm * inversesqrt(nLen2) : vec3(0.0, 1.0, 0.0);
            vec3 fragPos = hexieRotation * p;
            vec3 viewDir = normalize(-fragPos);
            float camDist = length(fragPos);
            float rain = u_HexieWeather.x;
            float dayFactor = u_HexieWeather.w;
            float ign = hexieIgn(gl_FragCoord.xy);
            float phi = ign * 6.2831853;
            float sPhi = sin(phi), cPhi = cos(phi);
            mat2 rot = mat2(cPhi, -sPhi, sPhi, cPhi);

            // Organic multi-directional ripples, softly damped with distance so horizon reflections stay glassy smooth
            vec2 wxz = fragPos.xz + u_HexieWaterCam.xz;
            float t = u_HexieWaterCam.w;
            float waveFade = (1.0 / (1.0 + camDist * 0.035)) * (1.0 + rain * 0.45);
            vec2 wGrad = hexieWaterWaveGrad(wxz, t) * waveFade;
            vec3 wn = normalize(nn + vec3(-wGrad.x, 0.0, -wGrad.y));
            float ndv = max(0.03, dot(wn, viewDir));

            // Compute TRUE vertical water column depth from pre-translucent opaque depth buffer
            float waterDepth = 1.2;
            if (u_HexieHasSsr != 0) {
                vec4 curClip = u_HexieViewProj * vec4(fragPos, 1.0);
                if (curClip.w > 0.05) {
                    vec2 screenUv = (curClip.xy / curClip.w) * 0.5 + 0.5;
                    if (all(greaterThanEqual(screenUv, vec2(0.002))) && all(lessThanEqual(screenUv, vec2(0.998)))) {
                        float bedDepth = textureLod(u_HexieOpaqueDepth, screenUv, 0.0).r;
                        if (bedDepth < 0.99992) {
                            vec4 bedW = u_HexieInvViewProj * vec4(screenUv * 2.0 - 1.0, bedDepth * 2.0 - 1.0, 1.0);
                            if (abs(bedW.w) > 1e-5) {
                                vec3 bedPos = bedW.xyz / bedW.w;
                                float vDepth = fragPos.y - bedPos.y;
                                float rayDist = length(bedPos - fragPos);
                                if (vDepth >= 0.0 && vDepth < 48.0 && rayDist < 64.0) {
                                    // Gentle optical depth based on true vertical depth (shallow 1m paddy stays clear even at grazing angles!)
                                    waterDepth = mix(vDepth, min(rayDist, vDepth * 2.0), 0.25);
                                }
                            }
                        }
                    }
                }
            }

            // Clear translucent aqua-blue water volume scattering (never muddy opaque grey!)
            vec3 biomeLin = hexieToLinear(clamp(waterTint, vec3(0.14), vec3(1.0)));
            vec3 waterColor = mix(vec3(0.06, 0.22, 0.28), biomeLin * vec3(0.24, 0.40, 0.48), 0.60);
            vec3 skyAmb = mix(u_HexieSkyHorizon, u_HexieSkyZenith, 0.40) * mix(0.36, 0.68, dayFactor) * u_HexieLook.x;
            float sunVis = 0.0;
            vec3 sunGlint = vec3(0.0);
            if (any(greaterThan(hexieSunColor, vec3(0.0))) && sky > 0.04) {
                float ndl = max(0.0, dot(wn, hexieSunDir));
                if (ndl > 0.0) {
                    sunVis = hexieSampleSunShadow(p, nn, max(0.05, dot(nn, hexieSunDir)), sky, rot);
                    if (sunVis > 1e-4) {
                        sunGlint = hexieSunColor * (hexieGgxSpec(wn, viewDir, hexieSunDir, 0.045, 0.025) * clamp(sunVis, 0.0, 1.0) * sky * 0.95);
                    }
                }
            }
            vec3 waterLight = skyAmb * max(sky, 0.20) + hexieSunColor * (sunVis * sky * 0.36)
                    + hexieToLinear(vanillaLightRgb) * 0.14;
            vec3 waterScatter = waterColor * waterLight;

            // Physical water Fresnel (f0 = 0.032: crystal-clear looking down, crisp complete mirror reflections at grazing angles)
            float f0 = 0.032;
            float omv = 1.0 - ndv;
            float omv2 = omv * omv;
            float fresnel = f0 + (1.0 - f0) * (omv2 * omv2);

            vec3 reflCol = vec3(0.0);
            float reflWeight = 0.0;
            if (u_HexieLook.z > 0.001) {
                float flatNdv = max(0.0, dot(nn, viewDir));
                float reflRipple = mix(0.42, 0.85, smoothstep(0.05, 0.45, flatNdv));
                vec3 reflN = normalize(nn + vec3(-wGrad.x, 0.0, -wGrad.y) * reflRipple);
                vec3 reflDir = reflect(-viewDir, reflN);
                if (reflDir.y < 0.006) reflDir = normalize(vec3(reflDir.x, max(0.006, -reflDir.y * 0.12), reflDir.z));
                vec3 skyFallback = hexieSampleSkyRefl(reflDir, rain) * smoothstep(0.05, 0.65, sky);
                vec4 ssr = hexieTraceSsr(fragPos, reflDir, ign, true);
                reflCol = mix(skyFallback, ssr.rgb, ssr.a);
                reflWeight = clamp(fresnel * u_HexieLook.z * 0.90, 0.0, 0.90);
            }

            // Beer-Lambert shallow clarity + exact energy-conserving over-operator for reflections
            float depthAlpha = clamp(1.0 - exp(-waterDepth * 0.22), 0.06, 0.82);
            float glintAmt = min(0.30, dot(sunGlint, vec3(0.33)));
            float outAlpha = clamp(depthAlpha + reflWeight * (1.0 - depthAlpha) + glintAmt, 0.08, 0.96);
            vec3 premulLin = waterScatter * (depthAlpha * (1.0 - reflWeight)) + reflCol * reflWeight + sunGlint;
            vec3 outLin = premulLin / max(outAlpha, 0.05);
            return vec4(hexieToSrgb(hexieSoftHighlight(outLin)), outAlpha);
        }
        """;

    public static String fragment(String source, String before, String albedo, String normal) {
        int version = source.indexOf('\n');
        if (version < 0 || !source.contains(before) || !source.contains("void main()")) return source;
        return source
                .replace("void main()", "in vec3 hexiePos, hexieTint;\n" + FRAGMENT + "\nvoid main()")
                .replace(before, "\nvec3 hexieAlb=" + albedo + "; vec3 hexieNrm=" + normal + ";\n"
                        + "color.rgb += hexieDirect(hexiePos, hexieAlb, hexieNrm);\n"
                        + "color.rgb += hexieDaylight(hexiePos, hexieAlb, hexieNrm, 1.0);\n" + before);
    }
}
