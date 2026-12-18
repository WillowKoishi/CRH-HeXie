package willow.train.hexie.mc.neoforge1211.carbody;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import willow.train.hexie.animation.part.LinearChaser;
import willow.train.hexie.base.space.payload.DoorCellData;
import willow.train.hexie.mc.neoforge1211.base.AnimatedDoorBlockEntity;

/**
 * Z7 custom-rendered carriage door BlockEntity backed by `:core` Z4 {@link LinearChaser}.
 * Preserves exact lazy game-time advancement, discrete tick-grid progress, passengerFrame,
 * and reverseSlide persistence.
 */
public class CustomRenderedDoorEntity extends AnimatedDoorBlockEntity {
    public static final String REVERSE_SLIDE_TAG = "ReverseSlide";

    private boolean isSlideDoor;
    public float animationController;
    private boolean passengerFrame;
    private boolean reverseSlide;

    public CustomRenderedDoorEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCarbodyRegistries.CUSTOM_RENDERED_DOOR_BE.get(), pos, state);
        this.passengerFrame = supportsPassengerFrame();
        if (state.getBlock() instanceof CustomRenderedDoorBlock block) {
            this.isSlideDoor = block.isSlideDoor();
        }
        animationController = chaser.current();
    }

    public boolean hasReverseSlide() { return reverseSlide; }

    public void setReverseSlide(boolean reverse) {
        if (!supportsPassengerFrame() || !isLowerSide(getBlockState()) || reverseSlide == reverse) return;
        reverseSlide = reverse;
        notifyUpdate();
    }

    public boolean hasPassengerFrame() { return passengerFrame; }

    public void togglePassengerFrame() {
        passengerFrame = !passengerFrame;
        notifyUpdate();
    }

    private boolean supportsPassengerFrame() {
        return getBlockState().getBlock() instanceof CustomRenderedDoorBlock door && door.supportsPassengerFrame();
    }

    @Override
    protected void resetWorldProgress() {
        super.resetWorldProgress();
        animationController = chaser.current();
    }

    @Override
    protected void advanceTicks(long elapsed) {
        CustomRenderedDoorBlock door = (CustomRenderedDoorBlock) getBlockState().getBlock();
        int duration = door.animationDurationTicks();
        if (duration > 0) {
            for (long i = 0; i < elapsed && !atTarget(); i++) {
                float current = chaser.current();
                chaser.set(current, tickProgress(current, open, duration));
            }
        } else {
            float speed = door.chaserSpeed();
            for (long i = 0; i < Math.min(elapsed, 64L) && !atTarget(); i++) chaser.advance(target(), speed);
        }
        animationController = chaser.current();
    }

    public float progress() { syncWorldAnimation(); return chaser.value(1.0f); }
    public float progress(float partial) { syncWorldAnimation(); return chaser.value(partial); }

    public float interactionProgress() {
        syncWorldAnimation();
        return open && getBlockState().getValue(DoorBlock.OPEN) && chaser.value(1.0f) >= 1.0f ? 1.0f : 0.0f;
    }

    public void copyAnimationFrom(CustomRenderedDoorEntity source) {
        source.syncWorldAnimation();
        copyWorldProgress(source.chaser.current());
        animationController = source.animationController;
    }

    public void setCarriageAnimation(boolean open, float previous, float current) {
        setCarriageMotion(open, previous, current);
        animationController = current;
    }

    public static float tickProgress(float previous, boolean open, int durationTicks) {
        return DoorCellData.tickProgress(previous, open, durationTicks);
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        writeAppearance(tag);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        writeAppearance(tag);
    }

    private void writeAppearance(CompoundTag tag) {
        if (supportsPassengerFrame()) {
            tag.putBoolean("PassengerFrame", passengerFrame);
            if (isLowerSide(getBlockState())) tag.putBoolean(REVERSE_SLIDE_TAG, reverseSlide);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        passengerFrame = supportsPassengerFrame() && (!tag.contains("PassengerFrame") || tag.getBoolean("PassengerFrame"));
        reverseSlide = supportsPassengerFrame() && isLowerSide(getBlockState()) && tag.getBoolean(REVERSE_SLIDE_TAG);
    }

    public boolean isLeftSide(BlockState state) { return state.getValue(DoorBlock.HINGE) == DoorHingeSide.LEFT; }
    public boolean isLowerSide(BlockState state) { return state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER; }
    public boolean isSlideDoor() { return isSlideDoor; }
    public boolean isOpen() { return open; }
    public void setOpen(boolean open) { this.open = open; }

    public DoorModelLocations getDoorModelLocations(BlockState state) {
        var block = (CustomRenderedDoorBlock) state.getBlock();
        return isLeftSide(state) ? block.getLeftDoorModelLocations() : block.getRightDoorModelLocations();
    }

    @Override
    public void tick() {
        syncWorldAnimation();
    }
}
