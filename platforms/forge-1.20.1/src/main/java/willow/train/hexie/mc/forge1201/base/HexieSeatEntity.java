package willow.train.hexie.mc.forge1201.base;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import willow.train.hexie.base.collision.SeatLayout;

/**
 * Thin MC 1.20.1 seat entity driven by Z0 {@link SeatLayout}. Invisible, zero gravity, no physics.
 */
public final class HexieSeatEntity extends Entity {
    public static final double DEFAULT_SEAT_EYE_HEIGHT = 1.45;
    private static final String TAG_ANCHOR_X = "SeatAnchorX";
    private static final String TAG_ANCHOR_Y = "SeatAnchorY";
    private static final String TAG_ANCHOR_Z = "SeatAnchorZ";
    private static final String TAG_EYE_OFFSET = "SeatEyeOffset";

    private BlockPos anchorPos;
    private double eyeHeightOffset = DEFAULT_SEAT_EYE_HEIGHT;

    public HexieSeatEntity(EntityType<? extends HexieSeatEntity> type, Level level) {
        super(type, level);
        this.noPhysics = true;
        setNoGravity(true);
        setInvisible(true);
    }

    public void setSeatAnchor(BlockPos anchorPos, double eyeHeightOffset) {
        this.anchorPos = anchorPos;
        this.eyeHeightOffset = eyeHeightOffset;
    }

    public BlockPos seatAnchor() {
        return anchorPos != null ? anchorPos : blockPosition();
    }

    @Override
    protected void positionRider(Entity passenger, MoveFunction move) {
        if (!hasPassenger(passenger)) return;
        move.accept(passenger, getX(), getY() + eyeHeightOffset - passenger.getEyeHeight(), getZ());
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) return;
        BlockPos anchor = seatAnchor();
        if (!isVehicle() || level().isEmptyBlock(anchor)) {
            discard();
        }
    }

    @Override
    protected void defineSynchedData() {}

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        if (tag.contains(TAG_ANCHOR_X) && tag.contains(TAG_ANCHOR_Y) && tag.contains(TAG_ANCHOR_Z)) {
            this.anchorPos = new BlockPos(tag.getInt(TAG_ANCHOR_X), tag.getInt(TAG_ANCHOR_Y), tag.getInt(TAG_ANCHOR_Z));
        }
        if (tag.contains(TAG_EYE_OFFSET)) {
            this.eyeHeightOffset = tag.getDouble(TAG_EYE_OFFSET);
        }
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        if (anchorPos != null) {
            tag.putInt(TAG_ANCHOR_X, anchorPos.getX());
            tag.putInt(TAG_ANCHOR_Y, anchorPos.getY());
            tag.putInt(TAG_ANCHOR_Z, anchorPos.getZ());
        }
        tag.putDouble(TAG_EYE_OFFSET, eyeHeightOffset);
    }
}
