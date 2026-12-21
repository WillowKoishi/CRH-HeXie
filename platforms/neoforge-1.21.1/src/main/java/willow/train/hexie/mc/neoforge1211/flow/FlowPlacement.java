package willow.train.hexie.mc.neoforge1211.flow;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.collision.CarriageCollisionShapeCatalog;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.paint.FreePaintRoofGeometry;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.flow.CrhBlueprintFlowAdapter.CarriagePlacementMetrics;
import willow.train.hexie.mc.neoforge1211.flow.CrhBlueprintFlowAdapter.NormalizedBounds;
import willow.train.hexie.running.bogey.BogeyArchiveParticipant;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/** Measures a closed carriage in preview coordinates without baking textures or triangles. */
final class FlowPlacement {
    record Result(CarriagePlacementMetrics metrics, List<BogeyAttachmentPayload> attachments) {}

    private record Bogey(double x, double y, double z, double floor, boolean xAxis) {
        static final Comparator<Bogey> ORDER = Comparator.comparingDouble(Bogey::z)
                .thenComparingDouble(Bogey::x).thenComparingDouble(Bogey::y);
    }

    private static final AABB CUBE = new AABB(0, 0, 0, 1, 1, 1);
    private final NormalizedBounds origin;
    private final double floorOffset;
    private final Set<Cell> mounts = new HashSet<>();
    private final List<Bogey> detected = new ArrayList<>();
    private final List<BogeyAttachmentPayload> attachments = new ArrayList<>();
    private double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
    private double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
    private double lowTread = Double.POSITIVE_INFINITY;
    private Bogey front, rear;

    private FlowPlacement(NormalizedBounds origin, double floorOffset) {
        this.origin = origin;
        this.floorOffset = floorOffset;
    }

    static Result measure(CrhArchive.CarriageEntry car, NormalizedBounds origin, @Nullable Set<Cell> included) {
        var placement = new FlowPlacement(origin, car.floorOffset());
        placement.readAttachments(car);
        for (var entry : car.blocks().entrySet()) {
            BlockStateData state = entry.getValue();
            if (state.isAir()) continue;
            Cell cell = entry.getKey();
            placement.block(cell, state, included == null || included.contains(cell));
        }

        // Snapshots locate the wheels. Matching block data supplies individual floor and axis tuning.
        if (car.bogeys().isEmpty()) {
            for (Bogey bogey : placement.detected) placement.include(bogey);
        } else {
            for (var snapshot : car.bogeys()) placement.include(placement.resolve(snapshot));
        }
        return new Result(placement.metrics(), List.copyOf(placement.attachments));
    }

    private void readAttachments(CrhArchive.CarriageEntry car) {
        var section = car.participantSections().get(BogeyArchiveParticipant.SECTION_ID);
        if (section == null) return;
        for (var entry : section.attachments().entrySet()) {
            Cell cell = entry.getKey();
            for (var attachment : entry.getValue()) {
                if (attachment.payload() instanceof BogeyAttachmentPayload bp) {
                    mount(cell, bp.bogey(), bp.xAxis());
                    attachments.add(bp.withAnchorCell(origin.relative(cell)));
                }
            }
        }
    }

    static boolean isBogey(BlockStateData state) {
        BlockId id = state.blockId();
        return state.payload().orElse(null) instanceof BogeyCellData || BuiltinBogeyModel.forBlock(id) != null
                || (id.isHexie() && ("cw2_bogey".equals(id.path()) || "bogey".equals(id.path())));
    }

    private void block(Cell cell, BlockStateData state, boolean visible) {
        CellPayload payload = state.payload().orElse(null);
        if (isBogey(state)) {
            mount(cell, payload instanceof BogeyCellData bogey ? bogey : null,
                    "x".equalsIgnoreCase(state.propertyOrDefault("axis", "z")));
            return;
        }
        BlockId id = state.blockId();
        if (payload instanceof HeadCellData.Crh2Head head && head.bogeyEnabled()
                && id.isHexie() && "crh2a_head".equals(id.path())) {
            Face facing = CarriageCollisionShapeCatalog.horizontalFacing(state, Face.NORTH);
            Cell off = HeadLayoutMath.offset45(HeadLayoutMath.CRH2A_BOGEY_PART, facing);
            mount(new Cell(Math.addExact(cell.x(), off.x()), Math.addExact(cell.y(), off.y()),
                    Math.addExact(cell.z(), off.z())), head.bogey(), BogeyTuning.isXAxis(facing));
        }
        if (!visible || excluded(id)) return;
        AABB box = localBox(state, payload);
        double x = (double) cell.x() - origin.minX();
        double y = (double) cell.y() - origin.minY();
        double z = (double) cell.z() - origin.minZ();
        point(x + box.minX(), y + box.minY(), z + box.minZ());
        point(x + box.maxX(), y + box.maxY(), z + box.maxZ());
    }

