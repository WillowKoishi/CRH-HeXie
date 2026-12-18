package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.RenderSettings;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL;

import static com.mojang.blaze3d.vertex.VertexFormatElement.*;
import static org.lwjgl.opengl.GL43C.*;

/** One vertex layout for ordinary opaque chunks. The section still owns its VBO,
 * index data, draw call and lifetime. No copies of chunk geometry are retained. */
public final class SectionVertexArray implements AutoCloseable {
    private static final int STRIDE = 32;
    private int array;
    private boolean enabled;
    private boolean used;

    static boolean standardLayout(VertexFormat format) {
        return format.getVertexSize() == STRIDE
                && format.getElements().equals(List.of(POSITION, COLOR, UV0, UV2, NORMAL))
                && format.getOffset(POSITION) == 0 && format.getOffset(COLOR) == 12
                && format.getOffset(UV0) == 16 && format.getOffset(UV2) == 24
                && format.getOffset(NORMAL) == 28;
    }

    public void begin(LevelRenderer renderer, RenderType layer) {
        enabled = false;
        if (layer != RenderType.solid() && layer != RenderType.cutout() && layer != RenderType.cutoutMipped()) return;
        if (renderer != Minecraft.getInstance().levelRenderer || ClientRenderState.demo == null
                || ClientRenderState.engine().route().tier() != RenderSettings.Tier.BASIC) return;
        var shader = RenderSystem.getShader();
        if (shader == null || shader.getClass() != ShaderInstance.class
                || shader.getVertexFormat() != DefaultVertexFormat.BLOCK) return;
        var caps = GL.getCapabilities();
        enabled = (caps.OpenGL43 || caps.GL_ARB_vertex_attrib_binding) && standardLayout(DefaultVertexFormat.BLOCK);
    }

    public boolean enabled() { return enabled; }

    public void bind(int vertexBuffer, RenderSystem.AutoStorageIndexBuffer indices, int count) {
        // Match VertexBuffer.bind(), even when the preceding draw used a different layout.
        BufferUploader.invalidate();
        if (array == 0) {
            array = glGenVertexArrays();
            GlStateManager._glBindVertexArray(array);
            for (int i = 0; i < 5; i++) {
                glEnableVertexAttribArray(i);
                glVertexAttribBinding(i, 0);
            }
            glVertexAttribFormat(0, 3, GL_FLOAT, false, 0);
            glVertexAttribFormat(1, 4, GL_UNSIGNED_BYTE, true, 12);
            glVertexAttribFormat(2, 2, GL_FLOAT, false, 16);
            glVertexAttribIFormat(3, 2, GL_SHORT, 24);
            glVertexAttribFormat(4, 3, GL_BYTE, true, 28);
        } else {
            GlStateManager._glBindVertexArray(array);
        }
        glBindVertexBuffer(0, vertexBuffer, 0L, STRIDE);
        indices.bind(count);
        used = true;
    }

    /** Vanilla unbinds immediately afterwards. Do not keep the last section alive. */
    public void end() {
        enabled = false;
        if (!used) return;
        GlStateManager._glBindVertexArray(array);
        glBindVertexBuffer(0, 0, 0L, STRIDE);
        GlStateManager._glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
        used = false;
    }

    @Override public void close() {
        if (array != 0) glDeleteVertexArrays(array);
        array = 0;
        enabled = used = false;
    }
}
