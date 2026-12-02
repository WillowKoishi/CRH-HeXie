package willow.train.hexie.compat.create.itrains;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CarriageNoSignEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CarriageTypeSignEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.LacqueredBoardEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.SS7DHeadEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.TrainSpeedSignEntityView;
import willow.train.hexie.bridge.world.PartBlockBridge.VehicleMarkingSurfaceView;
import willow.train.hexie.bridge.world.PartBlockBridge.VehicleMarkingsView;
import willow.train.hexie.compat.create.interaction.ContraptionInteractionTargets;
import willow.train.hexie.compat.create.motion.SnapshotCarriageEntity;
import willow.train.hexie.compat.create.panel.CreatePanelInteractionTarget;
import willow.train.hexie.compat.create.player.CarriagePlayerSupport;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceMarkings;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.core.itrains.iTrainsCarriage.Role;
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

/**
 * Scans a single assembled Create / Snapshot contraption carriage to collect all
 * editable targets, physical dimensions, initial iTrainsData, and iTrainsSummary.
 */
final class CreateiTrainsScanner {
    private CreateiTrainsScanner() {}

    private static final Comparator<BlockPos> POS_ORDER = Comparator
            .<BlockPos>comparingInt(BlockPos::getY)
            .thenComparingInt(BlockPos::getX)
            .thenComparingInt(BlockPos::getZ);

    record TextSlotRef(BlockPos rootPos, int slot) {}

    static final class ScannedCarriage {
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

        ScannedCarriage(AbstractContraptionEntity carrier, BlockPos anchorLocalPos, Role role, ScanAccumulator acc) {
            this.carrier = carrier;
            this.contraption = carrier.getContraption();
            this.anchorLocalPos = anchorLocalPos.immutable();
            this.role = role;
            this.carriageTypeTargets = List.copyOf(acc.carriageTypeTargets);
            this.lacqueredBoardTargets = List.copyOf(acc.lacqueredBoardTargets);
            this.carriageNoTargets = List.copyOf(acc.carriageNoTargets);
            this.trainSpeedTargets = List.copyOf(acc.trainSpeedTargets);
            this.modernMarkingTargets = List.copyOf(acc.modernMarkingTargets);
            this.panelTextTargets = List.copyOf(acc.panelTextTargets);
            this.electronicNumberTargets = List.copyOf(acc.electronicNumberTargets);
            this.crh2HeadTargets = List.copyOf(acc.crh2HeadTargets);
            this.ss7dHeadTargets = List.copyOf(acc.ss7dHeadTargets);
            this.endFace25gTargets = List.copyOf(acc.endFace25gTargets);
            this.mid25zTargets = List.copyOf(acc.mid25zTargets);
            this.window25zTargets = List.copyOf(acc.window25zTargets);
            this.ss7dCarportTargets = List.copyOf(acc.ss7dCarportTargets);
            this.bogeyTargets = List.copyOf(acc.bogeyTargets);
            this.summary = acc.summary;
            this.initialData = acc.initialData;
        }
    }

