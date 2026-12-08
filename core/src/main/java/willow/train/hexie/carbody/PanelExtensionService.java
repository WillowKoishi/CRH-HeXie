package willow.train.hexie.carbody;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Z7 coplanar panel extension logic migrated verbatim from {@code TrainPanelPlacement} and
 * {@code CreatePanelPlacementHelper} (zero Create/Catnip dependency).
 *
 * <p>Supports all four carriage part extension modes ({@code SIDE}, {@code FLOOR}, {@code ROOF},
 * {@code SKIRT}), multi-block outer-bound step separation (including CRH2 {@code 1/64} vs standard
 * {@code 1e-6} tolerance), hit-edge proximity ordering, and facing/hinge/half/open alignment across
 * both static worlds and running carriages.
 */
public final class PanelExtensionService {
    public static final double STANDARD_STEP_EPS = 1e-6;
    public static final double CRH2_PANEL_STEP_EPS = 1.0 / 64.0;

    public record ExtensionCandidate(Cell targetRoot, Face direction, int step) {
        public ExtensionCandidate {
            Objects.requireNonNull(targetRoot, "targetRoot");
            Objects.requireNonNull(direction, "direction");
            if (step < 1) throw new IllegalArgumentException("Extension step must be >= 1: " + step);
        }
    }

    private PanelExtensionService() {}

    /**
     * Computes ordered coplanar placement candidates matching original {@code CreatePanelPlacementHelper}:
     * <ul>
     *   <li>{@code FLOOR}: 4 horizontal neighbors ordered by hit proximity to block center/edge;</li>
     *   <li>{@code ROOF}: 2 adjacent cells along {@code runAxis == FACING ? facingAxis : perpAxis};</li>
     *   <li>{@code SKIRT}: 2 adjacent cells perpendicular to {@code sourceFacing};</li>
     *   <li>{@code SIDE}: 4 directions in the panel's plane (all faces except normal axis), sorted by
     *       {@code |localHit[axis] - sourceEdge|} with multiblock step {@code max(1, ceil(separation - eps))}.</li>
     * </ul>
     */
    public static List<ExtensionCandidate> computeCandidates(
            PartCatalog.Extension extension,
            PartCatalog.RunAxis runAxis,
            Face sourceFacing,
            Cell sourceRoot,
            AABB sourceBounds,
            AABB targetBounds,
            Vec worldHitLocation,
            boolean crh2PanelTolerance) {
        Objects.requireNonNull(extension, "extension");
        Objects.requireNonNull(runAxis, "runAxis");
        Objects.requireNonNull(sourceFacing, "sourceFacing");
        Objects.requireNonNull(sourceRoot, "sourceRoot");
        Objects.requireNonNull(worldHitLocation, "worldHitLocation");

        if (extension == PartCatalog.Extension.NONE) return List.of();

        double lx = worldHitLocation.x() - sourceRoot.x();
        double ly = worldHitLocation.y() - sourceRoot.y();
        double lz = worldHitLocation.z() - sourceRoot.z();

        return switch (extension) {
            case FLOOR -> {
                List<Face> dirs = new ArrayList<>(List.of(Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST));
                dirs.sort(Comparator.comparingDouble(f -> distanceToUnitFaceCenter(f, lx, ly, lz)));
                List<ExtensionCandidate> out = new ArrayList<>(4);
                for (Face f : dirs) out.add(new ExtensionCandidate(extendCell(sourceRoot, f, 1), f, 1));
                yield List.copyOf(out);
            }
            case ROOF, SKIRT -> {
                boolean alongFacing = extension == PartCatalog.Extension.ROOF
                        && runAxis == PartCatalog.RunAxis.FACING;
                boolean xAxis = (sourceFacing == Face.EAST || sourceFacing == Face.WEST)
                        ? alongFacing : !alongFacing;
                List<Face> dirs = xAxis
                        ? new ArrayList<>(List.of(Face.EAST, Face.WEST))
                        : new ArrayList<>(List.of(Face.SOUTH, Face.NORTH));
                dirs.sort(Comparator.comparingDouble(f -> distanceToUnitFaceCenter(f, lx, ly, lz)));
                List<ExtensionCandidate> out = new ArrayList<>(2);
                for (Face f : dirs) out.add(new ExtensionCandidate(extendCell(sourceRoot, f, 1), f, 1));
                yield List.copyOf(out);
            }
            case SIDE -> {
                AABB srcB = sourceBounds != null ? sourceBounds : new AABB(0, 0, 0, 1, 1, 1);
                AABB dstB = targetBounds != null ? targetBounds : new AABB(0, 0, 0, 1, 1, 1);
                boolean normalIsX = sourceFacing == Face.EAST || sourceFacing == Face.WEST;
                boolean normalIsY = sourceFacing == Face.UP || sourceFacing == Face.DOWN;

                List<Face> dirs = new ArrayList<>(4);
                for (Face f : Face.values()) {
                    if (normalIsX && (f == Face.EAST || f == Face.WEST)) continue;
                    if (!normalIsX && !normalIsY && (f == Face.NORTH || f == Face.SOUTH)) continue;
                    if (normalIsY && (f == Face.UP || f == Face.DOWN)) continue;
                    dirs.add(f);
                }
                dirs.sort(Comparator.comparingDouble(f -> {
                    double coord = axisCoord(f, lx, ly, lz);
                    double edge = isPositive(f) ? maxOnAxis(srcB, f) : minOnAxis(srcB, f);
                    return Math.abs(coord - edge);
                }));

                double eps = crh2PanelTolerance ? CRH2_PANEL_STEP_EPS : STANDARD_STEP_EPS;
                List<ExtensionCandidate> out = new ArrayList<>(dirs.size());
                for (Face f : dirs) {
                    double separation = isPositive(f)
                            ? (maxOnAxis(srcB, f) - minOnAxis(dstB, f))
                            : (maxOnAxis(dstB, f) - minOnAxis(srcB, f));
                    int step = Math.max(1, (int) Math.ceil(separation - eps));
                    out.add(new ExtensionCandidate(extendCell(sourceRoot, f, step), f, step));
                }
                yield List.copyOf(out);
            }
            case NONE -> List.of();
        };
    }

