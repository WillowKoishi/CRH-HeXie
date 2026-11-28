package willow.train.hexie.sync.s2c;

import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.compat.CreatePanelBridge.CreatePanelEditTargetContentType;
import willow.train.hexie.bridge.sync.SyncBridge.BatchBlockStateEdit;
import willow.train.hexie.bridge.sync.SyncBridge.BatchElectronicNumberEdit;
import willow.train.hexie.bridge.sync.SyncBridge.BatchPanelContentEdit;
import willow.train.hexie.bridge.sync.SyncBridge.BatchPanelEditPacketView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;

/** S2C batched content, electronic carriage number, and appearance state refresh for one contraption. */
public record BatchPanelEditPacket(
        int entityId,
        UUID entityUuid,
        List<BatchPanelContentEdit> contentEdits,
        List<BatchElectronicNumberEdit> numberEdits,
        List<BatchBlockStateEdit> stateEdits)
        implements CustomPacketPayload, BatchPanelEditPacketView {

    private static final int MAX_ENTRIES = 4096;

    public static final Type<BatchPanelEditPacket> TYPE =
            new Type<>(HexieConstants.asResource("batch_panel_edit"));

    public static final StreamCodec<RegistryFriendlyByteBuf, BatchPanelEditPacket> CODEC = StreamCodec.of(
            (buf, packet) -> {
                buf.writeVarInt(packet.entityId());
                buf.writeUUID(packet.entityUuid());

                buf.writeVarInt(packet.contentEdits().size());
                for (var edit : packet.contentEdits()) {
                    buf.writeBlockPos(edit.rootPos());
                    buf.writeEnum(edit.contentType());
                    buf.writeVarInt(edit.slot());
                    buf.writeNbt(edit.content());
                }

                buf.writeVarInt(packet.numberEdits().size());
                for (var edit : packet.numberEdits()) {
                    buf.writeBlockPos(edit.rootPos());
                    buf.writeUtf(edit.number(), PassengerCarriageNumber.MAX_DIGITS);
                }

                buf.writeVarInt(packet.stateEdits().size());
                for (var edit : packet.stateEdits()) {
                    buf.writeBlockPos(edit.pos());
                    buf.writeVarInt(Block.getId(edit.state()));
                }
            },
            buf -> {
                int entityId = buf.readVarInt();
                UUID entityUuid = buf.readUUID();

                int contentCount = readBoundedCount(buf);
                var contents = new ArrayList<BatchPanelContentEdit>(contentCount);
                for (int i = 0; i < contentCount; i++) {
                    var pos = buf.readBlockPos();
                    var contentType = buf.readEnum(CreatePanelEditTargetContentType.class);
                    int slot = buf.readVarInt();
                    CompoundTag nbt = buf.readNbt();
                    contents.add(new BatchPanelContentEdit(pos, contentType, slot, nbt));
                }

                int numberCount = readBoundedCount(buf);
                var numbers = new ArrayList<BatchElectronicNumberEdit>(numberCount);
                for (int i = 0; i < numberCount; i++) {
                    var pos = buf.readBlockPos();
                    var number = buf.readUtf(PassengerCarriageNumber.MAX_DIGITS);
                    numbers.add(new BatchElectronicNumberEdit(pos, number));
                }

                int stateCount = readBoundedCount(buf);
                var states = new ArrayList<BatchBlockStateEdit>(stateCount);
                for (int i = 0; i < stateCount; i++) {
                    var pos = buf.readBlockPos();
                    var state = Block.stateById(buf.readVarInt());
                    states.add(new BatchBlockStateEdit(pos, state));
                }

                return new BatchPanelEditPacket(entityId, entityUuid, contents, numbers, states);
            });

    public BatchPanelEditPacket {
        contentEdits = contentEdits == null ? List.of() : List.copyOf(contentEdits);
        numberEdits = numberEdits == null ? List.of() : List.copyOf(numberEdits);
        stateEdits = stateEdits == null ? List.of() : List.copyOf(stateEdits);
    }

    private static int readBoundedCount(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_ENTRIES) {
            throw new DecoderException("Invalid batch panel edit entry count: " + count);
        }
        return count;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public void handle(IPayloadContext context) {
        context.enqueueWork(() ->
                HexieBridges.Client.displayRender().panelEditUpdates().applyBatch(context.player().level(), this));
    }
}
