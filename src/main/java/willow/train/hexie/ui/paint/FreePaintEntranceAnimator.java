package willow.train.hexie.ui.paint;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintOmniGeometry;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.FreePaintRoofGeometry;
import willow.train.hexie.core.paint.PaintFace;
import willow.train.hexie.core.paint.PaintFaceMath;

/**
 * Playful 3D entrance animator for Free Paint (随心画 / 随心涂):
 * Flies the clicked panel from its live projected world position directly into the 3D editor viewport
 * using one of 6 randomized animations:
 * <ol>
 *   <li>{@link Style#SPIN_FLY_IN} — full 360° spin & swoop into the viewport</li>
 *   <li>{@link Style#TWIST_PRETZEL} — twists 540° like a pretzel mid-flight, then snaps straight</li>
 *   <li>{@link Style#TOUHOU_SHIKIGAMI} — Touhou-style spinning ofuda/shikigami spiral with afterimages & 8-star magic circle</li>
 *   <li>{@link Style#CORNER_STEP_IN} — one corner steps into the target first, dragging the other 3 corners in sequentially</li>
 *   <li>{@link Style#VANISH_AND_CRASH_IN} — pops out of existence, pauses, then tumbles & crashes in from a random screen edge</li>
 *   <li>{@link Style#ENDERMAN_TELEPORT} — Enderman portal particle burst & vanish/reappear with authentic Enderman teleport SFX</li>
 * </ol>
 */
final class FreePaintEntranceAnimator {
    enum Style {
        SPIN_FLY_IN("gui.hexie.free_paint.entrance.spin", 0.78),
        TWIST_PRETZEL("gui.hexie.free_paint.entrance.twist", 0.92),
        TOUHOU_SHIKIGAMI("gui.hexie.free_paint.entrance.shikigami", 0.96),
        CORNER_STEP_IN("gui.hexie.free_paint.entrance.corner_step", 0.96),
        VANISH_AND_CRASH_IN("gui.hexie.free_paint.entrance.crash", 1.06),
        ENDERMAN_TELEPORT("gui.hexie.free_paint.entrance.enderman", 0.94);

        final String langKey;
        final double durationSec;

        Style(String langKey, double durationSec) {
            this.langKey = langKey;
            this.durationSec = durationSec;
        }
    }

    // Live world-render camera snapshot captured every frame in RenderLevelStageEvent.AFTER_LEVEL
    // so world->screen projection uses the EXACT real model-view and projection matrices (including
    // window aspect ratio, dynamic FOV, bobbing, third-person camera, zoom mods, and screen resizes!).
    private static final Matrix4f LAST_WORLD_VP = new Matrix4f();
    private static volatile Vec3 lastWorldCamPos = Vec3.ZERO;
    private static volatile boolean hasWorldCamera = false;

    static void recordWorldCamera(Matrix4f modelView, Matrix4f projection, Vec3 camPos) {
        if (modelView == null || projection == null || camPos == null) return;
        synchronized (LAST_WORLD_VP) {
            LAST_WORLD_VP.set(projection).mul(modelView);
            lastWorldCamPos = camPos;
            hasWorldCamera = true;
        }
    }

    /**
     * Exact world-space corner geometry of the clicked panel, dynamically re-projected every frame
     * against the live {@link #LAST_WORLD_VP} matrix and current GUI window dimensions.
     * Because the corners are stored in world space and re-projected on the fly, resizing the window
     * or changing FOV / camera angle mid-animation keeps the starting vertices 100% pixel-aligned
     * with the actual world block!
     */
    record WorldAnchor(@Nullable BlockPos blockPos,
                       @Nullable Direction blockFacing,
                       @Nullable Vec3 fallbackWorldPos,
                       boolean valid) {
        static final WorldAnchor NONE = new WorldAnchor(null, null, null, false);

        static WorldAnchor captureFromBlock(@Nullable BlockPos pos) {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.level == null || pos == null) return NONE;
            BlockState state = mc.level.getBlockState(pos);
            Direction facing = state.hasProperty(BlockStateProperties.FACING)
                    ? state.getValue(BlockStateProperties.FACING)
                    : state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                            ? state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                            : Direction.NORTH;
            return new WorldAnchor(pos.immutable(), facing, Vec3.atCenterOf(pos), true);
        }

