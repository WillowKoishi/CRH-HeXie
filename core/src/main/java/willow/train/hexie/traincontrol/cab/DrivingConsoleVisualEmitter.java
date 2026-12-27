package willow.train.hexie.traincontrol.cab;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2DmiSurface;
import willow.train.hexie.traincontrol.ctcs2.Ctcs2Panel;

/**
 * Pure-Java 3D driving-console visual emitter &amp; picking facade reproducing verbatim:
 * {@code DrivingConsoleEntity.visualTravel}, {@code CRH1CabGeometry}, {@code CRH2CabGeometry},
 * {@code DrivingConsoleRenderer}, {@code ConsoleGroups}, {@code Ctcs2DmiModule}, and {@code Ctcs2DmiDisplay} —
 * 100% via API-6 Channels B + C with ZERO {@code BlockEntityRenderer} and ZERO {@code VertexConsumer}.
 *
 * <p>All handle poses, DMI mount transforms, and 3D picking delegate to the single authored source of truth
 * {@link CabConsoleGeometry} (exact triangulated meshes + {@code geometry.body}-only occlusion). Static bench
 * consoles always report {@code speed = 0} with ZERO fake bench physics.
 */
public final class DrivingConsoleVisualEmitter {
    public enum ConsoleKind {
        CRH1A,
        CRH2A_NONSTANDARD,
        CRH2A_STANDARD,
        OMNI;

        public static ConsoleKind fromBlockPath(String path) {
            if (path == null) return CRH2A_STANDARD;
            if (willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost.isOmniConsolePath(path)) return OMNI;
            if (path.contains("crh1a")) return CRH1A;
            if (path.contains("nonstandard")) return CRH2A_NONSTANDARD;
            return CRH2A_STANDARD;
        }
    }

    /** Matches every HeXie console block path, including {@code omni_console} and legacy {@code custom_driving_console}. */
    public static boolean isConsoleBlockPath(String path) {
        return path != null && (path.endsWith("_driving_console")
                || "driving_console".equals(path)
                || willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost.isOmniConsolePath(path));
    }

    /**
     * Thread-safe per-console linear handle travel tracker matching original {@code DrivingConsoleEntity.visualTravel}
     * 1:1 ({@code 1.0} travel unit per game tick, shared by both 3D rendering and mouse picking so hit tests always
     * match the rendered handle pose).
     */
    public static final class VisualTravelTracker implements ControlSurface.AnimationSource {
        private record Motion(double start, double target, double time) {
            double at(double now) {
                return start + Math.copySign(Math.min(now - time, Math.abs(target - start)), target - start);
            }
        }

        private final Map<String, Motion> animations = new HashMap<>();

        @Override
        public synchronized double visualTravel(BlockControl control, double target, double gameTime) {
            Objects.requireNonNull(control, "control");
            if (!Double.isFinite(gameTime) || !Double.isFinite(target)) {
                return target;
            }
            Motion motion = animations.get(control.id());
            double current = motion == null || gameTime < motion.time() ? target : motion.at(gameTime);
            if (motion == null || motion.target() != target || gameTime < motion.time()) {
                animations.put(control.id(), new Motion(current, target, gameTime));
            }
            return current;
        }

        /** Binds this tracker at {@code gameTime} (e.g. {@code level.getGameTime() + partialTick}) for one frame/pick. */
        public ControlSurface.Animation at(double gameTime) {
            return (control, target) -> visualTravel(control, target, gameTime);
        }

        public synchronized void reset() {
            animations.clear();
        }
    }

    /** Verbatim {@code DrivingConsoleEntity.Motion.at} linear {@code 1.0 unit/game-tick} step formula. */
    public static double linearTravel(double start, double target, double elapsedTicks) {
        if (!Double.isFinite(start) || !Double.isFinite(target)) return target;
        double dt = Double.isFinite(elapsedTicks) ? Math.max(0.0, elapsedTicks) : 0.0;
        return start + Math.copySign(Math.min(dt, Math.abs(target - start)), target - start);
    }

