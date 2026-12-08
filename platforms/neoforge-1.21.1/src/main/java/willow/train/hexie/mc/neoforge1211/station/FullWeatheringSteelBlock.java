package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.station.weathering.WeatheringSteel;

/** Unwaxed 6-stage Weathering Resistant Steel block; random-tick oxidation delegates to {@link WeatheringSteel}, while waxing and scraping use NeoForge data maps. */
public class FullWeatheringSteelBlock extends Block implements IWeatheringSteel {
    private final WeatheringSteel.Stage stage;

    public FullWeatheringSteelBlock(WeatheringSteel.Stage stage, BlockBehaviour.Properties properties) {
        super(properties);
        this.stage = stage;
    }

    @Override
    public void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        this.onRandomTick(state, level, pos, random);
    }

    @Override
    public boolean isRandomlyTicking(BlockState state) {
        return this.stage.isRandomlyTicking();
    }

    @Override
    public WeatheringSteel.Stage getAge() {
        return this.stage;
    }
}
