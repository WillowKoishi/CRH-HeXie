package willow.train.hexie.running.dynamics;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/** Verbatim pure-Java port of original {@code H:\hexie} {@code TractionPowerSources}. */
public final class TractionPowerSources {
    private static final List<Predicate<?>> SOURCES = new CopyOnWriteArrayList<>();

    private TractionPowerSources() {}

    /** Register in common setup; for contact-only wires, touching the wire is enough. */
    public static <T> void register(Predicate<T> source) {
        SOURCES.add(Objects.requireNonNull(source));
    }

    public static boolean hasSources() {
        return !SOURCES.isEmpty();
    }

    /** The active train backend supplies the same carriage type to registration and dispatch. */
    @SuppressWarnings("unchecked")
    public static <T> boolean isPowered(T carriage) {
        for (var source : SOURCES) {
            if (((Predicate<T>) source).test(carriage)) return true;
        }
        return false;
    }

    public static void clear() {
        SOURCES.clear();
    }
}
