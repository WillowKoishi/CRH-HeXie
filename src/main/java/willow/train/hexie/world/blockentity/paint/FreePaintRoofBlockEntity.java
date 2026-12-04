package willow.train.hexie.world.blockentity.paint;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.world.blockentity.base.HexieBlockEntity;
import willow.train.hexie.world.registry.core.BlockEntitiesInit;

/**
 * Block entity storing the custom 3-zone livery hashes, wall height, vertical offset, gutter settings,
 * and edge trim color for a placed Free Paint Roof ({@code free_paint_roof}).
 */
public class FreePaintRoofBlockEntity extends HexieBlockEntity implements FreePaintRoofBlockEntityView {
    private FreePaintRoofConfig config = FreePaintRoofConfig.DEFAULT;
    private boolean retainedOnServer = false;

    public FreePaintRoofBlockEntity(BlockPos pos, BlockState state) {
        super(BlockEntitiesInit.FREE_PAINT_ROOF.get(), pos, state);
    }

    @Override
    public FreePaintRoofConfig config() {
        return config;
    }

    @Override
    public void setConfig(FreePaintRoofConfig newConfig) {
        FreePaintRoofConfig safe = newConfig != null ? newConfig : FreePaintRoofConfig.DEFAULT;
        if (safe.equals(this.config)) return;
        FreePaintRoofConfig prev = this.config;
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
        tag.put(FreePaintRoofConfig.NBT_KEY, config.writeNbt());
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.config = FreePaintRoofConfig.readNbt(tag);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        tag.put(FreePaintRoofConfig.NBT_KEY, config.writeNbt());
    }
}
