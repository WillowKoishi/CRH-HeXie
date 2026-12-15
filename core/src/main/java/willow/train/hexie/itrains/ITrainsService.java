package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.panel.PanelFramework;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockSpaceOps;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.custom.freeplace.FreePlaceBlockType;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.itrains.ITrainsCarriageFacets.ApplyPlan;
import willow.train.hexie.itrains.ITrainsCarriageFacets.BogeyEditDelta;
import willow.train.hexie.itrains.ITrainsCarriageFacets.ScanOutput;
import willow.train.hexie.itrains.ITrainsConsistController.WindowSlice;
import willow.train.hexie.itrains.ITrainsConsistOp.CarriageEnds;
import willow.train.hexie.itrains.ITrainsSnapshot.CarriageRole;
import willow.train.hexie.itrains.ITrainsSnapshot.CarriageSnapshot;
import willow.train.hexie.itrains.ITrainsSnapshot.ConsistSummary;
import willow.train.hexie.itrains.ITrainsSnapshot.SessionBundle;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.running.bogey.BogeyRegistry;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.runtime.TrainSimulationWorld;

/**
 * Pure-Java iTrains service facade orchestrating unified static &amp; running carriage scanning,
 * facet application (including Z0 {@link PanelFramework} addon facets), live running bogey physics
 * synchronization (P0-2: floor height, carriage-forward longitudinal shifts with atomic revert on
 * coupling conflict, bogey reversals, and {@code crh2a_head} integrated bogeys), stale non-sticker
 * attachment cleanup telemetry (P2-1.8), and server-locked 3D drag mutations for Stickers and
 * FreePlace blocks (P1-34 closure: zero arbitrary client tag/model injection).
 */
public final class ITrainsService {

    // Exact authentic H:\hexie localization keys
    public static final String STATUS_APPLIED = "gui.hexie.itrains.applied";
    public static final String STATUS_APPLIED_CAR = "gui.hexie.itrains.applied_car";
    public static final String STATUS_APPLIED_TOAST = "gui.hexie.itrains.applied_toast";
    public static final String STATUS_NO_TARGETS = "gui.hexie.itrains.no_targets";
    public static final String STATUS_NOT_A_CARRIAGE = "gui.hexie.itrains.not_a_carriage";
    public static final String STATUS_TEMPLATE_SAVED = "gui.hexie.itrains.template_saved";
    public static final String STATUS_BOGEY_OFFSET_FAILED = "gui.hexie.bogey_offset.failed";

    private static final BlockId FREE_PLACE_BLOCK = BlockId.hexie("free_place");
    private static final BlockId FREE_PLACE_SOFT_SEAT_BLOCK = BlockId.hexie("free_place_soft_seat");
    private static final BlockId AC_KLD29_BLOCK = BlockId.hexie("carriage25g_ac_kld29");
    private static final BlockId AC_KLD40_BLOCK = BlockId.hexie("carriage25g_ac_kld40");

    private static final FreePlaceBlockType DEFAULT_SEAT_BLOCK_TYPE =
            FreePlaceBlockType.of(FreePlaceModel.ID_HARD_SEAT, FreePlaceModel.HARD_SEAT, FreePlaceModel.SOFT_SEAT);

    private ITrainsService() {}

    /** High-level iTrains server action dispatch categories. */
    public enum Action {
        APPLY_SINGLE,
        APPLY_CONSIST,
        SAVE_TEMPLATE,
        DRAG_ENTITY,
        CONSIST_OP
    }

    /**
     * Authoritative pure-Java outcome of an iTrains apply or 3D drag operation, carrying exact
     * attachment mutation telemetry ({@link #attachmentsMutated()} for P2-1.8 broadcast) and bogey
     * physics telemetry ({@link #bogeysMutated()} and {@link #isBogeyOffsetFailed()} for P0-2).
     */
    public record ApplyResult(
            boolean success,
            int affectedCells,
            int appliedCategories,
            boolean attachmentsMutated,
            boolean bogeysMutated,
            String statusKey,
            String statusArg
    ) {
        public ApplyResult {
            affectedCells = Math.max(0, affectedCells);
            appliedCategories = Math.max(0, appliedCategories);
            statusKey = statusKey == null ? "" : statusKey;
            statusArg = statusArg == null ? "" : statusArg;
        }

        public static ApplyResult noTargets() {
            return new ApplyResult(false, 0, 0, false, false, STATUS_NO_TARGETS, "");
        }

        public static ApplyResult applied(
                int affectedCells,
                int appliedCategories,
                boolean attachmentsMutated,
                boolean bogeysMutated,
                String statusKey,
                String statusArg) {
            return new ApplyResult(
                    true, affectedCells, appliedCategories, attachmentsMutated, bogeysMutated, statusKey, statusArg);
        }

        public static ApplyResult failure(String statusKey, String statusArg) {
            return new ApplyResult(false, 0, 0, false, false, statusKey, statusArg);
        }

        public boolean isBogeyOffsetFailed() {
            return STATUS_BOGEY_OFFSET_FAILED.equals(statusKey);
        }
    }

    /**
     * Full server-side running-session open payload retaining canonical UI carriage order and
     * reversal direction alongside the client-facing {@link SessionBundle} for subsequent
     * {@link ITrainsConsistController#execute} calls.
     */
    public record RunningSessionContext(
            SessionBundle bundle,
            List<UUID> fullUiOrder,
            boolean uiOrderReversed
    ) {
        public RunningSessionContext {
            Objects.requireNonNull(bundle, "bundle");
            fullUiOrder = fullUiOrder == null ? List.of() : List.copyOf(fullUiOrder);
        }
    }

    // =========================================================================
    // 1. Static Carriage Scanning
    // =========================================================================

    /** Scans a static world carriage's discovered cells into a pure-Java {@link CarriageSnapshot}. */
    public static CarriageSnapshot scanStatic(
            Cell origin,
            List<TypedCellSnapshot> discoveredCells,
            PanelFramework framework) {
        return scanStatic(origin, discoveredCells, null, framework);
    }

