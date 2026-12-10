package willow.train.hexie.render.scene;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.LightSubmission;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;

/**
 * Reliable incremental structural scene transaction ({@code Core -> Renderer}).
 * Emitted ONLY on node creation, structural edits, opening confirmation, or teardown —
 * zero transactions are emitted during steady-state 350 km/h train cruise.
 */
public record SceneTxn(
        long sceneEpoch,
        String sourceId,
        long seq,
        long baseSeq,
        long resourceGen,
        List<Op> operations
) {
    public SceneTxn {
        sourceId = (sourceId == null || sourceId.isBlank()) ? "default" : sourceId;
        operations = (operations == null || operations.isEmpty()) ? List.of() : List.copyOf(operations);
    }

    public sealed interface Op permits
            DefineNode, BindVisual, PatchStyle, PatchSurface, PatchLight,
            SetBellowsDeform, TransferFaceOwner, RemoveNode, ResetSource {}

    public record DefineNode(
            long nodeId,
            long parentNodeId,
            RenderPose localBind,
            float boundCenterX, float boundCenterY, float boundCenterZ, float boundRadius,
            long structureRev
    ) implements Op {
        public DefineNode {
            Objects.requireNonNull(localBind, "localBind");
        }
    }

    public record BindVisual(
            long nodeId,
            List<ModelPartRef> parts,
            List<String> materialSlots,
            long expectedRev,
            boolean transientPreview
    ) implements Op {
        public BindVisual {
            parts = parts == null ? List.of() : List.copyOf(parts);
            materialSlots = materialSlots == null ? List.of() : List.copyOf(materialSlots);
        }
    }

    public record PatchStyle(long nodeId, InstanceParams style) implements Op {
        public PatchStyle {
            Objects.requireNonNull(style, "style");
        }
    }

    public record PatchSurface(long nodeId, String surfaceId, float uvScrollOriginSec, float uvScrollSpeed) implements Op {
        public PatchSurface {
            Objects.requireNonNull(surfaceId, "surfaceId");
        }
    }

    public record PatchLight(long nodeId, LightSubmission light) implements Op {}

    /** Analytic GPU vertex-shader bellows deformation binding (8 floats, zero CPU vertex rewrite). */
    public record SetBellowsDeform(
            long nodeId,
            float baseZ, float frontZ, float maxThickness, float deltaAtOrigin,
            float slopeX, float slopeY, float lowerY, float upperY
    ) implements Op {}

    /** Atomic main+shadow face ownership handover for multi-cell window cutouts (zero hole flash). */
    public record TransferFaceOwner(
            List<Cell> cells,
            long oldOwnerNodeId,
            long newOwnerNodeId,
            long expectedRev
    ) implements Op {
        public TransferFaceOwner {
            cells = cells == null ? List.of() : List.copyOf(cells);
        }
    }

    public record RemoveNode(long nodeId, long expectedRev) implements Op {}

    public record ResetSource(long snapshotSeq) implements Op {}
}
