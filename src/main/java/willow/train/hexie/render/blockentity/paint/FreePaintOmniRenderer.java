package willow.train.hexie.render.blockentity.paint;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintOmniBlockEntityView;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintOmniGeometry;
import willow.train.hexie.render.item.FreePaintOmniItemRenderer;
import willow.train.hexie.render.rendererbridge.HexieRendererBridge;

/**
 * Discovery & frame-0 fallback BlockEntityRenderer for {@code free_paint_omni} (随心涂·万象方块).
 * Primary rendering flows through {@link HexieRendererBridge#handleFreePaintOmniRender} into the
 * dedicated {@code paint:} baked texture cache & standard-block compiler pipeline.
 */
public final class FreePaintOmniRenderer implements BlockEntityRenderer<BlockEntity> {
    public FreePaintOmniRenderer(BlockEntityRendererProvider.Context context) {}

    private static Direction resolveFacing(BlockState state) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        }
        if (state.hasProperty(BlockStateProperties.FACING)) {
            return state.getValue(BlockStateProperties.FACING);
        }
        return Direction.NORTH;
    }

    @Override
    public AABB getRenderBoundingBox(BlockEntity blockEntity) {
        BlockPos pos = blockEntity.getBlockPos();
        Direction facing = resolveFacing(blockEntity.getBlockState());
        FreePaintOmniConfig cfg = (blockEntity instanceof FreePaintOmniBlockEntityView view)
                ? view.config() : FreePaintOmniConfig.DEFAULT;
        return FreePaintOmniGeometry.computeRenderBounds(facing, cfg).move(pos);
    }

    @Override
    public void render(BlockEntity blockEntity, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int light, int overlay) {
        if (!(blockEntity instanceof FreePaintOmniBlockEntityView view)) return;
        if (HexieRendererBridge.handleFreePaintOmniRender(view)) return;

        Direction facing = resolveFacing(blockEntity.getBlockState());
        FreePaintOmniItemRenderer.getInstance().renderOmni(
                view.config(), facing, pose, buffers, light, overlay, 255, false);
    }
}
