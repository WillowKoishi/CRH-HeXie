package willow.train.hexie.mc.neoforge1211.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** One moving Minecraft desktop and two snapshots of the same editor in different layouts. */
public final class ITrainsFullscreenEffect implements AutoCloseable {
    private final NeoForgeGenieEffectBridge capture;
    private TextureTarget outgoing;
    private TextureTarget desktop;
    private RenderTarget incoming; // owned by capture
    private ScreenRectangle window;
    private boolean entering;
    private long started;

    public ITrainsFullscreenEffect(NeoForgeGenieEffectBridge capture) {
        this.capture = capture;
    }

    public boolean isAnimating() {
        return incoming != null;
    }

    /** Capture the old layout, reflow exactly once, then capture the new one. */
    public void start(GuiGraphics gui, boolean entering, ScreenRectangle window,
                      Runnable drawWindow, Runnable reflow) {
        this.entering = entering;
        this.window = window;
        var source = snapshot(gui, !entering, drawWindow);
        if (source == null) {
            reflow.run();
            return;
        }

        // Keep only color for the old layout. Reuse the depth-enabled Genie target for the new one.
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            outgoing = new TextureTarget(source.width, source.height, false, Minecraft.ON_OSX);
            outgoing.setFilterMode(GL11.GL_LINEAR);
            desktop = new TextureTarget(source.width, source.height, false, Minecraft.ON_OSX);
            copyColor(source.frameBufferId, outgoing);
        } finally {
            restoreBindings(read, draw);
            RenderSystem.viewport(0, 0, source.viewWidth, source.viewHeight);
        }
        reflow.run();
        incoming = snapshot(gui, entering, drawWindow);
        if (incoming == null) {
            close();
            return;
        }
        // Initial 3D mesh uploads and rebuilding the form must not consume the first frames.
        started = System.nanoTime();
    }

    private RenderTarget snapshot(GuiGraphics gui, boolean full, Runnable drawWindow) {
        int w = gui.guiWidth(), h = gui.guiHeight();
        return capture.captureSnapshot(gui, w, h, full ? 0 : window.left(), full ? 0 : window.top(),
                full ? w : window.width(), full ? h : window.height(), full, drawWindow);
    }

    /** Draw the normal menu background only on frames that are composited here. */
    public boolean render(GuiGraphics gui, Runnable renderDesktop) {
        if (!isAnimating()) return false;
        var frame = ITrainsFullscreenMotion.at(entering, (System.nanoTime() - started) * 1e-9);
        var main = Minecraft.getInstance().getMainRenderTarget();
        if (frame.finished() || main.width != desktop.width || main.height != desktop.height) {
            close();
            return false;
        }
        renderDesktop.run();
        gui.flush();
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            // Never sample the texture we are drawing into. Move the current world, not the camera.
            copyColor(draw, desktop);
        } finally {
            restoreBindings(read, draw);
        }
        int w = gui.guiWidth(), h = gui.guiHeight();
        float slide = frame.desktop() * w;
        // On exit the receding space is visible to the right of the narrow black divider.
        float nextSpace = w - slide + w * .045f;
        gui.fill((int) (w - slide), 0, entering ? w : Math.min(w, (int) Math.ceil(nextSpace)), h, 0xFF000000);
        gui.flush();

        float p = frame.expansion();
        float x = window.left() * (1 - p), y = window.top() * (1 - p);
        float width = window.width() * (1 - p) + w * p;
        float height = window.height() * (1 - p) + h * p;
        Matrix4f pose = gui.pose().last().pose();
        RenderSystem.disableDepthTest();
        RenderSystem.disableBlend();
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        try {
            if (slide < w) quad(pose, desktop, -slide, 0, w, h, 0, 1, 1, 0, 1);
            if (!entering && nextSpace < w) quad(pose, desktop, nextSpace, 0, w, h, 0, 1, 1, 0, 1);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            if (frame.newLayout() < 1) {
                layer(pose, outgoing, !entering, w, h, x, y, width, height, 1);
            }
            if (frame.newLayout() > 0) {
                layer(pose, incoming, entering, w, h, x, y, width, height, frame.newLayout());
            }
        } finally {
            RenderSystem.setShaderColor(1, 1, 1, 1);
            RenderSystem.setShaderTexture(0, 0);
            RenderSystem.disableBlend();
            RenderSystem.enableDepthTest();
        }
        return true;
    }

    private void layer(Matrix4f pose, RenderTarget texture, boolean full, float w, float h,
                       float x, float y, float width, float height, float opacity) {
        if (full) {
            quad(pose, texture, x, y, width, height, 0, 1, 1, 0, opacity);
        } else {
            // Include the four-pixel drop shadow, clipped at the original desktop edges.
            float dx = Math.min(4, w - window.right()), dy = Math.min(4, h - window.bottom());
            quad(pose, texture, x, y, width * (1 + dx / window.width()), height * (1 + dy / window.height()),
                    window.left() / w, 1 - window.top() / h,
                    (window.right() + dx) / w, 1 - (window.bottom() + dy) / h, opacity);
        }
    }

    private static void quad(Matrix4f pose, RenderTarget texture, float x, float y, float w, float h,
                             float u0, float v0, float u1, float v1, float opacity) {
        RenderSystem.setShaderTexture(0, texture.getColorTextureId());
        RenderSystem.setShaderColor(1, 1, 1, opacity);
        var vertices = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        vertices.addVertex(pose, x, y, 0).setUv(u0, v0);
        vertices.addVertex(pose, x, y + h, 0).setUv(u0, v1);
        vertices.addVertex(pose, x + w, y + h, 0).setUv(u1, v1);
        vertices.addVertex(pose, x + w, y, 0).setUv(u1, v0);
        BufferUploader.drawWithShader(vertices.buildOrThrow());
    }

    private static void copyColor(int source, RenderTarget dest) {
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, source);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, dest.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, dest.width, dest.height, 0, 0, dest.width, dest.height,
                GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
    }

    private static void restoreBindings(int read, int draw) {
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
    }

    @Override
    public void close() {
        if (outgoing == null && desktop == null) return;
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            if (outgoing != null) outgoing.destroyBuffers();
            if (desktop != null) desktop.destroyBuffers();
        } finally {
            restoreBindings(read, draw);
            incoming = outgoing = desktop = null;
        }
    }
}
