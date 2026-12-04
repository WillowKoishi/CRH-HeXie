package willow.train.hexie.render.display;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2PartEntityView;
import willow.train.hexie.bridge.world.PartBlockBridge.PanelTextView;
import willow.train.hexie.bridge.world.PartBlockBridge.VehicleMarkingSurfaceView;
import willow.train.hexie.core.api.panel.PanelMarkingColors;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.render.sign.CarriageMarkingLayout;
import willow.train.hexie.render.sign.SignLettering;
import willow.train.hexie.render.sign.SignTextMetrics;
import willow.train.hexie.render.sign.SignTextRenderer;

/** Renders 3-field EMU markings, 5-field 25Z-style markings, decals, and custom labels on panel surfaces. */
public final class CarriageMarkingRenderer implements BlockEntityRenderer<BlockEntity> {
    private static final ResourceLocation CHINESE_FONT = ResourceLocation.fromNamespaceAndPath("hexie", "carriage_marking_chinese");
    private static final float GAP = .085f, DESCRIPTION_WIDTH = .64f;
    private static final double EDGE_INSET = 2 / 16d;
    private static final float SERIES25_UNIT = .133f * .55f;
    private static final float SERIES25_INSET = .1f;
    private static final float SERIES25_TOP_Y = .2f + 1.7f * SERIES25_UNIT;

    public CarriageMarkingRenderer(BlockEntityRendererProvider.Context context) {}

    @Override public void render(BlockEntity blockEntity, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        if (!(blockEntity instanceof CRH2PartEntityView entity)) return;
        if (willow.train.hexie.render.rendererbridge.HexieRendererBridge.isIrisShadowPass()) return;
        var m = pose.last().pose();
        float distSq = m.m30() * m.m30() + m.m31() * m.m31() + m.m32() * m.m32();
        if (distSq > 72f * 72f) return;
        var state = entity.asBlockEntity().getBlockState();
        if (!(state.getBlock() instanceof VehicleMarkingSurfaceView block)
                || !block.markingRoot(entity.asBlockEntity().getLevel(), entity.asBlockEntity().getBlockPos(), state).equals(entity.asBlockEntity().getBlockPos())) return;
        if (distSq <= 48f * 48f) {
            PassengerPanelRenderer.draw(entity.asBlockEntity(), pose, buffers, partialTick, light);
        }
        if (willow.train.hexie.render.rendererbridge.HexieRendererBridge.handlePanelMarkingRender(entity)) return;
        boolean hasMarkingText = entity.hasAnyMarkingText();
        if (!hasMarkingText && entity.harmony(0) == 0 && entity.harmony(1) == 0
                && entity.panelText(0).text().isEmpty() && entity.panelText(1).text().isEmpty()) return;
        var localBounds = block.markingBounds(state);
        pose.pushPose();
        pose.translate(.5, 0, .5);
        pose.mulPose(Axis.YP.rotationDegrees(switch (block.markingFacing(state)) {
            case EAST -> -90; case SOUTH -> 180; case WEST -> 90; default -> 0;
        }));
        pose.translate(-.5, 0, -.5);
        for (int slot = 0; slot < block.markingSlots(state); slot++) {
            drawLabel(entity.panelText(slot), block, localBounds, slot, pose, buffers, light);
            if (entity.harmony(slot) == 0) continue;
            boolean right = entity.harmony(slot) == 2;
            var layout = HexieBridges.carriageBlock().harmonyMarking().layout(localBounds.minX + slot,
                    localBounds.maxY + block.harmonyMarkingOffsetY(), right);
            SignTextRenderer.drawDecal(ResourceLocation.fromNamespaceAndPath("hexie",
                    "textures/logo/crh-chinarailwayhighspeed" + (right ? "_r" : "") + ".png"), pose, buffers,
                    layout.left(), layout.top(), layout.width(), layout.height(), light,
                    (x, y) -> new Vec3(x, y, block.markingDepth(y) + .002));
        }
        if (hasMarkingText) {
            double cellLeft = localBounds.minX + (block.markingSlots(state) > 1 ? entity.markingSlot() : 0);
            int argb = 0xFF000000 | (entity.markingColor() & 0xFFFFFF);
            if (entity.markingStyle() == PanelMarkingStyle.SERIES_25) {
                drawSeries25Marking(entity.series25Fields(), entity.descriptionLeft(), argb, block, cellLeft, pose, buffers, light);
            } else {
                // Panels stand on the floor; the head's origin is the floor block itself.
                double anchor = entity.descriptionLeft() ? cellLeft + EDGE_INSET : cellLeft + 1 - EDGE_INSET;
                pose.pushPose();
                pose.translate(anchor, HeadNumberRenderer.NUMBER_BOTTOM - 1, block.markingDepth(1) + .002);
                drawMarking(entity.fields(), entity.descriptionLeft(), argb, pose, buffers, light);
                pose.popPose();
            }
        }
        pose.popPose();
    }

