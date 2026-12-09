package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import willow.train.hexie.compat.create.blocks.AdjustableSignalBlockEntity;
import willow.train.hexie.compat.create.blocks.ThroughSignalBlockEntity;

/** Renders the dynamically rotated housing and emissive lamp for the adjustable semaphore. */
public class AdjustableSignalRenderer extends ThroughSignalRenderer {
    public AdjustableSignalRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    protected float getModelAngle(ThroughSignalBlockEntity signal) {
        if (signal instanceof AdjustableSignalBlockEntity adjustable && adjustable.orientation != null) {
            return adjustable.orientation.getModelAngle();
        }
        return super.getModelAngle(signal);
    }

    @Override
    protected void renderHousing(ThroughSignalBlockEntity signal, PoseStack pose, MultiBufferSource buffer,
                                 int light, int overlay) {
        CachedBuffers.partial(CreateCompatPartialModels.HX_SIGNAL_HOUSING, signal.getBlockState())
                .light(light)
                .renderInto(pose, buffer.getBuffer(RenderType.cutout()));
    }
}
