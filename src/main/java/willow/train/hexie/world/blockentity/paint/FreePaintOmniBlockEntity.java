package willow.train.hexie.world.blockentity.paint;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintOmniBlockEntityView;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.world.blockentity.base.HexieBlockEntity;
import willow.train.hexie.world.registry.core.BlockEntitiesInit;

/**
 * Block entity storing the custom 6-face hashes, 3-axis size/offset, UV/link modes, and collision flag
 * for a placed Free Paint Omni Block ({@code free_paint_omni}).
 */
public class FreePaintOmniBlockEntity extends HexieBlockEntity implements FreePaintOmniBlockEntityView {
    private FreePaintOmniConfig config = FreePaintOmniConfig.DEFAULT;
    private boolean retainedOnServer = false;

    public FreePaintOmniBlockEntity(BlockPos pos, BlockState state) {
        super(BlockEntitiesInit.FREE_PAINT_OMNI.get(), pos, state);
    }

    @Override
    public FreePaintOmniConfig config() {
        return config;
    }

    @Override
    public void setConfig(FreePaintOmniConfig newConfig) {
        FreePaintOmniConfig safe = newConfig != null ? newConfig : FreePaintOmniConfig.DEFAULT;
        if (safe.equals(this.config)) return;
        FreePaintOmniConfig prev = this.config;
        this.config = safe;
        if (level != null && !level.isClientSide() && level.getServer() != null) {
            if (retainedOnServer) {
                HexieBridges.freePaint().onHashesApplied(level, prev.allReferencedHashes(), safe.allReferencedHashes());
            } else {
                HexieBridges.freePaint().retainHashes(level.getServer(), safe.allReferencedHashes());
                retainedOnServer = true;
            }
        }
        notifyUpdate();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level != null && !level.isClientSide() && level.getServer() != null && !retainedOnServer) {
            HexieBridges.freePaint().retainHashes(level.getServer(), config.allReferencedHashes());
            retainedOnServer = true;
        }
    }

    @Override
    public void setRemoved() {
        if (level != null && !level.isClientSide() && level.getServer() != null && retainedOnServer) {
            HexieBridges.freePaint().releaseHashes(level.getServer(), config.allReferencedHashes());
            retainedOnServer = false;
        }
        super.setRemoved();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.put(FreePaintOmniConfig.NBT_KEY, config.writeNbt());
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.config = FreePaintOmniConfig.readNbt(tag);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        tag.put(FreePaintOmniConfig.NBT_KEY, config.writeNbt());
    }
}
