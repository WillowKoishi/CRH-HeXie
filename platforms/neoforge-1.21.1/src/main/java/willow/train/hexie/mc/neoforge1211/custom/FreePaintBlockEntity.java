package willow.train.hexie.mc.neoforge1211.custom;

import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;

/** Paint leases belong to the world position. Only the block's removal hook releases them. */
public abstract class FreePaintBlockEntity<C extends PaintConfig> extends HexieBlockEntity {
    protected record Format<C>(String key, C defaults, Function<CompoundTag, C> reader,
                               Function<C, CompoundTag> writer) {}

    private final Format<C> format;
    private C config;

    protected FreePaintBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, Format<C> format) {
        super(type, pos, state);
        this.format = format;
        this.config = format.defaults();
    }

    public C config() {
        return config;
    }

    public void setConfig(C next) {
        C safe = next != null ? next : format.defaults();
        if (safe.equals(config)) return;
        config = safe;
        syncServerLease();
        notifyUpdate();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        syncServerLease();
    }

    private void syncServerLease() {
        if (level != null && !level.isClientSide() && level.getServer() != null) {
            FreePaintServerStore.upsertWorldPaint(level, worldPosition, config);
        }
    }

    private void writeConfig(CompoundTag tag) {
        tag.put(format.key(), format.writer().apply(config));
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        writeConfig(tag);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        config = format.reader().apply(tag);
        if (!clientPacket) syncServerLease();
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        writeConfig(tag);
    }
}
