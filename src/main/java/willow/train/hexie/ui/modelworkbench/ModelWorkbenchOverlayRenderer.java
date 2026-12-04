package willow.train.hexie.ui.modelworkbench;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import willow.train.hexie.core.modelworkbench.CollisionBoxEntry;
import willow.train.hexie.core.modelworkbench.WorkbenchNode;
import willow.train.hexie.core.modelworkbench.WorkbenchNodeType;

/**
 * World-space 3D overlay renderer & screen-to-world projection helper for the Model Workbench ("忘了") editor:
 * <ul>
 *   <li>Renders the Blockbench-style reference grid and world XYZ axes around the anchor block.</li>
 *   <li>Renders all cross-block collision boxes (translucent tinted boxes + crisp wireframes).</li>
 *   <li>Renders the selected node's bounding box, pivot marker, and interactive RGB 3D Move/Rotate/Scale Gizmo.</li>
 *   <li>Captures the exact frame View-Projection matrix for pixel-accurate Gizmo & 3D object picking.</li>
 * </ul>
 */
final class ModelWorkbenchOverlayRenderer {
    static final int AXIS_NONE = 0;
    static final int AXIS_X = 1;
    static final int AXIS_Y = 2;
    static final int AXIS_Z = 3;

    // Captured camera-relative view-projection matrix + camera world position from last level render
    private static final Matrix4f LAST_VP = new Matrix4f();
    private static final Matrix4f LAST_INV_VP = new Matrix4f();
    private static double lastCamX, lastCamY, lastCamZ;
    private static boolean hasValidMatrices = false;

    private ModelWorkbenchOverlayRenderer() {}

