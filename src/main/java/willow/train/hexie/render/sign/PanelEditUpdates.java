package willow.train.hexie.render.sign;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.compat.CreatePanelBridge.CreatePanelEditTargetContentType;
import willow.train.hexie.bridge.sync.SyncBridge.BatchPanelEditPacketView;
import willow.train.hexie.bridge.sync.SyncBridge.PanelEditPacketView;
import willow.train.hexie.bridge.world.BlockEntityViews.SS7DHeadEntityView;
import willow.train.hexie.bridge.world.WorldBlockBridge;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;
import willow.train.hexie.core.api.display.PassengerDisplayHost;

/** Refresh the live rendered BE and all data used when its contraption render world is rebuilt. */
public final class PanelEditUpdates {
    private PanelEditUpdates() {}

    public static void apply(Level level, PanelEditPacketView packet) {
        if (!level.isClientSide || !(level.getEntity(packet.entityId()) instanceof AbstractContraptionEntity carrier)
                || !carrier.getUUID().equals(packet.entityUuid()) || carrier.getContraption() == null) return;
        applyContentEdit(level, carrier.getContraption(), packet.rootPos(), packet.contentType(),
                packet.slot(), packet.content());
    }

    public static void applyBatch(Level level, BatchPanelEditPacketView packet) {
        if (!level.isClientSide || !(level.getEntity(packet.entityId()) instanceof AbstractContraptionEntity carrier)
                || !carrier.getUUID().equals(packet.entityUuid()) || carrier.getContraption() == null) return;
        var contraption = carrier.getContraption();
        for (var edit : packet.contentEdits()) {
            applyContentEdit(level, contraption, edit.rootPos(), edit.contentType(), edit.slot(), edit.content());
        }
        for (var edit : packet.numberEdits()) {
            applyElectronicNumberEdit(contraption, edit.rootPos(), edit.number());
        }
        boolean structureChanged = false;
        for (var edit : packet.stateEdits()) {
            if (applyAppearanceStateEdit(contraption, edit.pos(), edit.state())) {
                structureChanged = true;
            }
        }
        if (structureChanged) {
            contraption.invalidateClientContraptionStructure();
        }
    }

    private static void applyContentEdit(Level level, Contraption contraption, BlockPos rootPos,
            CreatePanelEditTargetContentType contentType, int slot, CompoundTag content) {
        if (!HexieBridges.createPanel().createPanelEditTarget().updateCapturedContents(contraption, rootPos,
                contentType, slot, content, level.registryAccess())) return;
        var entity = contraption.getBlockEntityClientSide(rootPos);
        if (entity != null) {
            if (contentType == CreatePanelEditTargetContentType.SS7D_NUMBER
                    && entity instanceof SS7DHeadEntityView head) {
                head.updateDigits(content.getString(WorldBlockBridge.SS7DHeadEntityOperations.NUMBER_TAG));
                head.updateDepot(content.getString(WorldBlockBridge.SS7DHeadEntityOperations.BUREAU_TAG),
                        content.getString(WorldBlockBridge.SS7DHeadEntityOperations.DEPOT_TAG),
                        content.getBoolean(WorldBlockBridge.SS7DHeadEntityOperations.DEPOT_VISIBLE_TAG));
                head.updateSecondEnd(content.getBoolean(WorldBlockBridge.SS7DHeadEntityOperations.SECOND_END_TAG));
                head.asBlockEntity().setChanged();
            } else {
                var info = contraption.getBlocks().get(rootPos);
                if (info != null && info.nbt() != null) {
                    entity.loadWithComponents(info.nbt(), level.registryAccess());
                    entity.setChanged();
                }
            }
        }
    }

    private static void applyElectronicNumberEdit(Contraption contraption, BlockPos rootPos, String number) {
        if (!PassengerCarriageNumber.valid(number)) return;
        var root = HexieBridges.partBlock().partStructures().resolve(contraption.getContraptionWorld(), rootPos);
        if (root == null || !root.pos().equals(rootPos)
                || !HexieBridges.signBlock().passengerDisplayPanel().supports(root.state().getBlock())
                || !HexieBridges.signBlock().panelDisplayMount().hasNumber(
                        root.state().getValue(HexieBridges.signBlock().panelDisplayMount().property()))) return;
        HexieBridges.createCarriage().createCarriageNumberTarget().updateCapturedNumber(contraption, rootPos, number);
        if (contraption.getBlockEntityClientSide(rootPos) instanceof PassengerDisplayHost host) {
            host.setCarriageNumber(number);
        }
    }

    private static boolean applyAppearanceStateEdit(Contraption contraption, BlockPos pos, BlockState nextState) {
        var previous = contraption.getBlocks().get(pos);
        if (previous == null || nextState == null || !previous.state().is(nextState.getBlock())) return false;
        var blocks = HexieBridges.worldRegistry().blockInit();
        var staticBoard = HexieBridges.worldRegistry().carriageBoardStatic();
        boolean allowed = previous.state().is(blocks.panel25zOriginalMid())
                || previous.state().is(blocks.window25zLevel())
                || previous.state().is(blocks.ss7dSideCarport())
                || staticBoard.isTrainPanelBlock(previous.state());
        if (!allowed || previous.state().equals(nextState)) return false;
        contraption.getBlocks().put(pos, new StructureBlockInfo(pos, nextState, previous.nbt()));
        var entity = contraption.getBlockEntityClientSide(pos);
        if (entity != null) {
            entity.setBlockState(nextState);
            entity.setChanged();
        }
        return !staticBoard.isTrainPanelBlock(previous.state());
    }
}
