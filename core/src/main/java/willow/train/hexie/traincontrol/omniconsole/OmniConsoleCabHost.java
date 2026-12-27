package willow.train.hexie.traincontrol.omniconsole;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlInputLayout;
import willow.train.hexie.base.picking.ControlInputLayout.Action;
import willow.train.hexie.base.picking.ControlInputLayout.Binding;
import willow.train.hexie.base.picking.ControlInputLayout.Device;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.OmniConsoleCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.traincontrol.cab.CabControlHost;
import willow.train.hexie.traincontrol.cab.CabControlLayouts;
import willow.train.hexie.traincontrol.cab.CabNeutralPositions;
import willow.train.hexie.traincontrol.cab.CabTrainControl;
import willow.train.hexie.traincontrol.cab.CabTrainRequest;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.Crh1CabControls;
import willow.train.hexie.traincontrol.cab.TrainControl;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2Panel;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog.ControlPartDef;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog.MotionAxis;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig.*;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshLibrary.DeskTriangle;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshRaycaster.SurfaceFrame;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleRuntime.TrainOutputSnapshot;

/**
 * Pure-Java {@link CabControlHost} adapter plugging {@code hexie:omni_console} directly into
 * HeXie's existing driving console engine ({@code ControlSurface}, {@code CabTrainControl},
 * {@code CabControlLayouts}, {@code CabServerSessionManager}, {@code CabCaptureController},
 * {@code SurfaceHandleDrag}, {@code SurfaceControlCaption}, and {@code Ctcs2Panel}).
 *
 * <p>Zero duplicate interaction, sync, or output pipelines: every handle drag, button click, spring-return
 * release, custom keyboard binding, mounted DMI screen button, static bench state, and moving carriage
 * multi-cab synchronization reuses HeXie's existing driving console infrastructure verbatim.</p>
 */
public final class OmniConsoleCabHost implements CabControlHost {
    public static final String BLOCK_PATH = "omni_console";
    public static final String LEGACY_BLOCK_PATH = "custom_driving_console";
    public static final OmniConsoleCabHost INSTANCE = new OmniConsoleCabHost();

    public static boolean isOmniConsolePath(String path) {
        return BLOCK_PATH.equals(path) || LEGACY_BLOCK_PATH.equals(path);
    }

    public static boolean isOmniConsole(willow.train.hexie.base.space.BlockId id) {
        return id != null && "hexie".equals(id.namespace()) && isOmniConsolePath(id.path());
    }

    private static final int MAX_CACHE_SIZE = 128;
    private static final Map<Integer, CompiledConsole> CACHE = new ConcurrentHashMap<>();

    public record CompiledConsole(
            OmniConsoleConfig config,
            ControlSurface surface,
            CabTrainControl trainControl,
            AABB northBounds
    ) {}

    /** Dynamic {@link BlockControl.Handle} backed by a placed handle/toggle-switch in {@link OmniConsoleConfig}. */
    public static final class OmniHandleControl implements BlockControl.Handle {
        private final PlacedControl spec;
        private final ControlPartDef partDef;
        private final boolean springReturn;

        public OmniHandleControl(PlacedControl spec) {
            this.spec = spec;
            this.partDef = OmniConsoleCatalog.controlPart(spec.partId());
            boolean hasSpring = false;
            for (NotchSpec n : spec.notches()) {
                if (n.returnTo() >= 0 && n.returnTo() < spec.notches().size()) {
                    hasSpring = true;
                    break;
                }
            }
            this.springReturn = hasSpring;
        }

        public PlacedControl spec() { return spec; }

        @Override public String id() { return spec.uid(); }
        @Override public boolean showTooltip() { return true; }
        @Override public TextSpec nameText() { return TextSpec.literal(spec.name().isEmpty() ? partDef.displayName() : spec.name()); }
        @Override public int minNotch() { return 0; }
        @Override public int maxNotch() { return Math.max(1, spec.notches().size() - 1); }

        @Override
        public DragSpec dragSpec() {
            // ALL in-game handle sliders are vertical (up-down) with >=12 GUI px per notch interval
            // so detent labels never collide or shrink via SurfaceHandleDrag.labelScale.
            int intervals = Math.max(1, spec.notches().size() - 1);
            int travel = MathClamp.clamp(intervals * 12, 90, 240);
            return new DragSpec(DragAxis.VERTICAL, travel);
        }

        @Override
        public double sliderPosition(int notch) {
            return 1.0 - BlockControl.Handle.super.sliderPosition(notch);
        }

