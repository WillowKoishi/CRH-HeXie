package willow.train.hexie.ui.screens.itrains.aqua;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import willow.train.hexie.core.HexieConstants;

/**
 * Classic Mac OS X Dock "Genie Effect" transition for opening and closing {@code iTrainsScreen}.
 * Captures the window once into an offscreen {@link TextureTarget} with hardware trilinear mipmaps,
 * preserved rounded corners, and soft drop shadow, then deforms it per-pixel in an analytical
 * cosine S-curve fragment shader (with a 24x48 subdivided mesh fallback) directly out of / back
 * into the player's active hotbar (or offhand) item slot.
 */
public final class iTrainsGenieEffect implements AutoCloseable {
    private static final double OPEN_DURATION_SEC = 0.38;
    private static final double CLOSE_DURATION_SEC = 0.32;
    private static final int FALLBACK_ROWS = 48;
    private static final int FALLBACK_COLS = 24;
    private static final int WINDOW_CORNER_PX = 8;
    private static final int SHADOW_PAD_LEFT = 2;
    private static final int SHADOW_PAD_TOP = 2;
    private static final int SHADOW_PAD_RIGHT = 6;
    private static final int SHADOW_PAD_BOTTOM = 6;

    private static @Nullable ShaderInstance genieShader;

    public static void registerShader(RegisterShadersEvent event) {
        try {
            event.registerShader(
                    new ShaderInstance(
                            event.getResourceProvider(),
                            HexieConstants.asResource("itrains_genie"),
                            DefaultVertexFormat.POSITION_TEX),
                    shader -> genieShader = shader);
        } catch (IOException e) {
            genieShader = null;
            HexieConstants.LOGGER.warn("Could not load iTrains genie shader; falling back to subdivided mesh", e);
        }
    }

    private enum Phase {
        IDLE,
        OPENING,
        CLOSING
    }

    private Phase phase = Phase.IDLE;
    private double startedAtSec = 0.0;
    private boolean hasCapturedFrame = false;

    private @Nullable TextureTarget target;
    private int capturedScreenW = 0;
    private int capturedScreenH = 0;
    private float capX0, capY0, capX1, capY1;
    private float u0, u1, vTop, vBot;

    public boolean isAnimating() {
        return phase != Phase.IDLE;
    }

    public boolean isOpening() {
        return phase == Phase.OPENING;
    }

    public boolean isClosing() {
        return phase == Phase.CLOSING;
    }

    /** Begins the opening animation from the player's hotbar slot into the window rect. */
    public void startOpen() {
        this.phase = Phase.OPENING;
        this.startedAtSec = nowSec();
        this.hasCapturedFrame = false;
    }

    /** Begins the closing animation from the current window rect back into the player's hotbar slot. */
    public void startClose() {
        if (this.phase == Phase.CLOSING) return;
        this.phase = Phase.CLOSING;
        this.startedAtSec = nowSec();
        this.hasCapturedFrame = false;
    }

    /** Immediately finishes any active animation (e.g. on window resize or second ESC). */
    public void finishImmediately() {
        this.phase = Phase.IDLE;
        this.hasCapturedFrame = false;
    }

    /**
     * Advances and renders one frame of the Genie animation.
     *
     * @return {@code true} if the animation is still active and handled rendering; {@code false} if
     *         the animation has finished (for {@code CLOSING}, caller should immediately run
     *         {@code super.onClose()}).
     */
    public boolean renderFrame(
            GuiGraphics gui,
            int screenW,
            int screenH,
            int winX,
            int winY,
            int winW,
            int winH,
            InteractionHand hand,
            Runnable captureWindow) {
        if (phase == Phase.IDLE) return false;

        if (hasCapturedFrame && (screenW != capturedScreenW || screenH != capturedScreenH)) {
            finishImmediately();
            return false;
        }

        if (!hasCapturedFrame) {
            if (!captureSnapshot(gui, screenW, screenH, winX, winY, winW, winH, captureWindow)) {
                finishImmediately();
                return false;
            }
            // Start the clock right after the first snapshot capture so initial resource/mesh
            // uploads (such as 3D CarriageFlow) never eat into the visible animation time.
            this.startedAtSec = nowSec();
        }

        double duration = phase == Phase.OPENING ? OPEN_DURATION_SEC : CLOSE_DURATION_SEC;
        float raw = (float) Mth.clamp((nowSec() - startedAtSec) / duration, 0.0, 1.0);
        if (raw >= 1.0f) {
            finishImmediately();
            return false;
        }

        // p = 0: full open window, p = 1: tucked inside hotbar slot
        float p = phase == Phase.OPENING ? (1.0f - raw) : raw;

        renderBackdropScrim(gui, screenW, screenH, p);

        DockAnchor anchor = resolveDockAnchor(screenW, screenH, hand);
        renderSlotPulse(gui, anchor, p);
        renderGenieSurface(gui, anchor, p);
        return true;
    }