    /**
     * Full discrete &amp; visually-tracked 3D console handle state.
     * Preserves exact discrete notches ({@code crh1Notch} in [-9..+7], {@code crh2PowerNotch} in [0..10],
     * {@code crh2BrakeNotch} in [0..9] including 8=RAPID and 9=REMOVE lift+swivel, {@code crh2ReverserNotch} in [-1..+1])
     * as well as backward-compatible analog fields.
     */
    public record HandleState(
            double power,
            double brake,
            int reverser,
            boolean emergency,
            double crh1Notch,
            double crh2PowerNotch,
            double crh2BrakeNotch,
            double crh2ReverserNotch,
            boolean automatic
    ) {
        public static final HandleState NEUTRAL = new HandleState(0.0, 0.0, 0, false, 0.0, 0.0, 0.0, 0.0, false);

        public HandleState(
                double power,
                double brake,
                int reverser,
                boolean emergency,
                double crh1Notch,
                double crh2PowerNotch,
                double crh2BrakeNotch,
                double crh2ReverserNotch) {
            this(power, brake, reverser, emergency, crh1Notch, crh2PowerNotch, crh2BrakeNotch, crh2ReverserNotch, false);
        }

        public HandleState(double power, double brake, int reverser, boolean emergency) {
            this(power, brake, reverser, emergency, false);
        }

        public HandleState(double power, double brake, int reverser, boolean emergency, boolean automatic) {
            this(power, brake, reverser, emergency,
                    deriveCrh1Notch(power, brake, emergency),
                    MathClamp.clamp(power, 0.0, 1.0) * Crh2CabHandle.POWER.maxNotch(),
                    deriveCrh2BrakeNotch(brake, emergency),
                    Math.max(-1, Math.min(1, reverser)),
                    automatic);
        }

        private static double deriveCrh1Notch(double power, double brake, boolean emergency) {
            if (emergency) return Crh1CabHandle.EMERGENCY;
            double limit = TrainControl.Source.CAB_MANUAL.serviceBrakeLimit();
            if (brake >= limit - 1e-6) return Crh1CabHandle.FULL_SERVICE;
            if (brake > 0.001) return -MathClamp.clamp(brake / limit, 0.0, 1.0) * 8.0;
            if (power > 0.001) return Crh1CabHandle.DRIVE;
            return Crh1CabHandle.ZERO;
        }

        private static double deriveCrh2BrakeNotch(double brake, boolean emergency) {
            double limit = TrainControl.Source.CAB_MANUAL.serviceBrakeLimit();
            if (emergency || brake > limit) return Crh2CabHandle.RAPID;
            return MathClamp.clamp(brake / limit, 0.0, 1.0) * Crh2CabHandle.SERVICE_NOTCHES;
        }

        public static HandleState fromCabState(CabState cab, ConsoleKind kind) {
            if (cab == null) return NEUTRAL;
            ControlState crh1Surface = cab.surface(Crh1CabControls.INSTANCE);
            ControlState crh2Surface = cab.surface(Crh2CabControls.INSTANCE);
            double crh1 = Crh1CabHandle.INSTANCE.notch(crh1Surface);
            double pNotch = Crh2CabHandle.POWER.notch(crh2Surface);
            double bNotch = Crh2CabHandle.BRAKE.notch(crh2Surface);
            double rNotch = Crh2CabHandle.REVERSER.notch(crh2Surface);
            return new HandleState(
                    cab.input().power(), cab.input().brake(), cab.input().reverser(),
                    cab.brakes().emergencyHandle(), crh1, pNotch, bNotch, rNotch, cab.automatic());
        }

        /** Samples a {@link ControlState} and {@link ControlSurface.Animation} into a {@link HandleState} snapshot. */
        public static HandleState fromControlState(
                ConsoleKind kind, ControlState controls, ControlSurface.Animation animation) {
            ControlState state = controls != null ? controls : ControlState.EMPTY;
            ControlSurface.Animation anim = animation != null ? animation : ControlSurface.Animation.AT_TARGET;
            double crh1 = anim.travel(Crh1CabHandle.INSTANCE, Crh1CabHandle.INSTANCE.notch(state));
            int pNotch = Crh2CabHandle.POWER.notch(state);
            double bNotch = CabConsoleGeometry.crh2aBrakePosition(state, anim);
            int rNotch = Crh2CabHandle.REVERSER.notch(state);
            boolean auto = state.getOrDefault(willow.train.hexie.traincontrol.ctcs2.Ctcs2Panel.AUTOMATIC_KEY, 0) == 1;
            if (kind == ConsoleKind.CRH1A) {
                int dir = state.getOrDefault(Crh1CabControls.DIRECTION, 1) == -1 ? -1 : 1;
                boolean emerg = crh1 <= Crh1CabHandle.EMERGENCY + 0.5;
                double brk = emerg ? 1.0 : (crh1 < 0.0 ? MathClamp.clamp(-crh1 / 8.0, 0.0, 1.0) * 0.9 : 0.0);
                double pwr = crh1 > 0.0 ? MathClamp.clamp((crh1 - Crh1CabHandle.DRIVE) / 3.0, 0.0, 1.0) : 0.0;
                return new HandleState(pwr, brk, dir, emerg, crh1, pNotch, bNotch, rNotch, auto);
            }
            boolean emerg = bNotch >= Crh2CabHandle.RAPID - 0.01;
            double brk = emerg ? 1.0 : MathClamp.clamp(bNotch / 7.0, 0.0, 1.0) * 0.9;
            double pwr = MathClamp.clamp(pNotch / (double) Crh2CabHandle.POWER.maxNotch(), 0.0, 1.0);
            return new HandleState(pwr, brk, rNotch, emerg, crh1, pNotch, bNotch, rNotch, auto);
        }

        /** Converts this snapshot's discrete detents to a {@link ControlState} for {@link ControlSurface}. */
        public ControlState toControlState(ConsoleKind kind) {
            int autoVal = automatic ? 1 : 0;
            if (kind == ConsoleKind.CRH1A) {
                int notch = clampInt((int) Math.round(finiteOrZero(crh1Notch)),
                        Crh1CabHandle.INSTANCE.minNotch(), Crh1CabHandle.INSTANCE.maxNotch());
                int dir = reverser == -1 ? -1 : 1;
                return new ControlState(Map.of(
                        Crh1CabHandle.INSTANCE.positionKey(), notch,
                        Crh1CabControls.DIRECTION, dir,
                        willow.train.hexie.traincontrol.ctcs2.Ctcs2Panel.AUTOMATIC_KEY, autoVal));
            }
            if (kind == ConsoleKind.CRH2A_NONSTANDARD) {
                int p = clampInt((int) Math.round(finiteOrZero(crh2PowerNotch)),
                        Crh2CabHandle.POWER.minNotch(), Crh2CabHandle.POWER.maxNotch());
                int b = clampInt((int) Math.round(finiteOrZero(crh2BrakeNotch)),
                        Crh2CabHandle.BRAKE.minNotch(), Crh2CabHandle.BRAKE.maxNotch());
                int r = clampInt((int) Math.round(finiteOrZero(crh2ReverserNotch)),
                        Crh2CabHandle.REVERSER.minNotch(), Crh2CabHandle.REVERSER.maxNotch());
                return new ControlState(Map.of(
                        Crh2CabHandle.POWER.positionKey(), p,
                        Crh2CabHandle.BRAKE.positionKey(), b,
                        Crh2CabHandle.REVERSER.positionKey(), r,
                        willow.train.hexie.traincontrol.ctcs2.Ctcs2Panel.AUTOMATIC_KEY, autoVal));
            }
            return ControlState.EMPTY;
        }

        /**
         * Adapts this snapshot's continuous animated handle travel (including CRH2A brake 8..9 lift/swivel
         * mapped onto travel units {@code 8..14}) to a {@link ControlSurface.Animation}.
         */
        public ControlSurface.Animation toAnimation() {
            return (control, target) -> {
                if (control == Crh1CabHandle.INSTANCE) {
                    return MathClamp.clamp(finiteOrZero(crh1Notch),
                            Crh1CabHandle.INSTANCE.minNotch(), Crh1CabHandle.INSTANCE.maxNotch());
                }
                if (control == Crh2CabHandle.BRAKE) {
                    double clamped = MathClamp.clamp(finiteOrZero(crh2BrakeNotch),
                            Crh2CabHandle.BRAKE.minNotch(), Crh2CabHandle.BRAKE.maxNotch());
                    return CabConsoleGeometry.crh2aBrakeNotchToTravel(clamped);
                }
                return target;
            };
        }

        /**
         * Steps visual handle travel linearly toward {@code target} by 1 game tick
         * (verbatim {@code DrivingConsoleEntity.visualTravel} {@code 1.0 unit/game-tick};
         * CRH2A brake spans 6 travel units between RAPID=8 and REMOVE=9).
         */
        public HandleState smoothToward(HandleState target) {
            return smoothToward(target, 1.0);
        }

        /** Steps visual handle travel linearly toward {@code target} by {@code elapsedTicks} game ticks. */
        public HandleState smoothToward(HandleState target, double elapsedTicks) {
            if (target == null) return this;
            double dt = Double.isFinite(elapsedTicks) ? Math.max(0.0, elapsedTicks) : 0.0;
            double nCrh1 = linearTravel(crh1Notch, target.crh1Notch, dt);
            double nPow = linearTravel(crh2PowerNotch, target.crh2PowerNotch, dt);
            // Map CRH2A brake notch [0..9] to linear travel units [0..14] (8..9 spans 6 ticks at 1.0 unit/tick)
            double curBrakeTravel = CabConsoleGeometry.crh2aBrakeNotchToTravel(crh2BrakeNotch);
            double dstBrakeTravel = CabConsoleGeometry.crh2aBrakeNotchToTravel(target.crh2BrakeNotch);
            double nextBrakeTravel = linearTravel(curBrakeTravel, dstBrakeTravel, dt);
            double nBrk = nextBrakeTravel <= 8.0 ? nextBrakeTravel : 8.0 + (nextBrakeTravel - 8.0) / 6.0;
            double nRev = linearTravel(crh2ReverserNotch, target.crh2ReverserNotch, dt);
            return new HandleState(target.power, target.brake, target.reverser, target.emergency,
                    nCrh1, nPow, nBrk, nRev, target.automatic);
        }

        public HandleState lerp(HandleState other, double t) {
            if (other == null) return this;
            double f = MathClamp.clamp(t, 0.0, 1.0);
            return new HandleState(
                    other.power, other.brake, other.reverser, other.emergency,
                    crh1Notch + (other.crh1Notch - crh1Notch) * f,
                    crh2PowerNotch + (other.crh2PowerNotch - crh2PowerNotch) * f,
                    crh2BrakeNotch + (other.crh2BrakeNotch - crh2BrakeNotch) * f,
                    crh2ReverserNotch + (other.crh2ReverserNotch - crh2ReverserNotch) * f,
                    other.automatic);
        }

        private static double finiteOrZero(double v) {
            return Double.isFinite(v) ? v : 0.0;
        }

        private static int clampInt(int v, int lo, int hi) {
            return Math.max(lo, Math.min(hi, v));
        }
    }

