package willow.train.hexie.interaction;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.consist.ConsistManager;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistEnd;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.interaction.CarriageInteractionEngine.CouplerSelection;
import willow.train.hexie.interaction.CarriageInteractionEngine.InteractOutcome;
import willow.train.hexie.interaction.CarriageInteractionEngine.InteractOutcome.CouplerAction;
import willow.train.hexie.interaction.CarriageInteractionEngine.InteractOutcome.CouplerAction.Kind;
import willow.train.hexie.interaction.CarriageInteractionEngine.InteractRequest;
import willow.train.hexie.packs.carriage25.Carriage25Pack;
import willow.train.hexie.packs.crh1a.Crh1aPack;
import willow.train.hexie.packs.crh2a.Crh2aPack;
import willow.train.hexie.packs.series25.Series25Pack;
import willow.train.hexie.packs.ss7d.Ss7dPack;
import willow.train.hexie.running.coupler.ArticulatedCouplers;
import willow.train.hexie.running.coupler.CouplerCatalog;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.runtime.VehicleRuntime;

import static willow.train.hexie.interaction.CarriageInteractionEngine.BLOCK_MODEL_WORKBENCH;
import static willow.train.hexie.interaction.CarriageInteractionEngine.BLOCK_MODEL_WORKBENCH_COLLIDER;
import static willow.train.hexie.interaction.CarriageInteractionEngine.SELECTION_TIMEOUT_TICKS;
import static willow.train.hexie.interaction.CarriageInteractionEngine.activeHandItem;
import static willow.train.hexie.interaction.CarriageInteractionEngine.couplingObstruction;
import static willow.train.hexie.interaction.CarriageInteractionEngine.isCouplerReady;
import static willow.train.hexie.interaction.CarriageInteractionEngine.isEmptyItem;
import static willow.train.hexie.interaction.CarriageInteractionEngine.isHarmonyWrench;

/** Handles covers, adapter stacks and two-click coupling for moving carriages. */
final class CouplerInteractions {
    private static final double ENDPOINT_CELL_MATCH_TOLERANCE_SQ = 0.6 * 0.6;
    private static final BlockId BLOCK_UNIVERSAL_COUPLER = BlockId.hexie("universal_coupler");

    private final ConsistManager consists;
    private final TrainSimulationWorld simulationWorld;
    private final CouplerRegistry registry;
    private final CouplerCatalog catalog;
    private final Map<UUID, CouplerSelection> selections = new ConcurrentHashMap<>();

    CouplerInteractions(ConsistManager consists, TrainSimulationWorld simulationWorld,
                        CouplerRegistry registry, CouplerCatalog catalog) {
        this.consists = consists;
        this.simulationWorld = simulationWorld;
        this.registry = registry;
        this.catalog = catalog;
    }

    Optional<CouplerSelection> selection(UUID playerId) {
        return playerId == null ? Optional.empty() : Optional.ofNullable(selections.get(playerId));
    }

    void clear(UUID playerId) {
        selections.remove(playerId);
    }

    void clearAll() {
        selections.clear();
    }

    private void clearEndpoint(UUID endpointId) {
        selections.values().removeIf(selection -> selection.endpointId().equals(endpointId));
    }

    boolean isExternal(BlockStateData state, CarriageDefinition def, Cell cell) {
        return !state.blockId().isHexie() && catalog != null && catalog.resolveExternal(state).isPresent()
                && findEndpoint(def, cell) != null;
    }

    boolean isCoupler(BlockStateData state) {
        BlockId id = state.blockId();
        if (ArticulatedCouplers.SEAT.id().equals(id)
                || Crh2aPack.AUTO_COUPLER_ID.equals(id)
                || hasMovableKnuckle(id)
                || Crh1aPack.SCHARFENBERG_COUPLER_ID.equals(id)
                || Crh1aPack.ENDFACE_ID.equals(id)
                || Carriage25Pack.ENDFACE_ID.equals(id)
                || Crh2aPack.ENDFACE_ID.equals(id)
                || Ss7dPack.HEAD_ID.equals(id)
                || Crh1aPack.HEAD_ID.equals(id)) {
            return true;
        }
        if (BLOCK_MODEL_WORKBENCH.equals(id)
                && state.payloadAs(ModelWorkbenchCellData.class).map(ModelWorkbenchCellData::hasCouplerRoots).orElse(false)) {
            return true;
        }
        if (registry != null && registry.findType(id).isPresent()) {
            return true;
        }
        return catalog != null && catalog.find(state).isPresent();
    }

