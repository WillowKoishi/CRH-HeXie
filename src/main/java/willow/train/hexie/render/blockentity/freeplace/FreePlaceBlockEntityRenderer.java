package willow.train.hexie.render.blockentity.freeplace;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.joml.Quaternionf;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.render.rendererbridge.HexieRendererBridge;

/**
 * Fallback & discovery BlockEntityRenderer for Free Place (随心放) blocks.
 * Delegates primary rendering to {@link HexieRendererBridge} so placed models receive full HeXie
 * per-pixel lighting, shadows, and contraption batching, while rendering seamlessly on frame 0 or
 * whenever the engine snapshot does not yet contain the block.
 */
public final class FreePlaceBlockEntityRenderer implements BlockEntityRenderer<BlockEntity> {
    public FreePlaceBlockEntityRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public void render(BlockEntity blockEntity, float partialTick, PoseStack pose,
                       MultiBufferSource buffers, int light, int overlay) {
        if (!(blockEntity instanceof FreePlaceBlockEntityView view)) return;
        if (HexieRendererBridge.handleFreePlaceRender(view)) return;

        FreePlaceConfig cfg = view.config();
        Block targetBlock = BuiltInRegistries.BLOCK.get(cfg.model().blockId());
        if (targetBlock == Blocks.AIR) return;
        BlockState targetState = targetBlock.defaultBlockState();

        BlockRenderDispatcher dispatcher = Minecraft.getInstance().getBlockRenderer();
        BakedModel model = dispatcher.getBlockModel(targetState);

        pose.pushPose();
        pose.translate(0.5 + cfg.offsetX(), 0.5 + cfg.offsetY(), 0.5 + cfg.offsetZ());
        pose.mulPose(new Quaternionf().rotationYXZ(
                (float) Math.toRadians(-cfg.yaw()),
                (float) Math.toRadians(cfg.pitch()),
                (float) Math.toRadians(cfg.roll())));
        pose.translate(-0.5, -0.5, -0.5);
        dispatcher.getModelRenderer().renderModel(
                pose.last(),
                buffers.getBuffer(RenderType.cutoutMipped()),
                targetState,
                model,
                1.0f, 1.0f, 1.0f,
                light,
                overlay);
        pose.popPose();
    }

    @Override
    public AABB getRenderBoundingBox(BlockEntity entity) {
        if (entity instanceof FreePlaceBlockEntityView view && !view.config().model().seat())
            return view.config().transformedBounds(view.config().model().bounds()).move(entity.getBlockPos()).inflate(.1);
        return new AABB(entity.getBlockPos()).inflate(2.5);
    }
}
