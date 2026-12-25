package dev.hexie.renderer.iris;

import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;

import static org.lwjgl.opengl.GL43C.*;

/** One decision per GL context, shared by Iris shader generation and instanced draws. */
public final class IrisInstancing {
    private static GLCapabilities checked;
    private static int lightUnit = -1;

    private IrisInstancing() {}

    /** A negative result keeps the original Iris shaders and selects the ordinary draw path. */
    public static int lightUnit() {
        if (!RenderSystem.isOnRenderThread()) return -1;
        var caps = GL.getCapabilities();
        if (caps != checked) {
            lightUnit = select(caps);
            checked = caps;
        }
        return lightUnit;
    }

    private static int select(GLCapabilities caps) {
        if (!caps.OpenGL43 || !caps.GL_ARB_explicit_attrib_location || !caps.GL_ARB_shading_language_420pack
                || !caps.GL_ARB_shader_image_load_store || !caps.GL_ARB_shader_storage_buffer_object
                || glGetInteger(GL_MAX_VERTEX_ATTRIBS) < 16
                || glGetInteger(GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS) < 1
                || glGetInteger(GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) <= IrisInstancedPatcher.STYLE_SSBO_BINDING) {
            return -1;
        }
        // Iris 1.8 allocates units [0, GL_MAX_TEXTURE_IMAGE_UNITS). The vertex sampler can use the next one.
        int unit = glGetInteger(GL_MAX_TEXTURE_IMAGE_UNITS);
        return unit > 0 && unit < glGetInteger(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) ? unit : -1;
    }
}
