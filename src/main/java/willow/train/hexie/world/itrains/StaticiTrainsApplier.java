package willow.train.hexie.world.itrains;

import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.HexieBogeyBlockEntityView;
import willow.train.hexie.bridge.world.PartBlockBridge.PanelTextView;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;
import willow.train.hexie.core.api.display.PassengerDisplayHost;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.core.itrains.data.AppearanceData;
import willow.train.hexie.core.itrains.data.BogeyData;
import willow.train.hexie.core.itrains.data.CarriageNoData;
import willow.train.hexie.core.itrains.data.CarriageTypeData;
import willow.train.hexie.core.itrains.data.EndFace25gData;
import willow.train.hexie.core.itrains.data.HeadNumberData;
import willow.train.hexie.core.itrains.data.LacqueredBoardData;
import willow.train.hexie.core.itrains.data.ModernMarkingData;
import willow.train.hexie.core.itrains.data.PanelTextData;
import willow.train.hexie.core.itrains.data.TrainSpeedData;
import willow.train.hexie.world.blockentity.head.CRH2HeadEntity;
import willow.train.hexie.world.blockentity.sign.CarriageNoSignEntity;
import willow.train.hexie.world.blockentity.sign.CarriageTypeSignEntity;
import willow.train.hexie.world.blockentity.sign.LacqueredBoardEntity;
import willow.train.hexie.world.blockentity.sign.TrainSpeedSignEntity;
import willow.train.hexie.world.blocks.bogeys.BogeyFloorData;
import willow.train.hexie.world.blocks.bogeys.StandaloneHexieBogeyBlockEntity;
import willow.train.hexie.world.blocks.carriage.MultiType25ZMidBlock;
import willow.train.hexie.world.blocks.carriage.Window25ZLevel;
import willow.train.hexie.world.blocks.locos.SS7DHeadEntity;
import willow.train.hexie.world.blocks.locos.SS7DSideCarportBlock;
import willow.train.hexie.world.blocks.parts.PanelText;
import willow.train.hexie.world.blocks.parts.VehicleMarkings;
import willow.train.hexie.world.blocks.signs.TrainPanelBlock;

/**
 * Applies selected iTrainsData categories to a discovered static single carriage.
 * Never auto-converts unconverted legacy OrdinaryTrainPanelBlock/UpperPanel/Slab blocks.
 */
public final class StaticiTrainsApplier {
    private StaticiTrainsApplier() {}

    public static int apply(ServerLevel level, ServerPlayer player, InteractionHand hand,
            BlockPos clickedPos, Set<BlockPos> carriageBlocks, List<BlockPos> bogeyPositions,
            iTrainsData data, int categoryMask) {
        StaticiTrainsTargets.Collected targets = StaticiTrainsTargets.collect(level, clickedPos, carriageBlocks);
        ItemStack held = player.getItemInHand(hand);
        int updated = 0;

        updated += applyLegacySigns(level, player, held, targets, data, categoryMask);
        updated += applyModernPanels(level, player, held, targets, data, categoryMask);
        updated += applyHeadsAndEndFace(level, player, held, targets, data, categoryMask);
        updated += applyAppearance(level, player, held, targets, data, categoryMask);
        updated += applyBogeys(level, player, held, bogeyPositions, data, categoryMask);

        return updated;
    }

