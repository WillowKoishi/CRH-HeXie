package willow.train.hexie.compat.create.signal;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import willow.train.hexie.track.engine.Id;
import willow.train.hexie.track.spi.SignalState;
import willow.train.hexie.track.spi.SignalState.ClearanceKind;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.Occupancy;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.Section;

/** Simulated Create cab codes and the matching per-boundary lamp indications. */
public enum CreateSignalCode {
    UNKNOWN, HU, U, LU, L, L2, L3, L4, L5;

    private static final Id SYSTEM = new Id("create", "simulated");

    record Reading(CreateSignalCode code, double stopM) {
        SignalState signal(long id) {
            boolean stop = Double.isFinite(stopM);
            ClearanceKind clearance = stop ? (code == HU ? ClearanceKind.STOP : ClearanceKind.APPROACH_STOP)
                    : code == UNKNOWN ? ClearanceKind.UNKNOWN : ClearanceKind.CLEAR;
            return new SignalState(id, clearance, Double.NaN, stop ? 0 : Double.NaN, stopM, stopM,
                    SYSTEM, code.name(), Map.of("codeFamily", "CN"));
        }
    }

    static List<Reading> readings(List<Section> sections) {
        if (sections.isEmpty()) return List.of();
        // Walking backwards gives every lamp and the train the same first obstacle in one pass.
        var result = new Reading[sections.size()];
        var clear = new HashSet<String>();
        double stop = Double.NaN;
        boolean chained = false, unknown = false;
        for (int i = sections.size() - 1; i >= 0; i--) {
            var section = sections.get(i);
            if (section.occupancy() == Occupancy.BLOCKED) {
                chained = true;
                unknown = false;
                clear.clear();
            } else {
                chained &= section.linked();
                if (section.occupancy() == Occupancy.UNKNOWN) {
                    unknown = true;
                    clear.clear();
                } else if (!chained && clear.size() < 7) {
                    clear.add(section.id());
                }
            }
            // A blocked exit protects the entrance of the entire chain of cross signals.
            if (chained) stop = section.distanceM();
            result[i] = new Reading(code(clear.size(), unknown, Double.isFinite(stop)), stop);
        }
        return List.of(result);
    }

    private static CreateSignalCode code(int clear, boolean unknown, boolean stopped) {
        if (clear >= 7) return L5;
        if (unknown) return UNKNOWN;
        if (!stopped) return L;
        return switch (clear) {
            case 0 -> HU;
            case 1 -> U;
            case 2 -> LU;
            case 3 -> L;
            case 4 -> L2;
            case 5 -> L3;
            default -> L4;
        };
    }
}
