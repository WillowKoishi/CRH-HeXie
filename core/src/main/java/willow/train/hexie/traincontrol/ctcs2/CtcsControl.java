package willow.train.hexie.traincontrol.ctcs2;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import willow.train.hexie.track.spi.SignalState;
import willow.train.hexie.traincontrol.cab.CtcsProfile;
import willow.train.hexie.traincontrol.cab.CtcsProfile.Code;
import willow.train.hexie.traincontrol.cab.CtcsProfile.SpeedTarget;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.Occupancy;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.RouteObservation;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.Section;

/** On-board decoding. A cab transmission and a protected section can coexist on the same track. */
public final class CtcsControl {
    private CtcsControl() {}

    private static final Map<String, Code> NATIONAL_CODES = nationalCodes();

    private static Map<String, Code> nationalCodes() {
        var codes = new HashMap<String, Code>();
        for (Code code : Code.values()) codes.put(code.name(), code);
        for (String value : List.of("25.7", "25.7HZ", "25.7 HZ")) codes.put(value, Code.HZ_25_7);
        for (String value : List.of("27.9", "27.9HZ", "27.9 HZ")) codes.put(value, Code.HZ_27_9);
        for (String value : List.of("", "NONE", "无码")) codes.put(value, Code.NO_CODE);
        return Map.copyOf(codes);
    }

    public static CtcsProfile.Profile decode(RouteObservation route) {
        var targets = new LinkedHashSet<SpeedTarget>();
        for (var restriction : route.speedRestrictions()) {
            targets.add(new SpeedTarget(restriction.distanceM(), restriction.speedKmh()));
        }
        SignalState signal = route.signal();
        Code code = decodeSections(route.sections(), targets, signal == null);
        if (signal != null) {
            // An unrecognised transmission stays unknown even if the local blocks look clear.
            code = receivedCode(signal);
            if (Double.isFinite(signal.targetDistanceM())) {
                // The on-board system supplies the turnout speed. A lower route or signal value still applies.
                double turnoutKmh = switch (code) {
                    case UU, U2 -> 45;
                    case UUS, U2S -> 80;
                    default -> -1;
                };
                if (turnoutKmh >= 0) targets.add(new SpeedTarget(signal.targetDistanceM(), turnoutKmh));
            }
            if (Double.isFinite(signal.targetDistanceM()) && Double.isFinite(signal.targetSpeedMps())) {
                targets.add(new SpeedTarget(signal.targetDistanceM(), signal.targetSpeedMps() * 3.6));
            }
            if (Double.isFinite(signal.movementAuthorityM())) {
                targets.add(new SpeedTarget(signal.movementAuthorityM(), 0));
            }
        }
        return new CtcsProfile.Profile(code, List.copyOf(targets));
    }

    private static boolean isNationalCode(SignalState signal) {
        return "CN".equals(signal.attributes().get("codeFamily"));
    }

    private static Code receivedCode(SignalState signal) {
        // Code interpretation is tied to the coding scheme, never a list of installed mods.
        if (!isNationalCode(signal)) {
            return switch (signal.clearance()) {
                case CLEAR -> Code.L;
                case STOP -> Code.HU;
                default -> Code.UNKNOWN;
            };
        }
        return NATIONAL_CODES.getOrDefault(signal.aspectCode().strip().toUpperCase(Locale.ROOT), Code.UNKNOWN);
    }

    private static Code decodeSections(List<Section> sections, Set<SpeedTarget> targets, boolean deriveCode) {
        var seen = deriveCode ? new HashSet<String>() : null;
        int clear = 0, chainClear = 0;
        double chainStart = -1, previous = -1;
        boolean unknown = false, stopped = false;
        for (var section : sections) {
            if (section.distanceM() < previous) throw new IllegalArgumentException("Unordered blocks");
            previous = section.distanceM();
            if (section.linked() && chainStart < 0) {
                chainStart = section.distanceM();
                chainClear = clear;
            }
            if (section.occupancy() == Occupancy.BLOCKED) {
                targets.add(new SpeedTarget(chainStart < 0 ? section.distanceM() : chainStart, 0));
                if (chainStart >= 0) clear = chainClear;
                stopped = true;
                break;
            }
            if (section.occupancy() == Occupancy.UNKNOWN) unknown = true;
            if (deriveCode && !unknown && seen.add(section.id())) clear++;
            if (!section.linked()) chainStart = -1;
        }
        if (!deriveCode) return Code.UNKNOWN;
        return clear >= 7 ? Code.L5
                : !stopped && !unknown && clear > 0 ? Code.L
                : stopped && !unknown ? switch (clear) {
            case 0 -> Code.HU;
            case 1 -> Code.U;
            case 2 -> Code.LU;
            case 3 -> Code.L;
            case 4 -> Code.L2;
            case 5 -> Code.L3;
            case 6 -> Code.L4;
            default -> Code.UNKNOWN;
        } : Code.UNKNOWN;
    }
}
