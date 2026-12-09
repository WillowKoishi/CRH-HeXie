package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.content.trains.entity.TrainMigration;
import java.util.List;
import net.minecraft.world.level.Level;

/** Mixin accessor exposing internal Create {@code Train} hooks for passive shadow trains. */
public interface CreateShadowTrainAccess {
    void hexie$updateNavigationTarget(Level level, double distance);

    List<TrainMigration> hexie$getMigratingPoints();
}
