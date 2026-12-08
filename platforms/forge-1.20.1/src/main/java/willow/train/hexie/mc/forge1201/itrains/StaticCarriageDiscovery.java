package willow.train.hexie.mc.forge1201.itrains;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.carbody.PartStructures;
import willow.train.hexie.mc.forge1201.station.ElectricFenceDoor;
import willow.train.hexie.mc.forge1201.station.ElectricFenceWall;
import willow.train.hexie.mc.forge1201.station.FullWeatheringSteelBlock;
import willow.train.hexie.mc.forge1201.station.GreenInsulationFenceBlock;
import willow.train.hexie.mc.forge1201.station.GroundStationSignBlock;
import willow.train.hexie.mc.forge1201.station.IWeatheringSteel;
import willow.train.hexie.mc.forge1201.station.MegaphoneBlock;
import willow.train.hexie.mc.forge1201.station.PanelBlock2;
import willow.train.hexie.mc.forge1201.station.PanelBlock4;
import willow.train.hexie.mc.forge1201.station.PanelBlockHalf;
import willow.train.hexie.mc.forge1201.station.TicketVendorBlock;
import willow.train.hexie.mc.forge1201.station.TurnstileBlock;
import willow.train.hexie.mc.forge1201.station.TurnstileCRBlock;
import willow.train.hexie.mc.forge1201.station.AngleBlock22;

/**
 * Pure-V3 bounded static carriage BFS discovery for Z0 {@code iTrains}:
 * expands multi-block {@link PartStructures} and stops cleanly at rails, couplers,
 * station/platform facilities, and adjacent carriage end faces (max 4096 blocks, +/-28H, +/-8V).
 */
public final class StaticCarriageDiscovery {
    public static final int MAX_BLOCKS = 4096;
    private static final int MAX_HORIZONTAL_RADIUS = 28;
    private static final int MAX_VERTICAL_RADIUS = 8;

    private StaticCarriageDiscovery() {}

    public static Set<BlockPos> discover(ServerLevel level, BlockPos clickedPos) {
        if (!level.isLoaded(clickedPos)) return Set.of();
        BlockPos seed = resolveSeed(level, clickedPos);
        BlockState seedState = level.getBlockState(seed);
        if (!isCarriageStructureBlock(seedState) && !isEndFaceBoundary(seedState)) {
            return Set.of();
        }

        Set<BlockPos> visited = new LinkedHashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        enqueueWithParts(level, seed, seed, visited, queue);

        while (!queue.isEmpty() && visited.size() < MAX_BLOCKS) {
            BlockPos current = queue.removeFirst();
            BlockState currentState = level.getBlockState(current);
            boolean currentIsEndFace = isEndFaceBoundary(currentState);
            boolean currentIsBogey = isBogeyBlock(currentState);

            for (Direction dir : Direction.values()) {
                if (currentIsBogey && dir == Direction.DOWN) continue;
                BlockPos next = current.relative(dir);
                if (!withinBounds(seed, next) || !level.isLoaded(next) || visited.contains(next)) continue;

                BlockState nextState = level.getBlockState(next);
                if (nextState.isAir() || isHardStopBlock(nextState)) continue;

                boolean nextIsEndFace = isEndFaceBoundary(nextState);
                if (currentIsEndFace && nextIsEndFace) continue;

                if (nextIsEndFace || isCarriageStructureBlock(nextState)) {
                    enqueueWithParts(level, seed, next, visited, queue);
                    if (visited.size() >= MAX_BLOCKS) break;
                }
            }
        }
        return Set.copyOf(visited);
    }

    private static BlockPos resolveSeed(Level level, BlockPos clickedPos) {
        BlockState state = level.getBlockState(clickedPos);
        var root = PartStructures.resolve(level, clickedPos, state);
        return root != null ? root.pos().immutable() : clickedPos.immutable();
    }

    private static void enqueueWithParts(Level level, BlockPos seed, BlockPos pos,
                                         Set<BlockPos> visited, ArrayDeque<BlockPos> queue) {
        BlockPos imm = pos.immutable();
        if (visited.add(imm)) queue.addLast(imm);
        BlockState state = level.getBlockState(imm);
        var root = PartStructures.resolve(level, imm, state);
        if (root != null) {
            for (BlockPos cell : root.structure().partCells(level, root.pos(), root.state()).keySet()) {
                if (withinBounds(seed, cell) && level.isLoaded(cell)) {
                    BlockPos ci = cell.immutable();
                    if (visited.add(ci)) queue.addLast(ci);
                }
            }
        }
    }

    private static boolean withinBounds(BlockPos seed, BlockPos pos) {
        return Math.abs(pos.getX() - seed.getX()) <= MAX_HORIZONTAL_RADIUS
                && Math.abs(pos.getZ() - seed.getZ()) <= MAX_HORIZONTAL_RADIUS
                && Math.abs(pos.getY() - seed.getY()) <= MAX_VERTICAL_RADIUS;
    }

    public static boolean isHardStopBlock(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof BaseRailBlock
                || block instanceof GroundStationSignBlock
                || block instanceof TicketVendorBlock
                || block instanceof TurnstileBlock
                || block instanceof TurnstileCRBlock
                || block instanceof ElectricFenceDoor
                || block instanceof ElectricFenceWall
                || block instanceof GreenInsulationFenceBlock
                || block instanceof MegaphoneBlock
                || block instanceof PanelBlockHalf
                || block instanceof PanelBlock2
                || block instanceof PanelBlock4
                || block instanceof AngleBlock22
                || block instanceof FullWeatheringSteelBlock
                || block instanceof IWeatheringSteel
                || block instanceof SlabBlock
                || block instanceof StairBlock) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        if (id == null) return true;
        String path = id.getPath();
        if (path.contains("track") || path.contains("rail") || path.contains("semaphore")
                || path.contains("signal") || path.contains("platform") || path.contains("coupler")) {
            return !isEndFaceBoundary(state);
        }
        return false;
    }

    private static boolean isEndFaceBoundary(BlockState state) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && HexieCore.MOD_ID.equals(id.getNamespace())
                && (id.getPath().contains("end_face") || id.getPath().contains("endface"));
    }

    private static boolean isBogeyBlock(BlockState state) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && id.getPath().contains("bogey");
    }

    private static boolean isCarriageStructureBlock(BlockState state) {
        if (state.isAir() || isHardStopBlock(state)) return false;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && HexieCore.MOD_ID.equals(id.getNamespace());
    }
}
