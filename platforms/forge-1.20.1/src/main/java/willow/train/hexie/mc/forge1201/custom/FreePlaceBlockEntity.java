package willow.train.hexie.mc.forge1201.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.mc.forge1201.base.HexieBlockEntity;

/** BlockEntity storing chosen model, 3D rotation, and sub-block offset for a Free Place (随心放) block. */
public class FreePlaceBlockEntity extends HexieBlockEntity {
    private FreePlaceConfig config = FreePlaceConfig.DEFAULT;

    public FreePlaceBlockEntity(BlockPos pos, BlockState state) {
        super(ForgeCustomRegistries.FREE_PLACE_BE.get(), pos, state);
        this.config = normalize(null);
    }

    public FreePlaceConfig config() {
        return config;
    }

    public void setConfig(FreePlaceConfig next) {
        this.config = normalize(next);
        notifyUpdate();
    }

    private FreePlaceConfig normalize(FreePlaceConfig next) {
        return getBlockState().getBlock() instanceof FreePlaceBlockType type
                ? type.normalizeConfig(next)
                : (next == null ? FreePlaceConfig.DEFAULT : next);
    }

    @Override
    protected void write(CompoundTag tag, boolean clientPacket) {
        super.write(tag, clientPacket);
        FreePlaceNbtCodec.writeNbt(tag, config);
    }

    @Override
    protected void read(CompoundTag tag, boolean clientPacket) {
        super.read(tag, clientPacket);
        this.config = normalize(FreePlaceNbtCodec.readNbt(tag));
    }

    @Override
    public void writeSafe(CompoundTag tag) {
        super.writeSafe(tag);
        FreePlaceNbtCodec.writeNbt(tag, config);
    }
}
