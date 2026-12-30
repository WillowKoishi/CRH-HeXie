package willow.train.hexie.custom.freeplace;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.collision.SeatLayout;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Z9 Free Place (随心放) pure-Java immutable model and 3D sub-block transform configuration,
 * migrated verbatim from {@code willow.train.hexie.core.freeplace.FreePlaceConfig} with zero MC/JOML dependency.
 */
public record FreePlaceConfig(
        String modelId,
        float yaw,
        float pitch,
        float roll,
        float offsetX,
        float offsetY,
        float offsetZ,
        RackProfile rackProfile
) {
    public static final float MAX_OFFSET = FreePlaceCellData.MAX_OFFSET;
    private static final Cell ORIGIN = new Cell(0, 0, 0);
    public static final String MODEL_HARD_SEAT = FreePlaceModel.ID_HARD_SEAT;
    public static final String MODEL_SOFT_SEAT = FreePlaceModel.ID_SOFT_SEAT;
    public static final String ITEM_MODEL_TAG = "HexieFreePlaceModel";
    public static final String SEAT_ANCHOR_PREFIX = "hexie_fp_anchor:";

    /** Local seat cushion offsets relative to block center {@code (0.5, 0, 0.5)} for {@code HARD_SEAT} (facing NORTH). */
    public static final List<Vec> HARD_SEAT_LOCAL_OFFSETS = SeatLayout.HARD_SEAT_LOCAL_OFFSETS;

    /** Local seat anchor offset relative to block center {@code (0.5, 0.5, 0.5)} for {@code SOFT_SEAT}. */
    public static final Vec SOFT_SEAT_LOCAL_OFFSET = SeatLayout.SOFT_SEAT_LOCAL_OFFSET;

    /** Default unoffset selection shape for seat models ({@code box(2, 0, 2, 14, 12, 14)}). */
    public static final AABB SEAT_DEFAULT_OUTLINE = new AABB(2.0 / 16.0, 0.0, 2.0 / 16.0, 14.0 / 16.0, 12.0 / 16.0, 14.0 / 16.0);

    /** Default unoffset collision shape for seat models ({@code box(2, 0, 2, 14, 4, 14)}). */
    public static final AABB SEAT_LOW_COLLISION = new AABB(2.0 / 16.0, 0.0, 2.0 / 16.0, 14.0 / 16.0, 4.0 / 16.0, 14.0 / 16.0);

    public static final FreePlaceConfig DEFAULT =
            new FreePlaceConfig(FreePlaceModel.HARD_SEAT.id(), 0f, 0f, 0f, 0f, 0f, 0f);

    public enum MirrorMode { NONE, LEFT_RIGHT, FRONT_BACK }

    public FreePlaceConfig(String modelId, float yaw, float pitch, float roll,
                           float offsetX, float offsetY, float offsetZ) {
        this(modelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, RackProfile.STANDARD);
    }

    public FreePlaceConfig {
        String trimmed = modelId == null ? null : modelId.trim();
        modelId = FreePlaceModel.fromId(trimmed).id();
        yaw = normalizeAngle(yaw);
        pitch = clampAngle(pitch);
        roll = clampAngle(roll);
        offsetX = clampOffset(offsetX);
        offsetY = clampOffset(offsetY);
        offsetZ = clampOffset(offsetZ);
        if (rackProfile == null || !FreePlaceModel.ID_LUGGAGE_RACK.equals(modelId)) rackProfile = RackProfile.STANDARD;
    }

    public FreePlaceModel model() {
        return FreePlaceModel.fromId(modelId);
    }

    public FreePlaceConfig withModel(String nextModelId) {
        return new FreePlaceConfig(nextModelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, rackProfile);
    }

    public FreePlaceConfig withRackProfile(RackProfile next) {
        if (rackProfile.equals(next)) return this;
        return new FreePlaceConfig(modelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, next);
    }

    public FreePlaceConfig withRotation(float nextYaw, float nextPitch, float nextRoll) {
        return new FreePlaceConfig(modelId, nextYaw, nextPitch, nextRoll, offsetX, offsetY, offsetZ, rackProfile);
    }

    public FreePlaceConfig withOffset(float nextX, float nextY, float nextZ) {
        return new FreePlaceConfig(modelId, yaw, pitch, roll, nextX, nextY, nextZ, rackProfile);
    }

    /** Resets rotation and offset to zero while preserving {@link #modelId()}. */
    public FreePlaceConfig resetPose() {
        return new FreePlaceConfig(modelId, 0f, 0f, 0f, 0f, 0f, 0f, rackProfile);
    }

    /** Converts seamlessly to the Z0 SSOT {@link FreePlaceCellData} payload. */
    public FreePlaceCellData toCellData() {
        return new FreePlaceCellData(modelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, "", "", null, rackProfile);
    }

    /** Converts seamlessly from a Z0 SSOT {@link FreePlaceCellData} payload. */
    public static FreePlaceConfig fromCellData(FreePlaceCellData data) {
        if (data == null) {
            return DEFAULT;
        }
        return new FreePlaceConfig(data.modelId(), data.yaw(), data.pitch(), data.roll(),
                data.offsetX(), data.offsetY(), data.offsetZ(), data.rackProfile());
    }

    /** A missing fp_model decodes as a hard seat. Fixed equipment takes its model from the block. */
    public static FreePlaceConfig fromCellData(BlockId blockId, FreePlaceCellData data) {
        FreePlaceConfig cfg = fromCellData(data);
        FreePlaceModel fixed = FreePlaceModel.findByBlockId(blockId).orElse(null);
        return fixed != null && !fixed.seat() && !fixed.id().equals(cfg.modelId())
                ? cfg.withModel(fixed.id()) : cfg;
    }

    /** Transforms rotation &amp; sub-block offset by Mirror (applied first) then clockwise 90-deg steps around Y. */
    public FreePlaceConfig transform(MirrorMode mirror, int cwQuarterTurns) {
        float nextYaw = yaw;
        float nextRoll = roll;
        float ox = offsetX;
        float oz = offsetZ;
        if (mirror == MirrorMode.LEFT_RIGHT) {
            nextYaw = 180f - nextYaw;
            nextRoll = -nextRoll;
            oz = -oz;
        } else if (mirror == MirrorMode.FRONT_BACK) {
            nextYaw = -nextYaw;
            nextRoll = -nextRoll;
            ox = -ox;
        }
        switch (Math.floorMod(cwQuarterTurns, 4)) {
            case 1 -> {
                nextYaw += 90f;
                float tmp = ox;
                ox = -oz;
                oz = tmp;
            }
            case 2 -> {
                nextYaw += 180f;
                ox = -ox;
                oz = -oz;
            }
            case 3 -> {
                nextYaw += 270f;
                float tmp = ox;
                ox = oz;
                oz = -tmp;
            }
            default -> {}
        }
        return new FreePlaceConfig(modelId, nextYaw, pitch, nextRoll, ox, offsetY, oz, rackProfile);
    }

    /** Transforms rotation &amp; sub-block offset using Z0 {@link FreePlaceCellData.MirrorMode}. */
    public FreePlaceConfig transform(FreePlaceCellData.MirrorMode mirror, int cwQuarterTurns) {
        MirrorMode mapped = mirror == null ? MirrorMode.NONE : switch (mirror) {
            case LEFT_RIGHT -> MirrorMode.LEFT_RIGHT;
            case FRONT_BACK -> MirrorMode.FRONT_BACK;
            case NONE -> MirrorMode.NONE;
        };
        return transform(mapped, cwQuarterTurns);
    }

    /** Rotates clockwise around the vertical Y axis by {@code cwQuarterTurns} 90-degree steps. */
    public FreePlaceConfig rotateCW(int cwQuarterTurns) {
        int steps = Math.floorMod(cwQuarterTurns, 4);
        return steps == 0 ? this : transform(MirrorMode.NONE, steps);
    }

    /** Returns CW quarter-turns relative to canonical {@link Face#NORTH}. */
    public static int quarterTurnsForFacing(Face facing) {
        if (facing == null) {
            return 0;
        }
        return switch (facing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
    }

    /**
     * Initial yaw matching HeXie seat placement convention:
     * <ul>
     *   <li>Clicking a horizontal wall face points the seat outward from the wall (backrest flush to wall).</li>
     *   <li>Clicking a floor/ceiling face points the seat toward the player (opposite player horizontal facing).</li>
     * </ul>
     */
    public static float initialYawForPlacement(Face clickedFace, Face playerHorizontalDir) {
        Face target;
        if (clickedFace != null && clickedFace != Face.UP && clickedFace != Face.DOWN) {
            target = clickedFace;
        } else {
            Face horiz = (playerHorizontalDir != null && playerHorizontalDir != Face.UP && playerHorizontalDir != Face.DOWN)
                    ? playerHorizontalDir : Face.SOUTH;
            target = horiz.opposite();
        }
        return switch (target) {
            case EAST -> 90f;
            case SOUTH -> 180f;
            case WEST -> 270f;
            default -> 0f;
        };
    }

    /** Exact YXZ Euler rotation quaternion {@code R_y(-yaw) * R_x(pitch) * R_z(roll)} shared across render, physics &amp; seats. */
    public Quat rotationQuat() {
        return Quat.fromEulerYXZ(Math.toRadians(-yaw), Math.toRadians(pitch), Math.toRadians(roll));
    }

    /**
     * Computes cell-local seat anchor coordinates (relative to cell origin {@code (0, 0, 0)}):
     * 4 spots for {@link FreePlaceModel#HARD_SEAT}, 1 spot for {@link FreePlaceModel#SOFT_SEAT}
     * (or other seat models), and an empty list for non-seat models (such as AC units).
     */
    public List<Vec> seatLocalPositions() {
        return seatWorldPositions(ORIGIN);
    }

    /**
     * Computes world-space seat anchor coordinates for this placed model (4 seats for {@code HARD_SEAT},
     * 1 seat for {@code SOFT_SEAT}, empty for non-seat models), transformed by YXZ rotation and sub-block offset.
     */
    public List<Vec> seatWorldPositions(Cell cell) {
        FreePlaceModel model = model();
        return seatPositions(cell, model == FreePlaceModel.HARD_SEAT, model.seat());
    }

    /** Explicit-flag overload preserved for compatibility with callers passing pre-resolved seat flags. */
    public List<Vec> seatPositions(Cell cell, boolean isHardSeat, boolean isSeat) {
        Objects.requireNonNull(cell, "cell");
        return isSeat ? SeatLayout.freePlacePositions(cell, rotationQuat(), isHardSeat, offsetX, offsetY, offsetZ)
                : List.of();
    }

    /** Legacy free-place blocks may predate the model payload. A missing pack is not a hard seat. */
    public static List<Vec> seatPositions(BlockStateData state, Cell cell) {
        FreePlaceCellData data = state.payloadAs(FreePlaceCellData.class).orElse(null);
        if (data == null) {
            if (state.blockId().equals(FreePlaceModel.HARD_SEAT.itemId())) return DEFAULT.seatWorldPositions(cell);
            if (state.blockId().equals(FreePlaceModel.SOFT_SEAT.itemId())) return DEFAULT.seatPositions(cell, false, true);
            return List.of();
        }
        if (!FreePlaceModel.isKnownId(data.modelId())) return List.of();
        return fromCellData(state.blockId(), data).seatWorldPositions(cell);
    }

    /** Transforms a local AABB through the exact center, YXZ rotation, and sub-block offset used by all renderers. */
    public AABB transformedBounds(AABB local) {
        Objects.requireNonNull(local, "local");
        Quat q = rotationQuat();
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int corner = 0; corner < 8; corner++) {
            Vec p = q.rotate(new Vec(
                    ((corner & 1) == 0 ? local.minX() : local.maxX()) - 0.5,
                    ((corner & 2) == 0 ? local.minY() : local.maxY()) - 0.5,
                    ((corner & 4) == 0 ? local.minZ() : local.maxZ()) - 0.5
            ));
            double px = p.x() + 0.5 + offsetX;
            double py = p.y() + 0.5 + offsetY;
            double pz = p.z() + 0.5 + offsetZ;
            minX = Math.min(minX, px);
            minY = Math.min(minY, py);
            minZ = Math.min(minZ, pz);
            maxX = Math.max(maxX, px);
            maxY = Math.max(maxY, py);
            maxZ = Math.max(maxZ, pz);
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Unposed model bounds, including the current shelf depth and rise. */
    public AABB bounds() {
        var model = model();
        return model == FreePlaceModel.LUGGAGE_RACK ? LuggageRack.bounds(rackProfile) : model.bounds();
    }

    /** Full posed physical bounds of {@link #model()}. */
    public AABB transformedModelBounds() {
        return transformedBounds(bounds());
    }

    /**
     * Selection/outline AABB matching {@code FreePlaceBlock.getShape}:
     * full {@link #transformedModelBounds()} for non-seat equipment (AC units),
     * or {@link #SEAT_DEFAULT_OUTLINE} shifted by sub-block offset for seats.
     */
    public AABB selectionBounds() {
        if (!model().seat()) {
            return transformedModelBounds();
        }
        return shiftBounds(SEAT_DEFAULT_OUTLINE, offsetX, offsetY, offsetZ);
    }

    /**
     * Collision AABB matching {@code FreePlaceBlock.getCollisionShape} and {@code Carriage25AirConditionerBlock}:
     * full {@link #transformedModelBounds()} for non-seat equipment (AC units),
     * or {@link #SEAT_LOW_COLLISION} shifted by sub-block offset for seats.
     */
    public AABB collisionBounds() {
        if (!model().seat()) {
            return transformedModelBounds();
        }
        return shiftBounds(SEAT_LOW_COLLISION, offsetX, offsetY, offsetZ);
    }

    /**
     * Placement reference probe AABB for this posed config ({@code 0.5 x 0.5} centered horizontally on
     * {@link #transformedModelBounds()} for roof AC units; {@code null} for seats).
     */
    public AABB placementProbeBounds() {
        return model().placementProbeBounds(this);
    }

    /** Formats the persisted seat-entity anchor tag ({@code "hexie_fp_anchor:x,y,z"}). */
    public static String formatSeatAnchorTag(Cell anchor) {
        Objects.requireNonNull(anchor, "anchor");
        return SEAT_ANCHOR_PREFIX + anchor.x() + "," + anchor.y() + "," + anchor.z();
    }

    /** Parses the anchor {@link Cell} from an entity tag collection, or {@code null} if absent/malformed. */
    public static Cell parseSeatAnchorTag(Collection<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        for (String tag : tags) {
            if (tag == null || !tag.startsWith(SEAT_ANCHOR_PREFIX)) {
                continue;
            }
            String[] parts = tag.substring(SEAT_ANCHOR_PREFIX.length()).split(",");
            if (parts.length != 3) {
                continue;
            }
            try {
                return new Cell(
                        Integer.parseInt(parts[0]),
                        Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static AABB shiftBounds(AABB box, double dx, double dy, double dz) {
        return new AABB(
                box.minX() + dx, box.minY() + dy, box.minZ() + dz,
                box.maxX() + dx, box.maxY() + dy, box.maxZ() + dz);
    }

    private static float normalizeAngle(float deg) {
        if (!Float.isFinite(deg)) {
            return 0f;
        }
        float r = deg % 360f;
        if (r < 0f) {
            r += 360f;
        }
        return r == 0f ? 0f : r;
    }

    private static float clampAngle(float deg) {
        if (!Float.isFinite(deg)) {
            return 0f;
        }
        float clamped = Math.max(-180f, Math.min(180f, deg));
        return clamped == 0f ? 0f : clamped;
    }

    private static float clampOffset(float v) {
        if (!Float.isFinite(v)) {
            return 0f;
        }
        float clamped = Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, v));
        return clamped == 0f ? 0f : clamped;
    }
}
