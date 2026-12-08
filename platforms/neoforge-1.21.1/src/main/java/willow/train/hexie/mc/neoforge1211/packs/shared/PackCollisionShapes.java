package willow.train.hexie.mc.neoforge1211.packs.shared;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog.BuiltinShape;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 {@link VoxelShape} cache delegating all authored pack collision/outline shapes,
 * JSON part shapes, Carriage25 boxes, and SS7D door shapes to pure-Java {@link PackShapeCatalog}.
 */
public final class PackCollisionShapes {
    private static final Map<BuiltinShape, Map<Direction, VoxelShape>> BUILTIN_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Map<Direction, VoxelShape>> JSON_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Map<Direction, VoxelShape>> C25_CACHE = new ConcurrentHashMap<>();

    // ---- Isotropic VoxelShapes (backed 1:1 by PackShapeCatalog) ----
    public static final VoxelShape BSP25T_AC = builtin(BuiltinShape.BSP25T_AC);
    public static final VoxelShape DF11G_COWCATCHER = builtin(BuiltinShape.DF11G_COWCATCHER);
    public static final VoxelShape HEAD_FLOOR = builtin(BuiltinShape.HEAD_FLOOR);
    public static final VoxelShape FLOOR_SLAB = builtin(BuiltinShape.FLOOR_SLAB);
    public static final VoxelShape TOP_PANEL_SLAB = builtin(BuiltinShape.TOP_PANEL_SLAB);
    public static final VoxelShape FLOOR_25G_OUTLINE = builtin(BuiltinShape.FLOOR_25G_OUTLINE);
    public static final VoxelShape FLOOR_COLLISION = builtin(BuiltinShape.FLOOR_COLLISION);
    public static final VoxelShape SS7D_FLOOR_OUTLINE = builtin(BuiltinShape.SS7D_FLOOR_OUTLINE);
    public static final VoxelShape SS7D_FLOOR_COLLISION = builtin(BuiltinShape.SS7D_FLOOR_COLLISION);

