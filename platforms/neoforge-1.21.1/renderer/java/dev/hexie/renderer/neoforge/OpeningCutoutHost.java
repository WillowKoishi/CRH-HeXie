package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.hexie.renderer.parse.StickerModifiedModelCache;
import java.util.function.Function;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;

/**
 * Static standalone-renderer hook bridging vanilla and Sodium chunk-meshing cutout mixins to the
 * active {@link OpeningCutoutController}.
 */
public final class OpeningCutoutHost {
    private static volatile OpeningCutoutController active;

    private OpeningCutoutHost() {}

    /** Registers the active client {@link OpeningCutoutController} (called during {@link HexieClient} init). */
    public static void install(OpeningCutoutController controller) {
        active = controller;
        StickerModifiedModelCache.install();
    }

    /** Returns the installed active {@link OpeningCutoutController}, or {@code null} before client init. */
    public static OpeningCutoutController active() {
        return active;
    }

    /** Resolves the isolated preview controller for {@code level} if registered, otherwise the world controller. */
    public static OpeningCutoutController forLevel(BlockGetter level) {
        OpeningCutoutController c = active;
        return c != null ? c.forLevel(level) : null;
    }

    /** Lock-free fast check: true iff the resolved controller for {@code level} has any active window cuts. */
    public static boolean hasAnyActiveCuts(BlockGetter level) {
        OpeningCutoutController c = forLevel(level);
        return c != null && c.hasAnyCuts();
    }

    public static boolean hasWindowCutAt(BlockPos pos) {
        OpeningCutoutController c = active;
        return c != null && c.hasWindowCutAt(pos);
    }

    public static boolean hasWindowCutAt(BlockGetter level, BlockPos pos) {
        OpeningCutoutController c = forLevel(level);
        return c != null && c.hasWindowCutAt(pos);
    }

    /** True when VisGraph must skip marking {@code pos} opaque (window-cut or externally rendered cut cell). */
    public static boolean shouldSkipVisGraphOpaque(BlockPos pos) {
        OpeningCutoutController c = active;
        return c != null && c.shouldSkipVisGraphOpaque(pos);
    }

    /** True when VisGraph must skip marking {@code pos} opaque in {@code level} (respecting preview isolation). */
    public static boolean shouldSkipVisGraphOpaque(BlockGetter level, BlockPos pos) {
        OpeningCutoutController c = forLevel(level);
        return c != null && c.shouldSkipVisGraphOpaque(pos);
    }

    public static boolean hasCandidateCutAt(BlockGetter level, BlockPos pos) {
        OpeningCutoutController c = forLevel(level);
        return c != null && c.hasCandidateCutAt(pos);
    }

    public static boolean isExternallyRenderedCut(BlockGetter level, BlockPos pos) {
        OpeningCutoutController c = forLevel(level);
        return c != null && c.isExternallyRenderedCut(pos);
    }

    public static boolean shouldExposeFaceIntoCut(BlockGetter level, BlockPos pos, Direction side, BlockPos neighborPos) {
        OpeningCutoutController c = forLevel(level);
        return c != null && c.shouldExposeFaceIntoCut(pos, side, neighborPos);
    }

    public static boolean tesselateCutBlock(BlockRenderDispatcher dispatcher, BlockState state, BlockPos pos,
                                            BlockAndTintGetter region, PoseStack pose, VertexConsumer layerConsumer,
                                            Function<RenderType, VertexConsumer> layerSupplier, RandomSource random,
                                            ModelData modelData, RenderType renderType) {
        OpeningCutoutController c = forLevel(region);
        return c != null && c.tesselateCutBlock(
                dispatcher, state, pos, region, pose, layerConsumer, layerSupplier, random, modelData, renderType);
    }
}
