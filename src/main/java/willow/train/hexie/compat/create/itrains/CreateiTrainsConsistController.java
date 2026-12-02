package willow.train.hexie.compat.create.itrains;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.vehicle.CouplingBridge.CouplingEndpointFacing;
import willow.train.hexie.bridge.vehicle.CouplingBridge.CouplingEndpointKind;
import willow.train.hexie.bridge.vehicle.CouplingEndpointView;
import willow.train.hexie.compat.create.itrains.CreateiTrainsScanner.ScannedCarriage;
import willow.train.hexie.compat.create.motion.AssembledVehicleMotion;
import willow.train.hexie.compat.create.motion.SnapshotCarriageEntity;
import willow.train.hexie.core.itrains.iTrainsCarriage;
import willow.train.hexie.core.itrains.iTrainsConsistAction;
import willow.train.hexie.core.itrains.iTrainsConsistResult;
import willow.train.hexie.core.itrains.iTrainsConsistResult.CouplerPair;
import willow.train.hexie.core.itrains.iTrainsCouplerEnd;

/**
 * Handles Snapshot consist coupler inspection, live reorder / 180-degree flip execution,
 * membership validation, and server-side error translation for CreateiTrainsTarget.
 */
final class CreateiTrainsConsistController {
    private static final double MAX_STOPPED_SPEED_MPS = 0.05;

    private final CreateiTrainsTarget session;
    private final boolean snapshotConsist;
    private final boolean uiOrderReversed;
    private final List<UUID> fullConsistUiOrder;
    private final int windowStart;

    CreateiTrainsConsistController(
            CreateiTrainsTarget session,
            boolean snapshotConsist,
            boolean uiOrderReversed,
            List<UUID> fullConsistUiOrder,
            int windowStart) {
        this.session = session;
        this.snapshotConsist = snapshotConsist;
        this.uiOrderReversed = uiOrderReversed;
        this.fullConsistUiOrder = new ArrayList<>(fullConsistUiOrder);
        this.windowStart = Math.max(0, windowStart);
    }

    boolean isSnapshotConsist() {
        return snapshotConsist;
    }

    boolean supportsConsistEdit() {
        return snapshotConsist && activeMotion() != null;
    }

    boolean trainStopped() {
        AssembledVehicleMotion motion = activeMotion();
        return motion == null || isConsistStopped(motion);
    }

    boolean hasBoundaryBeforeFirst() {
        return snapshotConsist && windowStart > 0;
    }

    iTrainsCouplerEnd boundaryBeforeFirst() {
        if (!hasBoundaryBeforeFirst()) return iTrainsCouplerEnd.NONE;
        AssembledVehicleMotion motion = activeMotion();
        if (motion == null) return iTrainsCouplerEnd.NONE;
        UUID neighbor = fullConsistUiOrder.get(windowStart - 1);
        return readCouplerPair(neighbor, motion, uiOrderReversed).rightEnd();
    }

    boolean hasBoundaryAfterLast(int visibleCount) {
        return snapshotConsist && windowStart + visibleCount < fullConsistUiOrder.size();
    }

    iTrainsCouplerEnd boundaryAfterLast(int visibleCount) {
        if (!hasBoundaryAfterLast(visibleCount)) return iTrainsCouplerEnd.NONE;
        AssembledVehicleMotion motion = activeMotion();
        if (motion == null) return iTrainsCouplerEnd.NONE;
        UUID neighbor = fullConsistUiOrder.get(windowStart + visibleCount);
        return readCouplerPair(neighbor, motion, uiOrderReversed).leftEnd();
    }

