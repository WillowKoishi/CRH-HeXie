package willow.train.hexie.base.space.payload;

import willow.train.hexie.base.space.payload.FreePaintPanelCellData.BackMode;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData.LocalFace;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData.SideMode;

/** The editor and the saved cell keep all six slots, even when several faces display the same image. */
public interface PaintedFaces {
    String frontHash();
    String backHash();
    String topHash();
    String bottomHash();
    String leftHash();
    String rightHash();

    default String storedHash(LocalFace face) {
        if (face == null) return "";
        return switch (face) {
            case FRONT -> frontHash();
            case BACK -> backHash();
            case TOP -> topHash();
            case BOTTOM -> bottomHash();
            case LEFT -> leftHash();
            case RIGHT -> rightHash();
        };
    }

    interface Panel extends PaintedFaces {
        float thickness();
        float depthOffset();

        default String panelHash(LocalFace face, BackMode back, SideMode sides) {
            if (face == null) return "";
            if (face == LocalFace.FRONT) return frontHash();
            if (face == LocalFace.BACK) {
                return switch (back) {
                    case INDEPENDENT -> backHash();
                    case MIRROR_FRONT -> frontHash();
                    case DEFAULT_25G_BACK -> "";
                };
            }
            return switch (sides) {
                case AUTO_EDGE -> "";
                case UNIFIED_SIDE -> topHash();
                case INDEPENDENT_SIDES -> storedHash(face);
            };
        }

        default float minAlongNormal() {
            return Math.min(depthOffset() / 16f, Math.max(0f, 1f - thickness() / 16f));
        }

        default float maxAlongNormal() {
            return minAlongNormal() + thickness() / 16f;
        }

        default boolean hasAnyTexture() {
            return !frontHash().isEmpty() || !backHash().isEmpty() || !topHash().isEmpty()
                    || !bottomHash().isEmpty() || !leftHash().isEmpty() || !rightHash().isEmpty();
        }
    }
}
