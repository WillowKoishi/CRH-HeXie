package willow.train.hexie.consist.model;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import willow.train.hexie.base.space.payload.CouplerCellData;

/**
 * Coupling compatibility and direct-only mating rules.
 *
 * <p>Coupling types can opt into direct mating without adapter-based substitution via
 * {@link #directOnly(String)}. Built-in Scharfenberg couplers ({@value #SCHARFENBERG_MODEL}) are
 * direct-only by default, matching {@code ScharfenbergCouplerBlock} and {@code CRH1HeadBlock}.
 */
public final class CouplingRules {
    public static final String SCHARFENBERG_MODEL = "hexie:scharfenberg";
    public static final String SEAT_MODEL = CouplerCellData.ARTICULATED_SEAT;
    public static final String PLATE_MODEL = CouplerCellData.ARTICULATED_PLATE;

    private static final Set<String> DIRECT_ONLY = ConcurrentHashMap.newKeySet();

    static {
        DIRECT_ONLY.add(SCHARFENBERG_MODEL);
        DIRECT_ONLY.add(SEAT_MODEL);
        DIRECT_ONLY.add(PLATE_MODEL);
    }

    private CouplingRules() {}

    public static void directOnly(String model) {
        CouplerAdapter.requireIdentifier(model, "coupling model");
        DIRECT_ONLY.add(CouplerAdapter.canonicalizeModel(model));
    }

    public static boolean isDirectOnly(String model) {
        if (model == null || model.isBlank()) {
            return false;
        }
        return DIRECT_ONLY.contains(CouplerAdapter.canonicalizeModel(model));
    }

    public static boolean isSeat(CouplingEndpoint ep) {
        return ep != null && ep.kind() == CouplingKind.ARTICULATED && SEAT_MODEL.equals(ep.model());
    }

    public static boolean isPlate(CouplingEndpoint ep) {
        return ep != null && ep.kind() == CouplingKind.ARTICULATED && PLATE_MODEL.equals(ep.model());
    }

    /**
     * Legacy HeXie mating rule with canonical {@code "hexie:knuckle"} / legacy
     * {@code "railways:knuckle"} alias equivalence.
     */
    public static boolean compatible(CouplingEndpoint first, CouplingEndpoint second) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        if (!first.kind().isRigid() || !second.kind().isRigid()) {
            return first.kind() == CouplingKind.ARTICULATED && second.kind() == CouplingKind.ARTICULATED
                    && first.adapter() == null && second.adapter() == null
                    && CouplerCellData.isArticulatedPair(first.model(), second.model());
        }
        String firstModel = CouplerAdapter.canonicalizeModel(first.model());
        String secondModel = CouplerAdapter.canonicalizeModel(second.model());
        String firstEffective = CouplerAdapter.canonicalizeModel(first.effectiveModel());
        String secondEffective = CouplerAdapter.canonicalizeModel(second.effectiveModel());
        if (DIRECT_ONLY.contains(firstModel) || DIRECT_ONLY.contains(secondModel)
                || DIRECT_ONLY.contains(firstEffective) || DIRECT_ONLY.contains(secondEffective)) {
            return first.adapter() == null && second.adapter() == null && firstModel.equals(secondModel);
        }
        return firstEffective.equals(secondEffective);
    }

    /** Articulations are direct seat-to-plate connections. Ordinary heads use their exposed models. */
    public static boolean canCouple(CouplingEndpoint first, CouplingEndpoint second) {
        return first != null && second != null && compatible(first, second);
    }

    /**
     * Connect the rear of the leading carriage to the front of the trailing one.
     * A workbench can expose several different heads on the same end, even in one cell.
     * Prefer the outermost compatible pair, as in consist rearrangement.
     */
    public static Optional<CouplingConnection> selectConnection(
            List<CouplingEndpoint> leading, boolean leadingReversed,
            List<CouplingEndpoint> trailing, boolean trailingReversed,
            BiPredicate<CouplingEndpoint, CouplingEndpoint> available) {
        var rear = outward(leading, leadingReversed ? CouplingFacing.NORTH : CouplingFacing.SOUTH);
        var front = outward(trailing, trailingReversed ? CouplingFacing.SOUTH : CouplingFacing.NORTH);
        for (var first : rear) {
            for (var second : front) {
                if (canCouple(first, second) && available.test(first, second)) {
                    return Optional.of(new CouplingConnection(first.id(), second.id()));
                }
            }
        }
        return Optional.empty();
    }

    private static List<CouplingEndpoint> outward(List<CouplingEndpoint> hooks, CouplingFacing facing) {
        var byOffset = Comparator.comparingDouble(CouplingEndpoint::routeOffset);
        return hooks.stream().filter(hook -> hook.facing() == facing)
                .sorted(facing == CouplingFacing.NORTH ? byOffset.reversed() : byOffset).toList();
    }

    /**
     * Enforces the legacy HeXie rigid-only coupling contract: throws
     * {@link UnsupportedOperationException} if either endpoint is not {@link CouplingKind#RIGID}.
     */
    public static void requireRigid(CouplingEndpoint first, CouplingEndpoint second) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        first.kind().requireRigid();
        second.kind().requireRigid();
    }
}
