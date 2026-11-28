package willow.train.hexie.render.freeplace;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Quaternionf;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.freeplace.FreePlaceClientBridge.PlacementPreview;
import willow.train.hexie.core.freeplace.FreePlaceConfig;

/**
 * Renders the live Free Place (随心放) ghost model preview, the Ctrl 16x16 fine-grid overlay on
 * the targeted block face, and a compact HUD status bar beneath the crosshair.
 */
public final class FreePlacePreviewRenderer {
    private static boolean installed;

    private FreePlacePreviewRenderer() {}

    public static void install() {
        if (installed) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(FreePlacePreviewRenderer::onRenderLevel);
        NeoForge.EVENT_BUS.addListener(FreePlacePreviewRenderer::onRenderGui);
    }

    private static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        PlacementPreview preview = HexieBridges.Client.freePlaceClient().activePreview();
        if (preview == null) return;

        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);

        try (var mem = new ByteBufferBuilder(32768)) {
            var buffers = MultiBufferSource.immediate(mem);
            drawGhostModel(mc, preview, pose, buffers);
            if (preview.gridSnap()) {
                drawGrid16Overlay(preview, pose, buffers);
            }
            buffers.endBatch();
        } finally {
            pose.popPose();
        }
    }

    private static void drawGhostModel(Minecraft mc, PlacementPreview preview,
                                       PoseStack pose, MultiBufferSource.BufferSource buffers) {
        FreePlaceConfig cfg = preview.config();
        Block targetBlock = BuiltInRegistries.BLOCK.get(cfg.model().blockId());
        if (targetBlock == Blocks.AIR) return;
        BlockState targetState = targetBlock.defaultBlockState();
        BlockRenderDispatcher dispatcher = mc.getBlockRenderer();
        BakedModel model = dispatcher.getBlockModel(targetState);
        int light = LevelRenderer.getLightColor(mc.level, preview.placePos());

        pose.pushPose();
        pose.translate(
                preview.placePos().getX() + 0.5 + cfg.offsetX(),
                preview.placePos().getY() + 0.5 + cfg.offsetY(),
                preview.placePos().getZ() + 0.5 + cfg.offsetZ());
        pose.mulPose(new Quaternionf().rotationYXZ(
                (float) Math.toRadians(-cfg.yaw()),
                (float) Math.toRadians(cfg.pitch()),
                (float) Math.toRadians(cfg.roll())));
        pose.translate(-0.5, -0.5, -0.5);

        VertexConsumer ghost = new GhostVertexConsumer(buffers.getBuffer(RenderType.translucent()),
                0.80f, 0.94f, 1.00f, 0.58f);
        dispatcher.getModelRenderer().renderModel(
                pose.last(), ghost, targetState, model, 1f, 1f, 1f, light, OverlayTexture.NO_OVERLAY);
        pose.popPose();
    }

    private static void drawGrid16Overlay(PlacementPreview preview, PoseStack pose, MultiBufferSource.BufferSource buffers) {
        var buf = buffers.getBuffer(RenderType.lines());
        var mat = pose.last();
        var surface = preview.surface();
        var pos = preview.clickedPos();
        var bounds = surface.bounds();
        var corner0 = surface.project(pos, new Vec3(bounds.minX, bounds.minY, bounds.minZ));
        var corner1 = surface.project(pos, new Vec3(bounds.maxX, bounds.maxY, bounds.maxZ));
        double minU = Math.min(corner0.u(), corner1.u()), maxU = Math.max(corner0.u(), corner1.u());
        double minV = Math.min(corner0.v(), corner1.v()), maxV = Math.max(corner0.v(), corner1.v());
        double bias = 0.008;
        for (int i = (int) Math.ceil((minU + .5) * 16); i <= Math.floor((maxU + .5) * 16); i++) {
            double c = i / 16.0 - 0.5;
            int col = (i == 0 || i == 8 || i == 16) ? 0xCC66D9FF : 0x55FFFFFF;
            Vec3 a = surface.unproject(pos, c, minV, bias);
            Vec3 b = surface.unproject(pos, c, maxV, bias);
            emitLine(buf, mat, a, b, col);
        }
        for (int i = (int) Math.ceil((minV + .5) * 16); i <= Math.floor((maxV + .5) * 16); i++) {
            double c = i / 16.0 - 0.5;
            int col = (i == 0 || i == 8 || i == 16) ? 0xCC66D9FF : 0x55FFFFFF;
            Vec3 c0 = surface.unproject(pos, minU, c, bias);
            Vec3 c1 = surface.unproject(pos, maxU, c, bias);
            emitLine(buf, mat, c0, c1, col);
        }

        // Outline fractional collision edges as well as the one-pixel grid.
        Vec3 a = surface.unproject(pos, minU, minV, bias), b = surface.unproject(pos, maxU, minV, bias);
        Vec3 c = surface.unproject(pos, maxU, maxV, bias), d = surface.unproject(pos, minU, maxV, bias);
        emitLine(buf, mat, a, b, 0xCC66D9FF);
        emitLine(buf, mat, b, c, 0xCC66D9FF);
        emitLine(buf, mat, c, d, 0xCC66D9FF);
        emitLine(buf, mat, d, a, 0xCC66D9FF);

        // Highlight the snapped 1/16 crosshair point in bright yellow
        var snapped = surface.project(pos, surface.placementPoint(true));
        double su = snapped.u(), sv = snapped.v();
        double arm = 0.05;
        Vec3 h0 = surface.unproject(pos, Math.max(minU, su - arm), sv, bias + 0.003);
        Vec3 h1 = surface.unproject(pos, Math.min(maxU, su + arm), sv, bias + 0.003);
        Vec3 v0 = surface.unproject(pos, su, Math.max(minV, sv - arm), bias + 0.003);
        Vec3 v1 = surface.unproject(pos, su, Math.min(maxV, sv + arm), bias + 0.003);
        emitLine(buf, mat, h0, h1, 0xFFFFEE44);
        emitLine(buf, mat, v0, v1, 0xFFFFEE44);
    }

    private static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null) return;
        PlacementPreview preview = HexieBridges.Client.freePlaceClient().activePreview();
        if (preview == null) return;

        var gui = event.getGuiGraphics();
        int cx = mc.getWindow().getGuiScaledWidth() / 2;
        int cy = mc.getWindow().getGuiScaledHeight() / 2;
        FreePlaceConfig cfg = preview.config();
        String text;
        int color;
        if (preview.gridSnap()) {
            text = String.format(Locale.ROOT,
                    "16×16 细分网格 | %s | 朝向 %.0f° | 网格(%d,%d) 偏移(%.3f, %.3f, %.3f)",
                    cfg.model().displayName(), cfg.yaw(),
                    preview.gridU(), preview.gridV(),
                    cfg.offsetX(), cfg.offsetY(), cfg.offsetZ());
            color = 0xFF8CE6FF;
        } else {
            text = String.format(Locale.ROOT,
                    "随心放预览 | %s | 朝向 %.0f° (按住 Ctrl 开启 16×16 细分网格)",
                    cfg.model().displayName(), cfg.yaw());
            color = 0xFFA8F0B8;
        }
        int w = mc.font.width(text) + 12;
        gui.fill(cx - w / 2, cy + 16, cx + w / 2, cy + 32, 0xBB12161E);
        gui.drawCenteredString(mc.font, text, cx, cy + 20, color);
    }

    private static void emitLine(VertexConsumer buf, PoseStack.Pose mat, Vec3 a, Vec3 b, int argb) {
        Vec3 d = b.subtract(a);
        double len = d.length();
        float nx = len > 1e-6 ? (float) (d.x / len) : 0f;
        float ny = len > 1e-6 ? (float) (d.y / len) : 1f;
        float nz = len > 1e-6 ? (float) (d.z / len) : 0f;
        buf.addVertex(mat, (float) a.x, (float) a.y, (float) a.z).setColor(argb).setNormal(mat, nx, ny, nz);
        buf.addVertex(mat, (float) b.x, (float) b.y, (float) b.z).setColor(argb).setNormal(mat, nx, ny, nz);
    }

    private static final class GhostVertexConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private final float rm, gm, bm, am;

        GhostVertexConsumer(VertexConsumer delegate, float rm, float gm, float bm, float am) {
            this.delegate = delegate;
            this.rm = rm;
            this.gm = gm;
            this.bm = bm;
            this.am = am;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { delegate.addVertex(x, y, z); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            delegate.setColor(
                    Math.min(255, Math.round(r * rm)),
                    Math.min(255, Math.round(g * gm)),
                    Math.min(255, Math.round(b * bm)),
                    Math.min(255, Math.round(a * am)));
            return this;
        }
        @Override public VertexConsumer setUv(float u, float v) { delegate.setUv(u, v); return this; }
        @Override public VertexConsumer setUv1(int u, int v) { delegate.setUv1(u, v); return this; }
        @Override public VertexConsumer setUv2(int u, int v) { delegate.setUv2(u, v); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { delegate.setNormal(x, y, z); return this; }
    }
}