    public record PickedHandle(String controlId, double distance) {}

    public static final String CRH1A_HANDLE = "hexie:block/crh1a/driving_console/handle";
    public static final String CRH1A_BUTTON = "hexie:block/crh1a/driving_console/button";
    public static final String CRH1A_LEFT_DOOR_BUTTON = "hexie:block/crh1a/driving_console/left_door_button";
    public static final String CRH1A_RIGHT_DOOR_BUTTON = "hexie:block/crh1a/driving_console/right_door_button";
    public static final String CRH2A_POWER = "hexie:block/crh2a/nonstandard_driving_console/power";
    public static final String CRH2A_BRAKE = "hexie:block/crh2a/nonstandard_driving_console/brake";
    public static final String CRH2A_BRAKE_DOME = "hexie:block/crh2a/nonstandard_driving_console/brake_dome";
    public static final String CRH2A_REVERSER = "hexie:block/crh2a/nonstandard_driving_console/reverser";
    public static final String DMI_SHELL_GREY = "hexie:component/dmi/lkc_x_2000s";

    // Exact Ctcs2DmiDisplay.mainSurface() center offset in shell-local frame:
    // top-left (-0.106, +0.072, -0.0015), size (0.211328 x 0.158496) -> center (-0.000336, -0.007248, -0.0015)
    private static final Vec DMI_SCREEN_OFFSET = new Vec(-0.000336, -0.007248, -0.0015);