    private static boolean excluded(BlockId id) {
        String path = id.path();
        if (id.isHexie() && "model_workbench_collider".equals(path)) return true;
        if ("minecraft".equals(id.namespace())) {
            return "rail".equals(path) || "powered_rail".equals(path)
                    || "detector_rail".equals(path) || "activator_rail".equals(path);
        }
        return (id.isHexie() || "create".equals(id.namespace())) && ("track".equals(path) || path.endsWith("_track"));
    }

    private static AABB localBox(BlockStateData state, @Nullable CellPayload payload) {
        if (payload instanceof ModelWorkbenchCellData wb) {
            var scene = WorkbenchModels.fromCellData(wb);
            if (scene.roots().isEmpty()) return CustomSceneEmitter.EMPTY_WORKBENCH_BOUNDS;
            return CustomSceneEmitter.computeWorkbenchSceneBounds(scene,
                    CustomClientAssetCache.manager()::meshForHash).orElse(CUBE);
        }
        if (payload instanceof FreePaintPanelCellData panel) {
            Face facing = CarriageCollisionShapeCatalog.anyFacing(state, Face.NORTH);
            return CarriageCollisionShapeCatalog.computeFreePaintPanelBox(facing, panel);
        }
        if (payload instanceof FreePaintRoofCellData roof) {
            Face facing = CarriageCollisionShapeCatalog.horizontalFacing(state, Face.NORTH);
            boolean open = "true".equalsIgnoreCase(state.properties().get("open"));
            return FreePaintRoofGeometry.computeRenderBounds(facing, roof.wallHeight(), roof.verticalOffset(),
                    roof.gutterEnabled(), open);
        }
        if (payload instanceof FreePaintOmniCellData omni) {
            Face facing = CarriageCollisionShapeCatalog.horizontalFacing(state, Face.NORTH);
            AABB b = CarriageCollisionShapeCatalog.computeFreePaintOmniBox(facing, omni);
            // Omni vertices are rounded to floats before the cell transform.
            return new AABB((float) b.minX(), (float) b.minY(), (float) b.minZ(),
                    (float) b.maxX(), (float) b.maxY(), (float) b.maxZ());
        }
        return CUBE;
    }

    private void mount(Cell cell, @Nullable BogeyCellData data, boolean xAxis) {
        if (!mounts.add(cell)) return;
        var shift = BogeyTuning.longitudinalDisplacement(xAxis, data == null ? 0 : data.longitudinal());
        detected.add(new Bogey(cell.x() + 0.5 + shift.x() - origin.minX(), cell.y() + 0.5 - origin.minY(),
                cell.z() + 0.5 + shift.z() - origin.minZ(), data == null ? floorOffset : data.floorHeightOffset(), xAxis));
    }

    private Bogey resolve(CrhArchive.BogeySnapshot snapshot) {
        var p = snapshot.localPosition();
        double x = p.x() - origin.minX(), y = p.y() - origin.minY(), z = p.z() - origin.minZ();
        Bogey best = null;
        double nearest = 0.25;
        for (Bogey b : detected) {
            if (Math.abs(b.y() - y) > 0.25) continue;
            double dx = b.x() - x, dz = b.z() - z;
            double squared = dx * dx + dz * dz;
            if (squared < nearest) {
                nearest = squared;
                best = b;
            }
        }
        return new Bogey(x, y, z, best == null ? floorOffset : best.floor(), best != null && best.xAxis());
    }

    private void include(Bogey b) {
        double tread = b.y() - BogeyTuning.RAIL_SURFACE_HEIGHT - b.floor();
        double halfX = b.xAxis() ? 1.65 : 1.05;
        double halfZ = b.xAxis() ? 1.05 : 1.65;
        point(b.x() - halfX, tread, b.z() - halfZ);
        point(b.x() + halfX, tread + 1.05, b.z() + halfZ);
        lowTread = Math.min(lowTread, tread);
        if (front == null || Bogey.ORDER.compare(b, front) < 0) front = b;
        if (rear == null || Bogey.ORDER.compare(b, rear) > 0) rear = b;
    }

    private void point(double x, double y, double z) {
        minX = Math.min(minX, x);
        minY = Math.min(minY, y);
        minZ = Math.min(minZ, z);
        maxX = Math.max(maxX, x);
        maxY = Math.max(maxY, y);
        maxZ = Math.max(maxZ, z);
    }

    private CarriagePlacementMetrics metrics() {
        if (!Double.isFinite(minX)) {
            point(0, 0, 0);
            point(Math.max(1, origin.width()), Math.max(1, origin.height()), Math.max(1, origin.length()));
        }
        maxX = Math.max(maxX, minX + 1e-3);
        maxY = Math.max(maxY, minY + 1e-3);
        maxZ = Math.max(maxZ, minZ + 1e-3);
        double alignX = front == null ? (minX + maxX) * 0.5 : (front.x() + rear.x()) * 0.5;
        double alignY = BogeyTuning.RAIL_SURFACE_HEIGHT - (front == null ? minY : lowTread);
        return new CarriagePlacementMetrics(minX, maxX, minY, maxY, minZ, maxZ,
                alignX, alignY, (minZ + maxZ) * 0.5, front != null);
    }
}
