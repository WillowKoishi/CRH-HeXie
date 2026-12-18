package willow.train.hexie.custom.paint;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.RenderSubmission;

/** Camera, picking bounds and texture uploads shared by all three Free Paint viewports. */
public abstract class PaintViewport {
    public static final float MAX_ZOOM = 6.0f;
    public static final double SNAP_DURATION_MS = 260.0;

    private final float defaultYaw, defaultPitch, defaultZoom, minZoom;
    private float yaw, pitch, zoom, panX, panY;
    private boolean snapping;
    private long snapStartMs;
    private float fromYaw, fromPitch, fromZoom, fromPanX, fromPanY;
    private float toYaw, toPitch, toZoom, toPanX, toPanY;
    private boolean shadingEnabled = true;

    private int lastScreenX0, lastScreenY0, lastScreenX1, lastScreenY1;
    private float lastTargetScreenX, lastTargetScreenY, lastTargetScreenScale;
    private Mat4 lastModelTransform = Mat4.IDENTITY;
    private Mat4 lastInvModelTransform = Mat4.IDENTITY;
    private boolean hasValidMatrix;
    private long uploadedTexRev = -1L;
    private boolean texturesDirty = true;

    protected PaintViewport(float yaw, float pitch, float zoom, float minZoom) {
        this.yaw = this.defaultYaw = yaw;
        this.pitch = this.defaultPitch = pitch;
        this.zoom = this.defaultZoom = zoom;
        this.minZoom = minZoom;
    }

    public boolean isShadingEnabled() { return shadingEnabled; }
    public void toggleShading() { shadingEnabled = !shadingEnabled; }
    public void setShadingEnabled(boolean enabled) { shadingEnabled = enabled; }
    public float yaw() { return yaw; }
    public float pitch() { return pitch; }
    public float zoom() { return zoom; }
    public float panX() { return panX; }
    public float panY() { return panY; }
    public boolean isSnapping() { return snapping; }
    public boolean hasValidTarget() { return hasValidMatrix && lastTargetScreenScale > 1.0f; }
    public float lastTargetScreenX() { return lastTargetScreenX; }
    public float lastTargetScreenY() { return lastTargetScreenY; }
    public float lastTargetScreenScale() { return lastTargetScreenScale; }
    public int lastScreenX0() { return lastScreenX0; }
    public int lastScreenY0() { return lastScreenY0; }
    public int lastScreenX1() { return lastScreenX1; }
    public int lastScreenY1() { return lastScreenY1; }
    public Mat4 lastModelTransform() { return lastModelTransform; }
    public Mat4 lastInvModelTransform() { return lastInvModelTransform; }

    static float[] projectAxisScreenDir(Mat4 model, boolean valid, float ax, float ay, float az) {
        if (!valid) return new float[]{ax, -ay};
        Vec p0 = model.transformPosition(new Vec(0.5, 0.5, 0.5));
        Vec p1 = model.transformPosition(new Vec(0.5 + ax, 0.5 + ay, 0.5 + az));
        float sx = (float) (p1.x() - p0.x());
        float sy = (float) (p1.y() - p0.y());
        float len = (float) Math.hypot(sx, sy);
        if (len < 1e-4f) return new float[]{0.0f, 0.0f};
        return new float[]{sx / len, sy / len};
    }

    public float[] projectAxisScreenDir(float ax, float ay, float az) {
        return projectAxisScreenDir(lastModelTransform, hasValidMatrix, ax, ay, az);
    }

    public void orbit(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return;
        snapping = false;
        yaw = wrapDeg(yaw + (float) (dx * 0.72));
        pitch = clamp(pitch + (float) (dy * 0.62), -88.0f, 88.0f);
    }

    public void pan(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return;
        snapping = false;
        panX = clamp(panX + (float) dx, -140.0f, 140.0f);
        panY = clamp(panY + (float) dy, -140.0f, 140.0f);
    }

    public void zoom(double delta) {
        if (!Double.isFinite(delta)) return;
        snapping = false;
        float factor = delta > 0 ? 1.16f : (1.0f / 1.16f);
        zoom = clamp(zoom * factor, minZoom, MAX_ZOOM);
    }

    public void snapIsoReset() {
        snapIsoReset(System.currentTimeMillis());
    }

    public void snapIsoReset(long nowMs) {
        startSnap(defaultYaw, defaultPitch, defaultZoom, 0.0f, 0.0f, nowMs);
    }

