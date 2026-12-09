package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.content.contraptions.render.ContraptionEntityRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/**
 * Actor-and-BER-only renderer for {@link ShadowCarriageEntity}.
 *
 * <p>Deliberately extends {@link ContraptionEntityRenderer} (NOT {@code CarriageContraptionEntityRenderer})
 * so Create bogeys are NEVER drawn, while {@code MixinShadowContraptionRenderer} +
 * {@code MixinShadowContraptionVisual} suppress static block meshes so only Create dynamic actors
 * and BlockEntityRenderers (pantographs, PSI/PFI, Blaze Burners, sliding doors, etc.) render on top
 * of V3's exact interpolated carriage pose.</p>
 */
public final class ShadowCarriageEntityRenderer extends ContraptionEntityRenderer<ShadowCarriageEntity> {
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
        super.render(entity, yaw, partialTicks, poseStack, buffer, overlay);
    }
}