        @Override public boolean hasSpringReturn() { return springReturn; }

        @Override
        public int releasedNotch(int notch) {
            if (notch >= 0 && notch < spec.notches().size()) {
                int ret = spec.notches().get(notch).returnTo();
                if (ret >= 0 && ret < spec.notches().size()) return ret;
            }
            return notch;
        }

        @Override
        public TextSpec notchText(int notch) {
            if (notch >= 0 && notch < spec.notches().size()) {
                String n = spec.notches().get(notch).name();
                if (!n.isEmpty()) return TextSpec.literal(n);
            }
            return TextSpec.literal(Integer.toString(notch));
        }
    }

    /** Dynamic {@link BlockControl.Button} backed by a placed colored button in {@link OmniConsoleConfig}. */
    public static final class OmniButtonControl implements BlockControl.Button {
        private final PlacedControl spec;

        public OmniButtonControl(PlacedControl spec) {
            this.spec = spec;
        }

        public PlacedControl spec() { return spec; }

        @Override public String id() { return spec.uid(); }
        @Override public boolean showTooltip() { return true; }
        @Override public TextSpec nameText() {
            String n = spec.name();
            return TextSpec.literal(n.isEmpty() ? spec.buttonColor().displayName() : n);
        }

        @Override
        public TextSpec valueText(ControlState state) {
            boolean on = state != null && state.getOrDefault(spec.uid(), 0) != 0;
            if (spec.pressMode() == ButtonPressMode.LATCH) {
                return TextSpec.literal(on ? "开" : "关");
            }
            return on ? TextSpec.literal("按下") : TextSpec.empty();
        }

        @Override
        public boolean accepts(int value) {
            return value == 0 || value == 1;
        }

        @Override
        public boolean isMomentary() {
            return spec.pressMode() == ButtonPressMode.MOMENTARY;
        }
    }

    private OmniConsoleCabHost() {}

    public static OmniConsoleConfig extractConfig(BlockStateData block) {
        if (block == null) return OmniConsoleConfig.DEFAULT;
        var payloadOpt = block.payloadAs(OmniConsoleCellData.class);
        if (payloadOpt.isEmpty()) return OmniConsoleConfig.DEFAULT;
        byte[] bytes = payloadOpt.get().configBytes();
        if (bytes.length == 0) return OmniConsoleConfig.DEFAULT;
        try {
            return OmniConsoleBinaryCodec.decode(bytes);
        } catch (IOException e) {
            return OmniConsoleConfig.DEFAULT;
        }
    }

    public CompiledConsole compiled(BlockStateData block) {
        byte[] bytes = block == null ? new byte[0]
                : block.payloadAs(OmniConsoleCellData.class).map(OmniConsoleCellData::configBytes).orElse(new byte[0]);
        int key = Arrays.hashCode(bytes);
        CompiledConsole hit = CACHE.get(key);
        if (hit != null) return hit;
        if (CACHE.size() >= MAX_CACHE_SIZE) CACHE.clear();
        OmniConsoleConfig cfg = extractConfig(block);
        CompiledConsole built = compile(cfg);
        CACHE.put(key, built);
        return built;
    }

