package willow.train.hexie.compat.create.mixin;

import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(targets = "software.bernie.geckolib.cache.object.GeoBone", remap = false)
public interface MixinGeckoBone {
    @Invoker("isHidden") boolean hexie$hidden();
    @Invoker("getCubes") List<?> hexie$cubes();
}
