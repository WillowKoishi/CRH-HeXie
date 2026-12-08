package willow.train.hexie.base.space.payload;

import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Pure-Java strong-typed {@link AttachmentPayload} binding a bogey directly onto ANY arbitrary
 * floor block cell (using that host block itself as the carriage floor, without replacing the block).
 *
 * <p>Preserves full {@link BogeyCellData} tuning ({@code bogeyTypeId}, {@code floorHeight},
 * {@code longitudinal}, {@code reversed}) and horizontal axis ({@code xAxis}), with exact CW
 * 90-degree rotation parity across Assembly Bench pack/expand cycles.
 */
public record BogeyAttachmentPayload(
        UUID id,
        Cell anchorCell,
        BogeyCellData bogey,
        boolean xAxis
) implements AttachmentPayload {

    public BogeyAttachmentPayload {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(anchorCell, "anchorCell");
        Objects.requireNonNull(bogey, "bogey");
    }

    public static BogeyAttachmentPayload create(Cell anchorCell, String bogeyTypeId, boolean xAxis) {
        String resolvedId = (bogeyTypeId == null || bogeyTypeId.isBlank()) ? "hexie:cw2" : bogeyTypeId;
        int defaultHeight = BogeyCellData.defaultFloorHeightFor(resolvedId);
        return new BogeyAttachmentPayload(
                UUID.randomUUID(),
                anchorCell,
                new BogeyCellData(resolvedId, defaultHeight, 0, false, false, false),
                xAxis);
    }

    public BogeyAttachmentPayload withNewId(UUID nextId) {
        Objects.requireNonNull(nextId, "nextId");
        return nextId.equals(id) ? this : new BogeyAttachmentPayload(nextId, anchorCell, bogey, xAxis);
    }

    public BogeyAttachmentPayload withAnchorCell(Cell nextAnchor) {
        Objects.requireNonNull(nextAnchor, "nextAnchor");
        return nextAnchor.equals(anchorCell) ? this : new BogeyAttachmentPayload(id, nextAnchor, bogey, xAxis);
    }

    public BogeyAttachmentPayload withBogey(BogeyCellData nextBogey) {
        Objects.requireNonNull(nextBogey, "nextBogey");
        return nextBogey.equals(bogey) ? this : new BogeyAttachmentPayload(id, anchorCell, nextBogey, xAxis);
    }

    public BogeyAttachmentPayload withXAxis(boolean nextXAxis) {
        return nextXAxis == xAxis ? this : new BogeyAttachmentPayload(id, anchorCell, bogey, nextXAxis);
    }

    @Override
    public int typeTag() {
        return TAG_BOGEY;
    }

    @Override
    public BogeyAttachmentPayload rotateCW(int steps) {
        return rotateCW(steps, anchorCell);
    }

    public BogeyAttachmentPayload rotateCW(int steps, Cell rotatedAnchor) {
        Objects.requireNonNull(rotatedAnchor, "rotatedAnchor");
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 0) {
            return rotatedAnchor.equals(anchorCell) ? this : withAnchorCell(rotatedAnchor);
        }
        BogeyCellData rotatedBogey = bogey.rotateCW(s, xAxis);
        boolean axisSignFlip = (s == 2) || (s == 1 && !xAxis) || (s == 3 && xAxis);
        if (axisSignFlip) {
            rotatedBogey = rotatedBogey.withReversed(!rotatedBogey.reversed());
        }
        boolean nextXAxis = (s & 1) != 0 ? !xAxis : xAxis;
        return new BogeyAttachmentPayload(id, rotatedAnchor, rotatedBogey, nextXAxis);
    }
}