    Optional<CouplerAdapter> resolveAdapter(BlockId itemId) {
        if (isEmptyItem(itemId)) return Optional.empty();
        String key = itemId.toString();
        if (registry != null) {
            Optional<CouplerAdapter> reg = registry.findAdapter(key);
            if (reg.isPresent()) return reg;
        }
        return CouplerAdapterRules.resolveAdapterSpec(key).map(spec -> new CouplerAdapter(
                spec.itemId(), spec.firstModel(), spec.secondModel(), spec.thickness(), spec.offset()));
    }

    void releaseOnClose(UUID trainId, CarriageDefinition def, Cell localCell) {
        CouplingEndpoint ep = findEndpoint(def, localCell);
        if (ep == null) return;
        cancelApproach(trainId, ep.id());
        if (consists.isEndpointConnected(trainId, ep.id())) {
            consists.splitConsistAtEndpoint(trainId, ep.id());
        }
        clearEndpoint(ep.id());
    }

    private VehicleRuntime runtime(UUID trainId) {
        return simulationWorld == null ? null : simulationWorld.runtimeState(trainId)
                .map(TrainSimulationWorld.ConsistState::runtime).orElse(null);
    }

    private boolean cancelApproach(UUID trainId, UUID endpointId) {
        VehicleRuntime runtime = runtime(trainId);
        return runtime != null && runtime.isCouplingInProgress(endpointId)
                && simulationWorld.cancelCouplingApproach(trainId, endpointId);
    }

    InteractOutcome interact(InteractRequest req, ConsistTopology topology, CarriageBlockSpace space,
                             CarriageDefinition def, Cell localCell, BlockStateData state) {
        if (!req.mayBuild()) {
            return InteractOutcome.NoOp.rejected("no_build_permission");
        }
        UUID carriageId = req.msg().carriageId();
        BlockId blockId = state.blockId();

        PickSubPart subPart = req.msg().subPart();
        BlockId activeItem = activeHandItem(req);
        boolean hasCovers = hasCouplerCovers(blockId);
        if (subPart == PickSubPart.COUPLER_COVER) {
            if (!hasCovers || isHarmonyWrench(activeItem)) return InteractOutcome.NoOp.PASS;
            boolean nextOpen = !state.booleanProperty("open", false);
            space.setBlock(localCell, state.withProperty("open", Boolean.toString(nextOpen)));
            return new InteractOutcome.BlockStateUpdated(carriageId, List.of(localCell), null, true);
        }

        // Integrated end faces include their installation floor among the explicit coupler targets.
        // External blocks may have a single whole-block interaction instead.
        if (!subPart.isCouplerTarget() && (Crh1aPack.ENDFACE_ID.equals(blockId)
                || Crh2aPack.ENDFACE_ID.equals(blockId)
                || hasCovers || hasMovableKnuckle(blockId)
                || Crh1aPack.SCHARFENBERG_COUPLER_ID.equals(blockId))) {
            return InteractOutcome.NoOp.PASS;
        }
        CouplingEndpoint ep = findEndpoint(def, localCell, req.msg().localHitPoint());
        if (ep == null) {
            return InteractOutcome.NoOp.rejected("missing_coupler_endpoint");
        }
        if (!isCouplerReady(space, localCell, req.serverGameTick())) {
            return CouplerAction.rejected(carriageId, ep.id(), TextSpec.literal("车钩尚未完全伸出"));
        }
        return new Click(req, topology, space, localCell, blockId, ep).apply(activeItem);
    }

    private final class Click {
        private final InteractRequest req;
        private final ConsistTopology topology;
        private final CarriageBlockSpace space;
        private final Cell cell;
        private final BlockId blockId;
        private final CouplingEndpoint ep;
        private final UUID trainId;
        private final UUID carriageId;

        Click(InteractRequest req, ConsistTopology topology, CarriageBlockSpace space,
              Cell cell, BlockId blockId, CouplingEndpoint ep) {
            this.req = req;
            this.topology = topology;
            this.space = space;
            this.cell = cell;
            this.blockId = blockId;
            this.ep = ep;
            this.trainId = topology.trainId();
            this.carriageId = req.msg().carriageId();
        }

        InteractOutcome apply(BlockId item) {
            CouplerAdapter held = resolveAdapter(item).orElse(null);
            if (held != null) return mount(held);
            if (req.msg().sneaking() && isEmptyItem(item)) return unmount();

            if (consists.isEndpointConnected(trainId, ep.id())) {
                consists.splitConsistAtEndpoint(trainId, ep.id());
                clearEndpoint(ep.id());
                return action(Kind.UNCOUPLED, "已解挂");
            }
            if (cancelApproach(trainId, ep.id())) {
                clearEndpoint(ep.id());
                return action(Kind.CANCELLED_APPROACH, "已取消挂接");
            }
            return selectOrCouple();
        }

