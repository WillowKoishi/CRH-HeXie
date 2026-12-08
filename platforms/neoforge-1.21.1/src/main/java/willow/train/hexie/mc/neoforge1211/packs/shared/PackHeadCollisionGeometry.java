package willow.train.hexie.mc.neoforge1211.packs.shared;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog.HeadShellKind;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 adapter delegating all head/end-face collision shells, floor clip shapes,
 * CRH1A nose timeline math, and ray-picking geometry to pure-Java {@link PackHeadGeometryCatalog}
 * and {@link HeadLayoutMath}. (Plate/head-number surface emission lives in {@code HeadPlateSurfaceEmitter}.)
 */
public final class PackHeadCollisionGeometry {
    public static final String CRH1_ANIM_FROM = "CRH1HeadAnimationFrom";
    public static final String CRH1_ANIM_START = "CRH1HeadAnimationStart";
    public static final String CRH1_ANIM_TARGET = "CRH1HeadAnimationTarget";
    public static final double CRH1_ANIM_DURATION = PackHeadGeometryCatalog.CRH1A_ANIM_DURATION;
    public static final double CRH1_ANIM_EXTENSION = PackHeadGeometryCatalog.CRH1A_ANIM_EXTENSION;

    public enum Crh1aHeadPickKind { NONE, COVER, COUPLER_HEAD }

    public record Crh1aPickHit(Crh1aHeadPickKind kind, Vec3 point, Vec3 normal) {}

    private static final VoxelShape[][] CRH2A_FLOOR_SHAPES = buildCrh2aFloorShapes();
    private static final Map<Integer, List<AABB>> SHELL_CACHE = new ConcurrentHashMap<>();

    private PackHeadCollisionGeometry() {}

    // ---- CRH1A Head Animation Timeline ----

    public static float crh1HeadProgress(boolean opened, CompoundTag data, double time) {
        boolean targetOpen = data != null && data.contains(CRH1_ANIM_TARGET, Tag.TAG_BYTE)
                ? data.getBoolean(CRH1_ANIM_TARGET)
                : opened;
        if (data == null || !data.contains(CRH1_ANIM_FROM, Tag.TAG_ANY_NUMERIC)
                || !data.contains(CRH1_ANIM_START, Tag.TAG_ANY_NUMERIC)) {
            return targetOpen ? 1.0f : 0.0f;
        }
        return PackHeadGeometryCatalog.crh1aProgress(
                data.getFloat(CRH1_ANIM_FROM), data.getLong(CRH1_ANIM_START), targetOpen, time);
    }

    public static float crh1HeadProgress(float from, long startTick, boolean targetOpen, double time) {
        return PackHeadGeometryCatalog.crh1aProgress(from, startTick, targetOpen, time);
    }

    public static float crh1Withdraw(float progress) { return PackHeadGeometryCatalog.crh1aWithdraw(progress); }
    public static float crh1Open(float progress) { return PackHeadGeometryCatalog.crh1aOpen(progress); }
    public static float crh1Extension(float progress) { return PackHeadGeometryCatalog.crh1aExtension(progress); }

    // ---- Head Floor & Static Shell Boxes ----

    public static VoxelShape crh2aHeadFloor(int part, Direction facing) {
        if (!HeadLayoutMath.isValidPart45(part)) return Shapes.block();
        VoxelShape s = CRH2A_FLOOR_SHAPES[norm(facing).get2DDataValue()][part];
        return s != null ? s : Shapes.block();
    }

    public static List<AABB> playerShellBoxes(HeadShellKind kind, Direction facing) {
        return playerShellBoxes(kind, facing, false, true);
    }

    public static List<AABB> playerShellBoxes(HeadShellKind kind, Direction facing, boolean doorOpen, boolean ac) {
        Direction f = norm(facing);
        boolean openFlag = kind == HeadShellKind.CARRIAGE25G_ENDFACE && doorOpen;
        boolean acFlag = kind != HeadShellKind.CARRIAGE25G_ENDFACE || ac;
        int key = (kind.ordinal() << 4) | (openFlag ? 8 : 0) | (acFlag ? 4 : 0) | f.get2DDataValue();
        return SHELL_CACHE.computeIfAbsent(key, ignored -> toMcAabbs(
                PackHeadGeometryCatalog.playerShellBoxes(kind, NeoForgeLevelBlockSpace.toFace(f), openFlag, acFlag)));
    }

    public static List<AABB> crh2aHeadBoxes(Direction facing) {
        return playerShellBoxes(HeadShellKind.CRH2A_HEAD, facing);
    }

    public static List<AABB> crh1aHeadShellBoxes(Direction facing) {
        return playerShellBoxes(HeadShellKind.CRH1A_HEAD, facing);
    }

    public static List<AABB> crh1aEndFaceShellBoxes(Direction facing) {
        return playerShellBoxes(HeadShellKind.CRH1A_ENDFACE, facing);
    }

    public static List<AABB> ss7dHeadShellBoxes(Direction facing) {
        return playerShellBoxes(HeadShellKind.SS7D_HEAD, facing);
    }

    public static List<AABB> crh2aEndFaceBoxes(Direction facing) {
        return playerShellBoxes(HeadShellKind.CRH2A_ENDFACE, facing);
    }

    public static List<AABB> carriage25gEndFaceBoxes(Direction facing, boolean doorOpen, boolean ac) {
        return playerShellBoxes(HeadShellKind.CARRIAGE25G_ENDFACE, facing, doorOpen, ac);
    }

