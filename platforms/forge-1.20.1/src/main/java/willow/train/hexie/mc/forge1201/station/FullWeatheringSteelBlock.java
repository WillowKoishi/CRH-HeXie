package willow.train.hexie.mc.forge1201.station;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.station.weathering.WeatheringSteel;

/** Unwaxed 6-stage Weathering Resistant Steel block with random-tick oxidation, honeycomb waxing, and axe scraping. */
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
        return stage.next().isPresent();
    }

    @Override
    public WeatheringSteel.Stage getAge() {
        return this.stage;
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        if (stack.is(Items.HONEYCOMB)) {
            var waxed = new WeatheringSteel.SteelState(stage, false).applyWax()
                    .flatMap(s -> IWeatheringSteel.blockFor(s.stage(), s.waxed()));
            if (waxed.isPresent()) {
                if (!level.isClientSide) {
                    level.setBlock(pos, waxed.get().withPropertiesOf(state), Block.UPDATE_ALL_IMMEDIATE);
                    if (!player.isCreative()) stack.shrink(1);
                }
                level.levelEvent(player, LevelEvent.PARTICLES_AND_SOUND_WAX_ON, pos, 0);
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
        }
        return super.use(state, level, pos, player, hand, hit);
    }

    @Nullable
    @Override
    public BlockState getToolModifiedState(BlockState state, UseOnContext context, ToolAction toolAction, boolean simulate) {
        if (toolAction == ToolActions.AXE_SCRAPE) {
            return new WeatheringSteel.SteelState(stage, false).scrape()
                    .flatMap(s -> IWeatheringSteel.blockFor(s.stage(), s.waxed()))
                    .map(b -> b.withPropertiesOf(state))
                    .orElse(null);
        }
        return super.getToolModifiedState(state, context, toolAction, simulate);
    }
}
