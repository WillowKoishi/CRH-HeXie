package willow.train.hexie.render.coupler;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.carriage.Carriage25EndFaceMarkings;
import willow.train.hexie.render.sign.SignTextMetrics;
import willow.train.hexie.render.sign.SignTextRenderer;

/**
 * Draws all red 25G DC600V end-face stencils, the customizable left basic-parameter block,
 * the customizable right A1-A5 overhaul record table, bottom corner end numbers,
 * and the player-tintable railway emblem.
 */
final class Carriage25EndFaceMarkingsRenderer {
    private static final ResourceLocation FONT = ResourceLocation.fromNamespaceAndPath("hexie", "route_service");
    private static final ResourceLocation EMBLEM_TEXTURE =
            HexieConstants.asResource("textures/block/carriage25/25g/endface/railway_emblem.png");
    private static final ResourceLocation SOLID_WHITE =
            HexieConstants.asResource("textures/block/carriage25/25g/endface/solid_white.png");
    private static final int RED_TEXT = 0xFFB82820;

    // Surface Z coordinates in north-facing block space (slightly proud of mesh faces to prevent z-fighting).
    private static final float BOX_SURFACE_Z = -0.178f;
    private static final float WALL_SURFACE_Z = -0.058f;

    private static final String[] BOX_RIGHT_COL = {"电", "化", "区", "段"};
    private static final String[] BOX_LEFT_COL = {"严", "禁", "攀", "登"};
    private static final String[] PARAM_LABELS = {"定员", "自重", "载重", "全长", "换长"};
    private static final String[] REPAIR_LABELS = {"A1", "A2", "A3", "A4", "A5"};

    private Carriage25EndFaceMarkingsRenderer() {}

    static void render(Carriage25EndFaceMarkings markings, PoseStack pose, MultiBufferSource buffers, int light) {
        // 1. Upper-left electrical box: vertical "电化区段 / 严禁攀登"
        pose.pushPose();
        pose.translate(0.5f, 0f, BOX_SURFACE_Z);
        pose.mulPose(Axis.YP.rotationDegrees(180f));
        float[] boxYs = {3.11f, 2.97f, 2.83f, 2.69f};
        for (int i = 0; i < 4; i++) {
            drawCentered(BOX_RIGHT_COL[i], -1.145f, boxYs[i], 0.095f, 0.12f, RED_TEXT, pose, buffers, light);
            drawCentered(BOX_LEFT_COL[i], -1.295f, boxYs[i], 0.095f, 0.12f, RED_TEXT, pose, buffers, light);
        }
        pose.popPose();

        // 2. Main end-face wall markings
        pose.pushPose();
        pose.translate(0.5f, 0f, WALL_SURFACE_Z);
        pose.mulPose(Axis.YP.rotationDegrees(180f));

        // 2a. Railway emblem (tintable white-alpha texture with custom player RGB color)
        int emblemArgb = 0xFF000000 | (markings.emblemColor() & 0xFFFFFF);
        float emblemH = 0.150f;
        float emblemW = emblemH * (100f / 116f);
        float emblemCenterX = -1.175f;
        float emblemTopY = 2.515f;
        drawTexturedQuad(EMBLEM_TEXTURE,
                emblemCenterX - emblemW * 0.5f, emblemTopY - emblemH,
                emblemCenterX + emblemW * 0.5f, emblemTopY,
                emblemArgb, pose, buffers, light);

        // 2b. Left side: 车厢基本参数 (depot + 5 parameter rows)
        drawCentered(markings.displayDepot(), -1.195f, 2.310f, 0.068f, 0.56f, RED_TEXT, pose, buffers, light);
        String[] paramValues = {
                markings.displayCapacity(),
                markings.displayTareWeight(),
                markings.displayLoadWeight(),
                markings.displayTotalLength(),
                markings.displayConversionLength()
        };
        float paramStartY = 2.185f;
        float paramStepY = 0.078f;
        for (int i = 0; i < 5; i++) {
            float cy = paramStartY - i * paramStepY;
            drawLeft(PARAM_LABELS[i], -1.425f, cy, 0.056f, 0.17f, RED_TEXT, pose, buffers, light);
            drawLeft(paramValues[i], -1.215f, cy, 0.056f, 0.30f, RED_TEXT, pose, buffers, light);
        }

        // 2c. Right side: 厂修记录 (bordered A1-A5 table)
        float tx0 = 0.785f;
        float tx1 = 0.905f;
        float tx2 = 1.275f;
        float tx3 = 1.470f;
        float tyTop = 2.140f;
        float rowH = 0.090f;
        float tyBot = tyTop - 5 * rowH;
        float border = 0.007f;

        // Horizontal border lines (6)
        for (int r = 0; r <= 5; r++) {
            float y = tyTop - r * rowH;
            drawSolidRect(tx0 - border * 0.5f, y - border * 0.5f,
                    tx3 + border * 0.5f, y + border * 0.5f, RED_TEXT, pose, buffers, light);
        }
        // Vertical border lines (4)
        for (float x : new float[]{tx0, tx1, tx2, tx3}) {
            drawSolidRect(x - border * 0.5f, tyBot - border * 0.5f,
                    x + border * 0.5f, tyTop + border * 0.5f, RED_TEXT, pose, buffers, light);
        }
        // Table cell text
        for (int r = 0; r < 5; r++) {
            float cy = tyTop - (r + 0.5f) * rowH;
            drawCentered(REPAIR_LABELS[r], (tx0 + tx1) * 0.5f, cy, 0.054f, (tx1 - tx0) - 0.016f, RED_TEXT, pose, buffers, light);
            drawCentered(markings.displayRepairDate(r), (tx1 + tx2) * 0.5f, cy, 0.054f, (tx2 - tx1) - 0.020f, RED_TEXT, pose, buffers, light);
            drawCentered(markings.displayRepairUnit(r), (tx2 + tx3) * 0.5f, cy, 0.054f, (tx3 - tx2) - 0.018f, RED_TEXT, pose, buffers, light);
        }

        // 2d. Small round socket captions
        drawCentered("集控控制", -1.4125f, 1.415f, 0.042f, 0.25f, RED_TEXT, pose, buffers, light);
        drawCentered("通信控制", -0.8750f, 1.415f, 0.042f, 0.25f, RED_TEXT, pose, buffers, light);
        drawCentered("通信控制", 0.8750f, 1.415f, 0.042f, 0.25f, RED_TEXT, pose, buffers, light);
        drawCentered("集控控制", 1.4125f, 1.415f, 0.042f, 0.25f, RED_TEXT, pose, buffers, light);

        // 2e. Power socket labels (DC600V)
        drawCentered("DC600V", -1.1625f, 1.095f, 0.046f, 0.26f, RED_TEXT, pose, buffers, light);
        drawCentered("DC600V", -0.9750f, 0.955f, 0.046f, 0.26f, RED_TEXT, pose, buffers, light);
        drawCentered("DC600V", 1.1625f, 1.095f, 0.046f, 0.26f, RED_TEXT, pose, buffers, light);
        drawCentered("DC600V", 0.9750f, 0.955f, 0.046f, 0.26f, RED_TEXT, pose, buffers, light);

        // 2f. Bottom-left & bottom-right end numbers
        String endNum = markings.displayEndNumber();
        drawCentered(endNum, -1.400f, 0.905f, 0.110f, 0.22f, RED_TEXT, pose, buffers, light);
        drawCentered(endNum, 1.400f, 0.905f, 0.110f, 0.22f, RED_TEXT, pose, buffers, light);

        pose.popPose();
    }

