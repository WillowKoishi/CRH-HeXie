package willow.train.hexie.traincontrol.customconsole;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.traincontrol.cab.ControlSurface;
import willow.train.hexie.traincontrol.customconsole.CustomConsoleConfig.*;

/**
 * Pure-Java runtime evaluator for the Customizable Driving Console:
 * <ul>
 *   <li>Computes normalized train command aggregates from all {@link OutputMode#TRAIN} controls;</li>
 *   <li>Computes live 16-channel SableWire analog strengths ({@code int[16]}) AND Create Wireless Redstone
 *       frequency strengths from all {@link OutputMode#REDSTONE} controls;</li>
 *   <li>Handles spring-return handle notches ({@code returnTo}) and button press modes ({@code 按动} / {@code 自锁});</li>
 *   <li>Provides 3D ray picking against placed handles, buttons, and DMIs for both driving and editing.</li>
 * </ul>
 */
public final class CustomConsoleRuntime {

    public record CreateFreqKey(String item1, String item2) {
        public CreateFreqKey {
            item1 = item1 == null ? "" : item1;
            item2 = item2 == null ? "" : item2;
        }
    }

    public record RedstoneSnapshot(
            int[] sableChannels,
            Map<CreateFreqKey, Integer> createWireless
    ) {
        public static final RedstoneSnapshot EMPTY = new RedstoneSnapshot(new int[16], Map.of());

        public RedstoneSnapshot {
            int[] copy = new int[CustomConsoleConfig.SABLE_CHANNEL_COUNT];
            if (sableChannels != null) {
                for (int i = 0; i < Math.min(copy.length, sableChannels.length); i++) {
                    copy[i] = MathClamp.clamp(sableChannels[i], 0, 15);
                }
            }
            sableChannels = copy;
            createWireless = createWireless == null ? Map.of() : Map.copyOf(createWireless);
        }

        public int sableChannel(int channel1to16) {
            if (channel1to16 < 1 || channel1to16 > CustomConsoleConfig.SABLE_CHANNEL_COUNT) return 0;
            return sableChannels[channel1to16 - 1];
        }

        public int[] sableChannelsCopy() {
            return sableChannels.clone();
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof RedstoneSnapshot that
                    && Arrays.equals(sableChannels, that.sableChannels)
                    && createWireless.equals(that.createWireless);
        }

        @Override
        public int hashCode() {
            return 31 * Arrays.hashCode(sableChannels) + createWireless.hashCode();
        }
    }

    public record TrainOutputSnapshot(
            double power,
            double serviceBrake,
            int reverser,
            boolean emergencyBrake,
            boolean parkingBrake,
            boolean automatic,
            boolean headlight,
            boolean wiper,
            boolean pantograph,
            boolean couplerCover,
            boolean hornHigh,
            boolean hornLow,
            boolean doorLeftActive,
            boolean doorRightActive
    ) {
        public static final TrainOutputSnapshot NEUTRAL = new TrainOutputSnapshot(
                0.0, 0.0, 0, false, false, false, false, false, false, false, false, false, false, false);
    }

    public record PickedControl(PlacedControl control, double distance, Vec hitPointLocal) {}

    public record PickedSeat(PlacedSeat seat, int index, double distance, Vec hitPointLocal) {}

    private CustomConsoleRuntime() {}

    /** Initializes default control values map for a newly configured console. */
    public static Map<String, Integer> defaultControlValues(CustomConsoleConfig config) {
        if (config == null || config.controls().isEmpty()) return Map.of();
        Map<String, Integer> values = new LinkedHashMap<>();
        for (PlacedControl c : config.controls()) {
            if (c.kind() == ControlKind.HANDLE) {
                values.put(c.uid(), c.defaultNotch());
            } else if (c.kind() == ControlKind.BUTTON) {
                values.put(c.uid(), 0);
            }
        }
        return values;
    }

