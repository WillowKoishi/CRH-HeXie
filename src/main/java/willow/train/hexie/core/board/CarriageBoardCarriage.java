package willow.train.hexie.core.board;

import net.minecraft.network.FriendlyByteBuf;

/** Snapshot of one editable carriage inside a Carriage Management Board session. */
public record CarriageBoardCarriage(
        int index,
        CarriageBoardSummary summary,
        CarriageBoardData initialData) {

    public static final int MAX_CARRIAGES = 32;

    public CarriageBoardCarriage {
        index = Math.max(0, index);
        summary = summary == null ? CarriageBoardSummary.EMPTY : summary;
        initialData = initialData == null ? CarriageBoardData.DEFAULT : initialData.sanitized();
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeVarInt(index);
        summary.writeBuf(buf);
        initialData.writeBuf(buf);
    }

    public static CarriageBoardCarriage readBuf(FriendlyByteBuf buf) {
        return new CarriageBoardCarriage(
                buf.readVarInt(),
                CarriageBoardSummary.readBuf(buf),
                CarriageBoardData.readBuf(buf));
    }
}
