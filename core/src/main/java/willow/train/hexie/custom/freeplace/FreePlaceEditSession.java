package willow.train.hexie.custom.freeplace;

import java.util.Locale;
import java.util.Objects;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Pure-Java stateful editor session for a placed Free Place (随心放) block.
 *
 * <p>Migrated verbatim from {@code willow.train.hexie.ui.freeplace.FreePlaceEditScreen} with zero
 * Minecraft, Screen, or GUI widget dependencies: holds panel dimensions ({@code 264×204},
 * {@code TITLE_H=20}), title-bar drag clamping, exact angle ({@code ±15° / ±1°}) and offset
 * ({@code ±0.25 / ±0.0625}) stepping, numeric text parsing, and pose reset ({@code 归零}) that
 * strictly preserves {@code modelId}.
 */
public final class FreePlaceEditSession {
    /** Exact original panel geometry ({@code FreePlaceEditScreen:21-29, 175-176}). */
    public static final int PANEL_W = 264;
    public static final int PANEL_H = 204;
    public static final int TITLE_H = 20;
    public static final int DEFAULT_PANEL_X = 16;
    public static final int DEFAULT_PANEL_Y = 24;
    public static final int DRAG_EDGE_MARGIN = 4;

    /** Exact original rotation &amp; position button step sizes ({@code FreePlaceEditScreen:76-101}). */
    public static final float ANGLE_COARSE_STEP = 15.0f;
    public static final float ANGLE_FINE_STEP = 1.0f;
    public static final float OFFSET_COARSE_STEP = 0.25f;
    public static final float OFFSET_FINE_STEP = 0.0625f;

    /** Axis indices matching {@code FreePlaceEditScreen.stepAngle/stepOffset}. */
    public static final int AXIS_X_OR_YAW = 0;
    public static final int AXIS_Y_OR_PITCH = 1;
    public static final int AXIS_Z_OR_ROLL = 2;

    /** Exact panel chrome colors ({@code FreePlaceEditScreen:202-218}). */
    public static final int COLOR_PANEL_BG = 0xCC181C24;
    public static final int COLOR_TITLE_BG = 0xDD232A36;
    public static final int COLOR_PANEL_OUTLINE = 0xFF5A6577;
    public static final int COLOR_TITLE_TEXT = 0xFFFFFF;
    public static final int COLOR_ROTATION_LABEL = 0xDCE3EC;
    public static final int COLOR_OFFSET_LABEL = 0xA8E0B4;

    /** Exact original labels &amp; V3 translation keys. */
    public static final String TITLE_DEFAULT = "随心放 · 姿态与位置调整";
    public static final String LABEL_RESET = "归零";
    public static final String LABEL_APPLY = "应用数值";
    public static final String LABEL_DONE = "完成";
    public static final String LABEL_YAW = "偏航 Yaw";
    public static final String LABEL_PITCH = "俯仰 Pitch";
    public static final String LABEL_ROLL = "滚转 Roll";
    public static final String LABEL_OFFSET_X = "X 偏移";
    public static final String LABEL_OFFSET_Y = "Y 偏移";
    public static final String LABEL_OFFSET_Z = "Z 偏移";

    public static final String KEY_TITLE = "gui.hexie.free_place.title";
    public static final String KEY_RESET = "gui.hexie.free_place.reset";
    public static final String KEY_APPLY = "gui.hexie.free_place.apply";
    public static final String KEY_DONE = "gui.done";
    public static final String KEY_YAW = "gui.hexie.free_place.yaw";
    public static final String KEY_PITCH = "gui.hexie.free_place.pitch";
    public static final String KEY_ROLL = "gui.hexie.free_place.roll";
    public static final String KEY_OFFSET_X = "gui.hexie.free_place.offset_x";
    public static final String KEY_OFFSET_Y = "gui.hexie.free_place.offset_y";
    public static final String KEY_OFFSET_Z = "gui.hexie.free_place.offset_z";

    private final Cell pos;
    private FreePlaceConfig current;

    private int panelX = DEFAULT_PANEL_X;
    private int panelY = DEFAULT_PANEL_Y;
    private boolean draggingPanel;
    private int dragOffX;
    private int dragOffY;

