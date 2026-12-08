package willow.train.hexie.itrains;

import java.util.Optional;

/**
 * Pure-Java deterministic state machine and analytical Mac OS X Aqua "Genie Effect" warp math
 * mirrored 1:1 from original {@code iTrainsGenieEffect}.
 *
 * <p>Uses exact durations ({@code OPEN_DURATION_SEC = 0.38}, {@code CLOSE_DURATION_SEC = 0.32}),
 * two-stage funnel squeeze and vertical slide curves, cosine S-curve horizontal pinch, backdrop
 * scrim fade, and hotbar slot halo pulse. All timing is driven by caller-supplied {@code nowSec}
 * timestamps with zero wall-clock calls inside {@link #sample}.
 */
public final class ITrainsGenieState {
    public static final double OPEN_DURATION_SEC = 0.38;
    public static final double CLOSE_DURATION_SEC = 0.32;

    public static final int FALLBACK_ROWS = 48;
    public static final int FALLBACK_COLS = 24;
    public static final int WINDOW_CORNER_PX = 8;

    public static final int SHADOW_PAD_LEFT = 2;
    public static final int SHADOW_PAD_TOP = 2;
    public static final int SHADOW_PAD_RIGHT = 6;
    public static final int SHADOW_PAD_BOTTOM = 6;

    public static final float DOCK_HALF_WIDTH = 8.0f;
    public static final float DOCK_CENTER_Y_FROM_BOTTOM = 11.0f;
    public static final float OFFHAND_OFFSET_X = 109.0f;
    public static final float HOTBAR_SLOT0_OFFSET_X = -80.0f;
    public static final float HOTBAR_SLOT_PITCH = 20.0f;

    public enum Phase {
        IDLE,
        OPENING,
        CLOSING
    }

    /**
     * Complete per-frame shader uniform and fallback-mesh warp parameters.
     *
     * <p>{@code progress} is the normalized genie tuck factor {@code p} in {@code [0, 1]}
     * ({@code 0.0} = full open window, {@code 1.0} = tucked inside the hotbar slot; opening
     * progresses {@code 1 -> 0}, closing progresses {@code 0 -> 1}).
     */
    public record GenieWarpParams(
            float capX0,
            float capY0,
            float capX1,
            float capY1,
            float u0,
            float vTop,
            float u1,
            float vBot,
            float curTopY,
            float curBotY,
            float yAnchorTop,
            float funnelSpan,
            float dockLeft,
            float dockRight,
            float squeeze,
            float opacity,
            float scrimAlpha,
            float haloAlpha,
            float progress
    ) {
        public boolean hasVisibleSurface() {
            return (curBotY - curTopY) > 0.5f && opacity > 0.004f;
        }

        public boolean hasVisibleScrim() {
            return scrimAlpha > 0.004f;
        }

        public boolean hasVisibleHalo() {
            return haloAlpha > 0.01f;
        }

        public float dockCenterX() {
            return (dockLeft + dockRight) * 0.5f;
        }

        public float dockY() {
            return yAnchorTop + funnelSpan;
        }

        /** Analytical cosine S-curve horizontal pinch factor matching {@code itrains_genie.fsh}. */
        public float funnelFactorAtY(float y) {
            float tau = clamp((y - yAnchorTop) / Math.max(funnelSpan, 1.0f), 0.0f, 1.0f);
            float curve = 0.5f * (1.0f - (float) Math.cos(Math.PI * tau));
            return squeeze * curve;
        }

        /** Left warped X coordinate at screen {@code y} matching {@code itrains_genie.fsh} and 24x48 fallback. */
        public float leftEdgeAtY(float y) {
            return lerp(funnelFactorAtY(y), capX0, dockLeft);
        }

        /** Right warped X coordinate at screen {@code y} matching {@code itrains_genie.fsh} and 24x48 fallback. */
        public float rightEdgeAtY(float y) {
            return lerp(funnelFactorAtY(y), capX1, dockRight);
        }
    }