    private static final List<String> REQUIRED_MODELS = List.of(
            CRH1A_HANDLE, CRH1A_BUTTON, CRH1A_LEFT_DOOR_BUTTON, CRH1A_RIGHT_DOOR_BUTTON,
            CRH2A_POWER, CRH2A_BRAKE, CRH2A_BRAKE_DOME, CRH2A_REVERSER,
            DMI_SHELL_GREY
    );

    private DrivingConsoleVisualEmitter() {}

    public static List<String> allRequiredModelPaths() {
        return REQUIRED_MODELS;
    }

    /**
     * Verbatim {@code DrivingConsoleEntity} default display state for stationary world benches:
     * {@code speed = 0} with ZERO fake bench physics.
     */
    public static CabDisplayState staticBenchDisplayState() {
        return CabDisplayState.speedOnly(0.0);
    }

    /** Static test-bench DMI state matching legacy HeXie {@code DrivingConsoleEntity.displayState()}. */
    public static CabDisplayState staticBenchDisplayState(boolean automatic, double traction, double brake) {
        return staticBenchDisplayState(automatic, false, traction, brake);
    }

    public static CabDisplayState staticBenchDisplayState(boolean automatic, boolean shunting,
                                                           double traction, double brake) {
        return new CabDisplayState(0.0, Map.of(), new DmiState(
                DmiState.Mode.forDesk(automatic, shunting), null, -1, 0.0,
                Math.abs(traction), MathClamp.clamp(brake, 0.0, 1.0),
                "静态测试台", "", "", "", "", CtcsProfile.Profile.EMPTY, DmiSpeedReadings.limited(-1)));
    }