        static WorldAnchor captureFromHit() {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.hitResult == null) return NONE;
            return new WorldAnchor(null, null, mc.hitResult.getLocation(), true);
        }

        /** Projects a world-space point into current GUI coordinates [0..screenW] x [0..screenH]. */
        @Nullable
        static Vector3f projectWorldToGui(double wx, double wy, double wz, int screenW, int screenH) {
            if (!hasWorldCamera || screenW <= 0 || screenH <= 0) return null;
            Matrix4f vp;
            Vec3 camPos;
            synchronized (LAST_WORLD_VP) {
                vp = new Matrix4f(LAST_WORLD_VP);
                camPos = lastWorldCamPos;
            }
            float rx = (float) (wx - camPos.x);
            float ry = (float) (wy - camPos.y);
            float rz = (float) (wz - camPos.z);
            Vector4f clip = new Vector4f(rx, ry, rz, 1.0f).mul(vp);
            if (clip.w <= 0.05f) return null;
            float ndcX = clip.x / clip.w;
            float ndcY = clip.y / clip.w;
            float sx = (0.5f + 0.5f * ndcX) * screenW;
            float sy = (0.5f - 0.5f * ndcY) * screenH;
            return new Vector3f(sx, sy, 460.0f);
        }

        /** Projects a canonical [0..1]^3 panel-local point on the clicked world block to exact GUI coordinates. */
        @Nullable
        Vector3f projectCanonicalToGui(float lx, float ly, float lz, double minN, double maxN, int screenW, int screenH) {
            if (!valid || !hasWorldCamera) return null;
            if (blockPos != null && blockFacing != null) {
                // Canonical panel has facing = SOUTH (+Z), R = +X, U = +Y, F = +Z.
                // Map (lx, ly, lz) -> world panel basis (R_world, U_world, F_world) using PaintFaceMath!
                Direction rDir = PaintFaceMath.rightDirection(blockFacing);
                Direction uDir = PaintFaceMath.upDirection(blockFacing);
                double a = lx - 0.5;
                double b = ly - 0.5;
                double c = lz - 0.5;
                double wx = blockPos.getX() + 0.5
                        + a * rDir.getStepX() + b * uDir.getStepX() + c * blockFacing.getStepX();
                double wy = blockPos.getY() + 0.5
                        + a * rDir.getStepY() + b * uDir.getStepY() + c * blockFacing.getStepY();
                double wz = blockPos.getZ() + 0.5
                        + a * rDir.getStepZ() + b * uDir.getStepZ() + c * blockFacing.getStepZ();
                return projectWorldToGui(wx, wy, wz, screenW, screenH);
            }
            return null;
        }

        /** Computes the live projected screen center & visual pixel scale of this world anchor. */
        @Nullable
        float[] resolveCenterAndScale(double minN, double maxN, int screenW, int screenH) {
            if (!valid || !hasWorldCamera) return null;
            float midZ = (float) ((minN + maxN) * 0.5);
            if (blockPos != null && blockFacing != null) {
                Vector3f c = projectCanonicalToGui(0.5f, 0.5f, midZ, minN, maxN, screenW, screenH);
                Vector3f tl = projectCanonicalToGui(0.0f, 1.0f, midZ, minN, maxN, screenW, screenH);
                Vector3f tr = projectCanonicalToGui(1.0f, 1.0f, midZ, minN, maxN, screenW, screenH);
                Vector3f bl = projectCanonicalToGui(0.0f, 0.0f, midZ, minN, maxN, screenW, screenH);
                if (c == null) return null;
                float scale = 96.0f;
                if (tl != null && tr != null && bl != null) {
                    float wPx = (float) Math.hypot(tr.x - tl.x, tr.y - tl.y);
                    float hPx = (float) Math.hypot(bl.x - tl.x, bl.y - tl.y);
                    scale = Mth.clamp(Math.max(wPx, hPx), 20.0f, Math.max(screenW, screenH) * 1.25f);
                }
                return new float[]{c.x, c.y, scale};
            }
            if (fallbackWorldPos != null) {
                Vector3f c = projectWorldToGui(fallbackWorldPos.x, fallbackWorldPos.y, fallbackWorldPos.z, screenW, screenH);
                if (c == null) return null;
                Vector3f up = projectWorldToGui(fallbackWorldPos.x, fallbackWorldPos.y + 0.5, fallbackWorldPos.z, screenW, screenH);
                float scale = up != null ? Mth.clamp((float) Math.hypot(up.x - c.x, up.y - c.y) * 2.0f, 24.0f, 220.0f) : 96.0f;
                return new float[]{c.x, c.y, scale};
            }
            return null;
        }

        /**
         * Projects a canonical {@code Direction.SOUTH}-facing Free Paint Roof local point (lx, ly, lz)
         * onto the real clicked world roof block's horizontal orientation and live screen coordinates.
         */
        @Nullable
        Vector3f projectCanonicalRoofToGui(float lx, float ly, float lz, int screenW, int screenH) {
            if (!valid || !hasWorldCamera || blockPos == null || blockFacing == null
                    || !blockFacing.getAxis().isHorizontal()) {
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
            return projectWorldToGui(blockPos.getX() + rx, blockPos.getY() + ly, blockPos.getZ() + rz, screenW, screenH);
        }

        /** Computes the live projected screen center & visual pixel scale for a Free Paint Roof world anchor. */
        @Nullable
        float[] resolveRoofCenterAndScale(float pivotY, int screenW, int screenH) {
            if (!valid || !hasWorldCamera) return null;
            if (blockPos != null && blockFacing != null && blockFacing.getAxis().isHorizontal()) {
                float px = FreePaintRoof3DViewport.PIVOT_X;
                float pz = FreePaintRoof3DViewport.PIVOT_Z;
                Vector3f c = projectCanonicalRoofToGui(px, pivotY, pz, screenW, screenH);
                Vector3f x1 = projectCanonicalRoofToGui(px + 1.0f, pivotY, pz, screenW, screenH);
                Vector3f y1 = projectCanonicalRoofToGui(px, pivotY + 1.0f, pz, screenW, screenH);
                if (c == null) return null;
                float scale = 86.0f;
                if (x1 != null && y1 != null) {
                    float wPx = (float) Math.hypot(x1.x - c.x, x1.y - c.y);
                    float hPx = (float) Math.hypot(y1.x - c.x, y1.y - c.y);
                    scale = Mth.clamp(Math.max(wPx, hPx), 18.0f, Math.max(screenW, screenH) * 1.15f);
                }
                return new float[]{c.x, c.y, scale};
            }
            if (fallbackWorldPos != null) {
                Vector3f c = projectWorldToGui(fallbackWorldPos.x, fallbackWorldPos.y, fallbackWorldPos.z, screenW, screenH);
                if (c == null) return null;
                Vector3f up = projectWorldToGui(fallbackWorldPos.x, fallbackWorldPos.y + 0.5, fallbackWorldPos.z, screenW, screenH);
                float scale = up != null ? Mth.clamp((float) Math.hypot(up.x - c.x, up.y - c.y) * 2.0f, 22.0f, 200.0f) : 86.0f;
                return new float[]{c.x, c.y, scale};
            }
            return null;
        }

        @Nullable
        Vec3 worldCenter() {
            if (blockPos != null) return Vec3.atCenterOf(blockPos);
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

    @FunctionalInterface
    private interface VertexDeformer {
        /** Deforms a canonical [0..1]^3 panel point into final GUI screen-space (x, y, z). */
        void deform(float lx, float ly, float lz, Vector3f out);
    }

    private static Style lastPickedStyle = null;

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
    private boolean particlesSeeded = false;

    private static double nowSec() {
        return System.nanoTime() / 1_000_000_000.0;
    }

    void startRandom(WorldAnchor anchor) {
        Style[] all = Style.values();
        Style chosen = all[ThreadLocalRandom.current().nextInt(all.length)];
        if (all.length > 1 && chosen == lastPickedStyle) {
            chosen = all[(chosen.ordinal() + 1 + ThreadLocalRandom.current().nextInt(all.length - 1)) % all.length];
        }
        lastPickedStyle = chosen;
        start(chosen, anchor);
    }

    void start(Style style, WorldAnchor anchor) {
        this.style = style;
        this.anchor = anchor != null ? anchor : WorldAnchor.NONE;
        this.active = true;
        this.startTimeSec = nowSec();
        var rng = ThreadLocalRandom.current();
        this.leadCorner = rng.nextInt(4);
        this.crashEdge = rng.nextInt(4);
        this.spinDir = rng.nextBoolean() ? 1.0f : -1.0f;
        this.startSfxPlayed = false;
        this.midSfxPlayed = false;
        this.landSfxPlayed = false;
        for (int i = 0; i < 4; i++) cornerTapPlayed[i] = false;
        this.particles.clear();
        this.particlesSeeded = false;

        if (style == Style.ENDERMAN_TELEPORT) {
            spawnWorldPortalParticles(this.anchor.worldCenter());
        }
    }

    boolean isActive() {
        return active;
    }

    Style currentStyle() {
        return style;
    }

    /**
     * Evaluates and locks this frame's animation progress ONCE at the start of {@code render(...)}.
     * Prevents race conditions where {@link #isActive()} is true when hiding the 3D viewport body
     * and then expires microseconds later inside {@link #renderOverlay}, leaving a 1-frame empty/black flash.
     */
    float updateFrame() {
        if (!active) return 1.0f;
        double elapsed = nowSec() - startTimeSec;
        if (elapsed >= style.durationSec) {
            active = false;
            return 1.0f;
        }
        return (float) Mth.clamp(elapsed / style.durationSec, 0.0, 1.0);
    }

    void finishImmediately() {
        active = false;
    }

    /**
     * Renders the flying/deforming panel overlay across the entire screen (no viewport scissor)
     * so it smoothly travels from the world position into the exact 3D viewport target pose.
     *
     * <p>Note: callers should invoke {@link #updateFrame()} once per frame before deciding whether to hide
     * the 3D viewport body, and pass that exact {@code frameT} here so the overlay NEVER skips drawing on
     * the boundary frame where {@code elapsed} crosses {@code style.durationSec}.</p>
     */
    void renderOverlay(GuiGraphics gui, int screenW, int screenH,
                       FreePaint3DViewport viewport, float thickness, float depthOffset, float frameT) {
        if (!viewport.hasValidTarget()) return;
        float t = Mth.clamp(frameT, 0.0f, 1.0f);

        float targetX = viewport.lastTargetScreenX();
        float targetY = viewport.lastTargetScreenY();
        float targetScale = viewport.lastTargetScreenScale();
        float targetYaw = viewport.yaw();
        float targetPitch = viewport.pitch();

        FreePaintConfig geomCfg = FreePaintConfig.DEFAULT.withGeometry(thickness, depthOffset);
        double minN = geomCfg.minAlongNormal();
        double maxN = geomCfg.maxAlongNormal();

        float[] liveAnchor = anchor.resolveCenterAndScale(minN, maxN, screenW, screenH);
        float startX = liveAnchor != null ? liveAnchor[0] : screenW * 0.5f;
        float startY = liveAnchor != null ? liveAnchor[1] : screenH - 28.0f;
        float startScale = liveAnchor != null ? liveAnchor[2] : targetScale * 0.55f;
        // Derive initial yaw/pitch from current live camera angle vs block facing
        float startYaw = targetYaw - 90.0f;
        float startPitch = 10.0f;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gameRenderer != null && anchor.valid()) {
            Camera cam = mc.gameRenderer.getMainCamera();
            if (cam != null) {
                startPitch = Mth.clamp(-cam.getXRot(), -65.0f, 65.0f);
                if (anchor.blockFacing() != null && anchor.blockFacing().getAxis().isHorizontal()) {
                    float faceYaw = switch (anchor.blockFacing()) {
                        case SOUTH -> 0.0f;
                        case WEST -> 90.0f;
                        case NORTH -> 180.0f;
                        default -> -90.0f;
                    };
                    startYaw = Mth.wrapDegrees(faceYaw - cam.getYRot() + 180.0f);
                } else {
                    startYaw = 0.0f;
                }
            }
        }

        // Check whether we can project exact 3D world vertices of the clicked block (zero drift on any FOV/window size)
        boolean hasExactWorldVertices = anchor.blockPos() != null && anchor.blockFacing() != null && hasWorldCamera
                && anchor.projectCanonicalToGui(0.5f, 0.5f, (float) ((minN + maxN) * 0.5), minN, maxN, screenW, screenH) != null;

        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        switch (style) {
            case SPIN_FLY_IN -> renderSpinFlyIn(viewport, screenW, screenH, hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case TWIST_PRETZEL -> renderTwistPretzel(viewport, screenW, screenH, hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case TOUHOU_SHIKIGAMI -> renderTouhouShikigami(viewport, screenW, screenH, hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case CORNER_STEP_IN -> renderCornerStepIn(viewport, screenW, screenH, hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case VANISH_AND_CRASH_IN -> renderVanishAndCrash(viewport, screenW, screenH, hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case ENDERMAN_TELEPORT -> renderEndermanTeleport(viewport, screenW, screenH, hasExactWorldVertices, thickness, minN, maxN, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
        }

        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    /**
     * Renders the panel cleanly locked at its final 3D viewport target pose (used while the Genie window
     * is still finishing its open animation right after the fly-in lands, preventing any 1-frame blink).
     */
    void renderLandedOverlay(GuiGraphics gui, FreePaint3DViewport viewport, float thickness, float depthOffset) {
        if (!viewport.hasValidTarget()) return;
        FreePaintConfig geomCfg = FreePaintConfig.DEFAULT.withGeometry(thickness, depthOffset);
        double minN = geomCfg.minAlongNormal();
        double maxN = geomCfg.maxAlongNormal();
        Matrix4f targetMat = buildPanelMatrix(
                viewport.lastTargetScreenX(), viewport.lastTargetScreenY(), 460.0f,
                viewport.lastTargetScreenScale(), viewport.yaw(), viewport.pitch(), 0.0f);

        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        drawRigidPanel(viewport, targetMat, thickness, minN, maxN, 1.0f, 1.0f, 1.0f, 1.0f);

        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    // =========================================================================
    // Free Paint Roof (随心涂·车棚) — All 6 Playful Entrance Animations
    // =========================================================================

    void renderRoofOverlay(GuiGraphics gui, int screenW, int screenH,
                           FreePaintRoof3DViewport viewport, FreePaintRoofConfig cfg,
                           boolean previewAcCutout, float frameT) {
        if (!viewport.hasValidTarget()) return;
        float t = Mth.clamp(frameT, 0.0f, 1.0f);
        if (cfg == null) cfg = FreePaintRoofConfig.DEFAULT;

        float targetX = viewport.lastTargetScreenX();
        float targetY = viewport.lastTargetScreenY();
        float targetScale = viewport.lastTargetScreenScale();
        float targetYaw = viewport.yaw();
        float targetPitch = viewport.pitch();
        float pivotY = FreePaintRoof3DViewport.pivotY(cfg);

        float[] liveAnchor = anchor.resolveRoofCenterAndScale(pivotY, screenW, screenH);
        float startX = liveAnchor != null ? liveAnchor[0] : screenW * 0.5f;
        float startY = liveAnchor != null ? liveAnchor[1] : screenH - 28.0f;
        float startScale = liveAnchor != null ? liveAnchor[2] : targetScale * 0.55f;

        float startYaw = targetYaw - 90.0f;
        float startPitch = 12.0f;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gameRenderer != null && anchor.valid()) {
            Camera cam = mc.gameRenderer.getMainCamera();
            if (cam != null) {
                startPitch = Mth.clamp(-cam.getXRot(), -65.0f, 65.0f);
                if (anchor.blockFacing() != null && anchor.blockFacing().getAxis().isHorizontal()) {
                    float faceYaw = switch (anchor.blockFacing()) {
                        case SOUTH -> 0.0f;
                        case WEST -> 90.0f;
                        case NORTH -> 180.0f;
                        default -> -90.0f;
                    };
                    startYaw = Mth.wrapDegrees(faceYaw - cam.getYRot() + 180.0f);
                } else {
                    startYaw = 0.0f;
                }
            }
        }

        boolean hasExactWorldVertices = anchor.blockPos() != null && anchor.blockFacing() != null
                && anchor.blockFacing().getAxis().isHorizontal() && hasWorldCamera
                && anchor.projectCanonicalRoofToGui(FreePaintRoof3DViewport.PIVOT_X, pivotY,
                        FreePaintRoof3DViewport.PIVOT_Z, screenW, screenH) != null;

        List<FreePaintRoofGeometry.Quad> quads = FreePaintRoofGeometry.buildQuads(
                Direction.SOUTH, cfg, previewAcCutout);

        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        switch (style) {
            case SPIN_FLY_IN -> renderRoofSpinFlyIn(viewport, quads, cfg, pivotY, screenW, screenH,
                    hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case TWIST_PRETZEL -> renderRoofTwistPretzel(viewport, quads, cfg, pivotY, screenW, screenH,
                    hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case TOUHOU_SHIKIGAMI -> renderRoofTouhouShikigami(viewport, quads, cfg, pivotY, screenW, screenH,
                    hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case CORNER_STEP_IN -> renderRoofCornerStepIn(viewport, quads, cfg, pivotY, screenW, screenH,
                    hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case VANISH_AND_CRASH_IN -> renderRoofVanishAndCrash(viewport, quads, cfg, pivotY, screenW, screenH,
                    hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
            case ENDERMAN_TELEPORT -> renderRoofEndermanTeleport(viewport, quads, cfg, pivotY, screenW, screenH,
                    hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch,
                    targetX, targetY, targetScale, targetYaw, targetPitch);
        }

        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    /**
     * Renders the roof locked at its final 3D viewport target pose while the Genie window finishes opening,
     * eliminating any 1-frame blink on handoff.
     */
    void renderRoofLandedOverlay(GuiGraphics gui, FreePaintRoof3DViewport viewport,
                                 FreePaintRoofConfig cfg, boolean previewAcCutout) {
        if (!viewport.hasValidTarget()) return;
        if (cfg == null) cfg = FreePaintRoofConfig.DEFAULT;
        float pivotY = FreePaintRoof3DViewport.pivotY(cfg);
        Matrix4f targetMat = buildRoofMatrix(
                viewport.lastTargetScreenX(), viewport.lastTargetScreenY(), 460.0f,
                viewport.lastTargetScreenScale(), viewport.yaw(), viewport.pitch(), 0.0f, pivotY);
        List<FreePaintRoofGeometry.Quad> quads = FreePaintRoofGeometry.buildQuads(
                Direction.SOUTH, cfg, previewAcCutout);

        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        drawRigidRoof(viewport, quads, cfg, targetMat, 1.0f, 1.0f, 1.0f, 1.0f);

        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    private void evalStartRoofVertex(float lx, float ly, float lz, int screenW, int screenH,
                                     boolean exactWorld, Matrix4f fallbackMat, Vector3f out) {
        if (exactWorld) {
            Vector3f proj = anchor.projectCanonicalRoofToGui(lx, ly, lz, screenW, screenH);
            if (proj != null) {
                out.set(proj);
                return;
            }
        }
        out.set(lx, ly, lz);
        fallbackMat.transformPosition(out);
    }

    private static Matrix4f buildRoofMatrix(float cx, float cy, float cz, float scale,
                                            float yawDeg, float pitchDeg, float rollDeg, float pivotY) {
        return new Matrix4f()
                .translate(cx, cy, cz)
                .scale(scale, -scale, scale)
                .rotateZ((float) Math.toRadians(rollDeg))
                .rotateX((float) Math.toRadians(pitchDeg))
                .rotateY((float) Math.toRadians(yawDeg))
                .translate(-FreePaintRoof3DViewport.PIVOT_X, -pivotY, -FreePaintRoof3DViewport.PIVOT_Z);
    }

    private void renderRoofSpinFlyIn(FreePaintRoof3DViewport vp, List<FreePaintRoofGeometry.Quad> quads,
                                     FreePaintRoofConfig cfg, float pivotY, int screenW, int screenH,
                                     boolean exactWorld, float t,
                                     float sx, float sy, float sScale, float sYaw, float sPitch,
                                     float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.PLAYER_ATTACK_SWEEP, 1.45f, 0.20f);
        }
        float moveT = easeOutCubic(t);
        float ctrlX = (sx + tx) * 0.5f + spinDir * 48.0f;
        float ctrlY = Math.min(sy, ty) - 46.0f;
        float cx = quadBezier(sx, ctrlX, tx, moveT);
        float cy = quadBezier(sy, ctrlY, ty, moveT);
        float swoop = (float) Math.sin(Math.PI * t);
        float curScale = Mth.lerp(easeOutBack(t, 1.15f), sScale, tScale) * (1.0f + 0.18f * swoop);

        float spinT = easeInOutCubic(t);
        float curYaw = Mth.lerp(spinT, sYaw, tYaw + spinDir * 360.0f);
        float curPitch = Mth.lerp(spinT, sPitch, tPitch) + swoop * 18.0f;
        float curRoll = swoop * spinDir * 20.0f;

        Matrix4f animMat = buildRoofMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, curRoll, pivotY);
        if (exactWorld && t < 0.22f) {
            float blend = smoothstep(0.0f, 0.22f, t);
            Matrix4f fallbackStart = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY);
            Vector3f pWorld = new Vector3f();
            Vector3f pAnim = new Vector3f();
            VertexDeformer morph = (lx, ly, lz, out) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, true, fallbackStart, pWorld);
                pAnim.set(lx, ly, lz);
                animMat.transformPosition(pAnim);
                out.set(pWorld).lerp(pAnim, blend);
            };
            drawDeformedRoof(vp, quads, cfg, morph, 2, 2, 1.0f, 1.0f, 1.0f, 1.0f);
        } else {
            drawRigidRoof(vp, quads, cfg, animMat, 1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private void renderRoofTwistPretzel(FreePaintRoof3DViewport vp, List<FreePaintRoofGeometry.Quad> quads,
                                        FreePaintRoofConfig cfg, float pivotY, int screenW, int screenH,
                                        boolean exactWorld, float t,
                                        float sx, float sy, float sScale, float sYaw, float sPitch,
                                        float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.WOOL_PLACE, 1.25f, 0.25f);
        }
        if (!landSfxPlayed && t >= 0.78f) {
            landSfxPlayed = true;
            playUiSfx(SoundEvents.SLIME_JUMP_SMALL, 1.35f, 0.22f);
        }
        float moveT = easeInOutCubic(t);
        float cx = Mth.lerp(moveT, sx, tx);
        float cy = Mth.lerp(moveT, sy, ty) - (float) Math.sin(Math.PI * t) * 24.0f;
        float curScale = Mth.lerp(easeOutCubic(t), sScale, tScale);
        float curYaw = Mth.lerp(moveT, sYaw, tYaw) + (float) Math.sin(Math.PI * t) * spinDir * 42.0f;
        float curPitch = Mth.lerp(moveT, sPitch, tPitch);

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

        Matrix4f baseMat = buildRoofMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, 0.0f, pivotY);
        Matrix4f fallbackStart = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY);
        float worldBlend = exactWorld ? smoothstep(0.0f, 0.20f, t) : 1.0f;
        Vector3f pWorld = new Vector3f();

        VertexDeformer pretzel = (lx, ly, lz, out) -> {
            float dx = lx - FreePaintRoof3DViewport.PIVOT_X;
            float dy = ly - pivotY;
            float dz = lz - FreePaintRoof3DViewport.PIVOT_Z;
            float waist = 1.0f - 0.34f * twistNorm * (float) Math.sin(Math.PI * Mth.clamp(lx, 0.0f, 1.0f));
            float angle = dx * twistRad;
            float cos = (float) Math.cos(angle);
            float sin = (float) Math.sin(angle);
            float ry = (dy * cos - dz * sin) * waist;
            float rz = (dy * sin + dz * cos) * waist;
            float rx = dx * (1.0f + 0.14f * twistNorm);
            out.set(FreePaintRoof3DViewport.PIVOT_X + rx, pivotY + ry, FreePaintRoof3DViewport.PIVOT_Z + rz);
            baseMat.transformPosition(out);
            if (worldBlend < 0.999f) {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, true, fallbackStart, pWorld);
                out.lerp(pWorld, 1.0f - worldBlend);
            }
        };
        drawDeformedRoof(vp, quads, cfg, pretzel, 10, 4, 1.0f, 1.0f, 1.0f, 1.0f);
    }

    private void renderRoofTouhouShikigami(FreePaintRoof3DViewport vp, List<FreePaintRoofGeometry.Quad> quads,
                                           FreePaintRoofConfig cfg, float pivotY, int screenW, int screenH,
                                           boolean exactWorld, float t,
                                           float sx, float sy, float sScale, float sYaw, float sPitch,
                                           float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.AMETHYST_BLOCK_CHIME, 1.45f, 0.40f);
        }
        if (!landSfxPlayed && t >= 0.72f) {
            landSfxPlayed = true;
            playUiSfx(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.65f, 0.25f);
        }

        int trailCount = 6;
        for (int k = trailCount; k >= 1; k--) {
            float sampleT = t - k * 0.028f;
            if (sampleT <= 0.0f || sampleT >= 0.96f) continue;
            float alpha = (1.0f - k / (float) (trailCount + 1)) * 0.42f * (1.0f - smoothstep(0.80f, 1.0f, t));
            if (alpha <= 0.02f) continue;
            Matrix4f trailMat = roofShikigamiPose(sampleT, pivotY, sx, sy, sScale, sYaw, sPitch,
                    tx, ty, tScale, tYaw, tPitch);
            float gold = (k & 1) == 0 ? 1.0f : 0.72f;
            drawRigidRoof(vp, quads, cfg, trailMat, gold, 0.92f, 1.0f, alpha);
        }

        if (t > 0.46f) {
            float ringT = (t - 0.46f) / 0.54f;
            drawMagicCircle(tx, ty, 430.0f, tScale * (0.58f + 0.82f * easeOutCubic(ringT)),
                    spinDir * ringT * 140.0f, 1.0f - smoothstep(0.55f, 1.0f, ringT));
        }

        Matrix4f mainMat = roofShikigamiPose(t, pivotY, sx, sy, sScale, sYaw, sPitch,
                tx, ty, tScale, tYaw, tPitch);
        if (exactWorld && t < 0.16f) {
            float blend = smoothstep(0.0f, 0.16f, t);
            Matrix4f fallbackStart = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY);
            Vector3f pWorld = new Vector3f();
            Vector3f pMain = new Vector3f();
            VertexDeformer morph = (lx, ly, lz, out) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, true, fallbackStart, pWorld);
                pMain.set(lx, ly, lz);
                mainMat.transformPosition(pMain);
                out.set(pWorld).lerp(pMain, blend);
            };
            drawDeformedRoof(vp, quads, cfg, morph, 2, 2, 1.0f, 1.0f, 1.0f, 1.0f);
        } else {
            drawRigidRoof(vp, quads, cfg, mainMat, 1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private Matrix4f roofShikigamiPose(float t, float pivotY,
                                       float sx, float sy, float sScale, float sYaw, float sPitch,
                                       float tx, float ty, float tScale, float tYaw, float tPitch) {
        float u = easeOutCubic(t);
        float baseX = Mth.lerp(u, sx, tx);
        float baseY = Mth.lerp(u, sy, ty);
        float spiralRadius = (1.0f - u) * (1.0f - u) * 76.0f * (float) Math.sin(Math.PI * Math.min(1.0f, t * 1.15f));
        float spiralAngle = spinDir * (float) (t * Math.PI * 3.2);
        float cx = baseX + (float) Math.cos(spiralAngle) * spiralRadius;
        float cy = baseY + (float) Math.sin(spiralAngle) * spiralRadius * 0.72f;

        float scale = Mth.lerp(easeOutCubic(t), sScale, tScale);
        float rollT = easeOutQuart(t);
        float curRoll = spinDir * (1.0f - rollT) * 1080.0f;
        float env = (float) Math.sin(Math.PI * t);
        float curYaw = Mth.lerp(rollT, sYaw, tYaw) + (float) Math.cos(spiralAngle) * env * 38.0f;
        float curPitch = Mth.lerp(rollT, sPitch, tPitch) + (float) Math.sin(spiralAngle) * env * 34.0f;
        return buildRoofMatrix(cx, cy, 460.0f, scale, curYaw, curPitch, curRoll, pivotY);
    }

    private void renderRoofCornerStepIn(FreePaintRoof3DViewport vp, List<FreePaintRoofGeometry.Quad> quads,
                                        FreePaintRoofConfig cfg, float pivotY, int screenW, int screenH,
                                        boolean exactWorld, float t,
                                        float sx, float sy, float sScale, float sYaw, float sPitch,
                                        float tx, float ty, float tScale, float tYaw, float tPitch) {
        Matrix4f fallbackStartMat = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY);
        Matrix4f targetMat = buildRoofMatrix(tx, ty, 460.0f, tScale, tYaw, tPitch, 0.0f, pivotY);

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
        float[] delays = new float[4];
        float[] durs = new float[4];
        for (int i = 0; i < 4; i++) {
            int diff = Math.abs(i - leadCorner);
            int dist = Math.min(diff, 4 - diff);
            if (dist == 0) {
                delays[i] = 0.00f; durs[i] = 0.44f;
            } else if (dist == 1) {
                boolean firstAdj = ((leadCorner + 1) % 4) == i;
                delays[i] = firstAdj ? 0.16f : 0.25f;
                durs[i] = 0.44f;
            } else {
                delays[i] = 0.38f; durs[i] = 0.52f;
            }
        }

        Vector3f[] curBot = new Vector3f[4];
        Vector3f[] curTop = new Vector3f[4];
        for (int i = 0; i < 4; i++) {
            float u = Mth.clamp((t - delays[i]) / durs[i], 0.0f, 1.0f);
            if (!cornerTapPlayed[i] && u >= 0.85f) {
                cornerTapPlayed[i] = true;
                int order = delays[i] == 0.0f ? 0 : delays[i] < 0.20f ? 1 : delays[i] < 0.30f ? 2 : 3;
                playUiSfx(SoundEvents.WOODEN_BUTTON_CLICK_ON, 0.95f + order * 0.16f, 0.18f);
            }
            float ease = easeOutBack(u, 1.25f);
            float hopY = -(float) Math.sin(Math.PI * u) * 26.0f;

            float cx = cornerXZ[i][0];
            float cz = cornerXZ[i][1];

            Vector3f b0 = new Vector3f();
            Vector3f t0 = new Vector3f();
            evalStartRoofVertex(cx, minY, cz, screenW, screenH, exactWorld, fallbackStartMat, b0);
            evalStartRoofVertex(cx, maxY, cz, screenW, screenH, exactWorld, fallbackStartMat, t0);

            Vector3f b1 = targetMat.transformPosition(new Vector3f(cx, minY, cz));
            Vector3f t1 = targetMat.transformPosition(new Vector3f(cx, maxY, cz));

            curBot[i] = new Vector3f(b0).lerp(b1, ease);
            curBot[i].y += hopY;
            curTop[i] = new Vector3f(t0).lerp(t1, ease);
            curTop[i].y += hopY;
        }

        VertexDeformer cornerStep = (lx, ly, lz, out) -> {
            float u = Mth.clamp((lx - fMinX) / xSpan, 0.0f, 1.0f);
            float w = Mth.clamp((ly - fMinY) / ySpan, 0.0f, 1.0f);
            float v = Mth.clamp((lz - fMinZ) / zSpan, 0.0f, 1.0f);
            float w00 = (1.0f - u) * (1.0f - v);
            float w10 = u * (1.0f - v);
            float w11 = u * v;
            float w01 = (1.0f - u) * v;

            float bx = curBot[0].x * w00 + curBot[1].x * w10 + curBot[2].x * w11 + curBot[3].x * w01;
            float by = curBot[0].y * w00 + curBot[1].y * w10 + curBot[2].y * w11 + curBot[3].y * w01;
            float bz = curBot[0].z * w00 + curBot[1].z * w10 + curBot[2].z * w11 + curBot[3].z * w01;

            float txp = curTop[0].x * w00 + curTop[1].x * w10 + curTop[2].x * w11 + curTop[3].x * w01;
            float typ = curTop[0].y * w00 + curTop[1].y * w10 + curTop[2].y * w11 + curTop[3].y * w01;
            float tzp = curTop[0].z * w00 + curTop[1].z * w10 + curTop[2].z * w11 + curTop[3].z * w01;

            out.set(Mth.lerp(w, bx, txp), Mth.lerp(w, by, typ), Mth.lerp(w, bz, tzp));
        };
        drawDeformedRoof(vp, quads, cfg, cornerStep, 4, 2, 1.0f, 1.0f, 1.0f, 1.0f);
    }

    private void renderRoofVanishAndCrash(FreePaintRoof3DViewport vp, List<FreePaintRoofGeometry.Quad> quads,
                                          FreePaintRoofConfig cfg, float pivotY, int screenW, int screenH,
                                          boolean exactWorld, float t,
                                          float sx, float sy, float sScale, float sYaw, float sPitch,
                                          float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (t < 0.16f) {
            if (!startSfxPlayed) {
                startSfxPlayed = true;
                playUiSfx(SoundEvents.CHICKEN_EGG, 1.55f, 0.25f);
            }
            float u = t / 0.16f;
            float squashX = 1.0f + 0.35f * (float) Math.sin(Math.PI * u);
            float squashY = Math.max(0.02f, 1.0f - u * u);
            Matrix4f fallback = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY);
            VertexDeformer vanish = (lx, ly, lz, out) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, exactWorld, fallback, out);
                out.x = sx + (out.x - sx) * squashX;
                out.y = sy + (out.y - sy) * squashY;
            };
            drawDeformedRoof(vp, quads, cfg, vanish, 2, 2, 1.0f, 1.0f, 1.0f, 1.0f - u * 0.4f);
            return;
        }
        if (t < 0.32f) {
            return;
        }
        float u = (t - 0.32f) / 0.68f;
        float offX, offY;
        switch (crashEdge) {
            case 0 -> { offX = tx + spinDir * 45.0f; offY = -tScale * 1.35f; }
            case 1 -> { offX = -tScale * 1.35f; offY = ty - 70.0f; }
            case 2 -> { offX = screenW + tScale * 1.35f; offY = ty - 70.0f; }
            default -> { offX = tx + spinDir * 60.0f; offY = screenH + tScale * 1.25f; }
        }

        float cx, cy, curYaw, curPitch, curRoll, sxMul = 1.0f, syMul = 1.0f;
        if (u < 0.56f) {
            float f = u / 0.56f;
            float easeX = easeOutQuad(f);
            float easeY = f * f;
            cx = Mth.lerp(easeX, offX, tx);
            cy = (crashEdge == 3)
                    ? quadBezier(offY, ty - 90.0f, ty, f)
                    : Mth.lerp(easeY, offY, ty);
            curYaw = tYaw + spinDir * (1.0f - f) * 430.0f;
            curPitch = tPitch + (1.0f - f) * 280.0f;
            curRoll = spinDir * (1.0f - f) * 510.0f;
        } else {
            if (!landSfxPlayed) {
                landSfxPlayed = true;
                playUiSfx(SoundEvents.PLAYER_SMALL_FALL, 1.08f, 0.36f);
            }
            float b = (u - 0.56f) / 0.44f;
            float bounce = (float) Math.abs(Math.sin(b * Math.PI * 2.0)) * (1.0f - b) * (1.0f - b);
            float impactSquash = (float) Math.exp(-b * 7.5) * (float) Math.cos(b * Math.PI * 4.0);
            cx = tx + (float) Math.sin(b * Math.PI * 5.0) * (1.0f - b) * 4.0f;
            cy = ty - bounce * 36.0f;
            sxMul = 1.0f + 0.20f * Math.max(0.0f, impactSquash);
            syMul = 1.0f - 0.18f * Math.max(0.0f, impactSquash);
            float recover = smoothstep(0.0f, 1.0f, b);
            curYaw = Mth.lerp(recover, tYaw + spinDir * 35.0f, tYaw);
            curPitch = Mth.lerp(recover, tPitch - 28.0f, tPitch);
            curRoll = Mth.lerp(recover, spinDir * 24.0f, 0.0f);
        }

        Matrix4f mat = new Matrix4f()
                .translate(cx, cy, 460.0f)
                .scale(tScale * sxMul, -tScale * syMul, tScale)
                .rotateZ((float) Math.toRadians(curRoll))
                .rotateX((float) Math.toRadians(curPitch))
                .rotateY((float) Math.toRadians(curYaw))
                .translate(-FreePaintRoof3DViewport.PIVOT_X, -pivotY, -FreePaintRoof3DViewport.PIVOT_Z);
        drawRigidRoof(vp, quads, cfg, mat, 1.0f, 1.0f, 1.0f, 1.0f);
    }

    private void renderRoofEndermanTeleport(FreePaintRoof3DViewport vp, List<FreePaintRoofGeometry.Quad> quads,
                                            FreePaintRoofConfig cfg, float pivotY, int screenW, int screenH,
                                            boolean exactWorld, float t,
                                            float sx, float sy, float sScale, float sYaw, float sPitch,
                                            float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.ENDERMAN_TELEPORT, 1.08f, 0.45f);
        }
        if (!midSfxPlayed && t >= 0.50f) {
            midSfxPlayed = true;
            playUiSfx(SoundEvents.ENDERMAN_TELEPORT, 0.90f, 0.48f);
        }
        if (!particlesSeeded) {
            particlesSeeded = true;
            seedEndermanParticles(sx, sy, tx, ty, sScale, tScale);
        }

        if (t < 0.28f) {
            float u = t / 0.28f;
            float jitterX = ((float) Math.sin(t * 210.0) * 6.0f) * u;
            float scaleX = Math.max(0.04f, 1.0f - u * 0.92f);
            float scaleY = 1.0f + u * 0.75f;
            float rTint = Mth.lerp(u, 1.0f, 0.85f);
            float gTint = Mth.lerp(u, 1.0f, 0.35f);
            float bTint = 1.0f;
            Matrix4f fallback = buildRoofMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f, pivotY);
            VertexDeformer vanish = (lx, ly, lz, out) -> {
                evalStartRoofVertex(lx, ly, lz, screenW, screenH, exactWorld, fallback, out);
                out.x = sx + jitterX + (out.x - sx) * scaleX;
                out.y = sy + (out.y - sy) * scaleY;
            };
            drawDeformedRoof(vp, quads, cfg, vanish, 2, 2, rTint, gTint, bTint, 1.0f - u * 0.7f);
        } else if (t >= 0.50f) {
            float u = (t - 0.50f) / 0.50f;
            float ease = easeOutBack(u, 1.15f);
            float jitterX = (1.0f - u) * (1.0f - u) * (float) Math.sin(t * 190.0) * 8.0f;
            float scaleX = Mth.lerp(ease, 0.08f, 1.0f);
            float scaleY = Mth.lerp(easeOutCubic(u), 1.65f, 1.0f);
            float flash = 1.0f - smoothstep(0.0f, 0.55f, u);
            float rTint = Mth.lerp(flash, 1.0f, 0.88f);
            float gTint = Mth.lerp(flash, 1.0f, 0.40f);
            float bTint = 1.0f;
            Matrix4f mat = new Matrix4f()
                    .translate(tx + jitterX, ty, 460.0f)
                    .scale(tScale * scaleX, -tScale * scaleY, tScale)
                    .rotateX((float) Math.toRadians(tPitch))
                    .rotateY((float) Math.toRadians(tYaw))
                    .translate(-FreePaintRoof3DViewport.PIVOT_X, -pivotY, -FreePaintRoof3DViewport.PIVOT_Z);
            drawRigidRoof(vp, quads, cfg, mat, rTint, gTint, bTint, Mth.clamp(u * 2.4f, 0.25f, 1.0f));
        }

        drawPortalParticles(t);
    }

    private static void drawRigidRoof(FreePaintRoof3DViewport vp, List<FreePaintRoofGeometry.Quad> quads,
                                      FreePaintRoofConfig cfg, Matrix4f mat,
                                      float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(Mth.clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        int edgeRgb = cfg.edgeColorRgb();
        int gutterRgb = cfg.gutterColorRgb();
        ResourceLocation solidWhite = vp.solidWhiteLocation();

        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        for (var q : quads) {
            ResourceLocation texLoc;
            float cr = 1.0f, cg = 1.0f, cb = 1.0f;
            if (q.kind() == FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE && q.slot() != null) {
                texLoc = vp.slotTextureLocation(q.slot());
            } else if (q.kind() == FreePaintRoofGeometry.QuadKind.GUTTER_SOLID) {
                texLoc = solidWhite;
                cr = ((gutterRgb >>> 16) & 0xFF) / 255.0f;
                cg = ((gutterRgb >>> 8) & 0xFF) / 255.0f;
                cb = (gutterRgb & 0xFF) / 255.0f;
            } else {
                texLoc = solidWhite;
                cr = ((edgeRgb >>> 16) & 0xFF) / 255.0f;
                cg = ((edgeRgb >>> 8) & 0xFF) / 255.0f;
                cb = (edgeRgb & 0xFF) / 255.0f;
            }
            if (texLoc == null) continue;

            float shade = vp.quadShade(q.nx(), q.ny(), q.nz());
            int r = Mth.clamp(Math.round(cr * shade * rMul * 255.0f), 0, 255);
            int g = Mth.clamp(Math.round(cg * shade * gMul * 255.0f), 0, 255);
            int b = Mth.clamp(Math.round(cb * shade * bMul * 255.0f), 0, 255);

            RenderSystem.setShaderTexture(0, texLoc);
            try (ByteBufferBuilder mem = new ByteBufferBuilder(256)) {
                BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                bb.addVertex(mat, q.x0(), q.y0(), q.z0()).setUv(q.u0(), q.v0()).setColor(r, g, b, a);
                bb.addVertex(mat, q.x1(), q.y1(), q.z1()).setUv(q.u1(), q.v1()).setColor(r, g, b, a);
                bb.addVertex(mat, q.x2(), q.y2(), q.z2()).setUv(q.u2(), q.v2()).setColor(r, g, b, a);
                bb.addVertex(mat, q.x3(), q.y3(), q.z3()).setUv(q.u3(), q.v3()).setColor(r, g, b, a);
                var mesh = bb.build();
                if (mesh != null) BufferUploader.drawWithShader(mesh);
            }
        }
    }

    private static void drawDeformedRoof(FreePaintRoof3DViewport vp, List<FreePaintRoofGeometry.Quad> quads,
                                         FreePaintRoofConfig cfg, VertexDeformer deformer,
                                         int segsU, int segsV,
                                         float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(Mth.clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        int edgeRgb = cfg.edgeColorRgb();
        int gutterRgb = cfg.gutterColorRgb();
        ResourceLocation solidWhite = vp.solidWhiteLocation();
        Vector3f p00 = new Vector3f(), p01 = new Vector3f(), p11 = new Vector3f(), p10 = new Vector3f();

        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        for (var q : quads) {
            ResourceLocation texLoc;
            float cr = 1.0f, cg = 1.0f, cb = 1.0f;
            boolean isTextured = q.kind() == FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE && q.slot() != null;
            if (isTextured) {
                texLoc = vp.slotTextureLocation(q.slot());
            } else if (q.kind() == FreePaintRoofGeometry.QuadKind.GUTTER_SOLID) {
                texLoc = solidWhite;
                cr = ((gutterRgb >>> 16) & 0xFF) / 255.0f;
                cg = ((gutterRgb >>> 8) & 0xFF) / 255.0f;
                cb = (gutterRgb & 0xFF) / 255.0f;
            } else {
                texLoc = solidWhite;
                cr = ((edgeRgb >>> 16) & 0xFF) / 255.0f;
                cg = ((edgeRgb >>> 8) & 0xFF) / 255.0f;
                cb = (edgeRgb & 0xFF) / 255.0f;
            }
            if (texLoc == null) continue;

            float shade = vp.quadShade(q.nx(), q.ny(), q.nz());
            int r = Mth.clamp(Math.round(cr * shade * rMul * 255.0f), 0, 255);
            int g = Mth.clamp(Math.round(cg * shade * gMul * 255.0f), 0, 255);
            int b = Mth.clamp(Math.round(cb * shade * bMul * 255.0f), 0, 255);

            int su = isTextured ? segsU : Math.max(2, segsU / 3);
            int sv = isTextured ? segsV : Math.max(1, segsV / 2);

            RenderSystem.setShaderTexture(0, texLoc);
            try (ByteBufferBuilder mem = new ByteBufferBuilder(Math.max(256, su * sv * 128))) {
                BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                for (int iy = 0; iy < sv; iy++) {
                    float fv0 = (float) iy / sv;
                    float fv1 = (float) (iy + 1) / sv;
                    for (int ix = 0; ix < su; ix++) {
                        float fu0 = (float) ix / su;
                        float fu1 = (float) (ix + 1) / su;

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

                        bb.addVertex(p00.x, p00.y, p00.z).setUv(u00, v00).setColor(r, g, b, a);
                        bb.addVertex(p01.x, p01.y, p01.z).setUv(u01, v01).setColor(r, g, b, a);
                        bb.addVertex(p11.x, p11.y, p11.z).setUv(u11, v11).setColor(r, g, b, a);
                        bb.addVertex(p10.x, p10.y, p10.z).setUv(u10, v10).setColor(r, g, b, a);
                    }
                }
                var mesh = bb.build();
                if (mesh != null) BufferUploader.drawWithShader(mesh);
            }
        }
    }

    private static void evalRoofQuadDeformed(FreePaintRoofGeometry.Quad q, float u, float v,
                                             VertexDeformer deformer, Vector3f out) {
        // Quad vertex order: 0=TL(u=0,v=0), 1=BL(u=0,v=1), 2=BR(u=1,v=1), 3=TR(u=1,v=0)
        float lx = bilerp(q.x0(), q.x3(), q.x1(), q.x2(), u, v);
        float ly = bilerp(q.y0(), q.y3(), q.y1(), q.y2(), u, v);
        float lz = bilerp(q.z0(), q.z3(), q.z1(), q.z2(), u, v);
        deformer.deform(lx, ly, lz, out);
    }

    // =========================================================================
    // Free Paint Omni Block (随心涂·万象方块) — All 6 Playful Entrance Animations
    // =========================================================================

    void renderOmniOverlay(GuiGraphics gui, int screenW, int screenH,
                           FreePaintOmni3DViewport viewport, FreePaintOmniConfig cfg, float frameT) {
        if (!viewport.hasValidTarget()) return;
        float t = Mth.clamp(frameT, 0.0f, 1.0f);
        if (cfg == null) cfg = FreePaintOmniConfig.DEFAULT;

        float targetX = viewport.lastTargetScreenX();
        float targetY = viewport.lastTargetScreenY();
        float targetScale = viewport.lastTargetScreenScale();
        float targetYaw = viewport.yaw();
        float targetPitch = viewport.pitch();

        float[] liveAnchor = anchor.resolveCenterAndScale(0.0, 1.0, screenW, screenH);
        float startX = liveAnchor != null ? liveAnchor[0] : screenW * 0.5f;
        float startY = liveAnchor != null ? liveAnchor[1] : screenH - 28.0f;
        float startScale = liveAnchor != null ? liveAnchor[2] : targetScale * 0.55f;

        float startYaw = targetYaw - 90.0f;
        float startPitch = 10.0f;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gameRenderer != null && anchor.valid()) {
            Camera cam = mc.gameRenderer.getMainCamera();
            if (cam != null) {
                startPitch = Mth.clamp(-cam.getXRot(), -65.0f, 65.0f);
                if (anchor.blockFacing() != null && anchor.blockFacing().getAxis().isHorizontal()) {
                    float faceYaw = switch (anchor.blockFacing()) {
                        case SOUTH -> 0.0f;
                        case WEST -> 90.0f;
                        case NORTH -> 180.0f;
                        default -> -90.0f;
                    };
                    startYaw = Mth.wrapDegrees(faceYaw - cam.getYRot() + 180.0f);
                } else {
                    startYaw = 0.0f;
                }
            }
        }

        boolean hasExactWorldVertices = anchor.blockPos() != null && anchor.blockFacing() != null && hasWorldCamera
                && anchor.projectCanonicalToGui(0.5f, 0.5f, 0.5f, 0.0, 1.0, screenW, screenH) != null;

        List<FreePaintOmniGeometry.Quad> quads = FreePaintOmniGeometry.buildQuads(Direction.SOUTH, cfg);

        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        switch (style) {
            case SPIN_FLY_IN -> renderOmniSpinFlyIn(viewport, quads, screenW, screenH, hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch, targetX, targetY, targetScale, targetYaw, targetPitch);
            case TWIST_PRETZEL -> renderOmniTwistPretzel(viewport, quads, screenW, screenH, hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch, targetX, targetY, targetScale, targetYaw, targetPitch);
            case TOUHOU_SHIKIGAMI -> renderOmniTouhouShikigami(viewport, quads, screenW, screenH, hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch, targetX, targetY, targetScale, targetYaw, targetPitch);
            case CORNER_STEP_IN -> renderOmniCornerStepIn(viewport, quads, screenW, screenH, hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch, targetX, targetY, targetScale, targetYaw, targetPitch);
            case VANISH_AND_CRASH_IN -> renderOmniVanishAndCrash(viewport, quads, screenW, screenH, hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch, targetX, targetY, targetScale, targetYaw, targetPitch);
            case ENDERMAN_TELEPORT -> renderOmniEndermanTeleport(viewport, quads, screenW, screenH, hasExactWorldVertices, t,
                    startX, startY, startScale, startYaw, startPitch, targetX, targetY, targetScale, targetYaw, targetPitch);
        }

        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    void renderOmniLandedOverlay(GuiGraphics gui, FreePaintOmni3DViewport viewport, FreePaintOmniConfig cfg) {
        if (!viewport.hasValidTarget()) return;
        if (cfg == null) cfg = FreePaintOmniConfig.DEFAULT;
        Matrix4f targetMat = buildPanelMatrix(
                viewport.lastTargetScreenX(), viewport.lastTargetScreenY(), 460.0f,
                viewport.lastTargetScreenScale(), viewport.yaw(), viewport.pitch(), 0.0f);
        List<FreePaintOmniGeometry.Quad> quads = FreePaintOmniGeometry.buildQuads(Direction.SOUTH, cfg);

        gui.flush();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        drawRigidOmni(viewport, quads, targetMat, 1.0f, 1.0f, 1.0f, 1.0f);

        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    private void renderOmniSpinFlyIn(FreePaintOmni3DViewport vp, List<FreePaintOmniGeometry.Quad> quads,
                                     int screenW, int screenH, boolean exactWorld, float t,
                                     float sx, float sy, float sScale, float sYaw, float sPitch,
                                     float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.PLAYER_ATTACK_SWEEP, 1.45f, 0.20f);
        }
        float moveT = easeOutCubic(t);
        float ctrlX = (sx + tx) * 0.5f + spinDir * 48.0f;
        float ctrlY = Math.min(sy, ty) - 46.0f;
        float cx = quadBezier(sx, ctrlX, tx, moveT);
        float cy = quadBezier(sy, ctrlY, ty, moveT);
        float swoop = (float) Math.sin(Math.PI * t);
        float curScale = Mth.lerp(easeOutBack(t, 1.15f), sScale, tScale) * (1.0f + 0.18f * swoop);

        float spinT = easeInOutCubic(t);
        float curYaw = Mth.lerp(spinT, sYaw, tYaw + spinDir * 360.0f);
        float curPitch = Mth.lerp(spinT, sPitch, tPitch) + swoop * 18.0f;
        float curRoll = swoop * spinDir * 20.0f;

        Matrix4f animMat = buildPanelMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, curRoll);
        if (exactWorld && t < 0.22f) {
            float blend = smoothstep(0.0f, 0.22f, t);
            Matrix4f fallbackStart = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
            Vector3f pWorld = new Vector3f();
            Vector3f pAnim = new Vector3f();
            VertexDeformer morph = (lx, ly, lz, out) -> {
                evalStartVertex(lx, ly, lz, 0.0, 1.0, screenW, screenH, true, fallbackStart, pWorld);
                pAnim.set(lx, ly, lz);
                animMat.transformPosition(pAnim);
                out.set(pWorld).lerp(pAnim, blend);
            };
            drawDeformedOmni(vp, quads, morph, 3, 3, 1.0f, 1.0f, 1.0f, 1.0f);
        } else {
            drawRigidOmni(vp, quads, animMat, 1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private void renderOmniTwistPretzel(FreePaintOmni3DViewport vp, List<FreePaintOmniGeometry.Quad> quads,
                                        int screenW, int screenH, boolean exactWorld, float t,
                                        float sx, float sy, float sScale, float sYaw, float sPitch,
                                        float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.WOOL_PLACE, 1.25f, 0.25f);
        }
        if (!landSfxPlayed && t >= 0.78f) {
            landSfxPlayed = true;
            playUiSfx(SoundEvents.SLIME_JUMP_SMALL, 1.35f, 0.22f);
        }
        float moveT = easeInOutCubic(t);
        float cx = Mth.lerp(moveT, sx, tx);
        float cy = Mth.lerp(moveT, sy, ty) - (float) Math.sin(Math.PI * t) * 24.0f;
        float curScale = Mth.lerp(easeOutCubic(t), sScale, tScale);
        float curYaw = Mth.lerp(moveT, sYaw, tYaw) + (float) Math.sin(Math.PI * t) * spinDir * 42.0f;
        float curPitch = Mth.lerp(moveT, sPitch, tPitch);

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

        float[] b = omniQuadBounds(quads);
        float midX = (b[0] + b[1]) * 0.5f, midY = (b[2] + b[3]) * 0.5f, midZ = (b[4] + b[5]) * 0.5f;
        float ySpan = Math.max(0.05f, b[3] - b[2]);

        Matrix4f baseMat = buildPanelMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, 0.0f);
        Matrix4f fallbackStart = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
        float worldBlend = exactWorld ? smoothstep(0.0f, 0.20f, t) : 1.0f;
        Vector3f pWorld = new Vector3f();

        VertexDeformer pretzel = (lx, ly, lz, out) -> {
            float dx = lx - midX;
            float dy = ly - midY;
            float dz = lz - midZ;
            float ny = Mth.clamp((ly - b[2]) / ySpan, 0.0f, 1.0f);
            float waist = 1.0f - 0.34f * twistNorm * (float) Math.sin(Math.PI * ny);
            float angle = (dy / Math.max(0.25f, ySpan)) * twistRad;
            float cos = (float) Math.cos(angle);
            float sin = (float) Math.sin(angle);
            float rx = (dx * cos - dz * sin) * waist;
            float rz = (dx * sin + dz * cos) * waist;
            float ry = dy * (1.0f + 0.14f * twistNorm);
            out.set(midX + rx, midY + ry, midZ + rz);
            baseMat.transformPosition(out);
            if (worldBlend < 0.999f) {
                evalStartVertex(lx, ly, lz, 0.0, 1.0, screenW, screenH, true, fallbackStart, pWorld);
                out.lerp(pWorld, 1.0f - worldBlend);
            }
        };
        drawDeformedOmni(vp, quads, pretzel, 10, 10, 1.0f, 1.0f, 1.0f, 1.0f);
    }

    private void renderOmniTouhouShikigami(FreePaintOmni3DViewport vp, List<FreePaintOmniGeometry.Quad> quads,
                                           int screenW, int screenH, boolean exactWorld, float t,
                                           float sx, float sy, float sScale, float sYaw, float sPitch,
                                           float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.AMETHYST_BLOCK_CHIME, 1.45f, 0.40f);
        }
        if (!landSfxPlayed && t >= 0.72f) {
            landSfxPlayed = true;
            playUiSfx(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.65f, 0.25f);
        }

        int trailCount = 6;
        for (int k = trailCount; k >= 1; k--) {
            float sampleT = t - k * 0.028f;
            if (sampleT <= 0.0f || sampleT >= 0.96f) continue;
            float alpha = (1.0f - k / (float) (trailCount + 1)) * 0.42f * (1.0f - smoothstep(0.80f, 1.0f, t));
            if (alpha <= 0.02f) continue;
            Matrix4f trailMat = shikigamiPose(sampleT, sx, sy, sScale, sYaw, sPitch, tx, ty, tScale, tYaw, tPitch);
            float gold = (k & 1) == 0 ? 1.0f : 0.72f;
            drawRigidOmni(vp, quads, trailMat, gold, 0.92f, 1.0f, alpha);
        }

        if (t > 0.46f) {
            float ringT = (t - 0.46f) / 0.54f;
            drawMagicCircle(tx, ty, 430.0f, tScale * (0.48f + 0.76f * easeOutCubic(ringT)),
                    spinDir * ringT * 140.0f, 1.0f - smoothstep(0.55f, 1.0f, ringT));
        }

        Matrix4f mainMat = shikigamiPose(t, sx, sy, sScale, sYaw, sPitch, tx, ty, tScale, tYaw, tPitch);
        if (exactWorld && t < 0.16f) {
            float blend = smoothstep(0.0f, 0.16f, t);
            Matrix4f fallbackStart = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
            Vector3f pWorld = new Vector3f();
            Vector3f pMain = new Vector3f();
            VertexDeformer morph = (lx, ly, lz, out) -> {
                evalStartVertex(lx, ly, lz, 0.0, 1.0, screenW, screenH, true, fallbackStart, pWorld);
                pMain.set(lx, ly, lz);
                mainMat.transformPosition(pMain);
                out.set(pWorld).lerp(pMain, blend);
            };
            drawDeformedOmni(vp, quads, morph, 3, 3, 1.0f, 1.0f, 1.0f, 1.0f);
        } else {
            drawRigidOmni(vp, quads, mainMat, 1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private void renderOmniCornerStepIn(FreePaintOmni3DViewport vp, List<FreePaintOmniGeometry.Quad> quads,
                                        int screenW, int screenH, boolean exactWorld, float t,
                                        float sx, float sy, float sScale, float sYaw, float sPitch,
                                        float tx, float ty, float tScale, float tYaw, float tPitch) {
        Matrix4f fallbackStartMat = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
        Matrix4f targetMat = buildPanelMatrix(tx, ty, 460.0f, tScale, tYaw, tPitch, 0.0f);

        float[] b = omniQuadBounds(quads);
        float minX = b[0], maxX = b[1], minY = b[2], maxY = b[3], minZ = b[4], maxZ = b[5];
        float xSpan = Math.max(1e-4f, maxX - minX);
        float ySpan = Math.max(1e-4f, maxY - minY);
        float zSpan = Math.max(1e-4f, maxZ - minZ);

        float[][] cornerXY = {{minX, minY}, {maxX, minY}, {maxX, maxY}, {minX, maxY}};
        float[] delays = new float[4];
        float[] durs = new float[4];
        for (int i = 0; i < 4; i++) {
            int diff = Math.abs(i - leadCorner);
            int dist = Math.min(diff, 4 - diff);
            if (dist == 0) {
                delays[i] = 0.00f; durs[i] = 0.44f;
            } else if (dist == 1) {
                boolean firstAdj = ((leadCorner + 1) % 4) == i;
                delays[i] = firstAdj ? 0.16f : 0.25f;
                durs[i] = 0.44f;
            } else {
                delays[i] = 0.38f; durs[i] = 0.52f;
            }
        }

        Vector3f[] curBack = new Vector3f[4];
        Vector3f[] curFront = new Vector3f[4];
        for (int i = 0; i < 4; i++) {
            float u = Mth.clamp((t - delays[i]) / durs[i], 0.0f, 1.0f);
            if (!cornerTapPlayed[i] && u >= 0.85f) {
                cornerTapPlayed[i] = true;
                int order = delays[i] == 0.0f ? 0 : delays[i] < 0.20f ? 1 : delays[i] < 0.30f ? 2 : 3;
                playUiSfx(SoundEvents.WOODEN_BUTTON_CLICK_ON, 0.95f + order * 0.16f, 0.18f);
            }
            float ease = easeOutBack(u, 1.25f);
            float hopY = -(float) Math.sin(Math.PI * u) * 26.0f;

            float cx = cornerXY[i][0], cy = cornerXY[i][1];
            Vector3f b0 = new Vector3f(), f0 = new Vector3f();
            evalStartVertex(cx, cy, minZ, 0.0, 1.0, screenW, screenH, exactWorld, fallbackStartMat, b0);
            evalStartVertex(cx, cy, maxZ, 0.0, 1.0, screenW, screenH, exactWorld, fallbackStartMat, f0);

            Vector3f b1 = targetMat.transformPosition(new Vector3f(cx, cy, minZ));
            Vector3f f1 = targetMat.transformPosition(new Vector3f(cx, cy, maxZ));

            curBack[i] = new Vector3f(b0).lerp(b1, ease);
            curBack[i].y += hopY;
            curFront[i] = new Vector3f(f0).lerp(f1, ease);
            curFront[i].y += hopY;
        }

        VertexDeformer cornerStep = (lx, ly, lz, out) -> {
            float u = Mth.clamp((lx - minX) / xSpan, 0.0f, 1.0f);
            float v = Mth.clamp((ly - minY) / ySpan, 0.0f, 1.0f);
            float w = Mth.clamp((lz - minZ) / zSpan, 0.0f, 1.0f);
            float w00 = (1.0f - u) * (1.0f - v);
            float w10 = u * (1.0f - v);
            float w11 = u * v;
            float w01 = (1.0f - u) * v;

            float bx = curBack[0].x * w00 + curBack[1].x * w10 + curBack[2].x * w11 + curBack[3].x * w01;
            float by = curBack[0].y * w00 + curBack[1].y * w10 + curBack[2].y * w11 + curBack[3].y * w01;
            float bz = curBack[0].z * w00 + curBack[1].z * w10 + curBack[2].z * w11 + curBack[3].z * w01;

            float fx = curFront[0].x * w00 + curFront[1].x * w10 + curFront[2].x * w11 + curFront[3].x * w01;
            float fy = curFront[0].y * w00 + curFront[1].y * w10 + curFront[2].y * w11 + curFront[3].y * w01;
            float fz = curFront[0].z * w00 + curFront[1].z * w10 + curFront[2].z * w11 + curFront[3].z * w01;

            out.set(Mth.lerp(w, bx, fx), Mth.lerp(w, by, fy), Mth.lerp(w, bz, fz));
        };
        drawDeformedOmni(vp, quads, cornerStep, 6, 6, 1.0f, 1.0f, 1.0f, 1.0f);
    }

    private void renderOmniVanishAndCrash(FreePaintOmni3DViewport vp, List<FreePaintOmniGeometry.Quad> quads,
                                          int screenW, int screenH, boolean exactWorld, float t,
                                          float sx, float sy, float sScale, float sYaw, float sPitch,
                                          float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (t < 0.16f) {
            if (!startSfxPlayed) {
                startSfxPlayed = true;
                playUiSfx(SoundEvents.CHICKEN_EGG, 1.55f, 0.25f);
            }
            float u = t / 0.16f;
            float squashX = 1.0f + 0.35f * (float) Math.sin(Math.PI * u);
            float squashY = Math.max(0.02f, 1.0f - u * u);
            Matrix4f fallback = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
            VertexDeformer vanish = (lx, ly, lz, out) -> {
                evalStartVertex(lx, ly, lz, 0.0, 1.0, screenW, screenH, exactWorld, fallback, out);
                out.x = sx + (out.x - sx) * squashX;
                out.y = sy + (out.y - sy) * squashY;
            };
            drawDeformedOmni(vp, quads, vanish, 3, 3, 1.0f, 1.0f, 1.0f, 1.0f - u * 0.4f);
            return;
        }
        if (t < 0.32f) return;

        float u = (t - 0.32f) / 0.68f;
        float offX, offY;
        switch (crashEdge) {
            case 0 -> { offX = tx + spinDir * 45.0f; offY = -tScale * 1.2f; }
            case 1 -> { offX = -tScale * 1.2f; offY = ty - 70.0f; }
            case 2 -> { offX = screenW + tScale * 1.2f; offY = ty - 70.0f; }
            default -> { offX = tx + spinDir * 60.0f; offY = screenH + tScale * 1.1f; }
        }

        float cx, cy, curYaw, curPitch, curRoll, sxMul = 1.0f, syMul = 1.0f;
        if (u < 0.56f) {
            float f = u / 0.56f;
            cx = Mth.lerp(easeOutQuad(f), offX, tx);
            cy = (crashEdge == 3) ? quadBezier(offY, ty - 90.0f, ty, f) : Mth.lerp(f * f, offY, ty);
            curYaw = tYaw + spinDir * (1.0f - f) * 430.0f;
            curPitch = tPitch + (1.0f - f) * 280.0f;
            curRoll = spinDir * (1.0f - f) * 510.0f;
        } else {
            if (!landSfxPlayed) {
                landSfxPlayed = true;
                playUiSfx(SoundEvents.PLAYER_SMALL_FALL, 1.08f, 0.36f);
            }
            float b = (u - 0.56f) / 0.44f;
            float bounce = (float) Math.abs(Math.sin(b * Math.PI * 2.0)) * (1.0f - b) * (1.0f - b);
            float impactSquash = (float) Math.exp(-b * 7.5) * (float) Math.cos(b * Math.PI * 4.0);
            cx = tx + (float) Math.sin(b * Math.PI * 5.0) * (1.0f - b) * 4.0f;
            cy = ty - bounce * 36.0f;
            sxMul = 1.0f + 0.20f * Math.max(0.0f, impactSquash);
            syMul = 1.0f - 0.18f * Math.max(0.0f, impactSquash);
            float recover = smoothstep(0.0f, 1.0f, b);
            curYaw = Mth.lerp(recover, tYaw + spinDir * 35.0f, tYaw);
            curPitch = Mth.lerp(recover, tPitch - 28.0f, tPitch);
            curRoll = Mth.lerp(recover, spinDir * 24.0f, 0.0f);
        }

        Matrix4f mat = new Matrix4f()
                .translate(cx, cy, 460.0f)
                .scale(tScale * sxMul, -tScale * syMul, tScale)
                .rotateZ((float) Math.toRadians(curRoll))
                .rotateX((float) Math.toRadians(curPitch))
                .rotateY((float) Math.toRadians(curYaw))
                .translate(-0.5f, -0.5f, -0.5f);
        drawRigidOmni(vp, quads, mat, 1.0f, 1.0f, 1.0f, 1.0f);
    }

    private void renderOmniEndermanTeleport(FreePaintOmni3DViewport vp, List<FreePaintOmniGeometry.Quad> quads,
                                            int screenW, int screenH, boolean exactWorld, float t,
                                            float sx, float sy, float sScale, float sYaw, float sPitch,
                                            float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.ENDERMAN_TELEPORT, 1.08f, 0.45f);
        }
        if (!midSfxPlayed && t >= 0.50f) {
            midSfxPlayed = true;
            playUiSfx(SoundEvents.ENDERMAN_TELEPORT, 0.90f, 0.48f);
        }
        if (!particlesSeeded) {
            particlesSeeded = true;
            seedEndermanParticles(sx, sy, tx, ty, sScale, tScale);
        }

        if (t < 0.28f) {
            float u = t / 0.28f;
            float jitterX = ((float) Math.sin(t * 210.0) * 6.0f) * u;
            float scaleX = Math.max(0.04f, 1.0f - u * 0.92f);
            float scaleY = 1.0f + u * 0.75f;
            float rTint = Mth.lerp(u, 1.0f, 0.85f);
            float gTint = Mth.lerp(u, 1.0f, 0.35f);
            Matrix4f fallback = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
            VertexDeformer vanish = (lx, ly, lz, out) -> {
                evalStartVertex(lx, ly, lz, 0.0, 1.0, screenW, screenH, exactWorld, fallback, out);
                out.x = sx + jitterX + (out.x - sx) * scaleX;
                out.y = sy + (out.y - sy) * scaleY;
            };
            drawDeformedOmni(vp, quads, vanish, 3, 3, rTint, gTint, 1.0f, 1.0f - u * 0.7f);
        } else if (t >= 0.50f) {
            float u = (t - 0.50f) / 0.50f;
            float ease = easeOutBack(u, 1.15f);
            float jitterX = (1.0f - u) * (1.0f - u) * (float) Math.sin(t * 190.0) * 8.0f;
            float scaleX = Mth.lerp(ease, 0.08f, 1.0f);
            float scaleY = Mth.lerp(easeOutCubic(u), 1.65f, 1.0f);
            float flash = 1.0f - smoothstep(0.0f, 0.55f, u);
            float rTint = Mth.lerp(flash, 1.0f, 0.88f);
            float gTint = Mth.lerp(flash, 1.0f, 0.40f);
            Matrix4f mat = new Matrix4f()
                    .translate(tx + jitterX, ty, 460.0f)
                    .scale(tScale * scaleX, -tScale * scaleY, tScale)
                    .rotateX((float) Math.toRadians(tPitch))
                    .rotateY((float) Math.toRadians(tYaw))
                    .translate(-0.5f, -0.5f, -0.5f);
            drawRigidOmni(vp, quads, mat, rTint, gTint, 1.0f, Mth.clamp(u * 2.4f, 0.25f, 1.0f));
        }
        drawPortalParticles(t);
    }

    private static float[] omniQuadBounds(List<FreePaintOmniGeometry.Quad> quads) {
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
        return new float[]{minX, maxX, minY, maxY, minZ, maxZ};
    }

    private static void drawRigidOmni(FreePaintOmni3DViewport vp, List<FreePaintOmniGeometry.Quad> quads,
                                      Matrix4f mat, float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(Mth.clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        boolean shaded = vp.isShadingEnabled();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        for (var q : quads) {
            ResourceLocation tex = vp.faceTextureLocation(q.face());
            if (tex == null) continue;
            float shade = shaded ? FreePaintOmni3DViewport.faceShade(q.face()) : 1.0f;
            int cr = Math.round(Mth.clamp(shade * rMul, 0.0f, 1.0f) * 255.0f);
            int cg = Math.round(Mth.clamp(shade * gMul, 0.0f, 1.0f) * 255.0f);
            int cb = Math.round(Mth.clamp(shade * bMul, 0.0f, 1.0f) * 255.0f);
            RenderSystem.setShaderTexture(0, tex);
            try (ByteBufferBuilder mem = new ByteBufferBuilder(256)) {
                BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                bb.addVertex(mat, q.x0(), q.y0(), q.z0()).setUv(q.u0(), q.v0()).setColor(cr, cg, cb, a);
                bb.addVertex(mat, q.x1(), q.y1(), q.z1()).setUv(q.u1(), q.v1()).setColor(cr, cg, cb, a);
                bb.addVertex(mat, q.x2(), q.y2(), q.z2()).setUv(q.u2(), q.v2()).setColor(cr, cg, cb, a);
                bb.addVertex(mat, q.x3(), q.y3(), q.z3()).setUv(q.u3(), q.v3()).setColor(cr, cg, cb, a);
                var mesh = bb.build();
                if (mesh != null) BufferUploader.drawWithShader(mesh);
            }
        }
    }

    private static void drawDeformedOmni(FreePaintOmni3DViewport vp, List<FreePaintOmniGeometry.Quad> quads,
                                         VertexDeformer deformer, int segsU, int segsV,
                                         float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(Mth.clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        boolean shaded = vp.isShadingEnabled();
        Vector3f p00 = new Vector3f(), p01 = new Vector3f(), p11 = new Vector3f(), p10 = new Vector3f();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        for (var q : quads) {
            ResourceLocation tex = vp.faceTextureLocation(q.face());
            if (tex == null) continue;
            float shade = shaded ? FreePaintOmni3DViewport.faceShade(q.face()) : 1.0f;
            int cr = Math.round(Mth.clamp(shade * rMul, 0.0f, 1.0f) * 255.0f);
            int cg = Math.round(Mth.clamp(shade * gMul, 0.0f, 1.0f) * 255.0f);
            int cb = Math.round(Mth.clamp(shade * bMul, 0.0f, 1.0f) * 255.0f);
            RenderSystem.setShaderTexture(0, tex);
            try (ByteBufferBuilder mem = new ByteBufferBuilder(Math.max(256, segsU * segsV * 128))) {
                BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                for (int iy = 0; iy < segsV; iy++) {
                    float fv0 = (float) iy / segsV;
                    float fv1 = (float) (iy + 1) / segsV;
                    for (int ix = 0; ix < segsU; ix++) {
                        float fu0 = (float) ix / segsU;
                        float fu1 = (float) (ix + 1) / segsU;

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

                        bb.addVertex(p00.x, p00.y, p00.z).setUv(u00, v00).setColor(cr, cg, cb, a);
                        bb.addVertex(p01.x, p01.y, p01.z).setUv(u01, v01).setColor(cr, cg, cb, a);
                        bb.addVertex(p11.x, p11.y, p11.z).setUv(u11, v11).setColor(cr, cg, cb, a);
                        bb.addVertex(p10.x, p10.y, p10.z).setUv(u10, v10).setColor(cr, cg, cb, a);
                    }
                }
                var mesh = bb.build();
                if (mesh != null) BufferUploader.drawWithShader(mesh);
            }
        }
    }

    private static void evalOmniQuadDeformed(FreePaintOmniGeometry.Quad q, float u, float v,
                                             VertexDeformer deformer, Vector3f out) {
        float lx = bilerp(q.x0(), q.x3(), q.x1(), q.x2(), u, v);
        float ly = bilerp(q.y0(), q.y3(), q.y1(), q.y2(), u, v);
        float lz = bilerp(q.z0(), q.z3(), q.z1(), q.z2(), u, v);
        deformer.deform(lx, ly, lz, out);
    }

    private static float bilerp(float tl, float tr, float bl, float br, float u, float v) {
        return Mth.lerp(v, Mth.lerp(u, tl, tr), Mth.lerp(u, bl, br));
    }

    /**
     * Evaluates the exact projected screen-space position of canonical point (lx, ly, lz) on the real world block,
     * falling back to {@code fallbackMat} if the point is behind the camera or not a world block.
     */
    private void evalStartVertex(float lx, float ly, float lz, double minN, double maxN,
                                 int screenW, int screenH, boolean exactWorld, Matrix4f fallbackMat, Vector3f out) {
        if (exactWorld) {
            Vector3f proj = anchor.projectCanonicalToGui(lx, ly, lz, minN, maxN, screenW, screenH);
            if (proj != null) {
                out.set(proj);
                return;
            }
        }
        out.set(lx, ly, lz);
        fallbackMat.transformPosition(out);
    }

    // ---- 1. SPIN_FLY_IN: 360° spin + swoop arc from exact world vertices into viewport ----

    private void renderSpinFlyIn(FreePaint3DViewport vp, int screenW, int screenH, boolean exactWorld,
                                 float thickness, double minN, double maxN, float t,
                                 float sx, float sy, float sScale, float sYaw, float sPitch,
                                 float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.PLAYER_ATTACK_SWEEP, 1.45f, 0.20f);
        }
        float moveT = easeOutCubic(t);
        float ctrlX = (sx + tx) * 0.5f + spinDir * 48.0f;
        float ctrlY = Math.min(sy, ty) - 46.0f;
        float cx = quadBezier(sx, ctrlX, tx, moveT);
        float cy = quadBezier(sy, ctrlY, ty, moveT);
        float swoop = (float) Math.sin(Math.PI * t);
        float curScale = Mth.lerp(easeOutBack(t, 1.15f), sScale, tScale) * (1.0f + 0.18f * swoop);

        float spinT = easeInOutCubic(t);
        float curYaw = Mth.lerp(spinT, sYaw, tYaw + spinDir * 360.0f);
        float curPitch = Mth.lerp(spinT, sPitch, tPitch) + swoop * 18.0f;
        float curRoll = swoop * spinDir * 20.0f;

        Matrix4f animMat = buildPanelMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, curRoll);
        if (exactWorld && t < 0.22f) {
            // Smoothly morph from the EXACT perspective-projected world vertices at t=0 into the spinning flight pose
            float blend = smoothstep(0.0f, 0.22f, t);
            Matrix4f fallbackStart = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
            Vector3f pWorld = new Vector3f();
            Vector3f pAnim = new Vector3f();
            VertexDeformer morph = (lx, ly, lz, out) -> {
                evalStartVertex(lx, ly, lz, minN, maxN, screenW, screenH, true, fallbackStart, pWorld);
                pAnim.set(lx, ly, lz);
                animMat.transformPosition(pAnim);
                out.set(pWorld).lerp(pAnim, blend);
            };
            drawDeformedPanel(vp, morph, 4, 4, thickness, minN, maxN, 1.0f, 1.0f, 1.0f, 1.0f);
        } else {
            drawRigidPanel(vp, animMat, thickness, minN, maxN, 1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    // ---- 2. TWIST_PRETZEL: 540° helical twist like a pretzel, then elastic snap-straight ----

    private void renderTwistPretzel(FreePaint3DViewport vp, int screenW, int screenH, boolean exactWorld,
                                    float thickness, double minN, double maxN, float t,
                                    float sx, float sy, float sScale, float sYaw, float sPitch,
                                    float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.WOOL_PLACE, 1.25f, 0.25f);
        }
        if (!landSfxPlayed && t >= 0.78f) {
            landSfxPlayed = true;
            playUiSfx(SoundEvents.SLIME_JUMP_SMALL, 1.35f, 0.22f);
        }
        float moveT = easeInOutCubic(t);
        float cx = Mth.lerp(moveT, sx, tx);
        float cy = Mth.lerp(moveT, sy, ty) - (float) Math.sin(Math.PI * t) * 24.0f;
        float curScale = Mth.lerp(easeOutCubic(t), sScale, tScale);
        float curYaw = Mth.lerp(moveT, sYaw, tYaw) + (float) Math.sin(Math.PI * t) * spinDir * 42.0f;
        float curPitch = Mth.lerp(moveT, sPitch, tPitch);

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

        Matrix4f baseMat = buildPanelMatrix(cx, cy, 460.0f, curScale, curYaw, curPitch, 0.0f);
        Matrix4f fallbackStart = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
        float worldBlend = exactWorld ? smoothstep(0.0f, 0.20f, t) : 1.0f;
        Vector3f pWorld = new Vector3f();

        VertexDeformer pretzel = (lx, ly, lz, out) -> {
            float dx = lx - 0.5f;
            float dy = ly - 0.5f;
            float dz = lz - midZ;
            float waist = 1.0f - 0.34f * twistNorm * (float) Math.sin(Math.PI * Mth.clamp(ly, 0.0f, 1.0f));
            float angle = dy * twistRad;
            float cos = (float) Math.cos(angle);
            float sin = (float) Math.sin(angle);
            float rx = (dx * cos - dz * sin) * waist;
            float rz = (dx * sin + dz * cos) * waist;
            float ry = dy * (1.0f + 0.14f * twistNorm);
            out.set(0.5f + rx, 0.5f + ry, midZ + rz);
            baseMat.transformPosition(out);
            if (worldBlend < 0.999f) {
                evalStartVertex(lx, ly, lz, minN, maxN, screenW, screenH, true, fallbackStart, pWorld);
                out.lerp(pWorld, 1.0f - worldBlend);
            }
        };
        drawDeformedPanel(vp, pretzel, 14, 14, thickness, minN, maxN, 1.0f, 1.0f, 1.0f, 1.0f);
    }

    // ---- 3. TOUHOU_SHIKIGAMI: Spinning ofuda/shikigami helix + afterimages + 8-point magic circle ----

    private void renderTouhouShikigami(FreePaint3DViewport vp, int screenW, int screenH, boolean exactWorld,
                                       float thickness, double minN, double maxN, float t,
                                       float sx, float sy, float sScale, float sYaw, float sPitch,
                                       float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.AMETHYST_BLOCK_CHIME, 1.45f, 0.40f);
        }
        if (!landSfxPlayed && t >= 0.72f) {
            landSfxPlayed = true;
            playUiSfx(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.65f, 0.25f);
        }

        int trailCount = 6;
        for (int k = trailCount; k >= 1; k--) {
            float sampleT = t - k * 0.028f;
            if (sampleT <= 0.0f || sampleT >= 0.96f) continue;
            float alpha = (1.0f - k / (float) (trailCount + 1)) * 0.42f * (1.0f - smoothstep(0.80f, 1.0f, t));
            if (alpha <= 0.02f) continue;
            Matrix4f trailMat = shikigamiPose(sampleT, sx, sy, sScale, sYaw, sPitch, tx, ty, tScale, tYaw, tPitch);
            float gold = (k & 1) == 0 ? 1.0f : 0.72f;
            drawRigidPanel(vp, trailMat, thickness, minN, maxN, gold, 0.92f, 1.0f, alpha);
        }

        if (t > 0.46f) {
            float ringT = (t - 0.46f) / 0.54f;
            drawMagicCircle(tx, ty, 430.0f, tScale * (0.45f + 0.72f * easeOutCubic(ringT)),
                    spinDir * ringT * 140.0f, 1.0f - smoothstep(0.55f, 1.0f, ringT));
        }

        Matrix4f mainMat = shikigamiPose(t, sx, sy, sScale, sYaw, sPitch, tx, ty, tScale, tYaw, tPitch);
        if (exactWorld && t < 0.16f) {
            float blend = smoothstep(0.0f, 0.16f, t);
            Matrix4f fallbackStart = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
            Vector3f pWorld = new Vector3f();
            Vector3f pMain = new Vector3f();
            VertexDeformer morph = (lx, ly, lz, out) -> {
                evalStartVertex(lx, ly, lz, minN, maxN, screenW, screenH, true, fallbackStart, pWorld);
                pMain.set(lx, ly, lz);
                mainMat.transformPosition(pMain);
                out.set(pWorld).lerp(pMain, blend);
            };
            drawDeformedPanel(vp, morph, 4, 4, thickness, minN, maxN, 1.0f, 1.0f, 1.0f, 1.0f);
        } else {
            drawRigidPanel(vp, mainMat, thickness, minN, maxN, 1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private Matrix4f shikigamiPose(float t, float sx, float sy, float sScale, float sYaw, float sPitch,
                                   float tx, float ty, float tScale, float tYaw, float tPitch) {
        float u = easeOutCubic(t);
        float baseX = Mth.lerp(u, sx, tx);
        float baseY = Mth.lerp(u, sy, ty);
        float spiralRadius = (1.0f - u) * (1.0f - u) * 76.0f * (float) Math.sin(Math.PI * Math.min(1.0f, t * 1.15f));
        float spiralAngle = spinDir * (float) (t * Math.PI * 3.2);
        float cx = baseX + (float) Math.cos(spiralAngle) * spiralRadius;
        float cy = baseY + (float) Math.sin(spiralAngle) * spiralRadius * 0.72f;

        float scale = Mth.lerp(easeOutCubic(t), sScale, tScale);
        float rollT = easeOutQuart(t);
        float curRoll = spinDir * (1.0f - rollT) * 1080.0f;
        float env = (float) Math.sin(Math.PI * t);
        float curYaw = Mth.lerp(rollT, sYaw, tYaw) + (float) Math.cos(spiralAngle) * env * 38.0f;
        float curPitch = Mth.lerp(rollT, sPitch, tPitch) + (float) Math.sin(spiralAngle) * env * 34.0f;
        return buildPanelMatrix(cx, cy, 460.0f, scale, curYaw, curPitch, curRoll);
    }

    private static void drawMagicCircle(float cx, float cy, float z, float radius, float rotDeg, float alpha) {
        if (alpha <= 0.01f) return;
        int aGold = Math.round(alpha * 210.0f);
        int aCyan = Math.round(alpha * 165.0f);
        int colGold = (aGold << 24) | 0xFFE88A;
        int colCyan = (aCyan << 24) | 0x7AE8FF;
        float rot = (float) Math.toRadians(rotDeg);

        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.disableDepthTest();
        try (ByteBufferBuilder mem = new ByteBufferBuilder(4096)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            int segs = 32;
            for (int i = 0; i < segs; i++) {
                float a0 = rot + (float) (i * 2.0 * Math.PI / segs);
                float a1 = rot + (float) ((i + 1) * 2.0 * Math.PI / segs);
                line2D(bb, cx + (float) Math.cos(a0) * radius, cy + (float) Math.sin(a0) * radius, z,
                        cx + (float) Math.cos(a1) * radius, cy + (float) Math.sin(a1) * radius, z, colGold);
                float rIn = radius * 0.78f;
                line2D(bb, cx + (float) Math.cos(a0) * rIn, cy + (float) Math.sin(a0) * rIn, z,
                        cx + (float) Math.cos(a1) * rIn, cy + (float) Math.sin(a1) * rIn, z, colCyan);
            }
            for (int sq = 0; sq < 2; sq++) {
                float offset = rot + sq * (float) (Math.PI * 0.25);
                int col = sq == 0 ? colGold : colCyan;
                for (int i = 0; i < 4; i++) {
                    float a0 = offset + i * (float) (Math.PI * 0.5);
                    float a1 = offset + (i + 1) * (float) (Math.PI * 0.5);
                    line2D(bb, cx + (float) Math.cos(a0) * radius * 0.96f, cy + (float) Math.sin(a0) * radius * 0.96f, z,
                            cx + (float) Math.cos(a1) * radius * 0.96f, cy + (float) Math.sin(a1) * radius * 0.96f, z, col);
                }
            }
            var mesh = bb.build();
            if (mesh != null) BufferUploader.drawWithShader(mesh);
        }
        RenderSystem.enableDepthTest();
    }

    // ---- 4. CORNER_STEP_IN: Each of the 4 EXACT world corners steps independently into target ----

    private void renderCornerStepIn(FreePaint3DViewport vp, int screenW, int screenH, boolean exactWorld,
                                    float thickness, double minN, double maxN, float t,
                                    float sx, float sy, float sScale, float sYaw, float sPitch,
                                    float tx, float ty, float tScale, float tYaw, float tPitch) {
        // Order: 0=BL(0,0), 1=BR(1,0), 2=TR(1,1), 3=TL(0,1)
        Matrix4f fallbackStartMat = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
        Matrix4f targetMat = buildPanelMatrix(tx, ty, 460.0f, tScale, tYaw, tPitch, 0.0f);

        float fMinN = (float) minN;
        float fMaxN = (float) maxN;
        float zSpan = Math.max(1e-4f, fMaxN - fMinN);
        float[][] cornerUV = {{0f, 0f}, {1f, 0f}, {1f, 1f}, {0f, 1f}};

        float[] delays = new float[4];
        float[] durs = new float[4];
        for (int i = 0; i < 4; i++) {
            int diff = Math.abs(i - leadCorner);
            int dist = Math.min(diff, 4 - diff);
            if (dist == 0) {
                delays[i] = 0.00f; durs[i] = 0.44f;
            } else if (dist == 1) {
                boolean firstAdj = ((leadCorner + 1) % 4) == i;
                delays[i] = firstAdj ? 0.16f : 0.25f;
                durs[i] = 0.44f;
            } else {
                delays[i] = 0.38f; durs[i] = 0.52f;
            }
        }

        // Interpolate BOTH back-plane (minN) and front-plane (maxN) corners directly from exact projected world vertices!
        Vector3f[] curBack = new Vector3f[4];
        Vector3f[] curFront = new Vector3f[4];
        for (int i = 0; i < 4; i++) {
            float u = Mth.clamp((t - delays[i]) / durs[i], 0.0f, 1.0f);
            if (!cornerTapPlayed[i] && u >= 0.85f) {
                cornerTapPlayed[i] = true;
                int order = delays[i] == 0.0f ? 0 : delays[i] < 0.20f ? 1 : delays[i] < 0.30f ? 2 : 3;
                playUiSfx(SoundEvents.WOODEN_BUTTON_CLICK_ON, 0.95f + order * 0.16f, 0.18f);
            }
            float ease = easeOutBack(u, 1.25f);
            float hopY = -(float) Math.sin(Math.PI * u) * 26.0f;

            float cx = cornerUV[i][0];
            float cy = cornerUV[i][1];

            Vector3f b0 = new Vector3f();
            Vector3f f0 = new Vector3f();
            evalStartVertex(cx, cy, fMinN, minN, maxN, screenW, screenH, exactWorld, fallbackStartMat, b0);
            evalStartVertex(cx, cy, fMaxN, minN, maxN, screenW, screenH, exactWorld, fallbackStartMat, f0);

            Vector3f b1 = targetMat.transformPosition(new Vector3f(cx, cy, fMinN));
            Vector3f f1 = targetMat.transformPosition(new Vector3f(cx, cy, fMaxN));

            curBack[i] = new Vector3f(b0).lerp(b1, ease);
            curBack[i].y += hopY;
            curFront[i] = new Vector3f(f0).lerp(f1, ease);
            curFront[i].y += hopY;
        }

        VertexDeformer cornerStep = (lx, ly, lz, out) -> {
            float u = Mth.clamp(lx, 0.0f, 1.0f);
            float v = Mth.clamp(ly, 0.0f, 1.0f);
            float w = Mth.clamp((lz - fMinN) / zSpan, 0.0f, 1.0f);
            float w00 = (1.0f - u) * (1.0f - v);
            float w10 = u * (1.0f - v);
            float w11 = u * v;
            float w01 = (1.0f - u) * v;

            float bx = curBack[0].x * w00 + curBack[1].x * w10 + curBack[2].x * w11 + curBack[3].x * w01;
            float by = curBack[0].y * w00 + curBack[1].y * w10 + curBack[2].y * w11 + curBack[3].y * w01;
            float bz = curBack[0].z * w00 + curBack[1].z * w10 + curBack[2].z * w11 + curBack[3].z * w01;

            float fx = curFront[0].x * w00 + curFront[1].x * w10 + curFront[2].x * w11 + curFront[3].x * w01;
            float fy = curFront[0].y * w00 + curFront[1].y * w10 + curFront[2].y * w11 + curFront[3].y * w01;
            float fz = curFront[0].z * w00 + curFront[1].z * w10 + curFront[2].z * w11 + curFront[3].z * w01;

            out.set(Mth.lerp(w, bx, fx), Mth.lerp(w, by, fy), Mth.lerp(w, bz, fz));
        };
        drawDeformedPanel(vp, cornerStep, 8, 8, thickness, minN, maxN, 1.0f, 1.0f, 1.0f, 1.0f);
    }

    // ---- 5. VANISH_AND_CRASH_IN: Squashes & vanishes at EXACT world block, then crashes in from random edge ----

    private void renderVanishAndCrash(FreePaint3DViewport vp, int screenW, int screenH, boolean exactWorld,
                                      float thickness, double minN, double maxN, float t,
                                      float sx, float sy, float sScale, float sYaw, float sPitch,
                                      float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (t < 0.16f) {
            if (!startSfxPlayed) {
                startSfxPlayed = true;
                playUiSfx(SoundEvents.CHICKEN_EGG, 1.55f, 0.25f);
            }
            float u = t / 0.16f;
            float squashX = 1.0f + 0.35f * (float) Math.sin(Math.PI * u);
            float squashY = Math.max(0.02f, 1.0f - u * u);
            Matrix4f fallback = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
            VertexDeformer vanish = (lx, ly, lz, out) -> {
                evalStartVertex(lx, ly, lz, minN, maxN, screenW, screenH, exactWorld, fallback, out);
                out.x = sx + (out.x - sx) * squashX;
                out.y = sy + (out.y - sy) * squashY;
            };
            drawDeformedPanel(vp, vanish, 3, 3, thickness, minN, maxN, 1.0f, 1.0f, 1.0f, 1.0f - u * 0.4f);
            return;
        }
        if (t < 0.32f) {
            return;
        }
        float u = (t - 0.32f) / 0.68f;
        float offX, offY;
        switch (crashEdge) {
            case 0 -> { offX = tx + spinDir * 45.0f; offY = -tScale * 1.2f; }
            case 1 -> { offX = -tScale * 1.2f; offY = ty - 70.0f; }
            case 2 -> { offX = screenW + tScale * 1.2f; offY = ty - 70.0f; }
            default -> { offX = tx + spinDir * 60.0f; offY = screenH + tScale * 1.1f; }
        }

        float cx, cy, curYaw, curPitch, curRoll, sxMul = 1.0f, syMul = 1.0f;
        if (u < 0.56f) {
            float f = u / 0.56f;
            float easeX = easeOutQuad(f);
            float easeY = f * f;
            cx = Mth.lerp(easeX, offX, tx);
            cy = (crashEdge == 3)
                    ? quadBezier(offY, ty - 90.0f, ty, f)
                    : Mth.lerp(easeY, offY, ty);
            curYaw = tYaw + spinDir * (1.0f - f) * 430.0f;
            curPitch = tPitch + (1.0f - f) * 280.0f;
            curRoll = spinDir * (1.0f - f) * 510.0f;
        } else {
            if (!landSfxPlayed) {
                landSfxPlayed = true;
                playUiSfx(SoundEvents.PLAYER_SMALL_FALL, 1.08f, 0.36f);
            }
            float b = (u - 0.56f) / 0.44f;
            float bounce = (float) Math.abs(Math.sin(b * Math.PI * 2.0)) * (1.0f - b) * (1.0f - b);
            float impactSquash = (float) Math.exp(-b * 7.5) * (float) Math.cos(b * Math.PI * 4.0);
            cx = tx + (float) Math.sin(b * Math.PI * 5.0) * (1.0f - b) * 4.0f;
            cy = ty - bounce * 36.0f;
            sxMul = 1.0f + 0.20f * Math.max(0.0f, impactSquash);
            syMul = 1.0f - 0.18f * Math.max(0.0f, impactSquash);
            float recover = smoothstep(0.0f, 1.0f, b);
            curYaw = Mth.lerp(recover, tYaw + spinDir * 35.0f, tYaw);
            curPitch = Mth.lerp(recover, tPitch - 28.0f, tPitch);
            curRoll = Mth.lerp(recover, spinDir * 24.0f, 0.0f);
        }

        Matrix4f mat = new Matrix4f()
                .translate(cx, cy, 460.0f)
                .scale(tScale * sxMul, -tScale * syMul, tScale)
                .rotateZ((float) Math.toRadians(curRoll))
                .rotateX((float) Math.toRadians(curPitch))
                .rotateY((float) Math.toRadians(curYaw))
                .translate(-0.5f, -0.5f, -0.5f);
        drawRigidPanel(vp, mat, thickness, minN, maxN, 1.0f, 1.0f, 1.0f, 1.0f);
    }

    // ---- 6. ENDERMAN_TELEPORT: Portal particles + Enderman vanish at EXACT world block & appear SFX ----

    private void renderEndermanTeleport(FreePaint3DViewport vp, int screenW, int screenH, boolean exactWorld,
                                        float thickness, double minN, double maxN, float t,
                                        float sx, float sy, float sScale, float sYaw, float sPitch,
                                        float tx, float ty, float tScale, float tYaw, float tPitch) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSfx(SoundEvents.ENDERMAN_TELEPORT, 1.08f, 0.45f);
        }
        if (!midSfxPlayed && t >= 0.50f) {
            midSfxPlayed = true;
            playUiSfx(SoundEvents.ENDERMAN_TELEPORT, 0.90f, 0.48f);
        }
        if (!particlesSeeded) {
            particlesSeeded = true;
            seedEndermanParticles(sx, sy, tx, ty, sScale, tScale);
        }

        if (t < 0.28f) {
            float u = t / 0.28f;
            float jitterX = ((float) Math.sin(t * 210.0) * 6.0f) * u;
            float scaleX = Math.max(0.04f, 1.0f - u * 0.92f);
            float scaleY = 1.0f + u * 0.75f;
            float rTint = Mth.lerp(u, 1.0f, 0.85f);
            float gTint = Mth.lerp(u, 1.0f, 0.35f);
            float bTint = 1.0f;
            Matrix4f fallback = buildPanelMatrix(sx, sy, 460.0f, sScale, sYaw, sPitch, 0.0f);
            VertexDeformer vanish = (lx, ly, lz, out) -> {
                evalStartVertex(lx, ly, lz, minN, maxN, screenW, screenH, exactWorld, fallback, out);
                out.x = sx + jitterX + (out.x - sx) * scaleX;
                out.y = sy + (out.y - sy) * scaleY;
            };
            drawDeformedPanel(vp, vanish, 3, 3, thickness, minN, maxN, rTint, gTint, bTint, 1.0f - u * 0.7f);
        } else if (t >= 0.50f) {
            float u = (t - 0.50f) / 0.50f;
            float ease = easeOutBack(u, 1.15f);
            float jitterX = (1.0f - u) * (1.0f - u) * (float) Math.sin(t * 190.0) * 8.0f;
            float scaleX = Mth.lerp(ease, 0.08f, 1.0f);
            float scaleY = Mth.lerp(easeOutCubic(u), 1.65f, 1.0f);
            float flash = 1.0f - smoothstep(0.0f, 0.55f, u);
            float rTint = Mth.lerp(flash, 1.0f, 0.88f);
            float gTint = Mth.lerp(flash, 1.0f, 0.40f);
            float bTint = 1.0f;
            Matrix4f mat = new Matrix4f()
                    .translate(tx + jitterX, ty, 460.0f)
                    .scale(tScale * scaleX, -tScale * scaleY, tScale)
                    .rotateX((float) Math.toRadians(tPitch))
                    .rotateY((float) Math.toRadians(tYaw))
                    .translate(-0.5f, -0.5f, -0.5f);
            drawRigidPanel(vp, mat, thickness, minN, maxN, rTint, gTint, bTint, Mth.clamp(u * 2.4f, 0.25f, 1.0f));
        }

        drawPortalParticles(t);
    }

    private void seedEndermanParticles(float sx, float sy, float tx, float ty, float sScale, float tScale) {
        var rng = ThreadLocalRandom.current();
        int[] palette = {0xCC44FF, 0x9B28E8, 0xE678FF, 0x6E1CB8, 0xF3B0FF};
        // Burst 1: Departure explosion from world anchor
        for (int i = 0; i < 36; i++) {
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
        // Burst 2: Swirl inward into the viewport before appearance
        for (int i = 0; i < 32; i++) {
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
        // Burst 3: Arrival explosion out of viewport center
        for (int i = 0; i < 38; i++) {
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

    private void drawPortalParticles(float t) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.disableDepthTest();
        try (ByteBufferBuilder mem = new ByteBufferBuilder(8192)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            boolean any = false;
            for (PortalParticle p : particles) {
                float age = (t - p.bornT) / p.lifeT;
                if (age < 0.0f || age > 1.0f) continue;
                float px, py, alpha, sz;
                if (p.inward) {
                    float ease = easeInQuad(age);
                    float swirl = (1.0f - ease) * 1.4f;
                    float dx = p.originX - p.x;
                    float dy = p.originY - p.y;
                    float cos = (float) Math.cos(swirl);
                    float sin = (float) Math.sin(swirl);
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
                int a = Math.round(Mth.clamp(alpha, 0.0f, 1.0f) * 255.0f);
                int r = (p.rgb >>> 16) & 0xFF;
                int g = (p.rgb >>> 8) & 0xFF;
                int b = p.rgb & 0xFF;
                float hs = sz * 0.5f;
                bb.addVertex(px - hs, py - hs, 520.0f).setColor(r, g, b, a);
                bb.addVertex(px - hs, py + hs, 520.0f).setColor(r, g, b, a);
                bb.addVertex(px + hs, py + hs, 520.0f).setColor(r, g, b, a);
                bb.addVertex(px + hs, py - hs, 520.0f).setColor(r, g, b, a);
                any = true;
            }
            if (any) {
                var mesh = bb.build();
                if (mesh != null) BufferUploader.drawWithShader(mesh);
            }
        }
        RenderSystem.enableDepthTest();
    }

    private static void spawnWorldPortalParticles(@Nullable Vec3 worldPos) {
        if (worldPos == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return;
        var rng = ThreadLocalRandom.current();
        for (int i = 0; i < 28; i++) {
            double ox = (rng.nextDouble() - 0.5) * 0.9;
            double oy = (rng.nextDouble() - 0.5) * 0.9;
            double oz = (rng.nextDouble() - 0.5) * 0.9;
            double vx = (rng.nextDouble() - 0.5) * 0.6;
            double vy = (rng.nextDouble() - 0.5) * 0.6;
            double vz = (rng.nextDouble() - 0.5) * 0.6;
            mc.level.addParticle(ParticleTypes.PORTAL,
                    worldPos.x + ox, worldPos.y + oy, worldPos.z + oz, vx, vy, vz);
        }
    }

    // ---- Shared 6-face Rigid & Subdivided Deforming Mesh Renderers ----

    private static Matrix4f buildPanelMatrix(float cx, float cy, float cz, float scale,
                                             float yawDeg, float pitchDeg, float rollDeg) {
        return new Matrix4f()
                .translate(cx, cy, cz)
                .scale(scale, -scale, scale)
                .rotateZ((float) Math.toRadians(rollDeg))
                .rotateX((float) Math.toRadians(pitchDeg))
                .rotateY((float) Math.toRadians(yawDeg))
                .translate(-0.5f, -0.5f, -0.5f);
    }

    private static void drawRigidPanel(FreePaint3DViewport vp, Matrix4f mat, float thickness,
                                       double minN, double maxN,
                                       float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(Mth.clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        boolean shaded = vp.isShadingEnabled();
        for (PaintFace face : PaintFace.values()) {
            ResourceLocation tex = vp.faceTextureLocation(face);
            if (tex == null) continue;
            float shade = shaded ? FreePaint3DViewport.faceShade(face) : 1.0f;
            int cr = Math.round(Mth.clamp(shade * rMul, 0.0f, 1.0f) * 255.0f);
            int cg = Math.round(Mth.clamp(shade * gMul, 0.0f, 1.0f) * 255.0f);
            int cb = Math.round(Mth.clamp(shade * bMul, 0.0f, 1.0f) * 255.0f);
            float u1 = face.maxU(thickness);
            float v1 = face.maxV(thickness);
            double[] c = PaintFaceMath.localQuadCorners(Direction.SOUTH, face, minN, maxN);

            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, tex);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            try (ByteBufferBuilder mem = new ByteBufferBuilder(256)) {
                BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                bb.addVertex(mat, (float) c[0], (float) c[1], (float) c[2]).setUv(0f, 0f).setColor(cr, cg, cb, a);
                bb.addVertex(mat, (float) c[3], (float) c[4], (float) c[5]).setUv(0f, v1).setColor(cr, cg, cb, a);
                bb.addVertex(mat, (float) c[6], (float) c[7], (float) c[8]).setUv(u1, v1).setColor(cr, cg, cb, a);
                bb.addVertex(mat, (float) c[9], (float) c[10], (float) c[11]).setUv(u1, 0f).setColor(cr, cg, cb, a);
                var mesh = bb.build();
                if (mesh != null) BufferUploader.drawWithShader(mesh);
            }
        }
    }

    private static void drawDeformedPanel(FreePaint3DViewport vp, VertexDeformer deformer,
                                          int segsU, int segsV, float thickness,
                                          double minN, double maxN,
                                          float rMul, float gMul, float bMul, float alpha) {
        int a = Math.round(Mth.clamp(alpha, 0.0f, 1.0f) * 255.0f);
        if (a <= 0) return;
        boolean shaded = vp.isShadingEnabled();
        Vector3f p00 = new Vector3f(), p01 = new Vector3f(), p11 = new Vector3f(), p10 = new Vector3f();

        for (PaintFace face : PaintFace.values()) {
            ResourceLocation tex = vp.faceTextureLocation(face);
            if (tex == null) continue;
            float shade = shaded ? FreePaint3DViewport.faceShade(face) : 1.0f;
            int cr = Math.round(Mth.clamp(shade * rMul, 0.0f, 1.0f) * 255.0f);
            int cg = Math.round(Mth.clamp(shade * gMul, 0.0f, 1.0f) * 255.0f);
            int cb = Math.round(Mth.clamp(shade * bMul, 0.0f, 1.0f) * 255.0f);
            float maxU = face.maxU(thickness);
            float maxV = face.maxV(thickness);
            double[] c = PaintFaceMath.localQuadCorners(Direction.SOUTH, face, minN, maxN);

            int su = face.isSide() ? Math.max(2, segsU / 2) : segsU;
            int sv = face.isSide() ? Math.max(2, segsV / 2) : segsV;
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, tex);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            try (ByteBufferBuilder mem = new ByteBufferBuilder(Math.max(512, su * sv * 128))) {
                BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                for (int iy = 0; iy < sv; iy++) {
                    float fv0 = (float) iy / sv;
                    float fv1 = (float) (iy + 1) / sv;
                    float tv0 = fv0 * maxV;
                    float tv1 = fv1 * maxV;
                    for (int ix = 0; ix < su; ix++) {
                        float fu0 = (float) ix / su;
                        float fu1 = (float) (ix + 1) / su;
                        float tu0 = fu0 * maxU;
                        float tu1 = fu1 * maxU;

                        evalCornerDeformed(c, fu0, fv0, deformer, p00);
                        evalCornerDeformed(c, fu0, fv1, deformer, p01);
                        evalCornerDeformed(c, fu1, fv1, deformer, p11);
                        evalCornerDeformed(c, fu1, fv0, deformer, p10);

                        bb.addVertex(p00.x, p00.y, p00.z).setUv(tu0, tv0).setColor(cr, cg, cb, a);
                        bb.addVertex(p01.x, p01.y, p01.z).setUv(tu0, tv1).setColor(cr, cg, cb, a);
                        bb.addVertex(p11.x, p11.y, p11.z).setUv(tu1, tv1).setColor(cr, cg, cb, a);
                        bb.addVertex(p10.x, p10.y, p10.z).setUv(tu1, tv0).setColor(cr, cg, cb, a);
                    }
                }
                var mesh = bb.build();
                if (mesh != null) BufferUploader.drawWithShader(mesh);
            }
        }
    }

    private static void evalCornerDeformed(double[] c, float u, float v, VertexDeformer deformer, Vector3f out) {
        // c: 0=TL(u=0,v=0), 3=BL(u=0,v=1), 6=BR(u=1,v=1), 9=TR(u=1,v=0)
        double topX = Mth.lerp(u, c[0], c[9]);
        double topY = Mth.lerp(u, c[1], c[10]);
        double topZ = Mth.lerp(u, c[2], c[11]);
        double botX = Mth.lerp(u, c[3], c[6]);
        double botY = Mth.lerp(u, c[4], c[7]);
        double botZ = Mth.lerp(u, c[5], c[8]);
        deformer.deform((float) Mth.lerp(v, topX, botX),
                (float) Mth.lerp(v, topY, botY),
                (float) Mth.lerp(v, topZ, botZ), out);
    }

    private static void line2D(BufferBuilder bb, float x0, float y0, float z0,
                               float x1, float y1, float z1, int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        bb.addVertex(x0, y0, z0).setColor(r, g, b, a);
        bb.addVertex(x1, y1, z1).setColor(r, g, b, a);
    }

    private static void playUiSfx(SoundEvent sound, float pitch, float volume) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume));
        }
    }

    // ---- Easing Curves ----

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
        float t = Mth.clamp((x - edge0) / Math.max(1e-5f, edge1 - edge0), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }

    private static float quadBezier(float p0, float p1, float p2, float t) {
        float u = 1.0f - t;
        return u * u * p0 + 2.0f * u * t * p1 + t * t * p2;
    }
}
