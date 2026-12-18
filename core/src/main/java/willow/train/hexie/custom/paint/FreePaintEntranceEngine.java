package willow.train.hexie.custom.paint;

import static willow.train.hexie.custom.paint.PaintViewport.clamp;
import static willow.train.hexie.custom.paint.PaintViewport.clampDouble;
import static willow.train.hexie.custom.paint.PaintViewport.clampInt;
import static willow.train.hexie.custom.paint.PaintViewport.lerp;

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
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintEntranceMesh.Profile;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Animates a world block into the panel, roof or omni studio. Each frame produces a full-screen
 * viewport with mesh and gizmo overlays, plus sound and particle cues for the client.
 * The editor opens at {@link #GENIE_TRIGGER_PROGRESS}.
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
            return resolveUprightCenterAndScale(FreePaintRoofViewportController.PIVOT_X, pivotY,
                    FreePaintRoofViewportController.PIVOT_Z, screenW, screenH);
        }

        /** Computes the live projected screen center & visual pixel scale for a Free Paint Omni world anchor. */
        public float[] resolveOmniCenterAndScale(int screenW, int screenH) {
            return resolveUprightCenterAndScale(0.5f, 0.5f, 0.5f, screenW, screenH);
        }

        private float[] resolveUprightCenterAndScale(float px, float pivotY, float pz, int screenW, int screenH) {
            if (!valid || !hasWorldCamera) return null;
            if (blockPos != null && blockFacing != null && isHorizontal(blockFacing)) {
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
        Pose target = new Pose(targetX, targetY, targetScale, targetYaw, targetPitch);
        if (!target.valid(screenW, screenH) || !Float.isFinite(frameT)) return emptyFrame(frameT);
        var mesh = new PaintEntranceMesh.Panel(screenH, shaded, thickness, depthOffset);
        return new EntranceFrame(screenW, mesh, target, frameT, cameraAngles).render();
    }

    /** Holds the panel cleanly locked at its final 3D target pose while the Genie window finishes opening. */
    public FrameOutput evaluatePanelLandedFrame(int screenW, int screenH,
                                                FreePaintViewportController viewport,
                                                float thickness, float depthOffset) {
        Pose target = Pose.from(viewport);
        if (target == null || !target.valid(screenW, screenH)) return emptyFrame(1f);
        var mesh = new PaintEntranceMesh.Panel(screenH, viewport.isShadingEnabled(),
                thickness, depthOffset);
        return landedFrame(screenW, mesh, target);
    }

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
        Pose target = new Pose(targetX, targetY, targetScale, targetYaw, targetPitch);
        if (!target.valid(screenW, screenH) || !Float.isFinite(frameT)) return emptyFrame(frameT);
        var mesh = new PaintEntranceMesh.Roof(screenH, shaded,
                cfg != null ? cfg : RoofConfig.DEFAULT, previewAcCutout);
        return new EntranceFrame(screenW, mesh, target, frameT, cameraAngles).render();
    }

    /** Holds the roof cleanly locked at its final 3D target pose while the Genie window finishes opening. */
    public FrameOutput evaluateRoofLandedFrame(int screenW, int screenH,
                                               FreePaintRoofViewportController viewport,
                                               RoofConfig cfg, boolean previewAcCutout) {
        Pose target = Pose.from(viewport);
        if (target == null || !target.valid(screenW, screenH)) return emptyFrame(1f);
        var mesh = new PaintEntranceMesh.Roof(screenH, viewport.isShadingEnabled(),
                cfg != null ? cfg : RoofConfig.DEFAULT, previewAcCutout);
        return landedFrame(screenW, mesh, target);
    }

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
        Pose target = new Pose(targetX, targetY, targetScale, targetYaw, targetPitch);
        if (!target.valid(screenW, screenH) || !Float.isFinite(frameT)) return emptyFrame(frameT);
        var mesh = new PaintEntranceMesh.Omni(screenH, shaded, cfg != null ? cfg : OmniConfig.DEFAULT);
        return new EntranceFrame(screenW, mesh, target, frameT, cameraAngles).render();
    }

    public FrameOutput evaluateOmniLandedFrame(int screenW, int screenH,
                                               FreePaintOmniViewportController viewport,
                                               OmniConfig cfg) {
        Pose target = Pose.from(viewport);
        if (target == null || !target.valid(screenW, screenH)) return emptyFrame(1f);
        var mesh = new PaintEntranceMesh.Omni(screenH, viewport.isShadingEnabled(),
                cfg != null ? cfg : OmniConfig.DEFAULT);
        return landedFrame(screenW, mesh, target);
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
                startYaw = PaintViewport.wrapDeg(faceYaw - cam.camYRotDeg() + 180.0f);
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
                ? List.of() : List.of(ProceduralMeshSpec.temporary(id, rev, tris));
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

    private record Pose(float x, float y, float scale, float yaw, float pitch) {
        static Pose from(PaintViewport viewport) {
            if (viewport == null || !viewport.hasValidTarget()) return null;
            return new Pose(viewport.lastTargetScreenX(), viewport.lastTargetScreenY(),
                    viewport.lastTargetScreenScale(), viewport.yaw(), viewport.pitch());
        }

        boolean valid(int width, int height) {
            return width > 0 && height > 0 && Float.isFinite(x) && Float.isFinite(y)
                    && Float.isFinite(scale) && scale > 1f && Float.isFinite(yaw) && Float.isFinite(pitch);
        }

        Mat4 matrix(PaintEntranceMesh mesh) {
            return mesh.matrix(x, y, scale, yaw, pitch, 0f);
        }
    }

    private FrameOutput landedFrame(int width, PaintEntranceMesh mesh, Pose target) {
        mesh.rigid(target.matrix(mesh));
        var viewport = buildFullscreenOverlayRequest(width, mesh.height, mesh.profile.id + "_landed",
                mesh.triangles, List.of());
        return new FrameOutput(viewport, mesh.triangles, List.of(), List.of(), List.of(), 1f, active, true);
    }

    /** All six styles animate the same pair of poses regardless of the canvas type. */
    private final class EntranceFrame {
        private final int screenW, screenH;
        private final PaintEntranceMesh mesh;
        private final Profile profile;
        private final Pose start, target;
        private final float t;
        private final boolean exactWorld;
        private final List<GizmoOverlaySubmission.GizmoPrimitive> gizmos = new ArrayList<>();
        private final List<SoundCue> sounds = new ArrayList<>(4);

        EntranceFrame(int width, PaintEntranceMesh mesh, Pose target, float progress, CameraAngles cameraAngles) {
            this.mesh = mesh;
            this.profile = mesh.profile;
            this.screenW = width;
            this.screenH = mesh.height;
            this.target = target;
            this.t = clamp(progress, 0f, 1f);
            float[] origin = mesh.center(anchor, width);
            float[] angles = deriveStartAngles(target.yaw, profile == Profile.PANEL ? 10f : 12f, cameraAngles);
            this.start = new Pose(origin != null ? origin[0] : width * 0.5f,
                    origin != null ? origin[1] : screenH - 28f,
                    origin != null ? origin[2] : target.scale * 0.55f, angles[0], angles[1]);
            // A hit without a block still has a center, but no local-to-world basis for vertex projection.
            this.exactWorld = origin != null && anchor.blockPos() != null && anchor.blockFacing() != null
                    && (profile == Profile.PANEL || isHorizontal(anchor.blockFacing()));
        }

        FrameOutput render() {
            switch (style) {
                case SPIN_FLY_IN -> spinFlyIn();
                case TWIST_PRETZEL -> twistPretzel();
                case TOUHOU_SHIKIGAMI -> touhouShikigami();
                case CORNER_STEP_IN -> cornerStepIn();
                case VANISH_AND_CRASH_IN -> vanishAndCrash();
                case ENDERMAN_TELEPORT -> endermanTeleport();
            }
            var viewport = buildFullscreenOverlayRequest(screenW, screenH, profile.id + "_entrance",
                    mesh.triangles, gizmos);
            return new FrameOutput(viewport, mesh.triangles, gizmos, sounds, drainWorldParticles(),
                    t, active, shouldTriggerGenie(t));
        }

        private void startVertex(float x, float y, float z, double[] fallback, MutableVec3 out) {
            Vec projected = exactWorld ? mesh.project(anchor, screenW, x, y, z) : null;
            if (projected != null) out.set(projected);
            else transformMat4(fallback, x, y, z, out);
        }

        private void morphFromWorld(Mat4 pose, float until) {
            if (!exactWorld || t >= until) {
                mesh.rigid(pose);
                return;
            }
            float blend = smoothstep(0f, until, t);
            double[] fallback = start.matrix(mesh).toColumnMajor();
            double[] matrix = pose.toColumnMajor();
            MutableVec3 animated = new MutableVec3();
            mesh.deform((x, y, z, vertex) -> {
                startVertex(x, y, z, fallback, vertex);
                transformMat4(matrix, x, y, z, animated);
                vertex.lerp(animated, blend);
            }, profile.morph);
        }

        private void spinFlyIn() {
            if (!startSfxPlayed) {
                startSfxPlayed = true;
                sounds.add(new SoundCue(SfxKind.PLAYER_ATTACK_SWEEP, 1.45f, 0.20f));
            }
            float moveT = easeOutCubic(t);
            float ctrlX = (start.x + target.x) * 0.5f + spinDir * 48.0f;
            float ctrlY = Math.min(start.y, target.y) - 46.0f;
            float cx = quadBezier(start.x, ctrlX, target.x, moveT);
            float cy = quadBezier(start.y, ctrlY, target.y, moveT);
            float swoop = (float) Math.sin(Math.PI * t);
            float curScale = lerp(easeOutBack(t, 1.15f), start.scale, target.scale) * (1.0f + 0.18f * swoop);

            float spinT = easeInOutCubic(t);
            float curYaw = lerp(spinT, start.yaw, target.yaw + spinDir * 360.0f);
            float curPitch = lerp(spinT, start.pitch, target.pitch) + swoop * 18.0f;
            float curRoll = swoop * spinDir * 20.0f;

            Mat4 animMat = mesh.matrix(cx, cy, curScale, curYaw, curPitch, curRoll);
            morphFromWorld(animMat, 0.22f);
        }

        private void twistPretzel() {
            if (!startSfxPlayed) {
                startSfxPlayed = true;
                sounds.add(new SoundCue(SfxKind.WOOL_PLACE, 1.25f, 0.25f));
            }
            if (!landSfxPlayed && t >= 0.78f) {
                landSfxPlayed = true;
                sounds.add(new SoundCue(SfxKind.SLIME_JUMP_SMALL, 1.35f, 0.22f));
            }
            float moveT = easeInOutCubic(t);
            float cx = lerp(moveT, start.x, target.x);
            float cy = lerp(moveT, start.y, target.y) - (float) Math.sin(Math.PI * t) * 24.0f;
            float curScale = lerp(easeOutCubic(t), start.scale, target.scale);
            float curYaw = lerp(moveT, start.yaw, target.yaw) + (float) Math.sin(Math.PI * t) * spinDir * 42.0f;
            float curPitch = lerp(moveT, start.pitch, target.pitch);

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
            boolean alongX = profile == Profile.ROOF;
            float midZ = mesh.centerZ();
            float pinch = profile == Profile.OMNI ? 0.30f : 0.34f;

            double[] baseArr = mesh.matrix(cx, cy, curScale, curYaw, curPitch, 0.0f).toColumnMajor();
            double[] fallbackStart = start.matrix(mesh).toColumnMajor();
            float worldBlend = exactWorld ? smoothstep(0.0f, 0.20f, t) : 1.0f;
            MutableVec3 pWorld = new MutableVec3();

            VertexDeformer pretzel = (lx, ly, lz, vOut) -> {
                // The roof twists along its length. The upright panel and block twist around Y.
                float dx = lx - 0.5f, dy = ly - mesh.pivotY, dz = lz - midZ;
                float axial = alongX ? dx : dy;
                float radial = alongX ? dy : dx;
                float height = clamp(alongX ? lx : ly, 0f, 1f);
                float waist = 1f - pinch * twistNorm * (float) Math.sin(Math.PI * height);
                float angle = axial * twistRad;
                float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
                float rotated = (radial * cos - dz * sin) * waist;
                float depth = (radial * sin + dz * cos) * waist;
                float stretched = axial * (1f + 0.14f * twistNorm);
                transformMat4(baseArr, 0.5f + (alongX ? stretched : rotated),
                        mesh.pivotY + (alongX ? rotated : stretched), midZ + depth, vOut);
                if (worldBlend < 0.999f) {
                    startVertex(lx, ly, lz, fallbackStart, pWorld);
                    vOut.lerp(pWorld, 1.0f - worldBlend);
                }
            };
            mesh.deform(pretzel, profile.twist);
        }

        private void touhouShikigami() {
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
                Mat4 trailMat = shikigamiPose(sampleT);
                float gold = (k & 1) == 0 ? 1.0f : 0.72f;
                mesh.rigid(trailMat, gold, 0.92f, 1.0f, alpha);
            }

            if (t > 0.46f) {
                float ringT = (t - 0.46f) / 0.54f;
                appendMagicCircleGizmos(gizmos, screenH, target.x, target.y, 430.0f,
                        target.scale * (profile.ringRadius + profile.ringGrowth * easeOutCubic(ringT)),
                        spinDir * ringT * 140.0f, 1.0f - smoothstep(0.55f, 1.0f, ringT));
            }

            morphFromWorld(shikigamiPose(t), 0.16f);
        }

        private Mat4 shikigamiPose(float t) {
            float u = easeOutCubic(t);
            float baseX = lerp(u, start.x, target.x), baseY = lerp(u, start.y, target.y);
            float spiralRadius = (1.0f - u) * (1.0f - u) * 76.0f * (float) Math.sin(Math.PI * Math.min(1.0f, t * 1.15f));
            float spiralAngle = spinDir * (float) (t * Math.PI * 3.2);
            float cx = baseX + (float) Math.cos(spiralAngle) * spiralRadius;
            float cy = baseY + (float) Math.sin(spiralAngle) * spiralRadius * 0.72f;
            float scale = lerp(easeOutCubic(t), start.scale, target.scale);
            float rollT = easeOutQuart(t);
            float curRoll = spinDir * (1.0f - rollT) * 1080.0f;
            float env = (float) Math.sin(Math.PI * t);
            float curYaw = lerp(rollT, start.yaw, target.yaw) + (float) Math.cos(spiralAngle) * env * 38.0f;
            float curPitch = lerp(rollT, start.pitch, target.pitch) + (float) Math.sin(spiralAngle) * env * 34.0f;
            return mesh.matrix(cx, cy, scale, curYaw, curPitch, curRoll);
        }

        private void cornerStepIn() {
            var bounds = mesh.bounds();
            if (bounds == null) return;
            double[] fallback = start.matrix(mesh).toColumnMajor();
            double[] landing = target.matrix(mesh).toColumnMajor();

            // Step around XY for the panel and XZ for the two freestanding shapes.
            boolean panel = profile == Profile.PANEL;
            float minU = bounds.minX(), maxU = bounds.maxX();
            float minV = panel ? bounds.minY() : bounds.minZ();
            float maxV = panel ? bounds.maxY() : bounds.maxZ();
            float minW = panel ? bounds.minZ() : bounds.minY();
            float maxW = panel ? bounds.maxZ() : bounds.maxY();
            float spanU = Math.max(1e-4f, maxU - minU);
            float spanV = Math.max(1e-4f, maxV - minV);
            float spanW = Math.max(1e-4f, maxW - minW);

            float[] delays = new float[4], durs = new float[4];
            fillCornerTimings(delays, durs);
            MutableVec3[] lower = new MutableVec3[4], upper = new MutableVec3[4];
            MutableVec3 end = new MutableVec3();
            for (int i = 0; i < 4; i++) {
                float u = clamp((t - delays[i]) / durs[i], 0f, 1f);
                if (!cornerTapPlayed[i] && u >= 0.85f) {
                    cornerTapPlayed[i] = true;
                    int order = delays[i] == 0f ? 0 : delays[i] < 0.20f ? 1 : delays[i] < 0.30f ? 2 : 3;
                    sounds.add(new SoundCue(SfxKind.WOODEN_BUTTON_CLICK_ON, 0.95f + order * 0.16f, 0.18f));
                }
                float ease = easeOutBack(u, 1.25f);
                float hopY = -(float) Math.sin(Math.PI * u) * 26f;
                float x = i == 1 || i == 2 ? maxU : minU;
                float v = i >= 2 ? maxV : minV;
                lower[i] = corner(x, panel ? v : minW, panel ? minW : v, fallback, landing, end, ease, hopY);
                upper[i] = corner(x, panel ? v : maxW, panel ? maxW : v, fallback, landing, end, ease, hopY);
            }

            MutableVec3 high = new MutableVec3();
            mesh.deform((x, y, z, out) -> {
                float u = clamp((x - minU) / spanU, 0f, 1f);
                float v = clamp(((panel ? y : z) - minV) / spanV, 0f, 1f);
                float w = clamp(((panel ? z : y) - minW) / spanW, 0f, 1f);
                interpolateCorners(lower, u, v, out);
                interpolateCorners(upper, u, v, high);
                out.lerp(high, w);
            }, profile.step);
        }

        private MutableVec3 corner(float x, float y, float z, double[] fallback, double[] landing,
                                   MutableVec3 end, float ease, float hopY) {
            MutableVec3 vertex = new MutableVec3();
            startVertex(x, y, z, fallback, vertex);
            transformMat4(landing, x, y, z, end);
            vertex.lerp(end, ease);
            vertex.y += hopY;
            return vertex;
        }

        private static void interpolateCorners(MutableVec3[] corners, float u, float v, MutableVec3 out) {
            float a = (1f - u) * (1f - v), b = u * (1f - v), c = u * v, d = (1f - u) * v;
            out.set(corners[0].x * a + corners[1].x * b + corners[2].x * c + corners[3].x * d,
                    corners[0].y * a + corners[1].y * b + corners[2].y * c + corners[3].y * d,
                    corners[0].z * a + corners[1].z * b + corners[2].z * c + corners[3].z * d);
        }

        private void vanishAndCrash() {
            if (t < 0.16f) {
                if (!startSfxPlayed) {
                    startSfxPlayed = true;
                    sounds.add(new SoundCue(SfxKind.CHICKEN_EGG, 1.55f, 0.25f));
                }
                float u = t / 0.16f;
                float squashX = 1.0f + 0.35f * (float) Math.sin(Math.PI * u);
                float squashY = Math.max(0.02f, 1.0f - u * u);
                double[] fallback = start.matrix(mesh).toColumnMajor();
                VertexDeformer vanish = (lx, ly, lz, vOut) -> {
                    startVertex(lx, ly, lz, fallback, vOut);
                    vOut.x = start.x + (vOut.x - start.x) * squashX;
                    vOut.y = start.y + (vOut.y - start.y) * squashY;
                };
                mesh.deform(vanish, profile.vanish, 1f, 1f, 1f, 1f - u * 0.4f);
                return;
            }
            if (t < 0.32f) return;

            mesh.rigid(crashPose());
        }

        private void endermanTeleport() {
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
                seedEndermanParticles(start.x, start.y, target.x, target.y, start.scale, target.scale, activeRng);
            }

            if (t < 0.28f) {
                float u = t / 0.28f;
                float jitterX = ((float) Math.sin(t * 210.0) * 6.0f) * u;
                float scaleX = Math.max(0.04f, 1.0f - u * 0.92f);
                float scaleY = 1.0f + u * 0.75f;
                double[] fallback = start.matrix(mesh).toColumnMajor();
                VertexDeformer vanish = (lx, ly, lz, vOut) -> {
                    startVertex(lx, ly, lz, fallback, vOut);
                    vOut.x = start.x + jitterX + (vOut.x - start.x) * scaleX;
                    vOut.y = start.y + (vOut.y - start.y) * scaleY;
                };
                mesh.deform(vanish, profile.vanish,
                        lerp(u, 1.0f, 0.85f), lerp(u, 1.0f, 0.35f), 1.0f, 1.0f - u * 0.7f);
            } else if (t >= 0.50f) {
                float u = (t - 0.50f) / 0.50f;
                float ease = easeOutBack(u, 1.15f);
                float jitterX = (1.0f - u) * (1.0f - u) * (float) Math.sin(t * 190.0) * 8.0f;
                float scaleX = lerp(ease, 0.08f, 1.0f);
                float scaleY = lerp(easeOutCubic(u), 1.65f, 1.0f);
                float flash = 1.0f - smoothstep(0.0f, 0.55f, u);
                Mat4 mat = mesh.scaledMatrix(
                        target.x + jitterX, target.y,
                        target.scale * scaleX, target.scale * scaleY, target.scale,
                        target.yaw, target.pitch, 0.0f);
                mesh.rigid(mat,
                        lerp(flash, 1.0f, 0.88f), lerp(flash, 1.0f, 0.40f), 1.0f, clamp(u * 2.4f, 0.25f, 1.0f));
            }

            appendPortalParticleTris(mesh.triangles, screenH, t);
        }

        private Mat4 crashPose() {
            float u = (t - 0.32f) / 0.68f;
            float offX, offY;
            switch (crashEdge) {
                case 0 -> { offX = target.x + spinDir * 45.0f; offY = -target.scale * profile.crashSide; }
                case 1 -> { offX = -target.scale * profile.crashSide; offY = target.y - 70.0f; }
                case 2 -> { offX = screenW + target.scale * profile.crashSide; offY = target.y - 70.0f; }
                default -> { offX = target.x + spinDir * 60.0f; offY = screenH + target.scale * profile.crashBottom; }
            }
            float cx, cy, curYaw, curPitch, curRoll, sxMul = 1.0f, syMul = 1.0f;
            if (u < 0.56f) {
                float f = u / 0.56f;
                cx = lerp(easeOutQuad(f), offX, target.x);
                cy = (crashEdge == 3) ? quadBezier(offY, target.y - 90.0f, target.y, f) : lerp(f * f, offY, target.y);
                curYaw = target.yaw + spinDir * (1.0f - f) * 430.0f;
                curPitch = target.pitch + (1.0f - f) * 280.0f;
                curRoll = spinDir * (1.0f - f) * 510.0f;
            } else {
                if (!landSfxPlayed) {
                    landSfxPlayed = true;
                    sounds.add(new SoundCue(SfxKind.PLAYER_SMALL_FALL, 1.08f, 0.36f));
                }
                float b = (u - 0.56f) / 0.44f;
                float bounce = (float) Math.abs(Math.sin(b * Math.PI * 2.0)) * (1.0f - b) * (1.0f - b);
                float impactSquash = (float) Math.exp(-b * 7.5) * (float) Math.cos(b * Math.PI * 4.0);
                cx = target.x + (float) Math.sin(b * Math.PI * 5.0) * (1.0f - b) * 4.0f;
                cy = target.y - bounce * 36.0f;
                sxMul = 1.0f + 0.20f * Math.max(0.0f, impactSquash);
                syMul = 1.0f - 0.18f * Math.max(0.0f, impactSquash);
                float recover = smoothstep(0.0f, 1.0f, b);
                curYaw = lerp(recover, target.yaw + spinDir * 35.0f, target.yaw);
                curPitch = lerp(recover, target.pitch - 28.0f, target.pitch);
                curRoll = lerp(recover, spinDir * 24.0f, 0.0f);
            }
            return mesh.scaledMatrix(cx, cy, target.scale * sxMul, target.scale * syMul, target.scale,
                    curYaw, curPitch, curRoll);
        }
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

    public static Mat4 buildPanelMatrix(float cx, float cy, float cz, float scale,
                                        float yawDeg, float pitchDeg, float rollDeg) {
        return buildScaledPanelMatrix(cx, cy, cz, scale, scale, scale, yawDeg, pitchDeg, rollDeg);
    }

    public static Mat4 buildScaledPanelMatrix(float cx, float cy, float cz,
                                              float scaleX, float scaleY, float scaleZ,
                                              float yawDeg, float pitchDeg, float rollDeg) {
        return scaledMatrix(cx, cy, cz, scaleX, scaleY, scaleZ, yawDeg, pitchDeg, rollDeg, 0.5, 0.5, 0.5);
    }

    public static Mat4 buildRoofMatrix(float cx, float cy, float cz, float scale,
                                       float yawDeg, float pitchDeg, float rollDeg, float pivotY) {
        return buildScaledRoofMatrix(cx, cy, cz, scale, scale, scale, yawDeg, pitchDeg, rollDeg, pivotY);
    }

    public static Mat4 buildScaledRoofMatrix(float cx, float cy, float cz,
                                             float scaleX, float scaleY, float scaleZ,
                                             float yawDeg, float pitchDeg, float rollDeg, float pivotY) {
        return scaledMatrix(cx, cy, cz, scaleX, scaleY, scaleZ, yawDeg, pitchDeg, rollDeg,
                FreePaintRoofViewportController.PIVOT_X, pivotY, FreePaintRoofViewportController.PIVOT_Z);
    }

    private static Mat4 scaledMatrix(float cx, float cy, float cz, float scaleX, float scaleY, float scaleZ,
                                     float yawDeg, float pitchDeg, float rollDeg,
                                     double pivotX, double pivotY, double pivotZ) {
        return Mat4.translation(cx, cy, cz)
                .mul(Mat4.scale(scaleX, -scaleY, scaleZ))
                .mul(Mat4.rotationZ(Math.toRadians(rollDeg)))
                .mul(Mat4.rotationX(Math.toRadians(pitchDeg)))
                .mul(Mat4.rotationY(Math.toRadians(yawDeg)))
                .mul(Mat4.translation(-pivotX, -pivotY, -pivotZ));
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
        appendQuads(out, screenH, shaded, quads, cfg != null ? cfg : RoofConfig.DEFAULT,
                mat, null, 0, 0, rMul, gMul, bMul, alpha);
    }

    public static void appendDeformedRoofTris(List<ProceduralMeshSpec.Tri> out, int screenH,
                                              boolean shaded, List<FreePaintRoofGeometry.Quad> quads,
                                              RoofConfig cfg, VertexDeformer deformer, int segsU, int segsV,
                                              float rMul, float gMul, float bMul, float alpha) {
        appendQuads(out, screenH, shaded, quads, cfg != null ? cfg : RoofConfig.DEFAULT,
                null, deformer, segsU, segsV, rMul, gMul, bMul, alpha);
    }

    public static void appendRigidOmniTris(List<ProceduralMeshSpec.Tri> out, int screenH,
                                           boolean shaded, List<FreePaintOmniGeometry.Quad> quads,
                                           Mat4 mat, float rMul, float gMul, float bMul, float alpha) {
        appendQuads(out, screenH, shaded, quads, null,
                mat, null, 0, 0, rMul, gMul, bMul, alpha);
    }

    public static void appendDeformedOmniTris(List<ProceduralMeshSpec.Tri> out, int screenH,
                                              boolean shaded, List<FreePaintOmniGeometry.Quad> quads,
                                              VertexDeformer deformer, int segsU, int segsV,
                                              float rMul, float gMul, float bMul, float alpha) {
        appendQuads(out, screenH, shaded, quads, null,
                null, deformer, segsU, segsV, rMul, gMul, bMul, alpha);
    }

    private static void appendQuads(List<ProceduralMeshSpec.Tri> out, int screenH, boolean shaded,
                                    List<? extends PaintQuad> quads, RoofConfig roof, Mat4 mat,
                                    VertexDeformer deformer, int segsU, int segsV,
                                    float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(clamp(alpha, 0f, 1f) * 255f);
        if (a <= 0) return;
        boolean trans = a < 255;
        double[] matrix = mat != null ? mat.toColumnMajor() : null;
        MutableVec3 p00 = new MutableVec3(), p01 = new MutableVec3(), p11 = new MutableVec3(), p10 = new MutableVec3();
        for (var q : quads) {
            String material;
            float shade;
            int rgb = 0xFFFFFF;
            int su = segsU, sv = segsV;
            if (q instanceof FreePaintRoofGeometry.Quad part) {
                shade = FreePaintRoofViewportController.computeShade(q.nx(), q.ny(), q.nz(), shaded);
                if (part.kind() == FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE && part.slot() != null) {
                    material = FreePaintRoofViewportController.roofPreviewMaterialId(part.slot());
                } else {
                    material = "solid";
                    rgb = part.kind() == FreePaintRoofGeometry.QuadKind.GUTTER_SOLID
                            ? roof.gutterColorRgb() : roof.edgeColorRgb();
                    su = Math.max(2, segsU / 3);
                    sv = Math.max(1, segsV / 2);
                }
            } else {
                PaintFace face = ((FreePaintOmniGeometry.Quad) q).face();
                material = FreePaintOmniViewportController.omniPreviewMaterialId(face);
                shade = shaded ? FreePaintOmniViewportController.faceShade(face) : 1f;
            }
            int argb = packArgb(a, ((rgb >>> 16) & 255) / 255f * shade * rMul,
                    ((rgb >>> 8) & 255) / 255f * shade * gMul, (rgb & 255) / 255f * shade * bMul);
            if (matrix != null) {
                transformMat4(matrix, q.x0(), q.y0(), q.z0(), p00);
                transformMat4(matrix, q.x1(), q.y1(), q.z1(), p01);
                transformMat4(matrix, q.x2(), q.y2(), q.z2(), p11);
                transformMat4(matrix, q.x3(), q.y3(), q.z3(), p10);
                emitScreenQuad(out, screenH, p00, q.u0(), q.v0(), p01, q.u1(), q.v1(),
                        p11, q.u2(), q.v2(), p10, q.u3(), q.v3(), material, argb, trans, false);
                continue;
            }
            for (int iy = 0; iy < sv; iy++) {
                float v0 = (float) iy / sv, v1 = (float) (iy + 1) / sv;
                for (int ix = 0; ix < su; ix++) {
                    float u0 = (float) ix / su, u1 = (float) (ix + 1) / su;
                    deformPoint(q, u0, v0, deformer, p00);
                    deformPoint(q, u0, v1, deformer, p01);
                    deformPoint(q, u1, v1, deformer, p11);
                    deformPoint(q, u1, v0, deformer, p10);
                    emitScreenQuad(out, screenH,
                            p00, q.u(u0, v0), q.v(u0, v0), p01, q.u(u0, v1), q.v(u0, v1),
                            p11, q.u(u1, v1), q.v(u1, v1), p10, q.u(u1, v0), q.v(u1, v0),
                            material, argb, trans, !trans);
                }
            }
        }
    }

    private static void deformPoint(PaintQuad quad, float u, float v, VertexDeformer deformer, MutableVec3 out) {
        deformer.deform(quad.x(u, v), quad.y(u, v), quad.z(u, v), out);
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

    private static double lerpDouble(double t, double a, double b) {
        return a + (b - a) * t;
    }
}