    /** Scans a static world carriage with an explicit {@link BogeyRegistry} and {@link PanelFramework}. */
    public static CarriageSnapshot scanStatic(
            Cell origin,
            List<TypedCellSnapshot> discoveredCells,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        ScanOutput scan = ITrainsCarriageFacets.scanStatic(discoveredCells, origin, bogeyRegistry, framework);
        return CarriageSnapshot.forStatic(
                origin,
                scan.structure(),
                scan.counts(),
                scan.data(),
                scan.extraFacetSnapshots()
        );
    }

    /** Scans a static world carriage and builds a complete single-carriage {@link SessionBundle}. */
    public static SessionBundle scanStaticSession(
            Cell origin,
            List<TypedCellSnapshot> discoveredCells,
            boolean openedWithOffhand,
            ITrainsTemplateModel itemTemplate,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        CarriageSnapshot carriage = scanStatic(origin, discoveredCells, bogeyRegistry, framework);
        return SessionBundle.forStatic(carriage, openedWithOffhand, itemTemplate);
    }

    // =========================================================================
    // 2. Running Consist Scanning (32-Car Windowing & Boundary Couplers)
    // =========================================================================

    /**
     * Scans a running train consist centered on {@code clickedCarriageId} into a 32-carriage windowed
     * {@link SessionBundle} ready for server-to-client synchronization.
     */
    public static SessionBundle scanRunningSession(
            UUID trainId,
            UUID clickedCarriageId,
            boolean openedWithOffhand,
            ITrainsTemplateModel itemTemplate,
            TrainSimulationWorld sim,
            Function<UUID, List<TypedCellSnapshot>> cellExtractor,
            CouplerRegistry couplers,
            PanelFramework framework) {
        return scanRunningSession(
                trainId, clickedCarriageId, openedWithOffhand, itemTemplate,
                sim, cellExtractor, id -> RenderPose.IDENTITY, couplers, framework);
    }

    /**
     * Scans a running train consist centered on {@code clickedCarriageId} into a 32-carriage windowed
     * {@link SessionBundle}, resolving each visible carriage's world {@link RenderPose}.
     */
    public static SessionBundle scanRunningSession(
            UUID trainId,
            UUID clickedCarriageId,
            boolean openedWithOffhand,
            ITrainsTemplateModel itemTemplate,
            TrainSimulationWorld sim,
            Function<UUID, List<TypedCellSnapshot>> cellExtractor,
            Function<UUID, RenderPose> carriagePoseResolver,
            CouplerRegistry couplers,
            PanelFramework framework) {
        return scanRunningSessionWithContext(
                trainId, clickedCarriageId, null, openedWithOffhand, itemTemplate, "",
                sim, cellExtractor, carriagePoseResolver, couplers, null, framework,
                sim == null ? 0.0 : sim.tickIndex()
        ).bundle();
    }

    /**
     * Full running-session scanner returning both the client {@link SessionBundle} and the server's
     * authoritative {@code fullUiOrder} / {@code uiOrderReversed} context for consist edits.
     */
    public static RunningSessionContext scanRunningSessionWithContext(
            UUID trainId,
            UUID clickedCarriageId,
            Cell clickedCell,
            boolean openedWithOffhand,
            ITrainsTemplateModel itemTemplate,
            String trainName,
            TrainSimulationWorld sim,
            Function<UUID, List<TypedCellSnapshot>> cellExtractor,
            CouplerRegistry couplers,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework,
            double gameTime) {
        return scanRunningSessionWithContext(
                trainId, clickedCarriageId, clickedCell, openedWithOffhand, itemTemplate, trainName,
                sim, cellExtractor, id -> RenderPose.IDENTITY, couplers, bogeyRegistry, framework, gameTime);
    }

    /**
     * Full running-session scanner returning both the client {@link SessionBundle} and the server's
     * authoritative {@code fullUiOrder} / {@code uiOrderReversed} context for consist edits, resolving
     * each visible carriage's world {@link RenderPose}.
     */
    public static RunningSessionContext scanRunningSessionWithContext(
            UUID trainId,
            UUID clickedCarriageId,
            Cell clickedCell,
            boolean openedWithOffhand,
            ITrainsTemplateModel itemTemplate,
            String trainName,
            TrainSimulationWorld sim,
            Function<UUID, List<TypedCellSnapshot>> cellExtractor,
            Function<UUID, RenderPose> carriagePoseResolver,
            CouplerRegistry couplers,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework,
            double gameTime) {
        Objects.requireNonNull(sim, "sim");
        ConsistManager consists = sim.consists();
        ConsistTopology topo = resolveTopology(consists, trainId, clickedCarriageId);
        if (topo == null) {
            throw new IllegalArgumentException(
                    "Unknown running consist/carriage: trainId=" + trainId + ", carriageId=" + clickedCarriageId);
        }

        Function<UUID, List<TypedCellSnapshot>> effectiveExtractor = cellExtractor != null
                ? cellExtractor
                : cid -> consists.blockSpace(cid).map(TypedCellSnapshot::captureSpace).orElse(List.of());

        List<UUID> highToLow = topo.orderedCarriages();
        Map<UUID, List<TypedCellSnapshot>> extractedCache = new LinkedHashMap<>(4);
        Map<UUID, CarriageRole> roleByCarriage = new LinkedHashMap<>(4);
        boolean uiOrderReversed = false;
        if (highToLow.size() >= 2) {
            UUID firstId = highToLow.get(0);
            UUID lastId = highToLow.get(highToLow.size() - 1);
            CarriageRole firstRole = detectEdgeCarriageRole(
                    firstId, consists, cellExtractor, extractedCache, roleByCarriage);
            CarriageRole lastRole = detectEdgeCarriageRole(
                    lastId, consists, cellExtractor, extractedCache, roleByCarriage);
            uiOrderReversed = ITrainsConsistController.shouldReverseUiOrder(List.of(firstRole, lastRole));
        }

        List<UUID> fullUiOrder = ITrainsConsistController.buildFullUiOrder(topo, uiOrderReversed);
        WindowSlice slice = ITrainsConsistController.computeWindow(
                topo, clickedCarriageId, uiOrderReversed, sim, couplers, gameTime);

        List<CarriageSnapshot> visibleCarriages = new ArrayList<>(slice.visibleCount());
        for (int localIdx = 0; localIdx < slice.visibleCount(); localIdx++) {
            int uiIdx = slice.windowStart() + localIdx;
            UUID cid = fullUiOrder.get(uiIdx);
            List<TypedCellSnapshot> cells = extractedCache.containsKey(cid)
                    ? extractedCache.get(cid)
                    : safeExtractCells(effectiveExtractor, cid);
            Cell carClickedCell = cid.equals(clickedCarriageId) ? clickedCell : null;
            CarriageDefinition def = topo.definition(cid);
            RenderPose resolvedPose = carriagePoseResolver == null ? null : carriagePoseResolver.apply(cid);
            RenderPose worldPose = resolvedPose != null ? resolvedPose : RenderPose.IDENTITY;

            ScanOutput scan = ITrainsCarriageFacets.scanRunning(
                    cells, carClickedCell, def, bogeyRegistry, framework, worldPose);
            CarriageEnds ends = ITrainsConsistController.readCarriageEnds(
                    topo, cid, uiOrderReversed, sim, couplers, gameTime);
            CarriageRole role = roleByCarriage.get(cid);
            if (role == null) {
                role = cells.isEmpty()
                        ? ITrainsConsistController.detectCarriageRole(consists.blockSpace(cid).orElse(null))
                        : ITrainsConsistController.detectCarriageRole(cells);
            }

            visibleCarriages.add(new CarriageSnapshot(
                    true,
                    topo.trainId(),
                    cid,
                    null,
                    localIdx,
                    role,
                    scan.structure(),
                    ends.leftEnd(),
                    ends.rightEnd(),
                    scan.counts(),
                    scan.data(),
                    scan.extraFacetSnapshots()
            ));
        }

        boolean trainStopped = ITrainsConsistController.isConsistStopped(sim, topo.trainId());
        boolean supportsConsistEdit = sim.runtimeState(topo.trainId()).isPresent()
                && !topo.derailState().isDerailed();

        ConsistSummary summary = new ConsistSummary(
                topo.trainId(),
                trainName == null ? "" : trainName,
                slice.windowStart(),
                slice.totalSize(),
                slice.localClickedIndex(),
                slice.localClickedIndex(),
                supportsConsistEdit,
                trainStopped,
                openedWithOffhand,
                slice.hasBoundaryBeforeFirst(),
                slice.boundaryBeforeFirst(),
                slice.hasBoundaryAfterLast(),
                slice.boundaryAfterLast()
        );

        SessionBundle bundle = new SessionBundle(summary, visibleCarriages, itemTemplate);
        return new RunningSessionContext(bundle, fullUiOrder, uiOrderReversed);
    }

