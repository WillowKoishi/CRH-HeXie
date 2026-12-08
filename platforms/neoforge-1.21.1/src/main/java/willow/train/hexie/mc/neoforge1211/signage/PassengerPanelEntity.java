package willow.train.hexie.mc.neoforge1211.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.mc.neoforge1211.codec.SignageNbtCodec;
import willow.train.hexie.signage.PassengerCarriageNumber;
import willow.train.hexie.signage.SignDataModels;

/** Display mounts persist in the host block state. Timetable text is a live, read-only carriage view. */
public final class PassengerPanelEntity extends BlockEntity implements PassengerDisplayPanel.PassengerDisplayHost {
    private PassengerDisplayPanel.PassengerDisplaySource source = () -> SignDataModels.PassengerDisplayInfo.EMPTY;
    private SignDataModels.ElectronicCarriageNumber carriageNumber = SignDataModels.ElectronicCarriageNumber.EMPTY;

    public PassengerPanelEntity(BlockPos pos, BlockState state) {
        super(NeoForgeSignageRegistries.PASSENGER_PANEL_BE.get(), pos, state);
    }

    @Override
    public void passengerDisplaySource(PassengerDisplayPanel.PassengerDisplaySource source) {
        this.source = source == null ? () -> SignDataModels.PassengerDisplayInfo.EMPTY : source;
    }

    @Override
    public SignDataModels.PassengerDisplayInfo passengerDisplay() {
        return source.read();
    }

    @Override
    public String carriageNumber() {
        return carriageNumber.carriageNumber();
    }

    @Override
    public void setCarriageNumber(String number) {
        if (!PassengerCarriageNumber.valid(number) || carriageNumber.carriageNumber().equals(number)) return;
        carriageNumber = new SignDataModels.ElectronicCarriageNumber(number);
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        SignageNbtCodec.writePassengerCarriageNumber(tag, carriageNumber.carriageNumber());
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        carriageNumber = new SignDataModels.ElectronicCarriageNumber(
                SignageNbtCodec.readPassengerCarriageNumber(tag));
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
