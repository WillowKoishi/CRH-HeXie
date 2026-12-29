package willow.train.hexie.mc.neoforge1211.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import willow.train.hexie.HexieCore;
import willow.train.hexie.itrains.ITrainsGenieState;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;

/**
 * Isolated NeoForge 1.21.1 render bridge for the classic Mac OS X Dock "Genie Effect" window
 * transition used by {@code ITrainsScreen}.
 *
 * <p>Delegates all timing, phase transitions, dock math, and analytical curve calculations to
 * {@link ITrainsGenieState} in {@code :core}, while encapsulating the offscreen
 * {@link TextureTarget} snapshot capture, trilinear mipmap generation, interior alpha seal,
 * {@code hexie:itrains_genie} analytical fragment shader warp, and 24x48 subdivided cosine mesh
 * fallback via pooled GL30 VAO/VBO buffers strictly inside {@code neoforge1211/render/}.
 */
public final class NeoForgeGenieEffectBridge implements AutoCloseable {
    private static final int POS_TEX_FLOATS = 5;
    private static final int POS_TEX_STRIDE_BYTES = POS_TEX_FLOATS * Float.BYTES;
    private static final int POS_COLOR_FLOATS = 7;
    private static final int POS_COLOR_STRIDE_BYTES = POS_COLOR_FLOATS * Float.BYTES;
    private static final int ALPHA_SEAL_MAX_VERTICES = 12;
    private static final int SHADER_QUAD_VERTICES = 6;

    private static @Nullable ShaderInstance genieShader;

    private final ITrainsGenieState state;
    private @Nullable TextureTarget target;
    private int capturedWinX;
    private int capturedWinY;
    private int capturedWinW;
    private int capturedWinH;

    // Pooled GL30 VAO/VBO geometry state (lazily created, destroyed in close())
    private int posTexVao;
    private int posTexVbo;
    private int posColorVao;
    private int posColorVbo;
    private @Nullable FloatBuffer posTexQuadBuf;
    private @Nullable FloatBuffer posTexFallbackBuf;
    private @Nullable FloatBuffer posColorBuf;

    public NeoForgeGenieEffectBridge() {
        this(new ITrainsGenieState());
    }

    public NeoForgeGenieEffectBridge(ITrainsGenieState state) {
        this.state = Objects.requireNonNull(state, "state");
    }

