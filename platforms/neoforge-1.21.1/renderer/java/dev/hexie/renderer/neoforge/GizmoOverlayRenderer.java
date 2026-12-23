package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import dev.hexie.renderer.GizmoOverlay;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ShaderBinaryCache;
import dev.hexie.renderer.Vec;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

import static org.lwjgl.opengl.GL33C.*;

/**
 * Channel E — Core-Profile-compliant GPU 3D gizmo &amp; wireframe overlay renderer.
 *
 * <ul>
 *   <li>Single O(N) pass over all overlays &amp; primitives into 4 batched streams
 *       ({@code depthTris}, {@code depthLines}, {@code xrayTris}, {@code xrayLines}).</li>
 *   <li>Strict OpenGL 3.3+ Core Profile compliance: always binds {@code glLineWidth(1.0f)};
 *       lines wider than 1px are expanded into camera-facing quad strips with perspective near-plane clipping.</li>
 *   <li>Zero per-frame heap allocation: static scratch {@link Matrix4f}/{@link Matrix3f} and primitive arrays,
 *       cached native upload {@link ByteBuffer}/{@link FloatBuffer}, and orphaned {@code GL_STREAM_DRAW} VBO.</li>
 *   <li>Zero {@code glGetIntegerv}/{@code glIsEnabled} pipeline stalls; full Blaze3D/GL state restoration.</li>
 *   <li>Shader-binary-only {@link #prewarm()} with zero VAO/VBO allocation during startup.</li>
 * </ul>
 */
public final class GizmoOverlayRenderer {
    private static final String PROGRAM_NAME = "hexie_gizmo_overlay";
    private static final int FLOATS_PER_VERTEX = 7; // x, y, z, r, g, b, a
    private static final int VERTEX_STRIDE_BYTES = FLOATS_PER_VERTEX * Float.BYTES;
    private static final float THICK_LINE_THRESHOLD = 1.05f;
    private static final float PERSPECTIVE_NEAR_CLIP = -0.05f;

    private static final String VERTEX_SHADER = """
            #version 330 core
            layout(location = 0) in vec3 a_Pos;
            layout(location = 1) in vec4 a_Color;
            uniform mat4 u_Mvp;
            out vec4 v_Color;
            void main() {
                gl_Position = u_Mvp * vec4(a_Pos, 1.0);
                v_Color = a_Color;
            }
            """;

    private static final String FRAGMENT_SHADER = """
            #version 330 core
            in vec4 v_Color;
            out vec4 fragColor;
            void main() {
                if (v_Color.a <= 0.002) discard;
                fragColor = v_Color;
            }
            """;

    // Box 12 edge pairs over 8 corners: 0=(000),1=(100),2=(110),3=(010),4=(001),5=(101),6=(111),7=(011)
    private static final int[] BOX_EDGES = {
            0, 1, 1, 2, 2, 3, 3, 0,
            4, 5, 5, 6, 6, 7, 7, 4,
            0, 4, 1, 5, 2, 6, 3, 7
    };

    // Box 6 faces (12 triangles) over 8 corners
    private static final int[] BOX_FACE_TRIS = {
            4, 5, 6, 4, 6, 7, // +Z
            1, 0, 3, 1, 3, 2, // -Z
            5, 1, 2, 5, 2, 6, // +X
            0, 4, 7, 0, 7, 3, // -X
            3, 7, 6, 3, 6, 2, // +Y
            0, 1, 5, 0, 5, 4  // -Y
    };

    private static final class FloatStream {
        float[] data;
        int count;

        FloatStream(int initialFloats) {
            this.data = new float[initialFloats];
        }

        void reset() {
            count = 0;
        }

        void ensure(int additional) {
            int req = count + additional;
            if (req > data.length) {
                int cap = Math.max(req, data.length + (data.length >> 1) + 256);
                data = Arrays.copyOf(data, cap);
            }
        }

        void vertex(float x, float y, float z, float r, float g, float b, float a) {
            ensure(FLOATS_PER_VERTEX);
            int i = count;
            data[i] = x;
            data[i + 1] = y;
            data[i + 2] = z;
            data[i + 3] = r;
            data[i + 4] = g;
            data[i + 5] = b;
            data[i + 6] = a;
            count = i + FLOATS_PER_VERTEX;
        }

        void line(float ax, float ay, float az, float bx, float by, float bz,
                  float r, float g, float b, float a) {
            ensure(FLOATS_PER_VERTEX * 2);
            int i = count;
            data[i] = ax;     data[i + 1] = ay;  data[i + 2] = az;
            data[i + 3] = r;  data[i + 4] = g;   data[i + 5] = b;  data[i + 6] = a;
            data[i + 7] = bx; data[i + 8] = by;  data[i + 9] = bz;
            data[i + 10] = r; data[i + 11] = g;  data[i + 12] = b; data[i + 13] = a;
            count = i + FLOATS_PER_VERTEX * 2;
        }

