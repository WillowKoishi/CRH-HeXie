package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.client.CarriageParts;

/** Some Create renderers omit their moving geometry if a Flywheel instance is expected.
 * Only ask for CPU geometry inside the synchronous shadow model callback. */
@Mixin(value = VisualizationManager.class, remap = false)
public interface MixinCarriageVisualization {
    @ModifyReturnValue(method = "supportsVisualization", at = @At("RETURN"))
    private static boolean hexie$collectCarriageGeometry(boolean enabled, LevelAccessor level) {
        return CarriageParts.visualization(enabled, level);
    }
}
