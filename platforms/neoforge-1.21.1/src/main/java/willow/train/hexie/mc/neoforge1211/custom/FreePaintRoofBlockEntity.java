package willow.train.hexie.mc.neoforge1211.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;

/**
 * BlockEntity storing 9-slot 3-zone roof livery hashes, wall height, vertical offset, and gutter config.
 *
 * <p>Uses idempotent owner-keyed leases ({@link FreePaintServerStore#upsertWorldRoof}); never releases
 * leases on chunk unload ({@code setRemoved()}), only on true block break in {@link FreePaintRoofBlock#onRemove}.
 */
public class FreePaintRoofBlockEntity extends HexieBlockEntity {
    private RoofConfig config = RoofConfig.DEFAULT;

    public FreePaintRoofBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.FREE_PAINT_ROOF_BE.get(), pos, state);
    }

    public RoofConfig config() {
        return config;
    }

    public void setConfig(RoofConfig newConfig) {
        RoofConfig safe = newConfig != null ? newConfig : RoofConfig.DEFAULT;
        if (safe.equals(this.config)) return;
        this.config = safe;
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
            FreePaintServerStore.upsertWorldRoof(level, worldPosition, config);
        }
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.put(FreePaintNbtCodec.ROOF_NBT_KEY, FreePaintNbtCodec.writeRoof(config));
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.config = FreePaintNbtCodec.readRoof(tag);
        if (!clientPacket) {
            syncServerLease();
        }
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        tag.put(FreePaintNbtCodec.ROOF_NBT_KEY, FreePaintNbtCodec.writeRoof(config));
    }
}