    /** Sanitizes existing control values against a possibly edited config (preserving matching UIDs). */
    public static Map<String, Integer> normalizeValues(CustomConsoleConfig config, Map<String, Integer> current) {
        if (config == null || config.controls().isEmpty()) return Map.of();
        Map<String, Integer> src = current != null ? current : Map.of();
        Map<String, Integer> out = new LinkedHashMap<>();
        for (PlacedControl c : config.controls()) {
            if (c.kind() == ControlKind.HANDLE) {
                int v = src.getOrDefault(c.uid(), c.defaultNotch());
                out.put(c.uid(), MathClamp.clamp(v, 0, Math.max(0, c.notches().size() - 1)));
            } else if (c.kind() == ControlKind.BUTTON) {
                int v = src.getOrDefault(c.uid(), 0);
                out.put(c.uid(), v != 0 ? 1 : 0);
            }
        }
        return out;
    }

    /**
     * Applies an operation (press / step / set / release) on one control, respecting handle notch bounds,
     * spring-return targets, and button {@code 按动}/{@code 自锁} rules.
     */
    public static Map<String, Integer> applyOperation(
            CustomConsoleConfig config,
            Map<String, Integer> current,
            String controlUid,
            int valueOrDelta,
            boolean isRelease,
            boolean isStepDelta) {
        Map<String, Integer> next = new LinkedHashMap<>(normalizeValues(config, current));
        if (config == null || controlUid == null) return next;
        PlacedControl ctrl = config.findControl(controlUid);
        if (ctrl == null) return next;

        if (ctrl.kind() == ControlKind.HANDLE) {
            int maxIdx = Math.max(0, ctrl.notches().size() - 1);
            int curIdx = MathClamp.clamp(next.getOrDefault(controlUid, ctrl.defaultNotch()), 0, maxIdx);
            if (isRelease) {
                NotchSpec notch = ctrl.notches().get(curIdx);
                if (notch.returnTo() >= 0 && notch.returnTo() <= maxIdx) {
                    next.put(controlUid, notch.returnTo());
                }
            } else if (isStepDelta) {
                // Single-key toggle convenience for 2-notch toggle switches when valueOrDelta == 0
                if (ctrl.notches().size() == 2 && valueOrDelta == 0) {
                    next.put(controlUid, curIdx == 0 ? 1 : 0);
                } else {
                    next.put(controlUid, MathClamp.clamp(curIdx + valueOrDelta, 0, maxIdx));
                }
            } else {
                next.put(controlUid, MathClamp.clamp(valueOrDelta, 0, maxIdx));
            }
        } else if (ctrl.kind() == ControlKind.BUTTON) {
            int curVal = next.getOrDefault(controlUid, 0);
            if (ctrl.pressMode() == ButtonPressMode.MOMENTARY) {
                next.put(controlUid, isRelease ? 0 : (valueOrDelta != 0 ? 1 : 0));
            } else {
                // LATCH (自锁): toggle on press, ignore release
                if (!isRelease) {
                    next.put(controlUid, curVal == 0 ? 1 : 0);
                }
            }
        }
        return next;
    }

