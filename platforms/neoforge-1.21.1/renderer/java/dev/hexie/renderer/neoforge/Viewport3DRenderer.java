package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.ViewportScene;
import dev.hexie.renderer.mc.ViewPassOwnership.Pass;
import dev.hexie.renderer.neoforge.ViewportDraws.Item;
import dev.hexie.renderer.neoforge.ViewportDraws.Layer;
import dev.hexie.renderer.neoforge.ViewportVertices.Run;
import dev.hexie.renderer.parse.CompiledMesh;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

import static org.lwjgl.opengl.GL33C.*;

/**
 * Channel D — Core-Profile-compliant GPU 3D viewport &amp; held-item renderer.
 *
 * <ul>
 *   <li>Caches static {@link CompiledMesh} instances directly as immutable GPU VBOs (keyed by mesh identity
 *       with {@link ReferenceQueue} VRAM reclamation), transforming vertices/normals on GPU via
 *       {@code u_Model}, {@code u_NormalMat}, {@code u_Tint}, and {@code u_UvRect}.</li>
 *   <li>Streams ONLY dynamically deformed parts into a dedicated orphaned {@code GL_STREAM_DRAW} VBO,
 *       with exact multi-part deformed vertex slicing (honoring explicit offsets and contiguous group buffers).</li>
 *   <li>Supports mirrored poses via {@code glFrontFace(GL_CW)}, {@code :cutout} double-sided no-cull,
 *       and back-to-front view-space depth sorting for translucent submeshes.</li>
 *   <li>Reuses matrices and draw items. Only attachment allocation needs to save pixel-unpack state.</li>
 *   <li>Shader-binary-only {@link #prewarm()} with zero VAO/VBO allocation during startup.</li>
 * </ul>
 */
public final class Viewport3DRenderer {
    private static final String PROGRAM_NAME = "hexie_viewport3d_v2";
    private static final String BAYER_PROGRAM_NAME = "hexie_viewport3d_bayer_v1";
    private static final ResourceLocation WHITE_TEX = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final int FLOATS_PER_VERTEX = 12; // pos(3) + normal(3) + uv(2) + color(4)
    private static final int VERTEX_STRIDE_BYTES = FLOATS_PER_VERTEX * Float.BYTES;

    private static final String VERTEX_SHADER = """
            #version 330 core
            layout(location = 0) in vec3 a_Pos;
            layout(location = 1) in vec3 a_Normal;
            layout(location = 2) in vec2 a_Uv;
            layout(location = 3) in vec4 a_Color;

            uniform mat4 u_ViewProj;
            uniform mat4 u_Model;
            uniform mat3 u_NormalMat;
            uniform vec4 u_Tint;
            uniform vec4 u_UvRect;

            out vec3 v_Normal;
            out vec2 v_Uv;
            out vec4 v_Color;

            void main() {
                vec4 worldPos = u_Model * vec4(a_Pos, 1.0);
                gl_Position = u_ViewProj * worldPos;
                vec3 n = u_NormalMat * a_Normal;
                float nLen = length(n);
                v_Normal = nLen > 1e-6 ? (n / nLen) : vec3(0.0, 1.0, 0.0);
                v_Uv = a_Uv * u_UvRect.zw + u_UvRect.xy;
                v_Color = a_Color * u_Tint;
            }
            """;

