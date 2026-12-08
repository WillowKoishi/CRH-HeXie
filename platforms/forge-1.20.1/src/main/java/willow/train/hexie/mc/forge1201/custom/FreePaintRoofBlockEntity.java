package willow.train.hexie.mc.forge1201.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.mc.forge1201.base.HexieBlockEntity;

/** BlockEntity storing 9-slot 3-zone roof livery hashes, wall height, vertical offset, and gutter config. */
public class FreePaintRoofBlockEntity extends HexieBlockEntity {
    private RoofConfig config = RoofConfig.DEFAULT;
    private boolean retainedOnServer = false;

    public FreePaintRoofBlockEntity(BlockPos pos, BlockState state) {
        super(ForgeCustomRegistries.FREE_PAINT_ROOF_BE.get(), pos, state);
    }

    public RoofConfig config() {
        return config;
    }

    public void setConfig(RoofConfig newConfig) {
        RoofConfig safe = newConfig != null ? newConfig : RoofConfig.DEFAULT;
        if (safe.equals(this.config)) return;
        RoofConfig prev = this.config;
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
        tag.put(FreePaintNbtCodec.ROOF_NBT_KEY, FreePaintNbtCodec.writeRoof(config));
    }

    @Override
    protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        this.config = FreePaintNbtCodec.readRoof(tag);
    }

    @Override
    public void writeSafe(CompoundTag tag) {
        super.writeSafe(tag);
        tag.put(FreePaintNbtCodec.ROOF_NBT_KEY, FreePaintNbtCodec.writeRoof(config));
    }
}
