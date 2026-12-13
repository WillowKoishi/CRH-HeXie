package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * In-world {@link BlockEntityRenderer} for {@link McIntosh128KBlockEntity}:
 * <ol>
 *   <li>Notifies {@link McIntosh128KScreenGlowOverlay} so newly placed McIntosh128K blocks receive
 *       screen-only HeXie emissive glow on Frame 1.</li>
 *   <li>Renders the smooth 3D floppy / magneto-optical disc insert and eject slide animation strictly
 *       inside the recessed 3.5" drive slot width ({@code <= 85%}) and slit thickness ({@code <= 64%}),
 *       tilted to match the {@code 5.20 deg} bezel channel across all 4 horizontal {@code FACING}
 *       orientations.</li>
 * </ol>
 */
public final class McIntosh128KBlockEntityRenderer implements BlockEntityRenderer<McIntosh128KBlockEntity> {
    private final ItemRenderer itemRenderer;

    public McIntosh128KBlockEntityRenderer(BlockEntityRendererProvider.Context context) {
        this.itemRenderer = context.getItemRenderer();
    }

    @Override
    public void render(McIntosh128KBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        // Ensure screen-only HeXie emissive glow tracks this block immediately (including newly placed blocks).
        McIntosh128KScreenGlowOverlay.observe(be);

        McIntosh128KBlockEntity.MediaAnimState animState = be.animDirection();
        ItemStack media = be.animMedia();
        if (animState == McIntosh128KBlockEntity.MediaAnimState.IDLE || media == null || media.isEmpty()) {
            return;
        }

        long durationMs = animState == McIntosh128KBlockEntity.MediaAnimState.INSERTING
                ? McIntosh128KDriveGeometry.INSERT_DURATION_MS
                : McIntosh128KDriveGeometry.EJECT_DURATION_MS;
        float progress = be.animationProgress(System.currentTimeMillis(), durationMs);
        McIntosh128KDriveGeometry.MediaSlideSample sample =
                McIntosh128KDriveGeometry.sampleMediaSlide(animState, progress);
        if (!sample.visible()) {
            return;
        }

        Direction facing = be.facing();
        Level level = be.getLevel();
        int light = resolveFrontBezelLight(level, be, facing, packedLight);

        poseStack.pushPose();
        try {
            // Rotate from facing=north [0..1]^3 block space around block center to the block's FACING.
            poseStack.translate(0.5, 0.0, 0.5);
            poseStack.mulPose(Axis.YP.rotationDegrees(McIntosh128KDriveGeometry.facingYawDegrees(facing)));
            poseStack.translate(-0.5, 0.0, -0.5);

            // Position the disc center strictly along the tilted 3.5" floppy drive channel centerline.
            double s = sample.slideAlongChannel();
            double cx = McIntosh128KDriveGeometry.SLOT_MOUTH_X + McIntosh128KDriveGeometry.SLOT_INWARD_X * s;
            double cy = McIntosh128KDriveGeometry.SLOT_MOUTH_Y + McIntosh128KDriveGeometry.SLOT_INWARD_Y * s;
            double cz = McIntosh128KDriveGeometry.SLOT_MOUTH_Z + McIntosh128KDriveGeometry.SLOT_INWARD_Z * s;
            poseStack.translate(cx, cy, cz);

            // Lay item flat face-up parallel to the 5.20 deg tilted drive channel (item -Y -> inward +Z).
            poseStack.mulPose(Axis.XP.rotationDegrees(-90.0f + McIntosh128KDriveGeometry.SLOT_TILT_DEG));

            // Scale strictly within slot width (<= 0.2387 < 0.28125) and slit thickness (<= 0.0100 < 0.015625).
            float xyScale = McIntosh128KDriveGeometry.DISC_SCALE_XY * sample.scaleMultiplier();
            float thicknessScale = McIntosh128KDriveGeometry.DISC_SCALE_THICKNESS * sample.scaleMultiplier();
            poseStack.scale(xyScale, xyScale, thicknessScale);

            // Rotate 45-degree diamond floppy/MO sprite by -135 deg so the metal shutter enters first, square to the slot.
            poseStack.mulPose(Axis.ZP.rotationDegrees(McIntosh128KDriveGeometry.DISC_SPRITE_ALIGN_DEG));

            itemRenderer.renderStatic(
                    media,
                    ItemDisplayContext.NONE,
                    light,
                    OverlayTexture.NO_OVERLAY,
                    poseStack,
                    bufferSource,
                    level,
                    (int) be.getBlockPos().asLong());
        } finally {
            poseStack.popPose();
        }
    }

    private static int resolveFrontBezelLight(Level level, McIntosh128KBlockEntity be,
                                              Direction facing, int selfPackedLight) {
        if (level == null) return selfPackedLight;
        int frontLight = LevelRenderer.getLightColor(level, be.getBlockPos().relative(facing));
        int block = Math.max(LightTexture.block(selfPackedLight), LightTexture.block(frontLight));
        int sky = Math.max(LightTexture.sky(selfPackedLight), LightTexture.sky(frontLight));
        return LightTexture.pack(block, sky);
    }
}
