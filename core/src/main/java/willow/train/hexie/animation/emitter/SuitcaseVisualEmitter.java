package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.SuitcaseCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.luggage.SuitcaseStyle;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java HeXieRenderEngine emitter for standing floor suitcases ({@code hexie:suitcase}) in
 * both static worlds and assembled running carriages.
 *
 * <p>On running carriages, caches by immutable {@code live} cell map identity so motion ticks cost
 * zero scans while live {@code CellPatch} additions/removals reflect immediately without re-baking
 * the carriage's rigid body.</p>
 */
public final class SuitcaseVisualEmitter {
    public static final BlockId SUITCASE_BLOCK_ID = BlockId.hexie("suitcase");

    private Map<Cell, BlockStateData> snapshot;
    private List<ModelPartRef> instances = List.of();

    public SuitcaseVisualEmitter() {}

    public static boolean isSuitcaseBlock(BlockStateData state) {
        return state != null && SUITCASE_BLOCK_ID.equals(state.blockId());
    }

    /** Returns all standing suitcase parts in a carriage's live cell map (cached by map reference). */
    List<ModelPartRef> carriage(Map<Cell, BlockStateData> live) {
        if (snapshot != live) {
            List<ModelPartRef> parts = null;
            for (var e : live.entrySet()) {
                BlockStateData st = e.getValue();
                if (!isSuitcaseBlock(st)) continue;
                SuitcaseCellData data = st.payloadAs(SuitcaseCellData.class).orElse(SuitcaseCellData.DEFAULT);
                if (parts == null) parts = new ArrayList<>(4);
                parts.add(standingPart(e.getKey(), data));
            }
            instances = parts == null ? List.of() : List.copyOf(parts);
            snapshot = live;
        }
        return instances;
    }

    /** Emits a single standing suitcase {@link ModelPartRef} anchored at {@code cell}. */
    public static ModelPartRef standingPart(Cell cell, SuitcaseCellData data) {
        SuitcaseCellData d = data != null ? data : SuitcaseCellData.DEFAULT;
        SuitcaseStyle style = d.style();
        Quat rot = Quat.rotationY(Math.toRadians(-d.yawDeg()));
        // Model bottom-center sits at local (0.5, 0.0, 0.5). Pivot around bottom-center so yaw rotates in place.
        Vec pivot = new Vec(0.5, 0.0, 0.5);
        Vec target = new Vec(cell.x() + 0.5 + d.offsetX(), cell.y(), cell.z() + 0.5 + d.offsetZ());
        Vec translation = target.subtract(rot.rotate(pivot));
        RenderPose pose = RenderPose.rigid(translation, rot);
        return ModelPartRef.of(style.bodyModelPath(), "cutout", pose);
    }
}
