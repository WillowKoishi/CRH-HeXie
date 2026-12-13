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
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/**
 * In-world {@link BlockEntityRenderer} for {@link CarriageAssemblyBenchBlockEntity} rendering the
 * exact inserted Harmony Floppy {@link ItemStack} (preserving custom shell color, label style, and
 * loaded glint) lying neatly on the wooden workbench tabletop whenever a floppy is loaded in the
 * Assembly Bench UI.
 */
public final class CarriageAssemblyBenchBlockEntityRenderer
        implements BlockEntityRenderer<CarriageAssemblyBenchBlockEntity> {
    private final ItemRenderer itemRenderer;

    public CarriageAssemblyBenchBlockEntityRenderer(BlockEntityRendererProvider.Context context) {
        this.itemRenderer = context.getItemRenderer();
    }

    @Override
    public void render(CarriageAssemblyBenchBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        ItemStack floppy = be.insertedFloppyForRender();
        if (floppy == null || floppy.isEmpty()) {
            return;
        }

        Direction facing = be.facing();
        Level level = be.getLevel();
        int light = resolveTabletopLight(level, be, packedLight);

        poseStack.pushPose();
        try {
            // Rotate from base unrotated model space (facing=east) around block center to the bench's FACING.
            poseStack.translate(0.5, 0.0, 0.5);
            poseStack.mulPose(Axis.YP.rotationDegrees(CarriageAssemblyBenchGeometry.facingYawDegrees(facing)));
            poseStack.translate(-0.5, 0.0, -0.5);

            // Place floppy flush on the clear center-front wooden desktop surface (zero Z-fighting).
            poseStack.translate(
                    CarriageAssemblyBenchGeometry.FLOPPY_CENTER_X,
                    CarriageAssemblyBenchGeometry.FLOPPY_CENTER_Y,
                    CarriageAssemblyBenchGeometry.FLOPPY_CENTER_Z);

            // Lay item flat face-up (+Z item front -> +Y world up).
            poseStack.mulPose(Axis.XP.rotationDegrees(-90.0f));

            // Realistic 3.5" floppy scale on the workbench surface.
            poseStack.scale(
                    CarriageAssemblyBenchGeometry.FLOPPY_SCALE_XY,
                    CarriageAssemblyBenchGeometry.FLOPPY_SCALE_XY,
                    CarriageAssemblyBenchGeometry.FLOPPY_SCALE_THICKNESS);

            // Align 45-degree diamond sprite (metal shutter toward backboard, label toward player) with slight natural tilt.
            poseStack.mulPose(Axis.ZP.rotationDegrees(CarriageAssemblyBenchGeometry.FLOPPY_REST_Z_ROT_DEG));

            itemRenderer.renderStatic(
                    floppy,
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

    @Override
    public AABB getRenderBoundingBox(CarriageAssemblyBenchBlockEntity be) {
        BlockPos pos = be.getBlockPos();
        // Floppy rests at Y = 1.002..1.020 on the tabletop directly above the base block.
        return new AABB(pos.getX(), pos.getY(), pos.getZ(),
                pos.getX() + 1.0, pos.getY() + 1.25, pos.getZ() + 1.0);
    }

    private static int resolveTabletopLight(Level level, CarriageAssemblyBenchBlockEntity be, int selfPackedLight) {
        if (level == null) return selfPackedLight;
        int aboveLight = LevelRenderer.getLightColor(level, be.getBlockPos().above());
        int block = Math.max(LightTexture.block(selfPackedLight), LightTexture.block(aboveLight));
        int sky = Math.max(LightTexture.sky(selfPackedLight), LightTexture.sky(aboveLight));
        return LightTexture.pack(block, sky);
    }
}
