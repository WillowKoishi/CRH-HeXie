package willow.train.hexie.custom.paint;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.FreePaintEntranceEngine.VertexDeformer;
import willow.train.hexie.custom.paint.FreePaintEntranceEngine.WorldAnchor;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;

/** Per-frame geometry. The animation clock, sound cues and camera belong to the entrance engine. */
abstract class PaintEntranceMesh {
    record Grid(int u, int v) {}
    record Bounds(float minX, float maxX, float minY, float maxY, float minZ, float maxZ) {
        static Bounds of(List<? extends PaintQuad> quads) {
            if (quads.isEmpty()) return null;
            float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
            float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
            float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
            for (var q : quads) {
                minX = Math.min(minX, Math.min(Math.min(q.x0(), q.x1()), Math.min(q.x2(), q.x3())));
                maxX = Math.max(maxX, Math.max(Math.max(q.x0(), q.x1()), Math.max(q.x2(), q.x3())));
                minY = Math.min(minY, Math.min(Math.min(q.y0(), q.y1()), Math.min(q.y2(), q.y3())));
                maxY = Math.max(maxY, Math.max(Math.max(q.y0(), q.y1()), Math.max(q.y2(), q.y3())));
                minZ = Math.min(minZ, Math.min(Math.min(q.z0(), q.z1()), Math.min(q.z2(), q.z3())));
                maxZ = Math.max(maxZ, Math.max(Math.max(q.z0(), q.z1()), Math.max(q.z2(), q.z3())));
            }
            return new Bounds(minX, maxX, minY, maxY, minZ, maxZ);
        }
    }

    enum Profile {
        PANEL("fp_panel", new Grid(4, 4), new Grid(14, 14), new Grid(8, 8), new Grid(3, 3),
                0.45f, 0.72f, 1.20f, 1.10f),
        ROOF("fp_roof", new Grid(2, 2), new Grid(10, 4), new Grid(4, 2), new Grid(2, 2),
                0.58f, 0.82f, 1.35f, 1.25f),
        OMNI("fp_omni", new Grid(2, 2), new Grid(6, 6), new Grid(4, 4), new Grid(2, 2),
                0.50f, 0.76f, 1.25f, 1.15f);

        final String id;
        final Grid morph, twist, step, vanish;
        final float ringRadius, ringGrowth, crashSide, crashBottom;

        Profile(String id, Grid morph, Grid twist, Grid step, Grid vanish,
                float ringRadius, float ringGrowth, float crashSide, float crashBottom) {
            this.id = id;
            this.morph = morph;
            this.twist = twist;
            this.step = step;
            this.vanish = vanish;
            this.ringRadius = ringRadius;
            this.ringGrowth = ringGrowth;
            this.crashSide = crashSide;
            this.crashBottom = crashBottom;
        }
    }

    final Profile profile;
    final int height;
    final boolean shaded;
    final float pivotY;
    final List<Tri> triangles = new ArrayList<>();

    private PaintEntranceMesh(Profile profile, int height, boolean shaded, float pivotY) {
        this.profile = profile;
        this.height = height;
        this.shaded = shaded;
        this.pivotY = pivotY;
    }

    abstract Bounds bounds();
    abstract float[] center(WorldAnchor anchor, int width);
    abstract void rigid(Mat4 mat, float r, float g, float b, float alpha);
    abstract void deform(VertexDeformer deform, Grid grid, float r, float g, float b, float alpha);

    final void rigid(Mat4 mat) {
        rigid(mat, 1f, 1f, 1f, 1f);
    }

    final void deform(VertexDeformer deform, Grid grid) {
        deform(deform, grid, 1f, 1f, 1f, 1f);
    }

    Vec project(WorldAnchor anchor, int width, float x, float y, float z) {
        return anchor.projectCanonicalRoofToGui(x, y, z, width, height);
    }

    float centerZ() {
        return 0.5f;
    }

    final Mat4 matrix(float x, float y, float scale, float yaw, float pitch, float roll) {
        return scaledMatrix(x, y, scale, scale, scale, yaw, pitch, roll);
    }

