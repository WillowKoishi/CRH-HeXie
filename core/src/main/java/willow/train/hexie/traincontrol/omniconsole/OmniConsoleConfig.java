package willow.train.hexie.traincontrol.omniconsole;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.IntStream;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java immutable configuration SSOT for the Omni Console ({@code hexie:omni_console}).
 *
 * <p>Covers:
 * <ul>
 *   <li>Desk body style (built-in desk shell OR custom imported model mesh — handles do NOT use custom models);</li>
 *   <li>Arbitrary surface-placed controls anchored by exact raw-mesh hit {@code pos} + outward {@code normal}
 *       (zero pre-authored attachment surfaces);</li>
 *   <li>Console-wide exclusive output mode ({@link OutputMode#TRAIN} OR {@link OutputMode#REDSTONE}):
 *       each driving console operates strictly in ONE mode at a time;</li>
 *   <li>Unified handle &amp; toggle-switch system (2..17 notches, per-notch name, spring-return target,
 *       train actions in {@code TRAIN} mode, multi-bindings for Create Wireless Redstone &amp; 16 SableWire
 *       channels in {@code REDSTONE} mode, keyboard binds);</li>
 *   <li>Colored push buttons (editable name, 6 colors, {@code 按动} momentary / {@code 自锁} latching ONLY,
 *       keyboard bind, train action or redstone multi-bindings per console mode);</li>
 *   <li>DMI displays (always auto-cutout by default on both built-in and custom desks, no manual cutout knobs).</li>
 * </ul>
 */
public record OmniConsoleConfig(
        String deskStyleId,
        OutputMode consoleMode,
        CustomDeskMeshRef customDesk,
        List<PlacedControl> controls,
        List<PlacedSeat> seats,
        String consoleName
) {
    /** Convenience 3-arg constructor defaulting to {@link OutputMode#TRAIN}, zero seats, and default name. */
    public OmniConsoleConfig(String deskStyleId, CustomDeskMeshRef customDesk, List<PlacedControl> controls) {
        this(deskStyleId, OutputMode.TRAIN, customDesk, controls, List.of(), "");
    }

    /** Convenience 4-arg constructor defaulting to zero seats and default name. */
    public OmniConsoleConfig(String deskStyleId, OutputMode consoleMode, CustomDeskMeshRef customDesk,
                               List<PlacedControl> controls) {
        this(deskStyleId, consoleMode, customDesk, controls, List.of(), "");
    }

    /** Convenience 5-arg constructor defaulting to empty custom console name. */
    public OmniConsoleConfig(String deskStyleId, OutputMode consoleMode, CustomDeskMeshRef customDesk,
                               List<PlacedControl> controls, List<PlacedSeat> seats) {
        this(deskStyleId, consoleMode, customDesk, controls, seats, "");
    }

    public static final int MAX_CONSOLE_NAME_LENGTH = 48;

    public static final int MAX_SEATS = 4;
    /** Conservative broad phase for both world and carriage indices. Includes offsets, rotation and part size. */
    public static final double PICK_PADDING = 8.0;
    public static final int MIN_NOTCHES = 2;
    public static final int MAX_NOTCHES = 17;
    public static final int SABLE_CHANNEL_COUNT = 16;
    /** These identifiers are also stored in Drive-By-Wire saves. Keep them locale independent. */
    public static final List<String> SABLE_CHANNEL_NAMES = IntStream.rangeClosed(1, SABLE_CHANNEL_COUNT)
            .mapToObj(i -> String.format(Locale.ROOT, "CH-%02d", i))
            .toList();

    public enum ControlKind {
        HANDLE("操纵杆"),
        BUTTON("按钮"),
        DMI("DMI");

        private final String displayName;

        ControlKind(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    public enum OutputMode {
        TRAIN("列车输出"),
        REDSTONE("红石输出");

        private final String displayName;

        OutputMode(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    /** Strictly two button press modes: momentary (按动) and latching (自锁). */
    public enum ButtonPressMode {
        MOMENTARY("按动"),
        LATCH("自锁");

        private final String displayName;

        ButtonPressMode(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    public enum ButtonColor {
        RED("red", "红色按钮", 0xE2383E),
        GREEN("green", "绿色按钮", 0x38C65C),
        YELLOW("yellow", "黄色按钮", 0xF2C630),
        BLUE("blue", "蓝色按钮", 0x3886E8),
        WHITE("white", "白色按钮", 0xEEF0F4),
        BLACK("black", "黑色按钮", 0x30343C);

        private final String slug;
        private final String displayName;
        private final int rgb;

        ButtonColor(String slug, String displayName, int rgb) {
            this.slug = slug;
            this.displayName = displayName;
            this.rgb = rgb;
        }

        public String slug() { return slug; }
        public String displayName() { return displayName; }
        public int rgb() { return rgb; }

        public static ButtonColor fromSlug(String slug) {
            if (slug == null) return RED;
            String s = slug.toLowerCase(Locale.ROOT);
            for (ButtonColor c : values()) {
                if (c.slug.equals(s)) return c;
            }
            return RED;
        }
    }

    public enum TrainAction {
        NONE("无"),
        NEUTRAL("零位"),
        TRACTION("牵引"),
        SERVICE_BRAKE("常用制动"),
        EMERGENCY_BRAKE("紧急制动"),
        PARKING_BRAKE("停放制动"),
        DRIVE_HOLD("保持"),
        SPEED_INC("增速"),
        SPEED_DEC("减速"),
        REVERSER_FWD("前进"),
        REVERSER_OFF("中立"),
        REVERSER_REV("后退"),
        DIRECTION_TOGGLE("换向"),
        MODE_AUTO("自动模式"),
        MODE_MANUAL("手动模式"),
        MODE_AUTO_TOGGLE("自动/手动"),
        DOOR_LEFT("左车门"),
        DOOR_RIGHT("右车门"),
        HORN_HIGH("高音鸣笛"),
        HORN_LOW("低音鸣笛"),
        HEADLIGHT_ON("前照灯开"),
        HEADLIGHT_OFF("前照灯关"),
        HEADLIGHT_TOGGLE("前照灯"),
        WIPER_ON("雨刷开"),
        WIPER_OFF("雨刷关"),
        WIPER_TOGGLE("雨刷"),
        PANTOGRAPH_UP("升弓"),
        PANTOGRAPH_DOWN("降弓"),
        PANTOGRAPH_TOGGLE("受电弓"),
        COUPLER_COVER_OPEN("开闭机构开"),
        COUPLER_COVER_CLOSE("开闭机构关"),
        COUPLER_COVER_TOGGLE("开闭机构");

        private final String displayName;

        TrainAction(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() { return displayName; }

        public boolean usesAnalogParam() {
            return this == TRACTION || this == SERVICE_BRAKE;
        }

        /** Both handles and buttons support ALL train outputs uniformly. */
        public static List<TrainAction> allActions() {
            return List.of(values());
        }
    }

    /** Multi-binding redstone target (Create Wireless Redstone OR SableWire 1..16 cable channel). */
    public sealed interface RedstoneBinding permits CreateLinkBinding, SableChannelBinding {
        int strength();
    }

    public record CreateLinkBinding(
            String freqItem1,
            String freqItem2,
            int strength
    ) implements RedstoneBinding {
        public CreateLinkBinding {
            freqItem1 = normalizeItemId(freqItem1);
            freqItem2 = normalizeItemId(freqItem2);
            strength = MathClamp.clamp(strength, 0, 15);
        }

        private static String normalizeItemId(String id) {
            if (id == null) return "";
            String s = id.trim();
            return s.length() > 128 ? s.substring(0, 128) : s;
        }
    }

    public record SableChannelBinding(
            int channel,
            int strength
    ) implements RedstoneBinding {
        public SableChannelBinding {
            channel = MathClamp.clamp(channel, 1, SABLE_CHANNEL_COUNT);
            strength = MathClamp.clamp(strength, 0, 15);
        }

        public String channelName() {
            return SABLE_CHANNEL_NAMES.get(channel - 1);
        }
    }

    public record NotchSpec(
            String name,
            TrainAction action,
            double param,
            int returnTo,
            List<RedstoneBinding> bindings
    ) {
        public NotchSpec {
            name = clampText(name, 32, "");
            action = action != null ? action : TrainAction.NONE;
            param = Double.isFinite(param) ? MathClamp.clamp(param, 0.0, 1.0) : 0.0;
            returnTo = Math.max(-1, returnTo);
            bindings = cleanBindings(bindings);
        }

        public NotchSpec withName(String next) {
            return new NotchSpec(next, action, param, returnTo, bindings);
        }

        public NotchSpec withAction(TrainAction next, double nextParam) {
            return new NotchSpec(name, next, nextParam, returnTo, bindings);
        }

        public NotchSpec withReturnTo(int nextReturnTo) {
            return new NotchSpec(name, action, param, nextReturnTo, bindings);
        }

        public NotchSpec withBindings(List<RedstoneBinding> nextBindings) {
            return new NotchSpec(name, action, param, returnTo, nextBindings);
        }
    }

    /** Content-addressed custom desk mesh reference (ONLY desk bodies support custom models). */
    public record CustomDeskMeshRef(
            String meshHash,
            List<String> textureHashes,
            double scale,
            double offsetX,
            double offsetY,
            double offsetZ,
            double yawDeg
    ) {
        public CustomDeskMeshRef {
            meshHash = meshHash == null ? "" : meshHash.trim().toLowerCase(Locale.ROOT);
            if (textureHashes == null || textureHashes.isEmpty()) {
                textureHashes = List.of();
            } else {
                List<String> cleaned = new ArrayList<>();
                for (String h : textureHashes) {
                    if (h != null && !h.isBlank()) {
                        cleaned.add(h.trim().toLowerCase(Locale.ROOT));
                    }
                }
                textureHashes = List.copyOf(cleaned);
            }
            scale = Double.isFinite(scale) ? MathClamp.clamp(scale, 0.1, 4.0) : 1.0;
            offsetX = Double.isFinite(offsetX) ? MathClamp.clamp(offsetX, -4.0, 4.0) : 0.0;
            offsetY = Double.isFinite(offsetY) ? MathClamp.clamp(offsetY, -2.0, 4.0) : 0.0;
            offsetZ = Double.isFinite(offsetZ) ? MathClamp.clamp(offsetZ, -4.0, 4.0) : 0.0;
            yawDeg = Double.isFinite(yawDeg) ? wrapDeg(yawDeg) : 0.0;
        }

        public boolean isValid() {
            return AssetHash.isValidHex(meshHash);
        }

        public Set<AssetHash> referencedAssets() {
            Set<AssetHash> out = new LinkedHashSet<>();
            if (AssetHash.isValidHex(meshHash)) out.add(new AssetHash(meshHash));
            for (String h : textureHashes) {
                if (AssetHash.isValidHex(h)) out.add(new AssetHash(h));
            }
            return out;
        }
    }

    public record PlacedControl(
            String uid,
            String partId,
            ControlKind kind,
            String name,
            Vec pos,
            Vec normal,
            double rotDeg,
            double scale,
            OutputMode outputMode,
            // Handle / Toggle Switch fields
            List<NotchSpec> notches,
            int defaultNotch,
            int keyUpCode,
            int keyDownCode,
            // Button fields
            ButtonColor buttonColor,
            ButtonPressMode pressMode,
            TrainAction buttonAction,
            double buttonParam,
            List<RedstoneBinding> buttonBindings,
            int keyCode,
            // DMI fields (cutout is ALWAYS automatic, no toggle/depth/margin fields)
            boolean darkShell,
            String dmiSystem
    ) {
        /** Backward-compatible 20-arg constructor defaulting {@code buttonParam} to {@code 1.0}. */
        public PlacedControl(
                String uid, String partId, ControlKind kind, String name,
                Vec pos, Vec normal, double rotDeg, double scale, OutputMode outputMode,
                List<NotchSpec> notches, int defaultNotch, int keyUpCode, int keyDownCode,
                ButtonColor buttonColor, ButtonPressMode pressMode, TrainAction buttonAction,
                List<RedstoneBinding> buttonBindings, int keyCode,
                boolean darkShell, String dmiSystem) {
            this(uid, partId, kind, name, pos, normal, rotDeg, scale, outputMode,
                    notches, defaultNotch, keyUpCode, keyDownCode,
                    buttonColor, pressMode, buttonAction, 1.0, buttonBindings, keyCode,
                    darkShell, dmiSystem);
        }

        public PlacedControl {
            uid = clampText(uid, 48, "ctrl_0");
            partId = clampText(partId, 64, "toggle_switch");
            kind = kind != null ? kind : ControlKind.HANDLE;
            name = clampText(name, 32, "");
            pos = sanitizeVec(pos, new Vec(0.5, 1.0, 0.5));
            normal = sanitizeUnitNormal(normal);
            rotDeg = Double.isFinite(rotDeg) ? wrapDeg(rotDeg) : 0.0;
            scale = Double.isFinite(scale) ? MathClamp.clamp(scale, 0.25, 2.5) : 1.0;
            outputMode = outputMode != null ? outputMode : OutputMode.TRAIN;

            if (kind == ControlKind.HANDLE) {
                List<NotchSpec> src = (notches == null || notches.size() < MIN_NOTCHES)
                        ? defaultNotchesForPart(partId)
                        : notches;
                int count = MathClamp.clamp(src.size(), MIN_NOTCHES, MAX_NOTCHES);
                List<NotchSpec> normalized = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    NotchSpec ns = src.get(i);
                    int ret = ns.returnTo() >= count ? -1 : ns.returnTo();
                    normalized.add(ret == ns.returnTo() ? ns : ns.withReturnTo(ret));
                }
                notches = List.copyOf(normalized);
                defaultNotch = MathClamp.clamp(defaultNotch, 0, notches.size() - 1);
            } else {
                notches = List.of();
                defaultNotch = 0;
            }
            keyUpCode = Math.max(0, keyUpCode);
            keyDownCode = Math.max(0, keyDownCode);
            buttonColor = buttonColor != null ? buttonColor : ButtonColor.RED;
            pressMode = pressMode != null ? pressMode : ButtonPressMode.MOMENTARY;
            buttonAction = buttonAction != null ? buttonAction : TrainAction.NONE;
            buttonParam = Double.isFinite(buttonParam) ? MathClamp.clamp(buttonParam, 0.0, 1.0) : 1.0;
            buttonBindings = cleanBindings(buttonBindings);
            keyCode = Math.max(0, keyCode);
            dmiSystem = clampText(dmiSystem, 32, "ctcs2_200h");
        }

        public PlacedControl withPose(Vec nextPos, Vec nextNormal, double nextRotDeg, double nextScale) {
            return new PlacedControl(uid, partId, kind, name, nextPos, nextNormal, nextRotDeg, nextScale,
                    outputMode, notches, defaultNotch, keyUpCode, keyDownCode,
                    buttonColor, pressMode, buttonAction, buttonParam, buttonBindings, keyCode, darkShell, dmiSystem);
        }

        public PlacedControl withName(String nextName) {
            return new PlacedControl(uid, partId, kind, nextName, pos, normal, rotDeg, scale,
                    outputMode, notches, defaultNotch, keyUpCode, keyDownCode,
                    buttonColor, pressMode, buttonAction, buttonParam, buttonBindings, keyCode, darkShell, dmiSystem);
        }

        public PlacedControl withOutputMode(OutputMode nextMode) {
            return new PlacedControl(uid, partId, kind, name, pos, normal, rotDeg, scale,
                    nextMode, notches, defaultNotch, keyUpCode, keyDownCode,
                    buttonColor, pressMode, buttonAction, buttonParam, buttonBindings, keyCode, darkShell, dmiSystem);
        }

        public PlacedControl withNotches(List<NotchSpec> nextNotches, int nextDefaultNotch) {
            return new PlacedControl(uid, partId, kind, name, pos, normal, rotDeg, scale,
                    outputMode, nextNotches, nextDefaultNotch, keyUpCode, keyDownCode,
                    buttonColor, pressMode, buttonAction, buttonParam, buttonBindings, keyCode, darkShell, dmiSystem);
        }

        public PlacedControl withHandleKeys(int nextUp, int nextDown) {
            return new PlacedControl(uid, partId, kind, name, pos, normal, rotDeg, scale,
                    outputMode, notches, defaultNotch, nextUp, nextDown,
                    buttonColor, pressMode, buttonAction, buttonParam, buttonBindings, keyCode, darkShell, dmiSystem);
        }

        public PlacedControl withButtonProps(ButtonColor color, ButtonPressMode mode, TrainAction action,
                                             List<RedstoneBinding> bindings, int nextKey) {
            String nextPart = kind == ControlKind.BUTTON ? "button_" + color.slug() : partId;
            return new PlacedControl(uid, nextPart, kind, name, pos, normal, rotDeg, scale,
                    outputMode, notches, defaultNotch, keyUpCode, keyDownCode,
                    color, mode, action, buttonParam, bindings, nextKey, darkShell, dmiSystem);
        }

        public PlacedControl withButtonParam(double nextParam) {
            return new PlacedControl(uid, partId, kind, name, pos, normal, rotDeg, scale,
                    outputMode, notches, defaultNotch, keyUpCode, keyDownCode,
                    buttonColor, pressMode, buttonAction, nextParam, buttonBindings, keyCode, darkShell, dmiSystem);
        }

        public PlacedControl withDmiProps(boolean nextDarkShell, String nextSystem) {
            String nextPart = nextDarkShell ? "dmi_dark" : "dmi_grey";
            return new PlacedControl(uid, nextPart, kind, name, pos, normal, rotDeg, scale,
                    outputMode, notches, defaultNotch, keyUpCode, keyDownCode,
                    buttonColor, pressMode, buttonAction, buttonParam, buttonBindings, keyCode, nextDarkShell, nextSystem);
        }
    }

    /** Placed driver seat in NORTH-local console space with configurable style, pose, yaw, and eye height. */
    public record PlacedSeat(
            String uid,
            String seatStyleId,
            Vec pos,
            double yawDeg,
            double eyeHeight
    ) {
        public PlacedSeat {
            uid = clampText(uid, 48, "seat_0");
            seatStyleId = OmniConsoleCatalog.isKnownSeatStyle(seatStyleId)
                    ? seatStyleId
                    : OmniConsoleCatalog.SEAT_GENERIC_LOCO;
            pos = sanitizeVec(pos, new Vec(0.5, 0.0, 1.45));
            yawDeg = Double.isFinite(yawDeg) ? wrapDeg(yawDeg) : 0.0;
            eyeHeight = Double.isFinite(eyeHeight) ? MathClamp.clamp(eyeHeight, 1.0, 2.5) : 1.75;
        }

        public PlacedSeat withStyle(String nextStyleId) {
            return new PlacedSeat(uid, nextStyleId, pos, yawDeg, eyeHeight);
        }

        public PlacedSeat withPose(Vec nextPos, double nextYawDeg) {
            return new PlacedSeat(uid, seatStyleId, nextPos, nextYawDeg, eyeHeight);
        }

        public PlacedSeat withEyeHeight(double nextEyeHeight) {
            return new PlacedSeat(uid, seatStyleId, pos, yawDeg, nextEyeHeight);
        }
    }

    /** Authentic per-handle behavior presets sourced directly from HeXie's existing CRH1A &amp; CRH2A cabs. */
    public enum HandlePreset {
        CRH1A_MASTER("CRH1A 主控手柄 (17档定速回弹)", "主控手柄"),
        CRH2A_POWER("CRH2A 牵引手柄 (11档)", "牵引手柄"),
        CRH2A_BRAKE("CRH2A 制动手柄 (10档)", "制动手柄"),
        CRH2A_REVERSER("CRH2A 换向手柄 (3档)", "换向手柄");

        private final String displayName;
        private final String controlName;

        HandlePreset(String displayName, String controlName) {
            this.displayName = displayName;
            this.controlName = controlName;
        }

        public String displayName() { return displayName; }
        public String controlName() { return controlName; }

        public List<NotchSpec> notches() {
            return switch (this) {
                case CRH1A_MASTER -> List.of(
                        new NotchSpec("紧急", TrainAction.EMERGENCY_BRAKE, 1.0, -1, List.of()),
                        new NotchSpec("最大常用", TrainAction.SERVICE_BRAKE, 1.0, -1, List.of()),
                        new NotchSpec("B7", TrainAction.SERVICE_BRAKE, 7.0 / 8.0, -1, List.of()),
                        new NotchSpec("B6", TrainAction.SERVICE_BRAKE, 6.0 / 8.0, -1, List.of()),
                        new NotchSpec("B5", TrainAction.SERVICE_BRAKE, 5.0 / 8.0, -1, List.of()),
                        new NotchSpec("B4", TrainAction.SERVICE_BRAKE, 4.0 / 8.0, -1, List.of()),
                        new NotchSpec("B3", TrainAction.SERVICE_BRAKE, 3.0 / 8.0, -1, List.of()),
                        new NotchSpec("B2", TrainAction.SERVICE_BRAKE, 2.0 / 8.0, -1, List.of()),
                        new NotchSpec("B1", TrainAction.SERVICE_BRAKE, 1.0 / 8.0, -1, List.of()),
                        new NotchSpec("零位", TrainAction.NEUTRAL, 0.0, -1, List.of()),
                        new NotchSpec("减速3", TrainAction.SPEED_DEC, 1.0, 13, List.of()),
                        new NotchSpec("减速2", TrainAction.SPEED_DEC, 2.0 / 3.0, 13, List.of()),
                        new NotchSpec("减速1", TrainAction.SPEED_DEC, 1.0 / 3.0, 13, List.of()),
                        new NotchSpec("驱动", TrainAction.DRIVE_HOLD, 0.0, -1, List.of()),
                        new NotchSpec("加速1", TrainAction.SPEED_INC, 1.0 / 3.0, 13, List.of()),
                        new NotchSpec("加速2", TrainAction.SPEED_INC, 2.0 / 3.0, 13, List.of()),
                        new NotchSpec("加速3", TrainAction.SPEED_INC, 1.0, 13, List.of())
                );
                // Authentic CRH2A traction handle: 切 at TOP (index 10, pushed forward -35°),
                // pull DOWN toward driver to increase traction P1..P10 (index 0, pulled back +30°)!
                case CRH2A_POWER -> List.of(
                        new NotchSpec("P10", TrainAction.TRACTION, 1.0, -1, List.of()),
                        new NotchSpec("P9", TrainAction.TRACTION, 0.9, -1, List.of()),
                        new NotchSpec("P8", TrainAction.TRACTION, 0.8, -1, List.of()),
                        new NotchSpec("P7", TrainAction.TRACTION, 0.7, -1, List.of()),
                        new NotchSpec("P6", TrainAction.TRACTION, 0.6, -1, List.of()),
                        new NotchSpec("P5", TrainAction.TRACTION, 0.5, -1, List.of()),
                        new NotchSpec("P4", TrainAction.TRACTION, 0.4, -1, List.of()),
                        new NotchSpec("P3", TrainAction.TRACTION, 0.3, -1, List.of()),
                        new NotchSpec("P2", TrainAction.TRACTION, 0.2, -1, List.of()),
                        new NotchSpec("P1", TrainAction.TRACTION, 0.1, -1, List.of()),
                        new NotchSpec("切", TrainAction.NEUTRAL, 0.0, -1, List.of())
                );
                case CRH2A_BRAKE -> List.of(
                        new NotchSpec("运转", TrainAction.NEUTRAL, 0.0, -1, List.of()),
                        new NotchSpec("B1", TrainAction.SERVICE_BRAKE, 1.0 / 7.0, -1, List.of()),
                        new NotchSpec("B2", TrainAction.SERVICE_BRAKE, 2.0 / 7.0, -1, List.of()),
                        new NotchSpec("B3", TrainAction.SERVICE_BRAKE, 3.0 / 7.0, -1, List.of()),
                        new NotchSpec("B4", TrainAction.SERVICE_BRAKE, 4.0 / 7.0, -1, List.of()),
                        new NotchSpec("B5", TrainAction.SERVICE_BRAKE, 5.0 / 7.0, -1, List.of()),
                        new NotchSpec("B6", TrainAction.SERVICE_BRAKE, 6.0 / 7.0, -1, List.of()),
                        new NotchSpec("B7", TrainAction.SERVICE_BRAKE, 1.0, -1, List.of()),
                        new NotchSpec("快速", TrainAction.EMERGENCY_BRAKE, 1.0, -1, List.of()),
                        new NotchSpec("拔取", TrainAction.EMERGENCY_BRAKE, 1.0, -1, List.of())
                );
                case CRH2A_REVERSER -> List.of(
                        new NotchSpec("后退", TrainAction.REVERSER_REV, 1.0, -1, List.of()),
                        new NotchSpec("切", TrainAction.REVERSER_OFF, 0.0, -1, List.of()),
                        new NotchSpec("前进", TrainAction.REVERSER_FWD, 1.0, -1, List.of())
                );
            };
        }

        public int defaultNotch() {
            return switch (this) {
                case CRH1A_MASTER -> 9;
                case CRH2A_POWER -> 10;
                case CRH2A_REVERSER -> 1;
                default -> 0;
            };
        }

        public PlacedControl applyTo(PlacedControl ctrl) {
            if (ctrl == null || ctrl.kind() != ControlKind.HANDLE) return ctrl;
            return ctrl.withName(controlName).withNotches(notches(), defaultNotch());
        }
    }

    /** Authentic per-button presets sourced directly from HeXie's existing CRH1A cab buttons. */
    public enum ButtonPreset {
        CRH1A_DIRECTION("CRH1A 换向按钮", "换向", ButtonPressMode.MOMENTARY, TrainAction.DIRECTION_TOGGLE),
        CRH1A_DOOR_LEFT("CRH1A 左门按钮", "左车门", ButtonPressMode.MOMENTARY, TrainAction.DOOR_LEFT),
        CRH1A_DOOR_RIGHT("CRH1A 右门按钮", "右车门", ButtonPressMode.MOMENTARY, TrainAction.DOOR_RIGHT);

        private final String displayName;
        private final String controlName;
        private final ButtonPressMode pressMode;
        private final TrainAction action;

        ButtonPreset(String displayName, String controlName, ButtonPressMode pressMode, TrainAction action) {
            this.displayName = displayName;
            this.controlName = controlName;
            this.pressMode = pressMode;
            this.action = action;
        }

        public String displayName() { return displayName; }
        public String controlName() { return controlName; }
        public ButtonPressMode pressMode() { return pressMode; }
        public TrainAction action() { return action; }

        public PlacedControl applyTo(PlacedControl ctrl) {
            if (ctrl == null || ctrl.kind() != ControlKind.BUTTON) return ctrl;
            return ctrl.withName(controlName).withButtonProps(
                    ctrl.buttonColor(), pressMode, action, ctrl.buttonBindings(), ctrl.keyCode());
        }
    }

    public OmniConsoleConfig {
        deskStyleId = OmniConsoleCatalog.isKnownDeskStyle(deskStyleId)
                ? deskStyleId
                : OmniConsoleCatalog.DESK_GENERIC_NAVY;
        consoleMode = consoleMode != null ? consoleMode : OutputMode.TRAIN;
        if (!OmniConsoleCatalog.DESK_CUSTOM_MODEL.equals(deskStyleId)) {
            customDesk = null;
        }
        if (controls == null || controls.isEmpty()) {
            controls = List.of();
        } else {
            List<PlacedControl> copy = new ArrayList<>(controls.size());
            Set<String> seen = new LinkedHashSet<>();
            for (int i = 0; i < controls.size(); i++) {
                PlacedControl c = controls.get(i);
                if (c == null) continue;
                String uid = c.uid();
                if (!seen.add(uid)) {
                    uid = uid + "_" + i;
                    seen.add(uid);
                    c = new PlacedControl(uid, c.partId(), c.kind(), c.name(), c.pos(), c.normal(),
                            c.rotDeg(), c.scale(), c.outputMode(), c.notches(), c.defaultNotch(),
                            c.keyUpCode(), c.keyDownCode(), c.buttonColor(), c.pressMode(),
                            c.buttonAction(), c.buttonParam(), c.buttonBindings(), c.keyCode(), c.darkShell(), c.dmiSystem());
                }
                copy.add(c);
            }
            controls = List.copyOf(copy);
        }
        if (seats == null || seats.isEmpty()) {
            seats = List.of();
        } else {
            int limit = Math.min(seats.size(), MAX_SEATS);
            List<PlacedSeat> copy = new ArrayList<>(limit);
            Set<String> seen = new LinkedHashSet<>();
            for (int i = 0; i < limit; i++) {
                PlacedSeat s = seats.get(i);
                if (s == null) continue;
                String uid = s.uid();
                if (!seen.add(uid)) {
                    uid = uid + "_" + i;
                    seen.add(uid);
                    s = new PlacedSeat(uid, s.seatStyleId(), s.pos(), s.yawDeg(), s.eyeHeight());
                }
                copy.add(s);
            }
            seats = List.copyOf(copy);
        }
        consoleName = clampText(consoleName, MAX_CONSOLE_NAME_LENGTH, "");
    }

    public String displayName() {
        return !consoleName.isEmpty() ? consoleName : OmniConsoleCatalog.deskStyle(deskStyleId).displayName();
    }

    public boolean hasCustomModel() {
        return OmniConsoleCatalog.DESK_CUSTOM_MODEL.equals(deskStyleId) || customDesk != null;
    }

    public Set<AssetHash> referencedAssets() {
        return customDesk != null ? customDesk.referencedAssets() : Set.of();
    }

    public boolean hasDmi() {
        for (PlacedControl c : controls) {
            if (c.kind() == ControlKind.DMI) return true;
        }
        return false;
    }

    public PlacedControl findControl(String uid) {
        if (uid == null) return null;
        for (PlacedControl c : controls) {
            if (uid.equals(c.uid())) return c;
        }
        return null;
    }

    public PlacedSeat findSeat(String uid) {
        if (uid == null) return null;
        for (PlacedSeat s : seats) {
            if (uid.equals(s.uid())) return s;
        }
        return null;
    }

    public int seatIndex(String uid) {
        if (uid == null) return -1;
        for (int i = 0; i < seats.size(); i++) {
            if (uid.equals(seats.get(i).uid())) return i;
        }
        return -1;
    }

    public boolean isTrainMode() {
        return consoleMode == OutputMode.TRAIN;
    }

    public boolean isRedstoneMode() {
        return consoleMode == OutputMode.REDSTONE;
    }

    public OmniConsoleConfig withConsoleName(String nextName) {
        return new OmniConsoleConfig(deskStyleId, consoleMode, customDesk, controls, seats, nextName);
    }

    public OmniConsoleConfig withConsoleMode(OutputMode nextMode) {
        return new OmniConsoleConfig(deskStyleId, nextMode, customDesk, controls, seats, consoleName);
    }

    public OmniConsoleConfig withDeskStyle(String nextDeskStyleId, CustomDeskMeshRef nextCustomDesk) {
        return new OmniConsoleConfig(nextDeskStyleId, consoleMode, nextCustomDesk, controls, seats, consoleName);
    }

    public OmniConsoleConfig withControls(List<PlacedControl> nextControls) {
        return new OmniConsoleConfig(deskStyleId, consoleMode, customDesk, nextControls, seats, consoleName);
    }

    public OmniConsoleConfig withSeats(List<PlacedSeat> nextSeats) {
        return new OmniConsoleConfig(deskStyleId, consoleMode, customDesk, controls, nextSeats, consoleName);
    }

    public OmniConsoleConfig replaceSeat(PlacedSeat updated) {
        Objects.requireNonNull(updated, "updated");
        List<PlacedSeat> next = new ArrayList<>(seats.size() + 1);
        boolean replaced = false;
        for (PlacedSeat s : seats) {
            if (s.uid().equals(updated.uid())) {
                next.add(updated);
                replaced = true;
            } else {
                next.add(s);
            }
        }
        if (!replaced) next.add(updated);
        return new OmniConsoleConfig(deskStyleId, consoleMode, customDesk, controls, next, consoleName);
    }

    public OmniConsoleConfig removeSeat(String uid) {
        List<PlacedSeat> next = new ArrayList<>(seats.size());
        for (PlacedSeat s : seats) {
            if (!s.uid().equals(uid)) next.add(s);
        }
        return new OmniConsoleConfig(deskStyleId, consoleMode, customDesk, controls, next, consoleName);
    }

    public OmniConsoleConfig replaceControl(PlacedControl updated) {
        Objects.requireNonNull(updated, "updated");
        List<PlacedControl> next = new ArrayList<>(controls.size());
        boolean replaced = false;
        for (PlacedControl c : controls) {
            if (c.uid().equals(updated.uid())) {
                next.add(updated);
                replaced = true;
            } else {
                next.add(c);
            }
        }
        if (!replaced) next.add(updated);
        return new OmniConsoleConfig(deskStyleId, consoleMode, customDesk, next, seats, consoleName);
    }

    public OmniConsoleConfig removeControl(String uid) {
        List<PlacedControl> next = new ArrayList<>(controls.size());
        for (PlacedControl c : controls) {
            if (!c.uid().equals(uid)) next.add(c);
        }
        return new OmniConsoleConfig(deskStyleId, consoleMode, customDesk, next, seats, consoleName);
    }

    /** Default console placed in the world: clean bare Generic Loco Console A (Navy) with zero controls and zero seats. */
    public static final OmniConsoleConfig DEFAULT = new OmniConsoleConfig(
            OmniConsoleCatalog.DESK_GENERIC_NAVY,
            OutputMode.TRAIN,
            null,
            List.of(),
            List.of()
    );

    public static PlacedSeat createDefaultSeat(String uid, String seatStyleId, Vec pos) {
        OmniConsoleCatalog.SeatStyleDef def = OmniConsoleCatalog.seatStyle(seatStyleId);
        return new PlacedSeat(uid, def.id(), pos != null ? pos : new Vec(0.5, 0.0, 1.45), 0.0, def.defaultEyeHeight());
    }

    public static PlacedControl createDefaultControl(String uid, String partId, Vec pos, Vec normal) {
        OmniConsoleCatalog.ControlPartDef def = OmniConsoleCatalog.controlPart(partId);
        return switch (def.kind()) {
            case HANDLE -> {
                List<NotchSpec> notches = defaultNotchesForPart(def.id());
                int defIdx = defaultNotchIndexForPart(def.id(), notches.size());
                yield new PlacedControl(
                        uid, def.id(), ControlKind.HANDLE, def.displayName(),
                        pos, normal, 0.0, 1.0, OutputMode.TRAIN,
                        notches, defIdx, 0, 0,
                        ButtonColor.RED, ButtonPressMode.MOMENTARY, TrainAction.NONE, List.of(), 0,
                        false, "ctcs2_200h");
            }
            case BUTTON -> new PlacedControl(
                    uid, def.id(), ControlKind.BUTTON, def.displayName(),
                    pos, normal, 0.0, 1.0, OutputMode.TRAIN,
                    List.of(), 0, 0, 0,
                    def.defaultButtonColor() != null ? def.defaultButtonColor() : ButtonColor.RED,
                    ButtonPressMode.MOMENTARY, TrainAction.HORN_HIGH, List.of(), 0,
                    false, "ctcs2_200h");
            case DMI -> new PlacedControl(
                    uid, def.id(), ControlKind.DMI, def.displayName(),
                    pos, normal, 0.0, 1.0, OutputMode.TRAIN,
                    List.of(), 0, 0, 0,
                    ButtonColor.RED, ButtonPressMode.MOMENTARY, TrainAction.NONE, List.of(), 0,
                    def.darkDmiShell(), "ctcs2_200h");
        };
    }

    public static List<NotchSpec> defaultNotchesForPart(String partId) {
        if ("crh1a_master".equals(partId)) {
            return HandlePreset.CRH1A_MASTER.notches();
        }
        if ("crh2a_power".equals(partId)) {
            return HandlePreset.CRH2A_POWER.notches();
        }
        if ("crh2a_brake".equals(partId)) {
            return HandlePreset.CRH2A_BRAKE.notches();
        }
        if ("crh2a_reverser".equals(partId)) {
            return HandlePreset.CRH2A_REVERSER.notches();
        }
        if ("toggle_switch".equals(partId)) {
            return List.of(
                    new NotchSpec("关", TrainAction.HEADLIGHT_OFF, 0.0, -1, List.of()),
                    new NotchSpec("开", TrainAction.HEADLIGHT_ON, 1.0, -1, List.of())
            );
        }
        if ("loco_reverser".equals(partId)) {
            return List.of(
                    new NotchSpec("后退", TrainAction.REVERSER_REV, 1.0, -1, List.of()),
                    new NotchSpec("零位", TrainAction.REVERSER_OFF, 0.0, -1, List.of()),
                    new NotchSpec("前进", TrainAction.REVERSER_FWD, 1.0, -1, List.of())
            );
        }
        if ("large_brake".equals(partId)) {
            return List.of(
                    new NotchSpec("运转", TrainAction.NEUTRAL, 0.0, -1, List.of()),
                    new NotchSpec("初制动", TrainAction.SERVICE_BRAKE, 0.25, -1, List.of()),
                    new NotchSpec("常用2", TrainAction.SERVICE_BRAKE, 0.50, -1, List.of()),
                    new NotchSpec("常用3", TrainAction.SERVICE_BRAKE, 0.75, -1, List.of()),
                    new NotchSpec("全制动", TrainAction.SERVICE_BRAKE, 1.0, -1, List.of()),
                    new NotchSpec("紧急", TrainAction.EMERGENCY_BRAKE, 1.0, -1, List.of())
            );
        }
        if ("small_brake".equals(partId)) {
            return List.of(
                    new NotchSpec("缓解", TrainAction.NEUTRAL, 0.0, -1, List.of()),
                    new NotchSpec("运转", TrainAction.NEUTRAL, 0.0, -1, List.of()),
                    new NotchSpec("制动", TrainAction.SERVICE_BRAKE, 0.5, -1, List.of()),
                    new NotchSpec("全制", TrainAction.SERVICE_BRAKE, 1.0, -1, List.of())
            );
        }
        // Default traction / handwheel: 0..5
        return List.of(
                new NotchSpec("0", TrainAction.NEUTRAL, 0.0, -1, List.of()),
                new NotchSpec("1", TrainAction.TRACTION, 0.2, -1, List.of()),
                new NotchSpec("2", TrainAction.TRACTION, 0.4, -1, List.of()),
                new NotchSpec("3", TrainAction.TRACTION, 0.6, -1, List.of()),
                new NotchSpec("4", TrainAction.TRACTION, 0.8, -1, List.of()),
                new NotchSpec("5", TrainAction.TRACTION, 1.0, -1, List.of())
        );
    }

    private static int defaultNotchIndexForPart(String partId, int count) {
        if ("loco_reverser".equals(partId) || "crh2a_reverser".equals(partId)) return 1;
        if ("crh2a_power".equals(partId)) return Math.max(0, count - 1);
        if ("crh1a_master".equals(partId)) return Math.min(HandlePreset.CRH1A_MASTER.defaultNotch(), count - 1);
        return 0;
    }

    private static List<RedstoneBinding> cleanBindings(List<RedstoneBinding> bindings) {
        if (bindings == null || bindings.isEmpty()) return List.of();
        List<RedstoneBinding> out = new ArrayList<>(bindings.size());
        for (RedstoneBinding b : bindings) {
            if (b != null) out.add(b);
        }
        return List.copyOf(out);
    }

    private static String clampText(String s, int maxLen, String fallback) {
        if (s == null) return fallback;
        String trimmed = s.trim();
        return trimmed.length() > maxLen ? trimmed.substring(0, maxLen) : trimmed;
    }

    private static Vec sanitizeVec(Vec v, Vec fallback) {
        if (v == null || !Double.isFinite(v.x()) || !Double.isFinite(v.y()) || !Double.isFinite(v.z())) {
            return fallback;
        }
        return new Vec(
                MathClamp.clamp(v.x(), -6.0, 6.0),
                MathClamp.clamp(v.y(), -2.0, 6.0),
                MathClamp.clamp(v.z(), -6.0, 6.0));
    }

    private static Vec sanitizeUnitNormal(Vec n) {
        if (n == null || !Double.isFinite(n.x()) || !Double.isFinite(n.y()) || !Double.isFinite(n.z())) {
            return new Vec(0, 1, 0);
        }
        double len = n.length();
        if (len < 1e-6) return new Vec(0, 1, 0);
        return new Vec(n.x() / len, n.y() / len, n.z() / len);
    }

    private static double wrapDeg(double deg) {
        double r = deg % 360.0;
        if (r > 180.0) r -= 360.0;
        if (r <= -180.0) r += 360.0;
        return r;
    }
}