    protected final void startSnap(float tYaw, float tPitch, float tZoom, float tPanX, float tPanY, long nowMs) {
        fromYaw = yaw;
        fromPitch = pitch;
        fromZoom = zoom;
        fromPanX = panX;
        fromPanY = panY;
        float diff = wrapDeg(tYaw - yaw);
        toYaw = yaw + diff;
        toPitch = tPitch;
        toZoom = tZoom;
        toPanX = tPanX;
        toPanY = tPanY;
        snapStartMs = nowMs;
        snapping = true;
    }

    public void tickSnap() {
        tickSnap(System.currentTimeMillis());
    }

    public void tickSnap(long nowMs) {
        if (!snapping) return;
        double t = (nowMs - snapStartMs) / SNAP_DURATION_MS;
        if (t <= 0.0) {
            yaw = wrapDeg(fromYaw);
            pitch = fromPitch;
            zoom = fromZoom;
            panX = fromPanX;
            panY = fromPanY;
            return;
        }
        if (t >= 1.0) {
            yaw = wrapDeg(toYaw);
            pitch = toPitch;
            zoom = toZoom;
            panX = toPanX;
            panY = toPanY;
            snapping = false;
            return;
        }
        float ease = (float) (1.0 - Math.pow(1.0 - t, 3.0));
        yaw = wrapDeg(lerp(ease, fromYaw, toYaw));
        pitch = lerp(ease, fromPitch, toPitch);
        zoom = lerp(ease, fromZoom, toZoom);
        panX = lerp(ease, fromPanX, toPanX);
        panY = lerp(ease, fromPanY, toPanY);
    }

    protected final void snapFace(PaintFace face, float verticalPitch, float targetZoom, long nowMs) {
        if (face == null) return;
        float targetYaw = switch (face) {
            case BACK -> 180.0f;
            case LEFT -> 90.0f;
            case RIGHT -> -90.0f;
            default -> 0.0f;
        };
        float targetPitch = switch (face) {
            case TOP -> verticalPitch;
            case BOTTOM -> -verticalPitch;
            default -> 0.0f;
        };
        startSnap(targetYaw, targetPitch, targetZoom, 0.0f, 0.0f, nowMs);
    }

    protected final boolean canPick(double x, double y, boolean includeFarEdge) {
        if (!hasValidMatrix || lastScreenX1 <= lastScreenX0 || lastScreenY1 <= lastScreenY0) return false;
        if (!Double.isFinite(x) || !Double.isFinite(y) || x < lastScreenX0 || y < lastScreenY0) return false;
        return includeFarEdge ? x <= lastScreenX1 && y <= lastScreenY1 : x < lastScreenX1 && y < lastScreenY1;
    }

    /** The same model matrix drives the entrance effect, axis display and inverse ray pick. */
    protected final void updateProjection(int screenWinX, int screenWinY, float uiScale,
                                          int vx, int vy, int vw, int vh, float scale, int footerHeight,
                                          float pivotX, float pivotY, float pivotZ) {
        if (vw <= 0 || vh <= 0) {
            this.lastScreenX0 = this.lastScreenY0 = this.lastScreenX1 = this.lastScreenY1 = 0;
            this.lastTargetScreenX = this.lastTargetScreenY = this.lastTargetScreenScale = 0.0f;
            this.lastModelTransform = Mat4.IDENTITY;
            this.lastInvModelTransform = Mat4.IDENTITY;
            this.hasValidMatrix = false;
            return;
        }
        float safeUiScale = Float.isFinite(uiScale) ? Math.max(0.01f, uiScale) : 1.0f;
        double minX = screenWinX + (vx + 1) * (double) safeUiScale;
        double minY = screenWinY + (vy + 1) * (double) safeUiScale;
        double maxX = screenWinX + (vx + vw - 1) * (double) safeUiScale;
        double maxY = screenWinY + (vy + vh - 1) * (double) safeUiScale;
        if (maxX <= minX || maxY <= minY) {
            this.lastScreenX0 = (int) Math.floor(screenWinX + vx * (double) safeUiScale);
            this.lastScreenY0 = (int) Math.floor(screenWinY + vy * (double) safeUiScale);
            this.lastScreenX1 = (int) Math.ceil(screenWinX + (vx + vw) * (double) safeUiScale);
            this.lastScreenY1 = (int) Math.ceil(screenWinY + (vy + vh) * (double) safeUiScale);
        } else {
            this.lastScreenX0 = (int) Math.floor(minX);
            this.lastScreenY0 = (int) Math.floor(minY);
            this.lastScreenX1 = (int) Math.ceil(maxX);
            this.lastScreenY1 = (int) Math.ceil(maxY);
        }

        float centerX = vx + vw * 0.5f + panX;
        float centerY = vy + (vh - footerHeight) * 0.5f + panY;

        this.lastTargetScreenX = screenWinX + centerX * safeUiScale;
        this.lastTargetScreenY = screenWinY + centerY * safeUiScale;
        this.lastTargetScreenScale = scale * safeUiScale;

        try {
            Mat4 localModel = Mat4.translation(centerX, centerY, 460.0)
                    .mul(Mat4.scale(scale, -scale, scale))
                    .mul(Mat4.rotationX(Math.toRadians(pitch)))
                    .mul(Mat4.rotationY(Math.toRadians(yaw)))
                    .mul(Mat4.translation(-pivotX, -pivotY, -pivotZ));
            Mat4 modelMat = (screenWinX == 0 && screenWinY == 0 && Math.abs(safeUiScale - 1.0f) < 1e-5f)
                    ? localModel
                    : Mat4.translation(screenWinX, screenWinY, 0.0)
                            .mul(Mat4.scale(safeUiScale, safeUiScale, 1.0))
                            .mul(localModel);
            this.lastModelTransform = modelMat;
            this.lastInvModelTransform = modelMat.invertAffine();
            this.hasValidMatrix = true;
        } catch (IllegalStateException | IllegalArgumentException ignored) {
            this.hasValidMatrix = false;
        }
    }

