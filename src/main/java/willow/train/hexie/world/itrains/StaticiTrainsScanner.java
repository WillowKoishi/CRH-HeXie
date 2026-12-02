package willow.train.hexie.world.itrains;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView;
import willow.train.hexie.bridge.world.PartBlockBridge.PanelTextView;
import willow.train.hexie.core.api.display.PassengerDisplayHost;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.iTrainsSummary;
import willow.train.hexie.core.itrains.data.AppearanceData;
import willow.train.hexie.core.itrains.data.BogeyData;
import willow.train.hexie.core.itrains.data.BogeyEntryData;
import willow.train.hexie.core.itrains.data.CarriageNoData;
import willow.train.hexie.core.itrains.data.CarriageTypeData;
import willow.train.hexie.core.itrains.data.ElectronicNumberData;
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
import willow.train.hexie.world.blocks.carriage.MultiType25ZMidBlock;
import willow.train.hexie.world.blocks.carriage.Window25ZLevel;
import willow.train.hexie.world.blocks.locos.SS7DHeadEntity;
import willow.train.hexie.world.blocks.locos.SS7DSideCarportBlock;
import willow.train.hexie.world.blocks.parts.VehicleMarkingSurface;
import willow.train.hexie.world.blocks.parts.VehicleMarkings;
import willow.train.hexie.world.blocks.signs.TrainPanelBlock;

/** Scans a discovered static single carriage into initial iTrainsData and iTrainsSummary. */
public final class StaticiTrainsScanner {
    private StaticiTrainsScanner() {}

    public record ScanResult(iTrainsData initialData, iTrainsSummary summary, List<BlockPos> bogeyPositions) {}

    public static ScanResult scan(ServerLevel level, BlockPos clickedPos, StaticCarriageDiscovery.Result discovered) {
        StaticiTrainsTargets.Collected targets = StaticiTrainsTargets.collect(level, clickedPos, discovered.blocks());
        StaticiTrainsTargets.Dimensions dims = StaticiTrainsTargets.measureDimensions(discovered.blocks());

        CarriageTypeData carriageType = readCarriageType(level, targets);
        LacqueredBoardData lacqueredBoard = readLacqueredBoard(level, targets);
        CarriageNoData carriageNo = readCarriageNo(level, targets);
        TrainSpeedData trainSpeed = readTrainSpeed(level, targets);
        ModernMarkingData modernMarking = readModernMarkingTarget(level, targets);
        PanelTextData panelText = readPanelText(level, targets);
        ElectronicNumberData electronicNumber = readElectronicNumber(level, targets);
        HeadNumberData headNumber = readHeadNumber(level, targets);
        EndFace25gData endFace25g = readEndFace25g(level, targets);
        AppearanceData appearance = readAppearance(level, targets);
        BogeyData bogey = scanBogeys(level, clickedPos, targets.bogeyPositions());

        iTrainsData data = new iTrainsData(
                carriageType, lacqueredBoard, carriageNo, trainSpeed,
                modernMarking, panelText, electronicNumber, headNumber, endFace25g, appearance, bogey);

        iTrainsSummary summary = new iTrainsSummary(
                false,
                discovered.usedSuperGlue(),
                discovered.blocks().size(),
                dims.length(),
                dims.width(),
                dims.height(),
                targets.carriageTypes().size(),
                targets.lacqueredBoards().size(),
                targets.carriageNos().size(),
                targets.trainSpeeds().size(),
                targets.modernMarkings().size(),
                targets.panelTextSlots().size(),
                targets.electronicNumbers().size(),
                targets.crh2Heads().size(),
                targets.ss7dHeads().size(),
                targets.endFace25gBlocks().size(),
                targets.mid25zBlocks().size(),
                targets.window25zBlocks().size(),
                targets.ss7dCarports().size(),
                targets.bogeyPositions().size());

        return new ScanResult(data, summary, List.copyOf(targets.bogeyPositions()));
    }

    private static CarriageTypeData readCarriageType(ServerLevel level, StaticiTrainsTargets.Collected targets) {
        if (targets.carriageTypes().isEmpty()) return CarriageTypeData.DEFAULT;
        BlockPos pos = targets.carriageTypes().getFirst();
        BlockState state = level.getBlockState(pos);
        if (level.getBlockEntity(pos) instanceof CarriageTypeSignEntity sign) {
            return new CarriageTypeData(
                    iTrainsPresets.stripPlaceholder(sign.getMessage(0, false).getString(), "XXX"),
                    iTrainsPresets.stripPlaceholder(sign.getMessage(1, false).getString(), "XXXXXX"),
                    iTrainsPresets.stripPlaceholder(sign.getMessage(2, false).getString(), "XX"),
                    iTrainsPresets.stripPlaceholder(sign.getMessage(3, false).getString(), "XXX"),
                    iTrainsPresets.stripPlaceholder(sign.getMessage(4, false).getString(), "XXXXXX"),
                    sign.getColor(),
                    false,
                    state.hasProperty(TrainPanelBlock.MIRROR) && state.getValue(TrainPanelBlock.MIRROR));
        }
        return CarriageTypeData.DEFAULT;
    }

