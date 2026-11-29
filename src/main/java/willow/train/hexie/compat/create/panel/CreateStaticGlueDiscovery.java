package willow.train.hexie.compat.create.panel;

import com.simibubi.create.api.contraption.BlockMovementChecks;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.vehicle.VehicleBridge.OwnedBogeyMountView;
import willow.train.hexie.bridge.world.CarriageBlockBridge.HeadFloorBlockView;
import willow.train.hexie.bridge.world.WorldBlockBridge.HexieBogeyBlockView;

/** Discovers the SuperGlue-connected single carriage around a clicked world block without mutating anything. */
public final class CreateStaticGlueDiscovery {
    private CreateStaticGlueDiscovery() {}

    public static @Nullable Set<BlockPos> discover(ServerLevel level, BlockPos seedPos, int maxBlocks) {
        if (level == null || seedPos == null || maxBlocks <= 0 || !level.isLoaded(seedPos)) return null;
        var seedCells = expandSeedCells(level, seedPos);
        var glueCache = new HashSet<SuperGlueEntity>();
        if (!hasTouchingGlue(level, seedCells, glueCache)) return null;

        var visited = new LinkedHashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        for (BlockPos cell : seedCells) {
            if (visited.size() >= maxBlocks) break;
            if (visited.add(cell.immutable())) {
                queue.add(cell.immutable());
            }
        }

        while (!queue.isEmpty() && visited.size() < maxBlocks) {
            BlockPos current = queue.removeFirst();
            for (BlockPos partCell : expandPartCells(level, current)) {
                if (visited.size() >= maxBlocks) break;
                if (visited.add(partCell.immutable())) {
                    queue.add(partCell.immutable());
                }
            }
            for (Direction face : Direction.values()) {
                if (visited.size() >= maxBlocks) break;
                BlockPos neighbor = current.relative(face);
                if (visited.contains(neighbor) || !level.isLoaded(neighbor)) continue;
                var neighborState = level.getBlockState(neighbor);
                if (neighborState.isAir() || !BlockMovementChecks.isMovementAllowed(neighborState, level, neighbor)) {
                    continue;
                }
                if (SuperGlueEntity.isGlued(level, current, face, glueCache)) {
                    BlockPos imm = neighbor.immutable();
                    if (visited.add(imm)) {
                        queue.add(imm);
                    }
                }
            }
        }

        if (visited.size() <= seedCells.size()) return null;
        attachStickyBogeys(level, visited, maxBlocks);
        return visited;
    }

    private static Set<BlockPos> expandSeedCells(ServerLevel level, BlockPos seedPos) {
        var result = new LinkedHashSet<>(expandPartCells(level, seedPos));
        // Create bogeys attach to the carriage body via getStickySurfaces (typically UP) without SuperGlue.
        var support = HexieBridges.vehicle().assemblyBogeySupport().resolve(level, seedPos);
        if (support != null && support.state().getBlock() instanceof AbstractBogeyBlock<?> bogey) {
            result.add(support.position().immutable());
            result.add(support.owner().immutable());
            for (Direction dir : bogey.getStickySurfaces(level, support.position(), support.state())) {
                BlockPos attached = support.position().relative(dir);
                if (level.isLoaded(attached) && !level.getBlockState(attached).isAir()) {
                    result.addAll(expandPartCells(level, attached));
                }
            }
        }
        return result;
    }

    private static void attachStickyBogeys(ServerLevel level, Set<BlockPos> visited, int maxBlocks) {
        List<BlockPos> snapshot = List.copyOf(visited);
        for (BlockPos pos : snapshot) {
            if (visited.size() >= maxBlocks) break;
            for (Direction dir : Direction.values()) {
                BlockPos neighbor = pos.relative(dir);
                if (visited.contains(neighbor) || !level.isLoaded(neighbor)) continue;
                var state = level.getBlockState(neighbor);
                if (!(state.getBlock() instanceof HexieBogeyBlockView
                        || state.getBlock() instanceof HeadFloorBlockView
                        || state.getBlock() instanceof OwnedBogeyMountView)) {
                    continue;
                }
                var support = HexieBridges.vehicle().assemblyBogeySupport().resolve(level, neighbor);
                if (support == null) continue;
                if (support.state().getBlock() instanceof AbstractBogeyBlock<?> bogey
                        && bogey.getStickySurfaces(level, support.position(), support.state()).contains(dir.getOpposite())) {
                    visited.add(support.position().immutable());
                    if (visited.size() < maxBlocks && level.isLoaded(support.owner())) {
                        visited.add(support.owner().immutable());
                    }
                }
            }
        }
    }

    private static Set<BlockPos> expandPartCells(ServerLevel level, BlockPos pos) {
        var resolved = HexieBridges.partBlock().partStructures().resolve(level, pos);
        if (resolved == null) return Set.of(pos.immutable());
        var result = new LinkedHashSet<BlockPos>();
        for (BlockPos cell : resolved.structure().partCells(level, resolved.pos(), resolved.state()).keySet()) {
            if (level.isLoaded(cell)) {
                result.add(cell.immutable());
            }
        }
        if (result.isEmpty()) result.add(pos.immutable());
        return result;
    }

    private static boolean hasTouchingGlue(ServerLevel level, Set<BlockPos> cells, Set<SuperGlueEntity> glueCache) {
        AABB bounds = null;
        for (BlockPos cell : cells) {
            AABB box = new AABB(cell);
            bounds = bounds == null ? box : bounds.minmax(box);
        }
        if (bounds == null) return false;
        var nearby = level.getEntitiesOfClass(SuperGlueEntity.class, bounds.inflate(1.0));
        if (nearby.isEmpty()) return false;
        for (BlockPos cell : cells) {
            for (SuperGlueEntity glue : nearby) {
                if (glue.getBoundingBox().intersects(new AABB(cell))) {
                    glueCache.add(glue);
                    return true;
                }
            }
            for (Direction face : Direction.values()) {
                if (SuperGlueEntity.isGlued(level, cell, face, glueCache)) {
                    return true;
                }
            }
        }
        return false;
    }
}
