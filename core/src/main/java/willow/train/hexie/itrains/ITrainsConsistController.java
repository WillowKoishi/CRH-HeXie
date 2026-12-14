package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.panel.ITrainsCouplerEnd;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingApproach;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.itrains.ITrainsConsistOp.Action;
import willow.train.hexie.itrains.ITrainsConsistOp.CarriageEnds;
import willow.train.hexie.itrains.ITrainsConsistOp.ErrorCode;
import willow.train.hexie.itrains.ITrainsConsistOp.Request;
import willow.train.hexie.itrains.ITrainsConsistOp.Result;
import willow.train.hexie.itrains.ITrainsConsistOp.ValidationError;
import willow.train.hexie.itrains.ITrainsSnapshot.CarriageRole;
import willow.train.hexie.packs.crh1a.Crh1aPack;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.coupler.CouplerType;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.runtime.VehicleRuntime;
import willow.train.hexie.track.graph.TrackPath;

/**
 * Pure-Java consist controller for iTrains carriage reordering and 180-degree flipping,
 * mirroring original {@code CreateiTrainsConsistController}, {@code CreateiTrainsConsistResolver},
 * {@code CreateiTrainsTarget}, and {@code iTrainsConsistBar} validation logic 1:1.
 *
 * <p>Operates directly over Z2 {@link ConsistManager}/{@link ConsistTopology} (where canonical
 * un-flipped {@link CarriageDefinition}s live and {@link ConsistTopology#reversed()} is the sole
 * reversal SSOT) and Z4 {@link TrainSimulationWorld}/{@link VehicleRuntime} with 32-carriage
 * windowing, out-of-window boundary mating checks, all 15+ distinct {@link ErrorCode}s, and
 * atomic rollback on any failure.
 */
public final class ITrainsConsistController {

    /** Maximum number of carriages displayed and edited in a single iTrains consist window. */
    public static final int MAX_WINDOW_CARRIAGES = ITrainsSnapshot.MAX_CARRIAGES;

    /** Maximum absolute speed (m/s) considered stopped for consist structural edits. */
    public static final double MAX_STOPPED_SPEED_MPS = ConsistManager.MAX_STOPPED_SPEED_MPS;

    private static final Set<BlockId> LOCOMOTIVE_BLOCKS = Set.of(
            BlockId.hexie("ss7d_head"),
            BlockId.hexie("df11g_front"),
            BlockId.hexie("df11g_front2"),
            BlockId.hexie("hxd3d_front"),
            BlockId.hexie("cr200j_front")
    );

    private static final Set<BlockId> HEAD_BLOCKS = Set.of(
            BlockId.hexie("crh1a_head"),
            BlockId.hexie("crh2a_head"),
            BlockId.hexie("crh2a_physical_head"),
            new BlockId("create", "controls"),
            BlockId.hexie("crh1a_driving_console"),
            BlockId.hexie("crh2a_driving_console"),
            BlockId.hexie("crh2a_nonstandard_driving_console")
    );

    private static final String CRH1A_HEAD_BLOCK_STR = Crh1aPack.HEAD_ID.toString();

    private ITrainsConsistController() {}

    /**
     * 32-carriage visible window slice inside a full consist, preserving exact neighbor end couplers
     * immediately outside the window edges ({@link #boundaryBeforeFirst()} and {@link #boundaryAfterLast()}).
     */
    public record WindowSlice(
            int windowStart,
            int windowEnd,
            int totalSize,
            int localClickedIndex,
            ITrainsCouplerEnd boundaryBeforeFirst,
            ITrainsCouplerEnd boundaryAfterLast
    ) {
        public WindowSlice {
            totalSize = Math.max(0, totalSize);
            windowStart = Math.max(0, Math.min(windowStart, totalSize));
            windowEnd = Math.max(windowStart, Math.min(windowEnd, totalSize));
            int count = windowEnd - windowStart;
            localClickedIndex = count <= 0 ? 0 : Math.max(0, Math.min(localClickedIndex, count - 1));
            boundaryBeforeFirst = (windowStart > 0 && boundaryBeforeFirst != null)
                    ? boundaryBeforeFirst : ITrainsCouplerEnd.NONE;
            boundaryAfterLast = (windowEnd < totalSize && boundaryAfterLast != null)
                    ? boundaryAfterLast : ITrainsCouplerEnd.NONE;
        }

        public int visibleCount() {
            return windowEnd - windowStart;
        }

        public boolean hasBoundaryBeforeFirst() {
            return windowStart > 0;
        }

        public boolean hasBoundaryAfterLast() {
            return windowEnd < totalSize;
        }
    }

    // =========================================================================
    // Role Detection & UI Consist Ordering
    // =========================================================================

    /**
     * Classifies a carriage as {@link CarriageRole#LOCOMOTIVE}, {@link CarriageRole#HEAD}, or
     * {@link CarriageRole#COACH} from strong-typed cells (verbatim to {@code CreateiTrainsConsistResolver}).
     */
    public static CarriageRole detectCarriageRole(Collection<TypedCellSnapshot> cells) {
        if (cells == null || cells.isEmpty()) {
            return CarriageRole.COACH;
        }
        boolean hasHead = false;
        for (TypedCellSnapshot snap : cells) {
            if (snap == null || snap.isAir()) continue;
            CarriageRole role = classifyCellRole(snap.blockId(), snap.payload());
            if (role == CarriageRole.LOCOMOTIVE) {
                return CarriageRole.LOCOMOTIVE;
            }
            if (role == CarriageRole.HEAD) {
                hasHead = true;
            }
        }
        return hasHead ? CarriageRole.HEAD : CarriageRole.COACH;
    }

    /**
     * Classifies a running carriage's role directly from its authoritative {@link CarriageBlockSpace}.
     */
    public static CarriageRole detectCarriageRole(CarriageBlockSpace space) {
        if (space == null) {
            return CarriageRole.COACH;
        }
        boolean hasHead = false;
        for (BlockStateData state : space.cells().values()) {
            if (state == null || state.isAir()) continue;
            CarriageRole role = classifyCellRole(state.blockId(), state.payload());
            if (role == CarriageRole.LOCOMOTIVE) {
                return CarriageRole.LOCOMOTIVE;
            }
            if (role == CarriageRole.HEAD) {
                hasHead = true;
            }
        }
        return hasHead ? CarriageRole.HEAD : CarriageRole.COACH;
    }