    static ScannedCarriage scanCarriage(
            AbstractContraptionEntity carrier, BlockPos anchorLocalPos, Role role, @Nullable BlockPos clickedPos) {
        var contraption = carrier.getContraption();
        var view = new CreatePanelInteractionTarget.CapturedView(carrier);
        var blocks = HexieBridges.worldRegistry().blockInit();
        var staticBoard = HexieBridges.worldRegistry().itrainsStatic();
        var displayPanel = HexieBridges.signBlock().passengerDisplayPanel();
        var displayMount = HexieBridges.signBlock().panelDisplayMount();

        var sortedPositions = new ArrayList<>(contraption.getBlocks().keySet());
        sortedPositions.sort(POS_ORDER);

        int[] dims = measureDimensions(sortedPositions);

        var seenEntityRoots = new HashSet<BlockPos>();
        var acc = new ScanAccumulator();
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

            if (state.is(blocks.panel25zOriginalMid())) {
                acc.mid25zTargets.add(pos.immutable());
                if (!hasMid25z) {
                    int t = staticBoard.mid25zType(state);
                    if (t >= 0) {
                        mid25zType = t;
                        hasMid25z = true;
                    }
                }
            } else if (state.is(blocks.window25zLevel())) {
                acc.window25zTargets.add(pos.immutable());
                if (!hasWindow25z) {
                    int t = staticBoard.window25zType(state);
                    if (t >= 0) {
                        window25zType = t;
                        hasWindow25z = true;
                    }
                }
            } else if (state.is(blocks.ss7dSideCarport())) {
                acc.ss7dCarportTargets.add(pos.immutable());
                if (!hasSs7dCarport && state.hasProperty(BlockStateProperties.OPEN)) {
                    ss7dCarportAlt = state.getValue(BlockStateProperties.OPEN);
                    hasSs7dCarport = true;
                }
            }

            var resolved = HexieBridges.partBlock().partStructures().resolve(view, pos);
            BlockPos rootPos = resolved == null ? pos : resolved.pos();
            BlockState rootState = resolved == null ? state : resolved.state();
            if (!seenEntityRoots.add(rootPos.immutable())) continue;

            var entity = view.getBlockEntity(rootPos);
            if (entity instanceof CarriageTypeSignEntityView sign) {
                acc.carriageTypeTargets.add(rootPos.immutable());
                if (carriageTypeData == null) {
                    carriageTypeData = new CarriageTypeData(
                            iTrainsPresets.stripPlaceholder(sign.getMessage(0, false).getString(), "XXX"),
                            iTrainsPresets.stripPlaceholder(sign.getMessage(1, false).getString(), "XXXXXX"),
                            iTrainsPresets.stripPlaceholder(sign.getMessage(2, false).getString(), "XX"),
                            iTrainsPresets.stripPlaceholder(sign.getMessage(3, false).getString(), "XXX"),
                            iTrainsPresets.stripPlaceholder(sign.getMessage(4, false).getString(), "XXXXXX"),
                            sign.getColor(),
                            false,
                            staticBoard.isTrainPanelBlock(rootState) && staticBoard.trainPanelMirror(rootState));
                }
            } else if (entity instanceof LacqueredBoardEntityView board) {
                acc.lacqueredBoardTargets.add(rootPos.immutable());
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
                acc.carriageNoTargets.add(rootPos.immutable());
                if (carriageNoData == null) {
                    carriageNoData = new CarriageNoData(
                            noSign.getMessage().getString(),
                            noSign.getColor(),
                            false,
                            noSign.isLeftSide());
                }
            } else if (entity instanceof TrainSpeedSignEntityView speed) {
                acc.trainSpeedTargets.add(rootPos.immutable());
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
                acc.crh2HeadTargets.add(rootPos.immutable());
                if (crh2Number == null) {
                    crh2Number = head.number();
                }
            } else if (entity instanceof SS7DHeadEntityView head) {
                acc.ss7dHeadTargets.add(rootPos.immutable());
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
                    acc.modernMarkingTargets.add(rootPos.immutable());
                    if (modernMarkingData == null) {
                        modernMarkingData = readModernMarking(markings, rootState);
                    }
                }
                int slots = Math.min(2, surface.markingSlots(rootState));
                for (int slot = 0; slot < slots; slot++) {
                    var label = markings.panelText(slot);
                    if (label != null && !label.text().isBlank()) {
                        acc.panelTextTargets.add(new TextSlotRef(rootPos.immutable(), slot));
                        if (panelTextData == null) {
                            panelTextData = new PanelTextData(
                                    label.text(), label.size(), label.font(), label.spacing());
                        }
                    }
                }
            }

            if (iTrainsPresets.ENDFACE_25G_ID.equals(BuiltInRegistries.BLOCK.getKey(rootState.getBlock()))) {
                acc.endFace25gTargets.add(rootPos.immutable());
            }

