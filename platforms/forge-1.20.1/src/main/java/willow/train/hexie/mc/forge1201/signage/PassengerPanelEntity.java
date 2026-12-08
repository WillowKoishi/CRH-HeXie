package willow.train.hexie.mc.forge1201.signage;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.signage.PassengerCarriageNumber;
import willow.train.hexie.signage.SignDataModels;

/** Display mounts persist in the host block state. Timetable text is a live, read-only carriage view. */
public final class PassengerPanelEntity extends BlockEntity implements PassengerDisplayHost {
    private PassengerDisplaySource source = () -> SignDataModels.PassengerDisplayInfo.EMPTY;
    private String carriageNumber = "";

    public PassengerPanelEntity(BlockPos pos, BlockState state) {
        super(ForgeSignageRegistries.PASSENGER_PANEL_BE.get(), pos, state);
    }

    @Override
    public void passengerDisplaySource(PassengerDisplaySource source) {
        this.source = source == null ? () -> SignDataModels.PassengerDisplayInfo.EMPTY : source;
    }

    @Override
    public SignDataModels.PassengerDisplayInfo passengerDisplay() {
        return source.read();
    }

    @Override
    public String carriageNumber() {
        return carriageNumber;
    }

    @Override
    public void setCarriageNumber(String number) {
        if (!PassengerCarriageNumber.valid(number) || carriageNumber.equals(number)) return;
        carriageNumber = number;
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (!carriageNumber.isEmpty()) {
            tag.putString(PassengerCarriageNumber.TAG, carriageNumber);
        }
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        carriageNumber = PassengerCarriageNumber.sanitize(tag.getString(PassengerCarriageNumber.TAG));
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