    public static CompiledConsole compile(OmniConsoleConfig cfg) {
        OmniConsoleConfig effective = cfg != null ? cfg : OmniConsoleConfig.DEFAULT;
        List<ControlSurface.Part> parts = new ArrayList<>();
        List<ControlSurface.Mount> mounts = new ArrayList<>();
        boolean dmiMounted = false;

        double minX = -0.3, minY = 0.0, minZ = -0.2;
        double maxX = 1.3, maxY = 1.45, maxZ = 1.2;

        List<DeskTriangle> deskTris = OmniConsoleMeshLibrary.resolveDeskTriangles(effective, null);
        ControlSurface.Shape bodyShape = buildBodyShape(deskTris);
        AABB bodyAabb = bodyShape.bounds();
        if (bodyAabb != null) {
            minX = Math.min(minX, bodyAabb.minX());
            minY = Math.min(minY, bodyAabb.minY());
            minZ = Math.min(minZ, bodyAabb.minZ());
            maxX = Math.max(maxX, bodyAabb.maxX());
            maxY = Math.max(maxY, bodyAabb.maxY());
            maxZ = Math.max(maxZ, bodyAabb.maxZ());
        }

        for (PlacedControl ctrl : effective.controls()) {
            ControlPartDef def = OmniConsoleCatalog.controlPart(ctrl.partId());
            SurfaceFrame frame = OmniConsoleMeshRaycaster.frameFromNormal(ctrl.pos(), ctrl.normal(), ctrl.rotDeg());
            double s = ctrl.scale();

            if (ctrl.kind() == ControlKind.HANDLE) {
                OmniHandleControl handle = new OmniHandleControl(ctrl);
                double r = Math.max(0.055, def.pickRadiusM() * s);
                double h = Math.max(0.06, def.pickHeightM() * s);
                AABB localBox = new AABB(-r, -0.02, -r, r, h, r);
                Mat4 baseMat = frame.controlTransform(1.0);
                AABB worldEnv = approximateEnvelope(ctrl.pos(), Math.max(r, h) + 0.04);
                parts.add(new ControlSurface.Part(
                        handle, null, ControlSurface.box(localBox),
                        (state, anim) -> baseMat, worldEnv));
                minX = Math.min(minX, worldEnv.minX()); minY = Math.min(minY, worldEnv.minY()); minZ = Math.min(minZ, worldEnv.minZ());
                maxX = Math.max(maxX, worldEnv.maxX()); maxY = Math.max(maxY, worldEnv.maxY()); maxZ = Math.max(maxZ, worldEnv.maxZ());
            } else if (ctrl.kind() == ControlKind.BUTTON) {
                OmniButtonControl button = new OmniButtonControl(ctrl);
                double r = Math.max(0.035, def.pickRadiusM() * s);
                double h = Math.max(0.035, def.pickHeightM() * s);
                AABB localBox = new AABB(-r, -0.02, -r, r, h, r);
                Mat4 baseMat = frame.controlTransform(1.0);
                AABB worldEnv = approximateEnvelope(ctrl.pos(), Math.max(r, h) + 0.02);
                parts.add(new ControlSurface.Part(
                        button, null, ControlSurface.box(localBox),
                        (state, anim) -> baseMat, worldEnv));
                minX = Math.min(minX, worldEnv.minX()); minY = Math.min(minY, worldEnv.minY()); minZ = Math.min(minZ, worldEnv.minZ());
                maxX = Math.max(maxX, worldEnv.maxX()); maxY = Math.max(maxY, worldEnv.maxY()); maxZ = Math.max(maxZ, worldEnv.maxZ());
            } else if (ctrl.kind() == ControlKind.DMI && !dmiMounted) {
                // Mount HeXie's native Ctcs2Panel module onto the placed DMI so clicking DISPLAY_SWITCH works natively!
                mounts.add(new ControlSurface.Mount(Ctcs2Panel.INSTANCE, frame.dmiTransform(s)));
                dmiMounted = true;
                AABB worldEnv = approximateEnvelope(ctrl.pos(), 0.22 * s);
                minX = Math.min(minX, worldEnv.minX()); minY = Math.min(minY, worldEnv.minY()); minZ = Math.min(minZ, worldEnv.minZ());
                maxX = Math.max(maxX, worldEnv.maxX()); maxY = Math.max(maxY, worldEnv.maxY()); maxZ = Math.max(maxZ, worldEnv.maxZ());
            }
        }

        for (PlacedSeat seat : effective.seats()) {
            OmniConsoleCatalog.SeatStyleDef sDef = OmniConsoleCatalog.seatStyle(seat.seatStyleId());
            double pad = Math.max(sDef.halfWidthM(), sDef.halfDepthM()) + 0.1;
            minX = Math.min(minX, seat.pos().x() - pad);
            minY = Math.min(minY, seat.pos().y());
            minZ = Math.min(minZ, seat.pos().z() - pad);
            maxX = Math.max(maxX, seat.pos().x() + pad);
            maxY = Math.max(maxY, seat.pos().y() + sDef.heightM());
            maxZ = Math.max(maxZ, seat.pos().z() + pad);
        }

        ControlSurface surface = new ControlSurface(parts, bodyShape, mounts);
        CabTrainControl trainControl = new OmniConsoleTrainControl(effective);
        AABB northBounds = new AABB(minX - 0.1, minY, minZ - 0.1, maxX + 0.1, maxY + 0.1, maxZ + 0.1);
        return new CompiledConsole(effective, surface, trainControl, northBounds);
    }