    public static AABB headRenderBounds(HeadShellKind kind, Direction facing) {
        return toMcAabb(PackHeadGeometryCatalog.headRenderBounds(kind, toFace(facing)));
    }

    public static AABB controlBounds(HeadShellKind kind, Direction facing) {
        return toMcAabb(PackHeadGeometryCatalog.controlBounds(kind, toFace(facing)));
    }

    // ---- Ray Picking (delegated 1:1 to PackHeadGeometryCatalog) ----

    public static boolean hitSs7dPlate(BlockPos root, Direction facing, boolean sidePlates, Vec3 from, Vec3 to) {
        return PackHeadGeometryCatalog.hitSs7dPlate(toFace(facing), sidePlates, toLocalVec(root, from), toLocalVec(root, to));
    }

    /** Returns block-local ray hit (relative to {@code root}) against SS7D coupler or number plates. */
    public static Optional<PackHeadGeometryCatalog.RayHit> pickSs7dHead(
            BlockPos root, Direction facing, boolean sidePlates, Vec3 from, Vec3 to) {
        return PackHeadGeometryCatalog.pickSs7dHead(toFace(facing), sidePlates, toLocalVec(root, from), toLocalVec(root, to));
    }

    /** Returns world-space CRH1A nose pick hit distinguishing cover vs telescoping Scharfenberg coupler. */
    public static Crh1aPickHit pickCrh1aHead(BlockPos root, Direction facing, float progress, Vec3 from, Vec3 to) {
        Optional<PackHeadGeometryCatalog.RayHit> hit = PackHeadGeometryCatalog.pickCrh1aHead(
                toFace(facing), progress, toLocalVec(root, from), toLocalVec(root, to));
        if (hit.isEmpty()) return new Crh1aPickHit(Crh1aHeadPickKind.NONE, Vec3.ZERO, Vec3.ZERO);
        PackHeadGeometryCatalog.RayHit h = hit.get();
        Crh1aHeadPickKind kind = PackHeadGeometryCatalog.TAG_COVER.equals(h.partTag())
                ? Crh1aHeadPickKind.COVER : Crh1aHeadPickKind.COUPLER_HEAD;
        return new Crh1aPickHit(kind, toMcVec(h.point()).add(root.getX(), root.getY(), root.getZ()), toMcVec(h.normal()));
    }

    /** Returns block-local ray hit (relative to {@code root}) against Carriage25G end-face door, coupler, or wall. */
    public static Optional<PackHeadGeometryCatalog.RayHit> pickCarriage25gEndFace(
            BlockPos root, Direction facing, float doorProgress, boolean hasAdapter, Vec3 from, Vec3 to) {
        return PackHeadGeometryCatalog.pickCarriage25gEndFace(
                toFace(facing), doorProgress, hasAdapter, toLocalVec(root, from), toLocalVec(root, to));
    }

    public static boolean isCarriage25gDoorHit(
            BlockPos root, Direction facing, float doorProgress, boolean hasAdapter, Vec3 from, Vec3 to) {
        return PackHeadGeometryCatalog.isCarriage25gDoorHit(
                toFace(facing), doorProgress, hasAdapter, toLocalVec(root, from), toLocalVec(root, to));
    }

    // ---- Layout Offsets & Coordinate Conversions ----

    public static BlockPos offset6(int part, Direction facing) {
        Cell c = HeadLayoutMath.offset6(part, toFace(facing));
        return new BlockPos(c.x(), c.y(), c.z());
    }

    public static BlockPos offset45(int part, Direction facing) {
        Cell c = HeadLayoutMath.offset45(part, toFace(facing));
        return new BlockPos(c.x(), c.y(), c.z());
    }

    public static Vec3 rotatePoint(Vec3 point, Direction facing) {
        return toMcVec(HeadLayoutMath.rotatePoint(new Vec(point.x, point.y, point.z), toFace(facing)));
    }

    public static AABB rotateBox(AABB box, Direction facing) {
        return toMcAabb(HeadLayoutMath.rotateBox(
                new willow.train.hexie.base.spatial.model.AABB(
                        box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ),
                toFace(facing)));
    }

    public static AABB toMcAabb(willow.train.hexie.base.spatial.model.AABB b) {
        return new AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
    }

    public static List<AABB> toMcAabbs(List<willow.train.hexie.base.spatial.model.AABB> boxes) {
        return boxes.stream().map(PackHeadCollisionGeometry::toMcAabb).toList();
    }

    private static VoxelShape[][] buildCrh2aFloorShapes() {
        VoxelShape[][] shapes = new VoxelShape[4][HeadLayoutMath.HEAD45_PARTS];
        for (Direction d : Direction.Plane.HORIZONTAL) {
            Face f = NeoForgeLevelBlockSpace.toFace(d);
            int idx = d.get2DDataValue();
            for (int part = 0; part < HeadLayoutMath.HEAD45_PARTS; part++) {
                shapes[idx][part] = PackCollisionShapes.toVoxelShape(PackHeadGeometryCatalog.crh2aFloorBoxes(part, f));
            }
        }
        return shapes;
    }

    private static Vec3 toMcVec(Vec v) { return new Vec3(v.x(), v.y(), v.z()); }

    private static Vec toLocalVec(BlockPos root, Vec3 worldPt) {
        return new Vec(worldPt.x - root.getX(), worldPt.y - root.getY(), worldPt.z - root.getZ());
    }

    private static Direction norm(Direction d) {
        return d == null || !d.getAxis().isHorizontal() ? Direction.NORTH : d;
    }

    private static Face toFace(Direction d) {
        return NeoForgeLevelBlockSpace.toFace(norm(d));
    }
}
