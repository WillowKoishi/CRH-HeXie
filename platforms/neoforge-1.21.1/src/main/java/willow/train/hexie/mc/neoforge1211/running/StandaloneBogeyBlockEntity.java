package willow.train.hexie.mc.neoforge1211.running;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * MC 1.21.1 BlockEntity persisting standalone bogey state strictly via Z0 {@link BogeyCellData}
 * and {@link BlockEntityPayloadCodec} (nested {@code "BogeyData"} schema with backward-compatible
 * legacy migration).
 */
public final class StandaloneBogeyBlockEntity extends HexieBlockEntity {
    private BogeyCellData data;

    public StandaloneBogeyBlockEntity(BlockPos pos, BlockState state) {
        this(typeForState(state), pos, state);
    }

    public StandaloneBogeyBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
        this.data = defaultDataForState(state);
    }

    private static BlockEntityType<StandaloneBogeyBlockEntity> typeForState(BlockState state) {
        if (state != null && state.getBlock() instanceof StandaloneBogeyBlock sb) {
            return NeoForgeRunningRegistries.bogeyBeType(sb.bogeyFamily());
        }
        return NeoForgeRunningRegistries.STANDALONE_BOGEY_BE.get();
    }

    private static BogeyCellData defaultDataForState(BlockState state) {
        String defaultId = (state != null && state.getBlock() instanceof StandaloneBogeyBlock sb)
                ? sb.defaultBogeyTypeId()
                : "hexie:cw2";
        boolean headMounted = state != null
                && state.hasProperty(StandaloneBogeyBlock.HEAD_MOUNTED)
                && state.getValue(StandaloneBogeyBlock.HEAD_MOUNTED);
        return new BogeyCellData(defaultId, BogeyTuning.defaultFloorHeightFor(defaultId), 0, false, headMounted, false);
    }

    public BogeyCellData bogeyData() {
        return data;
    }

    public void setBogeyData(BogeyCellData data) {
        this.data = Objects.requireNonNull(data, "data");
        notifyUpdate();
    }

    public String bogeyTypeId() { return data.bogeyTypeId(); }
    public int floorHeight() { return data.floorHeight(); }
    public int longitudinal() { return data.longitudinal(); }
    public boolean reversed() { return data.reversed(); }
    public boolean headMounted() { return data.headMounted(); }
    public boolean upsideDown() { return data.upsideDown(); }

    public void setBogeyTypeId(String id) {
        if (id != null && !id.isBlank()) {
            this.data = this.data.withBogeyTypeId(id);
            notifyUpdate();
        }
    }

    public void setFloorHeight(int height) {
        this.data = this.data.withFloorHeight(height);
        notifyUpdate();
    }

    public void setLongitudinal(int offset) {
        this.data = this.data.withLongitudinal(offset);
        notifyUpdate();
    }

    public void setReversed(boolean reversed) {
        this.data = this.data.withReversed(reversed);
        notifyUpdate();
    }

    public void cycleFloorHeight(int delta) {
        int next = data.floorHeight() + delta;
        if (next > BogeyTuning.MAX_HEIGHT) next = BogeyTuning.MIN_HEIGHT;
        if (next < BogeyTuning.MIN_HEIGHT) next = BogeyTuning.MAX_HEIGHT;
        setFloorHeight(next);
    }

    public void cycleLongitudinal(int delta) {
        int next = data.longitudinal() + delta;
        if (next > BogeyTuning.MAX_LONGITUDINAL) next = BogeyTuning.MIN_LONGITUDINAL;
        if (next < BogeyTuning.MIN_LONGITUDINAL) next = BogeyTuning.MAX_LONGITUDINAL;
        setLongitudinal(next);
    }

    public void toggleReversed() {
        setReversed(!data.reversed());
    }

    public CompoundTag exportBogeyData() {
        CompoundTag out = new CompoundTag();
        out.putInt(BogeyTuning.KEY_FLOOR_HEIGHT, data.floorHeight());
        out.putInt(BogeyTuning.KEY_LONGITUDINAL, data.longitudinal());
        out.putBoolean(BogeyTuning.KEY_REVERSED, data.reversed());
        if (data.upsideDown()) {
            out.putBoolean(BlockEntityPayloadCodec.KEY_UPSIDE_DOWN, true);
        }
        return out;
    }

    public void importBogeyData(CompoundTag incoming) {
        if (incoming == null) return;
        CompoundTag bogeyTag = incoming.contains(BlockEntityPayloadCodec.KEY_BOGEY_DATA, Tag.TAG_COMPOUND)
                ? incoming.getCompound(BlockEntityPayloadCodec.KEY_BOGEY_DATA).copy()
                : incoming.copy();
        if (!bogeyTag.contains(BogeyTuning.KEY_FLOOR_HEIGHT, Tag.TAG_ANY_NUMERIC)
                && !bogeyTag.contains(BogeyTuning.KEY_LEGACY_FLOOR_MODE, Tag.TAG_ANY_NUMERIC)) {
            bogeyTag.putInt(BogeyTuning.KEY_FLOOR_HEIGHT, data.floorHeight());
        }
        if (!bogeyTag.contains(BogeyTuning.KEY_LONGITUDINAL, Tag.TAG_ANY_NUMERIC)) {
            bogeyTag.putInt(BogeyTuning.KEY_LONGITUDINAL, data.longitudinal());
        }
        if (!bogeyTag.contains(BogeyTuning.KEY_REVERSED)) {
            bogeyTag.putBoolean(BogeyTuning.KEY_REVERSED, data.reversed());
        }
        if (!bogeyTag.contains(BlockEntityPayloadCodec.KEY_UPSIDE_DOWN)) {
            bogeyTag.putBoolean(BlockEntityPayloadCodec.KEY_UPSIDE_DOWN, data.upsideDown());
        }
        CompoundTag root = new CompoundTag();
        root.put(BlockEntityPayloadCodec.KEY_BOGEY_DATA, bogeyTag);
        if (!data.bogeyTypeId().isEmpty()) {
            root.putString(BlockEntityPayloadCodec.KEY_BOGEY_TYPE_ID, data.bogeyTypeId());
        }
        this.data = BlockEntityPayloadCodec.readBogey(root, getBlockState());
        notifyUpdate();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        BlockEntityPayloadCodec.writeBogey(tag, data);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.data = BlockEntityPayloadCodec.readBogey(tag, getBlockState());
        if (clientPacket && level != null && level.isClientSide) {
            requestModelDataUpdate();
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }
}
