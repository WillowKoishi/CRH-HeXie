package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import willow.train.hexie.base.panel.ITrainsCouplerEnd;

/**
 * Pure-Java protocol contracts and distinct error codes for iTrains consist structural operations
 * (carriage reordering and 180-degree flipping), mirroring original {@code iTrainsConsistAction},
 * {@code iTrainsConsistResult}, and {@code CreateiTrainsConsistController} error translation 1:1.
 */
public final class ITrainsConsistOp {
    public static final String REORDERED_TOAST_KEY = "gui.hexie.itrains.reordered_toast";
    public static final String FLIPPED_TOAST_KEY = "gui.hexie.itrains.flipped_toast";

    private ITrainsConsistOp() {}

    /** Consist-level structural operations dispatched from iTrains. */
    public enum Action {
        MOVE_LEFT,
        MOVE_RIGHT,
        REORDER,
        FLIP_180
    }

    /**
     * Authoritative consist operation error codes with exact original {@code H:\hexie}
     * localization keys (zero collapsed error codes).
     */
    public enum ErrorCode {
        NONE(""),
        TRAIN_MOVING("gui.hexie.itrains.consist_err_moving"),
        ACTIVE_APPROACH("gui.hexie.itrains.consist_err_approach"),
        TRAIN_DERAILED("gui.hexie.itrains.consist_err_derailed"),
        ROUTE_INVALID("gui.hexie.itrains.consist_err_route"),
        CARRIAGE_UNLOADED("gui.hexie.itrains.consist_err_unloaded"),
        CONSIST_CHANGED("gui.hexie.itrains.consist_err_changed"),
        OUT_OF_ROUTE("gui.hexie.itrains.consist_err_out_of_route"),
        CONSIST_OVERLAP("gui.hexie.itrains.consist_err_overlap"),
        COUPLER_OVERREACH("gui.hexie.itrains.consist_err_overreach"),
        MISSING_HIGH_COUPLER("gui.hexie.itrains.consist_err_missing_coupler"),
        MISSING_LOW_COUPLER("gui.hexie.itrains.consist_err_missing_coupler"),
        NON_RIGID("gui.hexie.itrains.consist_err_non_rigid"),
        NOT_READY("gui.hexie.itrains.consist_err_not_ready"),
        DIRECT_ONLY_ADAPTER("gui.hexie.itrains.consist_err_direct_only"),
        MODEL_MISMATCH("gui.hexie.itrains.consist_err_mismatch"),
        SOLVER_FAILED("gui.hexie.itrains.consist_err_solver"),
        OUT_OF_RANGE("gui.hexie.itrains.consist_invalid_index"),
        NO_PERMISSION("gui.hexie.itrains.consist_unsupported"),
        UNSUPPORTED("gui.hexie.itrains.consist_unsupported"),
        GENERIC("gui.hexie.itrains.consist_err_generic");

        private final String langKey;

        ErrorCode(String langKey) {
            this.langKey = langKey;
        }

        public String langKey() {
            return langKey;
        }

        public boolean isCouplerSeamError() {
            return this == MISSING_HIGH_COUPLER
                    || this == MISSING_LOW_COUPLER
                    || this == NON_RIGID
                    || this == NOT_READY
                    || this == DIRECT_ONLY_ADAPTER
                    || this == MODEL_MISMATCH;
        }

        /** Maps a coupler seam mate failure into its distinct consist {@link ErrorCode}. */
        public static ErrorCode fromMateFailure(ITrainsCouplerEnd.MateFailure failure) {
            if (failure == null) return NONE;
            return switch (failure) {
                case MISSING_LEFT -> MISSING_HIGH_COUPLER;
                case MISSING_RIGHT -> MISSING_LOW_COUPLER;
                case NON_RIGID -> NON_RIGID;
                case NOT_READY -> NOT_READY;
                case DIRECT_ONLY_ADAPTER -> DIRECT_ONLY_ADAPTER;
                case MODEL_MISMATCH -> MODEL_MISMATCH;
            };
        }

