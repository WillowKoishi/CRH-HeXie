package willow.train.hexie.world.board;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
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
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;
import willow.train.hexie.core.api.display.PassengerDisplayHost;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.core.board.CarriageBoardCategory;
import willow.train.hexie.core.board.CarriageBoardData;
import willow.train.hexie.core.board.CarriageBoardData.AppearanceData;
import willow.train.hexie.core.board.CarriageBoardData.BogeyData;
import willow.train.hexie.core.board.CarriageBoardData.BogeyEntryData;
import willow.train.hexie.core.board.CarriageBoardData.CarriageNoData;
import willow.train.hexie.core.board.CarriageBoardData.CarriageTypeData;
import willow.train.hexie.core.board.CarriageBoardData.ElectronicNumberData;
import willow.train.hexie.core.board.CarriageBoardData.EndFace25gData;
import willow.train.hexie.core.board.CarriageBoardData.HeadNumberData;
import willow.train.hexie.core.board.CarriageBoardData.LacqueredBoardData;
import willow.train.hexie.core.board.CarriageBoardData.ModernMarkingData;
import willow.train.hexie.core.board.CarriageBoardData.PanelTextData;
import willow.train.hexie.core.board.CarriageBoardData.TrainSpeedData;
import willow.train.hexie.core.board.CarriageBoardSummary;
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
import willow.train.hexie.world.blocks.parts.PartStructures;
import willow.train.hexie.world.blocks.parts.VehicleMarkingSurface;
import willow.train.hexie.world.blocks.parts.VehicleMarkings;
import willow.train.hexie.world.blocks.signs.PanelDisplayMount;
import willow.train.hexie.world.blocks.signs.TrainPanelBlock;

/**
 * Scans a discovered static single carriage for all existing text block entities and
 * brush-toggleable appearance blocks, and applies selected CarriageBoardData categories.
 * Never auto-converts unconverted legacy OrdinaryTrainPanelBlock/UpperPanel/Slab blocks.
 */
public final class CarriageTextApplier {
    private CarriageTextApplier() {}

    private static final ResourceLocation ENDFACE_25G_ID = HexieConstants.asResource("carriage25g_endface_dc600");

    private static final Comparator<BlockPos> BOGEY_ORDER = Comparator
            .<BlockPos>comparingInt(BlockPos::getX)
            .thenComparingInt(BlockPos::getZ)
            .thenComparingInt(BlockPos::getY);

    public record ScanResult(CarriageBoardData initialData, CarriageBoardSummary summary, List<BlockPos> bogeyPositions) {}

    private record TextSlotRef(BlockPos rootPos, int slot) {}

    private record CollectedTargets(
            List<BlockPos> carriageTypes,
            List<BlockPos> lacqueredBoards,
            List<BlockPos> carriageNos,
            List<BlockPos> trainSpeeds,
            List<BlockPos> modernMarkings,
            List<TextSlotRef> panelTextSlots,
            List<BlockPos> electronicNumbers,
            List<BlockPos> crh2Heads,
            List<BlockPos> ss7dHeads,
            List<BlockPos> endFace25gBlocks,
            List<BlockPos> mid25zBlocks,
            List<BlockPos> window25zBlocks,
            List<BlockPos> ss7dCarports,
            List<BlockPos> bogeyPositions) {}

