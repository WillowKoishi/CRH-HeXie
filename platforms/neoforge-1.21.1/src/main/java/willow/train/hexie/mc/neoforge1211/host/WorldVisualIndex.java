package willow.train.hexie.mc.neoforge1211.host;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Collection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/**
 * Reverse dependency index for world visual nodes:
 * maps chunk sections and neighbor block coordinates directly to affected visual node keys
 * so block/BE/neighbor changes invalidate ONLY the exact dependent nodes rather than rescanning chunks.
 */
public final class WorldVisualIndex {
    private final Long2ObjectOpenHashMap<LongOpenHashSet> nodesBySection = new Long2ObjectOpenHashMap<>(256);
    private final Long2ObjectOpenHashMap<LongOpenHashSet> dependentsByBlock = new Long2ObjectOpenHashMap<>(256);
    private final Long2ObjectOpenHashMap<long[]> depsOfNode = new Long2ObjectOpenHashMap<>(256);

    public synchronized void registerNode(long nodeBlockPosLong, Collection<BlockPos> dependencyBlocks) {
        unregisterNode(nodeBlockPosLong);
        long secKey = SectionPos.asLong(
                SectionPos.blockToSectionCoord(BlockPos.getX(nodeBlockPosLong)),
                SectionPos.blockToSectionCoord(BlockPos.getY(nodeBlockPosLong)),
                SectionPos.blockToSectionCoord(BlockPos.getZ(nodeBlockPosLong)));
        nodesBySection.computeIfAbsent(secKey, k -> new LongOpenHashSet(8)).add(nodeBlockPosLong);

        if (dependencyBlocks != null && !dependencyBlocks.isEmpty()) {
            long[] deps = new long[dependencyBlocks.size()];
            int idx = 0;
            for (BlockPos p : dependencyBlocks) {
                long pk = p.asLong();
                deps[idx++] = pk;
                dependentsByBlock.computeIfAbsent(pk, k -> new LongOpenHashSet(4)).add(nodeBlockPosLong);
            }
            depsOfNode.put(nodeBlockPosLong, deps);
        }
    }

    public synchronized void unregisterNode(long nodeBlockPosLong) {
        long secKey = SectionPos.asLong(
                SectionPos.blockToSectionCoord(BlockPos.getX(nodeBlockPosLong)),
                SectionPos.blockToSectionCoord(BlockPos.getY(nodeBlockPosLong)),
                SectionPos.blockToSectionCoord(BlockPos.getZ(nodeBlockPosLong)));
        LongOpenHashSet secSet = nodesBySection.get(secKey);
        if (secSet != null) {
            secSet.remove(nodeBlockPosLong);
            if (secSet.isEmpty()) nodesBySection.remove(secKey);
        }
        long[] prevDeps = depsOfNode.remove(nodeBlockPosLong);
        if (prevDeps != null) {
            for (long dep : prevDeps) {
                LongOpenHashSet depSet = dependentsByBlock.get(dep);
                if (depSet != null) {
                    depSet.remove(nodeBlockPosLong);
                    if (depSet.isEmpty()) dependentsByBlock.remove(dep);
                }
            }
        }
    }

    /** Collects all visual node keys that depend on a changed block position (including itself). */
    public synchronized void collectAffectedByBlock(long blockPosLong, LongOpenHashSet outNodes) {
        outNodes.add(blockPosLong);
        LongOpenHashSet deps = dependentsByBlock.get(blockPosLong);
        if (deps != null) {
            outNodes.addAll(deps);
        }
    }

    public synchronized void collectNodesInSection(int sx, int sy, int sz, LongOpenHashSet outNodes) {
        LongOpenHashSet secSet = nodesBySection.get(SectionPos.asLong(sx, sy, sz));
        if (secSet != null) {
            outNodes.addAll(secSet);
        }
    }

    public synchronized void clear() {
        nodesBySection.clear();
        dependentsByBlock.clear();
        depsOfNode.clear();
    }
}
