package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 6-style randomized morph animation played inside the Macintosh 128K bottom-left status card
 * ({@link MacClassicUi#STATUS_BOX_X}, {@link MacClassicUi#STATUS_BOX_Y}, 65x71) when a Create
 * schematic is converted into a Harmony Floppy on the Carriage Assembly Bench.
 *
 * <p>Adapts the 6 quirky entrance personalities, easing curves, accents, and vanilla UI sound cues
 * of the Free Paint (随心方块) {@code FreePaintEntranceEngine} into a scissor-clipped 2D/item-pose
 * transformation from {@code create:schematic} to {@code hexie:harmony_floppy}.</p>
 */
public final class CreateToFloppyMorphAnimator {
    private static final float BASE_ITEM_SCALE = 2.0f;
    private static final int[] ENDER_PALETTE = {0xCC44FF, 0x9B28E8, 0xE678FF, 0x6E1CB8, 0xF3B0FF};

    public enum Style {
        SPIN_FLY_IN(1.32),
        TWIST_PRETZEL(1.42),
        TOUHOU_SHIKIGAMI(1.48),
        CORNER_STEP_IN(1.46),
        VANISH_AND_CRASH_IN(1.54),
        ENDERMAN_TELEPORT(1.44);

        private final double durationSec;

        Style(double durationSec) {
            this.durationSec = durationSec;
        }

        public double durationSec() {
            return durationSec;
        }
    }

    private static final class PortalParticle {
        float x, y, vx, vy;
        float originX, originY;
        float size;
        float bornT, lifeT;
        int rgb;
        boolean inward;
    }

    private static volatile Style lastPickedStyle = null;

    private Style style = Style.SPIN_FLY_IN;
    private boolean active = false;
    private long startTimeNanos = 0L;

    private ItemStack schematicIcon = ItemStack.EMPTY;
    private ItemStack floppyIcon = ItemStack.EMPTY;

    // Per-run randomized parameters (mirroring FreePaintEntranceEngine)
    private float spinDir = 1.0f; // +1 or -1
    private int leadCorner = 0;   // 0..3 for CORNER_STEP_IN
    private int crashEdge = 0;    // 0=TOP, 1=LEFT, 2=RIGHT, 3=BOTTOM for VANISH_AND_CRASH_IN

    private boolean startSfxPlayed = false;
    private boolean midSfxPlayed = false;
    private boolean landSfxPlayed = false;
    private final boolean[] cornerTapPlayed = new boolean[4];

    private final List<PortalParticle> particles = new ArrayList<>();
    private boolean particlesSeeded = false;

    public void startRandom(ItemStack schematicIcon, ItemStack floppyIcon) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        Style[] all = Style.values();
        Style chosen = all[rng.nextInt(all.length)];
        if (all.length > 1 && chosen == lastPickedStyle) {
            chosen = all[(chosen.ordinal() + 1 + rng.nextInt(all.length - 1)) % all.length];
        }
        lastPickedStyle = chosen;
        start(chosen, schematicIcon, floppyIcon);
    }

    public void start(Style style, ItemStack schematicIcon, ItemStack floppyIcon) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        this.style = style != null ? style : Style.SPIN_FLY_IN;
        this.schematicIcon = (schematicIcon != null && !schematicIcon.isEmpty())
                ? schematicIcon.copy()
                : new ItemStack(Items.PAPER);
        this.floppyIcon = (floppyIcon != null && !floppyIcon.isEmpty())
                ? floppyIcon.copy()
                : new ItemStack(NeoForgeBuilderRegistries.HARMONY_FLOPPY.get());

        this.active = true;
        this.startTimeNanos = System.nanoTime();
        this.spinDir = rng.nextBoolean() ? 1.0f : -1.0f;
        this.leadCorner = rng.nextInt(4);
        this.crashEdge = rng.nextInt(4);

        this.startSfxPlayed = false;
        this.midSfxPlayed = false;
        this.landSfxPlayed = false;
        for (int i = 0; i < 4; i++) {
            cornerTapPlayed[i] = false;
        }
        this.particles.clear();
        this.particlesSeeded = false;
    }

    public boolean isActive() {
        if (!active) return false;
        double elapsedSec = (System.nanoTime() - startTimeNanos) * 1.0e-9;
        if (elapsedSec >= style.durationSec) {
            active = false;
            return false;
        }
        return true;
    }

    public void stop() {
        this.active = false;
        this.particles.clear();
        this.particlesSeeded = false;
    }

    public Style currentStyle() {
        return style;
    }

    public void renderInStatusBox(GuiGraphics gui, Font font, int guiLeft, int guiTop) {
        if (!isActive()) return;
        double elapsedSec = (System.nanoTime() - startTimeNanos) * 1.0e-9;
        float t = clamp((float) (elapsedSec / style.durationSec), 0.0f, 1.0f);

        int boxX = guiLeft + MacClassicUi.STATUS_BOX_X;
        int boxY = guiTop + MacClassicUi.STATUS_BOX_Y;
        int minX = boxX + 1;
        int minY = boxY + 1;
        int maxX = boxX + MacClassicUi.STATUS_BOX_W - 1;
        int maxY = boxY + MacClassicUi.STATUS_BOX_H - 1;

        // Art stage centered above the y = boxY + 47 caption line inside 78x60 STATUS_BOX
        float cx = boxX + MacClassicUi.STATUS_BOX_W * 0.5f;
        float cy = boxY + 23.0f;

        gui.flush();
        gui.enableScissor(minX, minY, maxX, maxY);
        try {
            switch (style) {
                case SPIN_FLY_IN -> renderSpinFlyIn(gui, cx, cy, t);
                case TWIST_PRETZEL -> renderTwistPretzel(gui, cx, cy, t);
                case TOUHOU_SHIKIGAMI -> renderTouhouShikigami(gui, cx, cy, t);
                case CORNER_STEP_IN -> renderCornerStepIn(gui, cx, cy, t);
                case VANISH_AND_CRASH_IN -> renderVanishAndCrashIn(gui, boxX, boxY, cx, cy, t);
                case ENDERMAN_TELEPORT -> renderEndermanTeleport(gui, cx, cy, t);
            }
            gui.flush();
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            gui.disableScissor();
        }
    }

    // =========================================================================
    // 1. SPIN_FLY_IN — Quad-Bezier swoop arc + accelerating 360°+ spin morph
    // =========================================================================

    private void renderSpinFlyIn(GuiGraphics gui, float cx, float cy, float t) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSound(SoundEvents.PLAYER_ATTACK_SWEEP, 1.45f, 0.24f);
        }
        float apexX = cx + spinDir * 14.0f;
        float apexY = cy - 11.0f;

        if (t < 0.48f) {
            float u = t / 0.48f;
            float moveT = easeInOutCubic(u);
            float ctrlX = cx + spinDir * 22.0f;
            float ctrlY = cy - 4.0f;
            float px = quadBezier(cx, ctrlX, apexX, moveT);
            float py = quadBezier(cy, ctrlY, apexY, moveT);
            float swoop = (float) Math.sin(Math.PI * u);
            float scale = BASE_ITEM_SCALE * (1.0f + 0.16f * swoop) * lerp(u * u, 1.0f, 0.42f);
            float roll = spinDir * (u * u) * 380.0f;
            float yaw = spinDir * easeInQuad(u) * 180.0f;
            float pitch = swoop * 18.0f;

            drawSpinTrailDots(gui, cx, cy, px, py, u, 0x997AE8FF);
            drawItemTransformed(gui, schematicIcon, px, py, 10.0f, scale, scale, yaw, pitch, roll, 1f, 1f, 1f, 1f);
        } else {
            if (!midSfxPlayed) {
                midSfxPlayed = true;
                playUiSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.55f, 0.22f);
            }
            float u = (t - 0.48f) / 0.52f;
            float moveT = easeOutCubic(u);
            float ctrlX = cx - spinDir * 20.0f;
            float ctrlY = cy - 16.0f;
            float px = quadBezier(apexX, ctrlX, cx, moveT);
            float py = quadBezier(apexY, ctrlY, cy, moveT);
            float swoop = (float) Math.sin(Math.PI * u);
            float scale = BASE_ITEM_SCALE * lerp(easeOutBack(u, 1.35f), 0.48f, 1.0f) * (1.0f + 0.14f * swoop);
            float spinT = easeOutQuart(u);
            float roll = spinDir * (1.0f - spinT) * 360.0f;
            float yaw = spinDir * (1.0f - spinT) * 360.0f;
            float pitch = swoop * 16.0f;

            drawItemTransformed(gui, floppyIcon, px, py, 10.0f, scale, scale, yaw, pitch, roll, 1f, 1f, 1f, 1f);
        }

        // Peak swap burst star
        if (t >= 0.40f && t <= 0.64f) {
            float flashU = (t - 0.40f) / 0.24f;
            float alpha = (float) Math.sin(Math.PI * flashU);
            int a = Math.round(clamp(alpha, 0.0f, 1.0f) * 230.0f);
            if (a > 4) {
                float arm = 5.0f + 11.0f * (float) Math.sin(Math.PI * flashU);
                int gold = (a << 24) | 0xFFE88A;
                int white = (a << 24) | 0xFFFFFF;
                drawOverlaySparkStar(gui, apexX, apexY, arm, gold, white);
            }
        }
    }

    // =========================================================================
    // 2. TWIST_PRETZEL — Helical 540° wring + waist pinch -> elastic pop snap
    // =========================================================================

    private void renderTwistPretzel(GuiGraphics gui, float cx, float cy, float t) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSound(SoundEvents.WOOL_PLACE, 1.25f, 0.28f);
        }
        if (t < 0.54f) {
            float u = t / 0.54f;
            float twistWave = (float) Math.pow(Math.sin(Math.PI * Math.min(1.0f, u * 0.92f)), 1.35);
            float twistDeg = spinDir * 540.0f * twistWave;
            float twistNorm = clamp(Math.abs(twistDeg) / 540.0f, 0.0f, 1.0f);
            float liftY = -(float) Math.sin(Math.PI * u) * 5.0f;

            // Non-uniform waist pinch & vertical elongation
            float sx = BASE_ITEM_SCALE * Math.max(0.18f, 1.0f - 0.62f * twistNorm);
            float sy = BASE_ITEM_SCALE * (1.0f + 0.34f * twistNorm);
            float roll = spinDir * (float) Math.sin(u * Math.PI * 4.0) * 22.0f * twistNorm;
            float yaw = twistDeg;
            float pitch = (float) Math.sin(u * Math.PI * 2.0) * 16.0f;

            // Orbiting wring-tension ribbons behind/around the item
            drawPretzelRibbons(gui, cx, cy + liftY, twistNorm, u, 0xCC7AE8FF, 0xCCFFE88A);
            drawItemTransformed(gui, schematicIcon, cx, cy + liftY, 10.0f, sx, sy, yaw, pitch, roll, 1f, 1f, 1f, 1f);
        } else {
            if (!landSfxPlayed) {
                landSfxPlayed = true;
                playUiSound(SoundEvents.SLIME_JUMP_SMALL, 1.35f, 0.28f);
            }
            float u = (t - 0.54f) / 0.46f;
            // Damped elastic snap-open rebound
            float env = (float) Math.exp(-u * 4.6) * (float) Math.cos(u * Math.PI * 3.0);
            float sx = BASE_ITEM_SCALE * Math.max(0.25f, 1.0f + 0.36f * env);
            float sy = BASE_ITEM_SCALE * Math.max(0.25f, 1.0f - 0.28f * env);
            float reboundTwist = -spinDir * 54.0f * (float) Math.sin(Math.PI * u) * (1.0f - u);
            float roll = -spinDir * 16.0f * env;
            float liftY = -(float) Math.sin(Math.PI * u) * 3.0f * (1.0f - u);

            drawItemTransformed(gui, floppyIcon, cx, cy + liftY, 10.0f, sx, sy, reboundTwist, 0.0f, roll, 1f, 1f, 1f, 1f);

            // Elastic pop ring burst
            if (u < 0.42f) {
                float ringU = u / 0.42f;
                float r = 6.0f + 16.0f * easeOutCubic(ringU);
                int a = Math.round((1.0f - ringU) * 190.0f);
                if (a > 4) {
                    drawPixelCircle(gui, cx, cy, r, (a << 24) | 0x8CF5A6, 36);
                }
            }
        }
    }

    // =========================================================================
    // 3. TOUHOU_SHIKIGAMI — Gold/cyan spiral afterimages + 8-point magic circle
    // =========================================================================

    private void renderTouhouShikigami(GuiGraphics gui, float cx, float cy, float t) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSound(SoundEvents.AMETHYST_BLOCK_CHIME, 1.45f, 0.42f);
        }
        if (!landSfxPlayed && t >= 0.54f) {
            landSfxPlayed = true;
            playUiSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.65f, 0.28f);
        }

        // Dual-ring + dual-square 8-point Touhou magic circle (exact FreePaintEntranceEngine palette)
        if (t > 0.16f && t < 0.98f) {
            float ringT = (t - 0.16f) / 0.82f;
            float radius = 7.0f + 15.5f * easeOutCubic(Math.min(1.0f, ringT * 1.35f));
            float fadeIn = smoothstep(0.0f, 0.16f, ringT);
            float fadeOut = 1.0f - smoothstep(0.62f, 1.0f, ringT);
            drawMagicCircle2D(gui, cx, cy, radius, spinDir * ringT * 175.0f, fadeIn * fadeOut);
        }

        boolean showFloppy = t >= 0.52f;
        ItemStack activeStack = showFloppy ? floppyIcon : schematicIcon;

        // 5 translucent golden-cyan spiral afterimages behind the main item
        int trailCount = 5;
        for (int k = trailCount; k >= 1; k--) {
            float sampleT = t - k * 0.032f;
            if (sampleT <= 0.0f || sampleT >= 0.96f) continue;
            float alpha = (1.0f - k / (float) (trailCount + 1)) * 0.44f * (1.0f - smoothstep(0.82f, 1.0f, t));
            if (alpha <= 0.03f) continue;
            float[] pose = evalShikigamiPose(cx, cy, sampleT);
            ItemStack trailStack = sampleT >= 0.52f ? floppyIcon : schematicIcon;
            float rMul = (k & 1) == 0 ? 1.0f : 0.62f;
            float gMul = 0.92f;
            float bMul = (k & 1) == 0 ? 0.68f : 1.0f;
            drawItemTransformed(gui, trailStack, pose[0], pose[1], -15.0f - k,
                    pose[2], pose[2], pose[3], pose[4], pose[5], rMul, gMul, bMul, alpha);
        }

        float[] mainPose = evalShikigamiPose(cx, cy, t);
        drawItemTransformed(gui, activeStack, mainPose[0], mainPose[1], 10.0f,
                mainPose[2], mainPose[2], mainPose[3], mainPose[4], mainPose[5], 1f, 1f, 1f, 1f);
    }

    private float[] evalShikigamiPose(float cx, float cy, float t) {
        float env = (float) Math.sin(Math.PI * t);
        float spiralRadius = 15.0f * env * (1.0f - 0.35f * t);
        float spiralAngle = spinDir * (float) (t * Math.PI * 4.2);
        float px = cx + (float) Math.cos(spiralAngle) * spiralRadius;
        float py = cy + (float) Math.sin(spiralAngle) * spiralRadius * 0.72f;

        float scaleDip = 1.0f - 0.28f * (float) Math.exp(-Math.pow((t - 0.52f) / 0.14f, 2.0));
        float scale = BASE_ITEM_SCALE * scaleDip;
        float rollT = easeOutQuart(t);
        float roll = spinDir * (1.0f - rollT) * 1080.0f;
        float yaw = (float) Math.cos(spiralAngle) * env * 42.0f;
        float pitch = (float) Math.sin(spiralAngle) * env * 32.0f;
        return new float[]{px, py, scale, yaw, pitch, roll};
    }

    // =========================================================================
    // 4. CORNER_STEP_IN — 4-corner staggered hop march around the status box
    // =========================================================================

    private void renderCornerStepIn(GuiGraphics gui, float cx, float cy, float t) {
        float[][] corners = {
                {cx - 17.0f, cy - 8.0f},
                {cx + 17.0f, cy - 8.0f},
                {cx + 17.0f, cy + 8.0f},
                {cx - 17.0f, cy + 8.0f}
        };
        int dir = spinDir >= 0.0f ? 1 : 3; // +1 CW, +3 (mod 4) CCW
        float[][] waypoints = new float[6][2];
        waypoints[0] = new float[]{cx, cy};
        for (int step = 0; step < 4; step++) {
            int idx = (leadCorner + step * dir) & 3;
            waypoints[step + 1] = corners[idx];
        }
        waypoints[5] = new float[]{cx, cy};

        // 5 hop legs across [0..1]
        float[] legEnds = {0.18f, 0.36f, 0.54f, 0.72f, 1.00f};
        float[] legStarts = {0.00f, 0.18f, 0.36f, 0.54f, 0.72f};

        int leg = 4;
        for (int i = 0; i < 5; i++) {
            if (t < legEnds[i]) {
                leg = i;
                break;
            }
        }
        float u = clamp((t - legStarts[leg]) / (legEnds[leg] - legStarts[leg]), 0.0f, 1.0f);

        // Trigger ascending wood-tap beats as each of the 4 corners is hit
        for (int step = 0; step < 4; step++) {
            float hitT = legStarts[step] + (legEnds[step] - legStarts[step]) * 0.85f;
            if (!cornerTapPlayed[step] && t >= hitT) {
                cornerTapPlayed[step] = true;
                playUiSound(SoundEvents.WOODEN_BUTTON_CLICK_ON, 0.95f + step * 0.16f, 0.22f);
            }
        }
        if (!landSfxPlayed && t >= 0.93f) {
            landSfxPlayed = true;
            playUiSound(SoundEvents.WOODEN_BUTTON_CLICK_ON, 1.62f, 0.18f);
        }

        // Draw subtle fading corner tap markers for already-stepped corners
        for (int step = 0; step < 4; step++) {
            float hitT = legStarts[step] + (legEnds[step] - legStarts[step]) * 0.85f;
            float age = t - hitT;
            if (age >= 0.0f && age < 0.30f) {
                float p = age / 0.30f;
                int a = Math.round((1.0f - p) * 180.0f);
                if (a > 4) {
                    int col = (a << 24) | (step >= 2 ? 0x43C064 : 0x58A6FF);
                    drawPixelCircle(gui, waypoints[step + 1][0], waypoints[step + 1][1] + 5.0f,
                            3.0f + p * 6.5f, col, 16);
                }
            }
        }

        float ease = easeOutBack(u, 1.25f);
        float px = lerp(ease, waypoints[leg][0], waypoints[leg + 1][0]);
        float py = lerp(ease, waypoints[leg][1], waypoints[leg + 1][1]);
        float hopAmp = (leg == 4) ? 13.0f : 10.5f;
        float hopY = -(float) Math.sin(Math.PI * u) * hopAmp;

        // Cute squash at takeoff/landing, stretch mid-air
        float air = (float) Math.sin(Math.PI * u);
        float legBaseScale = (leg == 4) ? lerp(easeOutCubic(u), 0.78f, 1.0f) : lerp(smoothstep(0.0f, 1.0f, t), 0.92f, 0.78f);
        float sx = BASE_ITEM_SCALE * legBaseScale * (1.0f + 0.16f * (1.0f - air) - 0.10f * air);
        float sy = BASE_ITEM_SCALE * legBaseScale * (1.0f - 0.14f * (1.0f - air) + 0.14f * air);
        float roll = (waypoints[leg + 1][0] >= waypoints[leg][0] ? 1.0f : -1.0f) * air * 18.0f;

        // Morph from schematic to floppy during leg 2 mid-hop flip!
        boolean isFloppy = (leg > 2) || (leg == 2 && u >= 0.50f);
        float yaw = (leg == 2) ? (u * 360.0f * spinDir) : 0.0f;
        drawItemTransformed(gui, isFloppy ? floppyIcon : schematicIcon,
                px, py + hopY, 10.0f, sx, sy, yaw, 0.0f, roll, 1f, 1f, 1f, 1f);
    }

    // =========================================================================
    // 5. VANISH_AND_CRASH_IN — Squash-vanish, pause, edge tumble & multi-bounce
    // =========================================================================

    private void renderVanishAndCrashIn(GuiGraphics gui, int boxX, int boxY, float cx, float cy, float t) {
        if (t < 0.18f) {
            if (!startSfxPlayed) {
                startSfxPlayed = true;
                playUiSound(SoundEvents.CHICKEN_EGG, 1.55f, 0.28f);
            }
            float u = t / 0.18f;
            float squashX = 1.0f + 0.38f * (float) Math.sin(Math.PI * u);
            float squashY = Math.max(0.05f, 1.0f - u * u);
            float py = cy + (1.0f - squashY) * 10.0f;
            drawItemTransformed(gui, schematicIcon, cx, py, 10.0f,
                    BASE_ITEM_SCALE * squashX, BASE_ITEM_SCALE * squashY,
                    0.0f, 0.0f, 0.0f, 1f, 1f, 1f, Math.max(0.25f, 1.0f - u * 0.65f));
            return;
        }
        // Brief comedic empty beat pause
        if (t < 0.34f) {
            if (t < 0.25f) {
                float p = (t - 0.18f) / 0.07f;
                int a = Math.round((1.0f - p) * 170.0f);
                if (a > 4) {
                    int puff = (a << 24) | 0xB8B8B0;
                    drawOverlayRect(gui, cx - 8 - p * 6, cy + 8, 2, 2, puff);
                    drawOverlayRect(gui, cx + 6 + p * 6, cy + 8, 2, 2, puff);
                }
            }
            return;
        }

        float u = (t - 0.34f) / 0.66f;
        float offX;
        float offY;
        switch (crashEdge) {
            case 0 -> { offX = cx + spinDir * 14.0f; offY = boxY - 22.0f; }                                  // TOP
            case 1 -> { offX = boxX - 24.0f; offY = cy - 18.0f; }                                           // LEFT
            case 2 -> { offX = boxX + MacClassicUi.STATUS_BOX_W + 24.0f; offY = cy - 18.0f; }               // RIGHT
            default -> { offX = cx + spinDir * 16.0f; offY = boxY + MacClassicUi.STATUS_BOX_H + 18.0f; }    // BOTTOM
        }

        float px, py, yaw, pitch, roll;
        float sxMul = 1.0f;
        float syMul = 1.0f;

        if (u < 0.48f) {
            float f = u / 0.48f;
            px = lerp(easeOutQuad(f), offX, cx);
            py = (crashEdge == 3)
                    ? quadBezier(offY, cy - 26.0f, cy, f)
                    : lerp(f * f, offY, cy);
            yaw = spinDir * (1.0f - f) * 420.0f;
            pitch = (1.0f - f) * 260.0f;
            roll = spinDir * (1.0f - f) * 510.0f;
        } else {
            if (!landSfxPlayed) {
                landSfxPlayed = true;
                playUiSound(SoundEvents.PLAYER_SMALL_FALL, 1.08f, 0.38f);
            }
            float b = (u - 0.48f) / 0.52f;
            float bounce = (float) Math.abs(Math.sin(b * Math.PI * 2.0)) * (1.0f - b) * (1.0f - b);
            float impactSquash = (float) Math.exp(-b * 7.5) * (float) Math.cos(b * Math.PI * 4.0);
            px = cx + (float) Math.sin(b * Math.PI * 5.0) * (1.0f - b) * 3.0f;
            py = cy - bounce * 15.0f;
            sxMul = 1.0f + 0.24f * Math.max(0.0f, impactSquash);
            syMul = 1.0f - 0.20f * Math.max(0.0f, impactSquash);
            float recover = smoothstep(0.0f, 1.0f, b);
            yaw = lerp(recover, spinDir * 35.0f, 0.0f);
            pitch = lerp(recover, -26.0f, 0.0f);
            roll = lerp(recover, spinDir * 24.0f, 0.0f);

            // Subtle touchdown dust pixels
            if (b < 0.28f) {
                float d = b / 0.28f;
                int a = Math.round((1.0f - d) * 185.0f);
                if (a > 4) {
                    int dust = (a << 24) | 0x9C988E;
                    drawOverlayRect(gui, cx - 10 - d * 9, cy + 14 - d * 3, 2, 2, dust);
                    drawOverlayRect(gui, cx + 8 + d * 9, cy + 14 - d * 3, 2, 2, dust);
                    drawOverlayRect(gui, cx - 3 - d * 5, cy + 16, 2, 1, dust);
                    drawOverlayRect(gui, cx + 2 + d * 5, cy + 16, 2, 1, dust);
                }
            }
        }

        drawItemTransformed(gui, floppyIcon, px, py, 10.0f,
                BASE_ITEM_SCALE * sxMul, BASE_ITEM_SCALE * syMul,
                yaw, pitch, roll, 1f, 1f, 1f, 1f);
    }

    // =========================================================================
    // 6. ENDERMAN_TELEPORT — Jitter purple vanish -> 3-burst particles -> warp
    // =========================================================================

    private void renderEndermanTeleport(GuiGraphics gui, float cx, float cy, float t) {
        if (!startSfxPlayed) {
            startSfxPlayed = true;
            playUiSound(SoundEvents.ENDERMAN_TELEPORT, 1.08f, 0.42f);
        }
        if (!midSfxPlayed && t >= 0.50f) {
            midSfxPlayed = true;
            playUiSound(SoundEvents.ENDERMAN_TELEPORT, 0.90f, 0.45f);
        }
        if (!particlesSeeded) {
            particlesSeeded = true;
            seedEndermanParticles(cx, cy);
        }

        if (t < 0.28f) {
            float u = t / 0.28f;
            float jitterX = ((float) Math.sin(t * 210.0) * 4.2f) * u;
            float sx = BASE_ITEM_SCALE * Math.max(0.06f, 1.0f - u * 0.92f);
            float sy = BASE_ITEM_SCALE * (1.0f + u * 0.72f);
            drawItemTransformed(gui, schematicIcon, cx + jitterX, cy, 10.0f, sx, sy,
                    0.0f, 0.0f, 0.0f,
                    lerp(u, 1.0f, 0.85f), lerp(u, 1.0f, 0.35f), 1.0f, Math.max(0.25f, 1.0f - u * 0.70f));
        } else if (t >= 0.50f) {
            float u = (t - 0.50f) / 0.50f;
            float ease = easeOutBack(u, 1.18f);
            float jitterX = (1.0f - u) * (1.0f - u) * (float) Math.sin(t * 190.0) * 5.2f;
            float sx = BASE_ITEM_SCALE * Math.max(0.06f, lerp(ease, 0.08f, 1.0f));
            float sy = BASE_ITEM_SCALE * lerp(easeOutCubic(u), 1.65f, 1.0f);
            float flash = 1.0f - smoothstep(0.0f, 0.55f, u);
            drawItemTransformed(gui, floppyIcon, cx + jitterX, cy, 10.0f, sx, sy,
                    0.0f, 0.0f, 0.0f,
                    lerp(flash, 1.0f, 0.88f), lerp(flash, 1.0f, 0.40f), 1.0f, clamp(u * 2.4f, 0.25f, 1.0f));
        }

        renderPortalParticles(gui, t);
    }

    private void seedEndermanParticles(float cx, float cy) {
        particles.clear();
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        // Burst 1: Departure explosion from schematic
        for (int i = 0; i < 24; i++) {
            PortalParticle p = new PortalParticle();
            double ang = rng.nextDouble() * Math.PI * 2.0;
            float spd = (float) (18.0 + rng.nextDouble() * 44.0);
            p.x = cx + (float) ((rng.nextDouble() - 0.5) * 18.0);
            p.y = cy + (float) ((rng.nextDouble() - 0.5) * 18.0);
            p.vx = (float) Math.cos(ang) * spd;
            p.vy = (float) Math.sin(ang) * spd - 6.0f;
            p.size = (float) (1.6 + rng.nextDouble() * 2.2);
            p.bornT = (float) (rng.nextDouble() * 0.08);
            p.lifeT = (float) (0.28 + rng.nextDouble() * 0.20);
            p.rgb = ENDER_PALETTE[rng.nextInt(ENDER_PALETTE.length)];
            p.inward = false;
            particles.add(p);
        }
        // Burst 2: Inward swirl converging into center before floppy appears
        for (int i = 0; i < 22; i++) {
            PortalParticle p = new PortalParticle();
            double ang = rng.nextDouble() * Math.PI * 2.0;
            float rad = (float) (15.0 + rng.nextDouble() * 20.0);
            p.originX = cx + (float) Math.cos(ang) * rad;
            p.originY = cy + (float) Math.sin(ang) * rad;
            p.x = cx;
            p.y = cy;
            p.size = (float) (1.5 + rng.nextDouble() * 2.0);
            p.bornT = (float) (0.20 + rng.nextDouble() * 0.14);
            p.lifeT = 0.28f;
            p.rgb = ENDER_PALETTE[rng.nextInt(ENDER_PALETTE.length)];
            p.inward = true;
            particles.add(p);
        }
        // Burst 3: Arrival explosion as floppy materializes
        for (int i = 0; i < 26; i++) {
            PortalParticle p = new PortalParticle();
            double ang = rng.nextDouble() * Math.PI * 2.0;
            float spd = (float) (20.0 + rng.nextDouble() * 48.0);
            p.x = cx + (float) ((rng.nextDouble() - 0.5) * 14.0);
            p.y = cy + (float) ((rng.nextDouble() - 0.5) * 14.0);
            p.vx = (float) Math.cos(ang) * spd;
            p.vy = (float) Math.sin(ang) * spd - 5.0f;
            p.size = (float) (1.6 + rng.nextDouble() * 2.4);
            p.bornT = 0.50f + (float) (rng.nextDouble() * 0.06);
            p.lifeT = (float) (0.30 + rng.nextDouble() * 0.20);
            p.rgb = ENDER_PALETTE[rng.nextInt(ENDER_PALETTE.length)];
            p.inward = false;
            particles.add(p);
        }
    }

    private void renderPortalParticles(GuiGraphics gui, float t) {
        gui.pose().pushPose();
        gui.pose().translate(0.0f, 0.0f, 185.0f);
        try {
            for (PortalParticle p : particles) {
                float age = (t - p.bornT) / p.lifeT;
                if (age < 0.0f || age > 1.0f) continue;
                float px, py, alpha, sz;
                if (p.inward) {
                    float ease = easeInQuad(age);
                    float swirl = (1.0f - ease) * 1.45f;
                    float dx = p.originX - p.x;
                    float dy = p.originY - p.y;
                    float cos = (float) Math.cos(swirl);
                    float sin = (float) Math.sin(swirl);
                    px = p.x + (dx * cos - dy * sin) * (1.0f - ease);
                    py = p.y + (dx * sin + dy * cos) * (1.0f - ease);
                    alpha = (float) Math.sin(Math.PI * age) * 0.92f;
                    sz = p.size * (0.55f + 0.55f * (1.0f - age));
                } else {
                    float ease = easeOutQuad(age);
                    px = p.x + p.vx * ease * 0.48f;
                    py = p.y + p.vy * ease * 0.48f + age * age * 10.0f;
                    alpha = (1.0f - age) * 0.95f;
                    sz = p.size * (1.0f - age * 0.50f);
                }
                int a = Math.round(clamp(alpha, 0.0f, 1.0f) * 255.0f);
                if (a <= 4) continue;
                int argb = (a << 24) | (p.rgb & 0xFFFFFF);
                int s = Math.max(1, Math.round(sz));
                int x0 = Math.round(px - s * 0.5f);
                int y0 = Math.round(py - s * 0.5f);
                gui.fill(x0, y0, x0 + s, y0 + s, argb);
            }
        } finally {
            gui.pose().popPose();
        }
    }

    // =========================================================================
    // Shared Item & 2D Accent Render Helpers
    // =========================================================================

    private static void drawItemTransformed(GuiGraphics gui, ItemStack stack,
                                            float cx, float cy, float zOffset,
                                            float scaleX, float scaleY,
                                            float yawDeg, float pitchDeg, float rollDeg,
                                            float rMul, float gMul, float bMul, float alpha) {
        if (stack == null || stack.isEmpty() || alpha <= 0.02f) return;
        float sx = Math.max(0.05f, scaleX);
        float sy = Math.max(0.05f, scaleY);
        float sz = Math.max(0.05f, Math.min(sx, sy));

        gui.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(rMul, gMul, bMul, clamp(alpha, 0.0f, 1.0f));
        gui.pose().pushPose();
        try {
            gui.pose().translate(cx, cy, zOffset);
            if (rollDeg != 0.0f) gui.pose().mulPose(Axis.ZP.rotationDegrees(rollDeg));
            if (pitchDeg != 0.0f) gui.pose().mulPose(Axis.XP.rotationDegrees(pitchDeg));
            if (yawDeg != 0.0f) gui.pose().mulPose(Axis.YP.rotationDegrees(yawDeg));
            gui.pose().scale(sx, sy, sz);
            gui.pose().translate(-8.0f, -8.0f, 0.0f);
            gui.renderItem(stack, 0, 0);
            gui.flush();
        } finally {
            gui.pose().popPose();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    /** Draws the 8-point Touhou magic circle (outer gold ring, inner cyan ring, 2 rotated squares 45° apart). */
    private static void drawMagicCircle2D(GuiGraphics gui, float cx, float cy,
                                          float radius, float rotDeg, float alpha) {
        float safeAlpha = clamp(alpha, 0.0f, 1.0f);
        if (safeAlpha <= 0.02f || radius <= 1.0f) return;
        int aGold = Math.round(safeAlpha * 215.0f);
        int aCyan = Math.round(safeAlpha * 175.0f);
        int colGold = (aGold << 24) | 0xFFE88A;
        int colCyan = (aCyan << 24) | 0x7AE8FF;
        float rot = (float) Math.toRadians(rotDeg);

        drawPixelCircle(gui, cx, cy, radius, colGold, 48);
        drawPixelCircle(gui, cx, cy, radius * 0.76f, colCyan, 40);

        for (int sq = 0; sq < 2; sq++) {
            float offset = rot + sq * (float) (Math.PI * 0.25);
            int col = sq == 0 ? colGold : colCyan;
            float rSq = radius * 0.94f;
            for (int i = 0; i < 4; i++) {
                float a0 = offset + i * (float) (Math.PI * 0.5);
                float a1 = offset + (i + 1) * (float) (Math.PI * 0.5);
                drawLine1px(gui,
                        cx + (float) Math.cos(a0) * rSq, cy + (float) Math.sin(a0) * rSq,
                        cx + (float) Math.cos(a1) * rSq, cy + (float) Math.sin(a1) * rSq,
                        col);
            }
        }
    }

    private static void drawPixelCircle(GuiGraphics gui, float cx, float cy, float radius, int argb, int samples) {
        int prevX = Integer.MIN_VALUE;
        int prevY = Integer.MIN_VALUE;
        for (int i = 0; i < samples; i++) {
            double ang = (i * 2.0 * Math.PI) / samples;
            int px = Math.round(cx + (float) Math.cos(ang) * radius);
            int py = Math.round(cy + (float) Math.sin(ang) * radius);
            if (px != prevX || py != prevY) {
                gui.fill(px, py, px + 1, py + 1, argb);
                prevX = px;
                prevY = py;
            }
        }
    }

    private static void drawLine1px(GuiGraphics gui, float x0, float y0, float x1, float y1, int argb) {
        int ix0 = Math.round(x0);
        int iy0 = Math.round(y0);
        int ix1 = Math.round(x1);
        int iy1 = Math.round(y1);
        int steps = Math.max(Math.abs(ix1 - ix0), Math.abs(iy1 - iy0));
        if (steps == 0) {
            gui.fill(ix0, iy0, ix0 + 1, iy0 + 1, argb);
            return;
        }
        for (int i = 0; i <= steps; i++) {
            int px = ix0 + (ix1 - ix0) * i / steps;
            int py = iy0 + (iy1 - iy0) * i / steps;
            gui.fill(px, py, px + 1, py + 1, argb);
        }
    }

    private static void drawPretzelRibbons(GuiGraphics gui, float cx, float cy, float twistNorm, float u,
                                           int colA, int colB) {
        if (twistNorm <= 0.05f) return;
        for (int i = 0; i < 8; i++) {
            float phase = u * 10.0f + i * (float) (Math.PI * 0.25);
            float radX = (14.0f - 6.0f * twistNorm);
            float ox = (float) Math.cos(phase) * radX;
            float oy = (i - 3.5f) * 3.8f + (float) Math.sin(phase) * 2.5f;
            int col = (i & 1) == 0 ? colA : colB;
            int px = Math.round(cx + ox);
            int py = Math.round(cy + oy);
            gui.fill(px, py, px + 2, py + 2, col);
        }
    }

    private static void drawSpinTrailDots(GuiGraphics gui, float sx, float sy, float px, float py, float u, int col) {
        for (int i = 1; i <= 4; i++) {
            float f = Math.max(0.0f, u - i * 0.09f);
            float dx = lerp(f, sx, px);
            float dy = lerp(f, sy, py);
            int ix = Math.round(dx);
            int iy = Math.round(dy);
            gui.fill(ix, iy, ix + 2, iy + 2, col);
        }
    }

    private static void drawOverlaySparkStar(GuiGraphics gui, float cx, float cy, float arm, int colOuter, int colCore) {
        gui.pose().pushPose();
        gui.pose().translate(0.0f, 0.0f, 185.0f);
        try {
            int icx = Math.round(cx);
            int icy = Math.round(cy);
            int len = Math.max(2, Math.round(arm));
            gui.fill(icx - len, icy, icx + len + 1, icy + 1, colOuter);
            gui.fill(icx, icy - len, icx + 1, icy + len + 1, colOuter);
            int diag = Math.max(1, len * 2 / 3);
            drawLine1px(gui, cx - diag, cy - diag, cx + diag, cy + diag, colOuter);
            drawLine1px(gui, cx - diag, cy + diag, cx + diag, cy - diag, colOuter);
            gui.fill(icx - 2, icy - 2, icx + 3, icy + 3, colCore);
        } finally {
            gui.pose().popPose();
        }
    }

    private static void drawOverlayRect(GuiGraphics gui, float x, float y, int w, int h, int argb) {
        gui.pose().pushPose();
        gui.pose().translate(0.0f, 0.0f, 185.0f);
        try {
            int ix = Math.round(x);
            int iy = Math.round(y);
            gui.fill(ix, iy, ix + w, iy + h, argb);
        } finally {
            gui.pose().popPose();
        }
    }

    private static void playUiSound(SoundEvent event, float pitch, float volume) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, volume));
        }
    }

    // ---- Easing Curves & Scalar Math (matching FreePaintEntranceEngine) ----

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float lerp(float t, float a, float b) {
        return a + (b - a) * t;
    }

    private static float easeInQuad(float t) {
        return t * t;
    }

    private static float easeOutQuad(float t) {
        return 1.0f - (1.0f - t) * (1.0f - t);
    }

    private static float easeOutCubic(float t) {
        float u = 1.0f - t;
        return 1.0f - u * u * u;
    }

    private static float easeOutQuart(float t) {
        float u = 1.0f - t;
        return 1.0f - u * u * u * u;
    }

    private static float easeInOutCubic(float t) {
        return t < 0.5f
                ? 4.0f * t * t * t
                : 1.0f - (float) Math.pow(-2.0 * t + 2.0, 3.0) * 0.5f;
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
}