    private static final String FRAGMENT_SHADER = """
            #version 330 core
            in vec3 v_Normal;
            in vec2 v_Uv;
            in vec4 v_Color;

            uniform sampler2D u_Tex;
            uniform float u_Emissive;
            uniform float u_CutoutThreshold;
            uniform int u_LightingMode;
            uniform vec2 u_LightOverride;

            out vec4 fragColor;

            void main() {
                vec4 tex = texture(u_Tex, v_Uv);
                vec4 base = tex * v_Color;
                if (u_CutoutThreshold >= 0.0 && base.a < u_CutoutThreshold) {
                    discard;
                }
                if (base.a <= 0.003) {
                    discard;
                }
                vec3 n = normalize(v_Normal);
                if (!gl_FrontFacing) n = -n;
                vec3 shade;
                if (u_LightingMode == 3) {
                    shade = vec3(1.0);
                } else if (u_LightingMode == 4) {
                    vec3 n2 = n * n;
                    float yShade = n.y >= 0.0 ? 1.0 : 0.5;
                    shade = vec3(n2.y * yShade + n2.z * 0.8 + n2.x * 0.6);
                } else if (u_LightingMode == 1) {
                    vec3 keyDir = normalize(vec3(0.45, 0.85, 0.35));
                    float ndl = max(dot(n, keyDir), 0.0);
                    float hemi = n.y * 0.5 + 0.5;
                    vec3 ambient = mix(vec3(0.42, 0.44, 0.48), vec3(0.68, 0.74, 0.82), hemi);
                    shade = ambient + vec3(0.50, 0.49, 0.46) * ndl;
                } else if (u_LightingMode == 2) {
                    vec3 keyDir = normalize(vec3(0.30, 0.75, 0.55));
                    float ndl = max(dot(n, keyDir), 0.0);
                    float hemi = n.y * 0.5 + 0.5;
                    vec3 ambient = mix(vec3(0.16, 0.19, 0.26), vec3(0.26, 0.31, 0.40), hemi);
                    shade = ambient + vec3(0.46, 0.42, 0.36) * ndl;
                } else {
                    vec3 keyDir = normalize(vec3(0.40, 0.82, 0.42));
                    vec3 fillDir = normalize(vec3(-0.60, 0.35, -0.55));
                    float key = max(dot(n, keyDir), 0.0);
                    float fill = max(dot(n, fillDir), 0.0);
                    float hemi = n.y * 0.5 + 0.5;
                    vec3 ambient = mix(vec3(0.38, 0.40, 0.44), vec3(0.58, 0.61, 0.66), hemi);
                    shade = ambient + vec3(0.46, 0.45, 0.43) * key + vec3(0.16, 0.18, 0.22) * fill;
                }
                if (u_LightOverride.x >= 0.0 || u_LightOverride.y >= 0.0) {
                    float ov = max(max(u_LightOverride.x, u_LightOverride.y), 0.0);
                    shade = mix(shade, vec3(1.0), clamp(ov, 0.0, 1.0));
                }
                shade = mix(shade, vec3(1.0), clamp(u_Emissive, 0.0, 1.0));
                fragColor = vec4(base.rgb * shade, base.a);
            }
            """;

    private static final String BAYER_VERTEX_SHADER = """
            #version 330 core
            out vec2 v_Uv;
            void main() {
                vec2 pos = vec2((gl_VertexID == 1) ? 3.0 : -1.0, (gl_VertexID == 2) ? 3.0 : -1.0);
                gl_Position = vec4(pos, 0.0, 1.0);
                v_Uv = pos * 0.5 + 0.5;
            }
            """;

    private static final String BAYER_FRAGMENT_SHADER = """
            #version 330 core
            uniform sampler2D u_ColorTex;
            uniform sampler2D u_DepthTex;
            uniform float u_Opacity;
            in vec2 v_Uv;
            out vec4 fragColor;
            const int bayer[16] = int[16](0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5);
            void main() {
                vec4 texel = texture(u_ColorTex, v_Uv);
                if (texel.a < 0.01) discard;
                ivec2 p = ivec2(gl_FragCoord.xy) & 3;
                float threshold = (float(bayer[p.y * 4 + p.x]) + 0.5) / 16.0;
                if (u_Opacity * texel.a <= threshold) discard;
                fragColor = vec4(texel.rgb / max(texel.a, 0.01), 1.0);
                gl_FragDepth = texture(u_DepthTex, v_Uv).r;
            }
            """;

    private static final class VboRef extends WeakReference<CompiledMesh> {
        int vbo;

        VboRef(CompiledMesh referent, int vbo, ReferenceQueue<CompiledMesh> queue) {
            super(referent, queue);
            this.vbo = vbo;
        }
    }

    // A weak key must never be retained by its cached value, including for streamed meshes.
    private static final class CachedMesh {
        final Run[] runs;
        int vbo;
        float[] centers;

        CachedMesh(CompiledMesh mesh) {
            runs = ViewportVertices.runs(mesh);
        }

        void upload(ViewportScene.Part part) {
            if (vbo != 0) return;
            STATIC.clear();
            centers = new float[runs.length * 3];
            int i = 0;
            for (Run run : runs) {
                STATIC.append(run, part, -1);
                centers[i++] = STATIC.centerX();
                centers[i++] = STATIC.centerY();
                centers[i++] = STATIC.centerZ();
            }
            int buffer = glGenBuffers();
            try {
                glBindBuffer(GL_ARRAY_BUFFER, buffer);
                glBufferData(GL_ARRAY_BUFFER, STATIC.forUpload(), GL_STATIC_DRAW);
                LIVE_VBO_REFS.add(new VboRef(part.mesh(), buffer, STALE_MESH_QUEUE));
                vbo = buffer;
            } finally {
                glBindBuffer(GL_ARRAY_BUFFER, 0);
                if (vbo == 0) glDeleteBuffers(buffer);
            }
        }
    }

