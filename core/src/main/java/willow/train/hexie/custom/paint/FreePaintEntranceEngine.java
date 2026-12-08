package willow.train.hexie.custom.paint;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Pure-Java 17 full-fidelity 3D entrance animation engine for Free Paint Panel (随心涂·面板)
 * and Free Paint Roof (随心涂·车棚).
 *
 * <p>100% verbatim port of original {@code FreePaintEntranceAnimator}: preserves ALL 6 exact original
 * {@link Style} enum names, localization keys, durations, mesh/GUI deformers, 8-star magic circle
 * gizmo emission, 28 world + 3 GUI bursts (36 + 32 + 38 = 106) ender portal particles, all 9 SFX cues,
 * and the {@value #GENIE_TRIGGER_PROGRESS} Genie handoff trigger strictly on top of {@code :core}
 * {@link Mat4} and API-6 Channel D ({@link Viewport3DRequest}) + Channel E ({@link GizmoOverlaySubmission}).</p>
 *
 * <ol>
 *   <li>{@link Style#SPIN_FLY_IN} ({@code 0.78s}) — exact world-vertex morph + Bezier swoop + 360° spin</li>
 *   <li>{@link Style#TWIST_PRETZEL} ({@code 0.92s}) — 14×14 panel / 10×4 roof 540° helical twist + waist pinch + elastic snap</li>
 *   <li>{@link Style#TOUHOU_SHIKIGAMI} ({@code 0.96s}) — 6 translucent golden-cyan spiral afterimages + 32-segment dual-ring &amp; dual-square 8-point magic circle</li>
 *   <li>{@link Style#CORNER_STEP_IN} ({@code 0.96s}) — 4 staggered exact world-projected corners stepping sequentially with hops &amp; wood-tap beats</li>
 *   <li>{@link Style#VANISH_AND_CRASH_IN} ({@code 1.06s}) — squash-vanish at world block, pause, then random-edge tumble crash &amp; multi-bounce landing</li>
 *   <li>{@link Style#ENDERMAN_TELEPORT} ({@code 0.94s}) — 28 world {@code PORTAL} particles + 106 3-burst GUI portal particles + jitter warp-in</li>
 * </ol>
 */
public final class FreePaintEntranceEngine {
    /** Exact progress threshold at which the Mac OS X Aqua Genie window opens to catch the arriving panel/roof. */
    public static final float GENIE_TRIGGER_PROGRESS = 0.72f;

    /** World particle identifier emitted on {@link Style#ENDERMAN_TELEPORT} start. */
    public static final String PARTICLE_PORTAL = "minecraft:portal";
    public static final int WORLD_PORTAL_PARTICLE_COUNT = 28;
    public static final int GUI_BURST1_DEPARTURE_COUNT = 36;
    public static final int GUI_BURST2_SWIRL_COUNT = 32;
    public static final int GUI_BURST3_ARRIVAL_COUNT = 38;
    public static final int TOTAL_GUI_PORTAL_PARTICLES =
            GUI_BURST1_DEPARTURE_COUNT + GUI_BURST2_SWIRL_COUNT + GUI_BURST3_ARRIVAL_COUNT;

    public static final long GROUP_ENTRANCE_BASE = 0x4650454E_00000001L;

    /** Exact 6 original Free Paint entrance styles, localization keys, and durations (seconds). */
    public enum Style {
        SPIN_FLY_IN("gui.hexie.free_paint.entrance.spin", 0.78),
        TWIST_PRETZEL("gui.hexie.free_paint.entrance.twist", 0.92),
        TOUHOU_SHIKIGAMI("gui.hexie.free_paint.entrance.shikigami", 0.96),
        CORNER_STEP_IN("gui.hexie.free_paint.entrance.corner_step", 0.96),
        VANISH_AND_CRASH_IN("gui.hexie.free_paint.entrance.crash", 1.06),
        ENDERMAN_TELEPORT("gui.hexie.free_paint.entrance.enderman", 0.94);

        private final String langKey;
        private final double durationSec;

        Style(String langKey, double durationSec) {
            this.langKey = langKey;
            this.durationSec = durationSec;
        }

        public String langKey() { return langKey; }
        public String translationKey() { return langKey; }
        public double durationSec() { return durationSec; }
    }

    /** All 9 exact vanilla UI sound cues triggered across the 6 entrance styles. */
    public enum SfxKind {
        PLAYER_ATTACK_SWEEP("minecraft:entity.player.attack.sweep"),
        WOOL_PLACE("minecraft:block.wool.place"),
        SLIME_JUMP_SMALL("minecraft:entity.slime.jump_small"),
        AMETHYST_BLOCK_CHIME("minecraft:block.amethyst_block.chime"),
        EXPERIENCE_ORB_PICKUP("minecraft:entity.experience_orb.pickup"),
        WOODEN_BUTTON_CLICK_ON("minecraft:block.wooden_button.click_on"),
        CHICKEN_EGG("minecraft:entity.chicken.egg"),
        PLAYER_SMALL_FALL("minecraft:entity.player.small_fall"),
        ENDERMAN_TELEPORT("minecraft:entity.enderman.teleport");

        private final String soundId;

        SfxKind(String soundId) {
            this.soundId = soundId;
        }

        public String soundId() { return soundId; }
    }

    /** Pure-Java UI sound cue dispatched by the thin client shell. */
    public record SoundCue(SfxKind kind, String soundKey, float pitch, float volume) {
        public SoundCue(SfxKind kind, float pitch, float volume) {
            this(Objects.requireNonNull(kind, "kind"), kind.soundId(), pitch, volume);
        }
    }

    /** Pure-Java world-space particle cue dispatched by the thin client shell (28 portal particles on Enderman teleport). */
    public record WorldParticleCue(String particleKind, double x, double y, double z,
                                   double vx, double vy, double vz) {}

    /** Camera Euler angles snapshot for computing the clicked block's initial visual yaw/pitch. */
    public record CameraAngles(float camXRotDeg, float camYRotDeg, boolean valid) {
        public static final CameraAngles NONE = new CameraAngles(0.0f, 0.0f, false);

        public static CameraAngles of(float camXRotDeg, float camYRotDeg) {
            if (!Float.isFinite(camXRotDeg) || !Float.isFinite(camYRotDeg)) return NONE;
            return new CameraAngles(camXRotDeg, camYRotDeg, true);
        }
    }

    /**
     * Pure-Java frame evaluation result emitted to the thin client shell:
     * contains the ready-to-render API-6 Channel D {@link Viewport3DRequest} (or {@code null} when
     * vanished during pause phase), raw triangles/gizmos, triggered SFX cues, world particle cues,
     * frame progress, active flag, and Genie trigger decision ({@code progress >= 0.72f}).
     */
    public record FrameOutput(
            Viewport3DRequest viewportRequest,
            List<ProceduralMeshSpec.Tri> triangles,
            List<GizmoOverlaySubmission.GizmoPrimitive> gizmos,
            List<SoundCue> sounds,
            List<WorldParticleCue> worldParticles,
            float progress,
            boolean active,
            boolean shouldTriggerGenie
    ) {
        public FrameOutput {
            triangles = triangles == null ? List.of() : List.copyOf(triangles);
            gizmos = gizmos == null ? List.of() : List.copyOf(gizmos);
            sounds = sounds == null ? List.of() : List.copyOf(sounds);
            worldParticles = worldParticles == null ? List.of() : List.copyOf(worldParticles);
        }

        public boolean hasVisuals() {
            return viewportRequest != null;
        }
    }

    /** Reusable scratch 3D float vector avoiding per-vertex allocation in subdivided deformer loops. */
    public static final class MutableVec3 {
        public float x, y, z;

        public MutableVec3() {}

        public MutableVec3(float x, float y, float z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public MutableVec3 set(float x, float y, float z) {
            this.x = x;
            this.y = y;
            this.z = z;
            return this;
        }

        public MutableVec3 set(MutableVec3 other) {
            this.x = other.x;
            this.y = other.y;
            this.z = other.z;
            return this;
        }

        public MutableVec3 set(Vec v) {
            this.x = (float) v.x();
            this.y = (float) v.y();
            this.z = (float) v.z();
            return this;
        }

        public MutableVec3 lerp(MutableVec3 target, float t) {
            this.x += (target.x - this.x) * t;
            this.y += (target.y - this.y) * t;
            this.z += (target.z - this.z) * t;
            return this;
        }
    }

    @FunctionalInterface
    public interface VertexDeformer {
        /** Deforms a canonical local point into GUI screen-space {@code (x, y, z)} centered at {@code z = 460}. */
        void deform(float lx, float ly, float lz, MutableVec3 out);
    }

    // Live world-render camera snapshot captured every frame so world->screen projection uses the EXACT
    // real model-view and projection matrices (aspect ratio, dynamic FOV, bobbing, third-person, resizes).
    private static final Object WORLD_CAM_LOCK = new Object();
    private static Mat4 lastWorldVp = Mat4.IDENTITY;
    private static Vec lastWorldCamPos = Vec.ZERO;
    private static CameraAngles lastWorldCamAngles = CameraAngles.NONE;
    private static volatile boolean hasWorldCamera = false;

    public static void recordWorldCamera(Mat4 modelView, Mat4 projection, Vec camPos) {
        recordWorldCamera(modelView, projection, camPos, CameraAngles.NONE);
    }

    public static void recordWorldCamera(Mat4 modelView, Mat4 projection, Vec camPos, CameraAngles angles) {
        if (modelView == null || projection == null || !isFiniteVec(camPos)) return;
        Mat4 vp;
        try {
            vp = projection.mul(modelView);
        } catch (IllegalArgumentException ignored) {
            return;
        }
        synchronized (WORLD_CAM_LOCK) {
            lastWorldVp = vp;
            lastWorldCamPos = camPos;
            if (isFiniteAngles(angles)) {
                lastWorldCamAngles = angles;
            }
            hasWorldCamera = true;
        }
    }

    public static void recordWorldCamera(float[] modelViewColMajor16, float[] projectionColMajor16,
                                         double camX, double camY, double camZ) {
        recordWorldCamera(modelViewColMajor16, projectionColMajor16, camX, camY, camZ, CameraAngles.NONE);
    }

    public static void recordWorldCamera(float[] modelViewColMajor16, float[] projectionColMajor16,
                                         double camX, double camY, double camZ, CameraAngles angles) {
        Mat4 mv = mat4FromFloats(modelViewColMajor16);
        Mat4 proj = mat4FromFloats(projectionColMajor16);
        if (mv == null || proj == null || !Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camZ)) {
            return;
        }
        recordWorldCamera(mv, proj, new Vec(camX, camY, camZ), angles);
    }

    public static void recordWorldCamera(double[] modelViewColMajor16, double[] projectionColMajor16,
                                         double camX, double camY, double camZ) {
        recordWorldCamera(modelViewColMajor16, projectionColMajor16, camX, camY, camZ, CameraAngles.NONE);
    }

    public static void recordWorldCamera(double[] modelViewColMajor16, double[] projectionColMajor16,
                                         double camX, double camY, double camZ, CameraAngles angles) {
        Mat4 mv = mat4FromDoubles(modelViewColMajor16);
        Mat4 proj = mat4FromDoubles(projectionColMajor16);
        if (mv == null || proj == null || !Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camZ)) {
            return;
        }
        recordWorldCamera(mv, proj, new Vec(camX, camY, camZ), angles);
    }

    public static boolean hasWorldCamera() {
        return hasWorldCamera;
    }

    public static void clearWorldCamera() {
        synchronized (WORLD_CAM_LOCK) {
            lastWorldVp = Mat4.IDENTITY;
            lastWorldCamPos = Vec.ZERO;
            lastWorldCamAngles = CameraAngles.NONE;
            hasWorldCamera = false;
        }
    }

    private static Mat4 mat4FromFloats(float[] arr) {
        if (arr == null || arr.length != 16) return null;
        double[] d = new double[16];
        for (int i = 0; i < 16; i++) {
            if (!Float.isFinite(arr[i])) return null;
            d[i] = arr[i];
        }
        return new Mat4(d);
    }

    private static Mat4 mat4FromDoubles(double[] arr) {
        if (arr == null || arr.length != 16) return null;
        for (int i = 0; i < 16; i++) {
            if (!Double.isFinite(arr[i])) return null;
        }
        return new Mat4(arr);
    }

    /**
     * Exact world-space anchor of the clicked Free Paint Panel or Roof block, dynamically re-projected
     * every frame against the live {@code LAST_WORLD_VP} matrix and current GUI window dimensions.
     */
    public record WorldAnchor(Cell blockPos, Face blockFacing, Vec fallbackWorldPos, boolean valid) {
        public static final WorldAnchor NONE = new WorldAnchor(null, null, null, false);

        public static WorldAnchor ofBlock(Cell pos, Face facing) {
            if (pos == null) return NONE;
            Face safeFacing = facing != null ? facing : Face.NORTH;
            return new WorldAnchor(pos, safeFacing, new Vec(pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5), true);
        }

        public static WorldAnchor ofHit(Vec hitWorldPos) {
            if (!isFiniteVec(hitWorldPos)) return NONE;
            return new WorldAnchor(null, null, hitWorldPos, true);
        }

        /** Projects a world-space point into current GUI coordinates {@code [0..screenW] x [0..screenH]} at {@code z = 460}. */
        public static Vec projectWorldToGui(double wx, double wy, double wz, int screenW, int screenH) {
            if (!hasWorldCamera || screenW <= 0 || screenH <= 0
                    || !Double.isFinite(wx) || !Double.isFinite(wy) || !Double.isFinite(wz)) {
                return null;
            }
            Mat4 vp;
            Vec camPos;
            synchronized (WORLD_CAM_LOCK) {
                vp = lastWorldVp;
                camPos = lastWorldCamPos;
            }
            double rx = wx - camPos.x();
            double ry = wy - camPos.y();
            double rz = wz - camPos.z();
            double clipX = vp.get(0, 0) * rx + vp.get(0, 1) * ry + vp.get(0, 2) * rz + vp.get(0, 3);
            double clipY = vp.get(1, 0) * rx + vp.get(1, 1) * ry + vp.get(1, 2) * rz + vp.get(1, 3);
            double clipW = vp.get(3, 0) * rx + vp.get(3, 1) * ry + vp.get(3, 2) * rz + vp.get(3, 3);
            if (!Double.isFinite(clipX) || !Double.isFinite(clipY) || !Double.isFinite(clipW) || clipW <= 0.05) {
                return null;
            }
            double ndcX = clipX / clipW;
            double ndcY = clipY / clipW;
            double sx = (0.5 + 0.5 * ndcX) * screenW;
            double sy = (0.5 - 0.5 * ndcY) * screenH;
            if (!Double.isFinite(sx) || !Double.isFinite(sy)) return null;
            return new Vec(sx, sy, 460.0);
        }

        /** Projects a canonical {@code [0..1]^3} panel-local point on the clicked world block to exact GUI coordinates. */
        public Vec projectCanonicalToGui(float lx, float ly, float lz, int screenW, int screenH) {
            if (!valid || !hasWorldCamera) return null;
            if (blockPos != null && blockFacing != null) {
                Face rDir = PaintFaceMath.rightFace(blockFacing);
                Face uDir = PaintFaceMath.upFace(blockFacing);
                double a = lx - 0.5;
                double b = ly - 0.5;
                double c = lz - 0.5;
                double wx = blockPos.x() + 0.5 + a * rDir.dx() + b * uDir.dx() + c * blockFacing.dx();
                double wy = blockPos.y() + 0.5 + a * rDir.dy() + b * uDir.dy() + c * blockFacing.dy();
                double wz = blockPos.z() + 0.5 + a * rDir.dz() + b * uDir.dz() + c * blockFacing.dz();
                return projectWorldToGui(wx, wy, wz, screenW, screenH);
            }
            return null;
        }

        /** Computes the live projected screen center & visual pixel scale of this panel world anchor. */
        public float[] resolveCenterAndScale(double minN, double maxN, int screenW, int screenH) {
            if (!valid || !hasWorldCamera) return null;
            float midZ = (float) ((minN + maxN) * 0.5);
            if (blockPos != null && blockFacing != null) {
                Vec c = projectCanonicalToGui(0.5f, 0.5f, midZ, screenW, screenH);
                Vec tl = projectCanonicalToGui(0.0f, 1.0f, midZ, screenW, screenH);
                Vec tr = projectCanonicalToGui(1.0f, 1.0f, midZ, screenW, screenH);
                Vec bl = projectCanonicalToGui(0.0f, 0.0f, midZ, screenW, screenH);
                if (c == null) return null;
                float scale = 96.0f;
                if (tl != null && tr != null && bl != null) {
                    float wPx = (float) Math.hypot(tr.x() - tl.x(), tr.y() - tl.y());
                    float hPx = (float) Math.hypot(bl.x() - tl.x(), bl.y() - tl.y());
                    scale = clamp(Math.max(wPx, hPx), 20.0f, Math.max(screenW, screenH) * 1.25f);
                }
                return new float[]{(float) c.x(), (float) c.y(), scale};
            }
            if (fallbackWorldPos != null) {
                Vec c = projectWorldToGui(fallbackWorldPos.x(), fallbackWorldPos.y(), fallbackWorldPos.z(), screenW, screenH);
                if (c == null) return null;
                Vec up = projectWorldToGui(fallbackWorldPos.x(), fallbackWorldPos.y() + 0.5, fallbackWorldPos.z(), screenW, screenH);
                float scale = up != null
                        ? clamp((float) Math.hypot(up.x() - c.x(), up.y() - c.y()) * 2.0f, 24.0f, 220.0f)
                        : 96.0f;
                return new float[]{(float) c.x(), (float) c.y(), scale};
            }
            return null;
        }

        /**
         * Projects a canonical {@code Face.SOUTH}-facing Free Paint Roof local point {@code (lx, ly, lz)}
         * onto the real clicked world roof block's horizontal orientation and live screen coordinates.
         */
        public Vec projectCanonicalRoofToGui(float lx, float ly, float lz, int screenW, int screenH) {
            if (!valid || !hasWorldCamera || blockPos == null || blockFacing == null || !isHorizontal(blockFacing)) {
                return null;
            }
            float rx, rz;
            switch (blockFacing) {
                case SOUTH -> { rx = lx; rz = lz; }
                case NORTH -> { rx = 1.0f - lx; rz = 1.0f - lz; }
                case EAST -> { rx = lz; rz = 1.0f - lx; }
                case WEST -> { rx = 1.0f - lz; rz = lx; }
                default -> { rx = lx; rz = lz; }
            }
            return projectWorldToGui(blockPos.x() + rx, blockPos.y() + ly, blockPos.z() + rz, screenW, screenH);
        }

        /** Computes the live projected screen center & visual pixel scale for a Free Paint Roof world anchor. */
        public float[] resolveRoofCenterAndScale(float pivotY, int screenW, int screenH) {
            if (!valid || !hasWorldCamera) return null;
            if (blockPos != null && blockFacing != null && isHorizontal(blockFacing)) {
                float px = FreePaintRoofViewportController.PIVOT_X;
                float pz = FreePaintRoofViewportController.PIVOT_Z;
                Vec c = projectCanonicalRoofToGui(px, pivotY, pz, screenW, screenH);
                Vec x1 = projectCanonicalRoofToGui(px + 1.0f, pivotY, pz, screenW, screenH);
                Vec y1 = projectCanonicalRoofToGui(px, pivotY + 1.0f, pz, screenW, screenH);
                if (c == null) return null;
                float scale = 86.0f;
                if (x1 != null && y1 != null) {
                    float wPx = (float) Math.hypot(x1.x() - c.x(), x1.y() - c.y());
                    float hPx = (float) Math.hypot(y1.x() - c.x(), y1.y() - c.y());
                    scale = clamp(Math.max(wPx, hPx), 18.0f, Math.max(screenW, screenH) * 1.15f);
                }
                return new float[]{(float) c.x(), (float) c.y(), scale};
            }
            if (fallbackWorldPos != null) {
                Vec c = projectWorldToGui(fallbackWorldPos.x(), fallbackWorldPos.y(), fallbackWorldPos.z(), screenW, screenH);
                if (c == null) return null;
                Vec up = projectWorldToGui(fallbackWorldPos.x(), fallbackWorldPos.y() + 0.5, fallbackWorldPos.z(), screenW, screenH);
                float scale = up != null
                        ? clamp((float) Math.hypot(up.x() - c.x(), up.y() - c.y()) * 2.0f, 22.0f, 200.0f)
                        : 86.0f;
                return new float[]{(float) c.x(), (float) c.y(), scale};
            }
            return null;
        }

        /** Computes the live projected screen center & visual pixel scale for a Free Paint Omni world anchor. */
        public float[] resolveOmniCenterAndScale(int screenW, int screenH) {
            if (!valid || !hasWorldCamera) return null;
            if (blockPos != null && blockFacing != null && isHorizontal(blockFacing)) {
                Vec c = projectCanonicalRoofToGui(0.5f, 0.5f, 0.5f, screenW, screenH);
                Vec x1 = projectCanonicalRoofToGui(1.5f, 0.5f, 0.5f, screenW, screenH);
                Vec y1 = projectCanonicalRoofToGui(0.5f, 1.5f, 0.5f, screenW, screenH);
                if (c == null) return null;
                float scale = 86.0f;
                if (x1 != null && y1 != null) {
                    float wPx = (float) Math.hypot(x1.x() - c.x(), x1.y() - c.y());
                    float hPx = (float) Math.hypot(y1.x() - c.x(), y1.y() - c.y());
                    scale = clamp(Math.max(wPx, hPx), 18.0f, Math.max(screenW, screenH) * 1.15f);
                }
                return new float[]{(float) c.x(), (float) c.y(), scale};
            }
            if (fallbackWorldPos != null) {
                Vec c = projectWorldToGui(fallbackWorldPos.x(), fallbackWorldPos.y(), fallbackWorldPos.z(), screenW, screenH);
                if (c == null) return null;
                Vec up = projectWorldToGui(fallbackWorldPos.x(), fallbackWorldPos.y() + 0.5, fallbackWorldPos.z(), screenW, screenH);
                float scale = up != null
                        ? clamp((float) Math.hypot(up.x() - c.x(), up.y() - c.y()) * 2.0f, 22.0f, 200.0f)
                        : 86.0f;
                return new float[]{(float) c.x(), (float) c.y(), scale};
            }
            return null;
        }

        public Vec worldCenter() {
            if (blockPos != null) {
                return new Vec(blockPos.x() + 0.5, blockPos.y() + 0.5, blockPos.z() + 0.5);
            }
            return fallbackWorldPos;
        }
    }

    private static final class PortalParticle {
        float x, y, vx, vy;
        float size;
        float bornT, lifeT;
        int rgb;
        boolean inward;
        float originX, originY;
    }

    private static volatile Style lastPickedStyle = null;
    private static long overlayRevSeq = 1L;

    private Style style = Style.SPIN_FLY_IN;
    private WorldAnchor anchor = WorldAnchor.NONE;
    private boolean active = false;
    private double startTimeSec = 0.0;

    // Per-run randomized parameters
    private int leadCorner = 0;       // 0..3 for CORNER_STEP_IN
    private int crashEdge = 0;        // 0=TOP, 1=LEFT, 2=RIGHT, 3=BOTTOM for VANISH_AND_CRASH_IN
    private float spinDir = 1.0f;     // +1 or -1
    private boolean startSfxPlayed = false;
    private boolean midSfxPlayed = false;
    private boolean landSfxPlayed = false;
    private final boolean[] cornerTapPlayed = new boolean[4];
    private final List<PortalParticle> particles = new ArrayList<>();
    private final List<WorldParticleCue> pendingWorldParticles = new ArrayList<>();
    private boolean particlesSeeded = false;
    private RandomGenerator activeRng = ThreadLocalRandom.current();

    public Style startRandom(WorldAnchor anchor) {
        return startRandom(anchor, System.nanoTime(), ThreadLocalRandom.current());
    }

    public Style startRandom(WorldAnchor anchor, long nowNanos, RandomGenerator rng) {
        RandomGenerator r = rng != null ? rng : ThreadLocalRandom.current();
        Style[] all = Style.values();
        Style chosen = all[r.nextInt(all.length)];
        if (all.length > 1 && chosen == lastPickedStyle) {
            chosen = all[(chosen.ordinal() + 1 + r.nextInt(all.length - 1)) % all.length];
        }
        lastPickedStyle = chosen;
        start(chosen, anchor, nowNanos, r);
        return chosen;
    }

    public void start(Style style, WorldAnchor anchor) {
        start(style, anchor, System.nanoTime(), ThreadLocalRandom.current());
    }

    public void start(Style style, WorldAnchor anchor, long nowNanos, RandomGenerator rng) {
        RandomGenerator r = rng != null ? rng : ThreadLocalRandom.current();
        this.style = style != null ? style : Style.SPIN_FLY_IN;
        this.anchor = anchor != null ? anchor : WorldAnchor.NONE;
        this.active = true;
        this.startTimeSec = nowNanos * 1.0e-9;
        this.activeRng = r;
        this.leadCorner = r.nextInt(4);
        this.crashEdge = r.nextInt(4);
        this.spinDir = r.nextBoolean() ? 1.0f : -1.0f;
        this.startSfxPlayed = false;
        this.midSfxPlayed = false;
        this.landSfxPlayed = false;
        for (int i = 0; i < 4; i++) cornerTapPlayed[i] = false;
        this.particles.clear();
        this.pendingWorldParticles.clear();
        this.particlesSeeded = false;

        if (this.style == Style.ENDERMAN_TELEPORT) {
            queueWorldPortalParticles(this.anchor.worldCenter(), r);
        }
    }

    /** Drains queued world-space ender portal particles (28 particles on {@link Style#ENDERMAN_TELEPORT} start). */
    public List<WorldParticleCue> drainWorldParticles() {
        if (pendingWorldParticles.isEmpty()) return List.of();
        List<WorldParticleCue> out = List.copyOf(pendingWorldParticles);
        pendingWorldParticles.clear();
        return out;
    }

    public boolean isActive() { return active; }
    public Style currentStyle() { return style; }
    public WorldAnchor anchor() { return anchor; }
    public int seededGuiParticleCount() { return particles.size(); }

    /**
     * Evaluates and locks this frame's animation progress ONCE at the start of rendering.
     * Prevents 1-frame handoff blinks where viewport hiding and flying overlay disagree across the boundary.
     */
    public float updateFrame() {
        return updateFrame(System.nanoTime());
    }

    public float updateFrame(long nowNanos) {
        if (!active) return 1.0f;
        double elapsed = (nowNanos * 1.0e-9) - startTimeSec;
        if (elapsed >= style.durationSec) {
            active = false;
            return 1.0f;
        }
        return (float) clampDouble(elapsed / style.durationSec, 0.0, 1.0);
    }

    public void finishImmediately() {
        active = false;
    }

    public boolean shouldTriggerGenie(float frameT) {
        return shouldTriggerGenie(active, frameT);
    }

    public static boolean shouldTriggerGenie(boolean entranceActive, float frameT) {
        return !entranceActive || (Float.isFinite(frameT) && frameT >= GENIE_TRIGGER_PROGRESS);
    }

    // =========================================================================
    // Free Paint Panel — Full-Screen Unclipped API-6 Frame Evaluation
    // =========================================================================

    public FrameOutput evaluatePanelFrame(int screenW, int screenH,
                                          FreePaintViewportController viewport,
                                          float thickness, float depthOffset, float frameT) {
        return evaluatePanelFrame(screenW, screenH, viewport, thickness, depthOffset, frameT, null);
    }

    public FrameOutput evaluatePanelFrame(int screenW, int screenH,
                                          FreePaintViewportController viewport,
                                          float thickness, float depthOffset, float frameT,
                                          CameraAngles cameraAngles) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0) {
            return emptyFrame(frameT);
        }
        return evaluatePanelFrame(screenW, screenH,
                viewport.lastTargetScreenX(), viewport.lastTargetScreenY(), viewport.lastTargetScreenScale(),
                viewport.yaw(), viewport.pitch(), viewport.isShadingEnabled(),
                thickness, depthOffset, frameT, cameraAngles);
    }

    public FrameOutput evaluatePanelFrame(int screenW, int screenH,
                                          float targetX, float targetY, float targetScale,
                                          float targetYaw, float targetPitch, boolean shaded,
                                          float thickness, float depthOffset, float frameT,
                                          CameraAngles cameraAngles) {
        if (screenW <= 0 || screenH <= 0
                || !Float.isFinite(targetX) || !Float.isFinite(targetY)
                || !Float.isFinite(targetScale) || targetScale <= 1.0f
                || !Float.isFinite(targetYaw) || !Float.isFinite(targetPitch)
                || !Float.isFinite(frameT)) {
            return emptyFrame(frameT);
        }
        float t = clamp(frameT, 0.0f, 1.0f);

        PanelConfig geomCfg = PanelConfig.DEFAULT.withGeometry(thickness, depthOffset);
        double minN = geomCfg.minAlongNormal();
        double maxN = geomCfg.maxAlongNormal();

        float[] liveAnchor = anchor.resolveCenterAndScale(minN, maxN, screenW, screenH);
        float startX = liveAnchor != null ? liveAnchor[0] : screenW * 0.5f;
        float startY = liveAnchor != null ? liveAnchor[1] : screenH - 28.0f;
        float startScale = liveAnchor != null ? liveAnchor[2] : targetScale * 0.55f;

        float[] startAngles = deriveStartAngles(targetYaw, 10.0f, cameraAngles);
        float startYaw = startAngles[0];
        float startPitch = startAngles[1];

        boolean hasExactWorldVertices = anchor.blockPos() != null && anchor.blockFacing() != null && hasWorldCamera
                && anchor.projectCanonicalToGui(0.5f, 0.5f, (float) ((minN + maxN) * 0.5), screenW, screenH) != null;

        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(512);
        List<GizmoOverlaySubmission.GizmoPrimitive> gizmos = new ArrayList<>();
        List<SoundCue> sounds = new ArrayList<>(4);

        switch (style) {
            case SPIN_FLY_IN -> buildPanelSpinFlyIn(tris, sounds, shaded, screenW, screenH,
                    hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case TWIST_PRETZEL -> buildPanelTwistPretzel(tris, sounds, shaded, screenW, screenH,
                    hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case TOUHOU_SHIKIGAMI -> buildPanelTouhouShikigami(tris, gizmos, sounds, shaded, screenW, screenH,
                    hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case CORNER_STEP_IN -> buildPanelCornerStepIn(tris, sounds, shaded, screenW, screenH,
                    hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case VANISH_AND_CRASH_IN -> buildPanelVanishAndCrash(tris, sounds, shaded, screenW, screenH,
                    hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case ENDERMAN_TELEPORT -> buildPanelEndermanTeleport(tris, sounds, shaded, screenW, screenH,
                    hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
        }

        Viewport3DRequest vp = buildFullscreenOverlayRequest(screenW, screenH, "fp_panel_entrance", tris, gizmos);
        return new FrameOutput(vp, tris, gizmos, sounds, drainWorldParticles(), t, active, shouldTriggerGenie(t));
    }

    /** Holds the panel cleanly locked at its final 3D target pose while the Genie window finishes opening. */
    public FrameOutput evaluatePanelLandedFrame(int screenW, int screenH,
                                                FreePaintViewportController viewport,
                                                float thickness, float depthOffset) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0
                || !Float.isFinite(viewport.lastTargetScreenX()) || !Float.isFinite(viewport.lastTargetScreenY())
                || !Float.isFinite(viewport.lastTargetScreenScale())
                || !Float.isFinite(viewport.yaw()) || !Float.isFinite(viewport.pitch())) {
            return emptyFrame(1.0f);
        }
        PanelConfig geomCfg = PanelConfig.DEFAULT.withGeometry(thickness, depthOffset);
        double minN = geomCfg.minAlongNormal();
        double maxN = geomCfg.maxAlongNormal();
        Mat4 targetMat = buildPanelMatrix(
                viewport.lastTargetScreenX(), viewport.lastTargetScreenY(), 460.0f,
                viewport.lastTargetScreenScale(), viewport.yaw(), viewport.pitch(), 0.0f);
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(16);
        appendRigidPanelTris(tris, screenH, viewport.isShadingEnabled(), targetMat, thickness, minN, maxN, 1f, 1f, 1f, 1f);
        Viewport3DRequest vp = buildFullscreenOverlayRequest(screenW, screenH, "fp_panel_landed", tris, List.of());
        return new FrameOutput(vp, tris, List.of(), List.of(), List.of(), 1.0f, active, true);
    }

    // =========================================================================
    // Free Paint Roof — Full-Screen Unclipped API-6 Frame Evaluation
    // =========================================================================

    public FrameOutput evaluateRoofFrame(int screenW, int screenH,
                                         FreePaintRoofViewportController viewport,
                                         RoofConfig cfg, boolean previewAcCutout, float frameT) {
        return evaluateRoofFrame(screenW, screenH, viewport, cfg, previewAcCutout, frameT, null);
    }

    public FrameOutput evaluateRoofFrame(int screenW, int screenH,
                                         FreePaintRoofViewportController viewport,
                                         RoofConfig cfg, boolean previewAcCutout, float frameT,
                                         CameraAngles cameraAngles) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0) {
            return emptyFrame(frameT);
        }
        return evaluateRoofFrame(screenW, screenH,
                viewport.lastTargetScreenX(), viewport.lastTargetScreenY(), viewport.lastTargetScreenScale(),
                viewport.yaw(), viewport.pitch(), viewport.isShadingEnabled(),
                cfg, previewAcCutout, frameT, cameraAngles);
    }

    public FrameOutput evaluateRoofFrame(int screenW, int screenH,
                                         float targetX, float targetY, float targetScale,
                                         float targetYaw, float targetPitch, boolean shaded,
                                         RoofConfig cfg, boolean previewAcCutout, float frameT,
                                         CameraAngles cameraAngles) {
        if (screenW <= 0 || screenH <= 0
                || !Float.isFinite(targetX) || !Float.isFinite(targetY)
                || !Float.isFinite(targetScale) || targetScale <= 1.0f
                || !Float.isFinite(targetYaw) || !Float.isFinite(targetPitch)
                || !Float.isFinite(frameT)) {
            return emptyFrame(frameT);
        }
        float t = clamp(frameT, 0.0f, 1.0f);
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        float pivotY = FreePaintRoofViewportController.pivotY(safeCfg);

        float[] liveAnchor = anchor.resolveRoofCenterAndScale(pivotY, screenW, screenH);
        float startX = liveAnchor != null ? liveAnchor[0] : screenW * 0.5f;
        float startY = liveAnchor != null ? liveAnchor[1] : screenH - 28.0f;
        float startScale = liveAnchor != null ? liveAnchor[2] : targetScale * 0.55f;

        float[] startAngles = deriveStartAngles(targetYaw, 12.0f, cameraAngles);
        float startYaw = startAngles[0];
        float startPitch = startAngles[1];

        boolean hasExactWorldVertices = anchor.blockPos() != null && anchor.blockFacing() != null
                && isHorizontal(anchor.blockFacing()) && hasWorldCamera
                && anchor.projectCanonicalRoofToGui(FreePaintRoofViewportController.PIVOT_X, pivotY,
                        FreePaintRoofViewportController.PIVOT_Z, screenW, screenH) != null;

        List<FreePaintRoofGeometry.Quad> quads = FreePaintRoofGeometry.buildQuads(Face.SOUTH, safeCfg, previewAcCutout);
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(1024);
        List<GizmoOverlaySubmission.GizmoPrimitive> gizmos = new ArrayList<>();
        List<SoundCue> sounds = new ArrayList<>(4);

        switch (style) {
            case SPIN_FLY_IN -> buildRoofSpinFlyIn(tris, sounds, shaded, quads, safeCfg, pivotY, screenW, screenH,
                    hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case TWIST_PRETZEL -> buildRoofTwistPretzel(tris, sounds, shaded, quads, safeCfg, pivotY, screenW, screenH,
                    hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case TOUHOU_SHIKIGAMI -> buildRoofTouhouShikigami(tris, gizmos, sounds, shaded, quads, safeCfg, pivotY,
                    screenW, screenH, hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case CORNER_STEP_IN -> buildRoofCornerStepIn(tris, sounds, shaded, quads, safeCfg, pivotY, screenW, screenH,
                    hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case VANISH_AND_CRASH_IN -> buildRoofVanishAndCrash(tris, sounds, shaded, quads, safeCfg, pivotY,
                    screenW, screenH, hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case ENDERMAN_TELEPORT -> buildRoofEndermanTeleport(tris, sounds, shaded, quads, safeCfg, pivotY,
                    screenW, screenH, hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
        }

        Viewport3DRequest vp = buildFullscreenOverlayRequest(screenW, screenH, "fp_roof_entrance", tris, gizmos);
        return new FrameOutput(vp, tris, gizmos, sounds, drainWorldParticles(), t, active, shouldTriggerGenie(t));
    }

    /** Holds the roof cleanly locked at its final 3D target pose while the Genie window finishes opening. */
    public FrameOutput evaluateRoofLandedFrame(int screenW, int screenH,
                                               FreePaintRoofViewportController viewport,
                                               RoofConfig cfg, boolean previewAcCutout) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0
                || !Float.isFinite(viewport.lastTargetScreenX()) || !Float.isFinite(viewport.lastTargetScreenY())
                || !Float.isFinite(viewport.lastTargetScreenScale())
                || !Float.isFinite(viewport.yaw()) || !Float.isFinite(viewport.pitch())) {
            return emptyFrame(1.0f);
        }
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        float pivotY = FreePaintRoofViewportController.pivotY(safeCfg);
        Mat4 targetMat = buildRoofMatrix(
                viewport.lastTargetScreenX(), viewport.lastTargetScreenY(), 460.0f,
                viewport.lastTargetScreenScale(), viewport.yaw(), viewport.pitch(), 0.0f, pivotY);
        List<FreePaintRoofGeometry.Quad> quads = FreePaintRoofGeometry.buildQuads(Face.SOUTH, safeCfg, previewAcCutout);
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(quads.size() * 2);
        appendRigidRoofTris(tris, screenH, viewport.isShadingEnabled(), quads, safeCfg, targetMat, 1f, 1f, 1f, 1f);
        Viewport3DRequest vp = buildFullscreenOverlayRequest(screenW, screenH, "fp_roof_landed", tris, List.of());
        return new FrameOutput(vp, tris, List.of(), List.of(), List.of(), 1.0f, active, true);
    }

    // =========================================================================
    // Free Paint Omni — Full-Screen Unclipped API-6 Frame Evaluation (All 6 Styles)
    // =========================================================================

    public FrameOutput evaluateOmniFrame(int screenW, int screenH,
                                         FreePaintOmniViewportController viewport,
                                         OmniConfig cfg, float frameT) {
        return evaluateOmniFrame(screenW, screenH, viewport, cfg, frameT, null);
    }

    public FrameOutput evaluateOmniFrame(int screenW, int screenH,
                                         FreePaintOmniViewportController viewport,
                                         OmniConfig cfg, float frameT, CameraAngles cameraAngles) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0) {
            return emptyFrame(frameT);
        }
        return evaluateOmniFrame(screenW, screenH,
                viewport.lastTargetScreenX(), viewport.lastTargetScreenY(), viewport.lastTargetScreenScale(),
                viewport.yaw(), viewport.pitch(), viewport.isShadingEnabled(),
                cfg, frameT, cameraAngles);
    }

    public FrameOutput evaluateOmniFrame(int screenW, int screenH,
                                         float targetX, float targetY, float targetScale,
                                         float targetYaw, float targetPitch, boolean shaded,
                                         OmniConfig cfg, float frameT, CameraAngles cameraAngles) {
        if (screenW <= 0 || screenH <= 0
                || !Float.isFinite(targetX) || !Float.isFinite(targetY)
                || !Float.isFinite(targetScale) || targetScale <= 1.0f
                || !Float.isFinite(targetYaw) || !Float.isFinite(targetPitch)
                || !Float.isFinite(frameT)) {
            return emptyFrame(frameT);
        }
        float t = clamp(frameT, 0.0f, 1.0f);
        OmniConfig safeCfg = cfg != null ? cfg : OmniConfig.DEFAULT;
        float[] liveAnchor = anchor.resolveOmniCenterAndScale(screenW, screenH);
        float startX = liveAnchor != null ? liveAnchor[0] : screenW * 0.5f;
        float startY = liveAnchor != null ? liveAnchor[1] : screenH - 28.0f;
        float startScale = liveAnchor != null ? liveAnchor[2] : targetScale * 0.55f;

        float[] startAngles = deriveStartAngles(targetYaw, 12.0f, cameraAngles);
        float startYaw = startAngles[0];
        float startPitch = startAngles[1];

        boolean hasExactWorld = anchor.blockPos() != null && anchor.blockFacing() != null
                && isHorizontal(anchor.blockFacing()) && hasWorldCamera
                && anchor.projectCanonicalRoofToGui(0.5f, 0.5f, 0.5f, screenW, screenH) != null;

        List<FreePaintOmniGeometry.Quad> quads = FreePaintOmniGeometry.buildQuads(Face.SOUTH, safeCfg);
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(512);
        List<GizmoOverlaySubmission.GizmoPrimitive> gizmos = new ArrayList<>();
        List<SoundCue> sounds = new ArrayList<>(4);

        switch (style) {
            case SPIN_FLY_IN -> buildOmniSpinFlyIn(tris, sounds, shaded, quads, screenW, screenH, hasExactWorld, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case TWIST_PRETZEL -> buildOmniTwistPretzel(tris, sounds, shaded, quads, screenW, screenH, hasExactWorld, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case TOUHOU_SHIKIGAMI -> buildOmniTouhouShikigami(tris, gizmos, sounds, shaded, quads, screenW, screenH,
                    hasExactWorld, t, startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case CORNER_STEP_IN -> buildOmniCornerStepIn(tris, sounds, shaded, quads, screenW, screenH, hasExactWorld, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case VANISH_AND_CRASH_IN -> buildOmniVanishAndCrash(tris, sounds, shaded, quads, screenW, screenH,
                    hasExactWorld, t, startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case ENDERMAN_TELEPORT -> buildOmniEndermanTeleport(tris, sounds, shaded, quads, screenW, screenH,
                    hasExactWorld, t, startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
        }

        Viewport3DRequest vp = buildFullscreenOverlayRequest(screenW, screenH, "fp_omni_entrance", tris, gizmos);
        return new FrameOutput(vp, tris, gizmos, sounds, drainWorldParticles(), t, active, shouldTriggerGenie(t));
    }

    public FrameOutput evaluateOmniLandedFrame(int screenW, int screenH,
                                               FreePaintOmniViewportController viewport,
                                               OmniConfig cfg) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0
                || !Float.isFinite(viewport.lastTargetScreenX()) || !Float.isFinite(viewport.lastTargetScreenY())
                || !Float.isFinite(viewport.lastTargetScreenScale())
                || !Float.isFinite(viewport.yaw()) || !Float.isFinite(viewport.pitch())) {
            return emptyFrame(1.0f);
        }
        OmniConfig safeCfg = cfg != null ? cfg : OmniConfig.DEFAULT;
        Mat4 targetMat = buildPanelMatrix(
                viewport.lastTargetScreenX(), viewport.lastTargetScreenY(), 460.0f,
                viewport.lastTargetScreenScale(), viewport.yaw(), viewport.pitch(), 0.0f);
        List<FreePaintOmniGeometry.Quad> quads = FreePaintOmniGeometry.buildQuads(Face.SOUTH, safeCfg);
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(quads.size() * 2);
        appendRigidOmniTris(tris, screenH, viewport.isShadingEnabled(), quads, targetMat, 1f, 1f, 1f, 1f);
        Viewport3DRequest vp = buildFullscreenOverlayRequest(screenW, screenH, "fp_omni_landed", tris, List.of());
        return new FrameOutput(vp, tris, List.of(), List.of(), List.of(), 1.0f, active, true);
    }

    private FrameOutput emptyFrame(float frameT) {
        float t = Float.isFinite(frameT) ? clamp(frameT, 0.0f, 1.0f) : 0.0f;
        return new FrameOutput(null, List.of(), List.of(), List.of(), drainWorldParticles(), t, active, shouldTriggerGenie(t));
    }

    private float[] deriveStartAngles(float targetYaw, float defaultPitch, CameraAngles explicitAngles) {
        float startYaw = targetYaw - 90.0f;
        float startPitch = defaultPitch;
        CameraAngles cam = isFiniteAngles(explicitAngles) ? explicitAngles : lastWorldCamAngles;
        if (anchor.valid() && isFiniteAngles(cam)) {
            startPitch = clamp(-cam.camXRotDeg(), -65.0f, 65.0f);
            if (anchor.blockFacing() != null && isHorizontal(anchor.blockFacing())) {
                float faceYaw = switch (anchor.blockFacing()) {
                    case SOUTH -> 0.0f;
                    case WEST -> 90.0f;
                    case NORTH -> 180.0f;
                    default -> -90.0f;
                };
                startYaw = wrapDeg(faceYaw - cam.camYRotDeg() + 180.0f);
            } else {
                startYaw = 0.0f;
            }
        }
        return new float[]{startYaw, startPitch};
    }

    public static Viewport3DRequest buildFullscreenOverlayRequest(int screenW, int screenH, String id,
                                                                  List<ProceduralMeshSpec.Tri> tris,
                                                                  List<GizmoOverlaySubmission.GizmoPrimitive> gizmos) {
        if (screenW <= 0 || screenH <= 0) return null;
        if ((tris == null || tris.isEmpty()) && (gizmos == null || gizmos.isEmpty())) return null;
        long rev = nextOverlayRev();
        List<ProceduralMeshSpec> meshes = (tris == null || tris.isEmpty())
                ? List.of() : List.of(new ProceduralMeshSpec(id, rev, tris));
        List<ActionGroupFrame> groups = (tris == null || tris.isEmpty())
                ? List.of()
                : List.of(new ActionGroupFrame(
                        GROUP_ENTRANCE_BASE, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                        rev, RenderPose.IDENTITY, Optional.empty(),
                        List.of(ModelPartRef.of(id, "solid")), InstanceParams.DEFAULT));
        List<GizmoOverlaySubmission> gizmoList = (gizmos == null || gizmos.isEmpty())
                ? List.of()
                : List.of(new GizmoOverlaySubmission(id + "_gizmo", ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, gizmos));

        return new Viewport3DRequest(
                id + "_vp", Viewport3DRequest.Target.GUI_VIEWPORT, screenW, screenH,
                4.0, 0.0, 0.0, 36.0, new Vec(screenW * 0.5, screenH * 0.5, 0.0),
                Viewport3DRequest.LightingPreset.FLAT_UI,
                groups, List.of(), meshes, List.of(), gizmoList, screenH * 0.5);
    }

    private static synchronized long nextOverlayRev() {
        return ++overlayRevSeq;
    }

    // =========================================================================
    // Panel 6 Styles (Verbatim from original FreePaintEntranceAnimator)
    // =========================================================================

    private void evalStartVertex(float lx, float ly, float lz, int screenW, int screenH,
                                 boolean exactWorld, double[] fallbackMat16, MutableVec3 out) {
        if (exactWorld) {
            Vec proj = anchor.projectCanonicalToGui(lx, ly, lz, screenW, screenH);
            if (proj != null) {
                out.set(proj);
                return;
            }
        }
        transformMat4(fallbackMat16, lx, ly, lz, out);
    }

    private void buildPanelSpinFlyIn(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                     boolean shaded, int screenW, int screenH,
                                     boolean exactWorld, float thickness, double minN, double maxN, float t,
                                     float sx, float sy, float sScale, float sYaw, float sPitch,
                                     float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.PLAYER_ATTACK_SWEEP, 1.45f, 0.20f));
        }
        float moveT = easeOutCubic(t);
        float ctrlX = (sx + tx) * 0.5f + spinDir * 48.0f;
        float ctrlY = Math.min(sy, ty) - 46.0f;
        float cx = quadBezier(sx, ctrlX, tx, moveT);
        float cy = quadBezier(sy, ctrlY, ty, moveT);
        float swoop = (float) Math.sin(Math.PI * t);
        float curScale = lerp(easeOutBack(t, 1.15f), sScale, tScale) * (1.0f + 0.18f * swoop);

        float spinT = easeInOutCubic(t);
        float curYaw = lerp(spinT, sYaw, tYaw + spinDir * 360.0f);
        float curPitch = lerp(spinT, sPitch, tPitch) + swoop * 18.0f;
        float curRoll = swoop * spinDir * 20.0f;

        Mat4 animMat = buildPanelMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, curRoll);
        if (exactWorld && t < 0.22f) {
            float blend = smoothstep(0.0f, 0.22f, t);
            double[] fallbackStart = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
            double[] animArr = animMat.toColumnMajor();
            MutableVec3 pWorld = new MutableVec3(), pAnim = new MutableVec3();
            VertexDeformer morph = (lx, ly, lz, vOut) -> {
                evalStartVertex(lx, ly, lz, screenW, screenH, true, fallbackStart, pWorld);
                transformMat4(animArr, lx, ly, lz, pAnim);
                vOut.set(pWorld).lerp(pAnim, blend);
            };
            appendDeformedPanelTris(out, screenH, shaded, morph, 4, 4, thickness, minN, maxN, 1f, 1f, 1f, 1f);
        } else {
            appendRigidPanelTris(out, screenH, shaded, animMat, thickness, minN, maxN, 1f, 1f, 1f, 1f);
        }
    }

    private void buildPanelTwistPretzel(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                        boolean shaded, int screenW, int screenH,
                                        boolean exactWorld, float thickness, double minN, double maxN, float t,
                                        float sx, float sy, float sScale, float sYaw, float sPitch,
                                        float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.WOOL_PLACE, 1.25f, 0.25f));
        }
        if (!landSfxPlayed && t >= 0.78f) {
            landSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.SLIME_JUMP_SMALL, 1.35f, 0.22f));
        }
        float moveT = easeInOutCubic(t);
        float cx = lerp(moveT, sx, tx);
        float cy = lerp(moveT, sy, ty) - (float) Math.sin(Math.PI * t) * 24.0f;
        float curScale = lerp(easeOutCubic(t), sScale, tScale);
        float curYaw = lerp(moveT, sYaw, tYaw) + (float) Math.sin(Math.PI * t) * spinDir * 42.0f;
        float curPitch = lerp(moveT, sPitch, tPitch);

        float twistDeg;
        if (t < 0.74f) {
            float u = t / 0.74f;
            twistDeg = spinDir * 540.0f * (float) Math.pow(Math.sin(Math.PI * u), 1.35);
        } else {
            float u = (t - 0.74f) / 0.26f;
            twistDeg = -spinDir * 28.0f * (float) Math.sin(Math.PI * u) * (1.0f - u);
        }
        float twistRad = (float) Math.toRadians(twistDeg);
        float twistNorm = Math.min(1.0f, Math.abs(twistDeg) / 540.0f);
        float midZ = (float) ((minN + maxN) * 0.5);

        double[] baseArr = buildPanelMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, 0.0f).toColumnMajor();
        double[] fallbackStart = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
        float worldBlend = exactWorld ? smoothstep(0.0f, 0.20f, t) : 1.0f;
        MutableVec3 pWorld = new MutableVec3();

        VertexDeformer pretzel = (lx, ly, lz, vOut) -> {
            float dx = lx - 0.5f, dy = ly - 0.5f, dz = lz - midZ;
            float waist = 1.0f - 0.34f * twistNorm * (float) Math.sin(Math.PI * clamp(ly, 0.0f, 1.0f));
            float angle = dy * twistRad;
            float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
            float rx = (dx * cos - dz * sin) * waist;
            float rz = (dx * sin + dz * cos) * waist;
            float ry = dy * (1.0f + 0.14f * twistNorm);
            transformMat4(baseArr, 0.5f + rx, 0.5f + ry, midZ + rz, vOut);
            if (worldBlend < 0.999f) {
                evalStartVertex(lx, ly, lz, screenW, screenH, true, fallbackStart, pWorld);
                vOut.lerp(pWorld, 1.0f - worldBlend);
            }
        };
        appendDeformedPanelTris(out, screenH, shaded, pretzel, 14, 14, thickness, minN, maxN, 1f, 1f, 1f, 1f);
    }

    private void buildPanelTouhouShikigami(List<ProceduralMeshSpec.Tri> out,
                                           List<GizmoOverlaySubmission.GizmoPrimitive> gizmos,
                                           List<SoundCue> sounds,
                                           boolean shaded, int screenW, int screenH,
                                           boolean exactWorld, float thickness, double minN, double maxN, float t,
                                           float sx, float sy, float sScale, float sYaw, float sPitch,
                                           float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.AMETHYST_BLOCK_CHIME, 1.45f, 0.40f));
        }
        if (!landSfxPlayed && t >= 0.72f) {
            landSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.EXPERIENCE_ORB_PICKUP, 1.65f, 0.25f));
        }

        int trailCount = 6;
        for (int k = trailCount; k >= 1; k--) {
            float sampleT = t - k * 0.028f;
            if (sampleT <= 0.0f || sampleT >= 0.96f) continue;
            float alpha = (1.0f - k / (float) (trailCount + 1)) * 0.42f * (1.0f - smoothstep(0.80f, 1.0f, t));
            if (alpha <= 0.02f) continue;
            Mat4 trailMat = shikigamiPose(sampleT, sx, sy, sScale, sYaw, sPitch, tx, ty, tScale, tYaw, tPitch);
            float gold = (k & 1) == 0 ? 1.0f : 0.72f;
            appendRigidPanelTris(out, screenH, shaded, trailMat, thickness, minN, maxN, gold, 0.92f, 1.0f, alpha);
        }

        if (t > 0.46f) {
            float ringT = (t - 0.46f) / 0.54f;
            appendMagicCircleGizmos(gizmos, screenH, tx, ty, 430.0f,
                    tScale * (0.45f + 0.72f * easeOutCubic(ringT)),
                    spinDir * ringT * 140.0f, 1.0f - smoothstep(0.55f, 1.0f, ringT));
        }

        Mat4 mainMat = shikigamiPose(t, sx, sy, sScale, sYaw, sPitch, tx, ty, tScale, tYaw, tPitch);
        if (exactWorld && t < 0.16f) {
            float blend = smoothstep(0.0f, 0.16f, t);
            double[] fallbackStart = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
            double[] mainArr = mainMat.toColumnMajor();
            MutableVec3 pWorld = new MutableVec3(), pMain = new MutableVec3();
            VertexDeformer morph = (lx, ly, lz, vOut) -> {
                evalStartVertex(lx, ly, lz, screenW, screenH, true, fallbackStart, pWorld);
                transformMat4(mainArr, lx, ly, lz, pMain);
                vOut.set(pWorld).lerp(pMain, blend);
            };
            appendDeformedPanelTris(out, screenH, shaded, morph, 4, 4, thickness, minN, maxN, 1f, 1f, 1f, 1f);
        } else {
            appendRigidPanelTris(out, screenH, shaded, mainMat, thickness, minN, maxN, 1f, 1f, 1f, 1f);
        }
    }

    private Mat4 shikigamiPose(float t, float sx, float sy, float sScale, float sYaw, float sPitch,
                               float tx, float ty, float tScale, float tYaw, float tPitch) {
        float u = easeOutCubic(t);
        float baseX = lerp(u, sx, tx), baseY = lerp(u, sy, ty);
        float spiralRadius = (1.0f - u) * (1.0f - u) * 76.0f * (float) Math.sin(Math.PI * Math.min(1.0f, t * 1.15f));
        float spiralAngle = spinDir * (float) (t * Math.PI * 3.2);
        float cx = baseX + (float) Math.cos(spiralAngle) * spiralRadius;
        float cy = baseY + (float) Math.sin(spiralAngle) * spiralRadius * 0.72f;
        float scale = lerp(easeOutCubic(t), sScale, tScale);
        float rollT = easeOutQuart(t);
        float curRoll = spinDir * (1.0f - rollT) * 1080.0f;
        float env = (float) Math.sin(Math.PI * t);
        float curYaw = lerp(rollT, sYaw, tYaw) + (float) Math.cos(spiralAngle) * env * 38.0f;
        float curPitch = lerp(rollT, sPitch, tPitch) + (float) Math.sin(spiralAngle) * env * 34.0f;
        return buildPanelMatrix(cx, cy, 460.0f, scale, curYaw, curPitch, curRoll);
    }

    private void buildPanelCornerStepIn(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                        boolean shaded, int screenW, int screenH,
                                        boolean exactWorld, float thickness, double minN, double maxN, float t,
                                        float sx, float sy, float sScale, float sYaw, float sPitch,
                                        float tx, float ty, float tScale, float tYaw, float tPitch) {
        double[] fallbackStartMat = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
        double[] targetMat = buildPanelMatrix(tx, ty, 460.0f, tScale, tYaw, tPitch, 0.0f).toColumnMajor();

        float fMinN = (float) minN, fMaxN = (float) maxN;
        float zSpan = Math.max(1e-4f, fMaxN - fMinN);
        float[][] cornerUV = {{0f, 0f}, {1f, 0f}, {1f, 1f}, {0f, 1f}};

        float[] delays = new float[4], durs = new float[4];
        fillCornerTimings(delays, durs);

        MutableVec3[] curBack = new MutableVec3[4], curFront = new MutableVec3[4];
        MutableVec3 b0 = new MutableVec3(), f0 = new MutableVec3();
        MutableVec3 b1 = new MutableVec3(), f1 = new MutableVec3();
        for (int i = 0; i < 4; i++) {
            float u = clamp((t - delays[i]) / durs[i], 0.0f, 1.0f);
            if (!cornerTapPlayed[i] && u >= 0.85f) {
                cornerTapPlayed[i] = true;
                int order = delays[i] == 0.0f ? 0 : delays[i] < 0.20f ? 1 : delays[i] < 0.30f ? 2 : 3;
                sounds.add(new SoundCue(SfxKind.WOODEN_BUTTON_CLICK_ON, 0.95f + order * 0.16f, 0.18f));
            }
            float ease = easeOutBack(u, 1.25f);
            float hopY = -(float) Math.sin(Math.PI * u) * 26.0f;
            float cx = cornerUV[i][0], cy = cornerUV[i][1];

            evalStartVertex(cx, cy, fMinN, screenW, screenH, exactWorld, fallbackStartMat, b0);
            evalStartVertex(cx, cy, fMaxN, screenW, screenH, exactWorld, fallbackStartMat, f0);
            transformMat4(targetMat, cx, cy, fMinN, b1);
            transformMat4(targetMat, cx, cy, fMaxN, f1);

            curBack[i] = new MutableVec3().set(b0).lerp(b1, ease);
            curBack[i].y += hopY;
            curFront[i] = new MutableVec3().set(f0).lerp(f1, ease);
            curFront[i].y += hopY;
        }

        VertexDeformer cornerStep = (lx, ly, lz, vOut) -> {
            float u = clamp(lx, 0.0f, 1.0f), v = clamp(ly, 0.0f, 1.0f);
            float w = clamp((lz - fMinN) / zSpan, 0.0f, 1.0f);
            float w00 = (1f - u) * (1f - v), w10 = u * (1f - v), w11 = u * v, w01 = (1f - u) * v;
            float bx = curBack[0].x * w00 + curBack[1].x * w10 + curBack[2].x * w11 + curBack[3].x * w01;
            float by = curBack[0].y * w00 + curBack[1].y * w10 + curBack[2].y * w11 + curBack[3].y * w01;
            float bz = curBack[0].z * w00 + curBack[1].z * w10 + curBack[2].z * w11 + curBack[3].z * w01;
            float fx = curFront[0].x * w00 + curFront[1].x * w10 + curFront[2].x * w11 + curFront[3].x * w01;
            float fy = curFront[0].y * w00 + curFront[1].y * w10 + curFront[2].y * w11 + curFront[3].y * w01;
            float fz = curFront[0].z * w00 + curFront[1].z * w10 + curFront[2].z * w11 + curFront[3].z * w01;
            vOut.set(lerp(w, bx, fx), lerp(w, by, fy), lerp(w, bz, fz));
        };
        appendDeformedPanelTris(out, screenH, shaded, cornerStep, 8, 8, thickness, minN, maxN, 1f, 1f, 1f, 1f);
    }

    private void buildPanelVanishAndCrash(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                          boolean shaded, int screenW, int screenH,
                                          boolean exactWorld, float thickness, double minN, double maxN, float t,
                                          float sx, float sy, float sScale, float sYaw, float sPitch,
                                          float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (t < 0.16f) {
            if (!startSfxPlayed) {
                startSfxPlayed = true;
                sounds.add(new SoundCue(SfxKind.CHICKEN_EGG, 1.55f, 0.25f));
            }
            float u = t / 0.16f;
            float squashX = 1.0f + 0.35f * (float) Math.sin(Math.PI * u);
            float squashY = Math.max(0.02f, 1.0f - u * u);
            double[] fallback = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
            VertexDeformer vanish = (lx, ly, lz, vOut) -> {
                evalStartVertex(lx, ly, lz, screenW, screenH, exactWorld, fallback, vOut);
                vOut.x = sx + (vOut.x - sx) * squashX;
                vOut.y = sy + (vOut.y - sy) * squashY;
            };
            appendDeformedPanelTris(out, screenH, shaded, vanish, 3, 3, thickness, minN, maxN, 1f, 1f, 1f, 1f - u * 0.4f);
            return;
        }
        if (t < 0.32f) return;

        float[] crash = computeCrashPose(t, screenW, screenH, tx, ty, tScale, tYaw, tPitch, 1.2f, 1.1f, sounds);
        Mat4 mat = buildScaledPanelMatrix(
                crash[0], crash[1], 460.0f,
                tScale * crash[5], tScale * crash[6], tScale,
                crash[2], crash[3], crash[4]);
        appendRigidPanelTris(out, screenH, shaded, mat, thickness, minN, maxN, 1f, 1f, 1f, 1f);
    }

    private void buildPanelEndermanTeleport(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                             boolean shaded, int screenW, int screenH,
                                             boolean exactWorld, float thickness, double minN, double maxN, float t,
                                             float sx, float sy, float sScale, float sYaw, float sPitch,
                                             float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.ENDERMAN_TELEPORT, 1.08f, 0.45f));
        }
        if (!midSfxPlayed && t >= 0.50f) {
            midSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.ENDERMAN_TELEPORT, 0.90f, 0.48f));
        }
        if (!particlesSeeded) {
            particlesSeeded = true;
            seedEndermanParticles(sx, sy, tx, ty, sScale, tScale, activeRng);
        }

        if (t < 0.28f) {
            float u = t / 0.28f;
            float jitterX = ((float) Math.sin(t * 210.0) * 6.0f) * u;
            float scaleX = Math.max(0.04f, 1.0f - u * 0.92f);
            float scaleY = 1.0f + u * 0.75f;
            double[] fallback = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
            VertexDeformer vanish = (lx, ly, lz, vOut) -> {
                evalStartVertex(lx, ly, lz, screenW, screenH, exactWorld, fallback, vOut);
                vOut.x = sx + jitterX + (vOut.x - sx) * scaleX;
                vOut.y = sy + (vOut.y - sy) * scaleY;
            };
            appendDeformedPanelTris(out, screenH, shaded, vanish, 3, 3, thickness, minN, maxN,
                    lerp(u, 1.0f, 0.85f), lerp(u, 1.0f, 0.35f), 1.0f, 1.0f - u * 0.7f);
        } else if (t >= 0.50f) {
            float u = (t - 0.50f) / 0.50f;
            float ease = easeOutBack(u, 1.15f);
            float jitterX = (1.0f - u) * (1.0f - u) * (float) Math.sin(t * 190.0) * 8.0f;
            float scaleX = lerp(ease, 0.08f, 1.0f);
            float scaleY = lerp(easeOutCubic(u), 1.65f, 1.0f);
            float flash = 1.0f - smoothstep(0.0f, 0.55f, u);
            Mat4 mat = buildScaledPanelMatrix(
                    tx + jitterX, ty, 460.0f,
                    tScale * scaleX, tScale * scaleY, tScale,
                    tYaw, tPitch, 0.0f);
            appendRigidPanelTris(out, screenH, shaded, mat, thickness, minN, maxN,
                    lerp(flash, 1.0f, 0.88f), lerp(flash, 1.0f, 0.40f), 1.0f, clamp(u * 2.4f, 0.25f, 1.0f));
        }

        appendPortalParticleTris(out, screenH, t);
    }

    // =========================================================================
    // Roof 6 Styles (Verbatim from original FreePaintEntranceAnimator)
    // =========================================================================

    private void evalStartRoofVertex(float lx, float ly, float lz, int screenW, int screenH,
                                     boolean exactWorld, double[] fallbackMat16, MutableVec3 out) {
        if (exactWorld) {
            Vec proj = anchor.projectCanonicalRoofToGui(lx, ly, lz, screenW, screenH);
            if (proj != null) {
                out.set(proj);
                return;
            }
        }
        transformMat4(fallbackMat16, lx, ly, lz, out);
    }

    private void buildRoofSpinFlyIn(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                    boolean shaded, List<FreePaintRoofGeometry.Quad> quads,
                                    RoofConfig cfg, float pivotY, int screenW, int screenH,
                                    boolean exactWorld, float t,
                                    float sx, float sy, float sScale, float sYaw, float sPitch,
                                    float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.PLAYER_ATTACK_SWEEP, 1.45f, 0.20f));
        }
        float moveT = easeOutCubic(t);
        float ctrlX = (sx + tx) * 0.5f + spinDir * 48.0f;
        float ctrlY = Math.min(sy, ty) - 46.0f;
        float cx = quadBezier(sx, ctrlX, tx, moveT);
        float cy = quadBezier(sy, ctrlY, ty, moveT);
        float swoop = (float) Math.sin(Math.PI * t);
        float curScale = lerp(easeOutBack(t, 1.15f), sScale, tScale) * (1.0f + 0.18f * swoop);

        float spinT = easeInOutCubic(t);
        float curYaw = lerp(spinT, sYaw, tYaw + spinDir * 360.0f);
        float curPitch = lerp(spinT, sPitch, tPitch) + swoop * 18.0f;
        float curRoll = swoop * spinDir * 20.0f;

        Mat4 animMat = buildRoofMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, curRoll, pivotY);
        if (exactWorld && t < 0.22f) {
            float blend = smoothstep(0.0f, 0.22f, t);
            double[] fallbackStart = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY).toColumnMajor();
            double[] animArr = animMat.toColumnMajor();
            MutableVec3 pWorld = new MutableVec3(), pAnim = new MutableVec3();
            VertexDeformer morph = (lx, ly, lz, vOut) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, true, fallbackStart, pWorld);
                transformMat4(animArr, lx, ly, lz, pAnim);
                vOut.set(pWorld).lerp(pAnim, blend);
            };
            appendDeformedRoofTris(out, screenH, shaded, quads, cfg, morph, 2, 2, 1f, 1f, 1f, 1f);
        } else {
            appendRigidRoofTris(out, screenH, shaded, quads, cfg, animMat, 1f, 1f, 1f, 1f);
        }
    }

    private void buildRoofTwistPretzel(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                       boolean shaded, List<FreePaintRoofGeometry.Quad> quads,
                                       RoofConfig cfg, float pivotY, int screenW, int screenH,
                                       boolean exactWorld, float t,
                                       float sx, float sy, float sScale, float sYaw, float sPitch,
                                       float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.WOOL_PLACE, 1.25f, 0.25f));
        }
        if (!landSfxPlayed && t >= 0.78f) {
            landSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.SLIME_JUMP_SMALL, 1.35f, 0.22f));
        }
        float moveT = easeInOutCubic(t);
        float cx = lerp(moveT, sx, tx);
        float cy = lerp(moveT, sy, ty) - (float) Math.sin(Math.PI * t) * 24.0f;
        float curScale = lerp(easeOutCubic(t), sScale, tScale);
        float curYaw = lerp(moveT, sYaw, tYaw) + (float) Math.sin(Math.PI * t) * spinDir * 42.0f;
        float curPitch = lerp(moveT, sPitch, tPitch);

        float twistDeg;
        if (t < 0.74f) {
            float u = t / 0.74f;
            twistDeg = spinDir * 540.0f * (float) Math.pow(Math.sin(Math.PI * u), 1.35);
        } else {
            float u = (t - 0.74f) / 0.26f;
            twistDeg = -spinDir * 28.0f * (float) Math.sin(Math.PI * u) * (1.0f - u);
        }
        float twistRad = (float) Math.toRadians(twistDeg);
        float twistNorm = Math.min(1.0f, Math.abs(twistDeg) / 540.0f);

        double[] baseArr = buildRoofMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, 0.0f, pivotY).toColumnMajor();
        double[] fallbackStart = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY).toColumnMajor();
        float worldBlend = exactWorld ? smoothstep(0.0f, 0.20f, t) : 1.0f;
        MutableVec3 pWorld = new MutableVec3();

        VertexDeformer pretzel = (lx, ly, lz, vOut) -> {
            float dx = lx - FreePaintRoofViewportController.PIVOT_X;
            float dy = ly - pivotY;
            float dz = lz - FreePaintRoofViewportController.PIVOT_Z;
            float waist = 1.0f - 0.34f * twistNorm * (float) Math.sin(Math.PI * clamp(lx, 0.0f, 1.0f));
            float angle = dx * twistRad;
            float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
            float ry = (dy * cos - dz * sin) * waist;
            float rz = (dy * sin + dz * cos) * waist;
            float rx = dx * (1.0f + 0.14f * twistNorm);
            transformMat4(baseArr,
                    FreePaintRoofViewportController.PIVOT_X + rx,
                    pivotY + ry,
                    FreePaintRoofViewportController.PIVOT_Z + rz,
                    vOut);
            if (worldBlend < 0.999f) {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, true, fallbackStart, pWorld);
                vOut.lerp(pWorld, 1.0f - worldBlend);
            }
        };
        appendDeformedRoofTris(out, screenH, shaded, quads, cfg, pretzel, 10, 4, 1f, 1f, 1f, 1f);
    }

    private void buildRoofTouhouShikigami(List<ProceduralMeshSpec.Tri> out,
                                          List<GizmoOverlaySubmission.GizmoPrimitive> gizmos,
                                          List<SoundCue> sounds,
                                          boolean shaded, List<FreePaintRoofGeometry.Quad> quads,
                                          RoofConfig cfg, float pivotY, int screenW, int screenH,
                                          boolean exactWorld, float t,
                                          float sx, float sy, float sScale, float sYaw, float sPitch,
                                          float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.AMETHYST_BLOCK_CHIME, 1.45f, 0.40f));
        }
        if (!landSfxPlayed && t >= 0.72f) {
            landSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.EXPERIENCE_ORB_PICKUP, 1.65f, 0.25f));
        }

        int trailCount = 6;
        for (int k = trailCount; k >= 1; k--) {
            float sampleT = t - k * 0.028f;
            if (sampleT <= 0.0f || sampleT >= 0.96f) continue;
            float alpha = (1.0f - k / (float) (trailCount + 1)) * 0.42f * (1.0f - smoothstep(0.80f, 1.0f, t));
            if (alpha <= 0.02f) continue;
            Mat4 trailMat = roofShikigamiPose(sampleT, pivotY, sx, sy, sScale, sYaw, sPitch, tx, ty, tScale, tYaw, tPitch);
            float gold = (k & 1) == 0 ? 1.0f : 0.72f;
            appendRigidRoofTris(out, screenH, shaded, quads, cfg, trailMat, gold, 0.92f, 1.0f, alpha);
        }

        if (t > 0.46f) {
            float ringT = (t - 0.46f) / 0.54f;
            appendMagicCircleGizmos(gizmos, screenH, tx, ty, 430.0f,
                    tScale * (0.58f + 0.82f * easeOutCubic(ringT)),
                    spinDir * ringT * 140.0f, 1.0f - smoothstep(0.55f, 1.0f, ringT));
        }

        Mat4 mainMat = roofShikigamiPose(t, pivotY, sx, sy, sScale, sYaw, sPitch, tx, ty, tScale, tYaw, tPitch);
        if (exactWorld && t < 0.16f) {
            float blend = smoothstep(0.0f, 0.16f, t);
            double[] fallbackStart = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY).toColumnMajor();
            double[] mainArr = mainMat.toColumnMajor();
            MutableVec3 pWorld = new MutableVec3(), pMain = new MutableVec3();
            VertexDeformer morph = (lx, ly, lz, vOut) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, true, fallbackStart, pWorld);
                transformMat4(mainArr, lx, ly, lz, pMain);
                vOut.set(pWorld).lerp(pMain, blend);
            };
            appendDeformedRoofTris(out, screenH, shaded, quads, cfg, morph, 2, 2, 1f, 1f, 1f, 1f);
        } else {
            appendRigidRoofTris(out, screenH, shaded, quads, cfg, mainMat, 1f, 1f, 1f, 1f);
        }
    }

    private Mat4 roofShikigamiPose(float t, float pivotY,
                                   float sx, float sy, float sScale, float sYaw, float sPitch,
                                   float tx, float ty, float tScale, float tYaw, float tPitch) {
        float u = easeOutCubic(t);
        float baseX = lerp(u, sx, tx), baseY = lerp(u, sy, ty);
        float spiralRadius = (1.0f - u) * (1.0f - u) * 76.0f * (float) Math.sin(Math.PI * Math.min(1.0f, t * 1.15f));
        float spiralAngle = spinDir * (float) (t * Math.PI * 3.2);
        float cx = baseX + (float) Math.cos(spiralAngle) * spiralRadius;
        float cy = baseY + (float) Math.sin(spiralAngle) * spiralRadius * 0.72f;
        float scale = lerp(easeOutCubic(t), sScale, tScale);
        float rollT = easeOutQuart(t);
        float curRoll = spinDir * (1.0f - rollT) * 1080.0f;
        float env = (float) Math.sin(Math.PI * t);
        float curYaw = lerp(rollT, sYaw, tYaw) + (float) Math.cos(spiralAngle) * env * 38.0f;
        float curPitch = lerp(rollT, sPitch, tPitch) + (float) Math.sin(spiralAngle) * env * 34.0f;
        return buildRoofMatrix(cx, cy, 460.0f, scale, curYaw, curPitch, curRoll, pivotY);
    }

    private void buildRoofCornerStepIn(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                       boolean shaded, List<FreePaintRoofGeometry.Quad> quads,
                                       RoofConfig cfg, float pivotY, int screenW, int screenH,
                                       boolean exactWorld, float t,
                                       float sx, float sy, float sScale, float sYaw, float sPitch,
                                       float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (quads.isEmpty()) return;
        double[] fallbackStartMat = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY).toColumnMajor();
        double[] targetMat = buildRoofMatrix(tx, ty, 460.0f, tScale, tYaw, tPitch, 0.0f, pivotY).toColumnMajor();

        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (var q : quads) {
            minX = Math.min(minX, Math.min(Math.min(q.x0(), q.x1()), Math.min(q.x2(), q.x3())));
            maxX = Math.max(maxX, Math.max(Math.max(q.x0(), q.x1()), Math.max(q.x2(), q.x3())));
            minY = Math.min(minY, Math.min(Math.min(q.y0(), q.y1()), Math.min(q.y2(), q.y3())));
            maxY = Math.max(maxY, Math.max(Math.max(q.y0(), q.y1()), Math.max(q.y2(), q.y3())));
            minZ = Math.min(minZ, Math.min(Math.min(q.z0(), q.z1()), Math.min(q.z2(), q.z3())));
            maxZ = Math.max(maxZ, Math.max(Math.max(q.z0(), q.z1()), Math.max(q.z2(), q.z3())));
        }
        float xSpan = Math.max(1e-4f, maxX - minX);
        float ySpan = Math.max(1e-4f, maxY - minY);
        float zSpan = Math.max(1e-4f, maxZ - minZ);
        final float fMinX = minX, fMinY = minY, fMinZ = minZ;

        // 4 plan-view corners: 0=(minX,minZ), 1=(maxX,minZ), 2=(maxX,maxZ), 3=(minX,maxZ)
        float[][] cornerXZ = {{minX, minZ}, {maxX, minZ}, {maxX, maxZ}, {minX, maxZ}};
        float[] delays = new float[4], durs = new float[4];
        fillCornerTimings(delays, durs);

        MutableVec3[] curBot = new MutableVec3[4], curTop = new MutableVec3[4];
        MutableVec3 b0 = new MutableVec3(), t0 = new MutableVec3();
        MutableVec3 b1 = new MutableVec3(), t1 = new MutableVec3();
        for (int i = 0; i < 4; i++) {
            float u = clamp((t - delays[i]) / durs[i], 0.0f, 1.0f);
            if (!cornerTapPlayed[i] && u >= 0.85f) {
                cornerTapPlayed[i] = true;
                int order = delays[i] == 0.0f ? 0 : delays[i] < 0.20f ? 1 : delays[i] < 0.30f ? 2 : 3;
                sounds.add(new SoundCue(SfxKind.WOODEN_BUTTON_CLICK_ON, 0.95f + order * 0.16f, 0.18f));
            }
            float ease = easeOutBack(u, 1.25f);
            float hopY = -(float) Math.sin(Math.PI * u) * 26.0f;
            float cx = cornerXZ[i][0], cz = cornerXZ[i][1];

            evalStartRoofVertex(cx, minY, cz, screenW, screenH, exactWorld, fallbackStartMat, b0);
            evalStartRoofVertex(cx, maxY, cz, screenW, screenH, exactWorld, fallbackStartMat, t0);
            transformMat4(targetMat, cx, minY, cz, b1);
            transformMat4(targetMat, cx, maxY, cz, t1);

            curBot[i] = new MutableVec3().set(b0).lerp(b1, ease);
            curBot[i].y += hopY;
            curTop[i] = new MutableVec3().set(t0).lerp(t1, ease);
            curTop[i].y += hopY;
        }

        VertexDeformer cornerStep = (lx, ly, lz, vOut) -> {
            float u = clamp((lx - fMinX) / xSpan, 0.0f, 1.0f);
            float w = clamp((ly - fMinY) / ySpan, 0.0f, 1.0f);
            float v = clamp((lz - fMinZ) / zSpan, 0.0f, 1.0f);
            float w00 = (1f - u) * (1f - v), w10 = u * (1f - v), w11 = u * v, w01 = (1f - u) * v;
            float bx = curBot[0].x * w00 + curBot[1].x * w10 + curBot[2].x * w11 + curBot[3].x * w01;
            float by = curBot[0].y * w00 + curBot[1].y * w10 + curBot[2].y * w11 + curBot[3].y * w01;
            float bz = curBot[0].z * w00 + curBot[1].z * w10 + curBot[2].z * w11 + curBot[3].z * w01;
            float txp = curTop[0].x * w00 + curTop[1].x * w10 + curTop[2].x * w11 + curTop[3].x * w01;
            float typ = curTop[0].y * w00 + curTop[1].y * w10 + curTop[2].y * w11 + curTop[3].y * w01;
            float tzp = curTop[0].z * w00 + curTop[1].z * w10 + curTop[2].z * w11 + curTop[3].z * w01;
            vOut.set(lerp(w, bx, txp), lerp(w, by, typ), lerp(w, bz, tzp));
        };
        appendDeformedRoofTris(out, screenH, shaded, quads, cfg, cornerStep, 4, 2, 1f, 1f, 1f, 1f);
    }

    private void buildRoofVanishAndCrash(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                         boolean shaded, List<FreePaintRoofGeometry.Quad> quads,
                                         RoofConfig cfg, float pivotY, int screenW, int screenH,
                                         boolean exactWorld, float t,
                                         float sx, float sy, float sScale, float sYaw, float sPitch,
                                         float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (t < 0.16f) {
            if (!startSfxPlayed) {
                startSfxPlayed = true;
                sounds.add(new SoundCue(SfxKind.CHICKEN_EGG, 1.55f, 0.25f));
            }
            float u = t / 0.16f;
            float squashX = 1.0f + 0.35f * (float) Math.sin(Math.PI * u);
            float squashY = Math.max(0.02f, 1.0f - u * u);
            double[] fallback = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY).toColumnMajor();
            VertexDeformer vanish = (lx, ly, lz, vOut) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, exactWorld, fallback, vOut);
                vOut.x = sx + (vOut.x - sx) * squashX;
                vOut.y = sy + (vOut.y - sy) * squashY;
            };
            appendDeformedRoofTris(out, screenH, shaded, quads, cfg, vanish, 2, 2, 1f, 1f, 1f, 1f - u * 0.4f);
            return;
        }
        if (t < 0.32f) return;

        float[] crash = computeCrashPose(t, screenW, screenH, tx, ty, tScale, tYaw, tPitch, 1.35f, 1.25f, sounds);
        Mat4 mat = buildScaledRoofMatrix(
                crash[0], crash[1], 460.0f,
                tScale * crash[5], tScale * crash[6], tScale,
                crash[2], crash[3], crash[4], pivotY);
        appendRigidRoofTris(out, screenH, shaded, quads, cfg, mat, 1f, 1f, 1f, 1f);
    }

    private void buildRoofEndermanTeleport(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                           boolean shaded, List<FreePaintRoofGeometry.Quad> quads,
                                           RoofConfig cfg, float pivotY, int screenW, int screenH,
                                           boolean exactWorld, float t,
                                           float sx, float sy, float sScale, float sYaw, float sPitch,
                                           float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.ENDERMAN_TELEPORT, 1.08f, 0.45f));
        }
        if (!midSfxPlayed && t >= 0.50f) {
            midSfxPlayed = true;
            sounds.add(new SoundCue(SfxKind.ENDERMAN_TELEPORT, 0.90f, 0.48f));
        }
        if (!particlesSeeded) {
            particlesSeeded = true;
            seedEndermanParticles(sx, sy, tx, ty, sScale, tScale, activeRng);
        }

        if (t < 0.28f) {
            float u = t / 0.28f;
            float jitterX = ((float) Math.sin(t * 210.0) * 6.0f) * u;
            float scaleX = Math.max(0.04f, 1.0f - u * 0.92f);
            float scaleY = 1.0f + u * 0.75f;
            double[] fallback = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY).toColumnMajor();
            VertexDeformer vanish = (lx, ly, lz, vOut) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, exactWorld, fallback, vOut);
                vOut.x = sx + jitterX + (vOut.x - sx) * scaleX;
                vOut.y = sy + (vOut.y - sy) * scaleY;
            };
            appendDeformedRoofTris(out, screenH, shaded, quads, cfg, vanish, 2, 2,
                    lerp(u, 1.0f, 0.85f), lerp(u, 1.0f, 0.35f), 1.0f, 1.0f - u * 0.7f);
        } else if (t >= 0.50f) {
            float u = (t - 0.50f) / 0.50f;
            float ease = easeOutBack(u, 1.15f);
            float jitterX = (1.0f - u) * (1.0f - u) * (float) Math.sin(t * 190.0) * 8.0f;
            float scaleX = lerp(ease, 0.08f, 1.0f);
            float scaleY = lerp(easeOutCubic(u), 1.65f, 1.0f);
            float flash = 1.0f - smoothstep(0.0f, 0.55f, u);
            Mat4 mat = buildScaledRoofMatrix(
                    tx + jitterX, ty, 460.0f,
                    tScale * scaleX, tScale * scaleY, tScale,
                    tYaw, tPitch, 0.0f, pivotY);
            appendRigidRoofTris(out, screenH, shaded, quads, cfg, mat,
                    lerp(flash, 1.0f, 0.88f), lerp(flash, 1.0f, 0.40f), 1.0f, clamp(u * 2.4f, 0.25f, 1.0f));
        }

        appendPortalParticleTris(out, screenH, t);
    }

    // =========================================================================
    // Omni 6 Styles (Reusing canonical cuboid transform & shared effects)
    // =========================================================================

    private void buildOmniSpinFlyIn(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                    boolean shaded, List<FreePaintOmniGeometry.Quad> quads,
                                    int screenW, int screenH, boolean exactWorld, float t,
                                    float sx, float sy, float sScale, float sYaw, float sPitch,
                                    float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) { startSfxPlayed = true; sounds.add(new SoundCue(SfxKind.PLAYER_ATTACK_SWEEP, 1.45f, 0.20f)); }
        float moveT = easeOutCubic(t);
        float cx = quadBezier(sx, (sx + tx) * 0.5f + spinDir * 48.0f, tx, moveT);
        float cy = quadBezier(sy, Math.min(sy, ty) - 46.0f, ty, moveT);
        float swoop = (float) Math.sin(Math.PI * t);
        float curScale = lerp(easeOutBack(t, 1.15f), sScale, tScale) * (1.0f + 0.18f * swoop);
        float spinT = easeInOutCubic(t);
        Mat4 animMat = buildPanelMatrix(cx, cy, 460.0f, curScale,
                lerp(spinT, sYaw, tYaw + spinDir * 360.0f),
                lerp(spinT, sPitch, tPitch) + swoop * 18.0f,
                swoop * spinDir * 20.0f);
        if (exactWorld && t < 0.22f) {
            float blend = smoothstep(0.0f, 0.22f, t);
            double[] fb = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
            double[] aa = animMat.toColumnMajor();
            MutableVec3 pw = new MutableVec3(), pa = new MutableVec3();
            VertexDeformer morph = (lx, ly, lz, vOut) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, true, fb, pw);
                transformMat4(aa, lx, ly, lz, pa);
                vOut.set(pw).lerp(pa, blend);
            };
            appendDeformedOmniTris(out, screenH, shaded, quads, morph, 2, 2, 1f, 1f, 1f, 1f);
        } else {
            appendRigidOmniTris(out, screenH, shaded, quads, animMat, 1f, 1f, 1f, 1f);
        }
    }

    private void buildOmniTwistPretzel(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                       boolean shaded, List<FreePaintOmniGeometry.Quad> quads,
                                       int screenW, int screenH, boolean exactWorld, float t,
                                       float sx, float sy, float sScale, float sYaw, float sPitch,
                                       float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) { startSfxPlayed = true; sounds.add(new SoundCue(SfxKind.WOOL_PLACE, 1.25f, 0.25f)); }
        if (!landSfxPlayed && t >= 0.78f) { landSfxPlayed = true; sounds.add(new SoundCue(SfxKind.SLIME_JUMP_SMALL, 1.35f, 0.22f)); }
        float moveT = easeInOutCubic(t);
        float cx = lerp(moveT, sx, tx);
        float cy = lerp(moveT, sy, ty) - (float) Math.sin(Math.PI * t) * 24.0f;
        float curScale = lerp(easeOutCubic(t), sScale, tScale);
        float curYaw = lerp(moveT, sYaw, tYaw) + (float) Math.sin(Math.PI * t) * spinDir * 42.0f;
        float curPitch = lerp(moveT, sPitch, tPitch);
        float twistDeg = (t < 0.74f)
                ? spinDir * 540.0f * (float) Math.pow(Math.sin(Math.PI * (t / 0.74f)), 1.35)
                : -spinDir * 28.0f * (float) Math.sin(Math.PI * ((t - 0.74f) / 0.26f)) * (1.0f - (t - 0.74f) / 0.26f);
        float twistRad = (float) Math.toRadians(twistDeg);
        float twistNorm = Math.min(1.0f, Math.abs(twistDeg) / 540.0f);
        double[] baseArr = buildPanelMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, 0.0f).toColumnMajor();
        double[] fb = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
        float worldBlend = exactWorld ? smoothstep(0.0f, 0.20f, t) : 1.0f;
        MutableVec3 pw = new MutableVec3();
        VertexDeformer pretzel = (lx, ly, lz, vOut) -> {
            float dx = lx - 0.5f, dy = ly - 0.5f, dz = lz - 0.5f;
            float waist = 1.0f - 0.30f * twistNorm * (float) Math.sin(Math.PI * clamp(ly, 0.0f, 1.0f));
            float ang = dy * twistRad;
            float cos = (float) Math.cos(ang), sin = (float) Math.sin(ang);
            transformMat4(baseArr, 0.5f + (dx * cos - dz * sin) * waist,
                    0.5f + dy * (1.0f + 0.14f * twistNorm),
                    0.5f + (dx * sin + dz * cos) * waist, vOut);
            if (worldBlend < 0.999f) {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, true, fb, pw);
                vOut.lerp(pw, 1.0f - worldBlend);
            }
        };
        appendDeformedOmniTris(out, screenH, shaded, quads, pretzel, 6, 6, 1f, 1f, 1f, 1f);
    }

    private void buildOmniTouhouShikigami(List<ProceduralMeshSpec.Tri> out,
                                          List<GizmoOverlaySubmission.GizmoPrimitive> gizmos,
                                          List<SoundCue> sounds, boolean shaded,
                                          List<FreePaintOmniGeometry.Quad> quads,
                                          int screenW, int screenH, boolean exactWorld, float t,
                                          float sx, float sy, float sScale, float sYaw, float sPitch,
                                          float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) { startSfxPlayed = true; sounds.add(new SoundCue(SfxKind.AMETHYST_BLOCK_CHIME, 1.45f, 0.40f)); }
        if (!landSfxPlayed && t >= 0.72f) { landSfxPlayed = true; sounds.add(new SoundCue(SfxKind.EXPERIENCE_ORB_PICKUP, 1.65f, 0.25f)); }
        for (int k = 6; k >= 1; k--) {
            float st = t - k * 0.028f;
            if (st <= 0.0f || st >= 0.96f) continue;
            float alpha = (1.0f - k / 7.0f) * 0.42f * (1.0f - smoothstep(0.80f, 1.0f, t));
            if (alpha <= 0.02f) continue;
            Mat4 trailMat = shikigamiPose(st, sx, sy, sScale, sYaw, sPitch, tx, ty, tScale, tYaw, tPitch);
            appendRigidOmniTris(out, screenH, shaded, quads, trailMat, (k & 1) == 0 ? 1.0f : 0.72f, 0.92f, 1.0f, alpha);
        }
        if (t > 0.46f) {
            float ringT = (t - 0.46f) / 0.54f;
            appendMagicCircleGizmos(gizmos, screenH, tx, ty, 430.0f,
                    tScale * (0.50f + 0.76f * easeOutCubic(ringT)),
                    spinDir * ringT * 140.0f, 1.0f - smoothstep(0.55f, 1.0f, ringT));
        }
        Mat4 mainMat = shikigamiPose(t, sx, sy, sScale, sYaw, sPitch, tx, ty, tScale, tYaw, tPitch);
        if (exactWorld && t < 0.16f) {
            float blend = smoothstep(0.0f, 0.16f, t);
            double[] fb = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
            double[] ma = mainMat.toColumnMajor();
            MutableVec3 pw = new MutableVec3(), pm = new MutableVec3();
            VertexDeformer morph = (lx, ly, lz, vOut) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, true, fb, pw);
                transformMat4(ma, lx, ly, lz, pm);
                vOut.set(pw).lerp(pm, blend);
            };
            appendDeformedOmniTris(out, screenH, shaded, quads, morph, 2, 2, 1f, 1f, 1f, 1f);
        } else {
            appendRigidOmniTris(out, screenH, shaded, quads, mainMat, 1f, 1f, 1f, 1f);
        }
    }

    private void buildOmniCornerStepIn(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                       boolean shaded, List<FreePaintOmniGeometry.Quad> quads,
                                       int screenW, int screenH, boolean exactWorld, float t,
                                       float sx, float sy, float sScale, float sYaw, float sPitch,
                                       float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (quads.isEmpty()) return;
        double[] fbMat = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
        double[] tgtMat = buildPanelMatrix(tx, ty, 460.0f, tScale, tYaw, tPitch, 0.0f).toColumnMajor();
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (var q : quads) {
            minX = Math.min(minX, Math.min(Math.min(q.x0(), q.x1()), Math.min(q.x2(), q.x3())));
            maxX = Math.max(maxX, Math.max(Math.max(q.x0(), q.x1()), Math.max(q.x2(), q.x3())));
            minY = Math.min(minY, Math.min(Math.min(q.y0(), q.y1()), Math.min(q.y2(), q.y3())));
            maxY = Math.max(maxY, Math.max(Math.max(q.y0(), q.y1()), Math.max(q.y2(), q.y3())));
            minZ = Math.min(minZ, Math.min(Math.min(q.z0(), q.z1()), Math.min(q.z2(), q.z3())));
            maxZ = Math.max(maxZ, Math.max(Math.max(q.z0(), q.z1()), Math.max(q.z2(), q.z3())));
        }
        float xSpan = Math.max(1e-4f, maxX - minX), ySpan = Math.max(1e-4f, maxY - minY), zSpan = Math.max(1e-4f, maxZ - minZ);
        final float fMinX = minX, fMinY = minY, fMinZ = minZ;
        float[][] cornerXZ = {{minX, minZ}, {maxX, minZ}, {maxX, maxZ}, {minX, maxZ}};
        float[] delays = new float[4], durs = new float[4];
        fillCornerTimings(delays, durs);
        MutableVec3[] curBot = new MutableVec3[4], curTop = new MutableVec3[4];
        MutableVec3 b0 = new MutableVec3(), t0 = new MutableVec3(), b1 = new MutableVec3(), t1 = new MutableVec3();
        for (int i = 0; i < 4; i++) {
            float u = clamp((t - delays[i]) / durs[i], 0.0f, 1.0f);
            if (!cornerTapPlayed[i] && u >= 0.85f) {
                cornerTapPlayed[i] = true;
                int order = delays[i] == 0.0f ? 0 : delays[i] < 0.20f ? 1 : delays[i] < 0.30f ? 2 : 3;
                sounds.add(new SoundCue(SfxKind.WOODEN_BUTTON_CLICK_ON, 0.95f + order * 0.16f, 0.18f));
            }
            float ease = easeOutBack(u, 1.25f);
            float hopY = -(float) Math.sin(Math.PI * u) * 26.0f;
            float cx = cornerXZ[i][0], cz = cornerXZ[i][1];
            evalStartRoofVertex(cx, minY, cz, screenW, screenH, exactWorld, fbMat, b0);
            evalStartRoofVertex(cx, maxY, cz, screenW, screenH, exactWorld, fbMat, t0);
            transformMat4(tgtMat, cx, minY, cz, b1);
            transformMat4(tgtMat, cx, maxY, cz, t1);
            curBot[i] = new MutableVec3().set(b0).lerp(b1, ease); curBot[i].y += hopY;
            curTop[i] = new MutableVec3().set(t0).lerp(t1, ease); curTop[i].y += hopY;
        }
        VertexDeformer cornerStep = (lx, ly, lz, vOut) -> {
            float u = clamp((lx - fMinX) / xSpan, 0.0f, 1.0f);
            float w = clamp((ly - fMinY) / ySpan, 0.0f, 1.0f);
            float v = clamp((lz - fMinZ) / zSpan, 0.0f, 1.0f);
            float w00 = (1f - u) * (1f - v), w10 = u * (1f - v), w11 = u * v, w01 = (1f - u) * v;
            float bx = curBot[0].x * w00 + curBot[1].x * w10 + curBot[2].x * w11 + curBot[3].x * w01;
            float by = curBot[0].y * w00 + curBot[1].y * w10 + curBot[2].y * w11 + curBot[3].y * w01;
            float bz = curBot[0].z * w00 + curBot[1].z * w10 + curBot[2].z * w11 + curBot[3].z * w01;
            float txp = curTop[0].x * w00 + curTop[1].x * w10 + curTop[2].x * w11 + curTop[3].x * w01;
            float typ = curTop[0].y * w00 + curTop[1].y * w10 + curTop[2].y * w11 + curTop[3].y * w01;
            float tzp = curTop[0].z * w00 + curTop[1].z * w10 + curTop[2].z * w11 + curTop[3].z * w01;
            vOut.set(lerp(w, bx, txp), lerp(w, by, typ), lerp(w, bz, tzp));
        };
        appendDeformedOmniTris(out, screenH, shaded, quads, cornerStep, 4, 4, 1f, 1f, 1f, 1f);
    }

    private void buildOmniVanishAndCrash(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                         boolean shaded, List<FreePaintOmniGeometry.Quad> quads,
                                         int screenW, int screenH, boolean exactWorld, float t,
                                         float sx, float sy, float sScale, float sYaw, float sPitch,
                                         float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (t < 0.16f) {
            if (!startSfxPlayed) { startSfxPlayed = true; sounds.add(new SoundCue(SfxKind.CHICKEN_EGG, 1.55f, 0.25f)); }
            float u = t / 0.16f;
            float squashX = 1.0f + 0.35f * (float) Math.sin(Math.PI * u);
            float squashY = Math.max(0.02f, 1.0f - u * u);
            double[] fb = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
            VertexDeformer vanish = (lx, ly, lz, vOut) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, exactWorld, fb, vOut);
                vOut.x = sx + (vOut.x - sx) * squashX;
                vOut.y = sy + (vOut.y - sy) * squashY;
            };
            appendDeformedOmniTris(out, screenH, shaded, quads, vanish, 2, 2, 1f, 1f, 1f, 1f - u * 0.4f);
            return;
        }
        if (t < 0.32f) return;
        float[] crash = computeCrashPose(t, screenW, screenH, tx, ty, tScale, tYaw, tPitch, 1.25f, 1.15f, sounds);
        Mat4 mat = buildScaledPanelMatrix(crash[0], crash[1], 460.0f,
                tScale * crash[5], tScale * crash[6], tScale, crash[2], crash[3], crash[4]);
        appendRigidOmniTris(out, screenH, shaded, quads, mat, 1f, 1f, 1f, 1f);
    }

    private void buildOmniEndermanTeleport(List<ProceduralMeshSpec.Tri> out, List<SoundCue> sounds,
                                           boolean shaded, List<FreePaintOmniGeometry.Quad> quads,
                                           int screenW, int screenH, boolean exactWorld, float t,
                                           float sx, float sy, float sScale, float sYaw, float sPitch,
                                           float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) { startSfxPlayed = true; sounds.add(new SoundCue(SfxKind.ENDERMAN_TELEPORT, 1.08f, 0.45f)); }
        if (!midSfxPlayed && t >= 0.50f) { midSfxPlayed = true; sounds.add(new SoundCue(SfxKind.ENDERMAN_TELEPORT, 0.90f, 0.48f)); }
        if (!particlesSeeded) { particlesSeeded = true; seedEndermanParticles(sx, sy, tx, ty, sScale, tScale, activeRng); }
        if (t < 0.28f) {
            float u = t / 0.28f;
            float jitterX = ((float) Math.sin(t * 210.0) * 6.0f) * u;
            float scaleX = Math.max(0.04f, 1.0f - u * 0.92f), scaleY = 1.0f + u * 0.75f;
            double[] fb = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f).toColumnMajor();
            VertexDeformer vanish = (lx, ly, lz, vOut) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, exactWorld, fb, vOut);
                vOut.x = sx + jitterX + (vOut.x - sx) * scaleX;
                vOut.y = sy + (vOut.y - sy) * scaleY;
            };
            appendDeformedOmniTris(out, screenH, shaded, quads, vanish, 2, 2,
                    lerp(u, 1.0f, 0.85f), lerp(u, 1.0f, 0.35f), 1.0f, 1.0f - u * 0.7f);
        } else if (t >= 0.50f) {
            float u = (t - 0.50f) / 0.50f;
            float ease = easeOutBack(u, 1.15f);
            float jitterX = (1.0f - u) * (1.0f - u) * (float) Math.sin(t * 190.0) * 8.0f;
            float scaleX = lerp(ease, 0.08f, 1.0f), scaleY = lerp(easeOutCubic(u), 1.65f, 1.0f);
            float flash = 1.0f - smoothstep(0.0f, 0.55f, u);
            Mat4 mat = buildScaledPanelMatrix(tx + jitterX, ty, 460.0f,
                    tScale * scaleX, tScale * scaleY, tScale, tYaw, tPitch, 0.0f);
            appendRigidOmniTris(out, screenH, shaded, quads, mat,
                    lerp(flash, 1.0f, 0.88f), lerp(flash, 1.0f, 0.40f), 1.0f, clamp(u * 2.4f, 0.25f, 1.0f));
        }
        appendPortalParticleTris(out, screenH, t);
    }

    private void fillCornerTimings(float[] delays, float[] durs) {
        for (int i = 0; i < 4; i++) {
            int diff = Math.abs(i - leadCorner);
            int dist = Math.min(diff, 4 - diff);
            if (dist == 0) {
                delays[i] = 0.00f;
                durs[i] = 0.44f;
            } else if (dist == 1) {
                boolean firstAdj = ((leadCorner + 1) % 4) == i;
                delays[i] = firstAdj ? 0.16f : 0.25f;
                durs[i] = 0.44f;
            } else {
                delays[i] = 0.38f;
                durs[i] = 0.52f;
            }
        }
    }

    private float[] computeCrashPose(float t, int screenW, int screenH,
                                     float tx, float ty, float tScale, float tYaw, float tPitch,
                                     float sideMul, float botMul, List<SoundCue> sounds) {
        float u = (t - 0.32f) / 0.68f;
        float offX, offY;
        switch (crashEdge) {
            case 0 -> { offX = tx + spinDir * 45.0f; offY = -tScale * sideMul; }
            case 1 -> { offX = -tScale * sideMul; offY = ty - 70.0f; }
            case 2 -> { offX = screenW + tScale * sideMul; offY = ty - 70.0f; }
            default -> { offX = tx + spinDir * 60.0f; offY = screenH + tScale * botMul; }
        }
        float cx, cy, curYaw, curPitch, curRoll, sxMul = 1.0f, syMul = 1.0f;
        if (u < 0.56f) {
            float f = u / 0.56f;
            cx = lerp(easeOutQuad(f), offX, tx);
            cy = (crashEdge == 3) ? quadBezier(offY, ty - 90.0f, ty, f) : lerp(f * f, offY, ty);
            curYaw = tYaw + spinDir * (1.0f - f) * 430.0f;
            curPitch = tPitch + (1.0f - f) * 280.0f;
            curRoll = spinDir * (1.0f - f) * 510.0f;
        } else {
            if (!landSfxPlayed) {
                landSfxPlayed = true;
                sounds.add(new SoundCue(SfxKind.PLAYER_SMALL_FALL, 1.08f, 0.36f));
            }
            float b = (u - 0.56f) / 0.44f;
            float bounce = (float) Math.abs(Math.sin(b * Math.PI * 2.0)) * (1.0f - b) * (1.0f - b);
            float impactSquash = (float) Math.exp(-b * 7.5) * (float) Math.cos(b * Math.PI * 4.0);
            cx = tx + (float) Math.sin(b * Math.PI * 5.0) * (1.0f - b) * 4.0f;
            cy = ty - bounce * 36.0f;
            sxMul = 1.0f + 0.20f * Math.max(0.0f, impactSquash);
            syMul = 1.0f - 0.18f * Math.max(0.0f, impactSquash);
            float recover = smoothstep(0.0f, 1.0f, b);
            curYaw = lerp(recover, tYaw + spinDir * 35.0f, tYaw);
            curPitch = lerp(recover, tPitch - 28.0f, tPitch);
            curRoll = lerp(recover, spinDir * 24.0f, 0.0f);
        }
        return new float[]{cx, cy, curYaw, curPitch, curRoll, sxMul, syMul};
    }

    /**
     * Emits the exact 72-line 8-point Touhou magic circle (32-seg outer gold ring, 32-seg inner cyan ring,
     * and 2 rotated squares 45° apart) as Channel E {@link GizmoOverlaySubmission.GizmoPrimitive} lines.
     */
    public static void appendMagicCircleGizmos(List<GizmoOverlaySubmission.GizmoPrimitive> out, int screenH,
                                               float cx, float cy, float z, float radius, float rotDeg, float alpha) {
        if (out == null
                || !Float.isFinite(cx) || !Float.isFinite(cy) || !Float.isFinite(z)
                || !Float.isFinite(radius) || radius <= 0.0f
                || !Float.isFinite(rotDeg) || !Float.isFinite(alpha)) {
            return;
        }
        float safeAlpha = clamp(alpha, 0.0f, 1.0f);
        if (safeAlpha <= 0.01f) return;
        int aGold = Math.round(safeAlpha * 210.0f);
        int aCyan = Math.round(safeAlpha * 165.0f);
        int colGold = (aGold << 24) | 0xFFE88A;
        int colCyan = (aCyan << 24) | 0x7AE8FF;
        float rot = (float) Math.toRadians(rotDeg);
        double vz = clamp(z - 460.0f - 36.0f, -490.0f, 490.0f);

        int segs = 32;
        for (int i = 0; i < segs; i++) {
            float a0 = rot + (float) (i * 2.0 * Math.PI / segs);
            float a1 = rot + (float) ((i + 1) * 2.0 * Math.PI / segs);
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    new Vec(cx + Math.cos(a0) * radius, screenH - (cy + Math.sin(a0) * radius), vz),
                    new Vec(cx + Math.cos(a1) * radius, screenH - (cy + Math.sin(a1) * radius), vz),
                    colGold, 2.0f, true));
            float rIn = radius * 0.78f;
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    new Vec(cx + Math.cos(a0) * rIn, screenH - (cy + Math.sin(a0) * rIn), vz),
                    new Vec(cx + Math.cos(a1) * rIn, screenH - (cy + Math.sin(a1) * rIn), vz),
                    colCyan, 2.0f, true));
        }
        for (int sq = 0; sq < 2; sq++) {
            float offset = rot + sq * (float) (Math.PI * 0.25);
            int col = sq == 0 ? colGold : colCyan;
            float rSq = radius * 0.96f;
            for (int i = 0; i < 4; i++) {
                float a0 = offset + i * (float) (Math.PI * 0.5);
                float a1 = offset + (i + 1) * (float) (Math.PI * 0.5);
                out.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                        new Vec(cx + Math.cos(a0) * rSq, screenH - (cy + Math.sin(a0) * rSq), vz),
                        new Vec(cx + Math.cos(a1) * rSq, screenH - (cy + Math.sin(a1) * rSq), vz),
                        col, 2.0f, true));
            }
        }
    }

    private void seedEndermanParticles(float sx, float sy, float tx, float ty,
                                       float sScale, float tScale, RandomGenerator rng) {
        int[] palette = {0xCC44FF, 0x9B28E8, 0xE678FF, 0x6E1CB8, 0xF3B0FF};
        // Burst 1: 36 departure explosion particles from world anchor
        for (int i = 0; i < GUI_BURST1_DEPARTURE_COUNT; i++) {
            PortalParticle p = new PortalParticle();
            double ang = rng.nextDouble() * Math.PI * 2.0;
            float spd = (float) (35.0 + rng.nextDouble() * 140.0);
            p.x = sx + (float) ((rng.nextDouble() - 0.5) * sScale * 0.7);
            p.y = sy + (float) ((rng.nextDouble() - 0.5) * sScale * 0.7);
            p.vx = (float) Math.cos(ang) * spd;
            p.vy = (float) Math.sin(ang) * spd - 20.0f;
            p.size = (float) (2.5 + rng.nextDouble() * 4.5);
            p.bornT = (float) (rng.nextDouble() * 0.08);
            p.lifeT = (float) (0.30 + rng.nextDouble() * 0.25);
            p.rgb = palette[rng.nextInt(palette.length)];
            p.inward = false;
            particles.add(p);
        }
        // Burst 2: 32 inward swirl particles into viewport before appearance
        for (int i = 0; i < GUI_BURST2_SWIRL_COUNT; i++) {
            PortalParticle p = new PortalParticle();
            double ang = rng.nextDouble() * Math.PI * 2.0;
            float rad = (float) (tScale * (0.65 + rng.nextDouble() * 0.95));
            p.originX = tx + (float) Math.cos(ang) * rad;
            p.originY = ty + (float) Math.sin(ang) * rad;
            p.x = tx;
            p.y = ty;
            p.size = (float) (2.2 + rng.nextDouble() * 4.0);
            p.bornT = (float) (0.22 + rng.nextDouble() * 0.14);
            p.lifeT = 0.28f;
            p.rgb = palette[rng.nextInt(palette.length)];
            p.inward = true;
            particles.add(p);
        }
        // Burst 3: 38 arrival explosion particles out of viewport center (total = 106 verbatim!)
        for (int i = 0; i < GUI_BURST3_ARRIVAL_COUNT; i++) {
            PortalParticle p = new PortalParticle();
            double ang = rng.nextDouble() * Math.PI * 2.0;
            float spd = (float) (40.0 + rng.nextDouble() * 155.0);
            p.x = tx + (float) ((rng.nextDouble() - 0.5) * tScale * 0.55);
            p.y = ty + (float) ((rng.nextDouble() - 0.5) * tScale * 0.55);
            p.vx = (float) Math.cos(ang) * spd;
            p.vy = (float) Math.sin(ang) * spd - 15.0f;
            p.size = (float) (2.5 + rng.nextDouble() * 4.8);
            p.bornT = 0.50f + (float) (rng.nextDouble() * 0.06);
            p.lifeT = (float) (0.32 + rng.nextDouble() * 0.22);
            p.rgb = palette[rng.nextInt(palette.length)];
            p.inward = false;
            particles.add(p);
        }
    }

    private void appendPortalParticleTris(List<ProceduralMeshSpec.Tri> out, int screenH, float t) {
        int fid = out.size();
        for (PortalParticle p : particles) {
            float age = (t - p.bornT) / p.lifeT;
            if (age < 0.0f || age > 1.0f) continue;
            float px, py, alpha, sz;
            if (p.inward) {
                float ease = easeInQuad(age);
                float swirl = (1.0f - ease) * 1.4f;
                float dx = p.originX - p.x, dy = p.originY - p.y;
                float cos = (float) Math.cos(swirl), sin = (float) Math.sin(swirl);
                px = p.x + (dx * cos - dy * sin) * (1.0f - ease);
                py = p.y + (dx * sin + dy * cos) * (1.0f - ease);
                alpha = (float) Math.sin(Math.PI * age) * 0.92f;
                sz = p.size * (0.5f + 0.6f * (1.0f - age));
            } else {
                float ease = easeOutQuad(age);
                px = p.x + p.vx * ease * 0.45f;
                py = p.y + p.vy * ease * 0.45f + age * age * 28.0f;
                alpha = (1.0f - age) * 0.95f;
                sz = p.size * (1.0f - age * 0.55f);
            }
            int a = Math.round(clamp(alpha, 0.0f, 1.0f) * 255.0f);
            if (a <= 2) continue;
            int argb = (a << 24) | (p.rgb & 0xFFFFFF);
            float hs = sz * 0.5f;
            double x0 = px - hs, x1 = px + hs;
            double yTop = screenH - (py - hs);
            double yBot = screenH - (py + hs);
            double vz = 300.0;
            out.add(new ProceduralMeshSpec.Tri(fid,
                    x0, yTop, vz, 0, 0, 1, 0, 0,
                    x0, yBot, vz, 0, 0, 1, 0, 1,
                    x1, yBot, vz, 0, 0, 1, 1, 1,
                    "solid", argb, true));
            out.add(new ProceduralMeshSpec.Tri(fid++,
                    x0, yTop, vz, 0, 0, 1, 0, 0,
                    x1, yBot, vz, 0, 0, 1, 1, 1,
                    x1, yTop, vz, 0, 0, 1, 1, 0,
                    "solid", argb, true));
        }
    }

    private void queueWorldPortalParticles(Vec worldPos, RandomGenerator rng) {
        if (worldPos == null) return;
        for (int i = 0; i < WORLD_PORTAL_PARTICLE_COUNT; i++) {
            double ox = (rng.nextDouble() - 0.5) * 0.9;
            double oy = (rng.nextDouble() - 0.5) * 0.9;
            double oz = (rng.nextDouble() - 0.5) * 0.9;
            double vx = (rng.nextDouble() - 0.5) * 0.6;
            double vy = (rng.nextDouble() - 0.5) * 0.6;
            double vz = (rng.nextDouble() - 0.5) * 0.6;
            pendingWorldParticles.add(new WorldParticleCue(
                    PARTICLE_PORTAL,
                    worldPos.x() + ox, worldPos.y() + oy, worldPos.z() + oz,
                    vx, vy, vz));
        }
    }

    // =========================================================================
    // Shared Rigid & Subdivided Deformed Mesh Builders (100% Pure Java + Mat4 + API-6)
    // =========================================================================

    public static Mat4 buildPanelMatrix(float cx, float cy, float cz, float scale,
                                        float yawDeg, float pitchDeg, float rollDeg) {
        return buildScaledPanelMatrix(cx, cy, cz, scale, scale, scale, yawDeg, pitchDeg, rollDeg);
    }

    public static Mat4 buildScaledPanelMatrix(float cx, float cy, float cz,
                                              float scaleX, float scaleY, float scaleZ,
                                              float yawDeg, float pitchDeg, float rollDeg) {
        return Mat4.translation(cx, cy, cz)
                .mul(Mat4.scale(scaleX, -scaleY, scaleZ))
                .mul(Mat4.rotationZ(Math.toRadians(rollDeg)))
                .mul(Mat4.rotationX(Math.toRadians(pitchDeg)))
                .mul(Mat4.rotationY(Math.toRadians(yawDeg)))
                .mul(Mat4.translation(-0.5, -0.5, -0.5));
    }

    public static Mat4 buildRoofMatrix(float cx, float cy, float cz, float scale,
                                       float yawDeg, float pitchDeg, float rollDeg, float pivotY) {
        return buildScaledRoofMatrix(cx, cy, cz, scale, scale, scale, yawDeg, pitchDeg, rollDeg, pivotY);
    }

    public static Mat4 buildScaledRoofMatrix(float cx, float cy, float cz,
                                             float scaleX, float scaleY, float scaleZ,
                                             float yawDeg, float pitchDeg, float rollDeg, float pivotY) {
        return Mat4.translation(cx, cy, cz)
                .mul(Mat4.scale(scaleX, -scaleY, scaleZ))
                .mul(Mat4.rotationZ(Math.toRadians(rollDeg)))
                .mul(Mat4.rotationX(Math.toRadians(pitchDeg)))
                .mul(Mat4.rotationY(Math.toRadians(yawDeg)))
                .mul(Mat4.translation(
                        -FreePaintRoofViewportController.PIVOT_X,
                        -pivotY,
                        -FreePaintRoofViewportController.PIVOT_Z));
    }

    public static void appendRigidPanelTris(List<ProceduralMeshSpec.Tri> out, int screenH, boolean shaded,
                                            Mat4 mat, float thickness, double minN, double maxN,
                                            float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        boolean trans = a < 255;
        double[] m = mat.toColumnMajor();
        MutableVec3 p0 = new MutableVec3(), p1 = new MutableVec3(), p2 = new MutableVec3(), p3 = new MutableVec3();
        for (PaintFace face : PaintFace.values()) {
            float shade = shaded ? FreePaintViewportController.faceShade(face) : 1.0f;
            int argb = packArgb(a, shade * rMul, shade * gMul, shade * bMul);
            float u1 = face.maxU(thickness), v1 = face.maxV(thickness);
            double[] c = PaintFaceMath.localQuadCorners(Face.SOUTH, face, minN, maxN);
            transformMat4(m, (float) c[0], (float) c[1], (float) c[2], p0);
            transformMat4(m, (float) c[3], (float) c[4], (float) c[5], p1);
            transformMat4(m, (float) c[6], (float) c[7], (float) c[8], p2);
            transformMat4(m, (float) c[9], (float) c[10], (float) c[11], p3);
            emitScreenQuad(out, screenH, p0, 0f, 0f, p1, 0f, v1, p2, u1, v1, p3, u1, 0f,
                    FreePaintViewportController.previewMaterialId(face), argb, trans, false);
        }
    }

    public static void appendDeformedPanelTris(List<ProceduralMeshSpec.Tri> out, int screenH, boolean shaded,
                                               VertexDeformer deformer, int segsU, int segsV, float thickness,
                                               double minN, double maxN,
                                               float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        boolean trans = a < 255;
        MutableVec3 p00 = new MutableVec3(), p01 = new MutableVec3(), p11 = new MutableVec3(), p10 = new MutableVec3();
        for (PaintFace face : PaintFace.values()) {
            float shade = shaded ? FreePaintViewportController.faceShade(face) : 1.0f;
            int argb = packArgb(a, shade * rMul, shade * gMul, shade * bMul);
            float maxU = face.maxU(thickness), maxV = face.maxV(thickness);
            double[] c = PaintFaceMath.localQuadCorners(Face.SOUTH, face, minN, maxN);
            String mat = FreePaintViewportController.previewMaterialId(face);
            int su = face.isSide() ? Math.max(2, segsU / 2) : segsU;
            int sv = face.isSide() ? Math.max(2, segsV / 2) : segsV;
            for (int iy = 0; iy < sv; iy++) {
                float fv0 = (float) iy / sv, fv1 = (float) (iy + 1) / sv;
                float tv0 = fv0 * maxV, tv1 = fv1 * maxV;
                for (int ix = 0; ix < su; ix++) {
                    float fu0 = (float) ix / su, fu1 = (float) (ix + 1) / su;
                    float tu0 = fu0 * maxU, tu1 = fu1 * maxU;
                    evalCornerDeformed(c, fu0, fv0, deformer, p00);
                    evalCornerDeformed(c, fu0, fv1, deformer, p01);
                    evalCornerDeformed(c, fu1, fv1, deformer, p11);
                    evalCornerDeformed(c, fu1, fv0, deformer, p10);
                    // Double-sided when opaque matches original disabled culling for 540° pretzel twist
                    emitScreenQuad(out, screenH, p00, tu0, tv0, p01, tu0, tv1, p11, tu1, tv1, p10, tu1, tv0,
                            mat, argb, trans, !trans);
                }
            }
        }
    }

    public static void appendRigidRoofTris(List<ProceduralMeshSpec.Tri> out, int screenH,
                                           boolean shaded, List<FreePaintRoofGeometry.Quad> quads,
                                           RoofConfig cfg, Mat4 mat,
                                           float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        boolean trans = a < 255;
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        int edgeRgb = safeCfg.edgeColorRgb(), gutterRgb = safeCfg.gutterColorRgb();
        double[] m = mat.toColumnMajor();
        MutableVec3 p0 = new MutableVec3(), p1 = new MutableVec3(), p2 = new MutableVec3(), p3 = new MutableVec3();
        for (var q : quads) {
            String matId;
            float cr = 1f, cg = 1f, cb = 1f;
            if (q.kind() == FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE && q.slot() != null) {
                matId = FreePaintRoofViewportController.roofPreviewMaterialId(q.slot());
            } else if (q.kind() == FreePaintRoofGeometry.QuadKind.GUTTER_SOLID) {
                matId = "solid";
                cr = ((gutterRgb >>> 16) & 0xFF) / 255f;
                cg = ((gutterRgb >>> 8) & 0xFF) / 255f;
                cb = (gutterRgb & 0xFF) / 255f;
            } else {
                matId = "solid";
                cr = ((edgeRgb >>> 16) & 0xFF) / 255f;
                cg = ((edgeRgb >>> 8) & 0xFF) / 255f;
                cb = (edgeRgb & 0xFF) / 255f;
            }
            float shade = FreePaintRoofViewportController.computeShade(q.nx(), q.ny(), q.nz(), shaded);
            int argb = packArgb(a, cr * shade * rMul, cg * shade * gMul, cb * shade * bMul);
            transformMat4(m, q.x0(), q.y0(), q.z0(), p0);
            transformMat4(m, q.x1(), q.y1(), q.z1(), p1);
            transformMat4(m, q.x2(), q.y2(), q.z2(), p2);
            transformMat4(m, q.x3(), q.y3(), q.z3(), p3);
            emitScreenQuad(out, screenH, p0, q.u0(), q.v0(), p1, q.u1(), q.v1(),
                    p2, q.u2(), q.v2(), p3, q.u3(), q.v3(), matId, argb, trans, false);
        }
    }

    public static void appendDeformedRoofTris(List<ProceduralMeshSpec.Tri> out, int screenH,
                                              boolean shaded, List<FreePaintRoofGeometry.Quad> quads,
                                              RoofConfig cfg, VertexDeformer deformer, int segsU, int segsV,
                                              float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        boolean trans = a < 255;
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        int edgeRgb = safeCfg.edgeColorRgb(), gutterRgb = safeCfg.gutterColorRgb();
        MutableVec3 p00 = new MutableVec3(), p01 = new MutableVec3(), p11 = new MutableVec3(), p10 = new MutableVec3();
        for (var q : quads) {
            boolean isTextured = q.kind() == FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE && q.slot() != null;
            String matId;
            float cr = 1f, cg = 1f, cb = 1f;
            if (isTextured) {
                matId = FreePaintRoofViewportController.roofPreviewMaterialId(q.slot());
            } else if (q.kind() == FreePaintRoofGeometry.QuadKind.GUTTER_SOLID) {
                matId = "solid";
                cr = ((gutterRgb >>> 16) & 0xFF) / 255f;
                cg = ((gutterRgb >>> 8) & 0xFF) / 255f;
                cb = (gutterRgb & 0xFF) / 255f;
            } else {
                matId = "solid";
                cr = ((edgeRgb >>> 16) & 0xFF) / 255f;
                cg = ((edgeRgb >>> 8) & 0xFF) / 255f;
                cb = (edgeRgb & 0xFF) / 255f;
            }
            float shade = FreePaintRoofViewportController.computeShade(q.nx(), q.ny(), q.nz(), shaded);
            int argb = packArgb(a, cr * shade * rMul, cg * shade * gMul, cb * shade * bMul);
            int su = isTextured ? segsU : Math.max(2, segsU / 3);
            int sv = isTextured ? segsV : Math.max(1, segsV / 2);
            for (int iy = 0; iy < sv; iy++) {
                float fv0 = (float) iy / sv, fv1 = (float) (iy + 1) / sv;
                for (int ix = 0; ix < su; ix++) {
                    float fu0 = (float) ix / su, fu1 = (float) (ix + 1) / su;
                    evalRoofQuadDeformed(q, fu0, fv0, deformer, p00);
                    evalRoofQuadDeformed(q, fu0, fv1, deformer, p01);
                    evalRoofQuadDeformed(q, fu1, fv1, deformer, p11);
                    evalRoofQuadDeformed(q, fu1, fv0, deformer, p10);
                    float u00 = bilerp(q.u0(), q.u3(), q.u1(), q.u2(), fu0, fv0);
                    float v00 = bilerp(q.v0(), q.v3(), q.v1(), q.v2(), fu0, fv0);
                    float u01 = bilerp(q.u0(), q.u3(), q.u1(), q.u2(), fu0, fv1);
                    float v01 = bilerp(q.v0(), q.v3(), q.v1(), q.v2(), fu0, fv1);
                    float u11 = bilerp(q.u0(), q.u3(), q.u1(), q.u2(), fu1, fv1);
                    float v11 = bilerp(q.v0(), q.v3(), q.v1(), q.v2(), fu1, fv1);
                    float u10 = bilerp(q.u0(), q.u3(), q.u1(), q.u2(), fu1, fv0);
                    float v10 = bilerp(q.v0(), q.v3(), q.v1(), q.v2(), fu1, fv0);
                    emitScreenQuad(out, screenH, p00, u00, v00, p01, u01, v01, p11, u11, v11, p10, u10, v10,
                            matId, argb, trans, !trans);
                }
            }
        }
    }

    public static void appendRigidOmniTris(List<ProceduralMeshSpec.Tri> out, int screenH,
                                           boolean shaded, List<FreePaintOmniGeometry.Quad> quads,
                                           Mat4 mat, float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        boolean trans = a < 255;
        double[] m = mat.toColumnMajor();
        MutableVec3 p0 = new MutableVec3(), p1 = new MutableVec3(), p2 = new MutableVec3(), p3 = new MutableVec3();
        for (var q : quads) {
            float shade = shaded ? FreePaintOmniViewportController.faceShade(q.face()) : 1.0f;
            int argb = packArgb(a, shade * rMul, shade * gMul, shade * bMul);
            transformMat4(m, q.x0(), q.y0(), q.z0(), p0);
            transformMat4(m, q.x1(), q.y1(), q.z1(), p1);
            transformMat4(m, q.x2(), q.y2(), q.z2(), p2);
            transformMat4(m, q.x3(), q.y3(), q.z3(), p3);
            emitScreenQuad(out, screenH, p0, q.u0(), q.v0(), p1, q.u1(), q.v1(),
                    p2, q.u2(), q.v2(), p3, q.u3(), q.v3(),
                    FreePaintOmniViewportController.omniPreviewMaterialId(q.face()), argb, trans, false);
        }
    }

    public static void appendDeformedOmniTris(List<ProceduralMeshSpec.Tri> out, int screenH,
                                              boolean shaded, List<FreePaintOmniGeometry.Quad> quads,
                                              VertexDeformer deformer, int segsU, int segsV,
                                              float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        boolean trans = a < 255;
        MutableVec3 p00 = new MutableVec3(), p01 = new MutableVec3(), p11 = new MutableVec3(), p10 = new MutableVec3();
        for (var q : quads) {
            float shade = shaded ? FreePaintOmniViewportController.faceShade(q.face()) : 1.0f;
            int argb = packArgb(a, shade * rMul, shade * gMul, shade * bMul);
            String matId = FreePaintOmniViewportController.omniPreviewMaterialId(q.face());
            for (int iy = 0; iy < segsV; iy++) {
                float fv0 = (float) iy / segsV, fv1 = (float) (iy + 1) / segsV;
                for (int ix = 0; ix < segsU; ix++) {
                    float fu0 = (float) ix / segsU, fu1 = (float) (ix + 1) / segsU;
                    evalOmniQuadDeformed(q, fu0, fv0, deformer, p00);
                    evalOmniQuadDeformed(q, fu0, fv1, deformer, p01);
                    evalOmniQuadDeformed(q, fu1, fv1, deformer, p11);
                    evalOmniQuadDeformed(q, fu1, fv0, deformer, p10);
                    float u00 = bilerp(q.u0(), q.u3(), q.u1(), q.u2(), fu0, fv0);
                    float v00 = bilerp(q.v0(), q.v3(), q.v1(), q.v2(), fu0, fv0);
                    float u01 = bilerp(q.u0(), q.u3(), q.u1(), q.u2(), fu0, fv1);
                    float v01 = bilerp(q.v0(), q.v3(), q.v1(), q.v2(), fu0, fv1);
                    float u11 = bilerp(q.u0(), q.u3(), q.u1(), q.u2(), fu1, fv1);
                    float v11 = bilerp(q.v0(), q.v3(), q.v1(), q.v2(), fu1, fv1);
                    float u10 = bilerp(q.u0(), q.u3(), q.u1(), q.u2(), fu1, fv0);
                    float v10 = bilerp(q.v0(), q.v3(), q.v1(), q.v2(), fu1, fv0);
                    emitScreenQuad(out, screenH, p00, u00, v00, p01, u01, v01, p11, u11, v11, p10, u10, v10,
                            matId, argb, trans, !trans);
                }
            }
        }
    }

    private static void evalOmniQuadDeformed(FreePaintOmniGeometry.Quad q, float u, float v,
                                             VertexDeformer deformer, MutableVec3 out) {
        float lx = bilerp(q.x0(), q.x3(), q.x1(), q.x2(), u, v);
        float ly = bilerp(q.y0(), q.y3(), q.y1(), q.y2(), u, v);
        float lz = bilerp(q.z0(), q.z3(), q.z1(), q.z2(), u, v);
        deformer.deform(lx, ly, lz, out);
    }

    private static void emitScreenQuad(List<ProceduralMeshSpec.Tri> out, int screenH,
                                       MutableVec3 p0, float u0, float v0,
                                       MutableVec3 p1, float u1, float v1,
                                       MutableVec3 p2, float u2, float v2,
                                       MutableVec3 p3, float u3, float v3,
                                       String mat, int argb, boolean trans, boolean doubleSided) {
        double x0 = p0.x, y0 = screenH - p0.y, z0 = clamp(p0.z - 460.0f, -490.0f, 490.0f);
        double x1 = p1.x, y1 = screenH - p1.y, z1 = clamp(p1.z - 460.0f, -490.0f, 490.0f);
        double x2 = p2.x, y2 = screenH - p2.y, z2 = clamp(p2.z - 460.0f, -490.0f, 490.0f);
        double x3 = p3.x, y3 = screenH - p3.y, z3 = clamp(p3.z - 460.0f, -490.0f, 490.0f);
        int fid = out.size();
        out.add(new ProceduralMeshSpec.Tri(fid,
                x0, y0, z0, 0, 0, 1, u0, v0,
                x1, y1, z1, 0, 0, 1, u1, v1,
                x2, y2, z2, 0, 0, 1, u2, v2,
                mat, argb, trans));
        out.add(new ProceduralMeshSpec.Tri(fid + 1,
                x0, y0, z0, 0, 0, 1, u0, v0,
                x2, y2, z2, 0, 0, 1, u2, v2,
                x3, y3, z3, 0, 0, 1, u3, v3,
                mat, argb, trans));
        if (doubleSided) {
            out.add(new ProceduralMeshSpec.Tri(fid + 2,
                    x0, y0, z0, 0, 0, -1, u0, v0,
                    x2, y2, z2, 0, 0, -1, u2, v2,
                    x1, y1, z1, 0, 0, -1, u1, v1,
                    mat, argb, trans));
            out.add(new ProceduralMeshSpec.Tri(fid + 3,
                    x0, y0, z0, 0, 0, -1, u0, v0,
                    x3, y3, z3, 0, 0, -1, u3, v3,
                    x2, y2, z2, 0, 0, -1, u2, v2,
                    mat, argb, trans));
        }
    }

    private static void transformMat4(double[] m, float lx, float ly, float lz, MutableVec3 out) {
        float rx = (float) (m[0] * lx + m[4] * ly + m[8] * lz + m[12]);
        float ry = (float) (m[1] * lx + m[5] * ly + m[9] * lz + m[13]);
        float rz = (float) (m[2] * lx + m[6] * ly + m[10] * lz + m[14]);
        out.x = rx;
        out.y = ry;
        out.z = rz;
    }

    private static void evalCornerDeformed(double[] c, float u, float v, VertexDeformer deformer, MutableVec3 out) {
        // c: 0=TL(u=0,v=0), 3=BL(u=0,v=1), 6=BR(u=1,v=1), 9=TR(u=1,v=0)
        double topX = lerpDouble(u, c[0], c[9]), topY = lerpDouble(u, c[1], c[10]), topZ = lerpDouble(u, c[2], c[11]);
        double botX = lerpDouble(u, c[3], c[6]), botY = lerpDouble(u, c[4], c[7]), botZ = lerpDouble(u, c[5], c[8]);
        deformer.deform((float) lerpDouble(v, topX, botX),
                (float) lerpDouble(v, topY, botY),
                (float) lerpDouble(v, topZ, botZ), out);
    }

    private static void evalRoofQuadDeformed(FreePaintRoofGeometry.Quad q, float u, float v,
                                             VertexDeformer deformer, MutableVec3 out) {
        // Quad vertex order: 0=TL(u=0,v=0), 1=BL(u=0,v=1), 2=BR(u=1,v=1), 3=TR(u=1,v=0)
        float lx = bilerp(q.x0(), q.x3(), q.x1(), q.x2(), u, v);
        float ly = bilerp(q.y0(), q.y3(), q.y1(), q.y2(), u, v);
        float lz = bilerp(q.z0(), q.z3(), q.z1(), q.z2(), u, v);
        deformer.deform(lx, ly, lz, out);
    }

    private static float bilerp(float tl, float tr, float bl, float br, float u, float v) {
        return lerp(v, lerp(u, tl, tr), lerp(u, bl, br));
    }

    private static int packArgb(int a, float r, float g, float b) {
        int cr = clampInt(Math.round(r * 255.0f), 0, 255);
        int cg = clampInt(Math.round(g * 255.0f), 0, 255);
        int cb = clampInt(Math.round(b * 255.0f), 0, 255);
        return (a << 24) | (cr << 16) | (cg << 8) | cb;
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static boolean isFiniteAngles(CameraAngles a) {
        return a != null && a.valid() && Float.isFinite(a.camXRotDeg()) && Float.isFinite(a.camYRotDeg());
    }

    private static boolean isHorizontal(Face f) {
        return f == Face.NORTH || f == Face.SOUTH || f == Face.EAST || f == Face.WEST;
    }

    // ---- Easing Curves & Scalar Math (Verbatim) ----

    private static float easeInQuad(float t) { return t * t; }
    private static float easeOutQuad(float t) { return 1.0f - (1.0f - t) * (1.0f - t); }
    private static float easeOutCubic(float t) { float u = 1.0f - t; return 1.0f - u * u * u; }
    private static float easeOutQuart(float t) { float u = 1.0f - t; return 1.0f - u * u * u * u; }

    private static float easeInOutCubic(float t) {
        return t < 0.5f ? 4.0f * t * t * t : 1.0f - (float) Math.pow(-2.0 * t + 2.0, 3.0) * 0.5f;
    }

    private static float easeOutBack(float t, float overshoot) {
        float c3 = overshoot + 1.0f;
        float u = t - 1.0f;
        return 1.0f + c3 * u * u * u + overshoot * u * u;
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        float t = clamp((x - edge0) / Math.max(1e-5f, edge1 - edge0), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }

    private static float quadBezier(float p0, float p1, float p2, float t) {
        float u = 1.0f - t;
        return u * u * p0 + 2.0f * u * t * p1 + t * t * p2;
    }

    private static float wrapDeg(float deg) {
        return FreePaintViewportController.wrapDeg(deg);
    }

    private static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }

    private static double clampDouble(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }

    private static int clampInt(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    private static float lerp(float t, float a, float b) {
        return a + (b - a) * t;
    }

    private static double lerpDouble(double t, double a, double b) {
        return a + (b - a) * t;
    }
}
