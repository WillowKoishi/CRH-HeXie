package willow.train.hexie.animation.emitter;

import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.cellKey;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isBlockStateDoor;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isCouplerOrEndFacePath;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isCustomRenderedDoorPath;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isFreePlaceBlock;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isLivePisCell;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isObjEndFacePath;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isPaint;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isStandaloneBogeyBlock;
import static willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.isStandaloneCouplerPath;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.animation.coupler.CouplerRenderEmitter;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchScene.DoorTiming;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;

/** Immutable results of one scan of a carriage layout, shared by animation and rendering. */
record DynamicCellIndex(
        Map<Cell, BlockStateData> sourceCells,
        List<DynamicCellEntry> dynamicCells,
        List<TickTarget> tickTargets,
        List<DynamicCellEntry> couplerAndEndFaceCells,
        Map<Long, DynamicCellEntry> workbenchCouplers,
        double cellsFloorOffset,
        boolean hasLiveDisplayCandidate,
        Map<BlockId, CouplerCatalog.Definition> catalogSnapshot) {

    boolean current() {
        return catalogSnapshot == CouplerCatalog.instance().definitions();
    }

    record WorkbenchCouplerArm(Vec pivotInCarBody, Vec contactInCarBody, double length) {}

    record DynamicCellEntry(
            Cell cell,
            String cellKey,
            BlockStateData state,
            Face facing,
            CatalogArm arm,
            WorkbenchCouplerArm wbCoupler) {
        DynamicCellEntry(Cell cell, String cellKey, BlockStateData state, Face facing, CatalogArm arm) {
            this(cell, cellKey, state, facing, arm, null);
        }

        String path() { return state.blockId().path(); }

        Vec anchor() {
            return wbCoupler == null
                    ? new Vec(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5)
                    : wbCoupler.pivotInCarBody();
        }

        static DynamicCellEntry workbench(DynamicCellEntry owner, ModelWorkbenchCellData.CouplerSpec spec) {
            Cell cell = owner.cell();
            double x = cell.x() + 0.5, y = cell.y(), z = cell.z() + 0.5;
            var pivot = new Vec(x + spec.pivotX(), y + spec.pivotY(), z + spec.pivotZ());
            var contact = new Vec(x + spec.contactX(), y + spec.contactY(), z + spec.contactZ());
            double length = Math.max(0.05, Math.hypot(contact.x() - pivot.x(), contact.z() - pivot.z()));
            return new DynamicCellEntry(cell, owner.cellKey(), owner.state(), spec.effectiveFacing(), null,
                    new WorkbenchCouplerArm(pivot, contact, length));
        }
    }

    // The body contains the fixed headstock. Only the hook and its adapters move.
    record CatalogArm(CouplerCatalog.ResolvedDefinition definition, Vec pivot, Vec contact,
                      List<ModelPartRef> parts) {
        static CatalogArm of(CouplerCatalog.ResolvedDefinition def, BlockStateData source) {
            var p = def.axis();
            var c = def.complete();
            var offset = def.movingOffset();
            Vec pivot = new Vec(.5 + p.x(), .5 + c.y(), .5 + p.z());
            var localPose = RenderPose.translated(offset.x() - pivot.x(), offset.y() - pivot.y(), offset.z() - pivot.z());
            var part = ModelPartRef.of(CarriageRenderEmitter.blockStateGeometryId(def.movingState()), "cutout", localPose);
            Vec contact = new Vec(.5 + c.x(), .5 + c.y(), .5 + c.z());
            var adapter = CouplerCatalog.instance().adapter(source);
            if (adapter == null || adapter.otherModel(def.model()) == null) {
                return new CatalogArm(def, pivot, contact, List.of(part));
            }
            List<ModelPartRef> parts = new ArrayList<>();
            parts.add(part);
            parts.addAll(CouplerRenderEmitter.emitAdapterStack(adapter, def.model(),
                    Mat4.translation(contact.subtract(pivot)), 0));
            var offsetFromHook = adapter.offsetFrom(def.model());
            return new CatalogArm(def, pivot, contact.add(new Vec(offsetFromHook.x(), offsetFromHook.y(),
                    offsetFromHook.z())), List.copyOf(parts));
        }

        double length() { return pivot.subtract(contact).length(); }
    }

    enum TickAction {
        DOOR, END_FACE, COUPLER, END_DOOR, NOSE_COVER, FAIRING, WIPER, HOOK, HANDLES, WORKBENCH_DOOR
    }

    record TickTarget(DynamicCellEntry entry, TickAction action, long groupId, int doorTicks) {
        TickTarget(DynamicCellEntry entry, TickAction action, long groupId) {
            this(entry, action, groupId, 0);
        }
    }

    static DynamicCellIndex scan(UUID carId, Map<Cell, BlockStateData> cells) {
        return new Scan(carId, cells).build();
    }

    /** The scratch collections never escape the worker or the first-frame fallback. */
    private static final class Scan {
        private final UUID carId;
        private final Map<Cell, BlockStateData> cells;
        private final List<DynamicCellEntry> dynamics;
        private final List<TickTarget> tickables;
        private final List<DynamicCellEntry> couplers = new ArrayList<>(4);
        private final Set<String> staticPaths = new HashSet<>();
        private Map<Long, DynamicCellEntry> workbenchCouplers;
        private BogeyCellData firstBogey;
        private boolean liveDisplay;

        Scan(UUID carId, Map<Cell, BlockStateData> cells) {
            this.carId = carId;
            this.cells = cells;
            dynamics = new ArrayList<>(Math.min(32, cells.size()));
            tickables = new ArrayList<>(Math.min(16, cells.size()));
        }

        DynamicCellIndex build() {
            var definitions = CouplerCatalog.instance().definitions();
            for (var entry : cells.entrySet()) visit(entry.getKey(), entry.getValue());
            return new DynamicCellIndex(cells, List.copyOf(dynamics), List.copyOf(tickables), List.copyOf(couplers),
                    workbenchCouplers == null ? Map.of() : Map.copyOf(workbenchCouplers),
                    firstBogey == null ? 0.0 : firstBogey.floorHeightOffset(), liveDisplay, definitions);
        }

        private void visit(Cell cell, BlockStateData state) {
            if (state == null || state.isAir()) return;
            String path = state.blockId().path();
            boolean nativeBlock = state.blockId().isHexie();
            boolean plain = nativeBlock && state.payload().isEmpty();
            // A plain wall can also carry a display. Only skip repetitions with the same static role.
            boolean display = nativeBlock && isLivePisCell(path, state.properties());
            if (plain && !display && staticPaths.contains(path)) return;
            if (!liveDisplay && nativeBlock) {
                liveDisplay = display || willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.isConsoleBlockPath(path) || path.contains("display")
                        || path.contains("pis") || path.contains("sign");
            }
            if (firstBogey == null && state.payload().isPresent()) firstBogey = state.payloadAs(BogeyCellData.class).orElse(null);
            boolean bogey = isStandaloneBogeyBlock(state);
            if (!nativeBlock && !bogey) {
                external(cell, state);
                return;
            }
            if (!bogey && isCustomRenderedDoorPath(path) && "upper".equalsIgnoreCase(state.properties().get("half"))) return;
            boolean connector = !bogey && isCouplerOrEndFacePath(path);
            boolean animated = bogey || display || isAnimated(path, state);
            if (!animated && !connector) {
                if (plain) staticPaths.add(path);
                return;
            }
            var entry = new DynamicCellEntry(cell, cellKey(cell), state, parseFace(state.properties().get("facing")), null);
            if (connector) couplers.add(entry);
            if (!animated) return;
            dynamics.add(entry);
            var bench = path.equals("model_workbench") ? state.payloadAs(ModelWorkbenchCellData.class).orElse(null) : null;
            if (!bogey) addTickTargets(tickables, carId, entry, bench);
            if (bench != null && bench.hasCouplerRoots()) workbench(entry, bench);
        }

        private void external(Cell cell, BlockStateData state) {
            var def = CouplerCatalog.instance().resolveExternal(state).orElse(null);
            if (def == null) return;
            var entry = new DynamicCellEntry(cell, cellKey(cell), state, def.direction(), CatalogArm.of(def, state));
            couplers.add(entry);
            dynamics.add(entry);
        }

        private void workbench(DynamicCellEntry owner, ModelWorkbenchCellData bench) {
            for (var root : bench.couplerRoots()) {
                if (!root.visible()) continue;
                var spec = root.couplerSpec() != null ? root.couplerSpec() : ModelWorkbenchCellData.CouplerSpec.DEFAULT;
                var entry = DynamicCellEntry.workbench(owner, spec);
                long group = ActionGroupId.forMovingPart(carId, "wb_cpl:" + owner.cellKey() + ":" + root.id());
                if (workbenchCouplers == null) workbenchCouplers = new HashMap<>();
                workbenchCouplers.put(group, entry);
                couplers.add(entry);
            }
        }
    }

    private static boolean isAnimated(String path, BlockStateData state) {
        return state.payload().isPresent() || isBlockStateDoor(path) || isCustomRenderedDoorPath(path)
                || isObjEndFacePath(path) || isStandaloneCouplerPath(path) || EndFaceDeformEmitter.isSupportedEndFace(path)
                || "crh1a_head".equals(path) || "cr200j_front".equals(path) || "ss7d_head".equals(path)
                || willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.isConsoleBlockPath(path) || "crh2a_head".equals(path) || "crh2a_physical_head".equals(path)
                || "model_workbench".equals(path) || "articulated_seat".equals(path) || "suitcase".equals(path) || isPaint(path) || isFreePlaceBlock(state)
                || "laquered_board_block".equals(path)
                || "laquered_board".equals(path)
                || path.contains("lacquered_board")
                || "train_bottom_panel_block".equals(path)
                || path.contains("carriage_type_sign")
                || "train_no_block".equals(path)
                || path.contains("carriage_no_sign")
                || "train_speed_block".equals(path)
                || path.contains("speed_sign")
                || "ground_station_sign".equals(path);
    }

    /** Resolve group IDs once per layout. Only the live state and targets change on a motion patch. */
    private static void addTickTargets(List<TickTarget> targets, UUID carId, DynamicCellEntry entry,
                                       ModelWorkbenchCellData workbench) {
        String path = entry.state().blockId().path();
        String key = entry.cellKey();
        if (workbench != null) {
            DoorTiming doors = workbench.doorTiming();
            if (doors.hasDoors()) {
                targets.add(new TickTarget(entry, TickAction.WORKBENCH_DOOR,
                        ActionGroupId.forMovingPart(carId, "wb:" + key), doors.durationTicks()));
            }
        } else if (isCustomRenderedDoorPath(path)) {
            targets.add(new TickTarget(entry, TickAction.DOOR, ActionGroupId.forMovingPart(carId, "door:" + key)));
        } else if (isObjEndFacePath(path)) {
            targets.add(new TickTarget(entry, TickAction.END_FACE, ActionGroupId.forMovingPart(carId, "endface:" + key)));
        } else if (isStandaloneCouplerPath(path)) {
            targets.add(new TickTarget(entry, TickAction.COUPLER, ActionGroupId.forCoupler(carId, key)));
        } else if (EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)) {
            targets.add(new TickTarget(entry, TickAction.END_DOOR, EndFaceDeformEmitter.endFaceGroupId(carId, "ef_door:" + key)));
        } else if ("crh1a_head".equals(path)) {
            targets.add(new TickTarget(entry, TickAction.NOSE_COVER, ActionGroupId.forMovingPart(carId, "crh1head:" + key)));
        } else if ("cr200j_front".equals(path)) {
            targets.add(new TickTarget(entry, TickAction.FAIRING, ActionGroupId.forMovingPart(carId, "cr200fair:" + key)));
        } else if ("ss7d_head".equals(path)) {
            targets.add(new TickTarget(entry, TickAction.WIPER, ActionGroupId.forMovingPart(carId, "wiper:" + key)));
            targets.add(new TickTarget(entry, TickAction.HOOK, ActionGroupId.forCoupler(carId, "ss7d_hook:" + key)));
        } else if (willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.isConsoleBlockPath(path) && ConsoleKind.fromBlockPath(path) != ConsoleKind.CRH2A_STANDARD) {
            targets.add(new TickTarget(entry, TickAction.HANDLES, ActionGroupId.forMovingPart(carId, "cab:" + key)));
        }
    }

    static Face parseFace(String raw) {
        if (raw == null) return Face.NORTH;
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "south" -> Face.SOUTH;
            case "east" -> Face.EAST;
            case "west" -> Face.WEST;
            case "up" -> Face.UP;
            case "down" -> Face.DOWN;
            default -> Face.NORTH;
        };
    }
}