    private static final ViewportDraws DRAWS = new ViewportDraws();
    private static final ViewportVertices STATIC = new ViewportVertices();
    private static final ViewportVertices STREAM = new ViewportVertices();
    private static final WeakHashMap<CompiledMesh, CachedMesh> MESHES = new WeakHashMap<>(64);
    private static final ReferenceQueue<CompiledMesh> STALE_MESH_QUEUE = new ReferenceQueue<>();
    private static final Set<VboRef> LIVE_VBO_REFS = Collections.newSetFromMap(new IdentityHashMap<>());

    // Static scratch matrices & buffers (zero per-frame heap allocation)
    private static final Matrix4f SCRATCH_PROJ = new Matrix4f();
    private static final Matrix4f SCRATCH_VIEW = new Matrix4f();
    private static final Matrix4f SCRATCH_VIEW_PROJ = new Matrix4f();
    private static final Matrix4f SCRATCH_MODEL = new Matrix4f();
    private static final Matrix4f SCRATCH_MV = new Matrix4f();
    private static final float[] SCRATCH_VIEW_PROJ16 = new float[16];
    private static final float[] SCRATCH_MODEL16 = new float[16];
    private static final float[] SCRATCH_MAT9 = new float[9];
    private static final float[] SCRATCH_NORM9 = new float[9];

    // Lazy GL resources
    private static boolean initFailed;
    private static int program;
    private static int vao;
    private static int streamVbo;
    private static long streamVboCapacityBytes;
    private static int locViewProj = -1;
    private static int locModel = -1;
    private static int locNormalMat = -1;
    private static int locTint = -1;
    private static int locUvRect = -1;
    private static int locTex = -1;
    private static int locEmissive = -1;
    private static int locCutoutThreshold = -1;
    private static int locLightingMode = -1;
    private static int locLightOverride = -1;

    // Lazy GL resources for 4x4 Bayer screen-door FBO compositing (verbatim parity with carriage_preview.fsh)
    private static boolean bayerInitFailed;
    private static int bayerProgram;
    private static int bayerVao;
    private static int locBayerColorTex = -1;
    private static int locBayerDepthTex = -1;
    private static int locBayerOpacity = -1;
    private static int sdFbo;
    private static int sdColorTex;
    private static int sdDepthTex;
    private static int sdWidth;
    private static int sdHeight;

    private Viewport3DRenderer() {}

    /**
     * Startup shader-binary prewarm ONLY: compiles and persists the viewport shader binary via
     * {@link ShaderBinaryCache} without creating VAOs, VBOs, or staging buffers.
     */
    public static void prewarm() {
        if (!ShaderBinaryCache.isBinaryCacheSupported()) return;
        ShaderBinaryCache.prewarmVertexFragment(PROGRAM_NAME, VERTEX_SHADER, FRAGMENT_SHADER);
        ShaderBinaryCache.prewarmVertexFragment(BAYER_PROGRAM_NAME, BAYER_VERTEX_SHADER, BAYER_FRAGMENT_SHADER);
    }

