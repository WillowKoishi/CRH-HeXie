package willow.train.hexie.world.itrains;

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
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.WorldBlockBridge.HexieBogeyBlockView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.world.blocks.carriage.OBJRenderableEndFaceBlock;
import willow.train.hexie.world.blocks.carriage.Train25KTEndFaceBlock;
import willow.train.hexie.world.blocks.coupler.AbstractCouplerBlock;
import willow.train.hexie.world.blocks.coupler.CouplerBlock;
import willow.train.hexie.world.blocks.emu.CRH1EndFaceBlock;
import willow.train.hexie.world.blocks.emu.CRH2EndFaceBlock;
import willow.train.hexie.world.blocks.emu.HeadFloorBlock;
import willow.train.hexie.world.blocks.emu.HeadGeometry;
import willow.train.hexie.world.blocks.misc.MegaphoneBlock;
import willow.train.hexie.world.blocks.parts.PartStructures;
import willow.train.hexie.world.blocks.signs.GroundStationSignBlock;
import willow.train.hexie.world.blocks.slidingdoor.ElectricFenceDoor;
import willow.train.hexie.world.blocks.slidingdoor.ElectricFenceWall;
import willow.train.hexie.world.blocks.structure.AngleBlock22;
import willow.train.hexie.world.blocks.structure.FullWeatheringSteelBlock;
import willow.train.hexie.world.blocks.structure.GreenInsulationFenceBlock;
import willow.train.hexie.world.blocks.structure.IWeatheringSteel;
import willow.train.hexie.world.blocks.structure.PanelBlock2;
import willow.train.hexie.world.blocks.structure.PanelBlock4;
import willow.train.hexie.world.blocks.structure.PanelBlockHalf;
import willow.train.hexie.world.blocks.ticketvendor.TicketVendorBlock;
import willow.train.hexie.world.blocks.turnstile.TurnstileBlock;
import willow.train.hexie.world.blocks.turnstile.TurnstileCRBlock;

/**
 * Discovers the blocks belonging to a single statically-placed carriage:
 * 1. If Create is loaded and the clicked block belongs to a SuperGlue-bonded structure,
 *    delegates to CreatePanelBridge for exact glued-carriage boundaries.
 * 2. Otherwise falls back to a bounded carriage-only BFS that expands multi-block PartStructures
 *    and truncates at couplers, end-face gangway boundaries, tracks, and station/platform blocks.
 */
public final class StaticCarriageDiscovery {
    public static final int MAX_BLOCKS = 4096;
    private static final int MAX_HORIZONTAL_RADIUS = 28;
    private static final int MAX_VERTICAL_RADIUS = 8;

    private StaticCarriageDiscovery() {}

    public record Result(Set<BlockPos> blocks, boolean usedSuperGlue) {
        public static final Result EMPTY = new Result(Set.of(), false);
    }

    public static Result discover(ServerLevel level, BlockPos clickedPos) {
        if (!level.isLoaded(clickedPos)) return Result.EMPTY;
        BlockPos seed = resolveSeed(level, clickedPos);

        if (HexieBridges.modBootstrap().isCreateLoaded()) {
            Set<BlockPos> glued = HexieBridges.createPanel()
                    .discoverStaticSuperGlueCarriage(level, seed, MAX_BLOCKS);
            if (glued != null && !glued.isEmpty()) {
                Set<BlockPos> expanded = new LinkedHashSet<>(glued.size());
                for (BlockPos pos : glued) {
                    if (!level.isLoaded(pos)) continue;
                    expanded.add(pos.immutable());
                    expandPartCells(level, pos, expanded);
                }
                return new Result(Set.copyOf(expanded), true);
            }
        }

        BlockState seedState = level.getBlockState(seed);
        if (!isCarriageStructureBlock(seedState) && !isEndFaceBoundary(seedState)) {
            return Result.EMPTY;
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
                if (nextState.isAir()) continue;
                if (isHardStopBlock(nextState)) continue;

                boolean nextIsEndFace = isEndFaceBoundary(nextState);
                // Prevent bleeding across two adjacent carriages' coupled end faces.
                if (currentIsEndFace && nextIsEndFace) continue;

                if (nextIsEndFace || isCarriageStructureBlock(nextState)) {
                    enqueueWithParts(level, seed, next, visited, queue);
                    if (visited.size() >= MAX_BLOCKS) break;
                }
            }
        }