    public void markAllDirty() {
        texturesDirty = true;
    }

    /** An upload describes the complete preview. Avoid building it until something changes. */
    protected final RenderSubmission uploadTextures(
            long revision, String source, Supplier<List<DynamicTextureSpec>> build) {
        if (revision == uploadedTexRev && !texturesDirty) return null;
        List<DynamicTextureSpec> specs = build.get();
        if (specs.isEmpty()) return null;
        RenderSubmission.Builder submission = RenderSubmission.builder(source, revision, 0.0f);
        for (DynamicTextureSpec spec : specs) submission.addDynamicTexture(spec);
        uploadedTexRev = revision;
        texturesDirty = false;
        return submission.build();
    }

    protected static <F> List<DynamicTextureSpec> previewTextures(
            long revision, int size, Function<F, int[]> pixels, F[] faces, Function<F, String> materialId) {
        if (pixels == null || size <= 0) return List.of();
        List<DynamicTextureSpec> specs = new ArrayList<>(faces.length);
        for (F face : faces) {
            int[] argb = pixels.apply(face);
            if (argb == null || argb.length < (long) size * size) continue;
            specs.add(DynamicTextureSpec.tightTopDown(materialId.apply(face), revision,
                    size, size, argbToPreviewRgba(argb, size)));
        }
        return List.copyOf(specs);
    }