    /** Renders a {@link ViewportScene} inside a GUI screen rectangle {@code (screenX, screenY, width, height)}. */
    public static void renderGuiViewport(ViewportScene scene, int screenX, int screenY, int width, int height) {
        if (scene == null || width <= 0 || height <= 0) return;
        if (scene.parts().isEmpty() && scene.gizmos().isEmpty()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || !RenderSystem.isOnRenderThread()) return;
        RenderTarget target = mc.getMainRenderTarget();
        if (target == null || target.width <= 0 || target.height <= 0) return;

        int fbW = target.width;
        int fbH = target.height;
        double guiScale = Math.max(1.0, mc.getWindow().getGuiScale());

        int vx = (int) Math.round(screenX * guiScale);
        int vw = Math.max(1, (int) Math.round(width * guiScale));
        int vh = Math.max(1, (int) Math.round(height * guiScale));
        int vy = fbH - (int) Math.round((screenY + height) * guiScale);

        int sx = Math.max(0, vx);
        int sy = Math.max(0, vy);
        int sx1 = Math.min(fbW, vx + vw);
        int sy1 = Math.min(fbH, vy + vh);
        int sw = sx1 - sx;
        int sh = sy1 - sy;
        if (sw <= 0 || sh <= 0) return;

        float aspect = (float) width / (float) height;
        float far = Math.max(128.0f, scene.cameraDistance() * 12.0f);
        if (scene.isOrthographic()) {
            float halfH = scene.orthoHalfHeight();
            float halfW = halfH * aspect;
            SCRATCH_PROJ.identity().ortho(-halfW, halfW, -halfH, halfH, -far, far);
        } else {
            SCRATCH_PROJ.identity().perspective((float) Math.toRadians(scene.fovDeg()), aspect, 0.05f, far);
        }

        // Exact view matrix matching ModelWorkbenchOverlay.computeView & FreePaint3DViewportV3.computeOrthoLookAt
        SCRATCH_VIEW.identity()
                .translate(0.0f, 0.0f, -scene.cameraDistance())
                .rotateX((float) Math.toRadians(scene.pitchDeg()))
                .rotateY((float) Math.toRadians(scene.yawDeg()))
                .translate((float) -scene.lookAt().x(), (float) -scene.lookAt().y(), (float) -scene.lookAt().z());

        int bg = scene.backgroundArgb();
        int bgA = (bg >>> 24) & 0xFF;
        var viewport = new Viewport(target.frameBufferId, vx, vy, vw, vh, sx, sy, sw, sh);

        try {
            BufferUploader.reset();
            viewport.bind();
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(true);
            glClearDepth(1.0);
            if (bgA > 0) {
                glClearColor(
                        ((bg >>> 16) & 0xFF) / 255.0f,
                        ((bg >>> 8) & 0xFF) / 255.0f,
                        (bg & 0xFF) / 255.0f,
                        bgA / 255.0f);
                glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
                glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
            } else {
                glClear(GL_DEPTH_BUFFER_BIT);
            }
            renderSceneMeshesAndGizmos(scene, SCRATCH_VIEW, SCRATCH_PROJ, viewport, (float) guiScale);
        } finally {
            viewport.bind();
            // Clear private 3D viewport depth inside scissor so subsequent 2D GUI widgets/tooltips are never occluded
            RenderSystem.depthMask(true);
            glClearDepth(1.0);
            glClear(GL_DEPTH_BUFFER_BIT);
            if (bgA > 0) {
                glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
            }
            restoreCommonState();
            GlStateManager._disableScissorTest();
            GlStateManager._viewport(0, 0, fbW, fbH);
        }
    }

    /**
     * Renders a {@link ViewportScene} directly into the active framebuffer/viewport using caller-supplied
     * {@code modelView} and {@code projection} matrices (e.g. held-item &amp; GUI slot rendering).
     */
    public static void renderWithMatrices(ViewportScene scene, Matrix4f modelView, Matrix4f projection) {
        if (scene == null || modelView == null || projection == null) return;
        if (scene.parts().isEmpty() && scene.gizmos().isEmpty()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || !RenderSystem.isOnRenderThread()) return;
        RenderTarget target = mc.getMainRenderTarget();
        int fbW = target != null && target.width > 0 ? target.width : Math.max(1, mc.getWindow().getWidth());
        int fbH = target != null && target.height > 0 ? target.height : Math.max(1, mc.getWindow().getHeight());
        float guiScale = (float) Math.max(1.0, mc.getWindow().getGuiScale());

        try {
            BufferUploader.reset();
            renderSceneMeshesAndGizmos(scene, modelView, projection,
                    new Viewport(-1, 0, 0, fbW, fbH, 0, 0, fbW, fbH), guiScale);
        } finally {
            restoreCommonState();
        }
    }

    private record Viewport(int fbo, int x, int y, int width, int height,
                            int clipX, int clipY, int clipWidth, int clipHeight) {
        void bind() {
            GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            GlStateManager._viewport(x, y, width, height);
            GlStateManager._enableScissorTest();
            GlStateManager._scissorBox(clipX, clipY, clipWidth, clipHeight);
        }

        boolean supportsDither(List<ViewportScene.Part> parts) {
            if (fbo < 0) return false;
            for (var part : parts) {
                if (part.layerId() != 0L && part.style().isTranslucentTint()) {
                    return ensureBayerResources(fbo, width, height);
                }
            }
            return false;
        }
    }