    /** Registers the {@code hexie:itrains_genie} core shader with NeoForge's shader reload pipeline. */
    public static void registerShader(RegisterShadersEvent event) {
        try {
            event.registerShader(
                    new ShaderInstance(
                            event.getResourceProvider(),
                            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "itrains_genie"),
                            DefaultVertexFormat.POSITION_TEX),
                    shader -> genieShader = shader);
        } catch (IOException e) {
            genieShader = null;
            HexieNeoForgeMod.LOGGER.warn("Could not load iTrains genie shader; falling back to subdivided mesh", e);
        }
    }

    public ITrainsGenieState state() {
        return state;
    }

    public boolean isAnimating() {
        return state.isAnimating();
    }

    public boolean isOpening() {
        return state.isOpening();
    }

    public boolean isClosing() {
        return state.isClosing();
    }

    /** Begins the opening animation from the player's hotbar slot into the window rect. */
    public void startOpen() {
        state.startOpen(nowSec());
    }

    /** Begins the closing animation from the current window rect back into the player's hotbar slot. */
    public void startClose() {
        state.startClose(nowSec(), null);
    }

    /** Begins the closing animation and invokes {@code onDone} once the transition completes or aborts. */
    public void startClose(@Nullable Runnable onDone) {
        state.startClose(nowSec(), onDone);
    }

    /** Aborts any active animation on viewport resize (invoking any pending close callback). */
    public void abortOnResize() {
        state.abortOnResize();
    }

    /** Immediately finishes any active animation (e.g. on window resize or second ESC). */
    public void finishImmediately() {
        state.finishImmediately();
    }

    /** Silently cancels any active animation without invoking a pending close callback. */
    public void cancel() {
        state.cancel();
    }

    /**
     * Advances and renders one frame of the Genie animation.
     *
     * @return {@code true} if the animation is still active and handled rendering; {@code false} if
     *         the animation is idle, completed, or aborted due to resize/invalid dimensions (for
     *         {@code CLOSING} without an {@code onDone} callback, caller should immediately complete
     *         screen closure).
     */
    public boolean renderFrame(
            GuiGraphics gui,
            int screenW,
            int screenH,
            int winX,
            int winY,
            int winW,
            int winH,
            @Nullable InteractionHand hand,
            Runnable captureWindow) {
        if (!state.isAnimating()) {
            return false;
        }

        double sampleTimeSec;
        if (state.needsCapture() || target == null) {
            if (captureSnapshot(gui, screenW, screenH, winX, winY, winW, winH, false, captureWindow) == null) {
                state.finishImmediately();
                return false;
            }
            this.capturedWinX = winX;
            this.capturedWinY = winY;
            this.capturedWinW = winW;
            this.capturedWinH = winH;
            // Start the clock right after the first snapshot capture so initial resource/mesh
            // uploads (such as 3D CarriageFlow) never eat into the visible animation time.
            sampleTimeSec = nowSec();
            state.markCaptured(sampleTimeSec, screenW, screenH);
        } else {
            sampleTimeSec = nowSec();
        }

        float dockCenterX = resolveDockCenterX(screenW, hand);
        float dockY = ITrainsGenieState.dockCenterY(screenH);
        Optional<ITrainsGenieState.GenieWarpParams> sampled = state.sample(
                sampleTimeSec,
                screenW,
                screenH,
                capturedWinX,
                capturedWinY,
                capturedWinW,
                capturedWinH,
                dockCenterX,
                dockY);
        if (sampled.isEmpty()) {
            return false;
        }

        ITrainsGenieState.GenieWarpParams params = sampled.get();
        renderBackdropScrim(gui, screenW, screenH, params);
        renderSlotPulse(gui, params);
        renderGenieSurface(gui, params);
        return true;
    }

    /** Borrowed until the next capture. The Dock and fullscreen transitions never run together. */
    @Nullable TextureTarget captureSnapshot(
            GuiGraphics gui,
            int screenW,
            int screenH,
            int winX,
            int winY,
            int winW,
            int winH,
            boolean square,
            Runnable captureWindow) {
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = mc.getMainRenderTarget();
        if (main == null
                || main.width <= 0
                || main.height <= 0
                || screenW <= 0
                || screenH <= 0
                || winW <= 0
                || winH <= 0) {
            return null;
        }

        gui.flush();

        int prevFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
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
            sealWindowInteriorAlpha(gui.pose().last().pose(), winX, winY, winW, winH, square);
        } finally {
            RenderSystem.colorMask(true, true, true, true);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevFbo);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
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
        return target;
    }

    private void sealWindowInteriorAlpha(Matrix4f pose, int x0, int y0, int w, int h, boolean square) {
        int x1 = x0 + w;
        int y1 = y0 + h;
        int c = square ? 0 : Math.min(ITrainsGenieState.WINDOW_CORNER_PX, Math.min(w / 2, h / 2));

        FloatBuffer buf = acquirePosColorBuffer();
        buf.clear();
        int vertices = 0;
        // Vertical strip between left/right rounded corners
        vertices += putSolidQuad(buf, x0 + c, y0, x1 - c, y1);
        // Horizontal strip between top/bottom rounded corners
        if (c > 0) vertices += putSolidQuad(buf, x0, y0 + c, x1, y1 - c);
        if (vertices == 0) {
            return;
        }
        buf.flip();

        ShaderInstance shader = GameRenderer.getPositionColorShader();
        if (shader == null) {
            return;
        }

        ensurePosColorBuffers();
        RenderSystem.disableDepthTest();
        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        RenderSystem.colorMask(false, false, false, true);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose);
        shader.setDefaultUniforms(
                VertexFormat.Mode.TRIANGLES,
                modelView,
                RenderSystem.getProjectionMatrix(),
                Minecraft.getInstance().getWindow());

        shader.apply();
        try {
            drawTriangles(posColorVao, posColorVbo, buf, vertices);
        } finally {
            shader.clear();
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.enableCull();
        }
    }

    private static int putSolidQuad(FloatBuffer buf, float x0, float y0, float x1, float y1) {
        if (x1 <= x0 || y1 <= y0) return 0;
        putPosColorVertex(buf, x0, y1);
        putPosColorVertex(buf, x1, y1);
        putPosColorVertex(buf, x1, y0);
        putPosColorVertex(buf, x0, y1);
        putPosColorVertex(buf, x1, y0);
        putPosColorVertex(buf, x0, y0);
        return 6;
    }

    private static void putPosColorVertex(FloatBuffer buf, float x, float y) {
        buf.put(x).put(y).put(0.0f).put(1.0f).put(1.0f).put(1.0f).put(1.0f);
    }

    private static void renderBackdropScrim(
            GuiGraphics gui,
            int screenW,
            int screenH,
            ITrainsGenieState.GenieWarpParams params) {
        if (!params.hasVisibleScrim()) return;
        float vis = params.scrimAlpha();
        int topAlpha = Math.round(0xB8 * vis);
        int botAlpha = Math.round(0xCC * vis);
        int topColor = (topAlpha << 24) | 0x101010;
        int botColor = (botAlpha << 24) | 0x101010;
        gui.fillGradient(0, 0, screenW, screenH, topColor, botColor);
    }

    private static void renderSlotPulse(GuiGraphics gui, ITrainsGenieState.GenieWarpParams params) {
        // Subtle Aqua halo around the target hotbar slot as the window emerges or tucks in
        if (!params.hasVisibleHalo()) return;
        float intensity = params.haloAlpha();

        int cx = Math.round(params.dockCenterX());
        int cy = Math.round(params.dockY());
        int r = 9;
        int outerAlpha = Math.round(0x66 * intensity);
        int innerAlpha = Math.round(0xAA * intensity);
        int fillAlpha = Math.round(0x30 * intensity);

        gui.fill(cx - r + 1, cy - r + 1, cx + r - 1, cy + r - 1, (fillAlpha << 24) | 0x58B9FF);
        gui.renderOutline(cx - r, cy - r, r * 2, r * 2, (innerAlpha << 24) | 0x58B9FF);
        gui.renderOutline(cx - r - 1, cy - r - 1, r * 2 + 2, r * 2 + 2, (outerAlpha << 24) | 0x2882EC);
    }

    private void renderGenieSurface(GuiGraphics gui, ITrainsGenieState.GenieWarpParams params) {
        if (target == null || !params.hasVisibleSurface()) return;
        gui.flush();

        ShaderInstance shader = genieShader;
        if (shader != null) {
            renderGenieAnalyticalShader(gui.pose().last().pose(), shader, params);
        } else {
            renderGenieSubdividedFallback(gui.pose().last().pose(), params);
        }
    }

    private void renderGenieAnalyticalShader(
            Matrix4f pose,
            ShaderInstance shader,
            ITrainsGenieState.GenieWarpParams params) {
        if (target == null) return;

        float boxX0 = Math.min(params.capX0(), params.dockLeft()) - 2.0f;
        float boxX1 = Math.max(params.capX1(), params.dockRight()) + 2.0f;
        float boxY0 = Math.min(params.curTopY(), params.curBotY()) - 2.0f;
        float boxY1 = Math.max(params.curTopY(), params.curBotY()) + 2.0f;

        FloatBuffer buf = acquirePosTexQuadBuffer();
        buf.clear();
        putPosTexVertex(buf, boxX0, boxY0, boxX0, boxY0);
        putPosTexVertex(buf, boxX0, boxY1, boxX0, boxY1);
        putPosTexVertex(buf, boxX1, boxY1, boxX1, boxY1);
        putPosTexVertex(buf, boxX0, boxY0, boxX0, boxY0);
        putPosTexVertex(buf, boxX1, boxY1, boxX1, boxY1);
        putPosTexVertex(buf, boxX1, boxY0, boxX1, boxY0);
        buf.flip();

        ensurePosTexBuffers();
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShaderTexture(0, target.getColorTextureId());
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose);
        shader.setDefaultUniforms(
                VertexFormat.Mode.TRIANGLES,
                modelView,
                RenderSystem.getProjectionMatrix(),
                Minecraft.getInstance().getWindow());
        shader.safeGetUniform("GenieCapRect").set(params.capX0(), params.capY0(), params.capX1(), params.capY1());
        shader.safeGetUniform("GenieUvRect").set(params.u0(), params.vTop(), params.u1(), params.vBot());
        shader.safeGetUniform("GenieVertical").set(params.curTopY(), params.curBotY(), params.yAnchorTop(), params.funnelSpan());
        shader.safeGetUniform("GenieDock").set(params.dockLeft(), params.dockRight(), params.squeeze(), params.opacity());

        shader.apply();
        try {
            drawTriangles(posTexVao, posTexVbo, buf, SHADER_QUAD_VERTICES);
        } finally {
            shader.clear();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private void renderGenieSubdividedFallback(Matrix4f pose, ITrainsGenieState.GenieWarpParams params) {
        if (target == null) return;
        float opacity = Mth.clamp(params.opacity(), 0.0f, 1.0f);
        if (Math.round(opacity * 255.0f) <= 0) return;

        ShaderInstance shader = GameRenderer.getPositionTexShader();
        if (shader == null) return;

        int rows = ITrainsGenieState.FALLBACK_ROWS;
        int cols = ITrainsGenieState.FALLBACK_COLS;
        int totalVertices = rows * cols * 6;
        FloatBuffer buf = acquirePosTexFallbackBuffer(totalVertices * POS_TEX_FLOATS);
        buf.clear();

        float prevY = 0.0f;
        float prevL = 0.0f;
        float prevR = 0.0f;
        float prevV = 0.0f;
        for (int r = 0; r <= rows; r++) {
            float tRow = r / (float) rows;
            float y = Mth.lerp(tRow, params.curTopY(), params.curBotY());
            float leftX = params.leftEdgeAtY(y);
            float rightX = params.rightEdgeAtY(y);
            float v = Mth.lerp(tRow, params.vTop(), params.vBot());

            if (r > 0) {
                for (int c = 0; c < cols; c++) {
                    float tc0 = c / (float) cols;
                    float tc1 = (c + 1) / (float) cols;
                    float tu0 = Mth.lerp(tc0, params.u0(), params.u1());
                    float tu1 = Mth.lerp(tc1, params.u0(), params.u1());

                    float topX0 = Mth.lerp(tc0, prevL, prevR);
                    float topX1 = Mth.lerp(tc1, prevL, prevR);
                    float botX0 = Mth.lerp(tc0, leftX, rightX);
                    float botX1 = Mth.lerp(tc1, leftX, rightX);

                    putPosTexVertex(buf, topX0, prevY, tu0, prevV);
                    putPosTexVertex(buf, botX0, y, tu0, v);
                    putPosTexVertex(buf, botX1, y, tu1, v);
                    putPosTexVertex(buf, topX0, prevY, tu0, prevV);
                    putPosTexVertex(buf, botX1, y, tu1, v);
                    putPosTexVertex(buf, topX1, prevY, tu1, prevV);
                }
            }

            prevY = y;
            prevL = leftX;
            prevR = rightX;
            prevV = v;
        }
        buf.flip();

        ensurePosTexBuffers();
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShaderTexture(0, target.getColorTextureId());
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, opacity);

        Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose);
        shader.setDefaultUniforms(
                VertexFormat.Mode.TRIANGLES,
                modelView,
                RenderSystem.getProjectionMatrix(),
                Minecraft.getInstance().getWindow());

        shader.apply();
        try {
            drawTriangles(posTexVao, posTexVbo, buf, totalVertices);
        } finally {
            shader.clear();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void putPosTexVertex(FloatBuffer buf, float x, float y, float u, float v) {
        buf.put(x).put(y).put(0.0f).put(u).put(v);
    }

    private void ensurePosTexBuffers() {
        if (posTexVao != 0) return;
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevVbo = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            posTexVao = GL30.glGenVertexArrays();
            posTexVbo = GL15.glGenBuffers();
            GL30.glBindVertexArray(posTexVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, posTexVbo);
            GL20.glEnableVertexAttribArray(0);
            GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, POS_TEX_STRIDE_BYTES, 0L);
            GL20.glEnableVertexAttribArray(1);
            GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, POS_TEX_STRIDE_BYTES, 3L * Float.BYTES);
        } finally {
            GL30.glBindVertexArray(prevVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevVbo);
        }
    }

    private void ensurePosColorBuffers() {
        if (posColorVao != 0) return;
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevVbo = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            posColorVao = GL30.glGenVertexArrays();
            posColorVbo = GL15.glGenBuffers();
            GL30.glBindVertexArray(posColorVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, posColorVbo);
            GL20.glEnableVertexAttribArray(0);
            GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, POS_COLOR_STRIDE_BYTES, 0L);
            GL20.glEnableVertexAttribArray(1);
            GL20.glVertexAttribPointer(1, 4, GL11.GL_FLOAT, false, POS_COLOR_STRIDE_BYTES, 3L * Float.BYTES);
        } finally {
            GL30.glBindVertexArray(prevVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevVbo);
        }
    }

    private static void drawTriangles(int vao, int vbo, FloatBuffer vertexData, int vertexCount) {
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevVbo = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            GL30.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, vertexData, GL15.GL_STREAM_DRAW);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, vertexCount);
        } finally {
            GL30.glBindVertexArray(prevVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevVbo);
        }
    }

    private FloatBuffer acquirePosTexQuadBuffer() {
        if (posTexQuadBuf == null) {
            posTexQuadBuf = allocateFloatBuffer(SHADER_QUAD_VERTICES * POS_TEX_FLOATS);
        }
        return posTexQuadBuf;
    }

    private FloatBuffer acquirePosTexFallbackBuffer(int requiredFloats) {
        if (posTexFallbackBuf == null || posTexFallbackBuf.capacity() < requiredFloats) {
            posTexFallbackBuf = allocateFloatBuffer(requiredFloats);
        }
        return posTexFallbackBuf;
    }

    private FloatBuffer acquirePosColorBuffer() {
        if (posColorBuf == null) {
            posColorBuf = allocateFloatBuffer(ALPHA_SEAL_MAX_VERTICES * POS_COLOR_FLOATS);
        }
        return posColorBuf;
    }

    private static FloatBuffer allocateFloatBuffer(int floats) {
        return ByteBuffer.allocateDirect(floats * Float.BYTES)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
    }

    private static float resolveDockCenterX(int screenW, @Nullable InteractionHand hand) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return screenW * 0.5f;
        }
        if (hand == InteractionHand.OFF_HAND) {
            boolean mainArmRight = mc.options.mainHand().get() == HumanoidArm.RIGHT;
            return ITrainsGenieState.dockCenterXForOffhand(screenW, mainArmRight);
        }
        return ITrainsGenieState.dockCenterXForHotbarSlot(screenW, mc.player.getInventory().selected);
    }

    private static double nowSec() {
        return System.nanoTime() * 1.0e-9;
    }

    @Override
    public void close() {
        state.cancel();
        if (target != null) {
            target.destroyBuffers();
            target = null;
        }
        if (posTexVbo != 0) {
            GL15.glDeleteBuffers(posTexVbo);
            posTexVbo = 0;
        }
        if (posTexVao != 0) {
            GL30.glDeleteVertexArrays(posTexVao);
            posTexVao = 0;
        }
        if (posColorVbo != 0) {
            GL15.glDeleteBuffers(posColorVbo);
            posColorVbo = 0;
        }
        if (posColorVao != 0) {
            GL30.glDeleteVertexArrays(posColorVao);
            posColorVao = 0;
        }
        posTexQuadBuf = null;
        posTexFallbackBuf = null;
        posColorBuf = null;
    }
}