    private static int applyLegacySigns(ServerLevel level, ServerPlayer player, ItemStack held,
            StaticiTrainsTargets.Collected targets, iTrainsData data, int categoryMask) {
        int updated = 0;

        if (iTrainsCategory.CARRIAGE_TYPE.inMask(categoryMask)) {
            CarriageTypeData cfg = data.carriageType();
            String[] messages = cfg.toMessages();
            for (BlockPos pos : targets.carriageTypes()) {
                if (!canModify(level, player, pos, held)) continue;
                BlockState state = level.getBlockState(pos);
                if (cfg.applyMirror() && state.hasProperty(TrainPanelBlock.MIRROR)
                        && state.getValue(TrainPanelBlock.MIRROR) != cfg.mirror()) {
                    level.setBlock(pos, state.setValue(TrainPanelBlock.MIRROR, cfg.mirror()), Block.UPDATE_ALL);
                }
                if (level.getBlockEntity(pos) instanceof CarriageTypeSignEntity sign) {
                    sign.setMessages(messages);
                    sign.setColor(cfg.color());
                    syncBlockEntity(level, sign);
                    updated++;
                }
            }
        }

        if (iTrainsCategory.LACQUERED_BOARD.inMask(categoryMask)) {
            LacqueredBoardData cfg = data.lacqueredBoard();
            String[] messages = cfg.toMessages();
            for (BlockPos pos : targets.lacqueredBoards()) {
                if (!canModify(level, player, pos, held)) continue;
                if (level.getBlockEntity(pos) instanceof LacqueredBoardEntity board) {
                    board.setMessages(messages);
                    board.setColors(cfg.beltColor(), cfg.textColor(), cfg.pinyinColor());
                    if (cfg.applyXOffset()) {
                        board.setXOffset(cfg.xOffset());
                    }
                    syncBlockEntity(level, board);
                    updated++;
                }
            }
        }

        if (iTrainsCategory.CARRIAGE_NO.inMask(categoryMask)) {
            CarriageNoData cfg = data.carriageNo();
            for (BlockPos pos : targets.carriageNos()) {
                if (!canModify(level, player, pos, held)) continue;
                if (level.getBlockEntity(pos) instanceof CarriageNoSignEntity sign) {
                    sign.setMessage(Component.literal(cfg.message()));
                    sign.setColor(cfg.color());
                    if (cfg.applySide()) {
                        sign.setLeftSide(cfg.leftSide());
                    }
                    syncBlockEntity(level, sign);
                    updated++;
                }
            }
        }

        if (iTrainsCategory.TRAIN_SPEED.inMask(categoryMask)) {
            TrainSpeedData cfg = data.trainSpeed();
            for (BlockPos pos : targets.trainSpeeds()) {
                if (!canModify(level, player, pos, held)) continue;
                if (level.getBlockEntity(pos) instanceof TrainSpeedSignEntity sign) {
                    sign.setContent(Component.literal(cfg.content()));
                    sign.setColor(cfg.color());
                    if (cfg.applyLayout()) {
                        sign.setX_offset(cfg.xOffset());
                        sign.setY_offset(cfg.yOffset());
                        sign.setX_revert(cfg.xRevert());
                        sign.setY_revert(cfg.yRevert());
                    }
                    syncBlockEntity(level, sign);
                    updated++;
                }
            }
        }

        return updated;
    }

    private static int applyModernPanels(ServerLevel level, ServerPlayer player, ItemStack held,
            StaticiTrainsTargets.Collected targets, iTrainsData data, int categoryMask) {
        int updated = 0;

        if (iTrainsCategory.MODERN_MARKING.inMask(categoryMask)) {
            ModernMarkingData cfg = data.modernMarking();
            for (BlockPos pos : targets.modernMarkings()) {
                if (!canModify(level, player, pos, held)) continue;
                BlockEntity be = level.getBlockEntity(pos);
                if (be instanceof VehicleMarkings markings) {
                    applyModernMarking(markings, cfg);
                    syncBlockEntity(level, be);
                    updated++;
                }
            }
        }

        if (iTrainsCategory.PANEL_TEXT.inMask(categoryMask)) {
            PanelTextData cfg = data.panelText();
            if (!cfg.text().isBlank()) {
                for (StaticiTrainsTargets.TextSlotRef ref : targets.panelTextSlots()) {
                    if (!canModify(level, player, ref.rootPos(), held)) continue;
                    BlockEntity be = level.getBlockEntity(ref.rootPos());
                    if (be instanceof VehicleMarkings markings) {
                        PanelTextView existing = markings.panelText(ref.slot());
                        if (existing.text().isBlank()) continue;
                        markings.setPanelText(ref.slot(), new PanelText(
                                cfg.text(), cfg.fontSize(), existing.x(), existing.y(), cfg.font(), cfg.spacing()));
                        syncBlockEntity(level, be);
                        updated++;
                    }
                }
            }
        }

        if (iTrainsCategory.ELECTRONIC_NUMBER.inMask(categoryMask)) {
            String number = data.electronicNumber().carriageNumber();
            if (PassengerCarriageNumber.valid(number)) {
                for (BlockPos pos : targets.electronicNumbers()) {
                    if (!canModify(level, player, pos, held)) continue;
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be instanceof PassengerDisplayHost host) {
                        host.setCarriageNumber(number);
                        syncBlockEntity(level, be);
                        updated++;
                    }
                }
            }
        }

