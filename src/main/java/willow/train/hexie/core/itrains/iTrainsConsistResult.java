package willow.train.hexie.core.itrains;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;

/** Authoritative server response for a consist reorder or 180-degree flip request. */
public record iTrainsConsistResult(
        boolean success,
        iTrainsConsistAction action,
        int fromIndex,
        int toIndex,
        int activeIndex,
        boolean trainStopped,
        Component message,
        List<CouplerPair> updatedEnds) {

    public record CouplerPair(iTrainsCouplerEnd leftEnd, iTrainsCouplerEnd rightEnd) {
        public CouplerPair {
            leftEnd = leftEnd == null ? iTrainsCouplerEnd.NONE : leftEnd;
            rightEnd = rightEnd == null ? iTrainsCouplerEnd.NONE : rightEnd;
        }

        public void writeBuf(FriendlyByteBuf buf) {
            leftEnd.writeBuf(buf);
            rightEnd.writeBuf(buf);
        }

        public static CouplerPair readBuf(FriendlyByteBuf buf) {
            return new CouplerPair(
                    iTrainsCouplerEnd.readBuf(buf),
                    iTrainsCouplerEnd.readBuf(buf));
        }
    }

    public iTrainsConsistResult {
        action = action == null ? iTrainsConsistAction.REORDER : action;
        fromIndex = Math.max(0, fromIndex);
        toIndex = Math.max(0, toIndex);
        activeIndex = Math.max(0, activeIndex);
        message = message == null ? Component.empty() : message;
        updatedEnds = updatedEnds == null ? List.of() : List.copyOf(updatedEnds);
    }

    public static iTrainsConsistResult failure(
            iTrainsConsistAction action,
            int fromIndex,
            int toIndex,
            int activeIndex,
            boolean trainStopped,
            Component message) {
        return new iTrainsConsistResult(false, action, fromIndex, toIndex, activeIndex,
                trainStopped, message, List.of());
    }

    public static iTrainsConsistResult failure(
            iTrainsConsistAction action,
            int fromIndex,
            int toIndex,
            int activeIndex,
            boolean trainStopped,
            Component message,
            List<CouplerPair> refreshedEnds) {
        return new iTrainsConsistResult(false, action, fromIndex, toIndex, activeIndex,
                trainStopped, message, refreshedEnds);
    }

    public void writeBuf(RegistryFriendlyByteBuf buf) {
        buf.writeBoolean(success);
        buf.writeEnum(action);
        buf.writeVarInt(fromIndex);
        buf.writeVarInt(toIndex);
        buf.writeVarInt(activeIndex);
        buf.writeBoolean(trainStopped);
        ComponentSerialization.TRUSTED_STREAM_CODEC.encode(buf, message);
        int count = Math.min(iTrainsCarriage.MAX_CARRIAGES, updatedEnds.size());
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            updatedEnds.get(i).writeBuf(buf);
        }
    }

    public static iTrainsConsistResult readBuf(RegistryFriendlyByteBuf buf) {
        boolean success = buf.readBoolean();
        iTrainsConsistAction action = buf.readEnum(iTrainsConsistAction.class);
        int fromIndex = buf.readVarInt();
        int toIndex = buf.readVarInt();
        int activeIndex = buf.readVarInt();
        boolean trainStopped = buf.readBoolean();
        Component message = ComponentSerialization.TRUSTED_STREAM_CODEC.decode(buf);
        int count = Math.max(0, Math.min(iTrainsCarriage.MAX_CARRIAGES, buf.readVarInt()));
        List<CouplerPair> pairs = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            pairs.add(CouplerPair.readBuf(buf));
        }
        return new iTrainsConsistResult(success, action, fromIndex, toIndex, activeIndex,
                trainStopped, message, pairs);
    }
}