    /** Evaluates all controls when the console is in {@link OutputMode#REDSTONE} mode; always empty in {@link OutputMode#TRAIN} mode. */
    public static RedstoneSnapshot evaluateRedstone(CustomConsoleConfig config, Map<String, Integer> values) {
        if (config == null || config.controls().isEmpty() || !config.isRedstoneMode()) return RedstoneSnapshot.EMPTY;
        Map<String, Integer> vals = values != null ? values : Map.of();
        int[] sable = new int[CustomConsoleConfig.SABLE_CHANNEL_COUNT];
        Map<CreateFreqKey, Integer> createMap = new LinkedHashMap<>();

        for (PlacedControl ctrl : config.controls()) {
            if (ctrl.kind() == ControlKind.HANDLE && !ctrl.notches().isEmpty()) {
                int idx = MathClamp.clamp(vals.getOrDefault(ctrl.uid(), ctrl.defaultNotch()), 0, ctrl.notches().size() - 1);
                // Register all referenced Create frequencies with at least 0 so releasing drops signal cleanly
                for (NotchSpec n : ctrl.notches()) {
                    for (RedstoneBinding b : n.bindings()) {
                        if (b instanceof CreateLinkBinding cl) {
                            createMap.putIfAbsent(new CreateFreqKey(cl.freqItem1(), cl.freqItem2()), 0);
                        }
                    }
                }
                applyBindings(ctrl.notches().get(idx).bindings(), sable, createMap);
            } else if (ctrl.kind() == ControlKind.BUTTON) {
                for (RedstoneBinding b : ctrl.buttonBindings()) {
                    if (b instanceof CreateLinkBinding cl) {
                        createMap.putIfAbsent(new CreateFreqKey(cl.freqItem1(), cl.freqItem2()), 0);
                    }
                }
                boolean active = vals.getOrDefault(ctrl.uid(), 0) != 0;
                if (active) {
                    applyBindings(ctrl.buttonBindings(), sable, createMap);
                }
            }
        }
        return new RedstoneSnapshot(sable, createMap);
    }

    private static void applyBindings(
            List<RedstoneBinding> bindings, int[] sable, Map<CreateFreqKey, Integer> createMap) {
        for (RedstoneBinding b : bindings) {
            if (b instanceof SableChannelBinding sb) {
                int idx = sb.channel() - 1;
                if (idx >= 0 && idx < sable.length) {
                    sable[idx] = Math.max(sable[idx], sb.strength());
                }
            } else if (b instanceof CreateLinkBinding cl) {
                CreateFreqKey key = new CreateFreqKey(cl.freqItem1(), cl.freqItem2());
                createMap.merge(key, cl.strength(), Math::max);
            }
        }
    }

