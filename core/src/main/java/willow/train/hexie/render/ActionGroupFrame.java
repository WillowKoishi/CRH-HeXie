package willow.train.hexie.render;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Channel C — One action group or subgroup derived from carriage/attachment ownership.
 *
 * <p><strong>Hard V3 invariant:</strong> The renderer ONLY interpolates train-motion values
 * ({@link GroupKind#CARRIAGE_BODY} and {@link GroupKind#BOGEY}). All non-motion animations
 * (doors, coupler covers, wipers, pantographs, workbench doors, custom attachments) MUST pass
 * {@link Optional#empty()} for {@code previousMotionPose}; passing a previous pose for any
 * non-motion group is rejected immediately.
 */
public record ActionGroupFrame(
        long groupId,
        long parentGroupId,
        GroupKind kind,
        long structureRevision,
        RenderPose currentPose,
        Optional<RenderPose> previousMotionPose,
        List<ModelPartRef> parts,
        InstanceParams groupParams
) {
    public static final long ROOT_PARENT = -1L;

    public enum GroupKind {
        /** Train-motion root group (carriage hull & interior). Renderer may interpolate. */
        CARRIAGE_BODY(true),
        /** Train-motion bogey group attached to carriage or world. Renderer may interpolate. */
        BOGEY(true),
        /** Coupler / gangway / cable group (supports 20Hz renderer relative-motion interpolation). */
        COUPLER(true),
        /** Doors, windows, wipers, pantographs, covers, workbench doors (supports 20Hz renderer relative-motion interpolation). */
        DOOR_OR_MOVING_PART(true),
        /** Static or custom attachment owned by a carriage (FreePaint, FreeSticker, FreePlace, Signage). */
        ATTACHMENT(false),
        /** World-anchored static structure group (Assembly Bench preview, Station structures). */
        STATIC_WORLD(false);

        private final boolean allowsMotionInterpolation;

        GroupKind(boolean allowsMotionInterpolation) {
            this.allowsMotionInterpolation = allowsMotionInterpolation;
        }

        public boolean allowsMotionInterpolation() {
            return allowsMotionInterpolation;
        }
    }

    public ActionGroupFrame {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(currentPose, "currentPose");
        Objects.requireNonNull(previousMotionPose, "previousMotionPose");
        Objects.requireNonNull(groupParams, "groupParams");
        if (groupId == ROOT_PARENT) {
            throw new IllegalArgumentException("groupId cannot equal ROOT_PARENT (-1)");
        }
        if (parentGroupId == groupId) {
            throw new IllegalArgumentException("ActionGroupFrame cannot be its own parent: " + groupId);
        }
        if (previousMotionPose.isPresent() && !kind.allowsMotionInterpolation()) {
            throw new IllegalArgumentException(
                    "Renderer only interpolates train-motion groups (CARRIAGE_BODY, BOGEY); "
                            + kind + " group " + groupId + " must not supply previousMotionPose");
        }
        parts = parts == null ? List.of() : List.copyOf(parts);
    }

    public boolean isRoot() {
        return parentGroupId == ROOT_PARENT;
    }
}
