package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.data.PathData;
import org.mtr.core.data.Siding;
import org.mtr.core.data.Vehicle;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.LongArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Read only on the owning simulator thread, after Siding.tick has finished generating paths. */
@Mixin(value = Siding.class, remap = false)
public interface MtrSidingAccessor {
    @Accessor("pathSidingToMainRoute") ObjectArrayList<PathData> hexie$outbound();
    @Accessor("pathMainRoute") ObjectArrayList<PathData> hexie$mainRoute();
    @Accessor("pathMainRouteToSiding") ObjectArrayList<PathData> hexie$inbound();
    @Accessor("vehicleIdMap") Long2ObjectOpenHashMap<Vehicle> hexie$vehicles();
    @Accessor("departures") LongArrayList hexie$departures();
    @Invoker("matchDeparture") int hexie$matchDeparture();
    @Invoker("getRepeatInterval") long hexie$getRepeatInterval(long fallback);
}
