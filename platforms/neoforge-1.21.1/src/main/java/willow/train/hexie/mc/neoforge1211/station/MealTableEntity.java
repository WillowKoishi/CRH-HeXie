package willow.train.hexie.mc.neoforge1211.station;

import java.io.IOException;
import java.io.UncheckedIOException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.space.payload.CellPayloadBinaryCodec;
import willow.train.hexie.base.space.payload.TableMealData;

public final class MealTableEntity extends BlockEntity {
    private TableMealData meals = TableMealData.EMPTY;

    public MealTableEntity(BlockPos pos, BlockState state) {
        super(NeoForgeStationRegistries.TABLE_BE.get(), pos, state);
    }

    public TableMealData meals() { return meals; }

    void update(TableMealData next) {
        meals = next;
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public static TableMealData read(CompoundTag tag) {
        if (!tag.contains("Meals")) return TableMealData.EMPTY;
        try {
            return (TableMealData) CellPayloadBinaryCodec.decode(tag.getByteArray("Meals"));
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    public static void write(CompoundTag tag, TableMealData data) {
        try {
            tag.putByteArray("Meals", CellPayloadBinaryCodec.encode(data));
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        write(tag, meals);
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        meals = read(tag);
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