    /**
     * Augments a base {@link ControlInputLayout} with all user-configured per-control keyboard bindings.
     *
     * <p>Custom control keybinds cleanly override non-reserved default keys (such as {@code W/S/A/D/Q/Z/X})
     * and deduplicate identical key codes so {@link ControlInputLayout} never throws a conflict exception,
     * while always protecting core session controls ({@code EXIT}, {@code POINTER}, {@code INTERACT}, {@code ZOOM}).</p>
     */
    public static ControlInputLayout augmentInputLayout(ControlInputLayout base, BlockStateData block, boolean simple) {
        if (base == ControlInputLayout.EMPTY) return base;
        OmniConsoleConfig cfg = extractConfig(block);
        if (cfg.controls().isEmpty()) return base;

        java.util.Set<Integer> reservedKeys = new java.util.HashSet<>();
        for (Binding b : base.bindings()) {
            if (b.device() == Device.KEY && (b.action() == Action.EXIT || b.action() == Action.POINTER
                    || b.action() == Action.INTERACT || b.action() == Action.ZOOM)) {
                reservedKeys.add(b.code());
            }
        }

        Map<Integer, Binding> customByKey = new LinkedHashMap<>();
        for (PlacedControl ctrl : cfg.controls()) {
            if (ctrl.kind() == ControlKind.HANDLE && !simple) {
                if (ControlInputLayout.keyCode(ctrl.keyUpCode()) && !reservedKeys.contains(ctrl.keyUpCode())) {
                    customByKey.putIfAbsent(ctrl.keyUpCode(),
                            new Binding(Device.KEY, ctrl.keyUpCode(), Action.STEP_HOLD, ctrl.uid(), 1));
                }
                if (ControlInputLayout.keyCode(ctrl.keyDownCode()) && !reservedKeys.contains(ctrl.keyDownCode())) {
                    customByKey.putIfAbsent(ctrl.keyDownCode(),
                            new Binding(Device.KEY, ctrl.keyDownCode(), Action.STEP_HOLD, ctrl.uid(), -1));
                }
            } else if (ctrl.kind() == ControlKind.BUTTON
                    && ControlInputLayout.keyCode(ctrl.keyCode()) && !reservedKeys.contains(ctrl.keyCode())) {
                // Momentary (按动) uses HOLD (active while held, resets on release); Latch (自锁) uses PRESS (toggles).
                Action act = ctrl.pressMode() == ButtonPressMode.MOMENTARY ? Action.HOLD : Action.PRESS;
                customByKey.putIfAbsent(ctrl.keyCode(), new Binding(Device.KEY, ctrl.keyCode(), act, ctrl.uid(), 0));
            }
        }
        if (customByKey.isEmpty()) return base;

        List<Binding> merged = new ArrayList<>(base.bindings().size() + customByKey.size());
        for (Binding b : base.bindings()) {
            if (b.device() == Device.KEY && customByKey.containsKey(b.code())) {
                continue;
            }
            merged.add(b);
        }
        merged.addAll(customByKey.values());
        return new ControlInputLayout(base.seatedCapture(), base.pointedEntries(), merged, base.view());
    }

    /**
     * Checks whether operating {@code controlId} on this custom console triggers a left/right passenger
     * door toggle (supporting BOTH buttons AND handle notches configured to {@code DOOR_LEFT}/{@code DOOR_RIGHT}!).
     */
    public static Crh1CabControls.DoorButton doorButtonForOperation(
            BlockStateData block, String controlId, ControlState afterState) {
        if (block == null || controlId == null) return null;
        OmniConsoleConfig cfg = extractConfig(block);
        if (!cfg.isTrainMode()) return null;
        PlacedControl ctrl = cfg.findControl(controlId);
        if (ctrl == null) return null;
        TrainAction action = TrainAction.NONE;
        if (ctrl.kind() == ControlKind.BUTTON) {
            action = ctrl.buttonAction();
        } else if (ctrl.kind() == ControlKind.HANDLE && !ctrl.notches().isEmpty()) {
            int idx = afterState != null
                    ? MathClamp.clamp(afterState.getOrDefault(ctrl.uid(), ctrl.defaultNotch()), 0, ctrl.notches().size() - 1)
                    : ctrl.defaultNotch();
            action = ctrl.notches().get(idx).action();
        }
        if (action == TrainAction.DOOR_LEFT) return Crh1CabControls.DoorButton.LEFT;
        if (action == TrainAction.DOOR_RIGHT) return Crh1CabControls.DoorButton.RIGHT;
        return null;
    }

    @Override
    public ControlSurface surfaceGeometry(BlockStateData block) {
        return compiled(block).surface();
    }

