package willow.train.hexie.render.paint;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Arrays;
import java.util.Comparator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView;
import willow.train.hexie.bridge.world.CarriageBlockBridge.CRH2PanelBlockView;
import willow.train.hexie.bridge.world.CarriageBlockBridge.CRH2PartBlockView;
import willow.train.hexie.bridge.world.PartBlockBridge.PanelExtension;
import willow.train.hexie.bridge.world.PartBlockBridge.PartStructureView;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.util.general.ItemData;
import willow.train.hexie.render.item.FreePaintPanelItemRenderer;
import willow.train.hexie.render.item.FreePaintRoofItemRenderer;

/**
 * Renders the live translucent 6-face custom-painted ghost preview when assist-extending
 * {@code hexie:free_paint_panel} alongside any carriage panel, matching the exact placed livery,
 * facing, thickness, and depthOffset.
 */
public final class FreePaintGhostPreviewRenderer {
    private static boolean installed = false;

    private FreePaintGhostPreviewRenderer() {}

    public static void install() {
        if (installed) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(FreePaintGhostPreviewRenderer::onRenderLevel);
    }

    private static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        Player player = mc.player;
        if (level == null || player == null || player.isShiftKeyDown() || !player.mayBuild()) return;
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return;

        Item panelItem = HexieBridges.worldRegistry().blockInit().freePaintPanel().asItem();
        Item roofItem = HexieBridges.worldRegistry().blockInit().freePaintRoof().asItem();
        InteractionHand hand = null;
        ItemStack stack = ItemStack.EMPTY;
        boolean isRoof = false;
        if (player.getMainHandItem().is(panelItem) || player.getMainHandItem().is(roofItem)) {
            hand = InteractionHand.MAIN_HAND;
            stack = player.getMainHandItem();
            isRoof = stack.is(roofItem);
        } else if (player.getOffhandItem().is(panelItem) || player.getOffhandItem().is(roofItem)) {
            hand = InteractionHand.OFF_HAND;
            stack = player.getOffhandItem();
            isRoof = stack.is(roofItem);
        }
        if (hand == null || !(stack.getItem() instanceof BlockItem blockItem)) return;

        BlockPos pos = hit.getBlockPos();
        BlockState state = level.getBlockState(pos);
        PanelExtension expectedExt = isRoof ? PanelExtension.ROOF : PanelExtension.SIDE;
        if (HexieBridges.partBlock().panelExtension(state) != expectedExt) return;

        BlockState prototype = blockItem.getBlock().getStateForPlacement(
                new BlockPlaceContext(level, player, hand, stack, hit));
        if (prototype == null) return;
        BlockState aligned = HexieBridges.partBlock().alignPanelForPlacement(prototype, state);

        BlockPos rootPos = state.getBlock() instanceof PartStructureView source
                ? source.partRoot(level, pos, state) : pos;
        var sourceShape = state.getShape(level, rootPos);
        var targetShape = aligned.getShape(level, rootPos);
        if (sourceShape.isEmpty() || targetShape.isEmpty()) return;

        var sourceBounds = state.getBlock() instanceof CRH2PartBlockView source
                ? source.placementBounds(state) : sourceShape.bounds();
        var targetBounds = aligned.getBlock() instanceof CRH2PartBlockView targetBlock
                ? targetBlock.placementBounds(aligned) : targetShape.bounds();

        Vec3 localHit = hit.getLocation().subtract(Vec3.atLowerCornerOf(rootPos));
        Direction.Axis normal = state.hasProperty(HorizontalDirectionalBlock.FACING)
                ? state.getValue(HorizontalDirectionalBlock.FACING).getAxis()
                : state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                        ? state.getValue(BlockStateProperties.HORIZONTAL_FACING).getAxis()
                        : state.hasProperty(BlockStateProperties.FACING)
                                ? state.getValue(BlockStateProperties.FACING).getAxis()
                                : Direction.Axis.Z;