    /**
     * Returns {@code true} when a consist should be displayed in reversed UI order (lead car on the
     * left), mirroring {@code CreateiTrainsTarget}: reverse iff {@code size >= 2}, the high-side first
     * car is a {@link CarriageRole#COACH}, and the low-side last car is lead-capable.
     */
    public static boolean shouldReverseUiOrder(List<CarriageRole> highToLowRoles) {
        if (highToLowRoles == null || highToLowRoles.size() < 2) {
            return false;
        }
        CarriageRole first = highToLowRoles.get(0);
        CarriageRole last = highToLowRoles.get(highToLowRoles.size() - 1);
        boolean firstLead = first != null && first.isLeadCapable();
        boolean lastLead = last != null && last.isLeadCapable();
        return !firstLead && lastLead;
    }

    /** Builds the full UI-order carriage UUID list from {@code topo} (reversed when {@code uiOrderReversed}). */
    public static List<UUID> buildFullUiOrder(ConsistTopology topo, boolean uiOrderReversed) {
        Objects.requireNonNull(topo, "topo");
        List<UUID> ordered = topo.orderedCarriages();
        if (!uiOrderReversed) {
            return List.copyOf(ordered);
        }
        List<UUID> reversed = new ArrayList<>(ordered);
        Collections.reverse(reversed);
        return List.copyOf(reversed);
    }

    // =========================================================================
    // 32-Car Windowing & Coupler End Extraction
    // =========================================================================

    /**
     * Computes the 32-carriage visible window slice centered on {@code clickedCarriageId} in canonical
     * high-to-low order with exact boundary coupler summaries.
     */
    public static WindowSlice computeWindow(ConsistTopology topo, UUID clickedCarriageId) {
        return computeWindow(topo, clickedCarriageId, false, null, null, 0.0);
    }

    /**
     * Computes the 32-carriage visible window slice centered on {@code clickedCarriageId} in UI order,
     * reading real adapter, runtime availability, and CRH1A ready-state for boundary couplers.
     */
    public static WindowSlice computeWindow(
            ConsistTopology topo,
            UUID clickedCarriageId,
            boolean uiOrderReversed,
            TrainSimulationWorld sim,
            CouplerRegistry couplers,
            double gameTime) {
        Objects.requireNonNull(topo, "topo");
        List<UUID> fullUiOrder = buildFullUiOrder(topo, uiOrderReversed);
        int total = fullUiOrder.size();
        if (total == 0) {
            return new WindowSlice(0, 0, 0, 0, ITrainsCouplerEnd.NONE, ITrainsCouplerEnd.NONE);
        }

        int clickedIdx = clickedCarriageId == null ? -1 : fullUiOrder.indexOf(clickedCarriageId);
        if (clickedIdx < 0) {
            clickedIdx = 0;
        }

        int windowStart = 0;
        int windowEnd = total;
        if (total > MAX_WINDOW_CARRIAGES) {
            windowStart = Math.max(0, Math.min(total - MAX_WINDOW_CARRIAGES, clickedIdx - (MAX_WINDOW_CARRIAGES / 2)));
            windowEnd = Math.min(total, windowStart + MAX_WINDOW_CARRIAGES);
        }
        int localClickedIndex = clickedIdx - windowStart;

        Set<UUID> coupledEndpoints = collectCoupledEndpointIds(topo);
        VehicleRuntime runtime = runtimeFor(sim, topo.trainId());
        ConsistManager consists = sim == null ? null : sim.consists();

        ITrainsCouplerEnd boundaryBefore = ITrainsCouplerEnd.NONE;
        if (windowStart > 0) {
            UUID prevId = fullUiOrder.get(windowStart - 1);
            CarriageDefinition prevDef = topo.definition(prevId);
            boolean prevRev = topo.isCarriageReversed(prevId);
            CarriageBlockSpace prevSpace = consists == null ? null : consists.blockSpace(prevId).orElse(null);
            // Right end of the carriage immediately left of the window faces into the window.
            boundaryBefore = extractCouplerEnd(
                    prevDef, prevRev, uiOrderReversed, coupledEndpoints, couplers, prevSpace, runtime, gameTime);
        }

        ITrainsCouplerEnd boundaryAfter = ITrainsCouplerEnd.NONE;
        if (windowEnd < total) {
            UUID nextId = fullUiOrder.get(windowEnd);
            CarriageDefinition nextDef = topo.definition(nextId);
            boolean nextRev = topo.isCarriageReversed(nextId);
            CarriageBlockSpace nextSpace = consists == null ? null : consists.blockSpace(nextId).orElse(null);
            // Left end of the carriage immediately right of the window faces into the window.
            boundaryAfter = extractCouplerEnd(
                    nextDef, nextRev, !uiOrderReversed, coupledEndpoints, couplers, nextSpace, runtime, gameTime);
        }

        return new WindowSlice(windowStart, windowEnd, total, localClickedIndex, boundaryBefore, boundaryAfter);
    }

    /**
     * Extracts the primary coupler end on either the effective high/NORTH side ({@code highSide == true})
     * or effective low/SOUTH side ({@code highSide == false}) of a canonical un-flipped
     * {@link CarriageDefinition}, accounting for {@code reversedInConsist}, preferring an actively coupled
     * endpoint and otherwise selecting the outermost endpoint on that end.
     */
    public static ITrainsCouplerEnd extractCouplerEnd(
            CarriageDefinition def,
            boolean reversedInConsist,
            boolean highSide,
            Set<UUID> coupledEndpointIds,
            CouplerRegistry couplers) {
        return extractCouplerEnd(def, reversedInConsist, highSide, coupledEndpointIds, couplers, null, null, 0.0);
    }