    /**
     * Evaluates all controls when the console is in {@link OutputMode#TRAIN} mode; always neutral in
     * {@link OutputMode#REDSTONE} mode.
     *
     * <p>When multiple controls simultaneously output the same analog demand ({@link TrainAction#TRACTION}
     * or {@link TrainAction#SERVICE_BRAKE}), their active outputs are averaged so dual-handle desks combine
     * smoothly. Safety-critical {@link TrainAction#EMERGENCY_BRAKE} and {@link TrainAction#PARKING_BRAKE}
     * are strictly unaffected (logical OR — any single trigger engages full protection immediately).</p>
     */
    public static TrainOutputSnapshot evaluateTrain(CustomConsoleConfig config, Map<String, Integer> values) {
        if (config == null || config.controls().isEmpty() || !config.isTrainMode()) return TrainOutputSnapshot.NEUTRAL;
        Map<String, Integer> vals = values != null ? values : Map.of();

        double tractionSum = 0.0;
        int tractionCount = 0;
        double brakeSum = 0.0;
        int brakeCount = 0;
        int fwdVotes = 0;
        int revVotes = 0;
        boolean toggleDir = false;
        boolean emergency = false;
        boolean parking = false;
        boolean automatic = false;
        boolean headlight = false;
        boolean wiper = false;
        boolean pantograph = false;
        boolean couplerCover = false;
        boolean hornHigh = false;
        boolean hornLow = false;
        boolean doorLeft = false;
        boolean doorRight = false;

        for (PlacedControl ctrl : config.controls()) {
            TrainAction action = TrainAction.NONE;
            double param = 1.0;
            if (ctrl.kind() == ControlKind.HANDLE && !ctrl.notches().isEmpty()) {
                int idx = MathClamp.clamp(vals.getOrDefault(ctrl.uid(), ctrl.defaultNotch()), 0, ctrl.notches().size() - 1);
                NotchSpec notch = ctrl.notches().get(idx);
                action = notch.action();
                param = notch.param();
            } else if (ctrl.kind() == ControlKind.BUTTON) {
                boolean active = vals.getOrDefault(ctrl.uid(), 0) != 0;
                if (!active) continue;
                action = ctrl.buttonAction();
                param = ctrl.buttonParam();
            }
            // Both handles and buttons support ALL train outputs identically!
            switch (action) {
                case TRACTION -> {
                    tractionSum += MathClamp.clamp(param, 0.0, 1.0);
                    tractionCount++;
                }
                case SERVICE_BRAKE -> {
                    brakeSum += MathClamp.clamp(param, 0.0, 1.0);
                    brakeCount++;
                }
                case EMERGENCY_BRAKE -> emergency = true;
                case PARKING_BRAKE -> parking = true;
                case REVERSER_FWD -> fwdVotes++;
                case REVERSER_REV -> revVotes++;
                case REVERSER_OFF -> {}
                case DIRECTION_TOGGLE -> toggleDir = !toggleDir;
                case MODE_AUTO -> automatic = true;
                case MODE_MANUAL -> automatic = false;
                case MODE_AUTO_TOGGLE -> automatic = !automatic;
                case HEADLIGHT_ON -> headlight = true;
                case HEADLIGHT_OFF -> headlight = false;
                case HEADLIGHT_TOGGLE -> headlight = !headlight;
                case WIPER_ON -> wiper = true;
                case WIPER_OFF -> wiper = false;
                case WIPER_TOGGLE -> wiper = !wiper;
                case PANTOGRAPH_UP -> pantograph = true;
                case PANTOGRAPH_DOWN -> pantograph = false;
                case PANTOGRAPH_TOGGLE -> pantograph = !pantograph;
                case COUPLER_COVER_OPEN -> couplerCover = true;
                case COUPLER_COVER_CLOSE -> couplerCover = false;
                case COUPLER_COVER_TOGGLE -> couplerCover = !couplerCover;
                case HORN_HIGH -> hornHigh = true;
                case HORN_LOW -> hornLow = true;
                case DOOR_LEFT -> doorLeft = true;
                case DOOR_RIGHT -> doorRight = true;
                default -> {}
            }
        }
        double power = tractionCount > 0 ? MathClamp.clamp(tractionSum / tractionCount, 0.0, 1.0) : 0.0;
        double serviceBrake = brakeCount > 0 ? MathClamp.clamp(brakeSum / brakeCount, 0.0, 1.0) : 0.0;
        int reverser = Integer.compare(fwdVotes, revVotes);
        if (toggleDir) {
            reverser = reverser == -1 ? 1 : -1;
        }
        return new TrainOutputSnapshot(power, serviceBrake, reverser, emergency, parking, automatic,
                headlight, wiper, pantograph, couplerCover, hornHigh, hornLow, doorLeft, doorRight);
    }

    /**
     * Picks the closest placed control hit by a ray in console-local NORTH space (works for both
     * 3D editor selection and live in-world cab interaction via {@link ControlSurface#orientMatrix}).
     */
    public static Optional<PickedControl> pickLocalNorth(
            CustomConsoleConfig config, Vec rayOriginNorth, Vec rayDirNorth, double maxDist) {
        if (config == null || config.controls().isEmpty() || rayOriginNorth == null || rayDirNorth == null) {
            return Optional.empty();
        }
        double dirLen = rayDirNorth.length();
        if (dirLen < 1e-8) return Optional.empty();
        Vec dir = new Vec(rayDirNorth.x() / dirLen, rayDirNorth.y() / dirLen, rayDirNorth.z() / dirLen);

        double bestDist = maxDist;
        PlacedControl best = null;
        Vec bestHit = null;

        for (PlacedControl ctrl : config.controls()) {
            CustomConsoleCatalog.ControlPartDef def = CustomConsoleCatalog.controlPart(ctrl.partId());
            double s = ctrl.scale();
            double radius = Math.max(0.035, def.pickRadiusM() * s);
            double height = Math.max(0.035, def.pickHeightM() * s);
            // Bounding sphere centered slightly proud along normal
            Vec center = ctrl.kind() == ControlKind.DMI
                    ? ctrl.pos()
                    : new Vec(
                            ctrl.pos().x() + ctrl.normal().x() * (height * 0.45),
                            ctrl.pos().y() + ctrl.normal().y() * (height * 0.45),
                            ctrl.pos().z() + ctrl.normal().z() * (height * 0.45));
            double hitR = ctrl.kind() == ControlKind.DMI
                    ? Math.max(radius, 0.16 * s)
                    : Math.max(radius, height * 0.65);

            double t = intersectSphere(rayOriginNorth, dir, center, hitR);
            if (t > 1e-4 && t < bestDist) {
                bestDist = t;
                best = ctrl;
                bestHit = new Vec(
                        rayOriginNorth.x() + dir.x() * t,
                        rayOriginNorth.y() + dir.y() * t,
                        rayOriginNorth.z() + dir.z() * t);
            }
        }
        return best == null ? Optional.empty() : Optional.of(new PickedControl(best, bestDist, bestHit));
    }