        private boolean busy() {
            if (consists.isEndpointConnected(trainId, ep.id())) return true;
            VehicleRuntime runtime = runtime(trainId);
            return runtime != null && (runtime.isCouplingInProgress(ep.id()) || runtime.couplingPartner(ep.id()) != null);
        }

        private CouplerAction mount(CouplerAdapter held) {
            if (!ep.kind().isRigid() || !allowsCouplerAdapters(blockId)) return reject("此车钩不支持转换器");
            if (busy()) return reject("请先解挂后再更换转换器");

            String model = ep.effectiveModel();
            boolean consume = !req.creative();
            if (CouplerAdapterRules.resolveAdapterSpec(held.itemId()).isPresent()) {
                var mount = CouplerAdapterRules.evaluateMount(model, true, false, true, "", held.itemId(), req.creative());
                if (!mount.allowed()) return reject(mountRejectMessage(mount.rejectKey()));
                consume = mount.consumeHeldItem();
            } else if (CouplingRules.isDirectOnly(model)) {
                return reject(mountRejectMessage(CouplerAdapterRules.REJECT_DIRECT_ONLY));
            } else if (held.otherModel(model) == null) {
                return reject(mountRejectMessage(CouplerAdapterRules.REJECT_INCOMPATIBLE_MODEL));
            }

            setAdapter(CouplerAdapter.append(ep.model(), ep.adapter(), held), true);
            return new CouplerAction(carriageId, ep.id(), Kind.MOUNTED_ADAPTER,
                    TextSpec.literal("已安装车钩转换器"), consume, "", List.of(cell));
        }

        private InteractOutcome unmount() {
            if (ep.adapter() == null) return InteractOutcome.NoOp.PASS;
            if (busy()) return reject("请先解挂后再拆卸转换器");

            var unmount = CouplerAdapterRules.evaluateUnmount(ep.adapter().outer().itemId(), false, req.creative());
            if (!unmount.allowed()) return InteractOutcome.NoOp.PASS;

            setAdapter(ep.adapter().withoutOuter(ep.model()), false);
            return new CouplerAction(carriageId, ep.id(), Kind.UNMOUNTED_ADAPTER,
                    TextSpec.literal("已拆卸车钩转换器"), false,
                    unmount.returnItemToPlayer() ? unmount.restoredAdapterId() : "", List.of(cell));
        }

        private void setAdapter(CouplerAdapter stack, boolean mounting) {
            consists.setCouplingAdapter(carriageId, ep.id(), stack);
            VehicleRuntime runtime = runtime(trainId);
            if (runtime != null) runtime.syncCouplerAdapter(ep.id(), stack);

            // The consist manager has already rewritten the adapter in the cell payload.
            BlockStateData state = space.getBlock(cell);
            CouplerCellData data = state.payloadAs(CouplerCellData.class).orElse(null);
            if (data != null) {
                boolean exposed = stack != null
                        && CouplerAdapterRules.isRescueKnuckleExposed(ep.model(), stack.outer().itemId());
                var knuckle = mounting || exposed
                        ? data.rescueKnuckle().orElse(CouplerCellData.RescueKnuckleState.DEFAULT)
                                .sync(exposed, false, req.serverGameTick())
                        : null;
                state = state.withPayload(data.withRescueKnuckle(knuckle));
            }
            boolean covers = hasCouplerCovers(blockId);
            boolean movable = hasMovableKnuckle(blockId);
            boolean updateOpen = mounting
                    ? CouplerAdapterRules.shouldCloseJanneyKnuckleOnMount(ep.model(), covers, movable)
                    : CouplerAdapterRules.shouldReopenJanneyKnuckleOnUnmount(ep.model(), covers, movable);
            boolean toggle = updateOpen && state.properties().containsKey("open")
                    && state.booleanProperty("open", mounting) == mounting;
            if (toggle) state = state.withProperty("open", Boolean.toString(!mounting));
            if (data != null || toggle) space.setBlock(cell, state);
            clearEndpoint(ep.id());
        }