    List<iTrainsCarriage> buildCarriageSnapshots(List<ScannedCarriage> entries) {
        AssembledVehicleMotion motion = snapshotConsist ? activeMotion() : null;
        List<iTrainsCarriage> snapshots = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            ScannedCarriage e = entries.get(i);
            CouplerPair pair = motion != null
                    ? readCouplerPair(e.carrier.getUUID(), motion, uiOrderReversed)
                    : new CouplerPair(iTrainsCouplerEnd.NONE, iTrainsCouplerEnd.NONE);
            snapshots.add(new iTrainsCarriage(
                    i, e.role, e.summary, e.initialData, pair.leftEnd(), pair.rightEnd(), e.carrier.getId()));
        }
        return List.copyOf(snapshots);
    }

    iTrainsConsistResult reorderCarriage(ServerPlayer player, List<ScannedCarriage> entries, int fromIndex, int toIndex) {
        if (!supportsConsistEdit() || !session.stillValid(player)) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.REORDER, fromIndex, toIndex, fromIndex, trainStopped(),
                    Component.translatable("gui.hexie.itrains.consist_unsupported"));
        }
        if (fromIndex < 0 || fromIndex >= entries.size()
                || toIndex < 0 || toIndex >= entries.size()
                || fromIndex == toIndex) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.REORDER, Math.max(0, fromIndex), Math.max(0, toIndex),
                    Math.max(0, fromIndex), trainStopped(),
                    Component.translatable("gui.hexie.itrains.consist_invalid_index"));
        }
        AssembledVehicleMotion motion = activeMotion();
        if (motion == null) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.REORDER, fromIndex, toIndex, fromIndex, true,
                    Component.translatable("gui.hexie.itrains.consist_unsupported"));
        }
        if (!isConsistStopped(motion)) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.REORDER, fromIndex, toIndex, fromIndex, false,
                    Component.translatable("gui.hexie.itrains.consist_err_moving"),
                    currentCouplerPairs(entries, motion));
        }
        if (!verifyLiveMembership(player, entries, motion)) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.REORDER, fromIndex, toIndex, fromIndex, isConsistStopped(motion),
                    Component.translatable("gui.hexie.itrains.consist_err_changed"),
                    currentCouplerPairs(entries, motion));
        }

        List<UUID> nextUiOrder = new ArrayList<>(fullConsistUiOrder);
        UUID movedId = nextUiOrder.remove(windowStart + fromIndex);
        nextUiOrder.add(windowStart + toIndex, movedId);
        List<UUID> orderedHighToLow = uiOrderReversed ? List.copyOf(nextUiOrder.reversed()) : List.copyOf(nextUiOrder);

        try {
            motion.rearrangeConsist(orderedHighToLow, Set.of());
        } catch (RuntimeException failure) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.REORDER, fromIndex, toIndex, fromIndex, isConsistStopped(motion),
                    translateConsistError(failure, nextUiOrder.size()),
                    currentCouplerPairs(entries, motion));
        }

        ScannedCarriage movedEntry = entries.remove(fromIndex);
        entries.add(toIndex, movedEntry);
        fullConsistUiOrder.clear();
        fullConsistUiOrder.addAll(nextUiOrder);
        session.reanchorIfNeeded(player);
        session.refreshSnapshots();
        return new iTrainsConsistResult(
                true,
                iTrainsConsistAction.REORDER,
                fromIndex,
                toIndex,
                toIndex,
                isConsistStopped(motion),
                Component.translatable("gui.hexie.itrains.reordered_toast", fromIndex + 1, toIndex + 1),
                currentCouplerPairs(entries, motion));
    }

    iTrainsConsistResult flipCarriage180(ServerPlayer player, List<ScannedCarriage> entries, int carriageIndex) {
        if (!supportsConsistEdit() || !session.stillValid(player)) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.FLIP_180, carriageIndex, carriageIndex, carriageIndex, trainStopped(),
                    Component.translatable("gui.hexie.itrains.consist_unsupported"));
        }
        if (carriageIndex < 0 || carriageIndex >= entries.size()) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.FLIP_180, Math.max(0, carriageIndex), Math.max(0, carriageIndex),
                    0, trainStopped(),
                    Component.translatable("gui.hexie.itrains.consist_invalid_index"));
        }
        AssembledVehicleMotion motion = activeMotion();
        if (motion == null) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.FLIP_180, carriageIndex, carriageIndex, carriageIndex, true,
                    Component.translatable("gui.hexie.itrains.consist_unsupported"));
        }
        if (!isConsistStopped(motion)) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.FLIP_180, carriageIndex, carriageIndex, carriageIndex, false,
                    Component.translatable("gui.hexie.itrains.consist_err_moving"),
                    currentCouplerPairs(entries, motion));
        }
        if (!verifyLiveMembership(player, entries, motion)) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.FLIP_180, carriageIndex, carriageIndex, carriageIndex, isConsistStopped(motion),
                    Component.translatable("gui.hexie.itrains.consist_err_changed"),
                    currentCouplerPairs(entries, motion));
        }

        UUID targetId = fullConsistUiOrder.get(windowStart + carriageIndex);
        List<UUID> orderedHighToLow = uiOrderReversed
                ? List.copyOf(fullConsistUiOrder.reversed())
                : List.copyOf(fullConsistUiOrder);

        try {
            motion.rearrangeConsist(orderedHighToLow, Set.of(targetId));
        } catch (RuntimeException failure) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.FLIP_180, carriageIndex, carriageIndex, carriageIndex,
                    isConsistStopped(motion),
                    translateConsistError(failure, fullConsistUiOrder.size()),
                    currentCouplerPairs(entries, motion));
        }

        session.reanchorIfNeeded(player);
        session.refreshSnapshots();
        return new iTrainsConsistResult(
                true,
                iTrainsConsistAction.FLIP_180,
                carriageIndex,
                carriageIndex,
                carriageIndex,
                isConsistStopped(motion),
                Component.translatable("gui.hexie.itrains.flipped_toast", carriageIndex + 1),
                currentCouplerPairs(entries, motion));
    }

    private @Nullable AssembledVehicleMotion activeMotion() {
        if (!snapshotConsist) return null;
        if (session.anchorCarrier() instanceof SnapshotCarriageEntity snap && !snap.isRemoved()) {
            AssembledVehicleMotion m = snap.motion();
            if (m != null) return m;
        }
        for (ScannedCarriage entry : session.entries()) {
            if (entry.carrier instanceof SnapshotCarriageEntity snap && !snap.isRemoved()) {
                AssembledVehicleMotion m = snap.motion();
                if (m != null) return m;
            }
        }
        return null;
    }

    private boolean isConsistStopped(AssembledVehicleMotion motion) {
        try {
            if (fullConsistUiOrder.isEmpty()) return true;
            double speed = motion.runtime().speed(fullConsistUiOrder.getFirst());
            return Math.abs(speed) <= MAX_STOPPED_SPEED_MPS;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static CouplerPair readCouplerPair(UUID carriageId, AssembledVehicleMotion motion, boolean uiOrderReversed) {
        iTrainsCouplerEnd north = readCouplerEnd(carriageId, motion, CouplingEndpointFacing.NORTH);
        iTrainsCouplerEnd south = readCouplerEnd(carriageId, motion, CouplingEndpointFacing.SOUTH);
        return uiOrderReversed ? new CouplerPair(south, north) : new CouplerPair(north, south);
    }

    private static iTrainsCouplerEnd readCouplerEnd(
            UUID carriageId, AssembledVehicleMotion motion, CouplingEndpointFacing facing) {
        try {
            var runtime = motion.runtime();
            var def = runtime.definition(carriageId);
            if (def == null) return iTrainsCouplerEnd.NONE;
            CouplingEndpointView chosen = null;
            boolean chosenCoupled = false;
            double chosenScore = Double.NEGATIVE_INFINITY;
            for (CouplingEndpointView endpoint : def.couplings()) {
                if (endpoint.facing() != facing) continue;
                boolean coupled = runtime.couplingPartner(endpoint.id()) != null;
                double z = endpoint.blockCenter().z();
                double outward = facing == CouplingEndpointFacing.NORTH ? -z : z;
                if (chosen == null
                        || (coupled && !chosenCoupled)
                        || (coupled == chosenCoupled && outward > chosenScore)) {
                    chosen = endpoint;
                    chosenCoupled = coupled;
                    chosenScore = outward;
                }
            }
            if (chosen == null) return iTrainsCouplerEnd.NONE;
            boolean rigid = chosen.kind() == CouplingEndpointKind.RIGID;
            boolean available = motion.couplerAvailable(chosen);
            var rules = HexieBridges.coupling().couplingRules();
            boolean directOnly = rules.isDirectOnly(chosen.model()) || rules.isDirectOnly(chosen.effectiveModel());
            boolean hasAdapter = chosen.adapter() != null;
            return new iTrainsCouplerEnd(
                    true, rigid, available, directOnly, hasAdapter, chosen.model(), chosen.effectiveModel());
        } catch (RuntimeException ignored) {
            return iTrainsCouplerEnd.NONE;
        }
    }

    private List<CouplerPair> currentCouplerPairs(List<ScannedCarriage> entries, @Nullable AssembledVehicleMotion motion) {
        List<CouplerPair> pairs = new ArrayList<>(entries.size());
        for (ScannedCarriage entry : entries) {
            pairs.add(motion != null
                    ? readCouplerPair(entry.carrier.getUUID(), motion, uiOrderReversed)
                    : new CouplerPair(iTrainsCouplerEnd.NONE, iTrainsCouplerEnd.NONE));
        }
        return List.copyOf(pairs);
    }

    private boolean verifyLiveMembership(ServerPlayer player, List<ScannedCarriage> entries, AssembledVehicleMotion motion) {
        if (fullConsistUiOrder.isEmpty()) return false;
        try {
            List<UUID> live = motion.runtime().state(fullConsistUiOrder.getFirst()).consist();
            if (live == null || !new HashSet<>(live).equals(new HashSet<>(fullConsistUiOrder))) {
                return false;
            }
        } catch (RuntimeException ignored) {
            return false;
        }
        for (ScannedCarriage entry : entries) {
            if (!session.isTargetCarriageValid(player, entry)) return false;
        }
        return true;
    }

    private Component translateConsistError(RuntimeException failure, int fullSize) {
        String raw = failure.getMessage() == null ? "" : failure.getMessage();
        String[] parts = raw.split("\\|", 4);
        String code = parts[0];
        return switch (code) {
            case "TRAIN_MOVING" -> Component.translatable("gui.hexie.itrains.consist_err_moving");
            case "ACTIVE_APPROACH" -> Component.translatable("gui.hexie.itrains.consist_err_approach");
            case "TRAIN_DERAILED" -> Component.translatable("gui.hexie.itrains.consist_err_derailed");
            case "ROUTE_INVALID" -> Component.translatable("gui.hexie.itrains.consist_err_route");
            case "CARRIAGE_UNLOADED" -> Component.translatable("gui.hexie.itrains.consist_err_unloaded");
            case "OUT_OF_ROUTE" -> Component.translatable("gui.hexie.itrains.consist_err_out_of_route");
            case "CONSIST_OVERLAP" -> Component.translatable("gui.hexie.itrains.consist_err_overlap");
            case "COUPLER_OVERREACH" -> Component.translatable("gui.hexie.itrains.consist_err_overreach");
            case "MISSING_HIGH_COUPLER", "MISSING_LOW_COUPLER" -> {
                int[] uiPair = junctionToUiCars(parts.length > 1 ? parseJunction(parts[1]) : 0, fullSize);
                yield Component.translatable("gui.hexie.itrains.consist_err_missing_coupler", uiPair[0], uiPair[1]);
            }
            case "NON_RIGID" -> {
                int[] uiPair = junctionToUiCars(parts.length > 1 ? parseJunction(parts[1]) : 0, fullSize);
                yield Component.translatable("gui.hexie.itrains.consist_err_non_rigid", uiPair[0], uiPair[1]);
            }
            case "NOT_READY" -> {
                int[] uiPair = junctionToUiCars(parts.length > 1 ? parseJunction(parts[1]) : 0, fullSize);
                yield Component.translatable("gui.hexie.itrains.consist_err_not_ready", uiPair[0], uiPair[1]);
            }
            case "DIRECT_ONLY_ADAPTER" -> {
                int[] uiPair = junctionToUiCars(parts.length > 1 ? parseJunction(parts[1]) : 0, fullSize);
                yield Component.translatable("gui.hexie.itrains.consist_err_direct_only", uiPair[0], uiPair[1]);
            }
            case "MODEL_MISMATCH" -> {
                int[] uiPair = junctionToUiCars(parts.length > 1 ? parseJunction(parts[1]) : 0, fullSize);
                String m1 = parts.length > 2 ? parts[2] : "?";
                String m2 = parts.length > 3 ? parts[3] : "?";
                yield Component.translatable("gui.hexie.itrains.consist_err_mismatch", uiPair[0], uiPair[1], m1, m2);
            }
            case "SOLVER_FAILED" -> Component.translatable("gui.hexie.itrains.consist_err_solver");
            default -> Component.translatable("gui.hexie.itrains.consist_err_generic");
        };
    }

    private int[] junctionToUiCars(int physicalJunction, int fullSize) {
        int fullLeftIdx;
        int fullRightIdx;
        if (!uiOrderReversed) {
            fullLeftIdx = physicalJunction;
            fullRightIdx = physicalJunction + 1;
        } else {
            fullLeftIdx = fullSize - 2 - physicalJunction;
            fullRightIdx = fullSize - 1 - physicalJunction;
        }
        int uiLeft = fullLeftIdx - windowStart + 1;
        int uiRight = fullRightIdx - windowStart + 1;
        return new int[] { Math.max(1, uiLeft), Math.max(1, uiRight) };
    }

    private static int parseJunction(String raw) {
        try {
            return Math.max(0, Integer.parseInt(raw));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