    // =========================================================================
    // 3. Static Carriage Apply
    // =========================================================================

    /**
     * Plans and emits strong-typed {@link TypedCellPatch}es for a static carriage into {@code patchSink}.
     */
    public static ApplyResult applyToStatic(
            List<TypedCellSnapshot> cells,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            Consumer<TypedCellPatch> patchSink,
            PanelFramework framework) {
        return applyToBlockSpace(null, cells, null, draft, mask, extraDraft, null, framework, patchSink);
    }

    /**
     * Plans and emits strong-typed {@link TypedCellPatch}es for a static carriage with clicked-cell
     * fallback (AMEND-4 modern marking) and explicit {@link BogeyRegistry}.
     */
    public static ApplyResult applyToStatic(
            List<TypedCellSnapshot> cells,
            Cell clickedCell,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            BogeyRegistry bogeyRegistry,
            Consumer<TypedCellPatch> patchSink,
            PanelFramework framework) {
        return applyToBlockSpace(null, cells, clickedCell, draft, mask, extraDraft, bogeyRegistry, framework, patchSink);
    }

    /**
     * Plans and atomically applies strong-typed {@link TypedCellPatch}es to a static {@link BlockSpace}
     * (when non-null) and/or emits them to {@code patchSink}, preserving stickers and reporting exact
     * {@link ApplyResult#attachmentsMutated()} telemetry.
     */
    public static ApplyResult applyToBlockSpace(
            BlockSpace space,
            List<TypedCellSnapshot> cells,
            Cell clickedCell,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework,
            Consumer<TypedCellPatch> patchSink) {
        List<TypedCellSnapshot> effectiveCells = cells;
        if ((effectiveCells == null || effectiveCells.isEmpty()) && space != null) {
            effectiveCells = TypedCellSnapshot.captureSpace(space);
        }
        ApplyPlan plan = ITrainsCarriageFacets.planApplyStatic(
                effectiveCells, clickedCell, draft, mask, extraDraft, bogeyRegistry, framework);
        if (plan.isEmpty()) {
            return ApplyResult.noTargets();
        }

        TypedCellPatch.ApplyOutcome outcome = TypedCellPatch.ApplyOutcome.NOOP;
        if (space != null) {
            outcome = BlockSpaceOps.runAtomic(
                    space,
                    BlockSpace.WriteMode.NORMAL,
                    (Function<BlockSpaceOps.Transaction, TypedCellPatch.ApplyOutcome>)
                            tx -> TypedCellPatch.applyAll(tx, plan.patches()));
        }
        if (patchSink != null) {
            for (TypedCellPatch patch : plan.patches()) {
                patchSink.accept(patch);
            }
        }

        boolean attachmentsMutated = plan.attachmentsMutated() || outcome.attachmentsMutated();
        return ApplyResult.applied(
                plan.affectedCells(),
                plan.appliedCategories(),
                attachmentsMutated,
                plan.bogeysMutated(),
                STATUS_APPLIED,
                Integer.toString(plan.affectedCells()));
    }

    // =========================================================================
    // 4. Running Carriage & Consist Apply (P0-2 Bogey Physics + P2-1.8 Sync)
    // =========================================================================

    /**
     * Applies draft edits to one running carriage, updating live bogey floor height, carriage-forward
     * longitudinal mount shifts (reverting failed bogey offsets cleanly to {@code prevLongitudinal}
     * with {@link #STATUS_BOGEY_OFFSET_FAILED}), bogey reversals, {@link CarriageBlockSpace} cells,
     * and emitting patches to {@code patchSink}.
     */
    public static ApplyResult applyToRunningCarriage(
            UUID carriageId,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            TrainSimulationWorld sim,
            Function<UUID, List<TypedCellSnapshot>> cellExtractor,
            BiConsumer<UUID, TypedCellPatch> patchSink,
            PanelFramework framework) {
        return applyToRunningCarriage(
                carriageId, null, Face.NORTH, draft, mask, extraDraft,
                sim, cellExtractor, patchSink, null, framework);
    }

