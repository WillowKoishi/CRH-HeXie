package willow.train.hexie.compat.create.client;

import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.render.ContraptionMatrices;
import com.simibubi.create.foundation.virtualWorld.VirtualRenderWorld;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.apache.commons.lang3.tuple.MutablePair;

/** A render-only view. Never remove movement behaviours from Create's simulation or visual setup. */
public final class CarriageRenderActors {
    private CarriageRenderActors() {}

    public interface Source {
        List<MutablePair<StructureBlockInfo, MovementContext>> hexie$renderActors(
                List<MutablePair<StructureBlockInfo, MovementContext>> actors);
    }

    private static final ClassValue<Boolean> HAS_RENDERER = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("renderInContraption", MovementContext.class, VirtualRenderWorld.class,
                        ContraptionMatrices.class, MultiBufferSource.class).getDeclaringClass() != MovementBehaviour.class;
            } catch (ReflectiveOperationException | SecurityException | LinkageError ignored) {
                return true;
            }
        }
    };

    private static final ClassValue<Boolean> HAS_VISUAL = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("createVisual", VisualizationContext.class, VirtualRenderWorld.class,
                        MovementContext.class).getDeclaringClass() != MovementBehaviour.class;
            } catch (ReflectiveOperationException | SecurityException | LinkageError ignored) {
                return true;
            }
        }
    };

    static boolean hasVisual(MovementBehaviour behaviour) {
        return HAS_VISUAL.get(behaviour.getClass());
    }

    static boolean hasRenderer(MovementBehaviour behaviour) {
        return HAS_RENDERER.get(behaviour.getClass());
    }

    public static List<MutablePair<StructureBlockInfo, MovementContext>> select(
            List<MutablePair<StructureBlockInfo, MovementContext>> actors) {
        List<MutablePair<StructureBlockInfo, MovementContext>> draws = null;
        for (int i = 0; i < actors.size(); i++) {
            var actor = actors.get(i);
            var behaviour = MovementBehaviour.REGISTRY.get(actor.getLeft().state());
            if (behaviour == null || hasRenderer(behaviour)) {
                if (draws != null) draws.add(actor);
            } else if (draws == null) {
                draws = new ArrayList<>(i);
                for (int j = 0; j < i; j++) draws.add(actors.get(j));
            }
        }
        return draws == null ? actors : draws.isEmpty() ? List.of() : draws;
    }
}
