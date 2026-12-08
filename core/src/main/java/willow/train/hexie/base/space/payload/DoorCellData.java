package willow.train.hexie.base.space.payload;

import willow.train.hexie.base.math.MathClamp;

/**
 * Pure-Java SSOT payload for custom rendered doors ({@code CustomRenderedDoorEntity}):
 * CRH2A passenger frame toggle (default {@code true}), lower-half reverse slide flag,
 * open flag, and normalized animation progress/target.
 */
public record DoorCellData(
        boolean passengerFrame,
        boolean reverseSlide,
        boolean open,
        float progress,
        float target
) implements CellPayload {

    public static final DoorCellData DEFAULT = new DoorCellData(true, false, false, 0f, 0f);

    public DoorCellData {
        float fallback = open ? 1f : 0f;
        progress = PayloadUtil.clampFinite(progress, 0f, 1f, fallback);
        target = PayloadUtil.clampFinite(target, 0f, 1f, fallback);
    }

    public DoorCellData(boolean passengerFrame, boolean reverseSlide, boolean open) {
        this(passengerFrame, reverseSlide, open, open ? 1f : 0f, open ? 1f : 0f);
    }

    public DoorCellData(boolean passengerFrame, boolean reverseSlide) {
        this(passengerFrame, reverseSlide, false, 0f, 0f);
    }

    /**
     * Exact discrete tick-grid advancement verbatim from {@code CustomRenderedDoorEntity.tickProgress}:
     * advances by one discrete tick so fractional accumulation cannot add an extra endpoint tick.
     */
    public static float tickProgress(float previous, boolean open, int durationTicks) {
        if (durationTicks <= 0) {
            throw new IllegalArgumentException("Animation duration must be positive");
        }
        int tick = MathClamp.clamp(Math.round(previous * durationTicks) + (open ? 1 : -1), 0, durationTicks);
        return tick / (float) durationTicks;
    }

    public DoorCellData withPassengerFrame(boolean nextPassengerFrame) {
        return new DoorCellData(nextPassengerFrame, reverseSlide, open, progress, target);
    }

    public DoorCellData withReverseSlide(boolean nextReverseSlide) {
        return new DoorCellData(passengerFrame, nextReverseSlide, open, progress, target);
    }

    public DoorCellData withOpen(boolean nextOpen) {
        return new DoorCellData(passengerFrame, reverseSlide, nextOpen, progress, nextOpen ? 1f : 0f);
    }

    public DoorCellData withAnimation(float nextProgress, float nextTarget) {
        return new DoorCellData(passengerFrame, reverseSlide, open, nextProgress, nextTarget);
    }

    @Override
    public int typeTag() {
        return TAG_DOOR;
    }
}