    /**
     * Full running-carriage apply entrypoint supporting clicked-cell fallback, explicit canonical
     * {@code carriageForward} direction, and {@link BogeyRegistry}.
     */
    public static ApplyResult applyToRunningCarriage(
            UUID carriageId,
            Cell clickedCell,
            Face carriageForward,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            TrainSimulationWorld sim,
            Function<UUID, List<TypedCellSnapshot>> cellExtractor,
            BiConsumer<UUID, TypedCellPatch> patchSink,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        if (carriageId == null || sim == null) {
            return ApplyResult.noTargets();
        }
        ConsistManager consists = sim.consists();
        ConsistTopology topo = consists.consistOfCarriage(carriageId).orElse(null);
        if (topo == null) {
            return ApplyResult.noTargets();
        }
        CarriageDefinition def = topo.definition(carriageId);
        CarriageBlockSpace space = consists.blockSpace(carriageId).orElse(null);
        List<TypedCellSnapshot> cells = cellExtractor != null
                ? safeExtractCells(cellExtractor, carriageId)
                : (space != null ? TypedCellSnapshot.captureSpace(space) : List.of());

        ApplyPlan plan = ITrainsCarriageFacets.planApplyRunning(
                cells, clickedCell, def, draft, mask, extraDraft, bogeyRegistry, framework);
        if (plan.isEmpty()) {
            return ApplyResult.noTargets();
        }

        // 1. Apply running bogey physics (P0-2) before committing cell patches so failed shifts revert cleanly
        Face forward = (carriageForward != null && carriageForward.dy() == 0) ? carriageForward : Face.NORTH;
        BogeyPhysicsOutcome bogeyOutcome = applyRunningBogeyPhysics(
                topo.trainId(), carriageId, def, plan, forward, sim);

        // 2. Revert any failed longitudinal offsets inside cell patches while preserving valid edits
        List<TypedCellPatch> effectivePatches = bogeyOutcome.failedLongitudinalOwners.isEmpty()
                ? plan.patches()
                : revertFailedLongitudinalPatches(
                        plan.patches(), plan.bogeyDeltas(), bogeyOutcome.failedLongitudinalOwners, cells, bogeyRegistry);

        // 3. Apply final patches atomically to CarriageBlockSpace (SSOT) and notify sink
        TypedCellPatch.ApplyOutcome spaceOutcome = TypedCellPatch.ApplyOutcome.NOOP;
        if (space != null && !effectivePatches.isEmpty()) {
            spaceOutcome = BlockSpaceOps.runAtomic(
                    space,
                    BlockSpace.WriteMode.NORMAL,
                    (Function<BlockSpaceOps.Transaction, TypedCellPatch.ApplyOutcome>)
                            tx -> TypedCellPatch.applyAll(tx, effectivePatches));
        }
        if (patchSink != null && !effectivePatches.isEmpty()) {
            for (TypedCellPatch patch : effectivePatches) {
                patchSink.accept(carriageId, patch);
            }
        }

        boolean longitudinalFailed = !bogeyOutcome.failedLongitudinalOwners.isEmpty();
        boolean attachmentsMutated = spaceOutcome.attachmentsMutated()
                || effectivePatches.stream().anyMatch(TypedCellPatch::hasAttachmentMutations);
        boolean bogeysMutated = plan.bogeysMutated()
                && (bogeyOutcome.physicsMutated || (!longitudinalFailed && !effectivePatches.isEmpty()));
        int affectedCells = effectivePatches.size();
        boolean anyApplied = affectedCells > 0 || bogeyOutcome.physicsMutated || attachmentsMutated;

        if (longitudinalFailed) {
            int appliedCats = anyApplied ? plan.appliedCategories() : 0;
            return new ApplyResult(
                    anyApplied, affectedCells, appliedCats, attachmentsMutated, bogeysMutated,
                    STATUS_BOGEY_OFFSET_FAILED, "");
        }
        if (!anyApplied) {
            return ApplyResult.noTargets();
        }
        return ApplyResult.applied(
                affectedCells,
                plan.appliedCategories(),
                attachmentsMutated,
                bogeysMutated,
                STATUS_APPLIED,
                Integer.toString(affectedCells));
    }

    /**
     * Batch-applies draft edits across multiple carriages in a running consist (defaulting to the
     * visible session window of {@code trainId} when {@code carriageIds} is null or empty).
     */
    public static ApplyResult applyToConsist(
            UUID trainId,
            List<UUID> carriageIds,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            TrainSimulationWorld sim,
            Function<UUID, List<TypedCellSnapshot>> cellExtractor,
            BiConsumer<UUID, TypedCellPatch> patchSink,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        return applyToConsist(
                trainId, carriageIds, null, draft, mask, extraDraft,
                sim, cellExtractor, patchSink, bogeyRegistry, framework);
    }

    /**
     * Batch-applies draft edits across multiple carriages in a running consist using an optional
     * {@code carriageForwardResolver} (avoiding hardcoded {@link Face#NORTH} for non-north consists),
     * skipping foreign carriage IDs outside {@code trainId}, and bounding default targets to the
     * visible 32-carriage session window starting at {@code 0}.
     */
    public static ApplyResult applyToConsist(
            UUID trainId,
            List<UUID> carriageIds,
            Function<UUID, Face> carriageForwardResolver,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            TrainSimulationWorld sim,
            Function<UUID, List<TypedCellSnapshot>> cellExtractor,
            BiConsumer<UUID, TypedCellPatch> patchSink,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        return applyToConsist(
                trainId, carriageIds, carriageForwardResolver, 0, draft, mask, extraDraft,
                sim, cellExtractor, patchSink, bogeyRegistry, framework);
    }