    public FreePlaceEditSession(Cell pos, FreePlaceConfig initial) {
        this.pos = Objects.requireNonNull(pos, "pos");
        this.current = initial == null ? FreePlaceConfig.DEFAULT : initial;
    }

    public Cell pos() {
        return pos;
    }

    public FreePlaceConfig current() {
        return current;
    }

    public FreePlaceConfig setRackProfile(RackProfile profile) {
        current = current.withRackProfile(profile);
        return current;
    }

    public int panelX() {
        return panelX;
    }

    public int panelY() {
        return panelY;
    }

    public boolean isDraggingPanel() {
        return draggingPanel;
    }

    /** Steps yaw by {@code deg} (normalized into {@code [0, 360)} by {@link FreePlaceConfig}). */
    public FreePlaceConfig stepYaw(float deg) {
        if (!Float.isFinite(deg)) {
            return current;
        }
        current = current.withRotation(current.yaw() + deg, current.pitch(), current.roll());
        return current;
    }

    /** Steps pitch by {@code deg} (clamped to {@code [-180, 180]} by {@link FreePlaceConfig}). */
    public FreePlaceConfig stepPitch(float deg) {
        if (!Float.isFinite(deg)) {
            return current;
        }
        current = current.withRotation(current.yaw(), current.pitch() + deg, current.roll());
        return current;
    }

    /** Steps roll by {@code deg} (clamped to {@code [-180, 180]} by {@link FreePlaceConfig}). */
    public FreePlaceConfig stepRoll(float deg) {
        if (!Float.isFinite(deg)) {
            return current;
        }
        current = current.withRotation(current.yaw(), current.pitch(), current.roll() + deg);
        return current;
    }

    /** Axis-indexed rotation step matching {@code FreePlaceEditScreen.stepAngle(axis, delta)}. */
    public FreePlaceConfig stepAngle(int axis, float deg) {
        return switch (axis) {
            case AXIS_X_OR_YAW -> stepYaw(deg);
            case AXIS_Y_OR_PITCH -> stepPitch(deg);
            case AXIS_Z_OR_ROLL -> stepRoll(deg);
            default -> current;
        };
    }

    /** Steps X sub-block offset by {@code delta} (clamped to {@code [-MAX_OFFSET, MAX_OFFSET]}). */
    public FreePlaceConfig stepOffsetX(float delta) {
        if (!Float.isFinite(delta)) {
            return current;
        }
        current = current.withOffset(current.offsetX() + delta, current.offsetY(), current.offsetZ());
        return current;
    }

    /** Steps Y sub-block offset by {@code delta} (clamped to {@code [-MAX_OFFSET, MAX_OFFSET]}). */
    public FreePlaceConfig stepOffsetY(float delta) {
        if (!Float.isFinite(delta)) {
            return current;
        }
        current = current.withOffset(current.offsetX(), current.offsetY() + delta, current.offsetZ());
        return current;
    }

    /** Steps Z sub-block offset by {@code delta} (clamped to {@code [-MAX_OFFSET, MAX_OFFSET]}). */
    public FreePlaceConfig stepOffsetZ(float delta) {
        if (!Float.isFinite(delta)) {
            return current;
        }
        current = current.withOffset(current.offsetX(), current.offsetY(), current.offsetZ() + delta);
        return current;
    }

    /** Axis-indexed offset step matching {@code FreePlaceEditScreen.stepOffset(axis, delta)}. */
    public FreePlaceConfig stepOffset(int axis, float delta) {
        return switch (axis) {
            case AXIS_X_OR_YAW -> stepOffsetX(delta);
            case AXIS_Y_OR_PITCH -> stepOffsetY(delta);
            case AXIS_Z_OR_ROLL -> stepOffsetZ(delta);
            default -> current;
        };
    }

    /**
     * Parses all 6 text-box strings, retaining the previous field value on malformed or non-finite input,
     * clamping angles and offsets identically to {@link FreePlaceConfig}, and strictly preserving
     * {@code current.modelId()} (verbatim to {@code FreePlaceEditScreen.applyTextBoxesQuietly}).
     */
    public FreePlaceConfig applyTextInputs(
            String yaw,
            String pitch,
            String roll,
            String ox,
            String oy,
            String oz
    ) {
        current = new FreePlaceConfig(
                current.modelId(),
                parseFloat(yaw, current.yaw()),
                parseFloat(pitch, current.pitch()),
                parseFloat(roll, current.roll()),
                parseFloat(ox, current.offsetX()),
                parseFloat(oy, current.offsetY()),
                parseFloat(oz, current.offsetZ()), current.rackProfile());
        return current;
    }

