package willow.train.hexie.animation.part;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;

/**
 * Z4 pure-Java animation &amp; geometry emitter for the sliding electric platform screen door
 * ({@code electric_fence_door_block}), migrated verbatim from {@code ElectricFenceDoorRightModel}
 * (11 Blockbench cubes, 128x128 Box-UV) and {@code ElectricFenceDoorRenderer} (0..0.80 horizontal slide + RIGHT mirror).
 */
public final class ElectricFenceDoorEmitter {
    public static final String GEOMETRY_ID = "hexie:electric_fence_door_leaf_model";
    public static final String MATERIAL_ID = "tex:hexie:textures/block/electric_fence/electric_fence_door_texture.png";
    public static final float MIN_OFFSET = 0.0f;
    public static final float MAX_OFFSET = 0.80f;
    /** Exact per-frame step constant verbatim from {@code ElectricFenceDoorRenderer.STEP}. */
    public static final float STEP = 0.005f;
    public static final float TICK_STEP = 0.04f; // 0.80 blocks over 20 ticks (1s)

    private static volatile ProceduralMeshSpec cachedLeafMesh;

    private ElectricFenceDoorEmitter() {}

    /** Advances sliding door offset by verbatim {@link #STEP} ({@code 0.005f}) within {@code [0.0f, 0.80f]}. */
    public static float stepOffset(float currentOffset, boolean open) {
        if (open) {
            return currentOffset < MAX_OFFSET ? Math.min(MAX_OFFSET, currentOffset + STEP) : MAX_OFFSET;
        }
        return currentOffset > MIN_OFFSET ? Math.max(MIN_OFFSET, currentOffset - STEP) : MIN_OFFSET;
    }

    /** Advances sliding door offset by one 20Hz logic tick toward open (0.80) or closed (0.00). */
    public static float stepOffsetPerTick(float currentOffset, boolean open) {
        float target = open ? MAX_OFFSET : MIN_OFFSET;
        float delta = target - currentOffset;
        if (Math.abs(delta) <= TICK_STEP) return target;
        return currentOffset + Math.copySign(TICK_STEP, delta);
    }

    /** Returns the canonical 11-cube Blockbench {@link ProceduralMeshSpec} (132 triangles, cached immutable). */
    public static ProceduralMeshSpec leafMesh() {
        ProceduralMeshSpec m = cachedLeafMesh;
        if (m != null) return m;
        m = buildLeafMesh();
        cachedLeafMesh = m;
        return m;
    }

    /** Merges lower and upper block/sky light levels for electric fence door rendering. */
    public static InstanceParams mergeDoorLight(int blockLight, int skyLight, int aboveBlockLight, int aboveSkyLight) {
        return InstanceParams.DEFAULT.withLightOverrides(
                Math.max(blockLight, aboveBlockLight),
                Math.max(skyLight, aboveSkyLight));
    }

    /** Emits one sliding door {@link ActionGroupFrame} at a static/single offset. */
    public static ActionGroupFrame buildFrame(long groupId, Cell cell, Face facing, boolean rightHinge, float slideOffset) {
        return buildFrame(groupId, cell, facing, rightHinge, slideOffset, slideOffset, InstanceParams.DEFAULT);
    }

    /** Emits one sliding door {@link ActionGroupFrame} with 20Hz {@code (prevOffset, currOffset)} interpolation. */
    public static ActionGroupFrame buildFrame(long groupId, Cell cell, Face facing, boolean rightHinge,
                                              float prevSlideOffset, float slideOffset) {
        return buildFrame(groupId, cell, facing, rightHinge, prevSlideOffset, slideOffset, InstanceParams.DEFAULT);
    }

    /** Emits one sliding door {@link ActionGroupFrame} with explicit {@link InstanceParams}. */
    public static ActionGroupFrame buildFrame(long groupId, Cell cell, Face facing, boolean rightHinge, float slideOffset,
                                              InstanceParams params) {
        return buildFrame(groupId, cell, facing, rightHinge, slideOffset, slideOffset, params);
    }