    @Override
    public CabTrainControl trainControl(BlockStateData block) {
        return compiled(block).trainControl();
    }

    @Override
    public List<KeyboardBinding> keyboardBindings(BlockStateData block, boolean simple) {
        return CabControlLayouts.keyboardBindings(simple);
    }

    @Override
    public boolean scrollControlsZoom(BlockStateData block, boolean simple) {
        return !simple;
    }

    @Override
    public AABB controlBounds(BlockStateData block) {
        return CabControlLayouts.rotateBoundsFromNorth(compiled(block).northBounds(), cabFacing(block));
    }

    @Override
    public BlockControl inputControl(BlockStateData block, String id) {
        CabControlLayouts.InputAction action = CabControlLayouts.InputAction.find(id);
        return action != null ? action : control(block, id);
    }

    @Override
    public CabNeutralPositions neutralPositions(BlockStateData block) {
        return CabNeutralPositions.FROM_REQUEST;
    }

    private static ControlSurface.Shape buildBodyShape(List<DeskTriangle> tris) {
        if (tris == null || tris.isEmpty()) return ControlSurface.NO_BODY;
        double[][][] faces = new double[tris.size()][3][3];
        for (int i = 0; i < tris.size(); i++) {
            DeskTriangle t = tris.get(i);
            faces[i][0][0] = t.a().x(); faces[i][0][1] = t.a().y(); faces[i][0][2] = t.a().z();
            faces[i][1][0] = t.b().x(); faces[i][1][1] = t.b().y(); faces[i][1][2] = t.b().z();
            faces[i][2][0] = t.c().x(); faces[i][2][1] = t.c().y(); faces[i][2][2] = t.c().z();
        }
        return ControlSurface.mesh(faces);
    }

    private static AABB approximateEnvelope(Vec center, double r) {
        return new AABB(center.x() - r, center.y() - r, center.z() - r,
                center.x() + r, center.y() + r, center.z() + r);
    }

    /**
     * {@link CabTrainControl} implementation translating EVERY placed handle notch AND button
     * (with ALL {@link TrainAction}s supported uniformly on both handles and buttons) into HeXie's
     * native {@link CabTrainRequest}.
     */
    public static final class OmniConsoleTrainControl implements CabTrainControl {
        /** Driver-selected cruise target speed in tenths of km/h ({@code -1} = inactive), matching {@code Crh1CabControls}. */
        public static final String TARGET_SPEED = "hexie:omni_target_speed";
        public static final String LEGACY_TARGET_SPEED = "hexie:cc_target_speed";
        private final OmniConsoleConfig config;

        public OmniConsoleTrainControl(OmniConsoleConfig config) {
            this.config = config != null ? config : OmniConsoleConfig.DEFAULT;
        }

        public OmniConsoleConfig config() {
            return config;
        }

        @Override
        public ControlState restore(ControlState saved, CabTrainRequest current) {
            Map<String, Integer> next = new LinkedHashMap<>(saved != null ? saved.positions() : Map.of());
            for (PlacedControl ctrl : config.controls()) {
                if (ctrl.kind() == ControlKind.HANDLE) {
                    int maxIdx = Math.max(0, ctrl.notches().size() - 1);
                    int cur = next.getOrDefault(ctrl.uid(), ctrl.defaultNotch());
                    next.put(ctrl.uid(), MathClamp.clamp(cur, 0, maxIdx));
                } else if (ctrl.kind() == ControlKind.BUTTON) {
                    next.put(ctrl.uid(), next.getOrDefault(ctrl.uid(), 0) != 0 ? 1 : 0);
                }
            }
            if (!next.containsKey(TARGET_SPEED)) {
                Integer legacyTarget = next.remove(LEGACY_TARGET_SPEED);
                next.put(TARGET_SPEED, legacyTarget != null ? legacyTarget : -1);
            } else {
                next.remove(LEGACY_TARGET_SPEED);
            }
            return new ControlState(next);
        }

        @Override
        public TrainCommand output(OutputContext context, TrainCommand handles, TrainCommand controlled) {
            if (!config.isTrainMode() || !context.selected() || !context.enabled()) return handles;
            int target = context.surface().getOrDefault(TARGET_SPEED, -1);
            if (context.simple() || context.routeControl() || target < 0 || context.request().reverser() == 0
                    || !isCruiseActive(context.surface())) {
                return controlled;
            }
            int trainDirection = context.request().reverser() * context.direction();
            double directedSpeed = context.speed() * trainDirection;
            if (directedSpeed < -0.02) {
                return new TrainCommand(0.0, TrainControl.Source.CAB_MANUAL.serviceBrakeLimit());
            }
            double error = target / 36.0 - directedSpeed;
            double traction = trainDirection * MathClamp.clamp(error / 0.5, 0.0, 1.0);
            double brake = Math.max(handles.brake(),
                    MathClamp.clamp(-error / 1.5, 0.0, TrainControl.Source.CAB_MANUAL.serviceBrakeLimit()));
            return new TrainCommand(traction, brake);
        }

