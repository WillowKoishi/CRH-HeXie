package willow.train.hexie.mc.neoforge1211.traincontrol;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.mc.neoforge1211.base.HexieBlockEntity;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** Shared cab payload for built-in and configurable desks. The schedule is opaque to the base mod. */
public abstract class DrivingConsoleBlockEntity extends HexieBlockEntity {
    protected ConsoleCellData cellData = ConsoleCellData.NEUTRAL;

    protected DrivingConsoleBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public final ConsoleCellData cellData() {
        return cellData;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        BlockEntityPayloadCodec.writeConsole(tag, cellData);
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        super.writeSafe(tag, registries);
        BlockEntityPayloadCodec.writeConsole(tag, cellData);
    }

    public final CompoundTag timetable() {
        if (!cellData.hasPendingTimetable()) return new CompoundTag();
        CompoundTag decoded = BlockEntityPayloadCodec.decodeTagGzip(cellData.pendingTimetableOpaque());
        return decoded != null ? decoded : new CompoundTag();
    }

    public final void readTimetable(CompoundTag data) {
        byte[] encoded = data == null || data.isEmpty() ? new byte[0] : BlockEntityPayloadCodec.encodeTagGzip(data);
        cellData = cellData.withPendingTimetableOpaque(encoded);
        if (level instanceof ServerLevel serverLevel) {
            NeoForgeCabBridge.sessionManager().updateBenchTimetable(
                    serverLevel.dimension().location().toString(), NeoForgeLevelBlockSpace.toCell(worldPosition), encoded);
        }
        notifyUpdate();
    }
}
