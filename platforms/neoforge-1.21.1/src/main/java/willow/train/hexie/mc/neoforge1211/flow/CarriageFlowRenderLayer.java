package willow.train.hexie.mc.neoforge1211.flow;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Preserve native materials/formats, then apply screen-door fading to the completed image. */
public final class CarriageFlowRenderLayer implements AutoCloseable {
    private record Batch(RenderType type, VertexBuffer buffer) {}
    private final List<Batch> batches = new ArrayList<>();
    private static RenderTarget target;
    private static int surfaceWidth, surfaceHeight;

    /** Reuse only fully consumed builders during one selection. No material or vertex
     * data is kept alive by the pool after the selection completes or is cancelled. */
    static final class Staging implements AutoCloseable {
        private final Map<RenderType, ByteBufferBuilder> free = new IdentityHashMap<>();

        ByteBufferBuilder borrow(RenderType type) {
            var bytes = free.remove(type);
            return bytes == null ? new ByteBufferBuilder(8192) : bytes;
        }

        void recycle(RenderType type, ByteBufferBuilder bytes, int length) {
            // Keep at most four large streams. Never pool a failed or incomplete upload.
            if (length >= 128 * 1024 && length <= 2 * 1024 * 1024
                    && free.size() < 4 && free.putIfAbsent(type, bytes) == null) return;
            bytes.close();
        }

        @Override public void close() {
            free.values().forEach(ByteBufferBuilder::close);
            free.clear();
        }
    }

    /** Owns native staging memory until upload or cancellation. No GL binding spans frames. */
    static final class Capture implements MultiBufferSource, AutoCloseable {
        private final Map<RenderType, ByteBufferBuilder> memory = new HashMap<>();
        private final Map<RenderType, BufferBuilder> builders = new LinkedHashMap<>();

        private final Staging staging;

        Capture() { this(null); }

        Capture(Staging staging) { this.staging = staging; }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            return builders.computeIfAbsent(type, key -> {
                var bytes = staging == null ? new ByteBufferBuilder(8192) : staging.borrow(key);
                memory.put(key, bytes);
                return new BufferBuilder(bytes, key.mode(), key.format());
            });
        }

        CarriageFlowRenderLayer upload() {
            var result = new CarriageFlowRenderLayer();
            try {
                for (var entry : builders.entrySet()) {
                    MeshData mesh = entry.getValue().build();
                    if (mesh == null) continue;
                    VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
                    result.batches.add(new Batch(entry.getKey(), buffer));
                    buffer.bind();
                    int length = mesh.vertexBuffer().remaining();
                    buffer.upload(mesh); // closes the MeshData, returning the builder to its start
                    var bytes = memory.remove(entry.getKey());
                    if (staging != null) staging.recycle(entry.getKey(), bytes, length);
                    else bytes.close();
                }
                return result;
            } catch (RuntimeException | Error e) {
                result.close();
                throw e;
            } finally {
                VertexBuffer.unbind();
            }
        }