    private boolean captureSnapshot(
            GuiGraphics gui,
            int screenW,
            int screenH,
            int winX,
            int winY,
            int winW,
            int winH,
            Runnable captureWindow) {
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = mc.getMainRenderTarget();
        if (main == null || main.width <= 0 || main.height <= 0 || screenW <= 0 || screenH <= 0) {
            return false;
        }

        gui.flush();

        int prevFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int[] prevViewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, prevViewport);
        boolean prevScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);

        try {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            if (target == null) {
                target = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
            } else if (target.width != main.width || target.height != main.height) {
                target.resize(main.width, main.height, Minecraft.ON_OSX);
            }
            target.setClearColor(0.0f, 0.0f, 0.0f, 0.0f);
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(true);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);

            captureWindow.run();
            gui.flush();

            // Standard GUI blending uses (ONE, ZERO) for destination alpha, so translucent
            // highlights or gradients drawn on top of the opaque window punch down alpha.
            // Restore solid alpha = 1.0 across the window interior while leaving the four 8x8
            // anti-aliased rounded corners and outer soft drop shadow untouched.
            sealWindowInteriorAlpha(gui.pose().last().pose(), winX, winY, winW, winH);
        } finally {
            RenderSystem.colorMask(true, true, true, true);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
            RenderSystem.viewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);
            if (prevScissor) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            } else {
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
            }
        }

        // Generate hardware trilinear mipmaps once per capture for shimmer-free minification.
        RenderSystem.bindTexture(target.getColorTextureId());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);

        this.capturedScreenW = screenW;
        this.capturedScreenH = screenH;
        this.capX0 = Math.max(0.0f, winX - SHADOW_PAD_LEFT);
        this.capY0 = Math.max(0.0f, winY - SHADOW_PAD_TOP);
        this.capX1 = Math.min((float) screenW, winX + winW + SHADOW_PAD_RIGHT);
        this.capY1 = Math.min((float) screenH, winY + winH + SHADOW_PAD_BOTTOM);
        this.u0 = capX0 / (float) screenW;
        this.u1 = capX1 / (float) screenW;
        // OpenGL FBO V=1 is screen top (y=0); V=0 is screen bottom (y=screenH).
        this.vTop = 1.0f - (capY0 / (float) screenH);
        this.vBot = 1.0f - (capY1 / (float) screenH);
        this.hasCapturedFrame = true;
        return true;
    }

    private static void sealWindowInteriorAlpha(Matrix4f pose, int x0, int y0, int w, int h) {
        int x1 = x0 + w;
        int y1 = y0 + h;
        int c = Math.min(WINDOW_CORNER_PX, Math.min(w / 2, h / 2));

        RenderSystem.disableDepthTest();
        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        RenderSystem.colorMask(false, false, false, true);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        try (ByteBufferBuilder bytes = new ByteBufferBuilder(512)) {
            BufferBuilder buf = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            // Vertical strip between left/right rounded corners
            emitSolidQuad(buf, pose, x0 + c, y0, x1 - c, y1);
            // Horizontal strip between top/bottom rounded corners
            emitSolidQuad(buf, pose, x0, y0 + c, x1, y1 - c);
            BufferUploader.drawWithShader(buf.buildOrThrow());
        } finally {
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.enableCull();
        }
    }

    private static void emitSolidQuad(BufferBuilder buf, Matrix4f pose, float x0, float y0, float x1, float y1) {
        if (x1 <= x0 || y1 <= y0) return;
        buf.addVertex(pose, x0, y1, 0.0f).setColor(255, 255, 255, 255);
        buf.addVertex(pose, x1, y1, 0.0f).setColor(255, 255, 255, 255);
        buf.addVertex(pose, x1, y0, 0.0f).setColor(255, 255, 255, 255);
        buf.addVertex(pose, x0, y0, 0.0f).setColor(255, 255, 255, 255);
    }

    private static void renderBackdropScrim(GuiGraphics gui, int screenW, int screenH, float p) {
        float vis = 1.0f - smoothstep(0.12f, 0.94f, p);
        if (vis <= 0.004f) return;
        int topAlpha = Math.round(0xB8 * vis);
        int botAlpha = Math.round(0xCC * vis);
        int topColor = (topAlpha << 24) | 0x101010;
        int botColor = (botAlpha << 24) | 0x101010;
        gui.fillGradient(0, 0, screenW, screenH, topColor, botColor);
    }

    private static void renderSlotPulse(GuiGraphics gui, DockAnchor anchor, float p) {
        // Subtle Aqua halo around the target hotbar slot as the window emerges or tucks in
        float rise = smoothstep(0.32f, 0.78f, p);
        float fall = 1.0f - smoothstep(0.84f, 1.0f, p);
        float intensity = rise * fall;
        if (intensity <= 0.01f) return;

        int cx = Math.round(anchor.centerX);
        int cy = Math.round(anchor.centerY);
        int r = 9;
        int outerAlpha = Math.round(0x66 * intensity);
        int innerAlpha = Math.round(0xAA * intensity);
        int fillAlpha = Math.round(0x30 * intensity);

        gui.fill(cx - r + 1, cy - r + 1, cx + r - 1, cy + r - 1, (fillAlpha << 24) | 0x58B9FF);
        gui.renderOutline(cx - r, cy - r, r * 2, r * 2, (innerAlpha << 24) | 0x58B9FF);
        gui.renderOutline(cx - r - 1, cy - r - 1, r * 2 + 2, r * 2 + 2, (outerAlpha << 24) | 0x2882EC);
    }

    private void renderGenieSurface(GuiGraphics gui, DockAnchor anchor, float p) {
        if (target == null) return;
        gui.flush();

        // Phase 1: funnel pinch (0.00 -> 0.56); Phase 2: slide along funnel into slot (0.18 -> 1.00)
        float squeeze = smoothstep(0.0f, 0.56f, p);
        float slideBot = easeOutCubic(Mth.clamp(p / 0.62f, 0.0f, 1.0f));
        float slideTopBase = easeInOutCubic(Mth.clamp((p - 0.18f) / 0.82f, 0.0f, 1.0f));
        float slideTop = (float) Math.pow(slideTopBase, 1.12);

        float dockLeft = anchor.centerX - anchor.halfWidth;
        float dockRight = anchor.centerX + anchor.halfWidth;
        float dockY = anchor.centerY;

        float yAnchorTop = Math.min(capY0, dockY - 16.0f);
        float funnelSpan = Math.max(16.0f, dockY - yAnchorTop);

        float curTopY = Mth.lerp(slideTop, capY0, dockY);
        float curBotY = Mth.lerp(slideBot, capY1, dockY);
        if (curBotY - curTopY <= 0.5f) return;

        float opacity = 1.0f - smoothstep(0.86f, 1.0f, p);
        if (opacity <= 0.004f) return;

        ShaderInstance shader = genieShader;
        if (shader != null) {
            renderGenieAnalyticalShader(
                    gui.pose().last().pose(), shader,
                    dockLeft, dockRight, yAnchorTop, funnelSpan,
                    curTopY, curBotY, squeeze, opacity);
        } else {
            renderGenieSubdividedFallback(
                    gui.pose().last().pose(),
                    dockLeft, dockRight, yAnchorTop, funnelSpan,
                    curTopY, curBotY, squeeze, opacity);
        }
    }

    private void renderGenieAnalyticalShader(
            Matrix4f pose,
            ShaderInstance shader,
            float dockLeft,
            float dockRight,
            float yAnchorTop,
            float funnelSpan,
            float curTopY,
            float curBotY,
            float squeeze,
            float opacity) {
        if (target == null) return;

        float boxX0 = Math.min(capX0, dockLeft) - 2.0f;
        float boxX1 = Math.max(capX1, dockRight) + 2.0f;
        float boxY0 = Math.min(curTopY, curBotY) - 2.0f;
        float boxY1 = Math.max(curTopY, curBotY) + 2.0f;

        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(() -> shader);
        RenderSystem.setShaderTexture(0, target.getColorTextureId());
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        shader.safeGetUniform("GenieCapRect").set(capX0, capY0, capX1, capY1);
        shader.safeGetUniform("GenieUvRect").set(u0, vTop, u1, vBot);
        shader.safeGetUniform("GenieVertical").set(curTopY, curBotY, yAnchorTop, funnelSpan);
        shader.safeGetUniform("GenieDock").set(dockLeft, dockRight, squeeze, opacity);

        try (ByteBufferBuilder bytes = new ByteBufferBuilder(256)) {
            BufferBuilder buf = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            buf.addVertex(pose, boxX0, boxY0, 0.0f).setUv(boxX0, boxY0);
            buf.addVertex(pose, boxX0, boxY1, 0.0f).setUv(boxX0, boxY1);
            buf.addVertex(pose, boxX1, boxY1, 0.0f).setUv(boxX1, boxY1);
            buf.addVertex(pose, boxX1, boxY0, 0.0f).setUv(boxX1, boxY0);
            BufferUploader.drawWithShader(buf.buildOrThrow());
        } finally {
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private void renderGenieSubdividedFallback(
            Matrix4f pose,
            float dockLeft,
            float dockRight,
            float yAnchorTop,
            float funnelSpan,
            float curTopY,
            float curBotY,
            float squeeze,
            float opacity) {
        if (target == null) return;
        int alphaByte = Mth.clamp(Math.round(opacity * 255.0f), 0, 255);
        if (alphaByte <= 0) return;

        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, target.getColorTextureId());
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        try (ByteBufferBuilder bytes = new ByteBufferBuilder(FALLBACK_ROWS * FALLBACK_COLS * 4 * 28 + 256)) {
            BufferBuilder buf = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);

            float prevY = 0.0f, prevL = 0.0f, prevR = 0.0f, prevV = 0.0f;
            for (int r = 0; r <= FALLBACK_ROWS; r++) {
                float tRow = r / (float) FALLBACK_ROWS;
                float y = Mth.lerp(tRow, curTopY, curBotY);
                float tau = Mth.clamp((y - yAnchorTop) / funnelSpan, 0.0f, 1.0f);
                float curve = 0.5f * (1.0f - (float) Math.cos(Math.PI * tau));
                float factor = squeeze * curve;

                float leftX = Mth.lerp(factor, capX0, dockLeft);
                float rightX = Mth.lerp(factor, capX1, dockRight);
                float v = Mth.lerp(tRow, vTop, vBot);

                if (r > 0) {
                    for (int c = 0; c < FALLBACK_COLS; c++) {
                        float tc0 = c / (float) FALLBACK_COLS;
                        float tc1 = (c + 1) / (float) FALLBACK_COLS;
                        float tu0 = Mth.lerp(tc0, u0, u1);
                        float tu1 = Mth.lerp(tc1, u0, u1);

                        float topX0 = Mth.lerp(tc0, prevL, prevR);
                        float topX1 = Mth.lerp(tc1, prevL, prevR);
                        float botX0 = Mth.lerp(tc0, leftX, rightX);
                        float botX1 = Mth.lerp(tc1, leftX, rightX);

                        buf.addVertex(pose, topX0, prevY, 0.0f).setUv(tu0, prevV).setColor(255, 255, 255, alphaByte);
                        buf.addVertex(pose, botX0, y, 0.0f).setUv(tu0, v).setColor(255, 255, 255, alphaByte);
                        buf.addVertex(pose, botX1, y, 0.0f).setUv(tu1, v).setColor(255, 255, 255, alphaByte);
                        buf.addVertex(pose, topX1, prevY, 0.0f).setUv(tu1, prevV).setColor(255, 255, 255, alphaByte);
                    }
                }

                prevY = y;
                prevL = leftX;
                prevR = rightX;
                prevV = v;
            }
            BufferUploader.drawWithShader(buf.buildOrThrow());
        } finally {
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static DockAnchor resolveDockAnchor(int screenW, int screenH, InteractionHand hand) {
        Minecraft mc = Minecraft.getInstance();
        float midX = screenW * 0.5f;
        float centerY = screenH - 11.0f;
        float halfW = 8.0f;

        if (mc.player == null) {
            return new DockAnchor(midX, centerY, halfW);
        }
        if (hand == InteractionHand.OFF_HAND) {
            HumanoidArm mainArm = mc.options.mainHand().get();
            float offhandX = mainArm == HumanoidArm.RIGHT ? (midX - 109.0f) : (midX + 109.0f);
            return new DockAnchor(offhandX, centerY, halfW);
        }
        int slot = Mth.clamp(mc.player.getInventory().selected, 0, 8);
        float slotCenterX = midX - 80.0f + slot * 20.0f;
        return new DockAnchor(slotCenterX, centerY, halfW);
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        float t = Mth.clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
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

    private static double nowSec() {
        return System.nanoTime() * 1.0e-9;
    }

    @Override
    public void close() {
        finishImmediately();
        if (target != null) {
            target.destroyBuffers();
            target = null;
        }
    }

    private record DockAnchor(float centerX, float centerY, float halfWidth) {}
}