        return new Result(Set.copyOf(visited), false);
    }

    private static BlockPos resolveSeed(Level level, BlockPos clickedPos) {
        BlockState state = level.getBlockState(clickedPos);
        var root = PartStructures.resolve(level, clickedPos, state);
        if (root != null) return root.pos().immutable();
        BlockPos headOwner = HeadGeometry.owner(level, clickedPos);
        if (headOwner != null) return headOwner.immutable();
        return clickedPos.immutable();
    }

    private static void enqueueWithParts(Level level, BlockPos seed, BlockPos pos,
            Set<BlockPos> visited, ArrayDeque<BlockPos> queue) {
        BlockPos immutable = pos.immutable();
        if (visited.add(immutable)) {
            queue.addLast(immutable);
        }
        BlockState state = level.getBlockState(immutable);
        var root = PartStructures.resolve(level, immutable, state);
        if (root != null) {
            for (BlockPos cell : root.structure().partCells(level, root.pos(), root.state()).keySet()) {
                if (withinBounds(seed, cell) && level.isLoaded(cell)) {
                    BlockPos imm = cell.immutable();
                    if (visited.add(imm)) {
                        queue.addLast(imm);
                    }
                }
            }
        }
        if (state.getBlock() instanceof HeadFloorBlock) {
            BlockPos owner = HeadGeometry.owner(level, immutable);
            if (owner != null && withinBounds(seed, owner) && level.isLoaded(owner)) {
                BlockPos imm = owner.immutable();
                if (visited.add(imm)) {
                    queue.addLast(imm);
                }
            }
        }
    }

    private static void expandPartCells(Level level, BlockPos pos, Set<BlockPos> target) {
        BlockState state = level.getBlockState(pos);
        var root = PartStructures.resolve(level, pos, state);
        if (root != null) {
            for (BlockPos cell : root.structure().partCells(level, root.pos(), root.state()).keySet()) {
                if (level.isLoaded(cell)) target.add(cell.immutable());
            }
        }
        if (state.getBlock() instanceof HeadFloorBlock) {
            BlockPos owner = HeadGeometry.owner(level, pos);
            if (owner != null && level.isLoaded(owner)) target.add(owner.immutable());
        }
    }

    private static boolean withinBounds(BlockPos seed, BlockPos pos) {
        return Math.abs(pos.getX() - seed.getX()) <= MAX_HORIZONTAL_RADIUS
                && Math.abs(pos.getZ() - seed.getZ()) <= MAX_HORIZONTAL_RADIUS
                && Math.abs(pos.getY() - seed.getY()) <= MAX_VERTICAL_RADIUS;
    }

    /** Tracks, pure couplers, and station/platform facilities terminate traversal immediately. */
    public static boolean isHardStopBlock(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof BaseRailBlock) return true;
        if (block instanceof GroundStationSignBlock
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
        // Pure couplers stop traversal; end faces that extend AbstractCouplerBlock are handled as boundary leaves.
        if (block instanceof CouplerBlock && !isEndFaceBoundary(state)) {
            return true;
        }
        if (block instanceof AbstractCouplerBlock && !isEndFaceBoundary(state)) {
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
        Block block = state.getBlock();
        if (block instanceof CRH1EndFaceBlock
                || block instanceof CRH2EndFaceBlock
                || block instanceof Train25KTEndFaceBlock
                || block instanceof OBJRenderableEndFaceBlock) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        return id != null && HexieConstants.MOD_ID.equals(id.getNamespace())
                && (id.getPath().contains("end_face") || id.getPath().contains("endface"));
    }

    private static boolean isBogeyBlock(BlockState state) {
        if (state.getBlock() instanceof HexieBogeyBlockView) return true;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && id.getPath().contains("bogey");
    }

    private static boolean isCarriageStructureBlock(BlockState state) {
        if (state.isAir() || isHardStopBlock(state)) return false;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && HexieConstants.MOD_ID.equals(id.getNamespace());
    }
}