    /**
     * Full coupler-end extraction enriching cell adapters from {@link CarriageBlockSpace} and evaluating
     * both {@link VehicleRuntime#couplingAvailable} and CRH1A head cover/coupler readiness.
     */
    public static ITrainsCouplerEnd extractCouplerEnd(
            CarriageDefinition def,
            boolean reversedInConsist,
            boolean highSide,
            Set<UUID> coupledEndpointIds,
            CouplerRegistry couplers,
            CarriageBlockSpace space,
            VehicleRuntime runtime,
            double gameTime) {
        if (def == null || def.baseCouplings().isEmpty()) {
            return ITrainsCouplerEnd.NONE;
        }
        CouplingFacing effectiveFacing = highSide ? CouplingFacing.NORTH : CouplingFacing.SOUTH;
        CouplingFacing canonicalFacing = reversedInConsist ? effectiveFacing.opposite() : effectiveFacing;

        CouplingEndpoint best = null;
        boolean bestCoupled = false;
        double bestOutwardScore = Double.NEGATIVE_INFINITY;

        for (CouplingEndpoint raw : def.baseCouplings()) {
            if (raw == null || raw.facing() != canonicalFacing) continue;
            CouplingEndpoint ep = effectiveEndpoint(raw, space);
            boolean isCoupled = coupledEndpointIds != null && coupledEndpointIds.contains(ep.id());
            double outwardScore = canonicalFacing == CouplingFacing.NORTH
                    ? -ep.blockCenter().z()
                    : ep.blockCenter().z();
            if (best == null
                    || (isCoupled && !bestCoupled)
                    || (isCoupled == bestCoupled && outwardScore > bestOutwardScore)) {
                best = ep;
                bestCoupled = isCoupled;
                bestOutwardScore = outwardScore;
            }
        }

        if (best == null) {
            return ITrainsCouplerEnd.NONE;
        }

        boolean rigid = best.kind() == CouplingKind.RIGID;
        boolean available = isEndpointAvailable(def.id(), best, space, runtime, gameTime);
        boolean directOnly = isDirectOnly(best, couplers);
        boolean hasAdapter = best.adapter() != null;
        String model = best.model();
        String effectiveModel = best.effectiveModel();
        return new ITrainsCouplerEnd(true, rigid, available, directOnly, hasAdapter, model, effectiveModel);
    }

    /** Reads UI-order {@link CarriageEnds} (leftEnd, rightEnd) for one carriage in {@code topo}. */
    public static CarriageEnds readCarriageEnds(
            ConsistTopology topo,
            UUID carriageId,
            boolean uiOrderReversed,
            TrainSimulationWorld sim,
            CouplerRegistry couplers,
            double gameTime) {
        Objects.requireNonNull(topo, "topo");
        CarriageDefinition def = topo.definition(carriageId);
        if (def == null) {
            return CarriageEnds.NONE;
        }
        boolean reversed = topo.isCarriageReversed(carriageId);
        Set<UUID> coupledIds = collectCoupledEndpointIds(topo);
        VehicleRuntime runtime = runtimeFor(sim, topo.trainId());
        CarriageBlockSpace space = sim == null ? null : sim.consists().blockSpace(carriageId).orElse(null);

        ITrainsCouplerEnd north = extractCouplerEnd(
                def, reversed, true, coupledIds, couplers, space, runtime, gameTime);
        ITrainsCouplerEnd south = extractCouplerEnd(
                def, reversed, false, coupledIds, couplers, space, runtime, gameTime);
        return uiOrderReversed ? new CarriageEnds(south, north) : new CarriageEnds(north, south);
    }

    /**
     * Evaluates whether a coupling endpoint is physically ready to mate, combining any registered
     * {@link VehicleRuntime#couplingAvailable(CouplingEndpoint)} predicate with {@link Crh1aPack#HEAD_COUPLER_POLICY}
     * (CRH1A nose-cover open &amp; coupler fully extended, zero adapters allowed).
     */
    public static boolean isEndpointAvailable(
            UUID carriageId,
            CouplingEndpoint canonicalEp,
            CarriageBlockSpace space,
            VehicleRuntime runtime,
            double gameTime) {
        if (canonicalEp == null) {
            return false;
        }
        if (runtime != null) {
            CouplingEndpoint runtimeEp = findRuntimeEndpoint(runtime, carriageId, canonicalEp.id());
            if (!runtime.couplingAvailable(runtimeEp != null ? runtimeEp : canonicalEp)) {
                return false;
            }
        }
        boolean visualIsCrh1aHead = canonicalEp.visual() != null
                && CRH1A_HEAD_BLOCK_STR.equals(canonicalEp.visual().fixed().block());
        if (space != null) {
            Cell couplerCell = cellForPoint(canonicalEp.blockCenter());
            BlockStateData state = space.getBlock(couplerCell);
            if (Crh1aPack.HEAD_ID.equals(state.blockId())) {
                if (canonicalEp.adapter() != null) {
                    return false;
                }
                boolean stateOpen = state.booleanProperty("open", false);
                HeadCellData.Crh1Head head = state.payloadAs(HeadCellData.Crh1Head.class)
                        .orElse(HeadCellData.Crh1Head.DEFAULT);
                return head.ready(stateOpen, gameTime);
            }
            if (visualIsCrh1aHead) {
                return false;
            }
        } else if (visualIsCrh1aHead) {
            if (canonicalEp.adapter() != null) {
                return false;
            }
            return "true".equals(canonicalEp.visual().fixed().properties().get("open"));
        }
        return true;
    }

    /** Returns {@code true} iff the consist and every carriage/bogey in its runtime are below {@link #MAX_STOPPED_SPEED_MPS}. */
    public static boolean isConsistStopped(TrainSimulationWorld sim, UUID trainId) {
        if (sim == null || trainId == null) {
            return false;
        }
        ConsistTopology topo = sim.consists().consist(trainId).orElse(null);
        if (topo == null) {
            return false;
        }
        if (Math.abs(topo.speedMps()) > MAX_STOPPED_SPEED_MPS) {
            return false;
        }
        Optional<TrainSimulationWorld.ConsistState> stateOpt = sim.runtimeState(trainId);
        if (stateOpt.isEmpty()) {
            return true;
        }
        TrainSimulationWorld.ConsistState state = stateOpt.get();
        if (Math.abs(state.lastSpeedMps()) > MAX_STOPPED_SPEED_MPS) {
            return false;
        }
        VehicleRuntime rt = state.runtime();
        for (UUID cid : topo.orderedCarriages()) {
            try {
                if (Math.abs(rt.speed(cid)) > MAX_STOPPED_SPEED_MPS) {
                    return false;
                }
                CarriageDefinition rtDef = rt.definition(cid);
                for (BogeyDefinition bogey : rtDef.baseBogeys()) {
                    if (Math.abs(rt.bogeySpeed(bogey.id())) > MAX_STOPPED_SPEED_MPS) {
                        return false;
                    }
                }
            } catch (RuntimeException ex) {
                return false;
            }
        }
        return true;
    }

    // =========================================================================
    // Real-Time Client Preview & Pre-Flight Seam Validation
    // =========================================================================

