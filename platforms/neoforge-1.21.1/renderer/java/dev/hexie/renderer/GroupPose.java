package dev.hexie.renderer;

import java.util.Objects;
import java.util.Optional;

public record GroupPose(long groupId, long attachParentId, Pose evaluatedOrCurr,
                        Optional<Pose> prevForInterp, InstanceStyle style) {
    public static final long ROOT = -1;

    public GroupPose {
        Objects.requireNonNull(evaluatedOrCurr, "evaluatedOrCurr");
        prevForInterp = prevForInterp == null ? Optional.empty() : prevForInterp;
        style = style == null ? InstanceStyle.DEFAULT : style;
    }

    /** Pristine 4-argument constructor defaulting {@link #style()} to {@link InstanceStyle#DEFAULT}. */
    public GroupPose(long groupId, long attachParentId, Pose evaluatedOrCurr, Optional<Pose> prevForInterp) {
        this(groupId, attachParentId, evaluatedOrCurr, prevForInterp, InstanceStyle.DEFAULT);
    }

    public Pose localAt(float partialTick) {
        return prevForInterp.isPresent()
                ? prevForInterp.get().interpolate(evaluatedOrCurr, partialTick) : evaluatedOrCurr;
    }
}
