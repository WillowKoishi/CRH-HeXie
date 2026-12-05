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
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.FreePaintRoofGeometry;
import willow.train.hexie.render.item.FreePaintRoofItemRenderer;
import willow.train.hexie.render.rendererbridge.HexieRendererBridge;

/**
 * Discovery & frame-0 fallback BlockEntityRenderer for {@code free_paint_roof} (随心涂·车棚).
 * Primary rendering flows through {@link HexieRendererBridge#handleFreePaintRoofRender} into the
 * dedicated {@code paint:} baked texture cache & standard-block compiler pipeline.
 */
public final class FreePaintRoofRenderer implements BlockEntityRenderer<BlockEntity> {
    public FreePaintRoofRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public AABB getRenderBoundingBox(BlockEntity blockEntity) {
        BlockPos pos = blockEntity.getBlockPos();
        BlockState state = blockEntity.getBlockState();
        Direction facing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? state.getValue(BlockStateProperties.HORIZONTAL_FACING) : Direction.EAST;
        boolean open = state.hasProperty(BlockStateProperties.OPEN) && state.getValue(BlockStateProperties.OPEN);
        FreePaintRoofConfig cfg = (blockEntity instanceof FreePaintRoofBlockEntityView view)
                ? view.config() : FreePaintRoofConfig.DEFAULT;
        return FreePaintRoofGeometry.computeRenderBounds(facing, cfg, open).move(pos);
    }

    @Override
    public void render(BlockEntity blockEntity, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int light, int overlay) {
        if (!(blockEntity instanceof FreePaintRoofBlockEntityView view)) return;
        if (HexieRendererBridge.handleFreePaintRoofRender(view)) return;

        // Frame-0 fallback before chunk group snapshot publishes
        BlockState state = blockEntity.getBlockState();
        Direction facing = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? state.getValue(BlockStateProperties.HORIZONTAL_FACING) : Direction.EAST;
        boolean open = state.hasProperty(BlockStateProperties.OPEN) && state.getValue(BlockStateProperties.OPEN);
        FreePaintRoofItemRenderer.getInstance().renderRoof(
                view.config(), facing, open, pose, buffers, light, overlay, 255, false);
    }
}