    // ---- Horizontal Directional Tables (backed 1:1 by PackShapeCatalog) ----
    public static final Map<Direction, VoxelShape> CARPORT_25BGKZ = builtinMap(BuiltinShape.CARPORT_25BGKZ);
    public static final Map<Direction, VoxelShape> CARPORT_CENTRE = builtinMap(BuiltinShape.CARPORT_CENTRE);
    public static final Map<Direction, VoxelShape> PANEL_THIN = builtinMap(BuiltinShape.PANEL_THIN);
    public static final Map<Direction, VoxelShape> PANEL_2PX = builtinMap(BuiltinShape.PANEL_2PX);
    public static final Map<Direction, VoxelShape> WINDOW_25Z_LEVEL = builtinMap(BuiltinShape.WINDOW_25Z_LEVEL);
    public static final Map<Direction, VoxelShape> SEALED_WIDE_WINDOW_LEFT = builtinMap(BuiltinShape.SEALED_WIDE_WINDOW_LEFT);
    public static final Map<Direction, VoxelShape> SEALED_WIDE_WINDOW_RIGHT = builtinMap(BuiltinShape.SEALED_WIDE_WINDOW_RIGHT);
    public static final Map<Direction, VoxelShape> ISOLATION_DOOR_25BG = builtinMap(BuiltinShape.ISOLATION_DOOR_25BG);
    public static final Map<Direction, VoxelShape> ISOLATION_DOOR_25BG_OPEN = builtinMap(BuiltinShape.ISOLATION_DOOR_25BG_OPEN);
    public static final Map<Direction, VoxelShape> LADDER_25 = builtinMap(BuiltinShape.LADDER_25);
    public static final Map<Direction, VoxelShape> LADDER_25_CLOSED = builtinMap(BuiltinShape.LADDER_25_CLOSED);
    public static final Map<Direction, VoxelShape> LADDER_25_OPEN = builtinMap(BuiltinShape.LADDER_25_OPEN);
    public static final Map<Direction, VoxelShape> ENDFACE_25BG_CLOSED = builtinMap(BuiltinShape.ENDFACE_25BG_CLOSED);
    public static final Map<Direction, VoxelShape> ENDFACE_25BG_OPEN = builtinMap(BuiltinShape.ENDFACE_25BG_OPEN);
    public static final Map<Direction, VoxelShape> ENDFACE_25KT_CLOSED = builtinMap(BuiltinShape.ENDFACE_25KT_CLOSED);
    public static final Map<Direction, VoxelShape> ENDFACE_25KT_OPEN = builtinMap(BuiltinShape.ENDFACE_25KT_OPEN);
    public static final Map<Direction, VoxelShape> DF11G_ENDFACE_COLLISION = builtinMap(BuiltinShape.DF11G_ENDFACE_COLLISION);
    public static final Map<Direction, VoxelShape> DF11G_ENDFACE_OUTLINE = builtinMap(BuiltinShape.DF11G_ENDFACE_OUTLINE);
    public static final Map<Direction, VoxelShape> HXD3D_CAB_DOOR_CLOSED = builtinMap(BuiltinShape.HXD3D_CAB_DOOR_CLOSED);
    public static final Map<Direction, VoxelShape> HXD3D_CAB_DOOR_OPEN_OUTLINE = builtinMap(BuiltinShape.HXD3D_CAB_DOOR_OPEN_OUTLINE);
    public static final Map<Direction, VoxelShape> HXD3D_CAB_DOOR_OPEN_COLLISION = builtinMap(BuiltinShape.HXD3D_CAB_DOOR_OPEN_COLLISION);
    public static final Map<Direction, VoxelShape> EMU_ENDFACE_GANGWAY = builtinMap(BuiltinShape.EMU_ENDFACE_GANGWAY);
    public static final Map<Direction, VoxelShape> DRIVING_CONSOLE = builtinMap(BuiltinShape.DRIVING_CONSOLE);
    public static final Map<Direction, VoxelShape> CRH1A_DRIVING_CONSOLE = builtinMap(BuiltinShape.CRH1A_DRIVING_CONSOLE);
    public static final Map<Direction, VoxelShape> CRH2A_DRIVING_CONSOLE = builtinMap(BuiltinShape.CRH2A_DRIVING_CONSOLE);
    public static final Map<Direction, VoxelShape> SS7D_CARPORT_MID = builtinMap(BuiltinShape.SS7D_CARPORT_MID);
    public static final Map<Direction, VoxelShape> SS7D_CARPORT_SIDE = builtinMap(BuiltinShape.SS7D_CARPORT_SIDE);
    public static final Map<Direction, VoxelShape> CARRIAGE25G_FOLDING_DOOR_PLATE = builtinMap(BuiltinShape.CARRIAGE25G_FOLDING_DOOR_PLATE);

    /** Verbatim {@code LocoCollision.ForSS7DDoorBlock} shapes indexed by {@code [mirrored][open][upper]}. */
    public static final Map<Direction, VoxelShape>[][][] SS7D_DOOR_SHAPES = buildSs7dDoorShapes();

    private PackCollisionShapes() {}

    public static VoxelShape builtin(BuiltinShape shape) {
        return builtin(shape, Direction.NORTH);
    }

    public static VoxelShape builtin(BuiltinShape shape, Direction facing) {
        return builtinMap(shape).getOrDefault(norm(facing), Shapes.block());
    }

    public static Map<Direction, VoxelShape> builtinMap(BuiltinShape shape) {
        return BUILTIN_CACHE.computeIfAbsent(shape, key -> horizontalMap(
                dir -> toVoxelShape(PackShapeCatalog.builtin(key, toFace(dir)))));
    }

    public static VoxelShape jsonShape(String key, Direction facing) {
        if (key == null || key.isBlank()) return Shapes.block();
        return JSON_CACHE.computeIfAbsent(key, k -> horizontalMap(
                dir -> toVoxelShape(PackShapeCatalog.jsonPartShape(k, toFace(dir)))))
                .getOrDefault(norm(facing), Shapes.block());
    }

