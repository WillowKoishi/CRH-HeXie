package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.render.ContraptionEntityRenderer;
import com.simibubi.create.content.contraptions.render.ContraptionVisual;
import com.simibubi.create.foundation.virtualWorld.VirtualRenderWorld;
import dev.engine_room.flywheel.api.visual.EntityVisual;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.apache.commons.lang3.tuple.MutablePair;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/** Name tags and any unsupported render passes. Create's controls and simulation stay live. */
public final class ShadowCarriageEntityRenderer extends ContraptionEntityRenderer<ShadowCarriageEntity> {
    private static final Map<ShadowCarriageEntity, Set<Object>> visualOnly = new ConcurrentHashMap<>();

    // The server replaces this entity when its managed block set changes. An empty
    // shadow has no Create geometry, actors or block entities to light or animate.
    private static boolean emptyShadow(ShadowCarriageEntity entity) {
        var contraption = entity.getContraption();
        return contraption != null && contraption.getBlocks().isEmpty() && contraption.getActors().isEmpty();
    }

    public static EntityVisual<ShadowCarriageEntity> createVisual(
            VisualizationContext context, ShadowCarriageEntity entity, float partialTick) {
        // CarriageParts runs the children against its own instancer before V3 presentation.
        // Do not also register the same models with Flywheel's world backend.
        return visualOnly.containsKey(entity)
                ? new CustomVisual(context, entity, partialTick) : new EmptyVisual();
    }

    // An addon may implement a custom vertex shader without providing a BER or an actor
    // callback. Keep just that visual on the native backend if its format is unknown.
    static void keepCustomVisual(ShadowCarriageEntity entity, Object source) {
        if (visualOnly.computeIfAbsent(entity, ignored -> ConcurrentHashMap.newKeySet()).add(source))
            refreshVisual(entity);
    }

    static void forgetCustomVisuals(ShadowCarriageEntity entity) {
        if (visualOnly.remove(entity) != null && !entity.isRemoved()) refreshVisual(entity);
    }

    private static void refreshVisual(ShadowCarriageEntity entity) {
        var manager = VisualizationManager.get(entity.level());
        if (manager == null) return;
        manager.entities().queueRemove(entity);
        manager.entities().queueAdd(entity);
    }

    private static final class CustomVisual extends ContraptionVisual<ShadowCarriageEntity> {
        CustomVisual(VisualizationContext context, ShadowCarriageEntity entity, float pt) {
            super(context, entity, pt);
        }

        @Override
        protected <T extends BlockEntity> void setupVisualizer(T be, float pt) {
            var selected = visualOnly.get(entity);
            if (selected != null && selected.contains(be)) super.setupVisualizer(be, pt);
        }

        @Override
        protected void setupActor(MutablePair<StructureBlockInfo, MovementContext> actor, VirtualRenderWorld world) {
            var selected = visualOnly.get(entity);
            if (selected != null && actor.getRight() != null && selected.contains(actor.getRight()))
                super.setupActor(actor, world);
        }
    }

    private static final class EmptyVisual implements EntityVisual<ShadowCarriageEntity> {
        @Override public void update(float partialTick) {}
        @Override public void delete() {}
    }

    public ShadowCarriageEntityRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public boolean shouldRender(
            ShadowCarriageEntity entity, Frustum frustum, double camX, double camY, double camZ) {
        if (entity == null || entity.getContraption() == null) {
            return false;
        }
        return entity.hexieCarriageId().isPresent()
                && (entity.hasCustomName() || (!emptyShadow(entity) && CarriageParts.needsNativePass(entity)))
                && super.shouldRender(entity, frustum, camX, camY, camZ);
    }

    @Override
    public void render(
            ShadowCarriageEntity entity,
            float yaw,
            float partialTicks,
            PoseStack poseStack,
            MultiBufferSource buffer,
            int overlay) {
        if (entity == null || entity.getContraption() == null || entity.hexieCarriageId().isEmpty()) {
            return;
        }
        CarriageParts.enterNative(entity);
        try {
            super.render(entity, yaw, partialTicks, poseStack, buffer, overlay);
        } finally {
            CarriageParts.leave();
        }
    }
}
