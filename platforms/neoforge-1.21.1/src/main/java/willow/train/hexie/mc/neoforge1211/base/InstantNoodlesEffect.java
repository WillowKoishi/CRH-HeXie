package willow.train.hexie.mc.neoforge1211.base;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.NotNull;
import willow.train.hexie.station.facilities.StationFacilities;

/** Native MC 1.21.1 mob effect matching original {@code InstantNoodlesEffect}. */
public class InstantNoodlesEffect extends MobEffect {
    public InstantNoodlesEffect(MobEffectCategory category, int color) {
        super(category, color);
    }

    @Override
    public boolean applyEffectTick(@NotNull LivingEntity livingEntity, int amplifier) {
        super.applyEffectTick(livingEntity, amplifier);
        if (livingEntity instanceof Player player) {
            player.causeFoodExhaustion(StationFacilities.noodleSmellExhaustionDelta(amplifier));
        }
        return true;
    }

    @Override
    public boolean shouldApplyEffectTickThisTick(int duration, int amplifier) {
        return true;
    }
}
