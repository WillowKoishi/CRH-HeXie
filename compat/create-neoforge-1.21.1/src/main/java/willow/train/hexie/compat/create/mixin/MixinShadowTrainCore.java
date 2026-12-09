package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TrainMigration;
import java.util.List;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import willow.train.hexie.compat.create.shadow.CreateShadowTrainAccess;

@Mixin(value = Train.class, remap = false)
public abstract class MixinShadowTrainCore implements CreateShadowTrainAccess {
    @Override
    @Invoker("updateNavigationTarget")
    public abstract void hexie$updateNavigationTarget(Level level, double distance);

    @Override
    @Accessor("migratingPoints")
    public abstract List<TrainMigration> hexie$getMigratingPoints();
}
