package willow.train.hexie.compat.create.interaction;

import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import willow.train.hexie.bridge.world.BlockEntityViews.ModelWorkbenchBlockEntityView;
import willow.train.hexie.core.modelworkbench.ModelWorkbenchConfig;

/**
 * Create contraption MovementBehaviour driving smooth custom keyframed door animations on
 * assembled trains containing Model Workbench ("忘了") blocks.
 */
public final class ModelWorkbenchDoorMovement implements MovementBehaviour {
    private static final String PROGRESS = "WbDoorProgress";

    @Override
    public boolean mustTickWhileDisabled() {
        return true;
    }

    @Override
    public boolean disableBlockEntityRendering() {
        return false;
    }

    @Override
    public void startMoving(MovementContext context) {
        if (!context.data.contains(PROGRESS)) {
            boolean open = context.state.hasProperty(BlockStateProperties.OPEN)
                    && context.state.getValue(BlockStateProperties.OPEN);
            context.data.putFloat(PROGRESS, open ? 1f : 0f);
        }
    }

    @Override
    public void tick(MovementContext context) {
        var info = context.contraption.getBlocks().get(context.localPos);
        if (info == null || !info.state().hasProperty(BlockStateProperties.OPEN)) return;
        boolean open = info.state().getValue(BlockStateProperties.OPEN);
        float prev = context.data.contains(PROGRESS) ? context.data.getFloat(PROGRESS) : (open ? 1f : 0f);

        int duration = 20;
        if (info.nbt() != null) {
            ModelWorkbenchConfig cfg = ModelWorkbenchConfig.readNbt(info.nbt());
            if (!cfg.hasDoorRoots()) return;
            duration = Math.max(2, cfg.doorDurationTicks());
        }
        float step = 1.0f / duration;
        float curr = open ? Math.min(1f, prev + step) : Math.max(0f, prev - step);
        if (curr != prev) {
            context.data.putFloat(PROGRESS, curr);
        }
        if (context.world.isClientSide) {
            if (context.contraption.getBlockEntityClientSide(context.localPos) instanceof ModelWorkbenchBlockEntityView view) {
                view.setCarriageDoorAnimation(open, prev, curr);
            }
        }
        if (open && prev < 1f && curr >= 1f) {
            context.contraption.invalidateColliders();
        }
    }
}