    private static void drawCentered(String text, float centerX, float centerY, float height, float maxWidth,
                                     int color, PoseStack pose, MultiBufferSource buffers, int light) {
        float inkHeight = SignTextMetrics.height(FONT, text, height, maxWidth);
        SignTextRenderer.drawLine(FONT, text, pose, buffers, centerX, centerY + inkHeight * 0.5f,
                height, maxWidth, color, light, SignTextRenderer.Alignment.CENTER, true);
    }

    private static void drawLeft(String text, float leftX, float centerY, float height, float maxWidth,
                                 int color, PoseStack pose, MultiBufferSource buffers, int light) {
        float inkHeight = SignTextMetrics.height(FONT, text, height, maxWidth);
        SignTextRenderer.drawLine(FONT, text, pose, buffers, leftX, centerY + inkHeight * 0.5f,
                height, maxWidth, color, light, SignTextRenderer.Alignment.LEFT, true);
    }

    private static void drawSolidRect(float x0, float y0, float x1, float y1, int argb,
                                      PoseStack pose, MultiBufferSource buffers, int light) {
        drawTexturedQuad(SOLID_WHITE, x0, y0, x1, y1, argb, pose, buffers, light);
    }

    private static void drawTexturedQuad(ResourceLocation texture, float x0, float y0, float x1, float y1,
                                         int argb, PoseStack pose, MultiBufferSource buffers, int light) {
        VertexConsumer vc = buffers.getBuffer(RenderType.text(texture));
        Matrix4f m = pose.last().pose();
        vc.addVertex(m, x0, y0, 0f).setColor(argb).setUv(0f, 1f).setLight(light);
        vc.addVertex(m, x1, y0, 0f).setColor(argb).setUv(1f, 1f).setLight(light);
        vc.addVertex(m, x1, y1, 0f).setColor(argb).setUv(1f, 0f).setLight(light);
        vc.addVertex(m, x0, y1, 0f).setColor(argb).setUv(0f, 0f).setLight(light);
    }
}
