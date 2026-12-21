package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL;
import static org.lwjgl.opengl.GL33C.*;

/** Preserve both the driver's unpack settings and Minecraft's cached texture bindings. */
public final class TextureUploadState implements AutoCloseable {
    private final int active = GlStateManager._getActiveTexture();
    private final int texture;
    private final Unpack unpack = pixels();

    public TextureUploadState() {
        RenderSystem.activeTexture(GL_TEXTURE0);
        texture = glGetInteger(GL_TEXTURE_BINDING_2D);
    }

    @Override
    public void close() {
        unpack.close();
        RenderSystem.activeTexture(GL_TEXTURE0);
        RenderSystem.bindTexture(texture);
        RenderSystem.activeTexture(active);
    }

    /** 2D DSA uploads never need to change the active unit or its bound texture. */
    static Unpack pixels() {
        return new Unpack(0, 0);
    }

    static Unpack volume(int texture, int pbo) {
        return new Unpack(texture, pbo);
    }

    static final class Unpack implements AutoCloseable {
        private final int pbo = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        private final int rowLength = glGetInteger(GL_UNPACK_ROW_LENGTH);
        private final int skipPixels = glGetInteger(GL_UNPACK_SKIP_PIXELS);
        private final int skipRows = glGetInteger(GL_UNPACK_SKIP_ROWS);
        private final int alignment = glGetInteger(GL_UNPACK_ALIGNMENT);
        private final int swap = glGetInteger(GL_UNPACK_SWAP_BYTES);
        private final int imageHeight, skipImages, binding3d;
        private final boolean bufferChanged;

        private Unpack(int volume, int buffer) {
            bufferChanged = pbo != buffer;
            if (bufferChanged) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, buffer);
            if (rowLength != 0) glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
            if (skipPixels != 0) glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
            if (skipRows != 0) glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
            if (swap != 0) glPixelStorei(GL_UNPACK_SWAP_BYTES, 0);
            int stride = volume == 0 ? 4 : 1;
            if (alignment != stride) glPixelStorei(GL_UNPACK_ALIGNMENT, stride);
            if (volume == 0) {
                binding3d = imageHeight = skipImages = -1;
                return;
            }
            imageHeight = glGetInteger(GL_UNPACK_IMAGE_HEIGHT);
            skipImages = glGetInteger(GL_UNPACK_SKIP_IMAGES);
            if (imageHeight != 0) glPixelStorei(GL_UNPACK_IMAGE_HEIGHT, 0);
            if (skipImages != 0) glPixelStorei(GL_UNPACK_SKIP_IMAGES, 0);
            binding3d = GL.getCapabilities().OpenGL45 ? -1 : glGetInteger(GL_TEXTURE_BINDING_3D);
            if (binding3d != -1) glBindTexture(GL_TEXTURE_3D, volume);
        }

        @Override
        public void close() {
            // NativeImage can change the row parameters even when they were initially zero.
            glPixelStorei(GL_UNPACK_ROW_LENGTH, rowLength);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, skipPixels);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, skipRows);
            glPixelStorei(GL_UNPACK_ALIGNMENT, alignment);
            if (swap != 0) glPixelStorei(GL_UNPACK_SWAP_BYTES, swap);
            if (imageHeight > 0) glPixelStorei(GL_UNPACK_IMAGE_HEIGHT, imageHeight);
            if (skipImages > 0) glPixelStorei(GL_UNPACK_SKIP_IMAGES, skipImages);
            if (binding3d != -1) glBindTexture(GL_TEXTURE_3D, binding3d);
            if (bufferChanged) glBindBuffer(GL_PIXEL_UNPACK_BUFFER, pbo);
        }
    }
}
