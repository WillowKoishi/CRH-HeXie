package willow.train.hexie.compat.create.panel;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.actors.trainControls.ControlsBlock;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.compat.CreatePanelBridge.CreatePanelEditTargetContentType;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.iTrainsItemView;
import willow.train.hexie.bridge.sync.SyncBridge.BatchBlockStateEdit;
import willow.train.hexie.bridge.sync.SyncBridge.BatchElectronicNumberEdit;
import willow.train.hexie.bridge.sync.SyncBridge.BatchPanelContentEdit;
import willow.train.hexie.bridge.ui.MenuBridge.iTrainsSessionView;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CarriageNoSignEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CarriageTypeSignEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.LacqueredBoardEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.SS7DHeadEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.TrainSpeedSignEntityView;
import willow.train.hexie.bridge.world.CarriageBlockBridge.CRH1HeadBlockView;
import willow.train.hexie.bridge.world.CarriageBlockBridge.CRH2HeadBlockView;
import willow.train.hexie.bridge.world.CarriageBlockBridge.SS7DHeadBlockView;
import willow.train.hexie.bridge.world.PartBlockBridge.VehicleMarkingSurfaceView;
import willow.train.hexie.bridge.world.PartBlockBridge.VehicleMarkingsView;
import willow.train.hexie.bridge.world.WorldBlockBridge.SS7DHeadEntityOperations;
import willow.train.hexie.bridge.vehicle.CouplingBridge.CouplingEndpointFacing;
import willow.train.hexie.bridge.vehicle.CouplingBridge.CouplingEndpointKind;
import willow.train.hexie.bridge.vehicle.CouplingEndpointView;
import willow.train.hexie.compat.create.assembly.IndexedContraptionActors;
import willow.train.hexie.compat.create.interaction.ContraptionInteractionTargets;
import willow.train.hexie.compat.create.interaction.CreateCarriageNumberTarget;
import willow.train.hexie.compat.create.motion.AssembledVehicleMotion;
import willow.train.hexie.compat.create.motion.SnapshotCarriageEntity;
import willow.train.hexie.compat.create.player.CarriagePlayerSupport;
import willow.train.hexie.compat.mixins.create.ContraptionUpdateTagsAccessor;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.cab.CabControlHost;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceEditor;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceMarkings;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;
import willow.train.hexie.core.api.display.PassengerDisplayHost;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.core.itrains.iTrainsCarriage;
import willow.train.hexie.core.itrains.iTrainsCarriage.Role;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.itrains.iTrainsConsistAction;
import willow.train.hexie.core.itrains.iTrainsConsistResult;
import willow.train.hexie.core.itrains.iTrainsConsistResult.CouplerPair;
import willow.train.hexie.core.itrains.iTrainsCouplerEnd;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.core.itrains.iTrainsData.AppearanceData;
import willow.train.hexie.core.itrains.iTrainsData.BogeyData;
import willow.train.hexie.core.itrains.iTrainsData.BogeyEntryData;
import willow.train.hexie.core.itrains.iTrainsData.CarriageNoData;
import willow.train.hexie.core.itrains.iTrainsData.CarriageTypeData;
import willow.train.hexie.core.itrains.iTrainsData.ElectronicNumberData;
import willow.train.hexie.core.itrains.iTrainsData.EndFace25gData;
import willow.train.hexie.core.itrains.iTrainsData.HeadNumberData;
import willow.train.hexie.core.itrains.iTrainsData.LacqueredBoardData;
import willow.train.hexie.core.itrains.iTrainsData.ModernMarkingData;
import willow.train.hexie.core.itrains.iTrainsData.PanelTextData;
import willow.train.hexie.core.itrains.iTrainsData.TrainSpeedData;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.iTrainsSummary;

/**
 * Train-wide Management Board session for an assembled Create or Snapshot contraption.
 * Right-clicking any carriage opens a session covering every coupled carriage in the consist;
 * updates all three Create persisted representations without rebuilding colliders and sends
 * one S2C BatchPanelEditPacket (plus Snapshot sync for bogeys) to tracking clients.
 */
public final class CreateiTrainsTarget implements iTrainsSessionView {
    private static final ResourceLocation ENDFACE_25G_ID = HexieConstants.asResource("carriage25g_endface_dc600");

    private static final Comparator<BlockPos> POS_ORDER = Comparator
            .<BlockPos>comparingInt(BlockPos::getY)
            .thenComparingInt(BlockPos::getX)
            .thenComparingInt(BlockPos::getZ);

    private record TextSlotRef(BlockPos rootPos, int slot) {}

    private static final class CarriageEntry {
        final AbstractContraptionEntity carrier;
        final Contraption contraption;
        final BlockPos anchorLocalPos;
        final Role role;
        final List<BlockPos> carriageTypeTargets;
        final List<BlockPos> lacqueredBoardTargets;
        final List<BlockPos> carriageNoTargets;
        final List<BlockPos> trainSpeedTargets;
        final List<BlockPos> modernMarkingTargets;
        final List<TextSlotRef> panelTextTargets;
        final List<BlockPos> electronicNumberTargets;
        final List<BlockPos> crh2HeadTargets;
        final List<BlockPos> ss7dHeadTargets;
        final List<BlockPos> endFace25gTargets;
        final List<BlockPos> mid25zTargets;
        final List<BlockPos> window25zTargets;
        final List<BlockPos> ss7dCarportTargets;
        final List<BlockPos> bogeyTargets;
        final iTrainsSummary summary;
        final iTrainsData initialData;

        CarriageEntry(AbstractContraptionEntity carrier, BlockPos anchorLocalPos, Role role, ScanResult scan) {
            this.carrier = carrier;
            this.contraption = carrier.getContraption();
            this.anchorLocalPos = anchorLocalPos.immutable();
            this.role = role;
            this.carriageTypeTargets = List.copyOf(scan.carriageTypeTargets);
            this.lacqueredBoardTargets = List.copyOf(scan.lacqueredBoardTargets);
            this.carriageNoTargets = List.copyOf(scan.carriageNoTargets);
            this.trainSpeedTargets = List.copyOf(scan.trainSpeedTargets);
            this.modernMarkingTargets = List.copyOf(scan.modernMarkingTargets);
            this.panelTextTargets = List.copyOf(scan.panelTextTargets);
            this.electronicNumberTargets = List.copyOf(scan.electronicNumberTargets);
            this.crh2HeadTargets = List.copyOf(scan.crh2HeadTargets);
            this.ss7dHeadTargets = List.copyOf(scan.ss7dHeadTargets);
            this.endFace25gTargets = List.copyOf(scan.endFace25gTargets);
            this.mid25zTargets = List.copyOf(scan.mid25zTargets);
            this.window25zTargets = List.copyOf(scan.window25zTargets);
            this.ss7dCarportTargets = List.copyOf(scan.ss7dCarportTargets);
            this.bogeyTargets = List.copyOf(scan.bogeyTargets);
            this.summary = scan.summary;
            this.initialData = scan.initialData;
        }
    }

    private static final double MAX_STOPPED_SPEED_MPS = 0.05;
    private static final double REANCHOR_MAX_DIST_SQR = 256.0;

    private final ServerPlayer owner;
    private final InteractionHand hand;
    private AbstractContraptionEntity anchorCarrier;
    private Contraption anchorContraption;
    private BlockPos anchorClickedPos;
    private final List<CarriageEntry> entries;
    private List<iTrainsCarriage> carriages;
    private final int initialCarriageIndex;
    private final boolean snapshotConsist;
    private final boolean uiOrderReversed;
    private final List<UUID> fullConsistUiOrder;
    private final int windowStart;