    /**
     * Batch-applies draft edits across multiple carriages in a running consist using an optional
     * {@code carriageForwardResolver} (avoiding hardcoded {@link Face#NORTH} for non-north consists),
     * skipping foreign carriage IDs outside {@code trainId}, and bounding default targets to the
     * visible 32-carriage session window starting at {@code windowStart}.
     */
    public static ApplyResult applyToConsist(
            UUID trainId,
            List<UUID> carriageIds,
            Function<UUID, Face> carriageForwardResolver,
            int windowStart,
            ITrainsTemplateModel draft,
            int mask,
            Map<String, Map<String, String>> extraDraft,
            TrainSimulationWorld sim,
            Function<UUID, List<TypedCellSnapshot>> cellExtractor,
            BiConsumer<UUID, TypedCellPatch> patchSink,
            BogeyRegistry bogeyRegistry,
            PanelFramework framework) {
        if (sim == null || trainId == null) {
            return ApplyResult.noTargets();
        }
        ConsistTopology topo = sim.consists().consist(trainId).orElse(null);
        if (topo == null) {
            return ApplyResult.noTargets();
        }
        List<UUID> targets;
        Map<UUID, List<TypedCellSnapshot>> extractedCache = null;
        if (carriageIds != null && !carriageIds.isEmpty()) {
            List<UUID> validTargets = new ArrayList<>(carriageIds.size());
            for (UUID cid : carriageIds) {
                if (cid != null && topo.containsCarriage(cid)) {
                    validTargets.add(cid);
                }
            }
            if (validTargets.isEmpty()) {
                return ApplyResult.noTargets();
            }
            targets = validTargets;
        } else {
            List<UUID> ordered = topo.orderedCarriages();
            if (ordered.isEmpty()) {
                return ApplyResult.noTargets();
            }
            if (ordered.size() > ITrainsConsistController.MAX_WINDOW_CARRIAGES || windowStart > 0) {
                ConsistManager consists = sim.consists();
                boolean uiOrderReversed = false;
                if (ordered.size() >= 2) {
                    extractedCache = new LinkedHashMap<>(4);
                    Map<UUID, CarriageRole> roleByCarriage = new LinkedHashMap<>(4);
                    CarriageRole firstRole = detectEdgeCarriageRole(
                            ordered.get(0), consists, cellExtractor, extractedCache, roleByCarriage);
                    CarriageRole lastRole = detectEdgeCarriageRole(
                            ordered.get(ordered.size() - 1), consists, cellExtractor, extractedCache, roleByCarriage);
                    uiOrderReversed = ITrainsConsistController.shouldReverseUiOrder(
                            List.of(firstRole, lastRole));
                }
                List<UUID> fullUiOrder = ITrainsConsistController.buildFullUiOrder(topo, uiOrderReversed);
                int total = fullUiOrder.size();
                int safeStart = Math.max(0, Math.min(windowStart, total));
                int safeEnd = Math.min(total, Math.max(0, windowStart) + ITrainsConsistController.MAX_WINDOW_CARRIAGES);
                targets = fullUiOrder.subList(safeStart, safeEnd);
            } else {
                targets = ordered;
            }
        }

        Map<UUID, List<TypedCellSnapshot>> edgeCache = extractedCache;
        Function<UUID, List<TypedCellSnapshot>> effectiveExtractor = (cellExtractor != null && edgeCache != null)
                ? cid -> edgeCache.containsKey(cid) ? edgeCache.get(cid) : safeExtractCells(cellExtractor, cid)
                : cellExtractor;

        int totalCells = 0;
        int maxCategories = 0;
        boolean anyAttachments = false;
        boolean anyBogeys = false;
        boolean anySuccess = false;
        boolean anyBogeyOffsetFailed = false;

        for (UUID cid : targets) {
            Face resolvedForward = carriageForwardResolver == null ? null : carriageForwardResolver.apply(cid);
            Face forward = (resolvedForward != null && resolvedForward.dy() == 0) ? resolvedForward : Face.NORTH;
            ApplyResult r = applyToRunningCarriage(
                    cid, null, forward, draft, mask, extraDraft,
                    sim, effectiveExtractor, patchSink, bogeyRegistry, framework);
            totalCells += r.affectedCells();
            maxCategories = Math.max(maxCategories, r.appliedCategories());
            anyAttachments |= r.attachmentsMutated();
            anyBogeys |= r.bogeysMutated();
            anySuccess |= r.success();
            anyBogeyOffsetFailed |= r.isBogeyOffsetFailed();
        }

        if (anyBogeyOffsetFailed) {
            return new ApplyResult(
                    anySuccess, totalCells, maxCategories, anyAttachments, anyBogeys,
                    STATUS_BOGEY_OFFSET_FAILED, "");
        }
        if (!anySuccess) {
            return ApplyResult.noTargets();
        }
        return ApplyResult.applied(
                totalCells,
                maxCategories,
                anyAttachments,
                anyBogeys,
                STATUS_APPLIED,
                Integer.toString(totalCells));
    }

    // =========================================================================
    // 5. Server-Authoritative 3D Drag Application (P1-34 Security Closure)
    // =========================================================================

    /**
     * Validates and applies a strong-typed {@link ITrainsDragOp} ({@link ITrainsDragOp.MoveSticker}
     * or {@link ITrainsDragOp.MoveFreePlace}) against a running carriage's {@link CarriageBlockSpace}
     * in {@link TrainSimulationWorld}. Server strictly locks sticker kind/image/dimensions/colors
     * and FreePlace modelId/rotation, mutating ONLY clamped positional offsets.
     */
    public static ApplyResult applyDrag(
            ITrainsDragOp op,
            TrainSimulationWorld sim,
            BiConsumer<UUID, TypedCellPatch> patchSink) {
        return applyDrag(op, sim, patchSink, null);
    }

    /** Running drag apply overload with an optional custom {@link FreePlaceBlockType} resolver. */
    public static ApplyResult applyDrag(
            ITrainsDragOp op,
            TrainSimulationWorld sim,
            BiConsumer<UUID, TypedCellPatch> patchSink,
            Function<BlockId, FreePlaceBlockType> freePlaceTypeResolver) {
        if (op == null || !op.isValid() || !op.running() || sim == null) {
            return ApplyResult.noTargets();
        }
        UUID carriageId = op.carriageId();
        CarriageBlockSpace space = sim.consists().blockSpace(carriageId).orElse(null);
        if (space == null) {
            return ApplyResult.noTargets();
        }
        Consumer<TypedCellPatch> sink = patchSink == null ? null : p -> patchSink.accept(carriageId, p);
        return applyDrag(op, space, sink, freePlaceTypeResolver);
    }

