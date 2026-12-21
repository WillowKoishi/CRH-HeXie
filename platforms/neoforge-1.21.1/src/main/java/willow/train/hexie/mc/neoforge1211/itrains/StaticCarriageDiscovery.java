package willow.train.hexie.mc.neoforge1211.itrains;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.mc.neoforge1211.builder.CarriageAssemblyBenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** One assembly bench's inclusive, rotated capture box, fixed for the lifetime of an iTrains session. */
public record StaticCarriageDiscovery(BlockPos benchPos, BlockPos min, BlockPos max) {
    public StaticCarriageDiscovery {
        benchPos = benchPos.immutable();
        min = min.immutable();
        max = max.immutable();
        long dx = (long) max.getX() - min.getX() + 1;
        long dy = (long) max.getY() - min.getY() + 1;
        long dz = (long) max.getZ() - min.getZ() + 1;
        if (dx <= 0 || dy <= 0 || dz <= 0
                || Math.min(dx, dz) > CarriageAssemblyBench.MAX_WIDTH_X
                || Math.max(dx, dz) > CarriageAssemblyBench.MAX_LENGTH_Z
                || dy > CarriageAssemblyBench.MAX_HEIGHT_Y) {
            throw new IllegalArgumentException("Invalid assembly bench bounds");
        }
    }

    public static @Nullable StaticCarriageDiscovery discover(ServerLevel level, BlockPos clickedPos) {
        return CarriageAssemblyBenchBlockEntity.findContainingBench(level, clickedPos)
                .map(StaticCarriageDiscovery::fromBench)
                .filter(area -> area.chunksLoaded(level))
                .orElse(null);
    }

    private static StaticCarriageDiscovery fromBench(CarriageAssemblyBenchBlockEntity entity) {
        var bench = entity.bench();
        return new StaticCarriageDiscovery(entity.getBlockPos(),
                NeoForgeLevelBlockSpace.toBlockPos(bench.boxMin()),
                NeoForgeLevelBlockSpace.toBlockPos(bench.boxMax()));
    }

    /** Check the capture rectangle without requesting missing chunks from the server. */
    private boolean chunksLoaded(ServerLevel level) {
        if (max.getY() < level.getMinBuildHeight() || min.getY() >= level.getMaxBuildHeight()) return false;
        int startX = SectionPos.blockToSectionCoord(min.getX());
        int startZ = SectionPos.blockToSectionCoord(min.getZ());
        int endX = SectionPos.blockToSectionCoord(max.getX());
        int endZ = SectionPos.blockToSectionCoord(max.getZ());
        var chunks = level.getChunkSource();
        for (int x = startX; x <= endX; x++) {
            for (int z = startZ; z <= endZ; z++) if (!chunks.hasChunk(x, z)) return false;
        }
        return true;
    }

    public boolean isCurrent(ServerLevel level) {
        return level.isLoaded(benchPos) && chunksLoaded(level)
                && level.getBlockEntity(benchPos) instanceof CarriageAssemblyBenchBlockEntity entity
                && !entity.isRemoved() && equals(fromBench(entity));
    }

    public boolean contains(BlockPos pos) {
        return pos.getX() >= min.getX() && pos.getX() <= max.getX()
                && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
    }

    public Iterable<BlockPos> positions() {
        return BlockPos.betweenClosed(min, max);
    }
}