        return updated;
    }

    private static int applyHeadsAndEndFace(ServerLevel level, ServerPlayer player, ItemStack held,
            StaticiTrainsTargets.Collected targets, iTrainsData data, int categoryMask) {
        int updated = 0;

        if (iTrainsCategory.HEAD_NUMBER.inMask(categoryMask)) {
            HeadNumberData cfg = data.headNumber();
            if (cfg.applyCrh2()) {
                for (BlockPos pos : targets.crh2Heads()) {
                    if (!canModify(level, player, pos, held)) continue;
                    if (level.getBlockEntity(pos) instanceof CRH2HeadEntity head) {
                        head.updateNumber(cfg.crh2Number());
                        syncBlockEntity(level, head);
                        updated++;
                    }
                }
            }
            if (cfg.applySs7d() && SS7DHeadEntity.validDigits(cfg.ss7dDigits())
                    && SS7DHeadEntity.validUnit(cfg.ss7dBureau())
                    && SS7DHeadEntity.validUnit(cfg.ss7dDepot())) {
                for (BlockPos pos : targets.ss7dHeads()) {
                    if (!canModify(level, player, pos, held)) continue;
                    if (level.getBlockEntity(pos) instanceof SS7DHeadEntity head) {
                        head.updateDigits(cfg.ss7dDigits());
                        head.updateDepot(cfg.ss7dBureau(), cfg.ss7dDepot(), cfg.ss7dDepotVisible());
                        head.updateSecondEnd(cfg.ss7dSecondEnd());
                        syncBlockEntity(level, head);
                        updated++;
                    }
                }
            }
        }

        if (iTrainsCategory.ENDFACE_25G.inMask(categoryMask)) {
            EndFace25gData cfg = data.endFace25g();
            for (int i = 0; i < targets.endFace25gBlocks().size(); i++) {
                BlockPos pos = targets.endFace25gBlocks().get(i);
                if (!canModify(level, player, pos, held)) continue;
                BlockEntity be = level.getBlockEntity(pos);
                if (be instanceof CouplerBlockEntityView coupler) {
                    coupler.setEndFaceMarkings(cfg.toMarkingsTag(i));
                    syncBlockEntity(level, be);
                    updated++;
                }
            }
        }

        return updated;
    }

    private static int applyAppearance(ServerLevel level, ServerPlayer player, ItemStack held,
            StaticiTrainsTargets.Collected targets, iTrainsData data, int categoryMask) {
        if (!iTrainsCategory.APPEARANCE.inMask(categoryMask)) return 0;
        int updated = 0;
        AppearanceData cfg = data.appearance();

        if (cfg.applyMid25z()) {
            for (BlockPos pos : targets.mid25zBlocks()) {
                if (!canModify(level, player, pos, held)) continue;
                BlockState state = level.getBlockState(pos);
                if (state.getBlock() instanceof MultiType25ZMidBlock) {
                    BlockState next = state.setValue(MultiType25ZMidBlock.TYPE, cfg.mid25zType());
                    if (!next.equals(state)) {
                        level.setBlock(pos, next, Block.UPDATE_ALL);
                    }
                    updated++;
                }
            }
        }
        if (cfg.applyWindow25z()) {
            for (BlockPos pos : targets.window25zBlocks()) {
                if (!canModify(level, player, pos, held)) continue;
                BlockState state = level.getBlockState(pos);
                if (state.getBlock() instanceof Window25ZLevel) {
                    BlockState next = state.setValue(Window25ZLevel.TYPE, cfg.window25zType());
                    if (!next.equals(state)) {
                        level.setBlock(pos, next, Block.UPDATE_ALL);
                    }
                    updated++;
                }
            }
        }
        if (cfg.applySs7dCarport()) {
            for (BlockPos pos : targets.ss7dCarports()) {
                if (!canModify(level, player, pos, held)) continue;
                BlockState state = level.getBlockState(pos);
                if (state.getBlock() instanceof SS7DSideCarportBlock) {
                    BlockState next = state.setValue(SS7DSideCarportBlock.ALTERNATE, cfg.ss7dCarportAlternate());
                    if (!next.equals(state)) {
                        level.setBlock(pos, next, Block.UPDATE_ALL);
                    }
                    updated++;
                }
            }
        }
        return updated;
    }

    private static int applyBogeys(ServerLevel level, ServerPlayer player, ItemStack held,
            List<BlockPos> bogeyPositions, iTrainsData data, int categoryMask) {
        if (!iTrainsCategory.BOGEY.inMask(categoryMask) || bogeyPositions.isEmpty()) return 0;
        int updated = 0;
        BogeyData cfg = data.bogey();
        int targetHeight = cfg.floorHeight();
        var resolver = HexieBridges.vehicle().assemblyBogeySupport();

        for (int i = 0; i < bogeyPositions.size(); i++) {
            BlockPos pos = bogeyPositions.get(i);
            var support = resolver.resolve(level, pos);
            if (support == null) continue;
            if (!canModify(level, player, pos, held) || !canModify(level, player, support.owner(), held)) continue;
            CompoundTag entityData = support.entityData();
            int prevLong = BogeyFloorData.longitudinalFromEntity(entityData);
            boolean prevRev = BogeyFloorData.reversedFromEntity(entityData);
            int targetLong = i < cfg.entries().size() ? cfg.entries().get(i).longitudinal() : prevLong;
            boolean targetRev = i < cfg.entries().size() ? cfg.entries().get(i).reversed() : prevRev;

            BogeyFloorData.write(entityData, targetHeight);
            BogeyFloorData.writeLongitudinal(entityData, targetLong);
            BogeyFloorData.writeReversed(entityData, targetRev);

            BlockEntity owner = level.getBlockEntity(support.owner());
            CompoundTag bogeyTag = entityData.getCompound("BogeyData");
            if (owner instanceof CRH2HeadEntityView head) {
                head.updateBogey(true, bogeyTag);
                updated++;
            } else if (owner instanceof HexieBogeyBlockEntityView bogey) {
                bogey.syncBogeyData(bogeyTag);
                updated++;
            } else if (owner instanceof StandaloneHexieBogeyBlockEntity standalone) {
                standalone.syncBogeyData(bogeyTag);
                updated++;
            }
        }
        return updated;
    }

    private static void applyModernMarking(VehicleMarkings markings, ModernMarkingData cfg) {
        if (cfg.type25zMode()) {
            markings.updateFull(PanelMarkingStyle.SERIES_25, cfg.to25zFields(), cfg.color(), cfg.descriptionLeft());
        } else {
            markings.updateFull(PanelMarkingStyle.EMU_3, cfg.toLegacyFields(), cfg.color(), cfg.descriptionLeft());
        }
    }

    private static boolean canModify(ServerLevel level, ServerPlayer player, BlockPos pos, ItemStack held) {
        return level.isLoaded(pos)
                && level.mayInteract(player, pos)
                && player.mayUseItemAt(pos, Direction.UP, held);
    }

    private static void syncBlockEntity(ServerLevel level, BlockEntity entity) {
        entity.setChanged();
        level.getChunkSource().blockChanged(entity.getBlockPos());
    }
}
