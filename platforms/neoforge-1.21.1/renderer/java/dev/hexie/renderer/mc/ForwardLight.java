package dev.hexie.renderer.mc;

import dev.hexie.renderer.*;
import java.util.*;
import org.joml.Matrix4f;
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

    private static final float[] IDENTITY_MATRIX = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private static final float[] IDENTITY_ROTATION = {1,0,0, 0,1,0, 0,0,1};
    private static final float[] sunMatrix = IDENTITY_MATRIX.clone();
    private static final float[] viewProjMatrix = IDENTITY_MATRIX.clone();
    private static final float[] invViewProjMatrix = IDENTITY_MATRIX.clone();
    private static float waterCamX, waterCamY, waterCamZ, waterTimeSec;
    private static float ssrProjM22 = -1.0001f, ssrProjM32 = -0.1f, ssrInvW = 1f / 1920f, ssrInvH = 1f / 1080f;
    private static Vec shadowOrigin = Vec.ZERO;
    private static Vec relativeGridOrigin = Vec.ZERO;
    private static float sunShadowRange = 128.0f;
    private static Sun sun = Sun.OFF;
    private static Atmosphere atmosphere = Atmosphere.DEFAULT;
    private static int activePointLampCount;
    private static List<Lamp> fallbackEntityLamps = List.of();
    private static int reportedLights, reportedFaces;

    private static final Map<Integer, ProgramLayout> PROGRAM_CACHE = new HashMap<>();
    private static int hotProgramId;
    private static ProgramLayout hotProgramMeta;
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
        for (ProgramLayout layout : PROGRAM_CACHE.values()) {
            if (layout.enabled >= 0 && !layout.inactive) return true;
        }
        return false;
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
        clearSsrSnapshot();
        sun = Sun.OFF;
        atmosphere = Atmosphere.DEFAULT;
        activePointLampCount = 0;
        fallbackEntityLamps = List.of();
        reportedLights = reportedFaces = 0;
    }

    /** Releases compare/raw sampler bindings on dedicated units 4/5/7 once per frame after world rendering. */
    public static void endFrameSamplers() {
        boundUnitsFrameSeq = Long.MIN_VALUE;
        boundUnitsSsrSeq = Long.MIN_VALUE;
        if (!samplersBoundActive) return;
        samplersBoundActive = false;
        if (supportsGpuForward()) {
            glBindSampler(UNIT_SHADOW_CMP, 0);
            glBindSampler(UNIT_SHADOW_RAW, 0);
            glBindSampler(UNIT_POINT_ATLAS, 0);
        }
    }

    public static void clearSsrSnapshot() {
        if (ssrReady) {
            ssrReady = false;
            waterCamX = waterCamY = waterCamZ = waterTimeSec = 0f;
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
        if (colorTex == 0 || depthTex == 0 || !finiteMatrix(viewProj16)) {
            clearSsrSnapshot();
            return;
        }
        // The short overload supplies only the forward transform. Its inverse must describe this same frame.
        if (invViewProj16 == null) {
            invViewProj16 = new Matrix4f().set(viewProj16).invert().get(invViewProjMatrix);
        }
        if (!finiteMatrix(invViewProj16)) {
            clearSsrSnapshot();
            return;
        }
        if (invViewProj16 != invViewProjMatrix) System.arraycopy(invViewProj16, 0, invViewProjMatrix, 0, 16);
        opaqueColorTex = colorTex;
        opaqueDepthTex = depthTex;
        System.arraycopy(viewProj16, 0, viewProjMatrix, 0, 16);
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
    }

    private static boolean finiteMatrix(float[] values) {
        if (values == null || values.length != 16) return false;
        for (float value : values) {
            if (!Float.isFinite(value)) return false;
        }
        return true;
    }

    public static Sun currentSun() { return sun; }
    public static Atmosphere currentAtmosphere() { return atmosphere; }

    public static void dispose() {
        clear();
        invalidatePrograms();
    }

    public static void invalidatePrograms() {
        PROGRAM_CACHE.clear();
        hotProgramId = 0;
        hotProgramMeta = null;
    }

    /** Publishes the current frame's Exact-Geometry Sun Shadow Map + 512-Lamp Clustered Point-Light Cubemap Atlas. */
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
        // Keep sky shading active at twilight, even without shadows or local lamps.
        active = true;
        publishedFrameSeq++;
        sun = daylight != null ? daylight : Sun.OFF;
        Atmosphere next = atmo != null ? atmo : Atmosphere.DEFAULT;
        if (atmosphere.ssrEnabled() != next.ssrEnabled()) ssrPublishSeq++;
        atmosphere = next;
        shadowDepthTex = hasSun ? shadowTex : 0;
        shadowCompareSampler = compareSampler;
        shadowRawSampler = rawSampler;
        System.arraycopy(finiteMatrix(sunMat) ? sunMat : IDENTITY_MATRIX, 0, sunMatrix, 0, 16);
        sunShadowRange = Math.max(16.0f, sunRange);
        shadowOrigin = shadowOrig != null ? shadowOrig : Vec.ZERO;
        pointAtlasTex = hasPoints ? ptAtlasTex : 0;
        pointCompareSampler = ptCompareSampler;
        lampDataTex = hasPoints ? dataTex : 0;
        lightGridTex = hasPoints ? gridTex : 0;
        relativeGridOrigin = (gridOrig != null ? gridOrig : Vec.ZERO).minus(shadowOrigin);
        activePointLampCount = hasPoints ? Math.min(pointCount, MAX_POINT_LAMPS) : 0;
        fallbackEntityLamps = allLampsForEntityFallback != null ? allLampsForEntityFallback : List.of();
        reportedLights = Math.max(activePointLampCount, fallbackEntityLamps.size());
        reportedFaces = casterFaceCount;
    }

    public static int publishedLamps() { return reportedLights; }
    public static int publishedTriangles() { return reportedFaces; }
    public static int usedRays() { return active ? (shadowDepthTex != 0 ? 18 : 0) + activePointLampCount * 4 : 0; }

    /** Zero-allocation entity block-light query used by EntityLightMixin. */
    public static int blockLightAt(double cx, double cy, double cz) {
        var lamps = fallbackEntityLamps;
        int n = lamps.size();
        if (n == 0) return 0;
        int best = 0;
        for (int i = 0; i < n; i++) {
            var lamp = lamps.get(i);
            double r = lamp.source().radius();
            Vec p = lamp.position();
            double dx = cx - p.x(), dy = cy - p.y(), dz = cz - p.z();
            double d2 = dx * dx + dy * dy + dz * dz;
            if (d2 >= r * r) continue;
            int level = (int) Math.round(r - Math.sqrt(d2));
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
        drawWithProgram(0, camera, rotation, packedNormal, receiverMask, original);
    }

    /** Zero-glGetInteger fast path when the caller already knows the currently bound OpenGL program ID. */
    public static void drawWithProgram(int knownProgram, Vec camera, float[] rotation, boolean packedNormal, int receiverMask, Runnable original) {
        drawWithProgram(knownProgram, camera.x(), camera.y(), camera.z(), rotation, packedNormal, false, receiverMask, original);
    }

    /** Zero-allocation, zero-glGetInteger fast path for Sodium terrain batches. */
    public static void drawWithProgram(int knownProgram, double camX, double camY, double camZ,
                                       float[] rotation, boolean packedNormal, int receiverMask, Runnable original) {
        drawWithProgram(knownProgram, camX, camY, camZ, rotation, packedNormal, false, receiverMask, original);
    }

    /** Zero-allocation, zero-glGetInteger fast path for Sodium terrain batches with explicit translucent pass flag. */
    public static void drawWithProgram(int knownProgram, double camX, double camY, double camZ,
                                       float[] rotation, boolean packedNormal, boolean translucentPass,
                                       int receiverMask, Runnable original) {
        long start = receiverMask == TARGET_WORLD ? System.nanoTime() : 0;
        try {
            drawReceiver(knownProgram, camX, camY, camZ, rotation, packedNormal, translucentPass, original);
        } finally {
            if (receiverMask == TARGET_WORLD) ClientRenderState.timings.terrainDrawNs += System.nanoTime() - start;
        }
    }

    private static ProgramLayout programMeta(int program) {
        if (program != hotProgramId) {
            hotProgramMeta = PROGRAM_CACHE.computeIfAbsent(program, ProgramLayout::new);
            hotProgramId = program;
        }
        return hotProgramMeta;
    }

    private static void drawReceiver(int knownProgram, double cx, double cy, double cz, float[] rotation,
                                     boolean packedNormal, boolean translucentPass, Runnable original) {
        if (!supportsGpuForward()) {
            original.run();
            return;
        }
        int program = knownProgram > 0 ? knownProgram : glGetInteger(GL_CURRENT_PROGRAM);
        ProgramLayout layout = program == 0 ? null : programMeta(program);
        if (layout == null || layout.enabled < 0) {
            original.run();
            return;
        }

        layout.bindSamplers();
        if (!active || ClientRenderState.demo == null || ClientRenderState.engine().route().tier() != RenderSettings.Tier.FULL) {
            layout.disable();
            original.run();
            return;
        }

        boolean reflections = ssrReady && atmosphere.ssrEnabled();
        bindTextures(reflections);
        layout.uploadLighting();
        layout.uploadReflection(reflections);
        layout.uploadCamera(cx, cy, cz, rotation, packedNormal, translucentPass);
        layout.inactive = false;
        glUniform1i(layout.enabled, 1);
        try {
            original.run();
        } finally {
            // The original draw may bind another program.
            glProgramUniform1i(program, layout.enabled, 0);
        }
    }

    // Unit bindings belong to the context. Uniform locations and values belong to each program.
    private static void bindTextures(boolean reflections) {
        if (boundUnitsFrameSeq != publishedFrameSeq) {
            if (shadowDepthTex != 0) {
                glBindTextureUnit(UNIT_SHADOW_CMP, shadowDepthTex);
                glBindSampler(UNIT_SHADOW_CMP, shadowCompareSampler);
                glBindTextureUnit(UNIT_SHADOW_RAW, shadowDepthTex);
                glBindSampler(UNIT_SHADOW_RAW, shadowRawSampler);
                samplersBoundActive = true;
            }
            if (activePointLampCount > 0) {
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
        if (boundUnitsSsrSeq != ssrPublishSeq) {
            if (reflections) {
                glBindTextureUnit(UNIT_OPAQUE_COLOR, opaqueColorTex);
                glBindSampler(UNIT_OPAQUE_COLOR, 0);
                glBindTextureUnit(UNIT_OPAQUE_DEPTH, opaqueDepthTex);
                glBindSampler(UNIT_OPAQUE_DEPTH, 0);
            }
            boundUnitsSsrSeq = ssrPublishSeq;
        }
    }

    private static final class ProgramLayout {
        final int program;
        final int enabled, sunDir, sunColor, sunMat, sunRange, shadowCamOff, gridOffset,
                hasShadow, hasPointAtlas, rotation, hasNormal, translucentPass,
                shadowMap, shadowDepth, pointAtlas, lampData, lightGrid, lampCount,
                skyZenith, skyHorizon, weather, lookParams, viewProj, invViewProj, projZ, waterCam, hasSsr, opaqueColor, opaqueDepth;
        boolean samplersBound, inactive;
        long lastLightingSeq = Long.MIN_VALUE;
        long lastSsrSeq = Long.MIN_VALUE;
        double lastCamX = Double.NaN, lastCamY = Double.NaN, lastCamZ = Double.NaN;
        boolean identityRotation;
        int lastPackedNormal = -1;
        int lastTranslucentPass = -1;

        ProgramLayout(int program) {
            this.program = program;
            enabled = glGetUniformLocation(program, "hexieEnabled");
            sunDir = location("hexieSunDir");
            sunColor = location("hexieSunColor");
            sunMat = location("u_HexieSunMat");
            sunRange = location("u_HexieSunRange");
            shadowCamOff = location("u_HexieShadowCamOff");
            gridOffset = location("u_HexieGridOrigin");
            hasShadow = location("u_HexieHasShadow");
            hasPointAtlas = location("u_HexieHasPointAtlas");
            rotation = location("hexieRotation");
            hasNormal = location("hexieHasNormal");
            translucentPass = location("hexieTranslucentPass");
            shadowMap = location("u_HexieShadowMap");
            shadowDepth = location("u_HexieShadowDepth");
            pointAtlas = location("u_HexiePointAtlas");
            lampData = location("u_HexieLampData");
            lightGrid = location("u_HexieLightGrid");
            lampCount = location("u_HexieLampCount");
            skyZenith = location("u_HexieSkyZenith");
            skyHorizon = location("u_HexieSkyHorizon");
            weather = location("u_HexieWeather");
            lookParams = location("u_HexieLook");
            viewProj = location("u_HexieViewProj");
            invViewProj = location("u_HexieInvViewProj");
            projZ = location("u_HexieProjZ");
            waterCam = location("u_HexieWaterCam");
            hasSsr = location("u_HexieHasSsr");
            opaqueColor = location("u_HexieOpaqueColor");
            opaqueDepth = location("u_HexieOpaqueDepth");
        }

        private int location(String name) {
            return enabled < 0 ? -1 : glGetUniformLocation(program, name);
        }

        // Shadow and integer samplers must have distinct units from first use, even when lighting is disabled.
        void bindSamplers() {
            if (samplersBound) return;
            if (shadowMap >= 0) glUniform1i(shadowMap, UNIT_SHADOW_CMP);
            if (shadowDepth >= 0) glUniform1i(shadowDepth, UNIT_SHADOW_RAW);
            if (pointAtlas >= 0) glUniform1i(pointAtlas, UNIT_POINT_ATLAS);
            if (lampData >= 0) glUniform1i(lampData, UNIT_LAMP_DATA);
            if (lightGrid >= 0) glUniform1i(lightGrid, UNIT_LIGHT_GRID);
            if (opaqueColor >= 0) glUniform1i(opaqueColor, UNIT_OPAQUE_COLOR);
            if (opaqueDepth >= 0) glUniform1i(opaqueDepth, UNIT_OPAQUE_DEPTH);
            samplersBound = true;
        }

        void disable() {
            if (inactive) return;
            if (hasSsr >= 0) glUniform1i(hasSsr, 0);
            glUniform1i(enabled, 0);
            lastSsrSeq = Long.MIN_VALUE;
            inactive = true;
        }

        void uploadLighting() {
            if (lastLightingSeq == publishedFrameSeq) return;
            if (sunDir >= 0) setVec(sunDir, sun.direction());
            if (sunColor >= 0) setVec(sunColor, sun.color());
            if (sunMat >= 0) glUniformMatrix4fv(sunMat, false, sunMatrix);
            if (sunRange >= 0) glUniform1f(sunRange, sunShadowRange);
            if (gridOffset >= 0) setVec(gridOffset, relativeGridOrigin);
            if (hasShadow >= 0) glUniform1i(hasShadow, shadowDepthTex != 0 ? 1 : 0);
            if (hasPointAtlas >= 0) glUniform1i(hasPointAtlas, activePointLampCount > 0 ? 1 : 0);
            if (lampCount >= 0) glUniform1i(lampCount, activePointLampCount);
            if (skyZenith >= 0) setVec(skyZenith, atmosphere.skyZenith());
            if (skyHorizon >= 0) setVec(skyHorizon, atmosphere.skyHorizon());
            if (weather >= 0) {
                glUniform4f(weather, atmosphere.rain(), atmosphere.wetness(),
                        atmosphere.sunElevation(), atmosphere.dayFactor());
            }
            if (lookParams >= 0) {
                glUniform4f(lookParams, atmosphere.ambientScale(), atmosphere.shadowSoftness(),
                        atmosphere.reflScale(), atmosphere.wetEnabled());
            }
            lastLightingSeq = publishedFrameSeq;
            lastCamX = Double.NaN;
        }

        void uploadReflection(boolean reflections) {
            if (lastSsrSeq == ssrPublishSeq) return;
            if (hasSsr >= 0) glUniform1i(hasSsr, reflections ? 1 : 0);
            if (reflections && viewProj >= 0) glUniformMatrix4fv(viewProj, false, viewProjMatrix);
            if (reflections && invViewProj >= 0) glUniformMatrix4fv(invViewProj, false, invViewProjMatrix);
            if (reflections && projZ >= 0) glUniform4f(projZ, ssrProjM22, ssrProjM32, ssrInvW, ssrInvH);
            if (waterCam >= 0) glUniform4f(waterCam, waterCamX, waterCamY, waterCamZ, waterTimeSec);
            lastSsrSeq = ssrPublishSeq;
        }

        void uploadCamera(double cx, double cy, double cz, float[] orientation, boolean packed, boolean translucent) {
            if (shadowCamOff >= 0 && (cx != lastCamX || cy != lastCamY || cz != lastCamZ)) {
                glUniform3f(shadowCamOff,
                        (float) (cx - shadowOrigin.x()),
                        (float) (cy - shadowOrigin.y()),
                        (float) (cz - shadowOrigin.z()));
                lastCamX = cx; lastCamY = cy; lastCamZ = cz;
            }
            if (rotation >= 0) {
                boolean identity = Arrays.equals(orientation, IDENTITY_ROTATION);
                if (!identity || !identityRotation) glUniformMatrix3fv(rotation, false, orientation);
                identityRotation = identity;
            }
            int normal = packed ? 1 : 0;
            if (hasNormal >= 0 && lastPackedNormal != normal) {
                glUniform1i(hasNormal, normal);
                lastPackedNormal = normal;
            }
            int pass = translucent ? 1 : 0;
            if (translucentPass >= 0 && lastTranslucentPass != pass) {
                glUniform1i(translucentPass, pass);
                lastTranslucentPass = pass;
            }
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

        vec3 hexieToLinear(vec3 c) {
            return pow(max(c, vec3(0.0)), vec3(2.2));
        }

        vec3 hexieToSrgb(vec3 c) {
            return pow(max(c, vec3(0.0)), vec3(1.0 / 2.2));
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
            float F = f0 + (1.0 - f0) * pow(1.0 - vdh, 5.0);
            return min(8.0, (D * gv * gl * F) / max(4.0 * ndv * ndl, 1e-4)) * ndl;
        }

        // Analytical Photon-style physical sky dome for crisp IBL & SSR miss fallback
        vec3 hexieEvalSkyEnv(vec3 dir, float rain) {
            float h = clamp(dir.y, -1.0, 1.0);
            float upT = pow(clamp(h, 0.0, 1.0), 0.52);
            vec3 skyCol = mix(u_HexieSkyHorizon, u_HexieSkyZenith, upT);
            if (any(greaterThan(hexieSunColor, vec3(0.0)))) {
                float sunDot = max(0.0, dot(dir, hexieSunDir));
                float mie = (pow(sunDot, 10.0) * 0.18 + pow(sunDot, 84.0) * 0.55) * (1.0 - rain * 0.82);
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

        // Full-Range Perspective-Correct Screen-Space Ray Marching SSR (56 steps up to 384m + 5 binary refinements,
        // exact meter-space linear depth thickness, viewport slab clipping & underwater-bed rejection!)
        vec4 hexieTraceSsr(vec3 fragPos, vec3 reflDir, float ign, bool waterSurface) {
            if (u_HexieHasSsr == 0) return vec4(0.0);
            const float MAX_DIST = 384.0;
            const int STEPS = 56;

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

            // Clip 2D screen ray cleanly to viewport [0.001, 0.999] so all 56 steps focus on visible geometry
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

            for (int i = 0; i < STEPS; i++) {
                float s = (float(i) + 0.35 + 0.65 * ign) * invSteps;
                if (s > 1.0) s = 1.0;
                vec2 uv = uv0 + uvDelta * s;
                if (any(lessThan(uv, vec2(0.001))) || any(greaterThan(uv, vec2(0.999)))) break;
                float rayZ = 1.0 / max(invZ0 + invZDelta * s, 1e-6);
                float sceneDepth = textureLod(u_HexieOpaqueDepth, uv, 0.0).r;
                if (sceneDepth < 0.99994) {
                    float sceneZ = hexieLinearDepth(sceneDepth);
                    float dz = rayZ - sceneZ;
                    float stepDZ = abs(rayZ - prevRayZ);
                    float maxThick = max(1.1, stepDZ * 1.75 + sceneZ * 0.035);
                    if (dz > 0.0 && dz < maxThick) {
                        float loS = prevS;
                        float hiS = s;
                        vec2 hitUv = uv;
                        float hitDepth = sceneDepth;
                        float hitRayZ = rayZ;
                        float hitSceneZ = sceneZ;
                        for (int b = 0; b < 5; b++) {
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
                        float finalDz = hitRayZ - hitSceneZ;
                        if (hitDepth >= 0.99994 || finalDz > max(1.4, stepDZ * 1.5 + hitSceneZ * 0.035)) {
                            prevS = s;
                            prevRayZ = rayZ;
                            continue;
                        }
                        if (waterSurface) {
                            // Reject hits located below the water plane (submerged riverbed/mud must never reflect on water!)
                            vec4 hitW = u_HexieInvViewProj * vec4(hitUv * 2.0 - 1.0, hitDepth * 2.0 - 1.0, 1.0);
                            if (abs(hitW.w) > 1e-5 && (hitW.y / hitW.w) < fragPos.y - 0.08) {
                                prevS = s;
                                prevRayZ = rayZ;
                                continue;
                            }
                        }
                        vec2 edge = smoothstep(vec2(0.001), vec2(0.035), hitUv)
                                  * smoothstep(vec2(0.999), vec2(0.965), hitUv);
                        float distFade = 1.0 - smoothstep(300.0, MAX_DIST, hitRayZ);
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

            float tilePx = atlasSz.x * (1.0 / 64.0);
            float invTanHalf = tilePx / (tilePx + 4.0);
            float uvPad = 1.8 / tilePx;
            float borderPad = 1.5 / tilePx;
            const float NEAR = 0.14;
            vec2 tileUv = clamp(vec2(u, v) * (0.5 * invTanHalf) + 0.5, vec2(uvPad), vec2(1.0 - uvPad));

            float ndcZ = (farPlane + NEAR) / (farPlane - NEAR) - (2.0 * farPlane * NEAR) / ((farPlane - NEAR) * zAxis);
            float refDepth = clamp(ndcZ * 0.5 + 0.5 - 0.00015, 0.0, 0.9999);

            int tile = slot * 6 + face;
            float col = float(tile % 64);
            float row = float(tile / 64);
            vec2 tileScale = vec2(1.0 / 64.0, 1.0 / 48.0);
            vec2 tileMin = (vec2(col, row) + vec2(borderPad)) * tileScale;
            vec2 tileMax = (vec2(col, row) + vec2(1.0 - borderPad)) * tileScale;
            vec2 baseUv = (vec2(col, row) + tileUv) * tileScale;

            // Distance-adaptive hardware PCF (tight 0.55px radius prevents indoor lamps bleeding across 1-block walls/corners!)
            vec2 pcfRad = vec2(0.55) / atlasSz;
            if (camDist > 32.0) {
                return texture(u_HexiePointAtlas, vec3(clamp(baseUv, tileMin, tileMax), refDepth));
            }
            if (camDist > 16.0) {
                vec2 o0 = (rot * HEXIE_DISK4[1]) * pcfRad;
                vec2 o1 = (rot * HEXIE_DISK4[3]) * pcfRad;
                float vis = texture(u_HexiePointAtlas, vec3(clamp(baseUv + o0, tileMin, tileMax), refDepth))
                          + texture(u_HexiePointAtlas, vec3(clamp(baseUv + o1, tileMin, tileMax), refDepth));
                return vis * 0.5;
            }
            float vis = 0.0;
            for (int i = 0; i < 4; i++) {
                vec2 uv = clamp(baseUv + (rot * HEXIE_DISK4[i]) * pcfRad, tileMin, tileMax);
                vis += texture(u_HexiePointAtlas, vec3(uv, refDepth));
            }
            return vis * 0.25;
        }

        // Clustered 3D-Grid Shadowed Local Point & Ceiling Lamps (512 shadowed lamps across 256x96x256 blocks, O(local)!)
        vec3 hexiePointLights(vec3 fragPos, vec3 nn, float roughness, float specStrength, mat2 rot) {
            if (u_HexieLampCount <= 0 || u_HexieHasPointAtlas == 0) return vec3(0.0);
            float camDist = length(fragPos);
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
                    // Strictly reject back-facing surfaces -> zero light leaks on exterior thin walls, corners, or roofs!
                    if (ndl <= 0.0) continue;

                    float dist = d2 * invD;
                    float q = dist / r;
                    float w = max(0.0, 1.0 - q * q);
                    float window = w * w;
                    float atten = window / (0.72 + 0.14 * d2);
                    vec4 lc = texelFetch(u_HexieLampData, ivec2(li, 1), 0);
                    float maxContrib = atten * (ndl + 0.08 * sqrt(ndl)) * max(lc.r, max(lc.g, lc.b));
                    if (maxContrib < 0.0025) continue;

                    // Distance-adaptive normal bias matching 128px cubemap texel footprint (capped <= 4.8 cm so thin carriage walls never leak!)
                    float tilePx = max(atlasSz.x * (1.0 / 64.0), 64.0);
                    float texelWorld = (2.0 * dist) / tilePx;
                    float nBias = clamp(0.012 + texelWorld * (0.45 + 0.85 * (1.0 - ndl)), 0.012, 0.048);
                    vec3 biasedWorldRel = worldRel + nn * nBias;
                    int slot = int(lc.w + 0.5);
                    float vis = hexieSamplePointShadow(biasedWorldRel - lp.xyz, r, slot, rot, atlasSz, camDist);
                    if (vis > 1e-4) {
                        evalCount++;
                        // Crisp direct lighting + gentle front-facing grazing lift (zero back-face bleed!)
                        vec3 lampRad = lc.rgb * (atten * vis);
                        total += lampRad * (ndl + 0.08 * sqrt(ndl));

                        if (specStrength > 0.001) {
                            float spec = hexieGgxSpec(nn, viewDir, L, roughness, 0.04) * specStrength * 0.45;
                            total += lampRad * spec;
                        }
                        if (evalCount >= 16) { done = true; break; }
                    }
                }
                if (done) break;
            }
            // Luminance-preserving soft saturation prevents dense carriage light strips from blowing out white ceilings/walls!
            float lum = dot(total, vec3(0.2126, 0.7152, 0.0722));
            if (lum > 1e-4) {
                total *= 1.0 / (1.0 + lum * 0.55);
            }
            return total * rangeFade;
        }

        // High-Density Non-Linear Distorted PCSS Soft Sun Shadow (matches GpuShadowMap distortion 0.35 + 0.65*sqrt(r2+0.0025))
        float hexieSampleSunShadow(vec3 p, vec3 nn, float ndl, float sky, mat2 rot) {
            float farSunFallback = smoothstep(0.84, 0.98, sky);
            if (u_HexieHasShadow == 0) return farSunFallback;
            vec3 fragPos = hexieRotation * p;
            float dist = length(fragPos);
            float sunFar = max(u_HexieSunRange, 16.0);
            float distFade = 1.0 - smoothstep(sunFar * 0.78, sunFar * 0.98, dist);
            if (distFade <= 1e-4) return farSunFallback;

            vec3 baseShadowRel = fragPos + u_HexieShadowCamOff;
            vec4 preClip = u_HexieSunMat * vec4(baseShadowRel, 1.0);
            float preDistort = 0.35 + 0.65 * sqrt(dot(preClip.xy, preClip.xy) + 0.0025);
            // Watertight normal-only contact bias: never pushes receiver toward sun through perpendicular walls/corners!
            float slopeBias = (0.008 + 0.016 * (1.0 - ndl)) * mix(0.65, 1.35, preDistort);
            vec3 shadowRel = baseShadowRel + nn * slopeBias;
            vec4 clip = u_HexieSunMat * vec4(shadowRel, 1.0);
            float r2 = dot(clip.xy, clip.xy);
            float distort = 0.35 + 0.65 * sqrt(r2 + 0.0025);
            vec2 distortedXY = clip.xy / distort;
            float zDepth = clip.z * 0.5;
            vec3 sc = vec3(distortedXY * 0.5 + 0.5, zDepth * 0.5 + 0.5);
            // Receiver-plane depth slope d(sc.z)/d(sc.xy) in distorted shadow UV space: prevents PCF/PCSS filter
            // taps on flat sunlit/moonlit ground from self-shadowing across the 42m / 84m distance tiers!
            vec3 dscDx = dFdx(sc);
            vec3 dscDy = dFdy(sc);
            float det = dscDx.x * dscDy.y - dscDx.y * dscDy.x;
            vec2 dzduv = abs(det) > 1e-10
                    ? clamp(vec2(dscDy.y * dscDx.z - dscDx.y * dscDy.z,
                                 dscDx.x * dscDy.z - dscDy.x * dscDx.z) / det,
                            vec2(-1.5), vec2(1.5))
                    : vec2(0.0);
            if (any(lessThan(sc.xy, vec2(0.002))) || any(greaterThan(sc.xy, vec2(0.998))) || sc.z <= 0.0 || sc.z >= 1.0) {
                return farSunFallback;
            }
            // Smoothly fade near the shadow map frustum square border as well as radial distance
            vec2 uvBorder = min(sc.xy, vec2(1.0) - sc.xy);
            float borderFade = smoothstep(0.004, 0.055, min(uvBorder.x, uvBorder.y));
            float mapFade = distFade * borderFade;

            float invDistort = 1.0 / max(distort, 0.35);
            float softScale = max(0.25, u_HexieLook.y);
            // Account for hardware GL_LINEAR 2x2 PCF bilinear footprint (+-0.5 texel) + non-linear box chord-bow
            // so dist > 42m / dist > 84m never self-shadow relative to GL_NEAREST blocker search inside 42m!
            vec2 texelStep = 1.0 / max(vec2(textureSize(u_HexieShadowMap, 0)), vec2(512.0));
            float halfTexelBias = 0.70 * (abs(dzduv.x) * texelStep.x + abs(dzduv.y) * texelStep.y);
            float baseBias = 0.00018 + min(halfTexelBias, 0.00075);

            // Full-quality distance-adaptive PCF/PCSS: 4+12 PCSS near (< 42m), 4-tap PCF mid (42..84m), 2-tap far (> 84m)
            if (dist > 84.0) {
                float rad = 0.0012 * invDistort * softScale;
                vec2 o0 = (rot * HEXIE_DISK4[0]) * rad;
                vec2 o1 = (rot * HEXIE_DISK4[2]) * rad;
                float z0 = sc.z + clamp(dot(o0, dzduv), -0.0045, 0.0) - baseBias;
                float z1 = sc.z + clamp(dot(o1, dzduv), -0.0045, 0.0) - baseBias;
                float v = texture(u_HexieShadowMap, vec3(sc.xy + o0, z0))
                        + texture(u_HexieShadowMap, vec3(sc.xy + o1, z1));
                return mix(farSunFallback, v * 0.5, mapFade);
            }
            if (dist > 42.0) {
                float rad = 0.0014 * invDistort * softScale;
                float v = 0.0;
                for (int i = 0; i < 4; i++) {
                    vec2 off = (rot * HEXIE_DISK4[i]) * rad;
                    float rz = sc.z + clamp(dot(off, dzduv), -0.0045, 0.0) - baseBias;
                    v += texture(u_HexieShadowMap, vec3(sc.xy + off, rz));
                }
                return mix(farSunFallback, v * 0.25, mapFade);
            }

            float searchRadius = 0.0024 * invDistort * softScale;
            float blockerSum = 0.0;
            float blockerCount = 0.0;
            // 4-tap center-inclusive blocker search (center + 3 outer disk taps): exact same 4 fetches as before,
            // while guaranteeing tight block corners never early-out to 1.0!
            float centerD = textureLod(u_HexieShadowDepth, sc.xy, 0.0).r;
            if (centerD < sc.z - baseBias) {
                blockerSum += (sc.z - centerD);
                blockerCount += 1.0;
            }
            for (int i = 1; i < 4; i++) {
                vec2 off = (rot * HEXIE_DISK4[i]) * searchRadius;
                float d = textureLod(u_HexieShadowDepth, sc.xy + off, 0.0).r;
                float rz = sc.z + clamp(dot(off, dzduv), -0.0045, 0.0) - baseBias;
                if (d < rz) {
                    blockerSum += (rz - d);
                    blockerCount += 1.0;
                }
            }
            if (blockerCount < 0.5) return mix(farSunFallback, 1.0, mapFade);

            float avgBlocker = blockerSum / blockerCount;
            float penumbra = clamp(avgBlocker * 0.16, 0.00028, 0.0036) * invDistort * softScale;

            float vis = 0.0;
            for (int i = 0; i < 12; i++) {
                vec2 off = (rot * HEXIE_DISK12[i]) * penumbra;
                float rz = sc.z + clamp(dot(off, dzduv), -0.0045, 0.0) - baseBias;
                vis += texture(u_HexieShadowMap, vec3(sc.xy + off, rz));
            }
            vis *= (1.0 / 12.0);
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

        /**
         * Unified Pure-Geometry Crisp Photon-Style Linear PBR Shading (ZERO voxel grids!):
         * - Physically-tinted Sky/Ground Hemisphere Indirect Fill (clear sky-blue shadows + sunlit ground bounce)
         * - High-density Distorted 12-tap PCSS Soft Sun/Moon Shadows + GGX Specular
         * - Analytical Sky-Dome IBL & Clearcoat Reflections (train shells + rain-wet surfaces, sky-masked indoors!)
         * - Exact-Geometry 6-Face Cubemap Shadowed Local Point & Ceiling Lamps
         */
        vec3 hexieShadeSurface(vec3 p, vec3 albedo, vec3 nrm, vec3 vanillaLightRgb, float sky, float specStrength) {
            float nLen2 = dot(nrm, nrm);
            vec3 nn = nLen2 > 1e-12 ? nrm * inversesqrt(nLen2) : vec3(0.0, 1.0, 0.0);
            vec3 fragPos = hexieRotation * p;
            if (dot(nn, -fragPos) < 0.0) nn = -nn;
            if (hexieEnabled == 0) {
                return albedo * vanillaLightRgb;
            }

            float rain = u_HexieWeather.x;
            float wetness = u_HexieWeather.y * u_HexieLook.w;
            float dayFactor = u_HexieWeather.w;
            float reflScaleSetting = u_HexieLook.z;
            float wetMask = wetness * smoothstep(0.55, 0.92, sky) * smoothstep(0.35, 0.82, nn.y);

            // Adaptive surface roughness: glossy clearcoat for train shells/metals, crisp matte for dry terrain, sleek wet sheen in rain
            float baseRough = specStrength >= 0.22 ? 0.26 : 0.72;
            float roughness = mix(baseRough, 0.16, wetMask * 0.85);
            float effSpec = max(specStrength, wetMask * 0.52) * reflScaleSetting;

            // Wet darkening on porous outdoor surfaces (physically lowers diffuse albedo when rain-soaked!)
            vec3 linAlb = hexieToLinear(albedo) * mix(1.0, 0.80, wetMask * (specStrength < 0.22 ? 1.0 : 0.25));
            vec3 linBaseLight = hexieToLinear(vanillaLightRgb);
            float ign = hexieIgn(gl_FragCoord.xy);
            float phi = ign * 6.2831853;
            float sPhi = sin(phi), cPhi = cos(phi);
            mat2 rot = mat2(cPhi, -sPhi, sPhi, cPhi);

            // 1. Airy Luminous Sky / Ground Hemisphere Ambient (luminance-normalized across day -> dusk -> night so
            // Minecraft's lightmap isn't double-darkened at night, keeping smooth blue moonlight & warm twilight!)
            bool hasSun = any(greaterThan(hexieSunColor, vec3(0.0)));
            float directionalShade = 0.80 + 0.20 * max(-0.40, nn.y);
            vec3 ambientLight = linBaseLight * directionalShade * u_HexieLook.x;
            if (sky > 0.01) {
                vec3 skyFill = mix(u_HexieSkyHorizon, u_HexieSkyZenith, 0.38);
                float fillLum = max(0.04, dot(skyFill, vec3(0.2126, 0.7152, 0.0722)));
                vec3 normSky = clamp(skyFill / fillLum, vec3(0.55), vec3(1.38));
                vec3 skyTint = mix(vec3(0.76, 0.86, 1.16), normSky, 0.65);
                vec3 sideBounce = mix(vec3(0.64, 0.74, 0.96), vec3(0.78, 0.84, 0.95), dayFactor) * (1.0 - rain * 0.14);
                vec3 groundBounce = mix(vec3(0.46, 0.52, 0.66), vec3(0.60, 0.64, 0.60), dayFactor) * (1.0 - rain * 0.18);
                // Luminous sky-hemisphere indirect bounce prevents shadowed embankments & wide canopies from crushing black
                float skyScale = mix(0.46, 0.74, dayFactor) * (1.0 + rain * 0.18) * u_HexieLook.x;
                vec3 canopyBounce = mix(linBaseLight, pow(max(linBaseLight, vec3(0.0)), vec3(0.62)),
                        0.56 * dayFactor * smoothstep(0.06, 0.52, sky));
                vec3 hemiCol = nn.y >= 0.0
                        ? mix(sideBounce, skyTint, pow(clamp(nn.y, 0.0, 1.0), 0.70))
                        : mix(sideBounce, groundBounce, clamp(-nn.y, 0.0, 1.0));
                vec3 hemiAmb = canopyBounce * hemiCol * skyScale;
                ambientLight = mix(ambientLight, hemiAmb, sky);
            }
            vec3 linColor = linAlb * ambientLight;

            // 2. Direct Sunlight / Moonlight with High-Density 12-tap PCSS Soft Shadows + GGX Specular
            vec3 viewDir = normalize(-fragPos);
            float ndv = max(1e-4, dot(nn, viewDir));
            float sunVis = 0.0;
            float sunNdl = 0.0;
            if (hasSun && sky > 0.01) {
                sunNdl = max(0.0, dot(nn, hexieSunDir));
                if (sunNdl > 0.0) {
                    sunVis = hexieSampleSunShadow(p, nn, sunNdl, sky, rot);
                    if (sunVis > 1e-4) {
                        vec3 sunRad = hexieSunColor * (sunVis * sky);
                        // Subtle grazing micro-roughness lift on sunlit upward ground/grass so low golden-hour sun warms fields cleanly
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

            // 3. Analytical Photon Sky-Dome IBL & Clearcoat Reflection (strictly masked by sky visibility indoors!)
            if (effSpec > 0.01 && sky > 0.08) {
                float camDist2 = dot(fragPos, fragPos);
                if (specStrength >= 0.22 || camDist2 < 72.0 * 72.0) {
                    vec3 reflDir = reflect(-viewDir, nn);
                    vec3 envCol = hexieEvalSkyEnv(reflDir, rain);
                    float omv = 1.0 - ndv;
                    float omv2 = omv * omv;
                    float fresnel = 0.03 + (max(1.0 - roughness, 0.04) - 0.03) * (omv2 * omv2 * omv);
                    float wetFade = specStrength >= 0.22 ? 1.0 : (1.0 - smoothstep(52.0 * 52.0, 72.0 * 72.0, camDist2));
                    float reflScale = mix(0.14, 0.42, wetMask * wetFade) * effSpec * smoothstep(0.08, 0.72, sky);
                    linColor += envCol * (fresnel * reflScale);
                }
            }

            // 4. Exact-Geometry Cubemap-Shadowed Local Point & Ceiling Lamps
            float dayLum = hasSun ? max(0.0, dot(hexieSunColor, vec3(0.2126, 0.7152, 0.0722)) - 0.35) : 0.0;
            float daylightFlux = dayLum * sky * (0.35 + 1.25 * sunNdl * sunVis);
            float dayAdapt = 1.0 / (1.0 + daylightFlux * 5.0);
            linColor += linAlb * hexiePointLights(fragPos, nn, roughness, effSpec, rot) * dayAdapt;

            return hexieToSrgb(hexieSoftHighlight(linColor));
        }

        /**
         * Crisp Realistic Glass & Water Shading (Carriage Windows, Parametric Windows, Sodium Water/Glass):
         * - Crystal-clear head-on transparency so train interiors & riverbeds remain sharply readable
         * - Real-time Screen-Space Reflection (SSR) of stations, trains, buildings & terrain + Photon Sky-Dome fallback
         * - Physical Schlick Fresnel + sharp shadowed GGX Sun Glint
         */
        vec4 hexieShadeGlass(vec3 p, vec3 albedo, float baseAlpha, vec3 nrm, vec3 vanillaLightRgb, float sky) {
            if (hexieEnabled == 0) {
                return vec4(albedo * vanillaLightRgb, baseAlpha);
            }
            float nLen2 = dot(nrm, nrm);
            vec3 nn = nLen2 > 1e-12 ? nrm * inversesqrt(nLen2) : vec3(0.0, 1.0, 0.0);
            vec3 fragPos = hexieRotation * p;
            if (dot(nn, -fragPos) < 0.0) nn = -nn;
            vec3 viewDir = normalize(-fragPos);
            float ndv = max(1e-4, dot(nn, viewDir));
            float rain = u_HexieWeather.x;
            float ign = hexieIgn(gl_FragCoord.xy);
            float phi = ign * 6.2831853;
            float sPhi = sin(phi), cPhi = cos(phi);
            mat2 rot = mat2(cPhi, -sPhi, sPhi, cPhi);

            // Base transmitted tint
            vec3 baseRgb = hexieToLinear(hexieShadeSurface(p, albedo, nn, vanillaLightRgb, sky, 0.08));
            if (u_HexieLook.z <= 0.001) {
                return vec4(hexieToSrgb(hexieSoftHighlight(baseRgb)), baseAlpha);
            }

            // Physical dielectric glass/water Fresnel (clear head-on, reflective at grazing angles)
            float f0 = 0.045;
            float fresnel = f0 + (1.0 - f0) * pow(1.0 - ndv, 5.0);

            vec3 reflDir = reflect(-viewDir, nn);
            vec3 skyFallback = hexieSampleSkyRefl(reflDir, rain) * smoothstep(0.05, 0.65, sky);
            vec4 ssr = hexieTraceSsr(fragPos, reflDir, ign, false);
            vec3 reflCol = mix(skyFallback, ssr.rgb, ssr.a);

            // Crisp low-roughness GGX sun specular glint on glass/water
            vec3 sunGlint = vec3(0.0);
            if (any(greaterThan(hexieSunColor, vec3(0.0))) && sky > 0.05) {
                float ndl = max(0.0, dot(nn, hexieSunDir));
                if (ndl > 0.0) {
                    float vis = hexieSampleSunShadow(p, nn, ndl, sky, rot);
                    if (vis > 1e-4) {
                        sunGlint = hexieSunColor * (hexieGgxSpec(nn, viewDir, hexieSunDir, 0.065, 0.05) * vis * sky * 0.65);
                    }
                }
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
            if (dot(nn, -fragPos) < 0.0) nn = -nn;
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
