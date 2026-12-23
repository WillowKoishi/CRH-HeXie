package willow.train.hexie.compat.create.blocks;

import com.simibubi.create.content.trains.signal.SignalBlockEntity;
import com.simibubi.create.content.trains.signal.SignalBlockEntity.SignalState;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import willow.train.hexie.compat.create.signal.CreateSignalCode;

/** Per-direction, per-boundary CTCS display aspect observations for Create signals. */
public final class CreateSignalAspects {
    public static final long DEFAULT_TTL_TICKS = 14L;

    public record Lamp(UUID boundary, boolean primary, double distanceM, CreateSignalCode code) {}

    private record Frame(long tick, long expiresAtTick, List<Lamp> lamps) {}

    private static final Map<MinecraftServer, Observations> FRAMES = new WeakHashMap<>();

    private CreateSignalAspects() {}

    public static void publish(ServerLevel level, UUID train, List<Lamp> lamps) {
        publish(level, train, lamps, DEFAULT_TTL_TICKS);
    }

    public static void publish(ServerLevel level, UUID train, List<Lamp> lamps, long ttlTicks) {
        var observations = FRAMES.computeIfAbsent(level.getServer(), ignored -> new Observations());
        observations.publish(level.getServer().getTickCount(), train, lamps, Math.max(2L, ttlTicks));
    }

    public static CreateSignalCode read(SignalBlockEntity be) {
        if (!(be.getLevel() instanceof ServerLevel level)) {
            return CreateSignalCode.UNKNOWN;
        }
        var boundary = be.getSignal();
        if (boundary == null) {
            return CreateSignalCode.UNKNOWN;
        }
        boolean primary = boundary.blockEntities.getFirst().containsKey(be.getBlockPos());
        if (!primary && !boundary.blockEntities.getSecond().containsKey(be.getBlockPos())) {
            return CreateSignalCode.UNKNOWN;
        }
        var observations = FRAMES.get(level.getServer());
        return observations == null ? CreateSignalCode.UNKNOWN
                : observations.read(boundary.id, primary, level.getServer().getTickCount());
    }

    public static SignalState visibleState(SignalBlockEntity be, SignalState nativeState) {
        if (be.getLevel() == null || !be.getLevel().isClientSide()
                || !(be instanceof CreateSignalAspect aspect)) {
            return nativeState;
        }
        return visibleState(aspect.hexie$ctcsCode(), nativeState);
    }

    public static SignalState visibleState(CreateSignalCode code, SignalState nativeState) {
        if (nativeState == SignalState.RED || nativeState == SignalState.INVALID) {
            return nativeState;
        }
        return switch (code) {
            case HU -> SignalState.RED;
            case U, LU -> SignalState.YELLOW;
            case L, L2, L3, L4, L5 -> SignalState.GREEN;
            case UNKNOWN -> nativeState;
        };
    }

    private static boolean nearer(Lamp candidate, Lamp current) {
        return current == null || candidate.distanceM() < current.distanceM()
                || candidate.distanceM() == current.distanceM()
                && candidate.code().ordinal() < current.code().ordinal();
    }

    private static final class BoundaryObservations {
        final UUID boundary;
        final Map<UUID, Lamp> primary = new HashMap<>();
        final Map<UUID, Lamp> secondary = new HashMap<>();
        boolean queuedForRemoval;

        BoundaryObservations(UUID boundary) {
            this.boundary = boundary;
        }

        Map<UUID, Lamp> direction(boolean first) {
            return first ? primary : secondary;
        }

        boolean isEmpty() {
            return primary.isEmpty() && secondary.isEmpty();
        }
    }

    private static final class Observations {
        final Map<UUID, Frame> frames = new HashMap<>();
        final Map<UUID, BoundaryObservations> boundaries = new HashMap<>();
        final List<BoundaryObservations> emptied = new ArrayList<>();
        long cleanupTick = Long.MIN_VALUE;

        void publish(long now, UUID train, List<Lamp> lamps, long ttlTicks) {
            expire(now);
            var previous = frames.remove(train);
            if (previous != null) {
                withdraw(train, previous);
            }
            if (lamps.isEmpty()) {
                return;
            }
            var frame = new Frame(now, now + ttlTicks, List.copyOf(lamps));
            frames.put(train, frame);
            for (var lamp : frame.lamps()) {
                var boundary = boundaries.computeIfAbsent(lamp.boundary(), BoundaryObservations::new);
                var contributions = boundary.direction(lamp.primary());
                if (nearer(lamp, contributions.get(train))) {
                    contributions.put(train, lamp);
                }
            }
        }

        CreateSignalCode read(UUID boundary, boolean primary, long now) {
            var observations = boundaries.get(boundary);
            if (observations == null) {
                return CreateSignalCode.UNKNOWN;
            }
            Lamp nearest = null;
            for (var contribution : observations.direction(primary).entrySet()) {
                var frame = frames.get(contribution.getKey());
                if (frame == null || now > frame.expiresAtTick()) {
                    continue;
                }
                var lamp = contribution.getValue();
                if (nearer(lamp, nearest)) {
                    nearest = lamp;
                }
            }
            return nearest == null ? CreateSignalCode.UNKNOWN : nearest.code();
        }

        private void expire(long now) {
            if (cleanupTick == now) {
                return;
            }
            cleanupTick = now;
            for (var iterator = frames.entrySet().iterator(); iterator.hasNext();) {
                var entry = iterator.next();
                if (now <= entry.getValue().expiresAtTick()) {
                    continue;
                }
                withdraw(entry.getKey(), entry.getValue());
                iterator.remove();
            }
            for (var boundary : emptied) {
                boundary.queuedForRemoval = false;
                if (boundary.isEmpty()) {
                    boundaries.remove(boundary.boundary, boundary);
                }
            }
            emptied.clear();
        }

        private void withdraw(UUID train, Frame frame) {
            for (var lamp : frame.lamps()) {
                var boundary = boundaries.get(lamp.boundary());
                if (boundary == null) {
                    continue;
                }
                boundary.direction(lamp.primary()).remove(train);
                if (boundary.isEmpty() && !boundary.queuedForRemoval) {
                    boundary.queuedForRemoval = true;
                    emptied.add(boundary);
                }
            }
        }
    }
}