    private CreateiTrainsTarget(
            ServerPlayer owner,
            InteractionHand hand,
            AbstractContraptionEntity anchorCarrier,
            BlockPos anchorClickedPos,
            List<CarriageEntry> entries,
            int initialCarriageIndex,
            boolean snapshotConsist,
            boolean uiOrderReversed,
            List<UUID> fullConsistUiOrder,
            int windowStart) {
        this.owner = owner;
        this.hand = hand;
        this.anchorCarrier = anchorCarrier;
        this.anchorContraption = anchorCarrier.getContraption();
        this.anchorClickedPos = anchorClickedPos.immutable();
        this.entries = new ArrayList<>(entries);
        this.initialCarriageIndex = Math.max(0, Math.min(entries.size() - 1, initialCarriageIndex));
        this.snapshotConsist = snapshotConsist;
        this.uiOrderReversed = uiOrderReversed;
        this.fullConsistUiOrder = new ArrayList<>(fullConsistUiOrder);
        this.windowStart = Math.max(0, windowStart);
        this.carriages = buildCarriageSnapshots();
    }

    private List<iTrainsCarriage> buildCarriageSnapshots() {
        AssembledVehicleMotion motion = snapshotConsist ? activeMotion() : null;
        List<iTrainsCarriage> snapshots = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            CarriageEntry e = entries.get(i);
            CouplerPair pair = motion != null
                    ? readCouplerPair(e.carrier.getUUID(), motion, uiOrderReversed)
                    : new CouplerPair(iTrainsCouplerEnd.NONE, iTrainsCouplerEnd.NONE);
            snapshots.add(new iTrainsCarriage(i, e.role, e.summary, e.initialData, pair.leftEnd(), pair.rightEnd()));
        }
        return List.copyOf(snapshots);
    }

    public static boolean open(ServerPlayer player, AbstractContraptionEntity carrier,
            InteractionHand hand, BlockPos clickedPos) {
        if (player == null || carrier == null || clickedPos == null || hand == null) return false;
        if (player.isSpectator() || !player.mayBuild() || carrier.isRemoved()
                || carrier.level() != player.level() || carrier.getContraption() == null) return false;
        if (!(player.getItemInHand(hand).getItem() instanceof iTrainsItemView)) return false;
        if (!carrier.getContraption().getBlocks().containsKey(clickedPos)
                || !carrier.canInteractWithBlock(player, clickedPos, 4)) return false;
        if (!canInteractWorldAt(player, carrier, clickedPos)) return false;

        List<AbstractContraptionEntity> consistCarriers = new ArrayList<>(resolveTrainCarriers(carrier));
        if (!consistCarriers.contains(carrier)) {
            consistCarriers = new ArrayList<>(List.of(carrier));
        }
        // Only orient lead/locomotive end as Car #1 when opening the board;
        // manual drag-reordering inside an open session preserves the user's chosen visual order.
        boolean reversed = false;
        if (consistCarriers.size() >= 2) {
            boolean firstLead = detectCarriageRole(consistCarriers.getFirst()).isLeadCapable();
            boolean lastLead = detectCarriageRole(consistCarriers.getLast()).isLeadCapable();
            if (!firstLead && lastLead) {
                Collections.reverse(consistCarriers);
                reversed = true;
            }
        }
        List<UUID> fullOrder = new ArrayList<>(consistCarriers.size());
        for (AbstractContraptionEntity member : consistCarriers) {
            fullOrder.add(member.getUUID());
        }
        int clickedIndex = consistCarriers.indexOf(carrier);
        int windowStart = 0;
        if (consistCarriers.size() > iTrainsCarriage.MAX_CARRIAGES) {
            int max = iTrainsCarriage.MAX_CARRIAGES;
            windowStart = Math.max(0, Math.min(consistCarriers.size() - max, clickedIndex - max / 2));
            consistCarriers = new ArrayList<>(consistCarriers.subList(windowStart, windowStart + max));
            clickedIndex = consistCarriers.indexOf(carrier);
        }

        boolean isSnapshotConsist = isCompleteSnapshotConsist(consistCarriers, fullOrder);

        List<CarriageEntry> entries = new ArrayList<>(consistCarriers.size());
        for (int i = 0; i < consistCarriers.size(); i++) {
            AbstractContraptionEntity member = consistCarriers.get(i);
            boolean isClicked = (i == clickedIndex);
            BlockPos memberClicked = isClicked ? clickedPos : null;
            BlockPos anchorLocal = isClicked ? clickedPos : representativeLocalPos(member);
            Role role = detectCarriageRole(member);
            ScanResult scan = scanSingleCarriage(member, memberClicked);
            entries.add(new CarriageEntry(member, anchorLocal, role, scan));
        }

        var target = new CreateiTrainsTarget(
                player, hand, carrier, clickedPos, entries, clickedIndex,
                isSnapshotConsist, reversed, fullOrder, windowStart);
        return HexieBridges.menu().itrainsMenu().open(player, hand, target);
    }

    private static boolean isCompleteSnapshotConsist(List<AbstractContraptionEntity> visible, List<UUID> fullOrder) {
        if (visible.isEmpty() || !(visible.getFirst() instanceof SnapshotCarriageEntity firstSnap)) return false;
        AssembledVehicleMotion motion = firstSnap.motion();
        if (motion == null) return false;
        for (AbstractContraptionEntity entity : visible) {
            if (!(entity instanceof SnapshotCarriageEntity snap) || snap.motion() != motion) return false;
        }
        try {
            List<UUID> runtimeConsist = motion.runtime().state(firstSnap.getUUID()).consist();
            return runtimeConsist != null && new HashSet<>(runtimeConsist).equals(new HashSet<>(fullOrder));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static Role detectCarriageRole(AbstractContraptionEntity entity) {
        if (entity == null || entity.getContraption() == null) return Role.COACH;
        boolean hasHeadOrCab = false;
        for (StructureBlockInfo info : entity.getContraption().getBlocks().values()) {
            Block block = info.state().getBlock();
            if (block instanceof SS7DHeadBlockView) {
                return Role.LOCOMOTIVE;
            }
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            if (id != null && HexieConstants.MOD_ID.equals(id.getNamespace())) {
                String path = id.getPath();
                if ("df11g_front".equals(path) || "hxd3d_front".equals(path)
                        || "cr200j_front".equals(path) || "ss7d_head".equals(path)) {
                    return Role.LOCOMOTIVE;
                }
                if ("crh1a_head".equals(path) || "crh2a_head".equals(path) || "crh2a_physical_head".equals(path)) {
                    hasHeadOrCab = true;
                }
            }
            if (block instanceof CRH1HeadBlockView
                    || block instanceof CRH2HeadBlockView
                    || block instanceof CabControlHost
                    || block instanceof ControlsBlock) {
                hasHeadOrCab = true;
            }
        }
        return hasHeadOrCab ? Role.HEAD : Role.COACH;
    }

    private static List<AbstractContraptionEntity> resolveTrainCarriers(AbstractContraptionEntity clicked) {
        if (clicked instanceof SnapshotCarriageEntity snapshotEntity) {
            var motion = snapshotEntity.motion();
            if (motion != null && snapshotEntity.level() instanceof ServerLevel serverLevel) {
                try {
                    List<UUID> consistIds = motion.runtime().state(snapshotEntity.getUUID()).consist();
                    if (consistIds != null && !consistIds.isEmpty()) {
                        Map<UUID, Double> distances = new HashMap<>(consistIds.size());
                        for (UUID id : consistIds) {
                            try {
                                distances.put(id, motion.runtime().state(id).distance());
                            } catch (RuntimeException ignored) {
                                distances.put(id, 0.0);
                            }
                        }
                        List<UUID> ordered = new ArrayList<>(consistIds);
                        ordered.sort((a, b) -> {
                            int cmp = Double.compare(distances.getOrDefault(b, 0.0), distances.getOrDefault(a, 0.0));
                            return cmp != 0 ? cmp : a.compareTo(b);
                        });
                        List<AbstractContraptionEntity> result = new ArrayList<>(ordered.size());
                        for (UUID id : ordered) {
                            if (serverLevel.getEntity(id) instanceof SnapshotCarriageEntity car
                                    && !car.isRemoved() && car.getContraption() != null) {
                                result.add(car);
                            }
                        }
                        if (result.contains(clicked)) {
                            return result;
                        }
                    }
                } catch (RuntimeException ignored) {
                    // Fall through to Create compatibility train lookup.
                }
            }
        }
        if (clicked instanceof CarriageContraptionEntity cce
                && cce.getCarriage() != null && cce.getCarriage().train != null) {
            var train = cce.getCarriage().train;
            var dimKey = cce.level().dimension();
            List<AbstractContraptionEntity> result = new ArrayList<>(train.carriages.size());
            for (var carriage : train.carriages) {
                var dimensional = carriage.getDimensionalIfPresent(dimKey);
                if (dimensional == null) continue;
                var entity = dimensional.entity.get();
                if (entity != null && !entity.isRemoved() && entity.getContraption() != null) {
                    result.add(entity);
                }
            }
            if (result.contains(clicked)) {
                return result;
            }
        }
        return List.of(clicked);
    }

    private static BlockPos representativeLocalPos(AbstractContraptionEntity entity) {
        var blocks = entity.getContraption() == null ? null : entity.getContraption().getBlocks();
        if (blocks == null || blocks.isEmpty()) return BlockPos.ZERO;
        return blocks.keySet().iterator().next();
    }

    @Override
    public iTrainsData initialData() {
        return entries.get(initialCarriageIndex).initialData;
    }

    @Override
    public iTrainsSummary summary() {
        return entries.get(initialCarriageIndex).summary;
    }

    @Override
    public List<iTrainsCarriage> carriages() {
        return carriages;
    }

    @Override
    public int initialCarriageIndex() {
        return initialCarriageIndex;
    }

    @Override
    public boolean supportsConsistEdit() {
        return snapshotConsist && activeMotion() != null;
    }

    @Override
    public boolean trainStopped() {
        AssembledVehicleMotion motion = activeMotion();
        return motion == null || isConsistStopped(motion);
    }

    @Override
    public boolean hasBoundaryBeforeFirst() {
        return snapshotConsist && windowStart > 0;
    }

    @Override
    public iTrainsCouplerEnd boundaryBeforeFirst() {
        if (!hasBoundaryBeforeFirst()) return iTrainsCouplerEnd.NONE;
        AssembledVehicleMotion motion = activeMotion();
        if (motion == null) return iTrainsCouplerEnd.NONE;
        UUID neighbor = fullConsistUiOrder.get(windowStart - 1);
        return readCouplerPair(neighbor, motion, uiOrderReversed).rightEnd();
    }

    @Override
    public boolean hasBoundaryAfterLast() {
        return snapshotConsist && windowStart + entries.size() < fullConsistUiOrder.size();
    }

    @Override
    public iTrainsCouplerEnd boundaryAfterLast() {
        if (!hasBoundaryAfterLast()) return iTrainsCouplerEnd.NONE;
        AssembledVehicleMotion motion = activeMotion();
        if (motion == null) return iTrainsCouplerEnd.NONE;
        UUID neighbor = fullConsistUiOrder.get(windowStart + entries.size());
        return readCouplerPair(neighbor, motion, uiOrderReversed).leftEnd();
    }

    private @Nullable AssembledVehicleMotion activeMotion() {
        if (!snapshotConsist) return null;
        if (anchorCarrier instanceof SnapshotCarriageEntity snap && !snap.isRemoved()) {
            AssembledVehicleMotion m = snap.motion();
            if (m != null) return m;
        }
        for (CarriageEntry entry : entries) {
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

    private List<CouplerPair> currentCouplerPairs(@Nullable AssembledVehicleMotion motion) {
        List<CouplerPair> pairs = new ArrayList<>(entries.size());
        for (CarriageEntry entry : entries) {
            pairs.add(motion != null
                    ? readCouplerPair(entry.carrier.getUUID(), motion, uiOrderReversed)
                    : new CouplerPair(iTrainsCouplerEnd.NONE, iTrainsCouplerEnd.NONE));
        }
        return List.copyOf(pairs);
    }

    @Override
    public iTrainsConsistResult reorderCarriage(ServerPlayer player, int fromIndex, int toIndex) {
        if (!supportsConsistEdit() || !stillValid(player)) {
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
        boolean stopped = isConsistStopped(motion);
        if (!stopped) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.REORDER, fromIndex, toIndex, fromIndex, false,
                    Component.translatable("gui.hexie.itrains.consist_err_moving"),
                    currentCouplerPairs(motion));
        }
        if (!verifyLiveMembership(player, motion)) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.REORDER, fromIndex, toIndex, fromIndex, isConsistStopped(motion),
                    Component.translatable("gui.hexie.itrains.consist_err_changed"),
                    currentCouplerPairs(motion));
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
                    currentCouplerPairs(motion));
        }

        CarriageEntry movedEntry = entries.remove(fromIndex);
        entries.add(toIndex, movedEntry);
        fullConsistUiOrder.clear();
        fullConsistUiOrder.addAll(nextUiOrder);
        reanchorIfNeeded(player);
        this.carriages = buildCarriageSnapshots();
        return new iTrainsConsistResult(
                true,
                iTrainsConsistAction.REORDER,
                fromIndex,
                toIndex,
                toIndex,
                isConsistStopped(motion),
                Component.translatable("gui.hexie.itrains.reordered_toast", fromIndex + 1, toIndex + 1),
                currentCouplerPairs(motion));
    }

    @Override
    public iTrainsConsistResult flipCarriage180(ServerPlayer player, int carriageIndex) {
        if (!supportsConsistEdit() || !stillValid(player)) {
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
        boolean stopped = isConsistStopped(motion);
        if (!stopped) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.FLIP_180, carriageIndex, carriageIndex, carriageIndex, false,
                    Component.translatable("gui.hexie.itrains.consist_err_moving"),
                    currentCouplerPairs(motion));
        }
        if (!verifyLiveMembership(player, motion)) {
            return iTrainsConsistResult.failure(
                    iTrainsConsistAction.FLIP_180, carriageIndex, carriageIndex, carriageIndex, isConsistStopped(motion),
                    Component.translatable("gui.hexie.itrains.consist_err_changed"),
                    currentCouplerPairs(motion));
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
                    currentCouplerPairs(motion));
        }

        reanchorIfNeeded(player);
        this.carriages = buildCarriageSnapshots();
        return new iTrainsConsistResult(
                true,
                iTrainsConsistAction.FLIP_180,
                carriageIndex,
                carriageIndex,
                carriageIndex,
                isConsistStopped(motion),
                Component.translatable("gui.hexie.itrains.flipped_toast", carriageIndex + 1),
                currentCouplerPairs(motion));
    }

    private boolean verifyLiveMembership(ServerPlayer player, AssembledVehicleMotion motion) {
        if (fullConsistUiOrder.isEmpty()) return false;
        try {
            List<UUID> live = motion.runtime().state(fullConsistUiOrder.getFirst()).consist();
            if (live == null || !new HashSet<>(live).equals(new HashSet<>(fullConsistUiOrder))) {
                return false;
            }
        } catch (RuntimeException ignored) {
            return false;
        }
        for (CarriageEntry entry : entries) {
            if (!isTargetCarriageValid(player, entry)) return false;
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

    private void reanchorIfNeeded(Player player) {
        if (!anchorCarrier.isRemoved()
                && anchorCarrier.getContraption() == anchorContraption
                && anchorCarrier.canInteractWithBlock(player, anchorClickedPos, 4)) {
            return;
        }
        CarriageEntry nearest = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (CarriageEntry entry : entries) {
            if (entry.carrier.isRemoved() || entry.carrier.getContraption() != entry.contraption) continue;
            double d = player.distanceToSqr(entry.carrier);
            if (d < bestDist) {
                bestDist = d;
                nearest = entry;
            }
        }
        if (nearest != null) {
            this.anchorCarrier = nearest.carrier;
            this.anchorContraption = nearest.contraption;
            this.anchorClickedPos = nearest.anchorLocalPos;
        }
    }

    @Override
    public boolean stillValid(Player player) {
        if (player != owner || player.isSpectator() || !player.mayBuild()
                || !(player.getItemInHand(hand).getItem() instanceof iTrainsItemView)) {
            return false;
        }
        if (!anchorCarrier.isRemoved() && !anchorCarrier.level().isClientSide
                && anchorCarrier.level() == player.level()
                && anchorCarrier.getContraption() == anchorContraption
                && anchorCarrier.canInteractWithBlock(player, anchorClickedPos, 4)
                && canInteractWorldAt(player, anchorCarrier, anchorClickedPos)) {
            return true;
        }
        if (snapshotConsist) {
            for (CarriageEntry entry : entries) {
                if (entry.carrier.isRemoved() || entry.carrier.level().isClientSide
                        || entry.carrier.level() != player.level()
                        || entry.carrier.getContraption() != entry.contraption) {
                    continue;
                }
                if ((entry.carrier.canInteractWithBlock(player, entry.anchorLocalPos, 4)
                        || player.distanceToSqr(entry.carrier) <= REANCHOR_MAX_DIST_SQR)
                        && canInteractWorldAt(player, entry.carrier, entry.anchorLocalPos)) {
                    this.anchorCarrier = entry.carrier;
                    this.anchorContraption = entry.contraption;
                    this.anchorClickedPos = entry.anchorLocalPos;
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isTargetCarriageValid(ServerPlayer player, CarriageEntry entry) {
        if (entry.carrier.isRemoved() || entry.carrier.level().isClientSide
                || entry.carrier.level() != player.level() || entry.carrier.getContraption() != entry.contraption) {
            return false;
        }
        if (!canInteractWorldAt(player, entry.carrier, entry.anchorLocalPos)) {
            return false;
        }
        if (entry.carrier == anchorCarrier) {
            return true;
        }
        if (anchorCarrier instanceof SnapshotCarriageEntity anchorSnap
                && entry.carrier instanceof SnapshotCarriageEntity targetSnap) {
            var motion = anchorSnap.motion();
            if (motion != null) {
                try {
                    return motion.runtime().connected(anchorSnap.getUUID(), targetSnap.getUUID());
                } catch (RuntimeException ignored) {
                    return false;
                }
            }
        }
        if (anchorCarrier instanceof CarriageContraptionEntity anchorCce
                && entry.carrier instanceof CarriageContraptionEntity targetCce) {
            return anchorCce.getCarriage() != null && targetCce.getCarriage() != null
                    && anchorCce.getCarriage().train != null
                    && anchorCce.getCarriage().train == targetCce.getCarriage().train;
        }
        return false;
    }

    @Override
    public int apply(ServerPlayer player, int carriageIndex, iTrainsData rawData, int categoryMask) {
        if (!stillValid(player) || rawData == null
                || carriageIndex < 0 || carriageIndex >= entries.size()) {
            return -1;
        }
        CarriageEntry entry = entries.get(carriageIndex);
        if (!isTargetCarriageValid(player, entry)) {
            return -1;
        }
        return applyToEntry(player, entry, rawData, categoryMask);
    }

    private int applyToEntry(ServerPlayer player, CarriageEntry entry, iTrainsData rawData, int categoryMask) {
        var carrier = entry.carrier;
        var contraption = entry.contraption;
        var carriageTypeTargets = entry.carriageTypeTargets;
        var lacqueredBoardTargets = entry.lacqueredBoardTargets;
        var carriageNoTargets = entry.carriageNoTargets;
        var trainSpeedTargets = entry.trainSpeedTargets;
        var modernMarkingTargets = entry.modernMarkingTargets;
        var panelTextTargets = entry.panelTextTargets;
        var electronicNumberTargets = entry.electronicNumberTargets;
        var crh2HeadTargets = entry.crh2HeadTargets;
        var ss7dHeadTargets = entry.ss7dHeadTargets;
        var endFace25gTargets = entry.endFace25gTargets;
        var mid25zTargets = entry.mid25zTargets;
        var window25zTargets = entry.window25zTargets;
        var ss7dCarportTargets = entry.ss7dCarportTargets;
        var bogeyTargets = entry.bogeyTargets;

        iTrainsData data = rawData.sanitized();
        var registries = player.registryAccess();
        var staticBoard = HexieBridges.worldRegistry().itrainsStatic();
        var blocks = HexieBridges.worldRegistry().blockInit();

        var contentEdits = new ArrayList<BatchPanelContentEdit>();
        var numberEdits = new ArrayList<BatchElectronicNumberEdit>();
        var stateEdits = new ArrayList<BatchBlockStateEdit>();
        int updated = 0;

        if (iTrainsCategory.CARRIAGE_TYPE.inMask(categoryMask)) {
            var ct = data.carriageType();
            String[] msgs = ct.toMessages();
            for (BlockPos pos : carriageTypeTargets) {
                var payload = new CompoundTag();
                payload.putString("a", msgs[0]);
                payload.putString("b", msgs[1]);
                payload.putString("c", msgs[2]);
                payload.putString("d", msgs[3]);
                payload.putString("e", msgs[4]);
                payload.putInt("Color", ct.color());
                boolean changed = false;
                if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                        CreatePanelEditTarget.ContentType.CARRIAGE_TYPE, 0, payload, registries)) {
                    contentEdits.add(new BatchPanelContentEdit(
                            pos, CreatePanelEditTargetContentType.CARRIAGE_TYPE, 0, payload));
                    changed = true;
                }
                if (ct.applyMirror()) {
                    var info = contraption.getBlocks().get(pos);
                    if (info != null && staticBoard.isTrainPanelBlock(info.state())) {
                        BlockState nextState = staticBoard.withTrainPanelMirror(info.state(), ct.mirror());
                        if (!nextState.equals(info.state()) && applyCapturedBlockState(contraption, pos, nextState)) {
                            stateEdits.add(new BatchBlockStateEdit(pos, nextState));
                            changed = true;
                        }
                    }
                }
                if (changed) updated++;
            }
        }

        if (iTrainsCategory.LACQUERED_BOARD.inMask(categoryMask)) {
            var lb = data.lacqueredBoard();
            String[] msgs = lb.toMessages();
            for (BlockPos pos : lacqueredBoardTargets) {
                var info = contraption.getBlocks().get(pos);
                if (info == null) continue;
                var existing = info.nbt();
                var payload = new CompoundTag();
                for (int i = 0; i < 16; i++) {
                    String val = i < msgs.length
                            ? msgs[i]
                            : (existing != null ? existing.getString("content " + i) : "");
                    payload.putString("content " + i, val);
                }
                payload.putInt("beltColor", lb.beltColor());
                payload.putInt("textColor", lb.textColor());
                payload.putInt("pinyinColor", lb.pinyinColor());
                if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                        CreatePanelEditTarget.ContentType.LACQUERED, 0, payload, registries)) {
                    contentEdits.add(new BatchPanelContentEdit(
                            pos, CreatePanelEditTargetContentType.LACQUERED, 0, payload));
                    updated++;
                }
            }
        }

        if (iTrainsCategory.CARRIAGE_NO.inMask(categoryMask)) {
            var cn = data.carriageNo();
            for (BlockPos pos : carriageNoTargets) {
                var payload = new CompoundTag();
                payload.putString("message", cn.message());
                payload.putInt("color", cn.color());
                if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                        CreatePanelEditTarget.ContentType.CARRIAGE_NUMBER, 0, payload, registries)) {
                    contentEdits.add(new BatchPanelContentEdit(
                            pos, CreatePanelEditTargetContentType.CARRIAGE_NUMBER, 0, payload));
                    updated++;
                }
            }
        }

        if (iTrainsCategory.TRAIN_SPEED.inMask(categoryMask)) {
            var ts = data.trainSpeed();
            for (BlockPos pos : trainSpeedTargets) {
                var payload = new CompoundTag();
                payload.putString("content", ts.content());
                payload.putInt("color", ts.color());
                if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                        CreatePanelEditTarget.ContentType.SPEED, 0, payload, registries)) {
                    contentEdits.add(new BatchPanelContentEdit(
                            pos, CreatePanelEditTargetContentType.SPEED, 0, payload));
                    updated++;
                }
            }
        }

        if (iTrainsCategory.MODERN_MARKING.inMask(categoryMask)) {
            var mm = data.modernMarking();
            for (BlockPos pos : modernMarkingTargets) {
                CompoundTag payload = buildModernMarkingPayload(mm);
                if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                        CreatePanelEditTarget.ContentType.MARKINGS, 0, payload, registries)) {
                    contentEdits.add(new BatchPanelContentEdit(
                            pos, CreatePanelEditTargetContentType.MARKINGS, 0, payload));
                    updated++;
                }
            }
        }

        if (iTrainsCategory.PANEL_TEXT.inMask(categoryMask)) {
            var pt = data.panelText();
            if (!pt.text().isBlank()) {
                for (TextSlotRef ref : panelTextTargets) {
                    var label = new CompoundTag();
                    label.putString("Text", pt.text());
                    label.putFloat("FontSize", pt.fontSize());
                    label.putString("Font", pt.font());
                    label.putInt("Spacing", pt.spacing());
                    var payload = new CompoundTag();
                    payload.put("PanelText" + ref.slot(), label);
                    if (CreatePanelEditTarget.updateCapturedContents(contraption, ref.rootPos(),
                            CreatePanelEditTarget.ContentType.PANEL_TEXT, ref.slot(), payload, registries)) {
                        contentEdits.add(new BatchPanelContentEdit(
                                ref.rootPos(), CreatePanelEditTargetContentType.PANEL_TEXT, ref.slot(), payload));
                        updated++;
                    }
                }
            }
        }

        if (iTrainsCategory.ELECTRONIC_NUMBER.inMask(categoryMask)) {
            String number = data.electronicNumber().carriageNumber();
            if (PassengerCarriageNumber.valid(number)) {
                for (BlockPos pos : electronicNumberTargets) {
                    var previous = contraption.getBlocks().get(pos);
                    if (previous == null) continue;
                    if (previous.nbt() == null && previous.state().getBlock() instanceof EntityBlock factory) {
                        var be = factory.newBlockEntity(pos, previous.state());
                        if (!(be instanceof PassengerDisplayHost)) continue;
                        be.setLevel(carrier.level());
                        CompoundTag initialized = be.saveWithFullMetadata(registries);
                        contraption.getBlocks().put(pos, new StructureBlockInfo(pos, previous.state(), initialized));
                    }
                    CreateCarriageNumberTarget.updateCapturedNumber(contraption, pos, number);
                    numberEdits.add(new BatchElectronicNumberEdit(pos, number));
                    updated++;
                }
            }
        }

        if (iTrainsCategory.HEAD_NUMBER.inMask(categoryMask)) {
            var hn = data.headNumber();
            if (hn.applyCrh2()) {
                for (BlockPos pos : crh2HeadTargets) {
                    var payload = new CompoundTag();
                    payload.putString("HeadNumber", hn.crh2Number());
                    if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                            CreatePanelEditTarget.ContentType.HEAD_NUMBER, 0, payload, registries)) {
                        contentEdits.add(new BatchPanelContentEdit(
                                pos, CreatePanelEditTargetContentType.HEAD_NUMBER, 0, payload));
                        updated++;
                    }
                }
            }
            if (hn.applySs7d()
                    && iTrainsPresets.validSs7dDigits(hn.ss7dDigits())
                    && iTrainsPresets.validSs7dUnit(hn.ss7dBureau())
                    && iTrainsPresets.validSs7dUnit(hn.ss7dDepot())) {
                for (BlockPos pos : ss7dHeadTargets) {
                    var payload = new CompoundTag();
                    payload.putString(SS7DHeadEntityOperations.NUMBER_TAG, hn.ss7dDigits());
                    payload.putString(SS7DHeadEntityOperations.BUREAU_TAG, hn.ss7dBureau());
                    payload.putString(SS7DHeadEntityOperations.DEPOT_TAG, hn.ss7dDepot());
                    payload.putBoolean(SS7DHeadEntityOperations.DEPOT_VISIBLE_TAG, hn.ss7dDepotVisible());
                    payload.putBoolean(SS7DHeadEntityOperations.SECOND_END_TAG, hn.ss7dSecondEnd());
                    if (CreatePanelEditTarget.updateCapturedContents(contraption, pos,
                            CreatePanelEditTarget.ContentType.SS7D_NUMBER, 0, payload, registries)) {
                        contentEdits.add(new BatchPanelContentEdit(
                                pos, CreatePanelEditTargetContentType.SS7D_NUMBER, 0, payload));
                        updated++;
                    }
                }
            }
        }

        if (iTrainsCategory.ENDFACE_25G.inMask(categoryMask)) {
            var ef = data.endFace25g();
            var updateTags = ((ContraptionUpdateTagsAccessor) contraption).hexie$getUpdateTags();
            for (int i = 0; i < endFace25gTargets.size(); i++) {
                BlockPos pos = endFace25gTargets.get(i);
                var cur = contraption.getBlocks().get(pos);
                if (cur == null) continue;
                CompoundTag nextNbt = cur.nbt() == null ? new CompoundTag() : cur.nbt().copy();
                if (!nextNbt.contains("id")) nextNbt.putString("id", "hexie:coupler");
                CompoundTag markingsTag = ef.toMarkingsTag(i);
                nextNbt.put(Carriage25EndFaceMarkings.NBT_KEY, markingsTag);
                var nextInfo = new StructureBlockInfo(pos, cur.state(), nextNbt);
                contraption.getBlocks().put(pos, nextInfo);
                var actor = IndexedContraptionActors.get(contraption, pos);
                if (actor != null) {
                    actor.left = nextInfo;
                    if (actor.right != null) {
                        CompoundTag actorData = nextNbt.copy();
                        if (actor.right.blockEntityData != null) actorData.merge(actor.right.blockEntityData);
                        actorData.put(Carriage25EndFaceMarkings.NBT_KEY, markingsTag.copy());
                        actor.right.blockEntityData = actorData;
                    }
                }
                CompoundTag updateTag = nextNbt.copy();
                if (updateTags.containsKey(pos)) updateTag.merge(updateTags.get(pos));
                updateTag.put(Carriage25EndFaceMarkings.NBT_KEY, markingsTag.copy());
                updateTags.put(pos, updateTag);
                Carriage25EndFaceEditor.broadcastContraptionMarkings(carrier, pos, markingsTag);
                updated++;
            }
        }

        if (iTrainsCategory.APPEARANCE.inMask(categoryMask)) {
            var app = data.appearance();
            if (app.applyMid25z()) {
                for (BlockPos pos : mid25zTargets) {
                    var info = contraption.getBlocks().get(pos);
                    if (info == null || !info.state().is(blocks.panel25zOriginalMid())) continue;
                    BlockState next = staticBoard.withMid25zType(info.state(), app.mid25zType());
                    if (!next.equals(info.state()) && applyCapturedBlockState(contraption, pos, next)) {
                        stateEdits.add(new BatchBlockStateEdit(pos, next));
                        updated++;
                    }
                }
            }
            if (app.applyWindow25z()) {
                for (BlockPos pos : window25zTargets) {
                    var info = contraption.getBlocks().get(pos);
                    if (info == null || !info.state().is(blocks.window25zLevel())) continue;
                    BlockState next = staticBoard.withWindow25zType(info.state(), app.window25zType());
                    if (!next.equals(info.state()) && applyCapturedBlockState(contraption, pos, next)) {
                        stateEdits.add(new BatchBlockStateEdit(pos, next));
                        updated++;
                    }
                }
            }
            if (app.applySs7dCarport()) {
                for (BlockPos pos : ss7dCarportTargets) {
                    var info = contraption.getBlocks().get(pos);
                    if (info == null || !info.state().is(blocks.ss7dSideCarport())
                            || !info.state().hasProperty(BlockStateProperties.OPEN)) continue;
                    BlockState next = info.state().setValue(BlockStateProperties.OPEN, app.ss7dCarportAlternate());
                    if (!next.equals(info.state()) && applyCapturedBlockState(contraption, pos, next)) {
                        stateEdits.add(new BatchBlockStateEdit(pos, next));
                        updated++;
                    }
                }
            }
        }

        if (iTrainsCategory.BOGEY.inMask(categoryMask)
                && carrier instanceof SnapshotCarriageEntity snapshotEntity
                && !bogeyTargets.isEmpty()) {
            updated += applySnapshotBogeys(player, snapshotEntity, contraption, bogeyTargets, data.bogey());
        }

        if (!contentEdits.isEmpty() || !numberEdits.isEmpty() || !stateEdits.isEmpty()) {
            HexieBridges.sync().sendBatchPanelEditToTracking(
                    carrier, carrier.getId(), carrier.getUUID(), contentEdits, numberEdits, stateEdits);
        }
        return updated;
    }

    private int applySnapshotBogeys(ServerPlayer player, SnapshotCarriageEntity entity,
            Contraption contraption, List<BlockPos> bogeyTargets, BogeyData cfg) {
        var motion = entity.motion();
        var floorData = HexieBridges.worldBlock().bogeyFloorData();
        var resolver = HexieBridges.vehicle().assemblyBogeySupport();
        var snapshot = entity.level() instanceof ServerLevel sl
                ? HexieBridges.vehicle().carriageSnapshotStore().get(sl).find(entity.getUUID()).orElse(null)
                : null;

        int targetHeight = cfg.floorHeight();
        int currentHeight = motion != null
                ? floorData.heightFromOffset(motion.runtime().definition(entity.getUUID()).floorOffset())
                : floorData.heightFromOffset(entity.couplerAnimation().floorOffset());

        boolean anyChanged = false;
        boolean longitudinalFailed = false;
        if (motion != null && targetHeight != currentHeight && floorData.valid(targetHeight)) {
            motion.runtime().setFloorOffset(entity.getUUID(), floorData.offset(targetHeight));
            anyChanged = true;
        }

        int updated = 0;
        for (int i = 0; i < bogeyTargets.size(); i++) {
            BlockPos localPos = bogeyTargets.get(i);
            var support = resolver.resolve(contraption.getBlocks(), localPos);
            if (support == null) continue;
            CompoundTag entityData = support.entityData() == null ? new CompoundTag() : support.entityData();
            int prevHeight = floorData.value(entityData);
            int prevLong = floorData.longitudinalFromEntity(entityData);
            boolean prevRev = floorData.reversedFromEntity(entityData);

            int targetLong = i < cfg.entries().size() ? cfg.entries().get(i).longitudinal() : prevLong;
            boolean targetRev = i < cfg.entries().size() ? cfg.entries().get(i).reversed() : prevRev;

            if (targetLong != prevLong && floorData.validLongitudinal(targetLong)) {
                int supportIdx = snapshot != null ? snapshot.supports().indexOf(localPos) : -1;
                if (motion != null && supportIdx >= 0) {
                    var shift = floorData.displacement(support.state(), targetLong)
                            .subtract(floorData.displacement(support.state(), prevLong));
                    try {
                        motion.runtime().shiftBogeyMount(entity.getUUID(), supportIdx,
                                HexieBridges.vehicle().vehicleAssemblyPreparer()
                                        .northForward(shift, motion.forward(entity.getUUID())));
                    } catch (RuntimeException failure) {
                        longitudinalFailed = true;
                        targetLong = prevLong;
                    }
                } else {
                    targetLong = prevLong;
                }
            }

            floorData.write(entityData, targetHeight);
            floorData.writeLongitudinal(entityData, targetLong);
            floorData.writeReversed(entityData, targetRev);

            if (targetHeight != prevHeight || targetLong != prevLong || targetRev != prevRev) {
                var ownerInfo = contraption.getBlocks().get(support.owner());
                if (ownerInfo != null) {
                    entity.setBlock(support.owner(), new StructureBlockInfo(support.owner(), ownerInfo.state(), entityData));
                }
                anyChanged = true;
                updated++;
            }
        }

        if (anyChanged) {
            if (motion != null) motion.applyCurrent(entity);
            entity.syncCarriage();
        }
        if (longitudinalFailed) {
            player.displayClientMessage(
                    Component.translatable("gui.hexie.bogey_offset.failed").withStyle(ChatFormatting.YELLOW),
                    false);
        }
        return updated;
    }

    /** Updates captured BlockState across contraption maps without invalidating colliders. */
    private static boolean applyCapturedBlockState(Contraption contraption, BlockPos pos, BlockState nextState) {
        var previous = contraption.getBlocks().get(pos);
        if (previous == null || !previous.state().is(nextState.getBlock())) return false;
        var next = new StructureBlockInfo(pos, nextState, previous.nbt());
        contraption.getBlocks().put(pos, next);
        ContraptionInteractionTargets.update(contraption, pos, nextState);
        var actor = IndexedContraptionActors.get(contraption, pos);
        if (actor != null) {
            actor.left = next;
            if (actor.right != null) {
                actor.right.state = nextState;
            }
        }
        return true;
    }

    private static CompoundTag buildModernMarkingPayload(ModernMarkingData mm) {
        var raw = new CompoundTag();
        String[] legacy = mm.toLegacyFields();
        for (int i = 0; i < 3; i++) {
            raw.putString("CarriageMarking" + i, i < legacy.length ? legacy[i] : "");
        }
        String[] s25 = mm.to25zFields();
        for (int i = 0; i < 5; i++) {
            raw.putString("CarriageMarking25_" + i, i < s25.length ? s25[i] : "");
        }
        PanelMarkingStyle style = mm.type25zMode() ? PanelMarkingStyle.SERIES_25 : PanelMarkingStyle.EMU_3;
        raw.putString("CarriageMarkingStyle", style.serializedName());
        raw.putInt("CarriageMarkingColor", mm.color() & 0xFFFFFF);
        raw.putBoolean("DescriptionLeft", mm.descriptionLeft());
        CompoundTag projected = CreatePanelEditTarget.projectContents(
                CreatePanelEditTarget.ContentType.MARKINGS, 0, raw);
        return projected != null ? projected : raw;
    }

    private static ModernMarkingData readModernMarking(VehicleMarkingsView markings, BlockState state) {
        String[] f = markings.fields();
        String legNum = f.length > 0 ? f[0] : "";
        String legChs = f.length > 1 ? f[1] : "";
        String legEng = f.length > 2 ? f[2] : "";
        String[] s25 = markings.series25Fields();
        String chs = s25.length > 0 ? s25[0] : "";
        String py = s25.length > 1 ? s25[1] : "";
        String abbr = s25.length > 2 ? s25[2] : "";
        String sub = s25.length > 3 ? s25[3] : "";
        String num = s25.length > 4 ? s25[4] : "";
        PanelMarkingStyle style = markings.markingStyle();
        int color = markings.markingColor();
        if (!markings.hasAnyMarkingText() && state.getBlock() instanceof VehicleMarkingSurfaceView surface) {
            style = surface.defaultMarkingStyle();
            color = surface.defaultMarkingColor();
        }
        return new ModernMarkingData(
                style == PanelMarkingStyle.SERIES_25,
                chs, py, abbr, sub, num,
                legNum, legChs, legEng,
                color,
                markings.descriptionLeft());
    }

    private static BlockPos resolveModernMarkingRoot(CreatePanelInteractionTarget.CapturedView view, BlockPos pos) {
        var resolved = HexieBridges.partBlock().partStructures().resolve(view, pos);
        BlockPos candidate = resolved != null ? resolved.pos() : pos;
        BlockState candidateState = view.getBlockState(candidate);
        if (candidateState.getBlock() instanceof VehicleMarkingSurfaceView surface) {
            return surface.markingRoot(view, candidate, candidateState).immutable();
        }
        return null;
    }

    private static boolean canInteractWorldAt(Player player, AbstractContraptionEntity carrier, BlockPos localPos) {
        Vec3 pos = carrier instanceof SnapshotCarriageEntity snapshot
                ? CarriagePlayerSupport.frame(snapshot, 1).world(Vec3.atCenterOf(localPos))
                : carrier.toGlobalVector(Vec3.atCenterOf(localPos), 1);
        return carrier.level().mayInteract(player, BlockPos.containing(pos));
    }

    private static ScanResult scanSingleCarriage(AbstractContraptionEntity carrier, @Nullable BlockPos clickedPos) {
        var contraption = carrier.getContraption();
        var view = new CreatePanelInteractionTarget.CapturedView(carrier);
        var blocks = HexieBridges.worldRegistry().blockInit();
        var staticBoard = HexieBridges.worldRegistry().itrainsStatic();
        var displayPanel = HexieBridges.signBlock().passengerDisplayPanel();
        var displayMount = HexieBridges.signBlock().panelDisplayMount();

        var sortedPositions = new ArrayList<>(contraption.getBlocks().keySet());
        sortedPositions.sort(POS_ORDER);

        var seenEntityRoots = new HashSet<BlockPos>();
        var scan = new ScanResult();
        BlockPos clickedModernRoot = clickedPos == null ? null : resolveModernMarkingRoot(view, clickedPos);

        CarriageTypeData carriageTypeData = null;
        LacqueredBoardData lacqueredBoardData = null;
        CarriageNoData carriageNoData = null;
        TrainSpeedData trainSpeedData = null;
        ModernMarkingData modernMarkingData = null;
        PanelTextData panelTextData = null;
        ElectronicNumberData electronicNumberData = null;

        String crh2Number = null;
        String ss7dDigits = "0001";
        String ss7dBureau = "";
        String ss7dDepot = "";
        boolean ss7dDepotVisible = true;
        boolean ss7dSecondEnd = false;
        boolean hasSs7dData = false;

        int mid25zType = 0;
        boolean hasMid25z = false;
        int window25zType = 0;
        boolean hasWindow25z = false;
        boolean ss7dCarportAlt = false;
        boolean hasSs7dCarport = false;

        for (BlockPos pos : sortedPositions) {
            var info = contraption.getBlocks().get(pos);
            if (info == null) continue;
            BlockState state = info.state();

            // Appearance blocks (may also be multi-block/marking surfaces, so do not skip BE scan)
            if (state.is(blocks.panel25zOriginalMid())) {
                scan.mid25zTargets.add(pos.immutable());
                if (!hasMid25z) {
                    int t = staticBoard.mid25zType(state);
                    if (t >= 0) {
                        mid25zType = t;
                        hasMid25z = true;
                    }
                }
            } else if (state.is(blocks.window25zLevel())) {
                scan.window25zTargets.add(pos.immutable());
                if (!hasWindow25z) {
                    int t = staticBoard.window25zType(state);
                    if (t >= 0) {
                        window25zType = t;
                        hasWindow25z = true;
                    }
                }
            } else if (state.is(blocks.ss7dSideCarport())) {
                scan.ss7dCarportTargets.add(pos.immutable());
                if (!hasSs7dCarport && state.hasProperty(BlockStateProperties.OPEN)) {
                    ss7dCarportAlt = state.getValue(BlockStateProperties.OPEN);
                    hasSs7dCarport = true;
                }
            }

            // Resolve multi-block PartStructure root so each root BE is counted & edited once
            var resolved = HexieBridges.partBlock().partStructures().resolve(view, pos);
            BlockPos rootPos = resolved == null ? pos : resolved.pos();
            BlockState rootState = resolved == null ? state : resolved.state();
            if (!seenEntityRoots.add(rootPos.immutable())) continue;

            var entity = view.getBlockEntity(rootPos);
            if (entity instanceof CarriageTypeSignEntityView sign) {
                scan.carriageTypeTargets.add(rootPos.immutable());
                if (carriageTypeData == null) {
                    carriageTypeData = new CarriageTypeData(
                            stripPlaceholder(sign.getMessage(0, false).getString(), "XXX"),
                            stripPlaceholder(sign.getMessage(1, false).getString(), "XXXXXX"),
                            stripPlaceholder(sign.getMessage(2, false).getString(), "XX"),
                            stripPlaceholder(sign.getMessage(3, false).getString(), "XXX"),
                            stripPlaceholder(sign.getMessage(4, false).getString(), "XXXXXX"),
                            sign.getColor(),
                            false,
                            staticBoard.isTrainPanelBlock(rootState) && staticBoard.trainPanelMirror(rootState));
                }
            } else if (entity instanceof LacqueredBoardEntityView board) {
                scan.lacqueredBoardTargets.add(rootPos.immutable());
                if (lacqueredBoardData == null) {
                    lacqueredBoardData = new LacqueredBoardData(
                            board.getMessage(0).getString(),
                            board.getMessage(1).getString(),
                            board.getMessage(2).getString(),
                            board.getMessage(3).getString(),
                            board.getMessage(4).getString(),
                            board.getMessage(5).getString(),
                            board.getBackGroundColor(),
                            board.getForGroundColor(),
                            board.getBeltForGroundColor(),
                            false,
                            board.getXOffset());
                }
            } else if (entity instanceof CarriageNoSignEntityView noSign) {
                scan.carriageNoTargets.add(rootPos.immutable());
                if (carriageNoData == null) {
                    carriageNoData = new CarriageNoData(
                            noSign.getMessage().getString(),
                            noSign.getColor(),
                            false,
                            noSign.isLeftSide());
                }
            } else if (entity instanceof TrainSpeedSignEntityView speed) {
                scan.trainSpeedTargets.add(rootPos.immutable());
                if (trainSpeedData == null) {
                    trainSpeedData = new TrainSpeedData(
                            speed.getContent().getString(),
                            speed.getColor(),
                            false,
                            speed.getX_offset(),
                            speed.getY_offset(),
                            speed.isX_revert(),
                            speed.isY_revert());
                }
            } else if (entity instanceof CRH2HeadEntityView head) {
                scan.crh2HeadTargets.add(rootPos.immutable());
                if (crh2Number == null) {
                    crh2Number = head.number();
                }
            } else if (entity instanceof SS7DHeadEntityView head) {
                scan.ss7dHeadTargets.add(rootPos.immutable());
                if (!hasSs7dData) {
                    ss7dDigits = head.digits();
                    ss7dBureau = head.bureau();
                    ss7dDepot = head.depot();
                    ss7dDepotVisible = head.depotVisible();
                    ss7dSecondEnd = head.secondEnd();
                    hasSs7dData = true;
                }
            }

            if (entity instanceof VehicleMarkingsView markings
                    && rootState.getBlock() instanceof VehicleMarkingSurfaceView surface
                    && surface.markingRoot(view, rootPos, rootState).equals(rootPos)) {
                if (markings.hasAnyMarkingText()) {
                    scan.modernMarkingTargets.add(rootPos.immutable());
                    if (modernMarkingData == null) {
                        modernMarkingData = readModernMarking(markings, rootState);
                    }
                }
                int slots = Math.min(2, surface.markingSlots(rootState));
                for (int slot = 0; slot < slots; slot++) {
                    var label = markings.panelText(slot);
                    if (label != null && !label.text().isBlank()) {
                        scan.panelTextTargets.add(new TextSlotRef(rootPos.immutable(), slot));
                        if (panelTextData == null) {
                            panelTextData = new PanelTextData(
                                    label.text(), label.size(), label.font(), label.spacing());
                        }
                    }
                }
            }

            // 25G DC600V end face markings
            if (ENDFACE_25G_ID.equals(BuiltInRegistries.BLOCK.getKey(rootState.getBlock()))) {
                scan.endFace25gTargets.add(rootPos.immutable());
            }

            // Electronic carriage number display (may live on CRH2PartEntity OR PassengerPanelEntity)
            if (displayPanel.supports(rootState.getBlock())
                    && rootState.hasProperty(displayMount.property())
                    && displayMount.hasNumber(rootState.getValue(displayMount.property()))) {
                scan.electronicNumberTargets.add(rootPos.immutable());
                if (electronicNumberData == null) {
                    var rootInfo = contraption.getBlocks().get(rootPos);
                    String num = rootInfo == null || rootInfo.nbt() == null
                            ? "" : PassengerCarriageNumber.read(rootInfo.nbt());
                    electronicNumberData = new ElectronicNumberData(num);
                }
            }
        }

        // If no modern panel in the carriage has markings yet, allow editing the specifically clicked modern panel.
        if (scan.modernMarkingTargets.isEmpty() && clickedModernRoot != null
                && seenEntityRoots.contains(clickedModernRoot)
                && view.getBlockEntity(clickedModernRoot) instanceof VehicleMarkingsView clickedMarkings) {
            scan.modernMarkingTargets.add(clickedModernRoot);
            if (modernMarkingData == null) {
                modernMarkingData = readModernMarking(clickedMarkings, view.getBlockState(clickedModernRoot));
            }
        }

        EndFace25gData endFace25gData = EndFace25gData.DEFAULT;
        if (!scan.endFace25gTargets.isEmpty()) {
            List<CompoundTag> efTags = new ArrayList<>(scan.endFace25gTargets.size());
            for (BlockPos efPos : scan.endFace25gTargets) {
                var efInfo = contraption.getBlocks().get(efPos);
                CompoundTag efTag = efInfo != null && efInfo.nbt() != null
                        && efInfo.nbt().contains(Carriage25EndFaceMarkings.NBT_KEY, Tag.TAG_COMPOUND)
                        ? efInfo.nbt().getCompound(Carriage25EndFaceMarkings.NBT_KEY)
                        : new CompoundTag();
                efTags.add(efTag);
            }
            endFace25gData = EndFace25gData.fromMarkingsTags(efTags);
        }

        BogeyData bogeyData = carrier instanceof SnapshotCarriageEntity snapshotEntity
                ? scanSnapshotBogeys(snapshotEntity, clickedPos, scan.bogeyTargets)
                : BogeyData.DEFAULT;

        scan.summary = new iTrainsSummary(
                true,
                false,
                contraption.getBlocks().size(),
                scan.carriageTypeTargets.size(),
                scan.lacqueredBoardTargets.size(),
                scan.carriageNoTargets.size(),
                scan.trainSpeedTargets.size(),
                scan.modernMarkingTargets.size(),
                scan.panelTextTargets.size(),
                scan.electronicNumberTargets.size(),
                scan.crh2HeadTargets.size(),
                scan.ss7dHeadTargets.size(),
                scan.endFace25gTargets.size(),
                scan.mid25zTargets.size(),
                scan.window25zTargets.size(),
                scan.ss7dCarportTargets.size(),
                scan.bogeyTargets.size());

        scan.initialData = new iTrainsData(
                carriageTypeData != null ? carriageTypeData : CarriageTypeData.DEFAULT,
                lacqueredBoardData != null ? lacqueredBoardData : LacqueredBoardData.DEFAULT,
                carriageNoData != null ? carriageNoData : CarriageNoData.DEFAULT,
                trainSpeedData != null ? trainSpeedData : TrainSpeedData.DEFAULT,
                modernMarkingData != null ? modernMarkingData : ModernMarkingData.DEFAULT,
                panelTextData != null ? panelTextData : PanelTextData.DEFAULT,
                electronicNumberData != null ? electronicNumberData : ElectronicNumberData.DEFAULT,
                new HeadNumberData(
                        !scan.crh2HeadTargets.isEmpty(),
                        crh2Number != null ? crh2Number : "",
                        !scan.ss7dHeadTargets.isEmpty(),
                        ss7dDigits,
                        ss7dBureau,
                        ss7dDepot,
                        ss7dDepotVisible,
                        ss7dSecondEnd),
                endFace25gData,
                new AppearanceData(
                        false, mid25zType,
                        false, window25zType,
                        false, ss7dCarportAlt),
                bogeyData);
        return scan;
    }

    private static BogeyData scanSnapshotBogeys(SnapshotCarriageEntity entity, @Nullable BlockPos clickedPos,
            List<BlockPos> outTargets) {
        var contraption = entity.getContraption();
        if (contraption == null) return BogeyData.DEFAULT;
        var resolver = HexieBridges.vehicle().assemblyBogeySupport();
        var floorData = HexieBridges.worldBlock().bogeyFloorData();
        var seen = new LinkedHashSet<BlockPos>();

        if (entity.level() instanceof ServerLevel sl) {
            var snapshot = HexieBridges.vehicle().carriageSnapshotStore().get(sl).find(entity.getUUID()).orElse(null);
            if (snapshot != null) {
                for (BlockPos pos : snapshot.supports()) {
                    var support = resolver.resolve(contraption.getBlocks(), pos);
                    if (support != null && seen.add(support.position().immutable())
                            && outTargets.size() < BogeyData.MAX_BOGEYS) {
                        outTargets.add(support.position().immutable());
                    }
                }
            }
        }
        for (BlockPos pos : ContraptionInteractionTargets.bogeys(contraption)) {
            var support = resolver.resolve(contraption.getBlocks(), pos);
            if (support != null && seen.add(support.position().immutable())
                    && outTargets.size() < BogeyData.MAX_BOGEYS) {
                outTargets.add(support.position().immutable());
            }
        }

        if (outTargets.isEmpty()) return BogeyData.DEFAULT;

        int count = outTargets.size();
        var frame = CarriagePlayerSupport.frame(entity, 1);
        Vec3 worldClicked = clickedPos == null ? null : frame.world(Vec3.atCenterOf(clickedPos));
        List<Vec3> worldPositions = new ArrayList<>(count);
        double avgX = 0.0, avgZ = 0.0;
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        int nearestIdx = -1;
        double bestDist = Double.MAX_VALUE;
        double secondDist = Double.MAX_VALUE;

        for (int i = 0; i < count; i++) {
            Vec3 wp = frame.world(Vec3.atCenterOf(outTargets.get(i)));
            worldPositions.add(wp);
            avgX += wp.x;
            avgZ += wp.z;
            minX = Math.min(minX, wp.x);
            maxX = Math.max(maxX, wp.x);
            minZ = Math.min(minZ, wp.z);
            maxZ = Math.max(maxZ, wp.z);
            if (worldClicked != null) {
                double d = wp.distanceToSqr(worldClicked);
                if (d < bestDist) {
                    secondDist = bestDist;
                    bestDist = d;
                    nearestIdx = i;
                } else if (d < secondDist) {
                    secondDist = d;
                }
            }
        }
        avgX /= count;
        avgZ /= count;
        boolean alongX = (maxX - minX) >= (maxZ - minZ);
        boolean markNearest = worldClicked != null && count >= 2 && nearestIdx >= 0 && (secondDist - bestDist) > 1.0;

        double floorOffset = entity.motion() != null
                ? entity.motion().runtime().definition(entity.getUUID()).floorOffset()
                : entity.couplerAnimation().floorOffset();
        int floorHeight = floorData.heightFromOffset(floorOffset);

        List<BogeyEntryData> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            var support = resolver.resolve(contraption.getBlocks(), outTargets.get(i));
            CompoundTag data = support == null || support.entityData() == null ? new CompoundTag() : support.entityData();
            int longitudinal = floorData.longitudinalFromEntity(data);
            boolean reversed = floorData.reversedFromEntity(data);
            String sideKey = "";
            if (count >= 2) {
                Vec3 wp = worldPositions.get(i);
                if (alongX) {
                    double dx = wp.x - avgX;
                    sideKey = dx < -0.5 ? "west" : (dx > 0.5 ? "east" : "center");
                } else {
                    double dz = wp.z - avgZ;
                    sideKey = dz < -0.5 ? "north" : (dz > 0.5 ? "south" : "center");
                }
            }
            entries.add(new BogeyEntryData(longitudinal, reversed, sideKey, markNearest && i == nearestIdx));
        }
        return new BogeyData(floorHeight, entries);
    }

    private static String stripPlaceholder(String value, String placeholder) {
        return placeholder.equals(value) ? "" : value;
    }

    private static final class ScanResult {
        final List<BlockPos> carriageTypeTargets = new ArrayList<>();
        final List<BlockPos> lacqueredBoardTargets = new ArrayList<>();
        final List<BlockPos> carriageNoTargets = new ArrayList<>();
        final List<BlockPos> trainSpeedTargets = new ArrayList<>();
        final List<BlockPos> modernMarkingTargets = new ArrayList<>();
        final List<TextSlotRef> panelTextTargets = new ArrayList<>();
        final List<BlockPos> electronicNumberTargets = new ArrayList<>();
        final List<BlockPos> crh2HeadTargets = new ArrayList<>();
        final List<BlockPos> ss7dHeadTargets = new ArrayList<>();
        final List<BlockPos> endFace25gTargets = new ArrayList<>();
        final List<BlockPos> mid25zTargets = new ArrayList<>();
        final List<BlockPos> window25zTargets = new ArrayList<>();
        final List<BlockPos> ss7dCarportTargets = new ArrayList<>();
        final List<BlockPos> bogeyTargets = new ArrayList<>();
        iTrainsSummary summary = iTrainsSummary.EMPTY;
        iTrainsData initialData = iTrainsData.DEFAULT;
    }
}
