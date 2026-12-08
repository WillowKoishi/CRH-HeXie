package willow.train.hexie.mc.neoforge1211.station;

import java.util.Optional;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.station.weathering.WeatheringSteel;

/** 6-stage Weathering Resistant Steel block contract bridging NeoForge blocks to {@link WeatheringSteel.Stage}. */
public interface IWeatheringSteel extends IChange6OverTimeBlock {
    static Optional<Block> blockFor(WeatheringSteel.Stage stage, boolean waxed) {
        return NeoForgeStationRegistries.weatheringSteelBlock(stage, waxed);
    }

    static Optional<Block> getNext(Block block) {
        if (!(block instanceof IWeatheringSteel ws)) return Optional.empty();
        return ws.getAge().next().flatMap(next -> blockFor(next, false));
    }

    static Optional<Block> getPrevious(Block block) {
        if (!(block instanceof IWeatheringSteel ws)) return Optional.empty();
        return ws.getAge().previous().flatMap(prev -> blockFor(prev, false));
    }

    static Optional<BlockState> getPrevious(BlockState state) {
        return getPrevious(state.getBlock()).map(b -> b.withPropertiesOf(state));
    }

    static Block getFirst(Block block) {
        Block current = block;
        while (true) {
            Optional<Block> prev = getPrevious(current);
            if (prev.isEmpty()) return current;
            current = prev.get();
        }
    }

    static BlockState getFirst(BlockState state) {
        return getFirst(state.getBlock()).withPropertiesOf(state);
    }

    @Override
    default Optional<BlockState> getNext(BlockState state) {
        return getNext(state.getBlock()).map(b -> b.withPropertiesOf(state));
    }
}
