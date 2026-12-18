package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL21C;

/** NativeImage uploads change the active binding and pixel unpack parameters. */
public final class TextureUploadState implements AutoCloseable {
    private final int active = GlStateManager._getActiveTexture();
    private final int texture;
    private final int pbo = GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING);
    private final int rowLength = GL11C.glGetInteger(GL11C.GL_UNPACK_ROW_LENGTH);
    private final int skipPixels = GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_PIXELS);
    private final int skipRows = GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_ROWS);
    private final int alignment = GL11C.glGetInteger(GL11C.GL_UNPACK_ALIGNMENT);

    public TextureUploadState() {
        RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
        texture = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        if (pbo != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
    }

    @Override
    public void close() {
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, rowLength);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, skipPixels);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, skipRows);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, alignment);
        if (pbo != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, pbo);
        RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
        RenderSystem.bindTexture(texture);
        RenderSystem.activeTexture(active);
    }
}
