package willow.train.hexie.mc.neoforge1211.station;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.station.weathering.WeatheringSteel;

/** 6-stage neighbor-coupled oxidation interface delegating probability math to {@link WeatheringSteel}. */
public interface IChange6OverTimeBlock {
    Optional<BlockState> getNext(BlockState blockState);

    WeatheringSteel.Stage getAge();

    default void onRandomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (random.nextFloat() < WeatheringSteel.RANDOM_TICK_TRIGGER_CHANCE) {
            applyChangeOverTime(state, level, pos, random);
        }
    }

    default void applyChangeOverTime(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        int selfAge = getAge().age();
        int same = 0;
        int older = 0;
        boolean hasYounger = false;

        int r = WeatheringSteel.NEIGHBOR_SEARCH_RADIUS;
        for (BlockPos neighborPos : BlockPos.withinManhattan(pos, r, r, r)) {
            int dist = neighborPos.distManhattan(pos);
            if (dist > WeatheringSteel.NEIGHBOR_MAX_MANHATTAN_DISTANCE) break;
            if (neighborPos.equals(pos)) continue;

            Block block = level.getBlockState(neighborPos).getBlock();
            if (block instanceof IChange6OverTimeBlock other) {
                int otherAge = other.getAge().age();
                if (otherAge < selfAge) {
                    hasYounger = true;
                    break;
                }
                if (otherAge > selfAge) older++;
                else same++;
            }
        }

        float prob = WeatheringSteel.oxidationProbability(getAge(), same, older, hasYounger);
        if (prob > 0.0f && random.nextFloat() < prob) {
            getNext(state).ifPresent(next -> level.setBlockAndUpdate(pos, next));
        }
    }
}