    /**
     * Validates moving carriage {@code fromLocal} to {@code toLocal} inside {@code windowEnds}, checking
     * every internal seam plus optional out-of-window boundaries. Returns {@code null} when every seam mates.
     */
    public static ITrainsCouplerEnd.MateFailure validateProposedOrder(
            List<CarriageEnds> windowEnds,
            int fromLocal,
            int toLocal,
            ITrainsCouplerEnd boundaryBefore,
            ITrainsCouplerEnd boundaryAfter) {
        return validateProposedOrder(
                windowEnds,
                fromLocal,
                toLocal,
                boundaryBefore != null && boundaryBefore.present(),
                boundaryBefore,
                boundaryAfter != null && boundaryAfter.present(),
                boundaryAfter);
    }

    /**
     * Validates moving carriage {@code fromLocal} to {@code toLocal} inside {@code windowEnds}, using
     * explicit out-of-window neighbor flags ({@code hasBoundaryBefore} / {@code hasBoundaryAfter})
     * from {@link WindowSlice}. Returns {@code null} when every seam mates.
     */
    public static ITrainsCouplerEnd.MateFailure validateProposedOrder(
            List<CarriageEnds> windowEnds,
            int fromLocal,
            int toLocal,
            boolean hasBoundaryBefore,
            ITrainsCouplerEnd boundaryBefore,
            boolean hasBoundaryAfter,
            ITrainsCouplerEnd boundaryAfter) {
        ValidationError err = validateReorderDetailed(
                windowEnds, 0, fromLocal, toLocal,
                hasBoundaryBefore, boundaryBefore, hasBoundaryAfter, boundaryAfter);
        return err == null ? null : toMateFailure(err.errorCode());
    }

    /**
     * Validates flipping carriage {@code localIndex} 180 degrees inside {@code windowEnds}, checking its
     * left and right seams (including out-of-window boundaries when active). Returns {@code null} when valid.
     */
    public static ITrainsCouplerEnd.MateFailure validateProposedFlip180(
            List<CarriageEnds> windowEnds,
            int localIndex,
            ITrainsCouplerEnd boundaryBefore,
            ITrainsCouplerEnd boundaryAfter) {
        return validateProposedFlip180(
                windowEnds,
                localIndex,
                boundaryBefore != null && boundaryBefore.present(),
                boundaryBefore,
                boundaryAfter != null && boundaryAfter.present(),
                boundaryAfter);
    }

    /**
     * Validates flipping carriage {@code localIndex} 180 degrees inside {@code windowEnds}, using
     * explicit out-of-window neighbor flags ({@code hasBoundaryBefore} / {@code hasBoundaryAfter})
     * from {@link WindowSlice}. Returns {@code null} when valid.
     */
    public static ITrainsCouplerEnd.MateFailure validateProposedFlip180(
            List<CarriageEnds> windowEnds,
            int localIndex,
            boolean hasBoundaryBefore,
            ITrainsCouplerEnd boundaryBefore,
            boolean hasBoundaryAfter,
            ITrainsCouplerEnd boundaryAfter) {
        ValidationError err = validateFlip180Detailed(
                windowEnds, 0, localIndex,
                hasBoundaryBefore, boundaryBefore, hasBoundaryAfter, boundaryAfter);
        return err == null ? null : toMateFailure(err.errorCode());
    }

    /**
     * Detailed reorder preview validation returning a structured {@link ValidationError} carrying exact
     * 1-based UI carriage numbers and mismatched coupler model IDs (verbatim to {@code iTrainsConsistBar}).
     */
    public static ValidationError validateReorderDetailed(
            List<CarriageEnds> windowEnds,
            int windowStart,
            int fromLocal,
            int toLocal,
            boolean hasBoundaryBefore,
            ITrainsCouplerEnd boundaryBefore,
            boolean hasBoundaryAfter,
            ITrainsCouplerEnd boundaryAfter) {
        if (windowEnds == null || windowEnds.isEmpty()) {
            return ValidationError.ofCode(ErrorCode.OUT_OF_RANGE);
        }
        int n = windowEnds.size();
        if (fromLocal < 0 || fromLocal >= n || toLocal < 0 || toLocal >= n) {
            return ValidationError.ofCode(ErrorCode.OUT_OF_RANGE);
        }
        if (fromLocal == toLocal) {
            return null;
        }
        int baseStart = Math.max(0, windowStart);

        List<CarriageEnds> proposed = new ArrayList<>(n);
        for (CarriageEnds pair : windowEnds) {
            proposed.add(pair == null ? CarriageEnds.NONE : pair);
        }
        CarriageEnds moved = proposed.remove(fromLocal);
        proposed.add(toLocal, moved);

        if (hasBoundaryBefore) {
            ITrainsCouplerEnd left = boundaryBefore == null ? ITrainsCouplerEnd.NONE : boundaryBefore;
            ITrainsCouplerEnd right = proposed.get(0).leftEnd();
            ITrainsCouplerEnd.MateFailure fail = ITrainsCouplerEnd.checkMate(left, right);
            if (fail != null) {
                return ValidationError.ofSeam(fail, baseStart, baseStart + 1, left, right);
            }
        }
        for (int i = 0; i < n - 1; i++) {
            ITrainsCouplerEnd left = proposed.get(i).rightEnd();
            ITrainsCouplerEnd right = proposed.get(i + 1).leftEnd();
            ITrainsCouplerEnd.MateFailure fail = ITrainsCouplerEnd.checkMate(left, right);
            if (fail != null) {
                return ValidationError.ofSeam(fail, baseStart + i + 1, baseStart + i + 2, left, right);
            }
        }
        if (hasBoundaryAfter) {
            ITrainsCouplerEnd left = proposed.get(n - 1).rightEnd();
            ITrainsCouplerEnd right = boundaryAfter == null ? ITrainsCouplerEnd.NONE : boundaryAfter;
            ITrainsCouplerEnd.MateFailure fail = ITrainsCouplerEnd.checkMate(left, right);
            if (fail != null) {
                return ValidationError.ofSeam(fail, baseStart + n, baseStart + n + 1, left, right);
            }
        }
        return null;
    }

