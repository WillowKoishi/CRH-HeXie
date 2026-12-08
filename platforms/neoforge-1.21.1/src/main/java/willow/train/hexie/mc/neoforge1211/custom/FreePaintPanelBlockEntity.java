package willow.train.hexie.mc.neoforge1211.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;

/**
 * BlockEntity storing custom 6-face livery hashes, thickness, and depth offset for {@code free_paint_panel}.
 *
 * <p>Uses idempotent owner-keyed leases ({@link FreePaintServerStore#upsertWorldPanel}); never releases
 * leases on chunk unload ({@code setRemoved()}), only on true block break in {@link FreePaintPanelBlock#onRemove}.
 */
public class FreePaintPanelBlockEntity extends HexieBlockEntity {
    private PanelConfig config = PanelConfig.DEFAULT;

    public FreePaintPanelBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.FREE_PAINT_PANEL_BE.get(), pos, state);
    }

    public PanelConfig config() {
        return config;
    }

    public void setConfig(PanelConfig newConfig) {
        PanelConfig safe = newConfig != null ? newConfig : PanelConfig.DEFAULT;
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
            FreePaintServerStore.upsertWorldPanel(level, worldPosition, config);
        }
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.put(FreePaintNbtCodec.PANEL_NBT_KEY, FreePaintNbtCodec.writePanel(config));
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.config = FreePaintNbtCodec.readPanel(tag);
        if (!clientPacket) {
            syncServerLease();
        }
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        tag.put(FreePaintNbtCodec.PANEL_NBT_KEY, FreePaintNbtCodec.writePanel(config));
    }
}
