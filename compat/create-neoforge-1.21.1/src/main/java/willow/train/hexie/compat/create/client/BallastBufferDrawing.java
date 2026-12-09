package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

/** Helper for drawing standalone vanilla vertex buffers with translated model-view matrices. */
final class BallastBufferDrawing {
    private BallastBufferDrawing() {}

    static Matrix4f modelView(Matrix4f view, double x, double y, double z) {
        return new Matrix4f(view).translate((float) x, (float) y, (float) z);
    }

    static void drawBuffer(VertexBuffer buffer, Matrix4f modelView, Matrix4f projection) {
        var layer = RenderType.cutoutMipped();
        layer.setupRenderState();
        try {
            buffer.bind();
            var shader = RenderSystem.getShader();
            if (shader != null && shader.CHUNK_OFFSET != null) {
                shader.CHUNK_OFFSET.set(0f, 0f, 0f);
            }
            if (shader != null) {
                buffer.drawWithShader(modelView, projection, shader);
            }
        } finally {
            VertexBuffer.unbind();
            layer.clearRenderState();
        }
    }
}