    /**
     * Validates and applies a strong-typed {@link ITrainsDragOp} against any unified {@link BlockSpace}
     * (static world or running carriage), clamping offsets and locking identity/mode server-side.
     */
    public static ApplyResult applyDrag(
            ITrainsDragOp op,
            BlockSpace space,
            Consumer<TypedCellPatch> patchSink) {
        return applyDrag(op, space, patchSink, null);
    }

    /** Unified {@link BlockSpace} drag apply overload with an optional custom {@link FreePlaceBlockType} resolver. */
    public static ApplyResult applyDrag(
            ITrainsDragOp op,
            BlockSpace space,
            Consumer<TypedCellPatch> patchSink,
            Function<BlockId, FreePlaceBlockType> freePlaceTypeResolver) {
        if (op == null || !op.isValid() || space == null) {
            return ApplyResult.noTargets();
        }
        if (op instanceof ITrainsDragOp.MoveSticker moveSticker) {
            ITrainsDragOp.MoveSticker clamped = moveSticker.clamped();
            Optional<AttachmentData> attOpt = space.attachment(clamped.stickerId());
            if (attOpt.isEmpty() || !(attOpt.get().payload() instanceof StickerAttachmentPayload existing)) {
                return ApplyResult.noTargets();
            }
            Cell anchor = resolveStickerAnchor(space, clamped.stickerId(), existing);
            if (!space.inBounds(anchor)) {
                return ApplyResult.noTargets();
            }
            StickerAttachmentPayload updated = updateStickerOffsets(existing, clamped.offsetU(), clamped.offsetV());
            TypedCellPatch patch = TypedCellPatch.upsertSticker(anchor, updated);
            TypedCellPatch.ApplyOutcome outcome = BlockSpaceOps.runAtomic(
                    space,
                    BlockSpace.WriteMode.NORMAL,
                    (Function<BlockSpaceOps.Transaction, TypedCellPatch.ApplyOutcome>) tx -> patch.applyTo(tx));
            if (patchSink != null) {
                patchSink.accept(patch);
            }
            return ApplyResult.applied(1, 1, outcome.attachmentsMutated(), false, STATUS_APPLIED, "1");
        }
        if (op instanceof ITrainsDragOp.MoveFreePlace moveFreePlace) {
            ITrainsDragOp.MoveFreePlace clamped = moveFreePlace.clamped();
            Cell target = clamped.targetCell();
            if (!space.inBounds(target)) {
                return ApplyResult.noTargets();
            }
            BlockStateData state = space.getBlock(target);
            if (state == null || state.isAir()) {
                return ApplyResult.noTargets();
            }
            Optional<FreePlaceCellData> updatedOpt = computeUpdatedFreePlace(
                    state.blockId(), state.payloadAs(FreePlaceCellData.class), clamped, freePlaceTypeResolver);
            if (updatedOpt.isEmpty()) {
                return ApplyResult.noTargets();
            }
            TypedCellPatch patch = TypedCellPatch.payload(target, updatedOpt.get());
            BlockSpaceOps.runAtomic(space, BlockSpace.WriteMode.NORMAL, tx -> {
                patch.applyTo(tx);
            });
            if (patchSink != null) {
                patchSink.accept(patch);
            }
            return ApplyResult.applied(1, 1, false, false, STATUS_APPLIED, "1");
        }
        return ApplyResult.noTargets();
    }

    /**
     * Pure snapshot-based drag planner returning the exact {@link TypedCellPatch} for {@code op}
     * without mutating any {@link BlockSpace} directly (useful for testing and offline validation).
     */
    public static Optional<TypedCellPatch> planDrag(
            ITrainsDragOp op,
            List<TypedCellSnapshot> cells,
            Function<BlockId, FreePlaceBlockType> freePlaceTypeResolver) {
        if (op == null || !op.isValid() || cells == null || cells.isEmpty()) {
            return Optional.empty();
        }
        if (op instanceof ITrainsDragOp.MoveSticker moveSticker) {
            ITrainsDragOp.MoveSticker clamped = moveSticker.clamped();
            for (TypedCellSnapshot snap : cells) {
                if (snap == null) continue;
                for (AttachmentData att : snap.attachments()) {
                    if (clamped.stickerId().equals(att.attachmentId())
                            && att.payload() instanceof StickerAttachmentPayload existing) {
                        StickerAttachmentPayload updated = updateStickerOffsets(
                                existing, clamped.offsetU(), clamped.offsetV());
                        return Optional.of(TypedCellPatch.upsertSticker(snap.cell(), updated));
                    }
                }
            }
            return Optional.empty();
        }
        if (op instanceof ITrainsDragOp.MoveFreePlace moveFreePlace) {
            ITrainsDragOp.MoveFreePlace clamped = moveFreePlace.clamped();
            Cell target = clamped.targetCell();
            for (TypedCellSnapshot snap : cells) {
                if (snap == null || snap.isAir() || !target.equals(snap.cell())) continue;
                Optional<FreePlaceCellData> updatedOpt = computeUpdatedFreePlace(
                        snap.blockId(), snap.payloadAs(FreePlaceCellData.class), clamped, freePlaceTypeResolver);
                return updatedOpt.map(data -> TypedCellPatch.payload(target, data));
            }
            return Optional.empty();
        }
        return Optional.empty();
    }

    /**
     * Pure server-locked sticker drag transform for static world {@code StickerChunkIndex} entries:
     * verifies ID match and finite bounds, clamps {@code (offsetU, offsetV)} to
     * {@code [-StickerData.MAX_OFFSET, +MAX_OFFSET]}, and preserves mode, image hash, dimensions,
     * colors, facing, and anchor cell verbatim.
     */
    public static Optional<StickerData.StickerEntry> applyStickerDragEntry(
            ITrainsDragOp.MoveSticker op,
            StickerData.StickerEntry existing) {
        if (op == null || !op.isValid() || existing == null || !existing.id().equals(op.stickerId())) {
            return Optional.empty();
        }
        ITrainsDragOp.MoveSticker clamped = op.clamped();
        if (existing.mode() == StickerData.StickerMode.WINDOW) {
            return Optional.of(existing.withWindow(
                    existing.window().withOffset(clamped.offsetU(), clamped.offsetV())));
        }
        return Optional.of(existing.withDecal(
                existing.decal().withOffset(clamped.offsetU(), clamped.offsetV())));
    }

