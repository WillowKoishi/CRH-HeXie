package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.ViewportScene;
import dev.hexie.renderer.mc.ViewPassOwnership.Pass;
import dev.hexie.renderer.parse.CompiledMesh;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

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
 *   <li>Zero {@code glGetIntegerv}/{@code glIsEnabled} pipeline stalls, zero per-frame matrix/draw-item
 *       heap allocations, restores {@code glClearColor(0, 0, 0, 0)} and full Blaze3D/GL state.</li>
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

    private record SubmeshRange(
            String materialId,
            int firstVertex,
            int vertexCount,
            boolean translucent,
            boolean cutout,
            float centerX,
            float centerY,
            float centerZ
    ) {}

    private static final class VboRef extends WeakReference<CompiledMesh> {
        int vbo;

        VboRef(CompiledMesh referent, int vbo, ReferenceQueue<CompiledMesh> queue) {
            super(referent, queue);
            this.vbo = vbo;
        }
    }

    private static final class CachedMeshVbo {
        final int vbo;
        final SubmeshRange[] ranges;

        CachedMeshVbo(int vbo, SubmeshRange[] ranges) {
            this.vbo = vbo;
            this.ranges = ranges;
        }
    }

    private static final class DrawItem {
        int vbo;
        int firstVertex;
        int vertexCount;
        int texId;
        boolean cutout;
        boolean flipsWinding;
        Pose pose;
        InstanceStyle style;
        float viewZ;
    }

    // Weak identity cache for static CompiledMesh GPU VBOs with automatic GL reclamation
    private static final ReferenceQueue<CompiledMesh> STALE_MESH_QUEUE = new ReferenceQueue<>();
    private static final WeakHashMap<CompiledMesh, CachedMeshVbo> STATIC_VBO_CACHE = new WeakHashMap<>(64);
    private static final Set<VboRef> LIVE_VBO_REFS = Collections.newSetFromMap(new IdentityHashMap<>());

    // Static scratch matrices & buffers (zero per-frame heap allocation)
    private static final Matrix4f SCRATCH_PROJ = new Matrix4f();
    private static final Matrix4f SCRATCH_VIEW = new Matrix4f();
    private static final Matrix4f SCRATCH_VIEW_PROJ = new Matrix4f();
    private static final Matrix4f SCRATCH_MODEL = new Matrix4f();
    private static final Matrix4f SCRATCH_MV = new Matrix4f();
    private static final Matrix3f SCRATCH_NORMAL = new Matrix3f();
    private static final float[] SCRATCH_VIEW_PROJ16 = new float[16];
    private static final float[] SCRATCH_MODEL16 = new float[16];
    private static final float[] SCRATCH_MAT9 = new float[9];
    private static final float[] SCRATCH_NORM9 = new float[9];

    private static DrawItem[] opaquePool = new DrawItem[128];
    private static DrawItem[] translucentPool = new DrawItem[64];
    private static int opaqueCount;
    private static int translucentCount;

    static {
        for (int i = 0; i < opaquePool.length; i++) opaquePool[i] = new DrawItem();
        for (int i = 0; i < translucentPool.length; i++) translucentPool[i] = new DrawItem();
    }

    // Reusable CPU staging array & native upload buffer for deformed parts and static VBO builds
    private static float[] streamScratch = new float[4096];
    private static int streamScratchCount;
    private static ByteBuffer uploadBuf;
    private static FloatBuffer uploadFloats;

    // Lazy GL resources
    private static boolean initFailed;
    private static int program;
    private static int vao;
    private static int streamVbo;
    private static int streamVboCapacityBytes;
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

        try {
            BufferUploader.reset();
            GlStateManager._viewport(vx, vy, vw, vh);
            GlStateManager._enableScissorTest();
            GlStateManager._scissorBox(sx, sy, sw, sh);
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

            renderSceneMeshesAndGizmos(scene, SCRATCH_VIEW, SCRATCH_PROJ,
                    target.frameBufferId, vx, vy, vw, vh, sx, sy, sw, sh, (float) guiScale);
        } finally {
            GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, target.frameBufferId);
            GlStateManager._viewport(vx, vy, vw, vh);
            GlStateManager._enableScissorTest();
            GlStateManager._scissorBox(sx, sy, sw, sh);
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
                    -1, 0, 0, fbW, fbH, 0, 0, fbW, fbH, guiScale);
        } finally {
            restoreCommonState();
        }
    }

    private static void renderSceneMeshesAndGizmos(ViewportScene scene, Matrix4f view, Matrix4f projection,
                                                   int mainFboId,
                                                   int vx, int vy, int viewportW, int viewportH,
                                                   int sx, int sy, int sw, int sh, float pixelScale) {
        drainStaleVbos();
        StandardGeometry.pumpImageUpdates();

        List<ViewportScene.Part> parts = scene.parts();
        if (!parts.isEmpty() && ensureResources()) {
            Minecraft mc = Minecraft.getInstance();
            TextureManager texManager = mc.getTextureManager();
            boolean forceNoCull = scene.lighting() == ViewportScene.LightingPreset.MC_GUI;

            boolean hasFadedLayer = false;
            if (mainFboId >= 0) {
                for (int i = 0, sz = parts.size(); i < sz; i++) {
                    ViewportScene.Part p = parts.get(i);
                    if (p.layerId() != 0L && p.style().isTranslucentTint()) {
                        hasFadedLayer = true;
                        break;
                    }
                }
            }

            SCRATCH_VIEW_PROJ.set(projection).mul(view);
            SCRATCH_VIEW_PROJ.get(SCRATCH_VIEW_PROJ16);
            // Standard OpenGL RH-eye -> LH-NDC has det(proj * view) < 0; positive det indicates an extra reflection
            // (e.g. mirrored off-hand held-item matrix in renderWithMatrices).
            boolean vpFlipsWinding = SCRATCH_VIEW_PROJ.determinant() > 0.0f;
            int lightingMode = lightingModeIndex(scene.lighting());

            if (hasFadedLayer && ensureBayerResources(viewportW, viewportH)) {
                List<ViewportScene.Part> directParts = new ArrayList<>(parts.size());
                Map<Long, List<ViewportScene.Part>> fadedLayers = new LinkedHashMap<>();
                for (int i = 0, sz = parts.size(); i < sz; i++) {
                    ViewportScene.Part p = parts.get(i);
                    if (p.layerId() != 0L && p.style().isTranslucentTint()) {
                        fadedLayers.computeIfAbsent(p.layerId(), k -> new ArrayList<>()).add(p);
                    } else {
                        directParts.add(p);
                    }
                }

                // Step A: Direct full-opacity opaque/cutout parts into main FBO (writes depth)
                if (!directParts.isEmpty()) {
                    collectPartDraws(directParts, view, texManager, false);
                    if (opaqueCount > 0) {
                        uploadStreamScratchIfNeeded();
                        executeOpaquePass(lightingMode, vpFlipsWinding, forceNoCull, false);
                    }
                    // Save direct translucent count before rendering faded layers? No: re-collect translucent after,
                    // or simply keep direct translucent items by drawing faded layers BEFORE translucent pass!
                    // We clear opaquePool and re-run only translucent pass after faded layers using a snapshot list.
                }

                // Preserve direct translucent items so Step C can blend them cleanly over Bayer-composited layers
                List<DrawItem> savedDirectTranslucent = null;
                if (translucentCount > 0) {
                    savedDirectTranslucent = new ArrayList<>(translucentCount);
                    for (int i = 0; i < translucentCount; i++) {
                        DrawItem src = translucentPool[i];
                        DrawItem copy = new DrawItem();
                        copy.vbo = src.vbo;
                        copy.firstVertex = src.firstVertex;
                        copy.vertexCount = src.vertexCount;
                        copy.texId = src.texId;
                        copy.cutout = src.cutout;
                        copy.flipsWinding = src.flipsWinding;
                        copy.pose = src.pose;
                        copy.style = src.style;
                        copy.viewZ = src.viewZ;
                        savedDirectTranslucent.add(copy);
                    }
                }
                clearPoolRefs();

                // Step B: Render each faded layer solid into scratch FBO and 4x4 Bayer screen-door composite onto main FBO
                for (List<ViewportScene.Part> layerParts : fadedLayers.values()) {
                    if (layerParts.isEmpty()) continue;
                    int layerTint = layerParts.get(0).style().argbTint();
                    float layerOpacity = ((layerTint >>> 24) & 0xFF) / 255.0f;
                    if (layerOpacity <= 0.001f) continue;

                    collectPartDraws(layerParts, view, texManager, true);
                    if (opaqueCount == 0 && translucentCount == 0) {
                        clearPoolRefs();
                        continue;
                    }
                    uploadStreamScratchIfNeeded();

                    GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, sdFbo);
                    GlStateManager._viewport(0, 0, viewportW, viewportH);
                    GlStateManager._disableScissorTest();
                    RenderSystem.colorMask(true, true, true, true);
                    RenderSystem.depthMask(true);
                    glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
                    glClearDepth(1.0);
                    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);

                    if (opaqueCount > 0) {
                        executeOpaquePass(lightingMode, vpFlipsWinding, forceNoCull, true);
                    }
                    if (translucentCount > 0) {
                        executeTranslucentPass(lightingMode, vpFlipsWinding, forceNoCull, true);
                    }
                    clearPoolRefs();

                    // Composite scratch FBO onto main FBO using 4x4 Bayer screen-door dithering + depth write
                    GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, mainFboId);
                    GlStateManager._viewport(vx, vy, viewportW, viewportH);
                    GlStateManager._enableScissorTest();
                    GlStateManager._scissorBox(sx, sy, sw, sh);
                    compositeBayerScratch(layerOpacity);
                }

                // Step C: Direct full-opacity translucent parts (e.g. focused carriage windows) blended over everything
                if (savedDirectTranslucent != null && !savedDirectTranslucent.isEmpty()) {
                    for (int i = 0, sz = savedDirectTranslucent.size(); i < sz; i++) {
                        DrawItem d = savedDirectTranslucent.get(i);
                        addTranslucentDraw(d.vbo, d.firstVertex, d.vertexCount, d.texId,
                                d.cutout, d.flipsWinding, d.pose, d.style, d.viewZ);
                    }
                    executeTranslucentPass(lightingMode, vpFlipsWinding, forceNoCull, false);
                    clearPoolRefs();
                }
            } else {
                collectPartDraws(parts, view, texManager, false);
                if (opaqueCount > 0 || translucentCount > 0) {
                    uploadStreamScratchIfNeeded();
                    if (opaqueCount > 0) {
                        executeOpaquePass(lightingMode, vpFlipsWinding, forceNoCull, false);
                    }
                    if (translucentCount > 0) {
                        executeTranslucentPass(lightingMode, vpFlipsWinding, forceNoCull, false);
                    }
                    clearPoolRefs();
                }
            }
        }

        // Pass 3: Inline Channel E gizmos rendered in exact same viewport/scissor & depth buffer
        if (!scene.gizmos().isEmpty()) {
            GizmoOverlayRenderer.renderViewport(scene.gizmos(), view, projection, viewportW, viewportH, pixelScale);
        }
    }

    private static void collectPartDraws(List<ViewportScene.Part> parts, Matrix4f view, TextureManager texManager,
                                         boolean ignoreTintAlpha) {
        opaqueCount = 0;
        translucentCount = 0;
        streamScratchCount = 0;

        // Track contiguous group-shared deformed vertex buffers for multi-part deformed slicing
        List<Vec> lastDeformRef = null;
        int lastDeformCursor = 0;

        for (int i = 0, sz = parts.size(); i < sz; i++) {
            ViewportScene.Part part = parts.get(i);
            CompiledMesh mesh = part.mesh();
            if (mesh == null || mesh.isEmpty()) continue;

            Pose pose = part.worldPose();
            InstanceStyle style = part.style();
            boolean flipsWinding = pose.flipsWinding();
            boolean styleTranslucent = !ignoreTintAlpha && style.isTranslucentTint();
            boolean hasDeform = part.hasDeformation();

            int deformBase = -1;
            if (hasDeform) {
                List<Vec> defVerts = part.deformedVertices();
                int needed = mesh.triangles().size() * 3;
                if (part.deformedVertexOffset() > 0) {
                    deformBase = part.deformedVertexOffset();
                    lastDeformRef = null;
                    lastDeformCursor = 0;
                } else if (defVerts.size() == needed) {
                    deformBase = 0;
                    lastDeformRef = null;
                    lastDeformCursor = 0;
                } else if (defVerts.size() > needed) {
                    if (defVerts == lastDeformRef) {
                        deformBase = lastDeformCursor;
                    } else {
                        lastDeformRef = defVerts;
                        deformBase = 0;
                    }
                    lastDeformCursor = deformBase + needed;
                }
                if (deformBase < 0 || deformBase + needed > defVerts.size()) {
                    hasDeform = false; // bounds mismatch -> graceful fallback to cached static VBO
                }
            } else {
                lastDeformRef = null;
                lastDeformCursor = 0;
            }

            if (hasDeform) {
                appendDeformedPartDraws(part, mesh, pose, style, flipsWinding, styleTranslucent,
                        deformBase, view, texManager);
            } else {
                CachedMeshVbo cached = getOrUploadStaticMesh(mesh);
                if (cached == null || cached.ranges.length == 0) continue;
                boolean mvReady = false;
                for (int r = 0; r < cached.ranges.length; r++) {
                    SubmeshRange range = cached.ranges[r];
                    boolean tr = range.translucent || styleTranslucent;
                    int texId = resolveTexId(texManager, range.materialId, range.cutout, tr);
                    if (tr) {
                        if (!mvReady) {
                            writePoseModelMatrix(pose, SCRATCH_MODEL);
                            SCRATCH_MV.set(view).mul(SCRATCH_MODEL);
                            mvReady = true;
                        }
                        float viewZ = SCRATCH_MV.m02() * range.centerX
                                + SCRATCH_MV.m12() * range.centerY
                                + SCRATCH_MV.m22() * range.centerZ
                                + SCRATCH_MV.m32();
                        addTranslucentDraw(cached.vbo, range.firstVertex, range.vertexCount,
                                texId, range.cutout, flipsWinding, pose, style, viewZ);
                    } else {
                        addOpaqueDraw(cached.vbo, range.firstVertex, range.vertexCount,
                                texId, range.cutout, flipsWinding, pose, style);
                    }
                }
            }
        }
    }

    private static void uploadStreamScratchIfNeeded() {
        if (streamScratchCount <= 0) return;
        int streamBytes = streamScratchCount * Float.BYTES;
        ensureUploadBuffer(streamBytes);
        uploadFloats.clear();
        uploadFloats.put(streamScratch, 0, streamScratchCount);
        uploadBuf.position(0).limit(streamBytes);
        if (streamBytes > streamVboCapacityBytes) {
            streamVboCapacityBytes = Math.max(streamBytes, streamVboCapacityBytes * 2);
            if (streamVboCapacityBytes < 65536) streamVboCapacityBytes = 65536;
        }
        glBindBuffer(GL_ARRAY_BUFFER, streamVbo);
        glBufferData(GL_ARRAY_BUFFER, streamVboCapacityBytes, GL_STREAM_DRAW);
        glBufferSubData(GL_ARRAY_BUFFER, 0L, uploadBuf);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
    }

    private static void executeOpaquePass(int lightingMode, boolean vpFlipsWinding,
                                          boolean forceNoCull, boolean forceOpaqueAlpha) {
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
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();

        int lastVbo = 0;
        int lastTexId = -1;
        boolean cullEnabled = !forceNoCull;
        boolean cwFront = false;
        if (cullEnabled) RenderSystem.enableCull();
        else RenderSystem.disableCull();
        glFrontFace(GL_CCW);

        for (int i = 0; i < opaqueCount; i++) {
            DrawItem item = opaquePool[i];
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

    private static void executeTranslucentPass(int lightingMode, boolean vpFlipsWinding,
                                               boolean forceNoCull, boolean forceOpaqueAlpha) {
        sortTranslucentBackToFront();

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
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.blendEquation(GL_FUNC_ADD);
        RenderSystem.blendFuncSeparate(
                GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA,
                GL_ONE, GL_ONE_MINUS_SRC_ALPHA);

        int lastVbo = 0;
        int lastTexId = -1;
        boolean cullEnabled = !forceNoCull;
        boolean cwFront = false;
        if (cullEnabled) RenderSystem.enableCull();
        else RenderSystem.disableCull();
        glFrontFace(GL_CCW);

        for (int i = 0; i < translucentCount; i++) {
            DrawItem item = translucentPool[i];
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

    private static void appendDeformedPartDraws(ViewportScene.Part part, CompiledMesh mesh,
                                                Pose pose, InstanceStyle style,
                                                boolean flipsWinding, boolean styleTranslucent,
                                                int deformBase, Matrix4f view, TextureManager texManager) {
        List<CompiledMesh.Tri> tris = mesh.triangles();
        List<Vec> defVerts = part.deformedVertices();
        List<Vec> defNorms = part.deformedNormals();
        boolean hasNorms = defNorms.size() >= deformBase + tris.size() * 3;
        List<CompiledMesh.Submesh> subs = mesh.submeshes();
        boolean mvReady = false;

        boolean emptySubs = subs.isEmpty();
        int idx = 0;
        int limit = emptySubs ? tris.size() : subs.size();
        while (idx < limit) {
            String mat;
            int start, end;
            boolean tr;
            if (emptySubs) {
                start = idx;
                CompiledMesh.Tri first = tris.get(start);
                mat = CompiledMesh.normalizeMaterialId(first.materialId());
                boolean baseTr = CompiledMesh.normalizeTranslucent(mat, first.argb(), first.translucent());
                end = start + 1;
                while (end < limit) {
                    CompiledMesh.Tri t = tris.get(end);
                    String tMat = CompiledMesh.normalizeMaterialId(t.materialId());
                    boolean tTr = CompiledMesh.normalizeTranslucent(tMat, t.argb(), t.translucent());
                    if (!mat.equals(tMat) || baseTr != tTr) break;
                    end++;
                }
                idx = end;
                tr = baseTr || styleTranslucent;
            } else {
                CompiledMesh.Submesh s = subs.get(idx++);
                start = s.start();
                end = s.end();
                if (start >= end) continue;
                mat = CompiledMesh.normalizeMaterialId(s.materialId());
                tr = CompiledMesh.normalizeTranslucent(mat, s.argb(), s.translucent()) || styleTranslucent;
            }

            boolean cutout = isCutoutMaterial(mat);
            int firstVertex = streamScratchCount / FLOATS_PER_VERTEX;
            int triCount = end - start;
            ensureStreamScratch(streamScratchCount + triCount * 3 * FLOATS_PER_VERTEX);

            float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;

            int out = streamScratchCount;
            for (int t = start; t < end; t++) {
                CompiledMesh.Tri tri = tris.get(t);
                int vi = deformBase + t * 3;
                Vec pa = defVerts.get(vi);
                Vec pb = defVerts.get(vi + 1);
                Vec pc = defVerts.get(vi + 2);

                float ax = (float) pa.x(), ay = (float) pa.y(), az = (float) pa.z();
                float bx = (float) pb.x(), by = (float) pb.y(), bz = (float) pb.z();
                float cx = (float) pc.x(), cy = (float) pc.y(), cz = (float) pc.z();

                if (tr) {
                    if (ax < minX) minX = ax; if (ax > maxX) maxX = ax;
                    if (ay < minY) minY = ay; if (ay > maxY) maxY = ay;
                    if (az < minZ) minZ = az; if (az > maxZ) maxZ = az;
                    if (bx < minX) minX = bx; if (bx > maxX) maxX = bx;
                    if (by < minY) minY = by; if (by > maxY) maxY = by;
                    if (bz < minZ) minZ = bz; if (bz > maxZ) maxZ = bz;
                    if (cx < minX) minX = cx; if (cx > maxX) maxX = cx;
                    if (cy < minY) minY = cy; if (cy > maxY) maxY = cy;
                    if (cz < minZ) minZ = cz; if (cz > maxZ) maxZ = cz;
                }

                float nax, nay, naz, nbx, nby, nbz, ncx, ncy, ncz;
                if (hasNorms) {
                    Vec na = defNorms.get(vi);
                    Vec nb = defNorms.get(vi + 1);
                    Vec nc = defNorms.get(vi + 2);
                    nax = (float) na.x(); nay = (float) na.y(); naz = (float) na.z();
                    nbx = (float) nb.x(); nby = (float) nb.y(); nbz = (float) nb.z();
                    ncx = (float) nc.x(); ncy = (float) nc.y(); ncz = (float) nc.z();
                } else {
                    float e1x = bx - ax, e1y = by - ay, e1z = bz - az;
                    float e2x = cx - ax, e2y = cy - ay, e2z = cz - az;
                    float fnx = e1y * e2z - e1z * e2y;
                    float fny = e1z * e2x - e1x * e2z;
                    float fnz = e1x * e2y - e1y * e2x;
                    float flen = (float) Math.sqrt(fnx * fnx + fny * fny + fnz * fnz);
                    if (flen > 1e-6f) {
                        float inv = 1.0f / flen;
                        fnx *= inv; fny *= inv; fnz *= inv;
                    } else {
                        fnx = 0.0f; fny = 1.0f; fnz = 0.0f;
                    }
                    nax = nbx = ncx = fnx;
                    nay = nby = ncy = fny;
                    naz = nbz = ncz = fnz;
                }

                int argb = tri.argb();
                float ca = ((argb >>> 24) & 0xFF) / 255.0f;
                float cr = ((argb >>> 16) & 0xFF) / 255.0f;
                float cg = ((argb >>> 8) & 0xFF) / 255.0f;
                float cb = (argb & 0xFF) / 255.0f;

                out = putVert(streamScratch, out, ax, ay, az, nax, nay, naz, (float) tri.a().u(), (float) tri.a().v(), cr, cg, cb, ca);
                out = putVert(streamScratch, out, bx, by, bz, nbx, nby, nbz, (float) tri.b().u(), (float) tri.b().v(), cr, cg, cb, ca);
                out = putVert(streamScratch, out, cx, cy, cz, ncx, ncy, ncz, (float) tri.c().u(), (float) tri.c().v(), cr, cg, cb, ca);
            }
            streamScratchCount = out;

            int vCount = triCount * 3;
            int texId = resolveTexId(texManager, RendererBackend.drawMaterial(mat), cutout, tr);
            if (tr) {
                if (!mvReady) {
                    writePoseModelMatrix(pose, SCRATCH_MODEL);
                    SCRATCH_MV.set(view).mul(SCRATCH_MODEL);
                    mvReady = true;
                }
                float midX = (minX + maxX) * 0.5f;
                float midY = (minY + maxY) * 0.5f;
                float midZ = (minZ + maxZ) * 0.5f;
                float viewZ = SCRATCH_MV.m02() * midX + SCRATCH_MV.m12() * midY
                        + SCRATCH_MV.m22() * midZ + SCRATCH_MV.m32();
                addTranslucentDraw(streamVbo, firstVertex, vCount, texId, cutout, flipsWinding, pose, style, viewZ);
            } else {
                addOpaqueDraw(streamVbo, firstVertex, vCount, texId, cutout, flipsWinding, pose, style);
            }
        }
    }

    private static CachedMeshVbo getOrUploadStaticMesh(CompiledMesh mesh) {
        CachedMeshVbo existing = STATIC_VBO_CACHE.get(mesh);
        if (existing != null) return existing;

        List<CompiledMesh.Tri> tris = mesh.triangles();
        if (tris.isEmpty()) return null;
        List<CompiledMesh.Submesh> subs = mesh.submeshes();

        int totalVerts = tris.size() * 3;
        int totalFloats = totalVerts * FLOATS_PER_VERTEX;
        int totalBytes = totalFloats * Float.BYTES;
        ensureUploadBuffer(totalBytes);
        uploadFloats.clear();

        List<SubmeshRange> ranges = new ArrayList<>(Math.max(1, subs.size()));
        int vertCursor = 0;

        if (!subs.isEmpty()) {
            for (int i = 0, sz = subs.size(); i < sz; i++) {
                CompiledMesh.Submesh s = subs.get(i);
                int start = s.start();
                int end = Math.min(s.end(), tris.size());
                if (start < 0 || start >= end) continue;
                String mat = CompiledMesh.normalizeMaterialId(s.materialId());
                boolean tr = CompiledMesh.normalizeTranslucent(mat, s.argb(), s.translucent());
                boolean cutout = isCutoutMaterial(mat);
                vertCursor = packSubmeshToUploadFloats(tris, start, end, mat, tr, cutout, vertCursor, ranges);
            }
        } else {
            int start = 0;
            while (start < tris.size()) {
                CompiledMesh.Tri first = tris.get(start);
                String mat = CompiledMesh.normalizeMaterialId(first.materialId());
                boolean tr = CompiledMesh.normalizeTranslucent(mat, first.argb(), first.translucent());
                boolean cutout = isCutoutMaterial(mat);
                int end = start + 1;
                while (end < tris.size()) {
                    CompiledMesh.Tri t = tris.get(end);
                    String tMat = CompiledMesh.normalizeMaterialId(t.materialId());
                    boolean tTr = CompiledMesh.normalizeTranslucent(tMat, t.argb(), t.translucent());
                    if (!mat.equals(tMat) || tr != tTr) break;
                    end++;
                }
                vertCursor = packSubmeshToUploadFloats(tris, start, end, mat, tr, cutout, vertCursor, ranges);
                start = end;
            }
        }

        if (vertCursor == 0 || ranges.isEmpty()) return null;
        int usedBytes = vertCursor * VERTEX_STRIDE_BYTES;
        uploadBuf.position(0).limit(usedBytes);

        int vbo = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, uploadBuf, GL_STATIC_DRAW);
        glBindBuffer(GL_ARRAY_BUFFER, 0);

        CachedMeshVbo built = new CachedMeshVbo(vbo, ranges.toArray(new SubmeshRange[0]));
        STATIC_VBO_CACHE.put(mesh, built);
        LIVE_VBO_REFS.add(new VboRef(mesh, vbo, STALE_MESH_QUEUE));
        return built;
    }

    private static int packSubmeshToUploadFloats(List<CompiledMesh.Tri> tris, int start, int end,
                                                 String mat, boolean translucent, boolean cutout,
                                                 int vertCursor, List<SubmeshRange> outRanges) {
        int firstVertex = vertCursor;
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;

        for (int t = start; t < end; t++) {
            CompiledMesh.Tri tri = tris.get(t);
            int argb = tri.argb();
            float ca = ((argb >>> 24) & 0xFF) / 255.0f;
            float cr = ((argb >>> 16) & 0xFF) / 255.0f;
            float cg = ((argb >>> 8) & 0xFF) / 255.0f;
            float cb = (argb & 0xFF) / 255.0f;

            for (int c = 0; c < 3; c++) {
                CompiledMesh.Vertex v = c == 0 ? tri.a() : (c == 1 ? tri.b() : tri.c());
                Vec p = v.pos();
                Vec n = v.normal();
                float px = (float) p.x(), py = (float) p.y(), pz = (float) p.z();
                if (px < minX) minX = px; if (px > maxX) maxX = px;
                if (py < minY) minY = py; if (py > maxY) maxY = py;
                if (pz < minZ) minZ = pz; if (pz > maxZ) maxZ = pz;

                uploadFloats.put(px).put(py).put(pz);
                uploadFloats.put((float) n.x()).put((float) n.y()).put((float) n.z());
                uploadFloats.put((float) v.u()).put((float) v.v());
                uploadFloats.put(cr).put(cg).put(cb).put(ca);
            }
            vertCursor += 3;
        }

        int vCount = vertCursor - firstVertex;
        if (vCount > 0) {
            outRanges.add(new SubmeshRange(
                    RendererBackend.drawMaterial(mat), firstVertex, vCount, translucent, cutout,
                    (minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f));
        }
        return vertCursor;
    }

    private static int putVert(float[] dst, int off,
                               float x, float y, float z,
                               float nx, float ny, float nz,
                               float u, float v,
                               float r, float g, float b, float a) {
        dst[off]      = x;  dst[off + 1]  = y;  dst[off + 2]  = z;
        dst[off + 3]  = nx; dst[off + 4]  = ny; dst[off + 5]  = nz;
        dst[off + 6]  = u;  dst[off + 7]  = v;
        dst[off + 8]  = r;  dst[off + 9]  = g;  dst[off + 10] = b; dst[off + 11] = a;
        return off + FLOATS_PER_VERTEX;
    }

    private static void uploadDrawUniforms(DrawItem item, boolean forceOpaqueAlpha) {
        writePoseMatrices(item.pose, SCRATCH_MODEL, SCRATCH_NORMAL);
        SCRATCH_MODEL.get(SCRATCH_MODEL16);
        SCRATCH_NORMAL.get(SCRATCH_NORM9);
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

    private static void writePoseMatrices(Pose pose, Matrix4f outModel, Matrix3f outNormal) {
        writePoseModelMatrix(pose, outModel);
        pose.writeNormal3x3(SCRATCH_NORM9);
        outNormal.set(
                SCRATCH_NORM9[0], SCRATCH_NORM9[1], SCRATCH_NORM9[2],
                SCRATCH_NORM9[3], SCRATCH_NORM9[4], SCRATCH_NORM9[5],
                SCRATCH_NORM9[6], SCRATCH_NORM9[7], SCRATCH_NORM9[8]);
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

    private static boolean isCutoutMaterial(String material) {
        return "cutout".equals(material) || material.endsWith(":cutout");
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

    private static void addOpaqueDraw(int vbo, int first, int count, int texId,
                                      boolean cutout, boolean flipsWinding, Pose pose, InstanceStyle style) {
        if (opaqueCount >= opaquePool.length) {
            int oldLen = opaquePool.length;
            opaquePool = Arrays.copyOf(opaquePool, oldLen * 2);
            for (int i = oldLen; i < opaquePool.length; i++) opaquePool[i] = new DrawItem();
        }
        DrawItem d = opaquePool[opaqueCount++];
        d.vbo = vbo;
        d.firstVertex = first;
        d.vertexCount = count;
        d.texId = texId;
        d.cutout = cutout;
        d.flipsWinding = flipsWinding;
        d.pose = pose;
        d.style = style;
        d.viewZ = 0.0f;
    }

    private static void addTranslucentDraw(int vbo, int first, int count, int texId,
                                           boolean cutout, boolean flipsWinding,
                                           Pose pose, InstanceStyle style, float viewZ) {
        if (translucentCount >= translucentPool.length) {
            int oldLen = translucentPool.length;
            translucentPool = Arrays.copyOf(translucentPool, oldLen * 2);
            for (int i = oldLen; i < translucentPool.length; i++) translucentPool[i] = new DrawItem();
        }
        DrawItem d = translucentPool[translucentCount++];
        d.vbo = vbo;
        d.firstVertex = first;
        d.vertexCount = count;
        d.texId = texId;
        d.cutout = cutout;
        d.flipsWinding = flipsWinding;
        d.pose = pose;
        d.style = style;
        d.viewZ = viewZ;
    }

    /** In-place zero-alloc insertion sort by ascending view-space Z (most negative = farthest = back-to-front). */
    private static void sortTranslucentBackToFront() {
        for (int i = 1; i < translucentCount; i++) {
            DrawItem key = translucentPool[i];
            float keyZ = key.viewZ;
            int j = i - 1;
            while (j >= 0 && translucentPool[j].viewZ > keyZ) {
                translucentPool[j + 1] = translucentPool[j];
                j--;
            }
            translucentPool[j + 1] = key;
        }
    }

    private static void clearPoolRefs() {
        for (int i = 0; i < opaqueCount; i++) {
            opaquePool[i].pose = null;
            opaquePool[i].style = null;
        }
        for (int i = 0; i < translucentCount; i++) {
            translucentPool[i].pose = null;
            translucentPool[i].style = null;
        }
        opaqueCount = 0;
        translucentCount = 0;
    }

    private static void bindVboAttribs(int vbo) {
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, VERTEX_STRIDE_BYTES, 0L);
        glVertexAttribPointer(1, 3, GL_FLOAT, false, VERTEX_STRIDE_BYTES, 3L * Float.BYTES);
        glVertexAttribPointer(2, 2, GL_FLOAT, false, VERTEX_STRIDE_BYTES, 6L * Float.BYTES);
        glVertexAttribPointer(3, 4, GL_FLOAT, false, VERTEX_STRIDE_BYTES, 8L * Float.BYTES);
    }

    private static void ensureStreamScratch(int minFloats) {
        if (streamScratch.length >= minFloats) return;
        streamScratch = Arrays.copyOf(streamScratch, Math.max(minFloats, streamScratch.length * 2));
    }

    private static void ensureUploadBuffer(int minBytes) {
        if (uploadBuf != null && uploadBuf.capacity() >= minBytes) return;
        int cap = Math.max(minBytes, uploadBuf == null ? 65536 : uploadBuf.capacity() * 2);
        if (uploadBuf != null) {
            MemoryUtil.memFree(uploadBuf);
        }
        uploadBuf = MemoryUtil.memAlloc(cap);
        uploadFloats = uploadBuf.asFloatBuffer();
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
        clearPoolRefs();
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

    private static boolean ensureBayerResources(int w, int h) {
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
        if (sdFbo == 0 || sdWidth != w || sdHeight != h) {
            destroyScratchFbo();
            sdFbo = glGenFramebuffers();
            sdColorTex = glGenTextures();
            sdDepthTex = glGenTextures();

            GlStateManager._activeTexture(GL_TEXTURE0);
            GlStateManager._bindTexture(sdColorTex);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

            GlStateManager._bindTexture(sdDepthTex);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, w, h, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, (ByteBuffer) null);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_MODE, GL_NONE);
            GlStateManager._bindTexture(0);

            int prevFbo = Minecraft.getInstance().getMainRenderTarget().frameBufferId;
            GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, sdFbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, sdColorTex, 0);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, sdDepthTex, 0);
            int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            GlStateManager._glBindFramebuffer(GL_FRAMEBUFFER, prevFbo);
            if (status != GL_FRAMEBUFFER_COMPLETE) {
                destroyScratchFbo();
                bayerInitFailed = true;
                return false;
            }
            sdWidth = w;
            sdHeight = h;
        }
        return true;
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
        STATIC_VBO_CACHE.clear();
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
        if (uploadBuf != null) {
            MemoryUtil.memFree(uploadBuf);
            uploadBuf = null;
            uploadFloats = null;
        }
        streamScratch = new float[4096];
        streamScratchCount = 0;
        clearPoolRefs();
        locViewProj = locModel = locNormalMat = locTint = locUvRect = locTex = -1;
        locEmissive = locCutoutThreshold = locLightingMode = locLightOverride = -1;
        initFailed = false;
    }
}
