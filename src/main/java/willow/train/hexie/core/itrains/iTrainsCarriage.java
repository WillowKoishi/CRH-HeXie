package willow.train.hexie.core.itrains;

import net.minecraft.network.FriendlyByteBuf;

/** Snapshot of one editable carriage inside a iTrains session. */
public record iTrainsCarriage(
        int index,
        Role role,
        iTrainsSummary summary,
        iTrainsData initialData,
        iTrainsCouplerEnd leftEnd,
        iTrainsCouplerEnd rightEnd,
        int carrierEntityId) {

    public static final int MAX_CARRIAGES = 32;

    public enum Role {
        COACH,
        HEAD,
        LOCOMOTIVE;

        public boolean isLeadCapable() {
            return this != COACH;
        }
    }

    public iTrainsCarriage(int index, iTrainsSummary summary, iTrainsData initialData) {
        this(index, Role.COACH, summary, initialData, iTrainsCouplerEnd.NONE, iTrainsCouplerEnd.NONE, -1);
    }

    public iTrainsCarriage(int index, Role role, iTrainsSummary summary, iTrainsData initialData) {
        this(index, role, summary, initialData, iTrainsCouplerEnd.NONE, iTrainsCouplerEnd.NONE, -1);
    }

    public iTrainsCarriage(int index, Role role, iTrainsSummary summary, iTrainsData initialData,
            iTrainsCouplerEnd leftEnd, iTrainsCouplerEnd rightEnd) {
        this(index, role, summary, initialData, leftEnd, rightEnd, -1);
    }

    public iTrainsCarriage {
        index = Math.max(0, index);
        role = role == null ? Role.COACH : role;
        summary = summary == null ? iTrainsSummary.EMPTY : summary;
        initialData = initialData == null ? iTrainsData.DEFAULT : initialData.sanitized();
        leftEnd = leftEnd == null ? iTrainsCouplerEnd.NONE : leftEnd;
        rightEnd = rightEnd == null ? iTrainsCouplerEnd.NONE : rightEnd;
        carrierEntityId = carrierEntityId < 0 ? -1 : carrierEntityId;
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeVarInt(index);
        buf.writeEnum(role);
        summary.writeBuf(buf);
        initialData.writeBuf(buf);
        leftEnd.writeBuf(buf);
        rightEnd.writeBuf(buf);
        buf.writeVarInt(carrierEntityId);
    }

    public static iTrainsCarriage readBuf(FriendlyByteBuf buf) {
        return new iTrainsCarriage(
                buf.readVarInt(),
                buf.readEnum(Role.class),
                iTrainsSummary.readBuf(buf),
                iTrainsData.readBuf(buf),
                iTrainsCouplerEnd.readBuf(buf),
                iTrainsCouplerEnd.readBuf(buf),
                buf.readVarInt());
    }
}
