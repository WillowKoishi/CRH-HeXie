package willow.train.hexie.compat.mtr.mixin;

import org.mtr.MTR;
import org.mtr.core.Main;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only accessor to MTR 4.1's active {@link Main} TSC host instance. */
@Mixin(value = MTR.class, remap = false)
public interface MtrMainAccessor {
    @Accessor("main")
    static Main hexie$getMain() {
        throw new AssertionError();
    }
}