    private static LacqueredBoardData readLacqueredBoard(ServerLevel level, StaticiTrainsTargets.Collected targets) {
        if (targets.lacqueredBoards().isEmpty()) return LacqueredBoardData.DEFAULT;
        if (level.getBlockEntity(targets.lacqueredBoards().getFirst()) instanceof LacqueredBoardEntity board) {
            return new LacqueredBoardData(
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
        return LacqueredBoardData.DEFAULT;
    }

    private static CarriageNoData readCarriageNo(ServerLevel level, StaticiTrainsTargets.Collected targets) {
        if (targets.carriageNos().isEmpty()) return CarriageNoData.DEFAULT;
        if (level.getBlockEntity(targets.carriageNos().getFirst()) instanceof CarriageNoSignEntity sign) {
            return new CarriageNoData(
                    sign.getMessage().getString(),
                    sign.getColor(),
                    false,
                    sign.isLeftSide());
        }
        return CarriageNoData.DEFAULT;
    }

    private static TrainSpeedData readTrainSpeed(ServerLevel level, StaticiTrainsTargets.Collected targets) {
        if (targets.trainSpeeds().isEmpty()) return TrainSpeedData.DEFAULT;
        if (level.getBlockEntity(targets.trainSpeeds().getFirst()) instanceof TrainSpeedSignEntity sign) {
            return new TrainSpeedData(
                    sign.getContent().getString(),
                    sign.getColor(),
                    false,
                    sign.getX_offset(),
                    sign.getY_offset(),
                    sign.isX_revert(),
                    sign.isY_revert());
        }
        return TrainSpeedData.DEFAULT;
    }

    private static ModernMarkingData readModernMarkingTarget(ServerLevel level, StaticiTrainsTargets.Collected targets) {
        if (targets.modernMarkings().isEmpty()) return ModernMarkingData.DEFAULT;
        BlockPos pos = targets.modernMarkings().getFirst();
        BlockState state = level.getBlockState(pos);
        if (level.getBlockEntity(pos) instanceof VehicleMarkings markings) {
            return readModernMarking(markings, state);
        }
        return ModernMarkingData.DEFAULT;
    }

    private static PanelTextData readPanelText(ServerLevel level, StaticiTrainsTargets.Collected targets) {
        if (targets.panelTextSlots().isEmpty()) return PanelTextData.DEFAULT;
        StaticiTrainsTargets.TextSlotRef ref = targets.panelTextSlots().getFirst();
        if (level.getBlockEntity(ref.rootPos()) instanceof VehicleMarkings markings) {
            PanelTextView label = markings.panelText(ref.slot());
            return new PanelTextData(label.text(), label.size(), label.font(), label.spacing());
        }
        return PanelTextData.DEFAULT;
    }

    private static ElectronicNumberData readElectronicNumber(ServerLevel level, StaticiTrainsTargets.Collected targets) {
        if (targets.electronicNumbers().isEmpty()) return ElectronicNumberData.DEFAULT;
        if (level.getBlockEntity(targets.electronicNumbers().getFirst()) instanceof PassengerDisplayHost host) {
            return new ElectronicNumberData(host.carriageNumber());
        }
        return ElectronicNumberData.DEFAULT;
    }

    private static HeadNumberData readHeadNumber(ServerLevel level, StaticiTrainsTargets.Collected targets) {
        boolean hasCrh2 = !targets.crh2Heads().isEmpty();
        boolean hasSs7d = !targets.ss7dHeads().isEmpty();
        String crh2Num = "";
        if (hasCrh2 && level.getBlockEntity(targets.crh2Heads().getFirst()) instanceof CRH2HeadEntity head) {
            crh2Num = head.number();
        }
        String ss7dDigits = "0001";
        String ss7dBureau = "";
        String ss7dDepot = "";
        boolean ss7dDepotVisible = true;
        boolean ss7dSecondEnd = false;
        if (hasSs7d && level.getBlockEntity(targets.ss7dHeads().getFirst()) instanceof SS7DHeadEntity head) {
            ss7dDigits = head.digits();
            ss7dBureau = head.bureau();
            ss7dDepot = head.depot();
            ss7dDepotVisible = head.depotVisible();
            ss7dSecondEnd = head.secondEnd();
        }
        return new HeadNumberData(
                hasCrh2, crh2Num, hasSs7d, ss7dDigits, ss7dBureau, ss7dDepot, ss7dDepotVisible, ss7dSecondEnd);
    }

    private static EndFace25gData readEndFace25g(ServerLevel level, StaticiTrainsTargets.Collected targets) {
        if (targets.endFace25gBlocks().isEmpty()) return EndFace25gData.DEFAULT;
        List<CompoundTag> tags = new ArrayList<>(targets.endFace25gBlocks().size());
        for (BlockPos pos : targets.endFace25gBlocks()) {
            if (level.getBlockEntity(pos) instanceof CouplerBlockEntityView coupler) {
                tags.add(coupler.endFaceMarkings());
            } else {
                tags.add(new CompoundTag());
            }
        }
        return EndFace25gData.fromMarkingsTags(tags);
    }

    private static AppearanceData readAppearance(ServerLevel level, StaticiTrainsTargets.Collected targets) {
        boolean hasMid25z = !targets.mid25zBlocks().isEmpty();
        int mid25zType = hasMid25z
                ? level.getBlockState(targets.mid25zBlocks().getFirst()).getValue(MultiType25ZMidBlock.TYPE) : 0;
        boolean hasWindow25z = !targets.window25zBlocks().isEmpty();
        int window25zType = hasWindow25z
                ? level.getBlockState(targets.window25zBlocks().getFirst()).getValue(Window25ZLevel.TYPE) : 0;
        boolean hasSs7dCarport = !targets.ss7dCarports().isEmpty();
        boolean ss7dCarportAlt = hasSs7dCarport
                && level.getBlockState(targets.ss7dCarports().getFirst()).getValue(SS7DSideCarportBlock.ALTERNATE);
        return new AppearanceData(false, mid25zType, false, window25zType, false, ss7dCarportAlt);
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
}