        final boolean roofTarget = isRoof;
        var directions = Arrays.stream(Direction.values())
                .filter(d -> roofTarget ? (d.getAxis().isHorizontal() && d.getAxis() != normal) : (d.getAxis() != normal))
                .sorted(Comparator.comparingDouble(d -> {
                    var axis = d.getAxis();
                    double edge = d.getAxisDirection() == Direction.AxisDirection.POSITIVE
                            ? sourceBounds.max(axis) : sourceBounds.min(axis);
                    return Math.abs(localHit.get(axis) - edge);
                })).toList();

        BlockPos target = null;
        BlockState placed = null;
        for (Direction direction : directions) {
            var axis = direction.getAxis();
            double separation = direction.getAxisDirection() == Direction.AxisDirection.POSITIVE
                    ? sourceBounds.max(axis) - targetBounds.min(axis)
                    : targetBounds.max(axis) - sourceBounds.min(axis);
            int step = Math.max(1, (int) Math.ceil(separation - (state.getBlock() instanceof CRH2PanelBlockView ? 1.0 / 64 : 1e-6)));
            BlockPos cand = rootPos.relative(direction, step);
            if (!level.getBlockState(cand).canBeReplaced()) continue;
            var placementHit = new BlockHitResult(Vec3.atCenterOf(cand), hit.getDirection(), cand, false);
            var ctx = new BlockPlaceContext(level, player, hand, stack, placementHit);
            var initial = blockItem.getBlock().getStateForPlacement(ctx);
            if (initial == null) continue;
            target = cand;
            placed = HexieBridges.partBlock().alignPanelForPlacement(initial, state);
            break;
        }
        if (target == null || placed == null) return;

        if (isRoof) {
            FreePaintRoofConfig rcfg = FreePaintRoofConfig.DEFAULT;
            if (ItemData.getTagElement(stack, FreePaintRoofConfig.NBT_KEY) != null) {
                rcfg = FreePaintRoofConfig.readNbt(ItemData.getTag(stack));
            } else if (level.getBlockEntity(pos) instanceof FreePaintRoofBlockEntityView sourceView) {
                rcfg = sourceView.config();
            }
            Direction facing = placed.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                    ? placed.getValue(BlockStateProperties.HORIZONTAL_FACING) : Direction.NORTH;
            boolean acOpen = placed.hasProperty(BlockStateProperties.OPEN) && placed.getValue(BlockStateProperties.OPEN);
            int light = LevelRenderer.getLightColor(level, target);
            Vec3 cam = event.getCamera().getPosition();
            PoseStack pose = event.getPoseStack();
            pose.pushPose();
            pose.translate(target.getX() - cam.x, target.getY() - cam.y, target.getZ() - cam.z);
            try (var mem = new ByteBufferBuilder(16384)) {
                var buffers = MultiBufferSource.immediate(mem);
                FreePaintRoofItemRenderer.getInstance().renderRoof(
                        rcfg, facing, acOpen, pose, buffers, light, OverlayTexture.NO_OVERLAY, 155, true);
                buffers.endBatch();
            } finally {
                pose.popPose();
            }
            return;
        }

        // Resolve exact FreePaintConfig that will be placed (item preset first, else source panel's config, else default)
        FreePaintConfig cfg = FreePaintConfig.DEFAULT;
        if (ItemData.getTagElement(stack, FreePaintConfig.NBT_KEY) != null) {
            cfg = FreePaintConfig.readNbt(ItemData.getTag(stack));
        } else if (level.getBlockEntity(pos) instanceof FreePaintPanelBlockEntityView sourceView
                && sourceView.config().hasAnyTexture()) {
            cfg = sourceView.config();
        }

        Direction facing = placed.hasProperty(BlockStateProperties.FACING)
                ? placed.getValue(BlockStateProperties.FACING) : Direction.NORTH;
        int light = LevelRenderer.getLightColor(level, target);

        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(target.getX() - cam.x, target.getY() - cam.y, target.getZ() - cam.z);
        try (var mem = new ByteBufferBuilder(8192)) {
            var buffers = MultiBufferSource.immediate(mem);
            FreePaintPanelItemRenderer.getInstance().renderPanelBox(
                    cfg, facing, cfg.minAlongNormal(), cfg.maxAlongNormal(),
                    pose, buffers, light, OverlayTexture.NO_OVERLAY, 155, true);
            buffers.endBatch();
        } finally {
            pose.popPose();
        }
    }
}