        /**
         * Parses a pipe-delimited runtime/manager failure token (e.g. {@code "MODEL_MISMATCH|1|a|b"})
         * verbatim to original {@code CreateiTrainsConsistController.translateConsistError}.
         */
        public static ErrorCode fromProtocolCode(String rawMessage) {
            if (rawMessage == null || rawMessage.isEmpty()) return GENERIC;
            int sep = rawMessage.indexOf('|');
            String code = sep >= 0 ? rawMessage.substring(0, sep) : rawMessage;
            if (code.startsWith("INVALID_CONSIST")) {
                return CONSIST_CHANGED;
            }
            return switch (code) {
                case "TRAIN_MOVING" -> TRAIN_MOVING;
                case "ACTIVE_APPROACH" -> ACTIVE_APPROACH;
                case "TRAIN_DERAILED" -> TRAIN_DERAILED;
                case "ROUTE_INVALID" -> ROUTE_INVALID;
                case "CARRIAGE_UNLOADED" -> CARRIAGE_UNLOADED;
                case "CONSIST_CHANGED" -> CONSIST_CHANGED;
                case "OUT_OF_ROUTE" -> OUT_OF_ROUTE;
                case "CONSIST_OVERLAP" -> CONSIST_OVERLAP;
                case "COUPLER_OVERREACH" -> COUPLER_OVERREACH;
                case "MISSING_HIGH_COUPLER" -> MISSING_HIGH_COUPLER;
                case "MISSING_LOW_COUPLER" -> MISSING_LOW_COUPLER;
                case "NON_RIGID" -> NON_RIGID;
                case "NOT_READY" -> NOT_READY;
                case "DIRECT_ONLY_ADAPTER" -> DIRECT_ONLY_ADAPTER;
                case "MODEL_MISMATCH" -> MODEL_MISMATCH;
                case "SOLVER_FAILED" -> SOLVER_FAILED;
                case "OUT_OF_RANGE" -> OUT_OF_RANGE;
                case "NO_PERMISSION" -> NO_PERMISSION;
                case "UNSUPPORTED" -> UNSUPPORTED;
                default -> GENERIC;
            };
        }
    }

    /** Left and right UI-order end coupler summaries for one carriage in a consist window. */
    public record CarriageEnds(ITrainsCouplerEnd leftEnd, ITrainsCouplerEnd rightEnd) {
        public static final CarriageEnds NONE = new CarriageEnds(ITrainsCouplerEnd.NONE, ITrainsCouplerEnd.NONE);

        public CarriageEnds {
            leftEnd = leftEnd == null ? ITrainsCouplerEnd.NONE : leftEnd;
            rightEnd = rightEnd == null ? ITrainsCouplerEnd.NONE : rightEnd;
        }

        public CarriageEnds flipped() {
            return new CarriageEnds(rightEnd, leftEnd);
        }
    }

    /** Structured preview/server validation failure carrying exact format arguments for localization. */
    public record ValidationError(
            ErrorCode errorCode,
            int leftCarNo,
            int rightCarNo,
            String leftModel,
            String rightModel
    ) {
        public ValidationError {
            errorCode = errorCode == null ? ErrorCode.GENERIC : errorCode;
            leftModel = leftModel == null ? "" : leftModel;
            rightModel = rightModel == null ? "" : rightModel;
        }

        public static ValidationError ofCode(ErrorCode code) {
            return new ValidationError(code, 0, 0, "", "");
        }

        public static ValidationError ofSeam(
                ITrainsCouplerEnd.MateFailure failure,
                int leftCarNo,
                int rightCarNo,
                ITrainsCouplerEnd leftEnd,
                ITrainsCouplerEnd rightEnd) {
            ErrorCode code = ErrorCode.fromMateFailure(failure);
            ITrainsCouplerEnd a = leftEnd == null ? ITrainsCouplerEnd.NONE : leftEnd;
            ITrainsCouplerEnd b = rightEnd == null ? ITrainsCouplerEnd.NONE : rightEnd;
            boolean direct = a.directOnly() || b.directOnly();
            String m1 = direct && !a.model().isEmpty() ? a.model() : a.effectiveModel();
            String m2 = direct && !b.model().isEmpty() ? b.model() : b.effectiveModel();
            return new ValidationError(code, leftCarNo, rightCarNo, m1, m2);
        }

        public String messageKey() {
            return errorCode.langKey();
        }

        public List<String> messageArgs() {
            return switch (errorCode) {
                case MISSING_HIGH_COUPLER, MISSING_LOW_COUPLER, NON_RIGID, NOT_READY, DIRECT_ONLY_ADAPTER ->
                        List.of(Integer.toString(leftCarNo), Integer.toString(rightCarNo));
                case MODEL_MISMATCH -> List.of(
                        Integer.toString(leftCarNo),
                        Integer.toString(rightCarNo),
                        leftModel.isEmpty() ? "?" : leftModel,
                        rightModel.isEmpty() ? "?" : rightModel);
                default -> List.of();
            };
        }
    }

