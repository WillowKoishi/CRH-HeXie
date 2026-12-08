package willow.train.hexie.base.space.payload;

import java.util.Objects;

/**
 * Pure-Java SSOT payload for station facility &amp; miscellaneous device block entities:
 * {@code TurnstileBlockEntity}, {@code TurnstileCRBlockEntity}, {@code TicketVendorEntity},
 * {@code MegaphoneBlockEntity}, {@code ElectricFenceDoorEntity}, and {@code OBJRenderableEndFaceEntity}.
 */
public record StationDeviceCellData(
        DeviceKind kind,
        int timer,
        boolean flag,
        boolean secondaryFlag,
        float progress,
        String extraTag
) implements CellPayload {

    public static final int TURNSTILE_OPEN_TICKS = 60;
    public static final int MEGAPHONE_INTERVAL_TICKS = 24;
    public static final float MIN_ELECTRIC_FENCE_OFFSET = 0.0f;
    public static final float MAX_ELECTRIC_FENCE_OFFSET = 0.80f;
    public static final int MAX_EXTRA_TAG_LENGTH = 256;

    public enum DeviceKind {
        TURNSTILE,
        TURNSTILE_CR,
        TICKET_VENDOR,
        MEGAPHONE,
        ELECTRIC_FENCE_DOOR,
        OBJ_RENDERABLE_END_FACE
    }

    public StationDeviceCellData {
        Objects.requireNonNull(kind, "kind");
        timer = Math.max(0, timer);
        progress = switch (kind) {
            case ELECTRIC_FENCE_DOOR -> PayloadUtil.clampFinite(
                    progress, MIN_ELECTRIC_FENCE_OFFSET, MAX_ELECTRIC_FENCE_OFFSET, 0f);
            case OBJ_RENDERABLE_END_FACE -> PayloadUtil.clampFinite(progress, 0f, 1f, 0f);
            default -> PayloadUtil.clampFinite(progress, 0f, 1f, 0f);
        };
        extraTag = extraTag == null ? "" : extraTag;
        if (extraTag.length() > MAX_EXTRA_TAG_LENGTH) {
            extraTag = extraTag.substring(0, MAX_EXTRA_TAG_LENGTH);
        }
    }

    public static StationDeviceCellData turnstile(int timer, boolean exit) {
        return new StationDeviceCellData(DeviceKind.TURNSTILE, timer, exit, false, 0f, "");
    }

    public static StationDeviceCellData turnstileCr(int timer, boolean exit) {
        return new StationDeviceCellData(DeviceKind.TURNSTILE_CR, timer, exit, false, 0f, "");
    }

    public static StationDeviceCellData ticketVendor() {
        return new StationDeviceCellData(DeviceKind.TICKET_VENDOR, 0, false, false, 0f, "");
    }

    public static StationDeviceCellData megaphone(int timer) {
        return new StationDeviceCellData(DeviceKind.MEGAPHONE, timer, false, false, 0f, "");
    }

    public static StationDeviceCellData electricFenceDoor(float xOffset) {
        return new StationDeviceCellData(DeviceKind.ELECTRIC_FENCE_DOOR, 0, false, false, xOffset, "");
    }

    public static StationDeviceCellData objEndFace(boolean doorOpen, boolean rotateDoor, float progress) {
        return new StationDeviceCellData(DeviceKind.OBJ_RENDERABLE_END_FACE, 0, doorOpen, rotateDoor, progress, "");
    }

    /** For {@link DeviceKind#TURNSTILE} / {@link DeviceKind#TURNSTILE_CR}: whether the turnstile is exit-mode. */
    public boolean isExit() {
        return flag;
    }

    /** For {@link DeviceKind#ELECTRIC_FENCE_DOOR}: slide offset in {@code [0.0f, 0.80f]}. */
    public float xOffset() {
        return progress;
    }

    /** For {@link DeviceKind#OBJ_RENDERABLE_END_FACE}: whether the end-face door is open. */
    public boolean isDoorOpen() {
        return flag;
    }

    /** For {@link DeviceKind#OBJ_RENDERABLE_END_FACE}: whether the end-face uses rotating door mode. */
    public boolean isRotateDoor() {
        return secondaryFlag;
    }

    @Override
    public int typeTag() {
        return TAG_STATION_DEVICE;
    }
}