    public static void drawLabel(PanelTextView label,
            VehicleMarkingSurfaceView block, AABB localBounds, int slot,
            PoseStack pose, MultiBufferSource buffers, int light) {
        if (label.text().isEmpty()) return;
        float x = (float) (localBounds.minX + slot + .5 + label.x() / 64d);
        float y = (float) ((localBounds.minY + localBounds.maxY) / 2 + label.y() / 64d);
        var profile = ResourceLocation.parse(label.font());
        SignTextRenderer.drawLine(profile, label.text(), pose, buffers, x, y, label.size() / 16f,
                Float.MAX_VALUE, 0xff171717, light, SignTextRenderer.Alignment.CENTER, true,
                SignTextRenderer.verticalOnly((px, py) -> new Vec3(px, py, block.markingDepth(py) + .003)),
                label.spacing() / 100f);
    }

    public static void drawMarking(String[] fields, boolean descriptionLeft, PoseStack pose, MultiBufferSource buffers, int light) {
        drawMarking(fields, descriptionLeft, 0xFF000000 | PanelMarkingColors.EMU_DARK, pose, buffers, light);
    }

    public static void drawMarking(String[] fields, boolean descriptionLeft, int argb, PoseStack pose, MultiBufferSource buffers, int light) {
        float height = HeadNumberRenderer.NUMBER_HEIGHT, maxWidth = HeadNumberRenderer.NUMBER_WIDTH;
        float numberWidth = SignTextMetrics.width(HeadNumberRenderer.FONT, fields[0], height, maxWidth);
        float chineseWidth = SignTextMetrics.width(CHINESE_FONT, fields[1], .092f, DESCRIPTION_WIDTH);
        float englishWidth = SignTextMetrics.width(SignLettering.VEHICLE_PINYIN, fields[2], .044f, DESCRIPTION_WIDTH);
        float descriptionWidth = Math.max(chineseWidth, englishWidth);
        float descriptionCenter = descriptionLeft ? descriptionWidth / 2 : -descriptionWidth / 2;
        float numberLeft = descriptionLeft ? descriptionWidth + GAP : -descriptionWidth - GAP - numberWidth;
        line(HeadNumberRenderer.FONT, fields[0], numberLeft, 0, height, maxWidth, argb, SignTextRenderer.Alignment.LEFT, pose, buffers, light);
        line(CHINESE_FONT, fields[1], descriptionCenter, .06f, .092f, DESCRIPTION_WIDTH, argb, SignTextRenderer.Alignment.CENTER, pose, buffers, light);
        line(SignLettering.VEHICLE_PINYIN, fields[2], descriptionCenter, 0, .044f, DESCRIPTION_WIDTH, argb, SignTextRenderer.Alignment.CENTER, pose, buffers, light);
    }

    /** Renders the 5-field 25Z-style carriage lettering conforming to the panel surface profile. */
    public static void drawSeries25Marking(String[] fields, boolean reversed, int argb,
            VehicleMarkingSurfaceView block, double cellLeft, PoseStack pose, MultiBufferSource buffers, int light) {
        if (fields == null || fields.length < 5) return;
        float[] widths = new float[5];
        for (int i = 0; i < 5; i++) {
            widths[i] = SignTextMetrics.width(series25Profile(i), fields[i], 8, 180);
        }
        var layout = CarriageMarkingLayout.arrange(widths, reversed);
        if (layout.width() <= 0) return;
        float originX = (float) (reversed ? cellLeft + 1 - SERIES25_INSET - layout.width() * SERIES25_UNIT
                : cellLeft + SERIES25_INSET);
        for (int i = 0; i < 5; i++) {
            if (fields[i] == null || fields[i].isBlank()) continue;
            var part = layout.parts()[i];
            float partX = originX + part.x() * SERIES25_UNIT;
            float partTopY = SERIES25_TOP_Y - part.y() * SERIES25_UNIT;
            float sx = part.scaleX() * SERIES25_UNIT;
            float sy = part.scaleY() * SERIES25_UNIT;
            SignTextRenderer.drawLine(series25Profile(i), fields[i], pose, buffers, 0, 0, 8, 180,
                    argb, light, SignTextRenderer.Alignment.LEFT, true,
                    SignTextRenderer.verticalOnly((lx, ly) -> {
                        double px = partX + lx * sx;
                        double py = partTopY + ly * sy;
                        return new Vec3(px, py, block.markingDepth(py) + .002);
                    }));
        }
    }

    private static ResourceLocation series25Profile(int index) {
        return index == 0 ? SignLettering.VEHICLE_CHINESE
                : index == 1 ? SignLettering.VEHICLE_PINYIN : SignLettering.VEHICLE_CODE;
    }

    private static void line(ResourceLocation font, String text, float x, float bottom, float height, float maxWidth,
            int argb, SignTextRenderer.Alignment alignment, PoseStack pose, MultiBufferSource buffers, int light) {
        float inkHeight = SignTextMetrics.height(font, text, height, maxWidth);
        SignTextRenderer.drawLine(font, text, pose, buffers, x, bottom + inkHeight, height, maxWidth,
                argb, light, alignment, true, SignTextRenderer.FLAT_SURFACE);
    }

    @Override public AABB getRenderBoundingBox(BlockEntity entity) {
        if (entity.getBlockState().getBlock() instanceof VehicleMarkingSurfaceView panel)
            return panel.markingRenderBounds(entity.getBlockState()).inflate(3, 2, 3).move(entity.getBlockPos());
        return new AABB(entity.getBlockPos());
    }

    @Override public boolean shouldRenderOffScreen(BlockEntity entity) { return false; }
}