        @Override public void close() {
            memory.values().forEach(ByteBufferBuilder::close);
            memory.clear();
            builders.clear();
        }
    }

    public static CarriageFlowRenderLayer capture(Consumer<MultiBufferSource> render) {
        try (var capture = new Capture()) {
            render.accept(capture);
            return capture.upload();
        }
    }

    /** Route a single model pass into independently visible native batches, allocating on first use. */
    public static <K> Map<K, CarriageFlowRenderLayer> captureGroups(
            Consumer<Function<K, MultiBufferSource>> render) {
        var captures = new LinkedHashMap<K, Capture>();
        var layers = new LinkedHashMap<K, CarriageFlowRenderLayer>();
        try {
            render.accept(key -> captures.computeIfAbsent(key, ignored -> new Capture()));
            captures.forEach((key, capture) -> layers.put(key, capture.upload()));
            return layers;
        } catch (RuntimeException | Error failure) {
            layers.values().forEach(CarriageFlowRenderLayer::close);
            throw failure;
        } finally {
            captures.values().forEach(Capture::close);
        }
    }

    boolean isEmpty() {
        return batches.isEmpty();
    }

    public void drawNative(Matrix4f transform) {
        for (Batch batch : batches) {
            batch.type.setupRenderState();
            try {
                // GUI previews must not be redirected to Fabulous world render targets.
                target.bindWrite(false);
                RenderSystem.disableCull();
                ShaderInstance shader = RenderSystem.getShader();
                if (shader.getUniform("ChunkOffset") != null) shader.getUniform("ChunkOffset").set(0f, 0f, 0f);
                batch.buffer.bind();
                batch.buffer.drawWithShader(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(transform),
                        RenderSystem.getProjectionMatrix(), shader);
            } finally {
                VertexBuffer.unbind();
                batch.type.clearRenderState();
            }
        }
    }

    public static void composite(float opacity, Runnable draw) {
        if (opacity <= .001f || CarriageFlowPreview.shader == null) return;
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = mc.getMainRenderTarget();
        int previous = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        // A clipped GUI only needs one texel per visible pixel. Keep the projection and
        // pixel centers unchanged. Draw the dithered composite at the original screen origin.
        int left = 0, bottom = 0, width = main.width, height = main.height;
        if (scissor && viewport[0] == 0 && viewport[1] == 0
                && viewport[2] == main.width && viewport[3] == main.height) {
            int[] clip = new int[4];
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, clip);
            left = Math.max(0, clip[0]);
            bottom = Math.max(0, clip[1]);
            width = Math.min(main.width, clip[0] + clip[2]) - left;
            height = Math.min(main.height, clip[1] + clip[3]) - bottom;
            if (width <= 0 || height <= 0) return;
        }
        float fogStart = RenderSystem.getShaderFogStart(), fogEnd = RenderSystem.getShaderFogEnd();
        float[] color = RenderSystem.getShaderColor().clone();
        try {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            // The miniature strip and main preview alternate every frame. Reuse the larger
            // allocation until the display changes to avoid a resize on every switch.
            if (target != null && surfaceWidth == main.width && surfaceHeight == main.height) {
                width = Math.max(width, target.width);
                height = Math.max(height, target.height);
            }
            surfaceWidth = main.width;
            surfaceHeight = main.height;
            if (target == null) target = new TextureTarget(width, height, true, Minecraft.ON_OSX);
            else if (target.width != width || target.height != height)
                target.resize(width, height, Minecraft.ON_OSX);
            target.setClearColor(0, 0, 0, 0);
            RenderSystem.depthMask(true);
            RenderSystem.colorMask(true, true, true, true);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(false);
            RenderSystem.viewport(viewport[0] - left, viewport[1] - bottom, viewport[2], viewport[3]);
            RenderSystem.setShaderColor(1, 1, 1, 1);
            RenderSystem.setShaderFogStart(Float.MAX_VALUE);
            RenderSystem.setShaderFogEnd(Float.MAX_VALUE);
            draw.run();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previous);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            if (width == main.width && height == main.height && left == 0 && bottom == 0)
                RenderSystem.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            else RenderSystem.viewport(left, bottom, width, height);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            RenderSystem.disableBlend();
            RenderSystem.setShader(() -> CarriageFlowPreview.shader);
            RenderSystem.setShaderTexture(0, target.getColorTextureId());
            RenderSystem.setShaderTexture(1, target.getDepthTextureId());
            RenderSystem.setShaderColor(1, 1, 1, opacity);
            try (ByteBufferBuilder bytes = new ByteBufferBuilder(256)) {
                BufferBuilder quad = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
                quad.addVertex(-1, -1, 0).setUv(0, 0);
                quad.addVertex(1, -1, 0).setUv(1, 0);
                quad.addVertex(1, 1, 0).setUv(1, 1);
                quad.addVertex(-1, 1, 0).setUv(0, 1);
                BufferUploader.drawWithShader(quad.buildOrThrow());
            }
        } finally {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previous);
            RenderSystem.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST); else GL11.glDisable(GL11.GL_SCISSOR_TEST);
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            RenderSystem.setShaderColor(color[0], color[1], color[2], color[3]);
            RenderSystem.enableCull();
            RenderSystem.disableDepthTest();
        }
    }

    static void releaseTarget() {
        if (target != null) { target.destroyBuffers(); target = null; }
    }

    @Override public void close() {
        batches.forEach(batch -> batch.buffer.close());
        batches.clear();
    }
}
