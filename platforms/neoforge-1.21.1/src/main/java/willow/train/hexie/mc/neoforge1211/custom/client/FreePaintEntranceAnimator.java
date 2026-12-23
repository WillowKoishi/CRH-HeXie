package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.FreePaintEntranceEngine;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.host.ClientRayPicker;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Ultra-thin NeoForge 1.21.1 client shell over pure {@code :core} {@link FreePaintEntranceEngine}.
 *
 * <p>Preserves all 6 original entrance styles, exact world-vertex projection, 8-star magic circle,
 * 28 world + 106 GUI ender portal particles, all 9 UI SFX cues, and the {@code 0.72f} Genie handoff
 * trigger strictly via API-6 Channel D/E with zero direct GL, vertex buffer, or GPU texture
 * allocation.</p>
 */
public final class FreePaintEntranceAnimator {
    public static final float GENIE_TRIGGER_PROGRESS = FreePaintEntranceEngine.GENIE_TRIGGER_PROGRESS;

    public enum Style {
        SPIN_FLY_IN(FreePaintEntranceEngine.Style.SPIN_FLY_IN),
        TWIST_PRETZEL(FreePaintEntranceEngine.Style.TWIST_PRETZEL),
        TOUHOU_SHIKIGAMI(FreePaintEntranceEngine.Style.TOUHOU_SHIKIGAMI),
        CORNER_STEP_IN(FreePaintEntranceEngine.Style.CORNER_STEP_IN),
        VANISH_AND_CRASH_IN(FreePaintEntranceEngine.Style.VANISH_AND_CRASH_IN),
        ENDERMAN_TELEPORT(FreePaintEntranceEngine.Style.ENDERMAN_TELEPORT);

        private final FreePaintEntranceEngine.Style core;

        Style(FreePaintEntranceEngine.Style core) {
            this.core = core;
        }

        public FreePaintEntranceEngine.Style core() { return core; }
        public String langKey() { return core.langKey(); }
        public String translationKey() { return core.translationKey(); }
        public String displayName() { return I18n.get(core.langKey()); }
        public double durationSec() { return core.durationSec(); }

        public static Style fromCore(FreePaintEntranceEngine.Style style) {
            if (style == null) return SPIN_FLY_IN;
            return switch (style) {
                case SPIN_FLY_IN -> SPIN_FLY_IN;
                case TWIST_PRETZEL -> TWIST_PRETZEL;
                case TOUHOU_SHIKIGAMI -> TOUHOU_SHIKIGAMI;
                case CORNER_STEP_IN -> CORNER_STEP_IN;
                case VANISH_AND_CRASH_IN -> VANISH_AND_CRASH_IN;
                case ENDERMAN_TELEPORT -> ENDERMAN_TELEPORT;
            };
        }
    }

    public record WorldAnchor(FreePaintEntranceEngine.WorldAnchor core) {
        public static final WorldAnchor NONE = new WorldAnchor(FreePaintEntranceEngine.WorldAnchor.NONE);

        public boolean valid() {
            return core != null && core.valid();
        }

        public static WorldAnchor captureFromBlock(@Nullable BlockPos pos) {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.level == null || pos == null) return NONE;
            BlockState state = mc.level.getBlockState(pos);
            Direction facing = state.hasProperty(BlockStateProperties.FACING)
                    ? state.getValue(BlockStateProperties.FACING)
                    : state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                            ? state.getValue(BlockStateProperties.HORIZONTAL_FACING)
                            : Direction.NORTH;
            return new WorldAnchor(FreePaintEntranceEngine.WorldAnchor.ofBlock(
                    NeoForgeLevelBlockSpace.toCell(pos), NeoForgeLevelBlockSpace.toFace(facing)));
        }