    /**
     * Detailed 180-degree flip preview validation checking only the seams immediately adjacent to
     * {@code localIndex} (including out-of-window boundaries when active).
     */
    public static ValidationError validateFlip180Detailed(
            List<CarriageEnds> windowEnds,
            int windowStart,
            int localIndex,
            boolean hasBoundaryBefore,
            ITrainsCouplerEnd boundaryBefore,
            boolean hasBoundaryAfter,
            ITrainsCouplerEnd boundaryAfter) {
        if (windowEnds == null || windowEnds.isEmpty()) {
            return ValidationError.ofCode(ErrorCode.OUT_OF_RANGE);
        }
        int n = windowEnds.size();
        if (localIndex < 0 || localIndex >= n) {
            return ValidationError.ofCode(ErrorCode.OUT_OF_RANGE);
        }
        int baseStart = Math.max(0, windowStart);
        CarriageEnds target = windowEnds.get(localIndex);
        CarriageEnds flipped = (target == null ? CarriageEnds.NONE : target).flipped();

        if (localIndex > 0) {
            CarriageEnds prev = windowEnds.get(localIndex - 1);
            ITrainsCouplerEnd left = (prev == null ? CarriageEnds.NONE : prev).rightEnd();
            ITrainsCouplerEnd right = flipped.leftEnd();
            ITrainsCouplerEnd.MateFailure fail = ITrainsCouplerEnd.checkMate(left, right);
            if (fail != null) {
                return ValidationError.ofSeam(fail, baseStart + localIndex, baseStart + localIndex + 1, left, right);
            }
        } else if (hasBoundaryBefore) {
            ITrainsCouplerEnd left = boundaryBefore == null ? ITrainsCouplerEnd.NONE : boundaryBefore;
            ITrainsCouplerEnd right = flipped.leftEnd();
            ITrainsCouplerEnd.MateFailure fail = ITrainsCouplerEnd.checkMate(left, right);
            if (fail != null) {
                return ValidationError.ofSeam(fail, baseStart, baseStart + 1, left, right);
            }
        }

        if (localIndex < n - 1) {
            CarriageEnds next = windowEnds.get(localIndex + 1);
            ITrainsCouplerEnd left = flipped.rightEnd();
            ITrainsCouplerEnd right = (next == null ? CarriageEnds.NONE : next).leftEnd();
            ITrainsCouplerEnd.MateFailure fail = ITrainsCouplerEnd.checkMate(left, right);
            if (fail != null) {
                return ValidationError.ofSeam(
                        fail, baseStart + localIndex + 1, baseStart + localIndex + 2, left, right);
            }
        } else if (hasBoundaryAfter) {
            ITrainsCouplerEnd left = flipped.rightEnd();
            ITrainsCouplerEnd right = boundaryAfter == null ? ITrainsCouplerEnd.NONE : boundaryAfter;
            ITrainsCouplerEnd.MateFailure fail = ITrainsCouplerEnd.checkMate(left, right);
            if (fail != null) {
                return ValidationError.ofSeam(fail, baseStart + n, baseStart + n + 1, left, right);
            }
        }
        return null;
    }

    // =========================================================================
    // Authoritative Consist Operation Execution (Atomic with Full Error Parity)
    // =========================================================================

    /**
     * Executes an authoritative consist structural operation ({@link Action#MOVE_LEFT},
     * {@link Action#MOVE_RIGHT}, {@link Action#REORDER}, or {@link Action#FLIP_180}) directly against
     * {@link TrainSimulationWorld}, deriving UI order and 32-car window from the live consist state.
     */
    public static Result execute(
            Request req,
            TrainSimulationWorld sim,
            CouplerRegistry couplers) {
        if (req == null || req.carriageId() == null || sim == null) {
            return Result.failure(req == null ? Action.REORDER : req.action(),
                    ErrorCode.UNSUPPORTED, 0, 0, 0, true);
        }
        ConsistTopology topo = resolveTopology(sim, req.trainId(), req.carriageId());
        if (topo == null) {
            return Result.failure(req.action(), ErrorCode.CARRIAGE_UNLOADED, 0, 0, 0, true);
        }
        boolean uiOrderReversed = detectUiOrderReversed(topo, sim.consists());
        List<UUID> fullUiOrder = buildFullUiOrder(topo, uiOrderReversed);
        WindowSlice slice = computeWindow(topo, req.carriageId(), uiOrderReversed, sim, couplers, sim.tickIndex());
        return execute(req, sim, couplers, fullUiOrder, slice.windowStart(), uiOrderReversed, sim.tickIndex());
    }

