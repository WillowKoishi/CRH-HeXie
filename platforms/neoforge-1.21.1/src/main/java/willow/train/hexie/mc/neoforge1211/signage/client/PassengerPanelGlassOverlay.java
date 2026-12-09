package willow.train.hexie.mc.neoforge1211.signage.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Quaternionf;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.RenderPose;

/**
 * Renders deferred electronic passenger display cover glass strictly AFTER {@code HexieClient}'s
 * {@code AFTER_TRANSLUCENT_BLOCKS} pass ({@link EventPriority#LOW}) with {@code COLOR_WRITE} so
 * the recessed LED text ({@code z = -0.0210}) is never depth-occluded by the cover glass
 * ({@code z = -0.01125}) in either static world chunks or moving carriages.
 */
public final class PassengerPanelGlassOverlay {
    private static final double MAX_DIST_SQ = 48.0 * 48.0;

    public record StaticEntry(BlockPos pos, BlockState state) {}

    public record MovingCell(Cell cell, BlockState state) {}

    public record MovingCarriage(UUID carriageId, RenderPose bodyPose, List<MovingCell> cells) {}

    private static volatile List<StaticEntry> staticEntries = List.of();
    private static volatile Function<Float, List<MovingCarriage>> movingSupplier = pt -> List.of();
    private static volatile boolean registered;

    private static final class GlassRenderType extends RenderType {
        private static final RenderType INSTANCE = create(
                "hexie_passenger_display_glass",
                DefaultVertexFormat.BLOCK,
                VertexFormat.Mode.QUADS,
                1536,
                false,
                true,
                CompositeState.builder()
                        .setShaderState(RENDERTYPE_TRANSLUCENT_MOVING_BLOCK_SHADER)
                        .setTextureState(BLOCK_SHEET_MIPPED)
                        .setLightmapState(LIGHTMAP)
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setWriteMaskState(COLOR_WRITE)
                        .setOutputState(RenderStateShard.TRANSLUCENT_TARGET)
                        .createCompositeState(true));

        private GlassRenderType() {
            super("hexie_passenger_display_glass", DefaultVertexFormat.BLOCK, VertexFormat.Mode.QUADS,
                    1536, false, true, () -> {}, () -> {});
        }
    }

    private PassengerPanelGlassOverlay() {}

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, PassengerPanelGlassOverlay::onRenderLevelStage);
    }

    public static void updateStaticEntries(List<StaticEntry> entries) {
        staticEntries = entries == null || entries.isEmpty() ? List.of() : List.copyOf(entries);
    }

    public static void setMovingSupplier(Function<Float, List<MovingCarriage>> supplier) {
        movingSupplier = supplier == null ? pt -> List.of() : supplier;
    }

    public static void clear() {
        staticEntries = List.of();
    }

    private static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        if (level == null) return;

        List<StaticEntry> statics = staticEntries;
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        List<MovingCarriage> movings = movingSupplier.apply(partialTick);
        if (statics.isEmpty() && (movings == null || movings.isEmpty())) return;

        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = null;
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer out = null;

        for (int i = 0, n = statics.size(); i < n; i++) {
            StaticEntry e = statics.get(i);
            BlockPos pos = e.pos();
            double dx = pos.getX() + 0.5 - cam.x;
            double dy = pos.getY() + 1.0 - cam.y;
            double dz = pos.getZ() + 0.5 - cam.z;
            if (dx * dx + dy * dy + dz * dz > MAX_DIST_SQ) continue;

            List<BakedQuad> quads = PassengerPanelModels.glass(e.state());
            if (quads.isEmpty()) continue;

            if (out == null) {
                out = buffers.getBuffer(GlassRenderType.INSTANCE);
                pose = new PoseStack();
            }
            int light = sampleExteriorLight(level, pos, e.state());
            pose.pushPose();
            pose.translate(pos.getX() - cam.x, pos.getY() - cam.y, pos.getZ() - cam.z);
            for (int q = 0, qn = quads.size(); q < qn; q++) {
                out.putBulkData(pose.last(), quads.get(q), 1f, 1f, 1f, 1f, light, OverlayTexture.NO_OVERLAY);
            }
            pose.popPose();
        }

        if (movings != null && !movings.isEmpty()) {
            // Coarse carriage-level distance cull (MAX_DIST=48m + 24m max carriage half-length = 72m)
            final double coarseCarDistSq = 72.0 * 72.0;
            for (int c = 0, cn = movings.size(); c < cn; c++) {
                MovingCarriage car = movings.get(c);
                List<MovingCell> cells = car.cells();
                if (cells.isEmpty()) continue;
                RenderPose bp = car.bodyPose();
                Vec t = bp.translation();
                double cdx = t.x() - cam.x, cdy = t.y() - cam.y, cdz = t.z() - cam.z;
                if (cdx * cdx + cdy * cdy + cdz * cdz > coarseCarDistSq) continue;
                Quat r = bp.rotation();
                Quaternionf jomlQ = new Quaternionf((float) r.x(), (float) r.y(), (float) r.z(), (float) r.w());

                for (int i = 0, n = cells.size(); i < n; i++) {
                    MovingCell mcCell = cells.get(i);
                    List<BakedQuad> quads = PassengerPanelModels.glass(mcCell.state());
                    if (quads.isEmpty()) continue;

                    Cell cell = mcCell.cell();
                    Vec worldCenter = bp.transformPoint(new Vec(cell.x() + 0.5, cell.y() + 1.0, cell.z() + 0.5));
                    double dx = worldCenter.x() - cam.x;
                    double dy = worldCenter.y() - cam.y;
                    double dz = worldCenter.z() - cam.z;
                    if (dx * dx + dy * dy + dz * dz > MAX_DIST_SQ) continue;

                    if (out == null) {
                        out = buffers.getBuffer(GlassRenderType.INSTANCE);
                        pose = new PoseStack();
                    }
                    BlockPos samplePos = BlockPos.containing(worldCenter.x(), worldCenter.y(), worldCenter.z());
                    int light = LevelRenderer.getLightColor(level, samplePos);
                    pose.pushPose();
                    pose.translate(t.x() - cam.x, t.y() - cam.y, t.z() - cam.z);
                    pose.mulPose(jomlQ);
                    pose.translate(cell.x(), cell.y(), cell.z());
                    for (int q = 0, qn = quads.size(); q < qn; q++) {
                        out.putBulkData(pose.last(), quads.get(q), 1f, 1f, 1f, 1f, light, OverlayTexture.NO_OVERLAY);
                    }
                    pose.popPose();
                }
            }
        }

        if (out != null) {
            var mvStack = RenderSystem.getModelViewStack();
            mvStack.pushMatrix().set(event.getModelViewMatrix());
            RenderSystem.applyModelViewMatrix();
            try {
                buffers.endBatch(GlassRenderType.INSTANCE);
            } finally {
                mvStack.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        }
    }

    private static int sampleExteriorLight(ClientLevel level, BlockPos pos, BlockState state) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction outDir = state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
            BlockPos front = pos.above().relative(outDir);
            if (!level.getBlockState(front).isSolidRender(level, front)) {
                return LevelRenderer.getLightColor(level, front);
            }
        }
        return LevelRenderer.getLightColor(level, pos.above());
    }
}
