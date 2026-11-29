package willow.train.hexie.core.board;

import net.minecraft.network.FriendlyByteBuf;

/** Snapshot of one editable carriage inside a Carriage Management Board session. */
public record CarriageBoardCarriage(
        int index,
        Role role,
        CarriageBoardSummary summary,
        CarriageBoardData initialData) {

    public static final int MAX_CARRIAGES = 32;

    public enum Role {
        COACH,
        HEAD,
        LOCOMOTIVE;

        public boolean isLeadCapable() {
            return this != COACH;
        }
    }

    public CarriageBoardCarriage(int index, CarriageBoardSummary summary, CarriageBoardData initialData) {
        this(index, Role.COACH, summary, initialData);
    }

    public CarriageBoardCarriage {
        index = Math.max(0, index);
        role = role == null ? Role.COACH : role;
        summary = summary == null ? CarriageBoardSummary.EMPTY : summary;
        initialData = initialData == null ? CarriageBoardData.DEFAULT : initialData.sanitized();
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeVarInt(index);
        buf.writeEnum(role);
        summary.writeBuf(buf);
        initialData.writeBuf(buf);
    }

    public static CarriageBoardCarriage readBuf(FriendlyByteBuf buf) {
        return new CarriageBoardCarriage(
                buf.readVarInt(),
                buf.readEnum(Role.class),
                CarriageBoardSummary.readBuf(buf),
                CarriageBoardData.readBuf(buf));
    }
}