    // =========================================================================
    // Internal Running Bogey Physics & Drag Security Helpers
    // =========================================================================

    private record BogeyPhysicsOutcome(boolean physicsMutated, Set<Cell> failedLongitudinalOwners) {}

    private static BogeyPhysicsOutcome applyRunningBogeyPhysics(
            UUID trainId,
            UUID carriageId,
            CarriageDefinition initialDef,
            ApplyPlan plan,
            Face carriageForward,
            TrainSimulationWorld sim) {
        if (!plan.bogeysMutated()) {
            return new BogeyPhysicsOutcome(false, Set.of());
        }
        ConsistManager consists = sim.consists();
        boolean hasRuntime = sim.runtimeState(trainId).isPresent();
        boolean physicsMutated = false;
        Set<Cell> failedLongitudinalOwners = new LinkedHashSet<>();

        // Step A: Uniform carriage floor height (10..30)
        if (plan.floorHeightChanged()) {
            if (hasRuntime) {
                if (sim.setCarriageFloorHeight(trainId, carriageId, plan.newFloorHeight())) {
                    physicsMutated = true;
                }
            } else {
                consists.setCarriageFloorHeight(trainId, carriageId, plan.newFloorHeight());
                physicsMutated = true;
            }
        }

        // Step B: Per-bogey longitudinal shifts (reverted cleanly on conflict) and reversals
        CarriageDefinition workingDef = consists.definition(carriageId).orElse(initialDef);
        for (BogeyEditDelta delta : plan.orderedBogeyDeltas()) {
            int bogeyIdx = resolveRunningBogeyIndex(workingDef, delta);

            if (delta.longitudinalChanged()) {
                if (bogeyIdx < 0 || workingDef == null || bogeyIdx >= workingDef.baseBogeys().size()) {
                    failedLongitudinalOwners.add(delta.ownerCell());
                } else {
                    Point3 shift = BogeySupportResolver.longitudinalDeltaNorthForward(
                            delta.xAxis(), delta.prevLongitudinal(), delta.newLongitudinal(), carriageForward);
                    try {
                        if (hasRuntime) {
                            if (sim.shiftCarriageBogeyMount(trainId, carriageId, bogeyIdx, shift)) {
                                physicsMutated = true;
                                workingDef = consists.definition(carriageId).orElse(workingDef);
                            } else {
                                failedLongitudinalOwners.add(delta.ownerCell());
                            }
                        } else {
                            workingDef = workingDef.withShiftedBogeyMount(bogeyIdx, shift);
                            consists.updateCarriageDefinition(carriageId, workingDef);
                            physicsMutated = true;
                        }
                    } catch (RuntimeException ignored) {
                        // VehicleRuntime & TrainSimulationWorld already rolled back atomically.
                        failedLongitudinalOwners.add(delta.ownerCell());
                    }
                }
            }

            if (delta.reversedChanged() && bogeyIdx >= 0 && workingDef != null
                    && bogeyIdx < workingDef.baseBogeys().size()) {
                if (hasRuntime) {
                    if (sim.setCarriageBogeyReversed(trainId, carriageId, bogeyIdx, delta.newReversed())) {
                        physicsMutated = true;
                        workingDef = consists.definition(carriageId).orElse(workingDef);
                    }
                } else {
                    workingDef = workingDef.withBogeyReversed(bogeyIdx, delta.newReversed());
                    consists.updateCarriageDefinition(carriageId, workingDef);
                    physicsMutated = true;
                }
            }
        }

        return new BogeyPhysicsOutcome(physicsMutated, failedLongitudinalOwners);
    }

    private static int resolveRunningBogeyIndex(CarriageDefinition def, BogeyEditDelta delta) {
        if (def == null || def.baseBogeys().isEmpty()) {
            return -1;
        }
        int idx = delta.runningBogeyIndex();
        if (idx >= 0 && idx < def.baseBogeys().size()) {
            return idx;
        }
        return BogeySupportResolver.matchBogeyIndex(
                def, delta.ownerCell(), delta.fromCrh2Head(), delta.mountCell()).orElse(-1);
    }

