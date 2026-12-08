package willow.train.hexie.base.space.payload;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.math.BlockRotation;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;

/**
 * Pure-Java SSOT payload for {@code model_workbench_collider} ({@code ModelWorkbenchColliderBlockEntity}):
 * stores relative {@code anchorOffset} ({@code anchorPos - cellPos}, zero absolute world coordinates)
 * and clipped cell-local static and door {@link AABB} lists ({@code wb_sb} / {@code wb_db}).
 */
public record WorkbenchColliderCellData(
        Optional<Cell> anchorOffset,
        List<AABB> staticBoxes,
        List<AABB> doorBoxes
) implements CellPayload {

    public static final int MAX_BOXES = 256;

    public static final WorkbenchColliderCellData EMPTY =
            new WorkbenchColliderCellData(Optional.empty(), List.of(), List.of());

    public WorkbenchColliderCellData {
        Objects.requireNonNull(anchorOffset, "anchorOffset");
        staticBoxes = copyBoxes(staticBoxes);
        doorBoxes = copyBoxes(doorBoxes);
    }

    public WorkbenchColliderCellData(Cell anchorOffset, List<AABB> staticBoxes, List<AABB> doorBoxes) {
        this(Optional.ofNullable(anchorOffset), staticBoxes, doorBoxes);
    }

    public WorkbenchColliderCellData(int anchorOffsetX, int anchorOffsetY, int anchorOffsetZ,
                                     List<AABB> staticBoxes, List<AABB> doorBoxes) {
        this(Optional.of(new Cell(anchorOffsetX, anchorOffsetY, anchorOffsetZ)), staticBoxes, doorBoxes);
    }

    private static List<AABB> copyBoxes(List<AABB> boxes) {
        if (boxes == null || boxes.isEmpty()) return List.of();
        int limit = Math.min(boxes.size(), MAX_BOXES);
        List<AABB> out = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            AABB b = Objects.requireNonNull(boxes.get(i), "box");
            if (!Double.isFinite(b.minX()) || !Double.isFinite(b.minY()) || !Double.isFinite(b.minZ())
                    || !Double.isFinite(b.maxX()) || !Double.isFinite(b.maxY()) || !Double.isFinite(b.maxZ())) {
                throw new IllegalArgumentException("Non-finite AABB coordinate");
            }
            out.add(b);
        }
        return List.copyOf(out);
    }

    public boolean hasAnchor() {
        return anchorOffset.isPresent();
    }

    public int anchorOffsetX() {
        return anchorOffset.map(Cell::x).orElse(0);
    }

    public int anchorOffsetY() {
        return anchorOffset.map(Cell::y).orElse(0);
    }

    public int anchorOffsetZ() {
        return anchorOffset.map(Cell::z).orElse(0);
    }

    public boolean hasDoorBoxes() {
        return !doorBoxes.isEmpty();
    }

    /**
     * Rotates the relative {@code anchorOffset} around origin {@code (0, 0, 0)} and rotates
     * every cell-local static/door box around block center {@code (0.5, y, 0.5)}.
     */
    @Override
    public WorkbenchColliderCellData rotateCW(int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 0) return this;
        Optional<Cell> nextAnchor = anchorOffset.map(off -> PayloadUtil.rotateCellHorizontalCW(off, s));
        Face facing = PayloadUtil.facingForQuarterTurns(s);
        return new WorkbenchColliderCellData(
                nextAnchor,
                rotateBoxes(staticBoxes, facing),
                rotateBoxes(doorBoxes, facing));
    }

    private static List<AABB> rotateBoxes(List<AABB> boxes, Face facing) {
        if (boxes.isEmpty()) return List.of();
        List<AABB> out = new ArrayList<>(boxes.size());
        for (AABB b : boxes) {
            out.add(BlockRotation.rotate(b, facing));
        }
        return out;
    }

    @Override
    public int typeTag() {
        return TAG_WORKBENCH_COLLIDER;
    }
}
