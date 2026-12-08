package willow.train.hexie.mc.neoforge1211.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;

/**
 * BlockEntity storing 6-face Free Paint Omni Block hashes, 3-axis size/offset, UV/face modes,
 * and no-collision toggle.
 *
 * <p>Uses idempotent owner-keyed leases ({@link FreePaintServerStore#upsertWorldOmni}); never releases
 * leases on chunk unload ({@code setRemoved()}), only on true block break in {@link FreePaintOmniBlock#onRemove}.</p>
 */
public class FreePaintOmniBlockEntity extends HexieBlockEntity {
    private OmniConfig config = OmniConfig.DEFAULT;

    public FreePaintOmniBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.FREE_PAINT_OMNI_BE.get(), pos, state);
    }

    public OmniConfig config() {
        return config;
    }

    public void setConfig(OmniConfig newConfig) {
        OmniConfig safe = newConfig != null ? newConfig : OmniConfig.DEFAULT;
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
            FreePaintServerStore.upsertWorldOmni(level, worldPosition, config);
        }
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.put(FreePaintNbtCodec.OMNI_NBT_KEY, FreePaintNbtCodec.writeOmni(config));
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.config = FreePaintNbtCodec.readOmni(tag);
        if (!clientPacket) {
            syncServerLease();
        }
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        tag.put(FreePaintNbtCodec.OMNI_NBT_KEY, FreePaintNbtCodec.writeOmni(config));
    }
}
