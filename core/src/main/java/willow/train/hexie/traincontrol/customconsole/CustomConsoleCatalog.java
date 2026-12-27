package willow.train.hexie.traincontrol.customconsole;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter;

/**
 * Pure-Java SSOT catalog of all built-in driving console desk shells and reusable 3D control parts.
 *
 * <p>Only genuinely implemented HeXie assets are named by vehicle/series; generic locomotive parts
 * exported from {@code art_assets/generic_console} provide color-variant desks, handles, switches,
 * and 6 color buttons.</p>
 */
public final class CustomConsoleCatalog {
    public static final String DESK_GENERIC_NAVY   = "generic_loco_a_navy";
    public static final String DESK_GENERIC_FOREST = "generic_loco_a_forest";
    public static final String DESK_GENERIC_BLUE   = "generic_loco_a_blue";
    public static final String DESK_GENERIC_GOLD   = "generic_loco_a_gold";
    public static final String DESK_GENERIC_RED    = "generic_loco_a_red";
    public static final String DESK_GENERIC_WOOD   = "generic_loco_a_wood";
    public static final String DESK_MINI_LOCO_A    = "mini_loco_a";
    public static final String DESK_CRH2A_NONSTD   = "crh2a_nonstandard";
    public static final String DESK_CRH1A          = "crh1a";
    public static final String DESK_CRH2A_STD      = "crh2a_standard";
    public static final String DESK_CUSTOM_MODEL   = "custom_model";

    // Midpoint and outward normal of the mini desk's front insert, not the rear layer of the hood.
    public static final Vec MINI_DMI_CENTER = new Vec(0.5, 1.125, 0.471875);
    public static final Vec MINI_DMI_NORMAL = new Vec(0.0, 0.249041, 0.968493);
    // Same exposed wing decks as the factory CRH1A console. The button bases start at deck height.
    public static final Vec CRH1A_LEFT_DOOR_BUTTON = new Vec(-0.18, 0.875, 0.66);
    public static final Vec CRH1A_RIGHT_DOOR_BUTTON = new Vec(1.18, 0.875, 0.66);

    public static final String DMI_SHELL_GREY = DrivingConsoleVisualEmitter.DMI_SHELL_GREY;
    public static final String DMI_SHELL_DARK = "hexie:component/dmi/lkc_x_2000s_ab";
    public static final String BUTTON_BASE_MODEL = "hexie:block/custom_console/controls/button_base";

    public enum MotionAxis {
        /** Rotates around the mounting surface outward normal (handwheel, large/small brake, loco reverser, CRH2A brake). */
        SPIN_NORMAL,
        /** Tilts around the control's local X axis (CRH1A master, CRH2A power/reverser, toggle switch). */
        PITCH_LOCAL_X,
        /** Depresses inward along -normal when pressed/latched (push buttons). */
        PRESS_NORMAL,
        /** Static mounted instrument (DMI housing + screen). */
        STATIC_DMI
    }

    public record DeskStyleDef(
            String id,
            String displayName,
            String meshId,
            String modelPath,
            String paintTextureId,
            String resourceTexturePath,
            int swatchRgb,
            boolean customModel
    ) {
        /** Direct API-6 texture material address resolved natively by both world & GUI Viewport3DRenderer. */
        public String materialTextureId() {
            if (customModel || resourceTexturePath == null || resourceTexturePath.isEmpty()) return "solid";
            return "tex:hexie:" + resourceTexturePath;
        }
    }

    public record SeatStyleDef(
            String id,
            String displayName,
            String modelPath,
            double originOffsetX,
            double originOffsetY,
            double originOffsetZ,
            double halfWidthM,
            double heightM,
            double halfDepthM,
            double defaultEyeHeight
    ) {}

    public static final String SEAT_GENERIC_LOCO = "generic_loco_seat";
    public static final String SEAT_CRH2A_DRIVER = "crh2a_driver_seat";