    /** Picks a placed control using a world-space or carriage-space ray against the console at {@code (cell, facing)}. */
    public static Optional<PickedControl> pickWorld(
            CustomConsoleConfig config, Face facing, Cell cell, SurfaceRay ray, double maxDist) {
        if (config == null || cell == null || ray == null) return Optional.empty();
        Vec localOrigin = ray.origin().subtract(new Vec(cell.x(), cell.y(), cell.z()));
        Mat4 invOrient = ControlSurface.orientMatrix(oppositeHorizontal(facing));
        // For orthogonal rotations around (0.5, 0, 0.5): inverse of CW rotation by k steps is rotation by (4 - k) steps.
        Vec northOrigin = invOrient.transformPosition(localOrigin);
        Vec northDir = invOrient.transformDirection(ray.direction());
        return pickLocalNorth(config, northOrigin, northDir, maxDist);
    }

    /** Transforms a world-space ray into console-local NORTH space (for raw-mesh placement raycasting in the 3D editor). */
    public static SurfaceRay worldRayToNorthLocal(Face facing, Cell cell, Vec worldOrigin, Vec worldDir) {
        Objects.requireNonNull(cell, "cell");
        Vec localOrigin = worldOrigin.subtract(new Vec(cell.x(), cell.y(), cell.z()));
        Mat4 invOrient = ControlSurface.orientMatrix(oppositeHorizontal(facing));
        return new SurfaceRay(invOrient.transformPosition(localOrigin), invOrient.transformDirection(worldDir));
    }

    /** Inverse horizontal orientation around {@code (0.5, y, 0.5)} matching {@link ControlSurface#orientMatrix}. */
    public static Face oppositeHorizontal(Face facing) {
        if (facing == null) return Face.NORTH;
        return switch (facing) {
            case EAST -> Face.WEST;
            case WEST -> Face.EAST;
            case SOUTH -> Face.SOUTH;
            default -> Face.NORTH;
        };
    }

