package willow.train.hexie.compat.create.panel;

import com.simibubi.create.api.contraption.BlockMovementChecks;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;

/** Discovers the SuperGlue-connected single carriage around a clicked world block without mutating anything. */
public final class CreateStaticGlueDiscovery {
    private CreateStaticGlueDiscovery() {}

    public static @Nullable Set<BlockPos> discover(ServerLevel level, BlockPos seedPos, int maxBlocks) {
        if (level == null || seedPos == null || maxBlocks <= 0 || !level.isLoaded(seedPos)) return null;
        var seedCells = expandPartCells(level, seedPos);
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
        return visited;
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
