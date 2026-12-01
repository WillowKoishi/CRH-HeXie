package willow.train.hexie.core.itrains;

import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.Nullable;

/**
 * Lightweight summary of one end coupler on a carriage (left or right in UI order),
 * used for real-time client preview validation of consist reordering and 180-degree flips.
 */
public record iTrainsCouplerEnd(
        boolean present,
        boolean rigid,
        boolean available,
        boolean directOnly,
        boolean hasAdapter,
        String model,
        String effectiveModel) {

    public static final int MAX_MODEL_LEN = 128;

    public static final iTrainsCouplerEnd NONE =
            new iTrainsCouplerEnd(false, false, false, false, false, "", "");

    public enum MateFailure {
        MISSING_LEFT,
        MISSING_RIGHT,
        NON_RIGID,
        NOT_READY,
        DIRECT_ONLY_ADAPTER,
        MODEL_MISMATCH
    }

    public iTrainsCouplerEnd {
        model = sanitizeModel(model);
        effectiveModel = sanitizeModel(effectiveModel);
        if (!present) {
            rigid = false;
            available = false;
            directOnly = false;
            hasAdapter = false;
            model = "";
            effectiveModel = "";
        }
    }

    private static String sanitizeModel(@Nullable String raw) {
        if (raw == null || raw.isBlank()) return "";
        String trimmed = raw.trim();
        return trimmed.length() > MAX_MODEL_LEN ? trimmed.substring(0, MAX_MODEL_LEN) : trimmed;
    }

    /**
     * Checks whether the right-facing end of the left carriage can legally mate with
     * the left-facing end of the right carriage. Returns null when compatible.
     */
    public static @Nullable MateFailure checkMate(
            @Nullable iTrainsCouplerEnd leftCarRightEnd,
            @Nullable iTrainsCouplerEnd rightCarLeftEnd) {
        iTrainsCouplerEnd a = leftCarRightEnd == null ? NONE : leftCarRightEnd;
        iTrainsCouplerEnd b = rightCarLeftEnd == null ? NONE : rightCarLeftEnd;
        if (!a.present) return MateFailure.MISSING_LEFT;
        if (!b.present) return MateFailure.MISSING_RIGHT;
        if (!a.rigid || !b.rigid) return MateFailure.NON_RIGID;
        if (!a.available || !b.available) return MateFailure.NOT_READY;
        if (a.directOnly || b.directOnly) {
            if (a.hasAdapter || b.hasAdapter) return MateFailure.DIRECT_ONLY_ADAPTER;
            return a.model.equals(b.model) ? null : MateFailure.MODEL_MISMATCH;
        }
        return a.effectiveModel.equals(b.effectiveModel) ? null : MateFailure.MODEL_MISMATCH;
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeBoolean(present);
        if (!present) return;
        buf.writeBoolean(rigid);
        buf.writeBoolean(available);
        buf.writeBoolean(directOnly);
        buf.writeBoolean(hasAdapter);
        buf.writeUtf(model, MAX_MODEL_LEN);
        buf.writeUtf(effectiveModel, MAX_MODEL_LEN);
    }

    public static iTrainsCouplerEnd readBuf(FriendlyByteBuf buf) {
        if (!buf.readBoolean()) return NONE;
        boolean rigid = buf.readBoolean();
        boolean available = buf.readBoolean();
        boolean directOnly = buf.readBoolean();
        boolean hasAdapter = buf.readBoolean();
        String model = buf.readUtf(MAX_MODEL_LEN);
        String effectiveModel = buf.readUtf(MAX_MODEL_LEN);
        return new iTrainsCouplerEnd(true, rigid, available, directOnly, hasAdapter, model, effectiveModel);
    }
}
