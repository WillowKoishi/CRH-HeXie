package willow.train.hexie.mc.neoforge1211.running;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.running.coupler.CouplerGeometryData;

/**
 * Thin MC 1.21.1 {@link VoxelShape} cache delegating all JSON parsing and box rotation to
 * pure-Java {@link CouplerGeometryData} in {@code :core}.
 */
public final class CouplerGeometryLoader {
    private static final Map<String, CouplerShapeSet> CACHE = new ConcurrentHashMap<>();

    public record CouplerShapeSet(
            CouplerGeometryData data,
            Map<Direction, VoxelShape> closedShapes,
            Map<Direction, VoxelShape> openShapes) {
        public VoxelShape shape(Direction facing, boolean open) {
            VoxelShape s = (open ? openShapes : closedShapes).get(facing);
            return s == null || s.isEmpty() ? Shapes.block() : s;
        }

        public net.minecraft.world.phys.AABB bounds(Direction facing) {
            Face face = NeoForgeLevelBlockSpace.toFace(horizontal(facing));
            return toMcAabb(data.bounds(face));
        }
    }

    private CouplerGeometryLoader() {}

    public static CouplerShapeSet load(String resourcePath) {
        if (resourcePath == null || resourcePath.isBlank()) return null;
        return CACHE.computeIfAbsent(resourcePath, CouplerGeometryLoader::build);
    }

    public static CouplerShapeSet loadStrict(String resourcePath) {
        Objects.requireNonNull(resourcePath, "resourcePath");
        return CACHE.computeIfAbsent(resourcePath, path -> fromData(CouplerGeometryData.load(path)));
    }

    public static CouplerShapeSet fromData(CouplerGeometryData data) {
        Objects.requireNonNull(data, "data");
        Map<Direction, VoxelShape> closed = new EnumMap<>(Direction.class);
        Map<Direction, VoxelShape> open = new EnumMap<>(Direction.class);
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            Face face = NeoForgeLevelBlockSpace.toFace(dir);
            closed.put(dir, toVoxelShape(data.boxesFor(face, false)));
            open.put(dir, toVoxelShape(data.boxesFor(face, true)));
        }
        return new CouplerShapeSet(
                data,
                Collections.unmodifiableMap(closed),
                Collections.unmodifiableMap(open));
    }

    public static net.minecraft.world.phys.AABB toMcAabb(AABB box) {
        Objects.requireNonNull(box, "box");
        return new net.minecraft.world.phys.AABB(
                box.minX(), box.minY(), box.minZ(),
                box.maxX(), box.maxY(), box.maxZ());
    }

    public static Vec3 toMcVec3(Point3 point) {
        Objects.requireNonNull(point, "point");
        return new Vec3(point.x(), point.y(), point.z());
    }

    public static Point3 toPoint3(Vec3 vec) {
        Objects.requireNonNull(vec, "vec");
        return new Point3(vec.x, vec.y, vec.z);
    }

    public static Direction toDirection(Face face) {
        if (face == null) return Direction.NORTH;
        return switch (face) {
            case NORTH -> Direction.NORTH;
            case EAST -> Direction.EAST;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
            case UP -> Direction.UP;
            case DOWN -> Direction.DOWN;
        };
    }

    private static CouplerShapeSet build(String resourcePath) {
        CouplerGeometryData data = CouplerGeometryData.loadResource(resourcePath);
        return data == null ? null : fromData(data);
    }

    private static VoxelShape toVoxelShape(List<AABB> boxes) {
        VoxelShape shape = Shapes.empty();
        for (AABB b : boxes) {
            shape = Shapes.or(shape, Shapes.create(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()));
        }
        return shape.isEmpty() ? Shapes.block() : shape;
    }

    private static Direction horizontal(Direction facing) {
        return facing != null && facing.getAxis().isHorizontal() ? facing : Direction.NORTH;
    }
}