    /**
     * Session-aware authoritative consist operation execution verifying that the live consist still
     * matches the session's {@code expectedFullUiOrder} and {@code windowStart} (reporting
     * {@link ErrorCode#CONSIST_CHANGED} if modified concurrently), checking all runtime/coupler
     * preconditions, and applying atomically with rollback on failure.
     */
    public static Result execute(
            Request req,
            TrainSimulationWorld sim,
            CouplerRegistry couplers,
            List<UUID> expectedFullUiOrder,
            int windowStart,
            boolean uiOrderReversed,
            double gameTime) {
        Action action = req == null ? Action.REORDER : req.action();
        if (req == null || req.carriageId() == null || sim == null) {
            return Result.failure(action, ErrorCode.UNSUPPORTED, 0, 0, 0, true);
        }

        ConsistManager consists = sim.consists();
        ConsistTopology topo = resolveTopology(sim, req.trainId(), req.carriageId());
        if (topo == null) {
            return Result.failure(action, ErrorCode.CARRIAGE_UNLOADED, 0, 0, 0, true);
        }

        List<UUID> liveFullUiOrder = buildFullUiOrder(topo, uiOrderReversed);
        int total = liveFullUiOrder.size();
        int safeWindowStart = Math.max(0, Math.min(windowStart, Math.max(0, total - 1)));
        int windowEnd = Math.min(total, safeWindowStart + MAX_WINDOW_CARRIAGES);
        int visibleCount = windowEnd - safeWindowStart;
        boolean stopped = isConsistStopped(sim, topo.trainId());

        List<CarriageEnds> currentEnds = readWindowEnds(
                topo, liveFullUiOrder, safeWindowStart, windowEnd, uiOrderReversed, sim, couplers, gameTime);

        int fromUi = liveFullUiOrder.indexOf(req.carriageId());
        int fromLocal = fromUi >= 0 ? Math.max(0, Math.min(fromUi - safeWindowStart, Math.max(0, visibleCount - 1))) : 0;

        // 1. Verify consist membership & order have not changed since session opened
        if (expectedFullUiOrder != null && !expectedFullUiOrder.isEmpty()
                && !expectedFullUiOrder.equals(liveFullUiOrder)) {
            return Result.failure(action, ErrorCode.CONSIST_CHANGED,
                    fromLocal, fromLocal, fromLocal, stopped, List.of(), currentEnds);
        }
        if (fromUi < 0) {
            return Result.failure(action, ErrorCode.CONSIST_CHANGED,
                    0, 0, 0, stopped, List.of(), currentEnds);
        }

        // 2. Verify live derailment, runtime support, route validity, speed, and active approaches
        if (topo.derailState().isDerailed()) {
            return Result.failure(action, ErrorCode.TRAIN_DERAILED,
                    fromLocal, fromLocal, fromLocal, stopped, List.of(), currentEnds);
        }
        Optional<TrainSimulationWorld.ConsistState> stateOpt = sim.runtimeState(topo.trainId());
        if (stateOpt.isEmpty()) {
            return Result.failure(action, ErrorCode.UNSUPPORTED,
                    fromLocal, fromLocal, fromLocal, stopped, List.of(), currentEnds);
        }
        VehicleRuntime rt = stateOpt.get().runtime();
        TrackPath path = rt.path();
        if (path == null || path.minimumDistance() >= path.maximumDistance()) {
            return Result.failure(action, ErrorCode.ROUTE_INVALID,
                    fromLocal, fromLocal, fromLocal, stopped, List.of(), currentEnds);
        }
        if (!stopped) {
            return Result.failure(action, ErrorCode.TRAIN_MOVING,
                    fromLocal, fromLocal, fromLocal, false, List.of(), currentEnds);
        }
        if (hasActiveApproach(rt, topo)) {
            return Result.failure(action, ErrorCode.ACTIVE_APPROACH,
                    fromLocal, fromLocal, fromLocal, true, List.of(), currentEnds);
        }

        // 3. Validate local window bounds & compute target UI index
        int exactFromLocal = fromUi - safeWindowStart;
        if (exactFromLocal < 0 || exactFromLocal >= visibleCount) {
            return Result.failure(action, ErrorCode.OUT_OF_RANGE,
                    fromLocal, fromLocal, fromLocal, true, List.of(), currentEnds);
        }

        int toUi;
        int toLocal;
        switch (action) {
            case MOVE_LEFT -> {
                toLocal = exactFromLocal - 1;
                if (toLocal < 0) {
                    return Result.failure(action, ErrorCode.OUT_OF_RANGE,
                            exactFromLocal, exactFromLocal, exactFromLocal, true, List.of(), currentEnds);
                }
                toUi = safeWindowStart + toLocal;
            }
            case MOVE_RIGHT -> {
                toLocal = exactFromLocal + 1;
                if (toLocal >= visibleCount) {
                    return Result.failure(action, ErrorCode.OUT_OF_RANGE,
                            exactFromLocal, exactFromLocal, exactFromLocal, true, List.of(), currentEnds);
                }
                toUi = safeWindowStart + toLocal;
            }
            case REORDER -> {
                toLocal = req.targetIndex();
                if (toLocal < 0 || toLocal >= visibleCount) {
                    return Result.failure(action, ErrorCode.OUT_OF_RANGE,
                            exactFromLocal, exactFromLocal, exactFromLocal, true, List.of(), currentEnds);
                }
                toUi = safeWindowStart + toLocal;
                if (toUi == fromUi) {
                    return Result.failure(action, ErrorCode.OUT_OF_RANGE,
                            exactFromLocal, exactFromLocal, exactFromLocal, true, List.of(), currentEnds);
                }
            }
            case FLIP_180 -> {
                toLocal = exactFromLocal;
                toUi = fromUi;
            }
            default -> {
                return Result.failure(action, ErrorCode.UNSUPPORTED,
                        exactFromLocal, exactFromLocal, exactFromLocal, true, List.of(), currentEnds);
            }
        }

        // 4. Construct proposed canonical high-to-low order, reversal column, and newly-flipped set
        List<UUID> nextFullUiOrder = new ArrayList<>(liveFullUiOrder);
        Set<UUID> flippedNow;
        if (action == Action.FLIP_180) {
            flippedNow = Set.of(req.carriageId());
        } else {
            UUID moved = nextFullUiOrder.remove(fromUi);
            nextFullUiOrder.add(toUi, moved);
            flippedNow = Set.of();
        }

        List<UUID> newHighToLow = new ArrayList<>(nextFullUiOrder);
        if (uiOrderReversed) {
            Collections.reverse(newHighToLow);
        }
        List<Boolean> newHighToLowReversed = new ArrayList<>(total);
        for (UUID cid : newHighToLow) {
            boolean prevRev = topo.isCarriageReversed(cid);
            newHighToLowReversed.add(flippedNow.contains(cid) ? !prevRev : prevRev);
        }

        // 5. Authoritative pre-validation of EVERY junction in proposed consist (including CRH1A readiness)
        Set<UUID> coupledIds = collectCoupledEndpointIds(topo);
        for (int k = 0; k < total - 1; k++) {
            UUID highId = newHighToLow.get(k);
            UUID lowId = newHighToLow.get(k + 1);
            boolean highRev = newHighToLowReversed.get(k);
            boolean lowRev = newHighToLowReversed.get(k + 1);
            CarriageDefinition highDef = topo.definition(highId);
            CarriageDefinition lowDef = topo.definition(lowId);
            CarriageBlockSpace highSpace = consists.blockSpace(highId).orElse(null);
            CarriageBlockSpace lowSpace = consists.blockSpace(lowId).orElse(null);

            ITrainsCouplerEnd highSouth = extractCouplerEnd(
                    highDef, highRev, false, coupledIds, couplers, highSpace, rt, gameTime);
            ITrainsCouplerEnd lowNorth = extractCouplerEnd(
                    lowDef, lowRev, true, coupledIds, couplers, lowSpace, rt, gameTime);
            ITrainsCouplerEnd.MateFailure fail = ITrainsCouplerEnd.checkMate(highSouth, lowNorth);
            if (fail != null) {
                ErrorCode code = ErrorCode.fromMateFailure(fail);
                List<String> args = formatJunctionErrorArgs(
                        code, k, total, uiOrderReversed, safeWindowStart, highSouth, lowNorth);
                return Result.failure(action, code,
                        exactFromLocal, toLocal, exactFromLocal, true, args, currentEnds);
            }
        }

        // 6. Commit atomically through TrainSimulationWorld
        try {
            boolean applied = sim.rearrangeConsist(
                    topo.trainId(), newHighToLow, newHighToLowReversed, flippedNow);
            if (!applied) {
                return Result.failure(action, ErrorCode.CARRIAGE_UNLOADED,
                        exactFromLocal, toLocal, exactFromLocal, true, List.of(), currentEnds);
            }
        } catch (RuntimeException ex) {
            TranslatedError translated = translateConsistException(ex, total, uiOrderReversed, safeWindowStart);
            boolean postStopped = translated.code != ErrorCode.TRAIN_MOVING && isConsistStopped(sim, topo.trainId());
            return Result.failure(action, translated.code,
                    exactFromLocal, toLocal, exactFromLocal, postStopped, translated.args, currentEnds);
        }

        // 7. Re-read updated window coupler ends after successful atomic commit
        ConsistTopology updatedTopo = consists.consist(topo.trainId()).orElse(topo);
        List<UUID> updatedUiOrder = buildFullUiOrder(updatedTopo, uiOrderReversed);
        List<CarriageEnds> updatedEnds = readWindowEnds(
                updatedTopo, updatedUiOrder, safeWindowStart, windowEnd, uiOrderReversed, sim, couplers, gameTime);
        String toastKey = action == Action.FLIP_180
                ? ITrainsConsistOp.FLIPPED_TOAST_KEY
                : ITrainsConsistOp.REORDERED_TOAST_KEY;
        List<String> toastArgs = action == Action.FLIP_180
                ? List.of(Integer.toString(toLocal + 1))
                : List.of(Integer.toString(exactFromLocal + 1), Integer.toString(toLocal + 1));
        return Result.success(action, exactFromLocal, toLocal, toLocal, true, toastKey, toastArgs, updatedEnds);
    }