    /** Emits one sliding door {@link ActionGroupFrame} with 20Hz {@code (prevSlideOffset, slideOffset)} interpolation. */
    public static ActionGroupFrame buildFrame(long groupId, Cell cell, Face facing, boolean rightHinge,
                                              float prevSlideOffset, float slideOffset, InstanceParams params) {
        double yRotDeg = -oppositeYRotDeg(facing) + 180.0;
        RenderPose rootPose = RenderPose.rigid(
                new Vec(cell.x() + 0.5, cell.y() - 0.5, cell.z() + 0.5),
                Quat.rotationY(Math.toRadians(yRotDeg)));
        RenderPose mirrorPose = rightHinge
                ? RenderPose.mirrored(new Vec(0.0, 0.0, 0.0), Quat.IDENTITY, true, false, false)
                : RenderPose.IDENTITY;
        RenderPose basePose = rootPose.compose(mirrorPose);
        RenderPose worldPose = basePose.compose(RenderPose.translated(slideOffset, 0.0, 0.0));
        Optional<RenderPose> prevOpt = Math.abs(slideOffset - prevSlideOffset) > 1e-6f
                ? Optional.of(basePose.compose(RenderPose.translated(prevSlideOffset, 0.0, 0.0)))
                : Optional.empty();
        return new ActionGroupFrame(
                groupId,
                ActionGroupFrame.ROOT_PARENT,
                ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                1L,
                worldPose,
                prevOpt,
                List.of(ModelPartRef.of(GEOMETRY_ID, MATERIAL_ID)),
                params != null ? params : InstanceParams.DEFAULT);
    }

    private static double oppositeYRotDeg(Face facing) {
        return switch (facing) {
            case SOUTH -> 180.0; // opposite = NORTH -> 180
            case WEST -> -90.0;  // opposite = EAST -> -90
            case EAST -> 90.0;   // opposite = WEST -> 90
            default -> 0.0;      // opposite = SOUTH -> 0
        };
    }

    private static ProceduralMeshSpec buildLeafMesh() {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(132);
        int[] fid = {0};
        Mat4 rootFlip = Mat4.translation(0.0, 2.0, 0.0).mul(Mat4.scale(1.0, -1.0, 1.0));
        Mat4 boneMat = rootFlip.mul(Mat4.translation(-8.0 / 16.0, 24.0 / 16.0, -9.0 / 16.0));

        // Direct children of bone (5 boxes)
        addBox(tris, fid, boneMat, 30, 2,   0.5f, -2.0f,  2.5f,  15.0f,  0.5f,  1.0f, 128f, 128f);
        addBox(tris, fid, boneMat, 0,  110, 0.5f, -19.5f, 2.9f,  15.0f, 17.5f,  0.2f, 128f, 128f);
        addBox(tris, fid, boneMat, 0,  29,  0.25f,-20.0f, 2.5f,  17.5f,  0.5f,  1.0f, 128f, 128f);
        addBox(tris, fid, boneMat, 0,  18,  0.0f, -5.0f,  3.5f,  19.0f,  1.0f,  2.0f, 128f, 128f);
        addBox(tris, fid, boneMat, 0,  21,  0.0f, -6.0f,  3.5f,  19.0f,  1.0f, 1.475f, 128f, 128f);

        // cube_r1
        Mat4 r1 = boneMat.mul(partPoseMat(1.0f, -5.425f, 5.025f, 0.48f, 0.0f, 0.0f));
        addBox(tris, fid, r1, 0, 23, -1.0f, -0.525f, -0.275f, 19.0f, 1.125f, 0.5f, 128f, 128f);

        // cube_r2
        Mat4 r2 = boneMat.mul(partPoseMat(18.75f, 0.0f, -1.0f, 0.0f, 0.0f, -1.5708f));
        addBox(tris, fid, r2, 29, 4, 19.5f, -1.0f, 3.5f, 3.5f, 0.25f, 1.0f, 128f, 128f);

        // cube_r3 (2 boxes)
        Mat4 r3 = boneMat.mul(partPoseMat(1.0f, 0.0f, -1.0f, 0.0f, 0.0f, -1.5708f));
        addBox(tris, fid, r3, 0, 82,  19.5f, -1.0f, 3.5f,  3.5f, 0.25f, 1.0f, 128f, 128f);
        addBox(tris, fid, r3, 0, 108,  1.5f, -1.0f, 3.5f, 18.0f, 0.5f,  1.0f, 128f, 128f);

        // cube_r4
        Mat4 r4 = boneMat.mul(partPoseMat(16.5f, 0.0f, -1.0f, 0.0f, 0.0f, -1.5708f));
        addBox(tris, fid, r4, 0, 25, 1.5f, -1.0f, 3.5f, 18.0f, 0.5f, 1.0f, 128f, 128f);

        // cube_r5
        Mat4 r5 = boneMat.mul(partPoseMat(9.0f, -22.5f, 3.0f, -0.7854f, 0.0f, 0.0f));
        addBox(tris, fid, r5, 30, 0, -8.75f, -0.3f, -0.3f, 17.5f, 0.6f, 0.6f, 128f, 128f);

        return new ProceduralMeshSpec(GEOMETRY_ID, 1L, tris);
    }

    private static Mat4 partPoseMat(float ox, float oy, float oz, float rx, float ry, float rz) {
        Mat4 m = Mat4.translation(ox / 16.0, oy / 16.0, oz / 16.0);
        if (rz != 0f) m = m.mul(Mat4.rotationZ(rz));
        if (ry != 0f) m = m.mul(Mat4.rotationY(ry));
        if (rx != 0f) m = m.mul(Mat4.rotationX(rx));
        return m;
    }

