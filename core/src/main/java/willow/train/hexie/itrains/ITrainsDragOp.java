package willow.train.hexie.itrains;

import java.util.UUID;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.sticker.StickerData;

/**
 * Strong-typed pure-Java drag protocol operations dispatched from the iTrains 3D overview stage
 * to move attached Stickers (window or decal) or FreePlace blocks strictly by positional offsets.
 *
 * <p>Structurally eliminates arbitrary client payload injection: neither variant carries a
 * {@code modelId}, sticker mode, image hash, or raw serialized tag string — the server locks
 * identity and mode from authoritative world/consist state and validates finite bounds.
 */
public sealed interface ITrainsDragOp permits ITrainsDragOp.MoveSticker, ITrainsDragOp.MoveFreePlace {
    float MAX_STICKER_OFFSET = StickerData.MAX_OFFSET;
    float MAX_FREE_PLACE_OFFSET = FreePlaceConfig.MAX_OFFSET;

    boolean running();

    UUID carriageId();

    Cell staticOrigin();

    boolean hasValidTarget();

    boolean hasFiniteCoordinates();

    default boolean isValid() {
        return hasValidTarget() && hasFiniteCoordinates();
    }

    /** Moves an existing sticker strictly along its current anchor plane ({@code offsetU}, {@code offsetV}). */
    record MoveSticker(
            boolean running,
            UUID carriageId,
            Cell staticOrigin,
            UUID stickerId,
            float offsetU,
            float offsetV
    ) implements ITrainsDragOp {
        public static MoveSticker forRunning(UUID carriageId, UUID stickerId, float offsetU, float offsetV) {
            return new MoveSticker(true, carriageId, null, stickerId, offsetU, offsetV);
        }

        public static MoveSticker forStatic(Cell staticOrigin, UUID stickerId, float offsetU, float offsetV) {
            return new MoveSticker(false, null, staticOrigin, stickerId, offsetU, offsetV);
        }

        @Override
        public boolean hasValidTarget() {
            return (running ? carriageId != null : staticOrigin != null) && stickerId != null;
        }

        @Override
        public boolean hasFiniteCoordinates() {
            return Float.isFinite(offsetU) && Float.isFinite(offsetV);
        }

        /** Returns a copy with finite planar offsets clamped to {@code [-MAX_STICKER_OFFSET, +MAX_STICKER_OFFSET]}. */
        public MoveSticker clamped() {
            if (!hasFiniteCoordinates()) {
                throw new IllegalArgumentException("Non-finite sticker drag coordinates");
            }
            float cu = clamp(offsetU, MAX_STICKER_OFFSET);
            float cv = clamp(offsetV, MAX_STICKER_OFFSET);
            if (cu == offsetU && cv == offsetV) return this;
            return new MoveSticker(running, carriageId, staticOrigin, stickerId, cu, cv);
        }
    }

    /** Moves an existing FreePlace block strictly by sub-block offsets ({@code offsetX}, {@code offsetY}, {@code offsetZ}). */
    record MoveFreePlace(
            boolean running,
            UUID carriageId,
            Cell staticOrigin,
            Cell targetCell,
            float offsetX,
            float offsetY,
            float offsetZ
    ) implements ITrainsDragOp {
        public static MoveFreePlace forRunning(
                UUID carriageId, Cell targetCell, float offsetX, float offsetY, float offsetZ) {
            return new MoveFreePlace(true, carriageId, null, targetCell, offsetX, offsetY, offsetZ);
        }

        public static MoveFreePlace forStatic(
                Cell staticOrigin, Cell targetCell, float offsetX, float offsetY, float offsetZ) {
            return new MoveFreePlace(false, null, staticOrigin, targetCell, offsetX, offsetY, offsetZ);
        }

        @Override
        public boolean hasValidTarget() {
            return (running ? carriageId != null : staticOrigin != null) && targetCell != null;
        }

        @Override
        public boolean hasFiniteCoordinates() {
            return Float.isFinite(offsetX) && Float.isFinite(offsetY) && Float.isFinite(offsetZ);
        }

        /** Returns a copy with finite offsets clamped to {@code [-MAX_FREE_PLACE_OFFSET, +MAX_FREE_PLACE_OFFSET]}. */
        public MoveFreePlace clamped() {
            if (!hasFiniteCoordinates()) {
                throw new IllegalArgumentException("Non-finite FreePlace drag coordinates");
            }
            float cx = clamp(offsetX, MAX_FREE_PLACE_OFFSET);
            float cy = clamp(offsetY, MAX_FREE_PLACE_OFFSET);
            float cz = clamp(offsetZ, MAX_FREE_PLACE_OFFSET);
            if (cx == offsetX && cy == offsetY && cz == offsetZ) return this;
            return new MoveFreePlace(running, carriageId, staticOrigin, targetCell, cx, cy, cz);
        }
    }

    private static float clamp(float value, float limit) {
        return Math.max(-limit, Math.min(limit, value));
    }
}