    private static void renderSceneMeshesAndGizmos(ViewportScene scene, Matrix4f view, Matrix4f projection,
                                                   Viewport viewport, float pixelScale) {
        drainStaleVbos();
        StandardGeometry.pumpImageUpdates();
        if (!scene.parts().isEmpty() && ensureResources()) {
            SCRATCH_VIEW_PROJ.set(projection).mul(view).get(SCRATCH_VIEW_PROJ16);
            collectPartDraws(scene.parts(), view, viewport.supportsDither(scene.parts()));
            uploadStream();

            // The final glass pass can still reference streamed vertices from the first part.
            // Keep the entire scene in the same buffer until every layer has been composited.
            var pass = new MeshPass(lightingModeIndex(scene.lighting()), SCRATCH_VIEW_PROJ.determinant() > 0,
                    scene.lighting() == ViewportScene.LightingPreset.MC_GUI);
            pass.opaque(DRAWS.direct);
            for (int i = 0; i < DRAWS.fadeCount(); i++) {
                Layer layer = DRAWS.faded(i);
                beginScratch(viewport.width, viewport.height);
                try {
                    pass.opaque(layer);
                    pass.glass(layer);
                } finally {
                    viewport.bind();
                }
                compositeBayerScratch(layer.opacity);
            }
            pass.glass(DRAWS.direct);
        }
        if (!scene.gizmos().isEmpty()) {
            GizmoOverlayRenderer.renderViewport(scene.gizmos(), view, projection,
                    viewport.width, viewport.height, pixelScale);
        }
    }

