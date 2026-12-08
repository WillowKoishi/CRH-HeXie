package willow.train.hexie.mc.forge1201.base;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Shared MC 1.20.1 BlockEntity base with safe NBT serialization and client update sync.
 */
public abstract class HexieBlockEntity extends BlockEntity {
    protected HexieBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    protected void write(CompoundTag tag, boolean clientPacket) {
        super.saveAdditional(tag);
    }

    protected void read(CompoundTag tag, boolean clientPacket) {
        super.load(tag);
    }

    public void writeSafe(CompoundTag tag) {
        super.saveAdditional(tag);
    }

    @Override
    protected final void saveAdditional(CompoundTag tag) {
        write(tag, false);
    }

    @Override
    public final void load(CompoundTag tag) {
        read(tag, false);
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = new CompoundTag();
        write(tag, true);
        return tag;
    }

    @Override
    public void handleUpdateTag(CompoundTag tag) {
        read(tag, true);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void onDataPacket(Connection connection, ClientboundBlockEntityDataPacket packet) {
        CompoundTag tag = packet.getTag();
        if (tag != null) read(tag, true);
    }

    public void notifyUpdate() {
        setChanged();
        sendData();
    }

    public void sendData() {
        if (level instanceof ServerLevel serverLevel) {
            BlockState state = getBlockState();
            serverLevel.sendBlockUpdated(getBlockPos(), state, state, Block.UPDATE_ALL);
        }
    }

    public void tick() {}
}
