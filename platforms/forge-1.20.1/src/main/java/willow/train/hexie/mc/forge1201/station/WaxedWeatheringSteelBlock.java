package willow.train.hexie.mc.forge1201.station;

import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.station.weathering.WeatheringSteel;

/** Waxed Weathering Resistant Steel block: frozen against oxidation, unwaxed via axe scrape ({@link WeatheringSteel}). */
public class WaxedWeatheringSteelBlock extends Block {
    private final WeatheringSteel.Stage stage;

    public WaxedWeatheringSteelBlock(WeatheringSteel.Stage stage, BlockBehaviour.Properties properties) {
        super(properties);
        this.stage = stage;
    }

    public WeatheringSteel.Stage stage() { return stage; }

    @Nullable
    @Override
    public BlockState getToolModifiedState(BlockState state, UseOnContext context, ToolAction toolAction, boolean simulate) {
        if (toolAction == ToolActions.AXE_WAX_OFF) {
            return new WeatheringSteel.SteelState(stage, true).scrape()
                    .flatMap(s -> IWeatheringSteel.blockFor(s.stage(), s.waxed()))
                    .map(b -> b.withPropertiesOf(state))
                    .orElse(null);
        }
        return super.getToolModifiedState(state, context, toolAction, simulate);
    }
}
