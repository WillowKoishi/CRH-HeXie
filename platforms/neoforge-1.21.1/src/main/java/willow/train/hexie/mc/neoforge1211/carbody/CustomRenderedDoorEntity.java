package willow.train.hexie.mc.neoforge1211.carbody;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import willow.train.hexie.animation.part.LinearChaser;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;

/**
 * Z7 custom-rendered carriage door BlockEntity backed by `:core` Z4 {@link LinearChaser}.
 * Preserves exact lazy game-time advancement, discrete tick-grid progress, passengerFrame,
 * and reverseSlide persistence.
 */
public class CustomRenderedDoorEntity extends HexieBlockEntity {
    public static final String REVERSE_SLIDE_TAG = "ReverseSlide";

    private boolean isSlideDoor;
    private boolean open;
    public float animationController;
    private boolean passengerFrame;
    private boolean reverseSlide;

    private final LinearChaser chaser = new LinearChaser();
    private boolean carriageDriven;
    private long lastAnimTick = Long.MIN_VALUE;
    private BlockState lastSyncedState;
    private boolean settled;

    public CustomRenderedDoorEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCarbodyRegistries.CUSTOM_RENDERED_DOOR_BE.get(), pos, state);
        this.passengerFrame = supportsPassengerFrame();
        this.open = state.hasProperty(DoorBlock.OPEN) && state.getValue(DoorBlock.OPEN);
        if (state.getBlock() instanceof CustomRenderedDoorBlock block) {
            this.isSlideDoor = block.isSlideDoor();
        }
        chaser.reset(open ? 1.0f : 0.0f);
        animationController = open ? 1.0f : 0.0f;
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

    private void syncWorldAnimation() {
        if (carriageDriven || level == null) return;
        BlockState state = getBlockState();
        if (settled && state == lastSyncedState) return;
        if (!state.hasProperty(DoorBlock.OPEN)) {
            lastSyncedState = state;
            settled = true;
            return;
        }
        boolean stateOpen = state.getValue(DoorBlock.OPEN);
        long nowTick = level.getGameTime();
        if (lastAnimTick == Long.MIN_VALUE) {
            this.open = stateOpen;
            float v = stateOpen ? 1.0f : 0.0f;
            chaser.reset(v);
            animationController = v;
            lastAnimTick = nowTick;
            lastSyncedState = state;
            settled = true;
            return;
        }
        if (stateOpen != this.open) {
            advanceElapsedTicks(nowTick - lastAnimTick);
            this.open = stateOpen;
            lastAnimTick = nowTick;
            lastSyncedState = state;
            settled = false;
            return;
        }
        long elapsed = nowTick - lastAnimTick;
        if (elapsed > 0) {
            advanceElapsedTicks(elapsed);
            lastAnimTick = nowTick;
        } else if (elapsed < 0) {
            lastAnimTick = nowTick;
        }
        float target = open ? 1.0f : 0.0f;
        lastSyncedState = state;
        settled = (chaser.value(0.0f) == target && chaser.value(1.0f) == target);
    }

    private void advanceElapsedTicks(long elapsed) {
        if (elapsed <= 0) return;
        float target = open ? 1.0f : 0.0f;
        if (chaser.value(0.0f) == target && chaser.value(1.0f) == target) return;
        int steps = (int) Math.min(elapsed, 64L);
        for (int i = 0; i < steps; i++) {
            advanceAnimation();
            if (chaser.value(0.0f) == target && chaser.value(1.0f) == target) break;
        }
    }

    @Override
    public void setBlockState(BlockState newState) {
        if (!carriageDriven && level != null && newState != null && newState.hasProperty(DoorBlock.OPEN)) {
            syncWorldAnimation();
            boolean nextOpen = newState.getValue(DoorBlock.OPEN);
            if (nextOpen != this.open) {
                this.open = nextOpen;
                this.lastAnimTick = level.getGameTime();
                this.settled = false;
                this.lastSyncedState = newState;
            }
        }
        super.setBlockState(newState);
    }

    public float progress() { syncWorldAnimation(); return chaser.value(1.0f); }
    public float progress(float partial) { syncWorldAnimation(); return chaser.value(partial); }

    public float interactionProgress() {
        syncWorldAnimation();
        return open && getBlockState().getValue(DoorBlock.OPEN) && chaser.value(1.0f) >= 1.0f ? 1.0f : 0.0f;
    }

    public void copyAnimationFrom(CustomRenderedDoorEntity source) {
        source.syncWorldAnimation();
        animationController = source.animationController;
        chaser.reset(source.chaser.value(1.0f));
        lastAnimTick = level != null ? level.getGameTime() : Long.MIN_VALUE;
    }

    public void setCarriageAnimation(boolean open, float previous, float current) {
        this.carriageDriven = true;
        this.open = open;
        chaser.set(previous, current);
        animationController = current;
    }

    public static float tickProgress(float previous, boolean open, int durationTicks) {
        if (durationTicks <= 0) throw new IllegalArgumentException("Animation duration must be positive");
        int tick = Math.clamp(Math.round(previous * durationTicks) + (open ? 1 : -1), 0, durationTicks);
        return tick / (float) durationTicks;
    }

    private void advanceAnimation() {
        if (getBlockState().getBlock() instanceof CustomRenderedDoorBlock door && door.animationDurationTicks() > 0) {
            float prev = chaser.value(1.0f);
            float next = tickProgress(prev, open, door.animationDurationTicks());
            chaser.set(prev, next);
            animationController = next;
            return;
        }
        float speed = (getBlockState().getBlock() instanceof CustomRenderedDoorBlock door)
                ? door.chaserSpeed() : (isSlideDoor ? 0.075f : 0.15f);
        chaser.advance(open ? 1.0f : 0.0f, speed);
        animationController = chaser.value(1.0f);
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
