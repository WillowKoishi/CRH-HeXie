package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.generated.data.RailSchema;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.LongArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read only on the TSC thread. Rail.getSignalColors() constructs a new sorted set on every call. */
@Mixin(value = RailSchema.class, remap = false)
public interface RailColorsAccessor {
    @Accessor("signalColors")
    LongArrayList hexie$signalColors();
}
