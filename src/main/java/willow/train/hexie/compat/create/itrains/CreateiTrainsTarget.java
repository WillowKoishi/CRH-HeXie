package willow.train.hexie.compat.create.itrains;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.interaction.ToolOpsBridge.iTrainsItemView;
import willow.train.hexie.bridge.ui.MenuBridge.iTrainsSessionView;
import willow.train.hexie.compat.create.itrains.CreateiTrainsScanner.ScannedCarriage;
import willow.train.hexie.compat.create.motion.SnapshotCarriageEntity;
import willow.train.hexie.compat.create.player.CarriagePlayerSupport;
import willow.train.hexie.core.itrains.iTrainsCarriage;
import willow.train.hexie.core.itrains.iTrainsCarriage.Role;
import willow.train.hexie.core.itrains.iTrainsConsistResult;
import willow.train.hexie.core.itrains.iTrainsCouplerEnd;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.core.itrains.iTrainsSummary;

/**
 * Train-wide iTrains session facade for an assembled Create or Snapshot contraption.
 * Delegates consist resolution, scanning, writeback, and reorder/flip orchestration
 * to dedicated collaborators in {@code compat.create.itrains}.
 */
public final class CreateiTrainsTarget implements iTrainsSessionView {
    private static final double REANCHOR_MAX_DIST_SQR = 256.0;

    private final ServerPlayer owner;
    private final InteractionHand hand;
    private final String trainName;
    private AbstractContraptionEntity anchorCarrier;
    private Contraption anchorContraption;
    private BlockPos anchorClickedPos;
    private final List<ScannedCarriage> entries;
    private List<iTrainsCarriage> carriages;
    private final int initialCarriageIndex;
    private final CreateiTrainsConsistController consistController;

    private CreateiTrainsTarget(
            ServerPlayer owner,
            InteractionHand hand,
            String trainName,
            AbstractContraptionEntity anchorCarrier,
            BlockPos anchorClickedPos,
            List<ScannedCarriage> entries,
            int initialCarriageIndex,
            boolean snapshotConsist,
            boolean uiOrderReversed,
            List<UUID> fullConsistUiOrder,
            int windowStart) {
        this.owner = owner;
        this.hand = hand;
        this.trainName = trainName == null ? "" : trainName;
        this.anchorCarrier = anchorCarrier;
        this.anchorContraption = anchorCarrier.getContraption();
        this.anchorClickedPos = anchorClickedPos.immutable();
        this.entries = new ArrayList<>(entries);
        this.initialCarriageIndex = Math.max(0, Math.min(entries.size() - 1, initialCarriageIndex));
        this.consistController = new CreateiTrainsConsistController(
                this, snapshotConsist, uiOrderReversed, fullConsistUiOrder, windowStart);
        this.carriages = this.consistController.buildCarriageSnapshots(this.entries);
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

        List<AbstractContraptionEntity> consistCarriers = new ArrayList<>(
                CreateiTrainsConsistResolver.resolveTrainCarriers(carrier));
        if (!consistCarriers.contains(carrier)) {
            consistCarriers = new ArrayList<>(List.of(carrier));
        }
        boolean reversed = false;
        if (consistCarriers.size() >= 2) {
            boolean firstLead = CreateiTrainsConsistResolver.detectCarriageRole(consistCarriers.getFirst()).isLeadCapable();
            boolean lastLead = CreateiTrainsConsistResolver.detectCarriageRole(consistCarriers.getLast()).isLeadCapable();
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

        boolean isSnapshotConsist = CreateiTrainsConsistResolver.isCompleteSnapshotConsist(consistCarriers, fullOrder);
        String trainName = CreateiTrainsConsistResolver.resolveTrainName(carrier);

        List<ScannedCarriage> entries = new ArrayList<>(consistCarriers.size());
        for (int i = 0; i < consistCarriers.size(); i++) {
            AbstractContraptionEntity member = consistCarriers.get(i);
            boolean isClicked = (i == clickedIndex);
            BlockPos memberClicked = isClicked ? clickedPos : null;
            BlockPos anchorLocal = isClicked ? clickedPos : CreateiTrainsConsistResolver.representativeLocalPos(member);
            Role role = CreateiTrainsConsistResolver.detectCarriageRole(member);
            entries.add(CreateiTrainsScanner.scanCarriage(member, anchorLocal, role, memberClicked));
        }

        var target = new CreateiTrainsTarget(
                player, hand, trainName, carrier, clickedPos, entries, clickedIndex,
                isSnapshotConsist, reversed, fullOrder, windowStart);
        return HexieBridges.menu().itrainsMenu().open(player, hand, target);
    }

    AbstractContraptionEntity anchorCarrier() {
        return anchorCarrier;
    }

    List<ScannedCarriage> entries() {
        return entries;
    }

    void refreshSnapshots() {
        this.carriages = consistController.buildCarriageSnapshots(entries);
    }

    void reanchorIfNeeded(Player player) {
        if (!anchorCarrier.isRemoved()
                && anchorCarrier.getContraption() == anchorContraption
                && anchorCarrier.canInteractWithBlock(player, anchorClickedPos, 4)) {
            return;
        }
        ScannedCarriage nearest = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (ScannedCarriage entry : entries) {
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

    boolean isTargetCarriageValid(ServerPlayer player, ScannedCarriage entry) {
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

    private static boolean canInteractWorldAt(Player player, AbstractContraptionEntity carrier, BlockPos localPos) {
        Vec3 pos = carrier instanceof SnapshotCarriageEntity snapshot
                ? CarriagePlayerSupport.frame(snapshot, 1).world(Vec3.atCenterOf(localPos))
                : carrier.toGlobalVector(Vec3.atCenterOf(localPos), 1);
        return carrier.level().mayInteract(player, BlockPos.containing(pos));
    }

    @Override
    public String trainName() {
        return trainName;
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
        return consistController.supportsConsistEdit();
    }

    @Override
    public boolean trainStopped() {
        return consistController.trainStopped();
    }

    @Override
    public boolean hasBoundaryBeforeFirst() {
        return consistController.hasBoundaryBeforeFirst();
    }

    @Override
    public iTrainsCouplerEnd boundaryBeforeFirst() {
        return consistController.boundaryBeforeFirst();
    }

    @Override
    public boolean hasBoundaryAfterLast() {
        return consistController.hasBoundaryAfterLast(entries.size());
    }

    @Override
    public iTrainsCouplerEnd boundaryAfterLast() {
        return consistController.boundaryAfterLast(entries.size());
    }

    @Override
    public iTrainsConsistResult reorderCarriage(ServerPlayer player, int fromIndex, int toIndex) {
        return consistController.reorderCarriage(player, entries, fromIndex, toIndex);
    }

    @Override
    public iTrainsConsistResult flipCarriage180(ServerPlayer player, int carriageIndex) {
        return consistController.flipCarriage180(player, entries, carriageIndex);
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
        if (consistController.isSnapshotConsist()) {
            for (ScannedCarriage entry : entries) {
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

    @Override
    public int apply(ServerPlayer player, int carriageIndex, iTrainsData rawData, int categoryMask) {
        if (!stillValid(player) || rawData == null
                || carriageIndex < 0 || carriageIndex >= entries.size()) {
            return -1;
        }
        ScannedCarriage entry = entries.get(carriageIndex);
        if (!isTargetCarriageValid(player, entry)) {
            return -1;
        }
        return CreateiTrainsApplier.applyToEntry(player, entry, rawData, categoryMask);
    }
}