    /**
     * Converts a 0-based high-to-low junction index ({@code k} between {@code orderedHighToLow[k]} and
     * {@code orderedHighToLow[k+1]}) into 1-based {@code [leftUiCar, rightUiCar]} indices matching
     * original {@code CreateiTrainsConsistController.junctionToUiCars}.
     */
    public static int[] junctionToUiCars(int junctionIndex, int totalSize, boolean uiOrderReversed) {
        return junctionToUiCars(junctionIndex, totalSize, uiOrderReversed, 0);
    }

    /**
     * Window-aware variant converting a 0-based high-to-low junction index into 1-based window-local
     * {@code [leftUiCar, rightUiCar]} indices by subtracting {@code windowStart} after reversal and
     * clamping to {@code >= 1}.
     */
    public static int[] junctionToUiCars(
            int junctionIndex, int totalSize, boolean uiOrderReversed, int windowStart) {
        int leftUiCar = uiOrderReversed ? (totalSize - 1 - junctionIndex) : (junctionIndex + 1);
        int rightUiCar = uiOrderReversed ? (totalSize - junctionIndex) : (junctionIndex + 2);
        int offset = Math.max(0, windowStart);
        return new int[]{Math.max(1, leftUiCar - offset), Math.max(1, rightUiCar - offset)};
    }

    // =========================================================================
    // Internal Helpers
    // =========================================================================

    private record TranslatedError(ErrorCode code, List<String> args) {}

    private static TranslatedError translateConsistException(
            RuntimeException ex, int totalSize, boolean uiOrderReversed, int windowStart) {
        String raw = ex == null ? "" : ex.getMessage();
        ErrorCode code = ErrorCode.fromProtocolCode(raw);
        if (raw == null || raw.isEmpty() || !code.isCouplerSeamError()) {
            return new TranslatedError(code, List.of());
        }
        String[] parts = raw.split("\\|", -1);
        int junctionIdx = 0;
        if (parts.length >= 2) {
            try {
                junctionIdx = Math.max(0, Integer.parseInt(parts[1]));
            } catch (NumberFormatException ignored) {
                junctionIdx = 0;
            }
        }
        int[] uiCars = junctionToUiCars(junctionIdx, totalSize, uiOrderReversed, windowStart);
        if (code == ErrorCode.MODEL_MISMATCH) {
            String mHigh = parts.length >= 3 && !parts[2].isEmpty() ? parts[2] : "?";
            String mLow = parts.length >= 4 && !parts[3].isEmpty() ? parts[3] : "?";
            String leftModel = uiOrderReversed ? mLow : mHigh;
            String rightModel = uiOrderReversed ? mHigh : mLow;
            return new TranslatedError(code, List.of(
                    Integer.toString(uiCars[0]),
                    Integer.toString(uiCars[1]),
                    leftModel,
                    rightModel));
        }
        return new TranslatedError(code, List.of(
                Integer.toString(uiCars[0]),
                Integer.toString(uiCars[1])));
    }

    private static List<String> formatJunctionErrorArgs(
            ErrorCode code,
            int junctionIdx,
            int totalSize,
            boolean uiOrderReversed,
            int windowStart,
            ITrainsCouplerEnd highSouth,
            ITrainsCouplerEnd lowNorth) {
        int[] uiCars = junctionToUiCars(junctionIdx, totalSize, uiOrderReversed, windowStart);
        if (code == ErrorCode.MODEL_MISMATCH) {
            boolean direct = highSouth.directOnly() || lowNorth.directOnly();
            String mHigh = direct && !highSouth.model().isEmpty() ? highSouth.model() : highSouth.effectiveModel();
            String mLow = direct && !lowNorth.model().isEmpty() ? lowNorth.model() : lowNorth.effectiveModel();
            if (mHigh.isEmpty()) mHigh = "?";
            if (mLow.isEmpty()) mLow = "?";
            String leftModel = uiOrderReversed ? mLow : mHigh;
            String rightModel = uiOrderReversed ? mHigh : mLow;
            return List.of(
                    Integer.toString(uiCars[0]),
                    Integer.toString(uiCars[1]),
                    leftModel,
                    rightModel);
        }
        if (code.isCouplerSeamError()) {
            return List.of(Integer.toString(uiCars[0]), Integer.toString(uiCars[1]));
        }
        return List.of();
    }

    private static List<CarriageEnds> readWindowEnds(
            ConsistTopology topo,
            List<UUID> fullUiOrder,
            int windowStart,
            int windowEnd,
            boolean uiOrderReversed,
            TrainSimulationWorld sim,
            CouplerRegistry couplers,
            double gameTime) {
        int count = Math.max(0, windowEnd - windowStart);
        if (count == 0) {
            return List.of();
        }
        List<CarriageEnds> out = new ArrayList<>(count);
        for (int i = windowStart; i < windowEnd; i++) {
            out.add(readCarriageEnds(topo, fullUiOrder.get(i), uiOrderReversed, sim, couplers, gameTime));
        }
        return List.copyOf(out);
    }

    private static ConsistTopology resolveTopology(TrainSimulationWorld sim, UUID trainId, UUID carriageId) {
        ConsistManager consists = sim.consists();
        if (trainId != null) {
            Optional<ConsistTopology> byTrain = consists.consist(trainId);
            if (byTrain.isPresent()) {
                return byTrain.get();
            }
        }
        return carriageId == null ? null : consists.consistOfCarriage(carriageId).orElse(null);
    }

