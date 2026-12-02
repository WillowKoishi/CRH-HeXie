package willow.train.hexie.world.itrains;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView;
import willow.train.hexie.core.api.display.PassengerDisplayHost;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.data.BogeyData;
import willow.train.hexie.world.blockentity.head.CRH2HeadEntity;
import willow.train.hexie.world.blockentity.sign.CarriageNoSignEntity;
import willow.train.hexie.world.blockentity.sign.CarriageTypeSignEntity;
import willow.train.hexie.world.blockentity.sign.LacqueredBoardEntity;
import willow.train.hexie.world.blockentity.sign.TrainSpeedSignEntity;
import willow.train.hexie.world.blocks.carriage.MultiType25ZMidBlock;
import willow.train.hexie.world.blocks.carriage.Window25ZLevel;
import willow.train.hexie.world.blocks.locos.SS7DHeadEntity;
import willow.train.hexie.world.blocks.locos.SS7DSideCarportBlock;
import willow.train.hexie.world.blocks.parts.PartStructures;
import willow.train.hexie.world.blocks.parts.VehicleMarkingSurface;
import willow.train.hexie.world.blocks.parts.VehicleMarkings;
import willow.train.hexie.world.blocks.signs.PanelDisplayMount;

/**
 * Classifies discovered static carriage blocks into deduplicated editable target lists
 * and computes physical bounding dimensions (length, width, height in blocks).
 */
final class StaticiTrainsTargets {
    private StaticiTrainsTargets() {}

    static final Comparator<BlockPos> BOGEY_ORDER = Comparator
            .<BlockPos>comparingInt(BlockPos::getX)
            .thenComparingInt(BlockPos::getZ)
            .thenComparingInt(BlockPos::getY);

    record TextSlotRef(BlockPos rootPos, int slot) {}

    record Dimensions(int length, int width, int height) {
        static final Dimensions ZERO = new Dimensions(0, 0, 0);
    }

    record Collected(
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

    static Dimensions measureDimensions(Iterable<BlockPos> positions) {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        boolean any = false;
        for (BlockPos pos : positions) {
            any = true;
            if (pos.getX() < minX) minX = pos.getX();
            if (pos.getX() > maxX) maxX = pos.getX();
            if (pos.getY() < minY) minY = pos.getY();
            if (pos.getY() > maxY) maxY = pos.getY();
            if (pos.getZ() < minZ) minZ = pos.getZ();
            if (pos.getZ() > maxZ) maxZ = pos.getZ();
        }
        if (!any) return Dimensions.ZERO;
        int dx = maxX - minX + 1;
        int dy = maxY - minY + 1;
        int dz = maxZ - minZ + 1;
        return new Dimensions(Math.max(dx, dz), Math.min(dx, dz), dy);
    }

    static Collected collect(ServerLevel level, BlockPos clickedPos, Set<BlockPos> blocks) {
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
                    && iTrainsPresets.ENDFACE_25G_ID.equals(BuiltInRegistries.BLOCK.getKey(rootState.getBlock()))) {
                endFace25gBlocks.add(rootPos);
            }

            if (be instanceof VehicleMarkings markings
                    && rootState.getBlock() instanceof VehicleMarkingSurface surface
                    && surface.markingRoot(level, rootPos, rootState).equals(rootPos)) {
                if (markings.hasAnyMarkingText()) {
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

        // If no modern panel has markings yet, allow editing the specifically clicked modern panel.
        if (markedModernPanels.isEmpty() && clickedModernRoot != null && seenRoots.contains(clickedModernRoot)
                && level.getBlockEntity(clickedModernRoot) instanceof VehicleMarkings) {
            markedModernPanels.add(clickedModernRoot);
        }

        endFace25gBlocks.sort(BOGEY_ORDER);
        bogeyPositions.sort(BOGEY_ORDER);

        return new Collected(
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
}