    /**
     * Aligns {@code placed} state properties to match {@code source} verbatim to legacy
     * {@code TrainPanelPlacement.align(...)}.
     */
    public static BlockStateData align(BlockStateData placed, BlockStateData source,
                                       boolean sourceReverseFacing, boolean placedReverseFacing) {
        Objects.requireNonNull(placed, "placed");
        Objects.requireNonNull(source, "source");
        Map<String, String> out = new LinkedHashMap<>(placed.properties());
        Map<String, String> src = source.properties();

        String facing = src.getOrDefault("facing", "north");
        if (sourceReverseFacing != placedReverseFacing) {
            facing = oppositeCardinal(facing);
        }
        if (out.containsKey("facing")) {
            out.put("facing", facing);
        }

        boolean hasMirror = src.containsKey("hinge") || sourceReverseFacing;
        boolean left = src.containsKey("hinge")
                ? "left".equals(src.get("hinge"))
                : (sourceReverseFacing && "top".equals(src.get("half")));

        if (hasMirror && out.containsKey("hinge")) {
            out.put("hinge", left ? "left" : "right");
        }
        if (hasMirror && placedReverseFacing && out.containsKey("half")) {
            out.put("half", left ? "top" : "bottom");
        }
        if (!sourceReverseFacing && !placedReverseFacing
                && src.containsKey("open") && out.containsKey("open")) {
            out.put("open", src.get("open"));
        }
        return new BlockStateData(placed.blockId(), out, placed.payload());
    }

    public static Cell extendCell(Cell sourceCell, Face extensionDir) {
        return extendCell(sourceCell, extensionDir, 1);
    }

