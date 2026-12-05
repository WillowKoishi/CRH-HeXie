package willow.train.hexie.render.blockentity.modelworkbench;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import willow.train.hexie.bridge.world.BlockEntityViews.ModelWorkbenchBlockEntityView;
import willow.train.hexie.render.rendererbridge.HexieRendererBridge;

/**
 * Lightweight BlockEntityRenderer hook that hands Model Workbench ("忘了") blocks off to
 * {@link HexieRendererBridge} (GPU MDI + real-time shadows + live editor preview).
 */
public class ModelWorkbenchBlockEntityRenderer implements BlockEntityRenderer<BlockEntity> {
    public ModelWorkbenchBlockEntityRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(BlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        if (be instanceof ModelWorkbenchBlockEntityView view) {
            HexieRendererBridge.handleModelWorkbenchRender(view);
        }
    }

    @Override
    public boolean shouldRenderOffScreen(BlockEntity be) {
        return true;
    }

    @Override
    public AABB getRenderBoundingBox(BlockEntity be) {
        var pos = be.getBlockPos();
        return new AABB(pos.getX() - 16, pos.getY() - 16, pos.getZ() - 16,
                pos.getX() + 17, pos.getY() + 17, pos.getZ() + 17);
    }

    @Override
    public int getViewDistance() {
        return 256;
    }
}
