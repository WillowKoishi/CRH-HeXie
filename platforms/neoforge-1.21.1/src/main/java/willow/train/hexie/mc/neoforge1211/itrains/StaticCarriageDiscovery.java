package willow.train.hexie.mc.neoforge1211.itrains;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.mc.neoforge1211.carbody.OBJRenderableEndFaceBlock;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructure;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.carbody.Train25EndFaceBlock;
import willow.train.hexie.mc.neoforge1211.running.StandaloneBogeyBlock;
import willow.train.hexie.mc.neoforge1211.running.UniversalCouplerBlock;
import willow.train.hexie.mc.neoforge1211.station.AngleBlock22;
import willow.train.hexie.mc.neoforge1211.station.ElectricFenceDoor;
import willow.train.hexie.mc.neoforge1211.station.ElectricFenceWall;
import willow.train.hexie.mc.neoforge1211.station.FullWeatheringSteelBlock;
import willow.train.hexie.mc.neoforge1211.station.GreenInsulationFenceBlock;
import willow.train.hexie.mc.neoforge1211.station.GroundStationSignBlock;
import willow.train.hexie.mc.neoforge1211.station.IWeatheringSteel;
import willow.train.hexie.mc.neoforge1211.station.MegaphoneBlock;
import willow.train.hexie.mc.neoforge1211.station.PanelBlock2;
import willow.train.hexie.mc.neoforge1211.station.PanelBlock4;
import willow.train.hexie.mc.neoforge1211.station.PanelBlockHalf;
import willow.train.hexie.mc.neoforge1211.station.TicketVendorBlock;
import willow.train.hexie.mc.neoforge1211.station.TurnstileBlock;
import willow.train.hexie.mc.neoforge1211.station.TurnstileCRBlock;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Discovers the blocks belonging to a single statically-placed carriage via a bounded
 * carriage-only BFS (max {@value #MAX_BLOCKS} blocks, +/-{@value #MAX_HORIZONTAL_RADIUS}H,
 * +/-{@value #MAX_VERTICAL_RADIUS}V) that expands multi-block {@link PartStructures} and
 * {@code HeadFloor*} -> owner relationships while truncating cleanly at rails, pure couplers,
 * station/platform facilities, downward bogey neighbors, and adjacent carriage end faces.
 */
public final class StaticCarriageDiscovery {
    public static final int MAX_BLOCKS = 4096;
    public static final int MAX_HORIZONTAL_RADIUS = 28;
    public static final int MAX_VERTICAL_RADIUS = 8;

    private StaticCarriageDiscovery() {}

    public record Result(Set<BlockPos> blocks, boolean usedSuperGlue) {
        public static final Result EMPTY = new Result(Set.of(), false);

        public Result {
            blocks = blocks == null || blocks.isEmpty() ? Set.of() : Set.copyOf(blocks);
        }

        public boolean isEmpty() {
            return blocks.isEmpty();
        }
    }

    public static Result discover(Level level, BlockPos clickedPos) {
        if (level == null || clickedPos == null || !level.isLoaded(clickedPos)) {
            return Result.EMPTY;
        }
        BlockPos seed = resolveSeed(level, clickedPos);
        if (!level.isLoaded(seed)) {
            return Result.EMPTY;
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

        return new Result(visited, false);
    }

    /**
     * Resolves {@code clickedPos} to the owning root block of a multi-block {@link PartStructure}
     * or {@code HeadFloor*} layout (CRH2A 45-part, CRH1A 6-part, SS7D 6-part), or returns
     * {@code clickedPos.immutable()} when standalone.
     */
    public static BlockPos resolveSeed(Level level, BlockPos clickedPos) {
        if (level == null || clickedPos == null || !level.isLoaded(clickedPos)) {
            return clickedPos == null ? BlockPos.ZERO : clickedPos.immutable();
        }
        BlockState state = level.getBlockState(clickedPos);
        PartStructures.Root root = PartStructures.resolve(level, clickedPos, state);
        if (root != null) {
            return root.pos().immutable();
        }
        BlockPos headOwner = resolveHeadOwner(level, clickedPos, state);
        if (headOwner != null) {
            return headOwner;
        }
        return clickedPos.immutable();
    }

    private static void enqueueWithParts(Level level, BlockPos seed, BlockPos pos,
            Set<BlockPos> visited, ArrayDeque<BlockPos> queue) {
        BlockPos immutable = pos.immutable();
        if (visited.add(immutable)) {
            queue.addLast(immutable);
        }
        BlockState state = level.getBlockState(immutable);
        PartStructures.Root root = PartStructures.resolve(level, immutable, state);
        if (root != null) {
            enqueuePartRootCells(level, seed, root, visited, queue);
        } else if (isHeadFloorBlock(state)) {
            BlockPos owner = resolveHeadOwner(level, immutable, state);
            if (owner != null && withinBounds(seed, owner) && level.isLoaded(owner)) {
                if (visited.add(owner)) {
                    queue.addLast(owner);
                }
                BlockState ownerState = level.getBlockState(owner);
                PartStructures.Root ownerRoot = PartStructures.resolve(level, owner, ownerState);
                if (ownerRoot != null) {
                    enqueuePartRootCells(level, seed, ownerRoot, visited, queue);
                } else {
                    expandHeadFloorCells(level, seed, owner, ownerState, visited, queue);
                }
            }
        } else if (isHeadOwnerBlock(state)) {
            expandHeadFloorCells(level, seed, immutable, state, visited, queue);
        }
    }

    private static void enqueuePartRootCells(Level level, BlockPos seed, PartStructures.Root root,
            Set<BlockPos> visited, ArrayDeque<BlockPos> queue) {
        BlockPos rootPos = root.pos().immutable();
        if (withinBounds(seed, rootPos) && level.isLoaded(rootPos) && visited.add(rootPos)) {
            queue.addLast(rootPos);
        }
        for (BlockPos cell : root.structure().partCells(level, root.pos(), root.state()).keySet()) {
            if (withinBounds(seed, cell) && level.isLoaded(cell)) {
                BlockPos imm = cell.immutable();
                if (visited.add(imm)) {
                    queue.addLast(imm);
                }
            }
        }
    }

    private static @Nullable BlockPos resolveHeadOwner(Level level, BlockPos pos, BlockState state) {
        if (state == null) return null;
        if (state.getBlock() instanceof PartStructure part && part.isPartMember()) {
            BlockPos candidate = part.partRoot(level, pos, state);
            if (candidate != null && level.isLoaded(candidate) && isHeadOwnerBlock(level.getBlockState(candidate))) {
                return candidate.immutable();
            }
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id == null || !HexieCore.MOD_ID.equals(id.getNamespace())) return null;
        String path = id.getPath();

        if ("crh2a_head_floor".equals(path)) {
            Direction facing = horizontalFacing(state);
            int part = intProperty(state, "part", -1);
            if (facing == null || !HeadLayoutMath.isValidPart45(part)) return null;
            Cell offset = HeadLayoutMath.offset45(part, NeoForgeLevelBlockSpace.toFace(facing));
            BlockPos owner = pos.offset(-offset.x(), -offset.y(), -offset.z());
            if (!level.isLoaded(owner)) return null;
            BlockState ownerState = level.getBlockState(owner);
            if (isHexieBlock(ownerState, "crh2a_head") && horizontalFacing(ownerState) == facing) {
                return owner.immutable();
            }
            return null;
        }
        if ("crh1a_head_floor".equals(path)) {
            Direction facing = horizontalFacing(state);
            int part = intProperty(state, "part", -1);
            if (facing == null || !HeadLayoutMath.isValidPart6(part)) return null;
            Cell offset = HeadLayoutMath.offset6(part, NeoForgeLevelBlockSpace.toFace(facing));
            BlockPos owner = pos.offset(-offset.x(), -offset.y(), -offset.z());
            if (!level.isLoaded(owner)) return null;
            BlockState ownerState = level.getBlockState(owner);
            if (isHexieBlock(ownerState, "crh1a_head") && horizontalFacing(ownerState) == facing) {
                return owner.immutable();
            }
            return null;
        }
        if ("ss7d_head_floor".equals(path)) {
            Direction facing = horizontalFacing(state);
            int part = intProperty(state, "part", -1);
            if (facing == null || !HeadLayoutMath.isValidPart6(part)) return null;
            Cell offset = HeadLayoutMath.offset6(part, NeoForgeLevelBlockSpace.toFace(facing));
            BlockPos owner = pos.offset(-offset.x(), -offset.y(), -offset.z());
            if (!level.isLoaded(owner)) return null;
            BlockState ownerState = level.getBlockState(owner);
            if (isHexieBlock(ownerState, "ss7d_head") && horizontalFacing(ownerState) == facing) {
                return owner.immutable();
            }
            return null;
        }
        return null;
    }

    private static void expandHeadFloorCells(Level level, BlockPos seed, BlockPos owner, BlockState ownerState,
            Set<BlockPos> visited, ArrayDeque<BlockPos> queue) {
        Direction facing = horizontalFacing(ownerState);
        if (facing == null) return;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(ownerState.getBlock());
        if (id == null || !HexieCore.MOD_ID.equals(id.getNamespace())) return;
        String path = id.getPath();
        Face face = NeoForgeLevelBlockSpace.toFace(facing);

        if ("crh2a_head".equals(path)) {
            for (int part = 0; part < HeadLayoutMath.HEAD45_PARTS; part++) {
                if (part == HeadLayoutMath.HEAD45_ROOT_PART) continue;
                Cell off = HeadLayoutMath.offset45(part, face);
                BlockPos cell = owner.offset(off.x(), off.y(), off.z());
                if (!withinBounds(seed, cell) || !level.isLoaded(cell)) continue;
                BlockState cellState = level.getBlockState(cell);
                if (isHexieBlock(cellState, "crh2a_head_floor") && horizontalFacing(cellState) == facing) {
                    BlockPos imm = cell.immutable();
                    if (visited.add(imm)) queue.addLast(imm);
                }
            }
        } else if ("crh1a_head".equals(path)) {
            for (int part = 0; part < HeadLayoutMath.HEAD6_PARTS; part++) {
                if (part == HeadLayoutMath.HEAD6_ROOT_PART) continue;
                Cell off = HeadLayoutMath.offset6(part, face);
                BlockPos cell = owner.offset(off.x(), off.y(), off.z());
                if (!withinBounds(seed, cell) || !level.isLoaded(cell)) continue;
                BlockState cellState = level.getBlockState(cell);
                if (isHexieBlock(cellState, "crh1a_head_floor") && horizontalFacing(cellState) == facing) {
                    BlockPos imm = cell.immutable();
                    if (visited.add(imm)) queue.addLast(imm);
                }
            }
        } else if ("ss7d_head".equals(path)) {
            for (int part = 0; part < HeadLayoutMath.HEAD6_PARTS; part++) {
                if (part == HeadLayoutMath.HEAD6_ROOT_PART) continue;
                Cell off = HeadLayoutMath.offset6(part, face);
                BlockPos cell = owner.offset(off.x(), off.y(), off.z());
                if (!withinBounds(seed, cell) || !level.isLoaded(cell)) continue;
                BlockState cellState = level.getBlockState(cell);
                if (isHexieBlock(cellState, "ss7d_head_floor") && horizontalFacing(cellState) == facing) {
                    BlockPos imm = cell.immutable();
                    if (visited.add(imm)) queue.addLast(imm);
                }
            }
        }
    }

    private static boolean withinBounds(BlockPos seed, BlockPos pos) {
        return Math.abs(pos.getX() - seed.getX()) <= MAX_HORIZONTAL_RADIUS
                && Math.abs(pos.getZ() - seed.getZ()) <= MAX_HORIZONTAL_RADIUS
                && Math.abs(pos.getY() - seed.getY()) <= MAX_VERTICAL_RADIUS;
    }

    /** Tracks, pure couplers, and station/platform facilities terminate traversal immediately. */
    public static boolean isHardStopBlock(BlockState state) {
        if (state == null) return true;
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
        // Pure couplers stop traversal; end faces that also act as couplers are handled as boundary leaves.
        if (block instanceof UniversalCouplerBlock && !isEndFaceBoundary(state)) {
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

    public static boolean isEndFaceBoundary(BlockState state) {
        if (state == null) return false;
        Block block = state.getBlock();
        if (block instanceof Train25EndFaceBlock
                || block instanceof OBJRenderableEndFaceBlock) {
            return true;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        return id != null && HexieCore.MOD_ID.equals(id.getNamespace())
                && (id.getPath().contains("end_face") || id.getPath().contains("endface"));
    }

    private static boolean isBogeyBlock(BlockState state) {
        if (state == null) return false;
        if (state.getBlock() instanceof StandaloneBogeyBlock) return true;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && id.getPath().contains("bogey");
    }

    private static boolean isCarriageStructureBlock(BlockState state) {
        if (state == null || state.isAir() || isHardStopBlock(state)) return false;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && HexieCore.MOD_ID.equals(id.getNamespace());
    }

    private static boolean isHeadFloorBlock(BlockState state) {
        if (state == null) return false;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id == null || !HexieCore.MOD_ID.equals(id.getNamespace())) return false;
        String path = id.getPath();
        return "crh2a_head_floor".equals(path)
                || "crh1a_head_floor".equals(path)
                || "ss7d_head_floor".equals(path);
    }

    private static boolean isHeadOwnerBlock(BlockState state) {
        if (state == null) return false;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id == null || !HexieCore.MOD_ID.equals(id.getNamespace())) return false;
        String path = id.getPath();
        return "crh2a_head".equals(path)
                || "crh1a_head".equals(path)
                || "ss7d_head".equals(path);
    }

    private static boolean isHexieBlock(BlockState state, String expectedPath) {
        if (state == null) return false;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && HexieCore.MOD_ID.equals(id.getNamespace()) && expectedPath.equals(id.getPath());
    }

    private static @Nullable Direction horizontalFacing(BlockState state) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction d = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            return d.getAxis().isHorizontal() ? d : null;
        }
        for (Property<?> prop : state.getProperties()) {
            if ("facing".equals(prop.getName()) && state.getValue(prop) instanceof Direction d
                    && d.getAxis().isHorizontal()) {
                return d;
            }
        }
        return null;
    }

    private static int intProperty(BlockState state, String name, int fallback) {
        for (Property<?> prop : state.getProperties()) {
            if (name.equals(prop.getName()) && state.getValue(prop) instanceof Integer value) {
                return value;
            }
        }
        return fallback;
    }
}