    private static void beginScratch(int width, int height) {
        GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, sdFbo);
        GlStateManager._viewport(0, 0, width, height);
        GlStateManager._disableScissorTest();
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.depthMask(true);
        glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
        glClearDepth(1.0);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    }

    private static void collectPartDraws(List<ViewportScene.Part> parts, Matrix4f view, boolean dither) {
        TextureManager textures = Minecraft.getInstance().getTextureManager();
        var slices = new ViewportVertices.Slices();
        for (var part : parts) {
            if (part.mesh().isEmpty()) continue;
            int base = slices.offset(part);
            Layer layer = DRAWS.layer(part, dither);
            if (layer == null) continue;
            CachedMesh mesh = MESHES.computeIfAbsent(part.mesh(), CachedMesh::new);
            if (mesh.runs.length == 0) continue;
            collectMesh(mesh, part, base, view, layer, textures);
        }
    }

    private static void collectMesh(CachedMesh mesh, ViewportScene.Part part, int base,
                                    Matrix4f view, Layer layer, TextureManager textures) {
        boolean streamed = base >= 0;
        if (!streamed) mesh.upload(part);
        boolean tinted = layer == DRAWS.direct && part.style().isTranslucentTint();
        boolean haveView = false;
        int first = streamed ? STREAM.vertexCount() : 0;
        for (int i = 0; i < mesh.runs.length; ++i) {
            Run run = mesh.runs[i];
            if (streamed) STREAM.append(run, part, base);
            boolean glass = tinted || run.translucent();
            float depth = 0;
            if (glass) {
                if (!haveView) {
                    writePoseModelMatrix(part.worldPose(), SCRATCH_MODEL);
                    SCRATCH_MV.set(view).mul(SCRATCH_MODEL);
                    haveView = true;
                }
                int c = i * 3;
                depth = SCRATCH_MV.m02() * (streamed ? STREAM.centerX() : mesh.centers[c])
                        + SCRATCH_MV.m12() * (streamed ? STREAM.centerY() : mesh.centers[c + 1])
                        + SCRATCH_MV.m22() * (streamed ? STREAM.centerZ() : mesh.centers[c + 2])
                        + SCRATCH_MV.m32();
            }
            int texture = resolveTexId(textures, run.material(), run.cutout(), glass);
            DRAWS.add(layer, part, glass, texture, run.cutout(),
                    streamed ? streamVbo : mesh.vbo, first, run.vertices(), depth);
            first += run.vertices();
        }
    }

    private static void uploadStream() {
        if (STREAM.vertexCount() == 0) return;
        FloatBuffer vertices = STREAM.forUpload();
        long size = (long) vertices.remaining() * Float.BYTES;
        if (size > streamVboCapacityBytes) {
            streamVboCapacityBytes = Math.max(size, streamVboCapacityBytes * 2);
        }
        glBindBuffer(GL_ARRAY_BUFFER, streamVbo);
        glBufferData(GL_ARRAY_BUFFER, streamVboCapacityBytes, GL_STREAM_DRAW);
        glBufferSubData(GL_ARRAY_BUFFER, 0L, vertices);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
    }

    private record MeshPass(int lightingMode, boolean vpFlipsWinding, boolean forceNoCull) {
        void opaque(Layer layer) {
            if (layer.opaque.isEmpty()) return;
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            draw(layer.opaque, layer != DRAWS.direct);
        }

        void glass(Layer layer) {
            if (layer.translucent.isEmpty()) return;
            layer.sortGlass();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.blendEquation(GL_FUNC_ADD);
            RenderSystem.blendFuncSeparate(
                    GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA,
                    GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            draw(layer.translucent, layer != DRAWS.direct);
        }

        private void draw(List<Item> items, boolean forceOpaqueAlpha) {
            GlStateManager._glUseProgram(program);
            glUniformMatrix4fv(locViewProj, false, SCRATCH_VIEW_PROJ16);
            glUniform1i(locTex, 0);
            glUniform1i(locLightingMode, lightingMode);
            GlStateManager._glBindVertexArray(vao);
            GlStateManager._activeTexture(GL_TEXTURE0);
            glBindSampler(0, 0);

            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL_LEQUAL);

            int lastVbo = 0;
            int lastTexId = -1;
            boolean cullEnabled = !forceNoCull;
            boolean cwFront = false;
            if (cullEnabled) RenderSystem.enableCull();
            else RenderSystem.disableCull();
            glFrontFace(GL_CCW);

            for (int i = 0; i < items.size(); i++) {
                Item item = items.get(i);
                boolean wantCull = !forceNoCull && !item.cutout;
                if (wantCull != cullEnabled) {
                    if (wantCull) RenderSystem.enableCull();
                    else RenderSystem.disableCull();
                    cullEnabled = wantCull;
                }
                boolean wantCw = item.flipsWinding ^ vpFlipsWinding;
                if (wantCw != cwFront) {
                    glFrontFace(wantCw ? GL_CW : GL_CCW);
                    cwFront = wantCw;
                }
                if (item.texId != lastTexId) {
                    GlStateManager._bindTexture(item.texId);
                    lastTexId = item.texId;
                }
                if (item.vbo != lastVbo) {
                    bindVboAttribs(item.vbo);
                    lastVbo = item.vbo;
                }
                uploadDrawUniforms(item, forceOpaqueAlpha);
                glDrawArrays(GL_TRIANGLES, item.firstVertex, item.vertexCount);
            }

            if (cwFront) {
                glFrontFace(GL_CCW);
            }
        }
    }

    private static void compositeBayerScratch(float opacity) {
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.disableBlend();

        GlStateManager._glUseProgram(bayerProgram);
        glUniform1i(locBayerColorTex, 0);
        glUniform1i(locBayerDepthTex, 1);
        glUniform1f(locBayerOpacity, opacity);

        GlStateManager._activeTexture(GL_TEXTURE0);
        glBindSampler(0, 0);
        GlStateManager._bindTexture(sdColorTex);
        GlStateManager._activeTexture(GL_TEXTURE1);
        glBindSampler(1, 0);
        GlStateManager._bindTexture(sdDepthTex);

        GlStateManager._glBindVertexArray(bayerVao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        GlStateManager._glBindVertexArray(0);

        GlStateManager._activeTexture(GL_TEXTURE1);
        GlStateManager._bindTexture(0);
        GlStateManager._activeTexture(GL_TEXTURE0);
        GlStateManager._bindTexture(0);
    }

    private static void uploadDrawUniforms(Item item, boolean forceOpaqueAlpha) {
        writePoseModelMatrix(item.pose, SCRATCH_MODEL);
        SCRATCH_MODEL.get(SCRATCH_MODEL16);
        item.pose.writeNormal3x3(SCRATCH_NORM9);
        glUniformMatrix4fv(locModel, false, SCRATCH_MODEL16);
        glUniformMatrix3fv(locNormalMat, false, SCRATCH_NORM9);

        InstanceStyle st = item.style;
        int tint = st.argbTint();
        glUniform4f(locTint,
                ((tint >>> 16) & 0xFF) / 255.0f,
                ((tint >>> 8) & 0xFF) / 255.0f,
                (tint & 0xFF) / 255.0f,
                forceOpaqueAlpha ? 1.0f : (((tint >>> 24) & 0xFF) / 255.0f));
        glUniform4f(locUvRect, st.uvOffU(), st.uvOffV(), st.uvScaleU(), st.uvScaleV());
        glUniform1f(locEmissive, st.emissive());
        float cutoutThresh = item.cutout
                ? st.effectiveCutoutThreshold()
                : (st.hasCutoutOverride() ? st.cutoutAlphaThreshold() : -1.0f);
        glUniform1f(locCutoutThreshold, cutoutThresh);
        float blkOv = st.blockLightOverride() >= 0 ? (st.blockLightOverride() / 15.0f) : -1.0f;
        float skyOv = st.skyLightOverride() >= 0 ? (st.skyLightOverride() / 15.0f) : -1.0f;
        glUniform2f(locLightOverride, blkOv, skyOv);
    }

    private static void writePoseModelMatrix(Pose pose, Matrix4f outModel) {
        pose.writeLinear3x3(SCRATCH_MAT9);
        Vec t = pose.translation();
        outModel.set(
                SCRATCH_MAT9[0], SCRATCH_MAT9[1], SCRATCH_MAT9[2], 0.0f,
                SCRATCH_MAT9[3], SCRATCH_MAT9[4], SCRATCH_MAT9[5], 0.0f,
                SCRATCH_MAT9[6], SCRATCH_MAT9[7], SCRATCH_MAT9[8], 0.0f,
                (float) t.x(),   (float) t.y(),   (float) t.z(),   1.0f);
    }

    private static int resolveTexId(TextureManager tm, String material, boolean cutout, boolean translucent) {
        ResourceLocation loc;
        if (StandardGeometry.isParametricWindowMaterial(material)) {
            loc = WHITE_TEX;
        } else {
            Pass pass = translucent ? Pass.TRANSLUCENT : (cutout ? Pass.CUTOUT : Pass.SOLID);
            loc = StandardGeometry.resolveTexture(material, pass);
        }
        return tm.getTexture(loc).getId();
    }

    private static int lightingModeIndex(ViewportScene.LightingPreset preset) {
        return switch (preset) {
            case STUDIO_SOFT -> 0;
            case DAYLIGHT -> 1;
            case NIGHT_CAB -> 2;
            case FLAT_UI -> 3;
            case MC_GUI -> 4;
        };
    }

    private static void bindVboAttribs(int vbo) {
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, VERTEX_STRIDE_BYTES, 0L);
        glVertexAttribPointer(1, 3, GL_FLOAT, false, VERTEX_STRIDE_BYTES, 3L * Float.BYTES);
        glVertexAttribPointer(2, 2, GL_FLOAT, false, VERTEX_STRIDE_BYTES, 6L * Float.BYTES);
        glVertexAttribPointer(3, 4, GL_FLOAT, false, VERTEX_STRIDE_BYTES, 8L * Float.BYTES);
    }

    private static void drainStaleVbos() {
        VboRef ref;
        while ((ref = (VboRef) STALE_MESH_QUEUE.poll()) != null) {
            LIVE_VBO_REFS.remove(ref);
            if (ref.vbo != 0) {
                glDeleteBuffers(ref.vbo);
                ref.vbo = 0;
            }
        }
    }

    private static void restoreCommonState() {
        STREAM.clear();
        DRAWS.clear();
        glFrontFace(GL_CCW);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        GlStateManager._glBindVertexArray(0);
        GlStateManager._glUseProgram(0);
        GlStateManager._activeTexture(GL_TEXTURE0);
        GlStateManager._bindTexture(0);
        glBindSampler(0, 0);
        BufferUploader.reset();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL_LEQUAL);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.colorMask(true, true, true, true);
    }

    private static boolean ensureResources() {
        if (program != 0 && vao != 0 && streamVbo != 0) return true;
        if (initFailed) return false;
        int p = ShaderBinaryCache.linkVertexFragment(PROGRAM_NAME, VERTEX_SHADER, FRAGMENT_SHADER);
        if (p == 0) {
            initFailed = true;
            return false;
        }
        program = p;
        locViewProj = glGetUniformLocation(p, "u_ViewProj");
        locModel = glGetUniformLocation(p, "u_Model");
        locNormalMat = glGetUniformLocation(p, "u_NormalMat");
        locTint = glGetUniformLocation(p, "u_Tint");
        locUvRect = glGetUniformLocation(p, "u_UvRect");
        locTex = glGetUniformLocation(p, "u_Tex");
        locEmissive = glGetUniformLocation(p, "u_Emissive");
        locCutoutThreshold = glGetUniformLocation(p, "u_CutoutThreshold");
        locLightingMode = glGetUniformLocation(p, "u_LightingMode");
        locLightOverride = glGetUniformLocation(p, "u_LightOverride");

        vao = glGenVertexArrays();
        streamVbo = glGenBuffers();
        streamVboCapacityBytes = 65536;

        GlStateManager._glBindVertexArray(vao);
        glEnableVertexAttribArray(0);
        glEnableVertexAttribArray(1);
        glEnableVertexAttribArray(2);
        glEnableVertexAttribArray(3);
        glBindBuffer(GL_ARRAY_BUFFER, streamVbo);
        glBufferData(GL_ARRAY_BUFFER, streamVboCapacityBytes, GL_STREAM_DRAW);
        bindVboAttribs(streamVbo);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        GlStateManager._glBindVertexArray(0);
        return true;
    }

    private static boolean ensureBayerResources(int mainFbo, int w, int h) {
        if (w <= 0 || h <= 0) return false;
        if (bayerInitFailed) return false;
        if (bayerProgram == 0) {
            int p = ShaderBinaryCache.linkVertexFragment(BAYER_PROGRAM_NAME, BAYER_VERTEX_SHADER, BAYER_FRAGMENT_SHADER);
            if (p == 0) {
                bayerInitFailed = true;
                return false;
            }
            bayerProgram = p;
            locBayerColorTex = glGetUniformLocation(p, "u_ColorTex");
            locBayerDepthTex = glGetUniformLocation(p, "u_DepthTex");
            locBayerOpacity = glGetUniformLocation(p, "u_Opacity");
            bayerVao = glGenVertexArrays();
        }
        if (sdFbo != 0 && sdWidth == w && sdHeight == h) return true;
        destroyScratchFbo();
        // With a PBO bound, GL treats a null texture pointer as an offset into that buffer.
        boolean complete = false;
        try (var ignored = new TextureUploadState()) {
            sdFbo = glGenFramebuffers();
            sdColorTex = glGenTextures();
            sdDepthTex = glGenTextures();
            allocateTexture(sdColorTex, w, h, GL_RGBA8, GL_RGBA, GL_UNSIGNED_BYTE);
            allocateTexture(sdDepthTex, w, h, GL_DEPTH_COMPONENT24, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_MODE, GL_NONE);
            GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, sdFbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, sdColorTex, 0);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, sdDepthTex, 0);
            complete = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
        } finally {
            GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, mainFbo);
            if (!complete) destroyScratchFbo();
        }
        if (!complete) {
            bayerInitFailed = true;
            return false;
        }
        sdWidth = w;
        sdHeight = h;
        return true;
    }

    private static void allocateTexture(int id, int width, int height, int format, int channels, int type) {
        GlStateManager._bindTexture(id);
        glTexImage2D(GL_TEXTURE_2D, 0, format, width, height, 0, channels, type, (ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    }

    private static void destroyScratchFbo() {
        if (sdFbo != 0) {
            glDeleteFramebuffers(sdFbo);
            sdFbo = 0;
        }
        if (sdColorTex != 0) {
            glDeleteTextures(sdColorTex);
            sdColorTex = 0;
        }
        if (sdDepthTex != 0) {
            glDeleteTextures(sdDepthTex);
            sdDepthTex = 0;
        }
        sdWidth = 0;
        sdHeight = 0;
    }

    static void dispose() {
        destroyScratchFbo();
        if (bayerProgram != 0) {
            glDeleteProgram(bayerProgram);
            bayerProgram = 0;
        }
        if (bayerVao != 0) {
            glDeleteVertexArrays(bayerVao);
            bayerVao = 0;
        }
        locBayerColorTex = locBayerDepthTex = locBayerOpacity = -1;
        bayerInitFailed = false;
        drainStaleVbos();
        for (VboRef ref : LIVE_VBO_REFS) {
            if (ref.vbo != 0) {
                glDeleteBuffers(ref.vbo);
                ref.vbo = 0;
            }
        }
        LIVE_VBO_REFS.clear();
        MESHES.clear();
        if (program != 0) {
            glDeleteProgram(program);
            program = 0;
        }
        if (vao != 0) {
            glDeleteVertexArrays(vao);
            vao = 0;
        }
        if (streamVbo != 0) {
            glDeleteBuffers(streamVbo);
            streamVbo = 0;
        }
        streamVboCapacityBytes = 0;
        STATIC.close();
        STREAM.close();
        DRAWS.clear();
        locViewProj = locModel = locNormalMat = locTint = locUvRect = locTex = -1;
        locEmissive = locCutoutThreshold = locLightingMode = locLightOverride = -1;
        initFailed = false;
    }
}