    private Phase phase = Phase.IDLE;
    private double startedAtSec = 0.0;
    private boolean hasCapturedFrame = false;
    private int capturedScreenW = 0;
    private int capturedScreenH = 0;
    private Runnable onCloseDone = null;

    public Phase phase() {
        return phase;
    }

    public boolean isAnimating() {
        return phase != Phase.IDLE;
    }

    public boolean isOpening() {
        return phase == Phase.OPENING;
    }

    public boolean isClosing() {
        return phase == Phase.CLOSING;
    }

    /** Returns {@code true} when an active animation still requires an initial offscreen snapshot capture. */
    public boolean needsCapture() {
        return phase != Phase.IDLE && !hasCapturedFrame;
    }

    /**
     * Marks the initial offscreen window snapshot captured and re-anchors the animation start time
     * to {@code nowSec} so first-frame mesh/texture uploads never eat into visible animation time.
     */
    public void markCaptured(double nowSec, int screenW, int screenH) {
        if (phase == Phase.IDLE) return;
        this.hasCapturedFrame = true;
        this.capturedScreenW = screenW;
        this.capturedScreenH = screenH;
        this.startedAtSec = nowSec;
    }

    /** Begins the opening animation from the hotbar slot into the window rect. */
    public void startOpen(double nowSec) {
        this.phase = Phase.OPENING;
        this.startedAtSec = nowSec;
        this.hasCapturedFrame = false;
        this.capturedScreenW = 0;
        this.capturedScreenH = 0;
        this.onCloseDone = null;
    }

    /** Begins the closing animation from the current window rect back into the hotbar slot. */
    public void startClose(double nowSec, Runnable onDone) {
        if (this.phase == Phase.CLOSING) return;
        this.phase = Phase.CLOSING;
        this.startedAtSec = nowSec;
        this.hasCapturedFrame = false;
        this.capturedScreenW = 0;
        this.capturedScreenH = 0;
        this.onCloseDone = onDone;
    }

    /** Aborts the active animation on viewport resize (invoking {@code onDone} if closing). */
    public void abortOnResize() {
        finishCurrentPhase(true);
    }

    /** Immediately finishes any active animation (invoking {@code onDone} if closing). */
    public void finishImmediately() {
        finishCurrentPhase(true);
    }

    /** Silently resets to {@link Phase#IDLE} without invoking any pending close callback (e.g. on teardown). */
    public void cancel() {
        finishCurrentPhase(false);
    }