        private CouplerAction selectOrCouple() {
            CouplerSelection previous = selections.get(req.playerId());
            long tick = req.serverGameTick();
            if (previous == null || tick < previous.selectedTick()
                    || tick - previous.selectedTick() > SELECTION_TIMEOUT_TICKS
                    || !previous.dimensionId().equals(topology.dimensionId())) {
                selections.put(req.playerId(), new CouplerSelection(
                        trainId, carriageId, ep.id(), cell, topology.dimensionId(), tick));
                return action(Kind.SELECTED, CouplingRules.isSeat(ep) ? "已选中铰接座，请右键铰接盘"
                        : CouplingRules.isPlate(ep) ? "已选中铰接盘，请右键铰接座" : "已选中车钩");
            }
            selections.remove(req.playerId());
            if (previous.endpointId().equals(ep.id())) return action(Kind.DESELECTED, "已取消选择");
            return coupleSelected(previous);
        }

        private CouplerAction coupleSelected(CouplerSelection previous) {
            // The first carriage may have changed trains since the previous click.
            UUID firstCar = previous.carriageId();
            ConsistTopology first = consists.consistOfCarriage(firstCar).orElse(null);
            CarriageBlockSpace firstSpace = consists.blockSpace(firstCar).orElse(null);
            CarriageDefinition def = first == null ? null : first.definition(firstCar);
            CouplingEndpoint firstEp = def == null ? null : def.coupling(previous.endpointId());
            if (first == null || firstSpace == null || firstEp == null || !first.isInDimension(topology.dimensionId())) {
                return reject("先前选择的车钩已不在附近");
            }
            if (!isCouplerReady(firstSpace, previous.localCell(), req.serverGameTick())) return reject("车钩尚未完全伸出");
            if (first.trainId().equals(trainId)) return reject("同一列车的车钩不能互相挂接");
            if (first.derailState().isDerailed() || topology.derailState().isDerailed()) return reject("脱轨列车无法挂接");

            if (!CouplingRules.canCouple(firstEp, ep)) {
                if (!firstEp.kind().isRigid() || !ep.kind().isRigid()) return reject("铰接座只能与铰接盘挂接");
                return reject("车钩型号不匹配：" + firstEp.effectiveModel() + " / " + ep.effectiveModel());
            }
            boolean live = runtime(first.trainId()) != null && runtime(trainId) != null;
            TextSpec blocked = couplingObstruction(firstSpace.worldPose(), firstEp, space.worldPose(), ep,
                    topology.dimensionId(), req.obstructionChecker(), live);
            if (blocked != null) return reject(blocked);
            return couple(first.trainId(), firstCar, firstEp.id(), live);
        }

        private CouplerAction couple(UUID firstTrain, UUID firstCar, UUID firstEndpoint, boolean live) {
            ConsistEnd firstEnd = consists.resolveCouplingEnd(firstTrain, firstCar, firstEndpoint).orElse(null);
            ConsistEnd secondEnd = consists.resolveCouplingEnd(trainId, carriageId, ep.id()).orElse(null);
            if (firstEnd == null || secondEnd == null) return reject("只能使用列车端部的空闲车钩进行挂接");

            try {
                if (live) {
                    if (!simulationWorld.beginCouplingApproach(firstTrain, firstCar, firstEndpoint,
                            trainId, carriageId, ep.id(), 0.5)) return reject("挂接失败");
                } else {
                    ConsistTopology merged = consists.coupleConsists(firstTrain, firstEnd, trainId, secondEnd,
                            new CouplingConnection(firstEndpoint, ep.id()));
                    if (simulationWorld != null) {
                        simulationWorld.coupleConsistsRuntime(firstTrain, merged, null, topology.dimensionId());
                    }
                }
                clearEndpoint(firstEndpoint);
                clearEndpoint(ep.id());
                return action(Kind.COUPLED, live && !consists.isEndpointConnected(firstTrain, firstEndpoint)
                        ? "开始挂接" : "已挂接");
            } catch (VehicleConstraintSolver.ConstraintFailure ex) {
                return reject(ep.kind().isRigid() ? "车钩无法对齐" : "铰接盘无法对准铰接座正上方，请检查安装高度和位置");
            } catch (IllegalArgumentException | IllegalStateException ex) {
                return reject(ex.getMessage() != null ? ex.getMessage() : "挂接失败");
            }
        }

        private CouplerAction action(Kind kind, String message) {
            return new CouplerAction(carriageId, ep.id(), kind, TextSpec.literal(message), false, "", List.of());
        }

        private CouplerAction reject(String message) {
            return reject(TextSpec.literal(message));
        }

        private CouplerAction reject(TextSpec message) {
            return CouplerAction.rejected(carriageId, ep.id(), message);
        }
    }

