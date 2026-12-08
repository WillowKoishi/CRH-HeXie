package willow.train.hexie.mc.forge1201.running;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * MC 1.20.1 Forge BlockEntity persisting standalone bogey model ID and {@link BogeyTuning} parameters.
 */
public final class StandaloneBogeyBlockEntity extends BlockEntity {
    private static final String KEY_BOGEY_ID = "HexieBogeyTypeId";

    private String bogeyTypeId = "hexie:cw2";
    private int floorHeight = BogeyTuning.ORIGINAL_HEIGHT;
    private int longitudinal = 0;
    private boolean reversed = false;

    public StandaloneBogeyBlockEntity(BlockPos pos, BlockState state) {
        super(ForgeRunningRegistries.STANDALONE_BOGEY_BE.get(), pos, state);
    }

    public String bogeyTypeId() { return bogeyTypeId; }
    public int floorHeight() { return floorHeight; }
    public int longitudinal() { return longitudinal; }
    public boolean reversed() { return reversed; }

    public void setBogeyTypeId(String id) {
        if (id != null && !id.isBlank()) {
            this.bogeyTypeId = id;
            sync();
        }
    }

    public void setFloorHeight(int height) {
        this.floorHeight = BogeyTuning.HEIGHT_SETTING.clamp(height);
        sync();
    }

    public void setLongitudinal(int offset) {
        this.longitudinal = BogeyTuning.LONGITUDINAL_SETTING.clamp(offset);
        sync();
    }

    public void setReversed(boolean reversed) {
        this.reversed = reversed;
        sync();
    }

    public void cycleFloorHeight(int delta) {
        int next = floorHeight + delta;
        if (next > BogeyTuning.MAX_HEIGHT) next = BogeyTuning.MIN_HEIGHT;
        if (next < BogeyTuning.MIN_HEIGHT) next = BogeyTuning.MAX_HEIGHT;
        setFloorHeight(next);
    }

    public void cycleLongitudinal(int delta) {
        int next = longitudinal + delta;
        if (next > BogeyTuning.LONGITUDINAL_SETTING.maximum()) next = BogeyTuning.LONGITUDINAL_SETTING.minimum();
        if (next < BogeyTuning.LONGITUDINAL_SETTING.minimum()) next = BogeyTuning.LONGITUDINAL_SETTING.maximum();
        setLongitudinal(next);
    }

    public void toggleReversed() {
        setReversed(!reversed);
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putString(KEY_BOGEY_ID, bogeyTypeId);
        tag.putInt(BogeyTuning.KEY_FLOOR_HEIGHT, floorHeight);
        tag.putInt(BogeyTuning.KEY_LONGITUDINAL, longitudinal);
        tag.putBoolean(BogeyTuning.KEY_REVERSED, reversed);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains(KEY_BOGEY_ID)) bogeyTypeId = tag.getString(KEY_BOGEY_ID);
        if (tag.contains(BogeyTuning.KEY_FLOOR_HEIGHT)) {
            floorHeight = BogeyTuning.HEIGHT_SETTING.clamp(tag.getInt(BogeyTuning.KEY_FLOOR_HEIGHT));
        }
        if (tag.contains(BogeyTuning.KEY_LONGITUDINAL)) {
            longitudinal = BogeyTuning.LONGITUDINAL_SETTING.clamp(tag.getInt(BogeyTuning.KEY_LONGITUDINAL));
        }
        reversed = tag.getBoolean(BogeyTuning.KEY_REVERSED);
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