    static void render(RenderLevelStageEvent event, ModelWorkbenchScreen screen) {
        Vec3 cam = event.getCamera().getPosition();
        Matrix4f mv = new Matrix4f(event.getModelViewMatrix());
        Matrix4f proj = new Matrix4f(event.getProjectionMatrix());
        // BufferUploader.drawWithShader ALREADY applies RenderSystem.getModelViewMatrix() (which equals mv),
        // so vertices submitted to BufferBuilder must use PoseStack.last().pose() (identity here), NOT mv!
        Matrix4f poseMat = new Matrix4f(event.getPoseStack().last().pose());
        LAST_VP.set(proj).mul(mv);
        LAST_INV_VP.set(LAST_VP).invert();
        lastCamX = cam.x;
        lastCamY = cam.y;
        lastCamZ = cam.z;
        hasValidMatrices = true;

        BlockPos anchor = screen.anchorPos();
        float ox = (float) (anchor.getX() + 0.5 - cam.x);
        float oy = (float) (anchor.getY() - cam.y);
        float oz = (float) (anchor.getZ() + 0.5 - cam.z);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        // 1. Reference grid & block center axes (depth-tested)
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        if (screen.showGrid()) {
            drawReferenceGrid(poseMat, ox, oy, oz);
        }

        // 2. Cross-block collision boxes (translucent fill + crisp wireframe)
        drawCollisionBoxes(poseMat, anchor, cam, screen);

        // 3. Selected node bounding box + pivot crosshair
        float[] selBounds = screen.selectedWorldBounds();
        if (selBounds != null) {
            drawWireBox(poseMat,
                    (float) (selBounds[0] - cam.x), (float) (selBounds[1] - cam.y), (float) (selBounds[2] - cam.z),
                    (float) (selBounds[3] - cam.x), (float) (selBounds[4] - cam.y), (float) (selBounds[5] - cam.z),
                    0.24f, 0.58f, 1.0f, 0.95f);
        }

        // 4. Interactive 3D RGB Gizmo (always on top via disabled depth test so it never gets buried inside models!)
        Vector3f gizmoWorld = screen.activeGizmoWorldOrigin();
        if (gizmoWorld != null) {
            RenderSystem.disableDepthTest();
            float gx = (float) (gizmoWorld.x - cam.x);
            float gy = (float) (gizmoWorld.y - cam.y);
            float gz = (float) (gizmoWorld.z - cam.z);
            float dist = (float) Math.sqrt(gx * gx + gy * gy + gz * gz);
            float scale = Math.max(0.28f, dist * 0.16f);
            drawGizmo(poseMat, gx, gy, gz, scale, screen.transformTool(), screen.hoveredGizmoAxis(), screen.activeGizmoAxis());
            RenderSystem.enableDepthTest();
        }

        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static void drawReferenceGrid(Matrix4f mv, float ox, float oy, float oz) {
        Tesselator tess = Tesselator.getInstance();
        BufferBuilder bb = tess.begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        float y = oy + 0.002f;
        int half = 6;
        for (int i = -half; i <= half; i++) {
            boolean major = (i == 0);
            if (!major) {
                float a = (i % 2 == 0) ? 0.36f : 0.20f;
                line(bb, mv, ox + i, y, oz - half, ox + i, y, oz + half, 0.72f, 0.76f, 0.82f, a);
                line(bb, mv, ox - half, y, oz + i, ox + half, y, oz + i, 0.72f, 0.76f, 0.82f, a);
            }
        }
        // Highlight anchor 1x1 block footprint
        float bx0 = ox - 0.5f, bx1 = ox + 0.5f, bz0 = oz - 0.5f, bz1 = oz + 0.5f;
        float by = oy + 0.004f;
        line(bb, mv, bx0, by, bz0, bx1, by, bz0, 1f, 0.85f, 0.35f, 0.85f);
        line(bb, mv, bx1, by, bz0, bx1, by, bz1, 1f, 0.85f, 0.35f, 0.85f);
        line(bb, mv, bx1, by, bz1, bx0, by, bz1, 1f, 0.85f, 0.35f, 0.85f);
        line(bb, mv, bx0, by, bz1, bx0, by, bz0, 1f, 0.85f, 0.35f, 0.85f);

        // X (Red) and Z (Blue) center axes
        line(bb, mv, ox - half, y + 0.003f, oz, ox + half, y + 0.003f, oz, 0.95f, 0.28f, 0.32f, 0.85f);
        line(bb, mv, ox, y + 0.003f, oz - half, ox, y + 0.003f, oz + half, 0.28f, 0.58f, 0.98f, 0.85f);

        var built = bb.build();
        if (built != null) BufferUploader.drawWithShader(built);
    }

    private static void drawCollisionBoxes(Matrix4f mv, BlockPos anchor, Vec3 cam, ModelWorkbenchScreen screen) {
        var cfg = screen.currentDraft();
        String selBoxId = screen.selectedCollisionBoxId();
        boolean any = false;
        for (WorkbenchNode root : cfg.roots()) {
            if (!root.collisionBoxes().isEmpty()) { any = true; break; }
        }
        if (!any) return;

        // Translucent filled faces
        Tesselator tess = Tesselator.getInstance();
        BufferBuilder fill = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int fillVerts = 0;
        for (WorkbenchNode root : cfg.roots()) {
            boolean isDoor = root.nodeType() == WorkbenchNodeType.DOOR;
            for (CollisionBoxEntry cb : root.collisionBoxes()) {
                if (!cb.enabled()) continue;
                boolean sel = cb.id().equals(selBoxId);
                float x0 = (float) (anchor.getX() + cb.minX() - cam.x);
                float y0 = (float) (anchor.getY() + cb.minY() - cam.y);
                float z0 = (float) (anchor.getZ() + cb.minZ() - cam.z);
                float x1 = (float) (anchor.getX() + cb.maxX() - cam.x);
                float y1 = (float) (anchor.getY() + cb.maxY() - cam.y);
                float z1 = (float) (anchor.getZ() + cb.maxZ() - cam.z);
                float r = sel ? 1.0f : (isDoor ? 0.20f : 0.98f);
                float g = sel ? 0.62f : (isDoor ? 0.85f : 0.72f);
                float b = sel ? 0.12f : (isDoor ? 0.95f : 0.18f);
                float a = sel ? 0.24f : 0.12f;
                addFilledBox(fill, mv, x0, y0, z0, x1, y1, z1, r, g, b, a);
                fillVerts += 24;
            }
        }
        if (fillVerts > 0) {
            var built = fill.build();
            if (built != null) BufferUploader.drawWithShader(built);
        } else {
            fill.build();
        }

        // Crisp edges
        for (WorkbenchNode root : cfg.roots()) {
            boolean isDoor = root.nodeType() == WorkbenchNodeType.DOOR;
            for (CollisionBoxEntry cb : root.collisionBoxes()) {
                if (!cb.enabled()) continue;
                boolean sel = cb.id().equals(selBoxId);
                float x0 = (float) (anchor.getX() + cb.minX() - cam.x);
                float y0 = (float) (anchor.getY() + cb.minY() - cam.y);
                float z0 = (float) (anchor.getZ() + cb.minZ() - cam.z);
                float x1 = (float) (anchor.getX() + cb.maxX() - cam.x);
                float y1 = (float) (anchor.getY() + cb.maxY() - cam.y);
                float z1 = (float) (anchor.getZ() + cb.maxZ() - cam.z);
                float r = sel ? 1.0f : (isDoor ? 0.22f : 1.0f);
                float g = sel ? 0.74f : (isDoor ? 0.92f : 0.76f);
                float b = sel ? 0.14f : (isDoor ? 1.0f : 0.22f);
                drawWireBox(mv, x0, y0, z0, x1, y1, z1, r, g, b, sel ? 1.0f : 0.78f);
            }
        }
    }

    private static void drawGizmo(Matrix4f mv, float gx, float gy, float gz, float scale,
                                  ModelWorkbenchScreen.ToolMode mode, int hoveredAxis, int activeAxis) {
        int hi = activeAxis != AXIS_NONE ? activeAxis : hoveredAxis;
        float xr = (hi == AXIS_X) ? 1.0f : 0.95f, xg = (hi == AXIS_X) ? 0.92f : 0.24f, xb = (hi == AXIS_X) ? 0.25f : 0.28f;
        float yr = (hi == AXIS_Y) ? 1.0f : 0.26f, yg = (hi == AXIS_Y) ? 0.95f : 0.88f, yb = (hi == AXIS_Y) ? 0.25f : 0.34f;
        float zr = (hi == AXIS_Z) ? 1.0f : 0.26f, zg = (hi == AXIS_Z) ? 0.92f : 0.56f, zb = (hi == AXIS_Z) ? 0.25f : 0.98f;

        Tesselator tess = Tesselator.getInstance();
        BufferBuilder lines = tess.begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        if (mode == ModelWorkbenchScreen.ToolMode.ROTATE) {
            drawCircle(lines, mv, gx, gy, gz, scale, 0, xr, xg, xb, 0.98f); // X ring (YZ plane)
            drawCircle(lines, mv, gx, gy, gz, scale, 1, yr, yg, yb, 0.98f); // Y ring (XZ plane)
            drawCircle(lines, mv, gx, gy, gz, scale, 2, zr, zg, zb, 0.98f); // Z ring (XY plane)
        } else {
            // Move or Scale axes
            line(lines, mv, gx, gy, gz, gx + scale, gy, gz, xr, xg, xb, 1f);
            line(lines, mv, gx, gy, gz, gx, gy + scale, gz, yr, yg, yb, 1f);
            line(lines, mv, gx, gy, gz, gx, gy, gz + scale, zr, zg, zb, 1f);
        }
        // White center pivot cross
        float p = scale * 0.10f;
        line(lines, mv, gx - p, gy, gz, gx + p, gy, gz, 1f, 1f, 1f, 0.95f);
        line(lines, mv, gx, gy - p, gz, gx, gy + p, gz, 1f, 1f, 1f, 0.95f);
        line(lines, mv, gx, gy, gz - p, gx, gy, gz + p, 1f, 1f, 1f, 0.95f);
        var builtLines = lines.build();
        if (builtLines != null) BufferUploader.drawWithShader(builtLines);

        // Tip handles (cones/boxes for Move & Scale)
        if (mode != ModelWorkbenchScreen.ToolMode.ROTATE) {
            BufferBuilder tips = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            float h = scale * 0.085f;
            float tipLen = (mode == ModelWorkbenchScreen.ToolMode.MOVE) ? h * 2.2f : h * 1.4f;
            addFilledBox(tips, mv, gx + scale - h, gy - h, gz - h, gx + scale + tipLen, gy + h, gz + h, xr, xg, xb, 0.95f);
            addFilledBox(tips, mv, gx - h, gy + scale - h, gz - h, gx + h, gy + scale + tipLen, gz + h, yr, yg, yb, 0.95f);
            addFilledBox(tips, mv, gx - h, gy - h, gz + scale - h, gx + h, gy + h, gz + scale + tipLen, zr, zg, zb, 0.95f);
            var builtTips = tips.build();
            if (builtTips != null) BufferUploader.drawWithShader(builtTips);
        }
    }

    private static void drawCircle(BufferBuilder bb, Matrix4f mv, float cx, float cy, float cz, float radius, int axis,
                                   float r, float g, float b, float a) {
        int segs = 48;
        float prevX = 0, prevY = 0, prevZ = 0;
        for (int i = 0; i <= segs; i++) {
            double ang = (Math.PI * 2.0 * i) / segs;
            float c = (float) Math.cos(ang) * radius;
            float s = (float) Math.sin(ang) * radius;
            float x = cx, y = cy, z = cz;
            if (axis == 0) { y += c; z += s; }
            else if (axis == 1) { x += c; z += s; }
            else { x += c; y += s; }
            if (i > 0) line(bb, mv, prevX, prevY, prevZ, x, y, z, r, g, b, a);
            prevX = x; prevY = y; prevZ = z;
        }
    }

    private static void drawWireBox(Matrix4f mv, float x0, float y0, float z0, float x1, float y1, float z1,
                                    float r, float g, float b, float a) {
        Tesselator tess = Tesselator.getInstance();
        BufferBuilder bb = tess.begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        line(bb, mv, x0, y0, z0, x1, y0, z0, r, g, b, a);
        line(bb, mv, x1, y0, z0, x1, y0, z1, r, g, b, a);
        line(bb, mv, x1, y0, z1, x0, y0, z1, r, g, b, a);
        line(bb, mv, x0, y0, z1, x0, y0, z0, r, g, b, a);

        line(bb, mv, x0, y1, z0, x1, y1, z0, r, g, b, a);
        line(bb, mv, x1, y1, z0, x1, y1, z1, r, g, b, a);
        line(bb, mv, x1, y1, z1, x0, y1, z1, r, g, b, a);
        line(bb, mv, x0, y1, z1, x0, y1, z0, r, g, b, a);

        line(bb, mv, x0, y0, z0, x0, y1, z0, r, g, b, a);
        line(bb, mv, x1, y0, z0, x1, y1, z0, r, g, b, a);
        line(bb, mv, x1, y0, z1, x1, y1, z1, r, g, b, a);
        line(bb, mv, x0, y0, z1, x0, y1, z1, r, g, b, a);
        var built = bb.build();
        if (built != null) BufferUploader.drawWithShader(built);
    }

    private static void addFilledBox(BufferBuilder bb, Matrix4f mv,
                                     float x0, float y0, float z0, float x1, float y1, float z1,
                                     float r, float g, float b, float a) {
        quad(bb, mv, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, r, g, b, a);
        quad(bb, mv, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a);
        quad(bb, mv, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a);
        quad(bb, mv, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, r, g, b, a);
        quad(bb, mv, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, r, g, b, a);
        quad(bb, mv, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a);
    }

    private static void line(BufferBuilder bb, Matrix4f mv,
                             float x0, float y0, float z0, float x1, float y1, float z1,
                             float r, float g, float b, float a) {
        bb.addVertex(mv, x0, y0, z0).setColor(r, g, b, a);
        bb.addVertex(mv, x1, y1, z1).setColor(r, g, b, a);
    }

    private static void quad(BufferBuilder bb, Matrix4f mv,
                             float x0, float y0, float z0, float x1, float y1, float z1,
                             float x2, float y2, float z2, float x3, float y3, float z3,
                             float r, float g, float b, float a) {
        bb.addVertex(mv, x0, y0, z0).setColor(r, g, b, a);
        bb.addVertex(mv, x1, y1, z1).setColor(r, g, b, a);
        bb.addVertex(mv, x2, y2, z2).setColor(r, g, b, a);
        bb.addVertex(mv, x3, y3, z3).setColor(r, g, b, a);
    }

    // ==================== Projection & Picking Math ====================

    /** Projects a world position into GUI screen coordinates [sx, sy, ndcZ], or null if behind camera. */
    static float[] projectWorldToGui(double wx, double wy, double wz, int screenW, int screenH) {
        if (!hasValidMatrices) return null;
        Vector4f v = new Vector4f((float) (wx - lastCamX), (float) (wy - lastCamY), (float) (wz - lastCamZ), 1f);
        v.mul(LAST_VP);
        if (v.w <= 1e-4f) return null;
        float nx = v.x / v.w;
        float ny = v.y / v.w;
        float nz = v.z / v.w;
        float sx = (nx * 0.5f + 0.5f) * screenW;
        float sy = (0.5f - ny * 0.5f) * screenH;
        return new float[]{sx, sy, nz};
    }

    /** Picks which Gizmo axis (AXIS_X/Y/Z or AXIS_NONE) is under GUI mouse (mx, my). */
    static int pickGizmoAxis(double mx, double my, int screenW, int screenH,
                             Vector3f gizmoWorld, ModelWorkbenchScreen.ToolMode mode) {
        if (!hasValidMatrices || gizmoWorld == null) return AXIS_NONE;
        float gx = (float) (gizmoWorld.x - lastCamX);
        float gy = (float) (gizmoWorld.y - lastCamY);
        float gz = (float) (gizmoWorld.z - lastCamZ);
        float dist = (float) Math.sqrt(gx * gx + gy * gy + gz * gz);
        float scale = Math.max(0.28f, dist * 0.16f);

        float bestDist = 14.0f;
        int bestAxis = AXIS_NONE;

        if (mode == ModelWorkbenchScreen.ToolMode.ROTATE) {
            int segs = 36;
            for (int axis = AXIS_X; axis <= AXIS_Z; axis++) {
                float[] prev = null;
                for (int i = 0; i <= segs; i++) {
                    double ang = (Math.PI * 2.0 * i) / segs;
                    float c = (float) Math.cos(ang) * scale;
                    float s = (float) Math.sin(ang) * scale;
                    double wx = gizmoWorld.x, wy = gizmoWorld.y, wz = gizmoWorld.z;
                    if (axis == AXIS_X) { wy += c; wz += s; }
                    else if (axis == AXIS_Y) { wx += c; wz += s; }
                    else { wx += c; wy += s; }
                    float[] cur = projectWorldToGui(wx, wy, wz, screenW, screenH);
                    if (prev != null && cur != null) {
                        float d = distPointToSeg2D((float) mx, (float) my, prev[0], prev[1], cur[0], cur[1]);
                        if (d < bestDist) {
                            bestDist = d;
                            bestAxis = axis;
                        }
                    }
                    prev = cur;
                }
            }
        } else {
            float[] o = projectWorldToGui(gizmoWorld.x, gizmoWorld.y, gizmoWorld.z, screenW, screenH);
            if (o == null) return AXIS_NONE;
            double[][] tips = {
                    {gizmoWorld.x + scale * 1.15, gizmoWorld.y, gizmoWorld.z},
                    {gizmoWorld.x, gizmoWorld.y + scale * 1.15, gizmoWorld.z},
                    {gizmoWorld.x, gizmoWorld.y, gizmoWorld.z + scale * 1.15}
            };
            for (int a = 0; a < 3; a++) {
                float[] tip = projectWorldToGui(tips[a][0], tips[a][1], tips[a][2], screenW, screenH);
                if (tip == null) continue;
                float d = distPointToSeg2D((float) mx, (float) my, o[0], o[1], tip[0], tip[1]);
                if (d < bestDist) {
                    bestDist = d;
                    bestAxis = a + 1;
                }
            }
        }
        return bestAxis;
    }

    /**
     * Converts a 2D mouse delta (dx, dy) in GUI pixels into a signed world-unit scalar along {@code axisDir}
     * at {@code gizmoWorld}, matching intuitive Blockbench Gizmo dragging from any camera angle!
     */
    static float dragDeltaAlongAxis(double dx, double dy, int screenW, int screenH,
                                    Vector3f gizmoWorld, Vector3f axisDir) {
        if (!hasValidMatrices || gizmoWorld == null) return 0f;
        float[] p0 = projectWorldToGui(gizmoWorld.x, gizmoWorld.y, gizmoWorld.z, screenW, screenH);
        float[] p1 = projectWorldToGui(gizmoWorld.x + axisDir.x, gizmoWorld.y + axisDir.y, gizmoWorld.z + axisDir.z, screenW, screenH);
        if (p0 == null || p1 == null) return 0f;
        float sx = p1[0] - p0[0];
        float sy = p1[1] - p0[1];
        float lenSq = sx * sx + sy * sy;
        if (lenSq < 4.0f) return 0f;
        return (float) ((dx * sx + dy * sy) / lenSq);
    }

    /** Builds a world-space ray (origin + unit dir) through GUI mouse coordinate (mx, my). */
    static double[][] screenRay(double mx, double my, int screenW, int screenH) {
        if (!hasValidMatrices || screenW <= 0 || screenH <= 0) return null;
        float nx = (float) (mx / screenW) * 2f - 1f;
        float ny = 1f - (float) (my / screenH) * 2f;
        Vector4f near = new Vector4f(nx, ny, -1f, 1f).mul(LAST_INV_VP);
        Vector4f far = new Vector4f(nx, ny, 1f, 1f).mul(LAST_INV_VP);
        if (Math.abs(near.w) < 1e-6f || Math.abs(far.w) < 1e-6f) return null;
        near.div(near.w);
        far.div(far.w);
        Vector3f dir = new Vector3f(far.x - near.x, far.y - near.y, far.z - near.z);
        if (dir.lengthSquared() < 1e-10f) return null;
        dir.normalize();
        return new double[][]{
                {lastCamX + near.x, lastCamY + near.y, lastCamZ + near.z},
                {dir.x, dir.y, dir.z}
        };
    }

    /** Ray-AABB intersection returning hit distance >= 0 or -1 on miss. */
    static double intersectRayAabb(double[] orig, double[] dir, float[] box6) {
        double tMin = 0.0, tMax = 1e9;
        for (int i = 0; i < 3; i++) {
            double d = dir[i];
            double o = orig[i];
            double mn = box6[i];
            double mx = box6[i + 3];
            if (Math.abs(d) < 1e-9) {
                if (o < mn || o > mx) return -1.0;
            } else {
                double inv = 1.0 / d;
                double t1 = (mn - o) * inv;
                double t2 = (mx - o) * inv;
                if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
                tMin = Math.max(tMin, t1);
                tMax = Math.min(tMax, t2);
                if (tMin > tMax) return -1.0;
            }
        }
        return tMin >= 0.0 ? tMin : -1.0;
    }

    private static float distPointToSeg2D(float px, float py, float ax, float ay, float bx, float by) {
        float vx = bx - ax, vy = by - ay;
        float wx = px - ax, wy = py - ay;
        float c1 = vx * wx + vy * wy;
        if (c1 <= 0f) return (float) Math.hypot(px - ax, py - ay);
        float c2 = vx * vx + vy * vy;
        if (c2 <= c1) return (float) Math.hypot(px - bx, py - by);
        float t = c1 / c2;
        return (float) Math.hypot(px - (ax + t * vx), py - (ay + t * vy));
    }
}