    private static void addBox(List<ProceduralMeshSpec.Tri> out, int[] fid, Mat4 m,
                               float u, float v, float x, float y, float z,
                               float dx, float dy, float dz, float texW, float texH) {
        double x0 = x / 16.0, y0 = y / 16.0, z0 = z / 16.0;
        double x1 = (x + dx) / 16.0, y1 = (y + dy) / 16.0, z1 = (z + dz) / 16.0;
        boolean flips = m.determinant3x3() < 0.0;
        emitFace(out, fid, m, flips, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1,
                (u + dz + dx) / texW, (v + dz) / texH, (u + dz + dx + dz) / texW, (v + dz + dy) / texH);
        emitFace(out, fid, m, flips, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0,
                u / texW, (v + dz) / texH, (u + dz) / texW, (v + dz + dy) / texH);
        emitFace(out, fid, m, flips, x1, y0, z1, x0, y0, z1, x0, y0, z0, x1, y0, z0,
                (u + dz) / texW, v / texH, (u + dz + dx) / texW, (v + dz) / texH);
        emitFace(out, fid, m, flips, x1, y1, z0, x0, y1, z0, x0, y1, z1, x1, y1, z1,
                (u + dz + dx) / texW, (v + dz) / texH, (u + dz + dx + dx) / texW, v / texH);
        emitFace(out, fid, m, flips, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0,
                (u + dz) / texW, (v + dz) / texH, (u + dz + dx) / texW, (v + dz + dy) / texH);
        emitFace(out, fid, m, flips, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1,
                (u + dz + dx + dz) / texW, (v + dz) / texH, (u + dz + dx + dz + dx) / texW, (v + dz + dy) / texH);
    }

    private static void emitFace(List<ProceduralMeshSpec.Tri> out, int[] fid, Mat4 m, boolean flips,
                                 double x0, double y0, double z0, double x1, double y1, double z1,
                                 double x2, double y2, double z2, double x3, double y3, double z3,
                                 float u0, float v0, float u1, float v1) {
        Vec p0 = m.transformPosition(new Vec(x0, y0, z0));
        Vec p1 = m.transformPosition(new Vec(x1, y1, z1));
        Vec p2 = m.transformPosition(new Vec(x2, y2, z2));
        Vec p3 = m.transformPosition(new Vec(x3, y3, z3));
        Vec e1 = p1.sub(p0);
        Vec e2 = p2.sub(p0);
        Vec rawN = flips ? e2.cross(e1) : e1.cross(e2);
        double len = rawN.length();
        Vec n = len > 1e-12 ? rawN.scale(1.0 / len) : new Vec(0, 1, 0);
        if (flips) {
            out.add(new ProceduralMeshSpec.Tri(fid[0],
                    p0.x(), p0.y(), p0.z(), n.x(), n.y(), n.z(), u1, v0,
                    p2.x(), p2.y(), p2.z(), n.x(), n.y(), n.z(), u0, v1,
                    p1.x(), p1.y(), p1.z(), n.x(), n.y(), n.z(), u0, v0,
                    MATERIAL_ID, 0xFFFFFFFF, true));
            out.add(new ProceduralMeshSpec.Tri(fid[0]++,
                    p0.x(), p0.y(), p0.z(), n.x(), n.y(), n.z(), u1, v0,
                    p3.x(), p3.y(), p3.z(), n.x(), n.y(), n.z(), u1, v1,
                    p2.x(), p2.y(), p2.z(), n.x(), n.y(), n.z(), u0, v1,
                    MATERIAL_ID, 0xFFFFFFFF, true));
        } else {
            out.add(new ProceduralMeshSpec.Tri(fid[0],
                    p0.x(), p0.y(), p0.z(), n.x(), n.y(), n.z(), u1, v0,
                    p1.x(), p1.y(), p1.z(), n.x(), n.y(), n.z(), u0, v0,
                    p2.x(), p2.y(), p2.z(), n.x(), n.y(), n.z(), u0, v1,
                    MATERIAL_ID, 0xFFFFFFFF, true));
            out.add(new ProceduralMeshSpec.Tri(fid[0]++,
                    p0.x(), p0.y(), p0.z(), n.x(), n.y(), n.z(), u1, v0,
                    p2.x(), p2.y(), p2.z(), n.x(), n.y(), n.z(), u0, v1,
                    p3.x(), p3.y(), p3.z(), n.x(), n.y(), n.z(), u1, v1,
                    MATERIAL_ID, 0xFFFFFFFF, true));
        }
    }
}