    public record ControlPartDef(
            String id,
            String displayName,
            CustomConsoleConfig.ControlKind kind,
            String baseModelPath,
            String movingModelPath,
            MotionAxis motionAxis,
            double minAngleDeg,
            double maxAngleDeg,
            double pickRadiusM,
            double pickHeightM,
            CustomConsoleConfig.ButtonColor defaultButtonColor,
            boolean darkDmiShell
    ) {}

    private static final List<DeskStyleDef> DESK_STYLES;
    private static final Map<String, DeskStyleDef> DESK_BY_ID;
    private static final List<SeatStyleDef> SEAT_STYLES;
    private static final Map<String, SeatStyleDef> SEAT_BY_ID;
    private static final List<ControlPartDef> CONTROL_PARTS;
    private static final Map<String, ControlPartDef> PART_BY_ID;
    private static final List<String> REQUIRED_MODELS;

    static {
        List<DeskStyleDef> desks = List.of(
                new DeskStyleDef(DESK_GENERIC_NAVY, "通用机车驾驶台 A · 经典海军灰", "generic_loco_a",
                        "hexie:block/custom_console/desks/generic_loco_a_navy",
                        "paint:cc_desk_generic_loco_a_navy",
                        "textures/block/custom_console/generic_loco_a_navy.png", 0x5B6978, false),
                new DeskStyleDef(DESK_GENERIC_FOREST, "通用机车驾驶台 A · 复古森林绿", "generic_loco_a",
                        "hexie:block/custom_console/desks/generic_loco_a_forest",
                        "paint:cc_desk_generic_loco_a_forest",
                        "textures/block/custom_console/generic_loco_a_forest.png", 0x3D6A4E, false),
                new DeskStyleDef(DESK_GENERIC_BLUE, "通用机车驾驶台 A · 深邃雾霾蓝", "generic_loco_a",
                        "hexie:block/custom_console/desks/generic_loco_a_blue",
                        "paint:cc_desk_generic_loco_a_blue",
                        "textures/block/custom_console/generic_loco_a_blue.png", 0x4A6B8C, false),
                new DeskStyleDef(DESK_GENERIC_GOLD, "通用机车驾驶台 A · 奢华香槟金", "generic_loco_a",
                        "hexie:block/custom_console/desks/generic_loco_a_gold",
                        "paint:cc_desk_generic_loco_a_gold",
                        "textures/block/custom_console/generic_loco_a_gold.png", 0xB89B5E, false),
                new DeskStyleDef(DESK_GENERIC_RED, "通用机车驾驶台 A · 上升火焰红", "generic_loco_a",
                        "hexie:block/custom_console/desks/generic_loco_a_red",
                        "paint:cc_desk_generic_loco_a_red",
                        "textures/block/custom_console/generic_loco_a_red.png", 0xB84742, false),
                new DeskStyleDef(DESK_GENERIC_WOOD, "通用机车驾驶台 A · 纯粹原木棕", "generic_loco_a",
                        "hexie:block/custom_console/desks/generic_loco_a_wood",
                        "paint:cc_desk_generic_loco_a_wood",
                        "textures/block/custom_console/generic_loco_a_wood.png", 0x8A6345, false),
                new DeskStyleDef(DESK_MINI_LOCO_A, "迷你机车驾驶台 A", "mini_loco_a",
                        "hexie:block/custom_console/desks/mini_loco_a",
                        "paint:cc_desk_mini_loco_a",
                        "textures/block/custom_console/mini_loco_a.png", 0x627488, false),
                new DeskStyleDef(DESK_CRH2A_NONSTD, "CRH2A 非统型驾驶台", "crh2a_nonstandard",
                        "hexie:block/custom_console/desks/crh2a_nonstandard_bare",
                        "paint:cc_desk_crh2a_nonstandard",
                        "textures/block/crh2a/nonstandard_driving_console/crh2a_unstandardized_control_panel.png", 0x7A8490, false),
                new DeskStyleDef(DESK_CRH1A, "CRH1A 驾驶台", "crh1a",
                        "hexie:block/crh1a/driving_console/console",
                        "paint:cc_desk_crh1a",
                        "textures/block/crh1a/driving_console/crh1a_control_panel.png", 0x6C737E, false),
                new DeskStyleDef(DESK_CRH2A_STD, "CRH2A 统型驾驶台", "crh2a_standard",
                        "hexie:block/crh2a/driving_console/driving_console",
                        "paint:cc_desk_crh2a_standard",
                        "textures/block/crh2a/driving_console.png", 0x8A939E, false),
                new DeskStyleDef(DESK_CUSTOM_MODEL, "自定义模型", "", "", "", "", 0xE86A92, true)
        );
        DESK_STYLES = desks;
        Map<String, DeskStyleDef> dMap = new LinkedHashMap<>();
        for (DeskStyleDef d : desks) dMap.put(d.id(), d);
        DESK_BY_ID = Collections.unmodifiableMap(dMap);

        List<SeatStyleDef> seats = List.of(
                new SeatStyleDef(SEAT_GENERIC_LOCO, "通用机车驾驶座",
                        "hexie:block/custom_console/desks/generic_loco_seat",
                        0.50, 0.0, 0.56, 0.38, 1.58, 0.36, 1.75),
                new SeatStyleDef(SEAT_CRH2A_DRIVER, "CRH2A 司机座椅",
                        "hexie:block/crh2a/driver_seat/driver_seat",
                        0.50, 0.0, 0.60, 0.44, 1.75, 0.46, 1.75)
        );
        SEAT_STYLES = seats;
        Map<String, SeatStyleDef> sMap = new LinkedHashMap<>();
        for (SeatStyleDef s : seats) sMap.put(s.id(), s);
        SEAT_BY_ID = Collections.unmodifiableMap(sMap);

        List<ControlPartDef> parts = List.of(
                // --- Handles & Toggle Switches (shared HANDLE system) ---
                new ControlPartDef("handwheel", "调速手轮", CustomConsoleConfig.ControlKind.HANDLE,
                        "hexie:block/custom_console/controls/handwheel_base",
                        "hexie:block/custom_console/controls/handwheel_wheel",
                        MotionAxis.SPIN_NORMAL, -135.0, 135.0, 0.11, 0.08, null, false),
                new ControlPartDef("large_brake", "大闸手柄", CustomConsoleConfig.ControlKind.HANDLE,
                        "hexie:block/custom_console/controls/large_brake_base",
                        "hexie:block/custom_console/controls/large_brake_lever",
                        MotionAxis.SPIN_NORMAL, -65.0, 65.0, 0.11, 0.08, null, false),
                new ControlPartDef("small_brake", "小闸手柄", CustomConsoleConfig.ControlKind.HANDLE,
                        "hexie:block/custom_console/controls/small_brake_base",
                        "hexie:block/custom_console/controls/small_brake_lever",
                        MotionAxis.SPIN_NORMAL, -50.0, 50.0, 0.08, 0.06, null, false),
                new ControlPartDef("loco_reverser", "换向手柄", CustomConsoleConfig.ControlKind.HANDLE,
                        "hexie:block/custom_console/controls/reverser_base",
                        "hexie:block/custom_console/controls/reverser_lever",
                        MotionAxis.SPIN_NORMAL, -45.0, 45.0, 0.08, 0.06, null, false),
                new ControlPartDef("toggle_switch", "拨动开关", CustomConsoleConfig.ControlKind.HANDLE,
                        "hexie:block/custom_console/controls/toggle_switch_base",
                        "hexie:block/custom_console/controls/toggle_switch_lever",
                        MotionAxis.PITCH_LOCAL_X, 30.0, -30.0, 0.045, 0.055, null, false),
                new ControlPartDef("crh1a_master", "CRH1A 主控手柄", CustomConsoleConfig.ControlKind.HANDLE,
                        null, DrivingConsoleVisualEmitter.CRH1A_HANDLE,
                        MotionAxis.PITCH_LOCAL_X, 60.0, -50.0, 0.08, 0.16, null, false),
                new ControlPartDef("crh2a_power", "CRH2A 牵引手柄", CustomConsoleConfig.ControlKind.HANDLE,
                        null, DrivingConsoleVisualEmitter.CRH2A_POWER,
                        MotionAxis.PITCH_LOCAL_X, 30.0, -35.0, 0.07, 0.16, null, false),
                new ControlPartDef("crh2a_brake", "CRH2A 制动手柄", CustomConsoleConfig.ControlKind.HANDLE,
                        DrivingConsoleVisualEmitter.CRH2A_BRAKE_DOME, DrivingConsoleVisualEmitter.CRH2A_BRAKE,
                        MotionAxis.SPIN_NORMAL, -80.0, 20.0, 0.14, 0.11, null, false),
                new ControlPartDef("crh2a_reverser", "CRH2A 换向手柄", CustomConsoleConfig.ControlKind.HANDLE,
                        null, DrivingConsoleVisualEmitter.CRH2A_REVERSER,
                        MotionAxis.PITCH_LOCAL_X, 28.0, -28.0, 0.06, 0.15, null, false),

                // --- 6 Colored Push Buttons (stationary metallic bezel base + moving colored cap) ---
                new ControlPartDef("button_red", "红色按钮", CustomConsoleConfig.ControlKind.BUTTON,
                        BUTTON_BASE_MODEL, "hexie:block/custom_console/controls/button_red",
                        MotionAxis.PRESS_NORMAL, 0.0, 0.0, 0.032, 0.035, CustomConsoleConfig.ButtonColor.RED, false),
                new ControlPartDef("button_green", "绿色按钮", CustomConsoleConfig.ControlKind.BUTTON,
                        BUTTON_BASE_MODEL, "hexie:block/custom_console/controls/button_green",
                        MotionAxis.PRESS_NORMAL, 0.0, 0.0, 0.032, 0.035, CustomConsoleConfig.ButtonColor.GREEN, false),
                new ControlPartDef("button_yellow", "黄色按钮", CustomConsoleConfig.ControlKind.BUTTON,
                        BUTTON_BASE_MODEL, "hexie:block/custom_console/controls/button_yellow",
                        MotionAxis.PRESS_NORMAL, 0.0, 0.0, 0.032, 0.035, CustomConsoleConfig.ButtonColor.YELLOW, false),
                new ControlPartDef("button_blue", "蓝色按钮", CustomConsoleConfig.ControlKind.BUTTON,
                        BUTTON_BASE_MODEL, "hexie:block/custom_console/controls/button_blue",
                        MotionAxis.PRESS_NORMAL, 0.0, 0.0, 0.032, 0.035, CustomConsoleConfig.ButtonColor.BLUE, false),
                new ControlPartDef("button_white", "白色按钮", CustomConsoleConfig.ControlKind.BUTTON,
                        BUTTON_BASE_MODEL, "hexie:block/custom_console/controls/button_white",
                        MotionAxis.PRESS_NORMAL, 0.0, 0.0, 0.032, 0.035, CustomConsoleConfig.ButtonColor.WHITE, false),
                new ControlPartDef("button_black", "黑色按钮", CustomConsoleConfig.ControlKind.BUTTON,
                        BUTTON_BASE_MODEL, "hexie:block/custom_console/controls/button_black",
                        MotionAxis.PRESS_NORMAL, 0.0, 0.0, 0.032, 0.035, CustomConsoleConfig.ButtonColor.BLACK, false),

                // --- DMI Displays (auto-cutout always enabled by default) ---
                new ControlPartDef("dmi_grey", "CTCS2-200H DMI", CustomConsoleConfig.ControlKind.DMI,
                        DMI_SHELL_GREY, null,
                        MotionAxis.STATIC_DMI, 0.0, 0.0, 0.17, 0.15, null, false),
                new ControlPartDef("dmi_dark", "DMI (深色)", CustomConsoleConfig.ControlKind.DMI,
                        DMI_SHELL_DARK, null,
                        MotionAxis.STATIC_DMI, 0.0, 0.0, 0.17, 0.15, null, true)
        );
        CONTROL_PARTS = parts;
        Map<String, ControlPartDef> pMap = new LinkedHashMap<>();
        for (ControlPartDef p : parts) pMap.put(p.id(), p);
        PART_BY_ID = Collections.unmodifiableMap(pMap);

        List<String> models = new ArrayList<>();
        for (DeskStyleDef d : desks) {
            if (!d.customModel() && !d.modelPath().isEmpty() && !models.contains(d.modelPath())) {
                models.add(d.modelPath());
            }
        }
        for (SeatStyleDef s : seats) {
            if (!s.modelPath().isEmpty() && !models.contains(s.modelPath())) {
                models.add(s.modelPath());
            }
        }
        for (ControlPartDef p : parts) {
            if (p.baseModelPath() != null && !p.baseModelPath().isEmpty() && !models.contains(p.baseModelPath())) {
                models.add(p.baseModelPath());
            }
            if (p.movingModelPath() != null && !p.movingModelPath().isEmpty() && !models.contains(p.movingModelPath())) {
                models.add(p.movingModelPath());
            }
        }
        REQUIRED_MODELS = List.copyOf(models);
    }