    /**
     * Emits animated 3D console handles, switches, and DMI housing in block-local space from a {@link HandleState}.
     * Standard {@link ConsoleKind#CRH2A_STANDARD} has {@link ControlSurface#EMPTY} (static desk only).
     */
    public static List<ModelPartRef> emitConsoleParts(ConsoleKind kind, Face facing, HandleState state) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) {
            return List.of();
        }
        HandleState s = state != null ? state : HandleState.NEUTRAL;
        return emitConsoleParts(kind, facing, s.toControlState(kind), s.toAnimation());
    }

    /**
     * Emits animated 3D console handles, switches, and DMI housing sampled from an authored {@link ControlState}
     * and {@link ControlSurface.AnimationSource} at {@code gameTime} (e.g. {@link VisualTravelTracker}).
     */
    public static List<ModelPartRef> emitConsoleParts(
            ConsoleKind kind, Face facing, ControlState controls,
            ControlSurface.AnimationSource animationSource, double gameTime) {
        ControlSurface.Animation anim = animationSource == null
                ? ControlSurface.Animation.AT_TARGET
                : (control, target) -> animationSource.visualTravel(control, target, gameTime);
        return emitConsoleParts(kind, facing, controls, anim);
    }

    /**
     * Emits ONLY the static 3D console sub-parts (unposed buttons such as CRH1A direction/door buttons and
     * mounted rigid DMI housing shells such as {@link #DMI_SHELL_GREY}) so callers can merge them directly
     * into the carriage's single static {@code bodyGid} group or a fixed {@code STATIC_WORLD} group.
     */
    public static List<ModelPartRef> emitConsoleStaticParts(ConsoleKind kind, Face facing) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) {
            return List.of();
        }
        ControlSurface surface = CabConsoleGeometry.surface(kind);
        if (surface.parts().isEmpty() && surface.mounts().isEmpty()) {
            return List.of();
        }
        Mat4 orient = ControlSurface.orientMatrix(facing);
        List<ModelPartRef> out = new ArrayList<>(4);
        for (ControlSurface.Part part : surface.parts()) {
            if (part.model() == null || part.pose() != null) continue;
            out.add(new ModelPartRef(part.model().toString(), "cutout", RenderPose.fromMat4(orient), InstanceParams.DEFAULT));
        }
        for (ControlSurface.Mount mount : surface.mounts()) {
            if (mount.module() == Ctcs2Panel.INSTANCE) {
                Mat4 shellMat = orient.mul(mount.transform());
                out.add(new ModelPartRef(DMI_SHELL_GREY, "solid", RenderPose.fromMat4(shellMat), InstanceParams.DEFAULT));
            }
        }
        return out;
    }

    /**
     * Emits ONLY the genuinely moving 3D console controls (handles/levers/domes with non-null pose functions)
     * in block-local space from a {@link HandleState}, excluding static buttons and DMI housings.
     */
    public static List<ModelPartRef> emitConsoleMovingParts(ConsoleKind kind, Face facing, HandleState state) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) {
            return List.of();
        }
        HandleState s = state != null ? state : HandleState.NEUTRAL;
        return emitConsoleMovingParts(kind, facing, s.toControlState(kind), s.toAnimation());
    }

    /**
     * Emits ONLY the genuinely moving 3D console controls directly from {@link CabConsoleGeometry#surface(ConsoleKind)}.
     */
    public static List<ModelPartRef> emitConsoleMovingParts(
            ConsoleKind kind, Face facing, ControlState controls, ControlSurface.Animation animation) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) {
            return List.of();
        }
        ControlSurface surface = CabConsoleGeometry.surface(kind);
        if (surface.parts().isEmpty()) {
            return List.of();
        }
        ControlState state = controls != null ? controls : ControlState.EMPTY;
        ControlSurface.Animation anim = animation != null ? animation : ControlSurface.Animation.AT_TARGET;
        Mat4 orient = ControlSurface.orientMatrix(facing);

        List<ModelPartRef> out = new ArrayList<>(surface.parts().size());
        for (ControlSurface.Part part : surface.parts()) {
            if (part.model() == null || part.pose() == null) continue;
            Mat4 transform = orient.mul(part.pose().at(state, anim));
            out.add(new ModelPartRef(part.model().toString(), "cutout", RenderPose.fromMat4(transform), InstanceParams.DEFAULT));
        }
        return out;
    }

    /**
     * Emits all 3D console parts (both moving handles and static buttons/DMI housing) directly from
     * {@link CabConsoleGeometry#surface(ConsoleKind)} for compatibility callers and tests.
     */
    public static List<ModelPartRef> emitConsoleParts(
            ConsoleKind kind, Face facing, ControlState controls, ControlSurface.Animation animation) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) {
            return List.of();
        }
        List<ModelPartRef> moving = emitConsoleMovingParts(kind, facing, controls, animation);
        List<ModelPartRef> rigid = emitConsoleStaticParts(kind, facing);
        if (rigid.isEmpty()) return moving;
        if (moving.isEmpty()) return rigid;
        List<ModelPartRef> out = new ArrayList<>(moving.size() + rigid.size());
        out.addAll(moving);
        out.addAll(rigid);
        return out;
    }

    /**
     * Emits the glowing 800x600 CTCS2-200H LCD {@link VectorTextSurface} mounted directly onto the
     * CRH1A sloped console panel or CRH2A_NONSTANDARD DMI housing (Channel B).
     * Returns {@code null} for {@link ConsoleKind#CRH2A_STANDARD} (which has no 3D DMI).
     */
    public static VectorTextSurface emitConsoleDmiSurface(String surfaceId, long ownerGroupId, long revision,
                                                          Cell cell, Face facing, ConsoleKind kind,
                                                          CabDisplayState displayState, int rangeM) {
        return emitConsoleDmiSurface(surfaceId, ownerGroupId, revision, cell, facing, kind, displayState, rangeM, 0L);
    }

    public static VectorTextSurface emitConsoleDmiSurface(String surfaceId, long ownerGroupId, long revision,
                                                          Cell cell, Face facing, ConsoleKind kind,
                                                          CabDisplayState displayState, int rangeM, long gameTick) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD) {
            return null;
        }
        Mat4 mount = CabConsoleGeometry.dmiMountTransform(kind);
        if (mount == null) return null;
        // The housing and the panel's hit targets use the same rigid mount. LCD dimensions
        // and its inset are authored in metres relative to the front centre of the housing.
        Mat4 screenMat = Mat4.translation(cell.x(), cell.y(), cell.z())
                .mul(ControlSurface.orientMatrix(facing))
                .mul(mount)
                .mul(Mat4.translation(DMI_SCREEN_OFFSET));
        return Ctcs2DmiSurface.buildSurface(surfaceId, ownerGroupId, revision, RenderPose.fromMat4(screenMat),
                displayState != null ? displayState : staticBenchDisplayState(), rangeM, gameTick);
    }

    /**
     * Exact triangulated 3D handle &amp; DMI button raycaster at neutral handle pose (delegates strictly
     * to {@link CabConsoleGeometry} with {@code geometry.body} occlusion).
     */
    public static Optional<PickedHandle> pickHandle(ConsoleKind kind, Face facing, Cell cell,
                                                    Vec rayOrigin, Vec rayUnitDir, double maxDist) {
        return pickHandle(kind, facing, cell, rayOrigin, rayUnitDir, maxDist, HandleState.NEUTRAL);
    }

    /**
     * Live-pose exact triangulated 3D handle, clickable {@code brake_dome}, direction button, and mounted
     * {@link Ctcs2Panel.Button#DISPLAY_SWITCH} raycaster with exact {@code geometry.body} occlusion ({@code 1e-9}).
     */
    public static Optional<PickedHandle> pickHandle(ConsoleKind kind, Face facing, Cell cell,
                                                    Vec rayOrigin, Vec rayUnitDir, double maxDist,
                                                    HandleState state) {
        if (kind == null || kind == ConsoleKind.CRH2A_STANDARD || cell == null
                || rayOrigin == null || rayUnitDir == null) {
            return Optional.empty();
        }
        HandleState s = state == null ? HandleState.NEUTRAL : state;
        return pickControl(kind, facing, cell, new SurfaceRay(rayOrigin, rayUnitDir),
                maxDist, s.toControlState(kind), s.toAnimation())
                .map(hit -> new PickedHandle(hit.control().id(), hit.distance()));
    }

    /** Full-detail control ray pick delegating to {@link CabConsoleGeometry#pickLocal}. */
    public static Optional<CabConsoleGeometry.ControlHit> pickControl(
            ConsoleKind kind, Face facing, Cell cell, SurfaceRay hostSpaceRay, double maxDist,
            ControlState controls, ControlSurface.Animation animation) {
        return CabConsoleGeometry.pickLocal(kind, facing, cell, hostSpaceRay, maxDist, controls, animation);
    }
}
