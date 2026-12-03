package willow.train.hexie.render.blockentity.paint;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.joml.Matrix4f;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.render.rendererbridge.HexieRendererBridge;

/**
 * Discovery & frame-0 fallback BlockEntityRenderer for {@code free_paint_panel}.
 * Primary rendering flows through {@link HexieRendererBridge#handleFreePaintRender} into the dedicated
 * {@code paint:} baked texture cache & standard-block compiler pipeline.
 */
public final class FreePaintPanelRenderer implements BlockEntityRenderer<BlockEntity> {
    private static final ResourceLocation DEFAULT_25G_TEX = ResourceLocation.parse(PaintLimits.DEFAULT_25G_PANEL_TEXTURE);

    public FreePaintPanelRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public void render(BlockEntity blockEntity, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int light, int overlay) {
        if (!(blockEntity instanceof FreePaintPanelBlockEntityView view)) return;
        if (HexieRendererBridge.handleFreePaintRender(view)) return;

        // Frame-0 fallback before chunk group snapshot publishes
        BlockState state = blockEntity.getBlockState();
        Direction facing = state.hasProperty(BlockStateProperties.FACING)
                ? state.getValue(BlockStateProperties.FACING) : Direction.NORTH;
        FreePaintConfig cfg = view.config();
        float minN = cfg.minAlongNormal();
        float maxN = cfg.maxAlongNormal();
        float x0 = 0f, y0 = 0f, z0 = 0f, x1 = 1f, y1 = 1f, z1 = 1f;
        switch (facing) {
            case SOUTH -> { z0 = minN; z1 = maxN; }
            case NORTH -> { z0 = 1f - maxN; z1 = 1f - minN; }
            case EAST -> { x0 = minN; x1 = maxN; }
            case WEST -> { x0 = 1f - maxN; x1 = 1f - minN; }
            case UP -> { y0 = minN; y1 = maxN; }
            case DOWN -> { y0 = 1f - maxN; y1 = 1f - minN; }
        }
        VertexConsumer vc = buffers.getBuffer(RenderType.entityCutoutNoCull(DEFAULT_25G_TEX));
        Matrix4f m = pose.last().pose();
        emitQuad(vc, pose.last(), m, x0, y1, z0, x0, y0, z0, x1, y0, z0, x1, y1, z0, 0, 0, -1, light, overlay);
        emitQuad(vc, pose.last(), m, x0, y1, z1, x0, y0, z1, x1, y0, z1, x1, y1, z1, 0, 0, 1, light, overlay);
    }

    private static void emitQuad(VertexConsumer vc, PoseStack.Pose pose, Matrix4f m,
                                 float x0, float y0, float z0,
                                 float x1, float y1, float z1,
                                 float x2, float y2, float z2,
                                 float x3, float y3, float z3,
                                 float nx, float ny, float nz,
                                 int light, int overlay) {
        vc.addVertex(m, x0, y0, z0).setColor(255, 255, 255, 255).setUv(0f, 0f).setOverlay(overlay).setLight(light).setNormal(pose, nx, ny, nz);
        vc.addVertex(m, x1, y1, z1).setColor(255, 255, 255, 255).setUv(0f, 1f).setOverlay(overlay).setLight(light).setNormal(pose, nx, ny, nz);
        vc.addVertex(m, x2, y2, z2).setColor(255, 255, 255, 255).setUv(1f, 1f).setOverlay(overlay).setLight(light).setNormal(pose, nx, ny, nz);
        vc.addVertex(m, x3, y3, z3).setColor(255, 255, 255, 255).setUv(1f, 0f).setOverlay(overlay).setLight(light).setNormal(pose, nx, ny, nz);
    }
}