        void tri(float ax, float ay, float az,
                 float bx, float by, float bz,
                 float cx, float cy, float cz,
                 float r, float g, float b, float a) {
            ensure(FLOATS_PER_VERTEX * 3);
            int i = count;
            data[i] = ax;      data[i + 1] = ay;  data[i + 2] = az;
            data[i + 3] = r;   data[i + 4] = g;   data[i + 5] = b;   data[i + 6] = a;
            data[i + 7] = bx;  data[i + 8] = by;  data[i + 9] = bz;
            data[i + 10] = r;  data[i + 11] = g;  data[i + 12] = b;  data[i + 13] = a;
            data[i + 14] = cx; data[i + 15] = cy; data[i + 16] = cz;
            data[i + 17] = r;  data[i + 18] = g;  data[i + 19] = b;  data[i + 20] = a;
            count = i + FLOATS_PER_VERTEX * 3;
        }

        void quad(float ax, float ay, float az,
                  float bx, float by, float bz,
                  float cx, float cy, float cz,
                  float dx, float dy, float dz,
                  float r, float g, float b, float a) {
            tri(ax, ay, az, bx, by, bz, cx, cy, cz, r, g, b, a);
            tri(ax, ay, az, cx, cy, cz, dx, dy, dz, r, g, b, a);
        }
    }

    // Static scratch fields (zero per-frame heap allocation)
    private static final Matrix4f SCRATCH_MVP = new Matrix4f();
    private static final Matrix4f SCRATCH_INV_MV = new Matrix4f();
    private static final Matrix3f SCRATCH_INV_MV3 = new Matrix3f();
    private static final float[] SCRATCH_MAT16 = new float[16];
    private static final float[] SCRATCH_POSE9 = new float[9];
    private static final float[] SCRATCH_BOX_CORNERS = new float[24];  // 8 x 3
    private static final float[] SCRATCH_QUAD_CORNERS = new float[12]; // 4 x 3

    private static final FloatStream DEPTH_TRIS = new FloatStream(2048);
    private static final FloatStream DEPTH_LINES = new FloatStream(2048);
    private static final FloatStream XRAY_TRIS = new FloatStream(1024);
    private static final FloatStream XRAY_LINES = new FloatStream(1024);

    // Active frame transform context for zero-alloc primitive emission
    private static Matrix4f curModelView;
    private static boolean curIsOrtho;
    private static boolean curCanExpandThick;
    private static float curProjM11;
    private static float curViewportH;
    private static float curPixelScale;
    private static double curCamX, curCamY, curCamZ;
    private static double curTx, curTy, curTz;
    private static boolean curLinearIdentity;

    // Lazy GL resources
    private static boolean initFailed;
    private static int program;
    private static int locMvp = -1;
    private static int vao;
    private static int streamVbo;
    private static int streamVboCapacityBytes;
    private static ByteBuffer uploadBuf;
    private static FloatBuffer uploadFloats;

    private GizmoOverlayRenderer() {}

    /**
     * Startup shader-binary prewarm ONLY: compiles and persists the gizmo shader binary via
     * {@link ShaderBinaryCache} without creating VAOs, VBOs, or staging buffers.
     */
    public static void prewarm() {
        if (!ShaderBinaryCache.isBinaryCacheSupported()) return;
        ShaderBinaryCache.prewarmVertexFragment(PROGRAM_NAME, VERTEX_SHADER, FRAGMENT_SHADER);
    }

    /** Renders active world-space gizmo overlays after translucent blocks (zero heap alloc). */
    public static void renderWorld(Collection<GizmoOverlay> overlays, Vec cameraPos,
                                   Matrix4f modelView, Matrix4f projection) {
        if (cameraPos == null) return;
        renderWorld(overlays, cameraPos.x(), cameraPos.y(), cameraPos.z(), modelView, projection);
    }

    /** Renders active world-space gizmo overlays after translucent blocks (zero heap alloc). */
    public static void renderWorld(Collection<GizmoOverlay> overlays,
                                   double camX, double camY, double camZ,
                                   Matrix4f modelView, Matrix4f projection) {
        renderWorld(overlays, camX, camY, camZ, modelView, projection, null);
    }