        private boolean isCruiseActive(ControlState surface) {
            if (surface == null) return false;
            for (PlacedControl ctrl : config.controls()) {
                if (ctrl.kind() != ControlKind.HANDLE || ctrl.notches().isEmpty()) continue;
                int idx = MathClamp.clamp(surface.getOrDefault(ctrl.uid(), ctrl.defaultNotch()), 0, ctrl.notches().size() - 1);
                TrainAction act = ctrl.notches().get(idx).action();
                if (act == TrainAction.DRIVE_HOLD || act == TrainAction.SPEED_INC || act == TrainAction.SPEED_DEC) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public Set<Demand> operatedDemands(BlockControl control) {
            if (!config.isTrainMode() || control == null) return Set.of();
            PlacedControl ctrl = config.findControl(control.id());
            if (ctrl == null) return Set.of();
            Set<Demand> demands = java.util.EnumSet.noneOf(Demand.class);
            if (ctrl.kind() == ControlKind.BUTTON) {
                collectDemands(ctrl.buttonAction(), demands);
            } else if (ctrl.kind() == ControlKind.HANDLE) {
                for (NotchSpec n : ctrl.notches()) {
                    collectDemands(n.action(), demands);
                }
            }
            return demands.isEmpty() ? Set.of() : Set.copyOf(demands);
        }

        private static void collectDemands(TrainAction action, Set<Demand> out) {
            if (action == null) return;
            switch (action) {
                case TRACTION, DRIVE_HOLD, SPEED_INC, SPEED_DEC -> out.add(Demand.POWER);
                case SERVICE_BRAKE, EMERGENCY_BRAKE, PARKING_BRAKE -> out.add(Demand.BRAKE);
                case REVERSER_FWD, REVERSER_REV, REVERSER_OFF, DIRECTION_TOGGLE -> out.add(Demand.REVERSER);
                case NEUTRAL -> {
                    out.add(Demand.POWER);
                    out.add(Demand.BRAKE);
                }
                default -> {}
            }
        }

        @Override
        public Result operate(BlockControl control, int value, ControlState before, ControlState after,
                              CabTrainRequest current) {
            return operate(control, value, before, after, current, 0.0);
        }

        @Override
        public Result operate(BlockControl control, int value, ControlState before, ControlState after,
                              CabTrainRequest current, double speed) {
            Map<String, Integer> positions = new LinkedHashMap<>(after.positions());
            PlacedControl operated = control != null ? config.findControl(control.id()) : null;
            boolean toggledAuto = false;
            boolean toggledDirection = false;
            boolean releaseEmergency = false;

            if (operated != null) {
                if (operated.kind() == ControlKind.HANDLE) {
                    int maxIdx = Math.max(0, operated.notches().size() - 1);
                    int idx = MathClamp.clamp(value, 0, maxIdx);
                    positions.put(operated.uid(), idx);
                    if (config.isTrainMode() && idx < operated.notches().size()) {
                        TrainAction act = operated.notches().get(idx).action();
                        if (act == TrainAction.MODE_AUTO_TOGGLE) toggledAuto = true;
                        if (act == TrainAction.DIRECTION_TOGGLE) toggledDirection = true;
                        if (act == TrainAction.NEUTRAL && current.emergencyDemand()) releaseEmergency = true;
                        // Authentic CRH1A target-speed stepping & hold semantics
                        if (act == TrainAction.DRIVE_HOLD || act == TrainAction.SPEED_INC || act == TrainAction.SPEED_DEC) {
                            int prevIdx = MathClamp.clamp(before.getOrDefault(operated.uid(), operated.defaultNotch()), 0, maxIdx);
                            TrainAction prevAct = operated.notches().get(prevIdx).action();
                            boolean wasCruise = prevAct == TrainAction.DRIVE_HOLD
                                    || prevAct == TrainAction.SPEED_INC || prevAct == TrainAction.SPEED_DEC;
                            int target = before.getOrDefault(TARGET_SPEED, -1);
                            if (target < 0 || !wasCruise) {
                                target = MathClamp.clamp((int) Math.round(Math.abs(speed) * 36.0), 0, 3000);
                            }
                            if (act == TrainAction.SPEED_INC || act == TrainAction.SPEED_DEC) {
                                int stepLevels = Math.max(1, (int) Math.round(operated.notches().get(idx).param() * 3.0));
                                int delta = (act == TrainAction.SPEED_INC ? 1 : -1) * stepLevels * 10;
                                target = MathClamp.clamp(target + delta, 0, 3000);
                            }
                            positions.put(TARGET_SPEED, target);
                        } else if (act == TrainAction.NEUTRAL || act == TrainAction.SERVICE_BRAKE || act == TrainAction.EMERGENCY_BRAKE) {
                            positions.put(TARGET_SPEED, -1);
                            if (act != TrainAction.EMERGENCY_BRAKE && Math.abs(speed) < 0.05) {
                                releaseEmergency = true;
                            }
                        }
                    }
                } else if (operated.kind() == ControlKind.BUTTON) {
                    int prevVal = before.getOrDefault(operated.uid(), 0);
                    int nextVal;
                    if (operated.pressMode() == ButtonPressMode.LATCH) {
                        nextVal = value == 0 ? (prevVal == 0 ? 1 : 0) : prevVal;
                    } else {
                        // MOMENTARY (按动): value==0 is pressed/active, value==1 is released/inactive
                        nextVal = value == 0 ? 1 : 0;
                    }
                    positions.put(operated.uid(), nextVal);
                    if (config.isTrainMode() && value == 0) {
                        TrainAction act = operated.buttonAction();
                        if (act == TrainAction.MODE_AUTO_TOGGLE) toggledAuto = true;
                        if (act == TrainAction.DIRECTION_TOGGLE) toggledDirection = true;
                        if (act == TrainAction.NEUTRAL && current.emergencyDemand()) releaseEmergency = true;
                        if (act == TrainAction.SPEED_INC || act == TrainAction.SPEED_DEC) {
                            int target = before.getOrDefault(TARGET_SPEED, -1);
                            if (target < 0) {
                                target = MathClamp.clamp((int) Math.round(Math.abs(speed) * 36.0), 0, 3000);
                            }
                            int stepLevels = Math.max(1, (int) Math.round(operated.buttonParam() * 3.0));
                            int delta = (act == TrainAction.SPEED_INC ? 1 : -1) * stepLevels * 10;
                            positions.put(TARGET_SPEED, MathClamp.clamp(target + delta, 0, 3000));
                        }
                    }
                }
            }

            ControlState nextSurface = new ControlState(positions);
            return buildResult(nextSurface, current, toggledAuto, toggledDirection, releaseEmergency, speed);
        }

        @Override
        public Result updateHeld(Set<String> heldControls, ControlState currentSurface,
                                 CabTrainRequest current, double speed) {
            Set<String> held = heldControls != null ? heldControls : Set.of();
            Map<String, Integer> positions = new LinkedHashMap<>(
                    currentSurface != null ? currentSurface.positions() : Map.of());
            boolean changed = false;
            boolean toggledAuto = false;
            boolean toggledDirection = false;
            boolean releaseEmergency = false;
            for (PlacedControl ctrl : config.controls()) {
                if (ctrl.kind() != ControlKind.BUTTON || ctrl.pressMode() != ButtonPressMode.MOMENTARY) continue;
                int prev = positions.getOrDefault(ctrl.uid(), 0) != 0 ? 1 : 0;
                int next = held.contains(ctrl.uid()) ? 1 : 0;
                if (prev != next) {
                    positions.put(ctrl.uid(), next);
                    changed = true;
                    if (next == 1 && config.isTrainMode()) {
                        TrainAction act = ctrl.buttonAction();
                        if (act == TrainAction.MODE_AUTO_TOGGLE) toggledAuto = true;
                        if (act == TrainAction.DIRECTION_TOGGLE) toggledDirection = true;
                        if (act == TrainAction.NEUTRAL && current.emergencyDemand()) releaseEmergency = true;
                    }
                }
            }
            if (!changed) {
                return new Result(currentSurface, current);
            }
            return buildResult(new ControlState(positions), current, toggledAuto, toggledDirection, releaseEmergency, speed);
        }

        private Result buildResult(ControlState nextSurface, CabTrainRequest current,
                                   boolean toggledAuto, boolean toggledDirection, boolean releaseEmergency, double speed) {
            // In REDSTONE mode the console NEVER emits or alters train demands — only surface positions sync for redstone outputs!
            if (!config.isTrainMode()) {
                return new Result(nextSurface, current);
            }
            TrainOutputSnapshot out = OmniConsoleRuntime.evaluateTrain(config, nextSurface.positions());

            // Preserve existing request fields if no control explicitly drives them
            boolean hasPowerCtrl = hasTrainAction(TrainAction.TRACTION)
                    || hasTrainAction(TrainAction.DRIVE_HOLD)
                    || hasTrainAction(TrainAction.SPEED_INC)
                    || hasTrainAction(TrainAction.SPEED_DEC);
            boolean hasBrakeCtrl = hasTrainAction(TrainAction.SERVICE_BRAKE);
            boolean hasReverserCtrl = hasTrainAction(TrainAction.REVERSER_FWD)
                    || hasTrainAction(TrainAction.REVERSER_REV)
                    || hasTrainAction(TrainAction.REVERSER_OFF);
            boolean hasDirectionBtn = hasTrainAction(TrainAction.DIRECTION_TOGGLE);
            boolean hasAutoModeCtrl = hasTrainAction(TrainAction.MODE_AUTO) || hasTrainAction(TrainAction.MODE_MANUAL);
            boolean hasEmergencyCtrl = hasTrainAction(TrainAction.EMERGENCY_BRAKE);
            boolean hasParkingCtrl = hasTrainAction(TrainAction.PARKING_BRAKE);

            double power = hasPowerCtrl ? out.power() : current.power();
            int targetSpeed = nextSurface.getOrDefault(TARGET_SPEED, -1);
            boolean cruise = isCruiseActive(nextSurface);
            if (cruise && targetSpeed >= 0) {
                double speedError = targetSpeed / 36.0 - Math.abs(speed);
                power = Math.max(power, MathClamp.clamp(speedError / 0.5, 0.0, 1.0));
            }
            double serviceLimit = TrainControl.Source.CAB_MANUAL.serviceBrakeLimit();
            double serviceBrake = hasBrakeCtrl ? (out.serviceBrake() * serviceLimit) : current.serviceBrake();
            int reverser = hasReverserCtrl ? out.reverser() : current.reverser();
            if (toggledDirection) {
                reverser = current.reverser() == -1 ? 1 : -1;
            } else if (reverser == 0 && cruise) {
                reverser = current.reverser() == -1 ? -1 : 1;
            } else if (!hasReverserCtrl && !hasDirectionBtn && power > 0.0 && serviceBrake == 0.0 && reverser == 0) {
                // Allow a throttle-only custom desk (no reverser installed) to drive forward cleanly
                reverser = 1;
            }
            boolean automatic = hasAutoModeCtrl ? out.automatic() : current.automatic();
            if (toggledAuto) {
                automatic = !current.automatic();
            }
            // Safety-critical EMERGENCY_BRAKE & PARKING_BRAKE are never diluted by multi-handle averaging
            boolean emergency = hasEmergencyCtrl ? out.emergencyBrake() : current.emergencyDemand();
            boolean parking = hasParkingCtrl ? out.parkingBrake() : current.parking();

            // Standard traction-vs-brake & reverser-cutout interlock (prevents erratic simultaneous power+brake)
            if (emergency || parking || serviceBrake > 1e-4 || ((hasReverserCtrl || hasDirectionBtn) && reverser == 0)) {
                power = 0.0;
            }
            boolean enabled = reverser != 0 || power > 1e-4 || serviceBrake > 1e-4 || emergency;

            CabTrainRequest nextReq = new CabTrainRequest(
                    MathClamp.clamp(power, 0.0, 1.0),
                    MathClamp.clamp(serviceBrake, 0.0, 1.0),
                    MathClamp.clamp(reverser, -1, 1),
                    enabled,
                    automatic,
                    parking,
                    emergency,
                    releaseEmergency,
                    current.approach());
            return new Result(nextSurface, nextReq);
        }

        private boolean hasTrainAction(TrainAction target) {
            if (!config.isTrainMode()) return false;
            for (PlacedControl ctrl : config.controls()) {
                if (ctrl.kind() == ControlKind.BUTTON && ctrl.buttonAction() == target) return true;
                if (ctrl.kind() == ControlKind.HANDLE) {
                    for (NotchSpec n : ctrl.notches()) {
                        if (n.action() == target) return true;
                    }
                }
            }
            return false;
        }
    }
}
