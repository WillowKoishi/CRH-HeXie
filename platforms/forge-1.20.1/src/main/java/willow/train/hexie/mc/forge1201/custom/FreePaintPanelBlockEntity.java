package willow.train.hexie.mc.forge1201.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.mc.forge1201.base.HexieBlockEntity;

/** BlockEntity storing custom 6-face livery hashes, thickness, and depth offset for {@code free_paint_panel}. */
public class FreePaintPanelBlockEntity extends HexieBlockEntity {
    private PanelConfig config = PanelConfig.DEFAULT;
    private boolean retainedOnServer = false;

    public FreePaintPanelBlockEntity(BlockPos pos, BlockState state) {
        super(ForgeCustomRegistries.FREE_PAINT_PANEL_BE.get(), pos, state);
    }

    public PanelConfig config() {
        return config;
    }

    public void setConfig(PanelConfig newConfig) {
        PanelConfig safe = newConfig != null ? newConfig : PanelConfig.DEFAULT;
        if (safe.equals(this.config)) return;
        PanelConfig prev = this.config;
        this.config = safe;
        if (level != null && !level.isClientSide() && level.getServer() != null) {
            if (retainedOnServer) {
                FreePaintServerStore.onHashesApplied(prev.allReferencedHashes(), safe.allReferencedHashes());
            } else {
                FreePaintServerStore.retainHashes(safe.allReferencedHashes());
                retainedOnServer = true;
            }
        }
        notifyUpdate();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide() && level.getServer() != null && !retainedOnServer) {
            FreePaintServerStore.retainHashes(config.allReferencedHashes());
            retainedOnServer = true;
        }
    }

    @Override
    public void setRemoved() {
        if (level != null && !level.isClientSide() && level.getServer() != null && retainedOnServer) {
            FreePaintServerStore.releaseHashes(config.allReferencedHashes());
            retainedOnServer = false;
        }
        super.setRemoved();
    }

    @Override
    protected void write(CompoundTag tag, boolean clientPacket) {
        super.write(tag, clientPacket);
        tag.put(FreePaintNbtCodec.PANEL_NBT_KEY, FreePaintNbtCodec.writePanel(config));
    }

    @Override
    protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        this.config = FreePaintNbtCodec.readPanel(tag);
    }

    @Override
    public void writeSafe(CompoundTag tag) {
        super.writeSafe(tag);
        tag.put(FreePaintNbtCodec.PANEL_NBT_KEY, FreePaintNbtCodec.writePanel(config));
    }
}