            if (displayPanel.supports(rootState.getBlock())
                    && rootState.hasProperty(displayMount.property())
                    && displayMount.hasNumber(rootState.getValue(displayMount.property()))) {
                acc.electronicNumberTargets.add(rootPos.immutable());
                if (electronicNumberData == null) {
                    var rootInfo = contraption.getBlocks().get(rootPos);
                    String num = rootInfo == null || rootInfo.nbt() == null
                            ? "" : PassengerCarriageNumber.read(rootInfo.nbt());
                    electronicNumberData = new ElectronicNumberData(num);
                }
            }
        }

        if (acc.modernMarkingTargets.isEmpty() && clickedModernRoot != null
                && seenEntityRoots.contains(clickedModernRoot)
                && view.getBlockEntity(clickedModernRoot) instanceof VehicleMarkingsView clickedMarkings) {
            acc.modernMarkingTargets.add(clickedModernRoot);
            if (modernMarkingData == null) {
                modernMarkingData = readModernMarking(clickedMarkings, view.getBlockState(clickedModernRoot));
            }
        }

        EndFace25gData endFace25gData = EndFace25gData.DEFAULT;
        if (!acc.endFace25gTargets.isEmpty()) {
            List<CompoundTag> efTags = new ArrayList<>(acc.endFace25gTargets.size());
            for (BlockPos efPos : acc.endFace25gTargets) {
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
                ? scanSnapshotBogeys(snapshotEntity, clickedPos, acc.bogeyTargets)
                : BogeyData.DEFAULT;

        acc.summary = new iTrainsSummary(
                true,
                false,
                contraption.getBlocks().size(),
                dims[0],
                dims[1],
                dims[2],
                acc.carriageTypeTargets.size(),
                acc.lacqueredBoardTargets.size(),
                acc.carriageNoTargets.size(),
                acc.trainSpeedTargets.size(),
                acc.modernMarkingTargets.size(),
                acc.panelTextTargets.size(),
                acc.electronicNumberTargets.size(),
                acc.crh2HeadTargets.size(),
                acc.ss7dHeadTargets.size(),
                acc.endFace25gTargets.size(),
                acc.mid25zTargets.size(),
                acc.window25zTargets.size(),
                acc.ss7dCarportTargets.size(),
                acc.bogeyTargets.size());

        acc.initialData = new iTrainsData(
                carriageTypeData != null ? carriageTypeData : CarriageTypeData.DEFAULT,
                lacqueredBoardData != null ? lacqueredBoardData : LacqueredBoardData.DEFAULT,
                carriageNoData != null ? carriageNoData : CarriageNoData.DEFAULT,
                trainSpeedData != null ? trainSpeedData : TrainSpeedData.DEFAULT,
                modernMarkingData != null ? modernMarkingData : ModernMarkingData.DEFAULT,
                panelTextData != null ? panelTextData : PanelTextData.DEFAULT,
                electronicNumberData != null ? electronicNumberData : ElectronicNumberData.DEFAULT,
                new HeadNumberData(
                        !acc.crh2HeadTargets.isEmpty(),
                        crh2Number != null ? crh2Number : "",
                        !acc.ss7dHeadTargets.isEmpty(),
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
        return new ScannedCarriage(carrier, anchorLocalPos, role, acc);
    }

    private static int[] measureDimensions(List<BlockPos> positions) {
        if (positions.isEmpty()) return new int[] { 0, 0, 0 };
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos pos : positions) {
            if (pos.getX() < minX) minX = pos.getX();
            if (pos.getX() > maxX) maxX = pos.getX();
            if (pos.getY() < minY) minY = pos.getY();
            if (pos.getY() > maxY) maxY = pos.getY();
            if (pos.getZ() < minZ) minZ = pos.getZ();
            if (pos.getZ() > maxZ) maxZ = pos.getZ();
        }
        int dx = maxX - minX + 1;
        int dy = maxY - minY + 1;
        int dz = maxZ - minZ + 1;
        return new int[] { Math.max(dx, dz), Math.min(dx, dz), dy };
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

    private static final class ScanAccumulator {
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
