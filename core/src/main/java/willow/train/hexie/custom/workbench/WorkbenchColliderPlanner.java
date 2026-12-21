package willow.train.hexie.custom.workbench;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.WorkbenchColliderCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Pure-Java cross-block collision cell slicer ported from legacy HeXie
 * {@code ModelWorkbenchBlockEntity.java:162-306}.
 *
 * <p>Slices anchor-relative {@link CollisionBox}es across integer relative offsets {@code [-12..12]^3}
 * into unit cell-local {@link AABB}s in {@code [0, 1]^3}, separating static and door collision boxes:
 * <ul>
 *   <li>Anchor cell {@code (0, 0, 0)} shapes are returned on {@link ColliderLayout} for direct use by
 *       {@code ModelWorkbenchBlock}.</li>
 *   <li>Every non-empty external cell {@code relCell = (dx, dy, dz) != (0, 0, 0)} is returned as a Z0
 *       {@link WorkbenchColliderCellData} keyed by {@code relCell}, storing pure relative
 *       {@code anchorOffset = (-dx, -dy, -dz)} ({@code anchorPos - cellPos}, zero absolute world coordinates).</li>
 * </ul>
 */
public final class WorkbenchColliderPlanner {
    public static final int MIN_CELL_OFFSET = -12;
    public static final int MAX_CELL_OFFSET = 12;
    public static final double MIN_SLICE_EXTENT = 1e-4;

    private WorkbenchColliderPlanner() {}

    /**
     * Complete anchor + external proxy collider plan for a single Model Workbench scene.
     *
     * @param anchorStaticBoxes    clipped static boxes in anchor cell {@code (0, 0, 0)}
     * @param anchorDoorBoxes      clipped door boxes in anchor cell {@code (0, 0, 0)}
     * @param anchorClosedBoxes    all active boxes in anchor cell when door is closed ({@code static + door})
     * @param anchorOpenBoxes      all active boxes in anchor cell when door is open ({@code static} only)
     * @param anchorSelectionBoxes all enabled boxes in anchor cell for selection/outline hit shape
     * @param proxyCells           deterministic map from external relative cell {@code (dx, dy, dz)} to its
     *                             {@link WorkbenchColliderCellData} with relative {@code anchorOffset = (-dx, -dy, -dz)}
     */
    public record ColliderLayout(
            List<AABB> anchorStaticBoxes,
            List<AABB> anchorDoorBoxes,
            List<AABB> anchorClosedBoxes,
            List<AABB> anchorOpenBoxes,
            List<AABB> anchorSelectionBoxes,
            Map<Cell, WorkbenchColliderCellData> proxyCells
    ) {
        public static final ColliderLayout EMPTY = new ColliderLayout(
                List.of(), List.of(), List.of(), List.of(), List.of(), Map.of());

        public ColliderLayout {
            anchorStaticBoxes = anchorStaticBoxes == null ? List.of() : List.copyOf(anchorStaticBoxes);
            anchorDoorBoxes = anchorDoorBoxes == null ? List.of() : List.copyOf(anchorDoorBoxes);
            anchorClosedBoxes = anchorClosedBoxes == null ? List.of() : List.copyOf(anchorClosedBoxes);
            anchorOpenBoxes = anchorOpenBoxes == null ? List.of() : List.copyOf(anchorOpenBoxes);
            anchorSelectionBoxes = anchorSelectionBoxes == null ? List.of() : List.copyOf(anchorSelectionBoxes);
            if (proxyCells == null || proxyCells.isEmpty()) {
                proxyCells = Map.of();
            } else {
                proxyCells = Collections.unmodifiableMap(new LinkedHashMap<>(proxyCells));
            }
        }

        /** Active collision boxes for the anchor cell {@code (0, 0, 0)} for the given door-open state. */
        public List<AABB> anchorCollisionBoxes(boolean doorOpen) {
            return doorOpen ? anchorOpenBoxes : anchorClosedBoxes;
        }

        /** Ordered list of all external relative collider cell offsets {@code (dx, dy, dz)}. */
        public List<Cell> spawnedColliderOffsets() {
            return proxyCells.isEmpty() ? List.of() : List.copyOf(proxyCells.keySet());
        }

        public boolean hasProxyCells() {
            return !proxyCells.isEmpty();
        }
    }