    static void renderWorld(Collection<GizmoOverlay> overlays,
                            double camX, double camY, double camZ, Matrix4f modelView, Matrix4f projection,
                            Map<Long, Pose> worldPoses) {
        if (overlays == null || overlays.isEmpty() || modelView == null || projection == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        RenderTarget target = mc.getMainRenderTarget();
        int fbW = target != null && target.width > 0 ? target.width : Math.max(1, mc.getWindow().getWidth());
        int fbH = target != null && target.height > 0 ? target.height : Math.max(1, mc.getWindow().getHeight());
        float pixelScale = Math.max(1.0f, fbH / 720.0f);
        renderInternal(overlays, camX, camY, camZ, modelView, projection, fbW, fbH, pixelScale, worldPoses);
    }

    /** Renders inline gizmos inside a 3D GUI/item viewport (caller owns viewport/scissor scope). */
    public static void renderViewport(Collection<GizmoOverlay> overlays,
                                      Matrix4f view, Matrix4f projection,
                                      int viewportWidthPx, int viewportHeightPx, float pixelScale) {
        if (overlays == null || overlays.isEmpty() || view == null || projection == null) return;
        renderInternal(overlays, 0.0, 0.0, 0.0, view, projection,
                Math.max(1, viewportWidthPx), Math.max(1, viewportHeightPx), Math.max(1.0f, pixelScale), null);
    }

    private static void renderInternal(Collection<GizmoOverlay> overlays,
                                       double camX, double camY, double camZ,
                                       Matrix4f modelView, Matrix4f projection,
                                       int viewportW, int viewportH, float pixelScale, Map<Long, Pose> worldPoses) {
        DEPTH_TRIS.reset();
        DEPTH_LINES.reset();
        XRAY_TRIS.reset();
        XRAY_LINES.reset();

        curModelView = modelView;
        curIsOrtho = Math.abs(projection.m33()) > 0.5f;
        curProjM11 = Math.max(1e-4f, Math.abs(projection.m11()));
        curViewportH = Math.max(1.0f, (float) viewportH);
        curPixelScale = Math.max(1.0f, pixelScale);
        curCamX = camX;
        curCamY = camY;
        curCamZ = camZ;

        float mvDet = modelView.determinant();
        curCanExpandThick = Float.isFinite(mvDet) && Math.abs(mvDet) > 1e-8f;
        if (curCanExpandThick) {
            SCRATCH_INV_MV.set(modelView).invert();
            SCRATCH_INV_MV3.set(SCRATCH_INV_MV);
        }

        // Single O(N) pass over all overlays and primitives
        if (overlays instanceof List<GizmoOverlay> list) {
            for (int i = 0, sz = list.size(); i < sz; i++) {
                emitOverlay(list.get(i), worldPoses);
            }
        } else {
            for (GizmoOverlay ov : overlays) {
                emitOverlay(ov, worldPoses);
            }
        }

        int dt = DEPTH_TRIS.count;
        int dl = DEPTH_LINES.count;
        int xt = XRAY_TRIS.count;
        int xl = XRAY_LINES.count;
        int totalFloats = dt + dl + xt + xl;
        if (totalFloats == 0) return;
        if (!ensureResources()) return;

        int totalBytes = totalFloats * Float.BYTES;
        ensureUploadBuffer(totalBytes);
        uploadFloats.clear();
        if (dt > 0) uploadFloats.put(DEPTH_TRIS.data, 0, dt);
        if (dl > 0) uploadFloats.put(DEPTH_LINES.data, 0, dl);
        if (xt > 0) uploadFloats.put(XRAY_TRIS.data, 0, xt);
        if (xl > 0) uploadFloats.put(XRAY_LINES.data, 0, xl);
        uploadBuf.position(0).limit(totalBytes);

        SCRATCH_MVP.set(projection).mul(modelView);
        SCRATCH_MVP.get(SCRATCH_MAT16);

        try {
            BufferUploader.reset();
            GlStateManager._glUseProgram(program);
            glUniformMatrix4fv(locMvp, false, SCRATCH_MAT16);
            GlStateManager._glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, streamVbo);

            // Orphan VBO before glBufferSubData so the GPU never stalls waiting on previous draws
            if (totalBytes > streamVboCapacityBytes) {
                streamVboCapacityBytes = Math.max(totalBytes, streamVboCapacityBytes * 2);
                if (streamVboCapacityBytes < 65536) streamVboCapacityBytes = 65536;
            }
            glBufferData(GL_ARRAY_BUFFER, streamVboCapacityBytes, GL_STREAM_DRAW);
            glBufferSubData(GL_ARRAY_BUFFER, 0L, uploadBuf);

            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.enableBlend();
            RenderSystem.blendEquation(GL_FUNC_ADD);
            RenderSystem.blendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            RenderSystem.depthMask(false);
            RenderSystem.depthFunc(GL_LEQUAL);
            RenderSystem.disableCull();
            glLineWidth(1.0f);

            int vertexCursor = 0;
            if (dt > 0 || dl > 0) {
                RenderSystem.enableDepthTest();
                if (dt > 0) {
                    int vc = dt / FLOATS_PER_VERTEX;
                    glDrawArrays(GL_TRIANGLES, vertexCursor, vc);
                    vertexCursor += vc;
                }
                if (dl > 0) {
                    int vc = dl / FLOATS_PER_VERTEX;
                    glDrawArrays(GL_LINES, vertexCursor, vc);
                    vertexCursor += vc;
                }
            }
            if (xt > 0 || xl > 0) {
                RenderSystem.disableDepthTest();
                if (xt > 0) {
                    int vc = xt / FLOATS_PER_VERTEX;
                    glDrawArrays(GL_TRIANGLES, vertexCursor, vc);
                    vertexCursor += vc;
                }
                if (xl > 0) {
                    int vc = xl / FLOATS_PER_VERTEX;
                    glDrawArrays(GL_LINES, vertexCursor, vc);
                }
            }
        } finally {
            glLineWidth(1.0f);
            glBindBuffer(GL_ARRAY_BUFFER, 0);
            GlStateManager._glBindVertexArray(0);
            GlStateManager._glUseProgram(0);
            BufferUploader.reset();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL_LEQUAL);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.colorMask(true, true, true, true);
        }
    }

    private static void emitOverlay(GizmoOverlay overlay, Map<Long, Pose> worldPoses) {
        if (overlay == null || overlay.isEmpty()) return;
        Pose pose = overlay.framePose();
        if (worldPoses != null && overlay.parentId() != GroupPose.ROOT) {
            Pose parent = worldPoses.get(overlay.parentId());
            if (parent == null) return;
            pose = pose == Pose.IDENTITY ? parent : parent.compose(pose);
        }
        Vec tr = pose.translation();
        curTx = tr.x() - curCamX;
        curTy = tr.y() - curCamY;
        curTz = tr.z() - curCamZ;
        curLinearIdentity = pose.isLinearIdentity();
        if (!curLinearIdentity) {
            pose.writeLinear3x3(SCRATCH_POSE9);
        }

        List<GizmoOverlay.Primitive> prims = overlay.primitives();
        for (int i = 0, sz = prims.size(); i < sz; i++) {
            emitPrimitive(prims.get(i));
        }
    }

    private static void emitPrimitive(GizmoOverlay.Primitive p) {
        int argb = p.argbColor();
        int alphaByte = (argb >>> 24) & 0xFF;
        if (alphaByte == 0) return;
        float a = alphaByte / 255.0f;
        float r = ((argb >>> 16) & 0xFF) / 255.0f;
        float g = ((argb >>> 8) & 0xFF) / 255.0f;
        float b = (argb & 0xFF) / 255.0f;
        boolean depth = p.depthTest();
        float lineWidth = p.lineWidth();
        Vec s = p.minOrStart();
        Vec e = p.maxOrEnd();

        switch (p.kind()) {
            case LINE_SEGMENT -> {
                float ax = tx(s.x(), s.y(), s.z());
                float ay = ty(s.x(), s.y(), s.z());
                float az = tz(s.x(), s.y(), s.z());
                float bx = tx(e.x(), e.y(), e.z());
                float by = ty(e.x(), e.y(), e.z());
                float bz = tz(e.x(), e.y(), e.z());
                emitStyledLine(ax, ay, az, bx, by, bz, r, g, b, a, lineWidth, depth);
            }
            case WIREFRAME_BOX -> {
                buildBoxCorners(s, e);
                for (int i = 0; i < BOX_EDGES.length; i += 2) {
                    int ia = BOX_EDGES[i] * 3;
                    int ib = BOX_EDGES[i + 1] * 3;
                    emitStyledLine(
                            SCRATCH_BOX_CORNERS[ia], SCRATCH_BOX_CORNERS[ia + 1], SCRATCH_BOX_CORNERS[ia + 2],
                            SCRATCH_BOX_CORNERS[ib], SCRATCH_BOX_CORNERS[ib + 1], SCRATCH_BOX_CORNERS[ib + 2],
                            r, g, b, a, lineWidth, depth);
                }
            }
            case FILLED_BOX -> {
                buildBoxCorners(s, e);
                FloatStream out = depth ? DEPTH_TRIS : XRAY_TRIS;
                for (int i = 0; i < BOX_FACE_TRIS.length; i += 3) {
                    int ia = BOX_FACE_TRIS[i] * 3;
                    int ib = BOX_FACE_TRIS[i + 1] * 3;
                    int ic = BOX_FACE_TRIS[i + 2] * 3;
                    out.tri(
                            SCRATCH_BOX_CORNERS[ia], SCRATCH_BOX_CORNERS[ia + 1], SCRATCH_BOX_CORNERS[ia + 2],
                            SCRATCH_BOX_CORNERS[ib], SCRATCH_BOX_CORNERS[ib + 1], SCRATCH_BOX_CORNERS[ib + 2],
                            SCRATCH_BOX_CORNERS[ic], SCRATCH_BOX_CORNERS[ic + 1], SCRATCH_BOX_CORNERS[ic + 2],
                            r, g, b, a);
                }
            }
            case SELECTION_FACE -> emitSelectionFace(s, e, p.normalOrAxis(), r, g, b, a, lineWidth, depth);
            case ARROW -> {
                float ax = tx(s.x(), s.y(), s.z());
                float ay = ty(s.x(), s.y(), s.z());
                float az = tz(s.x(), s.y(), s.z());
                float bx = tx(e.x(), e.y(), e.z());
                float by = ty(e.x(), e.y(), e.z());
                float bz = tz(e.x(), e.y(), e.z());
                Vec n = p.normalOrAxis();
                float nx = rx(n.x(), n.y(), n.z());
                float ny = ry(n.x(), n.y(), n.z());
                float nz = rz(n.x(), n.y(), n.z());
                emitArrow(ax, ay, az, bx, by, bz, nx, ny, nz, r, g, b, a, lineWidth, depth);
            }
            case AXIS_GIZMO -> {
                double dx = e.x() - s.x(), dy = e.y() - s.y(), dz = e.z() - s.z();
                double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (len < 1e-4) len = 0.5;
                float ox = tx(s.x(), s.y(), s.z());
                float oy = ty(s.x(), s.y(), s.z());
                float oz = tz(s.x(), s.y(), s.z());
                float xx = tx(s.x() + len, s.y(), s.z());
                float xy = ty(s.x() + len, s.y(), s.z());
                float xz = tz(s.x() + len, s.y(), s.z());
                float yx = tx(s.x(), s.y() + len, s.z());
                float yy = ty(s.x(), s.y() + len, s.z());
                float yz = tz(s.x(), s.y() + len, s.z());
                float zx = tx(s.x(), s.y(), s.z() + len);
                float zy = ty(s.x(), s.y(), s.z() + len);
                float zz = tz(s.x(), s.y(), s.z() + len);
                emitArrow(ox, oy, oz, xx, xy, xz, 0f, 1f, 0f, 0.95f, 0.24f, 0.28f, a, lineWidth, depth);
                emitArrow(ox, oy, oz, yx, yy, yz, 0f, 0f, 1f, 0.26f, 0.88f, 0.34f, a, lineWidth, depth);
                emitArrow(ox, oy, oz, zx, zy, zz, 0f, 1f, 0f, 0.26f, 0.56f, 0.98f, a, lineWidth, depth);
            }
        }
    }

    private static void emitSelectionFace(Vec s, Vec e, Vec normal,
                                          float r, float g, float b, float a,
                                          float lineWidth, boolean depth) {
        double x0 = Math.min(s.x(), e.x()), x1 = Math.max(s.x(), e.x());
        double y0 = Math.min(s.y(), e.y()), y1 = Math.max(s.y(), e.y());
        double z0 = Math.min(s.z(), e.z()), z1 = Math.max(s.z(), e.z());
        double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;

        if (dx < 1e-4) {
            double x = (x0 + x1) * 0.5;
            setQuadCorners(x, y0, z0, x, y0, z1, x, y1, z1, x, y1, z0);
        } else if (dy < 1e-4) {
            double y = (y0 + y1) * 0.5;
            setQuadCorners(x0, y, z0, x1, y, z0, x1, y, z1, x0, y, z1);
        } else if (dz < 1e-4) {
            double z = (z0 + z1) * 0.5;
            setQuadCorners(x0, y0, z, x1, y0, z, x1, y1, z, x0, y1, z);
        } else {
            double anx = Math.abs(normal.x()), any = Math.abs(normal.y()), anz = Math.abs(normal.z());
            if (anx >= any && anx >= anz) {
                double x = normal.x() >= 0.0 ? x1 : x0;
                setQuadCorners(x, y0, z0, x, y0, z1, x, y1, z1, x, y1, z0);
            } else if (any >= anx && any >= anz) {
                double y = normal.y() >= 0.0 ? y1 : y0;
                setQuadCorners(x0, y, z0, x1, y, z0, x1, y, z1, x0, y, z1);
            } else {
                double z = normal.z() >= 0.0 ? z1 : z0;
                setQuadCorners(x0, y0, z, x1, y0, z, x1, y1, z, x0, y1, z);
            }
        }

        FloatStream out = depth ? DEPTH_TRIS : XRAY_TRIS;
        float[] q = SCRATCH_QUAD_CORNERS;
        out.quad(q[0], q[1], q[2], q[3], q[4], q[5], q[6], q[7], q[8], q[9], q[10], q[11], r, g, b, a);
        if (lineWidth > THICK_LINE_THRESHOLD) {
            float borderA = Math.min(1.0f, a + 0.35f);
            emitStyledLine(q[0], q[1], q[2], q[3], q[4], q[5], r, g, b, borderA, lineWidth, depth);
            emitStyledLine(q[3], q[4], q[5], q[6], q[7], q[8], r, g, b, borderA, lineWidth, depth);
            emitStyledLine(q[6], q[7], q[8], q[9], q[10], q[11], r, g, b, borderA, lineWidth, depth);
            emitStyledLine(q[9], q[10], q[11], q[0], q[1], q[2], r, g, b, borderA, lineWidth, depth);
        }
    }

    private static void emitArrow(float ax, float ay, float az,
                                  float bx, float by, float bz,
                                  float nx, float ny, float nz,
                                  float r, float g, float b, float a,
                                  float lineWidth, boolean depth) {
        float dx = bx - ax, dy = by - ay, dz = bz - az;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-5f) return;
        float invLen = 1.0f / len;
        float dirX = dx * invLen, dirY = dy * invLen, dirZ = dz * invLen;

        float headLen = Math.min(len * 0.38f, 0.14f);
        float headHalfW = headLen * 0.55f;
        float baseX = bx - dirX * headLen;
        float baseY = by - dirY * headLen;
        float baseZ = bz - dirZ * headLen;

        emitStyledLine(ax, ay, az, baseX, baseY, baseZ, r, g, b, a, lineWidth, depth);

        // Compute orthonormal side & up axes around dir using hint normal (fallback if collinear)
        float sx = ny * dirZ - nz * dirY;
        float sy = nz * dirX - nx * dirZ;
        float sz = nx * dirY - ny * dirX;
        float sLen = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (sLen < 1e-4f) {
            if (Math.abs(dirY) < 0.9f) {
                sx = dirZ; sy = 0.0f; sz = -dirX;
            } else {
                sx = 0.0f; sy = -dirZ; sz = dirY;
            }
            sLen = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        }
        float invS = 1.0f / Math.max(1e-6f, sLen);
        sx *= invS; sy *= invS; sz *= invS;

        float ux = dirY * sz - dirZ * sy;
        float uy = dirZ * sx - dirX * sz;
        float uz = dirX * sy - dirY * sx;

        // 4-sided pyramid arrowhead so it stays crisp from both planar and oblique camera angles
        float c0x = baseX + sx * headHalfW,        c0y = baseY + sy * headHalfW,        c0z = baseZ + sz * headHalfW;
        float c1x = baseX + ux * headHalfW * 0.5f, c1y = baseY + uy * headHalfW * 0.5f, c1z = baseZ + uz * headHalfW * 0.5f;
        float c2x = baseX - sx * headHalfW,        c2y = baseY - sy * headHalfW,        c2z = baseZ - sz * headHalfW;
        float c3x = baseX - ux * headHalfW * 0.5f, c3y = baseY - uy * headHalfW * 0.5f, c3z = baseZ - uz * headHalfW * 0.5f;

        FloatStream out = depth ? DEPTH_TRIS : XRAY_TRIS;
        out.tri(bx, by, bz, c0x, c0y, c0z, c1x, c1y, c1z, r, g, b, a);
        out.tri(bx, by, bz, c1x, c1y, c1z, c2x, c2y, c2z, r, g, b, a);
        out.tri(bx, by, bz, c2x, c2y, c2z, c3x, c3y, c3z, r, g, b, a);
        out.tri(bx, by, bz, c3x, c3y, c3z, c0x, c0y, c0z, r, g, b, a);
        out.quad(c0x, c0y, c0z, c3x, c3y, c3z, c2x, c2y, c2z, c1x, c1y, c1z, r, g, b, a);
    }

    /**
     * Core-Profile-compliant line emission:
     * 1px lines go to {@code GL_LINES}; wider lines expand into camera-facing quad strips in {@code GL_TRIANGLES}.
     */
    private static void emitStyledLine(float ax, float ay, float az,
                                       float bx, float by, float bz,
                                       float r, float g, float b, float a,
                                       float lineWidth, boolean depth) {
        if (lineWidth <= THICK_LINE_THRESHOLD || !curCanExpandThick) {
            (depth ? DEPTH_LINES : XRAY_LINES).line(ax, ay, az, bx, by, bz, r, g, b, a);
            return;
        }

        Matrix4f mv = curModelView;
        float vax = mv.m00() * ax + mv.m10() * ay + mv.m20() * az + mv.m30();
        float vay = mv.m01() * ax + mv.m11() * ay + mv.m21() * az + mv.m31();
        float vaz = mv.m02() * ax + mv.m12() * ay + mv.m22() * az + mv.m32();
        float vbx = mv.m00() * bx + mv.m10() * by + mv.m20() * bz + mv.m30();
        float vby = mv.m01() * bx + mv.m11() * by + mv.m21() * bz + mv.m31();
        float vbz = mv.m02() * bx + mv.m12() * by + mv.m22() * bz + mv.m32();

        if (!curIsOrtho) {
            if (vaz > PERSPECTIVE_NEAR_CLIP && vbz > PERSPECTIVE_NEAR_CLIP) {
                return; // entirely behind camera
            }
            if (vaz > PERSPECTIVE_NEAR_CLIP) {
                float t = (PERSPECTIVE_NEAR_CLIP - vaz) / (vbz - vaz);
                ax += (bx - ax) * t; ay += (by - ay) * t; az += (bz - az) * t;
                vax += (vbx - vax) * t; vay += (vby - vay) * t; vaz = PERSPECTIVE_NEAR_CLIP;
            } else if (vbz > PERSPECTIVE_NEAR_CLIP) {
                float t = (PERSPECTIVE_NEAR_CLIP - vbz) / (vaz - vbz);
                bx += (ax - bx) * t; by += (ay - by) * t; bz += (az - bz) * t;
                vbx += (vax - vbx) * t; vby += (vay - vby) * t; vbz = PERSPECTIVE_NEAR_CLIP;
            }
        }

        float dx = vbx - vax, dy = vby - vay, dz = vbz - vaz;
        if (dx * dx + dy * dy + dz * dz < 1e-12f) return;

        // Perpendicular to both segment and view ray at endpoint A
        float rayAx = curIsOrtho ? 0.0f : -vax;
        float rayAy = curIsOrtho ? 0.0f : -vay;
        float rayAz = curIsOrtho ? 1.0f : -vaz;
        float pAx = dy * rayAz - dz * rayAy;
        float pAy = dz * rayAx - dx * rayAz;
        float pAz = dx * rayAy - dy * rayAx;
        float lenA = (float) Math.sqrt(pAx * pAx + pAy * pAy + pAz * pAz);
        if (lenA < 1e-6f) {
            pAx = -dy; pAy = dx; pAz = 0.0f;
            lenA = (float) Math.sqrt(pAx * pAx + pAy * pAy);
            if (lenA < 1e-6f) {
                pAx = 1.0f; pAy = 0.0f; pAz = 0.0f; lenA = 1.0f;
            }
        }
        float invLenA = 1.0f / lenA;
        pAx *= invLenA; pAy *= invLenA; pAz *= invLenA;

        // Perpendicular at endpoint B
        float pBx, pBy, pBz;
        if (curIsOrtho) {
            pBx = pAx; pBy = pAy; pBz = pAz;
        } else {
            pBx = dy * (-vbz) - dz * (-vby);
            pBy = dz * (-vbx) - dx * (-vbz);
            pBz = dx * (-vby) - dy * (-vbx);
            float lenB = (float) Math.sqrt(pBx * pBx + pBy * pBy + pBz * pBz);
            if (lenB < 1e-6f) {
                pBx = pAx; pBy = pAy; pBz = pAz;
            } else {
                float invLenB = 1.0f / lenB;
                pBx *= invLenB; pBy *= invLenB; pBz *= invLenB;
                if (pAx * pBx + pAy * pBy + pAz * pBz < 0.0f) {
                    pBx = -pBx; pBy = -pBy; pBz = -pBz;
                }
            }
        }

        float pixelWidth = lineWidth * curPixelScale;
        float scaleFactor = pixelWidth / (curProjM11 * curViewportH);
        float halfA = scaleFactor * (curIsOrtho ? 1.0f : Math.max(0.05f, -vaz));
        float halfB = scaleFactor * (curIsOrtho ? 1.0f : Math.max(0.05f, -vbz));

        pAx *= halfA; pAy *= halfA; pAz *= halfA;
        pBx *= halfB; pBy *= halfB; pBz *= halfB;

        Matrix3f imv = SCRATCH_INV_MV3;
        float oAx = imv.m00() * pAx + imv.m10() * pAy + imv.m20() * pAz;
        float oAy = imv.m01() * pAx + imv.m11() * pAy + imv.m21() * pAz;
        float oAz = imv.m02() * pAx + imv.m12() * pAy + imv.m22() * pAz;
        float oBx = imv.m00() * pBx + imv.m10() * pBy + imv.m20() * pBz;
        float oBy = imv.m01() * pBx + imv.m11() * pBy + imv.m21() * pBz;
        float oBz = imv.m02() * pBx + imv.m12() * pBy + imv.m22() * pBz;

        FloatStream out = depth ? DEPTH_TRIS : XRAY_TRIS;
        out.quad(
                ax + oAx, ay + oAy, az + oAz,
                ax - oAx, ay - oAy, az - oAz,
                bx - oBx, by - oBy, bz - oBz,
                bx + oBx, by + oBy, bz + oBz,
                r, g, b, a);
    }

    private static void buildBoxCorners(Vec a, Vec b) {
        double x0 = Math.min(a.x(), b.x()), x1 = Math.max(a.x(), b.x());
        double y0 = Math.min(a.y(), b.y()), y1 = Math.max(a.y(), b.y());
        double z0 = Math.min(a.z(), b.z()), z1 = Math.max(a.z(), b.z());
        setCorner(0, x0, y0, z0);
        setCorner(1, x1, y0, z0);
        setCorner(2, x1, y1, z0);
        setCorner(3, x0, y1, z0);
        setCorner(4, x0, y0, z1);
        setCorner(5, x1, y0, z1);
        setCorner(6, x1, y1, z1);
        setCorner(7, x0, y1, z1);
    }

    private static void setCorner(int idx, double x, double y, double z) {
        int o = idx * 3;
        SCRATCH_BOX_CORNERS[o] = tx(x, y, z);
        SCRATCH_BOX_CORNERS[o + 1] = ty(x, y, z);
        SCRATCH_BOX_CORNERS[o + 2] = tz(x, y, z);
    }

    private static void setQuadCorners(double x0, double y0, double z0,
                                       double x1, double y1, double z1,
                                       double x2, double y2, double z2,
                                       double x3, double y3, double z3) {
        SCRATCH_QUAD_CORNERS[0] = tx(x0, y0, z0);  SCRATCH_QUAD_CORNERS[1] = ty(x0, y0, z0);  SCRATCH_QUAD_CORNERS[2] = tz(x0, y0, z0);
        SCRATCH_QUAD_CORNERS[3] = tx(x1, y1, z1);  SCRATCH_QUAD_CORNERS[4] = ty(x1, y1, z1);  SCRATCH_QUAD_CORNERS[5] = tz(x1, y1, z1);
        SCRATCH_QUAD_CORNERS[6] = tx(x2, y2, z2);  SCRATCH_QUAD_CORNERS[7] = ty(x2, y2, z2);  SCRATCH_QUAD_CORNERS[8] = tz(x2, y2, z2);
        SCRATCH_QUAD_CORNERS[9] = tx(x3, y3, z3);  SCRATCH_QUAD_CORNERS[10] = ty(x3, y3, z3); SCRATCH_QUAD_CORNERS[11] = tz(x3, y3, z3);
    }

    private static float tx(double x, double y, double z) {
        if (curLinearIdentity) return (float) (x + curTx);
        return (float) (SCRATCH_POSE9[0] * x + SCRATCH_POSE9[3] * y + SCRATCH_POSE9[6] * z + curTx);
    }

    private static float ty(double x, double y, double z) {
        if (curLinearIdentity) return (float) (y + curTy);
        return (float) (SCRATCH_POSE9[1] * x + SCRATCH_POSE9[4] * y + SCRATCH_POSE9[7] * z + curTy);
    }

    private static float tz(double x, double y, double z) {
        if (curLinearIdentity) return (float) (z + curTz);
        return (float) (SCRATCH_POSE9[2] * x + SCRATCH_POSE9[5] * y + SCRATCH_POSE9[8] * z + curTz);
    }

    private static float rx(double x, double y, double z) {
        if (curLinearIdentity) return (float) x;
        return (float) (SCRATCH_POSE9[0] * x + SCRATCH_POSE9[3] * y + SCRATCH_POSE9[6] * z);
    }

    private static float ry(double x, double y, double z) {
        if (curLinearIdentity) return (float) y;
        return (float) (SCRATCH_POSE9[1] * x + SCRATCH_POSE9[4] * y + SCRATCH_POSE9[7] * z);
    }

    private static float rz(double x, double y, double z) {
        if (curLinearIdentity) return (float) z;
        return (float) (SCRATCH_POSE9[2] * x + SCRATCH_POSE9[5] * y + SCRATCH_POSE9[8] * z);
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

    private static boolean ensureResources() {
        if (program != 0 && vao != 0 && streamVbo != 0) return true;
        if (initFailed) return false;
        int p = ShaderBinaryCache.linkVertexFragment(PROGRAM_NAME, VERTEX_SHADER, FRAGMENT_SHADER);
        if (p == 0) {
            initFailed = true;
            return false;
        }
        program = p;
        locMvp = glGetUniformLocation(p, "u_Mvp");
        vao = glGenVertexArrays();
        streamVbo = glGenBuffers();
        streamVboCapacityBytes = 65536;

        BufferUploader.reset();
        GlStateManager._glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, streamVbo);
        glBufferData(GL_ARRAY_BUFFER, streamVboCapacityBytes, GL_STREAM_DRAW);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, VERTEX_STRIDE_BYTES, 0L);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1, 4, GL_FLOAT, false, VERTEX_STRIDE_BYTES, 3L * Float.BYTES);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        GlStateManager._glBindVertexArray(0);
        return true;
    }

    static void dispose() {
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
        locMvp = -1;
        initFailed = false;
    }
}