    private static List<TypedCellPatch> revertFailedLongitudinalPatches(
            List<TypedCellPatch> patches,
            Map<Cell, BogeyEditDelta> bogeyDeltas,
            Set<Cell> failedOwners,
            List<TypedCellSnapshot> originalCells,
            BogeyRegistry bogeyRegistry) {
        Map<Cell, TypedCellSnapshot> origByCell = new LinkedHashMap<>(originalCells.size() * 2);
        for (TypedCellSnapshot snap : originalCells) {
            if (snap != null) {
                origByCell.putIfAbsent(snap.cell(), snap);
            }
        }
        List<TypedCellPatch> out = new ArrayList<>(patches.size());
        for (TypedCellPatch patch : patches) {
            if (!failedOwners.contains(patch.cell())) {
                out.add(patch);
                continue;
            }
            BogeyEditDelta delta = bogeyDeltas.get(patch.cell());
            TypedCellSnapshot orig = origByCell.get(patch.cell());
            if (delta != null && BogeySupportResolver.findBogeyAttachment(patch.attachmentUpserts()) != null) {
                List<AttachmentData> upserts = new ArrayList<>();
                for (AttachmentData att : patch.attachmentUpserts()) {
                    if (att.payload() instanceof BogeyAttachmentPayload bp) {
                        att = AttachmentData.bogey(bp.withBogey(bp.bogey().withLongitudinal(delta.prevLongitudinal())));
                        if (orig != null && orig.attachments().contains(att)) continue;
                    }
                    upserts.add(att);
                }
                TypedCellPatch adjusted = new TypedCellPatch(patch.cell(), patch.propertyUpdates(),
                        patch.updatedPayload(), patch.clearNonStickerAttachments(), upserts, patch.attachmentRemovals());
                if (!adjusted.isEmpty()) out.add(adjusted);
                continue;
            }
            CellPayload updated = patch.updatedPayloadOrNull();
            if (delta == null || updated == null) {
                out.add(patch);
                continue;
            }
            CellPayload reverted;
            if (updated instanceof HeadCellData.Crh2Head head) {
                reverted = head.withBogey(
                        head.bogeyEnabled(),
                        head.bogey().withLongitudinal(delta.prevLongitudinal()).withHeadMounted(true));
            } else if (updated instanceof BogeyCellData bogey) {
                reverted = bogey.withLongitudinal(delta.prevLongitudinal());
            } else {
                out.add(patch);
                continue;
            }

            CellPayload baseline = null;
            if (orig != null) {
                baseline = orig.payloadOrNull();
                if (baseline == null) {
                    if (reverted instanceof HeadCellData.Crh2Head) {
                        baseline = ITrainsCarriageFacets.defaultCrh2Head(orig);
                    } else if (reverted instanceof BogeyCellData) {
                        baseline = ITrainsCarriageFacets.defaultStandaloneBogeyData(orig, bogeyRegistry);
                    }
                }
            }
            boolean payloadUnchanged = reverted.equals(baseline);
            if (payloadUnchanged && !patch.hasPropertyUpdates() && !patch.hasAttachmentMutations()) {
                // Only the failed longitudinal edit touched this cell — omit cleanly.
                continue;
            }
            TypedCellPatch adjusted = new TypedCellPatch(
                    patch.cell(),
                    patch.propertyUpdates(),
                    payloadUnchanged ? Optional.empty() : Optional.of(reverted),
                    patch.clearNonStickerAttachments(),
                    patch.attachmentUpserts(),
                    patch.attachmentRemovals());
            if (!adjusted.isEmpty()) {
                out.add(adjusted);
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static StickerAttachmentPayload updateStickerOffsets(
            StickerAttachmentPayload existing, float offsetU, float offsetV) {
        if (existing.kind() == StickerAttachmentPayload.Kind.WINDOW) {
            return existing.withWindow(existing.window().withOffset(offsetU, offsetV));
        }
        return existing.withDecal(existing.decal().withOffset(offsetU, offsetV));
    }

    private static Cell resolveStickerAnchor(
            BlockSpace space, UUID stickerId, StickerAttachmentPayload payload) {
        if (space instanceof CarriageBlockSpace cbs) {
            Cell tracked = cbs.attachmentCells().get(stickerId);
            if (tracked != null) {
                return tracked;
            }
        }
        return payload.anchorCell();
    }

    private static Optional<FreePlaceCellData> computeUpdatedFreePlace(
            BlockId blockId,
            Optional<FreePlaceCellData> existingOpt,
            ITrainsDragOp.MoveFreePlace clampedOp,
            Function<BlockId, FreePlaceBlockType> customResolver) {
        FreePlaceBlockType blockType = customResolver != null
                ? customResolver.apply(blockId)
                : defaultFreePlaceBlockType(blockId);
        if (existingOpt.isEmpty() && blockType == null) {
            // Reject dragging non-FreePlace blocks to prevent arbitrary payload injection.
            return Optional.empty();
        }
        FreePlaceCellData base = existingOpt.orElseGet(
                () -> new FreePlaceCellData(blockType.defaultModelId(), 0f, 0f, 0f, 0f, 0f, 0f));
        String lockedModelId = blockType != null ? blockType.resolveModelId(base.modelId()) : base.modelId();
        FreePlaceCellData updated = new FreePlaceCellData(
                lockedModelId,
                base.yaw(),
                base.pitch(),
                base.roll(),
                clampedOp.offsetX(),
                clampedOp.offsetY(),
                clampedOp.offsetZ());
        return updated.equals(base) ? Optional.empty() : Optional.of(updated);
    }

    private static FreePlaceBlockType defaultFreePlaceBlockType(BlockId blockId) {
        if (blockId == null) {
            return null;
        }
        if (FREE_PLACE_BLOCK.equals(blockId)) {
            return DEFAULT_SEAT_BLOCK_TYPE;
        }
        if (FREE_PLACE_SOFT_SEAT_BLOCK.equals(blockId)) {
            return FreePlaceBlockType.fixed(FreePlaceModel.SOFT_SEAT);
        }
        if (AC_KLD29_BLOCK.equals(blockId)) {
            return FreePlaceBlockType.fixed(FreePlaceModel.AC_KLD29);
        }
        if (AC_KLD40_BLOCK.equals(blockId)) {
            return FreePlaceBlockType.fixed(FreePlaceModel.AC_KLD40);
        }
        Optional<FreePlaceModel> byBlock = FreePlaceModel.findByBlockId(blockId);
        if (byBlock.isPresent()) {
            return FreePlaceBlockType.fixed(byBlock.get());
        }
        Optional<FreePlaceModel> byItem = FreePlaceModel.findByItemId(blockId);
        return byItem.map(FreePlaceBlockType::fixed).orElse(null);
    }

    private static ConsistTopology resolveTopology(ConsistManager consists, UUID trainId, UUID carriageId) {
        if (trainId != null) {
            Optional<ConsistTopology> byTrain = consists.consist(trainId);
            if (byTrain.isPresent()) {
                return byTrain.get();
            }
        }
        return carriageId == null ? null : consists.consistOfCarriage(carriageId).orElse(null);
    }

    private static CarriageRole detectEdgeCarriageRole(
            UUID carriageId,
            ConsistManager consists,
            Function<UUID, List<TypedCellSnapshot>> cellExtractor,
            Map<UUID, List<TypedCellSnapshot>> extractedCache,
            Map<UUID, CarriageRole> roleByCarriage) {
        CarriageRole role;
        if (cellExtractor != null) {
            List<TypedCellSnapshot> cells = safeExtractCells(cellExtractor, carriageId);
            extractedCache.put(carriageId, cells);
            role = cells.isEmpty()
                    ? ITrainsConsistController.detectCarriageRole(consists.blockSpace(carriageId).orElse(null))
                    : ITrainsConsistController.detectCarriageRole(cells);
        } else {
            role = ITrainsConsistController.detectCarriageRole(consists.blockSpace(carriageId).orElse(null));
        }
        roleByCarriage.put(carriageId, role);
        return role;
    }

    private static List<TypedCellSnapshot> safeExtractCells(
            Function<UUID, List<TypedCellSnapshot>> extractor, UUID carriageId) {
        List<TypedCellSnapshot> cells = extractor.apply(carriageId);
        return cells == null ? List.of() : cells;
    }
}