    private static boolean allowsCouplerAdapters(BlockId id) {
        if (Crh1aPack.HEAD_ID.equals(id) || Crh1aPack.SCHARFENBERG_COUPLER_ID.equals(id) || Ss7dPack.HEAD_ID.equals(id)
                || BLOCK_MODEL_WORKBENCH.equals(id) || BLOCK_MODEL_WORKBENCH_COLLIDER.equals(id)) {
            return false;
        }
        if (Carriage25Pack.ENDFACE_ID.equals(id)) return Carriage25Pack.ENDFACE_ALLOWS_ADAPTERS;
        if (Crh2aPack.AUTO_COUPLER_ID.equals(id)) return Crh2aPack.AUTO_COUPLER_POLICY.allowsAdapters();
        if (Crh2aPack.ENDFACE_ID.equals(id)) return Crh2aPack.ENDFACE_COUPLER_POLICY.allowsAdapters();
        if (Crh1aPack.ENDFACE_ID.equals(id)) return Crh1aPack.ENDFACE_COUPLER_POLICY.allowsAdapters();
        if (hasMovableKnuckle(id)) return Series25Pack.JANNEY_ALLOWS_ADAPTERS;
        return true;
    }

    private static boolean hasCouplerCovers(BlockId id) {
        return Crh2aPack.AUTO_COUPLER_ID.equals(id);
    }

    private static boolean hasMovableKnuckle(BlockId id) {
        return Series25Pack.GENERAL_JANNEY_COUPLER_ID.equals(id) || BLOCK_UNIVERSAL_COUPLER.equals(id);
    }

    private static TextSpec mountRejectMessage(String rejectKey) {
        return switch (rejectKey) {
            case CouplerAdapterRules.REJECT_COVER_CLOSED -> TextSpec.literal("请先打开车钩护罩");
            case CouplerAdapterRules.REJECT_ALREADY_MOUNTED -> TextSpec.literal("此车钩已安装转换器");
            case CouplerAdapterRules.REJECT_DIRECT_ONLY, CouplerAdapterRules.REJECT_ADAPTERS_DISALLOWED ->
                    TextSpec.literal("此车钩不支持转换器");
            case CouplerAdapterRules.REJECT_INCOMPATIBLE_MODEL -> TextSpec.literal("车钩转换器型号不兼容");
            default -> TextSpec.literal("无法安装车钩转换器");
        };
    }

    static CouplingEndpoint findEndpoint(CarriageDefinition def, Cell cell) {
        return findEndpoint(def, cell, null);
    }

    // Exact owners win. For several hooks on one workbench, compare the hit to each moving shaft.
    private static CouplingEndpoint findEndpoint(CarriageDefinition def, Cell cell, Vec hit) {
        CouplingEndpoint exact = null;
        CouplingEndpoint nearby = null;
        double bestSegment = Double.POSITIVE_INFINITY;
        double bestCenter = ENDPOINT_CELL_MATCH_TOLERANCE_SQ;
        for (CouplingEndpoint ep : def.couplings()) {
            Point3 c = ep.blockCenter();
            if ((int) Math.floor(c.x()) == cell.x() && (int) Math.floor(c.y()) == cell.y()
                    && (int) Math.floor(c.z()) == cell.z()) {
                if (hit == null) return ep;
                double distance = pointToSegmentDistSq(hit, ep.localPivot(), ep.localComplete());
                if (exact == null || distance < bestSegment) {
                    exact = ep;
                    bestSegment = distance;
                }
            } else if (exact == null) {
                double dx = c.x() - (cell.x() + 0.5);
                double dy = c.y() - (cell.y() + 0.5);
                double dz = c.z() - (cell.z() + 0.5);
                double distance = dx * dx + dy * dy + dz * dz;
                if (distance <= bestCenter) {
                    nearby = ep;
                    bestCenter = distance;
                }
            }
        }
        return exact != null ? exact : nearby;
    }

    private static double pointToSegmentDistSq(Vec p, Point3 a, Point3 b) {
        double abx = b.x() - a.x(), aby = b.y() - a.y(), abz = b.z() - a.z();
        double apx = p.x() - a.x(), apy = p.y() - a.y(), apz = p.z() - a.z();
        double abLenSq = abx * abx + aby * aby + abz * abz;
        double t = abLenSq > 1e-9 ? Math.max(0.0, Math.min(1.0, (apx * abx + apy * aby + apz * abz) / abLenSq)) : 0.0;
        double dx = p.x() - (a.x() + abx * t);
        double dy = p.y() - (a.y() + aby * t);
        double dz = p.z() - (a.z() + abz * t);
        return dx * dx + dy * dy + dz * dz;
    }
}
