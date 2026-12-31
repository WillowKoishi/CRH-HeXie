package willow.train.hexie.mc.neoforge1211.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;

/** BlockEntity storing chosen model, 3D rotation, and sub-block offset for a Free Place (随心放) block. */
public class FreePlaceBlockEntity extends HexieBlockEntity {
    private FreePlaceConfig config = FreePlaceConfig.DEFAULT;
    private FreePlaceCellData data;

    public FreePlaceBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.FREE_PLACE_BE.get(), pos, state);
        this.config = normalize(null);
        this.data = config.toCellData();
    }

    public FreePlaceConfig config() {
        return config;
    }

    public void setConfig(FreePlaceConfig next) {
        FreePlaceConfig normalized = normalize(next);
        if (normalized.equals(config)) return;
        this.config = normalized;
        // A standalone geometry edit detaches this member, but must keep the rack inventory.
        this.data = config.toCellData().withCargoFrom(data);
        notifyUpdate();
    }

    public FreePlaceCellData rackData() {
        return data;
    }

    public void setRackData(FreePlaceCellData next) {
        if (config.model() != FreePlaceModel.LUGGAGE_RACK) {
            throw new IllegalArgumentException("Cargo requires a luggage rack");
        }
        this.data = data.withCargoFrom(next);
        notifyUpdate();
    }

    private FreePlaceConfig normalize(FreePlaceConfig next) {
        return getBlockState().getBlock() instanceof FreePlaceBlockType type
                ? type.normalizeConfig(next)
                : (next == null ? FreePlaceConfig.DEFAULT : next);
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        FreePlaceNbtCodec.writeCellData(tag, data);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        FreePlaceCellData saved = FreePlaceNbtCodec.readCellData(tag);
        this.config = normalize(FreePlaceConfig.fromCellData(saved));
        this.data = config.toCellData().withMember(saved.member());
        if (config.model() == FreePlaceModel.LUGGAGE_RACK) this.data = data.withCargoFrom(saved);
    }

    @Override
    public void removeComponentsFromTag(CompoundTag tag) {
        super.removeComponentsFromTag(tag);
        FreePlaceNbtCodec.stripCargo(tag);
        FreePlaceNbtCodec.writeMember(tag, null);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        FreePlaceNbtCodec.writeNbt(tag, config);
    }
}