    /**
     * Resets all rotation angles and sub-block offsets to zero ({@code 归零}) while strictly
     * preserving {@code current.modelId()} (verbatim to {@code FreePlaceEditScreen:63}).
     */
    public FreePlaceConfig resetPose() {
        current = current.resetPose();
        return current;
    }

    /** Returns {@code true} if {@code (mouseX, mouseY)} hits the draggable title bar strip. */
    public boolean isInTitleBar(double mouseX, double mouseY) {
        return mouseX >= panelX && mouseX <= panelX + PANEL_W
                && mouseY >= panelY && mouseY <= panelY + TITLE_H;
    }

    /**
     * Starts dragging the floating panel on left-click ({@code button == 0}) inside the title bar
     * (verbatim to {@code FreePlaceEditScreen.mouseClicked}).
     */
    public boolean beginDrag(double mouseX, double mouseY, int button) {
        if (button == 0 && isInTitleBar(mouseX, mouseY)) {
            draggingPanel = true;
            dragOffX = (int) mouseX - panelX;
            dragOffY = (int) mouseY - panelY;
            return true;
        }
        return false;
    }

    /**
     * Updates the dragged panel position clamped to {@code [4, screenSize - panelSize - 4]}
     * (verbatim to {@code FreePlaceEditScreen.mouseDragged}).
     */
    public boolean dragTo(double mouseX, double mouseY, int screenWidth, int screenHeight) {
        if (!draggingPanel) {
            return false;
        }
        int maxX = Math.max(DRAG_EDGE_MARGIN, screenWidth - PANEL_W - DRAG_EDGE_MARGIN);
        int maxY = Math.max(DRAG_EDGE_MARGIN, screenHeight - PANEL_H - DRAG_EDGE_MARGIN);
        panelX = Math.max(DRAG_EDGE_MARGIN, Math.min(maxX, (int) mouseX - dragOffX));
        panelY = Math.max(DRAG_EDGE_MARGIN, Math.min(maxY, (int) mouseY - dragOffY));
        return true;
    }

    /** Ends any active panel drag (verbatim to {@code FreePlaceEditScreen.mouseReleased}). */
    public void endDrag() {
        draggingPanel = false;
    }

    /** Clamps current panel position inside the given viewport dimensions. */
    public void clampToViewport(int screenWidth, int screenHeight) {
        int maxX = Math.max(DRAG_EDGE_MARGIN, screenWidth - PANEL_W - DRAG_EDGE_MARGIN);
        int maxY = Math.max(DRAG_EDGE_MARGIN, screenHeight - PANEL_H - DRAG_EDGE_MARGIN);
        panelX = Math.max(DRAG_EDGE_MARGIN, Math.min(maxX, panelX));
        panelY = Math.max(DRAG_EDGE_MARGIN, Math.min(maxY, panelY));
    }

    public String formattedYaw() {
        return formatDegrees(current.yaw());
    }

    public String formattedPitch() {
        return formatDegrees(current.pitch());
    }

    public String formattedRoll() {
        return formatDegrees(current.roll());
    }

    public String formattedOffsetX() {
        return formatOffset(current.offsetX());
    }

    public String formattedOffsetY() {
        return formatOffset(current.offsetY());
    }

    public String formattedOffsetZ() {
        return formatOffset(current.offsetZ());
    }

    /** Formats an angle in degrees with 1 decimal place ({@code "%.1f"}, verbatim to {@code fmtDeg}). */
    public static String formatDegrees(float value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /** Formats a sub-block offset with 4 decimal places ({@code "%.4f"}, verbatim to {@code fmtOff}). */
    public static String formatOffset(float value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    /** Parses a finite float from text, falling back to {@code fallback} on null, malformed, or non-finite input. */
    public static float parseFloat(String raw, float fallback) {
        if (raw == null) {
            return fallback;
        }
        try {
            float parsed = Float.parseFloat(raw.trim());
            return Float.isFinite(parsed) ? parsed : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
