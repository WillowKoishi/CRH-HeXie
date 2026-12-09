package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.content.trains.signal.SignalBlockEntity;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.content.trains.track.TrackTargetingBehaviour;
import com.simibubi.create.foundation.blockEntity.renderer.SafeBlockEntityRenderer;
import dev.engine_room.flywheel.lib.transform.TransformStack;
import net.createmod.catnip.animation.AnimationTickHolder;
import net.createmod.catnip.math.AngleHelper;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import willow.train.hexie.compat.create.blocks.ThroughSignalBlockEntity;

/** Renders the emissive signal lamp glow and Create track targeting overlay for HeXie semaphores. */
public class ThroughSignalRenderer extends SafeBlockEntityRenderer<ThroughSignalBlockEntity> {
    public ThroughSignalRenderer(BlockEntityRendererProvider.Context context) {
        super();
    }

    @Override
    protected void renderSafe(ThroughSignalBlockEntity be, float partialTicks, PoseStack ms, MultiBufferSource buffer,
                              int light, int overlay) {
        BlockState blockState = be.getBlockState();
        SignalBlockEntity.SignalState signalState = be.getState();
        SignalBlockEntity.OverlayState overlayState = be.getOverlay();
        float renderTime = AnimationTickHolder.getRenderTime(be.getLevel());

        ms.pushPose();
        float yRot = getModelAngle(be);
        var msr = TransformStack.of(ms);
        msr.center().rotateYDegrees(yRot).uncenter();
        renderHousing(be, ms, buffer, light, overlay);

        int lightMode = be.getLightMode();
        boolean changingToLowerLamp = signalState.isRedLight(renderTime);
        boolean lowerLight = lightMode == 0 ? changingToLowerLamp : !changingToLowerLamp;
        int color = switch (lightMode) {
            case 0 -> lowerLight ? 0x1EAAFF : 0xFFFFFF;
            case 1 -> lowerLight ? 0x28FF45 : 0xFF3030;
            case 2 -> lowerLight ? 0xFFFF28 : 0xFF3030;
            default -> lowerLight ? 0x1EAAFF : 0xFFFFFF;
        };
        if (lightMode != 0 && signalState == SignalBlockEntity.SignalState.YELLOW) {
            color = 0xFFFF28;
        }
        float glowScale = 0.6f;
        float glowSideLength = 0.375f * glowScale;
        float glowDepth = 0.375f + 0.15f + glowSideLength * 0.9f;

        CachedBuffers.partial(CreateCompatPartialModels.HX_SIGNAL_WHITE_GLOW, blockState)
                .translate(1, lowerLight ? 1.46875 : 1.90625, glowDepth)
                .translate(-0.5, -0.5, -0.5)
                .scale(glowScale)
                .translate(0.5, 0.5, 0.5)
                .color((color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF, 255)
                .light(0xF000F0)
                .disableDiffuse()
                .renderInto(ms, buffer.getBuffer(RenderType.translucent()));
        ms.popPose();

        BlockPos pos = be.getBlockPos();
        TrackTargetingBehaviour<SignalBoundary> target = be.edgePoint;
        Level level = be.getLevel();
        if (target == null || level == null) {
            return;
        }
        BlockPos targetPosition = target.getGlobalPosition();
        BlockState trackState = level.getBlockState(targetPosition);
        Block block = trackState.getBlock();
        if (!(block instanceof ITrackBlock) || overlayState == SignalBlockEntity.OverlayState.SKIP) {
            return;
        }

        ms.pushPose();
        TransformStack.of(ms).translate(targetPosition.subtract(pos));
        TrackTargetingBehaviour.RenderedTrackOverlayType type =
                overlayState == SignalBlockEntity.OverlayState.DUAL
                        ? TrackTargetingBehaviour.RenderedTrackOverlayType.DUAL_SIGNAL
                        : TrackTargetingBehaviour.RenderedTrackOverlayType.SIGNAL;
        TrackTargetingBehaviour.render(level, targetPosition, target.getTargetDirection(), target.getTargetBezier(),
                ms, buffer, light, overlay, type, 1);
        ms.popPose();
    }

    protected float getModelAngle(ThroughSignalBlockEntity signal) {
        return AngleHelper.horizontalAngle(signal.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING))
                + 180;
    }

    protected void renderHousing(ThroughSignalBlockEntity signal, PoseStack pose, MultiBufferSource buffer,
                                 int light, int overlay) {}

    @Override
    public int getViewDistance() {
        return 256;
    }

    @Override
    public boolean shouldRenderOffScreen(ThroughSignalBlockEntity blockEntity) {
        return true;
    }
}