    final Mat4 scaledMatrix(float x, float y, float sx, float sy, float sz, float yaw, float pitch, float roll) {
        return profile == Profile.ROOF
                ? FreePaintEntranceEngine.buildScaledRoofMatrix(x, y, 460f, sx, sy, sz, yaw, pitch, roll, pivotY)
                : FreePaintEntranceEngine.buildScaledPanelMatrix(x, y, 460f, sx, sy, sz, yaw, pitch, roll);
    }

    static final class Panel extends PaintEntranceMesh {
        private final float thickness;
        private final double minN, maxN;

        Panel(int height, boolean shaded, float thickness, float depthOffset) {
            super(Profile.PANEL, height, shaded, 0.5f);
            this.thickness = thickness;
            var geometry = PanelConfig.DEFAULT.withGeometry(thickness, depthOffset);
            minN = geometry.minAlongNormal();
            maxN = geometry.maxAlongNormal();
        }

        @Override Bounds bounds() {
            return new Bounds(0f, 1f, 0f, 1f, (float) minN, (float) maxN);
        }

        @Override float[] center(WorldAnchor anchor, int width) {
            return anchor.resolveCenterAndScale(minN, maxN, width, height);
        }

        @Override float centerZ() {
            return (float) ((minN + maxN) * 0.5);
        }

        @Override Vec project(WorldAnchor anchor, int width, float x, float y, float z) {
            return anchor.projectCanonicalToGui(x, y, z, width, height);
        }

        @Override void rigid(Mat4 mat, float r, float g, float b, float alpha) {
            FreePaintEntranceEngine.appendRigidPanelTris(triangles, height, shaded, mat, thickness, minN, maxN,
                    r, g, b, alpha);
        }

        @Override void deform(VertexDeformer deform, Grid grid, float r, float g, float b, float alpha) {
            FreePaintEntranceEngine.appendDeformedPanelTris(triangles, height, shaded, deform, grid.u, grid.v,
                    thickness, minN, maxN, r, g, b, alpha);
        }
    }

    static final class Roof extends PaintEntranceMesh {
        private final List<FreePaintRoofGeometry.Quad> quads;
        private final RoofConfig config;

        Roof(int height, boolean shaded, RoofConfig config, boolean cutout) {
            super(Profile.ROOF, height, shaded, FreePaintRoofViewportController.pivotY(config));
            this.config = config;
            quads = FreePaintRoofGeometry.buildQuads(Face.SOUTH, config, cutout);
        }

        @Override Bounds bounds() {
            return Bounds.of(quads);
        }

        @Override float[] center(WorldAnchor anchor, int width) {
            return anchor.resolveRoofCenterAndScale(pivotY, width, height);
        }

        @Override float centerZ() {
            return FreePaintRoofViewportController.PIVOT_Z;
        }

        @Override void rigid(Mat4 mat, float r, float g, float b, float alpha) {
            FreePaintEntranceEngine.appendRigidRoofTris(triangles, height, shaded, quads, config, mat, r, g, b, alpha);
        }

        @Override void deform(VertexDeformer deform, Grid grid, float r, float g, float b, float alpha) {
            FreePaintEntranceEngine.appendDeformedRoofTris(triangles, height, shaded, quads, config, deform,
                    grid.u, grid.v, r, g, b, alpha);
        }
    }

    static final class Omni extends PaintEntranceMesh {
        private final List<FreePaintOmniGeometry.Quad> quads;

        Omni(int height, boolean shaded, OmniConfig config) {
            super(Profile.OMNI, height, shaded, 0.5f);
            quads = FreePaintOmniGeometry.buildQuads(Face.SOUTH, config);
        }

        @Override Bounds bounds() {
            return Bounds.of(quads);
        }

        @Override float[] center(WorldAnchor anchor, int width) {
            return anchor.resolveOmniCenterAndScale(width, height);
        }

        @Override void rigid(Mat4 mat, float r, float g, float b, float alpha) {
            FreePaintEntranceEngine.appendRigidOmniTris(triangles, height, shaded, quads, mat, r, g, b, alpha);
        }

        @Override void deform(VertexDeformer deform, Grid grid, float r, float g, float b, float alpha) {
            FreePaintEntranceEngine.appendDeformedOmniTris(triangles, height, shaded, quads, deform, grid.u, grid.v,
                    r, g, b, alpha);
        }
    }
}