    /**
     * Samples the analytical Genie warp parameters at {@code nowSec}.
     *
     * @return warp parameters while animating, or {@link Optional#empty()} when idle, completed,
     *         or aborted due to screen resize / invalid dimensions.
     */
    public Optional<GenieWarpParams> sample(
            double nowSec,
            int screenW,
            int screenH,
            int winX,
            int winY,
            int winW,
            int winH,
            float dockCenterX,
            float dockY) {
        if (phase == Phase.IDLE) {
            return Optional.empty();
        }
        if (screenW <= 0 || screenH <= 0 || winW <= 0 || winH <= 0) {
            finishCurrentPhase(true);
            return Optional.empty();
        }
        if (capturedScreenW > 0 && (screenW != capturedScreenW || screenH != capturedScreenH)) {
            abortOnResize();
            return Optional.empty();
        }
        capturedScreenW = screenW;
        capturedScreenH = screenH;

        double duration = phase == Phase.OPENING ? OPEN_DURATION_SEC : CLOSE_DURATION_SEC;
        float raw = clamp((float) ((nowSec - startedAtSec) / duration), 0.0f, 1.0f);
        if (raw >= 1.0f) {
            finishCurrentPhase(true);
            return Optional.empty();
        }

        // p = 0: full open window, p = 1: tucked inside hotbar slot
        float p = phase == Phase.OPENING ? (1.0f - raw) : raw;

        float capX0 = Math.max(0.0f, winX - SHADOW_PAD_LEFT);
        float capY0 = Math.max(0.0f, winY - SHADOW_PAD_TOP);
        float capX1 = Math.min((float) screenW, winX + winW + SHADOW_PAD_RIGHT);
        float capY1 = Math.min((float) screenH, winY + winH + SHADOW_PAD_BOTTOM);

        float u0 = capX0 / (float) screenW;
        float u1 = capX1 / (float) screenW;
        // OpenGL FBO V=1 is screen top (y=0); V=0 is screen bottom (y=screenH).
        float vTop = 1.0f - (capY0 / (float) screenH);
        float vBot = 1.0f - (capY1 / (float) screenH);

        float scrimAlpha = 1.0f - smoothstep(0.12f, 0.94f, p);

        float haloRise = smoothstep(0.32f, 0.78f, p);
        float haloFall = 1.0f - smoothstep(0.84f, 1.0f, p);
        float haloAlpha = haloRise * haloFall;

        // Phase 1: funnel pinch (0.00 -> 0.56); Phase 2: slide along funnel into slot (0.18 -> 1.00)
        float squeeze = smoothstep(0.0f, 0.56f, p);
        float slideBot = easeOutCubic(clamp(p / 0.62f, 0.0f, 1.0f));
        float slideTopBase = easeInOutCubic(clamp((p - 0.18f) / 0.82f, 0.0f, 1.0f));
        float slideTop = (float) Math.pow(slideTopBase, 1.12);

        float dockLeft = dockCenterX - DOCK_HALF_WIDTH;
        float dockRight = dockCenterX + DOCK_HALF_WIDTH;

        float yAnchorTop = Math.min(capY0, dockY - 16.0f);
        float funnelSpan = Math.max(16.0f, dockY - yAnchorTop);

        float curTopY = lerp(slideTop, capY0, dockY);
        float curBotY = lerp(slideBot, capY1, dockY);

        float opacity = 1.0f - smoothstep(0.86f, 1.0f, p);

        return Optional.of(new GenieWarpParams(
                capX0, capY0, capX1, capY1,
                u0, vTop, u1, vBot,
                curTopY, curBotY, yAnchorTop, funnelSpan,
                dockLeft, dockRight,
                squeeze, opacity, scrimAlpha, haloAlpha, p));
    }

    /** Computes the horizontal center of a hotbar slot ({@code 0..8}) matching vanilla HUD layout. */
    public static float dockCenterXForHotbarSlot(int screenW, int hotbarSlot) {
        int clampedSlot = Math.max(0, Math.min(8, hotbarSlot));
        return screenW * 0.5f + HOTBAR_SLOT0_OFFSET_X + clampedSlot * HOTBAR_SLOT_PITCH;
    }

    /** Computes the horizontal center of the offhand slot matching vanilla HUD layout. */
    public static float dockCenterXForOffhand(int screenW, boolean mainArmRight) {
        float midX = screenW * 0.5f;
        return mainArmRight ? (midX - OFFHAND_OFFSET_X) : (midX + OFFHAND_OFFSET_X);
    }

    /** Computes the vertical center of the vanilla hotbar / offhand slot. */
    public static float dockCenterY(int screenH) {
        return screenH - DOCK_CENTER_Y_FROM_BOTTOM;
    }

    private void finishCurrentPhase(boolean invokeCloseCallback) {
        boolean wasClosing = this.phase == Phase.CLOSING;
        Runnable callback = this.onCloseDone;
        this.phase = Phase.IDLE;
        this.hasCapturedFrame = false;
        this.capturedScreenW = 0;
        this.capturedScreenH = 0;
        this.onCloseDone = null;
        if (invokeCloseCallback && wasClosing && callback != null) {
            callback.run();
        }
    }

    private static float clamp(float value, float min, float max) {
        return value < min ? min : (value > max ? max : value);
    }

    private static float lerp(float delta, float start, float end) {
        return start + delta * (end - start);
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        float t = clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }

    private static float easeOutCubic(float t) {
        float u = 1.0f - t;
        return 1.0f - u * u * u;
    }

    private static float easeInOutCubic(float t) {
        return t < 0.5f
                ? 4.0f * t * t * t
                : 1.0f - (float) Math.pow(-2.0 * t + 2.0, 3.0) * 0.5f;
    }
}
