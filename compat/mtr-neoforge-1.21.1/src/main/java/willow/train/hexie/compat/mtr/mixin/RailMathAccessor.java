package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.data.RailMath;
import org.mtr.libraries.it.unimi.dsi.fastutil.doubles.DoubleDoubleImmutablePair;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Read the same canonical cant controls RailMath uses without rebuilding them for every sample. */
@Mixin(value = RailMath.class, remap = false)
public interface RailMathAccessor {
    @Invoker("getLength1")
    double hexie$firstPartLength();

    @Invoker("getTiltPointsAndAngles")
    ObjectImmutableList<DoubleDoubleImmutablePair> hexie$tiltPoints(boolean reversed);
}