    public static ScanResult scan(ServerLevel level, BlockPos clickedPos, StaticCarriageDiscovery.Result discovered) {
        CollectedTargets targets = collect(level, clickedPos, discovered.blocks());

        CarriageTypeData carriageType = CarriageTypeData.DEFAULT;
        if (!targets.carriageTypes.isEmpty()) {
            BlockPos pos = targets.carriageTypes.getFirst();
            BlockState state = level.getBlockState(pos);
            if (level.getBlockEntity(pos) instanceof CarriageTypeSignEntity sign) {
                carriageType = new CarriageTypeData(
                        stripPlaceholder(sign.getMessage(0, false).getString(), "XXX"),
                        stripPlaceholder(sign.getMessage(1, false).getString(), "XXXXXX"),
                        stripPlaceholder(sign.getMessage(2, false).getString(), "XX"),
                        stripPlaceholder(sign.getMessage(3, false).getString(), "XXX"),
                        stripPlaceholder(sign.getMessage(4, false).getString(), "XXXXXX"),
                        sign.getColor(),
                        false,
                        state.hasProperty(TrainPanelBlock.MIRROR) && state.getValue(TrainPanelBlock.MIRROR));
            }
        }

        LacqueredBoardData lacqueredBoard = LacqueredBoardData.DEFAULT;
        if (!targets.lacqueredBoards.isEmpty()) {
            if (level.getBlockEntity(targets.lacqueredBoards.getFirst()) instanceof LacqueredBoardEntity board) {
                lacqueredBoard = new LacqueredBoardData(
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
        }

        CarriageNoData carriageNo = CarriageNoData.DEFAULT;
        if (!targets.carriageNos.isEmpty()) {
            if (level.getBlockEntity(targets.carriageNos.getFirst()) instanceof CarriageNoSignEntity sign) {
                carriageNo = new CarriageNoData(
                        sign.getMessage().getString(),
                        sign.getColor(),
                        false,
                        sign.isLeftSide());
            }
        }

        TrainSpeedData trainSpeed = TrainSpeedData.DEFAULT;
        if (!targets.trainSpeeds.isEmpty()) {
            if (level.getBlockEntity(targets.trainSpeeds.getFirst()) instanceof TrainSpeedSignEntity sign) {
                trainSpeed = new TrainSpeedData(
                        sign.getContent().getString(),
                        sign.getColor(),
                        false,
                        sign.getX_offset(),
                        sign.getY_offset(),
                        sign.isX_revert(),
                        sign.isY_revert());
            }
        }

        ModernMarkingData modernMarking = ModernMarkingData.DEFAULT;
        if (!targets.modernMarkings.isEmpty()) {
            BlockPos pos = targets.modernMarkings.getFirst();
            BlockState state = level.getBlockState(pos);
            if (level.getBlockEntity(pos) instanceof VehicleMarkings markings) {
                modernMarking = readModernMarking(markings, state);
            }
        }

        PanelTextData panelText = PanelTextData.DEFAULT;
        if (!targets.panelTextSlots.isEmpty()) {
            TextSlotRef ref = targets.panelTextSlots.getFirst();
            if (level.getBlockEntity(ref.rootPos) instanceof VehicleMarkings markings) {
                PanelTextView label = markings.panelText(ref.slot);
                panelText = new PanelTextData(label.text(), label.size(), label.font(), label.spacing());
            }
        }

        ElectronicNumberData electronicNumber = ElectronicNumberData.DEFAULT;
        if (!targets.electronicNumbers.isEmpty()) {
            if (level.getBlockEntity(targets.electronicNumbers.getFirst()) instanceof PassengerDisplayHost host) {
                electronicNumber = new ElectronicNumberData(host.carriageNumber());
            }
        }

        boolean hasCrh2 = !targets.crh2Heads.isEmpty();
        boolean hasSs7d = !targets.ss7dHeads.isEmpty();
        String crh2Num = "";
        if (hasCrh2 && level.getBlockEntity(targets.crh2Heads.getFirst()) instanceof CRH2HeadEntity head) {
            crh2Num = head.number();
        }
        String ss7dDigits = "0001";
        String ss7dBureau = "";
        String ss7dDepot = "";
        boolean ss7dDepotVisible = true;
        boolean ss7dSecondEnd = false;
        if (hasSs7d && level.getBlockEntity(targets.ss7dHeads.getFirst()) instanceof SS7DHeadEntity head) {
            ss7dDigits = head.digits();
            ss7dBureau = head.bureau();
            ss7dDepot = head.depot();
            ss7dDepotVisible = head.depotVisible();
            ss7dSecondEnd = head.secondEnd();
        }
        HeadNumberData headNumber = new HeadNumberData(
                hasCrh2, crh2Num, hasSs7d, ss7dDigits, ss7dBureau, ss7dDepot, ss7dDepotVisible, ss7dSecondEnd);

        EndFace25gData endFace25g = EndFace25gData.DEFAULT;
        if (!targets.endFace25gBlocks.isEmpty()) {
            List<CompoundTag> tags = new ArrayList<>(targets.endFace25gBlocks.size());
            for (BlockPos pos : targets.endFace25gBlocks) {
                if (level.getBlockEntity(pos) instanceof CouplerBlockEntityView coupler) {
                    tags.add(coupler.endFaceMarkings());
                } else {
                    tags.add(new CompoundTag());
                }
            }
            endFace25g = EndFace25gData.fromMarkingsTags(tags);
        }

        boolean hasMid25z = !targets.mid25zBlocks.isEmpty();
        int mid25zType = hasMid25z
                ? level.getBlockState(targets.mid25zBlocks.getFirst()).getValue(MultiType25ZMidBlock.TYPE) : 0;
        boolean hasWindow25z = !targets.window25zBlocks.isEmpty();
        int window25zType = hasWindow25z
                ? level.getBlockState(targets.window25zBlocks.getFirst()).getValue(Window25ZLevel.TYPE) : 0;
        boolean hasSs7dCarport = !targets.ss7dCarports.isEmpty();
        boolean ss7dCarportAlt = hasSs7dCarport
                && level.getBlockState(targets.ss7dCarports.getFirst()).getValue(SS7DSideCarportBlock.ALTERNATE);
        AppearanceData appearance = new AppearanceData(
                false, mid25zType, false, window25zType, false, ss7dCarportAlt);

        BogeyData bogey = scanBogeys(level, clickedPos, targets.bogeyPositions);

        CarriageBoardData data = new CarriageBoardData(
                carriageType, lacqueredBoard, carriageNo, trainSpeed,
                modernMarking, panelText, electronicNumber, headNumber, endFace25g, appearance, bogey);

        CarriageBoardSummary summary = new CarriageBoardSummary(
                false,
                discovered.usedSuperGlue(),
                discovered.blocks().size(),
                targets.carriageTypes.size(),
                targets.lacqueredBoards.size(),
                targets.carriageNos.size(),
                targets.trainSpeeds.size(),
                targets.modernMarkings.size(),
                targets.panelTextSlots.size(),
                targets.electronicNumbers.size(),
                targets.crh2Heads.size(),
                targets.ss7dHeads.size(),
                targets.endFace25gBlocks.size(),
                targets.mid25zBlocks.size(),
                targets.window25zBlocks.size(),
                targets.ss7dCarports.size(),
                targets.bogeyPositions.size());

        return new ScanResult(data, summary, List.copyOf(targets.bogeyPositions));
    }

    public static int apply(ServerLevel level, ServerPlayer player, InteractionHand hand,
            BlockPos clickedPos, Set<BlockPos> carriageBlocks, List<BlockPos> bogeyPositions,
            CarriageBoardData data, int categoryMask) {
        CollectedTargets targets = collect(level, clickedPos, carriageBlocks);
        ItemStack held = player.getItemInHand(hand);
        int updated = 0;

        if (CarriageBoardCategory.CARRIAGE_TYPE.inMask(categoryMask)) {
            CarriageTypeData cfg = data.carriageType();
            String[] messages = cfg.toMessages();
            for (BlockPos pos : targets.carriageTypes) {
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

        if (CarriageBoardCategory.LACQUERED_BOARD.inMask(categoryMask)) {
            LacqueredBoardData cfg = data.lacqueredBoard();
            String[] messages = cfg.toMessages();
            for (BlockPos pos : targets.lacqueredBoards) {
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

        if (CarriageBoardCategory.CARRIAGE_NO.inMask(categoryMask)) {
            CarriageNoData cfg = data.carriageNo();
            for (BlockPos pos : targets.carriageNos) {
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

        if (CarriageBoardCategory.TRAIN_SPEED.inMask(categoryMask)) {
            TrainSpeedData cfg = data.trainSpeed();
            for (BlockPos pos : targets.trainSpeeds) {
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

        if (CarriageBoardCategory.MODERN_MARKING.inMask(categoryMask)) {
            ModernMarkingData cfg = data.modernMarking();
            for (BlockPos pos : targets.modernMarkings) {
                if (!canModify(level, player, pos, held)) continue;
                BlockEntity be = level.getBlockEntity(pos);
                if (be instanceof VehicleMarkings markings) {
                    applyModernMarking(markings, cfg);
                    syncBlockEntity(level, be);
                    updated++;
                }
            }
        }

        if (CarriageBoardCategory.PANEL_TEXT.inMask(categoryMask)) {
            PanelTextData cfg = data.panelText();
            if (!cfg.text().isBlank()) {
                for (TextSlotRef ref : targets.panelTextSlots) {
                    if (!canModify(level, player, ref.rootPos, held)) continue;
                    BlockEntity be = level.getBlockEntity(ref.rootPos);
                    if (be instanceof VehicleMarkings markings) {
                        PanelTextView existing = markings.panelText(ref.slot);
                        if (existing.text().isBlank()) continue;
                        markings.setPanelText(ref.slot, new PanelText(
                                cfg.text(), cfg.fontSize(), existing.x(), existing.y(), cfg.font(), cfg.spacing()));
                        syncBlockEntity(level, be);
                        updated++;
                    }
                }
            }
        }

        if (CarriageBoardCategory.ELECTRONIC_NUMBER.inMask(categoryMask)) {
            String number = data.electronicNumber().carriageNumber();
            if (PassengerCarriageNumber.valid(number)) {
                for (BlockPos pos : targets.electronicNumbers) {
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

        if (CarriageBoardCategory.HEAD_NUMBER.inMask(categoryMask)) {
            HeadNumberData cfg = data.headNumber();
            if (cfg.applyCrh2()) {
                for (BlockPos pos : targets.crh2Heads) {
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
                for (BlockPos pos : targets.ss7dHeads) {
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

        if (CarriageBoardCategory.ENDFACE_25G.inMask(categoryMask)) {
            EndFace25gData cfg = data.endFace25g();
            for (int i = 0; i < targets.endFace25gBlocks.size(); i++) {
                BlockPos pos = targets.endFace25gBlocks.get(i);
                if (!canModify(level, player, pos, held)) continue;
                BlockEntity be = level.getBlockEntity(pos);
                if (be instanceof CouplerBlockEntityView coupler) {
                    coupler.setEndFaceMarkings(cfg.toMarkingsTag(i));
                    syncBlockEntity(level, be);
                    updated++;
                }
            }
        }

        if (CarriageBoardCategory.APPEARANCE.inMask(categoryMask)) {
            AppearanceData cfg = data.appearance();
            if (cfg.applyMid25z()) {
                for (BlockPos pos : targets.mid25zBlocks) {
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
                for (BlockPos pos : targets.window25zBlocks) {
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
                for (BlockPos pos : targets.ss7dCarports) {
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
        }

        if (CarriageBoardCategory.BOGEY.inMask(categoryMask) && !bogeyPositions.isEmpty()) {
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
        }

        return updated;
    }

    private static BogeyData scanBogeys(ServerLevel level, BlockPos clickedPos, List<BlockPos> bogeyPositions) {
        if (bogeyPositions.isEmpty()) return BogeyData.DEFAULT;
        var resolver = HexieBridges.vehicle().assemblyBogeySupport();
        int count = bogeyPositions.size();

        double avgX = 0.0;
        double avgZ = 0.0;
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        int nearestIdx = -1;
        double bestDist = Double.MAX_VALUE;
        double secondDist = Double.MAX_VALUE;

        for (int i = 0; i < count; i++) {
            BlockPos pos = bogeyPositions.get(i);
            avgX += pos.getX();
            avgZ += pos.getZ();
            minX = Math.min(minX, pos.getX());
            maxX = Math.max(maxX, pos.getX());
            minZ = Math.min(minZ, pos.getZ());
            maxZ = Math.max(maxZ, pos.getZ());
            double d = pos.distSqr(clickedPos);
            if (d < bestDist) {
                secondDist = bestDist;
                bestDist = d;
                nearestIdx = i;
            } else if (d < secondDist) {
                secondDist = d;
            }
        }
        avgX /= count;
        avgZ /= count;
        boolean alongX = (maxX - minX) >= (maxZ - minZ);
        boolean markNearest = count >= 2 && nearestIdx >= 0 && (secondDist - bestDist) > 1.0;

        int floorHeight = BogeyData.DEFAULT_HEIGHT;
        boolean heightSet = false;
        List<BogeyEntryData> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            BlockPos pos = bogeyPositions.get(i);
            var support = resolver.resolve(level, pos);
            CompoundTag data = support == null ? new CompoundTag() : support.entityData();
            if (!heightSet) {
                floorHeight = BogeyFloorData.value(data);
                heightSet = true;
            }
            int longitudinal = BogeyFloorData.longitudinalFromEntity(data);
            boolean reversed = BogeyFloorData.reversedFromEntity(data);
            String sideKey = "";
            if (count >= 2) {
                if (alongX) {
                    double dx = pos.getX() - avgX;
                    sideKey = dx < -0.5 ? "west" : (dx > 0.5 ? "east" : "center");
                } else {
                    double dz = pos.getZ() - avgZ;
                    sideKey = dz < -0.5 ? "north" : (dz > 0.5 ? "south" : "center");
                }
            }
            entries.add(new BogeyEntryData(longitudinal, reversed, sideKey, markNearest && i == nearestIdx));
        }
        return new BogeyData(floorHeight, entries);
    }

    private static CollectedTargets collect(ServerLevel level, BlockPos clickedPos, Set<BlockPos> blocks) {
        List<BlockPos> carriageTypes = new ArrayList<>();
        List<BlockPos> lacqueredBoards = new ArrayList<>();
        List<BlockPos> carriageNos = new ArrayList<>();
        List<BlockPos> trainSpeeds = new ArrayList<>();
        List<BlockPos> markedModernPanels = new ArrayList<>();
        List<TextSlotRef> panelTextSlots = new ArrayList<>();
        List<BlockPos> electronicNumbers = new ArrayList<>();
        List<BlockPos> crh2Heads = new ArrayList<>();
        List<BlockPos> ss7dHeads = new ArrayList<>();
        List<BlockPos> endFace25gBlocks = new ArrayList<>();
        List<BlockPos> mid25zBlocks = new ArrayList<>();
        List<BlockPos> window25zBlocks = new ArrayList<>();
        List<BlockPos> ss7dCarports = new ArrayList<>();
        List<BlockPos> bogeyPositions = new ArrayList<>();

        Set<BlockPos> seenRoots = new LinkedHashSet<>();
        Set<BlockPos> seenBogeys = new LinkedHashSet<>();
        var bogeyResolver = HexieBridges.vehicle().assemblyBogeySupport();
        BlockPos clickedModernRoot = resolveModernMarkingRoot(level, clickedPos);

        for (BlockPos rawPos : blocks) {
            if (!level.isLoaded(rawPos)) continue;
            var bogeySupport = bogeyResolver.resolve(level, rawPos);
            if (bogeySupport != null && seenBogeys.add(bogeySupport.position().immutable())
                    && bogeyPositions.size() < BogeyData.MAX_BOGEYS) {
                bogeyPositions.add(bogeySupport.position().immutable());
            }
            BlockState rawState = level.getBlockState(rawPos);
            Block rawBlock = rawState.getBlock();

            if (rawBlock instanceof MultiType25ZMidBlock) {
                mid25zBlocks.add(rawPos.immutable());
            } else if (rawBlock instanceof Window25ZLevel) {
                window25zBlocks.add(rawPos.immutable());
            } else if (rawBlock instanceof SS7DSideCarportBlock) {
                ss7dCarports.add(rawPos.immutable());
            }

            var resolved = PartStructures.resolve(level, rawPos, rawState);
            BlockPos rootPos = resolved != null ? resolved.pos().immutable() : rawPos.immutable();
            if (!seenRoots.add(rootPos)) continue;
            if (!level.isLoaded(rootPos)) continue;

            BlockState rootState = level.getBlockState(rootPos);
            BlockEntity be = level.getBlockEntity(rootPos);
            if (be == null) continue;

            if (be instanceof CarriageTypeSignEntity) {
                carriageTypes.add(rootPos);
            } else if (be instanceof LacqueredBoardEntity) {
                lacqueredBoards.add(rootPos);
            } else if (be instanceof CarriageNoSignEntity) {
                carriageNos.add(rootPos);
            } else if (be instanceof TrainSpeedSignEntity) {
                trainSpeeds.add(rootPos);
            } else if (be instanceof CRH2HeadEntity) {
                crh2Heads.add(rootPos);
            } else if (be instanceof SS7DHeadEntity) {
                ss7dHeads.add(rootPos);
            } else if (be instanceof CouplerBlockEntityView
                    && ENDFACE_25G_ID.equals(BuiltInRegistries.BLOCK.getKey(rootState.getBlock()))) {
                endFace25gBlocks.add(rootPos);
            }

            if (be instanceof VehicleMarkings markings
                    && rootState.getBlock() instanceof VehicleMarkingSurface surface
                    && surface.markingRoot(level, rootPos, rootState).equals(rootPos)) {
                if (hasModernMarkingContent(markings)) {
                    markedModernPanels.add(rootPos);
                }
                int slots = Math.min(2, surface.markingSlots(rootState));
                for (int slot = 0; slot < slots; slot++) {
                    if (!markings.panelText(slot).text().isBlank()) {
                        panelTextSlots.add(new TextSlotRef(rootPos, slot));
                    }
                }
            }

            if (be instanceof PassengerDisplayHost
                    && rootState.hasProperty(PanelDisplayMount.PROPERTY)
                    && PanelDisplayMount.get(rootState).hasNumber()) {
                electronicNumbers.add(rootPos);
            }
        }

        // If no modern panel in the carriage has markings yet, allow editing the specifically clicked modern panel.
        if (markedModernPanels.isEmpty() && clickedModernRoot != null && seenRoots.contains(clickedModernRoot)
                && level.getBlockEntity(clickedModernRoot) instanceof VehicleMarkings) {
            markedModernPanels.add(clickedModernRoot);
        }

        endFace25gBlocks.sort(BOGEY_ORDER);
        bogeyPositions.sort(BOGEY_ORDER);

        return new CollectedTargets(
                carriageTypes, lacqueredBoards, carriageNos, trainSpeeds,
                markedModernPanels, panelTextSlots, electronicNumbers,
                crh2Heads, ss7dHeads, endFace25gBlocks, mid25zBlocks, window25zBlocks, ss7dCarports, bogeyPositions);
    }

    private static BlockPos resolveModernMarkingRoot(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) return null;
        BlockState state = level.getBlockState(pos);
        var resolved = PartStructures.resolve(level, pos, state);
        BlockPos candidate = resolved != null ? resolved.pos() : pos;
        if (!level.isLoaded(candidate)) return null;
        BlockState candidateState = level.getBlockState(candidate);
        if (candidateState.getBlock() instanceof VehicleMarkingSurface surface) {
            return surface.markingRoot(level, candidate, candidateState).immutable();
        }
        return null;
    }

    private static boolean hasModernMarkingContent(VehicleMarkings markings) {
        return markings.hasAnyMarkingText();
    }

    private static ModernMarkingData readModernMarking(VehicleMarkings markings, BlockState state) {
        String[] legacy = markings.fields();
        String n = legacy.length > 0 ? legacy[0] : "";
        String c = legacy.length > 1 ? legacy[1] : "";
        String e = legacy.length > 2 ? legacy[2] : "";
        String[] s25 = markings.series25Fields();
        String t0 = s25.length > 0 ? s25[0] : "";
        String t1 = s25.length > 1 ? s25[1] : "";
        String t2 = s25.length > 2 ? s25[2] : "";
        String t3 = s25.length > 3 ? s25[3] : "";
        String t4 = s25.length > 4 ? s25[4] : "";
        PanelMarkingStyle style = markings.markingStyle();
        int color = markings.markingColor();
        if (!markings.hasAnyMarkingText() && state.getBlock() instanceof VehicleMarkingSurface surface) {
            style = surface.defaultMarkingStyle();
            color = surface.defaultMarkingColor();
        }
        return new ModernMarkingData(
                style == PanelMarkingStyle.SERIES_25,
                t0, t1, t2, t3, t4,
                n, c, e,
                color,
                markings.descriptionLeft());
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

    private static String stripPlaceholder(String value, String placeholder) {
        return placeholder.equals(value) ? "" : value;
    }
}