    /** Picks a placed driver seat using a NORTH-local ray against each seat's oriented bounding box. */
    public static Optional<PickedSeat> pickSeatLocalNorth(
            CustomConsoleConfig config, Vec rayOriginNorth, Vec rayDirNorth, double maxDist) {
        if (config == null || config.seats().isEmpty() || rayOriginNorth == null || rayDirNorth == null) {
            return Optional.empty();
        }
        double dirLen = rayDirNorth.length();
        if (dirLen < 1e-8) return Optional.empty();
        Vec dir = new Vec(rayDirNorth.x() / dirLen, rayDirNorth.y() / dirLen, rayDirNorth.z() / dirLen);

        double bestDist = maxDist;
        PickedSeat best = null;
        List<PlacedSeat> seats = config.seats();
        for (int i = 0; i < seats.size(); i++) {
            PlacedSeat s = seats.get(i);
            CustomConsoleCatalog.SeatStyleDef def = CustomConsoleCatalog.seatStyle(s.seatStyleId());
            double rad = Math.toRadians(-s.yawDeg());
            double cos = Math.cos(rad), sin = Math.sin(rad);
            Vec relO = rayOriginNorth.subtract(s.pos());
            Vec localO = new Vec(relO.x() * cos + relO.z() * sin, relO.y(), -relO.x() * sin + relO.z() * cos);
            Vec localD = new Vec(dir.x() * cos + dir.z() * sin, dir.y(), -dir.x() * sin + dir.z() * cos);
            double t = intersectAabb(localO, localD,
                    -def.halfWidthM(), 0.0, -def.halfDepthM(),
                    def.halfWidthM(), def.heightM(), def.halfDepthM());
            if (t > 1e-4 && t < bestDist) {
                bestDist = t;
                Vec hitNorth = new Vec(
                        rayOriginNorth.x() + dir.x() * t,
                        rayOriginNorth.y() + dir.y() * t,
                        rayOriginNorth.z() + dir.z() * t);
                best = new PickedSeat(s, i, t, hitNorth);
            }
        }
        return Optional.ofNullable(best);
    }

    /** Picks a placed driver seat using a world-space or carriage-space ray against the console at {@code (cell, facing)}. */
    public static Optional<PickedSeat> pickSeatWorld(
            CustomConsoleConfig config, Face facing, Cell cell, SurfaceRay ray, double maxDist) {
        if (config == null || config.seats().isEmpty() || cell == null || ray == null) return Optional.empty();
        Vec localOrigin = ray.origin().subtract(new Vec(cell.x(), cell.y(), cell.z()));
        Mat4 invOrient = ControlSurface.orientMatrix(oppositeHorizontal(facing));
        Vec northOrigin = invOrient.transformPosition(localOrigin);
        Vec northDir = invOrient.transformDirection(ray.direction());
        return pickSeatLocalNorth(config, northOrigin, northDir, maxDist);
    }

    /** Computes the world/carriage-space anchor position of {@code seat} on the console at {@code (cell, facing)}. */
    public static Vec seatWorldPosition(Face facing, Cell cell, PlacedSeat seat) {
        Mat4 orient = ControlSurface.orientMatrix(facing);
        Vec local = orient.transformPosition(seat.pos());
        return new Vec(cell.x() + local.x(), cell.y() + local.y(), cell.z() + local.z());
    }

    private static double intersectAabb(
            Vec ro, Vec rd, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double tMin = 0.0;
        double tMax = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            double o = axis == 0 ? ro.x() : (axis == 1 ? ro.y() : ro.z());
            double d = axis == 0 ? rd.x() : (axis == 1 ? rd.y() : rd.z());
            double lo = axis == 0 ? minX : (axis == 1 ? minY : minZ);
            double hi = axis == 0 ? maxX : (axis == 1 ? maxY : maxZ);
            if (Math.abs(d) < 1e-9) {
                if (o < lo || o > hi) return -1.0;
            } else {
                double t1 = (lo - o) / d;
                double t2 = (hi - o) / d;
                if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
                if (t1 > tMin) tMin = t1;
                if (t2 < tMax) tMax = t2;
                if (tMin > tMax) return -1.0;
            }
        }
        return tMin > 1e-4 ? tMin : (tMax > 1e-4 ? tMax : -1.0);
    }

    private static double intersectSphere(Vec ro, Vec rd, Vec center, double r) {
        Vec oc = ro.subtract(center);
        double b = oc.dot(rd);
        double c = oc.dot(oc) - r * r;
        double disc = b * b - c;
        if (disc < 0.0) return -1.0;
        double sq = Math.sqrt(disc);
        double t0 = -b - sq;
        if (t0 > 1e-4) return t0;
        double t1 = -b + sq;
        return t1 > 1e-4 ? t1 : -1.0;
    }
}