    private CustomConsoleCatalog() {}

    public static List<DeskStyleDef> deskStyles() {
        return DESK_STYLES;
    }

    public static DeskStyleDef deskStyle(String id) {
        if (id == null) return DESK_BY_ID.get(DESK_GENERIC_NAVY);
        DeskStyleDef found = DESK_BY_ID.get(id);
        return found != null ? found : DESK_BY_ID.get(DESK_GENERIC_NAVY);
    }

    public static boolean isKnownDeskStyle(String id) {
        return id != null && DESK_BY_ID.containsKey(id);
    }

    public static List<SeatStyleDef> seatStyles() {
        return SEAT_STYLES;
    }

    public static SeatStyleDef seatStyle(String id) {
        if (id == null) return SEAT_BY_ID.get(SEAT_GENERIC_LOCO);
        SeatStyleDef found = SEAT_BY_ID.get(id);
        return found != null ? found : SEAT_BY_ID.get(SEAT_GENERIC_LOCO);
    }

    public static boolean isKnownSeatStyle(String id) {
        return id != null && SEAT_BY_ID.containsKey(id);
    }

    public static List<ControlPartDef> controlParts() {
        return CONTROL_PARTS;
    }

    public static List<ControlPartDef> controlPartsByKind(CustomConsoleConfig.ControlKind kind) {
        List<ControlPartDef> out = new ArrayList<>();
        for (ControlPartDef p : CONTROL_PARTS) {
            if (p.kind() == kind) out.add(p);
        }
        return out;
    }

    public static ControlPartDef controlPart(String id) {
        if (id == null) return PART_BY_ID.get("toggle_switch");
        ControlPartDef found = PART_BY_ID.get(id);
        return found != null ? found : PART_BY_ID.get("toggle_switch");
    }

    public static String buttonModelPath(CustomConsoleConfig.ButtonColor color) {
        CustomConsoleConfig.ButtonColor c = color != null ? color : CustomConsoleConfig.ButtonColor.RED;
        return "hexie:block/custom_console/controls/button_" + c.slug();
    }

    public static List<String> allRequiredModelPaths() {
        return REQUIRED_MODELS;
    }
}
