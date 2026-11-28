package willow.train.hexie.world.blockentity.freeplace;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;
import willow.train.hexie.world.blockentity.base.HexieBlockEntity;
import willow.train.hexie.world.registry.core.BlockEntitiesInit;

/**
 * Block entity storing the chosen model, 3D rotation, and sub-block offset for a Free Place (随心放) block.
 */
public class FreePlaceBlockEntity extends HexieBlockEntity implements FreePlaceBlockEntityView {
    private FreePlaceConfig config = FreePlaceConfig.DEFAULT;

    public FreePlaceBlockEntity(BlockPos pos, BlockState state) {
        super(BlockEntitiesInit.FREE_PLACE.get(), pos, state);
        this.config = normalize(null);
    }

    @Override
    public FreePlaceConfig config() {
        return config;
    }

    @Override
    public void setConfig(FreePlaceConfig next) {
        this.config = normalize(next);
        notifyUpdate();
    }

    private FreePlaceConfig normalize(FreePlaceConfig next) {
        return getBlockState().getBlock() instanceof FreePlaceBlockType type ? type.normalizeConfig(next)
                : next == null ? FreePlaceConfig.DEFAULT : next;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        config.writeNbt(tag);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        this.config = normalize(FreePlaceConfig.readNbt(tag));
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        config.writeNbt(tag);
    }
}