        public static WorldAnchor captureFromHit() {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.hitResult == null) return NONE;
            Vec3 loc = SableCompatHooks.renderHit(mc.level, mc.hitResult, ClientRayPicker.partialTick(mc));
            return new WorldAnchor(FreePaintEntranceEngine.WorldAnchor.ofHit(new Vec(loc.x, loc.y, loc.z)));
        }
    }

    private static final float[] SCRATCH_MV = new float[16];
    private static final float[] SCRATCH_PROJ = new float[16];
    private static final Matrix4f LAST_MV = new Matrix4f();
    private static final Matrix4f LAST_PROJ = new Matrix4f();
    private static Vec3 lastCameraPos = Vec3.ZERO;
    private static boolean hasPendingCamera;

    private final FreePaintEntranceEngine engine = new FreePaintEntranceEngine();

    public static void recordWorldCamera(Matrix4f modelView, Matrix4f projection, Vec3 camPos) {
        if (modelView == null || projection == null || camPos == null) return;
        LAST_MV.set(modelView);
        LAST_PROJ.set(projection);
        lastCameraPos = camPos;
        hasPendingCamera = true;
    }

    private BlockPos movingAnchor;
    private FreePaintEntranceEngine.CameraAngles localAngles;

    private void captureStart(WorldAnchor anchor) {
        var cell = anchor != null && anchor.valid() ? anchor.core().blockPos() : null;
        var pos = cell == null ? null : NeoForgeLevelBlockSpace.toBlockPos(cell);
        movingAnchor = pos != null && SableCompatHooks.contains(Minecraft.getInstance().level, pos) ? pos : null;
        localAngles = null;
        flushCapturedWorldCamera();
    }

    private void flushCapturedWorldCamera() {
        if (!hasPendingCamera) return;
        hasPendingCamera = false;
        Vec3 eye = lastCameraPos;
        if (movingAnchor == null) {
            LAST_MV.get(SCRATCH_MV);
        } else {
            Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
            Quaternionf rotation = new Quaternionf();
            eye = BlockEditorCamera.capture(camera, movingAnchor, eye, LAST_MV, SCRATCH_MV, rotation);
            Vector3f angles = rotation.getEulerAnglesYXZ(new Vector3f());
            localAngles = FreePaintEntranceEngine.CameraAngles.of(-(float) Math.toDegrees(angles.x),
                    180f - (float) Math.toDegrees(angles.y));
        }
        LAST_PROJ.get(SCRATCH_PROJ);
        FreePaintEntranceEngine.recordWorldCamera(SCRATCH_MV, SCRATCH_PROJ, eye.x, eye.y, eye.z, cameraAngles());
    }

    private FreePaintEntranceEngine.CameraAngles cameraAngles() {
        return localAngles != null ? localAngles : readMainCameraAngles();
    }

    public static void recordWorldCamera(float[] modelViewColMajor16, float[] projectionColMajor16, Vec3 camPos) {
        if (modelViewColMajor16 == null || projectionColMajor16 == null || camPos == null) return;
        FreePaintEntranceEngine.recordWorldCamera(
                modelViewColMajor16, projectionColMajor16, camPos.x, camPos.y, camPos.z, readMainCameraAngles());
    }

    public FreePaintEntranceEngine engine() {
        return engine;
    }

    public void startRandom(WorldAnchor anchor) {
        captureStart(anchor);
        engine.startRandom(anchor != null && anchor.core() != null
                ? anchor.core() : FreePaintEntranceEngine.WorldAnchor.NONE);
        dispatchWorldParticles(engine.drainWorldParticles());
    }

    public void start(Style style, WorldAnchor anchor) {
        captureStart(anchor);
        engine.start(
                style != null ? style.core() : FreePaintEntranceEngine.Style.SPIN_FLY_IN,
                anchor != null && anchor.core() != null ? anchor.core() : FreePaintEntranceEngine.WorldAnchor.NONE);
        dispatchWorldParticles(engine.drainWorldParticles());
    }

    public boolean isActive() { return engine.isActive(); }
    public Style currentStyle() { return Style.fromCore(engine.currentStyle()); }
    public float updateFrame() {
        if (movingAnchor != null && engine.isActive()) flushCapturedWorldCamera();
        return engine.updateFrame();
    }
    public void finishImmediately() { engine.finishImmediately(); }
    public boolean shouldTriggerGenie(float frameT) { return engine.shouldTriggerGenie(frameT); }

    public void renderOverlay(GuiGraphics gui, int screenW, int screenH,
                              FreePaint3DViewportV3 viewport, float thickness, float depthOffset, float frameT) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0) return;
        dispatchFrame(gui, screenW, screenH, engine.evaluatePanelFrame(
                screenW, screenH, viewport.controller(), thickness, depthOffset, frameT, cameraAngles()));
    }

    public void renderLandedOverlay(GuiGraphics gui, int screenW, int screenH,
                                    FreePaint3DViewportV3 viewport, float thickness, float depthOffset) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0) return;
        dispatchFrame(gui, screenW, screenH, engine.evaluatePanelLandedFrame(
                screenW, screenH, viewport.controller(), thickness, depthOffset));
    }

    public void renderRoofOverlay(GuiGraphics gui, int screenW, int screenH,
                                  FreePaintRoof3DViewportV3 viewport, RoofConfig cfg,
                                  boolean previewAcCutout, float frameT) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0) return;
        dispatchFrame(gui, screenW, screenH, engine.evaluateRoofFrame(
                screenW, screenH, viewport.controller(), cfg, previewAcCutout, frameT, cameraAngles()));
    }

    public void renderRoofLandedOverlay(GuiGraphics gui, int screenW, int screenH,
                                        FreePaintRoof3DViewportV3 viewport, RoofConfig cfg, boolean previewAcCutout) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0) return;
        dispatchFrame(gui, screenW, screenH, engine.evaluateRoofLandedFrame(
                screenW, screenH, viewport.controller(), cfg, previewAcCutout));
    }

    public void renderOmniOverlay(GuiGraphics gui, int screenW, int screenH,
                                  FreePaintOmni3DViewportV3 viewport, OmniConfig cfg, float frameT) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0) return;
        dispatchFrame(gui, screenW, screenH, engine.evaluateOmniFrame(
                screenW, screenH, viewport.controller(), cfg, frameT, cameraAngles()));
    }

    public void renderOmniLandedOverlay(GuiGraphics gui, int screenW, int screenH,
                                        FreePaintOmni3DViewportV3 viewport, OmniConfig cfg) {
        if (viewport == null || !viewport.hasValidTarget() || screenW <= 0 || screenH <= 0) return;
        dispatchFrame(gui, screenW, screenH, engine.evaluateOmniLandedFrame(
                screenW, screenH, viewport.controller(), cfg));
    }

    private static void dispatchFrame(GuiGraphics gui, int screenW, int screenH,
                                      FreePaintEntranceEngine.FrameOutput frame) {
        if (frame == null) return;
        dispatchWorldParticles(frame.worldParticles());
        dispatchSounds(frame.sounds());
        Viewport3DRequest vp = frame.viewportRequest();
        if (vp != null) {
            gui.flush();
            HexieCore.renderer().renderGuiViewport(vp, 0, 0, screenW, screenH);
        }
    }

    private static void dispatchSounds(List<FreePaintEntranceEngine.SoundCue> cues) {
        if (cues == null || cues.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getSoundManager() == null) return;
        for (FreePaintEntranceEngine.SoundCue cue : cues) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(
                    resolveSound(cue.kind()), cue.pitch(), cue.volume()));
        }
    }

    private static SoundEvent resolveSound(FreePaintEntranceEngine.SfxKind kind) {
        return switch (kind) {
            case PLAYER_ATTACK_SWEEP -> SoundEvents.PLAYER_ATTACK_SWEEP;
            case WOOL_PLACE -> SoundEvents.WOOL_PLACE;
            case SLIME_JUMP_SMALL -> SoundEvents.SLIME_JUMP_SMALL;
            case AMETHYST_BLOCK_CHIME -> SoundEvents.AMETHYST_BLOCK_CHIME;
            case EXPERIENCE_ORB_PICKUP -> SoundEvents.EXPERIENCE_ORB_PICKUP;
            case WOODEN_BUTTON_CLICK_ON -> SoundEvents.WOODEN_BUTTON_CLICK_ON;
            case CHICKEN_EGG -> SoundEvents.CHICKEN_EGG;
            case PLAYER_SMALL_FALL -> SoundEvents.PLAYER_SMALL_FALL;
            case ENDERMAN_TELEPORT -> SoundEvents.ENDERMAN_TELEPORT;
        };
    }

    private static void dispatchWorldParticles(List<FreePaintEntranceEngine.WorldParticleCue> cues) {
        if (cues == null || cues.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return;
        for (FreePaintEntranceEngine.WorldParticleCue cue : cues) {
            if (FreePaintEntranceEngine.PARTICLE_PORTAL.equals(cue.particleKind())) {
                mc.level.addParticle(ParticleTypes.PORTAL,
                        cue.x(), cue.y(), cue.z(), cue.vx(), cue.vy(), cue.vz());
            }
        }
    }

    private static FreePaintEntranceEngine.CameraAngles readMainCameraAngles() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gameRenderer == null) return FreePaintEntranceEngine.CameraAngles.NONE;
        Camera cam = mc.gameRenderer.getMainCamera();
        return cam != null
                ? FreePaintEntranceEngine.CameraAngles.of(cam.getXRot(), cam.getYRot())
                : FreePaintEntranceEngine.CameraAngles.NONE;
    }
}