    public static Cell extendCell(Cell sourceCell, Face extensionDir, int step) {
        int dx = switch (extensionDir) { case EAST -> step; case WEST -> -step; default -> 0; };
        int dy = switch (extensionDir) { case UP -> step; case DOWN -> -step; default -> 0; };
        int dz = switch (extensionDir) { case SOUTH -> step; case NORTH -> -step; default -> 0; };
        return new Cell(sourceCell.x() + dx, sourceCell.y() + dy, sourceCell.z() + dz);
    }

    /**
     * Places an aligned panel into {@code space} at the coplanar neighbor cell if unoccupied.
     *
     * <p>Matching legacy {@code CreatePanelPlacementHelper.place}, when extending a painted
     * {@code free_paint_panel} with an unpainted blank template of the same block (empty payload),
     * the placed cell inherits the source panel's strong-typed {@link FreePaintPanelCellData}.
     */
    public static boolean extendCoplanar(BlockSpace space, Cell sourceCell, Face extensionDir,
                                         BlockStateData template,
                                         boolean sourceReverseFacing, boolean placedReverseFacing) {
        return extendCoplanar(space, sourceCell, extensionDir, template, sourceReverseFacing, placedReverseFacing, 1);
    }

    public static boolean extendCoplanar(BlockSpace space, Cell sourceCell, Face extensionDir,
                                         BlockStateData template,
                                         boolean sourceReverseFacing, boolean placedReverseFacing,
                                         int step) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(sourceCell, "sourceCell");
        Objects.requireNonNull(extensionDir, "extensionDir");
        Objects.requireNonNull(template, "template");
        BlockStateData source = space.getBlock(sourceCell);
        if (source.isAir()) return false;
        Cell target = extendCell(sourceCell, extensionDir, step);
        if (!space.inBounds(target) || !space.getBlock(target).isAir()) return false;
        BlockStateData aligned = align(template, source, sourceReverseFacing, placedReverseFacing);
        if (aligned.payload().isEmpty() && aligned.blockId().equals(source.blockId())) {
            FreePaintPanelCellData srcPaint = source.payloadAs(FreePaintPanelCellData.class).orElse(null);
            if (srcPaint != null && srcPaint.hasAnyTexture()) {
                aligned = aligned.withPayload(srcPaint);
            }
        }
        return space.setBlock(target, aligned);
    }

    private static double distanceToUnitFaceCenter(Face f, double lx, double ly, double lz) {
        double fx = switch (f) { case EAST -> 1.0; case WEST -> 0.0; default -> 0.5; };
        double fy = switch (f) { case UP -> 1.0; case DOWN -> 0.0; default -> 0.5; };
        double fz = switch (f) { case SOUTH -> 1.0; case NORTH -> 0.0; default -> 0.5; };
        double dx = lx - fx, dy = ly - fy, dz = lz - fz;
        return dx * dx + dy * dy + dz * dz;
    }

    private static boolean isPositive(Face f) {
        return f == Face.EAST || f == Face.UP || f == Face.SOUTH;
    }

    private static double axisCoord(Face f, double x, double y, double z) {
        return switch (f) {
            case EAST, WEST -> x;
            case UP, DOWN -> y;
            case SOUTH, NORTH -> z;
        };
    }

    private static double minOnAxis(AABB b, Face f) {
        return switch (f) {
            case EAST, WEST -> b.minX();
            case UP, DOWN -> b.minY();
            case SOUTH, NORTH -> b.minZ();
        };
    }

    private static double maxOnAxis(AABB b, Face f) {
        return switch (f) {
            case EAST, WEST -> b.maxX();
            case UP, DOWN -> b.maxY();
            case SOUTH, NORTH -> b.maxZ();
        };
    }

    private static String oppositeCardinal(String dir) {
        return switch (dir) {
            case "north" -> "south";
            case "south" -> "north";
            case "east" -> "west";
            case "west" -> "east";
            default -> dir;
        };
    }
}