    /** Client-to-server consist operation request. */
    public record Request(
            UUID trainId,
            UUID carriageId,
            Action action,
            int targetIndex
    ) {
        public Request {
            action = action == null ? Action.REORDER : action;
        }
    }

    /** Authoritative server response for a consist reorder or 180-degree flip request. */
    public record Result(
            boolean success,
            Action action,
            ErrorCode errorCode,
            int fromIndex,
            int toIndex,
            int activeIndex,
            boolean trainStopped,
            String messageKey,
            List<String> messageArgs,
            List<CarriageEnds> updatedEnds
    ) {
        public Result {
            action = action == null ? Action.REORDER : action;
            errorCode = errorCode == null ? (success ? ErrorCode.NONE : ErrorCode.GENERIC) : errorCode;
            fromIndex = Math.max(0, fromIndex);
            toIndex = Math.max(0, toIndex);
            activeIndex = Math.max(0, activeIndex);
            messageKey = messageKey == null ? (success ? "" : errorCode.langKey()) : messageKey;
            messageArgs = copyArgs(messageArgs);
            updatedEnds = copyEnds(updatedEnds);
        }

        /** Single-argument convenience overload aligned with the 9-parameter consist result shape. */
        public Result(
                boolean success,
                Action action,
                ErrorCode errorCode,
                int fromIndex,
                int toIndex,
                int activeIndex,
                String messageKey,
                String messageArg,
                List<CarriageEnds> updatedEnds) {
            this(
                    success,
                    action,
                    errorCode,
                    fromIndex,
                    toIndex,
                    activeIndex,
                    errorCode != ErrorCode.TRAIN_MOVING,
                    messageKey,
                    messageArg == null || messageArg.isEmpty() ? List.of() : List.of(messageArg),
                    updatedEnds);
        }

        public String messageArg() {
            return messageArgs.isEmpty() ? "" : messageArgs.get(0);
        }

        public static Result success(
                Action action,
                int fromIndex,
                int toIndex,
                int activeIndex,
                boolean trainStopped,
                String messageKey,
                List<String> messageArgs,
                List<CarriageEnds> updatedEnds) {
            return new Result(true, action, ErrorCode.NONE, fromIndex, toIndex, activeIndex,
                    trainStopped, messageKey, messageArgs, updatedEnds);
        }

        public static Result failure(
                Action action,
                ErrorCode errorCode,
                int fromIndex,
                int toIndex,
                int activeIndex,
                boolean trainStopped,
                List<String> messageArgs,
                List<CarriageEnds> updatedEnds) {
            ErrorCode safeCode = errorCode == null || errorCode == ErrorCode.NONE ? ErrorCode.GENERIC : errorCode;
            return new Result(false, action, safeCode, fromIndex, toIndex, activeIndex,
                    trainStopped, safeCode.langKey(), messageArgs, updatedEnds);
        }

        public static Result failure(
                Action action,
                ErrorCode errorCode,
                int fromIndex,
                int toIndex,
                int activeIndex,
                boolean trainStopped) {
            return failure(action, errorCode, fromIndex, toIndex, activeIndex, trainStopped, List.of(), List.of());
        }

        private static List<String> copyArgs(List<String> raw) {
            if (raw == null || raw.isEmpty()) return List.of();
            List<String> copy = new ArrayList<>(raw.size());
            for (String s : raw) {
                copy.add(s == null ? "" : s);
            }
            return List.copyOf(copy);
        }

        private static List<CarriageEnds> copyEnds(List<CarriageEnds> raw) {
            if (raw == null || raw.isEmpty()) return List.of();
            int cap = Math.min(ITrainsSnapshot.MAX_CARRIAGES, raw.size());
            List<CarriageEnds> copy = new ArrayList<>(cap);
            for (int i = 0; i < cap; i++) {
                CarriageEnds pair = raw.get(i);
                copy.add(pair == null ? CarriageEnds.NONE : pair);
            }
            return List.copyOf(copy);
        }
    }
}