    /**
     * Pure-Java diff for updating cross-block {@code model_workbench_collider} proxy cells in a world or carriage:
     * {@code toRemove} lists stale relative offsets no longer covered, and {@code toUpsert} maps each required
     * relative offset to its desired {@link WorkbenchColliderCellData}.
     */
    public record SyncDiff(
            List<Cell> toRemove,
            Map<Cell, WorkbenchColliderCellData> toUpsert
    ) {
        public SyncDiff {
            toRemove = toRemove == null ? List.of() : List.copyOf(toRemove);
            toUpsert = (toUpsert == null || toUpsert.isEmpty())
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(toUpsert));
        }
    }

    private record MutableCellBoxes(List<AABB> staticBoxes, List<AABB> doorBoxes) {}

    /**
     * Computes the full anchor + cross-block collider layout for a {@link SceneConfig}, including all
     * external proxy cells swept by moving {@code DOOR} boxes across {@link SceneConfig#DOOR_SWEEP_SAMPLES}.
     */
    public static ColliderLayout plan(SceneConfig scene) {
        if (scene == null || scene.isEmpty()) {
            return ColliderLayout.EMPTY;
        }
        List<CollisionBox> staticBoxes = scene.staticCollisionBoxes();
        List<CollisionBox> closedDoorBoxes = scene.doorCollisionBoxes(0.0f);
        List<AABB> anchorStatic = new ArrayList<>();
        List<AABB> anchorDoor = new ArrayList<>();
        Map<Cell, MutableCellBoxes> external = new LinkedHashMap<>();

        if (!staticBoxes.isEmpty()) {
            collectClippedCells(staticBoxes, true, anchorStatic, anchorDoor, external);
        }
        if (!closedDoorBoxes.isEmpty()) {
            collectClippedCells(closedDoorBoxes, false, anchorStatic, anchorDoor, external);
        }
        if (scene.hasDoorRoots()) {
            for (Cell sweepCell : scene.spannedExternalCells()) {
                external.computeIfAbsent(sweepCell, k -> new MutableCellBoxes(new ArrayList<>(), new ArrayList<>()));
            }
        }

        List<AABB> anchorOpen = scene.hasDoorRoots()
                ? clipToCell(scene.activeCollisionBoxes(1.0f), 0, 0, 0)
                : anchorStatic;

        if (anchorStatic.isEmpty() && anchorDoor.isEmpty() && anchorOpen.isEmpty() && external.isEmpty()) {
            return ColliderLayout.EMPTY;
        }

        List<AABB> anchorClosed = combineBoxes(anchorStatic, anchorDoor);
        Map<Cell, WorkbenchColliderCellData> proxyCells = new LinkedHashMap<>(external.size());
        for (Map.Entry<Cell, MutableCellBoxes> e : external.entrySet()) {
            Cell relCell = e.getKey();
            MutableCellBoxes b = e.getValue();
            proxyCells.put(relCell, new WorkbenchColliderCellData(
                    anchorOffsetForProxy(relCell), b.staticBoxes(), b.doorBoxes()));
        }

        return new ColliderLayout(
                anchorStatic,
                anchorDoor,
                anchorClosed,
                anchorOpen,
                anchorClosed,
                proxyCells);
    }

    /** Computes the full anchor + cross-block collider layout directly from a Z0 {@link ModelWorkbenchCellData}. */
    public static ColliderLayout plan(ModelWorkbenchCellData cellData) {
        if (cellData == null || cellData.isEmpty()) {
            return ColliderLayout.EMPTY;
        }
        return plan(WorkbenchModels.fromCellData(cellData));
    }

    /** Plans only the external proxy cells {@code Map<Cell, WorkbenchColliderCellData>} for a {@link SceneConfig}. */
    public static Map<Cell, WorkbenchColliderCellData> planProxyCells(SceneConfig scene) {
        return plan(scene).proxyCells();
    }

    /** Plans only the external proxy cells {@code Map<Cell, WorkbenchColliderCellData>} for a Z0 {@link ModelWorkbenchCellData}. */
    public static Map<Cell, WorkbenchColliderCellData> planProxyCells(ModelWorkbenchCellData cellData) {
        return plan(cellData).proxyCells();
    }

    /**
     * Slices anchor-relative {@code staticBoxes} and {@code doorBoxes} across {@code [-12..12]^3} verbatim to
     * {@code ModelWorkbenchBlockEntity.collectClippedCells}.
     */
    public static ColliderLayout planFromBoxes(List<CollisionBox> staticBoxes, List<CollisionBox> doorBoxes) {
        List<AABB> anchorStatic = new ArrayList<>();
        List<AABB> anchorDoor = new ArrayList<>();
        Map<Cell, MutableCellBoxes> external = new LinkedHashMap<>();

        if (staticBoxes != null && !staticBoxes.isEmpty()) {
            collectClippedCells(staticBoxes, true, anchorStatic, anchorDoor, external);
        }
        if (doorBoxes != null && !doorBoxes.isEmpty()) {
            collectClippedCells(doorBoxes, false, anchorStatic, anchorDoor, external);
        }

        if (anchorStatic.isEmpty() && anchorDoor.isEmpty() && external.isEmpty()) {
            return ColliderLayout.EMPTY;
        }

        List<AABB> anchorClosed = combineBoxes(anchorStatic, anchorDoor);
        Map<Cell, WorkbenchColliderCellData> proxyCells = new LinkedHashMap<>(external.size());
        for (Map.Entry<Cell, MutableCellBoxes> e : external.entrySet()) {
            Cell relCell = e.getKey();
            MutableCellBoxes b = e.getValue();
            if (b.staticBoxes().isEmpty() && b.doorBoxes().isEmpty()) continue;
            proxyCells.put(relCell, new WorkbenchColliderCellData(
                    anchorOffsetForProxy(relCell), b.staticBoxes(), b.doorBoxes()));
        }

        return new ColliderLayout(
                anchorStatic,
                anchorDoor,
                anchorClosed,
                anchorStatic,
                anchorClosed,
                proxyCells);
    }

    /**
     * Clips anchor-relative {@link CollisionBox}es into a single unit cell at integer offset {@code (dx, dy, dz)},
     * returning cell-local {@link AABB}s in {@code [0, 1]^3} with all extents {@code > 1e-4}.
     */
    public static List<AABB> clipToCell(List<CollisionBox> boxes, int dx, int dy, int dz) {
        if (boxes == null || boxes.isEmpty()) return List.of();
        List<AABB> out = new ArrayList<>();
        for (CollisionBox cb : boxes) {
            if (cb == null || !cb.enabled()) continue;
            double x0 = Math.max(0.0, Math.min(1.0, (double) cb.minX() - dx));
            double y0 = Math.max(0.0, Math.min(1.0, (double) cb.minY() - dy));
            double z0 = Math.max(0.0, Math.min(1.0, (double) cb.minZ() - dz));
            double x1 = Math.max(0.0, Math.min(1.0, (double) cb.maxX() - dx));
            double y1 = Math.max(0.0, Math.min(1.0, (double) cb.maxY() - dy));
            double z1 = Math.max(0.0, Math.min(1.0, (double) cb.maxZ() - dz));
            if (x1 - x0 > MIN_SLICE_EXTENT && y1 - y0 > MIN_SLICE_EXTENT && z1 - z0 > MIN_SLICE_EXTENT) {
                out.add(new AABB(x0, y0, z0, x1, y1, z1));
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    /**
     * Returns active cell-local collision boxes for a proxy cell matching {@code ModelWorkbenchColliderBlockEntity}:
     * when {@code doorOpen == true}, only {@code staticBoxes} remain solid; when closed, {@code staticBoxes + doorBoxes}.
     */
    public static List<AABB> activeBoxes(WorkbenchColliderCellData proxy, boolean doorOpen) {
        if (proxy == null) return List.of();
        if (doorOpen || proxy.doorBoxes().isEmpty()) {
            return proxy.staticBoxes();
        }
        if (proxy.staticBoxes().isEmpty()) {
            return proxy.doorBoxes();
        }
        return combineBoxes(proxy.staticBoxes(), proxy.doorBoxes());
    }

    /** Computes stale proxy offsets to remove and desired proxy payloads to place/update. */
    public static SyncDiff diff(Collection<Cell> previousRelOffsets, ColliderLayout nextLayout) {
        return diff(previousRelOffsets, nextLayout == null ? Map.of() : nextLayout.proxyCells());
    }

    /** Computes stale proxy offsets to remove and desired proxy payloads to place/update. */
    public static SyncDiff diff(Collection<Cell> previousRelOffsets,
                                Map<Cell, WorkbenchColliderCellData> desiredProxyCells) {
        Map<Cell, WorkbenchColliderCellData> desired = desiredProxyCells == null ? Map.of() : desiredProxyCells;
        if (previousRelOffsets == null || previousRelOffsets.isEmpty()) {
            return new SyncDiff(List.of(), desired);
        }
        Set<Cell> toRemove = new LinkedHashSet<>();
        for (Cell oldRel : previousRelOffsets) {
            if (oldRel != null && !desired.containsKey(oldRel)) {
                toRemove.add(oldRel);
            }
        }
        return new SyncDiff(List.copyOf(toRemove), desired);
    }

    /**
     * Converts a proxy cell's offset relative to the anchor {@code (dx, dy, dz) = proxyPos - anchorPos}
     * into the pure relative {@code anchorOffset = anchorPos - proxyPos = (-dx, -dy, -dz)} stored in
     * {@link WorkbenchColliderCellData}.
     */
    public static Cell anchorOffsetForProxy(Cell relProxyOffset) {
        Objects.requireNonNull(relProxyOffset, "relProxyOffset");
        return new Cell(-relProxyOffset.x(), -relProxyOffset.y(), -relProxyOffset.z());
    }

    /** Computes pure relative {@code anchorOffset = anchorCell - proxyCell} for world/compat NBT conversion. */
    public static Cell relativeAnchorOffset(Cell anchorCell, Cell proxyCell) {
        Objects.requireNonNull(anchorCell, "anchorCell");
        Objects.requireNonNull(proxyCell, "proxyCell");
        return new Cell(
                anchorCell.x() - proxyCell.x(),
                anchorCell.y() - proxyCell.y(),
                anchorCell.z() - proxyCell.z());
    }

    /** Resolves {@code proxyCell + proxyData.anchorOffset()} back to the owning anchor cell. */
    public static Optional<Cell> resolveAnchorCell(Cell proxyCell, WorkbenchColliderCellData proxyData) {
        Objects.requireNonNull(proxyCell, "proxyCell");
        if (proxyData == null || proxyData.anchorOffset().isEmpty()) {
            return Optional.empty();
        }
        return offsetCell(proxyCell, proxyData.anchorOffset().get());
    }

    /** Imported offsets outside the local integer grid must not wrap to a different carriage cell. */
    public static Optional<Cell> offsetCell(Cell origin, Cell offset) {
        long x = (long) origin.x() + offset.x();
        long y = (long) origin.y() + offset.y();
        long z = (long) origin.z() + offset.z();
        if (x != (int) x || y != (int) y || z != (int) z) return Optional.empty();
        return Optional.of(new Cell((int) x, (int) y, (int) z));
    }

    private static void collectClippedCells(List<CollisionBox> entries, boolean isStatic,
                                            List<AABB> anchorStatic, List<AABB> anchorDoor,
                                            Map<Cell, MutableCellBoxes> external) {
        for (CollisionBox cb : entries) {
            if (cb == null || !cb.enabled()) continue;
            int minDx = Math.max(MIN_CELL_OFFSET, (int) Math.floor(cb.minX()));
            int minDy = Math.max(MIN_CELL_OFFSET, (int) Math.floor(cb.minY()));
            int minDz = Math.max(MIN_CELL_OFFSET, (int) Math.floor(cb.minZ()));
            int maxDx = Math.min(MAX_CELL_OFFSET, (int) Math.ceil(cb.maxX()) - 1);
            int maxDy = Math.min(MAX_CELL_OFFSET, (int) Math.ceil(cb.maxY()) - 1);
            int maxDz = Math.min(MAX_CELL_OFFSET, (int) Math.ceil(cb.maxZ()) - 1);
            for (int dx = minDx; dx <= maxDx; dx++) {
                for (int dy = minDy; dy <= maxDy; dy++) {
                    for (int dz = minDz; dz <= maxDz; dz++) {
                        double x0 = Math.max(0.0, Math.min(1.0, (double) cb.minX() - dx));
                        double y0 = Math.max(0.0, Math.min(1.0, (double) cb.minY() - dy));
                        double z0 = Math.max(0.0, Math.min(1.0, (double) cb.minZ() - dz));
                        double x1 = Math.max(0.0, Math.min(1.0, (double) cb.maxX() - dx));
                        double y1 = Math.max(0.0, Math.min(1.0, (double) cb.maxY() - dy));
                        double z1 = Math.max(0.0, Math.min(1.0, (double) cb.maxZ() - dz));
                        if (x1 - x0 <= MIN_SLICE_EXTENT
                                || y1 - y0 <= MIN_SLICE_EXTENT
                                || z1 - z0 <= MIN_SLICE_EXTENT) {
                            continue;
                        }
                        AABB clipped = new AABB(x0, y0, z0, x1, y1, z1);
                        if (dx == 0 && dy == 0 && dz == 0) {
                            if (isStatic) anchorStatic.add(clipped);
                            else anchorDoor.add(clipped);
                        } else {
                            Cell relCell = new Cell(dx, dy, dz);
                            MutableCellBoxes cd = external.computeIfAbsent(
                                    relCell, k -> new MutableCellBoxes(new ArrayList<>(), new ArrayList<>()));
                            if (isStatic) cd.staticBoxes().add(clipped);
                            else cd.doorBoxes().add(clipped);
                        }
                    }
                }
            }
        }
    }

    private static List<AABB> combineBoxes(List<AABB> a, List<AABB> b) {
        if (a.isEmpty() && b.isEmpty()) return List.of();
        if (a.isEmpty()) return List.copyOf(b);
        if (b.isEmpty()) return List.copyOf(a);
        List<AABB> out = new ArrayList<>(a.size() + b.size());
        out.addAll(a);
        out.addAll(b);
        return List.copyOf(out);
    }
}
