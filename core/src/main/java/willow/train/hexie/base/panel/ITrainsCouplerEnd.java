package willow.train.hexie.base.panel;

import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.text.DisplayText;

/**
 * Pure-Java summary of one end coupler on a carriage (left or right in UI order),
 * used for real-time client preview validation and server checks of consist reordering and 180° flips.
 *
 * <p>Mirrors original {@code iTrainsCouplerEnd} 1:1 (including Correction #5: when either end is
 * {@code directOnly}, any adapter is rejected with {@link MateFailure#DIRECT_ONLY_ADAPTER} and
 * compatibility compares raw {@link #model()} rather than {@link #effectiveModel()}).
 */
public record ITrainsCouplerEnd(
        boolean present,
        boolean rigid,
        boolean available,
        boolean directOnly,
        boolean hasAdapter,
        String model,
        String effectiveModel
) {
    public static final int MAX_MODEL_LEN = 128;

    public static final ITrainsCouplerEnd NONE =
            new ITrainsCouplerEnd(false, false, false, false, false, "", "");

    public enum MateFailure {
        MISSING_LEFT,
        MISSING_RIGHT,
        NON_RIGID,
        NOT_READY,
        DIRECT_ONLY_ADAPTER,
        MODEL_MISMATCH
    }

    public ITrainsCouplerEnd {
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

    private static String sanitizeModel(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String canonical = CouplerCellData.canonicalizeCouplerModel(raw);
        if (canonical.isEmpty()) return "";
        return DisplayText.truncateUtf16(canonical, MAX_MODEL_LEN);
    }

    /**
     * Checks whether the right-facing end of the left carriage can legally mate with
     * the left-facing end of the right carriage. Returns {@code null} when compatible.
     */
    public static MateFailure checkMate(ITrainsCouplerEnd leftCarRightEnd, ITrainsCouplerEnd rightCarLeftEnd) {
        ITrainsCouplerEnd a = leftCarRightEnd == null ? NONE : leftCarRightEnd;
        ITrainsCouplerEnd b = rightCarLeftEnd == null ? NONE : rightCarLeftEnd;
        if (!a.present) return MateFailure.MISSING_LEFT;
        if (!b.present) return MateFailure.MISSING_RIGHT;
        if (!a.rigid || !b.rigid) {
            if (a.rigid || b.rigid || !CouplerCellData.isArticulatedPair(a.model, b.model)) return MateFailure.NON_RIGID;
            if (!a.available || !b.available) return MateFailure.NOT_READY;
            return a.hasAdapter || b.hasAdapter ? MateFailure.DIRECT_ONLY_ADAPTER : null;
        }
        if (!a.available || !b.available) return MateFailure.NOT_READY;
        if (a.directOnly || b.directOnly) {
            if (a.hasAdapter || b.hasAdapter) return MateFailure.DIRECT_ONLY_ADAPTER;
            return a.model.equals(b.model) ? null : MateFailure.MODEL_MISMATCH;
        }
        return a.effectiveModel.equals(b.effectiveModel) ? null : MateFailure.MODEL_MISMATCH;
    }

    /** Maps a {@link MateFailure} to its exact legacy localization key. */
    public static String toLangKey(MateFailure failure) {
        if (failure == null) return "";
        return switch (failure) {
            case MISSING_LEFT, MISSING_RIGHT -> "gui.hexie.itrains.consist_err_missing_coupler";
            case NON_RIGID -> "gui.hexie.itrains.consist_err_non_rigid";
            case NOT_READY -> "gui.hexie.itrains.consist_err_not_ready";
            case DIRECT_ONLY_ADAPTER -> "gui.hexie.itrains.consist_err_direct_only";
            case MODEL_MISMATCH -> "gui.hexie.itrains.consist_err_mismatch";
        };
    }
}