    /** Composites erased/transparent pixels over the studio checkerboard (verbatim from original FreePaint3DViewport). */
    public static byte[] argbToPreviewRgba(int[] argb, int size) {
        byte[] out = new byte[size * size * 4];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int i = y * size + x;
                int c = argb[i];
                int a = (c >>> 24) & 0xFF;
                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;
                if (a < 255) {
                    int bg = ((x + y) & 1) == 0 ? 0xC8 : 0xA2;
                    r = (r * a + bg * (255 - a)) / 255;
                    g = (g * a + bg * (255 - a)) / 255;
                    b = (b * a + bg * (255 - a)) / 255;
                    a = 255;
                }
                int o = i * 4;
                out[o] = (byte) r;
                out[o + 1] = (byte) g;
                out[o + 2] = (byte) b;
                out[o + 3] = (byte) a;
            }
        }
        return out;
    }

    static float wrapDeg(float deg) {
        float w = deg % 360.0f;
        if (w > 180.0f) w -= 360.0f;
        if (w < -180.0f) w += 360.0f;
        return w;
    }

    record QuadHit<Q extends PaintQuad>(Q quad, double u, double v) {}

    /**
     * Intersect every surface before checking whether it is paintable. A closer solid edge
     * must occlude the texture behind it. Ties are resolved in mesh order.
     */
    static <Q extends PaintQuad> QuadHit<Q> pickQuad(Mat4 invModelTransform, double screenMouseX,
                                                    double screenMouseY, Supplier<List<Q>> geometry) {
        if (invModelTransform == null || !Double.isFinite(screenMouseX) || !Double.isFinite(screenMouseY)) return null;
        Vec origin = invModelTransform.transformPosition(new Vec(screenMouseX, screenMouseY, 1500.0));
        Vec target = invModelTransform.transformPosition(new Vec(screenMouseX, screenMouseY, -500.0));
        if (!Double.isFinite(origin.x()) || !Double.isFinite(origin.y()) || !Double.isFinite(origin.z())
                || !Double.isFinite(target.x()) || !Double.isFinite(target.y()) || !Double.isFinite(target.z())) {
            return null;
        }
        Vec rawDir = target.sub(origin);
        double len = rawDir.length();
        if (!Double.isFinite(len) || len < 1e-6) return null;
        float ox = (float) origin.x(), oy = (float) origin.y(), oz = (float) origin.z();
        float dx = (float) (rawDir.x() / len), dy = (float) (rawDir.y() / len), dz = (float) (rawDir.z() / len);

        float bestT = Float.MAX_VALUE;
        Q nearest = null;
        float b1 = 0f, b2 = 0f;
        boolean second = false;
        for (Q q : geometry.get()) {
            float[] a = intersectTri(ox, oy, oz, dx, dy, dz,
                    q.x0(), q.y0(), q.z0(), q.x1(), q.y1(), q.z1(), q.x2(), q.y2(), q.z2());
            if (a != null && a[0] < bestT) {
                nearest = q;
                bestT = a[0];
                b1 = a[1];
                b2 = a[2];
                second = false;
            }
            float[] b = intersectTri(ox, oy, oz, dx, dy, dz,
                    q.x0(), q.y0(), q.z0(), q.x2(), q.y2(), q.z2(), q.x3(), q.y3(), q.z3());
            if (b != null && b[0] < bestT) {
                nearest = q;
                bestT = b[0];
                b1 = b[1];
                b2 = b[2];
                second = true;
            }
        }
        if (nearest == null) return null;
        float u1 = second ? nearest.u2() : nearest.u1(), u2 = second ? nearest.u3() : nearest.u2();
        float v1 = second ? nearest.v2() : nearest.v1(), v2 = second ? nearest.v3() : nearest.v2();
        // Preserve single precision on roof seams and double precision for wrapping omni UVs.
        if (nearest instanceof FreePaintRoofGeometry.Quad) {
            float b0 = 1f - b1 - b2;
            return new QuadHit<>(nearest, b0 * nearest.u0() + b1 * u1 + b2 * u2,
                    b0 * nearest.v0() + b1 * v1 + b2 * v2);
        }
        double b0 = 1.0 - b1 - b2;
        return new QuadHit<>(nearest, b0 * nearest.u0() + b1 * u1 + b2 * u2,
                b0 * nearest.v0() + b1 * v1 + b2 * v2);
    }

    /** Möller-Trumbore ray-triangle intersection returning {@code {t, b1, b2}} or {@code null}. */
    static float[] intersectTri(float ox, float oy, float oz,
                                float dx, float dy, float dz,
                                float ax, float ay, float az,
                                float bx, float by, float bz,
                                float cx, float cy, float cz) {
        float e1x = bx - ax, e1y = by - ay, e1z = bz - az;
        float e2x = cx - ax, e2y = cy - ay, e2z = cz - az;
        float px = dy * e2z - dz * e2y;
        float py = dz * e2x - dx * e2z;
        float pz = dx * e2y - dy * e2x;
        float det = e1x * px + e1y * py + e1z * pz;
        if (Math.abs(det) < 1e-7f) return null;
        float invDet = 1.0f / det;
        float tx = ox - ax, ty = oy - ay, tz = oz - az;
        float u = (tx * px + ty * py + tz * pz) * invDet;
        if (u < -1e-4f || u > 1.0001f) return null;
        float qx = ty * e1z - tz * e1y;
        float qy = tz * e1x - tx * e1z;
        float qz = tx * e1y - ty * e1x;
        float v = (dx * qx + dy * qy + dz * qz) * invDet;
        if (v < -1e-4f || u + v > 1.0001f) return null;
        float t = (e2x * qx + e2y * qy + e2z * qz) * invDet;
        if (t < 0.0f) return null;
        return new float[]{t, Math.max(0.0f, u), Math.max(0.0f, v)};
    }

    static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }

    static double clampDouble(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }

    static int clampInt(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    static float lerp(float t, float a, float b) {
        return a + (b - a) * t;
    }

    /**
     * Computes orthographic viewport {@code lookAt} using pure {@code :core} {@link Mat4} so that
     * {@code view * pivot = (+shiftUnitsX, -shiftUnitsY, 0)}.
     */
    public static Vec computeOrthoLookAt(double px, double py, double pz,
                                         float yawDeg, float pitchDeg,
                                         double shiftUnitsX, double shiftUnitsY) {
        Mat4 invRot = Mat4.rotationY(Math.toRadians(-yawDeg))
                .mul(Mat4.rotationX(Math.toRadians(-pitchDeg)));
        Vec v = invRot.transformDirection(new Vec(-shiftUnitsX, shiftUnitsY, 0.0));
        return new Vec(px + v.x(), py + v.y(), pz + v.z());
    }
}
