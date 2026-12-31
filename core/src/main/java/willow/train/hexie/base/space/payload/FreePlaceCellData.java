package willow.train.hexie.base.space.payload;

/**
 * Pure-Java SSOT payload for {@code free_place} blocks ({@code FreePlaceBlockEntity} / {@code FreePlaceConfig}):
 * stable model identifier, 3-axis Euler orientation (degrees), and sub-block center offset clamped to {@code [-2, +2]}.
 */
public record FreePlaceCellData(
        String modelId,
        float yaw,
        float pitch,
        float roll,
        float offsetX,
        float offsetY,
        float offsetZ,
        String leftCargo,
        String rightCargo,
        LayoutMember member,
        RackProfile rackProfile
) implements CellPayload {

    public static final float MAX_OFFSET = 2.0f;
    public static final String DEFAULT_MODEL_ID = "hard_seat";
    public static final int MAX_MODEL_ID_LENGTH = 64;
    /** ASCII Base64 per slot. Fits both a vanilla NBT string and the carriage payload codec. */
    public static final int MAX_CARGO_LENGTH = 32_768;

    public static final FreePlaceCellData DEFAULT =
            new FreePlaceCellData(DEFAULT_MODEL_ID, 0f, 0f, 0f, 0f, 0f, 0f);

    public enum MirrorMode { NONE, LEFT_RIGHT, FRONT_BACK }

    public FreePlaceCellData(String modelId, float yaw, float pitch, float roll,
                             float offsetX, float offsetY, float offsetZ, String leftCargo, String rightCargo,
                             LayoutMember member) {
        this(modelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, leftCargo, rightCargo, member, RackProfile.STANDARD);
    }

    public FreePlaceCellData(String modelId, float yaw, float pitch, float roll,
                             float offsetX, float offsetY, float offsetZ, String leftCargo, String rightCargo) {
        this(modelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, leftCargo, rightCargo, null);
    }

    public FreePlaceCellData(String modelId, float yaw, float pitch, float roll,
                             float offsetX, float offsetY, float offsetZ) {
        this(modelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, "", "");
    }

    public FreePlaceCellData {
        modelId = (modelId == null || modelId.isBlank()) ? DEFAULT_MODEL_ID : modelId.trim();
        if (modelId.length() > MAX_MODEL_ID_LENGTH) {
            modelId = modelId.substring(0, MAX_MODEL_ID_LENGTH);
        }
        yaw = PayloadUtil.normalizeAngle360(yaw);
        pitch = PayloadUtil.clampFinite(pitch, -180f, 180f, 0f);
        roll = PayloadUtil.clampFinite(roll, -180f, 180f, 0f);
        offsetX = PayloadUtil.clampFinite(offsetX, -MAX_OFFSET, MAX_OFFSET, 0f);
        offsetY = PayloadUtil.clampFinite(offsetY, -MAX_OFFSET, MAX_OFFSET, 0f);
        offsetZ = PayloadUtil.clampFinite(offsetZ, -MAX_OFFSET, MAX_OFFSET, 0f);
        if (rackProfile == null) rackProfile = RackProfile.STANDARD;
        if (leftCargo == null || rightCargo == null || leftCargo.length() > MAX_CARGO_LENGTH
                || rightCargo.length() > MAX_CARGO_LENGTH) {
            throw new IllegalArgumentException("Invalid luggage rack slot length");
        }
    }

    public boolean hasCargo() {
        return !leftCargo.isEmpty() || !rightCargo.isEmpty();
    }

    public FreePlaceCellData withCargo(String left, String right) {
        return new FreePlaceCellData(modelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, left, right, member, rackProfile);
    }

    public FreePlaceCellData withMember(LayoutMember next) {
        if (java.util.Objects.equals(member, next)) return this;
        return new FreePlaceCellData(modelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, leftCargo, rightCargo, next, rackProfile);
    }

    public FreePlaceCellData withRackProfile(RackProfile next) {
        if (rackProfile.equals(next)) return this;
        return new FreePlaceCellData(modelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, leftCargo, rightCargo, member, next);
    }

    public FreePlaceCellData withCargoFrom(FreePlaceCellData source) {
        return withCargo(source.leftCargo, source.rightCargo);
    }

    public FreePlaceCellData withModelId(String nextModelId) {
        return new FreePlaceCellData(nextModelId, yaw, pitch, roll, offsetX, offsetY, offsetZ, leftCargo, rightCargo, member, rackProfile);
    }

    public FreePlaceCellData withRotation(float nextYaw, float nextPitch, float nextRoll) {
        return new FreePlaceCellData(modelId, nextYaw, nextPitch, nextRoll, offsetX, offsetY, offsetZ, leftCargo, rightCargo, member, rackProfile);
    }

    public FreePlaceCellData withOffset(float nextX, float nextY, float nextZ) {
        return new FreePlaceCellData(modelId, yaw, pitch, roll, nextX, nextY, nextZ, leftCargo, rightCargo, member, rackProfile);
    }

    /**
     * Exact mirror + CW 90-degree Y-rotation around block center {@code (0.5, y, 0.5)}
     * matching {@code FreePlaceConfig.transform} verbatim.
     */
    public FreePlaceCellData transform(MirrorMode mirror, int cwSteps) {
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

        int s = CellPayload.normalizeQuarterTurns(cwSteps);
        switch (s) {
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
        // Mirroring reverses the local left/right axis. Rotating the whole rack does not.
        boolean swap = mirror == MirrorMode.LEFT_RIGHT || mirror == MirrorMode.FRONT_BACK;
        return new FreePlaceCellData(modelId, nextYaw, pitch, nextRoll, ox, offsetY, oz,
                swap ? rightCargo : leftCargo, swap ? leftCargo : rightCargo, member, rackProfile);
    }

    @Override
    public FreePlaceCellData rotateCW(int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        return s == 0 ? this : transform(MirrorMode.NONE, s);
    }

    @Override
    public int typeTag() {
        if (!rackProfile.equals(RackProfile.STANDARD)) return TAG_PROFILED_RACK;
        if (member != null) return TAG_LINKED_FREE_PLACE;
        return hasCargo() ? TAG_LOADED_RACK : TAG_FREE_PLACE;
    }
}