    public static VoxelShape ss7dDoorShape(boolean mirrored, boolean open, boolean upper, Direction facing) {
        return SS7D_DOOR_SHAPES[mirrored ? 1 : 0][open ? 1 : 0][upper ? 1 : 0].getOrDefault(norm(facing), Shapes.block());
    }

    public static VoxelShape get(Map<Direction, VoxelShape> table, Direction facing) {
        return table == null ? Shapes.block() : table.getOrDefault(norm(facing), Shapes.block());
    }

    public static Map<Direction, VoxelShape> loadCarriage25Boxes(String model, String arrayKey) {
        if (model == null || model.isBlank() || arrayKey == null || arrayKey.isBlank()) {
            return horizontalMap(dir -> Shapes.block());
        }
        return C25_CACHE.computeIfAbsent(model + '\0' + arrayKey, ignored -> horizontalMap(
                dir -> toVoxelShape(PackShapeCatalog.carriage25Boxes(model, arrayKey, toFace(dir)))));
    }

    @SuppressWarnings("unchecked")
    public static Map<Direction, VoxelShape>[] loadCarriage25LadderOutlines() {
        Map<Direction, VoxelShape>[] out = new Map[3];
        for (int v = 0; v < 3; v++) {
            int variant = v;
            out[v] = horizontalMap(dir -> toVoxelShape(PackShapeCatalog.carriage25LadderShape(variant, toFace(dir))));
        }
        return out;
    }

    public static VoxelShape toVoxelShape(List<willow.train.hexie.base.spatial.model.AABB> boxes) {
        if (boxes == null || boxes.isEmpty()) return Shapes.empty();
        VoxelShape shape = Shapes.empty();
        for (willow.train.hexie.base.spatial.model.AABB b : boxes) {
            shape = Shapes.or(shape, Shapes.box(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()));
        }
        return shape.optimize();
    }

    public static Map<Direction, VoxelShape> rotateFromNorth(VoxelShape north) {
        VoxelShape optNorth = north.optimize();
        return horizontalMap(dir -> {
            if (dir == Direction.NORTH) return optNorth;
            VoxelShape rot = Shapes.empty();
            for (AABB b : optNorth.toAabbs()) {
                rot = Shapes.or(rot, Shapes.create(rotateBox(b, dir)));
            }
            return rot.optimize();
        });
    }

    public static AABB rotateBox(AABB b, Direction facing) {
        willow.train.hexie.base.spatial.model.AABB rot = PackShapeCatalog.rotateBox(
                new willow.train.hexie.base.spatial.model.AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ),
                toFace(facing));
        return new AABB(rot.minX(), rot.minY(), rot.minZ(), rot.maxX(), rot.maxY(), rot.maxZ());
    }

    @SuppressWarnings("unchecked")
    private static Map<Direction, VoxelShape>[][][] buildSs7dDoorShapes() {
        Map<Direction, VoxelShape>[][][] shapes = new Map[2][2][2];
        for (int m = 0; m < 2; m++) {
            for (int o = 0; o < 2; o++) {
                for (int u = 0; u < 2; u++) {
                    boolean mirrored = m == 1, open = o == 1, upper = u == 1;
                    shapes[m][o][u] = horizontalMap(dir ->
                            toVoxelShape(PackShapeCatalog.ss7dDoorShape(mirrored, open, upper, toFace(dir))));
                }
            }
        }
        return shapes;
    }

    private static Map<Direction, VoxelShape> horizontalMap(Function<Direction, VoxelShape> builder) {
        Map<Direction, VoxelShape> out = new EnumMap<>(Direction.class);
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            out.put(dir, builder.apply(dir));
        }
        return Map.copyOf(out);
    }

    private static Direction norm(Direction d) {
        return d == null || !d.getAxis().isHorizontal() ? Direction.NORTH : d;
    }

    private static Face toFace(Direction d) {
        return NeoForgeLevelBlockSpace.toFace(norm(d));
    }
}
