package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.data.Position;
import org.mtr.core.generated.data.SavedRailBaseSchema;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = SavedRailBaseSchema.class, remap = false)
public interface MtrPlatformAccessor {
    @Accessor("position1") Position hexie$position1();
    @Accessor("position2") Position hexie$position2();
}
