package willow.train.hexie.mc.neoforge1211.base;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import willow.train.hexie.animation.part.LinearChaser;

/** Samples world doors lazily. A carriage supplies its own tick samples and never uses the world clock. */
public abstract class AnimatedDoorBlockEntity extends HexieBlockEntity {
    protected final LinearChaser chaser;
    protected boolean open;
    private boolean carriageDriven;
    private boolean settled;
    private long lastAnimTick = Long.MIN_VALUE;
    private BlockState lastSyncedState;

    protected AnimatedDoorBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
        open = state.getOptionalValue(BlockStateProperties.OPEN).orElse(false);
        chaser = new LinearChaser(target());
    }

    protected final float target() {
        return open ? 1.0f : 0.0f;
    }

    protected final boolean atTarget() {
        return chaser.previous() == target() && chaser.current() == target();
    }

    protected final boolean carriageDriven() {
        return carriageDriven;
    }

    protected final void setCarriageMotion(boolean open, float previous, float current) {
        carriageDriven = true;
        this.open = open;
        chaser.set(previous, current);
    }

    protected final void copyWorldProgress(float progress) {
        chaser.reset(progress);
        lastAnimTick = level != null ? level.getGameTime() : Long.MIN_VALUE;
        settled = false;
    }

    /** Advance both samples using the old target before switching to the new one. */
    protected abstract void advanceTicks(long elapsed);

    protected void resetWorldProgress() {
        chaser.reset(target());
    }

    protected final void syncWorldAnimation() {
        if (carriageDriven || level == null) return;
        BlockState state = getBlockState();
        if (settled && state == lastSyncedState) return;
        boolean nextOpen = state.getOptionalValue(BlockStateProperties.OPEN).orElse(false);
        long now = level.getGameTime();
        if (lastAnimTick == Long.MIN_VALUE) {
            open = nextOpen;
            resetWorldProgress();
        } else if (now > lastAnimTick && !atTarget()) {
            advanceTicks(now - lastAnimTick);
        }
        open = nextOpen;
        settled = atTarget();
        lastAnimTick = now;
        lastSyncedState = state;
    }

    // Vanilla updates the entity here even when the door has no world ticker.
    @Override
    public void setBlockState(BlockState newState) {
        if (!carriageDriven && level != null && newState != null && newState.hasProperty(BlockStateProperties.OPEN)) {
            syncWorldAnimation();
            boolean nextOpen = newState.getValue(BlockStateProperties.OPEN);
            if (nextOpen != open) {
                open = nextOpen;
                lastAnimTick = level.getGameTime();
                settled = false;
                lastSyncedState = newState;
            }
        }
        super.setBlockState(newState);
    }
}