    private static boolean detectUiOrderReversed(ConsistTopology topo, ConsistManager consists) {
        List<UUID> ordered = topo.orderedCarriages();
        if (ordered.size() < 2) {
            return false;
        }
        CarriageRole firstRole = detectCarriageRole(consists.blockSpace(ordered.get(0)).orElse(null));
        CarriageRole lastRole = detectCarriageRole(consists.blockSpace(ordered.get(ordered.size() - 1)).orElse(null));
        return !firstRole.isLeadCapable() && lastRole.isLeadCapable();
    }

    private static boolean hasActiveApproach(VehicleRuntime rt, ConsistTopology topo) {
        List<CouplingApproach> approaches = rt.approaches();
        if (approaches.isEmpty()) {
            return false;
        }
        Set<UUID> consistEndpointIds = new HashSet<>();
        for (CarriageDefinition def : topo.definitions().values()) {
            for (CouplingEndpoint ep : def.baseCouplings()) {
                consistEndpointIds.add(ep.id());
            }
        }
        for (CouplingApproach approach : approaches) {
            if (consistEndpointIds.contains(approach.first()) || consistEndpointIds.contains(approach.second())) {
                return true;
            }
        }
        return false;
    }

    private static CarriageRole classifyCellRole(BlockId blockId, Optional<CellPayload> payloadOpt) {
        if (LOCOMOTIVE_BLOCKS.contains(blockId)) {
            return CarriageRole.LOCOMOTIVE;
        }
        if (payloadOpt != null && payloadOpt.isPresent()) {
            CellPayload p = payloadOpt.get();
            if (p instanceof HeadCellData.Ss7dHead || p instanceof HeadCellData.Cr200jFront) {
                return CarriageRole.LOCOMOTIVE;
            }
            if (p instanceof HeadCellData.Crh1Head
                    || p instanceof HeadCellData.Crh2Head
                    || p instanceof ConsoleCellData) {
                return CarriageRole.HEAD;
            }
        }
        if (HEAD_BLOCKS.contains(blockId)) {
            return CarriageRole.HEAD;
        }
        if (blockId.isHexie() && blockId.path().endsWith("driving_console")) {
            return CarriageRole.HEAD;
        }
        return CarriageRole.COACH;
    }

    private static VehicleRuntime runtimeFor(TrainSimulationWorld sim, UUID trainId) {
        if (sim == null || trainId == null) {
            return null;
        }
        return sim.runtimeState(trainId).map(TrainSimulationWorld.ConsistState::runtime).orElse(null);
    }

    private static CouplingEndpoint findRuntimeEndpoint(VehicleRuntime rt, UUID carriageId, UUID endpointId) {
        if (rt == null || carriageId == null || endpointId == null) {
            return null;
        }
        try {
            CarriageDefinition rtDef = rt.definition(carriageId);
            for (CouplingEndpoint ep : rtDef.couplings()) {
                if (endpointId.equals(ep.id())) {
                    return ep;
                }
            }
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        return null;
    }

    private static Set<UUID> collectCoupledEndpointIds(ConsistTopology topo) {
        if (topo == null || topo.connections().isEmpty()) {
            return Set.of();
        }
        Set<UUID> ids = new HashSet<>(topo.connections().size() * 2);
        for (CouplingConnection c : topo.connections()) {
            ids.add(c.first());
            ids.add(c.second());
        }
        return ids;
    }

    private static CouplingEndpoint effectiveEndpoint(CouplingEndpoint raw, CarriageBlockSpace space) {
        if (raw.adapter() != null || space == null) {
            return raw;
        }
        Cell couplerCell = cellForPoint(raw.blockCenter());
        Optional<CouplerCellData> couplerData = space.getBlock(couplerCell).payloadAs(CouplerCellData.class);
        if (couplerData.isPresent() && couplerData.get().adapter().isPresent()) {
            CouplerAdapter adapter = toCouplerAdapter(raw.model(), couplerData.get().adapter().get());
            if (adapter != null) {
                return raw.withAdapter(adapter);
            }
        }
        return raw;
    }

    private static CouplerAdapter toCouplerAdapter(String baseModel, CouplerCellData.AdapterRecord record) {
        if (record == null) {
            return null;
        }
        List<CouplerCellData.AdapterRecord> rawItems = record.items();
        List<CouplerAdapter> converted = new ArrayList<>(rawItems.size());
        for (CouplerCellData.AdapterRecord item : rawItems) {
            converted.add(new CouplerAdapter(
                    item.itemId(), item.firstModel(), item.secondModel(), item.thickness(), item.offset()));
        }
        try {
            return CouplerAdapter.stack(baseModel, converted);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static boolean isDirectOnly(CouplingEndpoint ep, CouplerRegistry couplers) {
        if (CouplingRules.isDirectOnly(ep.model()) || CouplingRules.isDirectOnly(ep.effectiveModel())) {
            return true;
        }
        if (ep.visual() != null && CRH1A_HEAD_BLOCK_STR.equals(ep.visual().fixed().block())) {
            return true;
        }
        if (couplers != null) {
            String canonicalModel = CouplerAdapter.canonicalizeModel(ep.model());
            String canonicalEffective = CouplerAdapter.canonicalizeModel(ep.effectiveModel());
            for (CouplerType type : couplers.allTypes()) {
                if (!type.directOnly()) continue;
                String typeModel = CouplerAdapter.canonicalizeModel(type.model());
                if (typeModel.equals(canonicalModel) || typeModel.equals(canonicalEffective)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ITrainsCouplerEnd.MateFailure toMateFailure(ErrorCode code) {
        if (code == null) return null;
        return switch (code) {
            case MISSING_HIGH_COUPLER -> ITrainsCouplerEnd.MateFailure.MISSING_LEFT;
            case MISSING_LOW_COUPLER -> ITrainsCouplerEnd.MateFailure.MISSING_RIGHT;
            case NON_RIGID -> ITrainsCouplerEnd.MateFailure.NON_RIGID;
            case NOT_READY -> ITrainsCouplerEnd.MateFailure.NOT_READY;
            case DIRECT_ONLY_ADAPTER -> ITrainsCouplerEnd.MateFailure.DIRECT_ONLY_ADAPTER;
            case MODEL_MISMATCH -> ITrainsCouplerEnd.MateFailure.MODEL_MISMATCH;
            default -> null;
        };
    }

    private static Cell cellForPoint(Point3 point) {
        return new Cell(
                (int) Math.floor(point.x()),
                (int) Math.floor(point.y()),
                (int) Math.floor(point.z()));
    }
}
