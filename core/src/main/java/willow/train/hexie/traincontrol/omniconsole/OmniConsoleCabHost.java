package willow.train.hexie.traincontrol.omniconsole;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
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
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.traincontrol.cab.CabControlHost;
import willow.train.hexie.traincontrol.cab.CabControlLayouts;
import willow.train.hexie.traincontrol.cab.CabNeutralPositions;
import willow.train.hexie.traincontrol.cab.CabState;
import willow.train.hexie.traincontrol.cab.CabTrainControl;
import willow.train.hexie.traincontrol.cab.CabTrainRequest;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.cab.Crh1CabControls;
import willow.train.hexie.traincontrol.cab.TrainControl;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2Panel;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog.ControlPartDef;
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

        List<DeskTriangle> deskTris = OmniConsoleMeshLibrary.visibleDeskTriangles(effective, null);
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

    public static ControlSurface.Shape buildBodyShape(List<DeskTriangle> tris) {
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
        private final Map<String, Set<Field>> controlFields = new LinkedHashMap<>();
        private final Set<Field> sharedFields = EnumSet.noneOf(Field.class);
        private final boolean hasDirectionControl;

        public OmniConsoleTrainControl(OmniConsoleConfig config) {
            this.config = config != null ? config : OmniConsoleConfig.DEFAULT;
            var seen = EnumSet.noneOf(Field.class);
            for (var ctrl : this.config.controls()) {
                var fields = fields(ctrl);
                controlFields.put(ctrl.uid(), fields);
                for (Field field : fields) {
                    if (!seen.add(field) && field != Field.MODE && field != Field.TOGGLE_DIRECTION) {
                        sharedFields.add(field);
                    }
                }
            }
            this.hasDirectionControl = seen.contains(Field.DIRECTION) || seen.contains(Field.TOGGLE_DIRECTION);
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
        public ControlState synchronize(ControlState saved, CabTrainRequest current) {
            ControlState restored = restore(saved, current);
            if (!config.isTrainMode()) return restored;
            var positions = new LinkedHashMap<>(restored.positions());
            for (PlacedControl ctrl : config.controls()) {
                if (ctrl.kind() == ControlKind.HANDLE) {
                    int previous = positions.get(ctrl.uid());
                    positions.put(ctrl.uid(), OmniConsoleNotches.fromRequest(ctrl, previous, current));
                } else if (ctrl.kind() == ControlKind.BUTTON) {
                    // Keep local edge-triggered buttons held. A second rising edge would toggle them again.
                    boolean latch = ctrl.pressMode() == ButtonPressMode.LATCH;
                    switch (ctrl.buttonAction()) {
                        case PARKING_BRAKE -> positions.put(ctrl.uid(), latch && current.parking() ? 1 : 0);
                        case EMERGENCY_BRAKE -> positions.put(ctrl.uid(), latch && current.emergencyDemand() ? 1 : 0);
                        case TRACTION, SERVICE_BRAKE, REVERSER_FWD, REVERSER_OFF, REVERSER_REV ->
                                positions.put(ctrl.uid(), 0);
                        default -> {}
                    }
                }
            }
            for (Field field : sharedFields) positions.put(field.mirrorKey, 1);
            // A remote demand replaces local cruise. A displayed DRIVE_HOLD must not resume its old setpoint.
            positions.put(TARGET_SPEED, -1);
            return new ControlState(positions);
        }

        @Override
        public boolean synchronizedEnabled(CabTrainRequest current) {
            return config.isTrainMode() && current.reverser() != 0;
        }

        @Override
        public double tractionOutput(double signedPower, double consistBrake) {
            // As on the fixed desks the interlock acts on the output, preserving the driver's exact demand.
            return consistBrake > 0 ? 0 : signedPower;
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
            var fields = controlFields.getOrDefault(control.id(), Set.of());
            var demands = EnumSet.noneOf(Demand.class);
            if (fields.contains(Field.POWER)) demands.add(Demand.POWER);
            // A toggle is already detected by its direction change. Its release is not a new command.
            if (fields.contains(Field.DIRECTION)) demands.add(Demand.REVERSER);
            if (fields.contains(Field.SERVICE) || fields.contains(Field.EMERGENCY)
                    || fields.contains(Field.PARKING)) demands.add(Demand.BRAKE);
            return demands;
        }

        // Only the fields owned by an operated control may be read back from the approximate surface.
        // In particular the zero detent of a throttle does not own the brake (or vice versa).
        private enum Field {
            POWER, SERVICE, EMERGENCY, PARKING, DIRECTION, TOGGLE_DIRECTION, MODE;

            final String mirrorKey = "hexie:omni_mirror_" + name();
        }

        static void retainMirrors(Map<String, Integer> saved, Map<String, Integer> normalized) {
            for (Field field : Field.values()) {
                if (saved.getOrDefault(field.mirrorKey, 0) == 1) normalized.put(field.mirrorKey, 1);
            }
        }

        // With two brake handles both displaying the remote brake, neither is a second local input.
        // Clear the other projection once on takeover. Subsequent local gestures combine as usual.
        private void takeOver(Map<String, Integer> positions, Set<Field> changed, PlacedControl operated) {
            if (!config.isTrainMode()) return;
            for (Field field : sharedFields) {
                if (!changed.contains(field) || positions.remove(field.mirrorKey) == null) continue;
                for (var ctrl : config.controls()) {
                    if (ctrl == operated || !controlFields.get(ctrl.uid()).contains(field)) continue;
                    if (ctrl.kind() == ControlKind.BUTTON) {
                        if (ctrl.pressMode() == ButtonPressMode.LATCH) positions.put(ctrl.uid(), 0);
                        continue;
                    }
                    int index = positions.getOrDefault(ctrl.uid(), ctrl.defaultNotch());
                    TrainAction action = ctrl.notches().get(index).action();
                    if (fieldOf(action) == field && action != TrainAction.DRIVE_HOLD) {
                        positions.put(ctrl.uid(), OmniConsoleNotches.fromRequest(ctrl, index, CabState.NEUTRAL.request()));
                    }
                }
            }
        }

        private static EnumSet<Field> fields(PlacedControl ctrl) {
            var fields = EnumSet.noneOf(Field.class);
            if (ctrl.kind() == ControlKind.BUTTON) {
                addField(ctrl.buttonAction(), fields);
            } else if (ctrl.kind() == ControlKind.HANDLE) {
                for (NotchSpec n : ctrl.notches()) addField(n.action(), fields);
            }
            return fields;
        }

        private static void addField(TrainAction action, Set<Field> out) {
            Field field = fieldOf(action);
            if (field != null) out.add(field);
        }

        private static Field fieldOf(TrainAction action) {
            return switch (action) {
                case TRACTION, DRIVE_HOLD, SPEED_INC, SPEED_DEC -> Field.POWER;
                case SERVICE_BRAKE -> Field.SERVICE;
                case EMERGENCY_BRAKE -> Field.EMERGENCY;
                case PARKING_BRAKE -> Field.PARKING;
                case REVERSER_FWD, REVERSER_REV, REVERSER_OFF -> Field.DIRECTION;
                case DIRECTION_TOGGLE -> Field.TOGGLE_DIRECTION;
                case MODE_AUTO, MODE_MANUAL -> Field.MODE;
                default -> null;
            };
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
            var changed = operated == null ? Set.<Field>of() : controlFields.get(operated.uid());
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
                            if (changed.contains(Field.EMERGENCY) && act != TrainAction.EMERGENCY_BRAKE && Math.abs(speed) < 0.05) {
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

            takeOver(positions, changed, operated);
            ControlState nextSurface = new ControlState(positions);
            return buildResult(nextSurface, current, changed, toggledAuto, toggledDirection, releaseEmergency, speed);
        }

        @Override
        public Result updateHeld(Set<String> heldControls, ControlState currentSurface,
                                 CabTrainRequest current, double speed) {
            Set<String> held = heldControls != null ? heldControls : Set.of();
            Map<String, Integer> positions = new LinkedHashMap<>(
                    currentSurface != null ? currentSurface.positions() : Map.of());
            boolean changed = false;
            var affected = EnumSet.noneOf(Field.class);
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
                    addField(ctrl.buttonAction(), affected);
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
            takeOver(positions, affected, null);
            return buildResult(new ControlState(positions), current, affected, toggledAuto, toggledDirection, releaseEmergency, speed);
        }

        private Result buildResult(ControlState nextSurface, CabTrainRequest current, Set<Field> changed,
                                   boolean toggledAuto, boolean toggledDirection, boolean releaseEmergency, double speed) {
            if (!config.isTrainMode() || (changed.isEmpty() && !toggledAuto && !releaseEmergency)) {
                return new Result(nextSurface, current);
            }
            TrainOutputSnapshot out = OmniConsoleRuntime.evaluateTrain(config, nextSurface.positions());
            boolean powerChanged = changed.contains(Field.POWER);
            double power = powerChanged ? out.power() : current.power();
            int targetSpeed = nextSurface.getOrDefault(TARGET_SPEED, -1);
            boolean cruise = powerChanged && targetSpeed >= 0 && isCruiseActive(nextSurface);
            if (cruise) {
                double speedError = targetSpeed / 36.0 - Math.abs(speed);
                power = Math.max(power, MathClamp.clamp(speedError / 0.5, 0.0, 1.0));
            }
            double serviceLimit = TrainControl.Source.CAB_MANUAL.serviceBrakeLimit();
            double serviceBrake = changed.contains(Field.SERVICE) ? out.serviceBrake() * serviceLimit : current.serviceBrake();
            int reverser = changed.contains(Field.DIRECTION) ? out.reverser() : current.reverser();
            if (toggledDirection) {
                reverser = current.reverser() == -1 ? 1 : -1;
            } else if (reverser == 0 && cruise) {
                reverser = current.reverser() == -1 ? -1 : 1;
            } else if (powerChanged && !hasDirectionControl && power > 0.0 && serviceBrake == 0.0 && reverser == 0) {
                // Allow a throttle-only custom desk (no reverser installed) to drive forward cleanly
                reverser = 1;
            }
            boolean automatic = changed.contains(Field.MODE) ? out.automatic() : current.automatic();
            if (toggledAuto) {
                automatic = !current.automatic();
            }
            boolean emergency = changed.contains(Field.EMERGENCY) ? out.emergencyBrake() : current.emergencyDemand();
            boolean parking = changed.contains(Field.PARKING) ? out.parkingBrake() : current.parking();
            boolean enabled = changed.contains(Field.DIRECTION) || reverser != current.reverser()
                    ? reverser != 0 : current.enabled();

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
    }
}
