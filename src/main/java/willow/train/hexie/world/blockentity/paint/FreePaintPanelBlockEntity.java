package willow.train.hexie.world.blockentity.paint;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.world.blockentity.base.HexieBlockEntity;
import willow.train.hexie.world.registry.core.BlockEntitiesInit;

/**
 * Block entity storing the custom livery hashes, back-face mode, thickness, and depth offset
 * for a placed Free Paint panel ({@code free_paint_panel}).
 */
public class FreePaintPanelBlockEntity extends HexieBlockEntity implements FreePaintPanelBlockEntityView {
    private FreePaintConfig config = FreePaintConfig.DEFAULT;
    private boolean retainedOnServer = false;

    public FreePaintPanelBlockEntity(BlockPos pos, BlockState state) {
        super(BlockEntitiesInit.FREE_PAINT_PANEL.get(), pos, state);
    }

    @Override
    public FreePaintConfig config() {
        return config;
    }

    @Override
    public void setConfig(FreePaintConfig newConfig) {
        FreePaintConfig safe = newConfig != null ? newConfig : FreePaintConfig.DEFAULT;
        if (safe.equals(this.config)) return;
        FreePaintConfig prev = this.config;
        this.config = safe;
        if (level != null && !level.isClientSide() && level.getServer() != null) {
            if (retainedOnServer) {
                HexieBridges.freePaint().onConfigApplied(level, prev, safe);
            } else {
                HexieBridges.freePaint().retainConfig(level.getServer(), safe);
                retainedOnServer = true;
            }
        }
        notifyUpdate();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide() && level.getServer() != null && !retainedOnServer) {
            HexieBridges.freePaint().retainConfig(level.getServer(), config);
            retainedOnServer = true;
        }
    }

    @Override
    public void setRemoved() {
        if (level != null && !level.isClientSide() && level.getServer() != null && retainedOnServer) {
            HexieBridges.freePaint().releaseConfig(level.getServer(), config);
            retainedOnServer = false;
        }
        super.setRemoved();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.put(FreePaintConfig.NBT_KEY, config.writeNbt());
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.config = FreePaintConfig.readNbt(tag);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        tag.put(FreePaintConfig.NBT_KEY, config.writeNbt());
    }
}
